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
`

func portFirewallMatcher(t *testing.T) *Matcher {
	t.Helper()
	rules := ParseRuleSnippet(portFirewallRules)
	if len(rules) != 7 {
		t.Fatalf("parsed %d rules, want 7", len(rules))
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
