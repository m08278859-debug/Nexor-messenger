# Nexor Messenger — encrypted relay and rich chat design

Status: implementation plan for `feature/redundant-relay-chat-media`.

## Preserve the existing architecture

- Keep the existing P2P path and DHT-based discovery/signaling. Do not reintroduce Railway or Cloudflare.
- Keep the current per-device encrypted conversation history. Each device owns its own copy.
- Keep the existing Vodozemac/Olm session path, signed identity verification, replay protection, and delivery receipts. Do not silently downgrade to the legacy HPKE message frame.
- The relay is an optional store-and-forward path, not a central chat-history database and not a replacement for direct P2P.

## Two-node temporary delivery relay

Run two independently hosted self-managed relay nodes (primary and backup), with the same protocol and separate storage.

### Message lifecycle

1. Sender creates and saves a local pending message.
2. Sender encrypts/authenticates it on-device using the established Olm session. The relay receives ciphertext only.
3. Sender submits the opaque envelope to the primary node. The primary replicates it to the backup and waits for the backup's durable acknowledgement before reporting it queued.
4. Recipient fetches pending envelopes from either node, decrypts and validates them locally, and saves the message in its encrypted local history.
5. Recipient sends a signed acknowledgement bound to recipient ID, conversation ID, message ID, and ciphertext hash.
6. Both nodes mark the envelope acknowledged and delete the ciphertext. A cleanup job removes expired undelivered envelopes.
7. Sender and recipient retain their independent local history copies. Deleting the relay copy never deletes either device's history.

### Reliability and privacy requirements

- Use idempotent message IDs and content hashes so retries cannot create duplicate chat messages.
- Require recipient authentication for mailbox reads and signed recipient acknowledgements for deletion.
- Authenticate sender submissions and node-to-node replication. Never trust a client-supplied recipient ID alone.
- Replicate before acknowledging queue acceptance; fail closed if required replication is unavailable, while preserving the sender's local pending copy.
- Primary failure: client retries against the backup. When primary returns, reconcile by message ID and hash.
- Enforce short TTL, mailbox quotas, payload limits, rate limits, and bounded retry/backoff.
- Store only opaque ciphertext and minimum routing metadata. Do not log message bodies, ciphertext, keys, or full invitation tokens.
- Do not persist delivered ciphertext in backups, snapshots, analytics, or application logs. Explain that storage hardware may have lower-level retention outside the service's immediate control.
- The relay must never possess Olm private keys, session pickles, or plaintext.
- Keep direct P2P preferred when available. Relay is a fallback / offline queue, not a forced hop for every online message.

## Self-hosting

The relay must be deployable as a standalone service on two separately operated machines using Docker Compose or equivalent. No Railway, Cloudflare Workers, hosted chat provider, or mandatory vendor account is part of the design. Deployment requires two always-on hosts, DNS/TLS endpoints, and operator-managed secrets. Do not commit credentials or real endpoints to the repository.

## Rich chat message model

Every chat item, including media, must be serialized as a typed message payload and encrypted inside the existing Olm session. Never send plaintext media to the relay.

- Text: existing message path.
- Voice notes: record with Android's explicit microphone permission, show recording duration and playback controls, encrypt audio bytes before transport, and support size/duration limits.
- Stickers: original Nexor Studio sticker packs, with pack/version metadata and local assets. A sticker is a typed encrypted message, not a remote third-party URL.
- GIFs: user-selected local GIF or original Nexor Studio GIF pack; preserve animation, validate size/dimensions/frame count, encrypt bytes before sending.
- Emoji: original Nexor Studio emoji set, searchable by categories and usable inline in messages. Keep standard Unicode emoji available as well.
- Media delivery receipts and retry behavior must match text messages. Large media needs chunking, integrity hashes, bounded reassembly, and resume support before being enabled.

## Implementation order

1. Reconcile stale UI/docs with the actual Vodozemac session path; add tests proving two-party Olm encrypt/decrypt, tamper rejection, replay rejection, and persistence across app restart.
2. Implement the self-hosted relay protocol and two-node replication tests.
3. Integrate Android mailbox send/fetch/ack and primary/backup failover without removing direct P2P.
4. Add typed message payloads and encrypted local media storage.
5. Add voice-note recording/playback.
6. Add original Nexor Studio sticker, GIF, and emoji packs plus the chat picker.
7. Test on two real Android devices, with one offline, relay failover, duplicate delivery, expired messages, and app restart.

## Release gate

Do not claim production-ready E2EE, reliable offline delivery, or secure deletion until the Android integration, relay replication, two-device tests, restart tests, and an independent security review have passed.