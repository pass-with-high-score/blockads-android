//go:build linux

package tunnel

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"golang.org/x/sys/unix"
)

// TproxyDns6 is a lightweight dual-stack (IPv4 + IPv6) TPROXY DNS relay
// intended to run inside a privileged root process (CAP_NET_ADMIN).
//
// It solves two Root Proxy problems on stock Android GKI kernels:
//  1. Intercepts IPv6 DNS (UDP/TCP port 53) without CONFIG_IP6_NF_NAT using
//     ip6tables -t mangle + TPROXY.
//  2. Resolves the real requesting app UID (sk->sk_uid set by Android DnsResolver
//     via fchown) using NETLINK_SOCK_DIAG, routing whitelisted apps to a dedicated
//     bypass port (bypassAddr) or tagging frames for the standalone UID listener.
type TproxyDns6 struct {
	mu       sync.Mutex
	running  atomic.Bool
	udpConn6 *net.UDPConn
	tcpLn6   net.Listener
	udpConn4 *net.UDPConn
	tcpLn4   net.Listener
	cancel   context.CancelFunc
	wg       sync.WaitGroup

	wlMu          sync.RWMutex
	whitelistUIDs map[uint32]struct{}

	tokenMu  sync.RWMutex
	uidToken []byte

	connsMu     sync.Mutex
	activeConns map[net.Conn]struct{}
}

// NewTproxyDns6 constructs a new TproxyDns6 relay instance.
func NewTproxyDns6() *TproxyDns6 {
	return &TproxyDns6{}
}

// IsRunning reports whether the relay is currently listening.
func (t *TproxyDns6) IsRunning() bool {
	return t.running.Load()
}

// SetUIDToken configures an optional 16-char hex session token (8 bytes) used
// to authenticate UID-tagged frames sent to the standalone UID listener.
func (t *TproxyDns6) SetUIDToken(tokenHex string) {
	parsed := parseUIDToken(tokenHex)
	t.tokenMu.Lock()
	t.uidToken = parsed
	t.tokenMu.Unlock()
}

func (t *TproxyDns6) getUIDToken() []byte {
	t.tokenMu.RLock()
	tok := t.uidToken
	t.tokenMu.RUnlock()
	return tok
}

// SetWhitelistUIDs updates the comma-separated list of app UIDs whose DNS
// queries should be routed to bypassAddr instead of forwardAddr.
func (t *TproxyDns6) SetWhitelistUIDs(uidsCsv string) {
	parsed := make(map[uint32]struct{})
	for _, part := range strings.Split(uidsCsv, ",") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		v, err := strconv.ParseUint(part, 10, 32)
		if err == nil && v > 0 {
			parsed[uint32(v)] = struct{}{}
		}
	}
	t.wlMu.Lock()
	t.whitelistUIDs = parsed
	t.wlMu.Unlock()
}

func (t *TproxyDns6) hasWhitelistedUIDs() bool {
	t.wlMu.RLock()
	n := len(t.whitelistUIDs)
	t.wlMu.RUnlock()
	return n > 0
}

func (t *TproxyDns6) isWhitelistedUID(uid uint32) bool {
	if uid == 0 {
		return false
	}
	t.wlMu.RLock()
	_, ok := t.whitelistUIDs[uid]
	t.wlMu.RUnlock()
	return ok
}

func (t *TproxyDns6) trackConn(c net.Conn) {
	t.connsMu.Lock()
	if t.activeConns == nil {
		t.activeConns = make(map[net.Conn]struct{})
	}
	t.activeConns[c] = struct{}{}
	t.connsMu.Unlock()
}

func (t *TproxyDns6) untrackConn(c net.Conn) {
	t.connsMu.Lock()
	delete(t.activeConns, c)
	t.connsMu.Unlock()
}

func (t *TproxyDns6) closeActiveConns() {
	t.connsMu.Lock()
	conns := make([]net.Conn, 0, len(t.activeConns))
	for c := range t.activeConns {
		conns = append(conns, c)
	}
	t.activeConns = nil
	t.connsMu.Unlock()
	for _, c := range conns {
		_ = c.Close()
	}
}

// Start binds transparent IPv6 UDP and TCP listeners on [::]:listenPort and
// relays all DNS traffic to forwardAddr.
func (t *TproxyDns6) Start(listenPort int, forwardAddr string) error {
	return t.StartDual(listenPort, forwardAddr, "", false)
}

