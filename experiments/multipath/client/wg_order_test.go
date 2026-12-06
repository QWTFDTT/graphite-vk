package main

import (
	"encoding/binary"
	"testing"
	"time"
)

func orderPacket(key uint32, n uint64) []byte {
	p := make([]byte, 32)
	binary.LittleEndian.PutUint32(p, 4)
	binary.LittleEndian.PutUint32(p[4:], key)
	binary.LittleEndian.PutUint64(p[8:], n)
	return p
}
func TestWGOrderGapAndTimeout(t *testing.T) {
	b := newWGOrderBuffer(20 * time.Millisecond)
	now := time.Now()
	var got []uint64
	emit := func(p []byte) { got = append(got, binary.LittleEndian.Uint64(p[8:])) }
	for _, n := range []uint64{0, 3, 2, 1, 4} {
		b.push(orderPacket(1, n), now, emit)
	}
	for i, n := range got {
		if n != uint64(i) {
			t.Fatalf("not in order: %v", got)
		}
	}
	if b.size != 0 {
		t.Fatal("pending leak")
	}
	b.push(orderPacket(1, 7), now, emit)
	b.tick(now.Add(19*time.Millisecond), emit)
	if len(got) != 5 {
		t.Fatal("gap released too soon")
	}
	b.tick(now.Add(20*time.Millisecond), emit)
	if len(got) != 6 || got[5] != 7 || b.size != 0 {
		t.Fatal("loss caused stall")
	}
	b.push(orderPacket(1, 5), now, emit)
	if got[len(got)-1] != 5 {
		t.Fatal("late packet incorrectly filtered before WG authentication")
	}
}
func TestWGOrderControlDuplicateAndKeyRotation(t *testing.T) {
	b := newWGOrderBuffer(time.Millisecond)
	count := 0
	emit := func([]byte) { count++ }
	now := time.Now()
	b.push([]byte{1, 0, 0, 0}, now, emit)
	if count != 1 {
		t.Fatal("handshake delayed")
	}
	b.push(orderPacket(1, 0), now, emit)
	b.push(orderPacket(1, 2), now, emit)
	b.push(orderPacket(1, 2), now, emit)
	if count != 3 {
		t.Fatal("duplicate must reach WG validation")
	}
	for i := uint32(2); i < 10; i++ {
		b.push(orderPacket(i, 0), now, emit)
	}
	if len(b.streams) > 4 {
		t.Fatal("unbounded key states")
	}
	b.close(func([]byte) { count++ })
	if b.size != 0 {
		t.Fatal("shutdown leak")
	}
}
func TestWGOrderBoundedMemoryAndForgedCounters(t *testing.T) {
	b := newWGOrderBuffer(time.Second)
	now := time.Now()
	emit := func([]byte) {}
	b.push(orderPacket(1, 0), now, emit)
	for n := uint64(2); n < 2000; n++ {
		b.push(orderPacket(1, n), now, emit)
		if b.size > 512 {
			t.Fatal("unbounded packets")
		}
	}
	b.push(orderPacket(1, ^uint64(0)), now, emit)
	b.push(orderPacket(1, 1<<63), now, emit)
	if b.size > 512 {
		t.Fatal("forged counter expanded memory")
	}
	released := 0
	before := b.size
	b.close(func([]byte) { released++ })
	if released != before {
		t.Fatal("packet ownership leak")
	}
}
