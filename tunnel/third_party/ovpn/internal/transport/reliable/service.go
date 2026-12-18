// Package reliable implements reliable transport for the OpenVPN control channel.
// It ensures ordered, acknowledged delivery with retransmission.
package reliable

import (
	"fmt"
	"sync"
	"time"

	"github.com/galang-rs/ovpn/internal/domain"
	"github.com/galang-rs/ovpn/internal/session"
	"github.com/galang-rs/ovpn/internal/worker"
	"github.com/galang-rs/ovpn/pkg/config"
)

const (
	// maxRetries is the maximum number of retransmission attempts.
	maxRetries = 60
	// retransmitInterval is the base retransmission interval.
	retransmitInterval = 1 * time.Second
)

// inFlightPacket tracks a packet awaiting acknowledgement.
type inFlightPacket struct {
	packet    *domain.Packet
	sentAt    time.Time
	retries   int
	packetID  domain.PacketID
}

// Service is the reliable transport service.
type Service struct {
	// ControlToReliable moves packets from the control channel down to us.
	ControlToReliable chan *domain.Packet

	// MuxerToReliable moves packets from the muxer up to us.
	MuxerToReliable chan *domain.Packet

	// ReliableToControl is a pointer set during wiring.
	ReliableToControl *chan *domain.Packet

	// DataOrControlToMuxer is a pointer set during wiring.
	DataOrControlToMuxer *chan *domain.Packet
}

// StartWorkers starts the reliable transport workers.
func (svc *Service) StartWorkers(cfg *config.Config, wm *worker.Manager, sm *session.Manager) {
	ws := &reliableWorkerState{
		logger:               cfg.Logger(),
		controlToReliable:    svc.ControlToReliable,
		muxerToReliable:      svc.MuxerToReliable,
		reliableToControl:    *svc.ReliableToControl,
		dataOrControlToMuxer: *svc.DataOrControlToMuxer,
		session:              sm,
		workersManager:       wm,
		inFlight:             make(map[domain.PacketID]*inFlightPacket),
		pendingUp:            make(map[domain.PacketID]*domain.Packet),
		nextExpectedID:       0,
	}
	wm.StartWorker(ws.sender)
	wm.StartWorker(ws.receiver)
}

type reliableWorkerState struct {
	logger               config.Logger
	controlToReliable    <-chan *domain.Packet
	muxerToReliable      <-chan *domain.Packet
	reliableToControl    chan<- *domain.Packet
	dataOrControlToMuxer chan<- *domain.Packet
	session              *session.Manager
	workersManager       *worker.Manager

	mu             sync.Mutex
	inFlight       map[domain.PacketID]*inFlightPacket
	pendingUp      map[domain.PacketID]*domain.Packet
	nextExpectedID domain.PacketID
}

// sender sends control packets down to the muxer and manages retransmission.
func (ws *reliableWorkerState) sender() {
	workerName := "reliable: sender"
	defer func() {
		ws.workersManager.OnWorkerDone(workerName)
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("%s: started", workerName)

	retransmitTicker := time.NewTicker(retransmitInterval)
	defer retransmitTicker.Stop()

	for {
		select {
		case packet := <-ws.controlToReliable:
			// Add to inFlight BEFORE sending to muxer to prevent race condition:
			// the server ACK can arrive before we track the packet otherwise.
			ws.mu.Lock()
			ws.inFlight[packet.ID] = &inFlightPacket{
				packet:   packet,
				sentAt:   time.Now(),
				packetID: packet.ID,
			}
			ws.mu.Unlock()

			// Send packet down to muxer
			select {
			case ws.dataOrControlToMuxer <- packet:
			case <-ws.workersManager.ShouldShutdown():
				return
			}

		case <-retransmitTicker.C:
			ws.retransmit()

		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

// receiver processes packets coming up from the muxer.
func (ws *reliableWorkerState) receiver() {
	workerName := "reliable: receiver"
	defer func() {
		ws.workersManager.OnWorkerDone(workerName)
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("%s: started", workerName)

	for {
		select {
		case packet := <-ws.muxerToReliable:
			ws.logger.Debugf("%s: got %s id=%d acks=%v nextExpected=%d", workerName, packet.Opcode, packet.ID, packet.ACKs, ws.nextExpectedID)
			// Process ACKs from this packet
			ws.processACKs(packet.ACKs)

			// If it's a pure ACK, no need to route up
			if packet.Opcode == domain.P_ACK_V1 {
				continue
			}

			// Send ACK back for this packet
			ws.sendACK(packet)

			// Route to control channel in order
			ws.mu.Lock()
			ws.pendingUp[packet.ID] = packet
			ws.logger.Debugf("%s: queued id=%d, pending=%d, delivering...", workerName, packet.ID, len(ws.pendingUp))
			ws.deliverInOrder()
			ws.mu.Unlock()

		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

func (ws *reliableWorkerState) processACKs(acks []domain.PacketID) {
	ws.mu.Lock()
	defer ws.mu.Unlock()
	for _, id := range acks {
		if _, ok := ws.inFlight[id]; ok {
			delete(ws.inFlight, id)
		}
	}
}

func (ws *reliableWorkerState) deliverInOrder() {
	for {
		p, ok := ws.pendingUp[ws.nextExpectedID]
		if !ok {
			break
		}
		delete(ws.pendingUp, ws.nextExpectedID)
		ws.nextExpectedID++

		// Deliver without holding lock
		ws.mu.Unlock()
		select {
		case ws.reliableToControl <- p:
		case <-ws.workersManager.ShouldShutdown():
			ws.mu.Lock()
			return
		}
		ws.mu.Lock()
	}
}

func (ws *reliableWorkerState) retransmit() {
	ws.mu.Lock()
	defer ws.mu.Unlock()

	now := time.Now()
	for id, ifp := range ws.inFlight {
		if now.Sub(ifp.sentAt) > retransmitInterval {
			if ifp.retries >= maxRetries {
				ws.logger.Errorf("reliable: packet %d exceeded max retries", id)
				delete(ws.inFlight, id)
				continue
			}
			ws.logger.Debugf("reliable: retransmitting packet %d (retry %d)", id, ifp.retries+1)
			ifp.retries++
			ifp.sentAt = now

			select {
			case ws.dataOrControlToMuxer <- ifp.packet:
			default:
				ws.logger.Warnf("reliable: retransmit channel full for packet %d", id)
			}
		}
	}
}

func (ws *reliableWorkerState) sendACK(packet *domain.Packet) {
	ack, err := ws.session.NewACKForPacketIDs([]domain.PacketID{packet.ID})
	if err != nil {
		return
	}
	select {
	case ws.dataOrControlToMuxer <- ack:
	case <-ws.workersManager.ShouldShutdown():
	}
}

// PendingCount returns the number of packets awaiting ACK (for testing/debug).
func (ws *reliableWorkerState) PendingCount() int {
	ws.mu.Lock()
	defer ws.mu.Unlock()
	return len(ws.inFlight)
}

var _ = fmt.Sprintf // keep import
