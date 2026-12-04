package wireguard

import (
	"bytes"
	"encoding/binary"
	"net"
	"os"
	"testing"
	"time"

	"github.com/miekg/dns"
	"github.com/nqmgaming/blockads-tunnel/internal/packet"
)

func buildTestDNSQuery(id uint16, name string, qtype uint16) []byte {
	msg := new(dns.Msg)
	msg.SetQuestion(name, qtype)
	msg.Id = id
	msg.RecursionDesired = true
	b, _ := msg.Pack()
	return b
}

func buildTestDNSReply(req []byte, answerIP net.IP) []byte {
	var q dns.Msg
	_ = q.Unpack(req)
	resp := new(dns.Msg)
	resp.SetReply(&q)
	resp.RecursionAvailable = true
	if len(q.Question) > 0 && answerIP != nil {
		question := q.Question[0]
		if v4 := answerIP.To4(); v4 != nil && question.Qtype == dns.TypeA {
			resp.Answer = append(resp.Answer, &dns.A{
				Hdr: dns.RR_Header{Name: question.Name, Rrtype: dns.TypeA, Class: dns.ClassINET, Ttl: 60},
				A:   v4,
			})
		} else if v6 := answerIP.To16(); v6 != nil && question.Qtype == dns.TypeAAAA {
			resp.Answer = append(resp.Answer, &dns.AAAA{
				Hdr:  dns.RR_Header{Name: question.Name, Rrtype: dns.TypeAAAA, Class: dns.ClassINET, Ttl: 60},
				AAAA: v6,
			})
		}
	}
	b, _ := resp.Pack()
	return b
}

func verifyIPv4UDPChecksum(t *testing.T, pkt []byte) {
	t.Helper()
	if len(pkt) < packet.IPv4HeaderSize+packet.UDPHeaderSize {
		t.Fatalf("packet too short: %d", len(pkt))
	}
	csum := binary.BigEndian.Uint16(pkt[packet.IPv4HeaderSize+6 : packet.IPv4HeaderSize+8])
	if csum == 0 {
		t.Fatal("expected non-zero IPv4 UDP checksum")
	}
	udpLen := int(binary.BigEndian.Uint16(pkt[packet.IPv4HeaderSize+4 : packet.IPv4HeaderSize+6]))
	expected := ipv4UDPChecksum(pkt[12:16], pkt[16:20], pkt[packet.IPv4HeaderSize:], udpLen)
	if csum != expected {
		t.Fatalf("UDP checksum = 0x%04x, want 0x%04x", csum, expected)
	}
}

func TestTunnelDNSClientIPv4ExchangeAndIntercept(t *testing.T) {
	r, w, err := os.Pipe()
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()
	defer w.Close()

	ct := NewChannelTUN(w)
	defer ct.Close()

	client := NewTunnelDNSClient(ct.Inject, []string{"10.2.0.2/32", "2a07:b944::2:2/128"}, []string{"10.2.0.1", "2a07:b944::2:1"})
	if client == nil {
		t.Fatal("expected non-nil TunnelDNSClient")
	}
	defer client.Close()
	ct.SetInboundInterceptor(client.HandleInbound)

	// Simulate WireGuard peer reading outbound TUN packet and returning decrypted DNS reply via ct.Write
	go func() {
		bufs := [][]byte{make([]byte, 2048)}
		sizes := make([]int, 1)
		n, readErr := ct.Read(bufs, sizes, 16)
		if readErr != nil || n != 1 {
			return
		}
		outPkt := bufs[0][16 : 16+sizes[0]]
		verifyIPv4UDPChecksum(t, outPkt)

		srcIP := net.IP(append([]byte(nil), outPkt[12:16]...))
		dstIP := net.IP(append([]byte(nil), outPkt[16:20]...))
		srcPort := binary.BigEndian.Uint16(outPkt[20:22])
		dstPort := binary.BigEndian.Uint16(outPkt[22:24])
		if !srcIP.Equal(net.IPv4(10, 2, 0, 2)) || !dstIP.Equal(net.IPv4(10, 2, 0, 1)) || dstPort != 53 {
			t.Errorf("unexpected outbound IPv4 DNS packet: %s:%d -> %s:%d", srcIP, srcPort, dstIP, dstPort)
			return
		}

		dnsReply := buildTestDNSReply(outPkt[28:], net.IPv4(93, 184, 216, 34))
		inPkt := packet.BuildIPv4UDPPacket(dstIP, srcIP, 53, srcPort, dnsReply)

		// Also write an unrelated non-DNS packet to make sure it passes through to realTUN
		unrelated := packet.BuildIPv4UDPPacket(net.IPv4(1, 1, 1, 1), srcIP, 443, 55555, []byte("hello"))

		offset := 16
		b1 := append(make([]byte, offset), inPkt...)
		b2 := append(make([]byte, offset), unrelated...)
		_, _ = ct.Write([][]byte{b1, b2}, offset)
	}()

	req := buildTestDNSQuery(0x1234, "example.com.", dns.TypeA)
	respBytes, err := client.Exchange(req, 2*time.Second)
	if err != nil {
		t.Fatalf("Exchange failed: %v", err)
	}

	var respMsg dns.Msg
	if err := respMsg.Unpack(respBytes); err != nil {
		t.Fatalf("Unpack response failed: %v", err)
	}
	if respMsg.Id != 0x1234 || len(respMsg.Answer) != 1 {
		t.Fatalf("unexpected DNS response: id=0x%04x answers=%d", respMsg.Id, len(respMsg.Answer))
	}

	// Verify only the unrelated packet reached realTUN (DNS response was intercepted)
	readBuf := make([]byte, 2048)
	n, err := r.Read(readBuf)
	if err != nil {
		t.Fatalf("read from realTUN pipe: %v", err)
	}
	if !bytes.HasSuffix(readBuf[:n], []byte("hello")) {
		t.Fatalf("expected unrelated packet on realTUN, got len=%d", n)
	}
}

