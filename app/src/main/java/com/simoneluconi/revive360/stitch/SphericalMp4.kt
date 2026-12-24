package com.simoneluconi.revive360.stitch

import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Marks an MP4 as a 360 video: the Spherical Video V1 box (Google's spherical-video RFC, what
 * YouTube, Facebook and the 360 players read) added to the video track. Everything else is copied
 * byte for byte; the moov box grows, so when it comes before the media data the chunk offsets move
 * with it.
 */
object SphericalMp4 {
    /** The box type of the V1 metadata: a uuid box with this id. */
    private val UUID = byteArrayOf(
        0xff.toByte(), 0xcc.toByte(), 0x82.toByte(), 0x63, 0xf8.toByte(), 0x55, 0x4a, 0x93.toByte(),
        0x88.toByte(), 0x14, 0x58, 0x7a, 0x02, 0x52, 0x1f, 0xdd.toByte(),
    )

    /** Boxes whose payload is only other boxes, on the way to the video track and its chunk offsets. */
    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl")

    fun xml(software: String): String =
        """<?xml version="1.0"?><rdf:SphericalVideo xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" """ +
            """xmlns:GSpherical="http://ns.google.com/videos/1.0/spherical/">""" +
            "<GSpherical:Spherical>true</GSpherical:Spherical>" +
            "<GSpherical:Stitched>true</GSpherical:Stitched>" +
            "<GSpherical:StitchingSoftware>$software</GSpherical:StitchingSoftware>" +
            "<GSpherical:ProjectionType>equirectangular</GSpherical:ProjectionType>" +
            "</rdf:SphericalVideo>"

    /** [source] (an MP4 with one video track) to [out], with the 360 metadata. */
    fun write(source: File, out: OutputStream, software: String = "Revive360") {
        RandomAccessFile(source, "r").use { file ->
            val boxes = topLevel(file)
            val moov = boxes.firstOrNull { it.type == "moov" } ?: error("no moov box")
            val bytes = ByteArray(moov.size.toInt())
            file.seek(moov.offset)
            file.readFully(bytes)
            val added = uuidBox(xml(software).toByteArray(Charsets.UTF_8))
            val rebuilt = withSphericalTrack(bytes, added)
            // The media data after the moov box moves by what it grew
            val delta = (rebuilt.size - bytes.size).toLong()
            shiftChunkOffsets(rebuilt, 0, rebuilt.size, moov.offset + moov.size, delta)

            val buffer = ByteArray(1 shl 16)
            for (box in boxes) {
                if (box === moov) {
                    out.write(rebuilt)
                    continue
                }
                file.seek(box.offset)
                var left = box.size
                while (left > 0) {
                    val n = file.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    check(n > 0) { "${source.name} ends inside its ${box.type} box" }
                    out.write(buffer, 0, n)
                    left -= n
                }
            }
        }
    }

    private class Box(val type: String, val offset: Long, val size: Long)

    private fun topLevel(file: RandomAccessFile): List<Box> {
        val boxes = ArrayList<Box>()
        val length = file.length()
        var offset = 0L
        while (offset + 8 <= length) {
            file.seek(offset)
            var size = file.readInt().toLong() and 0xFFFFFFFFL
            val type = ByteArray(4).also { file.readFully(it) }.toString(Charsets.ISO_8859_1)
            if (size == 1L) size = file.readLong()
            if (size == 0L) size = length - offset
            check(size >= 8 && offset + size <= length) { "bad $type box at $offset" }
            boxes += Box(type, offset, size)
            offset += size
        }
        return boxes
    }

    private fun uuidBox(payload: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + 16 + payload.size).putInt(8 + 16 + payload.size).put("uuid".toByteArray(Charsets.ISO_8859_1))
            .put(UUID).put(payload).array()

    /** [moov] with [added] at the end of its video track (both boxes' sizes grown by it). */
    internal fun withSphericalTrack(moov: ByteArray, added: ByteArray): ByteArray {
        val buffer = ByteBuffer.wrap(moov)
        var offset = 8
        while (offset + 8 <= moov.size) {
            val size = buffer.getInt(offset)
            check(size >= 8 && offset + size <= moov.size) { "bad box in moov at $offset" }
            if (type(moov, offset) == "trak" && handler(moov, offset + 8, offset + size) == "vide") {
                val end = offset + size
                val out = ByteBuffer.allocate(moov.size + added.size)
                out.put(moov, 0, end).put(added).put(moov, end, moov.size - end)
                out.putInt(0, moov.size + added.size)
                out.putInt(offset, size + added.size)
                return out.array()
            }
            offset += size
        }
        error("no video track")
    }

    /** The handler type (vide, soun...) of the track whose children are [start] to [end]. */
    private fun handler(bytes: ByteArray, start: Int, end: Int): String? {
        val buffer = ByteBuffer.wrap(bytes)
        var offset = start
        while (offset + 8 <= end) {
            val size = buffer.getInt(offset)
            if (size < 8 || offset + size > end) return null
            when (type(bytes, offset)) {
                // Version and flags, pre_defined, then the handler type
                "hdlr" -> return String(bytes, offset + 16, 4, Charsets.ISO_8859_1)
                "mdia" -> handler(bytes, offset + 8, offset + size)?.let { return it }
            }
            offset += size
        }
        return null
    }

    /** Adds [delta] to every chunk offset (stco, co64) at or past [from], in the boxes [start] to [end]. */
    private fun shiftChunkOffsets(bytes: ByteArray, start: Int, end: Int, from: Long, delta: Long) {
        if (delta == 0L) return
        val buffer = ByteBuffer.wrap(bytes)
        var offset = start
        while (offset + 8 <= end) {
            val size = buffer.getInt(offset)
            check(size >= 8 && offset + size <= end) { "bad box at $offset" }
            when (val type = type(bytes, offset)) {
                in CONTAINERS -> shiftChunkOffsets(bytes, offset + 8, offset + size, from, delta)
                "stco", "co64" -> {
                    val count = buffer.getInt(offset + 12)
                    val wide = type == "co64"
                    for (i in 0 until count) {
                        val at = offset + 16 + i * if (wide) 8 else 4
                        if (wide) {
                            val v = buffer.getLong(at)
                            if (v >= from) buffer.putLong(at, v + delta)
                        } else {
                            val v = buffer.getInt(at).toLong() and 0xFFFFFFFFL
                            if (v >= from) {
                                val next = v + delta
                                check(next <= 0xFFFFFFFFL) { "chunk offset past 4 GB" }
                                buffer.putInt(at, next.toInt())
                            }
                        }
                    }
                }
            }
            offset += size
        }
    }

    private fun type(bytes: ByteArray, offset: Int) = String(bytes, offset + 4, 4, Charsets.ISO_8859_1)
}
