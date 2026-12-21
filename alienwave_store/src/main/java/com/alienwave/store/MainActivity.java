package com.alienwave.store;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Brutalist black-and-white APK store for rapid Alienwave suite updates.
 */
public class MainActivity extends Activity implements InstallResultReceiver.Listener {

    private static final String PREFS = "alienwave_store_prefs";
    private static final String KEY_INVERTED = "inverted";
    private static final String KEY_CHECK_ON_OPEN = "check_on_open";
    private static final String KEY_AUTO_UPDATE = "auto_update";
    private static final String KEY_FORCE_API = "force_releases_api";
    private static final String KEY_CACHED_JSON = "cached_manifest_json";
    private static final String KEY_CACHED_ETAG = "cached_manifest_etag";

    private static final String TAB_ALL = "ALL";
    private static final String TAB_UPDATES = "UPD";
    private static final String TAB_INSTALLED = "INST";
    private static final String TAB_NEW = "NEW";

    private SharedPreferences prefs;
    private final ExecutorService ioExec = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean inverted;
    private boolean checkOnOpen;
    private boolean autoUpdate;
    private boolean forceReleasesApi;
    private String activeTab = TAB_ALL;

    private StoreModel.Manifest manifest = new StoreModel.Manifest("", "", "OFFLINE", Collections.<StoreModel.AppEntry>emptyList());
    private boolean syncing = false;
    private String busyPkg = null;
    private String busyLabel = "";
    private int busyPercent = 0;
    private boolean awaitingUserConfirm = false;
    private String lastLogLine = "READY. TAP SYNC OR UPDATE.";
    private final Queue<StoreModel.AppEntry> updateQueue = new LinkedList<>();
    private boolean autoUpdateTriggeredThisRun = false;

    private FrameLayout rootFrame;
    private LinearLayout mainColumn;
    private LinearLayout appBar;
    private TextView badgeView;
    private TextView titleView;
    private TextView subView;
    private TextView chanTagView;
    private LinearLayout permBanner;
    private TextView permText;
    private Button permBtn;
    private LinearLayout actionBar;
    private Button syncBtn;
    private TextView summaryView;
    private Button updAllBtn;
    private LinearLayout tabBar;
    private final List<Button> tabButtons = new ArrayList<>();
    private ScrollView bodyScroll;
    private LinearLayout bodyList;
    private TextView statusFooter;
    private Button dollarFab;
    private FrameLayout modalBackdrop;
    private LinearLayout modalSheet;

    private static final class Palette {
        final int bg;
        final int fg;
        final int invBg;
        final int invFg;

