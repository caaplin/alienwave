package com.alienwave.file_manager;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/**
 * Dependency-less ImageView supporting pinch-to-zoom, double-tap zoom, pan,
 * and horizontal swipe-to-navigate when at base 1.0x zoom.
 */
public class ZoomImageView extends ImageView {

    public interface OnSwipeListener {
        void onSwipeNext();
        void onSwipePrev();
    }

    private static final float MIN_SCALE = 1f;
    private static final float MID_SCALE = 2.2f;
    private static final float MAX_SCALE = 3.6f;

    private final Matrix drawMatrix = new Matrix();
    private final float[] matrixVals = new float[9];
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;

    private float baseScale = 1f;
    private float currentScale = 1f;
    private float downX = 0f;
    private float downY = 0f;
    private boolean swipingCandidate = false;
    private OnSwipeListener swipeListener;

    public ZoomImageView(Context context) {
        super(context);
        setScaleType(ScaleType.MATRIX);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                float target = currentScale * factor;
                if (target < MIN_SCALE) {
                    factor = MIN_SCALE / currentScale;
                } else if (target > MAX_SCALE) {
                    factor = MAX_SCALE / currentScale;
                }
                drawMatrix.postScale(factor, factor, detector.getFocusX(), detector.getFocusY());
                currentScale *= factor;
                clampTranslation();
                setImageMatrix(drawMatrix);
                return true;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (currentScale < 1.5f) {
                    zoomTo(MID_SCALE, e.getX(), e.getY());
                } else if (currentScale < 2.8f) {
                    zoomTo(MAX_SCALE, e.getX(), e.getY());
                } else {
                    resetToFitCenter();
                }
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                if (currentScale > 1.02f) {
                    drawMatrix.postTranslate(-distanceX, -distanceY);
                    clampTranslation();
                    setImageMatrix(drawMatrix);
                    return true;
                }
                return false;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (currentScale > 1.05f || swipeListener == null || e1 == null || e2 == null) {
                    return false;
                }
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) > 80f && Math.abs(dx) > Math.abs(dy) * 1.4f && Math.abs(velocityX) > 250f) {
                    if (dx < 0) {
                        swipeListener.onSwipeNext();
                    } else {
                        swipeListener.onSwipePrev();
                    }
                    return true;
                }
                return false;
            }
        });
    }

    public void setOnSwipeListener(OnSwipeListener listener) {
        this.swipeListener = listener;
    }

    public boolean isZoomed() {
        return currentScale > 1.05f;
    }

    @Override
    public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        resetToFitCenter();
    }

    @Override
    public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        resetToFitCenter();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        resetToFitCenter();
    }

    public void resetToFitCenter() {
        Drawable d = getDrawable();
        int vw = getWidth() - getPaddingLeft() - getPaddingRight();
        int vh = getHeight() - getPaddingTop() - getPaddingBottom();
        if (d == null || vw <= 0 || vh <= 0) {
            return;
        }
        int dw = d.getIntrinsicWidth();
        int dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) {
            return;
        }
        float sx = (float) vw / (float) dw;
        float sy = (float) vh / (float) dh;
        baseScale = Math.min(sx, sy);
        currentScale = 1f;
        float dx = (vw - dw * baseScale) * 0.5f;
        float dy = (vh - dh * baseScale) * 0.5f;
        drawMatrix.reset();
        drawMatrix.postScale(baseScale, baseScale);
        drawMatrix.postTranslate(dx, dy);
        setImageMatrix(drawMatrix);
    }

    private void zoomTo(float targetScale, float focusX, float focusY) {
        float clamped = Math.max(MIN_SCALE, Math.min(MAX_SCALE, targetScale));
        float factor = clamped / currentScale;
        drawMatrix.postScale(factor, factor, focusX, focusY);
        currentScale = clamped;
        clampTranslation();
        setImageMatrix(drawMatrix);
    }

    private void clampTranslation() {
        Drawable d = getDrawable();
        if (d == null) {
            return;
        }
        RectF rect = new RectF(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
        drawMatrix.mapRect(rect);
        int vw = getWidth();
        int vh = getHeight();
        float deltaX = 0f;
        float deltaY = 0f;

        if (rect.width() <= vw) {
            deltaX = (vw - rect.width()) * 0.5f - rect.left;
        } else if (rect.left > 0) {
            deltaX = -rect.left;
        } else if (rect.right < vw) {
            deltaX = vw - rect.right;
        }

        if (rect.height() <= vh) {
            deltaY = (vh - rect.height()) * 0.5f - rect.top;
        } else if (rect.top > 0) {
            deltaY = -rect.top;
        } else if (rect.bottom < vh) {
            deltaY = vh - rect.bottom;
        }

        drawMatrix.postTranslate(deltaX, deltaY);
        drawMatrix.getValues(matrixVals);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        boolean handledScale = scaleDetector.onTouchEvent(event);
        boolean handledGesture = gestureDetector.onTouchEvent(event);

        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            swipingCandidate = !scaleDetector.isInProgress() && currentScale <= 1.05f;
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP && swipingCandidate && !handledGesture) {
            swipingCandidate = false;
            float dx = event.getX() - downX;
            float dy = event.getY() - downY;
            if (currentScale <= 1.05f && swipeListener != null
                    && Math.abs(dx) > 120f && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                if (dx < 0) {
                    swipeListener.onSwipeNext();
                } else {
                    swipeListener.onSwipePrev();
                }
                return true;
            }
        }
        return handledScale || handledGesture || true;
    }
}
