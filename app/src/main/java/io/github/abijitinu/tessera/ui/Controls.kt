// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.ui

import io.github.abijitinu.tessera.UpdateState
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
import io.github.abijitinu.tessera.AreaTool
import io.github.abijitinu.tessera.CameraViewModel
import io.github.abijitinu.tessera.R
import io.github.abijitinu.tessera.Edit
import io.github.abijitinu.tessera.engine.Settings
import io.github.abijitinu.tessera.engine.Effect
import io.github.abijitinu.tessera.engine.Finish
import io.github.abijitinu.tessera.engine.Kind
import io.github.abijitinu.tessera.toBitmap
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.abijitinu.tessera.engine.Dither
import io.github.abijitinu.tessera.engine.GRID_SIZES
import io.github.abijitinu.tessera.engine.LIGHT_STEPS
import io.github.abijitinu.tessera.engine.Palette
import io.github.abijitinu.tessera.engine.Palettes
import io.github.abijitinu.tessera.engine.Shape

private enum class Tab(@param:StringRes val label: Int) {
    PALETTE(R.string.tab_palette),
    SIZE(R.string.tab_size),
    DITHER(R.string.tab_dither),
    DETAIL(0),
    STYLE(R.string.tab_style),
    SHAPE(R.string.tab_shape),
    LIGHT(R.string.tab_light),
    AREA(R.string.tab_area),
    APP(R.string.tab_app),
}

/** The tabs that make sense for the current effect. The camera sets its shape from the top bar. */
private fun tabsFor(settings: Settings, editing: Boolean): List<Tab> = buildList {
    val effect = settings.effect
    if (editing) add(Tab.AREA)
    if (effect.kind == Kind.PIXEL) {
        add(Tab.PALETTE)
        add(Tab.SIZE)
        if (effect.finish == Finish.SHARP) add(Tab.DITHER)
    } else {
        if (effect.details.isNotEmpty()) add(Tab.DETAIL)
        if (effect.styles > 1 || effect.seeded) add(Tab.STYLE)
    }
    if (editing) add(Tab.SHAPE)
    add(Tab.LIGHT)
    if (!editing) add(Tab.APP)
}

/** One row of tabs, with the options for the chosen tab underneath. [edit] adds area painting. */
@Composable
fun SettingsTray(model: CameraViewModel, settings: Settings, edit: Edit?, modifier: Modifier = Modifier) {
    val onChange = model::updateSettings
    var chosen by rememberSaveable { mutableStateOf<Tab?>(null) }
    val tabs = tabsFor(settings, edit != null)
    val tab = chosen?.takeIf { it in tabs } ?: tabs.first()
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
                tabs.forEach { entry ->
                    val selected = entry == tab
                    Column(
                        Modifier
                            .selectable(selected, role = Role.Tab) { chosen = entry }
                            .height(44.dp)
                            .padding(horizontal = 9.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            stringResource(if (entry == Tab.DETAIL) settings.effect.detailLabel else entry.label),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) Cream else Muted,
                            maxLines = 1,
                        )
                        Box(
                            Modifier.padding(top = 4.dp).size(width = 16.dp, height = 4.dp)
                                .background(if (selected) Coral else Color.Transparent),
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(if (tab == Tab.PALETTE) 84.dp else 60.dp), contentAlignment = Alignment.Center) {
            when (tab) {
                Tab.PALETTE -> PaletteRow(settings.paletteId) { id -> onChange { it.copy(paletteId = id) } }
                Tab.SIZE -> Options(GRID_SIZES, settings.size, { it.toString() }) { v -> onChange { it.copy(size = v) } }
                Tab.DITHER -> Options(Dither.entries, settings.dither, { stringResource(it.label) }) { v ->
                    onChange { it.copy(dither = v) }
                }
                Tab.DETAIL -> Options(settings.effect.details, settings.tuning.detail, {
                    if (settings.effect == Effect.CROWD && it == 0) stringResource(R.string.crowd_by_hand) else detailText(settings.effect, it)
                }) { v ->
                    onChange { s -> s.tune { it.copy(detail = v) } }
                }
                Tab.STYLE -> Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        settings.effect.styleLabels.forEachIndexed { i, label ->
                            Option(stringResource(label), settings.tuning.style == i, { onChange { s -> s.tune { it.copy(style = i) } } })
                        }
                    }
                    if (settings.effect.seeded) ActionChip(stringResource(R.string.new_mix), model::newMix)
                }
                Tab.SHAPE -> Options(Shape.entries, settings.shape, { stringResource(it.label) }) { v ->
                    onChange { it.copy(shape = v) }
                }
                Tab.APP -> AppRow(model)
                Tab.LIGHT -> Options(
                    (-LIGHT_STEPS..LIGHT_STEPS).toList(), settings.light, { if (it > 0) "+$it" else "$it" },
                ) { v -> onChange { it.copy(light = v) } }
                Tab.AREA -> if (edit != null) Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Option(stringResource(R.string.area_whole), edit.area == null, { model.setAreaMode(false) })
                        Option(stringResource(R.string.area_painted), edit.area != null, { model.setAreaMode(true) })
                    }
                    if (edit.area != null) {
                        Box(Modifier.size(width = 8.dp, height = 48.dp))
                        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Option(stringResource(R.string.area_paint), edit.tool == AreaTool.PAINT, { model.setTool(AreaTool.PAINT) })
                            Option(stringResource(R.string.area_erase), edit.tool == AreaTool.ERASE, { model.setTool(AreaTool.ERASE) })
                        }
                        ActionChip(stringResource(R.string.area_clear), model::clearArea)
                    }
                }
            }
        }
    }
}

