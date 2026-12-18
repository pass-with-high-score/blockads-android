// Package data implements the OpenVPN data channel (encrypt/decrypt).
package data

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha1"
	"crypto/sha256"
	"crypto/sha512"
	"encoding/binary"
	"errors"
	"fmt"
	"hash"
	"strings"
	"time"

	"github.com/galang-rs/ovpn/internal/domain"
	"github.com/galang-rs/ovpn/internal/session"
	"github.com/galang-rs/ovpn/internal/worker"
	"github.com/galang-rs/ovpn/pkg/config"
)

var (
	ErrDecrypt     = errors.New("data: decryption failed")
	ErrUnsupported = errors.New("data: unsupported cipher/auth")
)

// Service is the data channel service.
type Service struct {
	// MuxerToData moves data packets from muxer to us.
	MuxerToData chan *domain.Packet

	// KeyReady receives the DataChannelKey when TLS completes.
	KeyReady chan *session.DataChannelKey

	// TUNToData moves raw IP packets from TUN to us (outbound).
	TUNToData <-chan []byte

	// DataToTUN moves decrypted IP packets from us to TUN (inbound).
	DataToTUN chan<- []byte

	// DataOrControlToMuxer is set during wiring.
	DataOrControlToMuxer *chan *domain.Packet
}

// StartWorkers starts the data channel workers.
func (svc *Service) StartWorkers(cfg *config.Config, wm *worker.Manager, sm *session.Manager) {
	ws := &dataWorkerState{
		logger:               cfg.Logger(),
		config:               cfg,
		muxerToData:          svc.MuxerToData,
		keyReady:             svc.KeyReady,
		tunToData:            svc.TUNToData,
		dataToTun:            svc.DataToTUN,
		dataOrControlToMuxer: *svc.DataOrControlToMuxer,
		session:              sm,
		workersManager:       wm,
	}
	wm.StartWorker(ws.decryptWorker)
	wm.StartWorker(ws.encryptWorker)
}

type dataWorkerState struct {
	logger               config.Logger
	config               *config.Config
	muxerToData          <-chan *domain.Packet
	keyReady             <-chan *session.DataChannelKey
	tunToData            <-chan []byte
	dataToTun            chan<- []byte
	dataOrControlToMuxer chan<- *domain.Packet
	session              *session.Manager
	workersManager       *worker.Manager

	encCipher dataCipher
	decCipher dataCipher
}

// dataCipher abstracts GCM vs CBC encryption.
type dataCipher interface {
	encrypt(plaintext []byte, packetID uint32) ([]byte, error)
	// decrypt authenticates and decrypts ciphertext. header is the 4-byte
	// P_DATA_V2 header (opcode/key-id + peer-id) or nil for P_DATA_V1.
	decrypt(ciphertext []byte, header []byte) ([]byte, error)
}

