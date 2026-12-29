package dev.kryvanta.olyvexis.display

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.desktop.DesktopActivity
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.desktop.DesktopNotificationService
import dev.kryvanta.olyvexis.desktop.ScreenCapture
import dev.kryvanta.olyvexis.input.ActiveInput
import dev.kryvanta.olyvexis.input.BrowserInput
import dev.kryvanta.olyvexis.input.ShortcutKeyService
import dev.kryvanta.olyvexis.shizuku.ShellCommands
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import dev.kryvanta.olyvexis.stream.StreamSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface CableState {
    data object Idle : CableState
    data object Starting : CableState
    /** [vendorDesktop]: OEM desktop mode still running on the display. */
    data class Running(val displayId: Int, val name: String, val vendorDesktop: String? = null) : CableState
    data class Failed(val message: String) : CableState
}

/**
 * Wired mode: launches Olyvexis desktop directly onto a physical external display (HDMI/DP over USB-C).
 *
 * Enables Android's hidden desktop mode (`force_desktop_mode_on_external_displays`) so the system
 * treats the external display as a desktop display (hardware cursor, etc.). Does not enable
 * `enable_freeform_support` (see [enableHiddenDesktopMode]). Saves previous values and restores
 * them on stop. App windows are still managed by Olyvexis, independent of OEM freeform support.
 *
 * Only works when OEM desktop mode is off; otherwise it owns the display.
 */
object CableSession {
    private const val TAG = "Olyvexis/Cable"
    private const val PREFS = "cable"

    private val _state = MutableStateFlow<CableState>(CableState.Idle)
    val state: StateFlow<CableState> = _state.asStateFlow()

