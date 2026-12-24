package com.simoneluconi.revive360.stitch

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * How the camera stood while it filmed, from the `vrot` box its videos carry (moov/udta): a sample
 * about every half second of three angles, each a big-endian rational in degrees. The first is
 * always 0 (no compass); the second is the tilt about the axis across the lenses; the third, the
 * turn about the lenses' own axis: about 0 standing, about 180 upside down. They are measured from
 * gravity, so they hold from the first sample.
 */
data class CameraTilt(
    /** About the axis across the lenses, degrees. */
    val pitch: Float,
    /** About the lenses' axis, degrees in -180..180: 0 standing, +-180 upside down. */
    val roll: Float,
) {
    /** The camera stood upside down rather than tilted. */
    val upsideDown: Boolean get() = kotlin.math.abs(roll) > 90f

    /**
     * The stitcher's orientation (world to picture, column-major) that puts the horizon back: the
     * camera's own tilt.
     */
    fun orientation(): FloatArray = Mat3.multiply(
        Mat3.rotation(0f, 0f, Math.toRadians(roll.toDouble()).toFloat() * ROLL_SIGN),
        Mat3.rotation(0f, Math.toRadians(pitch.toDouble()).toFloat() * PITCH_SIGN, 0f),
    )

    companion object {
        // The camera's angles against the stitcher's axes, checked on videos filmed upside down
        // and leaning 43 degrees towards the lens on the record button's side
        private const val ROLL_SIGN = 1f
        private const val PITCH_SIGN = -1f

        /** Boxes whose payload is only other boxes, on the way to `vrot`. */
        private val CONTAINERS = setOf("moov", "udta")

        /** The tilt of an MP4 [file], or null when it has no `vrot` box (another camera, an edited copy). */
        fun read(file: FileChannel): CameraTilt? = find(file, 0L, file.size(), listOf("moov", "udta", "vrot"))?.let(::parse)

        /**
         * The angles of a `vrot` payload, averaged over the whole video (as angles: 359 and 1
         * average to 0), so a hand that moved for a moment does not set the level.
         */
        fun parse(payload: ByteArray): CameraTilt? {
            val data = ByteBuffer.wrap(payload)
            if (payload.size < 8) return null
            data.int // version
            val count = data.int
            var pitchSin = 0.0; var pitchCos = 0.0; var rollSin = 0.0; var rollCos = 0.0
            var n = 0
            while (n < count && data.remaining() >= SAMPLE_BYTES) {
                rational(data) // always 0
                val pitch = Math.toRadians(rational(data) ?: return null)
                val roll = Math.toRadians(rational(data) ?: return null)
                pitchSin += sin(pitch); pitchCos += cos(pitch)
                rollSin += sin(roll); rollCos += cos(roll)
                n++
            }
            if (n == 0) return null
            return CameraTilt(
                pitch = Math.toDegrees(atan2(pitchSin, pitchCos)).toFloat(),
                roll = Math.toDegrees(atan2(rollSin, rollCos)).toFloat(),
            )
        }

        private const val SAMPLE_BYTES = 24

        private fun rational(data: ByteBuffer): Double? {
            val num = data.int
            val den = data.int
            return if (den == 0) null else num.toDouble() / den
        }

        /** The payload of the box at [path] between [start] and [end] of [file]. */
        private fun find(file: FileChannel, start: Long, end: Long, path: List<String>): ByteArray? {
            var offset = start
            val header = ByteBuffer.allocate(16)
            while (offset + 8 <= end) {
                header.clear().limit(8)
                if (file.read(header, offset) < 8) return null
                header.flip()
                var size = header.int.toLong() and 0xffffffffL
                val type = String(ByteArray(4).also { header.get(it) }, Charsets.ISO_8859_1)
                var headerSize = 8L
                if (size == 1L) {
                    header.clear().limit(8)
                    if (file.read(header, offset + 8) < 8) return null
                    header.flip()
                    size = header.long
                    headerSize = 16L
                } else if (size == 0L) {
                    size = end - offset
                }
                if (size < headerSize || offset + size > end) return null
                if (type == path.first()) {
                    if (path.size == 1) {
                        if (size - headerSize > MAX_PAYLOAD) return null
                        val payload = ByteBuffer.allocate((size - headerSize).toInt())
                        while (payload.hasRemaining()) if (file.read(payload, offset + headerSize + payload.position()) < 0) return null
                        return payload.array()
                    }
                    if (type in CONTAINERS) return find(file, offset + headerSize, offset + size, path.drop(1))
                }
                offset += size
            }
            return null
        }

        /** A `vrot` of hours of video stays far below this. */
        private const val MAX_PAYLOAD = 4L shl 20
    }
}
