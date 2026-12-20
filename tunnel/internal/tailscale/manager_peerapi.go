package tailscale

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

// SetTaildropReceiver registers the callback for incoming Taildrop files.
func (m *Manager) SetTaildropReceiver(rcv TaildropReceiver) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.taildropReceiver = rcv
	if m.peerAPIServer != nil {
		m.peerAPIServer.SetReceiver(rcv)
	}
}

// SetTaildropTempDir sets the directory where incoming files are temporarily staged.
func (m *Manager) SetTaildropTempDir(dir string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.taildropDir = dir
	if m.peerAPIServer != nil {
		m.peerAPIServer.SetTempDir(dir)
	}
}

// PeerAPIPort returns the active port of the PeerAPI server.
func (m *Manager) PeerAPIPort() uint16 {
	m.mu.RLock()
	defer m.mu.RUnlock()
	if m.peerAPIServer != nil {
		return m.peerAPIServer.Port()
	}
	return 0
}

// startPeerAPILocked starts the PeerAPI server on the DataPlane if not already running.
func (m *Manager) startPeerAPILocked() {
	if m.dataPlane == nil {
		return
	}
	if m.peerAPIServer == nil {
		m.peerAPIServer = NewPeerAPIServer(DefaultPeerAPIPort, m.taildropDir, m.taildropReceiver)
	}
	if err := m.peerAPIServer.Start(m.dataPlane); err != nil {
		logf("[Tailscale/PeerAPI] start failed: %v", err)
	}
}

// stopPeerAPILocked stops the PeerAPI server.
func (m *Manager) stopPeerAPILocked() {
	if m.peerAPIServer != nil {
		m.peerAPIServer.Stop()
	}
}

// peerSupportsTaildrop reports whether a peer advertises a PeerAPI endpoint (peerapi4 or peerapi6).
func peerSupportsTaildrop(p *Node) bool {
	if p == nil || p.Hostinfo == nil {
		return false
	}
	for _, svc := range p.Hostinfo.Services {
		if (svc.Proto == "peerapi4" || svc.Proto == "peerapi6") && svc.Port > 0 {
			return true
		}
	}
	return false
}

func peerAPIPortForProto(p *Node, protoName string) uint16 {
	if p == nil || p.Hostinfo == nil {
		return 0
	}
	for _, svc := range p.Hostinfo.Services {
		if svc.Proto == protoName && svc.Port > 0 {
			return svc.Port
		}
	}
	return 0
}

type progressReader struct {
	r          io.Reader
	total      int64
	sent       int64
	lastReport time.Time
	onProgress func(bytesSent, totalBytes int64)
}

func (pr *progressReader) Read(p []byte) (int, error) {
	n, err := pr.r.Read(p)
	if n > 0 {
		pr.sent += int64(n)
		now := time.Now()
		if pr.onProgress != nil && (pr.lastReport.IsZero() || now.Sub(pr.lastReport) >= 200*time.Millisecond || (pr.total > 0 && pr.sent >= pr.total)) {
			pr.lastReport = now
			pr.onProgress(pr.sent, pr.total)
		}
	}
	if err == io.EOF && pr.onProgress != nil {
		pr.lastReport = time.Now()
		pr.onProgress(pr.sent, pr.total)
	}
	return n, err
}

func (m *Manager) registerTransferCancel(transferID string, cancel context.CancelFunc) {
	if transferID == "" {
		return
	}
	m.activeTransfersMu.Lock()
	if m.activeTransfers == nil {
		m.activeTransfers = make(map[string]context.CancelFunc)
	}
	m.activeTransfers[transferID] = cancel
	m.activeTransfersMu.Unlock()
}

func (m *Manager) unregisterTransferCancel(transferID string) {
	if transferID == "" {
		return
	}
	m.activeTransfersMu.Lock()
	delete(m.activeTransfers, transferID)
	m.activeTransfersMu.Unlock()
}

func (m *Manager) cancelAllTransfers() {
	m.activeTransfersMu.Lock()
	cancels := make([]context.CancelFunc, 0, len(m.activeTransfers))
	for id, fn := range m.activeTransfers {
		cancels = append(cancels, fn)
		delete(m.activeTransfers, id)
	}
	m.activeTransfersMu.Unlock()
	for _, fn := range cancels {
		fn()
	}
}

// CancelTaildropTransfer cancels an active outgoing Taildrop transfer by ID.
func (m *Manager) CancelTaildropTransfer(transferID string) bool {
	if transferID == "" {
		return false
	}
	m.activeTransfersMu.Lock()
	fn, ok := m.activeTransfers[transferID]
	if ok {
		delete(m.activeTransfers, transferID)
	}
	m.activeTransfersMu.Unlock()
	if ok && fn != nil {
		fn()
		return true
	}
	return false
}

