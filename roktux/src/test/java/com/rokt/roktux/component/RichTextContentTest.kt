package com.rokt.roktux.component

import android.content.res.Configuration
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.URLSpan
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.text.HtmlCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.uimodel.CreativeLink
import com.rokt.modelmapper.uimodel.CreativeModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.OfferModel
import com.rokt.modelmapper.uimodel.OpenLinks
import com.rokt.modelmapper.uimodel.TextUiTransform
import com.rokt.modelmapper.utils.CURRENT_POSITION_PLACEHOLDER
import com.rokt.modelmapper.utils.MAX_RENDERED_TEXT_LENGTH
import com.rokt.roktux.utils.getRichTextValue
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class RichTextContentTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `simple text can skip HTML parsing without changing the result`() {
        val values = listOf(
            "",
            "1",
            "Terms and conditions",
            "Offer 2 of 5!",
            "Read this (if needed).",
            "Café",
            "利用条件",
        )
        values.forEach { value ->
            val expected = HtmlCompat.fromHtml(value, HtmlCompat.FROM_HTML_MODE_COMPACT)
            val actual = requireNotNull(plainRichText(value))
            assertEquals(expected.toString(), actual.toString())
            assertTrue(actual.getSpans(0, actual.length, Any::class.java).isEmpty())
        }
    }

    @Test
    fun `simple emphasis matches the HTML converter`() {
        val values = listOf(
            "<b>Terms and conditions</b>",
            "<i>Read this (if needed).</i>",
            "<b>Offre réservée</b>",
            "Read <strong>the terms</strong> before continuing.",
            "<em>利用条件</em>を読む",
            "See <i>details</i>.",
            "<em>Terms</em> apply.",
        )
        values.forEach { value ->
            val expected = HtmlCompat.fromHtml(value, HtmlCompat.FROM_HTML_MODE_COMPACT)
            val actual = requireNotNull(simpleEmphasisRichText(value))
            assertEquals(expected.toString(), actual.toString())
            val expectedSpan = expected.getSpans(0, expected.length, Any::class.java).single() as StyleSpan
            val actualSpan = actual.getSpans(0, actual.length, Any::class.java).single() as StyleSpan
            assertEquals(expectedSpan.style, actualSpan.style)
            assertEquals(expected.getSpanStart(expectedSpan), actual.getSpanStart(actualSpan))
            assertEquals(expected.getSpanEnd(expectedSpan), actual.getSpanEnd(actualSpan))
            assertEquals(expected.getSpanFlags(expectedSpan), actual.getSpanFlags(actualSpan))
        }
    }

    @Test
    fun `plain HTTPS links match the Android HTML converter`() {
        val values = listOf(
            "<a href='https://example.com/terms'>Terms and conditions</a>",
            "<a href=\"https://example.com/help-center/offer_2\">Read this (if needed).</a>",
            "<a href='https://example.com/terms'>利用条件</a>",
            "Read <a href='https://example.com/terms'>the terms</a> before continuing.",
            "Read <a href='https://example.com/terms'>the terms</a>.",
            "<a href='https://example.com/terms'>Terms</a> apply.",
        )
        values.forEach { value ->
            val expected = HtmlCompat.fromHtml(value, HtmlCompat.FROM_HTML_MODE_COMPACT)
            val actual = requireNotNull(simpleLinkRichText(value))
            assertEquals(expected.toString(), actual.toString())
            val expectedSpan = expected.getSpans(0, expected.length, Any::class.java).single() as URLSpan
            val actualSpan = actual.getSpans(0, actual.length, Any::class.java).single() as URLSpan
            assertEquals(expectedSpan.url, actualSpan.url)
            assertEquals(expected.getSpanStart(expectedSpan), actual.getSpanStart(actualSpan))
            assertEquals(expected.getSpanEnd(expectedSpan), actual.getSpanEnd(actualSpan))
            assertEquals(expected.getSpanFlags(expectedSpan), actual.getSpanFlags(actualSpan))
        }
    }

    @Test
    fun `links with markup entities or additional attributes keep Android parsing`() {
        val values = listOf(
            "<a href='https://example.com/terms'><b>Terms</b></a>",
            "<a href='https://example.com/terms'>Terms &amp; conditions</a>",
            "<a href='https://example.com/terms?lang=en&amp;view=full'>Terms</a>",
            "<a href='https://example.com/terms' title='Terms'>Read terms</a>",
            "Read  <a href='https://example.com/terms'>Terms</a>",
            "<a href='https://example.com/terms'>Terms</a>  apply.",
            "<a href='https://example.com/terms'>Terms</a> &amp; conditions apply.",
        )
        values.forEach { value ->
            assertNull(simpleLinkRichText(value))
            val expected = HtmlCompat.fromHtml(value, HtmlCompat.FROM_HTML_MODE_COMPACT)
            val actual = parseRichTextHtml(value)
            assertEquals(expected.toString(), actual.toString())
            val expectedLink = expected.getSpans(0, expected.length, URLSpan::class.java).single()
            val actualLink = actual.getSpans(0, actual.length, URLSpan::class.java).single()
            assertEquals(expectedLink.url, actualLink.url)
            assertEquals(expected.getSpanStart(expectedLink), actual.getSpanStart(actualLink))
            assertEquals(expected.getSpanEnd(expectedLink), actual.getSpanEnd(actualLink))
        }
    }

    @Test
    fun `multiple links stay on the HTML converter`() {
        val html = "<a href='https://example.com/terms'>Terms</a> and <a href='https://example.com/help'>Help</a>"

        assertNull(simpleLinkRichText(html))
        val actual = parseRichTextHtml(html)
        assertEquals("Terms and Help", actual.toString())
        assertEquals(
            listOf("https://example.com/terms", "https://example.com/help"),
            actual.getSpans(0, actual.length, URLSpan::class.java).map { it.url },
        )
    }

    @Test
    fun `other markup entities and normalized whitespace still use the HTML converter`() {
        val values = listOf(
            "<b>Terms <i>apply</i></b>",
            "<a href='https://example.com/terms'>Terms</a>",
            "<b>Terms &amp; conditions</b>",
            "<i> Terms  apply </i>",
            "<b></b>",
            "Read  <strong>the terms</strong>.",
            "<em>Terms</em>  apply.",
            "See <em>our <b>terms</b></em>.",
            "Read <b>terms</b> and <i>conditions</i>.",
            "Terms &amp; conditions",
            " Terms  apply ",
            "Read\nthis",
            "Terms\u00a0apply",
            "Cafe\u0301",
        )
        values.forEach { value ->
            assertNull(plainRichText(value))
            assertNull(simpleEmphasisRichText(value))
            val expected = HtmlCompat.fromHtml(value, HtmlCompat.FROM_HTML_MODE_COMPACT)
            val actual = parseRichTextHtml(value)
            assertEquals(expected.toString(), actual.toString())
            assertEquals(
                expected.getSpans(0, expected.length, Any::class.java).map { it.javaClass },
                actual.getSpans(0, actual.length, Any::class.java).map { it.javaClass },
            )
        }
    }

    @Test
    fun `outer layout and offer links are prepared for the next position`() {
        val value = "<a href='https://example.com/terms/$CURRENT_POSITION_PLACEHOLDER'>Terms</a>"
        val initialHtml = "<a href='https://example.com/terms/1'>Terms</a>"
        val nextHtml = "<a href='https://example.com/terms/2'>Terms</a>"
        val richText = LayoutSchemaUiModel.RichTextUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            conditionalTransitionTextStyling = null,
            textStyles = null,
            linkStyles = null,
            openLinks = OpenLinks.Internally,
            value = BindData.Value(value),
        )
        val layout = LayoutSchemaUiModel.BoxUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            children = persistentListOf(richText),
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 2,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
        )
        val offerLink = richText.copy(
            value = BindData.Value("<a href='https://example.com/help/$CURRENT_POSITION_PLACEHOLDER'>Help</a>"),
        )
        val preparationParser = CountingParser()
        val prepared = prepareInitialRichText(layout, offerLink, offerState, preparationParser, nextOffer = offerLink)
        assertEquals(
            setOf(
                initialHtml,
                nextHtml,
                "<a href='https://example.com/help/1'>Help</a>",
                "<a href='https://example.com/help/2'>Help</a>",
            ),
            prepared.keys,
        )
        assertEquals(4, preparationParser.calls)

        val renderParser = CountingParser()
        val offerIndex = mutableStateOf(0)
        val clicks = mutableListOf<String>()
        lateinit var content: AnnotatedString
        composeTestRule.setContent {
            val state = offerState.copy(currentOfferIndex = offerIndex.value)
            val resolved = requireNotNull(richText.value.getRichTextValue(state, state.viewableItems))
            val rendered = rememberRichTextContent(
                html = resolved,
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.None,
                parseHtml = renderParser,
                preparedContent = prepared[resolved],
                onClick = { clicks.add(it) },
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            assertEquals("Terms", content.text)
            assertEquals(0, renderParser.calls)
            content.clickLink()
            offerIndex.value = 1
        }
        composeTestRule.runOnIdle {
            assertEquals("Terms", content.text)
            assertEquals(0, renderParser.calls)
            content.clickLink()
            assertEquals(listOf("https://example.com/terms/1", "https://example.com/terms/2"), clicks)
            offerIndex.value = 2
        }
        composeTestRule.runOnIdle {
            assertEquals("Terms", content.text)
            assertEquals(1, renderParser.calls)
            content.clickLink()
            assertEquals("https://example.com/terms/3", clicks.last())
        }
    }

    @Test
    fun `initial preparation includes the catalog fallback disclosure`() {
        val html = "<a href='https://example.com/terms'>Terms</a>"
        val disclosure = LayoutSchemaUiModel.RichTextUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            conditionalTransitionTextStyling = null,
            textStyles = null,
            linkStyles = null,
            openLinks = OpenLinks.Internally,
            value = BindData.Value(html),
        )
        val catalog = LayoutSchemaUiModel.CatalogCombinedCollectionUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            childrenByCatalogItem = persistentMapOf(1 to persistentListOf(disclosure)),
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 0,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
            activeCatalogItemIndex = 0,
        )
        val parser = CountingParser()

        val prepared = prepareInitialRichText(catalog, null, offerState, parser)

        assertEquals(listOf(disclosure), catalog.visibleChildren(offerState.activeCatalogItemIndex))
        assertEquals(setOf(html), prepared.keys)
        assertEquals(1, parser.calls)
    }

    @Test
    fun `plain labels do not take the last warmup slot from adjacent progress text`() {
        val first = "Read <a href='https://example.com/first'><b>first terms</b></a>"
        val nextTemplate = "Read <a href='https://example.com/next/$CURRENT_POSITION_PLACEHOLDER'><i>next terms</i></a>"
        val next = "Read <a href='https://example.com/next/1'><i>next terms</i></a>"
        fun disclosure(html: String) = LayoutSchemaUiModel.RichTextUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            conditionalTransitionTextStyling = null,
            textStyles = null,
            linkStyles = null,
            openLinks = OpenLinks.Internally,
            value = BindData.Value(html),
        )

        val visibleLabels = List(MAX_CACHED_RICH_TEXT_ENTRIES) { "Item ${it + 1}" }
        val visibleMarkup = List(MAX_CACHED_RICH_TEXT_ENTRIES - 2) { "<b>Item ${it + 1}</b>" }
        val currentChildren = persistentListOf(disclosure(first))
            .addAll(visibleLabels.map(::disclosure))
            .addAll(visibleMarkup.map(::disclosure))
        val catalog = LayoutSchemaUiModel.CatalogCombinedCollectionUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            childrenByCatalogItem = persistentMapOf(
                0 to currentChildren,
                1 to persistentListOf(disclosure(nextTemplate), disclosure("Next item")),
            ),
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 1,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
        )
        val preparationParser = CountingParser()
        val prepared = prepareInitialRichText(catalog, null, offerState, preparationParser)
        assertEquals(visibleMarkup.toSet() + first + next, prepared.keys)
        assertEquals(MAX_CACHED_RICH_TEXT_ENTRIES, preparationParser.calls)

        val renderParser = CountingParser()
        val selectedIndex = mutableStateOf(0)
        val offerIndex = mutableStateOf(0)
        val clicks = mutableListOf<String>()
        lateinit var content: AnnotatedString
        composeTestRule.setContent {
            val state = offerState.copy(
                activeCatalogItemIndex = selectedIndex.value,
                currentOfferIndex = offerIndex.value,
            )
            val node = catalog.visibleChildren(state.activeCatalogItemIndex).first() as LayoutSchemaUiModel.RichTextUiModel
            val resolved = requireNotNull(node.value.getRichTextValue(state, state.viewableItems))
            val rendered = rememberRichTextContent(
                html = resolved,
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.None,
                parseHtml = renderParser,
                preparedContent = prepared[resolved],
                onClick = { clicks.add(it) },
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            assertEquals("Read first terms", content.text)
            content.clickLink()
            selectedIndex.value = 1
        }
        composeTestRule.runOnIdle {
            assertEquals("Read next terms", content.text)
            assertEquals(0, renderParser.calls)
            content.clickLink()
            assertEquals(listOf("https://example.com/first", "https://example.com/next/1"), clicks)
            offerIndex.value = 1
        }
        composeTestRule.runOnIdle {
            assertEquals("Read next terms", content.text)
            assertEquals(1, renderParser.calls)
            content.clickLink()
            assertEquals("https://example.com/next/2", clicks.last())
        }
    }

    @Test
    fun `initial preparation and render cache skip oversized values and render them on demand`() {
        val atLimit = "<b>${"a".repeat(MAX_CACHED_RICH_TEXT_LENGTH - 7)}</b>"
        val oversized = "<b>${"b".repeat(MAX_CACHED_RICH_TEXT_LENGTH - 6)}</b>"
        assertEquals(MAX_CACHED_RICH_TEXT_LENGTH, atLimit.length)
        assertEquals(MAX_CACHED_RICH_TEXT_LENGTH + 1, oversized.length)

        val layout = LayoutSchemaUiModel.BoxUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            children = persistentListOf(richTextNode(atLimit), richTextNode(oversized)),
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 0,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
        )
        val preparationParser = CountingParser()
        val prepared = prepareInitialRichText(layout, null, offerState, preparationParser)

        assertEquals(setOf(atLimit), prepared.keys)
        assertEquals(1, preparationParser.calls)

        val cache = RichTextParseCache()
        val cacheParser = CountingParser()
        val cachedFirst = cache.getOrParse(atLimit, cacheParser)
        val cachedSecond = cache.getOrParse(atLimit, cacheParser)
        assertSame(cachedFirst, cachedSecond)
        assertEquals(1, cacheParser.calls)

        val oversizedFirst = cache.getOrParse(oversized, cacheParser)
        val oversizedSecond = cache.getOrParse(oversized, cacheParser)
        assertNotSame(oversizedFirst, oversizedSecond)
        assertEquals(3, cacheParser.calls)
        assertEquals(
            MAX_CACHED_RICH_TEXT_LENGTH - 6,
            oversizedSecond.transformText(TextUiTransform.None, TextUiTransform.None, Locale.ROOT).length,
        )
    }

    @Test
    fun `initial preparation caps retained entries at the cache budget and leaves overflow to rendering`() {
        val disclosures = List(MAX_CACHED_RICH_TEXT_ENTRIES + 3) { "<b>Disclosure ${it + 1}</b>" }
        val nextOfferHtml = "<b>Next offer disclosure</b>"
        val layout = LayoutSchemaUiModel.BoxUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            children = persistentListOf<LayoutSchemaUiModel>().addAll(disclosures.map(::richTextNode)),
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 1,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
        )
        val preparationParser = CountingParser()
        val prepared = prepareInitialRichText(
            layout,
            null,
            offerState,
            preparationParser,
            nextOffer = richTextNode(nextOfferHtml),
        )

        assertEquals(MAX_CACHED_RICH_TEXT_ENTRIES, prepared.size)
        assertEquals(MAX_CACHED_RICH_TEXT_ENTRIES, preparationParser.calls)
        assertFalse(nextOfferHtml in prepared)

        val overflowHtml = disclosures.first { it !in prepared }
        val renderParser = CountingParser()
        lateinit var content: AnnotatedString
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = overflowHtml,
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.None,
                parseHtml = renderParser,
                preparedContent = prepared[overflowHtml],
                onClick = {},
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            assertEquals(1, renderParser.calls)
            assertEquals(overflowHtml.removePrefix("<b>").removeSuffix("</b>"), content.text)
        }
    }

    @Test
    fun `adjacent warmup stops at the node budget and skips next offer when exhausted`() {
        val currentHtml = "<b>Current disclosure</b>"
        val atBudgetHtml = "<b>At node budget</b>"
        val beyondBudgetHtml = "<b>Beyond node budget</b>"
        val nextOfferHtml = "<b>Next offer disclosure</b>"
        val adjacentChildren = persistentListOf<LayoutSchemaUiModel>()
            .addAll(List(MAX_ADJACENT_RICH_TEXT_NODES - 2) { richTextNode("Plain label ${it + 1}") })
            .add(richTextNode(atBudgetHtml))
            .add(richTextNode(beyondBudgetHtml))
        val adjacentContainer = LayoutSchemaUiModel.BoxUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            children = adjacentChildren,
        )
        val catalog = LayoutSchemaUiModel.CatalogCombinedCollectionUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            childrenByCatalogItem = persistentMapOf(
                0 to persistentListOf(richTextNode(currentHtml)),
                1 to persistentListOf(adjacentContainer),
            ),
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 1,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
            activeCatalogItemIndex = 0,
        )
        val parser = CountingParser()
        val prepared = prepareInitialRichText(
            catalog,
            null,
            offerState,
            parser,
            nextOffer = richTextNode(nextOfferHtml),
        )

        assertEquals(setOf(currentHtml, atBudgetHtml), prepared.keys)
        assertEquals(2, parser.calls)
    }

    @Test
    fun `render cache evicts the least recently used entry at capacity`() {
        val cache = RichTextParseCache()
        val parser = CountingParser()
        val entries = List(MAX_CACHED_RICH_TEXT_ENTRIES) { "<b>Entry ${it + 1}</b>" }

        entries.forEach { cache.getOrParse(it, parser) }
        assertEquals(MAX_CACHED_RICH_TEXT_ENTRIES, parser.calls)

        // Touch the first entry so the second entry becomes least recently used.
        cache.getOrParse(entries[0], parser)
        assertEquals(MAX_CACHED_RICH_TEXT_ENTRIES, parser.calls)

        cache.getOrParse("<b>Entry overflow</b>", parser)
        assertEquals(MAX_CACHED_RICH_TEXT_ENTRIES + 1, parser.calls)

        cache.getOrParse(entries[0], parser)
        assertEquals(MAX_CACHED_RICH_TEXT_ENTRIES + 1, parser.calls)

        cache.getOrParse(entries[1], parser)
        assertEquals(MAX_CACHED_RICH_TEXT_ENTRIES + 2, parser.calls)
    }

    @Test
    fun `initial preparation uses rich text rendering for bound links and catalog values`() {
        val binding = DataBindingImpl()
        val offer = OfferModel(
            campaignId = "example",
            creative = CreativeModel(
                referralCreativeId = "example",
                instanceGuid = "example",
                token = "",
                responseOptions = persistentMapOf(),
                copy = persistentMapOf("note" to "Literal $CURRENT_POSITION_PLACEHOLDER"),
                images = persistentMapOf(),
                links = persistentMapOf(
                    "terms" to CreativeLink(
                        url = "https://example.com/?name=\"demo\"&sort=recent",
                        title = "Terms &amp; <2026>",
                    ),
                ),
                icons = persistentMapOf(),
            ),
            catalogItems = persistentListOf(),
        )
        val linkValue = binding.bindValue("<b>Read</b> %^DATA.creativeLink.terms^%", offerModel = offer)
        val catalogValue = binding.bindValue("<b>%^DATA.catalogRuntime.label | Fallback^%</b>", offerModel = offer)
        val literalPlaceholderValue = binding.bindValue("<b>%^DATA.creativeCopy.note^%</b>", offerModel = offer)
        val layout = LayoutSchemaUiModel.BoxUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            children = persistentListOf(
                richTextNode(linkValue),
                richTextNode(catalogValue),
                richTextNode(literalPlaceholderValue),
            ),
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 1,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
            catalogRuntimeData = persistentMapOf("label" to "Tea & biscuits"),
        )
        val expectedLink = requireNotNull(linkValue.getRichTextValue(offerState, offerState.viewableItems))
        val expectedCatalog = requireNotNull(catalogValue.getRichTextValue(offerState, offerState.viewableItems))
        val expectedLiteral = requireNotNull(
            literalPlaceholderValue.getRichTextValue(offerState, offerState.viewableItems),
        )
        assertEquals(
            "<b>Read</b> <a href=\"https://example.com/?name=&quot;demo&quot;&sort=recent\">Terms &amp; &lt;2026&gt;</a>",
            expectedLink,
        )
        assertEquals("<b>Tea &amp; biscuits</b>", expectedCatalog)
        assertEquals("<b>Literal $CURRENT_POSITION_PLACEHOLDER</b>", expectedLiteral)

        val parser = CountingParser()
        val prepared = prepareInitialRichText(layout, null, offerState, parser)

        assertEquals(setOf(expectedLink, expectedCatalog, expectedLiteral), prepared.keys)
        assertEquals(3, parser.calls)
    }

    @Test
    fun `adjacent warmup uses structured rich text render and skips catalog runtime slots`() {
        val binding = DataBindingImpl()
        val offer = OfferModel(
            campaignId = "example",
            creative = CreativeModel(
                referralCreativeId = "example",
                instanceGuid = "example",
                token = "",
                responseOptions = persistentMapOf(),
                copy = persistentMapOf(
                    "note" to "Literal $CURRENT_POSITION_PLACEHOLDER",
                    "literalCatalog" to "Literal DATA.catalogRuntime.label",
                    "large" to "&".repeat(MAX_CACHED_RICH_TEXT_LENGTH + 1),
                ),
                images = persistentMapOf(),
                links = persistentMapOf(
                    "terms" to CreativeLink(
                        url = "https://example.com/?name=\"demo\"&sort=recent",
                        title = "Terms &amp; <2026>",
                    ),
                ),
                icons = persistentMapOf(),
            ),
            catalogItems = persistentListOf(),
        )
        val adjacentLink = binding.bindValue("<b>Read</b> %^DATA.creativeLink.terms^%", offerModel = offer)
        val adjacentLiteral = binding.bindValue("<b>%^DATA.creativeCopy.note^%</b>", offerModel = offer)
        val adjacentLiteralCatalog = binding.bindValue("<b>%^DATA.creativeCopy.literalCatalog^%</b>", offerModel = offer)
        val adjacentAuthoredState = binding.bindValue("<b>Offer $CURRENT_POSITION_PLACEHOLDER</b>", offerModel = offer)
        val adjacentBoundCatalog = binding.bindValue(
            "<b>%^DATA.catalogRuntime.label | Fallback^%</b>",
            offerModel = offer,
        )
        val adjacentBareFallbackCatalog = binding.bindValue(
            "<b>%^DATA.catalogRuntime.label | DATA.creativeCopy.large^%</b>",
            offerModel = offer,
        ) as BindData.Value
        val adjacentEmptyKeyCatalog = binding.bindValue(
            "<b>%^DATA.catalogRuntime.%^DATA.creativeCopy.missing^%^%</b>",
            offerModel = offer,
        ) as BindData.Value
        val adjacentDirectCatalog = BindData.Value("<b>%^DATA.catalogRuntime.price | Free^%</b>")
        assertTrue(adjacentBareFallbackCatalog.text.length <= MAX_CACHED_RICH_TEXT_LENGTH)
        assertTrue((adjacentBoundCatalog as BindData.Value).hasCatalogRuntime())
        assertTrue(adjacentBareFallbackCatalog.hasCatalogRuntime())
        assertTrue(adjacentEmptyKeyCatalog.hasCatalogRuntime())
        assertTrue(adjacentDirectCatalog.hasCatalogRuntime())
        assertFalse((adjacentLiteralCatalog as BindData.Value).hasCatalogRuntime())
        val catalog = LayoutSchemaUiModel.CatalogCombinedCollectionUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            childrenByCatalogItem = persistentMapOf(
                0 to persistentListOf(richTextNode("<b>Current</b>")),
                1 to persistentListOf(
                    richTextNode(adjacentLink),
                    richTextNode(adjacentLiteral),
                    richTextNode(adjacentLiteralCatalog),
                    richTextNode(adjacentAuthoredState),
                    richTextNode(adjacentBoundCatalog),
                    richTextNode(adjacentBareFallbackCatalog),
                    richTextNode(adjacentEmptyKeyCatalog),
                    richTextNode(adjacentDirectCatalog),
                ),
            ),
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 1,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
            catalogRuntimeData = persistentMapOf("label" to "Tea & biscuits"),
            activeCatalogItemIndex = 0,
        )
        val expectedLink = requireNotNull(adjacentLink.getRichTextValue(offerState, offerState.viewableItems))
        val expectedLiteral = requireNotNull(adjacentLiteral.getRichTextValue(offerState, offerState.viewableItems))
        val expectedLiteralCatalog = requireNotNull(
            adjacentLiteralCatalog.getRichTextValue(offerState, offerState.viewableItems),
        )
        val expectedState = requireNotNull(adjacentAuthoredState.getRichTextValue(offerState, offerState.viewableItems))
        assertEquals(
            "<b>Read</b> <a href=\"https://example.com/?name=&quot;demo&quot;&sort=recent\">Terms &amp; &lt;2026&gt;</a>",
            expectedLink,
        )
        assertEquals("<b>Literal $CURRENT_POSITION_PLACEHOLDER</b>", expectedLiteral)
        assertEquals("<b>Literal DATA.catalogRuntime.label</b>", expectedLiteralCatalog)
        assertEquals("<b>Offer 1</b>", expectedState)

        val parser = CountingParser()
        val prepared = prepareInitialRichText(catalog, null, offerState, parser)

        assertEquals(
            setOf("<b>Current</b>", expectedLink, expectedLiteral, expectedLiteralCatalog, expectedState),
            prepared.keys,
        )
        assertEquals(5, parser.calls)
    }

    private fun richTextNode(html: String) = richTextNode(BindData.Value(html))

    private fun richTextNode(value: BindData) = LayoutSchemaUiModel.RichTextUiModel(
        ownModifiers = null,
        containerProperties = null,
        conditionalTransitionModifiers = null,
        conditionalTransitionTextStyling = null,
        textStyles = null,
        linkStyles = null,
        openLinks = OpenLinks.Internally,
        value = value,
    )

    @Test
    fun `separate render passes reuse parsed text without sharing links or callbacks`() {
        val html = mutableStateOf("<a href='https://example.com/terms'>Terms</a>")
        val parser = CountingParser()
        val cache = RichTextParseCache()
        val clicks = mutableListOf<String>()
        val content = arrayOfNulls<AnnotatedString>(2)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalRichTextParseCache provides cache) {
                repeat(content.size) { renderIndex ->
                    val rendered = rememberRichTextContent(
                        html = html.value,
                        fontSize = 16.sp,
                        urlSpanStyle = SpanStyle(),
                        textTransform = TextUiTransform.None,
                        linkTextTransform = TextUiTransform.None,
                        parseHtml = parser,
                        onClick = { clicks.add("$renderIndex: $it") },
                    )
                    SideEffect { content[renderIndex] = rendered }
                }
            }
        }
        composeTestRule.runOnIdle {
            assertEquals(1, parser.calls)
            assertEquals(listOf("Terms", "Terms"), content.map { it?.text })
            requireNotNull(content[0]).clickLink()
            html.value = "<a href='https://example.com/help'>Help</a>"
        }
        composeTestRule.runOnIdle {
            assertEquals(2, parser.calls)
            assertEquals(listOf("Help", "Help"), content.map { it?.text })
            requireNotNull(content[1]).clickLink()
            assertEquals(listOf("0: https://example.com/terms", "1: https://example.com/help"), clicks)
        }
    }

    @Test
    fun `changing the callback reuses content but clicks reach the latest callback`() {
        val clicks = mutableListOf<String>()
        val callback = mutableStateOf<(String) -> Unit>({ clicks.add("first: $it") })
        val parser = CountingParser()
        lateinit var content: AnnotatedString
        lateinit var original: AnnotatedString
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = "Read <a href='https://example.com/terms'>Terms</a>",
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.None,
                parseHtml = parser,
                onClick = callback.value,
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            original = content
            content.clickLink()
            callback.value = { clicks.add("second: $it") }
        }
        composeTestRule.runOnIdle {
            assertSame(original, content)
            assertEquals(1, parser.calls)
            content.clickLink()
            assertEquals(
                listOf("first: https://example.com/terms", "second: https://example.com/terms"),
                clicks,
            )
        }
    }

    @Test
    fun `style and casing changes reuse parsed HTML and update link content`() {
        val html = mutableStateOf("Read <a href='https://example.com/terms'>Terms</a>")
        val linkColor = mutableStateOf(Color.Blue)
        val linkTransform = mutableStateOf(TextUiTransform.Uppercase)
        val parser = CountingParser()
        lateinit var content: AnnotatedString
        lateinit var original: AnnotatedString
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = html.value,
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(color = linkColor.value),
                textTransform = TextUiTransform.None,
                linkTextTransform = linkTransform.value,
                parseHtml = parser,
                onClick = {},
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            original = content
            assertEquals(1, parser.calls)
            assertEquals("Read TERMS", content.text)
            assertEquals(Color.Blue, content.onlyLink().styles?.style?.color)
            linkColor.value = Color.Red
        }
        composeTestRule.runOnIdle {
            assertNotSame(original, content)
            assertEquals(1, parser.calls)
            assertEquals("Read TERMS", content.text)
            assertEquals(Color.Red, content.onlyLink().styles?.style?.color)
            assertEquals("https://example.com/terms", content.onlyLink().url)
            linkTransform.value = TextUiTransform.Lowercase
        }
        composeTestRule.runOnIdle {
            assertEquals("Read terms", content.text)
            assertEquals("https://example.com/terms", content.onlyLink().url)
            assertEquals(1, parser.calls)
            linkTransform.value = TextUiTransform.Uppercase
            html.value = "Read <a href='https://example.com/help'>Terms</a>"
        }
        composeTestRule.runOnIdle {
            assertEquals("Read TERMS", content.text)
            assertEquals("https://example.com/help", content.onlyLink().url)
            assertEquals(Color.Red, content.onlyLink().styles?.style?.color)
            assertEquals(2, parser.calls)
            html.value = "Read &amp; review <a href='https://example.com/help'><b><i>Help</i></b></a>"
        }
        composeTestRule.runOnIdle {
            assertEquals("Read & review HELP", content.text)
            val link = content.getLinkAnnotations(0, content.length).single()
            assertEquals("HELP", content.text.substring(link.start, link.end))
            assertEquals("https://example.com/help", content.onlyLink().url)
            assertEquals(Color.Red, content.onlyLink().styles?.style?.color)
            content.assertBoldItalicRange(link.start, link.end)
            assertEquals(3, parser.calls)
        }
    }

    @Test
    fun `nested spans preserve text and ranges when link casing changes only part of the text`() {
        lateinit var content: AnnotatedString
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = "Read <a href='https://example.com/terms'><b><i>TERMS</i></b> and help</a>",
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.Uppercase,
                onClick = {},
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            assertEquals("Read TERMS AND HELP", content.text)
            val link = content.getLinkAnnotations(0, content.length).single()
            assertEquals("TERMS AND HELP", content.text.substring(link.start, link.end))
            assertEquals("https://example.com/terms", content.onlyLink().url)
            content.assertBoldItalicRange(link.start, link.start + "TERMS".length)
        }
    }

    @Test
    fun `span casing preserves gaps between formatted text and links`() {
        lateinit var content: AnnotatedString
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = "Read <b>Help &amp; <i>Tips</i></b> or <a href='https://example.com/terms'>Terms</a>.",
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.Uppercase,
                onClick = {},
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            assertEquals("Read HELP & TIPS or TERMS.", content.text)
            val bold = content.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
            assertEquals("HELP & TIPS", content.text.substring(bold.start, bold.end))
            val italic = content.spanStyles.single { it.item.fontStyle == FontStyle.Italic }
            assertEquals("TIPS", content.text.substring(italic.start, italic.end))
            val link = content.getLinkAnnotations(0, content.length).single()
            assertEquals("TERMS", content.text.substring(link.start, link.end))
            assertEquals("https://example.com/terms", content.onlyLink().url)
        }
    }

    @Test
    fun `span capitalization preserves link ranges and starts a word at nested span boundaries`() {
        val html = "see inter<a href='https://example.com/terms'>nation<b>al terms</b> today</a> before lunch"
        val parsed = ParsedRichText(parseRichTextHtml(html))
        val text = parsed.transformText(TextUiTransform.None, TextUiTransform.Capitalize, Locale.ENGLISH)
        val content = parsed.toAnnotatedString(text, 16.sp, null) {}

        assertEquals("see interNationAl Terms Today before lunch", content.text)
        val bold = content.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("Al Terms", content.text.substring(bold.start, bold.end))
        val link = content.getLinkAnnotations(0, content.length).single()
        assertEquals("NationAl Terms Today", content.text.substring(link.start, link.end))
        assertEquals("https://example.com/terms", content.onlyLink().url)
    }

    @Test
    fun `ASCII span capitalization uses the requested locale`() {
        val parsed = ParsedRichText(parseRichTextHtml("visit <b>istanbul izmir</b> today"))
        val text = parsed.transformText(TextUiTransform.None, TextUiTransform.Capitalize, Locale.forLanguageTag("tr"))

        assertEquals("visit İstanbul İzmir today", text)
    }

    @Test
    fun `accented words are capitalized at link and nested style boundaries`() {
        val html = "un café, puis un <a href='https://example.com/menu'>d<b>éjeuner</b> à lyon</a> demain"
        val parsed = ParsedRichText(parseRichTextHtml(html))
        val text = parsed.transformText(TextUiTransform.None, TextUiTransform.Capitalize, Locale.FRENCH)
        val content = parsed.toAnnotatedString(text, 16.sp, null) {}

        assertEquals("un café, puis un DÉjeuner À Lyon demain", content.text)
        val bold = content.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("Éjeuner", content.text.substring(bold.start, bold.end))
        val link = content.getLinkAnnotations(0, content.length).single()
        assertEquals("DÉjeuner À Lyon", content.text.substring(link.start, link.end))
        assertEquals("https://example.com/menu", content.onlyLink().url)
    }

    @Test
    fun `span capitalization preserves expanding titlecase mappings`() {
        val parsed = ParsedRichText(parseRichTextHtml("<b>ﬀoo</b>"))
        val text = parsed.transformText(TextUiTransform.None, TextUiTransform.Capitalize, Locale.ENGLISH)

        assertEquals("Ffoo", text)
    }

    @Test
    fun `accented letters retain link and style ranges when uppercased`() {
        lateinit var content: AnnotatedString
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = "Leia <a href='https://example.com/menu'><b>Café</b> e chá</a> ou suco.",
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.Uppercase,
                onClick = {},
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            assertEquals("Leia CAFÉ E CHÁ ou suco.", content.text)
            val link = content.getLinkAnnotations(0, content.length).single()
            assertEquals("CAFÉ E CHÁ", content.text.substring(link.start, link.end))
            assertEquals("https://example.com/menu", content.onlyLink().url)
            val bold = content.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
            assertEquals("CAFÉ", content.text.substring(bold.start, bold.end))
        }
    }

    @Test
    fun `span casing preserves emoji and surrounding annotation offsets`() {
        val html = "see <a href='https://example.com/menu'><b>Café ☕️</b> and 🥐</a> nearby"
        val parsed = ParsedRichText(parseRichTextHtml(html))
        assertEquals(
            "SEE CAFÉ ☕️ AND 🥐 NEARBY",
            parsed.caseWithStableOffsets("see Café ☕️ and 🥐 nearby", TextUiTransform.Uppercase),
        )
        val text = parsed.transformText(TextUiTransform.None, TextUiTransform.Uppercase, Locale.ROOT)
        val content = parsed.toAnnotatedString(text, 16.sp, null) {}

        assertEquals("see CAFÉ ☕️ AND 🥐 nearby", content.text)
        val bold = content.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("CAFÉ ☕️", content.text.substring(bold.start, bold.end))
        val link = content.getLinkAnnotations(0, content.length).single()
        assertEquals("CAFÉ ☕️ AND 🥐", content.text.substring(link.start, link.end))
        assertEquals("https://example.com/menu", content.onlyLink().url)
    }

    @Test
    fun `Greek lowercasing respects span boundaries`() {
        lateinit var content: AnnotatedString
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = "ΔΟ<b>Σ</b>",
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.Lowercase,
                onClick = {},
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            assertEquals("ΔΟσ", content.text)
            val bold = content.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
            assertEquals("σ", content.text.substring(bold.start, bold.end))
        }
    }

    @Test
    fun `only styles used by annotations invalidate the rendered content`() {
        val html = mutableStateOf("Read <b>Help</b>")
        val fontSize = mutableStateOf(16.sp)
        val linkColor = mutableStateOf(Color.Blue)
        val parser = CountingParser()
        lateinit var content: AnnotatedString
        lateinit var original: AnnotatedString
        var relativeFontSize = 0f
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = html.value,
                fontSize = fontSize.value,
                urlSpanStyle = SpanStyle(color = linkColor.value),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.None,
                parseHtml = parser,
                onClick = {},
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            original = content
            fontSize.value = 20.sp
            linkColor.value = Color.Red
        }
        composeTestRule.runOnIdle {
            assertSame(original, content)
            assertEquals(1, parser.calls)
            html.value = "Read <big>Help</big>"
        }
        composeTestRule.runOnIdle {
            assertEquals("Read Help", content.text)
            relativeFontSize = content.spanStyles.single().item.fontSize.value
            fontSize.value = 24.sp
        }
        composeTestRule.runOnIdle {
            val size = content.spanStyles.single()
            assertEquals("Help", content.text.substring(size.start, size.end))
            assertTrue(size.item.fontSize.value > relativeFontSize)
            assertEquals(2, parser.calls)
        }
    }

    @Test
    fun `changing paragraph casing reuses parsed text and span ranges`() {
        val transform = mutableStateOf(TextUiTransform.None)
        val parser = CountingParser()
        lateinit var content: AnnotatedString
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = "Read <b><i>Help</i></b>",
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(),
                textTransform = transform.value,
                linkTextTransform = TextUiTransform.None,
                parseHtml = parser,
                onClick = {},
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            assertEquals("Read Help", content.text)
            content.assertBoldItalicRange(5, 9)
            assertEquals(1, parser.calls)
            assertEquals(1, parser.textReads)
            transform.value = TextUiTransform.Uppercase
        }
        composeTestRule.runOnIdle {
            assertEquals("READ HELP", content.text)
            content.assertBoldItalicRange(5, 9)
            assertEquals(1, parser.calls)
            assertEquals(1, parser.textReads)
        }
    }

    @Test
    fun `untransformed spans preserve rendered text and annotations`() {
        lateinit var content: AnnotatedString
        composeTestRule.setContent {
            val rendered = rememberRichTextContent(
                html = "Read &amp; review <a href='https://example.com/help'><b><i>Help</i></b></a>",
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(color = Color.Blue),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.None,
                onClick = {},
            )
            SideEffect { content = rendered }
        }
        composeTestRule.runOnIdle {
            assertEquals("Read & review Help", content.text)
            val link = content.getLinkAnnotations(0, content.length).single()
            assertEquals("Help", content.text.substring(link.start, link.end))
            assertEquals("https://example.com/help", content.onlyLink().url)
            assertEquals(Color.Blue, content.onlyLink().styles?.style?.color)
            content.assertBoldItalicRange(link.start, link.end)
        }
    }

    @Test
    fun `capitalization follows the process locale without parsing again`() {
        val originalLocale = Locale.getDefault()
        val originalDisplayLocale = Locale.getDefault(Locale.Category.DISPLAY)
        val originalFormatLocale = Locale.getDefault(Locale.Category.FORMAT)
        val turkish = Locale.forLanguageTag("tr")
        val configuration = mutableStateOf(Configuration().apply { setLocale(turkish) })
        val parser = CountingParser()
        lateinit var content: AnnotatedString
        try {
            Locale.setDefault(Locale.ENGLISH)
            composeTestRule.setContent {
                CompositionLocalProvider(LocalConfiguration provides configuration.value) {
                    val rendered = rememberRichTextContent(
                        html = "istanbul",
                        fontSize = 16.sp,
                        urlSpanStyle = SpanStyle(),
                        textTransform = TextUiTransform.Capitalize,
                        linkTextTransform = TextUiTransform.None,
                        parseHtml = parser,
                        onClick = {},
                    )
                    SideEffect { content = rendered }
                }
            }
            composeTestRule.runOnIdle {
                assertEquals("Istanbul", content.text)
                assertEquals(1, parser.calls)
                Locale.setDefault(turkish)
                configuration.value = Configuration()
            }
            composeTestRule.runOnIdle {
                assertEquals("İstanbul", content.text)
                assertEquals(1, parser.calls)
            }
        } finally {
            Locale.setDefault(originalLocale)
            Locale.setDefault(Locale.Category.DISPLAY, originalDisplayLocale)
            Locale.setDefault(Locale.Category.FORMAT, originalFormatLocale)
        }
    }

    @Test
    fun `oversized rich text HTML is bounded without splitting surrogate pairs or trailing tags`() {
        val longHtml = "<b>${"a".repeat(MAX_RICH_TEXT_HTML_LENGTH + 5_000)}</b>"
        val bounded = boundRichTextHtml(longHtml)
        assertEquals(MAX_RICH_TEXT_HTML_LENGTH, bounded.length)
        val parsed = parseRichTextHtml(longHtml)
        assertEquals(MAX_RICH_TEXT_HTML_LENGTH - 3, parsed.length)

        val emojiPrefix = "x".repeat(MAX_RICH_TEXT_HTML_LENGTH - 1)
        val splitSurrogate = "$emojiPrefix\uD83D\uDE00tail"
        val boundedSurrogate = boundRichTextHtml(splitSurrogate)
        assertEquals(MAX_RICH_TEXT_HTML_LENGTH - 1, boundedSurrogate.length)
        assertFalse(boundedSurrogate.last().isHighSurrogate())

        val trailingIncompleteTag = "${"a".repeat(MAX_RICH_TEXT_HTML_LENGTH - 5)}<a href='https://example.com'>link</a>"
        val boundedTag = boundRichTextHtml(trailingIncompleteTag)
        assertEquals("a".repeat(MAX_RICH_TEXT_HTML_LENGTH - 5), boundedTag)

        val splitEntity = "${"a".repeat(MAX_RICH_TEXT_HTML_LENGTH - 3)}&amp;tail"
        val boundedEntity = boundRichTextHtml(splitEntity)
        assertEquals("a".repeat(MAX_RICH_TEXT_HTML_LENGTH - 3), boundedEntity)
    }

    @Test
    fun `deeply nested inline tags and mismatched closing tags are bounded to max depth`() {
        val depth = MAX_RICH_TEXT_TAG_DEPTH + 120
        val nested = "<b>".repeat(depth) + "Terms" + "</b>".repeat(depth)
        val bounded = boundRichTextHtml(nested)
        val expected = "<b>".repeat(MAX_RICH_TEXT_TAG_DEPTH) + "Terms" + "</b>".repeat(MAX_RICH_TEXT_TAG_DEPTH)
        assertEquals(expected, bounded)

        val mismatched = "<b><i>".repeat(MAX_RICH_TEXT_TAG_DEPTH) +
            "</bogus>".repeat(MAX_RICH_TEXT_TAG_DEPTH) +
            "<b><i>".repeat(40) +
            "Payload" +
            "</i></b>".repeat(MAX_RICH_TEXT_TAG_DEPTH + 40)
        val boundedMismatched = boundRichTextHtml(mismatched)
        val expectedMismatched = "<b><i>".repeat(MAX_RICH_TEXT_TAG_DEPTH / 2) +
            "</bogus>".repeat(MAX_RICH_TEXT_TAG_DEPTH) +
            "Payload" +
            "</i></b>".repeat(MAX_RICH_TEXT_TAG_DEPTH / 2)
        assertEquals(expectedMismatched, boundedMismatched)

        val unquotedApostrophe = "<b title=x'y>hello</b>"
        assertEquals(unquotedApostrophe, boundRichTextHtml(unquotedApostrophe))
        val unquotedBypass = "<b title=x'y>" + "<b>".repeat(MAX_RICH_TEXT_TAG_DEPTH + 40) + "hi'>"
        assertEquals(MAX_RICH_TEXT_TAG_DEPTH, boundRichTextHtml(unquotedBypass).split("<b").size - 1)

        val unquotedSlashHref = "See <a href=https://example.com/>Terms</a> for details"
        assertEquals(unquotedSlashHref, boundRichTextHtml(unquotedSlashHref))
        val parsedUnquotedLink = ParsedRichText(parseRichTextHtml(unquotedSlashHref))
        val unquotedAnnotated = parsedUnquotedLink.toAnnotatedString(
            parsedUnquotedLink.transformText(TextUiTransform.None, TextUiTransform.None, Locale.ROOT),
            16.sp,
            SpanStyle(),
        ) {}
        val linkRange = unquotedAnnotated.getLinkAnnotations(0, unquotedAnnotated.length).single()
        assertEquals("Terms", unquotedAnnotated.text.substring(linkRange.start, linkRange.end))

        val misnested = "<b><i>one</b>two</i> three"
        assertEquals(misnested, boundRichTextHtml(misnested))

        val droppedSiblingAtMaxDepth = "<b></b>".repeat(MAX_RICH_TEXT_TAGS - MAX_RICH_TEXT_TAG_DEPTH) +
            "<div>".repeat(MAX_RICH_TEXT_TAG_DEPTH - 1) +
            "<p><p><a href='https://example.com/terms'>Terms</a></p></p>" +
            "</div>".repeat(MAX_RICH_TEXT_TAG_DEPTH - 1)
        val boundedDroppedSibling = boundRichTextHtml(droppedSiblingAtMaxDepth)
        assertFalse(boundedDroppedSibling.contains("<a "))
        assertFalse(boundedDroppedSibling.contains("</a>"))
        assertTrue(boundedDroppedSibling.contains("Terms"))
        assertFalse(ParsedRichText(parseRichTextHtml(droppedSiblingAtMaxDepth)).hasLinks)

        val siblingListAtMaxDepth = "<div>".repeat(MAX_RICH_TEXT_TAG_DEPTH - 2) +
            "<ul><li>First<li>Second<b>TooDeep</b></ul>" +
            "</div>".repeat(MAX_RICH_TEXT_TAG_DEPTH - 2)
        val expectedSiblingList = "<div>".repeat(MAX_RICH_TEXT_TAG_DEPTH - 2) +
            "<ul><li>First<li>SecondTooDeep</ul>" +
            "</div>".repeat(MAX_RICH_TEXT_TAG_DEPTH - 2)
        assertEquals(expectedSiblingList, boundRichTextHtml(siblingListAtMaxDepth))

        val oversizedNested = "<b><i>".repeat(800) + "a".repeat(MAX_CACHED_RICH_TEXT_LENGTH) + "</i></b>".repeat(800)
        assertTrue(oversizedNested.length > MAX_CACHED_RICH_TEXT_LENGTH)
        val parsed = ParsedRichText(parseRichTextHtml(oversizedNested))
        assertTrue(parsed.spanCount <= MAX_RICH_TEXT_SPANS)
        assertTrue(parsed.transformText(TextUiTransform.None, TextUiTransform.None, Locale.ROOT).isNotEmpty())
    }

    @Test
    fun `flat excess tags and retained spans are capped while preserving text and links`() {
        val manyTags = "<b>a</b>".repeat(MAX_RICH_TEXT_TAGS + 100)
        val bounded = boundRichTextHtml(manyTags)
        assertEquals(MAX_RICH_TEXT_TAGS, bounded.split("<b>").size - 1)
        assertEquals(MAX_RICH_TEXT_TAGS, bounded.split("</b>").size - 1)
        val parsedFromHtml = ParsedRichText(parseRichTextHtml(manyTags))
        assertEquals("a".repeat(MAX_RICH_TEXT_TAGS + 100), parsedFromHtml.transformText(TextUiTransform.None, TextUiTransform.None, Locale.ROOT))
        assertTrue(parsedFromHtml.spanCount <= MAX_RICH_TEXT_SPANS)

        val siblingParagraphs = "<p>Item".repeat(MAX_RICH_TEXT_TAG_DEPTH + 10) +
            "<p><a href='https://example.com/terms'>Terms</a>"
        assertTrue(ParsedRichText(parseRichTextHtml(siblingParagraphs)).hasLinks)

        val listParagraphs = "<ul>" + "<li><p>Item".repeat(MAX_RICH_TEXT_TAG_DEPTH + 10) +
            "<li><a href='https://example.com/terms'>Terms</a></ul>"
        assertTrue(ParsedRichText(parseRichTextHtml(listParagraphs)).hasLinks)

        val divParagraphs = "<div><p>Item</div>".repeat(MAX_RICH_TEXT_TAG_DEPTH + 10) +
            "<div><a href='https://example.com/terms'>Terms</a></div>"
        assertTrue(ParsedRichText(parseRichTextHtml(divParagraphs)).hasLinks)

        val definitionList = "<dl>" + "<dt>Term<dd><p>Definition".repeat(MAX_RICH_TEXT_TAG_DEPTH + 10) +
            "<dt>More<dd><a href='https://example.com/terms'>Terms</a></dl>"
        assertTrue(ParsedRichText(parseRichTextHtml(definitionList)).hasLinks)

        val boldThenLink = "<b>x</b>".repeat(MAX_RICH_TEXT_TAGS + 10) +
            "<a name='bookmark'>b</a>".repeat(MAX_RICH_TEXT_LINK_TAGS + 5) +
            "<a href='https://example.com/terms'>Terms</a>"
        assertTrue(ParsedRichText(parseRichTextHtml(boldThenLink)).hasLinks)

        val paragraphsBeyondBudget = "<b></b>".repeat(MAX_RICH_TEXT_TAGS) + "<p>First</p><p>Second<br>Third</p>"
        val parsedParagraphs = ParsedRichText(parseRichTextHtml(paragraphsBeyondBudget))
        assertEquals(
            "First\nSecond\nThird",
            parsedParagraphs.transformText(TextUiTransform.None, TextUiTransform.None, Locale.ROOT),
        )

        val paragraphsAcrossHrBeyondBudget = "<b></b>".repeat(MAX_RICH_TEXT_TAGS) + "<p>A</p><hr><p>B</p>"
        val parsedParagraphsAcrossHr = ParsedRichText(parseRichTextHtml(paragraphsAcrossHrBeyondBudget))
        assertEquals(
            "A\nB",
            parsedParagraphsAcrossHr.transformText(TextUiTransform.None, TextUiTransform.None, Locale.ROOT),
        )

        val paragraphsAcrossNonBreakTagAtDepth = "<b>".repeat(MAX_RICH_TEXT_TAG_DEPTH) +
            "<p>A</p></b><table><b><p>B</p></b></table>" +
            "</b>".repeat(MAX_RICH_TEXT_TAG_DEPTH - 1)
        val parsedParagraphsAcrossTable = ParsedRichText(parseRichTextHtml(paragraphsAcrossNonBreakTagAtDepth))
        assertEquals(
            "A\nB",
            parsedParagraphsAcrossTable.transformText(TextUiTransform.None, TextUiTransform.None, Locale.ROOT),
        )

        val linkedParagraphsBeyondBudget = "<b></b>".repeat(MAX_RICH_TEXT_TAGS) +
            "<p>First</p><p><a href='https://example.com/terms'>Second</a></p>"
        val parsedLinkedParagraphs = ParsedRichText(parseRichTextHtml(linkedParagraphsBeyondBudget))
        assertEquals(
            "First\nSecond",
            parsedLinkedParagraphs.transformText(TextUiTransform.None, TextUiTransform.None, Locale.ROOT),
        )
        assertTrue(parsedLinkedParagraphs.hasLinks)

        val splitEntityBeyondBudget = "<b></b>".repeat(MAX_RICH_TEXT_TAGS) + "&am<b></b>p;"
        val unboundedEntityText = HtmlCompat.fromHtml(
            splitEntityBeyondBudget,
            HtmlCompat.FROM_HTML_MODE_COMPACT,
        ).toString()
        val boundedEntityText = parseRichTextHtml(splitEntityBeyondBudget).toString()
        assertEquals("&amp;", unboundedEntityText)
        assertEquals(unboundedEntityText, boundedEntityText)

        val splitTagOpenerBeyondBudget = "<b></b>".repeat(MAX_RICH_TEXT_TAGS) + "a<<b></b>b>c"
        val unboundedTagOpenerText = HtmlCompat.fromHtml(
            splitTagOpenerBeyondBudget,
            HtmlCompat.FROM_HTML_MODE_COMPACT,
        ).toString()
        val boundedTagOpenerText = parseRichTextHtml(splitTagOpenerBeyondBudget).toString()
        assertEquals(unboundedTagOpenerText, boundedTagOpenerText)

        val text = "x".repeat(MAX_RICH_TEXT_SPANS + 200) + "Terms"
        val spanned = SpannableString(text)
        for (i in 0 until MAX_RICH_TEXT_SPANS + 200) {
            spanned.setSpan(StyleSpan(Typeface.BOLD), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        spanned.setSpan(
            URLSpan("https://example.com/terms"),
            text.length - 5,
            text.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        val parsed = ParsedRichText(spanned)
        assertEquals(MAX_RICH_TEXT_SPANS, parsed.spanCount)
        assertTrue(parsed.hasLinks)
        val annotated = parsed.toAnnotatedString(text, 16.sp, SpanStyle()) {}
        assertEquals("https://example.com/terms", annotated.onlyLink().url)
    }

    @Test
    fun `overlapping span fallback transforms coalesce ranges for expanding uppercase and capitalize`() {
        val expandingText = "straße ".repeat(500).trimEnd()
        val spanned = SpannableString(expandingText)
        for (i in 0 until MAX_RICH_TEXT_SPANS) {
            spanned.setSpan(StyleSpan(Typeface.BOLD), i, expandingText.length - i, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val parsed = ParsedRichText(spanned)
        val upper = parsed.transformText(TextUiTransform.None, TextUiTransform.Uppercase, Locale.ROOT)
        assertEquals(expandingText.uppercase(Locale.ROOT), upper)

        val content = parsed.toAnnotatedString(upper, 16.sp, null) {}
        assertEquals(upper, content.text)
        assertEquals(MAX_RICH_TEXT_SPANS, content.spanStyles.size)

        val nestedExpanding = ParsedRichText(
            parseRichTextHtml("see <a href='https://example.com/terms'>inter<b>ﬀoo</b></a> today"),
        )
        val capitalized = nestedExpanding.transformText(TextUiTransform.None, TextUiTransform.Capitalize, Locale.ENGLISH)
        assertEquals("see InterFfoo today", capitalized)
    }

    @Test
    fun `parseRichTextHtml caps oversized HTML at MAX_RENDERED_TEXT_LENGTH`() {
        val oversized = "<b>" + "a".repeat(MAX_RENDERED_TEXT_LENGTH + 2_000) + "</b>"

        val parsed = parseRichTextHtml(oversized)

        assertTrue(parsed.length <= MAX_RENDERED_TEXT_LENGTH)
    }

    @Test
    fun `rememberRichTextContent caps oversized HTML before invoking parseHtml`() {
        val oversized = "<b>" + "a".repeat(MAX_RENDERED_TEXT_LENGTH + 2_000) + "</b>"
        var observedLength = -1
        var rendered: AnnotatedString? = null

        composeTestRule.setContent {
            val content = rememberRichTextContent(
                html = oversized,
                fontSize = 16.sp,
                urlSpanStyle = SpanStyle(color = Color.Blue),
                textTransform = TextUiTransform.None,
                linkTextTransform = TextUiTransform.None,
                parseHtml = { input ->
                    observedLength = input.length
                    parseRichTextHtml(input)
                },
                onClick = {},
            )
            SideEffect { rendered = content }
        }
        composeTestRule.waitForIdle()

        assertTrue(observedLength in 1..MAX_RENDERED_TEXT_LENGTH)
        assertTrue(requireNotNull(rendered).length <= MAX_RENDERED_TEXT_LENGTH)
    }

    private fun AnnotatedString.assertBoldItalicRange(start: Int, end: Int) {
        val styles = spanStyles.filter { it.start == start && it.end == end }
        assertTrue(styles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(styles.any { it.item.fontStyle == FontStyle.Italic })
    }

    private class CountingParser : (String) -> Spanned {
        var calls = 0
            private set

        var textReads = 0
            private set

        override fun invoke(html: String): Spanned {
            calls++
            val parsed = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT)
            return object : Spanned by parsed {
                override fun toString(): String {
                    textReads++
                    return parsed.toString()
                }
            }
        }
    }

    private fun AnnotatedString.onlyLink() = getLinkAnnotations(0, length).single().item as LinkAnnotation.Url

    private fun AnnotatedString.clickLink() {
        val link = onlyLink()
        checkNotNull(link.linkInteractionListener).onClick(link)
    }
}
