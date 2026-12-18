package masque

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/apernet/quic-go"
	"github.com/apernet/quic-go/http3"
	"github.com/nqmgaming/blockads-tunnel/internal/proxy"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
)

const (
	masqueDialTimeout     = 15 * time.Second
	masqueSettingsTimeout = 3 * time.Second
	defaultMasquePath     = "/.well-known/masque/ip/*/*/"
	masqueCapsuleProtocol = "?1"
)

// Client handles encrypted communication to a MASQUE proxy node over HTTP/3.
// It establishes an RFC 9484 CONNECT-IP tunnel, negotiates an IPv4 address
// with capsules, and exposes TCP dialing through a userspace gVisor stack.
type Client struct {
	config     *Config
	serverAddr string
	protectFn  func(fd int) bool

	mu          sync.Mutex
	startMu     sync.Mutex
	startCancel context.CancelFunc
	sess        *session
}

// Ensure Client implements proxy.Client
var _ proxy.Client = (*Client)(nil)

// NewClient creates an initialized MASQUE client.
func NewClient(cfg *Config, protectFn func(fd int) bool) (*Client, error) {
	return &Client{
		config:     cfg,
		serverAddr: net.JoinHostPort(cfg.Server, strconv.Itoa(cfg.Port)),
		protectFn:  protectFn,
	}, nil
}

// Protocol returns "masque".
func (c *Client) Protocol() string {
	return "masque"
}

// ServerAddress returns host:port.
func (c *Client) ServerAddress() string {
	return c.serverAddr
}

// Tag returns profile tag or name.
func (c *Client) Tag() string {
	return c.config.Tag
}

// Config returns underlying config.
func (c *Client) Config() *Config {
	return c.config
}

// SetProtectFn updates the socket protection callback.
func (c *Client) SetProtectFn(fn func(fd int) bool) {
	c.mu.Lock()
	c.protectFn = fn
	c.mu.Unlock()
}

func (c *Client) ensureStarted(ctx context.Context) (*session, error) {
	c.startMu.Lock()
	defer c.startMu.Unlock()

	c.mu.Lock()
	if s := c.sess; s != nil && !s.isClosed() {
		c.mu.Unlock()
		return s, nil
	} else if s != nil {
		c.sess = nil
		c.mu.Unlock()
		_ = s.close()
	} else {
		c.mu.Unlock()
	}

	startCtx, cancel := context.WithCancel(ctx)
	c.mu.Lock()
	protectFn := c.protectFn
	c.startCancel = cancel
	c.mu.Unlock()
	defer func() {
		c.mu.Lock()
		c.startCancel = nil
		c.mu.Unlock()
		cancel()
	}()

	s, err := c.dialSession(startCtx, protectFn)
	if err != nil {
		return nil, err
	}
	if err := startCtx.Err(); err != nil {
		_ = s.close()
		return nil, err
	}

	c.mu.Lock()
	if startCtx.Err() != nil {
		c.mu.Unlock()
		_ = s.close()
		return nil, startCtx.Err()
	}
	c.sess = s
	c.mu.Unlock()
	return s, nil
}

// Close terminates the active session.
func (c *Client) Close() error {
	c.mu.Lock()
	if c.startCancel != nil {
		c.startCancel()
	}
	s := c.sess
	c.sess = nil
	c.mu.Unlock()
	if s != nil {
		return s.close()
	}
	return nil
}

