package com.rokt.roktux

import android.app.Application
import android.content.ActivityNotFoundException
import androidx.activity.result.ActivityResultLauncher
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.roktux.utils.InternalActivityResultContract
import com.rokt.roktux.viewmodel.layout.LayoutContract
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoktLayoutCustomTabLaunchTest {

    @Test
    fun `launchCustomTabEffect invokes onError when launcher throws ActivityNotFoundException`() {
        val expectedException = ActivityNotFoundException("No browser available")
        val launcher = mockk<ActivityResultLauncher<LayoutContract.LayoutEffect.OpenUrlInternal>>()
        every { launcher.launch(any()) } throws expectedException

        var capturedId: String? = null
        var capturedThrowable: Throwable? = null
        val effect = LayoutContract.LayoutEffect.OpenUrlInternal(
            url = "https://example.com",
            id = "link-1",
            onClose = {},
            onError = { id, throwable ->
                capturedId = id
                capturedThrowable = throwable
            },
        )

        launchCustomTabEffect(launcher, effect)

        assertEquals("link-1", capturedId)
        assertSame(expectedException, capturedThrowable)
    }

    @Test
    fun `launchCustomTabEffect invokes onError when contract rejects disallowed URL scheme`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val contract = InternalActivityResultContract()
        val launcher = mockk<ActivityResultLauncher<LayoutContract.LayoutEffect.OpenUrlInternal>>()
        every { launcher.launch(any()) } answers {
            contract.createIntent(app, firstArg())
        }

        var capturedId: String? = null
        var capturedThrowable: Throwable? = null
        val effect = LayoutContract.LayoutEffect.OpenUrlInternal(
            url = "javascript:alert(1)",
            id = "link-2",
            onClose = {},
            onError = { id, throwable ->
                capturedId = id
                capturedThrowable = throwable
            },
        )

        launchCustomTabEffect(launcher, effect)

        assertEquals("link-2", capturedId)
        assertTrue(capturedThrowable is IllegalArgumentException)
    }
}
