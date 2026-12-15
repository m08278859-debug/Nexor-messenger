# Modular security controls

This file records the first reusable controls added for the security-hardening work.

## SecurityInputPolicy
A central set of strict input-size and identifier rules:
- UTF-8 byte limits (not character counts).
- Identifier allowlist that rejects path separators and control characters.
- File-name checks against traversal and reserved path characters.
- A bounded control-frame check.

These helpers are not automatic interceptors. A network or UI entry point is protected only after it calls the appropriate validator before parsing, allocating, storing or displaying the value.

## SecuritySlidingWindowRateLimiter
A synchronized in-memory sliding-window limiter:
- Separate request window per validated subject.
- Bounded number of tracked subjects.
- New subjects are denied while the table is full.
- Clock rollback is rejected.
- Expired state is pruned.

Use Android's monotonic SystemClock.elapsedRealtime() for nowMillis. The limiter resets after process death and must not be presented as a server-side or persistent abuse defense. It must be wired into each sensitive operation (invite creation, signaling handshake, file-offer, etc.) before it provides protection there.

## Next integration gates
1. Wire separate rate-limit instances into invite, signaling handshake, file-offer and local-node request entry points.
2. Add integration tests proving each endpoint rejects over-limit requests.
3. Use a central bounded parser for network frames before JSON/protobuf parsing.
4. Add a privacy-safe security health report and redacted event audit.
5. Keep all unintegrated helpers clearly marked as foundations, not active protections.
