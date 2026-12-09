//go:build linux

package tunnel

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"strconv"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"golang.org/x/sys/unix"
)

// TproxyDns6 is a lightweight IPv6 TPROXY DNS relay intended to run inside a
// privileged root process (CAP_NET_ADMIN). It accepts transparently redirected
// IPv6 UDP and TCP DNS packets on [::]:listenPort and forwards them over IPv4
// loopback to BlockAds's standalone Go DNS engine (e.g. 127.0.0.1:15353).
//
// This works around stock Android GKI kernels compiled without CONFIG_IP6_NF_NAT
// while still using CONFIG_NF_TPROXY_IPV6 + CONFIG_IP6_NF_MANGLE.
type TproxyDns6 struct {
	mu          sync.Mutex
	running     atomic.Bool
	udpConn     *net.UDPConn
	tcpListener net.Listener
	cancel      context.CancelFunc
	wg          sync.WaitGroup
}

// NewTproxyDns6 constructs a new TproxyDns6 relay instance.
func NewTproxyDns6() *TproxyDns6 {
	return &TproxyDns6{}
}

// IsRunning reports whether the relay is currently listening.
func (t *TproxyDns6) IsRunning() bool {
	return t.running.Load()
}

// Start binds transparent IPv6 UDP and TCP listeners on [::]:listenPort and
// relays all DNS traffic to forwardAddr (for example "127.0.0.1:15353").
func (t *TproxyDns6) Start(listenPort int, forwardAddr string) error {
	if listenPort <= 0 || listenPort > 65535 {
		return fmt.Errorf("invalid listen port: %d", listenPort)
	}
	if forwardAddr == "" {
		return errors.New("forwardAddr must not be empty")
	}

	t.Stop()

	ctx, cancel := context.WithCancel(context.Background())
	listenAddr := net.JoinHostPort("::", strconv.Itoa(listenPort))

	udpLC := net.ListenConfig{
		Control: func(network, address string, c syscall.RawConn) error {
			var sockErr error
			if err := c.Control(func(fd uintptr) {
				if e := unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_REUSEADDR, 1); e != nil {
					sockErr = fmt.Errorf("SO_REUSEADDR: %w", e)
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_V6ONLY, 1); e != nil {
					sockErr = fmt.Errorf("IPV6_V6ONLY: %w", e)
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_TRANSPARENT, 1); e != nil {
					sockErr = fmt.Errorf("IPV6_TRANSPARENT: %w", e)
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_RECVORIGDSTADDR, 1); e != nil {
					sockErr = fmt.Errorf("IPV6_RECVORIGDSTADDR: %w", e)
					return
				}
			}); err != nil {
				return err
			}
			return sockErr
		},
	}

	pc, err := udpLC.ListenPacket(ctx, "udp6", listenAddr)
	if err != nil {
		cancel()
		return fmt.Errorf("listen udp6 tproxy %s: %w", listenAddr, err)
	}
	udpConn, ok := pc.(*net.UDPConn)
	if !ok {
		_ = pc.Close()
		cancel()
		return errors.New("unexpected packet conn type")
	}

	tcpLC := net.ListenConfig{
		Control: func(network, address string, c syscall.RawConn) error {
			var sockErr error
			if err := c.Control(func(fd uintptr) {
				if e := unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_REUSEADDR, 1); e != nil {
					sockErr = fmt.Errorf("SO_REUSEADDR: %w", e)
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_V6ONLY, 1); e != nil {
					sockErr = fmt.Errorf("IPV6_V6ONLY: %w", e)
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_TRANSPARENT, 1); e != nil {
					sockErr = fmt.Errorf("IPV6_TRANSPARENT: %w", e)
					return
				}
			}); err != nil {
				return err
			}
			return sockErr
		},
	}

	tcpLn, err := tcpLC.Listen(ctx, "tcp6", listenAddr)
	if err != nil {
		_ = udpConn.Close()
		cancel()
		return fmt.Errorf("listen tcp6 tproxy %s: %w", listenAddr, err)
	}

	t.mu.Lock()
	t.udpConn = udpConn
	t.tcpListener = tcpLn
	t.cancel = cancel
	t.running.Store(true)
	t.mu.Unlock()

	t.wg.Add(2)
	go t.serveUDP(ctx, udpConn, forwardAddr)
	go t.serveTCP(ctx, tcpLn, forwardAddr)

	logf("TproxyDns6 started on %s -> %s", listenAddr, forwardAddr)
	return nil
}

// Stop shuts down the UDP and TCP TPROXY listeners and waits for loops to exit.
func (t *TproxyDns6) Stop() {
	t.mu.Lock()
	cancel := t.cancel
	udpConn := t.udpConn
	tcpLn := t.tcpListener
	t.cancel = nil
	t.udpConn = nil
	t.tcpListener = nil
	t.running.Store(false)
	t.mu.Unlock()

	if cancel != nil {
		cancel()
	}
	if udpConn != nil {
		_ = udpConn.Close()
	}
	if tcpLn != nil {
		_ = tcpLn.Close()
	}
	t.wg.Wait()
}

