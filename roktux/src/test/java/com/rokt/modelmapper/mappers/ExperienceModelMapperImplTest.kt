package com.rokt.modelmapper.mappers

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.TestJsonLoader
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.model.txn.SelectCatalogItem
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.utils.MAX_STACKED_CATALOG_ITEMS
import com.rokt.network.model.BasicTextModel
import com.rokt.network.model.CatalogCombinedCollectionLayoutSchemaTemplateNode
import com.rokt.network.model.CatalogCombinedCollectionModel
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
    ): SelectResponse {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        val baseResponse = json.decodeFromString<SelectResponse>(experienceResponse)
        val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
            val plugin = selectPlugin.plugin ?: return@map selectPlugin
            val config = plugin.config ?: return@map selectPlugin
            val updatedSlots = config.slots.mapIndexed { index, slot ->
                if (index == 0) {
                    slot.copy(
                        offer = slot.offer?.copy(catalogItems = catalogItems),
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
