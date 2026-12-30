package com.hermes.duel;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Download + verification of a release APK (U1..U4).
 *  - stored in the app's internal files dir (updates/update.apk), never on shared storage
 *  - written to a .part file and renamed only after the SHA-256 digest, the signing certificate
 *    and the versionCode all check out
 *  - cancel() really stops the HTTP transfer and deletes the partial file
 */
public final class UpdateManager {

    public interface Progress {
        void onProgress(int pct);
        void onDone(File apk);
        void onError(String message);
        void onCancelled();
    }

    private static final long MAX_DOWNLOAD = 200L * 1024 * 1024;
    private static final String PART = "update.apk.part";
    private static final String FINAL = "update.apk";

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Download active;

    public UpdateManager(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    public static File updatesDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "updates");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public File currentApk() { return new File(updatesDir(ctx), FINAL); }

    public boolean isDownloading() { return active != null && !active.finished; }

    /** Cancels the running download (closes the HTTP connection, deletes the partial file). */
    public void cancel() {
        Download d;
        synchronized (this) { d = active; active = null; }
        if (d != null) d.cancel();
    }

    public void startDownload(final UpdateChecker.Release info, final Progress p) {
        cancel();
        final Download d = new Download(info, p);
        synchronized (this) { active = d; }
        d.thread.start();
    }

    /** Removes stale update files except the one that is about to be installed. */
    public void cleanupOld(File keep) {
        try {
            File[] files = updatesDir(ctx).listFiles();
            if (files == null) return;
            for (File f : files) {
                if (!f.equals(keep)) f.delete();
            }
        } catch (Exception ignored) {}
    }

    private final class Download implements Runnable {
        final UpdateChecker.Release info;
        final Progress progress;
        final Thread thread;
        volatile boolean cancelled, finished;
        volatile HttpURLConnection conn;

        Download(UpdateChecker.Release info, Progress p) {
            this.info = info;
            this.progress = p;
            this.thread = new Thread(this, "update-download");
            this.thread.setDaemon(true);
        }

        void cancel() {
            cancelled = true;
            HttpURLConnection c = conn;
            if (c != null) {
                try { c.disconnect(); } catch (Exception ignored) {}
            }
            thread.interrupt();
        }

        void fail(String msg) {
            if (finished) return;
            finished = true;
            synchronized (UpdateManager.this) { if (active == this) active = null; }
            main.post(() -> progress.onError(msg));
        }

        @Override public void run() {
            File dir = updatesDir(ctx);
            File part = new File(dir, PART);
            File out = new File(dir, FINAL);
            try {
                if (!UpdatePolicy.hasUsableDigest(info.digest)) {
                    fail(S.t("update_no_digest"));
                    return;
                }
                if (part.exists()) part.delete();

                HttpURLConnection c = (HttpURLConnection) new URL(info.apkUrl).openConnection();
                conn = c;
                c.setConnectTimeout(10000);
                c.setReadTimeout(20000);
                c.setRequestProperty("User-Agent", "NeonDuel-Android");
                // Android's HttpURLConnection adds "Accept-Encoding: gzip" on its own and then drops
                // Content-Length, which broke the percentage readout. Ask for identity to keep it.
                c.setRequestProperty("Accept-Encoding", "identity");
                c.setInstanceFollowRedirects(true);
                int code = c.getResponseCode();
                if (code / 100 != 2) throw new IOException("HTTP " + code);

                long contentLen = c.getContentLengthLong();
                if (contentLen > MAX_DOWNLOAD) throw new IOException("file too large");
                int total = contentLen > 0 ? (int) contentLen : -1;
                int lastPct = -1;
                long got = 0;
                try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(part)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled) throw new IOException("cancelled");
                        got += n;
                        if (got > MAX_DOWNLOAD) throw new IOException("file too large");
                        fo.write(buf, 0, n);
                        if (total > 0) {
                            int pct = (int) Math.min(100, got * 100 / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                final int f = pct;
                                main.post(() -> { if (!cancelled && !finished) progress.onProgress(f); });
                            }
                        }
                    }
                }
                if (cancelled) throw new IOException("cancelled");
                if (total > 0 && got != total) throw new IOException("incomplete download");

                if (!UpdatePolicy.digestMatches(part, info.digest)) {
                    part.delete();
                    fail(S.t("update_corrupt"));
                    return;
                }
                if (!UpdateChecker.verifyApk(ctx, part)) {
                    part.delete();
                    fail(S.t("update_corrupt"));
                    return;
                }
                if (out.exists()) out.delete();
                if (!part.renameTo(out)) {
                    // fall back to a copy+delete if rename is not possible on this filesystem
                    throw new IOException("rename failed");
                }
                finished = true;
                synchronized (UpdateManager.this) { if (active == this) active = null; }
                main.post(() -> { if (!cancelled) progress.onDone(out); });
            } catch (Throwable t) {
                part.delete();
                if (cancelled) {
                    if (!finished) {
                        finished = true;
                        synchronized (UpdateManager.this) { if (active == this) active = null; }
                        main.post(progress::onCancelled);
                    }
                } else {
                    String msg = t.getMessage();
                    fail(msg == null || msg.isEmpty() ? S.t("update_error_generic") : msg);
                }
            } finally {
                HttpURLConnection c = conn;
                if (c != null) c.disconnect();
            }
        }
    }
}
