package rbs.router

import rbs.model.CellTarget
import rbs.model.NetMode
import rbs.model.Rat
import rbs.model.ScanCell
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

class ZteHttpBackend(
    private val host: String,
    private val port: Int,
    private val password: String,
) : RouterBackend {
    private val http = LanHttpClient(host, port)
    private var loggedIn = false
    private var lastLock: ULong? = null
    private var lastKeys: Set<String> = emptySet()
    private var loginStyle = "--"
    private val log = ArrayDeque<String>()

    private var cellLockOk: Boolean? = null

    override val capabilities: RouterCapabilities
        get() = RouterCapabilities(
            canLockBands = true,
            canLockNrBands = "nr5g_action_band" in lastKeys,
            canSetMode = true,
            canScanCells = false,
            canScanNeighbours = "ngbr_cell_info" in lastKeys,
            canLockCell = cellLockOk != false,
            lockNeedsReboot = true,
            isBeta = true,
            backendLabel = "ZTE Web",
            detail = "http://$host:$port",
            canEnableAccess = true,
        )



    private fun headers() = mapOf("Referer" to "http://$host/index.html", "X-Requested-With" to "XMLHttpRequest")

    private fun note(s: String) {
        if (log.size >= 30) log.removeFirst()
        log.addLast(s.take(240))
    }

    private suspend fun query(vararg keys: String): Map<String, String> {
        val multi = keys.size > 1
        val q = form(listOfNotNull("isTest" to "false", if (multi) "multi_data" to "1" else null, "cmd" to keys.joinToString(",")))
        val r = http.get("${ZteHttpCodec.GET}?$q", headers())
        return if (r.code == 200) ZltHttpCodec.parseJsonMap(r.body) else emptyMap()
    }

    private suspend fun set(goformId: String, fields: List<Pair<String, String>>, withAd: Boolean = true): Boolean {
        val body = buildList {
            add("isTest" to "false")
            add("goformId" to goformId)
            addAll(fields)
            if (withAd) {
                val v = query("wa_inner_version", "cr_version", "RD")
                add("AD" to ZteHttpCodec.ad(v["wa_inner_version"].orEmpty(), v["cr_version"].orEmpty(), v["RD"].orEmpty(), ::md5))
            }
        }
        val r = http.post(ZteHttpCodec.SET, form(body), headers = headers())
        val ok = r.code == 200 && ZteHttpCodec.isOk(r.body)
        note("SET $goformId -> ${r.code} ${r.body.take(80)}")
        return ok
    }

    private suspend fun ensureLogin(requirePassword: Boolean) {
        if (loggedIn) return
        if (password.isBlank()) {
            if (requirePassword) throw IllegalStateException("Enter the router's web password in Setup")
            return
        }
        val ld = runCatching { query("LD")["LD"] }.getOrNull().orEmpty()
        val attempts = if (ld.isNotBlank()) {
            listOf("sha256+LD" to ZteHttpCodec.passwordSha256Ld(password, ld, ::sha256))
        } else {
            listOf("base64" to ZteHttpCodec.base64(password), "sha256(base64)" to ZteHttpCodec.passwordSha256Base64(password, ::sha256))
        }
        for ((style, enc) in attempts) {
            if (set("LOGIN", listOf("password" to enc), withAd = false)) {
                loggedIn = true
                loginStyle = style
                return
            }
        }
        throw IllegalStateException("Login failed. Check the password. A few wrong tries can lock the login for some minutes.")
    }

    private suspend fun readMap(): Map<String, String> {
        ensureLogin(requirePassword = false)
        var map = query(*ZteHttpCodec.STATUS_KEYS.toTypedArray())
        if (map["lte_rsrp"].isNullOrBlank() && map["loginfo"]?.equals("ok", true) != true && password.isNotBlank()) {
            loggedIn = false
            ensureLogin(requirePassword = false)
            map = query(*ZteHttpCodec.STATUS_KEYS.toTypedArray())
        }
        if (map.isEmpty()) throw IllegalStateException("Empty reply from ZTE router")
        lastKeys = map.filterValues { it.isNotBlank() }.keys
        return map
    }

    override suspend fun readOnce(prev: RouterStatus): RouterStatus = ZteHttpCodec.mergeStatus(prev, readMap(), lastLock)

    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus = readOnce(prev)

    override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        ensureLogin(requirePassword = true)
        val supported = prev.supported?.lteMask ?: ZteHttpCodec.DEFAULT_BANDS
        val hex = ZteHttpCodec.lteBandMaskParam(mask, supported)
        val ok = set("BAND_SELECT", listOf("is_gw_band" to "0", "gw_band_mask" to "0", "is_lte_band" to "1", "lte_band_mask" to hex)) ||
            set("SET_LTE_BAND_LOCK", listOf("lte_band_lock" to hex))
        if (!ok) return ActionResult(false, "The router said no to the band lock. This firmware may not allow it from the web page.") to prev
        lastLock = mask
        val updated = runCatching { readOnce(prev) }.getOrDefault(prev)
        return ActionResult(true, "Router accepted the change") to updated
    }

    override suspend fun setMode(mode: NetMode, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        ensureLogin(requirePassword = true)
        if (!set("SET_BEARER_PREFERENCE", listOf("BearerPreference" to ZteHttpCodec.bearer(mode)))) {
            return ActionResult(false, "ZTE router rejected the mode change") to prev
        }
        val updated = runCatching { readOnce(prev) }.getOrDefault(prev)
        return ActionResult(true, "Router accepted the change") to updated
    }

    override suspend fun setNrBands(bands: Set<Int>, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        ensureLogin(requirePassword = true)
        if (!set("WAN_PERFORM_NR5G_BAND_LOCK", listOf("nr5g_band_mask" to ZteHttpCodec.nrBandParam(bands)))) {
            return ActionResult(false, "Router rejected the 5G band lock") to prev
        }
        val updated = runCatching { readOnce(prev) }.getOrDefault(prev)
        return ActionResult(true, "Router accepted the change") to updated.copy(cfg = updated.cfg?.copy(nrMask = bands))
    }

    override suspend fun lockCell(target: CellTarget, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        ensureLogin(requirePassword = true)
        if (target.rat != Rat.LTE) return ActionResult(false, "5G tower lock isn't available over the web page") to prev
        val ok = set("LTE_LOCK_CELL_SET", listOf("lte_pci_lock" to target.pci.toString(), "lte_earfcn_lock" to target.arfcn.toString()))
        if (!ok) {
            cellLockOk = false
            return ActionResult(false, "Router rejected the tower lock (this firmware may not have it)") to prev
        }
        cellLockOk = true
        set("REBOOT_DEVICE", emptyList())
        loggedIn = false
        return ActionResult(true, "Router accepted the tower lock and is restarting") to prev
    }

    override suspend fun unlockCell(prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        ensureLogin(requirePassword = true)
        val ok = set("LTE_LOCK_CELL_SET", listOf("lte_pci_lock" to "0", "lte_earfcn_lock" to "0"))
        if (!ok) return ActionResult(false, "Router rejected the unlock") to prev
        set("REBOOT_DEVICE", emptyList())
        loggedIn = false
        return ActionResult(true, "Tower lock removed, router is restarting") to prev
    }

    override fun previewCellLock(target: CellTarget): String =
        "POST ${ZteHttpCodec.SET} (LTE_LOCK_CELL_SET lte_pci_lock=${target.pci} lte_earfcn_lock=${target.arfcn}), then restart"

    override suspend fun enableAdvancedAccess(prev: RouterStatus, onStep: (String) -> Unit): AccessResult {
        ensureLogin(requirePassword = true)
        return AccessUnlock.run(host, prev.model, AccessUnlock.ZTE, onStep) { m -> set(m.goformId, m.fields) }
    }

    override suspend fun disableAdvancedAccess(): ActionResult {
        ensureLogin(requirePassword = true)
        val ok = set("REBOOT_DEVICE", emptyList())
        loggedIn = false
        return ActionResult(ok, if (ok) "Router is restarting, which closes ADB/Telnet" else "Router didn't accept the restart. Power-cycle it to close access.")
    }

    override suspend fun scanCells(): Pair<List<ScanCell>, String> = emptyList<ScanCell>() to "Cell scan is not supported over ZTE Web"

    override fun previewBandSwitch(mask: ULong): String =
        "POST ${ZteHttpCodec.SET} (BAND_SELECT lte_band_mask=${ZteHttpCodec.lteBandMaskParam(mask, ZteHttpCodec.DEFAULT_BANDS)})"

    override fun previewModeSwitch(mode: NetMode): String = "POST ${ZteHttpCodec.SET} (SET_BEARER_PREFERENCE ${ZteHttpCodec.bearer(mode)})"

    override fun previewScan(): String = "Not supported over ZTE Web"

    override fun diagnostics(): String = buildString {
        appendLine("Backend: ZTE Web goform (Beta)")
        appendLine("Endpoint: http://$host:$port (loggedIn=$loggedIn, login=$loginStyle)")
        appendLine("Keys: ${if (lastKeys.isEmpty()) "--" else lastKeys.sorted().joinToString(", ")}")
        appendLine("Recent set requests:")
        log.forEach { appendLine("  $it") }
    }.trimEnd()

    override fun close() {
        http.clearCookies()
        loggedIn = false
    }

    private fun md5(s: String): String = hex("MD5", s)

    private fun sha256(s: String): String = hex("SHA-256", s)

    private fun hex(alg: String, s: String): String =
        MessageDigest.getInstance(alg).digest(s.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    private fun form(pairs: List<Pair<String, String>>): String = pairs.joinToString("&") { (k, v) ->
        "${URLEncoder.encode(k, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
    }

    companion object {
        suspend fun probe(host: String, port: Int, timeoutMs: Int = 1_200): Boolean = runCatching {
            val http = LanHttpClient(host, port, connectTimeoutMs = timeoutMs, readTimeoutMs = timeoutMs)
            val q = "isTest=false&multi_data=1&cmd=${ZteHttpCodec.PROBE_KEYS.joinToString(",")}"
            val r = http.get("${ZteHttpCodec.GET}?$q", mapOf("Referer" to "http://$host/index.html"))
            r.code == 200 && ZteHttpCodec.isZte(ZltHttpCodec.parseJsonMap(r.body))
        }.getOrDefault(false)
    }
}
