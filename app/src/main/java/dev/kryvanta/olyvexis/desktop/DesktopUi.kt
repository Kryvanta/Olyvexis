package dev.kryvanta.olyvexis.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.ui.DeskIcons
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private object DesktopTheme {
    // Frosted dark glass palette: 10% gray window surface, 20% active / 15% inactive title bar.
    val taskbar = Color(0xD91C1C1E)
    val panelGlass = Color(0xF22C2C2E)
    val titleActive = Color(0xFF333333)
    val titleInactive = Color(0xFF262626)
    val windowBackground = Color(0xFF1A1A1A)
    val borderLight = Color(0x21FFFFFF)
    val borderAccent = Color(0xB30A84FF)
    val accent = Color(0xFF0A84FF)
    val accentBright = Color(0xFF409CFF)
    val text = Color(0xFFFFFFFF)
    val textDim = Color(0x99EBEBF5)
}

/** Gradient wallpaper presets; see [DesktopController.wallpaper] for the other choices. */
internal val WALLPAPERS = listOf(
    listOf(Color(0.06f, 0.10f, 0.22f), Color(0.18f, 0.10f, 0.30f), Color(0.05f, 0.22f, 0.30f)),
    listOf(Color(0.95f, 0.45f, 0.30f), Color(0.55f, 0.18f, 0.45f), Color(0.15f, 0.10f, 0.35f)),
    listOf(Color(0.05f, 0.25f, 0.20f), Color(0.10f, 0.45f, 0.40f), Color(0.02f, 0.12f, 0.18f)),
    listOf(Color(0.20f, 0.45f, 0.85f), Color(0.45f, 0.30f, 0.85f), Color(0.10f, 0.20f, 0.50f)),
    listOf(Color(0.12f, 0.12f, 0.14f), Color(0.22f, 0.22f, 0.26f), Color(0.08f, 0.08f, 0.10f)),
)

