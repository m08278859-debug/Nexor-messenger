# Nexor Messenger

Android-first P2P messenger prototype. Current app version: **0.2.0**.

## Implemented in the feature branch

- Native Android app using Kotlin and Jetpack Compose.
- Local nickname profile and random Nexor ID.
- Local profile encryption with Android Keystore.
- HPKE message-encryption primitive (X25519 / HKDF-SHA256 / AES-256-GCM).
- Separate ECDSA P-256 signing identity and signed encrypted-message envelope.
- Android Keystore-wrapped keyset stores (not yet connected to app startup).
- WebRTC reliable/ordered data-channel transport foundation.
- `P2PMessageSession` connects the data channel to envelope encryption, signature verification, decryption, duplicate checks and local history.
- Per-device message history encrypted at rest using AES-256-GCM with an Android Keystore key.
- WSS signaling client and a minimal Node.js signaling prototype that forwards WebRTC negotiation data only.
- Unit tests for cryptographic envelope creation, recipient-only decryption, signature checks and tampering.
- GitHub Actions workflow runs unit tests and assembles a debug APK.

## Not yet a usable internet messenger

The P2P transport and message-session pipeline are code foundations, not a completed chat feature. The app UI does not yet create contacts or connect two users; no WSS signaling service is deployed; TURN fallback is not configured; crypto identities and verified contact keys are not wired into app startup; the message-session layer can verify, decrypt and save received messages when explicitly instantiated with trusted keys, but the main app UI does not instantiate it; acknowledgements, retry, duplicate/replay protection and two-device tests are still outstanding.

Do not use this prototype for private conversations or describe it as complete end-to-end encrypted messaging.

## P2P and privacy model

- The signaling service exchanges only WebRTC offer/answer/ICE negotiation messages. It is not a message mailbox and must not store chat history or private keys.
- After a peer connection is established, the intended path is direct device-to-device transfer over a WebRTC data channel.
- TURN may be needed when direct connectivity fails. A TURN relay forwards encrypted transport packets; it is not offline message storage.
- A direct P2P connection may expose network address metadata to the other peer.
- Each device is intended to keep its own local conversation copy. With no store-and-forward service, an offline recipient receives messages only after reconnecting and retrying.

## Build

Requires JDK 17 and Android SDK platform 35.

```bash
gradle testDebugUnitTest
gradle assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
