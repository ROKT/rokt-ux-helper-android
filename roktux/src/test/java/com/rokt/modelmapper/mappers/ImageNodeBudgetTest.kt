package com.rokt.modelmapper.mappers

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.TestJsonLoader
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.model.txn.SelectOffer
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.network.model.ColumnModel
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.WhenPredicate
import com.rokt.roktux.logging.LogHandler
import com.rokt.roktux.logging.RoktUXLogLevel
import com.rokt.roktux.logging.RoktUXLogger
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageNodeBudgetTest {

    private val json = Json {
        ignoreUnknownKeys = true
    }

    @Test
    fun `budget enforces limit and reports remaining capacity`() {
        val budget = ImageNodeBudget(limit = 2)

        assertEquals(2, budget.remaining)
        assertTrue(budget.tryAcquire())
        assertTrue(budget.tryAcquire())
        assertFalse(budget.tryAcquire())
        assertEquals(2, budget.used)
        assertEquals(0, budget.remaining)
    }

    @Test
    fun `budget logs one warning per layout when image nodes are omitted`() {
        val previousLevel = RoktUXLogger.logLevel
        val previousHandler = RoktUXLogger.handler
        val captured = mutableListOf<Pair<RoktUXLogLevel, String>>()
        try {
            RoktUXLogger.logLevel = RoktUXLogLevel.WARNING
            RoktUXLogger.handler = LogHandler { level, _, message, _ ->
                captured.add(level to message)
            }

            val budget = ImageNodeBudget(limit = 2)
            assertTrue(budget.tryAcquire())
            assertTrue(budget.tryAcquire())
            assertFalse(budget.tryAcquire())
            assertFalse(budget.tryAcquire())
            val forked = budget.fork()
            assertFalse(forked.tryAcquire())

            assertEquals(1, captured.size)
            assertEquals(RoktUXLogLevel.WARNING, captured.single().first)
            assertTrue(captured.single().second.contains("2"))

            val nextLayoutBudget = ImageNodeBudget(limit = 1)
            assertTrue(nextLayoutBudget.tryAcquire())
            assertFalse(nextLayoutBudget.tryAcquire())
            assertEquals(2, captured.size)
        } finally {
            RoktUXLogger.logLevel = previousLevel
            RoktUXLogger.handler = previousHandler
        }
    }

    @Test
    fun `image-only CloseButton retains its dismiss image after layout budget is exhausted`() {
        val baseResponse = loadBaseResponse()
        val contentImages = List(MAX_IMAGE_NODES_PER_LAYOUT + 5) { index ->
            staticImageJson("https://example.com/content-$index.png")
        }
        val closeButtonStyles = """{"elements":{"own":[{"default":{}}]}}"""
        val closeButtonJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeButtonStyles,"children":[${staticImageJson("https://example.com/close.png")}]}}"""
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((contentImages + closeButtonJson).joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val layoutVariant = experience.plugins.first().slots.first().layoutVariant
        val column = layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val mappedContentImages = column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()
        val closeButton = column.children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()

        assertEquals(MAX_IMAGE_NODES_PER_LAYOUT, mappedContentImages.size)
        assertEquals(1, closeButton.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size)

        val exhausted = ImageNodeBudget(limit = 0)
        val closeBudget = exhausted.forkForCloseButton()
        repeat(MAX_CLOSE_BUTTON_IMAGE_NODES_PER_LAYOUT) { assertTrue(closeBudget.tryAcquire()) }
        assertFalse(closeBudget.tryAcquire())

        val breakpointRoot = ImageNodeBudget(limit = 0)
        repeat(3) {
            val branchClose = breakpointRoot.fork().forkForCloseButton()
            assertTrue(branchClose.tryAcquire())
        }
    }

    @Test
    fun `sibling When branches bound CloseButton reserve per simultaneously visible layout`() {
        val baseResponse = loadBaseResponse()
        val contentImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/content-$index.png")
        }
        val closeButtonStyles = """{"elements":{"own":[{"default":{}}]}}"""
        val sameBreakpointWhens = List(6) { index ->
            val closeImages = listOf(
                staticImageJson("https://example.com/close-$index-a.png"),
                staticImageJson("https://example.com/close-$index-b.png"),
            ).joinToString(",")
            val closeButtonJson =
                """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeButtonStyles,"children":[$closeImages]}}"""
            breakpointWhenJson(condition = "is", breakpoint = "mobile", childrenJson = closeButtonJson)
        }
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((contentImages + sameBreakpointWhens).joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val mappedContentImages = column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()
        val mappedCloseImages = column.children
            .filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
            .flatMap { it.children }
            .filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>()
            .sumOf { it.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }

        assertEquals(MAX_IMAGE_NODES_PER_LAYOUT, mappedContentImages.size)
        assertEquals(MAX_CLOSE_BUTTON_IMAGE_NODES_PER_LAYOUT, mappedCloseImages)

        val exclusiveBreakpointWhens = listOf("mobile", "tablet", "desktop").map { breakpoint ->
            val closeButtonJson =
                """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeButtonStyles,"children":[${staticImageJson("https://example.com/close-$breakpoint.png")}]}}"""
            breakpointWhenJson(condition = "is", breakpoint = breakpoint, childrenJson = closeButtonJson)
        }
        val exclusiveSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((contentImages + exclusiveBreakpointWhens).joinToString(",")),
        )
        val exclusiveExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, exclusiveSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val exclusiveColumn = exclusiveExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val perBranchCloseCounts = exclusiveColumn.children
            .filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
            .map { whenNode ->
                whenNode.children
                    .filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>()
                    .sumOf { it.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }
            }

        assertEquals(listOf(1, 1, 1), perBranchCloseCounts)
    }

    @Test
    fun `forked budgets allow mutually exclusive branches without starving siblings`() {
        val parent = ImageNodeBudget(limit = 5)
        assertTrue(parent.tryAcquire())

        val branchA = parent.fork()
        val branchB = parent.fork()

        repeat(3) { assertTrue(branchA.tryAcquire()) }
        repeat(4) { assertTrue(branchB.tryAcquire()) }
        assertFalse(branchB.tryAcquire())

        parent.consume(maxOf(branchA.used, branchB.used))
        assertEquals(5, parent.used)
        assertFalse(parent.tryAcquire())
    }

    @Test
    fun `scrollable column with excessive static images is capped per layout`() {
        val baseResponse = loadBaseResponse()
        val schema = scrollableColumnWithStaticImages(count = MAX_IMAGE_NODES_PER_LAYOUT + 18)
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val layoutVariant = experience.plugins.first().slots.first().layoutVariant
        val column = layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val mappedImages = column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()

        assertEquals(MAX_IMAGE_NODES_PER_LAYOUT, mappedImages.size)
    }

    @Test
    fun `multi-offer response grants each offer slot its own image budget`() {
        val baseResponse = loadBaseResponse()
        val perOfferImages = MAX_IMAGE_NODES_PER_LAYOUT - 4
        val offerSchema = scrollableColumnWithStaticImages(count = perOfferImages)
        val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
            val plugin = selectPlugin.plugin ?: return@map selectPlugin
            val config = plugin.config ?: return@map selectPlugin
            val firstSlot = config.slots.first()
            val updatedVariant = firstSlot.layoutVariant?.copy(layoutVariantSchema = offerSchema)
            val slotOne = firstSlot.copy(layoutVariant = updatedVariant)
            val slotTwo = firstSlot.copy(layoutVariant = updatedVariant)
            selectPlugin.copy(plugin = plugin.copy(config = config.copy(slots = listOf(slotOne, slotTwo))))
        }
        val response = baseResponse.copy(plugins = updatedPlugins)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val slots = experience.plugins.first().slots

        assertEquals(2, slots.size)
        slots.forEach { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            val mappedImages = column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()
            assertEquals(perOfferImages, mappedImages.size)
        }
    }

    @Test
    fun `blank static image urls do not consume image node budget`() {
        val baseResponse = loadBaseResponse()
        val blankImageStyles = """{"elements":{"own":[{"default":{}}]}}"""
        val blankImages = List(5) {
            """{"type":"StaticImage","node":{"url":{"light":"","dark":""},"styles":$blankImageStyles}}"""
        }
        val validImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/valid-$index.png")
        }
        val childrenJson = (blankImages + validImages).joinToString(",")
        val schema = json.decodeFromString<LayoutSchemaModel>(scrollableColumnJson(childrenJson))
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val layoutVariant = experience.plugins.first().slots.first().layoutVariant
        val column = layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val renderableImages = column.children
            .filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()
            .filter { it.hasRenderableUrl() }

        assertEquals(MAX_IMAGE_NODES_PER_LAYOUT, renderableImages.size)
    }

    @Test
    fun `mutually exclusive dark mode When branches do not starve each other`() {
        val baseResponse = loadBaseResponse()
        val branchSize = 20
        val trailingCount = 20
        val darkBranch = darkModeWhenJson(
            isDark = true,
            childrenJson = (0 until branchSize).joinToString(",") { index ->
                staticImageJson("https://example.com/dark-$index.png")
            },
        )
        val lightBranch = darkModeWhenJson(
            isDark = false,
            childrenJson = (0 until branchSize).joinToString(",") { index ->
                staticImageJson("https://example.com/light-$index.png")
            },
        )
        val trailing = (0 until trailingCount).joinToString(",") { index ->
            staticImageJson("https://example.com/trailing-$index.png")
        }
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson("$darkBranch,$lightBranch,$trailing"),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val whenNodes = column.children.filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
        val trailingImages = column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()

        assertEquals(2, whenNodes.size)
        assertEquals(branchSize, whenNodes[0].children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size)
        assertEquals(branchSize, whenNodes[1].children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size)
        assertEquals(MAX_IMAGE_NODES_PER_LAYOUT - branchSize, trailingImages.size)
    }

    @Test
    fun `same dark mode When branches still share the per-layout image cap`() {
        val baseResponse = loadBaseResponse()
        val branchSize = 20
        val firstDark = darkModeWhenJson(
            isDark = true,
            childrenJson = (0 until branchSize).joinToString(",") { index ->
                staticImageJson("https://example.com/dark-a-$index.png")
            },
        )
        val secondDark = darkModeWhenJson(
            isDark = true,
            childrenJson = (0 until branchSize).joinToString(",") { index ->
                staticImageJson("https://example.com/dark-b-$index.png")
            },
        )
        val schema = json.decodeFromString<LayoutSchemaModel>(scrollableColumnJson("$firstDark,$secondDark"))
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val whenNodes = column.children.filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
        val totalMapped = whenNodes.sumOf { node ->
            node.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }

        assertEquals(2, whenNodes.size)
        assertEquals(MAX_IMAGE_NODES_PER_LAYOUT, totalMapped)
    }

    private fun darkModeWhenJson(isDark: Boolean, childrenJson: String): String {
        val predicates = """[{"type":"DarkMode","predicate":{"condition":"is","value":$isDark}}]"""
        return """{"type":"When","node":{"predicates":$predicates,"children":[$childrenJson]}}"""
    }

    @Test
    fun `complementary Is and IsNot breakpoint When branches do not starve each other`() {
        val baseResponse = loadBaseResponse()
        val desktopBranch = breakpointWhenJson(
            condition = "is",
            breakpoint = "desktop",
            childrenJson = (0 until MAX_IMAGE_NODES_PER_LAYOUT).joinToString(",") { index ->
                staticImageJson("https://example.com/desktop-$index.png")
            },
        )
        val mobileBranch = breakpointWhenJson(
            condition = "is-not",
            breakpoint = "desktop",
            childrenJson = (0 until 10).joinToString(",") { index ->
                staticImageJson("https://example.com/mobile-$index.png")
            },
        )
        val schema = json.decodeFromString<LayoutSchemaModel>(scrollableColumnJson("$desktopBranch,$mobileBranch"))
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val whenNodes = column.children.filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()

        assertEquals(2, whenNodes.size)
        assertEquals(
            MAX_IMAGE_NODES_PER_LAYOUT,
            whenNodes[0].children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size,
        )
        assertEquals(10, whenNodes[1].children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size)
    }

    @Test
    fun `overlapping IsNot breakpoint pairs stay within the per-layout image cap`() {
        val baseResponse = loadBaseResponse()
        val perBranch = 20
        val isDesktop = breakpointWhenJson(
            condition = "is",
            breakpoint = "desktop",
            childrenJson = (0 until perBranch).joinToString(",") { index ->
                staticImageJson("https://example.com/is-desktop-$index.png")
            },
        )
        val isNotDesktop = breakpointWhenJson(
            condition = "is-not",
            breakpoint = "desktop",
            childrenJson = (0 until perBranch).joinToString(",") { index ->
                staticImageJson("https://example.com/not-desktop-$index.png")
            },
        )
        val isTablet = breakpointWhenJson(
            condition = "is",
            breakpoint = "tablet",
            childrenJson = (0 until perBranch).joinToString(",") { index ->
                staticImageJson("https://example.com/is-tablet-$index.png")
            },
        )
        val isNotTablet = breakpointWhenJson(
            condition = "is-not",
            breakpoint = "tablet",
            childrenJson = (0 until perBranch).joinToString(",") { index ->
                staticImageJson("https://example.com/not-tablet-$index.png")
            },
        )
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson("$isDesktop,$isNotDesktop,$isTablet,$isNotTablet"),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val whenNodes = column.children.filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
        val counts = whenNodes.map { node ->
            node.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }

        assertEquals(4, counts.size)
        assertEquals(20, counts[0])
        assertEquals(20, counts[1])
        assertEquals(12, counts[2])
        assertEquals(12, counts[3])
        // On a tablet viewport, isNotDesktop and isTablet both render simultaneously.
        assertTrue(counts[1] + counts[2] <= MAX_IMAGE_NODES_PER_LAYOUT)
        // On a mobile viewport, isNotDesktop and isNotTablet both render simultaneously.
        assertTrue(counts[1] + counts[3] <= MAX_IMAGE_NODES_PER_LAYOUT)
        // On a desktop viewport, isDesktop and isNotTablet both render simultaneously.
        assertTrue(counts[0] + counts[3] <= MAX_IMAGE_NODES_PER_LAYOUT)
    }

    @Test
    fun `hidden desktop branch does not starve tablet branch alongside non-desktop sibling`() {
        val baseResponse = loadBaseResponse()
        val isDesktop = breakpointWhenJson(
            condition = "is",
            breakpoint = "desktop",
            childrenJson = (0 until 24).joinToString(",") { index ->
                staticImageJson("https://example.com/desktop-$index.png")
            },
        )
        val isNotDesktop = breakpointWhenJson(
            condition = "is-not",
            breakpoint = "desktop",
            childrenJson = (0 until 4).joinToString(",") { index ->
                staticImageJson("https://example.com/non-desktop-$index.png")
            },
        )
        val isTablet = breakpointWhenJson(
            condition = "is",
            breakpoint = "tablet",
            childrenJson = (0 until 16).joinToString(",") { index ->
                staticImageJson("https://example.com/tablet-$index.png")
            },
        )

        val forwardSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson("$isDesktop,$isNotDesktop,$isTablet"),
        )
        val forwardExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, forwardSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val forwardColumn = forwardExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val forwardCounts = forwardColumn.children
            .filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
            .map { node -> node.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }

        assertEquals(listOf(24, 4, 16), forwardCounts)

        val reverseSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson("$isTablet,$isNotDesktop,$isDesktop"),
        )
        val reverseExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, reverseSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val reverseColumn = reverseExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val reverseCounts = reverseColumn.children
            .filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
            .map { node -> node.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }

        assertEquals(listOf(16, 4, 24), reverseCounts)
    }

    @Test
    fun `catalog combined collection alternatives retain allowance while trailing sibling gets remainder`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_items.json")
        val catalogOffer = json.decodeFromString<SelectOffer>(offerJson)
        val perItemImages = 20
        val trailingCount = 20
        val templateChildren = (0 until perItemImages).joinToString(",") { index ->
            staticImageJson("https://example.com/catalog-$index.png")
        }
        val templateJson = """{"type":"Column","node":{"children":[$templateChildren]}}"""
        val catalogJson = """{"type":"CatalogCombinedCollection","node":{"template":$templateJson}}"""
        val trailing = (0 until trailingCount).joinToString(",") { index ->
            staticImageJson("https://example.com/trailing-sibling-$index.png")
        }
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson("$catalogJson,$trailing"),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema, offer = catalogOffer)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val catalog = column.children
            .filterIsInstance<LayoutSchemaUiModel.CatalogCombinedCollectionUiModel>()
            .single()
        val trailingImages = column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()

        assertEquals(setOf(0, 1), catalog.childrenByCatalogItem.keys)
        catalog.childrenByCatalogItem.values.forEach { children ->
            val templateColumn = children.single() as LayoutSchemaUiModel.ColumnUiModel
            val mappedImages = templateColumn.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()
            assertEquals(perItemImages, mappedImages.size)
        }
        assertEquals(MAX_IMAGE_NODES_PER_LAYOUT - perItemImages, trailingImages.size)
    }

    @Test
    fun `reused cached catalog collection still charges image budget and bounds total images`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_items.json")
        val catalogOffer = json.decodeFromString<SelectOffer>(offerJson)
        val perCollectionImages = 10
        val templateChildren = (0 until perCollectionImages).joinToString(",") { index ->
            staticImageJson("https://example.com/cached-catalog-$index.png")
        }
        val sharedCollection = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"CatalogCombinedCollection","node":{"template":{"type":"Column","node":{"children":[$templateChildren]}}}}""",
        )
        val trailingImage = json.decodeFromString<LayoutSchemaModel>(
            staticImageJson("https://example.com/cached-trailing.png"),
        )
        val schema = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = listOf(
                    sharedCollection,
                    sharedCollection,
                    sharedCollection,
                    sharedCollection,
                    trailingImage,
                ),
            ),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema, offer = catalogOffer)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val collections = column.children
            .filterIsInstance<LayoutSchemaUiModel.CatalogCombinedCollectionUiModel>()
        val trailingImages = column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()

        assertEquals(4, collections.size)
        assertSame(collections[0], collections[1])
        assertSame(collections[0], collections[2])
        val item0Counts = collections.map { collection ->
            val templateColumn = collection.childrenByCatalogItem[0]?.single() as LayoutSchemaUiModel.ColumnUiModel
            templateColumn.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        assertEquals(listOf(10, 10, 10, 2), item0Counts)
        assertEquals(MAX_IMAGE_NODES_PER_LAYOUT, item0Counts.sum())
        assertEquals(0, trailingImages.size)
    }

    @Test
    fun `reused cached catalog collection still charges CloseButton reserve`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_items.json")
        val catalogOffer = json.decodeFromString<SelectOffer>(offerJson)
        val contentImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            json.decodeFromString<LayoutSchemaModel>(staticImageJson("https://example.com/content-$index.png"))
        }
        val closeButtonStyles = """{"elements":{"own":[{"default":{}}]}}"""
        val closeButtonJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeButtonStyles,"children":[${staticImageJson("https://example.com/cached-close.png")}]}}"""
        val sharedCloseCollection = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"CatalogCombinedCollection","node":{"template":{"type":"Column","node":{"children":[$closeButtonJson]}}}}""",
        )
        val schema = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = contentImages + listOf(
                    sharedCloseCollection,
                    sharedCloseCollection,
                    sharedCloseCollection,
                ),
            ),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema, offer = catalogOffer)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val collections = column.children
            .filterIsInstance<LayoutSchemaUiModel.CatalogCombinedCollectionUiModel>()

        assertEquals(3, collections.size)
        val closeImageCounts = collections.map { collection ->
            val templateColumn = collection.childrenByCatalogItem[0]?.single() as LayoutSchemaUiModel.ColumnUiModel
            val closeButton = templateColumn.children
                .filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>()
                .single()
            closeButton.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        assertEquals(listOf(1, 1, 0), closeImageCounts)
        assertEquals(MAX_CLOSE_BUTTON_IMAGE_NODES_PER_LAYOUT, closeImageCounts.sum())
    }

    private fun breakpointWhenJson(condition: String, breakpoint: String, childrenJson: String): String {
        val predicates = """[{"type":"Breakpoint","predicate":{"condition":"$condition","value":"$breakpoint"}}]"""
        return """{"type":"When","node":{"predicates":$predicates,"children":[$childrenJson]}}"""
    }

    private fun loadBaseResponse(): SelectResponse {
        val experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCompact.json")
        return json.decodeFromString<SelectResponse>(experienceResponse)
    }

    private fun replaceFirstSlotSchema(
        baseResponse: SelectResponse,
        schema: LayoutSchemaModel,
        offer: SelectOffer? = null,
    ): SelectResponse {
        val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
            val plugin = selectPlugin.plugin ?: return@map selectPlugin
            val config = plugin.config ?: return@map selectPlugin
            val updatedSlots = config.slots.mapIndexed { index, slot ->
                if (index == 0) {
                    slot.copy(
                        layoutVariant = slot.layoutVariant?.copy(layoutVariantSchema = schema),
                        offer = offer ?: slot.offer,
                    )
                } else {
                    slot
                }
            }
            selectPlugin.copy(plugin = plugin.copy(config = config.copy(slots = updatedSlots)))
        }
        return baseResponse.copy(plugins = updatedPlugins)
    }

    private fun scrollableColumnWithStaticImages(count: Int): LayoutSchemaModel {
        val childrenJson = (0 until count).joinToString(",") { index ->
            staticImageJson("https://example.com/image-$index.png")
        }
        return json.decodeFromString(scrollableColumnJson(childrenJson))
    }

    private fun scrollableColumnJson(childrenJson: String): String {
        val styles = """{"elements":{"own":[{"default":{}}]}}"""
        return """{"type":"ScrollableColumn","node":{"styles":$styles,"children":[$childrenJson]}}"""
    }

    private fun staticImageJson(url: String): String {
        val styles = """{"elements":{"own":[{"default":{"image":{"scale":"crop"}}}]}}"""
        return """{"type":"StaticImage","node":{"url":{"light":"$url","dark":"$url"},"styles":$styles}}"""
    }
}
