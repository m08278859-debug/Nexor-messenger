# Nexor Messenger — encrypted relay and rich chat design

Status: implementation plan for `feature/redundant-relay-chat-media`. Provider selection is a design choice, not a deployed integration.

## Preserve the existing architecture

- Keep the existing P2P path and DHT-based discovery/signaling. Do not reintroduce Railway or Cloudflare.
- Keep the current per-device encrypted conversation history. Each device owns its own copy.
- Keep the existing Vodozemac/Olm session path, signed identity verification, replay protection, and delivery receipts. Do not silently downgrade to the legacy HPKE message frame.
- The relay is an optional store-and-forward path, not a central chat-history database and not a replacement for direct P2P.

## Selected storage providers (candidate pair)

- **Primary object storage: Backblaze B2 — 10 GB free storage.** It offers an S3-compatible API, free Class A/B/C transactions, and free egress up to 3× the average monthly stored amount. Beyond free allowances, usage can be billed.
- **Backup storage: Google Drive — up to 15 GB free per Google account.** This quota is shared with Gmail and Google Photos. The Drive API requires OAuth 2.0 authorization; it is not an anonymous public upload bucket.
- These are storage services, not two running application servers. Nexor still needs a small relay/API process to authenticate mailbox requests, issue scoped upload/download access, coordinate replication, verify acknowledgements, and delete both copies. Do not embed provider secret keys or long-lived owner tokens in the Android APK.
- Drive and B2 credentials must be held only by the relay operator, encrypted at rest, and never committed to Git. The owner must explicitly connect/authorize the storage accounts and configure the relay. Do not ask ordinary Nexor users to sign into these storage providers.
- The free quotas are provider-account quotas, not a guaranteed 25 GB pool. Google Drive's quota is shared with other Google services; B2 overage and egress beyond its free allowance may cost money. Configure hard usage caps and fail safely rather than silently incurring charges.
- Before production, verify that the selected Google OAuth scopes and Drive folder support the required create/read/delete lifecycle. If Drive's API or policy limits prevent reliable mailbox operation, do not claim the backup is active; retain local pending messages and P2P retry.

## Two-node temporary delivery relay

Treat B2 as the primary ciphertext object store and Drive as the backup ciphertext store. A relay/API service coordinates both. They are independent copies of the same opaque envelope, not a database of readable messages.

### Message lifecycle

1. Sender creates and saves a local pending message.
2. Sender encrypts/authenticates it on-device using the established Olm session. Storage providers receive ciphertext only.
3. Relay writes the opaque envelope to B2, then replicates it to Drive. It reports queued only after both writes are confirmed.
4. Recipient authenticates to the relay and fetches pending envelopes from the available provider.
5. Recipient decrypts and validates locally, then saves the message in its encrypted local history.
6. Recipient sends a signed acknowledgement bound to recipient ID, conversation ID, message ID, and ciphertext hash.
7. Relay deletes both provider copies only after verifying the acknowledgement. A cleanup job removes expired undelivered envelopes.
8. Sender and recipient retain their independent local history copies. Deleting relay copies never deletes either device's history.

### Reliability and privacy requirements

- Use idempotent message IDs and content hashes so retries cannot create duplicate chat messages.
- Require recipient authentication for mailbox reads and signed recipient acknowledgements for deletion.
- Authenticate sender submissions and node-to-node/relay replication. Never trust a client-supplied recipient ID alone.
- Replicate before acknowledging queue acceptance; fail closed if either provider is unavailable, while preserving the sender's local pending copy.
- If B2 fails, relay can read from Drive; if Drive fails, keep the message pending locally and retry B2/Drive. Do not falsely claim two-copy redundancy when only one write succeeded.
- Enforce short TTL, mailbox quotas, payload limits, rate limits, and bounded retry/backoff.
- Store only opaque ciphertext and minimum routing metadata. Do not log message bodies, ciphertext, keys, or full invitation tokens.
- Delete delivered ciphertext from both active provider copies and their trash/version areas where supported. Do not promise instant forensic erasure from provider infrastructure or claim deletion from provider-managed backups that cannot be controlled.
- The relay must never possess Olm private keys, session pickles, or plaintext.
- Keep direct P2P preferred when available. Relay is a fallback / offline queue, not a forced hop for every online message.

## Relay runtime and setup

The relay must be deployable as a standalone service with a minimal API and persistent queue metadata. It must not depend on Railway or Cloudflare. The storage pair does not itself execute the relay logic or provide a continuously running API. A separately hosted runtime is still required; no always-free runtime has been selected or deployed yet. Keep provider endpoints, OAuth refresh tokens, B2 keys, and signing secrets in server-side secret storage only.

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
2. Implement the relay API and B2/Drive adapters with a fake-provider test suite, expiry, signed acknowledgements, and two-provider deletion tests.
3. Integrate Android mailbox send/fetch/ack and provider failover without removing direct P2P.
4. Add typed message payloads and encrypted local media storage.
5. Add voice-note recording/playback.
6. Add original Nexor Studio sticker, GIF, and emoji packs plus the chat picker.
7. Test on two real Android devices, with one offline, provider failure, duplicate delivery, expired messages, and app restart.

## Release gate

Do not claim production-ready E2EE, reliable offline delivery, or secure deletion until the Android integration, relay API, both provider adapters, two-device tests, restart tests, and an independent security review have passed.