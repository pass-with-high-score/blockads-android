package mitm

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"sync"
)

// DomainModuleRules stores domain-indexed rules extracted from external filter lists.
type DomainModuleRules struct {
	CSS           []string `json:"css,omitempty"`
	CSSExceptions []string `json:"css_exceptions,omitempty"`
	InjectCSS     []string `json:"inject_css,omitempty"`
	BlockPaths    []string `json:"block_paths,omitempty"`
	RemoveParams  []string `json:"remove_params,omitempty"`
}

// ModulesConfig represents the top-level schema of modules.json (and merged filter module rules).
type ModulesConfig struct {
	Version             int64                         `json:"version"`
	UpdatedAt           int64                         `json:"updatedAt"`
	Modules             []WebModule                   `json:"modules"`
	DomainIndex         map[string]string             `json:"domainIndex"`
	GlobalBlockPaths    []string                      `json:"globalBlockPaths"`
	Domains             map[string]*DomainModuleRules `json:"domains,omitempty"`
	GlobalPathsSnake    []string                      `json:"global_block_paths,omitempty"`
	GlobalCSSExceptions []string                      `json:"global_css_exceptions,omitempty"`
	GlobalInjectCSS     []string                      `json:"global_inject_css,omitempty"`
	GlobalRemoveParams  []string                      `json:"global_remove_params,omitempty"`
}

// WebModule represents a domain-specific ad blocking and feature rule set.
type WebModule struct {
	ID            string         `json:"id"`
	Name          string         `json:"name"`
	Enabled       bool           `json:"enabled"`
	Domains       []string       `json:"domains"`
	MockPaths     []MockPathRule `json:"mock_paths"`
	BlockPaths    []string       `json:"block_paths"`
	CosmeticCSS   []string       `json:"cosmetic_css"`
	CSSExceptions []string       `json:"css_exceptions,omitempty"`
	InjectCSS     []string       `json:"inject_css,omitempty"`
	RemoveParams  []string       `json:"remove_params,omitempty"`
	ProceduralCSS []string       `json:"procedural_css,omitempty"`
	Scriptlets    []string       `json:"scriptlets"`
	Scripts       []string       `json:"scripts"`
}

// MockPathRule specifies a path pattern and mock response details.
type MockPathRule struct {
	Pattern     string `json:"pattern"`
	Status      int    `json:"status"`
	ContentType string `json:"contentType"`
	Body        string `json:"body"`
}

// ModuleStore holds thread-safe runtime lookup indexes for active modules.
type ModuleStore struct {
	mu                  sync.RWMutex
	modules             map[string]*WebModule
	domainIndex         map[string]*WebModule
	globalPaths         []string
	globalCSSExceptions []string
	globalInjectCSS     []string
	globalRemoveParams  []string
}

// ActiveModuleStore is the global singleton instance.
var ActiveModuleStore = &ModuleStore{
	modules:     make(map[string]*WebModule),
	domainIndex: make(map[string]*WebModule),
}

