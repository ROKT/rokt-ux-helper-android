package com.rokt.modelmapper.mappers

import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.network.model.AccessibilityGroupedLayoutChildren
import com.rokt.network.model.ColumnModel
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.NonInteractableChildren
import com.rokt.network.model.RowModel
import com.rokt.network.model.WhenModel
import com.rokt.network.model.ZStackModel

/**
 * Converts the child of an AccessibilityGrouped node into the general layout model so it can be
 * mapped by the existing transformers. The schema keeps grouped children in their own types only to
 * restrict which nodes may appear inside a group: a Row, Column or ZStack holding non-interactive
 * content.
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

/** Converts non-interactive grouped content into the general layout model. Leaf nodes share their model types. */
internal fun NonInteractableChildren.toLayoutSchemaModel(): LayoutSchemaModel = when (this) {
    is NonInteractableChildren.Row -> LayoutSchemaModel.Row(
        RowModel(node.styles, node.children.map { it.toLayoutSchemaModel() }),
    )

    is NonInteractableChildren.Column -> LayoutSchemaModel.Column(
        ColumnModel(node.styles, node.children.map { it.toLayoutSchemaModel() }),
    )

    is NonInteractableChildren.ZStack -> LayoutSchemaModel.ZStack(
        ZStackModel(node.styles, node.children.map { it.toLayoutSchemaModel() }),
    )

    is NonInteractableChildren.When -> LayoutSchemaModel.When(
        WhenModel(
            predicates = node.predicates,
            children = node.children.map { it.toLayoutSchemaModel() },
            transition = node.transition,
            hide = node.hide,
        ),
    )

    is NonInteractableChildren.BasicText -> LayoutSchemaModel.BasicText(node)

    is NonInteractableChildren.StaticImage -> LayoutSchemaModel.StaticImage(node)

    is NonInteractableChildren.DataImage -> LayoutSchemaModel.DataImage(node)

    is NonInteractableChildren.DataIcon -> LayoutSchemaModel.DataIcon(node)

    is NonInteractableChildren.StaticIcon -> LayoutSchemaModel.StaticIcon(node)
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
