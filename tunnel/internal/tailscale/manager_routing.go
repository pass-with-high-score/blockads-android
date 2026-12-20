package tailscale

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"slices"
	"strconv"
	"strings"
	"time"
)

// ResolveMagicDNS resolves a hostname (e.g. "nas" or "nas.tailxxxx.ts.net") from the MagicDNS table
// or DNSConfig.ExtraRecords.
func (m *Manager) ResolveMagicDNS(name string) net.IP {
	m.mu.RLock()
	defer m.mu.RUnlock()
	clean := strings.ToLower(strings.TrimSuffix(name, "."))
	if ip := m.dnsRecords[clean]; ip != nil {
		logf("[Tailscale/DNS] MagicDNS resolved %s -> %s", clean, ip)
		return ip
	}
	if m.dnsConfig != nil {
		for _, rec := range m.dnsConfig.ExtraRecords {
			recName := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(rec.Name), "."))
			if recName != clean {
				continue
			}
			typ := strings.ToUpper(strings.TrimSpace(rec.Type))
			if typ != "" && typ != "A" && typ != "AAAA" {
				continue
			}
			if ip := net.ParseIP(strings.TrimSpace(rec.Value)); ip != nil {
				logf("[Tailscale/DNS] ExtraRecord resolved %s -> %s", clean, ip)
				return ip
			}
		}
	}
	return nil
}

// MatchPeer checks if an IP belongs to any known Tailscale peer using Longest Prefix Match.
func (m *Manager) MatchPeer(ip net.IP) *Node {
	m.mu.RLock()
	defer m.mu.RUnlock()
	return m.matchPeerLocked(ip)
}

// peerIsExitNode reports whether p advertises a default internet route (0.0.0.0/0 or ::/0).
func peerIsExitNode(p *Node) bool {
	if p == nil {
		return false
	}
	for _, allowed := range peerRoutableCIDRs(p) {
		trimmed := strings.TrimSpace(allowed)
		if trimmed == "0.0.0.0/0" || trimmed == "::/0" {
			return true
		}
	}
	return false
}

// peerRoutableCIDRs returns all advertised/approved CIDRs for a peer node.
func peerRoutableCIDRs(p *Node) []string {
	if p == nil {
		return nil
	}
	out := make([]string, 0, len(p.AllowedIPs)+len(p.PrimaryRoutes)+len(p.Addresses))
	out = append(out, p.AllowedIPs...)
	out = append(out, p.PrimaryRoutes...)
	if p.Hostinfo != nil {
		for _, r := range p.Hostinfo.RoutableIPs {
			trimmed := strings.TrimSpace(r)
			if trimmed != "0.0.0.0/0" && trimmed != "::/0" {
				out = append(out, trimmed)
			}
		}
	}
	return out
}

func peerRoutePriority(p *Node, raw string) int {
	if p == nil {
		return 0
	}
	score := 0
	if p.Online == nil || *p.Online {
		score += 2
	}
	for _, pr := range p.PrimaryRoutes {
		if strings.TrimSpace(pr) == raw {
			score += 4
			break
		}
	}
	return score
}

func isNonPublicIP(ip net.IP) bool {
	if ip == nil {
		return false
	}
	return ip.IsPrivate() || ip.IsLoopback() || ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() || ip.IsMulticast() || ip.IsUnspecified()
}

