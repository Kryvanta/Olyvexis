package dev.kryvanta.olyvexis

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.display.CableSession
import dev.kryvanta.olyvexis.display.CableState
import dev.kryvanta.olyvexis.display.DisplayDetector
import dev.kryvanta.olyvexis.display.DisplayMode
import dev.kryvanta.olyvexis.input.ActiveInput
import dev.kryvanta.olyvexis.input.InputEvent
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import dev.kryvanta.olyvexis.shizuku.ShizukuState
import dev.kryvanta.olyvexis.stream.StreamService
import dev.kryvanta.olyvexis.stream.StreamSession
import dev.kryvanta.olyvexis.stream.StreamState
import dev.kryvanta.olyvexis.ui.ControllerBanner
import dev.kryvanta.olyvexis.ui.ControllerScreen
import dev.kryvanta.olyvexis.ui.ControllerStatus
import dev.kryvanta.olyvexis.ui.DeskColors
import dev.kryvanta.olyvexis.ui.DeskIcons
import dev.kryvanta.olyvexis.ui.LaptopSheet
import dev.kryvanta.olyvexis.ui.OlyvexisTheme
import dev.kryvanta.olyvexis.ui.PadButton
import dev.kryvanta.olyvexis.ui.SettingsSheet
import dev.kryvanta.olyvexis.ui.ShizukuSheet
import dev.kryvanta.olyvexis.ui.KeysSheet
import dev.kryvanta.olyvexis.ui.UpdateBanner
import dev.kryvanta.olyvexis.ui.Welcome
import dev.kryvanta.olyvexis.update.CrashReporter
import dev.kryvanta.olyvexis.update.UpdateChecker
import dev.kryvanta.olyvexis.ui.WelcomeScreen
import dev.kryvanta.olyvexis.ui.enterKey
import kotlinx.coroutines.launch

/**
 * Phone UI for Olyvexis: trackpad controller screen with its action buttons (Display, Typing, Laptop,
 * Settings) and sheets. Starts the desktop on an external display as soon as one is plugged in.
 */
class MainActivity : ComponentActivity() {
    private fun capPhoneRefreshRate(cap60: Boolean) {
        val attrs = window.attributes
        val nextModeId = if (!cap60) {
            0
        } else {
            val disp = display ?: return
            val curMode = disp.mode
            val modes = runCatching { disp.supportedModes }.getOrNull().orEmpty()
            modes.filter { it.physicalWidth == curMode.physicalWidth && it.physicalHeight == curMode.physicalHeight }
                .minByOrNull { kotlin.math.abs(it.refreshRate - 60f) }
                ?.modeId ?: 0
        }
        if (attrs.preferredDisplayModeId != nextModeId) {
            window.attributes = attrs.apply { preferredDisplayModeId = nextModeId }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) DesktopController.setPhotoWallpaper(this, uri)
        }
        wallpaperPicker = {
            picker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        DesktopController.wallpaperPicker = wallpaperPicker
        setContent {
            OlyvexisTheme { Phone(onCapRefreshRate = ::capPhoneRefreshRate) }
        }
    }

    private var wallpaperPicker: (() -> Unit)? = null

    override fun onDestroy() {
        if (DesktopController.wallpaperPicker === wallpaperPicker) DesktopController.wallpaperPicker = null
        super.onDestroy()
    }

