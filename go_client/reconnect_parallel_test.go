package main

import (
	"bytes"
	"context"
	"crypto/tls"
	"fmt"
	"net"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/pion/dtls/v3"
	"github.com/pion/dtls/v3/pkg/crypto/selfsign"
	dtlsnet "github.com/pion/dtls/v3/pkg/net"
	pionudp "github.com/pion/transport/v4/udp"
	"github.com/pion/turn/v5"
)

// The same packet-listener topology as the production server, with a fixed
// test-only key; no VK account or production endpoint is contacted.
type reconnectWrappedListener struct {
	dtlsnet.PacketListener
	key []byte
}

func (l *reconnectWrappedListener) Accept() (net.PacketConn, net.Addr, error) {
	pc, addr, err := l.PacketListener.Accept()
	if err != nil {
		return nil, nil, err
	}
	cfg, err := NewObfsConfig("audio")
	if err != nil {
		pc.Close()
		return nil, nil, err
	}
	state, err := NewObfsState()
	if err != nil {
		pc.Close()
		return nil, nil, err
	}
	return &reconnectWrappedConn{PacketConn: pc, key: l.key, cfg: cfg, state: state}, addr, nil
}

type reconnectWrappedConn struct {
	net.PacketConn
	key   []byte
	cfg   *ObfsConfig
	state *ObfsState
	mu    sync.Mutex
}

func (c *reconnectWrappedConn) ReadFrom(p []byte) (int, net.Addr, error) {
	wire := make([]byte, len(p)+rtpHeaderLenFull+16+255)
	for {
		n, addr, err := c.PacketConn.ReadFrom(wire)
		if err != nil {
			return 0, addr, err
		}
		m, err := obfsUnwrapPacket(c.key, wire[:n], p)
		if err == nil {
			return m, addr, nil
		}
	}
}
func (c *reconnectWrappedConn) WriteTo(p []byte, addr net.Addr) (int, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	wire, err := obfsWrapPacket(c.key, p, c.cfg, c.state)
	if err != nil {
		return 0, err
	}
	_, err = c.PacketConn.WriteTo(wire, addr)
	if err != nil {
		return 0, err
	}
	return len(p), nil
}

func startReconnectTCPRelay(t *testing.T) string {
	t.Helper()
	ln, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	srv, err := turn.NewServer(turn.ServerConfig{
		Realm: "reconnect-test",
		AuthHandler: func(ra *turn.RequestAttributes) (string, []byte, bool) {
			return "u", turn.GenerateAuthKey("u", "reconnect-test", "p"), ra.Username == "u"
		},
		ListenerConfigs: []turn.ListenerConfig{{Listener: ln, RelayAddressGenerator: &turn.RelayAddressGeneratorStatic{RelayAddress: net.ParseIP("127.0.0.1"), Address: "127.0.0.1"}}},
	})
	if err != nil {
		ln.Close()
		t.Fatal(err)
	}
	t.Cleanup(func() { srv.Close() })
	return ln.Addr().String()
}

