# Nexor Messenger — Russia launch-readiness review

**Status: NOT CLEARED. This is an engineering/legal issue register, not legal advice, a legal opinion, or a compliance certificate.**
**Review date:** 2026-12-15
**Product reviewed:** repository prototype described in README; public launch in Russia has not been approved.

## Executive decision

Do not open public registration or offer the service to users in Russia until a Russian-qualified lawyer has determined the legal status of the actual operating model and the responsible adult/legal entity has approved the resulting architecture.

The current product is a direct-P2P prototype with nickname/Nexor ID onboarding, no phone-number verification, sender-side offline queue, no deployed message relay/mailbox, and an unfinished active encryption integration. These design choices may conflict with obligations that can apply to a public messaging service in Russia. A privacy-policy document or a code change alone cannot resolve that legal classification.

## 1. Critical classification question: organizer of information dissemination

Article 10.1 of Federal Law 149-FZ defines an organizer of information dissemination broadly by reference to operating information systems or software used to receive, transmit, deliver, or process users' electronic messages. It provides for notification to Roskomnadzor and obligations concerning storage in Russia, lawful requests, and technical/operational requirements.

A public messenger can fall within this framework depending on the real operator, service functionality, audience, and operating facts. Do not assume that peer-to-peer transport, free distribution, open-source code, nickname-only registration, or the absence of a central message database automatically creates an exemption. The personal/family/household-use exclusion must not be assumed to cover a public service.

**Required before launch**
- Obtain a written Russian legal classification of the exact app and service, including who is the operator.
- Determine whether notification/registration as an organizer is required and complete any required process before starting the regulated activity.
- Determine the exact applicable storage, technical, cooperation, and lawful-request obligations and whether they can be met by the chosen architecture.
- Do not invent a company, operator identity, address, or contact details. The responsible adult must establish the real operator with legal advice.

Official text/reference: https://www.consultant.ru/document/cons_doc_LAW_61798/9ab7abe2b9fe407f507610f7e6e14a951d575585/

## 2. Messenger-specific obligations under Article 10.1

Article 10.1 contains additional provisions for an organizer of an instant-messaging service, including user identification by mobile subscriber number under the prescribed procedure, responses to authorized requests, mechanisms to restrict messages in specified cases, user controls over receiving messages, and confidentiality requirements. Other provisions address interaction with state information systems in cases established by law.

The current README describes nickname/Nexor ID onboarding and says phone-number discovery/verification is not implemented. This is a material launch blocker if the service is legally classified as an instant-messaging service subject to those provisions.

**Required before launch**
- Obtain counsel's written assessment of whether the service meets the statutory definition of an instant-messaging service.
- If the provisions apply, design and implement the required identification and operational workflows only after their exact legal and technical requirements are confirmed.
- Do not claim anonymous/nickname-only public operation is compatible with Russian requirements unless counsel confirms it for the actual model.
- Test user blocking/refusal controls and lawful restriction workflows where applicable.

## 3. Message and metadata retention versus current P2P design

Article 10.1 provides for storage in Russia of specified information about the facts of receipt, transmission, delivery, or processing and users for three years, and electronic messages for up to six months, with the exact procedure, periods, and scope subject to applicable rules. It also contains provisions on providing information to authorized bodies in legally defined cases.

The README currently says there is no central mailbox/relay or shared message-history database and that undelivered messages remain only in the sender's encrypted local history. This does not establish that the service is exempt from statutory storage obligations.

**Required before launch**
- Have counsel map each statutory category to actual product events and data.
- Decide whether the current serverless architecture can lawfully operate in the intended market. If not, choose a compliant architecture or exclude that market until the issue is resolved.
- If storage is required, design Russian data-center placement, access controls, retention, deletion/hold rules, audit logging, security controls, and lawful-request handling with specialist advice.
- Do not quietly add message logging or server-side retention; it changes the privacy and threat model and must be disclosed and secured.

## 4. Encryption and lawful-access conflict

Article 10.1 includes a provision concerning information necessary to decode additional encryption used for electronic messages. Its application to the exact service and cryptographic design requires specialist legal analysis.

