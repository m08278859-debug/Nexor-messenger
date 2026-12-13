# E2EE implementation status

Status: **cryptographic message envelope foundation; not production-ready and not complete E2EE**.

## Implemented in this branch

- Google Tink 1.24.0 Android dependency.
- HPKE message encryption using X25519, HKDF-SHA256, and AES-256-GCM.
- Recipient public-key export.
- Persistent HPKE device identity keyset stored in private preferences and wrapped by Android Keystore; startup fails closed if Tink reports that Keystore wrapping is unavailable.
- Separate persistent ECDSA P-256 signing identity, also wrapped by Android Keystore and configured to fail closed if Keystore wrapping is unavailable.
- Signed encrypted message envelope. Signature covers version, message ID, sender ID, recipient ID, conversation ID, timestamp, and ciphertext using a deterministic length-prefixed binary encoding.
- Verification with a contact's supplied public signing key before decryption.
- Incoming envelope receiver with duplicate-message rejection and persisted replay identifiers.
- Replay guard fails closed at its configured capacity instead of deleting old identifiers.
- P2P message-session layer connects WebRTC payloads to signature verification, decryption and encrypted local history.
- Versioned P2P wire frames distinguish message envelopes from control receipts.
- Delivery receipts are signed by the receiving device; the sender verifies the trusted contact signature and routing identity before marking an outgoing message DELIVERED.
- Outgoing messages remain in encrypted local history as PENDING/SENT_TO_TRANSPORT until a verified receipt arrives; retryPending() retransmits them after reconnection.
- Duplicate messages are re-acknowledged after signature/routing verification, allowing recovery when an earlier receipt was lost.
- Local message history encrypted at rest with AES-256-GCM using an Android Keystore key.
- Public contact identity bundle containing Nexor ID plus encryption/signing public keys; SHA-256 safety fingerprint over all three fields, plus bounded JSON import/export and constant-time identity-byte comparison.
- User-facing manual contact verification: paste/import the public bundle, display its full SHA-256 fingerprint, require the user to enter the independently compared fingerprint, and show a separate explicit confirmation when a previously trusted contact's keys change.
- Trusted contact records are encrypted/authenticated with AES-256-GCM using a key held by Android Keystore; records are scoped to the app-private storage.
- Unit tests for recipient-only decryption, wrong recipient, wrong context, ciphertext tampering, signature verification, wrong sender key, routing-metadata tampering, and contact-bundle fingerprint stability/tampering.

## Security limitations still open

- Contact verification is manual text/JSON import and fingerprint comparison; QR camera scanning and contact discovery/invites are not implemented. A fingerprint must be compared through a separate trusted channel. The app does not automatically verify a person's real-world identity.
- Replay/duplicate detection is implemented in a bounded local ID store. Message timestamp freshness policy is still not implemented.
- A WebRTC reliable/ordered data-channel transport foundation and WebSocket signaling client have been added in this branch, with a small Node signaling prototype under `signaling-server/`. However, no secure signaling endpoint is deployed/configured, no TURN server is configured, and no successful two-device connection test has been completed.
- The app UI now exports the device public identity bundle, imports a contact bundle, compares and stores verified fingerprints, shows key-change confirmation, accepts a WSS endpoint and one-time room token, and creates a P2P chat session. It can send/receive messages, show local encrypted history, and manually retry pending messages. These paths are not yet validated on two independent devices. The session layer accepts verified keys from its caller, but key exchange and safety-number verification are not implemented.
- The Android keyset stores have not yet been wired into app startup or moved to a dedicated background dispatcher. Do not call these blocking load operations on the main/UI thread.

## Safety and product claims

Do not call this complete E2EE and do not send real private conversations through the current app. The cryptographic envelope is not yet connected to a network transport or verified contact identities. Do not merge this branch as a finished messaging release.

Next: add QR scanning/invites and a production connection setup; deploy signaling behind TLS and configure a real WSS endpoint; add/configure TURN fallback; then test two independent Android devices on the same and different networks, including reconnects, duplicate receipts, key changes, and offline retries. Signaling may exchange connection metadata only; it must never receive message plaintext or private keys.
