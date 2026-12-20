package tunnel

import (
	"net"
	"sync"
	"testing"

	"github.com/miekg/dns"
)

func startStubUpstreamDNS(t *testing.T, answerIP string) string {
	t.Helper()
	pc, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen udp: %v", err)
	}
	srv := &dns.Server{
		PacketConn: pc,
		Handler: dns.HandlerFunc(func(w dns.ResponseWriter, r *dns.Msg) {
			resp := new(dns.Msg)
			resp.SetReply(r)
			if len(r.Question) > 0 {
				rr, _ := dns.NewRR(r.Question[0].Name + " 300 IN A " + answerIP)
				resp.Answer = append(resp.Answer, rr)
			}
			_ = w.WriteMsg(resp)
		}),
	}
	go func() { _ = srv.ActivateAndServe() }()
	t.Cleanup(func() { _ = srv.Shutdown() })
	return pc.LocalAddr().String()
}

type fakeDelegateChecker struct {
	mu      sync.Mutex
	calls   int
	lastUID int
	result  string
}

func (f *fakeDelegateChecker) CheckDelegateBypass(uid int) string {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.calls++
	f.lastUID = uid
	return f.result
}

type staticDomainChecker struct {
	blocked map[string]string
}

func (s *staticDomainChecker) IsBlocked(domain string) bool {
	_, ok := s.blocked[domain]
	return ok
}

func (s *staticDomainChecker) GetBlockReason(domain string) string {
	return s.blocked[domain]
}

func (s *staticDomainChecker) HasCustomRule(string) int { return -1 }

type captureLogCallback struct {
	mu     sync.Mutex
	events []delegateLogEvent
}

type delegateLogEvent struct {
	domain    string
	blocked   bool
	appName   string
	blockedBy string
}

func (c *captureLogCallback) OnDNSQuery(domain string, blocked bool, _ int, _ int64, appName, _, blockedBy string) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.events = append(c.events, delegateLogEvent{
		domain:    domain,
		blocked:   blocked,
		appName:   appName,
		blockedBy: blockedBy,
	})
}

func (c *captureLogCallback) last() delegateLogEvent {
	c.mu.Lock()
	defer c.mu.Unlock()
	if len(c.events) == 0 {
		return delegateLogEvent{}
	}
	return c.events[len(c.events)-1]
}

func TestForegroundDelegateBypassAllowsWithZeroTTL(t *testing.T) {
	upstream := startStubUpstreamDNS(t, "203.0.113.42")

	e := NewEngine()
	e.resolver = NewResolver(nil)
	e.resolver.Configure(ParseProtocol("PLAIN"), upstream, upstream, "")
	defer e.resolver.Shutdown()

	e.SetDomainChecker(&staticDomainChecker{
		blocked: map[string]string{"googleads.g.doubleclick.net": "ad"},
	})
	e.SetAppUidResolver(&countingPackageResolver{pkg: "com.google.android.gms"})
	logs := &captureLogCallback{}
	e.SetLogCallback(logs)

	delegate := &fakeDelegateChecker{result: "com.whitelisted.game"}
	e.SetForegroundDelegateChecker(delegate)
	e.SetWhitelistedUIDs("10444")

	q := new(dns.Msg)
	q.SetQuestion("googleads.g.doubleclick.net.", dns.TypeA)
	raw, err := q.Pack()
	if err != nil {
		t.Fatal(err)
	}

	// 1. Delegate UID (GMS = 10123) while whitelisted game is focused -> allowed with TTL=0.
	respRaw := e.handleUidDNSMessage(10123, raw, &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 55555})
	var resp dns.Msg
	if err := resp.Unpack(respRaw); err != nil {
		t.Fatalf("unpack: %v", err)
	}
	if len(resp.Answer) != 1 {
		t.Fatalf("answers = %d, want 1", len(resp.Answer))
	}
	aRec, ok := resp.Answer[0].(*dns.A)
	if !ok || aRec.A.String() != "203.0.113.42" {
		t.Fatalf("answer = %v, want 203.0.113.42", resp.Answer[0])
	}
	if aRec.Hdr.Ttl != 0 {
		t.Fatalf("TTL = %d, want 0 to isolate Android netd cache", aRec.Hdr.Ttl)
	}
	ev := logs.last()
	if ev.blocked || ev.blockedBy != "app_whitelist_delegate:com.whitelisted.game" || ev.appName != "com.google.android.gms" {
		t.Fatalf("unexpected log event: %+v", ev)
	}

	// 2. When foreground app is NOT whitelisted (checker returns "") -> blocked as usual.
	delegate.result = ""
	respRaw2 := e.handleUidDNSMessage(10123, raw, &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 55556})
	var resp2 dns.Msg
	if err := resp2.Unpack(respRaw2); err != nil {
		t.Fatalf("unpack blocked: %v", err)
	}
	if len(resp2.Answer) != 1 || resp2.Answer[0].(*dns.A).A.String() != "0.0.0.0" {
		t.Fatalf("expected 0.0.0.0 block, got %v", resp2.Answer)
	}
	if !logs.last().blocked {
		t.Fatalf("expected blocked=true log event, got %+v", logs.last())
	}

	// 3. Firewall block must NEVER be bypassed by foreground delegate checker.
	delegate.result = "com.whitelisted.game"
	e.SetFirewallChecker(&fakeFirewall{block: map[string]bool{"com.google.android.gms": true}})
	respRaw3 := e.handleUidDNSMessage(10123, raw, &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 55557})
	var resp3 dns.Msg
	if err := resp3.Unpack(respRaw3); err != nil {
		t.Fatalf("unpack firewall: %v", err)
	}
	if len(resp3.Answer) != 1 || resp3.Answer[0].(*dns.A).A.String() != "0.0.0.0" {
		t.Fatalf("expected firewall block, got %v", resp3.Answer)
	}
	if logs.last().blockedBy != "firewall" {
		t.Fatalf("expected blockedBy=firewall, got %+v", logs.last())
	}
}

