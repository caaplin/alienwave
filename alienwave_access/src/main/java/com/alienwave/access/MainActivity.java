package com.alienwave.access;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Minimal 1-screen setup launcher for enabling the Access accessibility service
 * and optional brightness write permission.
 */
public class MainActivity extends Activity {

    private SharedPreferences prefs;
    private ScrollView scrollView;
    private LinearLayout rootColumn;
    private LinearLayout headerCard;
    private TextView titleView;
    private TextView statusBadge;
    private LinearLayout card1;
    private LinearLayout card2;
    private LinearLayout card3;
    private Button writePermBtn;
    private Button testBtn;
    private boolean builtInverted;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(AccessPrefsHelper.PREFS, MODE_PRIVATE);
        buildUi();
        refreshState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.getBoolean(AccessPrefsHelper.KEY_INVERTED, false) != builtInverted) {
            buildUi();
        }
        refreshState();
    }

    private void buildUi() {
        builtInverted = prefs.getBoolean(AccessPrefsHelper.KEY_INVERTED, false);
        AccessUi.Palette p = new AccessUi.Palette(builtInverted);
        Window w = getWindow();
        if (w != null) {
            w.setStatusBarColor(p.invBg);
            w.setNavigationBarColor(p.invBg);
        }

        scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(p.bg);
        scrollView.setFillViewport(true);

        rootColumn = new LinearLayout(this);
        rootColumn.setOrientation(LinearLayout.VERTICAL);
        int pad = AccessUi.dp(this, 16);
        int gap = AccessUi.dp(this, 12);
        rootColumn.setPadding(pad, pad, pad, pad);
        scrollView.addView(rootColumn);

        headerCard = new LinearLayout(this);
        headerCard.setOrientation(LinearLayout.HORIZONTAL);
        headerCard.setGravity(Gravity.CENTER_VERTICAL);
        headerCard.setBackground(AccessUi.box(p.bg, p.fg, AccessUi.dp(this, 3)));
        headerCard.setPadding(AccessUi.dp(this, 14), AccessUi.dp(this, 12),
                AccessUi.dp(this, 14), AccessUi.dp(this, 12));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hLp.bottomMargin = gap;
        headerCard.setLayoutParams(hLp);

        titleView = AccessUi.monoText(this, "ACCESS", 18f, true, p.fg);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        headerCard.addView(titleView);

        statusBadge = AccessUi.monoText(this, "SERVICE: OFF", 10.5f, true, p.fg);
        statusBadge.setPadding(AccessUi.dp(this, 8), AccessUi.dp(this, 4),
                AccessUi.dp(this, 8), AccessUi.dp(this, 4));
        headerCard.addView(statusBadge);
        rootColumn.addView(headerCard);

        card1 = buildStepCard(
                "1 · ENABLE ACCESSIBILITY SERVICE",
                "Open Android Accessibility Settings, turn ON Access, and enable its shortcut button so it sits bottom-right.",
                "OPEN ACCESSIBILITY SETTINGS",
                true,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        launchIntent(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                                "Accessibility settings unavailable");
                    }
                },
                gap);
        rootColumn.addView(card1);

        card2 = buildStepCard(
                "2 · ANDROID 13+ SIDELOADED APK",
                "If Android dims the service toggle, open App Info, tap the 3-dot menu, and tap Allow restricted settings.",
                "OPEN APP INFO",
                false,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        i.setData(Uri.parse("package:" + getPackageName()));
                        launchIntent(i, "App Info unavailable");
                    }
                },
                gap);
        rootColumn.addView(card2);

        card3 = buildStepCard(
                "3 · BRIGHTNESS CONTROL (OPTIONAL)",
                "Grant Modify system settings once so the brightness fader adjusts screen brightness live.",
                "GRANT BRIGHTNESS ACCESS",
                false,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
                        i.setData(Uri.parse("package:" + getPackageName()));
                        launchIntent(i, "Brightness setting unavailable");
                    }
                },
                gap);
        writePermBtn = (Button) card3.getChildAt(card3.getChildCount() - 1);
        rootColumn.addView(card3);

        rootColumn.addView(buildStepCard(
                "4 · KEEP SERVICE ALIVE (RECOMMENDED)",
                "If Android stops the menu after idle time, set Access battery usage to Unrestricted so OEM cleaners do not kill it.",
                "OPEN BATTERY SETTINGS",
                false,
                p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        launchIntent(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                                "Battery settings unavailable");
                    }
                },
                gap));

        rootColumn.addView(buildSettingsCard(p, gap));

        testBtn = AccessUi.actionButton(this, "TEST BOTTOM-RIGHT MENU", true, p);
        testBtn.setPadding(AccessUi.dp(this, 10), AccessUi.dp(this, 13),
                AccessUi.dp(this, 10), AccessUi.dp(this, 13));
        testBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!AccessMenuService.showFromActivity()) {
                    toast("Enable Access in Accessibility Settings first");
                }
            }
        });
        rootColumn.addView(testBtn);

        setContentView(scrollView);
    }

    private LinearLayout buildSettingsCard(AccessUi.Palette p, int bottomGap) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(AccessUi.box(p.bg, p.fg, AccessUi.dp(this, 2)));
        card.setPadding(AccessUi.dp(this, 12), AccessUi.dp(this, 10),
                AccessUi.dp(this, 12), AccessUi.dp(this, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = bottomGap;
        card.setLayoutParams(lp);

        card.addView(AccessUi.monoText(this, "MENU SETTINGS", 11.5f, true, p.fg));

        // Zero dividing lines between config rows
        final boolean inv = prefs.getBoolean(AccessPrefsHelper.KEY_INVERTED, false);
        addSettingToggleRow(card, "INVERT", inv ? "B/W" : "W/B", inv, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.edit().putBoolean(AccessPrefsHelper.KEY_INVERTED, !inv).apply();
                buildUi();
                refreshState();
            }
        });

        LinearLayout streamRow = makeSettingRow("VOL STREAM", p);
        LinearLayout streamBtns = new LinearLayout(this);
        streamBtns.setOrientation(LinearLayout.HORIZONTAL);
        final String curStream = AccessPrefsHelper.normalizeStreamName(
                prefs.getString(AccessPrefsHelper.KEY_VOL_STREAM, AccessPrefsHelper.STREAM_MEDIA));
        String[] streams = {
                AccessPrefsHelper.STREAM_MEDIA,
                AccessPrefsHelper.STREAM_RING,
                AccessPrefsHelper.STREAM_ALARM
        };
        for (final String s : streams) {
            Button b = AccessUi.actionButton(this, s, s.equals(curStream), p);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 9.5f);
            b.setPadding(AccessUi.dp(this, 7), AccessUi.dp(this, 6),
                    AccessUi.dp(this, 7), AccessUi.dp(this, 6));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = AccessUi.dp(this, 4);
            b.setLayoutParams(blp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    prefs.edit().putString(AccessPrefsHelper.KEY_VOL_STREAM, s).apply();
                    buildUi();
                    refreshState();
                }
            });
            streamBtns.addView(b);
        }
        streamRow.addView(streamBtns);
        card.addView(streamRow);

        final boolean sysUi = prefs.getBoolean(AccessPrefsHelper.KEY_SYS_VOL_UI, false);
        addSettingToggleRow(card, "SYS VOL UI", sysUi ? "ON" : "OFF", sysUi, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.edit().putBoolean(AccessPrefsHelper.KEY_SYS_VOL_UI, !sysUi).apply();
                buildUi();
                refreshState();
            }
        });

        final boolean autoHide = prefs.getBoolean(AccessPrefsHelper.KEY_AUTO_HIDE, true);
        addSettingToggleRow(card, "AUTO HIDE", autoHide ? "ON" : "OFF", autoHide, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.edit().putBoolean(AccessPrefsHelper.KEY_AUTO_HIDE, !autoHide).apply();
                buildUi();
                refreshState();
            }
        });

        return card;
    }

    private LinearLayout makeSettingRow(String label, AccessUi.Palette p) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, AccessUi.dp(this, 6), 0, AccessUi.dp(this, 6));
        TextView tv = AccessUi.monoText(this, label, 10.5f, true, p.fg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);
        return row;
    }

    private void addSettingToggleRow(LinearLayout parent, String label, String btnText,
                                     boolean active, AccessUi.Palette p, View.OnClickListener onClick) {
        LinearLayout row = makeSettingRow(label, p);
        Button btn = AccessUi.actionButton(this, btnText, active, p);
        btn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10f);
        btn.setPadding(AccessUi.dp(this, 10), AccessUi.dp(this, 6),
                AccessUi.dp(this, 10), AccessUi.dp(this, 6));
        btn.setOnClickListener(onClick);
        row.addView(btn);
        parent.addView(row);
    }

    private LinearLayout buildStepCard(String title, String body, String buttonLabel,
                                       boolean primary, AccessUi.Palette p,
                                       View.OnClickListener onClick, int bottomGap) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(AccessUi.box(p.bg, p.fg, AccessUi.dp(this, 2)));
        card.setPadding(AccessUi.dp(this, 12), AccessUi.dp(this, 12),
                AccessUi.dp(this, 12), AccessUi.dp(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = bottomGap;
        card.setLayoutParams(lp);

        card.addView(AccessUi.monoText(this, title, 11.5f, true, p.fg));

        TextView note = AccessUi.monoText(this, body, 10.5f, false, p.fg);
        note.setPadding(0, AccessUi.dp(this, 6), 0, AccessUi.dp(this, 10));
        card.addView(note);

        Button btn = AccessUi.actionButton(this, buttonLabel, primary, p);
        btn.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        btn.setPadding(AccessUi.dp(this, 8), AccessUi.dp(this, 11),
                AccessUi.dp(this, 8), AccessUi.dp(this, 11));
        btn.setOnClickListener(onClick);
        card.addView(btn);
        return card;
    }

    private void refreshState() {
        boolean inv = prefs.getBoolean(AccessPrefsHelper.KEY_INVERTED, false);
        AccessUi.Palette p = new AccessUi.Palette(inv);

        boolean active = AccessMenuService.isRunning() || isAccessibilityServiceEnabled();
        statusBadge.setText(active ? "SERVICE: ON" : "SERVICE: OFF");
        statusBadge.setTextColor(active ? p.invFg : p.fg);
        statusBadge.setBackground(AccessUi.box(active ? p.invBg : p.bg, p.fg, AccessUi.dp(this, 2)));

        boolean canWrite = Settings.System.canWrite(this);
        writePermBtn.setText(canWrite ? "BRIGHTNESS ACCESS: GRANTED" : "GRANT BRIGHTNESS ACCESS");
        writePermBtn.setTextColor(canWrite ? p.invFg : p.fg);
        writePermBtn.setBackground(AccessUi.box(canWrite ? p.invBg : p.bg, p.fg, AccessUi.dp(this, 2)));
    }

    private boolean isAccessibilityServiceEnabled() {
        try {
            String enabled = Settings.Secure.getString(
                    getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null || enabled.isEmpty()) {
                return false;
            }
            String expected = new ComponentName(this, AccessMenuService.class).flattenToString();
            TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
            splitter.setString(enabled);
            while (splitter.hasNext()) {
                if (expected.equalsIgnoreCase(splitter.next())) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void launchIntent(Intent intent, String failMsg) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast(failMsg);
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
