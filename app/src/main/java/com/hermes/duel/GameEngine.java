package com.hermes.duel;

/**
 * Pure-Java game logic (no Android imports) so it can be unit-tested on the desktop JVM.
 * Arena units: W = 100, H = 160, origin top-left. Host defends the bottom, guest the top.
 *
 * v3 additions: charge/smash, overdrive bumper, best-of-3 series.
 */
public class GameEngine {

    public static final float W = 100f, H = 160f;
    public static final float BALL_R = 3.4f;
    public static final float PADDLE_H = 2.8f;
    public static final float BASE_PADDLE_W = 22f;
    public static final float WIDE_MULT = 1.45f;
    public static final float HOST_Y = H - 8f;
    public static final float GUEST_Y = 8f;
    public static final int WIN_SCORE = 7;
    public static final float BASE_SPEED = 82f;
    public static final float MAX_SPEED = 225f;
    public static final float PADDLE_SPEED = 420f;

    /** Charge / smash. */
    public static final float CHARGE_TIME = 0.9f;     // seconds of holding still to reach 100%
    public static final float SMASH_MIN = 0.55f;      // charge needed for a smash
    public static final float SMASH_BOOST = 1.22f;    // extra speed multiplier on a smash
    public static final float SMASH_MAX = MAX_SPEED * 1.12f;
    public static final float HOT_TIME = 1.4f;        // how long the ball stays "hot" after a smash

    /** Overdrive: escalates long rallies. */
    public static final int OVERDRIVE_RALLY = 8;
    public static final float BUMPER_R = 5.5f;

    /** Series: best of three matches. */
    public static final int SERIES_TARGET = 2;

    /** Power-up kinds. */
    public static final int PW_NONE = 0, PW_WIDE = 1, PW_FREEZE = 2, PW_WALL = 3, PW_SLOW = 4;
    public static final float WIDE_TIME = 7f;
    public static final float FREEZE_TIME = 3.5f;
    public static final float WALL_TIME = 6f;
    public static final float SLOW_TIME = 4.5f;
    public static final float SLOW_MUL = 0.55f;
    public static final float WALL_W = 34f;
    public static final float WALL_H = 2.4f;
    public static final float WALL_GAP = 15f;   // distance of the shield in front of the goal line
    public static final float WALL_Y_HOST = HOST_Y - WALL_GAP;
    public static final float WALL_Y_GUEST = GUEST_Y + WALL_GAP;

    public float bx = W / 2, by = H / 2, vx = 0, vy = 0;
    public float ph = W / 2, pg = W / 2;          // paddle centres (x)
    public float pvh = 0, pvg = 0;                // paddle velocities
    public float targetH = W / 2, targetG = W / 2; // desired x from input
    public int sh = 0, sg = 0;
    public int seriesH = 0, seriesG = 0;          // matches won in the current series
    public float wideH = 0, wideG = 0, freezeH = 0, freezeG = 0;
    public float wallH = 0, wallG = 0;            // shield timers
    public float wallHx = W / 2, wallGx = W / 2;  // shield centre x (fixed where it was spawned)
    public float slow = 0;                        // ball slow-down timer
    public float chargeH = 0, chargeG = 0;        // 0..1 charge, written by the view / guest input
    public float hot = 0;                         // ball is "hot" after a smash
    public int rally = 0, maxRally = 0;           // paddle hits in this point / best this match
    public boolean ballAlive = false;
    public float serveTimer = 1.4f;
    public int serveDir = 1;      // +1 ball travels down (toward host), -1 up
    public int winner = 0;        // 0 none, 1 host, 2 guest
    public int lastHitter = 0;    // 1 host, 2 guest
    public float speed = BASE_SPEED;
    public int pwType = PW_NONE;
    public float pwX = 0, pwY = 0, pwLife = 0, pwCooldown = 5f;
    public float goalFlash = 0;   // 1 -> 0 flash on the side that conceded
    public int goalFlashSide = 0; // 1 host conceded, 2 guest conceded

    // network bookkeeping (ND4) — not part of the visible game state
    public int tick = 0;          // host frame counter, incremented on every step()
    public int netTick = 0;       // last tick accepted on the guest
    public int netMatchSeq = 0;   // last match sequence accepted on the guest
    public float targetBx = W / 2, targetBy = H / 2;   // guest authoritative ball target (interpolated)

    // one-frame events (for sound / vibration / particles)
    public boolean evWall, evPaddle, evScore, evPower, evWin, evShield, evSmash, evBumper, evOverdrive;
    public int evPaddleOwner, evScorer, evShieldOwner, evSmashOwner;

