package tailscale

import (
	"bytes"
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strconv"
	"strings"
	"syscall"
	"time"
)

// DNSConfigSnapshot returns the last DNSConfig pushed by the control plane (may be nil).
func (m *Manager) DNSConfigSnapshot() *DNSConfig {
	m.mu.RLock()
	defer m.mu.RUnlock()
	return m.dnsConfig
}

// MatchDNSRoute performs longest-suffix matching for domain against DNSConfig.Routes.
// When a route matches with an empty resolver slice, it returns (nil, true) to signal
// that this suffix should bypass global Tailnet nameservers.
func (m *Manager) MatchDNSRoute(domain string) ([]DNSResolver, bool) {
	m.mu.RLock()
	cfg := m.dnsConfig
	m.mu.RUnlock()
	if cfg == nil || len(cfg.Routes) == 0 {
		return nil, false
	}

	clean := normalizeDomain(domain)
	if clean == "" {
		return nil, false
	}

	var bestSuffix string
	var bestResolvers []DNSResolver
	found := false

	for rawSuffix, resolvers := range cfg.Routes {
		suffix := normalizeDomain(rawSuffix)
		if suffix == "" {
			continue
		}
		if clean == suffix || strings.HasSuffix(clean, "."+suffix) {
			if !found || len(suffix) > len(bestSuffix) {
				found = true
				bestSuffix = suffix
				bestResolvers = resolvers
			}
		}
	}
	if !found {
		return nil, false
	}
	out := make([]DNSResolver, len(bestResolvers))
	copy(out, bestResolvers)
	return out, true
}

// GlobalDNSResolvers returns the global Tailnet nameservers to apply.
// FallbackResolvers are intentionally ignored so "Override local DNS = OFF"
// keeps BlockAds' configured resolver active.
func (m *Manager) GlobalDNSResolvers() []DNSResolver {
	m.mu.RLock()
	cfg := m.dnsConfig
	m.mu.RUnlock()
	if cfg == nil {
		return nil
	}
	if len(cfg.Resolvers) > 0 {
		out := make([]DNSResolver, len(cfg.Resolvers))
		copy(out, cfg.Resolvers)
		return out
	}
	if len(cfg.Nameservers) > 0 && len(cfg.FallbackResolvers) == 0 {
		out := make([]DNSResolver, 0, len(cfg.Nameservers))
		for _, ns := range cfg.Nameservers {
			if trimmed := strings.TrimSpace(ns); trimmed != "" {
				out = append(out, DNSResolver{Addr: trimmed})
			}
		}
		return out
	}
	return nil
}

// ResolveDNS resolves rawQuery according to Tailscale's DNSConfig.
// When splitOnly is true, only DNSConfig.Routes entries are consulted.
// Returns (response, handled, err).
func (m *Manager) ResolveDNS(ctx context.Context, domain string, rawQuery []byte, splitOnly bool) ([]byte, bool, error) {
	if len(rawQuery) < 2 {
		return nil, false, nil
	}

	if routeResolvers, matched := m.MatchDNSRoute(domain); matched {
		if len(routeResolvers) == 0 {
			return nil, false, nil
		}
		resp, err := m.exchangeResolvers(ctx, routeResolvers, rawQuery)
		return resp, true, err
	}

	if splitOnly {
		return nil, false, nil
	}

	global := m.GlobalDNSResolvers()
	if len(global) == 0 {
		return nil, false, nil
	}
	resp, err := m.exchangeResolvers(ctx, global, rawQuery)
	return resp, true, err
}

func (m *Manager) exchangeResolvers(ctx context.Context, resolvers []DNSResolver, rawQuery []byte) ([]byte, error) {
	var lastErr error
	for _, r := range resolvers {
		addr := strings.TrimSpace(r.Addr)
		if addr == "" {
			continue
		}
		if ctx.Err() != nil {
			if lastErr != nil {
				return nil, lastErr
			}
			return nil, ctx.Err()
		}

		var (
			resp []byte
			err  error
		)
		if strings.HasPrefix(addr, "https://") || strings.HasPrefix(addr, "http://") {
			resp, err = m.exchangeDoH(ctx, addr, r.BootstrapResolution, rawQuery)
		} else {
			ip, port, ok := parseResolverHostPort(addr)
			if !ok {
				lastErr = fmt.Errorf("invalid tailscale dns resolver %q", addr)
				continue
			}
			if m.isSelfIP(ip) {
				continue
			}
			resp, err = m.exchangePlainDNS(ctx, ip, port, rawQuery)
		}

		if err == nil && len(resp) >= 12 {
			return resp, nil
		}
		if err != nil {
			lastErr = err
		}
	}
	if lastErr == nil {
		lastErr = errors.New("no usable tailscale dns resolver")
	}
	return nil, lastErr
}