        Palette(boolean inverted) {
            if (inverted) {
                bg = Color.BLACK;
                fg = Color.WHITE;
                invBg = Color.WHITE;
                invFg = Color.BLACK;
            } else {
                bg = Color.WHITE;
                fg = Color.BLACK;
                invBg = Color.BLACK;
                invFg = Color.WHITE;
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        loadPrefs();
        loadCachedManifest();
        buildUi();
        applyPalette();
        if (checkOnOpen) {
            syncManifest(false);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        InstallResultReceiver.setListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updatePermissionBanner();
        if (awaitingUserConfirm && busyPkg != null) {
            awaitingUserConfirm = false;
            busyPkg = null;
            busyLabel = "";
            busyPercent = 0;
            renderApps();
            processNextInQueue();
            return;
        }
        renderApps();
    }

    @Override
    protected void onStop() {
        super.onStop();
        InstallResultReceiver.setListener(null);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        ioExec.shutdownNow();
    }

    @Override
    public void onBackPressed() {
        if (modalBackdrop != null && modalBackdrop.getVisibility() == View.VISIBLE) {
            hideModal();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onInstallResult(String pkg, String versionName, boolean success,
                                boolean pendingUserAction, String message) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        setLog(message);
        if (pendingUserAction) {
            awaitingUserConfirm = true;
            busyLabel = "TAP INSTALL TO CONFIRM";
            renderApps();
            return;
        }
        awaitingUserConfirm = false;
        toast(message);
        if (busyPkg != null && busyPkg.equals(pkg)) {
            busyPkg = null;
            busyLabel = "";
            busyPercent = 0;
        }
        renderApps();
        processNextInQueue();
    }

    private void loadPrefs() {
        inverted = prefs.getBoolean(KEY_INVERTED, false);
        checkOnOpen = prefs.getBoolean(KEY_CHECK_ON_OPEN, true);
        autoUpdate = prefs.getBoolean(KEY_AUTO_UPDATE, false);
        forceReleasesApi = prefs.getBoolean(KEY_FORCE_API, false);
    }

    private void loadCachedManifest() {
        String cached = prefs.getString(KEY_CACHED_JSON, "");
        if (cached != null && !cached.isEmpty()) {
            try {
                manifest = StoreClient.parseManifestJson(cached, "CACHED");
            } catch (Exception ignored) {
            }
        }
    }

    private void buildUi() {
        rootFrame = new FrameLayout(this);

        mainColumn = new LinearLayout(this);
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        mainColumn.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        appBar = new LinearLayout(this);
        appBar.setOrientation(LinearLayout.HORIZONTAL);
        appBar.setGravity(Gravity.CENTER_VERTICAL);
        appBar.setPadding(dp(12), dp(10), dp(12), dp(10));

        badgeView = monoText("ST", 13f, true, Color.BLACK);
        badgeView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        bLp.rightMargin = dp(10);
        badgeView.setLayoutParams(bLp);
        appBar.addView(badgeView);

        LinearLayout tCol = new LinearLayout(this);
        tCol.setOrientation(LinearLayout.VERTICAL);
        tCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        titleView = monoText("ALIENWAVE STORE", 16f, true, Color.BLACK);
        subView = monoText("FEED: LOADING", 10f, true, Color.BLACK);
        subView.setSingleLine(true);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        tCol.addView(titleView);
        tCol.addView(subView);
        appBar.addView(tCol);

        chanTagView = monoText("REL", 10f, true, Color.BLACK);
        chanTagView.setPadding(dp(6), dp(3), dp(6), dp(3));
        appBar.addView(chanTagView);
        mainColumn.addView(appBar);

        permBanner = new LinearLayout(this);
        permBanner.setOrientation(LinearLayout.HORIZONTAL);
        permBanner.setGravity(Gravity.CENTER_VERTICAL);
        permBanner.setPadding(dp(10), dp(8), dp(10), dp(8));
        permText = monoText("ENABLE 'INSTALL UNKNOWN APPS' ONCE", 10f, true, Color.WHITE);
        permText.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        permBtn = plainButton("ALLOW", 10f);
        permBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StoreInstaller.openUnknownAppsSettings(MainActivity.this);
            }
        });
        permBanner.addView(permText);
        permBanner.addView(permBtn);
        permBanner.setVisibility(View.GONE);
        mainColumn.addView(permBanner);

        actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.HORIZONTAL);
        actionBar.setGravity(Gravity.CENTER_VERTICAL);

