# Nexor Messenger — Security Engineering Roadmap

## Goal

Build a security program around two equal workstreams:
- 50k-line ambition: new security capabilities — independently testable security subsystems.
- 50k-line ambition: hardening existing capabilities — improve correctness, resilience, observability and tests.

These are planning targets, not a requirement to generate filler. Count only meaningful production code and tests. Do not duplicate logic or generate meaningless wrappers to hit a line count. A smaller implementation with clear invariants and strong tests is safer than 100,000 unreviewed lines.

## Non-negotiable architecture constraints
1. End-to-end encrypted message content is readable only on participating user devices.
2. An undelivered message remains in the sender's encrypted local outbox until direct P2P delivery succeeds. No server-side mailbox or relay queue without explicit product approval.
3. Storage nodes may hold opaque encrypted file chunks only; they must not receive message plaintext or decryption keys.
4. Never silently downgrade encryption. If identity or session verification fails, stop delivery and show a clear warning.
5. Keep main untouched until the owner explicitly approves a merge.
6. Do not claim a control is effective until tests demonstrate it; record residual risks and limitations.

## Workstream A — new security capabilities (50k-line planning allocation)

### A1. Device identity and trust
- Stable device identity backed by Android Keystore.
- Signed device enrollment and explicit contact verification.
- Device revocation and key-rotation state machine.
- Clear warning when a contact's identity key changes.
- Tests for forged, expired, replayed and revoked identity bundles.

### A2. Session lifecycle and abuse resistance
- Explicit session states, expiry and recovery.
- Replay and duplicate-delivery handling with bounded persistent state.
- Downgrade prevention and protocol-version negotiation.
- Rate limits for invites, handshakes, file offers and malformed frames.
- Safe handling of concurrent sessions and reconnect races.

### A3. File and media safety
- Isolated temporary receive directory and strict quotas.
- Streaming signature validation and content-type allowlists.
- Archive traversal and decompression-bomb defenses.
- Safe preview policy; never auto-execute received content.
- Integrity verification before exposing a completed file.
- Clearly label heuristic checks as file validation, not antivirus.

### A4. Local storage node security
- Authenticated request protocol with bounded parsing and request sizes.
- Replay protection with bounded nonce state.
- Atomic writes and integrity checks.
- Quotas per peer and global storage quota.
- Explicit lifecycle, authorization and audit events.
- Document that local HTTP metadata is not encrypted in transit; consider a reviewed TLS/mutual-auth design before exposing nodes beyond a trusted local network.

### A5. Privacy controls
- Minimize message metadata and diagnostic collection.
- Redact secrets, tokens, message bodies and key material from logs.
- Screenshot protection with a documented usability limitation.
- Safe notification previews and lock-screen privacy controls.
- Clear data export, deletion and backup behavior.

### A6. Security monitoring and self-checks
- Local security health report based on verifiable app state.
- Detect missing/invalid keys, unexpected config changes, failed integrity checks and unsupported protocol versions.
- Explain findings and offer safe recovery actions; do not silently rewrite keys or claim to self-heal compromised devices.
- Signed, versioned security policy bundled with the app.
- Tamper-evident local event chain where feasible; do not describe it as tamper-proof on a rooted device.

### A7. Secure update and supply-chain controls
- Dependency inventory and pinned versions.
- Automated vulnerability and license checks.
- Reproducible-build investigation and artifact provenance.
- Release signing and key custody procedures.
- Review workflow for changes to cryptography and network boundaries.

## Workstream B — harden existing code (50k-line planning allocation)

### B1. Cryptography
- Review all vodozemac JNI boundaries and native error handling.
- Ensure key material is zeroized where practical and never logged.
- Validate nonce, associated data, frame length and encoding at every boundary.
- Add known-answer, property-based and fuzz tests.
- Test identity mismatch, key rotation, corrupted ciphertext and failed authentication.
- Do not invent a custom cryptographic protocol.

### B2. Encrypted local history and outbox
- Verify AES-GCM usage, unique nonce generation and AAD binding.
- Make writes crash-safe and atomic.
- Never silently drop unreadable history; surface a recoverable integrity error and preserve original bytes for diagnosis/export.
- Test Keystore invalidation, restore to a different device, interrupted writes, disk full and app upgrade.
- Ensure pending messages remain local to the sender until P2P delivery.

### B3. P2P and WebRTC
- Verify authenticated peer identity before accepting application data.
- Enforce strict frame limits, message sequencing and bounded buffering.
- Handle disconnect/reconnect and duplicate delivery deterministically.
- Document STUN/TURN behavior and IP-address visibility.
- Do not claim background delivery when Android has stopped the process or the device is offline.

### B4. Android platform security
- Audit exported components, intent filters, deep links and permissions.
- Enforce secure network configuration and reject cleartext remote traffic.
- Review foreground service behavior, wake locks and battery impact.
- Test process death, force-stop, reboot, lock-screen and permission revocation.
- Review backup/restore and debug-build exposure.

### B5. Storage node and local API
- Add tests for malformed HTTP, oversized headers/bodies, slow clients and queue saturation.
- Ensure path validation prevents traversal and symlink escapes.
- Verify concurrent writes, replacement failure and quota races.
- Ensure every response has correct status and valid JSON.
- Verify that storage endpoints never expose message plaintext or key material.

### B6. Build, tests and review
- Unit tests, integration tests, fuzzing and static analysis.
- Two-device test matrix across Android versions and network conditions.
- Threat-model review for every trust boundary.
- Security regression tests for every fixed vulnerability.
- Release checklist and explicit known-limitations report.

## Acceptance gates
A security feature is complete only when all relevant gates pass:
1. Code review of the implementation and threat model.
2. Automated unit and regression tests.
3. Negative tests proving malformed, forged, replayed and oversized inputs are rejected.
4. Android lint, native tests, build and static analysis.
5. Two-device verification for P2P and key trust flows.
6. Documentation of what is protected, what is not, and what metadata remains visible.
7. No release claim of independent audit, antivirus, perfect privacy or leak-proof operation unless separately verified.

## Current known limitations to resolve
- Direct WebRTC connectivity can reveal network addresses to the peer.
- TURN and automatic production signaling are not configured.
- Background P2P delivery is not guaranteed after Android stops the app.
- The storage-node HTTP API does not provide TLS transport confidentiality on the local network.
- The file guard is a heuristic intake validator, not a full antivirus engine.
- Two-device security verification and an independent external audit have not been completed.

## Progress tracking
Track each subsystem with: owner, threat model, code paths, tests, CI result, device-test result, residual risks and review date. Never mark a subsystem complete merely because files or lines were added.