// StartDualWithUID binds transparent IPv6 (and optionally IPv4) UDP and TCP
// listeners on listenPort, resolves the originating socket's sk_uid via
// NETLINK_SOCK_DIAG for EVERY packet/connection, and forwards it with a UID
// framing header to uidForwardAddr (e.g. "127.0.0.1:15357").
func (t *TproxyDns6) StartDualWithUID(listenPort int, uidForwardAddr string, enableIpv4 bool) error {
	if listenPort <= 0 || listenPort > 65535 {
		return fmt.Errorf("invalid listen port: %d", listenPort)
	}
	if uidForwardAddr == "" {
		return errors.New("uidForwardAddr must not be empty")
	}
	return t.startInternal(listenPort, uidForwardAddr, "", enableIpv4, true)
}

// StartDual binds transparent IPv6 (and optionally IPv4) UDP and TCP listeners
// on listenPort. Regular DNS queries are forwarded to forwardAddr; queries
// whose owning socket sk_uid (resolved via NETLINK_SOCK_DIAG) is in
// whitelistUIDs are forwarded to bypassAddr.
func (t *TproxyDns6) StartDual(listenPort int, forwardAddr string, bypassAddr string, enableIpv4 bool) error {
	if listenPort <= 0 || listenPort > 65535 {
		return fmt.Errorf("invalid listen port: %d", listenPort)
	}
	if forwardAddr == "" {
		return errors.New("forwardAddr must not be empty")
	}
	return t.startInternal(listenPort, forwardAddr, bypassAddr, enableIpv4, false)
}

func (t *TproxyDns6) startInternal(listenPort int, forwardAddr string, bypassAddr string, enableIpv4 bool, tagUID bool) error {
	t.Stop()

	ctx, cancel := context.WithCancel(context.Background())
	listenAddr6 := net.JoinHostPort("::", strconv.Itoa(listenPort))

	udpConn6, err := listenTproxyUDP6(ctx, listenAddr6)
	if err != nil {
		cancel()
		return err
	}
	tcpLn6, err := listenTproxyTCP6(ctx, listenAddr6)
	if err != nil {
		_ = udpConn6.Close()
		cancel()
		return err
	}

	var udpConn4 *net.UDPConn
	var tcpLn4 net.Listener
	if enableIpv4 {
		listenAddr4 := net.JoinHostPort("0.0.0.0", strconv.Itoa(listenPort))
		udpConn4, err = listenTproxyUDP4(ctx, listenAddr4)
		if err != nil {
			_ = udpConn6.Close()
			_ = tcpLn6.Close()
			cancel()
			return err
		}
		tcpLn4, err = listenTproxyTCP4(ctx, listenAddr4)
		if err != nil {
			_ = udpConn4.Close()
			_ = udpConn6.Close()
			_ = tcpLn6.Close()
			cancel()
			return err
		}
	}

	t.mu.Lock()
	t.udpConn6 = udpConn6
	t.tcpLn6 = tcpLn6
	t.udpConn4 = udpConn4
	t.tcpLn4 = tcpLn4
	t.cancel = cancel
	t.running.Store(true)
	t.mu.Unlock()

	t.wg.Add(2)
	go t.serveUDP(ctx, udpConn6, true, forwardAddr, bypassAddr, tagUID)
	go t.serveTCP(ctx, tcpLn6, true, forwardAddr, bypassAddr, tagUID)

	if udpConn4 != nil && tcpLn4 != nil {
		t.wg.Add(2)
		go t.serveUDP(ctx, udpConn4, false, forwardAddr, bypassAddr, tagUID)
		go t.serveTCP(ctx, tcpLn4, false, forwardAddr, bypassAddr, tagUID)
	}

	logf("TproxyDns started on port %d (ipv4=%v, tagUID=%v) -> %s (bypass=%s)", listenPort, enableIpv4, tagUID, forwardAddr, bypassAddr)
	return nil
}

// Stop shuts down all UDP and TCP TPROXY listeners, closes active TCP relay
// connections, and waits for all loops to exit.
func (t *TproxyDns6) Stop() {
	t.mu.Lock()
	cancel := t.cancel
	udpConn6 := t.udpConn6
	tcpLn6 := t.tcpLn6
	udpConn4 := t.udpConn4
	tcpLn4 := t.tcpLn4
	t.cancel = nil
	t.udpConn6 = nil
	t.tcpLn6 = nil
	t.udpConn4 = nil
	t.tcpLn4 = nil
	t.running.Store(false)
	t.mu.Unlock()

	if cancel != nil {
		cancel()
	}
	if udpConn6 != nil {
		_ = udpConn6.Close()
	}
	if tcpLn6 != nil {
		_ = tcpLn6.Close()
	}
	if udpConn4 != nil {
		_ = udpConn4.Close()
	}
	if tcpLn4 != nil {
		_ = tcpLn4.Close()
	}
	t.closeActiveConns()
	t.wg.Wait()
}

