// Package port defines interfaces that serve as contracts between layers.
// All interfaces use only Go stdlib types — no external dependencies.
package port

import (
	"context"
	"net"
)

// Logger is the logging interface used throughout the VPN stack.
type Logger interface {
	Debugf(format string, args ...any)
	Infof(format string, args ...any)
	Warnf(format string, args ...any)
	Errorf(format string, args ...any)
}

// Dialer is a type allowing to dial network connections.
type Dialer interface {
	DialContext(ctx context.Context, network, address string) (net.Conn, error)
}

// FramingConn extends net.Conn with framing-aware I/O.
// TCP connections use length-prefix framing, UDP uses raw datagrams.
type FramingConn interface {
	net.Conn

	// ReadPacket reads one framed OpenVPN packet (handles TCP length prefix).
	ReadPacket() ([]byte, error)

	// WritePacket writes one framed OpenVPN packet.
	WritePacket(data []byte) error
}

// TunDevice is a raw IP packet interface for the VPN tunnel.
type TunDevice interface {
	// Read reads a decrypted IP packet from the VPN.
	Read(data []byte) (int, error)

	// Write sends an IP packet through the VPN.
	Write(data []byte) (int, error)

	// Close shuts down the TUN device.
	Close() error
}