private fun dynamicWallpaperColors(): List<Color> {
    val c = Calendar.getInstance()
    val h = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f
    val keys = listOf(
        0f to listOf(Color(0xFF06091A), Color(0xFF11122E), Color(0xFF071524)),
        6f to listOf(Color(0xFF21163A), Color(0xFF5D2D5B), Color(0xFF1B2B4B)),
        8f to listOf(Color(0xFFD66A4A), Color(0xFF6C467A), Color(0xFF1E3C6E)),
        11f to listOf(Color(0xFF1A4E8A), Color(0xFF2D6FA8), Color(0xFF112C54)),
        17f to listOf(Color(0xFFC95B3C), Color(0xFF7B3156), Color(0xFF221A40)),
        20f to listOf(Color(0xFF121330), Color(0xFF221A45), Color(0xFF0A1429)),
        24f to listOf(Color(0xFF06091A), Color(0xFF11122E), Color(0xFF071524)),
    )
    var i = 0
    while (i < keys.size - 2 && h >= keys[i + 1].first) i++
    val (t0, a) = keys[i]
    val (t1, b) = keys[i + 1]
    val k = ((h - t0) / (t1 - t0).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
    return (0..2).map { j ->
        Color(
            red = a[j].red + (b[j].red - a[j].red) * k,
            green = a[j].green + (b[j].green - a[j].green) * k,
            blue = a[j].blue + (b[j].blue - a[j].blue) * k,
        )
    }
}

@Composable
internal fun Desktop() {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        DesktopClipboard.startListening(context)
    }

    val windows by DesktopController.windows.collectAsState()
    val activeWorkspace by DesktopController.activeWorkspace.collectAsState()
    val visibleWindows = remember(windows, activeWorkspace) { windows.filter { it.workspace == activeWorkspace } }
    val drawerOpen by DesktopController.drawerOpen.collectAsState()
    val spotlightOpen by DesktopController.spotlightOpen.collectAsState()
    val shortcutsOpen by DesktopController.shortcutsOpen.collectAsState()
    val settingsOpen by DesktopController.settingsOpen.collectAsState()
    val clipboardOpen by DesktopController.clipboardOpen.collectAsState()
    val lockOpen by DesktopController.lockOpen.collectAsState()
    val stickyNoteOpen by DesktopController.stickyNoteOpen.collectAsState()
    val stickyNoteText by DesktopController.stickyNoteText.collectAsState()
    val quickPanelOpen by DesktopController.quickPanelOpen.collectAsState()
    val imeBridgeOpen by DesktopController.imeBridgeOpen.collectAsState()
    val windowImeEnabled by DesktopController.windowImeEnabled.collectAsState()
    val switcherActive by DesktopController.switcherActive.collectAsState()
    val menu by DesktopController.contextMenu.collectAsState()
    val snapPreview by DesktopController.snapPreview.collectAsState()
    val wallpaper by DesktopController.wallpaper.collectAsState()
    val nightLight by DesktopController.nightLight.collectAsState()
    val nightLightMode by DesktopController.nightLightMode.collectAsState()
    val brightness by DesktopController.brightness.collectAsState()
    val showWidgets by DesktopController.showWidgets.collectAsState()
    val autoHideTaskbar by DesktopController.autoHideTaskbar.collectAsState()
    val iconSize by DesktopController.iconSize.collectAsState()
    val recentPkgs by DesktopController.recentPackages.collectAsState()
    val pinsVersion by DesktopController.pinsVersion.collectAsState()
    val toast by DesktopController.toastMessage.collectAsState()

    val repository = remember { AppRepository(context) }
    val apps by remember { repository.observeLaunchableApps() }.collectAsState(initial = emptyList())
    val pinned = remember(apps, pinsVersion) { repository.pinnedApps(apps) }

    val screenDensity = LocalDensity.current.density
    SideEffect { DesktopController.density = screenDensity }

    var dynamicColors by remember { mutableStateOf(dynamicWallpaperColors()) }
    val photo by DesktopController.photoWallpaper.collectAsState()
    LaunchedEffect(wallpaper) {
        if (wallpaper == -1) {
            while (true) {
                dynamicColors = dynamicWallpaperColors()
                delay(60_000)
            }
        }
    }

    LaunchedEffect(nightLightMode) {
        DesktopController.refreshNightLightSchedule()
        if (nightLightMode == 1) {
            while (true) {
                delay(60_000)
                DesktopController.refreshNightLightSchedule()
            }
        }
    }

    val bgColors = if (wallpaper < 0) dynamicColors else WALLPAPERS[wallpaper % WALLPAPERS.size]
    val photoBitmap = remember(photo) { photo?.asImageBitmap() }

    fun togglePin(pkg: String, label: String) {
        val wasPinned = repository.isPinned(pkg)
        repository.togglePin(pkg, apps)
        DesktopController.pinsVersion.value += 1
        DesktopController.showToast(
            context.getString(if (wasPinned) R.string.desk_unpin_taskbar else R.string.desk_pin_taskbar) + ": $label",
        )
    }

    fun openMoreMenu(mx: Int, my: Int) {
        DesktopController.contextMenu.value = DesktopContextMenu(
            x = mx,
            y = my,
            items = listOf(
                context.getString(R.string.wallpaper_reset_default) to DesktopController::resetWallpaper,
                context.getString(R.string.wallpaper_choose_photo) to { DesktopController.wallpaperPicker?.invoke() },
                (if (DesktopController.nightLight.value) context.getString(R.string.desk_menu_night_off)
                else context.getString(R.string.desk_menu_night_on)) to { DesktopController.toggleNightLight() },
                (if (DesktopController.showWidgets.value) context.getString(R.string.desk_widgets_off)
                else context.getString(R.string.desk_widgets_on)) to { DesktopController.toggleWidgets() },
                "" to {},
                context.getString(R.string.desk_clipboard_title) to { DesktopController.clipboardOpen.value = true },
                context.getString(R.string.desk_lock_action) to { DesktopController.lockDesktop() },
                context.getString(R.string.desk_menu_shortcuts) to { DesktopController.shortcutsOpen.value = true },
                "" to {},
                context.getString(R.string.desk_menu_close_all) to { DesktopController.closeAll() },
                context.getString(R.string.desk_quick_android_settings) to { DesktopController.openAndroidSettings(context) },
            ),
        )
    }

    BackHandler {
        DesktopController.closeOverlays()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(bgColors, start = Offset.Zero, end = Offset(2200f, 1200f)))
            .onSizeChanged {
                DesktopController.onDesktopResized(it.width, it.height)
            }
            .pointerInput(context) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        // Menu rows own the entire click through release. The menu's
                        // separate backdrop handles presses outside it.
                        // A press already consumed by a child (an app window, a desktop icon) is not a desktop click.
                        if (e.type == PointerEventType.Press && DesktopController.contextMenu.value == null &&
                            e.changes.none { it.isConsumed }
                        ) {
                            val pos = e.changes.first().position
                            if (e.buttons.isSecondaryPressed) {
                                val mx = pos.x.toInt()
                                val my = pos.y.toInt()
                                DesktopController.quickPanelOpen.value = false
                                DesktopController.contextMenu.value = DesktopContextMenu(
                                    x = mx,
                                    y = my,
                                    items = listOf(
                                        context.getString(R.string.desk_menu_apps) to { DesktopController.drawerOpen.value = true },
                                        context.getString(R.string.desk_note_title) to { DesktopController.toggleStickyNote() },
                                        "" to {},
                                        context.getString(R.string.desk_menu_minimize_all) to { DesktopController.minimizeAll() },
                                        "" to {},
                                        context.getString(R.string.desk_menu_next_wallpaper) to {
                                            val cur = DesktopController.wallpaper.value
                                            val next = if (cur < 0) 0 else (cur + 1) % WALLPAPERS.size
                                            DesktopController.setWallpaper(next)
                                        },
                                        context.getString(R.string.desk_menu_more) to { openMoreMenu(mx, my) },
                                        "" to {},
                                        context.getString(R.string.desk_quick_settings) to { DesktopController.settingsOpen.value = true },
                                    ),
                                )
                            } else {
                                DesktopController.quickPanelOpen.value = false
                            }
                        }
                    }
                }
            },
    ) {
        if (wallpaper == DesktopController.WALLPAPER_PHOTO && photoBitmap != null) {
            Image(photoBitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        // Ambient glow and subtle watermark on preset wallpapers (matching iDesk)
        if (wallpaper >= 0) {
            Box(
                Modifier.fillMaxSize().padding(bottom = 56.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Olyvexis",
                    fontSize = 88.sp,
                    fontWeight = FontWeight.Black,
                    color = Color(0x0FFFFFFF),
                    letterSpacing = (-1.5).sp,
                )
            }
        }

        // Desktop shortcut icons (auto-wrapped columns)
        DesktopShortcuts(
            apps = pinned,
            iconSizeIndex = iconSize,
            onOpen = { DesktopController.open(it) },
            onContextMenu = { app, gx, gy ->
                DesktopController.contextMenu.value = DesktopContextMenu(
                    x = gx, y = gy,
                    items = listOf(
                        context.getString(R.string.desk_open_app, app.label) to { DesktopController.open(app) },
                        context.getString(R.string.desk_unpin_desktop) to { togglePin(app.component.packageName, app.label) },
                    ),
                )
            },
            modifier = Modifier.fillMaxSize().padding(start = 20.dp, top = 20.dp, bottom = 68.dp),
        )

        // Clock & calendar widgets at top-right, behind windows
        if (showWidgets) {
            DesktopWidgetsView(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 20.dp, end = 20.dp),
            )
        }

        if (stickyNoteOpen) {
            StickyNoteCard(
                text = stickyNoteText,
                onTextChange = { DesktopController.setStickyNoteText(it) },
                onClose = { DesktopController.toggleStickyNote() },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = if (showWidgets) 300.dp else 20.dp, end = 20.dp),
            )
        }

        // Edge-snap preview overlay while dragging a window
        snapPreview?.let { SnapPreviewOverlay(it) }

        // Windows sorted by always-on-top flag then Z-order
        visibleWindows
            .filter { !it.minimized }
            .sortedWith(compareBy<AppWindow> { it.keepOnTop }.thenBy { it.z })
            .forEach { window ->
                key(window.id) { WindowFrame(window) }
            }

        // Floating app drawer
        AnimatedVisibility(
            visible = drawerOpen,
            enter = fadeIn(tween(150)) + scaleIn(tween(160), initialScale = 0.96f),
            exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.96f),
        ) {
            AppDrawer(
                apps = apps,
                recentPackages = recentPkgs,
                isPinned = { repository.isPinned(it) },
                onLaunch = {
                    DesktopController.drawerOpen.value = false
                    DesktopController.open(it)
                },
                onTogglePin = { togglePin(it.component.packageName, it.label) },
                onDismiss = { DesktopController.drawerOpen.value = false },
            )
        }

        // Spotlight (Meta + Space or Search button on taskbar)
        AnimatedVisibility(
            visible = spotlightOpen,
            enter = fadeIn(tween(130)) + scaleIn(tween(140), initialScale = 0.96f),
            exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.96f),
        ) {
            SpotlightOverlay(
                apps = apps,
                windows = visibleWindows,
                onDismiss = { DesktopController.spotlightOpen.value = false },
            )
        }

        // Keyboard shortcuts overlay (Meta + /)
        AnimatedVisibility(
            visible = shortcutsOpen,
            enter = fadeIn(tween(130)),
            exit = fadeOut(tween(110)),
        ) {
            ShortcutsOverlay(onDismiss = { DesktopController.shortcutsOpen.value = false })
        }

        // Desktop Settings overlay
        AnimatedVisibility(
            visible = settingsOpen,
            enter = fadeIn(tween(130)) + scaleIn(tween(140), initialScale = 0.96f),
            exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.96f),
        ) {
            DesktopSettingsOverlay(
                wallpapers = WALLPAPERS,
                onDismiss = { DesktopController.settingsOpen.value = false },
                onOpenAndroidSettings = { DesktopController.openAndroidSettings(context) },
            )
        }

        // Clipboard History overlay (Meta + Shift + V)
        AnimatedVisibility(
            visible = clipboardOpen,
            enter = fadeIn(tween(130)) + scaleIn(tween(140), initialScale = 0.96f),
            exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.96f),
        ) {
            ClipboardHistoryOverlay(onDismiss = { DesktopController.clipboardOpen.value = false })
        }

        // Quick Settings & running windows panel at bottom-right
        AnimatedVisibility(
            visible = quickPanelOpen,
            enter = fadeIn(tween(140)) + scaleIn(tween(150), initialScale = 0.95f),
            exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.95f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = with(LocalDensity.current) { DesktopController.TASKBAR.toDp() } + 10.dp),
        ) {
            QuickPanel(
                windows = visibleWindows,
                nightLight = nightLight,
                wallpaper = wallpaper,
                brightness = brightness,
                imeBridgeOpen = imeBridgeOpen,
                windowImeEnabled = windowImeEnabled,
                onToggleNightLight = { DesktopController.toggleNightLight() },
                onDynamicWallpaper = DesktopController::resetWallpaper,
                onMinimizeAll = { DesktopController.minimizeAll() },
                onBrightnessChange = { DesktopController.setBrightness(it) },
                onFocusWindow = {
                    DesktopController.focus(it)
                    DesktopController.quickPanelOpen.value = false
                },
                onCloseWindow = { DesktopController.close(it) },
                onOpenDesktopSettings = {
                    DesktopController.quickPanelOpen.value = false
                    DesktopController.settingsOpen.value = true
                },
                onOpenAndroidSettings = {
                    DesktopController.quickPanelOpen.value = false
                    DesktopController.openAndroidSettings(context)
                },
            )
        }

        // Desktop IME Bridge floating bar above the taskbar
        AnimatedVisibility(
            visible = imeBridgeOpen,
            enter = fadeIn(tween(130)) + scaleIn(tween(140), initialScale = 0.97f),
            exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.97f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = with(LocalDensity.current) { DesktopController.TASKBAR.toDp() } + 10.dp),
        ) {
            DesktopImeBridgeBar(
                topWindow = DesktopController.topWindow(),
                onClose = { DesktopController.imeBridgeOpen.value = false },
            )
        }

        // Bottom taskbar (supports auto-hide when windows are open)
        val hasOpenWindow = visibleWindows.any { !it.minimized }
        val bottomEdgeSource = remember { MutableInteractionSource() }
        val bottomEdgeHovered by bottomEdgeSource.collectIsHoveredAsState()
        val taskbarShown = !autoHideTaskbar || !hasOpenWindow || drawerOpen || quickPanelOpen || spotlightOpen || settingsOpen || clipboardOpen || imeBridgeOpen || bottomEdgeHovered

        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(with(LocalDensity.current) { DesktopController.TASKBAR.toDp() })
                .hoverable(bottomEdgeSource),
        ) {
            AnimatedVisibility(
                visible = taskbarShown,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(140)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Taskbar(
                    pinned = pinned,
                    windows = visibleWindows,
                    allWindows = windows,
                    activeWorkspace = activeWorkspace,
                    drawerOpen = drawerOpen,
                    spotlightOpen = spotlightOpen,
                    imeBridgeOpen = imeBridgeOpen,
                    quickPanelOpen = quickPanelOpen,
                    onApps = { DesktopController.toggleOverlay(DesktopController.drawerOpen) },
                    onSpotlight = { DesktopController.toggleOverlay(DesktopController.spotlightOpen) },
                    onCycleWindows = { DesktopController.cycle() },
                    onShowDesktop = { DesktopController.minimizeAll() },
                    onToggleImeBridge = { DesktopController.toggleImeBridge() },
                    onToggleQuickPanel = { DesktopController.toggleOverlay(DesktopController.quickPanelOpen) },
                    onItemContextMenu = { app, w, gx, gy ->
                        val pkg = app.component.packageName
                        val pinnedNow = repository.isPinned(pkg)
                        val items = buildList {
                            if (w != null) {
                                add(context.getString(if (w.minimized) R.string.desk_win_show else R.string.desk_win_focus) to { DesktopController.focus(w.id) })
                                if (!w.minimized) add(context.getString(R.string.desk_win_minimize) to { DesktopController.minimize(w.id) })
                                add(context.getString(R.string.desk_win_snap_left) to { DesktopController.snap(w.id, DesktopController.Snap.Left) })
                                add(context.getString(R.string.desk_win_snap_right) to { DesktopController.snap(w.id, DesktopController.Snap.Right) })
                                add(context.getString(R.string.desk_win_snap_third_left) to { DesktopController.snap(w.id, DesktopController.Snap.LeftThird) })
                                add(context.getString(R.string.desk_win_snap_third_center) to { DesktopController.snap(w.id, DesktopController.Snap.CenterThird) })
                                add(context.getString(R.string.desk_win_snap_third_right) to { DesktopController.snap(w.id, DesktopController.Snap.RightThird) })
                                add("" to {})
                                for (ws in 0 until DesktopController.MAX_WORKSPACES) {
                                    if (ws != w.workspace) {
                                        add(context.getString(R.string.desk_move_workspace, ws + 1) to { DesktopController.moveWindowToWorkspace(w.id, ws) })
                                    }
                                }
                                add("" to {})
                                add(context.getString(R.string.desk_app_dpi_tiny) to { DesktopController.setAppDpiScale(w.id, 0.5f) })
                                add(context.getString(R.string.desk_app_dpi_compact) to { DesktopController.setAppDpiScale(w.id, 0.75f) })
                                add(context.getString(R.string.desk_app_dpi_normal) to { DesktopController.setAppDpiScale(w.id, 1f) })
                                add(context.getString(R.string.desk_app_dpi_large) to { DesktopController.setAppDpiScale(w.id, 1.25f) })
                            } else {
                                add(context.getString(R.string.desk_open_app, app.label) to { DesktopController.open(app) })
                            }
                            add(context.getString(if (pinnedNow) R.string.desk_unpin_taskbar else R.string.desk_pin_taskbar) to { togglePin(pkg, app.label) })
                            if (w != null) add(context.getString(R.string.desk_win_close) to { DesktopController.close(w.id) })
                        }
                        DesktopController.contextMenu.value = DesktopContextMenu(gx, gy, items)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Alt+Tab window switcher
        AnimatedVisibility(
            visible = switcherActive && visibleWindows.isNotEmpty(),
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            WindowSwitcher(windows = visibleWindows, topId = DesktopController.topWindow()?.id)
        }

        menu?.let { m ->
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                detectTapGestures { DesktopController.contextMenu.value = null }
            })
            DesktopMenu(m.x, m.y, m.items)
        }

        // Transient toast banner
        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp),
        ) {
            toast?.let { msg ->
                Box(
                    Modifier
                        .shadow(14.dp, CircleShape)
                        .clip(CircleShape)
                        .background(DesktopTheme.panelGlass)
                        .border(1.dp, DesktopTheme.borderLight, CircleShape)
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                ) {
                    Text(msg, color = DesktopTheme.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // Night Light filter + software brightness dimming overlay
        if (nightLight) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x38FF9D3B)),
            )
        }
        if (brightness < 0.99f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (1f - brightness).coerceIn(0f, 0.7f))),
            )
        }

        // Software cursor isolated in its own composable so pointer movement does not recompose the desktop.
        CursorOverlay()

        if (lockOpen) {
            DesktopLockOverlay(onUnlock = { DesktopController.lockOpen.value = false })
        }
    }
}

