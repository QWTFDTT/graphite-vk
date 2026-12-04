package main

import (
	"bytes"
	"fmt"
	"testing"
)

func TestGraphiteReusableWrapRoundTrip(t *testing.T) {
	key := bytes.Repeat([]byte{0x31}, 32)
	for _, mode := range []string{"audio", "video"} {
		cfg, err := NewObfsConfig(mode)
		if err != nil {
			t.Fatal(err)
		}
		state, err := NewObfsState()
		if err != nil {
			t.Fatal(err)
		}
		scratch := make([]byte, 0, 2048)
		for _, size := range []int{1, 64, 128, 1100, 1600, 37, 1600} {
			t.Run(fmt.Sprintf("%s/%d", mode, size), func(t *testing.T) {
				plain := bytes.Repeat([]byte{0x7a}, size)
				wire, err := obfsWrapPacketInto(scratch, key, plain, cfg, state)
				if err != nil {
					t.Fatal(err)
				}
				if &wire[0] != &scratch[:cap(scratch)][0] {
					t.Fatal("scratch buffer not reused")
				}
				decoded := make([]byte, size)
				n, err := obfsUnwrapPacket(key, wire, decoded)
				if err != nil || n != size || !bytes.Equal(plain, decoded) {
					t.Fatalf("roundtrip: n=%d err=%v", n, err)
				}
				wire[rtpHeaderLenLegacy] ^= 1
				if _, err := obfsUnwrapPacket(key, wire, decoded); err == nil {
					t.Fatal("tampered ciphertext accepted")
				}
				scratch = wire[:0]
			})
		}
	}
}

func TestGraphiteReusableWrapGrowsAndPreservesNonceUniqueness(t *testing.T) {
	key := bytes.Repeat([]byte{0x32}, 32)
	cfg, _ := NewObfsConfig("video")
	state, _ := NewObfsState()
	seen := map[string]bool{}
	var scratch []byte
	for i := 0; i < 10000; i++ {
		wire, err := obfsWrapPacketInto(scratch, key, bytes.Repeat([]byte{1}, 1+i%1600), cfg, state)
		if err != nil {
			t.Fatal(err)
		}
		nonce := string(wire[2:12])
		if seen[nonce] {
			t.Fatal("repeated nonce")
		}
		seen[nonce] = true
		scratch = wire[:0]
	}
}

var graphiteWrapSink []byte

func BenchmarkGraphiteWrap(b *testing.B) {
	for _, reuse := range []bool{false, true} {
		b.Run(fmt.Sprintf("reuse=%v", reuse), func(b *testing.B) {
			key := bytes.Repeat([]byte{0x33}, 32)
			payload := bytes.Repeat([]byte{0x44}, 1100)
			cfg, _ := NewObfsConfig("audio")
			state, _ := NewObfsState()
			var scratch []byte
			b.ReportAllocs()
			b.SetBytes(int64(len(payload)))
			b.ResetTimer()
			for i := 0; i < b.N; i++ {
				var wire []byte
				var err error
				if reuse {
					wire, err = obfsWrapPacketInto(scratch, key, payload, cfg, state)
					scratch = wire[:0]
				} else {
					wire, err = obfsWrapPacket(key, payload, cfg, state)
				}
				if err != nil {
					b.Fatal(err)
				}
				graphiteWrapSink = wire
			}
		})
	}
}
