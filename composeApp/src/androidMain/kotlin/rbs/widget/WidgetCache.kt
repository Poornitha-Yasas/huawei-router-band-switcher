package rbs.widget

import android.content.Context
import android.content.SharedPreferences
import rbs.at.BandMask
import rbs.model.LteBands
import rbs.router.RouterStatus
import rbs.ui.f1
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WidgetData(
    val title: String = "No data yet",
    val rsrp: Int? = null,
    val sinr: Double? = null,
    val rsrq: Double? = null,
    val rssi: Int? = null,
    val line1: String = "",
    val line2: String = "",
    val lockMask: ULong? = null,
    val supportedMask: ULong = 0uL,
    val lockText: String = "?",
    val updatedAt: Long = 0L,
    val error: String? = null,
    val busy: String? = null,
) {
    val sinrText: String? get() = sinr?.f1()
    val rsrqText: String? get() = rsrq?.f1()
    val timeText: String get() = if (updatedAt > 0) SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(updatedAt)) else "--:--"
}

object WidgetCache {
    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("rbs_widget", Context.MODE_PRIVATE)

    fun read(context: Context): WidgetData {
        val p = prefs(context)
        fun int(k: String) = if (p.contains(k)) p.getInt(k, 0) else null
        fun dbl(k: String) = p.getString(k, null)?.toDoubleOrNull()
        return WidgetData(
            title = p.getString("title", null) ?: "No data yet",
            rsrp = int("rsrp"),
            sinr = dbl("sinr"),
            rsrq = dbl("rsrq"),
            rssi = int("rssi"),
            line1 = p.getString("line1", "") ?: "",
            line2 = p.getString("line2", "") ?: "",
            lockMask = p.getString("lockMask", null)?.let { BandMask.parse(it) },
            supportedMask = p.getString("supMask", null)?.let { BandMask.parse(it) } ?: 0uL,
            lockText = p.getString("lockText", "?") ?: "?",
            updatedAt = p.getLong("updatedAt", 0L),
            error = p.getString("error", null),
            busy = p.getString("busy", null),
        )
    }

    fun save(context: Context, status: RouterStatus, busy: String? = null) {
        val snap = status.snapshot
        val sig = snap?.signal
        val freq = snap?.freq
        val cell = snap?.cell
        val radio = snap?.radio
        val sup = status.supported?.lteMask ?: read(context).supportedMask
        val title = freq?.let { f ->
            val b = LteBands.of(f.band)
            "B${f.band}" + if (b.label.isNotEmpty()) " · ${b.label}" else ""
        } ?: if (snap?.sys?.hasService == false) "No service" else (sig?.rat ?: "No band info")
        val line1 = listOfNotNull(
            freq?.let { "EARFCN ${it.dlEarfcn}" },
            cell?.let { "PCI ${it.pci}" },
            cell?.let { "eNB ${it.enb}/${it.sector}" },
            freq?.let { "${it.dlBwMhz.let { bw -> if (bw % 1.0 == 0.0) bw.toInt().toString() else bw.f1() }}MHz" },
        ).joinToString(" · ")
        val line2 = listOfNotNull(
            radio?.let { r -> listOfNotNull(r.cqi0, r.cqi1).takeIf { it.isNotEmpty() }?.let { "CQI ${it.joinToString("/")}" } },
            radio?.rank?.let { "RI $it" },
            radio?.rsrpRx?.takeIf { it.isNotEmpty() }?.let { "Rx ${it.joinToString("/")}" },
            "Lock ${BandMask.describe(status.cfg?.lteMask, sup)}",
        ).joinToString(" · ")
        prefs(context).edit().apply {
            putString("title", title)
            if (sig?.rsrp != null) putInt("rsrp", sig.rsrp) else remove("rsrp")
            if (sig?.rssi != null) putInt("rssi", sig.rssi) else remove("rssi")
            putString("sinr", sig?.sinr?.toString())
            putString("rsrq", sig?.rsrq?.toString())
            putString("line1", line1)
            putString("line2", line2)
            putString("lockMask", status.cfg?.lteMask?.let { BandMask.hex(it) })
            putString("supMask", BandMask.hex(sup))
            putString("lockText", BandMask.describe(status.cfg?.lteMask, sup))
            putLong("updatedAt", System.currentTimeMillis())
            remove("error")
            if (busy == null) remove("busy") else putString("busy", busy)
        }.commit()
    }

    fun setError(context: Context, message: String) {
        prefs(context).edit().putString("error", message).remove("busy").commit()
    }

    fun setBusy(context: Context, message: String?) {
        prefs(context).edit().apply { if (message == null) remove("busy") else putString("busy", message) }.commit()
    }
}
