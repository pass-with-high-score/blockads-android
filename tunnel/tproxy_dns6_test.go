//go:build linux

package tunnel

import (
	"encoding/binary"
	"net"
	"testing"
	"unsafe"

	"golang.org/x/sys/unix"
)

func TestParseOrigDst6(t *testing.T) {
	ip := net.ParseIP("2001:4860:4860::8888").To16()
	if ip == nil {
		t.Fatal("failed to parse test IPv6")
	}

	rawAddr := make([]byte, 28)
	binary.LittleEndian.PutUint16(rawAddr[0:2], unix.AF_INET6)
	binary.BigEndian.PutUint16(rawAddr[2:4], 53)
	copy(rawAddr[8:24], ip)

	hdrLen := unix.CmsgLen(0)
	cmsg := make([]byte, unix.CmsgSpace(len(rawAddr)))
	hdr := (*unix.Cmsghdr)(unsafe.Pointer(&cmsg[0]))
	hdr.Level = unix.IPPROTO_IPV6
	hdr.Type = unix.IPV6_ORIGDSTADDR
	hdr.SetLen(unix.CmsgLen(len(rawAddr)))
	copy(cmsg[hdrLen:], rawAddr)

	got, err := parseOrigDst6(cmsg, "")
	if err != nil {
		t.Fatalf("parseOrigDst6 failed: %v", err)
	}
	if !got.IP.Equal(ip) {
		t.Fatalf("got IP %v, want %v", got.IP, ip)
	}
	if got.Port != 53 {
		t.Fatalf("got port %d, want 53", got.Port)
	}
}

func TestTproxyDns6Validation(t *testing.T) {
	relay := NewTproxyDns6()
	if relay.IsRunning() {
		t.Fatal("new relay should not be running")
	}
	if err := relay.Start(0, "127.0.0.1:15353"); err == nil {
		relay.Stop()
		t.Fatal("expected error for invalid port 0")
	}
	if err := relay.Start(15355, ""); err == nil {
		relay.Stop()
		t.Fatal("expected error for empty forwardAddr")
	}
	relay.Stop()
}
