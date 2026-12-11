// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.dotshot.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.abijitinu.dotshot.R
import io.github.abijitinu.dotshot.engine.Dither
import io.github.abijitinu.dotshot.engine.GRID_SIZES
import io.github.abijitinu.dotshot.engine.LIGHT_STEPS
import io.github.abijitinu.dotshot.engine.Palette
import io.github.abijitinu.dotshot.engine.Palettes
import io.github.abijitinu.dotshot.engine.PixelSettings
import io.github.abijitinu.dotshot.engine.Shape

private enum class Tab(@param:StringRes val label: Int) {
    PALETTE(R.string.tab_palette),
    SIZE(R.string.tab_size),
    DITHER(R.string.tab_dither),
    SHAPE(R.string.tab_shape),
    LIGHT(R.string.tab_light),
}

/** One row of tabs, with the options for the chosen tab underneath. */
@Composable
fun SettingsTray(
    settings: PixelSettings,
    onChange: ((PixelSettings) -> PixelSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.PALETTE) }
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
                Tab.entries.forEach { entry ->
                    val selected = entry == tab
                    Column(
                        Modifier
                            .selectable(selected, role = Role.Tab) { tab = entry }
                            .height(48.dp)
                            .padding(horizontal = 10.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            stringResource(entry.label),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) Cream else Muted,
                        )
                        Box(
                            Modifier.padding(top = 4.dp).size(width = 16.dp, height = 4.dp)
                                .background(if (selected) Coral else Color.Transparent),
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
            when (tab) {
                Tab.PALETTE -> PaletteRow(settings.paletteId) { id -> onChange { it.copy(paletteId = id) } }
                Tab.SIZE -> Options(GRID_SIZES, settings.size, { it.toString() }) { v -> onChange { it.copy(size = v) } }
                Tab.DITHER -> Options(Dither.entries, settings.dither, { stringResource(it.label) }) { v ->
                    onChange { it.copy(dither = v) }
                }
                Tab.SHAPE -> Options(Shape.entries, settings.shape, { stringResource(it.label) }) { v ->
                    onChange { it.copy(shape = v) }
                }
                Tab.LIGHT -> Options(
                    (-LIGHT_STEPS..LIGHT_STEPS).toList(), settings.light, { if (it > 0) "+$it" else "$it" },
                ) { v -> onChange { it.copy(light = v) } }
            }
        }
    }
}

@Composable
private fun <T> Options(values: List<T>, selected: T, label: @Composable (T) -> String, onPick: (T) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        values.forEach { Option(label(it), it == selected, { onPick(it) }) }
    }
}

@Composable
fun Option(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .height(48.dp)
            .widthIn(min = 48.dp)
            .background(if (selected) Cream else Panel)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) Night else Cream, maxLines = 1)
    }
}

@Composable
private fun PaletteRow(selectedId: String, onPick: (String) -> Unit) {
    val start = Palettes.all.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    LazyRow(
        Modifier.fillMaxWidth().selectableGroup(),
        state = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, start - 1)),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(Palettes.all, key = { it.id }) { palette ->
            val selected = palette.id == selectedId
            Column(
                Modifier
                    .selectable(selected, role = Role.RadioButton) { onPick(palette.id) }
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.border(3.dp, if (selected) Coral else Color.Transparent).padding(5.dp),
                ) { Swatches(palette) }
                Text(
                    stringResource(palette.label),
                    Modifier.padding(top = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) Cream else Muted,
                    maxLines = 1,
                )
            }
        }
    }
}

/** A small block showing the palette's real colours. Scene palettes show a rainbow instead. */
@Composable
private fun Swatches(palette: Palette) {
    val colors = when (palette) {
        is Palette.Fixed -> palette.colors.map { Color(it) }
        is Palette.Scene -> List(palette.count) { Color.hsv(it * 360f / palette.count, 0.55f, 0.95f) }
    }
    val rows = if (colors.size > 4) 2 else 1
    val columns = (colors.size + rows - 1) / rows
    Canvas(Modifier.size(width = 64.dp, height = 32.dp)) {
        colors.forEachIndexed { i, color ->
            // Whole-pixel edges, so no background shows between neighbours.
            val x0 = (i % columns * size.width / columns).toInt()
            val x1 = ((i % columns + 1) * size.width / columns).toInt()
            val y0 = (i / columns * size.height / rows).toInt()
            val y1 = ((i / columns + 1) * size.height / rows).toInt()
            drawRect(color, Offset(x0.toFloat(), y0.toFloat()), Size((x1 - x0).toFloat(), (y1 - y0).toFloat()))
        }
    }
}

@Composable
fun IconButton(
    icon: PixelIcon,
    @StringRes label: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    val description = stringResource(label)
    Box(
        modifier
            .size(56.dp)
            .background(if (active) Cream else Panel)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { PixelIconImage(icon, if (active) Night else Cream) }
}

@Composable
fun WideButton(
    @StringRes label: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: PixelIcon? = null,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val content = if (primary) Night else Cream
    Row(
        modifier
            .background(if (primary) Coral else Panel)
            .clickable(enabled, role = Role.Button, onClick = onClick)
            .height(56.dp)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) PixelIconImage(icon, content)
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
    }
}

/** A round shutter, as round as 12 pixels allow. */
@Composable
fun Shutter(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.take_photo)
    Canvas(
        modifier
            .size(84.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        val unit = (size.width / 14).toInt().toFloat()
        val offset = ((size.width - unit * 14) / 2).toInt().toFloat()
        fun disc(insets: IntArray, color: Color, shift: Int) = insets.forEachIndexed { y, inset ->
            drawRect(
                color,
                Offset(offset + (inset + shift) * unit, offset + (y + shift) * unit),
                Size((insets.size - inset * 2) * unit, unit),
            )
        }
        disc(intArrayOf(4, 2, 1, 1, 0, 0, 0, 0, 0, 0, 1, 1, 2, 4), Cream, 0)
        disc(intArrayOf(4, 2, 1, 1, 0, 0, 0, 0, 1, 1, 2, 4), Night, 1)
        disc(intArrayOf(3, 1, 1, 0, 0, 0, 0, 1, 1, 3), Coral, 2)
    }
}

private val Palette.label: Int
    get() = when (id) {
        "scene16" -> R.string.palette_scene16
        "scene8" -> R.string.palette_scene8
        "pocket" -> R.string.palette_pocket
        "arcade" -> R.string.palette_arcade
        "homecomputer" -> R.string.palette_homecomputer
        "neon" -> R.string.palette_neon
        "dusk" -> R.string.palette_dusk
        "amber" -> R.string.palette_amber
        "gray" -> R.string.palette_gray
        "ink" -> R.string.palette_ink
        else -> error("Palette $id has no name")
    }

private val Dither.label: Int
    get() = when (this) {
        Dither.NONE -> R.string.dither_none
        Dither.GRID -> R.string.dither_grid
        Dither.DIFFUSE -> R.string.dither_diffuse
    }

private val Shape.label: Int
    get() = when (this) {
        Shape.SQUARE -> R.string.shape_square
        Shape.TALL -> R.string.shape_tall
        Shape.WIDE -> R.string.shape_wide
    }
