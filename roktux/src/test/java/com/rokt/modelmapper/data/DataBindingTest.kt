package com.rokt.modelmapper.data

import com.rokt.modelmapper.hmap.HMap
import com.rokt.modelmapper.hmap.TypedKey
import com.rokt.modelmapper.hmap.get
import com.rokt.modelmapper.hmap.set
import com.rokt.modelmapper.testutils.MockkUnitTest
import com.rokt.modelmapper.uimodel.Address
import com.rokt.modelmapper.uimodel.CatalogImageWrapperModel
import com.rokt.modelmapper.uimodel.CatalogItemModel
import com.rokt.modelmapper.uimodel.CreativeLink
import com.rokt.modelmapper.uimodel.CreativeModel
import com.rokt.modelmapper.uimodel.Module
import com.rokt.modelmapper.uimodel.OfferImageModel
import com.rokt.modelmapper.uimodel.OfferModel
import com.rokt.modelmapper.uimodel.ResponseOptionModel
import com.rokt.modelmapper.uimodel.TransactionData
import com.rokt.modelmapper.utils.MAX_RENDERED_TEXT_LENGTH
import io.mockk.every
import io.mockk.mockk
import junit.framework.TestCase.assertTrue
import junitparams.JUnitParamsRunner
import junitparams.Parameters
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import org.hamcrest.CoreMatchers.instanceOf
import org.hamcrest.CoreMatchers.`is`
import org.hamcrest.CoreMatchers.notNullValue
import org.hamcrest.CoreMatchers.nullValue
import org.hamcrest.MatcherAssert.assertThat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit
import kotlin.system.measureNanoTime

@RunWith(JUnitParamsRunner::class)
class DataBindingImplTest : MockkUnitTest() {

    private val dataBinding: DataBinding = DataBindingImpl()

    private val offer: OfferModel = mockk(relaxed = true) {
        every { creative } returns mockk(relaxed = true) {
            every { responseOptions } returns
                persistentMapOf(
                    Pair(
                        "positive",
                        mockk(relaxed = true) {
                            every { properties } returns mockk(relaxed = true) {
                                every { get(key = any<TypedKey<Any>>()) } returns null
                                every { get(TypedKey<String>("instanceGuid")) } returns "positiveGuid0"
                                every { get(TypedKey<String>("shortLabel")) } returns "Thank You"
                            }
                        },
                    ),
                    Pair(
                        "negative",
                        mockk(relaxed = false) {
                            every { properties } returns mockk(relaxed = true) {
                                every { get(key = any<TypedKey<Any>>()) } returns null
                                every { get(TypedKey<String>("instanceGuid")) } returns "negativeGuid0"
                                every { get(TypedKey<String>("shortLabel")) } returns "No thanks"
                            }
                        },
                    ),
                )
            every { copy } returns persistentMapOf(
                Pair("disclaimer", "test disclaimer"),
                Pair("title", "test title"),
                Pair("carousel.image.horizontal.1.title", "horizontal 1"),
                Pair("carousel.image.vertical.3.title", "vertical 3"),
            )
            every { links } returns persistentMapOf(
                "termsCondition" to CreativeLink("https://rokt.com", "Terms"),
            )
            every { images } returns persistentMapOf(
                Pair(
                    "creativeCarouselImageHorizontal.1",
                    OfferImageModel(
                        properties = mockk(relaxed = true) {
                            every { get(TypedKey<String>("title")) } returns "creativeImage 1 !!!"
                        },
                    ),
                ),
                Pair(
                    "creativeCarouselImageVertical.3",
                    OfferImageModel(
                        properties = mockk(relaxed = true) {
                            every { get(TypedKey<String>("title")) } returns "creativeImage 3 !!!"
                        },
                    ),
                ),
            )
        }
        every { transactionData } returns TransactionData(
            shippingAddress = Address(name = "John Doe", city = "New York"),
            confirmationRef = "CONF-123",
        )
        every { catalogItems } returns listOf<CatalogItemModel>(
            mockk(relaxed = true) {
                every { copy } returns mapOf("provider.supplierName" to "Acme Co")
                every { properties } returns mockk(relaxed = false) {
                    every { get(key = any<TypedKey<Any>>()) } returns null
                    every { get(TypedKey<String>("positiveResponseText1")) } returns "Add to order 1"
                    every { get(TypedKey<String>("negativeResponseText1")) } returns "Dismiss 1"
                }

                every { imageWrapper } returns mockk(relaxed = false) {
                    every { properties } returns mockk(relaxed = false) {
                        every { get(key = any<TypedKey<Any>>()) } returns null
                        every { get(TypedKey<OfferImageModel>("catalogItemImage1")) } returns mockk(relaxed = false) {
                            every { properties } returns mockk(relaxed = false) {
                                every { get(TypedKey<String>("light")) } returns "light1"
                                every { get(TypedKey<String>("dark")) } returns "dark1"
                                every { get(TypedKey<String>("alt")) } returns "alt1"
                                every { get(TypedKey<String>("title")) } returns "title1"
                            }
                        }
                    }
                }
            },
            mockk(relaxed = true) {
                every { properties } returns mockk(relaxed = false) {
                    every { get(key = any<TypedKey<Any>>()) } returns null
                    every { get(TypedKey<String>("positiveResponseText2")) } returns "Add to order 2"
                    every { get(TypedKey<String>("negativeResponseText2")) } returns "Dismiss 2"
                }

                every { imageWrapper } returns mockk(relaxed = false) {
                    every { properties } returns mockk(relaxed = false) {
                        every { get(key = any<TypedKey<Any>>()) } returns null
                        every { get(TypedKey<OfferImageModel>("catalogItemImage2")) } returns mockk(relaxed = false) {
                            every { properties } returns mockk(relaxed = false) {
                                every { get(TypedKey<String>("light")) } returns "light2"
                                every { get(TypedKey<String>("dark")) } returns "dark2"
                                every { get(TypedKey<String>("alt")) } returns "alt2"
                                every { get(TypedKey<String>("title")) } returns "title2"
                            }
                        }
                    }
                }
            },
        ).toImmutableList()
    }

