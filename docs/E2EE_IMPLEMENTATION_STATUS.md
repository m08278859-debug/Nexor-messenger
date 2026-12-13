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
- Unit tests for recipient-only decryption, wrong recipient, wrong context, ciphertext tampering, signature verification, wrong sender key, and routing-metadata tampering.

## Security limitations still open

- Contact public keys are not yet bound to verified Nexor IDs. A key received from an untrusted source is not proof of identity. QR/safety-number verification and key-change warnings are required before trusting a contact.
- Replay/duplicate detection and timestamp freshness policy are not implemented. A valid signed envelope can currently be replayed by a transport.
- A WebRTC reliable/ordered data-channel transport foundation and WebSocket signaling client have been added in this branch, with a small Node signaling prototype under `signaling-server/`. However, no secure signaling endpoint is deployed/configured, no TURN server is configured, and no successful two-device connection test has been completed.
- No message UI, encrypted local history, delivery acknowledgements, retry, duplicate/replay store, or two-device integration tests. The WebRTC transport currently accepts/sends serialized signed-encrypted envelopes, but app startup, contact-key verification, incoming signature verification/decryption, and persistence are not wired into it.
- The Android keyset stores have not yet been wired into app startup or moved to a dedicated background dispatcher. Do not call these blocking load operations on the main/UI thread.

## Safety and product claims

Do not call this complete E2EE and do not send real private conversations through the current app. The cryptographic envelope is not yet connected to a network transport or verified contact identities. Do not merge this branch as a finished messaging release.

Next: deploy the signaling service behind TLS and configure its WSS URL; wire persistent crypto identities and verified contact keys into the transport; implement receive/verify/decrypt, local encrypted history, acknowledgements/retry and replay protection; then test two independent Android devices on same and different networks. Signaling may exchange connection metadata only; it must never receive message plaintext or private keys.
