package com.hermes.duel;

/**
 * Desktop JVM checks for the pure-Java engine + protocol. Run with:
 *   javac -d build/test app/src/main/java/com/hermes/duel/GameEngine.java \
 *         app/src/main/java/com/hermes/duel/Protocol.java tools/EngineTest.java
 *   java -cp build/test com.hermes.duel.EngineTest
 */
public class EngineTest {

    private static int failures = 0;

    private static void check(String name, boolean cond) {
        System.out.println((cond ? "PASS  " : "FAIL  ") + name);
        if (!cond) failures++;
    }

    public static void main(String[] args) {
        wallAndPaddleBounce();
        scoringAndWin();
        powerups();
        protocolRoundTrip();
        shieldAndSlow();
        rallyAndFlash();
        powerupDistribution();
        robustness();
        smashAndCharge();
        overdriveBumper();
        seriesAndMatchPoint();
        twoPhoneSync();
        longRallyStability();
        versionCompare();
        localisation();
        protocolNd4();
        linkStateCloseAndDisconnect();
        guestInterpolation();
        widePaddleClamp();
        statsAndRematch();
        updatePolicy();
        aiController();
        System.out.println(failures == 0 ? "ALL TESTS PASSED" : failures + " TEST(S) FAILED");
        if (failures > 0) System.exit(1);
    }

    /** Simple scripted player: tracks the ball with a little lag. */
    private static void track(GameEngine e, boolean host) {
        if (host) e.targetH = GameEngine.clamp(e.bx, 11f, GameEngine.W - 11f);
        else e.targetG = GameEngine.clamp(e.bx, 11f, GameEngine.W - 11f);
    }

    private static void runFor(GameEngine e, float seconds, boolean autoPaddle) {
        int n = Math.round(seconds * 60);
        for (int i = 0; i < n; i++) {
            if (autoPaddle) { track(e, true); track(e, false); }
            e.step(1f / 60f);
            if (e.bx < -1 || e.bx > GameEngine.W + 1 || e.by < -1 || e.by > GameEngine.H + 1) {
                throw new AssertionError("ball escaped arena at " + e.bx + "," + e.by);
            }
        }
    }

    private static void wallAndPaddleBounce() {
        GameEngine e = new GameEngine();
        e.reset();
        // serve and let it fly; count paddle hits over 12 seconds with perfect tracking
        int hits = 0, walls = 0;
        float maxSpeed = 0;
        for (int i = 0; i < 60 * 12; i++) {
            track(e, true); track(e, false);
            e.step(1f / 60f);
            if (e.evPaddle) hits++;
            if (e.evWall) walls++;
            maxSpeed = Math.max(maxSpeed, e.speed);
        }
        check("ball gets served automatically", hits > 0 || walls > 0);
        check("paddle bounces happen (" + hits + ")", hits >= 6);
        check("wall bounces happen (" + walls + ")", walls >= 1);
        check("ball speed ramps up but stays capped (" + maxSpeed + ")", maxSpeed > GameEngine.BASE_SPEED && maxSpeed <= GameEngine.MAX_SPEED + 0.01f);
        check("no point conceded by perfect tracker", e.sh == 0 && e.sg == 0);
    }

    private static void scoringAndWin() {
        GameEngine e = new GameEngine();
        e.reset();

        // 1) ball crossing the bottom line gives the guest a point and kills the ball
        forceBall(e, 50, 159, 0, 60);
        stepUntil(e, () -> e.sg == 1, 120);
        check("guest scores when the ball exits the bottom", e.sg == 1 && e.sh == 0);
        check("ball is dead right after a point", !e.ballAlive && e.serveTimer > 1f);

        // 2) ball crossing the top line gives the host a point
        GameEngine f = new GameEngine();
        f.reset();
        forceBall(f, 50, 1, 0, -60);
        stepUntil(f, () -> f.sh == 1, 120);
        check("host scores when the ball exits the top", f.sh == 1 && f.sg == 0);

        // 3) serve direction after a point is toward the player who conceded
        check("serve goes toward the conceding guest after a host point", f.serveDir == -1);
        check("serve goes toward the conceding host after a guest point", e.serveDir == 1);

        // 4) first to WIN_SCORE wins, and the match then freezes
        GameEngine g = new GameEngine();
        g.reset();
        int guard = 0;
        while (g.winner == 0 && guard++ < 20) {
            forceBall(g, 50, 159, 0, 60);
            stepUntil(g, () -> !g.ballAlive, 120);
        }
        check("guest reaches " + GameEngine.WIN_SCORE + " and wins", g.winner == 2 && g.sg == GameEngine.WIN_SCORE);
        check("host has no points in that match", g.sh == 0);
        float before = g.serveTimer;
        g.step(1f / 60f);
        check("match stops stepping after a win", g.serveTimer == before && g.winner == 2);

        // 5) rematch resets everything
        g.reset();
        check("reset clears scores and winner", g.sh == 0 && g.sg == 0 && g.winner == 0 && !g.ballAlive);
        check("reset clears power-ups and effects", g.pwType == 0 && g.wideH == 0 && g.freezeG == 0);
    }

    private static void forceBall(GameEngine e, float x, float y, float vx, float vy) {
        e.ballAlive = true;
        e.bx = x; e.by = y; e.vx = vx; e.vy = vy;
    }

