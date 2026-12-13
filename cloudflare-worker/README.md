# Nexter Messenger Cloudflare backend

This replaces the Railway signaling and Nexter ID directory service. The Android app keeps its existing chat screens and WebRTC data-channel transport.

## Services

- `SignalingRoom` Durable Object: one short-lived room per random invitation token; forwards only WebRTC offer/answer/ICE negotiation messages; max two peers; closes the room after ten minutes.
- `DirectoryStore` Durable Object: stores public Nexter ID profiles and short-lived registration challenges in durable storage.
- Chat text, attachments, message history, and private identity keys are not sent to this backend. Chat payloads continue over the WebRTC data channel as signed/encrypted envelopes.
- The backend sees signaling metadata (including connection timing and IP information available to the hosting provider). Direct P2P can expose network-address metadata to the other peer.

## One-time deployment

1. Create a Cloudflare account and enable the Workers `workers.dev` subdomain.
2. In GitHub repository settings, add Actions secrets:
   - `CLOUDFLARE_API_TOKEN`: token with permission to deploy Workers and manage Durable Objects.
   - `CLOUDFLARE_ACCOUNT_ID`: Cloudflare account ID.
3. Run the **Cloudflare backend** workflow manually from GitHub Actions.
4. Copy the deployed Worker URL. It has the form `https://nexter-messenger.<your-workers-subdomain>.workers.dev`.
5. Set the Gradle property `NEXTER_BACKEND_URL` to that URL when building the Android app, or set the matching GitHub Actions repository variable for the Android build workflow.

The repository does not contain Cloudflare credentials. Deployment cannot be performed until the account secrets are supplied by the account owner.

## Important limits

This removes Railway, not the need for internet infrastructure. Cloudflare availability and account-plan usage limits still apply. The service is not an offline mailbox: if the recipient is offline, the sender keeps its encrypted pending copy locally and retries after reconnecting. TURN fallback and successful two-device integration tests are still required before relying on connections across restrictive mobile networks.
