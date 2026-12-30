package com.hermes.duel;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Checks the latest GitHub release of the project and validates downloaded APKs.
 * Anonymous, read-only, no SDKs: plain HttpURLConnection + org.json.
 * Downloads live in {@link UpdateManager}.
 */
public final class UpdateChecker {

    public static final String REPO = "imanramy/NeonDuel";
    public static final String REPO_URL = "https://github.com/" + REPO;
    private static final String LATEST_API = "https://api.github.com/repos/" + REPO + "/releases/latest";

    public interface Callback { void onResult(Release release); }

    public static class Release {
        public String tag = "";
        public String version = "";
        public String notes = "";
        public String apkUrl = null;
        public String digest = null;   // optional "sha256:<hex>" published in the release API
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
                        String d = a.optString("digest", "");
                        r.digest = d.isEmpty() ? null : d;
                        break;
                    }
                }
            }
            r.newer = UpdatePolicy.isNewer(r.version, currentVersion);
            return r;
        } finally {
            c.disconnect();
        }
    }

    /** Numeric dotted version compare: "3.1" > "3.0", "3.10" > "3.9", "v3.1" == "3.1". */
    static int compare(String a, String b) {
        return Version.compare(a, b);
    }

    /**
     * Checks that the downloaded file is a real Neon Duel APK, signed with the same certificate as
     * the installed app, and that its versionCode is strictly higher (U3). Android's installer
     * enforces the signature too, but verifying first keeps a wrong/corrupt download from ever
     * reaching it.
     */
    public static boolean verifyApk(Context ctx, File apk) {
        try {
            PackageManager pm = ctx.getPackageManager();
            String pkg = ctx.getPackageName();
            String path = apk.getAbsolutePath();
            long installedCode;
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo self = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                installedCode = self.getLongVersionCode();
                PackageInfo archive = pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES);
                if (archive == null || !pkg.equals(archive.packageName)) return false;
                if (!UpdatePolicy.acceptsVersionCode(archive.getLongVersionCode(), installedCode)) return false;
                if (archive.signingInfo == null || self.signingInfo == null) return false;
                return sameSigners(archive.signingInfo.getApkContentsSigners(),
                        self.signingInfo.getApkContentsSigners());
            }
            @SuppressWarnings("deprecation")
            PackageInfo self = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            @SuppressWarnings("deprecation")
            long installedLegacy = self.versionCode;
            @SuppressWarnings("deprecation")
            PackageInfo archive = pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES);
            if (archive == null || !pkg.equals(archive.packageName)) return false;
            @SuppressWarnings("deprecation")
            long archiveLegacy = archive.versionCode;
            if (!UpdatePolicy.acceptsVersionCode(archiveLegacy, installedLegacy)) return false;
            @SuppressWarnings("deprecation")
            Signature[] a = archive.signatures;
            @SuppressWarnings("deprecation")
            Signature[] b = self.signatures;
            return sameSigners(a, b);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean sameSigners(Signature[] a, Signature[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) return false;
        for (Signature x : a) {
            boolean found = false;
            for (Signature y : b) {
                if (x != null && y != null && Arrays.equals(x.toByteArray(), y.toByteArray())) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }
}
