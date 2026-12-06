package dev.kryvanta.olyvexis.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import dev.kryvanta.olyvexis.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.io.File

/** Active privilege backend backing Olyvexis. */
enum class PrivilegeMode {
    /** Shizuku daemon running as Root (UID 0). */
    ROOT_SHIZUKU,
    /** Shizuku daemon running as Shell (UID 2000 via ADB/Wireless Debugging). */
    ADB_SHIZUKU,
    /** Shizuku is not ready. */
    NONE,
}

/** Shizuku connection state in progression order. */
enum class ShizukuState {
    /** Shizuku is not installed or its service is not running (no binder). */
    NotRunning,
    /** Shizuku version is too old (pre-API 11) and must be updated. */
    Outdated,
    /** Shizuku is running but the app has not been granted permission. */
    NoPermission,
    /** Permission was denied with "Don't ask again"; must be granted manually in Shizuku. */
    PermissionDenied,
    /** Permission granted and ready to execute shell commands. */
    Ready,
}

class ShizukuException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Connects to Shizuku, requests permission, and executes shell commands via [ShellService].
 *
 * When Shizuku is started via Wireless Debugging on-device, it must be re-enabled after every
 * reboot. The binder may drop at any time; when it does, [service] is cleared and the next
 * [runCommand] call rebinds.
 */
object ShizukuManager {
    private const val TAG = "Olyvexis/Shizuku"
    const val PERMISSION_REQUEST_CODE = 1001
    private const val BIND_TIMEOUT_MS = 10_000L
    const val DEFAULT_COMMAND_TIMEOUT_MS = 15_000L

    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val ROOT_PROBE_TIMEOUT_MS = 2_000L
    private const val SU_PATH_PREFIX =
        "PATH=/product/bin:/apex/com.android.runtime/bin:/system/bin:/system/xbin:/sbin:/debug_ramdisk:\$PATH"

    private val _state = MutableStateFlow(ShizukuState.NotRunning)
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private val _privilegeMode = MutableStateFlow(PrivilegeMode.NONE)
    val privilegeMode: StateFlow<PrivilegeMode> = _privilegeMode.asStateFlow()

    private val lock = Any()
    private var service: IShellService? = null
    private var pendingService: CompletableDeferred<IShellService>? = null

