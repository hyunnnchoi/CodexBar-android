package com.codexbar.android.testing

import android.security.keystore.KeyGenParameterSpec
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.ProviderException
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Stands in for Android's keystore, so that the encrypted file can be used for real. Keeps keys in memory. */
object FakeKeystore {
    val keys = mutableMapOf<String, Key>()

    /** Makes every access fail, as real keystores do now and then. */
    var isBroken = false

    fun install() {
        keys.clear()
        isBroken = false
        uninstall()
        Security.addProvider(Fake)
    }

    fun uninstall() = Security.removeProvider(NAME)

    private const val NAME = "AndroidKeyStore"

    private object Fake : Provider(NAME, 1.0, "Keys in memory") {
        private fun readResolve(): Any = Fake

        init {
            put("KeyStore.$NAME", Store::class.java.name)
            put("KeyGenerator.AES", Generator::class.java.name)
        }
    }

    private fun <T> access(block: () -> T): T = if (isBroken) throw ProviderException("Keystore is busy") else block()

    class Generator : KeyGeneratorSpi() {
        private lateinit var alias: String

        override fun engineInit(params: AlgorithmParameterSpec, random: SecureRandom?) {
            alias = (params as KeyGenParameterSpec).keystoreAlias
        }

        override fun engineInit(random: SecureRandom?) = Unit
        override fun engineInit(keysize: Int, random: SecureRandom?) = Unit
        override fun engineGenerateKey(): SecretKey = access {
            SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES").also { keys[alias] = it }
        }
    }

    class Store : KeyStoreSpi() {
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineGetKey(alias: String, password: CharArray?): Key? = access { keys[alias] }
        override fun engineContainsAlias(alias: String) = access { alias in keys }
        override fun engineIsKeyEntry(alias: String) = access { alias in keys }
        override fun engineDeleteEntry(alias: String) = access { keys.remove(alias); Unit }
        override fun engineAliases(): Enumeration<String> = access { Collections.enumeration(keys.keys.toList()) }
        override fun engineSize() = access { keys.size }
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineGetCreationDate(alias: String): Date? = null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<Certificate>?) =
            throw UnsupportedOperationException()
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<Certificate>?) =
            throw UnsupportedOperationException()
        override fun engineSetCertificateEntry(alias: String, cert: Certificate?) = throw UnsupportedOperationException()
        override fun engineStore(stream: OutputStream?, password: CharArray?) = throw UnsupportedOperationException()
    }
}
