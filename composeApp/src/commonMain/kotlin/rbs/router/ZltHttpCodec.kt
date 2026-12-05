package rbs.router

import rbs.at.BandMask
import rbs.model.Cell
import rbs.model.Freq
import rbs.model.NetMode
import rbs.model.Operator
import rbs.model.Signal
import rbs.model.SupportedCfg
import rbs.model.SysCfg
import rbs.model.SysInfo

enum class ZltEndpointFamily(val getPath: String, val setPath: String) {
    GOFORM("/goform/goform_get_cmd_process", "/goform/goform_set_cmd_process"),
    REQPROC("/reqproc/proc_get", "/reqproc/proc_post"),
}

object ZltHttpCodec {
    val DEFAULT_BANDS: ULong = BandMask.mask(listOf(1, 3, 5, 7, 8, 20, 28, 38, 40, 41))
    val STATUS_KEYS = listOf(
        "lte_rsrp", "rsrp", "lte_rsrq", "rsrq", "lte_rssi", "rssi", "lte_sinr", "lte_snr", "sinr", "snr",
        "lte_pci", "pci", "lte_earfcn", "earfcn", "dl_earfcn", "lte_band", "band", "current_band",
        "cell_id", "lte_ci", "lac_code", "tac", "network_type", "network_provider", "plmn",
        "bearer_preference", "net_select", "lte_band_lock", "band_selection", "lock_band",
        "tz_lte_band_lock", "lte_support_band", "support_lte_band", "tz_band_lock_list",
        "wa_inner_version", "sw_version", "hardware_version", "model_name", "board_type", "loginfo",
    )

    private val numIntRegex = Regex("-?\\d+")
    private val numDoubleRegex = Regex("-?\\d+(?:\\.\\d+)?")

