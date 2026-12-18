//go:build linux

package tunnel

import (
	"encoding/binary"
	"net"
	"syscall"

	"golang.org/x/sys/unix"
)

const (
	sockDiagByFamily   = 20
	inetDiagNoCookie   = 0xffffffff
	inetDiagMsgMinSize = 72
)

type inetDiagEntry struct {
	family uint8
	uid    uint32
	sport  uint16
	dport  uint16
	srcIP  net.IP
	dstIP  net.IP
}

// lookupSocketUID queries the Linux kernel via NETLINK_SOCK_DIAG to retrieve
// sk->sk_uid (idiag_uid) for a local socket. On Android 11+, DnsResolver calls
// fchown(sock, appUid, -1), updating sk_uid even though netd (UID 0) created
// the socket and iptables -m owner still sees UID 0.
func lookupSocketUID(family, proto uint8, srcIP net.IP, srcPort uint16, dstIP net.IP, dstPort uint16) (uint32, bool) {
	fd, err := unix.Socket(unix.AF_NETLINK, unix.SOCK_DGRAM|unix.SOCK_CLOEXEC, unix.NETLINK_SOCK_DIAG)
	if err != nil {
		return 0, false
	}
	defer unix.Close(fd)

	tv := unix.Timeval{Usec: 50_000} // 50ms timeout
	_ = unix.SetsockoptTimeval(fd, unix.SOL_SOCKET, unix.SO_RCVTIMEO, &tv)
	_ = unix.SetsockoptTimeval(fd, unix.SOL_SOCKET, unix.SO_SNDTIMEO, &tv)

	// 1. Fast O(1) exact 4-tuple lookup (matches connected UDP/TCP sockets).
	if uid, ok := sockDiagExact(fd, family, proto, srcIP, srcPort, dstIP, dstPort); ok {
		return uid, true
	}
	// 1b. Dual-stack AF_INET6 socket carrying IPv4 traffic (::ffff:a.b.c.d).
	if family == unix.AF_INET {
		if uid, ok := sockDiagExact(fd, unix.AF_INET6, proto, srcIP, srcPort, dstIP, dstPort); ok {
			return uid, true
		}
	}

	// 2. Fallback dump for unconnected UDP sockets (daddr=0, dport=0).
	if proto == unix.IPPROTO_UDP {
		if uid, ok := sockDiagDumpBySport(fd, family, proto, srcIP, srcPort, dstPort); ok {
			return uid, true
		}
		if family == unix.AF_INET {
			return sockDiagDumpBySport(fd, unix.AF_INET6, proto, srcIP, srcPort, dstPort)
		}
	}
	return 0, false
}

func buildInetDiagReq(flags uint16, family, proto uint8, srcIP net.IP, srcPort uint16, dstIP net.IP, dstPort uint16) []byte {
	req := make([]byte, 16+56)
	// nlmsghdr (16 bytes)
	binary.LittleEndian.PutUint32(req[0:4], uint32(len(req)))
	binary.LittleEndian.PutUint16(req[4:6], sockDiagByFamily)
	binary.LittleEndian.PutUint16(req[6:8], flags)
	binary.LittleEndian.PutUint32(req[8:12], 1)

	// inet_diag_req_v2 (56 bytes at offset 16)
	req[16] = family
	req[17] = proto
	binary.LittleEndian.PutUint32(req[20:24], 0xffffffff) // all states

	// inet_diag_sockid (48 bytes at offset 24)
	binary.BigEndian.PutUint16(req[24:26], srcPort)
	binary.BigEndian.PutUint16(req[26:28], dstPort)
	if family == unix.AF_INET {
		if v4 := srcIP.To4(); v4 != nil {
			copy(req[28:32], v4)
		}
		if v4 := dstIP.To4(); v4 != nil {
			copy(req[44:48], v4)
		}
	} else if family == unix.AF_INET6 {
		if v6 := srcIP.To16(); v6 != nil {
			copy(req[28:44], v6)
		}
		if v6 := dstIP.To16(); v6 != nil {
			copy(req[44:60], v6)
		}
	}
	// idiag_cookie = INET_DIAG_NOCOOKIE (0xffffffff, 0xffffffff) at offset 64..72
	binary.LittleEndian.PutUint32(req[64:68], inetDiagNoCookie)
	binary.LittleEndian.PutUint32(req[68:72], inetDiagNoCookie)
	return req
}

func sockDiagExact(fd int, family, proto uint8, srcIP net.IP, srcPort uint16, dstIP net.IP, dstPort uint16) (uint32, bool) {
	reqSrcIP, reqSrcPort := srcIP, srcPort
	reqDstIP, reqDstPort := dstIP, dstPort
	if proto == unix.IPPROTO_UDP {
		// Linux net/ipv4/udp_diag.c udp_diag_dump_one passes (idiag_src, idiag_sport)
		// as the remote endpoint and (idiag_dst, idiag_dport) as the local endpoint
		// into __udp4_lib_lookup / __udp6_lib_lookup ("swapped for historical reasons").
		reqSrcIP, reqSrcPort = dstIP, dstPort
		reqDstIP, reqDstPort = srcIP, srcPort
	}
	req := buildInetDiagReq(unix.NLM_F_REQUEST, family, proto, reqSrcIP, reqSrcPort, reqDstIP, reqDstPort)
	if err := unix.Sendto(fd, req, 0, &unix.SockaddrNetlink{Family: unix.AF_NETLINK}); err != nil {
		return 0, false
	}
	buf := make([]byte, 4096)
	n, _, err := unix.Recvfrom(fd, buf, 0)
	if err != nil || n < 16 {
		return 0, false
	}
	msgs, err := syscall.ParseNetlinkMessage(buf[:n])
	if err != nil {
		return 0, false
	}
	for _, m := range msgs {
		if m.Header.Type == sockDiagByFamily {
			if entry, ok := parseInetDiagEntry(m.Data); ok {
				return entry.uid, true
			}
		}
	}
	return 0, false
}

