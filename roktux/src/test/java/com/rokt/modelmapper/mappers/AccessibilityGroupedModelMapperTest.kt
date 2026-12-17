package com.rokt.modelmapper.mappers

import androidx.compose.ui.layout.ContentScale
import com.rokt.modelmapper.uimodel.ConditionalTransitionModifier
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.network.model.AccessibilityGroupedLayoutChildren
import com.rokt.network.model.BasicTextModel
import com.rokt.network.model.ColumnModel
import com.rokt.network.model.DataImageModel
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.NonInteractableChildren
import com.rokt.network.model.RowModel
import com.rokt.network.model.StaticImageModel
import com.rokt.network.model.StaticImageUrl
import com.rokt.network.model.WhenModel
import com.rokt.network.model.ZStackModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.json.Json
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class AccessibilityGroupedModelMapperTest {

    @Test
    fun `toLayoutSchemaModel converts a grouped row of text and images`() {
        val grouped = AccessibilityGroupedLayoutChildren.Row(
            RowModel(
                styles = null,
                children = listOf(
                    NonInteractableChildren.DataImage(DataImageModel(imageKey = "creativeLogo")),
                    NonInteractableChildren.Column(
                        ColumnModel(
                            styles = null,
                            children = listOf(
                                NonInteractableChildren.BasicText(BasicTextModel(value = "Title")),
                                NonInteractableChildren.StaticImage(
                                    StaticImageModel(url = StaticImageUrl("https://example.com/badge.png")),
                                ),
                            ),
                        ),
                    ),
                    NonInteractableChildren.When(
                        WhenModel(
                            predicates = emptyList(),
                            children = listOf(NonInteractableChildren.ZStack(ZStackModel(null, emptyList()))),
                        ),
                    ),
                ),
            ),
        )

        val row = grouped.toLayoutSchemaModel() as LayoutSchemaModel.Row

        val children = row.node.children
        assertThat(children[0]).isInstanceOf(LayoutSchemaModel.DataImage::class.java)
        val column = children[1] as LayoutSchemaModel.Column
        assertThat(column.node.children[0]).isInstanceOf(LayoutSchemaModel.BasicText::class.java)
        assertThat(column.node.children[1]).isInstanceOf(LayoutSchemaModel.StaticImage::class.java)
        val whenNode = children[2] as LayoutSchemaModel.When
        assertThat(whenNode.node.children[0]).isInstanceOf(LayoutSchemaModel.ZStack::class.java)
    }

    @Test
    fun `toLayoutSchemaModel keeps column and zstack roots`() {
        val column = AccessibilityGroupedLayoutChildren.Column(ColumnModel(styles = null, children = emptyList()))
        val zStack = AccessibilityGroupedLayoutChildren.ZStack(ZStackModel(styles = null, children = emptyList()))

        assertThat(column.toLayoutSchemaModel()).isInstanceOf(LayoutSchemaModel.Column::class.java)
        assertThat(zStack.toLayoutSchemaModel()).isInstanceOf(LayoutSchemaModel.ZStack::class.java)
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

    @Test
    fun `a static image marked accessibilityHidden carries the flag to the screen`() {
        val hidden = staticImage("""{"url":{"light":"https://example.com/logo.png"},"alt":"Logo","accessibilityHidden":true}""")
        val shown = staticImage("""{"url":{"light":"https://example.com/logo.png"},"alt":"Logo"}""")

        assertThat(transformStaticImage(hidden).accessibilityHidden).isTrue()
        assertThat(transformStaticImage(shown).accessibilityHidden).isFalse()
        assertThat(transformStaticImage(shown).alt).isEqualTo("Logo")
    }

    @Test
    fun `ui model data classes expose legacy JVM constructor overloads without new trailing booleans`() {
        val columnCtor = LayoutSchemaUiModel.ColumnUiModel::class.java.getConstructor(
            ImmutableList::class.java,
            ImmutableList::class.java,
            ConditionalTransitionModifier::class.java,
            Boolean::class.javaPrimitiveType,
            ImmutableList::class.java,
        )
        val column = columnCtor.newInstance(null, null, null, false, persistentListOf<LayoutSchemaUiModel?>())
        assertThat(column.accessibilityGrouped).isFalse()

        val rowCtor = LayoutSchemaUiModel.RowUiModel::class.java.getConstructor(
            ImmutableList::class.java,
            ImmutableList::class.java,
            ConditionalTransitionModifier::class.java,
            Boolean::class.javaPrimitiveType,
            ImmutableList::class.java,
        )
        val row = rowCtor.newInstance(null, null, null, false, persistentListOf<LayoutSchemaUiModel?>())
        assertThat(row.accessibilityGrouped).isFalse()

        val boxCtor = LayoutSchemaUiModel.BoxUiModel::class.java.getConstructor(
            ImmutableList::class.java,
            ImmutableList::class.java,
            ConditionalTransitionModifier::class.java,
            ImmutableList::class.java,
        )
        val box = boxCtor.newInstance(null, null, null, persistentListOf<LayoutSchemaUiModel?>())
        assertThat(box.accessibilityGrouped).isFalse()

        val imageCtor = LayoutSchemaUiModel.ImageUiModel::class.java.getConstructor(
            ImmutableList::class.java,
            ImmutableList::class.java,
            ConditionalTransitionModifier::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            ContentScale::class.java,
            String::class.java,
        )
        val image = imageCtor.newInstance(null, null, null, "https://example.com/a.png", null, null, null, "Logo")
        assertThat(image.accessibilityHidden).isFalse()
    }

    private fun staticImage(node: String): LayoutSchemaModel.StaticImage = Json.decodeFromString<LayoutSchemaModel>("""{"type":"StaticImage","node":$node}""") as LayoutSchemaModel.StaticImage
}
