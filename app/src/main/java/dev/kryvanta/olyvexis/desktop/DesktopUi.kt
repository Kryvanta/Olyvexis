package dev.kryvanta.olyvexis.desktop

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.ui.DeskIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal object DesktopTheme {
    // Kryvanta Design System v1.0 Elevated Charcoal + Glass tokens
    val panelRadius = 12.dp
    val cardRadius = 8.dp
    val flyoutWidth = 740.dp
    val flyoutHeight = 660.dp
    val taskbarBrush: Brush = SolidColor(Color(0xE612141A))
    val panelGlass = Color(0xEB12141A)
    val panelBrush: Brush = SolidColor(Color(0xEB12141A))
    val panelFooter = Color(0xFF0E1015)
    val specularBorder: Brush = SolidColor(Color(0x2EFFFFFF))
    val card = Color(0xFF1B1E27)
    val cardHover = Color(0xFF252A36)
    val titleActive = Color(0xFF161922)
    val titleInactive = Color(0xFF1E222D)
    val windowBackground = Color(0xFF090A0D)
    val borderLight = Color(0xFF2A303E)
    val borderActive = Color(0xFF3A4358)
    val accent = Color(0xFF0A84FF)
    val accentBright = Color(0xFF409CFF)
    val onAccent = Color(0xFFFFFFFF)
    val text = Color(0xFFFFFFFF)
    val textDim = Color(0xFF9EA6B8)
}

internal data class WallpaperPreset(
    val drawableRes: Int,
    val nameRes: Int,
)

internal val DESKTOP_WALLPAPERS = listOf(
    WallpaperPreset(R.drawable.wall_olyvexis_azure, R.string.wallpaper_olyvexis_azure),
    WallpaperPreset(R.drawable.wall_olyvexis_aurora, R.string.wallpaper_olyvexis_aurora),
    WallpaperPreset(R.drawable.wall_olyvexis_prism, R.string.wallpaper_olyvexis_prism),
    WallpaperPreset(R.drawable.wall_olyvexis_dusk, R.string.wallpaper_olyvexis_dusk),
)

private object WallpaperThumbCache {
    private val thumbs = ConcurrentHashMap<Int, ImageBitmap>()

    fun get(resId: Int): ImageBitmap? = thumbs[resId]

    fun decodeAndCache(context: Context, resId: Int): ImageBitmap? {
        thumbs[resId]?.let { return it }
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        return BitmapFactory.decodeResource(context.resources, resId, opts)
            ?.asImageBitmap()
            ?.also { thumbs.putIfAbsent(resId, it) }
    }
}

