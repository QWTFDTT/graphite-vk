package main

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"github.com/pion/turn/v5"
	"net"
	"strings"
	"testing"
	"time"
)

func TestAutoTURNKeepsManualModesAndUnderstandsAuto(t *testing.T) {
	for raw, want := range map[string]string{"auto": "auto", " AUTO ": "auto", "tcp": "tcp", "udp": "udp", "unknown": "udp"} {
		if got := normalizeTurnTransport(raw); got != want {
			t.Fatalf("%q = %q, want %q", raw, got, want)
		}
	}
}
func TestAutoTURNDoesNotRetryAuthenticationOrQuota(t *testing.T) {
	for _, s := range []string{"TURN Allocate: 401 Unauthorized", "TURN quota 486", "wrong credential", "DENIED:expired", "FATAL_AUTH", "error 508"} {
		if autoTURNCanFallback(errors.New(s)) {
			t.Errorf("replayed denial: %s", s)
		}
	}
	if !autoTURNCanFallback(context.DeadlineExceeded) {
		t.Fatal("network timeout did not allow alternate transport")
	}
}
func TestAutoTURNBlackholeFallsBackAndLearnsTCP(t *testing.T) {
	ln, e := net.Listen("tcp4", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	blackhole, e := net.ListenPacket("udp4", ln.Addr().String())
	if e != nil {
		ln.Close()
		t.Fatal(e)
	}
	defer blackhole.Close()
	go func() {
		b := make([]byte, 4096)
		for {
			if _, _, e := blackhole.ReadFrom(b); e != nil {
				return
			}
		}
	}()
	srv, e := turn.NewServer(turn.ServerConfig{Realm: "auto-test", AuthHandler: func(r *turn.RequestAttributes) (string, []byte, bool) {
		return "u", turn.GenerateAuthKey("u", "auto-test", "p"), r.Username == "u"
	}, ListenerConfigs: []turn.ListenerConfig{{Listener: ln, RelayAddressGenerator: &turn.RelayAddressGeneratorStatic{RelayAddress: net.ParseIP("127.0.0.1"), Address: "127.0.0.1"}}}})
	if e != nil {
		ln.Close()
		t.Fatal(e)
	}
	defer srv.Close()
	peer := &net.UDPAddr{IP: net.ParseIP("127.0.0.1"), Port: 9}
	creds := &Credentials{User: "u", Pass: "p", TurnURLs: []string{ln.Addr().String()}, CacheStreamID: 99222}
	ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
	defer cancel()
	start := time.Now()
	tc, relay, closer, target, e := allocateTURN(ctx, &TurnParams{Transport: "auto"}, peer, creds, 1, nil)
	if e != nil {
		t.Fatal(e)
	}
	if target.Transport != "tcp" {
		t.Fatalf("selected %s", target.Transport)
	}
	elapsed := time.Since(start)
	if elapsed < 2500*time.Millisecond || elapsed > 8*time.Second {
		t.Fatalf("fallback took %s", elapsed)
	}
	if _, err := tc.SendBindingRequest(); err != nil {
		t.Fatalf("successful transport closed with attempt deadline: %v", err)
	}
	relay.Close()
	tc.Close()
	closer.Close()
	start = time.Now()
	tc, relay, closer, target, e = allocateTURN(ctx, &TurnParams{Transport: "auto"}, peer, creds, 2, nil)
	if e != nil {
		t.Fatal(e)
	}
	defer closer.Close()
	defer tc.Close()
	defer relay.Close()
	if target.Transport != "tcp" || time.Since(start) > 2*time.Second {
		t.Fatal("working transport preference not reused")
	}
}
func TestAutoTURNStopInterruptsBlackhole(t *testing.T) {
	pc, e := net.ListenPacket("udp4", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	defer pc.Close()
	go func() {
		b := make([]byte, 4096)
		for {
			if _, _, e := pc.ReadFrom(b); e != nil {
				return
			}
		}
	}()
	ctx, cancel := context.WithTimeout(context.Background(), 100*time.Millisecond)
	defer cancel()
	start := time.Now()
	_, _, _, _, e = allocateTURN(ctx, &TurnParams{Transport: "auto"}, &net.UDPAddr{IP: net.ParseIP("127.0.0.1"), Port: 9}, &Credentials{User: "u", Pass: "p", TurnURLs: []string{pc.LocalAddr().String()}}, 1, nil)
	if !errors.Is(e, context.DeadlineExceeded) || time.Since(start) > time.Second {
		t.Fatalf("stop slow or lost: %v", e)
	}
}
func TestAccountCredentialRepliesCannotCrossGroups(t *testing.T) {
	a, b := "fast1222_group_a", "fast1222_group_b"
	invalidateInjectedTurnCreds(a)
	invalidateInjectedTurnCreds(b)
	defer invalidateInjectedTurnCreds(a)
	defer invalidateInjectedTurnCreds(b)
	drainTurnCredsResult()
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	outA, outB := make(chan string, 1), make(chan string, 1)
	go func() { u, _, _, e := requestAccountTurnCreds(ctx, a, 99223); outA <- fmt.Sprintf("%s:%v", u, e) }()
	go func() { u, _, _, e := requestAccountTurnCreds(ctx, b, 99224); outB <- fmt.Sprintf("%s:%v", u, e) }()
	send := func(link, user string) {
		p, _ := json.Marshal(turnCredsPayload{User: user, Pass: "p", URLs: []string{"turn:127.0.0.1:3478"}})
		handleTurnCredsStdinLine("TURN_CREDS|" + link + "|" + base64.StdEncoding.EncodeToString(p))
	}
	time.Sleep(50 * time.Millisecond)
	send(b, "only-b")
	select {
	case wrong := <-outA:
		t.Fatalf("group A consumed B reply: %s", wrong)
	case <-time.After(150 * time.Millisecond):
	}
	send(a, "only-a")
	select {
	case got := <-outA:
		if !strings.HasPrefix(got, "only-a:") {
			t.Fatal(got)
		}
	case <-ctx.Done():
		t.Fatal("group A stalled")
	}
	select {
	case got := <-outB:
		if !strings.HasPrefix(got, "only-b:") {
			t.Fatal(got)
		}
	case <-ctx.Done():
		t.Fatal("group B stalled")
	}
}
