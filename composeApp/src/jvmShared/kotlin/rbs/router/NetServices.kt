package rbs.router

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rbs.model.Rat
import rbs.model.SeenCell
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder

object NetServices {
    private const val AGENT = "RouterBandSwitcher"

    fun services(clock: () -> Long = System::currentTimeMillis, onGuardEvent: (GuardEvent) -> Unit = {}) = RepoServices(
        clock = clock,
        internetCheck = ::internetOk,
        towerLookup = ::lookup,
        onGuardEvent = onGuardEvent,
    )

    suspend fun internetOk(): Boolean = withContext(Dispatchers.IO) {
        val http = runCatching {
            val c = URI("http://connectivitycheck.gstatic.com/generate_204").toURL().openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 4000
                c.readTimeout = 4000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", AGENT)
                c.responseCode == 204
            } finally {
                c.disconnect()
            }
        }.getOrDefault(false)
        http || runCatching { InetAddress.getByName("one.one.one.one").address.isNotEmpty() }.getOrDefault(false)
    }

    suspend fun lookup(cell: SeenCell, prefs: CellPrefs): TowerFix? = withContext(Dispatchers.IO) {
        val plmn = cell.plmn?.filter { it.isDigit() } ?: return@withContext null
        val ci = cell.ci ?: return@withContext null
        val tac = cell.tac ?: return@withContext null
        if (plmn.length < 5) return@withContext null
        val mcc = plmn.take(3).toInt()
        val mnc = plmn.drop(3).toInt()
        when (prefs.lookup) {
            LookupMode.OFF -> null
            LookupMode.BEACONDB -> beaconDb(cell.rat, mcc, mnc, tac, ci)
            LookupMode.OPENCELLID -> prefs.openCellIdKey.takeIf { it.isNotBlank() }?.let { openCellId(it, cell.rat, mcc, mnc, tac, ci) }
        }
    }

    private fun beaconDb(rat: Rat, mcc: Int, mnc: Int, tac: Int, ci: Long): TowerFix? {
        val radio = if (rat == Rat.NR) "nr" else "lte"
        val body = """{"considerIp":false,"fallbacks":{"lacf":false,"ipf":false},"cellTowers":[{"radioType":"$radio","mobileCountryCode":$mcc,"mobileNetworkCode":$mnc,"locationAreaCode":$tac,"cellId":$ci}]}"""
        val c = URI("https://api.beacondb.net/v1/geolocate").toURL().openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 6000
            c.readTimeout = 8000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("User-Agent", AGENT)
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode != 200) return null
            val text = c.inputStream.use { it.readNBytes(16_384).decodeToString() }
            val lat = number(text, "lat") ?: return null
            val lon = number(text, "lng") ?: return null
            TowerFix(lat, lon, number(text, "accuracy")?.toInt())
        } finally {
            c.disconnect()
        }
    }

    private fun openCellId(key: String, rat: Rat, mcc: Int, mnc: Int, tac: Int, ci: Long): TowerFix? {
        val radio = if (rat == Rat.NR) "NR" else "LTE"
        val q = "key=${URLEncoder.encode(key, "UTF-8")}&mcc=$mcc&mnc=$mnc&lac=$tac&cellid=$ci&radio=$radio&format=json"
        val c = URI("https://opencellid.org/cell/get?$q").toURL().openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 6000
            c.readTimeout = 8000
            c.setRequestProperty("User-Agent", AGENT)
            if (c.responseCode != 200) return null
            val text = c.inputStream.use { it.readNBytes(16_384).decodeToString() }
            val lat = number(text, "lat") ?: return null
            val lon = number(text, "lon") ?: return null
            TowerFix(lat, lon, number(text, "range")?.toInt())
        } finally {
            c.disconnect()
        }
    }

    private fun number(json: String, key: String): Double? =
        Regex("\"$key\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").find(json)?.groupValues?.get(1)?.toDoubleOrNull()
}
