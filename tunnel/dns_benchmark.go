package tunnel

import (
	"time"

	"github.com/nqmgaming/blockads-tunnel/internal/dns"
)

// ProbeDNSLatency returns one cold lookup in milliseconds, -1 for failure, -2 for timeout,
// or -3 for connection refused.
// BlockAds excludes its own UID from the VPN; no active Engine is required.
func ProbeDNSLatency(protocol, primary, endpoint, relay string) int64 {
	return dns.Benchmark(protocol, primary, endpoint, relay, 2*time.Second)
}
