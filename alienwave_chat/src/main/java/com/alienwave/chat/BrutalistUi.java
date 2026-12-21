package com.alienwave.chat;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Brutalist black-and-white UI helpers with sharp borders and zero rounded corners.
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

    public static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable box(int fillColor, int strokeColor, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(0f);
        gd.setColor(fillColor);
        gd.setStroke(strokePx, strokeColor);
        return gd;
    }

    public static TextView monoText(Context ctx, String text, float sp, boolean bold, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(color);
        return tv;
    }

    public static Button actionButton(Context ctx, String text, boolean filled, Palette p) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.setAllCaps(true);
        b.setStateListAnimator(null);
        b.setTextColor(filled ? p.invFg : p.fg);
        b.setBackground(box(filled ? p.invBg : p.bg, p.fg, dp(ctx, 2)));
        b.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        return b;
    }

    public static LinearLayout createPeerRow(Context ctx, ChatModel.Peer peer, Palette p,
                                             View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        row.setPadding(dp(ctx, 10), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9));
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.bottomMargin = dp(ctx, 8);
        row.setLayoutParams(rLp);

        TextView badge = monoText(ctx, ChatModel.initialsBadge(peer.username), 11f, true, p.fg);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36));
        bLp.rightMargin = dp(ctx, 10);
        badge.setLayoutParams(bLp);
        row.addView(badge);

        LinearLayout info = new LinearLayout(ctx);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        iLp.rightMargin = dp(ctx, 8);
        info.setLayoutParams(iLp);

        TextView title = monoText(ctx, "@" + peer.username + " · " + peer.userId, 12f, true, p.fg);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);

        String subTxt = peer.lastText.isEmpty() ? (peer.online ? "WS ONLINE" : "LINKED PEER") : peer.lastText;
        TextView sub = monoText(ctx, subTxt, 10.5f, false, p.fg);
        sub.setAlpha(0.78f);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(sub);
        row.addView(info);

        String pillLabel = peer.unread > 0 ? (peer.unread + " NEW") : (peer.online ? "LIVE" : "OPEN");
        boolean pillFilled = peer.unread > 0;
        TextView pill = monoText(ctx, pillLabel, 10f, true, pillFilled ? p.invFg : p.fg);
        pill.setBackground(box(pillFilled ? p.invBg : p.bg, p.fg, dp(ctx, 2)));
        pill.setPadding(dp(ctx, 7), dp(ctx, 3), dp(ctx, 7), dp(ctx, 3));
        row.addView(pill);

        row.setOnClickListener(onClick);
        return row;
    }

    public static LinearLayout createReqCard(Context ctx, ChatModel.LinkReq req, Palette p,
                                             View.OnClickListener onAccept, View.OnClickListener onDeny) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(p.bg, p.fg, dp(ctx, 2)));
        card.setPadding(dp(ctx, 10), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cLp.bottomMargin = dp(ctx, 8);
        card.setLayoutParams(cLp);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView who = monoText(ctx, "@" + req.fromUsername + " (" + req.fromId + ")", 11.5f, true, p.fg);
        who.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView tag = monoText(ctx, "LINK REQ", 10f, true, p.fg);
        top.addView(who);
        top.addView(tag);
        card.addView(top);

        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bRowLp.topMargin = dp(ctx, 8);
        btns.setLayoutParams(bRowLp);

        Button acc = actionButton(ctx, "ACCEPT", true, p);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        aLp.rightMargin = dp(ctx, 6);
        acc.setLayoutParams(aLp);
        acc.setOnClickListener(onAccept);

        Button deny = actionButton(ctx, "DENY", false, p);
        deny.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        deny.setOnClickListener(onDeny);

        btns.addView(acc);
        btns.addView(deny);
        card.addView(btns);
        return card;
    }

    public interface MsgCopyHandler {
        boolean copyText(String text);
    }

    public static LinearLayout createMsgRow(final Context ctx, final ChatModel.ChatMsg msg,
                                            String senderLabel, String timeLabel, final Palette p,
                                            final MsgCopyHandler copyHandler) {
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(msg.outgoing ? Gravity.END : Gravity.START);
        wrap.setPadding(0, dp(ctx, 4), 0, dp(ctx, 4));

        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        final int normalBg = msg.outgoing ? p.invBg : p.bg;
        final int normalFg = msg.outgoing ? p.invFg : p.fg;
        final int flashBg = msg.outgoing ? p.bg : p.invBg;
        final int flashFg = msg.outgoing ? p.fg : p.invFg;
        final int strokePx = dp(ctx, 2);
        card.setBackground(box(normalBg, p.fg, strokePx));
        card.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
        int maxW = Math.round(ctx.getResources().getDisplayMetrics().widthPixels * 0.82f);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(cLp);

        final String normalMeta = senderLabel + " · #" + msg.seq + " · " + timeLabel;
        final TextView meta = monoText(ctx, normalMeta, 9.5f, true, normalFg);
        meta.setAlpha(0.78f);
        card.addView(meta);

        final TextView body = monoText(ctx, msg.text, 12f, false, normalFg);
        body.setMaxWidth(maxW);
        body.setPadding(0, dp(ctx, 3), 0, 0);
        card.addView(body);

        if (copyHandler != null) {
            card.setLongClickable(true);
            card.setContentDescription(senderLabel + ": " + msg.text + ". Long press to copy.");
            final Runnable restoreTask = new Runnable() {
                @Override
                public void run() {
                    if (!card.isAttachedToWindow()) {
                        return;
                    }
                    card.setBackground(box(normalBg, p.fg, strokePx));
                    meta.setText(normalMeta);
                    meta.setTextColor(normalFg);
                    meta.setAlpha(0.78f);
                    body.setTextColor(normalFg);
                }
            };
            card.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    if (!copyHandler.copyText(msg.text)) {
                        return true;
                    }
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    card.setBackground(box(flashBg, p.fg, strokePx));
                    meta.setText(normalMeta + " · [COPIED]");
                    meta.setTextColor(flashFg);
                    meta.setAlpha(1f);
                    body.setTextColor(flashFg);
                    card.removeCallbacks(restoreTask);
                    card.postDelayed(restoreTask, 900L);
                    return true;
                }
            });
            card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    card.removeCallbacks(restoreTask);
                }
            });
        }

        wrap.addView(card);
        return wrap;
    }
}
