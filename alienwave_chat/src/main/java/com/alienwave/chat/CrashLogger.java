package com.alienwave.chat;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Writes the latest uncaught crash trace to app-private storage for on-device debugging.
 */
public final class CrashLogger {

    private static final String FILE_NAME = "last_crash.txt";
    private static volatile boolean installed = false;

    private CrashLogger() {
    }

    public static synchronized void install(Context ctx) {
        if (installed) {
            return;
        }
        installed = true;
        final Context appCtx = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                record(appCtx, "Thread: " + t.getName(), e);
                if (prev != null) {
                    prev.uncaughtException(t, e);
                }
            }
        });
    }

    public static void record(Context ctx, String note, Throwable t) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            pw.println("TIME: " + ts);
            if (note != null && !note.isEmpty()) {
                pw.println("NOTE: " + note);
            }
            if (t != null) {
                t.printStackTrace(pw);
            }
            pw.flush();
            File f = new File(ctx.getFilesDir(), FILE_NAME);
            try (FileOutputStream fos = new FileOutputStream(f, false)) {
                fos.write(sw.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    public static String readLast(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE_NAME);
        if (!f.exists()) {
            return "No crashes recorded.";
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int r;
            while ((r = fis.read(buf)) != -1) {
                bos.write(buf, 0, r);
            }
            String txt = new String(bos.toByteArray(), StandardCharsets.UTF_8).trim();
            return txt.isEmpty() ? "No crashes recorded." : txt;
        } catch (Exception e) {
            return "Could not read crash log: " + e.getMessage();
        }
    }

    public static void clear(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), FILE_NAME);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Exception ignored) {
        }
    }
}
