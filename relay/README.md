# Nexor P2P-first temporary fallback relay

P2P remains the normal delivery path. The relay is a separate, optional mailbox used only when direct P2P cannot complete. It stores opaque end-to-end encrypted Olm frames in a private Backblaze B2 bucket. It does not replace P2P or hold plaintext or Olm keys.

## Included in this branch
- Backblaze B2 S3-compatible ciphertext adapter.
- P2P-first fallback policy helper and unit tests.
- HTTP API for sender enqueue, recipient mailbox fetch, and recipient acknowledgement.
- PostgreSQL metadata, advisory-lock quota reservation, 10 GiB hard cap, seven-day TTL, and periodic expiry cleanup.
- Bearer-token authentication with token hashes held in process memory; token values are provided only through server environment configuration.
- Ciphertext SHA-256 integrity verification on retrieval.

## API
- `GET /health`
- `POST /v1/envelopes` authenticated sender: `{ "id", "recipientId", "ciphertextBase64", "expiresAt", "scheduledAt?" }`. Omit `scheduledAt` for immediate delivery; future timestamps keep the envelope hidden from the recipient mailbox until due.
- `GET /v1/mailbox` authenticated recipient: returns up to 20 queued ciphertext envelopes.
- `GET /v1/envelopes/{id}` authenticated recipient fetch.
- `POST /v1/envelopes/{id}/ack` authenticated recipient: `{ "messageId", "persisted": true, "sha256" }`; the relay deletes the B2 object only after recipient authentication and matching content hash.
- Scheduled envelopes are eligible for mailbox delivery only at `scheduledAt`; schedules must occur before the seven-day expiry.
- After the receiving app has decrypted the envelope and durably saved the message locally, it acknowledges the matching ID and SHA-256. Only then does the relay remove the stored copy. Failed delivery or missing acknowledgement leaves the copy queued for retry until expiry.

## Server configuration
Requires Node 20+, PostgreSQL, a private B2 bucket, and TLS at the hosting edge:
- `DATABASE_URL`
- `NEXOR_RELAY_USERS_JSON`: JSON object mapping provisioned Nexor user IDs to individual random bearer tokens (minimum 32 bytes). Do not commit this value.
- Optional `NEXOR_RELAY_ROLES_JSON`: JSON object mapping trusted user IDs to `ADMIN` or `MODERATOR`. Users omitted from this map are ordinary `USER` accounts. Never accept role claims from Android clients.
- `B2_S3_ENDPOINT`, `B2_REGION`, `B2_KEY_ID`, `B2_APPLICATION_KEY`, `B2_BUCKET`
- Optional `NEXOR_RELAY_MAX_BYTES` (cannot exceed 10 GiB), `PORT`, `HOST`, `PGSSLMODE`.

Never put B2 credentials or bearer tokens in Android source, Git, screenshots, or chat. The service must be served over HTTPS. A Dockerfile is included for deployment to a host with Node 20+, PostgreSQL connectivity, and outbound B2 access. The relay is not deployed by this repository change.

## Important integration/release gaps
- Android now has an optional HTTPS client and encrypted settings for the relay. It queues an Olm frame when direct WebRTC send rejects it or after repeated unacknowledged attempts, and polls the community mailbox while the direct data channel is unavailable. The initial Olm handshake still requires P2P.
- The relay and Android client now accept a future `scheduledAt` timestamp, but the chat UI and Android scheduler do not yet create scheduled messages or submit them to this endpoint. This is server-side scheduling support, not a finished user-facing scheduled-message feature.
- The API acknowledgement is authorized by the recipient's bearer token and ciphertext hash; it is not yet a server-verified ECDSA/Tink signed DeliveryReceipt. Do not describe this as cryptographic receipt verification.
- User tokens must be securely provisioned to devices; the current local-only profile flow does not register relay credentials.
- No B2 bucket, PostgreSQL instance, relay host, or provider credentials have been provisioned.
- A WebRTC send that succeeds locally but never receives a recipient receipt is not yet automatically copied to fallback; a durable no-ack timeout/replay design remains required.
- End-to-end tests on two Android devices, provider outage tests, TLS deployment checks, and external security review remain required.
- If the relay is full or unavailable, the sender's existing encrypted local outbox remains authoritative. Never mark a message delivered merely because it was queued.

## Community storage node registry and placement (coordinator foundation)