func (t *TproxyDns6) chooseTarget(isIPv6 bool, proto uint8, srcIP net.IP, srcPort int, dstIP net.IP, dstPort int, forwardAddr, bypassAddr string) string {
	if bypassAddr == "" || !t.hasWhitelistedUIDs() {
		return forwardAddr
	}
	family := uint8(unix.AF_INET)
	if isIPv6 {
		family = unix.AF_INET6
	}
	if uid, ok := lookupSocketUID(family, proto, srcIP, uint16(srcPort), dstIP, uint16(dstPort)); ok {
		if t.isWhitelistedUID(uid) {
			return bypassAddr
		}
	}
	return forwardAddr
}

func (t *TproxyDns6) serveUDP(ctx context.Context, conn *net.UDPConn, isIPv6 bool, forwardAddr, bypassAddr string, tagUID bool) {
	defer t.wg.Done()
	sem := make(chan struct{}, 256)
	buf := make([]byte, 4096)
	oob := make([]byte, 1024)

	for {
		n, oobn, _, srcAddr, err := conn.ReadMsgUDP(buf, oob)
		if err != nil {
			if ctx.Err() != nil || !t.running.Load() {
				return
			}
			continue
		}
		if n == 0 || srcAddr == nil {
			continue
		}

		var origDst *net.UDPAddr
		if isIPv6 {
			origDst, err = parseOrigDst6(oob[:oobn], srcAddr.Zone)
		} else {
			origDst, err = parseOrigDst4(oob[:oobn])
		}
		if err != nil {
			continue
		}

		srcCopy := &net.UDPAddr{
			IP:   append(net.IP(nil), srcAddr.IP...),
			Port: srcAddr.Port,
			Zone: srcAddr.Zone,
		}

		// Carrier/system DNS queries such as ipv4only.arpa (RFC 7050 NAT64
		// prefix discovery for Android 464XLAT) and *.3gppnetwork.org (IMS/VoLTE)
		// MUST reach the carrier's original DNS64 server directly.
		if isCarrierSystemDNSQuery(buf[:n]) {
			rawCopy := make([]byte, n)
			copy(rawCopy, buf[:n])
			select {
			case sem <- struct{}{}:
				go func() {
					defer func() { <-sem }()
					relayDirectUDPPacket(ctx, isIPv6, rawCopy, srcCopy, origDst)
				}()
			default:
			}
			continue
		}

		var targetAddr string
		var payload []byte
		if tagUID {
			family := uint8(unix.AF_INET)
			if isIPv6 {
				family = unix.AF_INET6
			}
			uid, ok := lookupSocketUID(family, unix.IPPROTO_UDP, srcAddr.IP, uint16(srcAddr.Port), origDst.IP, uint16(origDst.Port))
			if !ok {
				uid = uidUnknown
			}
			targetAddr = forwardAddr
			hdr := encodeUIDFrameHeader(t.getUIDToken(), uid, srcAddr.IP)
			payload = make([]byte, len(hdr)+n)
			copy(payload, hdr)
			copy(payload[len(hdr):], buf[:n])
		} else {
			targetAddr = t.chooseTarget(isIPv6, unix.IPPROTO_UDP, srcAddr.IP, srcAddr.Port, origDst.IP, origDst.Port, forwardAddr, bypassAddr)
			payload = make([]byte, n)
			copy(payload, buf[:n])
		}

		select {
		case sem <- struct{}{}:
			go func() {
				defer func() { <-sem }()
				relayUDPPacket(ctx, isIPv6, payload, srcCopy, origDst, targetAddr)
			}()
		default:
		}
	}
}

func relayUDPPacket(ctx context.Context, isIPv6 bool, query []byte, clientAddr, origDst *net.UDPAddr, targetAddr string) {
	upConn, err := net.DialTimeout("udp4", targetAddr, 5*time.Second)
	if err != nil {
		return
	}
	defer upConn.Close()
	_ = upConn.SetDeadline(time.Now().Add(5 * time.Second))

	if _, err := upConn.Write(query); err != nil {
		return
	}
	resp := make([]byte, 4096)
	rn, err := upConn.Read(resp)
	if err != nil || rn == 0 {
		return
	}

	sendTransparentUDPReply(ctx, isIPv6, resp[:rn], clientAddr, origDst)
}