    @Test
    fun `binding passes only template slots to the render resolver`() {
        val literalCopy = "Example: %^TOTAL_OFFERS^%"
        val offerWithLiteralCopy = OfferModel(
            campaignId = "example",
            creative = CreativeModel(
                referralCreativeId = "example",
                instanceGuid = "example",
                token = "",
                responseOptions = persistentMapOf(),
                copy = persistentMapOf("title" to literalCopy),
                images = persistentMapOf(),
                links = persistentMapOf("termsCondition" to CreativeLink("https://example.com", "Terms")),
                icons = persistentMapOf(),
            ),
            catalogItems = persistentListOf(),
        )
        val value = dataBinding.bindValue(
            "%^DATA.creativeCopy.title^% %^STATE.TotalOffers^% %^DATA.creativeLink.termsCondition^%",
            offerModel = offerWithLiteralCopy,
        )
        check(value is BindData.Value)
        val resolved = mutableListOf<String>()

        val rendered = value.render { template ->
            resolved.add(template)
            template.replace("%^TOTAL_OFFERS^%", "3")
        }

        assertEquals(listOf("%^TOTAL_OFFERS^%"), resolved)
        assertEquals("$literalCopy 3 <a href=\"https://example.com\">Terms</a>", rendered)
    }

    @Test
    fun `when bind data is called with no offer, then default value should return`() {
        // Act
        val value: BindData =
            dataBinding.bindValue(
                "%^DATA.creativeCopy.title|DATA.creativeCopy.copy|defaultValue^%",
                offerModel = null,
            )

        // Assert
        assertTrue(value is BindData.Value && value.text == "defaultValue")
    }

    @Test
    fun `when bind data is called with no offer and default value, then undefined bindValue is returned`() {
        // Act
        val value = dataBinding.bindValue("%^DATA.xxxx.title|DATA.xxxx.copy^%", offerModel = null)

        // Assert
        assertEquals(value, BindData.Undefined)
    }

    @Test
    fun `when bind data is called with creativeResponse namespace and valid responseKey then correct value should be retrieved`() {
        // Act
        val value: BindData =
            dataBinding.bindValue("%^DATA.creativeResponse.shortLabel|defaultValue^%", "positive", offer)

        // Assert
        assertTrue(value is BindData.Value && value.text == "Thank You")
    }

    @Test
    fun `when bind data is called with creativeResponse namespace and invalid responseKey then undefined bindValue is returned`() {
        // Act
        val value = dataBinding.bindValue("%^DATA.creativeResponse.shortLabel^%", "neutral", offer)

        // Assert
        assertEquals(value, BindData.Undefined)
    }

