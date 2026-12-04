package wireguard

import (
	"encoding/binary"
	"errors"
	"fmt"
	"net"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/nqmgaming/blockads-tunnel/internal/packet"
)

const (
	wgDNSEphemeralPortBase = 54000
	wgDNSEphemeralPortSpan = 7000 // 54000..60999
	wgDNSRetransmitAfter   = 700 * time.Millisecond
	wgDNSMinRetransmitBudget = 900 * time.Millisecond
)

type dnsPendingKey struct {
	localPort uint16
	txID      uint16
}

type dnsPendingEntry struct {
	serverIP net.IP
	ch       chan []byte
}

// TunnelDNSClient sends UDP DNS queries directly into a WireGuard ChannelTUN
// and intercepts matching DNS responses returning from WireGuard before they
// reach the real Android TUN device.
type TunnelDNSClient struct {
	injectFn   func([]byte)
	clientIPv4 net.IP
	clientIPv6 net.IP
	ipv4Servers []net.IP
	ipv6Servers []net.IP

	nextPort     atomic.Uint32
	pendingCount atomic.Int32

	mu        sync.Mutex
	pending   map[dnsPendingKey]*dnsPendingEntry
	closeOnce sync.Once
	closed    chan struct{}
}

// NewTunnelDNSClient creates an in-tunnel DNS client from WireGuard interface
// addresses and configured DNS servers. Returns nil if no usable server/address
// family pair is available.
func NewTunnelDNSClient(injectFn func([]byte), interfaceAddrs []string, dnsServers []string) *TunnelDNSClient {
	if injectFn == nil || len(dnsServers) == 0 {
		return nil
	}

	var clientV4, clientV6 net.IP
	for _, rawAddr := range interfaceAddrs {
		ip := parseAddressIP(rawAddr)
		if ip == nil {
			continue
		}
		if v4 := ip.To4(); v4 != nil {
			if clientV4 == nil {
				clientV4 = append(net.IP(nil), v4...)
			}
		} else if v6 := ip.To16(); v6 != nil {
			if clientV6 == nil {
				clientV6 = append(net.IP(nil), v6...)
			}
		}
	}

	var v4Servers, v6Servers []net.IP
	for _, rawDNS := range dnsServers {
		ip := parseDNSServerIP(rawDNS)
		if ip == nil {
			continue
		}
		if v4 := ip.To4(); v4 != nil {
			if clientV4 != nil {
				v4Servers = append(v4Servers, append(net.IP(nil), v4...))
			}
		} else if v6 := ip.To16(); v6 != nil {
			if clientV6 != nil {
				v6Servers = append(v6Servers, append(net.IP(nil), v6...))
			}
		}
	}

	if len(v4Servers) == 0 && len(v6Servers) == 0 {
		return nil
	}

	return &TunnelDNSClient{
		injectFn:    injectFn,
		clientIPv4:  clientV4,
		clientIPv6:  clientV6,
		ipv4Servers: v4Servers,
		ipv6Servers: v6Servers,
		pending:     make(map[dnsPendingKey]*dnsPendingEntry),
		closed:      make(chan struct{}),
	}
}

func parseAddressIP(raw string) net.IP {
	s := strings.TrimSpace(raw)
	if s == "" {
		return nil
	}
	if idx := strings.IndexByte(s, '/'); idx >= 0 {
		s = s[:idx]
	}
	return net.ParseIP(strings.TrimSpace(s))
}

func parseDNSServerIP(raw string) net.IP {
	s := strings.TrimSpace(raw)
	if s == "" {
		return nil
	}
	if host, _, err := net.SplitHostPort(s); err == nil {
		s = host
	}
	s = strings.TrimPrefix(s, "[")
	s = strings.TrimSuffix(s, "]")
	return net.ParseIP(strings.TrimSpace(s))
}

// HasIPv4Server reports whether at least one IPv4 DNS server is usable.
func (c *TunnelDNSClient) HasIPv4Server() bool {
	return c != nil && len(c.ipv4Servers) > 0 && c.clientIPv4 != nil
}

