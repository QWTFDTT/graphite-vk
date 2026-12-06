package main

// Stable WireGuard endpoint shared by authenticated paths of ONE access/device.
// DTLS/WRAP, access quotas and revocation remain in handleConn. WireGuard
// encryption, authentication and replay validation are not changed.
import (
	"io"
	"net"
	"os"
	"sync"
	"sync/atomic"
	"time"
)

// Opt-in until cross-host measurements demonstrate a consistent improvement.
var graphiteWGMultipath bool

func openGraphiteWG(owner, deviceID, endpoint string) (net.Conn, error) {
	if graphiteWGMultipath {
		return acquireGraphiteMux(owner, deviceID, endpoint)
	}
	return net.Dial("udp", endpoint)
}

const graphiteMuxChunk = 16

var graphiteMuxRegistry = struct {
	sync.Mutex
	entries map[string]*graphiteMuxRelay
}{entries: make(map[string]*graphiteMuxRelay)}

type graphiteMuxRelay struct {
	key          string
	conn         *net.UDPConn
	mu           sync.Mutex
	paths        []*graphiteMuxPath
	index, count int
}
type graphiteMuxPath struct {
	relay                       *graphiteMuxRelay
	packets                     chan []byte
	closed                      chan struct{}
	changed                     chan struct{}
	once                        sync.Once
	readDeadline, writeDeadline atomic.Int64
}

func acquireGraphiteMux(owner, deviceID, endpoint string) (net.Conn, error) {
	key := wrapKeyID(owner) + "\x00" + deviceID + "\x00" + endpoint
	graphiteMuxRegistry.Lock()
	defer graphiteMuxRegistry.Unlock()
	r := graphiteMuxRegistry.entries[key]
	if r == nil {
		addr, e := net.ResolveUDPAddr("udp", endpoint)
		if e != nil {
			return nil, e
		}
		c, e := net.DialUDP("udp", nil, addr)
		if e != nil {
			return nil, e
		}
		c.SetReadBuffer(2 * 1024 * 1024)
		c.SetWriteBuffer(2 * 1024 * 1024)
		r = &graphiteMuxRelay{key: key, conn: c}
		graphiteMuxRegistry.entries[key] = r
		go r.readLoop()
	}
	p := &graphiteMuxPath{relay: r, packets: make(chan []byte, 128), closed: make(chan struct{}), changed: make(chan struct{}, 1)}
	r.mu.Lock()
	r.paths = append(r.paths, p)
	r.mu.Unlock()
	return p, nil
}
func (r *graphiteMuxRelay) readLoop() {
	b := make([]byte, 2048)
	for {
		n, e := r.conn.Read(b)
		if e != nil {
			return
		}
		r.dispatch(b[:n])
	}
}
func (r *graphiteMuxRelay) dispatch(b []byte) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if len(r.paths) == 0 {
		return
	}
	packet := append([]byte(nil), b...)
	for tries := 0; tries < len(r.paths); tries++ {
		r.index %= len(r.paths)
		p := r.paths[r.index]
		select {
		case p.packets <- packet:
			r.count++
			if r.count >= graphiteMuxChunk {
				r.index = (r.index + 1) % len(r.paths)
				r.count = 0
			}
			return
		default:
			r.index = (r.index + 1) % len(r.paths)
			r.count = 0
		}
	}
	// Every path is full: bounded loss, never unbounded buffering or reader stalls.
}
func (p *graphiteMuxPath) Read(b []byte) (int, error) {
	for {
		var timer *time.Timer
		var timeout <-chan time.Time
		if d := p.readDeadline.Load(); d != 0 {
			duration := time.Until(time.Unix(0, d))
			if duration <= 0 {
				return 0, os.ErrDeadlineExceeded
			}
			timer = time.NewTimer(duration)
			timeout = timer.C
		}
		select {
		case <-p.closed:
			if timer != nil {
				timer.Stop()
			}
			return 0, net.ErrClosed
		case <-p.changed:
			if timer != nil {
				timer.Stop()
			}
			continue
		case <-timeout:
			return 0, os.ErrDeadlineExceeded
		case packet := <-p.packets:
			if timer != nil {
				timer.Stop()
			}
			n := copy(b, packet)
			if n < len(packet) {
				return n, io.ErrShortBuffer
			}
			return n, nil
		}
	}
}
func (p *graphiteMuxPath) Write(b []byte) (int, error) {
	r := p.relay
	r.mu.Lock()
	defer r.mu.Unlock()
	select {
	case <-p.closed:
		return 0, net.ErrClosed
	default:
	}
	deadline := time.Now().Add(3 * time.Second)
	if d := p.writeDeadline.Load(); d != 0 && time.Unix(0, d).Before(deadline) {
		deadline = time.Unix(0, d)
	}
	r.conn.SetWriteDeadline(deadline)
	return r.conn.Write(b)
}
func (p *graphiteMuxPath) Close() error {
	p.once.Do(func() {
		graphiteMuxRegistry.Lock()
		defer graphiteMuxRegistry.Unlock()
		r := p.relay
		r.mu.Lock()
		defer r.mu.Unlock()
		close(p.closed)
		for i, candidate := range r.paths {
			if candidate == p {
				r.paths = append(r.paths[:i], r.paths[i+1:]...)
				break
			}
		}
		r.count = 0
		if len(r.paths) == 0 {
			r.conn.Close()
			delete(graphiteMuxRegistry.entries, r.key)
		} else {
			r.index %= len(r.paths)
		}
	})
	return nil
}
func (p *graphiteMuxPath) LocalAddr() net.Addr  { return p.relay.conn.LocalAddr() }
func (p *graphiteMuxPath) RemoteAddr() net.Addr { return p.relay.conn.RemoteAddr() }
func (p *graphiteMuxPath) SetReadDeadline(t time.Time) error {
	var d int64
	if !t.IsZero() {
		d = t.UnixNano()
	}
	p.readDeadline.Store(d)
	select {
	case p.changed <- struct{}{}:
	default:
	}
	return nil
}
func (p *graphiteMuxPath) SetWriteDeadline(t time.Time) error {
	var d int64
	if !t.IsZero() {
		d = t.UnixNano()
	}
	p.writeDeadline.Store(d)
	return nil
}
func (p *graphiteMuxPath) SetDeadline(t time.Time) error {
	p.SetWriteDeadline(t)
	return p.SetReadDeadline(t)
}
