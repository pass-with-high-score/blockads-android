package tunnel

import (
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"strconv"
	"strings"
	"time"

	"github.com/miekg/dns"
)

var uidFrameMagic = [4]byte{'B', 'D', 'U', '1'}

func (e *Engine) standaloneBlock(w dns.ResponseWriter, r *dns.Msg, blockedBy, appName string, startTime time.Time) {
	m := new(dns.Msg)
	m.SetReply(r)

	switch e.responseType {
	case ResponseNXDomain:
		m.Rcode = dns.RcodeNameError
	case ResponseRefused:
		m.Rcode = dns.RcodeRefused
	default:
		m.Rcode = dns.RcodeSuccess
		// Use TTL=0 so Android netd's shared per-netId DNS cache (res_cache)
		// does not cache blocked answers and break per-app whitelisted apps.
		if r.Question[0].Qtype == dns.TypeA {
			rr, _ := dns.NewRR(fmt.Sprintf("%s 0 IN A 0.0.0.0", r.Question[0].Name))
			m.Answer = append(m.Answer, rr)
		} else if r.Question[0].Qtype == dns.TypeAAAA {
			rr, _ := dns.NewRR(fmt.Sprintf("%s 0 IN AAAA ::", r.Question[0].Name))
			m.Answer = append(m.Answer, rr)
		}
	}

	_ = w.WriteMsg(m)
	e.totalQueries.Add(1)
	e.blockedQueries.Add(1)
	elapsed := time.Since(startTime).Milliseconds()
	e.notifyLog(strings.TrimSuffix(r.Question[0].Name, "."), true, r.Question[0].Qtype, elapsed, appName, "", blockedBy)
}

func (e *Engine) standaloneForward(w dns.ResponseWriter, r *dns.Msg, appName string, startTime time.Time) {
	e.standaloneForwardWithUID(w, r, appName, -1, startTime)
}

func (e *Engine) standaloneForwardWithUID(w dns.ResponseWriter, r *dns.Msg, appName string, uid int64, startTime time.Time) {
	raw, err := r.Pack()
	if err != nil {
		dns.HandleFailed(w, r)
		return
	}

	e.mu.Lock()
	resolver := e.resolver
	e.mu.Unlock()
	if resolver == nil {
		dns.HandleFailed(w, r)
		return
	}

	respRaw, err := resolver.Resolve(raw)
	if err != nil {
		logf("DNS resolve failed standalone %s: %v", r.Question[0].Name, err)
		dns.HandleFailed(w, r)
		e.totalQueries.Add(1)
		elapsed := time.Since(startTime).Milliseconds()
		e.notifyLog(strings.TrimSuffix(r.Question[0].Name, "."), false, r.Question[0].Qtype, elapsed, appName, "", "")
		return
	}

	var respMsg dns.Msg
	if err := respMsg.Unpack(respRaw); err != nil {
		dns.HandleFailed(w, r)
		return
	}

	if isUpstreamBlocked(respRaw) {
		e.totalQueries.Add(1)
		e.blockedQueries.Add(1)
		elapsed := time.Since(startTime).Milliseconds()
		e.notifyLog(strings.TrimSuffix(r.Question[0].Name, "."), true, r.Question[0].Qtype, elapsed, appName, "", "upstream_dns")
	} else if rMatcher := e.rulesetMatcher.Load(); rMatcher != nil && checkMsgAnswerRuleset(&respMsg, rMatcher) != "" {
		if e.tryDelegateBypass(w, r, appName, uid) {
			return
		}
		matchedRule := checkMsgAnswerRuleset(&respMsg, rMatcher)
		e.standaloneBlock(w, r, "ruleset:"+matchedRule, appName, startTime)
		return
	} else {
		e.totalQueries.Add(1)
		elapsed := time.Since(startTime).Milliseconds()
		resolvedIP := ""
		if e.logCallback != nil {
			resolvedIP = extractResolvedIPs(&respMsg)
		}
		e.notifyLog(strings.TrimSuffix(r.Question[0].Name, "."), false, r.Question[0].Qtype, elapsed, appName, resolvedIP, "")
	}

	respMsg.Id = r.Id
	_ = w.WriteMsg(&respMsg)
}

