package com.alienwave.store;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * HTTPS client for fetching Alienwave apps-manifest.json and verified release APKs.
 */
public final class StoreClient {

    public static final String REPO = "caaplin/alienwave";
    public static final String PAGES_MANIFEST_URL = "https://caaplin.github.io/alienwave/apps-manifest.json";
    public static final String RELEASES_API_URL = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String USER_AGENT = "alienwave-store/0.1.0";
    private static final int MAX_REDIRECTS = 5;

    public interface ProgressListener {
        void onProgress(long readBytes, long totalBytes);
    }

    public static final class FetchResult {
        public final StoreModel.Manifest manifest;
        public final String rawJson;
        public final String etag;
        public final boolean notModified;

        public FetchResult(StoreModel.Manifest manifest, String rawJson, String etag, boolean notModified) {
            this.manifest = manifest;
            this.rawJson = rawJson;
            this.etag = etag;
            this.notModified = notModified;
        }
    }

    private StoreClient() {
    }

    public static FetchResult fetchManifest(String cachedEtag, String cachedJson, boolean forceReleasesApi)
            throws IOException, JSONException {
        if (!forceReleasesApi) {
            try {
                return fetchFromPages(cachedEtag, cachedJson);
            } catch (IOException | JSONException ignored) {
                // Fall through to GitHub Releases API for freshest build metadata.
            }
        }
        return fetchFromReleasesApi();
    }

