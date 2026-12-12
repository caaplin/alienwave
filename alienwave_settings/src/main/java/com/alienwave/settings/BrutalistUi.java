package com.alienwave.settings;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Dependency-less brutalist black-and-white Android UI primitives.
 */
public final class BrutalistUi {

    public static final class Palette {
        public final int bg;
        public final int fg;
        public final int invBg;
        public final int invFg;

        public Palette(boolean inverted) {
            if (inverted) {
                this.bg = Color.BLACK;
                this.fg = Color.WHITE;
                this.invBg = Color.WHITE;
                this.invFg = Color.BLACK;
            } else {
                this.bg = Color.WHITE;
                this.fg = Color.BLACK;
                this.invBg = Color.BLACK;
                this.invFg = Color.WHITE;
            }
        }
    }

    private BrutalistUi() {
    }

    public static int dp(Context ctx, int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable box(int fillColor, int borderColor, int borderPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(0f);
        d.setColor(fillColor);
        if (borderPx > 0) {
            d.setStroke(borderPx, borderColor);
        }
        return d;
    }

    public static TextView monoText(Context ctx, String text, float sp, boolean bold, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(color);
        return tv;
    }

    public static Button actionButton(Context ctx, String text, boolean active, Palette p) {
        Button btn = new Button(ctx);
        btn.setText(text);
        btn.setAllCaps(true);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        btn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        btn.setTextColor(active ? p.invFg : p.fg);
        btn.setBackground(box(active ? p.invBg : p.bg, p.fg, dp(ctx, 2)));
        btn.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));
        btn.setMinWidth(dp(ctx, 56));
        btn.setMinHeight(dp(ctx, 32));
        btn.setMinimumHeight(dp(ctx, 32));
        btn.setMinimumWidth(dp(ctx, 56));
        return btn;
    }

    public static LinearLayout cardRow(Context ctx, String title, String subtitle,
                                       String buttonLabel, boolean buttonActive,
                                       Palette p, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        row.setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10));

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(ctx, 8);
        row.setLayoutParams(rowLp);

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textLp.rightMargin = dp(ctx, 8);
        textCol.setLayoutParams(textLp);

        TextView tView = monoText(ctx, title, 12.5f, true, p.fg);
        TextView sView = monoText(ctx, subtitle, 10.5f, false, p.fg);
        sView.setAlpha(0.78f);
        sView.setPadding(0, dp(ctx, 2), 0, 0);
        textCol.addView(tView);
        textCol.addView(sView);
        row.addView(textCol);

        Button btn = actionButton(ctx, buttonLabel, buttonActive, p);
        btn.setOnClickListener(onClick);
        row.addView(btn);

        row.setOnClickListener(onClick);
        return row;
    }

    public static TextView sectionBanner(Context ctx, String text, Palette p) {
        TextView tv = monoText(ctx, text, 11f, true, p.invFg);
        tv.setBackgroundColor(p.invBg);
        tv.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 8);
        tv.setLayoutParams(lp);
        return tv;
    }
}