/** Every effect as a small sample picture with its name, like a camera's filter strip. */
@Composable
fun EffectStrip(model: CameraViewModel, selected: Effect, modifier: Modifier = Modifier) {
    val thumbnails by model.thumbnails.collectAsStateWithLifecycle()
    val start = Effect.entries.indexOf(selected)
    val bitmaps = remember(thumbnails) { thumbnails.mapValues { it.value.toBitmap().asImageBitmap() } }
    LazyRow(
        modifier.fillMaxWidth().selectableGroup(),
        state = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, start - 1)),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(Effect.entries, key = { it.name }) { effect ->
            val isSelected = effect == selected
            Column(
                Modifier
                    .selectable(isSelected, role = Role.RadioButton) { model.selectEffect(effect) }
                    .padding(3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.border(3.dp, if (isSelected) Coral else Color.Transparent).padding(4.dp)) {
                    val image = bitmaps[effect]
                    Canvas(Modifier.size(52.dp).background(Panel)) {
                        if (image != null) {
                            drawImage(
                                image,
                                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                                filterQuality = FilterQuality.Low,
                            )
                        }
                    }
                }
                Text(
                    stringResource(effect.label),
                    Modifier.padding(top = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) Cream else Muted,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The app's version and its update button. */
@Composable
private fun AppRow(model: CameraViewModel) {
    val update by model.update.collectAsStateWithLifecycle()
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.app_version, model.version), style = MaterialTheme.typography.labelMedium, color = Muted)
        when (val now = update) {
            is UpdateState.Available -> ActionChip(stringResource(R.string.update_to, now.release.version), model::installUpdate)
            is UpdateState.Downloading ->
                Text(stringResource(R.string.update_downloading, (now.progress * 100).toInt()), style = MaterialTheme.typography.labelMedium, color = Cream)
            UpdateState.Checking -> Text(stringResource(R.string.update_checking), style = MaterialTheme.typography.labelMedium, color = Cream)
            else -> {
                if (now == UpdateState.UpToDate) Text(stringResource(R.string.update_none), style = MaterialTheme.typography.labelMedium, color = Cream)
                if (now == UpdateState.Failed) Text(stringResource(R.string.update_check_failed), style = MaterialTheme.typography.labelMedium, color = Coral)
                ActionChip(stringResource(R.string.update_check)) { model.checkForUpdate() }
            }
        }
    }
}

/** A button that looks like an option chip but does something instead of being chosen. */
@Composable
private fun ActionChip(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .height(48.dp)
            .border(2.dp, Panel)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Cream, maxLines = 1)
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
        contentPadding = PaddingValues(horizontal = 12.dp),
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
        is Palette.Natural -> if (palette.gray) List(6) { Color(1f - it / 6f, 1f - it / 6f, 1f - it / 6f) }
        else List(8) { Color.hsv(it * 45f, 0.35f, 0.8f) }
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
fun Shutter(onClick: () -> Unit, modifier: Modifier = Modifier, recording: Boolean = false) {
    val description = stringResource(if (recording) R.string.crowd_stop else R.string.take_photo)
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
        if (recording) {
            // A square stop sign while a burst runs.
            drawRect(Coral, Offset(offset + 4 * unit, offset + 4 * unit), Size(6 * unit, 6 * unit))
        } else {
            disc(intArrayOf(3, 1, 1, 0, 0, 0, 0, 1, 1, 3), Coral, 2)
        }
    }
}