    @Test
    fun `when bind data is called with creativeResponse namespace and invalid responseKey with default value then default value should be retrieved`() {
        // Act
        val value: BindData =
            dataBinding.bindValue("%^DATA.creativeResponse.shortLabel|defaultValue^%", "neutral", offer)

        // Assert
        assertTrue(value is BindData.Value && value.text == "defaultValue")
    }

    @Test
    fun `when bind data is called with creativeCopy namespace then correct value should be retrieved`() {
        // Act
        val value: BindData =
            dataBinding.bindValue("%^DATA.creativeCopy.disclaimer|defaultValue^%", offerModel = offer)

        // Assert
        assertTrue(value is BindData.Value && value.text == "test disclaimer")
    }

    @Test
    fun `when bind data is called with creativeCopy namespace and some other copy then correct value should be retrieved`() {
        // Act
        val value: BindData =
            dataBinding.bindValue(
                "This is %^DATA.creativeCopy.disclaimer|defaultValue^% and %^DATA.creativeResponse.shortLabel|defaultValue^% he \n sd %^DATA.creativeCopy.wrongKey|DATA.creativeCopy.disclaimer|defaultValue^%",
                contextKey = "positive",
                offerModel = offer,
            )

        // Assert
        assertTrue(
            value is BindData.Value &&
                value.text == "This is test disclaimer and Thank You he \n sd test disclaimer",
        )
    }

    @Test
    fun `when bind data is called with multiple creativeCopy namespace then correct value should be retrieved`() {
        // Act
        val value: BindData =
            dataBinding.bindValue(
                "%^DATA.creativeCopy.wrongKey|DATA.creativeCopy.disclaimer|defaultValue^%",
                offerModel = offer,
            )

        // Assert
        assertTrue(value is BindData.Value && value.text == "test disclaimer")
    }

    @Test
    fun `when bind data is called with creativeCopy namespace and invalid pathkey then undefined bindValue is returned`() {
        // Act
        val value = dataBinding.bindValue("%^DATA.creativeCopy.wrongKey^%", offerModel = offer)

        // Assert
        assertEquals(value, BindData.Undefined)
    }

    @Test
    fun `when bind model is called with valid input key and ResponseOption class then correct value should be retrieved`() {
        // Act
        val value =
            bindModel<ResponseOptionModel>(
                "positive",
                offerModel = offer,
            )

        // Assert
        assertThat(value, `is`(notNullValue()))
        assertThat(value, `is`(instanceOf(ResponseOptionModel::class.java)))
        assertThat((value as ResponseOptionModel).properties[TypedKey<String>("instanceGuid")], `is`("positiveGuid0"))
    }

    @Test
    fun `when bind model is called with invalid input key and ResponseOption class then null should be retrieved`() {
        // Act
        val value =
            bindModel<ResponseOptionModel>(
                "invalidkey",
                offerModel = offer,
            )

        // Assert
        assertThat(value, `is`(nullValue()))
    }

    @Test
    fun `when bind model is called with add-to-cart module name, valid input key and OfferImageModel class then correct value should be retrieved`() {
        // Act
        val value =
            bindModel<OfferImageModel>(
                "catalogItemImage1",
                offerModel = offer,
                module = Module.AddToCart,
                itemIndex = 0,
            )

        // Assert
        assertThat(value, `is`(notNullValue()))
        assertThat(value, `is`(instanceOf(OfferImageModel::class.java)))
        assertThat((value as OfferImageModel).properties[TypedKey<String>("light")], `is`("light1"))
        assertThat((value).properties[TypedKey<String>("dark")], `is`("dark1"))
        assertThat((value).properties[TypedKey<String>("alt")], `is`("alt1"))
        assertThat((value).properties[TypedKey<String>("title")], `is`("title1"))
    }

    @Test
    fun `when bind model is called with add-to-cart module name, valid invalid key and OfferImageModel class then null should be retrieved`() {
        // Act
        val value =
            bindModel<OfferImageModel>(
                "invalidCatalogItemImage1",
                offerModel = offer,
                module = Module.AddToCart,
                itemIndex = 0,
            )

        // Assert
        assertThat(value, `is`(nullValue()))
    }

    @Test
    fun `when bind model is called for OfferImageModel with multiple keys, it should return the first valid one`() {
        // Act
        val value =
            bindModel<OfferImageModel>(
                "invalidKey|creativeCarouselImageVertical.3",
                offerModel = offer,
            )

        // Assert
        assertThat(value, `is`(notNullValue()))
        assertThat(value, `is`(instanceOf(OfferImageModel::class.java)))
        assertThat((value as OfferImageModel).properties[TypedKey<String>("title")], `is`("creativeImage 3 !!!"))
    }

