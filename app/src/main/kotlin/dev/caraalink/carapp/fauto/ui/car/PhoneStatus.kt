package dev.caraalink.carapp.fauto.ui.car

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telephony.PhoneStateListener
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.R

/** The phone's network and battery, as its status bar would show them. */
data class PhoneStatusInfo(
    /** Mobile signal, 0 to 4 bars; null without a SIM or service. */
    val signal: Int?,
    /** The phone's internet goes through Wi-Fi (not the car's own network, which has none). */
    val wifi: Boolean,
    /** Battery percent; null when the battery broadcast has no usable level/scale. */
    val battery: Int?,
    val charging: Boolean,
)

/**
 * Process-wide phone status source. One app-context receiver/callback set, started by the
 * foreground service and the launcher activities while a status cluster can be on screen.
 */
object PhoneStatusMonitor {
    private val _status = mutableStateOf<PhoneStatusInfo?>(null)
    val status: State<PhoneStatusInfo?> get() = _status

    private val mainHandler = Handler(Looper.getMainLooper())

    private var owners = 0
    private var appContext: Context? = null
    private var batteryReceiver: BroadcastReceiver? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var telephonyCallback: Any? = null
    private var legacySignalListener: PhoneStateListener? = null
    private var telephonyManager: TelephonyManager? = null
    private var connectivityManager: ConnectivityManager? = null

    private val watchdog = object : Runnable {
        override fun run() {
            refresh()
            mainHandler.postDelayed(this, 60_000L)
        }
    }

    @Synchronized
    fun start(context: Context) {
        // Balanced per owner (service + launcher + preview): only the first start registers,
        // only the last stop unregisters.
        owners += 1
        if (owners > 1) return
        val app = context.applicationContext
        appContext = app

        val cm = app.getSystemService(ConnectivityManager::class.java)
        connectivityManager = cm
        val tm = app.getSystemService(TelephonyManager::class.java)
        telephonyManager = tm

        val (battery, charging) = readBattery(app)
        writeStatus(PhoneStatusInfo(readSignal(tm), readWifi(cm), battery, charging))

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val (level, chargingNow) = parseBattery(intent)
                mutate { current ->
                    current?.copy(battery = level, charging = chargingNow)
                        ?: PhoneStatusInfo(null, false, level, chargingNow)
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(receiver, filter)
            }
        }.onSuccess { batteryReceiver = receiver }

        if (cm != null) {
            val callback = object : ConnectivityManager.NetworkCallback() {
                private fun refreshWifi(caps: NetworkCapabilities? = null) {
                    val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ?: readWifi(cm)
                    mutate { current ->
                        current?.copy(wifi = wifi) ?: PhoneStatusInfo(null, wifi, null, false)
                    }
                }

                override fun onAvailable(network: Network) = refreshWifi()
                override fun onLost(network: Network) = refreshWifi()
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refreshWifi(caps)
            }
            runCatching { cm.registerDefaultNetworkCallback(callback) }.onSuccess { networkCallback = callback }
        }