private val Palette.label: Int
    get() = when (id) {
        "scene16" -> R.string.palette_scene16
        "scene8" -> R.string.palette_scene8
        "natural" -> R.string.palette_natural
        "mono" -> R.string.palette_mono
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

val Shape.label: Int
    get() = when (this) {
        Shape.SQUARE -> R.string.shape_square
        Shape.TALL -> R.string.shape_tall
        Shape.WIDE -> R.string.shape_wide
    }

private val Effect.label: Int
    get() = when (this) {
        Effect.PIXEL -> R.string.effect_pixel
        Effect.MOSAIC -> R.string.effect_mosaic
        Effect.FILM -> R.string.effect_film
        Effect.PRINT -> R.string.effect_print
        Effect.DOUBLE -> R.string.effect_double
        Effect.CROWD -> R.string.effect_crowd
        Effect.TILTSHIFT -> R.string.effect_tiltshift
        Effect.KALEIDO -> R.string.effect_kaleido
        Effect.SHUFFLE -> R.string.effect_shuffle
        Effect.FOLD -> R.string.effect_fold
        Effect.FLUTED -> R.string.effect_fluted
        Effect.STRETCH -> R.string.effect_stretch
        Effect.HALFTONE -> R.string.effect_halftone
        Effect.BITMAP -> R.string.effect_bitmap
        Effect.ASCII -> R.string.effect_ascii
        Effect.LOWPOLY -> R.string.effect_lowpoly
        Effect.GLITCH -> R.string.effect_glitch
        Effect.DUOTONE -> R.string.effect_duotone
    }

private val Effect.detailLabel: Int
    get() = when (this) {
        Effect.DOUBLE -> R.string.detail_balance
        Effect.CROWD -> R.string.detail_timer
        Effect.TILTSHIFT -> R.string.detail_blur
        Effect.KALEIDO -> R.string.detail_tiles
        Effect.SHUFFLE -> R.string.detail_slices
        Effect.FLUTED -> R.string.detail_flutes
        Effect.STRETCH -> R.string.detail_length
        Effect.HALFTONE, Effect.BITMAP -> R.string.detail_dots
        Effect.ASCII -> R.string.detail_columns
        Effect.LOWPOLY -> R.string.detail_points
        Effect.GLITCH -> R.string.detail_split
        Effect.DUOTONE -> R.string.detail_offset
        else -> R.string.tab_size
    }

private fun detailText(effect: Effect, value: Int) =
    when (effect) {
        Effect.STRETCH, Effect.DOUBLE -> "$value%"
        Effect.CROWD -> "${value}s"
        else -> value.toString()
    }

/** Names for each [Effect.styles] index, in the order the engine numbers them. */
private val Effect.styleLabels: List<Int>
    get() = when (this) {
        Effect.DOUBLE -> listOf(R.string.style_lighten, R.string.style_darken, R.string.style_even)
        Effect.CROWD -> listOf(R.string.style_solid, R.string.style_ghosts)
        Effect.TILTSHIFT -> listOf(R.string.style_level, R.string.style_vertical, R.string.style_spot)
        Effect.KALEIDO -> listOf(R.string.style_color, R.string.style_mono)
        Effect.SHUFFLE -> listOf(R.string.style_columns, R.string.style_rows, R.string.style_both)
        Effect.FOLD -> listOf(R.string.style_sides, R.string.style_top, R.string.style_both)
        Effect.FLUTED -> listOf(R.string.style_vertical, R.string.style_horizontal)
        Effect.STRETCH -> listOf(R.string.style_right, R.string.style_left, R.string.style_down, R.string.style_up)
        Effect.HALFTONE -> listOf(R.string.style_ink, R.string.style_color, R.string.style_blue)
        Effect.BITMAP -> listOf(R.string.style_blue, R.string.style_ink, R.string.style_green)
        Effect.ASCII -> listOf(R.string.style_paper, R.string.style_terminal, R.string.style_color)
        Effect.LOWPOLY -> listOf(R.string.style_solid, R.string.style_wire)
        Effect.GLITCH -> listOf(R.string.style_mono, R.string.style_color)
        Effect.DUOTONE -> listOf(R.string.style_sunset, R.string.style_3d, R.string.style_ocean)
        else -> emptyList()
    }
