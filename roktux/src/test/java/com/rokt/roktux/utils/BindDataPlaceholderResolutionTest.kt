package com.rokt.roktux.utils

import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.hmap.HMap
import com.rokt.modelmapper.hmap.TypedKey
import com.rokt.modelmapper.hmap.set
import com.rokt.modelmapper.uimodel.CreativeModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel.BasicTextUiModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel.RichTextUiModel
import com.rokt.modelmapper.uimodel.OfferModel
import com.rokt.modelmapper.uimodel.OpenLinks
import com.rokt.modelmapper.uimodel.OrderableWhenUiCondition
import com.rokt.modelmapper.uimodel.ResponseOptionModel
import com.rokt.modelmapper.uimodel.StringWhenUiCondition
import com.rokt.modelmapper.uimodel.WhenUiPredicate
import com.rokt.modelmapper.utils.CURRENT_POSITION_PLACEHOLDER
import com.rokt.modelmapper.utils.TOTAL_OFFERS_PLACEHOLDER
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BindDataPlaceholderResolutionTest {
    @Test
    fun `catalogRuntime placeholders resolve from offer state`() {
        val value = BindData.Value("Total %^DATA.catalogRuntime.total | --^%").getValue(
            offerState = offerState(catalogRuntimeData = mapOf("total" to "$107.77")),
            viewableItems = 1,
        )

        assertEquals("Total $107.77", value)
    }

    @Test
    fun `catalogRuntime labels use text encoding only for rich text`() {
        val value = BindData.Value("%^DATA.catalogRuntime.label^%")
        val state = offerState(catalogRuntimeData = mapOf("label" to "Tea & biscuits"))

        assertEquals("Tea & biscuits", value.getValue(state, viewableItems = 1))
        assertEquals("Tea &amp; biscuits", value.getRichTextValue(state, viewableItems = 1))
    }

    @Test
    fun `catalogRuntime placeholders fall back to default literal when data is missing`() {
        val value = BindData.Value("%^DATA.catalogRuntime.tax | --^%").getValue(
            offerState = offerState(),
            viewableItems = 1,
        )

        assertEquals("--", value)
    }

    @Test
    fun `catalogRuntime placeholders resolve repeated tokens consistently`() {
        val value = BindData.Value(
            "%^DATA.catalogRuntime.x^%/%^DATA.catalogRuntime.x^%/%^DATA.catalogRuntime.x^%",
        ).getValue(
            offerState = offerState(catalogRuntimeData = mapOf("x" to "1")),
            viewableItems = 1,
        )

        assertEquals("1/1/1", value)
    }

    @Test
    fun `catalogRuntime resolution leaves non catalogRuntime placeholders untouched`() {
        val value = BindData.Value("Hi %^DATA.creativeCopy.name | friend^%").getValue(
            offerState = offerState(catalogRuntimeData = mapOf("name" to "ignored")),
            viewableItems = 1,
        )

        assertEquals("Hi %^DATA.creativeCopy.name | friend^%", value)
    }

    @Test
    fun `catalogRuntime resolution preserves token when no runtime value or fallback`() {
        val token = "%^DATA.catalogRuntime.x^%"
        val value = BindData.Value(token).getValue(
            offerState = offerState(),
            viewableItems = 1,
        )

        assertEquals(token, value)
    }

    @Test
    fun `mapped state and catalog runtime slots render together`() {
        val template = "%^STATE.IndicatorPosition^% of %^STATE.TotalOffers^%: " +
            "%^DATA.catalogRuntime.label | Default^% / %^DATA.catalogRuntime.label | Default^%"
        val bound = DataBindingImpl().bindValue(template, offerModel = null)

        assertEquals("1 of 1: Sample / Sample", bound.getValue(offerState(mapOf("label" to "Sample")), 1))
        assertEquals("1 of 1: Default / Default", bound.getValue(offerState(), 1))
    }

    @Test
    fun `authored catalog slot can use a state slot as its default`() {
        val bound = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.label | %^STATE.TotalOffers^%^%",
            offerModel = null,
        )

        assertEquals("Sample", bound.getValue(offerState(mapOf("label" to "Sample")), 1))
        assertEquals("1", bound.getValue(offerState(), 1))
    }

    @Test
    fun `authored catalog slot accepts the display state default`() {
        val template = "%^DATA.catalogRuntime.count | $TOTAL_OFFERS_PLACEHOLDER items^%"
        val bound = DataBindingImpl().bindValue(template, offerModel = null)
        for (value in listOf(bound, BindData.Value(template))) {
            assertEquals("Sample", value.getValue(offerState(mapOf("count" to "Sample")), 1))
            assertEquals("1 items", value.getValue(offerState(), 1))
        }
    }

    @Test
    fun `authored catalog key can use the current offer position`() {
        val template = "%^DATA.catalogRuntime.label$CURRENT_POSITION_PLACEHOLDER | Default^%"
        val bound = DataBindingImpl().bindValue(template, offerModel = null)
        for (value in listOf(bound, BindData.Value(template))) {
            assertEquals("First", value.getValue(offerState(mapOf("label1" to "First")), 1))
            assertEquals("Default", value.getValue(offerState(), 1))
        }
    }

    @Test
    fun `authored catalog option can use state in both key and default`() {
        val template = "%^DATA.catalogRuntime.label$CURRENT_POSITION_PLACEHOLDER | $TOTAL_OFFERS_PLACEHOLDER items^%"
        val bound = DataBindingImpl().bindValue(template, offerModel = null)
        for (value in listOf(bound, BindData.Value(template))) {
            assertEquals("First", value.getValue(offerState(mapOf("label1" to "First")), 1))
            assertEquals("1 items", value.getValue(offerState(), 1))
        }
    }

    @Test
    fun `authored catalog slot uses runtime value before literal and state defaults`() {
        val bound = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.label | Default | %^STATE.TotalOffers^%^%",
            offerModel = null,
        )

        assertEquals("Sample", bound.getValue(offerState(mapOf("label" to "Sample")), 1))
        assertEquals("1", bound.getValue(offerState(), 1))
    }

    @Test
    fun `bare catalog default keys resolve in flat and nested options`() {
        val offer = OfferModel(
            campaignId = "example",
            creative = CreativeModel(
                referralCreativeId = "example",
                instanceGuid = "example",
                token = "",
                responseOptions = persistentMapOf(),
                copy = persistentMapOf("label" to "Standard"),
                images = persistentMapOf(),
                links = persistentMapOf(),
                icons = persistentMapOf(),
            ),
            catalogItems = persistentListOf(),
        )
        val flat = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.label | DATA.creativeCopy.label^%",
            offerModel = offer,
        )
        val nested = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.label | %^STATE.TotalOffers^% items | DATA.creativeCopy.label^%",
            offerModel = offer,
        )
        val literalFirst = DataBindingImpl().bindValue(
            "%^Default | DATA.catalogRuntime.label | DATA.creativeCopy.label^%",
            offerModel = offer,
        )
        val runtime = offerState(mapOf("label" to "Special"))
        for (value in listOf(flat, nested, literalFirst)) {
            assertEquals("Special", value.getValue(runtime, 1))
            assertEquals("Standard", value.getValue(offerState(), 1))
        }

        val lookupFirst = DataBindingImpl().bindValue(
            "%^DATA.creativeCopy.label | DATA.catalogRuntime.label^%",
            offerModel = offer,
        )
        assertEquals("Standard", lookupFirst.getValue(runtime, 1))

        val spacedLookup = DataBindingImpl().bindValue(
            "%^ DATA.creativeCopy.label | DATA.catalogRuntime.label^%",
            offerModel = offer,
        )
        assertEquals("Special", spacedLookup.getValue(runtime, 1))

        val stateKey = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.label$CURRENT_POSITION_PLACEHOLDER | %^DATA.creativeCopy.label^%^%",
            offerModel = offer,
        )
        assertEquals("Special", stateKey.getValue(offerState(mapOf("label1" to "Special")), 1))
        assertEquals("Standard", stateKey.getValue(offerState(), 1))
    }

    @Test
    fun `missing bare catalog default does not hide another default`() {
        val flatToken = "%^DATA.catalogRuntime.label | DATA.creativeCopy.missing^%"
        val flat = DataBindingImpl().bindValue(flatToken, offerModel = null)
        val nested = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.label | %^STATE.TotalOffers^% items | DATA.creativeCopy.missing^%",
            offerModel = null,
        )
        assertEquals(flatToken, flat.getValue(offerState(), 1))
        assertEquals("1 items", nested.getValue(offerState(), 1))
    }

    @Test
    fun `an explicit blank default renders empty instead of preserving the slot`() {
        val noDefault = "%^DATA.catalogRuntime.label^%"
        val binder = DataBindingImpl()
        assertEquals(noDefault, binder.bindValue(noDefault, offerModel = null).getValue(offerState(), 1))
        val withBlank = listOf(
            "%^DATA.catalogRuntime.label | ^%",
            "%^DATA.catalogRuntime.label | %^DATA.creativeCopy.missing^% | ^%",
        )
        for (template in withBlank) {
            val value = binder.bindValue(template, offerModel = null)
            assertEquals("", value.getValue(offerState(), 1))
            assertEquals("Sample", value.getValue(offerState(mapOf("label" to "Sample")), 1))
        }
    }

    @Test
    fun `unsupported namespace in a flat catalog default is displayed as a label`() {
        val bound = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.label | DATA.display.label^%",
            offerModel = null,
        )

        assertEquals("DATA.display.label", bound.getValue(offerState(), 1))
        assertEquals("Sample", bound.getValue(offerState(mapOf("label" to "Sample")), 1))
    }

    @Test
    fun `unsupported namespace in a nested catalog default is displayed as a label`() {
        val bound = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.label | %^STATE.TotalOffers^% | DATA.display.label^%",
            offerModel = null,
        )

        assertEquals("DATA.display.label", bound.getValue(offerState(), 1))
        assertEquals("Sample", bound.getValue(offerState(mapOf("label" to "Sample")), 1))
    }

    @Test
    fun `catalog slot with underscored key can use a trailing literal default`() {
        val bound = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.subtotal_usd | %^STATE.TotalOffers^% | --^%",
            offerModel = null,
        )

        assertEquals("Sample", bound.getValue(offerState(mapOf("subtotal_usd" to "Sample")), 1))
        assertEquals("--", bound.getValue(offerState(), 1))
    }

    @Test
    fun `catalog runtime keys preserve their order across ordinary authored options`() {
        val bound = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.primary_key | %^STATE.TotalOffers | --^% | DATA.catalogRuntime.secondary_key | " +
                "Default | %^STATE.IndicatorPosition^% items | DATA.catalogRuntime.last_key^%",
            offerModel = null,
        )

        val first = offerState(mapOf("primary_key" to "First", "secondary_key" to "Second"))
        assertEquals("First", bound.getValue(first, 1))
        assertEquals("Second", bound.getValue(offerState(mapOf("secondary_key" to "Second", "last_key" to "Last")), 1))
        assertEquals("Last", bound.getValue(offerState(mapOf("last_key" to "Last")), 1))
        assertEquals("1 items", bound.getValue(offerState(), 1))
    }

    @Test
    fun `catalog options can begin with a default before a runtime key with spaces`() {
        val bound = DataBindingImpl().bindValue(
            "%^Default | DATA.catalogRuntime.order total | %^DATA.creativeCopy.missing^% items^%",
            offerModel = null,
        )
        assertEquals("Sample", bound.getValue(offerState(mapOf("order total" to "Sample")), 1))
        assertEquals("Default", bound.getValue(offerState(), 1))
    }

    @Test
    fun `a state default may precede the runtime option`() {
        val bound = DataBindingImpl().bindValue(
            "%^%^STATE.TotalOffers^% items | DATA.catalogRuntime.count^%",
            offerModel = null,
        )
        assertEquals("Sample", bound.getValue(offerState(mapOf("count" to "Sample")), 1))
        assertEquals("1 items", bound.getValue(offerState(), 1))
    }

    @Test
    fun `an unresolved nested runtime option does not win over a literal default`() {
        val bound = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.primary | Default | %^DATA.catalogRuntime.secondary^% items^%",
            offerModel = null,
        )
        assertEquals("Sample items", bound.getValue(offerState(mapOf("secondary" to "Sample")), 1))
        assertEquals("Default", bound.getValue(offerState(), 1))
    }

    @Test
    fun `standalone catalog keys can contain underscores`() {
        val bound = DataBindingImpl().bindValue("Total %^DATA.catalogRuntime.total_usd | --^%", offerModel = null)

        assertEquals("Total Sample", bound.getValue(offerState(mapOf("total_usd" to "Sample")), 1))
        assertEquals("Total --", bound.getValue(offerState(), 1))
    }

    @Test
    fun `authored catalog default selects a response label without interpreting it`() {
        val label = "Example | $TOTAL_OFFERS_PLACEHOLDER"
        val offer = OfferModel(
            campaignId = "example",
            creative = CreativeModel(
                referralCreativeId = "example",
                instanceGuid = "example",
                token = "",
                responseOptions = persistentMapOf(
                    "option" to ResponseOptionModel(HMap().apply { set(TypedKey<String>("label"), "$label ") }),
                ),
                copy = persistentMapOf(),
                images = persistentMapOf(),
                links = persistentMapOf(),
                icons = persistentMapOf(),
            ),
            catalogItems = persistentListOf(),
        )
        val bound = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.primary | DATA.catalogRuntime.secondary | %^DATA.creativeResponse.label^% for %^STATE.TotalOffers^% items^%",
            contextKey = "option",
            offerModel = offer,
        ) as BindData.Value
        val copy = bound.copy()

        assertEquals("Sample", copy.getValue(offerState(mapOf("primary" to "Sample")), 1))
        assertEquals("Default", copy.getValue(offerState(mapOf("primary" to "", "secondary" to "Default")), 1))
        assertEquals("$label  for 1 items", copy.getValue(offerState(), 1))
        assertEquals(
            TOTAL_OFFERS_PLACEHOLDER,
            copy.getValue(offerState(mapOf("primary" to TOTAL_OFFERS_PLACEHOLDER)), 1),
        )

        val labelOnly = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.primary | %^DATA.creativeResponse.label^%^%",
            contextKey = "option",
            offerModel = offer,
        )
        assertEquals(label, labelOnly.getValue(offerState(), 1))
        assertEquals(" Sample ", labelOnly.getValue(offerState(mapOf("primary" to " Sample ")), 1))
    }

    @Test
    fun `copy keeps an authored slot but does not interpret inserted text`() {
        val bound = DataBindingImpl().bindValue("%^DATA.catalogRuntime.label^%", offerModel = null)
        check(bound is BindData.Value)
        val newText = "%^DATA.catalogRuntime.other^%: ${bound.text}"
        val copy = bound.copy(text = newText)

        assertEquals(
            "%^DATA.catalogRuntime.other^%: Sample",
            copy.getValue(offerState(mapOf("label" to "Sample", "other" to "Other")), 1),
        )
    }

    @Test
    fun `copy preserves a complete slot when only its delimiter overlaps`() {
        val token = TOTAL_OFFERS_PLACEHOLDER
        for (original in listOf("%$token", "$token%")) {
            val value = BindData.Value(original).copy(text = token)
            assertEquals("1", value.getValue(offerState(), 1))
        }
    }

    @Test
    fun `copy keeps both ends literal when either could be the original slot`() {
        val template = "Count: $TOTAL_OFFERS_PLACEHOLDER"
        val copiedText = "$template / $template"
        val copy = BindData.Value(template).copy(text = copiedText)

        assertEquals(copiedText, copy.getValue(offerState(), 1))
    }

    @Test
    fun `copy does not interpret an edited slot`() {
        val edited = "Total %^DATA.catalogRuntime.other^%"
        val bound = DataBindingImpl().bindValue("Total %^DATA.catalogRuntime.label^%", offerModel = null)
        check(bound is BindData.Value)
        val state = offerState(mapOf("label" to "Sample", "other" to "Other"))

        assertEquals(edited, bound.copy(text = edited).getValue(state, 1))
        assertEquals(edited, BindData.Value(bound.text).copy(text = edited).getValue(state, 1))
    }

    @Test
    fun `literal bound values keep their render behavior when copied`() {
        val text = "Label %^TOTAL_OFFERS^%"
        val literal = BindData.Value.fromBoundText(text, emptyList())
        val copy = literal.copy()
        val (flatText) = copy

        assertEquals(text, flatText)
        assertEquals(literal, copy)
        assertEquals(BindData.Value(text), literal)
        assertEquals(BindData.Value(text).hashCode(), literal.hashCode())
        assertEquals(text, copy.getValue(offerState(), viewableItems = 1))
        assertEquals("Label 1", BindData.Value(text).getValue(offerState(), viewableItems = 1))
    }

    @Test
    fun `layout state retains changes in rendering for identical text`() {
        val text = "Label $TOTAL_OFFERS_PLACEHOLDER"
        val template = BindData.Value(text)
        val literal = BindData.Value.fromBoundText(text, emptyList())
        val model = BasicTextUiModel(null, null, null, null, null, template)
        val updated = model.copy(value = literal)
        val binding = MutableStateFlow(model)
        val state = offerState()

        assertEquals(template, literal)
        assertNotEquals(model, updated)
        assertEquals("Label 1", binding.value.value.getValue(state, viewableItems = 1))
        binding.value = updated
        assertEquals(text, binding.value.value.getValue(state, viewableItems = 1))
        binding.value = model
        assertEquals("Label 1", binding.value.value.getValue(state, viewableItems = 1))
    }

    @Test
    fun `rich text and placeholder conditions compare render plans`() {
        val template = BindData.Value(TOTAL_OFFERS_PLACEHOLDER)
        val literal = BindData.Value.fromBoundText(template.text, emptyList())
        val model = RichTextUiModel(null, null, null, null, null, null, OpenLinks.Passthrough, template)
        val text = WhenUiPredicate.PlaceholderTextValue(StringWhenUiCondition.Is, template, "1")
        val length = WhenUiPredicate.PlaceholderTextLength(OrderableWhenUiCondition.Is, template, "1")
        val number = WhenUiPredicate.PlaceholderNumeric(OrderableWhenUiCondition.Is, template, "1")

        assertEquals(model, model.copy(value = template.copy()))
        assertNotEquals(model, model.copy(value = literal))
        assertNotEquals(text, text.copy(input = literal))
        assertNotEquals(length, length.copy(input = literal))
        assertNotEquals(number, number.copy(input = literal))
    }

    @Test
    fun `value retains Java constructor and Kotlin copy signatures`() {
        val type = BindData.Value::class.java
        val value = type.getConstructor(String::class.java).newInstance("Text")

        assertEquals("Text", type.getMethod("getText").invoke(value))
        assertEquals("Text", type.getMethod("component1").invoke(value))
        assertEquals(BindData.Value("New"), type.getMethod("copy", String::class.java).invoke(value, "New"))
        val copyDefault = type.getMethod(
            "copy\$default",
            type,
            String::class.java,
            Integer.TYPE,
            Any::class.java,
        )
        assertEquals(value, copyDefault.invoke(null, value, null, 1, null))
    }

    @Test
    fun `catalog runtime key resolves nested authored creativeCopy suffix`() {
        val offer = OfferModel(
            campaignId = "example",
            creative = CreativeModel(
                referralCreativeId = "example",
                instanceGuid = "example",
                token = "",
                responseOptions = persistentMapOf(),
                copy = persistentMapOf(
                    "currency" to "usd",
                    "spacedCurrency" to "usd ",
                    "unsafe" to "usd|secret",
                    "displayState" to CURRENT_POSITION_PLACEHOLDER,
                ),
                images = persistentMapOf(),
                links = persistentMapOf(),
                icons = persistentMapOf(),
            ),
            catalogItems = persistentListOf(),
        )
        val bound = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.price_%^DATA.creativeCopy.currency^%^%",
            offerModel = offer,
        )
        val trimmed = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.price_%^DATA.creativeCopy.spacedCurrency^%^%",
            offerModel = offer,
        )
        val missingWithFallback = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.price_%^DATA.creativeCopy.missing^% | Fallback^%",
            offerModel = offer,
        )
        val authoredState = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.price_%^STATE.indicatorPosition^%^%",
            offerModel = offer,
        )
        val unsafe = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.price_%^DATA.creativeCopy.unsafe^%^%",
            offerModel = offer,
        )
        val injectedDisplayState = DataBindingImpl().bindValue(
            "%^DATA.catalogRuntime.price_%^DATA.creativeCopy.displayState^%^%",
            offerModel = offer,
        )

        assertEquals("$12.00", bound.getValue(offerState(mapOf("price_usd" to "$12.00")), 1))
        assertEquals("$12.00", trimmed.getValue(offerState(mapOf("price_usd" to "$12.00")), 1))
        assertEquals("Fallback", missingWithFallback.getValue(offerState(), 1))
        assertEquals("$15.00", authoredState.getValue(offerState(mapOf("price_1" to "$15.00")), 1))
        assertEquals(
            "%^DATA.catalogRuntime.price_%^DATA.creativeCopy.unsafe^%^%",
            unsafe.getValue(offerState(mapOf("price_usd" to "$12.00", "secret" to "leak")), 1),
        )
        assertEquals(
            "%^DATA.catalogRuntime.price_%^DATA.creativeCopy.displayState^%^%",
            injectedDisplayState.getValue(offerState(mapOf("price_1" to "$15.00")), 1),
        )
    }

    @Test
    fun `getValue returns null for undefined bind data`() {
        assertNull(BindData.Undefined.getValue(offerState(), viewableItems = 1))
    }

    private fun offerState(
        catalogRuntimeData: Map<String, String> = emptyMap(),
    ): OfferUiState = OfferUiState(
        currentOfferIndex = 0,
        lastOfferIndex = 0,
        viewableItems = 1,
        creativeCopy = emptyMap<String, String>().toImmutableMap(),
        breakpoints = emptyMap<String, Int>().toImmutableMap(),
        customState = emptyMap<String, Int>().toImmutableMap(),
        catalogRuntimeData = catalogRuntimeData.toImmutableMap(),
    )
}
