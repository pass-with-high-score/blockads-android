package openvpn

import (
	"encoding/json"
	"fmt"
	"strings"

	ovpnconfig "github.com/galang-rs/ovpn/pkg/config"
)

// Config is the JSON payload passed from Android for an OpenVPN outbound.
type Config struct {
	Config        string `json:"config"`
	OpenVpnConfig string `json:"openVpnConfig"`
	Username      string `json:"username,omitempty"`
	Password      string `json:"password,omitempty"`
}

// FromJSON parses the OpenVPN outbound JSON payload.
func FromJSON(jsonStr string) (*Config, error) {
	var cfg Config
	if err := json.Unmarshal([]byte(jsonStr), &cfg); err != nil {
		return nil, fmt.Errorf("openvpn: invalid config JSON: %w", err)
	}
	if strings.TrimSpace(cfg.Config) == "" {
		cfg.Config = cfg.OpenVpnConfig
	}
	if strings.TrimSpace(cfg.Config) == "" {
		return nil, fmt.Errorf("openvpn: missing OpenVPN config")
	}
	return &cfg, nil
}

func parseOptions(cfg *Config) (*ovpnconfig.OpenVPNOptions, error) {
	text := strings.ReplaceAll(cfg.Config, "\r\n", "\n")
	opts, err := ovpnconfig.GetOptionsFromLines(strings.Split(text, "\n"), "")
	if err != nil {
		return nil, fmt.Errorf("openvpn: parse config: %w", err)
	}
	if opts.Remote == "" || opts.Port == "" {
		return nil, fmt.Errorf("openvpn: config has no remote host/port")
	}
	if opts.Cipher == "" {
		return nil, fmt.Errorf("openvpn: config has no supported cipher (add cipher or data-ciphers)")
	}
	if opts.Auth == "" {
		opts.Auth = "SHA1"
	}
	if cfg.Username != "" || cfg.Password != "" {
		opts.Username = cfg.Username
		opts.Password = cfg.Password
	}
	hasClientCert := len(opts.Cert) > 0 && len(opts.Key) > 0
	hasCreds := opts.Username != "" && opts.Password != ""
	if !hasClientCert && !hasCreds {
		return nil, fmt.Errorf("openvpn: config needs inline cert+key or username/password")
	}
	return opts, nil
}
