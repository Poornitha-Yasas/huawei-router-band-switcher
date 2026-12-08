package rbs.router

import rbs.at.BandMask
import rbs.at.NrBandMask
import rbs.model.NetMode
import rbs.model.ScanCell
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class HuaweiHttpBackend(
    private val host: String,
    private val port: Int,
    private val username: String,
    private val password: String,
) : RouterBackend {
    private val http = LanHttpClient(host, port)
    private val rng = SecureRandom()
    private var token: String? = null
    private var loggedIn = false
    private var usedScram = false
    private var supports5g = false
    private var hasNrBandEndpoint = false
    private var lastModel: String? = null
    private var lastFirmware: String? = null

    override val capabilities: RouterCapabilities
        get() = RouterCapabilities(
            canLockBands = true,
            canLockNrBands = supports5g,
            canSetMode = true,
            canScanCells = false,
            isBeta = true,
            backendLabel = if (supports5g) "Huawei 5G Web" else "Huawei Web",
            detail = "http://$host:$port",
        )

    private fun applySesTok(parsed: HuaweiSesTok) {
        parsed.sessionCookie?.let { raw ->
            val clean = raw.removePrefix("SessionID=").trim()
            if (clean.isNotEmpty()) http.setCookie("SessionID", clean)
        }
        token = parsed.token
    }

    private fun captureToken(resp: HttpResponse) {
        val next = resp.header("__RequestVerificationTokenone")
            ?: resp.header("__RequestVerificationToken")
            ?: resp.header("__RequestVerificationTokentwo")
        if (!next.isNullOrBlank()) token = next.trim()
    }

    private suspend fun refreshToken(): String {
        val resp = http.get("/api/webserver/SesTokInfo")
        val parsed = if (resp.code == 200) HuaweiHttpCodec.parseSesTok(resp.body) else null
        if (parsed != null) {
            applySesTok(parsed)
            return parsed.token
        }
        // Newer 5G HiLink firmware (e.g. E6888/H112/H122) sets SessionID on "/" and serves /api/webserver/token.
        runCatching { http.get("/") }
        val tokResp = http.get("/api/webserver/token")
        val tokParsed = HuaweiHttpCodec.parseSesTok(tokResp.body)
            ?: throw IllegalStateException("Not a Huawei HiLink web endpoint")
        applySesTok(tokParsed)
        return tokParsed.token
    }

    private suspend fun ensureLogin(force: Boolean = false) {
        if (!force && loggedIn) return
        val tok = refreshToken()
        val stateResp = http.get("/api/user/state-login")
        val loginState = HuaweiHttpCodec.parseLoginState(stateResp.body)
        if (loginState.loggedIn) {
            loggedIn = true
            return
        }
        if (password.isBlank()) return
        val user = username.ifBlank { "admin" }
        if (loginState.externPasswordType == 1) {
            loginScram(user, password, tok)
            return
        }
        val err = loginLegacy(user, password, tok, loginState.passwordType)
        if (err != null) {
            if (err.code == 100002 || err.code == 108006) {
                val scramResult = runCatching { loginScram(user, password, token ?: refreshToken()) }
                if (scramResult.isSuccess) return
            }
            loggedIn = false
            throw IllegalStateException(formatError(err))
        }
        loggedIn = true
    }

    private suspend fun loginLegacy(user: String, pw: String, tok: String, pwType: Int): HuaweiApiError? {
        val xml = HuaweiHttpCodec.buildLoginXml(
            username = user,
            password = pw,
            token = tok,
            passwordType = pwType,
            sha256Hex = ::sha256Hex,
            base64 = ::toBase64,
        )
        val resp = http.post(
            "/api/user/login",
            xml,
            contentType = "application/x-www-form-urlencoded; charset=UTF-8",
            headers = mapOf("__RequestVerificationToken" to tok, "X-Requested-With" to "XMLHttpRequest"),
        )
        captureToken(resp)
        return HuaweiHttpCodec.parseError(resp.body)
    }

    private suspend fun loginScram(user: String, pw: String, initialToken: String) {
        val nonceBytes = ByteArray(32).also { rng.nextBytes(it) }
        val firstNonce = nonceBytes.joinToString("") { "%02x".format(it) }
        val challengeXml = HuaweiHttpCodec.buildChallengeLoginXml(user, firstNonce)
        val challengeResp = http.post(
            "/api/user/challenge_login",
            challengeXml,
            contentType = "application/x-www-form-urlencoded; charset=UTF-8",
            headers = mapOf("__RequestVerificationToken" to initialToken, "X-Requested-With" to "XMLHttpRequest"),
        )
        captureToken(challengeResp)
        HuaweiHttpCodec.parseError(challengeResp.body)?.let { throw IllegalStateException(formatError(it)) }
        val challenge = HuaweiHttpCodec.parseChallengeResponse(challengeResp.body)
            ?: throw IllegalStateException("Router did not return SCRAM challenge parameters")

        val clientProof = HuaweiHttpCodec.computeScramClientProof(
            password = pw,
            firstNonce = firstNonce,
            challenge = challenge,
            pbkdf2HmacSha256 = ::pbkdf2HmacSha256,
            hmacSha256 = ::hmacSha256,
            sha256 = ::sha256Bytes,
        )
        val authTok = token ?: initialToken
        val authResp = http.post(
            "/api/user/authentication_login",
            HuaweiHttpCodec.buildAuthLoginXml(clientProof, challenge.serverNonce),
            contentType = "application/x-www-form-urlencoded; charset=UTF-8",
            headers = mapOf("__RequestVerificationToken" to authTok, "X-Requested-With" to "XMLHttpRequest"),
        )
        captureToken(authResp)
        HuaweiHttpCodec.parseError(authResp.body)?.let { throw IllegalStateException(formatError(it)) }
        usedScram = true
        loggedIn = true
    }

    private suspend fun getXml(path: String, allowAuthRetry: Boolean = true): String {
        if (token == null) refreshToken()
        var resp = http.get(path)
        var err = HuaweiHttpCodec.parseError(resp.body)
        if (err != null && allowAuthRetry && err.code in AUTH_OR_TOKEN_ERRORS) {
            ensureLogin(force = true)
            resp = http.get(path)
            err = HuaweiHttpCodec.parseError(resp.body)
        }
        if (err != null) {
            if (err.code == 100002) return ""
            throw IllegalStateException(formatError(err))
        }
        return if (resp.code == 404) "" else resp.body
    }

    private suspend fun postXml(path: String, xml: String): HttpResponse {
        ensureLogin()
        val tok = token ?: refreshToken()
        var resp = http.post(
            path,
            xml,
            contentType = "application/x-www-form-urlencoded; charset=UTF-8",
            headers = mapOf(
                "__RequestVerificationToken" to tok,
                "X-Requested-With" to "XMLHttpRequest",
            ),
        )
        captureToken(resp)
        var err = HuaweiHttpCodec.parseError(resp.body)
        if (err != null && err.code in AUTH_OR_TOKEN_ERRORS) {
            ensureLogin(force = true)
            val newTok = token ?: refreshToken()
            resp = http.post(
                path,
                xml,
                contentType = "application/x-www-form-urlencoded; charset=UTF-8",
                headers = mapOf(
                    "__RequestVerificationToken" to newTok,
                    "X-Requested-With" to "XMLHttpRequest",
                ),
            )
            captureToken(resp)
            err = HuaweiHttpCodec.parseError(resp.body)
        }
        if (err != null) throw IllegalStateException(formatError(err))
        return resp
    }

    override suspend fun readOnce(prev: RouterStatus): RouterStatus {
        var st = prev
        val info = getXml("/api/device/information")
        if (info.isNotEmpty()) st = HuaweiHttpCodec.mergeInfo(st, info)
        val list = getXml("/api/net/net-mode-list")
        if (list.isNotEmpty()) st = HuaweiHttpCodec.mergeNetModeList(st, list)
        val nrBand = runCatching { getXml("/api/net/nr-band") }.getOrDefault("")
        if (nrBand.isNotEmpty() && nrBand.contains("NRBand", ignoreCase = true)) {
            hasNrBandEndpoint = true
            st = HuaweiHttpCodec.mergeNrBand(st, nrBand)
        }
        updateFlags(st)
        lastModel = st.model ?: lastModel
        lastFirmware = st.firmware ?: lastFirmware
        return st
    }

    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus {
        var st = prev
        val signalXml = getXml("/api/device/signal")
        if (signalXml.isEmpty()) throw IllegalStateException("No signal telemetry from Huawei Web API")
        st = HuaweiHttpCodec.mergeSignal(st, signalXml)
        if (includeSlow) {
            val plmn = getXml("/api/net/current-plmn")
            if (plmn.isNotEmpty()) st = HuaweiHttpCodec.mergePlmn(st, plmn)
            val mode = getXml("/api/net/net-mode")
            if (mode.isNotEmpty()) st = HuaweiHttpCodec.mergeNetMode(st, mode)
            if (hasNrBandEndpoint) {
                val nrBand = runCatching { getXml("/api/net/nr-band") }.getOrDefault("")
                if (nrBand.isNotEmpty()) st = HuaweiHttpCodec.mergeNrBand(st, nrBand)
            }
        }
        updateFlags(st)
        return st
    }

    override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val netBand = prev.cfg?.band ?: "3FFFFFFF"
        val mode = if (supports5g && (prev.cfg?.acqOrder == "00" || prev.cfg?.acqOrder == "08")) "00" else "03"
        val xml = HuaweiHttpCodec.buildNetModeXml(mode, netBand, BandMask.hex(mask), prev.cfg?.nrRaw)
        return try {
            postXml("/api/net/net-mode", xml)
            val modeXml = getXml("/api/net/net-mode")
            val updated = if (modeXml.isNotEmpty()) HuaweiHttpCodec.mergeNetMode(prev, modeXml) else prev
            ActionResult(true, "Router accepted the change") to updated
        } catch (e: Throwable) {
            ActionResult(false, e.message ?: "Router rejected band change") to prev
        }
    }

    override suspend fun setNrBands(bands: Set<Int>, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val nrHex = if (NrBandMask.isAll(bands, prev.supported?.nrBands.orEmpty())) NrBandMask.ALL_HEX else NrBandMask.hex(bands)
        return try {
            if (hasNrBandEndpoint) {
                postXml("/api/net/nr-band", HuaweiHttpCodec.buildNrBandXml(nrHex))
            } else {
                val mode = prev.cfg?.acqOrder?.takeIf { it == "00" || it == "08" } ?: "00"
                val netBand = prev.cfg?.band ?: "3FFFFFFF"
                val lteBand = prev.cfg?.lteMask?.let { BandMask.hex(it) } ?: "7FFFFFFFFFFFFFFF"
                postXml("/api/net/net-mode", HuaweiHttpCodec.buildNetModeXml(mode, netBand, lteBand, nrHex))
            }
            val updated = if (hasNrBandEndpoint) {
                val xml = runCatching { getXml("/api/net/nr-band") }.getOrDefault("")
                if (xml.isNotEmpty()) HuaweiHttpCodec.mergeNrBand(prev, xml) else prev
            } else {
                val xml = runCatching { getXml("/api/net/net-mode") }.getOrDefault("")
                if (xml.isNotEmpty()) HuaweiHttpCodec.mergeNetMode(prev, xml) else prev
            }
            ActionResult(true, "Router accepted 5G NR band change") to updated
        } catch (e: Throwable) {
            ActionResult(false, e.message ?: "Router rejected 5G NR band change") to prev
        }
    }

    override suspend fun setMode(mode: NetMode, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val netBand = prev.cfg?.band ?: "3FFFFFFF"
        val lteBand = prev.cfg?.lteMask?.let { BandMask.hex(it) } ?: "7FFFFFFFFFFFFFFF"
        val xml = HuaweiHttpCodec.buildNetModeXml(mode.code, netBand, lteBand, prev.cfg?.nrRaw)
        return try {
            postXml("/api/net/net-mode", xml)
            val modeXml = getXml("/api/net/net-mode")
            val updated = if (modeXml.isNotEmpty()) HuaweiHttpCodec.mergeNetMode(prev, modeXml) else prev
            ActionResult(true, "Router accepted the change") to updated
        } catch (e: Throwable) {
            ActionResult(false, e.message ?: "Router rejected mode change") to prev
        }
    }

    override suspend fun scanCells(): Pair<List<ScanCell>, String> =
        emptyList<ScanCell>() to "Cell scan is not supported over Huawei Web HTTP"

    override fun previewBandSwitch(mask: ULong): String {
        val mode = if (supports5g) "00" else "03"
        return "POST /api/net/net-mode (NetworkMode=$mode, LTEBand=${BandMask.hex(mask)})"
    }

    override fun previewNrBandSwitch(bands: Set<Int>): String {
        val hex = NrBandMask.hex(bands)
        return if (hasNrBandEndpoint) "POST /api/net/nr-band (NRBand=$hex)" else "POST /api/net/net-mode (NRBand=$hex)"
    }

    override fun previewModeSwitch(mode: NetMode): String =
        "POST /api/net/net-mode (NetworkMode=${mode.code})"

    override fun previewScan(): String = "Not supported over Huawei Web HTTP"

    override fun diagnostics(): String = buildString {
        appendLine("Backend: ${if (supports5g) "Huawei 5G Web HTTP" else "Huawei Web HTTP"} (Beta)")
        appendLine("Endpoint: http://$host:$port")
        appendLine("Auth: ${if (password.isBlank()) "none" else if (usedScram) "SCRAM-SHA256" else "type=4/legacy"}")
        appendLine("5G NR: supported=$supports5g, nrBandEndpoint=$hasNrBandEndpoint")
        appendLine("Model: ${lastModel ?: "--"}")
        append("Firmware: ${lastFirmware ?: "--"}")
    }

    override fun close() {
        http.clearCookies()
        token = null
        loggedIn = false
    }

    private fun updateFlags(st: RouterStatus) {
        if ("08" in st.supported?.modes.orEmpty() ||
            st.supported?.nrBands?.isNotEmpty() == true ||
            st.snapshot?.nr != null ||
            st.cfg?.nrMask != null
        ) {
            supports5g = true
        }
    }

    private fun formatError(err: HuaweiApiError): String = when (err.code) {
        100003, 125002, 125003 -> if (password.isBlank()) {
            "Router web login required (enter password in Setup)"
        } else {
            "Router web session/auth rejected (${err.code})"
        }
        108001, 108002, 108006 -> "Wrong router username or password (${err.code})"
        108007 -> "Too many wrong logins. Wait a few minutes and try again (${err.code})"
        else -> "Router API error ${err.code}${err.message.takeIf { it.isNotEmpty() }?.let { ": $it" }.orEmpty()}"
    }

    private fun sha256Bytes(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    private fun sha256Hex(s: String): String =
        sha256Bytes(s.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    private fun pbkdf2HmacSha256(pw: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pw.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun toBase64(s: String): String =
        Base64.getEncoder().encodeToString(s.encodeToByteArray())

    companion object {
        private val AUTH_OR_TOKEN_ERRORS = setOf(100003, 125001, 125002, 125003)
    }
}
