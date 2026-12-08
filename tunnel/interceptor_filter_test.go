package tunnel

import (
	"encoding/binary"
	"net"
	"testing"
)

func TestClassifyNonDNSPacket(t *testing.T) {
	// 1. TCP to 0.0.0.0:443 should reset
	pktNull := make([]byte, 40)
	pktNull[0] = 0x45
	binary.BigEndian.PutUint16(pktNull[2:4], 40)
	pktNull[9] = 6 // TCP
	copy(pktNull[12:16], net.ParseIP("100.64.100.2").To4())
	copy(pktNull[16:20], net.IPv4zero.To4())
	binary.BigEndian.PutUint16(pktNull[20:22], 54321)
	binary.BigEndian.PutUint16(pktNull[22:24], 443)

	if got := classifyNonDNSPacket(pktNull, len(pktNull), false, false); got != packetActionReset {
		t.Errorf("TCP to 0.0.0.0 = %v, want packetActionReset", got)
	}

	// 2. UDP to 0.0.0.0:443 should drop
	pktNullUDP := make([]byte, 28)
	pktNullUDP[0] = 0x45
	binary.BigEndian.PutUint16(pktNullUDP[2:4], 28)
	pktNullUDP[9] = 17 // UDP
	copy(pktNullUDP[12:16], net.ParseIP("100.64.100.2").To4())
	copy(pktNullUDP[16:20], net.IPv4zero.To4())
	binary.BigEndian.PutUint16(pktNullUDP[20:22], 54321)
	binary.BigEndian.PutUint16(pktNullUDP[22:24], 443)

	if got := classifyNonDNSPacket(pktNullUDP, len(pktNullUDP), false, false); got != packetActionDrop {
		t.Errorf("UDP to 0.0.0.0 = %v, want packetActionDrop", got)
	}

	// 3. TCP to port 853 (DoT) should reset
	pktDoT := make([]byte, 40)
	pktDoT[0] = 0x45
	binary.BigEndian.PutUint16(pktDoT[2:4], 40)
	pktDoT[9] = 6
	copy(pktDoT[12:16], net.ParseIP("100.64.100.2").To4())
	copy(pktDoT[16:20], net.ParseIP("8.8.8.8").To4())
	binary.BigEndian.PutUint16(pktDoT[20:22], 54321)
	binary.BigEndian.PutUint16(pktDoT[22:24], 853)

	if got := classifyNonDNSPacket(pktDoT, len(pktDoT), false, false); got != packetActionReset {
		t.Errorf("TCP to port 853 = %v, want packetActionReset", got)
	}

	// 4. TCP to 100.64.100.1 on non-53 port should reset
	pktVirt := make([]byte, 40)
	pktVirt[0] = 0x45
	binary.BigEndian.PutUint16(pktVirt[2:4], 40)
	pktVirt[9] = 6
	copy(pktVirt[12:16], net.ParseIP("100.64.100.2").To4())
	copy(pktVirt[16:20], net.ParseIP("100.64.100.1").To4())
	binary.BigEndian.PutUint16(pktVirt[20:22], 54321)
	binary.BigEndian.PutUint16(pktVirt[22:24], 80)

	if got := classifyNonDNSPacket(pktVirt, len(pktVirt), false, false); got != packetActionReset {
		t.Errorf("TCP to virtual DNS = %v, want packetActionReset", got)
	}

	// 5. Normal web traffic (TCP to 1.1.1.1:443) should forward
	pktNormal := make([]byte, 40)
	pktNormal[0] = 0x45
	binary.BigEndian.PutUint16(pktNormal[2:4], 40)
	pktNormal[9] = 6
	copy(pktNormal[12:16], net.ParseIP("100.64.100.2").To4())
	copy(pktNormal[16:20], net.ParseIP("1.1.1.1").To4())
	binary.BigEndian.PutUint16(pktNormal[20:22], 54321)
	binary.BigEndian.PutUint16(pktNormal[22:24], 443)

	if got := classifyNonDNSPacket(pktNormal, len(pktNormal), false, false); got != packetActionForward {
		t.Errorf("Normal TCP traffic = %v, want packetActionForward", got)
	}
}

func TestClassifyNonDNSPacketWebRTC(t *testing.T) {
	makeIPv4 := func(proto byte, dstPort uint16) []byte {
		pkt := make([]byte, 40)
		pkt[0] = 0x45
		binary.BigEndian.PutUint16(pkt[2:4], 40)
		pkt[9] = proto
		copy(pkt[12:16], net.ParseIP("10.2.0.2").To4())
		copy(pkt[16:20], net.ParseIP("74.125.250.129").To4())
		binary.BigEndian.PutUint16(pkt[20:22], 54321)
		binary.BigEndian.PutUint16(pkt[22:24], dstPort)
		return pkt
	}

	for _, port := range []uint16{3478, 5349, 19302, 19309} {
		pkt := makeIPv4(ProtocolUDP, port)
		if got := classifyNonDNSPacket(pkt, len(pkt), false, true); got != packetActionDrop {
			t.Errorf("UDP STUN port %d with blockWebRTC=true = %v, want packetActionDrop", port, got)
		}
		if got := classifyNonDNSPacket(pkt, len(pkt), false, false); got != packetActionForward {
			t.Errorf("UDP STUN port %d with blockWebRTC=false = %v, want packetActionForward", port, got)
		}
	}

	for _, port := range []uint16{3478, 5349} {
		pkt := makeIPv4(ProtocolTCP, port)
		if got := classifyNonDNSPacket(pkt, len(pkt), false, true); got != packetActionReset {
			t.Errorf("TCP STUN port %d with blockWebRTC=true = %v, want packetActionReset", port, got)
		}
		if got := classifyNonDNSPacket(pkt, len(pkt), false, false); got != packetActionForward {
			t.Errorf("TCP STUN port %d with blockWebRTC=false = %v, want packetActionForward", port, got)
		}
	}

	// IPv6 UDP STUN port 19302 should drop when enabled
	pkt6 := make([]byte, 48)
	pkt6[0] = 0x60
	binary.BigEndian.PutUint16(pkt6[4:6], 8)
	pkt6[6] = ProtocolUDP
	copy(pkt6[8:24], net.ParseIP("fd00:db80::2").To16())
	copy(pkt6[24:40], net.ParseIP("2001:4860:4864:5::1").To16())
	binary.BigEndian.PutUint16(pkt6[40:42], 54321)
	binary.BigEndian.PutUint16(pkt6[42:44], 19302)
	if got := classifyNonDNSPacket(pkt6, len(pkt6), false, true); got != packetActionDrop {
		t.Errorf("IPv6 UDP STUN 19302 with blockWebRTC=true = %v, want packetActionDrop", got)
	}
}
