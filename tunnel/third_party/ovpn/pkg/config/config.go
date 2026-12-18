package config

import (
	"log"
	"net"
	"strings"
)

// Config contains options to initialize the OpenVPN tunnel.
type Config struct {
	openvpnOptions *OpenVPNOptions
	logger         Logger
}

// Logger interface used by the VPN stack.
type Logger interface {
	Debugf(format string, args ...any)
	Infof(format string, args ...any)
	Warnf(format string, args ...any)
	Errorf(format string, args ...any)
}

// stdLogger wraps Go's stdlib log as the default Logger.
type stdLogger struct{}

func (l *stdLogger) Debugf(format string, args ...any) { log.Printf("[DEBUG] "+format, args...) }
func (l *stdLogger) Infof(format string, args ...any)  { log.Printf("[INFO]  "+format, args...) }
func (l *stdLogger) Warnf(format string, args ...any)  { log.Printf("[WARN]  "+format, args...) }
func (l *stdLogger) Errorf(format string, args ...any) { log.Printf("[ERROR] "+format, args...) }

// NewConfig returns a Config ready to initialize a VPN tunnel.
func NewConfig(options ...Option) *Config {
	cfg := &Config{
		openvpnOptions: &OpenVPNOptions{},
		logger:         &stdLogger{},
	}
	for _, opt := range options {
		opt(cfg)
	}
	return cfg
}

// Option is a functional option for Config.
type Option func(config *Config)

// WithLogger configures a custom Logger.
func WithLogger(logger Logger) Option {
	return func(config *Config) {
		config.logger = logger
	}
}

// WithConfigFile configures OpenVPNOptions parsed from the given .ovpn file.
func WithConfigFile(configPath string) Option {
	return func(config *Config) {
		openvpnOpts, err := ReadConfigFile(configPath)
		if err != nil {
			panic("cannot parse config file: " + err.Error())
		}
		if !openvpnOpts.HasAuthInfo() {
			panic("missing auth info in config file")
		}
		config.openvpnOptions = openvpnOpts
	}
}

// WithAuthFile loads username/password from an external file.
// Used when .ovpn has "auth-user-pass" without a file path.
func WithAuthFile(authPath string) Option {
	return func(config *Config) {
		lines, err := getLinesFromFile(authPath)
		if err != nil {
			panic("cannot read auth file: " + err.Error())
		}
		var filtered []string
		for _, l := range lines {
			l = strings.TrimSpace(l)
			if l != "" {
				filtered = append(filtered, l)
			}
		}
		if len(filtered) >= 2 {
			config.openvpnOptions.Username = filtered[0]
			config.openvpnOptions.Password = filtered[1]
		}
	}
}

// WithOpenVPNOptions configures the passed OpenVPN options directly.
func WithOpenVPNOptions(openvpnOptions *OpenVPNOptions) Option {
	return func(config *Config) {
		config.openvpnOptions = openvpnOptions
	}
}

// Logger returns the configured logger.
func (c *Config) Logger() Logger { return c.logger }

// OpenVPNOptions returns the configured options.
func (c *Config) OpenVPNOptions() *OpenVPNOptions { return c.openvpnOptions }

// Remote has info about the OpenVPN remote.
type Remote struct {
	IPAddr   string
	Endpoint string
	Protocol string
}

// Remote returns the OpenVPN remote endpoint info.
func (c *Config) Remote() *Remote {
	return &Remote{
		IPAddr:   c.openvpnOptions.Remote,
		Endpoint: net.JoinHostPort(c.openvpnOptions.Remote, c.openvpnOptions.Port),
		Protocol: c.openvpnOptions.Proto.String(),
	}
}
