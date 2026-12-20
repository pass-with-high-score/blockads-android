package tunnel

import (
	"fmt"
	"io"
	"net"
	"strconv"
	"sync"
	"time"
)

// StartTransparentProxy starts a loopback TCP listener that extracts SO_ORIGINAL_DST
// and forwards flows through Tailscale / active outbound proxy (falling back to direct TCP).
func (e *Engine) StartTransparentProxy(port int) error {
	if port <= 0 || port > 65535 {
		return fmt.Errorf("invalid transparent proxy port: %d", port)
	}
	e.mu.Lock()
	if e.standaloneProxyListener != nil {
		e.mu.Unlock()
		return nil
	}
	e.mu.Unlock()

	addr4 := fmt.Sprintf("127.0.0.1:%d", port)
	l4, err := net.Listen("tcp4", addr4)
	if err != nil {
		return fmt.Errorf("failed to listen on %s: %w", addr4, err)
	}

	addr6 := fmt.Sprintf("[::1]:%d", port)
	l6, err6 := net.Listen("tcp6", addr6)
	if err6 != nil {
		logf("Transparent proxy IPv6 listen skipped: %v", err6)
	}

	done := make(chan struct{})

	e.mu.Lock()
	e.standaloneProxyListener = l4
	e.standaloneProxyListener6 = l6
	e.standaloneProxyDone = done
	e.mu.Unlock()

	serve := func(l net.Listener) {
		for {
			conn, err := l.Accept()
			if err != nil {
				select {
				case <-done:
					return
				default:
					time.Sleep(50 * time.Millisecond)
					continue
				}
			}

			tcpConn, ok := conn.(*net.TCPConn)
			if !ok {
				_ = conn.Close()
				continue
			}

			go e.handleTransparentProxyConn(tcpConn, port)
		}
	}

	go serve(l4)
	if l6 != nil {
		go serve(l6)
		logf("Transparent proxy listening on %s and %s", addr4, addr6)
	} else {
		logf("Transparent proxy listening on %s", addr4)
	}
	return nil
}

func (e *Engine) handleTransparentProxyConn(clientConn *net.TCPConn, listenPort int) {
	defer clientConn.Close()

	origIP, origPort, err := getOriginalDst(clientConn)
	if err != nil || origPort <= 0 || origIP == nil {
		return
	}
	if origIP.IsLoopback() && origPort == listenPort {
		return
	}
	if e.isIPBlocked(origIP) {
		return
	}

	upConn, used, err := e.DialProxy(origIP, origPort)
	if used {
		if err != nil {
			logf("[TransparentProxy] proxy dial %s:%d failed: %v", origIP, origPort, err)
			return
		}
	} else {
		dst := net.JoinHostPort(origIP.String(), strconv.Itoa(origPort))
		upConn, err = net.DialTimeout("tcp", dst, 10*time.Second)
		if err != nil {
			return
		}
	}
	defer upConn.Close()

	idleTimeout := 5 * time.Minute
	_ = clientConn.SetDeadline(time.Now().Add(idleTimeout))
	_ = upConn.SetDeadline(time.Now().Add(idleTimeout))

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
		_ = clientConn.CloseWrite()
	}()
	wg.Wait()
}

// StopTransparentProxy stops the transparent TCP proxy listener.
func (e *Engine) StopTransparentProxy() {
	e.mu.Lock()
	l4 := e.standaloneProxyListener
	e.standaloneProxyListener = nil
	l6 := e.standaloneProxyListener6
	e.standaloneProxyListener6 = nil
	done := e.standaloneProxyDone
	e.standaloneProxyDone = nil
	e.mu.Unlock()

	if l4 != nil {
		_ = l4.Close()
	}
	if l6 != nil {
		_ = l6.Close()
	}
	if done != nil {
		close(done)
	}
}
