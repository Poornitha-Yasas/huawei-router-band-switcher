package rbs.schedule

import kotlinx.coroutines.runBlocking
import rbs.at.BandMask
import rbs.model.NetMode
import rbs.model.ScanCell
import rbs.model.SupportedCfg
import rbs.model.SysCfg
import rbs.router.ActionResult
import rbs.router.RouterBackend
import rbs.router.RouterCapabilities
import rbs.router.RouterStatus
import rbs.router.Settings
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScheduleEngineTest {
    private val zone = ZoneId.of("UTC")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val b3 = BandMask.mask(listOf(3))
    private val b1 = BandMask.mask(listOf(1))
    private val b40 = BandMask.mask(listOf(40))

    private class MemStore(var state: ScheduleState) : ScheduleStore {
        override fun load() = state
        override fun save(state: ScheduleState) { this.state = state }
    }

    private class FakeRouter(var lte: ULong, var mode: String = "00", val nr: Boolean = false) : RouterBackend {
        val calls = mutableListOf<String>()
        override val capabilities get() = RouterCapabilities(canLockNrBands = nr)
        private fun status() = RouterStatus(
            cfg = SysCfg(mode, "", 0, 2, lte),
            supported = SupportedCfg(listOf("00", "03"), BandMask.mask(listOf(1, 3, 40))),
        )
        override suspend fun readOnce(prev: RouterStatus) = status()
        override suspend fun poll(prev: RouterStatus, includeSlow: Boolean) = status()
        override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
            calls += "lte:${BandMask.hex(mask)}"
            lte = mask
            return ActionResult(true, "ok") to status()
        }
        override suspend fun setMode(mode: NetMode, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
            calls += "mode:${mode.code}"
            this.mode = mode.code
            return ActionResult(true, "ok") to status()
        }
        override suspend fun setNrBands(bands: Set<Int>, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
            calls += "nr:${bands.sorted()}"
            return ActionResult(true, "ok") to status()
        }
        override suspend fun scanCells(): Pair<List<ScanCell>, String> = emptyList<ScanCell>() to ""
        override fun previewBandSwitch(mask: ULong) = ""
        override fun previewModeSwitch(mode: NetMode) = ""
        override fun previewScan() = ""
        override fun close() {}
    }

    @Test fun dailySkipsToAllowedWeekday() {
        val r = ScheduleRule(1, days = 0x1F, minuteOfDay = 480, steps = listOf(BandStep(b3)), created = at("2026-12-04T09:00"))
        assertEquals(at("2026-12-07T08:00"), ScheduleEngine.pending(r, zone))
    }

    @Test fun onceInPastNeverFires() {
        val r = ScheduleRule(1, kind = ScheduleKind.ONCE, onceDate = "2026-12-01", minuteOfDay = 60, steps = listOf(BandStep(b3)), created = at("2026-12-07T10:00"))
        assertNull(ScheduleEngine.pending(r, zone))
    }

    @Test fun rotationStartsImmediatelyAndCycles() {
        val created = at("2026-12-07T10:00")
        val r = ScheduleRule(1, kind = ScheduleKind.ROTATE, intervalMin = 30, steps = listOf(BandStep(b1), BandStep(b3)), created = created)
        assertEquals(created, ScheduleEngine.pending(r, zone))
        assertEquals(b3, r.copy(rotateIndex = 1).stepToApply()?.lte)
        assertEquals(b1, r.copy(rotateIndex = 2).stepToApply()?.lte)
        assertEquals(created + 30 * 60_000, ScheduleEngine.pending(r.copy(lastRun = created), zone))
    }

    @Test fun codecRoundTripAndV1Migration() {
        val r = ScheduleRule(
            7, name = "Night|;x", kind = ScheduleKind.DAILY, days = 3, minuteOfDay = 1320, endMinute = 360,
            steps = listOf(BandStep(b1 or b3, setOf(78, 28), NetMode.LTE)), lastRun = 5, created = 9,
            inWindow = true, revert = BandStep(BandMask.ALL, null, NetMode.AUTO),
        )
        assertEquals(r.copy(name = "Nightx"), ScheduleCodec.decode(ScheduleCodec.encode(listOf(r))).single())
        val v1 = "3|Old|1|ROTATE|480|0||15|1,4|2|0|9"
        val old = ScheduleCodec.decodeV1(v1).single()
        assertEquals(listOf(BandStep(b1), BandStep(b3)), old.steps)
        val store = KeyValueScheduleStore({ if (it == ScheduleCodec.RULES_KEY_V1) v1 else null }, { _, _ -> })
        assertEquals(old, store.load().rules.single())
    }

    @Test fun windowAcrossMidnightSwitchesAndReverts() = runBlocking {
        val router = FakeRouter(lte = b1)
        val store = MemStore(ScheduleState(listOf(ScheduleRule(1, minuteOfDay = 22 * 60, endMinute = 6 * 60, steps = listOf(BandStep(b40)), created = at("2026-12-07T12:00")))))
        assertEquals(at("2026-12-07T22:00"), ScheduleEngine.pending(store.state.rules.single(), zone))
        ScheduleEngine.runDue(store, Settings(), now = at("2026-12-07T22:00"), zone = zone) { router }
        val inside = store.state.rules.single()
        assertTrue(inside.inWindow)
        assertEquals(b1, inside.revert?.lte)
        assertEquals(b40, router.lte)
        assertEquals(at("2026-12-08T06:00"), ScheduleEngine.pending(inside, zone))
        ScheduleEngine.runDue(store, Settings(), now = at("2026-12-08T06:00"), zone = zone) { router }
        val after = store.state.rules.single()
        assertFalse(after.inWindow)
        assertNull(after.revert)
        assertEquals(b1, router.lte)
        assertEquals(at("2026-12-08T22:00"), ScheduleEngine.pending(after, zone))
        assertEquals(2, store.state.history.size)
    }

    @Test fun missedWindowIsSkipped() = runBlocking {
        val router = FakeRouter(lte = b1)
        val store = MemStore(ScheduleState(listOf(ScheduleRule(1, minuteOfDay = 22 * 60, endMinute = 23 * 60, steps = listOf(BandStep(b40)), created = at("2026-12-07T12:00")))))
        ScheduleEngine.runDue(store, Settings(), now = at("2026-12-07T23:30"), zone = zone) { router }
        assertTrue(router.calls.isEmpty())
        assertFalse(store.state.rules.single().inWindow)
        assertFalse(store.state.history.single().ok)
    }

    @Test fun applySkipsUnsupportedNrAndMatchingMode() = runBlocking {
        val router = FakeRouter(lte = b1, mode = "03", nr = false)
        val out = ScheduleEngine.apply(Settings(), BandStep(b3, setOf(78), NetMode.LTE)) { router }
        assertTrue(out.ok)
        assertEquals(listOf("lte:${BandMask.hex(b3)}"), router.calls)
        assertTrue(out.message.contains("NR skipped"))
        assertEquals(NetMode.LTE, out.before?.mode)
    }

    @Test fun historyIsCapped() {
        var s = ScheduleState()
        repeat(30) { s = s.withHistory(HistoryEntry(it.toLong(), "r", "s", true, "m")) }
        assertEquals(ScheduleCodec.HISTORY_MAX, s.history.size)
        assertEquals(29L, s.history.first().at)
        assertEquals(s.history, ScheduleCodec.decodeHistory(ScheduleCodec.encodeHistory(s.history)))
    }

    @Test fun pickerDateConversionRoundTrips() {
        for (d in listOf("1970-01-01", "2000-02-29", "2026-12-07", "2099-12-31")) {
            val ms = ScheduleCodec.dateToUtcMillis(d)!!
            assertEquals(java.time.LocalDate.parse(d).toEpochDay() * 86_400_000L, ms)
            assertEquals(d, ScheduleCodec.utcMillisToDate(ms))
        }
    }

    @Test fun runDueMarksOnceDoneAndDisables() = runBlocking {
        val store = MemStore(ScheduleState(listOf(ScheduleRule(1, kind = ScheduleKind.ONCE, onceDate = "2026-12-07", minuteOfDay = 600, steps = listOf(BandStep(b3)), created = at("2026-12-07T09:00")))))
        val status = ScheduleEngine.runDue(store, Settings(), now = at("2026-12-07T10:00"), zone = zone) { error("offline") }
        assertTrue(status!!.contains("offline"))
        assertFalse(store.state.rules.single().enabled)
        assertNull(ScheduleEngine.runDue(store, Settings(), now = at("2026-12-07T10:05"), zone = zone) { error("x") })
    }
}
