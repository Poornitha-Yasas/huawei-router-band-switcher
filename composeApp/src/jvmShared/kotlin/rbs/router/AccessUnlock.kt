package rbs.router

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

data class UnlockMethod(
    val name: String,
    val goformId: String,
    val fields: List<Pair<String, String>>,
    val ports: List<Int>,
    val modelHint: Regex? = null,
)

object AccessUnlock {
    val ZTE = listOf(
        UnlockMethod("ADB through USB debug mode", "USB_MODE_SWITCH", listOf("usb_mode" to "6"), listOf(5555)),
        UnlockMethod("ADB through factory mode", "USB_MODE_SWITCH", listOf("usb_mode" to "FACTORY"), listOf(5555, 23)),
    )

    val ZLT = listOf(
        UnlockMethod(
            "ADB through secure login switch (older than 1.13)",
            "TZ_CMD_SECURE_LOGIN",
            listOf("telnetdEnable" to "n", "adbEnable" to "y", "dropbearEnable" to "n"),
            listOf(5555),
        ),
    ) + ZTE

    val ZLT_OFF = listOf("telnetdEnable" to "n", "adbEnable" to "n", "dropbearEnable" to "n")

    suspend fun portOpen(host: String, port: Int, timeoutMs: Int = 1500): Boolean = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs); true } }.getOrDefault(false)
    }

    suspend fun anyOpen(host: String, ports: List<Int>): Int? {
        repeat(5) {
            ports.firstOrNull { portOpen(host, it) }?.let { return it }
            delay(2000)
        }
        return null
    }

    suspend fun run(
        host: String,
        model: String?,
        methods: List<UnlockMethod>,
        onStep: (String) -> Unit,
        send: suspend (UnlockMethod) -> Boolean,
    ): AccessResult {
        listOf(5555, 23).firstOrNull { portOpen(host, it) }?.let {
            return AccessResult(true, "Already open on port $it", "port:$it")
        }
        val usable = methods.filter { m -> m.modelHint == null || model?.let { m.modelHint.containsMatchIn(it) } == true }
        for ((i, m) in usable.withIndex()) {
            onStep("Trying ${m.name} (${i + 1}/${usable.size})")
            val accepted = runCatching { send(m) }.getOrDefault(false)
            if (!accepted) continue
            onStep("Router accepted it, waiting for the port to open…")
            anyOpen(host, m.ports)?.let { port ->
                val what = if (port == 23) "Telnet" else "ADB"
                return AccessResult(true, "$what is open on port $port (${m.name}). Choose ADB in Setup to use AT commands.", "port:$port")
            }
        }
        return AccessResult(false, "Nothing opened. Your provider's firmware probably has this switched off.")
    }
}
