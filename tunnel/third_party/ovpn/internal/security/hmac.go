// Package security implements OpenVPN security extensions (tls-auth, tls-crypt).
package security

import (
	"crypto/hmac"
	"crypto/sha1"
	"crypto/sha256"
	"crypto/sha512"
	"crypto/subtle"
	"errors"
	"hash"
	"strings"
)

var (
	// ErrInvalidHMAC indicates HMAC verification failure.
	ErrInvalidHMAC = errors.New("security: invalid HMAC")
)

// Context holds the keys for tls-auth or tls-crypt.
type Context struct {
	WriteHMACKey []byte
	ReadHMACKey  []byte
	EncKey       []byte // for tls-crypt
	Hash         func() hash.Hash
}

// GetHashFromName returns a hash constructor based on the OpenVPN auth name.
func GetHashFromName(name string) (func() hash.Hash, int) {
	switch strings.ToUpper(name) {
	case "SHA1":
		return sha1.New, 20
	case "SHA256":
		return sha256.New, 32
	case "SHA384":
		return sha512.New384, 48
	case "SHA512":
		return sha512.New, 64
	default:
		return sha1.New, 20
	}
}

// ComputeWriteHMAC computes the HMAC for a packet using the write key.
func (ctx *Context) ComputeWriteHMAC(data []byte, signatureSize int) []byte {
	if ctx.Hash == nil {
		return nil
	}
	h := hmac.New(ctx.Hash, ctx.WriteHMACKey)
	h.Write(data)
	sum := h.Sum(nil)
	if signatureSize > 0 && len(sum) > signatureSize {
		return sum[:signatureSize]
	}
	return sum
}

// VerifyReadHMAC verifies the HMAC of a packet using the read key.
func (ctx *Context) VerifyReadHMAC(data []byte, signature []byte) bool {
	if ctx.Hash == nil {
		return false
	}
	h := hmac.New(ctx.Hash, ctx.ReadHMACKey)
	h.Write(data)
	expected := h.Sum(nil)
	if len(signature) < len(expected) {
		expected = expected[:len(signature)]
	}
	return subtle.ConstantTimeCompare(expected, signature) == 1
}
