package com.rokt.modelmapper.mappers

import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.network.model.AccessibilityGroupedLayoutChildren
import com.rokt.network.model.ColumnModel
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.RowModel
import com.rokt.network.model.ZStackModel

/**
 * Converts the child of an AccessibilityGrouped node into the general layout model so it can be
 * mapped by the existing transformers. The schema keeps grouped children in their own type only to
 * restrict which nodes may appear inside a group.
 */
internal fun AccessibilityGroupedLayoutChildren.toLayoutSchemaModel(): LayoutSchemaModel = when (this) {
    is AccessibilityGroupedLayoutChildren.Row -> LayoutSchemaModel.Row(
        RowModel(node.styles, node.children.map { it.toLayoutSchemaModel() }),
    )

    is AccessibilityGroupedLayoutChildren.Column -> LayoutSchemaModel.Column(
        ColumnModel(node.styles, node.children.map { it.toLayoutSchemaModel() }),
    )

    is AccessibilityGroupedLayoutChildren.ZStack -> LayoutSchemaModel.ZStack(
        ZStackModel(node.styles, node.children.map { it.toLayoutSchemaModel() }),
    )
}

/**
 * Marks the root container of an AccessibilityGrouped node so it renders as a single
 * screen-reader element.
 */
internal fun LayoutSchemaUiModel.asAccessibilityGrouped(): LayoutSchemaUiModel = when (this) {
    is LayoutSchemaUiModel.ColumnUiModel -> copy(accessibilityGrouped = true)
    is LayoutSchemaUiModel.RowUiModel -> copy(accessibilityGrouped = true)
    is LayoutSchemaUiModel.BoxUiModel -> copy(accessibilityGrouped = true)
    else -> this
}
