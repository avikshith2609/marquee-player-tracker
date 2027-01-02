package com.brouken.player.info;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which subtitle track to turn on by itself when a video starts: an English one, SRT first, regular
 * subtitles before SDH, and never a forced/signs-only or commentary track unless it is the only one.
 */
public final class SubtitleChoice {

    /** Not a track to pick (not English). */
    public static final int NONE = Integer.MIN_VALUE;

    /** "[AIO Streams] Korean (AIO Streams)": the source tag added by add-ons around the name. */
    private static final Pattern SOURCE_TAG = Pattern.compile("^\\[([^\\]]+)\\]\\s*(.+?)(?:\\s*\\(\\1\\))?$");

    /** The words of a track that only has what's written and sung in the picture, for watching with the dub. */
    private static final Pattern SIGNS = Pattern.compile("\\b(forced|signs?|songs?|karaoke|lyrics|typeset(ting)?)\\b|\\bs\\s?&\\s?s\\b");
    /** The words of one with everything that's said ("Full Subtitles", "Dialogue + Signs"), however it's marked. */
    private static final Pattern FULL = Pattern.compile("\\b(full|dialogues?|dialogs?)\\b");
    private static final Pattern ENGLISH = Pattern.compile("\\b(english|eng)\\b|^en([-_ ](us|gb|uk|au|ca))?$");

    private SubtitleChoice() {
    }

    /** The track's name in lower case, without the add-on's tag. */
    private static String name(String label) {
        return label == null ? "" : splitSourceTag(label)[0].trim().toLowerCase(Locale.ROOT);
    }

    private static boolean signsOnly(String name) {
        return SIGNS.matcher(name).find() && !FULL.matcher(name).find();
    }

    /**
     * Whether the track is in English: from its language code or, if it has none, its name. (One that's called
     * "English…" is, whatever its code: some releases leave the sound's there.)
     */
    public static boolean isEnglish(String language, String label) {
        final String name = name(label);
        if (name.startsWith("english")) {
            return true;
        }
        if (language != null && !language.isEmpty() && !"und".equalsIgnoreCase(language)) {
            final String code = language.toLowerCase(Locale.ROOT).replace('_', '-');
            return code.equals("en") || code.equals("eng") || code.startsWith("en-");
        }
        return ENGLISH.matcher(name).find();
    }

    /**
     * Higher is better; {@link #NONE} for a track that isn't English.
     *
     * @param englishSound whether the video can be heard in English. If it can't, a track marked "forced" has all
     *                     that's said: anime is often marked so, for players to turn it on.
     */
    public static int score(String language, String label, String mimeType, String codecs,
                            boolean forced, boolean isDefault, boolean describesSounds, boolean englishSound) {
        if (!isEnglish(language, label)) {
            return NONE;
        }
        final String name = name(label);
        final String format = MediaInfoText.subtitleFormat(mimeType, codecs);
        int score;
        if ("SRT".equals(format)) {
            score = 40;
        } else if ("PGS".equals(format) || "VobSub".equals(format) || "DVB".equals(format)) {
            score = 10;
        } else {
            score = 30;
        }
        if (signsOnly(name)) {
            score -= 33;
        } else if (forced && !FULL.matcher(name).find()) {
            score -= englishSound ? 30 : 3;
        }
        if (name.matches("(?s).*\\bdub(bed)?\\b.*")) {
            // (the words of the dub, or what's left to read with it)
            score -= 3;
        }
        if (name.matches("(?s).*\\bcommentary\\b.*")) {
            score -= 20;
        }
        if (describesSounds || name.matches("(?s).*\\b(sdh|cc|hearing impaired|hi)\\b.*")) {
            score -= 5;
        }
        if (isDefault) {
            score += 2;
        }
        return score;
    }

    /**
     * An English subtitle in text (SRT, ASS, WebVTT…), which NCP can restyle, that is a real one: not
     * picture-based (PGS, VobSub, DVB) and not forced/signs-only or commentary.
     */
    public static boolean isEnglishText(String language, String label, String mimeType, String codecs, boolean forced,
                                        boolean englishSound) {
        if (!isEnglish(language, label)) {
            return false;
        }
        final String format = MediaInfoText.subtitleFormat(mimeType, codecs);
        if ("PGS".equals(format) || "VobSub".equals(format) || "DVB".equals(format)) {
            return false;
        }
        final String name = name(label);
        return !(forced && englishSound && !FULL.matcher(name).find()) && !signsOnly(name)
                && !name.matches("(?s).*\\bcommentary\\b.*");
    }

    /**
     * Splits "[AIO Streams] Korean (AIO Streams)" into {"Korean", "AIO Streams"}; other names are
     * returned as they are, with no source.
     */
    public static String[] splitSourceTag(String label) {
        if (label == null) {
            return new String[]{null, null};
        }
        final Matcher matcher = SOURCE_TAG.matcher(label.trim());
        if (matcher.matches()) {
            return new String[]{matcher.group(2), matcher.group(1).trim()};
        }
        return new String[]{label, null};
    }
}
