# Graphite 1.2.6 — reconnect and startup fixes

Package: `net.graphite.vk`, version code 11. Uses the original release certificate, so an update over the original signed 1.2.5 does not require deleting application data.

## Fixed

- Root reconnect failure: the asynchronous DTLS-to-TURN pipe could acknowledge `close_notify` locally and discard it during STOP. The server then retained the previous session at an address that TURN could immediately reuse. Persistent sessions now write DTLS packets directly through the RTP wrapper to TURN synchronously, so the DTLS close reaches the peer before relay deallocation. This also removes two bridge goroutines and their packet queue per DTLS worker.

- Startup recognizes the native DTLS-success message. The UI no longer aborts DTLS after 10 seconds while native DTLS is allowed 20 seconds.
- Parallel worker progress cannot rewind a completed startup step, clear an error, or repeatedly reset a timeout.
- Transport worker count is not treated as proof that Android WireGuard is ready. Connection success follows application of a valid configuration (or the appropriate SOCKS/RAW-ready event).
- `GETCONF` validates the WireGuard response before forwarding it to Android. `NOCONF`, malformed responses, keepalive/control messages and incomplete configurations cannot become one-line WireGuard configs.
- A failed/unavailable config ends that attempt and releases its request lease for retry instead of retaining it for the lifetime of a healthy transport. The RAW path receives the same retry correction.
- STOP captures the old process and VPN helper, serializes teardown, and the next START waits for it. Late reader/config tasks cannot update a newer session.
- Startup timeout now uses the same awaitable STOP path; its former detached VPN shutdown could stop a later reconnect.
- Cancellation closes DTLS/relay I/O irreversibly rather than relying on a deadline that a concurrent reader can overwrite. STOP also interrupts a pending TURN allocation.
- Startup retains bounded budgets (DTLS 30 seconds, configuration 45 seconds, VPN application 20 seconds) and a 90-second native-process startup watchdog; it does not wait for all configured workers to report ready.

## Validation and limits

See `docs/qa/1.2.6/README.md` and `tooling/release126.json` for the actual test/build results and checksums. Test endpoints use local fixtures, never customer/VK credentials.

At the owner's request, 1.2.6 is the current Latest release and supersedes the removed public 1.2.5 release. The original v1.2.6 APKs, certificate and checksums are unchanged. Repeated reconnects on the affected physical Xiaomi/Android 17 device against the real VK/TURN route still require confirmation; this promotion does not claim that device validation has occurred. Loopback tests do not prove behavior of a particular mobile operator or VK quota policy.

## Install and verify

Download `Graphite-1.2.6-arm64-v8a.apk` for the affected Xiaomi (or the universal APK if unsure), and install it over the signed 1.2.5. Do not clear app data. Verify the SHA-256 against `SHA256SUMS.txt` if desired.

With the same existing user/subscription, test 1 call × 8 workers: connect, pass traffic, disconnect, immediately connect again, and repeat. Also stop while connection is still being established, then connect again. If a real-route failure remains, export a new 1.2.6 log after the failed reconnect; do not recreate the user to hide the fault.
