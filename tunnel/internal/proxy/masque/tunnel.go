package masque

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"sync"

	"github.com/apernet/quic-go"
	"github.com/apernet/quic-go/http3"
	"github.com/apernet/quic-go/quicvarint"
	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
)

const (
	masqueNICID = 1
	masqueMTU   = 1200
)

const (
	capsuleDatagram           http3.CapsuleType = 0x00
	capsuleAddressAssign      http3.CapsuleType = 0x01
	capsuleAddressRequest     http3.CapsuleType = 0x02
	capsuleRouteAdvertisement http3.CapsuleType = 0x03
)

type session struct {
	qconn      *quic.Conn
	clientConn *http3.ClientConn
	reqStream  *http3.RequestStream
	streamMu   sync.Mutex

	mu           sync.Mutex
	stack        *stack.Stack
	ep           *channel.Endpoint
	localIP      net.IP
	prefix       int
	useDatagrams bool
	ctx          context.Context
	cancel       context.CancelFunc
	closeOnce    sync.Once
	assignedOnce sync.Once
	assigned     chan struct{}
	errOnce      sync.Once
	errCh        chan error
}

func newSession(qconn *quic.Conn, clientConn *http3.ClientConn, reqStream *http3.RequestStream, useDatagrams bool) *session {
	ctx, cancel := context.WithCancel(context.Background())
	return &session{
		qconn:        qconn,
		clientConn:   clientConn,
		reqStream:    reqStream,
		useDatagrams: useDatagrams,
		ctx:          ctx,
		cancel:       cancel,
		assigned:     make(chan struct{}),
		errCh:        make(chan error, 1),
	}
}

func (s *session) isClosed() bool {
	if s == nil {
		return true
	}
	if s.ctx.Err() != nil {
		return true
	}
	return s.qconn.Context().Err() != nil
}

func (s *session) fail(err error) {
	if err == nil {
		return
	}
	s.errOnce.Do(func() {
		select {
		case s.errCh <- err:
		default:
		}
	})
}

func (s *session) close() error {
	var err error
	s.closeOnce.Do(func() {
		s.cancel()
		if s.reqStream != nil {
			s.reqStream.CancelRead(0)
			if cerr := s.reqStream.Close(); err == nil {
				err = cerr
			}
		}
		if s.qconn != nil {
			if cerr := s.qconn.CloseWithError(0, "client closed"); err == nil {
				err = cerr
			}
		}
		s.mu.Lock()
		st := s.stack
		ep := s.ep
		s.stack = nil
		s.ep = nil
		s.mu.Unlock()
		if st != nil {
			st.Close()
		}
		if ep != nil {
			ep.Close()
		}
	})
	return err
}

func (s *session) stackSnapshot() *stack.Stack {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.stack
}

func (s *session) requestIPv4() error {
	var value []byte
	value = quicvarint.Append(value, 1) // request ID (must not be zero)
	value = append(value, 4)            // IP version 4
	value = append(value, 0, 0, 0, 0)   // 0.0.0.0 (no preference)
	value = append(value, 32)           // /32
	return s.writeCapsule(capsuleAddressRequest, value)
}

func (s *session) writeCapsule(ct http3.CapsuleType, value []byte) error {
	buf := make([]byte, 0, len(value)+16)
	buf = quicvarint.Append(buf, uint64(ct))
	buf = quicvarint.Append(buf, uint64(len(value)))
	buf = append(buf, value...)
	s.streamMu.Lock()
	defer s.streamMu.Unlock()
	_, err := s.reqStream.Write(buf)
	return err
}

func (s *session) readLoop() {
	parser := http3.NewCapsuleParser(s.reqStream)
	for {
		ct, cr, err := parser.Next()
		if err != nil {
			if s.ctx.Err() == nil {
				if errors.Is(err, io.EOF) {
					s.fail(errors.New("masque: stream closed by server"))
				} else {
					s.fail(err)
				}
				_ = s.close()
			}
			return
		}
		switch ct {
		case capsuleDatagram:
			payload, rerr := io.ReadAll(cr)
			if rerr != nil {
				s.fail(rerr)
				_ = s.close()
				return
			}
			s.handleDatagramPayload(payload)
		case capsuleAddressAssign:
			payload, rerr := io.ReadAll(cr)
			if rerr != nil {
				s.fail(rerr)
				_ = s.close()
				return
			}
			if aerr := s.handleAddressAssign(payload); aerr != nil {
				s.fail(aerr)
				_ = s.close()
				return
			}
		case capsuleRouteAdvertisement:
			if derr := cr.Discard(); derr != nil {
				s.fail(derr)
				_ = s.close()
				return
			}
		default:
			if derr := cr.Discard(); derr != nil {
				s.fail(derr)
				_ = s.close()
				return
			}
		}
	}
}

func (s *session) readDatagramLoop() {
	for {
		payload, err := s.reqStream.ReceiveDatagram(s.ctx)
		if err != nil {
			return
		}
		s.handleDatagramPayload(payload)
	}
}

func (s *session) handleDatagramPayload(payload []byte) {
	contextID, n, err := quicvarint.Parse(payload)
	if err != nil || contextID != 0 {
		return
	}
	s.injectPacket(payload[n:])
}

