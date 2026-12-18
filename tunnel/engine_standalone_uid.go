package tunnel

import (
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"time"

	"github.com/miekg/dns"
)

// SetStandaloneUIDToken configures a 16-character hex session token (8 bytes)
// required on loopback UID-tagged frames ("BDU2"). When set, unauthenticated
// "BDU1" frames and frames with a mismatched token are silently dropped so
// other local apps cannot spoof arbitrary UIDs against 127.0.0.1:15357.
func (e *Engine) SetStandaloneUIDToken(tokenHex string) {
	parsed := parseUIDToken(tokenHex)
	e.uidTokenMu.Lock()
	e.uidToken = parsed
	e.uidTokenMu.Unlock()
}

func (e *Engine) getStandaloneUIDToken() []byte {
	e.uidTokenMu.RLock()
	tok := e.uidToken
	e.uidTokenMu.RUnlock()
	return tok
}

func (e *Engine) trackUidConn(c net.Conn) {
	e.uidConnsMu.Lock()
	if e.uidConns == nil {
		e.uidConns = make(map[net.Conn]struct{})
	}
	e.uidConns[c] = struct{}{}
	e.uidConnsMu.Unlock()
}

func (e *Engine) untrackUidConn(c net.Conn) {
	e.uidConnsMu.Lock()
	delete(e.uidConns, c)
	e.uidConnsMu.Unlock()
}

func (e *Engine) closeUidConns() {
	e.uidConnsMu.Lock()
	conns := make([]net.Conn, 0, len(e.uidConns))
	for c := range e.uidConns {
		conns = append(conns, c)
	}
	e.uidConns = nil
	e.uidConnsMu.Unlock()
	for _, c := range conns {
		_ = c.Close()
	}
}

type uidDNSWriter struct {
	remote net.Addr
	resp   []byte
}

func (m *uidDNSWriter) LocalAddr() net.Addr  { return &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 53} }
func (m *uidDNSWriter) RemoteAddr() net.Addr { return m.remote }
func (m *uidDNSWriter) WriteMsg(msg *dns.Msg) error {
	msg.Compress = true
	b, err := msg.Pack()
	if err != nil {
		return err
	}
	m.resp = b
	return nil
}
func (m *uidDNSWriter) Write(b []byte) (int, error) {
	m.resp = append([]byte(nil), b...)
	return len(b), nil
}
func (m *uidDNSWriter) Close() error        { return nil }
func (m *uidDNSWriter) TsigStatus() error   { return nil }
func (m *uidDNSWriter) TsigTimersOnly(bool) {}
func (m *uidDNSWriter) Hijack()             {}

// StartStandaloneWithUID starts a loopback-only UDP+TCP DNS listener on
// 127.0.0.1:port that accepts UID-tagged DNS frames ("BDU2" authenticated
// 32-byte header when a token is configured, or legacy "BDU1" 8-byte header)
// prepended by the privileged TPROXY relay.
func (e *Engine) StartStandaloneWithUID(port int) error {
	e.mu.Lock()
	oldUdp := e.standaloneUidUdp
	oldTcp := e.standaloneUidTcp
	e.standaloneUidUdp = nil
	e.standaloneUidTcp = nil
	e.mu.Unlock()

	if oldUdp != nil {
		_ = oldUdp.Close()
	}
	if oldTcp != nil {
		_ = oldTcp.Close()
	}
	e.closeUidConns()

	addr := fmt.Sprintf("127.0.0.1:%d", port)
	udpAddr, err := net.ResolveUDPAddr("udp4", addr)
	if err != nil {
		return err
	}
	udpConn, err := net.ListenUDP("udp4", udpAddr)
	if err != nil {
		return fmt.Errorf("listen uid udp %s: %w", addr, err)
	}
	tcpLn, err := net.Listen("tcp4", addr)
	if err != nil {
		_ = udpConn.Close()
		return fmt.Errorf("listen uid tcp %s: %w", addr, err)
	}

	e.mu.Lock()
	e.standaloneUidUdp = udpConn
	e.standaloneUidTcp = tcpLn
	e.mu.Unlock()

	go e.serveUidUDP(udpConn)
	go e.serveUidTCP(tcpLn)
	logf("Engine standalone UID-tagged listener started on %s", addr)
	return nil
}