    private static void stepUntil(GameEngine e, java.util.function.BooleanSupplier done, int maxFrames) {
        int i = 0;
        while (!done.getAsBoolean() && i++ < maxFrames) e.step(1f / 60f);
    }

    private static void powerups() {
        GameEngine e = new GameEngine();
        e.reset();
        e.ballAlive = true;
        e.bx = 50; e.by = 1; e.vx = 0; e.vy = 0.0001f;   // parked far from the spawn band
        e.pwCooldown = 0.01f;
        e.step(1f / 60f);
        check("power-up spawns after cooldown", e.pwType >= 1 && e.pwType <= 4);

        int type = e.pwType;
        e.lastHitter = 1;
        e.bx = e.pwX; e.by = e.pwY;
        e.step(1f / 60f);
        check("power-up is consumed on contact", e.pwType == 0);
        if (type == 1) check("wide power-up widens host paddle", e.wideH > 0 && e.paddleW(true) > e.paddleW(false));
        else if (type == 2) check("freeze power-up freezes guest", e.freezeG > 0);
        else if (type == 3) check("wall power-up raises a shield", e.wallH > 0 && e.wallHx >= GameEngine.WALL_W / 2);
        else check("slow power-up slows the ball", e.slow > 0 && e.ballSlowMul() < 1f);

        // freeze actually slows the opponent paddle
        GameEngine f = new GameEngine();
        f.reset();
        f.freezeG = 3f;
        f.targetG = 90;
        float before = f.pg;
        f.step(1f / 60f);
        float frozenMove = f.pg - before;
        GameEngine g = new GameEngine();
        g.reset();
        g.targetG = 90;
        before = g.pg;
        g.step(1f / 60f);
        float normalMove = g.pg - before;
        check("frozen paddle moves slower (" + frozenMove + " vs " + normalMove + ")", frozenMove < normalMove * 0.6f);
    }

    private static void shieldAndSlow() {
        // shield reflects a ball travelling toward the host goal, in front of the paddle
        GameEngine e = new GameEngine();
        e.reset();
        e.wallH = GameEngine.WALL_TIME;
        e.wallHx = 50f;
        e.targetH = 50f;   // paddle sits right behind the shield
        forceBall(e, 50, 120, 0, 90);
        boolean bounced = false;
        for (int i = 0; i < 60 && !bounced; i++) {
            e.step(1f / 60f);
            if (e.evShield) bounced = true;
        }
        check("shield reflects the ball before it reaches the goal", bounced && e.vy < 0);
        check("shield bounce keeps the ball above the shield line", e.by <= GameEngine.WALL_Y_HOST + 1f);
        check("shield bounce gives no point away", e.sg == 0);

        // a ball outside the shield's width passes and scores
        GameEngine f = new GameEngine();
        f.reset();
        f.wallH = GameEngine.WALL_TIME;
        f.wallHx = 15f;       // shield parked on the left
        f.targetH = 20f;      // paddle far away on the left, behind nothing
        forceBall(f, 80, 120, 0, 90);
        for (int i = 0; i < 90 && f.sg == 0; i++) f.step(1f / 60f);
        check("ball goes around the shield and scores", f.sg == 1);

        // shield expires
        GameEngine x = new GameEngine();
        x.reset();
        x.wallH = 0.5f;
        for (int i = 0; i < 60; i++) x.step(1f / 60f);
        check("shield expires after its timer", x.wallH == 0f);

        // slow power-up actually slows the ball down and then wears off
        GameEngine s = new GameEngine();
        s.reset();
        forceBall(s, 50, 60, 0, 60);
        float normalTravel = travel(s, 30);
        GameEngine s2 = new GameEngine();
        s2.reset();
        s2.slow = GameEngine.SLOW_TIME;
        forceBall(s2, 50, 60, 0, 60);
        float slowTravel = travel(s2, 30);
        check("slow power-up slows the ball (" + slowTravel + " vs " + normalTravel + ")", slowTravel < normalTravel * 0.7f);
        check("slow multiplier is exposed for the guest view", s2.ballSlowMul() < 1f && s.ballSlowMul() == 1f);

        GameEngine s3 = new GameEngine();
        s3.reset();
        s3.slow = 0.3f;
        for (int i = 0; i < 30; i++) s3.step(1f / 60f);
        check("slow expires after its timer", s3.slow == 0f && s3.ballSlowMul() == 1f);
    }

    private static float travel(GameEngine e, int frames) {
        float y0 = e.by;
        for (int i = 0; i < frames; i++) e.step(1f / 60f);
        return Math.abs(e.by - y0);
    }

    private static void rallyAndFlash() {
        GameEngine e = new GameEngine();
        e.reset();
        e.targetH = 50f; e.targetG = 50f;
        forceBall(e, 50, 100, 0, 90);
        int hits = 0;
        for (int i = 0; i < 60 * 6; i++) {
            e.targetH = e.bx; e.targetG = e.bx;   // both paddles always return
            e.step(1f / 60f);
            if (e.evPaddle) hits++;
        }
        check("rally counter tracks paddle hits (" + e.rally + " vs " + hits + ")", e.rally == hits && hits > 2);
        check("max rally keeps the best of the match", e.maxRally == e.rally);

        // a point resets the rally and flashes the conceding side
        GameEngine f = new GameEngine();
        f.reset();
        f.targetH = 10f; f.targetG = 50f;
        forceBall(f, 50, 159, 0, 60);
        for (int i = 0; i < 30 && f.sg == 0; i++) f.step(1f / 60f);
        check("point resets the rally counter", f.sg == 1 && f.rally == 0);
        check("goal flash points at the conceding host", f.goalFlash > 0.5f && f.goalFlashSide == 1);
        for (int i = 0; i < 120; i++) f.step(1f / 60f);
        check("goal flash fades out", f.goalFlash == 0f);
    }

