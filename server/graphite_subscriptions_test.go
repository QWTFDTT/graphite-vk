package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func graphiteTestDB(t *testing.T) *PasswordEntry {
	t.Helper()
	oldDB, oldFile := db, dbFile
	db = &Database{MainPassword: "owner-secret-never-in-subscription", Passwords: map[string]*PasswordEntry{}, Devices: map[string]*ClientDevice{}}
	dbFile = filepath.Join(t.TempDir(), "passwords.json")
	e := &PasswordEntry{Label: "Alice", VkHash: "call1,call2,call3", CallLimit: 2, WorkersPerCall: 4, MaxDevices: 1, ExpiresAt: time.Now().Add(time.Hour).Unix(), SubscriptionToken: graphiteToken()}
	db.Passwords["alice-access"] = e
	db.Passwords["bob-access"] = &PasswordEntry{Label: "Bob", VkHash: "bob-call", SubscriptionToken: graphiteToken()}
	t.Cleanup(func() { db = oldDB; dbFile = oldFile })
	return e
}
func TestGraphiteSubscriptionIsolation(t *testing.T) {
	e := graphiteTestDB(t)
	r := httptest.NewRequest("GET", "https://vpn.example:56002/sub/"+e.SubscriptionToken, nil)
	w := httptest.NewRecorder()
	handleGraphiteSubscription(w, r)
	if w.Code != 200 {
		t.Fatalf("status %d: %s", w.Code, w.Body.String())
	}
	for _, secret := range []string{"owner-secret", "bob-access", "bob-call", "subscription_token", "admin.token"} {
		if strings.Contains(w.Body.String(), secret) {
			t.Fatalf("leaked %q", secret)
		}
	}
	var body map[string]interface{}
	if err := json.Unmarshal(w.Body.Bytes(), &body); err != nil {
		t.Fatal(err)
	}
	if body["callLimit"] != float64(2) || !strings.Contains(w.Body.String(), "call1,call2") || strings.Contains(w.Body.String(), "call3") {
		t.Fatal("allocation was not applied")
	}
	if w.Header().Get("Cache-Control") != "no-store, private" {
		t.Fatal("subscription was cacheable")
	}
}
func TestGraphiteSubscriptionRevokedAndExpired(t *testing.T) {
	e := graphiteTestDB(t)
	for _, mode := range []string{"revoked", "expired", "missing", "malformed"} {
		t.Run(mode, func(t *testing.T) {
			e.IsDeactivated = mode == "revoked"
			e.ExpiresAt = time.Now().Add(time.Hour).Unix()
			if mode == "expired" {
				e.ExpiresAt = 1
			}
			token := e.SubscriptionToken
			expected := 410
			if mode == "missing" {
				token = graphiteToken()
				expected = 404
			}
			if mode == "malformed" {
				token = "bad"
				expected = 404
			}
			w := httptest.NewRecorder()
			handleGraphiteSubscription(w, httptest.NewRequest("GET", "https://vpn.example/sub/"+token, nil))
			if w.Code != expected {
				t.Fatalf("got %d, expected %d", w.Code, expected)
			}
			if strings.Contains(w.Body.String(), "alice-access") {
				t.Fatal("revoked credential leaked")
			}
		})
	}
}
func TestGraphiteSubscriptionNoAdminAccess(t *testing.T) {
	graphiteTestDB(t)
	setAdminAPIToken("separate-admin-token")
	defer setAdminAPIToken("")
	mux := http.NewServeMux()
	registerGraphiteRoutes(mux)
	for _, path := range []string{"/admin/info", "/sub/" + graphiteToken()} {
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, httptest.NewRequest("GET", "https://vpn.example"+path, nil))
		if w.Code == 200 {
			t.Fatal("unauthenticated access succeeded")
		}
	}
}
func TestGraphiteLimitValidation(t *testing.T) {
	for _, form := range []url.Values{{"call_limit": {"0"}}, {"call_limit": {"11"}}, {"workers_per_call": {"9"}}, {"workers_per_call": {"bad"}}} {
		r := httptest.NewRequest("POST", "/", strings.NewReader(form.Encode()))
		r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		if _, _, err := graphiteParseLimits(r, &PasswordEntry{}); err == nil {
			t.Fatal("invalid quota accepted")
		}
	}
	r := httptest.NewRequest("POST", "/", strings.NewReader("call_limit=10&workers_per_call=8"))
	r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	c, w, err := graphiteParseLimits(r, &PasswordEntry{})
	if err != nil || c != 10 || w != 8 {
		t.Fatal("valid maximum rejected")
	}
}
func TestGraphiteWorkerBudgetAndRelease(t *testing.T) {
	e := graphiteTestDB(t)
	e.CallLimit = 1
	e.WorkersPerCall = 1
	releases := []func(){}
	for i := 0; i < 3; i++ {
		release, ok := reserveGraphiteWorker("alice-access")
		if !ok {
			t.Fatal("capacity refused")
		}
		releases = append(releases, release)
	}
	if release, ok := reserveGraphiteWorker("alice-access"); ok {
		release()
		t.Fatal("quota exceeded")
	}
	releases[0]()
	release, ok := reserveGraphiteWorker("alice-access")
	if !ok {
		t.Fatal("slot not released")
	}
	release()
	for _, r := range releases[1:] {
		r()
	}
}
func TestGraphiteConcurrentWorkerBudget(t *testing.T) {
	e := graphiteTestDB(t)
	e.CallLimit = 1
	e.WorkersPerCall = 1
	var wg sync.WaitGroup
	var current, peak int32
	for i := 0; i < 100; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			release, ok := reserveGraphiteWorker("alice-access")
			if !ok {
				return
			}
			defer release()
			n := atomic.AddInt32(&current, 1)
			for {
				old := atomic.LoadInt32(&peak)
				if n <= old || atomic.CompareAndSwapInt32(&peak, old, n) {
					break
				}
			}
			time.Sleep(time.Millisecond)
			atomic.AddInt32(&current, -1)
		}()
	}
	wg.Wait()
	if peak > 3 {
		t.Fatalf("peak %d exceeds budget", peak)
	}
}
