//go:build linux

package tunnel

import (
	"encoding/binary"
	"net"
	"testing"
	"unsafe"

	"github.com/miekg/dns"
	"golang.org/x/sys/unix"
)

func TestParseOrigDst6(t *testing.T) {
	ip := net.ParseIP("2001:4860:4860::8888").To16()
	if ip == nil {
		t.Fatal("failed to parse test IPv6")
	}

	rawAddr := make([]byte, 28)
	binary.LittleEndian.PutUint16(rawAddr[0:2], unix.AF_INET6)
	binary.BigEndian.PutUint16(rawAddr[2:4], 53)
	copy(rawAddr[8:24], ip)

	hdrLen := unix.CmsgLen(0)
	cmsg := make([]byte, unix.CmsgSpace(len(rawAddr)))
	hdr := (*unix.Cmsghdr)(unsafe.Pointer(&cmsg[0]))
	hdr.Level = unix.IPPROTO_IPV6
	hdr.Type = unix.IPV6_ORIGDSTADDR
	hdr.SetLen(unix.CmsgLen(len(rawAddr)))
	copy(cmsg[hdrLen:], rawAddr)

	got, err := parseOrigDst6(cmsg, "")
	if err != nil {
		t.Fatalf("parseOrigDst6 failed: %v", err)
	}
	if !got.IP.Equal(ip) {
		t.Fatalf("got IP %v, want %v", got.IP, ip)
	}
	if got.Port != 53 {
		t.Fatalf("got port %d, want 53", got.Port)
	}
}

func TestParseOrigDst4(t *testing.T) {
	ip := net.IPv4(8, 8, 8, 8).To4()

	rawAddr := make([]byte, 16)
	binary.LittleEndian.PutUint16(rawAddr[0:2], unix.AF_INET)
	binary.BigEndian.PutUint16(rawAddr[2:4], 53)
	copy(rawAddr[4:8], ip)

	hdrLen := unix.CmsgLen(0)
	cmsg := make([]byte, unix.CmsgSpace(len(rawAddr)))
	hdr := (*unix.Cmsghdr)(unsafe.Pointer(&cmsg[0]))
	hdr.Level = unix.SOL_IP
	hdr.Type = unix.IP_ORIGDSTADDR
	hdr.SetLen(unix.CmsgLen(len(rawAddr)))
	copy(cmsg[hdrLen:], rawAddr)

	got, err := parseOrigDst4(cmsg)
	if err != nil {
		t.Fatalf("parseOrigDst4 failed: %v", err)
	}
	if !got.IP.Equal(ip) {
		t.Fatalf("got IP %v, want %v", got.IP, ip)
	}
	if got.Port != 53 {
		t.Fatalf("got port %d, want 53", got.Port)
	}
}

func TestParseInetDiagMsg(t *testing.T) {
	msg := make([]byte, inetDiagMsgMinSize)
	msg[0] = unix.AF_INET6
	binary.BigEndian.PutUint16(msg[4:6], 45123)
	binary.BigEndian.PutUint16(msg[6:8], 53)
	binary.LittleEndian.PutUint32(msg[64:68], 10348)

	uid, sport, dport, ok := parseInetDiagMsg(msg)
	if !ok {
		t.Fatal("parseInetDiagMsg returned !ok")
	}
	if uid != 10348 || sport != 45123 || dport != 53 {
		t.Fatalf("got uid=%d sport=%d dport=%d, want 10348/45123/53", uid, sport, dport)
	}

	if _, _, _, ok := parseInetDiagMsg(msg[:10]); ok {
		t.Fatal("expected !ok for short payload")
	}
}

func TestTproxyWhitelistAndValidation(t *testing.T) {
	relay := NewTproxyDns6()
	if relay.IsRunning() {
		t.Fatal("new relay should not be running")
	}
	relay.SetWhitelistUIDs("10348, 10511, invalid, 0, -5")
	if !relay.isWhitelistedUID(10348) || !relay.isWhitelistedUID(10511) {
		t.Fatal("expected 10348 and 10511 to be whitelisted")
	}
	if relay.isWhitelistedUID(0) || relay.isWhitelistedUID(10999) {
		t.Fatal("unexpected whitelisted UID")
	}
	if err := relay.Start(0, "127.0.0.1:15353"); err == nil {
		relay.Stop()
		t.Fatal("expected error for invalid port 0")
	}
	if err := relay.StartDual(15355, "", "127.0.0.1:15356", true); err == nil {
		relay.Stop()
		t.Fatal("expected error for empty forwardAddr")
	}
	if err := relay.StartDualWithUID(15355, "", true); err == nil {
		relay.Stop()
		t.Fatal("expected error for empty uidForwardAddr")
	}
	relay.Stop()
}

func TestEngineHotReloadWhitelistedUIDs(t *testing.T) {
	eng := NewEngine()
	eng.SetWhitelistedUIDs("10459, 10511, bad, 0")
	if !eng.isWhitelistedUID(10459) || !eng.isWhitelistedUID(10511) {
		t.Fatal("expected 10459 and 10511 to be whitelisted")
	}
	if eng.isWhitelistedUID(0) || eng.isWhitelistedUID(10999) {
		t.Fatal("unexpected whitelisted UID")
	}
	// Removing 10459 must take effect immediately without restart.
	eng.SetWhitelistedUIDs("10511")
	if eng.isWhitelistedUID(10459) {
		t.Fatal("expected 10459 to be removed immediately after hot-reload")
	}
	if !eng.isWhitelistedUID(10511) {
		t.Fatal("expected 10511 to remain whitelisted")
	}
	eng.SetWhitelistedUIDs("")
	if eng.isWhitelistedUID(10511) {
		t.Fatal("expected whitelist to be empty after clearing")
	}
}

