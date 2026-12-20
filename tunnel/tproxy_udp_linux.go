//go:build linux

package tunnel

import (
	"context"
	"errors"
	"fmt"
	"net"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"golang.org/x/sys/unix"
)

// TproxyUdpRelay is a privileged root-process UDP TPROXY relay that forwards
// intercepted UDP packets (Tailnet peers, subnet routers, Exit Node) with a
// 20-byte original-destination header to Engine.StartStandaloneUDPProxy.
type TproxyUdpRelay struct {
	mu       sync.Mutex
	running  atomic.Bool
	udpConn4 *net.UDPConn
	udpConn6 *net.UDPConn
	cancel   context.CancelFunc
	wg       sync.WaitGroup

	wlMu          sync.RWMutex
	whitelistUIDs map[uint32]struct{}

	sessionsMu sync.Mutex
	sessions   map[string]*tproxyUdpSession
}

type tproxyUdpSession struct {
	upConn   *net.UDPConn
	lastSeen time.Time
	mu       sync.Mutex
	closed   bool
}

func (s *tproxyUdpSession) touch() {
	s.mu.Lock()
	s.lastSeen = time.Now()
	s.mu.Unlock()
}

func (s *tproxyUdpSession) isExpired(now time.Time) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.closed || now.Sub(s.lastSeen) > udpProxyIdleTimeout
}

func (s *tproxyUdpSession) close() {
	s.mu.Lock()
	if s.closed {
		s.mu.Unlock()
		return
	}
	s.closed = true
	c := s.upConn
	s.mu.Unlock()
	if c != nil {
		_ = c.Close()
	}
}

// NewTproxyUdpRelay constructs a new TproxyUdpRelay instance.
func NewTproxyUdpRelay() *TproxyUdpRelay {
	return &TproxyUdpRelay{}
}

// IsRunning reports whether the relay is currently active.
func (r *TproxyUdpRelay) IsRunning() bool {
	return r.running.Load()
}

// SetWhitelistUIDs updates the comma-separated list of app UIDs whose UDP
// traffic bypasses the relay and goes directly to the original destination.
func (r *TproxyUdpRelay) SetWhitelistUIDs(uidsCsv string) {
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
	r.wlMu.Lock()
	r.whitelistUIDs = parsed
	r.wlMu.Unlock()
}

func (r *TproxyUdpRelay) isWhitelisted(isIPv6 bool, srcAddr, origDst *net.UDPAddr) bool {
	r.wlMu.RLock()
	hasWl := len(r.whitelistUIDs) > 0
	r.wlMu.RUnlock()
	if !hasWl {
		return false
	}
	family := uint8(unix.AF_INET)
	if isIPv6 {
		family = unix.AF_INET6
	}
	uid, ok := lookupSocketUID(family, unix.IPPROTO_UDP, srcAddr.IP, uint16(srcAddr.Port), origDst.IP, uint16(origDst.Port))
	if !ok || uid == 0 {
		return false
	}
	r.wlMu.RLock()
	_, wl := r.whitelistUIDs[uid]
	r.wlMu.RUnlock()
	return wl
}

// StartDual starts transparent UDP listeners (IPv4 when enableIpv4 is true, and IPv6
// best-effort when supported by the kernel).
func (r *TproxyUdpRelay) StartDual(listenPort int, forwardAddr string, enableIpv4 bool) error {
	if listenPort <= 0 || listenPort > 65535 {
		return fmt.Errorf("invalid UDP TPROXY listen port: %d", listenPort)
	}
	if forwardAddr == "" {
		return errors.New("forwardAddr must not be empty")
	}
	r.Stop()

	ctx, cancel := context.WithCancel(context.Background())

	var udpConn4 *net.UDPConn
	var udpConn6 *net.UDPConn
	var err error

	if enableIpv4 {
		addr4 := net.JoinHostPort("0.0.0.0", strconv.Itoa(listenPort))
		udpConn4, err = listenTproxyUDP4(ctx, addr4)
		if err != nil {
			cancel()
			return err
		}
	}

	addr6 := net.JoinHostPort("::", strconv.Itoa(listenPort))
	udpConn6, err6 := listenTproxyUDP6(ctx, addr6)
	if err6 != nil && udpConn4 == nil {
		cancel()
		return err6
	}

	r.mu.Lock()
	r.udpConn4 = udpConn4
	r.udpConn6 = udpConn6
	r.cancel = cancel
	r.sessions = make(map[string]*tproxyUdpSession)
	r.running.Store(true)
	r.mu.Unlock()

	r.wg.Add(1)
	go r.reapExpiredSessions(ctx)

	if udpConn4 != nil {
		r.wg.Add(1)
		go r.serve(ctx, udpConn4, false, forwardAddr)
	}
	if udpConn6 != nil {
		r.wg.Add(1)
		go r.serve(ctx, udpConn6, true, forwardAddr)
	}
	return nil
}

