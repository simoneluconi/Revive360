package com.simoneluconi.revive360.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShutterKeyTest {
    @Test
    fun pressFiresOnce() {
        assertTrue(ShutterKey.fires(volumeDown = true, down = true, repeat = 0, armed = true))
    }

    @Test
    fun releaseAndHeldRepeatDoNotFire() {
        assertFalse(ShutterKey.fires(volumeDown = true, down = false, repeat = 0, armed = true))
        assertFalse(ShutterKey.fires(volumeDown = true, down = true, repeat = 1, armed = true))
    }

    @Test
    fun otherKeysAndUnarmedShutterDoNothing() {
        assertFalse(ShutterKey.consumes(volumeDown = false, armed = true))
        assertFalse(ShutterKey.consumes(volumeDown = true, armed = false))
        assertFalse(ShutterKey.fires(volumeDown = false, down = true, repeat = 0, armed = true))
        assertFalse(ShutterKey.fires(volumeDown = true, down = true, repeat = 0, armed = false))
    }

    @Test
    fun bothDirectionsOfAnArmedPressAreConsumed() {
        assertTrue(ShutterKey.consumes(volumeDown = true, armed = true))
    }

    @Test
    fun photoShutterArmedWhenIdleOnly() {
        assertTrue(ShutterKey.armed(recordMode = false, recording = false, busy = false, recordBusy = false))
        assertFalse(ShutterKey.armed(recordMode = false, recording = false, busy = true, recordBusy = false))
    }

    @Test
    fun recordToggleArmedInRecordModesAndWhileRecording() {
        assertTrue(ShutterKey.armed(recordMode = true, recording = false, busy = false, recordBusy = false))
        assertTrue(ShutterKey.armed(recordMode = true, recording = true, busy = false, recordBusy = false))
        assertFalse(ShutterKey.armed(recordMode = true, recording = false, busy = false, recordBusy = true))
        assertFalse(ShutterKey.armed(recordMode = true, recording = true, busy = false, recordBusy = true))
    }

    @Test
    fun relayArmsAndDisarms() {
        val relay = ShutterRelay()
        var shots = 0
        relay.trigger = { shots++ }
        relay.trigger?.invoke()
        relay.trigger = null
        relay.trigger?.invoke()
        assertTrue(shots == 1)
    }
}
