package dev.kryvanta.olyvexis.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kryvanta.olyvexis.BuildConfig
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.desktop.desktopShortcutRows
import dev.kryvanta.olyvexis.display.HyperOsDisplayUnlocker
import dev.kryvanta.olyvexis.input.InputSettings
import dev.kryvanta.olyvexis.onboarding.ShizukuStepContent
import dev.kryvanta.olyvexis.shizuku.ShizukuState
import dev.kryvanta.olyvexis.stream.QrCode
import dev.kryvanta.olyvexis.stream.StreamQuality
import dev.kryvanta.olyvexis.stream.StreamSession
import dev.kryvanta.olyvexis.stream.StreamState
import dev.kryvanta.olyvexis.update.CrashReporter
import dev.kryvanta.olyvexis.update.OlyvexisDiagnostics
import dev.kryvanta.olyvexis.update.UpdateChecker
import kotlinx.coroutines.launch

/* Bottom sheets: dark surface, large title, minimal text. */

private val SheetColor = DeskColors.Surface
private val RowColor = DeskColors.SurfaceElevated

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhoneSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
        contentColor = DeskColors.TextPrimary,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text(title, color = DeskColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            content()
        }
    }
}

@Composable
private fun PrimaryButton(text: String, color: Color = DeskColors.Accent, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
        shape = RoundedCornerShape(DeskRadius.Control),
        modifier = Modifier.fillMaxWidth().height(50.dp),
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DeskRadius.Control))
            .background(RowColor)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = DeskColors.IconMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(title, color = DeskColors.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
        trailing()
    }
}

