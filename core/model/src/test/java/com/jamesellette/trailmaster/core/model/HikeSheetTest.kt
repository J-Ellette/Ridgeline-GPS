/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class HikeSheetTest {
    private val anchors = mapOf(SheetHeight.MAP_ONLY to 100f, SheetHeight.PEEK to 500f, SheetHeight.FULL to 1200f)
    private val fling = 1000f

    @Test
    fun aSlowReleaseGoesToTheNearestHeight() {
        assertEquals(SheetHeight.MAP_ONLY, HikeSheet.settle(250f, 0f, anchors, fling))
        assertEquals(SheetHeight.PEEK, HikeSheet.settle(700f, 200f, anchors, fling))
        assertEquals(SheetHeight.FULL, HikeSheet.settle(1000f, -200f, anchors, fling))
    }

    @Test
    fun aFlickGoesToTheNextHeightThatWay() {
        assertEquals(SheetHeight.FULL, HikeSheet.settle(520f, 3000f, anchors, fling))
        assertEquals(SheetHeight.MAP_ONLY, HikeSheet.settle(480f, -3000f, anchors, fling))
        // Already at the end: stays there.
        assertEquals(SheetHeight.FULL, HikeSheet.settle(1200f, 3000f, anchors, fling))
        assertEquals(SheetHeight.MAP_ONLY, HikeSheet.settle(100f, -3000f, anchors, fling))
    }

    @Test
    fun tapsStepUpAndComeBackToPeek() {
        assertEquals(SheetHeight.PEEK, HikeSheet.tapped(SheetHeight.MAP_ONLY))
        assertEquals(SheetHeight.FULL, HikeSheet.tapped(SheetHeight.PEEK))
        assertEquals(SheetHeight.PEEK, HikeSheet.tapped(SheetHeight.FULL))
    }

    @Test
    fun peekStatsKeepTheirOrderAndLimit() {
        assertEquals(HikeStat.DEFAULT_PEEK, HikeStat.parse(null))
        assertEquals(HikeStat.DEFAULT_PEEK, HikeStat.parse("NOT_A_STAT"))
        assertEquals(listOf(HikeStat.GRADE, HikeStat.ELAPSED), HikeStat.parse("GRADE,FUTURE,ELAPSED"))
        val four = HikeStat.DEFAULT_PEEK
        assertEquals(four, HikeStat.toggle(four, HikeStat.GRADE))
        assertEquals(listOf(HikeStat.ELAPSED, HikeStat.CLIMB, HikeStat.PACE), HikeStat.toggle(four, HikeStat.DISTANCE))
        assertEquals(listOf(HikeStat.ELAPSED, HikeStat.CLIMB, HikeStat.PACE, HikeStat.GRADE), HikeStat.toggle(listOf(HikeStat.ELAPSED, HikeStat.CLIMB, HikeStat.PACE), HikeStat.GRADE))
        // The last one can't be taken off.
        assertEquals(listOf(HikeStat.PACE), HikeStat.toggle(listOf(HikeStat.PACE), HikeStat.PACE))
        assertEquals(four, HikeStat.parse(HikeStat.format(four)))
    }
}
