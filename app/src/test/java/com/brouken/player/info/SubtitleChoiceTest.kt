package com.brouken.player.info

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which English subtitle is turned on by itself. */
class SubtitleChoiceTest {

    private class Track(val label: String?, val language: String? = "en", val mime: String = ASS, val forced: Boolean = false,
                        val default: Boolean = false)

    private fun picked(englishSound: Boolean, vararg tracks: Track): String? {
        var best: Track? = null
        var bestScore = SubtitleChoice.NONE
        for (track in tracks) {
            val score = SubtitleChoice.score(track.language, track.label, track.mime, null, track.forced, track.default, false, englishSound)
            if (score > bestScore) {
                bestScore = score
                best = track
            }
        }
        return best?.label
    }

    @Test
    fun animeWithADub() {
        assertEquals("Full Subtitles", picked(true, Track("Signs & Songs", forced = true, default = true), Track("Full Subtitles")))
        assertEquals("English", picked(true, Track("S&S", default = true), Track("English")))
        assertEquals("Dialogue", picked(true, Track("Karaoke", default = true), Track("Dialogue")))
        assertEquals("English (Sub)", picked(true, Track("English (Dub)", default = true), Track("English (Sub)")))
        // (the one with everything is the one marked "forced")
        assertEquals("[Group] Full + Signs", picked(true, Track("Signs"), Track("[Group] Full + Signs", forced = true)))
        assertEquals("English", picked(true, Track("Signs/Songs"), Track("English", forced = true, default = true)))
        // (a real one, for the parts in another language)
        assertEquals("English", picked(true, Track("Forced", forced = true, default = true), Track("English")))
    }

    @Test
    fun animeInJapaneseOnly() {
        assertEquals("English subs", picked(false, Track("Deutsch", "de", default = true), Track("English subs", forced = true)))
        assertTrue("no need to look online", SubtitleChoice.isEnglishText("en", "Group", ASS, null, true, false))
        assertFalse(SubtitleChoice.isEnglishText("en", "Group", ASS, null, true, true))
        assertFalse(SubtitleChoice.isEnglishText("en", "Signs", ASS, null, false, false))
    }

    @Test
    fun englishByCodeOrName() {
        assertTrue(SubtitleChoice.isEnglish("en", null))
        assertTrue(SubtitleChoice.isEnglish("en-US", "CR"))
        assertTrue(SubtitleChoice.isEnglish(null, "[AIO Streams] English (AIO Streams)"))
        assertTrue(SubtitleChoice.isEnglish("und", "ENG sub"))
        assertTrue(SubtitleChoice.isEnglish("", "[Add-on] en"))
        assertTrue(SubtitleChoice.isEnglish(null, "en-US"))
        // (the sound's code left on the subtitle)
        assertTrue(SubtitleChoice.isEnglish("ja", "English"))
        assertFalse(SubtitleChoice.isEnglish("ja", null))
        assertFalse(SubtitleChoice.isEnglish("es", "Spanish (English sound)"))
        assertFalse(SubtitleChoice.isEnglish(null, "Subtitulado en español"))
        assertFalse(SubtitleChoice.isEnglish(null, null))
    }

    /** As before: SRT, then other text, then pictures; SDH after the regular one. */
    @Test
    fun filmsAndSeries() {
        assertEquals("srt", picked(true, Track("pgs", mime = "application/pgs", default = true), Track("ass"), Track("srt", mime = SRT)))
        assertEquals("English", picked(true, Track("English SDH", mime = SRT, default = true), Track("English", mime = SRT)))
        assertEquals("English", picked(true, Track("Commentary", mime = SRT), Track("English", mime = SRT)))
        assertEquals(null, picked(true, Track("French", "fr")))
    }

    private companion object {
        const val ASS = "text/x-ssa"
        const val SRT = "application/x-subrip"
    }
}
