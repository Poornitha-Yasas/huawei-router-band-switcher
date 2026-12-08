package rbs.router

import rbs.at.BandMask
import rbs.model.NetMode

object ZteHttpCodec {
    const val GET = "/goform/goform_get_cmd_process"
    const val SET = "/goform/goform_set_cmd_process"
    val PROBE_KEYS = listOf("wa_inner_version", "cr_version", "tz_change_theme", "tz_real_version")
    val STATUS_KEYS = listOf(
        "lte_rsrp", "lte_rsrq", "lte_snr", "lte_rssi", "lte_pci", "wan_active_band", "network_type",
        "network_provider", "signalbar", "rssi", "cell_id", "lte_ca_pcell_band", "net_select",
        "Z5g_rsrp", "Z5g_SINR", "nr5g_action_band", "wa_inner_version", "hardware_version", "loginfo",
        "wan_active_channel", "lte_ca_pcell_arfcn", "nr5g_action_channel", "nr5g_pci", "ngbr_cell_info", "lte_ta",
    )
    val DEFAULT_BANDS: ULong = BandMask.mask(listOf(1, 3, 5, 7, 8, 20, 28, 38, 40, 41))

    fun isZte(map: Map<String, String>): Boolean =
        !map["wa_inner_version"].isNullOrBlank() && map["tz_change_theme"].isNullOrBlank() && map["tz_real_version"].isNullOrBlank()

    fun ad(waInnerVersion: String, crVersion: String, rd: String, md5: (String) -> String): String = md5(md5(waInnerVersion + crVersion) + rd)

    fun passwordSha256Ld(password: String, ld: String, sha256: (String) -> String): String = sha256(sha256(password).uppercase() + ld).uppercase()

    fun passwordSha256Base64(password: String, sha256: (String) -> String): String = sha256(base64(password)).uppercase()

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    fun base64(s: String): String = kotlin.io.encoding.Base64.Default.encode(s.encodeToByteArray())

    fun isOk(raw: String): Boolean {
        val r = ZltHttpCodec.parseJsonMap(raw)["result"]?.trim()?.lowercase() ?: return false
        return r == "0" || r == "success" || r == "4" || r == "ok"
    }

    fun lteBandMaskParam(mask: ULong, supported: ULong): String {
        val m = if (BandMask.isAll(mask, supported)) (if (supported != 0uL) supported else DEFAULT_BANDS) else mask
        return "0x" + m.toString(16).uppercase()
    }

    fun bearer(mode: NetMode): String = ZltHttpCodec.toBearerPreference(mode)

    fun mergeStatus(prev: RouterStatus, map: Map<String, String>, lockMask: ULong?): RouterStatus {
        val m = map.toMutableMap()
        val band = map["wan_active_band"]?.let { Regex("[0-9]+").find(it)?.value }
            ?: map["lte_ca_pcell_band"]?.takeIf { it.isNotBlank() }
        band?.let { m["lte_band"] = it }
        map["net_select"]?.let { m["bearer_preference"] = it }
        (map["wan_active_channel"]?.takeIf { it.isNotBlank() } ?: map["lte_ca_pcell_arfcn"]?.takeIf { it.isNotBlank() })
            ?.let { if (m["lte_earfcn"].isNullOrBlank()) m["lte_earfcn"] = it }
        var st = ZltHttpCodec.mergeStatus(prev, m)
        val snap = st.snapshot
        if (snap != null) {
            val ta = map["lte_ta"]?.trim()?.toIntOrNull()
            val nrArfcn = map["nr5g_action_channel"]?.trim()?.toIntOrNull()
            val nrPci = map["nr5g_pci"]?.trim()?.let { it.toIntOrNull() ?: it.toIntOrNull(16) }
            st = st.copy(
                snapshot = snap.copy(
                    signal = snap.signal?.copy(ta = ta ?: snap.signal.ta),
                    nr = snap.nr?.copy(arfcn = snap.nr.arfcn ?: nrArfcn, pci = snap.nr.pci ?: nrPci),
                ),
                neighbours = neighbours(map["ngbr_cell_info"]),
            )
        }
        val sup = prev.supported?.lteMask?.takeIf { it != ZltHttpCodec.DEFAULT_BANDS } ?: DEFAULT_BANDS
        return st.copy(
            supported = st.supported?.copy(lteMask = sup),
            cfg = st.cfg?.copy(band = BandMask.hex(sup), lteMask = lockMask ?: prev.cfg?.lteMask ?: BandMask.ALL),
            model = map["hardware_version"]?.takeIf { it.isNotBlank() } ?: prev.model ?: "ZTE",
            firmware = map["wa_inner_version"]?.takeIf { it.isNotBlank() } ?: prev.firmware,
        )
    }

    fun neighbours(raw: String?): List<rbs.model.SeenCell> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(';', '|').mapNotNull { entry ->
            val nums = entry.split(',').mapNotNull { it.trim().toDoubleOrNull() }
            val arfcn = nums.getOrNull(0)?.toInt()?.takeIf { it in 0..70_000 } ?: return@mapNotNull null
            val pci = nums.getOrNull(1)?.toInt()?.takeIf { it in 0..1007 } ?: return@mapNotNull null
            val rest = nums.drop(2)
            val rsrp = rest.firstOrNull { it in -140.0..-44.0 }?.toInt()
            val rsrq = rest.firstOrNull { it in -30.0..-1.0 && it.toInt() != rsrp }
            rbs.model.SeenCell(
                rat = rbs.model.Rat.LTE,
                arfcn = arfcn,
                pci = pci,
                band = rbs.model.LteBands.fromEarfcn(arfcn),
                rsrp = rsrp,
                rsrq = rsrq,
                source = rbs.model.CellSource.NEIGHBOUR,
            )
        }
    }

    fun nrBandParam(bands: Set<Int>): String = bands.sorted().joinToString(",")
}
