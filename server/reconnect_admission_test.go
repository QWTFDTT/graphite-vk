package main

import (
	"bytes"
	"context"
	"io"
	"net"
	"sync"
	"testing"
	"time"
)

func TestProxyCancellationCannotBeUndoneByLateDeadline(t *testing.T) {
	c, cp := net.Pipe()
	w, wp := net.Pipe()
	defer cp.Close()
	defer wp.Close()
	ctx, cancel := context.WithCancel(context.Background())
	stop := closeProxyOnCancel(ctx, c, w)
	defer stop()
	cancel()
	// Re-arm a long read deadline after cancellation, as the old proxy could.
	for _, conn := range []net.Conn{c, w} {
		conn.SetReadDeadline(time.Now().Add(30 * time.Minute))
	}
	for _, peer := range []net.Conn{cp, wp} {
		peer.SetReadDeadline(time.Now().Add(time.Second))
		_, err := peer.Read(make([]byte, 1))
		if err != io.EOF {
			t.Fatalf("transport not irreversibly closed: %v", err)
		}
	}
}

// Exercise the real authenticated server handler at one call/eight paths,
// including its quota and a blocked WG downlink. No production sockets or data.
func TestRepeatedEightWorkerDisconnectReleasesServerCapacity(t *testing.T) {
	e := graphiteTestDB(t)
	e.CallLimit = 1
	e.WorkersPerCall = 8
	e.DeviceID = "reconnect-fixture"
	sink, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.ParseIP("127.0.0.1")})
	if err != nil {
		t.Fatal(err)
	}
	defer sink.Close()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	var wg sync.WaitGroup
	var clients []net.Conn
	t.Cleanup(func() {
		cancel()
		for _, c := range clients {
			c.Close()
		}
		wg.Wait()
	})
	for cycle := 0; cycle < 25; cycle++ {
		current := make([]net.Conn, 0, 8)
		done := make(chan struct{}, 8)
		for id := 0; id < 8; id++ {
			c, s := net.Pipe()
			clients = append(clients, c)
			current = append(current, c)
			binding := wrapConnectionBindingID(s.LocalAddr(), s.RemoteAddr())
			wrapCredentialBindings.Store(binding, "pass:"+wrapKeyID("alice-access"))
			wg.Add(1)
			go func() {
				defer wg.Done()
				defer s.Close()
				handleConn(ctx, s, sink.LocalAddr().String(), nil, nil)
				done <- struct{}{}
			}()
			c.SetDeadline(time.Now().Add(2 * time.Second))
			if _, err = c.Write([]byte("AUTH:reconnect-fixture|alice-access")); err != nil {
				t.Fatal(err)
			}
			if _, err = c.Write([]byte("READY")); err != nil {
				t.Fatal(err)
			}
			b := make([]byte, 64)
			n, err := c.Read(b)
			if err != nil || string(b[:n]) != "READY_OK" {
				t.Fatalf("cycle %d path %d not admitted: %q %v", cycle, id, b[:n], err)
			}
			if _, err = c.Write(bytes.Repeat([]byte{0xff}, 25)); err != nil {
				t.Fatal(err)
			}
			n, err = c.Read(b)
			if err != nil || n != 1 || b[0] != 0xff {
				t.Fatalf("first keepalive not acknowledged: %v", err)
			}
		}
		for _, c := range current {
			c.Close()
		}
		deadline := time.NewTimer(2 * time.Second)
		for id := 0; id < 8; id++ {
			select {
			case <-done:
			case <-deadline.C:
				t.Fatalf("cycle %d retained old worker/slot", cycle)
			}
		}
		deadline.Stop()
		graphiteWorkerSlots <- struct{}{}
		remaining := graphiteWorkerCounts["alice-access"]
		<-graphiteWorkerSlots
		if remaining != 0 {
			t.Fatalf("cycle %d retained %d quota slots", cycle, remaining)
		}
	}
	wrapCredentialBindings.Delete(wrapConnectionBindingID(clients[0].LocalAddr(), clients[0].RemoteAddr()))
}
