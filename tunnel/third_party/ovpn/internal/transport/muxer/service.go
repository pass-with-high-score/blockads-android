// Package muxer routes packets between the network layer and control/data channels.
package muxer

import (
	"encoding/binary"
	"fmt"
	"time"

	"github.com/galang-rs/ovpn/internal/domain"
	"github.com/galang-rs/ovpn/internal/security"
	"github.com/galang-rs/ovpn/internal/session"
	"github.com/galang-rs/ovpn/internal/worker"
	"github.com/galang-rs/ovpn/pkg/config"
)

// Service is the packet muxer service.
type Service struct {
	// HardReset triggers a hard reset when signaled.
	HardReset chan any

	// DataOrControlToMuxer moves packets from data/control layers to the muxer.
	DataOrControlToMuxer chan *domain.Packet

	// NetworkToMuxer moves raw bytes from the network to the muxer.
	NetworkToMuxer chan []byte

	// MuxerToNetwork is a pointer set during wiring.
	MuxerToNetwork *chan []byte

	// MuxerToData is a pointer set during wiring.
	MuxerToData *chan *domain.Packet

	// MuxerToReliable is a pointer set during wiring.
	MuxerToReliable *chan *domain.Packet

	// NotifyTLS is a pointer set during wiring.
	NotifyTLS *chan *domain.Notification
}

// StartWorkers starts the muxer workers.
func (svc *Service) StartWorkers(cfg *config.Config, wm *worker.Manager, sm *session.Manager) {
	// Initialize tls-auth security context if configured
	var secCtx *security.Context
	opts := cfg.OpenVPNOptions()
	if len(opts.TLSAuth) > 0 {
		rawKey, err := security.ParseStaticKey(opts.TLSAuth)
		if err != nil {
			cfg.Logger().Warnf("muxer: cannot parse tls-auth key: %s", err)
		} else {
			writeKey, readKey, err := security.GetHMACKeys(rawKey, opts.KeyDirection)
			if err != nil {
				cfg.Logger().Warnf("muxer: invalid tls-auth key direction: %s", err)
			} else {
				hashFn, _ := security.GetHashFromName(opts.Auth)
				secCtx = &security.Context{
					WriteHMACKey: writeKey,
					ReadHMACKey:  readKey,
					Hash:         hashFn,
				}
				cfg.Logger().Infof("muxer: tls-auth enabled (key-direction=%s, auth=%s)", opts.KeyDirection, opts.Auth)
			}
		}
	}

	ws := &muxerWorkerState{
		logger:               cfg.Logger(),
		hardReset:            svc.HardReset,
		dataOrControlToMuxer: svc.DataOrControlToMuxer,
		networkToMuxer:       svc.NetworkToMuxer,
		muxerToNetwork:       *svc.MuxerToNetwork,
		muxerToData:          *svc.MuxerToData,
		muxerToReliable:      *svc.MuxerToReliable,
		notifyTLS:            *svc.NotifyTLS,
		session:              sm,
		workersManager:       wm,
		secCtx:               secCtx,
	}
	wm.StartWorker(ws.demuxWorker)
	wm.StartWorker(ws.muxWorker)
}

type muxerWorkerState struct {
	logger               config.Logger
	hardReset            <-chan any
	dataOrControlToMuxer <-chan *domain.Packet
	networkToMuxer       <-chan []byte
	muxerToNetwork       chan<- []byte
	muxerToData          chan<- *domain.Packet
	muxerToReliable      chan<- *domain.Packet
	notifyTLS            chan<- *domain.Notification
	session              *session.Manager
	workersManager       *worker.Manager
	secCtx               *security.Context // nil if no tls-auth
}

