package com.nexor.messenger

/**
 * Thin JNI entry point for the experimental vodozemac Rust core.
 *
 * The 32-byte pickle key must be obtained from VodozemacKeyStore and must
 * never be transmitted to peers, DHT providers, or signaling services.
 */
object VodozemacNative {
    init {
        System.loadLibrary("nexor_crypto_core")
    }

    external fun nativeInvoke(
        operation: String,
        requestJson: String,
        pickleKey: ByteArray
    ): String

    external fun nativeVersion(): String
}
