package com.nexor.messenger

import android.content.Context
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.hybrid.HybridConfig

/**
 * Persists the device's HPKE identity in private preferences, with the keyset
 * encrypted by a master key held in Android Keystore.
 *
 * Fails closed if Tink reports that Android Keystore could not be used. This avoids
 * silently storing private key material in cleartext preferences on unsupported devices.
 */
class MessageCryptoIdentityStore(context: Context) {
    private val appContext = context.applicationContext

    @Synchronized
    fun loadOrCreate(): MessageCryptoIdentity {
        HybridConfig.register()
        val manager = AndroidKeysetManager.Builder()
            .withSharedPref(appContext, KEYSET_PREF_KEY, KEYSET_PREF_FILE)
            .withKeyTemplate(KeyTemplates.get(HPKE_TEMPLATE))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()

        check(manager.isUsingKeystore) {
            "Android Keystore is unavailable; refusing to store the message identity"
        }

        return MessageCryptoIdentity.fromKeysetHandle(manager.keysetHandle)
    }

    private companion object {
        const val HPKE_TEMPLATE =
            "DHKEM_X25519_HKDF_SHA256_HKDF_SHA256_AES_256_GCM"
        const val KEYSET_PREF_FILE = "nexor_message_identity_secure"
        const val KEYSET_PREF_KEY = "hpke_identity_keyset_v1"
        const val MASTER_KEY_URI = "android-keystore://nexor_message_identity_master_v1"
    }
}
