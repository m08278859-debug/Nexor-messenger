# Nexor P2P-first temporary fallback

P2P is the normal delivery path. Backblaze B2 is a temporary reserve used only when direct P2P delivery cannot complete. The relay stores end-to-end-encrypted ciphertext only.

## Capacity
10 GB free-tier design ceiling. Enforce an atomic aggregate quota before accepting uploads; never silently permit paid overage. Provider pricing and billing units must be checked before launch.

## Flow
P2P succeeds → no cloud write.
P2P unavailable → sender keeps its encrypted local outbox copy and fallback relay may store ciphertext.
Recipient retrieves the queued ciphertext when direct P2P is unavailable → persists locally → sends signed receipt.
Relay verifies the recipient signature and routing identity → deletes the temporary object.
If B2 is unavailable or full, keep the sender's local pending copy and retry later.

## Not yet production-ready
No public authenticated relay API, recipient mailbox authorization, real signed-receipt verification endpoint, atomic aggregate quota accounting, scheduled TTL cleanup, Android fallback integration, bucket credentials, or deployment is included. Do not expose the adapter directly to the internet. Credentials belong only in the relay host's secret manager, never in the Android app or chat.