func (t *TproxyDns6) serveUDP(ctx context.Context, conn *net.UDPConn, forwardAddr string) {
	defer t.wg.Done()
	sem := make(chan struct{}, 256)
	buf := make([]byte, 4096)
	oob := make([]byte, 1024)

	for {
		n, oobn, _, srcAddr, err := conn.ReadMsgUDP(buf, oob)
		if err != nil {
			if ctx.Err() != nil || !t.running.Load() {
				return
			}
			continue
		}
		if n == 0 || srcAddr == nil {
			continue
		}

		origDst, err := parseOrigDst6(oob[:oobn], srcAddr.Zone)
		if err != nil {
			continue
		}

		payload := make([]byte, n)
		copy(payload, buf[:n])
		srcCopy := &net.UDPAddr{
			IP:   append(net.IP(nil), srcAddr.IP...),
			Port: srcAddr.Port,
			Zone: srcAddr.Zone,
		}

		select {
		case sem <- struct{}{}:
			go func() {
				defer func() { <-sem }()
				relayUDPPacket(ctx, payload, srcCopy, origDst, forwardAddr)
			}()
		default:
			// Drop under extreme burst rather than spawning unbounded goroutines.
		}
	}
}

func relayUDPPacket(ctx context.Context, query []byte, clientAddr, origDst *net.UDPAddr, forwardAddr string) {
	upConn, err := net.DialTimeout("udp4", forwardAddr, 5*time.Second)
	if err != nil {
		return
	}
	defer upConn.Close()
	_ = upConn.SetDeadline(time.Now().Add(5 * time.Second))

	if _, err := upConn.Write(query); err != nil {
		return
	}
	resp := make([]byte, 4096)
	rn, err := upConn.Read(resp)
	if err != nil || rn == 0 {
		return
	}

	replyLC := net.ListenConfig{
		Control: func(network, address string, c syscall.RawConn) error {
			var sockErr error
			if err := c.Control(func(fd uintptr) {
				if e := unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_REUSEADDR, 1); e != nil {
					sockErr = e
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_REUSEPORT, 1); e != nil {
					sockErr = e
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_V6ONLY, 1); e != nil {
					sockErr = e
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_TRANSPARENT, 1); e != nil {
					sockErr = e
					return
				}
			}); err != nil {
				return err
			}
			return sockErr
		},
	}

	replyConn, err := replyLC.ListenPacket(ctx, "udp6", origDst.String())
	if err != nil {
		return
	}
	defer replyConn.Close()
	_ = replyConn.SetWriteDeadline(time.Now().Add(2 * time.Second))
	_, _ = replyConn.WriteTo(resp[:rn], clientAddr)
}

func (t *TproxyDns6) serveTCP(ctx context.Context, ln net.Listener, forwardAddr string) {
	defer t.wg.Done()
	sem := make(chan struct{}, 128)

	for {
		clientConn, err := ln.Accept()
		if err != nil {
			if ctx.Err() != nil || !t.running.Load() {
				return
			}
			continue
		}

		select {
		case sem <- struct{}{}:
			go func() {
				defer func() { <-sem }()
				relayTCPConn(clientConn, forwardAddr)
			}()
		default:
			_ = clientConn.Close()
		}
	}
}

func relayTCPConn(clientConn net.Conn, forwardAddr string) {
	defer clientConn.Close()

	upConn, err := net.DialTimeout("tcp4", forwardAddr, 5*time.Second)
	if err != nil {
		return
	}
	defer upConn.Close()

	deadline := time.Now().Add(15 * time.Second)
	_ = clientConn.SetDeadline(deadline)
	_ = upConn.SetDeadline(deadline)

	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		_, _ = io.Copy(upConn, clientConn)
		if tc, ok := upConn.(*net.TCPConn); ok {
			_ = tc.CloseWrite()
		}
	}()
	go func() {
		defer wg.Done()
		_, _ = io.Copy(clientConn, upConn)
		if tc, ok := clientConn.(*net.TCPConn); ok {
			_ = tc.CloseWrite()
		}
	}()
	wg.Wait()
}

// parseOrigDst6 extracts the original IPv6 destination address from socket
// control messages populated by IPV6_RECVORIGDSTADDR.
func parseOrigDst6(oob []byte, fallbackZone string) (*net.UDPAddr, error) {
	msgs, err := unix.ParseSocketControlMessage(oob)
	if err != nil {
		return nil, err
	}
	for _, m := range msgs {
		if m.Header.Level == unix.IPPROTO_IPV6 && m.Header.Type == unix.IPV6_ORIGDSTADDR {
			// struct sockaddr_in6:
			// [0:2]  sin6_family
			// [2:4]  sin6_port (big-endian)
			// [4:8]  sin6_flowinfo
			// [8:24] sin6_addr (16 bytes)
			// [24:28] sin6_scope_id
			if len(m.Data) < 28 {
				return nil, fmt.Errorf("short sockaddr_in6: %d bytes", len(m.Data))
			}
			port := int(binary.BigEndian.Uint16(m.Data[2:4]))
			ip := make(net.IP, net.IPv6len)
			copy(ip, m.Data[8:24])
			zone := ""
			if ip.IsLinkLocalUnicast() {
				zone = fallbackZone
			}
			return &net.UDPAddr{IP: ip, Port: port, Zone: zone}, nil
		}
	}
	return nil, errors.New("IPV6_ORIGDSTADDR control message not found")
}
