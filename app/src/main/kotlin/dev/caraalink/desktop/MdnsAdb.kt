package dev.caraalink.desktop

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper

/**
 * Finds the phone's own wireless-debugging ports through mDNS. Only the port (and a fallback
 * address) is used; callers always try loopback first, so another device advertising the same
 * service on the network cannot be mistaken for this phone.
 */
class MdnsAdb(context: Context) : AutoCloseable {
    data class Endpoint(val host: String?, val port: Int)

    @Volatile var pairing: Endpoint? = null
        private set
    @Volatile var connect: Endpoint? = null
        private set

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val manager = appContext.getSystemService(NsdManager::class.java)
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val queue = ArrayDeque<Pair<ServiceKind, NsdServiceInfo>>()
    private var resolving = false

    private enum class ServiceKind(val type: String) {
        PAIRING("_adb-tls-pairing._tcp"),
        CONNECT("_adb-tls-connect._tcp"),
    }

    fun start() = main.post {
        closeLocked()
        ServiceKind.values().forEach { kind ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String) = Unit
                override fun onDiscoveryStopped(type: String) = Unit
                override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
                override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
                override fun onServiceFound(info: NsdServiceInfo) {
                    main.post {
                        if (listeners.isNotEmpty()) {
                            queue.addLast(kind to info)
                            pump()
                        }
                    }
                }
                override fun onServiceLost(info: NsdServiceInfo) {
                    // A lost service is replaced by a fresh onServiceFound when the port is
                    // advertised again; keep the last port until then, it simply fails to connect.
                }
            }
            try {
                manager.discoverServices(kind.type, NsdManager.PROTOCOL_DNS_SD, listener)
                listeners += listener
            } catch (_: RuntimeException) {
            }
        }
    }

    private fun pump() {
        if (resolving || queue.isEmpty() || listeners.isEmpty()) return
        val (kind, info) = queue.removeFirst()
        resolving = true
        val callback = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                main.post {
                    resolving = false
                    pump()
                }
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                main.post {
                    resolving = false
                    val port = serviceInfo.port
                    if (port in 1..65535) {
                        val host = serviceInfo.host?.hostAddress
                        val endpoint = Endpoint(host, port)
                        when (kind) {
                            ServiceKind.PAIRING -> pairing = endpoint
                            ServiceKind.CONNECT -> connect = endpoint
                        }
                    }
                    pump()
                }
            }
        }
        try {
            manager.resolveService(info, callback)
        } catch (_: RuntimeException) {
            resolving = false
            main.post { pump() }
        }
    }

    private fun closeLocked() {
        listeners.toList().forEach { runCatching { manager.stopServiceDiscovery(it) } }
        listeners.clear()
        queue.clear()
        resolving = false
    }

    override fun close() {
        main.post {
            closeLocked()
            pairing = null
            connect = null
        }
    }
}
