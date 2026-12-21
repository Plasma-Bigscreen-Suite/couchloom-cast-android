package io.github.plasmabigscreensuite.couchloomcast.core

import java.net.URI
import java.security.MessageDigest
import java.security.PublicKey
import java.util.Base64
import java.util.UUID

/** The TV's QR: `https://<origin or tv address>/pair#v=1&tv=<tv_id>&pin=<pin>&o=<offer>`. */
data class PairingQr(val host: String, val port: Int?, val tvId: String, val pin: String, val offer: String)

object PairingQrParser {
    private val pinPattern = Regex("^[A-Za-z0-9_-]{43}$")
    private val offerPattern = Regex("^[A-Za-z0-9_.~-]{8,256}$")

    fun parse(text: String?): PairingQr? {
        val raw = text?.trim() ?: return null
        if (raw.length > 1024) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() != "https") return null
        if (uri.rawUserInfo != null) return null
        val host = uri.host ?: return null
        if ((uri.path ?: "").trimEnd('/') != "/pair") return null
        val p = StartTime.parseParams(uri.rawFragment)
        if (p["v"] != "1") return null
        val tv = p["tv"] ?: return null
        if (runCatching { UUID.fromString(tv) }.isFailure) return null
        val pin = p["pin"]?.takeIf { pinPattern.matches(it) } ?: return null
        val offer = p["o"]?.takeIf { offerPattern.matches(it) } ?: return null
        return PairingQr(host, uri.port.takeIf { it != -1 }, tv.lowercase(), pin, offer)
    }
}

/** Manual pairing code `7KQ4-MXD2`: 8 characters from the receiver's alphabet. */
object PairingCode {
    const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTVWXYZ"

    /** Normalizes user input (case, spaces, dash, common look-alikes) or returns null. */
    fun normalize(input: String): String? {
        val cleaned = input.uppercase().filter { it.isLetterOrDigit() }
        if (cleaned.length != 8 || cleaned.any { it !in ALPHABET }) return null
        return cleaned.substring(0, 4) + "-" + cleaned.substring(4)
    }
}

/**
 * Confirmation code for a code typed after discovery (CONTRACT §4): bound to the pin this phone saw on
 * TLS, so a relay with another certificate makes the TV show a different value.
 * HMAC-SHA256(key = code without the dash, msg = "couchloom-pair-v1|<pin>|<client_nonce>");
 * the first 8 bytes map to ALPHABET[byte % 30], shown as XXXX-XXXX.
 */
object BoundCode {
    fun compute(code: String, pin: String, clientNonce: String): String {
        val key = code.uppercase().filter { it != '-' && !it.isWhitespace() }
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val raw = mac.doFinal("couchloom-pair-v1|$pin|$clientNonce".toByteArray(Charsets.UTF_8))
        val a = PairingCode.ALPHABET
        val s = String(CharArray(8) { a[(raw[it].toInt() and 0xFF) % a.length] })
        return s.substring(0, 4) + "-" + s.substring(4)
    }

    /** Constant-time comparison of two displayed codes. */
    fun same(a: String, b: String): Boolean =
        java.security.MessageDigest.isEqual(a.uppercase().toByteArray(), b.uppercase().toByteArray())
}

/** SPKI SHA-256 pin, base64url without padding (CONTRACT §2). */
object Pin {
    fun of(publicKey: PublicKey): String = ofSpki(publicKey.encoded)

    fun ofSpki(spkiDer: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(spkiDer))

    /** Constant-time comparison of two pins. */
    fun matches(expected: String, actual: String): Boolean =
        MessageDigest.isEqual(expected.toByteArray(Charsets.US_ASCII), actual.toByteArray(Charsets.US_ASCII))

    /** mDNS TXT `fp` is the first 16 characters of the pin: a hint, never a substitute for the full pin. */
    fun matchesFingerprint(pin: String, fp: String?): Boolean =
        fp != null && fp.length == 16 && pin.length >= 16 && matches(pin.substring(0, 16), fp)

    /** Groups for people to compare: "q3Vt 8bW1 fixt ureZ". */
    fun display(pin: String): String = pin.take(16).chunked(4).joinToString(" ")
}

