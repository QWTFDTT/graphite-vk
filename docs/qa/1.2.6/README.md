# 1.2.6 validation

- Android release build passed (all three ABIs and universal APK).
- JVM: 61 tests, zero failures/errors.
- Python: 79 tests passed.
- Full native client and server suites passed with the Go race detector.
- Reconnect fixtures: Three consecutive runs: 75 UDP TURN/DTLS connect-stop cycles, plus 30 batches each with 1, 8 and 10 parallel TCP TURN + RTP AEAD + DTLS workers (570 TCP sessions); each TCP worker passes an echoed application payload before STOP, and the peer must observe DTLS closure within one second.
- STOP during TURN allocation and DTLS handshake returns within the asserted one-second budget; ordinary session teardown has a two-second assertion.
- Malformed/control responses and NOCONF cannot become a WireGuard configuration or retain the configuration-request lease.
- APK package/version, original signing certificate and 16 KiB ZIP alignment independently checked.

The first test fixture lacked a bounded server handshake/cleanup and could hang after a failed test under concurrent R8 memory pressure. Its server handshake now has an explicit context and accepted connections are closed during cleanup. Subsequent repeated tests exposed a real lost-close-notify/relay-address-reuse bug. The asynchronous DTLS bridge was replaced by a synchronous wrapper with a bounded 100 ms TURN drain and a joined cancellation-close callback before allocation release. The final fixture and results are preserved here; earlier failed stress runs are not represented as passes.

Not performed: physical-device Xiaomi/Android 17 reconnects, real VK/TURN or mobile-operator connectivity, and end-to-end Android VPN traffic on that device. This prerelease does not replace stable 1.2.5. No production VPN service, account, subscription or user data was deleted/reset.
