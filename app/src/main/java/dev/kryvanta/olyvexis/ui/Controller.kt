package dev.kryvanta.olyvexis.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.input.LiveTyping
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.input.ExternalDevices
import dev.kryvanta.olyvexis.input.InputEvent
import dev.kryvanta.olyvexis.input.InputSettings
import dev.kryvanta.olyvexis.input.MouseButton
import dev.kryvanta.olyvexis.input.MouseCheck
import dev.kryvanta.olyvexis.input.PhysicalKeyboardInput
import dev.kryvanta.olyvexis.input.PhysicalMouseInput
import dev.kryvanta.olyvexis.input.PinchPhase
import dev.kryvanta.olyvexis.input.PointerCaptureReclaim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/*
 * Main phone screen: the phone acts as a trackpad and keyboard while everything else runs on
 * the desktop. Dark background, status bar, large trackpad with an action pill row along the top
 * edge, gesture hints in the center, and a text compose bar at the bottom. A short window (the phone sideways)
 * shows only the trackpad, or, in Laptop mode, the desktop itself.
 */

/** Below this window height (dp) the controller drops the header and shows only the trackpad. */
private const val COMPACT_HEIGHT_DP = 480

/** Top status bar. */
data class ControllerStatus(
    val connected: Boolean,
    val title: String,
    val detail: String? = null,
    val windows: Int = 0,
)

/** Pill button along the top edge of the trackpad. Not [enabled] only dims it: [onClick] then shows what is missing. */
data class PadButton(
    val icon: ImageVector,
    val caption: String,
    val enabled: Boolean = true,
    val active: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
fun ControllerScreen(
    status: ControllerStatus,
    banners: List<@Composable () -> Unit>,
    buttons: List<PadButton>,
    inputReady: Boolean,
    liveTyping: Boolean,
    onLiveTypingChange: (Boolean) -> Unit,
    onMouseCheck: () -> Unit,
    phoneScreen: (@Composable () -> Unit)?,
    onInput: (InputEvent) -> Unit,
    onSendText: (text: String, enter: Boolean) -> Unit,
    allowMouseCapture: Boolean = true,
) {
    // Short window (landscape): go full-screen trackpad when vertical space is compact.
    // window is short, not merely wider than tall. The Z Flip cover screen is wider than tall but
    // has room for the status, banners and compose bar. screenHeightDp ignores the IME, so opening
    // the keyboard does not flip the layout.
    val landscape = LocalConfiguration.current.screenHeightDp < COMPACT_HEIGHT_DP
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var composeFocused by remember { mutableStateOf(false) }
    var mirrorShown by rememberSaveable { mutableStateOf(false) }
    val (_, hasExternalKeyboard) = rememberInputDevices().value
    val captureAllowed = allowMouseCapture && !liveTyping && !composeFocused
    val dismissKeyboard: () -> Unit = {
        if (composeFocused) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    DisposableEffect(inputReady, allowMouseCapture, composeFocused, liveTyping) {
        PhysicalKeyboardInput.allowForwarding = inputReady && allowMouseCapture && !composeFocused && !liveTyping
        onDispose { PhysicalKeyboardInput.allowForwarding = false }
    }
    // Typing in the compose field ends live typing; ending live typing hides the soft keyboard.
    LaunchedEffect(composeFocused) { if (composeFocused) onLiveTypingChange(false) }
    LaunchedEffect(liveTyping) { if (!liveTyping && !composeFocused) keyboard?.hide() }
    LaunchedEffect(inputReady) { if (!inputReady) onLiveTypingChange(false) }
    Box(
        Modifier
            .fillMaxSize()
            .background(DeskColors.Background),
    ) {
        // Outermost, so switching layouts does not lose the keyboard.
        LiveTypingCatcher(
            active = liveTyping && inputReady,
            hasExternalKeyboard = hasExternalKeyboard,
            onStop = { onLiveTypingChange(false) },
            onInput = onInput,
        )
        if (landscape && phoneScreen != null && mirrorShown) {
            phoneScreen()
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(10.dp)
                    .clip(RoundedCornerShape(DeskRadius.Card))
                    .background(DeskColors.Background.copy(alpha = 0.75f))
                    .clickable { mirrorShown = false }
                    .padding(10.dp),
            ) {
                Icon(DeskIcons.Touchpad, stringResource(R.string.btn_trackpad), tint = DeskColors.TextPrimary, modifier = Modifier.size(22.dp))
            }
        } else if (landscape) {
            // The mirror is opt-in: turning the phone sideways must keep the trackpad.
            val padButtons = if (phoneScreen == null) buttons
            else buttons + PadButton(DeskIcons.Monitor, stringResource(R.string.btn_phone_screen)) { mirrorShown = true }
            TrackpadArea(
                padButtons, inputReady, landscape = true, onInput = onInput, onTapTrackpad = dismissKeyboard,
                allowMouseCapture = captureAllowed, modifier = Modifier.fillMaxSize().safeDrawingPadding(),
            )
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Header(status, onMouseCheck)
                banners.forEach { it() }
                TrackpadArea(
                    buttons, inputReady, landscape = false, onInput = onInput, onTapTrackpad = dismissKeyboard,
                    allowMouseCapture = captureAllowed,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DeskRadius.Card)),
                )
                ComposeBar(enabled = inputReady, onSend = onSendText, onFocus = { composeFocused = it })
            }
        }
    }
}

