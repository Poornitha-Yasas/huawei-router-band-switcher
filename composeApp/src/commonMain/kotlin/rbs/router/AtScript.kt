package rbs.router

import rbs.at.AtParser

enum class TimeoutStyle { STANDARD, FLAG_T }

data class ShellProfile(
    val binary: String = "busybox-armv7l",
    val timeoutStyle: TimeoutStyle = TimeoutStyle.STANDARD,
    val drainSec: String? = "0.2",
) {
    fun timeoutCmd(secs: Int): String = when (timeoutStyle) {
        TimeoutStyle.STANDARD -> "$binary timeout $secs"
        TimeoutStyle.FLAG_T -> "$binary timeout -t $secs"
    }

    companion object {
        val DEFAULT = ShellProfile()
    }
}

object AtScript {
    const val PORT = "/dev/appvcom1"
    const val LOCK = "/dev/rbs.lock"
    const val PROBE_OK = "@@PROBE_OK "
    const val PROBE_ERR = "@@PROBE_ERR "
    private const val PROBE_LOCK = "/dev/rbs.probe.lock"

    val CANDIDATES = listOf(
        "busybox-armv7l",
        "busyboxx",
        "busybox",
        "/system/bin/busybox-armv7l",
        "/system/bin/busyboxx",
        "/system/bin/busybox",
    )

    val PROBE_COMMAND: String =
        "[ -e $PORT ] || { echo \"${PROBE_ERR}no_port\"; exit 0; }; " +
            "for b in ${CANDIDATES.joinToString(" ")}; do " +
            "(command -v \"\$b\" >/dev/null 2>&1 || [ -x \"\$b\" ]) || continue; " +
            "tf=\"\"; " +
            "if \$b timeout 1 \$b sh -c \"\$b printf ok\" >/dev/null 2>&1; then tf=std; " +
            "elif \$b timeout -t 1 \$b sh -c \"\$b printf ok\" >/dev/null 2>&1; then tf=t; " +
            "else continue; fi; " +
            "\$b flock $PROBE_LOCK \$b printf \"\" >/dev/null 2>&1 || continue; " +
            "dt=none; " +
            "if \$b printf \"x\\n\" | \$b sh -c \"read -t 0.2 -r l\" >/dev/null 2>&1; then dt=0.2; " +
            "elif \$b printf \"x\\n\" | \$b sh -c \"read -t 1 -r l\" >/dev/null 2>&1; then dt=1; fi; " +
            "echo \"${PROBE_OK}\$b \$tf \$dt\"; exit 0; " +
            "done; " +
            "echo \"${PROBE_ERR}no_busybox\""

    fun parseProbe(raw: String): ShellProfile {
        val lines = raw.lineSequence().map { it.replace("\r", "").trim() }.filter { it.isNotEmpty() }.toList()
        for (line in lines) {
            if (line.startsWith(PROBE_OK)) {
                val parts = line.removePrefix(PROBE_OK).trim().split(Regex("\\s+"))
                if (parts.size >= 3) {
                    val bin = parts[0]
                    val style = when (parts[1]) {
                        "std" -> TimeoutStyle.STANDARD
                        "t" -> TimeoutStyle.FLAG_T
                        else -> null
                    }
                    val drain = when (parts[2]) {
                        "0.2", "1" -> parts[2]
                        "none" -> null
                        else -> "invalid"
                    }
                    if (bin in CANDIDATES && style != null && drain != "invalid") {
                        return ShellProfile(bin, style, drain)
                    }
                }
            } else if (line.startsWith(PROBE_ERR)) {
                when (line.removePrefix(PROBE_ERR).trim()) {
                    "no_port" -> throw IllegalStateException("Modem AT port $PORT not found on router")
                    "no_busybox" -> throw IllegalStateException(
                        "Router shell missing required busybox applets (timeout, flock, sh, printf)",
                    )
                }
            }
        }
        val msg = lines.firstOrNull() ?: "empty response"
        throw IllegalStateException(msg)
    }

    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun build(
        commands: List<String>,
        perCommandSec: Int,
        totalSec: Int,
        profile: ShellProfile = ShellProfile.DEFAULT,
    ): String {
        require(commands.isNotEmpty())
        commands.forEach { require(it.startsWith("AT", ignoreCase = true) && '\n' !in it && '\r' !in it) }
        val bb = profile.binary
        val drain = profile.drainSec?.let { "while read -t $it -r l <&3; do :; done; " }.orEmpty()
        val body = "B=$bb; P=\$1; shift; exec 3<>$PORT; " +
            drain +
            "for c in \"\$@\"; do \$B printf \"%s\\r\" \"\$c\" >&3; echo \"${AtParser.CMD_MARK}\$c\"; " +
            "while read -t \$P -r l <&3; do echo \"\$l\"; " +
            "case \"\$l\" in OK*|ERROR*|*\"CME ERROR\"*|*\"CMS ERROR\"*|\"COMMAND NOT SUPPORT\"*) break;; esac; done; done; " +
            "echo \"${AtParser.END_MARK}\""
        return "${profile.timeoutCmd(totalSec + 10)} $bb flock $LOCK ${profile.timeoutCmd(totalSec)} $bb sh -c " +
            quote(body) + " rbs $perCommandSec " + commands.joinToString(" ") { quote(it) }
    }
}