func (c *Client) dialSession(ctx context.Context, protectFn func(fd int) bool) (s *session, retErr error) {
	udpAddr, err := net.ResolveUDPAddr("udp", c.serverAddr)
	if err != nil {
		return nil, fmt.Errorf("resolve masque server %s failed: %w", c.serverAddr, err)
	}

	udpConn, err := net.ListenUDP("udp", nil)
	if err != nil {
		return nil, fmt.Errorf("create masque udp socket failed: %w", err)
	}
	if protectFn != nil {
		rawConn, cerr := udpConn.SyscallConn()
		if cerr == nil {
			var protectErr error
			_ = rawConn.Control(func(fd uintptr) {
				if !protectFn(int(fd)) {
					protectErr = fmt.Errorf("protect socket fd=%d failed", fd)
				}
			})
			if protectErr != nil {
				udpConn.Close()
				return nil, protectErr
			}
		}
	}

	alpn := []string{"h3"}
	if c.config.ALPN != "" {
		alpn = strings.Split(c.config.ALPN, ",")
		for i := range alpn {
			alpn[i] = strings.TrimSpace(alpn[i])
		}
	}
	serverName := strings.TrimSpace(c.config.SNI)
	if serverName == "" {
		serverName = c.config.Server
	}
	tlsConfig := &tls.Config{
		ServerName:         serverName,
		InsecureSkipVerify: c.config.AllowInsecure,
		NextProtos:         alpn,
	}
	quicConfig := &quic.Config{
		EnableDatagrams: true,
		MaxIdleTimeout:  30 * time.Second,
		KeepAlivePeriod: 10 * time.Second,
	}

	qconn, err := quic.Dial(ctx, udpConn, udpAddr, tlsConfig, quicConfig)
	if err != nil {
		udpConn.Close()
		return nil, fmt.Errorf("dial masque quic %s failed: %w", c.serverAddr, err)
	}
	defer func() {
		if retErr != nil {
			_ = qconn.CloseWithError(0, "setup failed")
		}
	}()

	tr := &http3.Transport{
		EnableDatagrams: true,
	}
	clientConn := tr.NewClientConn(qconn)

	select {
	case <-clientConn.ReceivedSettings():
	case <-ctx.Done():
		return nil, fmt.Errorf("masque: waiting for HTTP/3 settings: %w", ctx.Err())
	case <-time.After(masqueSettingsTimeout):
	}

	useDatagrams := false
	if settings := clientConn.Settings(); settings != nil && settings.EnableDatagrams {
		st := qconn.ConnectionState()
		useDatagrams = st.SupportsDatagrams.Remote && st.SupportsDatagrams.Local
	}

	reqStream, err := clientConn.OpenRequestStream(ctx)
	if err != nil {
		return nil, fmt.Errorf("open masque request stream failed: %w", err)
	}

	authority := c.authority()
	reqURL := "https://" + authority + c.requestPath()
	req, err := http.NewRequestWithContext(ctx, http.MethodConnect, reqURL, nil)
	if err != nil {
		reqStream.CancelRead(0)
		_ = reqStream.Close()
		return nil, err
	}
	req.Proto = "connect-ip"
	req.Host = authority
	req.Header.Set("Capsule-Protocol", masqueCapsuleProtocol)
	if c.config.User != "" || c.config.Password != "" {
		req.SetBasicAuth(c.config.User, c.config.Password)
	}

	if err := reqStream.SendRequestHeader(req); err != nil {
		reqStream.CancelRead(0)
		_ = reqStream.Close()
		return nil, fmt.Errorf("send masque request header failed: %w", err)
	}

	deadline := time.Now().Add(masqueDialTimeout)
	if ctxDeadline, ok := ctx.Deadline(); ok {
		deadline = ctxDeadline
	}
	_ = reqStream.SetReadDeadline(deadline)
	resp, err := reqStream.ReadResponse()
	_ = reqStream.SetReadDeadline(time.Time{})
	if err != nil {
		reqStream.CancelRead(0)
		_ = reqStream.Close()
		return nil, fmt.Errorf("read masque response failed: %w", err)
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		reqStream.CancelRead(0)
		_ = reqStream.Close()
		return nil, fmt.Errorf("masque proxy error: status %d %s", resp.StatusCode, resp.Status)
	}

	s = newSession(qconn, clientConn, reqStream, useDatagrams)
	go s.readLoop()
	if useDatagrams {
		go s.readDatagramLoop()
	}
	if err := s.requestIPv4(); err != nil {
		_ = s.close()
		return nil, err
	}

	select {
	case <-s.assigned:
		return s, nil
	case err := <-s.errCh:
		_ = s.close()
		return nil, err
	case <-ctx.Done():
		_ = s.close()
		return nil, fmt.Errorf("masque: waiting for address assignment: %w", ctx.Err())
	case <-s.ctx.Done():
		_ = s.close()
		return nil, errors.New("masque: session closed")
	}
}

func (c *Client) authority() string {
	host := strings.TrimSpace(c.config.SNI)
	if host == "" {
		host = c.config.Server
	}
	if c.config.Port != 443 {
		return net.JoinHostPort(host, strconv.Itoa(c.config.Port))
	}
	return host
}

func (c *Client) requestPath() string {
	p := strings.TrimSpace(c.config.Path)
	if p == "" {
		p = defaultMasquePath
	}
	p = strings.ReplaceAll(p, "{target}", "*")
	p = strings.ReplaceAll(p, "{ipproto}", "*")
	p = strings.ReplaceAll(p, "{?target,ipproto}", "?target=*&ipproto=*")
	if !strings.HasPrefix(p, "/") {
		p = "/" + p
	}
	return p
}

// Ping measures the round-trip latency to the MASQUE server by establishing
// the CONNECT-IP tunnel and receiving an address assignment.
func (c *Client) Ping(ctx context.Context) (time.Duration, error) {
	start := time.Now()
	if _, err := c.ensureStarted(ctx); err != nil {
		return 0, err
	}
	return time.Since(start), nil
}

// DialTCP establishes a TCP connection to targetIP:targetPort through the
// CONNECT-IP tunnel.
func (c *Client) DialTCP(targetIP net.IP, targetPort int) (net.Conn, error) {
	if targetIP == nil {
		return nil, errors.New("masque: nil target IP")
	}
	ip4 := targetIP.To4()
	if ip4 == nil {
		return nil, fmt.Errorf("masque: IPv6 target %s is not supported", targetIP)
	}
	ctx, cancel := context.WithTimeout(context.Background(), masqueDialTimeout)
	defer cancel()

	s, err := c.ensureStarted(ctx)
	if err != nil {
		return nil, err
	}
	stack := s.stackSnapshot()
	if stack == nil {
		return nil, errors.New("masque: tunnel not ready")
	}
	fa := tcpip.FullAddress{
		NIC:  masqueNICID,
		Addr: tcpip.AddrFromSlice(ip4),
		Port: uint16(targetPort),
	}
	conn, err := gonet.DialContextTCP(ctx, stack, fa, ipv4.ProtocolNumber)
	if err != nil {
		return nil, fmt.Errorf("masque: dial %s:%d: %w", targetIP, targetPort, err)
	}
	return conn, nil
}
