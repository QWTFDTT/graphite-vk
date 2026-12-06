package main

import (
	"fmt"
	"net"
	"sync"
	"testing"
	"time"
)

type generationTestConn struct {
	net.Conn
	mu     sync.Mutex
	closed bool
}

func (c *generationTestConn) SetDeadline(time.Time) error { return nil }
func (c *generationTestConn) Close() error                { c.mu.Lock(); c.closed = true; c.mu.Unlock(); return nil }
func (c *generationTestConn) isClosed() bool              { c.mu.Lock(); defer c.mu.Unlock(); return c.closed }
func generationCount(password string) int {
	graphiteWorkerSlots <- struct{}{}
	defer func() { <-graphiteWorkerSlots }()
	return graphiteWorkerCounts[password]
}

func TestGraphiteRecoveryRestores32NotOnlyTwoSpareWorkers(t *testing.T) {
	e := graphiteTestDB(t)
	e.CallLimit = 4
	e.WorkersPerCall = 8
	device := fmt.Sprintf("recovery-full-budget-%d", time.Now().UnixNano())
	g1 := "generation-first-1234"
	g2 := "generation-second-123"
	var releases []func()
	var paths []*generationTestConn
	t.Cleanup(func() {
		for _, f := range releases {
			f()
		}
	})
	reserve := func(g string, slot uint32, attempt uint64) *generationTestConn {
		t.Helper()
		c := &generationTestConn{}
		release, ok := reserveGraphiteWorkerForSession("alice-access", device, g, graphiteWorkerRef{slot, attempt}, c)
		if !ok {
			t.Fatalf("restoration limited below 32: generation=%s slot=%d", g, slot)
		}
		releases = append(releases, release)
		paths = append(paths, c)
		return c
	}
	for i := uint32(1); i <= 32; i++ {
		reserve(g1, i, 1)
	}
	if generationCount("alice-access") != 32 {
		t.Fatal("incorrect initial budget")
	}
	// Old session cleanup is deliberately never called until after replacements.
	for i := uint32(1); i <= 32; i++ {
		reserve(g1, i, 2)
	}
	if generationCount("alice-access") != 32 {
		t.Fatal("same-process restoration duplicated quota")
	}
	for _, c := range paths[:32] {
		if !c.isClosed() {
			t.Fatal("superseded path not closed")
		}
	}
	for _, release := range releases[:32] {
		release()
		release()
	}
	if generationCount("alice-access") != 32 {
		t.Fatal("late duplicate release stole new worker slot")
	}
	for i := uint32(1); i <= 32; i++ {
		reserve(g2, i, 1)
	}
	if generationCount("alice-access") != 32 {
		t.Fatal("new process could not restore all 32 workers")
	}
	for _, release := range releases[32:64] {
		release()
	}
	if generationCount("alice-access") != 32 {
		t.Fatal("old generation release stole replacement quota")
	}
	if _, ok := reserveGraphiteWorkerForSession("alice-access", device, g1, graphiteWorkerRef{1, 99}, nil); ok {
		t.Fatal("late retired generation resurrected")
	}
	if _, ok := reserveGraphiteWorkerForSession("alice-access", device, g2, graphiteWorkerRef{1, 1}, nil); ok {
		t.Fatal("duplicate attempt admitted")
	}
	reserve(g2, 33, 1)
	reserve(g2, 34, 1)
	if release, ok := reserveGraphiteWorkerForSession("alice-access", device, g2, graphiteWorkerRef{35, 1}, nil); ok {
		release()
		t.Fatal("fixed restoration by disabling worker quota")
	}
}

