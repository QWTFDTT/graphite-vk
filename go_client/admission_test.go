package main

import (
	"context"
	"errors"
	"io"
	"net"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"crypto/tls"
	"github.com/pion/dtls/v3"
	"github.com/pion/dtls/v3/pkg/crypto/selfsign"
)

func TestWorkerGenerationStableSlotsIncreasingAttempts(t *testing.T) {
	if len(transportGeneration) < 16 || len(transportGeneration) > 64 {
		t.Fatal("invalid session generation")
	}
	seen := map[string]bool{}
	var mu sync.Mutex
	var wg sync.WaitGroup
	for i := 0; i < 100; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			ref := workerGenerationRef(777)
			parts := strings.Split(ref, ":")
			if len(parts) != 3 || parts[0] != "W1" || parts[1] != "778" {
				t.Error("invalid slot format")
				return
			}
			n, e := strconv.ParseUint(parts[2], 10, 64)
			if e != nil || n == 0 {
				t.Error("invalid attempt")
			}
			mu.Lock()
			defer mu.Unlock()
			if seen[ref] {
				t.Error("duplicate attempt")
			}
			seen[ref] = true
		}()
	}
	wg.Wait()
	if len(seen) != 100 {
		t.Fatal("lost attempt")
	}
}

func TestGenerationMetadataPreservesLegacyFields(t *testing.T) {
	c, s := net.Pipe()
	defer c.Close()
	defer s.Close()
	done := make(chan string, 1)
	go func() {
		b := make([]byte, 4096)
		n, _ := s.Read(b)
		done <- string(b[:n])
		s.Write([]byte(reconnectTestConfig))
	}()
	_, err := RequestConfig(c, "9000", "device", "secret", transportGeneration, "W1:8:3")
	if err != nil {
		t.Fatal(err)
	}
	fields := strings.Split(strings.TrimPrefix(<-done, "GETCONF:"), "|")
	if len(fields) != 6 || fields[0] != "9000" || fields[1] != "device" || fields[2] != "secret" || fields[3] != "" || fields[4] != transportGeneration || fields[5] != "W1:8:3" {
		t.Fatal("generation header incompatible with installed server")
	}
}

func TestReadyRejectsDenialsAndControlFrames(t *testing.T) {
	for _, reply := range []string{"READY_OK", "DENIED:worker_limit", "DENIED:wrong_password", "DENIED:expired", "DENIED:device_mismatch", "POLICY:max_workers=8", "secret-do-not-log"} {
		t.Run(reply, func(t *testing.T) {
			c, s := net.Pipe()
			defer c.Close()
			defer s.Close()
			go func() {
				b := make([]byte, 64)
				n, _ := s.Read(b)
				if string(b[:n]) != "READY" {
					return
				}
				s.Write([]byte(reply))
			}()
			err := RequestReady(c)
			if reply == "READY_OK" {
				if err != nil {
					t.Fatal(err)
				}
				return
			}
			if err == nil {
				t.Fatal("non-admitted path accepted")
			}
			if strings.Contains(err.Error(), "secret-do-not-log") {
				t.Fatal("secret leaked")
			}
			if reply == "DENIED:worker_limit" {
				var capacity *WorkerAdmissionError
				if !errors.As(err, &capacity) || strings.Contains(err.Error(), "FATAL_AUTH") {
					t.Fatal("capacity misreported as bad password")
				}
			}
		})
	}
}

func TestRawReadinessUsesCompatiblePong(t *testing.T) {
	c, s := net.Pipe()
	defer c.Close()
	defer s.Close()
	go func() {
		b := make([]byte, 64)
		n, _ := s.Read(b)
		if n != keepaliveMinSize || b[0] != keepaliveByte {
			return
		}
		s.Write([]byte{keepaliveByte})
	}()
	if err := RequestRawReady(c); err != nil {
		t.Fatal(err)
	}
}

// Real TCP TURN + DTLS. A valid config alone must neither publish Android's
// config nor count the path while the server is withholding admission.
func TestReconnectWaitsForPositiveAdmission(t *testing.T) {
	relay := startReconnectTCPRelay(t)
	cert, err := selfsign.GenerateSelfSigned()
	if err != nil {
		t.Fatal(err)
	}
	ln, err := dtls.Listen("udp4", &net.UDPAddr{IP: net.ParseIP("127.0.0.1")}, &dtls.Config{Certificates: []tls.Certificate{cert}, ExtendedMasterSecret: dtls.RequireExtendedMasterSecret, CipherSuites: []dtls.CipherSuiteID{dtls.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256}})
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	gate := make(chan struct{})
	received := make(chan struct{})
	serverDone := make(chan struct{})
	var server net.Conn
	var serverMu sync.Mutex
	defer func() {
		cancel()
		ln.Close()
		serverMu.Lock()
		if server != nil {
			server.Close()
		}
		serverMu.Unlock()
		<-serverDone
	}()
	go func() {
		defer close(serverDone)
		c, e := ln.Accept()
		if e != nil {
			return
		}
		serverMu.Lock()
		server = c
		serverMu.Unlock()
		defer c.Close()
		c.SetDeadline(time.Now().Add(10 * time.Second))
		b := make([]byte, 4096)
		if _, e = c.Read(b); e != nil {
			return
		}
		if _, e = c.Write([]byte(reconnectTestConfig)); e != nil {
			return
		}
		n, e := c.Read(b)
		if e != nil || string(b[:n]) != "READY" {
			return
		}
		close(received)
		select {
		case <-gate:
		case <-ctx.Done():
			return
		}
		if _, e = c.Write([]byte("READY_OK")); e != nil {
			return
		}
		io.Copy(io.Discard, c)
	}()
	stats := &Stats{}
	d := NewDispatcherPendingTUN(ctx, stats)
	defer d.Shutdown()
	config := make(chan string, 1)
	done := make(chan error, 1)
	go func() {
		_, e := RunSession(ctx, &TurnParams{Transport: "tcp"}, ln.Addr().(*net.UDPAddr), d, "9000", true, config, 901, &Credentials{User: "u", Pass: "p", TurnURLs: []string{relay}, CacheStreamID: 9901}, "fixture-device", "fixture-pass", stats, nil)
		done <- e
	}()
	select {
	case <-received:
	case e := <-done:
		t.Fatalf("session failed before readiness: %v", e)
	case <-ctx.Done():
		t.Fatal("READY not requested")
	}
	if stats.ActiveConnections.Load() != 0 {
		t.Fatal("unadmitted worker counted active")
	}
	select {
	case <-config:
		t.Fatal("config published before server admission")
	default:
	}
	d.mu.Lock()
	n := len(d.workers)
	d.mu.Unlock()
	if n != 0 {
		t.Fatal("unadmitted path accepted user traffic")
	}
	close(gate)
	select {
	case <-config:
	case <-ctx.Done():
		t.Fatal("admitted config not delivered")
	}
	deadline := time.Now().Add(time.Second)
	for stats.ActiveConnections.Load() != 1 && time.Now().Before(deadline) {
		time.Sleep(time.Millisecond)
	}
	if stats.ActiveConnections.Load() != 1 {
		t.Fatal("admitted worker not counted")
	}
	cancel()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("STOP did not join admitted path")
	}
	if stats.ActiveConnections.Load() != 0 {
		t.Fatal("worker count retained after STOP")
	}
}
