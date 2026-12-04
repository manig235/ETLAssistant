package kr.snu.etlassistant.phase0

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundHoldTest {

    @Test fun firstAcquireStartsAndLastReleaseStops() {
        val h = ForegroundHold()
        assertTrue(h.acquire())
        assertFalse(h.acquire())
        assertFalse(h.release())
        assertTrue(h.release())
    }

    @Test fun acquireAfterTimeoutRestartsWhileStillHeld() {
        val h = ForegroundHold()
        assertTrue(h.acquire())
        h.stopped() // 시간 한도
        assertTrue("붙잡은 쪽이 남아 있어도 다시 띄워야 한다", h.acquire())
        assertFalse(h.acquire())
    }

    @Test fun ensureRestartsOnlyWhenHeldAndStopped() {
        val h = ForegroundHold()
        assertFalse("붙잡은 쪽이 없으면 띄우지 않는다", h.ensure())
        assertTrue(h.acquire())
        assertFalse("떠 있으면 다시 띄우지 않는다", h.ensure())
        h.stopped()
        assertTrue(h.ensure())
        assertFalse(h.ensure())
    }

    @Test fun failedStartIsRetriedNextTime() {
        val h = ForegroundHold()
        assertTrue(h.acquire())
        h.startFailed() // 백그라운드에서 시작 금지
        assertTrue(h.ensure())
    }

    @Test fun releaseAfterTimeoutStillStopsAndResets() {
        val h = ForegroundHold()
        assertTrue(h.acquire())
        h.stopped()
        assertTrue(h.release())
        assertTrue("다 놓은 뒤에는 처음처럼 띄운다", h.acquire())
    }

    @Test fun extraReleaseDoesNotGoNegative() {
        val h = ForegroundHold()
        assertTrue(h.release())
        assertTrue(h.acquire())
    }

    @Test fun lateDestroyOfOldInstanceIsCorrectedByStart() {
        val h = ForegroundHold()
        assertTrue(h.acquire())
        assertTrue(h.release())
        assertTrue(h.acquire())
        h.stopped() // 앞선 인스턴스의 onDestroy가 늦게 옴
        h.started() // 새 인스턴스의 onStartCommand
        assertFalse(h.ensure())
    }
}
