package trie

import (
	"net"
	"net/netip"
	"strings"
)

type domainModuleRules struct {
	CSS           []string `json:"css,omitempty"`
	CSSExceptions []string `json:"css_exceptions,omitempty"`
	InjectCSS     []string `json:"inject_css,omitempty"`
	BlockPaths    []string `json:"block_paths,omitempty"`
	RemoveParams  []string `json:"remove_params,omitempty"`
}

type moduleRulesPackage struct {
	Name                string                        `json:"name"`
	RuleCount           int                           `json:"rule_count"`
	Domains             map[string]*domainModuleRules `json:"domains,omitempty"`
	GlobalCSS           []string                      `json:"global_css,omitempty"`
	GlobalCSSExceptions []string                      `json:"global_css_exceptions,omitempty"`
	GlobalInjectCSS     []string                      `json:"global_inject_css,omitempty"`
	GlobalBlockPaths    []string                      `json:"global_block_paths,omitempty"`
	GlobalRemoveParams  []string                      `json:"global_remove_params,omitempty"`
}

func parseCosmeticExceptionRule(line string) ([]string, string, bool) {
	if !strings.Contains(line, "#@#") {
		return nil, "", false
	}
	if strings.Contains(line, "#@#+js") || strings.Contains(line, "#@#%#") || strings.Contains(line, "#@%#") {
		return nil, "", false
	}
	idx := strings.Index(line, "#@#")
	domainsPart := strings.TrimSpace(line[:idx])
	selector := strings.TrimSpace(line[idx+3:])
	if selector == "" {
		return nil, "", false
	}
	return splitCosmeticDomains(domainsPart), selector, true
}

func parseInjectCSSRule(line string) ([]string, string, bool) {
	if !strings.Contains(line, "#$#") {
		return nil, "", false
	}
	idx := strings.Index(line, "#$#")
	domainsPart := strings.TrimSpace(line[:idx])
	cssBody := strings.TrimSpace(line[idx+3:])
	if cssBody == "" || !strings.Contains(cssBody, "{") {
		return nil, "", false
	}
	return splitCosmeticDomains(domainsPart), cssBody, true
}

func splitCosmeticDomains(domainsPart string) []string {
	if domainsPart == "" {
		return nil
	}
	var domains []string
	for _, d := range strings.Split(domainsPart, ",") {
		d = strings.TrimSpace(strings.ToLower(d))
		if d != "" {
			domains = append(domains, d)
		}
	}
	return domains
}

func parseRemoveParamRule(line string) ([]string, string, bool) {
	trimmed := strings.TrimSpace(line)
	if trimmed == "" || strings.HasPrefix(trimmed, "@@") || strings.HasPrefix(trimmed, "!") || strings.HasPrefix(trimmed, "#") {
		return nil, "", false
	}
	dollarIdx := strings.IndexByte(trimmed, '$')
	if dollarIdx == -1 {
		return nil, "", false
	}
	prefix := strings.TrimSpace(trimmed[:dollarIdx])
	options := trimmed[dollarIdx+1:]
	if !strings.Contains(strings.ToLower(options), "removeparam=") {
		return nil, "", false
	}

	var param string
	var domains []string
	if strings.HasPrefix(prefix, "||") {
		dom := strings.TrimSuffix(strings.TrimPrefix(prefix, "||"), "^")
		dom = strings.TrimSpace(strings.ToLower(dom))
		if dom != "" && !strings.ContainsAny(dom, "/*?") {
			domains = append(domains, dom)
		}
	}

	for _, opt := range strings.Split(options, ",") {
		opt = strings.TrimSpace(opt)
		lower := strings.ToLower(opt)
		switch {
		case strings.HasPrefix(lower, "removeparam="):
			val := strings.TrimSpace(opt[len("removeparam="):])
			// Skip regex removeparam patterns (e.g. /utm_.*/) — runtime strips exact param names.
			if val == "" || strings.HasPrefix(val, "/") || strings.HasPrefix(val, "~") {
				return nil, "", false
			}
			param = val
		case strings.HasPrefix(lower, "domain="):
			domList := opt[len("domain="):]
			for _, d := range strings.Split(domList, "|") {
				d = strings.TrimSpace(strings.ToLower(d))
				if d != "" && !strings.HasPrefix(d, "~") {
					domains = append(domains, d)
				}
			}
		}
	}
	if param == "" {
		return nil, "", false
	}
	return domains, param, true
}

