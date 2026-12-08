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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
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

// Desktop Widgets (Clock + Calendar)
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
internal fun DesktopWidgetsView(modifier: Modifier = Modifier) {
    val now = rememberClockDate()
    val enabled by WidgetStore.enabled.collectAsState()
    Column(
        modifier = modifier.width(232.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Clock widget
        if (WidgetKind.Clock in enabled) WidgetCard {
            val clockFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
            val dayFmt = remember { SimpleDateFormat("EEEE, dd MMM", Locale.getDefault()) }
            Text(
                clockFmt.format(now),
                color = Color.White,
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                dayFmt.format(now),
                color = Color(0x99EBEBF5),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        if (WidgetKind.Month in enabled) MonthCalendarWidget(now)
        if (WidgetKind.Weather in enabled) WeatherWidget()
        if (WidgetKind.Events in enabled) EventsWidget()
        if (WidgetKind.Focus in enabled) FocusTimerWidget()
        if (WidgetKind.Notes in enabled) NotesWidget()
    }
}

@Composable
private fun FocusTimerWidget() {
    var remaining by remember { mutableIntStateOf(25 * 60) }
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(running) {
        while (running && remaining > 0) {
            delay(1_000)
            remaining--
        }
        if (remaining == 0) running = false
    }
    WidgetCard {
        Text(
            stringResource(R.string.desk_widget_focus),
            color = Color(0x99EBEBF5),
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "%02d:%02d".format(remaining / 60, remaining % 60),
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (running) "❚❚" else stringResource(R.string.desk_widget_start),
                color = Color(0xFF409CFF),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { if (remaining == 0) remaining = 25 * 60; running = !running }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Text(
                stringResource(R.string.desk_widget_reset),
                color = Color(0xFF8E8E93),
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { running = false; remaining = 25 * 60 }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun MonthCalendarWidget(now: Date) {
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
                            .background(if (isToday) Color(0xFF0A84FF) else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (day > 0) {
                            Text(
                                "$day",
                                color = if (isToday) Color.White else Color(0xFFE5E5EA),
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

// Spotlight (Meta + Space)
private data class SpotlightItem(
    val category: String,
    val title: String,
    val subtitle: String = "",
    val icon: ImageVector? = null,
    val app: LaunchableApp? = null,
    val action: () -> Unit,
)

@Composable
internal fun SpotlightOverlay(
    apps: List<LaunchableApp>,
    windows: List<AppWindow>,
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

    val results = buildSpotlightResults(context, query, apps, windows) { value ->
        clipboard.setText(AnnotatedString(value))
        DesktopController.showToast(context.getString(R.string.desk_copied, value))
    }

    LaunchedEffect(results.size) {
        if (selectedIndex >= results.size) selectedIndex = 0
    }

    val dismissAndHide: () -> Unit = {
        focusManager.clearFocus()
        softKeyboard?.hide()
        onDismiss()
    }

    val runSelected: () -> Unit = {
        results.getOrNull(selectedIndex)?.let {
            dismissAndHide()
            it.action()
        }
    }

    val taskbar = with(LocalDensity.current) { DesktopController.TASKBAR.toDp() }
    Box(
        Modifier
            .fillMaxSize()
            .padding(bottom = taskbar)
            .background(Color(0x55000000))
            .pointerInput(Unit) { detectTapGestures { dismissAndHide() } },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .padding(top = 84.dp)
                .width(580.dp)
                .shadow(28.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xF21C1C1E))
                .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(18.dp))
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(DeskIcons.Search, contentDescription = null, tint = Color(0xFF0A84FF), modifier = Modifier.size(20.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(stringResource(R.string.desk_spotlight_hint), color = Color(0xFF8E8E93), fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            selectedIndex = 0
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
                        cursorBrush = SolidColor(Color(0xFF0A84FF)),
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
            }

            if (results.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x1CFFFFFF)))
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .padding(8.dp)
                        .height((results.size.coerceAtMost(8) * 46).dp),
                ) {
                    itemsIndexed(results) { index, item ->
                        val source = remember { MutableInteractionSource() }
                        val hovered by source.collectIsHoveredAsState()
                        val selected = index == selectedIndex
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    when {
                                        selected -> Color(0x550A84FF)
                                        hovered -> Color(0x1EFFFFFF)
                                        else -> Color.Transparent
                                    },
                                )
                                .hoverable(source)
                                .clickable(interactionSource = source, indication = null) {
                                    dismissAndHide()
                                    item.action()
                                }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (item.app != null) {
                                val bmp = dev.kryvanta.olyvexis.desktop.rememberAppIcon(item.app)
                                if (bmp != null) {
                                    Image(bmp, contentDescription = null, modifier = Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)))
                                } else {
                                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x28FFFFFF)))
                                }
                            } else if (item.icon != null) {
                                Icon(item.icon, contentDescription = null, tint = Color(0xFF409CFF), modifier = Modifier.size(20.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(item.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (item.subtitle.isNotEmpty()) {
                                    Text(item.subtitle, color = Color(0x99EBEBF5), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text(item.category, color = Color(0xFF8E8E93), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun buildSpotlightResults(
    context: Context,
    query: String,
    apps: List<LaunchableApp>,
    windows: List<AppWindow>,
    onCopyAnswer: (String) -> Unit,
): List<SpotlightItem> {
    val q = foldAccents(query.trim())
    if (q.isEmpty()) {
        return windows.sortedByDescending { it.z }.take(5).map { w ->
            SpotlightItem(
                category = context.getString(R.string.desk_spotlight_window),
                title = w.app.label,
                app = w.app,
                action = { DesktopController.focus(w.id) },
            )
        }
    }

    val out = mutableListOf<SpotlightItem>()

    evalExpression(query.trim())?.let { result ->
        out += SpotlightItem(
            category = context.getString(R.string.desk_spotlight_answer),
            title = result,
            subtitle = context.getString(R.string.desk_spotlight_copy_hint),
            icon = DeskIcons.CheckCircle,
            action = { onCopyAnswer(result) },
        )
    }

    windows
        .filter { foldAccents(it.app.label).contains(q) }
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
        .filter { foldAccents(it.label).contains(q) }
        .take(6)
        .forEach { app ->
            out += SpotlightItem(
                category = context.getString(R.string.desk_spotlight_app),
                title = app.label,
                app = app,
                action = { DesktopController.open(app) },
            )
        }

    val actions = listOf(
        Triple(context.getString(R.string.desk_quick_settings), DeskIcons.Settings) { DesktopController.settingsOpen.value = true },
        Triple(context.getString(R.string.desk_settings_android), DeskIcons.Settings) { DesktopController.openAndroidSettings(context) },
        Triple(context.getString(R.string.desk_clipboard_title), DeskIcons.AppsGrid) { DesktopController.clipboardOpen.value = true },
        Triple(context.getString(R.string.desk_note_title), DeskIcons.AppsGrid) { DesktopController.toggleStickyNote() },
        Triple(context.getString(R.string.desk_lock_action), DeskIcons.Monitor) { DesktopController.lockDesktop() },
        Triple(context.getString(R.string.desk_quick_night), DeskIcons.NightLight) { DesktopController.toggleNightLight() },
        Triple(context.getString(R.string.desk_quick_widgets), DeskIcons.AppsGrid) { DesktopController.toggleWidgets() },
        Triple(context.getString(R.string.desk_quick_show_desktop), DeskIcons.Monitor) { DesktopController.minimizeAll() },
        Triple(context.getString(R.string.desk_menu_shortcuts), DeskIcons.Keyboard) { DesktopController.shortcutsOpen.value = true },
    )
    actions.filter { foldAccents(it.first).contains(q) }.forEach { (label, icon, act) ->
        out += SpotlightItem(
            category = context.getString(R.string.desk_spotlight_action),
            title = label,
            icon = icon,
            action = act,
        )
    }

    val presets by DesktopController.presets.collectAsState()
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

    return out.take(8)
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
    "Meta + 1..4" to stringResource(R.string.desk_shortcut_workspace),
    "Meta + Shift + 1..4" to stringResource(R.string.desk_shortcut_move_workspace),
    "Meta + /" to stringResource(R.string.desk_shortcut_help),
    "Esc" to stringResource(R.string.desk_shortcut_esc),
)

@Composable
internal fun ShortcutsOverlay(onDismiss: () -> Unit) {
    val rows = desktopShortcutRows()
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(460.dp)
                .shadow(28.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xF21C1C1E))
                .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(20.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.desk_shortcuts_title), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            rows.forEach { (key, desc) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        key,
                        color = Color(0xFF409CFF),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .width(150.dp)
                            .clip(RoundedCornerShape(6.dp))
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

// Desktop Settings
private enum class SettingsPane(
    val labelRes: Int,
    val descRes: Int,
    val icon: ImageVector,
    val badgeColor: Color,
    val group1: Boolean,
    val darkBadge: Boolean = false,
) {
    General(R.string.desk_settings_general, R.string.desk_settings_desc_general, DeskIcons.Settings, Color(0xFF7D7D82), true),
    Displays(R.string.desk_settings_displays, R.string.desk_settings_desc_displays, DeskIcons.Monitor, Color(0xFF0A84FF), true),
    DesktopDock(R.string.desk_settings_desktop_dock, R.string.desk_settings_desc_desktop, DeskIcons.AppsGrid, Color(0xFF2C2C2E), true, darkBadge = true),
    Wallpaper(R.string.desk_settings_wallpaper_tab, R.string.desk_settings_desc_wallpaper, DeskIcons.Wallpaper, Color(0xFF30B0C7), true),
    Multitasking(R.string.desk_settings_multitasking, R.string.desk_settings_desc_multitasking, DeskIcons.Recents, Color(0xFFAF52DE), false),
    Lock(R.string.desk_settings_privacy_lock, R.string.desk_settings_desc_lock, DeskIcons.Keys, Color(0xFF5E5CE6), false),
    Input(R.string.desk_settings_trackpad_mouse, R.string.desk_settings_desc_input, DeskIcons.Touchpad, Color(0xFF30D158), false),
}

@Composable
internal fun DesktopSettingsOverlay(
    wallpapers: List<List<Color>>,
    onDismiss: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { StreamSession.initPrefs(context) }

    val wallpaper by DesktopController.wallpaper.collectAsState()
    val nightLightMode by DesktopController.nightLightMode.collectAsState()
    val brightness by DesktopController.brightness.collectAsState()
    val showWidgets by DesktopController.showWidgets.collectAsState()
    val autoHide by DesktopController.autoHideTaskbar.collectAsState()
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

    fun openPane(next: SettingsPane) {
        if (next == selectedPane) return
        val trimmed = history.take(historyIndex + 1) + next
        history = trimmed
        historyIndex = trimmed.lastIndex
        selectedPane = next
    }

    fun stepHistory(delta: Int) {
        val nextIdx = historyIndex + delta
        if (nextIdx !in history.indices) return
        historyIndex = nextIdx
        selectedPane = history[nextIdx]
    }

    val sidebarBg = Color(0xFF252527)
    val contentBg = Color(0xFF1E1E20)
    val cardBg = Color(0xFF262629)
    val cardBorder = Color(0x12FFFFFF)
    val dividerColor = Color(0x14FFFFFF)
    val activeBlue = Color(0xFF0063E1)
    val accentBlue = Color(0xFF0A84FF)

    val query = foldAccents(searchQuery.trim())
    val visiblePanes = SettingsPane.entries.filter { pane ->
        query.isEmpty() || foldAccents(context.getString(pane.labelRes)).contains(query)
    }

    val density = LocalDensity.current
    val winWpx = with(density) { 820.dp.roundToPx() }
    val winHpx = with(density) { 560.dp.roundToPx() }
    var offsetX by remember { mutableFloatStateOf(((DesktopController.desktopWidth - winWpx) / 2f).coerceAtLeast(0f)) }
    var offsetY by remember { mutableFloatStateOf(((DesktopController.desktopHeight - DesktopController.TASKBAR - winHpx) / 2f).coerceAtLeast(0f)) }

    fun dragWindow(dx: Float, dy: Float) {
        val maxX = (DesktopController.desktopWidth - 120f).coerceAtLeast(0f)
        val maxY = (DesktopController.desktopHeight - DesktopController.TASKBAR - 48f).coerceAtLeast(0f)
        offsetX = (offsetX + dx).coerceIn(-winWpx + 120f, maxX)
        offsetY = (offsetY + dy).coerceIn(0f, maxY)
    }

    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .width(820.dp)
                .height(560.dp)
                .shadow(28.dp, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp))
                .background(contentBg)
                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(12.dp))
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            // Left sidebar
            Column(
                Modifier
                    .width(220.dp)
                    .fillMaxHeight()
                    .background(sidebarBg)
                    .padding(horizontal = 10.dp, vertical = 12.dp),
            ) {
                // Search field
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color(0xFF333336))
                        .border(1.dp, Color(0x14FFFFFF), RoundedCornerShape(7.dp))
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(DeskIcons.Search, contentDescription = null, tint = Color(0xFF9A9AA0), modifier = Modifier.size(13.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(stringResource(R.string.desk_settings_search), color = Color(0xFF8E8E93), fontSize = 12.5.sp)
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 12.5.sp),
                            cursorBrush = SolidColor(accentBlue),
                            modifier = Modifier.fillMaxWidth().desktopTextInput(),
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                // App identity header (also acts as window drag handle on the left rail)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                dragWindow(drag.x, drag.y)
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Brush.verticalGradient(listOf(Color(0xFF3A3A3F), Color(0xFF141416))))
                            .border(1.dp, Color(0x24FFFFFF), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(DeskIcons.Monitor, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Olyvexis", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            "${stringResource(R.string.desk_settings_desktop_mode)} · ${BuildConfig.VERSION_NAME}",
                            color = Color(0xFF9A9AA0),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    var addedDivider = false
                    visiblePanes.forEach { pane ->
                        if (!addedDivider && !pane.group1) {
                            addedDivider = true
                            if (visiblePanes.any { it.group1 }) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                        .height(1.dp)
                                        .background(dividerColor),
                                )
                            }
                        }
                        val active = selectedPane == pane
                        val hoverSource = remember { MutableInteractionSource() }
                        val hovered by hoverSource.collectIsHoveredAsState()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(31.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    when {
                                        active -> activeBlue
                                        hovered -> Color(0x10FFFFFF)
                                        else -> Color.Transparent
                                    },
                                )
                                .hoverable(hoverSource)
                                .clickable { openPane(pane) }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            SettingsIconBadge(
                                icon = pane.icon,
                                color = pane.badgeColor,
                                darkBorder = pane.darkBadge,
                                sizeDp = 20,
                                iconDp = 12,
                                radiusDp = 5,
                            )
                            Text(
                                stringResource(pane.labelRes),
                                color = if (active) Color.White else Color(0xFFE5E5EA),
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Box(Modifier.width(1.dp).fillMaxHeight().background(dividerColor))

            // Right detail pane
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(contentBg),
            ) {
                // Top navigation bar (< / > history, drag handle, and close button)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .pointerInput(Unit) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                dragWindow(drag.x, drag.y)
                            }
                        }
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HistoryNavButton(icon = DeskIcons.ArrowBack, enabled = historyIndex > 0) { stepHistory(-1) }
                    Spacer(Modifier.width(4.dp))
                    HistoryNavButton(icon = DeskIcons.ChevronRight, enabled = historyIndex < history.lastIndex) { stepHistory(1) }
                    Spacer(Modifier.weight(1f))
                    val closeHover = remember { MutableInteractionSource() }
                    val isCloseHovered by closeHover.collectIsHoveredAsState()
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isCloseHovered) Color(0x28FFFFFF) else Color.Transparent)
                            .hoverable(closeHover)
                            .clickable { onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(DeskIcons.Close, contentDescription = null, tint = Color(0xFFD0D0D6), modifier = Modifier.size(13.dp))
                    }
                }

                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Hero Summary Card
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(cardBg)
                            .border(1.dp, cardBorder, RoundedCornerShape(10.dp))
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        SettingsIconBadge(
                            icon = selectedPane.icon,
                            color = selectedPane.badgeColor,
                            darkBorder = selectedPane.darkBadge,
                            sizeDp = 52,
                            iconDp = 28,
                            radiusDp = 12,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(selectedPane.labelRes),
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            stringResource(selectedPane.descRes),
                            color = Color(0xFF9A9AA0),
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 17.sp,
                        )
                    }

                    when (selectedPane) {
                        SettingsPane.General -> {
                            SettingsCard(cardBg, cardBorder) {
                                SettingsActionRow(
                                    icon = DeskIcons.Settings,
                                    badgeColor = Color(0xFF7D7D82),
                                    title = stringResource(R.string.desk_settings_android),
                                    subtitle = stringResource(R.string.desk_settings_android_desc),
                                    actionLabel = stringResource(R.string.desk_settings_open),
                                    accent = accentBlue,
                                    onClick = {
                                        onDismiss()
                                        onOpenAndroidSettings()
                                    },
                                )
                            }
                            SettingsCard(cardBg, cardBorder) {
                                Column(Modifier.padding(vertical = 10.dp)) {
                                    Text(stringResource(R.string.stream_quality_label), color = Color.White, fontSize = 13.sp)
                                    Spacer(Modifier.height(8.dp))
                                    SettingsSegmentedRow(
                                        options = listOf(
                                            StreamQuality.Auto to stringResource(R.string.stream_quality_auto),
                                            StreamQuality.Balanced to stringResource(R.string.stream_quality_balanced),
                                            StreamQuality.Smooth to stringResource(R.string.stream_quality_smooth),
                                        ),
                                        selected = streamQuality,
                                        accent = accentBlue,
                                        onSelect = { StreamSession.setQuality(context, it) },
                                    )
                                }
                            }
                            SettingsCard(cardBg, cardBorder) {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    SettingsIconBadge(DeskIcons.Info, Color(0xFF636366), false, 22, 13, 6)
                                    Text(stringResource(R.string.desk_settings_about), color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    Text("Olyvexis ${BuildConfig.VERSION_NAME} · Kryvanta", color = Color(0xFF9A9AA0), fontSize = 12.sp)
                                }
                            }
                        }

                        SettingsPane.Displays -> {
                            SettingsCard(cardBg, cardBorder) {
                                Column(Modifier.padding(vertical = 10.dp)) {
                                    Text(stringResource(R.string.desk_display_scale), color = Color.White, fontSize = 13.sp)
                                    Spacer(Modifier.height(8.dp))
                                    SettingsSegmentedRow(
                                        options = listOf(
                                            0.85f to "85%",
                                            1.0f to "100%",
                                            1.25f to "125%",
                                            1.5f to "150%",
                                        ),
                                        selected = displayScale,
                                        accent = accentBlue,
                                        onSelect = { DesktopController.setDisplayScale(it) },
                                    )
                                }
                                SettingsDivider()
                                Box(Modifier.padding(vertical = 4.dp)) {
                                    SettingsToggleRow(stringResource(R.string.desk_high_refresh_rate), highRefreshRate) {
                                        DesktopController.setHighRefreshRate(!highRefreshRate)
                                    }
                                }
                                SettingsDivider()
                                Column(Modifier.padding(vertical = 8.dp)) {
                                    SettingsSliderRow(
                                        label = stringResource(R.string.desk_settings_brightness),
                                        value = brightness,
                                        range = 0.35f..1f,
                                        valueText = "${(brightness * 100).toInt()}%",
                                        accent = accentBlue,
                                        onChange = { DesktopController.setBrightness(it) },
                                    )
                                }
                                SettingsDivider()
                                Column(Modifier.padding(vertical = 10.dp)) {
                                    Text(stringResource(R.string.desk_quick_night), color = Color.White, fontSize = 13.sp)
                                    Spacer(Modifier.height(8.dp))
                                    SettingsSegmentedRow(
                                        options = listOf(
                                            0 to stringResource(R.string.desk_night_off),
                                            1 to stringResource(R.string.desk_night_schedule),
                                            2 to stringResource(R.string.desk_night_always),
                                        ),
                                        selected = nightLightMode,
                                        accent = accentBlue,
                                        onSelect = { DesktopController.setNightLightMode(it) },
                                    )
                                }
                            }
                        }

                        SettingsPane.DesktopDock -> {
                            SettingsCard(cardBg, cardBorder) {
                                Column(Modifier.padding(vertical = 10.dp)) {
                                    Text(stringResource(R.string.desk_icon_size), color = Color.White, fontSize = 13.sp)
                                    Spacer(Modifier.height(8.dp))
                                    SettingsSegmentedRow(
                                        options = listOf(
                                            0 to stringResource(R.string.desk_size_small),
                                            1 to stringResource(R.string.desk_size_medium),
                                            2 to stringResource(R.string.desk_size_large),
                                        ),
                                        selected = iconSize,
                                        accent = accentBlue,
                                        onSelect = { DesktopController.setIconSize(it) },
                                    )
                                }
                                SettingsDivider()
                                Box(Modifier.padding(vertical = 4.dp)) {
                                    SettingsToggleRow(stringResource(R.string.desk_quick_autohide), autoHide) {
                                        DesktopController.toggleAutoHideTaskbar()
                                    }
                                }
                                SettingsDivider()
                                Box(Modifier.padding(vertical = 4.dp)) {
                                    SettingsToggleRow(stringResource(R.string.desk_dnd), doNotDisturb) {
                                        DesktopController.toggleDoNotDisturb()
                                    }
                                }
                            }
                            SettingsCard(cardBg, cardBorder) {
                                Column(Modifier.padding(vertical = 6.dp)) {
                                    SettingsToggleRow(stringResource(R.string.desk_quick_widgets), showWidgets) {
                                        DesktopController.toggleWidgets()
                                    }
                                    if (showWidgets) {
                                        Spacer(Modifier.height(6.dp))
                                        WidgetToggles(accentBlue)
                                        Spacer(Modifier.height(4.dp))
                                    }
                                }
                            }
                        }

                        SettingsPane.Wallpaper -> {
                            val tiles = buildList<Pair<Int, List<Color>>> {
                                add(DesktopController.DEFAULT_WALLPAPER to listOf(Color(0xFF1E3A8A), Color(0xFF4C1D95), Color(0xFF0E7490)))
                                wallpapers.forEachIndexed { idx, colors -> add(idx to colors) }
                            }
                            SettingsCard(cardBg, cardBorder) {
                                val photoWall by DesktopController.photoWallpaper.collectAsState()
                                Column(Modifier.padding(vertical = 12.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            stringResource(R.string.desk_settings_wallpaper),
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            stringResource(R.string.wallpaper_choose_photo),
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (wallpaper == DesktopController.WALLPAPER_PHOTO) accentBlue else Color(0x1EFFFFFF))
                                                .clickable { DesktopController.wallpaperPicker?.invoke() }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                        if (photoWall != null && wallpaper != DesktopController.WALLPAPER_PHOTO) {
                                            Text(
                                                stringResource(R.string.wallpaper_use_photo),
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color(0x1EFFFFFF))
                                                    .clickable { DesktopController.setWallpaper(DesktopController.WALLPAPER_PHOTO) }
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    tiles.chunked(3).forEach { rowTiles ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            rowTiles.forEach { (idx, colors) ->
                                                val active = wallpaper == idx
                                                Box(
                                                    Modifier
                                                        .weight(1f)
                                                        .height(58.dp)
                                                        .clip(RoundedCornerShape(7.dp))
                                                        .background(Brush.linearGradient(colors))
                                                        .border(
                                                            width = if (active) 2.dp else 1.dp,
                                                            color = if (active) accentBlue else Color(0x28FFFFFF),
                                                            shape = RoundedCornerShape(7.dp),
                                                        )
                                                        .clickable { DesktopController.setWallpaper(idx) }
                                                        .padding(7.dp),
                                                    contentAlignment = Alignment.BottomStart,
                                                ) {
                                                    if (idx < 0) {
                                                        Text(
                                                            stringResource(R.string.desk_settings_wallpaper_dynamic),
                                                            color = Color.White,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                        )
                                                    }
                                                }
                                            }
                                            repeat(3 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                        Spacer(Modifier.height(8.dp))
                                    }
                                }
                            }
                        }

                        SettingsPane.Multitasking -> {
                            val presets by DesktopController.presets.collectAsState()
                            var presetName by remember { mutableStateOf("") }
                            SettingsCard(cardBg, cardBorder) {
                                SettingsActionRow(
                                    icon = DeskIcons.Minimize,
                                    badgeColor = Color(0xFFAF52DE),
                                    title = stringResource(R.string.desk_menu_minimize_all),
                                    subtitle = "",
                                    actionLabel = "",
                                    accent = accentBlue,
                                    onClick = {
                                        onDismiss()
                                        DesktopController.minimizeAll()
                                    },
                                )
                                SettingsDivider()
                                SettingsActionRow(
                                    icon = DeskIcons.Close,
                                    badgeColor = Color(0xFFFF453A),
                                    title = stringResource(R.string.desk_menu_close_all),
                                    subtitle = "",
                                    actionLabel = "",
                                    accent = accentBlue,
                                    onClick = {
                                        onDismiss()
                                        DesktopController.closeAll()
                                    },
                                )
                                SettingsDivider()
                                SettingsActionRow(
                                    icon = DeskIcons.Keys,
                                    badgeColor = Color(0xFFFF9F0A),
                                    title = stringResource(R.string.desk_menu_shortcuts),
                                    subtitle = "",
                                    actionLabel = "",
                                    accent = accentBlue,
                                    onClick = {
                                        onDismiss()
                                        DesktopController.shortcutsOpen.value = true
                                    },
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            SettingsCard(cardBg, cardBorder) {
                                Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(stringResource(R.string.desk_layouts_title), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .height(32.dp)
                                                .clip(RoundedCornerShape(7.dp))
                                                .background(Color(0xFF333336))
                                                .border(1.dp, Color(0x14FFFFFF), RoundedCornerShape(7.dp))
                                                .padding(horizontal = 10.dp),
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            if (presetName.isEmpty()) {
                                                Text(stringResource(R.string.desk_layout_hint), color = Color(0xFF8E8E93), fontSize = 12.sp)
                                            }
                                            BasicTextField(
                                                value = presetName,
                                                onValueChange = { presetName = it },
                                                singleLine = true,
                                                textStyle = TextStyle(color = Color.White, fontSize = 12.5.sp),
                                                cursorBrush = SolidColor(accentBlue),
                                                modifier = Modifier.fillMaxWidth().desktopTextInput(),
                                            )
                                        }
                                        Text(
                                            stringResource(R.string.desk_layout_save),
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(7.dp))
                                                .background(accentBlue)
                                                .clickable {
                                                    DesktopController.saveCurrentPreset(presetName)
                                                    presetName = ""
                                                }
                                                .padding(horizontal = 12.dp, vertical = 7.dp),
                                        )
                                    }
                                    if (presets.isEmpty()) {
                                        Text(stringResource(R.string.desk_layouts_empty), color = Color(0xFF8E8E93), fontSize = 12.sp)
                                    } else {
                                        presets.forEach { preset ->
                                            Row(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(Color(0x14FFFFFF))
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(preset.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                                    Text(stringResource(R.string.desk_layout_apps_count, preset.windows.size), color = Color(0xFF9A9AA0), fontSize = 11.sp)
                                                }
                                                Text(
                                                    stringResource(R.string.desk_layout_open),
                                                    color = Color(0xFF409CFF),
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .clickable {
                                                            onDismiss()
                                                            DesktopController.applyPreset(context, preset.name)
                                                        }
                                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                                Text(
                                                    stringResource(R.string.desk_layout_delete),
                                                    color = Color(0xFFFF453A),
                                                    fontSize = 12.sp,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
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
                            SettingsCard(cardBg, cardBorder) {
                                SettingsActionRow(
                                    icon = DeskIcons.Keys,
                                    badgeColor = Color(0xFF5E5CE6),
                                    title = stringResource(R.string.desk_lock_action),
                                    subtitle = "",
                                    actionLabel = "",
                                    accent = accentBlue,
                                    onClick = {
                                        onDismiss()
                                        DesktopController.lockDesktop()
                                    },
                                )
                                SettingsDivider()
                                Column(Modifier.padding(vertical = 10.dp)) {
                                    Text(stringResource(R.string.desk_autolock_label), color = Color.White, fontSize = 13.sp)
                                    Spacer(Modifier.height(8.dp))
                                    SettingsSegmentedRow(
                                        options = listOf(
                                            0 to stringResource(R.string.desk_autolock_never),
                                            5 to stringResource(R.string.desk_autolock_min, 5),
                                            10 to stringResource(R.string.desk_autolock_min, 10),
                                            15 to stringResource(R.string.desk_autolock_min, 15),
                                            30 to stringResource(R.string.desk_autolock_min, 30),
                                        ),
                                        selected = lockIdleMinutes,
                                        accent = accentBlue,
                                        onSelect = { DesktopController.setLockIdleMinutes(it) },
                                    )
                                }
                                SettingsDivider()
                                SettingsActionRow(
                                    icon = DeskIcons.Copy,
                                    badgeColor = Color(0xFF30B0C7),
                                    title = stringResource(R.string.desk_clipboard_title),
                                    subtitle = "",
                                    actionLabel = "",
                                    accent = accentBlue,
                                    onClick = {
                                        onDismiss()
                                        DesktopController.clipboardOpen.value = true
                                    },
                                )
                            }
                        }

                        SettingsPane.Input -> {
                            val windowIme by DesktopController.windowImeEnabled.collectAsState()
                            val mouseAsTouch by DesktopController.mouseAsTouchEnabled.collectAsState()
                            SettingsCard(cardBg, cardBorder) {
                                SettingsActionRow(
                                    icon = DeskIcons.Keyboard,
                                    badgeColor = Color(0xFF0A84FF),
                                    title = stringResource(R.string.desk_ime_bridge),
                                    subtitle = "",
                                    actionLabel = stringResource(R.string.desk_settings_open),
                                    accent = accentBlue,
                                    onClick = {
                                        onDismiss()
                                        if (!DesktopController.imeBridgeOpen.value) DesktopController.toggleImeBridge()
                                    },
                                )
                                SettingsDivider()
                                Box(Modifier.padding(vertical = 4.dp)) {
                                    SettingsToggleRow(stringResource(R.string.desk_window_ime_setting), windowIme) {
                                        DesktopController.setWindowImeEnabled(it)
                                    }
                                }
                                SettingsDivider()
                                Box(Modifier.padding(vertical = 4.dp)) {
                                    SettingsToggleRow(stringResource(R.string.desk_mouse_as_touch_setting), mouseAsTouch) {
                                        DesktopController.setMouseAsTouchEnabled(it)
                                    }
                                }
                                SettingsDivider()
                                Column(Modifier.padding(vertical = 8.dp)) {
                                    SettingsSliderRow(
                                        label = stringResource(R.string.setting_pointer),
                                        value = pointerSpeed,
                                        range = 0.6f..4f,
                                        valueText = "%.1fx".format(Locale.US, pointerSpeed),
                                        accent = accentBlue,
                                        onChange = { InputSettings.setPointerSpeed(context, it) },
                                    )
                                }
                                SettingsDivider()
                                Column(Modifier.padding(vertical = 8.dp)) {
                                    SettingsSliderRow(
                                        label = stringResource(R.string.setting_scroll),
                                        value = scrollSpeed,
                                        range = 0.8f..5f,
                                        valueText = "%.1fx".format(Locale.US, scrollSpeed),
                                        accent = accentBlue,
                                        onChange = { InputSettings.setScrollSpeed(context, it) },
                                    )
                                }
                                SettingsDivider()
                                Box(Modifier.padding(vertical = 4.dp)) {
                                    SettingsToggleRow(stringResource(R.string.setting_natural_scroll), naturalScroll) {
                                        InputSettings.setNaturalScrolling(context, it)
                                    }
                                }
                                SettingsDivider()
                                Box(Modifier.padding(vertical = 4.dp)) {
                                    SettingsToggleRow(stringResource(R.string.setting_pointer_accel), pointerAccel) {
                                        InputSettings.setPointerAcceleration(context, it)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsIconBadge(
    icon: ImageVector,
    color: Color,
    darkBorder: Boolean,
    sizeDp: Int,
    iconDp: Int,
    radiusDp: Int,
) {
    val shape = RoundedCornerShape(radiusDp.dp)
    Box(
        Modifier
            .size(sizeDp.dp)
            .clip(shape)
            .background(color)
            .then(
                if (darkBorder) Modifier.border(1.dp, Color(0x28FFFFFF), shape)
                else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(iconDp.dp))
    }
}

@Composable
private fun HistoryNavButton(icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    Box(
        Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (enabled && hovered) Color(0x14FFFFFF) else Color.Transparent)
            .hoverable(hoverSource)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = if (enabled) 0.8f else 0.28f),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun SettingsCard(cardBg: Color, cardBorder: Color, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cardBg)
            .border(1.dp, cardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp),
    ) {
        content()
    }
}

@Composable
private fun SettingsDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x10FFFFFF)))
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    badgeColor: Color,
    title: String,
    subtitle: String,
    actionLabel: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsIconBadge(icon, badgeColor, false, 22, 13, 6)
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, color = Color(0xFF9A9AA0), fontSize = 11.5.sp)
            }
        }
        if (actionLabel.isNotEmpty()) {
            Text(actionLabel, color = accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Icon(DeskIcons.ChevronRight, contentDescription = null, tint = Color(0x5CEBEBF5), modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun <T> SettingsSegmentedRow(
    options: List<Pair<T, String>>,
    selected: T,
    accent: Color,
    onSelect: (T) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(Color(0x12FFFFFF))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (on) accent else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (on) Color.White else Color(0xCCFFFFFF),
                    fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color(0xFFF5F5F7), fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF30D158),
                uncheckedThumbColor = Color(0xFFE5E5EA),
                uncheckedTrackColor = Color(0x28FFFFFF),
            ),
        )
    }
}

@Composable
private fun SettingsSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    accent: Color,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color(0xFFF5F5F7), fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(valueText, color = Color(0xFF9A9AA0), fontSize = 12.sp)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = accent),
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
    val accent = Color(0xFF0A84FF)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(440.dp)
                .shadow(28.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xF21C1C1E))
                .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(20.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.desk_clipboard_title), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (items.isNotEmpty()) {
                    Text(
                        stringResource(R.string.desk_clipboard_clear),
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { DesktopClipboard.clear() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            if (items.isEmpty()) {
                Text(stringResource(R.string.desk_clipboard_empty), color = Color(0xFF8E8E93), fontSize = 13.sp, modifier = Modifier.padding(vertical = 18.dp))
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(items) { entry ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x14FFFFFF))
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
            .shadow(16.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xEA2B2412))
            .border(1.dp, Color(0x44FBBF24), RoundedCornerShape(16.dp))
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
                Icon(DeskIcons.Close, contentDescription = null, tint = Color(0xFFFDE68A), modifier = Modifier.size(11.dp))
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
            .width(680.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xF2222226))
            .border(1.dp, Color(0x2BFFFFFF), RoundedCornerShape(14.dp))
            .pointerInput(Unit) { detectTapGestures { raiseKeyboard() } }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(DeskIcons.Keyboard, contentDescription = null, tint = Color(0xFF0A84FF), modifier = Modifier.size(16.dp))
            Text(
                topWindow?.app?.label ?: stringResource(R.string.desk_ime_bridge_no_window),
                color = if (topWindow != null) Color.White else Color(0xFF8E8E93),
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
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF323236))
                .border(1.dp, Color(0x20FFFFFF), RoundedCornerShape(10.dp))
                .clickable { raiseKeyboard() }
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                val placeholder = topWindow?.let { stringResource(R.string.desk_ime_bridge_hint, it.app.label) }
                    ?: stringResource(R.string.desk_ime_bridge_no_window)
                if (liveMode || composeText.isEmpty()) {
                    Text(placeholder, color = Color(0xFF8E8E93), fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                        cursorBrush = SolidColor(Color(0xFF0A84FF)),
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
                    Icon(DeskIcons.Send, contentDescription = stringResource(R.string.compose_send), tint = Color(0xFF0A84FF), modifier = Modifier.size(18.dp))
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
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) Color(0xFF0A84FF) else Color(0x22FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

// Desktop Lock Screen (Meta + L)
@Composable
internal fun DesktopLockOverlay(onUnlock: () -> Unit) {
    val now = rememberClockDate()
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xEB0E0E10))
            .pointerInput(Unit) { detectTapGestures { onUnlock() } },
        contentAlignment = Alignment.Center,
    ) {
        val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
        val dateFmt = remember { SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()) }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                timeFmt.format(now),
                color = Color.White,
                fontSize = 72.sp,
                fontWeight = FontWeight.Thin,
            )
            Text(
                dateFmt.format(now),
                color = Color(0x99EBEBF5),
                fontSize = 16.sp,
            )
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(Color(0x1EFFFFFF))
                    .border(1.dp, Color(0x2EFFFFFF), CircleShape)
                    .clickable { onUnlock() }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.desk_lock_hint), color = Color(0xFFE5E5EA), fontSize = 13.sp)
            }
        }
    }
}