func (m *Manager) matchPeerLocked(ip net.IP) *Node {
	if ip == nil {
		return nil
	}
	var bestPeer *Node
	bestMaskLen := -1
	bestPrio := -1
	nonPublic := isNonPublicIP(ip)

	checkCIDR := func(p *Node, raw string) {
		raw = strings.TrimSpace(raw)
		if raw == "" {
			return
		}
		if raw == "0.0.0.0/0" || raw == "::/0" {
			if m.activeExitID == 0 || p.ID != m.activeExitID || nonPublic {
				return
			}
		}
		prio := peerRoutePriority(p, raw)
		if !strings.Contains(raw, "/") {
			if parsed := net.ParseIP(raw); parsed != nil {
				maskLen := 128
				if parsed.To4() != nil {
					maskLen = 32
				}
				if parsed.Equal(ip) && (maskLen > bestMaskLen || (maskLen == bestMaskLen && prio > bestPrio)) {
					bestMaskLen = maskLen
					bestPrio = prio
					bestPeer = p
				}
			}
			return
		}
		_, cidr, err := net.ParseCIDR(raw)
		if err == nil && cidr.Contains(ip) {
			ones, _ := cidr.Mask.Size()
			if ones > bestMaskLen || (ones == bestMaskLen && prio > bestPrio) {
				bestMaskLen = ones
				bestPrio = prio
				bestPeer = p
			}
		}
	}

	peerIDs := make([]int64, 0, len(m.peersByID))
	for id := range m.peersByID {
		peerIDs = append(peerIDs, id)
	}
	slices.Sort(peerIDs)

	for _, id := range peerIDs {
		p := m.peersByID[id]
		if p == nil {
			continue
		}
		for _, allowed := range peerRoutableCIDRs(p) {
			checkCIDR(p, allowed)
		}
		for _, addr := range p.Addresses {
			checkCIDR(p, addr)
		}
		if m.activeExitID != 0 && p.ID == m.activeExitID && !nonPublic && peerIsExitNode(p) && bestPeer == nil {
			bestPeer = p
			bestMaskLen = 0
		}
	}
	return bestPeer
}

// IsTailscaleCGNAT reports whether ip is inside the Tailscale CGNAT range (100.64.0.0/10)
// and is not one of BlockAds' internal synthetic TUN/DNS addresses (100.64.100.1, 100.64.100.2).
func IsTailscaleCGNAT(ip net.IP) bool {
	ip4 := ip.To4()
	if ip4 == nil {
		return false
	}
	if ip4[0] == 100 && ip4[1] >= 64 && ip4[1] <= 127 {
		if ip4[1] == 64 && ip4[2] == 100 && (ip4[3] == 1 || ip4[3] == 2) {
			return false
		}
		return true
	}
	return false
}

// DialTCP routes a TCP connection through the Tailscale WireGuard DataPlane if the destination IP
// matches a Tailscale peer, an active Exit Node, or falls within the Tailscale CGNAT range.
func (m *Manager) DialTCP(ctx context.Context, dstIP net.IP, dstPort int) (net.Conn, bool, error) {
	m.mu.RLock()
	peer := m.matchPeerLocked(dstIP)
	dp := m.dataPlane
	peerCount := len(m.peersByID)
	m.mu.RUnlock()

	if peer == nil {
		if IsTailscaleCGNAT(dstIP) {
			logf("[Tailscale/Route] Blocked leak to Tailscale IP %s:%d (no matching peer in map, totalPeers=%d)", dstIP, dstPort, peerCount)
			return nil, true, fmt.Errorf("tailscale peer not found for %s (total peers: %d)", dstIP, peerCount)
		}
		return nil, false, nil
	}

	if dp == nil {
		return nil, true, fmt.Errorf("tailscale dataplane not initialized")
	}

	conn, err := dp.DialTCP(ctx, dstIP, dstPort, peer)
	if err != nil && !IsTailscaleCGNAT(dstIP) && isNonPublicIP(dstIP) {
		logf("[Tailscale/Route] Subnet dial to %s:%d via %s failed (%v), falling back to direct LAN dial", dstIP, dstPort, peer.Name, err)
		return nil, false, nil
	}
	return conn, true, err
}

