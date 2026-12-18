package openvpn

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"

	ovpnconfig "github.com/galang-rs/ovpn/pkg/config"
	ovpntunnel "github.com/galang-rs/ovpn/pkg/tunnel"
	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
)

const (
	openvpnNICID      = 1
	openvpnDefaultMTU = 1500
)

var (
	handshakeTimeout = 30 * time.Second
	dialTimeout      = 15 * time.Second
)

// Client is an OpenVPN outbound that exposes TCP dialing through a userspace
// gVisor stack. The engine filters DNS/flows first and only calls DialTCP for
// allowed destinations.
type Client struct {
	mu          sync.Mutex
	cancelMu    sync.Mutex
	startCancel context.CancelFunc
	cfg         *Config
	opts        *ovpnconfig.OpenVPNOptions
	protectFn   func(fd int) bool
	tun         *ovpntunnel.TUN
	stack       *stack.Stack
	ep          *channel.Endpoint
	cancel      context.CancelFunc
	started     bool
	remoteAddr  string
}

// NewClient parses the OpenVPN config and prepares a lazy outbound client.
func NewClient(cfg *Config, protectFn func(fd int) bool) (*Client, error) {
	opts, err := parseOptions(cfg)
	if err != nil {
		return nil, err
	}
	return &Client{
		cfg:        cfg,
		opts:       opts,
		protectFn:  protectFn,
		remoteAddr: net.JoinHostPort(opts.Remote, opts.Port),
	}, nil
}

// SetProtectFn updates the socket protection callback used for the next dial.
func (c *Client) SetProtectFn(fn func(fd int) bool) {
	c.mu.Lock()
	c.protectFn = fn
	c.mu.Unlock()
}

// ServerAddress returns the OpenVPN server host:port.
func (c *Client) ServerAddress() string { return c.remoteAddr }

// Protocol returns the engine protocol name.
func (c *Client) Protocol() string { return "openvpn" }

// Tag returns a short label for logs.
func (c *Client) Tag() string { return "openvpn" }

// DialTCP opens a TCP connection to targetIP:targetPort through the tunnel.
func (c *Client) DialTCP(targetIP net.IP, targetPort int) (net.Conn, error) {
	if targetIP == nil {
		return nil, errors.New("openvpn: nil target IP")
	}
	ip4 := targetIP.To4()
	if ip4 == nil {
		return nil, fmt.Errorf("openvpn: IPv6 target %s is not supported", targetIP)
	}
	if err := c.ensureStarted(); err != nil {
		return nil, err
	}

	c.mu.Lock()
	s := c.stack
	c.mu.Unlock()
	if s == nil {
		return nil, errors.New("openvpn: tunnel not running")
	}

	ctx, cancel := context.WithTimeout(context.Background(), dialTimeout)
	defer cancel()
	fa := tcpip.FullAddress{
		NIC:  openvpnNICID,
		Addr: tcpip.AddrFromSlice(ip4),
		Port: uint16(targetPort),
	}
	conn, err := gonet.DialContextTCP(ctx, s, fa, ipv4.ProtocolNumber)
	if err != nil {
		return nil, fmt.Errorf("openvpn: dial %s:%d: %w", targetIP, targetPort, err)
	}
	return conn, nil
}

// Close tears down the tunnel and userspace stack.
func (c *Client) Close() error {
	c.cancelStart()
	c.mu.Lock()
	defer c.mu.Unlock()
	c.closeLocked()
	return nil
}

func (c *Client) setStartCancel(fn context.CancelFunc) {
	c.cancelMu.Lock()
	c.startCancel = fn
	c.cancelMu.Unlock()
}

func (c *Client) cancelStart() {
	c.cancelMu.Lock()
	fn := c.startCancel
	c.cancelMu.Unlock()
	if fn != nil {
		fn()
	}
}

func (c *Client) closeLocked() {
	if c.cancel != nil {
		c.cancel()
		c.cancel = nil
	}
	if c.stack != nil {
		c.stack.Close()
		c.stack = nil
	}
	if c.ep != nil {
		c.ep.Close()
		c.ep = nil
	}
	if c.tun != nil {
		_ = c.tun.Close()
		c.tun = nil
	}
	c.started = false
}

