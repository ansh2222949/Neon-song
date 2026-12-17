package com.neonsong.app.tv.remote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.neonsong.app.data.tvlink.digest
import com.neonsong.app.data.tvlink.tvName
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory
import javax.net.ssl.X509ExtendedKeyManager

internal class TelevisionIdentity(val pin: String, val sockets: SSLServerSocketFactory) {
    companion object {
        private const val KEY = "neonsong.television.tls.v1"

        fun load(): TelevisionIdentity {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(KEY)) {
                val spec = KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    // Conscrypt supplies an already hashed TLS transcript to the EC signing key.
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                        KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(tvName)
                    .build()
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
                    .apply { initialize(spec) }.generateKeyPair()
            }
            return from(store.getEntry(KEY, null) as KeyStore.PrivateKeyEntry)
        }

        fun from(entry: KeyStore.PrivateKeyEntry): TelevisionIdentity {
            val leaf = entry.certificate as X509Certificate
            leaf.checkValidity()
            leaf.verify(leaf.publicKey)
            val keys = object : X509ExtendedKeyManager() {
                override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = null
                override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = null
                override fun getServerAliases(type: String?, issuers: Array<out Principal>?) =
                    if (type == "EC") arrayOf(KEY) else null
                override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) =
                    if (type == "EC") KEY else null
                override fun chooseEngineServerAlias(type: String?, issuers: Array<out Principal>?, engine: javax.net.ssl.SSLEngine?) =
                    if (type == "EC") KEY else null
                override fun getCertificateChain(alias: String?) = if (alias == KEY) arrayOf(leaf) else null
                override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == KEY) entry.privateKey else null
            }
            val tls = SSLContext.getInstance("TLS").apply { init(arrayOf(keys), null, null) }
            return TelevisionIdentity(digest(leaf.encoded), tls.serverSocketFactory)
        }
    }
}