func parseCosmeticRule(line string) ([]string, string, bool) {
	if !strings.Contains(line, "##") {
		return nil, "", false
	}
	if strings.Contains(line, "#@#") || strings.Contains(line, "##+js") || strings.Contains(line, "##^") {
		return nil, "", false
	}
	idx := strings.Index(line, "##")
	domainsPart := strings.TrimSpace(line[:idx])
	selector := strings.TrimSpace(line[idx+2:])
	if selector == "" {
		return nil, "", false
	}
	if domainsPart == "" {
		return nil, selector, true
	}
	var domains []string
	for _, d := range strings.Split(domainsPart, ",") {
		d = strings.TrimSpace(strings.ToLower(d))
		if d != "" {
			domains = append(domains, d)
		}
	}
	if len(domains) == 0 {
		return nil, selector, true
	}
	return domains, selector, true
}

func isSafePathRuleOptions(options string) bool {
	for _, opt := range strings.Split(options, ",") {
		opt = strings.ToLower(strings.TrimSpace(opt))
		switch opt {
		case "", "important", "all", "script", "xmlhttprequest", "xhr",
			"subdocument", "image", "media", "ping", "beacon", "fetch", "other":
			continue
		default:
			return false
		}
	}
	return true
}

var genericGlobalBlockPaths = map[string]struct{}{
	"/api": {}, "/api/v1": {}, "/api/v2": {}, "/api/v3": {}, "/api/v4": {},
	"/graphql": {}, "/main.js": {}, "/app.js": {}, "/index.js": {}, "/bundle.js": {},
	"/vendor.js": {}, "/common.js": {}, "/runtime.js": {}, "/polyfills.js": {},
	"/chunk.js": {}, "/script.js": {}, "/scripts.js": {},
	"/main.css": {}, "/app.css": {}, "/style.css": {}, "/styles.css": {}, "/index.css": {},
}

func isSafeGlobalBlockPath(p string) bool {
	p = strings.TrimSpace(p)
	if p == "" || !strings.HasPrefix(p, "/") || strings.HasSuffix(p, "/") {
		return false
	}
	if len(strings.Trim(p, "/?")) < 6 {
		return false
	}
	if _, blocked := genericGlobalBlockPaths[strings.ToLower(p)]; blocked {
		return false
	}
	for i := 0; i < len(p); i++ {
		c := p[i]
		if (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') {
			return true
		}
	}
	return false
}