func (e *Engine) standaloneRedirect(w dns.ResponseWriter, r *dns.Msg, redirectDomain, appName string, startTime time.Time) bool {
	ip := e.safeSearch.GetCachedIP(redirectDomain)
	if ip == nil {
		e.mu.Lock()
		resolver := e.resolver
		e.mu.Unlock()
		if resolver == nil {
			return false
		}

		var err error
		ip, err = resolver.ResolveARecord(redirectDomain, e.primaryDNS)
		if err != nil {
			return false
		}
		e.safeSearch.CacheIP(redirectDomain, ip)
	}

	m := new(dns.Msg)
	m.SetReply(r)
	m.Rcode = dns.RcodeSuccess

	if r.Question[0].Qtype == dns.TypeA {
		rr, _ := dns.NewRR(fmt.Sprintf("%s 300 IN A %s", r.Question[0].Name, ip.String()))
		m.Answer = append(m.Answer, rr)
	}

	_ = w.WriteMsg(m)
	e.totalQueries.Add(1)
	elapsed := time.Since(startTime).Milliseconds()
	e.notifyLog(strings.TrimSuffix(r.Question[0].Name, "."), false, r.Question[0].Qtype, elapsed, appName, ip.String(), "")
	return true
}

// StartStandalone starts the engine in DNS-only standalone mode on 127.0.0.1:port
// It bypasses TUN and directly serves incoming UDP/TCP DNS queries.
func (e *Engine) StartStandalone(port int) error {
	e.mu.Lock()

	var oldUdp, oldTcp, oldUdp6, oldTcp6 *dns.Server
	var oldResolver *Resolver

	if e.running {
		oldUdp = e.standaloneUdp
		e.standaloneUdp = nil
		oldTcp = e.standaloneTcp
		e.standaloneTcp = nil
		oldUdp6 = e.standaloneUdp6
		e.standaloneUdp6 = nil
		oldTcp6 = e.standaloneTcp6
		e.standaloneTcp6 = nil
		oldResolver = e.resolver
		e.resolver = nil
		e.running = false
	}

	e.running = true
	e.totalQueries.Store(0)
	e.blockedQueries.Store(0)

	e.resolver = NewResolver(nil)
	e.resolver.Configure(ParseProtocol(e.protocol), e.primaryDNS, e.fallbackDNS, e.dohURL)
	e.resolver.SetODoHRelay(e.odohRelayURL)
	e.resolver.SetProxyDialer(e.DialProxy)
	e.mu.Unlock()

	if oldUdp != nil {
		oldUdp.Shutdown()
	}
	if oldTcp != nil {
		oldTcp.Shutdown()
	}
	if oldUdp6 != nil {
		oldUdp6.Shutdown()
	}
	if oldTcp6 != nil {
		oldTcp6.Shutdown()
	}
	if oldResolver != nil {
		oldResolver.Shutdown()
	}

	addr4 := fmt.Sprintf("127.0.0.1:%d", port)
	addr6 := fmt.Sprintf("[::1]:%d", port)

	udpServer := &dns.Server{Addr: addr4, Net: "udp", Handler: dns.HandlerFunc(e.ServeDNS)}
	tcpServer := &dns.Server{Addr: addr4, Net: "tcp", Handler: dns.HandlerFunc(e.ServeDNS)}

	udpServer6 := &dns.Server{Addr: addr6, Net: "udp6", Handler: dns.HandlerFunc(e.ServeDNS)}
	tcpServer6 := &dns.Server{Addr: addr6, Net: "tcp6", Handler: dns.HandlerFunc(e.ServeDNS)}

	e.mu.Lock()
	e.standaloneUdp = udpServer
	e.standaloneTcp = tcpServer
	e.standaloneUdp6 = udpServer6
	e.standaloneTcp6 = tcpServer6
	e.mu.Unlock()

	errChan := make(chan error, 4)

	go func() {
		if err := udpServer.ListenAndServe(); err != nil {
			logf("Standalone UDP IPv4 stopped: %v", err)
			errChan <- err
		}
	}()
	go func() {
		if err := tcpServer.ListenAndServe(); err != nil {
			logf("Standalone TCP IPv4 stopped: %v", err)
			errChan <- err
		}
	}()
	go func() {
		if err := udpServer6.ListenAndServe(); err != nil {
			logf("Standalone UDP IPv6 stopped: %v", err)
		}
	}()
	go func() {
		if err := tcpServer6.ListenAndServe(); err != nil {
			logf("Standalone TCP IPv6 stopped: %v", err)
		}
	}()

	time.Sleep(100 * time.Millisecond)

	select {
	case err := <-errChan:
		return fmt.Errorf("IPv4 Server failed to start: %v", err)
	default:
	}

	logf("Engine started in STANDALONE mode on %s and %s", addr4, addr6)
	return nil
}