        if (tm != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val callback = ModernSignalCallback { level -> publishSignal(tm, level) }
                    tm.registerTelephonyCallback(app.mainExecutor, callback)
                    telephonyCallback = callback
                } else {
                    @Suppress("DEPRECATION")
                    val listener = object : PhoneStateListener() {
                        @Deprecated("Deprecated in Java")
                        override fun onSignalStrengthsChanged(signalStrength: SignalStrength?) {
                            publishSignal(tm, signalStrength?.level)
                        }
                    }
                    @Suppress("DEPRECATION")
                    tm.listen(listener, PhoneStateListener.LISTEN_SIGNAL_STRENGTHS)
                    legacySignalListener = listener
                }
            }
        }

        mainHandler.removeCallbacks(watchdog)
        mainHandler.postDelayed(watchdog, 60_000L)
    }

    @Synchronized
    fun stop() {
        if (owners == 0) return
        owners -= 1
        if (owners > 0) return
        mainHandler.removeCallbacks(watchdog)
        val app = appContext
        appContext = null

        batteryReceiver?.let { r -> app?.let { runCatching { it.unregisterReceiver(r) } } }
        batteryReceiver = null

        connectivityManager?.let { cm ->
            networkCallback?.let { cb -> runCatching { cm.unregisterNetworkCallback(cb) } }
        }
        connectivityManager = null
        networkCallback = null

        telephonyManager?.let { tm ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (telephonyCallback as? TelephonyCallback)?.let { cb ->
                    runCatching { tm.unregisterTelephonyCallback(cb) }
                }
            } else {
                @Suppress("DEPRECATION")
                legacySignalListener?.let { l ->
                    runCatching { tm.listen(l, PhoneStateListener.LISTEN_NONE) }
                }
            }
        }
        telephonyManager = null
        telephonyCallback = null
        legacySignalListener = null
    }

    private fun refresh() {
        val app = appContext ?: return
        val (battery, charging) = readBattery(app)
        val wifi = readWifi(connectivityManager ?: app.getSystemService(ConnectivityManager::class.java))
        val signal = readSignal(telephonyManager)
        writeStatus(PhoneStatusInfo(signal, wifi, battery, charging))
    }

    private fun publishSignal(tm: TelephonyManager, level: Int?) {
        val signal = runCatching {
            if (tm.simState == TelephonyManager.SIM_STATE_READY) level?.coerceIn(0, 4) else null
        }.getOrNull()
        mutate { current -> current?.copy(signal = signal) ?: PhoneStatusInfo(signal, false, null, false) }
    }

    private fun writeStatus(info: PhoneStatusInfo) {
        if (Looper.myLooper() == Looper.getMainLooper()) _status.value = info
        else mainHandler.post { _status.value = info }
    }

    private fun mutate(transform: (PhoneStatusInfo?) -> PhoneStatusInfo) {
        val apply = { _status.value = transform(_status.value) }
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else mainHandler.post(apply)
    }

    private fun readBattery(context: Context): Pair<Int?, Boolean> {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        return parseBattery(intent)
    }

    private fun parseBattery(intent: Intent?): Pair<Int?, Boolean> {
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val plugged = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val battery = if (level < 0 || scale <= 0) null else (level * 100 / scale).coerceIn(0, 100)
        val charging = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> true
            BatteryManager.BATTERY_STATUS_FULL,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING,
            BatteryManager.BATTERY_STATUS_DISCHARGING -> false
            else -> plugged
        }
        return battery to charging
    }

    private fun readWifi(cm: ConnectivityManager?): Boolean {
        if (cm == null) return false
        return runCatching {
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }.getOrDefault(false)
    }

    private fun readSignal(tm: TelephonyManager?): Int? {
        if (tm == null) return null
        return runCatching {
            if (tm.simState != TelephonyManager.SIM_STATE_READY) null
            else tm.signalStrength?.level?.coerceIn(0, 4)
        }.getOrNull()
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private class ModernSignalCallback(
    private val onLevel: (Int?) -> Unit,
) : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
    override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
        onLevel(signalStrength.level)
    }
}

/** Palette for a status cluster: foreground ink, muted ink, low-battery ink and badge halo. */
data class StatusColors(
    val fg: Color,
    val muted: Color,
    val low: Color,
    val halo: Color,
)

enum class StatusLayout { Bar, Stacked, BatteryOnly }

/**
 * Phone Wi-Fi/signal/battery cluster, drawn as line glyphs that follow the Arcticons stroke
 * family. [signalOnly] keeps the signal bars but drops the Wi-Fi glyph (CarPlay dock).
 */