    @Test
    fun `when bind model is called for OfferImageModel with multiple keys with spaces, it should return the first valid one`() {
        // Act
        val value =
            bindModel<OfferImageModel>(
                " invalidKey | creativeCarouselImageVertical.3 ",
                offerModel = offer,
            )

        // Assert
        assertThat(value, `is`(notNullValue()))
        assertThat(value, `is`(instanceOf(OfferImageModel::class.java)))
        assertThat((value as OfferImageModel).properties[TypedKey<String>("title")], `is`("creativeImage 3 !!!"))
    }

    @Test
    fun `when bind model is called for OfferImageModel with multiple keys, and none of them matches, it should return null`() {
        // Act
        val value =
            bindModel<OfferImageModel>(
                "invalidKey|anotherInvalidKey",
                offerModel = offer,
            )

        // Assert
        assertThat(value, `is`(nullValue()))
    }

    @Test
    fun `when bind model is called for OfferImageModel and AddToCart module with multiple keys, it should return the first valid one`() {
        // Act
        val value =
            bindModel<OfferImageModel>(
                "invalidKey|catalogItemImage1",
                offerModel = offer,
                module = Module.AddToCart,
                itemIndex = 0,
            )

        // Assert
        assertThat(value, `is`(notNullValue()))
        assertThat(value, `is`(instanceOf(OfferImageModel::class.java)))
        assertThat((value as OfferImageModel).properties[TypedKey<String>("title")], `is`("title1"))
    }

    @Test
    fun `when getOfferImages is called with a valid prefix, it should return matching images`() {
        // Act
        val result = getOfferImages("creativeCarouselImageHorizontal", offer)

        // Assert
        assertThat(result.size, `is`(1))
        assertThat(result.containsKey(1), `is`(true))
        assertThat(result[1]?.properties?.get(TypedKey<String>("title")), `is`("creativeImage 1 !!!"))
    }

    @Test
    fun `when getOfferImages is called with multiple prefixes, it should return matching images`() {
        // Act
        val result = getOfferImages("invalidKey|creativeCarouselImageVertical", offer)

        // Assert
        assertThat(result.size, `is`(1))
        assertThat(result.containsKey(3), `is`(true))
        assertThat(result[3]?.properties?.get(TypedKey<String>("title")), `is`("creativeImage 3 !!!"))
    }

    @Test
    fun `when getOfferImages is called with prefixes with spaces, it should trim them and return matching images`() {
        // Act
        val result = getOfferImages(" invalidKey | creativeCarouselImageVertical ", offer)

        // Assert
        assertThat(result.size, `is`(1))
        assertThat(result.containsKey(3), `is`(true))
    }

    @Test
    fun `when getOfferImages is called with an invalid prefix, it should return an empty map`() {
        // Act
        val result = getOfferImages("invalidPrefix", offer)

        // Assert
        assertThat(result.isEmpty(), `is`(true))
    }

    @Test
    fun `when getOfferImages is called with a null offer, it should return an empty map`() {
        // Act
        val result = getOfferImages("creativeCarouselImageHorizontal", null)

        // Assert
        assertThat(result.isEmpty(), `is`(true))
    }

    @Test
    fun `when getOfferImages finds no numbered images, it should fall back to the image under the exact key`() {
        // Arrange
        val image = OfferImageModel(HMap())
        val offer = offerWithImages("creativeImage.hero" to image)

        // Act
        val result = getOfferImages("invalidKey|creativeImage.hero", offer)

        // Assert
        assertThat(result, `is`(mapOf(1 to image)))
    }

    @Test
    fun `when getOfferImages finds numbered images, it should ignore the image under the exact key`() {
        // Arrange
        val first = OfferImageModel(HMap())
        val second = OfferImageModel(HMap())
        val offer = offerWithImages(
            "creativeImage.hero" to OfferImageModel(HMap()),
            "creativeImage.hero.2" to second,
            "creativeImage.hero.1" to first,
        )

        // Act
        val result = getOfferImages("creativeImage.hero", offer)

        // Assert
        assertThat(result, `is`(mapOf(1 to first, 2 to second)))
    }

