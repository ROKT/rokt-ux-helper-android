package com.rokt.modelmapper.mappers

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.TestJsonLoader
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.model.txn.SelectImage
import com.rokt.modelmapper.model.txn.SelectOffer
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.modelmapper.uimodel.ButtonUiModel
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
import org.junit.Assert.assertNull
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

    @Test
    fun `background images on ordinary nodes are capped by per-layout background budget`() {
        val baseResponse = loadBaseResponse()
        val totalNodes = MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT + 12
        val textNodes = List(totalNodes) { index ->
            basicTextWithBackgroundImageJson("Item $index", "https://example.com/bg-$index.png")
        }
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson(textNodes.joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val mappedTexts = column.children.filterIsInstance<LayoutSchemaUiModel.BasicTextUiModel>()

        assertEquals(totalNodes, mappedTexts.size)
        val keptBackgroundCount = mappedTexts.count { it.ownModifiers?.firstOrNull()?.default?.backgroundImage != null }
        assertEquals(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT, keptBackgroundCount)
        assertNull(mappedTexts.last().ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals("#ffffff", mappedTexts.last().ownModifiers?.firstOrNull()?.default?.backgroundColor?.light)
    }

    @Test
    fun `decorative background images do not starve foreground product images`() {
        val baseResponse = loadBaseResponse()
        val backgroundColumns = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT + 4) { index ->
            columnWithBackgroundImageJson("https://example.com/bg-$index.png")
        }
        val foregroundImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/fg-$index.png")
        }
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((backgroundColumns + foregroundImages).joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val mappedForeground = column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()
        val mappedBackgroundColumns = column.children.filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
        val keptBackgrounds = mappedBackgroundColumns.count {
            it.ownModifiers?.firstOrNull()?.default?.backgroundImage != null
        }

        assertEquals(MAX_IMAGE_NODES_PER_LAYOUT, mappedForeground.size)
        assertEquals(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT, keptBackgrounds)
    }

    @Test
    fun `CloseButton decorative background does not steal close button reserve from dismiss image`() {
        val baseResponse = loadBaseResponse()
        val contentImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/content-$index.png")
        }
        val fillerBackgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT) { index ->
            columnWithBackgroundImageJson("https://example.com/filler-bg-$index.png")
        }
        val decorativeChildren = List(MAX_CLOSE_BUTTON_BACKGROUND_IMAGE_NODES_PER_LAYOUT) { index ->
            basicTextWithBackgroundImageJson("Label $index", "https://example.com/decorative-bg-$index.png")
        }
        val dismissImage = staticImageJson("https://example.com/close-glyph.png")
        val closeButtonStyles =
            """{"elements":{"own":[{"default":{"background":{"backgroundImage":{"url":{"light":"https://example.com/close-bg.png"},"scaleType":"fit","position":"center"}}}}]}}"""
        val closeButtonChildren = (decorativeChildren + dismissImage).joinToString(",")
        val closeButtonJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeButtonStyles,"children":[$closeButtonChildren]}}"""
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((contentImages + fillerBackgrounds + closeButtonJson).joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val closeButton = column.children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        val decorativeTexts = closeButton.children.filterIsInstance<LayoutSchemaUiModel.BasicTextUiModel>()
        val dismissImages = closeButton.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>()
        val keptCloseBackgrounds = decorativeTexts.count {
            it.ownModifiers?.firstOrNull()?.default?.backgroundImage != null
        } + if (closeButton.ownModifiers?.firstOrNull()?.default?.backgroundImage != null) 1 else 0

        assertEquals(MAX_CLOSE_BUTTON_BACKGROUND_IMAGE_NODES_PER_LAYOUT, keptCloseBackgrounds)
        assertNull(closeButton.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals(1, dismissImages.size)
        assertEquals("https://example.com/close-glyph.png", dismissImages.single().lightUrl)
    }

    @Test
    fun `background-only CloseButton retains its dismiss background after background budget is exhausted`() {
        val baseResponse = loadBaseResponse()
        val fillerBackgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT) { index ->
            columnWithBackgroundImageJson("https://example.com/filler-bg-$index.png")
        }
        val closeButtonStyles =
            """{"elements":{"own":[{"default":{"background":{"backgroundImage":{"url":{"light":"https://example.com/close-glyph-bg.png"},"scaleType":"fit","position":"center"}}}}]}}"""
        val closeButtonJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeButtonStyles,"children":[]}}"""
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((fillerBackgrounds + closeButtonJson).joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val closeButton = column.children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()

        assertEquals(
            "https://example.com/close-glyph-bg.png",
            closeButton.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )

        val exhausted = ImageNodeBudget(limit = 0, backgroundLimit = 0)
        val closeBudget = exhausted.forkForCloseButton()
        repeat(MAX_CLOSE_BUTTON_BACKGROUND_IMAGE_NODES_PER_LAYOUT) { assertTrue(closeBudget.tryAcquireBackground()) }
        assertFalse(closeBudget.tryAcquireBackground())
    }

    @Test
    fun `hidden DataImageCarousel indicators do not consume background budget`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_image_carousel_key.json")
        val carouselOffer = json.decodeFromString<SelectOffer>(offerJson)
        val fillerBackgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT - 1) { index ->
            columnWithBackgroundImageJson("https://example.com/bg-$index.png")
        }
        val indicatorBg =
            """{"backgroundImage":{"url":{"light":"https://example.com/carousel-ind-bg.png"},"scaleType":"fit","position":"center"}}"""
        val carouselStyles =
            """{"elements":{"own":[],"indicator":[{"default":{"background":$indicatorBg}}],""" +
                """"activeIndicator":[{"default":{"background":$indicatorBg}}],""" +
                """"seenIndicator":[{"default":{"background":$indicatorBg}}],""" +
                """"progressIndicatorContainer":[{"default":{"background":$indicatorBg}}]}}"""
        val trailingBackground = columnWithBackgroundImageJson("https://example.com/trailing-bg.png")

        listOf(
            "",
            """"indicators":{"show":false,"activeIndicatorMode":"normal"},""",
        ).forEach { indicatorsField ->
            val carouselJson =
                """{"type":"DataImageCarousel","node":{"imageKey":"creativeCarouselImageVertical","duration":0,$indicatorsField"styles":$carouselStyles}}"""
            val schema = json.decodeFromString<LayoutSchemaModel>(
                scrollableColumnJson((fillerBackgrounds + carouselJson + trailingBackground).joinToString(",")),
            )
            val response = replaceFirstSlotSchema(baseResponse, schema, offer = carouselOffer)

            val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
                .transformResponse()
                .getOrThrow()
            val column = experience.plugins.first().slots.first().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            val carousel = column.children.filterIsInstance<LayoutSchemaUiModel.DataImageCarouselUiModel>().single()
            val trailing = column.children.filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>().last()

            assertNull(carousel.progressIndicatorContainer?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
            assertNull(carousel.indicatorStyle?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
            assertNull(carousel.activeIndicator?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
            assertNull(carousel.seenIndicator?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
            assertEquals(
                "https://example.com/trailing-bg.png",
                trailing.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
            )
        }
    }

    @Test
    fun `repeated indicator and dropdown option styles omit background images`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_item_images.json")
        val baseOffer = json.decodeFromString<SelectOffer>(offerJson)
        val carouselImages = (1..20).associate { index ->
            "creativeCarouselImageVertical.$index" to SelectImage(light = "https://example.com/slide-$index.png")
        }
        val offerWithManySlides = baseOffer.copy(
            creative = baseOffer.creative?.copy(images = carouselImages),
        )
        val bg =
            """{"backgroundImage":{"url":{"light":"https://example.com/repeated-bg.png"},"scaleType":"fit","position":"center"}}"""
        val progressJson =
            """{"type":"ProgressIndicator","node":{"indicator":"%^STATE.IndicatorPosition^%","styles":{"elements":{"own":[{"default":{"background":$bg}}],"indicator":[{"default":{"background":$bg}}],"activeIndicator":[{"default":{"background":$bg}}],"seenIndicator":[{"default":{"background":$bg}}]}}}}"""
        val carouselJson =
            """{"type":"DataImageCarousel","node":{"imageKey":"creativeCarouselImageVertical","duration":0,"indicators":{"show":true,"activeIndicatorMode":"normal"},"styles":{"elements":{"own":[],"indicator":[{"default":{"background":$bg}}],"activeIndicator":[{"default":{"background":$bg}}],"seenIndicator":[{"default":{"background":$bg}}],"progressIndicatorContainer":[{"default":{"background":$bg}}]}}}}"""
        val galleryJson =
            """{"type":"CatalogImageGallery","node":{"showIndicators":true,"styles":{"elements":{"own":[],"mainImage":[{"default":{"background":$bg}}],"indicator":[{"default":{"background":$bg}}],"activeIndicator":[{"default":{"background":$bg}}],"seenIndicator":[{"default":{"background":$bg}}],"progressIndicatorContainer":[{"default":{"background":$bg}}]}}}}"""
        val dropdownJson =
            """{"type":"CatalogDropdown","node":{"styles":{"elements":{"own":[],"head":[{"default":{"background":$bg}}],"option":[{"default":{"background":$bg}}]}}}}"""
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson(listOf(progressJson, carouselJson, galleryJson, dropdownJson).joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema, offer = offerWithManySlides)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val progress = column.children.filterIsInstance<LayoutSchemaUiModel.ProgressIndicatorUiModel>().single()
        val carousel = column.children.filterIsInstance<LayoutSchemaUiModel.DataImageCarouselUiModel>().single()
        val gallery = column.children.filterIsInstance<LayoutSchemaUiModel.CatalogImageGalleryUiModel>().single()
        val dropdown = column.children.filterIsInstance<LayoutSchemaUiModel.CatalogDropdownUiModel>().single()

        assertEquals(20, carousel.images.size)
        assertEquals(
            "https://example.com/repeated-bg.png",
            progress.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
        assertNull(progress.indicator.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertNull(progress.activeIndicator?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertNull(progress.seenIndicator?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals(
            "https://example.com/repeated-bg.png",
            carousel.progressIndicatorContainer?.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
        assertNull(carousel.indicatorStyle?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertNull(carousel.activeIndicator?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertNull(carousel.seenIndicator?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals(
            "https://example.com/repeated-bg.png",
            gallery.progressIndicatorContainer?.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
        assertTrue(gallery.images.values.all { it.ownModifiers?.firstOrNull()?.default?.backgroundImage == null })
        assertNull(gallery.indicatorStyle?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertNull(gallery.activeIndicator?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertNull(gallery.seenIndicator?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals(
            "https://example.com/repeated-bg.png",
            dropdown.head?.default?.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
        assertNull(dropdown.option?.default?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
    }

    @Test
    fun `single-photo CatalogImageGallery does not consume background budget for indicators or navigation`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_item_images.json")
        val multiPhotoOffer = json.decodeFromString<SelectOffer>(offerJson)
        val singlePhotoOffer = multiPhotoOffer.copy(
            catalogItems = listOf(requireNotNull(multiPhotoOffer.catalogItems)[1]),
        )
        val fillerBackgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT - 1) { index ->
            columnWithBackgroundImageJson("https://example.com/bg-$index.png")
        }
        val bg =
            """{"backgroundImage":{"url":{"light":"https://example.com/gallery-ind-bg.png"},"scaleType":"fit","position":"center"}}"""
        val galleryStyles =
            """{"elements":{"own":[],"indicator":[{"default":{"background":$bg}}],""" +
                """"progressIndicatorContainer":[{"default":{"background":$bg}}],""" +
                """"controlButton":[{"default":{"background":$bg}}]}}"""
        val galleryJson =
            """{"type":"CatalogImageGallery","node":{"backwardIcon":"<","forwardIcon":">","styles":$galleryStyles}}"""
        val trailingBackground = columnWithBackgroundImageJson("https://example.com/trailing-bg.png")
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((fillerBackgrounds + galleryJson + trailingBackground).joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema, offer = singlePhotoOffer)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val gallery = column.children.filterIsInstance<LayoutSchemaUiModel.CatalogImageGalleryUiModel>().single()
        val trailing = column.children.filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>().last()

        assertEquals(1, gallery.images.size)
        assertNull(gallery.progressIndicatorContainer?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertNull(gallery.indicatorStyle?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertNull(gallery.controlButton?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals(
            "https://example.com/trailing-bg.png",
            trailing.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )

        val missingIndicatorStyleGallery =
            """{"type":"CatalogImageGallery","node":{"styles":{"elements":{"own":[],"progressIndicatorContainer":[{"default":{"background":$bg}}]}}}}"""
        val missingStyleSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson(
                (fillerBackgrounds + missingIndicatorStyleGallery + trailingBackground).joinToString(","),
            ),
        )
        val missingStyleExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, missingStyleSchema, offer = multiPhotoOffer),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val missingStyleColumn = missingStyleExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val missingStyleGallery = missingStyleColumn.children
            .filterIsInstance<LayoutSchemaUiModel.CatalogImageGalleryUiModel>()
            .single()
        val missingStyleTrailing = missingStyleColumn.children
            .filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
            .last()

        assertNull(missingStyleGallery.progressIndicatorContainer?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals(
            "https://example.com/trailing-bg.png",
            missingStyleTrailing.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
    }

    @Test
    fun `CatalogImageGallery without navigation icons does not consume background budget for controlButton`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_item_images.json")
        val multiPhotoOffer = json.decodeFromString<SelectOffer>(offerJson)
        val fillerBackgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT - 1) { index ->
            columnWithBackgroundImageJson("https://example.com/bg-$index.png")
        }
        val bg =
            """{"backgroundImage":{"url":{"light":"https://example.com/nav-bg.png"},"scaleType":"fit","position":"center"}}"""
        val galleryStyles = """{"elements":{"own":[],"controlButton":[{"default":{"background":$bg}}]}}"""
        val galleryJson = """{"type":"CatalogImageGallery","node":{"showIndicators":false,"styles":$galleryStyles}}"""
        val trailingBackground = columnWithBackgroundImageJson("https://example.com/trailing-bg.png")
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((fillerBackgrounds + galleryJson + trailingBackground).joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema, offer = multiPhotoOffer)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val gallery = column.children.filterIsInstance<LayoutSchemaUiModel.CatalogImageGalleryUiModel>().single()
        val trailing = column.children.filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>().last()

        assertEquals(2, gallery.images.size)
        assertNull(gallery.controlButton?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals(
            "https://example.com/trailing-bg.png",
            trailing.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
    }

    @Test
    fun `three-photo CatalogImageGallery with both navigation icons charges two background slots`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_item_images.json")
        val multiPhotoOffer = json.decodeFromString<SelectOffer>(offerJson)
        val firstItem = requireNotNull(multiPhotoOffer.catalogItems).first()
        val firstImages = requireNotNull(firstItem.images)
        val baseImage = requireNotNull(firstImages["catalogItemImage0"])
        val threePhotoOffer = multiPhotoOffer.copy(
            catalogItems = listOf(firstItem.copy(images = firstImages + ("catalogItemImage2" to baseImage))),
        )
        val bg =
            """{"backgroundImage":{"url":{"light":"https://example.com/nav-bg.png"},"scaleType":"fit","position":"center"}}"""
        val galleryStyles = """{"elements":{"own":[],"controlButton":[{"default":{"background":$bg}}]}}"""
        val galleryJson =
            """{"type":"CatalogImageGallery","node":{"showIndicators":false,"backwardIcon":"<","forwardIcon":">","styles":$galleryStyles}}"""
        val trailingBackground = columnWithBackgroundImageJson("https://example.com/trailing-bg.png")

        val fifteenFillers = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT - 1) { index ->
            columnWithBackgroundImageJson("https://example.com/bg-$index.png")
        }
        val insufficientSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((fifteenFillers + galleryJson + trailingBackground).joinToString(",")),
        )
        val insufficientExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, insufficientSchema, offer = threePhotoOffer),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val insufficientColumn = insufficientExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val insufficientGallery = insufficientColumn.children
            .filterIsInstance<LayoutSchemaUiModel.CatalogImageGalleryUiModel>()
            .single()
        val insufficientTrailing = insufficientColumn.children
            .filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
            .last()

        assertEquals(3, insufficientGallery.images.size)
        assertNull(insufficientGallery.controlButton?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals(
            "https://example.com/trailing-bg.png",
            insufficientTrailing.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )

        val fourteenFillers = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT - 2) { index ->
            columnWithBackgroundImageJson("https://example.com/bg-$index.png")
        }
        val sufficientSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((fourteenFillers + galleryJson + trailingBackground).joinToString(",")),
        )
        val sufficientExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, sufficientSchema, offer = threePhotoOffer),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val sufficientColumn = sufficientExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val sufficientGallery = sufficientColumn.children
            .filterIsInstance<LayoutSchemaUiModel.CatalogImageGalleryUiModel>()
            .single()
        val sufficientTrailing = sufficientColumn.children
            .filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
            .last()

        assertEquals(3, sufficientGallery.images.size)
        assertEquals(
            "https://example.com/nav-bg.png",
            sufficientGallery.controlButton?.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
        assertNull(sufficientTrailing.ownModifiers?.firstOrNull()?.default?.backgroundImage)
    }

    @Test
    fun `two light-only and one dark-only CatalogImageGallery photos charge one navigation slot`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_item_images.json")
        val multiPhotoOffer = json.decodeFromString<SelectOffer>(offerJson)
        val firstItem = requireNotNull(multiPhotoOffer.catalogItems).first()
        val firstImages = requireNotNull(firstItem.images)
        val baseImage = requireNotNull(firstImages["catalogItemImage0"])
        val darkOnlyImage = baseImage.copy(light = "", dark = baseImage.light)
        val mixedThemeOffer = multiPhotoOffer.copy(
            catalogItems = listOf(firstItem.copy(images = firstImages + ("catalogItemImage2" to darkOnlyImage))),
        )
        val bg =
            """{"backgroundImage":{"url":{"light":"https://example.com/nav-bg.png"},"scaleType":"fit","position":"center"}}"""
        val galleryStyles = """{"elements":{"own":[],"controlButton":[{"default":{"background":$bg}}]}}"""
        val galleryJson =
            """{"type":"CatalogImageGallery","node":{"showIndicators":false,"backwardIcon":"<","forwardIcon":">","styles":$galleryStyles}}"""
        val trailingBackground = columnWithBackgroundImageJson("https://example.com/trailing-bg.png")

        val fifteenFillers = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT - 1) { index ->
            columnWithBackgroundImageJson("https://example.com/bg-$index.png")
        }
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((fifteenFillers + galleryJson + trailingBackground).joinToString(",")),
        )
        val experience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, schema, offer = mixedThemeOffer),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val gallery = column.children
            .filterIsInstance<LayoutSchemaUiModel.CatalogImageGalleryUiModel>()
            .single()
        val trailing = column.children
            .filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
            .last()

        assertEquals(3, gallery.images.size)
        assertEquals(
            "https://example.com/nav-bg.png",
            gallery.controlButton?.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
        assertNull(trailing.ownModifiers?.firstOrNull()?.default?.backgroundImage)
    }

    @Test
    fun `hidden CatalogImageGallery indicators do not consume background budget`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_items.json")
        val catalogOffer = json.decodeFromString<SelectOffer>(offerJson)
        val fillerBackgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT - 1) { index ->
            columnWithBackgroundImageJson("https://example.com/bg-$index.png")
        }
        val indicatorBg =
            """{"backgroundImage":{"url":{"light":"https://example.com/indicator-bg.png"},"scaleType":"fit","position":"center"}}"""
        val galleryStyles =
            """{"elements":{"own":[],"indicator":[{"default":{"background":$indicatorBg}}],""" +
                """ "activeIndicator":[{"default":{"background":$indicatorBg}}]}}"""
        val galleryJson = """{"type":"CatalogImageGallery","node":{"showIndicators":false,"styles":$galleryStyles}}"""
        val trailingBackground = columnWithBackgroundImageJson("https://example.com/trailing-bg.png")
        val schema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((fillerBackgrounds + galleryJson + trailingBackground).joinToString(",")),
        )
        val response = replaceFirstSlotSchema(baseResponse, schema, offer = catalogOffer)

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val column = experience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val gallery = column.children.filterIsInstance<LayoutSchemaUiModel.CatalogImageGalleryUiModel>().single()
        val trailing = column.children.filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>().last()

        assertNull(gallery.indicatorStyle?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertNull(gallery.activeIndicator?.ownModifiers?.firstOrNull()?.default?.backgroundImage)
        assertEquals(
            "https://example.com/trailing-bg.png",
            trailing.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
    }

    @Test
    fun `reused cached catalog collection charges its own background image on cache hit`() {
        val baseResponse = loadBaseResponse()
        val offerJson = TestJsonLoader.loadJsonFromAssetsDirectory("offer", "Offer_with_catalog_items.json")
        val catalogOffer = json.decodeFromString<SelectOffer>(offerJson)
        val fillerBackgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT - 2) { index ->
            json.decodeFromString<LayoutSchemaModel>(columnWithBackgroundImageJson("https://example.com/bg-$index.png"))
        }
        val collectionStyles =
            """{"elements":{"own":[{"default":{"background":{"backgroundImage":{"url":{"light":"https://example.com/collection-bg.png"},"scaleType":"fit","position":"center"}}}}]}}"""
        val sharedCollection = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"CatalogCombinedCollection","node":{"styles":$collectionStyles,"template":{"type":"Column","node":{"children":[]}}}}""",
        )
        val schema = LayoutSchemaModel.Column(
            ColumnModel<LayoutSchemaModel, WhenPredicate>(
                styles = null,
                children = fillerBackgrounds + listOf(
                    sharedCollection,
                    sharedCollection,
                    sharedCollection,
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
        assertSame(collections[0], collections[1])
        val keptBackgrounds = collections.count {
            it.ownModifiers?.firstOrNull()?.default?.backgroundImage != null
        }
        assertEquals(2, keptBackgrounds)
    }

    private fun basicTextWithBackgroundImageJson(value: String, url: String): String {
        val background =
            """{"backgroundColor":{"light":"#ffffff"},"backgroundImage":{"url":{"light":"$url"},"scaleType":"fit","position":"center"}}"""
        val styles = """{"elements":{"own":[{"default":{"background":$background}}]}}"""
        return """{"type":"BasicText","node":{"value":"$value","styles":$styles}}"""
    }

    private fun columnWithBackgroundImageJson(url: String): String {
        val background =
            """{"backgroundImage":{"url":{"light":"$url"},"scaleType":"fit","position":"center"}}"""
        val styles = """{"elements":{"own":[{"default":{"background":$background}}]}}"""
        return """{"type":"Column","node":{"styles":$styles,"children":[]}}"""
    }

    @Test
    fun `carousel distribution bounds simultaneous pager windows without starving later pages`() {
        val baseResponse = loadBaseResponse()
        val outerImages = List(2) { index ->
            staticImageJson("https://example.com/outer-$index.png")
        }
        val carouselJson = """{"type":"CarouselDistribution","node":{"viewableItems":[1],"peekThroughSize":[]}}"""
        val outerSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[${(outerImages + carouselJson).joinToString(",")}]}}""",
        )
        val closeButtonStyles = """{"elements":{"own":[{"default":{}}]}}"""
        val closeImages = listOf(
            staticImageJson("https://example.com/close-a.png"),
            staticImageJson("https://example.com/close-b.png"),
        ).joinToString(",")
        val closeButtonJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeButtonStyles,"children":[$closeImages]}}"""
        val ordinarySlotImages = List(3) { index ->
            staticImageJson("https://example.com/ordinary-slot-$index.png")
        }
        val ordinarySlotSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((ordinarySlotImages + closeButtonJson).joinToString(",")),
        )
        val ordinaryExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(
                baseResponse = baseResponse,
                outerLayout = outerSchema,
                slotSchema = ordinarySlotSchema,
                slotCount = 6,
            ),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val ordinaryPlugin = ordinaryExperience.plugins.first()
        val ordinaryContentCounts = ordinaryPlugin.slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        val ordinaryCloseCounts = ordinaryPlugin.slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children
                .filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>()
                .sumOf { it.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }
        }
        assertEquals(List(6) { 3 }, ordinaryContentCounts)
        assertEquals(List(6) { 2 }, ordinaryCloseCounts)

        val slotContentImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/slot-$index.png")
        }
        val slotSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + closeButtonJson).joinToString(",")),
        )
        val response = responseWithDistributionAndSlots(
            baseResponse = baseResponse,
            outerLayout = outerSchema,
            slotSchema = slotSchema,
            slotCount = 6,
        )

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val plugin = experience.plugins.first()
        val outerColumn = plugin.outerLayoutSchema as LayoutSchemaUiModel.ColumnUiModel
        val outerMappedImages = outerColumn.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        val slotContentCounts = plugin.slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        val slotCloseCounts = plugin.slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children
                .filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>()
                .sumOf { it.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }
        }

        val perWindowCap = MAX_IMAGE_NODES_PER_LAYOUT - 2
        assertEquals(2, outerMappedImages)
        assertEquals(listOf(perWindowCap, 0, perWindowCap, 0, perWindowCap, 0), slotContentCounts)
        for (start in 0..slotContentCounts.size - 2) {
            assertTrue(outerMappedImages + slotContentCounts.subList(start, start + 2).sum() <= MAX_IMAGE_NODES_PER_LAYOUT)
        }
        assertEquals(List(6) { 2 }, slotCloseCounts)

        val peekCarouselJson =
            """{"type":"CarouselDistribution","node":{"viewableItems":[1],"peekThroughSize":[{"type":"Fixed","value":16}]}}"""
        val peekOuterSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[${(outerImages + peekCarouselJson).joinToString(",")}]}}""",
        )
        val peekExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, peekOuterSchema, slotSchema, slotCount = 6),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val peekSlotContentCounts = peekExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        assertEquals(listOf(perWindowCap, 0, 0, perWindowCap, 0, 0), peekSlotContentCounts)
        for (start in 0..peekSlotContentCounts.size - 3) {
            assertTrue(
                outerMappedImages + peekSlotContentCounts.subList(start, start + 3).sum() <= MAX_IMAGE_NODES_PER_LAYOUT,
            )
        }
    }

    @Test
    fun `carousel distribution bounds close reserve across wide simultaneous windows and falls back past exhaustion`() {
        val baseResponse = loadBaseResponse()
        val eightWindowCarouselJson =
            """{"type":"CarouselDistribution","node":{"viewableItems":[7],"peekThroughSize":[]}}"""
        val eightWindowOuterSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$eightWindowCarouselJson]}}""",
        )
        val tenWindowCarouselJson =
            """{"type":"CarouselDistribution","node":{"viewableItems":[9],"peekThroughSize":[]}}"""
        val outerSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$tenWindowCarouselJson]}}""",
        )
        val closeButtonStyles = """{"elements":{"own":[{"default":{}}]}}"""
        val closeImages = listOf(
            staticImageJson("https://example.com/close-a.png"),
            staticImageJson("https://example.com/close-b.png"),
        ).joinToString(",")
        val closeButtonJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeButtonStyles,"children":[$closeImages]}}"""
        val slotContentImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/slot-$index.png")
        }
        val slotSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + closeButtonJson).joinToString(",")),
        )

        val eightSlotExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, eightWindowOuterSchema, slotSchema, slotCount = 8),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val eightSlotCloseCounts = eightSlotExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children
                .filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>()
                .sumOf { it.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }
        }
        assertEquals(List(8) { 1 }, eightSlotCloseCounts)
        assertEquals(MAX_CLOSE_BUTTON_IMAGE_NODES_PER_PLUGIN, eightSlotCloseCounts.sum())

        val tenSlotExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, outerSchema, slotSchema, slotCount = 10),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val tenSlotCloseButtons = tenSlotExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        }
        val tenSlotCloseCounts = tenSlotCloseButtons.map { closeButton ->
            closeButton.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        val tenSlotFallbackIcons = tenSlotCloseButtons.map { closeButton ->
            closeButton.children
                .filterIsInstance<LayoutSchemaUiModel.IconUiModel>()
                .map { it.value }
        }
        assertEquals(List(8) { 1 } + List(2) { 0 }, tenSlotCloseCounts)
        assertEquals(MAX_CLOSE_BUTTON_IMAGE_NODES_PER_PLUGIN, tenSlotCloseCounts.sum())
        assertEquals(
            List(8) { emptyList<String>() } + List(2) { listOf("Close") },
            tenSlotFallbackIcons,
        )

        val bg =
            """{"backgroundImage":{"url":{"light":"https://example.com/close-bg.png"},"scaleType":"fit","position":"center"}}"""
        val closeBgStyles = """{"elements":{"own":[{"default":{"background":$bg}}]}}"""
        val closeBgChild = columnWithBackgroundImageJson("https://example.com/close-child-bg.png")
        val closeBgButtonJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeBgStyles,"children":[$closeBgChild]}}"""
        val slotBackgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT) { index ->
            columnWithBackgroundImageJson("https://example.com/slot-bg-$index.png")
        }
        val slotBgSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotBackgrounds + closeBgButtonJson).joinToString(",")),
        )
        val tenSlotCloseBgExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, outerSchema, slotBgSchema, slotCount = 10),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val tenSlotCloseBgCounts = tenSlotCloseBgExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children
                .filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>()
                .sumOf { closeButton ->
                    val ownBg = if (closeButton.ownModifiers?.firstOrNull()?.default?.backgroundImage != null) 1 else 0
                    val childBg = closeButton.children
                        .filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
                        .count { it.ownModifiers?.firstOrNull()?.default?.backgroundImage != null }
                    ownBg + childBg
                }
        }
        assertEquals(List(8) { 1 } + List(2) { 0 }, tenSlotCloseBgCounts)

        val backgroundOnlyCloseButtonJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeBgStyles,"children":[]}}"""
        val tenSlotBgSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotBackgrounds + backgroundOnlyCloseButtonJson).joinToString(",")),
        )
        val tenSlotBgExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, outerSchema, tenSlotBgSchema, slotCount = 10),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val tenSlotBgCloseButtons = tenSlotBgExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        }
        val tenSlotBgCloseCounts = tenSlotBgCloseButtons.map { closeButton ->
            if (closeButton.ownModifiers?.firstOrNull()?.default?.backgroundImage != null) 1 else 0
        }
        val tenSlotBgFallbacks = tenSlotBgCloseButtons.map { closeButton ->
            closeButton.children
                .filterIsInstance<LayoutSchemaUiModel.IconUiModel>()
                .map { it.value }
        }
        assertEquals(List(8) { 1 } + List(2) { 0 }, tenSlotBgCloseCounts)
        assertEquals(
            List(8) { emptyList<String>() } + List(2) { listOf("Close") },
            tenSlotBgFallbacks,
        )

        val pressedOnlyCloseStyles = """{"elements":{"own":[{"default":{},"pressed":{"background":$bg}}]}}"""
        val pressedOnlyCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$pressedOnlyCloseStyles,"children":[$closeImages]}}"""
        val pressedOnlySlotSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + pressedOnlyCloseJson).joinToString(",")),
        )
        val pressedOnlyExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, outerSchema, pressedOnlySlotSchema, slotCount = 10),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastSlotPressedOnlyClose = (
            pressedOnlyExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertEquals(
            listOf("Close"),
            lastSlotPressedOnlyClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().map { it.value },
        )

        val textAndImageCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$closeButtonStyles,""" +
                """"children":[{"type":"BasicText","node":{"value":"Dismiss"}},$closeImages]}}"""
        val textCloseSlotSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + textAndImageCloseJson).joinToString(",")),
        )
        val textCloseExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, outerSchema, textCloseSlotSchema, slotCount = 10),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastSlotTextClose = (
            textCloseExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertTrue(lastSlotTextClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().isEmpty())
    }

    @Test
    fun `grouped distribution bounds every viewable window without starving later groups`() {
        val baseResponse = loadBaseResponse()
        val groupedJson =
            """{"type":"GroupedDistribution","node":{"viewableItems":[1,3],"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val outerSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$groupedJson]}}""",
        )
        val withinWindowSchema = scrollableColumnWithStaticImages(count = 6)
        val withinWindowResponse = responseWithDistributionAndSlots(
            baseResponse = baseResponse,
            outerLayout = outerSchema,
            slotSchema = withinWindowSchema,
            slotCount = 6,
        )
        val withinWindowExperience = ExperienceModelMapperImpl(null, withinWindowResponse, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val withinWindowCounts = withinWindowExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }

        assertEquals(listOf(6, 6, 6, 6, 6, 6), withinWindowCounts)

        val oversizedSchema = scrollableColumnWithStaticImages(count = 15)
        val oversizedResponse = responseWithDistributionAndSlots(
            baseResponse = baseResponse,
            outerLayout = outerSchema,
            slotSchema = oversizedSchema,
            slotCount = 4,
        )
        val oversizedExperience = ExperienceModelMapperImpl(null, oversizedResponse, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val oversizedCounts = oversizedExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }

        assertEquals(listOf(15, 15, 2, 15), oversizedCounts)
        for (start in 0..oversizedCounts.size - 3) {
            assertTrue(oversizedCounts.subList(start, start + 3).sum() <= MAX_IMAGE_NODES_PER_LAYOUT)
        }
    }

    @Test
    fun `grouped distribution bounds ordinary background totals across outer layout and later windows`() {
        val baseResponse = loadBaseResponse()
        val outerBackgrounds = List(2) { index ->
            columnWithBackgroundImageJson("https://example.com/outer-bg-$index.png")
        }
        val groupedJson =
            """{"type":"GroupedDistribution","node":{"viewableItems":[1,3],"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val outerSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[${(outerBackgrounds + groupedJson).joinToString(",")}]}}""",
        )
        val slotBackgrounds = List(8) { index ->
            columnWithBackgroundImageJson("https://example.com/slot-bg-$index.png")
        }
        val slotSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson(slotBackgrounds.joinToString(",")),
        )
        val response = responseWithDistributionAndSlots(
            baseResponse = baseResponse,
            outerLayout = outerSchema,
            slotSchema = slotSchema,
            slotCount = 4,
        )

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val plugin = experience.plugins.first()
        val outerColumn = plugin.outerLayoutSchema as LayoutSchemaUiModel.ColumnUiModel
        val outerBgCount = outerColumn.children
            .filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
            .count { it.ownModifiers?.firstOrNull()?.default?.backgroundImage != null }
        val slotBgCounts = plugin.slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children
                .filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
                .count { it.ownModifiers?.firstOrNull()?.default?.backgroundImage != null }
        }

        assertEquals(2, outerBgCount)
        assertEquals(listOf(8, 6, 0, 8), slotBgCounts)
        for (start in 0..slotBgCounts.size - 3) {
            assertTrue(outerBgCount + slotBgCounts.subList(start, start + 3).sum() <= MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT)
        }
    }

    @Test
    fun `coexisting distribution siblings divide image and background budgets by multiplicity`() {
        val baseResponse = loadBaseResponse()
        val oneByOneJson =
            """{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val twoSiblingOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$oneByOneJson,$oneByOneJson]}}""",
        )
        val slotImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/sibling-img-$index.png")
        }
        val slotBackgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT) { index ->
            columnWithBackgroundImageJson("https://example.com/sibling-bg-$index.png")
        }
        val slotSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotImages + slotBackgrounds).joinToString(",")),
        )

        val twoSiblingExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, twoSiblingOuter, slotSchema, slotCount = 2),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val twoSiblingImageCounts = twoSiblingExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        val twoSiblingBackgroundCounts = twoSiblingExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children
                .filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
                .count { it.ownModifiers?.firstOrNull()?.default?.backgroundImage != null }
        }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT / 2, MAX_IMAGE_NODES_PER_LAYOUT / 2), twoSiblingImageCounts)
        assertEquals(
            listOf(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT / 2, MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT / 2),
            twoSiblingBackgroundCounts,
        )

        val threeSiblingOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$oneByOneJson,$oneByOneJson,$oneByOneJson]}}""",
        )
        val threeSiblingExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, threeSiblingOuter, slotSchema, slotCount = 2),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val threeSiblingImageCounts = threeSiblingExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT / 3, MAX_IMAGE_NODES_PER_LAYOUT / 3), threeSiblingImageCounts)

        val groupedJson =
            """{"type":"GroupedDistribution","node":{"viewableItems":[2],"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val twoGroupedOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$groupedJson,$groupedJson]}}""",
        )
        val tenImageSlot = scrollableColumnWithStaticImages(count = 10)
        val twoGroupedExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, twoGroupedOuter, tenImageSlot, slotCount = 3),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val twoGroupedCounts = twoGroupedExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        assertEquals(listOf(10, 6, 10), twoGroupedCounts)
        for (start in 0..twoGroupedCounts.size - 2) {
            assertTrue(2 * twoGroupedCounts.subList(start, start + 2).sum() <= MAX_IMAGE_NODES_PER_LAYOUT)
        }
    }

    @Test
    fun `mutually exclusive When distributions keep full budget while overlapping breakpoints multiply`() {
        val baseResponse = loadBaseResponse()
        val oneByOneJson =
            """{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val slotSchema = scrollableColumnWithStaticImages(count = MAX_IMAGE_NODES_PER_LAYOUT)

        val exclusiveOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[""" +
                """${breakpointWhenJson("is", "mobile", oneByOneJson)},""" +
                """${breakpointWhenJson("is", "desktop", oneByOneJson)}]}}""",
        )
        val exclusiveExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, exclusiveOuter, slotSchema, slotCount = 2),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val exclusiveCounts = exclusiveExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT, MAX_IMAGE_NODES_PER_LAYOUT), exclusiveCounts)

        val overlappingOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[""" +
                """${breakpointWhenJson("is-not", "mobile", oneByOneJson)},""" +
                """${breakpointWhenJson("is", "desktop", oneByOneJson)}]}}""",
        )
        val overlappingExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, overlappingOuter, slotSchema, slotCount = 2),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val overlappingCounts = overlappingExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT / 2, MAX_IMAGE_NODES_PER_LAYOUT / 2), overlappingCounts)
    }

    @Test
    fun `animated outgoing When breakpoint branch counts alongside incoming distribution`() {
        val baseResponse = loadBaseResponse()
        val oneByOneJson =
            """{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val slotSchema = scrollableColumnWithStaticImages(count = MAX_IMAGE_NODES_PER_LAYOUT)

        val exitTransition = """{"outTransition":[{"type":"FadeOut","settings":{"duration":300}}]}"""
        val animatedOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[""" +
                """${breakpointWhenJson("is", "mobile", oneByOneJson, transitionJson = exitTransition)},""" +
                """${breakpointWhenJson("is", "desktop", oneByOneJson)}]}}""",
        )
        val animatedExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, animatedOuter, slotSchema, slotCount = 2),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val animatedCounts = animatedExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT / 2, MAX_IMAGE_NODES_PER_LAYOUT / 2), animatedCounts)

        val enterOnlyTransition = """{"inTransition":[{"type":"FadeIn","settings":{"duration":300}}]}"""
        val enterOnlyOuter = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[""" +
                """${breakpointWhenJson("is", "mobile", oneByOneJson, transitionJson = enterOnlyTransition)},""" +
                """${breakpointWhenJson("is", "desktop", oneByOneJson, transitionJson = enterOnlyTransition)}]}}""",
        )
        val enterOnlyExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, enterOnlyOuter, slotSchema, slotCount = 2),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val enterOnlyCounts = enterOnlyExperience.plugins.first().slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT, MAX_IMAGE_NODES_PER_LAYOUT), enterOnlyCounts)
    }

    @Test
    fun `sibling When branches with positive exit transition share parent image budget`() {
        val baseResponse = loadBaseResponse()
        val exitTransition = """{"outTransition":[{"type":"FadeOut","settings":{"duration":300}}]}"""
        val longExitTransition = """{"outTransition":[{"type":"FadeOut","settings":{"duration":2147483647}}]}"""
        val lightImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/animated-light-$index.png")
        }.joinToString(",")
        val darkImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/animated-dark-$index.png")
        }.joinToString(",")
        val animatedDarkModeSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[""" +
                """{"type":"When","node":{"predicates":[{"type":"DarkMode","predicate":{"condition":"is","value":false}}],"transition":$exitTransition,"children":[$lightImages]}},""" +
                """{"type":"When","node":{"predicates":[{"type":"DarkMode","predicate":{"condition":"is","value":true}}],"transition":$exitTransition,"children":[$darkImages]}}""" +
                """]}}""",
        )
        val darkModeExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, animatedDarkModeSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val darkModeColumn = darkModeExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val darkModeBranchCounts = darkModeColumn.children
            .filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
            .map { branch -> branch.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT, 0), darkModeBranchCounts)

        val animatedCustomStateSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[""" +
                """{"type":"When","node":{"predicates":[{"type":"CustomState","predicate":{"key":"tab","condition":"is","value":1}}],"transition":$longExitTransition,"children":[$lightImages]}},""" +
                """{"type":"When","node":{"predicates":[{"type":"CustomState","predicate":{"key":"tab","condition":"is","value":2}}],"transition":$longExitTransition,"children":[$darkImages]}}""" +
                """]}}""",
        )
        val customStateExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, animatedCustomStateSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val customStateColumn = customStateExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val customStateBranchCounts = customStateColumn.children
            .filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
            .map { branch -> branch.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT, 0), customStateBranchCounts)
    }

    @Test
    fun `sibling When branches with enter-only or zero-duration exit transition keep mutually exclusive image budgets`() {
        val baseResponse = loadBaseResponse()
        val enterOnlyTransition = """{"inTransition":[{"type":"FadeIn","settings":{"duration":300}}]}"""
        val zeroExitTransition = """{"outTransition":[{"type":"FadeOut","settings":{"duration":0}}]}"""
        val negativeExitTransition = """{"outTransition":[{"type":"FadeOut","settings":{"duration":-100}}]}"""
        val lightImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/enter-only-light-$index.png")
        }.joinToString(",")
        val darkImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/enter-only-dark-$index.png")
        }.joinToString(",")

        val enterOnlySchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[""" +
                """{"type":"When","node":{"predicates":[{"type":"DarkMode","predicate":{"condition":"is","value":false}}],"transition":$enterOnlyTransition,"children":[$lightImages]}},""" +
                """{"type":"When","node":{"predicates":[{"type":"DarkMode","predicate":{"condition":"is","value":true}}],"transition":$enterOnlyTransition,"children":[$darkImages]}}""" +
                """]}}""",
        )
        val enterOnlyExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, enterOnlySchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val enterOnlyColumn = enterOnlyExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val enterOnlyBranchCounts = enterOnlyColumn.children
            .filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
            .map { branch -> branch.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT, MAX_IMAGE_NODES_PER_LAYOUT), enterOnlyBranchCounts)

        val zeroExitSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[""" +
                """{"type":"When","node":{"predicates":[{"type":"CustomState","predicate":{"key":"tab","condition":"is","value":1}}],"transition":$zeroExitTransition,"children":[$lightImages]}},""" +
                """{"type":"When","node":{"predicates":[{"type":"CustomState","predicate":{"key":"tab","condition":"is","value":2}}],"transition":$negativeExitTransition,"children":[$darkImages]}}""" +
                """]}}""",
        )
        val zeroExitExperience = ExperienceModelMapperImpl(
            null,
            replaceFirstSlotSchema(baseResponse, zeroExitSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val zeroExitColumn = zeroExitExperience.plugins.first().slots.first().layoutVariant
            ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
        val zeroExitBranchCounts = zeroExitColumn.children
            .filterIsInstance<LayoutSchemaUiModel.WhenUiModel>()
            .map { branch -> branch.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size }
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT, MAX_IMAGE_NODES_PER_LAYOUT), zeroExitBranchCounts)
    }

    @Test
    fun `wrap-content CloseButton with resting background adds fallback when sizing child image is omitted`() {
        val baseResponse = loadBaseResponse()
        val carouselJson = """{"type":"CarouselDistribution","node":{"viewableItems":[9],"peekThroughSize":[]}}"""
        val outerSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$carouselJson]}}""",
        )
        val bg =
            """{"backgroundImage":{"url":{"light":"https://example.com/close-bg.png"},"scaleType":"fit","position":"center"}}"""
        val closeImage = staticImageJson("https://example.com/close-fg.png")
        val slotContentImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/slot-$index.png")
        }

        val wrapContentStyles = """{"elements":{"own":[{"default":{"background":$bg}}]}}"""
        val wrapContentCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$wrapContentStyles,"children":[$closeImage]}}"""
        val wrapContentSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + wrapContentCloseJson).joinToString(",")),
        )
        val wrapContentExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, outerSchema, wrapContentSchema, slotCount = 10),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastWrapClose = (
            wrapContentExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertTrue(lastWrapClose.ownModifiers?.firstOrNull()?.default?.backgroundImage != null)
        assertTrue(lastWrapClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().isEmpty())
        assertEquals(
            listOf("Close"),
            lastWrapClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().map { it.value },
        )

        val fixedDim = """{"width":{"type":"fixed","value":"24"},"height":{"type":"fixed","value":"24"}}"""
        val fixedStyles = """{"elements":{"own":[{"default":{"dimension":$fixedDim,"background":$bg}}]}}"""
        val fixedCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$fixedStyles,"children":[$closeImage]}}"""
        val fixedSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + fixedCloseJson).joinToString(",")),
        )
        val fixedExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, outerSchema, fixedSchema, slotCount = 10),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastFixedClose = (
            fixedExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertTrue(lastFixedClose.ownModifiers?.firstOrNull()?.default?.backgroundImage != null)
        assertTrue(lastFixedClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().isEmpty())
        assertTrue(lastFixedClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().isEmpty())

        val darkOnlyBg =
            """{"backgroundImage":{"url":{"light":"","dark":"https://example.com/close-bg-dark.png"},"scaleType":"fit","position":"center"}}"""
        val darkOnlyStyles = """{"elements":{"own":[{"default":{"dimension":$fixedDim,"background":$darkOnlyBg}}]}}"""
        val darkOnlyCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$darkOnlyStyles,"children":[$closeImage]}}"""
        val darkOnlySchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + darkOnlyCloseJson).joinToString(",")),
        )
        val darkOnlyExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, outerSchema, darkOnlySchema, slotCount = 10),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastDarkOnlyClose = (
            darkOnlyExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertTrue(lastDarkOnlyClose.ownModifiers?.firstOrNull()?.default?.backgroundImage != null)
        assertTrue(lastDarkOnlyClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().isEmpty())
        assertEquals(
            listOf("Close"),
            lastDarkOnlyClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().map { it.value },
        )
    }

    @Test
    fun `CloseButton adds fallback when retained child image leaves a theme uncovered`() {
        val baseResponse = loadBaseResponse()
        val carouselJson = """{"type":"CarouselDistribution","node":{"viewableItems":[5],"peekThroughSize":[]}}"""
        val carouselOuterSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$carouselJson]}}""",
        )
        val imageStyles = """{"elements":{"own":[{"default":{"image":{"scale":"crop"}}}]}}"""
        val lightOnlyBlankDark =
            """{"type":"StaticImage","node":{"url":{"light":"https://example.com/close-light.png","dark":""},"styles":$imageStyles}}"""
        val darkOnly =
            """{"type":"StaticImage","node":{"url":{"light":"","dark":"https://example.com/close-dark.png"},"styles":$imageStyles}}"""
        val lightWithNullDark =
            """{"type":"StaticImage","node":{"url":{"light":"https://example.com/close-shared.png"},"styles":$imageStyles}}"""
        val slotContentImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/slot-$index.png")
        }

        // Six-slot carousel window grants one reserved close image per slot: retaining light-only (dark="") omits
        // dark-only, leaving dark mode uncovered, so the bundled Close fallback is added.
        val splitThemeCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","children":[$lightOnlyBlankDark,$darkOnly]}}"""
        val splitThemeSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + splitThemeCloseJson).joinToString(",")),
        )
        val splitThemeExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, carouselOuterSchema, splitThemeSchema, slotCount = 6),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val splitThemeClose = (
            splitThemeExperience.plugins.first().slots.first().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertEquals(1, splitThemeClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size)
        assertEquals(
            listOf("Close"),
            splitThemeClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().map { it.value },
        )

        // When dark is null (omitted), ImageComponent falls back to lightUrl in dark mode, so no fallback icon is added.
        val nullDarkCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","children":[$lightWithNullDark,$darkOnly]}}"""
        val nullDarkSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + nullDarkCloseJson).joinToString(",")),
        )
        val nullDarkExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, carouselOuterSchema, nullDarkSchema, slotCount = 6),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val nullDarkClose = (
            nullDarkExperience.plugins.first().slots.first().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertEquals(1, nullDarkClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size)
        assertTrue(nullDarkClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().isEmpty())

        // When both light-only and dark-only images are retained alongside an omitted third image, both themes are covered.
        val groupedJson =
            """{"type":"GroupedDistribution","node":{"viewableItems":[1],"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val groupedOuterSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$groupedJson]}}""",
        )
        val extraImage = staticImageJson("https://example.com/close-extra.png")
        val pairedThemesCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","children":[$lightOnlyBlankDark,$darkOnly,$extraImage]}}"""
        val pairedThemesSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + pairedThemesCloseJson).joinToString(",")),
        )
        val pairedThemesExperience = ExperienceModelMapperImpl(
            null,
            responseWithDistributionAndSlots(baseResponse, groupedOuterSchema, pairedThemesSchema, slotCount = 1),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val pairedThemesClose = (
            pairedThemesExperience.plugins.first().slots.first().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertEquals(2, pairedThemesClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size)
        assertTrue(pairedThemesClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().isEmpty())
    }

    @Test
    fun `CloseButton ignores background on unrendered empty BasicText child in late carousel slot`() {
        val baseResponse = loadBaseResponse()
        val carouselJson = """{"type":"CarouselDistribution","node":{"viewableItems":[9],"peekThroughSize":[]}}"""
        val carouselOuterSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[$carouselJson]}}""",
        )
        val slotContentImages = List(MAX_IMAGE_NODES_PER_LAYOUT) { index ->
            staticImageJson("https://example.com/slot-$index.png")
        }
        val closeForegroundImage = staticImageJson("https://example.com/close-fg.png")
        val earlyCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","children":[$closeForegroundImage]}}"""
        val earlySlotSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + earlyCloseJson).joinToString(",")),
        )

        val fixedDim = """{"width":{"type":"fixed","value":"24"},"height":{"type":"fixed","value":"24"}}"""
        val lightOnlyBg =
            """{"backgroundImage":{"url":{"light":"https://example.com/close-light-bg.png","dark":""},"scaleType":"fit","position":"center"}}"""
        val darkOnlyBg =
            """{"backgroundImage":{"url":{"light":"","dark":"https://example.com/close-dark-bg.png"},"scaleType":"fit","position":"center"}}"""
        val lightButtonStyles = """{"elements":{"own":[{"default":{"dimension":$fixedDim,"background":$lightOnlyBg}}]}}"""
        val darkChildStyles = """{"elements":{"own":[{"default":{"dimension":$fixedDim,"background":$darkOnlyBg}}]}}"""

        fun buildLateSlotResponse(lateSlotSchema: LayoutSchemaModel): SelectResponse {
            val baseWithSlots = responseWithDistributionAndSlots(
                baseResponse = baseResponse,
                outerLayout = carouselOuterSchema,
                slotSchema = earlySlotSchema,
                slotCount = 10,
            )
            return baseWithSlots.copy(
                plugins = baseWithSlots.plugins?.map { selectPlugin ->
                    val plugin = selectPlugin.plugin ?: return@map selectPlugin
                    val config = plugin.config ?: return@map selectPlugin
                    val updatedSlots = config.slots.mapIndexed { index, slot ->
                        if (index == config.slots.lastIndex) {
                            slot.copy(layoutVariant = slot.layoutVariant?.copy(layoutVariantSchema = lateSlotSchema))
                        } else {
                            slot
                        }
                    }
                    selectPlugin.copy(plugin = plugin.copy(config = config.copy(slots = updatedSlots)))
                },
            )
        }

        val emptyBasicTextWithDarkBg =
            """{"type":"BasicText","node":{"value":"","styles":$darkChildStyles}}"""
        val emptyTextCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$lightButtonStyles,""" +
                """"children":[$emptyBasicTextWithDarkBg,$closeForegroundImage]}}"""
        val emptyTextLateSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + emptyTextCloseJson).joinToString(",")),
        )
        val emptyTextExperience = ExperienceModelMapperImpl(
            null,
            buildLateSlotResponse(emptyTextLateSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastEmptyTextClose = (
            emptyTextExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertEquals(
            "https://example.com/close-light-bg.png",
            lastEmptyTextClose.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
        assertEquals(
            "https://example.com/close-dark-bg.png",
            lastEmptyTextClose.children.filterIsInstance<LayoutSchemaUiModel.BasicTextUiModel>()
                .single().ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.dark,
        )
        assertTrue(lastEmptyTextClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().isEmpty())
        assertEquals(
            listOf("Close"),
            lastEmptyTextClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().map { it.value },
        )

        val catalogEmptyDefaultBasicTextWithDarkBg =
            """{"type":"BasicText","node":{"value":"%^DATA.catalogRuntime.closeLabel|^%","styles":$darkChildStyles}}"""
        val catalogEmptyDefaultCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$lightButtonStyles,""" +
                """"children":[$catalogEmptyDefaultBasicTextWithDarkBg,$closeForegroundImage]}}"""
        val catalogEmptyDefaultLateSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + catalogEmptyDefaultCloseJson).joinToString(",")),
        )
        val catalogEmptyDefaultExperience = ExperienceModelMapperImpl(
            null,
            buildLateSlotResponse(catalogEmptyDefaultLateSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastCatalogEmptyDefaultClose = (
            catalogEmptyDefaultExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        val catalogBasicText = lastCatalogEmptyDefaultClose.children
            .filterIsInstance<LayoutSchemaUiModel.BasicTextUiModel>()
            .single()
        assertEquals(
            "https://example.com/close-dark-bg.png",
            catalogBasicText.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.dark,
        )
        assertTrue(lastCatalogEmptyDefaultClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().isEmpty())
        assertEquals(
            listOf("Close"),
            lastCatalogEmptyDefaultClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().map { it.value },
        )

        val catalogEmptyDefaultRichTextWithDarkBg =
            """{"type":"RichText","node":{"value":"%^DATA.catalogRuntime.closeLabel|^%","styles":$darkChildStyles}}"""
        val catalogEmptyDefaultRichCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$lightButtonStyles,""" +
                """"children":[$catalogEmptyDefaultRichTextWithDarkBg,$closeForegroundImage]}}"""
        val catalogEmptyDefaultRichLateSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + catalogEmptyDefaultRichCloseJson).joinToString(",")),
        )
        val catalogEmptyDefaultRichExperience = ExperienceModelMapperImpl(
            null,
            buildLateSlotResponse(catalogEmptyDefaultRichLateSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastCatalogEmptyDefaultRichClose = (
            catalogEmptyDefaultRichExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertTrue(
            lastCatalogEmptyDefaultRichClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().isEmpty(),
        )
        assertEquals(
            listOf("Close"),
            lastCatalogEmptyDefaultRichClose.children
                .filterIsInstance<LayoutSchemaUiModel.IconUiModel>()
                .map { it.value },
        )

        val catalogNonEmptyDefaultBasicTextWithDarkBg =
            """{"type":"BasicText","node":{"value":"%^DATA.catalogRuntime.closeLabel|Dismiss^%",""" +
                """"styles":$darkChildStyles}}"""
        val catalogNonEmptyDefaultCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$lightButtonStyles,""" +
                """"children":[$catalogNonEmptyDefaultBasicTextWithDarkBg,$closeForegroundImage]}}"""
        val catalogNonEmptyDefaultLateSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + catalogNonEmptyDefaultCloseJson).joinToString(",")),
        )
        val catalogNonEmptyDefaultExperience = ExperienceModelMapperImpl(
            null,
            buildLateSlotResponse(catalogNonEmptyDefaultLateSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastCatalogNonEmptyDefaultClose = (
            catalogNonEmptyDefaultExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertTrue(
            lastCatalogNonEmptyDefaultClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().isEmpty(),
        )
        assertTrue(
            lastCatalogNonEmptyDefaultClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().isEmpty(),
        )

        val renderedColumnWithDarkBg =
            """{"type":"Column","node":{"styles":$darkChildStyles,"children":[]}}"""
        val renderedChildCloseJson =
            """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":$lightButtonStyles,""" +
                """"children":[$renderedColumnWithDarkBg,$closeForegroundImage]}}"""
        val renderedChildLateSchema = json.decodeFromString<LayoutSchemaModel>(
            scrollableColumnJson((slotContentImages + renderedChildCloseJson).joinToString(",")),
        )
        val renderedChildExperience = ExperienceModelMapperImpl(
            null,
            buildLateSlotResponse(renderedChildLateSchema),
            DataBindingImpl(),
        ).transformResponse().getOrThrow()
        val lastRenderedChildClose = (
            renderedChildExperience.plugins.first().slots.last().layoutVariant
                ?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            ).children.filterIsInstance<LayoutSchemaUiModel.CloseButtonUiModel>().single()
        assertEquals(
            "https://example.com/close-light-bg.png",
            lastRenderedChildClose.ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.light,
        )
        assertEquals(
            "https://example.com/close-dark-bg.png",
            lastRenderedChildClose.children.filterIsInstance<LayoutSchemaUiModel.ColumnUiModel>()
                .single().ownModifiers?.firstOrNull()?.default?.backgroundImage?.url?.dark,
        )
        assertTrue(lastRenderedChildClose.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().isEmpty())
        assertTrue(lastRenderedChildClose.children.filterIsInstance<LayoutSchemaUiModel.IconUiModel>().isEmpty())
    }

    @Test
    fun `grouped distribution with viewableItems of one grants each slot remaining budget after outer layout`() {
        val baseResponse = loadBaseResponse()
        val outerImages = List(4) { index ->
            staticImageJson("https://example.com/outer-grouped-$index.png")
        }
        val groupedJson =
            """{"type":"GroupedDistribution","node":{"viewableItems":[1],"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val outerSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[${(outerImages + groupedJson).joinToString(",")}]}}""",
        )
        val slotSchema = scrollableColumnWithStaticImages(count = MAX_IMAGE_NODES_PER_LAYOUT)
        val response = responseWithDistributionAndSlots(
            baseResponse = baseResponse,
            outerLayout = outerSchema,
            slotSchema = slotSchema,
            slotCount = 2,
        )

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val plugin = experience.plugins.first()
        val outerColumn = plugin.outerLayoutSchema as LayoutSchemaUiModel.ColumnUiModel
        val outerMappedImages = outerColumn.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        val slotImageCounts = plugin.slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }

        assertEquals(4, outerMappedImages)
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT - 4, MAX_IMAGE_NODES_PER_LAYOUT - 4), slotImageCounts)
    }

    @Test
    fun `one-by-one distribution charges outer layout images against each slot budget`() {
        val baseResponse = loadBaseResponse()
        val outerImages = List(6) { index ->
            staticImageJson("https://example.com/outer-onebyone-$index.png")
        }
        val oneByOneJson =
            """{"type":"OneByOneDistribution","node":{"transition":{"type":"FadeInOut","settings":{"duration":0}}}}"""
        val outerSchema = json.decodeFromString<LayoutSchemaModel>(
            """{"type":"Column","node":{"children":[${(outerImages + oneByOneJson).joinToString(",")}]}}""",
        )
        val slotSchema = scrollableColumnWithStaticImages(count = MAX_IMAGE_NODES_PER_LAYOUT)
        val response = responseWithDistributionAndSlots(
            baseResponse = baseResponse,
            outerLayout = outerSchema,
            slotSchema = slotSchema,
            slotCount = 2,
        )

        val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
        val plugin = experience.plugins.first()
        val outerColumn = plugin.outerLayoutSchema as LayoutSchemaUiModel.ColumnUiModel
        val outerMappedImages = outerColumn.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        val slotImageCounts = plugin.slots.map { slot ->
            val column = slot.layoutVariant?.layoutVariantSchema as LayoutSchemaUiModel.ColumnUiModel
            column.children.filterIsInstance<LayoutSchemaUiModel.ImageUiModel>().size
        }

        assertEquals(6, outerMappedImages)
        assertEquals(listOf(MAX_IMAGE_NODES_PER_LAYOUT - 6, MAX_IMAGE_NODES_PER_LAYOUT - 6), slotImageCounts)
    }

    @Test
    fun `four-slot carousel snapshot fixtures retain all mapped image nodes on the fourth slot`() {
        val fixtures = listOf(
            "EmbeddedCarousel.json",
            "OverlayCarousel.json",
            "BottomSheetCarousel.json",
        )
        for (fixture in fixtures) {
            val rawJson = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", fixture)
            val response = json.decodeFromString<SelectResponse>(rawJson)
            val experience = ExperienceModelMapperImpl(null, response, DataBindingImpl())
                .transformResponse()
                .getOrThrow()
            val slotImageCounts = experience.plugins.first().slots.map { slot ->
                countMappedImages(slot.layoutVariant?.layoutVariantSchema)
            }
            assertEquals(
                "$fixture should retain all mapped images across every carousel slot",
                List(4) { 6 },
                slotImageCounts,
            )
        }
    }

    private fun countMappedImages(node: LayoutSchemaUiModel?): Int = when (node) {
        null -> 0
        is LayoutSchemaUiModel.ImageUiModel -> 1
        is LayoutSchemaUiModel.ColumnUiModel -> node.children.sumOf(::countMappedImages)
        is LayoutSchemaUiModel.RowUiModel -> node.children.sumOf(::countMappedImages)
        is LayoutSchemaUiModel.BoxUiModel -> node.children.sumOf(::countMappedImages)
        is LayoutSchemaUiModel.WhenUiModel -> node.children.sumOf(::countMappedImages)
        is ButtonUiModel -> node.children.sumOf(::countMappedImages)
        else -> 0
    }

    private fun responseWithDistributionAndSlots(
        baseResponse: SelectResponse,
        outerLayout: LayoutSchemaModel,
        slotSchema: LayoutSchemaModel,
        slotCount: Int,
    ): SelectResponse {
        val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
            val plugin = selectPlugin.plugin ?: return@map selectPlugin
            val config = plugin.config ?: return@map selectPlugin
            val templateSlot = config.slots.first()
            val updatedSlots = List(slotCount) { index ->
                templateSlot.copy(
                    instanceGuid = "slot-$index",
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

    private fun breakpointWhenJson(
        condition: String,
        breakpoint: String,
        childrenJson: String,
        transitionJson: String? = null,
    ): String {
        val predicates = """[{"type":"Breakpoint","predicate":{"condition":"$condition","value":"$breakpoint"}}]"""
        val transitionField = transitionJson?.let { ""","transition":$it""" } ?: ""
        return """{"type":"When","node":{"predicates":$predicates$transitionField,"children":[$childrenJson]}}"""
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
