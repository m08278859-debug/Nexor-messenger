# P2P-first delivery with temporary fallback storage

## Correct priority

P2P remains the normal and preferred delivery path. The reserve store is not written to during successful direct delivery.

1. Sender retains its encrypted local outbox copy.
2. App attempts the existing direct WebRTC P2P path.
3. Only when direct delivery is unavailable does the optional relay API store the already end-to-end-encrypted Olm frame in a private Backblaze B2 bucket.
4. Recipient authenticates to the relay and fetches pending ciphertext when direct P2P is unavailable.
5. Recipient decrypts locally and persists the message in the existing encrypted history store.
6. Recipient acknowledges persistence to the relay. The current API authenticates the recipient with an individual bearer token and checks the ciphertext SHA-256 before deleting the temporary object.
7. Sender and recipient retain their independent local history copies. Deleting the relay copy does not delete either device's history.

## Capacity and outage behavior

- Backblaze B2 is a temporary reserve with a hard design ceiling of 10 GiB. The relay uses a PostgreSQL advisory lock to serialize quota reservations.
- Envelopes expire after at most seven days; a periodic cleanup pass retries expired-object deletion.
- If B2 is unavailable or full, do not report the message as delivered. Keep it in the sender's encrypted local outbox and retry later.
- Cloud storage contains ciphertext only. Keys and plaintext stay on devices.
- Successful P2P delivery does not require B2 credentials or availability.

## Current implementation boundary

The branch includes a B2 object adapter, P2P-first fallback policy helper, PostgreSQL-backed HTTP mailbox API, bearer-token authentication, 10 GiB quota reservation, seven-day expiry cleanup, and policy tests.

It is not yet connected to Android. The Android app still uses its existing local encrypted outbox and direct P2P retry. The relay API's deletion acknowledgement is currently authenticated by the recipient bearer token and checks the ciphertext hash; it is **not** yet a server-verified ECDSA/Tink DeliveryReceipt. User tokens must be securely provisioned to devices. No provider bucket, PostgreSQL instance, relay host, or credentials have been provisioned or deployed.

Before production, integrate Android send/fetch/ack without replacing P2P, implement server-side verification of the existing signed recipient receipt, provision credentials safely, deploy behind HTTPS, and test offline/restart/provider-failure scenarios on two physical Android devices. Keep the sender's local outbox authoritative if the reserve service is unavailable.