func (c *Client) ensureStarted() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.started {
		return nil
	}
	if c.tun != nil || c.stack != nil {
		c.closeLocked()
	}

	ctx, cancel := context.WithTimeout(context.Background(), handshakeTimeout)
	c.setStartCancel(cancel)
	defer func() {
		c.setStartCancel(nil)
		cancel()
	}()
	dialer := &protectedDialer{protectFn: c.protectFn}
	tun, err := ovpntunnel.Start(ctx, dialer, ovpnconfig.NewConfig(
		ovpnconfig.WithOpenVPNOptions(c.opts),
		ovpnconfig.WithLogger(ovpnLogger{}),
	))
	if err != nil {
		return fmt.Errorf("openvpn: connect %s: %w", c.remoteAddr, err)
	}

	info := tun.TunnelInfo()
	ip4 := net.ParseIP(info.IP).To4()
	if ip4 == nil {
		_ = tun.Close()
		return fmt.Errorf("openvpn: server did not assign an IPv4 address (got %q)", info.IP)
	}
	mtu := info.MTU
	if mtu <= 0 || mtu > 65535 {
		mtu = openvpnDefaultMTU
	}
	prefix := prefixFromMask(info.NetMask)

	s := stack.New(stack.Options{
		NetworkProtocols:   []stack.NetworkProtocolFactory{ipv4.NewProtocol},
		TransportProtocols: []stack.TransportProtocolFactory{tcp.NewProtocol, udp.NewProtocol},
	})
	ep := channel.New(1024, uint32(mtu), "")
	if err := s.CreateNIC(openvpnNICID, ep); err != nil {
		_ = tun.Close()
		s.Close()
		ep.Close()
		return fmt.Errorf("openvpn: create NIC: %v", err)
	}
	pa := tcpip.ProtocolAddress{
		Protocol: ipv4.ProtocolNumber,
		AddressWithPrefix: tcpip.AddressWithPrefix{
			Address:   tcpip.AddrFromSlice(ip4),
			PrefixLen: prefix,
		},
	}
	if err := s.AddProtocolAddress(openvpnNICID, pa, stack.AddressProperties{}); err != nil {
		_ = tun.Close()
		s.Close()
		ep.Close()
		return fmt.Errorf("openvpn: assign %s/%d: %v", info.IP, prefix, err)
	}
	s.SetRouteTable([]tcpip.Route{{Destination: header.IPv4EmptySubnet, NIC: openvpnNICID}})

	pumpCtx, pumpCancel := context.WithCancel(context.Background())
	c.tun = tun
	c.stack = s
	c.ep = ep
	c.cancel = pumpCancel
	c.started = true
	go pumpOutbound(pumpCtx, ep, tun)
	go pumpInbound(pumpCtx, tun, ep, mtu)
	logf("OpenVPN tunnel up: local=%s gw=%s mtu=%d remote=%s", info.IP, info.GW, mtu, c.remoteAddr)
	return nil
}

func pumpOutbound(ctx context.Context, ep *channel.Endpoint, tun *ovpntunnel.TUN) {
	for {
		pkt := ep.ReadContext(ctx)
		if pkt == nil {
			return
		}
		v := pkt.ToView()
		data := append([]byte(nil), v.AsSlice()...)
		v.Release()
		pkt.DecRef()
		if len(data) == 0 {
			continue
		}
		if _, err := tun.Write(data); err != nil {
			return
		}
	}
}

func pumpInbound(ctx context.Context, tun *ovpntunnel.TUN, ep *channel.Endpoint, _ int) {
	buf := make([]byte, 65535)
	for {
		select {
		case <-ctx.Done():
			return
		default:
		}
		n, err := tun.Read(buf)
		if err != nil {
			return
		}
		if n < 1 {
			continue
		}
		if n > len(buf) {
			n = len(buf)
		}
		raw := buf[:n]
		if raw[0]>>4 != 4 {
			continue
		}
		pkt := stack.NewPacketBuffer(stack.PacketBufferOptions{
			Payload: buffer.MakeWithData(append([]byte(nil), raw...)),
		})
		ep.InjectInbound(ipv4.ProtocolNumber, pkt)
		pkt.DecRef()
	}
}

func prefixFromMask(mask string) int {
	mask = strings.TrimSpace(mask)
	if mask == "" {
		return 24
	}
	if strings.Contains(mask, ".") {
		ip := net.ParseIP(mask).To4()
		if ip == nil {
			return 24
		}
		ones, bits := net.IPMask(ip).Size()
		if bits == 32 && ones > 0 {
			return ones
		}
		return 24
	}
	if n, err := strconv.Atoi(mask); err == nil && n > 0 && n <= 32 {
		return n
	}
	return 24
}

type protectedDialer struct {
	protectFn func(fd int) bool
}

func (d *protectedDialer) DialContext(ctx context.Context, network, endpoint string) (net.Conn, error) {
	nd := &net.Dialer{Timeout: dialTimeout}
	if d.protectFn != nil {
		protect := d.protectFn
		nd.Control = func(_, _ string, c syscall.RawConn) error {
			return c.Control(func(fd uintptr) {
				protect(int(fd))
			})
		}
	}
	return nd.DialContext(ctx, network, endpoint)
}

func logf(format string, args ...any) {
	log.Printf("[BlockAds/Go] "+format, args...)
}

type ovpnLogger struct{}

func (ovpnLogger) Debugf(string, ...any) {}
func (ovpnLogger) Infof(format string, args ...any) {
	logf("[OpenVPN] "+format, args...)
}
func (ovpnLogger) Warnf(format string, args ...any) {
	logf("[OpenVPN] "+format, args...)
}
func (ovpnLogger) Errorf(format string, args ...any) {
	logf("[OpenVPN] "+format, args...)
}
