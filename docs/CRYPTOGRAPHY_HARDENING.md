# Nexor cryptography hardening

This document records concrete protections in the current prototype. It is not a security certification or an independent audit.

## Existing cryptographic design

- Chat payloads in the P2P session are encrypted with the vodozemac Olm session ratchet.
- The account and session pickles are encrypted by vodozemac using a random 32-byte pickle key.
- Android Keystore wraps that pickle key with AES-256-GCM.
- Local message history is encrypted with AES-256-GCM using an Android Keystore key.
- Delivery receipts are signed and verified against a previously trusted contact signing key.
- The app manifest disables Android backup for app data.

## Hardening added in this change

- Local history now uses a versioned V2 record format.
- V2 AES-GCM records authenticate the record filename as Additional Authenticated Data (AAD). Moving or swapping a ciphertext file under a different message identifier causes authentication to fail.
- Decryption checks that the authenticated record's message ID hashes to the filename where it was found.
- Legacy V1 local history records remain readable. The next successful save rewrites that record using V2.
- The wrapped Olm pickle key now uses a versioned V2 envelope and AES-GCM AAD that binds the ciphertext to its specific purpose.
- Legacy V1 wrapped pickle keys remain readable so existing account and session data are not discarded.
- Local history reads reject unexpectedly large files before loading them into memory.

## Important limits still to resolve

- This does not change the Olm wire protocol or make the implementation independently audited.
- Contact identity verification remains essential: users must compare a safety number or QR fingerprint through a trusted channel before trusting a contact. A key received only through untrusted discovery/signaling is not proof of identity.
- Android Keystore hardware backing varies by device. The app does not currently prove that every device uses StrongBox or a hardware-backed key.
- Rooted/compromised devices, malware running as the app, screenshots, notification previews, and a user exporting plaintext remain outside what storage encryption alone can prevent.
- No claim of production-grade security should be made until automated tamper/migration tests, two-device interoperability tests, and an independent cryptographic review are complete.

## Compatibility

The V2 storage changes are backward-readable: V1 encrypted history and V1 wrapped pickle keys are still accepted. New writes use V2. Do not delete the old key aliases or old stored records during this migration.