// StartStandaloneBypass starts a loopback-only UDP/TCP DNS listener on
// 127.0.0.1:port that bypasses all ad-blocking/custom-block filters for
// whitelisted apps in Root Proxy mode. Answer TTLs are zeroed so Android's
// shared netd cache does not leak unblocked ad domains to other apps.
func (e *Engine) StartStandaloneBypass(port int) error {
	e.mu.Lock()
	oldBypassUdp := e.standaloneBypassUdp
	oldBypassTcp := e.standaloneBypassTcp
	e.standaloneBypassUdp = nil
	e.standaloneBypassTcp = nil
	e.mu.Unlock()

	if oldBypassUdp != nil {
		oldBypassUdp.Shutdown()
	}
	if oldBypassTcp != nil {
		oldBypassTcp.Shutdown()
	}

	addr := fmt.Sprintf("127.0.0.1:%d", port)
	udpServer := &dns.Server{Addr: addr, Net: "udp", Handler: dns.HandlerFunc(e.serveBypassDNS)}
	tcpServer := &dns.Server{Addr: addr, Net: "tcp", Handler: dns.HandlerFunc(e.serveBypassDNS)}

	e.mu.Lock()
	e.standaloneBypassUdp = udpServer
	e.standaloneBypassTcp = tcpServer
	e.mu.Unlock()

	errChan := make(chan error, 2)
	go func() {
		if err := udpServer.ListenAndServe(); err != nil {
			logf("Standalone bypass UDP stopped: %v", err)
			errChan <- err
		}
	}()
	go func() {
		if err := tcpServer.ListenAndServe(); err != nil {
			logf("Standalone bypass TCP stopped: %v", err)
			errChan <- err
		}
	}()

	time.Sleep(50 * time.Millisecond)
	select {
	case err := <-errChan:
		return fmt.Errorf("bypass server failed to start: %v", err)
	default:
	}

	logf("Engine standalone bypass listener started on %s", addr)
	return nil
}

func (e *Engine) serveBypassDNS(w dns.ResponseWriter, r *dns.Msg) {
	e.serveBypassDNSWithApp(w, r, "Whitelisted")
}

func (e *Engine) serveBypassDNSWithApp(w dns.ResponseWriter, r *dns.Msg, appName string) {
	e.serveBypassDNSWithReason(w, r, appName, "app_whitelist")
}

func (e *Engine) serveBypassDNSWithReason(w dns.ResponseWriter, r *dns.Msg, appName, reason string) {
	startTime := time.Now()
	if len(r.Question) == 0 {
		return
	}
	if appName == "" {
		appName = "Whitelisted"
	}
	if reason == "" {
		reason = "app_whitelist"
	}

	raw, err := r.Pack()
	if err != nil {
		dns.HandleFailed(w, r)
		return
	}

	e.mu.Lock()
	resolver := e.resolver
	e.mu.Unlock()
	if resolver == nil {
		dns.HandleFailed(w, r)
		return
	}

	respRaw, err := resolver.Resolve(raw)
	if err != nil {
		logf("DNS bypass resolve failed %s: %v", r.Question[0].Name, err)
		dns.HandleFailed(w, r)
		e.totalQueries.Add(1)
		e.notifyLog(strings.TrimSuffix(r.Question[0].Name, "."), false, r.Question[0].Qtype, time.Since(startTime).Milliseconds(), appName, "", reason)
		return
	}

	var respMsg dns.Msg
	if err := respMsg.Unpack(respRaw); err != nil {
		dns.HandleFailed(w, r)
		return
	}

	// Zero TTLs so Android's shared per-netId netd cache does not reuse
	// unblocked answers for non-whitelisted apps.
	for _, rr := range respMsg.Answer {
		if rr != nil && rr.Header() != nil {
			rr.Header().Ttl = 0
		}
	}
	for _, rr := range respMsg.Ns {
		if rr != nil && rr.Header() != nil {
			rr.Header().Ttl = 0
		}
	}

	respMsg.Id = r.Id
	_ = w.WriteMsg(&respMsg)

	e.totalQueries.Add(1)
	resolvedIP := ""
	if e.logCallback != nil {
		resolvedIP = extractResolvedIPs(&respMsg)
	}
	e.notifyLog(strings.TrimSuffix(r.Question[0].Name, "."), false, r.Question[0].Qtype, time.Since(startTime).Milliseconds(), appName, resolvedIP, reason)
}

