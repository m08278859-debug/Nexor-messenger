# Nexor Messenger security model

This document separates implemented protections from unfinished messaging security.

## Implemented in 0.2.0

- Local nickname and random profile ID.
- Profile data is encrypted with AES-256-GCM before being stored in app-private preferences.
- The AES key is generated and held by Android Keystore; app code does not export the key.
- Existing 0.1.0 plaintext profile preferences are migrated when encryption succeeds. The old entry is cleared only after the encrypted profile can be read back.
- Android backup is disabled.
- The current app has no network permission and does not transmit profile data.

This is local-at-rest protection for the profile only. It does not encrypt conversations and is not end-to-end encryption.

## Local owner-password gate (prototype)

The home screen has a local owner-password setup/login gate. On first use, the owner chooses a password of at least 12 characters. The app stores a salted PBKDF2-HMAC-SHA256 verifier (310,000 iterations), not the plaintext password. The password is never committed to the repository and must be chosen privately on the device. This is only a local UI gate: because the current app has no server identity or server-enforced roles, a modified APK or rooted/compromised device can bypass it. It is not sufficient for production administrator authorization.

## Experimental source helpers (not active in the UI)

`MessageSafetyChecks` is connected to a local checker panel on the home screen. The user can paste text and run offline heuristic checks for password/PIN-like strings, contextual one-time codes, possible phone numbers, and selected URL structure risks (non-HTTPS, IP-literal hosts, user-info in URLs, and punycode hosts). Unit tests cover representative cases. The checker does not send messages, does not contact a reputation service, and is not antivirus; it can miss secrets or malicious links and can produce false positives. Message text remains on-device for this check.

## Not implemented

- Account registration or server-side identity.
- Contact invitations, owner approval, blocking, or moderation.
- Message transport or encrypted offline delivery.
- Signal Protocol sessions, prekeys, Double Ratchet, identity-key verification, or safety numbers.
- End-to-end encrypted group messaging.
- Local encrypted message database.
- Sensitive-data warnings in a message composer.
- Link reputation checks, GIF creation, or AI assistance.

## E2EE requirements before enabling chat

1. Integrate a maintained, reviewed protocol implementation. Do not design a custom cipher or key exchange.
2. Review dependency licensing, Android compatibility, API stability, maintenance, and build reproducibility before selecting a library.
3. Generate identity keys and session state on each device. Protect local secrets with Android Keystore where possible.
4. Implement authenticated key exchange and asynchronous session setup for offline recipients.
5. Provide QR/safety-number verification and clear warnings when a contact's identity key changes.
6. Encrypt message content on the sender's device and decrypt only on the recipient's device.
7. The relay may route and temporarily queue ciphertext but must never receive plaintext message bodies or private keys.
8. Explain metadata exposure: a relay may still observe routing identifiers, connection times, delivery timing, and ciphertext sizes.
9. Add replay protection, message ordering, duplicate handling, key rotation, device replacement, and secure deletion behavior.
10. Add protocol interoperability tests, tamper tests, multi-device tests, and an independent security review before public release.

## Library evaluation note

Signal's libsignal implements the Signal Protocol and Double Ratchet, but its upstream project says use outside Signal is unsupported and APIs may change. It is also distributed under AGPLv3. This project must complete a license and maintenance review before deciding whether to adopt it.

## Honest product claims

Do not call Nexor anonymous, fully encrypted, or secure for private conversations until E2EE is integrated, tested between separate devices, and independently reviewed. A nickname or random ID is not proof of someone's real identity.