@Composable
internal fun rememberWallpaperThumb(resId: Int): ImageBitmap? {
    val context = LocalContext.current
    var bmp by remember(resId) { mutableStateOf(WallpaperThumbCache.get(resId)) }
    LaunchedEffect(resId) {
        if (bmp == null) {
            bmp = withContext(Dispatchers.IO) { WallpaperThumbCache.decodeAndCache(context, resId) }
        }
    }
    return bmp
}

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
internal fun DesktopWallpaperLayer(
    wallpaper: Int,
    photoBitmap: ImageBitmap?,
    modifier: Modifier = Modifier,
    thumbnail: Boolean = false,
) {
    var dynamicColors by remember { mutableStateOf(dynamicWallpaperColors()) }
    LaunchedEffect(wallpaper) {
        if (wallpaper == -1) {
            while (true) {
                dynamicColors = dynamicWallpaperColors()
                delay(60_000)
            }
        }
    }
    if (wallpaper == DesktopController.WALLPAPER_PHOTO && photoBitmap != null) {
        Image(photoBitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else if (wallpaper >= 0) {
        val preset = DESKTOP_WALLPAPERS[wallpaper % DESKTOP_WALLPAPERS.size]
        if (thumbnail) {
            val thumb = rememberWallpaperThumb(preset.drawableRes)
            if (thumb != null) {
                Image(thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
            } else {
                Box(modifier.background(Color(0xFF141820)))
            }
        } else {
            Image(
                painterResource(preset.drawableRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier,
            )
        }
    } else {
        Box(modifier.background(Brush.linearGradient(dynamicColors, start = Offset.Zero, end = Offset(2200f, 1200f))))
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
    val missionControlOpen by DesktopController.missionControlOpen.collectAsState()
    val workspaceWindows = remember(windows, activeWorkspace) {
        windows.filter { it.workspace == activeWorkspace }
    }
    val drawerOpen by DesktopController.drawerOpen.collectAsState()
    val spotlightOpen by DesktopController.spotlightOpen.collectAsState()
    val shortcutsOpen by DesktopController.shortcutsOpen.collectAsState()
    val settingsOpen by DesktopController.settingsOpen.collectAsState()
    val clipboardOpen by DesktopController.clipboardOpen.collectAsState()
    val lockOpen by DesktopController.lockOpen.collectAsState()
    val quickPanelOpen by DesktopController.quickPanelOpen.collectAsState()
    val imeBridgeOpen by DesktopController.imeBridgeOpen.collectAsState()
    val windowImeEnabled by DesktopController.windowImeEnabled.collectAsState()
    val taskbarCentered by DesktopController.taskbarCentered.collectAsState()
    val switcherActive by DesktopController.switcherActive.collectAsState()
    val menu by DesktopController.contextMenu.collectAsState()
    val snapPreview by DesktopController.snapPreview.collectAsState()
    val wallpaper by DesktopController.wallpaper.collectAsState()
    val nightLight by DesktopController.nightLight.collectAsState()
    val nightLightMode by DesktopController.nightLightMode.collectAsState()
    val brightness by DesktopController.brightness.collectAsState()
    val autoHideTaskbar by DesktopController.autoHideTaskbar.collectAsState()
    val doNotDisturb by DesktopController.doNotDisturb.collectAsState()
    val iconSize by DesktopController.iconSize.collectAsState()
    val recentPkgs by DesktopController.recentPackages.collectAsState()
    val pinsVersion by DesktopController.pinsVersion.collectAsState()
    val toast by DesktopController.toastMessage.collectAsState()
    val desktopNotification by DesktopController.notification.collectAsState()

    val repository = remember { AppRepository(context) }
    val apps by remember { repository.observeLaunchableApps() }.collectAsState(initial = emptyList())
    val pinned = remember(apps, pinsVersion) { repository.pinnedApps(apps) }
    val desktopApps = remember(apps, pinsVersion) { repository.desktopApps(apps) }

    val screenDensity = LocalDensity.current.density
    SideEffect { DesktopController.density = screenDensity }

    val photo by DesktopController.photoWallpaper.collectAsState()
    val photoBitmap = remember(photo) { photo?.asImageBitmap() }

    LaunchedEffect(nightLightMode) {
        DesktopController.refreshNightLightSchedule()
        if (nightLightMode == 1) {
            while (true) {
                delay(60_000)
                DesktopController.refreshNightLightSchedule()
            }
        }
    }

    fun togglePin(pkg: String, label: String) {
        val wasPinned = repository.isPinned(pkg)
        repository.togglePin(pkg, apps)
        DesktopController.pinsVersion.value += 1
        DesktopController.showToast(
            context.getString(if (wasPinned) R.string.desk_unpin_taskbar else R.string.desk_pin_taskbar) + ": $label",
        )
    }

    fun toggleDesktop(pkg: String, label: String) {
        val wasOnDesktop = repository.isOnDesktop(pkg, apps)
        repository.toggleDesktop(pkg, apps)
        DesktopController.pinsVersion.value += 1
        DesktopController.showToast(
            context.getString(if (wasOnDesktop) R.string.desk_unpin_desktop else R.string.desk_add_desktop) + ": $label",
        )
    }

    fun desktopMenuItem(pkg: String, label: String): Pair<String, () -> Unit> =
        context.getString(if (repository.isOnDesktop(pkg, apps)) R.string.desk_unpin_desktop else R.string.desk_add_desktop) to
            { toggleDesktop(pkg, label) }

    fun openMoreMenu(mx: Int, my: Int) {
        DesktopController.contextMenu.value = DesktopContextMenu(
            x = mx,
            y = my,
            items = listOf(
                context.getString(R.string.wallpaper_reset_default) to DesktopController::resetWallpaper,
                context.getString(R.string.wallpaper_choose_photo) to DesktopController::pickWallpaperPhoto,
                (if (DesktopController.nightLight.value) context.getString(R.string.desk_menu_night_off)
                else context.getString(R.string.desk_menu_night_on)) to { DesktopController.toggleNightLight() },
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
            .onSizeChanged {
                DesktopController.onDesktopResized(it.width, it.height)
            }
            .pointerInput(context) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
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
                                        "" to {},
                                        context.getString(R.string.desk_menu_minimize_all) to { DesktopController.minimizeAll() },
                                        "" to {},
                                        context.getString(R.string.desk_menu_next_wallpaper) to {
                                            val cur = DesktopController.wallpaper.value
                                            val next = if (cur < 0) 0 else (cur + 1) % DESKTOP_WALLPAPERS.size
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
        DesktopWallpaperLayer(
            wallpaper = wallpaper,
            photoBitmap = photoBitmap,
            modifier = Modifier.fillMaxSize(),
        )

        // Desktop shortcut icons
        DesktopShortcuts(
            apps = desktopApps,
            iconSizeIndex = iconSize,
            onOpen = { DesktopController.open(it) },
            onContextMenu = { app, gx, gy ->
                DesktopController.contextMenu.value = DesktopContextMenu(
                    x = gx, y = gy,
                    items = listOf(
                        context.getString(R.string.desk_open_app, app.label) to { DesktopController.open(app) },
                        context.getString(R.string.desk_unpin_desktop) to { toggleDesktop(app.component.packageName, app.label) },
                    ),
                )
            },
            modifier = Modifier.fillMaxSize().padding(start = 20.dp, top = 20.dp, bottom = 60.dp),
        )

        // Edge-snap preview overlay while dragging a window
        snapPreview?.let { SnapPreviewOverlay(it) }

        // Windows on active workspace sorted by always-on-top flag then Z-order
        workspaceWindows
            .filter { !it.minimized }
            .sortedWith(compareBy<AppWindow> { it.keepOnTop }.thenBy { it.z })
            .forEach { window ->
                key(window.id) { WindowFrame(window) }
            }

        // Fluent Desktop Start Menu
        AnimatedVisibility(
            visible = drawerOpen,
            enter = fadeIn(tween(140)) + scaleIn(tween(160), initialScale = 0.96f),
            exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.96f),
        ) {
            StartMenu(
                apps = apps,
                pinnedApps = pinned,
                recentPackages = recentPkgs,
                centered = taskbarCentered,
                onLaunch = {
                    DesktopController.drawerOpen.value = false
                    DesktopController.open(it)
                },
                onAppMenu = { app ->
                    val pkg = app.component.packageName
                    val (cx, cy) = DesktopController.cursor.value
                        ?: (DesktopController.desktopWidth / 2f to DesktopController.desktopHeight / 2f)
                    DesktopController.contextMenu.value = DesktopContextMenu(
                        cx.toInt(), cy.toInt(),
                        listOf(
                            context.getString(R.string.desk_open_app, app.label) to {
                                DesktopController.drawerOpen.value = false
                                DesktopController.open(app)
                            },
                            context.getString(if (repository.isPinned(pkg)) R.string.desk_unpin_taskbar else R.string.desk_pin_taskbar) to
                                { togglePin(pkg, app.label) },
                            desktopMenuItem(pkg, app.label),
                        ),
                    )
                },
                onOpenSettings = {
                    DesktopController.drawerOpen.value = false
                    DesktopController.settingsOpen.value = true
                },
                onExitDesktop = { DesktopController.exitDesktop() },
                onDismiss = { DesktopController.drawerOpen.value = false },
            )
        }

        // Windows 11 Search flyout (Meta + Space or Taskbar Search)
        AnimatedVisibility(
            visible = spotlightOpen,
            enter = fadeIn(tween(150)) + slideInVertically(tween(160)) { it / 10 },
            exit = fadeOut(tween(110)) + slideOutVertically(tween(110)) { it / 12 },
        ) {
            SpotlightOverlay(
                apps = apps,
                windows = windows,
                recentPackages = recentPkgs,
                centered = taskbarCentered,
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
                photoBitmap = photoBitmap,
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

        // Mission Control & Virtual Workspaces overview (Ctrl+Alt+W or Taskbar pill)
        AnimatedVisibility(
            visible = missionControlOpen,
            enter = fadeIn(tween(150)) + scaleIn(tween(160), initialScale = 0.97f),
            exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.97f),
        ) {
            MissionControlOverlay(
                allWindows = windows,
                activeWorkspace = activeWorkspace,
                onSelectWorkspace = { DesktopController.switchWorkspace(it) },
                onFocusWindow = { w ->
                    DesktopController.missionControlOpen.value = false
                    DesktopController.activeWorkspace.value = w.workspace
                    DesktopController.focus(w.id)
                },
                onMoveWindow = { wId, ws -> DesktopController.moveWindowToWorkspace(wId, ws) },
                onCloseWindow = { DesktopController.close(it) },
                onDismiss = { DesktopController.missionControlOpen.value = false },
            )
        }

        val taskbarDp = with(LocalDensity.current) { DesktopController.TASKBAR.toDp() }

        // Fluent Desktop Quick Settings flyout
        AnimatedVisibility(
            visible = quickPanelOpen,
            enter = fadeIn(tween(140)) + scaleIn(tween(150), initialScale = 0.96f),
            exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.96f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = taskbarDp + 10.dp),
        ) {
            QuickSettingsPanel(
                nightLight = nightLight,
                brightness = brightness,
                imeBridgeOpen = imeBridgeOpen,
                windowImeEnabled = windowImeEnabled,
                onToggleNightLight = { DesktopController.toggleNightLight() },
                onBrightnessChange = { DesktopController.setBrightness(it) },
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
                .padding(bottom = taskbarDp + 10.dp),
        ) {
            DesktopImeBridgeBar(
                topWindow = DesktopController.topWindow(),
                onClose = { DesktopController.imeBridgeOpen.value = false },
            )
        }

        // Bottom Fluent Desktop Taskbar
        val gameModeEnabled by dev.kryvanta.olyvexis.game.GameModeController.enabled.collectAsState()
        val taskbarRevealed by DesktopController.taskbarRevealed.collectAsState()
        val hasOpenWindow = workspaceWindows.any { !it.minimized }
        val hasMaximizedWindow = workspaceWindows.any { !it.minimized && it.restoreBounds != null }
        val bottomEdgeSource = remember { MutableInteractionSource() }
        val bottomEdgeHovered by bottomEdgeSource.collectIsHoveredAsState()
        val overlayNeedsTaskbar = drawerOpen || quickPanelOpen || spotlightOpen || settingsOpen ||
            clipboardOpen || missionControlOpen || imeBridgeOpen
        val hideForFullscreen = gameModeEnabled || hasMaximizedWindow
        val taskbarShown = if (hideForFullscreen) {
            (!gameModeEnabled && taskbarRevealed) || overlayNeedsTaskbar || bottomEdgeHovered
        } else {
            !autoHideTaskbar || !hasOpenWindow || overlayNeedsTaskbar || bottomEdgeHovered
        }

        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(if (taskbarShown) taskbarDp else 6.dp)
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
                    windows = workspaceWindows,
                    allWindows = windows,
                    activeWorkspace = activeWorkspace,
                    missionControlOpen = missionControlOpen,
                    centered = taskbarCentered,
                    drawerOpen = drawerOpen,
                    spotlightOpen = spotlightOpen,
                    imeBridgeOpen = imeBridgeOpen,
                    quickPanelOpen = quickPanelOpen,
                    onStart = { DesktopController.toggleOverlay(DesktopController.drawerOpen) },
                    onSearch = { DesktopController.toggleOverlay(DesktopController.spotlightOpen) },
                    onSelectWorkspace = { DesktopController.switchWorkspace(it) },
                    onToggleMissionControl = { DesktopController.toggleOverlay(DesktopController.missionControlOpen) },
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
                                add(context.getString(R.string.desk_win_snap_tl) to { DesktopController.snap(w.id, DesktopController.Snap.TopLeft) })
                                add(context.getString(R.string.desk_win_snap_tr) to { DesktopController.snap(w.id, DesktopController.Snap.TopRight) })
                                add(context.getString(R.string.desk_win_snap_bl) to { DesktopController.snap(w.id, DesktopController.Snap.BottomLeft) })
                                add(context.getString(R.string.desk_win_snap_br) to { DesktopController.snap(w.id, DesktopController.Snap.BottomRight) })
                                add("" to {})
                                for (wsIdx in 0 until DesktopController.WORKSPACE_COUNT) {
                                    if (wsIdx != w.workspace) {
                                        add(context.getString(R.string.desk_move_to_workspace, wsIdx + 1) to {
                                            DesktopController.moveWindowToWorkspace(w.id, wsIdx)
                                        })
                                    }
                                }
                                add("" to {})
                                add(context.getString(R.string.desk_app_dpi_tiny) to { DesktopController.setAppDpiScale(w.id, 0.5f) })
                                add(context.getString(R.string.desk_app_dpi_compact) to { DesktopController.setAppDpiScale(w.id, 0.75f) })
                                add(context.getString(R.string.desk_app_dpi_normal) to { DesktopController.setAppDpiScale(w.id, 1f) })
                                add(context.getString(R.string.desk_app_dpi_large) to { DesktopController.setAppDpiScale(w.id, 1.25f) })
                                val autoMax = DesktopController.appLaunchMaximized(pkg)
                                add(
                                    context.getString(
                                        if (autoMax) R.string.desk_app_auto_max_checked else R.string.desk_app_auto_max,
                                    ) to { DesktopController.toggleAppLaunchMaximized(w.id) },
                                )
                                add(context.getString(R.string.desk_app_reset_profile) to { DesktopController.resetAppProfile(w.id) })
                            } else {
                                add(context.getString(R.string.desk_open_app, app.label) to { DesktopController.open(app) })
                            }
                            add(context.getString(if (pinnedNow) R.string.desk_unpin_taskbar else R.string.desk_pin_taskbar) to { togglePin(pkg, app.label) })
                            add(desktopMenuItem(pkg, app.label))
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
            visible = switcherActive && windows.isNotEmpty(),
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            WindowSwitcher(windows = windows, topId = DesktopController.topWindow()?.id)
        }

        menu?.let { m ->
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                detectTapGestures { DesktopController.contextMenu.value = null }
            })
            DesktopMenu(m.x, m.y, m.items)
        }

        // Transient toast banner
        AnimatedVisibility(
            visible = toast != null && !lockOpen,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp),
        ) {
            toast?.let { msg ->
                Box(
                    Modifier
                        .widthIn(max = 420.dp)
                        .shadow(14.dp, RoundedCornerShape(8.dp))
                        .clip(RoundedCornerShape(8.dp))
                        .background(DesktopTheme.panelGlass)
                        .border(1.dp, DesktopTheme.borderLight, RoundedCornerShape(8.dp))
                        .clickable(enabled = DesktopController.toastAction != null) { DesktopController.clickToast() }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                ) {
                    Text(
                        msg,
                        color = DesktopTheme.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Rich desktop app notification card
        AnimatedVisibility(
            visible = desktopNotification != null && !lockOpen,
            enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { -it / 3 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 3 },
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 16.dp),
        ) {
            desktopNotification?.let { item ->
                DesktopNotificationCard(
                    item = item,
                    onOpen = { DesktopController.openNotification() },
                    onDismiss = { DesktopController.dismissNotification() },
                )
            }
        }

        if (lockOpen) {
            DesktopLockOverlay(
                photoBitmap = photoBitmap,
                onUnlock = { DesktopController.lockOpen.value = false },
            )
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

        CursorOverlay()
    }
}

@Composable
private fun DesktopNotificationCard(
    item: DesktopNotification,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cardSource = remember { MutableInteractionSource() }
    val cardHovered by cardSource.collectIsHoveredAsState()
    val closeSource = remember { MutableInteractionSource() }
    val closeHovered by closeSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    val showTitle = item.title.isNotBlank() &&
        (!item.title.equals(item.appLabel, ignoreCase = true) || item.text.isBlank())

    Row(
        Modifier
            .widthIn(min = 280.dp, max = 356.dp)
            .shadow(20.dp, shape)
            .clip(shape)
            .background(if (cardHovered) DesktopTheme.card else DesktopTheme.panelGlass)
            .border(
                1.dp,
                if (cardHovered) DesktopTheme.borderActive else DesktopTheme.borderLight,
                shape,
            )
            .hoverable(cardSource)
            .clickable(enabled = item.app != null, onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (item.app != null) {
            AppIcon(item.app, size = 40.dp, modifier = Modifier.padding(top = 2.dp))
        } else {
            val initial = item.appLabel.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "!"
            Box(
                Modifier
                    .padding(top = 2.dp)
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(DesktopTheme.accent.copy(alpha = 0.2f))
                    .border(1.dp, DesktopTheme.accent.copy(alpha = 0.4f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(initial, color = DesktopTheme.accentBright, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }

        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    item.appLabel,
                    color = DesktopTheme.accentBright,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (item.timeLabel.isNotBlank()) {
                    Text(
                        item.timeLabel,
                        color = DesktopTheme.textDim,
                        fontSize = 11.sp,
                    )
                }
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (closeHovered) Color(0x28FFFFFF) else Color.Transparent)
                        .hoverable(closeSource)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        DeskIcons.Close,
                        contentDescription = stringResource(R.string.desk_notification_dismiss),
                        tint = if (closeHovered) DesktopTheme.text else DesktopTheme.textDim,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            if (showTitle) {
                Text(
                    item.title,
                    color = DesktopTheme.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.text.isNotBlank()) {
                Text(
                    item.text,
                    color = Color(0xFFD2D7E3),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SnapPreviewOverlay(snap: DesktopController.Snap) {
    val density = LocalDensity.current
    val w = DesktopController.desktopWidth
    val h = DesktopController.workAreaHeight
    val halfW = w / 2
    val wideW = w * 3 / 5
    val halfH = h / 2
    val (xPx, yPx, widthPx, heightPx) = when (snap) {
        DesktopController.Snap.Left -> listOf(8, 8, halfW - 12, h - 16)
        DesktopController.Snap.Right -> listOf(halfW + 4, 8, w - halfW - 12, h - 16)
        DesktopController.Snap.LeftWide -> listOf(8, 8, wideW - 12, h - 16)
        DesktopController.Snap.RightNarrow -> listOf(wideW + 4, 8, w - wideW - 12, h - 16)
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
            .clip(RoundedCornerShape(10.dp))
            .background(DesktopTheme.accent.copy(alpha = 0.16f))
            .border(1.5.dp, DesktopTheme.accent.copy(alpha = 0.68f), RoundedCornerShape(10.dp)),
    )
}

@Composable
private fun CursorOverlay() {
    val cursor by DesktopController.cursor.collectAsState()
    cursor?.let { (cx, cy) -> MouseCursor(cx, cy) }
}

@Composable
private fun MouseCursor(x: Float, y: Float) {
    val path = remember { Path() }
    Canvas(
        Modifier
            .graphicsLayer {
                translationX = x
                translationY = y
            }
            .size(18.dp, 24.dp),
    ) {
        path.reset()
        path.moveTo(0f, 0f)
        path.lineTo(0f, size.height * 0.85f)
        path.lineTo(size.width * 0.28f, size.height * 0.64f)
        path.lineTo(size.width * 0.48f, size.height)
        path.lineTo(size.width * 0.62f, size.height * 0.94f)
        path.lineTo(size.width * 0.44f, size.height * 0.6f)
        path.lineTo(size.width * 0.8f, size.height * 0.6f)
        path.close()
        drawPath(path, Color.White)
        drawPath(path, Color.Black, style = Stroke(1.1.dp.toPx()))
    }
}

@Composable
private fun DesktopMenu(x: Int, y: Int, items: List<Pair<String, () -> Unit>>) {
    val density = LocalDensity.current
    val menuW = with(density) { 244.dp.roundToPx() }
    val contentHeightDp = items.sumOf { if (it.first.isEmpty()) 9L else 32L }.toInt() + 12
    val menuH = with(density) { contentHeightDp.dp.roundToPx() }
    val maxX = (DesktopController.desktopWidth - menuW - 8).coerceAtLeast(0)
    val maxY = (DesktopController.desktopHeight - DesktopController.TASKBAR - menuH - 8).coerceAtLeast(0)
    Column(
        Modifier
            .offset { IntOffset(x.coerceIn(0, maxX), y.coerceIn(0, maxY)) }
            .width(244.dp.coerceAtMost(with(density) { DesktopController.desktopWidth.toDp() }))
            .shadow(18.dp, RoundedCornerShape(DesktopTheme.panelRadius))
            .clip(RoundedCornerShape(DesktopTheme.panelRadius))
            .background(DesktopTheme.panelBrush)
            .border(1.dp, DesktopTheme.specularBorder, RoundedCornerShape(DesktopTheme.panelRadius))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent()
                }
            }
            .padding(5.dp),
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
                    Box(Modifier.height(30.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                        Text(label, color = DesktopTheme.text, fontSize = 12.5.sp)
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
            .clip(RoundedCornerShape(4.dp))
            .background(if (hovered) Color(0x1CFFFFFF) else Color.Transparent)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
    ) { content() }
}

internal fun Modifier.onSecondaryClick(
    key: Any? = Unit,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
): Modifier = composed {
    val currentPrimary by rememberUpdatedState(onPrimary)
    val currentSecondary by rememberUpdatedState(onSecondary)
    pointerInput(key) {
        var pressedSecondary = false
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                if (e.type == PointerEventType.Press) pressedSecondary = e.buttons.isSecondaryPressed
                if (e.type == PointerEventType.Release && e.changes.any { it.previousPressed }) {
                    if (pressedSecondary) currentSecondary() else currentPrimary()
                }
            }
        }
    }
}

@Composable
internal fun AppIcon(app: LaunchableApp, size: Dp, modifier: Modifier = Modifier) {
    val bmp = rememberAppIcon(app)
    if (bmp != null) {
        Image(
            bmp,
            contentDescription = app.label,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.2f)),
        )
    } else {
        Box(
            modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.2f))
                .background(Color(0x28FFFFFF)),
        )
    }
}

@Composable
private fun DesktopShortcuts(
    apps: List<LaunchableApp>,
    iconSizeIndex: Int,
    onOpen: (LaunchableApp) -> Unit,
    onContextMenu: (LaunchableApp, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconDp = when (iconSizeIndex) {
        0 -> 36.dp
        2 -> 52.dp
        else -> 44.dp
    }
    val cellWidth = when (iconSizeIndex) {
        0 -> 78.dp
        2 -> 98.dp
        else -> 86.dp
    }
    val rowStep = when (iconSizeIndex) {
        0 -> 86
        2 -> 106
        else -> 94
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
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (hovered) Color(0x26FFFFFF) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (hovered) Color(0x33FFFFFF) else Color.Transparent,
                                    RoundedCornerShape(6.dp),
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
                            AppIcon(app, iconDp, Modifier.shadow(6.dp, RoundedCornerShape(9.dp)))
                            Spacer(Modifier.height(6.dp))
                            Text(
                                app.label,
                                color = DesktopTheme.text,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                textAlign = TextAlign.Center,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(shadow = Shadow(Color(0xF0000000), Offset(0f, 1.5f), 6f)),
                                modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// Kryvanta Desktop Taskbar v1.0 with Virtual Workspaces & Mission Control
@Composable
private fun Taskbar(
    pinned: List<LaunchableApp>,
    windows: List<AppWindow>,
    allWindows: List<AppWindow>,
    activeWorkspace: Int,
    missionControlOpen: Boolean,
    centered: Boolean,
    drawerOpen: Boolean,
    spotlightOpen: Boolean,
    imeBridgeOpen: Boolean,
    quickPanelOpen: Boolean,
    onStart: () -> Unit,
    onSearch: () -> Unit,
    onSelectWorkspace: (Int) -> Unit,
    onToggleMissionControl: () -> Unit,
    onShowDesktop: () -> Unit,
    onToggleImeBridge: () -> Unit,
    onToggleQuickPanel: () -> Unit,
    onItemContextMenu: (LaunchableApp, AppWindow?, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val top = DesktopController.topWindow()
    val pinnedPackages = remember(pinned) { pinned.mapTo(HashSet()) { it.component.packageName } }
    val running = remember(windows, pinnedPackages) {
        windows.map { it.app }.distinctBy { it.component.packageName }
            .filterNot { it.component.packageName in pinnedPackages }
    }
    val windowsByPkg = remember(windows) { windows.groupBy { it.app.component.packageName } }

    Column(
        modifier
            .fillMaxWidth()
            .height(with(density) { DesktopController.TASKBAR.toDp() })
            .background(DesktopTheme.taskbarBrush),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color(0xFF2D2D32)),
        )
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
        ) {
            // Reserve 256dp per side when centered so centered icons never overlap the right system tray.
            val useCenter = centered && maxWidth >= 760.dp
            val stripMaxWidth = if (useCenter) (maxWidth - 512.dp).coerceAtLeast(240.dp) else (maxWidth - 256.dp).coerceAtLeast(240.dp)
            Row(
                Modifier
                    .align(if (useCenter) Alignment.Center else Alignment.CenterStart)
                    .padding(start = if (useCenter) 0.dp else 4.dp)
                    .widthIn(max = stripMaxWidth)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                TaskbarButtonTile(
                    active = drawerOpen,
                    contentDescription = stringResource(R.string.desk_start),
                    onClick = onStart,
                ) {
                    Canvas(Modifier.size(24.dp)) { drawOlyvexisStartGlyph() }
                }

                TaskbarSearchPill(
                    active = spotlightOpen,
                    onClick = onSearch,
                )

                // Virtual Workspaces (1-4) + Mission Control trigger
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1B1E27))
                        .border(1.dp, DesktopTheme.borderLight, RoundedCornerShape(8.dp))
                        .padding(horizontal = 3.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    for (ws in 0 until DesktopController.WORKSPACE_COUNT) {
                        val isCurrent = ws == activeWorkspace
                        val count = allWindows.count { it.workspace == ws }
                        Box(
                            Modifier
                                .height(28.dp)
                                .widthIn(min = 26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isCurrent) DesktopTheme.accent else Color.Transparent)
                                .clickable { onSelectWorkspace(ws) }
                                .padding(horizontal = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = "${ws + 1}",
                                    color = if (isCurrent) Color.White else DesktopTheme.textDim,
                                    fontSize = 11.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                )
                                if (count > 0) {
                                    Box(
                                        Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(if (isCurrent) Color.White else DesktopTheme.accentBright),
                                    )
                                }
                            }
                        }
                    }
                    Box(
                        Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (missionControlOpen) Color(0x330A84FF) else Color.Transparent)
                            .clickable { onToggleMissionControl() }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "MC",
                            color = if (missionControlOpen) DesktopTheme.accentBright else DesktopTheme.textDim,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                (pinned + running).forEach { app ->
                    val appWindows = windowsByPkg[app.component.packageName].orEmpty()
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
                        onRightClick = { gx, gy -> onItemContextMenu(app, w, gx, gy) },
                    )
                }
            }

            // Right system tray
            Row(
                Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val hasFocused = top != null
                if (hasFocused) {
                    TraySmallButton(
                        active = false,
                        enabled = true,
                        onClick = { top?.let { DesktopController.sendBack(it.id) } },
                    ) {
                        Icon(
                            DeskIcons.ArrowBack,
                            contentDescription = stringResource(R.string.desk_back),
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                TraySmallButton(
                    active = imeBridgeOpen,
                    enabled = true,
                    onClick = onToggleImeBridge,
                ) {
                    Icon(
                        DeskIcons.Keyboard,
                        contentDescription = stringResource(R.string.desk_ime_bridge),
                        tint = if (imeBridgeOpen) DesktopTheme.accent else Color.White,
                        modifier = Modifier.size(15.dp),
                    )
                }

                QuickTrayPill(
                    active = quickPanelOpen,
                    onClick = onToggleQuickPanel,
                )

                ClockTrayPill()

                // Far-right Show Desktop edge strip
                val showDeskSource = remember { MutableInteractionSource() }
                val showDeskHovered by showDeskSource.collectIsHoveredAsState()
                Row(
                    Modifier
                        .height(36.dp)
                        .width(10.dp)
                        .clickable(
                            interactionSource = showDeskSource,
                            indication = null,
                            onClickLabel = stringResource(R.string.desk_quick_show_desktop),
                            onClick = onShowDesktop,
                        )
                        .hoverable(showDeskSource),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(if (showDeskHovered) Color(0x88FFFFFF) else Color(0x40FFFFFF)),
                    )
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun TaskbarButtonTile(
    active: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    active -> Color(0x28FFFFFF)
                    hovered -> Color(0x16FFFFFF)
                    else -> Color.Transparent
                },
            )
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun TaskbarSearchPill(
    active: Boolean,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .width(164.dp)
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(
                when {
                    active -> Color(0xFF333338)
                    hovered -> Color(0xFF333338)
                    else -> Color(0xFF28282C)
                },
            )
            .border(1.dp, Color(0xFF3A3A40), RoundedCornerShape(17.dp))
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(DeskIcons.Search, contentDescription = null, tint = Color(0xFF7DD3FC), modifier = Modifier.size(15.dp))
        Text(
            stringResource(R.string.desk_settings_search),
            color = Color(0xCCFFFFFF),
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
            .width(44.dp)
            .height(40.dp)
            .onGloballyPositioned { coordinates ->
                val position = coordinates.positionInRoot()
                menuPosition = IntOffset(position.x.toInt(), position.y.toInt())
            }
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    focused -> Color(0x22FFFFFF)
                    hovered -> Color(0x16FFFFFF)
                    else -> Color.Transparent
                },
            )
            .border(1.dp, if (focused) Color(0x20FFFFFF) else Color.Transparent, RoundedCornerShape(8.dp))
            .hoverable(source)
            .onSecondaryClick(
                key = app.component,
                onPrimary = onClick,
                onSecondary = { onRightClick(menuPosition.x, menuPosition.y) },
            ),
    ) {
        AppIcon(
            app,
            28.dp,
            Modifier
                .align(Alignment.Center)
                .shadow(4.dp, RoundedCornerShape(7.dp))
                .alpha(if (minimized) 0.55f else 1f),
        )
        if (running) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
                    .width(if (focused) 16.dp else 6.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (focused) DesktopTheme.accent else Color(0x9EFFFFFF)),
            )
        }
    }
}

@Composable
private fun TraySmallButton(
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier
            .size(width = 30.dp, height = 36.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    active -> Color(0x24FFFFFF)
                    enabled && hovered -> Color(0x14FFFFFF)
                    else -> Color.Transparent
                },
            )
            .hoverable(source)
            .clickable(enabled = enabled, interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun QuickTrayPill(active: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    var battery by remember { mutableStateOf(readBattery(context)) }
    var wifi by remember { mutableStateOf(hasWifi(context)) }
    var muted by remember { mutableStateOf(DesktopController.readMediaVolume(context) <= 0.01f) }
    LaunchedEffect(Unit) {
        while (true) {
            battery = readBattery(context)
            wifi = hasWifi(context)
            muted = DesktopController.readMediaVolume(context) <= 0.01f
            delay(5_000)
        }
    }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    active -> Color(0x26FFFFFF)
                    hovered -> Color(0x16FFFFFF)
                    else -> Color.Transparent
                },
            )
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(Modifier.size(14.dp)) {
            drawWifiGlyph(if (wifi) DesktopTheme.text else DesktopTheme.textDim.copy(alpha = 0.4f))
        }
        Icon(
            if (muted) DeskIcons.VolumeMute else DeskIcons.VolumeHigh,
            contentDescription = null,
            tint = DesktopTheme.text,
            modifier = Modifier.size(14.dp),
        )
        Canvas(Modifier.size(width = 18.dp, height = 10.dp)) {
            drawBatteryGlyph(DesktopTheme.text, battery.first / 100f, battery.second)
        }
    }
}

@Composable
private fun ClockTrayPill() {
    val now = rememberClockDate()
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dateFmt = remember { SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()) }
    Column(
        Modifier
            .height(36.dp)
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(timeFmt.format(now), color = DesktopTheme.text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, lineHeight = 14.sp)
        Text(dateFmt.format(now), color = Color(0xFF9CA8BC), fontSize = 10.5.sp, lineHeight = 12.sp)
    }
}

// Fluent Desktop Quick Settings Flyout
@Composable
private fun QuickSettingsPanel(
    nightLight: Boolean,
    brightness: Float,
    imeBridgeOpen: Boolean,
    windowImeEnabled: Boolean,
    onToggleNightLight: () -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onOpenDesktopSettings: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
) {
    val context = LocalContext.current
    val autoHide by DesktopController.autoHideTaskbar.collectAsState()
    val doNotDisturb by DesktopController.doNotDisturb.collectAsState()
    val recording by ScreenCapture.recording.collectAsState()
    var battery by remember { mutableStateOf(readBattery(context)) }
    var quickPage by remember { mutableIntStateOf(0) }
    var volume by remember { mutableFloatStateOf(DesktopController.readMediaVolume(context)) }
    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            volume = DesktopController.readMediaVolume(context)
            if (tick % 10 == 0) battery = readBattery(context)
            tick++
            delay(1_500)
        }
    }

    Column(
        Modifier
            .widthIn(max = 412.dp)
            .fillMaxWidth()
            .shadow(28.dp, RoundedCornerShape(DesktopTheme.panelRadius))
            .clip(RoundedCornerShape(DesktopTheme.panelRadius))
            .background(DesktopTheme.panelBrush)
            .border(
                1.dp,
                DesktopTheme.specularBorder,
                RoundedCornerShape(DesktopTheme.panelRadius),
            )
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        // Upper 3x2 Tiles + Vertical Page Dots Indicator
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 10.dp, top = 20.dp, bottom = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (quickPage == 0) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        QuickTile(
                            icon = DeskIcons.NightLight,
                            label = stringResource(R.string.desk_quick_night),
                            active = nightLight,
                            onClick = onToggleNightLight,
                            modifier = Modifier.weight(1f),
                        )
                        QuickTile(
                            icon = DeskIcons.Monitor,
                            label = stringResource(R.string.desk_quick_autohide),
                            active = autoHide,
                            onClick = { DesktopController.toggleAutoHideTaskbar() },
                            modifier = Modifier.weight(1f),
                        )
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
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        QuickTile(
                            icon = DeskIcons.Camera,
                            label = stringResource(R.string.capture_screenshot),
                            active = false,
                            onClick = {
                                DesktopController.quickPanelOpen.value = false
                                ScreenCapture.screenshot()
                            },
                            modifier = Modifier.weight(1f),
                        )
                        QuickTile(
                            icon = if (recording) DeskIcons.Stop else DeskIcons.Record,
                            label = stringResource(if (recording) R.string.capture_stop_recording else R.string.capture_record),
                            active = recording,
                            onClick = {
                                DesktopController.quickPanelOpen.value = false
                                ScreenCapture.toggleRecording()
                            },
                            modifier = Modifier.weight(1f),
                        )
                        QuickTile(
                            icon = DeskIcons.Clipboard,
                            label = stringResource(R.string.desk_clipboard_title),
                            active = false,
                            onClick = {
                                DesktopController.quickPanelOpen.value = false
                                DesktopController.clipboardOpen.value = true
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        QuickTile(
                            icon = DeskIcons.Keyboard,
                            label = stringResource(R.string.desk_window_ime),
                            active = windowImeEnabled,
                            onClick = { DesktopController.setWindowImeEnabled(!windowImeEnabled) },
                            modifier = Modifier.weight(1f),
                        )
                        QuickTile(
                            icon = DeskIcons.DoNotDisturb,
                            label = stringResource(R.string.desk_quick_dnd),
                            active = doNotDisturb,
                            onClick = { DesktopController.toggleDoNotDisturb() },
                            modifier = Modifier.weight(1f),
                        )
                        QuickTile(
                            icon = DeskIcons.Minimize,
                            label = stringResource(R.string.desk_quick_show_desktop),
                            active = false,
                            onClick = { DesktopController.minimizeAll() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        QuickTile(
                            icon = DeskIcons.Settings,
                            label = stringResource(R.string.desk_quick_settings),
                            active = false,
                            onClick = onOpenDesktopSettings,
                            modifier = Modifier.weight(1f),
                        )
                        QuickTile(
                            icon = DeskIcons.Settings,
                            label = stringResource(R.string.desk_quick_android_settings),
                            active = false,
                            onClick = onOpenAndroidSettings,
                            modifier = Modifier.weight(1f),
                        )
                        QuickTile(
                            icon = DeskIcons.Keys,
                            label = stringResource(R.string.desk_menu_shortcuts),
                            active = false,
                            onClick = {
                                DesktopController.quickPanelOpen.value = false
                                DesktopController.shortcutsOpen.value = true
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Spacer(Modifier.width(4.dp))

            // Right-edge vertical 2-page dots + chevron (Quick Settings pager)
            val pagerSource = remember { MutableInteractionSource() }
            val pagerHovered by pagerSource.collectIsHoveredAsState()
            Column(
                Modifier
                    .width(24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (pagerHovered) Color(0x14FFFFFF) else Color.Transparent)
                    .hoverable(pagerSource)
                    .clickable(interactionSource = pagerSource, indication = null) { quickPage = if (quickPage == 0) 1 else 0 }
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(if (quickPage == 0) 6.dp else 4.dp)
                        .clip(CircleShape)
                        .background(if (quickPage == 0) DesktopTheme.text else DesktopTheme.textDim.copy(alpha = 0.5f)),
                )
                Box(
                    Modifier
                        .size(if (quickPage == 1) 6.dp else 4.dp)
                        .clip(CircleShape)
                        .background(if (quickPage == 1) DesktopTheme.text else DesktopTheme.textDim.copy(alpha = 0.5f)),
                )
                Icon(
                    DeskIcons.ChevronDown,
                    contentDescription = null,
                    tint = DesktopTheme.textDim,
                    modifier = Modifier
                        .size(11.dp)
                        .graphicsLayer { rotationZ = if (quickPage == 1) 180f else 0f },
                )
            }
        }

        // Full-width divider above sliders
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF303030)))

        // Brightness & Volume sliders in solid dark tray
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFF1F1F1F))
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(DeskIcons.Brightness, contentDescription = null, tint = DesktopTheme.text, modifier = Modifier.size(18.dp))
                FluentSlider(
                    value = brightness,
                    onValueChange = onBrightnessChange,
                    modifier = Modifier.weight(1f),
                    valueRange = 0.35f..1f,
                )
                Spacer(Modifier.width(14.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    if (volume <= 0.01f) DeskIcons.VolumeMute else DeskIcons.VolumeHigh,
                    contentDescription = stringResource(R.string.desk_quick_volume),
                    tint = DesktopTheme.text,
                    modifier = Modifier
                        .size(18.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { volume = DesktopController.toggleMute(context) },
                )
                FluentSlider(
                    value = volume,
                    onValueChange = {
                        volume = it
                        DesktopController.setMediaVolume(context, it)
                    },
                    modifier = Modifier.weight(1f),
                    valueRange = 0f..1f,
                )
                Icon(
                    DeskIcons.ChevronRight,
                    contentDescription = stringResource(R.string.desk_quick_android_settings),
                    tint = DesktopTheme.textDim,
                    modifier = Modifier
                        .size(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { onOpenAndroidSettings() },
                )
            }
        }

        // Bottom Fluent footer bar
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF303030)))
        Row(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(DesktopTheme.panelFooter)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(width = 18.dp, height = 10.dp)) {
                drawBatteryGlyph(DesktopTheme.text, battery.first / 100f, battery.second)
            }
            Spacer(Modifier.width(6.dp))
            Text("${battery.first}%", color = DesktopTheme.text, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            FooterIconButton(icon = DeskIcons.Settings, label = stringResource(R.string.desk_quick_settings), onClick = onOpenDesktopSettings)
        }
    }
}

@Composable
internal fun FluentSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
) {
    val currentOnChange by rememberUpdatedState(onValueChange)
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val density = LocalDensity.current
    val thumbSizePx = with(density) { 20.dp.toPx() }

    fun valueAt(xPx: Float): Float {
        val usable = (trackWidthPx - thumbSizePx).coerceAtLeast(1f)
        val f = ((xPx - thumbSizePx / 2f) / usable).coerceIn(0f, 1f)
        return valueRange.start + f * span
    }

    Box(
        modifier
            .height(24.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(valueRange) {
                detectTapGestures { pos -> currentOnChange(valueAt(pos.x)) }
            }
            .pointerInput(valueRange) {
                detectHorizontalDragGestures(
                    onDragStart = { pos -> currentOnChange(valueAt(pos.x)) },
                ) { change, _ ->
                    change.consume()
                    currentOnChange(valueAt(change.position.x))
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // Track (4dp rounded pill)
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF555555)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(DesktopTheme.accent),
            )
        }

        // Thumb (20dp flat dark circle with crisp rim + 10dp accent core)
        val offsetPx = ((trackWidthPx - thumbSizePx).coerceAtLeast(0f) * fraction).toInt()
        Box(
            Modifier
                .offset { IntOffset(offsetPx, 0) }
                .size(20.dp)
                .clip(CircleShape)
                .background(Color(0xFF3A3A3A))
                .border(1.dp, Color(0xFF4A4A4A), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(DesktopTheme.accent),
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
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(
                    when {
                        active -> DesktopTheme.accent
                        hovered -> DesktopTheme.cardHover
                        else -> DesktopTheme.card
                    },
                )
                .border(1.dp, if (active) DesktopTheme.accent else Color(0xFF383838), RoundedCornerShape(4.dp))
                .hoverable(source)
                .clickable(interactionSource = source, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (active) DesktopTheme.onAccent else DesktopTheme.text,
                modifier = Modifier.size(18.dp),
            )
        }
        Box(
            Modifier.fillMaxWidth().height(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                color = DesktopTheme.text,
                fontSize = 11.5.sp,
                lineHeight = 13.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun FooterIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (hovered) Color(0x1EFFFFFF) else Color.Transparent)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = DesktopTheme.text, modifier = Modifier.size(15.dp))
    }
}

// Alt+Tab Switcher
@Composable
private fun WindowSwitcher(windows: List<AppWindow>, topId: Int?) {
    Row(
        Modifier
            .shadow(24.dp, RoundedCornerShape(DesktopTheme.panelRadius))
            .clip(RoundedCornerShape(DesktopTheme.panelRadius))
            .background(DesktopTheme.panelBrush)
            .border(1.dp, DesktopTheme.specularBorder, RoundedCornerShape(DesktopTheme.panelRadius))
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        windows.sortedByDescending { it.z }.take(7).forEach { w ->
            val selected = w.id == topId
            Column(
                Modifier
                    .width(114.dp)
                    .clip(RoundedCornerShape(DesktopTheme.cardRadius))
                    .background(if (selected) DesktopTheme.accent.copy(alpha = 0.18f) else Color.Transparent)
                    .border(1.5.dp, if (selected) DesktopTheme.accent else Color.Transparent, RoundedCornerShape(DesktopTheme.cardRadius))
                    .padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppIcon(w.app, 44.dp)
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

private fun hasWifi(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val active = cm.activeNetwork ?: return false
    return cm.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
}

// Shared pill search bar used by StartMenu and SpotlightOverlay.
@Composable
internal fun FlyoutSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    focusRequester: FocusRequester,
    onSubmit: () -> Unit,
    onPreviewKeyEvent: (ComposeKeyEvent) -> Boolean,
    onClear: () -> Unit,
    fontSize: TextUnit = 13.sp,
    bottomPadding: Dp = 10.dp,
) {
    Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = bottomPadding)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF1C1C1C))
                .border(
                    1.dp,
                    if (query.isNotEmpty()) DesktopTheme.accent else Color(0xFF383838),
                    RoundedCornerShape(20.dp),
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(DeskIcons.Search, contentDescription = null, tint = DesktopTheme.accent, modifier = Modifier.size(16.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(placeholder, color = DesktopTheme.textDim, fontSize = fontSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = DesktopTheme.text, fontSize = fontSize),
                    cursorBrush = SolidColor(DesktopTheme.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent(onPreviewKeyEvent),
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClear),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(DeskIcons.Close, contentDescription = stringResource(R.string.desk_close), tint = DesktopTheme.textDim, modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}

// Fluent Desktop Start Menu (unified scrollable layout)
@Composable
private fun StartMenu(
    apps: List<LaunchableApp>,
    pinnedApps: List<LaunchableApp>,
    recentPackages: List<String>,
    centered: Boolean,
    onLaunch: (LaunchableApp) -> Unit,
    onAppMenu: (LaunchableApp) -> Unit,
    onOpenSettings: () -> Unit,
    onExitDesktop: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var allAsGrid by remember { mutableStateOf(false) }

    val pinnedPkgSet = remember(pinnedApps) { pinnedApps.mapTo(HashSet()) { it.component.packageName } }
    val sortedApps = remember(apps) { apps.sortedBy { foldAccents(it.label) } }
    val recentApps = remember(apps, recentPackages) {
        val byPkg = apps.associateBy { it.component.packageName }
        recentPackages.mapNotNull { byPkg[it] }.take(6)
    }
    val hasRecent = recentApps.isNotEmpty()
    val recommendedApps = remember(recentApps, sortedApps) {
        recentApps.ifEmpty { sortedApps.take(3) }
    }
    val recommendedRows = remember(recommendedApps) { recommendedApps.chunked(3) }
    val filteredApps = remember(sortedApps, query) {
        val q = foldAccents(query.trim())
        if (q.isEmpty()) sortedApps else sortedApps.filter { foldAccents(it.label).contains(q) }
    }
    val groupedAll = remember(sortedApps) {
        sortedApps.groupBy {
            val ch = foldAccents(it.label).firstOrNull()?.uppercaseChar() ?: '#'
            if (ch in 'A'..'Z') ch.toString() else "#"
        }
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
        if (hasPhysicalKeyboard()) softKeyboard?.hide()
    }

    val density = LocalDensity.current
    val taskbar = with(density) { DesktopController.TASKBAR.toDp() }
    val maxHeight = with(density) { (DesktopController.desktopHeight - DesktopController.TASKBAR).toDp() } - 24.dp

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(bottom = taskbar)
            .pointerInput(Unit) { detectTapGestures { hideAndDismiss() } },
    ) {
        val panelW = DesktopTheme.flyoutWidth.coerceAtMost((maxWidth - 32.dp).coerceAtLeast(320.dp))
        val panelH = DesktopTheme.flyoutHeight.coerceAtMost(maxHeight.coerceAtLeast(280.dp))
        val gridCols = if (panelW >= 600.dp) 6 else 4
        val pinnedGrid = remember(pinnedApps, sortedApps, gridCols) {
            (pinnedApps + sortedApps).distinctBy { it.component.packageName }.take(gridCols * 2)
        }
        val pinnedRows = remember(pinnedGrid, gridCols) { pinnedGrid.chunked(gridCols) }
        val sortedRows = remember(sortedApps, gridCols) { sortedApps.chunked(gridCols) }

        Column(
            Modifier
                .align(if (centered) Alignment.BottomCenter else Alignment.BottomStart)
                .padding(start = if (centered) 0.dp else 12.dp, bottom = 12.dp)
                .width(panelW)
                .height(panelH)
                .shadow(24.dp, RoundedCornerShape(DesktopTheme.panelRadius))
                .clip(RoundedCornerShape(DesktopTheme.panelRadius))
                .background(DesktopTheme.panelBrush)
                .border(
                    1.dp,
                    DesktopTheme.specularBorder,
                    RoundedCornerShape(DesktopTheme.panelRadius),
                )
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            // Pill Search Bar
            FlyoutSearchBar(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(R.string.desk_start_search_hint),
                focusRequester = focus,
                onSubmit = { filteredApps.firstOrNull()?.let(hideAndLaunch) },
                onPreviewKeyEvent = { e ->
                    when {
                        e.type == KeyEventType.KeyDown && e.key == Key.Enter -> {
                            filteredApps.firstOrNull()?.let(hideAndLaunch); true
                        }
                        e.type == KeyEventType.KeyDown && e.key == Key.Escape -> {
                            hideAndDismiss(); true
                        }
                        else -> false
                    }
                },
                onClear = { query = "" },
                bottomPadding = 10.dp,
            )

            // Unified Scrollable Body: Pinned -> Recommended -> All (List / Grid)
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (query.isNotBlank()) {
                    if (filteredApps.isEmpty()) {
                        item(key = "no_match") {
                            Text(
                                stringResource(R.string.desk_no_app_match, query),
                                color = DesktopTheme.textDim,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        }
                    } else {
                        items(filteredApps, key = { "srch:" + it.component.flattenToString() }) { app ->
                            StartListRow(
                                app = app,
                                pinned = app.component.packageName in pinnedPkgSet,
                                onLaunch = hideAndLaunch,
                                onAppMenu = onAppMenu,
                            )
                        }
                    }
                } else {
                    // Pinned Section
                    item(key = "hdr_pinned") {
                        Text(
                            stringResource(R.string.desk_start_pinned),
                            color = DesktopTheme.text,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
                        )
                    }
                    items(pinnedRows, key = { row -> "pin:" + row.first().component.flattenToString() }) { rowApps ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            rowApps.forEach { app ->
                                StartGridTile(
                                    app = app,
                                    pinned = app.component.packageName in pinnedPkgSet,
                                    onLaunch = hideAndLaunch,
                                    onAppMenu = onAppMenu,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(gridCols - rowApps.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }

                    // Recommended Section
                    if (recommendedApps.isNotEmpty()) {
                        item(key = "hdr_rec") {
                            Text(
                                stringResource(R.string.desk_start_recommended),
                                color = DesktopTheme.text,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                            )
                        }
                        items(recommendedRows, key = { row -> "rec:" + row.first().component.flattenToString() }) { rowApps ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                rowApps.forEach { app ->
                                    StartRecommendedRow(
                                        app = app,
                                        subtitleRes = if (hasRecent) R.string.desk_recent else R.string.desk_recommended_suggested,
                                        onClick = { hideAndLaunch(app) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(3 - rowApps.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }

                    // All Section Header with View: List / Grid Toggle
                    item(key = "hdr_all") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 14.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.desk_start_all),
                                color = DesktopTheme.text,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            StartHeaderPill(
                                label = stringResource(if (allAsGrid) R.string.desk_start_view_grid else R.string.desk_start_view_list),
                                trailing = DeskIcons.ChevronDown,
                                onClick = { allAsGrid = !allAsGrid },
                            )
                        }
                    }

                    if (!allAsGrid) {
                        groupedAll.forEach { (letter, list) ->
                            item(key = "let:$letter") {
                                Text(
                                    letter,
                                    color = Color(0xFF7DD3FC),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(start = 10.dp, top = 10.dp, bottom = 3.dp),
                                )
                            }
                            items(list, key = { "all:" + it.component.flattenToString() }) { app ->
                                StartListRow(
                                    app = app,
                                    pinned = app.component.packageName in pinnedPkgSet,
                                    onLaunch = hideAndLaunch,
                                    onAppMenu = onAppMenu,
                                )
                            }
                        }
                    } else {
                        items(sortedRows, key = { row -> "grid:" + row.first().component.flattenToString() }) { rowApps ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                rowApps.forEach { app ->
                                    StartGridTile(
                                        app = app,
                                        pinned = app.component.packageName in pinnedPkgSet,
                                        onLaunch = hideAndLaunch,
                                        onAppMenu = onAppMenu,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(gridCols - rowApps.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                item(key = "bottom_pad") { Spacer(Modifier.height(10.dp)) }
            }

            // Start Menu Footer (Profile on left; Settings / Lock / Exit on right)
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF303030)))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .background(DesktopTheme.panelFooter)
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF333333))
                            .border(1.dp, Color(0xFF444444), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("O", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("Olyvexis", color = DesktopTheme.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.desk_settings_desktop_mode),
                        color = DesktopTheme.textDim,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Normal,
                    )
                }
                Spacer(Modifier.weight(1f))
                FooterIconButton(icon = DeskIcons.Settings, label = stringResource(R.string.desk_quick_settings), onClick = onOpenSettings)
                Spacer(Modifier.width(6.dp))
                FooterIconButton(icon = DeskIcons.Power, label = stringResource(R.string.desk_start_power), onClick = onExitDesktop)
            }
        }
    }
}

@Composable
private fun StartHeaderPill(
    label: String,
    trailing: ImageVector? = null,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (hovered) Color(0xFF363636) else Color(0xFF2D2D2D))
            .border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(4.dp))
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = DesktopTheme.text, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
        if (trailing != null) Icon(trailing, contentDescription = null, tint = DesktopTheme.text, modifier = Modifier.size(12.dp))
    }
}

@Composable
private fun StartGridTile(
    app: LaunchableApp,
    pinned: Boolean,
    onLaunch: (LaunchableApp) -> Unit,
    onAppMenu: (LaunchableApp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        modifier
            .height(86.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (hovered) Color(0x18FFFFFF) else Color.Transparent)
            .hoverable(source)
            .onSecondaryClick(
                key = app.component,
                onPrimary = { onLaunch(app) },
                onSecondary = { onAppMenu(app) },
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        if (pinned) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(DesktopTheme.accent.copy(alpha = 0.7f)),
            )
        }
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            AppIcon(app, 38.dp)
            Spacer(Modifier.height(7.dp))
            Text(
                app.label,
                color = DesktopTheme.text,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                lineHeight = 14.sp,
            )
        }
    }
}

@Composable
private fun StartRecommendedRow(
    app: LaunchableApp,
    subtitleRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (hovered) Color(0xFF323232) else Color.Transparent)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(app, 32.dp)
        Column(Modifier.weight(1f)) {
            Text(app.label, color = DesktopTheme.text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(subtitleRes), color = DesktopTheme.textDim, fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun StartListRow(
    app: LaunchableApp,
    pinned: Boolean,
    onLaunch: (LaunchableApp) -> Unit,
    onAppMenu: (LaunchableApp) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(DesktopTheme.cardRadius))
            .background(if (hovered) Color(0x18FFFFFF) else Color.Transparent)
            .hoverable(source)
            .onSecondaryClick(
                key = app.component,
                onPrimary = { onLaunch(app) },
                onSecondary = { onAppMenu(app) },
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(app, 28.dp)
        Text(app.label, color = DesktopTheme.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (pinned) {
            Icon(
                DeskIcons.Pin,
                contentDescription = stringResource(R.string.desk_pin_taskbar),
                tint = DesktopTheme.accent.copy(alpha = 0.7f),
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

// Desktop App Window + Snap Layouts
@Composable
private fun WindowFrame(window: AppWindow) {
    val density = LocalDensity.current
    fun px(value: Int): Dp = with(density) { value.toDp() }
    val focused = DesktopController.topWindow()?.id == window.id
    val maximized = window.restoreBounds != null
    val shape = if (maximized) RoundedCornerShape(0.dp) else RoundedCornerShape(8.dp)

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val appear by animateFloatAsState(if (shown) 1f else 0f, tween(150), label = "appear")
    val edge = 12
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    var titlePos by remember { mutableStateOf(IntOffset.Zero) }

    var snapMenuOpen by remember { mutableStateOf(false) }
    val maxBtnSource = remember { MutableInteractionSource() }
    val snapPopupSource = remember { MutableInteractionSource() }
    val maxHovered by maxBtnSource.collectIsHoveredAsState()
    val popupHovered by snapPopupSource.collectIsHoveredAsState()

    LaunchedEffect(maxHovered, popupHovered) {
        if (maxHovered || popupHovered) {
            if (maxHovered && !snapMenuOpen) delay(280)
            snapMenuOpen = true
        } else if (snapMenuOpen) {
            delay(260)
            if (!maxHovered && !popupHovered) snapMenuOpen = false
        }
    }

    Box(
        Modifier
            .offset { IntOffset(window.x, window.y) }
            .graphicsLayer {
                alpha = appear
                scaleX = 0.95f + 0.05f * appear
                scaleY = 0.95f + 0.05f * appear
            }
            .width(px(window.width)),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .let { if (maximized) it else it.shadow(if (focused) 14.dp else 4.dp, shape) }
                .clip(shape)
                .border(1.dp, if (focused) DesktopTheme.borderActive else DesktopTheme.borderLight, shape)
                .background(DesktopTheme.windowBackground)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) {
                                focusManager.clearFocus()
                                DesktopController.hideRevealedTaskbar()
                            }
                        }
                    }
                },
        ) {
            // Fluent Title Bar (36dp)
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
                                            context.getString(R.string.desk_game_mode) to { dev.kryvanta.olyvexis.game.GameModeController.toggle(window.id) },
                                            context.getString(R.string.desk_game_edit_keys) to { dev.kryvanta.olyvexis.game.GameModeController.openEditor(window.id) },
                                            context.getString(R.string.desk_game_fix_scale) to { DesktopController.nudgeResize(window.id) },
                                            "" to {},
                                            context.getString(R.string.desk_win_refit) to { DesktopController.restartInWindow(window.id) },
                                            context.getString(R.string.desk_win_aspect) to { DesktopController.togglePhoneAspect(window.id) },
                                            "" to {},
                                            context.getString(R.string.desk_app_dpi_tiny) to { DesktopController.setAppDpiScale(window.id, 0.5f) },
                                            context.getString(R.string.desk_app_dpi_compact) to { DesktopController.setAppDpiScale(window.id, 0.75f) },
                                            context.getString(R.string.desk_app_dpi_normal) to { DesktopController.setAppDpiScale(window.id, 1f) },
                                            context.getString(R.string.desk_app_dpi_large) to { DesktopController.setAppDpiScale(window.id, 1.25f) },
                                            context.getString(
                                                if (DesktopController.appLaunchMaximized(window.app.component.packageName)) {
                                                    R.string.desk_app_auto_max_checked
                                                } else {
                                                    R.string.desk_app_auto_max
                                                },
                                            ) to { DesktopController.toggleAppLaunchMaximized(window.id) },
                                            context.getString(R.string.desk_app_reset_profile) to { DesktopController.resetAppProfile(window.id) },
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
                                if (snap != null) DesktopController.snap(window.id, snap)
                                else DesktopController.commitMove(window.id)
                            },
                            onDragCancel = { DesktopController.snapPreview.value = null },
                        ) { change, drag ->
                            change.consume()
                            val current = DesktopController.windows.value.firstOrNull { it.id == window.id } ?: window
                            val p = Offset(current.x + change.position.x, current.y + change.position.y)
                            val corner = 80
                            val bottomLimit = DesktopController.workAreaHeight - corner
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
                    Spacer(Modifier.width(8.dp))
                    Text(
                        window.app.label,
                        color = if (focused) DesktopTheme.text else DesktopTheme.textDim,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val gameEnabled by dev.kryvanta.olyvexis.game.GameModeController.enabled.collectAsState()
                    val gameEditing by dev.kryvanta.olyvexis.game.GameModeController.editing.collectAsState()
                    val gameTargetId by dev.kryvanta.olyvexis.game.GameModeController.targetWindowId.collectAsState()
                    val isGameTarget = gameEnabled && gameTargetId == window.id
                    val isEditTarget = gameEditing && gameTargetId == window.id
                    WindowControl(
                        label = stringResource(R.string.desk_game_edit_keys),
                        width = 32.dp,
                        hoverColor = if (isEditTarget) DesktopTheme.accent else Color(0x18FFFFFF),
                        onClick = {
                            if (isEditTarget) dev.kryvanta.olyvexis.game.GameModeController.closeEditor(false)
                            else dev.kryvanta.olyvexis.game.GameModeController.openEditor(window.id)
                        },
                    ) { drawKeymapGlyph(if (isEditTarget) DesktopTheme.accentBright else it) }
                    WindowControl(
                        label = stringResource(R.string.desk_game_mode),
                        width = 34.dp,
                        hoverColor = if (isGameTarget) DesktopTheme.accent else Color(0x18FFFFFF),
                        onClick = { dev.kryvanta.olyvexis.game.GameModeController.toggle(window.id) },
                        onSecondaryClick = { dev.kryvanta.olyvexis.game.GameModeController.openEditor(window.id) },
                    ) { drawGamepadGlyph(if (isGameTarget) DesktopTheme.accentBright else it) }
                    TitleRoundButton(
                        active = window.keepOnTop,
                        activeColor = DesktopTheme.accent,
                        onClick = { DesktopController.toggleKeepOnTop(window.id) },
                        modifier = Modifier.padding(horizontal = 3.dp),
                    ) {
                        Icon(
                            DeskIcons.Pin,
                            contentDescription = stringResource(if (window.keepOnTop) R.string.desk_unpinned else R.string.desk_pinned_on_top),
                            tint = if (window.keepOnTop) DesktopTheme.onAccent else DesktopTheme.textDim,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                    WindowControl(
                        label = stringResource(R.string.desk_win_aspect),
                        width = 32.dp,
                        onClick = { DesktopController.togglePhoneAspect(window.id) },
                    ) { drawAspectGlyph(it, portrait = window.width < window.height) }
                    WindowControl(
                        label = stringResource(R.string.desk_win_refit),
                        width = 32.dp,
                        onClick = { DesktopController.restartInWindow(window.id) },
                    ) { drawRefreshGlyph(it) }
                    WindowControl(
                        label = stringResource(R.string.desk_win_minimize),
                        width = 44.dp,
                        onClick = { DesktopController.minimize(window.id) },
                    ) { drawMinimizeGlyph(it) }
                    WindowControl(
                        label = stringResource(if (maximized) R.string.desk_win_restore else R.string.desk_win_maximize),
                        width = 44.dp,
                        interactionSource = maxBtnSource,
                        onClick = {
                            snapMenuOpen = false
                            DesktopController.toggleMaximize(window.id)
                        },
                        onSecondaryClick = { snapMenuOpen = !snapMenuOpen },
                    ) { if (maximized) drawRestoreGlyph(it) else drawMaximizeGlyph(it) }
                    WindowControl(
                        label = stringResource(R.string.desk_win_close),
                        width = 44.dp,
                        hoverColor = Color(0xFFC42B1C),
                        onClick = { DesktopController.close(window.id) },
                    ) { drawCloseGlyph(it) }
                }
            }

            Box(Modifier.fillMaxWidth().height(px(window.height))) {
                AppSurface(window)
                GameModeWindowOverlay(window.id)

                if (window.displayId == null && window.error == null) {
                    Column(
                        Modifier.fillMaxSize().background(Color(0xFF141414)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        AppIcon(window.app, 52.dp)
                        Spacer(Modifier.height(12.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = DesktopTheme.accent,
                            strokeWidth = 2.dp,
                        )
                    }
                }

                window.error?.let {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Color(0xEC181818))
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
                                .clip(RoundedCornerShape(4.dp))
                                .background(DesktopTheme.accent)
                                .clickable { DesktopController.retryLaunch(window.id) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(stringResource(R.string.action_retry), color = DesktopTheme.onAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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

        // Snap Layouts Popup beneath Maximize button
        if (snapMenuOpen) {
            SnapLayoutsPopup(
                interactionSource = snapPopupSource,
                onSnap = { side ->
                    snapMenuOpen = false
                    DesktopController.snap(window.id, side)
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = px(DesktopController.TITLE_BAR) + 4.dp, end = 24.dp)
                    .zIndex(10f),
            )
        }
    }
}

@Composable
private fun SnapLayoutsPopup(
    interactionSource: MutableInteractionSource,
    onSnap: (DesktopController.Snap) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .width(236.dp)
            .shadow(20.dp, RoundedCornerShape(DesktopTheme.panelRadius))
            .clip(RoundedCornerShape(DesktopTheme.panelRadius))
            .background(DesktopTheme.panelBrush)
            .border(1.dp, DesktopTheme.specularBorder, RoundedCornerShape(DesktopTheme.panelRadius))
            .hoverable(interactionSource)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.desk_snap_layouts),
            color = DesktopTheme.textDim,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        // Row 1: 50/50 Split | 60/40 Split
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).height(46.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                SnapZoneTile(Modifier.weight(1f).fillMaxHeight()) { onSnap(DesktopController.Snap.Left) }
                SnapZoneTile(Modifier.weight(1f).fillMaxHeight()) { onSnap(DesktopController.Snap.Right) }
            }
            Row(Modifier.weight(1f).height(46.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                SnapZoneTile(Modifier.weight(3f).fillMaxHeight()) { onSnap(DesktopController.Snap.LeftWide) }
                SnapZoneTile(Modifier.weight(2f).fillMaxHeight()) { onSnap(DesktopController.Snap.RightNarrow) }
            }
        }
        // Row 2: 3 Columns | 4 Quarters
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).height(46.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                SnapZoneTile(Modifier.weight(1f).fillMaxHeight()) { onSnap(DesktopController.Snap.LeftThird) }
                SnapZoneTile(Modifier.weight(1f).fillMaxHeight()) { onSnap(DesktopController.Snap.CenterThird) }
                SnapZoneTile(Modifier.weight(1f).fillMaxHeight()) { onSnap(DesktopController.Snap.RightThird) }
            }
            Column(Modifier.weight(1f).height(46.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    SnapZoneTile(Modifier.weight(1f).fillMaxHeight()) { onSnap(DesktopController.Snap.TopLeft) }
                    SnapZoneTile(Modifier.weight(1f).fillMaxHeight()) { onSnap(DesktopController.Snap.TopRight) }
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    SnapZoneTile(Modifier.weight(1f).fillMaxHeight()) { onSnap(DesktopController.Snap.BottomLeft) }
                    SnapZoneTile(Modifier.weight(1f).fillMaxHeight()) { onSnap(DesktopController.Snap.BottomRight) }
                }
            }
        }
    }
}

@Composable
private fun SnapZoneTile(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (hovered) DesktopTheme.accent else Color(0xFF454548))
            .border(1.dp, if (hovered) DesktopTheme.accentBright else Color(0x28FFFFFF), RoundedCornerShape(4.dp))
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
    )
}

@Composable
private fun WindowControl(
    label: String,
    width: Dp = 44.dp,
    hoverColor: Color = Color(0x1EFFFFFF),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    onClick: () -> Unit,
    onSecondaryClick: (() -> Unit)? = null,
    glyph: DrawScope.(Color) -> Unit,
) {
    val hovered by interactionSource.collectIsHoveredAsState()
    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(if (hovered) hoverColor else Color.Transparent)
            .hoverable(interactionSource)
            .then(
                if (onSecondaryClick != null) {
                    Modifier.pointerInput(onSecondaryClick, onClick) {
                        var secondary = false
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent()
                                if (e.type == PointerEventType.Press) secondary = e.buttons.isSecondaryPressed
                                if (e.type == PointerEventType.Release && e.changes.any { it.previousPressed }) {
                                    if (secondary) onSecondaryClick() else onClick()
                                }
                            }
                        }
                    }
                } else {
                    Modifier.clickable(interactionSource = interactionSource, indication = null, onClickLabel = label, onClick = onClick)
                },
            ),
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
            .size(22.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    active -> activeColor
                    hovered -> Color(0x24FFFFFF)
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
private val StartGlyphTileColors = listOf(Color(0xFF67E8F9), Color(0xFF0EA5E9), Color(0xFF1D4ED8))
private val StartGlyphBorderBrush = Brush.verticalGradient(listOf(Color(0x70FFFFFF), Color.Transparent))

private fun DrawScope.drawOlyvexisStartGlyph() {
    val tileRadius = CornerRadius(6.dp.toPx())
    val tileBrush = Brush.linearGradient(
        colors = StartGlyphTileColors,
        start = Offset.Zero,
        end = Offset(size.width, size.height),
    )
    drawRoundRect(brush = tileBrush, cornerRadius = tileRadius)
    drawRoundRect(
        brush = StartGlyphBorderBrush,
        cornerRadius = tileRadius,
        style = Stroke(width = 1.dp.toPx()),
    )
    drawCircle(
        color = Color.White,
        radius = size.minDimension * 0.28f,
        style = Stroke(width = 2.4.dp.toPx()),
    )
    drawCircle(
        color = Color.White,
        radius = 1.9.dp.toPx(),
    )
}

private fun DrawScope.drawMinimizeGlyph(color: Color) {
    drawLine(color, Offset(0f, size.height * 0.55f), Offset(size.width, size.height * 0.55f), 1.3.dp.toPx(), StrokeCap.Round)
}

private fun DrawScope.drawMaximizeGlyph(color: Color) {
    drawRect(color, style = Stroke(1.2.dp.toPx()))
}

private fun DrawScope.drawAspectGlyph(color: Color, portrait: Boolean) {
    val stroke = Stroke(1.2.dp.toPx())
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
    val w = 1.3.dp.toPx()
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
    val s = size.minDimension * 0.74f
    val stroke = Stroke(1.2.dp.toPx())
    drawRect(color, Offset(size.width - s, 0f), Size(s, s), style = stroke)
    drawRect(color, Offset(0f, size.height - s), Size(s, s), style = stroke)
}

private fun DrawScope.drawCloseGlyph(color: Color) {
    val w = 1.3.dp.toPx()
    drawLine(color, Offset.Zero, Offset(size.width, size.height), w, StrokeCap.Round)
    drawLine(color, Offset(size.width, 0f), Offset(0f, size.height), w, StrokeCap.Round)
}

private fun DrawScope.drawResizeGlyph(color: Color) {
    val w = 1.2.dp.toPx()
    drawLine(color, Offset(size.width, size.height * 0.2f), Offset(size.width * 0.2f, size.height), w)
    drawLine(color, Offset(size.width, size.height * 0.6f), Offset(size.width * 0.6f, size.height), w)
}

private fun DrawScope.drawWifiGlyph(color: Color) {
    val w = 1.5.dp.toPx()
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
    val w = 1.2.dp.toPx()
    val body = Size(size.width * 0.88f, size.height)
    drawRoundRect(color, size = body, cornerRadius = CornerRadius(2.5.dp.toPx()), style = Stroke(w))
    drawRect(color, Offset(body.width, size.height * 0.3f), Size(size.width * 0.12f, size.height * 0.4f))
    val fill = if (level < 0.2f && !charging) Color(0xFFFF6B6B) else if (charging) Color(0xFF4ADE80) else color
    drawRoundRect(
        fill,
        topLeft = Offset(w * 1.5f, w * 1.5f),
        size = Size((body.width - w * 3) * level.coerceIn(0f, 1f), body.height - w * 3),
        cornerRadius = CornerRadius(1.2.dp.toPx()),
    )
}

@Composable
private fun MissionControlOverlay(
    allWindows: List<AppWindow>,
    activeWorkspace: Int,
    onSelectWorkspace: (Int) -> Unit,
    onFocusWindow: (AppWindow) -> Unit,
    onMoveWindow: (Int, Int) -> Unit,
    onCloseWindow: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val activeList = remember(allWindows, activeWorkspace) {
        allWindows.filter { it.workspace == activeWorkspace }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC090A0D))
            .pointerInput(Unit) {
                detectTapGestures { onDismiss() }
            }
            .padding(horizontal = 36.dp, vertical = 28.dp),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(bottom = 52.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.desk_mission_control),
                    color = DesktopTheme.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (ws in 0 until DesktopController.WORKSPACE_COUNT) {
                        val selected = ws == activeWorkspace
                        val count = allWindows.count { it.workspace == ws }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) DesktopTheme.accent else DesktopTheme.card)
                                .border(
                                    1.dp,
                                    if (selected) DesktopTheme.accentBright else DesktopTheme.borderLight,
                                    RoundedCornerShape(10.dp),
                                )
                                .clickable { onSelectWorkspace(ws) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = "${stringResource(R.string.desk_workspace_label, ws + 1)} ($count)",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(DesktopTheme.card)
                            .border(1.dp, DesktopTheme.borderLight, RoundedCornerShape(10.dp))
                            .clickable { onDismiss() }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(stringResource(R.string.desk_close), color = DesktopTheme.textDim, fontSize = 13.sp)
                    }
                }
            }

            if (activeList.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.desk_mission_control_empty, activeWorkspace + 1),
                        color = DesktopTheme.textDim,
                        fontSize = 15.sp,
                    )
                }
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    activeList.chunked(3).forEach { rowWindows ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            rowWindows.forEach { win ->
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(DesktopTheme.panelGlass)
                                        .border(1.dp, DesktopTheme.borderActive, RoundedCornerShape(14.dp))
                                        .clickable { onFocusWindow(win) }
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = win.app.label,
                                            color = DesktopTheme.text,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color(0x28FF453A))
                                                .clickable { onCloseWindow(win.id) }
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        ) {
                                            Text("x", color = Color(0xFFFF6961), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Text(
                                        text = "${win.width}x${win.height} - ${win.app.component.packageName}",
                                        color = DesktopTheme.textDim,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        for (targetWs in 0 until DesktopController.WORKSPACE_COUNT) {
                                            val here = targetWs == win.workspace
                                            Box(
                                                Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(if (here) DesktopTheme.accent else DesktopTheme.card)
                                                    .clickable { if (!here) onMoveWindow(win.id, targetWs) }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Text(
                                                    text = "D${targetWs + 1}",
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            repeat(3 - rowWindows.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}