// DialUDP routes a UDP flow through the Tailscale WireGuard DataPlane if the destination IP
// matches a Tailscale peer, an active Exit Node, or falls within the Tailscale CGNAT range.
func (m *Manager) DialUDP(dstIP net.IP, dstPort int) (net.Conn, bool, error) {
	m.mu.RLock()
	peer := m.matchPeerLocked(dstIP)
	dp := m.dataPlane
	peerCount := len(m.peersByID)
	m.mu.RUnlock()

	if peer == nil {
		if IsTailscaleCGNAT(dstIP) {
			return nil, true, fmt.Errorf("tailscale peer not found for UDP %s (total peers: %d)", dstIP, peerCount)
		}
		return nil, false, nil
	}

	if dp == nil {
		return nil, true, fmt.Errorf("tailscale dataplane not initialized")
	}

	conn, err := dp.DialUDP(dstIP, dstPort, peer)
	return conn, true, err
}

// SetExitNode selects an exit node by its ID (0 to disable).
func (m *Manager) SetExitNode(id int64) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.activeExitID = id
	m.status.ActiveExitID = id
	if m.dataPlane != nil {
		_ = m.dataPlane.Sync(m.status.SelfNode, m.peersByID, m.derpMap, m.activeExitID)
	}
}

// SetAdvertiseExitNode toggles whether this device advertises itself as an internet exit node.
func (m *Manager) SetAdvertiseExitNode(enabled bool) {
	m.mu.Lock()
	m.advertiseExit = enabled
	dp := m.dataPlane
	client := m.client
	hostname := m.hostname
	var endpoints []string
	var homeDERP int
	if dp != nil {
		dp.SetAdvertiseExitNode(enabled)
		if dp.Bind() != nil {
			endpoints = dp.Bind().LocalEndpoints()
			homeDERP = dp.Bind().HomeDERP()
		}
	}
	if client != nil {
		client.SetAdvertiseExitNode(enabled)
	}
	m.mu.Unlock()

	if client != nil {
		go func() {
			ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
			defer cancel()
			if err := client.UpdateEndpoints(ctx, hostname, endpoints, homeDERP); err != nil {
				logf("[Tailscale] advertise exit node update failed: %v", err)
			}
		}()
	}
}

func (m *Manager) maybeAdvertiseEndpointsLocked(endpoints []string, homeDERP int) {
	if homeDERP <= 0 {
		return
	}
	if homeDERP == m.lastAdvertisedDERP && stringSlicesEqual(endpoints, m.lastAdvertisedEndpoints) {
		return
	}
	m.lastAdvertisedDERP = homeDERP
	m.lastAdvertisedEndpoints = append([]string(nil), endpoints...)
	hostname := m.hostname
	client := m.client
	if client == nil {
		return
	}
	logf("[Tailscale] Triggering endpoint update (endpoints=%v, homeDERP=%d)", endpoints, homeDERP)
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		if err := client.UpdateEndpoints(ctx, hostname, endpoints, homeDERP); err != nil {
			logf("[Tailscale] update endpoints failed: %v", err)
		}
	}()
}

func stringSlicesEqual(a, b []string) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i] != b[i] {
			return false
		}
	}
	return true
}

// PingPeer measures latency to a peer by node ID or IP address.
func (m *Manager) PingPeer(target string) (int64, bool, string, error) {
	m.mu.RLock()
	dp := m.dataPlane
	var targetPeer *Node

	cleanTarget := strings.TrimSpace(target)
	if idx := strings.Index(cleanTarget, "/"); idx != -1 {
		cleanTarget = cleanTarget[:idx]
	}

	if id, err := strconv.ParseInt(cleanTarget, 10, 64); err == nil {
		targetPeer = m.peersByID[id]
	}
	if targetPeer == nil {
		if ip := net.ParseIP(cleanTarget); ip != nil {
			targetPeer = m.matchPeerLocked(ip)
		}
	}
	selfNode := m.status.SelfNode
	m.mu.RUnlock()

	if targetPeer == nil {
		return 0, false, "", fmt.Errorf("peer %s not found", target)
	}
	if selfNode != nil && targetPeer.ID == selfNode.ID {
		return 0, false, "", errors.New("cannot ping self device")
	}
	if targetPeer.Online != nil && !*targetPeer.Online {
		return 0, false, "", errors.New("peer is offline")
	}
	if dp == nil || dp.Bind() == nil {
		return 0, false, "", errors.New("dataplane not ready")
	}

	return dp.Bind().ProbePing(targetPeer.ID, 3*time.Second)
}

