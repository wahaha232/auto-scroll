package com.eddie.autoscroll

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundPolicyTest {
    private val target = ScrollSettings(mode = Mode.TARGET_APP, allowedApps = setOf("a.ok", "b.ok"))
    private val global = ScrollSettings(mode = Mode.GLOBAL)

    @Test fun globalAlwaysStarts() { assertTrue(ForegroundPolicy.canStart(global, "x")); assertTrue(ForegroundPolicy.canStart(global, null)) }

    @Test fun targetStartsOnlyInAllowList() {
        assertTrue(ForegroundPolicy.canStart(target, "a.ok"))
        assertFalse(ForegroundPolicy.canStart(target, "c.bad"))
        assertFalse(ForegroundPolicy.canStart(target, null))
        assertFalse(ForegroundPolicy.canStart(target.copy(allowedApps = emptySet()), "a.ok"))
    }

    @Test fun targetStopsWhenLeavingAllowList() {
        assertTrue(ForegroundPolicy.canContinue(target, "b.ok", "a.ok"))
        assertFalse(ForegroundPolicy.canContinue(target, "c.bad", "a.ok"))
    }

    @Test fun globalCrossAppOnContinuesAnywhere() { assertTrue(ForegroundPolicy.canContinue(global, "other", "start")) }

    @Test fun globalCrossAppOffStopsOnSwitch() {
        val g = global.copy(crossAppInGlobal = false)
        assertTrue(ForegroundPolicy.canContinue(g, "start", "start"))
        assertFalse(ForegroundPolicy.canContinue(g, "other", "start"))
    }

    @Test fun defaultsAreSane() {
        val d = ScrollSettings()
        assertEquals(Mode.GLOBAL, d.mode); assertEquals(0, d.loopCount); assertEquals(0, d.autoStopMinutes)
    }
}

class PingPongTest {
    private val s = ScrollSettings(direction = Direction.UP_DOWN, pingPongCount = 3)
    @Test fun sequenceIsUpNThenDownN() {
        val d = (0..8).map { effectiveDirection(s, it) }
        assertEquals(List(3) { Direction.UP } + List(3) { Direction.DOWN } + List(3) { Direction.UP }, d)
    }
    @Test fun otherDirectionsUnchanged() {
        assertEquals(Direction.LEFT, effectiveDirection(s.copy(direction = Direction.LEFT), 5))
    }
    @Test fun countOneAlternates() {
        val one = s.copy(pingPongCount = 1)
        assertEquals(listOf(Direction.UP, Direction.DOWN, Direction.UP), (0..2).map { effectiveDirection(one, it) })
    }
}
