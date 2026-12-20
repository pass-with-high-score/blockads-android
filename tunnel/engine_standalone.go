package tunnel

import (
	"fmt"
	"net"
	"strconv"
	"strings"
	"time"

	"github.com/miekg/dns"
)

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

	var respRaw []byte
	domain := strings.TrimSuffix(r.Question[0].Name, ".")
	if !strings.HasPrefix(appName, "Tailscale") {
		if tsResp, tsHandled, tsErr := e.resolveViaTailscaleDNS(domain, raw, false); tsHandled && tsErr == nil && len(tsResp) > 0 {
			respRaw = tsResp
		} else if tsHandled && tsErr != nil {
			logf("[Tailscale/DNS] Standalone DNS failed for %s (%v), falling back to configured resolver", domain, tsErr)
		}
	}
	if respRaw == nil {
		respRaw, err = resolver.Resolve(raw)
	}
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
	} else if rMatcher := e.rulesetMatcher.Load(); rMatcher != nil {
		if matchedRule := checkMsgAnswerRuleset(&respMsg, rMatcher); matchedRule != "" {
			if e.tryDelegateBypass(w, r, appName, uid) {
				return
			}
			e.standaloneBlock(w, r, "ruleset:"+matchedRule, appName, startTime)
			return
		}
		e.totalQueries.Add(1)
		elapsed := time.Since(startTime).Milliseconds()
		resolvedIP := ""
		if e.logCallback != nil {
			resolvedIP = extractResolvedIPs(&respMsg)
		}
		e.notifyLog(strings.TrimSuffix(r.Question[0].Name, "."), false, r.Question[0].Qtype, elapsed, appName, resolvedIP, "")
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

	// Use TTL=0 in standalone mode so Android netd's shared DNS cache does not
	// poison whitelisted apps with SafeSearch/YouTube restricted redirects.
	if r.Question[0].Qtype == dns.TypeA {
		rr, _ := dns.NewRR(fmt.Sprintf("%s 0 IN A %s", r.Question[0].Name, ip.String()))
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
	udpPC, err := net.ListenPacket("udp4", addr)
	if err != nil {
		return fmt.Errorf("bypass udp bind %s: %w", addr, err)
	}
	tcpLn, err := net.Listen("tcp4", addr)
	if err != nil {
		_ = udpPC.Close()
		return fmt.Errorf("bypass tcp bind %s: %w", addr, err)
	}

	udpServer := &dns.Server{PacketConn: udpPC, Handler: dns.HandlerFunc(e.serveBypassDNS)}
	tcpServer := &dns.Server{Listener: tcpLn, Handler: dns.HandlerFunc(e.serveBypassDNS)}

	e.mu.Lock()
	e.standaloneBypassUdp = udpServer
	e.standaloneBypassTcp = tcpServer
	e.mu.Unlock()

	go func() {
		if err := udpServer.ActivateAndServe(); err != nil {
			logf("Standalone bypass UDP stopped: %v", err)
		}
	}()
	go func() {
		if err := tcpServer.ActivateAndServe(); err != nil {
			logf("Standalone bypass TCP stopped: %v", err)
		}
	}()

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

	var respRaw []byte
	domain := strings.TrimSuffix(r.Question[0].Name, ".")
	if !strings.HasPrefix(appName, "Tailscale") {
		if tsResp, tsHandled, tsErr := e.resolveViaTailscaleDNS(domain, raw, false); tsHandled && tsErr == nil && len(tsResp) > 0 {
			respRaw = tsResp
		} else if tsHandled && tsErr != nil {
			logf("[Tailscale/DNS] Standalone DNS failed for %s (%v), falling back to configured resolver", domain, tsErr)
		}
	}
	if respRaw == nil {
		respRaw, err = resolver.Resolve(raw)
	}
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
	if uid == 0 || uid == uidUnknown {
		return false
	}
	e.wlMu.RLock()
	_, ok := e.whitelistedUIDs[uid]
	e.wlMu.RUnlock()
	return ok
}
