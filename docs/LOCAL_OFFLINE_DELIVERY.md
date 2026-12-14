# Local offline delivery (no relay server)

## Intended behavior

- Encrypt the message on the sender device before it enters the outbox.
- Persist only the end-to-end-encrypted envelope in the sender's local SQLite queue.
- Keep the sender's normal local chat copy separately; queue cleanup must not delete it.
- When the app is running and a peer-to-peer connection to the recipient becomes available, ask the P2P transport to send due envelopes.
- Retry later if the recipient is offline or the connection fails.
- Remove an envelope from the outbox only after validating an authenticated receipt from the intended recipient device.
- Expire undelivered envelopes locally after the configured TTL (default 7 days).

## Current code in this change

`LocalDeliveryQueue` provides durable local storage, due-message lookup, retry scheduling, expiry cleanup and removal after delivery confirmation. `DeliveryQueueRunner` processes bounded batches, delegates actual delivery to an injected P2P transport, removes queue entries only after that transport confirms an authenticated recipient receipt, and applies exponential retry backoff from 5 seconds to 30 minutes. Unit tests cover the retry-delay policy.

## Important limitations

This is still not end-to-end automatic delivery. A real P2P transport and peer-discovery path still need to be implemented and connected to the queue. Without a relay or rendezvous/signaling service, two devices on different networks may be unable to find or connect to each other even when both are online. Android background scheduling and app UI integration also remain outstanding; force-stop and battery restrictions can delay retries.

No message is uploaded anywhere by this queue. If the sender phone is powered off, its queue waits on that phone until it is powered on again. If both phones are offline, delivery waits until both are reachable at the same time.
