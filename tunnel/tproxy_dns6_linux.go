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
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/miekg/dns"
	"golang.org/x/sys/unix"
)

const (
	sockDiagByFamily   = 20
	inetDiagNoCookie   = 0xffffffff
	inetDiagMsgMinSize = 72
	// tproxyBypassMark exempts direct carrier-passthrough DNS sockets (e.g.
	// ipv4only.arpa for Android 464XLAT NAT64 prefix discovery) from our
	// mangle OUTPUT mark rules so they reach the carrier DNS64 server directly.
	tproxyBypassMark = 0x400000
)

// TproxyDns6 is a lightweight dual-stack (IPv4 + IPv6) TPROXY DNS relay
// intended to run inside a privileged root process (CAP_NET_ADMIN).
//
// It solves two Root Proxy problems on stock Android GKI kernels:
//  1. Intercepts IPv6 DNS (UDP/TCP port 53) without CONFIG_IP6_NF_NAT using
//     ip6tables -t mangle + TPROXY.
//  2. Resolves the real requesting app UID (sk->sk_uid set by Android DnsResolver
//     via fchown) using NETLINK_SOCK_DIAG, routing whitelisted apps to a dedicated
//     bypass port (bypassAddr) so per-app exclusions work even for netd-proxied
//     DNS queries where iptables -m owner --uid-owner only sees UID 0.
type TproxyDns6 struct {
	mu          sync.Mutex
	running     atomic.Bool
	udpConn6    *net.UDPConn
	tcpLn6      net.Listener
	udpConn4    *net.UDPConn
	tcpLn4      net.Listener
	cancel      context.CancelFunc
	wg          sync.WaitGroup

	wlMu          sync.RWMutex
	whitelistUIDs map[uint32]struct{}
}

// NewTproxyDns6 constructs a new TproxyDns6 relay instance.
func NewTproxyDns6() *TproxyDns6 {
	return &TproxyDns6{}
}

// IsRunning reports whether the relay is currently listening.
func (t *TproxyDns6) IsRunning() bool {
	return t.running.Load()
}

// SetWhitelistUIDs updates the comma-separated list of app UIDs whose DNS
// queries should be routed to bypassAddr instead of forwardAddr.
func (t *TproxyDns6) SetWhitelistUIDs(uidsCsv string) {
	parsed := make(map[uint32]struct{})
	for _, part := range strings.Split(uidsCsv, ",") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		v, err := strconv.ParseUint(part, 10, 32)
		if err == nil && v > 0 {
			parsed[uint32(v)] = struct{}{}
		}
	}
	t.wlMu.Lock()
	t.whitelistUIDs = parsed
	t.wlMu.Unlock()
}

func (t *TproxyDns6) hasWhitelistedUIDs() bool {
	t.wlMu.RLock()
	n := len(t.whitelistUIDs)
	t.wlMu.RUnlock()
	return n > 0
}

func (t *TproxyDns6) isWhitelistedUID(uid uint32) bool {
	if uid == 0 {
		return false
	}
	t.wlMu.RLock()
	_, ok := t.whitelistUIDs[uid]
	t.wlMu.RUnlock()
	return ok
}

// Start binds transparent IPv6 UDP and TCP listeners on [::]:listenPort and
// relays all DNS traffic to forwardAddr.
func (t *TproxyDns6) Start(listenPort int, forwardAddr string) error {
	return t.StartDual(listenPort, forwardAddr, "", false)
}

// StartDualWithUID binds transparent IPv6 (and optionally IPv4) UDP and TCP
// listeners on listenPort, resolves the originating socket's sk_uid via
// NETLINK_SOCK_DIAG for EVERY packet/connection, and forwards it with an 8-byte
// UID framing header ("BDU1" + big-endian uint32 UID) to uidForwardAddr
// (e.g. "127.0.0.1:15357").
func (t *TproxyDns6) StartDualWithUID(listenPort int, uidForwardAddr string, enableIpv4 bool) error {
	if listenPort <= 0 || listenPort > 65535 {
		return fmt.Errorf("invalid listen port: %d", listenPort)
	}
	if uidForwardAddr == "" {
		return errors.New("uidForwardAddr must not be empty")
	}
	return t.startInternal(listenPort, uidForwardAddr, "", enableIpv4, true)
}