@Composable
private fun SnapPreviewOverlay(snap: DesktopController.Snap) {
    val density = LocalDensity.current
    val w = DesktopController.desktopWidth
    val h = DesktopController.desktopHeight - DesktopController.TASKBAR
    val halfW = w / 2
    val halfH = h / 2
    val (xPx, yPx, widthPx, heightPx) = when (snap) {
        DesktopController.Snap.Left -> listOf(8, 8, halfW - 12, h - 16)
        DesktopController.Snap.Right -> listOf(halfW + 4, 8, w - halfW - 12, h - 16)
        DesktopController.Snap.Top -> listOf(8, 8, w - 16, h - 16)
        DesktopController.Snap.LeftThird -> listOf(8, 8, w / 3 - 12, h - 16)
        DesktopController.Snap.CenterThird -> listOf(w / 3 + 4, 8, w / 3 - 8, h - 16)
        DesktopController.Snap.RightThird -> listOf(w * 2 / 3 + 4, 8, w - w * 2 / 3 - 12, h - 16)
        DesktopController.Snap.TopLeft -> listOf(8, 8, halfW - 12, halfH - 12)
        DesktopController.Snap.TopRight -> listOf(halfW + 4, 8, w - halfW - 12, halfH - 12)
        DesktopController.Snap.BottomLeft -> listOf(8, halfH + 4, halfW - 12, h - halfH - 12)
        DesktopController.Snap.BottomRight -> listOf(halfW + 4, halfH + 4, w - halfW - 12, h - halfH - 12)
    }
    Box(
        Modifier
            .offset { IntOffset(xPx, yPx) }
            .size(with(density) { widthPx.toDp() }, with(density) { heightPx.coerceAtLeast(100).toDp() })
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x280A84FF))
            .border(2.dp, Color(0x990A84FF), RoundedCornerShape(14.dp)),
    )
}

@Composable
private fun CursorOverlay() {
    val cursor by DesktopController.cursor.collectAsState()
    cursor?.let { (cx, cy) -> MouseCursor(cx, cy) }
}

