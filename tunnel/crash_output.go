package tunnel

import (
	"fmt"
	"os"
	"path/filepath"
	"runtime/debug"
)

// SetCrashOutput directs fatal Go runtime crash dumps (unrecovered panics,
// fatal errors, runtime aborts) to path so the app can report full goroutine
// stack traces on the next launch. Passing an empty path clears the output.
func SetCrashOutput(path string) error {
	if path == "" {
		return debug.SetCrashOutput(nil, debug.CrashOptions{})
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return fmt.Errorf("create crash output dir: %w", err)
	}
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return fmt.Errorf("open crash output file: %w", err)
	}
	defer f.Close()
	if err := debug.SetCrashOutput(f, debug.CrashOptions{}); err != nil {
		return fmt.Errorf("set crash output: %w", err)
	}
	return nil
}
