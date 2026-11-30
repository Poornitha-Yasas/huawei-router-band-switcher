package rbs.router

import rbs.at.AtParser

object AtScript {
    const val PORT = "/dev/appvcom1"
    const val LOCK = "/dev/rbs.lock"
    private const val BB = "busybox-armv7l"

    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun build(commands: List<String>, perCommandSec: Int, totalSec: Int): String {
        require(commands.isNotEmpty())
        commands.forEach { require(it.startsWith("AT", ignoreCase = true) && '\n' !in it && '\r' !in it) }
        val body = "B=$BB; P=\$1; shift; exec 3<>$PORT; " +
            "while read -t 0.2 -r l <&3; do :; done; " +
            "for c in \"\$@\"; do \$B printf \"%s\\r\" \"\$c\" >&3; echo \"${AtParser.CMD_MARK}\$c\"; " +
            "while read -t \$P -r l <&3; do echo \"\$l\"; " +
            "case \"\$l\" in OK*|ERROR*|*\"CME ERROR\"*|*\"CMS ERROR\"*|\"COMMAND NOT SUPPORT\"*) break;; esac; done; done; " +
            "echo \"${AtParser.END_MARK}\""
        return "$BB timeout ${totalSec + 10} $BB flock $LOCK $BB timeout $totalSec $BB sh -c " +
            quote(body) + " rbs $perCommandSec " + commands.joinToString(" ") { quote(it) }
    }
}