// StartDual binds transparent IPv6 (and optionally IPv4) UDP and TCP listeners
// on listenPort. Regular DNS queries are forwarded to forwardAddr; queries
// whose owning socket sk_uid (resolved via NETLINK_SOCK_DIAG) is in
// whitelistUIDs are forwarded to bypassAddr.
func (t *TproxyDns6) StartDual(listenPort int, forwardAddr string, bypassAddr string, enableIpv4 bool) error {
	if listenPort <= 0 || listenPort > 65535 {
		return fmt.Errorf("invalid listen port: %d", listenPort)
	}
	if forwardAddr == "" {
		return errors.New("forwardAddr must not be empty")
	}
	return t.startInternal(listenPort, forwardAddr, bypassAddr, enableIpv4, false)
}

func (t *TproxyDns6) startInternal(listenPort int, forwardAddr string, bypassAddr string, enableIpv4 bool, tagUID bool) error {
	t.Stop()

	ctx, cancel := context.WithCancel(context.Background())
	listenAddr6 := net.JoinHostPort("::", strconv.Itoa(listenPort))

	udpConn6, err := listenTproxyUDP6(ctx, listenAddr6)
	if err != nil {
		cancel()
		return err
	}
	tcpLn6, err := listenTproxyTCP6(ctx, listenAddr6)
	if err != nil {
		_ = udpConn6.Close()
		cancel()
		return err
	}

	var udpConn4 *net.UDPConn
	var tcpLn4 net.Listener
	if enableIpv4 {
		listenAddr4 := net.JoinHostPort("0.0.0.0", strconv.Itoa(listenPort))
		udpConn4, err = listenTproxyUDP4(ctx, listenAddr4)
		if err != nil {
			_ = udpConn6.Close()
			_ = tcpLn6.Close()
			cancel()
			return err
		}
		tcpLn4, err = listenTproxyTCP4(ctx, listenAddr4)
		if err != nil {
			_ = udpConn4.Close()
			_ = udpConn6.Close()
			_ = tcpLn6.Close()
			cancel()
			return err
		}
	}

	t.mu.Lock()
	t.udpConn6 = udpConn6
	t.tcpLn6 = tcpLn6
	t.udpConn4 = udpConn4
	t.tcpLn4 = tcpLn4
	t.cancel = cancel
	t.running.Store(true)
	t.mu.Unlock()

	t.wg.Add(2)
	go t.serveUDP(ctx, udpConn6, true, forwardAddr, bypassAddr, tagUID)
	go t.serveTCP(ctx, tcpLn6, true, forwardAddr, bypassAddr, tagUID)

	if udpConn4 != nil && tcpLn4 != nil {
		t.wg.Add(2)
		go t.serveUDP(ctx, udpConn4, false, forwardAddr, bypassAddr, tagUID)
		go t.serveTCP(ctx, tcpLn4, false, forwardAddr, bypassAddr, tagUID)
	}

	logf("TproxyDns started on port %d (ipv4=%v, tagUID=%v) -> %s (bypass=%s)", listenPort, enableIpv4, tagUID, forwardAddr, bypassAddr)
	return nil
}

// Stop shuts down all UDP and TCP TPROXY listeners and waits for loops to exit.
func (t *TproxyDns6) Stop() {
	t.mu.Lock()
	cancel := t.cancel
	udpConn6 := t.udpConn6
	tcpLn6 := t.tcpLn6
	udpConn4 := t.udpConn4
	tcpLn4 := t.tcpLn4
	t.cancel = nil
	t.udpConn6 = nil
	t.tcpLn6 = nil
	t.udpConn4 = nil
	t.tcpLn4 = nil
	t.running.Store(false)
	t.mu.Unlock()

	if cancel != nil {
		cancel()
	}
	if udpConn6 != nil {
		_ = udpConn6.Close()
	}
	if tcpLn6 != nil {
		_ = tcpLn6.Close()
	}
	if udpConn4 != nil {
		_ = udpConn4.Close()
	}
	if tcpLn4 != nil {
		_ = tcpLn4.Close()
	}
	t.wg.Wait()
}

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