- `POST /v1/storage/nodes/register` (authenticated account) registers a device node using `{ "nodeId", "quotaBytes" }`. The server assigns the role from `NEXOR_RELAY_ROLES_JSON`, enforces exactly 1 GiB for ordinary users, and returns a node-only bearer token once. Store that token in Android Keystore; never log it.
- `POST /v1/storage/nodes/heartbeat` uses `Authorization: Node <nodeToken>` and `{ "nodeId", "usedBytes", "enabled" }`. The coordinator rejects unknown node tokens and usage above quota.
- `GET /v1/storage/stats` and `GET /v1/storage/nodes` require a trusted moderator/admin account token. Stats include total, online (90-second heartbeat lease), offline, allocated and used bytes. Node listing omits account IDs and tokens.
- `GET /v1/admin/metrics` requires a trusted `ADMIN` account token (not a local-only admin password). It reports relay process uptime/CPU/RSS/heap, host CPU core count/load average and RAM, PostgreSQL pool connection counts, and HTTP API request/response payload counters plus 5xx errors. These are live process/host snapshots, not provider billing metrics or full network-interface byte counters. The endpoint is not public.
- `DELETE /v1/storage/nodes/{nodeId}` disables a node owned by the authenticated account.
- `POST /v1/storage/placements` with `{ "requiredBytes" }` transactionally reserves capacity across eligible nodes and returns a split placement plan; it returns HTTP 507 if online capacity is insufficient. Reservations expire after ten minutes unless released with `DELETE /v1/storage/placements/{reservationId}`.
- Pool statistics include active reserved bytes as well as total, online, offline, quota and stored usage.
- Registration, heartbeat and statistics are persisted in PostgreSQL. The coordinator APIs are now present, but Android registration/heartbeat polling and authenticated global chunk transfer still need wiring before any device appears as a real pool node.

## Community storage node placement (planner stage)

- `src/storage-node-pool.mjs` contains a deterministic placement planner for explicitly opted-in nodes.
- It accepts only explicitly opted-in online nodes with a fresh heartbeat (90-second lease). Ordinary users must advertise exactly 1 GiB; trusted admin/moderator records may advertise larger quotas without a fixed app-level maximum.
- It returns no partial placement when total free capacity is insufficient; the caller must reserve all selected capacity transactionally before accepting an upload. The planner is not yet connected to a live registry or block transfer.
- The planner prefers lower-utilization nodes, can split one ciphertext payload across multiple nodes, and refuses partial placement when total free capacity is insufficient. Unit tests cover exact ordinary-user quota, larger elevated quotas, stale/offline/opted-out nodes, and capacity exhaustion.
- Android now stores the selected local contribution role and quota. Ordinary users are fixed at exactly 1 GiB. Admin/moderator panels can request a larger quota, but only up to the device's currently free space minus a 1 GiB safety reserve.
- Quotas are ceilings, not preallocation: the app does not fill storage with random data. Real blocks consume space only when a future connected delivery flow places them on a node. Existing personal files are not scanned or shared.
- Important: current admin/moderator passwords are device-local. They are not yet verified by a trusted server, so a coordinator must never accept client-supplied elevated-role claims as authority.
- The planner is connected to PostgreSQL registration, transactional reservations, and the task-based ciphertext transfer API. The complete app flow still depends on a deployed HTTPS coordinator, provisioned account tokens, and tests across physical devices.


## Community phone storage transfer protocol

The coordinator now exposes a task-based, outbound-polling transfer path for opted-in Android storage nodes. Nodes do not need inbound internet access or port forwarding: each phone polls the HTTPS coordinator and executes authenticated tasks against its app-private encrypted-block directory.

- `POST /v1/storage/objects` — sender submits an already-encrypted message envelope. The coordinator reserves online community capacity, splits ciphertext into blocks no larger than 1 MiB, and queues upload tasks across selected nodes.
- `POST /v1/storage/nodes/tasks/claim` — a node authenticates with its node-only token and claims one leased task.
- `POST /v1/storage/nodes/tasks/{taskId}/complete` — node reports a completed put/get/delete operation. Downloaded blocks are hash-checked before reassembly.
- `GET /v1/storage/mailbox` — recipient lists ready encrypted objects.
- `GET /v1/storage/objects/{id}` — recipient requests retrieval; coordinator queues block-read tasks on the selected nodes.
- `GET /v1/storage/objects/{id}/download` — returns the reassembled ciphertext only after every block has been retrieved and the full-object hash matches.
- `POST /v1/storage/objects/{id}/ack` — recipient confirms local persistence with the matching hash; coordinator then queues deletion tasks and releases the reservation after all nodes confirm deletion.

Node task leases expire after 90 seconds and can be claimed again after transient disconnection. Nodes poll approximately every five seconds and send heartbeats every 30 seconds. Node-to-coordinator traffic requires HTTPS; node bearer tokens are stored using Android Keystore. The coordinator sees opaque ciphertext, not message plaintext.

This is a first working transfer protocol, not a claim of production-grade availability: there is not yet multi-replica durability or automatic reconstruction after a node permanently loses its local block. If a node disappears permanently, a message may remain unavailable until that node returns. The coordinator and PostgreSQL still need to be deployed and configured, and the complete flow still needs testing with two or more physical Android devices.