func TestReconnectTCPWrappedDTLSParallelWorkers(t *testing.T) {
	relay := startReconnectTCPRelay(t)
	key := bytes.Repeat([]byte{0x71}, 32)
	inner, err := (&pionudp.ListenConfig{}).Listen("udp4", &net.UDPAddr{IP: net.ParseIP("127.0.0.1")})
	if err != nil {
		t.Fatal(err)
	}
	cert, err := selfsign.GenerateSelfSigned()
	if err != nil {
		inner.Close()
		t.Fatal(err)
	}
	ln, err := dtls.NewListener(&reconnectWrappedListener{PacketListener: dtlsnet.PacketListenerFromListener(inner), key: key}, &dtls.Config{
		Certificates: []tls.Certificate{cert}, ExtendedMasterSecret: dtls.RequireExtendedMasterSecret,
		CipherSuites:          []dtls.CipherSuiteID{dtls.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256},
		ConnectionIDGenerator: dtls.RandomCIDGenerator(8), MTU: 1100,
	})
	if err != nil {
		inner.Close()
		t.Fatal(err)
	}
	serverCtx, serverCancel := context.WithCancel(context.Background())
	serverClosed := make(chan struct{}, 256)
	var serverConnections sync.Map
	var serverWG sync.WaitGroup
	serverWG.Add(1)
	go func() {
		defer serverWG.Done()
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			serverConnections.Store(c, struct{}{})
			serverWG.Add(1)
			go func() {
				defer serverWG.Done()
				defer serverConnections.Delete(c)
				defer c.Close()
				hctx, hcancel := context.WithTimeout(serverCtx, 15*time.Second)
				err := c.(*dtls.Conn).HandshakeContext(hctx)
				hcancel()
				if err != nil {
					return
				}
				c.SetDeadline(time.Now().Add(5 * time.Second))
				b := make([]byte, 4096)
				n, err := c.Read(b)
				if err != nil {
					return
				}
				if !strings.HasPrefix(string(b[:n]), "GETCONF:") {
					return
				}
				if _, err = c.Write([]byte(reconnectTestConfig)); err != nil {
					return
				}
				defer func() { c.Close(); serverClosed <- struct{}{} }()
				// Read actual post-config application traffic, then echo it.
				for {
					n, err = c.Read(b)
					if err != nil {
						return
					}
					if string(b[:n]) == "READY" {
						if _, err = c.Write([]byte("READY_OK")); err != nil {
							return
						}
						continue
					}
					if _, err = c.Write(b[:n]); err != nil {
						return
					}
				}
			}()
		}
	}()
	defer func() {
		serverCancel()
		ln.Close()
		serverConnections.Range(func(k, v any) bool { k.(net.Conn).Close(); return true })
		serverWG.Wait()
	}()
	peer := ln.Addr().(*net.UDPAddr)
	for _, workers := range []int{1, 8, 10} {
		t.Run(fmt.Sprintf("workers=%d", workers), func(t *testing.T) {
			for cycle := 0; cycle < 10; cycle++ {
				ctx, cancel := context.WithCancel(context.Background())
				stats := &Stats{}
				d := NewDispatcherPendingTUN(ctx, stats)
				configs := make(chan string, workers)
				done := make(chan error, workers)
				for id := 0; id < workers; id++ {
					go func(id int) {
						delivered, err := RunSession(ctx, &TurnParams{Transport: "tcp", WrapKey: key, ObfsMode: "audio"}, peer, d, "9000", id == 0, configs, id,
							&Credentials{User: "u", Pass: "p", TurnURLs: []string{relay}, CacheStreamID: 4000 + id}, "fixture-device", "fixture-pass", stats, nil)
						if id == 0 && !delivered && err == nil {
							err = fmt.Errorf("session did not deliver config")
						}
						done <- err
					}(id)
				}
				timeout := time.NewTimer(15 * time.Second)
				for id := 0; id < 1; id++ {
					select {
					case conf := <-configs:
						if conf != strings.TrimSpace(reconnectTestConfig) {
							cancel()
							t.Fatal("wrong config")
						}
					case <-timeout.C:
						cancel()
						t.Fatal("parallel reconnect did not deliver every config")
					}
				}
				// Actual app topology: only one config publisher, but every
				// path must confirm its own admission before joining dispatch.
				readyDeadline := time.Now().Add(10 * time.Second)
				for stats.ActiveConnections.Load() != int32(workers) && time.Now().Before(readyDeadline) {
					time.Sleep(time.Millisecond)
				}
				if stats.ActiveConnections.Load() != int32(workers) {
					cancel()
					t.Fatal("not every path was admitted")
				}

				timeout.Stop()
				// Give all registered writers real application data before STOP.
				deadline := time.Now().Add(time.Second)
				for len(reconnectWorkerSnapshot(d)) < workers && time.Now().Before(deadline) {
					time.Sleep(time.Millisecond)
				}
				if len(reconnectWorkerSnapshot(d)) != workers {
					cancel()
					t.Fatal("not every worker registered")
				}
				for _, slot := range reconnectWorkerSnapshot(d) {
					p := getPktBuf(4)
					copy(p, []byte{1, 2, 3, 4})
					if !d.enqueueWorkerPriority(slot, p) {
						putPktBuf(p)
						cancel()
						t.Fatal("worker retired before test payload")
					}
				}
				for id := 0; id < workers; id++ {
					select {
					case p := <-d.ReturnCh:
						valid := bytes.Equal(p, []byte{1, 2, 3, 4})
						putPktBuf(p)
						if !valid {
							cancel()
							t.Fatal("wrong echoed application payload")
						}
					case <-time.After(3 * time.Second):
						cancel()
						t.Fatal("reconnected worker did not pass application traffic")
					}
				}

				cancel()
				for id := 0; id < workers; id++ {
					select {
					case <-done:
					case <-time.After(2 * time.Second):
						t.Fatal("STOP leaked DTLS/TCP worker")
					}
				}
				// Closing must reach the peer, not merely discard local pipe data.
				for id := 0; id < workers; id++ {
					select {
					case <-serverClosed:
					case <-time.After(time.Second):
						t.Fatal("STOP lost DTLS close_notify: server kept old relay session")
					}
				}
				d.Shutdown()
				if stats.ActiveConnections.Load() != 0 {
					t.Fatal("STOP leaked active connections")
				}
				if len(handshakeSem) != 0 {
					t.Fatal("STOP leaked a DTLS handshake slot")
				}
			}
		})
	}
}

