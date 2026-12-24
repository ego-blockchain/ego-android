package com.egoblockchain.wallet

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import com.egoblockchain.egokit.Gateway
import com.egoblockchain.egokit.LocalGateway

@Suppress("DEPRECATION")
class LocalGatewayBrowser(context: Context, private val onChange: (List<Gateway>) -> Unit) {
    private val nsd: NsdManager? = context.getSystemService(NsdManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var listener: NsdManager.DiscoveryListener? = null
    private val resolved = mutableMapOf<String, Gateway>()
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var generation = 0

    @Synchronized
    fun start() {
        val manager = nsd ?: return
        if (listener != null) return
        val mine = ++generation
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                failed(mine)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onServiceFound(info: NsdServiceInfo) {
                found(mine, info)
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                lost(mine, info.serviceName)
            }
        }
        listener = l
        runCatching { manager.discoverServices(LocalGateway.serviceType(), NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { failed(mine) }
    }

    @Synchronized
    fun stop() {
        generation++
        listener?.let { l -> runCatching { nsd?.stopServiceDiscovery(l) } }
        listener = null
        queue.clear()
        resolving = false
        resolved.clear()
        publish()
    }

    fun restart() {
        stop()
        start()
    }

    @Synchronized
    private fun failed(mine: Int) {
        if (mine != generation) return
        listener = null
        handler.postDelayed({ start() }, 10_000)
    }

    @Synchronized
    private fun found(mine: Int, info: NsdServiceInfo) {
        if (mine != generation) return
        if (queue.none { it.serviceName == info.serviceName }) queue.addLast(info)
        next(mine)
    }

    @Synchronized
    private fun lost(mine: Int, name: String) {
        if (mine != generation) return
        queue.removeAll { it.serviceName == name }
        if (resolved.remove(name) != null) publish()
    }

    @Synchronized
    private fun next(mine: Int) {
        val manager = nsd ?: return
        if (resolving || mine != generation) return
        val info = queue.removeFirstOrNull() ?: return
        resolving = true
        val ok = runCatching {
            manager.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    done(mine)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    resolvedOne(mine, serviceInfo)
                }
            })
        }.isSuccess
        if (!ok) resolving = false
    }

    @Synchronized
    private fun resolvedOne(mine: Int, info: NsdServiceInfo) {
        if (mine != generation) return
        val gateway = runCatching { LocalGateway.gateway(info.host?.hostAddress, info.port, info.attributes) }.getOrNull()
        if (gateway != null) resolved[info.serviceName] = gateway else resolved.remove(info.serviceName)
        publish()
        done(mine)
    }

    @Synchronized
    private fun done(mine: Int) {
        if (mine != generation) return
        resolving = false
        next(mine)
    }

    private fun publish() {
        val list = resolved.values.sortedBy { it.endpoint }
        handler.post { onChange(list) }
    }
}
