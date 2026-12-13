# Nexor Messenger — P2P architecture

Status: 0.6.0 branch being migrated from Railway to Cloudflare Workers. Real-world two-device connectivity still requires integration testing.

## Transport

- WebRTC reliable/ordered data channel carries signed/encrypted chat frames.
- Cloudflare Worker routes WebSocket signaling to a Durable Object named from the random room token.
- A room forwards only WebRTC offer/answer/ICE candidates, permits two peers, and expires after ten minutes.
- The directory Durable Object stores public Nexter ID profile bundles and short-lived registration challenges.
- No chat message, plaintext history, or private identity key is sent to the backend.
- TURN fallback is not configured; current ICE configuration is STUN-only.

## Message lifecycle

1. The sender saves a local pending message.
2. The message is encrypted for the intended contact and signed with the sender device's signing identity.
3. The encrypted signed envelope is sent over the WebRTC data channel.
4. The recipient validates routing and signature, rejects replayed IDs, decrypts locally, and saves an encrypted local copy.
5. The recipient sends a signed delivery receipt.
6. The sender verifies the receipt and updates the outgoing local record to DELIVERED.
7. Unacknowledged records can be retried after reconnecting.

A receipt means the recipient app stored the message; it does not prove a human read it.

## Offline behavior

There is no cloud mailbox. An offline recipient cannot receive immediately. The sender may keep the outgoing message encrypted locally and retry when both peers are online. Do not claim offline delivery.

## Identity and privacy

- Pair/verify a contact by comparing the full safety fingerprint through a separate trusted channel.
- A changed contact key requires explicit re-verification.
- The backend sees signaling metadata and connection timing, but must never receive chat plaintext, message history, or private identity keys.
- Direct P2P can expose network-address metadata to the other peer.
- TURN, if added, must relay encrypted packets only and must not become a mailbox.
- Do not describe Nexor as anonymous or independently audited.

## Remaining integration gates

1. Deploy the Cloudflare Worker and configure the resulting URL in the Android build.
2. Configure a maintained TURN service with short-lived credentials.
3. Test two Android devices on the same Wi-Fi and across different networks, including reconnects, duplicate receipts, key changes, and offline retries.
4. Complete an independent security review before a public release.
