package tunnel

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/nqmgaming/blockads-tunnel/internal/trie"
)

func TestFilterSnapshotConcurrentSwapAndRecompile(t *testing.T) {
	dir := t.TempDir()
	adTrie := filepath.Join(dir, "ad.trie")
	adBloom := filepath.Join(dir, "ad.bloom")
	listPath := filepath.Join(dir, "list.txt")

	writeList := func(count int) {
		var b strings.Builder
		for i := 0; i < count; i++ {
			fmt.Fprintf(&b, "||ad%d.example.com^\n", i)
		}
		if err := os.WriteFile(listPath, []byte(b.String()), 0o600); err != nil {
			t.Fatalf("writeList: %v", err)
		}
		if _, err := trie.CompileFilterList(listPath, adTrie, adBloom); err != nil {
			t.Fatalf("CompileFilterList: %v", err)
		}
	}

	writeList(1000)
	e := NewEngine()
	e.SetTries(adTrie, "", adBloom, "")

	var stop atomic.Bool
	var wg sync.WaitGroup
	for r := 0; r < 4; r++ {
		wg.Add(1)
		go func(id int) {
			defer wg.Done()
			for i := 0; !stop.Load(); i++ {
				if snap := e.acquireFilters(); snap != nil {
					_ = snap.matchDomain(fmt.Sprintf("ad%d.example.com", (i*7+id)%1000))
					snap.release()
				}
			}
		}(r)
	}

	deadline := time.Now().Add(400 * time.Millisecond)
	for i := 0; time.Now().Before(deadline); i++ {
		if i%3 == 0 {
			writeList(200 + (i%2)*800)
		}
		e.SetTries(adTrie, "", adBloom, "")
		if i%5 == 0 {
			e.Stop()
			e.SetTries(adTrie, "", adBloom, "")
		}
	}
	stop.Store(true)
	wg.Wait()
	e.Stop()
}
