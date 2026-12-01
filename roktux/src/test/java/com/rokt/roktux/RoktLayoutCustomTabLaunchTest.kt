package com.rokt.roktux

import android.content.ActivityNotFoundException
import androidx.activity.result.ActivityResultLauncher
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.roktux.viewmodel.layout.LayoutContract
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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
}
