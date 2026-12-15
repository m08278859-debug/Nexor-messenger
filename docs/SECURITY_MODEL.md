# Nexor Messenger security model

This document distinguishes implemented prototype protections from unfinished work.

## Implemented in 0.3.0 feature branch

- Local nickname and random profile ID; no phone number, email, or Google login.
- Profile data encrypted with AES-256-GCM before storage in app-private preferences; the key is held by Android Keystore.
- Android backup disabled.
- Android `FLAG_SECURE` is enabled on the main activity to block ordinary screenshots, screen recording and recent-app previews; it cannot stop an external camera or a compromised/rooted device.
- The active chat path uses vodozemac Olm sessions with a ratcheting message state; the recipient's one-time pre-key signature is verified before outbound session establishment. Message payloads are sent only over the encrypted WebRTC data channel.
- The local storage-node endpoint authenticates each non-health request with HMAC-SHA256 over method, path, timestamp, nonce and body digest; it rejects stale/replayed requests, bounds concurrent work and nonce memory, and verifies chunk size plus SHA-256 before returning stored bytes.
- Temporary chunk replacement uses a same-directory move so a failed replacement does not intentionally delete the previous stored block.
- Trusted contact public-key bundles encrypted/authenticated locally with an Android Keystore AES-GCM key.
- Message history encrypted at rest with an Android Keystore AES-GCM key.
- HPKE message encryption using X25519 / HKDF-SHA256 / AES-256-GCM.
- ECDSA P-256 signatures over routing metadata and ciphertext.
- Manual fingerprint comparison and explicit key-change confirmation.
- WSS signaling service forwards WebRTC negotiation metadata only.
- Small attachments (up to 96 KiB) are embedded in the signed/encrypted message payload.
- Optional notifications for received messages while the P2P session remains active.
- Local heuristic text/link checks run before sending; message content is not uploaded for scanning. These checks are not a reputation database or antivirus.

## Important limitations

- Nexor uses vodozemac Olm ratcheting, but it is not the Signal application protocol and has not had an independent protocol review. The current contact pre-key bundle and manual fingerprint-verification flow are experimental.
- No independent security audit has been performed.
- `FLAG_SECURE` is a privacy barrier, not a defense against malware, rooted devices, external cameras, or data copied by a recipient.
- No verified two-device interoperability test has been recorded.
- WebRTC uses STUN for direct connectivity; TURN fallback is not configured. Direct P2P can expose network addresses to the peer. The local storage-node endpoint uses HTTP on the local network, not TLS; HMAC authenticates requests and the endpoint stores opaque ciphertext chunks, but local-network metadata is not encrypted in transit.
- No persistent background chat connection or push notifications when the app is closed. Messages remain in the sender's encrypted local outbox until a direct P2P connection is available.
- No offline mailbox/store-and-forward.
- Attachments are limited to 96 KiB; no large-file transfer or chunk resume.
- Contact identity is manually exchanged and verified by comparing a full fingerprint through a separate trusted channel. The app does not independently prove a person's real-world identity.
- Signaling and peers can observe some network metadata; direct P2P may expose network addresses to the other peer.
- The local admin password is only a local UI gate. It is not server-enforced authorization and can be bypassed on a modified or compromised device.

## Additional modular limits now wired on the feature branch

- Outgoing chat messages are limited to 60 per minute per active P2P session; incoming chat frames are limited to 120 per minute per session. Message bodies are capped at 4 KiB UTF-8.
- Session-init, call-control and delivery-receipt control frames share a 60-per-minute inbound session limit.
- P2P file-transfer frames are capped at 96 KiB UTF-8 and limited to 40 frames per second in each direction per active session.
- The local storage node applies a 600-requests-per-minute per-client-IP limit before adding work to its bounded worker queue; excess requests receive HTTP 429. IP addresses are hashed before being used as limiter keys.
- DHT signaling publication is limited to 10/minute and polling to 25/minute per channel instance. SDP and fetched signal records have explicit UTF-8 byte caps that fit the current DHT record size limit.
- File manifest/chunk parsing checks frame size before JSON parsing; sanitized output names are checked against traversal and reserved path characters.
- The sliding-window limiter uses monotonic elapsed time, rejects clock rollback, bounds tracked subjects, and has a regression test for the zero-time boundary.

These controls are session/process-local and are not global abuse prevention. Their thresholds still require Android device and two-device network testing. They do not make the prototype production-ready or independently audited.

## Safe product claims

Do not call Nexor anonymous, production-grade, or independently audited. Do not tell users their conversations are absolutely safe. Describe only the implemented cryptographic flow and its limitations. The current build is for controlled testing, not sensitive private conversations.


## Strict storage-node HTTP parsing

- The local node accepts only a small, explicit HTTP/1.1 request subset: GET, PUT and DELETE on exact known routes. Query strings, path traversal, unknown methods and non-canonical request targets are rejected.
- Duplicate headers, malformed header names, control characters, transfer-encoding, content-encoding and Expect are rejected. This avoids ambiguous body framing and request-smuggling-style parser differences.
- PUT requires one canonical bounded Content-Length. GET and DELETE cannot carry a non-empty request body.
- Unit tests cover duplicate headers, unsupported framing, malformed paths and body-length edge cases.
- The endpoint remains plain HTTP on the local network; this change hardens parsing but does not provide TLS or hide local-network metadata.