func reconnectWorkerSnapshot(d *Dispatcher) []*WorkerSlot {
	d.mu.Lock()
	defer d.mu.Unlock()
	return append([]*WorkerSlot(nil), d.workers...)
}

func TestStopDuringTURNAllocation(t *testing.T) {
	blackhole, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer blackhole.Close()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	done := make(chan error, 1)
	go func() {
		_, err := RunSession(ctx, &TurnParams{Transport: "udp"}, &net.UDPAddr{IP: net.ParseIP("127.0.0.1"), Port: 9}, nil, "9000", true, make(chan string, 1), 0, &Credentials{User: "u", Pass: "p", TurnURLs: []string{blackhole.LocalAddr().String()}, CacheStreamID: 6000}, "fixture-device", "fixture-pass", &Stats{}, nil)
		done <- err
	}()
	blackhole.SetReadDeadline(time.Now().Add(3 * time.Second))
	b := make([]byte, 2048)
	if _, _, err = blackhole.ReadFrom(b); err != nil {
		t.Fatal(err)
	}
	cancel()
	select {
	case err := <-done:
		if err == nil {
			t.Fatal("cancelled allocation succeeded")
		}
	case <-time.After(time.Second):
		t.Fatal("STOP did not interrupt TURN Allocate")
	}
}

func TestStopDuringDTLSHandshake(t *testing.T) {
	relay := startTestTURN(t)
	blackhole, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer blackhole.Close()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	done := make(chan error, 1)
	go func() {
		_, err := RunSession(ctx, &TurnParams{Transport: "udp"}, blackhole.LocalAddr().(*net.UDPAddr), nil, "9000", true, make(chan string, 1), 0, &Credentials{User: "u", Pass: "p", TurnURLs: []string{relay}, CacheStreamID: 6001}, "fixture-device", "fixture-pass", &Stats{}, nil)
		done <- err
	}()
	blackhole.SetReadDeadline(time.Now().Add(3 * time.Second))
	b := make([]byte, 2048)
	if _, _, err = blackhole.ReadFrom(b); err != nil {
		t.Fatal(err)
	}
	cancel()
	select {
	case err := <-done:
		if err == nil {
			t.Fatal("cancelled handshake succeeded")
		}
	case <-time.After(time.Second):
		t.Fatal("STOP did not interrupt DTLS handshake")
	}
	if len(handshakeSem) != 0 {
		t.Fatal("cancelled handshake leaked semaphore")
	}
}
