package com.huabi.lens.companion

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.ArrayDeque

/**
 * Quick local-network pairing for Companion web, using Android's built-in
 * network service discovery (mDNS/DNS-SD, no extra dependency).
 *
 * While the server runs, the host advertises `_huabi-lens._tcp.` with its port
 * and the per-start token in the TXT record. The other device lists advertised
 * hosts in Settings -> Companion web and opens one tap, so either phone or
 * tablet can play host (processing) while the other is the companion page.
 *
 * The token already travels in every local HTTP URL, so advertising it on the
 * same local network does not broaden who can reach the page.
 */
object CompanionNsd {

    private const val TAG = "CompanionNsd"
    const val SERVICE_TYPE = "_huabi-lens._tcp."

    /** One discovered host, ready to open in a browser. */
    data class FoundDevice(
        val serviceName: String,
        val displayName: String,
        val url: String,
    )

    interface DiscoveryListener {
        fun onDevicesChanged(devices: List<FoundDevice>)
        fun onError(message: String?)
    }

    private val main = Handler(Looper.getMainLooper())
    private var nsd: NsdManager? = null

    private var registerListener: NsdManager.RegistrationListener? = null
    private var ourServiceName: String? = null

    private var discovery: NsdManager.DiscoveryListener? = null
    private var client: DiscoveryListener? = null
    private var generation = 0
    private val devices = LinkedHashMap<String, FoundDevice>()
    private val pendingResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private fun manager(context: Context): NsdManager? {
        nsd?.let { return it }
        val m = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
        nsd = m
        return m
    }

    // ── Host side: advertise while the server runs ──────────────────────

    fun startAdvertising(context: Context, port: Int, token: String) {
        val app = context.applicationContext
        main.post {
            if (port <= 0 || token.isBlank()) return@post
            val m = manager(app) ?: return@post
            stopAdvertisingLocked(m)
            val model = (Build.MODEL ?: "").trim().ifBlank { "Android" }.take(32)
            val advertisedName = "Huabi Lens ($model)"
            val info = NsdServiceInfo().apply {
                this.serviceName = advertisedName
                serviceType = SERVICE_TYPE
                setPort(port)
                setAttribute("token", token)
                setAttribute("name", model)
            }
            ourServiceName = advertisedName
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    ourServiceName = serviceInfo.serviceName
                    Log.d(TAG, "Advertising ${serviceInfo.serviceName}")
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "Advertising failed: $errorCode")
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            }
            registerListener = listener
            runCatching { m.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
                .onFailure { Log.w(TAG, "registerService failed: ${it.message}") }
        }
    }

    fun stopAdvertising() {
        main.post {
            val m = nsd ?: return@post
            stopAdvertisingLocked(m)
        }
    }

    private fun stopAdvertisingLocked(m: NsdManager) {
        val listener = registerListener
        registerListener = null
        ourServiceName = null
        if (listener != null) runCatching { m.unregisterService(listener) }
    }

    // ── Companion side: discover hosts on this Wi-Fi ────────────────────

    fun startDiscovery(context: Context, listener: DiscoveryListener) {
        val app = context.applicationContext
        main.post {
            val m = manager(app)
            if (m == null) {
                listener.onError(null)
                return@post
            }
            stopDiscoveryLocked(m)
            val gen = ++generation
            client = listener
            devices.clear()
            pendingResolve.clear()
            resolving = false
            val dl = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    main.post {
                        if (gen != generation) return@post
                        val type = serviceInfo.serviceType
                        if (type != null && type != SERVICE_TYPE) return@post
                        val name = serviceInfo.serviceName ?: return@post
                        if (name == ourServiceName) return@post
                        if (devices.containsKey(name)) return@post
                        if (pendingResolve.any { it.serviceName == name }) return@post
                        pendingResolve.addLast(serviceInfo)
                        resolveNext(m, gen)
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    main.post {
                        if (gen != generation) return@post
                        val name = serviceInfo.serviceName ?: return@post
                        if (devices.remove(name) != null) notifyDevices()
                    }
                }

                override fun onDiscoveryStopped(serviceType: String) {}

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "Discovery start failed: $errorCode")
                    main.post {
                        if (gen != generation) return@post
                        runCatching { m.stopServiceDiscovery(this) }
                        if (discovery === this) discovery = null
                        client?.onError(errorCode.toString())
                    }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "Discovery stop failed: $errorCode")
                }
            }
            discovery = dl
            runCatching { m.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, dl) }
                .onFailure {
                    if (gen == generation) {
                        discovery = null
                        client = null
                        listener.onError(it.message)
                    }
                }
        }
    }

    fun stopDiscovery() {
        main.post {
            val m = nsd ?: return@post
            stopDiscoveryLocked(m)
        }
    }

    private fun stopDiscoveryLocked(m: NsdManager) {
        val listener = discovery
        discovery = null
        generation++
        client = null
        devices.clear()
        pendingResolve.clear()
        resolving = false
        if (listener != null) runCatching { m.stopServiceDiscovery(listener) }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext(m: NsdManager, gen: Int) {
        if (resolving || gen != generation) return
        val next = pendingResolve.pollFirst() ?: return
        resolving = true
        val started = runCatching {
            m.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    main.post {
                        if (gen != generation) return@post
                        resolving = false
                        resolveNext(m, gen)
                    }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    main.post {
                        if (gen != generation) return@post
                        addResolved(serviceInfo)
                        resolving = false
                        resolveNext(m, gen)
                    }
                }
            })
        }.isSuccess
        if (!started) {
            resolving = false
            resolveNext(m, gen)
        }
    }

    private fun addResolved(info: NsdServiceInfo) {
        val name = info.serviceName ?: return
        val host = hostAddressOf(info) ?: return
        val port = info.port
        if (port <= 0) return
        val attrs = runCatching { info.attributes }.getOrNull().orEmpty()
        val token = attrs["token"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
        if (token.isEmpty()) return
        val displayName = attrs["name"]?.toString(Charsets.UTF_8)?.trim()?.takeIf { it.isNotEmpty() } ?: name
        val hostPart = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        val url = "http://$hostPart:$port/?token=$token"
        if (devices.containsKey(name)) return
        devices[name] = FoundDevice(name, displayName, url)
        notifyDevices()
    }

    private fun hostAddressOf(info: NsdServiceInfo): String? {
        if (Build.VERSION.SDK_INT >= 34) {
            val addresses = runCatching { info.hostAddresses }.getOrNull()
            addresses?.firstOrNull()?.hostAddress?.takeIf { it.isNotBlank() }?.let { return it }
        }
        @Suppress("DEPRECATION")
        val legacy = info.host?.hostAddress
        return legacy?.takeIf { it.isNotBlank() }
    }

    private fun notifyDevices() {
        client?.onDevicesChanged(devices.values.toList())
    }
}
