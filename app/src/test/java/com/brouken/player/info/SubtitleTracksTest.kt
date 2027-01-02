package com.brouken.player.info

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** Off turns the subtitles off (GitHub issue 2), whatever the player would pick by itself: asked of its own track selector. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SubtitleTracksTest {

    private fun renderer(type: Int) = object : RendererCapabilities {
        override fun getName() = "renderer $type"
        override fun getTrackType() = type
        override fun supportsFormat(format: Format) =
            RendererCapabilities.create(if (MimeTypes.getTrackType(format.sampleMimeType) == type) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE)
        override fun supportsMixedMimeTypeAdaptation() = RendererCapabilities.ADAPTIVE_NOT_SUPPORTED
    }

    private fun text(id: String, language: String, flags: Int = 0) = TrackGroup(id, Format.Builder().setId(id)
        .setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).setLanguage(language).setSelectionFlags(flags).build())

    private val audio = TrackGroup("audio", Format.Builder().setId("audio").setSampleMimeType(MimeTypes.AUDIO_AAC)
        .setLanguage("en").setChannelCount(2).setSampleRate(48000).build())

    private val selector = DefaultTrackSelector(RuntimeEnvironment.getApplication()).apply {
        init({ }, DefaultBandwidthMeter.getSingletonInstance(RuntimeEnvironment.getApplication()))
    }

    private val japanese = TrackGroup("japanese", Format.Builder().setId("japanese").setSampleMimeType(MimeTypes.AUDIO_AAC)
        .setLanguage("ja").setChannelCount(2).setSampleRate(48000).build())

    /** The id of the subtitle the player shows, or null. */
    private fun shown(vararg subtitles: TrackGroup): String? {
        // (as the player does when its parameters are set)
        selector.onParametersActivated(selector.parameters)
        val result = selector.selectTracks(arrayOf(renderer(C.TRACK_TYPE_AUDIO), renderer(C.TRACK_TYPE_TEXT)),
            TrackGroupArray(audio, *subtitles), MediaSource.MediaPeriodId(Any()), Timeline.EMPTY)
        return result.selections[1]?.selectedFormat?.id
    }

    @Test
    fun offIsOffWithALanguageTheDevicePrefers() {
        val english = text("en", "en")
        selector.setParameters(selector.buildUponParameters().setPreferredTextLanguage("eng"))
        assertEquals("picked by the player itself", "en", shown(english))
        // (as it was: what was picked is cleared, and the player picks it again)
        selector.setParameters(selector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv()))
        assertEquals("en", shown(english))
        selector.setParameters(SubtitleTracks.off(selector.parameters))
        assertNull(shown(english))
    }

    @Test
    fun offIsOffForForcedAndDefaultOnes() {
        val forced = text("forced", "en", C.SELECTION_FLAG_FORCED)
        val default = text("default", "en", C.SELECTION_FLAG_DEFAULT)
        assertEquals("forced", shown(forced))
        assertEquals("default", shown(default))
        selector.setParameters(SubtitleTracks.off(selector.parameters))
        assertNull(shown(forced))
        assertNull(shown(default))
        assertNull(shown(forced, default))
    }

    @Test
    fun onAgainAfterOff() {
        val english = text("en", "en")
        val spanish = text("es", "es")
        selector.setParameters(SubtitleTracks.off(selector.parameters))
        selector.setParameters(SubtitleTracks.on(selector.parameters, spanish, 0))
        assertEquals("es", shown(english, spanish))
        selector.setParameters(SubtitleTracks.off(selector.parameters))
        assertNull(shown(english, spanish))
    }

    /** Anime: its English subtitles are marked "forced", and the show is watched in Japanese. */
    @Test
    fun staysOnWhenTheSoundChangesToJapanese() {
        val english = text("en", "en", C.SELECTION_FLAG_FORCED or C.SELECTION_FLAG_DEFAULT)
        selector.setParameters(SubtitleTracks.asCaptions(selector.parameters, false, null))
        assertEquals("on by itself with English sound", "en", shown(japanese, english))
        selector.setParameters(selector.buildUponParameters().setOverrideForType(TrackSelectionOverride(japanese, 0)))
        assertNull("as it was: off again with Japanese sound", shown(japanese, english))
        selector.setParameters(SubtitleTracks.on(selector.parameters, english, 0))
        assertEquals("en", shown(japanese, english))
    }

    @Test
    fun aCaptionLanguageAloneTurnsNothingOn() {
        val english = text("en", "en", C.SELECTION_FLAG_DEFAULT)
        val fresh = selector.parameters
        selector.setParameters(SubtitleTracks.asCaptions(fresh, false, Locale.US))
        assertNull("captions are off", shown(english, text("es", "es")))
        selector.setParameters(SubtitleTracks.asCaptions(fresh, true, Locale.forLanguageTag("es")))
        assertEquals("captions are on, in Spanish", "es", shown(text("en", "en"), text("es", "es")))
        selector.setParameters(SubtitleTracks.asCaptions(fresh, true, null))
        assertEquals("en", shown(english))
    }
}
