# Nexor Messenger — Legal & Privacy Readiness Checklist

**Launch scope decision (2026-12-15): the intended user market is the Russian Federation only. EU/EEA countries are not intended launch markets.**
**Important:** this file's GDPR / EU material is retained only as a contingency reference. It is not the selected launch-market checklist. The Russia launch review is governed by `docs/RUSSIA_RELEASE_READINESS.md`. A Russia-only target market does not by itself settle which law applies to an operator established elsewhere; counsel must assess the real operator's country and actual service activity.
**Status: preparation only — not a legal opinion, certification, or claim of GDPR / Google Play compliance.**
**Applies to:** EU/EEA law only if the real operator, distribution, targeting, or actual processing makes it applicable despite the Russia-only market plan. Re-check the law and platform rules before any scope change.

## Release gate

Do not publish or invite public users until every applicable item below has an owner, evidence, and a passing review. A document alone does not make the product compliant.

## 1. Identify the responsible operator

- [ ] Name the real person or legal entity that determines why and how personal data is processed (controller).
- [ ] Confirm the operator's country, business/contact address, and privacy contact email.
- [ ] Determine whether a Data Protection Officer is legally required; do not invent one.
- [ ] Identify processors and service providers (hosting, relay/coordinator, crash reporting, analytics, push, anti-abuse, AI, app distribution).
- [ ] Put appropriate processor agreements and transfer safeguards in place where required.
- [ ] Keep a record of processing activities where Article 30 GDPR applies.

**Blocker:** the repository does not establish a verified controller identity or privacy contact. These must be supplied by the responsible adult/operator; never publish fabricated contact details.

## 2. Map all personal data before writing the final privacy notice

Create and maintain a data inventory for each app feature and SDK:

| Data / metadata | Potential source | Required decision |
|---|---|---|
| Nickname and Nexor ID | Profile | Purpose, visibility, retention, deletion |
| Public identity/signing keys and fingerprints | Contact verification | Explain that public keys are identifiers; define key rotation and removal |
| Messages and attachments | P2P chat | Distinguish plaintext on endpoints from ciphertext in transit; document local retention |
| IP address, ICE/WebRTC candidates, connection times | Direct P2P/network | Disclose peer visibility, logs, retention and any relay processing |
| Device/app diagnostics | Android / optional SDKs | Confirm whether collected at all; disable unnecessary telemetry |
| Camera and microphone | Optional chat features | Explain activation only when user starts the feature; document permissions and handling |
| Storage-node status, quota, task metadata | Optional community storage feature | Explain participation, node owner visibility, metadata and deletion/expiry |
| Invite links and approval records | Invite flow | Expiry, abuse prevention, access controls and retention |

- [ ] Inspect the actual APK, manifest, runtime traffic, dependencies and all backend services; do not infer data practices from design documents.
- [ ] List every SDK and third-party recipient, including libraries that collect diagnostics.
- [ ] Document data locations, international transfers, backups, logs, and deletion propagation.
- [ ] Do not state “we collect no data” or “messages never leave devices” unless verified against the complete deployed system.

## 3. GDPR requirements to implement and evidence

- [ ] Choose and document a valid Article 6 legal basis for each processing purpose. Consent is not a universal default; contract, legal obligation or legitimate interests may apply only where their conditions are met.
- [ ] Provide clear, accessible information under Articles 12–14: controller identity, purposes, legal bases, recipients, transfers, retention, rights and complaint route.
- [ ] Apply purpose limitation, data minimisation, accuracy, storage limitation, integrity/confidentiality and accountability.
- [ ] Provide workable processes for access, rectification, erasure, restriction, portability and objection where applicable.
- [ ] Record consent where used; make it freely given, specific, informed, unambiguous and withdrawable.
- [ ] Define retention periods for profiles, invite records, abuse/security logs, diagnostic data, encrypted message copies and node blocks.
- [ ] Ensure deletion covers local app data, server/coordinator records, node replicas, backups and processor copies where applicable; explain any lawful exceptions.
- [ ] Assess whether a DPIA is required under Article 35 before high-risk processing. Document the assessment even if a DPIA is not required.
- [ ] Establish a personal-data breach response process, including the GDPR 72-hour supervisory-authority notification rule where applicable.
- [ ] Review international transfers under Chapter V GDPR before using non-EEA providers.

