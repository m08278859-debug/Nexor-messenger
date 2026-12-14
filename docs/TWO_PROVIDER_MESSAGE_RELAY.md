# Nexor Messenger — temporary encrypted message delivery

Status: design specification only. No relay server or provider account has been connected or deployed.

## Storage pair selected for evaluation

- Primary: Backblaze B2, which advertises the first 10 GB of storage as free, free Class A/B/C API calls, and free egress up to 3× average monthly stored data. Usage beyond the free allowance can be billed.
- Backup: Google Drive, which provides up to 15 GB per account shared with Gmail and Google Photos. The Drive API requires OAuth 2.0 authorization.
- These are storage services, not running relay servers. Nexor still needs a small always-available relay/API process to authenticate requests, coordinate replication, verify acknowledgements, and issue scoped access. No free runtime has been selected yet.
- Provider credentials must stay on the relay host, never in the Android APK or GitHub. Ordinary Nexor users should not need accounts with either provider.
- The 10 GB + 15 GB quotas are not a guaranteed combined 25 GB pool. Set hard quotas and fail safely before any paid overage.

## Message flow

1. Sender stores a local pending copy.
2. Sender encrypts the message on-device through the established Olm session. Only ciphertext leaves the phone.
3. Relay writes ciphertext to B2, then replicates it to Drive. It confirms queue acceptance only after both writes succeed.
4. Recipient fetches the envelope, decrypts and validates it locally, and saves its own encrypted history copy.
5. Recipient returns a signed acknowledgement bound to recipient ID, conversation ID, message ID, and ciphertext hash.
6. Relay verifies the acknowledgement and deletes both provider copies. Expired undelivered envelopes are removed by a cleanup job.
7. Sender and recipient keep their independent local copies. Relay deletion never deletes device history.

## Reliability and privacy

- Keep P2P/DHT as the preferred direct path; relay is for fallback and offline delivery.
- Use unique message IDs, ciphertext hashes, idempotent retries, short TTLs, mailbox quotas, rate limits, and bounded payload sizes.
- Authenticate senders, mailbox reads, provider replication, and signed recipient acknowledgements.
- If only one provider write succeeds, do not report two-provider redundancy. Keep the sender's local message pending and retry.
- Store only opaque ciphertext and minimum routing metadata. Never log message bodies, ciphertext, keys, or invitation tokens.
- Delete delivered objects from active storage and trash/version areas where supported. Do not promise immediate forensic erasure from provider-managed infrastructure.
- Relay must never receive Olm private keys, session pickles, or plaintext.
- Do not embed provider secrets or owner OAuth refresh tokens in the APK.

## Preserve current project direction

- Keep the existing P2P/DHT work; do not reintroduce Railway or Cloudflare.
- Do not claim production-ready E2EE or delivery until Android integration and two-device tests pass. The Olm code in a development branch is not proof that the released app's full chat path is already protected by it; verify the active path and remove stale contradictory UI claims.

## Rich chat follow-up

All message types must use typed payloads encrypted before transport:
- Voice messages: explicit microphone permission, record/stop UI, duration, playback, size limits.
- Stickers: original Nexor Studio packs stored locally and sent as typed encrypted messages.
- GIFs: local GIF selection and original Nexor Studio animated packs; validate dimensions, frames, and size before encryption.
- Emoji: original Nexor Studio emoji collection, categories and search, plus normal Unicode emoji.
- Media needs integrity hashes, bounded chunking, safe reassembly, delivery receipts, and retry/resume before release.

## Implementation and release gates

1. Verify and test the active Olm message path: two-device encrypt/decrypt, tamper rejection, replay rejection, and session persistence after restart.
2. Implement a minimal relay API and B2/Drive adapters with fake-provider tests, replication, signed acknowledgements, expiry, and deletion.
3. Integrate Android send/fetch/ack and failover while preserving P2P.
4. Add encrypted typed media, then voice notes, sticker/GIF/emoji picker.
5. Test on two real Android devices, including offline recipient, provider outage, duplicate delivery, expiry, and app restart.
6. Do not call the feature complete until the tests pass and provider policies, OAuth scopes, quotas, and costs are verified.