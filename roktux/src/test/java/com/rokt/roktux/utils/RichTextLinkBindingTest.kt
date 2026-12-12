package com.rokt.roktux.utils

import android.graphics.Color
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import androidx.core.text.HtmlCompat
import androidx.core.text.getSpans
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.uimodel.CreativeLink
import com.rokt.modelmapper.uimodel.CreativeModel
import com.rokt.modelmapper.uimodel.OfferModel
import com.rokt.modelmapper.uimodel.OrderableWhenUiCondition
import com.rokt.modelmapper.uimodel.StringWhenUiCondition
import com.rokt.modelmapper.uimodel.WhenUiPredicate
import com.rokt.roktux.component.evaluatePredicates
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class RichTextLinkBindingTest {
    @Test
    fun `rich text escapes href and label delimiters without changing predicates`() {
        val rawLabel = "Terms &amp; conditions <2026>"
        val decodedUrl = "https://example.com/?name=\"demo\"&sort=recent"
        for (separator in listOf("&", "&amp;")) {
            val rawUrl = "https://example.com/?name=\"demo\"${separator}sort=recent"
            val rawText = "<b>Read</b> <a href=\"$rawUrl\">$rawLabel</a>"
            val bound = DataBindingImpl().bindValue(
                "<b>Read</b> %^DATA.creativeLink.terms^%",
                offerModel = offerWithLink(CreativeLink(rawUrl, rawLabel)),
            )

            assertEquals(rawText, bound.getValue(offerState, viewableItems = 1))
            assertTrue(
                evaluatePredicates(
                    predicates = persistentListOf(
                        WhenUiPredicate.PlaceholderTextValue(StringWhenUiCondition.Is, bound, rawText),
                        WhenUiPredicate.PlaceholderTextLength(OrderableWhenUiCondition.Is, bound, rawText.length.toString()),
                    ),
                    breakpointIndex = 0,
                    isDarkModeEnabled = false,
                    offerState = offerState,
                ),
            )

            val rendered = checkNotNull(bound.getRichTextValue(offerState, viewableItems = 1))
            val parsed = HtmlCompat.fromHtml(rendered, HtmlCompat.FROM_HTML_MODE_COMPACT)
            assertEquals("Read Terms & conditions <2026>", parsed.toString())
            val span = parsed.getSpans<URLSpan>(0, parsed.length).single()
            assertEquals(decodedUrl, span.url)
            assertEquals("Terms & conditions <2026>", parsed.subSequence(parsed.getSpanStart(span), parsed.getSpanEnd(span)).toString())
        }
    }

    @Test
    fun `rich text keeps balanced formatting within the link title`() {
        val parsed = renderLinkTitle("<B >Terms</b> and <em>conditions</em>")
        assertEquals("Read Terms and conditions today", parsed.toString())
        val link = parsed.getSpans<URLSpan>(0, parsed.length).single()
        val label = parsed.subSequence(parsed.getSpanStart(link), parsed.getSpanEnd(link)).toString()
        assertEquals("Terms and conditions", label)
        val styles = parsed.getSpans<StyleSpan>(0, parsed.length).associate { style ->
            style.style to parsed.subSequence(parsed.getSpanStart(style), parsed.getSpanEnd(style)).toString()
        }
        assertEquals(mapOf(Typeface.BOLD to "Terms", Typeface.ITALIC to "conditions"), styles)
    }

    @Test
    fun `balanced monospace tags do not appear in the displayed link title`() {
        val parsed = renderLinkTitle("Use <TT>Example</tt> terms")
        assertEquals("Read Use Example terms today", parsed.toString())
        assertEquals(1, parsed.getSpans<URLSpan>(0, parsed.length).size)
        val monospace = parsed.getSpans<TypefaceSpan>(0, parsed.length).single()
        assertEquals("monospace", monospace.family)
        assertEquals("Example", parsed.subSequence(parsed.getSpanStart(monospace), parsed.getSpanEnd(monospace)).toString())
    }

    @Test
    fun `rich text keeps line breaks within the link title`() {
        val parsed = renderLinkTitle("Terms<BR />and conditions")
        assertEquals("Read Terms\nand conditions today", parsed.toString())
        val link = parsed.getSpans<URLSpan>(0, parsed.length).single()
        assertEquals("Terms\nand conditions", parsed.subSequence(parsed.getSpanStart(link), parsed.getSpanEnd(link)).toString())
    }

    @Test
    fun `balanced size tags style only the corresponding link text`() {
        val parsed = renderLinkTitle("<big>Large</big> <small>small</small>")
        assertEquals("Read Large small today", parsed.toString())
        val sizes = parsed.getSpans<RelativeSizeSpan>(0, parsed.length).associate { size ->
            parsed.subSequence(parsed.getSpanStart(size), parsed.getSpanEnd(size)).toString() to size.sizeChange
        }
        assertEquals(setOf("Large", "small"), sizes.keys)
        assertTrue(sizes.getValue("Large") > 1f)
        assertTrue(sizes.getValue("small") < 1f)
    }

    @Test
    fun `balanced font color styles only the selected link text`() {
        for (quote in listOf('"', '\'')) {
            val parsed = renderLinkTitle("<b><font color=$quote#0182af$quote>Terms</font></b> and conditions")
            assertEquals("Read Terms and conditions today", parsed.toString())
            val color = parsed.getSpans<ForegroundColorSpan>(0, parsed.length).single()
            assertEquals(Color.rgb(1, 130, 175), color.foregroundColor)
            assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(color), parsed.getSpanEnd(color)).toString())
            val link = parsed.getSpans<URLSpan>(0, parsed.length).single()
            val label = parsed.subSequence(parsed.getSpanStart(link), parsed.getSpanEnd(link)).toString()
            assertEquals("Terms and conditions", label)
        }
    }

    @Test
    fun `named font color styles only the selected link text`() {
        for (colorAttribute in listOf("'blue'", "\"blue\"", "blue")) {
            val parsed = renderLinkTitle("<font color=$colorAttribute>Terms</font> and conditions")
            assertEquals("Read Terms and conditions today", parsed.toString())
            val color = parsed.getSpans<ForegroundColorSpan>(0, parsed.length).single()
            assertEquals(Color.BLUE, color.foregroundColor)
            assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(color), parsed.getSpanEnd(color)).toString())
        }
    }

    @Test
    fun `balanced background color styles only the selected link text`() {
        val parsed = renderLinkTitle("<span style='background-color: #0182af;'>Terms</span> and conditions")
        assertEquals("Read Terms and conditions today", parsed.toString())
        val background = parsed.getSpans<BackgroundColorSpan>(0, parsed.length).single()
        assertEquals(Color.rgb(1, 130, 175), background.backgroundColor)
        assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(background), parsed.getSpanEnd(background)).toString())
        assertEquals(1, parsed.getSpans<URLSpan>(0, parsed.length).size)
    }

    @Test
    fun `balanced foreground color styles only the selected link text`() {
        val parsed = renderLinkTitle("<span style='color: #0182af'>Terms</span> and conditions")
        assertEquals("Read Terms and conditions today", parsed.toString())
        val foreground = parsed.getSpans<ForegroundColorSpan>(0, parsed.length).single()
        assertEquals(Color.rgb(1, 130, 175), foreground.foregroundColor)
        assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(foreground), parsed.getSpanEnd(foreground)).toString())
    }

    @Test
    fun `balanced foreground and background colors style only the selected link text`() {
        val cases = listOf(
            Triple("<span style='background-color: blue; color: red'>Terms</span> and conditions", Color.RED, Color.BLUE),
            Triple("<span style=\"color:#0182af;background-color:#ffffff;\">Terms</span> and conditions", Color.rgb(1, 130, 175), Color.WHITE),
        )
        for ((title, expectedForeground, expectedBackground) in cases) {
            val parsed = renderLinkTitle(title)
            assertEquals("Read Terms and conditions today", parsed.toString())
            val foreground = parsed.getSpans<ForegroundColorSpan>(0, parsed.length).single()
            assertEquals(expectedForeground, foreground.foregroundColor)
            assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(foreground), parsed.getSpanEnd(foreground)).toString())
            val background = parsed.getSpans<BackgroundColorSpan>(0, parsed.length).single()
            assertEquals(expectedBackground, background.backgroundColor)
            assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(background), parsed.getSpanEnd(background)).toString())
            assertEquals(1, parsed.getSpans<URLSpan>(0, parsed.length).size)
        }
    }

    @Test
    fun `unsupported link label formatting is displayed as text`() {
        val titles = listOf(
            "<font color='#0182af'>Terms",
            "<b><font color='#0182af'>Terms</b></font>",
            "<font color='#0182af' size='2'>Terms</font>",
            "<font color=blue size='2'>Terms</font>",
            "<font color='#notrgb'>Terms</font>",
            "<span style='background-color: blue; text-decoration: underline'>Terms</span>",
            "<span style='background-color: blue; color: red' class='cta'>Terms</span>",
            "<span style='background-color: blue; color: #notrgb'>Terms</span>",
        )
        for (title in titles) {
            val parsed = renderLinkTitle(title)
            assertEquals("Read $title today", parsed.toString())
            assertTrue(parsed.getSpans<ForegroundColorSpan>(0, parsed.length).isEmpty())
            assertTrue(parsed.getSpans<BackgroundColorSpan>(0, parsed.length).isEmpty())
            assertEquals(1, parsed.getSpans<URLSpan>(0, parsed.length).size)
        }
    }

    @Test
    fun `incomplete link title formatting is rendered as text`() {
        val parsed = renderLinkTitle("<b>Terms")
        assertEquals("Read <b>Terms today", parsed.toString())
        assertTrue(parsed.getSpans<StyleSpan>(0, parsed.length).isEmpty())
    }

    @Test
    fun `rich text displays a bound catalog fallback as text`() {
        val label = "<b>Terms</b> & conditions"
        val bound = DataBindingImpl().bindValue(
            "Read %^DATA.catalogRuntime.label | %^DATA.creativeCopy.label^%^% today",
            offerModel = offerWithLink(CreativeLink("https://example.com/terms", "Terms"), label),
        )
        val runtimeState = offerState.copy(catalogRuntimeData = persistentMapOf("label" to label))
        for (state in listOf(offerState, runtimeState)) {
            assertEquals("Read $label today", bound.getValue(state, viewableItems = 1))
            val rendered = checkNotNull(bound.getRichTextValue(state, viewableItems = 1))
            val parsed = HtmlCompat.fromHtml(rendered, HtmlCompat.FROM_HTML_MODE_COMPACT)
            assertEquals("Read $label today", parsed.toString())
            assertTrue(parsed.getSpans<StyleSpan>(0, parsed.length).isEmpty())
        }
    }

    @Test
    fun `an unresolved catalog option does not render only part of its default`() {
        val template = "%^DATA.catalogRuntime.label | %^DATA.creativeCopy.label^% %^DATA.creativeCopy.missing^%^%"
        val bound = DataBindingImpl().bindValue(
            template,
            offerModel = offerWithLink(CreativeLink("https://example.com/terms", "Terms")),
        )
        assertEquals(template, bound.getValue(offerState, viewableItems = 1))
        assertEquals(template, bound.getRichTextValue(offerState, viewableItems = 1))
    }

    private fun renderLinkTitle(title: String): Spanned {
        val bound = DataBindingImpl().bindValue(
            "Read %^DATA.creativeLink.terms^% today",
            offerModel = offerWithLink(CreativeLink("https://example.com/terms", title)),
        )
        val rendered = checkNotNull(bound.getRichTextValue(offerState, viewableItems = 1))
        return HtmlCompat.fromHtml(rendered, HtmlCompat.FROM_HTML_MODE_COMPACT)
    }

    private val offerState = OfferUiState(
        currentOfferIndex = 0,
        lastOfferIndex = 0,
        viewableItems = 1,
        creativeCopy = persistentMapOf(),
        breakpoints = persistentMapOf(),
        customState = persistentMapOf(),
    )

    private fun offerWithLink(link: CreativeLink, label: String = "Example"): OfferModel = OfferModel(
        campaignId = "example",
        creative = CreativeModel(
            referralCreativeId = "example",
            instanceGuid = "example",
            token = "",
            responseOptions = persistentMapOf(),
            copy = persistentMapOf("label" to label),
            images = persistentMapOf(),
            links = persistentMapOf("terms" to link),
            icons = persistentMapOf(),
        ),
        catalogItems = persistentListOf(),
    )
}
