# Strict serverless P2P mode

Status: selected product mode; implementation is in progress and is not yet complete.

## Non-negotiable requirements

- No mandatory hosted signaling, directory, mailbox, TURN service, cloud database, or push provider.
- No phone number required. Keep the existing local profile and Nexter ID.
- Preserve existing encrypted local profiles, trusted contacts, cryptographic identities, message history, and message format.
- Do not silently delete or migrate existing user data.
- Never mark a message delivered until the recipient returns a valid app-level delivery receipt.

## Supported connectivity

1. Direct peer connection when the peer address is already known and reachable.
2. Same-local-network discovery using Android NSD/mDNS where supported.
3. Manual exchange/import of a peer connection invitation as an offline discovery fallback.
4. Direct encrypted WebRTC data-channel transport only when the peers can establish a path without a hosted signaling or TURN service.

No global discovery or cross-network connection is promised. Carrier NAT, firewalls, changing IP addresses, and Android background restrictions may prevent a direct connection.

## Offline message behavior

- Keep undelivered messages in the sender's encrypted local outbox.
- Retry when the app is active and a direct peer path becomes available.
- Show a clear pending/not-delivered state until a verified recipient receipt arrives.
- If the recipient is powered off, delivery waits until both devices are online and can connect.
- No third-party or peer mailbox stores messages for offline recipients.

## Implementation sequence

1. Build a strict serverless transport mode behind an explicit setting/feature flag.
2. Wire existing LAN discovery into peer connection setup and test two devices on one Wi-Fi network.
3. Add a safe manual peer-invitation exchange path for direct connections.
4. Ensure retry/outbox and delivery states work without fallback relay.
5. Audit startup and contact discovery paths to ensure strict mode never calls hosted signaling, HTTP directory, relay, TURN, or push endpoints.
6. Run unit tests, Android debug build, and two-physical-device tests.
7. Only after the strict mode passes, consider making it the default. Preserve existing compatibility code until then.

## Explicit non-goals

- Guaranteed internet-wide discovery.
- Guaranteed connectivity through arbitrary NAT/firewalls.
- Delivery to a powered-off or unreachable recipient.
- Always-on background delivery after Android suspends or force-stops the app.
- A decentralized DHT or community relay network in this strict mode.

## Current implementation boundary

The current app branch still contains hosted WSS signaling and HTTP Nexter ID directory dependencies. LAN discovery exists as a helper but is not yet connected to the P2P session. This document does not claim that serverless mode is implemented; it defines the acceptance criteria for the work.
