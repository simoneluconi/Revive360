package com.simoneluconi.revive360.media

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Puts a camera video's own times right. The camera keeps a fixed time zone of its own (+9 h on
 * the Gear 360), so the controller sets its clock off by the difference for it to show the
 * phone's local time. The file times the controller reports are taken back to true UTC, but the
 * times inside the MP4 (mvhd, tkhd, mdhd: "UTC" seconds since 1904) keep the shift, and Android
 * dates a video from them: a video from Rome showed 8 h early.
 *
 * [fix] compares the MP4's end time with the file's true time and moves every one of those times
 * by the difference, rounded to a quarter of an hour (time zones come in those): the seconds of
 * the recording stay as they were.
 */
object Mp4Times {
    /** Seconds from 1904-01-01 (the MP4 epoch) to 1970-01-01 */
    private const val MP4_EPOCH = 2_082_844_800L
    private const val QUARTER_HOUR = 900L
    /** No zone is further than this from UTC: a larger difference is a wrong clock, left alone */
    private const val MAX_SHIFT_S = 14 * 3600L

    private val CONTAINERS = setOf("moov", "trak", "mdia")
    private val TIMED = setOf("mvhd", "tkhd", "mdhd")

    /**
     * Shifts the times in [file] so that its end is [trueUtcS] (Unix seconds: the file's time as
     * the controller reports it, when the recording ended). The shift applied in seconds, 0 when
     * the times were right already or could not be read (the file is then left as it was).
     */
    fun fix(file: File, trueUtcS: Long): Long = runCatching {
        RandomAccessFile(file, "rw").use { raf ->
            val moov = topLevel(raf).firstOrNull { it.type == "moov" } ?: return 0
            val timed = mutableListOf<Box>()
            collect(raf, moov.payload, moov.end, timed)
            val mvhd = timed.firstOrNull { it.type == "mvhd" } ?: return 0
            val end = endTime(raf, mvhd) ?: return 0
            val shift = ((trueUtcS - end).toDouble() / QUARTER_HOUR).roundToLong() * QUARTER_HOUR
            if (shift == 0L || abs(shift) > MAX_SHIFT_S) return 0
            timed.forEach { shiftTimes(raf, it, shift) }
            shift
        }
    }.getOrDefault(0L)

    /**
     * Moves every time in [file] so that it starts at [startUtcS] (Unix seconds): a video made on
     * the phone from a camera video (the encoder writes the time it was made) takes the original's.
     * False when the times could not be read (the file is then left as it was).
     */
    fun setStart(file: File, startUtcS: Long): Boolean = runCatching {
        RandomAccessFile(file, "rw").use { raf ->
            val moov = topLevel(raf).firstOrNull { it.type == "moov" } ?: return false
            val timed = mutableListOf<Box>()
            collect(raf, moov.payload, moov.end, timed)
            val mvhd = timed.firstOrNull { it.type == "mvhd" } ?: return false
            raf.seek(mvhd.payload)
            val version = raf.readInt() ushr 24
            val created = if (version == 1) raf.readLong() else raf.readInt().toLong() and 0xffffffffL
            if (created == 0L) return false
            val shift = startUtcS + MP4_EPOCH - created
            if (shift != 0L) timed.forEach { shiftTimes(raf, it, shift) }
            true
        }
    }.getOrDefault(false)

    private class Box(val type: String, val start: Long, val payload: Long, val end: Long)

    private fun topLevel(raf: RandomAccessFile): List<Box> {
        val boxes = mutableListOf<Box>()
        var at = 0L
        val length = raf.length()
        while (at + 8 <= length) {
            val box = readBox(raf, at, length) ?: break
            boxes += box
            at = box.end
        }
        return boxes
    }

    /** The box at [at], or null when its header makes no sense within [limit] */
    private fun readBox(raf: RandomAccessFile, at: Long, limit: Long): Box? {
        raf.seek(at)
        var size = raf.readInt().toLong() and 0xffffffffL
        val type = ByteArray(4).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
        var payload = at + 8
        when (size) {
            1L -> { size = raf.readLong(); payload += 8 }
            0L -> size = limit - at
        }
        if (size < payload - at || at + size > limit) return null
        return Box(type, at, payload, at + size)
    }

    private fun collect(raf: RandomAccessFile, from: Long, to: Long, out: MutableList<Box>) {
        var at = from
        while (at + 8 <= to) {
            val box = readBox(raf, at, to) ?: return
            when (box.type) {
                in TIMED -> out += box
                in CONTAINERS -> collect(raf, box.payload, box.end, out)
            }
            at = box.end
        }
    }

    /** mvhd's end in Unix seconds: its modification time, or its creation time plus its length */
    private fun endTime(raf: RandomAccessFile, mvhd: Box): Long? {
        raf.seek(mvhd.payload)
        val version = raf.readInt() ushr 24
        val created: Long
        val modified: Long
        val scale: Long
        val duration: Long
        if (version == 1) {
            created = raf.readLong(); modified = raf.readLong()
            scale = raf.readInt().toLong() and 0xffffffffL; duration = raf.readLong()
        } else {
            created = raf.readInt().toLong() and 0xffffffffL; modified = raf.readInt().toLong() and 0xffffffffL
            scale = raf.readInt().toLong() and 0xffffffffL; duration = raf.readInt().toLong() and 0xffffffffL
        }
        if (created == 0L && modified == 0L) return null
        val length = if (scale > 0) duration / scale else 0
        return maxOf(modified, created + length) - MP4_EPOCH
    }

    /** The creation and modification times of [box] (version 0 or 1) moved by [shift]; zeros stay */
    private fun shiftTimes(raf: RandomAccessFile, box: Box, shift: Long) {
        raf.seek(box.payload)
        val version = raf.readInt() ushr 24
        repeat(2) {
            val at = raf.filePointer
            if (version == 1) {
                val t = raf.readLong()
                if (t != 0L) { raf.seek(at); raf.writeLong(t + shift) }
            } else {
                val t = raf.readInt().toLong() and 0xffffffffL
                if (t != 0L) { raf.seek(at); raf.writeInt((t + shift).toInt()) }
            }
        }
    }
}
