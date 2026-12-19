package com.alienwave.access;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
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
}
