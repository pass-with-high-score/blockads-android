package tunnel

import "github.com/miekg/dns"

// ForegroundDelegateChecker decides whether a blocked DNS query from a system
// or Play Services ad-SDK delegate UID (e.g. com.google.android.gms, WebView,
// Play Store, or netd UID 0) should be transiently allowed because a whitelisted
// app is actively focused in the foreground in Root Proxy mode.
// Returns the focused whitelisted package name to allow with TTL=0, or "".
type ForegroundDelegateChecker interface {
	CheckDelegateBypass(uid int) string
}

// SetForegroundDelegateChecker registers the Kotlin-side foreground delegate
// checker used in Root Proxy mode to let excluded apps load ads requested via
// Google Play Services / WebView without globally whitelisting those delegates.
func (e *Engine) SetForegroundDelegateChecker(checker ForegroundDelegateChecker) {
	e.mu.Lock()
	e.foregroundDelegateChecker = checker
	e.mu.Unlock()
}

func (e *Engine) hasWhitelistedUIDs() bool {
	e.wlMu.RLock()
	n := len(e.whitelistedUIDs)
	e.wlMu.RUnlock()
	return n > 0
}

// tryDelegateBypass checks whether a query about to be blocked in Root Proxy
// mode belongs to a system/Play-Services ad-SDK delegate acting on behalf of a
// currently focused whitelisted app. If so, it resolves the query upstream with
// TTL=0 (so Android netd never caches it for other apps) and returns true.
func (e *Engine) tryDelegateBypass(w dns.ResponseWriter, r *dns.Msg, appName string, uid int64) bool {
	if uid < 0 || !e.hasWhitelistedUIDs() {
		return false
	}
	e.mu.Lock()
	checker := e.foregroundDelegateChecker
	e.mu.Unlock()
	if checker == nil {
		return false
	}
	fgPkg := checker.CheckDelegateBypass(int(uid))
	if fgPkg == "" {
		return false
	}
	e.serveBypassDNSWithReason(w, r, appName, "app_whitelist_delegate:"+fgPkg)
	return true
}
