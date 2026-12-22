package io.github.plasmabigscreensuite.couchloomcast.store

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Base64
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * The Keystore sealer against a stand-in "AndroidKeyStore" provider: a key store in memory and an
 * AES generator that reads the alias and purposes from the [KeyGenParameterSpec], as the device does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KeystoreSealerTest {
    @Before fun install() {
        FakeKeystore.keys.clear(); FakeKeystore.specs.clear()
        Security.addProvider(FakeKeystore())
    }

    @After fun remove() = Security.removeProvider(FakeKeystore.NAME)

    @Test fun sealsAndOpensWithOneHardwareKey() {
        val s = KeystoreSealer()
        val sealed = s.seal("tok-1")
        val (iv, ct) = sealed.split(':').map { Base64.getDecoder().decode(it) }
        assertEquals(12, iv.size)
        assertNotEquals("tok-1", String(ct))
        assertEquals("tok-1", s.open(sealed))

        val spec = FakeKeystore.specs.single()
        assertEquals("couchloom-cast-device-tokens", spec.keystoreAlias)
        assertEquals(KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT, spec.purposes)
        assertEquals(256, spec.keySize)
        assertTrue(spec.blockModes.contentEquals(arrayOf(KeyProperties.BLOCK_MODE_GCM)))
    }

    @Test fun laterSealersReuseTheStoredKey() {
        val sealed = KeystoreSealer().seal("tok-2")
        val again = KeystoreSealer()
        assertEquals("tok-2", again.open(sealed))
        val second = again.seal("tok-2")
        assertNotEquals("every seal has its own IV", sealed, second)
        assertEquals("tok-2", KeystoreSealer().open(second))
        assertEquals(1, FakeKeystore.specs.size)
        assertEquals(setOf("couchloom-cast-device-tokens"), FakeKeystore.keys.keys)
    }

    @Test fun anythingElseOpensToNull() {
        val s = KeystoreSealer()
        val sealed = s.seal("tok-3")
        assertNull(s.open("garbage"))
        assertNull(s.open("!!:??"))
        val (iv, ct) = sealed.split(':')
        val flipped = Base64.getDecoder().decode(ct).also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertNull("a changed ciphertext fails the GCM tag", s.open(iv + ":" + Base64.getEncoder().encodeToString(flipped)))
        FakeKeystore.keys.clear()
        assertNull("a token sealed by a lost key cannot be opened", s.open(sealed))
    }
}

/** A JCA provider named like the platform's, holding plain AES keys in memory. */
class FakeKeystore : Provider(NAME, 1.0, "Keystore stand-in for tests") {
    init {
        put("KeyStore.$NAME", Store::class.java.name)
        put("KeyGenerator.AES", Generator::class.java.name)
    }

    class Store : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) { keys[alias] = key as SecretKey }
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = throw UnsupportedOperationException()
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = throw UnsupportedOperationException()
        override fun engineDeleteEntry(alias: String) { keys.remove(alias) }
        override fun engineAliases(): Enumeration<String> = Collections.enumeration(keys.keys.toList())
        override fun engineContainsAlias(alias: String) = alias in keys
        override fun engineSize() = keys.size
        override fun engineIsKeyEntry(alias: String) = alias in keys
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) {}
        override fun engineLoad(stream: InputStream?, password: CharArray?) {}
    }

    class Generator : KeyGeneratorSpi() {
        private var spec: KeyGenParameterSpec? = null
        override fun engineInit(random: SecureRandom?) = throw IllegalStateException("the Keystore needs a KeyGenParameterSpec")
        override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) { spec = params as KeyGenParameterSpec; specs += spec!! }
        override fun engineInit(keysize: Int, random: SecureRandom?) = throw IllegalStateException("the Keystore needs a KeyGenParameterSpec")
        override fun engineGenerateKey(): SecretKey {
            val s = spec!!
            val key = SecretKeySpec(ByteArray(s.keySize / 8).also { SecureRandom().nextBytes(it) }, "AES")
            keys[s.keystoreAlias] = key
            return key
        }
    }

    companion object {
        const val NAME = "AndroidKeyStore"
        val keys = HashMap<String, SecretKey>()
        val specs = mutableListOf<KeyGenParameterSpec>()
    }
}