        syncBtn = plainButton("SYNC", 10.5f);
        syncBtn.setPadding(dp(12), dp(9), dp(12), dp(9));
        syncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                syncManifest(true);
            }
        });
        actionBar.addView(syncBtn);

        summaryView = monoText("0 UPD · 0 NEW", 10.5f, true, Color.BLACK);
        summaryView.setSingleLine(true);
        summaryView.setEllipsize(TextUtils.TruncateAt.END);
        summaryView.setPadding(dp(10), 0, dp(10), 0);
        summaryView.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        actionBar.addView(summaryView);

        updAllBtn = plainButton("UPD ALL", 10.5f);
        updAllBtn.setPadding(dp(12), dp(9), dp(12), dp(9));
        updAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                enqueueAllUpdates();
            }
        });
        actionBar.addView(updAllBtn);
        mainColumn.addView(actionBar);

        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        String[] tabs = {TAB_ALL, TAB_UPDATES, TAB_INSTALLED, TAB_NEW};
        for (final String tab : tabs) {
            Button tb = plainButton(tab, 10f);
            tb.setPadding(dp(4), dp(8), dp(4), dp(8));
            tb.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            tb.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeTab = tab;
                    applyTabPalette(new Palette(inverted));
                    renderApps();
                }
            });
            tabButtons.add(tb);
            tabBar.addView(tb);
        }
        mainColumn.addView(tabBar);

        bodyScroll = new ScrollView(this);
        bodyScroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        bodyScroll.setFillViewport(true);

        bodyList = new LinearLayout(this);
        bodyList.setOrientation(LinearLayout.VERTICAL);
        bodyList.setPadding(dp(10), dp(10), dp(10), dp(74));
        bodyScroll.addView(bodyList);
        mainColumn.addView(bodyScroll);

        statusFooter = monoText(lastLogLine, 9.5f, true, Color.WHITE);
        statusFooter.setSingleLine(true);
        statusFooter.setEllipsize(TextUtils.TruncateAt.END);
        statusFooter.setPadding(dp(10), dp(7), dp(10), dp(7));
        mainColumn.addView(statusFooter);

        rootFrame.addView(mainColumn);

        dollarFab = plainButton("$", 21f);
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(dp(50), dp(50));
        fabLp.gravity = Gravity.BOTTOM | Gravity.END;
        fabLp.rightMargin = dp(12);
        fabLp.bottomMargin = dp(36);
        dollarFab.setLayoutParams(fabLp);
        dollarFab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openConfigSheet();
            }
        });
        rootFrame.addView(dollarFab);

        modalBackdrop = new FrameLayout(this);
        modalBackdrop.setBackgroundColor(Color.argb(180, 0, 0, 0));
        modalBackdrop.setVisibility(View.GONE);
        modalBackdrop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });

        modalSheet = new LinearLayout(this);
        modalSheet.setOrientation(LinearLayout.VERTICAL);
        modalSheet.setPadding(dp(14), dp(14), dp(14), dp(14));
        FrameLayout.LayoutParams shLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        shLp.gravity = Gravity.BOTTOM;
        modalSheet.setLayoutParams(shLp);
        modalSheet.setClickable(true);
        modalBackdrop.addView(modalSheet);
        rootFrame.addView(modalBackdrop);

        setContentView(rootFrame);
    }

    private void applyPalette() {
        Palette p = new Palette(inverted);
        Window w = getWindow();
        if (w != null) {
            w.setStatusBarColor(p.invBg);
            w.setNavigationBarColor(p.invBg);
        }
        rootFrame.setBackgroundColor(p.bg);
        mainColumn.setBackgroundColor(p.bg);
        appBar.setBackground(box(p.bg, p.fg, dp(2)));
        badgeView.setTextColor(p.fg);
        badgeView.setBackground(box(p.bg, p.fg, dp(2)));
        titleView.setTextColor(p.fg);
        subView.setTextColor(p.fg);
        chanTagView.setTextColor(p.fg);
        chanTagView.setBackground(box(p.bg, p.fg, dp(2)));

        permBanner.setBackgroundColor(p.invBg);
        permText.setTextColor(p.invFg);
        permBtn.setTextColor(p.fg);
        permBtn.setBackground(box(p.bg, p.invFg, dp(2)));

        actionBar.setBackground(box(p.bg, p.fg, dp(2)));
        syncBtn.setTextColor(p.invFg);
        syncBtn.setBackgroundColor(p.invBg);
        summaryView.setTextColor(p.fg);
        updAllBtn.setTextColor(p.fg);
        updAllBtn.setBackground(box(p.bg, p.fg, dp(2)));

        applyTabPalette(p);

        statusFooter.setTextColor(p.invFg);
        statusFooter.setBackgroundColor(p.invBg);
        dollarFab.setTextColor(p.fg);
        dollarFab.setBackground(box(p.bg, p.fg, dp(3)));

        updatePermissionBanner();
        renderApps();
    }

    private void applyTabPalette(Palette p) {
        for (Button b : tabButtons) {
            boolean active = activeTab.equals(b.getText().toString());
            b.setTextColor(active ? p.invFg : p.fg);
            b.setBackground(box(active ? p.invBg : p.bg, p.fg, dp(2)));
        }
    }

    private void updatePermissionBanner() {
        boolean granted = StoreInstaller.canRequestInstalls(this);
        permBanner.setVisibility(granted ? View.GONE : View.VISIBLE);
    }

    private void syncManifest(final boolean manual) {
        if (syncing) {
            return;
        }
        syncing = true;
        syncBtn.setText("...");
        setLog("SYNCING " + (forceReleasesApi ? "RELEASES API" : "APPS-MANIFEST.JSON") + "...");
        final String cachedEtag = manual ? "" : prefs.getString(KEY_CACHED_ETAG, "");
        final String cachedJson = prefs.getString(KEY_CACHED_JSON, "");
        final boolean forceApi = forceReleasesApi;

        ioExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final StoreClient.FetchResult res = StoreClient.fetchManifest(cachedEtag, cachedJson, forceApi);
                    if (!res.rawJson.isEmpty()) {
                        prefs.edit()
                                .putString(KEY_CACHED_JSON, res.rawJson)
                                .putString(KEY_CACHED_ETAG, res.etag)
                                .apply();
                    }
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            syncing = false;
                            syncBtn.setText("SYNC");
                            manifest = res.manifest;
                            setLog(res.notModified
                                    ? "UP TO DATE (304) · " + manifest.apps.size() + " APPS"
                                    : "SYNCED " + manifest.sourceLabel + " · " + manifest.apps.size() + " APPS");
                            renderApps();
                            if (autoUpdate && !autoUpdateTriggeredThisRun && StoreInstaller.canRequestInstalls(MainActivity.this)) {
                                autoUpdateTriggeredThisRun = true;
                                enqueueAllUpdates();
                            }
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            syncing = false;
                            syncBtn.setText("SYNC");
                            setLog("SYNC FAILED: " + e.getMessage());
                            toast("Sync failed");
                        }
                    });
                }
            }
        });
    }

    private void renderApps() {
        Palette p = new Palette(inverted);
        bodyList.removeAllViews();

        String feedLabel = manifest.sourceLabel + (manifest.generatedAt.isEmpty() ? "" : (" · " + shortTs(manifest.generatedAt)));
        subView.setText(feedLabel);
        chanTagView.setText(inverted ? "B/W" : (forceReleasesApi ? "API" : "REL"));

        List<StoreModel.AppEntry> sorted = new ArrayList<>(manifest.apps);
        Collections.sort(sorted, new Comparator<StoreModel.AppEntry>() {
            @Override
            public int compare(StoreModel.AppEntry a, StoreModel.AppEntry b) {
                StoreModel.AppStatus sa = statusFor(a);
                StoreModel.AppStatus sb = statusFor(b);
                int cmp = Integer.compare(StoreModel.statusSortRank(sa), StoreModel.statusSortRank(sb));
                if (cmp != 0) {
                    return cmp;
                }
                boolean aStore = getPackageName().equals(a.applicationId);
                boolean bStore = getPackageName().equals(b.applicationId);
                if (aStore != bStore) {
                    return aStore ? -1 : 1;
                }
                return a.appName.compareToIgnoreCase(b.appName);
            }
        });

        int updCount = 0;
        int newCount = 0;
        int shown = 0;
        for (final StoreModel.AppEntry app : sorted) {
            final StoreModel.AppStatus st = statusFor(app);
            if (st == StoreModel.AppStatus.UPDATE_AVAILABLE) {
                updCount++;
            } else if (st == StoreModel.AppStatus.NOT_INSTALLED) {
                newCount++;
            }
            if (!matchesTab(st)) {
                continue;
            }
            shown++;
            bodyList.addView(createAppRow(app, st, p));
        }

        summaryView.setText(updCount + " UPD · " + newCount + " NEW");
        updAllBtn.setEnabled(updCount > 0 && busyPkg == null);

        if (shown == 0) {
            TextView empty = monoText(
                    manifest.apps.isEmpty() ? "NO FEED LOADED. TAP SYNC." : "NO APPS IN THIS FILTER.",
                    11.5f, false, p.fg);
            empty.setPadding(0, dp(20), 0, 0);
            bodyList.addView(empty);
        }
    }

    private View createAppRow(final StoreModel.AppEntry app, final StoreModel.AppStatus st, Palette p) {
        final boolean isSelf = getPackageName().equals(app.applicationId);
        final long instCode = StoreInstaller.getInstalledVersionCode(this, app.applicationId);
        final String instVer = StoreInstaller.getInstalledVersionName(this, app.applicationId);
        final boolean owned = instCode > 0 && StoreInstaller.isStoreOwner(this, app.applicationId);
        final boolean isBusy = busyPkg != null && busyPkg.equals(app.applicationId);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(p.bg, p.fg, dp(2)));
        card.setPadding(dp(10), dp(9), dp(10), dp(9));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cLp.bottomMargin = dp(8);
        card.setLayoutParams(cLp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView mono = monoText(StoreModel.badgeText(app.folder, app.appName), 11f, true, p.fg);
        mono.setGravity(Gravity.CENTER);
        mono.setBackground(box(p.bg, p.fg, dp(2)));
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        mLp.rightMargin = dp(9);
        mono.setLayoutParams(mLp);
        top.addView(mono);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        iLp.rightMargin = dp(8);
        info.setLayoutParams(iLp);

        String titleTxt = app.appName.toUpperCase(Locale.US) + (isSelf ? " [SELF]" : "");
        TextView nameTv = monoText(titleTxt, 12f, true, p.fg);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(nameTv);

        String verLine;
        if (st == StoreModel.AppStatus.NOT_INSTALLED) {
            verLine = "NEW · v" + app.versionName + " (c" + app.versionCode + ")";
        } else if (st == StoreModel.AppStatus.UPDATE_AVAILABLE) {
            verLine = "v" + instVer + " → v" + app.versionName + " (c" + app.versionCode + ")";
        } else if (st == StoreModel.AppStatus.LOCAL_NEWER) {
            verLine = "LOCAL v" + instVer + " > FEED v" + app.versionName;
        } else {
            verLine = "INSTALLED · v" + instVer + " (c" + instCode + ")";
        }
        TextView verTv = monoText(verLine, 9.8f, false, p.fg);
        verTv.setSingleLine(true);
        verTv.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(verTv);
        top.addView(info);

        boolean actionSolid = (st == StoreModel.AppStatus.UPDATE_AVAILABLE || st == StoreModel.AppStatus.NOT_INSTALLED);
        String btnTxt = isBusy
                ? (busyPercent > 0 ? busyPercent + "%" : "...")
                : st == StoreModel.AppStatus.UPDATE_AVAILABLE ? "UPDATE"
                : st == StoreModel.AppStatus.NOT_INSTALLED ? "INSTALL"
                : "OPEN";
        Button actBtn = actionButton(btnTxt, actionSolid, p);
        actBtn.setEnabled(busyPkg == null);
        actBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (st == StoreModel.AppStatus.UPDATE_AVAILABLE || st == StoreModel.AppStatus.NOT_INSTALLED) {
                    startInstallFlow(app);
                } else {
                    if (!StoreInstaller.launchApp(MainActivity.this, app.applicationId)) {
                        toast("Cannot launch " + app.appName);
                    }
                }
            }
        });
        top.addView(actBtn);
        card.addView(top);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(6);
        meta.setLayoutParams(metaLp);

        TextView sizeTv = monoText(StoreModel.formatBytes(app.sizeBytes)
                + (StoreModel.isValidSha256(app.sha256) ? " · SHA256" : ""), 9f, true, p.fg);
        sizeTv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        meta.addView(sizeTv);

        String ownerTxt = instCode <= 0 ? "1-TAP FIRST" : (owned ? "OWNED" : "PROMPT x1");
        TextView ownTv = monoText(ownerTxt, 8.8f, true, owned ? p.invFg : p.fg);
        ownTv.setBackground(box(owned ? p.invBg : p.bg, p.fg, dp(1)));
        ownTv.setPadding(dp(5), dp(1), dp(5), dp(1));
        meta.addView(ownTv);
        card.addView(meta);

        if (isBusy) {
            TextView pLbl = monoText(busyLabel, 9f, true, p.fg);
            pLbl.setPadding(0, dp(6), 0, dp(2));
            card.addView(pLbl);

            LinearLayout track = new LinearLayout(this);
            track.setBackground(box(p.bg, p.fg, dp(2)));
            LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
            track.setLayoutParams(trLp);

            View fill = new View(this);
            fill.setBackgroundColor(p.invBg);
            float frac = Math.max(0.04f, Math.min(1f, busyPercent / 100f));
            fill.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, frac));
            View rest = new View(this);
            rest.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f - frac));
            track.addView(fill);
            track.addView(rest);
            card.addView(track);
        }

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAppDetailSheet(app, st, instCode, instVer, owned, isSelf);
            }
        });

        return card;
    }

    private void enqueueAllUpdates() {
        if (busyPkg != null) {
            return;
        }
        if (!StoreInstaller.canRequestInstalls(this)) {
            toast("Allow Install unknown apps first");
            StoreInstaller.openUnknownAppsSettings(this);
            return;
        }
        updateQueue.clear();
        for (StoreModel.AppEntry app : manifest.apps) {
            if (statusFor(app) == StoreModel.AppStatus.UPDATE_AVAILABLE) {
                // Keep self-update last so all other apps finish before Store restarts.
                if (!getPackageName().equals(app.applicationId)) {
                    updateQueue.add(app);
                }
            }
        }
        for (StoreModel.AppEntry app : manifest.apps) {
            if (statusFor(app) == StoreModel.AppStatus.UPDATE_AVAILABLE
                    && getPackageName().equals(app.applicationId)) {
                updateQueue.add(app);
            }
        }
        if (updateQueue.isEmpty()) {
            toast("All apps up to date");
            return;
        }
        processNextInQueue();
    }

    private void processNextInQueue() {
        if (busyPkg != null || updateQueue.isEmpty()) {
            return;
        }
        StoreModel.AppEntry next = updateQueue.poll();
        if (next != null) {
            startInstallFlow(next);
        }
    }

    private void startInstallFlow(final StoreModel.AppEntry app) {
        if (busyPkg != null) {
            return;
        }
        if (!StoreInstaller.canRequestInstalls(this)) {
            toast("Enable Install unknown apps first");
            StoreInstaller.openUnknownAppsSettings(this);
            return;
        }
        busyPkg = app.applicationId;
        busyPercent = 5;
        busyLabel = "DOWNLOADING " + app.apkFile;
        setLog("FETCHING " + app.appName.toUpperCase(Locale.US) + " v" + app.versionName);
        renderApps();

        final File apkFile = new File(getCacheDir(), "apks/" + StoreModel.safeFileName(app.apkFile, app.applicationId));
        ioExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    StoreClient.downloadApk(app, apkFile, new StoreClient.ProgressListener() {
                        private long lastPost = 0L;

                        @Override
                        public void onProgress(final long readBytes, final long totalBytes) {
                            long now = System.currentTimeMillis();
                            if (now - lastPost < 120L && readBytes < totalBytes) {
                                return;
                            }
                            lastPost = now;
                            final int pct = totalBytes > 0L
                                    ? (int) Math.min(90L, (readBytes * 90L) / totalBytes)
                                    : 50;
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (isFinishing() || isDestroyed() || !app.applicationId.equals(busyPkg)) {
                                        return;
                                    }
                                    busyPercent = pct;
                                    busyLabel = "DOWNLOAD " + StoreModel.formatBytes(readBytes)
                                            + (totalBytes > 0L ? (" / " + StoreModel.formatBytes(totalBytes)) : "");
                                    renderApps();
                                }
                            });
                        }
                    });

                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            busyPercent = 96;
                            busyLabel = "SHA OK · COMMITTING SESSION";
                            setLog("INSTALLING " + app.appName.toUpperCase(Locale.US) + "...");
                            renderApps();
                        }
                    });

                    StoreInstaller.installApk(MainActivity.this, app, apkFile);
                } catch (final Exception e) {
                    if (apkFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        apkFile.delete();
                    }
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            busyPkg = null;
                            busyLabel = "";
                            busyPercent = 0;
                            setLog("FAILED " + app.appName + ": " + e.getMessage());
                            toast("Failed: " + e.getMessage());
                            renderApps();
                            processNextInQueue();
                        }
                    });
                }
            }
        });
    }

    private void openAppDetailSheet(final StoreModel.AppEntry app, final StoreModel.AppStatus st,
                                    long instCode, String instVer, boolean owned, boolean isSelf) {
        Palette p = new Palette(inverted);
        modalSheet.removeAllViews();
        modalSheet.setBackground(box(p.bg, p.fg, dp(3)));
        modalSheet.addView(makeSheetHeader(app.appName.toUpperCase(Locale.US), p));
        modalSheet.addView(makeDivider(p));

        String details = "FOLDER: " + app.folder
                + "\nPACKAGE: " + app.applicationId
                + "\nINSTALLED: " + (instCode <= 0 ? "NONE" : ("v" + instVer + " (c" + instCode + ")"))
                + "\nLATEST: v" + app.versionName + " (c" + app.versionCode + ")"
                + "\nSIZE: " + StoreModel.formatBytes(app.sizeBytes)
                + "\nINSTALLER: " + (instCode <= 0 ? "FIRST INSTALL" : (owned ? "ALIENWAVE STORE (OWNED)" : "EXTERNAL (1-TAP TO OWN)"))
                + "\nSHA-256: " + (app.sha256.isEmpty() ? "N/A" : app.sha256);
        TextView kv = monoText(details, 9.8f, false, p.fg);
        kv.setBackground(box(p.bg, p.fg, dp(2)));
        kv.setPadding(dp(9), dp(9), dp(9), dp(9));
        modalSheet.addView(kv);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bRowLp.topMargin = dp(10);
        btns.setLayoutParams(bRowLp);

        String primaryLbl = st == StoreModel.AppStatus.UPDATE_AVAILABLE ? "UPDATE"
                : st == StoreModel.AppStatus.NOT_INSTALLED ? "INSTALL"
                : "REINSTALL";
        Button primary = actionButton(primaryLbl, true, p);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        pLp.rightMargin = dp(6);
        primary.setLayoutParams(pLp);
        primary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
                startInstallFlow(app);
            }
        });
        btns.addView(primary);

        if (instCode > 0 && !isSelf) {
            Button del = actionButton("UNINSTALL", false, p);
            del.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideModal();
                    StoreInstaller.uninstallApp(MainActivity.this, app.applicationId);
                }
            });
            btns.addView(del);
        } else {
            Button close = actionButton("CLOSE", false, p);
            close.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideModal();
                }
            });
            btns.addView(close);
        }
        modalSheet.addView(btns);
        showModal();
    }

    private void openConfigSheet() {
        Palette p = new Palette(inverted);
        modalSheet.removeAllViews();
        modalSheet.setBackground(box(p.bg, p.fg, dp(3)));
        modalSheet.addView(makeSheetHeader("$ STORE CONFIG", p));
        modalSheet.addView(makeDivider(p));

        LinearLayout r1 = makeConfigRow("CHECK ON OPEN", p);
        Button b1 = actionButton(checkOnOpen ? "ON" : "OFF", checkOnOpen, p);
        b1.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                checkOnOpen = !checkOnOpen;
                prefs.edit().putBoolean(KEY_CHECK_ON_OPEN, checkOnOpen).apply();
                openConfigSheet();
            }
        });
        r1.addView(b1);
        modalSheet.addView(r1);

        LinearLayout r2 = makeConfigRow("AUTO UPDATE", p);
        Button b2 = actionButton(autoUpdate ? "ON" : "OFF", autoUpdate, p);
        b2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                autoUpdate = !autoUpdate;
                prefs.edit().putBoolean(KEY_AUTO_UPDATE, autoUpdate).apply();
                openConfigSheet();
            }
        });
        r2.addView(b2);
        modalSheet.addView(r2);

        LinearLayout r3 = makeConfigRow("FEED SOURCE", p);
        Button b3 = actionButton(forceReleasesApi ? "RELEASES API" : "PAGES + API", forceReleasesApi, p);
        b3.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                forceReleasesApi = !forceReleasesApi;
                prefs.edit().putBoolean(KEY_FORCE_API, forceReleasesApi).apply();
                renderApps();
                openConfigSheet();
            }
        });
        r3.addView(b3);
        modalSheet.addView(r3);

        LinearLayout r4 = makeConfigRow("UNKNOWN APPS", p);
        boolean ok = StoreInstaller.canRequestInstalls(this);
        Button b4 = actionButton(ok ? "ALLOWED" : "ENABLE", ok, p);
        b4.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StoreInstaller.openUnknownAppsSettings(MainActivity.this);
            }
        });
        r4.addView(b4);
        modalSheet.addView(r4);

        LinearLayout r5 = makeConfigRow("APK CACHE", p);
        Button b5 = actionButton("CLEAR", false, p);
        b5.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int removed = clearApkCache();
                toast("Cleared " + removed + " cached APK(s)");
                setLog("CLEARED " + removed + " CACHED FILE(S)");
            }
        });
        r5.addView(b5);
        modalSheet.addView(r5);

        LinearLayout r6 = makeConfigRow("THEME", p);
        Button b6 = actionButton(inverted ? "B/W" : "W/B", inverted, p);
        b6.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inverted = !inverted;
                prefs.edit().putBoolean(KEY_INVERTED, inverted).apply();
                applyPalette();
                openConfigSheet();
            }
        });
        r6.addView(b6);
        modalSheet.addView(r6);

        showModal();
    }

    private int clearApkCache() {
        File dir = new File(getCacheDir(), "apks");
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        int count = 0;
        for (File f : files) {
            if (f.delete()) {
                count++;
            }
        }
        return count;
    }

    private StoreModel.AppStatus statusFor(StoreModel.AppEntry app) {
        long instCode = StoreInstaller.getInstalledVersionCode(this, app.applicationId);
        return StoreModel.classifyStatus(instCode, app.versionCode);
    }

    private boolean matchesTab(StoreModel.AppStatus st) {
        if (TAB_UPDATES.equals(activeTab)) {
            return st == StoreModel.AppStatus.UPDATE_AVAILABLE;
        }
        if (TAB_INSTALLED.equals(activeTab)) {
            return st != StoreModel.AppStatus.NOT_INSTALLED;
        }
        if (TAB_NEW.equals(activeTab)) {
            return st == StoreModel.AppStatus.NOT_INSTALLED;
        }
        return true;
    }

    private void showModal() {
        modalBackdrop.setVisibility(View.VISIBLE);
        dollarFab.setVisibility(View.GONE);
    }

    private void hideModal() {
        modalBackdrop.setVisibility(View.GONE);
        dollarFab.setVisibility(View.VISIBLE);
    }

    private void setLog(String line) {
        lastLogLine = line;
        if (statusFooter != null) {
            statusFooter.setText(line);
        }
    }

    private String shortTs(String ts) {
        if (ts.length() >= 16) {
            return ts.substring(0, 16).replace('T', ' ');
        }
        return ts;
    }

    private LinearLayout makeSheetHeader(String title, Palette p) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, dp(8));
        TextView tv = monoText(title, 12.5f, true, p.fg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button close = actionButton("X", false, p);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });
        head.addView(tv);
        head.addView(close);
        return head;
    }

    private View makeDivider(Palette p) {
        View v = new View(this);
        v.setBackgroundColor(p.fg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(3));
        lp.bottomMargin = dp(8);
        v.setLayoutParams(lp);
        return v;
    }

    private LinearLayout makeConfigRow(String label, Palette p) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));
        TextView tv = monoText(label, 11f, true, p.fg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);
        return row;
    }

    private Button actionButton(String text, boolean filled, Palette p) {
        Button b = plainButton(text, 10.5f);
        b.setTextColor(filled ? p.invFg : p.fg);
        b.setBackground(box(filled ? p.invBg : p.bg, p.fg, dp(2)));
        b.setPadding(dp(10), dp(7), dp(10), dp(7));
        return b;
    }

    private Button plainButton(String text, float sp) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.setAllCaps(true);
        b.setStateListAnimator(null);
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        return b;
    }

    private TextView monoText(String text, float sp, boolean bold, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(color);
        return tv;
    }

    private GradientDrawable box(int fill, int stroke, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(0f);
        gd.setColor(fill);
        gd.setStroke(strokePx, stroke);
        return gd;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
