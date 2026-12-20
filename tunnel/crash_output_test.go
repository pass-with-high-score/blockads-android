package tunnel

import (
	"os"
	"path/filepath"
	"testing"
)

func TestSetCrashOutput(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "nested", "go_tunnel_crash.log")

	if err := SetCrashOutput(path); err != nil {
		t.Fatalf("SetCrashOutput(%q): %v", path, err)
	}
	t.Cleanup(func() { _ = SetCrashOutput("") })

	if _, err := os.Stat(path); err != nil {
		t.Fatalf("expected crash output file to exist: %v", err)
	}

	if err := SetCrashOutput(""); err != nil {
		t.Fatalf("SetCrashOutput(\"\"): %v", err)
	}
}