func TestIsCarrierSystemDNSQuery(t *testing.T) {
	makeQuery := func(name string, qtype uint16) []byte {
		m := new(dns.Msg)
		m.SetQuestion(dns.Fqdn(name), qtype)
		raw, err := m.Pack()
		if err != nil {
			t.Fatal(err)
		}
		return raw
	}

	if !isCarrierSystemDNSQuery(makeQuery("ipv4only.arpa", dns.TypeAAAA)) {
		t.Fatal("expected ipv4only.arpa AAAA to be carrier system query")
	}
	if !isCarrierSystemDNSQuery(makeQuery("IPV4ONLY.ARPA", dns.TypeA)) {
		t.Fatal("expected uppercase IPV4ONLY.ARPA to be carrier system query")
	}
	if !isCarrierSystemDNSQuery(makeQuery("ims.mnc003.mcc260.3gppnetwork.org", dns.TypeNAPTR)) {
		t.Fatal("expected *.3gppnetwork.org to be carrier system query")
	}
	if isCarrierSystemDNSQuery(makeQuery("googleads.g.doubleclick.net", dns.TypeAAAA)) {
		t.Fatal("expected ad domain NOT to be carrier system query")
	}
	if isCarrierSystemDNSQuery(makeQuery("example.com", dns.TypeA)) {
		t.Fatal("expected example.com NOT to be carrier system query")
	}
	if isCarrierSystemDNSQuery([]byte{1, 2, 3}) {
		t.Fatal("expected malformed bytes NOT to match")
	}
}

func TestUIDFrameAuthAndClientIP(t *testing.T) {
	tokenHex := "0123456789abcdef"
	tok := parseUIDToken(tokenHex)
	if len(tok) != uidTokenLen {
		t.Fatalf("parsed token len = %d, want %d", len(tok), uidTokenLen)
	}
	clientIP := net.ParseIP("192.168.1.55")
	hdr := encodeUIDFrameHeader(tok, 10348, clientIP)
	if len(hdr) != uidAuthFrameHeaderLen {
		t.Fatalf("BDU2 header len = %d, want %d", len(hdr), uidAuthFrameHeaderLen)
	}

	// Valid token passes and preserves UID + original client IP.
	uid, gotIP, hdrLen, ok := decodeUIDFrameHeader(hdr, tok)
	if !ok || uid != 10348 || hdrLen != uidAuthFrameHeaderLen || !gotIP.Equal(clientIP) {
		t.Fatalf("decode valid BDU2: ok=%v uid=%d hdrLen=%d ip=%v", ok, uid, hdrLen, gotIP)
	}

	// Wrong token is rejected.
	badTok := parseUIDToken("fedcba9876543210")
	if _, _, _, ok := decodeUIDFrameHeader(hdr, badTok); ok {
		t.Fatal("expected BDU2 with mismatched token to be rejected")
	}

	// Legacy BDU1 is rejected when a session token is configured.
	legacyHdr := encodeUIDFrameHeader(nil, 10348, nil)
	if _, _, _, ok := decodeUIDFrameHeader(legacyHdr, tok); ok {
		t.Fatal("expected unauthenticated BDU1 to be rejected when token is configured")
	}

	// Legacy BDU1 is still accepted when no token is configured.
	if uid2, _, hdrLen2, ok := decodeUIDFrameHeader(legacyHdr, nil); !ok || uid2 != 10348 || hdrLen2 != uidLegacyHeaderLen {
		t.Fatalf("decode legacy BDU1 without token: ok=%v uid=%d hdrLen=%d", ok, uid2, hdrLen2)
	}
}

func TestSelectUniqueUIDFromDump(t *testing.T) {
	pktIP := net.IPv4(10, 0, 0, 2)
	otherIP := net.IPv4(10, 0, 0, 9)

	// Exact local IP beats wildcard and ignores mismatched local IP.
	entries := []inetDiagEntry{
		{uid: 10100, sport: 54321, dport: 53, srcIP: otherIP},
		{uid: 10200, sport: 54321, dport: 0, srcIP: net.IPv4zero},
		{uid: 10300, sport: 54321, dport: 53, srcIP: pktIP},
	}
	uid, ok := selectUniqueUIDFromDump(entries, pktIP, 54321, 53)
	if !ok || uid != 10300 {
		t.Fatalf("got uid=%d ok=%v, want 10300/true", uid, ok)
	}

	// Ambiguous multi-UID wildcard matches must be rejected instead of guessing.
	ambiguous := []inetDiagEntry{
		{uid: 10100, sport: 54321, dport: 0, srcIP: net.IPv4zero},
		{uid: 10200, sport: 54321, dport: 0, srcIP: net.IPv4zero},
	}
	if uid, ok := selectUniqueUIDFromDump(ambiguous, pktIP, 54321, 53); ok {
		t.Fatalf("expected ambiguous dump match to fail, got uid=%d", uid)
	}

	// Single unique wildcard match succeeds.
	singleWild := []inetDiagEntry{
		{uid: 10444, sport: 54321, dport: 0, srcIP: net.IPv4zero},
	}
	if uid, ok := selectUniqueUIDFromDump(singleWild, pktIP, 54321, 53); !ok || uid != 10444 {
		t.Fatalf("got uid=%d ok=%v, want 10444/true", uid, ok)
	}
}
