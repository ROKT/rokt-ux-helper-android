package com.rokt.modelmapper.mappers

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.TestJsonLoader
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.network.model.LayoutDisplayPreset
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.LayoutSettings
import com.rokt.network.model.RootSchemaModel
import com.rokt.roktux.utils.getBreakpointIndex
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExperienceModelMapperImplTest {

    private val json = Json {
        ignoreUnknownKeys = true
    }

    @Test
    fun `transformResponse should return same model for string and parsed responses`() {
        // Arrange
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val parsedExperienceResponse = json.decodeFromString<SelectResponse>(experienceResponse)

        // Act
        val stringResult = ExperienceModelMapperImpl(experienceResponse, DataBindingImpl()).transformResponse()
        val parsedResult = ExperienceModelMapperImpl(null, parsedExperienceResponse, DataBindingImpl()).transformResponse()

        // Assert
        val stringModel = stringResult.getOrThrow()
        val parsedModel = parsedResult.getOrThrow()
        assertTrue(stringModel.sessionId == parsedModel.sessionId)
        assertTrue(stringModel.token == parsedModel.token)
        assertTrue(stringModel.pageId == parsedModel.pageId)
        assertTrue(stringModel.plugins.size == parsedModel.plugins.size)
        assertTrue(stringModel.plugins.first().id == parsedModel.plugins.first().id)
        assertTrue(stringModel.plugins.first().slots.size == parsedModel.plugins.first().slots.size)
    }

    @Test
    fun `both embedded layout adapters ignore metadata without changing the decoded layout`() {
        val source = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val plugin = json.parseToJsonElement(source).jsonObject.getValue("plugins").jsonArray.first().jsonObject
        val config = plugin.getValue("plugin").jsonObject.getValue("config").jsonObject
        val outer = config.getValue("outer_layout_schema").jsonPrimitive
        val slot = config.getValue("slots").jsonArray.first().jsonObject
        val variant = slot.getValue("layout_variant").jsonObject.getValue("layout_variant_schema").jsonPrimitive
        val payload = """
            {
              "session_id": "session-1",
              "session_token": { "token": "token-1", "expires_at": 0 },
              "plugins": [{ "plugin": { "config": {
                "outer_layout_schema": ${withLayoutMetadata(outer)},
                "slots": [{ "layout_variant": {
                  "layout_variant_schema": ${withLayoutMetadata(variant)}
                } }]
              } } }]
            }
        """.trimIndent()

        val decoded = json.decodeFromString<SelectResponse>(payload)
        val encoded = json.encodeToString(SelectResponse.serializer(), decoded)
        val encodedPlugin = json.parseToJsonElement(encoded).jsonObject.getValue("plugins").jsonArray.single()
        val encodedConfig = encodedPlugin.jsonObject.getValue("plugin").jsonObject.getValue("config").jsonObject
        val encodedOuter = encodedConfig.getValue("outer_layout_schema").jsonPrimitive
        val encodedSlot = encodedConfig.getValue("slots").jsonArray.single().jsonObject
        val encodedVariant = encodedSlot.getValue("layout_variant").jsonObject
            .getValue("layout_variant_schema").jsonPrimitive
        assertTrue("outer_layout_schema must be a JSON string", encodedOuter.isString)
        assertTrue("layout_variant_schema must be a JSON string", encodedVariant.isString)

        val variantSerializer = LayoutSchemaModel.serializer()
        val rootSerializer = RootSchemaModel.serializer(
            variantSerializer,
            LayoutDisplayPreset.serializer(),
            LayoutSettings.serializer(),
        )
        val expectedOuter = json.encodeToJsonElement(
            rootSerializer,
            json.decodeFromString(rootSerializer, outer.content),
        )
        val expectedVariant = json.encodeToJsonElement(
            variantSerializer,
            json.decodeFromString(variantSerializer, variant.content),
        )

        val decodedConfig = requireNotNull(decoded.plugins?.single()?.plugin?.config)
        val decodedOuter = requireNotNull(decodedConfig.outerLayoutSchema)
        val decodedVariant = requireNotNull(decodedConfig.slots.single().layoutVariant?.layoutVariantSchema)
        assertEquals(expectedOuter, json.encodeToJsonElement(rootSerializer, decodedOuter))
        assertEquals(expectedVariant, json.encodeToJsonElement(variantSerializer, decodedVariant))

        assertEquals(expectedOuter, json.parseToJsonElement(encodedOuter.content))
        assertEquals(expectedVariant, json.parseToJsonElement(encodedVariant.content))
    }

    private fun withLayoutMetadata(layout: JsonPrimitive): JsonPrimitive {
        val schema = json.parseToJsonElement(layout.content).jsonObject
        val metadata = json.parseToJsonElement("""{"labels":["Products [draft]","{new}"]}""")
        return JsonPrimitive(JsonObject(schema + ("extraMetadata" to metadata)).toString())
    }

    @Test
    fun `transformResponse should not decode string when parsed response is provided`() {
        // Arrange
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val parsedExperienceResponse = json.decodeFromString<SelectResponse>(experienceResponse)

        // Act
        val result = ExperienceModelMapperImpl("{", parsedExperienceResponse, DataBindingImpl()).transformResponse()

        // Assert
        assertTrue(result.isSuccess)
    }

    @Test
    fun `buildBreakpoints does not let a payload-supplied 'default' entry replace the 0 sentinel`() {
        // Arrange: the response's breakpoints map declares its own "default" entry alongside
        // other breakpoints that are all larger than any plausible window width.
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory(
            "ExperienceModelMapper",
            "Breakpoints_with_default_override.json",
        )

        // Act
        val result = ExperienceModelMapperImpl(experienceResponse, DataBindingImpl()).transformResponse()
        val breakpoints = result.getOrThrow().plugins.first().breakpoint

        // Assert: the sentinel used to select the smallest layout must remain 0 regardless of
        // what the payload contains, and resolving an index for a narrow window must never go
        // negative (which would otherwise crash any component indexing into a breakpoint list).
        assertEquals(0, breakpoints["default"])
        val resolvedIndex = getBreakpointIndex(width = 200, breakpoints = breakpoints)
        assertTrue("resolved breakpoint index must never be negative, was $resolvedIndex", resolvedIndex >= 0)
    }

    @Test
    fun `transformResponse rejects distribution nodes inside offer layoutVariantSchema`() {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val distributionSchemas = listOf(
            """{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}""",
            """{"type":"GroupedDistribution","node":{"viewableItems":[1],""" +
                """"transition":{"type":"FadeInOut","settings":{"duration":0}}}}""",
            """{"type":"CarouselDistribution","node":{"viewableItems":[1],"peekThroughSize":[]}}""",
            """{"type":"Column","node":{"styles":{"elements":{"own":[{"default":{}}]}},""" +
                """"children":[{"type":"OneByOneDistribution","node":""" +
                """{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}]}}""",
        )

        distributionSchemas.forEach { schemaJson ->
            val invalidSchema = json.decodeFromString<LayoutSchemaModel>(schemaJson)
            val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
                val plugin = selectPlugin.plugin ?: return@map selectPlugin
                val config = plugin.config ?: return@map selectPlugin
                val updatedSlots = config.slots.mapIndexed { index, slot ->
                    if (index == 0) {
                        slot.copy(layoutVariant = slot.layoutVariant?.copy(layoutVariantSchema = invalidSchema))
                    } else {
                        slot
                    }
                }
                selectPlugin.copy(plugin = plugin.copy(config = config.copy(slots = updatedSlots)))
            }
            val invalidResponse = baseResponse.copy(plugins = updatedPlugins)

            val result = ExperienceModelMapperImpl(null, invalidResponse, DataBindingImpl()).transformResponse()

            assertTrue("Expected failure for schema: $schemaJson", result.isFailure)
            assertTrue(
                "Expected IllegalArgumentException for schema: $schemaJson",
                result.exceptionOrNull() is IllegalArgumentException,
            )
        }
    }
}
