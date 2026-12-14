# Admin, moderator and storage contribution prototype

## Included in the Android branch

- The owner panel keeps its existing separate local password gate.
- A separate moderator password store uses its own salt, PBKDF2-HMAC-SHA256 hash and 210,000 iterations. The moderator password must differ from the configured owner password.
- The owner panel can create or rotate the separate moderator password after owner-panel authentication. The moderator panel has fewer local controls and can pause the contribution preference on the current device.
- A profile card lets the user voluntarily choose a storage amount in whole GiB, save a device-local contribution preference, view a locally generated node identifier, update the amount, or revoke the preference.
- The chosen amount is checked against currently available app-private filesystem space. The app does not allocate or fill that space.

## Important limits

This is a local UI and consent/settings foundation, not a deployed distributed storage network.

- The contribution preference is stored only on the current phone. It is not uploaded to a coordinator and does not create a reachable server.
- No background storage-node service, encrypted chunk protocol, node heartbeat, coordinator scheduling, quota enforcement across devices, replication, repair, abuse controls, or remote node shutdown has been implemented here.
- The existing relay still stores temporary encrypted fallback envelopes in its configured object storage. Donated phone storage is not yet connected to it.
- Android phones are often behind carrier NAT and may suspend background work. A production node needs an explicit foreground service with a persistent notification, user-controlled stop, battery/network policy, authenticated node registration, end-to-end encrypted chunks, strict app-private storage sandboxing, integrity checks, and safe removal/expiry.
- Every device must not become an independent public server automatically. The intended architecture is one logical storage pool/coordinator with separately identified, opt-in device nodes. A donor's personal files must never be scanned or shared.
- Admin/moderator passwords currently protect panels only on the device where they are created. They do not authenticate a remote server or grant global account moderation. Global user bans, reports, audit logs, role assignment and cluster-wide storage controls require a deployed server-side identity/role system and server APIs.

Do not describe storage as donated/available to the network until the node service and coordinator have been implemented, deployed, and tested across multiple physical devices.
