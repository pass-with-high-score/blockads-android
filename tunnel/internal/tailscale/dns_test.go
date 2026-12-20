package tailscale

import (
	"context"
	"net"
	"testing"
	"time"

	"github.com/miekg/dns"
)

func startMockDNSServer(t *testing.T, answerIP net.IP) (string, chan string) {
	t.Helper()
	pc, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("ListenPacket: %v", err)
	}
	t.Cleanup(func() { _ = pc.Close() })

	seen := make(chan string, 8)
	go func() {
		buf := make([]byte, 2048)
		for {
			n, addr, err := pc.ReadFrom(buf)
			if err != nil {
				return
			}
			var q dns.Msg
			if err := q.Unpack(buf[:n]); err != nil {
				continue
			}
			if len(q.Question) > 0 {
				seen <- q.Question[0].Name
			}
			resp := new(dns.Msg)
			resp.SetReply(&q)
			if len(q.Question) > 0 && q.Question[0].Qtype == dns.TypeA {
				resp.Answer = append(resp.Answer, &dns.A{
					Hdr: dns.RR_Header{Name: q.Question[0].Name, Rrtype: dns.TypeA, Class: dns.ClassINET, Ttl: 60},
					A:   answerIP,
				})
			}
			raw, _ := resp.Pack()
			_, _ = pc.WriteTo(raw, addr)
		}
	}()
	return pc.LocalAddr().String(), seen
}

func makeQuery(t *testing.T, name string) []byte {
	t.Helper()
	m := new(dns.Msg)
	m.SetQuestion(dns.Fqdn(name), dns.TypeA)
	m.RecursionDesired = true
	raw, err := m.Pack()
	if err != nil {
		t.Fatalf("Pack: %v", err)
	}
	return raw
}

func TestManagerDNSConfigDeltaAndMatching(t *testing.T) {
	st, err := NewState("")
	if err != nil {
		t.Fatalf("NewState: %v", err)
	}
	mgr := NewManager(st, nil)

	// Delta frame containing ONLY DNSConfig must be applied.
	mgr.handleMapResponse(&MapResponse{
		DNSConfig: &DNSConfig{
			Resolvers: []DNSResolver{{Addr: "192.168.1.53"}},
			Routes: map[string][]DNSResolver{
				"example.com.":      {{Addr: "10.0.0.1"}},
				"corp.example.com":  {{Addr: "10.0.0.2"}},
				"bypass.example.io": {},
			},
			ExtraRecords: []DNSRecord{
				{Name: "adguard.home.", Type: "A", Value: "192.168.1.10"},
			},
		},
	})

	if mgr.DNSConfigSnapshot() == nil {
		t.Fatal("expected DNSConfig delta to be stored")
	}

	// Longest suffix match
	r, ok := mgr.MatchDNSRoute("app.corp.example.com.")
	if !ok || len(r) != 1 || r[0].Addr != "10.0.0.2" {
		t.Fatalf("expected 10.0.0.2 for app.corp.example.com, got ok=%v resolvers=%v", ok, r)
	}
	r, ok = mgr.MatchDNSRoute("www.example.com")
	if !ok || len(r) != 1 || r[0].Addr != "10.0.0.1" {
		t.Fatalf("expected 10.0.0.1 for www.example.com, got ok=%v resolvers=%v", ok, r)
	}

	// Empty route explicitly bypasses global DNS
	r, ok = mgr.MatchDNSRoute("sub.bypass.example.io")
	if !ok || len(r) != 0 {
		t.Fatalf("expected empty bypass route, got ok=%v resolvers=%v", ok, r)
	}

	// ExtraRecords resolution
	if ip := mgr.ResolveMagicDNS("adguard.home"); ip == nil || ip.String() != "192.168.1.10" {
		t.Fatalf("expected ExtraRecord 192.168.1.10, got %v", ip)
	}

	// FallbackResolvers must never be promoted to global resolvers.
	mgr.handleMapResponse(&MapResponse{
		DNSConfig: &DNSConfig{
			Nameservers:       []string{"1.1.1.1"},
			FallbackResolvers: []DNSResolver{{Addr: "8.8.8.8"}},
		},
	})
	if got := mgr.GlobalDNSResolvers(); len(got) != 0 {
		t.Fatalf("expected no global resolvers when FallbackResolvers present without Resolvers, got %v", got)
	}

	// Legacy Nameservers without FallbackResolvers are used.
	mgr.handleMapResponse(&MapResponse{
		DNSConfig: &DNSConfig{
			Nameservers: []string{"192.168.1.53"},
		},
	})
	if got := mgr.GlobalDNSResolvers(); len(got) != 1 || got[0].Addr != "192.168.1.53" {
		t.Fatalf("expected legacy nameserver 192.168.1.53, got %v", got)
	}
}

func TestManagerResolveDNSEndToEnd(t *testing.T) {
	globalAddr, globalSeen := startMockDNSServer(t, net.IPv4(10, 10, 10, 10))
	splitAddr, splitSeen := startMockDNSServer(t, net.IPv4(192, 168, 1, 99))

	st, err := NewState("")
	if err != nil {
		t.Fatalf("NewState: %v", err)
	}
	mgr := NewManager(st, nil)
	mgr.handleMapResponse(&MapResponse{
		Node: &Node{
			ID:        1,
			Name:      "phone.ts.net.",
			Addresses: []string{"100.64.0.9/32"},
		},
		DNSConfig: &DNSConfig{
			Resolvers: []DNSResolver{{Addr: "100.64.0.9"}, {Addr: globalAddr}},
			Routes: map[string][]DNSResolver{
				"lan.internal": {{Addr: splitAddr}},
				"skip.me":      {},
			},
		},
	})

	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	// Split DNS route
	resp, handled, err := mgr.ResolveDNS(ctx, "nas.lan.internal", makeQuery(t, "nas.lan.internal"), true)
	if err != nil || !handled {
		t.Fatalf("split DNS failed: handled=%v err=%v", handled, err)
	}
	var msg dns.Msg
	if err := msg.Unpack(resp); err != nil {
		t.Fatalf("unpack split response: %v", err)
	}
	if len(msg.Answer) != 1 || msg.Answer[0].(*dns.A).A.String() != "192.168.1.99" {
		t.Fatalf("unexpected split answer: %v", msg.Answer)
	}
	<-splitSeen

	// splitOnly skips global resolver
	if _, handled, err := mgr.ResolveDNS(ctx, "public.example.org", makeQuery(t, "public.example.org"), true); handled || err != nil {
		t.Fatalf("expected splitOnly to skip global resolver, got handled=%v err=%v", handled, err)
	}

	// Global resolver skips self IP (100.64.0.9) and hits globalAddr
	resp, handled, err = mgr.ResolveDNS(ctx, "public.example.org", makeQuery(t, "public.example.org"), false)
	if err != nil || !handled {
		t.Fatalf("global DNS failed: handled=%v err=%v", handled, err)
	}
	var gmsg dns.Msg
	if err := gmsg.Unpack(resp); err != nil {
		t.Fatalf("unpack global response: %v", err)
	}
	if len(gmsg.Answer) != 1 || gmsg.Answer[0].(*dns.A).A.String() != "10.10.10.10" {
		t.Fatalf("unexpected global answer: %v", gmsg.Answer)
	}
	<-globalSeen

	// Empty bypass route returns handled=false even when splitOnly=false
	if _, handled, err := mgr.ResolveDNS(ctx, "a.skip.me", makeQuery(t, "a.skip.me"), false); handled || err != nil {
		t.Fatalf("expected empty bypass route to skip global DNS, got handled=%v err=%v", handled, err)
	}
}
