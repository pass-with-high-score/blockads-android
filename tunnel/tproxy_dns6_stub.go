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

func (t *TproxyDns6) Start(listenPort int, forwardAddr string) error {
	return errors.New("IPv6 TPROXY is only supported on Linux")
}

func (t *TproxyDns6) Stop() {}
