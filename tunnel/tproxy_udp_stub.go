//go:build !linux

package tunnel

import "errors"

// TproxyUdpRelay is only supported on Linux/Android.
type TproxyUdpRelay struct{}

func NewTproxyUdpRelay() *TproxyUdpRelay {
	return &TproxyUdpRelay{}
}

func (r *TproxyUdpRelay) IsRunning() bool {
	return false
}

func (r *TproxyUdpRelay) SetWhitelistUIDs(uidsCsv string) {}

func (r *TproxyUdpRelay) StartDual(listenPort int, forwardAddr string, enableIpv4 bool) error {
	return errors.New("TPROXY UDP relay is only supported on Linux")
}

func (r *TproxyUdpRelay) Stop() {}
