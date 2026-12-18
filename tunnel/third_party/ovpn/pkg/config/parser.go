package config

import (
	"bufio"
	"bytes"
	"errors"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"strings"
)

// ReadConfigFile parses an .ovpn config file and returns OpenVPNOptions.
func ReadConfigFile(filePath string) (*OpenVPNOptions, error) {
	lines, err := getLinesFromFile(filePath)
	dir, _ := filepath.Split(filePath)
	if err != nil {
		return nil, err
	}
	return GetOptionsFromLines(lines, dir)
}

// GetOptionsFromLines parses all lines from a config file.
// Supports inline file inclusion for <ca>, <cert>, <key>, <auth-user-pass>,
// <tls-auth>, and <tls-crypt>.
func GetOptionsFromLines(lines []string, dir string) (*OpenVPNOptions, error) {
	opt := &OpenVPNOptions{
		Proto:    ProtoUDP,
		CA:       []byte{},
		Cert:     []byte{},
		Key:      []byte{},
		TLSAuth:  []byte{},
		TLSCrypt: []byte{},
		Compress: "", // no compression by default unless .ovpn has "compress"
	}

	tag := ""
	inlineBuf := new(bytes.Buffer)

	for lineno, l := range lines {
		l = strings.TrimSpace(l)
		if l == "" || strings.HasPrefix(l, "#") || strings.HasPrefix(l, ";") {
			continue
		}

		// inline certs
		if isClosingTag(l) {
			if err := parseInlineTag(opt, tag, inlineBuf); err != nil {
				return nil, err
			}
			tag = ""
			inlineBuf = new(bytes.Buffer)
			continue
		}
		if tag != "" {
			inlineBuf.Write([]byte(l))
			inlineBuf.Write([]byte("\n"))
			continue
		}
		if isOpeningTag(l) {
			if len(inlineBuf.Bytes()) != 0 {
				return opt, fmt.Errorf("%w: %s", ErrBadConfig, "tag not closed")
			}
			tag = parseTag(l)
			continue
		}

		// parse parts
		p := strings.Fields(l)
		if len(p) == 0 {
			continue
		}
		key, parts := p[0], p[1:]
		var err error
		opt, err = parseOption(opt, dir, key, parts, lineno)
		if err != nil {
			return nil, err
		}
	}
	return opt, nil
}

// --- option parsers ---

func parseOption(opt *OpenVPNOptions, dir, key string, p []string, lineno int) (*OpenVPNOptions, error) {
	switch key {
	case "proto":
		return parseProto(p, opt)
	case "remote":
		return parseRemote(p, opt)
	case "cipher":
		return parseCipher(p, opt)
	case "data-ciphers", "data-ciphers-fallback", "ncp-ciphers":
		return parseDataCiphers(p, opt)
	case "auth":
		return parseAuth(p, opt)
	case "compress":
		return parseCompress(p, opt)
	case "comp-lzo":
		return parseCompLZO(p, opt)
	case "proxy-obfs4":
		return parseProxyOBFS4(p, opt)
	case "tls-version-max":
		return parseTLSVerMax(p, opt)
	case "key-direction":
		return parseKeyDirection(p, opt)
	case "dev":
		return parseDev(p, opt)
	case "ca":
		return parseCA(p, opt, dir)
	case "cert":
		return parseCert(p, opt, dir)
	case "key":
		return parseKey(p, opt, dir)
	case "auth-user-pass":
		return parseAuthUser(p, opt, dir)
	case "tls-auth":
		return parseTLSAuth(p, opt, dir)
	case "tls-crypt":
		return parseTLSCrypt(p, opt, dir)
	case "client", "remote-random", "nobind", "tun-mtu", "mssfix", "ping",
		"ping-restart", "reneg-sec", "remote-cert-tls", "verb", "fast-io",
		"persist-key", "persist-tun", "resolv-retry", "pull", "tls-client",
		"auth-nocache", "verify-x509-name", "explicit-exit-notify", "route-nopull",
		"redirect-gateway", "route", "route-gateway", "topology", "dhcp-option",
		"block-outside-dns", "sndbuf", "rcvbuf", "mute", "status", "fragment",
		"tun-mtu-extra", "allow-compression", "setenv", "connect-retry",
		"connect-retry-max", "connect-timeout", "server-poll-timeout", "hand-window":
		return opt, nil // ignored options
	default:
		log.Printf("warn: unsupported key in line %d: %s\n", lineno, key)
		return opt, nil
	}
}

func parseProto(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) != 1 {
		return o, fmt.Errorf("%w: proto needs one arg", ErrBadConfig)
	}
	switch strings.ToLower(p[0]) {
	case "udp", "udp4", "udp6", "udp-client", "udp4-client", "udp6-client":
		o.Proto = ProtoUDP
	case "tcp", "tcp4", "tcp6", "tcp-client", "tcp4-client", "tcp6-client":
		o.Proto = ProtoTCP
	default:
		return o, fmt.Errorf("%w: bad proto: %s", ErrBadConfig, p[0])
	}
	return o, nil
}

