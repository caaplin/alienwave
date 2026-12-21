package com.alienwave.store;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * PackageManager queries and PackageInstaller session commits for rapid suite updates.
 */
public final class StoreInstaller {

    public static final String ACTION_INSTALL_RESULT = "com.alienwave.store.ACTION_INSTALL_RESULT";
    public static final String EXTRA_PACKAGE_NAME = "pkg";
    public static final String EXTRA_VERSION_NAME = "ver";
    public static final String EXTRA_CACHE_PATH = "cache_path";

    private StoreInstaller() {
    }

    public static long getInstalledVersionCode(Context ctx, String pkg) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
            if (Build.VERSION.SDK_INT >= 28) {
                return pi.getLongVersionCode();
            }
            //noinspection deprecation
            return pi.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0L;
        }
    }

    public static String getInstalledVersionName(Context ctx, String pkg) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    public static boolean isStoreOwner(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            String installer;
            if (Build.VERSION.SDK_INT >= 30) {
                InstallSourceInfo info = pm.getInstallSourceInfo(pkg);
                installer = info.getInstallingPackageName();
            } else {
                //noinspection deprecation
                installer = pm.getInstallerPackageName(pkg);
            }
            return ctx.getPackageName().equals(installer);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean canRequestInstalls(Context ctx) {
        return ctx.getPackageManager().canRequestPackageInstalls();
    }

    public static void openUnknownAppsSettings(Context ctx) {
        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + ctx.getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    public static boolean launchApp(Context ctx, String pkg) {
        Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            return false;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(launch);
        return true;
    }

    public static void uninstallApp(Context ctx, String pkg) {
        Intent del = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
        del.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(del);
    }

    public static void installApk(Context ctx, StoreModel.AppEntry app, File apkFile) throws IOException {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            throw new IOException("APK file missing");
        }
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(app.applicationId);
        params.setSize(apkFile.length());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        if (Build.VERSION.SDK_INT >= 34) {
            params.setRequestUpdateOwnership(true);
        }

        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = null;
        boolean committed = false;
        try {
            session = installer.openSession(sessionId);
            try (FileInputStream in = new FileInputStream(apkFile);
                 OutputStream out = session.openWrite("base.apk", 0L, apkFile.length())) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (n > 0) {
                        out.write(buf, 0, n);
                    }
                }
                session.fsync(out);
            }

            Intent callbackIntent = new Intent(ctx, InstallResultReceiver.class);
            callbackIntent.setAction(ACTION_INSTALL_RESULT);
            callbackIntent.setPackage(ctx.getPackageName());
            callbackIntent.putExtra(EXTRA_PACKAGE_NAME, app.applicationId);
            callbackIntent.putExtra(EXTRA_VERSION_NAME, app.versionName);
            callbackIntent.putExtra(EXTRA_CACHE_PATH, apkFile.getAbsolutePath());

            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(
                    ctx,
                    app.applicationId.hashCode(),
                    callbackIntent,
                    flags
            );
            session.commit(pi.getIntentSender());
            committed = true;
        } finally {
            if (session != null) {
                if (!committed) {
                    session.abandon();
                }
                session.close();
            }
        }
    }
}
