// Package tunstack provides a pure-Go TUN device that reads/writes raw IP packets
// through the OpenVPN tunnel. This package does NOT depend on gVisor or any
// external TCP/IP stack — it provides raw IP packet I/O.
//
// For TCP/UDP connections through the VPN, integrate with gVisor or lwIP externally.
package tunstack

import (
	"context"
	"errors"
	"fmt"
	"net"
	"sync"
	"time"

	"github.com/galang-rs/ovpn/internal/domain"
	"github.com/galang-rs/ovpn/internal/session"
	"github.com/galang-rs/ovpn/internal/transport/control"
	"github.com/galang-rs/ovpn/internal/transport/data"
	"github.com/galang-rs/ovpn/internal/transport/muxer"
	"github.com/galang-rs/ovpn/internal/transport/networkio"
	"github.com/galang-rs/ovpn/internal/transport/reliable"
	tlssession "github.com/galang-rs/ovpn/internal/transport/tls"
	"github.com/galang-rs/ovpn/internal/worker"
	"github.com/galang-rs/ovpn/pkg/config"
)

var (
	// default TLS handshake timeout.
	tlsHandshakeTimeout = 120 * time.Second

	// ErrCannotHandshake is the error returned when VPN handshake fails.
	ErrCannotHandshake = errors.New("openvpn: handshake error")
)

// TUN is a virtual network device that reads/writes raw IP packets
// through the OpenVPN tunnel.
type TUN struct {
	closeOnce  sync.Once
	conn       networkio.FramingConn
	Hangup     chan any
	logger     config.Logger
	network    string
	session    *session.Manager
	tunDown    chan []byte // IP packets going to the VPN (outbound)
	tunUp      chan []byte // IP packets from the VPN (inbound)
	whenDoneFn func()
}

// StartTUN initializes and starts the VPN tunnel, returning a TUN device.
func StartTUN(ctx context.Context, conn networkio.FramingConn, cfg *config.Config) (*TUN, error) {
	sessionManager, err := session.NewManager(cfg)
	if err != nil {
		return nil, err
	}

	network := "unknown"
	if conn.LocalAddr() != nil {
		network = conn.LocalAddr().Network()
	}

	tunnel := &TUN{
		conn:       conn,
		Hangup:     make(chan any),
		logger:     cfg.Logger(),
		network:    network,
		session:    sessionManager,
		tunDown:    make(chan []byte),
		tunUp:      make(chan []byte),
		whenDoneFn: func() {},
	}

	// Start all protocol workers
	wm := startWorkers(cfg, conn, sessionManager, tunnel)
	tunnel.whenDone(func() {
		wm.StartShutdown()
		wm.WaitWorkersShutdown()
	})

	// Wait for VPN handshake completion
	tlsTimeout := time.NewTimer(tlsHandshakeTimeout)
	select {
	case <-sessionManager.Ready:
		return tunnel, nil
	case failure := <-sessionManager.Failure:
		err := fmt.Errorf("%w: %s", ErrCannotHandshake, failure)
		tunnel.Close()
		return nil, err
	case <-tlsTimeout.C:
		err := fmt.Errorf("%w: tls timeout", ErrCannotHandshake)
		tunnel.Close()
		return nil, err
	case <-ctx.Done():
		err := fmt.Errorf("%w: %w", ErrCannotHandshake, ctx.Err())
		tunnel.Close()
		return nil, err
	}
}

func (t *TUN) whenDone(fn func()) { t.whenDoneFn = fn }

// Close shuts down the TUN device and all workers.
func (t *TUN) Close() error {
	t.closeOnce.Do(func() {
		close(t.Hangup)
		t.conn.Close()
		t.whenDoneFn()
	})
	return nil
}

// Read reads a decrypted IP packet from the VPN (blocks until available).
func (t *TUN) Read(data []byte) (int, error) {
	select {
	case packet := <-t.tunUp:
		copy(data, packet)
		return len(packet), nil
	case <-t.Hangup:
		return 0, net.ErrClosed
	}
}

// Write sends an IP packet through the VPN.
func (t *TUN) Write(data []byte) (int, error) {
	buf := make([]byte, len(data))
	copy(buf, data)
	select {
	case t.tunDown <- buf:
		return len(data), nil
	case <-t.Hangup:
		return 0, net.ErrClosed
	}
}

