package com.simoneluconi.revive360.ui

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShutterKeyTest {
    @Test
    fun bothVolumeKeysAreTheShutter() {
        assertTrue(ShutterKey.isVolume(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertTrue(ShutterKey.isVolume(KeyEvent.KEYCODE_VOLUME_UP))
        assertFalse(ShutterKey.isVolume(KeyEvent.KEYCODE_POWER))
        assertFalse(ShutterKey.isVolume(KeyEvent.KEYCODE_BACK))
    }

    @Test
    fun pressFiresOnce() {
        assertTrue(ShutterKey.fires(volume = true, down = true, repeat = 0, usable = true))
    }

    @Test
    fun releaseAndHeldRepeatDoNotFire() {
        assertFalse(ShutterKey.fires(volume = true, down = false, repeat = 0, usable = true))
        assertFalse(ShutterKey.fires(volume = true, down = true, repeat = 1, usable = true))
    }

    @Test
    fun otherKeysAndUnownedShutterDoNothing() {
        assertFalse(ShutterKey.consumes(volume = false, owned = true))
        assertFalse(ShutterKey.consumes(volume = true, owned = false))
        assertFalse(ShutterKey.fires(volume = false, down = true, repeat = 0, usable = true))
        assertFalse(ShutterKey.fires(volume = true, down = true, repeat = 0, usable = false))
    }

    @Test
    fun bothDirectionsOfAnOwnedPressAreConsumed() {
        assertTrue(ShutterKey.consumes(volume = true, owned = true))
    }

    @Test
    fun photoShutterUsableWhenIdleOnly() {
        assertTrue(ShutterKey.usable(recordMode = false, recording = false, busy = false, recordBusy = false))
        assertFalse(ShutterKey.usable(recordMode = false, recording = false, busy = true, recordBusy = false))
    }

    @Test
    fun recordToggleUsableInRecordModesAndWhileRecording() {
        assertTrue(ShutterKey.usable(recordMode = true, recording = false, busy = false, recordBusy = false))
        assertTrue(ShutterKey.usable(recordMode = true, recording = true, busy = false, recordBusy = false))
        assertFalse(ShutterKey.usable(recordMode = true, recording = false, busy = false, recordBusy = true))
        assertFalse(ShutterKey.usable(recordMode = true, recording = true, busy = false, recordBusy = true))
    }

    @Test
    fun relayOwnsAndFires() {
        val relay = ShutterRelay()
        var shots = 0
        relay.owned = true
        assertTrue(ShutterKey.consumes(volume = true, owned = relay.owned))
        relay.trigger = { shots++ }
        assertTrue(ShutterKey.fires(volume = true, down = true, repeat = 0, usable = relay.trigger != null))
        relay.trigger?.invoke()
        relay.trigger = null
        assertTrue(ShutterKey.consumes(volume = true, owned = relay.owned))
        assertFalse(ShutterKey.fires(volume = true, down = true, repeat = 0, usable = relay.trigger != null))
        relay.trigger?.invoke()
        relay.owned = false
        assertFalse(ShutterKey.consumes(volume = true, owned = relay.owned))
        assertTrue(shots == 1)
    }
}
