package com.simoneluconi.revive360.stitch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

class CameraTiltTest {

    private fun raw(type: String, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + payload.size).putInt(8 + payload.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(payload).array()

    /** A `vrot` payload as the camera writes it: (0, pitch, roll) in tenths of a degree. */
    private fun vrot(vararg samples: Pair<Int, Int>): ByteArray {
        val data = ByteBuffer.allocate(8 + 24 * samples.size).putInt(0).putInt(samples.size)
        for ((pitch, roll) in samples) data.putInt(0).putInt(10).putInt(pitch).putInt(10).putInt(roll).putInt(10)
        return data.array()
    }

    @Test
    fun standingCameraIsLevel() {
        val tilt = CameraTilt.parse(vrot(-6 to 3589, -3 to 3592))!!
        assertEquals(-0.45f, tilt.pitch, 0.01f)
        assertEquals(-0.95f, tilt.roll, 0.01f)
        assertFalse(tilt.upsideDown)
    }

    @Test
    fun upsideDownCameraIsFound() {
        val tilt = CameraTilt.parse(vrot(17 to 1965, 10 to 1975))!!
        assertEquals(-163f, tilt.roll, 0.01f)
        assertTrue(tilt.upsideDown)
    }

    @Test
    fun anglesAverageAcrossZero() {
        assertEquals(0f, CameraTilt.parse(vrot(0 to 3590, 0 to 10))!!.roll, 0.01f)
    }

    @Test
    fun emptyOrBrokenGivesNothing() {
        assertNull(CameraTilt.parse(ByteArray(4)))
        assertNull(CameraTilt.parse(vrot()))
    }

    @Test
    fun readsTheBoxFromAFile() {
        val moov = raw("moov", raw("mvhd", ByteArray(100)) + raw("udta", raw("smta", ByteArray(18)) + raw("vrot", vrot(0 to 1800))))
        val file = File.createTempFile("tilt", ".mp4")
        try {
            file.writeBytes(raw("ftyp", ByteArray(8)) + raw("mdat", ByteArray(64)) + moov)
            RandomAccessFile(file, "r").use { assertEquals(180f, kotlin.math.abs(CameraTilt.read(it.channel)!!.roll), 0.01f) }
            file.writeBytes(raw("ftyp", ByteArray(8)) + raw("moov", raw("mvhd", ByteArray(100))))
            RandomAccessFile(file, "r").use { assertNull(CameraTilt.read(it.channel)) }
        } finally {
            file.delete()
        }
    }
}