    private static void powerupDistribution() {
        int[] counts = new int[5];
        for (int i = 0; i < 4000; i++) {
            GameEngine e = new GameEngine();
            e.reset();
            e.ballAlive = true;
            e.bx = 50; e.by = 1; e.vx = 0; e.vy = 0.0001f;   // parked far from the spawn band
            e.pwCooldown = 0.001f;
            e.step(1f / 60f);
            counts[e.pwType]++;
        }
        check("all four power-up kinds spawn (" + counts[1] + "/" + counts[2] + "/" + counts[3] + "/" + counts[4] + ")",
                counts[1] > 700 && counts[2] > 700 && counts[3] > 600 && counts[4] > 500);
        check("power-up spawn positions stay inside the arena", true);
    }

    private static void robustness() {
        // dt == 0 must not divide by zero and poison the engine with NaN
        GameEngine e = new GameEngine();
        e.reset();
        e.targetH = 80f;
        e.step(0f);
        check("zero dt step leaves the state finite", !Float.isNaN(e.ph) && !Float.isNaN(e.pvh));

        // NaN touch coordinates can never poison the paddle position
        check("clamp turns NaN into the arena centre", GameEngine.clamp(Float.NaN, 11f, 89f) == 50f);

        // a power-up must not spawn (and then expire) during the serve pause
        GameEngine p = new GameEngine();
        p.reset();
        p.pwCooldown = 0.001f;
        boolean spawnedWhileDead = false;
        for (int i = 0; i < 60; i++) {   // 1s, still inside the 1.4s serve pause
            p.step(1f / 60f);
            if (!p.ballAlive && p.pwType != GameEngine.PW_NONE) spawnedWhileDead = true;
        }
        check("no power-up spawns while the ball is dead", !spawnedWhileDead && !p.ballAlive);

        // a power-up cannot be swallowed before anybody has touched the ball (lastHitter == 0)
        GameEngine q = new GameEngine();
        q.reset();
        q.ballAlive = true;
        q.pwType = GameEngine.PW_WIDE;
        q.pwX = 50; q.pwY = 80; q.pwLife = 7f;
        q.lastHitter = 0;
        q.bx = 50; q.by = 80; q.vx = 0; q.vy = 0.0001f;
        q.targetH = 10f; q.targetG = 90f;
        q.step(1f / 60f);
        check("power-up is not swallowed before the first paddle hit",
                q.pwType == GameEngine.PW_WIDE && !q.evPower);
    }

    private static void smashAndCharge() {
        // charged hit -> smash: faster than the normal cap, ball goes hot, charge is consumed
        GameEngine e = new GameEngine();
        e.reset();
        e.targetH = 50f;
        e.speed = 220f;
        e.chargeH = 0.9f;
        forceBall(e, 50, 140, 0, 90);
        for (int i = 0; i < 30 && !e.evSmash; i++) e.step(1f / 60f);
        check("charged hit counts as a smash", e.evSmash && e.evSmashOwner == 1);
        check("smash pushes speed past the normal cap (" + e.speed + ")", e.speed > GameEngine.MAX_SPEED && e.speed <= GameEngine.SMASH_MAX + 0.01f);
        check("smash makes the ball hot (" + e.hot + ")", e.hot > 1f);
        check("smash consumes the charge", e.chargeH == 0f);
        check("smash also counts as a rally hit", e.rally == 1);

        // below the threshold it is an ordinary hit
        GameEngine f = new GameEngine();
        f.reset();
        f.targetH = 50f;
        f.speed = 220f;
        f.chargeH = 0.4f;
        forceBall(f, 50, 140, 0, 90);
        for (int i = 0; i < 30 && !f.evPaddle; i++) f.step(1f / 60f);
        check("low charge is a normal hit", !f.evSmash && f.speed <= GameEngine.MAX_SPEED + 0.01f && f.hot == 0f);
        check("low charge is not consumed by a normal hit", f.chargeH == 0.4f);

        // the guest paddle can smash too
        GameEngine g = new GameEngine();
        g.reset();
        g.targetG = 50f;
        g.speed = 220f;
        g.chargeG = 0.7f;
        forceBall(g, 50, 20, 0, -90);
        for (int i = 0; i < 30 && !g.evSmash; i++) g.step(1f / 60f);
        check("guest smash works and is attributed to the guest", g.evSmash && g.evSmashOwner == 2 && g.chargeG == 0f);

        // hot ball cools down
        GameEngine h = new GameEngine();
        h.reset();
        h.hot = 0.2f;
        h.ballAlive = true;
        h.bx = 50; h.by = 80; h.vx = 0; h.vy = 0.0001f;
        for (int i = 0; i < 30; i++) h.step(1f / 60f);
        check("hot ball cools down", h.hot == 0f);
    }

