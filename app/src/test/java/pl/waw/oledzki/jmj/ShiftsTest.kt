// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShiftsTest {

    /** A trip calling at stops "S0", "S1", … at the given times. */
    private fun trip(varCode: String, vararg times: String) =
        Trip(null, "", varCode, times.mapIndexed { i, t -> StopTime("S$i", t, t) })

    // 107/3-like day: pull-out, three round trips, pull-in. Layovers at the terminus.
    private val day = listOf(
        trip("TD-7WIL", "04:36", "04:50"),                  // 0: pull-out
        trip("TP-A", "05:00", "05:30", "06:00"),            // 1
        trip("TP-B", "06:10", "06:40", "07:10"),            // 2
        trip("TP-A", "12:00", "12:21", "12:45"),            // 3: B takes over mid-trip at 12:21
        trip("TP-B", "12:55", "13:30", "14:00"),            // 4
        trip("TZ-7WIL", "22:00", "22:15"),                  // 5: pull-in
    )

    @Test
    fun `a mid-trip handover cuts that leg between both shifts`() {
        val spans = splitShifts(day, listOf(Shift("A", "04:21", "12:21"), Shift("B", "12:21", "22:20")))!!
        assertEquals(listOf(0..3, 3..5), spans.map { it.legs })
        val a = spans[0].trips(day)
        val b = spans[1].trips(day)
        assertEquals(listOf("S0", "S1"), a.last().stopIds)        // A drives to the handover stop…
        assertEquals("12:21", a.last().arrival)
        assertEquals(listOf("S1", "S2"), b.first().stopIds)       // …and B drives on from it
        assertEquals("12:21", b.first().departure)
    }

    @Test
    fun `a handover in a terminus layover falls between the trips`() {
        // Arrives 07:10, the shift changes at 07:12, the next run leaves at 12:00.
        val spans = splitShifts(day, listOf(Shift("A", "04:21", "07:12"), Shift("B", "07:12", "22:20")))!!
        assertEquals(listOf(0..2, 3..5), spans.map { it.legs })
        assertEquals(day[2], spans[0].trips(day).last())          // whole legs, nothing cut
    }

    @Test
    fun `a shift taking over at a terminus arrival starts with the next trip`() {
        val spans = splitShifts(day, listOf(Shift("A", "04:21", "06:00"), Shift("B", "06:00", "22:20")))!!
        assertEquals(listOf(0..1, 2..5), spans.map { it.legs })
    }

    @Test
    fun `a dodatek's two peaks start at the depot, 15 min before each pull-out`() {
        val dodatek = listOf(
            trip("TD-1", "05:22", "05:30"), trip("TP-A", "05:35", "06:30"), trip("TZ-1", "06:40", "06:55"),
            trip("TD-1", "13:54", "14:05"), trip("TP-A", "14:10", "15:00"), trip("TZ-1", "15:10", "15:25"),
        )
        val spans = splitShifts(dodatek, listOf(Shift("A", "05:07", "07:10"), Shift("B", "13:39", "15:40")))!!
        assertEquals(listOf(0..2, 3..5), spans.map { it.legs })
    }

    @Test
    fun `a night shift runs past midnight, leaving out the previous night's tail`() {
        val night = listOf(
            trip("TP-X", "05:14", "05:45"), trip("TZ-0", "05:46", "05:52"),           // last night's driver
            trip("TD-0", "21:18", "21:26"), trip("TP-N", "23:15", "24:02"),
            trip("TP-N", "28:15", "29:01"), trip("TZ-0", "29:46", "29:52"),           // tomorrow's tail, as 28:xx
        )
        val spans = splitShifts(night, listOf(Shift("A", "21:03", "30:12")))!!
        assertEquals(listOf(2..5), spans.map { it.legs })
    }

    @Test
    fun `a takeover between two stops of a trip is not this timetable`() {
        assertNull(splitShifts(day, listOf(Shift("A", "04:21", "12:30"), Shift("B", "12:30", "22:20"))))
    }

    @Test
    fun `runs after the last shift's end mean the shifts are out of date`() {
        assertNull(splitShifts(day, listOf(Shift("A", "04:21", "12:21"), Shift("B", "12:21", "21:00"))))
    }

    @Test
    fun `a shift with nothing to drive is rejected`() {
        assertNull(splitShifts(day, listOf(Shift("A", "04:21", "12:21"), Shift("B", "12:21", "12:21"), Shift("C", "12:21", "22:20"))))
    }

    private val shiftDay = ShiftDay(emptyMap(), parseShifts(
        """{"date":"2026-12-07","dayType":"PcS","depots":{"R7":"2026-12-07"},"brigades":{
            "107/3":[{"s":"A","from":"04:21","to":"12:21"},{"s":"B","from":"12:21","to":"22:20"}],
            "209/572":[{"s":"A","from":"03:59","to":"12:00"}]}}""",
    ))

    @Test
    fun `shifts are looked up by line and brigade`() {
        assertEquals(listOf("A", "B"), shiftDay.of("107", "3").map { it.letter })
        assertEquals(Shift("B", "12:21", "22:20"), shiftDay.of("107", "3")[1])
        assertTrue(shiftDay.isLikely("107", "3"))
        assertTrue(shiftDay.of("108", "3").isEmpty())
    }

    @Test
    fun `a brigade the dated file doesn't have yet takes the likely shifts`() {
        // 8 Dec 2026: by evening the dated file had only Kleszczowa and Stalowa.
        val day = ShiftDay(
            parseShifts("""{"brigades":{"523/1":[{"s":"A","from":"04:00","to":"12:00"},{"s":"B","from":"12:00","to":"20:00"}]}}"""),
            parseShifts("""{"brigades":{"523/1":[{"s":"A","from":"04:10","to":"12:10"}],
                "107/3":[{"s":"A","from":"04:21","to":"12:21"},{"s":"B","from":"12:21","to":"22:20"}]}}"""),
        )
        assertEquals("12:00", day.of("523", "1")[0].to)
        assertFalse(day.isLikely("523", "1"))
        assertEquals(2, day.of("107", "3").size)
        assertTrue(day.isLikely("107", "3"))
        assertTrue(day.of("108", "3").isEmpty())
        assertFalse(day.isLikely("108", "3"))
    }

    @Test
    fun `brigades numbered 100 and up match on any line they run`() {
        assertEquals(1, shiftDay.of("331", "572").size)
        assertTrue(shiftDay.of("331", "3").isEmpty())
    }
}