func TestTunnelDNSClientIPv6ExchangeAndOrder(t *testing.T) {
	ct := NewChannelTUN(nil)
	defer ct.Close()

	client := NewTunnelDNSClient(ct.Inject, []string{"10.2.0.2/32", "2a07:b944::2:2/128"}, []string{"10.2.0.1", "2a07:b944::2:1"})
	if !client.HasIPv4Server() || !client.HasIPv6Server() {
		t.Fatal("expected both IPv4 and IPv6 servers")
	}
	defer client.Close()
	ct.SetInboundInterceptor(client.HandleInbound)

	// Drop IPv4 packets, answer IPv6 packets
	go func() {
		bufs := [][]byte{make([]byte, 2048)}
		sizes := make([]int, 1)
		for {
			n, err := ct.Read(bufs, sizes, 0)
			if err != nil || n == 0 {
				return
			}
			pkt := bufs[0][:sizes[0]]
			if pkt[0]>>4 != 6 {
				continue // drop IPv4
			}
			srcIP := net.IP(append([]byte(nil), pkt[8:24]...))
			dstIP := net.IP(append([]byte(nil), pkt[24:40]...))
			srcPort := binary.BigEndian.Uint16(pkt[40:42])
			reply := buildTestDNSReply(pkt[48:], net.ParseIP("2606:2800:220:1:248:1893:25c8:1946"))
			inPkt := packet.BuildIPv6UDPPacket(dstIP, srcIP, 53, srcPort, reply)
			_, _ = ct.Write([][]byte{inPkt}, 0)
		}
	}()

	req := buildTestDNSQuery(0xABCD, "example.com.", dns.TypeAAAA)
	respBytes, err := client.ExchangeIPv6(req, 2*time.Second)
	if err != nil {
		t.Fatalf("ExchangeIPv6 failed: %v", err)
	}
	var respMsg dns.Msg
	if err := respMsg.Unpack(respBytes); err != nil {
		t.Fatal(err)
	}
	if respMsg.Id != 0xABCD || len(respMsg.Answer) != 1 {
		t.Fatalf("unexpected IPv6 DNS response: id=0x%04x answers=%d", respMsg.Id, len(respMsg.Answer))
	}
}

func TestTunnelDNSClientTimeoutAndClose(t *testing.T) {
	ct := NewChannelTUN(nil)
	defer ct.Close()

	client := NewTunnelDNSClient(ct.Inject, []string{"10.2.0.2/32"}, []string{"10.2.0.1"})
	defer client.Close()

	req := buildTestDNSQuery(0x0042, "timeout.test.", dns.TypeA)
	if _, err := client.Exchange(req, 120*time.Millisecond); err == nil {
		t.Fatal("expected timeout error")
	}

	// Non-matching packet should return false
	nonMatch := packet.BuildIPv4UDPPacket(net.IPv4(10, 2, 0, 1), net.IPv4(10, 2, 0, 2), 53, 59999, req)
	if client.HandleInbound(nonMatch) {
		t.Fatal("expected HandleInbound=false when no pending query matches")
	}

	// Close unblocks pending Exchange immediately
	errCh := make(chan error, 1)
	go func() {
		_, err := client.Exchange(req, 5*time.Second)
		errCh <- err
	}()
	time.Sleep(30 * time.Millisecond)
	client.Close()
	select {
	case err := <-errCh:
		if err == nil {
			t.Fatal("expected error after Close")
		}
	case <-time.After(1 * time.Second):
		t.Fatal("Close did not unblock Exchange")
	}
}