func (m *Manager) exchangePlainDNS(ctx context.Context, ip net.IP, port int, rawQuery []byte) ([]byte, error) {
	timeout := 2500 * time.Millisecond
	if deadline, ok := ctx.Deadline(); ok {
		if rem := time.Until(deadline); rem < timeout {
			if rem <= 0 {
				return nil, context.DeadlineExceeded
			}
			timeout = rem
		}
	}

	queryID := binary.BigEndian.Uint16(rawQuery[:2])
	conn, routed, err := m.DialUDP(ip, port)
	if routed && err == nil {
		resp, exErr := exchangeUDPConn(conn, rawQuery, queryID, timeout)
		_ = conn.Close()
		if exErr == nil {
			if isDNSTruncated(resp) {
				if tcpResp, tcpErr := m.exchangeTCP(ctx, ip, port, rawQuery, true); tcpErr == nil {
					return tcpResp, nil
				}
			}
			return resp, nil
		}
		err = exErr
	}

	if routed && !IsTailscaleCGNAT(ip) && isNonPublicIP(ip) {
		logf("[Tailscale/DNS] Tailnet UDP to %s:%d failed (%v), trying protected direct LAN dial", ip, port, err)
	} else if routed {
		if err == nil {
			err = errors.New("tailscale dns exchange failed")
		}
		return nil, err
	}

	directConn, dErr := m.dialProtectedUDP(ctx, ip, port, timeout)
	if dErr != nil {
		if err != nil {
			return nil, fmt.Errorf("tailscale dns %s:%d failed: %w (direct: %v)", ip, port, err, dErr)
		}
		return nil, dErr
	}
	defer directConn.Close()
	resp, dErr := exchangeUDPConn(directConn, rawQuery, queryID, timeout)
	if dErr == nil && isDNSTruncated(resp) {
		if tcpResp, tcpErr := m.exchangeTCP(ctx, ip, port, rawQuery, false); tcpErr == nil {
			return tcpResp, nil
		}
	}
	return resp, dErr
}

func (m *Manager) exchangeTCP(ctx context.Context, ip net.IP, port int, rawQuery []byte, preferTailnet bool) ([]byte, error) {
	var (
		conn net.Conn
		err  error
	)
	if preferTailnet {
		var routed bool
		conn, routed, err = m.DialTCP(ctx, ip, port)
		if !routed || err != nil {
			conn = nil
		}
	}
	if conn == nil {
		dialer := m.protectedNetDialer(3 * time.Second)
		conn, err = dialer.DialContext(ctx, "tcp", net.JoinHostPort(ip.String(), strconv.Itoa(port)))
		if err != nil {
			return nil, err
		}
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))

	frame := make([]byte, 2+len(rawQuery))
	binary.BigEndian.PutUint16(frame[:2], uint16(len(rawQuery)))
	copy(frame[2:], rawQuery)
	if _, err := conn.Write(frame); err != nil {
		return nil, err
	}
	var lenBuf [2]byte
	if _, err := io.ReadFull(conn, lenBuf[:]); err != nil {
		return nil, err
	}
	respLen := int(binary.BigEndian.Uint16(lenBuf[:]))
	if respLen < 12 {
		return nil, fmt.Errorf("short tcp dns response: %d", respLen)
	}
	resp := make([]byte, respLen)
	if _, err := io.ReadFull(conn, resp); err != nil {
		return nil, err
	}
	return resp, nil
}

