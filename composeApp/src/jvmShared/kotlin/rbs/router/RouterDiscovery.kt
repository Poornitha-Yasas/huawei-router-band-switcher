package rbs.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import rbs.model.NetMode
import rbs.model.ScanCell
import java.net.Inet4Address
import java.net.NetworkInterface

data class DetectedRouter(val host: String, val mode: ConnectionMode, val label: String)

object RouterBackendFactory {
    fun create(settings: Settings): RouterBackend = when (settings.mode) {
        ConnectionMode.AUTO -> AutoRouterBackend(settings)
        ConnectionMode.HUAWEI_ADB -> AtModemBackend(AtClient(AdbTransport(settings.host, settings.port)), "ADB")
        ConnectionMode.TELNET_AT -> AtModemBackend(
            AtClient(TelnetTransport(settings.host, telnetPort(settings.port), settings.telnetUser, settings.telnetPassword)),
            "Telnet",
        )
        ConnectionMode.HUAWEI_HTTP -> HuaweiHttpBackend(settings.host, settings.httpPort, settings.username, settings.password)
        ConnectionMode.ZLT_HTTP -> ZltHttpBackend(settings.host, settings.httpPort, settings.username, settings.password)
        ConnectionMode.ZTE_HTTP -> ZteHttpBackend(settings.host, settings.httpPort, settings.password)
        ConnectionMode.HUAWEI_CPE_HTTP -> HuaweiCpeHttpBackend(settings.host, cpePort(settings.httpPort), settings.username, settings.password)
    }

    fun cpePort(httpPort: Int): Int = if (httpPort == 80) 443 else httpPort

    fun telnetPort(port: Int): Int = if (port == 5555) 23 else port
}