// Laptop (Wi-Fi)
@Composable
fun LaptopSheet(state: StreamState, onStart: () -> Unit, onStop: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val quality by StreamSession.quality.collectAsState()
    val targetFps by StreamSession.targetFps.collectAsState()
    val legacyTvMode by StreamSession.legacyTvMode.collectAsState()
    LaunchedEffect(Unit) { StreamSession.initPrefs(context) }
    PhoneSheet(stringResource(R.string.sheet_laptop_title), onDismiss) {
        when (state) {
            StreamState.Idle, is StreamState.Failed -> {
                Text(
                    stringResource(R.string.sheet_laptop_desc),
                    color = DeskColors.TextCaption,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.stream_quality_label), color = DeskColors.TextCaption, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        StreamQuality.Ultra to R.string.stream_quality_ultra,
                        StreamQuality.Auto to R.string.stream_quality_auto,
                        StreamQuality.Balanced to R.string.stream_quality_balanced,
                        StreamQuality.Smooth to R.string.stream_quality_smooth,
                    ).forEach { (q, labelRes) ->
                        val active = quality == q
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(DeskRadius.Control))
                                .background(if (active) DeskColors.Accent else RowColor)
                                .clickable { StreamSession.setQuality(context, q) }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(labelRes),
                                color = if (active) Color.White else DeskColors.TextCaption,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.stream_fps_label), color = DeskColors.TextCaption, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(120 to R.string.stream_fps_120, 60 to R.string.stream_fps_60, 30 to R.string.stream_fps_30).forEach { (fps, labelRes) ->
                        val active = targetFps == fps
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(DeskRadius.Control))
                                .background(if (active) DeskColors.Accent else RowColor)
                                .clickable { StreamSession.setTargetFps(context, fps) }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(labelRes),
                                color = if (active) Color.White else DeskColors.TextCaption,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                SettingRow(
                    DeskIcons.Monitor,
                    stringResource(R.string.stream_legacy_tv_title),
                    onClick = { StreamSession.setLegacyTvMode(context, !legacyTvMode) },
                ) {
                    Switch(
                        checked = legacyTvMode,
                        onCheckedChange = { StreamSession.setLegacyTvMode(context, it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = DeskColors.Accent,
                        ),
                    )
                }
                if (legacyTvMode) {
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.stream_legacy_tv_desc), color = DeskColors.TextCaption, fontSize = 12.sp)
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.sheet_laptop_open_access_warning), color = DeskColors.Warning, fontSize = 12.sp)
                if (state is StreamState.Failed) {
                    Spacer(Modifier.height(10.dp))
                    Text(state.message, color = DeskColors.Error, fontSize = 13.sp)
                }
                Spacer(Modifier.height(18.dp))
                PrimaryButton(stringResource(R.string.sheet_laptop_start), onClick = onStart)
            }
            StreamState.Starting -> {
                Text(stringResource(R.string.sheet_laptop_starting), color = DeskColors.TextCaption, fontSize = 14.sp)
            }
            is StreamState.Running -> {
                var copiedUrl by remember(state.urls) { mutableStateOf<String?>(null) }
                var copiedPin by remember(state.pairingPin) { mutableStateOf(false) }
                val primaryQr = remember(state.qrUrl) { state.qrUrl?.let { QrCode.encode(it) } }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (primaryQr != null) {
                        Column(
                            Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier
                                    .size(152.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White)
                                    .padding(10.dp),
                            ) {
                                Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
                                    val cell = size.width / primaryQr.size
                                    for (y in 0 until primaryQr.size) {
                                        for (x in 0 until primaryQr.size) {
                                            if (primaryQr[x, y]) {
                                                drawRect(
                                                    Color.Black,
                                                    topLeft = Offset(x * cell, y * cell),
                                                    size = Size(cell + 0.5f, cell + 0.5f),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.sheet_laptop_qr_hint),
                                color = DeskColors.TextCaption,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(DeskRadius.Control))
                            .background(RowColor)
                            .clickable {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(ClipData.newPlainText("Olyvexis PIN", state.pairingPin))
                                copiedPin = true
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.sheet_laptop_pin_label),
                                color = DeskColors.TextCaption,
                                fontSize = 12.sp,
                            )
                            Text(
                                state.pairingPin,
                                color = DeskColors.TextPrimary,
                                fontSize = 20.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            stringResource(if (copiedPin) R.string.sheet_laptop_copied else R.string.sheet_laptop_copy),
                            color = if (copiedPin) DeskColors.Success else DeskColors.Accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(
                            if (state.legacyTvMode) R.string.sheet_laptop_legacy_tv_open_url
                            else R.string.sheet_laptop_open_url,
                        ),
                        color = DeskColors.TextCaption,
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    if (state.urls.isEmpty()) {
                        Text(stringResource(R.string.sheet_laptop_no_ip), color = DeskColors.Warning, fontSize = 14.sp)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.urls.forEach { url ->
                            val isCopied = copiedUrl == url
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(DeskRadius.Control))
                                    .background(RowColor)
                                    .clickable {
                                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("Olyvexis URL", url))
                                        copiedUrl = url
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    url,
                                    color = DeskColors.TextPrimary,
                                    fontSize = 15.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    stringResource(if (isCopied) R.string.sheet_laptop_copied else R.string.sheet_laptop_copy),
                                    color = if (isCopied) DeskColors.Success else DeskColors.Accent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    if (state.urls.any { it.startsWith("https://") }) {
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.sheet_laptop_cert_hint), color = DeskColors.TextCaption, fontSize = 12.sp)
                        if (state.httpUrls.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.sheet_laptop_tv_http_title), color = DeskColors.TextCaption, fontSize = 12.sp)
                            Spacer(Modifier.height(6.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.httpUrls.forEach { url ->
                                    val isCopied = copiedUrl == url
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(DeskRadius.Control))
                                            .background(RowColor)
                                            .clickable {
                                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                                clipboard?.setPrimaryClip(ClipData.newPlainText("Olyvexis TV HTTP URL", url))
                                                copiedUrl = url
                                            }
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            url,
                                            color = DeskColors.TextPrimary,
                                            fontSize = 14.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            stringResource(if (isCopied) R.string.sheet_laptop_copied else R.string.sheet_laptop_copy),
                                            color = if (isCopied) DeskColors.Success else DeskColors.Accent,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(stringResource(R.string.sheet_laptop_usb_title), color = DeskColors.TextCaption, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    val usbCmd = state.usbReverseCommand
                    val usbUrl = state.usbLocalUrl
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(usbCmd to "Olyvexis ADB", usbUrl to "Olyvexis USB URL").forEach { (value, label) ->
                            val isCopied = copiedUrl == value
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(DeskRadius.Control))
                                    .background(RowColor)
                                    .clickable {
                                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                                        clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
                                        copiedUrl = value
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    value,
                                    color = DeskColors.TextPrimary,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stringResource(if (isCopied) R.string.sheet_laptop_copied else R.string.sheet_laptop_copy),
                                    color = if (isCopied) DeskColors.Success else DeskColors.Accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(DeskRadius.Control)).background(RowColor).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (state.clients == 0) stringResource(R.string.status_no_viewers)
                            else stringResource(R.string.status_viewers_count, state.clients),
                            color = if (state.clients == 0) DeskColors.TextCaption else DeskColors.Success,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${state.width}x${state.height} · ${state.frameRate} fps",
                            color = DeskColors.TextCaption,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.sheet_laptop_open_access_warning), color = DeskColors.Warning, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.sheet_laptop_http_warning), color = DeskColors.Warning, fontSize = 12.sp)
                    Spacer(Modifier.height(20.dp))
                    PrimaryButton(stringResource(R.string.sheet_laptop_stop), color = DeskColors.SurfaceInteractive, onClick = onStop)
                }
            }
        }
    }
}

