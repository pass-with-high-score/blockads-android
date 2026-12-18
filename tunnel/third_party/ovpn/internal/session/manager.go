// Package session manages the OpenVPN session state, packet IDs, and keys.
package session

import (
	"crypto/rand"
	"errors"
	"fmt"
	"math"
	"strconv"
	"strings"
	"sync"

	"github.com/galang-rs/ovpn/internal/domain"
	"github.com/galang-rs/ovpn/internal/optional"
	"github.com/galang-rs/ovpn/pkg/config"
)

var (
	// ErrExpiredKey is returned when the key has expired (packet ID overflow).
	ErrExpiredKey = errors.New("expired key")

	// ErrNoRemoteSessionID indicates the remote session ID is missing.
	ErrNoRemoteSessionID = errors.New("missing remote session ID")
)

// Manager manages the OpenVPN session. Concurrency-safe.
type Manager struct {
	keyID                uint8
	keys                 []*DataChannelKey
	localControlPacketID domain.PacketID
	localDataPacketID    domain.PacketID
	localSessionID       domain.SessionID
	logger               config.Logger
	mu                   sync.Mutex
	negState             domain.NegotiationState
	remoteSessionID      optional.Value[domain.SessionID]
	tunnelInfo           domain.TunnelInfo

	// Ready signals that data channel keys are generated.
	Ready chan any

	// Failure receives unrecoverable errors.
	Failure chan error

	securityControlPID domain.PacketID
	securityDataPID    domain.PacketID
}

// NewManager creates a new session Manager.
func NewManager(cfg *config.Config) (*Manager, error) {
	key0 := &DataChannelKey{}
	sm := &Manager{
		keyID:                0,
		keys:                 []*DataChannelKey{key0},
		localControlPacketID: 1,
		localDataPacketID:    1,
		localSessionID:       [8]byte{},
		logger:               cfg.Logger(),
		negState:             0,
		remoteSessionID:      optional.None[domain.SessionID](),
		tunnelInfo:           domain.TunnelInfo{},
		Ready:                make(chan any),
		Failure:              make(chan error),
		securityControlPID:   1,
		securityDataPID:      1,
	}

	randomBytes := make([]byte, 8)
	if _, err := rand.Read(randomBytes); err != nil {
		return sm, err
	}
	copy(sm.localSessionID[:], randomBytes)

	localKey, err := NewKeySource()
	if err != nil {
		return sm, err
	}

	k, err := sm.ActiveKey()
	if err != nil {
		return sm, err
	}
	k.AddLocalKey(localKey)

	return sm, nil
}

// LocalSessionID gets the local session ID.
func (m *Manager) LocalSessionID() []byte {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.localSessionID[:]
}

// RemoteSessionID gets the remote session ID.
func (m *Manager) RemoteSessionID() []byte {
	m.mu.Lock()
	defer m.mu.Unlock()
	if !m.remoteSessionID.IsNone() {
		val := m.remoteSessionID.Unwrap()
		return val[:]
	}
	return nil
}

// IsRemoteSessionIDSet returns true if the remote session ID is set.
func (m *Manager) IsRemoteSessionIDSet() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return !m.remoteSessionID.IsNone()
}

// SetRemoteSessionID sets the remote session ID (called once).
func (m *Manager) SetRemoteSessionID(id domain.SessionID) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.remoteSessionID = optional.Some(id)
}

// NewACKForPacketIDs creates an ACK packet for the given packet IDs.
func (m *Manager) NewACKForPacketIDs(ids []domain.PacketID) (*domain.Packet, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.remoteSessionID.IsNone() {
		return nil, ErrNoRemoteSessionID
	}
	return &domain.Packet{
		Opcode:          domain.P_ACK_V1,
		KeyID:           m.keyID,
		LocalSessionID:  m.localSessionID,
		ACKs:            ids,
		RemoteSessionID: m.remoteSessionID.Unwrap(),
		Payload:         []byte{},
	}, nil
}

// NewPacket creates a new packet for this session.
func (m *Manager) NewPacket(opcode domain.Opcode, payload []byte) (*domain.Packet, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	packet := domain.NewPacket(opcode, m.keyID, payload)
	copy(packet.LocalSessionID[:], m.localSessionID[:])

	var pid domain.PacketID
	var err error
	if opcode.IsControl() {
		pid, err = m.localControlPacketIDLocked()
	} else {
		pid, err = m.localDataPacketIDLocked()
	}
	if err != nil {
		return nil, err
	}
	packet.ID = pid
	if !m.remoteSessionID.IsNone() {
		packet.RemoteSessionID = m.remoteSessionID.Unwrap()
	}
	return packet, nil
}

