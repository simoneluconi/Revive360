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

    /**
     * The start of a camera JPEG: its EXIF, with the Samsung maker note holding one sample (pitch,
     * roll in tenths of a degree) across tags 0x13 to 0x15, as the Gear 360 writes it.
     */
    private fun jpeg(pitch: Int, roll: Int, withMakerNote: Boolean = true): ByteArray {
        val tiff = ByteBuffer.allocate(160)
        tiff.putShort(0x4d4d).putShort(42).putInt(8)
        // IFD0 at 8: the EXIF IFD at 26
        tiff.putShort(1).putShort(0x8769.toShort()).putShort(4).putInt(1).putInt(26).putInt(0)
        // EXIF IFD at 26: the maker note at 44, or a tag of no interest
        tiff.putShort(1).putShort((if (withMakerNote) 0x927c else 0x9000).toShort()).putShort(7).putInt(94).putInt(44).putInt(0)
        // Maker note at 44, its values at 86
        tiff.putShort(3)
        tiff.putShort(0x13).putShort(7).putInt(8).putInt(86)
        tiff.putShort(0x14).putShort(9).putInt(3).putInt(94)
        tiff.putShort(0x15).putShort(7).putInt(52).putInt(106)
        tiff.putInt(0)
        tiff.putInt(0x30203020).putInt(0).putInt(10).putInt(pitch).putInt(10).putInt(roll).putInt(10)
        val body = tiff.array()
        return ByteBuffer.allocate(4 + 2 + 6 + body.size + 4)
            .putShort(0xffd8.toShort()).putShort(0xffe1.toShort()).putShort((2 + 6 + body.size).toShort())
            .put("Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)).put(body)
            .putShort(0xffda.toShort()).putShort(2).array()
    }

    @Test
    fun readsAPhotoTakenUpsideDown() {
        val tilt = CameraTilt.readJpeg(jpeg(-16, 1806))!!
        assertEquals(-1.6f, tilt.pitch, 0.01f)
        assertEquals(-179.4f, tilt.roll, 0.01f)
        assertTrue(tilt.upsideDown)
        assertEquals(-0.8f, CameraTilt.readJpeg(jpeg(-4, 3592))!!.roll, 0.01f)
    }

    @Test
    fun aPhotoWithoutTheMakerNoteHasNoTilt() {
        assertNull(CameraTilt.readJpeg(jpeg(0, 0, withMakerNote = false)))
        assertNull(CameraTilt.readJpeg(ByteArray(16)))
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
