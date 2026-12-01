package com.rokt.modelmapper.mappers

import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.network.model.AccessibilityGroupedLayoutChildren
import com.rokt.network.model.ColumnModel
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.RowModel
import com.rokt.network.model.ZStackModel
import kotlinx.collections.immutable.persistentListOf
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class AccessibilityGroupedModelMapperTest {

    @Test
    fun `toLayoutSchemaModel converts nested grouped containers`() {
        val grouped = AccessibilityGroupedLayoutChildren.Row(
            RowModel(
                styles = null,
                children = listOf(
                    AccessibilityGroupedLayoutChildren.Column(ColumnModel(styles = null, children = emptyList())),
                    AccessibilityGroupedLayoutChildren.ZStack(ZStackModel(styles = null, children = emptyList())),
                ),
            ),
        )

        val result = grouped.toLayoutSchemaModel()

        assertThat(result).isInstanceOf(LayoutSchemaModel.Row::class.java)
        val children = (result as LayoutSchemaModel.Row).node.children
        assertThat(children[0]).isInstanceOf(LayoutSchemaModel.Column::class.java)
        assertThat(children[1]).isInstanceOf(LayoutSchemaModel.ZStack::class.java)
    }

    @Test
    fun `asAccessibilityGrouped marks column row and box`() {
        val column = LayoutSchemaUiModel.ColumnUiModel(null, null, null, false, persistentListOf())
        val row = LayoutSchemaUiModel.RowUiModel(null, null, null, false, persistentListOf())
        val box = LayoutSchemaUiModel.BoxUiModel(null, null, null, persistentListOf())

        assertThat((column.asAccessibilityGrouped() as LayoutSchemaUiModel.ColumnUiModel).accessibilityGrouped).isTrue()
        assertThat((row.asAccessibilityGrouped() as LayoutSchemaUiModel.RowUiModel).accessibilityGrouped).isTrue()
        assertThat((box.asAccessibilityGrouped() as LayoutSchemaUiModel.BoxUiModel).accessibilityGrouped).isTrue()
    }

    @Test
    fun `containers are not grouped by default`() {
        val column = LayoutSchemaUiModel.ColumnUiModel(null, null, null, false, persistentListOf())

        assertThat(column.accessibilityGrouped).isFalse()
    }
}
