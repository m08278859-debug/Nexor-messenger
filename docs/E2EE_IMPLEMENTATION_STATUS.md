# E2EE implementation status

Status: **first cryptographic building block only; not production-ready and not complete E2EE**.

## Added in this branch

- Google Tink 1.24.0 Android dependency.
- HPKE message encryption using X25519, HKDF-SHA256, and AES-256-GCM.
- Recipient public-key export.
- Persistent HPKE device identity keyset stored in private preferences and wrapped by Android Keystore; startup fails closed if Tink reports that Keystore wrapping is unavailable.
- Conversation context is bound to the encryption operation.
- Unit tests cover recipient decryption, wrong-recipient rejection, wrong-context rejection, and ciphertext modification rejection.

## Not implemented yet

- Persistent private identity key storage protected by Android Keystore.
- Sender authentication/signatures. HPKE confidentiality does not prove who sent a message.
- Contact identity verification (QR/safety number) and key-change warnings.
- WebRTC peer connection, data channel lifecycle, ICE/STUN/TURN configuration.
- Signaling/rendezvous service needed to exchange WebRTC offers, answers, and ICE candidates.
- Message UI, encrypted local history, delivery acknowledgements, retry, and duplicate/replay handling.
- Two-device integration tests.

## Safety and product claims

Do not call this complete E2EE and do not send real private conversations through the current app. The encryption primitive is not yet connected to a network transport or persistent verified identities. Do not merge this branch as a finished messaging release.

The next implementation step is persistent device identity keys and sender authentication, followed by verified contacts and WebRTC transport/signaling. A signaling service may exchange connection metadata only; it must never receive message plaintext or private keys.
