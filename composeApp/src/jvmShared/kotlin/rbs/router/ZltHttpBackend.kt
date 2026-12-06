package rbs.router

import rbs.at.BandMask
import rbs.model.NetMode
import rbs.model.ScanCell
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

class ZltHttpBackend(
    private val host: String,
    private val port: Int,
    private val username: String,
    private val password: String,
) : RouterBackend {
    private val http = LanHttpClient(host, port)
    private var endpoint: ZltEndpointFamily? = null
    private var usePostGet = false
    private var loggedIn = false
    private var hasTzLockBand = false
    private var tzBandCountBytes = 8
    private var lastWcdmaLock = "0,0,0"
    private var lastTdsLock = "0,0"
    private var lastKeys: Set<String> = emptySet()
    private var lastModel: String? = null
    private var lastFirmware: String? = null
    private var tzLockCache: Map<String, String>? = null

    override val capabilities: RouterCapabilities
        get() = RouterCapabilities(
            canLockBands = true,
            canSetMode = true,
            canScanCells = false,
            isBeta = true,
            backendLabel = "ZLT Web",
            detail = "${endpoint?.name?.lowercase() ?: "probing"} http://$host:$port",
        )

    private fun headers() = mapOf(
        "Referer" to "http://$host/index.html",
        "Origin" to "http://$host",
        "X-Requested-With" to "XMLHttpRequest",
    )

    private suspend fun queryCmd(family: ZltEndpointFamily, cmd: String, multiData: Boolean = true): Map<String, String> {
        val params = buildList {
            add("isTest" to "false")
            if (multiData) add("multi_data" to "1")
            add("cmd" to cmd)
        }
        val body = form(*params.toTypedArray())
        val resp = if (usePostGet) {
            http.post(family.getPath, body, headers = headers())
        } else {
            val g = http.get("${family.getPath}?$body", headers = headers())
            if (g.code == 400 || g.code == 405) {
                usePostGet = true
                http.post(family.getPath, body, headers = headers())
            } else {
                g
            }
        }
        return if (resp.code == 200) ZltHttpCodec.parseJsonMap(resp.body) else emptyMap()
    }

    private suspend fun detectEndpoint(): ZltEndpointFamily {
        endpoint?.let { return it }
        val query = form("isTest" to "false", "multi_data" to "1", "cmd" to ZltHttpCodec.PROBE_KEYS.joinToString(","))
        for (family in ZltEndpointFamily.entries) {
            val postResp = runCatching { http.post(family.getPath, query, headers = headers()) }.getOrNull()
            if (postResp != null && postResp.code == 200 && ZltHttpCodec.parseJsonMap(postResp.body).isNotEmpty()) {
                endpoint = family
                usePostGet = true
                return family
            }
            val getResp = runCatching { http.get("${family.getPath}?$query", headers = headers()) }.getOrNull()
            if (getResp != null && getResp.code == 200 && ZltHttpCodec.parseJsonMap(getResp.body).isNotEmpty()) {
                endpoint = family
                usePostGet = false
                return family
            }
        }
        throw IllegalStateException("Not a ZLT / Tozed web API endpoint")
    }

    private suspend fun fetchToken(family: ZltEndpointFamily): String? {
        val map = runCatching { queryCmd(family, "get_token", multiData = false) }.getOrNull() ?: return null
        return map["token"]?.takeIf { it.isNotEmpty() }
    }

    private suspend fun ensureLogin(family: ZltEndpointFamily, force: Boolean = false, requirePassword: Boolean = false) {
        if (!force && loggedIn) return
        if (password.isBlank()) {
            if (requirePassword) throw IllegalStateException("ZLT web login required — enter password in Setup")
            return
        }
        val user = username.ifBlank { "admin" }
        val tok = fetchToken(family).orEmpty()
        val b64User = b64(user)
        val b64Md5Pw = b64(md5Hex(password))
        val b64Pw = b64(password)
        val attempts = buildList {
            if (tok.isNotEmpty()) {
                add(form("isTest" to "false", "goformId" to "LOGIN", "username" to b64User, "password" to b64Md5Pw, "CSRFToken" to tok))
            }
            add(form("isTest" to "false", "goformId" to "LOGIN", "username" to b64User, "password" to b64Md5Pw))
            if (tok.isNotEmpty()) {
                add(form("isTest" to "false", "goformId" to "LOGIN", "username" to b64User, "password" to b64Pw, "CSRFToken" to tok))
            }
            add(form("isTest" to "false", "goformId" to "LOGIN", "username" to user, "password" to b64Pw))
            add(form("isTest" to "false", "goformId" to "LOGIN", "password" to b64Pw))
            add(form("isTest" to "false", "goformId" to "LOGIN", "username" to user, "password" to password))
        }
        for (payload in attempts) {
            val resp = http.post(family.setPath, payload, headers = headers())
            if (ZltHttpCodec.isSuccessResult(resp.body)) {
                loggedIn = true
                return
            }
        }
        throw IllegalStateException("ZLT web login failed — check username (admin/superadmin) and password")
    }

    private suspend fun fetchStatusMap(includeSlow: Boolean = true): Pair<Map<String, String>, Map<String, String>> {
        val family = detectEndpoint()
        var map = queryCmd(family, ZltHttpCodec.STATUS_KEYS.joinToString(","))
        val notLoggedIn = map["loginfo"]?.let { !it.equals("ok", ignoreCase = true) } ?: false
        if ((notLoggedIn || map["rsrp"].isNullOrEmpty() && map["lte_rsrp"].isNullOrEmpty()) && password.isNotBlank() && !loggedIn) {
            ensureLogin(family, force = true)
            map = queryCmd(family, ZltHttpCodec.STATUS_KEYS.joinToString(","))
        }
        if (map.isEmpty()) throw IllegalStateException("Empty JSON reply from ZLT router")
        map["tz_lock_wcdma_band"]?.takeIf { it.isNotEmpty() }?.let { lastWcdmaLock = it }
        map["tz_lock_tds_band"]?.takeIf { it.isNotEmpty() }?.let { lastTdsLock = it }
        lastKeys = map.keys.filter { !map[it].isNullOrEmpty() }.toSet()

        tzLockCache?.let { if (!includeSlow) return map to it }
        val tzLockResp = runCatching {
            val r = http.post(family.setPath, form("isTest" to "false", "goformId" to "TZ_GET_LOCK_BAND"), headers = headers())
            if (r.code == 200) ZltHttpCodec.parseJsonMap(r.body) else emptyMap()
        }.getOrDefault(emptyMap())
        if (tzLockResp.keys.any { it.startsWith("band") && it != "band_state" }) {
            hasTzLockBand = true
            val maxBand = tzLockResp.keys.mapNotNull { it.removePrefix("band").toIntOrNull() }.maxOrNull() ?: 41
            tzBandCountBytes = maxOf(8, (maxBand + 7) / 8)
        }
        tzLockCache = tzLockResp
        return map to tzLockResp
    }

    override suspend fun readOnce(prev: RouterStatus): RouterStatus {
        val (map, tzLock) = fetchStatusMap()
        val st = ZltHttpCodec.mergeStatus(prev, map, tzLock)
        lastModel = st.model ?: lastModel
        lastFirmware = st.firmware ?: lastFirmware
        return st
    }

    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus {
        val (map, tzLock) = fetchStatusMap(includeSlow)
        val st = ZltHttpCodec.mergeStatus(prev, map, tzLock)
        lastModel = st.model ?: lastModel
        lastFirmware = st.firmware ?: lastFirmware
        return st
    }

    override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val family = detectEndpoint()
        ensureLogin(family, requirePassword = true)
        val supported = prev.supported?.lteMask ?: ZltHttpCodec.DEFAULT_BANDS
        val (tzCsv, zeact) = ZltHttpCodec.formatTzBandList(mask, supported, tzBandCountBytes)
        val csvBands = ZltHttpCodec.formatBandList(mask, supported)
        val hexMask = BandMask.hex(mask)
        val payloads = buildList {
            if (hasTzLockBand) {
                add(
                    form(
                        "isTest" to "false",
                        "goformId" to "TZ_SET_LOCK_BAND",
                        "band_state" to "yes",
                        "band_list" to tzCsv,
                        "wcdma_list" to lastWcdmaLock,
                        "tds_list" to lastTdsLock,
                        "zeact" to zeact.toString(),
                    ),
                )
            }
            if (!hasTzLockBand) {
                add(form("isTest" to "false", "goformId" to "LTE_BAND_LOCK", "lte_band_lock" to csvBands))
                add(form("isTest" to "false", "goformId" to "TZ_SET_LTE_BAND", "tz_lte_band_lock" to csvBands))
                add(form("isTest" to "false", "goformId" to "SET_LTE_BAND_LOCK", "band_selection" to csvBands))
                add(form("isTest" to "false", "goformId" to "LTE_BAND_LOCK", "lte_band_lock" to hexMask))
            }
        }
        for (body in payloads) {
            val resp = runCatching { http.post(family.setPath, body, headers = headers()) }.getOrNull() ?: continue
            if (ZltHttpCodec.isSuccessResult(resp.body)) {
                tzLockCache = null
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
        ensureLogin(family, requirePassword = true)
        val body = form(
            "isTest" to "false",
            "goformId" to "SET_BEARER_PREFERENCE",
            "BearerPreference" to ZltHttpCodec.toBearerPreference(mode),
        )
        val resp = http.post(family.setPath, body, headers = headers())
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
        val detail = if (hasTzLockBand) {
            "TZ_SET_LOCK_BAND band_list=${ZltHttpCodec.formatTzBandList(mask, ZltHttpCodec.DEFAULT_BANDS, tzBandCountBytes).first}"
        } else {
            "LTE bands ${ZltHttpCodec.formatBandList(mask, ZltHttpCodec.DEFAULT_BANDS)}"
        }
        return "POST $path ($detail)"
    }

    override fun previewModeSwitch(mode: NetMode): String {
        val path = endpoint?.setPath ?: ZltEndpointFamily.GOFORM.setPath
        return "POST $path (BearerPreference=${ZltHttpCodec.toBearerPreference(mode)})"
    }

    override fun previewScan(): String = "Not supported over ZLT Web HTTP"

    override fun diagnostics(): String = buildString {
        appendLine("Backend: ZLT / Tozed Web HTTP (Beta)")
        appendLine("Endpoint: http://$host:$port${endpoint?.getPath ?: " (unprobed)"} (postGet=$usePostGet, tzLock=$hasTzLockBand)")
        appendLine("Model: ${lastModel ?: "--"}")
        appendLine("Firmware: ${lastFirmware ?: "--"}")
        append("Keys: ${if (lastKeys.isEmpty()) "--" else lastKeys.sorted().joinToString(", ")}")
    }

    override fun close() {
        http.clearCookies()
        loggedIn = false
    }

    private fun b64(s: String): String = Base64.getEncoder().encodeToString(s.encodeToByteArray())

    private fun md5Hex(s: String): String =
        MessageDigest.getInstance("MD5")
            .digest(s.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
        }
}
