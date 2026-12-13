# E2EE implementation status

Status: **experimental P2P encrypted messaging prototype; not production-ready and not independently audited**.

## Implemented in this branch

- Google Tink 1.24.0 HPKE using X25519, HKDF-SHA256, and AES-256-GCM.
- Persistent encryption and ECDSA P-256 signing identities protected through Android Keystore-backed key storage.
- Signed encrypted message envelopes binding version, message ID, sender ID, recipient ID, conversation ID, timestamp, and ciphertext.
- Verification with a locally trusted contact signing key before decryption.
- Manual public contact bundle import, full SHA-256 fingerprint comparison, local listing of verified contacts, and explicit re-verification for key changes.
- Encrypted/authenticated local trusted-contact records.
- WebRTC reliable/ordered data channel and WSS signaling client.
- Node signaling server deployed to Railway. It forwards offer/answer/ICE candidates only and does not implement message storage or delivery.
- Message session integration: encrypt, sign, send, verify, decrypt, persist local history, signed delivery receipt, replay/duplicate handling, and retry pending messages.
- Android UI for local profile, key bundle export, contact import/verification and saved-contact selection, P2P setup, text chat bubbles, delivery states, and retry.
- Small attachment codec and UI: up to 96 KiB, encoded inside the normal message payload, saved via Android document picker. Attachments are therefore protected by the same message encryption/signature path.
- Automatic on-device warnings before sending text containing possible secrets or risky URL structures; optional local Android notifications for received messages while the P2P session is active.
- Unit tests for cryptographic envelope creation, recipient-only decryption, signature checks, tampering, contact trust, delivery receipts, and attachment payload validation.

## Open limitations

- No TURN fallback is configured. STUN-only connectivity can fail behind restrictive NATs or some mobile networks.
- No verified successful test between two independent Android devices has been recorded. CI tests are not a substitute for this.
- The signaling service has a public WSS address and Railway's internal healthcheck passed; independent end-to-end WSS/WebRTC session validation is still pending.
- No push notification service or persistent background connection exists. Notifications are emitted only while the app's P2P session is alive.
- No offline mailbox/store-and-forward. Messages remain on the sender's device until the recipient reconnects and the sender retries.
- Attachments are limited to 96 KiB. Large-file chunking, resume, media preview, and gallery are not implemented.
- Contact exchange is manual JSON + independently compared fingerprint. QR scanning, discovery, and automatic invitations are not implemented.
- No multi-conversation inbox, chat search, avatar/profile pages, group chats, or Signal Protocol / Double Ratchet.
- No independent cryptographic or application security audit. Do not send sensitive private conversations through this prototype.

## Security and product claims

Do not claim anonymity, production-grade security, or independently audited E2EE. The app uses a prototype application-level signed HPKE envelope and manual trust establishment. Users must compare contact fingerprints through a separate trusted channel. Network metadata may still be visible to signaling infrastructure and the direct peer.
