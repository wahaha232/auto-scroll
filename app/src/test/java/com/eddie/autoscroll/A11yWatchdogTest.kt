package com.eddie.autoscroll

import com.eddie.autoscroll.A11yWatchdog.Svc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class A11yWatchdogTest {
    private val me = Svc("com.eddie.autoscroll/com.eddie.autoscroll.AutoScrollService", "com.eddie.autoscroll/.AutoScrollService")
    private val guard = Svc(
        "com.rewardadguard.app/com.rewardadguard.app.service.RewardAdAccessibilityService",
        "com.rewardadguard.app/.service.RewardAdAccessibilityService"
    )
    private val other = "com.other/.Svc"

    @Test fun listedInEitherForm() {
        assertTrue(A11yWatchdog.isListed("${me.short}:$other", me))
        assertTrue(A11yWatchdog.isListed("$other:${me.full}", me))
        assertFalse(A11yWatchdog.isListed(other, me))
        assertFalse(A11yWatchdog.isListed(null, me))
    }

    @Test fun withoutKeepsOthers() {
        assertEquals(other, A11yWatchdog.without("${me.short}:$other:${guard.full}", listOf(me, guard)))
        assertEquals("", A11yWatchdog.without(me.full, listOf(me)))
    }

    @Test fun withAddedOnlyAddsMissing() {
        assertEquals("$other:${me.full}", A11yWatchdog.withAdded(other, listOf(me)))
        assertEquals("${me.short}:$other", A11yWatchdog.withAdded("${me.short}:$other", listOf(me)))
        assertEquals(me.full, A11yWatchdog.withAdded("", listOf(me)))
    }

    @Test fun stalledOnlyWhenSwitchOnAndNotConnected() {
        val raw = "${me.full}:${guard.short}"
        assertEquals(listOf(guard), A11yWatchdog.stalled(raw, listOf(me, guard)) { it == me })
        assertEquals(emptyList<Svc>(), A11yWatchdog.stalled(raw, listOf(me, guard)) { true })
        // 使用者自己關掉的（不在清單裡）絕不算卡住，也就不會被打開。
        assertEquals(listOf(me), A11yWatchdog.stalled(me.full, listOf(me, guard)) { false })
    }

    @Test fun retoggleRoundTripRestoresList() {
        val raw = "$other:${me.short}:${guard.full}"
        val off = A11yWatchdog.without(raw, listOf(me, guard))
        val on = A11yWatchdog.withAdded(off, listOf(me, guard))
        assertTrue(A11yWatchdog.isListed(on, me) && A11yWatchdog.isListed(on, guard) && on.startsWith(other))
    }
}
