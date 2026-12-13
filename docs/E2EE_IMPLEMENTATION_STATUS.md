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
- Public contact identity bundle containing Nexor ID plus encryption/signing public keys; SHA-256 safety fingerprint over all three fields, plus bounded JSON import/export and constant-time identity-byte comparison. This is a core primitive only; the app does not yet show or persist trusted contacts.
- Unit tests for recipient-only decryption, wrong recipient, wrong context, ciphertext tampering, signature verification, wrong sender key, routing-metadata tampering, and contact-bundle fingerprint stability/tampering.

## Security limitations still open

- Contact bundle/fingerprint primitives now exist, but keys are not yet bound to verified Nexor IDs in the app. A key received from an untrusted source is not proof of identity. QR scanning, user-visible safety-number comparison, trusted-contact persistence, and key-change warnings are still required before trusting a contact.
- Replay/duplicate detection is implemented in a bounded local ID store. Message timestamp freshness policy is still not implemented.
- A WebRTC reliable/ordered data-channel transport foundation and WebSocket signaling client have been added in this branch, with a small Node signaling prototype under `signaling-server/`. However, no secure signaling endpoint is deployed/configured, no TURN server is configured, and no successful two-device connection test has been completed.
- The main app UI does not instantiate the P2P message session; there is still no contact creation/key-verification UI or chat screen. Delivery receipts and retry are implemented in the session layer but not yet exercised by a two-device integration test. The session layer accepts verified keys from its caller, but key exchange and safety-number verification are not implemented.
- The Android keyset stores have not yet been wired into app startup or moved to a dedicated background dispatcher. Do not call these blocking load operations on the main/UI thread.

## Safety and product claims

Do not call this complete E2EE and do not send real private conversations through the current app. The cryptographic envelope is not yet connected to a network transport or verified contact identities. Do not merge this branch as a finished messaging release.

Next: integrate QR/safety-number comparison and trusted-contact persistence, then wire the session into the chat UI; deploy signaling behind TLS and configure its WSS URL; connect the session and receipt/retry lifecycle to the chat UI; then test two independent Android devices on same and different networks. Signaling may exchange connection metadata only; it must never receive message plaintext or private keys.
