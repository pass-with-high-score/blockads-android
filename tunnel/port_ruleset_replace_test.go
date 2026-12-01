package tunnel

import (
	"testing"

	"github.com/nqmgaming/blockads-tunnel/internal/config"
)

// portPolicy evaluates a live-flow match against the engine's active ruleset.
func portPolicy(t *testing.T, e *Engine, uid, port int, network string) string {
	t.Helper()
	m := e.rulesetMatcher.Load()
	if m == nil {
		t.Fatal("no active ruleset matcher")
	}
	policy, _ := config.MatchRuleContext(m, config.MatchContext{
		DstPort: port,
		Network: network,
		UID:     uid,
		DSCP:    -1,
		InType:  "TUN",
	})
	return policy
}

const portRulesetBase = "[filter_local]\nFINAL,DIRECT\n"

// Applying a new port ruleset must replace the previous one, so an edited or
// deleted rule stops applying without restarting the tunnel.
func TestPortRulesetApplyReplacesRemovedRules(t *testing.T) {
	e := NewEngine()

	apply := func(portRules string) {
		t.Helper()
		if _, err := e.SetRulesetConfig(portRules + portRulesetBase); err != nil {
			t.Fatalf("SetRulesetConfig: %v", err)
		}
	}

	apply("[filter_local]\nAND,((UID,10500),(DST-PORT,22),(NETWORK,TCP)),REJECT-DROP\n")
	if got := portPolicy(t, e, 10500, 22, "TCP"); got != config.PolicyRejectDrop {
		t.Fatalf("initial rule blocked=%q, want REJECT-DROP", got)
	}

	// The rule now covers 2222 only.
	apply("[filter_local]\nAND,((UID,10500),(DST-PORT,2222),(NETWORK,TCP)),REJECT-DROP\n")
	if got := portPolicy(t, e, 10500, 22, "TCP"); got == config.PolicyRejectDrop {
		t.Fatalf("removed port 22 still blocked: %q", got)
	}
	if got := portPolicy(t, e, 10500, 2222, "TCP"); got != config.PolicyRejectDrop {
		t.Fatalf("new port 2222 blocked=%q, want REJECT-DROP", got)
	}

	// Deleting every port rule leaves the profile rules alone.
	apply("")
	if got := portPolicy(t, e, 10500, 2222, "TCP"); got == config.PolicyRejectDrop {
		t.Fatalf("deleted rule still blocked port 2222: %q", got)
	}
}

// The old adapter appended port rules, which the engine never clears. A full
// re-apply must drop those stale appends instead of layering on top of them.
func TestPortRulesetApplyDropsPreviouslyAppendedRules(t *testing.T) {
	e := NewEngine()
	if _, err := e.SetRulesetConfig(portRulesetBase); err != nil {
		t.Fatalf("SetRulesetConfig: %v", err)
	}
	if _, err := e.AppendRemoteFilterRules(
		"port-firewall",
		"AND,((UID,10500),(DST-PORT,22),(NETWORK,TCP)),REJECT-DROP",
	); err != nil {
		t.Fatalf("AppendRemoteFilterRules: %v", err)
	}
	if got := portPolicy(t, e, 10500, 22, "TCP"); got != config.PolicyRejectDrop {
		t.Fatalf("appended rule blocked=%q, want REJECT-DROP", got)
	}

	if _, err := e.SetRulesetConfig(
		"[filter_local]\nAND,((UID,10500),(DST-PORT,8080),(NETWORK,TCP)),REJECT-DROP\n" + portRulesetBase,
	); err != nil {
		t.Fatalf("SetRulesetConfig: %v", err)
	}

	if got := portPolicy(t, e, 10500, 22, "TCP"); got == config.PolicyRejectDrop {
		t.Fatalf("stale appended rule still blocks port 22: %q", got)
	}
	if got := portPolicy(t, e, 10500, 8080, "TCP"); got != config.PolicyRejectDrop {
		t.Fatalf("replacement rule blocked=%q, want REJECT-DROP", got)
	}
}
