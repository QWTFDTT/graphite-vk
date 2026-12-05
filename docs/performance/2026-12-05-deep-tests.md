# Deep logical testing and priority-path correction — 2026-12-05

## Scope and shipping status

This investigation tests the existing legacy server transport, not the optional shared-relay or reorder experiments. Production VPN processes on both VPSs remained running with unchanged PIDs (primary 31071, secondary 14946). No accelerated APK was built or released in this investigation. APK 1.2.2 does not include these new client fixes.

## Confirmed scheduler defect

For small priority packets (<=128 bytes, including many encapsulated TCP ACKs), the old dispatcher read the bulk rrIndex without advancing it on a successful priority enqueue. Sustained small-packet traffic could therefore remain on one healthy worker until a gap, bulk scheduling, or queue saturation moved the index.

The pre-fix regression against the extracted, behavior-preserving original code failed:

```
continuous ACK starvation: worker 0 received 64/64, expected 8
```

An independent priority cursor now advances after each successful enqueue. It skips full priority queues, retains the original bulk fallback when all priority queues are full, and does not change bulk chunking or raw-TUN UDP flow pinning. The helper requires the dispatcher mutex and transfers ownership to exactly one queue only on success.

## Full-path two-VPS A/B and reverse-order confirmation

The same Linux client source and Go toolchain built both binaries. The baseline uses an overlay containing the original dispatcher, while the candidate uses the corrected dispatcher. Optional path diagnostics are identical in both binaries. No shared-relay or receive-reordering feature was enabled. Traffic traversed real existing VK TURN allocations, the existing DTLS/obfuscation path, WireGuard, and SOCKS on the second VPS.

Only three existing idle assigned call hashes were reused. No VK calls were created, and no mass VK API request loop was run. A separate temporary three-call access was created and then verified revoked. Each case waited for all 8 or 24 requested workers, performed a warmup, and completed two single-TCP 6,000,000-byte downloads plus four concurrent 1,500,000-byte downloads.

First order: baseline 1 call, corrected 1 call, corrected 3 calls, baseline 3 calls. Confirmation reversed this order. This gives four completed single-TCP samples per variant and call count, not a large population or a phone capacity test.

| Configuration | Baseline samples, Mbit/s | Corrected samples, Mbit/s | Median baseline → corrected |
|---|---|---|---|
| 1 call × 8 workers | 3.942176; 2.356288; 4.899456; 3.151672 | 11.790712; 9.353072; 10.206248; 9.529480 | 3.546924 → 9.867864 |
| 3 calls × 8 workers | 5.248192; 4.299912; 3.792064; 3.509536 | 18.497104; 16.489176; 18.677040; 17.890416 | 4.045988 → 18.193760 |

Four-TCP aggregate results, by first/confirmation run:

- Baseline 1 call: 3.023762 / 2.685069 Mbit/s.
- Corrected 1 call: 10.126070 / 8.141455 Mbit/s.
- Baseline 3 calls: 5.132637 / 2.543070 Mbit/s.
- Corrected 3 calls: 22.262220 / 12.701233 Mbit/s.
- Direct control transfers: 113.274336, 120.754712, 117.431192, 111.692840 Mbit/s.

Every timed transfer completed with HTTP 200 and curl exit 0. Readiness alone is not proof of traffic usage; the optional per-worker counters also recorded both directions on the paths. In the first corrected 1-call case, upstream per-path packet counts were 1565–1569; for 3 calls, 576–581. These counters include transport-session payload traffic, not exclusively TCP ACKs or authenticated application goodput. No client ReturnCh drops were recorded in these cases; this does not prove the entire network was lossless.

Binary SHA-256:

- Baseline: `40d27eb6d8ba7ac43ed5cbde02eb5c3e7d9a3161e358b454cf5fc94b9c649fc2`.
- Corrected: `c920377afca9648705c65f53aeca76ec76bef7e6a01bec68d1476c6b28450e4a`.