func TestGraphiteGenerationReclaimsLegacyPathsOnlyForSameDevice(t *testing.T) {
	e := graphiteTestDB(t)
	e.CallLimit = 4
	e.WorkersPerCall = 8
	e.MaxDevices = 2
	var releases []func()
	t.Cleanup(func() {
		for _, f := range releases {
			f()
		}
	})
	phone := fmt.Sprintf("legacy-phone-%d", time.Now().UnixNano())
	old := []*generationTestConn{}
	other := []*generationTestConn{}
	for i := 0; i < 32; i++ {
		for _, device := range []string{phone, "other-phone"} {
			c := &generationTestConn{}
			f, ok := reserveGraphiteWorkerForSession("alice-access", device, "", graphiteWorkerRef{}, c)
			if !ok {
				t.Fatal("fixture quota")
			}
			releases = append(releases, f)
			if device == phone {
				old = append(old, c)
			} else {
				other = append(other, c)
			}
		}
	}
	for i := uint32(1); i <= 32; i++ {
		f, ok := reserveGraphiteWorkerForSession("alice-access", phone, "upgraded-session-123", graphiteWorkerRef{i, 1}, &generationTestConn{})
		if !ok {
			t.Fatalf("legacy slots retained at %d", i)
		}
		releases = append(releases, f)
	}
	if generationCount("alice-access") != 64 {
		t.Fatal("cross-device quota corrupted")
	}
	for _, c := range old {
		if !c.isClosed() {
			t.Fatal("old legacy path retained")
		}
	}
	for _, c := range other {
		if c.isClosed() {
			t.Fatal("another authorized device disconnected")
		}
	}
}

func TestGraphiteLineageParserAndLegacyCompatibility(t *testing.T) {
	for _, header := range []string{"9000|device|password", "9000|device|password|optional-info"} {
		g, w, e := parseGraphiteLineage(splitGenerationTestHeader(header))
		if e != nil || g != "" || w.Slot != 0 {
			t.Fatal("legacy protocol rejected")
		}
	}
	parts := splitGenerationTestHeader("9000|device|password||generation-wire-123|W1:32:4")
	g, w, e := parseGraphiteLineage(parts)
	if e != nil || g != "generation-wire-123" || w.Slot != 32 || w.Attempt != 4 {
		t.Fatal("1.2.7 lineage not understood")
	}
	for _, bad := range []string{"short|W1:1:1", "generation-wire-123|W1:0:1", "generation-wire-123|W1:4097:1", "generation-wire-123|W1:1:0", "generation-wire-123|W1:1:-1", "|W1:1:1", "generation-wire-123|W1:1:1:1"} {
		if _, _, e := parseGraphiteLineage(splitGenerationTestHeader("9000|device|pass||" + bad)); e == nil {
			t.Fatal("malformed lineage accepted")
		}
	}
}
func splitGenerationTestHeader(s string) []string {
	var parts []string
	start := 0
	for i, c := range s {
		if c == '|' {
			parts = append(parts, s[start:i])
			start = i + 1
		}
	}
	return append(parts, s[start:])
}

func TestGraphiteGenerationParallelRecoveryKeeps32Slots(t *testing.T) {
	e := graphiteTestDB(t)
	e.CallLimit = 4
	e.WorkersPerCall = 8
	var mu sync.Mutex
	var all []func()
	defer func() {
		for _, f := range all {
			f()
		}
	}()
	phone := fmt.Sprintf("parallel-phone-%d", time.Now().UnixNano())
	for round := 1; round <= 30; round++ {
		var wg sync.WaitGroup
		for i := 1; i <= 32; i++ {
			wg.Add(1)
			go func(slot int) {
				defer wg.Done()
				f, ok := reserveGraphiteWorkerForSession("alice-access", phone, "parallel-generation-123", graphiteWorkerRef{uint32(slot), uint64(round)}, &generationTestConn{})
				if !ok {
					t.Error(fmt.Sprintf("round %d slot %d rejected", round, slot))
					return
				}
				mu.Lock()
				all = append(all, f)
				mu.Unlock()
			}(i)
		}
		wg.Wait()
		if generationCount("alice-access") != 32 {
			t.Fatal("recovery quota not stable")
		}
	}
}
