// Package networkio handles low-level network I/O with framing support.
// TCP uses 2-byte length prefix framing, UDP uses raw datagrams.
package networkio

import (
	"context"
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"sync"

	"github.com/galang-rs/ovpn/internal/domain"
	"github.com/galang-rs/ovpn/internal/worker"
	"github.com/galang-rs/ovpn/pkg/config"
)

// FramingConn extends net.Conn with framing-aware I/O.
type FramingConn interface {
	net.Conn
	ReadPacket() ([]byte, error)
	WritePacket(data []byte) error
}

// StreamConn implements FramingConn for TCP with length-prefix framing.
type StreamConn struct {
	net.Conn
	mu sync.Mutex
}

func (c *StreamConn) ReadPacket() ([]byte, error) {
	var lenBuf [2]byte
	if _, err := io.ReadFull(c.Conn, lenBuf[:]); err != nil {
		return nil, err
	}
	length := binary.BigEndian.Uint16(lenBuf[:])
	buf := make([]byte, length)
	if _, err := io.ReadFull(c.Conn, buf); err != nil {
		return nil, err
	}
	return buf, nil
}

func (c *StreamConn) WritePacket(data []byte) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	var lenBuf [2]byte
	binary.BigEndian.PutUint16(lenBuf[:], uint16(len(data)))
	if _, err := c.Conn.Write(lenBuf[:]); err != nil {
		return err
	}
	_, err := c.Conn.Write(data)
	return err
}

// DatagramConn implements FramingConn for UDP (no framing needed).
type DatagramConn struct {
	net.Conn
	mu sync.Mutex
}

func (c *DatagramConn) ReadPacket() ([]byte, error) {
	buf := make([]byte, 65536)
	n, err := c.Conn.Read(buf)
	if err != nil {
		return nil, err
	}
	return buf[:n], nil
}

func (c *DatagramConn) WritePacket(data []byte) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	_, err := c.Conn.Write(data)
	return err
}

// NewFramingConn wraps a net.Conn with the appropriate framing for the protocol.
func NewFramingConn(conn net.Conn, proto string) FramingConn {
	switch proto {
	case "tcp":
		return &StreamConn{Conn: conn}
	default:
		return &DatagramConn{Conn: conn}
	}
}

// Dial dials a connection using the provided dialer and wraps it with framing.
func Dial(ctx context.Context, dialer interface {
	DialContext(ctx context.Context, network, address string) (net.Conn, error)
}, proto, endpoint string) (FramingConn, error) {
	conn, err := dialer.DialContext(ctx, proto, endpoint)
	if err != nil {
		return nil, fmt.Errorf("networkio: dial %s %s: %w", proto, endpoint, err)
	}
	return NewFramingConn(conn, proto), nil
}

// Service is the NetworkIO service handling raw network I/O.
type Service struct {
	// MuxerToNetwork moves bytes from the muxer to the network.
	MuxerToNetwork chan []byte

	// NetworkToMuxer is a pointer set during wiring.
	NetworkToMuxer *chan []byte
}

// StartWorkers starts the network I/O workers.
func (svc *Service) StartWorkers(cfg *config.Config, wm *worker.Manager, conn FramingConn) {
	ws := &nioWorkerState{
		logger:         cfg.Logger(),
		conn:           conn,
		muxerToNetwork: svc.MuxerToNetwork,
		networkToMuxer: *svc.NetworkToMuxer,
		workersManager: wm,
	}
	wm.StartWorker(ws.readWorker)
	wm.StartWorker(ws.writeWorker)
}

type nioWorkerState struct {
	logger         config.Logger
	conn           FramingConn
	muxerToNetwork <-chan []byte
	networkToMuxer chan<- []byte
	workersManager *worker.Manager
}

func (ws *nioWorkerState) readWorker() {
	defer func() {
		ws.workersManager.OnWorkerDone("networkio: readWorker")
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("networkio: readWorker: started")

	for {
		data, err := ws.conn.ReadPacket()
		if err != nil {
			ws.logger.Warnf("networkio: readWorker: %s", err)
			return
		}
		select {
		case ws.networkToMuxer <- data:
		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

func (ws *nioWorkerState) writeWorker() {
	defer func() {
		ws.workersManager.OnWorkerDone("networkio: writeWorker")
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("networkio: writeWorker: started")

	for {
		select {
		case data := <-ws.muxerToNetwork:
			if err := ws.conn.WritePacket(data); err != nil {
				ws.logger.Warnf("networkio: writeWorker: %s", err)
				return
			}
		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

// closeOnce wraps a conn and ensures it's only closed once.
type closeOnce struct {
	net.Conn
	once sync.Once
}

func (c *closeOnce) Close() error {
	var err error
	c.once.Do(func() {
		err = c.Conn.Close()
	})
	return err
}

// _ ensures domain is imported (used by packet parsing elsewhere in the pipeline).
var _ = domain.P_DATA_V1
