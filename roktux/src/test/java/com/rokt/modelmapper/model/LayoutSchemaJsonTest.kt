package com.rokt.modelmapper.model

import com.rokt.modelmapper.model.txn.SelectLayoutVariant
import com.rokt.modelmapper.model.txn.SelectPluginConfig
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.StringFormat
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.AbstractDecoder
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.EmptySerializersModule
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.test.assertFailsWith

class LayoutSchemaJsonTest {

    @Test
    fun `outer layout field reports decoder failure as a serialization failure`() {
        assertDecoderOverflowIsTranslated(SelectPluginConfig.serializer(), "outer_layout_schema")
    }

    @Test
    fun `variant layout field reports decoder failure as a serialization failure`() {
        assertDecoderOverflowIsTranslated(SelectLayoutVariant.serializer(), "layout_variant_schema")
    }

    @Test
    fun `embedded schema decoding reports stack exhaustion as a serialization failure`() {
        val overflow = StackOverflowError()
        val format = object : StringFormat by Json {
            override fun <T> decodeFromString(deserializer: DeserializationStrategy<T>, string: String): T = throw overflow
        }
        val serializer = LayoutSchemaStringSerializer("TestLayout", TestLayout.serializer(), format)

        val failure = assertFailsWith<SerializationException> {
            serializer.deserialize(LayoutStringDecoder { "{}" })
        }
        assertSame(overflow, failure.cause)
    }

    private fun assertDecoderOverflowIsTranslated(serializer: KSerializer<*>, field: String) {
        val overflow = StackOverflowError()
        val decoder = LayoutStringDecoder(field) { throw overflow }

        val failure = assertFailsWith<SerializationException> { serializer.deserialize(decoder) }

        assertSame(overflow, failure.cause)
    }

    @OptIn(ExperimentalSerializationApi::class)
    private class LayoutStringDecoder(
        field: String? = null,
        private val readString: () -> String,
    ) : AbstractDecoder() {
        override val serializersModule = EmptySerializersModule()
        private var remainingField = field

        override fun decodeNotNullMark(): Boolean = true

        override fun decodeString(): String = readString()

        override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
            val name = remainingField ?: return CompositeDecoder.DECODE_DONE
            remainingField = null
            return descriptor.getElementIndex(name)
        }
    }

    @Serializable
    private class TestLayout
}