func (ws *dataWorkerState) decryptWorker() {
	workerName := "data: decryptWorker"
	defer func() {
		ws.workersManager.OnWorkerDone(workerName)
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("%s: waiting for key", workerName)

	// Wait for key
	var key *session.DataChannelKey
	select {
	case key = <-ws.keyReady:
		ws.logger.Debugf("%s: got key, initializing ciphers", workerName)
	case <-ws.workersManager.ShouldShutdown():
		return
	}

	cipher := ws.config.OpenVPNOptions().Cipher
	auth := ws.config.OpenVPNOptions().Auth

	var err error
	ws.decCipher, err = newDataCipher(cipher, auth, key.DecryptKey, key.DecryptIV, key.DecryptHMACKey)
	if err != nil {
		ws.logger.Errorf("%s: init cipher: %s", workerName, err)
		return
	}
	ws.encCipher, err = newDataCipher(cipher, auth, key.EncryptKey, key.EncryptIV, key.EncryptHMACKey)
	if err != nil {
		ws.logger.Errorf("%s: init cipher: %s", workerName, err)
		return
	}

	isGCM := strings.Contains(cipher, "GCM")

	// Start processing
	for {
		select {
		case packet := <-ws.muxerToData:
			var header []byte
			if packet.Opcode == domain.P_DATA_V2 {
				header = []byte{(byte(packet.Opcode) << 3) | (packet.KeyID & 0x07), packet.PeerID[0], packet.PeerID[1], packet.PeerID[2]}
			}
			plaintext, err := ws.decCipher.decrypt(packet.Payload, header)
			if err != nil {
				ws.logger.Warnf("%s: decrypt: %s", workerName, err)
				continue
			}
			// CBC carries the packet ID inside the encrypted payload; GCM carries
			// it on the wire before the tag, so only CBC needs it stripped here.
			if !isGCM {
				if len(plaintext) < 4 {
					ws.logger.Warnf("%s: decrypted too short", workerName)
					continue
				}
				plaintext = plaintext[4:]
			}

			// Check for OpenVPN ping (16-byte marker) AFTER decrypt
			if packet.IsPing() || isPingPayload(plaintext) {
				ws.logger.Debugf("%s: got ping", workerName)
				continue
			}

			// Strip compression byte if present
			opts := ws.config.OpenVPNOptions()
			if opts.Compress == config.CompressionStub || opts.Compress == config.CompressionEmpty {
				if len(plaintext) > 1 {
					plaintext = plaintext[1:]
				}
			}
			select {
			case ws.dataToTun <- plaintext:
			case <-ws.workersManager.ShouldShutdown():
				return
			}
		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

func (ws *dataWorkerState) encryptWorker() {
	workerName := "data: encryptWorker"
	defer func() {
		ws.workersManager.OnWorkerDone(workerName)
		ws.workersManager.StartShutdown()
	}()
	ws.logger.Debugf("%s: started", workerName)

	// Wait until decrypt worker has initialized ciphers
	for ws.encCipher == nil {
		select {
		case <-ws.workersManager.ShouldShutdown():
			return
		default:
			// small yield
			select {
			case <-ws.workersManager.ShouldShutdown():
				return
			case <-func() <-chan struct{} { ch := make(chan struct{}); close(ch); return ch }():
				// continue checking
			}
		}
	}

	pingTicker := time.NewTicker(3 * time.Second)
	defer pingTicker.Stop()

	for {
		select {
		case ipPacket := <-ws.tunToData:
			pid, err := ws.session.LocalDataPacketID()
			if err != nil {
				ws.logger.Errorf("%s: packet ID: %s", workerName, err)
				return
			}

			// Add compression stub if needed
			opts := ws.config.OpenVPNOptions()
			var payload []byte
			if opts.Compress == config.CompressionStub || opts.Compress == config.CompressionEmpty {
				payload = make([]byte, 1+len(ipPacket))
				payload[0] = 0xFA // No compression marker
				copy(payload[1:], ipPacket)
			} else {
				payload = ipPacket
			}

			ciphertext, err := ws.encCipher.encrypt(payload, uint32(pid))
			if err != nil {
				ws.logger.Warnf("%s: encrypt: %s", workerName, err)
				continue
			}
			ws.logger.Debugf("%s: encrypted %d bytes -> %d bytes (pid=%d)", workerName, len(ipPacket), len(ciphertext), pid)

			// Build DATA_V1 packet (matching server's format)
			packet := &domain.Packet{
				Opcode:  domain.P_DATA_V1,
				KeyID:   ws.session.CurrentKeyID(),
				Payload: ciphertext,
			}

			select {
			case ws.dataOrControlToMuxer <- packet:
			case <-ws.workersManager.ShouldShutdown():
				return
			}

		case <-pingTicker.C:
			// Send keepalive ping to keep VPN alive
			pid, err := ws.session.LocalDataPacketID()
			if err != nil {
				continue
			}
			ciphertext, err := ws.encCipher.encrypt(pingMarker, uint32(pid))
			if err != nil {
				continue
			}
			packet := &domain.Packet{
				Opcode:  domain.P_DATA_V1,
				KeyID:   ws.session.CurrentKeyID(),
				Payload: ciphertext,
			}
			select {
			case ws.dataOrControlToMuxer <- packet:
				ws.logger.Debugf("%s: sent keepalive ping", workerName)
			case <-ws.workersManager.ShouldShutdown():
				return
			}

		case <-ws.workersManager.ShouldShutdown():
			return
		}
	}
}

// isPingPayload checks if the decrypted payload matches the OpenVPN ping marker.
var pingMarker = []byte{0x2A, 0x18, 0x7B, 0xF3, 0x64, 0x1E, 0xB4, 0xCB, 0x07, 0xED, 0x2D, 0x0A, 0x98, 0x1F, 0xC7, 0x48}

func isPingPayload(data []byte) bool {
	if len(data) != 16 {
		return false
	}
	for i := 0; i < 16; i++ {
		if data[i] != pingMarker[i] {
			return false
		}
	}
	return true
}

// --- cipher implementations ---

func newDataCipher(cipherName, authName string, key, iv, hmacKey []byte) (dataCipher, error) {
	if strings.Contains(cipherName, "GCM") {
		return newGCMCipher(key, hmacKey)
	}
	if strings.Contains(cipherName, "CBC") {
		hashFn := getHashFunc(authName)
		return newCBCCipher(key, hmacKey, hashFn)
	}
	return nil, fmt.Errorf("%w: %s", ErrUnsupported, cipherName)
}

// gcmCipher implements AES-GCM using the OpenVPN AEAD wire format:
// nonce = packet-id(4) || implicit-IV(8), wire = packet-id(4) || tag(16) || ciphertext.
type gcmCipher struct {
	aead       cipher.AEAD
	implicitIV [8]byte
}

func newGCMCipher(key, hmacKey []byte) (*gcmCipher, error) {
	if len(hmacKey) < 8 {
		return nil, errors.New("gcm: hmac key too short for implicit IV")
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	c := &gcmCipher{aead: aead}
	copy(c.implicitIV[:], hmacKey[:8])
	return c, nil
}

func (c *gcmCipher) nonceFor(packetIDBytes []byte) []byte {
	nonce := make([]byte, 12)
	copy(nonce[:4], packetIDBytes)
	copy(nonce[4:], c.implicitIV[:])
	return nonce
}

func (c *gcmCipher) encrypt(plaintext []byte, packetID uint32) ([]byte, error) {
	pid := make([]byte, 4)
	binary.BigEndian.PutUint32(pid, packetID)
	nonce := c.nonceFor(pid)
	// P_DATA_V1: additional authenticated data is the 4-byte packet ID.
	sealed := c.aead.Seal(nil, nonce, plaintext, pid)
	tagSize := c.aead.Overhead()
	if len(sealed) < tagSize {
		return nil, ErrDecrypt
	}
	tag := sealed[len(sealed)-tagSize:]
	ciphertext := sealed[:len(sealed)-tagSize]
	out := make([]byte, 0, 4+tagSize+len(ciphertext))
	out = append(out, pid...)
	out = append(out, tag...)
	out = append(out, ciphertext...)
	return out, nil
}

func (c *gcmCipher) decrypt(ciphertext []byte, header []byte) ([]byte, error) {
	tagSize := c.aead.Overhead()
	if len(ciphertext) < 4+tagSize {
		return nil, ErrDecrypt
	}
	pid := ciphertext[:4]
	nonce := c.nonceFor(pid)
	tag := ciphertext[4 : 4+tagSize]
	data := ciphertext[4+tagSize:]
	combined := make([]byte, 0, len(data)+tagSize)
	combined = append(combined, data...)
	combined = append(combined, tag...)
	aad := pid
	if len(header) == 4 {
		aad = make([]byte, 0, 8)
		aad = append(aad, header...)
		aad = append(aad, pid...)
	}
	plaintext, err := c.aead.Open(nil, nonce, combined, aad)
	if err != nil {
		return nil, ErrDecrypt
	}
	return plaintext, nil
}

// cbcCipher implements AES-CBC encryption with HMAC.
type cbcCipher struct {
	block   cipher.Block
	hmacKey []byte
	hashFn  func() hash.Hash
}

func newCBCCipher(key, hmacKey []byte, hashFn func() hash.Hash) (*cbcCipher, error) {
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	return &cbcCipher{block: block, hmacKey: hmacKey, hashFn: hashFn}, nil
}

func (c *cbcCipher) encrypt(plaintext []byte, packetID uint32) ([]byte, error) {
	blockSize := c.block.BlockSize()

	// Prepend packet ID to plaintext (it's part of the encrypted data)
	pidBuf := make([]byte, 4)
	binary.BigEndian.PutUint32(pidBuf, packetID)
	plainWithPID := append(pidBuf, plaintext...)

	// PKCS7 padding
	padding := blockSize - len(plainWithPID)%blockSize
	padded := make([]byte, len(plainWithPID)+padding)
	copy(padded, plainWithPID)
	for i := len(plainWithPID); i < len(padded); i++ {
		padded[i] = byte(padding)
	}

	// Generate random IV
	iv := make([]byte, blockSize)
	if _, err := rand.Read(iv); err != nil {
		return nil, err
	}

	// Encrypt
	mode := cipher.NewCBCEncrypter(c.block, iv)
	encrypted := make([]byte, len(padded))
	mode.CryptBlocks(encrypted, padded)

	// Wire format: [HMAC] [IV] [encrypted]
	// HMAC is computed over: IV + ciphertext
	ivAndCiphertext := make([]byte, 0, blockSize+len(encrypted))
	ivAndCiphertext = append(ivAndCiphertext, iv...)
	ivAndCiphertext = append(ivAndCiphertext, encrypted...)

	mac := hmac.New(c.hashFn, c.hmacKey)
	mac.Write(ivAndCiphertext)
	sig := mac.Sum(nil)

	result := make([]byte, 0, len(sig)+len(ivAndCiphertext))
	result = append(result, sig...)
	result = append(result, ivAndCiphertext...)
	return result, nil
}

func (c *cbcCipher) decrypt(ciphertext []byte, _ []byte) ([]byte, error) {
	mac := hmac.New(c.hashFn, c.hmacKey)
	macSize := mac.Size()
	blockSize := c.block.BlockSize()

	// Wire format: [HMAC(macSize)] [IV(blockSize)] [encrypted]
	if len(ciphertext) < macSize+blockSize {
		return nil, ErrDecrypt
	}

	sig := ciphertext[:macSize]
	ivAndCiphertext := ciphertext[macSize:]

	// Verify HMAC over IV + ciphertext
	mac.Write(ivAndCiphertext)
	expectedSig := mac.Sum(nil)
	if !hmac.Equal(sig, expectedSig) {
		return nil, ErrDecrypt
	}

	// Parse: [IV(blockSize)] [encrypted]
	iv := ivAndCiphertext[:blockSize]
	encrypted := ivAndCiphertext[blockSize:]

	if len(encrypted) == 0 || len(encrypted)%blockSize != 0 {
		return nil, ErrDecrypt
	}

	// Decrypt
	mode := cipher.NewCBCDecrypter(c.block, iv)
	decrypted := make([]byte, len(encrypted))
	mode.CryptBlocks(decrypted, encrypted)

	// Remove PKCS7 padding
	if len(decrypted) == 0 {
		return nil, ErrDecrypt
	}
	padByte := int(decrypted[len(decrypted)-1])
	if padByte > blockSize || padByte == 0 {
		return nil, ErrDecrypt
	}
	return decrypted[:len(decrypted)-padByte], nil
}

func getHashFunc(name string) func() hash.Hash {
	switch strings.ToUpper(name) {
	case "SHA256":
		return sha256.New
	case "SHA384":
		return sha512.New384
	case "SHA512":
		return sha512.New
	default:
		return sha1.New
	}
}
