package com.rokt.roktux.utils

import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContract
import androidx.browser.customtabs.CustomTabsIntent
import com.rokt.roktux.viewmodel.layout.LayoutContract

internal class InternalActivityResultContract :
    ActivityResultContract<LayoutContract.LayoutEffect.OpenUrlInternal, () -> Unit>() {
    private var id: String = ""
    private var onClose: (String) -> Unit = {}

    override fun createIntent(context: Context, input: LayoutContract.LayoutEffect.OpenUrlInternal): Intent {
        val uri = input.url.toAllowedWebUri()
        val customTabsIntentBuilder = CustomTabsIntent.Builder()
        return customTabsIntentBuilder.build().intent.apply {
            data = uri
            id = input.id
            onClose = input.onClose
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): () -> Unit {
        val currentId = id
        val currentOnClose = onClose
        id = ""
        onClose = {}
        return { currentOnClose(currentId) }
    }
}