// demuxWorker reads from the network and routes packets to data or reliable channels.
func (ws *muxerWorkerState) demuxWorker() {
	workerName := "muxer: demuxWorker"
	defer func() {
		ws.workersManager.OnWorkerDone(workerName)
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("%s: started", workerName)

	for {
		select {
		case <-ws.hardReset:
			ws.logger.Debugf("%s: sending hard reset", workerName)
			if err := ws.sendHardReset(); err != nil {
				ws.logger.Errorf("%s: hard reset: %s", workerName, err)
				return
			}
			// TLS notification is sent after receiving server's hard reset response

		case rawBytes := <-ws.networkToMuxer:
			ws.logger.Debugf("%s: got %d bytes from network", workerName, len(rawBytes))

			// Strip and verify tls-auth HMAC if enabled (control packets only)
			packetData := rawBytes
			if ws.secCtx != nil && len(rawBytes) > 0 {
				opcode := domain.Opcode(rawBytes[0] >> 3)
				if opcode != domain.P_DATA_V1 && opcode != domain.P_DATA_V2 {
					var err error
					packetData, err = ws.stripAndVerifyHMAC(rawBytes)
					if err != nil {
						ws.logger.Warnf("%s: tls-auth verify failed: %s", workerName, err)
						continue
					}
				}
			}

			packet, err := domain.ParsePacket(packetData)
			if err != nil {
				ws.logger.Warnf("%s: parse error: %s", workerName, err)
				continue
			}
			ws.logger.Debugf("%s: parsed %s id=%d acks=%d payload=%d",
				workerName, packet.Opcode, packet.ID, len(packet.ACKs), len(packet.Payload))

			if packet.IsData() {
				select {
				case ws.muxerToData <- packet:
				case <-ws.workersManager.ShouldShutdown():
					return
				}
			} else {
				if packet.Opcode == domain.P_CONTROL_HARD_RESET_SERVER_V2 {
					// Extract remote session ID
					if !ws.session.IsRemoteSessionIDSet() {
						ws.session.SetRemoteSessionID(packet.LocalSessionID)
					}
					// Now notify TLS to start handshake (ClientHello)
					select {
					case ws.notifyTLS <- &domain.Notification{}:
					default:
					}
				}
				// Fast-path ACK for control packets (not for ACK packets themselves)
				if packet.Opcode.IsControl() {
					ws.sendACK(packet)
				}
				// Send to reliable layer
				select {
				case ws.muxerToReliable <- packet:
				case <-ws.workersManager.ShouldShutdown():
					return
				}
			}

		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

// muxWorker reads from data/control channels and sends to the network.
func (ws *muxerWorkerState) muxWorker() {
	workerName := "muxer: muxWorker"
	defer func() {
		ws.workersManager.OnWorkerDone(workerName)
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("%s: started", workerName)

	for {
		select {
		case packet := <-ws.dataOrControlToMuxer:
			data, err := packet.Bytes()
			if err != nil {
				ws.logger.Warnf("%s: marshal error: %s", workerName, err)
				continue
			}

			// Wrap with tls-auth HMAC for control packets
			if ws.secCtx != nil && !packet.IsData() {
				data = ws.wrapWithHMAC(data)
			}

			select {
			case ws.muxerToNetwork <- data:
			case <-ws.workersManager.ShouldShutdown():
				return
			}
		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

func (ws *muxerWorkerState) sendHardReset() error {
	packet := ws.session.NewHardResetPacket()
	data, err := packet.Bytes()
	if err != nil {
		return fmt.Errorf("marshal hard reset: %w", err)
	}
	// Wrap with tls-auth HMAC if enabled
	if ws.secCtx != nil {
		data = ws.wrapWithHMAC(data)
	}
	select {
	case ws.muxerToNetwork <- data:
		return nil
	case <-ws.workersManager.ShouldShutdown():
		return worker.ErrShutdown
	}
}

func (ws *muxerWorkerState) sendACK(packet *domain.Packet) {
	ack, err := ws.session.NewACKForPacketIDs([]domain.PacketID{packet.ID})
	if err != nil {
		ws.logger.Warnf("muxer: sendACK: %s", err)
		return
	}
	data, err := ack.Bytes()
	if err != nil {
		ws.logger.Warnf("muxer: sendACK marshal: %s", err)
		return
	}
	// Wrap with tls-auth HMAC if enabled
	if ws.secCtx != nil {
		data = ws.wrapWithHMAC(data)
	}
	select {
	case ws.muxerToNetwork <- data:
	case <-ws.workersManager.ShouldShutdown():
	}
}

// ===== tls-auth HMAC helpers =====

// wrapWithHMAC wraps a serialized control packet with tls-auth HMAC.
//
// OpenVPN tls-auth wire format:
//   [opcode|keyID(1)] [session_id(8)] [HMAC(hash_size)] [sec_pid(4)] [net_time(4)] [ack_count(1)] ... [ctrl_pid(4)] [payload]
//
// HMAC is computed over:
//   [sec_pid(4)] [net_time(4)] [opcode|keyID(1)] [session_id(8)] [ack_count(1)] ... [ctrl_pid(4)] [payload]
func (ws *muxerWorkerState) wrapWithHMAC(packetData []byte) []byte {
	if len(packetData) < 9 {
		return packetData // too short, shouldn't happen
	}

	pid := ws.session.NextSecurityControlPID()

	pidBuf := make([]byte, 4)
	binary.BigEndian.PutUint32(pidBuf, uint32(pid))

	tsBuf := make([]byte, 4)
	binary.BigEndian.PutUint32(tsBuf, uint32(time.Now().Unix()))

	// HMAC data = [sec_pid(4)] [net_time(4)] [entire_original_packet]
	hmacData := make([]byte, 0, 4+4+len(packetData))
	hmacData = append(hmacData, pidBuf...)
	hmacData = append(hmacData, tsBuf...)
	hmacData = append(hmacData, packetData...)

	sig := ws.secCtx.ComputeWriteHMAC(hmacData, 0)

	// Wire: [opcode+sid(9)] [HMAC] [sec_pid(4)] [net_time(4)] [rest_of_packet]
	header := packetData[:9]            // opcode|keyID(1) + session_id(8)
	rest := packetData[9:]              // ack_count + acks + remote_sid + ctrl_pid + payload

	result := make([]byte, 0, 9+len(sig)+4+4+len(rest))
	result = append(result, header...)  // [opcode|keyID(1)] [session_id(8)]
	result = append(result, sig...)     // [HMAC(64)]
	result = append(result, pidBuf...)  // [sec_pid(4)]
	result = append(result, tsBuf...)   // [net_time(4)]
	result = append(result, rest...)    // [ack_count(1)] ... [ctrl_pid(4)] [payload]

	ws.logger.Debugf("muxer: tls-auth wrap: hmac=%d pid=%d total=%d opcode=0x%02x",
		len(sig), pid, len(result), packetData[0])
	return result
}

// stripAndVerifyHMAC strips and verifies the tls-auth HMAC from an incoming packet.
//
// Input format:
//   [opcode|keyID(1)] [session_id(8)] [HMAC(hash_size)] [sec_pid(4)] [net_time(4)] [ack_count(1)] ...
//
// Returns the reconstructed packet without HMAC/security header:
//   [opcode|keyID(1)] [session_id(8)] [ack_count(1)] ...
func (ws *muxerWorkerState) stripAndVerifyHMAC(raw []byte) ([]byte, error) {
	h := ws.secCtx.Hash()
	hmacSize := h.Size()

	// minimum: opcode(1) + sid(8) + HMAC + sec_pid(4) + net_time(4) + ack_count(1)
	minLen := 9 + hmacSize + 4 + 4 + 1
	if len(raw) < minLen {
		return nil, fmt.Errorf("too short for tls-auth: %d bytes (need %d)", len(raw), minLen)
	}

	header := raw[:9]                       // opcode|keyID(1) + session_id(8)
	receivedHMAC := raw[9 : 9+hmacSize]     // HMAC
	secPid := raw[9+hmacSize : 9+hmacSize+4]  // sec_pid(4)
	netTime := raw[9+hmacSize+4 : 9+hmacSize+8] // net_time(4)
	rest := raw[9+hmacSize+8:]              // ack_count + acks + ctrl_pid + payload

	// Reconstruct the original packet (without HMAC/security header)
	originalPacket := make([]byte, 0, 9+len(rest))
	originalPacket = append(originalPacket, header...)
	originalPacket = append(originalPacket, rest...)

	// HMAC data = [sec_pid(4)] [net_time(4)] [original_packet]
	hmacData := make([]byte, 0, 4+4+len(originalPacket))
	hmacData = append(hmacData, secPid...)
	hmacData = append(hmacData, netTime...)
	hmacData = append(hmacData, originalPacket...)

	if !ws.secCtx.VerifyReadHMAC(hmacData, receivedHMAC) {
		return nil, fmt.Errorf("HMAC mismatch")
	}

	return originalPacket, nil
}

