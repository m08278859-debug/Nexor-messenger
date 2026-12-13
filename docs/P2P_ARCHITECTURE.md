# Nexor Messenger — P2P messaging architecture

Status: **chat UI and P2P session integration added; real-world operation not yet validated**. Android WebRTC data-channel code, a secure-WebSocket signaling client, a basic Compose chat flow, and a containerized Node signaling service are in this feature branch. There is no deployed WSS endpoint, TURN configuration, or successful two-device test yet.

## Product rule

Nexor is a peer-to-peer messenger. Do not replace its messaging architecture with Matrix or another hosted chat platform.

## Proposed transport

- Use WebRTC peer connections with reliable, ordered data channels for chat payloads.
- Prefer a direct device-to-device path.
- Use ICE/STUN for connection discovery and NAT traversal.
- A minimal signaling/rendezvous service is required to exchange WebRTC offers, answers, and ICE candidates. It must not receive chat plaintext, message history, or private identity keys.
- TURN may be used only as a connectivity fallback when a direct route cannot be established. It forwards encrypted transport packets and does not keep a message mailbox.
- The signaling service is not a message server and must not be described as storing or delivering offline messages.

WebRTC's data channel transport uses DTLS encryption, but transport encryption alone is not sufficient for Nexor's product-level E2EE claim. The app must bind the peer connection to verified Nexor identity keys, show QR/safety-number verification, and warn on identity-key changes. Signaling data must be authenticated and replay-protected. Do not trust an unverified peer fingerprint merely because it arrived through signaling.

## Message lifecycle

1. The sender creates the message locally and runs the local sensitive-text warning before sending.
2. The message is encrypted for the intended verified peer/device before it leaves the sender's app.
3. The sender sends the ciphertext over the established P2P data channel.
4. The recipient validates message identity, sequence/replay state, and authentication, then decrypts locally.
5. The recipient stores its own encrypted local copy and sends an authenticated delivery acknowledgement.
6. The sender retains its encrypted outgoing copy until acknowledgement, then follows the app's local history policy.

Both devices keep their own encrypted copies. There is no central conversation-history database.

## Offline behavior — deliberate limitation

With strict P2P and no message relay/mailbox, a message cannot reach a recipient whose device is offline. The sender may keep the outgoing message encrypted locally and retry when both peers are online. Do not silently add cloud storage or claim offline delivery. Any future opt-in store-and-forward relay would be a separately reviewed feature and would hold ciphertext only for a limited time.

## Identity and access

- Keep nickname + Nexor ID registration; do not require phone number, email, Google, or social login.
- Pair/verify a contact by importing its public identity bundle and comparing the full safety fingerprint through a separate trusted channel. The current UI supports manual JSON import and fingerprint entry; QR scanning is not implemented.
- An invite link/code creates a join request only. It never grants membership automatically.
- Owner approval, blocking, and bans are access-control features and must not grant an administrator access to E2EE message contents.
- Never put admin passwords, private keys, TURN credentials, or service secrets in source control or the APK.

## Privacy and threat-model notes

- A signaling service can still observe connection metadata such as account identifiers, connection times, and IP-related routing information.
- A direct P2P connection can reveal network address information to the other peer. Explain this before enabling a contact connection.
- TURN fallback means packets pass through a relay, though they remain encrypted in transit. It does not make the relay an offline message store.
- Do not describe Nexor as anonymous or independently audited.
- Use maintained, reviewed cryptographic implementations; do not invent a cipher, key exchange, or ratchet.

## Implementation gates

1. [Foundation added] Pin the Android WebRTC implementation and add a reliable/ordered data channel. Verify the selected artifact, license, ABI coverage, and reproducible Gradle builds in CI.
2. [Prototype added] WebSocket signaling forwards only offer/answer/ICE candidates; room tokens are 128-bit-or-stronger random values, rooms are limited to two peers and expire. Add production authentication, robust replay protection, deployment and operational abuse controls.
3. Select a maintained application-level E2EE protocol/library and complete license/API review. DTLS alone is not the final E2EE design.
4. Implement persistent device identity keys protected by Android Keystore where supported, QR verification, key-change warnings, and secure session state.
5. [Implemented in session layer] WebRTC reliable/ordered data channel, signed-envelope receive/decrypt, message IDs, duplicate suppression, encrypted local history, signed delivery receipts, and retry of unacknowledged outgoing messages. Still wire the session into the chat UI and validate on two devices.
6. [Pending] Deploy a WSS signaling endpoint and configure TURN fallback; test two independent Android devices on the same Wi-Fi and on different networks, including direct connectivity failure.
7. Test tampering, replay, wrong-peer identity, changed keys, app restart, network loss, and duplicate delivery.
8. Update the in-app transparency panel only after each behavior is actually implemented and tested.

## Current repository reality

The current 0.2.0 app has a basic P2P chat flow and local cryptographic/session integration. A live WSS signaling endpoint and TURN service are not configured, and no two-device integration test has passed. Do not treat this branch as a production messaging release.
