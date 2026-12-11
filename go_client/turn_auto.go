package main

import (
	"context"
	"fmt"
	"github.com/pion/transport/v4/stdnet"
	"github.com/pion/turn/v5"
	"io"
	"log"
	"net"
	"strings"
	"sync"
	"time"
)

// Automatic selection performs one allocation at a time, never parallel admissions.
// Cache is process-local: a network restart discards previous network preference.
var autoTURNPreference = struct {
	sync.Mutex
	values map[string]string
}{values: make(map[string]string)}

func autoTURNOrder(addr string) []string {
	autoTURNPreference.Lock()
	defer autoTURNPreference.Unlock()
	if autoTURNPreference.values[addr] == turnTransportTCP {
		return []string{turnTransportTCP, turnTransportUDP}
	}
	return []string{turnTransportUDP, turnTransportTCP}
}
func rememberAutoTURN(addr, transport string) {
	autoTURNPreference.Lock()
	defer autoTURNPreference.Unlock()
	if len(autoTURNPreference.values) >= 128 {
		autoTURNPreference.values = make(map[string]string)
	}
	autoTURNPreference.values[addr] = transport
}
func autoTURNCanFallback(err error) bool {
	if err == nil {
		return false
	}
	s := strings.ToLower(err.Error())
	for _, denied := range []string{"quota", "486", "401", "403", "438", "441", "credential", "auth", "denied", "fatal", "508"} {
		if strings.Contains(s, denied) {
			return false
		}
	}
	return true
}
func allocateTURNOnce(ctx context.Context, target turnTarget, peer *net.UDPAddr, creds *Credentials, gate <-chan time.Time) (*turn.Client, net.PacketConn, io.Closer, error) {
	conn, closer, err := dialTURNConn(ctx, target)
	if err != nil {
		return nil, nil, nil, err
	}
	family := turn.RequestedAddressFamilyIPv4
	if peer.IP.To4() == nil {
		family = turn.RequestedAddressFamilyIPv6
	}
	tc, err := turn.NewClient(&turn.ClientConfig{STUNServerAddr: target.Addr, TURNServerAddr: target.Addr, Conn: conn, Net: new(stdnet.Net), Username: creds.User, Password: creds.Pass, RequestedAddressFamily: family, LoggerFactory: &NullLoggerFactory{}})
	if err != nil {
		closer.Close()
		return nil, nil, nil, fmt.Errorf("TURN клиент: %w", err)
	}
	fail := func(e error) (*turn.Client, net.PacketConn, io.Closer, error) {
		tc.Close()
		closer.Close()
		return nil, nil, nil, e
	}
	if err = tc.Listen(); err != nil {
		return fail(fmt.Errorf("TURN Listen: %w", err))
	}
	if gate != nil {
		select {
		case <-gate:
		case <-ctx.Done():
			return fail(ctx.Err())
		}
	}
	stopAllocate := context.AfterFunc(ctx, func() { tc.Close(); closer.Close() })
	relay, err := tc.Allocate()
	stopped := stopAllocate()
	if err != nil {
		if ctx.Err() != nil {
			return fail(ctx.Err())
		}
		if isAuthError(err) {
			handleAuthError(creds.CacheStreamID)
		}
		return fail(fmt.Errorf("TURN Allocate: %w", err))
	}
	if !stopped || ctx.Err() != nil {
		relay.Close()
		return fail(ctx.Err())
	}
	return tc, relay, closer, nil
}
func allocateTURN(ctx context.Context, tp *TurnParams, peer *net.UDPAddr, creds *Credentials, sessionID int, gate <-chan time.Time) (*turn.Client, net.PacketConn, io.Closer, turnTarget, error) {
	target, err := selectTurnTarget(tp, creds.TurnURLs, sessionID)
	if err != nil {
		return nil, nil, nil, target, err
	}
	if strings.EqualFold(strings.TrimSpace(tp.Transport), "auto") {
		order := autoTURNOrder(target.Addr)
		for i, transport := range order {
			target.Transport = transport
			budget := 3 * time.Second
			if transport == turnTransportTCP {
				budget = 6 * time.Second
			}
			attempt, cancel := context.WithTimeout(ctx, budget)
			tc, relay, closer, e := allocateTURNOnce(attempt, target, peer, creds, gate)
			cancel()
			if e == nil {
				rememberAutoTURN(target.Addr, transport)
				log.Printf("[СЕССИЯ #%d] TURN AUTO → %s", sessionID, strings.ToUpper(transport))
				return tc, relay, closer, target, nil
			}
			err = e
			if ctx.Err() != nil {
				return nil, nil, nil, target, ctx.Err()
			}
			if !autoTURNCanFallback(e) || i == len(order)-1 {
				break
			}
			log.Printf("[СЕССИЯ #%d] TURN AUTO: %s недоступен, пробую другой транспорт", sessionID, strings.ToUpper(transport))
		}
		return nil, nil, nil, target, err
	}
	tc, relay, closer, err := allocateTURNOnce(ctx, target, peer, creds, gate)
	return tc, relay, closer, target, err
}
