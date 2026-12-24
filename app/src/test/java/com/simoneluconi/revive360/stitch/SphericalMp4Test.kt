package com.simoneluconi.revive360.stitch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

class SphericalMp4Test {

    private fun box(type: String, vararg children: ByteArray): ByteArray = raw(type, children.fold(ByteArray(0)) { a, b -> a + b })

    private fun raw(type: String, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + payload.size).putInt(8 + payload.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(payload).array()

    private fun hdlr(handler: String) = raw("hdlr", ByteArray(8) + handler.toByteArray(Charsets.ISO_8859_1) + ByteArray(12))

    private fun stco(vararg offsets: Int) =
        raw("stco", ByteBuffer.allocate(8 + 4 * offsets.size).putInt(0).putInt(offsets.size).apply { offsets.forEach { putInt(it) } }.array())

    private fun co64(vararg offsets: Long) =
        raw("co64", ByteBuffer.allocate(8 + 8 * offsets.size).putInt(0).putInt(offsets.size).apply { offsets.forEach { putLong(it) } }.array())

    private fun track(handler: String, offsets: ByteArray) =
        box("trak", raw("tkhd", ByteArray(84)), box("mdia", hdlr(handler), box("minf", box("stbl", offsets))))

    private val ftyp = raw("ftyp", "isom".toByteArray() + ByteArray(4))
    private val media = ByteArray(64) { it.toByte() }

    private fun write(input: ByteArray): ByteArray {
        val file = File.createTempFile("spherical", ".mp4")
        try {
            file.writeBytes(input)
            return ByteArrayOutputStream().also { SphericalMp4.write(file, it) }.toByteArray()
        } finally {
            file.delete()
        }
    }

    /** Top-level boxes: type to (offset, size). */
    private fun boxes(bytes: ByteArray): Map<String, Pair<Int, Int>> {
        val out = LinkedHashMap<String, Pair<Int, Int>>()
        var offset = 0
        while (offset < bytes.size) {
            val size = ByteBuffer.wrap(bytes).getInt(offset)
            out[String(bytes, offset + 4, 4, Charsets.ISO_8859_1)] = offset to size
            offset += size
        }
        return out
    }

    private fun indexOf(bytes: ByteArray, part: ByteArray): Int =
        (0..bytes.size - part.size).firstOrNull { i -> part.indices.all { bytes[i + it] == part[it] } } ?: -1

    @Test
    fun moovFirstMovesTheChunkOffsets() {
        // The offsets point into mdat, which comes after moov
        fun file(video: Int, audio: Long): ByteArray {
            val moov = box("moov", raw("mvhd", ByteArray(100)), track("vide", stco(video)), track("soun", co64(audio)))
            return ftyp + moov + raw("mdat", media)
        }
        val probe = file(0, 0)
        val mdat = boxes(probe).getValue("mdat").first + 8
        val input = file(mdat, mdat + 32L)
        val output = write(input)

        val added = output.size - input.size
        assertTrue(added > 100)
        val out = boxes(output)
        assertEquals(boxes(input).getValue("moov").second + added, out.getValue("moov").second)
        val newMdat = out.getValue("mdat").first + 8
        assertEquals(mdat + added, newMdat)
        // The same media bytes, where the moved offsets now say
        assertArrayEquals(media, output.copyOfRange(newMdat, newMdat + media.size))
        val stcoAt = indexOf(output, "stco".toByteArray())
        assertEquals(newMdat, ByteBuffer.wrap(output).getInt(stcoAt + 12))
        val co64At = indexOf(output, "co64".toByteArray())
        assertEquals(newMdat + 32L, ByteBuffer.wrap(output).getLong(co64At + 12))
    }

    @Test
    fun theMetadataGoesInTheVideoTrack() {
        val input = ftyp + raw("mdat", media) + box("moov", track("soun", stco(16)), track("vide", stco(16)))
        val output = write(input)
        val xml = indexOf(output, "<GSpherical:ProjectionType>equirectangular".toByteArray())
        assertTrue(xml > 0)
        // After the video track's handler, not the sound's
        val handlers = Regex("hdlr").findAll(String(output, Charsets.ISO_8859_1)).map { it.range.first }.toList()
        assertTrue(xml > handlers[1])
        val moov = boxes(output).getValue("moov")
        assertEquals(output.size, moov.first + moov.second)
        // Media before moov: the offsets stay
        assertEquals(16, ByteBuffer.wrap(output).getInt(indexOf(output, "stco".toByteArray()) + 12))
        // The video track holds the uuid box: its size grew by the same amount as moov
        val tracks = Regex("trak").findAll(String(output, Charsets.ISO_8859_1)).map { it.range.first - 4 }.toList()
        val videoTrack = ByteBuffer.wrap(output).getInt(tracks[1])
        assertEquals(moov.first + moov.second, tracks[1] + videoTrack)
    }
}
