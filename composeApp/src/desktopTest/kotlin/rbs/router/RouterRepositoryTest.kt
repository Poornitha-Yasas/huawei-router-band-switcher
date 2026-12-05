package rbs.router

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouterRepositoryTest {
    @BeforeTest
    fun resetProfileCache() {
        RouterProfileCache.clear()
    }
    @Test
    fun recreatesTransportAndRecoversAfterPollingFailure() = runBlocking {
        val store = MemorySettingsStore()
        val transportsCreated = AtomicInteger()
        val repository = RouterRepository(store) {
            if (transportsCreated.incrementAndGet() == 1) FailingTransport() else SuccessfulTransport()
        }

        repository.start("test")
        try {
            val failed = withTimeout(5_000) {
                repository.state.first { it.conn is Conn.Failed }
            }
            assertEquals("offline", (failed.conn as Conn.Failed).message)

            withTimeout(8_000) {
                repository.state.first { it.conn == Conn.Online }
            }
            assertEquals(2, transportsCreated.get())
        } finally {
            repository.stop("test")
        }
    }

    @Test
    fun savesAndPublishesNonConnectionSettingsImmediately() {
        val store = MemorySettingsStore()
        val repository = RouterRepository(store) { SuccessfulTransport() }
        val updated = store.load().copy(pollSec = 5)

        repository.updateSettings(updated)

        assertEquals(updated, repository.state.value.settings)
        assertEquals(updated, store.load())
    }

    @Test
    fun probesBusyboxxOnceAndReusesSharedCache() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = object : RouterTransport {
            override val cacheKey: String = "192.168.8.1:5555"
            override suspend fun shell(command: String): String {
                commands += command
                return if (command == AtScript.PROBE_COMMAND) {
                    "@@PROBE_OK busyboxx t 0.2\r\n"
                } else {
                    "@@CMD AT^HCSQ?\r\nOK\r\n@@END\r\n"
                }
            }

            override fun close() = Unit
        }

        val first = AtClient(transport)
        val r1 = first.query(listOf("AT^HCSQ?"))
        assertTrue(r1["AT^HCSQ?"]!!.ok)

        val second = AtClient(transport)
        val r2 = second.query(listOf("AT^HCSQ?"))
        assertTrue(r2["AT^HCSQ?"]!!.ok)

        assertEquals(3, commands.size)
        assertEquals(AtScript.PROBE_COMMAND, commands[0])
        assertTrue(commands[1].startsWith("busyboxx timeout -t "))
        assertTrue(commands[2].startsWith("busyboxx timeout -t "))
    }

    @Test
    fun reprobesWhenSharedCacheIsStale() = runBlocking {
        RouterProfileCache.put("192.168.8.1:5555", ShellProfile("busybox-armv7l", TimeoutStyle.STANDARD, "0.2"))
        val commands = mutableListOf<String>()
        val transport = object : RouterTransport {
            override val cacheKey: String = "192.168.8.1:5555"
            override suspend fun shell(command: String): String {
                commands += command
                return when {
                    command == AtScript.PROBE_COMMAND -> "@@PROBE_OK busyboxx t 0.2\n"
                    command.startsWith("busybox-armv7l ") -> "/system/bin/sh: busybox-armv7l: not found\n"
                    command.startsWith("busyboxx timeout -t ") -> "@@CMD AT^HCSQ?\r\nOK\r\n@@END\r\n"
                    else -> ""
                }
            }

            override fun close() = Unit
        }

        val replies = AtClient(transport).query(listOf("AT^HCSQ?"))
        assertTrue(replies["AT^HCSQ?"]!!.ok)
        assertEquals(3, commands.size)
        assertEquals(ShellProfile("busyboxx", TimeoutStyle.FLAG_T, "0.2"), RouterProfileCache.get("192.168.8.1:5555"))
    }

    @Test
    fun surfacesProbeFailureAndClearsCache() = runBlocking {
        val transport = object : RouterTransport {
            override val cacheKey: String = "192.168.8.1:5555"
            override suspend fun shell(command: String): String = "@@PROBE_ERR no_port\n"
            override fun close() = Unit
        }

        val err = assertFailsWith<IllegalStateException> {
            AtClient(transport).query(listOf("AT^HCSQ?"))
        }
        assertTrue(err.message!!.contains(AtScript.PORT))
        assertNull(RouterProfileCache.get("192.168.8.1:5555"))
    }

    private class MemorySettingsStore(private var settings: Settings = Settings()) : SettingsStore {
        override fun load(): Settings = settings
        override fun save(settings: Settings) {
            this.settings = settings
        }
    }

    private class FailingTransport : RouterTransport {
        override suspend fun shell(command: String): String = throw IOException("offline")
        override fun close() = Unit
    }

    private class SuccessfulTransport : RouterTransport {
        override suspend fun shell(command: String): String =
            if (command == AtScript.PROBE_COMMAND) {
                "@@PROBE_OK busybox-armv7l std 0.2\r\n"
            } else {
                "@@CMD AT^HCSQ?\r\nOK\r\n@@END\r\n"
            }

        override fun close() = Unit
    }
}
