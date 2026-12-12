# Nexor Messenger

Android-first messenger project. Current version: **0.2.0 (local profile protection)**.

## Current implementation

- Native Android app using Kotlin and Jetpack Compose.
- Local nickname profile (2–24 characters) and random Nexor ID.
- Profile is encrypted with AES-256-GCM before local storage.
- The encryption key is generated and held by Android Keystore.
- Migration from the 0.1.0 local profile format.
- No phone number, email, Google account, network permissions, analytics, or ads.
- The UI distinguishes local profile encryption from end-to-end message encryption.
- A local owner-password setup/login gate is present; it stores a salted PBKDF2-HMAC-SHA256 verifier, not the password. This is only a prototype UI gate, not server-enforced admin authorization.
- An in-app local text checker warns about possible password/PIN-like text, contextual one-time codes, possible phone numbers, and selected suspicious URL structures. The text is checked on-device only; this is a heuristic helper, not antivirus, not a reputation service, and it does not send messages.

## Important limitations

This is not yet an internet messenger. Profiles are not registered with a server, contacts cannot be invited, and messages are not delivered. **End-to-end encryption for conversations has not been implemented.** Do not use this prototype to send private information.

## Security direction

Before network messaging is enabled, adopt a maintained and reviewed E2EE protocol/library, implement identity-key verification and asynchronous session setup, protect keys on each device, and build a relay that only handles ciphertext. Do not implement custom cryptography or claim security before testing.

The planned invitation system will use owner approval. A public link must only create a join request, never grant automatic access. The administrator must not be able to read private E2EE message contents.

## Build

Requires JDK 17 and Android SDK platform 35.

```bash
gradle assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
