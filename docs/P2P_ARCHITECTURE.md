# Nexor Messenger — P2P messaging architecture

Status: **prototype chat UI and encrypted P2P session integrated; real-world device connectivity remains unverified**.

## Product rule

Nexor is a peer-to-peer messenger. Do not replace its messaging architecture with Matrix or another hosted chat platform.

## Transport

- WebRTC reliable/ordered data channel carries chat frames.
- WSS signaling forwards WebRTC offers, answers, and ICE candidates only.
- The signaling service is deployed on Railway and exposes a health endpoint.
- Current ICE configuration uses STUN only. TURN fallback is not configured.
- The signaling service is not a message server and does not store or deliver offline messages.

## Message lifecycle

1. The sender creates a local message.
2. The message is encrypted for the intended contact and signed with the sender device's signing identity.
3. The encrypted signed envelope is sent over the WebRTC data channel.
4. The recipient validates routing and signature, rejects replayed IDs, decrypts locally, and saves an encrypted local copy.
5. The recipient sends a signed delivery receipt.
6. The sender verifies the receipt and updates the outgoing local record to DELIVERED.
7. Unacknowledged records can be retried after reconnecting.

The receipt means the recipient app stored the message; it does not prove a human read it.

## Attachments

Small files up to 96 KiB are encoded as a versioned attachment payload and passed through the same message encryption/signature path. The recipient saves the decoded bytes through Android's document picker. Large-file chunking, resumable transfer, previews, and background transfers are not implemented.

## Offline behavior

With strict P2P and no message relay/mailbox, an offline recipient cannot receive a message. The sender may keep the outgoing message encrypted locally and retry when both peers are online. Do not claim offline delivery or silently add cloud storage.

## Identity and privacy

- Pair/verify a contact by importing its public identity bundle and comparing the full safety fingerprint through a separate trusted channel.
- A changed contact key requires explicit re-verification.
- Signaling must never receive message plaintext, message history, or private identity keys.
- A signaling service can observe connection metadata and timing. Direct P2P can expose network-address information to the other peer.
- TURN fallback, when added, must relay encrypted packets only and must not become a mailbox.
- Do not describe Nexor as anonymous or independently audited.

## Remaining integration gates

1. Configure a maintained TURN service with short-lived credentials; do not hardcode secrets in the APK or repository.
2. Test two Android devices on the same Wi-Fi and across different networks, including reconnects, duplicate receipts, key changes, and offline retries.
3. Add a background/push strategy only after reviewing its privacy and operational implications.
4. Add large-file chunking with strict size limits and integrity checks if needed.
5. Build a multi-conversation inbox, contact list, search, and profile/avatar screens.
6. Consider QR contact exchange after deciding whether camera permission is acceptable.
7. Complete an independent security review before a public release.
