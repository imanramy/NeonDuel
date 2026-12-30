package com.hermes.duel;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Checks the latest GitHub release of the project and downloads the APK asset.
 * Anonymous, read-only, no SDKs: plain HttpURLConnection + org.json.
 */
public final class UpdateChecker {

    public static final String REPO = "imanramy/NeonDuel";
    public static final String REPO_URL = "https://github.com/" + REPO;
    private static final String LATEST_API = "https://api.github.com/repos/" + REPO + "/releases/latest";

    public interface Callback { void onResult(Release release); }

    public interface Progress {
        void onProgress(int pct);
        void onDone(File file);
        void onError(String message);
    }

    public static class Release {
        public String tag = "";
        public String version = "";
        public String notes = "";
        public String apkUrl = null;
        public String pageUrl = REPO_URL;
        public boolean newer = false;
    }

    private UpdateChecker() {}

    /** Runs on a worker thread, answers on the main thread. Releases are always delivered as-is. */
    public static void check(final String currentVersion, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Release r;
            try {
                r = fetch(currentVersion);
            } catch (Throwable t) {
                r = null;
            }
            final Release out = r;
            main.post(() -> cb.onResult(out));
        }, "update-check").start();
    }

    private static Release fetch(String currentVersion) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(LATEST_API).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "NeonDuel-Android");
        try {
            if (c.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject o = new JSONObject(sb.toString());
            Release r = new Release();
            r.tag = o.optString("tag_name", "");
            r.version = r.tag.startsWith("v") || r.tag.startsWith("V") ? r.tag.substring(1) : r.tag;
            r.notes = o.optString("body", "");
            r.pageUrl = o.optString("html_url", REPO_URL);
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String name = a.optString("name", "");
                    if (name.toLowerCase().endsWith(".apk")) {
                        r.apkUrl = a.optString("browser_download_url", null);
                        break;
                    }
                }
            }
            r.newer = compare(r.version, currentVersion) > 0;
            return r;
        } finally {
            c.disconnect();
        }
    }

    /** Numeric dotted version compare: "3.1" > "3.0", "3.10" > "3.9", "v3.1" == "3.1". */
    static int compare(String a, String b) {
        return Version.compare(a, b);
    }

    /** Downloads a URL into the app's external files dir (no storage permission needed). */
    public static void download(final Context ctx, final String url, final String fileName, final Progress p) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                File dir = ctx.getExternalFilesDir(null);
                if (dir == null || !dir.exists()) dir.mkdirs();
                File out = new File(dir, fileName);

                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(20000);
                c.setRequestProperty("User-Agent", "NeonDuel-Android");
                // Android's HttpURLConnection adds "Accept-Encoding: gzip" on its own and then drops
                // Content-Length, which broke the percentage readout. Ask for identity to keep it.
                c.setRequestProperty("Accept-Encoding", "identity");
                c.setInstanceFollowRedirects(true);
                int code = c.getResponseCode();
                if (code / 100 != 2) throw new IOException("HTTP " + code);

                int total = c.getContentLengthLong() > 0 ? (int) c.getContentLengthLong() : c.getContentLength();
                int lastPct = -1;
                try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(out)) {
                    byte[] buf = new byte[8192];
                    int n;
                    long got = 0;
                    while ((n = in.read(buf)) > 0) {
                        fo.write(buf, 0, n);
                        got += n;
                        if (total > 0) {
                            int pct = (int) Math.min(100, got * 100 / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                final int f = pct;
                                main.post(() -> p.onProgress(f));
                            }
                        }
                    }
                }
                main.post(() -> p.onDone(out));
            } catch (Throwable t) {
                final String msg = t.getMessage() == null ? "خطای دانلود" : t.getMessage();
                main.post(() -> p.onError(msg));
            } finally {
                if (c != null) c.disconnect();
            }
        }, "update-download").start();
    }
}