/** What the phone knows about a TV it is pairing with. */
data class PairTarget(
    val tvId: String?,
    val name: String,
    val host: String,
    val port: Int,
    /** Pin known before contact (from the QR); null for discovery/manual address. */
    val expectedPin: String?,
    /** TXT fp from discovery, used to cross-check a pin learned on first contact. */
    val fingerprint: String? = null,
    val offer: String? = null,
)

/**
 * Pairing state machine. Pure: the controller feeds events and performs the effects the new state
 * implies. A pending share rides along untouched and is released only by [PairingState.Approved].
 */
sealed interface PairingState {
    val pendingShare: PendingShare?

    data class Idle(override val pendingShare: PendingShare? = null) : PairingState
    data class Contacting(val target: PairTarget, override val pendingShare: PendingShare?) : PairingState
    /** Identity learned on first contact; the person compares it, or it matched the discovery hint. */
    data class Verify(val target: PairTarget, val pin: String, val tvId: String, val name: String, val hintMatched: Boolean,
                      override val pendingShare: PendingShare?) : PairingState
    data class NeedCode(val target: PairTarget, val pin: String, val tvId: String, val name: String, val error: String? = null,
                        val attemptsLeft: Int = 5, override val pendingShare: PendingShare?) : PairingState
    data class Waiting(val target: PairTarget, val pin: String, val tvId: String, val name: String, val pairingId: String,
                       val confirmCode: String, val expiresAt: String, override val pendingShare: PendingShare?) : PairingState
    data class Approved(val tvId: String, val name: String, val pin: String, val host: String, val port: Int,
                        val deviceId: String, val token: String, override val pendingShare: PendingShare?) : PairingState
    data class Ended(val reason: EndReason, val name: String?, override val pendingShare: PendingShare?) : PairingState
    /** The TV answered with a different identity than the one we trust or were shown. */
    data class IdentityMismatch(val target: PairTarget, val seenPin: String, override val pendingShare: PendingShare?) : PairingState

    enum class EndReason { DECLINED, EXPIRED, CANCELED, CLOSED, FAILED, TOO_MANY_TRIES }
}

sealed interface PairingEvent {
    data class Start(val target: PairTarget, val pendingShare: PendingShare?) : PairingEvent
    data class InfoReceived(val tvId: String, val name: String, val pin: String, val pairingOpen: Boolean) : PairingEvent
    data object IdentityConfirmed : PairingEvent
    data class CodeEntered(val code: String) : PairingEvent
    /** [expectedCode]: the bound code this phone computed for a typed code; null on the QR path. */
    data class Started(val pairingId: String, val confirmCode: String, val expiresAt: String, val expectedCode: String? = null) : PairingEvent
    data class StartRejected(val code: String, val message: String) : PairingEvent
    data class Polled(val state: String, val deviceId: String?, val token: String?) : PairingEvent
    data object Cancel : PairingEvent
    data class NetworkFailed(val message: String) : PairingEvent
}