    private val mutex = Mutex()
    private var input: BrowserInput? = null
    private var unplugListener: DisplayManager.DisplayListener? = null
    private var presentation: ExternalDisplayPresentation? = null
    private var virtualDisplay: VirtualDisplayController? = null
    private var desktopDisplayId: Int? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Cable unplugged: stop session (close windows, restore settings) instead of falling back to phone. */
    private fun watchUnplug(context: Context, displayId: Int) {
        val dm = context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayRemoved(id: Int) {
                if (id == displayId) {
                    Log.i(TAG, "Display #$id unplugged, stopping the session")
                    scope.launch { stop(context) }
                }
            }
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayChanged(id: Int) = Unit
        }
        dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        unplugListener = listener
    }

    suspend fun start(context: Context, mode: DisplayMode.External) = mutex.withLock {
        if (_state.value is CableState.Running) return@withLock
        _state.value = CableState.Starting
        try {
            enableHiddenDesktopMode(context)
            val isXiaomi = HyperOsDisplayUnlocker.isCurrentDeviceXiaomiOrHyperOs()
            var hasRoot = if (isXiaomi) {
                withContext(Dispatchers.IO) { ShizukuManager.isRootAvailable() }
            } else {
                false
            }
            if (hasRoot && isXiaomi) {
                withContext(Dispatchers.IO) {
                    HyperOsDisplayUnlocker.applyRootExternalDisplayFix(context.packageName, mode.displayId)
                }
            }
            val vendor = mode.vendorDesktop ?: vendorDesktopOn(mode.displayId)
            var activeDisplayId = mode.displayId
            desktopDisplayId = activeDisplayId
            // Launch fullscreen (windowingMode 1): if OEM desktop mode is active it wraps apps in
            // a floating window; fullscreen lets Olyvexis cover the entire external display.
            val intent = Intent(context, DesktopActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val component = requireNotNull(intent.component).flattenToShortString()
            val qComp = "'${component.replace("'", "'\\''")}'"
            val startCmd = "am start --display ${mode.displayId} --windowingMode $WINDOWING_MODE_FULLSCREEN -n $qComp"
            val r = ShizukuManager.runCommand(startCmd)
            val output = "${r.stdout} ${r.stderr}".trim()
            if (output.contains("SecurityException") || output.contains("Permission Denial") || !r.isSuccess || output.contains("Error")) {
                if (!isXiaomi) {
                    hasRoot = withContext(Dispatchers.IO) { ShizukuManager.isRootAvailable() }
                }
                val rootLaunch = if (hasRoot) {
                    withContext(Dispatchers.IO) {
                        ShizukuManager.execRoot("am start --display ${mode.displayId} --windowingMode $WINDOWING_MODE_FULLSCREEN --user 0 -n $qComp")
                    }
                } else {
                    null
                }
                if (rootLaunch == null || !rootLaunch.isSuccess) {
                    if (output.contains("SecurityException") || output.contains("Permission Denial") || !r.isSuccess) {
                        Log.w(TAG, "Shell/Root launch denied on display #${mode.displayId}: $output")
                        activeDisplayId = try {
                            launchFromApp(context, mode.displayId, intent)
                            mode.displayId
                        } catch (launchErr: Exception) {
                            launchViaPresentation(context, mode) ?: throw launchErr
                        }
                    } else {
                        error("Could not open the desktop: $output")
                    }
                }
            }
            // Some ROMs (Xiaomi) report success but keep mirroring the phone: the desktop never opens on the display.
            if (activeDisplayId == mode.displayId && !desktopOpenedOn(mode.displayId)) {
                Log.w(TAG, "Desktop did not open on display #${mode.displayId}, trying a presentation window")
                activeDisplayId = launchViaPresentation(context, mode) ?: error(context.getString(R.string.cable_launch_blocked))
            }
            desktopDisplayId = activeDisplayId
            if (activeDisplayId == mode.displayId) {
                runCatching {
                    val orientCmd = "wm set-ignore-orientation-request -d ${mode.displayId} true"
                    val imeCmd = ShellCommands.displayImePolicy(mode.displayId, "local")
                    if (hasRoot) {
                        withContext(Dispatchers.IO) {
                            ShizukuManager.execRoot(orientCmd)
                            ShizukuManager.execRoot(imeCmd)
                        }
                    } else {
                        ShizukuManager.runCommand(orientCmd)
                        ShizukuManager.runCommand(imeCmd)
                    }
                }
                fillDisplay(mode)
            }
            input = BrowserInput(activeDisplayId, mode.width, mode.height).also {
                it.drawCursor = true
                ActiveInput.current = it
            }
            ShortcutKeyService.setEnabled(true)
            DesktopNotificationService.setEnabled(true)
            watchUnplug(context.applicationContext, mode.displayId)
            _state.value = CableState.Running(activeDisplayId, mode.name, vendor)
            Log.i(TAG, "Desktop on ${mode.name} (#$activeDisplayId, physical #${mode.displayId}) ${mode.width}x${mode.height}")
        } catch (e: Exception) {
            withContext(NonCancellable) {
                val targetId = desktopDisplayId ?: mode.displayId
                if (ScreenCapture.desktopDisplayId == targetId) {
                    DesktopController.finishRequests.value += 1
                }
                releasePresentationFallback()
                runCatching { restoreSettings(context) }
                    .onFailure { Log.w(TAG, "Could not restore settings after failed launch", it) }
            }
            if (e is CancellationException) {
                _state.value = CableState.Idle
                throw e
            }
            Log.e(TAG, "Could not start", e)
            _state.value = CableState.Failed(e.message ?: e.toString())
        }
    }

    private fun findActivity(context: Context): Activity? {
        var cur: Context? = context
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur
            cur = cur.baseContext
        }
        return null
    }

    private suspend fun launchViaPresentation(context: Context, mode: DisplayMode.External): Int? {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return null
        val display = dm.getDisplay(mode.displayId) ?: return null
        val activity = findActivity(context) ?: return null
        val surfaceReady = CompletableDeferred<Surface>()
        val pres = withContext(Dispatchers.Main) {
            val p = ExternalDisplayPresentation(
                context = activity,
                display = display,
                targetWidth = mode.width,
                targetHeight = mode.height,
                onSurfaceReady = { surface -> surfaceReady.complete(surface) },
                onSurfaceChanged = { surface ->
                    scope.launch {
                        virtualDisplay?.setSurface(surface)
                        DesktopActivity.redraw()
                    }
                },
                onSurfaceDestroyed = { surface ->
                    scope.launch {
                        virtualDisplay?.setSurface(null)
                        runCatching { surface.release() }
                    }
                },
            )
            runCatching { p.show() }.onFailure {
                Log.w(TAG, "Presentation.show() failed on display #${mode.displayId}", it)
            }.getOrNull()
            p
        }
        val surface = withTimeoutOrNull(3_000) { surfaceReady.await() }
        if (surface == null) {
            withContext(NonCancellable + Dispatchers.Main) { runCatching { pres.dismiss() } }
            return null
        }
        val vd = VirtualDisplayController()
        return try {
            val vdId = vd.create(mode.width, mode.height, StreamSession.DPI, surface)
            val component = ComponentName(context, DesktopActivity::class.java)
            val desktop = vd.launch(component)
            var attached = false
            if (desktop.isSuccess && !desktop.stdout.contains("Error")) {
                attached = withTimeoutOrNull(3_000) {
                    while (ScreenCapture.desktopDisplayId != vdId) delay(50)
                    true
                } == true
            }
            if (!attached) {
                runCatching {
                    val intent = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val options = ActivityOptions.makeBasic().setLaunchDisplayId(vdId)
                    context.startActivity(intent, options.toBundle())
                }
                attached = withTimeoutOrNull(2_000) {
                    while (ScreenCapture.desktopDisplayId != vdId) delay(50)
                    true
                } == true
            }
            if (!attached) {
                Log.w(TAG, "VirtualDisplay fallback did not attach DesktopActivity (#$vdId): ${desktop.stdout} ${desktop.stderr}")
                withContext(NonCancellable) {
                    vd.release()
                    withContext(Dispatchers.Main) { runCatching { pres.dismiss() } }
                }
                null
            } else {
                virtualDisplay = vd
                presentation = pres
                DesktopActivity.redraw()
                scope.launch {
                    delay(250)
                    DesktopActivity.redraw()
                }
                Log.i(TAG, "Opened desktop via Presentation fallback: physical #${mode.displayId} -> virtual #$vdId")
                vdId
            }
        } catch (e: Exception) {
            Log.w(TAG, "Presentation VirtualDisplay fallback threw on #${mode.displayId}", e)
            withContext(NonCancellable) {
                vd.release()
                withContext(Dispatchers.Main) { runCatching { pres.dismiss() } }
            }
            null
        }
    }

    fun onHostResumed() {
        val pres = presentation ?: return
        if (_state.value !is CableState.Running) return
        scope.launch(Dispatchers.Main) {
            if (!pres.isShowing) {
                runCatching { pres.show() }
            }
            DesktopActivity.redraw()
        }
    }

    private suspend fun releasePresentationFallback() {
        desktopDisplayId = null
        val vd = virtualDisplay
        virtualDisplay = null
        if (vd != null) {
            withContext(Dispatchers.IO) { runCatching { vd.release() } }
        }
        val pres = presentation
        presentation = null
        if (pres != null) {
            withContext(Dispatchers.Main) { runCatching { pres.dismiss() } }
        }
    }

    private suspend fun launchFromApp(context: Context, displayId: Int, intent: Intent) {
        val manager = context.getSystemService(ActivityManager::class.java)
        val message = context.getString(R.string.cable_launch_blocked)
        check(manager.isActivityStartAllowedOnDisplay(context, displayId, intent)) { message }
        try {
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            context.startActivity(intent, options.toBundle())
        } catch (e: SecurityException) {
            throw IllegalStateException(message, e)
        }
        check(desktopOpenedOn(displayId)) { message }
    }

    private suspend fun desktopOpenedOn(displayId: Int): Boolean = withTimeoutOrNull(5_000) {
        while (ScreenCapture.desktopDisplayId != displayId) delay(50)
        true
    } == true

    suspend fun stop(context: Context) = mutex.withLock {
        unplugListener?.let { context.getSystemService(DisplayManager::class.java).unregisterDisplayListener(it) }
        unplugListener = null
        DesktopController.closeAllAndWait()
        DesktopController.finishRequests.value += 1
        releasePresentationFallback()
        if (ActiveInput.current === input) ActiveInput.current = null
        ShortcutKeyService.setEnabled(false)
        DesktopNotificationService.setEnabled(false)
        input?.close()
        input = null
        runCatching { restoreSettings(context) }
        _state.value = CableState.Idle
    }

    private const val WINDOWING_MODE_FULLSCREEN = 1
    private val ROOT_TASK_REGEX = Regex("""RootTask id=\d+ .*displayId=(\d+)""")
    private val TASK_ID_REGEX = Regex("""taskId=(\d+):""")
    private val BOUNDS_REGEX = Regex("""bounds=\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")

    /**
     * Whether an OEM desktop mode is active on [displayId]. Apps often cannot see its private
     * display directly, so query via Shizuku whether its launcher task is running on it.
     */
    private suspend fun vendorDesktopOn(displayId: Int): String? {
        val tasks = runCatching { ShizukuManager.runCommand("am stack list").stdout }.getOrDefault("")
        var onDisplay = false
        for (line in tasks.lineSequence()) {
            val root = ROOT_TASK_REGEX.find(line)
            if (root != null) {
                onDisplay = root.groupValues[1].toInt() == displayId
                continue
            }
            if (onDisplay && VENDOR_LAUNCHERS.keys.any { line.contains(": $it/") }) {
                return VENDOR_LAUNCHERS.entries.first { line.contains(": ${it.key}/") }.value
            }
        }
        return null
    }

    /** OEM desktop launcher packages mapped to user-facing names. */
    private val VENDOR_LAUNCHERS = mapOf(
        "com.sec.android.app.desktoplauncher" to "Samsung DeX",
        "com.motorola.mobiledesktop" to "Motorola Ready For",
        "com.hihonor.desktop.systemui" to "Honor PC mode",
        "com.huawei.desktop.systemui" to "Huawei PC mode",
        "com.miui.desktop" to "Xiaomi Desktop",
        "com.xiaomi.mirror" to "Xiaomi HyperConnect",
        "cn.nubia.pc" to "RedMagic Console",
        "com.nubia.desktop" to "RedMagic Console",
        "cn.nubia.zsmartcast" to "RedMagic Cast",
    )

    /**
     * Some ROMs (e.g. Honor MagicOS) still open the desktop as a floating window despite requesting
     * fullscreen. Resize its task bounds to fill the external display when that happens.
     */
    private suspend fun fillDisplay(mode: DisplayMode.External) {
        repeat(6) { attempt ->
            delay(if (attempt == 0) 400 else 300)
            val list = ShizukuManager.runCommand("am stack list").stdout
            val line = list.lineSequence().firstOrNull {
                it.contains("dev.kryvanta.olyvexis/dev.kryvanta.olyvexis.desktop.DesktopActivity") ||
                    it.contains("dev.kryvanta.olyvexis/.desktop.DesktopActivity")
            } ?: return@repeat
            val task = TASK_ID_REGEX.find(line)?.groupValues?.get(1) ?: return
            val b = BOUNDS_REGEX.find(line)?.groupValues?.drop(1)?.map { it.toInt() }
            val full = b != null && b[0] <= 0 && b[1] <= 0 && b[2] >= mode.width && b[3] >= mode.height
            if (full) return
            Log.i(TAG, "Desktop is a $b window, stretching it to ${mode.width}x${mode.height}")
            ShizukuManager.runCommand("am task resize $task 0 0 ${mode.width} ${mode.height}")
            return
        }
    }

    /**
     * Restore system settings if a previous wired session crashed, was force-stopped, or updated
     * before cleanup. Called on startup once Shizuku is ready; no-op if active or nothing saved.
     */
    suspend fun recoverLeftoverSettings(context: Context) = mutex.withLock {
        if (_state.value is CableState.Running || _state.value is CableState.Starting) return@withLock
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("saved", false)) return@withLock
        Log.i(TAG, "Restoring system settings left over from the previous run")
        runCatching { restoreSettings(context) }.onFailure { Log.w(TAG, "Could not restore settings", it) }
    }

    /** Enable Android's hidden desktop mode and save previous values for restoration. */
    private suspend fun enableHiddenDesktopMode(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains("saved")) {
            val desktop = ShizukuManager.runCommand("settings get global force_desktop_mode_on_external_displays").stdout
            val freeform = ShizukuManager.runCommand("settings get global enable_freeform_support").stdout
            val resizable = ShizukuManager.runCommand("settings get global force_resizable_activities").stdout
            val showImeHard = ShizukuManager.runCommand("settings get secure show_ime_with_hard_keyboard").stdout
            prefs.edit()
                .putString("desktop", desktop)
                .putString("freeform", freeform)
                .putString("resizable", resizable)
                .putString("show_ime_hard", showImeHard)
                .putBoolean("saved", true)
                .apply()
        }
        ShizukuManager.runCommand(ShellCommands.FORCE_DESKTOP_MODE_ON)
        ShizukuManager.runCommand(ShellCommands.FORCE_RESIZABLE_ON)
        if (DesktopController.windowImeEnabled.value) {
            ShizukuManager.runCommand(ShellCommands.SHOW_IME_WITH_HARD_KEYBOARD_ON)
        }
        // Do not enable enable_freeform_support: it causes external displays to open everything as
        // floating windows (e.g. Honor places the desktop in a corner). Olyvexis manages windows
        // itself. If a previous run left it enabled, restore the original value.
        val freeform = prefs.getString("freeform", "null")
        ShizukuManager.runCommand(ShellCommands.restoreGlobalSetting("enable_freeform_support", freeform))
    }

    private suspend fun restoreSettings(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("saved", false)) return
        for (
            (key, setting) in listOf(
                "desktop" to "force_desktop_mode_on_external_displays",
                "freeform" to "enable_freeform_support",
                "resizable" to "force_resizable_activities",
            )
        ) {
            val old = prefs.getString(key, "null")
            val result = ShizukuManager.runCommand(ShellCommands.restoreGlobalSetting(setting, old))
            check(result.isSuccess) { "Could not restore $setting: ${result.stderr.ifBlank { result.stdout }}" }
        }
        if (prefs.contains("show_ime_hard")) {
            val oldIme = prefs.getString("show_ime_hard", "null")
            runCatching {
                ShizukuManager.runCommand(ShellCommands.restoreSecureSetting("show_ime_with_hard_keyboard", oldIme))
            }
        }
        prefs.edit().clear().apply()
        refreshGestureNavigation()
    }

    internal suspend fun syncShowImeWithHardKeyboard(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains("show_ime_hard")) {
            val current = ShizukuManager.runCommand("settings get secure show_ime_with_hard_keyboard").stdout
            prefs.edit().putString("show_ime_hard", current).apply()
        }
        if (enabled) {
            ShizukuManager.runCommand(ShellCommands.SHOW_IME_WITH_HARD_KEYBOARD_ON)
        } else {
            val oldIme = prefs.getString("show_ime_hard", "null")
            ShizukuManager.runCommand(ShellCommands.restoreSecureSetting("show_ime_with_hard_keyboard", oldIme))
        }
    }

    /**
     * Re-arm Android gestural navigation (and MagicOS secure gesture nav on HONOR) after
     * external display mode / resizable activity changes so swipe-home/back keeps working without rebooting.
     */
    internal suspend fun refreshGestureNavigation() {
        runCatching {
            val mode = ShizukuManager.runCommand("settings get secure navigation_mode").stdout.trim()
            if (mode == "2") {
                ShizukuManager.runCommand("cmd overlay enable com.android.internal.systemui.navbar.gestural")
            }
            if (android.os.Build.MANUFACTURER.equals("HONOR", ignoreCase = true)) {
                val sec = ShizukuManager.runCommand("settings get secure secure_gesture_navigation").stdout.trim()
                if (sec == "1") {
                    ShizukuManager.runCommand("settings put secure secure_gesture_navigation 1")
                }
            }
        }
    }
}
