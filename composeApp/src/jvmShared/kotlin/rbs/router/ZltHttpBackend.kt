package rbs.router

import rbs.at.BandMask
import rbs.model.NetMode
import rbs.model.ScanCell
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

class ZltHttpBackend(
    private val host: String,
    private val port: Int,
    private val username: String,
    private val password: String,
) : RouterBackend {
    private val http = LanHttpClient(host, port)
    private var endpoint: ZltEndpointFamily? = null
    private var loggedIn = false
    private var lastKeys: Set<String> = emptySet()
    private var lastModel: String? = null
    private var lastFirmware: String? = null

    override val capabilities: RouterCapabilities
        get() = RouterCapabilities(
            canLockBands = true,
            canSetMode = true,
            canScanCells = false,
            isBeta = true,
            backendLabel = "ZLT Web",
            detail = "${endpoint?.name?.lowercase() ?: "probing"} http://$host:$port",
        )

    private suspend fun detectEndpoint(): ZltEndpointFamily {
        endpoint?.let { return it }
        val query = "isTest=false&cmd=hardware_version,wa_inner_version,model_name,lte_rsrp,loginfo"
        for (family in ZltEndpointFamily.entries) {
            val resp = runCatching {
                http.get("${family.getPath}?$query", headers = mapOf("Referer" to "http://$host/"))
            }.getOrNull() ?: continue
            if (resp.code == 200 && ZltHttpCodec.parseJsonMap(resp.body).isNotEmpty()) {
                endpoint = family
                return family
            }
        }
        throw IllegalStateException("Not a ZLT / Tozed web API endpoint")
    }

    private suspend fun ensureLogin(family: ZltEndpointFamily, force: Boolean = false) {
        if (!force && loggedIn) return
        if (password.isBlank()) return
        val user = username.ifBlank { "admin" }
        val b64Pw = Base64.getEncoder().encodeToString(password.encodeToByteArray())
        val attempts = listOf(
            form("isTest" to "false", "goformId" to "LOGIN", "username" to user, "password" to b64Pw),
            form("isTest" to "false", "goformId" to "LOGIN", "password" to b64Pw),
            form("isTest" to "false", "goformId" to "LOGIN", "username" to user, "password" to password),
        )
        for (payload in attempts) {
            val resp = http.post(
                family.setPath,
                payload,
                headers = mapOf(
                    "Referer" to "http://$host/",
                    "X-Requested-With" to "XMLHttpRequest",
                ),
            )
            if (ZltHttpCodec.isSuccessResult(resp.body)) {
                loggedIn = true
                return
            }
        }
        throw IllegalStateException("ZLT web login failed — check username (admin/superadmin) and password")
    }

    private suspend fun fetchStatusMap(): Map<String, String> {
        val family = detectEndpoint()
        val query = "isTest=false&multi_data=1&cmd=${ZltHttpCodec.STATUS_KEYS.joinToString(",")}"
        val headers = mapOf("Referer" to "http://$host/")
        var resp = http.get("${family.getPath}?$query", headers = headers)
        var map = ZltHttpCodec.parseJsonMap(resp.body)
        if (map["loginfo"]?.equals("no", ignoreCase = true) == true || map.isEmpty()) {
            ensureLogin(family, force = true)
            resp = http.get("${family.getPath}?$query", headers = headers)
            map = ZltHttpCodec.parseJsonMap(resp.body)
        }
        if (map.isEmpty()) throw IllegalStateException("Empty JSON reply from ZLT router")
        lastKeys = map.keys.filter { !map[it].isNullOrEmpty() }.toSet()
        return map
    }

    override suspend fun readOnce(prev: RouterStatus): RouterStatus {
        val st = ZltHttpCodec.mergeStatus(prev, fetchStatusMap())
        lastModel = st.model ?: lastModel
        lastFirmware = st.firmware ?: lastFirmware
        return st
    }

    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus {
        val st = ZltHttpCodec.mergeStatus(prev, fetchStatusMap())
        lastModel = st.model ?: lastModel
        lastFirmware = st.firmware ?: lastFirmware
        return st
    }

    override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val family = detectEndpoint()
        ensureLogin(family)
        val supported = prev.supported?.lteMask ?: ZltHttpCodec.DEFAULT_BANDS
        val csvBands = ZltHttpCodec.formatBandList(mask, supported)
        val hexMask = BandMask.hex(mask)
        val headers = mapOf("Referer" to "http://$host/", "X-Requested-With" to "XMLHttpRequest")
        val payloads = listOf(
            form("isTest" to "false", "goformId" to "LTE_BAND_LOCK", "lte_band_lock" to csvBands),
            form("isTest" to "false", "goformId" to "TZ_SET_LTE_BAND", "tz_lte_band_lock" to csvBands),
            form("isTest" to "false", "goformId" to "SET_LTE_BAND_LOCK", "band_selection" to csvBands),
            form("isTest" to "false", "goformId" to "LTE_BAND_LOCK", "lte_band_lock" to hexMask),
        )
        for (body in payloads) {
            val resp = runCatching { http.post(family.setPath, body, headers = headers) }.getOrNull() ?: continue
            if (ZltHttpCodec.isSuccessResult(resp.body)) {
                val updated = runCatching { poll(prev, includeSlow = true) }.getOrDefault(prev)
                return ActionResult(true, "Router accepted the change") to updated
            }
        }
        return ActionResult(
            false,
            "ZLT router rejected band lock (this firmware may require tech/superadmin credentials or lacks web band lock)",
        ) to prev
    }

    override suspend fun setMode(mode: NetMode, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val family = detectEndpoint()
        ensureLogin(family)
        val headers = mapOf("Referer" to "http://$host/", "X-Requested-With" to "XMLHttpRequest")
        val body = form(
            "isTest" to "false",
            "goformId" to "SET_BEARER_PREFERENCE",
            "BearerPreference" to ZltHttpCodec.toBearerPreference(mode),
        )
        val resp = http.post(family.setPath, body, headers = headers)
        return if (ZltHttpCodec.isSuccessResult(resp.body)) {
            val updated = runCatching { poll(prev, includeSlow = true) }.getOrDefault(prev)
            ActionResult(true, "Router accepted the change") to updated
        } else {
            ActionResult(false, "ZLT router rejected mode change") to prev
        }
    }

    override suspend fun scanCells(): Pair<List<ScanCell>, String> =
        emptyList<ScanCell>() to "Cell scan is not supported over ZLT Web HTTP"

    override fun previewBandSwitch(mask: ULong): String {
        val path = endpoint?.setPath ?: ZltEndpointFamily.GOFORM.setPath
        return "POST $path (LTE bands ${ZltHttpCodec.formatBandList(mask, ZltHttpCodec.DEFAULT_BANDS)})"
    }

    override fun previewModeSwitch(mode: NetMode): String {
        val path = endpoint?.setPath ?: ZltEndpointFamily.GOFORM.setPath
        return "POST $path (BearerPreference=${ZltHttpCodec.toBearerPreference(mode)})"
    }

    override fun previewScan(): String = "Not supported over ZLT Web HTTP"

    override fun diagnostics(): String = buildString {
        appendLine("Backend: ZLT / Tozed Web HTTP")
        appendLine("Endpoint: http://$host:$port${endpoint?.getPath ?: " (unprobed)"}")
        appendLine("Model: ${lastModel ?: "--"}")
        appendLine("Firmware: ${lastFirmware ?: "--"}")
        append("Keys: ${if (lastKeys.isEmpty()) "--" else lastKeys.sorted().joinToString(", ")}")
    }

    override fun close() {
        http.clearCookies()
        loggedIn = false
    }

    private fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
        }
}
