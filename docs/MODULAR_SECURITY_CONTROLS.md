# Modular security controls

This file records the first reusable controls added for the security-hardening work.

## SecurityInputPolicy
A central set of strict input-size and identifier rules:
- UTF-8 byte limits (not character counts).
- Identifier allowlist that rejects path separators and control characters.
- File-name checks against traversal and reserved path characters.
- A bounded control-frame check.

These helpers are not automatic interceptors. The P2P session now calls them before decoding encrypted frames, saving outgoing chat text, accepting decrypted chat text, and forwarding file-transfer frames. The file-transfer codec validates manifest/chunk frame sizes and sanitized file names before the receiver creates output files.

## SecuritySlidingWindowRateLimiter
A synchronized in-memory sliding-window limiter:
- Separate request window per validated subject.
- Bounded number of tracked subjects.
- New subjects are denied while the table is full.
- Clock rollback is rejected.
- Expired state is pruned.

Use Android's monotonic SystemClock.elapsedRealtime() for nowMillis. The limiter resets after process death and must not be presented as a server-side or persistent abuse defense.

## Current integrations
- P2P chat: outgoing user messages are limited to 60/minute; incoming chat frames are limited to 120/minute per session. Message text is bounded to 4 KiB UTF-8.
- P2P control: session-init, call-control and receipt frames share a 60/minute inbound control limit per session.
- P2P file transfer: file frames are bounded to 96 KiB UTF-8 and limited to 40 frames/second in each direction per session. The transport also rejects binary and oversized WebRTC data-channel frames before UTF-8 decoding.
- Local storage node: client IPs are hashed before tracking; requests are limited to 600/minute per IP before entering the worker queue. The limiter tracks at most 256 IP keys and returns HTTP 429 on overflow.
- File transfer: filenames are sanitized and checked against traversal/reserved characters; manifest and chunk parsers reject oversized frames before JSON parsing.
- DHT signaling: publication is limited to 10 attempts/minute and polling to 25 attempts/minute per channel instance; SDP is capped at 24 KiB UTF-8 and fetched signal records at 48,000 UTF-8 bytes to stay within the DHT record limit.

These are process/session-local limits, not global account limits. They do not replace endpoint authentication, cryptographic verification, or server-side abuse controls. Thresholds require device and real-network testing to avoid blocking legitimate bulk transfers.

## Next integration gates
1. Add equivalent rate limits to invite creation and DHT signaling publication/polling.
2. Add socket-level integration tests for HTTP 429 and worker-queue saturation.
3. Add P2P two-device tests for legitimate message bursts and large-file transfer throughput.
4. Add a privacy-safe security health report and redacted event audit.
5. Keep all unintegrated helpers clearly marked as foundations, not active protections.
