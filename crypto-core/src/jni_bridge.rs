//! JNI entry points for the Android Kotlin wrapper.
//!
//! All private pickles are encrypted by vodozemac with a per-install key supplied
//! by Android. The caller must protect that key with Android Keystore and must
//! never send it, pickles, or plaintext to discovery/signaling infrastructure.

use jni::{
    objects::{JByteArray, JClass, JString},
    sys::jstring,
    JNIEnv,
};
use serde_json::{json, Value};

use crate::{
    accept_first_message, create_account, decrypt_message, encrypt_message,
    start_outbound_session, EncryptedOlmMessage,
};

fn read_text(env: &mut JNIEnv, value: &JString) -> Result<String, String> {
    env.get_string(value).map(|s| s.into()).map_err(|e| e.to_string())
}

fn output(env: &mut JNIEnv, value: Value) -> jstring {
    match env.new_string(value.to_string()) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn field<'a>(request: &'a Value, name: &str) -> Result<&'a str, String> {
    request.get(name).and_then(Value::as_str)
        .ok_or_else(|| format!("Missing or invalid field: {name}"))
}

fn invoke(operation: &str, request: Value, key: &[u8; 32]) -> Result<Value, String> {
    match operation {
        "create_account" => {
            let result = create_account(key)?;
            serde_json::to_value(result).map_err(|e| e.to_string())
        }
        "start_outbound_session" => {
            let result = start_outbound_session(
                field(&request, "account_pickle")?,
                key,
                field(&request, "recipient_curve25519_identity_key")?,
                field(&request, "recipient_ed25519_signing_key")?,
                field(&request, "recipient_one_time_key_id")?,
                field(&request, "recipient_one_time_key")?,
                field(&request, "recipient_one_time_key_signature")?,
                field(&request, "plaintext")?.as_bytes(),
            )?;
            serde_json::to_value(result).map_err(|e| e.to_string())
        }
        "accept_first_message" => {
            let message: EncryptedOlmMessage = serde_json::from_value(
                request.get("message").cloned().ok_or("Missing field: message")?
            ).map_err(|e| e.to_string())?;
            let result = accept_first_message(
                field(&request, "account_pickle")?,
                key,
                field(&request, "sender_curve25519_identity_key")?,
                &message,
            )?;
            serde_json::to_value(result).map_err(|e| e.to_string())
        }
        "encrypt_message" => {
            let result = encrypt_message(
                field(&request, "session_pickle")?,
                key,
                field(&request, "plaintext")?.as_bytes(),
            )?;
            serde_json::to_value(result).map_err(|e| e.to_string())
        }
        "decrypt_message" => {
            let message: EncryptedOlmMessage = serde_json::from_value(
                request.get("message").cloned().ok_or("Missing field: message")?
            ).map_err(|e| e.to_string())?;
            let (encrypted_session_pickle, plaintext) = decrypt_message(
                field(&request, "session_pickle")?,
                key,
                &message,
            )?;
            Ok(json!({
                "encrypted_session_pickle": encrypted_session_pickle,
                "plaintext_utf8": String::from_utf8(plaintext)
                    .map_err(|_| "Decrypted payload is not UTF-8".to_owned())?
            }))
        }
        _ => Err(format!("Unsupported operation: {operation}")),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_nexor_messenger_VodozemacNative_nativeInvoke(
    mut env: JNIEnv,
    _class: JClass,
    operation: JString,
    request_json: JString,
    pickle_key: JByteArray,
) -> jstring {
    let result = (|| -> Result<Value, String> {
        let operation = read_text(&mut env, &operation)?;
        let request_json = read_text(&mut env, &request_json)?;
        let request: Value = serde_json::from_str(&request_json).map_err(|e| e.to_string())?;
        let key_bytes = env.convert_byte_array(pickle_key).map_err(|e| e.to_string())?;
        let key: [u8; 32] = key_bytes.try_into()
            .map_err(|_| "Pickle key must contain exactly 32 bytes".to_owned())?;
        invoke(&operation, request, &key)
    })();

    match result {
        Ok(data) => output(&mut env, json!({"ok": true, "data": data})),
        Err(error) => output(&mut env, json!({"ok": false, "error": error})),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_nexor_messenger_VodozemacNative_nativeVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    output(&mut env, json!({"version": env!("CARGO_PKG_VERSION"), "engine": "vodozemac"}))
}
