package rbs.router

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

class TelnetTransport(
    private val host: String,
    private val port: Int = 23,
    private val user: String = "root",
    private val password: String = "",
    private val connectTimeoutMs: Int = 4_000,
) : RouterTransport {
    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override val cacheKey: String get() = "telnet:${host.trim()}:$port"

    override suspend fun shell(command: String): String = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            val out = output!!
            out.write("$command; echo $END\n".toByteArray())
            out.flush()
            val text = readUntil(END, 140_000, requireLineStart = true)
            text.lineSequence()
                .dropWhile { it.contains(command.take(24)) && !it.startsWith("@@") }
                .filterNot { it.trim() == END || it.contains("echo $END") }
                .joinToString("\n")
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun ensureOpen() {
        if (socket?.isConnected == true && socket?.isClosed == false) return
        val s = Socket()
        s.connect(InetSocketAddress(host, port), connectTimeoutMs)
        s.soTimeout = 1_000
        socket = s
        input = s.getInputStream()
        output = s.getOutputStream()
        val greeting = readUntilAny(listOf("login:", "Login:", "Password:", "password:", "# ", "$ "), 8_000)
        when {
            greeting.contains("ogin:") -> {
                send(user)
                val next = readUntilAny(listOf("Password:", "password:", "# ", "$ ", "incorrect"), 6_000)
                if (next.contains("assword:")) {
                    send(password)
                    val res = readUntilAny(listOf("# ", "$ ", "incorrect", "ogin:"), 6_000)
                    if (res.contains("incorrect") || res.contains("ogin:")) throw IllegalStateException("Telnet login was refused. Check the telnet user and password.")
                }
            }
            greeting.contains("assword:") -> {
                send(password)
                readUntilAny(listOf("# ", "$ "), 6_000)
            }
        }
        send("stty -echo 2>/dev/null; PS1='# '")
        readUntilAny(listOf("# "), 3_000)
    }

    private fun send(line: String) {
        output!!.write("$line\n".toByteArray())
        output!!.flush()
    }

    private fun readUntil(marker: String, timeoutMs: Long, requireLineStart: Boolean): String {
        val buf = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!readChunk(buf)) continue
            val text = buf.toString(Charsets.UTF_8.name())
            val idx = if (requireLineStart) Regex("(^|\\n)\\s*" + Regex.escape(marker) + "\\s*(\\r?\\n|$)").find(text)?.range?.first else text.indexOf(marker).takeIf { it >= 0 }
            if (idx != null) return text.substring(0, idx)
            if (buf.size() > MAX_BYTES) throw IllegalStateException("Telnet reply too large")
        }
        throw IllegalStateException("Telnet command timed out")
    }

    private fun readUntilAny(markers: List<String>, timeoutMs: Long): String {
        val buf = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            readChunk(buf)
            val text = buf.toString(Charsets.UTF_8.name())
            if (markers.any { text.contains(it) }) return text
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    private fun readChunk(buf: ByteArrayOutputStream): Boolean {
        val inp = input ?: return false
        val tmp = ByteArray(4096)
        val n = try {
            inp.read(tmp)
        } catch (e: SocketTimeoutException) {
            return false
        }
        if (n < 0) throw IllegalStateException("Telnet connection closed")
        var i = 0
        while (i < n) {
            val b = tmp[i].toInt() and 0xFF
            if (b == IAC && i + 2 < n) {
                val cmd = tmp[i + 1].toInt() and 0xFF
                val opt = tmp[i + 2].toInt() and 0xFF
                when (cmd) {
                    DO -> output?.write(byteArrayOf(IAC.toByte(), WONT.toByte(), opt.toByte()))
                    WILL -> output?.write(byteArrayOf(IAC.toByte(), if (opt == ECHO || opt == SGA) DO.toByte() else DONT.toByte(), opt.toByte()))
                }
                i += 3
                continue
            }
            if (b != 0 && b != '\r'.code) buf.write(b)
            i++
        }
        output?.flush()
        return true
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    private companion object {
        const val END = "@@RBS_TELNET_END"
        const val MAX_BYTES = 1 * 1024 * 1024
        const val IAC = 255
        const val DONT = 254
        const val DO = 253
        const val WONT = 252
        const val WILL = 251
        const val ECHO = 1
        const val SGA = 3
    }
}