func (m *Manager) exchangeDoH(ctx context.Context, dohURL string, bootstrap []string, rawQuery []byte) ([]byte, error) {
	transport := &http.Transport{
		DisableKeepAlives: true,
		DialContext: func(dCtx context.Context, network, address string) (net.Conn, error) {
			host, portStr, err := net.SplitHostPort(address)
			if err != nil {
				return nil, err
			}
			port, err := strconv.Atoi(portStr)
			if err != nil {
				return nil, err
			}
			candidates := make([]net.IP, 0, len(bootstrap)+1)
			if ip := net.ParseIP(host); ip != nil {
				candidates = append(candidates, ip)
			}
			for _, b := range bootstrap {
				if ip := net.ParseIP(strings.TrimSpace(b)); ip != nil {
					candidates = append(candidates, ip)
				}
			}
			for _, ip := range candidates {
				if conn, routed, dErr := m.DialTCP(dCtx, ip, port); routed && dErr == nil {
					return conn, nil
				}
			}
			dialer := m.protectedNetDialer(4 * time.Second)
			if len(candidates) > 0 {
				return dialer.DialContext(dCtx, network, net.JoinHostPort(candidates[0].String(), portStr))
			}
			return dialer.DialContext(dCtx, network, address)
		},
	}
	client := &http.Client{Transport: transport, Timeout: 3500 * time.Millisecond}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, dohURL, bytes.NewReader(rawQuery))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/dns-message")
	req.Header.Set("Accept", "application/dns-message")
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("tailscale DoH HTTP %d", resp.StatusCode)
	}
	return io.ReadAll(io.LimitReader(resp.Body, 65536))
}

func (m *Manager) dialProtectedUDP(ctx context.Context, ip net.IP, port int, timeout time.Duration) (net.Conn, error) {
	dialer := m.protectedNetDialer(timeout)
	return dialer.DialContext(ctx, "udp", net.JoinHostPort(ip.String(), strconv.Itoa(port)))
}

func (m *Manager) protectedNetDialer(timeout time.Duration) *net.Dialer {
	m.mu.RLock()
	protectFn := m.protectFn
	m.mu.RUnlock()
	d := &net.Dialer{Timeout: timeout}
	if protectFn != nil {
		d.Control = func(_, _ string, c syscall.RawConn) error {
			return c.Control(func(fd uintptr) {
				protectFn(int(fd))
			})
		}
	}
	return d
}

func (m *Manager) isSelfIP(ip net.IP) bool {
	if ip == nil {
		return false
	}
	m.mu.RLock()
	defer m.mu.RUnlock()
	if m.status.SelfNode == nil {
		return false
	}
	for _, raw := range m.status.SelfNode.Addresses {
		if selfIP, _, err := net.ParseCIDR(raw); err == nil && selfIP.Equal(ip) {
			return true
		}
		if selfIP := net.ParseIP(strings.TrimSpace(raw)); selfIP != nil && selfIP.Equal(ip) {
			return true
		}
	}
	return false
}

func exchangeUDPConn(conn net.Conn, rawQuery []byte, queryID uint16, timeout time.Duration) ([]byte, error) {
	_ = conn.SetDeadline(time.Now().Add(timeout))
	if _, err := conn.Write(rawQuery); err != nil {
		return nil, err
	}
	buf := make([]byte, 4096)
	for {
		n, err := conn.Read(buf)
		if err != nil {
			return nil, err
		}
		if n < 12 {
			continue
		}
		if binary.BigEndian.Uint16(buf[:2]) != queryID {
			continue
		}
		out := make([]byte, n)
		copy(out, buf[:n])
		return out, nil
	}
}

func isDNSTruncated(resp []byte) bool {
	return len(resp) >= 3 && (resp[2]&0x02) != 0
}

func parseResolverHostPort(raw string) (net.IP, int, bool) {
	if ip := net.ParseIP(raw); ip != nil {
		return ip, 53, true
	}
	host, portStr, err := net.SplitHostPort(raw)
	if err != nil {
		return nil, 0, false
	}
	ip := net.ParseIP(host)
	if ip == nil {
		return nil, 0, false
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port < 1 || port > 65535 {
		return nil, 0, false
	}
	return ip, port, true
}

func normalizeDomain(d string) string {
	return strings.ToLower(strings.TrimSuffix(strings.TrimSpace(d), "."))
}
