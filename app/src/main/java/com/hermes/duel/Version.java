package com.hermes.duel;

/** Pure-Java dotted-version helpers (no Android imports) so they can be unit-tested on the JVM. */
public final class Version {

    private Version() {}

    /** Numeric dotted compare: "3.1" > "3.0", "3.10" > "3.9", "v3.1" == "3.1", "0.118.3" > "0.1". */
    public static int compare(String a, String b) {
        int[] x = parse(a), y = parse(b);
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int xi = i < x.length ? x[i] : 0;
            int yi = i < y.length ? y[i] : 0;
            if (xi != yi) return xi > yi ? 1 : -1;
        }
        return 0;
    }

    /** Strips a leading "v" and splits on non-digits. "v3.1.2-beta" -> [3, 1, 2]. */
    static int[] parse(String v) {
        if (v == null) return new int[0];
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        String[] parts = s.split("[^0-9]+");
        int[] out = new int[parts.length];
        int k = 0;
        for (String p : parts) {
            if (p.isEmpty()) continue;
            try {
                out[k++] = Integer.parseInt(p);
            } catch (NumberFormatException ignored) {}
        }
        int[] trimmed = new int[k];
        System.arraycopy(out, 0, trimmed, 0, k);
        return trimmed;
    }
}
