# E2EE implementation status

Status: **experimental P2P encrypted messaging prototype; not production-ready and not independently audited**.

## Implemented in this branch

- Active P2P chat uses the vodozemac Olm ratchet after contact identity has been manually verified. Chat payloads are encrypted and authenticated by the Olm session.
- The initial Olm session is established from the recipient's signed one-time-key bundle. The remote Curve25519 identity key is taken from the locally trusted contact bundle.
- Account and Olm session pickles are encrypted with vodozemac using a random pickle key; Android Keystore wraps that pickle key with AES-256-GCM.
- Persistent encryption and ECDSA P-256 signing identities are protected through Android Keystore-backed key storage.
- Manual public contact bundle export/import, full SHA-256 fingerprint comparison, encrypted local trusted-contact records, and explicit re-verification before accepting changed keys.
- WebRTC reliable/ordered data channel and WSS signaling client. The signaling service forwards offer/answer/ICE candidates; it does not store chat messages.
- Message session integration: encrypt, send, decrypt, persist local history, signed delivery receipts, replay/duplicate handling, and retry of pending messages when the peer connection/session becomes available.
- Local message history uses AES-256-GCM and Android Keystore. V2 records bind the message filename as authenticated additional data; legacy V1 records remain readable.
- Small attachment codec and UI: up to 96 KiB, encoded inside the message payload and protected by the active Olm transport encryption.
- Automatic on-device warnings before sending text containing possible secrets or risky URL structures; optional local notifications for received messages while the P2P session is active.
- Unit tests cover the cryptographic envelope helpers, recipient-only decryption, signature checks, tampering, contact trust, delivery receipts, and attachment payload validation.

## Legacy components

- Google Tink HPKE (X25519, HKDF-SHA256, AES-256-GCM) and signed HPKE envelope helpers remain in the codebase with tests. The active P2P transport rejects legacy HPKE message frames; they are not the current chat wire path.

## Open limitations

- No TURN fallback is configured. STUN-only connectivity can fail behind restrictive NATs or some mobile networks.
- No verified successful test between two independent Android devices has been recorded. CI tests are not a substitute for this.
- The signaling service's public WSS endpoint and end-to-end WebRTC session still need independent external validation.
- No push notification service or persistent background connection exists. Notifications are emitted only while the app's P2P session is alive; Android may suspend it in the background.
- No offline mailbox/store-and-forward. Messages remain on the sender's device until the recipient reconnects and the sender retries.
- Attachments are limited to 96 KiB. Large-file chunking, resume, media preview, and gallery are not implemented.
- Contact exchange is manual JSON plus independently compared fingerprint. QR scanning and automatic contact discovery are not implemented.
- No multi-device account synchronization, group chats, chat search, avatar/profile pages, or multi-conversation inbox.
- No independent cryptographic or application security audit. Do not send sensitive private conversations through this prototype.

## Security and product claims

Do not claim anonymity, production-grade security, or independently audited E2EE. The current P2P chat path provides Olm session encryption/authentication after manual trust establishment, but network metadata may still be visible to signaling infrastructure and the direct peer. Device compromise, screenshots, notification previews, and plaintext displayed on-screen are outside the protection of transport encryption.

## Ratchet-state persistence

- The Kotlin vodozemac facade persists the updated encrypted session pickle after every successful outbound encryption and inbound decryption. This is required because each Olm operation advances the ratchet; the updated state is saved before the encrypted frame is returned to the transport or plaintext is returned to the chat layer.
- The first outbound handshake persists its initial session pickle and exact first frame before attempting transport. The inbound first-message path persists the updated account pickle and initial session state.
- This is code-path documentation, not proof of crash-consistency on every Android filesystem or successful interoperability between two physical devices. Those still require device-level testing.

## Olm peer identity binding

- Each persisted conversation ratchet is pinned to a SHA-256 fingerprint derived from the Nexor ID and the contact's long-term Curve25519 and Ed25519 identity keys plus its message-signing public key. Rotating one-time prekeys do not change this binding.
- A saved Olm session cannot be reused when the imported contact identity changes. Older sessions without a recorded identity binding fail closed and require an explicit session reset after independently checking the contact fingerprint.
- The reset action removes the selected conversation's saved ratchet pointer, pending handshake and old encrypted session pickle; it preserves encrypted message history. The next connection starts a fresh Olm handshake.
- This prevents accidental silent reuse of a ratchet after contact-key replacement. It does not replace the full manual fingerprint comparison, and it has not yet been validated in a two-device test.
