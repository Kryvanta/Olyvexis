package dev.kryvanta.olyvexis.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kryvanta.olyvexis.BuildConfig
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.input.InputSettings
import dev.kryvanta.olyvexis.stream.StreamQuality
import dev.kryvanta.olyvexis.stream.StreamSession
import dev.kryvanta.olyvexis.ui.DeskIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

internal fun hasPhysicalKeyboard(): Boolean =
    InputDevice.getDeviceIds().any { id ->
        val d = InputDevice.getDevice(id)
        d != null && !d.isVirtual && d.isExternal && d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
    }

private val ACCENT_MARKS = Regex("\\p{Mn}+")

internal fun foldAccents(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(ACCENT_MARKS, "")
        .replace('đ', 'd')

@Composable
internal fun rememberClockDate(): Date {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(15_000)
        }
    }
    return now
}

@Composable
private fun WidgetCard(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DesktopTheme.cardRadius))
            .background(Color(0xEC242424))
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(DesktopTheme.cardRadius))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}

@Composable
internal fun MonthCalendarWidget(now: Date) {
    val cal = remember(now) {
        Calendar.getInstance().apply { time = now }
    }
    val today = cal.get(Calendar.DAY_OF_MONTH)
    val monthFmt = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }
    val monthTitle = monthFmt.format(now)
    val firstDayOffset = remember(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH)) {
        val c = cal.clone() as Calendar
        c.set(Calendar.DAY_OF_MONTH, 1)
        (c.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Monday = 0
    }
    val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val weekdays = stringResource(R.string.desk_widget_weekdays).split(",")
    val cells = List(firstDayOffset) { 0 } + (1..daysInMonth).toList()
    val rows = cells.chunked(7)

    WidgetCard {
        Text(
            monthTitle.replaceFirstChar { it.uppercase() },
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            weekdays.forEach { d ->
                Text(
                    d,
                    color = Color(0xFF8E8E93),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        rows.forEach { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (i in 0 until 7) {
                    val day = week.getOrElse(i) { 0 }
                    val isToday = day == today
                    Box(
                        Modifier
                            .weight(1f)
                            .height(22.dp)
                            .clip(CircleShape)
                            .background(if (isToday) DesktopTheme.accent else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (day > 0) {
                            Text(
                                "$day",
                                color = if (isToday) DesktopTheme.onAccent else Color(0xFFE5E5EA),
                                fontSize = 11.sp,
                                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }
    }
}

// Windows 11 Search Flyout (Meta + Space or Taskbar Search)
private data class SpotlightItem(
    val category: String,
    val title: String,
    val subtitle: String = "",
    val icon: ImageVector? = null,
    val app: LaunchableApp? = null,
    val action: () -> Unit,
)

private val SEARCH_QUICK_ITEMS = listOf(
    R.string.desk_settings_displays to "Displays",
    R.string.desk_settings_personalization to "Wallpaper",
    R.string.desk_settings_taskbar_tab to "DesktopDock",
    R.string.desk_settings_multitasking to "Multitasking",
    R.string.desk_settings_privacy_lock to "Lock",
    R.string.desk_settings_trackpad_mouse to "Input",
)

@Composable
internal fun SpotlightOverlay(
    apps: List<LaunchableApp>,
    windows: List<AppWindow>,
    recentPackages: List<String>,
    centered: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var query by remember { mutableStateOf("") }
    var selectedIndex by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val softKeyboard = LocalSoftwareKeyboardController.current

    DisposableEffect(Unit) {
        onDispose {
            focusManager.clearFocus()
            softKeyboard?.hide()
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        if (hasPhysicalKeyboard()) softKeyboard?.hide() else softKeyboard?.show()
    }

    val presets by DesktopController.presets.collectAsState()
    val results = remember(query, apps, windows, presets) {
        if (query.isBlank()) {
            emptyList()
        } else {
            buildSpotlightResults(context, query, apps, windows, presets) { value ->
                clipboard.setText(AnnotatedString(value))
                DesktopController.showToast(context.getString(R.string.desk_copied, value))
            }
        }
    }
    val orderedApps = remember(apps, recentPackages) {
        val byPkg = apps.associateBy { it.component.packageName }
        val recents = recentPackages.mapNotNull { byPkg[it] }
        (recents + apps).distinctBy { it.component.packageName }
    }
    val recentApps = remember(orderedApps) { orderedApps.take(12) }
    val topSixApps = remember(orderedApps) { orderedApps.take(6) }

    LaunchedEffect(results.size) {
        if (selectedIndex >= results.size) selectedIndex = 0
    }

    val dismissAndHide: () -> Unit = {
        focusManager.clearFocus()
        softKeyboard?.hide()
        onDismiss()
    }

    val runItem: (SpotlightItem) -> Unit = { item ->
        dismissAndHide()
        item.action()
    }

    val launchApp: (LaunchableApp) -> Unit = { app ->
        dismissAndHide()
        DesktopController.open(app)
    }

    val openSettingsPane: (String) -> Unit = { paneName ->
        dismissAndHide()
        DesktopController.openSettings(paneName)
    }

    val runSelected: () -> Unit = {
        results.getOrNull(selectedIndex)?.let(runItem)
    }

    val density = LocalDensity.current
    val taskbar = with(density) { DesktopController.TASKBAR.toDp() }
    val maxModalH = with(density) { (DesktopController.desktopHeight - DesktopController.TASKBAR).toDp() } - 24.dp
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(bottom = taskbar)
            .pointerInput(Unit) { detectTapGestures { dismissAndHide() } },
    ) {
        val panelW = DesktopTheme.flyoutWidth.coerceAtMost((maxWidth - 32.dp).coerceAtLeast(320.dp))
        val panelH = DesktopTheme.flyoutHeight.coerceAtMost(maxModalH.coerceAtLeast(280.dp))
        val twoColumns = panelW >= 520.dp
        Column(
            Modifier
                .align(if (centered) Alignment.BottomCenter else Alignment.BottomStart)
                .padding(start = if (centered) 0.dp else 12.dp, bottom = 12.dp)
                .width(panelW)
                .height(panelH)
                .shadow(24.dp, RoundedCornerShape(DesktopTheme.panelRadius))
                .clip(RoundedCornerShape(DesktopTheme.panelRadius))
                .background(DesktopTheme.panelBrush)
                .border(1.dp, DesktopTheme.specularBorder, RoundedCornerShape(DesktopTheme.panelRadius))
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            // Top Full-Width Dark Pill Search Bar
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 14.dp)) {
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
                            Text(
                                stringResource(R.string.desk_spotlight_hint),
                                color = DesktopTheme.textDim,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = {
                                query = it
                                selectedIndex = 0
                            },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 13.5.sp),
                            cursorBrush = SolidColor(DesktopTheme.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { runSelected() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focus)
                                .onPreviewKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    when (e.key) {
                                        Key.Enter -> { runSelected(); true }
                                        Key.Escape -> { dismissAndHide(); true }
                                        Key.DirectionDown -> {
                                            if (results.isNotEmpty()) selectedIndex = (selectedIndex + 1) % results.size
                                            true
                                        }
                                        Key.DirectionUp -> {
                                            if (results.isNotEmpty()) selectedIndex = (selectedIndex - 1 + results.size) % results.size
                                            true
                                        }
                                        else -> false
                                    }
                                },
                        )
                    }
                    if (query.isNotEmpty()) {
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable {
                                    query = ""
                                    selectedIndex = 0
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(DeskIcons.Close, contentDescription = stringResource(R.string.desk_close), tint = DesktopTheme.textDim, modifier = Modifier.size(11.dp))
                        }
                    }
                }
            }

            if (query.isBlank()) {
                SearchHomeContent(
                    recentApps = recentApps,
                    topSixApps = topSixApps,
                    twoColumns = twoColumns,
                    onLaunchApp = launchApp,
                    onOpenSettingsPane = openSettingsPane,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
                )
            } else if (results.isEmpty()) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                ) {
                    Text(
                        stringResource(R.string.desk_no_app_match, query),
                        color = DesktopTheme.textDim,
                        fontSize = 13.sp,
                    )
                }
            } else {
                SearchResultsContent(
                    results = results,
                    selectedIndex = selectedIndex,
                    twoColumns = twoColumns,
                    onSelect = { selectedIndex = it },
                    onRunItem = runItem,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchHomeContent(
    recentApps: List<LaunchableApp>,
    topSixApps: List<LaunchableApp>,
    twoColumns: Boolean,
    onLaunchApp: (LaunchableApp) -> Unit,
    onOpenSettingsPane: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (twoColumns) {
        Row(modifier) {
            Column(Modifier.weight(0.38f).fillMaxHeight()) {
                Text(
                    stringResource(R.string.desk_search_recent),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    recentApps.forEach { app ->
                        SearchRecentRow(app = app, onClick = { onLaunchApp(app) })
                    }
                }
            }
            Spacer(Modifier.width(24.dp))
            Column(Modifier.weight(0.62f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                SearchQuickSection(onOpenSettingsPane = onOpenSettingsPane)
                Spacer(Modifier.height(18.dp))
                SearchTopAppsSection(topSixApps = topSixApps, onLaunchApp = onLaunchApp)
            }
        }
    } else {
        Column(
            modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SearchQuickSection(onOpenSettingsPane = onOpenSettingsPane)
            SearchTopAppsSection(topSixApps = topSixApps, onLaunchApp = onLaunchApp)
            if (recentApps.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.desk_search_recent),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    recentApps.forEach { app ->
                        SearchRecentRow(app = app, onClick = { onLaunchApp(app) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchRecentRow(app: LaunchableApp, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (hovered) Color(0xFF2F2F2F) else Color.Transparent)
            .hoverable(src)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(app, 20.dp)
        Text(
            app.label,
            color = Color(0xFFF3F3F3),
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SearchQuickSection(onOpenSettingsPane: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(R.string.desk_search_quick),
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF2B2B2B))
                .border(1.dp, Color(0xFF333333), RoundedCornerShape(8.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SEARCH_QUICK_ITEMS.chunked(3).forEach { rowItems ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { (labelRes, paneName) ->
                        val chipSrc = remember { MutableInteractionSource() }
                        val chipHover by chipSrc.collectIsHoveredAsState()
                        Box(
                            Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (chipHover) Color(0xFF404040) else Color(0xFF353535))
                                .hoverable(chipSrc)
                                .clickable(interactionSource = chipSrc, indication = null) { onOpenSettingsPane(paneName) }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(labelRes),
                                color = Color(0xFFF0F0F0),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchTopAppsSection(
    topSixApps: List<LaunchableApp>,
    onLaunchApp: (LaunchableApp) -> Unit,
) {
    if (topSixApps.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(R.string.desk_search_top_apps),
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            topSixApps.chunked(3).forEach { rowApps ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowApps.forEach { app ->
                        val tileSrc = remember { MutableInteractionSource() }
                        val tileHover by tileSrc.collectIsHoveredAsState()
                        Column(
                            Modifier
                                .weight(1f)
                                .height(96.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (tileHover) DesktopTheme.cardHover else DesktopTheme.card)
                                .border(1.dp, Color(0xFF353535), RoundedCornerShape(6.dp))
                                .hoverable(tileSrc)
                                .clickable(interactionSource = tileSrc, indication = null) { onLaunchApp(app) }
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            AppIcon(app, 34.dp)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                app.label,
                                color = Color(0xFFF3F3F3),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    repeat(3 - rowApps.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun SearchResultsContent(
    results: List<SpotlightItem>,
    selectedIndex: Int,
    twoColumns: Boolean,
    onSelect: (Int) -> Unit,
    onRunItem: (SpotlightItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedItem = results.getOrNull(selectedIndex) ?: results.first()
    val listPane: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Text(
                stringResource(R.string.desk_search_best_match),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                itemsIndexed(results, key = { idx, item -> "$idx:${item.category}:${item.title}" }) { index, item ->
                    val source = remember { MutableInteractionSource() }
                    val hovered by source.collectIsHoveredAsState()
                    val selected = index == selectedIndex
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                when {
                                    selected -> Color(0xFF323232)
                                    hovered -> Color(0xFF2B2B2B)
                                    else -> Color.Transparent
                                },
                            )
                            .hoverable(source)
                            .clickable(interactionSource = source, indication = null) {
                                onSelect(index)
                                onRunItem(item)
                            }
                            .padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .height(18.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (selected) DesktopTheme.accent else Color.Transparent),
                        )
                        Spacer(Modifier.width(9.dp))
                        if (item.app != null) {
                            AppIcon(item.app, 24.dp)
                        } else if (item.icon != null) {
                            Icon(item.icon, contentDescription = null, tint = Color(0xFFE6E6E6), modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.title,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                item.category,
                                color = DesktopTheme.textDim,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    if (!twoColumns) {
        listPane(modifier)
        return
    }

    Row(modifier) {
        listPane(Modifier.weight(0.46f).fillMaxHeight())
        Spacer(Modifier.width(16.dp))
        Column(
            Modifier
                .weight(0.54f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF2B2B2B))
                .border(1.dp, Color(0xFF343434), RoundedCornerShape(6.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(12.dp))
            if (selectedItem.app != null) {
                AppIcon(selectedItem.app, 48.dp)
            } else if (selectedItem.icon != null) {
                Icon(selectedItem.icon, contentDescription = null, tint = Color(0xFFE6E6E6), modifier = Modifier.size(36.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                selectedItem.title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                selectedItem.subtitle.ifEmpty { selectedItem.category },
                color = DesktopTheme.textDim,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF363636)))
            Spacer(Modifier.height(18.dp))
            val btnSrc = remember { MutableInteractionSource() }
            val btnHover by btnSrc.collectIsHoveredAsState()
            Box(
                Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (btnHover) Color(0xFF404040) else Color(0xFF353535))
                    .border(1.dp, Color(0xFF424242), RoundedCornerShape(4.dp))
                    .hoverable(btnSrc)
                    .clickable(interactionSource = btnSrc, indication = null) { onRunItem(selectedItem) }
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.desk_layout_open), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

private fun buildSpotlightResults(
    context: Context,
    query: String,
    apps: List<LaunchableApp>,
    windows: List<AppWindow>,
    presets: List<WorkspacePreset>,
    onCopyAnswer: (String) -> Unit,
): List<SpotlightItem> {
    val q = foldAccents(query.trim())
    val out = mutableListOf<SpotlightItem>()

    if (q.isNotEmpty()) {
        evalExpression(query.trim())?.let { result ->
            out += SpotlightItem(
                category = context.getString(R.string.desk_spotlight_answer),
                title = result,
                subtitle = context.getString(R.string.desk_spotlight_copy_hint),
                icon = DeskIcons.CheckCircle,
                action = { onCopyAnswer(result) },
            )
        }
    }

    windows
        .filter { q.isEmpty() || foldAccents(it.app.label).contains(q) }
        .sortedByDescending { it.z }
        .take(3)
        .forEach { w ->
            out += SpotlightItem(
                category = context.getString(R.string.desk_spotlight_window),
                title = w.app.label,
                app = w.app,
                action = { DesktopController.focus(w.id) },
            )
        }

    apps
        .filter { q.isEmpty() || foldAccents(it.label).contains(q) }
        .take(8)
        .forEach { app ->
            out += SpotlightItem(
                category = context.getString(R.string.desk_spotlight_app),
                title = app.label,
                app = app,
                action = { DesktopController.open(app) },
            )
        }

    val actions = listOf(
        Triple(context.getString(R.string.desk_quick_settings), DeskIcons.Settings) { DesktopController.openSettings() },
        Triple(context.getString(R.string.desk_settings_android), DeskIcons.Settings) { DesktopController.openAndroidSettings(context) },
        Triple(context.getString(R.string.desk_clipboard_title), DeskIcons.AppsGrid) { DesktopController.clipboardOpen.value = true },
        Triple(context.getString(R.string.desk_note_title), DeskIcons.AppsGrid) { DesktopController.toggleStickyNote() },
        Triple(context.getString(R.string.desk_lock_action), DeskIcons.Lock) { DesktopController.lockDesktop() },
        Triple(context.getString(R.string.desk_quick_night), DeskIcons.NightLight) { DesktopController.toggleNightLight() },
        Triple(context.getString(R.string.desk_quick_show_desktop), DeskIcons.Monitor) { DesktopController.minimizeAll() },
        Triple(context.getString(R.string.desk_menu_shortcuts), DeskIcons.Keys) { DesktopController.shortcutsOpen.value = true },
    )
    actions
        .filter { q.isEmpty() || foldAccents(it.first).contains(q) }
        .forEach { (label, icon, act) ->
            out += SpotlightItem(
                category = context.getString(R.string.desk_spotlight_action),
                title = label,
                icon = icon,
                action = act,
            )
        }

    if (q.isNotEmpty()) {
        presets
            .filter { foldAccents(it.name).contains(q) }
            .forEach { preset ->
                out += SpotlightItem(
                    category = context.getString(R.string.desk_layout_preset),
                    title = preset.name,
                    subtitle = context.getString(R.string.desk_layout_apps_count, preset.windows.size),
                    icon = DeskIcons.Recents,
                    action = { DesktopController.applyPreset(context, preset.name) },
                )
            }
    }

    return out.take(14)
}

private class ExprParser(private val expr: String) {
    private var idx = 0

    fun parse(): Double {
        val v = parseExpr()
        require(idx == expr.length && v.isFinite())
        return v
    }

    private fun parseExpr(): Double {
        var v = parseTerm()
        while (idx < expr.length && (expr[idx] == '+' || expr[idx] == '-')) {
            val op = expr[idx++]
            val r = parseTerm()
            v = if (op == '+') v + r else v - r
        }
        return v
    }

    private fun parseTerm(): Double {
        var v = parseFactor()
        while (idx < expr.length && (expr[idx] == '*' || expr[idx] == '/')) {
            val op = expr[idx++]
            val r = parseFactor()
            v = if (op == '*') v * r else v / r
        }
        return v
    }

    private fun parseFactor(): Double {
        if (idx < expr.length && expr[idx] == '-') {
            idx++
            return -parseFactor()
        }
        if (idx < expr.length && expr[idx] == '(') {
            idx++
            val v = parseExpr()
            require(idx < expr.length && expr[idx] == ')')
            idx++
            return v
        }
        val start = idx
        while (idx < expr.length && (expr[idx].isDigit() || expr[idx] == '.')) idx++
        require(idx > start)
        return expr.substring(start, idx).toDouble()
    }
}

/** Simple arithmetic expression evaluator (+ - * / parentheses) for Spotlight. */
private fun evalExpression(raw: String): String? {
    val expr = raw.replace(" ", "")
    if (expr.isEmpty() || !expr.any { it in "+-*/" }) return null
    if (!expr.all { it in "0123456789.+-*/()" }) return null
    return runCatching {
        val res = ExprParser(expr).parse()
        if (res == res.toLong().toDouble()) res.toLong().toString() else "%.4f".format(Locale.US, res).trimEnd('0').trimEnd('.')
    }.getOrNull()
}

// Shortcuts Cheat-Sheet (Meta + /)
/** Every desktop keyboard shortcut: the desktop's cheat sheet and the phone's Shortcuts sheet both list these. */
@Composable
internal fun desktopShortcutRows(): List<Pair<String, String>> = listOf(
    "Meta" to stringResource(R.string.desk_shortcut_drawer),
    "Meta + Space" to stringResource(R.string.desk_shortcut_search),
    "Meta + Shift + V" to stringResource(R.string.desk_shortcut_clipboard),
    "Meta + L" to stringResource(R.string.desk_shortcut_lock),
    "Meta + Shift + S" to stringResource(R.string.capture_screenshot),
    "Meta + Shift + R" to stringResource(R.string.capture_record),
    "Meta + ← / →" to stringResource(R.string.desk_shortcut_snap),
    "Meta + ↑ / ↓" to stringResource(R.string.desk_shortcut_maxmin),
    "Meta + D" to stringResource(R.string.desk_shortcut_desktop),
    "Alt + Tab" to stringResource(R.string.desk_shortcut_switch),
    "Alt + F4" to stringResource(R.string.desk_shortcut_close),
    "Meta + /" to stringResource(R.string.desk_shortcut_help),
    "Esc" to stringResource(R.string.desk_shortcut_esc),
)

@Composable
internal fun ShortcutsOverlay(onDismiss: () -> Unit) {
    val rows = desktopShortcutRows()
    val density = LocalDensity.current
    val maxH = with(density) { (DesktopController.desktopHeight - DesktopController.TASKBAR - 48).coerceAtLeast(240).toDp() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .heightIn(max = maxH)
                .shadow(28.dp, RoundedCornerShape(DesktopTheme.panelRadius))
                .clip(RoundedCornerShape(DesktopTheme.panelRadius))
                .background(DesktopTheme.panelBrush)
                .border(1.dp, DesktopTheme.specularBorder, RoundedCornerShape(DesktopTheme.panelRadius))
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.desk_shortcuts_title), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            rows.forEach { (key, desc) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        key,
                        color = DesktopTheme.accent,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .width(150.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0x18FFFFFF))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(desc, color = Color(0xFFE5E5EA), fontSize = 13.sp)
                }
            }
        }
    }
}

// Desktop Settings (Fluent 2 Dark flat neutral style)
private enum class SettingsPane(
    val labelRes: Int,
    val descRes: Int,
    val icon: ImageVector,
    val keywordRes: List<Int>,
) {
    General(
        R.string.desk_settings_system, R.string.desk_settings_desc_general, DeskIcons.Settings,
        listOf(R.string.stream_quality_label, R.string.desk_settings_android, R.string.desk_settings_about),
    ),
    Displays(
        R.string.desk_settings_displays, R.string.desk_settings_desc_displays, DeskIcons.Monitor,
        listOf(R.string.desk_display_scale, R.string.desk_high_refresh_rate, R.string.desk_settings_brightness, R.string.desk_quick_night),
    ),
    Wallpaper(
        R.string.desk_settings_personalization, R.string.desk_settings_desc_wallpaper, DeskIcons.Wallpaper,
        listOf(R.string.desk_settings_bg_title, R.string.wallpaper_choose_photo, R.string.desk_settings_wallpaper_dynamic),
    ),
    DesktopDock(
        R.string.desk_settings_taskbar_tab, R.string.desk_settings_desc_desktop, DeskIcons.AppsGrid,
        listOf(R.string.desk_taskbar_align, R.string.desk_icon_size, R.string.desk_quick_autohide, R.string.desk_dnd),
    ),
    Multitasking(
        R.string.desk_settings_multitasking, R.string.desk_settings_desc_multitasking, DeskIcons.Recents,
        listOf(R.string.desk_layouts_title, R.string.desk_menu_shortcuts, R.string.desk_menu_minimize_all),
    ),
    Lock(
        R.string.desk_settings_privacy_lock, R.string.desk_settings_desc_lock, DeskIcons.Lock,
        listOf(R.string.desk_lock_action, R.string.desk_autolock_label, R.string.desk_clipboard_title),
    ),
    Input(
        R.string.desk_settings_trackpad_mouse, R.string.desk_settings_desc_input, DeskIcons.Touchpad,
        listOf(R.string.desk_ime_bridge, R.string.setting_pointer, R.string.setting_scroll, R.string.desk_mouse_as_touch_setting),
    ),
}

@Composable
internal fun DesktopSettingsOverlay(
    photoBitmap: ImageBitmap?,
    onDismiss: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { StreamSession.initPrefs(context) }

    val wallpaper by DesktopController.wallpaper.collectAsState()
    val nightLightMode by DesktopController.nightLightMode.collectAsState()
    val brightness by DesktopController.brightness.collectAsState()
    val autoHide by DesktopController.autoHideTaskbar.collectAsState()
    val taskbarCentered by DesktopController.taskbarCentered.collectAsState()
    val iconSize by DesktopController.iconSize.collectAsState()
    val doNotDisturb by DesktopController.doNotDisturb.collectAsState()
    val lockIdleMinutes by DesktopController.lockIdleMinutes.collectAsState()
    val displayScale by DesktopController.displayScale.collectAsState()
    val highRefreshRate by DesktopController.highRefreshRate.collectAsState()
    val streamQuality by StreamSession.quality.collectAsState()

    val pointerSpeed by InputSettings.pointerSpeed.collectAsState()
    val scrollSpeed by InputSettings.scrollSpeed.collectAsState()
    val naturalScroll by InputSettings.naturalScrolling.collectAsState()
    val pointerAccel by InputSettings.pointerAcceleration.collectAsState()

    var selectedPane by remember { mutableStateOf(SettingsPane.General) }
    var history by remember { mutableStateOf(listOf(SettingsPane.General)) }
    var historyIndex by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    val detailScrollState = rememberScrollState()
    val initialPane by DesktopController.settingsInitialPane.collectAsState()

    fun openPane(next: SettingsPane) {
        if (next == selectedPane) return
        val trimmed = history.take(historyIndex + 1) + next
        history = trimmed
        historyIndex = trimmed.lastIndex
        selectedPane = next
    }

    LaunchedEffect(initialPane) {
        val target = initialPane?.let { name -> SettingsPane.entries.firstOrNull { it.name == name } }
        if (target != null) {
            openPane(target)
            DesktopController.settingsInitialPane.value = null
        }
    }

    fun stepHistory(delta: Int) {
        val nextIdx = historyIndex + delta
        if (nextIdx !in history.indices) return
        historyIndex = nextIdx
        selectedPane = history[nextIdx]
    }

    val winBg = Color(0xFF202020)
    val winBorder = Color(0xFF3A3A3A)

    val visiblePanes = remember(searchQuery) {
        val query = foldAccents(searchQuery.trim())
        if (query.isEmpty()) {
            SettingsPane.entries
        } else {
            SettingsPane.entries.filter { pane ->
                foldAccents(context.getString(pane.labelRes)).contains(query) ||
                    foldAccents(context.getString(pane.descRes)).contains(query) ||
                    pane.keywordRes.any { foldAccents(context.getString(it)).contains(query) }
            }
        }
    }

    LaunchedEffect(visiblePanes) {
        if (searchQuery.isNotBlank() && visiblePanes.isNotEmpty() && selectedPane !in visiblePanes) {
            openPane(visiblePanes.first())
        }
    }

    LaunchedEffect(selectedPane) {
        detailScrollState.scrollTo(0)
    }

    var maximized by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val baseW = with(density) { 1340.dp.roundToPx() }
    val baseH = with(density) { 820.dp.roundToPx() }
    val availW = (DesktopController.desktopWidth - 40).coerceAtLeast(520)
    val availH = (DesktopController.desktopHeight - DesktopController.TASKBAR - 32).coerceAtLeast(380)
    val winWpx = if (maximized) DesktopController.desktopWidth else baseW.coerceAtMost(availW)
    val winHpx = if (maximized) (DesktopController.desktopHeight - DesktopController.TASKBAR) else baseH.coerceAtMost(availH)
    var offsetX by remember { mutableFloatStateOf(((DesktopController.desktopWidth - winWpx) / 2f).coerceAtLeast(0f)) }
    var offsetY by remember { mutableFloatStateOf(((DesktopController.desktopHeight - DesktopController.TASKBAR - winHpx) / 2f).coerceAtLeast(0f)) }

    LaunchedEffect(winWpx, winHpx, DesktopController.desktopWidth, DesktopController.desktopHeight, maximized) {
        if (!maximized) {
            val maxX = (DesktopController.desktopWidth - 160f).coerceAtLeast(0f)
            val maxY = (DesktopController.desktopHeight - DesktopController.TASKBAR - 48f).coerceAtLeast(0f)
            offsetX = offsetX.coerceIn(-winWpx + 160f, maxX)
            offsetY = offsetY.coerceIn(0f, maxY)
        }
    }

    fun dragWindow(dx: Float, dy: Float) {
        if (maximized) return
        val maxX = (DesktopController.desktopWidth - 160f).coerceAtLeast(0f)
        val maxY = (DesktopController.desktopHeight - DesktopController.TASKBAR - 48f).coerceAtLeast(0f)
        offsetX = (offsetX + dx).coerceIn(-winWpx + 160f, maxX)
        offsetY = (offsetY + dy).coerceIn(0f, maxY)
    }

    val winShape = if (maximized) RoundedCornerShape(0.dp) else RoundedCornerShape(DesktopTheme.panelRadius)
    val winWidthDp = with(density) { winWpx.toDp() }
    val winHeightDp = with(density) { winHpx.toDp() }
    val sidebarWidth = if (winWidthDp < 780.dp) 216.dp else 276.dp

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
    ) {
        Column(
            Modifier
                .offset {
                    if (maximized) IntOffset.Zero else IntOffset(offsetX.roundToInt(), offsetY.roundToInt())
                }
                .width(winWidthDp)
                .height(winHeightDp)
                .shadow(24.dp, winShape)
                .clip(winShape)
                .background(winBg)
                .border(if (maximized) 0.dp else 1.dp, winBorder, winShape)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            // Fluent Top Title Bar (<- + "Settings" + centered "Find a setting" pill + Max/Close)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .pointerInput(maximized) {
                        detectTapGestures(onDoubleTap = { maximized = !maximized })
                    }
                    .pointerInput(maximized) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            dragWindow(drag.x, drag.y)
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.width(sidebarWidth).padding(start = 14.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HistoryNavButton(
                        icon = DeskIcons.ArrowBack,
                        enabled = historyIndex > 0,
                        contentDescription = stringResource(R.string.desk_back),
                    ) { stepHistory(-1) }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        stringResource(R.string.sheet_settings_title),
                        color = Color(0xFFEAEAEF),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Row(
                        Modifier
                            .widthIn(max = 420.dp)
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF2B2B2B))
                            .border(
                                1.dp,
                                if (searchQuery.isNotEmpty()) DesktopTheme.accent else Color(0xFF3C3C3C),
                                RoundedCornerShape(4.dp),
                            )
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(DeskIcons.Search, contentDescription = null, tint = Color(0xFFA0A0A0), modifier = Modifier.size(14.dp))
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    stringResource(R.string.desk_settings_find),
                                    color = Color(0xFFA0A0A0),
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 12.5.sp),
                                cursorBrush = SolidColor(DesktopTheme.accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .desktopTextInput()
                                    .onPreviewKeyEvent { e ->
                                        if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                                            if (searchQuery.isNotEmpty()) searchQuery = "" else onDismiss()
                                            true
                                        } else {
                                            false
                                        }
                                    },
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .clickable { searchQuery = "" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    DeskIcons.Close,
                                    contentDescription = stringResource(R.string.desk_close),
                                    tint = Color(0xFFD0D0D6),
                                    modifier = Modifier.size(10.dp),
                                )
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                    SettingsTitleButton(
                        hoverColor = Color(0x16FFFFFF),
                        contentDescription = stringResource(if (maximized) R.string.desk_win_restore else R.string.desk_win_maximize),
                        onClick = { maximized = !maximized },
                    ) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .border(1.dp, Color(0xFFEAEAEF), RoundedCornerShape(1.5.dp)),
                        )
                    }
                    SettingsTitleButton(
                        hoverColor = Color(0xFFC42B1C),
                        contentDescription = stringResource(R.string.desk_close),
                        onClick = onDismiss,
                    ) {
                        Icon(DeskIcons.Close, contentDescription = stringResource(R.string.desk_close), tint = Color.White, modifier = Modifier.size(11.dp))
                    }
                }
            }

            Row(Modifier.fillMaxWidth().weight(1f)) {
                // Left Fluent Navigation Rail
                Column(
                    Modifier
                        .width(sidebarWidth)
                        .fillMaxHeight()
                        .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 16.dp),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF333333))
                                .border(1.dp, Color(0xFF444444), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("O", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Olyvexis", color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(
                                "${stringResource(R.string.desk_settings_desktop_mode)} - ${BuildConfig.VERSION_NAME}",
                                color = Color(0xFFA0A0A0),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (visiblePanes.isEmpty()) {
                            Text(
                                stringResource(R.string.desk_settings_no_match),
                                color = Color(0xFFA0A0A0),
                                fontSize = 12.5.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                            )
                        } else {
                            visiblePanes.forEach { pane ->
                                val active = selectedPane == pane
                                val hoverSource = remember { MutableInteractionSource() }
                                val hovered by hoverSource.collectIsHoveredAsState()
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            when {
                                                active -> Color(0xFF2D2D2D)
                                                hovered -> Color(0xFF282828)
                                                else -> Color.Transparent
                                            },
                                        )
                                        .hoverable(hoverSource)
                                        .clickable(interactionSource = hoverSource, indication = null) { openPane(pane) }
                                        .padding(end = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .width(3.dp)
                                            .height(16.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(if (active) DesktopTheme.accent else Color.Transparent),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Icon(
                                        pane.icon,
                                        contentDescription = null,
                                        tint = if (active) Color.White else Color(0xFFD6D6D6),
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        stringResource(pane.labelRes),
                                        color = if (active) Color.White else Color(0xFFE5E5EA),
                                        fontSize = 13.5.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                // Right Detail Content Area
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(detailScrollState)
                        .padding(horizontal = if (winWidthDp < 780.dp) 24.dp else 40.dp, vertical = 16.dp),
                ) {
                    Column(
                        Modifier
                            .widthIn(max = 980.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            stringResource(selectedPane.labelRes),
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )

                        when (selectedPane) {
                            SettingsPane.General -> {
                                WinSettingsCard(
                                    icon = DeskIcons.Monitor,
                                    title = stringResource(R.string.desk_settings_displays),
                                    subtitle = stringResource(R.string.desk_settings_sub_displays),
                                    onClick = { openPane(SettingsPane.Displays) },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                FluentOptionPickerCard(
                                    icon = DeskIcons.Wallpaper,
                                    title = stringResource(R.string.stream_quality_label),
                                    subtitle = stringResource(R.string.desk_settings_sub_stream),
                                    options = listOf(
                                        StreamQuality.Auto to stringResource(R.string.stream_quality_auto),
                                        StreamQuality.Balanced to stringResource(R.string.stream_quality_balanced),
                                        StreamQuality.Smooth to stringResource(R.string.stream_quality_smooth),
                                    ),
                                    selected = streamQuality,
                                    onSelect = { StreamSession.setQuality(context, it) },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Settings,
                                    title = stringResource(R.string.desk_settings_android),
                                    subtitle = stringResource(R.string.desk_settings_android_desc),
                                    onClick = {
                                        onDismiss()
                                        onOpenAndroidSettings()
                                    },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Info,
                                    title = stringResource(R.string.desk_settings_about),
                                    subtitle = "Olyvexis ${BuildConfig.VERSION_NAME} - Kryvanta",
                                    trailing = {
                                        Text(BuildConfig.VERSION_NAME, color = Color(0xFFB4B4BC), fontSize = 12.5.sp)
                                    },
                                )
                            }

                            SettingsPane.Displays -> {
                                FluentOptionPickerCard(
                                    icon = DeskIcons.Monitor,
                                    title = stringResource(R.string.desk_display_scale),
                                    subtitle = stringResource(R.string.desk_settings_sub_scale),
                                    options = listOf(
                                        0.85f to "85%",
                                        1.0f to "100%",
                                        1.25f to "125%",
                                        1.5f to "150%",
                                    ),
                                    selected = displayScale,
                                    fallbackLabel = "${(displayScale * 100).roundToInt()}%",
                                    onSelect = { DesktopController.setDisplayScale(it) },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Recents,
                                    title = stringResource(R.string.desk_high_refresh_rate),
                                    subtitle = stringResource(R.string.desk_settings_sub_refresh),
                                    onClick = { DesktopController.setHighRefreshRate(!highRefreshRate) },
                                    trailing = {
                                        FluentSwitch(checked = highRefreshRate) {
                                            DesktopController.setHighRefreshRate(it)
                                        }
                                    },
                                )
                                WinSettingsSliderCard(
                                    icon = DeskIcons.Brightness,
                                    title = stringResource(R.string.desk_settings_brightness),
                                    subtitle = stringResource(R.string.desk_settings_sub_brightness),
                                    value = brightness,
                                    range = 0.35f..1f,
                                    valueText = "${(brightness * 100).toInt()}%",
                                    onChange = { DesktopController.setBrightness(it) },
                                )
                                FluentOptionPickerCard(
                                    icon = DeskIcons.NightLight,
                                    title = stringResource(R.string.desk_quick_night),
                                    subtitle = stringResource(R.string.desk_settings_sub_night),
                                    options = listOf(
                                        0 to stringResource(R.string.desk_night_off),
                                        1 to stringResource(R.string.desk_night_schedule),
                                        2 to stringResource(R.string.desk_night_always),
                                    ),
                                    selected = nightLightMode,
                                    onSelect = { DesktopController.setNightLightMode(it) },
                                )
                            }

                            SettingsPane.DesktopDock -> {
                                FluentOptionPickerCard(
                                    icon = DeskIcons.AppsGrid,
                                    title = stringResource(R.string.desk_taskbar_align),
                                    subtitle = stringResource(R.string.desk_settings_sub_align),
                                    options = listOf(
                                        true to stringResource(R.string.desk_taskbar_center),
                                        false to stringResource(R.string.desk_taskbar_left),
                                    ),
                                    selected = taskbarCentered,
                                    onSelect = { DesktopController.setTaskbarCentered(it) },
                                )
                                FluentOptionPickerCard(
                                    icon = DeskIcons.Monitor,
                                    title = stringResource(R.string.desk_icon_size),
                                    subtitle = stringResource(R.string.desk_settings_sub_icons),
                                    options = listOf(
                                        0 to stringResource(R.string.desk_size_small),
                                        1 to stringResource(R.string.desk_size_medium),
                                        2 to stringResource(R.string.desk_size_large),
                                    ),
                                    selected = iconSize,
                                    onSelect = { DesktopController.setIconSize(it) },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Minimize,
                                    title = stringResource(R.string.desk_quick_autohide),
                                    subtitle = stringResource(R.string.desk_settings_sub_autohide),
                                    onClick = { DesktopController.toggleAutoHideTaskbar() },
                                    trailing = {
                                        FluentSwitch(checked = autoHide) {
                                            if (it != autoHide) DesktopController.toggleAutoHideTaskbar()
                                        }
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.DoNotDisturb,
                                    title = stringResource(R.string.desk_dnd),
                                    subtitle = stringResource(R.string.desk_settings_sub_dnd),
                                    onClick = { DesktopController.toggleDoNotDisturb() },
                                    trailing = {
                                        FluentSwitch(checked = doNotDisturb) {
                                            if (it != doNotDisturb) DesktopController.toggleDoNotDisturb()
                                        }
                                    },
                                )
                            }

                            SettingsPane.Wallpaper -> {
                                val photoWall by DesktopController.photoWallpaper.collectAsState()
                                val tileAccents = remember {
                                    listOf(
                                        Color(0xFF4CC2FF),
                                        Color(0xFFC084FC),
                                        Color(0xFFF43F5E),
                                        Color(0xFFFB923C),
                                        Color(0xFF38BDF8),
                                        Color(0xFF4CC2FF),
                                    )
                                }
                                val themeTiles = remember {
                                    buildList<Pair<Int, WallpaperPreset?>> {
                                        DESKTOP_WALLPAPERS.forEachIndexed { idx, preset -> add(idx to preset) }
                                        add(-1 to null)
                                        add(DesktopController.WALLPAPER_PHOTO to null)
                                    }.chunked(3)
                                }
                                BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
                                    val stackVertical = maxWidth < 620.dp
                                    val previewBlock: @Composable (Modifier) -> Unit = { m ->
                                        Box(
                                            m
                                                .height(188.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0xFF090C12))
                                                .border(1.dp, Color(0x32FFFFFF), RoundedCornerShape(12.dp))
                                                .padding(4.dp)
                                                .clip(RoundedCornerShape(8.dp)),
                                        ) {
                                            DesktopWallpaperLayer(
                                                wallpaper = wallpaper,
                                                photoBitmap = photoBitmap,
                                                modifier = Modifier.fillMaxSize(),
                                                thumbnail = true,
                                            )
                                            // Miniature floating Fluent app window
                                            Column(
                                                Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(end = 18.dp, bottom = 24.dp)
                                                    .width(136.dp)
                                                    .height(90.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color(0xFF242429))
                                                    .border(1.dp, Color(0xFF3C3C44), RoundedCornerShape(6.dp))
                                                    .padding(10.dp),
                                                verticalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                                        Box(Modifier.size(3.dp).clip(CircleShape).background(Color(0x55FFFFFF)))
                                                        Box(Modifier.size(3.dp).clip(CircleShape).background(Color(0x55FFFFFF)))
                                                        Box(Modifier.size(3.dp).clip(CircleShape).background(Color(0x88FF6B6B)))
                                                    }
                                                }
                                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(1.5.dp)).background(Color(0x70FFFFFF)))
                                                    Box(Modifier.fillMaxWidth(0.84f).height(3.dp).clip(RoundedCornerShape(1.5.dp)).background(Color(0x48FFFFFF)))
                                                    Box(Modifier.fillMaxWidth(0.68f).height(3.dp).clip(RoundedCornerShape(1.5.dp)).background(Color(0x48FFFFFF)))
                                                }
                                                Box(
                                                    Modifier
                                                        .align(Alignment.End)
                                                        .width(28.dp)
                                                        .height(9.dp)
                                                        .clip(RoundedCornerShape(3.dp))
                                                        .background(Color(0xFF38BDF8)),
                                                )
                                            }
                                            // Miniature centered solid dark taskbar
                                            Row(
                                                Modifier
                                                    .align(Alignment.BottomCenter)
                                                    .fillMaxWidth()
                                                    .height(16.dp)
                                                    .background(Color(0xFF18181B))
                                                    .padding(horizontal = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center,
                                            ) {
                                                Box(Modifier.size(5.dp).clip(CircleShape).background(DesktopTheme.accent))
                                                Spacer(Modifier.width(4.dp))
                                                Box(Modifier.size(4.5.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xAAFFFFFF)))
                                                Spacer(Modifier.width(3.dp))
                                                Box(Modifier.size(4.5.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xAAFFFFFF)))
                                                Spacer(Modifier.width(3.dp))
                                                Box(Modifier.size(4.5.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xAAFFFFFF)))
                                            }
                                        }
                                    }
                                    val gridBlock: @Composable (Modifier) -> Unit = { m ->
                                        Column(m) {
                                            Text(
                                                stringResource(R.string.desk_settings_select_theme),
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Spacer(Modifier.height(10.dp))
                                            themeTiles.forEachIndexed { rowIdx, rowEntries ->
                                                Row(
                                                    Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    rowEntries.forEachIndexed { colIdx, (idx, preset) ->
                                                        val tilePos = rowIdx * 3 + colIdx
                                                        val isPhotoTile = idx == DesktopController.WALLPAPER_PHOTO
                                                        val active = wallpaper == idx
                                                        val pillColor = tileAccents.getOrElse(tilePos) { DesktopTheme.accent }
                                                        val tileLabel = when {
                                                            preset != null -> stringResource(preset.nameRes)
                                                            isPhotoTile -> stringResource(R.string.desk_wallpaper_custom_photo)
                                                            else -> stringResource(R.string.desk_settings_wallpaper_dynamic)
                                                        }
                                                        Box(
                                                            Modifier
                                                                .weight(1f)
                                                                .height(84.dp)
                                                                .clip(RoundedCornerShape(DesktopTheme.cardRadius))
                                                                .border(
                                                                    width = if (active) 2.dp else 1.dp,
                                                                    color = if (active) DesktopTheme.accent else Color(0x28FFFFFF),
                                                                    shape = RoundedCornerShape(DesktopTheme.cardRadius),
                                                                )
                                                                .clickable {
                                                                    if (isPhotoTile && photoWall == null) {
                                                                        DesktopController.wallpaperPicker?.invoke()
                                                                    } else {
                                                                        DesktopController.setWallpaper(idx)
                                                                    }
                                                                },
                                                        ) {
                                                            when {
                                                                preset != null -> {
                                                                    val thumb = rememberWallpaperThumb(preset.drawableRes)
                                                                    if (thumb != null) {
                                                                        Image(
                                                                            bitmap = thumb,
                                                                            contentDescription = tileLabel,
                                                                            contentScale = ContentScale.Crop,
                                                                            modifier = Modifier.fillMaxSize(),
                                                                        )
                                                                    } else {
                                                                        Box(Modifier.fillMaxSize().background(Color(0xFF141820)))
                                                                    }
                                                                }
                                                                isPhotoTile && photoBitmap != null -> Image(
                                                                    bitmap = photoBitmap,
                                                                    contentDescription = tileLabel,
                                                                    contentScale = ContentScale.Crop,
                                                                    modifier = Modifier.fillMaxSize(),
                                                                )
                                                                isPhotoTile -> Box(
                                                                    Modifier
                                                                        .fillMaxSize()
                                                                        .background(
                                                                            Brush.linearGradient(
                                                                                listOf(Color(0xFF0B101B), Color(0xFF162033), Color(0xFF090C12)),
                                                                            ),
                                                                        ),
                                                                ) {
                                                                    Box(
                                                                        Modifier
                                                                            .align(Alignment.TopEnd)
                                                                            .padding(6.dp)
                                                                            .size(18.dp)
                                                                            .clip(RoundedCornerShape(5.dp))
                                                                            .background(Color(0x404CC2FF)),
                                                                        contentAlignment = Alignment.Center,
                                                                    ) {
                                                                        Icon(DeskIcons.Wallpaper, contentDescription = null, tint = Color(0xFF99EBFF), modifier = Modifier.size(11.dp))
                                                                    }
                                                                }
                                                                else -> Box(
                                                                    Modifier
                                                                        .fillMaxSize()
                                                                        .background(Brush.linearGradient(listOf(Color(0xFF1E3A8A), Color(0xFF4C1D95), Color(0xFF0E7490)))),
                                                                )
                                                            }
                                                            // Bottom scrim + crisp theme label
                                                            Box(
                                                                Modifier
                                                                    .align(Alignment.BottomStart)
                                                                    .fillMaxWidth()
                                                                    .background(
                                                                        Brush.verticalGradient(listOf(Color.Transparent, Color(0xBB080B12))),
                                                                    )
                                                                    .padding(start = 7.dp, end = 44.dp, top = 12.dp, bottom = 5.dp),
                                                            ) {
                                                                Text(
                                                                    tileLabel,
                                                                    color = Color(0xFFF0F4FA),
                                                                    fontSize = 10.sp,
                                                                    fontWeight = FontWeight.Medium,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                )
                                                            }
                                                            // Mini Fluent dark window preview card on each theme tile
                                                            Box(
                                                                Modifier
                                                                    .align(Alignment.BottomEnd)
                                                                    .padding(5.dp)
                                                                    .width(34.dp)
                                                                    .height(26.dp)
                                                                    .clip(RoundedCornerShape(4.dp))
                                                                    .background(Color(0xE01B212D))
                                                                    .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(4.dp))
                                                                    .padding(4.dp),
                                                            ) {
                                                                Box(
                                                                    Modifier
                                                                        .align(Alignment.BottomEnd)
                                                                        .width(12.dp)
                                                                        .height(4.dp)
                                                                        .clip(RoundedCornerShape(1.5.dp))
                                                                        .background(pillColor),
                                                                )
                                                            }
                                                        }
                                                    }
                                                    repeat(3 - rowEntries.size) { Spacer(Modifier.weight(1f)) }
                                                }
                                                Spacer(Modifier.height(8.dp))
                                            }
                                        }
                                    }
                                    if (stackVertical) {
                                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                            previewBlock(Modifier.widthIn(max = 312.dp).fillMaxWidth())
                                            gridBlock(Modifier.fillMaxWidth())
                                        }
                                    } else {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                                            verticalAlignment = Alignment.Top,
                                        ) {
                                            previewBlock(Modifier.width(312.dp))
                                            gridBlock(Modifier.weight(1f))
                                        }
                                    }
                                }

                                val currentBgLabel = when (wallpaper) {
                                    DesktopController.WALLPAPER_PHOTO -> stringResource(R.string.desk_wallpaper_custom_photo)
                                    in DESKTOP_WALLPAPERS.indices -> stringResource(DESKTOP_WALLPAPERS[wallpaper].nameRes)
                                    else -> stringResource(R.string.desk_settings_wallpaper_dynamic)
                                }
                                WinSettingsExpanderCard(
                                    icon = DeskIcons.Wallpaper,
                                    title = stringResource(R.string.desk_settings_bg_title),
                                    subtitle = stringResource(R.string.desk_settings_bg_sub),
                                    headerTrailing = {
                                        Text(currentBgLabel, color = Color(0xFFB4B4BC), fontSize = 12.5.sp)
                                    },
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        FluentButton(
                                            label = stringResource(R.string.wallpaper_choose_photo),
                                            primary = wallpaper == DesktopController.WALLPAPER_PHOTO,
                                        ) {
                                            DesktopController.wallpaperPicker?.invoke()
                                        }
                                        if (photoWall != null && wallpaper != DesktopController.WALLPAPER_PHOTO) {
                                            FluentButton(label = stringResource(R.string.wallpaper_use_photo)) {
                                                DesktopController.setWallpaper(DesktopController.WALLPAPER_PHOTO)
                                            }
                                        }
                                        FluentButton(label = stringResource(R.string.wallpaper_reset_default)) {
                                            DesktopController.setWallpaper(DesktopController.DEFAULT_WALLPAPER)
                                        }
                                    }
                                }
                                WinSettingsCard(
                                    icon = DeskIcons.AppsGrid,
                                    title = stringResource(R.string.desk_settings_taskbar_tab),
                                    subtitle = stringResource(R.string.desk_settings_sub_taskbar),
                                    onClick = { openPane(SettingsPane.DesktopDock) },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Lock,
                                    title = stringResource(R.string.desk_settings_lock_screen),
                                    subtitle = stringResource(R.string.desk_settings_sub_lock),
                                    onClick = { openPane(SettingsPane.Lock) },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Monitor,
                                    title = stringResource(R.string.desk_settings_displays),
                                    subtitle = stringResource(R.string.desk_settings_sub_displays),
                                    onClick = { openPane(SettingsPane.Displays) },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Keyboard,
                                    title = stringResource(R.string.desk_settings_text_input),
                                    subtitle = stringResource(R.string.desk_settings_sub_input),
                                    onClick = { openPane(SettingsPane.Input) },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Recents,
                                    title = stringResource(R.string.desk_settings_multitasking),
                                    subtitle = stringResource(R.string.desk_settings_sub_multitasking),
                                    onClick = { openPane(SettingsPane.Multitasking) },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                            }

                            SettingsPane.Multitasking -> {
                                val presets by DesktopController.presets.collectAsState()
                                var presetName by remember { mutableStateOf("") }
                                WinSettingsCard(
                                    icon = DeskIcons.Minimize,
                                    title = stringResource(R.string.desk_menu_minimize_all),
                                    onClick = {
                                        onDismiss()
                                        DesktopController.minimizeAll()
                                    },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Close,
                                    title = stringResource(R.string.desk_menu_close_all),
                                    onClick = {
                                        onDismiss()
                                        DesktopController.closeAll()
                                    },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Keys,
                                    title = stringResource(R.string.desk_menu_shortcuts),
                                    onClick = {
                                        onDismiss()
                                        DesktopController.shortcutsOpen.value = true
                                    },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                WinSettingsExpanderCard(
                                    icon = DeskIcons.Recents,
                                    title = stringResource(R.string.desk_layouts_title),
                                    initiallyExpanded = true,
                                    headerTrailing = {
                                        Text("${presets.size}", color = Color(0xFFB4B4BC), fontSize = 12.5.sp)
                                    },
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Box(
                                                Modifier
                                                    .weight(1f)
                                                    .height(32.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(Color(0xFF333336))
                                                    .border(1.dp, Color(0x18FFFFFF), RoundedCornerShape(4.dp))
                                                    .padding(horizontal = 10.dp),
                                                contentAlignment = Alignment.CenterStart,
                                            ) {
                                                if (presetName.isEmpty()) {
                                                    Text(stringResource(R.string.desk_layout_hint), color = Color(0xFFB4B4BC), fontSize = 12.sp)
                                                }
                                                BasicTextField(
                                                    value = presetName,
                                                    onValueChange = { presetName = it },
                                                    singleLine = true,
                                                    textStyle = TextStyle(color = Color.White, fontSize = 12.5.sp),
                                                    cursorBrush = SolidColor(DesktopTheme.accent),
                                                    modifier = Modifier.fillMaxWidth().desktopTextInput(),
                                                )
                                            }
                                            FluentButton(label = stringResource(R.string.desk_layout_save), primary = true) {
                                                DesktopController.saveCurrentPreset(presetName)
                                                presetName = ""
                                            }
                                        }
                                        if (presets.isEmpty()) {
                                            Text(stringResource(R.string.desk_layouts_empty), color = Color(0xFFB4B4BC), fontSize = 12.sp)
                                        } else {
                                            presets.forEach { preset ->
                                                Row(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(Color(0x14FFFFFF))
                                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    Column(Modifier.weight(1f)) {
                                                        Text(preset.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                                        Text(stringResource(R.string.desk_layout_apps_count, preset.windows.size), color = Color(0xFFB4B4BC), fontSize = 11.sp)
                                                    }
                                                    FluentButton(label = stringResource(R.string.desk_layout_open)) {
                                                        onDismiss()
                                                        DesktopController.applyPreset(context, preset.name)
                                                    }
                                                    Text(
                                                        stringResource(R.string.desk_layout_delete),
                                                        color = Color(0xFFFF6B6B),
                                                        fontSize = 12.sp,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(4.dp))
                                                            .clickable { DesktopController.deletePreset(preset.name) }
                                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            SettingsPane.Lock -> {
                                WinSettingsCard(
                                    icon = DeskIcons.Lock,
                                    title = stringResource(R.string.desk_lock_action),
                                    onClick = {
                                        onDismiss()
                                        DesktopController.lockDesktop()
                                    },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                FluentOptionPickerCard(
                                    icon = DeskIcons.Monitor,
                                    title = stringResource(R.string.desk_autolock_label),
                                    subtitle = stringResource(R.string.desk_settings_sub_autolock),
                                    options = listOf(
                                        0 to stringResource(R.string.desk_autolock_never),
                                        5 to stringResource(R.string.desk_autolock_min, 5),
                                        10 to stringResource(R.string.desk_autolock_min, 10),
                                        15 to stringResource(R.string.desk_autolock_min, 15),
                                        30 to stringResource(R.string.desk_autolock_min, 30),
                                    ),
                                    selected = lockIdleMinutes,
                                    onSelect = { DesktopController.setLockIdleMinutes(it) },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Clipboard,
                                    title = stringResource(R.string.desk_clipboard_title),
                                    onClick = {
                                        onDismiss()
                                        DesktopController.clipboardOpen.value = true
                                    },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                            }

                            SettingsPane.Input -> {
                                val windowIme by DesktopController.windowImeEnabled.collectAsState()
                                val mouseAsTouch by DesktopController.mouseAsTouchEnabled.collectAsState()
                                WinSettingsCard(
                                    icon = DeskIcons.Keyboard,
                                    title = stringResource(R.string.desk_ime_bridge),
                                    onClick = {
                                        onDismiss()
                                        if (!DesktopController.imeBridgeOpen.value) DesktopController.toggleImeBridge()
                                    },
                                    trailing = {
                                        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x88FFFFFF), modifier = Modifier.size(14.dp))
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Keyboard,
                                    title = stringResource(R.string.desk_window_ime_setting),
                                    onClick = { DesktopController.setWindowImeEnabled(!windowIme) },
                                    trailing = {
                                        FluentSwitch(checked = windowIme) {
                                            DesktopController.setWindowImeEnabled(it)
                                        }
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Touchpad,
                                    title = stringResource(R.string.desk_mouse_as_touch_setting),
                                    onClick = { DesktopController.setMouseAsTouchEnabled(!mouseAsTouch) },
                                    trailing = {
                                        FluentSwitch(checked = mouseAsTouch) {
                                            DesktopController.setMouseAsTouchEnabled(it)
                                        }
                                    },
                                )
                                WinSettingsSliderCard(
                                    icon = DeskIcons.Touchpad,
                                    title = stringResource(R.string.setting_pointer),
                                    value = pointerSpeed,
                                    range = 0.6f..4f,
                                    valueText = "%.1fx".format(Locale.US, pointerSpeed),
                                    onChange = { InputSettings.setPointerSpeed(context, it) },
                                )
                                WinSettingsSliderCard(
                                    icon = DeskIcons.Touchpad,
                                    title = stringResource(R.string.setting_scroll),
                                    value = scrollSpeed,
                                    range = 0.8f..5f,
                                    valueText = "%.1fx".format(Locale.US, scrollSpeed),
                                    onChange = { InputSettings.setScrollSpeed(context, it) },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Touchpad,
                                    title = stringResource(R.string.setting_natural_scroll),
                                    onClick = { InputSettings.setNaturalScrolling(context, !naturalScroll) },
                                    trailing = {
                                        FluentSwitch(checked = naturalScroll) {
                                            InputSettings.setNaturalScrolling(context, it)
                                        }
                                    },
                                )
                                WinSettingsCard(
                                    icon = DeskIcons.Touchpad,
                                    title = stringResource(R.string.setting_pointer_accel),
                                    onClick = { InputSettings.setPointerAcceleration(context, !pointerAccel) },
                                    trailing = {
                                        FluentSwitch(checked = pointerAccel) {
                                            InputSettings.setPointerAcceleration(context, it)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTitleButton(
    hoverColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    Box(
        Modifier
            .width(46.dp)
            .fillMaxHeight()
            .background(if (hovered) hoverColor else Color.Transparent)
            .hoverable(hoverSource)
            .clickable(interactionSource = hoverSource, indication = null, onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun HistoryNavButton(
    icon: ImageVector,
    enabled: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    Box(
        Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (enabled && hovered) Color(0x14FFFFFF) else Color.Transparent)
            .hoverable(hoverSource)
            .clickable(enabled = enabled, interactionSource = hoverSource, indication = null, onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = Color.White.copy(alpha = if (enabled) 0.85f else 0.28f),
            modifier = Modifier.size(14.dp),
        )
    }
}

private val winCardFill = Color(0xFF2B2B2B)
private val winCardHover = Color(0xFF323232)
private val winCardBorder = Color(0xFF333333)
private val winCardExpandedBg = Color(0xFF272727)
private val winSubText = Color(0xFFA0A0A0)

@Composable
private fun CardLeadingIcon(icon: ImageVector) {
    Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Color(0xFFE6E6E6), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun WinSettingsCard(
    icon: ImageVector,
    title: String,
    subtitle: String = "",
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (onClick != null && hovered) winCardHover else winCardFill)
            .border(1.dp, winCardBorder, RoundedCornerShape(4.dp))
            .then(
                if (onClick != null) {
                    Modifier
                        .hoverable(hoverSource)
                        .clickable(interactionSource = hoverSource, indication = null, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardLeadingIcon(icon)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Normal)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = winSubText, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.width(14.dp))
        trailing()
    }
}

@Composable
private fun SettingsExpandableContainer(
    icon: ImageVector,
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    headerTrailing: @Composable () -> Unit,
    expandedContent: @Composable () -> Unit,
) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(winCardFill)
            .border(1.dp, winCardBorder, RoundedCornerShape(4.dp)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .background(if (hovered) winCardHover else Color.Transparent)
                .hoverable(hoverSource)
                .clickable(interactionSource = hoverSource, indication = null, onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardLeadingIcon(icon)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Normal)
                if (subtitle.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, color = winSubText, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.width(14.dp))
            headerTrailing()
        }
        if (expanded) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF202020)))
            expandedContent()
        }
    }
}

@Composable
private fun WinSettingsExpanderCard(
    icon: ImageVector,
    title: String,
    subtitle: String = "",
    initiallyExpanded: Boolean = false,
    headerTrailing: @Composable () -> Unit = {},
    expandedContent: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    SettingsExpandableContainer(
        icon = icon,
        title = title,
        subtitle = subtitle,
        expanded = expanded,
        onToggle = { expanded = !expanded },
        headerTrailing = {
            headerTrailing()
            Spacer(Modifier.width(12.dp))
            Icon(
                DeskIcons.ChevronDown,
                contentDescription = null,
                tint = Color(0xAAFFFFFF),
                modifier = Modifier
                    .size(12.dp)
                    .graphicsLayer { rotationZ = if (expanded) 180f else 0f },
            )
        },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(winCardExpandedBg)
                .padding(start = 56.dp, end = 20.dp, top = 12.dp, bottom = 14.dp),
        ) {
            expandedContent()
        }
    }
}

@Composable
private fun FluentSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(interactionSource = source, indication = null) { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(if (checked) R.string.desk_toggle_on else R.string.desk_toggle_off),
            color = Color(0xFFDCDCE2),
            fontSize = 13.sp,
        )
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .width(40.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (checked) DesktopTheme.accent else Color.Transparent)
                .border(
                    width = if (checked) 0.dp else 1.2.dp,
                    color = if (checked) Color.Transparent else Color(0xFF9C9CA4),
                    shape = RoundedCornerShape(10.dp),
                )
                .padding(horizontal = 4.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(if (checked) DesktopTheme.onAccent else Color(0xFFD0D0D6)),
            )
        }
    }
}

@Composable
private fun FluentButton(
    label: String,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    Box(
        Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    primary -> if (hovered) DesktopTheme.accentBright else DesktopTheme.accent
                    hovered -> Color(0xFF3B3B3B)
                    else -> Color(0xFF323232)
                },
            )
            .border(1.dp, if (primary) Color.Transparent else Color(0xFF3E3E3E), RoundedCornerShape(4.dp))
            .hoverable(hoverSource)
            .clickable(interactionSource = hoverSource, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (primary) DesktopTheme.onAccent else Color.White,
            fontSize = 13.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun <T> FluentOptionPickerCard(
    icon: ImageVector,
    title: String,
    subtitle: String = "",
    options: List<Pair<T, String>>,
    selected: T,
    fallbackLabel: String = "",
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = options.firstOrNull { it.first == selected }?.second ?: fallbackLabel
    SettingsExpandableContainer(
        icon = icon,
        title = title,
        subtitle = subtitle,
        expanded = expanded,
        onToggle = { expanded = !expanded },
        headerTrailing = {
            Row(
                Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF323232))
                    .border(1.dp, Color(0xFF3E3E3E), RoundedCornerShape(4.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(currentLabel, color = Color.White, fontSize = 12.5.sp, maxLines = 1)
                Icon(
                    DeskIcons.ChevronDown,
                    contentDescription = null,
                    tint = Color(0xAAFFFFFF),
                    modifier = Modifier
                        .size(12.dp)
                        .graphicsLayer { rotationZ = if (expanded) 180f else 0f },
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(winCardExpandedBg)
                .padding(start = 56.dp, end = 20.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { (value, label) ->
                val on = value == selected
                val optHover = remember { MutableInteractionSource() }
                val isOptHovered by optHover.collectIsHoveredAsState()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isOptHovered) Color(0x14FFFFFF) else Color.Transparent)
                        .hoverable(optHover)
                        .clickable(interactionSource = optHover, indication = null) {
                            onSelect(value)
                            expanded = false
                        }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (on) 4.5.dp else 1.2.dp,
                                color = if (on) DesktopTheme.accent else Color(0xFF9C9CA4),
                                shape = CircleShape,
                            ),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        label,
                        color = if (on) Color.White else Color(0xFFDCDCE2),
                        fontSize = 13.sp,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun WinSettingsSliderCard(
    icon: ImageVector,
    title: String,
    subtitle: String = "",
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    onChange: (Float) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(winCardFill)
            .border(1.dp, winCardBorder, RoundedCornerShape(4.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardLeadingIcon(icon)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Normal)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = winSubText, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.width(14.dp))
        FluentSlider(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.widthIn(min = 120.dp, max = 200.dp).fillMaxWidth(0.32f),
            valueRange = range,
        )
        Text(
            valueText,
            color = Color(0xFFB4B4BC),
            fontSize = 12.5.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.width(44.dp),
        )
    }
}

// Clipboard History (Meta + Shift + V)
internal object DesktopClipboard {
    private const val LIMIT = 20
    private val _items = MutableStateFlow<List<String>>(emptyList())
    val items = _items.asStateFlow()
    private var registered = false
    @Volatile var onLocalClipChanged: ((String) -> Unit)? = null
    @Volatile private var lastRemoteText: String? = null

    fun startListening(context: Context) {
        if (registered) return
        registered = true
        val cm = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        readCurrent(cm)
        cm.addPrimaryClipChangedListener { readCurrent(cm) }
    }

    private fun readCurrent(cm: ClipboardManager) {
        val text = runCatching {
            cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        }.getOrNull()?.trim() ?: return
        if (text.isEmpty() || text.length > 50_000) return
        _items.value = (listOf(text) + _items.value.filterNot { it == text }).take(LIMIT)
        if (text == lastRemoteText) {
            lastRemoteText = null
        } else {
            onLocalClipChanged?.invoke(text)
        }
    }

    fun setFromRemote(context: Context, text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > 50_000) return
        lastRemoteText = clean
        copy(context, clean)
    }

    fun copy(context: Context, text: String) {
        val cm = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Olyvexis", text))
        _items.value = (listOf(text) + _items.value.filterNot { it == text }).take(LIMIT)
    }

    fun clear() {
        _items.value = emptyList()
    }
}

@Composable
internal fun ClipboardHistoryOverlay(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val items by DesktopClipboard.items.collectAsState()
    val accent = DesktopTheme.accent

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .shadow(28.dp, RoundedCornerShape(DesktopTheme.panelRadius))
                .clip(RoundedCornerShape(DesktopTheme.panelRadius))
                .background(DesktopTheme.panelBrush)
                .border(1.dp, DesktopTheme.specularBorder, RoundedCornerShape(DesktopTheme.panelRadius))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.desk_clipboard_title), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (items.isNotEmpty()) {
                    Text(
                        stringResource(R.string.desk_clipboard_clear),
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { DesktopClipboard.clear() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            if (items.isEmpty()) {
                Text(stringResource(R.string.desk_clipboard_empty), color = DesktopTheme.textDim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 18.dp))
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(items, key = { it }) { entry ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(DesktopTheme.card)
                                .clickable {
                                    DesktopClipboard.copy(context, entry)
                                    DesktopController.showToast(context.getString(R.string.desk_copied, entry.take(24)))
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(entry, color = Color(0xFFE5E5EA), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

// Sticky Note
/**
 * For a text field that lives on the desktop itself (not in an overlay): while it has focus, typing goes to it
 * even when app windows are open (see [DesktopActivity.dispatchKeyEvent]).
 */
internal fun Modifier.desktopTextInput(): Modifier = composed {
    val owner = remember { Any() }
    DisposableEffect(owner) { onDispose { DesktopController.releaseTextFocus(owner) } }
    onFocusChanged {
        if (it.isFocused) DesktopController.textFocusOwner = owner else DesktopController.releaseTextFocus(owner)
    }
}

@Composable
internal fun StickyNoteCard(
    text: String,
    onTextChange: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .width(240.dp)
            .shadow(16.dp, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xEA2B2412))
            .border(1.dp, Color(0x44FBBF24), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.desk_note_title), color = Color(0xFFFDE68A), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(0x22FFFFFF))
                    .clickable { onClose() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(DeskIcons.Close, contentDescription = stringResource(R.string.desk_close), tint = Color(0xFFFDE68A), modifier = Modifier.size(11.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(120.dp)) {
            if (text.isEmpty()) {
                Text(stringResource(R.string.desk_note_hint), color = Color(0x99FDE68A), fontSize = 12.sp)
            }
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                textStyle = TextStyle(color = Color(0xFFFEF3C7), fontSize = 12.sp, lineHeight = 17.sp),
                cursorBrush = SolidColor(Color(0xFFFBBF24)),
                modifier = Modifier.fillMaxSize().desktopTextInput(),
            )
        }
    }
}

// Desktop IME Bridge bar for touchscreen external displays without a physical keyboard
private const val BRIDGE_SENTINEL = " "

@Composable
internal fun DesktopImeBridgeBar(
    topWindow: AppWindow?,
    onClose: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val softKeyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val view = LocalView.current
    val focus = remember { FocusRequester() }
    var composeText by remember { mutableStateOf("") }
    var liveMode by remember { mutableStateOf(false) }
    var liveValue by remember { mutableStateOf(TextFieldValue(BRIDGE_SENTINEL, TextRange(BRIDGE_SENTINEL.length))) }

    val raiseKeyboard = {
        runCatching { focus.requestFocus() }
        softKeyboard?.show()
        view.postDelayed({
            view.context.getSystemService(InputMethodManager::class.java)
                ?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }, 50)
    }

    LaunchedEffect(liveMode, topWindow?.id) {
        delay(60)
        raiseKeyboard()
    }

    val dismissBar = {
        focusManager.clearFocus()
        softKeyboard?.hide()
        onClose()
    }

    val submitCompose = { withEnter: Boolean ->
        val win = topWindow
        if (win != null) {
            if (composeText.isNotEmpty()) DesktopController.forwardText(win.id, composeText)
            if (withEnter) DesktopController.sendKeyTap(win.id, KeyEvent.KEYCODE_ENTER)
            composeText = ""
        }
    }

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 680.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(DesktopTheme.panelRadius))
            .background(DesktopTheme.panelBrush)
            .border(1.dp, DesktopTheme.specularBorder, RoundedCornerShape(DesktopTheme.panelRadius))
            .pointerInput(Unit) { detectTapGestures { raiseKeyboard() } }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(DeskIcons.Keyboard, contentDescription = null, tint = DesktopTheme.accent, modifier = Modifier.size(16.dp))
            Text(
                topWindow?.app?.label ?: stringResource(R.string.desk_ime_bridge_no_window),
                color = if (topWindow != null) Color.White else Color(0xFFB4B4BC),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ImeKeyChip(stringResource(R.string.desk_ime_bridge_live), active = liveMode) {
                    liveMode = !liveMode
                    liveValue = TextFieldValue(BRIDGE_SENTINEL, TextRange(BRIDGE_SENTINEL.length))
                }
                ImeKeyChip("Esc") { topWindow?.let { DesktopController.sendKeyTap(it.id, KeyEvent.KEYCODE_ESCAPE) } }
                ImeKeyChip("Tab") { topWindow?.let { DesktopController.sendKeyTap(it.id, KeyEvent.KEYCODE_TAB) } }
                ImeKeyChip("Bksp") { topWindow?.let { DesktopController.sendKeyTap(it.id, KeyEvent.KEYCODE_DEL) } }
                ImeKeyChip("Enter") { topWindow?.let { DesktopController.sendKeyTap(it.id, KeyEvent.KEYCODE_ENTER) } }
            }
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(0x20FFFFFF))
                    .clickable { dismissBar() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(DeskIcons.Close, contentDescription = stringResource(R.string.desk_close), tint = Color(0xFFD0D0D6), modifier = Modifier.size(12.dp))
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(DesktopTheme.card)
                .border(1.dp, DesktopTheme.borderLight, RoundedCornerShape(4.dp))
                .clickable { raiseKeyboard() }
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                val placeholder = topWindow?.let { stringResource(R.string.desk_ime_bridge_hint, it.app.label) }
                    ?: stringResource(R.string.desk_ime_bridge_no_window)
                if (liveMode || composeText.isEmpty()) {
                    Text(placeholder, color = Color(0xFFB4B4BC), fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (liveMode) {
                    BasicTextField(
                        value = liveValue,
                        onValueChange = { v ->
                            val win = topWindow
                            if (win != null) {
                                val t = v.text
                                if (t.length < BRIDGE_SENTINEL.length) {
                                    DesktopController.sendKeyTap(win.id, KeyEvent.KEYCODE_DEL)
                                } else {
                                    val added = if (t.startsWith(BRIDGE_SENTINEL)) t.substring(BRIDGE_SENTINEL.length) else t
                                    added.split('\n').forEachIndexed { idx, part ->
                                        if (idx > 0) DesktopController.sendKeyTap(win.id, KeyEvent.KEYCODE_ENTER)
                                        if (part.isNotEmpty()) DesktopController.forwardText(win.id, part)
                                    }
                                }
                            }
                            liveValue = TextFieldValue(BRIDGE_SENTINEL, TextRange(BRIDGE_SENTINEL.length))
                        },
                        enabled = topWindow != null,
                        singleLine = true,
                        textStyle = TextStyle(color = Color.Transparent, fontSize = 13.5.sp),
                        cursorBrush = SolidColor(Color.Transparent),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { topWindow?.let { DesktopController.sendKeyTap(it.id, KeyEvent.KEYCODE_ENTER) } }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .desktopTextInput()
                            .onPreviewKeyEvent { e ->
                                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                                    dismissBar()
                                    true
                                } else false
                            },
                    )
                } else {
                    BasicTextField(
                        value = composeText,
                        onValueChange = { composeText = it },
                        enabled = topWindow != null,
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 13.5.sp),
                        cursorBrush = SolidColor(DesktopTheme.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitCompose(true) }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .desktopTextInput()
                            .onPreviewKeyEvent { e ->
                                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                                    dismissBar()
                                    true
                                } else false
                            },
                    )
                }
            }
            if (!liveMode && composeText.isNotEmpty()) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = topWindow != null) { submitCompose(false) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(DeskIcons.Send, contentDescription = stringResource(R.string.compose_send), tint = DesktopTheme.accent, modifier = Modifier.size(18.dp))
                }
            } else {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = topWindow != null) {
                            val win = topWindow ?: return@clickable
                            clipboard.getText()?.text?.takeIf { it.isNotEmpty() }?.let {
                                DesktopController.forwardText(win.id, it)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(DeskIcons.Paste, contentDescription = stringResource(R.string.compose_paste), tint = Color(0xFFB5B5BD), modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
private fun ImeKeyChip(label: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (active) DesktopTheme.accent else Color(0x22FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (active) DesktopTheme.onAccent else Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

// Desktop Lock Screen (Fluent style, Meta + L)
@Composable
internal fun DesktopLockOverlay(photoBitmap: ImageBitmap?, onUnlock: () -> Unit) {
    val now = rememberClockDate()
    val wallpaper by DesktopController.wallpaper.collectAsState()
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dateFmt = remember { SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()) }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { onUnlock() } },
    ) {
        DesktopWallpaperLayer(wallpaper, photoBitmap, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Color(0x56000000)))
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 84.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                timeFmt.format(now),
                color = Color.White,
                fontSize = 84.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-2).sp,
            )
            Text(
                dateFmt.format(now).replaceFirstChar { it.uppercase() },
                color = Color(0xE6FFFFFF),
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 56.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xCC242424))
                .border(1.dp, Color(0x36FFFFFF), RoundedCornerShape(6.dp))
                .clickable { onUnlock() }
                .padding(horizontal = 22.dp, vertical = 10.dp),
        ) {
            Text(stringResource(R.string.desk_lock_hint), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}
