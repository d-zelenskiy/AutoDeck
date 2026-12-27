package dev.caraalink.carapp

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.navigation.model.Trip

/**
 * Car-side environment for the minimal standalone Car App host. It deliberately has no
 * dependency on the Android Auto session: the car display is ours and hosted apps draw into it.
 */
class CarAppsRuntime(
    override val context: Context,
    override val screenWidthDp: Int,
    override val screenHeightDp: Int,
    override val densityDpi: Int,
    override val driving: Boolean = false,
    override val night: Boolean = false,
) : HostEnvironment, CarAppUiHost {
    override val icons = IconLoader(context, this)
    private val main = Handler(Looper.getMainLooper())
    /** Every started app stays bound while Car Apps is on screen, so switching back is instant. */
    private val connections = LinkedHashMap<String, CarAppConnection>()
    private val visible = mutableListOf<CarAppConnection>()
    /** Called when a hosted app calls finishCarApp(). */
    var onAppFinished: ((CarAppConnection) -> Unit)? = null
    /** Car HOME key: set by the Compose shell. */
    var onHomeKey: (() -> Boolean)? = null

    override fun contentLimit(type: Int): Int = when (type) {
        ConstraintManager.CONTENT_LIMIT_TYPE_LIST -> if (driving) 6 else 100
        ConstraintManager.CONTENT_LIMIT_TYPE_GRID -> if (driving) 6 else 100
        ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST -> 6
        ConstraintManager.CONTENT_LIMIT_TYPE_ROUTE_LIST -> 3
        ConstraintManager.CONTENT_LIMIT_TYPE_PANE -> 4
        else -> 6
    }

    override fun toast(app: CarAppConnection, text: CharSequence, long: Boolean) {
        main.post { Toast.makeText(context, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show() }
    }

    override fun startCarApp(from: CarAppConnection, intent: Intent) {
        // Alpha: only a sanitized tel: dial intent is forwarded; hosted apps must not be able to
        // start arbitrary activities/components from the host identity.
        val data = intent.data
        val isDial = (intent.action == Intent.ACTION_DIAL || intent.action == Intent.ACTION_CALL) &&
            data != null && data.scheme == "tel"
        if (!isDial) {
            notice(context.getString(dev.caraalink.R.string.carapp_error_start, from.info.label), "")
            return
        }
        val safe = Intent(Intent.ACTION_DIAL, data)
        main.post {
            runCatching { context.startActivity(safe.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure {
                    Toast.makeText(
                        context,
                        context.getString(dev.caraalink.R.string.carapp_error_start, from.info.label),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
        }
    }

    override fun finish(app: CarAppConnection) {
        main.post { onAppFinished?.invoke(app) }
    }

    override fun navigationStarted(app: CarAppConnection) = Unit
    override fun navigationEnded(app: CarAppConnection) = Unit
    override fun tripUpdated(app: CarAppConnection, trip: Trip) = Unit

    /** No microphone routing in the alpha host yet. */
    override fun openMicrophone(
        app: CarAppConnection,
        sink: (ByteArray, Int, Int) -> Unit,
        onStopped: () -> Unit,
    ): MicHandle? = null

    override val carLocation: Location?
        get() {
            if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) return null
            val lm = context.getSystemService(LocationManager::class.java) ?: return null
            return runCatching {
                lm.getProviders(true).mapNotNull { provider ->
                    runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
                }.maxByOrNull { it.time }
            }.getOrNull()
        }

    override val carHeading: Float? = null

    /** Returns the persistent connection for [app], creating it on first open. */
    fun connectionFor(app: CarAppInfo): CarAppConnection {
        val key = app.service.flattenToString()
        return connections.getOrPut(key) { CarAppConnection(context, app, this) }
    }

    override fun acquireVisible(conn: CarAppConnection) {
        if (conn !in visible) visible.add(conn)
        conn.setVisible(true)
    }

    override fun releaseVisible(conn: CarAppConnection) {
        conn.setVisible(false)
        visible.remove(conn)
        // Keep the connection bound for instant switching; only releaseAll() tears it down.
    }

    /** Pushes fresh sensor values to subscribed apps (no-op until location updates are wired). */
    fun carSensorsChanged() = main.post { connections.values.toList().forEach { it.carSensorsChanged() } }

    override fun notice(title: String, text: String) {
        main.post { Toast.makeText(context, "$title: $text", Toast.LENGTH_SHORT).show() }
    }

    /** Releases every hosted app (called when the Presentation/Activity goes away). */
    fun releaseAll() {
        val copy = connections.values.toList()
        connections.clear()
        visible.clear()
        copy.forEach { runCatching { it.release() } }
    }
}