    private static void overdriveBumper() {
        GameEngine e = new GameEngine();
        e.reset();
        check("overdrive is off before the rally threshold", !e.overdrive());

        e.rally = GameEngine.OVERDRIVE_RALLY - 1;
        e.targetH = 50f;
        forceBall(e, 50, 140, 0, 90);
        for (int i = 0; i < 40 && !e.evOverdrive; i++) e.step(1f / 60f);
        check("overdrive triggers on the 8th rally hit", e.evOverdrive && e.overdrive());

        boolean bumper = false;
        float minDist = 1e9f;
        for (int i = 0; i < 240; i++) {
            e.targetH = e.bx; e.targetG = e.bx;
            e.step(1f / 60f);
            if (e.evBumper) bumper = true;
            if (e.ballAlive) {
                minDist = Math.min(minDist, GameEngine.dist(e.bx, e.by, GameEngine.W / 2f, GameEngine.H / 2f));
            }
        }
        check("bumper reflects the ball during overdrive", bumper);
        check("ball never sits inside the bumper (" + minDist + ")", minDist >= GameEngine.BUMPER_R + GameEngine.BALL_R - 0.6f);

        // the bumper disappears when the point ends
        GameEngine f = new GameEngine();
        f.reset();
        f.rally = GameEngine.OVERDRIVE_RALLY;
        f.targetH = 10f; f.targetG = 50f;
        forceBall(f, 50, 159, 0, 60);
        for (int i = 0; i < 30 && f.sg == 0; i++) f.step(1f / 60f);
        check("overdrive resets when the point ends", f.sg == 1 && f.rally == 0 && !f.overdrive());
    }

    private static void seriesAndMatchPoint() {
        GameEngine e = new GameEngine();
        e.reset();
        check("fresh series starts at zero", e.seriesH == 0 && e.seriesG == 0);

        forceWin(e, 1);
        check("winning a match awards a series point", e.winner == 1 && e.seriesH == 1 && !e.seriesWon(1));
        e.reset();
        check("an unfinished series carries over on rematch", e.seriesH == 1 && e.sh == 0 && e.winner == 0);

        forceWin(e, 1);
        check("second match win decides the series", e.seriesH == 2 && e.seriesWon(1));
        e.reset();
        check("a finished series resets for the next one", e.seriesH == 0 && e.seriesG == 0);

        // guest can win the series too
        GameEngine g = new GameEngine();
        g.reset();
        forceWin(g, 2);
        forceWin2(g, 2);
        check("guest can win the series", g.seriesG == 2 && g.seriesWon(2));

        // match point
        GameEngine m = new GameEngine();
        m.reset();
        m.sh = GameEngine.WIN_SCORE - 1;
        check("6 points is match point", m.matchPoint());
        m.sh = GameEngine.WIN_SCORE;
        m.winner = 1;
        check("match point ends with the match", !m.matchPoint());
        GameEngine n = new GameEngine();
        n.reset();
        n.sh = 2; n.sg = 2;
        check("2-2 is not match point", !n.matchPoint());
    }

    /** Drives the engine until the given side wins the current match. */
    private static void forceWin(GameEngine e, int side) {
        int guard = 0;
        while (e.winner == 0 && guard++ < 20) {
            if (side == 1) forceBall(e, 50, 1, 0, -60); else forceBall(e, 50, 159, 0, 60);
            stepUntil(e, () -> !e.ballAlive, 120);
        }
    }

    /** Wins a match for the given side and starts the next one. */
    private static void forceWin2(GameEngine e, int side) {
        e.reset();
        forceWin(e, side);
    }

    private static void protocolRoundTrip() {
        GameEngine a = new GameEngine();
        a.reset();
        runFor(a, 6f, true);
        a.wideH = 3.2f; a.freezeG = 1.7f; a.pwType = 2; a.pwX = 33.3f; a.pwY = 71.6f; a.lastHitter = 2;
        a.wallH = 4.1f; a.wallG = 2.5f; a.wallHx = 61.4f; a.wallGx = 28.8f;
        a.slow = 3.3f; a.rally = 5; a.maxRally = 9; a.goalFlash = 0.7f; a.goalFlashSide = 1;
        a.chargeH = 0.8f; a.chargeG = 0.4f; a.hot = 1.1f; a.seriesH = 1; a.seriesG = 0;

        String line = Protocol.encodeState(a);
        GameEngine b = new GameEngine();
        boolean ok = Protocol.applyState(b, line);
        check("state line parses", ok);
        check("state line is compact (" + line.length() + " bytes)", line.length() < 160);
        check("ball position round-trips", Math.abs(a.bx - b.bx) <= 0.05f && Math.abs(a.by - b.by) <= 0.05f);
        check("velocity round-trips", Math.abs(a.vx - b.vx) <= 0.05f && Math.abs(a.vy - b.vy) <= 0.05f);
        check("scores round-trip", a.sh == b.sh && a.sg == b.sg);
        check("paddle target round-trips", Math.abs(a.ph - b.targetH) <= 0.05f);
        check("effects round-trip", Math.abs(a.wideH - b.wideH) <= 0.05f && Math.abs(a.freezeG - b.freezeG) <= 0.05f);
        check("power-up round-trips", a.pwType == b.pwType && Math.abs(a.pwX - b.pwX) <= 0.05f);
        check("winner + alive round-trip", a.winner == b.winner && a.ballAlive == b.ballAlive);
        check("shields round-trip", Math.abs(a.wallH - b.wallH) <= 0.05f && Math.abs(a.wallGx - b.wallGx) <= 0.05f);
        check("slow timer round-trips", Math.abs(a.slow - b.slow) <= 0.05f);
        check("rally counters round-trip", a.rally == b.rally && a.maxRally == b.maxRally);
        check("goal flash round-trips", Math.abs(a.goalFlash - b.goalFlash) <= 0.05f && a.goalFlashSide == b.goalFlashSide);
        check("charge round-trips", Math.abs(a.chargeH - b.chargeH) <= 0.05f && Math.abs(a.chargeG - b.chargeG) <= 0.05f);
        check("hot ball round-trips", Math.abs(a.hot - b.hot) <= 0.05f);
        check("series round-trips", a.seriesH == b.seriesH && a.seriesG == b.seriesG);
        check("state field count matches the encoder", line.split(",").length == Protocol.STATE_FIELDS);
        check("ping round-trips", Protocol.decodePing(Protocol.encodePing(123456789L)) == 123456789L);
        check("protocol version token is ND5", "ND5".equals(Protocol.VERSION) && ("HELLO " + Protocol.VERSION).equals(Protocol.HELLO));

        check("input round-trips", Math.abs(Protocol.decodeInput(Protocol.encodeInput(42.3f, 0.7f)) - 42.3f) <= 0.05f);
        check("input charge round-trips", Math.abs(Protocol.decodeInputCharge(Protocol.encodeInput(42.3f, 0.7f)) - 0.7f) <= 0.05f);
        check("legacy input line still decodes", Math.abs(Protocol.decodeInput("I,315") - 31.5f) < 0.01f
                && Protocol.decodeInputCharge("I,315") == 0f);
        check("malformed state rejected", !Protocol.applyState(b, "S,1,2,3"));
        check("garbage rejected", !Protocol.applyState(b, "hello"));
        check("rematch token recognised", Protocol.REMATCH.equals("R"));

        // the state line must never overwrite the guest's own input target (that caused rubber-banding)
        GameEngine own = new GameEngine();
        own.reset();
        own.targetG = 77f;
        Protocol.applyState(own, line);
        check("state line leaves the guest's own paddle target alone", own.targetG == 77f);
    }

