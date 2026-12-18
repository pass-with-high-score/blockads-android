package session

import (
	"crypto/hmac"
	"crypto/md5"
	"crypto/sha1"
	"errors"
	"hash"
	"strings"
)

// ErrDataChannelKey is a generic error for data channel key issues.
var ErrDataChannelKey = errors.New("data channel key error")

// keySlot is a 64-byte key slot from the PRF expansion.
type keySlot [64]byte

// DataChannelKey holds the derived encryption keys for the data channel.
type DataChannelKey struct {
	localKey  *KeySource
	remoteKey *KeySource

	// Derived keys (populated after DeriveKeys)
	EncryptKey     []byte
	EncryptIV      []byte
	EncryptHMACKey []byte
	DecryptKey     []byte
	DecryptIV      []byte
	DecryptHMACKey []byte
}

// AddLocalKey stores the local key source.
func (k *DataChannelKey) AddLocalKey(ks *KeySource) {
	k.localKey = ks
}

// AddRemoteKey stores the remote key source.
func (k *DataChannelKey) AddRemoteKey(ks *KeySource) {
	k.remoteKey = ks
}

// LocalKey returns the local key source.
func (k *DataChannelKey) LocalKey() *KeySource {
	return k.localKey
}

// DeriveKeys derives the encryption keys using the OpenVPN two-step
// TLS 1.0 PRF (RFC 2246, Section 5).
//
// Step 1: master = prf(PreMaster, "OpenVPN master secret", localR1, remoteR1, 48)
// Step 2: keys   = prf(master, "OpenVPN key expansion", localR2, remoteR2, localSID, remoteSID, 256)
func (k *DataChannelKey) DeriveKeys(cipher, auth string, localSID, remoteSID []byte) error {
	if k.localKey == nil || k.remoteKey == nil {
		return errors.New("data channel key: missing key sources")
	}

	// Step 1: derive master secret
	master := prfOpenVPN(
		k.localKey.PreMaster[:],
		[]byte("OpenVPN master secret"),
		k.localKey.Random1[:],
		k.remoteKey.Random1[:],
		nil, nil,
		48,
	)

	// Step 2: derive key material (256 bytes = 4 x 64-byte key slots)
	keys := prfOpenVPN(
		master,
		[]byte("OpenVPN key expansion"),
		k.localKey.Random2[:],
		k.remoteKey.Random2[:],
		localSID, remoteSID,
		256,
	)

	// Split into 4 key slots of 64 bytes each
	var keyLocal, hmacLocal, keyRemote, hmacRemote keySlot
	copy(keyLocal[:], keys[0:64])
	copy(hmacLocal[:], keys[64:128])
	copy(keyRemote[:], keys[128:192])
	copy(hmacRemote[:], keys[192:256])

	// Key sizes based on cipher
	keyLen := cipherKeyLen(cipher)
	hmacLen := authKeyLen(auth)

	// Client encrypt = local key slot (first keyLen bytes)
	// Client HMAC    = local HMAC slot (first hmacLen bytes)
	// Client decrypt = remote key slot (first keyLen bytes)
	// Client HMAC    = remote HMAC slot (first hmacLen bytes)
	k.EncryptKey = keyLocal[:keyLen]
	k.EncryptHMACKey = hmacLocal[:hmacLen]
	k.EncryptIV = nil // CBC uses random IV per packet, not from key material
	k.DecryptKey = keyRemote[:keyLen]
	k.DecryptHMACKey = hmacRemote[:hmacLen]
	k.DecryptIV = nil

	return nil
}

// prfOpenVPN implements the OpenVPN PRF using TLS 1.0 PRF (RFC 2246 Section 5).
func prfOpenVPN(secret, label, clientSeed, serverSeed, clientSid, serverSid []byte, olen int) []byte {
	seed := append(clientSeed, serverSeed...)
	if len(clientSid) != 0 {
		seed = append(seed, clientSid...)
	}
	if len(serverSid) != 0 {
		seed = append(seed, serverSid...)
	}
	result := make([]byte, olen)
	return prf10(result, secret, label, seed)
}

// prf10 implements the TLS 1.0 pseudo-random function, as defined in RFC 2246, Section 5.
// Taken from Go standard library crypto/tls/prf.go.
func prf10(result, secret, label, seed []byte) []byte {
	hashSHA1 := sha1.New
	hashMD5 := md5.New

	labelAndSeed := make([]byte, len(label)+len(seed))
	copy(labelAndSeed, label)
	copy(labelAndSeed[len(label):], seed)

	s1, s2 := splitPreMasterSecret(secret)
	pHash(result, s1, labelAndSeed, hashMD5)
	result2 := make([]byte, len(result))
	pHash(result2, s2, labelAndSeed, hashSHA1)
	for i, b := range result2 {
		result[i] ^= b
	}
	return result
}

// splitPreMasterSecret splits a premaster secret in two as specified in RFC 4346, Section 5.
func splitPreMasterSecret(secret []byte) (s1, s2 []byte) {
	s1 = secret[0 : (len(secret)+1)/2]
	s2 = secret[len(secret)/2:]
	return
}

// pHash implements the P_hash function, as defined in RFC 4346, Section 5.
func pHash(result, secret, seed []byte, hashFn func() hash.Hash) {
	h := hmac.New(hashFn, secret)
	h.Write(seed)
	a := h.Sum(nil)
	j := 0
	for j < len(result) {
		h.Reset()
		h.Write(a)
		h.Write(seed)
		b := h.Sum(nil)
		copy(result[j:], b)
		j += len(b)
		h.Reset()
		h.Write(a)
		a = h.Sum(nil)
	}
}

func cipherKeyLen(cipher string) int {
	switch {
	case strings.Contains(cipher, "128"):
		return 16
	case strings.Contains(cipher, "192"):
		return 24
	case strings.Contains(cipher, "256"):
		return 32
	default:
		return 32
	}
}

func authKeyLen(auth string) int {
	switch auth {
	case "SHA1":
		return 20
	case "SHA256":
		return 32
	case "SHA384":
		return 48
	case "SHA512":
		return 64
	default:
		return 20
	}
}