class AutoRouterBackend(
    private val settings: Settings,
) : RouterBackend {
    private var delegate: RouterBackend? = null

    override val capabilities: RouterCapabilities
        get() = delegate?.capabilities ?: RouterCapabilities(backendLabel = "Auto (probing)")

    private suspend fun resolve(): RouterBackend {
        delegate?.let { return it }
        val errors = mutableListOf<String>()

        // 1. Try ADB (Huawei / generic AT-over-ADB)
        val adbBackend = AtModemBackend(
            AtClient(AdbTransport(settings.host, settings.port, connectTimeoutMs = 1_500)),
            "ADB",
        )
        try {
            adbBackend.readOnce(RouterStatus())
            delegate = adbBackend
            return adbBackend
        } catch (e: CancellationException) {
            adbBackend.close()
            throw e
        } catch (e: Throwable) {
            adbBackend.close()
            errors += "ADB :${settings.port} (${e.message ?: e::class.simpleName})"
        }

        // 2. Try Huawei HiLink HTTP API
        if (RouterDiscovery.probeHuaweiHttp(settings.host, settings.httpPort)) {
            val huaweiHttp = HuaweiHttpBackend(settings.host, settings.httpPort, settings.username, settings.password)
            delegate = huaweiHttp
            return huaweiHttp
        }
        errors += "Huawei Web :${settings.httpPort}"

        if (ZteHttpBackend.probe(settings.host, settings.httpPort)) {
            val zte = ZteHttpBackend(settings.host, settings.httpPort, settings.password)
            delegate = zte
            return zte
        }
        errors += "ZTE Web :${settings.httpPort}"

        // 3. Try ZLT / Tozed HTTP API (S10, S12, S50)
        if (RouterDiscovery.probeZltHttp(settings.host, settings.httpPort)) {
            val zltHttp = ZltHttpBackend(settings.host, settings.httpPort, settings.username, settings.password)
            delegate = zltHttp
            return zltHttp
        }
        errors += "ZLT Web :${settings.httpPort}"

        val cpePort = RouterBackendFactory.cpePort(settings.httpPort)
        if (HuaweiCpeHttpBackend.probe(settings.host, cpePort)) {
            val cpe = HuaweiCpeHttpBackend(settings.host, cpePort, settings.username, settings.password)
            delegate = cpe
            return cpe
        }
        errors += "Huawei eCPE :$cpePort"

        throw IllegalStateException("Router unreachable on ${settings.host} (tried ${errors.joinToString("; ")})")
    }

    override suspend fun readOnce(prev: RouterStatus): RouterStatus = resolve().readOnce(prev)

    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus =
        resolve().poll(prev, includeSlow)

    override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        resolve().setLteBands(mask, prev)

    override suspend fun setMode(mode: NetMode, prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        resolve().setMode(mode, prev)

    override suspend fun scanCells(): Pair<List<ScanCell>, String> = resolve().scanCells()

    override fun previewBandSwitch(mask: ULong): String =
        delegate?.previewBandSwitch(mask) ?: RouterOps.previewBandSwitch(settings.mode, mask)

    override fun previewModeSwitch(mode: NetMode): String =
        delegate?.previewModeSwitch(mode) ?: RouterOps.previewModeSwitch(settings.mode, mode)

    override fun previewScan(): String =
        delegate?.previewScan() ?: RouterOps.previewScan(settings.mode)

    override fun diagnostics(): String =
        delegate?.diagnostics() ?: "Backend: Auto (not yet connected to ${settings.host})"

    override fun close() {
        delegate?.close()
        delegate = null
    }
}

object RouterDiscovery {
    private val COMMON_HOSTS = listOf(
        "192.168.8.1",
        "192.168.9.1",
        "192.168.1.1",
        "192.168.254.254",
        "192.168.0.1",
    )

    suspend fun probeHuaweiHttp(host: String, port: Int, timeoutMs: Int = 1_200): Boolean = runCatching {
        val http = LanHttpClient(host, port, connectTimeoutMs = timeoutMs, readTimeoutMs = timeoutMs)
        val r = http.get("/api/webserver/SesTokInfo")
        if (r.code == 200 && HuaweiHttpCodec.parseSesTok(r.body) != null) return@runCatching true
        runCatching { http.get("/") }
        val tok = http.get("/api/webserver/token")
        tok.code == 200 && HuaweiHttpCodec.parseSesTok(tok.body) != null
    }.getOrDefault(false)

    suspend fun probeZltHttp(host: String, port: Int, timeoutMs: Int = 1_200): Boolean = runCatching {
        val http = LanHttpClient(host, port, connectTimeoutMs = timeoutMs, readTimeoutMs = timeoutMs)
        val query = "isTest=false&multi_data=1&cmd=${ZltHttpCodec.PROBE_KEYS.joinToString(",")}"
        val hdrs = mapOf(
            "Referer" to "http://$host/index.html",
            "Origin" to "http://$host",
            "X-Requested-With" to "XMLHttpRequest",
        )
        for (family in ZltEndpointFamily.entries) {
            val postResp = runCatching { http.post(family.getPath, query, headers = hdrs) }.getOrNull()
            if (postResp != null && postResp.code == 200 && ZltHttpCodec.parseJsonMap(postResp.body).isNotEmpty()) {
                return@runCatching true
            }
            val getResp = runCatching { http.get("${family.getPath}?$query", headers = hdrs) }.getOrNull()
            if (getResp != null && getResp.code == 200 && ZltHttpCodec.parseJsonMap(getResp.body).isNotEmpty()) {
                return@runCatching true
            }
        }
        false
    }.getOrDefault(false)

    suspend fun detectOnLan(adbPort: Int = 5555, httpPort: Int = 80): DetectedRouter? = coroutineScope {
        val candidates = candidateHosts()
        candidates.map { host ->
            async { probeHost(host, adbPort, httpPort) }
        }.awaitAll().firstOrNull { it != null }
    }

    private suspend fun probeHost(host: String, adbPort: Int, httpPort: Int): DetectedRouter? {
        val adbOk = runCatching {
            val client = AdbClient(host, adbPort, connectTimeoutMs = 800, readTimeoutMs = 2_000)
            try {
                val raw = client.shell(AtScript.PROBE_COMMAND)
                AtScript.parseProbe(raw)
                true
            } finally {
                client.close()
            }
        }.getOrDefault(false)
        if (adbOk) return DetectedRouter(host, ConnectionMode.HUAWEI_ADB, "Huawei ADB ($host:$adbPort)")
        if (probeHuaweiHttp(host, httpPort, timeoutMs = 900)) {
            return DetectedRouter(host, ConnectionMode.HUAWEI_HTTP, "Huawei Web ($host:$httpPort)")
        }
        if (ZteHttpBackend.probe(host, httpPort, timeoutMs = 900)) {
            return DetectedRouter(host, ConnectionMode.ZTE_HTTP, "ZTE Web ($host:$httpPort)")
        }
        if (probeZltHttp(host, httpPort, timeoutMs = 900)) {
            return DetectedRouter(host, ConnectionMode.ZLT_HTTP, "ZLT Web ($host:$httpPort)")
        }
        val cpePort = RouterBackendFactory.cpePort(httpPort)
        if (HuaweiCpeHttpBackend.probe(host, cpePort, timeoutMs = 900)) {
            return DetectedRouter(host, ConnectionMode.HUAWEI_CPE_HTTP, "Huawei B2368 eCPE ($host:$cpePort)")
        }
        return null
    }

    private suspend fun candidateHosts(): List<String> = withContext(Dispatchers.IO) {
        val out = LinkedHashSet<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && addr.isSiteLocalAddress) {
                        val b = addr.address
                        out += "${b[0].toInt() and 0xFF}.${b[1].toInt() and 0xFF}.${b[2].toInt() and 0xFF}.1"
                    }
                }
            }
        }
        out.addAll(COMMON_HOSTS)
        out.toList()
    }
}
