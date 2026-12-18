package domain

import (
	"bytes"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"math"
)

// SessionID is the session identifier (8 bytes).
type SessionID [8]byte

// PacketID is a packet identifier.
type PacketID uint32

// PeerID is the P_DATA_V2 peer ID (3 bytes).
type PeerID [3]byte

// Packet is an OpenVPN packet.
type Packet struct {
	// Opcode is the packet message type (high 5-bits of first byte).
	Opcode Opcode

	// KeyID refers to an already negotiated TLS session (low 3-bits of first byte).
	KeyID byte

	// PeerID is the peer ID (P_DATA_V2 only).
	PeerID PeerID

	// LocalSessionID is the local session ID.
	LocalSessionID SessionID

	// ACKs contains the remote packet IDs we're ACKing.
	ACKs []PacketID

	// RemoteSessionID is the remote session ID.
	RemoteSessionID SessionID

	// ID is the packet-id for replay protection.
	ID PacketID

	// Payload is the packet's payload.
	Payload []byte

	// SecurityHMAC is the HMAC signature for tls-auth/tls-crypt.
	SecurityHMAC []byte

	// SecurityID and SecurityTime are for the security header.
	SecurityID   PacketID
	SecurityTime uint32
}

// ErrPacketTooShort indicates that a packet is too short.
var ErrPacketTooShort = errors.New("openvpn: packet too short")

// ErrEmptyPayload indicates the payload of a control packet is empty.
var ErrEmptyPayload = errors.New("openvpn: empty payload")

// ErrParsePacket is a generic packet parse error.
var ErrParsePacket = errors.New("openvpn: packet parse error")

// ErrMarshalPacket is the error returned when we cannot marshal a packet.
var ErrMarshalPacket = errors.New("cannot marshal packet")

// ParsePacket produces a packet after parsing the common header.
func ParsePacket(buf []byte) (*Packet, error) {
	if len(buf) < 2 {
		return nil, ErrPacketTooShort
	}

	opcode := Opcode(buf[0] >> 3)
	keyID := buf[0] & 0x07

	var (
		payload []byte
		peerID  PeerID
	)
	switch opcode {
	case P_DATA_V2:
		if len(buf) < 4 {
			return nil, ErrPacketTooShort
		}
		copy(peerID[:], buf[1:4])
		payload = buf[4:]
	default:
		payload = buf[1:]
	}

	if opcode.IsControl() || opcode == P_ACK_V1 {
		return parseControlOrACKPacket(opcode, keyID, payload)
	}

	p := &Packet{
		Opcode:          opcode,
		KeyID:           keyID,
		PeerID:          peerID,
		LocalSessionID:  [8]byte{},
		ACKs:            []PacketID{},
		RemoteSessionID: [8]byte{},
		ID:              0,
		Payload:         payload,
	}
	return p, nil
}

// NewPacket returns a packet from the passed arguments.
func NewPacket(opcode Opcode, keyID uint8, payload []byte) *Packet {
	return &Packet{
		Opcode:          opcode,
		KeyID:           keyID,
		PeerID:          [3]byte{},
		LocalSessionID:  [8]byte{},
		ACKs:            []PacketID{},
		RemoteSessionID: [8]byte{},
		ID:              0,
		Payload:         payload,
	}
}

func parseControlOrACKPacket(opcode Opcode, keyID byte, payload []byte) (*Packet, error) {
	if len(payload) <= 0 {
		return nil, ErrEmptyPayload
	}
	if !opcode.IsControl() && opcode != P_ACK_V1 {
		return nil, fmt.Errorf("%w: %s", ErrParsePacket, "expected control/ack packet")
	}

	buf := bytes.NewBuffer(payload)
	p := NewPacket(opcode, keyID, payload)

	// local session id
	if _, err := io.ReadFull(buf, p.LocalSessionID[:]); err != nil {
		return p, fmt.Errorf("%w: bad sessionID: %s", ErrParsePacket, err)
	}

	// ack array length
	ackArrayLenByte, err := buf.ReadByte()
	if err != nil {
		return p, fmt.Errorf("%w: bad ack: %s", ErrParsePacket, err)
	}
	ackArrayLen := int(ackArrayLenByte)

	// ack array
	p.ACKs = make([]PacketID, ackArrayLen)
	for i := 0; i < ackArrayLen; i++ {
		val, err := readUint32(buf)
		if err != nil {
			return p, fmt.Errorf("%w: cannot parse ack id: %s", ErrParsePacket, err)
		}
		p.ACKs[i] = PacketID(val)
	}

	// remote session id
	if ackArrayLen > 0 {
		if _, err = io.ReadFull(buf, p.RemoteSessionID[:]); err != nil {
			return p, fmt.Errorf("%w: bad remote sessionID: %s", ErrParsePacket, err)
		}
	}

	// packet id
	if p.Opcode != P_ACK_V1 {
		val, err := readUint32(buf)
		if err != nil {
			return p, fmt.Errorf("%w: bad packetID: %s", ErrParsePacket, err)
		}
		p.ID = PacketID(val)
	}

	// payload
	p.Payload = buf.Bytes()
	return p, nil
}

