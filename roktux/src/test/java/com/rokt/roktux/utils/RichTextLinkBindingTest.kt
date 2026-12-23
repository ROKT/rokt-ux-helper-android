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
import com.rokt.modelmapper.utils.findNextHtmlTag
import com.rokt.modelmapper.utils.parseLinkTitleFormattingTag
import com.rokt.roktux.component.evaluatePredicates
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        for (lineBreak in listOf("<BR />", "<br/ >", "<br / >", "<br/>", "<br >", "<br>")) {
            val parsed = renderLinkTitle("Terms${lineBreak}and conditions")
            assertEquals("Read Terms\nand conditions today", parsed.toString())
            val link = parsed.getSpans<URLSpan>(0, parsed.length).single()
            assertEquals("Terms\nand conditions", parsed.subSequence(parsed.getSpanStart(link), parsed.getSpanEnd(link)).toString())
        }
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
    fun `unsupported link label formatting is dropped while keeping inner text`() {
        val titles = listOf(
            "<font color='#f00'>Terms</font>",
            "<font face='serif'>Terms</font>",
            "<font color='#0182af' size='2'>Terms</font>",
            "<font color=blue size='2'>Terms</font>",
            "<font color='#notrgb'>Terms</font>",
            "<span style='text-decoration: underline'>Terms</span>",
            "<span style='background-color: blue; text-decoration: underline'>Terms</span>",
            "<span style='background-color: blue; color: red' class='cta'>Terms</span>",
            "<span style='background-color: blue; color: #notrgb'>Terms</span>",
            "<span title='a > b'>Terms</span>",
            "<p>Terms</p>",
            "Terms</b>",
            "<b onclick='alert(1)'>Terms</b>",
        )
        for (title in titles) {
            val parsed = renderLinkTitle(title)
            assertEquals("Read Terms today", parsed.toString())
            assertTrue(parsed.getSpans<ForegroundColorSpan>(0, parsed.length).isEmpty())
            assertTrue(parsed.getSpans<BackgroundColorSpan>(0, parsed.length).isEmpty())
            assertTrue(parsed.getSpans<StyleSpan>(0, parsed.length).isEmpty())
            val link = parsed.getSpans<URLSpan>(0, parsed.length).single()
            assertEquals("https://example.com/terms", link.url)
            assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(link), parsed.getSpanEnd(link)).toString())
        }
    }

    @Test
    fun `nested allowed formatting survives when an inner disallowed tag is dropped`() {
        val parsed = renderLinkTitle("<b><span style='text-decoration: underline'>Terms</span></b>")
        assertEquals("Read Terms today", parsed.toString())
        val style = parsed.getSpans<StyleSpan>(0, parsed.length).single()
        assertEquals(Typeface.BOLD, style.style)
        assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(style), parsed.getSpanEnd(style)).toString())
        assertTrue(parsed.getSpans<ForegroundColorSpan>(0, parsed.length).isEmpty())
        assertEquals(1, parsed.getSpans<URLSpan>(0, parsed.length).size)
    }

    @Test
    fun `unclosed and misnested allow-listed tags stay balanced inside the link`() {
        val unclosedBold = renderLinkTitle("<b>Terms")
        assertEquals("Read Terms today", unclosedBold.toString())
        val bold = unclosedBold.getSpans<StyleSpan>(0, unclosedBold.length).single()
        assertEquals(Typeface.BOLD, bold.style)
        assertEquals("Terms", unclosedBold.subSequence(unclosedBold.getSpanStart(bold), unclosedBold.getSpanEnd(bold)).toString())

        val unclosedFont = renderLinkTitle("<font color='#0182af'>Terms")
        assertEquals("Read Terms today", unclosedFont.toString())
        val color = unclosedFont.getSpans<ForegroundColorSpan>(0, unclosedFont.length).single()
        assertEquals(Color.rgb(1, 130, 175), color.foregroundColor)
        assertEquals("Terms", unclosedFont.subSequence(unclosedFont.getSpanStart(color), unclosedFont.getSpanEnd(color)).toString())

        val misnested = renderLinkTitle("<b><font color='#0182af'>Terms</b></font>")
        assertEquals("Read Terms today", misnested.toString())
        val misnestedBold = misnested.getSpans<StyleSpan>(0, misnested.length).single()
        assertEquals("Terms", misnested.subSequence(misnested.getSpanStart(misnestedBold), misnested.getSpanEnd(misnestedBold)).toString())
        val misnestedColor = misnested.getSpans<ForegroundColorSpan>(0, misnested.length).single()
        assertEquals(Color.rgb(1, 130, 175), misnestedColor.foregroundColor)
        assertEquals("Terms", misnested.subSequence(misnested.getSpanStart(misnestedColor), misnested.getSpanEnd(misnestedColor)).toString())
        assertEquals(1, misnested.getSpans<URLSpan>(0, misnested.length).size)
    }

    @Test
    fun `disallowed anchor tags in link titles are dropped without introducing links`() {
        val parsed = renderLinkTitle("</a><a href=\"https://evil.example\">Terms</a>")
        assertEquals("Read Terms today", parsed.toString())
        val link = parsed.getSpans<URLSpan>(0, parsed.length).single()
        assertEquals("https://example.com/terms", link.url)
        assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(link), parsed.getSpanEnd(link)).toString())
    }

    @Test
    fun `literal angle-bracketed URLs and all-tag labels remain visible and clickable`() {
        val cases = listOf(
            "<https://example.com/terms>" to "<https://example.com/terms>",
            "See <https://example.com/terms>" to "See <https://example.com/terms>",
            "<Terms>" to "<Terms>",
            "<Learn more>" to "<Learn more>",
            "<b><Terms></b>" to "<b><Terms></b>",
        )
        for ((title, expectedLabel) in cases) {
            val parsed = renderLinkTitle(title)
            assertEquals("Read $expectedLabel today", parsed.toString())
            val link = parsed.getSpans<URLSpan>(0, parsed.length).single()
            assertEquals("https://example.com/terms", link.url)
            assertEquals(expectedLabel, parsed.subSequence(parsed.getSpanStart(link), parsed.getSpanEnd(link)).toString())
        }
    }

    @Test
    fun `rejected inner same-name openers do not close outer formatting spans`() {
        val bold = renderLinkTitle("<b>A<b class=\"x\">B</b>C</b>")
        assertEquals("Read ABC today", bold.toString())
        val boldSpan = bold.getSpans<StyleSpan>(0, bold.length).single()
        assertEquals(Typeface.BOLD, boldSpan.style)
        assertEquals("ABC", bold.subSequence(bold.getSpanStart(boldSpan), bold.getSpanEnd(boldSpan)).toString())

        for (selfClosingTag in listOf("<b class=\"x\"/>", "<b class=\"x\"/ >", "<b/ >")) {
            val selfClosing = renderLinkTitle("<b>${selfClosingTag}A</b>B")
            assertEquals("Read AB today", selfClosing.toString())
            val selfClosingSpan = selfClosing.getSpans<StyleSpan>(0, selfClosing.length).single()
            assertEquals(Typeface.BOLD, selfClosingSpan.style)
            assertEquals("A", selfClosing.subSequence(selfClosing.getSpanStart(selfClosingSpan), selfClosing.getSpanEnd(selfClosingSpan)).toString())
        }

        val span = renderLinkTitle("<span style='color: red'><span title='x'>Te</span>rms</span>")
        assertEquals("Read Terms today", span.toString())
        val spanColor = span.getSpans<ForegroundColorSpan>(0, span.length).single()
        assertEquals(Color.RED, spanColor.foregroundColor)
        assertEquals("Terms", span.subSequence(span.getSpanStart(spanColor), span.getSpanEnd(spanColor)).toString())

        val font = renderLinkTitle("<font color='blue'><font face='serif'>Te</font>rms</font>")
        assertEquals("Read Terms today", font.toString())
        val fontColor = font.getSpans<ForegroundColorSpan>(0, font.length).single()
        assertEquals(Color.BLUE, fontColor.foregroundColor)
        assertEquals("Terms", font.subSequence(font.getSpanStart(fontColor), font.getSpanEnd(fontColor)).toString())
    }

    @Test
    fun `many unclosed openers followed by unmatched closers stay balanced in linear time`() {
        val count = 5_000
        val title = "<b>".repeat(count) + "</i>".repeat(count) + "Terms"
        val bound = DataBindingImpl().bindValue(
            "Read %^DATA.creativeLink.terms^% today",
            offerModel = offerWithLink(CreativeLink("https://example.com/terms", title)),
        )
        val rendered = checkNotNull(bound.getRichTextValue(offerState, viewableItems = 1))
        val expected = "Read <a href=\"https://example.com/terms\">" +
            "<b>".repeat(count) + "Terms" + "</b>".repeat(count) + "</a> today"
        assertEquals(expected, rendered)
    }

    @Test
    fun `malformed break tags with long whitespace runs are dropped in linear time`() {
        val whitespace = " ".repeat(50_000)
        val halfWhitespace = " ".repeat(25_000)
        val malformedTags = listOf(
            "<br${whitespace}x>",
            "<br$halfWhitespace/${halfWhitespace}x>",
        )
        for (malformedTag in malformedTags) {
            val maxReads = malformedTag.length * 4
            val countingTag = CountingCharSequence(malformedTag, maxReads)
            assertNull(parseLinkTitleFormattingTag(countingTag))
            assertTrue("Expected at most $maxReads reads, got ${countingTag.reads}", countingTag.reads <= maxReads)

            val bound = DataBindingImpl().bindValue(
                "Read %^DATA.creativeLink.terms^% today",
                offerModel = offerWithLink(CreativeLink("https://example.com/terms", "${malformedTag}Terms")),
            )
            val rendered = checkNotNull(bound.getRichTextValue(offerState, viewableItems = 1))
            assertEquals("Read <a href=\"https://example.com/terms\">Terms</a> today", rendered)
        }
    }

    @Test
    fun `unicode whitespace after tag names keeps formatting`() {
        val parsed = renderLinkTitle("<b\u00A0>Terms</b>")
        assertEquals("Read Terms today", parsed.toString())
        val style = parsed.getSpans<StyleSpan>(0, parsed.length).single()
        assertEquals(Typeface.BOLD, style.style)
        assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(style), parsed.getSpanEnd(style)).toString())
    }

    @Test
    fun `ascii separator controls after tag names stay literal text`() {
        for (delimiter in listOf('\u001C', '\u001D', '\u001E', '\u001F')) {
            val title = "<b${delimiter}x>Terms"
            val bound = DataBindingImpl().bindValue(
                "Read %^DATA.creativeLink.terms^% today",
                offerModel = offerWithLink(CreativeLink("https://example.com/terms", title)),
            )
            val rendered = checkNotNull(bound.getRichTextValue(offerState, viewableItems = 1))
            val expected = "Read <a href=\"https://example.com/terms\">&lt;b${delimiter}x&gt;Terms</a> today"
            assertEquals(expected, rendered)
            val parsed = HtmlCompat.fromHtml(rendered, HtmlCompat.FROM_HTML_MODE_COMPACT)
            assertTrue(parsed.getSpans<StyleSpan>(0, parsed.length).isEmpty())
        }
    }

    @Test
    fun `style attribute spelled with long s preserves color span`() {
        val parsed = renderLinkTitle("<span \u017Ftyle=\"color: red\">Terms</span>")
        assertEquals("Read Terms today", parsed.toString())
        val color = parsed.getSpans<ForegroundColorSpan>(0, parsed.length).single()
        assertEquals(Color.RED, color.foregroundColor)
        assertEquals("Terms", parsed.subSequence(parsed.getSpanStart(color), parsed.getSpanEnd(color)).toString())
    }

    @Test
    fun `scanner handles repeated malformed openers and quoted delimiters in linear time`() {
        val inputs = listOf(
            "<a ".repeat(15_000),
            "<a \"'<>".repeat(8_000),
            "<a '<a '\"<a \"'".repeat(5_000),
            "<a \"" + "<a '".repeat(15_000),
        )
        for (input in inputs) {
            val maxReads = input.length * 8
            val countingInput = CountingCharSequence(input, maxReads)
            var start = 0
            while (start < countingInput.length) {
                val match = findNextHtmlTag(countingInput, start) ?: break
                start = match.endExclusive
            }
            assertTrue("Expected at most $maxReads reads, got ${countingInput.reads}", countingInput.reads <= maxReads)
        }
    }

    @Test
    fun `oversized allow-listed tags with long whitespace and attribute runs parse in linear time`() {
        val longWhitespace = " ".repeat(75_000)
        val longAttr = "a".repeat(75_000)
        val budgetedTags = listOf(
            "<b$longWhitespace>",
            "<font${longWhitespace}color=\"blue\"$longWhitespace>",
            "<span${longWhitespace}style=\"${longWhitespace}color:red;$longWhitespace\"$longWhitespace>",
            "<span title=\"$longAttr\">",
            "<font color=\"$longAttr\">",
        )
        for (tag in budgetedTags) {
            val maxReads = tag.length * 4
            val countingTag = CountingCharSequence(tag, maxReads)
            parseLinkTitleFormattingTag(countingTag)
            assertTrue("Expected at most $maxReads reads, got ${countingTag.reads}", countingTag.reads <= maxReads)
        }
        val tagWhitespace = " ".repeat(25_000)
        val cases = listOf(
            "<b$tagWhitespace>Terms</b>" to "<b>Terms</b>",
            "<font${tagWhitespace}color=\"blue\"$tagWhitespace>Terms</font>" to "<font color=\"blue\">Terms</font>",
            "<span${tagWhitespace}style=\"${tagWhitespace}color:red;$tagWhitespace\"$tagWhitespace>Terms</span>" to
                "<span style=\"color: red\">Terms</span>",
            "<span title=\"$longAttr\">Terms</span>" to "Terms",
            "<font color=\"$longAttr\">Terms</font>" to "Terms",
            "<span style=\"color: red\" title=\"$longAttr\">Terms</span>" to "Terms",
            "<span title=\"$longAttr>Terms" to "&lt;span title=\"$longAttr&gt;Terms",
        )
        for ((title, expectedInner) in cases) {
            val bound = DataBindingImpl().bindValue(
                "Read %^DATA.creativeLink.terms^% today",
                offerModel = offerWithLink(CreativeLink("https://example.com/terms", title)),
            )
            val rendered = checkNotNull(bound.getRichTextValue(offerState, viewableItems = 1))
            assertEquals("Read <a href=\"https://example.com/terms\">$expectedInner</a> today", rendered)
        }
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

    private class CountingCharSequence(private val delegate: CharSequence, private val maxReads: Int) : CharSequence {
        private var counter = intArrayOf(0)

        val reads: Int
            get() = counter[0]

        override val length: Int
            get() = delegate.length

        override fun get(index: Int): Char {
            counter[0]++
            if (counter[0] > maxReads) {
                throw AssertionError("Exceeded character-access budget of $maxReads reads")
            }
            return delegate[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
            val child = CountingCharSequence(delegate.subSequence(startIndex, endIndex), maxReads)
            child.counter = counter
            return child
        }

        override fun toString(): String {
            val sb = StringBuilder(length)
            for (i in 0 until length) {
                sb.append(this[i])
            }
            return sb.toString()
        }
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
