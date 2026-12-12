package com.rokt.modelmapper.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.StringFormat
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json

private val layoutSchemaJson = Json { ignoreUnknownKeys = true }

internal class LayoutSchemaStringSerializer<T>(
    descriptorName: String,
    private val strategy: KSerializer<T>,
    private val format: StringFormat = layoutSchemaJson,
) : KSerializer<T> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(descriptorName, PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): T = try {
        format.decodeFromString(strategy, decoder.decodeString())
    } catch (error: StackOverflowError) {
        // Report a layout decoding failure through the caller's normal serialization error path.
        throw SerializationException("Layout schema could not be decoded safely", error)
    }

    override fun serialize(encoder: Encoder, value: T) {
        encoder.encodeString(format.encodeToString(strategy, value))
    }
}