// Bytes returns a byte array that is ready to be sent on the wire.
func (p *Packet) Bytes() ([]byte, error) {
	buf := &bytes.Buffer{}

	switch p.Opcode {
	case P_DATA_V1:
		// P_DATA_V1: [opcode|keyID(1)] [encrypted_payload]
		buf.WriteByte((byte(p.Opcode) << 3) | (p.KeyID & 0x07))
		buf.Write(p.Payload)

	case P_DATA_V2:
		// P_DATA_V2: [opcode|keyID(1)] [peerID(3)] [encrypted_payload]
		buf.WriteByte((byte(p.Opcode) << 3) | (p.KeyID & 0x07))
		buf.Write(p.PeerID[:])
		buf.Write(p.Payload)

	default:
		buf.WriteByte((byte(p.Opcode) << 3) | (p.KeyID & 0x07))
		buf.Write(p.LocalSessionID[:])

		nAcks := len(p.ACKs)
		if nAcks > math.MaxUint8 {
			return nil, fmt.Errorf("%w: too many ACKs", ErrMarshalPacket)
		}
		buf.WriteByte(byte(nAcks))
		for i := 0; i < nAcks; i++ {
			writeUint32(buf, uint32(p.ACKs[i]))
		}

		if len(p.ACKs) > 0 {
			buf.Write(p.RemoteSessionID[:])
		}
		if p.Opcode != P_ACK_V1 {
			writeUint32(buf, uint32(p.ID))
		}
		buf.Write(p.Payload)
	}

	result := buf.Bytes()

	// Security header wrapping for tls-auth/tls-crypt.
	if p.SecurityID != 0 {
		header := &bytes.Buffer{}
		writeUint32(header, uint32(p.SecurityID))
		writeUint32(header, uint32(p.SecurityTime))

		dataWithHeader := append(header.Bytes(), result...)

		if len(p.SecurityHMAC) > 0 {
			final := make([]byte, 0, len(p.SecurityHMAC)+len(dataWithHeader))
			final = append(final, p.SecurityHMAC...)
			final = append(final, dataWithHeader...)
			return final, nil
		}
		return dataWithHeader, nil
	}

	return result, nil
}

// IsControl returns true if the packet is any of the control types.
func (p *Packet) IsControl() bool { return p.Opcode.IsControl() }

// IsData returns true if the packet is of data type.
func (p *Packet) IsData() bool { return p.Opcode.IsData() }

// pingPayload is the OpenVPN ping signature.
var pingPayload = []byte{0x2A, 0x18, 0x7B, 0xF3, 0x64, 0x1E, 0xB4, 0xCB, 0x07, 0xED, 0x2D, 0x0A, 0x98, 0x1F, 0xC7, 0x48}

// IsPing returns true if this packet matches an openvpn ping packet.
func (p *Packet) IsPing() bool { return bytes.Equal(pingPayload, p.Payload) }

// --- byte helpers (inlined, no external dep) ---

func readUint32(r io.Reader) (uint32, error) {
	var buf [4]byte
	if _, err := io.ReadFull(r, buf[:]); err != nil {
		return 0, err
	}
	return binary.BigEndian.Uint32(buf[:]), nil
}

func writeUint32(w *bytes.Buffer, v uint32) {
	var buf [4]byte
	binary.BigEndian.PutUint32(buf[:], v)
	w.Write(buf[:])
}