Machine-readable samples and path distributions: [2026-12-05-priority-ack-results.json](2026-12-05-priority-ack-results.json).

## Generated logical scenarios

24,576 seeded subtests, with race detection:

- 4,096 priority-queue fairness/admission scenarios across 1–80 workers, including full and healthy queues, exact packet counts, and balance.
- 8,192 account-worker-plan scenarios: defaults, negative/oversized requests, 1–10 hashes, and per-hash/global limits.
- 4,096 concurrent worker-churn operation seeds: actual Register/Unregister calls, queue ownership, zero-worker periods, producer/retirement interleavings, and exact-once accounting. Operation sequences are reproducible; goroutine interleavings intentionally vary under the runtime and race detector.
- 4,096 packet-order permutations.
- 4,096 reorder-buffer ownership/bounds scenarios: gaps, duplicate metadata, key rotation, malformed headers, extreme counters, timeouts, byte preservation, and close cleanup.

Final local validation also passed 58 Python tests and 45 Android JVM tests (zero failures/errors), including compilation after the worker-setting transaction fix. Machine-readable counts: [2026-12-05-deep-test-summary.json](2026-12-05-deep-test-summary.json). The final client selection contains 16,411 passing subtests/tests; the server/reorder selection contains 8,222. Those totals include the 24,576 seeded subtests, not additional independent scenarios.

These are generated logical subtests, not 24,576 separate network experiments, an exhaustive proof, or thousands of VK calls.

Reproduction:

```sh
cd go_client
go test -race -count=1 -timeout 120s -run '^Test(Graphite|AccountWorkerPlan|FlowPin|Chunk)' .
cd ..
go test -race -count=1 -timeout 120s ./server ./experiments/multipath/client
python3 -m unittest discover -s tests -v
./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest \
  -x :app:buildNativeLibs -x :app:buildServerAsset -x :app:buildServerAssetArm64
```

Full-path private harnesses and raw test logs were kept on the authorized VPSs under `/root/graphite-work/deep-tests-20261205` and `/root/graphite-ack-20261205`. Temporary credentials and private raw client logs were removed after testing. Do not publish entire work directories, private APK signing material, administrator tokens, account sessions, or TURN credentials.

## Other confirmed configuration defects and fixes

1. Admin start unconditionally imported the personal admin subscription (normally 1×4), overwriting an imported custom subscription. Added an explicit persisted VPN source, a source selector in settings, an active-source label, and a tested start decision. Explicitly chosen subscriptions no longer go through the personal-admin importer. This source-code finding does not establish which profile the user's earlier phone test actually used.
2. Server refresh updated the general worker setting but not the separate worker-per-hash setting consumed by account mode. Both worker keys are now updated in the same DataStore transaction for server-managed imports and refreshes. Python source-wiring guards cover the connection between these call sites and the transaction; they are not Android DataStore runtime tests.
3. The disabled experimental reorder buffer unnecessarily delayed a now-contiguous packet after a capacity flush. A pre-fix regression failed with `pending=1 last_emitted=513`; the buffer now re-evaluates the packet after flushing. This was an experimental prototype defect, not a deployed production speed defect. Reordering remains opt-in/off by default.

## Boundaries

The repeat and reverse-order controls support a real improvement on this two-VPS path. They do not establish 100 Mbit/s, linear per-hash scaling, concurrent-user capacity, phone Wi-Fi/mobile handover behavior, or immunity from VK limits/bans. No quota or cryptographic/replay check was bypassed. Prior negative shared-relay/reorder experiments remain negative/inconclusive; their results were not retroactively replaced by this client-scheduler result.

Protocol references for further design work: [WireGuard conceptual overview](https://www.wireguard.com/), [MPTCP RFC 8684](https://www.rfc-editor.org/rfc/rfc8684.html), and [Linux MPTCP documentation](https://docs.kernel.org/networking/mptcp.html). MPTCP is not a drop-in guarantee that ordinary WireGuard/TURN traffic will aggregate linearly.
