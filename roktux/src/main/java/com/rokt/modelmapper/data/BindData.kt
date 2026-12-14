package com.rokt.modelmapper.data

sealed interface BindData {
    @ConsistentCopyVisibility
    data class Value private constructor(val text: String, private val content: RenderContent) : BindData {
        @get:JvmSynthetic
        internal val renderContent: RenderContent
            get() = content

        constructor(text: String) : this(text, RenderContent(text, listOf(RenderSpan(text.indices))))

        // The public copy keeps the original one-argument contract. The generated copy is private.
        fun copy(text: String = this.text): Value = Value(text, content.copyTo(text))

        override fun equals(other: Any?): Boolean = other is Value && text == other.text

        override fun hashCode(): Int = text.hashCode()

        override fun toString(): String = "Value(text=$text)"

        internal fun hasCatalogRuntime(): Boolean = renderContent.hasCatalogRuntime()

        internal fun render(
            richText: Boolean = false,
            catalogValue: (String) -> String? = { null },
            resolve: (String) -> String,
        ): String = renderContent.render(richText, catalogValue, resolve)

        companion object {
            @JvmSynthetic
            internal fun fromBoundText(text: String, spans: List<RenderSpan>): Value =
                Value(text, RenderContent(text, spans))
        }
    }

    data class State(val state: BindState) : BindData
    object Undefined : BindData
}

// Rendering models compare the plan, not only the public value's text.
internal fun BindData.renderKey(): Any = if (this is BindData.Value) renderContent else this

enum class BindState {
    OFFER_POSITION,
}
