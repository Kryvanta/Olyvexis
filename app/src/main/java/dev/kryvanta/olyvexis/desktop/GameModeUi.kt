package dev.kryvanta.olyvexis.desktop

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.game.BuiltinGameProfiles
import dev.kryvanta.olyvexis.game.GameControl
import dev.kryvanta.olyvexis.game.GameKeymapEngine
import dev.kryvanta.olyvexis.game.GameMarker
import dev.kryvanta.olyvexis.game.GameModeController
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Compact gamepad icon glyph drawn cleanly for window titlebar controls. */
internal fun DrawScope.drawGamepadGlyph(color: Color) {
    val s = minOf(size.width, size.height) * 0.62f
    val cx = size.width / 2f
    val cy = size.height / 2f
    val stroke = Stroke(width = 1.4.dp.toPx())
    drawRoundRect(
        color = color,
        topLeft = Offset(cx - s * 0.56f, cy - s * 0.34f),
        size = Size(s * 1.12f, s * 0.68f),
        cornerRadius = CornerRadius(s * 0.28f, s * 0.28f),
        style = stroke,
    )
    val dx = cx - s * 0.25f
    drawLine(color, Offset(dx - s * 0.11f, cy), Offset(dx + s * 0.11f, cy), strokeWidth = 1.4.dp.toPx())
    drawLine(color, Offset(dx, cy - s * 0.11f), Offset(dx, cy + s * 0.11f), strokeWidth = 1.4.dp.toPx())
    drawCircle(color, radius = s * 0.06f, center = Offset(cx + s * 0.20f, cy + s * 0.06f))
    drawCircle(color, radius = s * 0.06f, center = Offset(cx + s * 0.32f, cy - s * 0.06f))
}

/** Compact keycap icon glyph for opening the Keymap Editor directly from a window titlebar. */
internal fun DrawScope.drawKeymapGlyph(color: Color) {
    val s = minOf(size.width, size.height) * 0.56f
    val cx = size.width / 2f
    val cy = size.height / 2f
    val stroke = Stroke(width = 1.35.dp.toPx())
    drawRoundRect(
        color = color,
        topLeft = Offset(cx - s * 0.5f, cy - s * 0.45f),
        size = Size(s, s * 0.9f),
        cornerRadius = CornerRadius(s * 0.22f, s * 0.22f),
        style = stroke,
    )
    // Inner keycap crosshair / dot
    drawCircle(color, radius = s * 0.12f, center = Offset(cx, cy))
}

/**
 * Translucent keymap overlay + floating HUD pill rendered inside the active game window.
 */