@Composable
private fun Header(status: ControllerStatus, onMouseCheck: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                DeskIcons.Monitor,
                contentDescription = null,
                tint = if (status.connected) DeskColors.Success else DeskColors.Warning,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                status.title,
                color = DeskColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (status.windows == 1) stringResource(R.string.windows_singular)
                else stringResource(R.string.windows_plural, status.windows),
                color = DeskColors.TextCaption,
                fontSize = 12.sp,
            )
        }
        status.detail?.let {
            Text(it, color = DeskColors.TextCaption, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        DeviceStatus(onMouseCheck)
    }
}

/** Whether a physical mouse or keyboard is connected to the phone (USB, Bluetooth). */
@Composable
private fun DeviceStatus(onMouseCheck: () -> Unit) {
    val (mouse, keyboard) = rememberInputDevices().value
    // Tap opens the Mouse check sheet.
    Row(Modifier.clip(RoundedCornerShape(DeskRadius.Small)).clickable(onClick = onMouseCheck), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        DeviceLabel(DeskIcons.Mouse, stringResource(if (mouse) R.string.device_mouse_on else R.string.device_mouse_off), mouse)
        DeviceLabel(DeskIcons.Keyboard, stringResource(if (keyboard) R.string.device_keyboard_on else R.string.device_keyboard_off), keyboard)
    }
}

@Composable
private fun DeviceLabel(icon: ImageVector, text: String, on: Boolean) {
    val color = if (on) DeskColors.Success else DeskColors.TextCaption
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, color = color, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun rememberInputDevices(): State<Pair<Boolean, Boolean>> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(scanInputDevices()) }
    DisposableEffect(Unit) {
        val manager = context.getSystemService(InputManager::class.java)
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) { state.value = scanInputDevices() }
            override fun onInputDeviceRemoved(deviceId: Int) { state.value = scanInputDevices() }
            override fun onInputDeviceChanged(deviceId: Int) { state.value = scanInputDevices() }
        }
        manager?.registerInputDeviceListener(listener, null)
        onDispose { manager?.unregisterInputDeviceListener(listener) }
    }
    return state
}

private fun scanInputDevices(): Pair<Boolean, Boolean> {
    var mouse = false
    var keyboard = false
    for (id in InputDevice.getDeviceIds()) {
        val d = InputDevice.getDevice(id) ?: continue
        if (ExternalDevices.isExternalMouse(d)) mouse = true
        if (ExternalDevices.isExternalKeyboard(d)) keyboard = true
    }
    return mouse to keyboard
}


