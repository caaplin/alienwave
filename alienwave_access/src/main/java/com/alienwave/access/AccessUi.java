package com.alienwave.access;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.TextView;

/**
 * Minimal dependency-less brutalist black-and-white UI factory helpers.
 */
final class AccessUi {

    static final class Palette {
        final int bg;
        final int fg;
        final int invBg;
        final int invFg;

        Palette(boolean inverted) {
            if (inverted) {
                bg = Color.BLACK;
                fg = Color.WHITE;
                invBg = Color.WHITE;
                invFg = Color.BLACK;
            } else {
                bg = Color.WHITE;
                fg = Color.BLACK;
                invBg = Color.BLACK;
                invFg = Color.WHITE;
            }
        }
    }

    private AccessUi() {
    }

    static int dp(Context ctx, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    static GradientDrawable box(int fill, int stroke, int strokeWidthPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        if (strokeWidthPx > 0) {
            d.setStroke(strokeWidthPx, stroke);
        }
        return d;
    }

    static TextView monoText(Context ctx, String text, float sp, boolean bold, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(color);
        return tv;
    }

    static Button actionButton(Context ctx, String label, boolean filled, Palette p) {
        Button btn = new Button(ctx);
        btn.setText(label);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        btn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        btn.setAllCaps(true);
        btn.setSingleLine(true);
        btn.setStateListAnimator(null);
        btn.setMinHeight(0);
        btn.setMinimumHeight(0);
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(ctx, 8), dp(ctx, 9), dp(ctx, 8), dp(ctx, 9));
        btn.setTextColor(filled ? p.invFg : p.fg);
        btn.setBackground(box(filled ? p.invBg : p.bg, p.fg, dp(ctx, 2)));
        return btn;
    }

    static Drawable seekDrawable(Context ctx, Palette p) {
        int stroke = dp(ctx, 2);
        int insetV = dp(ctx, 8);

        GradientDrawable track = new GradientDrawable();
        track.setShape(GradientDrawable.RECTANGLE);
        track.setColor(p.bg);
        track.setStroke(stroke, p.fg);

        GradientDrawable fill = new GradientDrawable();
        fill.setShape(GradientDrawable.RECTANGLE);
        fill.setColor(p.fg);

        ClipDrawable progress = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layer = new LayerDrawable(new Drawable[]{
                new InsetDrawable(track, 0, insetV, 0, insetV),
                new InsetDrawable(progress, 0, insetV, 0, insetV)
        });
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.progress);
        return layer;
    }

    static Drawable thumbDrawable(Context ctx, Palette p) {
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.RECTANGLE);
        thumb.setColor(p.fg);
        thumb.setStroke(dp(ctx, 1), p.bg);
        thumb.setSize(dp(ctx, 12), dp(ctx, 20));
        return thumb;
    }
}