// HasIPv6Server reports whether at least one IPv6 DNS server is usable.
func (c *TunnelDNSClient) HasIPv6Server() bool {
	return c != nil && len(c.ipv6Servers) > 0 && c.clientIPv6 != nil
}

// Close shuts down the client and unblocks any in-flight DNS exchanges.
func (c *TunnelDNSClient) Close() {
	if c == nil {
		return
	}
	c.closeOnce.Do(func() {
		close(c.closed)
		c.mu.Lock()
		for k := range c.pending {
			delete(c.pending, k)
		}
		c.pendingCount.Store(0)
		c.mu.Unlock()
	})
}

// Exchange sends rawQuery via IPv4 servers first, falling back to IPv6 servers
// only if IPv4 servers are unavailable or all fail.
func (c *TunnelDNSClient) Exchange(rawQuery []byte, timeout time.Duration) ([]byte, error) {
	if c == nil {
		return nil, errors.New("tunnel DNS client is nil")
	}
	var lastErr error
	if len(c.ipv4Servers) > 0 {
		resp, err := c.exchangeServers(rawQuery, c.ipv4Servers, timeout)
		if err == nil {
			return resp, nil
		}
		lastErr = err
	}
	if len(c.ipv6Servers) > 0 {
		resp, err := c.exchangeServers(rawQuery, c.ipv6Servers, timeout)
		if err == nil {
			return resp, nil
		}
		lastErr = err
	}
	if lastErr == nil {
		return nil, errors.New("no WireGuard DNS servers configured")
	}
	return nil, lastErr
}

// ExchangeIPv4 sends rawQuery only to configured IPv4 DNS servers.
func (c *TunnelDNSClient) ExchangeIPv4(rawQuery []byte, timeout time.Duration) ([]byte, error) {
	if c == nil || len(c.ipv4Servers) == 0 {
		return nil, errors.New("no IPv4 WireGuard DNS server available")
	}
	return c.exchangeServers(rawQuery, c.ipv4Servers, timeout)
}

// ExchangeIPv6 sends rawQuery only to configured IPv6 DNS servers.
func (c *TunnelDNSClient) ExchangeIPv6(rawQuery []byte, timeout time.Duration) ([]byte, error) {
	if c == nil || len(c.ipv6Servers) == 0 {
		return nil, errors.New("no IPv6 WireGuard DNS server available")
	}
	return c.exchangeServers(rawQuery, c.ipv6Servers, timeout)
}

// ExchangeServer sends rawQuery to a specific DNS server IP inside the tunnel.
func (c *TunnelDNSClient) ExchangeServer(rawQuery []byte, serverIP net.IP, timeout time.Duration) ([]byte, error) {
	if c == nil {
		return nil, errors.New("tunnel DNS client is nil")
	}
	if serverIP == nil {
		return nil, errors.New("server IP is nil")
	}
	return c.exchangeOne(rawQuery, serverIP, timeout)
}

func (c *TunnelDNSClient) exchangeServers(rawQuery []byte, servers []net.IP, timeout time.Duration) ([]byte, error) {
	if timeout <= 0 {
		timeout = 2 * time.Second
	}
	perServer := timeout
	if len(servers) > 1 {
		perServer = timeout / time.Duration(len(servers))
		if perServer < 500*time.Millisecond {
			perServer = 500 * time.Millisecond
		}
	}
	var lastErr error
	for _, srv := range servers {
		select {
		case <-c.closed:
			return nil, errors.New("tunnel DNS client closed")
		default:
		}
		resp, err := c.exchangeOne(rawQuery, srv, perServer)
		if err == nil {
			return resp, nil
		}
		lastErr = err
	}
	return nil, lastErr
}

