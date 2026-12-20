package tunnel

import (
	"encoding/binary"
	"net"
	"os"
	"testing"
	"time"

	"github.com/miekg/dns"
	"github.com/nqmgaming/blockads-tunnel/internal/packet"
)

func TestStartWireGuardDoesNotOverwriteResolver(t *testing.T) {
	// Start a local UDP DNS server acting as the user's configured resolver upstream.
	pc, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer pc.Close()

	mockHit := make(chan struct{}, 1)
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
			select {
			case mockHit <- struct{}{}:
			default:
			}
			resp := new(dns.Msg)
			resp.SetReply(&q)
			if len(q.Question) > 0 {
				resp.Answer = append(resp.Answer, &dns.A{
					Hdr: dns.RR_Header{Name: q.Question[0].Name, Rrtype: dns.TypeA, Class: dns.ClassINET, Ttl: 60},
					A:   net.IPv4(1, 2, 3, 4),
				})
			}
			out, _ := resp.Pack()
			_, _ = pc.WriteTo(out, addr)
		}
	}()

	e := NewEngine()
	e.SetDNS("PLAIN", pc.LocalAddr().String(), "", "")
	e.resolver = NewResolver(nil)
	e.resolver.Configure(ProtocolPlain, pc.LocalAddr().String(), "", "")

	r, w, err := os.Pipe()
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()
	defer w.Close()

	wgJSON := `{
		"interfaceConfig": {
			"privateKey": "uIaiNDW5Q6kWUSjF7/SMxbezdl/OtkHp67iSb2sq9nU=",
			"address": ["10.2.0.2/32", "2a07:b944::2:2/128"],
			"dns": ["10.2.0.1", "2a07:b944::2:1"]
		},
		"peers": [{
			"publicKey": "+GCl6umz6PgHnJGTeRgBtDqcM1CQd7Q0jwvUuPVKokM=",
			"endpoint": "192.0.2.1:51820",
			"allowedIPs": ["0.0.0.0/0", "::/0"]
		}]
	}`

	if err := e.startWireGuard(w, wgJSON); err != nil {
		t.Fatalf("startWireGuard failed: %v", err)
	}
	defer e.Stop()

	if e.wgDnsClient.Load() == nil {
		t.Fatal("expected wgDnsClient to be initialized")
	}

	// Verify e.resolver still points to our configured server rather than 10.2.0.1
	msg := new(dns.Msg)
	msg.SetQuestion("example.com.", dns.TypeA)
	msg.RecursionDesired = true
	raw, _ := msg.Pack()
	if _, err := e.resolver.Resolve(raw); err != nil {
		t.Fatalf("expected configured resolver to remain intact, got err: %v", err)
	}
	select {
	case <-mockHit:
	case <-time.After(1 * time.Second):
		t.Fatal("configured resolver did not receive query")
	}
}

func TestWireGuardSuppressAAAABehavior(t *testing.T) {
	r, w, err := os.Pipe()
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()
	defer w.Close()

	e := NewEngine()
	e.mu.Lock()
	e.running = true
	e.tunFile = w
	e.mu.Unlock()

	e.SetPreferredIPType("auto")
	e.wgSuppressAAAA.Store(true)

	msg := new(dns.Msg)
	msg.Id = 0x5555
	msg.SetQuestion("example.com.", dns.TypeAAAA)
	raw, _ := msg.Pack()

	qi := &DNSQueryInfo{
		SourceIP:      net.IPv4(100, 64, 100, 2).To4(),
		DestIP:        net.IPv4(100, 64, 100, 1).To4(),
		SourcePort:    50000,
		DestPort:      53,
		RawDNSPayload: raw,
		Domain:        "example.com",
		QueryType:     dns.TypeAAAA,
	}

	e.handleDNSQuery(qi)

	buf := make([]byte, 2048)
	n, err := r.Read(buf)
	if err != nil {
		t.Fatalf("expected suppressed AAAA response on TUN, got err: %v", err)
	}
	var resp dns.Msg
	if err := resp.Unpack(buf[28:n]); err != nil {
		t.Fatalf("unpack TUN DNS response failed: %v", err)
	}
	if resp.Rcode != dns.RcodeSuccess || len(resp.Answer) != 0 {
		t.Fatalf("expected empty NOERROR AAAA response, got rcode=%d answers=%d", resp.Rcode, len(resp.Answer))
	}
}