func (t *TproxyDns6) serveTCP(ctx context.Context, ln net.Listener, isIPv6 bool, forwardAddr, bypassAddr string, tagUID bool) {
	defer t.wg.Done()
	sem := make(chan struct{}, 128)

	for {
		clientConn, err := ln.Accept()
		if err != nil {
			if ctx.Err() != nil || !t.running.Load() {
				return
			}
			continue
		}

		targetAddr := forwardAddr
		uid := uidUnknown
		var clientIP net.IP
		var origDst *net.TCPAddr
		if srcTCP, ok1 := clientConn.RemoteAddr().(*net.TCPAddr); ok1 {
			clientIP = append(net.IP(nil), srcTCP.IP...)
			if dstTCP, ok2 := clientConn.LocalAddr().(*net.TCPAddr); ok2 {
				origDst = dstTCP
				if tagUID {
					family := uint8(unix.AF_INET)
					if isIPv6 {
						family = unix.AF_INET6
					}
					if resolved, ok := lookupSocketUID(family, unix.IPPROTO_TCP, srcTCP.IP, uint16(srcTCP.Port), dstTCP.IP, uint16(dstTCP.Port)); ok {
						uid = resolved
					}
				} else {
					targetAddr = t.chooseTarget(isIPv6, unix.IPPROTO_TCP, srcTCP.IP, srcTCP.Port, dstTCP.IP, dstTCP.Port, forwardAddr, bypassAddr)
				}
			}
		}

		select {
		case sem <- struct{}{}:
			t.wg.Add(1)
			go func() {
				defer t.wg.Done()
				defer func() { <-sem }()
				t.relayTCPConn(ctx, clientConn, isIPv6, clientIP, origDst, targetAddr, tagUID, uid)
			}()
		default:
			_ = clientConn.Close()
		}
	}
}

func (t *TproxyDns6) relayTCPConn(ctx context.Context, clientConn net.Conn, isIPv6 bool, clientIP net.IP, origDst *net.TCPAddr, targetAddr string, tagUID bool, uid uint32) {
	t.trackConn(clientConn)
	defer func() {
		t.untrackConn(clientConn)
		_ = clientConn.Close()
	}()

	deadline := time.Now().Add(15 * time.Second)
	_ = clientConn.SetDeadline(deadline)

	// Peek the first RFC 1035 TCP DNS frame so carrier/system DNS queries
	// (e.g. truncated ipv4only.arpa / *.3gppnetwork.org retries over TCP)
	// bypass the local engine and reach the carrier DNS64 server directly.
	var lenBuf [2]byte
	if _, err := io.ReadFull(clientConn, lenBuf[:]); err != nil {
		return
	}
	firstLen := int(binary.BigEndian.Uint16(lenBuf[:]))
	if firstLen == 0 {
		return
	}
	firstQuery := make([]byte, firstLen)
	if _, err := io.ReadFull(clientConn, firstQuery); err != nil {
		return
	}

	var upConn net.Conn
	var err error
	directCarrier := origDst != nil && isCarrierSystemDNSQuery(firstQuery)
	if directCarrier {
		network := "tcp4"
		if isIPv6 {
			network = "tcp6"
		}
		d := newDirectBypassDialer(clientIP)
		upConn, err = d.DialContext(ctx, network, origDst.String())
	} else {
		var d net.Dialer
		d.Timeout = 5 * time.Second
		upConn, err = d.DialContext(ctx, "tcp4", targetAddr)
	}
	if err != nil {
		return
	}
	t.trackConn(upConn)
	defer func() {
		t.untrackConn(upConn)
		_ = upConn.Close()
	}()
	_ = upConn.SetDeadline(deadline)

	if tagUID && !directCarrier {
		hdr := encodeUIDFrameHeader(t.getUIDToken(), uid, clientIP)
		if _, err := upConn.Write(hdr); err != nil {
			return
		}
	}

	firstFrame := make([]byte, 2+firstLen)
	copy(firstFrame[0:2], lenBuf[:])
	copy(firstFrame[2:], firstQuery)
	if _, err := upConn.Write(firstFrame); err != nil {
		return
	}

	pumpTCPBidirectional(clientConn, upConn)
}
