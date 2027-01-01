package dns

import (
	"context"
	"crypto/tls"
	"errors"
	"net"
	"net/http"
	"net/url"
	"slices"
	"strings"
	"syscall"
	"time"

	"github.com/apernet/quic-go"
	"github.com/apernet/quic-go/http3"
	miekgdns "github.com/miekg/dns"
)

const (
	benchmarkFailed  = -1
	benchmarkTimeout = -2
	benchmarkRefused = -3
)

// Benchmark times a single cold lookup. The caller can check cancellation
// between samples. No connection or resolver state is shared with the VPN.
func Benchmark(protocol, primary, endpoint, relay string, timeout time.Duration) int64 {
	p := ParseProtocol(protocol)
	switch p {
	case ProtocolPlain:
		if protocol != "PLAIN" || primary == "" || primary == "0.0.0.0" {
			return benchmarkFailed
		}
	case ProtocolDoT:
		if primary == "" {
			return benchmarkFailed
		}
	case ProtocolDoH, ProtocolDoH3, ProtocolODoH:
		if p == ProtocolDoH3 && strings.HasPrefix(strings.ToLower(endpoint), "h3://") {
			endpoint = "https://" + endpoint[5:]
		}
		if !secureURL(endpoint) || (p == ProtocolODoH && !secureURL(relay)) {
			return benchmarkFailed
		}
	case ProtocolDoQ:
		if endpoint == "" {
			return benchmarkFailed
		}
	}

	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	r := NewResolver(nil)
	defer r.Shutdown()
	r.Configure(p, primary, "none", endpoint)
	noRedirect := func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
	r.httpClient.CheckRedirect = noRedirect
	r.h3Client.CheckRedirect = noRedirect
	if p == ProtocolDoH3 {
		// DialAddr owns and closes the UDP socket when this short-lived session ends.
		r.h3Client.Transport.(*http3.Transport).Dial = func(ctx context.Context, addr string, tc *tls.Config, qc *quic.Config) (*quic.Conn, error) {
			host, port, err := net.SplitHostPort(addr)
			if err != nil {
				return nil, err
			}
			return benchmarkDial(ctx, benchmarkIPs(host, r), host, func(ctx context.Context, ip string) (*quic.Conn, error) {
				return quic.DialAddr(ctx, net.JoinHostPort(ip, port), tc, qc)
			})
		}
	}
	q := new(miekgdns.Msg).SetQuestion("example.com.", miekgdns.TypeA)
	raw, err := q.Pack()
	if err != nil {
		return benchmarkFailed
	}
	start := time.Now()
	answer, err := r.benchmarkExchange(ctx, p, primary, endpoint, relay, q, raw)
	elapsed := time.Since(start)
	if ctx.Err() != nil || isTimeoutErr(err) {
		return benchmarkTimeout
	}
	if errors.Is(err, syscall.ECONNREFUSED) {
		return benchmarkRefused
	}
	if err != nil || !validBenchmarkAnswer(q, answer) {
		return benchmarkFailed
	}
	return max(1, elapsed.Milliseconds())
}

func (r *Resolver) benchmarkExchange(ctx context.Context, p DNSProtocol, primary, endpoint, relay string, q *miekgdns.Msg, raw []byte) ([]byte, error) {
	deadline, _ := ctx.Deadline()
	switch p {
	case ProtocolDoH:
		return r.exchangeDoH(ctx, raw, endpoint)
	case ProtocolDoH3:
		return r.exchangeDoH3(ctx, raw, endpoint, false)
	case ProtocolODoH:
		return r.exchangeODoH(ctx, raw, endpoint, relay)
	case ProtocolDoT:
		host, port, err := net.SplitHostPort(primary)
		if err != nil {
			host, port = primary, "853"
		}
		conn, err := benchmarkDial(ctx, benchmarkIPs(host, r), host, func(ctx context.Context, ip string) (net.Conn, error) {
			return new(net.Dialer).DialContext(ctx, "tcp", net.JoinHostPort(ip, port))
		})
		if err != nil {
			return nil, err
		}
		return exchangeDoT(conn, host, raw, deadline)
	case ProtocolDoQ:
		host, port := parseDoQURL(endpoint)
		if host == "" {
			return nil, errors.New("missing DoQ host")
		}
		conn, err := benchmarkDial(ctx, benchmarkIPs(host, r), host, func(ctx context.Context, ip string) (*quic.Conn, error) {
			return quic.DialAddr(ctx, net.JoinHostPort(ip, port), &tls.Config{
				ServerName: host, NextProtos: []string{"doq"}, MinVersion: tls.VersionTLS13,
			}, nil)
		})
		if err != nil {
			return nil, err
		}
		defer conn.CloseWithError(0, "")
		resp, err := doQExchange(conn, frameDoQQuery(raw), deadline)
		if err != nil {
			return nil, err
		}
		return unframeDoQResponse(resp, raw[0], raw[1]), nil
	case ProtocolPlain:
		if _, _, err := net.SplitHostPort(primary); err != nil {
			primary = net.JoinHostPort(primary, "53")
		}
		client := &miekgdns.Client{Net: "udp"}
		resp, _, err := client.ExchangeContext(ctx, q, primary)
		if err != nil {
			return nil, err
		}
		return resp.Pack()
	default:
		return nil, errors.New("unsupported DNS protocol")
	}
}

func benchmarkIPs(host string, r *Resolver) []string {
	ips := resolveBootstrapIPs(host, r)
	if strings.EqualFold(host, "dns.google") {
		for _, ip := range []string{"8.8.4.4", ipv6Counterpart("8.8.4.4")} {
			if !slices.Contains(ips, ip) {
				ips = append(ips, ip)
			}
		}
	}
	return ips
}

// Retry only addresses for the same hostname. Keep the first error so an
// unavailable IPv6 route doesn't mask the original IPv4 refusal or timeout.
func benchmarkDial[T any](ctx context.Context, ips []string, host string, dial func(context.Context, string) (T, error)) (T, error) {
	if len(ips) == 0 || net.ParseIP(host) != nil {
		return dial(ctx, host)
	}
	if len(ips) == 1 {
		return dial(ctx, ips[0])
	}
	var firstErr error
	for i, ip := range ips {
		attempt, cancel := context.WithTimeout(ctx, 750*time.Millisecond)
		conn, err := dial(attempt, ip)
		cancel()
		if err == nil || ctx.Err() != nil {
			return conn, err
		}
		if i == 0 {
			firstErr = err
		}
	}
	var zero T
	return zero, firstErr
}

func secureURL(s string) bool {
	u, err := url.Parse(s)
	return err == nil && u.Scheme == "https" && u.Hostname() != ""
}

func validBenchmarkAnswer(q *miekgdns.Msg, raw []byte) bool {
	var m miekgdns.Msg
	if m.Unpack(raw) != nil || !m.Response || m.Id != q.Id || m.Truncated ||
		m.Rcode != miekgdns.RcodeSuccess || len(m.Question) != 1 || m.Question[0] != q.Question[0] {
		return false
	}
	name := q.Question[0].Name
	for _, rr := range m.Answer {
		if rr.Header().Class != miekgdns.ClassINET || !strings.EqualFold(rr.Header().Name, name) {
			continue
		}
		switch record := rr.(type) {
		case *miekgdns.CNAME:
			name = record.Target
		case *miekgdns.A:
			return record.A.To4() != nil && !record.A.IsUnspecified() && !record.A.IsLoopback()
		}
	}
	return false
}
