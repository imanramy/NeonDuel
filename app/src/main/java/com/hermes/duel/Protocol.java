package com.hermes.duel;

/**
 * Line protocol over Bluetooth RFCOMM (version ND5).
 * Host is authoritative and broadcasts state at ~30 Hz; guest sends paddle input and heartbeats.
 * All floats travel as integers in tenths to keep lines tiny.
 *
 * ND4 changes (vs ND3):
 *  - S line carries tick / matchSeq / guestSmashSeq
 *  - game events travel in a reliable V line (bitmask + owners + scorer) so the guest can play
 *    every hit / wall / shield / bumper / power / goal / win exactly once
 *  - input carries the guest's smash epoch so a stale input can never re-arm the charge
 *  - state carries no events and is sent latest-only; a stale tick is rejected
 * ND5: the V line also carries the match winner, so the guest's win/lose sound never depends on
 * the state packet arriving first.
 */
public final class Protocol {

    public static final String VERSION = "ND5";
    public static final String HELLO = "HELLO " + VERSION;
    public static final String REMATCH = "R";
    public static final String PAUSE = "PAUSE";
    public static final String RESUME = "RESUME";
    public static final String PING_PREFIX = "P,";
    public static final String ECHO_PREFIX = "E,";
    public static final String INPUT_PREFIX = "I,";
    public static final String STATE_PREFIX = "S,";
    public static final String EVENTS_PREFIX = "V,";

    /** Event bitmask bits used in the V line. */
    public static final int EV_WALL = 1;
    public static final int EV_PADDLE = 2;
    public static final int EV_SCORE = 4;
    public static final int EV_POWER = 8;
    public static final int EV_WIN = 16;
    public static final int EV_SHIELD = 32;
    public static final int EV_SMASH = 64;
    public static final int EV_BUMPER = 128;
    public static final int EV_OVERDRIVE = 256;

    private Protocol() {}

    private static int q(float v) { return Math.round(v * 10f); }

    /** Network metadata that travels next to the S line (kept out of GameEngine fields). */
    public static class StateMeta {
        public int tick = -1;
        public int matchSeq = -1;
        public int guestSmashSeq = -1;
        /** Guest keeps its own locally simulated charge (the host copy is only a mirror). */
        public boolean keepLocalCharge = false;
    }

    /** Game events queued for the reliable V line. */
    public static class NetEvents {
        public int evSeq;
        public int tick;
        public int ev;
        public int paddleOwner;
        public int shieldOwner;
        public int smashOwner;
        public int scorer;
        public int winner;
    }

    /** Host -> guest state line. */
    public static String encodeState(GameEngine e) {
        return encodeState(e, 0, 0);
    }

    public static String encodeState(GameEngine e, int matchSeq, int guestSmashSeq) {
        StringBuilder sb = new StringBuilder(150);
        sb.append(STATE_PREFIX)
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
          .append(e.seriesG).append(',')
          .append(e.tick).append(',')
          .append(matchSeq).append(',')
          .append(guestSmashSeq);
        return sb.toString();
    }

    /** Number of comma-separated tokens in a state line, including the leading "S" tag. */
    public static final int STATE_FIELDS = 37;

    /** Legacy / test entry point: applies a state line without extra validation metadata. */
    public static boolean applyState(GameEngine e, String line) {
        return applyState(e, line, null);
    }