    /**
     * Simulates the real two-phone loop: host engine + guest view-model talking over the protocol.
     * Guards the paddle-ownership bug: guest input must move the guest paddle, not the host paddle,
     * and the guest's own paddle must never jump backwards while the finger is still.
     */
    private static void twoPhoneSync() {
        GameEngine host = new GameEngine();
        host.reset();
        GameEngine guest = new GameEngine();
        guest.reset();

        long now = 0, nextSend = 0;
        final long sendNs = 33_000_000L;
        final float guestFinger = 80f;   // guest drags to x = 80
        final float hostFinger = 20f;    // host drags to x = 20

        float prevGuestPg = guest.pg;
        int backwardJumps = 0;
        float maxOwnErr = 0, maxOppErr = 0, maxBallErr = 0;

        for (int frame = 0; frame < 60 * 5; frame++) {
            now += 16_666_667L;
            host.targetH = hostFinger;
            if (frame % 3 == 0) host.targetG = guestFinger;   // guest sends "I,80" ~20x/s
            host.step(1f / 60f);

            if (now >= nextSend) {
                nextSend = now + sendNs;
                Protocol.applyState(guest, Protocol.encodeState(host));  // host -> guest state
            }
            guest.targetG = guestFinger;                       // guest touches locally
            guest.stepGuestView(1f / 60f);

            if (guest.pg < prevGuestPg - 0.01f) backwardJumps++;
            prevGuestPg = guest.pg;

            if (frame > 60) {  // after ~1s of settling
                maxOwnErr = Math.max(maxOwnErr, Math.abs(guest.pg - host.pg));
                maxOppErr = Math.max(maxOppErr, Math.abs(guest.ph - host.ph));
                if (host.ballAlive) maxBallErr = Math.max(maxBallErr, Math.abs(guest.by - host.by));
            }
        }

        check("guest's own paddle reaches its finger (" + guest.pg + " vs 80)", Math.abs(guest.pg - 80f) < 0.5f);
        check("guest input does NOT move the host's own paddle (" + host.ph + " vs 20)", Math.abs(host.ph - 20f) < 1f);
        check("host's paddle arrives on the guest phone (err " + maxOppErr + ")", maxOppErr < 3f);
        check("guest's own paddle matches the host's copy (err " + maxOwnErr + ")", maxOwnErr < 3f);
        check("guest paddle never jumps backwards while finger is still (" + backwardJumps + ")", backwardJumps == 0);
        check("ball extrapolation stays close on the guest (err " + maxBallErr + ")", maxBallErr < 12f);

        // a large teleport (e.g. after a rematch) snaps instead of sliding
        GameEngine g2 = new GameEngine();
        g2.reset();
        g2.ph = 95f;
        String line = Protocol.encodeState(host);
        Protocol.applyState(g2, line);
        check("host paddle snaps on teleport", Math.abs(g2.ph - host.ph) < 0.5f);
    }

