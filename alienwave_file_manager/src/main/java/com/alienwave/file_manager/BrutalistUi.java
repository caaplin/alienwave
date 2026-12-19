package com.alienwave.file_manager;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Dependency-less brutalist black-and-white UI primitives, ViewHolders, and crisp pixel glyphs.
 */
public final class BrutalistUi {

    public static final int GLYPH_DIR = 0;
    public static final int GLYPH_APK = 1;
    public static final int GLYPH_IMG = 2;
    public static final int GLYPH_DOC = 3;
    public static final int GLYPH_FILE = 4;

    public static final class Palette {
        public final boolean inverted;
        public final int bg;
        public final int fg;
        public final int invBg;
        public final int invFg;

        public Palette(boolean inverted) {
            this.inverted = inverted;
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

    public static final class ListRowHolder {
        public final LinearLayout root;
        public final TextView badge;
        public final TextView title;
        public final TextView subtitle;
        public final Button actBtn;

        public ListRowHolder(LinearLayout root, TextView badge, TextView title, TextView subtitle, Button actBtn) {
            this.root = root;
            this.badge = badge;
            this.title = title;
            this.subtitle = subtitle;
            this.actBtn = actBtn;
        }
    }

    public static final class IconTileHolder {
        public final LinearLayout root;
        public final TextView actTag;
        public final PixelGlyphView glyph;
        public final TextView name;
        public final TextView meta;

        public IconTileHolder(LinearLayout root, TextView actTag, PixelGlyphView glyph, TextView name, TextView meta) {
            this.root = root;
            this.actTag = actTag;
            this.glyph = glyph;
            this.name = name;
            this.meta = meta;
        }
    }

    /**
     * Renders a crisp 16x16 pixel-art glyph directly on Canvas without anti-aliasing.
     */
    public static final class PixelGlyphView extends View {
        private int kind;
        private final Paint paint = new Paint();

        public PixelGlyphView(Context context, int kind, int color) {
            super(context);
            this.kind = kind;
            paint.setAntiAlias(false);
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
        }

        public void setGlyph(int kind, int color) {
            if (this.kind != kind || paint.getColor() != color) {
                this.kind = kind;
                paint.setColor(color);
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float u = Math.min(getWidth(), getHeight()) / 16f;
            if (kind == GLYPH_DIR) {
                r(canvas, u, 1, 3, 5, 2);
                r(canvas, u, 1, 5, 14, 1);
                r(canvas, u, 1, 5, 1, 9);
                r(canvas, u, 14, 5, 1, 9);
                r(canvas, u, 1, 13, 14, 1);
                r(canvas, u, 3, 7, 10, 1);
            } else if (kind == GLYPH_APK) {
                r(canvas, u, 2, 2, 12, 1);
                r(canvas, u, 2, 13, 12, 1);
                r(canvas, u, 2, 2, 1, 12);
                r(canvas, u, 13, 2, 1, 12);
                r(canvas, u, 5, 5, 6, 2);
                r(canvas, u, 7, 8, 2, 4);
            } else if (kind == GLYPH_IMG) {
                r(canvas, u, 2, 2, 12, 1);
                r(canvas, u, 2, 13, 12, 1);
                r(canvas, u, 2, 2, 1, 12);
                r(canvas, u, 13, 2, 1, 12);
                r(canvas, u, 4, 4, 2, 2);
                r(canvas, u, 4, 10, 8, 2);
                r(canvas, u, 6, 8, 2, 2);
                r(canvas, u, 9, 7, 2, 3);
            } else if (kind == GLYPH_DOC) {
                r(canvas, u, 3, 1, 8, 1);
                r(canvas, u, 3, 14, 10, 1);
                r(canvas, u, 3, 1, 1, 14);
                r(canvas, u, 12, 4, 1, 11);
                r(canvas, u, 10, 2, 1, 3);
                r(canvas, u, 10, 4, 3, 1);
                r(canvas, u, 5, 7, 6, 1);
                r(canvas, u, 5, 9, 6, 1);
                r(canvas, u, 5, 11, 4, 1);
            } else {
                r(canvas, u, 3, 1, 8, 1);
                r(canvas, u, 3, 14, 10, 1);
                r(canvas, u, 3, 1, 1, 14);
                r(canvas, u, 12, 4, 1, 11);
                r(canvas, u, 10, 2, 1, 3);
                r(canvas, u, 10, 4, 3, 1);
            }
        }

        private void r(Canvas c, float u, int x, int y, int w, int h) {
            c.drawRect(x * u, y * u, (x + w) * u, (y + h) * u, paint);
        }
    }

    private BrutalistUi() {
    }

    public static int glyphKindFor(boolean isDir, String name) {
        if (isDir) {
            return GLYPH_DIR;
        }
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.endsWith(".apk")) {
            return GLYPH_APK;
        }
        if (n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp")) {
            return GLYPH_IMG;
        }
        if (n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".json")
                || n.endsWith(".xml") || n.endsWith(".yaml") || n.endsWith(".yml") || n.endsWith(".log")) {
            return GLYPH_DOC;
        }
        return GLYPH_FILE;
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
        btn.setMinWidth(dp(ctx, 46));
        btn.setMinimumWidth(dp(ctx, 46));
        btn.setMinHeight(dp(ctx, 30));
        btn.setMinimumHeight(dp(ctx, 30));
        return btn;
    }