@Composable
private fun MouseCursor(x: Float, y: Float) {
    Canvas(
        Modifier
            .graphicsLayer {
                translationX = x
                translationY = y
            }
            .size(18.dp, 24.dp),
    ) {
        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, size.height * 0.85f)
            lineTo(size.width * 0.28f, size.height * 0.64f)
            lineTo(size.width * 0.48f, size.height)
            lineTo(size.width * 0.62f, size.height * 0.94f)
            lineTo(size.width * 0.44f, size.height * 0.6f)
            lineTo(size.width * 0.8f, size.height * 0.6f)
            close()
        }
        drawPath(path, Color.White)
        drawPath(path, Color.Black, style = Stroke(1.1.dp.toPx()))
    }
}

@Composable
private fun DesktopMenu(x: Int, y: Int, items: List<Pair<String, () -> Unit>>) {
    val density = LocalDensity.current
    val menuW = with(density) { 250.dp.roundToPx() }
    val contentHeightDp = items.sumOf { if (it.first.isEmpty()) 9L else 32L }.toInt() + 12
    val menuH = with(density) { contentHeightDp.dp.roundToPx() }
    val maxX = (DesktopController.desktopWidth - menuW - 8).coerceAtLeast(0)
    val maxY = (DesktopController.desktopHeight - DesktopController.TASKBAR - menuH - 8).coerceAtLeast(0)
    Column(
        Modifier
            .offset { IntOffset(x.coerceIn(0, maxX), y.coerceIn(0, maxY)) }
            .width(250.dp.coerceAtMost(with(density) { DesktopController.desktopWidth.toDp() }))
            .shadow(16.dp, RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp))
            .background(DesktopTheme.panelGlass)
            .border(1.dp, DesktopTheme.borderLight, RoundedCornerShape(10.dp))
            // Menu padding and separators are inside the menu, too.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent()
                }
            }
            .padding(6.dp),
    ) {
        items.forEach { (label, action) ->
            if (label.isEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .height(1.dp)
                        .background(DesktopTheme.borderLight),
                )
            } else {
                HoverRow(onClick = {
                    DesktopController.contextMenu.value = null
                    action()
                }) {
                    Box(Modifier.height(32.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                        Text(label, color = DesktopTheme.text, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun HoverRow(onClick: () -> Unit, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (hovered) DesktopTheme.accent.copy(alpha = 0.6f) else Color.Transparent)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
    ) { content() }
}

// icon app
@Composable
private fun AppIcon(app: LaunchableApp, size: Dp, modifier: Modifier = Modifier) {
    val bmp = rememberAppIcon(app)
    if (bmp != null) {
        Image(
            bmp,
            contentDescription = app.label,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.24f)),
        )
    } else {
        Box(
            modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.24f))
                .background(Color(0x28FFFFFF)),
        )
    }
}