// Settings
@Composable
fun SettingsSheet(
    shizuku: ShizukuState,
    onShizuku: () -> Unit,
    onGuide: () -> Unit,
    onKeys: () -> Unit,
    onMouseCheck: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val pointer by InputSettings.pointerSpeed.collectAsState()
    val scroll by InputSettings.scrollSpeed.collectAsState()
    val natural by InputSettings.naturalScrolling.collectAsState()
    val accel by InputSettings.pointerAcceleration.collectAsState()
    val wallpaper by DesktopController.wallpaper.collectAsState()
    PhoneSheet(stringResource(R.string.sheet_settings_title), onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SliderRow(DeskIcons.Touchpad, stringResource(R.string.setting_pointer), pointer, 0.6f..4f) {
                InputSettings.setPointerSpeed(context, it)
            }
            SliderRow(DeskIcons.Scroll, stringResource(R.string.setting_scroll), scroll, 0.8f..5f) {
                InputSettings.setScrollSpeed(context, it)
            }
            SettingRow(DeskIcons.SwapHoriz, stringResource(R.string.setting_natural_scroll)) {
                Switch(checked = natural, onCheckedChange = { InputSettings.setNaturalScrolling(context, it) }, colors = switchColors())
            }
            SettingRow(DeskIcons.Touchpad, stringResource(R.string.setting_pointer_accel)) {
                Switch(checked = accel, onCheckedChange = { InputSettings.setPointerAcceleration(context, it) }, colors = switchColors())
            }
            SettingRow(DeskIcons.Refresh, stringResource(R.string.setting_reset), onClick = { InputSettings.reset(context) })
            if (wallpaper != DesktopController.DEFAULT_WALLPAPER) {
                SettingRow(
                    DeskIcons.Wallpaper,
                    stringResource(R.string.wallpaper_reset_default),
                    onClick = DesktopController::resetWallpaper,
                )
            }
            Spacer(Modifier.height(8.dp))
            SettingRow(DeskIcons.Usb, stringResource(R.string.setting_shizuku), onClick = onShizuku) {
                Text(
                    if (shizuku == ShizukuState.Ready) stringResource(R.string.setting_shizuku_ready)
                    else stringResource(R.string.setting_shizuku_not_ready),
                    color = if (shizuku == ShizukuState.Ready) DeskColors.Success else DeskColors.Warning,
                    fontSize = 13.sp,
                )
            }
            val unlockScope = rememberCoroutineScope()
            var unlockRunning by remember { mutableStateOf(false) }
            var unlockStatus by remember { mutableStateOf<String?>(null) }
            SettingRow(
                DeskIcons.Usb,
                stringResource(if (unlockRunning) R.string.setting_hyperos_unlocking else R.string.setting_hyperos_unlock),
                onClick = {
                    if (!unlockRunning) {
                        unlockRunning = true
                        unlockScope.launch {
                            unlockStatus = HyperOsDisplayUnlocker.applyRootExternalDisplayFix(context.packageName)
                            unlockRunning = false
                        }
                    }
                },
            ) {
                Icon(DeskIcons.ChevronRight, contentDescription = null, tint = DeskColors.TextCaption, modifier = Modifier.size(18.dp))
            }
            unlockStatus?.let { msg ->
                Text(
                    msg,
                    color = DeskColors.TextCaption,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
            SettingRow(DeskIcons.Mouse, stringResource(R.string.mouse_check_title), onClick = onMouseCheck) {
                Icon(DeskIcons.ChevronRight, contentDescription = null, tint = DeskColors.TextCaption, modifier = Modifier.size(18.dp))
            }
            SettingRow(DeskIcons.Keys, stringResource(R.string.sheet_keys_title), onClick = onKeys) {
                Icon(DeskIcons.ChevronRight, contentDescription = null, tint = DeskColors.TextCaption, modifier = Modifier.size(18.dp))
            }
            SettingRow(DeskIcons.Help, stringResource(R.string.setting_guide), onClick = onGuide) {
                Icon(DeskIcons.ChevronRight, contentDescription = null, tint = DeskColors.TextCaption, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.height(8.dp))
            UpdateRows()
            SettingRow(DeskIcons.Info, stringResource(R.string.setting_copy_diagnostics), onClick = {
                unlockScope.launch {
                    val report = OlyvexisDiagnostics.buildFullReport(context, shizuku)
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("Olyvexis diagnostics", report))
                    Toast.makeText(context, context.getString(R.string.setting_diagnostics_copied), Toast.LENGTH_SHORT).show()
                }
            }) {
                Icon(DeskIcons.ChevronRight, contentDescription = null, tint = DeskColors.TextCaption, modifier = Modifier.size(18.dp))
            }
            SettingRow(DeskIcons.Help, stringResource(R.string.setting_report_bug), onClick = {
                UpdateChecker.openUrl(context, CrashReporter.bugReportUrl())
            }) {
                Icon(DeskIcons.ChevronRight, contentDescription = null, tint = DeskColors.TextCaption, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Olyvexis ${BuildConfig.VERSION_NAME} · Kryvanta",
                color = DeskColors.TextCaption,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SliderRow(icon: ImageVector, title: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(DeskRadius.Control)).background(RowColor).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = DeskColors.IconMuted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(title, color = DeskColors.TextPrimary, fontSize = 15.sp)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, colors = sliderColors(), modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = DeskColors.Accent, inactiveTrackColor = DeskColors.BorderMedium)

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = DeskColors.Success,
    uncheckedThumbColor = DeskColors.TextMuted,
    uncheckedTrackColor = DeskColors.SurfaceInteractive,
    uncheckedBorderColor = DeskColors.BorderSubtle,
)

// Shizuku
@Composable
fun ShizukuSheet(state: ShizukuState, onDismiss: () -> Unit) {
    PhoneSheet(stringResource(R.string.sheet_shizuku_title), onDismiss) {
        Text(
            stringResource(R.string.sheet_shizuku_desc),
            color = DeskColors.TextCaption,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(16.dp))
        Column(Modifier.verticalScroll(rememberScrollState()).fillMaxHeight(0.7f)) {
            ShizukuStepContent(state)
        }
    }
}

// Updates
/** Settings update section: check now, auto-check toggle, and in-app update download. */
@Composable
private fun UpdateRows() {
    val context = LocalContext.current
    val checking by UpdateChecker.checking.collectAsState()
    val result by UpdateChecker.lastResult.collectAsState()
    val auto by UpdateChecker.automatic.collectAsState()
    val available by UpdateChecker.available.collectAsState()
    val step by UpdateChecker.step.collectAsState()
    available?.let { r ->
        SettingRow(DeskIcons.Download, stringResource(R.string.update_install, r.version), onClick = { UpdateChecker.download(context) }) {
            Text(updateStepText(step) ?: "", color = DeskColors.TextCaption, fontSize = 13.sp)
        }
    }
    SettingRow(DeskIcons.Refresh, stringResource(R.string.setting_check_updates), onClick = { UpdateChecker.check(context, userAsked = true) }) {
        Text(
            if (checking) stringResource(R.string.update_checking) else result ?: "",
            color = DeskColors.TextCaption,
            fontSize = 12.sp,
            maxLines = 2,
            textAlign = TextAlign.End,
            modifier = Modifier.width(150.dp),
        )
    }
    SettingRow(DeskIcons.Info, stringResource(R.string.setting_auto_updates)) {
        Switch(checked = auto, onCheckedChange = { UpdateChecker.setAutomatic(context, it) }, colors = switchColors())
    }
}

@Composable
private fun updateStepText(step: UpdateChecker.Step?): String? = when (step) {
    is UpdateChecker.Step.Downloading -> stringResource(R.string.update_downloading, (step.fraction * 100).toInt())
    UpdateChecker.Step.Installing -> stringResource(R.string.update_installing)
    null -> null
}

/** Banner shown when a newer app release is available. */
@Composable
fun UpdateBanner() {
    val context = LocalContext.current
    val available by UpdateChecker.available.collectAsState()
    val dismissed by UpdateChecker.dismissed.collectAsState()
    val step by UpdateChecker.step.collectAsState()
    val r = available ?: return
    if (dismissed == r.version) return
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DeskRadius.Control))
            .background(RowColor)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(DeskIcons.Download, contentDescription = null, tint = DeskColors.Accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.update_available, r.version), color = DeskColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                updateStepText(step) ?: stringResource(R.string.update_banner_detail, UpdateChecker.current),
                color = DeskColors.TextCaption,
                fontSize = 12.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.update_action),
            color = if (step == null) DeskColors.OnAccent else DeskColors.TextCaption,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(if (step == null) DeskColors.Accent else DeskColors.SurfaceInteractive)
                .clickable(enabled = step == null) { UpdateChecker.download(context) }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(99.dp))
                .clickable { UpdateChecker.dismiss(context, r.version) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(DeskIcons.Close, contentDescription = null, tint = DeskColors.TextCaption, modifier = Modifier.size(16.dp))
        }
    }
}

