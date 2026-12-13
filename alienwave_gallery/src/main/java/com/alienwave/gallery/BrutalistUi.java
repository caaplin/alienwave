package com.alienwave.gallery;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Dependency-less brutalist black-and-white UI builders for Alienwave Gallery.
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
        btn.setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5));
        btn.setMinWidth(dp(ctx, 48));
        btn.setMinimumWidth(dp(ctx, 48));
        btn.setMinHeight(dp(ctx, 30));
        btn.setMinimumHeight(dp(ctx, 30));
        return btn;
    }

    public static FrameLayout mediaGridTile(Context ctx, int tileSizePx, MediaIndexHelper.MediaItem item,
                                            ThumbLoader loader, Palette p, View.OnClickListener onClick) {
        FrameLayout tile = new FrameLayout(ctx);
        tile.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        int pad = dp(ctx, 2);
        tile.setPadding(pad, pad, pad, pad);

        ImageView img = new ImageView(ctx);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        tile.addView(img);
        loader.loadThumbnail(ctx, item, img);

        if (item.isVideo) {
            TextView vidPill = monoText(ctx, "VID " + MediaIndexHelper.formatDuration(item.durationMs),
                    9f, true, p.invFg);
            vidPill.setBackgroundColor(p.invBg);
            vidPill.setPadding(dp(ctx, 4), dp(ctx, 1), dp(ctx, 4), dp(ctx, 1));
            FrameLayout.LayoutParams vLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            vLp.gravity = Gravity.TOP | Gravity.START;
            vLp.leftMargin = dp(ctx, 2);
            vLp.topMargin = dp(ctx, 2);
            vidPill.setLayoutParams(vLp);
            tile.addView(vidPill);
        }

        TextView cap = monoText(ctx, item.name, 8.5f, true, p.invFg);
        cap.setBackgroundColor(p.invBg);
        cap.setSingleLine(true);
        cap.setEllipsize(TextUtils.TruncateAt.END);
        cap.setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        cLp.gravity = Gravity.BOTTOM;
        cap.setLayoutParams(cLp);
        tile.addView(cap);

        tile.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(tileSizePx, tileSizePx);
        tile.setLayoutParams(lp);
        return tile;
    }

    public static LinearLayout albumCard(Context ctx, int widthPx, MediaIndexHelper.AlbumBucket bucket,
                                         ThumbLoader loader, Palette p, View.OnClickListener onClick) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        card.setPadding(dp(ctx, 2), dp(ctx, 2), dp(ctx, 2), dp(ctx, 2));

        ImageView cover = new ImageView(ctx);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackgroundColor(p.bg);
        cover.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 96)));
        card.addView(cover);
        if (bucket.cover != null) {
            loader.loadThumbnail(ctx, bucket.cover, cover);
        }

        View line = new View(ctx);
        line.setBackgroundColor(p.fg);
        line.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 2)));
        card.addView(line);

        LinearLayout metaBox = new LinearLayout(ctx);
        metaBox.setOrientation(LinearLayout.VERTICAL);
        metaBox.setPadding(dp(ctx, 7), dp(ctx, 6), dp(ctx, 7), dp(ctx, 7));
        TextView name = monoText(ctx, bucket.name, 11.5f, true, p.fg);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        TextView count = monoText(ctx, bucket.count + (bucket.count == 1 ? " ITEM" : " ITEMS"),
                10f, false, p.fg);
        count.setAlpha(0.78f);
        metaBox.addView(name);
        metaBox.addView(count);
        card.addView(metaBox);

        card.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(widthPx, LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(lp);
        return card;
    }

    public static LinearLayout mediaListRow(Context ctx, MediaIndexHelper.MediaItem item,
                                            ThumbLoader loader, Palette p, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        row.setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(ctx, 8);
        row.setLayoutParams(rowLp);

        ImageView thumb = new ImageView(ctx);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44));
        tLp.rightMargin = dp(ctx, 8);
        thumb.setLayoutParams(tLp);
        row.addView(thumb);
        loader.loadThumbnail(ctx, item, thumb);

        LinearLayout infoCol = new LinearLayout(ctx);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        infoLp.rightMargin = dp(ctx, 8);
        infoCol.setLayoutParams(infoLp);

        TextView title = monoText(ctx, item.name, 12f, true, p.fg);
        String dims = (item.width > 0 && item.height > 0) ? (item.width + "x" + item.height + " · ") : "";
        String dur = item.isVideo ? (MediaIndexHelper.formatDuration(item.durationMs) + " · ") : "";
        TextView sub = monoText(ctx, item.album + " · " + dims + dur + MediaIndexHelper.formatBytes(item.sizeBytes),
                10f, false, p.fg);
        sub.setAlpha(0.78f);
        sub.setPadding(0, dp(ctx, 2), 0, 0);
        infoCol.addView(title);
        infoCol.addView(sub);
        row.addView(infoCol);

        Button tagBtn = actionButton(ctx, item.isVideo ? "VID" : "IMG", false, p);
        tagBtn.setOnClickListener(onClick);
        row.addView(tagBtn);

        row.setOnClickListener(onClick);
        return row;
    }
}
