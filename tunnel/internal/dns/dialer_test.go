package dns

import (
	"context"
	"errors"
	"net"
	"net/http"
	"sync/atomic"
	"testing"
	"time"

	miekgdns "github.com/miekg/dns"
)

func TestDialCandidatesStaggersWhenPrimaryStalls(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()

	var primaryCancelled atomic.Bool
	dial := func(dialCtx context.Context, _, addr string) (net.Conn, error) {
		if addr == "1.1.1.1:443" {
			<-dialCtx.Done()
			primaryCancelled.Store(true)
			return nil, dialCtx.Err()
		}
		c1, c2 := net.Pipe()
		t.Cleanup(func() { _ = c2.Close() })
		return c1, nil
	}

	start := time.Now()
	conn, err := dialCandidates(ctx, dial, "tcp", []string{"1.1.1.1", "2606:4700:4700::1111"}, "443", 50*time.Millisecond)
	elapsed := time.Since(start)
	if err != nil {
		t.Fatalf("dialCandidates: %v", err)
	}
	_ = conn.Close()

	if elapsed < 40*time.Millisecond || elapsed > 500*time.Millisecond {
		t.Fatalf("elapsed = %v, expected staggered IPv6 win around 50ms", elapsed)
	}
	deadline := time.Now().Add(500 * time.Millisecond)
	for !primaryCancelled.Load() && time.Now().Before(deadline) {
		time.Sleep(5 * time.Millisecond)
	}
	if !primaryCancelled.Load() {
		t.Fatal("stalled primary dial was not cancelled after secondary won")
	}
}

func TestDialCandidatesFastFallbackOnImmediateError(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()

	dial := func(_ context.Context, _, addr string) (net.Conn, error) {
		if addr == "1.1.1.1:443" {
			return nil, errors.New("network is unreachable")
		}
		c1, c2 := net.Pipe()
		t.Cleanup(func() { _ = c2.Close() })
		return c1, nil
	}

	start := time.Now()
	conn, err := dialCandidates(ctx, dial, "tcp", []string{"1.1.1.1", "2606:4700:4700::1111"}, "443", 2*time.Second)
	elapsed := time.Since(start)
	if err != nil {
		t.Fatalf("dialCandidates: %v", err)
	}
	_ = conn.Close()

	if elapsed > 300*time.Millisecond {
		t.Fatalf("elapsed = %v, should fall back immediately without waiting for stagger", elapsed)
	}
}

func TestDoHTimeoutRotatesStaleHTTPClient(t *testing.T) {
	origTimeout := queryTimeoutDoH
	queryTimeoutDoH = 150 * time.Millisecond
	t.Cleanup(func() { queryTimeoutDoH = origTimeout })

	var stall atomic.Bool
	stall.Store(true)
	answer := dohAnswer("192.0.2.99")
	srv := startDoH(t, true, func(w http.ResponseWriter, req *http.Request) {
		if stall.Load() {
			select {
			case <-req.Context().Done():
			case <-time.After(1 * time.Second):
			}
			return
		}
		answer(w, req)
	})

	r := NewResolver(nil)
	defer r.Shutdown()

	before := r.getHTTPClient()
	if _, err := r.queryDoH(query(t, "example.com", miekgdns.TypeA), srv.URL); err == nil {
		t.Fatal("expected timeout error from stalled DoH server")
	}
	after := r.getHTTPClient()
	if after == before {
		t.Fatal("httpClient was not rotated after DoH timeout")
	}

	// Cooldown prevents a concurrent burst of timeouts from thrashing new transports.
	if r.rotateHTTPClient(staleHTTPResetCooldown) {
		t.Fatal("rotateHTTPClient should respect cooldown immediately after rotation")
	}

	stall.Store(false)
	resp, err := r.queryDoH(query(t, "example.com", miekgdns.TypeA), srv.URL)
	if err != nil {
		t.Fatalf("subsequent queryDoH after rotation failed: %v", err)
	}
	if ip := firstA(t, resp); ip != "192.0.2.99" {
		t.Fatalf("answer = %s, want 192.0.2.99", ip)
	}
}

func TestDoHBodyReadTimeoutRotatesHTTPClient(t *testing.T) {
	origTimeout := queryTimeoutDoH
	queryTimeoutDoH = 150 * time.Millisecond
	t.Cleanup(func() { queryTimeoutDoH = origTimeout })

	srv := startDoH(t, true, func(w http.ResponseWriter, req *http.Request) {
		w.Header().Set("Content-Type", "application/dns-message")
		w.WriteHeader(http.StatusOK)
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
		select {
		case <-req.Context().Done():
		case <-time.After(1 * time.Second):
		}
	})

	r := NewResolver(nil)
	defer r.Shutdown()

	before := r.getHTTPClient()
	if _, err := r.queryDoH(query(t, "example.com", miekgdns.TypeA), srv.URL); err == nil {
		t.Fatal("expected timeout error during DoH body read")
	}
	after := r.getHTTPClient()
	if after == before {
		t.Fatal("httpClient was not rotated after DoH body read timeout")
	}
}

func TestResetConnectionsRotatesH3Client(t *testing.T) {
	r := NewResolver(nil)
	defer r.Shutdown()

	before := r.getH3Client()
	r.ResetConnections()
	after := r.getH3Client()
	if before == nil || after == nil || after == before {
		t.Fatal("ResetConnections did not rotate h3Client")
	}
}

func TestProtectedDialerChecksProxyForEveryCandidate(t *testing.T) {
	r := NewResolver(nil)
	defer r.Shutdown()

	var dialedIPs []string
	r.SetProxyDialer(func(targetIP net.IP, targetPort int) (net.Conn, bool, error) {
		dialedIPs = append(dialedIPs, targetIP.String())
		if targetIP.To4() != nil {
			return nil, true, errors.New("ipv4 proxy refused")
		}
		c1, c2 := net.Pipe()
		t.Cleanup(func() { _ = c2.Close() })
		return c1, true, nil
	})

	d := &protectedDialer{resolver: r}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()

	conn, err := d.DialContext(ctx, "tcp", "cloudflare-dns.com:443")
	if err != nil {
		t.Fatalf("DialContext via proxy candidates failed: %v", err)
	}
	_ = conn.Close()

	if len(dialedIPs) < 2 {
		t.Fatalf("expected proxy dialer to be invoked for both IPv4 and IPv6 candidates, got %v", dialedIPs)
	}
}
