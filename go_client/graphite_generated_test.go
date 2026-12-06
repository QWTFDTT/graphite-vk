package main

import (
	"encoding/binary"
	"fmt"
	"io"
	"log"
	"math/rand"
	"runtime"
	"sync"
	"testing"
)

func TestGraphitePriorityMustNotPinContinuousACKs(t *testing.T) {
	d := &Dispatcher{workers: newTestWorkers(8)}
	counts := make([]int, 8)
	for i := 0; i < 64; i++ {
		if !d.tryPriorityLocked(make([]byte, 64)) {
			t.Fatal("unexpected queue failure")
		}
		// Drain every tick: a fast reader must not conceal unfair selection by
		// eventually filling the first worker's channel.
		for index, w := range d.workers {
			for len(w.PrioCh) > 0 {
				<-w.PrioCh
				counts[index]++
			}
		}
	}
	for i, count := range counts {
		if count != 8 {
			t.Fatalf("continuous ACK starvation: worker %d received %d/64, expected 8", i, count)
		}
	}
}

func TestGraphiteGeneratedPriorityFairness(t *testing.T) {
	for seed := int64(0); seed < 4096; seed++ {
		t.Run(fmt.Sprintf("seed_%04d", seed), func(t *testing.T) {
			rng := rand.New(rand.NewSource(seed))
			n := 1 + rng.Intn(80)
			batch := 1 + rng.Intn(128)
			d := &Dispatcher{workers: make([]*WorkerSlot, n)}
			blocked := make([]bool, n)
			healthy := 0
			for i := 0; i < n; i++ {
				blocked[i] = rng.Intn(4) == 0
				cap := 256
				if blocked[i] {
					cap = 1
				} else {
					healthy++
				}
				d.workers[i] = &WorkerSlot{ID: i, PrioCh: make(chan []byte, cap), SendCh: make(chan []byte, 1)}
				if blocked[i] {
					d.workers[i].PrioCh <- []byte{255}
				}
			}
			for i := 0; i < batch; i++ {
				p := make([]byte, 64)
				binary.LittleEndian.PutUint32(p, uint32(i))
				sent := d.tryPriorityLocked(p)
				if sent != (healthy > 0) {
					t.Fatalf("seed=%d incorrect admission with %d healthy paths", seed, healthy)
				}
			}
			min, max, total := batch+1, 0, 0
			seen := make(map[uint32]bool)
			for i, w := range d.workers {
				if blocked[i] {
					if len(w.PrioCh) != 1 {
						t.Fatal("full path changed")
					}
					continue
				}
				count := len(w.PrioCh)
				if count < min {
					min = count
				}
				if count > max {
					max = count
				}
				total += count
				for len(w.PrioCh) > 0 {
					p := <-w.PrioCh
					id := binary.LittleEndian.Uint32(p)
					if seen[id] {
						t.Fatal("duplicate packet ownership")
					}
					seen[id] = true
				}
			}
			if healthy > 0 && (total != batch || max-min > 1) {
				t.Fatalf("seed=%d paths=%d healthy=%d packets=%d total=%d min=%d max=%d", seed, n, healthy, batch, total, min, max)
			}
		})
	}
}

func TestGraphiteGeneratedAccountPlans(t *testing.T) {
	for seed := int64(0); seed < 8192; seed++ {
		t.Run(fmt.Sprintf("seed_%04d", seed), func(t *testing.T) {
			rng := rand.New(rand.NewSource(seed))
			hashes := 1 + rng.Intn(10)
			per := rng.Intn(17) - 3
			requested := rng.Intn(250) - 15
			total, group := accountWorkerPlan(requested, per, hashes)
			expectedPer := per
			if expectedPer <= 0 {
				expectedPer = 8
			}
			if expectedPer > 10 {
				expectedPer = 10
			}
			expected := requested
			if expected < 1 {
				expected = 1
			}
			if expected > hashes*expectedPer {
				expected = hashes * expectedPer
			}
			if total != expected || group != expectedPer {
				t.Fatalf("incorrect worker plan total=%d group=%d expected=%d/%d", total, group, expected, expectedPer)
			}
			counts := make([]int, hashes)
			for worker := 0; worker < total; worker++ {
				index := worker / group
				if index >= hashes {
					t.Fatal("hash index overflow")
				}
				counts[index]++
			}
			for _, count := range counts {
				if count > expectedPer {
					t.Fatal("per-call allocation exceeded")
				}
			}
		})
	}
}

// Fixed operation seeds; goroutine interleavings intentionally vary under -race.
func TestGraphiteGeneratedPriorityWorkerChurn(t *testing.T) {
	oldLog := log.Writer()
	log.SetOutput(io.Discard)
	defer log.SetOutput(oldLog)
	for seed := int64(0); seed < 4096; seed++ {
		t.Run(fmt.Sprintf("seed_%04d", seed), func(t *testing.T) {
			rng := rand.New(rand.NewSource(seed))
			d := &Dispatcher{}
			var live []*WorkerSlot
			seen := map[uint32]int{}
			accepted := map[uint32]bool{}
			nextID := 0
			add := func() {
				nextID++
				w := &WorkerSlot{ID: nextID, PrioCh: make(chan []byte, 1+rng.Intn(8)), SendCh: make(chan []byte, 1)}
				d.Register(w)
				live = append(live, w)
			}
			drain := func(w *WorkerSlot) {
				for {
					select {
					case p := <-w.PrioCh:
						id := binary.LittleEndian.Uint32(p)
						seen[id]++
					default:
						return
					}
				}
			}
			for n := 1 + rng.Intn(8); n > 0; n-- {
				add()
			}
			var wg sync.WaitGroup
			wg.Add(1)
			go func() {
				defer wg.Done()
				for id := uint32(1); id <= 128; id++ {
					p := make([]byte, 32)
					binary.LittleEndian.PutUint32(p, id)
					d.mu.Lock()
					ok := d.tryPriorityLocked(p)
					d.mu.Unlock()
					if ok {
						accepted[id] = true
					}
					runtime.Gosched()
				}
			}()
			for step := 0; step < 64; step++ {
				if len(live) == 0 || rng.Intn(2) == 0 {
					add()
				} else {
					index := rng.Intn(len(live))
					w := live[index]
					d.Unregister(w)
					drain(w)
					live = append(live[:index], live[index+1:]...)
				}
				for _, w := range live {
					drain(w)
				}
				runtime.Gosched()
			}
			wg.Wait()
			for _, w := range live {
				d.Unregister(w)
				drain(w)
			}
			if len(d.workers) != 0 || len(seen) != len(accepted) {
				t.Fatalf("worker retirement lost queued ownership accepted=%d drained=%d", len(accepted), len(seen))
			}
			for id, count := range seen {
				if count != 1 || !accepted[id] {
					t.Fatal("worker retirement duplicated or fabricated ownership")
				}
			}
		})
	}
}