    private fun offerWithImages(vararg entries: Pair<String, OfferImageModel>): OfferModel = mockk(relaxed = true) {
        every { creative } returns mockk(relaxed = true) {
            every { images } returns persistentMapOf(*entries)
        }
    }

    @Test
    fun `when bind value is called with a long unterminated data token, it should complete quickly and leave the text unchanged`() {
        // Arrange - a long run of key characters with no closing "^%" delimiter. This shape used
        // to make the placeholder regex's matching cost grow quadratically with the input length
        // because two adjacent greedy character classes could split the run between them in many
        // equivalent ways before giving up.
        val unterminatedToken = "%^DATA." + "a".repeat(20_000)

        // Act
        var value: BindData? = null
        val elapsedNanos = measureNanoTime {
            value = dataBinding.bindValue(unterminatedToken, offerModel = offer)
        }

        // Assert - completes well within a generous bound (fixed matching is linear and takes low
        // single-digit milliseconds for this input; a reintroduced quadratic regex would take
        // several seconds or more here), and since no closing delimiter exists, no substitution
        // happens and the original text passes through unchanged.
        assertTrue(
            "expected placeholder matching to complete quickly, took ${elapsedNanos / 1_000_000}ms",
            elapsedNanos < TimeUnit.SECONDS.toNanos(5),
        )
        assertTrue(value is BindData.Value && (value as BindData.Value).text == unterminatedToken)
    }

    @Test
    fun `when bind value is called with a long unterminated state token, it should complete quickly and leave the text unchanged`() {
        // Arrange - same shape as above but for the STATE namespace, which is also checked by the
        // separately anchored isStateTemplate regex.
        val unterminatedToken = "%^STATE." + "a".repeat(20_000)

        // Act
        var value: BindData? = null
        val elapsedNanos = measureNanoTime {
            value = dataBinding.bindValue(unterminatedToken, offerModel = offer)
        }

        // Assert
        assertTrue(
            "expected placeholder matching to complete quickly, took ${elapsedNanos / 1_000_000}ms",
            elapsedNanos < TimeUnit.SECONDS.toNanos(5),
        )
        assertTrue(value is BindData.Value && (value as BindData.Value).text == unterminatedToken)
    }

    @Test(timeout = 2000)
    fun `when bind value is called with many unterminated data tokens, it should complete quickly and leave the text unchanged`() {
        // Arrange - every token opens a fallback but none closes it, so each opener used to scan
        // the rest of the text for a terminator that never comes.
        val text = "%^DATA.a|".repeat(50_000)

        // Act
        val result = dataBinding.bindValue(text, offerModel = offer)

        // Assert
        assertEquals(text, (result as BindData.Value).text)
    }

    @Test(timeout = 2000)
    fun `when bind value is called with many unterminated state tokens, it should complete quickly and leave the text unchanged`() {
        // Arrange - same shape as above for the STATE namespace, which the anchored isStateTemplate
        // regex also checks.
        val text = "%^STATE.a|".repeat(50_000)

        // Act
        val result = dataBinding.bindValue(text, offerModel = offer)

        // Assert
        assertEquals(text, (result as BindData.Value).text)
    }

    @Test
    fun `when bind value is called with a missing key and fallback text, it should bind to the fallback text`() {
        // Act
        val result = dataBinding.bindValue("%^DATA.missing|fallback^%", offerModel = offer)

        // Assert
        assertEquals("fallback", (result as BindData.Value).text)
    }

    @Test
    fun `when bind value is called with fallback text that contains a caret, it should leave the text unchanged`() {
        // Act
        val result = dataBinding.bindValue("%^DATA.x|a^b^%", offerModel = offer)

        // Assert - fallback text ends at the next caret, so this token is not a placeholder.
        assertEquals("%^DATA.x|a^b^%", (result as BindData.Value).text)
    }

    @Test
    fun `when bind value is called with an unterminated token before a valid token, it should still bind the valid token`() {
        // Act
        val result = dataBinding.bindValue("%^DATA.a|%^DATA.missing|ok^%", offerModel = offer)

        // Assert - the unterminated token stays as text and does not swallow the token after it,
        // which resolves to its fallback.
        assertEquals("%^DATA.a|ok", (result as BindData.Value).text)
    }

