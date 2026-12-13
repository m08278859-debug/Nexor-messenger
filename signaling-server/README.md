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

## Container deployment

A minimal Dockerfile is included. Build and run it from this directory:

```sh
docker build -t nexor-signaling .
docker run --rm -p 8080:8080 nexor-signaling
```

The service exposes `GET /health` for hosting-platform health checks. Put the container behind a hosting provider's TLS endpoint or a reverse proxy that supports WebSocket upgrades; the Android app must use the resulting `wss://` URL. Do not expose the container's plain `ws://` endpoint directly to the public internet.

## Important deployment requirement
The Android client still requires a deployed secure WebSocket URL. The container is deployment-ready but is not deployed by this repository. Set the resulting `wss://` endpoint in app connection setup when wiring the chat UI. Do not put credentials or private keys in this repository.

## Security limitations
- The room token is a bearer invitation; anyone who obtains it may attempt to join before the intended peer. Use a fresh cryptographically random token per connection and share it privately.
- Signaling metadata (connection times, peer IDs, IP address as seen by the host) is visible to the signaling host.
- This service is not an offline mailbox. If the recipient is offline, no message is stored here.
- Use only after the app verifies the contact's public encryption/signing keys. WebRTC DTLS alone does not establish a Nexor user's identity.
- Deploy behind TLS, add operational monitoring and abuse controls before public use.
