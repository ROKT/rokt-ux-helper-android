package com.rokt.modelmapper.model

import com.rokt.network.model.LayoutSchemaModel
import kotlinx.serialization.KSerializer

private val variantLayoutStringSerializer = LayoutSchemaStringSerializer(
    "NetworkLayoutRootSchema",
    LayoutSchemaModel.serializer(),
)

/**
 * Decodes/encodes a DCUI inner layout that arrives on the wire as a JSON **string**
 * into the renderer's typed [LayoutSchemaModel]. Used by `SelectLayoutVariant`.
 */
object NetworkLayoutSchemaSerializer : KSerializer<LayoutSchemaModel> by variantLayoutStringSerializer
