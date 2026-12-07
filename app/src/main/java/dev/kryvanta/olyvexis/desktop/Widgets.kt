package dev.kryvanta.olyvexis.desktop

import androidx.compose.runtime.getValue
import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.provider.CalendarContract
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.kryvanta.olyvexis.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Desktop widgets, as in iDesk: each can be shown or hidden in Desktop Settings > Widgets. */
enum class WidgetKind(val title: Int, val defaultOn: Boolean) {
    Clock(R.string.widget_clock, true),
    Month(R.string.widget_month, true),
    Weather(R.string.widget_weather, false),
    Events(R.string.widget_events, false),
    Focus(R.string.desk_widget_focus, false),
    Notes(R.string.widget_notes, false),
}

/**
 * Data behind the widgets. Weather: the phone's last known location (coarse) and Open-Meteo, at most every 20
 * minutes; nothing but the rounded coordinates is sent. Events: the phone's calendars, the next 7 days.
 * (iDesk also has a Reminders widget; Android has no shared reminders store, so Notes covers to-dos.)
 */
object WidgetStore {
    private const val PREFS = "widgets"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    data class Weather(val place: String, val temp: Double, val code: Int, val high: Double, val low: Double)
    data class Event(val title: String, val start: Long, val allDay: Boolean, val color: Int)

    private val _enabled = MutableStateFlow(WidgetKind.entries.filter { it.defaultOn }.toSet())
    val enabled = _enabled.asStateFlow()
    private val _weather = MutableStateFlow<Weather?>(null)
    val weather = _weather.asStateFlow()
    private val _weatherNote = MutableStateFlow<Int?>(null)
    val weatherNote = _weatherNote.asStateFlow()
    private val _events = MutableStateFlow<List<Event>>(emptyList())
    val events = _events.asStateFlow()
    private val _eventsNote = MutableStateFlow<Int?>(null)
    val eventsNote = _eventsNote.asStateFlow()
    private val _notes = MutableStateFlow("")
    val notes = _notes.asStateFlow()
    private var lastWeather = 0L
    private var loaded = false

    /** Asks for a runtime permission on the desktop's display; set by DesktopActivity. */
    @Volatile var permissionRequester: ((String) -> Unit)? = null

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        p.getString("enabled", null)?.let { raw ->
            _enabled.value = raw.split(',').mapNotNull { n -> WidgetKind.entries.firstOrNull { it.name == n } }.toSet()
        }
        _notes.value = p.getString("notes", "") ?: ""
    }

    fun isOn(kind: WidgetKind) = kind in _enabled.value

    fun toggle(context: Context, kind: WidgetKind) {
        val next = if (isOn(kind)) _enabled.value - kind else _enabled.value + kind
        _enabled.value = next
        prefs(context).edit().putString("enabled", next.joinToString(",") { it.name }).apply()
        if (kind in next) refresh(context, force = true)
    }

    fun setNotes(context: Context, text: String) {
        _notes.value = text
        prefs(context).edit().putString("notes", text).apply()
    }

    fun refresh(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        if (isOn(WidgetKind.Weather)) loadWeather(app, force)
        if (isOn(WidgetKind.Events)) loadEvents(app)
    }

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun loadWeather(context: Context, force: Boolean) {
        if (!force && _weather.value != null && System.currentTimeMillis() - lastWeather < 20 * 60_000L) return
        if (!granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            _weatherNote.value = R.string.widget_weather_permission
            permissionRequester?.invoke(Manifest.permission.ACCESS_COARSE_LOCATION)
            return
        }
        scope.launch {
            val lm = context.getSystemService(LocationManager::class.java)
            val location: Location? = lm?.getProviders(true)
                ?.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                ?.maxByOrNull { it.time }
            if (location == null) {
                if (_weather.value == null) _weatherNote.value = R.string.widget_location_unavailable
                return@launch
            }
            val lat = "%.3f".format(Locale.US, location.latitude)
            val lon = "%.3f".format(Locale.US, location.longitude)
            val parsed = runCatching {
                val url = URL(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1",
                )
                val conn = (url.openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 15_000 }
                val json = try {
                    JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                } finally {
                    conn.disconnect()
                }
                val current = json.getJSONObject("current")
                val daily = json.getJSONObject("daily")
                listOf(
                    current.getDouble("temperature_2m"),
                    current.getInt("weather_code").toDouble(),
                    daily.getJSONArray("temperature_2m_max").getDouble(0),
                    daily.getJSONArray("temperature_2m_min").getDouble(0),
                )
            }.getOrNull()
            if (parsed == null) {
                if (_weather.value == null) _weatherNote.value = R.string.widget_weather_unavailable
                return@launch
            }
            @Suppress("DEPRECATION")
            val place = runCatching {
                Geocoder(context).getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()
                    ?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
            }.getOrNull().orEmpty()
            _weather.value = Weather(place, parsed[0], parsed[1].toInt(), parsed[2], parsed[3])
            _weatherNote.value = null
            lastWeather = System.currentTimeMillis()
        }
    }

    private fun loadEvents(context: Context) {
        if (!granted(context, Manifest.permission.READ_CALENDAR)) {
            _eventsNote.value = R.string.widget_events_permission
            permissionRequester?.invoke(Manifest.permission.READ_CALENDAR)
            return
        }
        scope.launch {
            val now = System.currentTimeMillis()
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, now)
                ContentUris.appendId(it, now + 7 * 24 * 3600_000L)
            }.build()
            val list = mutableListOf<Event>()
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(
                        CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                        CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.DISPLAY_COLOR,
                    ),
                    null, null, "${CalendarContract.Instances.BEGIN} ASC",
                )?.use { c ->
                    while (c.moveToNext() && list.size < 4) {
                        list += Event(c.getString(0) ?: "", c.getLong(1), c.getInt(2) == 1, c.getInt(3))
                    }
                }
            }
            _events.value = list
            _eventsNote.value = if (list.isEmpty()) R.string.widget_events_none else null
        }
    }

    fun weatherSymbol(code: Int): String = when (code) {
        0 -> "☀️"
        1, 2 -> "⛅"
        3 -> "☁️"
        45, 48 -> "🌫️"
        in 51..57 -> "🌦️"
        in 61..67, in 80..82 -> "🌧️"
        in 71..77, 85, 86 -> "🌨️"
        in 95..99 -> "⛈️"
        else -> "☁️"
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

private val CardBg = Color(0xC71C1C1E)
private val CardBorder = Color(0x24FFFFFF)
private val Dim = Color(0x99EBEBF5)

@Composable
internal fun WidgetCard(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardBg)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}