object PairingMachine {
    fun reduce(s: PairingState, e: PairingEvent): PairingState = when (e) {
        is PairingEvent.Start -> PairingState.Contacting(e.target, e.pendingShare ?: s.pendingShare)
        is PairingEvent.Cancel -> when (s) {
            is PairingState.Approved -> s
            else -> PairingState.Ended(PairingState.EndReason.CANCELED, nameOf(s), s.pendingShare)
        }
        is PairingEvent.NetworkFailed -> when (s) {
            is PairingState.Approved, is PairingState.Ended -> s
            else -> PairingState.Ended(PairingState.EndReason.FAILED, nameOf(s), s.pendingShare)
        }
        is PairingEvent.InfoReceived -> onInfo(s, e)
        is PairingEvent.IdentityConfirmed -> when (s) {
            is PairingState.Verify -> PairingState.NeedCode(s.target, s.pin, s.tvId, s.name, pendingShare = s.pendingShare)
            else -> s
        }
        is PairingEvent.CodeEntered -> when (s) {
            is PairingState.NeedCode ->
                if (PairingCode.normalize(e.code) == null) s.copy(error = "That code has 8 letters and numbers, like 7KQ4-MXD2.")
                else s.copy(error = null)
            else -> s
        }
        is PairingEvent.Started -> when (s) {
            // A typed code: show the value computed here from the pin we verified, never one we were told.
            // If the TV reports another value, the pin it used is not the one we saw.
            is PairingState.NeedCode ->
                if (e.expectedCode != null && !BoundCode.same(e.expectedCode, e.confirmCode)) PairingState.IdentityMismatch(s.target, s.pin, s.pendingShare)
                else PairingState.Waiting(s.target, s.pin, s.tvId, s.name, e.pairingId, e.expectedCode ?: e.confirmCode, e.expiresAt, s.pendingShare)
            is PairingState.Contacting -> {
                // QR path: the pin came from the QR and was verified on the TLS handshake.
                val pin = s.target.expectedPin
                if (pin == null || s.target.tvId == null) PairingState.Ended(PairingState.EndReason.FAILED, s.target.name, s.pendingShare)
                else PairingState.Waiting(s.target, pin, s.target.tvId, s.target.name, e.pairingId, e.confirmCode, e.expiresAt, s.pendingShare)
            }
            else -> s
        }
        is PairingEvent.StartRejected -> when (s) {
            is PairingState.NeedCode -> {
                val left = s.attemptsLeft - 1
                when {
                    e.code == "rate_limited" || left <= 0 ->
                        PairingState.Ended(PairingState.EndReason.TOO_MANY_TRIES, s.name, s.pendingShare)
                    e.code == "expired" -> s.copy(error = "That code has expired. Choose New code on the TV.", attemptsLeft = left)
                    else -> s.copy(error = "That code didn’t match. Check the TV and try again.", attemptsLeft = left)
                }
            }
            is PairingState.Contacting -> PairingState.Ended(
                if (e.code == "expired") PairingState.EndReason.EXPIRED else PairingState.EndReason.FAILED, s.target.name, s.pendingShare)
            else -> s
        }
        is PairingEvent.Polled -> when (s) {
            is PairingState.Waiting -> when (e.state) {
                "approved" ->
                    if (e.deviceId != null && e.token != null)
                        PairingState.Approved(s.tvId, s.name, s.pin, s.target.host, s.target.port, e.deviceId, e.token, s.pendingShare)
                    else PairingState.Ended(PairingState.EndReason.FAILED, s.name, s.pendingShare)
                "declined" -> PairingState.Ended(PairingState.EndReason.DECLINED, s.name, s.pendingShare)
                "expired" -> PairingState.Ended(PairingState.EndReason.EXPIRED, s.name, s.pendingShare)
                "canceled" -> PairingState.Ended(PairingState.EndReason.CANCELED, s.name, s.pendingShare)
                else -> s
            }
            else -> s
        }
    }

    private fun onInfo(s: PairingState, e: PairingEvent.InfoReceived): PairingState {
        if (s !is PairingState.Contacting) return s
        val t = s.target
        if (t.expectedPin != null && !Pin.matches(t.expectedPin, e.pin)) {
            return PairingState.IdentityMismatch(t, e.pin, s.pendingShare)
        }
        if (t.tvId != null && t.tvId != e.tvId) return PairingState.IdentityMismatch(t, e.pin, s.pendingShare)
        if (!e.pairingOpen && t.offer == null) return PairingState.Ended(PairingState.EndReason.CLOSED, e.name, s.pendingShare)
        if (t.expectedPin != null) return s // QR path continues straight to pair/start with the offer
        if (t.fingerprint != null && !Pin.matchesFingerprint(e.pin, t.fingerprint)) {
            return PairingState.IdentityMismatch(t, e.pin, s.pendingShare)
        }
        return PairingState.Verify(t, e.pin, e.tvId, e.name, hintMatched = t.fingerprint != null, pendingShare = s.pendingShare)
    }

    private fun nameOf(s: PairingState): String? = when (s) {
        is PairingState.Contacting -> s.target.name
        is PairingState.Verify -> s.name
        is PairingState.NeedCode -> s.name
        is PairingState.Waiting -> s.name
        is PairingState.Approved -> s.name
        is PairingState.Ended -> s.name
        is PairingState.IdentityMismatch -> s.target.name
        is PairingState.Idle -> null
    }
}
