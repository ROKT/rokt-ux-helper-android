package com.rokt.roktux.utils

import android.app.Activity
import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.roktux.viewmodel.layout.LayoutContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class UrlSchemeValidationTest {

    @Test
    fun `openUrl launches valid http and https links with browsable category`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val urls = listOf(
            "https://example.test/offer?a=1&b=2#top" to "https://example.test/offer?a=1&b=2#top",
            "HTTPS://Example.Test:443/offer" to "https://Example.Test:443/offer",
            "http://example.test:8080/path" to "http://example.test:8080/path",
            "https://[::1]:8443/offer" to "https://[::1]:8443/offer",
            "https://[2001:db8::1]/offer" to "https://[2001:db8::1]/offer",
            "https://[2001:db8:0:0:0:0:2:1]/offer" to "https://[2001:db8:0:0:0:0:2:1]/offer",
            "https://[::ffff:192.0.2.128]/offer" to "https://[::ffff:192.0.2.128]/offer",
            "https://b\u00fccher.example.test/offer" to "https://b\u00fccher.example.test/offer",
            "https://my_host.example.com/offer" to "https://my_host.example.com/offer",
            " https://example.test/offer\n" to "https://example.test/offer",
            "https://example.test/search?q=a b" to "https://example.test/search?q=a b",
        )

        urls.forEach { (url, expectedData) ->
            var succeededId: String? = null
            var error: Throwable? = null

            app.openUrl(
                url = url,
                id = "link-1",
                successCallback = { id -> succeededId = id },
                errorCallback = { throwable -> error = throwable },
            )

            val startedIntent = shadowOf(app).nextStartedActivity
            assertNotNull("Expected intent for $url", startedIntent)
            assertEquals(Intent.ACTION_VIEW, startedIntent.action)
            assertTrue(startedIntent.hasCategory(Intent.CATEGORY_BROWSABLE))
            assertTrue((startedIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
            assertEquals(expectedData, startedIntent.dataString)
            assertNull(startedIntent.component)
            assertNull(startedIntent.`package`)
            assertNull(startedIntent.selector)
            assertEquals("link-1", succeededId)
            assertNull(error)
        }
    }

    @Test
    fun `openUrl launches custom and opaque external schemes with browsable category`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val urls = listOf(
            "myapp://offer/1" to "myapp://offer/1",
            "market://details?id=x" to "market://details?id=x",
            "mailto:a@example.com" to "mailto:a@example.com",
            "tel:+15550100" to "tel:+15550100",
            " MAILTO:a@example.com\n" to "mailto:a@example.com",
        )

        urls.forEach { (url, expectedData) ->
            var succeededId: String? = null
            var error: Throwable? = null

            app.openUrl(
                url = url,
                id = "link-1",
                successCallback = { id -> succeededId = id },
                errorCallback = { throwable -> error = throwable },
            )

            val startedIntent = shadowOf(app).nextStartedActivity
            assertNotNull("Expected intent for $url", startedIntent)
            assertEquals(Intent.ACTION_VIEW, startedIntent.action)
            assertTrue(startedIntent.hasCategory(Intent.CATEGORY_BROWSABLE))
            assertTrue((startedIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
            assertEquals(expectedData, startedIntent.dataString)
            assertEquals("link-1", succeededId)
            assertNull(error)
        }
    }

    @Test
    fun `openUrl keeps a wrapped Activity in its own task`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val context = ContextWrapper(activity)
        var error: Throwable? = null

        context.openUrl("https://example.test/offer", "link-1", {}, { error = it })

        val startedIntent = shadowOf(activity).nextStartedActivity
        assertNotNull(startedIntent)
        assertEquals(0, startedIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertNull(error)
    }

    @Test
    fun `openUrl rejects denylisted schemes and malformed URLs without starting an activity`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val disallowedUrls = listOf(
            "",
            "   ",
            "javascript:alert(1)",
            "JAVASCRIPT:alert(1)",
            "data:text/html,<script>alert(1)</script>",
            "DATA:text/plain,hello",
            "file:///etc/passwd",
            "FILE:///etc/passwd",
            "content://com.example.provider/secret",
            "CONTENT://com.example.provider/secret",
            "intent://scan/#Intent;scheme=zxing;end",
            "INTENT://scan/#Intent;scheme=zxing;end",
            "example.test/offer",
            "mailto:",
            "java script:alert(1)",
            "\u212Aapp://offer/1",
            "https://",
            "https:///path",
            "https:example.test",
            "https://[deadbeef]/offer",
            "https://[1:]/offer",
            "https://[:1]/offer",
            "https://[::::]/offer",
            "https://[:::1]/offer",
            "https://[1:2]/offer",
            "https://[1::2::3]/offer",
            "https://[12345::1]/offer",
            "https://[1:2:3:4:5:6:7:8:9]/offer",
            "https://[1:2:3:4:5:6:7:8::]/offer",
            "https://[::ffff:192.0.2.256]/offer",
            "https://[::ffff:01.0.2.1]/offer",
            "https://[192.0.2.1::]/offer",
            "https://-example.test/offer",
            "https://example-.test/offer",
            "https://trusted.test@evil.test/offer",
            "https://exa mple.test/offer",
            "https://example.test:0/offer",
            "https://example.test:65536/offer",
            "https://example.test:abc/offer",
            "https://example.test:/offer",
            "https://example.test/offer\nnext",
            "https://example.test/offer\u0085next",
            "https://example.test/offer\u0090next",
            "myapp://offer\n1",
        )

        disallowedUrls.forEach { url ->
            var succeeded = false
            var error: Throwable? = null

            app.openUrl(
                url = url,
                id = "link-1",
                successCallback = { succeeded = true },
                errorCallback = { throwable -> error = throwable },
            )

            assertNull("No activity should start for $url", shadowOf(app).nextStartedActivity)
            assertTrue("Success callback should not run for $url", !succeeded)
            assertTrue("Expected IllegalArgumentException for $url", error is IllegalArgumentException)
        }
    }

    @Test
    fun `InternalActivityResultContract accepts valid web URLs including underscore hosts and trimmed whitespace`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val contract = InternalActivityResultContract()
        val urls = listOf(
            "HTTPS://example.test/offer" to "https://example.test/offer",
            "https://my_host.example.com/offer" to "https://my_host.example.com/offer",
            " https://example.test/offer\n" to "https://example.test/offer",
        )

        urls.forEach { (url, expectedData) ->
            val effect = LayoutContract.LayoutEffect.OpenUrlInternal(
                url = url,
                id = "valid-id",
                onClose = {},
                onError = { _, _ -> fail("Unexpected error for $url") },
            )
            val intent = contract.createIntent(app, effect)
            assertEquals(expectedData, intent.dataString)
        }
    }

    @Test
    fun `InternalActivityResultContract rejects non-web schemes without overwriting prior state`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val contract = InternalActivityResultContract()
        var closedId: String? = null

        val validEffect = LayoutContract.LayoutEffect.OpenUrlInternal(
            url = "HTTPS://example.test/offer",
            id = "valid-id",
            onClose = { id -> closedId = id },
            onError = { _, _ -> fail("Unexpected error") },
        )
        val intent = contract.createIntent(app, validEffect)
        assertEquals("https://example.test/offer", intent.dataString)

        val rejectedUrls = listOf(
            "javascript:alert(1)",
            "data:text/html,<script>alert(1)</script>",
            "file:///etc/passwd",
            "content://com.example.provider/secret",
            "intent://scan/#Intent;scheme=zxing;end",
            "myapp://offer/1",
            "market://details?id=x",
            "mailto:a@example.com",
            "tel:+15550100",
        )
        rejectedUrls.forEach { url ->
            val invalidEffect = LayoutContract.LayoutEffect.OpenUrlInternal(
                url = url,
                id = "invalid-id",
                onClose = { fail("Invalid URL must not overwrite onClose") },
                onError = { _, _ -> },
            )
            try {
                contract.createIntent(app, invalidEffect)
                fail("Expected IllegalArgumentException for $url")
            } catch (expected: IllegalArgumentException) {
                assertNotNull(expected.message)
            }
        }

        contract.parseResult(Activity.RESULT_OK, null).invoke()
        assertEquals("valid-id", closedId)
    }
}
