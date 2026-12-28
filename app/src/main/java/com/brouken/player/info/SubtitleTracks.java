package com.brouken.player.info;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;

import java.util.Locale;
import java.util.MissingResourceException;

/** Which subtitles the player shows: none, one that was picked, or what the device's captions ask for. */
public final class SubtitleTracks {

    private SubtitleTracks() {
    }

    /**
     * None at all. (Only clearing what was picked isn't enough: the player then picks one again by itself, in a
     * language it was told to prefer, or one that's marked forced.)
     */
    public static TrackSelectionParameters off(TrackSelectionParameters parameters) {
        return parameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build();
    }

    /** This one. */
    public static TrackSelectionParameters on(TrackSelectionParameters parameters, TrackGroup group, int index) {
        return parameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(new TrackSelectionOverride(group, index))
                .build();
    }

    /**
     * As Android's caption settings say, before anything is picked: with captions on, the video's default subtitle
     * or one in the captions' language; with captions off, none but a forced one. The language alone doesn't ask
     * for subtitles: some phones have one set with captions off.
     */
    public static TrackSelectionParameters asCaptions(TrackSelectionParameters parameters, boolean captionsOn, @Nullable Locale language) {
        final TrackSelectionParameters.Builder builder = parameters.buildUpon();
        if (!captionsOn) {
            return builder.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT).build();
        }
        if (language != null) {
            try {
                builder.setPreferredTextLanguage(language.getISO3Language());
            } catch (MissingResourceException ignored) {
            }
        }
        return builder.build();
    }
}