The project intends strong end-to-end encryption and direct peer-to-peer messaging. Do not weaken cryptography, add a backdoor, or promise that the product can satisfy conflicting requirements without a documented legal and security review. A lawyer and qualified cryptography reviewer must assess the actual statutory scope and architecture before launch.

## 5. Personal data — Federal Law 152-FZ

The app may process nicknames, random identifiers, public keys/fingerprints, IP/network metadata, contact data, diagnostics, and possibly phone numbers. Whether each item is personal data depends on context and identifiability.

Before processing personal data of users in Russia:
- Identify the actual operator and each purpose/legal basis.
- Determine and, where required, submit the Article 22 notification to Roskomnadzor before processing; do not assume the former broad notification exemptions still apply.
- Review Article 18(5) localization requirements for collection of Russian citizens' personal data, including the requirement to use databases located in Russia for the specified collection, recording, systematization, accumulation, storage, clarification, and retrieval operations, subject to statutory exceptions.
- Review cross-border transfer under Article 12 separately and make required notifications before any transfer where applicable.
- Prepare an accurate Russian-language privacy notice, retention schedule, deletion process, security measures, and data-subject request channel.
- Verify all SDKs, hosting, DHT/signaling, crash reporting, analytics, push, and network traffic. Do not state "no data collection" without evidence.

References:
- Article 22: https://www.consultant.ru/document/cons_doc_LAW_61801/d996966e22e1320c9de1ab82d9f6be12c3d9d765/
- Ministry of Digital Development explanation of localization amendments effective 1 July 2025: https://www.consultant.ru/document/cons_doc_LAW_511584/

## 6. Cross-border launch: EU/EEA and Germany

If the operator is established in the EU, or the service offers services to or monitors people in the EU, GDPR may apply even if the app is free. The operator must identify its role, legal bases, transparency duties, rights-handling, security, retention, processor relationships, and international-transfer safeguards. Children's data and contract capacity need country-specific review.

References:
- European Commission, GDPR territorial scope: https://commission.europa.eu/law/law-topic/data-protection/information-business-and-organisations/application-gdpr_en
- GDPR text: https://eur-lex.europa.eu/eli/reg/2016/679/oj/eng/

## 7. Repository-specific technical release blockers

The current README itself identifies unresolved matters:
- The Olm/vodozemac Rust/JNI integration is described as not wired into the active P2P message path; another bullet appears to say Olm encryption is active. Resolve this documentation contradiction by tracing the actual runtime path and tests. Do not advertise verified Olm/Double Ratchet E2EE until proven.
- No successful two-independent-physical-device integration test is recorded.
- Strict serverless mode has no STUN/TURN relay; cross-network reachability is not reliable.
- Offline delivery depends on sender app state; no server mailbox exists.
- Data-flow inventory, actual SDK/network audit, deletion/export tests, and production operator identity are not established.
- No independent security audit has been performed.

These are product/security blockers in addition to legal classification. They cannot be marked complete merely by adding policy documents.

## 8. Required evidence and release gates

A Russia launch may be reconsidered only after all of the following are recorded:
- [ ] Responsible adult/legal operator and contact details are real and verified.
- [ ] Written Russian legal opinion covers 149-FZ Article 10.1, instant-messaging provisions, 152-FZ, localization, cross-border transfers, retention, encryption, and any other applicable sector rules.
- [ ] Required regulator notifications/registrations are completed, if applicable.
- [ ] Architecture is either shown to meet applicable obligations or Russia is excluded from the service's launch scope.
- [ ] Russian-language privacy notice, terms, retention schedule, rights process, and incident process are reviewed.
- [ ] Data-flow and SDK/network audit matches the shipped APK and deployed infrastructure.
- [ ] Actual active encryption path is verified, two-device tests pass, and an independent security audit has no unresolved critical/high findings.
- [ ] Google Play and other distribution declarations accurately describe the actual app.
- [ ] Parent/guardian and qualified legal counsel have reviewed the launch plan; no minor is made the sole legal operator.

**Release decision: NOT CLEARED. Do not publish this checklist as proof of compliance.**
