package app.glider.core.input

import app.glider.core.input.ShortcutEffect.LISTEN
import app.glider.core.input.ShortcutEffect.VOLUME_UP
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VolumeShortcutTest {
    /** Collects every effect a sequence of events produces, honoring wake requests in time order. */
    private class Driver(mode: VolumeShortcut) {
        val shortcut = VolumeUpShortcut(mode, holdMs = 450, doubleMs = 350)
        val effects = mutableListOf<ShortcutEffect>()
        private var wakeAt: Long? = null

        private fun take(d: KeyDecision): KeyDecision {
            effects += d.effects
            if (d.wakeAt != null) wakeAt = d.wakeAt
            return d
        }

        /** Runs a pending wake if its time is at or before [now]. */
        private fun advance(now: Long) {
            val w = wakeAt ?: return
            if (w <= now) {
                wakeAt = null
                take(shortcut.wake(w))
            }
        }

        fun down(now: Long, repeat: Int = 0): KeyDecision {
            advance(now)
            return take(shortcut.down(now, repeat))
        }

        fun up(now: Long): KeyDecision {
            advance(now)
            return take(shortcut.up(now))
        }

        fun idle(until: Long) = advance(until)
    }

    @Test
    fun offLetsEveryEventThrough() {
        val d = Driver(VolumeShortcut.OFF)
        assertFalse(d.down(0).consume)
        assertFalse(d.up(100).consume)
        d.idle(5_000)
        assertEquals(emptyList(), d.effects)
    }

    @Test
    fun holdListensOnceAfterTheHoldTime() {
        val d = Driver(VolumeShortcut.HOLD)
        assertTrue(d.down(0).consume)
        d.idle(449)
        assertEquals(emptyList(), d.effects)
        d.idle(450)
        assertEquals(listOf(LISTEN), d.effects)
        // Android keeps repeating the held key; nothing more happens, and release changes no volume.
        d.down(500, repeat = 1)
        d.down(550, repeat = 2)
        assertTrue(d.up(900).consume)
        assertEquals(listOf(LISTEN), d.effects)
    }

    @Test
    fun holdAlsoListensFromRepeatsWhenTheTimerIsLate() {
        val s = VolumeUpShortcut(VolumeShortcut.HOLD, holdMs = 450)
        s.down(0, 0)
        assertEquals(listOf(LISTEN), s.down(500, 1).effects)
        assertEquals(emptyList(), s.wake(510).effects)
    }

    @Test
    fun aShortPressInHoldModeStillRaisesTheVolume() {
        val d = Driver(VolumeShortcut.HOLD)
        d.down(0)
        assertTrue(d.up(120).consume)
        d.idle(2_000)
        assertEquals(listOf(VOLUME_UP), d.effects)
    }

    @Test
    fun quickPressesInHoldModeEachRaiseTheVolume() {
        val d = Driver(VolumeShortcut.HOLD)
        d.down(0); d.up(100)
        d.down(200); d.up(300)
        d.down(400); d.up(500)
        d.idle(3_000)
        assertEquals(listOf(VOLUME_UP, VOLUME_UP, VOLUME_UP), d.effects)
    }

    @Test
    fun doublePressListensAndChangesNoVolume() {
        val d = Driver(VolumeShortcut.DOUBLE_PRESS)
        d.down(0); d.up(90)
        d.down(250); d.up(330)
        d.idle(3_000)
        assertEquals(listOf(LISTEN), d.effects)
    }

    @Test
    fun aSinglePressInDoubleModeRaisesTheVolumeAfterTheWindow() {
        val d = Driver(VolumeShortcut.DOUBLE_PRESS)
        d.down(0); d.up(90)
        d.idle(439)
        assertEquals(emptyList(), d.effects)
        d.idle(440)
        assertEquals(listOf(VOLUME_UP), d.effects)
    }

    @Test
    fun twoSlowPressesAreTwoVolumeSteps() {
        val d = Driver(VolumeShortcut.DOUBLE_PRESS)
        d.down(0); d.up(90)
        d.down(1_000); d.up(1_090)
        d.idle(5_000)
        assertEquals(listOf(VOLUME_UP, VOLUME_UP), d.effects)
    }

    @Test
    fun aLateSecondPressWithoutAWakeIsStillTwoVolumeSteps() {
        // The app's timer did not fire before the second press arrived.
        val s = VolumeUpShortcut(VolumeShortcut.DOUBLE_PRESS, doubleMs = 350)
        s.down(0, 0); s.up(90)
        assertEquals(listOf(VOLUME_UP), s.down(600, 0).effects)
        s.up(690)
        assertEquals(listOf(VOLUME_UP), s.wake(1_040).effects)
    }

    @Test
    fun holdingInDoubleModeRampsTheVolumeLikeNormal() {
        val d = Driver(VolumeShortcut.DOUBLE_PRESS)
        d.down(0)
        d.down(500, repeat = 1)
        d.down(550, repeat = 2)
        d.up(600)
        d.idle(3_000)
        assertEquals(listOf(VOLUME_UP, VOLUME_UP), d.effects)
    }

    @Test
    fun resetForgetsAPressInProgress() {
        val d = Driver(VolumeShortcut.HOLD)
        d.down(0)
        d.shortcut.reset()
        // The up of a press Glider no longer tracks goes to Android untouched.
        assertFalse(d.up(100).consume)
        assertEquals(emptyList(), d.effects)
    }
}
