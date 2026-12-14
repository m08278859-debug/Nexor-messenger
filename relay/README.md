# Nexor temporary relay storage — Backblaze B2 adapter

This is an isolated storage adapter, not a deployed relay server. It stores opaque ciphertext objects in a private Backblaze B2 bucket through B2's S3-compatible API.

## Free-tier limit

The initial hard design target is **10 GiB**, not 15 GiB: Backblaze advertises the first 10 GB of B2 storage as free. A 15 GB pool would exceed that free allowance. Any extra storage or transfer charges must be explicitly reviewed and must never be enabled silently.

Official pricing: https://www.backblaze.com/cloud-storage/pricing

## What is implemented here

- S3-compatible B2 client configuration from environment variables.
- Upload, fetch, and delete operations for opaque ciphertext envelopes.
- SHA-256 metadata for integrity checking.
- Expiry metadata; expired objects are deleted when fetched.
- Input validation and conservative per-object size limits.
- Unit tests for the queue policy.

## What is not implemented yet

- No public HTTP relay API or always-on runtime.
- No authenticated sender/recipient mailbox mapping.
- No signed acknowledgement verification.
- No durable aggregate quota accounting or race-safe 10 GiB admission control.
- No scheduled expiry sweeper.
- No Android integration, provider credentials, bucket, or deployment.

Do not expose this adapter directly to the internet. The future API must authenticate users, verify signed recipient acknowledgements before deletion, enforce an atomic aggregate quota, and keep provider credentials on the server only.

## Server-side configuration

Set these variables only in the relay host's secret manager:

- `B2_S3_ENDPOINT` — the S3 endpoint shown by the B2 bucket/account.
- `B2_REGION` — the bucket region.
- `B2_KEY_ID` — a least-privilege application key ID.
- `B2_APPLICATION_KEY` — its secret.
- `B2_BUCKET` — private bucket name (passed to `createB2Storage`).

Never commit real values, put them in the Android app, or send them in chat.

## Local checks

```sh
npm install
npm run check
npm test
```

Delivery lifecycle remains: sender retains a local pending copy → upload ciphertext → recipient fetches and saves it → recipient sends a signed acknowledgement → relay verifies the acknowledgement → relay deletes the temporary object. The sender and recipient retain their own local copies.
