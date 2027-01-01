package dns

import (
	"bytes"
	"context"
	"crypto/tls"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strconv"
	"strings"
	"syscall"
	"time"

	"github.com/apernet/quic-go"
)

// queryDoH sends a DNS query via DNS-over-HTTPS (RFC 8484 POST).
func (r *Resolver) queryDoH(rawQuery []byte, dohURL string) ([]byte, error) {
	return r.exchangeDoH(context.Background(), rawQuery, dohURL)
}

func (r *Resolver) exchangeDoH(parent context.Context, rawQuery []byte, dohURL string) ([]byte, error) {
	if dohURL == "" {
		return nil, fmt.Errorf("DoH URL not configured")
	}

	var resp *http.Response
	var err error

	// Retry loop for HTTP/2 unexpected EOF (common with DoH load balancers)
	for attempt := 1; attempt <= 2; attempt++ {
		req, reqErr := http.NewRequest("POST", dohURL, bytes.NewReader(rawQuery))
		if reqErr != nil {
			return nil, fmt.Errorf("DoH request: %w", reqErr)
		}
		req.Header.Set("Content-Type", "application/dns-message")
		req.Header.Set("Accept", "application/dns-message")

		ctx, cancel := context.WithTimeout(parent, queryTimeoutDoH)
		req = req.WithContext(ctx)

		client := r.getHTTPClient()
		resp, err = client.Do(req)
		if err == nil {
			defer cancel()
			break
		}

		cancel()
		if isTimeoutErr(err) {
			// Abandon potentially blackholed HTTP/2 TCP connections after a handover
			// so the next query dials a fresh socket instead of piling onto the dead one.
			r.rotateHTTPClient(staleHTTPResetCooldown)
			return nil, fmt.Errorf("DoH request failed: %w", err)
		}

		errStr := err.Error()
		if attempt == 1 && (strings.Contains(errStr, "EOF") ||
			strings.Contains(errStr, "reset by peer") ||
			strings.Contains(errStr, "broken pipe") ||
			strings.Contains(errStr, "use of closed") ||
			strings.Contains(errStr, "network is unreachable")) {
			r.rotateHTTPClient(0)
			time.Sleep(10 * time.Millisecond)
			continue
		}
		return nil, fmt.Errorf("DoH request failed: %w", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode == 403 {
		return nil, fmt.Errorf("DoH rate limited (403)")
	}
	if resp.StatusCode != 200 {
		return nil, fmt.Errorf("DoH status %d", resp.StatusCode)
	}

	body, err := io.ReadAll(io.LimitReader(resp.Body, 65535))
	if err != nil {
		if isTimeoutErr(err) {
			r.rotateHTTPClient(staleHTTPResetCooldown)
		}
		return nil, fmt.Errorf("DoH read: %w", err)
	}

	return body, nil
}

// queryDoT sends a DNS query via DNS-over-TLS (RFC 7858).
func (r *Resolver) queryDoT(rawQuery []byte, server string) ([]byte, error) {
	host := server
	port := "853"
	if h, p, err := net.SplitHostPort(server); err == nil {
		host = h
		port = p
	}

	dialer := &net.Dialer{
		Timeout: connectTimeout,
		Control: func(network, address string, c syscall.RawConn) error {
			if r.protectSocketFn != nil {
				return c.Control(func(fd uintptr) {
					r.protectSocketFn(int(fd))
				})
			}
			return nil
		},
	}

	targetIP := host
	if net.ParseIP(host) == nil {
		targetIP = resolveBootstrapIP(host, r)
		if targetIP == "" {
			ips, err := net.LookupHost(host)
			if err != nil || len(ips) == 0 {
				return nil, fmt.Errorf("DoT resolve %s: %w", host, err)
			}
			targetIP = ips[0]
		}
	}

	var conn net.Conn
	if portNum, err := strconv.Atoi(port); err == nil && portNum > 0 {
		if ip := net.ParseIP(targetIP); ip != nil {
			if proxyConn, used, dialErr := r.dialProxy(ip, portNum); used {
				if dialErr != nil {
					return nil, fmt.Errorf("DoT proxy dial: %w", dialErr)
				}
				conn = proxyConn
			}
		}
	}
	if conn == nil {
		var err error
		conn, err = dialer.Dial("tcp", net.JoinHostPort(targetIP, port))
		if err != nil {
			return nil, fmt.Errorf("DoT dial: %w", err)
		}
	}

	return exchangeDoT(conn, host, rawQuery, time.Now().Add(queryTimeoutDoT))
}

func exchangeDoT(conn net.Conn, host string, rawQuery []byte, deadline time.Time) ([]byte, error) {
	tlsConn := tls.Client(conn, &tls.Config{
		ServerName: host,
		MinVersion: tls.VersionTLS12,
	})
	defer tlsConn.Close()

	tlsConn.SetDeadline(deadline)

	if err := tlsConn.Handshake(); err != nil {
		return nil, fmt.Errorf("DoT TLS handshake: %w", err)
	}

	lenBuf := make([]byte, 2)
	binary.BigEndian.PutUint16(lenBuf, uint16(len(rawQuery)))
	if _, err := tlsConn.Write(append(lenBuf, rawQuery...)); err != nil {
		return nil, fmt.Errorf("DoT write: %w", err)
	}

	if _, err := io.ReadFull(tlsConn, lenBuf); err != nil {
		return nil, fmt.Errorf("DoT read length: %w", err)
	}
	respLen := binary.BigEndian.Uint16(lenBuf)
	if respLen == 0 || respLen > 4096 {
		return nil, fmt.Errorf("DoT invalid response length: %d", respLen)
	}

	respBuf := make([]byte, respLen)
	if _, err := io.ReadFull(tlsConn, respBuf); err != nil {
		return nil, fmt.Errorf("DoT read response: %w", err)
	}

	return respBuf, nil
}

// frameDoQQuery builds a 2-byte length-prefixed RFC 9250 payload with Message ID = 0
// without mutating rawQuery.
func frameDoQQuery(rawQuery []byte) []byte {
	payload := make([]byte, 2+len(rawQuery))
	binary.BigEndian.PutUint16(payload[:2], uint16(len(rawQuery)))
	copy(payload[2:], rawQuery)
	// RFC 9250 §4.2.1: Message ID MUST be set to 0 on DoQ queries.
	payload[2] = 0
	payload[3] = 0
	return payload
}

// unframeDoQResponse strips the optional 2-byte length prefix and restores the client's
// original DNS Transaction ID.
func unframeDoQResponse(respData []byte, origID0, origID1 byte) []byte {
	resp := respData
	if len(respData) >= 2 {
		respLen := binary.BigEndian.Uint16(respData[:2])
		if int(respLen) == len(respData)-2 {
			resp = respData[2:]
		}
	}
	if len(resp) >= 2 {
		out := make([]byte, len(resp))
		copy(out, resp)
		out[0] = origID0
		out[1] = origID1
		return out
	}
	return resp
}

// queryDoQ sends a DNS query via DNS-over-QUIC (RFC 9250).
func (r *Resolver) queryDoQ(rawQuery []byte, doqURL string) ([]byte, error) {
	if len(rawQuery) < 2 {
		return nil, fmt.Errorf("DoQ query too short: %d bytes", len(rawQuery))
	}
	host, port := parseDoQURL(doqURL)
	if host == "" {
		return nil, fmt.Errorf("invalid DoQ URL: %s", doqURL)
	}

	origID0, origID1 := rawQuery[0], rawQuery[1]
	payload := frameDoQQuery(rawQuery)

	conn, err := r.getOrCreateQUICConn(host, port)
	if err != nil {
		return nil, fmt.Errorf("DoQ connection: %w", err)
	}

	deadline := time.Now().Add(queryTimeoutDoQ)
	resp, err := doQExchange(conn, payload, deadline)
	if err != nil {
		r.resetQUICConnIf(conn)
		conn, err = r.getOrCreateQUICConn(host, port)
		if err != nil {
			return nil, fmt.Errorf("DoQ reconnect: %w", err)
		}
		resp, err = doQExchange(conn, payload, time.Now().Add(queryTimeoutDoQ))
		if err != nil {
			r.resetQUICConnIf(conn)
			return nil, err
		}
	}

	return unframeDoQResponse(resp, origID0, origID1), nil
}

func doQExchange(conn *quic.Conn, payload []byte, deadline time.Time) ([]byte, error) {
	ctx, cancel := context.WithDeadline(context.Background(), deadline)
	defer cancel()

	stream, err := conn.OpenStreamSync(ctx)
	if err != nil {
		return nil, fmt.Errorf("DoQ stream: %w", err)
	}
	_ = stream.SetDeadline(deadline)

	if _, err := stream.Write(payload); err != nil {
		stream.CancelRead(0)
		stream.CancelWrite(0)
		return nil, fmt.Errorf("DoQ write: %w", err)
	}
	_ = stream.Close()

	respData, err := io.ReadAll(io.LimitReader(stream, 65535))
	if err != nil {
		stream.CancelRead(0)
		return nil, fmt.Errorf("DoQ read: %w", err)
	}
	return respData, nil
}

func (r *Resolver) getOrCreateQUICConn(host, port string) (*quic.Conn, error) {
	r.quicMu.Lock()
	defer r.quicMu.Unlock()

	addr := net.JoinHostPort(host, port)
	if r.quicConn != nil && r.quicServer == addr && r.quicConn.Context().Err() == nil {
		return r.quicConn, nil
	}
	r.closeQUICLocked()

	targetIP := host
	if net.ParseIP(host) == nil {
		targetIP = resolveBootstrapIP(host, r)
		if targetIP == "" {
			ips, err := net.LookupHost(host)
			if err != nil || len(ips) == 0 {
				return nil, fmt.Errorf("DoQ resolve %s: %w", host, err)
			}
			targetIP = ips[0]
		}
	}

	udpAddr, err := net.ResolveUDPAddr("udp", net.JoinHostPort(targetIP, port))
	if err != nil {
		return nil, fmt.Errorf("DoQ resolve UDP: %w", err)
	}

	udpConn, err := net.ListenUDP("udp", nil)
	if err != nil {
		return nil, fmt.Errorf("DoQ listen: %w", err)
	}

	if r.protectSocketFn != nil {
		rawConn, err := udpConn.SyscallConn()
		if err == nil {
			rawConn.Control(func(fd uintptr) {
				r.protectSocketFn(int(fd))
			})
		}
	}

	tlsConf := &tls.Config{
		ServerName: host,
		NextProtos: []string{"doq"},
		MinVersion: tls.VersionTLS13,
	}

	ctx, cancel := context.WithTimeout(context.Background(), connectTimeout)
	defer cancel()

	transport := &quic.Transport{Conn: udpConn}
	conn, err := transport.Dial(ctx, udpAddr, tlsConf, &quic.Config{
		MaxIdleTimeout:  30 * time.Second,
		KeepAlivePeriod: 15 * time.Second,
	})
	if err != nil {
		_ = transport.Close()
		_ = udpConn.Close()
		return nil, fmt.Errorf("DoQ dial: %w", err)
	}

	r.quicConn = conn
	r.quicTransport = transport
	r.quicUDPConn = udpConn
	r.quicServer = addr
	return conn, nil
}

func (r *Resolver) closeQUICLocked() {
	if r.quicConn != nil {
		_ = r.quicConn.CloseWithError(quic.ApplicationErrorCode(0), "reset")
		r.quicConn = nil
	}
	if r.quicTransport != nil {
		_ = r.quicTransport.Close()
		r.quicTransport = nil
	}
	if r.quicUDPConn != nil {
		_ = r.quicUDPConn.Close()
		r.quicUDPConn = nil
	}
	r.quicServer = ""
}

func (r *Resolver) resetQUICConn() {
	r.quicMu.Lock()
	defer r.quicMu.Unlock()
	r.closeQUICLocked()
}

func (r *Resolver) resetQUICConnIf(expected *quic.Conn) {
	r.quicMu.Lock()
	defer r.quicMu.Unlock()
	if r.quicConn == expected {
		r.closeQUICLocked()
	}
}

func parseDoQURL(url string) (host, port string) {
	s := url
	for _, prefix := range []string{"quic://", "https://", "doq://"} {
		s = strings.TrimPrefix(s, prefix)
	}

	if idx := strings.IndexByte(s, '/'); idx >= 0 {
		s = s[:idx]
	}

	host, port, err := net.SplitHostPort(s)
	if err != nil {
		return s, "853"
	}
	return host, port
}

func isTimeoutErr(err error) bool {
	if err == nil {
		return false
	}
	if errors.Is(err, context.DeadlineExceeded) {
		return true
	}
	var netErr net.Error
	if errors.As(err, &netErr) && netErr.Timeout() {
		return true
	}
	return strings.Contains(err.Error(), "deadline exceeded")
}

// queryDoH3 sends a DNS query via DNS-over-HTTP/3 (RFC 9114 / RFC 8484 over HTTP/3).
func (r *Resolver) queryDoH3(rawQuery []byte, dohURL string) ([]byte, error) {
	return r.exchangeDoH3(context.Background(), rawQuery, dohURL, true)
}

func (r *Resolver) exchangeDoH3(ctx context.Context, rawQuery []byte, dohURL string, allowFallback bool) ([]byte, error) {
	if dohURL == "" {
		return nil, fmt.Errorf("DoH3 URL not configured")
	}

	targetURL := dohURL
	if strings.HasPrefix(strings.ToLower(targetURL), "h3://") {
		targetURL = "https://" + targetURL[5:]
	}

	var resp *http.Response
	var err error

	for attempt := 1; attempt <= 2; attempt++ {
		req, reqErr := http.NewRequest("POST", targetURL, bytes.NewReader(rawQuery))
		if reqErr != nil {
			return nil, fmt.Errorf("DoH3 request: %w", reqErr)
		}
		req.Header.Set("Content-Type", "application/dns-message")
		req.Header.Set("Accept", "application/dns-message")

		attemptCtx, cancel := context.WithTimeout(ctx, queryTimeoutDoH)
		req = req.WithContext(attemptCtx)

		client := r.getH3Client()
		resp, err = client.Do(req)
		if err == nil {
			defer cancel()
			break
		}

		cancel()
		if !allowFallback {
			return nil, err
		}
		if attempt == 1 {
			time.Sleep(10 * time.Millisecond)
			continue
		}
		// If DoH3 fails (e.g. server doesn't support H3 or UDP blocked), fallback to HTTP/2 DoH
		return r.queryDoH(rawQuery, targetURL)
	}
	defer resp.Body.Close()

	if resp.StatusCode == 403 {
		return nil, fmt.Errorf("DoH3 rate limited (403)")
	}
	if resp.StatusCode != 200 {
		return nil, fmt.Errorf("DoH3 status %d", resp.StatusCode)
	}

	body, err := io.ReadAll(io.LimitReader(resp.Body, 65535))
	if err != nil {
		return nil, fmt.Errorf("DoH3 read: %w", err)
	}

	return body, nil
}