    public static LinearLayout fileListRow(Context ctx, String badgeText, boolean badgeFilled,
                                           String title, String subtitle, String btnLabel,
                                           Palette p, View.OnClickListener onRowClick,
                                           View.OnClickListener onActionClick) {
        ListRowHolder h = createListRow(ctx, p);
        bindListRow(ctx, h, badgeText, badgeFilled, title, subtitle, btnLabel, p, onRowClick, onActionClick);
        return h.root;
    }

    public static ListRowHolder createListRow(Context ctx, Palette p) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        row.setPadding(dp(ctx, 10), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9));
        row.setLayoutParams(new AbsListView.LayoutParams(
                AbsListView.LayoutParams.MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT));

        TextView badge = monoText(ctx, "", 10f, true, p.fg);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(ctx, 6), dp(ctx, 4), dp(ctx, 6), dp(ctx, 4));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                dp(ctx, 44), LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.rightMargin = dp(ctx, 8);
        badge.setLayoutParams(bLp);
        row.addView(badge);

        LinearLayout infoCol = new LinearLayout(ctx);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        infoLp.rightMargin = dp(ctx, 8);
        infoCol.setLayoutParams(infoLp);

        TextView tView = monoText(ctx, "", 12.5f, true, p.fg);
        TextView sView = monoText(ctx, "", 10.5f, false, p.fg);
        sView.setAlpha(0.78f);
        sView.setPadding(0, dp(ctx, 2), 0, 0);
        infoCol.addView(tView);
        infoCol.addView(sView);
        row.addView(infoCol);

        Button actBtn = actionButton(ctx, "ACT", false, p);
        actBtn.setFocusable(false);
        actBtn.setFocusableInTouchMode(false);
        row.addView(actBtn);

        ListRowHolder holder = new ListRowHolder(row, badge, tView, sView, actBtn);
        row.setTag(holder);
        return holder;
    }

    public static void bindListRow(Context ctx, ListRowHolder h, String badgeText, boolean badgeFilled,
                                   String title, String subtitle, String btnLabel,
                                   Palette p, View.OnClickListener onRowClick,
                                   View.OnClickListener onActionClick) {
        h.root.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        h.badge.setText(badgeText);
        h.badge.setTextColor(badgeFilled ? p.invFg : p.fg);
        h.badge.setBackground(box(badgeFilled ? p.invBg : p.bg, p.fg, dp(ctx, 2)));
        h.title.setText(title);
        h.title.setTextColor(p.fg);
        h.subtitle.setText(subtitle);
        h.subtitle.setTextColor(p.fg);
        h.actBtn.setText(btnLabel);
        h.actBtn.setTextColor(p.fg);
        h.actBtn.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        h.actBtn.setOnClickListener(onActionClick);
        h.root.setOnClickListener(onRowClick);
    }

    public static IconTileHolder createIconTile(Context ctx, int heightPx, Palette p) {
        LinearLayout tile = new LinearLayout(ctx);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        tile.setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 8));
        tile.setLayoutParams(new AbsListView.LayoutParams(
                AbsListView.LayoutParams.MATCH_PARENT, heightPx));

        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.END);
        topRow.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView actTag = monoText(ctx, "...", 10f, true, p.fg);
        actTag.setBackground(box(p.bg, p.fg, dp(ctx, 1)));
        actTag.setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2));
        topRow.addView(actTag);
        tile.addView(topRow);

        PixelGlyphView glyph = new PixelGlyphView(ctx, GLYPH_FILE, p.fg);
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32));
        gLp.topMargin = dp(ctx, 2);
        gLp.bottomMargin = dp(ctx, 5);
        glyph.setLayoutParams(gLp);
        tile.addView(glyph);

        TextView nameView = monoText(ctx, "", 10.5f, true, p.fg);
        nameView.setGravity(Gravity.CENTER);
        nameView.setMaxLines(2);
        nameView.setMinLines(2);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(nameView);

        TextView metaView = monoText(ctx, "", 9f, false, p.fg);
        metaView.setAlpha(0.76f);
        metaView.setGravity(Gravity.CENTER);
        metaView.setSingleLine(true);
        metaView.setPadding(0, dp(ctx, 2), 0, 0);
        tile.addView(metaView);

        IconTileHolder holder = new IconTileHolder(tile, actTag, glyph, nameView, metaView);
        tile.setTag(holder);
        return holder;
    }

    public static void bindIconTile(Context ctx, IconTileHolder h, boolean isDir, String name, String meta,
                                    Palette p, View.OnClickListener onTileClick,
                                    View.OnClickListener onActionClick) {
        h.root.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        h.actTag.setTextColor(p.fg);
        h.actTag.setBackground(box(p.bg, p.fg, dp(ctx, 1)));
        h.actTag.setOnClickListener(onActionClick);
        h.glyph.setGlyph(glyphKindFor(isDir, name), p.fg);
        h.name.setText(name);
        h.name.setTextColor(p.fg);
        h.meta.setText(meta);
        h.meta.setTextColor(p.fg);
        h.root.setOnClickListener(onTileClick);
    }

    public static final class GridTileHolder {
        public final FrameLayout root;
        public final ImageView img;
        public final TextView vidPill;
        public final TextView cap;

        public GridTileHolder(FrameLayout root, ImageView img, TextView vidPill, TextView cap) {
            this.root = root;
            this.img = img;
            this.vidPill = vidPill;
            this.cap = cap;
        }
    }

    public static final class AlbumCardHolder {
        public final LinearLayout root;
        public final ImageView cover;
        public final View divider;
        public final TextView name;
        public final TextView count;

        public AlbumCardHolder(LinearLayout root, ImageView cover, View divider, TextView name, TextView count) {
            this.root = root;
            this.cover = cover;
            this.divider = divider;
            this.name = name;
            this.count = count;
        }
    }

    public static final class MediaListHolder {
        public final LinearLayout root;
        public final ImageView thumb;
        public final TextView title;
        public final TextView sub;
        public final Button tagBtn;

        public MediaListHolder(LinearLayout root, ImageView thumb, TextView title, TextView sub, Button tagBtn) {
            this.root = root;
            this.thumb = thumb;
            this.title = title;
            this.sub = sub;
            this.tagBtn = tagBtn;
        }
    }

    public static GridTileHolder createMediaGridTile(Context ctx, int tileSizePx, Palette p) {
        FrameLayout tile = new FrameLayout(ctx);
        tile.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        int pad = dp(ctx, 2);
        tile.setPadding(pad, pad, pad, pad);
        tile.setLayoutParams(new AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, tileSizePx));

        ImageView img = new ImageView(ctx);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        tile.addView(img);

        TextView vidPill = monoText(ctx, "", 9f, true, p.invFg);
        vidPill.setBackgroundColor(p.invBg);
        vidPill.setPadding(dp(ctx, 4), dp(ctx, 1), dp(ctx, 4), dp(ctx, 1));
        FrameLayout.LayoutParams vLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        vLp.gravity = Gravity.TOP | Gravity.START;
        vLp.leftMargin = dp(ctx, 2);
        vLp.topMargin = dp(ctx, 2);
        vidPill.setLayoutParams(vLp);
        tile.addView(vidPill);

        TextView cap = monoText(ctx, "", 8.5f, true, p.invFg);
        cap.setBackgroundColor(p.invBg);
        cap.setSingleLine(true);
        cap.setEllipsize(TextUtils.TruncateAt.END);
        cap.setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        cLp.gravity = Gravity.BOTTOM;
        cap.setLayoutParams(cLp);
        tile.addView(cap);

        GridTileHolder h = new GridTileHolder(tile, img, vidPill, cap);
        tile.setTag(h);
        return h;
    }

    public static void bindMediaGridTile(Context ctx, GridTileHolder h, int tileSizePx,
                                         MediaIndexHelper.MediaItem item, ThumbLoader loader,
                                         Palette p, View.OnClickListener onClick) {
        if (h.root.getLayoutParams() != null && h.root.getLayoutParams().height != tileSizePx) {
            h.root.getLayoutParams().height = tileSizePx;
        }
        h.root.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        loader.loadThumbnail(ctx, item, h.img);
        if (item.isVideo) {
            h.vidPill.setVisibility(View.VISIBLE);
            h.vidPill.setText("VID " + MediaIndexHelper.formatDuration(item.durationMs));
            h.vidPill.setTextColor(p.invFg);
            h.vidPill.setBackgroundColor(p.invBg);
        } else {
            h.vidPill.setVisibility(View.GONE);
        }
        h.cap.setText(item.name);
        h.cap.setTextColor(p.invFg);
        h.cap.setBackgroundColor(p.invBg);
        h.root.setOnClickListener(onClick);
    }

    public static AlbumCardHolder createAlbumCard(Context ctx, Palette p) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        card.setPadding(dp(ctx, 2), dp(ctx, 2), dp(ctx, 2), dp(ctx, 2));
        card.setLayoutParams(new AbsListView.LayoutParams(
                AbsListView.LayoutParams.MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT));

        ImageView cover = new ImageView(ctx);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackgroundColor(p.bg);
        cover.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 96)));
        card.addView(cover);

        View line = new View(ctx);
        line.setBackgroundColor(p.fg);
        line.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 2)));
        card.addView(line);

        LinearLayout metaBox = new LinearLayout(ctx);
        metaBox.setOrientation(LinearLayout.VERTICAL);
        metaBox.setPadding(dp(ctx, 7), dp(ctx, 6), dp(ctx, 7), dp(ctx, 7));
        TextView name = monoText(ctx, "", 11.5f, true, p.fg);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        TextView count = monoText(ctx, "", 10f, false, p.fg);
        count.setAlpha(0.78f);
        metaBox.addView(name);
        metaBox.addView(count);
        card.addView(metaBox);

        AlbumCardHolder h = new AlbumCardHolder(card, cover, line, name, count);
        card.setTag(h);
        return h;
    }

    public static void bindAlbumCard(Context ctx, AlbumCardHolder h, MediaIndexHelper.AlbumBucket bucket,
                                     ThumbLoader loader, Palette p, View.OnClickListener onClick) {
        h.root.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        h.cover.setBackgroundColor(p.bg);
        if (bucket.cover != null) {
            loader.loadThumbnail(ctx, bucket.cover, h.cover);
        } else {
            h.cover.setTag(null);
            h.cover.setImageDrawable(null);
        }
        h.divider.setBackgroundColor(p.fg);
        h.name.setText(bucket.name);
        h.name.setTextColor(p.fg);
        h.count.setText(bucket.count + (bucket.count == 1 ? " ITEM" : " ITEMS"));
        h.count.setTextColor(p.fg);
        h.root.setOnClickListener(onClick);
    }

    public static MediaListHolder createMediaListRow(Context ctx, Palette p) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        row.setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8));
        row.setLayoutParams(new AbsListView.LayoutParams(
                AbsListView.LayoutParams.MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT));

        ImageView thumb = new ImageView(ctx);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44));
        tLp.rightMargin = dp(ctx, 8);
        thumb.setLayoutParams(tLp);
        row.addView(thumb);

        LinearLayout infoCol = new LinearLayout(ctx);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        infoLp.rightMargin = dp(ctx, 8);
        infoCol.setLayoutParams(infoLp);

        TextView title = monoText(ctx, "", 12f, true, p.fg);
        TextView sub = monoText(ctx, "", 10f, false, p.fg);
        sub.setAlpha(0.78f);
        sub.setPadding(0, dp(ctx, 2), 0, 0);
        infoCol.addView(title);
        infoCol.addView(sub);
        row.addView(infoCol);

        Button tagBtn = actionButton(ctx, "IMG", false, p);
        tagBtn.setFocusable(false);
        tagBtn.setFocusableInTouchMode(false);
        row.addView(tagBtn);

        MediaListHolder h = new MediaListHolder(row, thumb, title, sub, tagBtn);
        row.setTag(h);
        return h;
    }

    public static void bindMediaListRow(Context ctx, MediaListHolder h, MediaIndexHelper.MediaItem item,
                                        ThumbLoader loader, Palette p, View.OnClickListener onClick) {
        h.root.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        h.thumb.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        loader.loadThumbnail(ctx, item, h.thumb);
        h.title.setText(item.name);
        h.title.setTextColor(p.fg);
        String dims = (item.width > 0 && item.height > 0) ? (item.width + "x" + item.height + " · ") : "";
        String dur = item.isVideo ? (MediaIndexHelper.formatDuration(item.durationMs) + " · ") : "";
        h.sub.setText(item.album + " · " + dims + dur + MediaIndexHelper.formatBytes(item.sizeBytes));
        h.sub.setTextColor(p.fg);
        h.tagBtn.setText(item.isVideo ? "VID" : "IMG");
        h.tagBtn.setTextColor(p.fg);
        h.tagBtn.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        h.tagBtn.setOnClickListener(onClick);
        h.root.setOnClickListener(onClick);
    }
}
