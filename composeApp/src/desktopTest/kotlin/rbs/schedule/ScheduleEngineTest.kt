package rbs.schedule

import kotlinx.coroutines.runBlocking
import rbs.at.BandMask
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

    @Test fun dailySkipsToAllowedWeekday() {
        val r = ScheduleRule(1, days = 0x1F, minuteOfDay = 480, masks = listOf(b3), created = at("2026-12-04T09:00"))
        assertEquals(at("2026-12-07T08:00"), ScheduleEngine.pending(r, zone))
    }

    @Test fun dailyEveryDaySameDayLater() {
        val r = ScheduleRule(1, minuteOfDay = 22 * 60, masks = listOf(b3), created = at("2026-12-07T10:00"))
        assertEquals(at("2026-12-07T22:00"), ScheduleEngine.pending(r, zone))
    }

    @Test fun onceInPastNeverFires() {
        val r = ScheduleRule(1, kind = ScheduleKind.ONCE, onceDate = "2026-12-01", minuteOfDay = 60, masks = listOf(b3), created = at("2026-12-07T10:00"))
        assertNull(ScheduleEngine.pending(r, zone))
    }

    @Test fun rotationStartsImmediatelyAndCycles() {
        val created = at("2026-12-07T10:00")
        val r = ScheduleRule(1, kind = ScheduleKind.ROTATE, intervalMin = 30, masks = listOf(b1, b3), created = created)
        assertEquals(created, ScheduleEngine.pending(r, zone))
        assertEquals(b1, r.maskToApply())
        assertEquals(b3, r.copy(rotateIndex = 1).maskToApply())
        assertEquals(b1, r.copy(rotateIndex = 2).maskToApply())
        assertEquals(created + 30 * 60_000, ScheduleEngine.pending(r.copy(lastRun = created), zone))
    }

    @Test fun codecRoundTrip() {
        val r = ScheduleRule(7, name = "Night|;x", kind = ScheduleKind.ROTATE, days = 3, intervalMin = 15, masks = listOf(b1, b3), rotateIndex = 2, lastRun = 5, created = 9)
        val back = ScheduleCodec.decode(ScheduleCodec.encode(listOf(r))).single()
        assertEquals(r.copy(name = "Nightx"), back)
        assertEquals(8 * 60 + 5, ScheduleCodec.parseTime("8:05"))
        assertNull(ScheduleCodec.parseTime("25:00"))
    }

    @Test fun pickerDateConversionRoundTrips() {
        for (d in listOf("1970-01-01", "2000-02-29", "2026-12-07", "2099-12-31")) {
            val ms = ScheduleCodec.dateToUtcMillis(d)!!
            assertEquals(java.time.LocalDate.parse(d).toEpochDay() * 86_400_000L, ms)
            assertEquals(d, ScheduleCodec.utcMillisToDate(ms))
        }
    }

    @Test fun runDueMarksOnceDoneAndDisables() = runBlocking {
        var saved = ScheduleState(listOf(ScheduleRule(1, kind = ScheduleKind.ONCE, onceDate = "2026-12-07", minuteOfDay = 600, masks = listOf(b3), created = at("2026-12-07T09:00"))))
        val store = object : ScheduleStore {
            override fun load() = saved
            override fun save(state: ScheduleState) { saved = state }
        }
        val status = ScheduleEngine.runDue(store, rbs.router.Settings(), now = at("2026-12-07T10:00"), zone = zone) { error("offline") }
        assertTrue(status!!.contains("offline"))
        assertFalse(saved.rules.single().enabled)
        assertNull(ScheduleEngine.runDue(store, rbs.router.Settings(), now = at("2026-12-07T10:05"), zone = zone) { error("x") })
    }
}