// SendTaildropFile sends a local file to a peer's PeerAPI Taildrop endpoint over the Tailscale netstack.
func (m *Manager) SendTaildropFile(target string, fileName string, filePath string) error {
	return m.SendTaildropFileWithProgress("", target, fileName, filePath, nil)
}

// SendTaildropFileWithProgress sends a local file to a peer's PeerAPI Taildrop endpoint
// with optional progress reporting and cancellation support via transferID.
func (m *Manager) SendTaildropFileWithProgress(transferID string, target string, fileName string, filePath string, onProgress func(int64, int64)) error {
	m.mu.RLock()
	dp := m.dataPlane
	var targetPeer *Node

	cleanTarget := strings.TrimSpace(target)
	if idx := strings.Index(cleanTarget, "/"); idx != -1 {
		cleanTarget = cleanTarget[:idx]
	}

	if id, err := strconv.ParseInt(cleanTarget, 10, 64); err == nil {
		targetPeer = m.peersByID[id]
	}
	if targetPeer == nil {
		if ip := net.ParseIP(cleanTarget); ip != nil {
			targetPeer = m.matchPeerLocked(ip)
		}
	}
	selfNode := m.status.SelfNode
	m.mu.RUnlock()

	if targetPeer == nil {
		return fmt.Errorf("peer %s not found", target)
	}
	if selfNode != nil && targetPeer.ID == selfNode.ID {
		return errors.New("cannot send file to self device")
	}
	if targetPeer.Online != nil && !*targetPeer.Online {
		return errors.New("peer is offline")
	}
	if targetPeer.KeyExpired {
		return errors.New("peer key has expired")
	}
	if !peerSupportsTaildrop(targetPeer) {
		return errors.New("peer does not support Taildrop")
	}
	if dp == nil {
		return errors.New("dataplane not ready")
	}

	var ipv4, ipv6 net.IP
	for _, cidr := range targetPeer.Addresses {
		ip, _, err := net.ParseCIDR(cidr)
		if err != nil {
			ip = net.ParseIP(cidr)
		}
		if ip == nil {
			continue
		}
		if v4 := ip.To4(); v4 != nil && ipv4 == nil {
			ipv4 = v4
		} else if ipv6 == nil {
			ipv6 = ip
		}
	}

	var dstIP net.IP
	var peerPort uint16
	if ipv4 != nil {
		if p := peerAPIPortForProto(targetPeer, "peerapi4"); p > 0 {
			dstIP = ipv4
			peerPort = p
		}
	}
	if dstIP == nil && ipv6 != nil {
		if p := peerAPIPortForProto(targetPeer, "peerapi6"); p > 0 {
			dstIP = ipv6
			peerPort = p
		}
	}
	if dstIP == nil || peerPort == 0 {
		return errors.New("peer does not support Taildrop")
	}

	f, err := os.Open(filePath)
	if err != nil {
		return fmt.Errorf("open file: %w", err)
	}
	defer f.Close()

	stat, err := f.Stat()
	if err != nil {
		return fmt.Errorf("stat file: %w", err)
	}

	cleanName := filepath.Base(strings.TrimSpace(fileName))
	if cleanName == "" || cleanName == "." || cleanName == "/" {
		cleanName = filepath.Base(filePath)
	}

	endpoint := fmt.Sprintf("http://%s/v0/put/%s", net.JoinHostPort(dstIP.String(), strconv.Itoa(int(peerPort))), url.PathEscape(cleanName))
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Minute)
	m.registerTransferCancel(transferID, cancel)
	defer func() {
		cancel()
		m.unregisterTransferCancel(transferID)
	}()

	var body io.Reader = f
	if onProgress != nil {
		body = &progressReader{
			r:          f,
			total:      stat.Size(),
			onProgress: onProgress,
		}
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodPut, endpoint, body)
	if err != nil {
		return fmt.Errorf("create request: %w", err)
	}
	req.ContentLength = stat.Size()

	client := &http.Client{
		Transport: &http.Transport{
			DialContext: func(dialCtx context.Context, _, _ string) (net.Conn, error) {
				return dp.DialTCP(dialCtx, dstIP, int(peerPort), targetPeer)
			},
			ResponseHeaderTimeout: 30 * time.Second,
		},
	}

	resp, err := client.Do(req)
	if err != nil {
		return fmt.Errorf("send file: %w", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		respBody, _ := io.ReadAll(io.LimitReader(resp.Body, 512))
		return fmt.Errorf("peer rejected file (%d): %s", resp.StatusCode, strings.TrimSpace(string(respBody)))
	}

	logf("[Tailscale/PeerAPI] Sent Taildrop file %s (%d bytes) to %s:%d", cleanName, stat.Size(), dstIP, peerPort)
	return nil
}
