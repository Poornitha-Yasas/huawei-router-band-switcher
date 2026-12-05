package rbs.router

import rbs.at.BandMask
import rbs.at.NrBandMask
import rbs.model.Cell
import rbs.model.Freq
import rbs.model.NetMode
import rbs.model.NrSignal
import rbs.model.Operator
import rbs.model.RadioDetail
import rbs.model.Signal
import rbs.model.Snapshot
import rbs.model.SupportedCfg
import rbs.model.SysCfg
import rbs.model.SysInfo

data class HuaweiSesTok(val sessionCookie: String?, val token: String)

data class HuaweiLoginState(
    val loggedIn: Boolean,
    val passwordType: Int,
    val externPasswordType: Int = 0,
)

data class HuaweiScramChallenge(
    val salt: String,
    val serverNonce: String,
    val iterations: Int,
    val modeSelected: Int,
    val newType: Int,
)

data class HuaweiApiError(val code: Int, val message: String)

object HuaweiHttpCodec {
    private val cdataRegex = Regex("^<!\\[CDATA\\[(.*)]]>$", setOf(RegexOption.DOT_MATCHES_ALL))
    private val numIntRegex = Regex("-?\\d+")
    private val numDoubleRegex = Regex("-?\\d+(?:\\.\\d+)?")