    private static FetchResult fetchFromPages(String cachedEtag, String cachedJson)
            throws IOException, JSONException {
        HttpURLConnection conn = openConnection(PAGES_MANIFEST_URL);
        if (cachedEtag != null && !cachedEtag.isEmpty() && cachedJson != null && !cachedJson.isEmpty()) {
            conn.setRequestProperty("If-None-Match", cachedEtag);
        }
        try {
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED && cachedJson != null && !cachedJson.isEmpty()) {
                StoreModel.Manifest m = parseManifestJson(cachedJson, "PAGES (CACHED)");
                return new FetchResult(m, cachedJson, cachedEtag, true);
            }
            if (code < 200 || code >= 300) {
                throw new IOException("Pages HTTP " + code);
            }
            String body = readStreamUtf8(conn.getInputStream());
            String etag = conn.getHeaderField("ETag");
            StoreModel.Manifest m = parseManifestJson(body, "PAGES");
            if (m.apps.isEmpty()) {
                throw new IOException("Empty Pages manifest");
            }
            return new FetchResult(m, body, etag == null ? "" : etag, false);
        } finally {
            conn.disconnect();
        }
    }

    private static FetchResult fetchFromReleasesApi() throws IOException, JSONException {
        HttpURLConnection conn = openConnection(RELEASES_API_URL);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        String relBody;
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("GitHub API HTTP " + code);
            }
            relBody = readStreamUtf8(conn.getInputStream());
        } finally {
            conn.disconnect();
        }

        JSONObject rel = new JSONObject(relBody);
        String tag = rel.optString("tag_name", "LATEST").toUpperCase();
        String publishedAt = rel.optString("published_at", "");
        JSONArray assets = rel.optJSONArray("assets");
        if (assets == null) {
            assets = new JSONArray();
        }

        String manifestAssetUrl = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            if ("apps-manifest.json".equals(a.optString("name"))) {
                manifestAssetUrl = a.optString("browser_download_url");
                break;
            }
        }

        if (manifestAssetUrl != null && StoreModel.isHttpsUrl(manifestAssetUrl)) {
            String rawManifest = fetchTextFollowingRedirects(manifestAssetUrl);
            StoreModel.Manifest m = parseManifestJson(rawManifest, "RELEASE " + tag);
            if (!m.apps.isEmpty()) {
                return new FetchResult(m, rawManifest, "", false);
            }
        }

        // Synthesize fallback entries from APK assets if apps-manifest.json is absent.
        List<StoreModel.AppEntry> entries = new ArrayList<>();
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            String name = a.optString("name", "");
            if (!name.endsWith(".apk")) {
                continue;
            }
            String folder = name.replaceFirst("-v[^-]+\\.apk$", "").replaceFirst("\\.apk$", "");
            String appName = folder.replaceFirst("^alienwave_", "").replace('_', ' ');
            String pkg = "com.alienwave." + folder.replaceFirst("^alienwave_", "");
            String url = a.optString("browser_download_url", StoreModel.fallbackApkUrl(REPO, name));
            long size = a.optLong("size", 0L);
            entries.add(new StoreModel.AppEntry(folder, appName, pkg, "latest", 1L, name, size, "", url));
        }
        StoreModel.Manifest m = new StoreModel.Manifest(publishedAt, tag, "RELEASE " + tag, entries);
        return new FetchResult(m, "", "", false);
    }

    public static StoreModel.Manifest parseManifestJson(String json, String sourceLabel) throws JSONException {
        JSONObject root = new JSONObject(json);
        String generatedAt = root.optString("generated_at", "");
        String runId = root.optString("release_run_id", "");
        JSONArray arr = root.optJSONArray("apps");
        List<StoreModel.AppEntry> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String folder = o.optString("folder", "");
                String appName = o.optString("appName", folder);
                String pkg = o.optString("applicationId", "");
                String vName = o.optString("versionName", "0.0.0");
                long vCode = o.optLong("versionCode", 0L);
                String apkFile = o.optString("apkFile", "");
                long size = o.optLong("sizeBytes", 0L);
                String sha = o.optString("sha256", "");
                String dlUrl = o.optString("downloadUrl", "");
                if (dlUrl.isEmpty()) {
                    dlUrl = StoreModel.fallbackApkUrl(REPO, apkFile);
                }
                if (pkg.isEmpty() || !StoreModel.isHttpsUrl(dlUrl)) {
                    continue;
                }
                list.add(new StoreModel.AppEntry(folder, appName, pkg, vName, vCode, apkFile, size, sha, dlUrl));
            }
        }
        return new StoreModel.Manifest(generatedAt, runId, sourceLabel, list);
    }

    public static void downloadApk(StoreModel.AppEntry app, File destFile, ProgressListener listener)
            throws IOException {
        if (app == null || !StoreModel.isHttpsUrl(app.downloadUrl)) {
            throw new IOException("Invalid APK URL");
        }
        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create cache dir");
        }
        File tmpFile = new File(destFile.getAbsolutePath() + ".tmp");
        if (tmpFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            tmpFile.delete();
        }

        HttpURLConnection conn = openFollowingRedirects(app.downloadUrl);
        try {
            long total = conn.getContentLengthLong();
            if (total <= 0L) {
                total = app.sizeBytes;
            }
            MessageDigest sha256;
            try {
                sha256 = MessageDigest.getInstance("SHA-256");
            } catch (Exception e) {
                throw new IOException("SHA-256 unavailable", e);
            }

            long readTotal = 0L;
            byte[] buf = new byte[16384];
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(tmpFile)) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (n == 0) {
                        continue;
                    }
                    out.write(buf, 0, n);
                    sha256.update(buf, 0, n);
                    readTotal += n;
                    if (listener != null) {
                        listener.onProgress(readTotal, total);
                    }
                }
                out.flush();
            }

            if (readTotal <= 0L) {
                throw new IOException("Downloaded empty file");
            }

            String actualSha = StoreModel.hexSha256(sha256.digest());
            if (StoreModel.isValidSha256(app.sha256) && !app.sha256.equalsIgnoreCase(actualSha)) {
                throw new IOException("SHA-256 mismatch");
            }

            if (destFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                destFile.delete();
            }
            if (!tmpFile.renameTo(destFile)) {
                throw new IOException("Failed to finalize APK");
            }
        } catch (IOException e) {
            if (tmpFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
            }
            throw e;
        } finally {
            conn.disconnect();
        }
    }

    private static String fetchTextFollowingRedirects(String urlStr) throws IOException {
        HttpURLConnection conn = openFollowingRedirects(urlStr);
        try {
            return readStreamUtf8(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openFollowingRedirects(String startUrl) throws IOException {
        String current = startUrl;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            if (!StoreModel.isHttpsUrl(current)) {
                throw new IOException("Refusing non-HTTPS URL");
            }
            HttpURLConnection conn = openConnection(current);
            conn.setInstanceFollowRedirects(false);
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307
                    || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new IOException("Redirect without Location");
                }
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            if (code < 200 || code >= 300) {
                conn.disconnect();
                throw new IOException("HTTP " + code);
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    private static HttpURLConnection openConnection(String urlStr) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(25000);
        conn.setUseCaches(false);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        return conn;
    }

    private static String readStreamUtf8(InputStream in) throws IOException {
        try (InputStream s = in; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = s.read(buf)) >= 0) {
                if (n > 0) {
                    bos.write(buf, 0, n);
                }
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
