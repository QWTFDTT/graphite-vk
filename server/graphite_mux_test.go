package main

import (
	"errors"
	"net"
	"os"
	"sync"
	"testing"
	"time"
)

func graphiteMuxFixture(t *testing.T) (*net.UDPConn, func(string, string) *graphiteMuxPath) {
	t.Helper()
	l, e := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if e != nil {
		t.Fatal(e)
	}
	t.Cleanup(func() { l.Close() })
	return l, func(owner, dev string) *graphiteMuxPath {
		t.Helper()
		c, e := acquireGraphiteMux(owner, dev, l.LocalAddr().String())
		if e != nil {
			t.Fatal(e)
		}
		t.Cleanup(func() { c.Close() })
		return c.(*graphiteMuxPath)
	}
}
func TestGraphiteMuxStableSourceAndEightPaths(t *testing.T) {
	l, attach := graphiteMuxFixture(t)
	var paths []*graphiteMuxPath
	endpoint := ""
	for i := 0; i < 8; i++ {
		p := attach("owner-a", "device-a")
		paths = append(paths, p)
		if _, e := p.Write([]byte{byte(i)}); e != nil {
			t.Fatal(e)
		}
		l.SetReadDeadline(time.Now().Add(time.Second))
		b := make([]byte, 64)
		_, addr, e := l.ReadFromUDP(b)
		if e != nil {
			t.Fatal(e)
		}
		if endpoint != "" && addr.String() != endpoint {
			t.Fatal("source port churn")
		}
		endpoint = addr.String()
	}
	for i := 0; i < 8*graphiteMuxChunk; i++ {
		paths[0].relay.dispatch([]byte("data"))
	}
	for i, p := range paths {
		if len(p.packets) != graphiteMuxChunk {
			t.Fatalf("path %d received %d", i, len(p.packets))
		}
	}
}
func TestGraphiteMuxSeparationAndFullQueue(t *testing.T) {
	_, attach := graphiteMuxFixture(t)
	a := attach("alice", "phone")
	b := attach("alice", "phone")
	c := attach("bob", "phone")
	d := attach("alice", "other-phone")
	if a.relay != b.relay || a.relay == c.relay || a.relay == d.relay {
		t.Fatal("invalid access/device isolation")
	}
	for len(a.packets) < cap(a.packets) {
		a.packets <- []byte("busy")
	}
	a.relay.dispatch([]byte("good"))
	if len(b.packets) != 1 || len(c.packets) != 0 || len(d.packets) != 0 {
		t.Fatal("blocked path not skipped or cross-device leak")
	}
}
func TestGraphiteMuxDeadlinesCloseAndBufferOwnership(t *testing.T) {
	_, attach := graphiteMuxFixture(t)
	a := attach("owner", "phone")
	a.SetReadDeadline(time.Now().Add(5 * time.Millisecond))
	if _, e := a.Read(make([]byte, 64)); !errors.Is(e, os.ErrDeadlineExceeded) {
		t.Fatalf("deadline: %v", e)
	}
	a.SetReadDeadline(time.Time{})
	packet := []byte("original")
	a.relay.dispatch(packet)
	packet[0] = 'X'
	b := make([]byte, 64)
	n, e := a.Read(b)
	if e != nil || string(b[:n]) != "original" {
		t.Fatal("packet aliasing")
	}
	done := make(chan error, 1)
	go func() { _, e := a.Read(b); done <- e }()
	a.Close()
	a.Close()
	select {
	case e := <-done:
		if !errors.Is(e, net.ErrClosed) {
			t.Fatal(e)
		}
	case <-time.After(time.Second):
		t.Fatal("close did not unblock read")
	}
	if _, e := a.Write([]byte("retired")); !errors.Is(e, net.ErrClosed) {
		t.Fatal("closed path can write")
	}
}
func TestGraphiteMuxConcurrentLifecycle(t *testing.T) {
	_, attach := graphiteMuxFixture(t)
	first := attach("owner", "phone")
	var wg sync.WaitGroup
	wg.Add(1)
	go func() {
		defer wg.Done()
		for i := 0; i < 1000; i++ {
			first.relay.dispatch([]byte("packet"))
		}
	}()
	for i := 0; i < 100; i++ {
		p := attach("owner", "phone")
		p.Close()
	}
	wg.Wait()
}
