package security

import (
	"bufio"
	"bytes"
	"encoding/hex"
	"fmt"
	"strings"
)

// ParseStaticKey parses an OpenVPN static key file content.
// Returns the raw key data (typically 256 bytes).
func ParseStaticKey(data []byte) ([]byte, error) {
	scanner := bufio.NewScanner(bytes.NewReader(data))
	var hexLines []string
	inKey := false

	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "-----BEGIN OpenVPN Static key V1-----" {
			inKey = true
			continue
		}
		if line == "-----END OpenVPN Static key V1-----" {
			inKey = false
			break
		}
		if inKey {
			if strings.HasPrefix(line, "#") {
				continue
			}
			hexLines = append(hexLines, line)
		}
	}

	if len(hexLines) == 0 {
		return nil, fmt.Errorf("no static key found")
	}

	rawHex := strings.Join(hexLines, "")
	return hex.DecodeString(rawHex)
}

// GetHMACKeys returns the write and read HMAC keys based on direction.
// rawKey is expected to be 256 bytes.
//
// OpenVPN static key layout (256 bytes):
//
//	[0-63]:   Cipher enc/dec key 1
//	[64-127]:  HMAC key 1 (Direction 0: Write, Direction 1: Read)
//	[128-191]: Cipher enc/dec key 2
//	[192-255]: HMAC key 2 (Direction 0: Read, Direction 1: Write)
func GetHMACKeys(rawKey []byte, direction string) (writeKey []byte, readKey []byte, err error) {
	if len(rawKey) < 256 {
		return nil, nil, fmt.Errorf("static key too short: %d bytes (expected 256)", len(rawKey))
	}

	key0 := rawKey[64:128]
	key1 := rawKey[192:256]

	switch direction {
	case "0", "":
		return key0, key1, nil
	case "1":
		return key1, key0, nil
	default:
		return nil, nil, fmt.Errorf("unsupported key direction: %s", direction)
	}
}

// GetCipherKeys returns the cipher encryption keys based on direction.
func GetCipherKeys(rawKey []byte, direction string) (encKey []byte, decKey []byte, err error) {
	if len(rawKey) < 256 {
		return nil, nil, fmt.Errorf("static key too short: %d bytes (expected 256)", len(rawKey))
	}

	key0 := rawKey[0:64]
	key1 := rawKey[128:192]

	switch direction {
	case "0", "":
		return key0, key1, nil
	case "1":
		return key1, key0, nil
	default:
		return nil, nil, fmt.Errorf("unsupported key direction: %s", direction)
	}
}
