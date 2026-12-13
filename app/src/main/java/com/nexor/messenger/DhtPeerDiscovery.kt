package com.nexor.messenger

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.ipfs.multiaddr.MultiAddress
import io.ipfs.multihash.Multihash
import io.libp2p.core.PeerId
import io.libp2p.crypto.keys.generateEd25519KeyPair
import io.libp2p.core.crypto.unmarshalPrivateKey
import org.peergos.BlockRequestAuthoriser
import org.peergos.EmbeddedIpfs
import org.peergos.PeerAddresses
import org.peergos.blockstore.RamBlockstore
import org.peergos.config.Config
import org.peergos.config.IdentitySection
import org.peergos.protocol.dht.RamRecordStore
import org.peergos.protocol.http.HttpProtocol
import java.net.ServerSocket
import java.security.KeyStore
import java.security.MessageDigest
import java.util.ArrayList
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Internet-wide peer discovery using the public libp2p Kademlia DHT.
 *
 * The DHT key is a domain-separated hash of the Nexor ID. Provider records expose
 * only the libp2p peer ID and advertised transport addresses; they do not prove
 * that the peer controls the Nexor identity. The caller must still verify the
 * existing signed contact identity and must not treat a DHT result as trusted.
 *
 * A mobile device behind carrier NAT may be discoverable but not directly dialable.
 * This class deliberately reports advertised addresses rather than claiming that
 * NAT traversal or message transport is solved.
 */
class DhtPeerDiscovery(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    @Volatile private var embedded: EmbeddedIpfs? = null

    data class PeerResult(
        val peerId: String,
        val addresses: List<String>,
        val hasPublicTcpAddress: Boolean
    )

    @Synchronized
    fun startAndAnnounce(nexorId: String): String {
        require(nexorId.matches(Regex("[A-Za-z0-9]{6,32}"))) { "Некорректный Nexor ID." }
        var node = embedded
        if (node == null) {
            val privateKey = loadOrCreateNodeKey()
            val identity = IdentitySection(
                privateKey.bytes(),
                PeerId.fromPubKey(privateKey.publicKey())
            )
            val port = ServerSocket(0).use { it.localPort }
            val listenAddresses = listOf(MultiAddress("/ip4/0.0.0.0/tcp/$port"))
            val authoriser = BlockRequestAuthoriser { _, _, _ ->
                CompletableFuture.completedFuture(true)
            }
            node = EmbeddedIpfs.build(
                RamRecordStore(),
                RamBlockstore(),
                false,
                listenAddresses,
                ArrayList(Config.defaultBootstrapNodes),
                identity,
                authoriser,
                Optional.empty<HttpProtocol.HttpRequestProcessor>()
            )
            node.start()
            embedded = node
        }

        val discoveryKey = keyFor(nexorId)
        node.dht.provideBlock(
            discoveryKey,
            node.node,
            PeerAddresses.fromHost(node.node)
        ).get(35, TimeUnit.SECONDS)

        return node.node.peerId.toBase58()
    }

    fun find(nexorId: String): List<PeerResult> {
        require(nexorId.matches(Regex("[A-Za-z0-9]{6,32}"))) { "Некорректный Nexor ID." }
        val node = embedded ?: throw IllegalStateException("DHT-узел ещё не запущен.")
        return node.dht.findProviders(keyFor(nexorId), node.node, 20)
            .get(35, TimeUnit.SECONDS)
            .distinctBy { it.peerId.toBase58() }
            .map { peer ->
                val addresses = peer.addresses.map { it.toString() }
                val publicTcp = peer.addresses.any {
                    PeerAddresses.isPublic(it, false) && it.toString().contains("/tcp/")
                }
                PeerResult(peer.peerId.toBase58(), addresses, publicTcp)
            }
    }


    /**
     * Publish a short-lived signed IPNS value under this device's stable libp2p identity.
     * The value must already be encrypted and authenticated by the application layer.
     */
    @Synchronized
    fun publishSignal(encryptedSignalJson: String): Int {
        require(encryptedSignalJson.isNotBlank() && encryptedSignalJson.length <= MAX_SIGNAL_BYTES) {
            "DHT signal is empty or too large."
        }
        val node = embedded ?: throw IllegalStateException("DHT-узел ещё не запущен.")
        val sequence = System.currentTimeMillis()
        return node.publishValue(
            loadOrCreateNodeKey(),
            encryptedSignalJson.toByteArray(Charsets.UTF_8),
            Optional.empty<String>(),
            Optional.empty<org.peergos.cbor.Cborable>(),
            sequence,
            SIGNAL_TTL_HOURS
        ).get(35, TimeUnit.SECONDS)
    }

    /** Resolve the newest signed IPNS signal published by a discovered peer. */
    fun resolveSignal(peerId: String): String? {
        require(peerId.isNotBlank()) { "Peer ID is required." }
        val node = embedded ?: throw IllegalStateException("DHT-узел ещё не запущен.")
        val publisher = Multihash.deserialize(PeerId.fromBase58(peerId).getBytes())
        val record = node.resolveRecords(publisher, 1).maxByOrNull { it.sequence } ?: return null
        return String(record.value, Charsets.UTF_8).takeIf { it.isNotBlank() && it.length <= MAX_SIGNAL_BYTES }
    }

    @Synchronized
    override fun close() {
        val current = embedded ?: return
        embedded = null
        runCatching { current.stop().get(8, TimeUnit.SECONDS) }
    }

    private fun keyFor(nexorId: String): Multihash {
        val canonical = "NexorMessenger:DHT:peer:v1:" + nexorId.uppercase()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return Multihash(Multihash.Type.sha2_256, digest)
    }

    private fun loadOrCreateNodeKey(): io.libp2p.core.crypto.PrivKey {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_CIPHERTEXT, null)
        if (saved != null) {
            val packed = Base64.decode(saved, Base64.NO_WRAP)
            require(packed.size > GCM_IV_BYTES) { "Повреждён сохранённый DHT-ключ." }
            val iv = packed.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = packed.copyOfRange(GCM_IV_BYTES, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateWrappingKey(), GCMParameterSpec(128, iv))
            return unmarshalPrivateKey(cipher.doFinal(ciphertext))
        }

        val generated = generateEd25519KeyPair().first
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateWrappingKey())
        val encrypted = cipher.doFinal(generated.bytes())
        val packed = cipher.iv + encrypted
        check(prefs.edit().putString(KEY_CIPHERTEXT, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()) {
            "Не удалось сохранить постоянный DHT-ключ."
        }
        return generated
    }

    private fun getOrCreateWrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS = "nexor_dht_identity_secure"
        const val KEY_CIPHERTEXT = "libp2p_ed25519_private_key_v1"
        const val KEY_ALIAS = "nexor_dht_identity_wrapping_key_v1"
        const val GCM_IV_BYTES = 12
        const val MAX_SIGNAL_BYTES = 48_000
        const val SIGNAL_TTL_HOURS = 1
    }
}