func (t *TproxyDns6) chooseTarget(isIPv6 bool, proto uint8, srcIP net.IP, srcPort int, dstIP net.IP, dstPort int, forwardAddr, bypassAddr string) string {
	if bypassAddr == "" || !t.hasWhitelistedUIDs() {
		return forwardAddr
	}
	family := uint8(unix.AF_INET)
	if isIPv6 {
		family = unix.AF_INET6
	}
	if uid, ok := lookupSocketUID(family, proto, srcIP, uint16(srcPort), dstIP, uint16(dstPort)); ok {
		if t.isWhitelistedUID(uid) {
			return bypassAddr
		}
	}
	return forwardAddr
}

func (t *TproxyDns6) serveUDP(ctx context.Context, conn *net.UDPConn, isIPv6 bool, forwardAddr, bypassAddr string, tagUID bool) {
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

		var origDst *net.UDPAddr
		if isIPv6 {
			origDst, err = parseOrigDst6(oob[:oobn], srcAddr.Zone)
		} else {
			origDst, err = parseOrigDst4(oob[:oobn])
		}
		if err != nil {
			continue
		}

		srcCopy := &net.UDPAddr{
			IP:   append(net.IP(nil), srcAddr.IP...),
			Port: srcAddr.Port,
			Zone: srcAddr.Zone,
		}

		// Carrier/system DNS queries such as ipv4only.arpa (RFC 7050 NAT64
		// prefix discovery for Android 464XLAT) and *.3gppnetwork.org (IMS/VoLTE)
		// MUST reach the carrier's original DNS64 server directly; forwarding
		// them to a public resolver (e.g. Cloudflare/Quad9) prevents Android
		// from discovering the NAT64 prefix and breaks clatd / IPv4-only apps
		// on IPv6-only mobile networks.
		if isCarrierSystemDNSQuery(buf[:n]) {
			rawCopy := make([]byte, n)
			copy(rawCopy, buf[:n])
			select {
			case sem <- struct{}{}:
				go func() {
					defer func() { <-sem }()
					relayDirectUDPPacket(ctx, isIPv6, rawCopy, srcCopy, origDst)
				}()
			default:
			}
			continue
		}

		var targetAddr string
		var payload []byte
		if tagUID {
			family := uint8(unix.AF_INET)
			if isIPv6 {
				family = unix.AF_INET6
			}
			uid, _ := lookupSocketUID(family, unix.IPPROTO_UDP, srcAddr.IP, uint16(srcAddr.Port), origDst.IP, uint16(origDst.Port))
			targetAddr = forwardAddr
			payload = make([]byte, 8+n)
			copy(payload[0:4], uidFrameMagic[:])
			binary.BigEndian.PutUint32(payload[4:8], uid)
			copy(payload[8:], buf[:n])
		} else {
			// Perform socket UID lookup synchronously while the client's DNS socket
			// is guaranteed to still be open waiting for our response.
			targetAddr = t.chooseTarget(isIPv6, unix.IPPROTO_UDP, srcAddr.IP, srcAddr.Port, origDst.IP, origDst.Port, forwardAddr, bypassAddr)
			payload = make([]byte, n)
			copy(payload, buf[:n])
		}

		select {
		case sem <- struct{}{}:
			go func() {
				defer func() { <-sem }()
				relayUDPPacket(ctx, isIPv6, payload, srcCopy, origDst, targetAddr)
			}()
		default:
		}
	}
}

