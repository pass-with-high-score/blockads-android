//go:build !linux

package tunnel

import "errors"

// TproxyDns6 is only supported on Linux/Android.
type TproxyDns6 struct{}

func NewTproxyDns6() *TproxyDns6 {
	return &TproxyDns6{}
}

func (t *TproxyDns6) IsRunning() bool {
	return false
}

func (t *TproxyDns6) SetWhitelistUIDs(uidsCsv string) {}

func (t *TproxyDns6) SetUIDToken(tokenHex string) {}

func (t *TproxyDns6) Start(listenPort int, forwardAddr string) error {
	return errors.New("TPROXY is only supported on Linux")
}

func (t *TproxyDns6) StartDual(listenPort int, forwardAddr string, bypassAddr string, enableIpv4 bool) error {
	return errors.New("TPROXY is only supported on Linux")
}

func (t *TproxyDns6) StartDualWithUID(listenPort int, uidForwardAddr string, enableIpv4 bool) error {
	return errors.New("TPROXY is only supported on Linux")
}

func (t *TproxyDns6) Stop() {}