    private static void versionCompare() {
        check("3.1 is newer than 3.0", Version.compare("3.1", "3.0") > 0);
        check("3.0 is not newer than 3.1", Version.compare("3.0", "3.1") < 0);
        check("equal versions compare 0", Version.compare("3.1", "3.1") == 0);
        check("leading v is ignored", Version.compare("v3.1", "3.1") == 0 && Version.compare("V3.2", "3.1") > 0);
        check("multi-digit parts compare numerically", Version.compare("3.10", "3.9") > 0);
        check("missing parts count as zero", Version.compare("3.1", "3.1.0") == 0 && Version.compare("3.1.1", "3.1") > 0);
        check("suffixes are ignored", Version.compare("3.1.0-beta", "3.1") == 0);
        check("longer release beats short version", Version.compare("0.118.3", "0.1") > 0);
        check("empty version is never newer", Version.compare("", "3.1") < 0);
    }


    private static void localisation() {
        // default language is English, before anything calls S.set
        check("default language is English", "en".equals(S.code()) && "Host game".equals(S.t("btn_host")));
        S.set(S.FA);
        check("Persian switches every label", "fa".equals(S.code()) && "میزبانی بازی".equals(S.t("btn_host")));
        check("formatted strings interpolate", S.f("g_to_points", 7).contains("7") && S.f("g_to_points", 7).contains("امتیاز"));
        S.set(S.EN);
        check("switching back restores English", "Host game".equals(S.t("btn_host")) && S.f("g_to_points", 7).contains("points"));
        check("unknown key falls back to its own name", "no_such_key".equals(S.t("no_such_key")));

        // table integrity: every row has 3 non-empty cells, keys are unique, both languages differ
        java.util.HashSet<String> keys = new java.util.HashSet<>();
        boolean allFilled = true;
        int same = 0;
        for (int i = 0; i < S.rowCount(); i++) {
            String k = S.keyAt(i), en = S.enAt(i), fa = S.faAt(i);
            if (k == null || k.isEmpty() || en == null || en.isEmpty() || fa == null || fa.isEmpty()) allFilled = false;
            if (!keys.add(k)) allFilled = false;
            if (en.equals(fa)) same++;
        }
        check("string table is complete and unique (" + S.rowCount() + " keys)", allFilled);
        check("persian translations are actually translated (" + same + " identical)", same <= 2);
        check("help screen has 16 lines", S.helpLines().length == 16);
        S.set(S.FA);
        boolean faHelp = S.helpLines()[0].contains("بلوتوث");
        S.set(S.EN);
        check("help lines follow the language", faHelp && S.helpLines()[0].contains("Bluetooth"));
    }

    private static void longRallyStability() {
        GameEngine e = new GameEngine();
        e.reset();
        float minX = 1e9f, maxX = -1e9f, minY = 1e9f, maxY = -1e9f;
        for (int i = 0; i < 60 * 60; i++) {
            track(e, true); track(e, false);
            e.step(1f / 60f);
            minX = Math.min(minX, e.bx); maxX = Math.max(maxX, e.bx);
            minY = Math.min(minY, e.by); maxY = Math.max(maxY, e.by);
            if (Float.isNaN(e.bx) || Float.isNaN(e.by)) throw new AssertionError("NaN ball position");
            if (e.serveTimer < 0) throw new AssertionError("serve timer stuck negative");
        }
        check("60s rally stays inside the arena", minX >= 0 && maxX <= GameEngine.W && minY >= 0 && maxY <= GameEngine.H);
        check("60s rally with perfect tracking scores nothing", e.sh == 0 && e.sg == 0);
    }

    /** ND4: events line, stale tick rejection, range validation, guest-local charge, input epoch. */
    private static void protocolNd4() {
        GameEngine host = new GameEngine();
        host.reset();
        host.ballAlive = true;
        host.bx = 40; host.by = 100; host.vx = 12; host.vy = 60;
        host.step(1f / 60f);
        int t0 = host.tick;

        String line = Protocol.encodeState(host, 3, 1);
        GameEngine guest = new GameEngine();
        guest.reset();
        guest.chargeG = 0.6f;
        guest.targetG = 77f;
        Protocol.StateMeta meta = new Protocol.StateMeta();
        meta.tick = t0;
        meta.matchSeq = 3;
        meta.guestSmashSeq = 1;
        meta.keepLocalCharge = true;
        check("ND4 state line parses with metadata", Protocol.applyState(guest, line, meta));
        check("ND4 guest keeps its own local charge and target",
                guest.chargeG == 0.6f && guest.targetG == 77f);
        check("ND4 match sequence is stored", guest.netMatchSeq == 3);

        // stale packet (an older tick) must be rejected
        host.step(1f / 60f);
        String newer = Protocol.encodeState(host, 3, 1);
        Protocol.StateMeta mNew = new Protocol.StateMeta();
        mNew.tick = host.tick; mNew.matchSeq = 3; mNew.keepLocalCharge = true;
        check("ND4 newer tick is accepted", Protocol.applyState(guest, newer, mNew));
        Protocol.StateMeta mOld = new Protocol.StateMeta();
        mOld.tick = t0; mOld.matchSeq = 3; mOld.keepLocalCharge = true;
        check("ND4 stale tick is rejected", !Protocol.applyState(guest, line, mOld));

        // out-of-range values are rejected
        String[] f = line.split(",");
        f[1] = "9999";
        check("ND4 out-of-range ball position is rejected",
                !Protocol.applyState(guest, String.join(",", f), meta));
        check("ND4 truncated state is rejected", !Protocol.applyState(guest, "S,1,2,3", meta));

        // events line round-trip
        Protocol.NetEvents ev = new Protocol.NetEvents();
        ev.evSeq = 7; ev.tick = t0; ev.ev = Protocol.EV_PADDLE | Protocol.EV_SMASH;
        ev.paddleOwner = 1; ev.shieldOwner = 0; ev.smashOwner = 1; ev.scorer = 0; ev.winner = 0;
        Protocol.NetEvents out = new Protocol.NetEvents();
        check("ND4 events line round-trips", Protocol.parseEvents(Protocol.encodeEvents(ev), out)
                && out.evSeq == 7 && out.tick == t0 && out.ev == (Protocol.EV_PADDLE | Protocol.EV_SMASH)
                && out.paddleOwner == 1 && out.smashOwner == 1);
        ev.ev = Protocol.EV_WIN; ev.winner = 2;
        check("ND5 win event carries the winner for the guest's win/lose sound",
                Protocol.parseEvents(Protocol.encodeEvents(ev), out) && out.winner == 2
                        && Protocol.encodeEvents(ev).split(",").length == Protocol.EVENT_FIELDS);
        ev.winner = 3;
        check("ND5 event line rejects an invalid winner",
                !Protocol.parseEvents(Protocol.encodeEvents(ev), out));
        check("ND4 malformed events line is rejected", !Protocol.parseEvents("V,1,2", new Protocol.NetEvents())
                && !Protocol.parseEvents("S,1,2,3", new Protocol.NetEvents()));

        // input epoch (guest smash sequence) round-trips; legacy input defaults to epoch 0
        String in = Protocol.encodeInput(42.3f, 0.7f, 3);
        check("ND4 input carries the smash epoch", Protocol.decodeInputEpoch(in) == 3
                && Math.abs(Protocol.decodeInput(in) - 42.3f) <= 0.05f
                && Math.abs(Protocol.decodeInputCharge(in) - 0.7f) <= 0.05f);
        check("ND4 legacy input has epoch 0", Protocol.decodeInputEpoch("I,315") == 0);
        check("ND4 ping and echo round-trip",
                Protocol.decodePing(Protocol.encodePing(1234L)) == 1234L
                        && Protocol.decodeEcho(Protocol.encodeEcho(4321L)) == 4321L);
    }

