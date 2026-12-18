// Package control implements the control channel logic.
// The control channel sits above reliable transport and below TLS.
package control

import (
	"fmt"

	"github.com/galang-rs/ovpn/internal/domain"
	"github.com/galang-rs/ovpn/internal/session"
	"github.com/galang-rs/ovpn/internal/worker"
	"github.com/galang-rs/ovpn/pkg/config"
)

// Service is the control channel service.
type Service struct {
	// NotifyTLS sends notifications up to the TLS layer.
	NotifyTLS *chan *domain.Notification

	// ControlToReliable moves packets down to the reliable layer.
	ControlToReliable *chan *domain.Packet

	// ReliableToControl moves packets up from the reliable layer.
	ReliableToControl chan *domain.Packet

	// TLSRecordToControl moves bytes down from the TLS layer.
	TLSRecordToControl chan []byte

	// TLSRecordFromControl moves bytes up to the TLS layer.
	TLSRecordFromControl *chan []byte
}

// StartWorkers starts the control channel workers.
func (svc *Service) StartWorkers(cfg *config.Config, wm *worker.Manager, sm *session.Manager) {
	ws := &controlWorkerState{
		logger:               cfg.Logger(),
		notifyTLS:            *svc.NotifyTLS,
		controlToReliable:    *svc.ControlToReliable,
		reliableToControl:    svc.ReliableToControl,
		tlsRecordToControl:   svc.TLSRecordToControl,
		tlsRecordFromControl: *svc.TLSRecordFromControl,
		session:              sm,
		workersManager:       wm,
	}
	wm.StartWorker(ws.moveUpWorker)
	wm.StartWorker(ws.moveDownWorker)
}

type controlWorkerState struct {
	logger               config.Logger
	notifyTLS            chan<- *domain.Notification
	controlToReliable    chan<- *domain.Packet
	reliableToControl    <-chan *domain.Packet
	tlsRecordToControl   <-chan []byte
	tlsRecordFromControl chan<- []byte
	session              *session.Manager
	workersManager       *worker.Manager
}

func (ws *controlWorkerState) moveUpWorker() {
	workerName := "control: moveUpWorker"
	defer func() {
		ws.workersManager.OnWorkerDone(workerName)
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("%s: started", workerName)

	for {
		select {
		case packet := <-ws.reliableToControl:
			switch packet.Opcode {
			case domain.P_CONTROL_SOFT_RESET_V1:
				if ws.session.NegotiationState() < domain.S_GENERATED_KEYS {
					continue
				}
				ws.session.SetNegotiationState(domain.S_INITIAL)
				select {
				case ws.notifyTLS <- &domain.Notification{Flags: domain.NotificationReset}:
				case <-ws.workersManager.ShouldShutdown():
					return
				}

			case domain.P_CONTROL_V1:
				select {
				case ws.tlsRecordFromControl <- packet.Payload:
				case <-ws.workersManager.ShouldShutdown():
					return
				}
			}

		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

func (ws *controlWorkerState) moveDownWorker() {
	workerName := "control: moveDownWorker"
	defer func() {
		ws.workersManager.OnWorkerDone(workerName)
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("%s: started", workerName)

	for {
		select {
		case record := <-ws.tlsRecordToControl:
			packet, err := ws.session.NewPacket(domain.P_CONTROL_V1, record)
			if err != nil {
				ws.logger.Warnf("%s: NewPacket: %s", workerName, err)
				return
			}
			select {
			case ws.controlToReliable <- packet:
			case <-ws.workersManager.ShouldShutdown():
				return
			}

		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

var _ = fmt.Sprintf // keep import
