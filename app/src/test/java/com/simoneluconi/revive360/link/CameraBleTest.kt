package com.simoneluconi.revive360.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraBleTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** The SM-C200's record from issue #6: Android rejects it, the name has no AD header. */
    private val c200Record = hex(
        "020102 020106 11073d2c1b0a8e7c6d9f214e3b5a0100c7d9" +
            "47333630522d463843393835" +
            "1009476561722033363020284339383529" + "000000"
    )

    @Test
    fun serviceFoundInTheRawRecord() {
        assertTrue(CameraBle.indexOf(c200Record, hex("3d2c1b0a8e7c6d9f214e3b5a0100c7d9")) >= 0)
    }

    @Test
    fun nameFromTheRawRecord() {
        assertEquals("G360R-F8C985", CameraBle.rawName(c200Record))
    }

    @Test
    fun noNameWithoutOurs() {
        assertNull(CameraBle.rawName(hex("020106 1009476561722033363020284339383529")))
        assertNull(CameraBle.rawName(null))
        assertNull(CameraBle.rawName("G360R-F8".toByteArray()))
    }
}