// SetWhitelistedUIDs hot-reloads the comma-separated list of app UIDs whose
// DNS queries bypass filtering in Root Proxy mode. Takes effect immediately
// without restarting the service or touching iptables.
func (e *Engine) SetWhitelistedUIDs(uidsCsv string) {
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
	e.wlMu.Lock()
	e.whitelistedUIDs = parsed
	e.wlMu.Unlock()
}

func (e *Engine) isWhitelistedUID(uid uint32) bool {
	if uid == 0 {
		return false
	}
	e.wlMu.RLock()
	_, ok := e.whitelistedUIDs[uid]
	e.wlMu.RUnlock()
	return ok
}

type uidDNSWriter struct {
	remote net.Addr
	resp   []byte
}

func (m *uidDNSWriter) LocalAddr() net.Addr  { return &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 53} }
func (m *uidDNSWriter) RemoteAddr() net.Addr { return m.remote }
func (m *uidDNSWriter) WriteMsg(msg *dns.Msg) error {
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
// 127.0.0.1:port that accepts an 8-byte header ("BDU1" + big-endian uint32 UID)
// prepended by the privileged TPROXY relay. This provides accurate per-app
// attribution (real app name + package in logs) and instant hot-reloaded
// per-app whitelisting in Root Proxy mode.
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
	buf := make([]byte, 4096+8)
	for {
		n, remote, err := conn.ReadFromUDP(buf)
		if err != nil {
			return
		}
		if n <= 8 || buf[0] != uidFrameMagic[0] || buf[1] != uidFrameMagic[1] || buf[2] != uidFrameMagic[2] || buf[3] != uidFrameMagic[3] {
			continue
		}
		uid := binary.BigEndian.Uint32(buf[4:8])
		payload := make([]byte, n-8)
		copy(payload, buf[8:n])
		rCopy := &net.UDPAddr{IP: append(net.IP(nil), remote.IP...), Port: remote.Port}

		select {
		case sem <- struct{}{}:
			go func() {
				defer func() { <-sem }()
				if resp := e.handleUidDNSMessage(uid, payload, rCopy); len(resp) > 0 {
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
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(15 * time.Second))

	hdr := make([]byte, 8)
	if _, err := io.ReadFull(c, hdr); err != nil {
		return
	}
	if hdr[0] != uidFrameMagic[0] || hdr[1] != uidFrameMagic[1] || hdr[2] != uidFrameMagic[2] || hdr[3] != uidFrameMagic[3] {
		return
	}
	uid := binary.BigEndian.Uint32(hdr[4:8])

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
		resp := e.handleUidDNSMessage(uid, qbuf, c.RemoteAddr())
		if len(resp) == 0 {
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

func (e *Engine) handleUidDNSMessage(uid uint32, rawDNS []byte, remote net.Addr) []byte {
	var req dns.Msg
	if err := req.Unpack(rawDNS); err != nil || len(req.Question) == 0 {
		return nil
	}

	appOverride := "uid:0"
	if uid > 0 {
		appOverride = fmt.Sprintf("uid:%d", uid)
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
	if uid > 0 && e.isWhitelistedUID(uid) {
		e.serveBypassDNSWithApp(w, &req, appOverride)
	} else {
		e.serveDNSWithUID(w, &req, appOverride, int64(uid))
	}
	return w.resp
}
