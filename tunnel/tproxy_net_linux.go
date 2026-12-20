//go:build linux

package tunnel

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/miekg/dns"
	"golang.org/x/sys/unix"
)

const (
	// tproxyBypassMark exempts direct carrier-passthrough DNS sockets (e.g.
	// ipv4only.arpa for Android 464XLAT NAT64 prefix discovery) from our
	// mangle OUTPUT mark rules so they reach the carrier DNS64 server directly.
	tproxyBypassMark = 0x400000
)

func listenTproxyUDP6(ctx context.Context, addr string) (*net.UDPConn, error) {
	lc := net.ListenConfig{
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
	pc, err := lc.ListenPacket(ctx, "udp6", addr)
	if err != nil {
		return nil, fmt.Errorf("listen udp6 tproxy %s: %w", addr, err)
	}
	uc, ok := pc.(*net.UDPConn)
	if !ok {
		_ = pc.Close()
		return nil, errors.New("unexpected udp6 packet conn type")
	}
	return uc, nil
}

func listenTproxyTCP6(ctx context.Context, addr string) (net.Listener, error) {
	lc := net.ListenConfig{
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
	ln, err := lc.Listen(ctx, "tcp6", addr)
	if err != nil {
		return nil, fmt.Errorf("listen tcp6 tproxy %s: %w", addr, err)
	}
	return ln, nil
}

func listenTproxyUDP4(ctx context.Context, addr string) (*net.UDPConn, error) {
	lc := net.ListenConfig{
		Control: func(network, address string, c syscall.RawConn) error {
			var sockErr error
			if err := c.Control(func(fd uintptr) {
				if e := unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_REUSEADDR, 1); e != nil {
					sockErr = fmt.Errorf("SO_REUSEADDR: %w", e)
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.SOL_IP, unix.IP_TRANSPARENT, 1); e != nil {
					sockErr = fmt.Errorf("IP_TRANSPARENT: %w", e)
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.SOL_IP, unix.IP_RECVORIGDSTADDR, 1); e != nil {
					sockErr = fmt.Errorf("IP_RECVORIGDSTADDR: %w", e)
					return
				}
			}); err != nil {
				return err
			}
			return sockErr
		},
	}
	pc, err := lc.ListenPacket(ctx, "udp4", addr)
	if err != nil {
		return nil, fmt.Errorf("listen udp4 tproxy %s: %w", addr, err)
	}
	uc, ok := pc.(*net.UDPConn)
	if !ok {
		_ = pc.Close()
		return nil, errors.New("unexpected udp4 packet conn type")
	}
	return uc, nil
}

func listenTproxyTCP4(ctx context.Context, addr string) (net.Listener, error) {
	lc := net.ListenConfig{
		Control: func(network, address string, c syscall.RawConn) error {
			var sockErr error
			if err := c.Control(func(fd uintptr) {
				if e := unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_REUSEADDR, 1); e != nil {
					sockErr = fmt.Errorf("SO_REUSEADDR: %w", e)
					return
				}
				if e := unix.SetsockoptInt(int(fd), unix.SOL_IP, unix.IP_TRANSPARENT, 1); e != nil {
					sockErr = fmt.Errorf("IP_TRANSPARENT: %w", e)
					return
				}
			}); err != nil {
				return err
			}
			return sockErr
		},
	}
	ln, err := lc.Listen(ctx, "tcp4", addr)
	if err != nil {
		return nil, fmt.Errorf("listen tcp4 tproxy %s: %w", addr, err)
	}
	return ln, nil
}

func isCarrierSystemDNSQuery(rawDNS []byte) bool {
	var msg dns.Msg
	if err := msg.Unpack(rawDNS); err != nil || len(msg.Question) == 0 {
		return false
	}
	name := strings.ToLower(strings.TrimSuffix(msg.Question[0].Name, "."))
	if name == "ipv4only.arpa" {
		return true
	}
	return name == "3gppnetwork.org" || strings.HasSuffix(name, ".3gppnetwork.org")
}

