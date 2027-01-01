package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

/**
 * Whole numbers the TV sends. JSON knows one kind of number and a sender may write 8 as `8.0`, which the
 * built-in serializers refuse. A fraction is cut off; what is no number is still refused.
 */
typealias WireInt = @Serializable(with = WireIntSerializer::class) Int
typealias WireLong = @Serializable(with = WireLongSerializer::class) Long

object WireLongSerializer : KSerializer<Long> {
    override val descriptor = PrimitiveSerialDescriptor("WireLong", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeLong(value)
    override fun deserialize(decoder: Decoder): Long {
        val text = ((decoder as JsonDecoder).decodeJsonElement() as? JsonPrimitive)?.content
        return text?.toLongOrNull() ?: text?.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
            ?: throw SerializationException("Not a number")
    }
}

object WireIntSerializer : KSerializer<Int> {
    override val descriptor = PrimitiveSerialDescriptor("WireInt", PrimitiveKind.INT)
    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
    override fun deserialize(decoder: Decoder): Int = WireLongSerializer.deserialize(decoder).let {
        if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else throw SerializationException("Number out of range")
    }
}
