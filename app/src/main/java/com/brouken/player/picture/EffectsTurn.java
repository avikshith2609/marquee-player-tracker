package com.brouken.player.picture;

import android.content.Context;
import android.graphics.Matrix;

import androidx.media3.common.Effect;
import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.effect.GlEffect;
import androidx.media3.effect.GlShaderProgram;
import androidx.media3.effect.MatrixTransformation;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The video effects are changed one change at a time. Media3 takes a change in once the frames it has ready
 * are shown, which its playback thread does; a second change before that makes that same thread wait for the
 * first, for good: the picture stays as it is and nothing plays any more. Paused, no frame is shown, so the
 * screen turned to portrait and back was enough.
 *
 * <p>So each change is announced when it's in, and one asked for before that waits until then. Not thread
 * safe: used on the main thread (the announcement comes from Media3's own thread, through {@code main}).
 */
public final class EffectsTurn {

    private final Executor main;
    private final Runnable next;
    private int change;
    private boolean waiting;
    private boolean wanted;

    /** @param next run (on {@code main}) when a change that had to wait can be made */
    public EffectsTurn(Executor main, Runnable next) {
        this.main = main;
        this.next = next;
    }

    /** Another player: nothing is waited for. */
    public void reset() {
        change++;
        waiting = false;
        wanted = false;
    }

    /** Whether the effects may be changed now; if not, {@code next} runs once they may. */
    public boolean mayChange() {
        if (waiting) {
            wanted = true;
        }
        return !waiting;
    }

    /** Whether the last change isn't in yet. */
    public boolean isWaiting() {
        return waiting;
    }

    /** These effects are given to the player now: the same, announcing when they're in. */
    public List<Effect> give(List<Effect> effects) {
        final int number = ++change;
        waiting = true;
        wanted = false;
        final AtomicBoolean announced = new AtomicBoolean();
        final Runnable in = () -> {
            if (announced.compareAndSet(false, true)) {
                main.execute(() -> taken(number));
            }
        };
        final List<Effect> given = new ArrayList<>(effects);
        if (!given.isEmpty() && given.get(0) instanceof GlEffect) {
            given.set(0, new Announcing((GlEffect) given.get(0), in));
        } else {
            // (no effects left: the first frame drawn without them tells; it's drawn as it is)
            final Matrix asItIs = new Matrix();
            given.add((MatrixTransformation) presentationTimeUs -> {
                in.run();
                return asItIs;
            });
        }
        return given;
    }

    private void taken(int number) {
        if (number != change) {
            return;
        }
        waiting = false;
        if (wanted) {
            wanted = false;
            next.run();
        }
    }

    /** An effect that says when Media3 sets it up. */
    private static final class Announcing implements GlEffect {
        private final GlEffect effect;
        private final Runnable in;

        Announcing(GlEffect effect, Runnable in) {
            this.effect = effect;
            this.in = in;
        }

        @Override
        public GlShaderProgram toGlShaderProgram(Context context, boolean useHdr) throws VideoFrameProcessingException {
            in.run();
            return effect.toGlShaderProgram(context, useHdr);
        }

        @Override
        public boolean isNoOp(int inputWidth, int inputHeight) {
            return effect.isNoOp(inputWidth, inputHeight);
        }
    }
}