func parseNetworkPathRule(line string) (string, string, bool) {
	line = strings.TrimSpace(line)
	if strings.HasPrefix(line, "@@") || strings.HasPrefix(line, "!") || strings.HasPrefix(line, "#") {
		return "", "", false
	}
	if strings.HasPrefix(line, "||") {
		rest := strings.TrimPrefix(line, "||")
		if dollarIdx := strings.IndexByte(rest, '$'); dollarIdx != -1 {
			if !isSafePathRuleOptions(rest[dollarIdx+1:]) {
				return "", "", false
			}
			rest = rest[:dollarIdx]
		}
		sepIdx := strings.IndexAny(rest, "/^")
		if sepIdx == -1 {
			return "", "", false
		}
		domain := strings.TrimSpace(strings.ToLower(rest[:sepIdx]))
		pathPart := strings.TrimPrefix(strings.TrimPrefix(rest[sepIdx:], "^"), "*")
		if !strings.HasPrefix(pathPart, "/") {
			if slashIdx := strings.IndexByte(pathPart, '/'); slashIdx != -1 {
				pathPart = pathPart[slashIdx:]
			} else {
				return "", "", false
			}
		}
		pathPattern := strings.TrimRight(pathPart, "*^")
		if len(strings.Trim(pathPattern, "/?")) >= 4 && domain != "" &&
			!strings.ContainsAny(domain, "/*?#") &&
			!strings.ContainsAny(pathPattern, "*|^\\[](){}") {
			return domain, pathPattern, true
		}
		return "", "", false
	}
	if strings.HasPrefix(line, "/") && !strings.HasPrefix(line, "//") && !strings.HasPrefix(line, "/*") {
		clean := line
		if dollarIdx := strings.IndexByte(clean, '$'); dollarIdx != -1 {
			if !isSafePathRuleOptions(clean[dollarIdx+1:]) {
				return "", "", false
			}
			clean = clean[:dollarIdx]
		}
		clean = strings.TrimRight(clean, "*^")
		if isSafeGlobalBlockPath(clean) && !strings.ContainsAny(clean, "*?|^\\[](){}+") {
			return "*", clean, true
		}
	}
	return "", "", false
}

// parseDomainLine returns the domains blocked by a raw filter line.
// Only a hosts line can yield more than one: "0.0.0.0 a.example.com b.example.com".
func parseDomainLine(line string) []string {
	line = strings.TrimSpace(line)

	if line == "" || line[0] == '#' || line[0] == '!' {
		return nil
	}

	if strings.HasPrefix(line, "@@") {
		return nil
	}

	// Cosmetic and scriptlet rules are not domains
	if strings.Contains(line, "##") || strings.Contains(line, "#@#") || strings.Contains(line, "#?#") ||
		strings.Contains(line, "#$#") || strings.Contains(line, "#%#") ||
		strings.Contains(line, "#$?#") || strings.Contains(line, "#@?#") || strings.Contains(line, "#@$#") ||
		strings.Contains(line, "#@$?#") || strings.Contains(line, "#@%#") {
		return nil
	}

	if names, ok := parseHostsLine(line); ok {
		var domains []string
		for _, name := range names {
			if d := normalizeDomain(name, false); d != "" {
				domains = append(domains, d)
			}
		}
		return domains
	}

	if d := parseDomainRule(stripInlineComment(line)); d != "" {
		return []string{d}
	}
	return nil
}

// parseHostsLine splits a hosts-file line whose address is a sinkhole (0.0.0.0, 127.0.0.1, ::1, ...)
// into its host names. Fields may be separated by any mix of spaces and tabs.
func parseHostsLine(line string) ([]string, bool) {
	line, _, _ = strings.Cut(line, "#")
	fields := strings.Fields(line)
	if len(fields) < 2 {
		return nil, false
	}
	addr, err := netip.ParseAddr(fields[0])
	if err != nil || (!addr.IsUnspecified() && !addr.IsLoopback()) {
		return nil, false
	}
	return fields[1:], true
}

// stripInlineComment removes a trailing "# comment". The '#' must follow whitespace,
// because "example.com#@?#.ad" and similar are cosmetic rules.
func stripInlineComment(line string) string {
	for i := 1; i < len(line); i++ {
		if line[i] == '#' && (line[i-1] == ' ' || line[i-1] == '\t') {
			return strings.TrimSpace(line[:i])
		}
	}
	return line
}

