// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

class OtherDayTest {

    private val today = LocalDate.of(2026, 12, 9)

    @Test
    fun `today is no other day`() {
        assertNull(otherDay(today, today.atTime(12, 0)))
    }

    @Test
    fun `tomorrow and further ahead count the days`() {
        assertEquals(1L, otherDay(today.plusDays(1), today.atTime(12, 0)))
        assertEquals(3L, otherDay(today.plusDays(3), today.atTime(12, 0)))
    }

    @Test
    fun `yesterday's duty is still current in the small hours`() {
        assertNull(otherDay(today.minusDays(1), today.atTime(1, 30)))
        assertEquals(-1L, otherDay(today.minusDays(1), today.atTime(12, 0)))
    }
}
