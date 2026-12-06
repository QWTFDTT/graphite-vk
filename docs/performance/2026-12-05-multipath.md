# Multipath implementation and two-host validation — 2026-12-05

## Release decision

No verified speed improvement; do not enable multipath by default or advertise an accelerated APK. The installed production VPN binary has not been replaced or restarted. Only the control plane's explicit partial-credential reporting was deployed, with an atomic file replacement, private backup, successful authenticated health check and live three-call response validation.

The previous claim that the missing shared WireGuard relay explained the speed ceiling was too strong. It is an architectural difference from the available WDTT-Plus source, not a proven sole bottleneck. The controlled experiment did not establish a benefit from enabling the shared relay alone.

## Implemented changes

- `server/graphite_mux.go`: one stable WireGuard UDP source socket per authenticated access/device, independent of how many DTLS paths attach; bounded 128-datagram queues, 16-datagram scheduling chunks, full-path skipping, shutdown/deadline handling. Access identities are separated using the existing credential-key derivation plus device and endpoint. Authentication, worker quotas, revocation, DTLS, WireGuard encryption and replay validation are retained.
- Fresh-install server has an explicit experimental `-wg-multipath` switch, disabled by default.
- Control-plane TURN responses include requested/credential-ready call counts and an explicit degraded indicator; revoked assignments are rechecked after network requests as before. These counts describe available credentials, NOT proven live transport paths.
- Android source displays the credential-call counts and incomplete-allocation warning. Partially populated credential caches no longer count as a complete requested batch. This Android change has not been released in an APK.
- An isolated client prototype buffers out-of-order WireGuard transport datagrams for bounded periods. Maximum 512 packets and four receiver-index states; control packets pass immediately; duplicates/late packets still go through normal WireGuard validation. It does not remove encryption or replay checks. The prototype is not enabled in the application.

## Full-path method

Two actual VPS hosts, real VK TURN credentials, DTLS/RTP-AEAD and WireGuard. The second host used a loopback-only SOCKS/userspace-WireGuard client. The first host used a dedicated temporary WireGuard interface, separate subnet, test-only password/database and temporary authenticated HTTPS endpoint. No production VPN routes, keys or services were replaced. No new VK calls were created: three existing idle assigned call hashes were used, with a separately revocable benchmark access.

The server A/B used the SAME canary binary with the legacy independent-socket path versus the new shared relay compatibility path. It was not a comparison between the exact installed production binary and a rebuilt identical revision. The bridge was based on available WDTT-Plus-derived source; it is not proof that this source reproduces the installed binary.

Before each measurement, the runner checked that all requested client worker READY messages were present (8, 16 or 24), then completed a 256 KB warmup. A client READY message is not by itself an independent server-side admission proof; successful full downloads provide end-to-end reachability. Each timed trial downloaded 3,000,000 bytes over one TCP connection. Two trials per case, no compilation load during measurements. All timed trials below completed successfully (HTTP 200, curl exit 0). Warmup and direct-path rates are not mixed with tunnel rates.

## Shared relay A/B (Mbit/s)

| Calls | Workers | Legacy trial 1 | Legacy trial 2 | Shared trial 1 | Shared trial 2 |
|---|---:|---:|---:|---:|---:|
| 1 | 8 | 3.334 | 3.107 | 2.804 | 4.162 |
| 2 | 16 | 4.773 | 9.419 | 4.851 | 3.342 |
| 3 | 24 | 10.782 | 4.911 | 3.057 | 3.112 |

Test order: legacy-1, shared-1, shared-2, legacy-2, legacy-3, shared-3. Direct HTTPS short-transfer measurements were 106.8–118.1 Mbit/s. The shared relay alone was not a consistent speed win and was worse in the three-call measurements. These results do not support linear 15/30/45 Mbit/s scaling, a VK-wide permanent quota, or a concurrent-user capacity claim.

## Bounded receive-order prototype (three calls, 24 workers, shared relay)

| Sequence | Buffer window | Trial 1 Mbit/s | Trial 2 Mbit/s |
|---|---|---:|---:|
| 1 | Off | 4.197 | 10.657 |
| 2 | 20 ms | 5.775 | 9.019 |
| 3 | 40 ms | 6.761 | 5.274 |
| 4 | Off again | 1.316 | 3.462 |

The 20 ms run queued 1,128 datagrams, expired 25 gap windows, observed 27 late arrivals, and never hit the capacity bound. The 40 ms run queued 1,395 datagrams, expired 23 windows, observed zero late arrivals, and never hit the capacity bound. These are process-local scheduling counters, not authenticated packet-loss measurements. Strong control-run drift and the small sample preclude a reliable speedup claim. Direct HTTPS was 116.8–121.4 Mbit/s in this series.

## Validation and cleanup

- Production-compatible server source: complete available server test suite passed with Go race detector.
- Fresh-install application server: all available server tests passed with race detector, including stable source, eight-path distribution, access/device isolation, full-queue skipping, deadlines, packet ownership, close/unblocking and concurrent attach/release.
- Python control/install suite: 52 tests passed, including explicit partial-batch reporting.
- Android Kotlin compilation and 43 JVM tests passed with zero failures/errors. Native rebuild and APK assembly were deliberately not performed; no new APK is claimed.
- Receive-order prototype: three focused race-enabled tests passed, covering gaps, timeout, control messages, duplicates, key rotation, memory bounds, malformed/future counters and cleanup.
- Initial canary allocator/subnet mistake caused failed warmups; corrected and archived separately. No throughput figure from that invalid run is used above.
- Temporary benchmark access was revoked; canary stopped; temporary interface removed and listening endpoint closed. Both production VPN processes remained unchanged.

## Next evidence needed

Longer repeated randomized runs, multiple independent TCP flows, simultaneous client/server loss/order and per-path goodput measurements, and physical Android Wi-Fi/mobile tests. Do not make the experimental mode the default, publish a speed-labelled APK, or promise a user count until a sustained end-to-end benefit is demonstrated.
