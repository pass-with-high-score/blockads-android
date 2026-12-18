package dns

import (
	"context"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"

	"golang.org/x/net/http2"
)

const (
	happyEyeballsStagger   = 250 * time.Millisecond
	http2ReadIdleTimeout   = 15 * time.Second
	http2PingTimeout       = 4 * time.Second
	staleHTTPResetCooldown = 2 * time.Second
)

func (r *Resolver) newHTTPClient() *http.Client {
	dialer := &protectedDialer{protectFn: r.protectSocketFn, resolver: r}
	transport := &http.Transport{
		DialContext:         dialer.DialContext,
		MaxIdleConns:        10,
		IdleConnTimeout:     30 * time.Second,
		TLSHandshakeTimeout: connectTimeout,
		ForceAttemptHTTP2:   true,
	}
	// Proactively ping idle HTTP/2 connections to evict blackholed mobile sockets.
	if h2, err := http2.ConfigureTransports(transport); err == nil {
		h2.ReadIdleTimeout = http2ReadIdleTimeout
		h2.PingTimeout = http2PingTimeout
	}
	return &http.Client{
		Transport: transport,
		Timeout:   queryTimeoutDoH,
	}
}

func (r *Resolver) getHTTPClient() *http.Client {
	r.mu.RLock()
	client := r.httpClient
	r.mu.RUnlock()
	return client
}

// rotateHTTPClient replaces the pooled DoH/ODoH HTTP client with a fresh
// transport so active half-open HTTP/2 connections are abandoned immediately
// (CloseIdleConnections alone does not evict in-flight stalled HTTP/2 sockets).
func (r *Resolver) rotateHTTPClient(minInterval time.Duration) bool {
	r.mu.Lock()
	if minInterval > 0 && time.Since(r.lastHTTPReset) < minInterval {
		r.mu.Unlock()
		return false
	}
	old := r.httpClient
	r.httpClient = r.newHTTPClient()
	r.lastHTTPReset = time.Now()
	r.mu.Unlock()

	if old != nil {
		old.CloseIdleConnections()
	}
	return true
}

type dialFunc func(ctx context.Context, network, addr string) (net.Conn, error)

type protectedDialer struct {
	protectFn func(fd int) bool
	resolver  *Resolver
}

func (d *protectedDialer) DialContext(ctx context.Context, network, addr string) (net.Conn, error) {
	dialer := &net.Dialer{
		Timeout: connectTimeout,
		Control: func(network, address string, c syscall.RawConn) error {
			if d.protectFn != nil {
				return c.Control(func(fd uintptr) {
					d.protectFn(int(fd))
				})
			}
			return nil
		},
	}

	dialSingle := func(dialCtx context.Context, netw, address string) (net.Conn, error) {
		if strings.HasPrefix(netw, "tcp") && d.resolver != nil {
			if targetHost, targetPort, splitErr := net.SplitHostPort(address); splitErr == nil {
				if portNum, convErr := strconv.Atoi(targetPort); convErr == nil && portNum > 0 {
					ip := net.ParseIP(targetHost)
					if ip == nil {
						if ips, lookupErr := net.DefaultResolver.LookupIP(dialCtx, "ip4", targetHost); lookupErr == nil && len(ips) > 0 {
							ip = ips[0]
						}
					}
					if ip != nil {
						if conn, used, dialErr := d.resolver.dialProxy(ip, portNum); used {
							return conn, dialErr
						}
					}
				}
			}
		}
		return dialer.DialContext(dialCtx, netw, address)
	}

	targetAddr := addr
	host, port, err := net.SplitHostPort(addr)
	if err == nil {
		var bootstrapCandidates []string
		if net.ParseIP(host) == nil {
			bootstrapCandidates = resolveBootstrapIPs(host, d.resolver)
			if len(bootstrapCandidates) > 0 {
				targetAddr = net.JoinHostPort(bootstrapCandidates[0], port)
			}
		} else if v6 := ipv6Counterpart(host); v6 != "" {
			bootstrapCandidates = []string{host, v6}
		}

		if len(bootstrapCandidates) > 1 {
			return dialCandidates(ctx, dialSingle, network, bootstrapCandidates, port, happyEyeballsStagger)
		}
	}

	return dialSingle(ctx, network, targetAddr)
}

type dialAttemptResult struct {
	conn net.Conn
	err  error
}

