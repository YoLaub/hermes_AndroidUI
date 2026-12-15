package com.example.hermes.tdah.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** A photo drop (issue #61): what the agent receives, what the person sees, which files are refused. */
class PhotoDropTest {

    private val ref = "0123456789abcdef0123456789abcdef.jpg"

    @Test
    fun theAgentGetsTheWordsAndTheFileRefOnItsOwnLine() {
        assertEquals("Courrier de la mairie\n\n[Photo TDAH : file_ref=$ref]", PhotoDrop.message("  Courrier de la mairie ", ref))
        assertEquals("Photo déposée\n\n[Photo TDAH : file_ref=$ref]", PhotoDrop.message(" ", ref))
    }

    @Test
    fun thePersonSeesThePhotoAndTheirWordsNeverTheRef() {
        assertEquals("Photo déposée · Courrier de la mairie", PhotoDrop.shown(PhotoDrop.message("Courrier de la mairie", ref)))
        assertEquals("Photo déposée", PhotoDrop.shown(PhotoDrop.message("", ref)))
        assertEquals("Photo déposée", PhotoDrop.shown(PhotoDrop.message("", ref) + "\n\n[Attached files: photo.jpg]"))
        assertEquals("Une note sans photo", PhotoDrop.shown("Une note sans photo"))
    }

    @Test
    fun onlyJpegPngOrWebpUnderTenMegabytesIsAccepted() {
        assertNull(PhotoDrop.refusal("image/jpeg", 3_000_000))
        assertNull(PhotoDrop.refusal("image/png", 1))
        assertNull(PhotoDrop.refusal("image/webp", 1))
        assertEquals(PhotoDrop.WRONG_TYPE, PhotoDrop.refusal("image/heic", 1))
        assertEquals(PhotoDrop.WRONG_TYPE, PhotoDrop.refusal(null, 1))
        assertEquals(PhotoDrop.TOO_BIG, PhotoDrop.refusal("image/jpeg", 10L * 1024 * 1024 + 1))
        assertNotNull(PhotoDrop.refusal("image/jpeg", 0))
    }
}
