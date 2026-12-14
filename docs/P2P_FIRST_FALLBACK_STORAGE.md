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

The branch includes a B2 object adapter, P2P-first fallback policy helper, PostgreSQL-backed HTTP mailbox API, bearer-token authentication, 10 GiB quota reservation, seven-day expiry cleanup, SHA-256 integrity checks, policy tests, and an Android HTTPS client. Android settings store the relay URL and per-user token encrypted with Android Keystore. The sender keeps each outgoing record in the encrypted local outbox until a verified recipient receipt arrives. A local WebRTC `send()` acceptance is not treated as delivery. While the chat is active, the app checks the outbox every 15 seconds. Each record persists its attempt count and next retry time inside the encrypted history record, using bounded backoff from 15 seconds up to 15 minutes. Existing history records remain readable because the new fields have defaults. P2P is attempted first. If the transport rejects a frame immediately, the same already Olm-encrypted frame is queued to the reserve. If repeated attempts receive no verified receipt, a later retry also queues a ciphertext copy to the reserve (once per message). The recipient polls only while the direct data channel is not open and acknowledges after local decryption/persistence.

Important limitations:
- No-ack retry is now present while the chat is active, with durable attempt scheduling and a delayed ciphertext fallback. It does not guarantee delivery while the app is closed or Android suspends it; background delivery still needs a carefully scoped push/foreground strategy and device testing.
- The relay API's deletion acknowledgement is currently authenticated by the recipient bearer token and checks the ciphertext hash; it is **not** yet a server-verified ECDSA/Tink DeliveryReceipt.
- The recipient must have an established, persisted Olm session with the sender. The initial Olm handshake itself still requires P2P.
- User tokens must be securely provisioned to devices. No provider bucket, PostgreSQL instance, relay host, or credentials have been provisioned or deployed.

Before production, provision credentials safely, deploy behind HTTPS, implement server-side verification of the existing signed recipient receipt, test offline/restart/provider-failure scenarios on two physical Android devices. Keep the sender's local outbox authoritative if the reserve service is unavailable.

## TURN support for difficult networks

The Android client can now accept an operator-provisioned TURN server:
- ICE includes the built-in public STUN discovery endpoints plus an optional configured TURN URL.
- TURN username and credential are encrypted at rest with Android Keystore in a separate app-private config file.
- Changing or clearing TURN settings requires reconnecting the P2P session.
- No TURN host, domain, account, or credentials are provisioned by this repository. The settings do not make TURN available until an operator deploys a TURN service and issues per-device or short-lived credentials.
- TURN relays encrypted WebRTC transport packets; Olm end-to-end encryption remains applied to message payloads before transport.

Current limitations remain: the app still uses manually exchanged/published SDP after ICE gathering, and the repository does not yet include a TURN deployment, credential-issuing service, or two-device carrier/NAT test matrix. Do not treat TURN configuration support as proof that every network can connect.
