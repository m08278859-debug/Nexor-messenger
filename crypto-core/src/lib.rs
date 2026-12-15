//! Nexor's experimental Olm/Double Ratchet core.
//!
//! This crate is called by the Android app through its JNI bridge. Account and
//! session pickles are encrypted with a per-install pickle key protected by
//! Android Keystore. Two-independent-device interoperability and external
//! security review remain outstanding. Never pass plaintext or pickle keys to
//! signaling or discovery services.

use serde::{Deserialize, Serialize};
use vodozemac::olm::{
    Account, AccountPickle, Message, OlmMessage, PreKeyMessage, Session, SessionConfig,
    SessionPickle,
};
use vodozemac::{Curve25519PublicKey, Ed25519PublicKey, Ed25519Signature};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PublicAccountBundle {
    pub curve25519_identity_key: String,
    pub ed25519_signing_key: String,
    pub one_time_curve25519_key: String,
    pub one_time_key_id: String,
    pub one_time_key_signature: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct EncryptedOlmMessage {
    /// 0 = Olm pre-key message, 1 = normal Olm message.
    pub message_type: u8,
    /// Base64 without padding, as encoded by vodozemac.
    pub ciphertext: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct CreatedAccount {
    pub public_bundle: PublicAccountBundle,
    /// Encrypted vodozemac pickle. The 32-byte pickle key must be held by Android Keystore.
    pub encrypted_pickle: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct StartedSession {
    pub session_id: String,
    pub encrypted_session_pickle: String,
    pub first_message: EncryptedOlmMessage,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct ReceivedFirstMessage {
    pub session_id: String,
    pub encrypted_account_pickle: String,
    pub encrypted_session_pickle: String,
    pub plaintext: Vec<u8>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct UpdatedSession {
    pub encrypted_session_pickle: String,
    pub message: EncryptedOlmMessage,
}

fn signed_prekey_payload(identity_key: &str, key_id: &str, one_time_key: &str) -> String {
    format!("NEXOR_OLM_PREKEY_V1\\n{identity_key}\\n{key_id}\\n{one_time_key}")
}

fn encode_message(message: OlmMessage) -> EncryptedOlmMessage {
    match message {
        OlmMessage::PreKey(message) => EncryptedOlmMessage {
            message_type: 0,
            ciphertext: message.to_base64(),
        },
        OlmMessage::Normal(message) => EncryptedOlmMessage {
            message_type: 1,
            ciphertext: message.to_base64(),
        },
    }
}

fn decode_message(message: &EncryptedOlmMessage) -> Result<OlmMessage, String> {
    match message.message_type {
        0 => PreKeyMessage::from_base64(&message.ciphertext)
            .map(OlmMessage::PreKey)
            .map_err(|e| e.to_string()),
        1 => Message::from_base64(&message.ciphertext)
            .map(OlmMessage::Normal)
            .map_err(|e| e.to_string()),
        _ => Err("Unsupported Olm message type".to_owned()),
    }
}

fn restore_account(encrypted_pickle: &str, pickle_key: &[u8; 32]) -> Result<Account, String> {
    let pickle = AccountPickle::from_encrypted(encrypted_pickle, pickle_key)
        .map_err(|e| e.to_string())?;
    Ok(Account::from_pickle(pickle))
}

fn restore_session(encrypted_pickle: &str, pickle_key: &[u8; 32]) -> Result<Session, String> {
    let pickle = SessionPickle::from_encrypted(encrypted_pickle, pickle_key)
        .map_err(|e| e.to_string())?;
    Ok(Session::from_pickle(pickle))
}

/// Create an Olm account, one-time key and fallback key.
/// The caller must persist the encrypted pickle locally and publish only the public bundle.
pub fn create_account(pickle_key: &[u8; 32]) -> Result<CreatedAccount, String> {
    let mut account = Account::new();
    account.generate_one_time_keys(1);
    account.generate_fallback_key();

    let (key_id, one_time_key) = account
        .one_time_keys()
        .into_iter()
        .next()
        .ok_or_else(|| "vodozemac did not generate a one-time key".to_owned())?;

    let identity_key = account.curve25519_key().to_base64();
    let signing_key = account.ed25519_key().to_base64();
    let one_time_key = one_time_key.to_base64();
    let one_time_key_id = key_id.to_base64();
    let signed_payload = signed_prekey_payload(&identity_key, &one_time_key_id, &one_time_key);
    let one_time_key_signature = account.sign(signed_payload.as_bytes()).to_base64();

    let public_bundle = PublicAccountBundle {
        curve25519_identity_key: identity_key,
        ed25519_signing_key: signing_key,
        one_time_curve25519_key: one_time_key,
        one_time_key_id,
        one_time_key_signature,
    };

    // Keep the key unpublished in local account state. The caller must mark it
    // published only after the signed bundle has actually been delivered to the
    // intended authenticated key exchange.
    let encrypted_pickle = account.pickle().encrypt(pickle_key);

    Ok(CreatedAccount { public_bundle, encrypted_pickle })
}

/// Establish the initiator side of an Olm session using the recipient's verified public bundle.
pub fn start_outbound_session(
    account_pickle: &str,
    pickle_key: &[u8; 32],
    recipient_curve25519_identity_key: &str,
    recipient_ed25519_signing_key: &str,
    recipient_one_time_key_id: &str,
    recipient_one_time_key: &str,
    recipient_one_time_key_signature: &str,
    first_plaintext: &[u8],
) -> Result<StartedSession, String> {
    let account = restore_account(account_pickle, pickle_key)?;
    let identity_key = Curve25519PublicKey::from_base64(recipient_curve25519_identity_key)
        .map_err(|e| e.to_string())?;
    let one_time_key = Curve25519PublicKey::from_base64(recipient_one_time_key)
        .map_err(|e| e.to_string())?;
    let signing_key = Ed25519PublicKey::from_base64(recipient_ed25519_signing_key)
        .map_err(|e| e.to_string())?;
    let signature = Ed25519Signature::from_base64(recipient_one_time_key_signature)
        .map_err(|e| e.to_string())?;
    let signed_payload = signed_prekey_payload(
        recipient_curve25519_identity_key,
        recipient_one_time_key_id,
        recipient_one_time_key,
    );
    signing_key.verify(signed_payload.as_bytes(), &signature)
        .map_err(|_| "Recipient one-time key signature verification failed".to_owned())?;

    let mut session = account
        .create_outbound_session(SessionConfig::version_1(), identity_key, one_time_key)
        .map_err(|e| e.to_string())?;
    let session_id = session.session_id();
    let message = encode_message(session.encrypt(first_plaintext).map_err(|e| e.to_string())?);
    let encrypted_session_pickle = session.pickle().encrypt(pickle_key);

    Ok(StartedSession { session_id, encrypted_session_pickle, first_message: message })
}

/// Accept the first Olm pre-key message and consume its one-time key.
pub fn accept_first_message(
    account_pickle: &str,
    pickle_key: &[u8; 32],
    sender_curve25519_identity_key: &str,
    message: &EncryptedOlmMessage,
) -> Result<ReceivedFirstMessage, String> {
    let mut account = restore_account(account_pickle, pickle_key)?;
    let sender_identity_key = Curve25519PublicKey::from_base64(sender_curve25519_identity_key)
        .map_err(|e| e.to_string())?;
    let decoded = decode_message(message)?;
    let pre_key = match decoded {
        OlmMessage::PreKey(message) => message,
        OlmMessage::Normal(_) => return Err("The first Olm message must be a pre-key message".to_owned()),
    };

    let result = account
        .create_inbound_session(SessionConfig::version_1(), sender_identity_key, &pre_key)
        .map_err(|e| e.to_string())?;
    let session_id = result.session.session_id();
    let encrypted_account_pickle = account.pickle().encrypt(pickle_key);
    let encrypted_session_pickle = result.session.pickle().encrypt(pickle_key);

    Ok(ReceivedFirstMessage {
        session_id,
        encrypted_account_pickle,
        encrypted_session_pickle,
        plaintext: result.plaintext,
    })
}

/// Encrypt a message and return the updated ratchet state plus transport envelope.
pub fn encrypt_message(
    session_pickle: &str,
    pickle_key: &[u8; 32],
    plaintext: &[u8],
) -> Result<UpdatedSession, String> {
    let mut session = restore_session(session_pickle, pickle_key)?;
    let message = encode_message(session.encrypt(plaintext).map_err(|e| e.to_string())?);
    let encrypted_session_pickle = session.pickle().encrypt(pickle_key);
    Ok(UpdatedSession { encrypted_session_pickle, message })
}

/// Decrypt a message and return the updated ratchet state.
pub fn decrypt_message(
    session_pickle: &str,
    pickle_key: &[u8; 32],
    message: &EncryptedOlmMessage,
) -> Result<(String, Vec<u8>), String> {
    let mut session = restore_session(session_pickle, pickle_key)?;
    let decoded = decode_message(message)?;
    let plaintext = session.decrypt(&decoded).map_err(|e| e.to_string())?;
    let encrypted_session_pickle = session.pickle().encrypt(pickle_key);
    Ok((encrypted_session_pickle, plaintext))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tampered_one_time_key_bundle_is_rejected() {
        let alice_key = [0x11; 32];
        let bob_key = [0x22; 32];
        let mallory_key = [0x33; 32];

        let alice = create_account(&alice_key).unwrap();
        let bob = create_account(&bob_key).unwrap();
        let mallory = create_account(&mallory_key).unwrap();

        let result = start_outbound_session(
            &alice.encrypted_pickle,
            &alice_key,
            &bob.public_bundle.curve25519_identity_key,
            &bob.public_bundle.ed25519_signing_key,
            &bob.public_bundle.one_time_key_id,
            &mallory.public_bundle.one_time_curve25519_key,
            &bob.public_bundle.one_time_key_signature,
            b"must not establish with a substituted prekey",
        );

        assert!(result.is_err());
    }

    #[test]
    fn tampered_ciphertext_is_rejected_by_olm_authentication() {
        let alice_key = [0x41; 32];
        let bob_key = [0x52; 32];
        let alice = create_account(&alice_key).unwrap();
        let bob = create_account(&bob_key).unwrap();

        let first = start_outbound_session(
            &alice.encrypted_pickle,
            &alice_key,
            &bob.public_bundle.curve25519_identity_key,
            &bob.public_bundle.ed25519_signing_key,
            &bob.public_bundle.one_time_key_id,
            &bob.public_bundle.one_time_curve25519_key,
            &bob.public_bundle.one_time_key_signature,
            b"initial handshake",
        ).unwrap();
        let bob_received = accept_first_message(
            &bob.encrypted_pickle,
            &bob_key,
            &alice.public_bundle.curve25519_identity_key,
            &first.first_message,
        ).unwrap();
        let outbound = encrypt_message(
            &first.encrypted_session_pickle,
            &alice_key,
            b"confidential payload",
        ).unwrap();

        let mut tampered = outbound.message.clone();
        let replacement = if tampered.ciphertext.starts_with('A') { 'B' } else { 'A' };
        tampered.ciphertext.replace_range(0..1, &replacement.to_string());

        assert!(decrypt_message(
            &bob_received.encrypted_session_pickle,
            &bob_key,
            &tampered,
        ).is_err());
    }

    #[test]
    fn encrypted_pickle_cannot_be_opened_with_another_device_key() {
        let owner_key = [0x61; 32];
        let wrong_key = [0x62; 32];
        let account = create_account(&owner_key).unwrap();
        assert!(restore_account(&account.encrypted_pickle, &wrong_key).is_err());
    }

    #[test]
    fn two_accounts_establish_and_ratchet_messages_both_ways() {
        let alice_pickle_key = [0xA1; 32];
        let bob_pickle_key = [0xB2; 32];

        let alice = create_account(&alice_pickle_key).unwrap();
        let bob = create_account(&bob_pickle_key).unwrap();

        let first = start_outbound_session(
            &alice.encrypted_pickle,
            &alice_pickle_key,
            &bob.public_bundle.curve25519_identity_key,
            &bob.public_bundle.ed25519_signing_key,
            &bob.public_bundle.one_time_key_id,
            &bob.public_bundle.one_time_curve25519_key,
            &bob.public_bundle.one_time_key_signature,
            b"hello from Alice",
        ).unwrap();

        assert_eq!(first.first_message.message_type, 0);

        let bob_received = accept_first_message(
            &bob.encrypted_pickle,
            &bob_pickle_key,
            &alice.public_bundle.curve25519_identity_key,
            &first.first_message,
        ).unwrap();

        assert_eq!(bob_received.plaintext, b"hello from Alice");

        let bob_reply = encrypt_message(
            &bob_received.encrypted_session_pickle,
            &bob_pickle_key,
            b"hello from Bob",
        ).unwrap();

        let (alice_session_after_first, alice_plaintext) = decrypt_message(
            &first.encrypted_session_pickle,
            &alice_pickle_key,
            &bob_reply.message,
        ).unwrap();
        assert_eq!(alice_plaintext, b"hello from Bob");

        let alice_reply = encrypt_message(
            &alice_session_after_first,
            &alice_pickle_key,
            b"ratchet continues",
        ).unwrap();

        let (bob_session_after_reply, bob_plaintext) = decrypt_message(
            &bob_reply.encrypted_session_pickle,
            &bob_pickle_key,
            &alice_reply.message,
        ).unwrap();
        assert_eq!(bob_plaintext, b"ratchet continues");

        // A further round-trip confirms that both updated ratchet states remain usable.
        let bob_follow_up = encrypt_message(
            &bob_session_after_reply,
            &bob_pickle_key,
            b"state persisted",
        ).unwrap();
        let (_, alice_follow_up) = decrypt_message(
            &alice_reply.encrypted_session_pickle,
            &alice_pickle_key,
            &bob_follow_up.message,
        ).unwrap();
        assert_eq!(alice_follow_up, b"state persisted");
    }
}


mod jni_bridge;
