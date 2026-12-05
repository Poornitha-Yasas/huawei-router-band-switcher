package rbs.router

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

class RouterRepositoryTest {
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
            "@@CMD AT^HCSQ?\r\nOK\r\n@@END\r\n"

        override fun close() = Unit
    }
}