// UpdateFromJSON compiles modules.json content into runtime lookups.
func (s *ModuleStore) UpdateFromJSON(raw string) error {
	if strings.TrimSpace(raw) == "" {
		s.mu.Lock()
		s.modules = make(map[string]*WebModule)
		s.domainIndex = make(map[string]*WebModule)
		s.globalPaths = nil
		s.globalCSSExceptions = nil
		s.globalInjectCSS = nil
		s.globalRemoveParams = nil
		s.mu.Unlock()
		return nil
	}

	var cfg ModulesConfig
	if err := json.Unmarshal([]byte(raw), &cfg); err != nil {
		return fmt.Errorf("parse modules.json error: %w", err)
	}

	modulesMap := make(map[string]*WebModule, len(cfg.Modules))
	for i := range cfg.Modules {
		m := cfg.Modules[i]
		if m.Enabled {
			if len(m.CosmeticCSS) > 0 {
				var cleanCSS []string
				for _, c := range m.CosmeticCSS {
					cssRule, procRule := classifyCosmeticSelector(c)
					if procRule != "" {
						m.ProceduralCSS = append(m.ProceduralCSS, procRule)
					} else if cssRule != "" {
						cleanCSS = append(cleanCSS, cssRule)
					}
				}
				m.CosmeticCSS = cleanCSS
			}
			modulesMap[m.ID] = &m
		}
	}

	domainIdx := make(map[string]*WebModule)
	for d, modID := range cfg.DomainIndex {
		if mod, exists := modulesMap[modID]; exists {
			domainIdx[strings.ToLower(d)] = mod
		}
	}

	// Also index domains listed directly in each enabled module
	for _, m := range modulesMap {
		for _, d := range m.Domains {
			d = strings.ToLower(strings.TrimSpace(d))
			if d != "" && d != "*" {
				if _, exists := domainIdx[d]; !exists {
					domainIdx[d] = m
				}
			}
		}
	}

	// Merge domain-specific rules from compiled external filter lists (.modules.json)
	for rawDomain, extRules := range cfg.Domains {
		if extRules == nil {
			continue
		}
		d := strings.ToLower(strings.TrimSpace(rawDomain))
		if d == "" || d == "*" {
			continue
		}
		var formattedCSS []string
		var proceduralRules []string
		for _, c := range extRules.CSS {
			cssRule, procRule := classifyCosmeticSelector(c)
			if procRule != "" {
				proceduralRules = append(proceduralRules, procRule)
			} else if cssRule != "" {
				formattedCSS = append(formattedCSS, cssRule)
			}
		}

		var injectCSS []string
		for _, ic := range extRules.InjectCSS {
			cssRule, procRule := classifyCosmeticSelector(ic)
			if procRule != "" {
				proceduralRules = append(proceduralRules, procRule)
			} else if cssRule != "" {
				injectCSS = append(injectCSS, cssRule)
			}
		}

		safeExtBlockPaths := sanitizeModulePaths(extRules.BlockPaths, 4)

		if existing, exists := domainIdx[d]; exists {
			existing.BlockPaths = append(existing.BlockPaths, safeExtBlockPaths...)
			existing.CosmeticCSS = append(existing.CosmeticCSS, formattedCSS...)
			existing.CSSExceptions = append(existing.CSSExceptions, extRules.CSSExceptions...)
			existing.InjectCSS = append(existing.InjectCSS, injectCSS...)
			existing.RemoveParams = append(existing.RemoveParams, extRules.RemoveParams...)
			existing.ProceduralCSS = append(existing.ProceduralCSS, proceduralRules...)
		} else {
			mod := &WebModule{
				ID:            "ext_" + d,
				Name:          d,
				Enabled:       true,
				Domains:       []string{d},
				BlockPaths:    safeExtBlockPaths,
				CosmeticCSS:   formattedCSS,
				CSSExceptions: append([]string(nil), extRules.CSSExceptions...),
				InjectCSS:     injectCSS,
				RemoveParams:  append([]string(nil), extRules.RemoveParams...),
				ProceduralCSS: proceduralRules,
			}
			modulesMap[mod.ID] = mod
			domainIdx[d] = mod
		}
	}

	rawGlobalPaths := cfg.GlobalBlockPaths
	globalPaths := make([]string, 0, len(rawGlobalPaths)+len(cfg.GlobalPathsSnake))
	seen := make(map[string]struct{}, len(rawGlobalPaths)+len(cfg.GlobalPathsSnake))
	for _, gp := range rawGlobalPaths {
		gp = strings.TrimSpace(gp)
		if !isSafeGlobalModulePath(gp) {
			continue
		}
		if _, exists := seen[gp]; !exists {
			seen[gp] = struct{}{}
			globalPaths = append(globalPaths, gp)
		}
	}
	for _, gp := range cfg.GlobalPathsSnake {
		gp = strings.TrimSpace(gp)
		if !isSafeGlobalModulePath(gp) {
			continue
		}
		if _, exists := seen[gp]; !exists {
			seen[gp] = struct{}{}
			globalPaths = append(globalPaths, gp)
		}
	}

	var globalInjectCSS []string
	for _, ic := range cfg.GlobalInjectCSS {
		cssRule, _ := classifyCosmeticSelector(ic)
		if cssRule != "" {
			globalInjectCSS = append(globalInjectCSS, cssRule)
		}
	}

	s.mu.Lock()
	s.modules = modulesMap
	s.domainIndex = domainIdx
	s.globalPaths = globalPaths
	s.globalCSSExceptions = append([]string(nil), cfg.GlobalCSSExceptions...)
	s.globalInjectCSS = globalInjectCSS
	s.globalRemoveParams = append([]string(nil), cfg.GlobalRemoveParams...)
	s.mu.Unlock()

	logf("Modules updated: %d active modules, %d domain mappings, %d global block paths, %d global remove_params",
		len(modulesMap), len(domainIdx), len(globalPaths), len(cfg.GlobalRemoveParams))
	return nil
}

// findModuleForHost locates the WebModule matching the host.
func (s *ModuleStore) findModuleForHost(host string) *WebModule {
	host = strings.ToLower(strings.TrimSpace(host))
	if m, ok := s.domainIndex[host]; ok {
		return m
	}
	for d, m := range s.domainIndex {
		if strings.HasSuffix(host, "."+d) {
			return m
		}
	}
	return nil
}