/**
 * Live typing: a hidden field holds the keyboard open and forwards each key directly to the
 * desktop. Text is forwarded as the IME composes it (see LiveTyping), so VNI/Telex work.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun LiveTypingCatcher(
    active: Boolean,
    hasExternalKeyboard: Boolean,
    onStop: () -> Unit,
    onInput: (InputEvent) -> Unit,
) {
    if (!active) return
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var value by remember { mutableStateOf(TextFieldValue(LiveTyping.SENTINEL, TextRange(LiveTyping.SENTINEL.length))) }
    val imeVisible = WindowInsets.isImeVisible
    var imeSeen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    // Pressing a physical Bluetooth key hides the soft IME on Android; only auto-stop when no hardware keyboard is present.
    LaunchedEffect(imeVisible, hasExternalKeyboard) {
        if (imeVisible) imeSeen = true else if (imeSeen && !hasExternalKeyboard) onStop()
    }
    BasicTextField(
        value = value,
        onValueChange = { v ->
            var entered = false
            val next = LiveTyping.edit(
                value.text, v.text, composing = v.composition != null,
                onDelete = { tapKey(onInput, KeyEvent.KEYCODE_DEL) },
                onText = { onInput(InputEvent.Text(it)) },
                onEnter = {
                    tapKey(onInput, KeyEvent.KEYCODE_ENTER)
                    entered = true
                },
            )
            value = if (next == v.text) v else TextFieldValue(next, TextRange(next.length))
            if (entered && !hasExternalKeyboard) {
                keyboard?.hide()
                onStop()
            }
        },
        singleLine = true,
        // Not KeyboardType.Password: IMEs turn off Vietnamese (VNI/Telex) and other composing input in password fields.
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = {
            enterKey(onInput)
            if (!hasExternalKeyboard) {
                keyboard?.hide()
                onStop()
            }
        }),
        textStyle = TextStyle(color = Color.Transparent),
        modifier = Modifier.size(1.dp).alpha(0f).focusRequester(focus)
            // A focused field hands physical keys to the IME first, and Gboard keeps Alt+D/V/S/... for itself.
            // Send modifier shortcuts straight to the desktop; Ctrl+Space stays with the IME to switch language.
            .onInterceptKeyBeforeSoftKeyboard { ev ->
                val e = ev.nativeKeyEvent
                val shortcut = e.isAltPressed || e.isMetaPressed || (e.isCtrlPressed && e.keyCode != KeyEvent.KEYCODE_SPACE)
                if (shortcut) dev.kryvanta.olyvexis.input.MouseCheck.recordKey(e)
                shortcut && dev.kryvanta.olyvexis.input.PhysicalKeyboardInput.onKey(e, force = true)
            },
    )
}

private fun tapKey(onInput: (InputEvent) -> Unit, code: Int) {
    onInput(InputEvent.Key(code, true, 0))
    onInput(InputEvent.Key(code, false, 0))
}

/** Compact notification banner below the status bar. */
@Composable
fun ControllerBanner(text: String, color: Color = DeskColors.Warning, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DeskRadius.Control))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = DeskColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                action,
                color = color,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(DeskRadius.Small))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun TrackpadArea(
    buttons: List<PadButton>,
    inputReady: Boolean,
    landscape: Boolean,
    onInput: (InputEvent) -> Unit,
    onTapTrackpad: () -> Unit = {},
    allowMouseCapture: Boolean = true,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val lifecycleOwner = remember(context) { context.findHostActivity() as? LifecycleOwner }
    val (mouseConnected, _) = rememberInputDevices().value
    var pointerCaptured by remember { mutableStateOf(false) }
    var userReleasedCapture by remember { mutableStateOf(false) }
    var captureView by remember { mutableStateOf<TrackpadMouseCaptureView?>(null) }

    DisposableEffect(captureView, lifecycleOwner) {
        val view = captureView
        PhysicalMouseInput.hostTaskId = context.findHostActivity()?.taskId ?: -1
        if (view != null) {
            PhysicalMouseInput.onCaptureRequested = {
                userReleasedCapture = false
                view.autoCaptureOnHover = true
                view.requestCaptureNow()
            }
            PhysicalMouseInput.onExplicitReleaseRequested = {
                userReleasedCapture = true
                view.autoCaptureOnHover = false
                view.releaseCaptureExplicitly()
            }
            PhysicalMouseInput.onReclaimRequested = { view.scheduleReclaimFromAppClick() }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    view?.hostStarted = true
                    if (!userReleasedCapture && inputReady && allowMouseCapture && mouseConnected) {
                        view?.postDelayed({ view.requestCaptureNow() }, 180L)
                    }
                }
                // Not ON_PAUSE: a click or scroll in a desktop app can pause us briefly, which must not drop the lock.
                Lifecycle.Event.ON_STOP -> {
                    view?.hostStarted = false
                    view?.releaseCaptureExplicitly()
                }
                else -> Unit
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(observer)
            PhysicalMouseInput.onCaptureRequested = null
            PhysicalMouseInput.onExplicitReleaseRequested = null
            PhysicalMouseInput.onReclaimRequested = null
            view?.releaseCaptureExplicitly()
        }
    }

    LaunchedEffect(inputReady, allowMouseCapture, mouseConnected, captureView) {
        if (!inputReady || !allowMouseCapture) {
            userReleasedCapture = false
            captureView?.autoCaptureOnHover = false
            captureView?.releaseCaptureExplicitly()
            PhysicalMouseInput.reset()
        } else if (mouseConnected && !userReleasedCapture) {
            captureView?.autoCaptureOnHover = true
            delay(180L)
            if (!userReleasedCapture) {
                captureView?.requestCaptureNow()
            }
        }
    }

    Column(
        modifier.background(if (landscape) DeskColors.Background else DeskColors.SurfaceElevated),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            buttons.forEach { RoundButton(it, landscape) }
        }
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) {
                                onTapTrackpad()
                            }
                        }
                    }
                }
                .pointerInput(Unit) { trackpadGestures(scope, haptics, onInput) },
        ) {
            AndroidView(
                factory = { ctx ->
                    TrackpadMouseCaptureView(ctx) { hasCapture ->
                        pointerCaptured = hasCapture
                        if (!hasCapture) PhysicalMouseInput.reset()
                    }.also { captureView = it }
                },
                update = { view ->
                    view.mouseEnabled = inputReady && allowMouseCapture
                    view.autoCaptureOnHover = view.mouseEnabled && !userReleasedCapture
                    if (!view.mouseEnabled) {
                        view.releaseCaptureExplicitly()
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            val roomForHint = maxHeight >= if (inputReady) 220.dp else 140.dp
            if (!landscape && roomForHint) {
                TrackpadHint(inputReady, Modifier.align(Alignment.Center))
            }
            if (pointerCaptured) {
                Text(
                    stringResource(R.string.mouse_captured_hint),
                    color = DeskColors.TextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .clip(CircleShape)
                        .background(DeskColors.OverlayScrim)
                        .clickable {
                            userReleasedCapture = true
                            captureView?.autoCaptureOnHover = false
                            captureView?.releaseCaptureExplicitly()
                        }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            } else if (inputReady && allowMouseCapture && mouseConnected) {
                Text(
                    stringResource(R.string.mouse_capture_action),
                    color = DeskColors.TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .clip(CircleShape)
                        .background(DeskColors.OverlayScrim)
                        .clickable {
                            userReleasedCapture = false
                            captureView?.autoCaptureOnHover = true
                            captureView?.requestCaptureNow()
                        }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext?.findHostActivity()
    else -> null
}

private class TrackpadMouseCaptureView(
    context: Context,
    private val onCaptureChanged: (Boolean) -> Unit,
) : View(context) {
    var mouseEnabled = false
    var hostStarted = true
    var autoCaptureOnHover = false
    private var capturePending = false
    private var captureLocked = false
    private var reclaimScheduled = false
    private var lastWindowFocusGainedMs = 0L
    private val reclaim = PointerCaptureReclaim()

    private val focusSettleMs: Long
        get() = if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ANDROID_13_FOCUS_SETTLE_MS
        } else {
            0L
        }

    private val reclaimRunnable = Runnable {
        reclaimScheduled = false
        attemptCaptureReclaim()
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setOnCapturedPointerListener { _, ev ->
            if (!mouseEnabled) return@setOnCapturedPointerListener false
            MouseCheck.record(ev)
            PhysicalMouseInput.onCapturedPointer(ev)
        }
    }

    fun requestCaptureNow() {
        if (!mouseEnabled || hasPointerCapture()) return
        captureLocked = true
        PhysicalMouseInput.isCaptureLocked = true
        capturePending = true
        reclaim.onCaptureGained()
        if (!isFocused) {
            requestFocus()
        }
        post {
            if (captureLocked && mouseEnabled && hostStarted && isAttachedToWindow && !hasPointerCapture()) {
                if (!isFocused) requestFocus()
                scheduleCaptureReclaim(25L)
            }
        }
    }

    fun releaseCaptureExplicitly() {
        captureLocked = false
        capturePending = false
        reclaimScheduled = false
        reclaim.onReleased()
        removeCallbacks(reclaimRunnable)
        PhysicalMouseInput.clearCaptureRequestInFlight()
        PhysicalMouseInput.isCaptureLocked = false
        PhysicalMouseInput.isCaptured = false
        if (hasPointerCapture()) {
            releasePointerCapture()
        }
        PhysicalMouseInput.reset()
        onCaptureChanged(false)
    }

    fun scheduleReclaimFromAppClick() {
        post {
            if (captureLocked && mouseEnabled && hostStarted && isAttachedToWindow && !hasPointerCapture()) {
                reclaim.onAppClick()
                scheduleCaptureReclaim(25L)
            }
        }
    }

    private fun scheduleCaptureReclaim(delayMs: Long) {
        if (!captureLocked || !mouseEnabled || !hostStarted || !isAttachedToWindow || hasPointerCapture()) return
        if (reclaimScheduled) return
        reclaimScheduled = true
        postDelayed(reclaimRunnable, delayMs)
    }

    private fun attemptCaptureReclaim() {
        if (!captureLocked || !mouseEnabled || !hostStarted || !isAttachedToWindow) {
            releaseCaptureExplicitly()
            return
        }
        if (hasPointerCapture()) {
            PhysicalMouseInput.clearCaptureRequestInFlight()
            reclaim.onCaptureGained()
            return
        }
        val typingWait = DesktopController.msUntilTypingQuiet()
        if (typingWait > 0L) {
            scheduleCaptureReclaim(typingWait)
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        val windowFocused = hasWindowFocus()
        if (windowFocused) {
            // Android 13 InputDispatcher aborts system_server if PointerCaptureChangedEntry is
            // dequeued while mFocusResolver has no focused window. Never overlap duplicate requests
            // or request capture while focus or cross-display injections are still settling.
            if (PhysicalMouseInput.isCaptureRequestInFlight()) {
                scheduleCaptureReclaim(60L)
                return
            }
            val settle = focusSettleMs
            if (settle > 0L) {
                val windowWait = if (lastWindowFocusGainedMs > 0L) {
                    (settle - (now - lastWindowFocusGainedMs)).coerceAtLeast(0L)
                } else {
                    0L
                }
                val inputWait = DesktopController.msUntilFocusQuiet(settle)
                val wait = maxOf(windowWait, inputWait)
                if (wait > 0L) {
                    scheduleCaptureReclaim(wait.coerceAtLeast(30L))
                    return
                }
            }
            if (!isFocused) {
                requestFocus()
                scheduleCaptureReclaim(40L)
                return
            }
        }
        when (val step = reclaim.nextStep(hasWindowFocus = windowFocused, nowMs = now)) {
            is PointerCaptureReclaim.Step.FocusTask -> {
                val taskId = context.findHostActivity()?.taskId ?: -1
                DesktopController.requestFocusTask(taskId)
                scheduleCaptureReclaim(step.nextDelayMs)
            }
            is PointerCaptureReclaim.Step.RefocusTap -> {
                touchToRefocus()
                scheduleCaptureReclaim(step.nextDelayMs)
            }
            is PointerCaptureReclaim.Step.Wait -> {
                scheduleCaptureReclaim(step.nextDelayMs)
            }
            is PointerCaptureReclaim.Step.RequestCapture -> {
                if (hasWindowFocus() && isFocused && !hasPointerCapture() && !PhysicalMouseInput.isCaptureRequestInFlight()) {
                    PhysicalMouseInput.markCaptureRequestInFlight()
                    requestPointerCapture()
                }
                scheduleCaptureReclaim(step.nextDelayMs)
            }
            PointerCaptureReclaim.Step.GiveUp -> {
                releaseCaptureExplicitly()
            }
        }
    }

    /**
     * Some Android 13 ROMs ignore setFocusedTask, leaving focus on the desktop display. A clean
     * synthetic tap on this view moves focus back like a real tap; MainActivity consumes it so the
     * trackpad never sees a click, and DesktopController serializes it with app-window injections.
     */
    private fun touchToRefocus() {
        val displayId = display?.displayId ?: return
        if (width <= 0 || height <= 0 || !isAttachedToWindow) return
        val loc = IntArray(2).also(::getLocationOnScreen)
        val x = loc[0] + width / 2f
        val y = loc[1] + height / 2f
        DesktopController.requestRefocusTap(displayId, x, y)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reclaimRunnable)
        reclaimScheduled = false
        reclaim.onReleased()
        captureLocked = false
        capturePending = false
        PhysicalMouseInput.clearCaptureRequestInFlight()
        PhysicalMouseInput.isCaptureLocked = false
        PhysicalMouseInput.isCaptured = false
        super.onDetachedFromWindow()
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (gainFocus && (capturePending || captureLocked) && mouseEnabled && hostStarted && isAttachedToWindow && !hasPointerCapture()) {
            scheduleCaptureReclaim(focusSettleMs.coerceAtLeast(25L))
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            lastWindowFocusGainedMs = android.os.SystemClock.uptimeMillis()
            if ((capturePending || captureLocked) && mouseEnabled && hostStarted && isAttachedToWindow && !hasPointerCapture()) {
                reclaim.onWindowFocusGained()
                if (!isFocused) requestFocus()
                scheduleCaptureReclaim(focusSettleMs.coerceAtLeast(25L))
            }
        } else {
            PhysicalMouseInput.clearCaptureRequestInFlight()
            if (captureLocked && mouseEnabled && hostStarted && isAttachedToWindow && !hasPointerCapture()) {
                scheduleCaptureReclaim(40L)
            }
        }
    }

    override fun onPointerCaptureChange(hasCapture: Boolean) {
        super.onPointerCaptureChange(hasCapture)
        PhysicalMouseInput.clearCaptureRequestInFlight()
        PhysicalMouseInput.isCaptured = hasCapture
        if (hasCapture) {
            val wasLocked = captureLocked
            capturePending = false
            reclaimScheduled = false
            reclaim.onCaptureGained()
            removeCallbacks(reclaimRunnable)
            captureLocked = true
            PhysicalMouseInput.isCaptureLocked = true
            if (wasLocked) {
                PhysicalMouseInput.resetCursorAnchor()
            } else {
                PhysicalMouseInput.reset()
            }
            onCaptureChanged(true)
        } else if (captureLocked && mouseEnabled && hostStarted && isAttachedToWindow) {
            // Android < 14 VirtualDisplays share global window focus, so app-window clicks steal focus briefly.
            // Keep pointer capture locked in UI state and reclaim focus instead of dropping out on transient focus switches.
            reclaim.resetForNewDrop()
            scheduleCaptureReclaim(40L)
        } else {
            captureLocked = false
            capturePending = false
            reclaimScheduled = false
            reclaim.onReleased()
            removeCallbacks(reclaimRunnable)
            PhysicalMouseInput.isCaptureLocked = false
            PhysicalMouseInput.reset()
            onCaptureChanged(false)
        }
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (mouseEnabled && PhysicalMouseInput.isMouse(event)) {
            if (autoCaptureOnHover && !hasPointerCapture() && !captureLocked) {
                requestCaptureNow()
            }
            return PhysicalMouseInput.onTrackpadEvent(event)
        }
        return false
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (mouseEnabled && PhysicalMouseInput.isMouse(event)) {
            if (event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS && !hasPointerCapture()) {
                requestCaptureNow()
            }
            val handled = PhysicalMouseInput.onTrackpadEvent(event)
            if (captureLocked && !hasPointerCapture() &&
                (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE)
            ) {
                scheduleReclaimFromAppClick()
            }
            return handled
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!mouseEnabled || !PhysicalMouseInput.isMouse(event)) return false
        if ((event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS) &&
            !hasPointerCapture()
        ) {
            requestCaptureNow()
        }
        val handled = PhysicalMouseInput.onTrackpadEvent(event)
        if (captureLocked && !hasPointerCapture() &&
            (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE)
        ) {
            scheduleReclaimFromAppClick()
        }
        return handled
    }

    private companion object {
        const val ANDROID_13_FOCUS_SETTLE_MS = 120L
    }
}

@Composable
private fun RoundButton(button: PadButton, landscape: Boolean) {
    Column(
        Modifier
            .padding(horizontal = 2.dp, vertical = 4.dp)
            .alpha(if (button.enabled) 1f else 0.35f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .padding(3.dp)
                .size(42.dp)
                .clip(CircleShape)
                .background(
                    when {
                        button.active -> DeskColors.Accent
                        landscape -> DeskColors.SurfaceInteractive
                        else -> DeskColors.OverlayScrim
                    },
                )
                .clickable(onClick = button.onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                button.icon,
                contentDescription = button.caption,
                tint = if (button.active) DeskColors.OnAccent else DeskColors.IconMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        // Portrait shows labels; landscape hides them to leave room for the trackpad.
        if (!landscape) {
            Text(
                button.caption,
                color = DeskColors.TextCaption,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(50.dp),
                style = TextStyle(textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            )
        }
    }
}

/** Center trackpad hint: gesture summary when connected, or connection prompt when idle. Non-interactive. */
@Composable
private fun TrackpadHint(inputReady: Boolean, modifier: Modifier) {
    if (inputReady) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Row {
                Gesture(DeskIcons.Touchpad, stringResource(R.string.gesture_1f_title), stringResource(R.string.gesture_1f_action))
                Gesture(DeskIcons.CheckCircle, stringResource(R.string.gesture_tap_title), stringResource(R.string.gesture_tap_action))
            }
            Row {
                Gesture(DeskIcons.Scroll, stringResource(R.string.gesture_2f_title), stringResource(R.string.gesture_2f_action))
                Gesture(DeskIcons.Recents, stringResource(R.string.gesture_3f_title), stringResource(R.string.gesture_3f_action))
            }
        }
    } else {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(DeskIcons.Monitor, contentDescription = null, tint = DeskColors.TextHint, modifier = Modifier.size(40.dp))
            Text(stringResource(R.string.trackpad_connect_hint), color = DeskColors.TextHint, fontSize = 14.sp)
        }
    }
}

@Composable
private fun Gesture(icon: ImageVector, title: String, action: String) {
    Column(Modifier.width(130.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(52.dp)
                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = DeskColors.TextHint, modifier = Modifier.size(24.dp))
        }
        Text(title, color = DeskColors.TextHint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text(action, color = DeskColors.TextHintFaint, fontSize = 11.sp)
    }
}

/** Text compose bar: supports system IME input (e.g. Telex/VNI) and sends text to the desktop. */
@Composable
private fun ComposeBar(enabled: Boolean, onSend: (String, Boolean) -> Unit, onFocus: (Boolean) -> Unit) {
    var text by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun submit(enter: Boolean) {
        onSend(text, enter)
        text = ""
        focusManager.clearFocus()
        keyboard?.hide()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(DeskRadius.Control))
            .background(DeskColors.SurfaceInteractive)
            .alpha(if (enabled) 1f else 0.4f)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text(stringResource(R.string.compose_hint), color = DeskColors.TextCaption, fontSize = 15.sp)
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                enabled = enabled,
                singleLine = true,
                textStyle = TextStyle(color = DeskColors.TextPrimary, fontSize = 15.sp),
                cursorBrush = SolidColor(DeskColors.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit(true) }),
                modifier = Modifier.fillMaxWidth().onFocusChanged { onFocus(it.isFocused) },
            )
        }
        if (text.isEmpty()) {
            // Pastes the phone clipboard contents into the desktop.
            Box(
                Modifier
                    .size(44.dp)
                    .clickable(enabled = enabled) {
                        clipboard.getText()?.text?.takeIf { it.isNotEmpty() }?.let { onSend(it, false) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(DeskIcons.Paste, contentDescription = stringResource(R.string.compose_paste), tint = DeskColors.TextCaption, modifier = Modifier.size(20.dp))
            }
        } else {
            Box(
                Modifier
                    .size(44.dp)
                    .clickable(enabled = enabled) { submit(false) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(DeskIcons.Send, contentDescription = stringResource(R.string.compose_send), tint = DeskColors.Accent, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Full trackpad gestures:
 * - 1 finger: pointer movement with acceleration; tap: left click; hold 260ms or tap-drag: window drag
 * - 2 fingers: smooth scroll with momentum; pinch: zoom the window under the pointer; 2-finger tap: right click
 * - 3 fingers: swipe left/right to switch windows, down to show desktop, up for app drawer, tap for Back
 * - 4-finger tap: app drawer
 */
private suspend fun PointerInputScope.trackpadGestures(
    scope: CoroutineScope,
    haptics: HapticFeedback,
    onInput: (InputEvent) -> Unit,
) {
    val slop = viewConfiguration.touchSlop
    var lastTapEnd = 0L
    var momentumJob: Job? = null

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        momentumJob?.cancel()
        momentumJob = null

        val start = down.uptimeMillis
        var travelled = 0f
        var maxPointers = 1
        var end = start
        var dragging = false
        val tapDragArmed = (start - lastTapEnd) < 280L

        var multiDx = 0f
        var multiDy = 0f
        var multiTriggered = false
        val scrollFilter = dev.kryvanta.olyvexis.input.TrackpadScrollFilter(density)
        var pendingScrollDx = 0f
        var pendingScrollDy = 0f
        var scrollActive = false
        // Two fingers: scroll, or pinch-to-zoom when finger spacing changes more than travel.
        var twoFingerMode = 0 // 0 undecided, 1 scroll, 2 pinch
        var pinchStartSpan = 0f
        var pinchLastSpan = 0f
        var twoFingerTravel = 0f

        fun finishScrollIfActive() {
            if (scrollActive) {
                scrollActive = false
                onInput(InputEvent.ScrollEnd)
            }
        }

        val holdJob = scope.launch {
            delay(260)
            if (travelled < slop && maxPointers == 1 && !dragging) {
                dragging = true
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onInput(InputEvent.Button(MouseButton.Primary, pressed = true))
            }
        }

        try {
            while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                maxPointers = max(maxPointers, pressed.size)
                end = event.changes.maxOf { it.uptimeMillis }
                if (pressed.isEmpty()) break

                if (pressed.size == 1 && maxPointers == 1) {
                    val d = pressed[0].positionChange()
                    val dist = d.getDistance()
                    travelled += dist
                    if (tapDragArmed && !dragging && travelled > slop) {
                        holdJob.cancel()
                        dragging = true
                        onInput(InputEvent.Button(MouseButton.Primary, pressed = true))
                    }
                    if (d != Offset.Zero) {
                        val accel = if (InputSettings.pointerAcceleration.value) 1f + min(dist, 42f) / 18f else 1f
                        onInput(InputEvent.PointerMove(d.x * accel, d.y * accel))
                    }
                } else if (pressed.size == 2 && maxPointers == 2) {
                    holdJob.cancel()
                    val d = pressed.fold(Offset.Zero) { acc, c -> acc + c.positionChange() } / 2f
                    travelled += d.getDistance()
                    val span = (pressed[0].position - pressed[1].position).getDistance()
                    if (pinchStartSpan == 0f) {
                        pinchStartSpan = span
                        pinchLastSpan = span
                    }
                    twoFingerTravel += d.getDistance()
                    if (twoFingerMode == 0) {
                        pendingScrollDx += d.x
                        pendingScrollDy += d.y
                        val spread = abs(span - pinchStartSpan)
                        if (spread > 22f * density && spread > twoFingerTravel * 1.4f) {
                            twoFingerMode = 2
                            pinchLastSpan = span
                            pendingScrollDx = 0f
                            pendingScrollDy = 0f
                            onInput(InputEvent.Pinch(PinchPhase.Begin))
                        } else if (twoFingerTravel > slop * 0.6f) {
                            twoFingerMode = 1
                            scrollFilter.onMove(pendingScrollDx, pendingScrollDy, end)?.let { (sx, sy) ->
                                scrollActive = true
                                onInput(InputEvent.Scroll(sx, sy))
                            }
                            pendingScrollDx = 0f
                            pendingScrollDy = 0f
                        }
                    } else if (twoFingerMode == 2) {
                        if (pinchLastSpan > 1f && span > 1f) onInput(InputEvent.Pinch(PinchPhase.Change, span / pinchLastSpan))
                        pinchLastSpan = span
                    } else if (d != Offset.Zero) {
                        scrollFilter.onMove(d.x, d.y, end)?.let { (sx, sy) ->
                            scrollActive = true
                            onInput(InputEvent.Scroll(sx, sy))
                        }
                    }
                } else {
                    finishScrollIfActive()
                    if (pressed.size >= 3) {
                        holdJob.cancel()
                        val d = pressed.fold(Offset.Zero) { acc, c -> acc + c.positionChange() } / pressed.size.toFloat()
                        multiDx += d.x
                        multiDy += d.y
                        travelled += d.getDistance()
                        if (!multiTriggered && max(abs(multiDx), abs(multiDy)) > 90f) {
                            multiTriggered = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            when {
                                abs(multiDx) > abs(multiDy) -> DesktopController.cycle()
                                multiDy > 0 -> DesktopController.minimizeAll()
                                else -> DesktopController.drawerOpen.value = !DesktopController.drawerOpen.value
                            }
                        }
                    }
                }
                event.changes.forEach { it.consume() }
            }
        } finally {
            holdJob.cancel()
            finishScrollIfActive()
            if (dragging) onInput(InputEvent.Button(MouseButton.Primary, pressed = false))
            if (twoFingerMode == 2) onInput(InputEvent.Pinch(PinchPhase.End))
        }

        if (!dragging && twoFingerMode != 2) {
            if (twoFingerMode == 1 && travelled >= slop) {
                // In MouseAsTouch mode, lifting promptly triggers native fling; sending synthetic wheel ticks would hold the virtual finger down.
                if (!DesktopController.usesTouchScroll()) {
                    scrollFilter.releaseMomentum(end)?.let { (initVx, initVy) ->
                        var vx = initVx
                        var vy = initVy
                        momentumJob = scope.launch {
                            repeat(45) {
                                delay(16)
                                onInput(InputEvent.Scroll(vx, vy))
                                vx *= 0.90f
                                vy *= 0.90f
                                if (hypot(vx, vy) < 0.4f) return@launch
                            }
                        }
                    }
                }
            } else if (travelled < slop && !multiTriggered) {
                if (maxPointers >= 4) {
                    // Four-finger tap: toggle the app drawer.
                    DesktopController.drawerOpen.value = !DesktopController.drawerOpen.value
                } else if (maxPointers == 3) {
                    tapKey(onInput, KeyEvent.KEYCODE_BACK)
                } else {
                    val button = if (maxPointers == 2 || end - start > 500) MouseButton.Secondary else MouseButton.Primary
                    onInput(InputEvent.Button(button, pressed = true))
                    onInput(InputEvent.Button(button, pressed = false))
                    if (button == MouseButton.Primary) lastTapEnd = end
                }
            }
        }
    }
}

/** Enter key sent after text when pressing Send on the keyboard. */
internal fun enterKey(onInput: (InputEvent) -> Unit) = tapKey(onInput, KeyEvent.KEYCODE_ENTER)
