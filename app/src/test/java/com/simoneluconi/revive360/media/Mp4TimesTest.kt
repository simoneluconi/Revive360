package com.simoneluconi.revive360.media

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile

class Mp4TimesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val epoch = 2_082_844_800L
    /** 2026-12-28 19:40:00 UTC+1, the true end of the recording */
    private val trueEnd = 1_798_483_200L
    /** What the camera writes: its clock 8 h behind UTC (own zone +9 h, phone +1 h) */
    private val cameraShift = -8 * 3600L

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply { writeInt(8 + payload.size); writeBytes(type); write(payload) }
        return out.toByteArray()
    }

    /** A full box with version 0 or 1 times, then [rest] */
    private fun timed(type: String, version: Int, created: Long, modified: Long, rest: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(version shl 24)
            if (version == 1) { writeLong(created); writeLong(modified) } else { writeInt(created.toInt()); writeInt(modified.toInt()) }
            write(rest)
        }
        return box(type, out.toByteArray())
    }

    /** timescale 1000 and a 13 s length, as mvhd has them after its times (version 0) */
    private fun mvhdRest(): ByteArray = ByteArrayOutputStream().also {
        DataOutputStream(it).apply { writeInt(1000); writeInt(13_000); write(ByteArray(80)) }
    }.toByteArray()

    private fun cameraMp4(version: Int = 0): File {
        val end = trueEnd + cameraShift + epoch
        val start = end - 13
        val mvhd = if (version == 1) {
            box("mvhd", ByteArrayOutputStream().also {
                DataOutputStream(it).apply { writeInt(1 shl 24); writeLong(start); writeLong(start); writeInt(1000); writeLong(13_000); write(ByteArray(80)) }
            }.toByteArray())
        } else {
            timed("mvhd", 0, start, start, mvhdRest())
        }
        val trak = box("trak", timed("tkhd", version, start, start, ByteArray(20)) + box("mdia", timed("mdhd", version, start, start, ByteArray(8))))
        val bytes = box("ftyp", "mp42isom".toByteArray()) + box("moov", mvhd + trak) + box("mdat", ByteArray(64))
        return tmp.newFile().apply { writeBytes(bytes) }
    }

    /** The creation times of mvhd, tkhd and mdhd, in Unix seconds */
    private fun creationTimes(file: File, version: Int = 0): List<Long> {
        val bytes = file.readBytes()
        return listOf("mvhd", "tkhd", "mdhd").map { type ->
            val at = String(bytes, Charsets.ISO_8859_1).indexOf(type) + 4 + 4
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(at.toLong())
                (if (version == 1) raf.readLong() else raf.readInt().toLong() and 0xffffffffL) - epoch
            }
        }
    }

    @Test
    fun movesTheCameraTimesBackToUtc() {
        val file = cameraMp4()
        assertEquals(-cameraShift, Mp4Times.fix(file, trueEnd))
        assertEquals(List(3) { trueEnd - 13 }, creationTimes(file))
    }

    @Test
    fun handlesVersionOneBoxes() {
        val file = cameraMp4(version = 1)
        assertEquals(-cameraShift, Mp4Times.fix(file, trueEnd))
        assertEquals(List(3) { trueEnd - 13 }, creationTimes(file, version = 1))
    }

    @Test
    fun keepsTheSecondsOfTheRecording() {
        // The file's time a few seconds after the MP4's end (written, then closed): still 8 h
        val file = cameraMp4()
        assertEquals(-cameraShift, Mp4Times.fix(file, trueEnd + 4))
        assertEquals(List(3) { trueEnd - 13 }, creationTimes(file))
    }

    @Test
    fun leavesRightTimesAlone() {
        val file = cameraMp4()
        val before = file.readBytes()
        assertEquals(0L, Mp4Times.fix(file, trueEnd + cameraShift))
        assertEquals(before.toList(), file.readBytes().toList())
    }

    @Test
    fun leavesAFileWithoutMoovAlone() {
        val file = tmp.newFile().apply { writeBytes(box("ftyp", "mp42isom".toByteArray())) }
        assertEquals(0L, Mp4Times.fix(file, trueEnd))
    }

    @Test
    fun setsTheStartOfAVideoMadeOnThePhone() {
        val file = cameraMp4()
        assertEquals(true, Mp4Times.setStart(file, trueEnd - 13 + 3600))
        assertEquals(List(3) { trueEnd - 13 + 3600 }, creationTimes(file))
    }

    @Test
    fun leavesAnImplausibleClockAlone() {
        // Years apart: a camera clock never set, not a time zone
        val file = cameraMp4()
        assertEquals(0L, Mp4Times.fix(file, trueEnd + 400L * 24 * 3600))
    }
}
