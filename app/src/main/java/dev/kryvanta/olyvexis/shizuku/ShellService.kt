package dev.kryvanta.olyvexis.shizuku

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.hardware.input.InputManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Shizuku UserService: runs in a separate process spawned by Shizuku (`dev.kryvanta.olyvexis:shell`)
 * under the shell UID.
 *
 * Shizuku passes a [Context] (since API 13). Do not pass it directly to system services; wrap it
 * in [ShellContext] because system services require the package name to match the shell UID.
 */
class ShellService(context: Context) : IShellService.Stub() {
    private val shellContext = ShellContext(context)
    private val displays = ConcurrentHashMap<Int, VirtualDisplay>()
    private val audioLock = Any()
    private var audioRecord: AudioRecord? = null
    private var audioRecordReleased: AtomicBoolean? = null
    private var audioWriteFd: ParcelFileDescriptor? = null
    private var audioThread: Thread? = null
    @Volatile private var audioRunning = false
    private val backgroundExecutor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "olyvexis-shell-bg").apply { isDaemon = true }
    }

    /** DisplayManager backed by [ShellContext]. DisplayManager(Context) is hidden, so invoke via reflection. */
    private val displayManager: DisplayManager by lazy {
        val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
        ctor.isAccessible = true
        ctor.newInstance(shellContext)
    }

    /**
     * Hidden InputManager for event injection (shell holds INJECT_EVENTS). On Android 14+ it lives on
     * InputManagerGlobal; earlier versions use InputManager.getInstance().
     */
    private val injector: Pair<Any, Method> by lazy {
        val manager = runCatching {
            Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)
        }.getOrNull() ?: InputManager::class.java.getMethod("getInstance").invoke(null)!!
        val inject = manager.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        manager to inject
    }

    private val setDisplayId: Method by lazy {
        InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
    }

    private fun inject(displayId: Int, event: InputEvent, mode: Int = INJECT_MODE_ASYNC): Boolean = try {
        setDisplayId.invoke(event, displayId)
        val (manager, method) = injector
        method.invoke(manager, event, mode) as Boolean
    } catch (e: Exception) {
        Log.w(TAG, "Could not inject the event into display $displayId", e)
        false
    }

    override fun injectMotionEvent(displayId: Int, event: MotionEvent): Boolean = inject(displayId, event)

    override fun injectKeyEvent(displayId: Int, event: KeyEvent): Boolean = inject(displayId, event)

    override fun focusTask(taskId: Int): Boolean {
        if (taskId <= 0) return false
        val invoked = runCatching {
            val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
            runCatching {
                atm.javaClass.getMethod("setFocusedTask", Int::class.javaPrimitiveType).invoke(atm, taskId)
                true
            }.recoverCatching {
                atm.javaClass.getMethod("setFocusedRootTask", Int::class.javaPrimitiveType).invoke(atm, taskId)
                true
            }.getOrThrow()
        }.recoverCatching {
            val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
            am.javaClass.getMethod("setFocusedTask", Int::class.javaPrimitiveType).invoke(am, taskId)
            true
        }
        invoked.onFailure { t -> Log.w(TAG, "Failed to focus task $taskId", t) }
        return invoked.getOrDefault(false)
    }

    /** MotionEvent.setActionButton is hidden; callable from the shell process. */
    private val setActionButton: Method? by lazy {
        runCatching { MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType) }.getOrNull()
    }

    override fun injectMouse(
        displayId: Int,
        action: Int,
        x: Float,
        y: Float,
        buttons: Int,
        actionButton: Int,
        downTime: Long,
        vscroll: Float,
        hscroll: Float,
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = if (buttons != 0) 1f else 0f
            size = 1f
            if (action == MotionEvent.ACTION_SCROLL) {
                setAxisValue(MotionEvent.AXIS_VSCROLL, vscroll)
                setAxisValue(MotionEvent.AXIS_HSCROLL, hscroll)
            }
        }
        val event = MotionEvent.obtain(
            if (downTime > 0) downTime else now, now, action, 1, arrayOf(props), arrayOf(coords),
            0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        if (actionButton != 0) runCatching { setActionButton?.invoke(event, actionButton) }
        return inject(displayId, event).also { event.recycle() }
    }

    override fun injectKey(displayId: Int, action: Int, keyCode: Int, metaState: Int, downTime: Long, repeat: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val event = KeyEvent(
            if (downTime > 0) downTime else now, now, action, keyCode, repeat, metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
        )
        return inject(displayId, event)
    }

    /**
     * ClipboardManager bound to ShellContext (package com.android.shell). Avoid getSystemService:
     * it binds to the app context package name and system rejects it due to UID mismatch.
     */
    private val clipboard: ClipboardManager? by lazy {
        runCatching {
            val looper = Looper.getMainLooper() ?: Looper.myLooper()
            if (looper == null) {
                Log.w(TAG, "No Looper available for ClipboardManager on current thread")
                return@runCatching null
            }
            ClipboardManager::class.java
                .getDeclaredConstructor(Context::class.java, Handler::class.java)
                .apply { isAccessible = true }
                .newInstance(shellContext, Handler(looper))
        }.onFailure { Log.w(TAG, "Could not create ClipboardManager", it) }.getOrNull()
    }

    private val virtualKeyboardMap: KeyCharacterMap by lazy {
        KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
    }

    private val mirrorDisplayMethod: Method by lazy {
        DisplayManager::class.java.getMethod(
            "createVirtualDisplay",
            String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Surface::class.java,
        )
    }

    override fun injectText(displayId: Int, text: String): Boolean {
        // Type ASCII characters directly via key events.
        val events = virtualKeyboardMap.getEvents(text.toCharArray())
        if (events != null) return events.all { inject(displayId, it) }
        // Non-ASCII characters (e.g. accented Vietnamese): Android no longer allows ACTION_MULTIPLE
        // KeyEvents, so place text on the clipboard and send PASTE (overwrites device clipboard).
        val cm = clipboard ?: return false
        return try {
            cm.setPrimaryClip(ClipData.newPlainText("Olyvexis", text))
            val now = SystemClock.uptimeMillis()
            // Wait until the app has handled PASTE, or the next text sets the clipboard before the app reads it.
            listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).all { action ->
                inject(
                    displayId,
                    KeyEvent(now, now, action, KeyEvent.KEYCODE_PASTE, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD),
                    INJECT_MODE_WAIT_FOR_FINISH,
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not paste the text", e)
            false
        }
    }

    override fun destroy() {
        Log.i(TAG, "destroy")
        backgroundExecutor.shutdownNow()
        stopAudioCapture()
        displays.values.forEach { runCatching { it.release() } }
        displays.clear()
        exitProcess(0)
    }

    override fun startAudioCapture(sampleRate: Int, channels: Int): ParcelFileDescriptor? {
        val token = Binder.clearCallingIdentity()
        try {
            stopAudioCapture()
            val channelMask = if (channels >= 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val encoding = AudioFormat.ENCODING_PCM_16BIT
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelMask, encoding)
            if (minBuf <= 0) return null
            val frameBytes = (sampleRate / 50) * channels.coerceIn(1, 2) * 2
            val bufSize = maxOf(minBuf * 2, frameBytes * 4)
            val format = AudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(sampleRate)
                .setChannelMask(channelMask)
                .build()
            val record = buildSubmixRecord(format, bufSize) ?: return null
            val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull() ?: run {
                runCatching { record.release() }
                return null
            }
            val readFd = pipe[0]
            val writeFd = pipe[1]
            val released = AtomicBoolean(false)
            fun releaseOnce() {
                if (released.compareAndSet(false, true)) {
                    runCatching { record.release() }
                }
            }
            return try {
                synchronized(audioLock) {
                    audioRecord = record
                    audioRecordReleased = released
                    audioWriteFd = writeFd
                    audioRunning = true
                }
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Audio capture did not start" }
                val worker = thread(name = "olyvexis-audio-cap", isDaemon = true) {
                    val pcm = ByteArray(frameBytes)
                    val out = ParcelFileDescriptor.AutoCloseOutputStream(writeFd)
                    try {
                        while (audioRunning) {
                            val read = record.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                            if (read <= 0) break
                            out.write(pcm, 0, read)
                        }
                    } catch (_: Exception) {
                        // Reader closed the pipe or recording stopped.
                    } finally {
                        synchronized(audioLock) {
                            if (audioRecord === record) {
                                audioRecord = null
                                audioRecordReleased = null
                            }
                            if (audioWriteFd === writeFd) audioWriteFd = null
                            if (audioThread === Thread.currentThread()) audioThread = null
                            audioRunning = false
                        }
                        runCatching { out.close() }
                        runCatching { writeFd.close() }
                        runCatching { record.stop() }
                        releaseOnce()
                    }
                }
                synchronized(audioLock) {
                    audioThread = worker
                }
                readFd
            } catch (e: Exception) {
                Log.w(TAG, "Could not start audio capture", e)
                runCatching { readFd.close() }
                runCatching { writeFd.close() }
                releaseOnce()
                synchronized(audioLock) {
                    if (audioRecord === record) {
                        audioRecord = null
                        audioRecordReleased = null
                    }
                    if (audioWriteFd === writeFd) audioWriteFd = null
                    audioRunning = false
                }
                null
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    override fun stopAudioCapture() {
        val record: AudioRecord?
        val released: AtomicBoolean?
        val writeFd: ParcelFileDescriptor?
        val worker: Thread?
        synchronized(audioLock) {
            audioRunning = false
            record = audioRecord
            audioRecord = null
            released = audioRecordReleased
            audioRecordReleased = null
            writeFd = audioWriteFd
            audioWriteFd = null
            worker = audioThread
            audioThread = null
        }
        runCatching { record?.stop() }
        runCatching { writeFd?.close() }
        worker?.join(500)
        if (record != null && (released == null || released.compareAndSet(false, true))) {
            runCatching { record.release() }
        }
    }

    private fun submixAttributes(): AudioAttributes {
        val attrBuilder = AudioAttributes.Builder()
        AudioAttributes.Builder::class.java
            .getMethod("setInternalCapturePreset", Int::class.javaPrimitiveType)
            .invoke(attrBuilder, MediaRecorder.AudioSource.REMOTE_SUBMIX)
        return attrBuilder.build()
    }

    private fun initializedRecord(attempt: String, build: () -> AudioRecord): AudioRecord? {
        return try {
            val rec = build()
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                rec
            } else {
                Log.w(TAG, "$attempt uninitialized state=${rec.state}")
                runCatching { rec.release() }
                null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "$attempt failed", t)
            null
        }
    }

    @SuppressLint("MissingPermission", "WrongConstant")
    private fun buildSubmixRecord(format: AudioFormat, bufferSize: Int): AudioRecord? {
        initializedRecord("Builder.REMOTE_SUBMIX") {
            val builder = AudioRecord.Builder()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setContext(shellContext)
            }
            builder
                .setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .build()
        }?.let { return it }

        initializedRecord("Builder.setAudioAttributes") {
            val builder = AudioRecord.Builder()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setContext(shellContext)
            }
            AudioRecord.Builder::class.java
                .getMethod("setAudioAttributes", AudioAttributes::class.java)
                .invoke(builder, submixAttributes())
            builder
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .build()
        }?.let { return it }

        return initializedRecord("AudioRecord.ctor") {
            AudioRecord::class.java
                .getDeclaredConstructor(
                    AudioAttributes::class.java,
                    AudioFormat::class.java,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                )
                .apply { isAccessible = true }
                .newInstance(submixAttributes(), format, bufferSize, AudioManager.AUDIO_SESSION_ID_GENERATE)
        }
    }

    override fun exec(command: String, timeoutMs: Long): ShellResult = runShell(command, timeoutMs)

    override fun createVirtualDisplay(
        name: String,
        width: Int,
        height: Int,
        densityDpi: Int,
        surface: Surface?,
        systemDecorations: Boolean,
        refreshRate: Int,
    ): Int {
        // Try the full flag set first; if rejected (older Android, custom ROM, or missing
        // ADD_TRUSTED_DISPLAY), progressively drop hidden flags.
        val attempts = listOf(
            virtualDisplayFlags(systemDecorations),
            FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or FLAG_DESTROY_CONTENT_ON_REMOVAL or FLAG_TRUSTED,
            FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY,
        ).distinct()
        var display: VirtualDisplay? = null
        var lastError: Exception? = null
        for (flags in attempts) {
            Log.i(TAG, "createVirtualDisplay $name ${width}x$height@$densityDpi flags=0x${flags.toString(16)}")
            try {
                display = if (refreshRate > 60 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    displayManager.createVirtualDisplay(
                        VirtualDisplayConfig.Builder(name, width, height, densityDpi)
                            .setSurface(surface)
                            .setFlags(flags)
                            .setRequestedRefreshRate(refreshRate.toFloat())
                            .build(),
                    )
                } else {
                    displayManager.createVirtualDisplay(name, width, height, densityDpi, surface, flags)
                }
                if (display != null) break
            } catch (e: Exception) {
                Log.w(TAG, "Rejected with flags=0x${flags.toString(16)}", e)
                lastError = e
            }
        }
        if (display == null) {
            throw IllegalStateException("Could not create the virtual display: ${lastError ?: "createVirtualDisplay returned null"}")
        }
        val id = display.display.displayId
        displays[id] = display
        if (id > 0) runCatching { runShell("wm density $densityDpi -d $id", 1_500) }
        return id
    }

    override fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, densityDpi: Int) {
        displays[displayId]?.resize(width, height, densityDpi)
        if (displayId > 0) runCatching { runShell("wm density $densityDpi -d $displayId", 1_500) }
    }

    override fun setVirtualDisplaySurface(displayId: Int, surface: Surface?) {
        displays[displayId]?.surface = surface
    }

    /**
     * Hidden static DisplayManager.createVirtualDisplay(name, w, h, displayIdToMirror, surface) (Android 14+):
     * uses shell's CAPTURE_VIDEO_OUTPUT to mirror any display, virtual ones included.
     */
    override fun createMirrorDisplay(name: String, width: Int, height: Int, displayIdToMirror: Int, surface: Surface?): Int {
        check(Build.VERSION.SDK_INT >= 34) { "Mirroring needs Android 14 or newer" }
        val display = mirrorDisplayMethod.invoke(null, name, width, height, displayIdToMirror, surface) as? VirtualDisplay
            ?: throw IllegalStateException("createVirtualDisplay (mirror) returned null")
        val id = display.display.displayId
        displays[id] = display
        return id
    }

    override fun releaseVirtualDisplay(displayId: Int) {
        displays.remove(displayId)?.release()
    }

    private fun shellQuote(arg: String): String = "'${arg.replace("'", "'\\''")}'"

    override fun startActivityOnDisplay(component: String, displayId: Int): ShellResult {
        // Single-quote component names so inner Activity classes containing '$' (e.g. YouTube's Shell$HomeActivity) are not expanded by sh.
        return runShell("am start --display $displayId --windowingMode 1 -n ${shellQuote(component)}", 10_000)
    }

    override fun launchAppInWindow(component: String, displayId: Int): ShellResult {
        val pkg = component.substringBefore('/')
        val qPkg = shellQuote(pkg)
        val qComp = shellQuote(component)
        // Best-effort compat overrides so apps reflow natively to window dimensions rather than size-compat scaling.
        runShell("am compat enable FORCE_RESIZE_APP $qPkg", 2_000)
        runShell("am compat enable OVERRIDE_ANY_ORIENTATION $qPkg", 2_000)
        runShell("am compat enable OVERRIDE_MIN_ASPECT_RATIO $qPkg", 2_000)
        // If the app is already running on the phone, move its existing task to this display first
        // instead of force-stopping the user's running app (explicit restartInWindow handles DPI resets).
        moveTasksToDisplay(pkg, displayId)
        // Fullscreen inside the window's own virtual display (do not let system wrap it as freeform).
        val result = runShell("am start --display $displayId --windowingMode 1 -n $qComp", 10_000)
        // Apps with a splash screen may launch their main activity onto the phone display.
        // Schedule follow-up moves off the Binder thread so IPC stays responsive.
        for (attempt in 1..3) {
            backgroundExecutor.schedule(
                {
                    if (displays.containsKey(displayId)) {
                        runCatching { moveTasksToDisplay(pkg, displayId) }
                    }
                },
                attempt * 400L,
                TimeUnit.MILLISECONDS,
            )
        }
        return result
    }

    /** Move all tasks of [pkg] currently on the phone display (display 0) to [displayId]. */
    private fun moveTasksToDisplay(pkg: String, displayId: Int): Boolean {
        val list = runShell("am stack list", 5_000).stdout
        var rootId = -1
        var rootDisplay = -1
        val toMove = linkedSetOf<Int>()
        for (line in list.lineSequence()) {
            val root = ROOT_TASK.find(line)
            if (root != null) {
                rootId = root.groupValues[1].toInt()
                rootDisplay = root.groupValues[2].toInt()
                continue
            }
            if (rootDisplay == 0 && line.trimStart().startsWith("taskId=") && line.contains(": $pkg/")) {
                toMove += rootId
            }
        }
        for (id in toMove) {
            Log.i(TAG, "Moving task $id of $pkg to display $displayId")
            runShell("am display move-stack $id $displayId", 5_000)
        }
        return toMove.isNotEmpty()
    }

    private fun virtualDisplayFlags(systemDecorations: Boolean): Int {
        // Omit FLAG_PUBLIC to keep the display private to shell. When
        // force_desktop_mode_on_external_displays is enabled (wired mode), Android forces desktop
        // mode (launcher + nav bar + freeform windows) on all public secondary displays. Keeping it
        // private avoids that while shell can still launch apps onto it.
        var flags = FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or
            FLAG_DESTROY_CONTENT_ON_REMOVAL or FLAG_TRUSTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags = flags or FLAG_OWN_DISPLAY_GROUP
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            flags = flags or FLAG_ALWAYS_UNLOCKED or FLAG_TOUCH_FEEDBACK_DISABLED
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Do not set FLAG_DEVICE_DISPLAY_GROUP without an IVirtualDevice; FLAG_OWN_DISPLAY_GROUP
            // already places the virtual display in its own isolated DisplayGroup.
            flags = flags or FLAG_OWN_FOCUS
        }
        if (systemDecorations) flags = flags or FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS
        return flags
    }

    private fun runShell(command: String, timeoutMs: Long): ShellResult =
        ProcessRunner.run(arrayOf("sh", "-c", command), timeoutMs, "shell")

    private companion object {
        const val TAG = "Olyvexis/Shell"

        // DisplayManager VIRTUAL_DISPLAY_FLAG_* constants (several are hidden from the SDK).
        const val FLAG_PUBLIC = 1 shl 0
        const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
        const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        const val FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS = 1 shl 9
        const val FLAG_TRUSTED = 1 shl 10
        const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
        const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
        const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
        const val FLAG_OWN_FOCUS = 1 shl 14

        val ROOT_TASK = Regex("""RootTask id=(\d+) .*displayId=(\d+)""")

        // InputManager.INJECT_INPUT_EVENT_MODE_ASYNC (hidden).
        const val INJECT_MODE_ASYNC = 0
        const val INJECT_MODE_WAIT_FOR_FINISH = 2
    }
}
