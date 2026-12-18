package config

import (
	"errors"
	"fmt"
	"strings"
)

// Compression describes a Compression type.
type Compression string

const (
	CompressionStub  = Compression("stub")
	CompressionEmpty = Compression("empty")
	CompressionLZONo = Compression("lzo-no")
)

// Proto is the main vpn mode (TCP or UDP).
type Proto string

func (p Proto) String() string { return string(p) }

const (
	ProtoTCP = Proto("tcp")
	ProtoUDP = Proto("udp")
)

// ErrBadConfig is the error returned for invalid config files.
var ErrBadConfig = errors.New("openvpn: bad config")

// SupportedCiphers defines supported ciphers.
var SupportedCiphers = []string{
	"AES-128-CBC", "AES-192-CBC", "AES-256-CBC",
	"AES-128-GCM", "AES-192-GCM", "AES-256-GCM",
}

// SupportedAuth defines supported authentication methods.
var SupportedAuth = []string{
	"SHA1", "SHA256", "SHA384", "SHA512", "NONE",
}

// OpenVPNOptions contains all relevant openvpn configuration options.
type OpenVPNOptions struct {
	Remote       string
	Port         string
	Proto        Proto
	Username     string
	Password     string
	CAPath       string
	CertPath     string
	KeyPath      string
	CA           []byte
	Cert         []byte
	Key          []byte
	Cipher       string
	Auth         string
	TLSMaxVer    string
	TLSAuthPath  string
	TLSCryptPath string
	TLSAuth      []byte
	TLSCrypt     []byte
	Compress     Compression
	ProxyOBFS4   string
	KeyDirection string
}

// ShouldLoadCertsFromPath returns true when certs should be loaded from file paths.
func (o *OpenVPNOptions) ShouldLoadCertsFromPath() bool {
	return o.CertPath != "" && o.KeyPath != "" && o.CAPath != ""
}

// HasAuthInfo returns true if authentication info is available.
func (o *OpenVPNOptions) HasAuthInfo() bool {
	if o.CertPath != "" && o.KeyPath != "" && o.CAPath != "" {
		return true
	}
	if len(o.Cert) != 0 && len(o.Key) != 0 && len(o.CA) != 0 {
		return true
	}
	if o.Username != "" && o.Password != "" {
		return true
	}
	if len(o.TLSAuth) != 0 || len(o.TLSCrypt) != 0 {
		return true
	}
	return false
}

// clientOptions is the options line we pass to the OpenVPN server.
const clientOptions = "V4,dev-type tun,link-mtu 1549,tun-mtu 1500,proto %s,cipher %s,auth %s,keysize %s,key-method 2,tls-client"

// ServerOptionsString produces the comma-separated options string for the server.
func (o *OpenVPNOptions) ServerOptionsString() string {
	if o.Cipher == "" {
		return ""
	}
	cipherParts := strings.Split(o.Cipher, "-")
	keysize := ""
	if len(cipherParts) > 1 {
		keysize = cipherParts[1]
	}
	auth := o.Auth
	if auth == "" {
		auth = "SHA1"
	}
	proto := "UDPv4"
	if o.Proto == ProtoTCP {
		proto = "TCPv4_CLIENT"
	}
	s := fmt.Sprintf(clientOptions, proto, o.Cipher, auth, keysize)
	if o.Username != "" || o.Password != "" {
		s += ",auth-user-pass"
	}
	switch o.Compress {
	case CompressionStub:
		s += ",compress stub"
	case CompressionLZONo:
		s += ",lzo-comp no"
	case CompressionEmpty:
		s += ",compress"
	}
	return s
}

// hasElement checks if a string is present in a slice.
func hasElement(el string, arr []string) bool {
	for _, v := range arr {
		if v == el {
			return true
		}
	}
	return false
}
