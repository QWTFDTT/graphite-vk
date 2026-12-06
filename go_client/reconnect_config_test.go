package main

import (
	"context"
	"crypto/tls"
	"net"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/pion/dtls/v3"
	"github.com/pion/dtls/v3/pkg/crypto/selfsign"
)

const reconnectTestConfig = `[Interface]
PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
Address = 10.66.66.2/32
[Peer]
PublicKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
Endpoint = 127.0.0.1:9000
AllowedIPs = 0.0.0.0/0
`

func TestRequestConfigRejectsControlAndMalformedReplies(t *testing.T) {
	for _, tc := range []struct {
		name, reply         string
		valid, empty, fatal bool
	}{
		{name: "valid", reply: reconnectTestConfig, valid: true},
		{name: "NOCONF", reply: "NOCONF", empty: true},
		{name: "pong", reply: string([]byte{0xff})},
		{name: "ready", reply: "READY_OK"},
		{name: "empty", reply: ""},
		{name: "one-line", reply: "not-a-config"},
		{name: "incomplete", reply: "[Interface]\nPrivateKey = secret-do-not-log\n"},
		{name: "denied", reply: "DENIED:wrong_password", fatal: true},
		{name: "expired", reply: "DENIED:expired", fatal: true},
		{name: "device", reply: "DENIED:device_mismatch", fatal: true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			client, server := net.Pipe()
			defer client.Close()
			done := make(chan struct{})
			go func() {
				defer close(done)
				defer server.Close()
				buf := make([]byte, 1024)
				if _, e := server.Read(buf); e == nil {
					server.Write([]byte(tc.reply))
				}
			}()
			got, err := RequestConfig(client, "9000", "fixture-device", "fixture-pass")
			<-done
			if tc.valid {
				if err != nil || got != strings.TrimSpace(tc.reply) {
					t.Fatalf("valid config rejected: %v", err)
				}
				return
			}
			if tc.empty {
				if err != nil || got != "" {
					t.Fatalf("NOCONF: %v", err)
				}
				return
			}
			if err == nil || got != "" {
				t.Fatal("malformed/control reply accepted as config")
			}
			if tc.fatal && !strings.Contains(err.Error(), "FATAL_AUTH") {
				t.Fatal("fatal denial lost")
			}
			if strings.Contains(err.Error(), "secret-do-not-log") {
				t.Fatal("configuration secret leaked into error")
			}
		})
	}
}

// A real loopback TURN allocation and DTLS handshake, with no VK or production
// server traffic. Healthy transport stays open after NOCONF / bad config:
// RunSession must close it promptly so WorkerGroup can release GETCONF ownership.
func TestReconnectDTLSTURNBadConfigReleasesSession(t *testing.T) {
	addr := startTestTURN(t)
	cert, err := selfsign.GenerateSelfSigned()
	if err != nil {
		t.Fatal(err)
	}
	ln, err := dtls.Listen("udp4", &net.UDPAddr{IP: net.ParseIP("127.0.0.1")}, &dtls.Config{
		Certificates:         []tls.Certificate{cert},
		ExtendedMasterSecret: dtls.RequireExtendedMasterSecret,
		CipherSuites:         []dtls.CipherSuiteID{dtls.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256},
	})
	if err != nil {
		t.Fatal(err)
	}
	var wg sync.WaitGroup
	quit, cancel := context.WithCancel(context.Background())
	replies := make(chan string, 32)
	responseWrites := make(chan time.Time, 32)
	wg.Add(1)
	go func() {
		defer wg.Done()
		for {
			c, e := ln.Accept()
			if e != nil {
				return
			}
			wg.Add(1)
			go func(c net.Conn) {
				defer wg.Done()
				defer c.Close()
				hctx, hcancel := context.WithTimeout(quit, 10*time.Second)
				err := c.(*dtls.Conn).HandshakeContext(hctx)
				hcancel()
				if err != nil {
					return
				}
				c.SetDeadline(time.Now().Add(10 * time.Second))
				buf := make([]byte, 1024)
				if _, e := c.Read(buf); e != nil {
					return
				}
				var reply string
				select {
				case reply = <-replies:
				case <-quit.Done():
					return
				}
				// Timestamp before Write: a synchronous client can receive and
				// close before the writer goroutine is scheduled again.
				responseWrites <- time.Now()
				if _, e := c.Write([]byte(reply)); e != nil {
					return
				}
				// Successful configs also require the real server admission exchange.
				n, readErr := c.Read(buf)
				if readErr == nil && string(buf[:n]) == "READY" {
					c.Write([]byte("READY_OK"))
					c.Read(buf)
				}
			}(c)
		}
	}()
	defer func() { cancel(); ln.Close(); wg.Wait() }()
	peer := ln.Addr().(*net.UDPAddr)
	// Twenty-five genuine disconnect/reconnect cycles, not just parser calls.
	for i := 0; i < 25; i++ {
		replies <- reconnectTestConfig
		ctx, stop := context.WithTimeout(context.Background(), 10*time.Second)
		stats := &Stats{}
		d := NewDispatcherPendingTUN(ctx, stats)
		conf := make(chan string, 1)
		done := make(chan bool, 1)
		go func(i int) {
			delivered, _ := RunSession(ctx, &TurnParams{Transport: "udp", ObfsMode: "audio"}, peer, d, "9000", true, conf, 200+i,
				&Credentials{User: "u", Pass: "p", TurnURLs: []string{addr}, CacheStreamID: 900 + i}, "fixture-device", "fixture-pass", stats, nil)
			done <- delivered
		}(i)
		select {
		case config := <-conf:
			if config != strings.TrimSpace(reconnectTestConfig) {
				t.Fatal("reconnect delivered wrong config")
			}
		case <-ctx.Done():
			stop()
			t.Fatal("reconnect did not deliver config")
		}
		select {
		case <-responseWrites:
		case <-ctx.Done():
			stop()
			t.Fatal("server did not write valid config")
		}
		stop()
		select {
		case delivered := <-done:
			if !delivered {
				t.Fatal("valid reconnect lost config delivery")
			}
		case <-time.After(2 * time.Second):
			t.Fatal("STOP did not release DTLS/TURN session")
		}
		d.Shutdown()
		if stats.ActiveConnections.Load() != 0 {
			t.Fatal("disconnect leaked active worker")
		}
	}
	for i, reply := range []string{"NOCONF", string([]byte{0xff}), "READY_OK", "not-a-config"} {
		replies <- reply
		ctx, stop := context.WithTimeout(context.Background(), 10*time.Second)
		conf := make(chan string, 1)
		stats := &Stats{}
		delivered, e := RunSession(ctx, &TurnParams{Transport: "udp", ObfsMode: "audio"}, peer, nil, "9000", true, conf, 100+i,
			&Credentials{User: "u", Pass: "p", TurnURLs: []string{addr}, CacheStreamID: 800 + i}, "fixture-device", "fixture-pass", stats, nil)
		stop()
		if e == nil || delivered || len(conf) != 0 {
			t.Fatal("bad config reported ready")
		}
		var responseAt time.Time
		select {
		case responseAt = <-responseWrites:
		default:
			t.Fatalf("server never sent bad config; transport failed instead: %v", e)
		}
		if !strings.Contains(e.Error(), "config") {
			t.Fatalf("expected config failure, got %v", e)
		}
		if time.Since(responseAt) > 2*time.Second {
			t.Fatal("bad config retained healthy session / GETCONF ownership")
		}
		if stats.ActiveConnections.Load() != 0 {
			t.Fatal("worker count leaked after rejected config")
		}
	}
}
