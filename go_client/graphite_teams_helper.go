package main

// Graphite integration adapter. Protocol/storage provider is GPL-3.0 TARVIS code.
import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"strconv"
	"strings"
	"time"
)

type fetchedTurnCredentials struct {
	Username, Password string
	ServerAddrs        []string
	Lifetime           time.Duration
	Provider           string
}
type credentialFetchResult struct {
	user string
	err  error
}
type authorizedVKReply struct {
	Username, Password string
	Addresses          []string
	Until              int64
}

func validateAuthorizedVKTurn(r authorizedVKReply, now time.Time) (fetchedTurnCredentials, error) {
	if len(r.Username) == 0 || len(r.Username) > 4096 || len(r.Password) == 0 || len(r.Password) > 8192 || strings.ContainsAny(r.Username+r.Password, "\r\n\x00") || len(r.Addresses) == 0 || len(r.Addresses) > 32 {
		return fetchedTurnCredentials{}, errors.New("invalid TURN reply")
	}
	for _, a := range r.Addresses {
		if len(a) > 2048 {
			return fetchedTurnCredentials{}, errors.New("invalid TURN address")
		}
		host, port, err := net.SplitHostPort(a)
		if strings.HasPrefix(a, "turn:") || strings.HasPrefix(a, "turns:") {
			clean := strings.SplitN(strings.TrimPrefix(strings.TrimPrefix(a, "turn:"), "turns:"), "?", 2)[0]
			host, port, err = net.SplitHostPort(clean)
			if i := strings.IndexByte(a, '?'); i >= 0 && a[i+1:] != "transport=udp" && a[i+1:] != "transport=tcp" {
				err = errors.New("invalid query")
			}
		}
		n, e := strconv.Atoi(port)
		if err != nil || e != nil || n < 1 || n > 65535 || host == "" || len(host) > 253 || strings.ContainsAny(host, "/\\\r\n\x00@") {
			return fetchedTurnCredentials{}, errors.New("invalid TURN endpoint")
		}
	}
	lifetime := time.UnixMilli(r.Until).Sub(now)
	if lifetime <= 0 || lifetime > 24*time.Hour {
		return fetchedTurnCredentials{}, errors.New("invalid TURN expiry")
	}
	return fetchedTurnCredentials{Username: r.Username, Password: r.Password, ServerAddrs: cloneStringSlice(r.Addresses), Lifetime: lifetime}, nil
}
func graphiteTeamsHelper(args []string) bool {
	if len(args) == 0 || args[0] != "-graphite-teams-helper" {
		return false
	}
	fail := func(code, stage string) {
		_ = json.NewEncoder(os.Stdout).Encode(map[string]any{"ok": false, "code": code, "stage": stage})
	}
	// This branch runs before the ordinary stdin logger. Key material never enters argv or logs.
	if (len(args) != 3 && len(args) != 4) || (args[2] != "explicit" && args[2] != "background") {
		fail("ARGUMENT", "storage")
		return true
	}
	group := 0
	if len(args) == 4 {
		var e error
		group, e = strconv.Atoi(args[3])
		if e != nil || group < 0 || group > 9 {
			fail("ARGUMENT", "storage")
			return true
		}
	}
	line, err := bufio.NewReader(io.LimitReader(os.Stdin, 128)).ReadString('\n')
	if err != nil {
		fail("KEY", "storage")
		return true
	}
	p, err := newTeamsProvider(args[1], strings.TrimSpace(line), args[2] == "explicit")
	if err != nil {
		fail("STORAGE", "storage")
		return true
	}
	ctx, cancel := context.WithTimeout(context.Background(), 80*time.Second)
	defer cancel()
	c, err := p.fetch(ctx, group)
	if err != nil {
		var f *teamsFailure
		if errors.As(err, &f) {
			fail(f.Code, f.Stage)
		} else if ctx.Err() != nil {
			fail("TIMEOUT", "network")
		} else {
			fail("UNAVAILABLE", "network")
		}
		return true
	}
	if len(c.ServerAddrs) == 0 {
		fail("RESPONSE", "turn")
		return true
	}
	if err = json.NewEncoder(os.Stdout).Encode(map[string]any{"ok": true, "u": c.Username, "p": c.Password, "urls": c.ServerAddrs, "expiresAt": time.Now().Add(c.Lifetime).UnixMilli()}); err != nil {
		fmt.Fprintln(os.Stderr, "[VK Teams] Output unavailable")
	}
	return true
}