## Storage-node credential and request-authentication hardening

- Local storage-node HMAC timestamps must be canonical 13-digit epoch-millisecond values and fall within a bounded clock-skew window. The range check avoids subtraction/absolute-value overflow on attacker-controlled integers.
- HMAC signatures and nonces must use the exact unpadded URL-safe Base64 lengths generated by Nexor; malformed encodings are rejected before comparison. Signature comparison uses a constant-time byte comparison.
- The storage-node API token record has a fixed expected AES-GCM packed size. The app checks its size before reading the file into memory.
- If the encrypted node-token file is malformed or Android Keystore cannot decrypt it, the service now fails closed and preserves the original file. It no longer silently deletes the credential and invents a replacement token. Recovery must be an explicit reset/re-registration action.
- Tests cover extreme timestamp values, malformed signature/nonce encodings, and strict encrypted-token record size validation.

## Coordinator response and storage-task payload limits

- Coordinator responses are read through bounded streams instead of unbounded response-body string allocation. Task claims are capped at 1,500,000 bytes; node lists and metrics have smaller independent limits.
- A storage task's Base64 ciphertext is length-checked before decoding, must use canonical standard Base64, and is limited to 1 MiB decoded data. The decoded chunk is then checked against its SHA-256 chunk ID before storage.
- Unit tests cover canonical decoding, malformed/padded/whitespace input, and oversized payload rejection before decoding.
- These limits reduce memory-exhaustion risk from malformed coordinator responses; they do not replace HTTPS certificate validation, server authorization, or deployment security.

## Coordinator credential recovery

- A saved coordinator token is now size-bounded before reading and decrypted only with the existing Android Keystore key. A missing key, invalid authentication tag, malformed file or invalid token format is reported as an error rather than treated as an absent token.
- The storage service reuses a valid saved token instead of registering a fresh coordinator identity on every service start. If the saved credential is damaged, it stops coordinator participation and reports that explicit recovery is required; it does not silently replace the credential.
- The encrypted token file is preserved on failure. Automatic recovery/rotation is intentionally not attempted because that could hide local tampering or create duplicate node identities.

## Encrypted history integrity handling

- Conversation reads now have an explicit integrity-reporting API. Records that fail AES-GCM authentication, parsing, or filename-to-message-ID validation are counted and identified only by their hashed storage IDs.
- The integrity-aware read leaves damaged files untouched so a future recovery/export workflow can inspect them; it does not silently delete or overwrite them.
- The compatibility read API fails closed with MessageHistoryIntegrityException instead of silently presenting a partial history as complete.
- This detects local history corruption or Keystore/key mismatch; it does not recover unreadable plaintext. Users should not uninstall or clear app data while an integrity warning is unresolved.
- Automated JVM tests cover clean-read behavior and fail-closed reporting. Android device/Keystore invalidation tests remain outstanding.


## Trusted contact identity-store hardening

- Contact IDs are restricted to the shared safe-identifier policy before they are used for trusted-key file lookup or deletion.
- Contact identity bundles are bounded by UTF-8 byte size, not character count, so multibyte text cannot bypass the input limit.
- Trusted-contact records are size-bounded before file reads, must reside directly inside the app-private contact directory, and use canonical Base64 encoding for the sealed AES-GCM payload.
- AES-GCM authentication failure, malformed records, missing Keystore keys and corrupt entries are reported as integrity errors. The app preserves the original files and does not create a replacement Keystore key when an existing contact record is present.
- Listing contacts now fails visibly if any stored identity cannot be verified; it no longer silently hides unreadable or corrupt records.
- Writes remain same-directory temporary-file commits with an fsync before rename. Key-change replacement still requires a separate explicit confirmation after fingerprint comparison.
- JVM tests cover unsafe IDs, oversized multibyte bundles and identity round trips.

These changes protect local identity records against malformed input, silent partial listings and accidental key replacement. They do not prove that a fingerprint belongs to a real person, protect a rooted/compromised phone, or replace a full encrypted-chat protocol review.

## Olm peer identity binding

- Each persisted conversation ratchet is pinned to a SHA-256 fingerprint derived from the Nexor ID and the contact's long-term Curve25519 and Ed25519 identity keys plus its message-signing public key. Rotating one-time prekeys do not change this binding.
- A saved Olm session cannot be reused when the imported contact identity changes. Older sessions without a recorded identity binding fail closed and require an explicit session reset after independently checking the contact fingerprint.
- The reset action removes the selected conversation's saved ratchet pointer, pending handshake and old encrypted session pickle; it preserves encrypted message history. The next connection starts a fresh Olm handshake.
- This prevents accidental silent reuse of a ratchet after contact-key replacement. It does not replace the full manual fingerprint comparison, and it has not yet been validated in a two-device test.

## Pending Olm handshake record validation

- Pending handshake records are bounded before JSON parsing; conversation/session identifiers and the saved first Olm frame have explicit byte limits.
- A malformed or oversized persisted handshake record now raises a visible integrity error instead of being silently treated as absent. The stored record is preserved for diagnosis.