func (c *TunnelDNSClient) exchangeOne(rawQuery []byte, serverIP net.IP, timeout time.Duration) ([]byte, error) {
	if len(rawQuery) < 2 {
		return nil, errors.New("DNS query too short")
	}
	if timeout <= 0 {
		timeout = 2 * time.Second
	}

	txID := binary.BigEndian.Uint16(rawQuery[:2])

	var normalizedServer net.IP
	isIPv6 := false
	if v4 := serverIP.To4(); v4 != nil {
		if c.clientIPv4 == nil {
			return nil, fmt.Errorf("no WireGuard IPv4 interface address for server %s", serverIP)
		}
		normalizedServer = append(net.IP(nil), v4...)
	} else if v6 := serverIP.To16(); v6 != nil {
		if c.clientIPv6 == nil {
			return nil, fmt.Errorf("no WireGuard IPv6 interface address for server %s", serverIP)
		}
		normalizedServer = append(net.IP(nil), v6...)
		isIPv6 = true
	} else {
		return nil, fmt.Errorf("invalid DNS server IP: %v", serverIP)
	}

	entry := &dnsPendingEntry{
		serverIP: normalizedServer,
		ch:       make(chan []byte, 1),
	}

	key, err := c.registerPending(txID, entry)
	if err != nil {
		return nil, err
	}
	defer c.unregisterPending(key, entry)

	var pkt []byte
	if isIPv6 {
		pkt = packet.BuildIPv6UDPPacket(c.clientIPv6, normalizedServer, key.localPort, 53, rawQuery)
	} else {
		pkt = buildIPv4UDPPacketWithChecksum(c.clientIPv4, normalizedServer, key.localPort, 53, rawQuery)
	}

	c.injectPacket(pkt)

	deadlineTimer := time.NewTimer(timeout)
	defer deadlineTimer.Stop()

	var retransmitCh <-chan time.Time
	var retransmitTimer *time.Timer
	if timeout > wgDNSMinRetransmitBudget {
		retransmitTimer = time.NewTimer(wgDNSRetransmitAfter)
		defer retransmitTimer.Stop()
		retransmitCh = retransmitTimer.C
	}

	for {
		select {
		case resp := <-entry.ch:
			return resp, nil
		case <-retransmitCh:
			retransmitCh = nil
			c.injectPacket(pkt)
		case <-deadlineTimer.C:
			return nil, fmt.Errorf("WireGuard DNS timeout querying %s", normalizedServer)
		case <-c.closed:
			return nil, errors.New("tunnel DNS client closed")
		}
	}
}

func (c *TunnelDNSClient) injectPacket(pkt []byte) {
	cp := make([]byte, len(pkt))
	copy(cp, pkt)
	c.injectFn(cp)
}

func (c *TunnelDNSClient) registerPending(txID uint16, entry *dnsPendingEntry) (dnsPendingKey, error) {
	c.mu.Lock()
	defer c.mu.Unlock()

	select {
	case <-c.closed:
		return dnsPendingKey{}, errors.New("tunnel DNS client closed")
	default:
	}

	for attempt := 0; attempt < wgDNSEphemeralPortSpan; attempt++ {
		n := c.nextPort.Add(1)
		port := uint16(wgDNSEphemeralPortBase + (n % wgDNSEphemeralPortSpan))
		key := dnsPendingKey{localPort: port, txID: txID}
		if _, exists := c.pending[key]; !exists {
			c.pending[key] = entry
			c.pendingCount.Add(1)
			return key, nil
		}
	}
	return dnsPendingKey{}, errors.New("exhausted WireGuard DNS ephemeral ports")
}

func (c *TunnelDNSClient) unregisterPending(key dnsPendingKey, entry *dnsPendingEntry) {
	c.mu.Lock()
	if cur, ok := c.pending[key]; ok && cur == entry {
		delete(c.pending, key)
		c.pendingCount.Add(-1)
	}
	c.mu.Unlock()
}

