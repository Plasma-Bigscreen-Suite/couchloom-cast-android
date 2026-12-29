package io.github.plasmabigscreensuite.couchloomcast.store

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import io.github.plasmabigscreensuite.couchloomcast.core.MirrorProfile
import io.github.plasmabigscreensuite.couchloomcast.core.WireJson
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** Seals device tokens. Production uses an Android Keystore key that never leaves secure hardware. */
interface TokenSealer {
    fun seal(plain: String): String
    fun open(sealed: String): String?
}

class KeystoreSealer : TokenSealer {
    private val alias = "couchloom-cast-device-tokens"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return gen.generateKey()
    }

    override fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return enc.encodeToString(c.iv) + ":" + enc.encodeToString(ct)
    }

    override fun open(sealed: String): String? = runCatching {
        val (iv, ct) = sealed.split(':', limit = 2).map { Base64.getDecoder().decode(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(c.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()
}

/** A TV this phone has paired with. The token is stored sealed; everything else is not secret. */
@Serializable
data class PairedTv(
    val tvId: String,
    val name: String,
    val host: String,
    val port: Int,
    val pin: String,
    val deviceId: String,
    val sealedToken: String,
    val preferred: Boolean = false,
    /** Set when the TV presented a different identity; the token is not used until re-paired. */
    val identityChanged: Boolean = false,
    val revoked: Boolean = false,
)

class TvStore(private val prefs: SharedPreferences, private val sealer: TokenSealer) {
    private val state = MutableStateFlow(load())
    val tvs: StateFlow<List<PairedTv>> = state.asStateFlow()

    private fun load(): List<PairedTv> =
        prefs.getString(KEY, null)?.let { runCatching { WireJson.decodeFromString<List<PairedTv>>(it) }.getOrNull() } ?: emptyList()

    private fun save(list: List<PairedTv>) {
        prefs.edit { putString(KEY, WireJson.encodeToString(list)) }
        state.value = list
    }

    fun add(tvId: String, name: String, host: String, port: Int, pin: String, deviceId: String, token: String): PairedTv {
        val current = state.value
        val tv = PairedTv(tvId, name, host, port, pin, deviceId, sealer.seal(token),
            preferred = current.none { it.preferred && it.tvId != tvId } || current.firstOrNull { it.tvId == tvId }?.preferred == true)
        save(current.filter { it.tvId != tvId } + tv)
        return tv
    }

    fun token(tv: PairedTv): String? = if (tv.identityChanged || tv.revoked) null else sealer.open(tv.sealedToken)

    fun update(tvId: String, f: (PairedTv) -> PairedTv) = save(state.value.map { if (it.tvId == tvId) f(it) else it })

    fun setPreferred(tvId: String) = save(state.value.map { it.copy(preferred = it.tvId == tvId) })

    fun remove(tvId: String) = save(state.value.filter { it.tvId != tvId })

    fun markIdentityChanged(tvId: String) = update(tvId) { it.copy(identityChanged = true) }

    fun markRevoked(tvId: String) = update(tvId) { it.copy(revoked = true) }

    companion object { private const val KEY = "paired_tvs_v1" }
}

/** Phone-side preferences (P21). Defaults: private by default where it matters. */
class Settings(private val prefs: SharedPreferences) {
    data class Values(
        val mediaControls: Boolean = true,
        val lockScreenDetails: Boolean = false,
        val nearbyDiscovery: Boolean = true,
        val privateSession: Boolean = false,
        /** Send a shared link at once when there is nothing to choose. */
        val quickShare: Boolean = true,
        /** The TV shares go to when several are paired; null: ask each time. */
        val shareTvId: String? = null,
        /** The mirroring quality ([MirrorProfile.id]). */
        val mirrorProfile: String = MirrorProfile.AUTO.id,
        /** Send what the phone plays along with the mirrored screen. Off until chosen: it needs the audio permission. */
        val mirrorAudio: Boolean = false,
        /** Use this phone's microphone for the TV's assistant. Separate from Android's permission, which may have been given for [mirrorAudio]. */
        val voiceMicrophone: Boolean = false,
    )

    private val state = MutableStateFlow(read())
    val values: StateFlow<Values> = state.asStateFlow()

    private fun read() = Values(
        mediaControls = prefs.getBoolean("media_controls", true),
        lockScreenDetails = prefs.getBoolean("lock_screen_details", false),
        nearbyDiscovery = prefs.getBoolean("nearby_discovery", true),
        privateSession = prefs.getBoolean("private_session", false),
        quickShare = prefs.getBoolean("quick_share", true),
        shareTvId = prefs.getString("share_tv_id", null),
        mirrorProfile = MirrorProfile.of(prefs.getString("mirror_profile", null)).id,
        mirrorAudio = prefs.getBoolean("mirror_audio", false),
        voiceMicrophone = prefs.getBoolean("voice_microphone", false),
    )

    fun set(key: String, value: Boolean) {
        prefs.edit { putBoolean(key, value) }
        state.value = read()
    }

    fun setString(key: String, value: String?) {
        prefs.edit { if (value == null) remove(key) else putString(key, value) }
        state.value = read()
    }

    /** Where the assistant's answers of one TV go, as last chosen; null: never chosen. */
    fun voiceDestination(tvId: String): String? = prefs.getString("voice_destination_$tvId", null)
    fun setVoiceDestination(tvId: String, value: String?) = setString("voice_destination_$tvId", value)

    companion object {
        fun of(context: Context) = Settings(context.getSharedPreferences("settings", Context.MODE_PRIVATE))
    }
}