// Keys
/** Reference sheet listing trackpad gestures and desktop keyboard shortcuts. */
@Composable
fun KeysSheet(onDismiss: () -> Unit) {
    val trackpad = listOf(
        stringResource(R.string.gesture_1f_title) to stringResource(R.string.keys_move),
        stringResource(R.string.gesture_tap_title) to stringResource(R.string.gesture_tap_action),
        stringResource(R.string.keys_hold_title) to stringResource(R.string.keys_hold_action),
        stringResource(R.string.keys_tap_drag_title) to stringResource(R.string.keys_tap_drag_action),
        stringResource(R.string.gesture_2f_title) to stringResource(R.string.gesture_2f_action),
        stringResource(R.string.gesture_2f_tap_title) to stringResource(R.string.gesture_2f_tap_action),
        stringResource(R.string.keys_pinch_title) to stringResource(R.string.keys_pinch_action),
        stringResource(R.string.gesture_3f_title) to stringResource(R.string.keys_3f_action),
        stringResource(R.string.keys_3f_tap_title) to stringResource(R.string.keys_3f_tap_action),
        stringResource(R.string.keys_4f_tap_title) to stringResource(R.string.keys_4f_tap_action),
    )
    val keyboard = desktopShortcutRows()
    PhoneSheet(stringResource(R.string.sheet_keys_title), onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            KeysSection(stringResource(R.string.keys_section_trackpad), trackpad)
            Spacer(Modifier.height(10.dp))
            KeysSection(stringResource(R.string.keys_section_keyboard), keyboard)
        }
    }
}

