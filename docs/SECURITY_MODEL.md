# Security and privacy model (planned)

This document describes design requirements, not features already delivered.

## Implemented in 0.1.0

- A nickname and random local profile ID are created on the device.
- The profile is stored in app-private preferences.
- The current app has no network permission and does not send profile data anywhere.

## Not implemented yet

- Account registration or server-side identity.
- Contact invitations, owner approval, blocking, or moderation.
- Message transport, message storage, or end-to-end encryption.
- Link reputation checks, secret detection, GIF creation, or AI assistance.

## Requirements before real messaging

1. Use a maintained, independently reviewed end-to-end encryption protocol/library. Never invent cryptographic algorithms.
2. Generate and protect private keys on the user's device using Android Keystore where supported.
3. Authenticate contact identity and provide a QR/safety-number verification flow.
4. Send only encrypted message envelopes through the relay. The relay must not receive plaintext message bodies or private keys.
5. Explain that a relay can still observe limited metadata such as connection times, routing identifiers, and message sizes.
6. Retain undelivered ciphertext only as long as needed for offline delivery; document expiry and deletion behavior.
7. Make invitation links request access only. The owner must explicitly approve each request.
8. Keep admin tools separate from private chat contents. Admins may manage membership and user-submitted reports, but must not silently read E2EE messages.
9. Add rate limits, abuse reporting, secure session handling, and independent security testing before public release.

## Honest product claims

Do not call the app secure, anonymous, or fully encrypted until those properties are implemented and tested. A nickname or random ID is not proof of a person's real identity.
