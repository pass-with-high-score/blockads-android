package dns

import (
	"context"
	"net"
	"slices"
	"syscall"
	"testing"
	"time"

	miekgdns "github.com/miekg/dns"
)

func TestBenchmarkAlternateAddress(t *testing.T) {
	ips := benchmarkIPs("dns.google", nil)
	got, err := benchmarkDial(t.Context(), ips, "dns.google", func(_ context.Context, ip string) (string, error) {
		if ip == "8.8.4.4" {
			return ip, nil
		}
		return "", syscall.ECONNREFUSED
	})
	if err != nil || got != "8.8.4.4" {
		t.Fatalf("alternate = %s, err = %v", got, err)
	}
}

func TestBenchmarkGoogleAddresses(t *testing.T) {
	ips := benchmarkIPs("dns.google", nil)
	for _, ip := range []string{"8.8.8.8", "8.8.4.4", "2001:4860:4860::8888", "2001:4860:4860::8844"} {
		if !slices.Contains(ips, ip) {
			t.Errorf("missing %s in %v", ip, ips)
		}
	}
}

func TestBenchmarkRefused(t *testing.T) {
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	addr := l.Addr().String()
	l.Close()
	if got := Benchmark("DOT", addr, "", "", time.Second); got != -3 {
		t.Fatalf("refused socket scored %d", got)
	}
}

func TestBenchmarkPlain(t *testing.T) {
	srv := startUDP(t, answerA("192.0.2.1"))
	if got := Benchmark("PLAIN", srv.addr, "", "", time.Second); got < 1 {
		t.Fatalf("latency = %d", got)
	}
	if got := srv.count.Load(); got != 1 {
		t.Fatalf("queries = %d, want 1 per native call", got)
	}
}

func TestBenchmarkRejectsFailures(t *testing.T) {
	srv := startUDP(t, func(q *miekgdns.Msg) *miekgdns.Msg {
		return new(miekgdns.Msg).SetRcode(q, miekgdns.RcodeServerFailure)
	})
	if got := Benchmark("PLAIN", srv.addr, "", "", time.Second); got != -1 {
		t.Fatalf("SERVFAIL scored %d", got)
	}
	if got := Benchmark("unknown", srv.addr, "", "", time.Second); got != -1 || srv.count.Load() != 1 {
		t.Fatal("unknown protocol must not fall back to UDP")
	}
}

func TestBenchmarkRequiresMatchingAnswer(t *testing.T) {
	q := new(miekgdns.Msg).SetQuestion("example.com.", miekgdns.TypeA)
	for name, change := range map[string]func(*miekgdns.Msg){
		"id":        func(m *miekgdns.Msg) { m.Id++ },
		"truncated": func(m *miekgdns.Msg) { m.Truncated = true },
		"no answer": func(m *miekgdns.Msg) { m.Answer = nil },
		"unrelated": func(m *miekgdns.Msg) { m.Answer[0].Header().Name = "other.example." },
	} {
		m := answerA("192.0.2.1")(q)
		change(m)
		raw, err := m.Pack()
		if err != nil || validBenchmarkAnswer(q, raw) {
			t.Errorf("%s: expected rejection, pack error=%v", name, err)
		}
	}
}