// HandleInbound inspects a decrypted packet from WireGuard. If it is a UDP
// response from port 53 matching an in-flight DNS query, HandleInbound delivers
// the DNS payload to the caller and returns true (packet consumed).
func (c *TunnelDNSClient) HandleInbound(pkt []byte) bool {
	if c == nil || c.pendingCount.Load() == 0 || len(pkt) < packet.IPv4HeaderSize+packet.UDPHeaderSize {
		return false
	}

	var srcIP net.IP
	var udpOffset int

	switch pkt[0] >> 4 {
	case 4:
		if pkt[9] != 17 {
			return false
		}
		ihl := int(pkt[0]&0x0F) * 4
		if ihl < packet.IPv4HeaderSize || len(pkt) < ihl+packet.UDPHeaderSize {
			return false
		}
		srcIP = net.IP(pkt[12:16])
		udpOffset = ihl
	case 6:
		if len(pkt) < packet.IPv6HeaderSize+packet.UDPHeaderSize || pkt[6] != 17 {
			return false
		}
		srcIP = net.IP(pkt[8:24])
		udpOffset = packet.IPv6HeaderSize
	default:
		return false
	}

	srcPort := binary.BigEndian.Uint16(pkt[udpOffset : udpOffset+2])
	if srcPort != 53 {
		return false
	}
	dstPort := binary.BigEndian.Uint16(pkt[udpOffset+2 : udpOffset+4])
	udpLen := int(binary.BigEndian.Uint16(pkt[udpOffset+4 : udpOffset+6]))
	if udpLen < packet.UDPHeaderSize {
		return false
	}
	payloadStart := udpOffset + packet.UDPHeaderSize
	payloadEnd := udpOffset + udpLen
	if payloadEnd > len(pkt) {
		payloadEnd = len(pkt)
	}
	if payloadEnd-payloadStart < 2 {
		return false
	}

	payload := pkt[payloadStart:payloadEnd]
	txID := binary.BigEndian.Uint16(payload[:2])
	key := dnsPendingKey{localPort: dstPort, txID: txID}

	c.mu.Lock()
	entry, ok := c.pending[key]
	if ok && entry.serverIP.Equal(srcIP) {
		delete(c.pending, key)
		c.pendingCount.Add(-1)
	} else {
		ok = false
	}
	c.mu.Unlock()

	if !ok {
		return false
	}

	resp := make([]byte, len(payload))
	copy(resp, payload)
	select {
	case entry.ch <- resp:
	default:
	}
	return true
}

func buildIPv4UDPPacketWithChecksum(srcIP, dstIP net.IP, srcPort, dstPort uint16, payload []byte) []byte {
	pkt := packet.BuildIPv4UDPPacket(srcIP, dstIP, srcPort, dstPort, payload)
	udpLen := packet.UDPHeaderSize + len(payload)
	csum := ipv4UDPChecksum(srcIP.To4(), dstIP.To4(), pkt[packet.IPv4HeaderSize:], udpLen)
	binary.BigEndian.PutUint16(pkt[packet.IPv4HeaderSize+6:packet.IPv4HeaderSize+8], csum)
	return pkt
}

func ipv4UDPChecksum(srcIP, dstIP, udpSegment []byte, udpLen int) uint16 {
	var sum uint32
	sum += uint32(srcIP[0])<<8 | uint32(srcIP[1])
	sum += uint32(srcIP[2])<<8 | uint32(srcIP[3])
	sum += uint32(dstIP[0])<<8 | uint32(dstIP[1])
	sum += uint32(dstIP[2])<<8 | uint32(dstIP[3])
	sum += uint32(17)
	sum += uint32(udpLen)

	for i := 0; i+1 < udpLen; i += 2 {
		if i == 6 {
			continue // checksum field is zero during computation
		}
		sum += uint32(binary.BigEndian.Uint16(udpSegment[i : i+2]))
	}
	if udpLen%2 != 0 {
		sum += uint32(udpSegment[udpLen-1]) << 8
	}

	for sum > 0xFFFF {
		sum = (sum >> 16) + (sum & 0xFFFF)
	}
	csum := ^uint16(sum)
	if csum == 0 {
		csum = 0xFFFF
	}
	return csum
}
