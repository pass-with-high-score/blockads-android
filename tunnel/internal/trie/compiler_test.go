package trie

import (
	"net"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestParseDomainLine(t *testing.T) {
	cases := []struct {
		line, want string
	}{
		// Adblock-style network rules
		{"||ads.example.com^", "ads.example.com"},
		{"||Ads.Example.COM^", "ads.example.com"},
		{"||ads.example.com", "ads.example.com"},
		{"||ads.example.com^|", "ads.example.com"},
		{"||ads.example.com/path", ""},
		{"||ads.example.com^?x", ""},
		{"||*.example.com^", "example.com"},
		{"||ads.example.com^$important", "ads.example.com"},
		{"||ads.example.com^$all", "ads.example.com"},
		// Scoped rules with $domain= or $third-party are rejected to prevent overblocking at DNS level
		{"||ads.example.com^$third-party", ""},
		{"||ads.example.com^$domain=foo.com", ""},
		{"||ads.example.com$third-party", ""},
		{"@@||ads.example.com^", ""},
		{"@@ads.example.com", ""},

		// Hosts-file lines
		{"0.0.0.0 ads.example.com", "ads.example.com"},
		{"127.0.0.1 ads.example.com", "ads.example.com"},
		{"0.0.0.0  ads.example.com", "ads.example.com"},
		{"0.0.0.0 ads.example.com # tracker", "ads.example.com"},
		{"0.0.0.0 ads.example.com#tracker", "ads.example.com"},
		{"0.0.0.0 ADS.Example.com", "ads.example.com"},
		{"0.0.0.0 ads.example.com # https://example.org/why", "ads.example.com"},
		{"0.0.0.0 ads.example.com # see example.org#@?#.ad", "ads.example.com"},
		{"127.0.0.1 ##.ad", ""},
		{"0.0.0.0\tads.example.com", "ads.example.com"},
		{"127.0.0.1 \t ads.example.com\t#tracker", "ads.example.com"},
		{"::1 ads.example.com", "ads.example.com"},
		{":: ads.example.com", "ads.example.com"},
		{"0.0.0.0 a.example.com b.example.com\tc.example.com # d.example.com", "a.example.com b.example.com c.example.com"},
		{"127.0.0.1 localhost ads.example.com", "ads.example.com"},
		{"::1 localhost ip6-localhost ip6-loopback", ""},
		{"ff02::1 ip6-allnodes", ""},
		{"192.0.2.1 www.example.com", ""}, // a real address, not a sinkhole
		{"0.0.0.0 localhost", ""},
		{"127.0.0.1 localhost", ""},
		{"0.0.0.0 localhost.localdomain", ""},
		{"0.0.0.0 local", ""},
		{"0.0.0.0 broadcasthost", ""},
		{"0.0.0.0 0.0.0.0", ""},
		{"0.0.0.0", ""},

		// Plain domain lists and wildcards
		{"ads.example.com", "ads.example.com"},
		{"  ads.example.com  ", "ads.example.com"},
		{"ADS.EXAMPLE.COM", "ads.example.com"},
		{"*.example.com", "example.com"},
		{"*.telemetry.001-studio.com", "telemetry.001-studio.com"},
		{"*.0-02.net", "0-02.net"},
		{"ads.example.com # tracker", "ads.example.com"},
		{"ads.example.com\t\t#https://example.org/why", "ads.example.com"},
		{"*.example.com # tracker", "example.com"},
		{"||ads.example.com^ # https://example.org/why", "ads.example.com"},
		{"ads.example.com tracker", ""},
		{"localhost", ""},
		{"example", ""},
		{"1.2.3.4", ""},
		{"2001:db8::1", ""},

		// Trailing/leading dots are invalid hostname labels
		{"ads.example.com.", ""},
		{"0.0.0.0 ads.example.com.", ""},
		{".example.com", ""},

		// dnsmasq format
		{"server=/adikteev.com/", "adikteev.com"},
		{"address=/beacon.krxd.net/0.0.0.0", "beacon.krxd.net"},

		// TLD wildcard rules (e.g. from spam-tlds.txt)
		{"||*.actor^", "actor"},
		{"||*.africa^$denyallow=nation.africa", "africa"},

		// Browser-only / risky modifiers must not become full-domain DNS blocks
		{"||example.com^$popup", ""},
		{"||example.com^$document", ""},
		{"||example.com^$doc", ""},
		{"||example.com^$empty", ""},
		{"||example.com^$mp4", ""},
		{"||cdn.example.com^$denyallow=app.example.com", ""},

		// Comments and cosmetic rules
		{"", ""},
		{"# comment", ""},
		{"! comment", ""},
		{"##.ad-banner", ""},
		{"example.com##.ad", ""},
		{"example.com#@?#.ad #banner", ""},
		{"example.com #?#.ad", ""},
		{"example.com #$?#.ad { remove: true; }", ""},
		{"example.com #@?#.ad", ""},
		{"example.com #@$#.ad { color: red }", ""},
		{"example.com #@$?#.ad { remove: true; }", ""},
		{"example.com #@%#//scriptlet('x')", ""},
		{"$removeparam=pjclid", ""},
	}
	for _, c := range cases {
		if got := strings.Join(parseDomainLine(c.line), " "); got != c.want {
			t.Errorf("parseDomainLine(%q) = %q, want %q", c.line, got, c.want)
		}
	}
}

func TestParseNetworkPathRuleSafety(t *testing.T) {
	cases := []struct {
		line       string
		wantDomain string
		wantPath   string
		wantOK     bool
	}{
		{"||ads.example.com/banner.js", "ads.example.com", "/banner.js", true},
		{"||ads.example.com/banner.js$important", "ads.example.com", "/banner.js", true},
		{"||ads.example.com/api$removeparam=utm_source", "", "", false},
		{"||ads.example.com/page$csp=script-src", "", "", false},
		{"||ads.example.com/lib.js$third-party", "", "", false},
		{"||ads.example.com/tr/", "", "", false},
		{"||ads.example.com/a/*/b.js", "", "", false},
		{"/banner/", "", "", false},
		{"/tr/", "", "", false},
	}
	for _, c := range cases {
		dom, p, ok := parseNetworkPathRule(c.line)
		if dom != c.wantDomain || p != c.wantPath || ok != c.wantOK {
			t.Errorf("parseNetworkPathRule(%q) = (%q, %q, %v), want (%q, %q, %v)",
				c.line, dom, p, ok, c.wantDomain, c.wantPath, c.wantOK)
		}
	}
}

func FuzzParseDomainLine(f *testing.F) {
	for _, s := range []string{"||ads.example.com^", "0.0.0.0 ads.example.com # c", "*.x.com", "@@||a.b^", "::1 a.b", "0.0.0.0\ta.b c.d", "1.2.3.4"} {
		f.Add(s)
	}
	f.Fuzz(func(t *testing.T, line string) {
		for _, d := range parseDomainLine(line) {
			if d == "" || d != strings.TrimSpace(d) || net.ParseIP(d) != nil {
				t.Fatalf("parseDomainLine(%q) = %q", line, d)
			}
		}
	})
}

func compile(t testing.TB, list string) (*MmapTrie, int) {
	t.Helper()
	dir := t.TempDir()
	in := filepath.Join(dir, "list.txt")
	if err := os.WriteFile(in, []byte(list), 0o600); err != nil {
		t.Fatal(err)
	}
	triePath := filepath.Join(dir, "f.trie")
	n, err := CompileFilterList(in, triePath, filepath.Join(dir, "f.bloom"))
	if err != nil {
		t.Fatalf("compile: %v", err)
	}
	tr, err := LoadMmapTrie(triePath)
	if err != nil {
		t.Fatalf("load: %v", err)
	}
	t.Cleanup(tr.Close)
	return tr, n
}

func TestCompileLoadRoundTrip(t *testing.T) {
	list := strings.Join([]string{
		"! Title: test list",
		"# hosts section",
		"0.0.0.0 tracker.example.com",
		"127.0.0.1 localhost",
		"||ads.example.org^",
		"||ADS.example.org^", // duplicate after lowercasing
		"@@||allowed.example.net^",
		"metrics.example.net",
		"*.wild.example.io",
		"server=/dnsmasq.example.dev/",
		"",
	}, "\n")
	tr, n := compile(t, list)
	if n != 5 {
		t.Errorf("compiled %d domains, want 5", n)
	}

	cases := map[string]bool{
		"tracker.example.com":          true,
		"a.b.tracker.example.com":      true,
		"ads.example.org":              true,
		"x.ads.example.org":            true,
		"metrics.example.net":          true,
		"deep.sub.metrics.example.net": true,
		"a.wild.example.io":            true,
		"a.b.wild.example.io":          true,
		"wild.example.io":              true, // wildcard domain matches both apex and subdomains
		"dnsmasq.example.dev":          true,
		"sub.dnsmasq.example.dev":      true,
		"example.com":                  false,
		"com":                          false,
		"racker.example.com":           false,
		"nottracker.example.com":       false,
		"tracker.example.co":           false,
		"tracker.example.com.evil":     false,
		"allowed.example.net":          false,
		"localhost":                    false,
		"":                             false,
		"trailing.example.dev":         false,
	}
	for d, want := range cases {
		if got := tr.ContainsOrParent(d); got != want {
			t.Errorf("ContainsOrParent(%q) = %v, want %v", d, got, want)
		}
	}
}

func TestCompileHostsLayouts(t *testing.T) {
	tr, n := compile(t, strings.Join([]string{
		"127.0.0.1\ttab.example.com",
		"0.0.0.0 first.example.com second.example.com third.example.com",
		"commented.example.com\t#Company - Tracker",
	}, "\n"))
	if n != 5 {
		t.Errorf("compiled %d domains, want 5", n)
	}
	for _, d := range []string{"tab", "first", "second", "third", "commented"} {
		if d += ".example.com"; !tr.ContainsOrParent(d) {
			t.Errorf("%s is not blocked", d)
		}
	}
}

func TestCompileFilterListErrors(t *testing.T) {
	dir := t.TempDir()
	if _, err := CompileFilterList(filepath.Join(dir, "missing"), filepath.Join(dir, "t"), filepath.Join(dir, "b")); err == nil {
		t.Error("missing input: expected error")
	}
	empty := filepath.Join(dir, "empty.txt")
	os.WriteFile(empty, []byte("# only comments\n@@||a.b^\n"), 0o600)
	if _, err := CompileFilterList(empty, filepath.Join(dir, "t"), filepath.Join(dir, "b")); err == nil {
		t.Error("no domains: expected error")
	}
	ok := filepath.Join(dir, "ok.txt")
	os.WriteFile(ok, []byte("ads.example.com\n"), 0o600)
	if _, err := CompileFilterList(ok, filepath.Join(dir, "nodir", "t"), filepath.Join(dir, "b")); err == nil {
		t.Error("unwritable trie path: expected error")
	}
	if _, err := CompileFilterList(ok, filepath.Join(dir, "t"), filepath.Join(dir, "nodir", "b")); err == nil {
		t.Error("unwritable bloom path: expected error")
	}
}

func TestCompileFilterListSidecarsAndCosmeticOnly(t *testing.T) {
	dir := t.TempDir()
	in := filepath.Join(dir, "list.txt")
	content := strings.Join([]string{
		"||ads.example.com^",
		"##.generic-banner",
		"vnexpress.net##.top-ad",
		"example.com##+js(set-constant, ads, false)",
		"||service.hotstar.com^*/preroll?",
		"/pagead.js$script",
	}, "\n")
	if err := os.WriteFile(in, []byte(content), 0o600); err != nil {
		t.Fatal(err)
	}
	triePath := filepath.Join(dir, "filter1.trie")
	bloomPath := filepath.Join(dir, "filter1.bloom")
	n, err := CompileFilterList(in, triePath, bloomPath)
	if err != nil {
		t.Fatalf("CompileFilterList failed: %v", err)
	}
	if n != 1 {
		t.Errorf("expected 1 domain count, got %d", n)
	}
	cssBytes, err := os.ReadFile(filepath.Join(dir, "filter1.css"))
	if err != nil || !strings.Contains(string(cssBytes), "vnexpress.net##.top-ad") || !strings.Contains(string(cssBytes), "##.generic-banner") {
		t.Errorf("unexpected sidecar css: %q (err=%v)", string(cssBytes), err)
	}
	slBytes, err := os.ReadFile(filepath.Join(dir, "filter1.scriptlets"))
	if err != nil || !strings.Contains(string(slBytes), "example.com##+js(set-constant, ads, false)") {
		t.Errorf("unexpected sidecar scriptlets: %q (err=%v)", string(slBytes), err)
	}
	modBytes, err := os.ReadFile(filepath.Join(dir, "filter1.modules.json"))
	if err != nil || !strings.Contains(string(modBytes), "/preroll?") || !strings.Contains(string(modBytes), "/pagead.js") {
		t.Errorf("unexpected sidecar modules.json: %q (err=%v)", string(modBytes), err)
	}
}

func TestCompileFilterList_FullTestSuiteParity(t *testing.T) {
	dir := t.TempDir()
	in := filepath.Join(dir, "suite.txt")
	content := strings.Join([]string{
		"||doubleclick.net^",
		"https://analytics.tiktok.com/i18n/pixel/events.js",
		"||complier.pwhs.app/api/test-suite/ad-probe*",
		"/api/test-suite/ads/banner.js$script",
		"##.ba-test-exception-safe",
		"complier.pwhs.app#@#.ba-test-exception-safe",
		"complier.pwhs.app##.ba-test-style-ubo:style(opacity: 0.25 !important)",
		"complier.pwhs.app#$#.ba-test-style-ag { opacity: 0.25 !important; }",
		"*##+js(set-constant, __baTestUnbreakSafe, false)",
		"complier.pwhs.app#@#+js(set-constant, __baTestUnbreakSafe, false)",
		"$removeparam=ba_utm_test",
		"$removeparam=ba_domain_param,domain=complier.pwhs.app|localhost",
	}, "\n") + "\n"
	if err := os.WriteFile(in, []byte(content), 0644); err != nil {
		t.Fatal(err)
	}

	triePath := filepath.Join(dir, "suite.trie")
	bloomPath := filepath.Join(dir, "suite.bloom")
	if _, err := CompileFilterList(in, triePath, bloomPath); err != nil {
		t.Fatalf("CompileFilterList failed: %v", err)
	}

	loadedTrie, err := LoadMmapTrie(triePath)
	if err != nil {
		t.Fatalf("LoadMmapTrie failed: %v", err)
	}
	defer loadedTrie.Close()
	if !loadedTrie.ContainsOrParent("analytics.tiktok.com") {
		t.Errorf("expected URL feed domain analytics.tiktok.com in trie")
	}

	cssStr := string(mustReadFile(t, filepath.Join(dir, "suite.css")))
	for _, want := range []string{
		"complier.pwhs.app#@#.ba-test-exception-safe",
		"complier.pwhs.app#$#.ba-test-style-ag { opacity: 0.25 !important; }",
		"complier.pwhs.app##.ba-test-style-ubo:style(opacity: 0.25 !important)",
	} {
		if !strings.Contains(cssStr, want) {
			t.Errorf("missing %q in suite.css:\n%s", want, cssStr)
		}
	}

	slStr := string(mustReadFile(t, filepath.Join(dir, "suite.scriptlets")))
	if !strings.Contains(slStr, "complier.pwhs.app#@#+js(set-constant, __baTestUnbreakSafe, false)") {
		t.Errorf("missing scriptlet exception in suite.scriptlets:\n%s", slStr)
	}

	modStr := string(mustReadFile(t, filepath.Join(dir, "suite.modules.json")))
	for _, want := range []string{
		`"css_exceptions":[".ba-test-exception-safe"]`,
		`"inject_css":[".ba-test-style-ag { opacity: 0.25 !important; }"]`,
		`"global_remove_params":["ba_utm_test"]`,
		`"remove_params":["ba_domain_param"]`,
		`"/api/test-suite/ads/banner.js"`,
	} {
		if !strings.Contains(modStr, want) {
			t.Errorf("missing %q in suite.modules.json:\n%s", want, modStr)
		}
	}
}

func TestParseNetworkPathRule_RejectsBroadGlobalPaths(t *testing.T) {
	for _, bad := range []string{"/api/*", "/api/", "/main.js", "/app.js", "/graphql", "/assets/*"} {
		if dom, path, ok := parseNetworkPathRule(bad); ok {
			t.Errorf("expected %q to be rejected, got domain=%q path=%q", bad, dom, path)
		}
	}
	if dom, path, ok := parseNetworkPathRule("/api/test-suite/ads/banner.js$script"); !ok || dom != "*" || path != "/api/test-suite/ads/banner.js" {
		t.Errorf("expected specific ad path to pass, got dom=%q path=%q ok=%v", dom, path, ok)
	}
}

func mustReadFile(t *testing.T, path string) []byte {
	t.Helper()
	b, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read %s: %v", path, err)
	}
	return b
}