var genericGlobalModulePaths = map[string]struct{}{
	"/api": {}, "/api/v1": {}, "/api/v2": {}, "/api/v3": {}, "/api/v4": {},
	"/graphql": {}, "/main.js": {}, "/app.js": {}, "/index.js": {}, "/bundle.js": {},
	"/vendor.js": {}, "/common.js": {}, "/runtime.js": {}, "/polyfills.js": {},
	"/chunk.js": {}, "/script.js": {}, "/scripts.js": {},
	"/main.css": {}, "/app.css": {}, "/style.css": {}, "/styles.css": {}, "/index.css": {},
}

func isSafeGlobalModulePath(p string) bool {
	p = strings.TrimSpace(p)
	if !strings.HasPrefix(p, "/") || strings.HasSuffix(p, "/") {
		return false
	}
	if len(strings.Trim(p, "/?")) < 6 {
		return false
	}
	if _, blocked := genericGlobalModulePaths[strings.ToLower(p)]; blocked {
		return false
	}
	return isSafeModulePath(p, 6)
}

func isSafeModulePath(p string, minLen int) bool {
	p = strings.TrimSpace(p)
	if p == "" || p == "/" || len(p) < minLen {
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

func sanitizeModulePaths(paths []string, minLen int) []string {
	if len(paths) == 0 {
		return nil
	}
	out := make([]string, 0, len(paths))
	for _, p := range paths {
		p = strings.TrimSpace(p)
		if isSafeModulePath(p, minLen) {
			out = append(out, p)
		}
	}
	return out
}

// MatchAndHandle checks if a request should be mocked or blocked.
func (s *ModuleStore) MatchAndHandle(req *http.Request, host string) (*http.Response, bool) {
	resp, _, handled := s.MatchAndHandleWithReason(req, host)
	return resp, handled
}

// MatchAndHandleWithReason checks if a request should be mocked or blocked and returns the attribution reason.
func (s *ModuleStore) MatchAndHandleWithReason(req *http.Request, host string) (*http.Response, string, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()

	path := strings.ToLower(req.URL.Path)

	// 1. Check domain-specific module
	if mod := s.findModuleForHost(host); mod != nil {
		// A. Mock paths
		for _, mp := range mod.MockPaths {
			if mp.Pattern != "" && strings.Contains(path, strings.ToLower(mp.Pattern)) {
				status := mp.Status
				if status == 0 {
					status = http.StatusOK
				}
				resp := &http.Response{
					StatusCode:    status,
					ProtoMajor:    1,
					ProtoMinor:    1,
					Header:        make(http.Header),
					ContentLength: int64(len(mp.Body)),
					Body:          io.NopCloser(strings.NewReader(mp.Body)),
				}
				if mp.ContentType != "" {
					resp.Header.Set("Content-Type", mp.ContentType)
				} else if strings.HasPrefix(strings.TrimSpace(mp.Body), "{") || strings.HasPrefix(strings.TrimSpace(mp.Body), "[") {
					resp.Header.Set("Content-Type", "application/json; charset=utf-8")
				}
				resp.Header.Set("Connection", "keep-alive")
				logf("[Module %s] MOCKED path %s -> %d", mod.ID, req.URL.Path, status)
				return resp, "module:" + mod.ID, true
			}
		}

		// B. Module block paths
		for _, bp := range mod.BlockPaths {
			if bp != "" && strings.Contains(path, strings.ToLower(bp)) {
				logf("[Module %s] BLOCKED path %s", mod.ID, req.URL.Path)
				resp := &http.Response{
					StatusCode:    http.StatusNoContent,
					ProtoMajor:    1,
					ProtoMinor:    1,
					Header:        make(http.Header),
					ContentLength: 0,
					Body:          io.NopCloser(strings.NewReader("")),
				}
				resp.Header.Set("Connection", "keep-alive")
				return resp, "module:" + mod.ID, true
			}
		}
	}

	// 2. Global block paths
	for _, gp := range s.globalPaths {
		if gp != "" && strings.Contains(path, strings.ToLower(gp)) {
			logf("[Global] BLOCKED path %s", req.URL.Path)
			resp := &http.Response{
				StatusCode:    http.StatusNoContent,
				ProtoMajor:    1,
				ProtoMinor:    1,
				Header:        make(http.Header),
				ContentLength: 0,
				Body:          io.NopCloser(strings.NewReader("")),
			}
			resp.Header.Set("Connection", "keep-alive")
			return resp, "module_global:" + gp, true
		}
	}

	return nil, "", false
}

// GetCosmeticCSS returns all cosmetic CSS rules (including inject_css and css_exceptions
// revert overrides) applicable to a given host.
func (s *ModuleStore) GetCosmeticCSS(host string) []string {
	s.mu.RLock()
	defer s.mu.RUnlock()

	exceptions := make(map[string]struct{}, len(s.globalCSSExceptions))
	for _, sel := range s.globalCSSExceptions {
		if sel = strings.TrimSpace(sel); sel != "" {
			exceptions[sel] = struct{}{}
		}
	}

	mod := s.findModuleForHost(host)
	if mod != nil {
		for _, sel := range mod.CSSExceptions {
			if sel = strings.TrimSpace(sel); sel != "" {
				exceptions[sel] = struct{}{}
			}
		}
	}

	var out []string
	if mod != nil {
		for _, rule := range mod.CosmeticCSS {
			if !isCSSRuleExcepted(rule, exceptions) {
				out = append(out, rule)
			}
		}
		out = append(out, mod.InjectCSS...)
	}
	out = append(out, s.globalInjectCSS...)

	for sel := range exceptions {
		if !strings.Contains(sel, "{") {
			out = append(out, sel+" { display: revert !important; }")
		}
	}
	return out
}

// GetRemoveParams returns all URL query parameter names to strip for the given host
// (combining global_remove_params and domain-specific remove_params).
func (s *ModuleStore) GetRemoveParams(host string) []string {
	s.mu.RLock()
	defer s.mu.RUnlock()

	mod := s.findModuleForHost(host)
	n := len(s.globalRemoveParams)
	if mod != nil {
		n += len(mod.RemoveParams)
	}
	if n == 0 {
		return nil
	}
	out := make([]string, 0, n)
	out = append(out, s.globalRemoveParams...)
	if mod != nil {
		out = append(out, mod.RemoveParams...)
	}
	return out
}

// GetProceduralCSS returns procedural cosmetic rules for a given host.
func (s *ModuleStore) GetProceduralCSS(host string) []string {
	s.mu.RLock()
	defer s.mu.RUnlock()

	mod := s.findModuleForHost(host)
	if mod == nil || len(mod.ProceduralCSS) == 0 {
		return nil
	}
	out := make([]string, len(mod.ProceduralCSS))
	copy(out, mod.ProceduralCSS)
	return out
}

// GetScripts returns script texts or names for a given host.
func (s *ModuleStore) GetScripts(host string) []string {
	s.mu.RLock()
	defer s.mu.RUnlock()

	mod := s.findModuleForHost(host)
	if mod == nil || len(mod.Scripts) == 0 {
		return nil
	}
	out := make([]string, len(mod.Scripts))
	copy(out, mod.Scripts)
	return out
}

// ModuleInterceptor wraps ModuleStore into the TrafficInterceptor pipeline.
type ModuleInterceptor struct {
	store   *ModuleStore
	blocker adBlockChecker
	flow    FlowID
}

// NewModuleInterceptor creates a new interceptor.
func NewModuleInterceptor(store *ModuleStore) *ModuleInterceptor {
	return NewModuleInterceptorWithFlow(store, nil, FlowID{})
}

// NewModuleInterceptorWithFlow creates a ModuleInterceptor bound to a blocker and flow for whitelist/logging.
func NewModuleInterceptorWithFlow(store *ModuleStore, blocker adBlockChecker, flow FlowID) *ModuleInterceptor {
	return &ModuleInterceptor{
		store:   store,
		blocker: blocker,
		flow:    flow,
	}
}

func (m *ModuleInterceptor) Name() string {
	return "modules"
}

func (m *ModuleInterceptor) Matches(host string, req *http.Request) bool {
	return true
}

func (m *ModuleInterceptor) OnRequest(req *http.Request) (bool, *http.Response) {
	host := normalizeHost(req.Host)
	if host != "" && isDomainWhitelisted(m.blocker, host) {
		return false, nil
	}
	matchHost := host
	if matchHost == "" {
		matchHost = req.Host
	}
	resp, reason, handled := m.store.MatchAndHandleWithReason(req, matchHost)
	if handled && host != "" {
		logMitmQuery(m.blocker, m.flow, host, true, reason, 65)
	}
	return handled, resp
}

func (m *ModuleInterceptor) OnResponse(req *http.Request, resp *http.Response) error {
	return nil
}

// SetModulesConfigJSON updates ActiveModuleStore from JSON string.
func SetModulesConfigJSON(jsonStr string) error {
	return ActiveModuleStore.UpdateFromJSON(jsonStr)
}