@Composable
internal fun GameModeWindowOverlay(windowId: Int) {
    val enabled by GameModeController.enabled.collectAsState()
    val editing by GameModeController.editing.collectAsState()
    val targetId by GameModeController.targetWindowId.collectAsState()
    if (targetId != windowId) return

    if (editing) {
        GameKeymapEditorOverlay(windowId)
        return
    }
    if (!enabled) return

    val showOverlay by GameModeController.showOverlay.collectAsState()
    val markers by GameModeController.markers.collectAsState()
    val profile by GameModeController.activeProfile.collectAsState()
    val gamepadName by GameModeController.gamepadName.collectAsState()

    Box(Modifier.fillMaxSize()) {
        if (showOverlay) {
            GameMarkersLayer(markers = markers)
        }

        // Compact floating Game Mode HUD bar at top center with clear keyboard shortcuts
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xC812141A))
                .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF3DDC84)),
            )
            Text(
                buildString {
                    append(profile.name)
                    if (!gamepadName.isNullOrBlank()) append(" | Pad")
                    append("  |  F2: ")
                    append(stringResource(R.string.desk_game_edit_keys))
                    append("  |  F1: ")
                    append(stringResource(if (showOverlay) R.string.desk_game_hide_keys else R.string.desk_game_show_keys))
                    append("  |  ")
                    append(GameKeymapEngine.shortLabel(profile.toggleKey))
                    append(" / Esc: ")
                    append(stringResource(R.string.desk_game_exit))
                },
                color = DesktopTheme.text,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HudChip(label: String, accent: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (accent) DesktopTheme.accent else Color(0x28FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            color = DesktopTheme.text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun GameMarkersLayer(markers: List<GameMarker>) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val hPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        Canvas(Modifier.fillMaxSize()) {
            for (m in markers) {
                val cx = m.x * wPx
                val cy = m.y * hPx
                if (m.isJoystick && m.radius > 0f) {
                    val rPx = m.radius * wPx
                    drawCircle(
                        color = if (m.active) DesktopTheme.accent.copy(alpha = 0.28f) else Color(0x22FFFFFF),
                        radius = rPx,
                        center = Offset(cx, cy),
                    )
                    drawCircle(
                        color = if (m.active) DesktopTheme.accentBright else Color(0x88FFFFFF),
                        radius = rPx,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.6.dp.toPx()),
                    )
                }
            }
        }

        for (m in markers) {
            val badgeSize = if (m.isJoystick) 44.dp else 28.dp
            val halfPx = with(density) { (badgeSize / 2).toPx() }
            val ox = (m.x * wPx - halfPx).roundToInt()
            val oy = (m.y * hPx - halfPx).roundToInt()
            Box(
                Modifier
                    .offset { IntOffset(ox, oy) }
                    .size(badgeSize)
                    .clip(CircleShape)
                    .background(
                        when {
                            m.active -> DesktopTheme.accent.copy(alpha = 0.85f)
                            m.isCamera -> Color(0x88202636)
                            else -> Color(0x9912141A)
                        },
                    )
                    .border(
                        1.dp,
                        if (m.active) Color.White else Color(0x88FFFFFF),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    m.label,
                    color = Color.White,
                    fontSize = if (m.isJoystick) 9.5.sp else 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Interactive drag-and-drop keymap editor overlaid directly onto the live game window.
 * Uses a single unified pointer gesture handler per marker so dragging and tap-to-select/rebind
 * never compete with each other.
 */
@Composable
private fun GameKeymapEditorOverlay(windowId: Int) {
    val context = LocalContext.current
    val profile by GameModeController.activeProfile.collectAsState()
    val markers by GameModeController.markers.collectAsState()
    val sensitivity by GameModeController.sensitivity.collectAsState()
    val capturingIndex by GameModeController.capturingControlIndex.collectAsState()
    var selectedIndex by remember(profile.name) { mutableIntStateOf(-1) }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color(0x52090A0D)),
    ) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val hPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        Canvas(Modifier.fillMaxSize()) {
            for (m in markers) {
                if (m.isJoystick && m.radius > 0f) {
                    val cx = m.x * wPx
                    val cy = m.y * hPx
                    val rPx = m.radius * wPx
                    drawCircle(DesktopTheme.accent.copy(alpha = 0.22f), rPx, Offset(cx, cy))
                    drawCircle(
                        DesktopTheme.accentBright,
                        rPx,
                        Offset(cx, cy),
                        style = Stroke(width = 1.8.dp.toPx()),
                    )
                }
            }
        }

        // Draggable + selectable control badges
        for (m in markers) {
            val selected = selectedIndex == m.index
            val capturing = capturingIndex == m.index
            val badgeSize = if (m.isJoystick) 52.dp else 38.dp
            val halfPx = with(density) { (badgeSize / 2).toPx() }
            val ox = (m.x * wPx - halfPx).roundToInt()
            val oy = (m.y * hPx - halfPx).roundToInt()

            Box(
                Modifier
                    .offset { IntOffset(ox, oy) }
                    .size(badgeSize)
                    .clip(CircleShape)
                    .background(
                        when {
                            capturing -> Color(0xE6F97316)
                            selected -> DesktopTheme.accent
                            m.isCamera -> Color(0xCC252A36)
                            else -> Color(0xCC161922)
                        },
                    )
                    .border(
                        width = if (selected || capturing) 2.dp else 1.2.dp,
                        color = if (capturing) Color.White else DesktopTheme.accentBright,
                        shape = CircleShape,
                    )
                    .pointerInput(m.index, wPx, hPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            val startMarker = GameModeController.markers.value.firstOrNull { it.index == m.index }
                                ?: return@awaitEachGesture
                            var curX = startMarker.x
                            var curY = startMarker.y
                            var totalMove = 0f
                            var dragged = false
                            selectedIndex = m.index

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                val delta = change.positionChange()
                                if (delta != Offset.Zero) {
                                    totalMove += hypot(delta.x, delta.y)
                                    if (totalMove > 5f) {
                                        if (!dragged) {
                                            dragged = true
                                            GameModeController.cancelKeyCapture()
                                        }
                                        curX = (curX + delta.x / wPx).coerceIn(0.02f, 0.98f)
                                        curY = (curY + delta.y / hPx).coerceIn(0.02f, 0.98f)
                                        GameModeController.moveControlLive(m.index, curX, curY)
                                    }
                                    change.consume()
                                }
                            }

                            if (dragged) {
                                GameModeController.commitProfileEdits()
                            } else {
                                val ctrl = GameModeController.activeProfile.value.controls.getOrNull(m.index)
                                if (ctrl is GameControl.Tap || ctrl is GameControl.Hold || ctrl is GameControl.Toggle || ctrl is GameControl.Macro) {
                                    GameModeController.beginKeyCapture(m.index)
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (capturing) "..." else m.label,
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }

        // Top compact editor toolbar
        val selectedCtrl = profile.controls.getOrNull(selectedIndex)
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp, start = 12.dp, end = 12.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(DesktopTheme.panelGlass)
                .border(1.dp, DesktopTheme.specularBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(R.string.desk_game_editor_title, profile.name),
                    color = DesktopTheme.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(4.dp))
                BuiltinGameProfiles.all.forEach { preset ->
                    HudChip(
                        label = preset.name.substringBefore(" ("),
                        accent = profile.name.equals(preset.name, ignoreCase = true),
                        onClick = { GameModeController.selectBuiltinProfile(preset) },
                    )
                }
                HudChip(
                    label = stringResource(R.string.desk_game_fix_scale),
                    onClick = { DesktopController.nudgeResize(windowId) },
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(R.string.desk_game_sens, sensitivity),
                    color = DesktopTheme.textDim,
                    fontSize = 11.sp,
                )
                Slider(
                    value = sensitivity,
                    onValueChange = { GameModeController.setSensitivity(it) },
                    valueRange = 0.25f..3.0f,
                    modifier = Modifier.width(110.dp).height(24.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = DesktopTheme.accentBright,
                        activeTrackColor = DesktopTheme.accent,
                    ),
                )
                HudChip(label = "+ Tap", onClick = { GameModeController.addButton("G", hold = false) })
                HudChip(label = "+ Hold", onClick = { GameModeController.addButton("H", hold = true) })
                if (selectedCtrl is GameControl.Tap || selectedCtrl is GameControl.Hold) {
                    HudChip(
                        label = if (selectedCtrl is GameControl.Hold) "Hold -> Tap" else "Tap -> Hold",
                        onClick = { GameModeController.toggleControlHoldMode(selectedIndex) },
                    )
                }
                if (selectedCtrl is GameControl.Tap || selectedCtrl is GameControl.Hold || selectedCtrl is GameControl.Toggle || selectedCtrl is GameControl.Macro) {
                    HudChip(
                        label = stringResource(R.string.desk_game_rebind),
                        accent = capturingIndex == selectedIndex,
                        onClick = { GameModeController.beginKeyCapture(selectedIndex) },
                    )
                }
                if (selectedIndex in profile.controls.indices) {
                    HudChip(
                        label = stringResource(R.string.desk_game_delete_key),
                        onClick = {
                            GameModeController.deleteControl(selectedIndex)
                            selectedIndex = -1
                        },
                    )
                }
                HudChip(
                    label = stringResource(R.string.desk_game_export_json),
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Olyvexis Profile", GameModeController.exportActiveProfileJson()))
                        DesktopController.showToast(context.getString(R.string.desk_game_exported))
                    },
                )
                HudChip(
                    label = stringResource(R.string.desk_game_import_json),
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        val ok = GameModeController.importProfileJson(text)
                        DesktopController.showToast(
                            context.getString(if (ok) R.string.desk_game_imported else R.string.desk_game_import_failed),
                        )
                    },
                )
                HudChip(
                    label = stringResource(R.string.desk_game_reset),
                    onClick = { GameModeController.resetProfileToDefault() },
                )
                HudChip(
                    label = stringResource(R.string.desk_game_play),
                    accent = true,
                    onClick = { GameModeController.closeEditor(resumeGameMode = true) },
                )
                HudChip(
                    label = stringResource(R.string.desk_game_done),
                    onClick = { GameModeController.closeEditor(resumeGameMode = false) },
                )
            }

            Text(
                if (capturingIndex != null) {
                    stringResource(R.string.desk_game_press_key_hint)
                } else {
                    stringResource(R.string.desk_game_editor_hint)
                },
                color = if (capturingIndex != null) Color(0xFFFFB74D) else DesktopTheme.textDim,
                fontSize = 11.sp,
            )
        }
    }
}
