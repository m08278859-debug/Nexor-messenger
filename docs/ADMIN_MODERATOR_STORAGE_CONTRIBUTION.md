# Admin, moderator and phone storage node prototype

## Included in the Android branch

- The owner panel keeps its separate local password gate.
- A separate moderator password store uses its own salt, PBKDF2-HMAC-SHA256 hash and 210,000 iterations. The moderator password must differ from the configured owner password.
- The owner panel can create or rotate the separate moderator password after owner-panel authentication. The moderator panel has fewer local controls and can stop this phone's storage service.
- The app requires an active local storage node with a minimum 1 GiB quota before opening chats. The suggested quota is 1.5 GiB; users can choose a larger amount if free space permits. The app stores only opaque blocks in its private directory, not personal photos or downloads. This gate is an explicit product requirement, not a claim that the global storage network is already operational.
- Pressing **Create server** starts an Android foreground service with an ongoing notification. The service binds an HTTP storage endpoint to the phone's network interfaces on TCP port 39147.
- The node stores blocks only inside the app-private `filesDir/nexor_storage_node/chunks` directory. It does not scan or expose photos, downloads, or other personal files.
- The local node API has a health endpoint and authenticated node/chunk endpoints. It supports upload, download and deletion of opaque blocks, a 1 MiB per-block limit, local quota enforcement, free-space checks, SHA-256 integrity values, and atomic writes.
- The node's shared secret is generated randomly and encrypted at rest with an Android Keystore AES-256-GCM key. Requests use HMAC-SHA256 with timestamp and one-time nonce; the shared secret is not sent in the request.

## API outline

- `GET /health` — public liveness check only.
- `GET /v1/node` — signed request; returns node ID, local quota and used bytes.
- `PUT /v1/chunks/{sha256-id}` — signed request; stores one opaque block (1 byte to 1 MiB).
- `GET /v1/chunks/{sha256-id}` — signed request; retrieves one block.
- `DELETE /v1/chunks/{sha256-id}` — signed request; deletes one block.

Signed requests carry `X-Nexor-Timestamp`, `X-Nexor-Nonce` and `X-Nexor-Signature`. The signature is HMAC-SHA256 over timestamp, nonce, method, path and SHA-256 of the body. The secret itself is never sent.

## Important limits — not a public/global storage network yet

- The node is reachable only from devices that can reach the phone on the same local network. Carrier NAT, mobile network isolation, router firewalls and Android background restrictions can prevent reachability. There is no internet-wide coordinator, NAT traversal, peer discovery, or public endpoint registration.
- There is not yet a user-facing client flow to pair another phone with a node and transfer blocks. The server endpoint is implemented, but end-to-end app-to-app storage transfer has not yet been integrated.
- The local API uses HTTP rather than TLS. HMAC protects request authentication and the secret is not transmitted, but HTTP does not hide traffic metadata or protect a payload that was not encrypted before upload. Do not send plaintext or sensitive unencrypted files to this prototype.
- The node API treats blocks as opaque bytes; it does not itself verify that the caller encrypted them end-to-end. The future client/coordinator must encrypt before upload and verify integrity and replication.
- The default selected amount is 1.5 GiB and the minimum accepted quota is 1 GiB. The selected GiB amount is a quota limit, not preallocated disk space. Actual usage grows only when blocks are uploaded. Android may still stop the service due to battery, memory, or OS policy.
- There is no coordinator scheduling, heartbeat, replication, repair, automatic expiry, remote shutdown, abuse control, or cluster-wide accounting.
- Revoking the contribution stops the service and disables future contribution; stored node blocks are not automatically purged by this prototype.
- Admin/moderator passwords protect panels only on the device where they are created. They do not authenticate a remote server or grant global account moderation. Global user bans, reports, audit logs, role assignment and cluster-wide storage controls require a deployed server-side identity/role system and server APIs.

The mandatory node gate currently starts a local-network prototype only. It does not yet create a shared storage pool or make contributed capacity available to other users. Treat this as a first runnable local-network node prototype, not a production or internet-wide storage network. Do not advertise capacity as available to all Nexor users until pairing, encrypted client transfer, coordinator registration, replication and multi-device tests are complete.
