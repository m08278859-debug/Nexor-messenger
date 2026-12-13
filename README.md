# Nexor Messenger

Android-first P2P messenger. Current app version: **0.6.0**.

## Current direction

The app is being moved off Railway. The replacement backend is a Cloudflare Worker with Durable Objects for short-lived WebRTC signaling rooms and the public Nexter ID directory. The Android UI, encrypted local history, signed/encrypted message envelopes, and WebRTC data-channel messaging are retained.

## Messaging and privacy

- Chat messages and supported attachments continue over the WebRTC data channel as signed/encrypted envelopes.
- The backend forwards only WebRTC offer/answer/ICE negotiation messages and stores public Nexter ID profiles.
- Private identity keys and message history remain on each device; local history is encrypted with Android Keystore-backed AES-GCM keys.
- The backend can observe signaling metadata and connection timing. Direct P2P can expose network-address metadata to the other peer.
- The custom signed HPKE envelope is not the Signal Protocol / Double Ratchet and has not received an independent security audit.

## Backend deployment

See [Cloudflare backend setup](cloudflare-worker/README.md). The Cloudflare account owner must provide deployment credentials and the deployed workers.dev URL. The Android build accepts the URL through the Gradle property `NEXTER_BACKEND_URL`.

## Known limitations

- The replacement backend is not live until deployed to a Cloudflare account.
- No successful two-independent-device integration test has yet been recorded for this branch.
- TURN fallback is not configured; direct P2P can fail on restrictive NATs or mobile networks.
- There is no offline message mailbox or push delivery while the app is closed. Pending messages remain on the sender's device and can be retried after reconnecting.
- Attachments remain limited to the existing prototype size limit.
- This is a prototype, not a production-ready or independently audited messenger.

## Build

Requires JDK 17 and Android SDK platform 35.

```bash
gradle testDebugUnitTest
gradle assembleDebug -PNEXTER_BACKEND_URL=https://nexter-messenger.<your-workers-subdomain>.workers.dev
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