// TunnelInfo returns the tunnel configuration (IP, GW, MTU, etc.)
func (t *TUN) TunnelInfo() domain.TunnelInfo {
	return t.session.TunnelInfo()
}

// LocalAddr returns the TUN local address.
func (t *TUN) LocalAddr() net.Addr {
	return &tunAddr{addr: t.session.TunnelInfo().IP, net: "tun"}
}

// RemoteAddr returns the TUN remote (gateway) address.
func (t *TUN) RemoteAddr() net.Addr {
	return &tunAddr{addr: t.session.TunnelInfo().GW, net: "tun"}
}

func (t *TUN) SetDeadline(tm time.Time) error      { return nil }
func (t *TUN) SetReadDeadline(tm time.Time) error   { return nil }
func (t *TUN) SetWriteDeadline(tm time.Time) error  { return nil }

type tunAddr struct {
	addr string
	net  string
}

func (a *tunAddr) Network() string { return a.net }
func (a *tunAddr) String() string  { return a.addr }

// --- channel wiring helper ---

func connectChannel[T any](signal chan T, slot **chan T) {
	if signal == nil {
		panic("connectChannel: signal is nil")
	}
	*slot = &signal
}

// startWorkers wires and starts all 6 transport layer workers.
func startWorkers(cfg *config.Config, conn networkio.FramingConn,
	sm *session.Manager, tun *TUN) *worker.Manager {

	wm := worker.NewManager(cfg.Logger())

	nio := &networkio.Service{MuxerToNetwork: make(chan []byte, 16)}
	mx := &muxer.Service{
		HardReset:            make(chan any, 1),
		DataOrControlToMuxer: make(chan *domain.Packet, 16),
		NetworkToMuxer:       make(chan []byte, 16),
	}

	connectChannel(nio.MuxerToNetwork, &mx.MuxerToNetwork)
	connectChannel(mx.NetworkToMuxer, &nio.NetworkToMuxer)

	dc := &data.Service{
		MuxerToData: make(chan *domain.Packet),
		KeyReady:    make(chan *session.DataChannelKey, 1),
		TUNToData:   tun.tunDown,
		DataToTUN:   tun.tunUp,
	}

	connectChannel(dc.MuxerToData, &mx.MuxerToData)
	connectChannel(mx.DataOrControlToMuxer, &dc.DataOrControlToMuxer)

	rel := &reliable.Service{
		ControlToReliable: make(chan *domain.Packet, 16),
		MuxerToReliable:   make(chan *domain.Packet, 16),
	}

	connectChannel(rel.MuxerToReliable, &mx.MuxerToReliable)
	connectChannel(mx.DataOrControlToMuxer, &rel.DataOrControlToMuxer)

	ctrl := &control.Service{
		ReliableToControl:  make(chan *domain.Packet, 16),
		TLSRecordToControl: make(chan []byte, 16),
	}

	connectChannel(rel.ControlToReliable, &ctrl.ControlToReliable)
	connectChannel(ctrl.ReliableToControl, &rel.ReliableToControl)

	tlsx := &tlssession.Service{
		NotifyTLS:   make(chan *domain.Notification, 1),
		TLSRecordUp: make(chan []byte),
	}

	connectChannel(tlsx.NotifyTLS, &ctrl.NotifyTLS)
	connectChannel(tlsx.TLSRecordUp, &ctrl.TLSRecordFromControl)
	connectChannel(ctrl.TLSRecordToControl, &tlsx.TLSRecordDown)
	connectChannel(dc.KeyReady, &tlsx.KeyUp)
	connectChannel(tlsx.NotifyTLS, &mx.NotifyTLS)

	nio.StartWorkers(cfg, wm, conn)
	mx.StartWorkers(cfg, wm, sm)
	rel.StartWorkers(cfg, wm, sm)
	ctrl.StartWorkers(cfg, wm, sm)
	dc.StartWorkers(cfg, wm, sm)
	tlsx.StartWorkers(cfg, wm, sm)

	// Trigger the hard reset to begin handshake
	mx.HardReset <- true
	return wm
}