@Composable
fun PhoneStatusCluster(
    colors: StatusColors,
    layout: StatusLayout = StatusLayout.Bar,
    showNetwork: Boolean = true,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    signalOnly: Boolean = false,
) {
    val info = PhoneStatusMonitor.status.value ?: PhoneStatusInfo(null, false, null, false)
    val battery = info.battery
    val low = battery != null && battery <= 15 && !info.charging
    val ink = when {
        battery == null -> colors.muted
        low -> colors.low
        else -> colors.fg
    }
    val showSignal = layout != StatusLayout.BatteryOnly && (showNetwork || signalOnly)
    val showWifi = layout != StatusLayout.BatteryOnly && showNetwork && !signalOnly && info.wifi

    val signalText = if (info.signal != null) stringResource(R.string.phone_status_signal, info.signal) else stringResource(R.string.phone_status_no_signal)
    val wifiText = stringResource(R.string.phone_status_wifi)
    val batteryText = when {
        battery == null -> stringResource(R.string.phone_status_battery_unknown)
        info.charging -> stringResource(R.string.phone_status_battery_charging, battery)
        low -> stringResource(R.string.phone_status_battery_low, battery)
        else -> stringResource(R.string.phone_status_battery, battery)
    }
    val description = listOfNotNull(
        signalText.takeIf { showSignal },
        wifiText.takeIf { showWifi },
        batteryText,
    ).joinToString(", ")
    val root = modifier.clearAndSetSemantics { contentDescription = description }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        when (layout) {
            StatusLayout.Bar -> Row(root.height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                var hasIcon = false
                if (showWifi) {
                    WifiGlyph(colors.fg, Modifier.size(20.dp))
                    hasIcon = true
                }
                if (showSignal) {
                    if (hasIcon) Spacer(Modifier.width(8.dp))
                    SignalGlyph(info.signal, colors.fg, Modifier.size(20.dp))
                    hasIcon = true
                }
                if (hasIcon) Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
                BatteryGlyph(battery, info.charging, colors, compact)
                Spacer(Modifier.width(4.dp))
                PercentLabel(battery, ink, if (compact) 14.sp else 15.sp, if (compact) 36.dp else 40.dp)
            }
            StatusLayout.Stacked -> Column(
                root,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (showSignal) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showWifi) {
                            WifiGlyph(colors.fg, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        SignalGlyph(info.signal, colors.fg, Modifier.size(18.dp))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BatteryGlyph(battery, info.charging, colors, compact = true)
                    Spacer(Modifier.width(4.dp))
                    PercentLabel(battery, ink, 13.sp, 36.dp)
                }
            }
            StatusLayout.BatteryOnly -> Row(root.heightIn(min = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                BatteryGlyph(battery, info.charging, colors, compact = true)
                Spacer(Modifier.width(4.dp))
                PercentLabel(battery, ink, 14.sp, 36.dp)
            }
        }
    }
}

// ---------------------------------------------------------------- glyphs

/** Wi-Fi arcs on a 24-unit box, drawn at 20 dp with the Arcticons line weight. */
@Composable
private fun WifiGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val u = size.width / 24f
        scale(u, u, pivot = Offset.Zero) {
            val stroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val cx = 12f
            val cy = 19.2f
            for (r in floatArrayOf(4.6f, 9.0f, 13.4f)) {
                val arc = Path().apply {
                    arcTo(Rect(cx - r, cy - r, cx + r, cy + r), startAngleDegrees = 218f, sweepAngleDegrees = 104f, forceMoveTo = true)
                }
                drawPath(arc, color, style = stroke)
            }
            drawCircle(color, radius = 1.35f, center = Offset(cx, cy))
        }
    }
}

