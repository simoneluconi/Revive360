package com.simoneluconi.revive360.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SaveFolderTest {

    @Test
    fun picturesAndMoviesByDefault() {
        val folder = SaveFolder()
        assertEquals("Pictures/Revive360", folder.photos)
        assertEquals("Movies/Revive360", folder.videos)
        assertEquals("Download/Revive360", folder.others)
        assertEquals("Revive360", folder.label)
    }

    @Test
    fun dcimTakesPhotosAndVideosTogether() {
        val folder = SaveFolder(SavePlace.DCIM, "Gear 360")
        assertEquals("DCIM/Gear 360", folder.photos)
        assertEquals("DCIM/Gear 360", folder.videos)
        assertEquals("Download/Gear 360", folder.others)
        assertEquals("DCIM/Gear 360", folder.label)
    }

    @Test
    fun namesAreTrimmedAndChecked() {
        assertEquals("Holidays 2026", SaveFolder.cleanName("  Holidays 2026 "))
        assertEquals("Été", SaveFolder.cleanName("Été"))
        assertNull(SaveFolder.cleanName("   "))
        assertNull(SaveFolder.cleanName("a/b"))
        assertNull(SaveFolder.cleanName("a\\b"))
        assertNull(SaveFolder.cleanName("what?"))
        assertNull(SaveFolder.cleanName(".hidden"))
        assertNull(SaveFolder.cleanName("x".repeat(61)))
    }
}