    public void reset() {
        // a finished series starts over on the next match, an unfinished one continues
        if (seriesH >= SERIES_TARGET || seriesG >= SERIES_TARGET) { seriesH = 0; seriesG = 0; }
        sh = 0; sg = 0;
        wideH = wideG = freezeH = freezeG = 0;
        wallH = wallG = 0;
        wallHx = wallGx = W / 2;
        slow = 0;
        chargeH = 0; chargeG = 0;
        hot = 0;
        rally = 0; maxRally = 0;
        winner = 0; lastHitter = 0;
        pwType = PW_NONE; pwCooldown = 5f;
        ph = pg = targetH = targetG = W / 2;
        pvh = pvg = 0;
        speed = BASE_SPEED;
        ballAlive = false;
        serveTimer = 1.4f;
        serveDir = 1;
        goalFlash = 0; goalFlashSide = 0;
        bx = W / 2; by = H / 2; vx = 0; vy = 0;
        targetBx = W / 2; targetBy = H / 2;
    }

    /** A rematch may only start once the current match has ended. */
    public boolean canRematch() {
        return winner != 0;
    }

    public float paddleW(boolean host) {
        boolean wide = host ? wideH > 0 : wideG > 0;
        return BASE_PADDLE_W * (wide ? WIDE_MULT : 1f);
    }

    /** Multiplier applied to the ball velocity (slow power-up). */
    public float ballSlowMul() {
        return slow > 0 ? SLOW_MUL : 1f;
    }

    /** Long rally escalation: a central bumper appears and the arena heats up. */
    public boolean overdrive() {
        return ballAlive && rally >= OVERDRIVE_RALLY;
    }

    /** Match point for either side. */
    public boolean matchPoint() {
        return winner == 0 && (sh >= WIN_SCORE - 1 || sg >= WIN_SCORE - 1);
    }

    /** Series decided by the given side. */
    public boolean seriesWon(int side) {
        return (side == 1 ? seriesH : seriesG) >= SERIES_TARGET;
    }

    public void step(float dt) {
        evWall = evPaddle = evScore = evPower = evWin = evShield = evSmash = evBumper = evOverdrive = false;
        if (!(dt > 0f)) return;   // guards dt == 0 (division by zero in pvh/pvg) and NaN
        tick++;
        if (winner != 0) {
            if (goalFlash > 0) goalFlash = Math.max(0, goalFlash - dt * 1.2f);
            return;
        }

        float oldH = ph, oldG = pg;
        float spH = PADDLE_SPEED * (freezeH > 0 ? 0.42f : 1f);
        float spG = PADDLE_SPEED * (freezeG > 0 ? 0.42f : 1f);
        ph = approach(ph, targetH, spH * dt);
        pg = approach(pg, targetG, spG * dt);
        pvh = (ph - oldH) / dt;
        pvg = (pg - oldG) / dt;

        wideH = Math.max(0, wideH - dt);
        wideG = Math.max(0, wideG - dt);
        freezeH = Math.max(0, freezeH - dt);
        freezeG = Math.max(0, freezeG - dt);
        wallH = Math.max(0, wallH - dt);
        wallG = Math.max(0, wallG - dt);
        slow = Math.max(0, slow - dt);
        hot = Math.max(0, hot - dt);
        if (goalFlash > 0) goalFlash = Math.max(0, goalFlash - dt * 1.6f);

        // a paddle that just grew (wide power-up) must stay inside the arena
        float hHalf = paddleW(true) / 2f;
        float gHalf = paddleW(false) / 2f;
        targetH = clamp(targetH, hHalf, W - hHalf);
        ph = clamp(ph, hHalf, W - hHalf);
        targetG = clamp(targetG, gHalf, W - gHalf);
        pg = clamp(pg, gHalf, W - gHalf);

        if (!ballAlive) {
            serveTimer -= dt;
            if (serveTimer <= 0) serve();
            return;
        }

        // Power-ups only live while the ball is in play: ticking them during the serve pause let
        // one spawn, expire, or be swallowed by the centre serve with lastHitter == 0.
        if (pwType != PW_NONE) {
            pwLife -= dt;
            if (pwLife <= 0) { pwType = PW_NONE; pwCooldown = 5f; }
        } else {
            pwCooldown -= dt;
            if (pwCooldown <= 0) spawnPower();
        }

        int n = 4;
        float sdt = dt / n;
        for (int i = 0; i < n && ballAlive; i++) substep(sdt);
    }

    private void serve() {
        serveTimer = 0f;
        bx = W / 2; by = H / 2;
        speed = BASE_SPEED;
        float sx = (Math.random() < 0.5 ? -1f : 1f);
        vx = sx * speed * 0.34f;
        vy = serveDir * speed * 0.94f;
        normalize(speed);
        ballAlive = true;
        rally = 0;
        hot = 0;
    }

