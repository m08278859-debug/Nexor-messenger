# Nexor Messenger

Android-first peer-to-peer messenger prototype. Current Android app version: **0.6.0**.

## Implemented in the feature branch

- Native Android app using Kotlin and Jetpack Compose.
- Local nickname profile and random Nexor ID; optional international phone number can be skipped. If entered, it is stored only inside the encrypted local profile; phone-number discovery, verification, and calling are not implemented yet. No email or Google login.
- Local profile, trusted contact records, and message history encrypted at rest with Android Keystore-backed AES-GCM keys.
- HPKE message encryption using X25519 / HKDF-SHA256 / AES-256-GCM, with a separate ECDSA P-256 sender-signing identity.
- Signed message envelopes binding sender, recipient, conversation, timestamp, message ID, and ciphertext.
- Nexter ID directory: profile registration with a device-held Android Keystore proof key, public lookup by ID, and shareable invitation pages.
- Public profile directory returns only nickname, Nexter ID, and public identity keys; private keys remain on the device. Contacts must still compare the complete SHA-256 fingerprint out-of-band before trusting a directory key.
- Manual contact public-key import, full SHA-256 fingerprint comparison, explicit confirmation for key changes, and a local list of verified contacts.
- WebRTC reliable/ordered data-channel messaging and a WSS signaling client.
- A deployed Railway signaling service that forwards WebRTC offer/answer/ICE negotiation only; it is not a message mailbox.
- Signed delivery receipts, encrypted local history, duplicate protection, and retry of unacknowledged outgoing messages.
- Text chat bubbles, delivery states, and a compact message composer.
- Small file attachments up to 96 KiB, carried inside the normal signed/encrypted message and saved by the recipient through Android's document picker.
- Optional Android message notifications while the P2P session is active.
- Local pre-send warnings for possible passwords, one-time codes, phone numbers, and suspicious URL structures; a separate on-device checker is also available.
- GitHub Actions unit tests and debug APK build.
- Experimental Rust cryptography core with a two-party ratchet test added to the CI workflow; its execution result must be checked before release.

## Experimental vodozemac integration

This feature branch adds an isolated Rust crate at `crypto-core/`, pinned to
`vodozemac = 0.12.0` under the Apache License 2.0. The crate contains an
experimental Olm account/key-bundle flow with Ed25519-signed one-time prekeys,
pre-key session establishment, message encryption/decryption, encrypted
ratchet-state pickles, and two-party ratchet/tampered-prekey tests.

The app also includes a third-party attribution panel, an on-device native-module
smoke-test action, and the full Apache-2.0 license text in
`LICENSES/Apache-2.0.txt`. A JNI bridge, Kotlin facade, and
Android Keystore-wrapped pickle key are being added so Android can call the
Rust core without persisting the raw pickle key.

**This is not yet active chat encryption.** The Rust crate, JNI bridge, Kotlin facade, Android Keystore pickle-key wrapper,
and encrypted session-state store are now present in the branch. The native
Android build is still being verified, and the bridge is not wired to
`P2PMessageSession`, and does not yet share identity/key-verification state
with the existing trusted-contact system. The app's current message path still
uses its earlier HPKE prototype. Do not claim that chat messages are protected
by Olm/Double Ratchet until Android integration, persistence/key lifecycle,
contact-key verification, replay handling, and real two-device tests pass.

## Known limitations — not production-ready

- Strict serverless mode intentionally disables STUN and TURN. Direct connections may fail across different networks, carrier NATs, firewalls, or client-isolated Wi-Fi.
- No successful two-independent-device integration test has been recorded yet. Test on the same Wi-Fi and across different networks before relying on it.
- Push notifications while the app is closed or the process is stopped are not implemented. Current notifications require an active P2P session.
- Attachments are limited to 96 KiB; large-file chunking, resumable transfer, previews, and media galleries are not implemented.
- The ID directory needs a Railway persistent volume mounted at `/app/data` and the `DIRECTORY_STORAGE_READY=true` service variable before public registration is enabled. Without it, directory records can be lost when the service container is replaced. The current Railway production service has no volume attached yet.
- The directory is a discovery service, not an identity authority. A successful lookup does not prove that the profile belongs to the person you expect; always compare the complete safety fingerprint through a separate trusted channel.
- There is no offline message mailbox/store-and-forward service. Pending messages remain in the sender's encrypted local outbox and can be retried when both devices are online and directly reachable.
- The current screen is a prototype chat flow, not yet a full multi-conversation inbox with search, avatars, and profile pages.
- The active Android message path is still the earlier signed HPKE prototype; the experimental vodozemac Olm/Double Ratchet crate is not yet integrated into the APK. The current message design has not had an independent security audit.
- Local notifications do not mean the app maintains a background connection.

Do not use this prototype for sensitive private conversations or describe it as a production-ready, independently audited E2EE messenger.

## P2P and privacy model

- Offer/answer signaling is exchanged manually between trusted contacts in strict serverless mode. Do not send private keys or message history as part of this exchange.
- After negotiation, chat payloads travel over the WebRTC data channel using the app's Olm-protected message frames and signed delivery receipts.
- Direct P2P may expose network-address metadata to the other peer. With host candidates only, connectivity is intentionally limited to directly reachable peers.
- The LAN NSD helper exists but is not yet wired into automatic session negotiation. Until that is implemented and tested, manual offer/answer exchange remains required.
- Each device keeps its own encrypted local copy. There is no central conversation-history database.

## Build

Requires JDK 17 and Android SDK platform 35.

```bash
gradle testDebugUnitTest
gradle assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
