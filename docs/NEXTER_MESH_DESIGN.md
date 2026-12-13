# Nexter Mesh — architecture decision record

Status: proposed; implementation and two-device validation are not complete.

## Product goal

Remove the mandatory dependency on a single hosted signaling provider and its account quotas. Preserve the existing Android UI, encrypted local message history, message envelope format, contact identity model, and direct WebRTC data-channel transport wherever practical.

"Without limits" is not a literal guarantee: every device and internet connection has finite bandwidth, battery, CPU, and availability. The engineering goal is no single vendor quota or single centrally operated backend that can disable the whole network.

## Proposed network model

1. **Peer identity:** retain the app's existing cryptographic identity and Nexter ID. A DHT record must be signed by the identity key and include a short expiry; never publish private keys or chat contents.
2. **Discovery:** evaluate the maintained libp2p JVM/Kotlin implementation for Android and use a Kademlia-style DHT to find peers and short-lived signed presence records. The DHT stores discovery metadata only, not messages or attachments.
3. **Connection:** attempt a direct authenticated peer connection first. Preserve end-to-end encrypted message envelopes. Use NAT traversal/hole punching where supported.
4. **Fallback:** if direct connectivity cannot be established, the app may offer an optional community-operated relay path carrying encrypted packets only. Relays must not become message mailboxes. No single relay or provider is mandatory.
5. **Local data:** keep chat history and pending outgoing messages on each device, encrypted at rest. No cloud chat archive.
6. **Android lifecycle:** discovery and reconnection must respect Android background limits and battery restrictions; do not promise always-on delivery while the app is force-stopped or the recipient is offline.

## Bootstrap and resilience

A DHT still needs initial peers. Ship multiple independently operated bootstrap peer addresses and support learning additional peers from signed peer records. Bootstrap peers are replaceable and must not be a single point of failure. If every reachable bootstrap/peer node disappears, new users may be unable to join until a peer address is supplied out-of-band.

Community-operated nodes are not a free unlimited cloud service: their owners and networks have finite capacity. The app must apply per-peer quotas, abuse controls, expiry, and bounded resource use so one participant cannot exhaust another participant's device or connection.

## Important implementation caveat

The current app is a WebRTC P2P prototype whose architecture still relies on a signaling service. Replacing signaling with DHT-based discovery is a network-stack change, not a URL substitution. The selected JVM libp2p implementation advertises Android compatibility, but Android production use and the exact transports/NAT traversal capabilities must be verified before adoption.

Do not remove the working signaling path or change the message format until the new transport passes automated tests and two-independent-device tests.

## Delivery gates

- [ ] Verify JVM libp2p Android compatibility, artifact provenance, licenses, and maintained release.
- [ ] Build a small isolated Android proof of concept: persistent peer identity, bootstrap, DHT lookup, signed expiring presence record.
- [ ] Verify direct peer connection on same Wi-Fi and across separate Wi-Fi/mobile networks.
- [ ] Measure discovery/reconnect reliability with app foregrounded, backgrounded, and process restarted.
- [ ] Test hostile DHT records, replay, identity-key changes, rate limits, and malformed payloads.
- [ ] Add optional community relay support only if direct connection tests show it is needed.
- [ ] Preserve the current transport as a temporary compatibility fallback until the new network passes all gates.
- [ ] Produce a debug APK and record test results before proposing merge.

## Explicit non-goals

- No Cloudflare, Railway, Firebase, hosted database, cloud mailbox, or mandatory commercial signaling service.
- No claim of unlimited bandwidth, guaranteed delivery while recipients are offline, anonymity, or audited security.
- No silent migration that discards existing local chats or profile keys.
