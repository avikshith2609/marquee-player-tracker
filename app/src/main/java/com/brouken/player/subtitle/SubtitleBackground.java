package com.brouken.player.subtitle;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.LineBackgroundSpan;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.LanguageFeatureSpan;
import androidx.media3.ui.CaptionStyleCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * The box behind each line of a subtitle, a little wider than its text and with rounded corners. (Just Player had
 * it in its own copy of Media3's subtitle view, which draws the color tightly behind the letters; since its version
 * 0.222 it's a span like this one.) A {@link LanguageFeatureSpan}, as those stay when a file's own styles are off.
 */
public final class SubtitleBackground implements LineBackgroundSpan, LanguageFeatureSpan {

    private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int edge;
    @Nullable
    private final Layout.Alignment alignment;

    private SubtitleBackground(int color, int edge, @Nullable Layout.Alignment alignment) {
        box.setColor(color);
        this.edge = edge;
        this.alignment = alignment;
    }

    /** The lines with a box of this color behind them ({@code edge}: the style's, a CaptionStyleCompat.EDGE_TYPE). */
    public static List<Cue> behind(List<Cue> cues, int color, int edge) {
        if (Color.alpha(color) == 0 || cues.isEmpty()) {
            return cues;
        }
        final List<Cue> out = new ArrayList<>(cues.size());
        for (Cue cue : cues) {
            if (cue.text == null) {
                out.add(cue);
                continue;
            }
            final SpannableString text = new SpannableString(cue.text);
            text.setSpan(new SubtitleBackground(color, edge, cue.verticalType == Cue.TYPE_UNSET ? cue.textAlignment : null),
                    0, text.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
            out.add(cue.buildUpon().setText(text).build());
        }
        return out;
    }

    @Override
    public void drawBackground(@NonNull Canvas canvas, @NonNull Paint paint, int left, int right, int top, int baseline,
                               int bottom, @NonNull CharSequence text, int start, int end, int line) {
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        if (end == start || !firstPass(paint)) {
            return;
        }
        final float width = Layout.getDesiredWidth(text, start, end, (TextPaint) paint);
        final float from = alignment == Layout.Alignment.ALIGN_NORMAL ? left
                : alignment == Layout.Alignment.ALIGN_OPPOSITE ? right - width : (left + right - width) / 2f;
        final float padding = paint.getTextSize() / 5f;
        canvas.drawRoundRect(from - padding, top, from + width + padding, bottom, padding / 3f, padding / 3f, box);
    }

    /** With an outline, or raised or depressed letters, the text is drawn twice: the box only goes under the first. */
    private boolean firstPass(Paint paint) {
        if (edge == CaptionStyleCompat.EDGE_TYPE_OUTLINE) {
            return paint.getStyle() == Paint.Style.FILL_AND_STROKE;
        }
        if (edge == CaptionStyleCompat.EDGE_TYPE_RAISED || edge == CaptionStyleCompat.EDGE_TYPE_DEPRESSED) {
            return Build.VERSION.SDK_INT < 29 || paint.getShadowLayerDx() <= 0;
        }
        return true;
    }
}
