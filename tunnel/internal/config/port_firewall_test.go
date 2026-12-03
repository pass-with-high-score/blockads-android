package config

import (
	"net"
	"testing"
)

// These are the exact strings PortRuleCompiler emits on the Android side.
const portFirewallRules = `
[filter_local]
AND,((UID,10123),(DST-PORT,22),(NETWORK,TCP)),REJECT-DROP
AND,((UID,10123),(DST-PORT,22),(NETWORK,UDP)),REJECT-DROP
AND,((DST-PORT,137-139),(NETWORK,TCP)),REJECT-DROP
AND,((SRC-PORT,445),(NETWORK,TCP)),REJECT-DROP
AND,((UID,10124),(DST-PORT,443),(NETWORK,TCP)),PASS
AND,((UID,10124),(NETWORK,TCP)),REJECT-DROP
AND,((UID,10124),(NETWORK,UDP)),REJECT-DROP
AND,((UID,10500),(NETWORK,TCP)),REJECT-DROP
AND,((UID,10500),(NETWORK,UDP)),REJECT-DROP
`

func portFirewallMatcher(t *testing.T) *Matcher {
	t.Helper()
	rules := ParseRuleSnippet(portFirewallRules)
	if len(rules) != 9 {
		t.Fatalf("parsed %d rules, want 9", len(rules))
	}
	return NewMatcherFromRules(rules, PolicyDirect, nil, nil)
}

func TestPortFirewallBlocksBlockedPort(t *testing.T) {
	m := portFirewallMatcher(t)
	policy, matched := MatchRuleContext(m, MatchContext{
		DstIP: net.ParseIP("203.0.113.5"), DstPort: 22, Network: "TCP", UID: 10123, DSCP: -1, InType: "TUN",
	})
	if policy != PolicyRejectDrop {
		t.Fatalf("port 22 for blocked app -> %q (%s), want REJECT-DROP", policy, matched)
	}
}

func TestPortFirewallAllowsUnrelatedPort(t *testing.T) {
	m := portFirewallMatcher(t)
	policy, _ := MatchRuleContext(m, MatchContext{
		DstIP: net.ParseIP("203.0.113.5"), DstPort: 443, Network: "TCP", UID: 10123, DSCP: -1, InType: "TUN",
	})
	if policy != PolicyDirect {
		t.Fatalf("port 443 for blocked app -> %q, want DIRECT (port rule only)", policy)
	}
}

func TestPortFirewallGlobalRangeAndDirection(t *testing.T) {
	m := portFirewallMatcher(t)
	if policy, _ := MatchRuleContext(m, MatchContext{DstPort: 138, Network: "TCP", UID: 20000, DSCP: -1, InType: "TUN"}); policy != PolicyRejectDrop {
		t.Fatalf("NetBIOS range not blocked: %q", policy)
	}
	if policy, _ := MatchRuleContext(m, MatchContext{DstPort: 1, SrcPort: 445, Network: "TCP", UID: 20000, DSCP: -1, InType: "TUN"}); policy != PolicyRejectDrop {
		t.Fatalf("inbound source port 445 not blocked: %q", policy)
	}
}

// An app with no rules of its own must still be closed by the strict catch-all.
// A re-applied document must describe only the current rules, so a deleted or
// changed rule is gone from the matcher the tunnel evaluates.
func TestPortFirewallComposedDocumentReplacesRules(t *testing.T) {
	compose := func(portRules ...string) string {
		doc := "[filter_local]\n"
		for _, line := range portRules {
			doc += line + "\n"
		}
		return doc + "\n[filter_local]\nFINAL,DIRECT\n"
	}
	policyFor := func(content string, port int) string {
		cfg, err := ParseRuleset(content)
		if err != nil {
			t.Fatalf("ParseRuleset: %v", err)
		}
		policy, _ := MatchRuleContext(NewMatcher(cfg), MatchContext{
			DstPort: port, Network: "TCP", UID: 10500, DSCP: -1, InType: "TUN",
		})
		return policy
	}

	first := compose("AND,((UID,10500),(DST-PORT,22),(NETWORK,TCP)),REJECT-DROP")
	if got := policyFor(first, 22); got != PolicyRejectDrop {
		t.Fatalf("initial rule blocked=%q, want REJECT-DROP", got)
	}

	second := compose("AND,((UID,10500),(DST-PORT,8080),(NETWORK,TCP)),REJECT-DROP")
	if got := policyFor(second, 22); got == PolicyRejectDrop {
		t.Fatalf("replaced document still blocks port 22: %q", got)
	}
	if got := policyFor(second, 8080); got != PolicyRejectDrop {
		t.Fatalf("replacement rule blocked=%q, want REJECT-DROP", got)
	}
	if got := policyFor(compose(), 8080); got == PolicyRejectDrop {
		t.Fatalf("document without port rules still blocks 8080: %q", got)
	}
}

func TestPortFirewallDefaultDenyCoversUntouchedApps(t *testing.T) {
	m := portFirewallMatcher(t)
	for _, netName := range []string{"TCP", "UDP"} {
		for _, port := range []int{80, 443, 8080, 51820} {
			policy, _ := MatchRuleContext(m, MatchContext{DstPort: port, Network: netName, UID: 10500, DSCP: -1, InType: "TUN"})
			if policy != PolicyRejectDrop {
				t.Fatalf("%s/%d for an app without rules -> %q, want REJECT-DROP", netName, port, policy)
			}
		}
	}
	// A uid outside the governed set stays untouched, so trusted apps keep working.
	if policy, _ := MatchRuleContext(m, MatchContext{DstPort: 443, Network: "TCP", UID: 10001, DSCP: -1, InType: "TUN"}); policy != PolicyDirect {
		t.Fatalf("trusted uid was caught by default-deny: %q", policy)
	}
}

func TestPortFirewallStrictAllowsThenDenies(t *testing.T) {
	m := portFirewallMatcher(t)
	if policy, _ := MatchRuleContext(m, MatchContext{DstPort: 443, Network: "TCP", UID: 10124, DSCP: -1, InType: "TUN"}); policy != PolicyPass {
		t.Fatalf("explicit allow not honoured: %q", policy)
	}
	if policy, _ := MatchRuleContext(m, MatchContext{DstPort: 8080, Network: "TCP", UID: 10124, DSCP: -1, InType: "TUN"}); policy != PolicyRejectDrop {
		t.Fatalf("strict fallback did not close port 8080: %q", policy)
	}
	if policy, _ := MatchRuleContext(m, MatchContext{DstPort: 8080, Network: "TCP", UID: 99999, DSCP: -1, InType: "TUN"}); policy != PolicyDirect {
		t.Fatalf("strict rules leaked to an unlisted app: %q", policy)
	}
}
