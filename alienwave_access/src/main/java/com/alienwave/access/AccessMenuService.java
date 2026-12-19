package com.alienwave.access;

import android.accessibilityservice.AccessibilityButtonController;
import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.lang.ref.WeakReference;

/**
 * Ultra-lightweight AccessibilityService rendering the Monolith Slab bottom-right overlay:
 * twin full-height vertical drag faders (VOL, BRT) + stacked pixel icons (POWER, SHOT, LOCK).
 * Zero $ button in the overlay; all settings live inside MainActivity.
 */
public class AccessMenuService extends AccessibilityService {

    private static final ColorMatrixColorFilter INVERT_FILTER = new ColorMatrixColorFilter(new float[]{
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
    });

    private static WeakReference<AccessMenuService> activeInstance = new WeakReference<>(null);

    private SharedPreferences prefs;
    private WindowManager windowManager;
    private AudioManager audioManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private AccessibilityButtonController.AccessibilityButtonCallback buttonCallback;

    private FrameLayout overlayRoot;
    private boolean overlayAttached = false;
    private boolean receiverRegistered = false;

    private final BroadcastReceiver screenOffReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            hideOverlay();
        }
    };

    static boolean isRunning() {
        return activeInstance.get() != null;
    }

    static boolean showFromActivity() {
        AccessMenuService svc = activeInstance.get();
        if (svc == null) {
            return false;
        }
        svc.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                AccessMenuService current = activeInstance.get();
                if (current != null) {
                    current.showMenu();
                }
            }
        });
        return true;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        ensureInitialized();
    }

    @Override
    public void onRebind(Intent intent) {
        super.onRebind(intent);
        ensureInitialized();
    }

    private void ensureInitialized() {
        activeInstance = new WeakReference<>(this);
        if (prefs == null) {
            prefs = getSharedPreferences(AccessPrefsHelper.PREFS, MODE_PRIVATE);
        }
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);

        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    registerReceiver(screenOffReceiver, filter);
                }
                receiverRegistered = true;
            } catch (RuntimeException ignored) {
            }
        }

        if (buttonCallback == null) {
            AccessibilityButtonController controller = getAccessibilityButtonController();
            if (controller != null) {
                buttonCallback = new AccessibilityButtonController.AccessibilityButtonCallback() {
                    @Override
                    public void onClicked(AccessibilityButtonController c) {
                        if (isOverlayActuallyAttached()) {
                            hideOverlay();
                        } else {
                            overlayAttached = false;
                            showMenu();
                        }
                    }
                };
                controller.registerAccessibilityButtonCallback(buttonCallback, mainHandler);
            }
        }
    }

    private boolean isOverlayActuallyAttached() {
        return overlayAttached && overlayRoot != null && overlayRoot.isAttachedToWindow();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
        hideOverlay();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return true;
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    private void cleanup() {
        hideOverlay();
        if (buttonCallback != null) {
            try {
                getAccessibilityButtonController().unregisterAccessibilityButtonCallback(buttonCallback);
            } catch (Exception ignored) {
            }
            buttonCallback = null;
        }
        if (receiverRegistered) {
            try {
                unregisterReceiver(screenOffReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            receiverRegistered = false;
        }
        if (activeInstance.get() == this) {
            activeInstance.clear();
        }
    }

    private boolean isInverted() {
        return prefs != null && prefs.getBoolean(AccessPrefsHelper.KEY_INVERTED, false);
    }

    private String getVolStreamName() {
        String raw = prefs != null
                ? prefs.getString(AccessPrefsHelper.KEY_VOL_STREAM, AccessPrefsHelper.STREAM_MEDIA)
                : AccessPrefsHelper.STREAM_MEDIA;
        return AccessPrefsHelper.normalizeStreamName(raw);
    }

    private boolean useSysVolUi() {
        return prefs != null && prefs.getBoolean(AccessPrefsHelper.KEY_SYS_VOL_UI, false);
    }

    private boolean isAutoHide() {
        return prefs == null || prefs.getBoolean(AccessPrefsHelper.KEY_AUTO_HIDE, true);
    }

    private void showMenu() {
        if (windowManager == null) {
            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        }
        if (windowManager == null) {
            return;
        }
        if (overlayRoot == null || (overlayAttached && !overlayRoot.isAttachedToWindow())) {
            overlayAttached = false;
            overlayRoot = new FrameLayout(this);
            overlayRoot.setBackgroundColor(Color.argb(56, 0, 0, 0));
            overlayRoot.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideOverlay();
                }
            });
        }
        overlayRoot.removeAllViews();

        AccessUi.Palette p = new AccessUi.Palette(isInverted());
        overlayRoot.addView(buildMonolithSlab(p, isInverted()));

        if (!isOverlayActuallyAttached()) {
            overlayAttached = false;
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            try {
                windowManager.addView(overlayRoot, params);
                overlayAttached = true;
            } catch (Exception e) {
                overlayAttached = false;
                overlayRoot = null;
                toast("Unable to show overlay");
            }
        }
    }

    private void hideOverlay() {
        if (overlayAttached && windowManager != null && overlayRoot != null) {
            try {
                windowManager.removeViewImmediate(overlayRoot);
            } catch (Exception ignored) {
            }
        }
        overlayAttached = false;
    }

    private LinearLayout buildMonolithSlab(final AccessUi.Palette p, boolean inverted) {
        int borderW = AccessUi.dp(this, 3);
        int faderPad = AccessUi.dp(this, 3);
        int faderGapW = AccessUi.dp(this, 4);
        int slabW = AccessUi.dp(this, 178);
        int slabH = AccessUi.dp(this, 240);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setBackground(AccessUi.box(p.bg, p.fg, borderW));
        outer.setPadding(borderW, borderW, borderW, borderW);
        outer.setClickable(true);

        FrameLayout.LayoutParams outerLp = new FrameLayout.LayoutParams(slabW, slabH);
        outerLp.gravity = Gravity.BOTTOM | Gravity.END;
        outerLp.rightMargin = AccessUi.dp(this, 8);
        outerLp.bottomMargin = AccessUi.dp(this, 56);
        outer.setLayoutParams(outerLp);

        // Left half: Twin full-height vertical faders (VOL | BRT) with crisp whitish gap
        LinearLayout faderCol = new LinearLayout(this);
        faderCol.setOrientation(LinearLayout.HORIZONTAL);
        faderCol.setBackgroundColor(p.bg);
        faderCol.setPadding(faderPad, faderPad, faderPad, faderPad);
        faderCol.setLayoutParams(new LinearLayout.LayoutParams(
                AccessUi.dp(this, 86), LinearLayout.LayoutParams.MATCH_PARENT));

        final String streamName = getVolStreamName();
        final int streamType = AccessPrefsHelper.streamTypeForName(streamName);
        final int maxVol = audioManager != null ? Math.max(1, audioManager.getStreamMaxVolume(streamType)) : 15;
        final int curVol = audioManager != null ? audioManager.getStreamVolume(streamType) : 0;
        final int curVolPct = AccessPrefsHelper.volumeToPercent(curVol, maxVol);

        final VerticalFaderView volFader = new VerticalFaderView(this);
        volFader.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        volFader.configure("VOL", 0, maxVol, curVol, curVolPct + "%", p, new VerticalFaderView.OnFaderListener() {
            @Override
            public boolean canChange() {
                return audioManager != null;
            }

            @Override
            public void onValueChanged(int value) {
                int flags = useSysVolUi() ? AudioManager.FLAG_SHOW_UI : 0;
                try {
                    audioManager.setStreamVolume(streamType, value, flags);
                    int actual = audioManager.getStreamVolume(streamType);
                    volFader.setValue(actual, AccessPrefsHelper.volumeToPercent(actual, maxVol) + "%");
                } catch (RuntimeException e) {
                    toast("Volume blocked by Do Not Disturb");
                }
            }
        });
        faderCol.addView(volFader);

        View faderGap = new View(this);
        faderGap.setBackgroundColor(p.bg);
        faderGap.setLayoutParams(new LinearLayout.LayoutParams(faderGapW, LinearLayout.LayoutParams.MATCH_PARENT));
        faderCol.addView(faderGap);

        int rawBrt = 180;
        try {
            rawBrt = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 180);
        } catch (Exception ignored) {
        }
        int curBrtPct = AccessPrefsHelper.brightnessToPercent(rawBrt);

        final VerticalFaderView brtFader = new VerticalFaderView(this);
        brtFader.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        brtFader.configure("BRT", 10, 100, curBrtPct, curBrtPct + "%", p, new VerticalFaderView.OnFaderListener() {
            @Override
            public boolean canChange() {
                if (!Settings.System.canWrite(AccessMenuService.this)) {
                    promptWriteSettings();
                    return false;
                }
                return true;
            }

            @Override
            public void onValueChanged(int percent) {
                int clampedPct = AccessPrefsHelper.clampInt(percent, 10, 100);
                int raw = AccessPrefsHelper.percentToBrightness(clampedPct);
                try {
                    Settings.System.putInt(
                            getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, raw);
                    brtFader.setValue(clampedPct, clampedPct + "%");
                } catch (RuntimeException e) {
                    toast("Brightness permission required");
                }
            }
        });
        faderCol.addView(brtFader);
        outer.addView(faderCol);

        View midDiv = new View(this);
        midDiv.setBackgroundColor(p.fg);
        midDiv.setLayoutParams(new LinearLayout.LayoutParams(borderW, LinearLayout.LayoutParams.MATCH_PARENT));
        outer.addView(midDiv);

        // Right half: Pure 3-icon stack (POWER, SHOT, LOCK at bottom-right — normal palette, NOT inverted)
        LinearLayout iconCol = new LinearLayout(this);
        iconCol.setOrientation(LinearLayout.VERTICAL);
        iconCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        iconCol.addView(makeIconTile(R.drawable.ic_access_power, "Power", p, inverted, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isAutoHide()) {
                    hideOverlay();
                }
                performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
            }
        }));

        View d1 = new View(this);
        d1.setBackgroundColor(p.fg);
        d1.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, borderW));
        iconCol.addView(d1);

        iconCol.addView(makeIconTile(R.drawable.ic_access_screenshot, "Screenshot", p, inverted, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerScreenshot();
            }
        }));

        View d2 = new View(this);
        d2.setBackgroundColor(p.fg);
        d2.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, borderW));
        iconCol.addView(d2);

        iconCol.addView(makeIconTile(R.drawable.ic_access_lock, "Lock Screen", p, inverted, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerLockScreen();
            }
        }));

        outer.addView(iconCol);
        return outer;
    }

    private FrameLayout makeIconTile(int resId, String contentDesc, AccessUi.Palette p,
                                     boolean inverted, View.OnClickListener onClick) {
        FrameLayout tile = new FrameLayout(this);
        tile.setBackgroundColor(p.bg);
        tile.setContentDescription(contentDesc);
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        tile.setOnClickListener(onClick);

        ImageView iv = new ImageView(this);
        int sz = AccessUi.dp(this, 48);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(sz, sz);
        lp.gravity = Gravity.CENTER;
        iv.setLayoutParams(lp);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inScaled = false;
        Bitmap bmp = BitmapFactory.decodeResource(getResources(), resId, opts);
        if (bmp != null) {
            iv.setImageBitmap(bmp);
        } else {
            iv.setImageResource(resId);
        }
        if (inverted) {
            iv.setColorFilter(INVERT_FILTER);
        }
        tile.addView(iv);
        return tile;
    }

    private void promptWriteSettings() {
        hideOverlay();
        toast("Grant Modify system settings for brightness");
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Settings.ACTION_DISPLAY_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(fallback);
            } catch (Exception ignored) {
            }
        }
    }

    private void triggerLockScreen() {
        hideOverlay();
        if (Build.VERSION.SDK_INT >= 28) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        } else {
            toast("Lock screen requires Android 9+");
        }
    }

    private void triggerScreenshot() {
        hideOverlay();
        if (Build.VERSION.SDK_INT >= 28) {
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (activeInstance.get() == AccessMenuService.this) {
                        performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
                    }
                }
            }, 140);
        } else {
            toast("Screenshot requires Android 9+");
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