@Composable
private fun KeysSection(title: String, rows: List<Pair<String, String>>) {
    Text(title, color = DeskColors.TextCaption, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DeskRadius.Control))
            .background(RowColor)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        rows.forEach { (keys, action) ->
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(keys, color = DeskColors.TextPrimary, fontSize = 14.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(140.dp))
                Text(action, color = DeskColors.TextCaption, fontSize = 14.sp, modifier = Modifier.weight(1f))
            }
        }
    }
}

// Mouse check
/** Live diagnostic sheet showing incoming mouse events and connected Android input devices. */
@Composable
fun MouseCheckSheet(onDismiss: () -> Unit) {
    val c by dev.kryvanta.olyvexis.input.MouseCheck.counters.collectAsState()
    val devices = remember {
        android.view.InputDevice.getDeviceIds().toList().mapNotNull { android.view.InputDevice.getDevice(it) }
            .filter { !it.isVirtual && it.isExternal }
    }
    // The sheet is its own window, so it takes the keys MainActivity.dispatchKeyEvent would otherwise record.
    val keyFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        dev.kryvanta.olyvexis.input.MouseCheck.reset()
        onDispose { }
    }
    LaunchedEffect(Unit) { keyFocus.requestFocus() }
    PhoneSheet(stringResource(R.string.mouse_check_title), onDismiss) {
        Column(
            Modifier
                .onPreviewKeyEvent { dev.kryvanta.olyvexis.input.MouseCheck.recordKey(it.nativeKeyEvent); false }
                .focusRequester(keyFocus)
                .focusable()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.mouse_check_hint), color = DeskColors.TextCaption, fontSize = 14.sp)
            Text(
                stringResource(if (c.moves > 0) R.string.mouse_check_ok else R.string.mouse_check_waiting),
                color = if (c.moves > 0) DeskColors.Success else DeskColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            KeysSection(
                stringResource(R.string.mouse_check_events),
                listOf(
                    stringResource(R.string.mouse_check_moves) to c.moves.toString(),
                    stringResource(R.string.mouse_check_left) to c.left.toString(),
                    stringResource(R.string.mouse_check_right) to c.right.toString(),
                    stringResource(R.string.mouse_check_middle) to c.middle.toString(),
                    stringResource(R.string.mouse_check_wheel) to c.wheel.toString(),
                ) + listOfNotNull(
                    c.name.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.mouse_check_device) to it },
                    stringResource(R.string.mouse_check_key) to c.lastKey.ifEmpty { "-" },
                ),
            )
            Spacer(Modifier.height(4.dp))
            KeysSection(
                stringResource(R.string.mouse_check_devices),
                devices.map { d ->
                    val tags = buildList {
                        if (dev.kryvanta.olyvexis.input.ExternalDevices.isExternalKeyboard(d)) {
                            add(stringResource(R.string.mouse_check_kind_keyboard))
                        }
                        if (dev.kryvanta.olyvexis.input.ExternalDevices.isExternalMouse(d)) {
                            add(stringResource(R.string.mouse_check_kind_mouse))
                        }
                        if (d.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) ||
                            d.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK)
                        ) {
                            add(stringResource(R.string.mouse_check_kind_gamepad))
                        }
                    }
                    val kind = if (tags.isEmpty()) "-" else tags.joinToString(" / ")
                    kind to d.name
                }.ifEmpty { listOf("-" to stringResource(R.string.mouse_check_none)) },
            )
        }
    }
}
