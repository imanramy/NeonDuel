package com.hermes.duel;

import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;

/**
 * Pure rules for accepting an in-app update APK (no Android imports → JVM-testable).
 *  - a SHA-256 digest is mandatory; a release without one is never auto-installed
 *  - the downloaded file must match the digest
 *  - the new versionCode must be strictly greater than the installed one
 */
public final class UpdatePolicy {

    private UpdatePolicy() {}

    /** True only for "sha256:" followed by exactly 64 hex characters. */
    public static boolean hasUsableDigest(String digest) {
        if (digest == null) return false;
        String d = digest.trim().toLowerCase();
        if (!d.startsWith("sha256:")) return false;
        String hex = d.substring(7);
        if (hex.length() != 64) return false;
        for (int i = 0; i < hex.length(); i++) {
            char c = hex.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!ok) return false;
        }
        return true;
    }

    /** Compares the file's SHA-256 with a "sha256:<hex>" digest. Missing/invalid digest = reject. */
    public static boolean digestMatches(File f, String digest) {
        if (f == null || !f.isFile() || !hasUsableDigest(digest)) return false;
        String want = digest.trim().toLowerCase().substring(7);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            StringBuilder hex = new StringBuilder(64);
            for (byte b : md.digest()) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return want.equals(hex.toString());
        } catch (Exception e) {
            return false;
        }
    }

    /** The downloaded APK must be a strictly newer build than the installed app. */
    public static boolean acceptsVersionCode(long archiveCode, long installedCode) {
        return archiveCode > installedCode;
    }

    /** Labels for an update check result. */
    public static boolean isNewer(String remoteVersion, String installedVersion) {
        return Version.compare(remoteVersion, installedVersion) > 0;
    }
}
