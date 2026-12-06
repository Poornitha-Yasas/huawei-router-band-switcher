package rbs.router

import rbs.at.BandMask
import rbs.model.NetMode
import rbs.model.ScanCell
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

class HuaweiCpeHttpBackend(
    private val host: String,
    private val port: Int,
    private val username: String,
    private val password: String,
) : RouterBackend {
    private val scheme = if (port == 80 || port == 8080) "http" else "https"
    private val http = LanHttpClient(host, port, scheme = scheme)
    private var csrf: String? = null
    private var loggedIn = false
    private var lastLock: ULong? = null
    private var lastKeys: Set<String> = emptySet()
    private val log = ArrayDeque<String>()

    override val capabilities: RouterCapabilities
        get() = RouterCapabilities(
            canLockBands = true,
            canSetMode = false,
            canScanCells = false,
            isBeta = true,
            backendLabel = "Huawei eCPE Web",
            detail = "$scheme://$host:$port",
        )

    private fun note(s: String) {
        if (log.size >= 30) log.removeFirst()
        log.addLast(s.take(300))
    }

    private fun ajax() = buildMap {
        put("X-Requested-With", "XMLHttpRequest")
        put("Referer", "$scheme://$host/index.asp")
        csrf?.let { put("X-CSRFToken", it) }
    }

    private suspend fun get(path: String): HttpResponse =
        http.get(path, ajax()).also { note("GET $path -> ${it.code} ${it.body.take(120)}") }

    private suspend fun post(fields: List<Pair<String, String>>): HttpResponse {
        val body = form(fields)
        return http.post(HuaweiCpeCodec.CGI, body, headers = ajax()).also {
            note("POST ${fields.filter { f -> f.first in setOf("page", "action") }} -> ${it.code} ${it.body.take(120)}")
        }
    }

    private suspend fun ensureLogin(force: Boolean = false) {
        if (loggedIn && !force) return
        if (!force && runCatching { HuaweiCpeCodec.isLoggedIn(get(HuaweiCpeCodec.LOGIN_STATE).body) }.getOrDefault(false)) {
            loggedIn = true
            csrf = HuaweiCpeCodec.parseToken(get(HuaweiCpeCodec.SESSION_CSRF).body) ?: csrf
            return
        }
        if (password.isBlank()) throw IllegalStateException("Huawei eCPE login required — enter the web password in Setup")
        http.clearCookies()
        csrf = null
        val (pem, otp) = HuaweiCpeCodec.parsePubKey(get(HuaweiCpeCodec.PUBKEY).body)
            ?: throw IllegalStateException("Not a Huawei eCPE web UI (no public key at ${HuaweiCpeCodec.PUBKEY})")
        val loginToken = HuaweiCpeCodec.parseToken(get(HuaweiCpeCodec.LOGIN_CSRF).body).orEmpty()
        val user = username.ifBlank { "admin" }
        post(
            listOf(
                "action" to "login",
                "page" to "login.asp",
                "csrftoken" to loginToken,
                "user_lang" to "en",
                "user_name" to rsa(pem, user),
                "user_name_plaintext" to "",
                "user_passwd" to rsa(pem, password + otp),
                "user_passwd_plaintext" to "",
            ),
        )
        csrf = HuaweiCpeCodec.parseToken(get(HuaweiCpeCodec.SESSION_CSRF).body)
            ?: throw IllegalStateException("Huawei eCPE login failed — check username and password")
        loggedIn = true
    }

    private suspend fun readInfo(): Map<String, String> {
        ensureLogin()
        var info = HuaweiCpeCodec.parseModemInfo(get(HuaweiCpeCodec.STATUS_PAGE).body)
        if (info.isEmpty()) {
            ensureLogin(force = true)
            info = HuaweiCpeCodec.parseModemInfo(get(HuaweiCpeCodec.STATUS_PAGE).body)
        }
        if (info.isEmpty()) throw IllegalStateException("Empty modem status from Huawei eCPE")
        lastKeys = info.filterValues { it.isNotEmpty() }.keys
        return info
    }

    override suspend fun readOnce(prev: RouterStatus): RouterStatus = HuaweiCpeCodec.mergeStatus(prev, readInfo(), lastLock)

    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus = readOnce(prev)

    override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        ensureLogin()
        val supported = prev.supported?.lteMask ?: HuaweiCpeCodec.DEFAULT_BANDS
        val all = BandMask.isAll(mask, supported)
        val csv = if (all) "all" else BandMask.bands(mask).joinToString(",")
        val hex = BandMask.hex(if (all) BandMask.ALL else mask)
        val t = System.currentTimeMillis().toString()
        val candidates = listOf(
            listOf("page" to "lte_band.asp", "action" to "save", "lte_band" to hex, "time" to t),
            listOf("page" to "network_setting.asp", "action" to "set_lte_band", "band" to csv, "time" to t),
            listOf("page" to "command.asp", "action" to "lte_band_lock", "band" to csv, "time" to t),
        )
        for (c in candidates) {
            val r = runCatching { post(c) }.getOrNull() ?: continue
            if (r.code == 200 && r.body.isNotBlank() && HuaweiCpeCodec.isSuccess(r.body)) {
                lastLock = if (all) BandMask.ALL else mask
                val updated = runCatching { readOnce(prev) }.getOrDefault(prev)
                return ActionResult(true, "Router accepted the change (Beta, verify the serving band)") to updated
            }
        }
        return ActionResult(
            false,
            "B2368 band lock endpoint is not confirmed yet. Copy diagnostics in Setup and send them so support can be finished.",
        ) to prev
    }

    override suspend fun setMode(mode: NetMode, prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        ActionResult(false, "Network mode is not supported on Huawei eCPE Web") to prev

    override suspend fun scanCells(): Pair<List<ScanCell>, String> =
        emptyList<ScanCell>() to "Cell scan is not supported on Huawei eCPE Web"

    override fun previewBandSwitch(mask: ULong): String = "POST ${HuaweiCpeCodec.CGI} (LTE bands ${BandMask.bands(mask).joinToString("+") { "B$it" }}, Beta)"
    override fun previewModeSwitch(mode: NetMode): String = "Not supported on Huawei eCPE Web"
    override fun previewScan(): String = "Not supported on Huawei eCPE Web"

    override fun diagnostics(): String = buildString {
        appendLine("Backend: Huawei eCPE Web B2368/B2338 (Beta)")
        appendLine("Endpoint: $scheme://$host:$port${HuaweiCpeCodec.CGI} (loggedIn=$loggedIn, csrf=${csrf != null})")
        appendLine("Keys: ${if (lastKeys.isEmpty()) "--" else lastKeys.sorted().joinToString(", ")}")
        appendLine("Recent requests:")
        log.forEach { appendLine("  $it") }
    }.trimEnd()

    override fun close() {
        http.clearCookies()
        loggedIn = false
        csrf = null
    }

    private fun rsa(pem: String, text: String): String {
        val der = Base64.getMimeDecoder().decode(
            pem.replace(Regex("-----[A-Z ]+-----"), "").replace("\\n", "").filterNot { it.isWhitespace() },
        )
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, key) }
        return Base64.getEncoder().encodeToString(cipher.doFinal(text.encodeToByteArray()))
    }

    private fun form(pairs: List<Pair<String, String>>): String = pairs.joinToString("&") { (k, v) ->
        "${URLEncoder.encode(k, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
    }

    companion object {
        suspend fun probe(host: String, port: Int, timeoutMs: Int = 1_200): Boolean = runCatching {
            val scheme = if (port == 80 || port == 8080) "http" else "https"
            val http = LanHttpClient(host, port, connectTimeoutMs = timeoutMs, readTimeoutMs = timeoutMs, scheme = scheme)
            val r = http.get(HuaweiCpeCodec.PUBKEY, mapOf("X-Requested-With" to "XMLHttpRequest"))
            r.code == 200 && HuaweiCpeCodec.parsePubKey(r.body) != null
        }.getOrDefault(false)
    }
}