    /** Initialized in [init] because [version][Shizuku.UserServiceArgs.version] uses APK install time. */
    private lateinit var userServiceArgs: Shizuku.UserServiceArgs

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) {
                Log.w(TAG, "ShellService returned an invalid binder")
                failPending(ShizukuException("ShellService is not responding"))
                return
            }
            val shell = IShellService.Stub.asInterface(binder)
            synchronized(lock) {
                service = shell
                pendingService?.complete(shell)
                pendingService = null
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.i(TAG, "ShellService disconnected")
            synchronized(lock) { service = null }
        }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDead = Shizuku.OnBinderDeadListener {
        Log.i(TAG, "Shizuku binder died")
        synchronized(lock) { service = null }
        failPending(ShizukuException("Shizuku stopped"))
        _state.value = ShizukuState.NotRunning
        _privilegeMode.value = PrivilegeMode.NONE
    }
    private val permissionResult =
        Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
            if (requestCode == PERMISSION_REQUEST_CODE) refresh()
        }

    fun init(context: Context) {
        // Shizuku reuses the old ShellService process if version is unchanged. Use APK install time
        // so every fresh install (including debug builds with the same versionCode) runs new code.
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        userServiceArgs = Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ShellService::class.java.name),
        )
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE * 31 + (installed / 1000).toInt())
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        refresh()
    }

    fun refresh() {
        val nextState = try {
            when {
                !Shizuku.pingBinder() -> ShizukuState.NotRunning
                Shizuku.isPreV11() -> ShizukuState.Outdated
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuState.Ready
                Shizuku.shouldShowRequestPermissionRationale() -> ShizukuState.PermissionDenied
                else -> ShizukuState.NoPermission
            }
        } catch (e: Exception) {
            // Binder can die between the calls above.
            Log.w(TAG, "Could not check Shizuku", e)
            ShizukuState.NotRunning
        }
        _state.value = nextState
        _privilegeMode.value = if (nextState == ShizukuState.Ready) {
            privilegeModeForUid(serverUid())
        } else {
            PrivilegeMode.NONE
        }
    }

    /** Maps Shizuku server UID to [PrivilegeMode]. Both UID 2000 and UID 0 are supported. */
    fun privilegeModeForUid(uid: Int?): PrivilegeMode = when (uid) {
        0 -> PrivilegeMode.ROOT_SHIZUKU
        null -> PrivilegeMode.NONE
        else -> PrivilegeMode.ADB_SHIZUKU
    }

    /** Returns true if this app currently holds Root (su) permission. */
    fun isRootAvailable(): Boolean {
        val res = execRoot("id", ROOT_PROBE_TIMEOUT_MS)
        return res.isSuccess && res.stdout.contains("uid=0")
    }

    /** Executes a shell command with Root (`su -c`) and timeout protection. */
    fun execRoot(
        command: String,
        timeoutMs: Long = DEFAULT_COMMAND_TIMEOUT_MS,
    ): ShellResult {
        val escaped = "'" + command.replace("'", "'\\''") + "'"
        return ProcessRunner.run(
            command = arrayOf("/system/bin/sh", "-c", "$SU_PATH_PREFIX exec su -c $escaped"),
            timeoutMs = timeoutMs,
            threadPrefix = "olyvexis-root",
            errorFallback = "Root launch failed",
        )
    }

    /**
     * Starts the Shizuku daemon via Root (`su`) using Shizuku's bundled `libshizuku.so` binary so
     * rooted devices do not have to re-pair Wireless Debugging after a reboot.
     */
    suspend fun startShizukuWithRoot(context: Context): ShellResult = withContext(Dispatchers.IO) {
        val nativeDir = runCatching {
            context.packageManager.getApplicationInfo(SHIZUKU_PACKAGE, 0).nativeLibraryDir
        }.getOrNull() ?: return@withContext ShellResult(
            ShellResult.EXIT_ERROR,
            "",
            "Shizuku app ($SHIZUKU_PACKAGE) is not installed",
        )
        val binary = File(nativeDir, "libshizuku.so")
        if (!binary.exists()) {
            return@withContext ShellResult(
                ShellResult.EXIT_ERROR,
                "",
                "Shizuku native binary not found at ${binary.absolutePath}",
            )
        }
        val escapedPath = binary.absolutePath.replace("'", "'\\''")
        val res = execRoot("'$escapedPath'", DEFAULT_COMMAND_TIMEOUT_MS)
        if (res.isSuccess) {
            delay(600L)
            refresh()
        }
        res
    }

    /**
     * UID Shizuku is running as: 2000 (shell, via Wireless Debugging/USB) or 0 (root).
     * Both UID 2000 (com.android.shell) and UID 0 (android) are handled by [ShellContext].
     */
    fun serverUid(): Int? = runCatching { Shizuku.getUid() }.getOrNull()

    fun requestPermission() {
        refresh()
        if (_state.value == ShizukuState.NoPermission) {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        }
    }

    /**
     * Executes a shell command with shell privileges (UID 2000) via `sh -c`.
     * Does not throw on non-zero exit codes; throws [ShizukuException] only if Shizuku fails.
     */
    suspend fun runCommand(
        command: String,
        timeoutMs: Long = DEFAULT_COMMAND_TIMEOUT_MS,
    ): ShellResult = withShell { it.exec(command, timeoutMs) }

    /**
     * Invokes [block] with [IShellService] on the IO dispatcher. Binder errors or remote
     * exceptions from ShellService are wrapped in [ShizukuException].
     */
    suspend fun <T> withShell(block: (IShellService) -> T): T = withContext(Dispatchers.IO) {
        val shell = shellService()
        try {
            block(shell)
        } catch (e: android.os.RemoteException) {
            synchronized(lock) { if (service === shell) service = null }
            throw ShizukuException("Lost the connection to ShellService", e)
        } catch (e: RuntimeException) {
            // Exceptions thrown by ShellService arrive across Binder as RuntimeException (e.g. IllegalStateException).
            throw ShizukuException(e.message ?: "ShellService reported an error", e)
        }
    }

    /** Returns [IShellService], binding if not yet connected. */
    private suspend fun shellService(): IShellService {
        refresh()
        if (_state.value != ShizukuState.Ready) {
            throw ShizukuException("Shizuku is not ready: ${_state.value}")
        }
        val deferred = synchronized(lock) {
            service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
            service = null
            pendingService ?: CompletableDeferred<IShellService>().also {
                pendingService = it
                try {
                    Shizuku.bindUserService(userServiceArgs, connection)
                } catch (e: Exception) {
                    pendingService = null
                    throw ShizukuException("Could not bind ShellService", e)
                }
            }
        }
        return try {
            withTimeout(BIND_TIMEOUT_MS) { deferred.await() }
        } catch (e: TimeoutCancellationException) {
            failPending(ShizukuException("Timed out waiting for ShellService"))
            throw ShizukuException("Timed out waiting for ShellService", e)
        }
    }

    private fun failPending(error: Throwable) {
        synchronized(lock) {
            pendingService?.completeExceptionally(error)
            pendingService = null
        }
    }}
