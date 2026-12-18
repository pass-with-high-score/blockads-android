package session

import "crypto/rand"

// KeySource contains the random material for key derivation (key_method 2).
type KeySource struct {
	PreMaster [48]byte
	Random1   [32]byte
	Random2   [32]byte
}

// NewKeySource creates a new KeySource with cryptographically random data.
func NewKeySource() (*KeySource, error) {
	ks := &KeySource{}
	if _, err := rand.Read(ks.PreMaster[:]); err != nil {
		return nil, err
	}
	if _, err := rand.Read(ks.Random1[:]); err != nil {
		return nil, err
	}
	if _, err := rand.Read(ks.Random2[:]); err != nil {
		return nil, err
	}
	return ks, nil
}