/** Four rounded signal bars on a 24-unit box. */
@Composable
private fun SignalGlyph(level: Int?, fg: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val u = size.width / 24f
        scale(u, u, pivot = Offset.Zero) {
            val barW = 3.2f
            val gap = 2.6f
            val heights = floatArrayOf(6f, 10f, 14f, 18.6f)
            val startX = (24f - (barW * 4 + gap * 3)) / 2f
            val bottom = 21f
            val bars = level?.coerceIn(0, 4) ?: 0
            for (i in 0 until 4) {
                val active = i < bars
                val color = if (active) fg else fg.copy(alpha = fg.alpha * 0.22f)
                val h = heights[i]
                drawRoundRect(
                    color = color,
                    topLeft = Offset(startX + i * (barW + gap), bottom - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
        }
    }
}

/** Battery glyph plus the optional charging badge layer (logical 26×15 battery / 28×17 with badge). */
@Composable
private fun BatteryGlyph(percent: Int?, charging: Boolean, colors: StatusColors, compact: Boolean) {
    val low = percent != null && percent <= 15 && !charging
    val outline = if (percent == null) colors.muted else if (low) colors.low else colors.fg
    val fill = if (percent == null) null else if (low) colors.low else colors.fg
    if (charging) {
        // Content bounds before padding: x 0..29.2, y -3.7..17 (halo r7.7 at 21.5,4). Translate
        // by (0.4, 3.8) inside a 30×21.5 logical canvas so halo, badge and bolt are fully inside.
        Canvas(Modifier.size(if (compact) 28.dp else 30.dp, if (compact) 20.dp else 21.5.dp)) {
            val sx = size.width / 30f
            val sy = size.height / 21.5f
            scale(sx, sy, pivot = Offset.Zero) {
                withTransform({ translate(left = 0.4f, top = 3.8f) }) {
                    withTransform({ translate(left = 0f, top = 2f) }) {
                        drawBattery(percent, outline, fill)
                    }
                    drawCircle(colors.halo, radius = 7.7f, center = Offset(21.5f, 4.0f))
                    drawCircle(colors.fg, radius = 5.7f, center = Offset(21.5f, 4.0f))
                    drawPath(boltPath(), colors.halo)
                }
            }
        }
    } else {
        Canvas(Modifier.size(if (compact) 24.dp else 26.dp, if (compact) 14.dp else 15.dp)) {
            val sx = size.width / 26f
            val sy = size.height / 15f
            scale(sx, sy, pivot = Offset.Zero) {
                drawBattery(percent, outline, fill)
            }
        }
    }
}

private fun DrawScope.drawBattery(percent: Int?, outline: Color, fill: Color?) {
    drawRoundRect(
        color = outline,
        topLeft = Offset(0.9f, 0.9f),
        size = Size(20.6f, 13.2f),
        cornerRadius = CornerRadius(3.4f, 3.4f),
        style = Stroke(width = 1.8f),
    )
    drawRoundRect(
        color = outline,
        topLeft = Offset(22.6f, 5.2f),
        size = Size(2.5f, 4.6f),
        cornerRadius = CornerRadius(1.25f, 1.25f),
    )
    if (percent != null && fill != null && percent > 0) {
        val fillW = (15f * percent.coerceIn(0, 100) / 100f).coerceIn(3f, 15f)
        drawRoundRect(
            color = fill,
            topLeft = Offset(3.7f, 3.7f),
            size = Size(fillW, 7.6f),
            cornerRadius = CornerRadius(1.7f, 1.7f),
        )
    }
}

/** Lightning bolt in the badge layer's coordinate space (24-box bolt centered at the badge, scaled 0.5). */
private fun boltPath(): Path {
    val cx = 21.5f
    val cy = 4.0f
    val s = 0.5f
    fun px(x: Float) = cx + (x - 12f) * s
    fun py(y: Float) = cy + (y - 12f) * s
    return Path().apply {
        moveTo(px(11f), py(21f))
        lineTo(px(10f), py(21f))
        lineTo(px(11f), py(14f))
        lineTo(px(7.5f), py(14f))
        lineTo(px(13f), py(3f))
        lineTo(px(14f), py(3f))
        lineTo(px(13f), py(10f))
        lineTo(px(16.5f), py(10f))
        close()
    }
}

@Composable
private fun PercentLabel(percent: Int?, color: Color, fontSize: TextUnit, minWidth: Dp) {
    val text = if (percent != null) "$percent%" else "—"
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge.copy(
            fontSize = fontSize,
            lineHeight = fontSize * 1.2f,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum",
        ),
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.widthIn(min = minWidth),
    )
}
