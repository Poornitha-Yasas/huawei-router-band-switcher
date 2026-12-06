package rbs.router

import rbs.at.BandMask
import rbs.model.SupportedCfg

object HuaweiCpeCodec {
    const val CGI = "/cgi-bin/sysconf.cgi"
    const val STATUS_PAGE = "$CGI?page=status_modem_status.asp"
    const val LOGIN_STATE = "$CGI?page=status.asp&action=update_index_status"
    const val PUBKEY = "$CGI?page=status.asp&action=get_pubkey"
    const val LOGIN_CSRF = "$CGI?page=login.asp&action=get_csrf_token_file"
    const val SESSION_CSRF = "$CGI?page=status.asp&action=get_csrf_token"

    val DEFAULT_BANDS: ULong = BandMask.mask(listOf(1, 3, 7, 8, 20, 38, 40, 41, 42, 43))

    private val tokenRegex = Regex("^[A-Za-z0-9]{16,128}$")

    fun extractObject(raw: String, key: String): String? {
        val k = raw.indexOf("\"$key\"")
        if (k < 0) return null
        val start = raw.indexOf('{', k)
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var i = start
        while (i < raw.length) {
            val c = raw[i]
            if (inStr) {
                if (c == '\\') i++ else if (c == '"') inStr = false
            } else when (c) {
                '"' -> inStr = true
                '{' -> depth++
                '}' -> if (--depth == 0) return raw.substring(start, i + 1)
            }
            i++
        }
        return null
    }

    fun parseModemInfo(raw: String): Map<String, String> {
        val obj = extractObject(raw, "modem_info") ?: raw
        return ZltHttpCodec.parseJsonMap(obj)
    }

    fun parsePubKey(raw: String): Pair<String, String>? {
        val m = ZltHttpCodec.parseJsonMap(raw)
        val key = m["pubkey"]?.takeIf { it.isNotBlank() } ?: return null
        val otp = m["otp"].orEmpty()
        return key to otp
    }

    fun parseToken(raw: String): String? = raw.trim().trim('"').takeIf { tokenRegex.matches(it) }

    fun isLoggedIn(raw: String): Boolean =
        ZltHttpCodec.parseJsonMap(raw)["session"]?.equals("pass", ignoreCase = true) == true

    fun isSuccess(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty()) return true
        val m = ZltHttpCodec.parseJsonMap(t)
        val r = (m["result"] ?: m["status"] ?: m["ret"])?.lowercase() ?: return false
        return r == "ok" || r == "success" || r == "0" || r == "pass"
    }

    fun mergeStatus(prev: RouterStatus, info: Map<String, String>, lockMask: ULong?): RouterStatus {
        val m = info.toMutableMap()
        info["op_name"]?.let { m.putIfAbsent("network_provider", it) }
        info["enb_id"]?.let { m.putIfAbsent("enode_id", it) }
        if (info["rat"] == "7" || info["band"] != null) m.putIfAbsent("network_type", "LTE")
        val st = ZltHttpCodec.mergeStatus(prev, m)
        val sup = prev.supported?.lteMask?.takeIf { it != ZltHttpCodec.DEFAULT_BANDS } ?: DEFAULT_BANDS
        return st.copy(
            supported = SupportedCfg(listOf("00", "03"), sup),
            cfg = st.cfg?.copy(band = BandMask.hex(sup), lteMask = lockMask ?: prev.cfg?.lteMask ?: BandMask.ALL),
            model = info["model_name"] ?: info["device_name"] ?: prev.model ?: "Huawei eCPE",
            firmware = info["sw_version"] ?: info["software_version"] ?: prev.firmware,
        )
    }
}