// desktop wallpaper & icons
@Composable
private fun DesktopShortcuts(
    apps: List<LaunchableApp>,
    iconSizeIndex: Int,
    onOpen: (LaunchableApp) -> Unit,
    onContextMenu: (LaunchableApp, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconDp = when (iconSizeIndex) {
        0 -> 38.dp
        2 -> 56.dp
        else -> 46.dp
    }
    val cellWidth = when (iconSizeIndex) {
        0 -> 78.dp
        2 -> 98.dp
        else -> 86.dp
    }
    val rowStep = when (iconSizeIndex) {
        0 -> 88
        2 -> 108
        else -> 96
    }
    BoxWithConstraints(modifier) {
        val rows = (maxHeight.value / rowStep.toFloat()).toInt().coerceAtLeast(1)
        val columns = remember(apps, rows) { apps.chunked(rows) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            columns.forEach { colApps ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    colApps.forEach { app ->
                        val source = remember { MutableInteractionSource() }
                        val hovered by source.collectIsHoveredAsState()
                        var itemOffset by remember { mutableStateOf(IntOffset.Zero) }
                        Column(
                            Modifier
                                .width(cellWidth)
                                .onGloballyPositioned { coordinates ->
                                    val pos = coordinates.positionInRoot()
                                    itemOffset = IntOffset(pos.x.toInt(), pos.y.toInt())
                                }
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (hovered) Color(0x29FFFFFF) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (hovered) Color(0x2EFFFFFF) else Color.Transparent,
                                    RoundedCornerShape(12.dp),
                                )
                                .hoverable(source)
                                .pointerInput(app.component, iconSizeIndex) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val e = awaitPointerEvent()
                                            if (e.type == PointerEventType.Press) {
                                                if (e.buttons.isSecondaryPressed) {
                                                    val p = e.changes.first().position
                                                    onContextMenu(app, itemOffset.x + p.x.toInt(), itemOffset.y + p.y.toInt())
                                                } else {
                                                    onOpen(app)
                                                }
                                            }
                                        }
                                    }
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            AppIcon(app, iconDp, Modifier.shadow(6.dp, RoundedCornerShape(11.dp)))
                            Spacer(Modifier.height(6.dp))
                            Text(
                                app.label,
                                color = DesktopTheme.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                textAlign = TextAlign.Center,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(shadow = Shadow(Color(0xE6000000), Offset(0f, 1.5f), 6f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0x52000000))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// taskbar
@Composable
private fun Taskbar(
    pinned: List<LaunchableApp>,
    windows: List<AppWindow>,
    allWindows: List<AppWindow>,
    activeWorkspace: Int,
    drawerOpen: Boolean,
    spotlightOpen: Boolean,
    imeBridgeOpen: Boolean,
    quickPanelOpen: Boolean,
    onApps: () -> Unit,
    onSpotlight: () -> Unit,
    onCycleWindows: () -> Unit,
    onShowDesktop: () -> Unit,
    onToggleImeBridge: () -> Unit,
    onToggleQuickPanel: () -> Unit,
    onItemContextMenu: (LaunchableApp, AppWindow?, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val top = DesktopController.topWindow()
    val pinnedPackages = pinned.map { it.component.packageName }.toSet()
    val running = windows.map { it.app }.distinctBy { it.component.packageName }
        .filterNot { it.component.packageName in pinnedPackages }

    Row(
        modifier
            .fillMaxWidth()
            .height(with(density) { DesktopController.TASKBAR.toDp() })
            .background(DesktopTheme.taskbar)
            .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TaskbarIconButton(active = drawerOpen, onClick = onApps) {
                Canvas(Modifier.size(14.dp)) { drawAppsGlyph(Color.White) }
            }
            TaskbarIconButton(active = spotlightOpen, onClick = onSpotlight) {
                Icon(DeskIcons.Search, contentDescription = stringResource(R.string.desk_search_title), tint = Color.White, modifier = Modifier.size(14.dp))
            }
            TaskbarIconButton(active = false, onClick = onCycleWindows) {
                Icon(DeskIcons.Recents, contentDescription = stringResource(R.string.desk_recent), tint = Color.White, modifier = Modifier.size(14.dp))
            }
            TaskbarIconButton(active = false, onClick = onShowDesktop) {
                Icon(DeskIcons.Home, contentDescription = stringResource(R.string.desk_home), tint = Color.White, modifier = Modifier.size(14.dp))
            }
            TaskbarIconButton(active = false, onClick = { DesktopController.topWindow()?.let { DesktopController.sendBack(it.id) } }) {
                Icon(DeskIcons.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(14.dp))
            }
            TaskbarIconButton(active = imeBridgeOpen, onClick = onToggleImeBridge) {
                Icon(DeskIcons.Keyboard, contentDescription = stringResource(R.string.desk_ime_bridge), tint = Color.White, modifier = Modifier.size(14.dp))
            }

            // Compact 1..4 workspace pills
            Row(
                Modifier.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                for (ws in 0 until DesktopController.MAX_WORKSPACES) {
                    val active = ws == activeWorkspace
                    val hasWins = allWindows.any { it.workspace == ws }
                    Box(
                        Modifier
                            .size(width = 24.dp, height = 28.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (active) DesktopTheme.accent else Color(0x16FFFFFF))
                            .clickable { DesktopController.switchWorkspace(ws) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${ws + 1}",
                            color = if (active) Color.White else DesktopTheme.textDim,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                        if (!active && hasWins) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 2.dp)
                                    .size(3.dp)
                                    .clip(CircleShape)
                                    .background(DesktopTheme.accentBright),
                            )
                        }
                    }
                }
            }

            // Vertical hairline divider between system controls and apps
            Box(
                Modifier
                    .padding(horizontal = 4.dp)
                    .width(1.dp)
                    .height(24.dp)
                    .background(Color(0x40FFFFFF)),
            )

            (pinned + running).forEach { app ->
                val appWindows = windows.filter { it.app.component.packageName == app.component.packageName }
                val w = appWindows.maxByOrNull { it.z }
                val focused = w != null && w.id == top?.id && !w.minimized
                val isRunning = w != null
                TaskbarAppPill(
                    app = app,
                    running = isRunning,
                    focused = focused,
                    minimized = w?.minimized == true,
                    onClick = {
                        if (w == null) DesktopController.open(app) else DesktopController.toggleFromTaskbar(w.id)
                    },
                    onRightClick = { gx, gy ->
                        onItemContextMenu(app, w, gx, gy)
                    },
                )
            }
        }

        SystemTray(
            active = quickPanelOpen,
            onClick = onToggleQuickPanel,
        )

        // Far right: Show desktop strip
        val showDeskSource = remember { MutableInteractionSource() }
        val showDeskHovered by showDeskSource.collectIsHoveredAsState()
        Box(
            Modifier
                .width(8.dp)
                .height(48.dp)
                .background(if (showDeskHovered) Color(0x33FFFFFF) else Color.Transparent)
                .hoverable(showDeskSource)
                .clickable(interactionSource = showDeskSource, indication = null, onClick = onShowDesktop),
        )
    }
}

@Composable
private fun TaskbarIconButton(
    active: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier
            .size(width = 36.dp, height = 40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered) Color(0x24FFFFFF) else Color.Transparent)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(30.dp)
                .shadow(2.dp, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .background(if (active) DesktopTheme.accent else Color(0xE6424242)),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@Composable
private fun TaskbarAppPill(
    app: LaunchableApp,
    running: Boolean,
    focused: Boolean,
    minimized: Boolean,
    onClick: () -> Unit,
    onRightClick: (Int, Int) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var menuPosition by remember { mutableStateOf(IntOffset.Zero) }
    Box(
        Modifier
            .size(width = 38.dp, height = 40.dp)
            .onGloballyPositioned { coordinates ->
                val position = coordinates.positionInRoot()
                menuPosition = IntOffset(position.x.toInt(), position.y.toInt())
            }
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered) Color(0x24FFFFFF) else Color.Transparent)
            .hoverable(source)
            .pointerInput(app.component, running) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type == PointerEventType.Release) {
                            if (e.buttons.isSecondaryPressed) onRightClick(menuPosition.x, menuPosition.y) else onClick()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            AppIcon(app, 28.dp, Modifier.alpha(if (minimized) 0.55f else 1f))
            if (running) {
                Box(
                    Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(if (focused) DesktopTheme.accent else Color(0x8CFFFFFF)),
                )
            }
        }
    }
}

@Composable
private fun SystemTray(active: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    var battery by remember { mutableStateOf(readBattery(context)) }
    var wifi by remember { mutableStateOf(hasWifi(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            battery = readBattery(context)
            wifi = hasWifi(context)
            delay(15_000)
        }
    }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .height(48.dp)
            .background(
                when {
                    active -> Color(0x2BFFFFFF)
                    hovered -> Color(0x18FFFFFF)
                    else -> Color.Transparent
                },
            )
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(Modifier.size(16.dp)) { drawWifiGlyph(if (wifi) DesktopTheme.text else DesktopTheme.textDim.copy(alpha = 0.4f)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(width = 20.dp, height = 11.dp)) {
                drawBatteryGlyph(DesktopTheme.text, battery.first / 100f, battery.second)
            }
            Spacer(Modifier.width(4.dp))
            Text("${battery.first}%", color = DesktopTheme.text, fontSize = 12.sp)
        }
        val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
        val dateFmt = remember { SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()) }
        Column(horizontalAlignment = Alignment.End) {
            Text(timeFmt.format(now), color = DesktopTheme.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(dateFmt.format(now), color = DesktopTheme.textDim, fontSize = 11.sp)
        }
    }
}

// Quick Panel (settings & windows)
@Composable
private fun QuickPanel(
    windows: List<AppWindow>,
    nightLight: Boolean,
    wallpaper: Int,
    brightness: Float,
    imeBridgeOpen: Boolean,
    windowImeEnabled: Boolean,
    onToggleNightLight: () -> Unit,
    onDynamicWallpaper: () -> Unit,
    onMinimizeAll: () -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onFocusWindow: (Int) -> Unit,
    onCloseWindow: (Int) -> Unit,
    onOpenDesktopSettings: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
) {
    val now = rememberClockDate()
    Column(
        Modifier
            .width(340.dp)
            .shadow(24.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(DesktopTheme.panelGlass)
            .border(1.dp, DesktopTheme.borderLight, RoundedCornerShape(18.dp))
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
        val dateFmt = remember { SimpleDateFormat("EEEE, dd MMMM yyyy", Locale.getDefault()) }
        Column {
            Text(
                timeFmt.format(now),
                color = DesktopTheme.text,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                dateFmt.format(now),
                color = DesktopTheme.textDim,
                fontSize = 12.sp,
            )
        }

        // Quick toggles, two per row
        val showWidgets by DesktopController.showWidgets.collectAsState()
        val autoHide by DesktopController.autoHideTaskbar.collectAsState()
        val stickyNoteOpen by DesktopController.stickyNoteOpen.collectAsState()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickTile(
                    icon = DeskIcons.NightLight,
                    label = stringResource(R.string.desk_quick_night),
                    active = nightLight,
                    onClick = onToggleNightLight,
                    modifier = Modifier.weight(1f),
                )
                QuickTile(
                    icon = DeskIcons.Wallpaper,
                    label = stringResource(if (wallpaper == -1) R.string.desk_quick_dynamic_on else R.string.desk_quick_dynamic_off),
                    active = wallpaper == -1,
                    onClick = onDynamicWallpaper,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickTile(
                    icon = DeskIcons.AppsGrid,
                    label = stringResource(R.string.desk_quick_widgets),
                    active = showWidgets,
                    onClick = { DesktopController.toggleWidgets() },
                    modifier = Modifier.weight(1f),
                )
                QuickTile(
                    icon = DeskIcons.Monitor,
                    label = stringResource(R.string.desk_quick_autohide),
                    active = autoHide,
                    onClick = { DesktopController.toggleAutoHideTaskbar() },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickTile(
                    icon = DeskIcons.AppsGrid,
                    label = stringResource(R.string.desk_note_title),
                    active = stickyNoteOpen,
                    onClick = { DesktopController.toggleStickyNote() },
                    modifier = Modifier.weight(1f),
                )
                QuickTile(
                    icon = DeskIcons.Search,
                    label = stringResource(R.string.desk_clipboard_title),
                    active = false,
                    onClick = {
                        DesktopController.quickPanelOpen.value = false
                        DesktopController.clipboardOpen.value = true
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickTile(
                    icon = DeskIcons.Home,
                    label = stringResource(R.string.desk_quick_show_desktop),
                    active = false,
                    onClick = onMinimizeAll,
                    modifier = Modifier.weight(1f),
                )
                QuickTile(
                    icon = DeskIcons.Monitor,
                    label = stringResource(R.string.desk_lock_action),
                    active = false,
                    onClick = { DesktopController.lockDesktop() },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickTile(
                    icon = DeskIcons.Keyboard,
                    label = stringResource(R.string.desk_ime_bridge),
                    active = imeBridgeOpen,
                    onClick = {
                        DesktopController.quickPanelOpen.value = false
                        DesktopController.toggleImeBridge()
                    },
                    modifier = Modifier.weight(1f),
                )
                QuickTile(
                    icon = DeskIcons.Keyboard,
                    label = stringResource(R.string.desk_window_ime),
                    active = windowImeEnabled,
                    onClick = { DesktopController.setWindowImeEnabled(!windowImeEnabled) },
                    modifier = Modifier.weight(1f),
                )
            }
            // Screenshot and screen recording (iDesk's ScreenRecorder).
            val recording by ScreenCapture.recording.collectAsState()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickTile(
                    icon = DeskIcons.Wallpaper,
                    label = stringResource(R.string.capture_screenshot),
                    active = false,
                    onClick = {
                        DesktopController.quickPanelOpen.value = false
                        ScreenCapture.screenshot()
                    },
                    modifier = Modifier.weight(1f),
                )
                QuickTile(
                    icon = DeskIcons.Stop,
                    label = stringResource(if (recording) R.string.capture_stop_recording else R.string.capture_record),
                    active = recording,
                    onClick = {
                        DesktopController.quickPanelOpen.value = false
                        ScreenCapture.toggleRecording()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Brightness slider
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0x16FFFFFF))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(DeskIcons.Brightness, contentDescription = null, tint = DesktopTheme.text, modifier = Modifier.size(18.dp))
            Slider(
                value = brightness,
                onValueChange = onBrightnessChange,
                valueRange = 0.35f..1f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = DesktopTheme.accent),
            )
            Text("${(brightness * 100).toInt()}%", color = DesktopTheme.textDim, fontSize = 11.sp)
        }

        // Running windows list
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (windows.isEmpty()) stringResource(R.string.desk_quick_no_windows)
                else stringResource(R.string.desk_quick_open_windows, windows.size),
                color = DesktopTheme.textDim,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (windows.isNotEmpty()) {
                LazyColumn(Modifier.fillMaxWidth().height((windows.size.coerceAtMost(4) * 44).dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(windows, key = { it.id }) { w ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x12FFFFFF))
                                .clickable { onFocusWindow(w.id) }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AppIcon(w.app, 20.dp)
                            Text(w.app.label, color = DesktopTheme.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Box(
                                Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x1EFFFFFF))
                                    .clickable { onCloseWindow(w.id) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(DeskIcons.Close, contentDescription = stringResource(R.string.desk_close), tint = DesktopTheme.textDim, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                }
            }
        }

        // Android Quick Settings footer: Desktop Settings & Android System Settings
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickTile(
                icon = DeskIcons.Settings,
                label = stringResource(R.string.desk_quick_settings),
                active = false,
                onClick = onOpenDesktopSettings,
                modifier = Modifier.weight(1f),
            )
            QuickTile(
                icon = DeskIcons.Monitor,
                label = stringResource(R.string.desk_quick_android_settings),
                active = false,
                onClick = onOpenAndroidSettings,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun QuickTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    active -> DesktopTheme.accent.copy(alpha = 0.78f)
                    hovered -> Color(0x26FFFFFF)
                    else -> Color(0x16FFFFFF)
                },
            )
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

// Alt+Tab Switcher
@Composable
private fun WindowSwitcher(windows: List<AppWindow>, topId: Int?) {
    Row(
        Modifier
            .shadow(24.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(DesktopTheme.panelGlass)
            .border(1.dp, DesktopTheme.borderLight, RoundedCornerShape(20.dp))
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        windows.sortedByDescending { it.z }.take(7).forEach { w ->
            val selected = w.id == topId
            Column(
                Modifier
                    .width(116.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) DesktopTheme.accent.copy(alpha = 0.42f) else Color.Transparent)
                    .border(1.dp, if (selected) DesktopTheme.accentBright else Color.Transparent, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppIcon(w.app, 48.dp)
                Text(
                    w.app.label,
                    color = DesktopTheme.text,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun readBattery(context: Context): Pair<Int, Boolean> {
    val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val plugged = (status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    return (if (level >= 0) level * 100 / scale else 0) to plugged
}

@Suppress("DEPRECATION")
private fun hasWifi(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
}

// app drawer
/**
 * App drawer: frosted floating panel at bottom-left above the app button, featuring a search
 * field (type immediately to filter), Recent and All Apps sections in a 3-column grid.
 * Right-click an app to pin/unpin it to the desktop and taskbar.
 */
@Composable
private fun AppDrawer(
    apps: List<LaunchableApp>,
    recentPackages: List<String>,
    isPinned: (String) -> Boolean,
    onLaunch: (LaunchableApp) -> Unit,
    onTogglePin: (LaunchableApp) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val shown = remember(apps, query) {
        val q = foldAccents(query.trim())
        if (q.isEmpty()) apps else apps.filter { foldAccents(it.label).contains(q) }
    }
    val recentApps = remember(apps, recentPackages) {
        val byPkg = apps.associateBy { it.component.packageName }
        recentPackages.mapNotNull { byPkg[it] }.take(LAUNCHER_COLUMNS)
    }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val softKeyboard = LocalSoftwareKeyboardController.current
    val hideAndLaunch: (LaunchableApp) -> Unit = { app ->
        focusManager.clearFocus()
        softKeyboard?.hide()
        onLaunch(app)
    }
    val hideAndDismiss: () -> Unit = {
        focusManager.clearFocus()
        softKeyboard?.hide()
        onDismiss()
    }
    DisposableEffect(Unit) {
        onDispose {
            focusManager.clearFocus()
            softKeyboard?.hide()
        }
    }
    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        softKeyboard?.hide()
    }
    val density = LocalDensity.current
    val taskbar = with(density) { DesktopController.TASKBAR.toDp() }
    val maxHeight = with(density) { (DesktopController.desktopHeight - DesktopController.TASKBAR).toDp() } - 16.dp

    // Click outside to dismiss without dimming the desktop.
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(bottom = taskbar)
            .pointerInput(Unit) { detectTapGestures { hideAndDismiss() } },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, bottom = 8.dp)
                .width(LAUNCHER_WIDTH.coerceAtMost((maxWidth - 16.dp).coerceAtLeast(1.dp)))
                .heightIn(max = maxHeight.coerceAtLeast(1.dp))
                .shadow(20.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(DesktopTheme.panelGlass)
                .border(1.dp, DesktopTheme.borderLight, RoundedCornerShape(16.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(14.dp),
        ) {
            Text(stringResource(R.string.desk_apps), color = DesktopTheme.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x14FFFFFF))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(DeskIcons.Search, contentDescription = null, tint = DesktopTheme.textDim, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(stringResource(R.string.desk_search_apps), color = DesktopTheme.textDim, fontSize = 13.sp)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = DesktopTheme.text, fontSize = 13.sp),
                        cursorBrush = SolidColor(DesktopTheme.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { shown.firstOrNull()?.let(hideAndLaunch) }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .onPreviewKeyEvent { e ->
                                when {
                                    e.type == KeyEventType.KeyDown && e.key == Key.Enter -> {
                                        shown.firstOrNull()?.let(hideAndLaunch); true
                                    }
                                    e.type == KeyEventType.KeyDown && e.key == Key.Escape -> {
                                        hideAndDismiss(); true
                                    }
                                    else -> false
                                }
                            },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(LAUNCHER_COLUMNS),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (query.isBlank() && recentApps.isNotEmpty()) {
                    item(span = { GridItemSpan(LAUNCHER_COLUMNS) }) { LauncherSection(stringResource(R.string.desk_recent)) }
                    items(recentApps, key = { "recent:" + it.component.flattenToString() }) { app ->
                        LauncherTile(app, isPinned(app.component.packageName), hideAndLaunch, onTogglePin)
                    }
                    item(span = { GridItemSpan(LAUNCHER_COLUMNS) }) { LauncherSection(stringResource(R.string.desk_all_apps)) }
                }
                if (shown.isEmpty()) {
                    item(span = { GridItemSpan(LAUNCHER_COLUMNS) }) {
                        Text(stringResource(R.string.desk_no_app_match, query), color = DesktopTheme.textDim, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
                    }
                }
                items(shown, key = { it.component.flattenToString() }) { app ->
                    LauncherTile(app, isPinned(app.component.packageName), hideAndLaunch, onTogglePin)
                }
            }
        }
    }
}

private const val LAUNCHER_COLUMNS = 3
private val LAUNCHER_WIDTH = 14.dp * 2 + 104.dp * 3 + 6.dp * 2

@Composable
private fun LauncherSection(title: String) {
    Text(title, color = DesktopTheme.textDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp))
}

@Composable
private fun LauncherTile(app: LaunchableApp, pinned: Boolean, onLaunch: (LaunchableApp) -> Unit, onTogglePin: (LaunchableApp) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Column(
        Modifier
            .height(88.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered) Color(0x24FFFFFF) else Color.Transparent)
            .hoverable(source)
            .pointerInput(app.component) {
                var pressedSecondary = false
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type == PointerEventType.Release) {
                            // Left click: launch. Right click: pin/unpin.
                            if (e.changes.any { it.previousPressed }) {
                                if (pressedSecondary) onTogglePin(app) else onLaunch(app)
                            }
                        }
                        if (e.type == PointerEventType.Press) pressedSecondary = e.buttons.isSecondaryPressed
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            AppIcon(app, 40.dp)
            if (pinned) {
                Box(Modifier.align(Alignment.TopEnd).size(8.dp).clip(CircleShape).background(DesktopTheme.accent))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(app.label, color = DesktopTheme.text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

// windows
@Composable
private fun WindowFrame(window: AppWindow) {
    val density = LocalDensity.current
    fun px(value: Int): Dp = with(density) { value.toDp() }
    val focused = DesktopController.topWindow()?.id == window.id
    val maximized = window.restoreBounds != null
    // 10dp corner radius when floating, 6dp when maximized.
    val shape = if (maximized) RoundedCornerShape(6.dp) else RoundedCornerShape(10.dp)

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val appear by animateFloatAsState(if (shown) 1f else 0f, tween(160), label = "appear")
    val edge = 12
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    var titlePos by remember { mutableStateOf(IntOffset.Zero) }

    Column(
        Modifier
            .offset { IntOffset(window.x, window.y) }
            .graphicsLayer {
                alpha = appear
                scaleX = 0.94f + 0.06f * appear
                scaleY = 0.94f + 0.06f * appear
            }
            .width(px(window.width))
            .let { if (maximized) it else it.shadow(if (focused) 6.dp else 2.dp, shape) }
            .clip(shape)
            .border(1.dp, if (focused) DesktopTheme.borderAccent else DesktopTheme.borderLight, shape)
            .background(DesktopTheme.windowBackground)
            // A press on the window takes keyboard focus from desktop text fields, so typing goes to the app.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) focusManager.clearFocus()
                    }
                }
            },
    ) {
        // Window title bar
        Box(
            Modifier
                .fillMaxWidth()
                .height(px(DesktopController.TITLE_BAR))
                .background(if (focused) DesktopTheme.titleActive else DesktopTheme.titleInactive)
                .onGloballyPositioned { coords ->
                    val pos = coords.positionInRoot()
                    titlePos = IntOffset(pos.x.toInt(), pos.y.toInt())
                }
                .pointerInput(window.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                                DesktopController.focus(window.id)
                                val pos = e.changes.first().position
                                e.changes.forEach { it.consume() }
                                DesktopController.contextMenu.value = DesktopContextMenu(
                                    x = titlePos.x + pos.x.toInt(),
                                    y = titlePos.y + pos.y.toInt(),
                                    items = listOf(
                                        context.getString(R.string.desk_win_refit) to { DesktopController.restartInWindow(window.id) },
                                        context.getString(R.string.desk_win_aspect) to { DesktopController.togglePhoneAspect(window.id) },
                                        "" to {},
                                        context.getString(R.string.desk_app_dpi_tiny) to { DesktopController.setAppDpiScale(window.id, 0.5f) },
                                        context.getString(R.string.desk_app_dpi_compact) to { DesktopController.setAppDpiScale(window.id, 0.75f) },
                                        context.getString(R.string.desk_app_dpi_normal) to { DesktopController.setAppDpiScale(window.id, 1f) },
                                        context.getString(R.string.desk_app_dpi_large) to { DesktopController.setAppDpiScale(window.id, 1.25f) },
                                        "" to {},
                                        context.getString(R.string.desk_win_close) to { DesktopController.close(window.id) },
                                    ),
                                )
                            }
                        }
                    }
                }
                .pointerInput(window.id) {
                    detectTapGestures(
                        onPress = { DesktopController.focus(window.id) },
                        onDoubleTap = { DesktopController.toggleMaximize(window.id) },
                    )
                }
                .pointerInput(window.id) {
                    detectDragGestures(
                        onDragStart = { DesktopController.focus(window.id) },
                        onDragEnd = {
                            val snap = DesktopController.snapPreview.value
                            DesktopController.snapPreview.value = null
                            if (snap != null) {
                                DesktopController.snap(window.id, snap)
                            } else {
                                DesktopController.commitMove(window.id)
                            }
                        },
                        onDragCancel = {
                            DesktopController.snapPreview.value = null
                        },
                    ) { change, drag ->
                        change.consume()
                        val current = DesktopController.windows.value.firstOrNull { it.id == window.id } ?: window
                        val p = Offset(current.x + change.position.x, current.y + change.position.y)
                        val corner = 80
                        val bottomLimit = DesktopController.desktopHeight - DesktopController.TASKBAR - corner
                        DesktopController.snapPreview.value = when {
                            p.x <= edge && p.y <= corner -> DesktopController.Snap.TopLeft
                            p.x >= DesktopController.desktopWidth - edge && p.y <= corner -> DesktopController.Snap.TopRight
                            p.x <= edge && p.y >= bottomLimit -> DesktopController.Snap.BottomLeft
                            p.x >= DesktopController.desktopWidth - edge && p.y >= bottomLimit -> DesktopController.Snap.BottomRight
                            p.x <= edge -> DesktopController.Snap.Left
                            p.x >= DesktopController.desktopWidth - edge -> DesktopController.Snap.Right
                            p.y <= edge -> DesktopController.Snap.Top
                            else -> null
                        }
                        DesktopController.move(window.id, drag.x.toInt(), drag.y.toInt())
                    }
                },
        ) {
            Row(
                Modifier.fillMaxSize().padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(window.app, 16.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    window.app.label,
                    color = if (focused) DesktopTheme.text else DesktopTheme.textDim,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TitleRoundButton(
                    active = window.keepOnTop,
                    activeColor = Color(0xFFFFD60A),
                    onClick = { DesktopController.toggleKeepOnTop(window.id) },
                    modifier = Modifier.padding(horizontal = 4.dp),
                ) {
                    Icon(
                        DeskIcons.Pin,
                        contentDescription = null,
                        tint = if (window.keepOnTop) Color.Black else DesktopTheme.textDim,
                        modifier = Modifier.size(11.dp),
                    )
                }
                WindowControl(stringResource(R.string.desk_win_aspect), { DesktopController.togglePhoneAspect(window.id) }) {
                    drawAspectGlyph(it, portrait = window.width < window.height)
                }
                WindowControl(stringResource(R.string.desk_win_refit), { DesktopController.restartInWindow(window.id) }) {
                    drawRefreshGlyph(it)
                }
                WindowControl(stringResource(R.string.desk_win_minimize), { DesktopController.minimize(window.id) }) {
                    drawMinimizeGlyph(it)
                }
                WindowControl(
                    stringResource(if (maximized) R.string.desk_win_restore else R.string.desk_win_maximize),
                    { DesktopController.toggleMaximize(window.id) },
                ) {
                    if (maximized) drawRestoreGlyph(it) else drawMaximizeGlyph(it)
                }
                WindowControl(
                    stringResource(R.string.desk_win_close),
                    { DesktopController.close(window.id) },
                    hoverColor = Color(0xFFC42B1C),
                ) { drawCloseGlyph(it) }
            }
        }

        Box(Modifier.fillMaxWidth().height(px(window.height))) {
            AppSurface(window)

            if (window.displayId == null && window.error == null) {
                Column(
                    Modifier.fillMaxSize().background(Color(0xFF0B0E15)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    AppIcon(window.app, 52.dp)
                    Spacer(Modifier.height(12.dp))
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = DesktopTheme.accentBright,
                        strokeWidth = 2.dp,
                    )
                }
            }

            window.error?.let {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xE6111520))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        stringResource(R.string.desk_win_error, window.app.label),
                        color = Color(0xFFFF8A80),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = DesktopTheme.textDim, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 4)
                    Spacer(Modifier.height(12.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(DesktopTheme.accent)
                            .clickable { DesktopController.retryLaunch(window.id) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(stringResource(R.string.action_retry), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (!maximized) {
                val handle = 7.dp
                ResizeHandle(window, Modifier.align(Alignment.CenterEnd).width(handle).fillMaxHeight()) { d ->
                    DesktopController.resizeFrame(window.id, d.x.toInt(), 0)
                }
                ResizeHandle(window, Modifier.align(Alignment.BottomCenter).height(handle).fillMaxWidth()) { d ->
                    DesktopController.resizeFrame(window.id, 0, d.y.toInt())
                }
                ResizeHandle(window, Modifier.align(Alignment.CenterStart).width(handle).fillMaxHeight()) { d ->
                    DesktopController.resizeFromLeft(window.id, d.x.toInt(), 0)
                }
                ResizeHandle(window, Modifier.align(Alignment.BottomStart).size(18.dp)) { d ->
                    DesktopController.resizeFromLeft(window.id, d.x.toInt(), d.y.toInt())
                }
                ResizeHandle(window, Modifier.align(Alignment.BottomEnd).size(20.dp)) { d ->
                    DesktopController.resizeFrame(window.id, d.x.toInt(), d.y.toInt())
                }
                Canvas(Modifier.align(Alignment.BottomEnd).size(12.dp).padding(2.dp)) { drawResizeGlyph(Color(0x66FFFFFF)) }
            }
        }
    }
}

@Composable
private fun WindowControl(
    label: String,
    onClick: () -> Unit,
    hoverColor: Color = Color(0x26FFFFFF),
    glyph: DrawScope.(Color) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier
            .width(34.dp)
            .fillMaxHeight()
            .background(if (hovered) hoverColor else Color.Transparent)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(10.dp)) { glyph(DesktopTheme.text) }
    }
}

@Composable
private fun TitleRoundButton(
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(
                when {
                    active -> activeColor.copy(alpha = 0.85f)
                    hovered -> Color(0x28FFFFFF)
                    else -> Color.Transparent
                },
            )
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun ResizeHandle(window: AppWindow, modifier: Modifier, onDrag: (Offset) -> Unit) {
    Box(
        modifier.pointerInput(window.id) {
            detectDragGestures(
                onDragStart = { DesktopController.focus(window.id) },
                onDragEnd = { DesktopController.commitResize(window.id) },
                onDragCancel = { DesktopController.commitResize(window.id) },
            ) { change, drag ->
                change.consume()
                onDrag(drag)
            }
        },
    )
}

// Canvas icon helpers
private fun DrawScope.drawAppsGlyph(color: Color) {
    val r = size.minDimension / 10
    for (i in 0..2) for (j in 0..2) {
        drawCircle(color, r, Offset(size.width * (0.17f + 0.33f * i), size.height * (0.17f + 0.33f * j)))
    }
}

private fun DrawScope.drawMinimizeGlyph(color: Color) {
    drawLine(color, Offset(0f, size.height * 0.55f), Offset(size.width, size.height * 0.55f), 1.6.dp.toPx(), StrokeCap.Round)
}

private fun DrawScope.drawMaximizeGlyph(color: Color) {
    drawRect(color, style = Stroke(1.4.dp.toPx()))
}

private fun DrawScope.drawAspectGlyph(color: Color, portrait: Boolean) {
    val stroke = Stroke(1.3.dp.toPx())
    if (portrait) {
        val h = size.height * 0.72f
        val top = (size.height - h) / 2f
        drawRoundRect(color, Offset(0f, top), Size(size.width, h), CornerRadius(1.5.dp.toPx()), style = stroke)
    } else {
        val w = size.width * 0.60f
        val left = (size.width - w) / 2f
        drawRoundRect(color, Offset(left, 0f), Size(w, size.height), CornerRadius(1.5.dp.toPx()), style = stroke)
    }
}

private fun DrawScope.drawRefreshGlyph(color: Color) {
    val w = 1.4.dp.toPx()
    drawArc(
        color = color,
        startAngle = -35f,
        sweepAngle = 290f,
        useCenter = false,
        style = Stroke(w, cap = StrokeCap.Round),
    )
    drawLine(color, Offset(size.width * 0.68f, size.height * 0.08f), Offset(size.width * 0.96f, size.height * 0.34f), w, StrokeCap.Round)
    drawLine(color, Offset(size.width * 0.96f, size.height * 0.34f), Offset(size.width * 0.66f, size.height * 0.42f), w, StrokeCap.Round)
}

private fun DrawScope.drawRestoreGlyph(color: Color) {
    val s = size.minDimension * 0.72f
    val stroke = Stroke(1.3.dp.toPx())
    drawRect(color, Offset(size.width - s, 0f), Size(s, s), style = stroke)
    drawRect(color, Offset(0f, size.height - s), Size(s, s), style = stroke)
}

private fun DrawScope.drawCloseGlyph(color: Color) {
    val w = 1.6.dp.toPx()
    drawLine(color, Offset.Zero, Offset(size.width, size.height), w, StrokeCap.Round)
    drawLine(color, Offset(size.width, 0f), Offset(0f, size.height), w, StrokeCap.Round)
}

private fun DrawScope.drawResizeGlyph(color: Color) {
    val w = 1.2.dp.toPx()
    drawLine(color, Offset(size.width, size.height * 0.2f), Offset(size.width * 0.2f, size.height), w)
    drawLine(color, Offset(size.width, size.height * 0.6f), Offset(size.width * 0.6f, size.height), w)
}

private fun DrawScope.drawWifiGlyph(color: Color) {
    val w = 1.6.dp.toPx()
    val center = Offset(size.width / 2, size.height * 0.9f)
    for (k in 1..3) {
        val r = size.minDimension * 0.28f * k
        drawArc(
            color, startAngle = 225f, sweepAngle = 90f, useCenter = false,
            topLeft = Offset(center.x - r, center.y - r), size = Size(r * 2, r * 2), style = Stroke(w, cap = StrokeCap.Round),
        )
    }
    drawCircle(color, w, center)
}

private fun DrawScope.drawBatteryGlyph(color: Color, level: Float, charging: Boolean) {
    val w = 1.3.dp.toPx()
    val body = Size(size.width * 0.88f, size.height)
    drawRoundRect(color, size = body, cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(w))
    drawRect(color, Offset(body.width, size.height * 0.3f), Size(size.width * 0.12f, size.height * 0.4f))
    val fill = if (level < 0.2f && !charging) Color(0xFFFF6B6B) else if (charging) Color(0xFF4ADE80) else color
    drawRoundRect(
        fill,
        topLeft = Offset(w * 1.5f, w * 1.5f),
        size = Size((body.width - w * 3) * level.coerceIn(0f, 1f), body.height - w * 3),
        cornerRadius = CornerRadius(1.5.dp.toPx()),
    )
}
