package com.rokt.modelmapper.mappers

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.TestJsonLoader
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.data.DataBinding
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.model.txn.SelectCatalogItem
import com.rokt.modelmapper.model.txn.SelectCatalogItemGroup
import com.rokt.modelmapper.model.txn.SelectCatalogItemGroupAttribute
import com.rokt.modelmapper.model.txn.SelectCatalogItemGroupOption
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.OfferModel
import com.rokt.modelmapper.utils.MAX_COMBINED_CATALOG_ITEMS
import com.rokt.modelmapper.utils.MAX_SLOTS_PER_PLUGIN
import com.rokt.modelmapper.utils.MAX_STACKED_CATALOG_ITEMS
import com.rokt.network.model.BasicTextModel
import com.rokt.network.model.CatalogCombinedCollectionLayoutSchemaTemplateNode
import com.rokt.network.model.CatalogCombinedCollectionModel
import com.rokt.network.model.CatalogDropdownModel
import com.rokt.network.model.CatalogStackedCollectionLayoutSchemaTemplateNode
import com.rokt.network.model.CatalogStackedCollectionModel
import com.rokt.network.model.ColumnModel
import com.rokt.network.model.LayoutDisplayPreset
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.LayoutSettings
import com.rokt.network.model.RootSchemaModel
import com.rokt.network.model.WhenPredicate
import com.rokt.roktux.utils.getBreakpointIndex
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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
    fun `transformResponse allows root Overlay and root BottomSheet in outerLayoutSchema`() {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val rootSchemas = listOf(
            """{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}]}}""" to LayoutSchemaUiModel.OverlayUiModel::class.java,
            """{"type":"BottomSheet","node":{"allowBackdropToClose":true,"children":[{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}]}}""" to LayoutSchemaUiModel.BottomSheetUiModel::class.java,
        )

        rootSchemas.forEach { (schemaJson, expectedClass) ->
            val outerLayout = json.decodeFromString<LayoutSchemaModel>(schemaJson)
            val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
                val plugin = selectPlugin.plugin ?: return@map selectPlugin
                val config = plugin.config ?: return@map selectPlugin
                selectPlugin.copy(
                    plugin = plugin.copy(
                        config = config.copy(
                            outerLayoutSchema = config.outerLayoutSchema?.copy(layout = outerLayout),
                        ),
                    ),
                )
            }
            val result = ExperienceModelMapperImpl(
                null,
                baseResponse.copy(plugins = updatedPlugins),
                DataBindingImpl(),
            ).transformResponse()

            assertTrue("Expected success for root schema: $schemaJson", result.isSuccess)
            assertTrue(
                "Expected ${expectedClass.simpleName} for schema: $schemaJson",
                expectedClass.isInstance(result.getOrThrow().plugins.first().outerLayoutSchema),
            )
        }
    }

    @Test
    fun `transformResponse flattens Overlay and BottomSheet nested inside outerLayoutSchema to inline Column`() {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val distributionChild = """{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val keptText = """{"type":"BasicText","node":{"value":"Kept sibling"}}"""
        val nestedSchemas = listOf(
            """{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[$keptText,{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[$distributionChild]}}]}}""",
            """{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[$keptText,{"type":"BottomSheet","node":{"allowBackdropToClose":true,"children":[$distributionChild]}}]}}""",
            """{"type":"BottomSheet","node":{"allowBackdropToClose":true,"children":[$keptText,{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[$distributionChild]}}]}}""",
            """{"type":"BottomSheet","node":{"allowBackdropToClose":true,"children":[$keptText,{"type":"BottomSheet","node":{"allowBackdropToClose":true,"children":[$distributionChild]}}]}}""",
            """{"type":"Column","node":{"styles":{"elements":{"own":[{"default":{}}]}},"children":[$keptText,{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[$distributionChild]}}]}}""",
            """{"type":"Column","node":{"styles":{"elements":{"own":[{"default":{}}]}},"children":[$keptText,{"type":"BottomSheet","node":{"allowBackdropToClose":true,"children":[$distributionChild]}}]}}""",
        )

        nestedSchemas.forEach { schemaJson ->
            val outerLayout = json.decodeFromString<LayoutSchemaModel>(schemaJson)
            val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
                val plugin = selectPlugin.plugin ?: return@map selectPlugin
                val config = plugin.config ?: return@map selectPlugin
                selectPlugin.copy(
                    plugin = plugin.copy(
                        config = config.copy(
                            outerLayoutSchema = config.outerLayoutSchema?.copy(layout = outerLayout),
                        ),
                    ),
                )
            }
            val result = ExperienceModelMapperImpl(
                null,
                baseResponse.copy(plugins = updatedPlugins),
                DataBindingImpl(),
            ).transformResponse()

            assertTrue("Expected success with nested window flattened: $schemaJson", result.isSuccess)
            val mappedOuter = requireNotNull(result.getOrThrow().plugins.first().outerLayoutSchema)
            val children = when (mappedOuter) {
                is LayoutSchemaUiModel.OverlayUiModel -> mappedOuter.child.children
                is LayoutSchemaUiModel.BottomSheetUiModel -> mappedOuter.child.children
                is LayoutSchemaUiModel.ColumnUiModel -> mappedOuter.children
                else -> error("Unexpected root UI model: $mappedOuter")
            }
            assertEquals("Expected kept sibling and flattened inline Column for schema: $schemaJson", 2, children.size)
            assertTrue(children[0] is LayoutSchemaUiModel.BasicTextUiModel)
            val flattened = children[1] as LayoutSchemaUiModel.ColumnUiModel
            assertEquals(1, flattened.children.size)
            assertTrue(flattened.children.single() is LayoutSchemaUiModel.OneByOneDistributionUiModel)
        }
    }

    @Test
    fun `transformResponse flattens Overlay and BottomSheet inside offer layoutVariantSchema and still validates children`() {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val textChild = """{"type":"BasicText","node":{"value":"Variant window content"}}"""

        val rootVariantSchemas = listOf(
            """{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[$textChild]}}""",
            """{"type":"BottomSheet","node":{"allowBackdropToClose":true,"children":[$textChild]}}""",
        )
        rootVariantSchemas.forEach { schemaJson ->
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
            val result = ExperienceModelMapperImpl(
                null,
                baseResponse.copy(plugins = updatedPlugins),
                DataBindingImpl(),
            ).transformResponse()

            assertTrue("Expected success with disallowed variant root flattened: $schemaJson", result.isSuccess)
            val flattened = result.getOrThrow().plugins.first().slots.first().layoutVariant?.layoutVariantSchema
                as LayoutSchemaUiModel.ColumnUiModel
            assertEquals(1, flattened.children.size)
            assertTrue(flattened.children.single() is LayoutSchemaUiModel.BasicTextUiModel)
        }

        val distributionInsideOverlayVariant = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}]}}""",
        )
        val invalidPlugins = baseResponse.plugins?.map { selectPlugin ->
            val plugin = selectPlugin.plugin ?: return@map selectPlugin
            val config = plugin.config ?: return@map selectPlugin
            val updatedSlots = config.slots.mapIndexed { index, slot ->
                if (index == 0) {
                    slot.copy(
                        layoutVariant = slot.layoutVariant?.copy(
                            layoutVariantSchema = distributionInsideOverlayVariant,
                        ),
                    )
                } else {
                    slot
                }
            }
            selectPlugin.copy(plugin = plugin.copy(config = config.copy(slots = updatedSlots)))
        }
        val invalidResult = ExperienceModelMapperImpl(
            null,
            baseResponse.copy(plugins = invalidPlugins),
            DataBindingImpl(),
        ).transformResponse()
        assertTrue(invalidResult.isFailure)
        assertTrue(invalidResult.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `transformResponse preserves primary and sibling plugins when primary has nested Overlay`() {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val primaryPlugin = requireNotNull(baseResponse.plugins?.first())
        val nestedOverlay = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[{"type":"BasicText","node":{"value":"Primary"}},{"type":"Overlay","node":{"allowBackdropToClose":true,"children":[{"type":"BasicText","node":{"value":"Nested"}}]}}]} }""",
        )
        val primaryWithNested = primaryPlugin.copy(
            plugin = primaryPlugin.plugin?.copy(
                id = "primary-plugin",
                config = primaryPlugin.plugin?.config?.copy(
                    outerLayoutSchema = primaryPlugin.plugin?.config?.outerLayoutSchema?.copy(layout = nestedOverlay),
                ),
            ),
        )
        val secondaryRootSheet = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"BottomSheet","node":{"allowBackdropToClose":true,"children":[{"type":"BasicText","node":{"value":"Secondary"}}]}}""",
        )
        val secondaryPlugin = primaryPlugin.copy(
            plugin = primaryPlugin.plugin?.copy(
                id = "secondary-plugin",
                config = primaryPlugin.plugin?.config?.copy(
                    outerLayoutSchema = primaryPlugin.plugin?.config?.outerLayoutSchema?.copy(
                        layout = secondaryRootSheet,
                    ),
                ),
            ),
        )

        val result = ExperienceModelMapperImpl(
            null,
            baseResponse.copy(plugins = listOf(primaryWithNested, secondaryPlugin)),
            DataBindingImpl(),
        ).transformResponse()

        assertTrue(result.isSuccess)
        val plugins = result.getOrThrow().plugins
        assertEquals(2, plugins.size)
        assertEquals("primary-plugin", plugins[0].id)
        assertEquals("secondary-plugin", plugins[1].id)
        val outerOverlay = plugins[0].outerLayoutSchema as LayoutSchemaUiModel.OverlayUiModel
        assertEquals(2, outerOverlay.child.children.size)
        assertTrue(outerOverlay.child.children[0] is LayoutSchemaUiModel.BasicTextUiModel)
        assertTrue(outerOverlay.child.children[1] is LayoutSchemaUiModel.ColumnUiModel)
        val secondaryOuterSheet = plugins[1].outerLayoutSchema as LayoutSchemaUiModel.BottomSheetUiModel
        assertEquals(1, secondaryOuterSheet.child.children.size)
        assertTrue(secondaryOuterSheet.child.children.single() is LayoutSchemaUiModel.BasicTextUiModel)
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

    @Test
    fun `transformResponse reuses sibling CatalogStackedCollection templates within composition budget`() {
        val catalogItems = List(25) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val titleText = LayoutSchemaModel.BasicText(BasicTextModel(value = "%^DATA.catalogItem.title^%"))
        val sharedStack = LayoutSchemaModel.CatalogStackedCollection(
            CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(
                        styles = null,
                        children = listOf(titleText),
                    ),
                ),
            ),
        )
        val rootColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = listOf(sharedStack, sharedStack),
            ),
        )

        val response = responseWithFirstSlot(schema = rootColumn, catalogItems = catalogItems)
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()
        val root = mapped.plugins.first().slots.first().layoutVariant?.layoutVariantSchema
            as LayoutSchemaUiModel.ColumnUiModel

        assertSame(root.children[0], root.children[1])
        val sharedInner = root.children[0] as LayoutSchemaUiModel.CatalogStackedCollectionUiModel
        assertEquals(MAX_STACKED_CATALOG_ITEMS, sharedInner.children.size)
        val firstInnerColumn = sharedInner.children[0] as LayoutSchemaUiModel.ColumnUiModel
        val lastInnerColumn = sharedInner.children[MAX_STACKED_CATALOG_ITEMS - 1] as LayoutSchemaUiModel.ColumnUiModel
        assertEquals(
            BindData.Value("Item 0"),
            (firstInnerColumn.children.single() as LayoutSchemaUiModel.BasicTextUiModel).value,
        )
        assertEquals(
            BindData.Value("Item ${MAX_STACKED_CATALOG_ITEMS - 1}"),
            (lastInnerColumn.children.single() as LayoutSchemaUiModel.BasicTextUiModel).value,
        )
    }

    @Test
    fun `transformResponse rejects nested catalog collections inside collection templates`() {
        val catalogItems = List(3) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val titleText = LayoutSchemaModel.BasicText(BasicTextModel(value = "%^DATA.catalogItem.title^%"))
        val innerStacked = LayoutSchemaModel.CatalogStackedCollection(
            CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(
                        styles = null,
                        children = listOf(titleText),
                    ),
                ),
            ),
        )
        val innerCombined = LayoutSchemaModel.CatalogCombinedCollection(
            CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(
                        styles = null,
                        children = listOf(titleText),
                    ),
                ),
            ),
        )
        val wrappedInnerCombined = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"When","node":{"predicates":[""" +
                """{"type":"DarkMode","predicate":{"condition":"is","value":true}}],""" +
                """"children":[{"type":"CatalogCombinedCollection","node":""" +
                """{"template":{"type":"Column","node":{"children":[]}}}}]}}""",
        )

        val cases = listOf(
            LayoutSchemaModel.CatalogStackedCollection(
                CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                    styles = null,
                    template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                        ColumnModel<LayoutSchemaModel, WhenPredicate>(
                            styles = null,
                            children = listOf(innerStacked),
                        ),
                    ),
                ),
            ),
            LayoutSchemaModel.CatalogCombinedCollection(
                CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                    styles = null,
                    template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                        ColumnModel<LayoutSchemaModel, WhenPredicate>(
                            styles = null,
                            children = listOf(innerCombined),
                        ),
                    ),
                ),
            ),
            LayoutSchemaModel.CatalogStackedCollection(
                CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                    styles = null,
                    template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                        ColumnModel<LayoutSchemaModel, WhenPredicate>(
                            styles = null,
                            children = listOf(innerCombined),
                        ),
                    ),
                ),
            ),
            LayoutSchemaModel.CatalogCombinedCollection(
                CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                    styles = null,
                    template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                        ColumnModel<LayoutSchemaModel, WhenPredicate>(
                            styles = null,
                            children = listOf(innerStacked),
                        ),
                    ),
                ),
            ),
            LayoutSchemaModel.CatalogCombinedCollection(
                CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                    styles = null,
                    template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                        ColumnModel<LayoutSchemaModel, WhenPredicate>(
                            styles = null,
                            children = listOf(wrappedInnerCombined),
                        ),
                    ),
                ),
            ),
        )

        cases.forEach { schema ->
            val response = responseWithFirstSlot(schema = schema, catalogItems = catalogItems)
            val result = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse()
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            assertTrue(result.exceptionOrNull()?.message?.contains("Nested catalog collections") == true)
        }
    }

    @Test
    fun `transformResponse rejects nested catalog collection even when same node was cached at top level`() {
        val catalogItems = List(3) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val titleText = LayoutSchemaModel.BasicText(BasicTextModel(value = "%^DATA.catalogItem.title^%"))
        val sharedCombined = LayoutSchemaModel.CatalogCombinedCollection(
            CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(
                        styles = null,
                        children = listOf(titleText),
                    ),
                ),
            ),
        )
        val outerCombined = LayoutSchemaModel.CatalogCombinedCollection(
            CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(
                        styles = null,
                        children = listOf(sharedCombined),
                    ),
                ),
            ),
        )
        val rootColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = listOf(sharedCombined, outerCombined),
            ),
        )

        val response = responseWithFirstSlot(schema = rootColumn, catalogItems = catalogItems)
        val result = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(result.exceptionOrNull()?.message?.contains("Nested catalog collections") == true)
    }

    @Test
    fun `transformResponse preserves sequential dropdown indices across CatalogStackedCollection items`() {
        val catalogItems = List(3) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val dropdown = json.decodeFromString<LayoutSchemaModel>("""{"type":"CatalogDropdown","node":{}}""")
        val stacked = LayoutSchemaModel.CatalogStackedCollection(
            CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(
                        styles = null,
                        children = listOf(dropdown),
                    ),
                ),
            ),
        )

        val response = responseWithFirstSlot(schema = stacked, catalogItems = catalogItems)
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()
        val root = mapped.plugins.first().slots.first().layoutVariant?.layoutVariantSchema
            as LayoutSchemaUiModel.CatalogStackedCollectionUiModel

        val indices = root.children.map { child ->
            val column = child as LayoutSchemaUiModel.ColumnUiModel
            (column.children.single() as LayoutSchemaUiModel.CatalogDropdownUiModel).attributeIndex
        }
        assertEquals(listOf(0, 1, 2), indices)
    }

    @Test
    fun `transformResponse reuses sibling CatalogCombinedCollection templates without truncating items`() {
        val catalogItems = List(25) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val titleText = LayoutSchemaModel.BasicText(BasicTextModel(value = "%^DATA.catalogItem.title^%"))
        val sharedCombined = LayoutSchemaModel.CatalogCombinedCollection(
            CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(
                        styles = null,
                        children = listOf(titleText),
                    ),
                ),
            ),
        )
        val rootColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = listOf(sharedCombined, sharedCombined),
            ),
        )

        val response = responseWithFirstSlot(schema = rootColumn, catalogItems = catalogItems)
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()
        val root = mapped.plugins.first().slots.first().layoutVariant?.layoutVariantSchema
            as LayoutSchemaUiModel.ColumnUiModel

        assertSame(root.children[0], root.children[1])
        val combined = root.children[0] as LayoutSchemaUiModel.CatalogCombinedCollectionUiModel
        assertEquals((0 until 25).toSet(), combined.childrenByCatalogItem.keys)
        listOf(0, 12, 24).forEach { variantIndex ->
            val leafColumn = combined.childrenByCatalogItem[variantIndex]?.single()
                as LayoutSchemaUiModel.ColumnUiModel
            assertEquals(
                BindData.Value("Item $variantIndex"),
                (leafColumn.children.single() as LayoutSchemaUiModel.BasicTextUiModel).value,
            )
        }
    }

    @Test
    fun `transformResponse caps CatalogCombinedCollection expansion at maximum combined items`() {
        val catalogItems = List(MAX_COMBINED_CATALOG_ITEMS + 50) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val titleText = LayoutSchemaModel.BasicText(BasicTextModel(value = "%^DATA.catalogItem.title^%"))
        val combined = LayoutSchemaModel.CatalogCombinedCollection(
            CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(
                        styles = null,
                        children = listOf(titleText),
                    ),
                ),
            ),
        )

        val response = responseWithFirstSlot(schema = combined, catalogItems = catalogItems)
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()
        val slot = mapped.plugins.first().slots.first()

        assertEquals(MAX_COMBINED_CATALOG_ITEMS + 50, slot.offer?.catalogItems?.size)
        val mappedCombined = slot.layoutVariant?.layoutVariantSchema
            as LayoutSchemaUiModel.CatalogCombinedCollectionUiModel
        assertEquals((0 until MAX_COMBINED_CATALOG_ITEMS).toSet(), mappedCombined.childrenByCatalogItem.keys)
        listOf(0, MAX_COMBINED_CATALOG_ITEMS - 1).forEach { variantIndex ->
            val leafColumn = mappedCombined.childrenByCatalogItem[variantIndex]?.single()
                as LayoutSchemaUiModel.ColumnUiModel
            assertEquals(
                BindData.Value("Item $variantIndex"),
                (leafColumn.children.single() as LayoutSchemaUiModel.BasicTextUiModel).value,
            )
        }
    }

    @Test
    fun `transformResponse bounds CatalogDropdown catalog items when layout contains CatalogCombinedCollection`() {
        val totalItems = MAX_COMBINED_CATALOG_ITEMS + 3
        val catalogItems = List(totalItems) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val group = SelectCatalogItemGroup(
            groupId = "group-oversized",
            catalogItemIds = List(totalItems) { "item-$it" },
            attributes = listOf(
                SelectCatalogItemGroupAttribute(
                    attributeId = "size",
                    label = "Select size",
                    options = listOf(
                        SelectCatalogItemGroupOption(label = "First", catalogItemIds = listOf("item-0")),
                        SelectCatalogItemGroupOption(
                            label = "Last mapped",
                            catalogItemIds = listOf("item-${MAX_COMBINED_CATALOG_ITEMS - 1}"),
                        ),
                        SelectCatalogItemGroupOption(
                            label = "Beyond cap",
                            catalogItemIds = listOf("item-$MAX_COMBINED_CATALOG_ITEMS"),
                        ),
                    ),
                ),
            ),
        )
        val dropdown = LayoutSchemaModel.CatalogDropdown(
            CatalogDropdownModel<WhenPredicate>(
                placeholderValue = "Select an option",
                unavailableValue = "Unavailable",
                styles = null,
                a11yLabel = "Select size",
            ),
        )
        val combined = LayoutSchemaModel.CatalogCombinedCollection(
            CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
                ),
            ),
        )
        val rootColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = listOf(dropdown, combined),
            ),
        )

        val response = responseWithFirstSlot(
            schema = rootColumn,
            catalogItems = catalogItems,
            catalogItemGroup = group,
        )
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()
        val slot = mapped.plugins.first().slots.first()

        assertEquals(totalItems, slot.offer?.catalogItems?.size)
        val mappedColumn = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val mappedDropdown = mappedColumn.children[0] as LayoutSchemaUiModel.CatalogDropdownUiModel
        val mappedCombined = mappedColumn.children[1] as LayoutSchemaUiModel.CatalogCombinedCollectionUiModel
        assertEquals(MAX_COMBINED_CATALOG_ITEMS, mappedDropdown.catalogItems.size)
        assertEquals(
            List(MAX_COMBINED_CATALOG_ITEMS) { "item-$it" },
            mappedDropdown.catalogItemGroup?.catalogItemIds,
        )
        assertEquals((0 until MAX_COMBINED_CATALOG_ITEMS).toSet(), mappedCombined.childrenByCatalogItem.keys)
    }

    @Test
    fun `transformResponse keeps full CatalogDropdown catalog items when layout has no CatalogCombinedCollection`() {
        val totalItems = MAX_COMBINED_CATALOG_ITEMS + 3
        val catalogItems = List(totalItems) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val group = SelectCatalogItemGroup(
            groupId = "group-standalone",
            catalogItemIds = List(totalItems) { "item-$it" },
            attributes = listOf(
                SelectCatalogItemGroupAttribute(
                    attributeId = "size",
                    label = "Select size",
                    options = listOf(
                        SelectCatalogItemGroupOption(
                            label = "Beyond cap",
                            catalogItemIds = listOf("item-$MAX_COMBINED_CATALOG_ITEMS"),
                        ),
                    ),
                ),
            ),
        )
        val dropdown = LayoutSchemaModel.CatalogDropdown(
            CatalogDropdownModel<WhenPredicate>(
                placeholderValue = "Select an option",
                unavailableValue = "Unavailable",
                styles = null,
                a11yLabel = "Select size",
            ),
        )

        val response = responseWithFirstSlot(
            schema = dropdown,
            catalogItems = catalogItems,
            catalogItemGroup = group,
        )
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()
        val slot = mapped.plugins.first().slots.first()

        val mappedDropdown = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.CatalogDropdownUiModel
        assertEquals(totalItems, mappedDropdown.catalogItems.size)
        assertEquals(totalItems, mappedDropdown.catalogItemGroup?.catalogItemIds?.size)
        assertTrue(mappedDropdown.catalogItemGroup?.catalogItemIds?.contains("item-$MAX_COMBINED_CATALOG_ITEMS") == true)
    }

    @Test
    fun `transformResponse enforces nesting depth limit during combined collection discovery`() {
        val catalogItems = List(MAX_COMBINED_CATALOG_ITEMS + 2) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val probeValue = "%^DATA.catalogItem.title^%-discovery-depth-probe"
        var probeBindCalls = 0
        val delegate = DataBindingImpl()
        val countingBinding = object : DataBinding {
            override fun bindValue(
                value: String,
                contextKey: String?,
                offerModel: OfferModel?,
                itemIndex: Int,
            ): BindData {
                if (value == probeValue) {
                    probeBindCalls++
                }
                return delegate.bindValue(value, contextKey, offerModel, itemIndex)
            }
        }
        var deepNode: LayoutSchemaModel = LayoutSchemaModel.BasicText(BasicTextModel(value = "Leaf"))
        repeat(260) {
            deepNode = LayoutSchemaModel.Column(
                ColumnModel<LayoutSchemaModel, WhenPredicate>(
                    styles = null,
                    children = listOf(deepNode),
                ),
            )
        }
        val rootColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = listOf(
                    LayoutSchemaModel.BasicText(BasicTextModel(value = probeValue)),
                    deepNode,
                ),
            ),
        )

        val response = responseWithFirstSlot(schema = rootColumn, catalogItems = catalogItems)
        val result = ExperienceModelMapperImpl(null, response, countingBinding).transformResponse()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(result.exceptionOrNull()?.message?.contains("nesting depth") == true)
        assertEquals(0, probeBindCalls)
    }

    @Test
    fun `transformResponse rejects sibling CatalogCombinedCollections exceeding aggregate budget`() {
        val catalogItems = List(MAX_COMBINED_CATALOG_ITEMS) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val sharedCombined = LayoutSchemaModel.CatalogCombinedCollection(
            CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
                ),
            ),
        )
        val rootColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = List(40) { sharedCombined },
            ),
        )

        val response = responseWithFirstSlot(schema = rootColumn, catalogItems = catalogItems)
        val result = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(result.exceptionOrNull()?.message?.contains("composition budget") == true)
    }

    @Test
    fun `transformResponse rejects distinct CatalogCombinedCollections before expanding past budget`() {
        val catalogItems = List(MAX_COMBINED_CATALOG_ITEMS) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val probeValue = "%^DATA.catalogItem.title^%-budget-probe"
        val titleText = LayoutSchemaModel.BasicText(BasicTextModel(value = probeValue))
        val rootColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = List(40) {
                    LayoutSchemaModel.CatalogCombinedCollection(
                        CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                            styles = null,
                            template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                                ColumnModel<LayoutSchemaModel, WhenPredicate>(
                                    styles = null,
                                    children = listOf(titleText),
                                ),
                            ),
                        ),
                    )
                },
            ),
        )
        var bindCalls = 0
        val delegate = DataBindingImpl()
        val countingBinding = object : DataBinding {
            override fun bindValue(
                value: String,
                contextKey: String?,
                offerModel: OfferModel?,
                itemIndex: Int,
            ): BindData {
                if (value == probeValue) {
                    bindCalls++
                }
                return delegate.bindValue(value, contextKey, offerModel, itemIndex)
            }
        }

        val response = responseWithFirstSlot(schema = rootColumn, catalogItems = catalogItems)
        val result = ExperienceModelMapperImpl(null, response, countingBinding).transformResponse()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(result.exceptionOrNull()?.message?.contains("composition budget") == true)
        assertEquals(39 * MAX_COMBINED_CATALOG_ITEMS, bindCalls)
    }

    @Test
    fun `transformResponse rejects sibling CatalogStackedCollections exceeding aggregate budget`() {
        val catalogItems = List(25) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val singleStack = LayoutSchemaModel.CatalogStackedCollection(
            CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
                ),
            ),
        )
        val rootColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = List(251) { singleStack },
            ),
        )

        val response = responseWithFirstSlot(schema = rootColumn, catalogItems = catalogItems)
        val result = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(result.exceptionOrNull()?.message?.contains("composition budget") == true)
    }

    @Test
    fun `transformResponse keeps valid first plugin when a later plugin exceeds stacked budget`() {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val catalogItems = List(25) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val singleStack = LayoutSchemaModel.CatalogStackedCollection(
            CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
                ),
            ),
        )
        val excessive = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = List(251) { singleStack },
            ),
        )
        val firstPlugin = baseResponse.plugins!!.first()
        val secondPlugin = firstPlugin.copy(
            plugin = firstPlugin.plugin!!.copy(
                id = "second-plugin",
                config = firstPlugin.plugin!!.config!!.copy(
                    slots = firstPlugin.plugin!!.config!!.slots.mapIndexed { index, slot ->
                        if (index == 0) {
                            slot.copy(
                                offer = slot.offer?.copy(catalogItems = catalogItems),
                                layoutVariant = slot.layoutVariant?.copy(layoutVariantSchema = excessive),
                            )
                        } else {
                            slot
                        }
                    },
                ),
            ),
        )
        val multiPluginResponse = baseResponse.copy(plugins = listOf(firstPlugin, secondPlugin))

        val mapped = ExperienceModelMapperImpl(null, multiPluginResponse, DataBindingImpl())
            .transformResponse()
            .getOrThrow()

        assertEquals(1, mapped.plugins.size)
        assertEquals(firstPlugin.plugin!!.id, mapped.plugins.first().id)
    }

    @Test
    fun `transformResponse fails when first plugin exceeds stacked budget even if a later plugin is valid`() {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val catalogItems = List(25) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val singleStack = LayoutSchemaModel.CatalogStackedCollection(
            CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
                ),
            ),
        )
        val excessive = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = List(251) { singleStack },
            ),
        )
        val validPlugin = baseResponse.plugins!!.first()
        val failingFirstPlugin = validPlugin.copy(
            plugin = validPlugin.plugin!!.copy(
                id = "first-failing-plugin",
                config = validPlugin.plugin!!.config!!.copy(
                    slots = validPlugin.plugin!!.config!!.slots.mapIndexed { index, slot ->
                        if (index == 0) {
                            slot.copy(
                                offer = slot.offer?.copy(catalogItems = catalogItems),
                                layoutVariant = slot.layoutVariant?.copy(layoutVariantSchema = excessive),
                            )
                        } else {
                            slot
                        }
                    },
                ),
            ),
        )
        val multiPluginResponse = baseResponse.copy(plugins = listOf(failingFirstPlugin, validPlugin))

        val result = ExperienceModelMapperImpl(null, multiPluginResponse, DataBindingImpl()).transformResponse()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `transformResponse rejects layouts exceeding maximum nesting depth`() {
        var current: LayoutSchemaModel = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
        )
        repeat(300) {
            current = LayoutSchemaModel.Column(
                ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = listOf(current)),
            )
        }

        val response = responseWithFirstSlot(schema = current, catalogItems = emptyList())
        val result = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `transformResponse enforces nesting depth limit when reusing a cached collection deeper in the tree`() {
        val catalogItems = listOf(
            SelectCatalogItem(catalogItemId = "item-0", title = "Item 0"),
        )
        val titleText = LayoutSchemaModel.BasicText(BasicTextModel(value = "%^DATA.catalogItem.title^%"))
        val sharedCollection = LayoutSchemaModel.CatalogCombinedCollection(
            CatalogCombinedCollectionModel<CatalogCombinedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogCombinedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(
                        styles = null,
                        children = listOf(titleText),
                    ),
                ),
            ),
        )

        val atLimitResponse = responseWithFirstSlot(
            schema = schemaWithCachedCollectionReusedAtDepth(sharedCollection, wrapperColumns = 253),
            catalogItems = catalogItems,
        )
        val atLimitResult = ExperienceModelMapperImpl(null, atLimitResponse, DataBindingImpl()).transformResponse()
        assertTrue(atLimitResult.isSuccess)

        val overLimitResponse = responseWithFirstSlot(
            schema = schemaWithCachedCollectionReusedAtDepth(sharedCollection, wrapperColumns = 254),
            catalogItems = catalogItems,
        )
        val overLimitResult = ExperienceModelMapperImpl(null, overLimitResponse, DataBindingImpl()).transformResponse()
        assertTrue(overLimitResult.isFailure)
        assertTrue(overLimitResult.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `transformResponse allows OneByOne sequential slots whose combined stacked cost exceeds single-slot budget`() {
        val catalogItems = List(20) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val singleStack = LayoutSchemaModel.CatalogStackedCollection(
            CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
                ),
            ),
        )
        val slotStacks = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = List(21) { singleStack }),
        )
        val oneByOneOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}""",
        )

        val response = responseWithMultiSlots(
            outerLayout = oneByOneOuter,
            slotCount = 13,
            slotSchema = slotStacks,
            catalogItems = catalogItems,
        )
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()

        assertEquals(13, mapped.plugins.first().slots.size)
    }

    @Test
    fun `transformResponse allows GroupedDistribution with viewableItems 1 and thirteen stacked slots`() {
        val catalogItems = List(20) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val singleStack = LayoutSchemaModel.CatalogStackedCollection(
            CatalogStackedCollectionModel<CatalogStackedCollectionLayoutSchemaTemplateNode, WhenPredicate>(
                styles = null,
                template = CatalogStackedCollectionLayoutSchemaTemplateNode.Column(
                    ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
                ),
            ),
        )
        val slotStacks = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = List(21) { singleStack }),
        )
        val groupedSingleOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"GroupedDistribution","node":{"viewableItems":[1],""" +
                """"transition":{"type":"FadeInOut","settings":{"duration":0}}}}""",
        )

        val response = responseWithMultiSlots(
            outerLayout = groupedSingleOuter,
            slotCount = 13,
            slotSchema = slotStacks,
            catalogItems = catalogItems,
        )
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()

        assertEquals(13, mapped.plugins.first().slots.size)
    }

    @Test
    fun `transformResponse allows six theme and breakpoint When branches with stacked collections within budget`() {
        val catalogItems = List(20) { index ->
            SelectCatalogItem(catalogItemId = "item-$index", title = "Item $index")
        }
        val branchJson = listOf("small", "medium", "large").flatMap { bp ->
            listOf(true, false).map { dark ->
                """{"type":"When","node":{"predicates":[""" +
                    """{"type":"DarkMode","predicate":{"condition":"is","value":$dark}},""" +
                    """{"type":"Breakpoint","predicate":{"condition":"is","value":"$bp"}}],""" +
                    """"children":[{"type":"CatalogStackedCollection","node":""" +
                    """{"template":{"type":"Column","node":{"children":[]}}}}]}}"""
            }
        }
        val branches = branchJson.map { json.decodeFromString<LayoutSchemaModel>(it) }
        val rootColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = branches),
        )

        val response = responseWithFirstSlot(schema = rootColumn, catalogItems = catalogItems)
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()

        assertEquals(1, mapped.plugins.size)
    }

    @Test
    fun `transformResponse caps plugin slots at MAX_SLOTS_PER_PLUGIN`() {
        val emptyColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
        )
        val oneByOneOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}""",
        )

        val response = responseWithMultiSlots(
            outerLayout = oneByOneOuter,
            slotCount = MAX_SLOTS_PER_PLUGIN + 15,
            slotSchema = emptyColumn,
            catalogItems = emptyList(),
        )
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()
        val slots = mapped.plugins.first().slots

        assertEquals(MAX_SLOTS_PER_PLUGIN, slots.size)
        assertEquals("slot-0", slots.first().instanceGuid)
        assertEquals("slot-${MAX_SLOTS_PER_PLUGIN - 1}", slots.last().instanceGuid)
    }

    @Test
    fun `transformResponse keeps all slots when count equals MAX_SLOTS_PER_PLUGIN`() {
        val emptyColumn = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(styles = null, children = emptyList()),
        )
        val oneByOneOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}""",
        )

        val response = responseWithMultiSlots(
            outerLayout = oneByOneOuter,
            slotCount = MAX_SLOTS_PER_PLUGIN,
            slotSchema = emptyColumn,
            catalogItems = emptyList(),
        )
        val mapped = ExperienceModelMapperImpl(null, response, DataBindingImpl()).transformResponse().getOrThrow()

        assertEquals(MAX_SLOTS_PER_PLUGIN, mapped.plugins.first().slots.size)
    }

    private fun responseWithMultiSlots(
        outerLayout: LayoutSchemaModel,
        slotCount: Int,
        slotSchema: LayoutSchemaModel,
        catalogItems: List<SelectCatalogItem>,
    ): SelectResponse {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
            val plugin = selectPlugin.plugin ?: return@map selectPlugin
            val config = plugin.config ?: return@map selectPlugin
            val templateSlot = config.slots.first()
            val updatedSlots = List(slotCount) { index ->
                templateSlot.copy(
                    instanceGuid = "slot-$index",
                    offer = templateSlot.offer?.copy(catalogItems = catalogItems),
                    layoutVariant = templateSlot.layoutVariant?.copy(layoutVariantSchema = slotSchema),
                )
            }
            selectPlugin.copy(
                plugin = plugin.copy(
                    config = config.copy(
                        outerLayoutSchema = config.outerLayoutSchema?.copy(layout = outerLayout),
                        slots = updatedSlots,
                    ),
                ),
            )
        }
        return baseResponse.copy(plugins = updatedPlugins)
    }

    private fun schemaWithCachedCollectionReusedAtDepth(
        sharedCollection: LayoutSchemaModel,
        wrapperColumns: Int,
    ): LayoutSchemaModel {
        var deep: LayoutSchemaModel = sharedCollection
        repeat(wrapperColumns) {
            deep = LayoutSchemaModel.Column(
                ColumnModel<LayoutSchemaModel, WhenPredicate>(
                    styles = null,
                    children = listOf(deep),
                ),
            )
        }
        return LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = listOf(sharedCollection, deep),
            ),
        )
    }

    private fun responseWithFirstSlot(
        schema: LayoutSchemaModel,
        catalogItems: List<SelectCatalogItem>,
        catalogItemGroup: SelectCatalogItemGroup? = null,
    ): SelectResponse {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
            val plugin = selectPlugin.plugin ?: return@map selectPlugin
            val config = plugin.config ?: return@map selectPlugin
            val updatedSlots = config.slots.mapIndexed { index, slot ->
                if (index == 0) {
                    slot.copy(
                        offer = slot.offer?.copy(
                            catalogItems = catalogItems,
                            catalogItemGroup = catalogItemGroup ?: slot.offer.catalogItemGroup,
                        ),
                        layoutVariant = slot.layoutVariant?.copy(layoutVariantSchema = schema),
                    )
                } else {
                    slot
                }
            }
            selectPlugin.copy(plugin = plugin.copy(config = config.copy(slots = updatedSlots)))
        }
        return baseResponse.copy(plugins = updatedPlugins)
    }
}
