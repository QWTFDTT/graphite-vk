package main

import (
	"bytes"
	"encoding/binary"
	"fmt"
	"math/rand"
	"testing"
	"time"
)

func TestGraphiteOrderCapFlushDoesNotDelayNowContiguousPacket(t *testing.T) {
	b := newWGOrderBuffer(time.Second)
	now := time.Now()
	var got []uint64
	emit := func(p []byte) { got = append(got, binary.LittleEndian.Uint64(p[8:16])) }
	b.push(orderPacket(1, 0), now, emit)
	for n := uint64(2); n <= 513; n++ {
		b.push(orderPacket(1, n), now, emit)
	}
	if b.size != 512 {
		t.Fatal("fixture did not fill buffer")
	}
	b.push(orderPacket(1, 514), now, emit)
	if b.size != 0 || got[len(got)-1] != 514 {
		t.Fatalf("contiguous packet unnecessarily delayed after capacity flush: pending=%d last_emitted=%d", b.size, got[len(got)-1])
	}
}

func TestGraphiteGeneratedOrderPermutations(t *testing.T) {
	for seed := int64(0); seed < 4096; seed++ {
		t.Run(fmt.Sprintf("seed_%04d", seed), func(t *testing.T) {
			rng := rand.New(rand.NewSource(seed))
			b := newWGOrderBuffer(time.Second)
			now := time.Now()
			n := 2 + rng.Intn(160)
			var got []uint64
			emit := func(p []byte) { got = append(got, binary.LittleEndian.Uint64(p[8:16])) }
			b.push(orderPacket(1, 0), now, emit)
			for _, index := range rng.Perm(n) {
				b.push(orderPacket(1, uint64(index+1)), now, emit)
			}
			if b.size != 0 || len(got) != n+1 {
				t.Fatalf("lost/stalled packets pending=%d delivered=%d expected=%d", b.size, len(got), n+1)
			}
			for i, counter := range got {
				if counter != uint64(i) {
					t.Fatal("failed to reconstruct lossless permutation")
				}
			}
		})
	}
}

func TestGraphiteGeneratedOrderOwnershipAndBounds(t *testing.T) {
	for seed := int64(0); seed < 4096; seed++ {
		t.Run(fmt.Sprintf("seed_%04d", seed), func(t *testing.T) {
			rng := rand.New(rand.NewSource(seed))
			delay := time.Duration(1+rng.Intn(40)) * time.Millisecond
			b := newWGOrderBuffer(delay)
			now := time.Now()
			originals := map[*byte][]byte{}
			seen := map[*byte]int{}
			consume := func(p []byte) {
				key := &p[0]
				want, ok := originals[key]
				if !ok || !bytes.Equal(p, want) {
					t.Fatal("buffer changed bytes or emitted foreign ownership")
				}
				seen[key]++
				if seen[key] > 1 {
					t.Fatal("packet emitted/released more than once")
				}
			}
			count := 32 + rng.Intn(128)
			for i := 0; i < count; i++ {
				p := make([]byte, 64)
				binary.LittleEndian.PutUint32(p, 4)
				binary.LittleEndian.PutUint32(p[4:], uint32(rng.Intn(6)))
				counter := uint64(rng.Intn(200))
				switch rng.Intn(16) {
				case 0:
					counter = ^uint64(0)
				case 1:
					counter = 1 << 63
				case 2:
					p[0] = 1
				case 3:
					p = p[:1+rng.Intn(31)]
				}
				if len(p) >= 16 {
					binary.LittleEndian.PutUint64(p[8:16], counter)
				}
				if len(p) > 24 {
					binary.LittleEndian.PutUint32(p[20:24], uint32(i))
				}
				originals[&p[0]] = append([]byte(nil), p...)
				now = now.Add(time.Duration(rng.Intn(3)) * time.Millisecond)
				b.push(p, now, consume)
				total := 0
				for _, state := range b.streams {
					total += len(state.pending)
				}
				if b.size != total || b.size > 512 || len(b.streams) > 4 {
					t.Fatal("memory/state accounting violated")
				}
			}
			b.tick(now.Add(delay+time.Millisecond), consume)
			if b.size != 0 {
				t.Fatal("gap timeout failed to drain pending packets")
			}
			b.close(consume)
			b.close(consume)
			if len(seen) != len(originals) {
				t.Fatalf("ownership leak: input=%d released=%d", len(originals), len(seen))
			}
		})
	}
}