    fun tag(xml: String, name: String): String? {
        val r = Regex("<$name>(.*?)</$name>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val raw = r.find(xml)?.groupValues?.get(1)?.trim() ?: return null
        val inner = cdataRegex.find(raw)?.groupValues?.get(1)?.trim() ?: raw
        return decodeXmlEntities(inner)
    }

    private fun decodeXmlEntities(s: String): String {
        if ('&' !in s) return s
        return Regex("&#x([0-9a-fA-F]+);|&#(\\d+);|&(amp|lt|gt|quot|apos);").replace(s) { m ->
            val hex = m.groupValues[1]
            val dec = m.groupValues[2]
            when {
                hex.isNotEmpty() -> hex.toIntOrNull(16)?.toChar()?.toString() ?: m.value
                dec.isNotEmpty() -> dec.toIntOrNull()?.toChar()?.toString() ?: m.value
                else -> when (m.groupValues[3]) {
                    "amp" -> "&"
                    "lt" -> "<"
                    "gt" -> ">"
                    "quot" -> "\""
                    "apos" -> "'"
                    else -> m.value
                }
            }
        }
    }

    fun tags(xml: String, name: String): List<String> {
        val r = Regex("<$name>(.*?)</$name>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        return r.findAll(xml).map { m ->
            val raw = m.groupValues[1].trim()
            cdataRegex.find(raw)?.groupValues?.get(1)?.trim() ?: raw
        }.toList()
    }

    fun parseError(xml: String): HuaweiApiError? {
        if (!xml.contains("<error>", ignoreCase = true)) return null
        val code = tag(xml, "code")?.toIntOrNull() ?: return null
        val msg = tag(xml, "message").orEmpty()
        return HuaweiApiError(code, msg)
    }

    fun parseSesTok(xml: String): HuaweiSesTok? {
        val tok = tag(xml, "TokInfo") ?: tag(xml, "token") ?: return null
        val ses = tag(xml, "SesInfo")?.takeIf { it.isNotEmpty() }
        return HuaweiSesTok(ses, tok)
    }

    fun parseLoginState(xml: String): HuaweiLoginState {
        val state = tag(xml, "State")?.toIntOrNull() ?: -1
        val pwType = tag(xml, "password_type")?.toIntOrNull() ?: 4
        val extType = tag(xml, "extern_password_type")?.toIntOrNull() ?: 0
        return HuaweiLoginState(loggedIn = state == 0, passwordType = pwType, externPasswordType = extType)
    }

    fun buildLoginXml(
        username: String,
        password: String,
        token: String,
        passwordType: Int,
        sha256Hex: (String) -> String,
        base64: (String) -> String,
    ): String {
        val encoded = if (passwordType == 4) {
            val inner = base64(sha256Hex(password))
            base64(sha256Hex(username + inner + token))
        } else {
            base64(password)
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<request>" +
            "<Username>${escapeXml(username)}</Username>" +
            "<Password>${escapeXml(encoded)}</Password>" +
            "<password_type>$passwordType</password_type>" +
            "</request>"
    }

    fun buildChallengeLoginXml(username: String, firstNonce: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<request>" +
            "<username>${escapeXml(username)}</username>" +
            "<firstnonce>${escapeXml(firstNonce)}</firstnonce>" +
            "<mode>1</mode>" +
            "</request>"

    fun parseChallengeResponse(xml: String): HuaweiScramChallenge? {
        val salt = tag(xml, "salt")?.takeIf { it.isNotEmpty() } ?: return null
        val serverNonce = tag(xml, "servernonce")?.takeIf { it.isNotEmpty() } ?: return null
        val iterations = tag(xml, "iterations")?.toIntOrNull()?.coerceAtLeast(1) ?: 100
        val modeSelected = tag(xml, "modeselected")?.toIntOrNull() ?: 1
        val newType = tag(xml, "newType")?.toIntOrNull() ?: 0
        return HuaweiScramChallenge(salt, serverNonce, iterations, modeSelected, newType)
    }

    fun buildAuthLoginXml(clientProof: String, finalNonce: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<request>" +
            "<clientproof>${escapeXml(clientProof)}</clientproof>" +
            "<finalnonce>${escapeXml(finalNonce)}</finalnonce>" +
            "</request>"

    fun computeScramClientProof(
        password: String,
        firstNonce: String,
        challenge: HuaweiScramChallenge,
        pbkdf2HmacSha256: (password: String, salt: ByteArray, iterations: Int) -> ByteArray,
        hmacSha256: (key: ByteArray, data: ByteArray) -> ByteArray,
        sha256: (data: ByteArray) -> ByteArray,
    ): String {
        val saltBytes = hexToBytes(challenge.salt)
        val salted = pbkdf2HmacSha256(password, saltBytes, challenge.iterations)
        val clientKey = hmacSha256("Client Key".encodeToByteArray(), salted)
        val storedKey = sha256(clientKey)
        val authMessage = "$firstNonce,${challenge.serverNonce},${challenge.serverNonce}".encodeToByteArray()
        val clientSignature = hmacSha256(authMessage, storedKey)
        val proof = ByteArray(clientKey.size) { i -> (clientKey[i].toInt() xor clientSignature[i].toInt()).toByte() }
        return proof.joinToString("") { b ->
            val v = b.toInt() and 0xFF
            "${HEX_CHARS[v ushr 4]}${HEX_CHARS[v and 0x0F]}"
        }
    }

    fun buildNetModeXml(
        networkMode: String,
        networkBand: String,
        lteBand: String,
        nrBand: String? = null,
    ): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><request>")
        append("<NetworkMode>${escapeXml(networkMode)}</NetworkMode>")
        append("<NetworkBand>${escapeXml(networkBand)}</NetworkBand>")
        append("<LTEBand>${escapeXml(lteBand)}</LTEBand>")
        if (!nrBand.isNullOrBlank()) append("<NRBand>${escapeXml(nrBand)}</NRBand>")
        append("</request>")
    }

    fun buildNrBandXml(nrBand: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><request><NRBand>${escapeXml(nrBand)}</NRBand></request>"

    fun mergeSignal(prev: RouterStatus, xml: String): RouterStatus {
        val lteRsrp = parseFirstInt(tag(xml, "rsrp"))
        val lteRsrq = parseFirstDouble(tag(xml, "rsrq"))
        val lteRssi = parseFirstInt(tag(xml, "rssi"))
        val lteSinr = parseFirstDouble(tag(xml, "sinr"))
        val rscp = parseFirstInt(tag(xml, "rscp"))
        val ecio = parseFirstDouble(tag(xml, "ecio"))
        val band = parseFirstInt(tag(xml, "band"))
        val earfcnText = tag(xml, "earfcn").orEmpty()
        val dlEarfcn = parseTaggedInt(earfcnText, "DL") ?: parseFirstInt(earfcnText)
        val ulEarfcn = parseTaggedInt(earfcnText, "UL") ?: 0
        val dlBw = parseFirstDouble(tag(xml, "dlbandwidth")) ?: 0.0
        val ulBw = parseFirstDouble(tag(xml, "ulbandwidth")) ?: 0.0
        val dlMhz = parseFirstDouble(tag(xml, "ltedlfreq") ?: tag(xml, "dlfrequency")) ?: 0.0
        val ulMhz = parseFirstDouble(tag(xml, "lteulfreq") ?: tag(xml, "ulfrequency")) ?: 0.0
        val pci = parseFirstInt(tag(xml, "pci")) ?: -1
        val tac = parseFirstInt(tag(xml, "tac")) ?: -1
        val cellId = parseCellId(tag(xml, "cell_id"))
        val plmn = tag(xml, "plmn") ?: prev.operator?.plmn.orEmpty()

        val nrRsrp = parseFirstInt(tag(xml, "nrrsrp"))
        val nrRsrq = parseFirstDouble(tag(xml, "nrrsrq"))
        val nrSinr = parseFirstDouble(tag(xml, "nrsinr"))
        val nrBand = parseFirstInt(tag(xml, "nrband"))
        val nrArfcn = parseTaggedInt(tag(xml, "nrearfcn") ?: tag(xml, "nrarfcn").orEmpty(), "DL")
            ?: parseFirstInt(tag(xml, "nrearfcn") ?: tag(xml, "nrarfcn"))
        val nrPci = parseFirstInt(tag(xml, "nrpci"))
        val nrDlBw = parseFirstDouble(tag(xml, "nrdlbandwidth"))
        val nrSignal = if (nrRsrp != null || nrSinr != null || nrRsrq != null || nrBand != null || nrArfcn != null) {
            NrSignal(nrRsrp, nrRsrq, nrSinr, nrBand, nrArfcn, nrPci, nrDlBw)
        } else {
            null
        }

        val rsrp = lteRsrp ?: nrRsrp
        val rsrq = lteRsrq ?: nrRsrq
        val sinr = lteSinr ?: nrSinr
        val rat = when {
            nrSignal != null && lteRsrp != null -> "5G NSA"
            nrSignal != null -> "5G NR"
            lteRsrp != null || band != null || dlEarfcn != null -> "LTE"
            rscp != null || ecio != null -> "WCDMA"
            lteRssi != null -> "GSM"
            else -> prev.snapshot?.signal?.rat ?: "NOSERVICE"
        }
        val signal = if (rsrp != null || lteRssi != null || sinr != null || rsrq != null || rscp != null) {
            Signal(rat = rat, rssi = lteRssi, rsrp = rsrp, sinr = sinr, rsrq = rsrq, rscp = rscp, ecio = ecio)
        } else {
            prev.snapshot?.signal
        }
        val freq = if (band != null && dlEarfcn != null) {
            Freq(
                sysMode = 6,
                band = band,
                dlEarfcn = dlEarfcn,
                dlMhz = dlMhz,
                dlBwMhz = dlBw,
                ulEarfcn = ulEarfcn,
                ulMhz = ulMhz,
                ulBwMhz = ulBw,
            )
        } else {
            prev.snapshot?.freq
        }
        val cell = if (cellId != null) Cell(plmn = plmn, ci = cellId, pci = pci, tac = tac) else prev.snapshot?.cell
        val sys = if (signal != null && signal.rat != "NOSERVICE") {
            SysInfo(2, 3, 0, 1, if (rat.startsWith("5G") || rat == "LTE") 6 else 3, rat, 101, rat)
        } else {
            prev.snapshot?.sys
        }
        val cqi0 = parseFirstInt(tag(xml, "cqi0"))?.takeIf { it in 0..15 }
        val cqi1 = parseFirstInt(tag(xml, "cqi1"))?.takeIf { it in 0..15 }
        val rank = parseFirstInt(tag(xml, "rank"))?.takeIf { it in 1..8 }
        val radio = if (cqi0 != null || cqi1 != null || rank != null) {
            RadioDetail(rank = rank, cqi0 = cqi0, cqi1 = cqi1, antennas = null, rsrpRx = emptyList(), sinrRx = emptyList())
        } else {
            prev.snapshot?.radio
        }
        return prev.copy(snapshot = SnapshotHolder.merge(prev.snapshot, signal, freq, cell, sys, radio, nrSignal))
    }

    fun mergeInfo(prev: RouterStatus, xml: String): RouterStatus {
        val model = tag(xml, "DeviceName")?.takeIf { it.isNotEmpty() } ?: prev.model
        val fw = tag(xml, "SoftwareVersion")?.takeIf { it.isNotEmpty() } ?: prev.firmware
        return prev.copy(model = model, firmware = fw)
    }

    fun mergePlmn(prev: RouterStatus, xml: String): RouterStatus {
        val numeric = tag(xml, "Numeric")?.takeIf { it.isNotEmpty() } ?: return prev
        val state = tag(xml, "State")?.toIntOrNull() ?: 0
        return prev.copy(operator = Operator(mode = state, plmn = numeric, act = 7))
    }

    fun mergeNetMode(prev: RouterStatus, xml: String): RouterStatus {
        val mode = tag(xml, "NetworkMode")?.padStart(2, '0') ?: return prev
        val band = tag(xml, "NetworkBand") ?: "3FFFFFFF"
        val lte = tag(xml, "LTEBand")?.let(BandMask::parse)
        val nrRaw = tag(xml, "NRBand")?.takeIf { it.isNotEmpty() } ?: prev.cfg?.nrRaw
        val nrMask = nrRaw?.let(NrBandMask::parse) ?: prev.cfg?.nrMask
        return prev.copy(cfg = SysCfg(acqOrder = mode, band = band, roam = 0, srvDomain = 2, lteMask = lte, nrMask = nrMask, nrRaw = nrRaw))
    }

    fun mergeNetModeList(prev: RouterStatus, xml: String): RouterStatus {
        val modes = tags(xml, "Access").map { it.padStart(2, '0') }.distinct()
        val bandValues = tags(xml, "LTEBand").mapNotNull { block ->
            val v = tag(block, "Value") ?: block
            BandMask.parse(v)
        }
        val specific = bandValues.filter { it != 0uL && it != BandMask.ALL }
        val lteMask = when {
            specific.size == 1 -> specific.first()
            specific.size > 1 -> specific.fold(0uL) { acc, m -> acc or m }
            bandValues.any { it == BandMask.ALL } -> BandMask.ALL
            else -> prev.supported?.lteMask ?: BandMask.mask(listOf(1, 3, 5, 7, 8, 20, 28, 38, 40, 41))
        }
        val nrValues = tags(xml, "NRBand").mapNotNull { block ->
            val v = tag(block, "Value") ?: block
            NrBandMask.parse(v)
        }
        val parsedNr = nrValues.fold(emptySet<Int>()) { acc, set -> acc + set }
        val supports5g = "08" in modes || parsedNr.isNotEmpty()
        val nrBands = when {
            parsedNr.isNotEmpty() -> parsedNr.intersect((1..256).toSet())
            supports5g -> NrBandMask.COMMON_NR_BANDS
            else -> prev.supported?.nrBands.orEmpty()
        }
        val finalModes = if (modes.isNotEmpty()) modes else listOf("00", "01", "02", "03")
        return prev.copy(supported = SupportedCfg(finalModes, lteMask, nrBands))
    }

    fun mergeNrBand(prev: RouterStatus, xml: String): RouterStatus {
        val raw = tag(xml, "NRBand") ?: return prev
        val mask = NrBandMask.parse(raw) ?: return prev
        val cfg = prev.cfg ?: SysCfg("00", "3FFFFFFF", 0, 2, BandMask.ALL)
        val sup = prev.supported
        val nextSup = if (sup != null && sup.nrBands.isEmpty()) {
            sup.copy(nrBands = NrBandMask.COMMON_NR_BANDS)
        } else {
            sup
        }
        return prev.copy(cfg = cfg.copy(nrMask = mask, nrRaw = raw), supported = nextSup)
    }

    private fun parseFirstInt(s: String?): Int? = s?.let { numIntRegex.find(it)?.value?.toIntOrNull() }

    private fun parseFirstDouble(s: String?): Double? = s?.let { numDoubleRegex.find(it)?.value?.toDoubleOrNull() }

    private fun parseTaggedInt(s: String, prefix: String): Int? =
        Regex("$prefix\\s*[:=]\\s*(-?\\d+)", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.toIntOrNull()

    private fun parseCellId(raw: String?): Long? {
        val t = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return t.toLongOrNull() ?: t.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().removePrefix("0x").removePrefix("0X")
        val padded = if (clean.length % 2 == 0) clean else "0$clean"
        return ByteArray(padded.length / 2) { i ->
            padded.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun escapeXml(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    private const val HEX_CHARS = "0123456789abcdef"
}

internal object SnapshotHolder {
    fun merge(
        prev: Snapshot?,
        signal: Signal?,
        freq: Freq?,
        cell: Cell?,
        sys: SysInfo?,
        radio: RadioDetail?,
        nr: NrSignal? = null,
    ): Snapshot = Snapshot(
        signal = signal ?: prev?.signal,
        freq = freq ?: prev?.freq,
        cell = cell ?: prev?.cell,
        sys = sys ?: prev?.sys,
        ca = prev?.ca.orEmpty(),
        radio = radio ?: prev?.radio,
        nr = nr ?: prev?.nr,
    )
}