// Stop stops all listeners and active UDP relay sessions.
func (r *TproxyUdpRelay) Stop() {
	r.mu.Lock()
	if !r.running.Load() && r.cancel == nil {
		r.mu.Unlock()
		return
	}
	cancel := r.cancel
	r.cancel = nil
	c4 := r.udpConn4
	r.udpConn4 = nil
	c6 := r.udpConn6
	r.udpConn6 = nil
	r.running.Store(false)
	r.mu.Unlock()

	if cancel != nil {
		cancel()
	}
	if c4 != nil {
		_ = c4.Close()
	}
	if c6 != nil {
		_ = c6.Close()
	}

	r.sessionsMu.Lock()
	all := make([]*tproxyUdpSession, 0, len(r.sessions))
	for k, s := range r.sessions {
		all = append(all, s)
		delete(r.sessions, k)
	}
	r.sessionsMu.Unlock()
	for _, s := range all {
		s.close()
	}
	r.wg.Wait()
}

func (r *TproxyUdpRelay) reapExpiredSessions(ctx context.Context) {
	defer r.wg.Done()
	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case now := <-ticker.C:
			var expired []*tproxyUdpSession
			r.sessionsMu.Lock()
			for k, s := range r.sessions {
				if s.isExpired(now) {
					expired = append(expired, s)
					delete(r.sessions, k)
				}
			}
			r.sessionsMu.Unlock()
			for _, s := range expired {
				s.close()
			}
		}
	}
}

func (r *TproxyUdpRelay) serve(ctx context.Context, conn *net.UDPConn, isIPv6 bool, forwardAddr string) {
	defer r.wg.Done()
	buf := make([]byte, 65535)
	oob := make([]byte, 1024)
	fwdAddr, err := net.ResolveUDPAddr("udp4", forwardAddr)
	if err != nil {
		return
	}

	for {
		n, oobn, _, srcAddr, err := conn.ReadMsgUDP(buf, oob)
		if err != nil {
			if ctx.Err() != nil || !r.running.Load() {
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
		if err != nil || origDst == nil {
			continue
		}

		srcCopy := &net.UDPAddr{
			IP:   append(net.IP(nil), srcAddr.IP...),
			Port: srcAddr.Port,
			Zone: srcAddr.Zone,
		}

		if r.isWhitelisted(isIPv6, srcCopy, origDst) {
			rawCopy := make([]byte, n)
			copy(rawCopy, buf[:n])
			go relayDirectUDPPacket(ctx, isIPv6, rawCopy, srcCopy, origDst)
			continue
		}

		key := srcCopy.String() + "->" + origDst.String()
		r.sessionsMu.Lock()
		sess := r.sessions[key]
		if sess != nil && sess.isExpired(time.Now()) {
			delete(r.sessions, key)
			sess.close()
			sess = nil
		}
		if sess == nil {
			if len(r.sessions) >= udpProxyMaxSessions {
				r.sessionsMu.Unlock()
				continue
			}
			upConn, derr := net.DialUDP("udp4", nil, fwdAddr)
			if derr != nil {
				r.sessionsMu.Unlock()
				continue
			}
			sess = &tproxyUdpSession{upConn: upConn, lastSeen: time.Now()}
			r.sessions[key] = sess
			r.wg.Add(1)
			go r.pumpReplies(ctx, isIPv6, sess, srcCopy, origDst, key)
		}
		r.sessionsMu.Unlock()

		hdr := encodeUDPProxyHeader(origDst.IP, origDst.Port)
		framed := make([]byte, len(hdr)+n)
		copy(framed, hdr)
		copy(framed[len(hdr):], buf[:n])
		sess.touch()
		_, _ = sess.upConn.Write(framed)
	}
}

func (r *TproxyUdpRelay) pumpReplies(ctx context.Context, isIPv6 bool, sess *tproxyUdpSession, clientAddr, origDst *net.UDPAddr, key string) {
	defer func() {
		sess.close()
		r.sessionsMu.Lock()
		if cur, ok := r.sessions[key]; ok && cur == sess {
			delete(r.sessions, key)
		}
		r.sessionsMu.Unlock()
		r.wg.Done()
	}()
	buf := make([]byte, 65535)
	for {
		_ = sess.upConn.SetReadDeadline(time.Now().Add(udpProxyIdleTimeout))
		rn, err := sess.upConn.Read(buf)
		if err != nil {
			return
		}
		if ctx.Err() != nil {
			return
		}
		if rn > 0 {
			sess.touch()
			sendTransparentUDPReply(ctx, isIPv6, buf[:rn], clientAddr, origDst)
		}
	}
}