## 4. Children and age-appropriate design

- [ ] Decide the intended minimum age and countries in which the app will be offered.
- [ ] If relying on consent for an information-society service offered directly to a child, apply GDPR Article 8 and the relevant national age threshold. In Germany the threshold is 16 for this specific consent rule; other EU countries may set 13–16.
- [ ] Where required, obtain and reasonably verify parental authorisation. Do not design an age gate that encourages false birth dates.
- [ ] Use plain-language notices and avoid profiling, manipulative prompts, unnecessary data collection or public exposure of minors.
- [ ] Obtain qualified legal review of age, contract-capacity and consumer-law issues in every launch country.

## 5. Google Play release requirements (if distributed through Google Play)

- [ ] Publish a complete, accurate, publicly accessible privacy-policy web page and link it both in the app and Play Console.
- [ ] Complete the Data safety form to match the real app, all SDKs, backend services and actual data flows.
- [ ] If users can create an app account, provide a discoverable in-app account-deletion path and an external web deletion-request path, and delete associated data subject to lawful retention exceptions.
- [ ] Complete the Data deletion questions and ensure the deletion URL works without requiring app installation.
- [ ] Declare permissions, foreground-service use and special-use justification accurately; verify current Android and Play policy requirements for the target SDK.
- [ ] Complete content rating, target audience, ads declaration (if applicable), app access instructions and all Play Console declarations truthfully.
- [ ] Do not claim encryption, security certifications, moderation or scanning capabilities that are not implemented and tested.

## 6. Product-specific privacy and security conditions

- [ ] Explain that direct P2P can reveal network-address metadata to peers; evaluate relay/TURN options and their own data processing.
- [ ] Explain precisely whether each message mode is end-to-end encrypted. The current README says the Olm integration is not yet wired into the active chat path; resolve this before making E2EE claims.
- [ ] Resolve the conflict between serverless/offline sender-only storage and the separate community phone-storage-node design. Select one production architecture and update notices accordingly.
- [ ] For community storage nodes, disclose what ciphertext and metadata are stored, who can operate nodes, retention, deletion, availability limitations and incident handling.
- [ ] Do not describe the local file guard as a full antivirus.
- [ ] Provide a contact/report route for abuse, impersonation, unlawful content and privacy requests, with a proportionate response process.

## 7. Required public documents (after facts are verified)

- [ ] Privacy notice / privacy policy (web page and in-app copy).
- [ ] Terms of service and acceptable-use rules.
- [ ] Data retention and deletion schedule.
- [ ] Data-subject request procedure and privacy contact.
- [ ] Security incident and breach-response procedure.
- [ ] Processor list and international-transfer disclosures, where applicable.
- [ ] Community storage-node participation terms, if that feature ships.
- [ ] Child-safety / age policy appropriate to intended markets.

Do not fill these documents with invented names, addresses, ages, service providers, retention periods or promises. Final wording requires review by a qualified privacy lawyer or data-protection professional.

## 8. Evidence required before release

- [ ] Completed data-flow map and data inventory.
- [ ] APK/SDK permission and network-traffic review.
- [ ] Backend and hosting configuration inventory.
- [ ] Tested export, correction, deletion and consent-withdrawal flows.
- [ ] Verified privacy-policy and deletion URLs.
- [ ] Completed Play Console declarations, if applicable.
- [ ] Written legal review for launch jurisdictions.
- [ ] Independent security audit and closure of critical/high findings.

## Official reference material

- GDPR text (Regulation (EU) 2016/679): https://eur-lex.europa.eu/eli/reg/2016/679/oj/eng/
- European Commission — GDPR principles: https://commission.europa.eu/law/law-topic/data-protection/information-business-and-organisations/principles-gdpr_en
- European Commission — information for individuals: https://commission.europa.eu/law/law-topic/data-protection/information-individuals_en
- European Commission — safeguards for children's data: https://commission.europa.eu/law/law-topic/data-protection/information-business-and-organisations/legal-grounds-processing-data/are-there-any-specific-safeguards-data-about-children_en
- Google Play User Data policy: https://support.google.com/googleplay/android-developer/answer/10144311
- Google Play account deletion requirements: https://support.google.com/googleplay/android-developer/answer/13327111

---
**Release status: NOT CLEARED.** This checklist is a work plan. It does not certify legal compliance.
