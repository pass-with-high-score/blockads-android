package tunnel

import "sync/atomic"

// filterSnapshot holds an immutable, ref-counted generation of mmap'd tries and
// bloom filters so SetTries and Stop never unmap pages under concurrent readers.
type filterSnapshot struct {
	refs       atomic.Int64
	adTries    []*MmapTrie
	adTrieIDs  []string
	secTries   []*MmapTrie
	secTrieIDs []string
	adBlooms   []*BloomFilter
	secBlooms  []*BloomFilter
}

func newFilterSnapshot(
	adTries []*MmapTrie,
	adTrieIDs []string,
	secTries []*MmapTrie,
	secTrieIDs []string,
	adBlooms []*BloomFilter,
	secBlooms []*BloomFilter,
) *filterSnapshot {
	s := &filterSnapshot{
		adTries:    adTries,
		adTrieIDs:  adTrieIDs,
		secTries:   secTries,
		secTrieIDs: secTrieIDs,
		adBlooms:   adBlooms,
		secBlooms:  secBlooms,
	}
	s.refs.Store(1)
	return s
}

func (s *filterSnapshot) acquire() bool {
	if s == nil {
		return false
	}
	for {
		cur := s.refs.Load()
		if cur <= 0 {
			return false
		}
		if s.refs.CompareAndSwap(cur, cur+1) {
			return true
		}
	}
}

func (s *filterSnapshot) release() {
	if s == nil || s.refs.Add(-1) != 0 {
		return
	}
	for _, t := range s.adTries {
		if t != nil {
			t.Close()
		}
	}
	for _, t := range s.secTries {
		if t != nil {
			t.Close()
		}
	}
	for _, bf := range s.adBlooms {
		if bf != nil {
			bf.Close()
		}
	}
	for _, bf := range s.secBlooms {
		if bf != nil {
			bf.Close()
		}
	}
}

// matchDomain checks security filters then ad filters, returning all matched
// filter IDs (or nil with zero allocations on clean lookups).
func (s *filterSnapshot) matchDomain(domain string) []string {
	var matchedIDs []string

	for i, secTrie := range s.secTries {
		if secTrie == nil {
			continue
		}
		var secBloom *BloomFilter
		if i < len(s.secBlooms) {
			secBloom = s.secBlooms[i]
		}
		if secBloom == nil || secBloom.MightContainDomainOrParent(domain) {
			if secTrie.ContainsOrParent(domain) {
				id := "security"
				if i < len(s.secTrieIDs) {
					id = s.secTrieIDs[i]
				}
				matchedIDs = append(matchedIDs, id)
			}
		}
	}

	for i, adTrie := range s.adTries {
		if adTrie == nil {
			continue
		}
		var adBloom *BloomFilter
		if i < len(s.adBlooms) {
			adBloom = s.adBlooms[i]
		}
		if adBloom == nil || adBloom.MightContainDomainOrParent(domain) {
			if adTrie.ContainsOrParent(domain) {
				id := "filter_list"
				if i < len(s.adTrieIDs) {
					id = s.adTrieIDs[i]
				}
				matchedIDs = append(matchedIDs, id)
			}
		}
	}

	return matchedIDs
}
