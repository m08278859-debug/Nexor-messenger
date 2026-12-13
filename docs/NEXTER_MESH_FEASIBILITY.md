# Nexter Mesh — implementation feasibility check

Checked: 2026-12-13

## Findings from the upstream JVM libp2p project

Source: https://github.com/libp2p/jvm-libp2p

- The project has an Android sample application and states that Android compatibility is a design goal.
- The upstream README explicitly says the maintainers are not aware of production use of the library on Android.
- Its component status table marks TCP, Noise, mplex, Gossipsub, ping, and identify as production-tested; WebSocket, QUIC, circuit relay, AutoNAT, and mDNS are prototype/beta; Kademlia DHT, bootstrap, rendezvous, and hole punching have no completed status in that table.
- Therefore, adding this dependency alone would NOT give Nexter a working decentralized internet-wide directory or reliable NAT traversal.
- The Android sample is a useful starting point for a device-level transport experiment, but it is not evidence that the required DHT and NAT traversal features are production-ready.

## Consequence for Nexter

Do not add jvm-libp2p to the production app or remove the current signaling code merely because an Android sample exists. Doing so could leave users unable to find each other or connect.

A true no-central-provider design still needs a way for a new phone to discover at least one reachable peer. On arbitrary mobile networks, most phones are behind NAT and cannot accept unsolicited inbound connections. A DHT also needs bootstrap peers; a DHT does not create its first reachable peers from nothing.

## Viable operating modes

### Mode A — strict no-infrastructure
- Direct connection only when a peer address is already known and reachable.
- Local-network discovery can be added for phones on the same Wi-Fi.
- No internet-wide discovery guarantee; no delivery while the other phone is offline.
- This is the only mode that can avoid depending on any always-on third-party node.

### Mode B — community-run decentralized network
- Multiple independently operated bootstrap peers and optional encrypted relays.
- No single commercial cloud provider or account quota is mandatory.
- The network still depends on volunteer nodes being online and reachable; their bandwidth and availability are finite.
- Requires abuse controls and a clear way to publish and rotate bootstrap addresses.

### Mode C — single hosted signaling provider
- Simplest for internet-wide discovery, but introduces provider quotas and a central dependency.
- Not the selected direction for Nexter.

## Work plan

1. Keep the current app transport unchanged while building an isolated Android proof of concept against the upstream sample.
2. First prove two-device direct connections on the same Wi-Fi and on separate networks with manually exchanged peer addresses.
3. Separately test local Wi-Fi discovery.
4. Only after transport is proven, select or implement a maintained DHT/rendezvous mechanism and document its bootstrap dependency.
5. Test NAT traversal. If direct connection fails, decide whether community-run encrypted relays are acceptable.
6. Integrate with Nexter IDs and the existing signed/encrypted message format only after interoperability and identity verification tests pass.

## Acceptance criteria before replacing current networking

- Two real Android devices connect on same Wi-Fi.
- Two real Android devices connect on different networks, or the UI clearly reports that a direct connection is unavailable.
- A peer's public identity is verified against the existing trusted contact bundle; a DHT record alone never establishes trust.
- No plaintext message, private key, or chat history is sent to discovery nodes.
- Reconnect, app restart, malformed peer records, stale records, replay, and rate-limit tests pass.
- Existing chats and profile keys survive upgrade.
- The Android debug build and tests pass in CI.

## User-facing promise

Do not advertise this as "unlimited" or "always available." The honest promise is: no mandatory single cloud vendor, local encrypted chat history, direct peer transfer where network conditions allow, and transparent connection failure when no path exists.
