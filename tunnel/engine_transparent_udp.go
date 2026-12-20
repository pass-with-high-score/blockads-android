package tunnel

import (
	"encoding/binary"
	"fmt"
	"net"
	"net/netip"
	"sync"
	"time"
)

const (
	udpProxyHeaderVersion = 1
	udpProxyHeaderSize    = 20
	udpProxyFlagIPv6      = 1
	udpProxyIdleTimeout   = 60 * time.Second
	udpProxyMaxSessions   = 512
)

// encodeUDPProxyHeader encodes a 20-byte framing header:
// [version=1 (1B)][flags (1B: bit0=isIPv6)][origDstIP (16B)][origDstPort (2B BE)].
func encodeUDPProxyHeader(dstIP net.IP, dstPort int) []byte {
	hdr := make([]byte, udpProxyHeaderSize)
	hdr[0] = udpProxyHeaderVersion
	if dstIP != nil && dstIP.To4() == nil {
		hdr[1] = udpProxyFlagIPv6
	}
	if ip16 := dstIP.To16(); ip16 != nil {
		copy(hdr[2:18], ip16)
	}
	binary.BigEndian.PutUint16(hdr[18:20], uint16(dstPort))
	return hdr
}

func decodeUDPProxyHeader(pkt []byte) (net.IP, int, []byte, bool) {
	if len(pkt) < udpProxyHeaderSize || pkt[0] != udpProxyHeaderVersion {
		return nil, 0, nil, false
	}
	isIPv6 := (pkt[1] & udpProxyFlagIPv6) != 0
	var ip net.IP
	if isIPv6 {
		ip = make(net.IP, net.IPv6len)
		copy(ip, pkt[2:18])
	} else {
		raw16 := net.IP(pkt[2:18])
		v4 := raw16.To4()
		if v4 == nil {
			return nil, 0, nil, false
		}
		ip = make(net.IP, net.IPv4len)
		copy(ip, v4)
	}
	port := int(binary.BigEndian.Uint16(pkt[18:20]))
	if port <= 0 {
		return nil, 0, nil, false
	}
	return ip, port, pkt[udpProxyHeaderSize:], true
}

type udpProxySession struct {
	remote     net.Conn
	clientAddr *net.UDPAddr
	lastSeen   time.Time
	mu         sync.Mutex
	closed     bool
}

func (s *udpProxySession) touch() {
	s.mu.Lock()
	s.lastSeen = time.Now()
	s.mu.Unlock()
}

func (s *udpProxySession) isExpired(now time.Time) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.closed || now.Sub(s.lastSeen) > udpProxyIdleTimeout
}

func (s *udpProxySession) close() {
	s.mu.Lock()
	if s.closed {
		s.mu.Unlock()
		return
	}
	s.closed = true
	remote := s.remote
	s.mu.Unlock()
	if remote != nil {
		_ = remote.Close()
	}
}

