package com.brouken.player.picture;

/**
 * Black bars that are part of the video itself: an old 4:3 show in a 16:9 file, a wide film in one. Fitted
 * to the screen as it is, such a video has bars all around the picture; how much larger can it be shown for
 * the picture itself to fit the screen, with nothing of it cut?
 *
 * <p>Only for a picture that keeps its shape. Some films change theirs from scene to scene, and making those
 * larger and smaller as they go would be worse than the bars: a picture that turns out wider or taller is
 * shown whole again at once, and a video that does so is left alone from then on.
 *
 * <p>Told the bars as {@link AmbientLightView} finds them, a few times a second while the video plays.
 */
public final class BuiltInBars {

    /** Bars closer than this (a part of the video's width or height) are the same. */
    private static final float NEAR = 0.01f;
    /** The bars have to stay as they are this long; and longer once the picture has been larger. */
    private static final long HOLD_MS = 1000;
    private static final long HOLD_AGAIN_MS = 5000;
    /** Without bars this long in all, a video that gets them later is one that changes its shape. */
    private static final long WHOLE_MS = 20_000;
    /** The same after bars: a logo or a flash over them passes sooner. */
    private static final long WHOLE_AGAIN_MS = 3000;

    private final Side sides = new Side();
    private final Side topBottom = new Side();
    private long last = -1;
    private long hold = HOLD_MS;

    /** Another video. */
    public void reset() {
        sides.reset();
        topBottom.reset();
        last = -1;
        hold = HOLD_MS;
    }

    /** The show's last episode had bars: this one's are taken as soon as they're seen. */
    public void expect() {
        hold = 0;
    }

    /**
     * @param sides            the bar at each side, as a part of the video's width; 0 when there's none, or none known yet
     * @param topBottom        the bar at the top and the bottom, as a part of its height
     * @param reachesSides     there's picture at the sides' very edge now
     * @param reachesTopBottom there's picture at the top's or the bottom's very edge now
     * @return whether {@link #enlarge} may give something else now
     */
    public boolean read(float sides, float topBottom, boolean reachesSides, boolean reachesTopBottom, long nowMs) {
        final long since = last < 0 ? 0 : Math.max(0, Math.min(1000, nowMs - last));
        last = nowMs;
        final boolean one = this.sides.read(sides, reachesSides, since, hold);
        final boolean other = this.topBottom.read(topBottom, reachesTopBottom, since, hold);
        return one || other;
    }

    /** Nothing more to find out: it's a whole picture, or one that changes its shape. */
    public boolean isDone() {
        return sides.leftAlone && topBottom.leftAlone;
    }

    /** How much larger than fitted the video can be shown (1: as it is) on a screen of this size. */
    public float enlarge(float videoAspect, float screenWidth, float screenHeight) {
        if (videoAspect <= 0 || screenWidth <= 0 || screenHeight <= 0) {
            return 1f;
        }
        final float width = Math.min(screenWidth, screenHeight * videoAspect);
        final float height = width / videoAspect;
        final float larger = Math.min(screenWidth / (width * (1 - 2 * sides.bar)), screenHeight / (height * (1 - 2 * topBottom.bar)));
        // (not for a sliver)
        return larger < 1.02f ? 1f : larger;
    }

    /** The bars at two opposite sides. */
    private static final class Side {
        /** The size counted on. */
        float bar;
        boolean leftAlone;
        private float next;
        private long nextFor;
        private int larger;
        private long wholeFor;
        private int times;

        void reset() {
            bar = 0;
            leftAlone = false;
            next = -1;
            nextFor = 0;
            larger = 0;
            wholeFor = 0;
            times = 0;
        }

        Side() {
            reset();
        }

        boolean read(float now, boolean whole, long since, long hold) {
            if (leftAlone) {
                return false;
            }
            if (now < bar - NEAR) {
                // The picture is larger than it's shown (twice in a row: a single flash isn't)
                next = -1;
                if (++larger < 2) {
                    return false;
                }
                larger = 0;
                bar = now < NEAR ? 0 : now;
                wholeFor = WHOLE_MS - WHOLE_AGAIN_MS;
                if (++times >= 2) {
                    leaveAlone();
                }
                return true;
            }
            larger = 0;
            if (whole && (wholeFor += since) >= WHOLE_MS) {
                leaveAlone();
                return false;
            }
            if (now <= bar + NEAR) {
                next = -1;
            } else if (next < 0 || Math.abs(now - next) > NEAR) {
                next = now;
                nextFor = 0;
            } else {
                next = Math.min(next, now);
                nextFor += since;
                if (nextFor >= (times > 0 ? HOLD_AGAIN_MS : hold)) {
                    bar = next;
                    next = -1;
                    return true;
                }
            }
            return false;
        }

        private void leaveAlone() {
            leftAlone = true;
            bar = 0;
        }
    }
}