    /**
     * Guest-side view update (runs every frame on the guest phone, which never simulates physics).
     * - ball: dead-reckon with the last received velocity, clamped inside the arena
     * - own paddle (guest, y = GUEST_Y): simulated locally from the local touch target, using the
     *   exact same speed/freeze rule as the host so both sides agree
     * - opponent paddle (host, y = HOST_Y): chase the position received from the host
     */
    public void stepGuestView(float dt) {
        if (ballAlive) {
            float m = ballSlowMul();
            bx += vx * m * dt;
            by += vy * m * dt;
            // reflect off the side walls while extrapolating so the guest ball does not stick to them
            if (bx < BALL_R) { bx = BALL_R; vx = Math.abs(vx); }
            if (bx > W - BALL_R) { bx = W - BALL_R; vx = -Math.abs(vx); }
            if (by < 0) by = 0;
            if (by > H) by = H;
            // ease toward the last authoritative snapshot instead of snapping to it
            float k = dt > 0f ? Math.min(1f, dt * 12f) : 0f;
            bx += (targetBx - bx) * k;
            by += (targetBy - by) * k;
        }
        float spG = PADDLE_SPEED * (freezeG > 0 ? 0.42f : 1f);
        float gHalf = paddleW(false) / 2f;
        float hHalf = paddleW(true) / 2f;
        targetG = clamp(targetG, gHalf, W - gHalf);
        pg = clamp(pg, gHalf, W - gHalf);
        ph = clamp(ph, hHalf, W - hHalf);
        pg = approach(pg, targetG, spG * dt);
        ph = approach(ph, targetH, PADDLE_SPEED * dt);
        if (goalFlash > 0) goalFlash = Math.max(0, goalFlash - dt * 1.6f);
        if (hot > 0) hot = Math.max(0, hot - dt);
    }

    private void substep(float dt) {
        float m = ballSlowMul();
        bx += vx * m * dt;
        by += vy * m * dt;

        if (bx - BALL_R < 0) { bx = BALL_R; vx = Math.abs(vx); evWall = true; }
        if (bx + BALL_R > W) { bx = W - BALL_R; vx = -Math.abs(vx); evWall = true; }

        // overdrive bumper in the middle of the arena
        if (overdrive()) {
            float dx = bx - W / 2f, dy = by - H / 2f;
            float d = (float) Math.hypot(dx, dy);
            if (d < BUMPER_R + BALL_R && d > 1e-3f) {
                float nx = dx / d, ny = dy / d;
                bx = W / 2f + nx * (BUMPER_R + BALL_R);
                by = H / 2f + ny * (BUMPER_R + BALL_R);
                float dot = vx * nx + vy * ny;
                if (dot < 0) { vx -= 2f * dot * nx; vy -= 2f * dot * ny; }
                normalize(speed);
                evBumper = true;
            }
        }

        // shields sit in front of each goal and reflect the ball (the ball can go around them)
        if (wallH > 0 && vy > 0 && by + BALL_R >= WALL_Y_HOST - WALL_H / 2
                && by - BALL_R <= WALL_Y_HOST + WALL_H / 2
                && Math.abs(bx - wallHx) <= WALL_W / 2 + BALL_R) {
            by = WALL_Y_HOST - WALL_H / 2 - BALL_R;
            vy = -Math.abs(vy);
            evShield = true;
            evShieldOwner = 1;
        } else if (wallG > 0 && vy < 0 && by - BALL_R <= WALL_Y_GUEST + WALL_H / 2
                && by + BALL_R >= WALL_Y_GUEST - WALL_H / 2
                && Math.abs(bx - wallGx) <= WALL_W / 2 + BALL_R) {
            by = WALL_Y_GUEST + WALL_H / 2 + BALL_R;
            vy = Math.abs(vy);
            evShield = true;
            evShieldOwner = 2;
        }

        float hw = paddleW(true), gw = paddleW(false);

        if (vy > 0
                && by + BALL_R >= HOST_Y - PADDLE_H / 2
                && by - BALL_R <= HOST_Y + PADDLE_H / 2
                && Math.abs(bx - ph) <= hw / 2 + BALL_R) {
            bounce(true, hw);
        } else if (vy < 0
                && by - BALL_R <= GUEST_Y + PADDLE_H / 2
                && by + BALL_R >= GUEST_Y - PADDLE_H / 2
                && Math.abs(bx - pg) <= gw / 2 + BALL_R) {
            bounce(false, gw);
        }

        if (pwType != PW_NONE && lastHitter != 0 && dist(bx, by, pwX, pwY) < 5f + BALL_R) {
            applyPower();
        }

        if (by - BALL_R > H) {
            scorePoint(2);
        } else if (by + BALL_R < 0) {
            scorePoint(1);
        }
    }

