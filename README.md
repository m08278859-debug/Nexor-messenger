# Nexor Messenger

Android-first peer-to-peer messenger prototype. Current Android app version: **0.6.0**.

## Implemented in the feature branch

- Native Android app using Kotlin and Jetpack Compose.
- Local nickname profile and random Nexor ID; optional international phone number can be skipped. If entered, it is stored only inside the encrypted local profile; phone-number discovery, verification, and calling are not implemented yet. No email or Google login.
- Local profile, trusted contact records, and message history encrypted at rest with Android Keystore-backed AES-GCM keys.
- Experimental Rust/vodozemac Olm integration and JNI bridge are present, but are **not yet wired into the active chat message path**; the active path must not be described as Olm/Double-Ratchet E2EE until integration and verification are complete.
- Signed message envelopes binding sender, recipient, conversation, timestamp, message ID, and ciphertext.
- Legacy Nexter ID directory and registration code remain in the repository, but the strict serverless chat flow does not start or query that directory. Contacts exchange public identity bundles directly and compare the complete SHA-256 fingerprint out-of-band.
- Manual contact public-key import, full SHA-256 fingerprint comparison, explicit confirmation for key changes, and a local list of verified contacts.
- WebRTC reliable/ordered data-channel messaging. The app now attempts encrypted, signed offer/answer signaling through the public libp2p Kademlia/IPNS DHT; manual SDP exchange remains as a fallback if DHT discovery or publishing fails. Media and chat payloads still travel directly between peers.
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

- Strict serverless mode intentionally disables STUN and TURN. DHT signaling can exchange encrypted SDP automatically, but it does not relay media or solve NAT traversal. Direct calls may fail across different networks, carrier NATs, firewalls, or client-isolated Wi-Fi; a correctly deployed TURN service is still needed for reliable reachability.
- No successful two-independent-device integration test has been recorded yet. Test on the same Wi-Fi and across different networks before relying on it.
- Push notifications while the app is closed or the process is stopped are not implemented. Current notifications require an active P2P session.
- Small chat attachments are limited to 96 KiB. Large files use the separate chunked P2P file-transfer path. Received voice notes and short video messages have basic inline playback, but they are not yet stored as typed message records in the chat history and there is no media gallery.
- Legacy directory deployment still requires its historical Railway persistent-volume configuration, but strict serverless chat does not call that service. The directory code is retained for compatibility and is not part of this mode.
- **Offline-message policy:** an undelivered outgoing message is stored only in the sender's app-private local history, encrypted with AES-256-GCM using an Android Keystore key. Nexor does not enqueue chat messages on a relay, coordinator, shared phone node, or cloud mailbox. The sender retries over direct P2P when the app is running and a peer session is available; delivery is confirmed only by a recipient receipt. If the sender's app is stopped, phone is offline, or direct P2P cannot be established, delivery waits until the sender reconnects. Losing app data or the Keystore key before delivery can permanently lose the queued message. No automatic cloud backup is provided.
- The current screen is a prototype chat flow, not yet a full multi-conversation inbox with search, avatars, and profile pages.
- The current Olm-based chat path has not had an independent security audit or successful two-physical-device integration test.
- Local notifications do not mean the app maintains a background connection.

Do not use this prototype for sensitive private conversations or describe it as a production-ready, independently audited E2EE messenger.

## P2P and privacy model

- Offer/answer signaling is exchanged manually between trusted contacts in strict serverless mode. Do not send private keys or message history as part of this exchange.
- After negotiation, chat payloads travel over the WebRTC data channel using the app's Olm-protected message frames and signed delivery receipts.
- Direct P2P may expose network-address metadata to the other peer. With host candidates only, connectivity is intentionally limited to directly reachable peers.
- The LAN NSD helper is not yet wired into automatic session negotiation. DHT-based SDP exchange is now attempted first, with manual offer/answer as a fallback.
- Each device keeps its own encrypted local copy. There is no central conversation-history database.

## Build

Requires JDK 17 and Android SDK platform 35.

```bash
gradle testDebugUnitTest
gradle assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