func TestWireGuardIPv6Probe(t *testing.T) {
	runProbeCase := func(t *testing.T, answerV4, answerV6 bool, wantSuppress bool) {
		t.Helper()
		ct := newChannelTUN(nil)
		defer ct.Close()

		wgDNS := newWgTunnelDNSClient(ct.Inject, []string{"10.2.0.2/32", "2a07:b944::2:2/128"}, []string{"10.2.0.1", "2a07:b944::2:1"})
		defer wgDNS.Close()
		ct.SetInboundInterceptor(wgDNS.HandleInbound)

		go func() {
			bufs := [][]byte{make([]byte, 2048)}
			sizes := make([]int, 1)
			for {
				n, err := ct.Read(bufs, sizes, 0)
				if err != nil || n == 0 {
					return
				}
				pkt := bufs[0][:sizes[0]]
				ver := pkt[0] >> 4
				if ver == 4 && answerV4 {
					srcIP := net.IP(append([]byte(nil), pkt[12:16]...))
					dstIP := net.IP(append([]byte(nil), pkt[16:20]...))
					srcPort := binary.BigEndian.Uint16(pkt[20:22])
					var q dns.Msg
					_ = q.Unpack(pkt[28:])
					resp := new(dns.Msg)
					resp.SetReply(&q)
					b, _ := resp.Pack()
					_, _ = ct.Write([][]byte{packet.BuildIPv4UDPPacket(dstIP, srcIP, 53, srcPort, b)}, 0)
				} else if ver == 6 && answerV6 {
					srcIP := net.IP(append([]byte(nil), pkt[8:24]...))
					dstIP := net.IP(append([]byte(nil), pkt[24:40]...))
					srcPort := binary.BigEndian.Uint16(pkt[40:42])
					var q dns.Msg
					_ = q.Unpack(pkt[48:])
					resp := new(dns.Msg)
					resp.SetReply(&q)
					b, _ := resp.Pack()
					_, _ = ct.Write([][]byte{packet.BuildIPv6UDPPacket(dstIP, srcIP, 53, srcPort, b)}, 0)
				}
			}
		}()

		e := NewEngine()
		e.wgDnsClient.Store(wgDNS)
		e.runWireGuardIPv6Probe(wgDNS)

		if got := e.wgSuppressAAAA.Load(); got != wantSuppress {
			t.Fatalf("wgSuppressAAAA = %v, want %v", got, wantSuppress)
		}
	}

	t.Run("IPv4 healthy and IPv6 blackholed sets suppress", func(t *testing.T) {
		runProbeCase(t, true, false, true)
	})
	t.Run("Both IPv4 and IPv6 healthy keeps dual-stack", func(t *testing.T) {
		runProbeCase(t, true, true, false)
	})
	t.Run("IPv4 down does not falsely suppress", func(t *testing.T) {
		runProbeCase(t, false, false, false)
	})
}

func TestSetUseWireGuardDNS(t *testing.T) {
	e := NewEngine()
	if e.shouldUseWireGuardDNS() {
		t.Fatal("expected shouldUseWireGuardDNS to default to false")
	}

	e.SetDNS("DOH", "1.1.1.1", "", "https://cloudflare-dns.com/dns-query")
	e.SetUseWireGuardDNS(true)
	if !e.shouldUseWireGuardDNS() {
		t.Fatal("expected shouldUseWireGuardDNS to be true when enabled under DOH")
	}

	e.SetDNS("DOQ", "94.140.14.14", "", "quic://dns.adguard-dns.com")
	if !e.shouldUseWireGuardDNS() {
		t.Fatal("expected shouldUseWireGuardDNS to stay true under DOQ")
	}

	e.SetDNS("PLAIN", "8.8.8.8", "", "")
	e.SetUseWireGuardDNS(false)
	if e.shouldUseWireGuardDNS() {
		t.Fatal("expected shouldUseWireGuardDNS to be false when disabled under PLAIN")
	}
}
