package dns

import (
	"crypto/tls"
	"io"
	"net"
	"net/http"
	"sync/atomic"
	"testing"
	"time"

	"github.com/apernet/quic-go/http3"
	odoh "github.com/cloudflare/odoh-go"
	miekgdns "github.com/miekg/dns"
)

func TestBenchmarkEncrypted(t *testing.T) {
	requireTrustedRoot(t)
	doh := startDoH(t, true, dohAnswer("192.0.2.1"))
	dot := startDoT(t, testCert, dotAnswer("192.0.2.1"))
	doq := startDoQ(t, "192.0.2.1")
	pc, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	h3 := &http3.Server{
		TLSConfig: &tls.Config{Certificates: []tls.Certificate{testCert}},
		Handler:   dohAnswer("192.0.2.1"),
	}
	go func() { _ = h3.Serve(pc) }()
	t.Cleanup(func() { h3.Close(); pc.Close() })
	for _, tc := range []struct{ protocol, primary, endpoint string }{
		{"DOH", "127.0.0.1", doh.URL + "/dns-query"},
		{"DOT", dot, ""},
		{"DOQ", "127.0.0.1", "quic://" + doq.addr},
		{"DOH3", "127.0.0.1", "h3://" + pc.LocalAddr().String() + "/dns-query"},
	} {
		t.Run(tc.protocol, func(t *testing.T) {
			if got := Benchmark(tc.protocol, tc.primary, tc.endpoint, "", time.Second); got < 1 {
				t.Fatalf("latency = %d", got)
			}
		})
	}
}

func TestBenchmarkHTTP3NoDowngrade(t *testing.T) {
	var tcpCalls atomic.Int32
	srv := startDoH(t, true, func(w http.ResponseWriter, r *http.Request) {
		tcpCalls.Add(1)
		dohAnswer("192.0.2.1")(w, r)
	})
	start := time.Now()
	got := Benchmark("DOH3", "127.0.0.1", srv.URL, "", 100*time.Millisecond)
	if got != -2 || tcpCalls.Load() != 0 || time.Since(start) > time.Second {
		t.Fatalf("expected bounded timeout without TCP; result=%d, TCP=%d, elapsed=%v", got, tcpCalls.Load(), time.Since(start))
	}
}

func TestBenchmarkODoH(t *testing.T) {
	key, err := odoh.CreateDefaultKeyPair()
	if err != nil {
		t.Fatal(err)
	}
	configs := odoh.CreateObliviousDoHConfigs([]odoh.ObliviousDoHConfig{key.Config})
	target := startDoH(t, true, func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/.well-known/odohconfigs" {
			t.Error("unexpected direct query to target")
		}
		_, _ = w.Write(configs.Marshal())
	})
	var calls atomic.Int32
	relay := startDoH(t, true, func(w http.ResponseWriter, r *http.Request) {
		calls.Add(1)
		body, _ := io.ReadAll(r.Body)
		msg, err := odoh.UnmarshalDNSMessage(body)
		if err != nil {
			t.Error(err)
			return
		}
		question, ctx, err := key.DecryptQuery(msg)
		var q miekgdns.Msg
		if err != nil || q.Unpack(question.DnsMessage) != nil {
			t.Error("invalid query")
			return
		}
		raw, _ := answerA("192.0.2.1")(&q).Pack()
		answer, err := ctx.EncryptResponse(odoh.CreateObliviousDNSResponse(raw, 0))
		if err != nil {
			t.Error(err)
			return
		}
		_, _ = w.Write(answer.Marshal())
	})
	if got := Benchmark("ODOH", "127.0.0.1", target.URL, relay.URL, time.Second); got < 1 || calls.Load() != 1 {
		t.Fatalf("latency = %d, relay calls = %d", got, calls.Load())
	}
}