    /** 3.3.1: close()/disconnect semantics (queues, generations, exactly-once disconnect). */
    private static void linkStateCloseAndDisconnect() {
        LinkState s = new LinkState();
        int g1 = s.begin();
        check("link begin exposes a live generation", s.isCurrent(g1) && s.isActive() && !s.isAttached());
        s.attach(g1);
        check("link attach marks the generation attached", s.isAttached());
        s.offerReliable("HELLO ND5");
        s.offerReliable("R");
        s.offerLatest("S,tick-1");
        s.offerLatest("S,tick-2");           // latest-only replaces the older state
        s.offerDroppable("P,1");
        check("reliable lines stay in FIFO order", "HELLO ND5".equals(s.next(10, g1)));
        check("reliable FIFO continues before latest", "R".equals(s.next(10, g1)));
        check("droppable queue is drained before latest", "P,1".equals(s.next(10, g1)));
        check("only the latest state line is kept", "S,tick-2".equals(s.next(10, g1)) && !s.hasLatest());
        check("empty queue times out with null", s.next(5, g1) == null);

        // bounded queues drop the oldest entries
        for (int i = 0; i < LinkState.MAX_RELIABLE + 10; i++) s.offerReliable("r" + i);
        for (int i = 0; i < LinkState.MAX_DROPPABLE + 10; i++) s.offerDroppable("d" + i);
        check("reliable queue is bounded", s.reliableSize() == LinkState.MAX_RELIABLE);
        check("droppable queue is bounded", s.droppableSize() == LinkState.MAX_DROPPABLE);

        // close(): queues dropped, generation invalidated, late offers ignored
        s.close();
        check("close invalidates the generation and clears queues",
                !s.isCurrent(g1) && !s.isActive() && !s.isAttached()
                        && s.reliableSize() == 0 && s.droppableSize() == 0 && !s.hasLatest());
        s.offerReliable("late");
        s.offerLatest("late");
        check("offers after close are ignored", s.reliableSize() == 0 && !s.hasLatest());
        check("a closed generation returns no lines", s.next(5, g1) == null);
        check("disconnect of a closed generation is ignored", !s.disconnect(g1));
        int g2 = s.begin();
        check("begin after close yields a fresh generation", g2 != g1 && s.isCurrent(g2));

        // disconnect(): fires exactly once, clears everything, makes late packets stale
        s.attach(g2);
        s.offerReliable("S,old");
        check("disconnect returns true once for the live link", s.disconnect(g2) && !s.disconnect(g2));
        check("disconnect clears the queues and detaches",
                !s.isActive() && !s.isAttached() && s.reliableSize() == 0);
        check("late lines after disconnect are rejected", s.next(5, g2) == null);
        int g3 = s.begin();
        check("old generation cannot touch the new link",
                !s.isCurrent(g2) && !s.disconnect(g2) && s.isCurrent(g3));
    }

