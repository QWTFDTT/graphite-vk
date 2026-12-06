package main

import (
	"bytes"
	"context"
	"fmt"
	"net"
	"strings"
	"sync"
	"testing"
	"time"
)

// Portable regression: on 1.2.7's old handler, generation two admits only the
// two spare paths and the third is DENIED:worker_limit. Every admitted path here
// also echoes an application datagram, not merely READY or a UI counter.
func TestHandlerRestoresAll32WorkersWithoutWaitingForOldCleanup(t *testing.T) {
	e := graphiteTestDB(t)
	e.CallLimit = 4
	e.WorkersPerCall = 8
	e.DeviceID = fmt.Sprintf("handler-phone-%d", time.Now().UnixNano())
	_, pub, err := generateKeyPair()
	if err != nil {
		t.Fatal(err)
	}
	keys := &wgKeys{serverPublic: pub}
	sink, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.ParseIP("127.0.0.1")})
	if err != nil {
		t.Fatal(err)
	}
	defer sink.Close()
	go func() {
		b := make([]byte, 2048)
		for {
			n, a, e := sink.ReadFromUDP(b)
			if e != nil {
				return
			}
			sink.WriteToUDP(b[:n], a)
		}
	}()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	var wg sync.WaitGroup
	clients := []net.Conn{}
	t.Cleanup(func() {
		cancel()
		for _, c := range clients {
			c.Close()
		}
		wg.Wait()
	})
	sessionPrefix := fmt.Sprintf("handler-%016x", time.Now().UnixNano())
	for round := 1; round <= 3; round++ {
		generation := fmt.Sprintf("%s-%d", sessionPrefix, round)
		for slot := 1; slot <= 32; slot++ {
			c, s := net.Pipe()
			clients = append(clients, c)
			binding := wrapConnectionBindingID(s.LocalAddr(), s.RemoteAddr())
			wrapCredentialBindings.Store(binding, "pass:"+wrapKeyID("alice-access"))
			wg.Add(1)
			go func() { defer wg.Done(); defer s.Close(); handleConn(ctx, s, sink.LocalAddr().String(), nil, keys) }()
			c.SetDeadline(time.Now().Add(4 * time.Second))
			header := fmt.Sprintf("GETCONF:9000|%s|alice-access||%s|W1:%d:1", e.DeviceID, generation, slot)
			if _, err = c.Write([]byte(header)); err != nil {
				t.Fatal(err)
			}
			b := make([]byte, 4096)
			n, err := c.Read(b)
			if err != nil || !strings.HasPrefix(string(b[:n]), "[Interface]") {
				t.Fatalf("round %d slot %d config rejected: %v", round, slot, err)
			}
			if _, err = c.Write([]byte("READY")); err != nil {
				t.Fatal(err)
			}
			n, err = c.Read(b)
			if err != nil || string(b[:n]) != "READY_OK" {
				t.Fatalf("round %d slot %d restoration stopped at two spare slots: %q %v", round, slot, b[:n], err)
			}
			payload := []byte{1, byte(round), byte(slot), 4, 5, 6, 7, 8}
			if _, err = c.Write(payload); err != nil {
				t.Fatal(err)
			}
			n, err = c.Read(b)
			if err != nil || !bytes.Equal(payload, b[:n]) {
				t.Fatalf("round %d slot %d has no traffic: %v", round, slot, err)
			}
			c.SetDeadline(time.Time{})
		}
		graphiteWorkerSlots <- struct{}{}
		count := graphiteWorkerCounts["alice-access"]
		<-graphiteWorkerSlots
		if count != 32 {
			t.Fatalf("round %d counts %d instead of 32", round, count)
		}
	}
	wrapCredentialBindings.Delete(wrapConnectionBindingID(clients[0].LocalAddr(), clients[0].RemoteAddr()))
}