// NewHardResetPacket creates a hard reset packet (always packet ID 0).
func (m *Manager) NewHardResetPacket() *domain.Packet {
	packet := domain.NewPacket(domain.P_CONTROL_HARD_RESET_CLIENT_V2, m.keyID, []byte{})
	packet.ID = 0
	copy(packet.LocalSessionID[:], m.localSessionID[:])
	return packet
}

// LocalDataPacketID returns a unique packet ID for the data channel.
func (m *Manager) LocalDataPacketID() (domain.PacketID, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.localDataPacketIDLocked()
}

func (m *Manager) localDataPacketIDLocked() (domain.PacketID, error) {
	pid := m.localDataPacketID
	if pid == math.MaxUint32 {
		return 0, ErrExpiredKey
	}
	m.localDataPacketID++
	return pid, nil
}

func (m *Manager) localControlPacketIDLocked() (domain.PacketID, error) {
	pid := m.localControlPacketID
	if pid == math.MaxUint32 {
		return 0, ErrExpiredKey
	}
	m.localControlPacketID++
	return pid, nil
}

// NegotiationState returns the current negotiation state.
func (m *Manager) NegotiationState() domain.NegotiationState {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.negState
}

// SetNegotiationState sets the negotiation state.
func (m *Manager) SetNegotiationState(s domain.NegotiationState) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.logger.Infof("[@] %s -> %s", m.negState, s)
	m.negState = s
	if s == domain.S_GENERATED_KEYS {
		m.Ready <- true
	}
}

// ActiveKey returns the active DataChannelKey.
func (m *Manager) ActiveKey() (*DataChannelKey, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.keyID >= uint8(len(m.keys)) {
		return nil, fmt.Errorf("%w: no such key id", ErrDataChannelKey)
	}
	return m.keys[m.keyID], nil
}

// CurrentKeyID returns the current key ID.
func (m *Manager) CurrentKeyID() uint8 {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.keyID
}

// InitTunnelInfo initializes TunnelInfo from the remote options string.
func (m *Manager) InitTunnelInfo(remoteOption string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	opts := strings.Split(remoteOption, ",")
	for _, opt := range opts {
		vals := strings.Split(opt, " ")
		if len(vals) < 2 {
			continue
		}
		k, v := vals[0], vals[1:]
		if k == "tun-mtu" {
			mtu, err := strconv.Atoi(v[0])
			if err != nil {
				return err
			}
			m.tunnelInfo.MTU = mtu
		}
	}
	return nil
}

// UpdateTunnelInfo updates the tunnel info from push reply.
func (m *Manager) UpdateTunnelInfo(ti *domain.TunnelInfo) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.tunnelInfo.IP = ti.IP
	m.tunnelInfo.GW = ti.GW
	m.tunnelInfo.IPv6 = ti.IPv6
	m.tunnelInfo.GW6 = ti.GW6
	m.tunnelInfo.IPv6NetMask = ti.IPv6NetMask
	m.tunnelInfo.PeerID = ti.PeerID
	m.tunnelInfo.NetMask = ti.NetMask
	m.logger.Infof("Tunnel IP: %s", ti.IP)
	if ti.IPv6 != "" {
		m.logger.Infof("Tunnel IPv6: %s/%s", ti.IPv6, ti.IPv6NetMask)
	}
	m.logger.Infof("Gateway: %s", ti.GW)
}

// TunnelInfo returns a copy of the current TunnelInfo.
func (m *Manager) TunnelInfo() domain.TunnelInfo {
	m.mu.Lock()
	defer m.mu.Unlock()
	return domain.TunnelInfo{
		GW:          m.tunnelInfo.GW,
		GW6:         m.tunnelInfo.GW6,
		IP:          m.tunnelInfo.IP,
		IPv6:        m.tunnelInfo.IPv6,
		IPv6NetMask: m.tunnelInfo.IPv6NetMask,
		MTU:         m.tunnelInfo.MTU,
		NetMask:     m.tunnelInfo.NetMask,
		PeerID:      m.tunnelInfo.PeerID,
	}
}

// NextSecurityControlPID returns the next security packet ID for the control channel.
func (m *Manager) NextSecurityControlPID() domain.PacketID {
	m.mu.Lock()
	defer m.mu.Unlock()
	pid := m.securityControlPID
	m.securityControlPID++
	return pid
}
