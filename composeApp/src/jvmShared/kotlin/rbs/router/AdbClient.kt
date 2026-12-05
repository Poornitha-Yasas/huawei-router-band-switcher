package rbs.router

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.InetAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

class AdbClient(
    private val host: String,
    private val port: Int,
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 130_000,
) : AutoCloseable {
    private class Message(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null
    private var nextId = 1
    private var remoteMaxPayload = 4096

    val isConnected: Boolean get() = socket?.isConnected == true && socket?.isClosed == false

    fun connect() {
        close()
        val s = Socket()
        try {
            if (port !in 1..65535) throw IOException("Invalid ADB port")
            val address = resolvePrivateLanAddress()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(address, port), connectTimeoutMs)
            s.soTimeout = readTimeoutMs
            socket = s
            input = DataInputStream(s.getInputStream().buffered())
            output = s.getOutputStream()
            write(CNXN, VERSION, MAX_PAYLOAD, "host::\u0000".encodeToByteArray())
            while (true) {
                val m = read()
                when (m.command) {
                    CNXN -> {
                        remoteMaxPayload = m.arg1.coerceAtLeast(1024)
                        return
                    }
                    AUTH -> throw IOException("Router ADB requires authorization")
                }
            }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    fun shell(command: String): String {
        if (!isConnected) connect()
        val payload = "shell:$command\u0000".encodeToByteArray()
        if (payload.size > remoteMaxPayload) throw IOException("Command too long for router ADB (${payload.size} > $remoteMaxPayload)")
        val local = nextId++
        write(OPEN, local, 0, payload)
        val out = ByteArrayOutputStream()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(readTimeoutMs.toLong())
        var remote = 0
        while (true) {
            if (System.nanoTime() >= deadline) throw IOException("Router shell response timed out")
            val m = read()
            if (m.arg1 != local) continue
            when (m.command) {
                OKAY -> remote = m.arg0
                WRTE -> {
                    if (m.data.size > MAX_SHELL_OUTPUT_BYTES - out.size()) {
                        throw IOException("Router shell response exceeded $MAX_SHELL_OUTPUT_BYTES bytes")
                    }
                    out.write(m.data)
                    write(OKAY, local, m.arg0, ByteArray(0))
                }
                CLSE -> {
                    if (remote == 0) throw IOException("Router refused shell")
                    write(CLSE, local, remote, ByteArray(0))
                    return out.toByteArray().decodeToString()
                }
            }
        }
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    private fun write(command: Int, arg0: Int, arg1: Int, data: ByteArray) {
        val out = output ?: throw IOException("Not connected")
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(data.size)
            .putInt(data.fold(0) { acc, b -> acc + (b.toInt() and 0xFF) })
            .putInt(command.inv())
            .array()
        out.write(header)
        if (data.isNotEmpty()) out.write(data)
        out.flush()
    }

    private fun read(): Message {
        val inp = input ?: throw IOException("Not connected")
        val h = ByteArray(24)
        inp.readFully(h)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val command = b.int
        val arg0 = b.int
        val arg1 = b.int
        val len = b.int
        b.int
        val magic = b.int
        if (magic != command.inv()) throw IOException("Bad ADB packet")
        if (len < 0 || len > 1024 * 1024) throw IOException("Bad ADB payload length $len")
        val data = ByteArray(len)
        if (len > 0) inp.readFully(data)
        return Message(command, arg0, arg1, data)
    }

    /** The application intentionally supports only a router on the local private network. */
    private fun resolvePrivateLanAddress(): InetAddress {
        val address = InetAddress.getByName(host.trim())
        val bytes = address.address
        val isIpv6UniqueLocal = bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC
        if (!address.isSiteLocalAddress && !address.isLinkLocalAddress && !isIpv6UniqueLocal) {
            throw IOException("Router address must resolve to a private LAN address")
        }
        return address
    }

    companion object {
        private const val CNXN = 0x4e584e43
        private const val AUTH = 0x48545541
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val CLSE = 0x45534c43
        private const val WRTE = 0x45545257
        private const val VERSION = 0x01000000
        private const val MAX_PAYLOAD = 256 * 1024
        private const val MAX_SHELL_OUTPUT_BYTES = 1 * 1024 * 1024
    }
}

class AdbTransport(private val host: String, private val port: Int) : RouterTransport {
    private val client = AdbClient(host, port)

    override val cacheKey: String get() = "${host.trim()}:$port"

    override suspend fun shell(command: String): String = withContext(Dispatchers.IO) {
        try {
            client.shell(command)
        } catch (e: Throwable) {
            client.close()
            throw e
        }
    }

    override fun close() = client.close()
}