@Composable
internal fun WeatherWidget() {
    val context = LocalContext.current
    val weather by WidgetStore.weather.collectAsState()
    val note by WidgetStore.weatherNote.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            WidgetStore.refresh(context)
            delay(20 * 60_000L)
        }
    }
    WidgetCard {
        Text(stringResource(R.string.widget_weather), color = Dim, fontSize = 11.sp)
        val w = weather
        if (w == null) {
            Text(note?.let { stringResource(it) } ?: "…", color = Color.White, fontSize = 13.sp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(WidgetStore.weatherSymbol(w.code), fontSize = 28.sp)
                Spacer(Modifier.width(10.dp))
                Text("${w.temp.toInt()}°", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                listOfNotNull(w.place.takeIf { it.isNotBlank() }, "↑${w.high.toInt()}° ↓${w.low.toInt()}°").joinToString(" · "),
                color = Dim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun EventsWidget() {
    val context = LocalContext.current
    val events by WidgetStore.events.collectAsState()
    val note by WidgetStore.eventsNote.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            WidgetStore.refresh(context)
            delay(5 * 60_000L)
        }
    }
    val day = remember { SimpleDateFormat("EEE dd/MM", Locale.getDefault()) }
    val time = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    WidgetCard {
        Text(stringResource(R.string.widget_events), color = Dim, fontSize = 11.sp)
        if (events.isEmpty()) {
            Text(note?.let { stringResource(it) } ?: "...", color = Color.White, fontSize = 13.sp)
        }
        events.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(
                    Modifier
                        .width(3.dp)
                        .height(26.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (e.color != 0) Color(e.color or 0xFF000000.toInt()) else Color(0xFF0A84FF)),
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(e.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        day.format(Date(e.start)) + if (e.allDay) "" else " · " + time.format(Date(e.start)),
                        color = Dim,
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

@Composable
internal fun NotesWidget() {
    val context = LocalContext.current
    val text by WidgetStore.notes.collectAsState()
    WidgetCard {
        Text(stringResource(R.string.widget_notes), color = Dim, fontSize = 11.sp)
        BasicTextField(
            value = text,
            onValueChange = { WidgetStore.setNotes(context, it) },
            textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
            cursorBrush = SolidColor(Color(0xFF0A84FF)),
            modifier = Modifier.fillMaxWidth().height(110.dp).desktopTextInput(),
        )
    }
}

/** Desktop Settings > Widgets: one switch per widget. */
@Composable
internal fun WidgetToggles(accent: Color) {
    val context = LocalContext.current
    val enabled by WidgetStore.enabled.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        WidgetKind.entries.forEach { kind ->
            val on = kind in enabled
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { WidgetStore.toggle(context, kind) }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(kind.title), color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(
                    if (on) "●" else "○",
                    color = if (on) accent else Color(0x66FFFFFF),
                    fontSize = 14.sp,
                )
            }
        }
    }
}
