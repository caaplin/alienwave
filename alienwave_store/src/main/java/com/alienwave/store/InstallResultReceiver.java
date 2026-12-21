package com.alienwave.store;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.File;

/**
 * Handles PackageInstaller.Session commit results and launches user confirmation if required.
 */
public class InstallResultReceiver extends BroadcastReceiver {

    public interface Listener {
        void onInstallResult(String pkg, String versionName, boolean success, boolean pendingUserAction, String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Listener activeListener;

    public static void setListener(Listener listener) {
        activeListener = listener;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String pkg = intent.getStringExtra(StoreInstaller.EXTRA_PACKAGE_NAME);
        String ver = intent.getStringExtra(StoreInstaller.EXTRA_VERSION_NAME);
        String cachePath = intent.getStringExtra(StoreInstaller.EXTRA_CACHE_PATH);
        String statusMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = getExtraIntent(intent);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirm);
                } catch (Exception e) {
                    cleanupFile(cachePath);
                    notifyListener(pkg, ver, false, false, "Confirm failed: " + e.getMessage());
                    return;
                }
            }
            notifyListener(pkg, ver, false, true, "Tap INSTALL to confirm");
            return;
        }

        cleanupFile(cachePath);

        if (status == PackageInstaller.STATUS_SUCCESS) {
            notifyListener(pkg, ver, true, false, "Installed " + safe(pkg) + " v" + safe(ver));
        } else {
            String msg = (statusMsg == null || statusMsg.trim().isEmpty())
                    ? ("Install failed (" + status + ")")
                    : statusMsg.trim();
            notifyListener(pkg, ver, false, false, msg);
        }
    }

    private static Intent getExtraIntent(Intent src) {
        if (Build.VERSION.SDK_INT >= 33) {
            return src.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        }
        //noinspection deprecation
        return src.getParcelableExtra(Intent.EXTRA_INTENT);
    }

    private static void cleanupFile(String path) {
        if (path == null || path.isEmpty()) {
            return;
        }
        File f = new File(path);
        if (f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static void notifyListener(final String pkg, final String ver, final boolean success,
                                       final boolean pending, final String message) {
        final Listener l = activeListener;
        if (l == null) {
            return;
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                Listener current = activeListener;
                if (current != null) {
                    current.onInstallResult(safe(pkg), safe(ver), success, pending, message);
                }
            }
        });
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