func findInterfaceForLocalIP(ip net.IP) string {
	if ip == nil || ip.IsLoopback() || ip.IsUnspecified() {
		return ""
	}
	ifaces, err := net.Interfaces()
	if err != nil {
		return ""
	}
	for _, iface := range ifaces {
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			if ipNet, ok := a.(*net.IPNet); ok && ipNet.IP.Equal(ip) {
				return iface.Name
			}
		}
	}
	return ""
}

func newDirectBypassDialer(localIP net.IP) net.Dialer {
	ifaceName := findInterfaceForLocalIP(localIP)
	return net.Dialer{
		Timeout: 5 * time.Second,
		Control: func(network, address string, c syscall.RawConn) error {
			var sockErr error
			if err := c.Control(func(fd uintptr) {
				if e := unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_MARK, tproxyBypassMark); e != nil {
					sockErr = e
					return
				}
				if ifaceName != "" {
					_ = unix.SetsockoptString(int(fd), unix.SOL_SOCKET, unix.SO_BINDTODEVICE, ifaceName)
				}
			}); err != nil {
				return err
			}
			return sockErr
		},
	}
}

// relayDirectUDPPacket forwards a carrier/system DNS query (such as
// ipv4only.arpa) directly to the original destination DNS server using
// SO_MARK=tproxyBypassMark (so iptables skips TPROXY) and SO_BINDTODEVICE
// (so Android routes it out the exact interface even during background
// network validation or IMS).
func relayDirectUDPPacket(ctx context.Context, isIPv6 bool, query []byte, clientAddr, origDst *net.UDPAddr) {
	network := "udp4"
	if isIPv6 {
		network = "udp6"
	}
	d := newDirectBypassDialer(clientAddr.IP)
	upConn, err := d.DialContext(ctx, network, origDst.String())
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
	sendTransparentUDPReply(ctx, isIPv6, resp[:rn], clientAddr, origDst)
}

func sendTransparentUDPReply(ctx context.Context, isIPv6 bool, resp []byte, clientAddr, origDst *net.UDPAddr) {
	replyNet := "udp4"
	if isIPv6 {
		replyNet = "udp6"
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
				if isIPv6 {
					if e := unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_V6ONLY, 1); e != nil {
						sockErr = e
						return
					}
					if e := unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_TRANSPARENT, 1); e != nil {
						sockErr = e
						return
					}
				} else {
					if e := unix.SetsockoptInt(int(fd), unix.SOL_IP, unix.IP_TRANSPARENT, 1); e != nil {
						sockErr = e
						return
					}
				}
			}); err != nil {
				return err
			}
			return sockErr
		},
	}

	replyConn, err := replyLC.ListenPacket(ctx, replyNet, origDst.String())
	if err != nil {
		return
	}
	defer replyConn.Close()
	_ = replyConn.SetWriteDeadline(time.Now().Add(2 * time.Second))
	_, _ = replyConn.WriteTo(resp, clientAddr)
}

func pumpTCPBidirectional(clientConn, upConn net.Conn) {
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

// parseOrigDst4 extracts the original IPv4 destination address from socket
// control messages populated by IP_RECVORIGDSTADDR.
func parseOrigDst4(oob []byte) (*net.UDPAddr, error) {
	msgs, err := unix.ParseSocketControlMessage(oob)
	if err != nil {
		return nil, err
	}
	for _, m := range msgs {
		if m.Header.Level == unix.SOL_IP && m.Header.Type == unix.IP_ORIGDSTADDR {
			if len(m.Data) < 16 {
				return nil, fmt.Errorf("short sockaddr_in: %d bytes", len(m.Data))
			}
			port := int(binary.BigEndian.Uint16(m.Data[2:4]))
			ip := make(net.IP, net.IPv4len)
			copy(ip, m.Data[4:8])
			return &net.UDPAddr{IP: ip, Port: port}, nil
		}
	}
	return nil, errors.New("IP_ORIGDSTADDR control message not found")
}
