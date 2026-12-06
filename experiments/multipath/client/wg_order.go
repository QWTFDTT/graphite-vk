package main

// A bounded scheduling buffer only. It never decrypts, rewrites, authenticates
// or suppresses WireGuard replay checks. Late/duplicate packets still reach WG.
import (
	"encoding/binary"
	"sort"
	"time"
)

type wgOrderState struct {
	next    uint64
	waiting time.Time
	pending map[uint64][]byte
	last    time.Time
}
type wgOrderBuffer struct {
	delay                         time.Duration
	streams                       map[uint32]*wgOrderState
	size                          int
	queued, expired, late, capped uint64
}

func newWGOrderBuffer(delay time.Duration) *wgOrderBuffer {
	return &wgOrderBuffer{delay: delay, streams: make(map[uint32]*wgOrderState)}
}
func wireGuardOrderHeader(p []byte) (uint32, uint64, bool) {
	if len(p) < 32 || binary.LittleEndian.Uint32(p[:4]) != 4 {
		return 0, 0, false
	}
	counter := binary.LittleEndian.Uint64(p[8:16])
	if counter == ^uint64(0) {
		return 0, 0, false
	}
	return binary.LittleEndian.Uint32(p[4:8]), counter, true
}
func (b *wgOrderBuffer) flush(s *wgOrderState, emit func([]byte)) {
	keys := make([]uint64, 0, len(s.pending))
	for n := range s.pending {
		keys = append(keys, n)
	}
	sort.Slice(keys, func(i, j int) bool { return keys[i] < keys[j] })
	for _, n := range keys {
		emit(s.pending[n])
		delete(s.pending, n)
		b.size--
		if n >= s.next {
			s.next = n + 1
		}
	}
	s.waiting = time.Time{}
}
func (b *wgOrderBuffer) tick(now time.Time, emit func([]byte)) {
	for _, s := range b.streams {
		if !s.waiting.IsZero() && now.Sub(s.waiting) >= b.delay {
			b.expired++
			b.flush(s, emit)
		}
	}
}
func (b *wgOrderBuffer) push(p []byte, now time.Time, emit func([]byte)) {
	b.tick(now, emit)
	receiver, n, ok := wireGuardOrderHeader(p)
	if !ok {
		emit(p)
		return
	}
	s := b.streams[receiver]
	if s == nil {
		if len(b.streams) >= 4 {
			var victim uint32
			var oldest time.Time
			for k, v := range b.streams {
				if oldest.IsZero() || v.last.Before(oldest) {
					victim = k
					oldest = v.last
				}
			}
			b.flush(b.streams[victim], emit)
			delete(b.streams, victim)
		}
		b.streams[receiver] = &wgOrderState{next: n + 1, pending: make(map[uint64][]byte), last: now}
		emit(p)
		return
	}
	s.last = now
	if n < s.next {
		b.late++
		emit(p)
		return
	}
	if n == s.next {
		emit(p)
		s.next++
		for {
			packet, found := s.pending[s.next]
			if !found {
				break
			}
			delete(s.pending, s.next)
			b.size--
			s.next++
			emit(packet)
		}
		if len(s.pending) == 0 {
			s.waiting = time.Time{}
		}
		return
	}
	// Never let a forged far-future counter pin the buffer or overflow arithmetic.
	if n-s.next > 8192 {
		emit(p)
		return
	}
	if _, duplicate := s.pending[n]; duplicate {
		emit(p)
		return
	}
	if b.size >= 512 {
		b.capped++
		for _, state := range b.streams {
			b.flush(state, emit)
		}
		// Capacity flushing may have made this packet contiguous. Re-evaluate
		// against the advanced cursor instead of needlessly waiting a window.
		b.push(p, now, emit)
		return
	}
	s.pending[n] = p
	b.size++
	b.queued++
	if s.waiting.IsZero() {
		s.waiting = now
	}
}
func (b *wgOrderBuffer) close(release func([]byte)) {
	for _, s := range b.streams {
		for _, p := range s.pending {
			release(p)
		}
	}
	b.streams = nil
	b.size = 0
}
