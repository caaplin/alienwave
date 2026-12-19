package com.alienwave.access;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

/**
 * Brutalist full-height vertical drag fader with crisp dual-clipped B&W label and percent text.
 */
final class VerticalFaderView extends View {

    interface OnFaderListener {
        boolean canChange();
        void onValueChanged(int value);
    }

    private final Paint fillPaint = new Paint();
    private final Paint borderPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private String label = "";
    private String valueText = "0%";
    private int minValue = 0;
    private int maxValue = 100;
    private int value = 0;
    private int bgColor;
    private int fgColor;
    private OnFaderListener listener;

    VerticalFaderView(Context context) {
        super(context);
        textPaint.setTypeface(Typeface.MONOSPACE);
        textPaint.setFakeBoldText(true);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 9.5f, context.getResources().getDisplayMetrics()));
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1f, AccessUi.dp(context, 1)));
    }

    void configure(String label, int minValue, int maxValue, int value,
                   String valueText, AccessUi.Palette palette, OnFaderListener listener) {
        this.label = label;
        this.minValue = minValue;
        this.maxValue = Math.max(minValue + 1, maxValue);
        this.value = AccessPrefsHelper.clampInt(value, this.minValue, this.maxValue);
        this.valueText = valueText;
        this.bgColor = palette.bg;
        this.fgColor = palette.fg;
        this.listener = listener;
        invalidate();
    }

    void setValue(int newValue, String newText) {
        this.value = AccessPrefsHelper.clampInt(newValue, minValue, maxValue);
        this.valueText = newText;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        canvas.drawColor(bgColor);

        float ratio = (float) (value - minValue) / (float) (maxValue - minValue);
        ratio = Math.max(0f, Math.min(1f, ratio));
        float fillTop = h * (1f - ratio);

        fillPaint.setColor(fgColor);
        canvas.drawRect(0f, fillTop, w, h, fillPaint);

        float cx = w * 0.5f;
        float topY = AccessUi.dp(getContext(), 14);
        float botY = h - AccessUi.dp(getContext(), 7);

        // Unfilled top zone: fg ink
        canvas.save();
        canvas.clipRect(0f, 0f, w, fillTop);
        textPaint.setColor(fgColor);
        canvas.drawText(valueText, cx, topY, textPaint);
        canvas.drawText(label, cx, botY, textPaint);
        canvas.restore();

        // Filled bottom zone: bg ink
        canvas.save();
        canvas.clipRect(0f, fillTop, w, h);
        textPaint.setColor(bgColor);
        canvas.drawText(valueText, cx, topY, textPaint);
        canvas.drawText(label, cx, botY, textPaint);
        canvas.restore();

        // Crisp 1dp outline so bar stays defined at both 0% and 100%
        borderPaint.setColor(fgColor);
        float inset = borderPaint.getStrokeWidth() * 0.5f;
        canvas.drawRect(inset, inset, w - inset, h - inset, borderPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (listener != null && !listener.canChange()) {
                return true;
            }
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            applyTouchY(event.getY());
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            applyTouchY(event.getY());
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            applyTouchY(event.getY());
            performClick();
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void applyTouchY(float y) {
        int h = getHeight();
        if (h <= 0) {
            return;
        }
        float ratio = 1f - (y / (float) h);
        ratio = Math.max(0f, Math.min(1f, ratio));
        int next = Math.round(minValue + ratio * (maxValue - minValue));
        next = AccessPrefsHelper.clampInt(next, minValue, maxValue);
        if (next != value) {
            value = next;
            if (listener != null) {
                listener.onValueChanged(next);
            }
            invalidate();
        }
    }
}
