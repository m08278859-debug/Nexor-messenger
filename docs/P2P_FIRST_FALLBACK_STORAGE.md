# P2P-first delivery with temporary fallback storage

## Correct priority

P2P remains the normal and preferred delivery path. The reserve store is not a primary relay and is not written to during successful direct delivery.

1. Sender retains its encrypted local outbox copy.
2. App attempts the existing direct WebRTC P2P path.
3. Only when direct delivery is unavailable does the relay fallback adapter store the already end-to-end-encrypted envelope in a private Backblaze B2 bucket.
4. Recipient retrieves pending ciphertext when direct P2P is unavailable, decrypts locally, persists it in the existing encrypted history store, then sends a signed delivery receipt.
5. The relay must verify that receipt against the registered recipient identity before deleting the temporary object.
6. Sender's local copy remains subject to existing local history policy; cloud fallback deletion does not delete either user's local history.

## Capacity and outage behavior

- Backblaze B2 is a temporary reserve target with a 10 GB free-tier design ceiling. Enforce a race-safe aggregate quota before accepting writes; never silently exceed the approved capacity.
- If B2 is unavailable or full, do not report the message as delivered. Keep it in the sender's encrypted local outbox and retry when connectivity returns.
- Expire abandoned envelopes after a bounded TTL and run a scheduled cleanup job.
- Cloud storage contains ciphertext only. Keys and plaintext stay on devices.
- The P2P route must remain independent: successful P2P delivery does not require B2 credentials or availability.

## Implementation boundary

The current change adds a tested P2P-first policy adapter and uses the existing B2 object adapter. It does not yet provide the authenticated public relay API, recipient mailbox authorization, signed receipt verification implementation, atomic quota accounting, scheduled cleanup, Android fallback fetch integration, provider provisioning, or deployment. Those are release blockers. Never expose the storage adapter directly to the internet or embed provider secrets in Android.