    // Mouse check and external keyboard forwarding: the phone app is usually the focused one.
    // androidx.core's ComponentActivity marks dispatchKeyEvent @RestrictTo even though Activity.dispatchKeyEvent is public.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        dev.kryvanta.olyvexis.input.MouseCheck.recordKey(event)
        val isGamepad = (event.source and android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD ||
            (event.source and android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK ||
            android.view.KeyEvent.isGamepadButton(event.keyCode)
        if ((isGamepad || dev.kryvanta.olyvexis.input.PhysicalKeyboardInput.allowForwarding) &&
            dev.kryvanta.olyvexis.game.GameModeController.onAndroidKeyEvent(event)
        ) {
            return true
        }
        if (event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE && event.action == android.view.KeyEvent.ACTION_DOWN &&
            !event.isAltPressed // Alt+Esc switches desktop windows
        ) {
            if (event.repeatCount == 0 && DesktopController.handleEscForTaskbar()) {
                return true
            }
            val focused = currentFocus ?: window.decorView.findFocus()
            if (dev.kryvanta.olyvexis.input.PhysicalMouseInput.isCaptured ||
                dev.kryvanta.olyvexis.input.PhysicalMouseInput.isCaptureLocked ||
                focused?.hasPointerCapture() == true
            ) {
                dev.kryvanta.olyvexis.input.PhysicalMouseInput.requestExplicitRelease()
                focused?.takeIf { it.hasPointerCapture() }?.releasePointerCapture()
                return true
            }
        }
        return dev.kryvanta.olyvexis.input.PhysicalKeyboardInput.onKey(event) ||
            super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        val mouse = dev.kryvanta.olyvexis.input.PhysicalMouseInput
        if (mouse.consumeRefocusTouch(ev)) return true
        if (mouse.isCaptureLocked && !mouse.isCaptured && mouse.isMouse(ev)) {
            dev.kryvanta.olyvexis.input.MouseCheck.record(ev)
            val handled = mouse.onTrackpadEvent(ev)
            if (ev.actionMasked == android.view.MotionEvent.ACTION_UP ||
                ev.actionMasked == android.view.MotionEvent.ACTION_BUTTON_RELEASE
            ) {
                mouse.requestReclaim()
            }
            if (handled) return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        if (dev.kryvanta.olyvexis.game.GameModeController.onGamepadMotionEvent(ev)) return true
        dev.kryvanta.olyvexis.input.MouseCheck.record(ev)
        val mouse = dev.kryvanta.olyvexis.input.PhysicalMouseInput
        if (mouse.isCaptureLocked && !mouse.isCaptured && mouse.isMouse(ev)) {
            val handled = mouse.onTrackpadEvent(ev)
            if (ev.actionMasked == android.view.MotionEvent.ACTION_BUTTON_RELEASE) {
                mouse.requestReclaim()
            }
            if (handled) return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        // Refresh in case the user just enabled Shizuku or granted permission.
        ShizukuManager.refresh()
        CableSession.onHostResumed()
        UpdateChecker.checkIfDue(this)
    }
}

private enum class Sheet { None, Laptop, Settings, Shizuku, Keys, MouseCheck }

@Composable
private fun Phone(onCapRefreshRate: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shizuku by ShizukuManager.state.collectAsState()
    val cable by CableSession.state.collectAsState()
    val stream by StreamSession.state.collectAsState()
    val windows by DesktopController.windows.collectAsState()
    val displayMode by remember { DisplayDetector(context).modes() }.collectAsState(initial = DisplayMode.VirtualOverWifi)
    var sheet by rememberSaveable { mutableStateOf(Sheet.None) }
    var welcome by rememberSaveable { mutableStateOf(!Welcome.seen(context)) }
    var liveTyping by rememberSaveable { mutableStateOf(false) }
    /** The last run's crash report, shown once after an unexpected exit. */
    var crashReport by rememberSaveable { mutableStateOf(CrashReporter.takeLastReport(context)) }
    LaunchedEffect(crashReport, shizuku) {
        val current = crashReport ?: return@LaunchedEffect
        if (shizuku == ShizukuState.Ready &&
            current.contains("DeadSystemException") &&
            !current.contains("SystemServerCrash:") &&
            !current.contains("CrashLogcat:")
        ) {
            val sysCrash = dev.kryvanta.olyvexis.update.OlyvexisDiagnostics.readLastSystemServerCrash()
            if (sysCrash != null) crashReport = "$current\n\n$sysCrash"
        }
    }
    /** Display ID already auto-started in this connection so stopping doesn't immediately relaunch. */
    var autoStartedFor by remember { mutableIntStateOf(-1) }

    val external = displayMode as? DisplayMode.External
    val cableRunning = cable as? CableState.Running
    val streamRunning = stream as? StreamState.Running
    val desktopRunning = cableRunning != null || streamRunning != null

    val capPhone = desktopRunning && (streamRunning?.frameRate ?: 60) <= 60
    LaunchedEffect(capPhone) {
        onCapRefreshRate(capPhone)
    }

    // Auto-start desktop when an external display is connected.
    LaunchedEffect(external?.displayId, shizuku) {
        val ext = external ?: run { autoStartedFor = -1; return@LaunchedEffect }
        if (shizuku == ShizukuState.Ready && cable is CableState.Idle && autoStartedFor != ext.displayId) {
            autoStartedFor = ext.displayId
            CableSession.start(context, ext)
        }
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        StreamService.start(context) // Stream still runs even if notification permission is denied.
    }
    val startStream = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            StreamService.start(context)
        }
    }

    if (welcome) {
        WelcomeScreen(onFinish = {
            Welcome.markSeen(context)
            welcome = false
        })
        return
    }

    val status = when {
        cableRunning != null -> ControllerStatus(true, stringResource(R.string.status_external_connected, cableRunning.name), windows = windows.size)
        streamRunning != null -> ControllerStatus(
            true,
            stringResource(R.string.status_laptop_url, streamRunning.url ?: stringResource(R.string.status_no_wifi)),
            if (streamRunning.clients == 0) stringResource(R.string.status_no_viewers)
            else stringResource(R.string.status_viewers_count, streamRunning.clients),
            windows.size,
        )
        external != null -> ControllerStatus(false, stringResource(R.string.status_external_seen, external.name), windows = windows.size)
        else -> ControllerStatus(false, stringResource(R.string.status_no_display), windows = windows.size)
    }

    val banners = buildList<@Composable () -> Unit> {
        add { UpdateBanner() }
        if (shizuku != ShizukuState.Ready) add {
            ControllerBanner(stringResource(R.string.banner_shizuku_needed), action = stringResource(R.string.banner_guide)) { sheet = Sheet.Shizuku }
        }
        cableRunning?.vendorDesktop?.let { vendor ->
            add { ControllerBanner(stringResource(R.string.banner_vendor_desktop, vendor)) }
        }
        (cable as? CableState.Failed)?.let { f ->
            add {
                ControllerBanner(f.message, color = DeskColors.Error, action = stringResource(R.string.action_retry)) {
                    external?.let { scope.launch { CableSession.start(context, it) } }
                }
            }
        }
    }

    // A dimmed button still answers a tap: it opens the step that is missing, Shizuku or a desktop to type on.
    val shizukuReady = shizuku == ShizukuState.Ready
    val openShizuku = { sheet = Sheet.Shizuku }

    // Essential phone controls only (Display, Typing, Laptop, Settings); Apps/Sound/Shortcuts live on desktop or inside Settings.
    val buttons = buildList {
        if (external != null) {
            add(
                PadButton(DeskIcons.Monitor, stringResource(R.string.btn_display), enabled = shizukuReady, active = cableRunning != null) {
                    if (!shizukuReady) {
                        openShizuku()
                    } else {
                        scope.launch {
                            if (cableRunning != null) CableSession.stop(context) else CableSession.start(context, external)
                        }
                    }
                },
            )
        }
        add(
            PadButton(DeskIcons.Keyboard, stringResource(R.string.btn_typing), enabled = desktopRunning, active = liveTyping) {
                when {
                    desktopRunning -> liveTyping = !liveTyping
                    shizukuReady -> sheet = Sheet.Laptop
                    else -> openShizuku()
                }
            },
        )
        if (cableRunning == null) {
            add(
                PadButton(DeskIcons.Wifi, stringResource(R.string.btn_laptop), enabled = shizukuReady, active = streamRunning != null) {
                    if (shizukuReady) sheet = Sheet.Laptop else openShizuku()
                },
            )
        }
        add(PadButton(DeskIcons.Settings, stringResource(R.string.btn_settings)) { sheet = Sheet.Settings })
    }

    ControllerScreen(
        status = status,
        banners = banners,
        buttons = buttons,
        inputReady = desktopRunning,
        liveTyping = liveTyping,
        onLiveTypingChange = { liveTyping = it },
        onMouseCheck = { sheet = Sheet.MouseCheck },
        // Laptop mode, phone sideways: the phone shows a live mirror of the desktop.
        phoneScreen = streamRunning?.takeIf { dev.kryvanta.olyvexis.desktop.ScreenCapture.supported }?.let { s ->
            { dev.kryvanta.olyvexis.ui.PhoneScreen(s.displayId, s.width, s.height, ActiveInput::handle) }
        },
        onInput = ActiveInput::handle,
        onSendText = { text, enter ->
            if (text.isNotEmpty()) ActiveInput.handle(InputEvent.Text(text))
            if (enter) enterKey(ActiveInput::handle)
        },
        allowMouseCapture = sheet == Sheet.None && !welcome,
    )

    when (sheet) {
        Sheet.None -> Unit
        Sheet.Laptop -> LaptopSheet(
            state = stream,
            onStart = startStream,
            onStop = { scope.launch { StreamSession.stop() } },
            onDismiss = { sheet = Sheet.None },
        )
        Sheet.Settings -> SettingsSheet(
            shizuku = shizuku,
            onShizuku = { sheet = Sheet.Shizuku },
            onGuide = {
                sheet = Sheet.None
                welcome = true
            },
            onKeys = { sheet = Sheet.Keys },
            onMouseCheck = { sheet = Sheet.MouseCheck },
            onDismiss = { sheet = Sheet.None },
        )
        Sheet.Shizuku -> ShizukuSheet(shizuku, onDismiss = { sheet = Sheet.None })
        Sheet.Keys -> KeysSheet(onDismiss = { sheet = Sheet.None })
        Sheet.MouseCheck -> dev.kryvanta.olyvexis.ui.MouseCheckSheet(onDismiss = { sheet = Sheet.None })
    }

    crashReport?.takeIf { sheet == Sheet.None }?.let { report ->
        AlertDialog(
            onDismissRequest = { crashReport = null },
            title = { Text("Olyvexis") },
            text = { Text(stringResource(R.string.crash_notice)) },
            confirmButton = {
                TextButton(onClick = {
                    UpdateChecker.openUrl(context, CrashReporter.issueUrl(report))
                    crashReport = null
                }) { Text(stringResource(R.string.crash_send)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("Olyvexis crash", report))
                    crashReport = null
                }) { Text(stringResource(R.string.crash_copy)) }
            },
        )
    }
}