type assignedAddr struct {
	ip     net.IP
	prefix int
}

func parseAssignedAddresses(payload []byte) ([]assignedAddr, error) {
	var out []assignedAddr
	for len(payload) > 0 {
		if _, n, err := quicvarint.Parse(payload); err != nil {
			return nil, err
		} else {
			payload = payload[n:]
		}
		if len(payload) < 1 {
			return nil, io.ErrUnexpectedEOF
		}
		version := payload[0]
		payload = payload[1:]
		ipLen := 0
		switch version {
		case 4:
			ipLen = 4
		case 6:
			ipLen = 16
		default:
			return nil, fmt.Errorf("masque: invalid IP version %d", version)
		}
		if len(payload) < ipLen+1 {
			return nil, io.ErrUnexpectedEOF
		}
		ip := net.IP(append([]byte(nil), payload[:ipLen]...))
		prefix := int(payload[ipLen])
		payload = payload[ipLen+1:]
		out = append(out, assignedAddr{ip: ip, prefix: prefix})
	}
	return out, nil
}

func (s *session) handleAddressAssign(payload []byte) error {
	addrs, err := parseAssignedAddresses(payload)
	if err != nil {
		return fmt.Errorf("masque: bad ADDRESS_ASSIGN: %w", err)
	}
	for _, a := range addrs {
		if len(a.ip) != 4 || a.ip.Equal(net.IPv4zero) {
			continue
		}
		if a.prefix <= 0 || a.prefix > 32 {
			a.prefix = 32
		}
		if err := s.startStack(a.ip, a.prefix); err != nil {
			return err
		}
		s.assignedOnce.Do(func() { close(s.assigned) })
		return nil
	}
	return nil
}

func (s *session) startStack(localIP net.IP, prefix int) error {
	ip4 := localIP.To4()
	if ip4 == nil {
		return errors.New("masque: assigned address is not IPv4")
	}
	s.mu.Lock()
	if s.stack != nil {
		s.mu.Unlock()
		return nil
	}
	s.mu.Unlock()

	st := stack.New(stack.Options{
		NetworkProtocols:   []stack.NetworkProtocolFactory{ipv4.NewProtocol},
		TransportProtocols: []stack.TransportProtocolFactory{tcp.NewProtocol, udp.NewProtocol},
	})
	ep := channel.New(1024, uint32(masqueMTU), "")
	if err := st.CreateNIC(masqueNICID, ep); err != nil {
		st.Close()
		ep.Close()
		return fmt.Errorf("masque: create NIC: %v", err)
	}
	pa := tcpip.ProtocolAddress{
		Protocol: ipv4.ProtocolNumber,
		AddressWithPrefix: tcpip.AddressWithPrefix{
			Address:   tcpip.AddrFromSlice(ip4),
			PrefixLen: prefix,
		},
	}
	if err := st.AddProtocolAddress(masqueNICID, pa, stack.AddressProperties{}); err != nil {
		st.Close()
		ep.Close()
		return fmt.Errorf("masque: assign %s/%d: %v", ip4, prefix, err)
	}
	st.SetRouteTable([]tcpip.Route{{Destination: header.IPv4EmptySubnet, NIC: masqueNICID}})

	s.mu.Lock()
	if s.stack != nil {
		s.mu.Unlock()
		st.Close()
		ep.Close()
		return nil
	}
	s.stack = st
	s.ep = ep
	s.localIP = ip4
	s.prefix = prefix
	s.mu.Unlock()

	go s.pumpOutbound(ep)
	return nil
}

func (s *session) pumpOutbound(ep *channel.Endpoint) {
	for {
		pkt := ep.ReadContext(s.ctx)
		if pkt == nil {
			return
		}
		v := pkt.ToView()
		data := append([]byte(nil), v.AsSlice()...)
		v.Release()
		pkt.DecRef()
		if len(data) == 0 {
			continue
		}
		if err := s.sendPacket(data); err != nil {
			// Datagram loss/congestion is expected; drop and let TCP retransmit.
			continue
		}
	}
}

func (s *session) sendPacket(pkt []byte) error {
	payload := make([]byte, 0, len(pkt)+1)
	payload = append(payload, 0x00) // Context ID 0 (varint)
	payload = append(payload, pkt...)
	if s.useDatagrams {
		// When HTTP/3 datagrams are negotiated, use QUIC DATAGRAM frames.
		// On overflow/failure drop the packet; TCP retransmits it.
		return s.reqStream.SendDatagram(payload)
	}
	return s.writeCapsule(capsuleDatagram, payload)
}

func (s *session) injectPacket(pkt []byte) {
	if len(pkt) < 1 || pkt[0]>>4 != 4 {
		return
	}
	s.mu.Lock()
	ep := s.ep
	s.mu.Unlock()
	if ep == nil {
		return
	}
	pb := stack.NewPacketBuffer(stack.PacketBufferOptions{
		Payload: buffer.MakeWithData(append([]byte(nil), pkt...)),
	})
	ep.InjectInbound(ipv4.ProtocolNumber, pb)
	pb.DecRef()
}
