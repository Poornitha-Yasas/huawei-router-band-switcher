package rbs.router

import rbs.at.AtParser

enum class TimeoutStyle { STANDARD, FLAG_T, NONE }

data class ShellProfile(
    val binary: String = "busybox-armv7l",
    val timeoutStyle: TimeoutStyle = TimeoutStyle.STANDARD,
    val drainSec: String? = "0.2",
    val atPort: String = AtScript.PORT,
    val hasFlock: Boolean = true,
) {
    fun timeoutCmd(secs: Int): String? = when (timeoutStyle) {
        TimeoutStyle.STANDARD -> "$binary timeout $secs"
        TimeoutStyle.FLAG_T -> "$binary timeout -t $secs"
        TimeoutStyle.NONE -> null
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

    val AT_PORT_CANDIDATES = listOf(
        "/dev/appvcom1",
        "/dev/appvcom",
        "/dev/ttyUSB2",
        "/dev/ttyUSB1",
        "/dev/ttyUSB0",
        "/dev/ttyUSB3",
        "/dev/smd7",
        "/dev/smd11",
        "/dev/at_mdm0",
    )

    val CANDIDATES = listOf(
        "busybox-armv7l",
        "busyboxx",
        "busybox",
        "/system/bin/busybox-armv7l",
        "/system/bin/busyboxx",
        "/system/bin/busybox",
        "toybox",
        "/system/bin/toybox",
        "sh",
    )

    val PROBE_COMMAND: String =
        "port=\"\"; for p in ${AT_PORT_CANDIDATES.joinToString(" ")}; do [ -e \"\$p\" ] && { port=\"\$p\"; break; }; done; " +
            "[ -n \"\$port\" ] || { echo \"${PROBE_ERR}no_port\"; exit 0; }; " +
            "for b in ${CANDIDATES.joinToString(" ")}; do " +
            "if [ \"\$b\" = \"sh\" ]; then " +
            "printf \"ok\" >/dev/null 2>&1 || continue; " +
            "dt=none; " +
            "if printf \"x\\n\" | sh -c \"read -t 0.2 -r l\" >/dev/null 2>&1; then dt=0.2; " +
            "elif printf \"x\\n\" | sh -c \"read -t 1 -r l\" >/dev/null 2>&1; then dt=1; fi; " +
            "echo \"${PROBE_OK}sh none \$dt \$port 0\"; exit 0; " +
            "fi; " +
            "(command -v \"\$b\" >/dev/null 2>&1 || [ -x \"\$b\" ]) || continue; " +
            "\$b printf \"ok\" >/dev/null 2>&1 || continue; " +
            "shc=\"\$b sh\"; " +
            "if [ \"\$b\" = \"toybox\" ] || [ \"\$b\" = \"/system/bin/toybox\" ]; then shc=\"sh\"; " +
            "else \$b sh -c \"true\" >/dev/null 2>&1 || continue; fi; " +
            "tf=none; " +
            "if \$b timeout 1 \$b printf \"\" >/dev/null 2>&1; then tf=std; " +
            "elif \$b timeout -t 1 \$b printf \"\" >/dev/null 2>&1; then tf=t; fi; " +
            "if [ \"\$tf\" = \"none\" ] && [ \"\$b\" != \"toybox\" ] && [ \"\$b\" != \"/system/bin/toybox\" ]; then continue; fi; " +
            "fl=0; \$b flock $PROBE_LOCK \$b printf \"\" >/dev/null 2>&1 && fl=1; " +
            "dt=none; " +
            "if \$b printf \"x\\n\" | \$shc -c \"read -t 0.2 -r l\" >/dev/null 2>&1; then dt=0.2; " +
            "elif \$b printf \"x\\n\" | \$shc -c \"read -t 1 -r l\" >/dev/null 2>&1; then dt=1; fi; " +
            "echo \"${PROBE_OK}\$b \$tf \$dt \$port \$fl\"; exit 0; " +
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
                        "none" -> TimeoutStyle.NONE
                        else -> null
                    }
                    val drain = when (parts[2]) {
                        "0.2", "1" -> parts[2]
                        "none" -> null
                        else -> "invalid"
                    }
                    val port = parts.getOrNull(3) ?: PORT
                    val flock = when (parts.getOrNull(4)) {
                        null, "1" -> true
                        "0" -> false
                        else -> null
                    }
                    if (bin in CANDIDATES && style != null && drain != "invalid" && port in AT_PORT_CANDIDATES && flock != null) {
                        return ShellProfile(bin, style, drain, port, flock)
                    }
                }
            } else if (line.startsWith(PROBE_ERR)) {
                when (line.removePrefix(PROBE_ERR).trim()) {
                    "no_port" -> throw IllegalStateException("No modem AT port found on router (checked ${AT_PORT_CANDIDATES.take(4).joinToString(", ")}, ...)")
                    "no_busybox" -> throw IllegalStateException(
                        "Router shell missing usable busybox/toybox/sh applets",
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
        val isPlainSh = bb == "sh"
        val isToybox = bb == "toybox" || bb == "/system/bin/toybox"
        val shCmd = if (isPlainSh || isToybox) "sh" else "$bb sh"
        val printfCmd = if (isPlainSh) "printf" else "\$B printf"
        val drain = profile.drainSec?.let { "while read -t $it -r l <&3; do :; done; " }.orEmpty()
        val body = (if (isPlainSh) "" else "B=$bb; ") +
            "P=\$1; shift; exec 3<>${profile.atPort}; " +
            drain +
            "for c in \"\$@\"; do $printfCmd \"%s\\r\" \"\$c\" >&3; echo \"${AtParser.CMD_MARK}\$c\"; " +
            "while read -t \$P -r l <&3; do echo \"\$l\"; " +
            "case \"\$l\" in OK*|ERROR*|*\"CME ERROR\"*|*\"CMS ERROR\"*|\"COMMAND NOT SUPPORT\"*) break;; esac; done; done; " +
            "echo \"${AtParser.END_MARK}\""
        val inner = "$shCmd -c " + quote(body) + " rbs $perCommandSec " + commands.joinToString(" ") { quote(it) }
        val withInnerTimeout = profile.timeoutCmd(totalSec)?.let { "$it $inner" } ?: inner
        val withLock = if (profile.hasFlock && !isPlainSh) "$bb flock $LOCK $withInnerTimeout" else withInnerTimeout
        return profile.timeoutCmd(totalSec + 10)?.let { "$it $withLock" } ?: withLock
    }
}