func parseRemote(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) < 1 {
		return o, fmt.Errorf("%w: remote needs a host", ErrBadConfig)
	}
	o.Remote = p[0]
	o.Port = "1194"
	if len(p) >= 2 && p[1] != "" {
		o.Port = p[1]
	}
	if len(p) >= 3 && p[2] != "" {
		if _, err := parseProto(p[2:3], o); err != nil {
			log.Printf("warn: remote protocol %q ignored: %s\n", p[2], err)
		}
	}
	return o, nil
}

func parseCipher(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) != 1 {
		return o, fmt.Errorf("%w: cipher expects one arg", ErrBadConfig)
	}
	cipher := strings.ToUpper(p[0])
	if !hasElement(cipher, SupportedCiphers) {
		log.Printf("warn: unsupported cipher %q ignored\n", p[0])
		return o, nil
	}
	o.Cipher = cipher
	return o, nil
}

func parseDataCiphers(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) != 1 {
		return o, fmt.Errorf("%w: data-ciphers expects one arg", ErrBadConfig)
	}
	for _, candidate := range strings.FieldsFunc(p[0], func(r rune) bool { return r == ':' || r == ',' }) {
		cipher := strings.ToUpper(strings.TrimSpace(candidate))
		if hasElement(cipher, SupportedCiphers) {
			if o.Cipher == "" {
				o.Cipher = cipher
			}
			return o, nil
		}
	}
	return o, nil
}

func parseAuth(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) != 1 {
		return o, fmt.Errorf("%w: invalid auth entry", ErrBadConfig)
	}
	auth := strings.ToUpper(p[0])
	if !hasElement(auth, SupportedAuth) {
		log.Printf("warn: unsupported auth %q, using default\n", p[0])
		return o, nil
	}
	o.Auth = auth
	return o, nil
}

func parseCA(p []string, o *OpenVPNOptions, basedir string) (*OpenVPNOptions, error) {
	if len(p) != 1 {
		return o, fmt.Errorf("%w: ca expects a valid file", ErrBadConfig)
	}
	ca := toAbs(p[0], basedir)
	if !existsFile(ca) {
		return o, fmt.Errorf("%w: ca file not found: %s", ErrBadConfig, ca)
	}
	o.CAPath = ca
	return o, nil
}

func parseCert(p []string, o *OpenVPNOptions, basedir string) (*OpenVPNOptions, error) {
	if len(p) != 1 {
		return o, fmt.Errorf("%w: cert expects a valid file", ErrBadConfig)
	}
	cert := toAbs(p[0], basedir)
	if !existsFile(cert) {
		return o, fmt.Errorf("%w: cert file not found: %s", ErrBadConfig, cert)
	}
	o.CertPath = cert
	return o, nil
}

func parseKey(p []string, o *OpenVPNOptions, basedir string) (*OpenVPNOptions, error) {
	if len(p) != 1 {
		return o, fmt.Errorf("%w: key expects a valid file", ErrBadConfig)
	}
	key := toAbs(p[0], basedir)
	if !existsFile(key) {
		return o, fmt.Errorf("%w: key file not found: %s", ErrBadConfig, key)
	}
	o.KeyPath = key
	return o, nil
}

func parseAuthUser(p []string, o *OpenVPNOptions, basedir string) (*OpenVPNOptions, error) {
	if len(p) == 0 {
		// No file path — credentials set via WithAuthFile option or inline block
		return o, nil
	}
	if len(p) != 1 {
		return o, fmt.Errorf("%w: auth-user-pass expects zero or one arg", ErrBadConfig)
	}
	auth := toAbs(p[0], basedir)
	if !existsFile(auth) {
		// On Android the referenced credentials file is not available; the
		// user supplies credentials in the app instead.
		log.Printf("warn: auth-user-pass file not found: %s\n", auth)
		return o, nil
	}
	creds, err := getCredentialsFromFile(auth)
	if err != nil {
		log.Printf("warn: auth-user-pass file invalid: %s\n", err)
		return o, nil
	}
	o.Username, o.Password = creds[0], creds[1]
	return o, nil
}

func parseCompress(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) > 1 {
		return o, fmt.Errorf("%w: compress: only empty/stub supported", ErrBadConfig)
	}
	if len(p) == 0 {
		o.Compress = CompressionEmpty
		return o, nil
	}
	if p[0] == "stub" {
		o.Compress = CompressionStub
		return o, nil
	}
	return o, fmt.Errorf("%w: compress: only empty/stub supported", ErrBadConfig)
}

func parseCompLZO(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) < 1 || p[0] != "no" {
		return o, fmt.Errorf("%w: comp-lzo: compression not supported", ErrBadConfig)
	}
	o.Compress = CompressionLZONo
	return o, nil
}