    /**
     * Applies a state line onto the guest's view-model engine.
     * Rejects malformed, out-of-range and stale (older tick) lines. Ball position is applied with
     * a smooth catch-up offset so the guest view interpolates instead of snapping.
     */
    public static boolean applyState(GameEngine e, String line, StateMeta meta) {
        if (line == null || !line.startsWith(STATE_PREFIX)) return false;
        String[] f = line.split(",");
        if (f.length < STATE_FIELDS) return false;
        try {
            float bx = Integer.parseInt(f[1]) / 10f;
            float by = Integer.parseInt(f[2]) / 10f;
            float vx = Integer.parseInt(f[3]) / 10f;
            float vy = Integer.parseInt(f[4]) / 10f;
            float ph = Integer.parseInt(f[5]) / 10f;
            int sh = Integer.parseInt(f[7]);
            int sg = Integer.parseInt(f[8]);
            float wideH = Integer.parseInt(f[9]) / 10f;
            float wideG = Integer.parseInt(f[10]) / 10f;
            float freezeH = Integer.parseInt(f[11]) / 10f;
            float freezeG = Integer.parseInt(f[12]) / 10f;
            int alive = Integer.parseInt(f[13]);
            float serveTimer = Integer.parseInt(f[14]) / 10f;
            int winner = Integer.parseInt(f[15]);
            int pwType = Integer.parseInt(f[16]);
            float pwX = Integer.parseInt(f[17]) / 10f;
            float pwY = Integer.parseInt(f[18]) / 10f;
            int lastHitter = Integer.parseInt(f[19]);
            float wallH = Integer.parseInt(f[20]) / 10f;
            float wallG = Integer.parseInt(f[21]) / 10f;
            float wallHx = Integer.parseInt(f[22]) / 10f;
            float wallGx = Integer.parseInt(f[23]) / 10f;
            float slow = Integer.parseInt(f[24]) / 10f;
            int rally = Integer.parseInt(f[25]);
            int maxRally = Integer.parseInt(f[26]);
            float goalFlash = Integer.parseInt(f[27]) / 10f;
            int goalFlashSide = Integer.parseInt(f[28]);
            float chargeH = Integer.parseInt(f[29]) / 10f;
            float chargeG = Integer.parseInt(f[30]) / 10f;
            float hot = Integer.parseInt(f[31]) / 10f;
            int seriesH = Integer.parseInt(f[32]);
            int seriesG = Integer.parseInt(f[33]);
            int tick = Integer.parseInt(f[34]);
            int matchSeq = Integer.parseInt(f[35]);
            int guestSmashSeq = Integer.parseInt(f[36]);

            // range validation: a corrupt or hostile line must never reach the view-model
            if (bx < 0 || bx > GameEngine.W || by < 0 || by > GameEngine.H) return false;
            if (Math.abs(vx) > 600f || Math.abs(vy) > 600f) return false;
            if (ph < 0 || ph > GameEngine.W) return false;
            if (sh < 0 || sg < 0 || sh > GameEngine.WIN_SCORE || sg > GameEngine.WIN_SCORE) return false;
            if (alive != 0 && alive != 1) return false;
            if (winner < 0 || winner > 2 || lastHitter < 0 || lastHitter > 2) return false;
            if (pwType < 0 || pwType > 4) return false;
            if (pwX < 0 || pwX > GameEngine.W || pwY < 0 || pwY > GameEngine.H) return false;
            if (serveTimer < -0.1f || serveTimer > 10f) return false;
            if (!inRange(wideH, 0, 60) || !inRange(wideG, 0, 60) || !inRange(freezeH, 0, 60) || !inRange(freezeG, 0, 60)
                    || !inRange(wallH, 0, 60) || !inRange(wallG, 0, 60) || !inRange(slow, 0, 60) || !inRange(hot, 0, 60)
                    || !inRange(chargeH, 0, 1) || !inRange(chargeG, 0, 1)) return false;
            if (wallHx < 0 || wallHx > GameEngine.W || wallGx < 0 || wallGx > GameEngine.W) return false;
            if (rally < 0 || rally > 100000 || maxRally < 0 || maxRally > 100000) return false;
            if (goalFlash < 0 || goalFlash > 1.1f || goalFlashSide < 0 || goalFlashSide > 2) return false;
            if (seriesH < 0 || seriesG < 0 || seriesH > GameEngine.SERIES_TARGET || seriesG > GameEngine.SERIES_TARGET) return false;
            if (tick < 0 || matchSeq < 0 || guestSmashSeq < 0) return false;

            if (meta != null) {
                if (tick < e.netTick) return false;   // stale / reordered packet
                e.netTick = tick;
                if (matchSeq != e.netMatchSeq) {
                    e.netMatchSeq = matchSeq;
                }
            }

            // ball: the authoritative position becomes the interpolation target; only a teleport
            // (serve start/stop or a jump larger than 25 units) snaps the rendered ball.
            float dx = e.bx - bx, dy = e.by - by;
            boolean teleport = e.ballAlive != (alive != 0) || Math.hypot(dx, dy) > 25.0;
            e.targetBx = bx;
            e.targetBy = by;
            if (teleport) {
                e.bx = bx;
                e.by = by;
            }
            e.vx = vx;
            e.vy = vy;
            float nph = ph;
            // NOTE: the guest's own paddle (pg / targetG) is never overwritten here. The guest drives
            // it locally from its own touch input; the host's copy of pg is only a mirror.
            if (Math.abs(nph - e.ph) > 12f) e.ph = nph;   // snap only on teleport
            e.targetH = nph;
            e.sh = sh;
            e.sg = sg;
            e.wideH = wideH;
            e.wideG = wideG;
            e.freezeH = freezeH;
            e.freezeG = freezeG;
            e.ballAlive = alive != 0;
            e.serveTimer = serveTimer;
            e.winner = winner;
            e.pwType = pwType;
            e.pwX = pwX;
            e.pwY = pwY;
            e.lastHitter = lastHitter;
            e.wallH = wallH;
            e.wallG = wallG;
            e.wallHx = wallHx;
            e.wallGx = wallGx;
            e.slow = slow;
            e.rally = rally;
            e.maxRally = maxRally;
            e.goalFlash = goalFlash;
            e.goalFlashSide = goalFlashSide;
            e.chargeH = chargeH;
            if (meta == null || !meta.keepLocalCharge) e.chargeG = chargeG;
            e.hot = hot;
            e.seriesH = seriesH;
            e.seriesG = seriesG;
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static boolean inRange(float v, float lo, float hi) {
        return v >= lo && v <= hi;
    }

    /** Guest -> host paddle input: "I,x,chargeTenths,smashEpoch". */
    public static String encodeInput(float x, float charge) {
        return encodeInput(x, charge, 0);
    }

    public static String encodeInput(float x, float charge, int epoch) {
        return INPUT_PREFIX + q(x) + "," + q(charge) + "," + Math.max(0, epoch);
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
        int comma2 = line.indexOf(',', comma + 1);
        int end = comma2 < 0 ? line.length() : comma2;
        try {
            return Integer.parseInt(line.substring(comma + 1, end).trim()) / 10f;
        } catch (NumberFormatException ex) {
            return 0f;
        }
    }

    /** Guest smash epoch attached to the input; 0 for legacy "I,x" lines. */
    public static int decodeInputEpoch(String line) {
        int comma = line.indexOf(',', INPUT_PREFIX.length());
        if (comma < 0) return 0;
        int comma2 = line.indexOf(',', comma + 1);
        if (comma2 < 0) return 0;
        try {
            return Integer.parseInt(line.substring(comma2 + 1).trim());
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /** Host -> guest reliable event line "V,evSeq,tick,ev,paddleOwner,shieldOwner,smashOwner,scorer,winner". */
    public static String encodeEvents(NetEvents ev) {
        return EVENTS_PREFIX + ev.evSeq + "," + ev.tick + "," + ev.ev + ","
                + ev.paddleOwner + "," + ev.shieldOwner + "," + ev.smashOwner + "," + ev.scorer + ","
                + ev.winner;
    }

    public static final int EVENT_FIELDS = 9;

    public static boolean parseEvents(String line, NetEvents out) {
        if (line == null || !line.startsWith(EVENTS_PREFIX) || out == null) return false;
        String[] f = line.split(",");
        if (f.length < EVENT_FIELDS) return false;
        try {
            out.evSeq = Integer.parseInt(f[1]);
            out.tick = Integer.parseInt(f[2]);
            out.ev = Integer.parseInt(f[3]);
            out.paddleOwner = Integer.parseInt(f[4]);
            out.shieldOwner = Integer.parseInt(f[5]);
            out.smashOwner = Integer.parseInt(f[6]);
            out.scorer = Integer.parseInt(f[7]);
            out.winner = Integer.parseInt(f[8]);
            return out.evSeq >= 0 && out.tick >= 0 && out.winner >= 0 && out.winner <= 2;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    /** Ping payload: the sender's elapsedRealtime in ms, echoed back verbatim by the peer. */
    public static String encodePing(long ms) {
        return PING_PREFIX + ms;
    }

    public static long decodePing(String line) {
        return Long.parseLong(line.substring(PING_PREFIX.length()));
    }

    public static String encodeEcho(long ms) {
        return ECHO_PREFIX + ms;
    }

    public static long decodeEcho(String line) {
        return Long.parseLong(line.substring(ECHO_PREFIX.length()));
    }
}
