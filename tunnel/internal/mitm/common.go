package mitm

import (
	"bytes"
	"compress/flate"
	"compress/gzip"
	"compress/zlib"
	"io"
	"log"
	"net"
	"net/http"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/xjasonlyu/tun2socks/v2/core/adapter"
)

const flowDialTimeout = 10 * time.Second

func logf(format string, args ...interface{}) {
	log.Printf("[BlockAds/Go] "+format, args...)
}

func protectedControl(protectFn func(fd int) bool) func(network, address string, c syscall.RawConn) error {
	if protectFn == nil {
		return nil
	}
	return func(network, address string, c syscall.RawConn) error {
		return c.Control(func(fd uintptr) {
			protectFn(int(fd))
		})
	}
}

func bidiCopyFlow(a, b net.Conn) {
	var wg sync.WaitGroup
	wg.Add(2)

	go func() {
		defer wg.Done()
		io.Copy(b, a)
		if cw, ok := b.(interface{ CloseWrite() error }); ok {
			cw.CloseWrite()
		} else {
			b.Close()
		}
	}()
	go func() {
		defer wg.Done()
		io.Copy(a, b)
		if cw, ok := a.(interface{ CloseWrite() error }); ok {
			cw.CloseWrite()
		} else {
			a.Close()
		}
	}()

	wg.Wait()
}

// FlowID identifies a network connection tuple.
type FlowID struct {
	clientIP   net.IP
	clientPort uint16
	serverIP   net.IP
	serverPort uint16
}

type flowID = FlowID

func (f FlowID) ClientIP() net.IP   { return f.clientIP }
func (f FlowID) ClientPort() uint16 { return f.clientPort }
func (f FlowID) ServerIP() net.IP   { return f.serverIP }
func (f FlowID) ServerPort() uint16 { return f.serverPort }

// UIDResolver maps connection flows to Android UID.
type UIDResolver interface {
	ResolveUID(protocol int, srcIP string, srcPort int, destIP string, destPort int) int
}

// TcpFlowHandler handles a TCP connection in userspace stack.
type TcpFlowHandler func(conn adapter.TCPConn)

// UdpFlowHandler handles a UDP packet flow in userspace stack.
type UdpFlowHandler func(conn adapter.UDPConn)

const (
	ProtocolTCP = 6
	ProtocolUDP = 17
	UIDUnknown  = -1
	UIDRoot     = 0
)

func resolveFlowUID(uidr UIDResolver, protocol int, flow flowID) int {
	if uidr == nil {
		return UIDUnknown
	}
	return uidr.ResolveUID(protocol, flow.clientIP.String(), int(flow.clientPort), flow.serverIP.String(), int(flow.serverPort))
}

func tcpFlowID(conn adapter.TCPConn) flowID {
	id := conn.ID()
	return flowID{
		clientIP:   net.IP(id.RemoteAddress.AsSlice()),
		clientPort: uint16(id.RemotePort),
		serverIP:   net.IP(id.LocalAddress.AsSlice()),
		serverPort: uint16(id.LocalPort),
	}
}

func udpFlowID(conn adapter.UDPConn) flowID {
	id := conn.ID()
	return flowID{
		clientIP:   net.IP(id.RemoteAddress.AsSlice()),
		clientPort: uint16(id.RemotePort),
		serverIP:   net.IP(id.LocalAddress.AsSlice()),
		serverPort: uint16(id.LocalPort),
	}
}

// AdBlockChecker is the interface the MITM handler uses to query the ad-block engine.
type AdBlockChecker interface {
	IsDomainBlocked(host string) bool
	LookupIP(host string) (net.IP, error)
	IsDoHBlockingEnabled() bool
	// IsFilterExempt reports whether the app owning uid is exempt from the
	// HTTP/3 and DoH blocks (the per-app exception list).
	IsFilterExempt(uid int) bool
	LogConnection(flow FlowID, protocol int)
	DialProxy(targetIP net.IP, targetPort int) (net.Conn, bool, error)
}

type adBlockChecker = AdBlockChecker

// MitmEventLogger is an optional interface that AdBlockChecker implementations
// can satisfy to report MITM-level requests, rule reasons, and whitelist bypasses.
type MitmEventLogger interface {
	CheckDomainBlock(host string) (blocked bool, reason string)
	IsDomainWhitelisted(host string) bool
	LogMitmQuery(flow FlowID, domain string, blocked bool, reason string, queryType int)
}

func checkDomainBlock(blocker AdBlockChecker, host string) (bool, string) {
	if blocker == nil {
		return false, ""
	}
	if logger, ok := blocker.(MitmEventLogger); ok {
		return logger.CheckDomainBlock(host)
	}
	if blocker.IsDomainBlocked(host) {
		return true, "blocklist"
	}
	return false, ""
}

func isDomainWhitelisted(blocker AdBlockChecker, host string) bool {
	if blocker == nil {
		return false
	}
	if logger, ok := blocker.(MitmEventLogger); ok {
		return logger.IsDomainWhitelisted(host)
	}
	return false
}

func logMitmQuery(blocker AdBlockChecker, flow FlowID, domain string, blocked bool, reason string, queryType int) {
	if blocker == nil || domain == "" {
		return
	}
	if logger, ok := blocker.(MitmEventLogger); ok {
		logger.LogMitmQuery(flow, domain, blocked, reason, queryType)
	}
}

