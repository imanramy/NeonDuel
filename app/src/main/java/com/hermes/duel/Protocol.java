package com.hermes.duel;

/**
 * Line protocol over Bluetooth RFCOMM (version ND3).
 * Host is authoritative and broadcasts state at ~30 Hz; guest sends paddle input and pings.
 * All floats travel as integers in tenths to keep lines tiny.
 */
public final class Protocol {

    public static final String VERSION = "ND3";
    public static final String HELLO = "HELLO " + VERSION;
    public static final String REMATCH = "R";
    public static final String PING_PREFIX = "P,";
    public static final String INPUT_PREFIX = "I,";

    private Protocol() {}

    private static int q(float v) { return Math.round(v * 10f); }

    /** Host -> guest state line. */
    public static String encodeState(GameEngine e) {
        StringBuilder sb = new StringBuilder(130);
        sb.append("S,")
          .append(q(e.bx)).append(',')
          .append(q(e.by)).append(',')
          .append(q(e.vx)).append(',')
          .append(q(e.vy)).append(',')
          .append(q(e.ph)).append(',')
          .append(q(e.pg)).append(',')
          .append(e.sh).append(',')
          .append(e.sg).append(',')
          .append(q(e.wideH)).append(',')
          .append(q(e.wideG)).append(',')
          .append(q(e.freezeH)).append(',')
          .append(q(e.freezeG)).append(',')
          .append(e.ballAlive ? 1 : 0).append(',')
          .append(q(e.serveTimer)).append(',')
          .append(e.winner).append(',')
          .append(e.pwType).append(',')
          .append(q(e.pwX)).append(',')
          .append(q(e.pwY)).append(',')
          .append(e.lastHitter).append(',')
          .append(q(e.wallH)).append(',')
          .append(q(e.wallG)).append(',')
          .append(q(e.wallHx)).append(',')
          .append(q(e.wallGx)).append(',')
          .append(q(e.slow)).append(',')
          .append(e.rally).append(',')
          .append(e.maxRally).append(',')
          .append(q(e.goalFlash)).append(',')
          .append(e.goalFlashSide).append(',')
          .append(q(e.chargeH)).append(',')
          .append(q(e.chargeG)).append(',')
          .append(q(e.hot)).append(',')
          .append(e.seriesH).append(',')
          .append(e.seriesG);
        return sb.toString();
    }

    /** Number of comma-separated tokens in a state line, including the leading "S" tag. */
    public static final int STATE_FIELDS = 34;

    /** Applies a state line onto the guest's view-model engine. Returns false if malformed. */
    public static boolean applyState(GameEngine e, String line) {
        if (line == null || !line.startsWith("S,")) return false;
        String[] f = line.split(",");
        if (f.length < STATE_FIELDS) return false;
        try {
            e.bx = Integer.parseInt(f[1]) / 10f;
            e.by = Integer.parseInt(f[2]) / 10f;
            e.vx = Integer.parseInt(f[3]) / 10f;
            e.vy = Integer.parseInt(f[4]) / 10f;
            float nph = Integer.parseInt(f[5]) / 10f;
            // NOTE: the guest's own paddle (pg / targetG) is never overwritten here. The guest drives
            // it locally from its own touch input; the host's copy of pg is only a mirror. Writing
            // targetG from the state line made the paddle rubber-band back every packet.
            if (Math.abs(nph - e.ph) > 12f) e.ph = nph;   // snap only on teleport
            e.targetH = nph;
            e.sh = Integer.parseInt(f[7]);
            e.sg = Integer.parseInt(f[8]);
            e.wideH = Integer.parseInt(f[9]) / 10f;
            e.wideG = Integer.parseInt(f[10]) / 10f;
            e.freezeH = Integer.parseInt(f[11]) / 10f;
            e.freezeG = Integer.parseInt(f[12]) / 10f;
            e.ballAlive = Integer.parseInt(f[13]) != 0;
            e.serveTimer = Integer.parseInt(f[14]) / 10f;
            e.winner = Integer.parseInt(f[15]);
            e.pwType = Integer.parseInt(f[16]);
            e.pwX = Integer.parseInt(f[17]) / 10f;
            e.pwY = Integer.parseInt(f[18]) / 10f;
            e.lastHitter = Integer.parseInt(f[19]);
            e.wallH = Integer.parseInt(f[20]) / 10f;
            e.wallG = Integer.parseInt(f[21]) / 10f;
            e.wallHx = Integer.parseInt(f[22]) / 10f;
            e.wallGx = Integer.parseInt(f[23]) / 10f;
            e.slow = Integer.parseInt(f[24]) / 10f;
            e.rally = Integer.parseInt(f[25]);
            e.maxRally = Integer.parseInt(f[26]);
            e.goalFlash = Integer.parseInt(f[27]) / 10f;
            e.goalFlashSide = Integer.parseInt(f[28]);
            e.chargeH = Integer.parseInt(f[29]) / 10f;
            e.chargeG = Integer.parseInt(f[30]) / 10f;
            e.hot = Integer.parseInt(f[31]) / 10f;
            e.seriesH = Integer.parseInt(f[32]);
            e.seriesG = Integer.parseInt(f[33]);
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    /** Guest -> host paddle input: "I,x,chargeTenths". */
    public static String encodeInput(float x, float charge) {
        return INPUT_PREFIX + q(x) + "," + q(charge);
    }

    public static float decodeInput(String line) {
        int comma = line.indexOf(',', INPUT_PREFIX.length());
        if (comma < 0) return Integer.parseInt(line.substring(INPUT_PREFIX.length())) / 10f;
        return Integer.parseInt(line.substring(INPUT_PREFIX.length(), comma)) / 10f;
    }

    /** Charge part of an input line; 0 when an older peer sends only "I,x". */
    public static float decodeInputCharge(String line) {
        int comma = line.indexOf(',', INPUT_PREFIX.length());
        if (comma < 0) return 0f;
        try {
            return Integer.parseInt(line.substring(comma + 1).trim()) / 10f;
        } catch (NumberFormatException ex) {
            return 0f;
        }
    }

    /** Ping payload: the sender's clock in ms, echoed back verbatim by the peer. */
    public static String encodePing(long ms) {
        return PING_PREFIX + ms;
    }

    public static long decodePing(String line) {
        return Long.parseLong(line.substring(PING_PREFIX.length()));
    }
}
