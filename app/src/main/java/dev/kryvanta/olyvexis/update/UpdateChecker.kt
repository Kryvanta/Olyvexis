package dev.kryvanta.olyvexis.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import dev.kryvanta.olyvexis.BuildConfig
import dev.kryvanta.olyvexis.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Looks for a newer Olyvexis on GitHub Releases (Kryvanta/Olyvexis), like iDesk's UpdateChecker: at launch and on
 * return to the app, at most hourly, unless turned off in Settings, and from "Check for updates" there. Nothing is
 * sent but the request itself. Updating downloads the release APK and hands it to Android's installer; releases are
 * signed with the same key, so the app and its settings stay.
 */
object UpdateChecker {
    const val REPO = "Kryvanta/Olyvexis"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val LATEST_PAGE = "https://github.com/$REPO/releases/latest"
    private const val PREFS = "updates"
    private const val KEY_AUTO = "auto"
    private const val KEY_LAST = "last_check"
    private const val KEY_DISMISSED = "dismissed"

    data class Release(val version: String, val page: String, val apk: String?)

    sealed interface Step {
        data class Downloading(val fraction: Float) : Step
        data object Installing : Step
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _available = MutableStateFlow<Release?>(null)
    val available = _available.asStateFlow()
    private val _checking = MutableStateFlow(false)
    val checking = _checking.asStateFlow()
    private val _lastResult = MutableStateFlow<String?>(null)
    val lastResult = _lastResult.asStateFlow()
    private val _step = MutableStateFlow<Step?>(null)
    val step = _step.asStateFlow()
    private val _dismissed = MutableStateFlow<String?>(null)
    /** The phone's banner was closed for this version. */
    val dismissed = _dismissed.asStateFlow()
    private val _automatic = MutableStateFlow(true)
    val automatic = _automatic.asStateFlow()

    val current: String get() = BuildConfig.VERSION_NAME

    fun init(context: Context) {
        val p = prefs(context)
        _automatic.value = p.getBoolean(KEY_AUTO, true)
        _dismissed.value = p.getString(KEY_DISMISSED, null)
    }

    fun setAutomatic(context: Context, on: Boolean) {
        _automatic.value = on
        prefs(context).edit().putBoolean(KEY_AUTO, on).apply()
    }

    fun dismiss(context: Context, version: String) {
        _dismissed.value = version
        prefs(context).edit().putString(KEY_DISMISSED, version).apply()
    }

    /** At launch and whenever Olyvexis comes back to the front: at most once an hour. */
    fun checkIfDue(context: Context) {
        if (!_automatic.value) return
        val last = prefs(context).getLong(KEY_LAST, 0L)
        if (System.currentTimeMillis() - last > 3_600_000L) check(context, userAsked = false)
    }

    fun check(context: Context, userAsked: Boolean) {
        if (_checking.value) return
        _checking.value = true
        val app = context.applicationContext
        scope.launch {
            val release = withContext(Dispatchers.IO) { fromApi() ?: fromRedirect() }
            _checking.value = false
            if (release == null) {
                _lastResult.value = app.getString(R.string.update_unreachable)
                if (userAsked) toast(app, _lastResult.value!!)
                return@launch
            }
            prefs(app).edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
            if (isNewer(release.version, current)) {
                val isNew = _available.value?.version != release.version
                _available.value = release
                _lastResult.value = app.getString(R.string.update_available, release.version)
                if (isNew || userAsked) toast(app, _lastResult.value!!)
            } else {
                _available.value = null
                _lastResult.value = app.getString(R.string.update_latest, current)
                if (userAsked) toast(app, _lastResult.value!!)
            }
        }
    }

    private fun fromApi(): Release? = runCatching {
        val conn = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Olyvexis")
        }
        try {
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.getString("tag_name")
            val assets = json.optJSONArray("assets")
            var apk: String? = null
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").lowercase().endsWith(".apk")) {
                    apk = a.optString("browser_download_url"); break
                }
            }
            Release(tag.removePrefix("v"), json.getString("html_url"), apk)
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /**
     * The API allows 60 requests an hour per address, often shared by a whole mobile network: github.com's own
     * /releases/latest redirects to the newest tag and has no such limit. The APK name follows the release workflow.
     */
    private fun fromRedirect(): Release? = runCatching {
        val conn = (URL(LATEST_PAGE).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "Olyvexis")
        }
        try {
            val location = conn.getHeaderField("Location") ?: return null
            if (!location.contains("/releases/tag/")) return null
            val tag = location.substringAfterLast('/')
            val version = tag.removePrefix("v")
            Release(version, location, "https://github.com/$REPO/releases/download/$tag/Olyvexis-$version.apk")
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /** Downloads the new APK and opens Android's installer for it (no APK in the release: opens the release page). */
    fun download(context: Context) {
        val release = _available.value ?: return
        if (_step.value != null) return
        val app = context.applicationContext
        val apkUrl = release.apk
        if (apkUrl == null) {
            openUrl(app, release.page)
            return
        }
        _step.value = Step.Downloading(0f)
        toast(app, app.getString(R.string.update_downloading_toast, release.version))
        scope.launch {
            val file = File(File(app.cacheDir, "updates").apply { mkdirs() }, "Olyvexis-${release.version}.apk")
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    var url = URL(apkUrl)
                    var conn: HttpURLConnection? = null
                    try {
                        // GitHub redirects release downloads to its CDN.
                        var hops = 0
                        while (true) {
                            conn = (url.openConnection() as HttpURLConnection).apply {
                                connectTimeout = 15_000
                                readTimeout = 30_000
                                instanceFollowRedirects = false
                                setRequestProperty("User-Agent", "Olyvexis")
                            }
                            val code = conn.responseCode
                            if (code in 300..399 && hops++ < 5) {
                                val location = conn.getHeaderField("Location") ?: error("Missing redirect Location")
                                val nextUrl = URL(url, location)
                                require(nextUrl.protocol.equals("https", ignoreCase = true)) {
                                    "Refusing non-HTTPS redirect"
                                }
                                conn.disconnect()
                                conn = null
                                url = nextUrl
                                continue
                            }
                            if (code != 200) error("HTTP $code")
                            break
                        }
                        val activeConn = checkNotNull(conn)
                        val total = activeConn.contentLengthLong
                        activeConn.inputStream.use { input ->
                            file.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                var done = 0L
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    if (total > 0) _step.value = Step.Downloading(done.toFloat() / total)
                                }
                            }
                        }
                    } finally {
                        conn?.disconnect()
                    }
                }.exceptionOrNull()
            }
            if (error != null) {
                _step.value = null
                file.delete()
                toast(app, app.getString(R.string.update_download_failed, error.message ?: error.javaClass.simpleName))
                return@launch
            }
            _step.value = Step.Installing
            install(app, file)
            _step.value = null
        }
    }

    private fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { toast(context, context.getString(R.string.update_install_failed)) }
    }

    /** "0.6.10" is newer than "0.6.9". */
    fun isNewer(a: String, than: String): Boolean {
        val x = a.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val y = than.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }
            val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }

    fun openUrl(context: Context, url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
