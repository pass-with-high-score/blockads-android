package tunnel

import (
	"crypto/subtle"
	"encoding/binary"
	"encoding/hex"
	"io"
	"net"
	"strings"
)

const (
	// uidUnknown is sent across the loopback UID frame when NETLINK_SOCK_DIAG
	// fails to identify the originating socket. Using a dedicated sentinel
	// keeps failed lookups distinct from confirmed root / netd UID 0.
	uidUnknown uint32 = ^uint32(0)

	uidTokenLen           = 8
	uidLegacyHeaderLen    = 8  // "BDU1" (4) + uid (4)
	uidAuthFrameHeaderLen = 32 // "BDU2" (4) + token (8) + uid (4) + clientIP (16)
)

var (
	uidFrameMagic     = [4]byte{'B', 'D', 'U', '1'}
	uidAuthFrameMagic = [4]byte{'B', 'D', 'U', '2'}
)

// parseUIDToken decodes a 16-character hex token into an 8-byte secret.
// An empty or malformed string disables token authentication (unit tests).
func parseUIDToken(tokenHex string) []byte {
	trimmed := strings.TrimSpace(tokenHex)
	if trimmed == "" {
		return nil
	}
	raw, err := hex.DecodeString(trimmed)
	if err != nil || len(raw) != uidTokenLen {
		return nil
	}
	return raw
}

// encodeUIDFrameHeader builds the framing header prepended by the privileged
// TPROXY relay before forwarding a DNS query to the standalone UID listener.
// When a session token is configured, it emits an authenticated 32-byte BDU2
// header carrying the token, resolved UID (or uidUnknown), and 16-byte client
// IP; otherwise it emits the legacy 8-byte BDU1 header.
func encodeUIDFrameHeader(token []byte, uid uint32, clientIP net.IP) []byte {
	if len(token) == uidTokenLen {
		hdr := make([]byte, uidAuthFrameHeaderLen)
		copy(hdr[0:4], uidAuthFrameMagic[:])
		copy(hdr[4:12], token)
		binary.BigEndian.PutUint32(hdr[12:16], uid)
		if ip16 := clientIP.To16(); ip16 != nil {
			copy(hdr[16:32], ip16)
		}
		return hdr
	}
	hdr := make([]byte, uidLegacyHeaderLen)
	copy(hdr[0:4], uidFrameMagic[:])
	binary.BigEndian.PutUint32(hdr[4:8], uid)
	return hdr
}

// decodeUIDFrameHeader parses a UDP UID frame header. When expectedToken is
// non-empty, only BDU2 frames with a constant-time matching token are accepted.
func decodeUIDFrameHeader(buf []byte, expectedToken []byte) (uid uint32, clientIP net.IP, hdrLen int, ok bool) {
	if len(buf) >= uidAuthFrameHeaderLen &&
		buf[0] == uidAuthFrameMagic[0] &&
		buf[1] == uidAuthFrameMagic[1] &&
		buf[2] == uidAuthFrameMagic[2] &&
		buf[3] == uidAuthFrameMagic[3] {
		if len(expectedToken) == uidTokenLen && subtle.ConstantTimeCompare(buf[4:12], expectedToken) != 1 {
			return 0, nil, 0, false
		}
		uid = binary.BigEndian.Uint32(buf[12:16])
		clientIP = decodeFrameClientIP(buf[16:32])
		return uid, clientIP, uidAuthFrameHeaderLen, true
	}
	if len(expectedToken) > 0 {
		return 0, nil, 0, false
	}
	if len(buf) >= uidLegacyHeaderLen &&
		buf[0] == uidFrameMagic[0] &&
		buf[1] == uidFrameMagic[1] &&
		buf[2] == uidFrameMagic[2] &&
		buf[3] == uidFrameMagic[3] {
		uid = binary.BigEndian.Uint32(buf[4:8])
		return uid, nil, uidLegacyHeaderLen, true
	}
	return 0, nil, 0, false
}

// readUIDFrameHeader reads a UID frame header from a TCP stream.
func readUIDFrameHeader(r io.Reader, expectedToken []byte) (uid uint32, clientIP net.IP, ok bool) {
	var magic [4]byte
	if _, err := io.ReadFull(r, magic[:]); err != nil {
		return 0, nil, false
	}
	if magic == uidAuthFrameMagic {
		var rest [uidAuthFrameHeaderLen - 4]byte
		if _, err := io.ReadFull(r, rest[:]); err != nil {
			return 0, nil, false
		}
		if len(expectedToken) == uidTokenLen && subtle.ConstantTimeCompare(rest[0:8], expectedToken) != 1 {
			return 0, nil, false
		}
		uid = binary.BigEndian.Uint32(rest[8:12])
		clientIP = decodeFrameClientIP(rest[12:28])
		return uid, clientIP, true
	}
	if len(expectedToken) > 0 {
		return 0, nil, false
	}
	if magic == uidFrameMagic {
		var uidBuf [4]byte
		if _, err := io.ReadFull(r, uidBuf[:]); err != nil {
			return 0, nil, false
		}
		return binary.BigEndian.Uint32(uidBuf[:]), nil, true
	}
	return 0, nil, false
}

func decodeFrameClientIP(raw []byte) net.IP {
	if len(raw) != net.IPv6len {
		return nil
	}
	allZero := true
	for _, b := range raw {
		if b != 0 {
			allZero = false
			break
		}
	}
	if allZero {
		return nil
	}
	ip := make(net.IP, net.IPv6len)
	copy(ip, raw)
	if v4 := ip.To4(); v4 != nil {
		return v4
	}
	return ip
}