func sockDiagDumpBySport(fd int, family, proto uint8, wantSrcIP net.IP, wantSport, wantDport uint16) (uint32, bool) {
	req := buildInetDiagReq(unix.NLM_F_REQUEST|unix.NLM_F_DUMP, family, proto, nil, 0, nil, 0)
	if err := unix.Sendto(fd, req, 0, &unix.SockaddrNetlink{Family: unix.AF_NETLINK}); err != nil {
		return 0, false
	}
	buf := make([]byte, 16384)
	var entries []inetDiagEntry

	for {
		n, _, err := unix.Recvfrom(fd, buf, 0)
		if err != nil || n < 16 {
			break
		}
		msgs, err := syscall.ParseNetlinkMessage(buf[:n])
		if err != nil {
			break
		}
		done := false
		for _, m := range msgs {
			switch m.Header.Type {
			case unix.NLMSG_DONE, unix.NLMSG_ERROR:
				done = true
			case sockDiagByFamily:
				entry, ok := parseInetDiagEntry(m.Data)
				if ok && entry.sport == wantSport {
					entries = append(entries, entry)
				}
			}
		}
		if done {
			break
		}
	}
	return selectUniqueUIDFromDump(entries, wantSrcIP, wantSport, wantDport)
}

// selectUniqueUIDFromDump picks the originating UID from matching dump entries.
// It checks local IP (exact or wildcard) and destination port (exact or 0),
// preferring exact local IP matches over wildcard binds, and rejects ambiguous
// multi-UID matches rather than guessing an arbitrary app's UID.
func selectUniqueUIDFromDump(entries []inetDiagEntry, wantSrcIP net.IP, wantSport, wantDport uint16) (uint32, bool) {
	var exactUID uint32
	exactFound := false
	exactAmbiguous := false

	var wildUID uint32
	wildFound := false
	wildAmbiguous := false

	for _, e := range entries {
		if e.sport != wantSport {
			continue
		}
		if e.dport != 0 && wantDport != 0 && e.dport != wantDport {
			continue
		}
		matchKind := matchSockDiagLocalIP(e.srcIP, wantSrcIP)
		switch matchKind {
		case ipMatchExact:
			if !exactFound {
				exactUID = e.uid
				exactFound = true
			} else if exactUID != e.uid {
				exactAmbiguous = true
			}
		case ipMatchWildcard:
			if !wildFound {
				wildUID = e.uid
				wildFound = true
			} else if wildUID != e.uid {
				wildAmbiguous = true
			}
		}
	}

	if exactFound {
		if exactAmbiguous {
			return 0, false
		}
		return exactUID, true
	}
	if wildFound && !wildAmbiguous {
		return wildUID, true
	}
	return 0, false
}

const (
	ipMatchNone = iota
	ipMatchWildcard
	ipMatchExact
)

func matchSockDiagLocalIP(sockIP, packetSrcIP net.IP) int {
	if sockIP == nil || sockIP.IsUnspecified() {
		return ipMatchWildcard
	}
	if packetSrcIP == nil {
		return ipMatchWildcard
	}
	if sockIP.Equal(packetSrcIP) {
		return ipMatchExact
	}
	return ipMatchNone
}

// parseInetDiagEntry decodes family, idiag_uid, idiag_sport, idiag_dport,
// idiag_src, and idiag_dst from a Linux struct inet_diag_msg payload.
func parseInetDiagEntry(data []byte) (inetDiagEntry, bool) {
	if len(data) < inetDiagMsgMinSize {
		return inetDiagEntry{}, false
	}
	family := data[0]
	entry := inetDiagEntry{
		family: family,
		sport:  binary.BigEndian.Uint16(data[4:6]),
		dport:  binary.BigEndian.Uint16(data[6:8]),
		uid:    binary.LittleEndian.Uint32(data[64:68]),
	}
	if family == unix.AF_INET {
		entry.srcIP = append(net.IP(nil), data[8:12]...)
		entry.dstIP = append(net.IP(nil), data[24:28]...)
	} else {
		src16 := make(net.IP, net.IPv6len)
		copy(src16, data[8:24])
		if v4 := src16.To4(); v4 != nil {
			entry.srcIP = v4
		} else {
			entry.srcIP = src16
		}
		dst16 := make(net.IP, net.IPv6len)
		copy(dst16, data[24:40])
		if v4 := dst16.To4(); v4 != nil {
			entry.dstIP = v4
		} else {
			entry.dstIP = dst16
		}
	}
	return entry, true
}

// parseInetDiagMsg is retained as a convenience wrapper for unit tests.
func parseInetDiagMsg(data []byte) (uid uint32, sport uint16, dport uint16, ok bool) {
	entry, ok := parseInetDiagEntry(data)
	if !ok {
		return 0, 0, 0, false
	}
	return entry.uid, entry.sport, entry.dport, true
}
