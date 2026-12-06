package main

import (
	"fmt"
	"net"
	"strconv"
	"strings"
	"time"
)

// All state below is protected by graphiteWorkerSlots, including the existing
// public budget counter. A retired lease stops consuming quota immediately;
// its late deferred release must never subtract a replacement's slot.
type graphiteWorkerRef struct {
	Slot    uint32
	Attempt uint64
}
type graphiteWorkerLease struct {
	password, device, generation string
	ref                          graphiteWorkerRef
	conn                         net.Conn
	held                         bool
}
type graphiteGenerationKey struct{ password, device string }
type graphiteGenerationState struct {
	current  string
	retired  map[string]time.Time
	attempts map[uint32]uint64
	updated  time.Time
}

var graphiteWorkerLeases = map[string]map[*graphiteWorkerLease]struct{}{}
var graphiteGenerations = map[graphiteGenerationKey]*graphiteGenerationState{}
var graphiteGenerationSweep time.Time

const graphiteRetiredLifetime = 5 * time.Minute

func parseGraphiteLineage(parts []string) (string, graphiteWorkerRef, error) {
	var ref graphiteWorkerRef
	if len(parts) < 5 {
		return "", ref, nil
	}
	generation := parts[4]
	if generation != "" {
		if len(generation) < 16 || len(generation) > 64 {
			return "", ref, fmt.Errorf("invalid transport generation")
		}
		for _, c := range generation {
			if !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_') {
				return "", ref, fmt.Errorf("invalid transport generation")
			}
		}
	}
	if len(parts) < 6 || parts[5] == "" {
		return generation, ref, nil
	}
	fields := strings.Split(parts[5], ":")
	if generation == "" || len(fields) != 3 || fields[0] != "W1" {
		return "", ref, fmt.Errorf("invalid worker lineage")
	}
	slot, e := strconv.ParseUint(fields[1], 10, 32)
	if e != nil || slot == 0 || slot > 4096 {
		return "", ref, fmt.Errorf("invalid worker slot")
	}
	attempt, e := strconv.ParseUint(fields[2], 10, 64)
	if e != nil || attempt == 0 {
		return "", ref, fmt.Errorf("invalid worker attempt")
	}
	return generation, graphiteWorkerRef{uint32(slot), attempt}, nil
}

func graphiteWorkerBudget(password string) int {
	dbMutex.Lock()
	defer dbMutex.Unlock()
	e := db.Passwords[password]
	if e == nil || e.CallLimit <= 0 {
		return 0
	}
	calls, workers := graphiteLimits(e)
	devices := e.MaxDevices
	if devices < 1 {
		devices = 1
	}
	if devices > 10 {
		devices = 10
	}
	return calls*workers*devices + 2
}

func retireGraphiteLeaseLocked(lease *graphiteWorkerLease) {
	if !lease.held {
		return
	}
	lease.held = false
	if state := graphiteGenerations[graphiteGenerationKey{lease.password, lease.device}]; state != nil {
		state.updated = time.Now()
	}
	delete(graphiteWorkerLeases[lease.password], lease)
	if len(graphiteWorkerLeases[lease.password]) == 0 {
		delete(graphiteWorkerLeases, lease.password)
	}
	graphiteWorkerCounts[lease.password]--
	if graphiteWorkerCounts[lease.password] <= 0 {
		delete(graphiteWorkerCounts, lease.password)
	}
}

// Called only after password validation AND persistent device binding. Fields
// supplied by an unauthenticated client can never evict another device/user.
func reserveGraphiteWorkerForSession(password, device, generation string, ref graphiteWorkerRef, conn net.Conn) (func(), bool) {
	if generation != "" && device == "" {
		return nil, false
	}
	if ref.Slot > 4096 || (ref.Slot > 0 && (ref.Attempt == 0 || generation == "")) || (ref.Slot == 0 && ref.Attempt > 0) {
		return nil, false
	}

	limit := graphiteWorkerBudget(password)
	now := time.Now()
	stale := []net.Conn{}
	graphiteWorkerSlots <- struct{}{}
	unlock := func() { <-graphiteWorkerSlots }
	// Bound historical generation memory; active leases are never swept.
	if now.After(graphiteGenerationSweep) {
		for key, state := range graphiteGenerations {
			active := false
			for lease := range graphiteWorkerLeases[key.password] {
				if lease.device == key.device {
					active = true
					break
				}
			}
			if !active && now.Sub(state.updated) > graphiteRetiredLifetime {
				delete(graphiteGenerations, key)
			}
		}
		graphiteGenerationSweep = now.Add(time.Minute)
	}
	var state *graphiteGenerationState
	if generation != "" {
		key := graphiteGenerationKey{password, device}
		state = graphiteGenerations[key]
		if state == nil {
			state = &graphiteGenerationState{retired: map[string]time.Time{}, attempts: map[uint32]uint64{}}
			graphiteGenerations[key] = state
		}
		for old, until := range state.retired {
			if now.After(until) {
				delete(state.retired, old)
			}
		}
		if until, old := state.retired[generation]; old && now.Before(until) {
			unlock()
			return nil, false
		}
		if state.current != generation {
			// Never discard recent tombstones and let delayed old handshakes resurrect.
			if len(state.retired) >= 256 {
				unlock()
				return nil, false
			}
			if state.current != "" {
				state.retired[state.current] = now.Add(graphiteRetiredLifetime)
			}
			state.current = generation
			state.attempts = map[uint32]uint64{}
			for lease := range graphiteWorkerLeases[password] {
				if lease.device == device && lease.generation != generation {
					if lease.conn != nil {
						stale = append(stale, lease.conn)
					}
					retireGraphiteLeaseLocked(lease)
				}
			}
		}
		state.updated = now
		if ref.Slot > 0 {
			if state.attempts[ref.Slot] >= ref.Attempt {
				unlock()
				return nil, false
			}
			for lease := range graphiteWorkerLeases[password] {
				if lease.device == device && lease.generation == generation && lease.ref.Slot == ref.Slot {
					if lease.conn != nil {
						stale = append(stale, lease.conn)
					}
					retireGraphiteLeaseLocked(lease)
				}
			}
		}
	}
	allowed := limit == 0 || graphiteWorkerCounts[password] < limit
	var lease *graphiteWorkerLease
	if allowed {
		if state != nil && ref.Slot > 0 {
			state.attempts[ref.Slot] = ref.Attempt
		}
		lease = &graphiteWorkerLease{password: password, device: device, generation: generation, ref: ref, conn: conn, held: true}
		if graphiteWorkerLeases[password] == nil {
			graphiteWorkerLeases[password] = map[*graphiteWorkerLease]struct{}{}
		}
		graphiteWorkerLeases[password][lease] = struct{}{}
		graphiteWorkerCounts[password]++
	}
	unlock()
	// No global lock while DTLS/network teardown runs. Capacity is already freed.
	for _, old := range stale {
		_ = old.SetDeadline(time.Now())
		_ = old.Close()
	}
	if !allowed {
		return nil, false
	}
	return func() { graphiteWorkerSlots <- struct{}{}; retireGraphiteLeaseLocked(lease); <-graphiteWorkerSlots }, true
}