    @Test
    fun `when getCatalogItemImages is called, it orders keys by trailing number then lexicographically`() {
        // Arrange
        val image1 = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "url1") })
        val image2 = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "url2") })
        val image02 = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "url02") })
        val image10 = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "url10") })
        val imageAlpha = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "urlAlpha") })
        val imageBeta = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "urlBeta") })
        val imageNewline = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "urlNewline") })
        val imageNonAscii = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "urlNonAscii") })
        val imageOverflow = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "urlOverflow") })
        val item = mockk<CatalogItemModel>(relaxed = true) {
            every { imageWrapper } returns CatalogImageWrapperModel(
                HMap().apply {
                    set(TypedKey<OfferImageModel>("img_10"), image10)
                    set(TypedKey<OfferImageModel>("beta"), imageBeta)
                    set(TypedKey<OfferImageModel>("img_2"), image2)
                    set(TypedKey<OfferImageModel>("c_2147483648"), imageOverflow)
                    set(TypedKey<OfferImageModel>("b_\u0663"), imageNonAscii)
                    set(TypedKey<OfferImageModel>("alpha"), imageAlpha)
                    set(TypedKey<OfferImageModel>("img_02"), image02)
                    set(TypedKey<OfferImageModel>("a_0\n"), imageNewline)
                    set(TypedKey<OfferImageModel>("img_1"), image1)
                },
            )
        }
        val testOffer = mockk<OfferModel>(relaxed = true) {
            every { catalogItems } returns listOf(item).toImmutableList()
        }

        // Act
        val result = getCatalogItemImages(testOffer, 0, Module.StandardMarketing)

        // Equal ranks sort by key. Suffixes ending in a newline or a non-ASCII digit,
        // and numbers too large for Int, sort lexically after the numbered keys.
        assertEquals(
            mapOf(
                0 to image1,
                1 to image02,
                2 to image2,
                3 to image10,
                4 to imageNewline,
                5 to imageAlpha,
                6 to imageNonAscii,
                7 to imageBeta,
                8 to imageOverflow,
            ),
            result,
        )
    }

    @Test(timeout = 2000)
    fun `when getCatalogItemImages is called with long digit-prefixed non-numeric keys, it completes linearly`() {
        // Arrange - an unanchored (\d+)$ regex would backtrack quadratically over long runs of
        // digits followed by a non-digit character.
        val pathologicalKey = "0".repeat(50_000) + "a"
        val image = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "url") })
        val otherImage = OfferImageModel(HMap().apply { set(TypedKey<String>("light"), "url1") })
        val item = mockk<CatalogItemModel>(relaxed = true) {
            every { imageWrapper } returns CatalogImageWrapperModel(
                HMap().apply {
                    set(TypedKey<OfferImageModel>(pathologicalKey), image)
                    set(TypedKey<OfferImageModel>("img_1"), otherImage)
                },
            )
        }
        val testOffer = mockk<OfferModel>(relaxed = true) {
            every { catalogItems } returns listOf(item).toImmutableList()
        }

        // Act
        val result = getCatalogItemImages(testOffer, 0, Module.StandardMarketing)

        // Assert
        assertEquals(mapOf(0 to otherImage, 1 to image), result)
    }

    @Test
    fun `when bind value expands placeholders beyond MAX_BOUND_TEXT_LENGTH, it fails closed to Undefined`() {
        val largeCopy = "a".repeat(20_000)
        val largeOffer: OfferModel = mockk(relaxed = true) {
            every { creative } returns mockk(relaxed = true) {
                every { copy } returns persistentMapOf("big" to largeCopy)
            }
        }
        val template = "%^DATA.creativeCopy.big^%".repeat(10)

        val result = dataBinding.bindValue(template, offerModel = largeOffer)

        assertThat(result, instanceOf(BindData.Undefined::class.java))
    }

    @Test
    fun `when bind value expands placeholders up to MAX_BOUND_TEXT_LENGTH, it succeeds`() {
        val exactCopy = "a".repeat(MAX_BOUND_TEXT_LENGTH)
        val exactOffer: OfferModel = mockk(relaxed = true) {
            every { creative } returns mockk(relaxed = true) {
                every { copy } returns persistentMapOf("exact" to exactCopy)
            }
        }

        val result = dataBinding.bindValue("%^DATA.creativeCopy.exact^%", offerModel = exactOffer)

        assertThat(result, instanceOf(BindData.Value::class.java))
        assertEquals(exactCopy, (result as BindData.Value).text)
    }

    @Test
    fun `when bind value exceeds MAX_PLACEHOLDER_EXPANSIONS, it fails closed to Undefined`() {
        val shortOffer: OfferModel = mockk(relaxed = true) {
            every { creative } returns mockk(relaxed = true) {
                every { copy } returns persistentMapOf("x" to "1")
            }
        }

        val atLimit = dataBinding.bindValue(
            "%^DATA.creativeCopy.x^%".repeat(MAX_PLACEHOLDER_EXPANSIONS),
            offerModel = shortOffer,
        )
        val overLimit = dataBinding.bindValue(
            "%^DATA.creativeCopy.x^%".repeat(MAX_PLACEHOLDER_EXPANSIONS + 1),
            offerModel = shortOffer,
        )

        assertThat(atLimit, instanceOf(BindData.Value::class.java))
        assertEquals("1".repeat(MAX_PLACEHOLDER_EXPANSIONS), (atLimit as BindData.Value).text)
        assertThat(overLimit, instanceOf(BindData.Undefined::class.java))
    }

    @Test
    fun `when bindCatalogOptions multiplies fallbacks beyond the expansion budget, it fails closed to Undefined`() {
        val largeCopy = "a".repeat(50_000)
        val largeOffer: OfferModel = mockk(relaxed = true) {
            every { creative } returns mockk(relaxed = true) {
                every { copy } returns persistentMapOf("big" to largeCopy)
            }
        }
        // Bare lookups keep rawText short while each retained fallback RenderContent holds largeCopy.
        val fallbacks = (1..6).joinToString("|") { "DATA.creativeCopy.big" }
        val template = "%^DATA.catalogRuntime.label|$fallbacks^%"

        val result = dataBinding.bindValue(template, offerModel = largeOffer)

        assertThat(result, instanceOf(BindData.Undefined::class.java))
    }

    @Test
    fun `when bindCatalogOptions has too many options, it fails closed to Undefined`() {
        val options = (1..MAX_PLACEHOLDER_EXPANSIONS).joinToString("|") { "fallback$it" }
        val template = "%^DATA.catalogRuntime.label|$options^%"

        val result = dataBinding.bindValue(template, offerModel = offer)

        assertThat(result, instanceOf(BindData.Undefined::class.java))
    }

    @Test
    fun `when RenderContent expands repeated catalog runtime placeholders, rendered output is capped`() {
        val template = "%^DATA.catalogRuntime.label^%".repeat(20)
        val bound = dataBinding.bindValue(template, offerModel = offer) as BindData.Value
        val largeRuntimeValue = "b".repeat(10_000)

        val rendered = bound.render(
            richText = false,
            catalogValue = { if (it == "label") largeRuntimeValue else null },
            resolve = { it },
        )

        assertEquals(MAX_RENDERED_TEXT_LENGTH, rendered.length)
        assertEquals("b".repeat(MAX_RENDERED_TEXT_LENGTH), rendered)
    }

    @Test
    @Parameters(method = "getDataBindingParameters")
    fun testDataValueBinding(input: String, output: String, contextKey: String?, clazz: Class<*>, itemIndex: Int = 0) {
        println("$input $output $contextKey $clazz")

        val result = dataBinding.bindValue(input, contextKey, offer, itemIndex)

        assertThat(result, instanceOf(clazz))
        if (result is BindData.Value) {
            assertThat(result.text, `is`(output))
        }
    }

    fun getDataBindingParameters() = arrayOf(
        arrayOf(
            "Test",
            "Test",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.creativeCopy.wrongKey|^%",
            "",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.creativeCopy.wrongKey|default^%",
            "default",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Test%^DATA.creativeCopy.wrongKey|^% data",
            "Test data",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.creativeCopy.disclaimer^%",
            "test disclaimer",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.creativeResponse.shortLabel^%",
            "Thank You",
            "positive",
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.creativeCopy.carousel.image.horizontal.1.title^%",
            "horizontal 1",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.creativeCopy.carousel.image.vertical.3.title^%",
            "vertical 3",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Hello %^DATA.creativeCopy.disclaimer^% middle %^DATA.creativeCopy.title^% test-value",
            "Hello test disclaimer middle test title test-value",
            "positive",
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Hello %^DATA.creativeCopy.invalid|default1^% middle %^DATA.creativeCopy.anotherInvalid|default2^% test-value",
            "Hello default1 middle default2 test-value",
            "positive",
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Hello %^DATA.creativeCopy.invalid|DATA.creativeCopy.disclaimer^% middle %^DATA.creativeCopy.anotherInvalid|DATA.creativeCopy.title^% test-value",
            "Hello test disclaimer middle test title test-value",
            "positive",
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Some prefix %^DATA.creativeCopy.disclaimer^% some middle %^DATA.creativeResponse.shortLabel^% some suffix",
            "Some prefix test disclaimer some middle Thank You some suffix",
            "positive",
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Some prefix %^DATA.creativeCopy.disclaimer^% some middle %^DATA.creativeResponse.wrongKey|^%some suffix",
            "Some prefix test disclaimer some middle some suffix",
            "positive",
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^STATE.IndicatorPosition^%",
            "",
            null,
            BindData.State::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.creativeLink.termsCondition^%",
            "<a href=\"https://rokt.com\">Terms</a>",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Some text <b>%^DATA.creativeLink.termsCondition^%</b>",
            "Some text <b><a href=\"https://rokt.com\">Terms</a></b>",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.creativeLink.invalid|something^%",
            "something",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^WRONG.creativeLink.invalid|something^%",
            "%^WRONG.creativeLink.invalid|something^%",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.catalogItem.positiveResponseText1|something^%",
            "Add to order 1",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.catalogItem.negativeResponseText1|something^%",
            "Dismiss 1",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.catalogItem.positiveResponseText2|something^%",
            "Add to order 2",
            null,
            BindData.Value::class.java,
            1,
        ),
        arrayOf(
            "%^DATA.catalogItem.negativeResponseText2|something^%",
            "Dismiss 2",
            null,
            BindData.Value::class.java,
            1,
        ),
        arrayOf(
            "%^DATA.catalogItem.wrongKey|something^%",
            "something",
            null,
            BindData.Value::class.java,
            1,
        ),
        arrayOf(
            "%^DATA.catalogItem.images.catalogItemImage1.light^%",
            "light1",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.catalogItem.images.catalogItemImage2.light^%",
            "light2",
            null,
            BindData.Value::class.java,
            1,
        ),
        arrayOf(
            "%^DATA.catalogItem.images.catalogItemImage2.light|^%",
            "",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.catalogItem.images.catalogItemImage1^%",
            "",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.catalogRuntime.total|default-total^%",
            "%^DATA.catalogRuntime.total|default-total^%",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.catalogItem.copy.provider.supplierName | Rokt^%",
            "Acme Co",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.catalogItem.copy.provider.missing | Rokt^%",
            "Rokt",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.transactionData.shippingAddress.name | ^%",
            "John Doe",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.transactionData.shippingAddress.city^%",
            "New York",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.transactionData.confirmationRef^%",
            "CONF-123",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.transactionData.billingAddress.name | N/A^%",
            "N/A",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Supplied by %^DATA.catalogItem.copy.provider.supplierName | Rokt^% to %^DATA.transactionData.shippingAddress.name | ^%",
            "Supplied by Acme Co to John Doe",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "%^DATA.creativeImage.creativeCarouselImageHorizontal.1.title^%",
            "creativeImage 1 !!!",
            null,
            BindData.Value::class.java,
            1,
        ),
        arrayOf(
            "%^DATA.creativeImage.creativeCarouselImageVertical.3.title^%",
            "creativeImage 3 !!!",
            null,
            BindData.Value::class.java,
            1,
        ),
        arrayOf(
            "%^STATE.Something^%",
            "",
            null,
            BindData.Undefined::class.java,
            0,
        ),
        arrayOf(
            "%^STATE.TotalOffers^%",
            "%^TOTAL_OFFERS^%",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Offer count %^STATE.TotalOffers|^%.",
            "Offer count %^TOTAL_OFFERS^%.",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Current offer is %^STATE.IndicatorPosition^%",
            "Current offer is %^CURRENT_OFFER^%",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Current offer is %^STATE.indicatorPosition^%",
            "Current offer is %^CURRENT_OFFER^%",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Offers %^STATE.IndicatorPosition|^% of %^STATE.TotalOffers|^%",
            "Offers %^CURRENT_OFFER^% of %^TOTAL_OFFERS^%",
            null,
            BindData.Value::class.java,
            0,
        ),
        arrayOf(
            "Offers %^STATE.indicatorPosition|^% of %^STATE.totalOffers|^%",
            "Offers %^CURRENT_OFFER^% of %^TOTAL_OFFERS^%",
            null,
            BindData.Value::class.java,
            0,
        ),
    )
}