// GetStateJSON returns the serialized cryptographic state.
func (m *Manager) GetStateJSON() string {
	m.mu.RLock()
	defer m.mu.RUnlock()
	if m.state == nil {
		return "{}"
	}
	return m.state.ToJSON()
}

// GetStatusJSON returns the current status as a JSON string for the UI.
func (m *Manager) GetStatusJSON() string {
	m.mu.RLock()
	defer m.mu.RUnlock()

	b, err := json.Marshal(m.status)
	if err != nil {
		return "{}"
	}
	return string(b)
}

type routableCIDRsResponse struct {
	IPv4           []string `json:"ipv4"`
	IPv6           []string `json:"ipv6"`
	ExitNodeActive bool     `json:"exitNodeActive"`
}

// RoutableCIDRsJSON returns Tailscale's currently routable IPv4/IPv6 CIDRs
// (CGNAT defaults plus approved peer subnet routes) and exit node state as JSON.
func (m *Manager) RoutableCIDRsJSON() string {
	if m == nil {
		return ""
	}
	m.mu.RLock()
	defer m.mu.RUnlock()

	v4Set := map[string]struct{}{"100.64.0.0/10": {}}
	v6Set := map[string]struct{}{"fd7a:115c:a1e0::/48": {}}

	addCIDR := func(raw string) {
		trimmed := strings.TrimSpace(raw)
		if trimmed == "" || trimmed == "0.0.0.0/0" || trimmed == "::/0" {
			return
		}
		if !strings.Contains(trimmed, "/") {
			ip := net.ParseIP(trimmed)
			if ip == nil {
				return
			}
			if ip.To4() != nil {
				trimmed = ip.To4().String() + "/32"
			} else {
				trimmed = ip.String() + "/128"
			}
		}
		_, ipNet, err := net.ParseCIDR(trimmed)
		if err != nil || ipNet == nil {
			return
		}
		canonical := ipNet.String()
		if ipNet.IP.To4() != nil {
			v4Set[canonical] = struct{}{}
		} else {
			v6Set[canonical] = struct{}{}
		}
	}

	for _, p := range m.peersByID {
		if p == nil {
			continue
		}
		for _, r := range peerRoutableCIDRs(p) {
			addCIDR(r)
		}
		for _, a := range p.Addresses {
			addCIDR(a)
		}
	}

	exitNodeActive := false
	if m.activeExitID != 0 {
		if p := m.peersByID[m.activeExitID]; p != nil && peerIsExitNode(p) {
			exitNodeActive = true
		}
	}

	v4 := make([]string, 0, len(v4Set))
	for c := range v4Set {
		v4 = append(v4, c)
	}
	slices.Sort(v4)

	v6 := make([]string, 0, len(v6Set))
	for c := range v6Set {
		v6 = append(v6, c)
	}
	slices.Sort(v6)

	b, err := json.Marshal(routableCIDRsResponse{
		IPv4:           v4,
		IPv6:           v6,
		ExitNodeActive: exitNodeActive,
	})
	if err != nil {
		return ""
	}
	return string(b)
}

// Stop terminates the control session and disconnects.
func (m *Manager) Stop() {
	m.mu.Lock()
	if m.cancelMap != nil {
		m.cancelMap()
		m.cancelMap = nil
	}
	if m.client != nil {
		m.client.Close()
		m.client = nil
	}
	m.stopPeerAPILocked()
	m.cancelAllTransfers()
	dp := m.dataPlane
	m.dataPlane = nil
	m.status.State = "DISCONNECTED"
	m.status.AuthURL = ""
	m.mu.Unlock()

	if dp != nil {
		dp.Close()
	}
}
