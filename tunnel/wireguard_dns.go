package tunnel

import (
	"net"
	"strings"
	"time"

	"github.com/miekg/dns"
)

// SetUseWireGuardDNS controls whether DNS queries in WireGuard mode are sent
// to the DNS server configured in the WireGuard/AmneziaWG profile instead of
// BlockAds' selected upstream DNS.
func (e *Engine) SetUseWireGuardDNS(enabled bool) {
	e.useWireGuardDNS.Store(enabled)
}

func (e *Engine) shouldUseWireGuardDNS() bool {
	return e.useWireGuardDNS.Load()
}

func (e *Engine) resolveViaWireGuardDNS(rawQuery []byte) ([]byte, error) {
	wgDNS := e.wgDnsClient.Load()
	if wgDNS == nil || !e.shouldUseWireGuardDNS() {
		return nil, nil
	}
	return wgDNS.Exchange(rawQuery, 2*time.Second)
}

func (e *Engine) startWireGuardIPv6Probe(wgDNS *wgTunnelDNSClient) {
	if wgDNS == nil || !wgDNS.HasIPv4Server() || !wgDNS.HasIPv6Server() {
		return
	}
	go e.runWireGuardIPv6Probe(wgDNS)
}

func (e *Engine) runWireGuardIPv6Probe(wgDNS *wgTunnelDNSClient) {
	msg := new(dns.Msg)
	msg.SetQuestion(".", dns.TypeNS)
	msg.RecursionDesired = true
	raw, err := msg.Pack()
	if err != nil {
		return
	}

	if _, err := wgDNS.ExchangeIPv4(raw, 3*time.Second); err != nil {
		logf("WireGuard IPv6 probe skipped (IPv4 DNS not ready): %v", err)
		return
	}

	_, ipv6Err := wgDNS.ExchangeIPv6(raw, 2500*time.Millisecond)
	if e.wgDnsClient.Load() != wgDNS {
		return
	}

	if ipv6Err != nil {
		e.wgSuppressAAAA.Store(true)
		logf("WireGuard IPv6 DNS unreachable while IPv4 is healthy; suppressing AAAA queries")
	} else {
		e.wgSuppressAAAA.Store(false)
		logf("WireGuard IPv6 DNS healthy; keeping dual-stack active")
	}
}

func firstIPv4DNS(servers []string) string {
	for _, s := range servers {
		trimmed := strings.TrimSpace(s)
		if trimmed == "" {
			continue
		}
		host := trimmed
		if h, _, err := net.SplitHostPort(trimmed); err == nil {
			host = h
		}
		if ip := net.ParseIP(host); ip != nil && ip.To4() != nil {
			return trimmed
		}
	}
	if len(servers) > 0 {
		return strings.TrimSpace(servers[0])
	}
	return ""
}
