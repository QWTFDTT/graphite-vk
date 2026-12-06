package main

import "context"

// workerPacketQueue owns selection state for a single transport writer.
// qos is experimental; the shipping/default discipline remains strict priority.
type workerPacketQueue struct {
	qos         bool
	priorityRun int
}

const workerPriorityBurst = 8

func (q *workerPacketQueue) next(ctx context.Context, slot *WorkerSlot) ([]byte, bool) {
	if ctx.Err() != nil {
		return nil, false
	}
	notePriority := func() {
		if q.qos && q.priorityRun < workerPriorityBurst {
			q.priorityRun++
		}
	}
	if q.qos && q.priorityRun >= workerPriorityBurst {
		select {
		case p, ok := <-slot.SendCh:
			q.priorityRun = 0
			return p, ok
		default:
		}
	}
	select {
	case p, ok := <-slot.PrioCh:
		notePriority()
		return p, ok
	default:
	}
	select {
	case <-ctx.Done():
		return nil, false
	case p, ok := <-slot.PrioCh:
		notePriority()
		return p, ok
	case p, ok := <-slot.SendCh:
		q.priorityRun = 0
		return p, ok
	}
}

// enqueueWorkerPriority is the single admission path for keepalive producers.
func (d *Dispatcher) enqueueWorkerPriority(slot *WorkerSlot, p []byte) bool {
	d.mu.Lock()
	defer d.mu.Unlock()
	for _, active := range d.workers {
		if active == slot {
			select {
			case slot.PrioCh <- p:
				return true
			default:
				return false
			}
		}
	}
	return false
}

func drainWorkerQueues(slot *WorkerSlot, release func([]byte)) {
	priority, bulk := slot.PrioCh, slot.SendCh
	for priority != nil {
		select {
		case p, ok := <-priority:
			if !ok {
				priority = nil
			} else {
				release(p)
			}
		default:
			priority = nil
		}
	}
	for bulk != nil {
		select {
		case p, ok := <-bulk:
			if !ok {
				bulk = nil
			} else {
				release(p)
			}
		default:
			bulk = nil
		}
	}
}
func (d *Dispatcher) retireWorkerWith(slot *WorkerSlot, release func([]byte)) {
	d.Unregister(slot)
	drainWorkerQueues(slot, release)
}
func (d *Dispatcher) retireWorker(slot *WorkerSlot) { d.retireWorkerWith(slot, putPktBuf) }
