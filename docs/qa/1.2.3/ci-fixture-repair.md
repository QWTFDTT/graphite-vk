# Diagnostic test-fixture lifecycle repair

On 2026-12-05 a repeated race run reproduced overlapping diagnostic handlers:
`setupDiagServer` replaced global `db` / `serverDiag` while a previous fixture's
accepted packet handler still read them in `answerDiagProbe` / `ReadFrom`.

The fixture now joins its accept loop and all accepted handlers during cleanup.
A positive WaitGroup count covers the accept loop before any handler can be added.
The existing read deadline bounds handler completion. The detector and tests remain
enabled; CI adds three repetitions of diagnostic tests with the race detector.

This modifies only test lifecycle and CI. It does not modify APK runtime code,
server binaries, WireGuard validation, VK credentials or production services.
