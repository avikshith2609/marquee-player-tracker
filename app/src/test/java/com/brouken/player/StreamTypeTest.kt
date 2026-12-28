package com.brouken.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The names apps give HLS and DASH links, as the player knows them (the cases are DV Player's). */
class StreamTypeTest {

    @Test
    fun hlsAndDash() {
        for (name in listOf("application/x-mpegURL", "application/x-mpegurl", "application/vnd.apple.mpegurl",
            "Application/VND.Apple.MpegURL; charset=utf-8")) assertEquals(MimeTypes.APPLICATION_M3U8, Prefs.streamType(name))
        assertEquals(MimeTypes.APPLICATION_MPD, Prefs.streamType("application/dash+xml"))
    }

    @Test
    fun othersAsTheyAre() {
        assertEquals("video/x-matroska", Prefs.streamType("video/x-matroska"))
        assertNull(Prefs.streamType(null))
    }
}