// StartStandaloneUDPProxy starts a loopback UDP listener that receives framed
// packets from the privileged TproxyUdpRelay and routes them via Tailscale UDP
// (falling back to direct UDP for non-Tailscale destinations).
func (e *Engine) StartStandaloneUDPProxy(port int) error {
	if port <= 0 || port > 65535 {
		return fmt.Errorf("invalid standalone UDP proxy port: %d", port)
	}
	e.mu.Lock()
	if e.standaloneUDPProxyConn != nil {
		e.mu.Unlock()
		return nil
	}
	e.mu.Unlock()

	addr, err := net.ResolveUDPAddr("udp4", fmt.Sprintf("127.0.0.1:%d", port))
	if err != nil {
		return err
	}
	conn, err := net.ListenUDP("udp4", addr)
	if err != nil {
		return fmt.Errorf("failed to listen UDP on %s: %w", addr, err)
	}
	done := make(chan struct{})

	e.mu.Lock()
	e.standaloneUDPProxyConn = conn
	e.standaloneUDPProxyDone = done
	e.mu.Unlock()

	var sessionsMu sync.Mutex
	sessions := make(map[netip.AddrPort]*udpProxySession)

	cleanupAll := func() {
		sessionsMu.Lock()
		all := make([]*udpProxySession, 0, len(sessions))
		for k, s := range sessions {
			all = append(all, s)
			delete(sessions, k)
		}
		sessionsMu.Unlock()
		for _, s := range all {
			s.close()
		}
	}

	go func() {
		ticker := time.NewTicker(15 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-done:
				cleanupAll()
				return
			case now := <-ticker.C:
				var expired []*udpProxySession
				sessionsMu.Lock()
				for k, s := range sessions {
					if s.isExpired(now) {
						expired = append(expired, s)
						delete(sessions, k)
					}
				}
				sessionsMu.Unlock()
				for _, s := range expired {
					s.close()
				}
			}
		}
	}()

	go func() {
		buf := make([]byte, 65535)
		for {
			n, clientAddr, err := conn.ReadFromUDP(buf)
			if err != nil {
				select {
				case <-done:
					return
				default:
					continue
				}
			}
			origIP, origPort, payload, ok := decodeUDPProxyHeader(buf[:n])
			if !ok || len(payload) == 0 {
				continue
			}
			if origPort == 443 && (e.proxyClient.Load() != nil || e.ssClient.Load() != nil || e.matchTailscalePeer(origIP)) {
				continue
			}
			if e.blockWebRTC.Load() && isStunPort(origPort) {
				continue
			}
			if e.isIPBlocked(origIP) {
				continue
			}

			clientV4 := clientAddr.IP.To4()
			if clientV4 == nil {
				continue
			}
			key := netip.AddrPortFrom(netip.AddrFrom4([4]byte(clientV4)), uint16(clientAddr.Port))

			sessionsMu.Lock()
			sess := sessions[key]
			if sess != nil && sess.isExpired(time.Now()) {
				delete(sessions, key)
				sess.close()
				sess = nil
			}
			if sess == nil {
				if len(sessions) >= udpProxyMaxSessions {
					sessionsMu.Unlock()
					continue
				}
				remote, used, derr := e.dialTailscaleUDP(origIP, origPort)
				if used {
					if derr != nil || remote == nil {
						sessionsMu.Unlock()
						continue
					}
				} else {
					dst := &net.UDPAddr{IP: origIP, Port: origPort}
					netName := "udp4"
					if origIP.To4() == nil {
						netName = "udp6"
					}
					remote, derr = net.DialUDP(netName, nil, dst)
					if derr != nil {
						sessionsMu.Unlock()
						continue
					}
				}
				clientCopy := &net.UDPAddr{IP: append(net.IP(nil), clientAddr.IP...), Port: clientAddr.Port}
				sess = &udpProxySession{remote: remote, clientAddr: clientCopy, lastSeen: time.Now()}
				sessions[key] = sess
				go e.pumpUDPProxyReplies(conn, sess, done, func() {
					sessionsMu.Lock()
					if cur, exists := sessions[key]; exists && cur == sess {
						delete(sessions, key)
					}
					sessionsMu.Unlock()
				})
			}
			sessionsMu.Unlock()

			sess.touch()
			_, _ = sess.remote.Write(payload)
		}
	}()

	logf("Standalone UDP proxy listening on %s", addr)
	return nil
}

func (e *Engine) pumpUDPProxyReplies(localConn *net.UDPConn, sess *udpProxySession, done <-chan struct{}, onClose func()) {
	defer func() {
		sess.close()
		onClose()
	}()
	buf := make([]byte, 65535)
	for {
		_ = sess.remote.SetReadDeadline(time.Now().Add(udpProxyIdleTimeout))
		rn, err := sess.remote.Read(buf)
		if err != nil {
			return
		}
		select {
		case <-done:
			return
		default:
		}
		if rn > 0 {
			sess.touch()
			_, _ = localConn.WriteToUDP(buf[:rn], sess.clientAddr)
		}
	}
}

// StopStandaloneUDPProxy stops the loopback UDP proxy listener and active sessions.
func (e *Engine) StopStandaloneUDPProxy() {
	e.mu.Lock()
	conn := e.standaloneUDPProxyConn
	e.standaloneUDPProxyConn = nil
	done := e.standaloneUDPProxyDone
	e.standaloneUDPProxyDone = nil
	e.mu.Unlock()

	if done != nil {
		close(done)
	}
	if conn != nil {
		_ = conn.Close()
	}
}