// requestAcceptsHTML returns true when the request's Accept header
// explicitly includes text/html — i.e., the client is requesting an
// HTML document, not a subresource. Used to decide when to strip
// Accept-Encoding so responses arrive uncompressed for injection.
func requestAcceptsHTML(req *http.Request) bool {
	if req.Method == http.MethodHead || req.Method == http.MethodOptions {
		return false
	}
	if req.Header.Get("Upgrade") != "" {
		return false
	}
	dest := strings.ToLower(req.Header.Get("Sec-Fetch-Dest"))
	if dest != "" && dest != "document" && dest != "iframe" && dest != "frame" {
		return false
	}
	accept := strings.ToLower(req.Header.Get("Accept"))
	if strings.Contains(accept, "text/html") {
		return true
	}
	if req.Header.Get("Upgrade-Insecure-Requests") == "1" {
		return true
	}
	if strings.Contains(accept, "application/json") || strings.Contains(accept, "text/event-stream") {
		return false
	}
	path := strings.ToLower(req.URL.Path)
	return path == "" || path == "/" || strings.HasSuffix(path, ".html") || strings.HasSuffix(path, ".htm") || (!strings.Contains(path, ".") && !strings.HasPrefix(path, "/api/"))
}

// wrapResponseForInjection prepares an HTML response for in-stream
// <link> injection. It transparently decompresses gzip/deflate bodies
// so the injector can find <head in plaintext, strips
// Content-Security-Policy (which would otherwise block the injected
// <link href="https://local.pwhs.app/...">), and clears framing
// headers so Go re-emits the modified body as chunked plaintext. If
// the body uses an encoding we cannot decode (brotli, compress, or
// anything else), the function returns without modifying the response
// and injection is skipped — the page still renders correctly, just
// without cosmetic filtering.
func wrapResponseForInjection(resp *http.Response) {
	if resp.StatusCode < 200 || resp.StatusCode == 204 || resp.StatusCode == 205 || resp.StatusCode == 304 ||
		(resp.Request != nil && resp.Request.Method == http.MethodHead) || resp.Header.Get("Content-Length") == "0" {
		return
	}
	encoding := strings.ToLower(strings.TrimSpace(resp.Header.Get("Content-Encoding")))

	var bodyReader io.Reader
	switch encoding {
	case "", "identity":
		bodyReader = resp.Body
	case "gzip":
		gr, err := gzip.NewReader(resp.Body)
		if err != nil {
			return
		}
		bodyReader = gr
	case "deflate":
		// HTTP Content-Encoding: deflate is historically ambiguous: some
		// servers send zlib-wrapped (RFC 1950), others send raw DEFLATE
		// (RFC 1951). Try zlib first (most servers), fall back to raw
		// flate. Buffer the body so we can re-read on fallback.
		raw, err := io.ReadAll(resp.Body)
		if err != nil {
			return
		}
		if zr, err := zlib.NewReader(bytes.NewReader(raw)); err == nil {
			bodyReader = zr
		} else {
			bodyReader = flate.NewReader(bytes.NewReader(raw))
		}
	default:
		logf("[MITM Wrap] Unsupported Content-Encoding %q; skipping HTML injection", encoding)
		return
	}

	logf("[MITM Wrap] Wrapped HTML response for injection (encoding=%q)", encoding)
	resp.Body = io.NopCloser(NewInjectingReader(bodyReader))
	resp.ContentLength = -1
	resp.Header.Del("Content-Length")
	resp.Header.Del("Content-Encoding")
	resp.Header.Del("Transfer-Encoding")
	resp.Header.Del("Content-Security-Policy")
	resp.Header.Del("Content-Security-Policy-Report-Only")
	resp.TransferEncoding = []string{"chunked"}
	resp.Uncompressed = true
}

// isLoopbackOrInternal returns true if the hostname is a literal
// loopback or private/internal IP address. Prevents the MITM handler
// from intercepting LAN services (router admin UIs, local printers)
// that typically have self-signed or no TLS certs.
func isLoopbackOrInternal(hostname string) bool {
	lower := strings.ToLower(hostname)
	if lower == "localhost" || lower == "0.0.0.0" || lower == "::" {
		return true
	}

	ip := net.ParseIP(hostname)
	if ip == nil {
		return false
	}

	return ip.IsLoopback() || ip.IsUnspecified() || ip.IsLinkLocalUnicast() || isPrivateIP(ip)
}

// isPrivateIP checks if an IP is in RFC 1918 private ranges or Tailscale CGNAT (100.64.0.0/10).
func isPrivateIP(ip net.IP) bool {
	privateRanges := []string{
		"10.0.0.0/8",
		"172.16.0.0/12",
		"192.168.0.0/16",
		"100.64.0.0/10",
	}
	for _, cidrStr := range privateRanges {
		_, cidr, _ := net.ParseCIDR(cidrStr)
		if cidr.Contains(ip) {
			return true
		}
	}
	return false
}

// IsKnownPublicDoHIP returns true if the destination IP matches a well-known
// public DNS-over-HTTPS resolver (Cloudflare, Google, Quad9, AdGuard).
func IsKnownPublicDoHIP(ip net.IP) bool {
	ipStr := ip.String()
	switch ipStr {
	case "1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4", "9.9.9.9", "149.112.112.112",
		"94.140.14.14", "94.140.15.15", "2606:4700:4700::1111", "2606:4700:4700::1001",
		"2001:4860:4860::8888", "2001:4860:4860::8844", "2620:fe::fe", "2620:fe::9":
		return true
	default:
		return false
	}
}
