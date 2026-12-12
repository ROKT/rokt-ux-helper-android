package com.rokt.modelmapper.model

import com.rokt.network.model.LayoutDisplayPreset
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.LayoutSettings
import com.rokt.network.model.RootSchemaModel
import kotlinx.serialization.KSerializer

private val rootLayoutStringSerializer = LayoutSchemaStringSerializer(
    "RootSchemaModel",
    RootSchemaModel.serializer(
        LayoutSchemaModel.serializer(),
        LayoutDisplayPreset.serializer(),
        LayoutSettings.serializer(),
    ),
)

object RootSchemaModelSerializer :
    KSerializer<RootSchemaModel<LayoutSchemaModel, LayoutDisplayPreset, LayoutSettings>> by rootLayoutStringSerializer
