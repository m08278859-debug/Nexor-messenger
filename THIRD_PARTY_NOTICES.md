# Third-party notices

## vodozemac

Nexor's experimental cryptography core is being prepared to use **vodozemac**
(version pinned in `crypto-core/Cargo.toml`), a Rust implementation of the
Olm Double Ratchet and Megolm protocols.

- Project: Matrix.org, `matrix-org/vodozemac`
- Source: https://github.com/matrix-org/vodozemac
- Copyright: vodozemac contributors (see the upstream source-file notices)
- License: Apache License, Version 2.0
- Included license text: `LICENSES/Apache-2.0.txt`
- Upstream license: https://github.com/matrix-org/vodozemac/blob/main/LICENSE

This notice is attribution only. It does not transfer ownership of the Nexor
brand or Nexor's original application code. The vodozemac component remains
under its own Apache-2.0 license. When distributed in an app build, the full
Apache-2.0 license text and applicable upstream notices must be bundled in
the app's third-party licenses screen/package.

**Integration status:** experimental Rust core only. It is not yet connected
to the Android message transport, Kotlin UI, or production key lifecycle.
Do not describe Nexor as using vodozemac E2EE until the Android bridge,
encrypted persistence, key verification, and two-device tests pass.