func (e *Engine) serveUidUDP(conn *net.UDPConn) {
	sem := make(chan struct{}, 256)
	buf := make([]byte, 4096+uidAuthFrameHeaderLen)
	for {
		n, remote, err := conn.ReadFromUDP(buf)
		if err != nil {
			return
		}
		uid, clientIP, hdrLen, ok := decodeUIDFrameHeader(buf[:n], e.getStandaloneUIDToken())
		if !ok || n <= hdrLen {
			continue
		}
		payload := make([]byte, n-hdrLen)
		copy(payload, buf[hdrLen:n])
		rCopy := &net.UDPAddr{IP: append(net.IP(nil), remote.IP...), Port: remote.Port}
		effectiveRemote := effectiveClientAddr(rCopy, clientIP)

		select {
		case sem <- struct{}{}:
			go func() {
				defer func() { <-sem }()
				if resp := e.handleUidDNSMessage(uid, payload, effectiveRemote); len(resp) > 0 {
					_, _ = conn.WriteToUDP(resp, rCopy)
				}
			}()
		default:
		}
	}
}

func (e *Engine) serveUidTCP(ln net.Listener) {
	sem := make(chan struct{}, 128)
	for {
		c, err := ln.Accept()
		if err != nil {
			return
		}
		select {
		case sem <- struct{}{}:
			go func() {
				defer func() { <-sem }()
				e.handleUidTCPConn(c)
			}()
		default:
			_ = c.Close()
		}
	}
}

func (e *Engine) handleUidTCPConn(c net.Conn) {
	e.trackUidConn(c)
	defer func() {
		e.untrackUidConn(c)
		_ = c.Close()
	}()
	_ = c.SetDeadline(time.Now().Add(15 * time.Second))

	uid, clientIP, ok := readUIDFrameHeader(c, e.getStandaloneUIDToken())
	if !ok {
		return
	}
	effectiveRemote := effectiveClientAddr(c.RemoteAddr(), clientIP)

	lenBuf := make([]byte, 2)
	for {
		if _, err := io.ReadFull(c, lenBuf); err != nil {
			return
		}
		qlen := int(binary.BigEndian.Uint16(lenBuf))
		if qlen <= 0 || qlen > 65535 {
			return
		}
		qbuf := make([]byte, qlen)
		if _, err := io.ReadFull(c, qbuf); err != nil {
			return
		}
		resp := e.handleUidDNSMessage(uid, qbuf, effectiveRemote)
		if len(resp) == 0 || len(resp) > 65535 {
			return
		}
		out := make([]byte, 2+len(resp))
		binary.BigEndian.PutUint16(out[0:2], uint16(len(resp)))
		copy(out[2:], resp)
		if _, err := c.Write(out); err != nil {
			return
		}
	}
}

func effectiveClientAddr(peer net.Addr, clientIP net.IP) net.Addr {
	if clientIP == nil {
		return peer
	}
	switch a := peer.(type) {
	case *net.UDPAddr:
		return &net.UDPAddr{IP: clientIP, Port: a.Port}
	case *net.TCPAddr:
		return &net.TCPAddr{IP: clientIP, Port: a.Port}
	default:
		return &net.UDPAddr{IP: clientIP, Port: 0}
	}
}

func (e *Engine) handleUidDNSMessage(uid uint32, rawDNS []byte, remote net.Addr) []byte {
	var req dns.Msg
	if err := req.Unpack(rawDNS); err != nil || len(req.Question) == 0 {
		return nil
	}

	var appOverride string
	var uidInt64 int64
	switch {
	case uid == uidUnknown:
		// Socket lookup failed: do NOT conflate with confirmed root UID 0 and
		// do NOT allow foreground delegate bypass (uidInt64 = -1).
		appOverride = "uid:-1"
		uidInt64 = -1
	case uid == 0:
		appOverride = "uid:0"
		uidInt64 = 0
	default:
		appOverride = fmt.Sprintf("uid:%d", uid)
		uidInt64 = int64(uid)
		e.mu.Lock()
		uidResolver := e.appUidResolver
		e.mu.Unlock()
		if uidResolver != nil {
			if pkg := uidResolver.PackageForUid(int(uid)); pkg != "" {
				appOverride = pkg
			}
		}
	}

	w := &uidDNSWriter{remote: remote}
	if uidInt64 > 0 && e.isWhitelistedUID(uid) {
		e.serveBypassDNSWithApp(w, &req, appOverride)
	} else {
		e.serveDNSWithUID(w, &req, appOverride, uidInt64)
	}
	return w.resp
}