// parseDomainRule parses a line that holds a single domain: plain, wildcard, URL, dnsmasq or "||" rule.
func parseDomainRule(line string) string {
	// Support Wildcard domain format: *.example.com (HaGeZi wildcard, OISD domainswild)
	if strings.HasPrefix(line, "*.") {
		line = strings.TrimPrefix(line, "*.")
	}

	// Plain URL feed format: https://analytics.tiktok.com/i18n/pixel/events.js
	if (strings.HasPrefix(line, "http://") || strings.HasPrefix(line, "https://")) && !strings.ContainsAny(line, " \t") {
		rest := strings.TrimPrefix(strings.TrimPrefix(line, "https://"), "http://")
		if idx := strings.IndexAny(rest, "/:?#"); idx != -1 {
			rest = rest[:idx]
		}
		line = rest
	}

	// dnsmasq format: server=/domain.com/ or address=/domain.com/0.0.0.0
	if strings.HasPrefix(line, "server=/") || strings.HasPrefix(line, "address=/") {
		clean := strings.TrimPrefix(strings.TrimPrefix(line, "server=/"), "address=/")
		if slashIdx := strings.IndexByte(clean, '/'); slashIdx != -1 {
			line = clean[:slashIdx]
		}
	}

	if strings.ContainsAny(line, "$/\\*") && !strings.HasPrefix(line, "||") {
		return ""
	}

	var domain string
	isABP := strings.HasPrefix(line, "||")

	switch {
	case isABP:
		domain = strings.TrimPrefix(line, "||")

		// Handle wildcard prefixes: ||*.example.com^ or ||*.tld^
		domain = strings.TrimPrefix(domain, "*.")
		domain = strings.TrimPrefix(domain, "*")

		// If the rule contains wildcards (*, ?) or paths (/), it's a URL-level rule.
		if strings.ContainsAny(domain, "/*?") {
			return ""
		}

		// Handle modifiers after $
		if dollarIdx := strings.IndexByte(domain, '$'); dollarIdx != -1 {
			domainName := strings.TrimSuffix(domain[:dollarIdx], "^")
			isSingleLabelTLD := domainName != "" && !strings.Contains(domainName, ".")
			options := domain[dollarIdx+1:]
			for _, opt := range strings.Split(options, ",") {
				opt = strings.ToLower(strings.TrimSpace(opt))
				if opt == "" || opt == "important" || opt == "all" ||
					opt == "dns" || strings.HasPrefix(opt, "dnstype") || opt == "cname" ||
					opt == "network" || strings.HasPrefix(opt, "ctag") ||
					(isSingleLabelTLD && strings.HasPrefix(opt, "denyallow=")) {
					continue
				}
				return ""
			}
			domain = domain[:dollarIdx]
		}

		if idx := strings.IndexByte(domain, '^'); idx != -1 {
			domain = domain[:idx]
		}

	default:
		if !strings.ContainsAny(line, " \t") && strings.Contains(line, ".") {
			domain = line
		}
	}

	return normalizeDomain(domain, isABP)
}

// normalizeDomain lowercases a name and returns "" unless it is a blockable domain.
// Single labels such as "zip" are accepted only for "||" rules.
func normalizeDomain(domain string, allowSingleLabel bool) string {
	domain = strings.TrimSpace(strings.ToLower(domain))

	if domain == "" || domain == "localhost" || domain == "localhost.localdomain" ||
		domain == "local" || domain == "broadcasthost" {
		return ""
	}

	if !strings.Contains(domain, ".") && !allowSingleLabel {
		return ""
	}

	// Reject IP addresses
	if domain[0] >= '0' && domain[0] <= '9' {
		allDigitsOrDots := true
		for _, r := range domain {
			if (r < '0' || r > '9') && r != '.' {
				allDigitsOrDots = false
				break
			}
		}
		if allDigitsOrDots && net.ParseIP(domain) != nil {
			return ""
		}
	}

	labels := strings.Split(domain, ".")
	if len(labels) < 2 && !allowSingleLabel {
		return ""
	}
	for _, label := range labels {
		if label == "" {
			return ""
		}
		for i, r := range label {
			if (r < 'a' || r > 'z') && (r < '0' || r > '9') && r != '-' && r != '_' {
				return ""
			}
			if (r == '-' || r == '_') && (i == 0 || i == len(label)-1) {
				return ""
			}
		}
	}

	return domain
}
