package com.rokt.modelmapper.data

import com.rokt.modelmapper.uimodel.CreativeLink

internal sealed interface RenderReplacement {
    object Template : RenderReplacement
    object Text : RenderReplacement
    data class Anchor(val link: CreativeLink) : RenderReplacement
    data class CatalogDefault(val keys: List<String>, val fallbacks: List<RenderContent>, val unresolvedText: String) :
        RenderReplacement
}
