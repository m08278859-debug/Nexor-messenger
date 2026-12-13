# Nexor independent network: architecture decision

Status: accepted design decision; implementation is not complete.

## Product requirements

- No mandatory Railway, Cloudflare, or other single operator's hosted service.
- Peers must communicate across cities, countries, Wi-Fi and mobile networks.
- Message content remains end-to-end encrypted and signed by the existing application envelope.
- Local encrypted chat history remains on each device.
- LAN discovery is an optimization, never the only discovery path.
- Existing UI, profile, trusted contacts, crypto and chat history must be preserved.

## Current implementation facts

The current branch still uses a WSS signaling endpoint to exchange WebRTC SDP and ICE candidates. The chat payload itself is sent over the WebRTC data channel, not through the signaling socket. The Nexter ID directory is also an HTTP service. LAN NSD discovery is implemented as a helper but is not connected to P2PMessageSession.

STUN servers help peers discover network candidates. STUN does not relay traffic and cannot guarantee a direct connection through every carrier NAT or restrictive network. The current implementation has no TURN relay and has not passed a two-device test across independent networks.

## Decision: do not label the current WebRTC flow as independent

A fully server-independent mode needs both:
1. Distributed peer discovery/routing, so a Nexter ID can be resolved without the HTTP directory or WSS signaling service.
2. A connection establishment path that can exchange connection metadata and handle NAT restrictions. A DHT does discovery/routing; it does not itself relay a blocked direct connection.

A DHT network also needs an initial way to join. New devices must know at least one reachable bootstrap peer, or have a previously cached peer address. Therefore "no single mandatory hosted provider" is achievable; "no bootstrap peers, no reachable peers, no relays, yet guaranteed global connectivity" is not.

## Library evaluation

The current JVM libp2p implementation is Android-aware but its published component matrix does not list Kademlia DHT as implemented. It also marks several NAT traversal components as prototype/beta and says it is not known to be used in production on Android. It must not be added as if it already provides a production-ready Android DHT.

Reference: https://github.com/libp2p/jvm-libp2p

## Required implementation sequence

1. Select and pin a maintained networking stack that actually implements Kademlia DHT, authenticated peer identity, peer routing, and Android-compatible transports. Validate its license, release artifacts, Android API compatibility, and reproducible build before adding it.
2. Implement a peer node identity bound to the existing Nexter device identity. Do not publish private keys or chat plaintext into the DHT.
3. Publish only signed, short-lived peer-address records keyed by a privacy-preserving identifier. Validate signatures and expiry on retrieval; avoid publishing stable personal profile data.
4. Add multiple independently operated bootstrap peers. Ship more than one, allow community-operated peers, and allow importing/exporting bootstrap addresses. No single operator should control the network.
5. Connect DHT-discovered peers using direct authenticated transport and NAT traversal. Keep TURN/circuit relay optional and independently operated; if used, relay ciphertext only.
6. Replace directory lookup with local key exchange/import plus optional DHT discovery. Keep fingerprint verification mandatory before trusting a contact.
7. Integrate LAN NSD as a same-network fast path.
8. Add automated tests for discovery, peer churn, expired/malicious records, NAT failure paths, reconnects, and message delivery. Then test on two physical Android devices across separate Wi-Fi/mobile networks.
9. Keep the existing WSS path as an explicitly labelled temporary compatibility path until independent mode passes the tests. Do not silently route users through it.

## Release gate

Do not call the app independent or production-ready until:
- The app can discover a contact without the HTTP directory.
- Two devices can establish a session without the Railway WSS signaling service.
- The tests cover separate networks and mobile carriers.
- Failure cases are visible and do not claim a message was delivered when only locally queued.
- The security model and remaining relay/bootstrap dependencies are shown transparently in-app.

## Current status

The current branch is still a prototype. The independent DHT, distributed bootstrap, serverless signaling, relay fallback, and physical-device cross-network tests remain unfinished. This document records the implementation boundary so future commits do not mistake LAN discovery or STUN for global independence.
