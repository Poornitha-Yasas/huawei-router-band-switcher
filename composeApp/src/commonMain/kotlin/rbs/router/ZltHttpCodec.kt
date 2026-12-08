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
    val PROBE_KEYS = listOf("modem_main_state", "network_type", "loginfo", "tz_change_theme", "hardware_version")
    val STATUS_KEYS = listOf(
        "rsrp", "rsrq", "sinr", "rssi", "lte_rsrp", "lte_rsrq", "lte_rssi", "lte_sinr", "lte_snr", "snr",
        "phy_cell_id", "lte_pci", "pci", "nv_pci", "nv_arfcn", "uarfcnlte", "lte_earfcn", "earfcn", "dl_earfcn",
        "lte_band", "band", "current_band", "cell_id", "lte_ci", "enode_id", "lac_code", "tac", "ngbr_cell_info",
        "network_type", "network_provider", "plmn", "lte_plmn", "modem_main_state", "signalbar",
        "bearer_preference", "net_select", "current_network_mode", "lte_band_lock", "band_selection", "lock_band",
        "tz_lte_band_lock", "lte_support_band", "support_lte_band", "tz_band_lock_list",
        "tz_lock_wcdma_band", "tz_lock_tds_band", "tz_real_version", "wa_inner_version",
        "sw_version", "hardware_version", "model_name", "board_type", "platform_version", "loginfo",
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

    fun parseTzLockBand(map: Map<String, String>): Pair<ULong?, ULong?> {
        val bandEntries = map.entries.mapNotNull { (k, v) ->
            if (!k.startsWith("band") || k == "band_state") return@mapNotNull null
            val num = k.removePrefix("band").toIntOrNull()?.takeIf { it in 1..64 } ?: return@mapNotNull null
            num to v.trim()
        }
        if (bandEntries.isEmpty()) return null to null
        val supported = bandEntries.filter { it.second == "0" || it.second == "1" }.map { it.first }
        val checked = bandEntries.filter { it.second == "1" }.map { it.first }
        val supMask = if (supported.isNotEmpty()) BandMask.mask(supported) else null
        val lockMask = if (map["band_state"].equals("yes", ignoreCase = true) && checked.isNotEmpty()) {
            BandMask.mask(checked)
        } else {
            BandMask.ALL
        }
        return lockMask to supMask
    }

    /** Formats a Tozed `band_list` byte-array CSV (LSB byte first) + `zeact` flag matching `js/adm/frequency.js`. */
    fun formatTzBandList(mask: ULong, supported: ULong, byteCount: Int = 8): Pair<String, Int> {
        val effective = if (BandMask.isAll(mask, supported)) {
            if (supported != 0uL) supported else DEFAULT_BANDS
        } else {
            mask and (if (supported != 0uL) supported else BandMask.ALL)
        }
        val bytes = IntArray(byteCount.coerceAtLeast(8))
        for (b in BandMask.bands(effective)) {
            val bit = b - 1
            val byteIdx = bit / 8
            if (byteIdx < bytes.size) {
                bytes[byteIdx] = bytes[byteIdx] or (1 shl (bit % 8))
            }
        }
        val csv = bytes.joinToString(",")
        val bits = CharArray(bytes.size * 8) { idx ->
            val fromRight = bytes.size * 8 - 1 - idx
            if ((bytes[fromRight / 8] and (1 shl (fromRight % 8))) != 0) '1' else '0'
        }.concatToString()
        val fddTail = bits.substring((bits.length - 25).coerceAtLeast(0))
        val tddSlice = if (bits.length >= 43) bits.substring(bits.length - 43, bits.length - 32) else ""
        val hasFdd = '1' in fddTail
        val hasTdd = '1' in tddSlice
        val zeact = when {
            !hasFdd -> 0
            hasTdd -> 2
            else -> 1
        }
        return csv to zeact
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
            t.contains("5g") || t == "08" -> NetMode.NR
            t.contains("lte") || t == "4g" || t == "03" -> NetMode.LTE
            t.contains("wcdma") || t == "td_w" || t == "3g" || t == "02" -> NetMode.WCDMA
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

    fun mergeStatus(
        prev: RouterStatus,
        map: Map<String, String>,
        tzLockMap: Map<String, String> = emptyMap(),
    ): RouterStatus {
        fun first(vararg keys: String): String? = keys.firstNotNullOfOrNull { k -> map[k]?.trim()?.takeIf { it.isNotEmpty() } }
        val rsrp = first("lte_rsrp", "rsrp")?.let { numIntRegex.find(it)?.value?.toIntOrNull() }
        val rsrq = first("lte_rsrq", "rsrq")?.let { numDoubleRegex.find(it)?.value?.toDoubleOrNull() }
        val rssi = first("lte_rssi", "rssi")?.let { numIntRegex.find(it)?.value?.toIntOrNull() }
        val sinr = first("lte_sinr", "lte_snr", "sinr", "snr")?.let { numDoubleRegex.find(it)?.value?.toDoubleOrNull() }
        val band = first("lte_band", "band", "current_band")?.let { numIntRegex.find(it)?.value?.toIntOrNull() }
        val earfcn = first("lte_earfcn", "dl_earfcn", "earfcn", "uarfcnlte", "nv_arfcn")?.let { numIntRegex.find(it)?.value?.toIntOrNull() }
        val pci = first("phy_cell_id", "lte_pci", "pci", "nv_pci")?.let { numIntRegex.find(it)?.value?.toIntOrNull() } ?: -1
        val tac = first("lac_code", "tac")?.let { s -> s.toIntOrNull() ?: s.removePrefix("0x").toIntOrNull(16) } ?: -1
        val cellId = first("cell_id", "lte_ci")?.let { s -> s.toLongOrNull() ?: s.removePrefix("0x").toLongOrNull(16) }
        val netType = first("network_type") ?: if (rsrp != null || band != null) "LTE" else prev.snapshot?.signal?.rat ?: "NOSERVICE"
        val plmn = first("plmn", "lte_plmn", "network_provider") ?: prev.operator?.plmn.orEmpty()

        val signal = if (rsrp != null || rssi != null || sinr != null || rsrq != null || netType != "NOSERVICE") {
            Signal(rat = netType.uppercase(), rssi = rssi, rsrp = rsrp, sinr = sinr, rsrq = rsrq)
        } else {
            prev.snapshot?.signal
        }
        val freq = if (band != null) {
            Freq(sysMode = 6, band = band, dlEarfcn = earfcn ?: 0, dlMhz = 0.0, dlBwMhz = 0.0, ulEarfcn = 0, ulMhz = 0.0, ulBwMhz = 0.0)
        } else {
            prev.snapshot?.freq
        }
        val cell = if (cellId != null || pci >= 0) {
            Cell(plmn = plmn, ci = cellId ?: 0L, pci = pci, tac = tac)
        } else {
            prev.snapshot?.cell
        }
        val sys = if (signal != null && signal.rat != "NOSERVICE") {
            SysInfo(2, 3, 0, 1, 6, netType.uppercase(), 101, netType.uppercase())
        } else {
            prev.snapshot?.sys
        }

        val bearer = first("bearer_preference", "net_select", "current_network_mode")
        val modeCode = modeFromZlt(bearer)?.code ?: "00"
        val (tzLock, tzSup) = parseTzLockBand(tzLockMap)
        val lockRaw = first("lte_band_lock", "band_selection", "lock_band", "tz_lte_band_lock")
        val lockMask = tzLock ?: parseBandSpec(lockRaw) ?: prev.cfg?.lteMask ?: BandMask.ALL
        val supRaw = first("lte_support_band", "support_lte_band", "tz_band_lock_list")
        val supMask = tzSup ?: parseBandSpec(supRaw)?.takeIf { it != 0uL && it != BandMask.ALL } ?: prev.supported?.lteMask ?: DEFAULT_BANDS

        return prev.copy(
            snapshot = SnapshotHolder.merge(prev.snapshot, signal, freq, cell, sys, prev.snapshot?.radio),
            operator = first("network_provider", "plmn", "lte_plmn")?.let { Operator(0, it, 7) } ?: prev.operator,
            cfg = SysCfg(acqOrder = modeCode, band = BandMask.hex(supMask), roam = 0, srvDomain = 2, lteMask = lockMask),
            supported = SupportedCfg(listOf("00", "01", "02", "03"), supMask),
            model = first("model_name", "hardware_version", "board_type", "platform_version") ?: prev.model,
            firmware = first("tz_real_version", "wa_inner_version", "sw_version") ?: prev.firmware,
        )
    }

    fun isSuccessResult(raw: String): Boolean {
        val m = parseJsonMap(raw)
        val r = m["result"]?.trim()?.lowercase() ?: return false
        return r == "success" || r == "0" || r == "4" || r == "ok"
    }
}
