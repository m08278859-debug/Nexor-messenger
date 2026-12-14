package com.nexor.messenger

import android.content.Context
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.signature.SignatureConfig

/** Stores the signing identity separately from the HPKE encryption identity. */
class MessageSigningIdentityStore(context: Context) {
    private val appContext = context.applicationContext

    @Synchronized
    fun loadOrCreate(): MessageSigningIdentity {
        SignatureConfig.register()
        val manager = AndroidKeysetManager.Builder()
            .withSharedPref(appContext, KEYSET_PREF_KEY, KEYSET_PREF_FILE)
            .withKeyTemplate(KeyTemplates.get(KEY_TEMPLATE))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()

        check(manager.isUsingKeystore) {
            "Android Keystore is unavailable; refusing to store the signing identity"
        }
        return MessageSigningIdentity.fromKeysetHandle(manager.keysetHandle)
    }

    private companion object {
        const val KEY_TEMPLATE = "ECDSA_P256"
        const val KEYSET_PREF_FILE = "nexor_signing_identity_secure"
        const val KEYSET_PREF_KEY = "ecdsa_signing_keyset_v1"
        const val MASTER_KEY_URI = "android-keystore://nexor_signing_identity_master_v1"
    }
}