// dialCandidates performs RFC 8305-style staggered concurrent dialing across
// dual-stack candidates. If the first candidate fails fast (e.g. ENETUNREACH
// on an IPv6-only network) the next starts immediately; if the first stalls
// (e.g. blackholed 464XLAT IPv4 during a handover) the next starts after
// stagger so native IPv6 can win without consuming the full query timeout.
func dialCandidates(
	ctx context.Context,
	dial dialFunc,
	network string,
	candidates []string,
	port string,
	stagger time.Duration,
) (net.Conn, error) {
	if len(candidates) == 0 {
		return nil, &net.AddrError{Err: "no dial candidates", Addr: port}
	}
	if len(candidates) == 1 {
		return dial(ctx, network, net.JoinHostPort(candidates[0], port))
	}

	raceCtx, cancel := context.WithCancel(ctx)
	results := make(chan dialAttemptResult, len(candidates))

	var mu sync.Mutex
	var finished bool

	launch := func(candidate string) {
		target := net.JoinHostPort(candidate, port)
		go func() {
			conn, err := dial(raceCtx, network, target)
			mu.Lock()
			if finished {
				mu.Unlock()
				if conn != nil {
					_ = conn.Close()
				}
				return
			}
			if err == nil {
				finished = true
				mu.Unlock()
				results <- dialAttemptResult{conn: conn}
				return
			}
			mu.Unlock()
			results <- dialAttemptResult{err: err}
		}()
	}

	launched := 0
	completed := 0
	var lastErr error

	launch(candidates[launched])
	launched++

	timer := time.NewTimer(stagger)
	defer timer.Stop()

	for completed < len(candidates) {
		var timerCh <-chan time.Time
		if launched < len(candidates) {
			timerCh = timer.C
		}

		select {
		case res := <-results:
			completed++
			if res.err == nil {
				cancel()
				return res.conn, nil
			}
			lastErr = res.err
			if launched < len(candidates) {
				if !timer.Stop() {
					select {
					case <-timer.C:
					default:
					}
				}
				launch(candidates[launched])
				launched++
				if launched < len(candidates) {
					timer.Reset(stagger)
				}
			}
		case <-timerCh:
			launch(candidates[launched])
			launched++
			if launched < len(candidates) {
				timer.Reset(stagger)
			}
		case <-ctx.Done():
			mu.Lock()
			alreadyWon := finished
			finished = true
			mu.Unlock()
			cancel()
			if alreadyWon {
				for {
					res := <-results
					if res.conn != nil {
						_ = res.conn.Close()
						break
					}
				}
			}
			return nil, ctx.Err()
		}
	}

	mu.Lock()
	finished = true
	mu.Unlock()
	cancel()
	return nil, lastErr
}

func ipv6Counterpart(ip string) string {
	switch strings.TrimSpace(ip) {
	case "1.1.1.1":
		return "2606:4700:4700::1111"
	case "1.0.0.1":
		return "2606:4700:4700::1001"
	case "1.1.1.2":
		return "2606:4700:4700::1112"
	case "1.1.1.3":
		return "2606:4700:4700::1113"
	case "8.8.8.8":
		return "2001:4860:4860::8888"
	case "8.8.4.4":
		return "2001:4860:4860::8844"
	case "9.9.9.9":
		return "2620:fe::fe"
	case "149.112.112.112":
		return "2620:fe::9"
	case "94.140.14.14":
		return "2a10:50c0::ad1:ff"
	case "94.140.15.15":
		return "2a10:50c0::ad2:ff"
	case "208.67.222.222":
		return "2620:119:35::35"
	case "208.67.220.220":
		return "2620:119:53::53"
	case "208.67.222.123":
		return "2620:119:35::123"
	}
	return ""
}

func resolveBootstrapIPs(host string, r *Resolver) []string {
	var out []string
	addUnique := func(ip string) {
		if ip == "" {
			return
		}
		for _, existing := range out {
			if existing == ip {
				return
			}
		}
		out = append(out, ip)
	}

	if r != nil {
		r.mu.RLock()
		primary := r.primaryServer
		dohURL := r.dohURL
		r.mu.RUnlock()
		if net.ParseIP(primary) != nil && dohURL != "" {
			if u, err := url.Parse(dohURL); err == nil && strings.EqualFold(u.Hostname(), host) {
				addUnique(primary)
				addUnique(ipv6Counterpart(primary))
			}
		}
	}
	switch strings.ToLower(host) {
	case "cloudflare-dns.com", "one.one.one.one", "1dot1dot1dot1.cloudflare-dns.com", "odoh.cloudflare-dns.com":
		addUnique("1.1.1.1")
		addUnique("2606:4700:4700::1111")
	case "family.cloudflare-dns.com":
		addUnique("1.1.1.3")
		addUnique("2606:4700:4700::1113")
	case "dns.google":
		addUnique("8.8.8.8")
		addUnique("2001:4860:4860::8888")
	case "dns.quad9.net":
		addUnique("9.9.9.9")
		addUnique("2620:fe::fe")
	case "dns.adguard-dns.com", "dns.adguard.com":
		addUnique("94.140.14.14")
		addUnique("2a10:50c0::ad1:ff")
	case "doh.opendns.com", "dns.opendns.com":
		addUnique("208.67.222.222")
		addUnique("2620:119:35::35")
	case "doh.familyshield.opendns.com":
		addUnique("208.67.222.123")
		addUnique("2620:119:35::123")
	}
	return out
}

func resolveBootstrapIP(host string, r *Resolver) string {
	ips := resolveBootstrapIPs(host, r)
	if len(ips) > 0 {
		return ips[0]
	}
	return ""
}
