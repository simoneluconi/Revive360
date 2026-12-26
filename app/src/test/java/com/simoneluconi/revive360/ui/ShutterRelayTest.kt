package com.simoneluconi.revive360.ui

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShutterRelayTest {
    @Test
    fun bothVolumeKeysFireOnceOnPress() {
        val relay = ShutterRelay()
        var shots = 0
        relay.trigger = { shots++ }
        assertTrue(relay.onKey(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0))
        assertTrue(relay.onKey(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0))
        assertTrue(relay.onKey(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_UP, 0))
        assertTrue(relay.onKey(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 1))
        assertFalse(relay.onKey(KeyEvent.KEYCODE_POWER, KeyEvent.ACTION_DOWN, 0))
        assertTrue(shots == 2)
    }

    @Test
    fun withoutCaptureBarVolumeKeysAreLeftAlone() {
        val relay = ShutterRelay()
        assertFalse(relay.onKey(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0))
        assertFalse(relay.onKey(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0))
    }
}
