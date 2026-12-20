package tunnel

import (
	"encoding/json"
	"net"
	"slices"
	"testing"

	"github.com/nqmgaming/blockads-tunnel/internal/tailscale"
)

func TestEncodeDecodeUDPProxyHeaderIPv4(t *testing.T) {
	ip := net.ParseIP("172.26.8.29")
	hdr := encodeUDPProxyHeader(ip, 5353)
	payload := []byte("hello-udp-v4")
	pkt := append(hdr, payload...)

	gotIP, gotPort, gotPayload, ok := decodeUDPProxyHeader(pkt)
	if !ok {
		t.Fatal("expected decode to succeed")
	}
	if !gotIP.Equal(ip) {
		t.Fatalf("ip = %s, want %s", gotIP, ip)
	}
	if gotPort != 5353 {
		t.Fatalf("port = %d, want 5353", gotPort)
	}
	if string(gotPayload) != string(payload) {
		t.Fatalf("payload = %q, want %q", gotPayload, payload)
	}
}

func TestEncodeDecodeUDPProxyHeaderIPv6(t *testing.T) {
	ip := net.ParseIP("fd7a:115c:a1e0::1234")
	hdr := encodeUDPProxyHeader(ip, 8080)
	payload := []byte("hello-udp-v6")
	pkt := append(hdr, payload...)

	gotIP, gotPort, gotPayload, ok := decodeUDPProxyHeader(pkt)
	if !ok {
		t.Fatal("expected decode to succeed")
	}
	if !gotIP.Equal(ip) {
		t.Fatalf("ip = %s, want %s", gotIP, ip)
	}
	if gotPort != 8080 {
		t.Fatalf("port = %d, want 8080", gotPort)
	}
	if string(gotPayload) != string(payload) {
		t.Fatalf("payload = %q, want %q", gotPayload, payload)
	}
}

func TestDecodeUDPProxyHeaderRejectsInvalid(t *testing.T) {
	if _, _, _, ok := decodeUDPProxyHeader([]byte{1, 0, 0}); ok {
		t.Fatal("expected short packet to be rejected")
	}
	bad := encodeUDPProxyHeader(net.ParseIP("1.2.3.4"), 0)
	if _, _, _, ok := decodeUDPProxyHeader(bad); ok {
		t.Fatal("expected port 0 packet to be rejected")
	}
	badVer := encodeUDPProxyHeader(net.ParseIP("1.2.3.4"), 53)
	badVer[0] = 9
	if _, _, _, ok := decodeUDPProxyHeader(badVer); ok {
		t.Fatal("expected wrong version packet to be rejected")
	}
}

func TestTransparentProxyAndUDPProxyLifecycle(t *testing.T) {
	e := NewEngine()
	if err := e.StartTransparentProxy(0); err == nil {
		t.Fatal("expected port 0 to fail for StartTransparentProxy")
	}
	if err := e.StartStandaloneUDPProxy(0); err == nil {
		t.Fatal("expected port 0 to fail for StartStandaloneUDPProxy")
	}

	if err := e.StartTransparentProxy(15858); err != nil {
		t.Fatalf("StartTransparentProxy failed: %v", err)
	}
	// Idempotent start
	if err := e.StartTransparentProxy(15858); err != nil {
		t.Fatalf("second StartTransparentProxy failed: %v", err)
	}
	e.StopTransparentProxy()

	if err := e.StartStandaloneUDPProxy(15860); err != nil {
		t.Fatalf("StartStandaloneUDPProxy failed: %v", err)
	}
	if err := e.StartStandaloneUDPProxy(15860); err != nil {
		t.Fatalf("second StartStandaloneUDPProxy failed: %v", err)
	}
	e.StopStandaloneUDPProxy()

	if got := e.GetTailscaleRoutesJSON(); got != "" {
		t.Fatalf("expected empty routes when tailscale manager is nil, got %q", got)
	}
}

func TestTailscaleRoutableCIDRsJSONDefaults(t *testing.T) {
	st, err := tailscale.NewState("https://controlplane.tailscale.com")
	if err != nil {
		t.Fatalf("NewState failed: %v", err)
	}
	mgr := tailscale.NewManager(st, nil)
	raw := mgr.RoutableCIDRsJSON()
	if raw == "" {
		t.Fatal("expected non-empty JSON")
	}
	var parsed struct {
		IPv4           []string `json:"ipv4"`
		IPv6           []string `json:"ipv6"`
		ExitNodeActive bool     `json:"exitNodeActive"`
	}
	if err := json.Unmarshal([]byte(raw), &parsed); err != nil {
		t.Fatalf("invalid JSON %q: %v", raw, err)
	}
	if !slices.Contains(parsed.IPv4, "100.64.0.0/10") {
		t.Fatalf("missing default CGNAT CIDR in ipv4: %v", parsed.IPv4)
	}
	if !slices.Contains(parsed.IPv6, "fd7a:115c:a1e0::/48") {
		t.Fatalf("missing default ULA CIDR in ipv6: %v", parsed.IPv6)
	}
	if parsed.ExitNodeActive {
		t.Fatal("expected exitNodeActive=false")
	}
}