    fun parseJsonMap(raw: String): Map<String, String> {
        val text = raw.trim()
        if (!text.startsWith("{") || !text.endsWith("}")) return emptyMap()
        val out = LinkedHashMap<String, String>()
        var i = 1
        fun skipWs() {
            while (i < text.length && text[i].isWhitespace()) i++
        }
        fun readQuoted(): String? {
            if (i >= text.length || text[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < text.length) {
                val c = text[i++]
                when (c) {
                    '\\' -> if (i < text.length) {
                        val esc = text[i++]
                        when (esc) {
                            '"', '\\', '/' -> sb.append(esc)
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            else -> sb.append(esc)
                        }
                    }
                    '"' -> return sb.toString()
                    else -> sb.append(c)
                }
            }
            return null
        }
        fun readBare(): String {
            val start = i
            while (i < text.length && text[i] != ',' && text[i] != '}') i++
            return text.substring(start, i).trim()
        }
        while (i < text.length - 1) {
            skipWs()
            if (text[i] == '}') break
            val key = readQuoted() ?: break
            skipWs()
            if (i >= text.length || text[i] != ':') break
            i++
            skipWs()
            val value = if (i < text.length && text[i] == '"') {
                readQuoted().orEmpty()
            } else if (i < text.length && (text[i] == '{' || text[i] == '[')) {
                val open = text[i]
                val close = if (open == '{') '}' else ']'
                val start = i
                var depth = 0
                var inQuote = false
                while (i < text.length) {
                    val ch = text[i++]
                    if (ch == '"' && text.getOrNull(i - 2) != '\\') inQuote = !inQuote
                    else if (!inQuote && ch == open) depth++
                    else if (!inQuote && ch == close) {
                        depth--
                        if (depth == 0) break
                    }
                }
                text.substring(start, i)
            } else {
                val bare = readBare()
                if (bare == "null") "" else bare
            }
            out[key] = value
            skipWs()
            if (i < text.length && text[i] == ',') i++
        }
        return out
    }

    fun parseBandSpec(raw: String?): ULong? {
        val t = raw?.trim()?.trim('"')?.takeIf { it.isNotEmpty() } ?: return null
        if (t.equals("all", ignoreCase = true) || t.equals("auto", ignoreCase = true) || t == "0") {
            return BandMask.ALL
        }
        if (',' in t || '+' in t || ' ' in t || t.startsWith("B", ignoreCase = true)) {
            val bands = numIntRegex.findAll(t).mapNotNull { it.value.toIntOrNull() }.filter { it in 1..64 }.toList()
            if (bands.isNotEmpty()) return BandMask.mask(bands)
        }
        val cleanHex = t.removePrefix("0x").removePrefix("0X")
        if (cleanHex.any { it in 'a'..'f' || it in 'A'..'F' } || cleanHex.length >= 4) {
            return BandMask.parse(cleanHex)
        }
        val single = t.toIntOrNull()?.takeIf { it in 1..64 }
        return if (single != null) BandMask.mask(listOf(single)) else BandMask.parse(cleanHex)
    }

    fun formatBandList(mask: ULong, supported: ULong): String =
        if (BandMask.isAll(mask, supported)) {
            BandMask.bands(if (supported == 0uL) DEFAULT_BANDS else supported).joinToString(",")
        } else {
            BandMask.effective(mask, if (supported == 0uL) BandMask.ALL else supported).joinToString(",")
        }

    fun modeFromZlt(raw: String?): NetMode? {
        val t = raw?.trim()?.lowercase() ?: return null
        return when {
            t.contains("auto") || t == "wl_and_wcdma" || t == "00" -> NetMode.AUTO
            t.contains("lte") || t == "4g" || t == "03" -> NetMode.LTE
            t.contains("wcdma") || t == "3g" || t == "02" -> NetMode.WCDMA
            t.contains("gsm") || t == "2g" || t == "01" -> NetMode.GSM
            else -> null
        }
    }

    fun toBearerPreference(mode: NetMode): String = when (mode) {
        NetMode.AUTO -> "NETWORK_auto"
        NetMode.NR -> "Only_5G"
        NetMode.LTE -> "Only_LTE"
        NetMode.WCDMA -> "Only_WCDMA"
        NetMode.GSM -> "Only_GSM"
    }

    fun mergeStatus(prev: RouterStatus, map: Map<String, String>): RouterStatus {
        fun first(vararg keys: String): String? = keys.firstNotNullOfOrNull { k -> map[k]?.trim()?.takeIf { it.isNotEmpty() } }
        val rsrp = first("lte_rsrp", "rsrp")?.let { numIntRegex.find(it)?.value?.toIntOrNull() }
        val rsrq = first("lte_rsrq", "rsrq")?.let { numDoubleRegex.find(it)?.value?.toDoubleOrNull() }
        val rssi = first("lte_rssi", "rssi")?.let { numIntRegex.find(it)?.value?.toIntOrNull() }
        val sinr = first("lte_sinr", "lte_snr", "sinr", "snr")?.let { numDoubleRegex.find(it)?.value?.toDoubleOrNull() }
        val band = first("lte_band", "band", "current_band")?.let { numIntRegex.find(it)?.value?.toIntOrNull() }
        val earfcn = first("lte_earfcn", "dl_earfcn", "earfcn")?.let { numIntRegex.find(it)?.value?.toIntOrNull() }
        val pci = first("lte_pci", "pci")?.let { numIntRegex.find(it)?.value?.toIntOrNull() } ?: -1
        val tac = first("lac_code", "tac")?.let { s -> s.toIntOrNull() ?: s.removePrefix("0x").toIntOrNull(16) } ?: -1
        val cellId = first("cell_id", "lte_ci")?.let { s -> s.toLongOrNull() ?: s.removePrefix("0x").toLongOrNull(16) }
        val netType = first("network_type") ?: if (rsrp != null || band != null) "LTE" else prev.snapshot?.signal?.rat ?: "NOSERVICE"
        val plmn = first("plmn", "network_provider") ?: prev.operator?.plmn.orEmpty()

        val signal = if (rsrp != null || rssi != null || sinr != null || rsrq != null) {
            Signal(rat = netType.uppercase(), rssi = rssi, rsrp = rsrp, sinr = sinr, rsrq = rsrq)
        } else {
            prev.snapshot?.signal
        }
        val freq = if (band != null && earfcn != null) {
            Freq(sysMode = 6, band = band, dlEarfcn = earfcn, dlMhz = 0.0, dlBwMhz = 0.0, ulEarfcn = 0, ulMhz = 0.0, ulBwMhz = 0.0)
        } else {
            prev.snapshot?.freq
        }
        val cell = if (cellId != null) Cell(plmn = plmn, ci = cellId, pci = pci, tac = tac) else prev.snapshot?.cell
        val sys = if (signal != null && signal.rat != "NOSERVICE") {
            SysInfo(2, 3, 0, 1, 6, netType.uppercase(), 101, netType.uppercase())
        } else {
            prev.snapshot?.sys
        }

        val bearer = first("bearer_preference", "net_select")
        val modeCode = modeFromZlt(bearer)?.code ?: "00"
        val lockRaw = first("lte_band_lock", "band_selection", "lock_band", "tz_lte_band_lock")
        val lockMask = parseBandSpec(lockRaw) ?: BandMask.ALL
        val supRaw = first("lte_support_band", "support_lte_band", "tz_band_lock_list")
        val supMask = parseBandSpec(supRaw)?.takeIf { it != 0uL && it != BandMask.ALL } ?: DEFAULT_BANDS

        return prev.copy(
            snapshot = SnapshotHolder.merge(prev.snapshot, signal, freq, cell, sys, prev.snapshot?.radio),
            operator = first("network_provider", "plmn")?.let { Operator(0, it, 7) } ?: prev.operator,
            cfg = SysCfg(acqOrder = modeCode, band = BandMask.hex(supMask), roam = 0, srvDomain = 2, lteMask = lockMask),
            supported = SupportedCfg(listOf("00", "01", "02", "03"), supMask),
            model = first("model_name", "hardware_version", "board_type") ?: prev.model,
            firmware = first("wa_inner_version", "sw_version") ?: prev.firmware,
        )
    }

    fun isSuccessResult(raw: String): Boolean {
        val m = parseJsonMap(raw)
        val r = m["result"]?.trim()?.lowercase() ?: return false
        return r == "success" || r == "0" || r == "ok"
    }
}
