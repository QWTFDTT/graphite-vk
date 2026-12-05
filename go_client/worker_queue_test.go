package main

import (
	"context"
	"fmt"
	"io"
	"log"
	"math/rand"
	"sync"
	"testing"
)

func queueSlot() *WorkerSlot {
	return &WorkerSlot{ID: 1, PrioCh: make(chan []byte, 32), SendCh: make(chan []byte, 128)}
}
func TestGraphiteQueueQoSBoundsBulkStarvation(t *testing.T) {
	w := queueSlot()
	q := workerPacketQueue{qos: true}
	w.SendCh <- []byte{2}
	for i := 0; i <= workerPriorityBurst; i++ {
		w.PrioCh <- []byte{1}
		p, ok := q.next(context.Background(), w)
		if !ok {
			t.Fatal("unexpected close")
		}
		if p[0] == 2 {
			return
		}
	}
	t.Fatal("bulk packet starved despite a bounded priority burst")
}
func TestGraphiteQueueCancellationWinsOverPriorityFlood(t *testing.T) {
	w := queueSlot()
	w.PrioCh <- []byte{1}
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	q := workerPacketQueue{}
	if _, ok := q.next(ctx, w); ok {
		t.Fatal("canceled writer still consumes priority traffic")
	}
}
func TestGraphiteRetiredWorkerRejectsLateControl(t *testing.T) {
	d := &Dispatcher{}
	w := queueSlot()
	d.Register(w)
	d.Unregister(w)
	if d.enqueueWorkerPriority(w, []byte{1}) {
		t.Fatal("late keepalive admitted to retired worker")
	}
}
func TestGraphiteRetirementCannotLeaveLatePriorityPacket(t *testing.T) {
	d := &Dispatcher{}
	w := queueSlot()
	d.Register(w)
	w.PrioCh <- []byte{1}
	w.SendCh <- []byte{2}
	released := map[byte]int{}
	d.retireWorkerWith(w, func(p []byte) {
		released[p[0]]++
		if p[0] == 2 {
			if !d.enqueueWorkerPriority(w, []byte{3}) {
				released[3]++
			}
		}
	})
	if len(w.PrioCh) != 0 || len(w.SendCh) != 0 || len(released) != 3 {
		t.Fatalf("teardown left packet ownership behind: priority=%d bulk=%d released=%v", len(w.PrioCh), len(w.SendCh), released)
	}
}
func TestGraphiteGeneratedWorkerQueueQoS(t *testing.T) {
	for seed := int64(0); seed < 4096; seed++ {
		t.Run(fmt.Sprintf("seed_%04d", seed), func(t *testing.T) {
			rng := rand.New(rand.NewSource(seed))
			w := queueSlot()
			q := workerPacketQueue{qos: true}
			priority, bulk := 1+rng.Intn(32), 1+rng.Intn(128)
			for i := 0; i < priority; i++ {
				w.PrioCh <- []byte{1}
			}
			for i := 0; i < bulk; i++ {
				w.SendCh <- []byte{2}
			}
			gotP, gotB, consecutive := 0, 0, 0
			for i := 0; i < priority+bulk; i++ {
				p, ok := q.next(context.Background(), w)
				if !ok {
					t.Fatal("unexpected closed queue")
				}
				if p[0] == 1 {
					gotP++
					consecutive++
				} else {
					gotB++
					consecutive = 0
				}
				if gotB < bulk && consecutive > workerPriorityBurst {
					t.Fatal("QoS bulk starvation bound exceeded")
				}
			}
			if gotP != priority || gotB != bulk {
				t.Fatal("lost or duplicated queue ownership")
			}
			ctx, cancel := context.WithCancel(context.Background())
			cancel()
			if _, ok := q.next(ctx, w); ok {
				t.Fatal("cancellation ignored")
			}
		})
	}
}
func TestGraphiteGeneratedWorkerRetirement(t *testing.T) {
	originalLog := log.Writer()
	log.SetOutput(io.Discard)
	defer log.SetOutput(originalLog)
	for seed := int64(0); seed < 4096; seed++ {
		t.Run(fmt.Sprintf("seed_%04d", seed), func(t *testing.T) {
			rng := rand.New(rand.NewSource(seed))
			d := &Dispatcher{}
			w := queueSlot()
			d.Register(w)
			var wg sync.WaitGroup
			wg.Add(1)
			accepted := 0
			released := 0
			go func() {
				defer wg.Done()
				for i := 0; i < 64; i++ {
					if d.enqueueWorkerPriority(w, []byte{1}) {
						accepted++
					}
				}
			}()
			// Registration removal races with a real producer; finish draining only after it exits.
			for n := rng.Intn(16); n > 0; n-- {
				d.mu.Lock()
				d.mu.Unlock()
			}
			d.Unregister(w)
			wg.Wait()
			drainWorkerQueues(w, func([]byte) { released++ })
			if accepted != released {
				t.Fatal("lost queue ownership during retirement")
			}
			for i := 0; i < 8; i++ {
				if d.enqueueWorkerPriority(w, []byte{2}) {
					t.Fatal("retired queue reopened")
				}
			}
			d.retireWorkerWith(w, func([]byte) { t.Fatal("double release") })
		})
	}
}

func TestGraphiteWorkerUnregisterIsIdempotent(t *testing.T) {
	d := &Dispatcher{}
	w := queueSlot()
	d.Register(w)
	d.Unregister(w)
	d.rrCount = 7
	d.Unregister(w)
	if d.rrCount != 7 {
		t.Fatal("duplicate unregister changed unrelated scheduling state")
	}
}
