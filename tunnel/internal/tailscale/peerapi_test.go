package tailscale

import (
	"bytes"
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

type mockTaildropReceiver struct {
	called   bool
	fileName string
	tempPath string
	size     int64
}

func (m *mockTaildropReceiver) OnFileReceived(fileName string, tempPath string, size int64) bool {
	m.called = true
	m.fileName = fileName
	m.tempPath = tempPath
	m.size = size
	return true
}

func TestPeerAPITaildropPut(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "taildrop_test_*")
	if err != nil {
		t.Fatalf("MkdirTemp: %v", err)
	}
	defer os.RemoveAll(tempDir)

	mockRecv := &mockTaildropReceiver{}
	server := NewPeerAPIServer(41641, tempDir, mockRecv)

	// Test 1: Successful file upload
	testPayload := []byte("Hello Taildrop from Antigravity!")
	req := httptest.NewRequest(http.MethodPut, "/v0/put/test_doc%20file.txt", bytes.NewReader(testPayload))
	rec := httptest.NewRecorder()

	server.ServeHTTP(rec, req)

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 OK, got %d: %s", rec.Code, rec.Body.String())
	}

	if !mockRecv.called {
		t.Fatalf("expected receiver to be called")
	}
	if mockRecv.fileName != "test_doc file.txt" {
		t.Errorf("expected fileName 'test_doc file.txt', got %q", mockRecv.fileName)
	}
	if mockRecv.size != int64(len(testPayload)) {
		t.Errorf("expected size %d, got %d", len(testPayload), mockRecv.size)
	}

	// Verify temp file content on disk
	content, err := os.ReadFile(mockRecv.tempPath)
	if err != nil {
		t.Fatalf("ReadFile %s: %v", mockRecv.tempPath, err)
	}
	if !bytes.Equal(content, testPayload) {
		t.Errorf("content mismatch: got %q, want %q", content, testPayload)
	}

	// Test 2: Path traversal sanitization
	mockRecv.called = false
	req2 := httptest.NewRequest(http.MethodPut, "/v0/put/../../etc/passwd", bytes.NewReader([]byte("fake")))
	rec2 := httptest.NewRecorder()
	server.ServeHTTP(rec2, req2)

	if rec2.Code != http.StatusOK {
		t.Fatalf("expected 200 OK, got %d", rec2.Code)
	}
	if mockRecv.fileName != "passwd" {
		t.Errorf("expected sanitized fileName 'passwd', got %q", mockRecv.fileName)
	}
	if filepath.Dir(mockRecv.tempPath) != tempDir {
		t.Errorf("tempPath %s escaped tempDir %s", mockRecv.tempPath, tempDir)
	}

	// Test 3: Generic GET returns 200 OK
	req3 := httptest.NewRequest(http.MethodGet, "/v0/goroutines", nil)
	rec3 := httptest.NewRecorder()
	server.ServeHTTP(rec3, req3)

	if rec3.Code != http.StatusOK {
		t.Errorf("expected 200 OK on GET, got %d", rec3.Code)
	}
}

func TestPeerSupportsTaildrop(t *testing.T) {
	if peerSupportsTaildrop(nil) {
		t.Fatal("expected nil peer to return false")
	}
	if peerSupportsTaildrop(&Node{}) {
		t.Fatal("expected peer without Hostinfo to return false")
	}
	if peerSupportsTaildrop(&Node{Hostinfo: &Hostinfo{Services: []Service{{Proto: "peerapi4", Port: 0}}}}) {
		t.Fatal("expected port 0 to return false")
	}
	if peerSupportsTaildrop(&Node{Hostinfo: &Hostinfo{Services: []Service{{Proto: "ssh", Port: 22}}}}) {
		t.Fatal("expected non-peerapi service to return false")
	}
	if !peerSupportsTaildrop(&Node{Hostinfo: &Hostinfo{Services: []Service{{Proto: "peerapi4", Port: 41641}}}}) {
		t.Fatal("expected peerapi4 service to return true")
	}
	if !peerSupportsTaildrop(&Node{Hostinfo: &Hostinfo{Services: []Service{{Proto: "peerapi6", Port: 41642}}}}) {
		t.Fatal("expected peerapi6 service to return true")
	}
}

func TestSendTaildropValidationAndCancel(t *testing.T) {
	online := true
	m := &Manager{
		peersByID: map[int64]*Node{
			1: {
				ID:        1,
				Online:    &online,
				Addresses: []string{"100.81.240.85/32"},
				Hostinfo:  &Hostinfo{},
			},
			2: {
				ID:         2,
				Online:     &online,
				KeyExpired: true,
				Addresses:  []string{"100.81.240.86/32"},
				Hostinfo:   &Hostinfo{Services: []Service{{Proto: "peerapi4", Port: 41641}}},
			},
		},
		activeTransfers: make(map[string]context.CancelFunc),
	}

	err := m.SendTaildropFileWithProgress("t1", "1", "a.txt", "/nonexistent", nil)
	if err == nil || !strings.Contains(err.Error(), "does not support Taildrop") {
		t.Fatalf("expected unsupported error, got %v", err)
	}

	err = m.SendTaildropFileWithProgress("t2", "2", "a.txt", "/nonexistent", nil)
	if err == nil || !strings.Contains(err.Error(), "key has expired") {
		t.Fatalf("expected key expired error, got %v", err)
	}

	canceled := false
	m.registerTransferCancel("job-1", func() { canceled = true })
	if !m.CancelTaildropTransfer("job-1") {
		t.Fatal("expected CancelTaildropTransfer to return true")
	}
	if !canceled {
		t.Fatal("expected cancel func to be called")
	}
	if m.CancelTaildropTransfer("job-1") {
		t.Fatal("expected second cancel to return false")
	}
}

func TestProgressReader(t *testing.T) {
	data := bytes.Repeat([]byte("a"), 1024)
	var lastSent, lastTotal int64
	calls := 0
	pr := &progressReader{
		r:     bytes.NewReader(data),
		total: int64(len(data)),
		onProgress: func(sent, total int64) {
			calls++
			lastSent = sent
			lastTotal = total
		},
	}
	if _, err := io.ReadAll(pr); err != nil {
		t.Fatalf("ReadAll: %v", err)
	}
	if calls == 0 {
		t.Fatal("expected at least one progress callback")
	}
	if lastSent != int64(len(data)) || lastTotal != int64(len(data)) {
		t.Fatalf("expected (%d, %d), got (%d, %d)", len(data), len(data), lastSent, lastTotal)
	}
}
