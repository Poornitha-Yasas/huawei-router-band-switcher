package rbs.router

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import rbs.at.BandMask
import rbs.model.NetMode
import rbs.model.ScanCell
import rbs.model.SupportedCfg
import rbs.model.SysCfg
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class BandSweepTest {
    private class Store(var s: Settings = Settings(pollSec = 60)) : SettingsStore {
        override fun load() = s
        override fun save(settings: Settings) { s = settings }
    }

    private class Fake(private val failOn: Int?) : RouterBackend {
        val writes: MutableList<ULong> = Collections.synchronizedList(mutableListOf())
        private val original = BandMask.mask(listOf(1, 3))
        override val capabilities = RouterCapabilities(canLockBands = true, canScanCells = false, backendLabel = "Fake")
        override suspend fun readOnce(prev: RouterStatus) = prev.copy(
            supported = SupportedCfg(listOf("00"), BandMask.mask(listOf(1, 3, 8))),
            cfg = SysCfg("00", "", 0, 0, original),
            model = "Fake",
        )
        override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus {
            if (failOn != null && writes.lastOrNull() == BandMask.mask(listOf(failOn))) throw IllegalStateException("lost")
            return prev
        }
        override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
            writes += mask
            return ActionResult(true, "ok") to prev
        }
        override suspend fun setMode(mode: NetMode, prev: RouterStatus) = ActionResult(true, "ok") to prev
        override suspend fun scanCells() = emptyList<ScanCell>() to ""
        override fun previewBandSwitch(mask: ULong) = ""
        override fun previewModeSwitch(mode: NetMode) = ""
        override fun previewScan() = ""
        override fun close() = Unit
    }

    private fun run(failOn: Int?): Pair<Fake, UiState> = runBlocking {
        val fake = Fake(failOn)
        val repo = RouterRepository(Store(), services = RepoServices(settleMs = 10)) { fake }
        repo.start("t")
        try {
            withTimeout(5_000) { repo.state.first { it.conn == Conn.Online && it.supportedMask != 0uL } }
            repo.sweepBands()
            delay(200)
            val done = withTimeout(10_000) { repo.state.first { it.busy == null && it.sweep == null && it.lastAction != null } }
            fake to done
        } finally {
            repo.stop("t")
        }
    }

    @Test fun restoresOriginalBandsAfterSweep() {
        val (fake, state) = run(null)
        assertEquals(BandMask.mask(listOf(1, 3)), fake.writes.last())
        assertEquals(4, fake.writes.size)
        assertEquals(true, state.lastAction?.success)
    }

    @Test fun restoresOriginalBandsWhenSweepFails() {
        val (fake, state) = run(3)
        assertEquals(BandMask.mask(listOf(1, 3)), fake.writes.last())
        assertFalse(state.lastAction!!.success)
    }
}