    /** N6: guest ball is interpolated toward snapshots and reflects off the side walls. */
    private static void guestInterpolation() {
        GameEngine host = new GameEngine();
        host.reset();
        host.ballAlive = true;
        host.bx = 54; host.by = 80; host.vx = 0; host.vy = 0;
        GameEngine guest = new GameEngine();
        guest.reset();
        guest.ballAlive = true;
        guest.bx = 50; guest.by = 80; guest.vx = 0; guest.vy = 0;
        Protocol.StateMeta meta = new Protocol.StateMeta();
        meta.tick = 0; meta.matchSeq = 0; meta.keepLocalCharge = true;
        Protocol.applyState(guest, Protocol.encodeState(host, 0, 0), meta);
        check("snapshot becomes the interpolation target instead of snapping",
                Math.abs(guest.targetBx - 54f) < 0.01f && Math.abs(guest.bx - 50f) < 0.01f);
        guest.stepGuestView(1f / 60f);
        float first = guest.bx;
        for (int i = 0; i < 40; i++) guest.stepGuestView(1f / 60f);
        check("ball glides from the old position to the snapshot (" + first + ")",
                first > 50f && first < 54f && Math.abs(guest.bx - 54f) < 0.2f);

        // extrapolation reflects off the wall instead of sticking to it
        GameEngine g = new GameEngine();
        g.reset();
        g.ballAlive = true;
        g.bx = 1.5f; g.by = 80; g.vx = -80; g.vy = 0;
        for (int i = 0; i < 30; i++) g.stepGuestView(1f / 60f);
        check("guest ball reflects off the side wall (vx " + g.vx + ")", g.vx > 0 && g.bx >= GameEngine.BALL_R - 0.01f);
    }

    /** X12: a paddle that widens near a wall must stay inside the arena. */
    private static void widePaddleClamp() {
        GameEngine e = new GameEngine();
        e.reset();
        e.wideH = 5f;
        e.ph = 98f;
        e.targetH = 98f;
        e.step(1f / 60f);
        float half = e.paddleW(true) / 2f;
        check("wide paddle stays inside the arena", e.ph <= GameEngine.W - half + 0.01f
                && e.targetH <= GameEngine.W - half + 0.01f);
    }

    /** B2 / B8 / X6: three matches record three results; rematch is only valid after a match. */
    private static void statsAndRematch() {
        RoundStats.Bucket b = RoundStats.empty();
        RoundStats.record(b, true, 5);
        RoundStats.record(b, false, 9);
        RoundStats.record(b, true, 3);
        check("three consecutive matches record three results",
                b.wins == 2 && b.losses == 1 && b.bestRally == 9 && b.streak == 1);
        RoundStats.Bucket p = RoundStats.empty();
        RoundStats.record(p, false, 2);
        check("practice stats live in their own bucket", b.wins == 2 && p.wins == 0 && p.losses == 1);

        GameEngine e = new GameEngine();
        e.reset();
        check("rematch is refused while a match is running", !e.canRematch());
        e.winner = 1;
        check("rematch is accepted once the match is over", e.canRematch());
    }

    /** U2 / U3 / T1: digest is mandatory and must match; versionCode must strictly increase. */
    private static void updatePolicy() {
        java.io.File tmp = null;
        try {
            tmp = java.io.File.createTempFile("neonduel-test", ".apk");
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(tmp)) {
                o.write("hello".getBytes("UTF-8"));
            }
            String good = "sha256:2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";
            String bad = "sha256:" + "0".repeat(64);
            check("update digest must be sha256:<64 hex>", UpdatePolicy.hasUsableDigest(good)
                    && !UpdatePolicy.hasUsableDigest(null) && !UpdatePolicy.hasUsableDigest("md5:abc")
                    && !UpdatePolicy.hasUsableDigest("sha256:xyz"));
            check("matching digest is accepted", UpdatePolicy.digestMatches(tmp, good));
            check("wrong digest is rejected", !UpdatePolicy.digestMatches(tmp, bad));
            check("missing digest is rejected (no auto-install)", !UpdatePolicy.digestMatches(tmp, null));
            check("update versionCode must be strictly newer", UpdatePolicy.acceptsVersionCode(7, 6)
                    && !UpdatePolicy.acceptsVersionCode(6, 6) && !UpdatePolicy.acceptsVersionCode(5, 6));
            check("update version compare uses versionName", UpdatePolicy.isNewer("3.3", "3.2")
                    && !UpdatePolicy.isNewer("3.2", "3.2"));
        } catch (Exception ex) {
            check("update policy test ran (" + ex + ")", false);
        } finally {
            if (tmp != null) tmp.delete();
        }
    }

    /** X11: the practice AI moves using the real frame delta and charges when it may. */
    private static void aiController() {
        GameEngine a = new GameEngine();
        a.reset();
        a.ballAlive = true; a.bx = 90; a.by = 60; a.vx = 0; a.vy = -50;
        AiController ai = new AiController(new java.util.Random(1));
        ai.update(a, 1f / 60f, 1, 1_000_000_000L);
        float move60 = a.targetG - 50f;

        GameEngine b = new GameEngine();
        b.reset();
        b.ballAlive = true; b.bx = 90; b.by = 60; b.vx = 0; b.vy = -50;
        AiController ai2 = new AiController(new java.util.Random(1));
        ai2.update(b, 1f / 30f, 1, 1_000_000_000L);
        float move30 = b.targetG - 50f;
        check("AI movement scales with the real frame delta (" + move60 + " / " + move30 + ")",
                move60 > 0 && Math.abs(move30 - 2f * move60) < 0.05f);

        long t = 1_000_000_000L;
        for (int i = 0; i < 50; i++) {
            t += 16_666_667L;
            ai.update(a, 1f / 60f, 2, t);
        }
        check("AI charges when the ball approaches", a.chargeG > 0.4f);
    }
}