func parseTLSVerMax(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) == 0 {
		o.TLSMaxVer = "1.3"
		return o, nil
	}
	o.TLSMaxVer = p[0]
	return o, nil
}

func parseProxyOBFS4(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) != 1 {
		return o, fmt.Errorf("%w: proxy-obfs4: need a configured proxy", ErrBadConfig)
	}
	o.ProxyOBFS4 = p[0]
	return o, nil
}

func parseKeyDirection(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) != 1 {
		return o, fmt.Errorf("%w: key-direction expects one argument", ErrBadConfig)
	}
	o.KeyDirection = p[0]
	return o, nil
}

func parseDev(p []string, o *OpenVPNOptions) (*OpenVPNOptions, error) {
	if len(p) >= 1 && p[0] != "tun" {
		log.Printf("warn: only 'dev tun' supported, got 'dev %s'\n", p[0])
	}
	return o, nil
}

func parseTLSAuth(p []string, o *OpenVPNOptions, basedir string) (*OpenVPNOptions, error) {
	if len(p) < 1 {
		return o, fmt.Errorf("%w: tls-auth expects at least one arg", ErrBadConfig)
	}
	path := toAbs(p[0], basedir)
	if !existsFile(path) {
		return o, fmt.Errorf("%w: tls-auth file not found: %s", ErrBadConfig, path)
	}
	o.TLSAuthPath = path
	if len(p) > 1 {
		o.KeyDirection = p[1]
	}
	return o, nil
}

func parseTLSCrypt(p []string, o *OpenVPNOptions, basedir string) (*OpenVPNOptions, error) {
	if len(p) < 1 {
		return o, fmt.Errorf("%w: tls-crypt expects at least one arg", ErrBadConfig)
	}
	path := toAbs(p[0], basedir)
	if !existsFile(path) {
		return o, fmt.Errorf("%w: tls-crypt file not found: %s", ErrBadConfig, path)
	}
	o.TLSCryptPath = path
	return o, nil
}

// --- inline tag parsing ---

func isOpeningTag(key string) bool {
	switch key {
	case "<ca>", "<cert>", "<key>", "<auth-user-pass>", "<tls-auth>", "<tls-crypt>":
		return true
	}
	return false
}

func isClosingTag(key string) bool {
	switch key {
	case "</ca>", "</cert>", "</key>", "</auth-user-pass>", "</tls-auth>", "</tls-crypt>":
		return true
	}
	return false
}

func parseTag(tag string) string {
	switch tag {
	case "<ca>", "</ca>":
		return "ca"
	case "<cert>", "</cert>":
		return "cert"
	case "<key>", "</key>":
		return "key"
	case "<auth-user-pass>", "</auth-user-pass>":
		return "auth-user-pass"
	case "<tls-auth>", "</tls-auth>":
		return "tls-auth"
	case "<tls-crypt>", "</tls-crypt>":
		return "tls-crypt"
	default:
		return ""
	}
}

func parseInlineTag(o *OpenVPNOptions, tag string, buf *bytes.Buffer) error {
	b := buf.Bytes()
	if len(b) == 0 {
		return fmt.Errorf("%w: empty inline tag: %s", ErrBadConfig, tag)
	}
	switch tag {
	case "ca":
		o.CA = b
	case "cert":
		o.Cert = b
	case "key":
		o.Key = b
	case "auth-user-pass":
		creds := strings.Split(string(b), "\n")
		var filtered []string
		for _, c := range creds {
			if t := strings.TrimSpace(c); t != "" {
				filtered = append(filtered, t)
			}
		}
		if len(filtered) >= 2 {
			o.Username, o.Password = filtered[0], filtered[1]
		}
	case "tls-auth":
		o.TLSAuth = b
	case "tls-crypt":
		o.TLSCrypt = b
	default:
		return fmt.Errorf("%w: unknown tag: %s", ErrBadConfig, tag)
	}
	return nil
}

// --- file utilities ---

func getLinesFromFile(path string) ([]string, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer f.Close()

	lines := make([]string, 0)
	scanner := bufio.NewScanner(f)
	for scanner.Scan() {
		lines = append(lines, scanner.Text())
	}
	return lines, scanner.Err()
}

func getCredentialsFromFile(path string) ([]string, error) {
	lines, err := getLinesFromFile(path)
	if err != nil {
		return nil, fmt.Errorf("%w: %s", ErrBadConfig, err)
	}
	var filtered []string
	for _, l := range lines {
		if t := strings.TrimSpace(l); t != "" {
			filtered = append(filtered, t)
		}
	}
	if len(filtered) != 2 {
		return nil, fmt.Errorf("%w: malformed credentials file", ErrBadConfig)
	}
	return filtered, nil
}

func existsFile(path string) bool {
	statbuf, err := os.Stat(path)
	return !errors.Is(err, os.ErrNotExist) && statbuf.Mode().IsRegular()
}

func toAbs(path, basedir string) string {
	if filepath.IsAbs(path) {
		return path
	}
	return filepath.Join(basedir, path)
}
