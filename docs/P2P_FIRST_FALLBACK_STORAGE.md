# P2P-first delivery with temporary fallback storage

## Correct priority

P2P remains the normal and preferred delivery path. The reserve store is not written to during successful direct delivery.

1. Sender retains its encrypted local outbox copy.
2. App attempts the existing direct WebRTC P2P path.
3. If WebRTC refuses the encrypted frame immediately, the optional relay API can store that already end-to-end-encrypted Olm frame in a private Backblaze B2 bucket.
4. While a chat session is active and its direct data channel is unavailable, the recipient app polls its authenticated mailbox periodically.
5. Recipient decrypts the frame locally and persists the message in the existing encrypted history store.
6. Recipient acknowledges persistence to the relay. The current API authenticates the recipient with an individual bearer token and checks the ciphertext SHA-256 before deleting the temporary object.
7. Sender and recipient retain their independent local history copies. Deleting the relay copy does not delete either device's history.

## Capacity and outage behavior

- Backblaze B2 is a temporary reserve with a hard design ceiling of 10 GiB. The relay uses a PostgreSQL advisory lock to serialize quota reservations.
- Envelopes expire after at most seven days; a periodic cleanup pass retries expired-object deletion.
- If B2 is unavailable or full, do not report the message as delivered. Keep it in the sender's encrypted local outbox and retry later.
- Cloud storage contains ciphertext only. Keys and plaintext stay on devices.
- Successful P2P delivery does not require B2 credentials or availability.

## Current implementation boundary

The branch includes a B2 object adapter, P2P-first fallback policy helper, PostgreSQL-backed HTTP mailbox API, bearer-token authentication, 10 GiB quota reservation, seven-day expiry cleanup, SHA-256 integrity checks, policy tests, and an Android HTTPS client. Android settings store the relay URL and per-user token encrypted with Android Keystore. The sender queues the Olm frame only when the direct transport rejects it; the recipient polls only while the data channel is not open and acknowledges after local decryption/persistence.

Important limitations:
- This does not yet handle the case where WebRTC accepts a frame but the recipient never confirms delivery. That needs a durable ciphertext retry/timeout design so the same Olm frame can be replayed safely.
- The relay API's deletion acknowledgement is currently authenticated by the recipient bearer token and checks the ciphertext hash; it is **not** yet a server-verified ECDSA/Tink DeliveryReceipt.
- The recipient must have an established, persisted Olm session with the sender. The initial Olm handshake itself still requires P2P.
- User tokens must be securely provisioned to devices. No provider bucket, PostgreSQL instance, relay host, or credentials have been provisioned or deployed.

Before production, provision credentials safely, deploy behind HTTPS, implement server-side verification of the existing signed recipient receipt, handle no-ack timeout cases, and test offline/restart/provider-failure scenarios on two physical Android devices. Keep the sender's local outbox authoritative if the reserve service is unavailable.