func relayUDPPacket(ctx context.Context, isIPv6 bool, query []byte, clientAddr, origDst *net.UDPAddr, targetAddr string) {
	upConn, err := net.DialTimeout("udp4", targetAddr, 5*time.Second)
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
	ifaceName := findInterfaceForLocalIP(clientAddr.IP)
	d := net.Dialer{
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

func (t *TproxyDns6) serveTCP(ctx context.Context, ln net.Listener, isIPv6 bool, forwardAddr, bypassAddr string, tagUID bool) {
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

		targetAddr := forwardAddr
		var uid uint32
		if srcTCP, ok1 := clientConn.RemoteAddr().(*net.TCPAddr); ok1 {
			if dstTCP, ok2 := clientConn.LocalAddr().(*net.TCPAddr); ok2 {
				if tagUID {
					family := uint8(unix.AF_INET)
					if isIPv6 {
						family = unix.AF_INET6
					}
					uid, _ = lookupSocketUID(family, unix.IPPROTO_TCP, srcTCP.IP, uint16(srcTCP.Port), dstTCP.IP, uint16(dstTCP.Port))
				} else {
					targetAddr = t.chooseTarget(isIPv6, unix.IPPROTO_TCP, srcTCP.IP, srcTCP.Port, dstTCP.IP, dstTCP.Port, forwardAddr, bypassAddr)
				}
			}
		}

		select {
		case sem <- struct{}{}:
			go func() {
				defer func() { <-sem }()
				relayTCPConn(clientConn, targetAddr, tagUID, uid)
			}()
		default:
			_ = clientConn.Close()
		}
	}
}

func relayTCPConn(clientConn net.Conn, targetAddr string, tagUID bool, uid uint32) {
	defer clientConn.Close()

	upConn, err := net.DialTimeout("tcp4", targetAddr, 5*time.Second)
	if err != nil {
		return
	}
	defer upConn.Close()

	deadline := time.Now().Add(15 * time.Second)
	_ = clientConn.SetDeadline(deadline)
	_ = upConn.SetDeadline(deadline)

	if tagUID {
		var hdr [8]byte
		copy(hdr[0:4], uidFrameMagic[:])
		binary.BigEndian.PutUint32(hdr[4:8], uid)
		if _, err := upConn.Write(hdr[:]); err != nil {
			return
		}
	}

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

// lookupSocketUID queries the Linux kernel via NETLINK_SOCK_DIAG to retrieve
// sk->sk_uid (idiag_uid) for a local socket. On Android 11+, DnsResolver calls
// fchown(sock, appUid, -1), updating sk_uid even though netd (UID 0) created
// the socket and iptables -m owner still sees UID 0.
func lookupSocketUID(family, proto uint8, srcIP net.IP, srcPort uint16, dstIP net.IP, dstPort uint16) (uint32, bool) {
	fd, err := unix.Socket(unix.AF_NETLINK, unix.SOCK_DGRAM|unix.SOCK_CLOEXEC, unix.NETLINK_SOCK_DIAG)
	if err != nil {
		return 0, false
	}
	defer unix.Close(fd)

	tv := unix.Timeval{Usec: 50_000} // 50ms timeout
	_ = unix.SetsockoptTimeval(fd, unix.SOL_SOCKET, unix.SO_RCVTIMEO, &tv)
	_ = unix.SetsockoptTimeval(fd, unix.SOL_SOCKET, unix.SO_SNDTIMEO, &tv)

	// 1. Fast O(1) exact 4-tuple lookup (matches connected UDP/TCP sockets).
	if uid, ok := sockDiagExact(fd, family, proto, srcIP, srcPort, dstIP, dstPort); ok {
		return uid, true
	}
	// 1b. Dual-stack AF_INET6 socket carrying IPv4 traffic (::ffff:a.b.c.d).
	if family == unix.AF_INET {
		if uid, ok := sockDiagExact(fd, unix.AF_INET6, proto, srcIP, srcPort, dstIP, dstPort); ok {
			return uid, true
		}
	}

	// 2. Fallback dump for unconnected UDP sockets (daddr=0, dport=0).
	if proto == unix.IPPROTO_UDP {
		if uid, ok := sockDiagDumpBySport(fd, family, proto, srcPort); ok {
			return uid, true
		}
		if family == unix.AF_INET {
			return sockDiagDumpBySport(fd, unix.AF_INET6, proto, srcPort)
		}
	}
	return 0, false
}

func buildInetDiagReq(flags uint16, family, proto uint8, srcIP net.IP, srcPort uint16, dstIP net.IP, dstPort uint16) []byte {
	req := make([]byte, 16+56)
	// nlmsghdr (16 bytes)
	binary.LittleEndian.PutUint32(req[0:4], uint32(len(req)))
	binary.LittleEndian.PutUint16(req[4:6], sockDiagByFamily)
	binary.LittleEndian.PutUint16(req[6:8], flags)
	binary.LittleEndian.PutUint32(req[8:12], 1)

	// inet_diag_req_v2 (56 bytes at offset 16)
	req[16] = family
	req[17] = proto
	binary.LittleEndian.PutUint32(req[20:24], 0xffffffff) // all states

	// inet_diag_sockid (48 bytes at offset 24)
	binary.BigEndian.PutUint16(req[24:26], srcPort)
	binary.BigEndian.PutUint16(req[26:28], dstPort)
	if family == unix.AF_INET {
		if v4 := srcIP.To4(); v4 != nil {
			copy(req[28:32], v4)
		}
		if v4 := dstIP.To4(); v4 != nil {
			copy(req[44:48], v4)
		}
	} else if family == unix.AF_INET6 {
		if v6 := srcIP.To16(); v6 != nil {
			copy(req[28:44], v6)
		}
		if v6 := dstIP.To16(); v6 != nil {
			copy(req[44:60], v6)
		}
	}
	// idiag_cookie = INET_DIAG_NOCOOKIE (0xffffffff, 0xffffffff) at offset 64..72
	binary.LittleEndian.PutUint32(req[64:68], inetDiagNoCookie)
	binary.LittleEndian.PutUint32(req[68:72], inetDiagNoCookie)
	return req
}

func sockDiagExact(fd int, family, proto uint8, srcIP net.IP, srcPort uint16, dstIP net.IP, dstPort uint16) (uint32, bool) {
	req := buildInetDiagReq(unix.NLM_F_REQUEST, family, proto, srcIP, srcPort, dstIP, dstPort)
	if err := unix.Sendto(fd, req, 0, &unix.SockaddrNetlink{Family: unix.AF_NETLINK}); err != nil {
		return 0, false
	}
	buf := make([]byte, 4096)
	n, _, err := unix.Recvfrom(fd, buf, 0)
	if err != nil || n < 16 {
		return 0, false
	}
	msgs, err := syscall.ParseNetlinkMessage(buf[:n])
	if err != nil {
		return 0, false
	}
	for _, m := range msgs {
		if m.Header.Type == sockDiagByFamily {
			if uid, _, _, ok := parseInetDiagMsg(m.Data); ok {
				return uid, true
			}
		}
	}
	return 0, false
}

func sockDiagDumpBySport(fd int, family, proto uint8, wantSport uint16) (uint32, bool) {
	req := buildInetDiagReq(unix.NLM_F_REQUEST|unix.NLM_F_DUMP, family, proto, nil, 0, nil, 0)
	if err := unix.Sendto(fd, req, 0, &unix.SockaddrNetlink{Family: unix.AF_NETLINK}); err != nil {
		return 0, false
	}
	buf := make([]byte, 16384)
	var fallbackUID uint32
	hasFallback := false

	for {
		n, _, err := unix.Recvfrom(fd, buf, 0)
		if err != nil || n < 16 {
			break
		}
		msgs, err := syscall.ParseNetlinkMessage(buf[:n])
		if err != nil {
			break
		}
		for _, m := range msgs {
			switch m.Header.Type {
			case unix.NLMSG_DONE, unix.NLMSG_ERROR:
				return fallbackUID, hasFallback
			case sockDiagByFamily:
				uid, sport, dport, ok := parseInetDiagMsg(m.Data)
				if !ok || sport != wantSport {
					continue
				}
				if uid > 0 && (dport == 53 || dport == 0) {
					return uid, true
				}
				if !hasFallback {
					fallbackUID = uid
					hasFallback = true
				}
			}
		}
	}
	return fallbackUID, hasFallback
}

// parseInetDiagMsg decodes idiag_uid, idiag_sport, and idiag_dport from a
// Linux struct inet_diag_msg payload.
func parseInetDiagMsg(data []byte) (uid uint32, sport uint16, dport uint16, ok bool) {
	if len(data) < inetDiagMsgMinSize {
		return 0, 0, 0, false
	}
	sport = binary.BigEndian.Uint16(data[4:6])
	dport = binary.BigEndian.Uint16(data[6:8])
	uid = binary.LittleEndian.Uint32(data[64:68])
	return uid, sport, dport, true
}