func TestForegroundDelegateBypassSkippedWhenNoWhitelistConfigured(t *testing.T) {
	e := NewEngine()
	e.SetDomainChecker(&staticDomainChecker{
		blocked: map[string]string{"ads.example.com": "ad"},
	})
	delegate := &fakeDelegateChecker{result: "com.whitelisted.game"}
	e.SetForegroundDelegateChecker(delegate)
	// No whitelisted UIDs configured.

	q := new(dns.Msg)
	q.SetQuestion("ads.example.com.", dns.TypeA)
	raw, _ := q.Pack()

	_ = e.handleUidDNSMessage(0, raw, &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 55558})
	if delegate.calls != 0 {
		t.Fatalf("delegate checker called %d times with empty whitelist, want 0", delegate.calls)
	}
}

func TestUnknownUIDDoesNotTriggerDelegateBypassButRootUIDZeroDoes(t *testing.T) {
	upstream := startStubUpstreamDNS(t, "203.0.113.55")

	e := NewEngine()
	e.resolver = NewResolver(nil)
	e.resolver.Configure(ParseProtocol("PLAIN"), upstream, upstream, "")
	defer e.resolver.Shutdown()

	e.SetDomainChecker(&staticDomainChecker{
		blocked: map[string]string{"ads.example.com": "ad"},
	})
	delegate := &fakeDelegateChecker{result: "com.whitelisted.game"}
	e.SetForegroundDelegateChecker(delegate)
	e.SetWhitelistedUIDs("10444")

	q := new(dns.Msg)
	q.SetQuestion("ads.example.com.", dns.TypeA)
	raw, _ := q.Pack()

	// 1. Unknown UID sentinel (failed sock_diag lookup) must NOT invoke delegate bypass.
	respUnknownRaw := e.handleUidDNSMessage(uidUnknown, raw, &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 55560})
	if delegate.calls != 0 {
		t.Fatalf("delegate checker called %d times for uidUnknown, want 0", delegate.calls)
	}
	var respUnknown dns.Msg
	if err := respUnknown.Unpack(respUnknownRaw); err != nil {
		t.Fatalf("unpack unknown: %v", err)
	}
	if len(respUnknown.Answer) != 1 || respUnknown.Answer[0].(*dns.A).A.String() != "0.0.0.0" {
		t.Fatalf("expected 0.0.0.0 block for uidUnknown, got %v", respUnknown.Answer)
	}

	// 2. Confirmed root / netd UID 0 DOES invoke delegate bypass and returns TTL=0.
	respRootRaw := e.handleUidDNSMessage(0, raw, &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 55561})
	if delegate.calls != 1 || delegate.lastUID != 0 {
		t.Fatalf("delegate calls=%d lastUID=%d, want calls=1 lastUID=0", delegate.calls, delegate.lastUID)
	}
	var respRoot dns.Msg
	if err := respRoot.Unpack(respRootRaw); err != nil {
		t.Fatalf("unpack root: %v", err)
	}
	if len(respRoot.Answer) != 1 || respRoot.Answer[0].(*dns.A).A.String() != "203.0.113.55" || respRoot.Answer[0].Header().Ttl != 0 {
		t.Fatalf("expected 203.0.113.55 TTL=0 for confirmed UID 0 delegate, got %v", respRoot.Answer)
	}
}
