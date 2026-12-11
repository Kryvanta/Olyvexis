package dev.kryvanta.olyvexis.desktop

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

/** App list, icon cache, and pinned apps for the desktop. */
class AppRepository(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun launchableApps(): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .mapNotNull { info ->
                val pkg = info.activityInfo.packageName
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm).toString()
                if (isHiddenSystemApp(pkg, label)) return@mapNotNull null
                LaunchableApp(
                    label = label,
                    component = ComponentName(pkg, info.activityInfo.name),
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    /** Observe package install/remove/update events so the app drawer refreshes automatically. */
    fun observeLaunchableApps(): Flow<List<LaunchableApp>> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                launch(Dispatchers.IO) { trySend(launchableApps()) }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        trySend(launchableApps())
        context.applicationContext.registerReceiver(receiver, filter)
        awaitClose {
            runCatching { context.applicationContext.unregisterReceiver(receiver) }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Pinned app package names (stored in SharedPreferences; defaults to common apps on first run).
     */
    fun pinnedApps(all: List<LaunchableApp>): List<LaunchableApp> {
        if (all.isEmpty()) return emptyList()
        val byPackage = all.groupBy { it.component.packageName }
        val saved = savedPinnedPackages()
        if (saved != null) {
            return saved.mapNotNull { pkg -> byPackage[pkg]?.firstOrNull() }
        }
        val defaults = PINNED_CANDIDATES.mapNotNull { group -> group.firstNotNullOfOrNull { byPackage[it]?.first() } }
        if (defaults.isNotEmpty()) savePinnedPackages(defaults.map { it.component.packageName })
        return defaults
    }

    fun isPinned(packageName: String): Boolean =
        savedPinnedPackages()?.contains(packageName) == true

    fun togglePin(packageName: String, all: List<LaunchableApp>): List<LaunchableApp> {
        val current = (savedPinnedPackages() ?: pinnedApps(all).map { it.component.packageName }).toMutableList()
        if (packageName in current) current.remove(packageName) else current.add(packageName)
        savePinnedPackages(current)
        return pinnedApps(all)
    }

    /** Desktop icons, kept apart from the taskbar pins so unpinning one does not remove the other. */
    fun desktopApps(all: List<LaunchableApp>): List<LaunchableApp> {
        if (all.isEmpty()) return emptyList()
        val byPackage = all.groupBy { it.component.packageName }
        return desktopPackages(all).mapNotNull { pkg -> byPackage[pkg]?.firstOrNull() }
    }

    fun isOnDesktop(packageName: String, all: List<LaunchableApp>): Boolean = packageName in desktopPackages(all)

    fun toggleDesktop(packageName: String, all: List<LaunchableApp>) {
        val current = desktopPackages(all).toMutableList()
        if (!current.remove(packageName)) current.add(packageName)
        prefs.edit().putString(KEY_DESKTOP, current.joinToString("|")).apply()
    }

    // Before desktop icons had their own list they mirrored the taskbar pins; start from those.
    private fun desktopPackages(all: List<LaunchableApp>): List<String> =
        prefs.getString(KEY_DESKTOP, null)?.split('|')?.filter { it.isNotBlank() }
            ?: pinnedApps(all).map { it.component.packageName }

    private fun savedPinnedPackages(): List<String>? {
        val raw = prefs.getString(KEY_PINNED, null) ?: return null
        return raw.split('|').filter { it.isNotBlank() }
    }

    private fun savePinnedPackages(packages: List<String>) {
        prefs.edit().putString(KEY_PINNED, packages.joinToString("|")).apply()
    }

    private companion object {
        const val PREFS = "desktop_pins"
        const val KEY_PINNED = "pinned_packages"
        const val KEY_DESKTOP = "desktop_packages"

        val HIDDEN_PACKAGES = setOf(
            // SIM Toolkit & carrier utilities
            "com.android.stk", "com.android.stk2", "com.mediatek.stkselection", "com.qti.stk",
            "com.sec.android.app.simsettingmgr", "com.android.carrierdefaultapp", "com.google.android.carrier",
            "com.android.cellbroadcastreceiver", "com.google.android.cellbroadcastreceiver",
            // Android system test / debug / factory / home launcher entries
            "org.chromium.webview_shell", "com.android.quicksearchbox", "com.android.traceur",
            "com.android.development", "com.android.devtools", "com.android.sdksetup", "com.android.provision",
            "com.android.bips", "com.android.printspooler", "com.android.wallpaperpicker",
            "com.android.wallpapercropper", "com.android.wallpaper.livepicker", "com.android.htmlviewer",
            "com.android.shell", "com.android.systemui",
            "com.qualcomm.qti.qmmi", "com.mediatek.engineermode", "com.miui.cit", "com.miui.bugreport",
            "com.huawei.mmitest", "com.hihonor.mmitest", "com.sec.android.app.servicemodeapp",
            "com.android.launcher", "com.android.launcher3", "com.google.android.apps.nexuslauncher",
            "com.sec.android.app.launcher", "com.miui.home", "com.hihonor.android.launcher",
            "com.huawei.android.launcher", "com.oppo.launcher", "com.oneplus.launcher",
        )

        val HIDDEN_LABELS = setOf(
            "sim toolkit", "stk", "bo cong cu sim", "cong cu sim", "dich vu sim",
            "webview browser tester", "traceur", "dev tools",
        )

        fun isHiddenSystemApp(pkg: String, label: String): Boolean {
            val p = pkg.lowercase()
            if (p in HIDDEN_PACKAGES || p.endsWith(".stk") || p.endsWith(".stk2") || p.contains(".stk.")) return true
            val normalized = foldAccents(label.trim())
            return normalized in HIDDEN_LABELS
        }

        val PINNED_CANDIDATES = listOf(
            // Files
            listOf("com.sec.android.app.myfiles", "com.hihonor.filemanager", "com.huawei.filemanager",
                "com.mi.android.globalFileexplorer", "com.android.fileexplorer", "com.coloros.filemanager",
                "com.google.android.apps.nbu.files", "com.google.android.documentsui"),
            // Browser
            listOf("com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox", "com.microsoft.emmx"),
            // Photos
            listOf("com.sec.android.gallery3d", "com.hihonor.photos", "com.huawei.photos", "com.miui.gallery",
                "com.coloros.gallery3d", "com.google.android.apps.photos", "com.android.gallery3d"),
            // Settings
            listOf("com.android.settings"),
            // Camera / Clock
            listOf("com.android.camera2", "com.google.android.GoogleCamera", "com.sec.android.app.camera",
                "com.android.deskclock", "com.google.android.deskclock"),
        )
    }
}

/** ImageBitmap app icon cache for Compose. */
object AppIcons {
    private val cache = LruCache<String, ImageBitmap>(256)

    /** Call on a background thread: loading icons from PackageManager can be slow. */
    fun load(context: Context, app: LaunchableApp, sizePx: Int = 96): ImageBitmap? {
        val key = app.component.flattenToString()
        cache.get(key)?.let { return it }
        return runCatching {
            context.packageManager.getActivityIcon(app.component).toBitmap(sizePx, sizePx).asImageBitmap()
        }.getOrNull()?.also { cache.put(key, it) }
    }

    fun cached(app: LaunchableApp): ImageBitmap? = cache.get(app.component.flattenToString())
}

@androidx.compose.runtime.Composable
fun rememberAppIcon(app: LaunchableApp): ImageBitmap? {
    val context = androidx.compose.ui.platform.LocalContext.current
    val key = app.component.flattenToString()
    val state = androidx.compose.runtime.remember(key) {
        androidx.compose.runtime.mutableStateOf(AppIcons.cached(app))
    }
    androidx.compose.runtime.LaunchedEffect(key) {
        if (state.value == null) {
            state.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                AppIcons.load(context, app)
            }
        }
    }
    return state.value
}
