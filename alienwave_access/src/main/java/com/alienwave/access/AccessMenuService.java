package com.alienwave.access;

import android.accessibilityservice.AccessibilityButtonController;
import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;

/**
 * Ultra-lightweight AccessibilityService that overloads the system accessibility button
 * with a bottom-right brutalist overlay containing ONLY power, lock, volume, brightness,
 * screenshot, and $ config controls.
 */
public class AccessMenuService extends AccessibilityService {

    private static WeakReference<AccessMenuService> activeInstance = new WeakReference<>(null);

    private SharedPreferences prefs;
    private WindowManager windowManager;
    private AudioManager audioManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private AccessibilityButtonController.AccessibilityButtonCallback buttonCallback;

    private FrameLayout overlayRoot;
    private LinearLayout menuCard;
    private LinearLayout configCard;
    private boolean overlayAttached = false;
    private boolean showingConfig = false;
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

    static boolean toggleFromActivity() {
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
        activeInstance = new WeakReference<>(this);
        prefs = getSharedPreferences(AccessPrefsHelper.PREFS, MODE_PRIVATE);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);

        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenOffReceiver, filter);
            }
            receiverRegistered = true;
        }

        AccessibilityButtonController controller = getAccessibilityButtonController();
        if (controller != null) {
            buttonCallback = new AccessibilityButtonController.AccessibilityButtonCallback() {
                @Override
                public void onClicked(AccessibilityButtonController c) {
                    if (overlayAttached) {
                        hideOverlay();
                    } else {
                        showMenu();
                    }
                }
            };
            controller.registerAccessibilityButtonCallback(buttonCallback, mainHandler);
        }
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
        return super.onUnbind(intent);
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
        String raw = prefs != null ? prefs.getString(AccessPrefsHelper.KEY_VOL_STREAM, AccessPrefsHelper.STREAM_MEDIA) : AccessPrefsHelper.STREAM_MEDIA;
        return AccessPrefsHelper.normalizeStreamName(raw);
    }

    private boolean useSysVolUi() {
        return prefs != null && prefs.getBoolean(AccessPrefsHelper.KEY_SYS_VOL_UI, false);
    }

    private boolean isAutoHide() {
        return prefs == null || prefs.getBoolean(AccessPrefsHelper.KEY_AUTO_HIDE, true);
    }

    private void showMenu() {
        showingConfig = false;
        renderOverlay();
    }

    private void showConfig() {
        showingConfig = true;
        renderOverlay();
    }

    private void renderOverlay() {
        if (windowManager == null) {
            return;
        }
        if (overlayRoot == null) {
            overlayRoot = new FrameLayout(this);
            overlayRoot.setBackgroundColor(Color.argb(64, 0, 0, 0));
            overlayRoot.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideOverlay();
                }
            });
        }
        overlayRoot.removeAllViews();

        AccessUi.Palette p = new AccessUi.Palette(isInverted());
        if (showingConfig) {
            configCard = buildConfigCard(p);
            overlayRoot.addView(configCard);
        } else {
            menuCard = buildMenuCard(p);
            overlayRoot.addView(menuCard);
        }

        if (!overlayAttached) {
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
        showingConfig = false;
    }

    private LinearLayout buildMenuCard(final AccessUi.Palette p) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(AccessUi.box(p.bg, p.fg, AccessUi.dp(this, 3)));
        card.setPadding(AccessUi.dp(this, 8), AccessUi.dp(this, 8),
                AccessUi.dp(this, 8), AccessUi.dp(this, 8));
        card.setClickable(true);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                AccessUi.dp(this, 236), FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.BOTTOM | Gravity.END;
        cardLp.rightMargin = AccessUi.dp(this, 10);
        cardLp.bottomMargin = AccessUi.dp(this, 56);
        card.setLayoutParams(cardLp);

        int gap = AccessUi.dp(this, 6);

        // Row 1: POWER | LOCK
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = gap;
        topRow.setLayoutParams(topLp);

        Button powerBtn = AccessUi.actionButton(this, "POWER", false, p);
        LinearLayout.LayoutParams pwrLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        pwrLp.rightMargin = gap;
        powerBtn.setLayoutParams(pwrLp);
        powerBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isAutoHide()) {
                    hideOverlay();
                }
                performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
            }
        });

        Button lockBtn = AccessUi.actionButton(this, "LOCK", false, p);
        lockBtn.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        lockBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerLockScreen();
            }
        });
        topRow.addView(powerBtn);
        topRow.addView(lockBtn);
        card.addView(topRow);

        // Row 2: VOLUME slider + - / +
        card.addView(buildVolumeBox(p, gap));

        // Row 3: BRIGHTNESS slider + - / +
        card.addView(buildBrightnessBox(p, gap));

        // Row 4: SCREENSHOT | $
        LinearLayout botRow = new LinearLayout(this);
        botRow.setOrientation(LinearLayout.HORIZONTAL);

        Button shotBtn = AccessUi.actionButton(this, "SCREENSHOT", true, p);
        LinearLayout.LayoutParams shotLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        shotLp.rightMargin = gap;
        shotBtn.setLayoutParams(shotLp);
        shotBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerScreenshot();
            }
        });

        Button dollarBtn = AccessUi.actionButton(this, "$", false, p);
        dollarBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        dollarBtn.setLayoutParams(new LinearLayout.LayoutParams(
                AccessUi.dp(this, 44), LinearLayout.LayoutParams.MATCH_PARENT));
        dollarBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showConfig();
            }
        });

        botRow.addView(shotBtn);
        botRow.addView(dollarBtn);
        card.addView(botRow);
        return card;
    }

    private LinearLayout buildVolumeBox(final AccessUi.Palette p, int bottomGap) {
        final String streamName = getVolStreamName();
        final int streamType = AccessPrefsHelper.streamTypeForName(streamName);
        final int maxVol = audioManager != null ? Math.max(1, audioManager.getStreamMaxVolume(streamType)) : 15;
        final int curVol = audioManager != null ? audioManager.getStreamVolume(streamType) : 0;
        final int curPct = AccessPrefsHelper.volumeToPercent(curVol, maxVol);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(AccessUi.box(p.bg, p.fg, AccessUi.dp(this, 2)));
        box.setPadding(AccessUi.dp(this, 7), AccessUi.dp(this, 6),
                AccessUi.dp(this, 7), AccessUi.dp(this, 6));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.bottomMargin = bottomGap;
        box.setLayoutParams(boxLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView lbl = AccessUi.monoText(this, "VOL · " + streamName, 10f, true, p.fg);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final TextView valView = AccessUi.monoText(this, curPct + "%", 10f, true, p.fg);
        head.addView(lbl);
        head.addView(valView);
        box.addView(head);

        LinearLayout ctrl = new LinearLayout(this);
        ctrl.setOrientation(LinearLayout.HORIZONTAL);
        ctrl.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ctrlLp.topMargin = AccessUi.dp(this, 4);
        ctrl.setLayoutParams(ctrlLp);

        final SeekBar bar = new SeekBar(this);
        bar.setMax(maxVol);
        bar.setProgress(curVol);
        bar.setSplitTrack(false);
        bar.setPadding(AccessUi.dp(this, 8), AccessUi.dp(this, 4),
                AccessUi.dp(this, 8), AccessUi.dp(this, 4));
        bar.setProgressDrawable(AccessUi.seekDrawable(this, p));
        bar.setThumb(AccessUi.thumbDrawable(this, p));
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) {
                    return;
                }
                applyVolume(streamType, progress, maxVol, valView);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        Button downBtn = makeStepButton("-", p);
        downBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int next = Math.max(0, bar.getProgress() - 1);
                bar.setProgress(next);
                applyVolume(streamType, next, maxVol, valView);
            }
        });

        Button upBtn = makeStepButton("+", p);
        upBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int next = Math.min(maxVol, bar.getProgress() + 1);
                bar.setProgress(next);
                applyVolume(streamType, next, maxVol, valView);
            }
        });

        ctrl.addView(downBtn);
        ctrl.addView(bar);
        ctrl.addView(upBtn);
        box.addView(ctrl);
        return box;
    }

    private void applyVolume(int streamType, int targetVol, int maxVol, TextView valView) {
        if (audioManager == null) {
            return;
        }
        int flags = useSysVolUi() ? AudioManager.FLAG_SHOW_UI : 0;
        try {
            audioManager.setStreamVolume(streamType, targetVol, flags);
            int pct = AccessPrefsHelper.volumeToPercent(audioManager.getStreamVolume(streamType), maxVol);
            valView.setText(pct + "%");
        } catch (SecurityException e) {
            toast("Volume blocked by Do Not Disturb");
        }
    }

    private LinearLayout buildBrightnessBox(final AccessUi.Palette p, int bottomGap) {
        int rawBrt = 180;
        try {
            rawBrt = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 180);
        } catch (Exception ignored) {
        }
        final int curPct = AccessPrefsHelper.brightnessToPercent(rawBrt);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(AccessUi.box(p.bg, p.fg, AccessUi.dp(this, 2)));
        box.setPadding(AccessUi.dp(this, 7), AccessUi.dp(this, 6),
                AccessUi.dp(this, 7), AccessUi.dp(this, 6));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.bottomMargin = bottomGap;
        box.setLayoutParams(boxLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView lbl = AccessUi.monoText(this, "BRIGHT", 10f, true, p.fg);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final TextView valView = AccessUi.monoText(this, curPct + "%", 10f, true, p.fg);
        head.addView(lbl);
        head.addView(valView);
        box.addView(head);

        LinearLayout ctrl = new LinearLayout(this);
        ctrl.setOrientation(LinearLayout.HORIZONTAL);
        ctrl.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ctrlLp.topMargin = AccessUi.dp(this, 4);
        ctrl.setLayoutParams(ctrlLp);

        final SeekBar bar = new SeekBar(this);
        bar.setMax(90);
        bar.setProgress(curPct - 10);
        bar.setSplitTrack(false);
        bar.setPadding(AccessUi.dp(this, 8), AccessUi.dp(this, 4),
                AccessUi.dp(this, 8), AccessUi.dp(this, 4));
        bar.setProgressDrawable(AccessUi.seekDrawable(this, p));
        bar.setThumb(AccessUi.thumbDrawable(this, p));
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) {
                    return;
                }
                applyBrightness(progress + 10, valView);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                if (!Settings.System.canWrite(AccessMenuService.this)) {
                    promptWriteSettings();
                }
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        Button downBtn = makeStepButton("-", p);
        downBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!Settings.System.canWrite(AccessMenuService.this)) {
                    promptWriteSettings();
                    return;
                }
                int nextPct = Math.max(10, (bar.getProgress() + 10) - 10);
                bar.setProgress(nextPct - 10);
                applyBrightness(nextPct, valView);
            }
        });

        Button upBtn = makeStepButton("+", p);
        upBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!Settings.System.canWrite(AccessMenuService.this)) {
                    promptWriteSettings();
                    return;
                }
                int nextPct = Math.min(100, (bar.getProgress() + 10) + 10);
                bar.setProgress(nextPct - 10);
                applyBrightness(nextPct, valView);
            }
        });

        ctrl.addView(downBtn);
        ctrl.addView(bar);
        ctrl.addView(upBtn);
        box.addView(ctrl);
        return box;
    }

    private void applyBrightness(int percent, TextView valView) {
        if (!Settings.System.canWrite(this)) {
            return;
        }
        int clampedPct = AccessPrefsHelper.clampInt(percent, 10, 100);
        int raw = AccessPrefsHelper.percentToBrightness(clampedPct);
        try {
            Settings.System.putInt(
                    getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, raw);
            valView.setText(clampedPct + "%");
        } catch (SecurityException e) {
            toast("Brightness permission required");
        }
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
                    performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
                }
            }, 140);
        } else {
            toast("Screenshot requires Android 9+");
        }
    }

    private LinearLayout buildConfigCard(final AccessUi.Palette p) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(AccessUi.box(p.bg, p.fg, AccessUi.dp(this, 3)));
        card.setPadding(AccessUi.dp(this, 12), AccessUi.dp(this, 10),
                AccessUi.dp(this, 12), AccessUi.dp(this, 10));
        card.setClickable(true);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                AccessUi.dp(this, 276), FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.BOTTOM | Gravity.END;
        cardLp.rightMargin = AccessUi.dp(this, 10);
        cardLp.bottomMargin = AccessUi.dp(this, 56);
        card.setLayoutParams(cardLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, AccessUi.dp(this, 6));
        TextView title = AccessUi.monoText(this, "$ CONFIG", 12f, true, p.fg);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button closeBtn = AccessUi.actionButton(this, "X", false, p);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMenu();
            }
        });
        head.addView(title);
        head.addView(closeBtn);
        card.addView(head);

        View div = new View(this);
        div.setBackgroundColor(p.fg);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, AccessUi.dp(this, 3));
        divLp.bottomMargin = AccessUi.dp(this, 6);
        div.setLayoutParams(divLp);
        card.addView(div);

        // Zero boundary lines between config rows
        final boolean inv = isInverted();
        addConfigToggleRow(card, "INVERT", inv ? "B/W" : "W/B", inv, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.edit().putBoolean(AccessPrefsHelper.KEY_INVERTED, !inv).apply();
                showConfig();
            }
        });

        LinearLayout streamRow = makeConfigRow("VOL STREAM", p);
        LinearLayout streamBtns = new LinearLayout(this);
        streamBtns.setOrientation(LinearLayout.HORIZONTAL);
        final String curStream = getVolStreamName();
        String[] streams = {
                AccessPrefsHelper.STREAM_MEDIA,
                AccessPrefsHelper.STREAM_RING,
                AccessPrefsHelper.STREAM_ALARM
        };
        for (final String s : streams) {
            Button b = AccessUi.actionButton(this, s, s.equals(curStream), p);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            b.setPadding(AccessUi.dp(this, 6), AccessUi.dp(this, 6),
                    AccessUi.dp(this, 6), AccessUi.dp(this, 6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = AccessUi.dp(this, 4);
            b.setLayoutParams(lp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    prefs.edit().putString(AccessPrefsHelper.KEY_VOL_STREAM, s).apply();
                    showConfig();
                }
            });
            streamBtns.addView(b);
        }
        streamRow.addView(streamBtns);
        card.addView(streamRow);

        final boolean sysUi = useSysVolUi();
        addConfigToggleRow(card, "SYS VOL UI", sysUi ? "ON" : "OFF", sysUi, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.edit().putBoolean(AccessPrefsHelper.KEY_SYS_VOL_UI, !sysUi).apply();
                showConfig();
            }
        });

        final boolean autoHide = isAutoHide();
        addConfigToggleRow(card, "AUTO HIDE", autoHide ? "ON" : "OFF", autoHide, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.edit().putBoolean(AccessPrefsHelper.KEY_AUTO_HIDE, !autoHide).apply();
                showConfig();
            }
        });

        addConfigToggleRow(card, "SETUP", "OPEN", false, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideOverlay();
                Intent i = new Intent(AccessMenuService.this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        });

        return card;
    }

    private Button makeStepButton(String symbol, AccessUi.Palette p) {
        Button btn = AccessUi.actionButton(this, symbol, false, p);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        btn.setPadding(0, 0, 0, 0);
        btn.setLayoutParams(new LinearLayout.LayoutParams(
                AccessUi.dp(this, 28), AccessUi.dp(this, 26)));
        return btn;
    }

    private LinearLayout makeConfigRow(String label, AccessUi.Palette p) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, AccessUi.dp(this, 5), 0, AccessUi.dp(this, 5));
        TextView tv = AccessUi.monoText(this, label, 10.5f, true, p.fg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);
        return row;
    }

    private void addConfigToggleRow(LinearLayout parent, String label, String btnText,
                                    boolean active, AccessUi.Palette p, View.OnClickListener onClick) {
        LinearLayout row = makeConfigRow(label, p);
        Button btn = AccessUi.actionButton(this, btnText, active, p);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        btn.setPadding(AccessUi.dp(this, 9), AccessUi.dp(this, 6),
                AccessUi.dp(this, 9), AccessUi.dp(this, 6));
        btn.setOnClickListener(onClick);
        row.addView(btn);
        parent.addView(row);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