    private void bounce(boolean host, float pw) {
        float pv = host ? pvh : pvg;
        float px = host ? ph : pg;
        by = host ? HOST_Y - PADDLE_H / 2 - BALL_R : GUEST_Y + PADDLE_H / 2 + BALL_R;

        float ch = host ? chargeH : chargeG;
        boolean smash = ch >= SMASH_MIN;

        float off = clamp((bx - px) / (pw / 2f), -1f, 1f);
        float sp;
        if (smash) {
            sp = Math.min(speed * SMASH_BOOST, SMASH_MAX);
            hot = HOT_TIME;
            evSmash = true;
            evSmashOwner = host ? 1 : 2;
            if (host) chargeH = 0; else chargeG = 0;
        } else {
            sp = Math.min(speed * 1.05f, MAX_SPEED);
        }
        speed = sp;
        float ang = off * (smash ? 0.75f : 0.95f);
        vx = (float) (Math.sin(ang) * sp) + pv * (smash ? 0.30f : 0.22f);
        vy = (host ? -1f : 1f) * (float) (Math.cos(ang) * sp);
        normalize(sp);
        // keep the rally from going nearly horizontal
        float maxVx = sp * 0.88f;
        if (Math.abs(vx) > maxVx) {
            vx = Math.signum(vx) * maxVx;
            vy = Math.signum(vy) * (float) Math.sqrt(Math.max(0, sp * sp - vx * vx));
        }
        lastHitter = host ? 1 : 2;
        rally++;
        if (rally > maxRally) maxRally = rally;
        if (rally == OVERDRIVE_RALLY) evOverdrive = true;
        evPaddle = true;
        evPaddleOwner = lastHitter;
    }

    private void spawnPower() {
        float r = (float) Math.random();
        pwType = r < 0.28f ? PW_WIDE : (r < 0.56f ? PW_FREEZE : (r < 0.80f ? PW_WALL : PW_SLOW));
        pwX = 16 + (float) Math.random() * 68;
        pwY = 34 + (float) Math.random() * 92;
        pwLife = 7f;
    }

    private void applyPower() {
        int who = lastHitter;
        if (who == 1) {
            if (pwType == PW_WIDE) wideH = WIDE_TIME;
            else if (pwType == PW_FREEZE) freezeG = FREEZE_TIME;
            else if (pwType == PW_WALL) { wallH = WALL_TIME; wallHx = clamp(ph, WALL_W / 2, W - WALL_W / 2); }
            else if (pwType == PW_SLOW) slow = SLOW_TIME;
        } else if (who == 2) {
            if (pwType == PW_WIDE) wideG = WIDE_TIME;
            else if (pwType == PW_FREEZE) freezeH = FREEZE_TIME;
            else if (pwType == PW_WALL) { wallG = WALL_TIME; wallGx = clamp(pg, WALL_W / 2, W - WALL_W / 2); }
            else if (pwType == PW_SLOW) slow = SLOW_TIME;
        }
        evPower = true;
        pwType = PW_NONE;
        pwCooldown = 6f;
    }

    private void scorePoint(int scorer) {
        if (scorer == 1) sh++; else sg++;
        evScore = true;
        evScorer = scorer;
        ballAlive = false;
        serveTimer = 1.4f;
        serveDir = scorer == 1 ? -1 : 1;  // serve toward the player who conceded
        bx = W / 2; by = H / 2; vx = 0; vy = 0;
        speed = BASE_SPEED;
        lastHitter = 0;
        pwType = PW_NONE;
        pwCooldown = 4f;
        slow = 0;
        hot = 0;
        rally = 0;
        goalFlash = 1f;
        goalFlashSide = scorer == 1 ? 2 : 1;
        if (sh >= WIN_SCORE) { winner = 1; evWin = true; seriesH++; }
        else if (sg >= WIN_SCORE) { winner = 2; evWin = true; seriesG++; }
    }

    private void normalize(float sp) {
        float m = (float) Math.hypot(vx, vy);
        if (m < 1e-4f) { vx = 0; vy = -sp; return; }
        vx = vx / m * sp;
        vy = vy / m * sp;
    }

    public static float approach(float cur, float target, float maxDelta) {
        float d = target - cur;
        if (Math.abs(d) <= maxDelta) return target;
        return cur + Math.signum(d) * maxDelta;
    }

    public static float clamp(float v, float lo, float hi) {
        if (Float.isNaN(v)) return (lo + hi) * 0.5f;
        return v < lo ? lo : (v > hi ? hi : v);
    }

    public static float dist(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2, dy = y1 - y2;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}
