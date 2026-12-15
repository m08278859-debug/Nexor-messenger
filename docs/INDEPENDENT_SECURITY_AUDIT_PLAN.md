# Nexor Messenger — Independent Security Audit Plan

**Status: audit preparation only. No independent audit has been performed by this document.**

## Objective

Commission an independent, technically qualified security review before production use. The reviewer must be independent of the implementation team and must receive a reproducible build, architecture description, test accounts/devices and permission to report findings.

## Scope

1. **Cryptography and identity**
   - Verify the actual active message-encryption path, not only the presence of a Rust crypto crate.
   - Review key generation, storage, backup/restore, rotation, revocation, fingerprint verification and key-change warnings.
   - Verify authenticated encryption, sender authentication, forward secrecy/post-compromise properties claimed by the app, replay handling and downgrade resistance.
   - Review JNI boundary, Rust/Kotlin serialization and error handling.

2. **P2P and signaling**
   - Review WebRTC negotiation, DHT/IPNS signaling, manual SDP fallback, STUN/TURN configuration and peer authentication.
   - Assess IP-address and metadata exposure, malicious peers, malformed signaling, denial-of-service and resource exhaustion.
   - Verify that no private keys, plaintext or message history are sent to signaling services.

3. **Storage and delivery**
   - Review local encrypted history, Android Keystore use, pending-message lifecycle and deletion.
   - If community phone storage is shipped, review coordinator authorization, node registration, quotas, ciphertext integrity, task leasing, replay protection, replica deletion, node compromise and metadata exposure.
   - Confirm that documentation accurately describes the production architecture.

4. **Android application**
   - Review exported components, deep links/invite handling, permissions, foreground service, notification contents, backups, local files, WebView use (if any), logs and clipboard behavior.
   - Test malicious attachments, parser boundaries, path traversal, oversized inputs and crash/resource exhaustion.
   - Review dependency inventory, licenses, update mechanism and build provenance.

5. **Privacy and operational security**
   - Map network requests and third-party SDK behavior.
   - Review secrets management, TLS configuration, server access controls, logs, retention and breach response.
   - Check whether user-facing privacy and security claims match observable behavior.

## Required test scenarios

- Two physical Android devices, same Wi-Fi and different networks.
- Offline/online retry, process death, reboot, force-stop and device loss.
- Peer identity mismatch, key change, replayed and modified messages.
- Malformed/oversized SDP, frames, files and storage-node tasks.
- Untrusted or compromised peer/node; coordinator outage; partial transfer and retry.
- Account/profile deletion and deletion of related metadata and ciphertext replicas.
- Permission denial and camera/microphone use only after explicit user action.

## Deliverables required from the auditor

- Written scope, methodology, tool versions and tested commit/build hash.
- Threat model and architecture review.
- Findings rated by severity with reproducible evidence and impact.
- Clear distinction between confirmed vulnerabilities, hardening recommendations and out-of-scope issues.
- Remediation verification / retest report.
- Public summary approved by the auditor, with sensitive exploit details withheld as appropriate.

## Release gates

- No unresolved critical or high-severity findings.
- Medium findings have documented remediation or an explicit risk acceptance by the responsible operator.
- CI tests cover fixed regressions.
- Two-device integration tests pass.
- Production configuration (TLS, TURN/relay, secrets, logging and retention) is reviewed.
- User-facing claims are updated to match the tested build.

## Current known blockers from repository documentation

- The README states the Olm/Rust integration is not yet wired into the active chat path; do not claim the live chat is Olm/Double-Ratchet protected until verified.
- No successful two-independent-device integration test is recorded.
- TURN is not configured in the described serverless mode; cross-network reachability is limited.
- The separate community storage-node branch describes infrastructure that is not deployed; production behavior and privacy disclosures must not assume it is live.
- The current project is a prototype and has not undergone independent security audit.

## Auditor selection and handling

- Select a reviewer with demonstrable mobile application, applied cryptography and WebRTC/P2P experience.
- Agree on confidentiality, scope, safe testing rules, reporting timeline and ownership of findings before sharing any private user data.
- Use synthetic test accounts and synthetic messages; never provide real users' private keys or conversations.
- Do not market the app as audited until a signed report identifies the exact reviewed commit/build and the report's limitations.

**Release status: NOT AUDITED / NOT CLEARED.**
