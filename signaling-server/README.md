# Nexor P2P signaling service

This small WebSocket service only exchanges WebRTC offer/answer/ICE negotiation messages. It does not accept chat messages, store message history, or receive private keys.

## Protocol
- A client joins with a random 128-bit-or-stronger hex room token and a temporary peer ID.
- Exactly two peers may join a room.
- The service forwards only `offer`, `answer`, and `candidate` messages.
- Rooms expire after 10 minutes and are removed when both peers leave.
- Chat data travels over the WebRTC data channel, not through this service.

## Run locally
Requires Node.js 20+.

```sh
npm install
npm start
```

The local endpoint is `ws://localhost:8080`. Android production clients deliberately require `wss://`; use a TLS-terminating reverse proxy or a hosting platform that provides HTTPS/WSS.

## Important deployment requirement
The Android client currently requires a deployed secure WebSocket URL. Set it in the app's connection setup when wiring the UI. Do not put credentials or private keys in this repository. This repository does not yet include a hosted signaling endpoint.

## Security limitations
- The room token is a bearer invitation; anyone who obtains it may attempt to join before the intended peer. Use a fresh cryptographically random token per connection and share it privately.
- Signaling metadata (connection times, peer IDs, IP address as seen by the host) is visible to the signaling host.
- This service is not an offline mailbox. If the recipient is offline, no message is stored here.
- Use only after the app verifies the contact's public encryption/signing keys. WebRTC DTLS alone does not establish a Nexor user's identity.
- Deploy behind TLS, add operational monitoring and abuse controls before public use.
