package com.alienwave.settings;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/**
 * Brutalist B&W userspace Settings activity operating strictly within
 * Android's permission boundary, with com.android.* package & table tools.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "alienwave_settings_prefs";
    private static final String KEY_INVERTED = "inverted";
    private static final int[] TIMEOUT_MS = {15_000, 30_000, 60_000, 120_000, 300_000, 600_000};

    private SharedPreferences prefs;
    private boolean inverted;
    private String currentModuleId = null;
    private String searchQuery = "";
    private String selectedSettingsTable = "system";

    private FrameLayout rootFrame;
    private LinearLayout mainColumn;
    private LinearLayout appBar;
    private TextView appTitleView;
    private TextView appSubView;
    private TextView passiveTagView;
    private EditText searchInput;
    private ScrollView scrollView;
    private LinearLayout listContainer;
    private Button dollarFab;
    private FrameLayout configBackdrop;
    private LinearLayout configSheet;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        inverted = prefs.getBoolean(KEY_INVERTED, false);

        buildSkeleton();
        applyPalette();
        renderContent();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentModuleId != null) {
            renderContent();
        }
    }

    @Override
    public void onBackPressed() {
        if (configBackdrop.getVisibility() == View.VISIBLE) {
            hideConfig();
            return;
        }
        if (currentModuleId != null) {
            currentModuleId = null;
            renderContent();
            return;
        }
        super.onBackPressed();
    }

    private void buildSkeleton() {
        rootFrame = new FrameLayout(this);

        mainColumn = new LinearLayout(this);
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        mainColumn.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        appBar = new LinearLayout(this);
        appBar.setOrientation(LinearLayout.HORIZONTAL);
        appBar.setGravity(Gravity.CENTER_VERTICAL);
        appBar.setPadding(BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 12),
                BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 12));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleColLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleColLp.rightMargin = BrutalistUi.dp(this, 8);
        titleCol.setLayoutParams(titleColLp);

        appTitleView = new TextView(this);
        appTitleView.setText("SETTINGS");
        appTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        appTitleView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);

        appSubView = new TextView(this);
        appSubView.setText("9 MODULES");
        appSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        appSubView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        appSubView.setSingleLine(true);
        appSubView.setEllipsize(TextUtils.TruncateAt.END);

        titleCol.addView(appTitleView);
        titleCol.addView(appSubView);
        appBar.addView(titleCol);

        passiveTagView = new TextView(this);
        passiveTagView.setText("API " + Build.VERSION.SDK_INT);
        passiveTagView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        passiveTagView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        passiveTagView.setPadding(BrutalistUi.dp(this, 7), BrutalistUi.dp(this, 3),
                BrutalistUi.dp(this, 7), BrutalistUi.dp(this, 3));
        appBar.addView(passiveTagView);
        mainColumn.addView(appBar);

        searchInput = new EditText(this);
        searchInput.setHint("SEARCH USERSPACE OR COM.ANDROID.*");
        searchInput.setSingleLine(true);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        searchInput.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        searchInput.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 10),
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 10));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s != null ? s.toString() : "";
                renderContent();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        mainColumn.addView(searchInput);

        scrollView = new ScrollView(this);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 12),
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 84));
        scrollView.addView(listContainer);
        mainColumn.addView(scrollView);

        rootFrame.addView(mainColumn);

        dollarFab = new Button(this);
        dollarFab.setText("$");
        dollarFab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        dollarFab.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        dollarFab.setStateListAnimator(null);
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                BrutalistUi.dp(this, 52), BrutalistUi.dp(this, 52));
        fabLp.gravity = Gravity.BOTTOM | Gravity.END;
        fabLp.rightMargin = BrutalistUi.dp(this, 14);
        fabLp.bottomMargin = BrutalistUi.dp(this, 14);
        dollarFab.setLayoutParams(fabLp);
        dollarFab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openConfigSheet();
            }
        });
        rootFrame.addView(dollarFab);

        configBackdrop = new FrameLayout(this);
        configBackdrop.setBackgroundColor(Color.argb(180, 0, 0, 0));
        configBackdrop.setVisibility(View.GONE);
        configBackdrop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideConfig();
            }
        });

        configSheet = new LinearLayout(this);
        configSheet.setOrientation(LinearLayout.VERTICAL);
        configSheet.setPadding(BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 14),
                BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 14));
        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        sheetLp.gravity = Gravity.BOTTOM;
        configSheet.setLayoutParams(sheetLp);
        configSheet.setClickable(true);
        configBackdrop.addView(configSheet);

        rootFrame.addView(configBackdrop);
        setContentView(rootFrame);
    }

    private void applyPalette() {
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        Window w = getWindow();
        if (w != null) {
            w.setStatusBarColor(p.invBg);
            w.setNavigationBarColor(p.invBg);
        }
        rootFrame.setBackgroundColor(p.bg);
        mainColumn.setBackgroundColor(p.bg);
        appBar.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        appTitleView.setTextColor(p.fg);
        appSubView.setTextColor(p.fg);
        passiveTagView.setTextColor(p.fg);
        passiveTagView.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        passiveTagView.setText(inverted ? "B/W" : "API " + Build.VERSION.SDK_INT);

        searchInput.setTextColor(p.fg);
        searchInput.setHintTextColor(Color.argb(145, Color.red(p.fg), Color.green(p.fg), Color.blue(p.fg)));
        searchInput.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));

        dollarFab.setTextColor(p.fg);
        dollarFab.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
    }

    private void renderContent() {
        listContainer.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);

        if (currentModuleId == null) {
            renderHome(p);
        } else {
            renderModule(currentModuleId, p);
        }
        scrollView.scrollTo(0, 0);
    }

    private void renderHome(BrutalistUi.Palette p) {
        String q = SettingsCatalog.normalize(searchQuery);
        List<SettingsCatalog.Module> modules = SettingsCatalog.filterModules(q);
        List<SettingsCatalog.SettingEntry> directHits = SettingsCatalog.searchEntries(q);

        appSubView.setText(modules.size() + (modules.size() == 1 ? " MODULE" : " MODULES"));

        for (final SettingsCatalog.Module mod : modules) {
            listContainer.addView(BrutalistUi.cardRow(
                    this, mod.title, mod.meta, "GO", false, p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            currentModuleId = mod.id;
                            renderContent();
                        }
                    }));
        }

        if (!q.isEmpty() && !directHits.isEmpty()) {
            listContainer.addView(BrutalistUi.sectionBanner(this, "DIRECT ACTIONS", p));
            for (final SettingsCatalog.SettingEntry entry : directHits) {
                listContainer.addView(BrutalistUi.cardRow(
                        this, entry.title, entry.subtitle, "OPEN", false, p,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                launchSetting(entry);
                            }
                        }));
            }
        }

        if (!q.isEmpty() && (q.contains("com.") || q.contains("android") || q.contains("data") || q.contains("cache"))) {
            listContainer.addView(BrutalistUi.sectionBanner(this, "COM.ANDROID.* PACKAGES", p));
            appendComAndroidPackages(p, q, 12);
        }

        if (modules.isEmpty() && directHits.isEmpty() && listContainer.getChildCount() == 0) {
            TextView empty = BrutalistUi.monoText(this, "No matching userspace setting", 13f, true, p.fg);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, BrutalistUi.dp(this, 36), 0, 0);
            listContainer.addView(empty);
        }
    }

    private void renderModule(String moduleId, BrutalistUi.Palette p) {
        SettingsCatalog.Module mod = SettingsCatalog.findModule(moduleId);
        if (mod == null) {
            currentModuleId = null;
            renderHome(p);
            return;
        }
        appSubView.setText(mod.title.toUpperCase(Locale.US));

        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER_VERTICAL);
        navBar.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        navLp.bottomMargin = BrutalistUi.dp(this, 8);
        navBar.setLayoutParams(navLp);

        Button backBtn = new Button(this);
        backBtn.setText("BACK");
        backBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        backBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        backBtn.setTextColor(p.invFg);
        backBtn.setBackgroundColor(p.invBg);
        backBtn.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 8));
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentModuleId = null;
                renderContent();
            }
        });
        navBar.addView(backBtn);

        TextView label = BrutalistUi.monoText(this, mod.title.toUpperCase(Locale.US), 11.5f, true, p.fg);
        label.setGravity(Gravity.END);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPadding(BrutalistUi.dp(this, 10), 0, BrutalistUi.dp(this, 10), 0);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        navBar.addView(label);
        listContainer.addView(navBar);

        if (SettingsCatalog.ID_COM_ANDROID.equals(moduleId)) {
            renderComAndroidModule(p);
            return;
        }
        if (SettingsCatalog.ID_DISPLAY_SOUND.equals(moduleId)) {
            renderDisplaySoundControls(p);
        } else if (SettingsCatalog.ID_BATTERY_STORAGE.equals(moduleId)) {
            renderBatteryStorageSummary(p);
        }

        List<SettingsCatalog.SettingEntry> entries = SettingsCatalog.entriesForModule(moduleId);
        for (final SettingsCatalog.SettingEntry entry : entries) {
            listContainer.addView(BrutalistUi.cardRow(
                    this, entry.title, entry.subtitle, "OPEN", false, p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            launchSetting(entry);
                        }
                    }));
        }
    }

    private void renderDisplaySoundControls(final BrutalistUi.Palette p) {
        final boolean canWrite = Settings.System.canWrite(this);
        listContainer.addView(BrutalistUi.cardRow(
                this,
                "WRITE_SETTINGS PERMISSION",
                canWrite ? "Granted for brightness, timeout, rotate" : "Required to edit Settings.System directly",
                canWrite ? "GRANTED" : "GRANT",
                canWrite,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        launchPackageSetting(Settings.ACTION_MANAGE_WRITE_SETTINGS, getPackageName());
                    }
                }));

        int brightness = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        addSliderCard("SCREEN BRIGHTNESS", brightness, 255, p, new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) {
                    return;
                }
                if (!Settings.System.canWrite(MainActivity.this)) {
                    toast("Grant Modify System Settings first");
                    return;
                }
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, Math.max(10, progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        int timeoutMs = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 30_000);
        listContainer.addView(BrutalistUi.cardRow(
                this,
                "SCREEN TIMEOUT",
                "Current: " + formatTimeout(timeoutMs),
                formatTimeout(timeoutMs),
                true,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (!Settings.System.canWrite(MainActivity.this)) {
                            launchPackageSetting(Settings.ACTION_MANAGE_WRITE_SETTINGS, getPackageName());
                            return;
                        }
                        int cur = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 30_000);
                        int next = TIMEOUT_MS[0];
                        for (int i = 0; i < TIMEOUT_MS.length; i++) {
                            if (cur <= TIMEOUT_MS[i]) {
                                next = TIMEOUT_MS[(i + 1) % TIMEOUT_MS.length];
                                break;
                            }
                        }
                        Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, next);
                        renderContent();
                    }
                }));

        boolean autoRotate = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        listContainer.addView(BrutalistUi.cardRow(
                this,
                "AUTO ROTATE",
                "Settings.System.ACCELEROMETER_ROTATION",
                autoRotate ? "ON" : "OFF",
                autoRotate,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (!Settings.System.canWrite(MainActivity.this)) {
                            launchPackageSetting(Settings.ACTION_MANAGE_WRITE_SETTINGS, getPackageName());
                            return;
                        }
                        int cur = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0);
                        Settings.System.putInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, cur == 1 ? 0 : 1);
                        renderContent();
                    }
                }));

        final AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            addVolumeSlider("RING VOLUME", AudioManager.STREAM_RING, am, p);
            addVolumeSlider("MEDIA VOLUME", AudioManager.STREAM_MUSIC, am, p);
            addVolumeSlider("ALARM VOLUME", AudioManager.STREAM_ALARM, am, p);
        }

        final NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            final boolean policyAccess = nm.isNotificationPolicyAccessGranted();
            final boolean dndOn = nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
            listContainer.addView(BrutalistUi.cardRow(
                    this,
                    "DO NOT DISTURB",
                    policyAccess ? "NotificationManager interruption filter" : "Tap to grant DND policy access",
                    dndOn ? "ON" : "OFF",
                    dndOn,
                    p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (!nm.isNotificationPolicyAccessGranted()) {
                                launchAction(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                                return;
                            }
                            nm.setInterruptionFilter(dndOn
                                    ? NotificationManager.INTERRUPTION_FILTER_ALL
                                    : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
                            renderContent();
                        }
                    }));
        }
    }

    private void addVolumeSlider(String label, final int stream, final AudioManager am, BrutalistUi.Palette p) {
        int max = am.getStreamMaxVolume(stream);
        int cur = am.getStreamVolume(stream);
        addSliderCard(label, cur, max, p, new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    am.setStreamVolume(stream, progress, 0);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
    }

    private void addSliderCard(String title, int current, final int max, BrutalistUi.Palette p,
                               final SeekBar.OnSeekBarChangeListener delegate) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        card.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 10),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = BrutalistUi.dp(this, 8);
        card.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView left = BrutalistUi.monoText(this, title, 11.5f, true, p.fg);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final TextView right = BrutalistUi.monoText(this, current + " / " + max, 11.5f, true, p.fg);
        head.addView(left);
        head.addView(right);
        card.addView(head);

        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(current);
        bar.setPadding(0, BrutalistUi.dp(this, 6), 0, 0);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                right.setText(progress + " / " + max);
                delegate.onProgressChanged(seekBar, progress, fromUser);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                delegate.onStartTrackingTouch(seekBar);
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                delegate.onStopTrackingTouch(seekBar);
            }
        });
        card.addView(bar);
        listContainer.addView(card);
    }

    private void renderBatteryStorageSummary(BrutalistUi.Palette p) {
        BatteryManager bm = (BatteryManager) getSystemService(Context.BATTERY_SERVICE);
        int level = bm != null ? bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) : -1;
        boolean charging = bm != null && bm.isCharging();
        listContainer.addView(BrutalistUi.cardRow(
                this,
                "BATTERY TELEMETRY",
                (level >= 0 ? level + "%" : "Unknown") + " · " + (charging ? "Charging" : "Discharging"),
                "STATS",
                charging,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        launchAction(Intent.ACTION_POWER_USAGE_SUMMARY);
                    }
                }));

        StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
        long total = stat.getTotalBytes();
        long free = stat.getAvailableBytes();
        long used = Math.max(0L, total - free);
        listContainer.addView(BrutalistUi.cardRow(
                this,
                "INTERNAL STORAGE",
                PackageDataHelper.formatBytes(used) + " used of " + PackageDataHelper.formatBytes(total),
                "MANAGE",
                false,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        launchAction(Settings.ACTION_INTERNAL_STORAGE_SETTINGS);
                    }
                }));
    }

    private void renderComAndroidModule(final BrutalistUi.Palette p) {
        boolean usageGranted = PackageDataHelper.isUsageAccessGranted(this);
        listContainer.addView(BrutalistUi.cardRow(
                this,
                "USAGE DATA ACCESS",
                usageGranted ? "StorageStatsManager active for app/data/cache" : "Grant Usage Access to view com.android.* sizes",
                usageGranted ? "GRANTED" : "GRANT",
                usageGranted,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        launchAction(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                    }
                }));

        listContainer.addView(BrutalistUi.cardRow(
                this,
                "PACKAGE STORAGE CLEANUP",
                "Open Android storage cleanup for package caches",
                "OPEN",
                false,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        launchAction(Intent.ACTION_MANAGE_PACKAGE_STORAGE);
                    }
                }));

        listContainer.addView(BrutalistUi.sectionBanner(this, "COM.ANDROID.* PACKAGES", p));
        appendComAndroidPackages(p, searchQuery, 60);

        listContainer.addView(BrutalistUi.sectionBanner(this, "PUBLIC SETTINGS TABLES (READ-ONLY)", p));
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tabLp.bottomMargin = BrutalistUi.dp(this, 8);
        tabBar.setLayoutParams(tabLp);

        String[] tables = {"system", "global", "secure"};
        for (final String tbl : tables) {
            Button tb = BrutalistUi.actionButton(this, tbl.toUpperCase(Locale.US),
                    tbl.equals(selectedSettingsTable), p);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            bLp.rightMargin = BrutalistUi.dp(this, 4);
            tb.setLayoutParams(bLp);
            tb.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedSettingsTable = tbl;
                    renderContent();
                }
            });
            tabBar.addView(tb);
        }
        listContainer.addView(tabBar);

        Uri tableUri = Settings.System.CONTENT_URI;
        if ("global".equals(selectedSettingsTable)) {
            tableUri = Settings.Global.CONTENT_URI;
        } else if ("secure".equals(selectedSettingsTable)) {
            tableUri = Settings.Secure.CONTENT_URI;
        }

        List<PackageDataHelper.SettingRow> rows = PackageDataHelper.querySettingsTable(
                getContentResolver(), tableUri, searchQuery, 40);
        if (rows.isEmpty()) {
            listContainer.addView(BrutalistUi.monoText(
                    this, "No matching keys in Settings." + selectedSettingsTable, 11.5f, false, p.fg));
        } else {
            for (final PackageDataHelper.SettingRow r : rows) {
                listContainer.addView(BrutalistUi.cardRow(
                        this,
                        r.name,
                        "Value: " + r.value,
                        "SYS",
                        false,
                        p,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                toast(selectedSettingsTable + "." + r.name + " = " + r.value);
                            }
                        }));
            }
        }
    }

    private void appendComAndroidPackages(BrutalistUi.Palette p, String query, int limit) {
        List<PackageDataHelper.PackageRecord> pkgs = PackageDataHelper.loadComAndroidPackages(this, query);
        if (pkgs.isEmpty()) {
            listContainer.addView(BrutalistUi.monoText(this, "No matching com.android.* packages", 11.5f, false, p.fg));
            return;
        }
        int count = Math.min(pkgs.size(), limit);
        for (int i = 0; i < count; i++) {
            final PackageDataHelper.PackageRecord pkg = pkgs.get(i);
            StringBuilder meta = new StringBuilder();
            meta.append(pkg.label).append(" · v").append(pkg.versionName);
            if (!pkg.enabled) {
                meta.append(" · DISABLED");
            }
            if (pkg.hasStorageStats) {
                meta.append(" · App ").append(PackageDataHelper.formatBytes(pkg.appBytes))
                        .append(" · Data ").append(PackageDataHelper.formatBytes(pkg.dataBytes))
                        .append(" · Cache ").append(PackageDataHelper.formatBytes(pkg.cacheBytes));
            }
            listContainer.addView(BrutalistUi.cardRow(
                    this,
                    pkg.packageName,
                    meta.toString(),
                    "DATA",
                    false,
                    p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            launchPackageSetting(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg.packageName);
                        }
                    }));
        }
    }

    private void openConfigSheet() {
        configSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        configSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, BrutalistUi.dp(this, 8));
        TextView headTitle = BrutalistUi.monoText(this, "$ CONFIG", 13f, true, p.fg);
        headTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button closeBtn = BrutalistUi.actionButton(this, "X", false, p);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideConfig();
            }
        });
        head.addView(headTitle);
        head.addView(closeBtn);
        configSheet.addView(head);

        View divider = new View(this);
        divider.setBackgroundColor(p.fg);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 3));
        divLp.bottomMargin = BrutalistUi.dp(this, 6);
        divider.setLayoutParams(divLp);
        configSheet.addView(divider);

        // No border lines between each setting row in $ CONFIG
        addConfigRow("INVERT", inverted ? "B/W" : "W/B", inverted, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inverted = !inverted;
                prefs.edit().putBoolean(KEY_INVERTED, inverted).apply();
                applyPalette();
                renderContent();
                openConfigSheet();
            }
        });

        addConfigRow("HOME", "ALL MODULES", false, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentModuleId = null;
                searchQuery = "";
                searchInput.setText("");
                hideConfig();
                renderContent();
            }
        });

        addConfigRow("SYSTEM", "ANDROID SETTINGS", false, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideConfig();
                launchAction(Settings.ACTION_SETTINGS);
            }
        });

        showConfig();
    }

    private void showConfig() {
        configBackdrop.setVisibility(View.VISIBLE);
        if (dollarFab != null) {
            dollarFab.setVisibility(View.GONE);
        }
    }

    private void hideConfig() {
        configBackdrop.setVisibility(View.GONE);
        if (dollarFab != null) {
            dollarFab.setVisibility(View.VISIBLE);
        }
    }

    private void addConfigRow(String label, String btnLabel, boolean active, BrutalistUi.Palette p,
                              View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, BrutalistUi.dp(this, 7), 0, BrutalistUi.dp(this, 7));

        TextView tv = BrutalistUi.monoText(this, label, 12f, true, p.fg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button btn = BrutalistUi.actionButton(this, btnLabel, active, p);
        btn.setOnClickListener(onClick);
        row.addView(tv);
        row.addView(btn);
        configSheet.addView(row);
    }

    private void launchSetting(SettingsCatalog.SettingEntry entry) {
        if (entry.requiresPackageUri) {
            launchPackageSetting(entry.action, getPackageName());
        } else {
            launchAction(entry.action);
        }
    }

    private void launchAction(String action) {
        try {
            startActivity(new Intent(action));
        } catch (ActivityNotFoundException e) {
            toast("Not available on this device: " + action);
        }
    }

    private void launchPackageSetting(String action, String packageName) {
        try {
            Intent intent = new Intent(action);
            intent.setData(Uri.fromParts("package", packageName, null));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast("Not available for package: " + packageName);
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    public static String formatTimeout(int ms) {
        if (ms < 60_000) {
            return (ms / 1000) + "S";
        }
        return (ms / 60_000) + "M";
    }
}
