package main

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"
)

const graphiteSubscriptionFeature = "graphite-subscription-v1"

func graphiteToken() string {
	var b [32]byte
	if _, err := rand.Read(b[:]); err != nil {
		return ""
	}
	return hex.EncodeToString(b[:])
}
func graphiteLimits(e *PasswordEntry) (int, int) {
	c, w := e.CallLimit, e.WorkersPerCall
	if c < 1 || c > 10 {
		c = 3
	}
	if w < 1 || w > 8 {
		w = 4
	}
	return c, w
}
func graphiteParseLimits(r *http.Request, existing *PasswordEntry) (int, int, error) {
	c, w := graphiteLimits(existing)
	for key, dest := range map[string]*int{"call_limit": &c, "workers_per_call": &w} {
		if raw := r.FormValue(key); raw != "" {
			n, err := strconv.Atoi(raw)
			max := 10
			if key == "workers_per_call" {
				max = 8
			}
			if err != nil || n < 1 || n > max {
				return 0, 0, &graphiteLimitError{key}
			}
			*dest = n
		}
	}
	return c, w, nil
}

type graphiteLimitError struct{ field string }

func (e *graphiteLimitError) Error() string { return e.field + " is outside the allowed range" }

func handleGraphiteSubscription(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store, private")
	w.Header().Set("Referrer-Policy", "no-referrer")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	if r.Method != http.MethodGet {
		writeAdminError(w, 405, "method not allowed")
		return
	}
	token := strings.TrimPrefix(r.URL.Path, "/sub/")
	if len(token) != 64 {
		writeAdminError(w, 404, "subscription not found")
		return
	}
	if _, err := hex.DecodeString(token); err != nil {
		writeAdminError(w, 404, "subscription not found")
		return
	}
	var profile map[string]interface{}
	dbMutex.Lock()
	for pass, e := range db.Passwords {
		if e == nil || len(e.SubscriptionToken) != 64 || subtle.ConstantTimeCompare([]byte(e.SubscriptionToken), []byte(token)) != 1 {
			continue
		}
		if e.IsDeactivated || isPasswordExpired(e) {
			dbMutex.Unlock()
			writeAdminError(w, 410, "subscription expired or disabled")
			return
		}
		calls, workers := graphiteLimits(e)
		hashes := strings.Split(e.VkHash, ",")
		if len(hashes) > calls {
			hashes = hashes[:calls]
		}
		profile = map[string]interface{}{"subscriptionName": e.Label, "version": 1, "callLimit": calls, "workersPerCall": workers, "expiresAt": e.ExpiresAt, "profiles": []interface{}{map[string]interface{}{"name": e.Label, "peer": serverPeerAddress(graphiteRequestHost(r)), "vkHashes": strings.Join(hashes, ","), "workersPerHash": workers, "listenPort": 9000, "password": pass}}}
		break
	}
	dbMutex.Unlock()
	if profile == nil {
		writeAdminError(w, 404, "subscription not found")
		return
	}
	writeAdminJSON(w, 200, profile)
}

// reserveGraphiteWorker bounds actual simultaneous authenticated workers, not a
// client-supplied UI label. Legacy records without limits keep their old policy.
var graphiteWorkerSlots = make(chan struct{}, 1)
var graphiteWorkerCounts = map[string]int{}

func reserveGraphiteWorker(password string) (func(), bool) {
	dbMutex.Lock()
	e := db.Passwords[password]
	limit := 0
	if e != nil && e.CallLimit > 0 {
		c, w := graphiteLimits(e)
		devices := e.MaxDevices
		if devices < 1 {
			devices = 1
		}
		if devices > 10 {
			devices = 10
		}
		limit = c*w*devices + 2
	}
	dbMutex.Unlock()
	if limit == 0 {
		return func() {}, true
	}
	graphiteWorkerSlots <- struct{}{}
	if graphiteWorkerCounts[password] >= limit {
		<-graphiteWorkerSlots
		return nil, false
	}
	graphiteWorkerCounts[password]++
	<-graphiteWorkerSlots
	return func() {
		graphiteWorkerSlots <- struct{}{}
		graphiteWorkerCounts[password]--
		if graphiteWorkerCounts[password] <= 0 {
			delete(graphiteWorkerCounts, password)
		}
		<-graphiteWorkerSlots
	}, true
}

func registerGraphiteRoutes(mux *http.ServeMux) {
	mux.HandleFunc("/sub/", handleGraphiteSubscription)
	mux.HandleFunc("/admin/info", func(w http.ResponseWriter, r *http.Request) {
		if !adminAuthorized(r) {
			writeAdminError(w, 401, "unauthorized")
			return
		}
		writeAdminJSON(w, 200, map[string]interface{}{"feature": graphiteSubscriptionFeature, "version": "1.1.0", "time": time.Now().Unix(), "maxCalls": 10, "maxWorkersPerCall": 8})
	})
}

func graphiteRequestHost(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.Host)
	if err != nil {
		return r.Host
	}
	return host
}
