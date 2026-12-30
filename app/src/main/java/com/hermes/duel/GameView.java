package com.hermes.duel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.Random;

/**
 * Canvas renderer + input + frame loop. Host runs the authoritative simulation, emits game events
 * on the reliable queue and broadcasts state (latest-only); guest sends input and interpolates the
 * received snapshots. AI opponent logic lives in {@link AiController}.
 */
public class GameView extends View {

    public interface Host {
        void onExitRequested();
        void onMatchEnd(boolean won, int maxRally, boolean practice);
    }

    /** Runtime options handed over by the activity. */
    public static class Config {
        public boolean practice = false;
        public boolean sound = true;
        public boolean vibrate = true;
        public boolean reduceMotion = false;
        public int aiLevel = 1;   // 0 easy, 1 normal, 2 hard
    }

    private static final float FIXED = 1f / 60f;
    private static final long SEND_STATE_NS = 33_000_000L;
    private static final long INPUT_FAST_NS = 33_000_000L;
    private static final long INPUT_HEARTBEAT_NS = 250_000_000L;
    private static final long STILL_NS = 110_000_000L;   // finger must rest this long to charge
    private static final long REMATCH_GUARD_NS = 1_000_000_000L;   // ignore taps ~1s after match end
    private static final float RESUME_COUNTDOWN = 3f;

    private final GameEngine e;
    private final boolean host;
    private final Config cfg;
    private final BtLink link;
    private final Sfx sfx;
    private final AiController ai = new AiController();
    private final Random rnd = new Random();
    private final Vibrator vib;
    private final Choreographer choreographer;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
    private final DashPathEffect dash = new DashPathEffect(new float[]{4f, 4f}, 0f);
    private final RectF rect = new RectF();
    private final RectF exitRect = new RectF();
    private final Path path = new Path();

    // trail as a fixed ring buffer (no per-frame allocation)
    private static final int TRAIL_MAX = 12;
    private final float[] trailX = new float[TRAIL_MAX];
    private final float[] trailY = new float[TRAIL_MAX];
    private int trailCount = 0, trailHead = 0;

    private final ArrayList<Particle> particles = new ArrayList<>();
    private final ArrayList<Popup> popups = new ArrayList<>();

    private long lastNs, lastStateSendNs, lastInputSendNs;
    private float acc;
    private float shake;
    private float scale, ox, oy;
    private int activePointer = -1;
    private boolean running;
    private boolean guestWaiting = false;
    private boolean prevAlive = false;
    private int lastWinner = 0;
    private long winnerAtNs = 0;
    private float goFlash = 0f;
    private float scorePop = 0f;
    private int latencyMs = -1;
    private long latencyAtNs = 0;
    private int exitPad;

    // pause / resume state (N4)
    private boolean waiting = false;
    private String waitMsg = null;
    private float countdown = 0f;

    // charge
    private float localCharge = 0f;
    private boolean fingerDown = false;
    private long lastMoveNs = 0;
    private float lastTouchX = -999f;
    private boolean chargeReadyPlayed = false;

    // networking (ND4)
    private int matchSeq = 0;
    private int guestSmashSeq = 0;
    private int evSeq = 0;
    private int lastEvSeq = -1;
    private int outEv, outPaddleOwner, outShieldOwner, outSmashOwner, outScorer;
    private int localEpoch = 0;
    private float lastSentX = -999f, lastSentCharge = -1f;
    private int lastSentEpoch = -1;
    private final Protocol.StateMeta metaIn = new Protocol.StateMeta();
    private final Protocol.NetEvents evIn = new Protocol.NetEvents();

    // derived trackers (popups)
    private int prevMaxScore = 0;

    // HUD string caches (avoid per-frame formatting)
    private int cacheMyScore = -1, cacheOppScore = -1, cacheSeriesMy = -1, cacheSeriesOpp = -1;
    private int cacheRally = -1, cacheLatency = -2, cacheCountdown = -1;
    private String strMyScore = "", strOppScore = "", strSeries = "", strRally = "", strLatency = "", strReady = "";

    private static final int C_BG = 0xFF06070D;
    private static final int C_HOST = 0xFF35F0FF;
    private static final int C_GUEST = 0xFFFF3FA4;
    private static final int C_BALL = 0xFFFFFFFF;
    private static final int C_WIDE = 0xFF7CFF6B;
    private static final int C_FREEZE = 0xFFFFD23F;
    private static final int C_WALL = 0xFF6EA8FF;
    private static final int C_SLOW = 0xFFB388FF;
    private static final int C_DANGER = 0xFFFF5A5A;
    private static final int C_SMASH = 0xFFFF8A3D;

    // sound ids
    private static final int S_HIT = 0, S_WALL = 1, S_POWER = 2, S_SHIELD = 3, S_SCORE = 4,
            S_WIN = 5, S_SMASH = 6, S_OVERDRIVE = 7, S_READY = 8, S_MATCHPOINT = 9, S_LOSE = 10;

    private static class Particle {
        float x, y, vx, vy, life, max, r;
        int color;
    }

    private static class Popup {
        String text;
        float x, y, life, max, size;
        int color;
    }

    public GameView(Context ctx, GameEngine engine, boolean host, BtLink link, Sfx sfx) {
        this(ctx, engine, host, link, sfx, new Config());
    }

    public GameView(Context ctx, GameEngine engine, boolean host, BtLink link, Sfx sfx, Config cfg) {
        super(ctx);
        this.e = engine;
        this.host = host;
        this.cfg = cfg == null ? new Config() : cfg;
        this.link = link;
        this.sfx = sfx;
        this.vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        this.choreographer = Choreographer.getInstance();
        this.exitPad = Math.round(16 * ctx.getResources().getDisplayMetrics().density);
        tp.setTypeface(bold);
        tp.setTextAlign(Paint.Align.CENTER);
        setBackgroundColor(C_BG);
        setKeepScreenOn(true);
    }

    public void setOnExit(Host h) { this.onExit = h; }
    private Host onExit;

    public void setLatency(int ms) {
        this.latencyMs = ms;
        this.latencyAtNs = System.nanoTime();
    }

    public void setGuestWaiting(boolean v) { this.guestWaiting = v; }

    // ------------------------------------------------------------------ lifecycle

    public void start() {
        // onResume() calls start() again after a dialog; without this guard a second frame
        // callback was posted and the game stepped at double speed
        if (running) return;
        running = true;
        lastNs = System.nanoTime();
        choreographer.postFrameCallback(frame);
    }

    public void stop() {
        running = false;
        choreographer.removeFrameCallback(frame);
    }

    /** The activity went to the background: the match freezes until it comes back. */
    public void onHostPaused() {
        stop();
        waiting = true;
        waitMsg = null;
        countdown = 0f;
    }

    /** The activity is foreground again: hold the match for a short countdown before continuing. */
    public void onHostResumed() {
        waiting = true;
        waitMsg = null;
        countdown = RESUME_COUNTDOWN;
        start();
    }

    /** Peer paused/resumed (or went silent): freeze now, resume with a countdown. */
    public void setPeerPaused(boolean paused, String message) {
        if (paused) {
            waiting = true;
            waitMsg = message == null ? S.t("pause_peer") : message;
            countdown = 0f;
        } else if (waiting) {
            waitMsg = null;
            countdown = RESUME_COUNTDOWN;
        }
    }

    // ------------------------------------------------------------------ network input (guest)

    /** Applies a host snapshot. Returns false when the line was rejected (stale/invalid). */
    public boolean onNetState(String line) {
        metaIn.keepLocalCharge = true;
        metaIn.tick = -1;
        // parse tick/matchSeq/guestSmashSeq after apply via a second pass
        if (!Protocol.applyState(e, line, metaIn)) return false;
        String[] f = line.split(",");
        if (f.length >= Protocol.STATE_FIELDS) {
            try {
                metaIn.tick = Integer.parseInt(f[34]);
                metaIn.matchSeq = Integer.parseInt(f[35]);
                metaIn.guestSmashSeq = Integer.parseInt(f[36]);
            } catch (NumberFormatException ignored) {}
        }
        // matchSeq changed -> host started a new match; reset local match visuals
        if (metaIn.matchSeq >= 0 && metaIn.matchSeq != matchSeq) {
            matchSeq = metaIn.matchSeq;
            resetVisualMatchState();
        }
        if (metaIn.guestSmashSeq > guestSmashSeq) {
            // our smash was accepted by the host: drop our charge and advance the epoch so any
            // input already in flight cannot re-arm it
            guestSmashSeq = metaIn.guestSmashSeq;
            localEpoch = guestSmashSeq;
            localCharge = 0f;
            chargeReadyPlayed = false;
        } else if (metaIn.guestSmashSeq >= 0 && metaIn.guestSmashSeq < guestSmashSeq) {
            // host restarted the epoch (new match): follow it down and clear our charge
            guestSmashSeq = metaIn.guestSmashSeq;
            localEpoch = guestSmashSeq;
            localCharge = 0f;
            chargeReadyPlayed = false;
        }
        gameViewLastRxNs = System.nanoTime();
        return true;
    }

    private long gameViewLastRxNs = 0;

    /** Applies a reliable event line from the host exactly once (B3). */
    public void onNetEvents(String line) {
        if (!Protocol.parseEvents(line, evIn)) return;
        if (evIn.evSeq <= lastEvSeq) return;
        lastEvSeq = evIn.evSeq;
        int ev = evIn.ev;
        if ((ev & Protocol.EV_PADDLE) != 0) {
            play(S_HIT);
            buzz(18);
            shake = Math.max(shake, 3.5f);
            burst(e.bx, e.by, evIn.paddleOwner == 1 ? C_HOST : C_GUEST, 12, 60f);
        }
        if ((ev & Protocol.EV_WALL) != 0) {
            play(S_WALL);
            burst(e.bx, e.by, 0xFFB9C6FF, 5, 35f);
        }
        if ((ev & Protocol.EV_SHIELD) != 0) {
            play(S_SHIELD);
            buzz(28);
            shake = Math.max(shake, 6f);
            burst(e.bx, e.by, C_WALL, 18, 70f);
        }
        if ((ev & Protocol.EV_BUMPER) != 0) {
            play(S_OVERDRIVE);
            shake = Math.max(shake, 5f);
            burst(e.bx, e.by, C_DANGER, 14, 80f);
        }
        if ((ev & Protocol.EV_POWER) != 0) {
            play(S_POWER);
            buzz(30);
            burst(e.pwX, e.pwY, C_WIDE, 18, 70f);
        }
        if ((ev & Protocol.EV_SCORE) != 0) {
            play(S_SCORE);
            buzz(60);
            shake = 9f;
            scorePop = 1f;
            burst(e.bx, e.by, evIn.scorer == 1 ? C_HOST : C_GUEST, 26, 95f);
        }
        if ((ev & Protocol.EV_SMASH) != 0) {
            play(S_SMASH);
            buzz(40);
            shake = Math.max(shake, 8f);
            burst(e.bx, e.by, C_SMASH, 22, 110f);
            addPopup(S.t("g_smash"), e.bx, e.by - 6f, C_SMASH, 1.35f);
        }
        if ((ev & Protocol.EV_OVERDRIVE) != 0) {
            play(S_OVERDRIVE);
            buzz(50);
            shake = Math.max(shake, 7f);
            addPopup(S.t("g_overdrive"), GameEngine.W / 2f, GameEngine.H / 2f - 16f, C_DANGER, 1.5f);
        }
        if ((ev & Protocol.EV_WIN) != 0) {
            // the winner travels in the event line itself, so it cannot depend on the state order
            boolean iWon = evIn.winner != 0 ? (evIn.winner == 1) == host
                    : (e.winner != 0 && (e.winner == 1) == host);
            play(iWon ? S_WIN : S_LOSE);
            buzz(140);
            shake = 14f;
        }
    }

    /** Host: starts a new match (after a rematch request / tap). */
    public void hostResetMatch() {
        if (!host) return;
        e.reset();
        matchSeq++;
        guestSmashSeq = 0;
        resetVisualMatchState();
        lastStateSendNs = 0;
        localEpoch = 0;
    }

    /** Host: accepts a valid rematch request from the guest. */
    public boolean hostCanRematch() {
        return host && !cfg.practice && e.canRematch();
    }

    /** Host: applies a guest input line "I,x,charge,epoch"; stale epochs cannot re-arm a charge. */
    public void onNetInput(String line) {
        if (!host) return;
        try {
            float x = Protocol.decodeInput(line);
            float half = e.paddleW(false) / 2f;
            e.targetG = GameEngine.clamp(x, half, GameEngine.W - half);
            int epoch = Protocol.decodeInputEpoch(line);
            if (epoch >= 0 && epoch >= guestSmashSeq) {
                e.chargeG = GameEngine.clamp(Protocol.decodeInputCharge(line), 0f, 1f);
            }
        } catch (Exception ignored) {}
    }

    /** Shared reset of all per-match view state (charges, trail, particles, popups, trackers). */
    public void resetVisualMatchState() {
        trailCount = 0; trailHead = 0;
        particles.clear();
        popups.clear();
        localCharge = 0f;
        chargeReadyPlayed = false;
        fingerDown = false;
        activePointer = -1;
        acc = 0f;
        shake = 0f;
        goFlash = 0f;
        scorePop = 0f;
        prevMaxScore = 0;
        lastWinner = 0;
        winnerAtNs = 0;
        guestWaiting = false;
        ai.reset();
        outEv = 0;
        // a new match restarts the smash epoch on both sides (host sends guestSmashSeq = 0)
        guestSmashSeq = 0;
        localEpoch = 0;
        lastEvSeq = -1;
        lastSentX = -999f; lastSentCharge = -1f; lastSentEpoch = -1;
    }

    // ------------------------------------------------------------------ frame loop

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (!running) return;
            long now = System.nanoTime();
            float dt = (now - lastNs) / 1e9f;
            lastNs = now;
            if (dt > 0.05f) dt = 0.05f;
            if (dt < 0f) dt = 0f;
            tick(now, dt);
            if (running) choreographer.postFrameCallback(this);
        }
    };

    private void tick(long now, float dt) {
        // pause overlay: no stepping until the countdown ends
        if (waiting) {
            if (countdown > 0f) {
                countdown = Math.max(0f, countdown - dt);
                if (countdown <= 0f) {
                    waiting = false;
                    waitMsg = null;
                    acc = 0f;
                    lastInputSendNs = 0;
                    lastStateSendNs = 0;
                    fingerDown = false;
                    activePointer = -1;
                }
            }
            updateParticles(dt);
            updatePopups(dt);
            invalidate();
            return;
        }

        if (host) stepHost(now, dt);
        else stepGuest(now, dt);

        if (goFlash > 0) goFlash = Math.max(0, goFlash - dt);
        if (scorePop > 0) scorePop = Math.max(0, scorePop - dt * 3.2f);
        updateParticles(dt);
        updatePopups(dt);
        if (shake > 0) shake = Math.max(0, shake - dt * 40f);

        // match just ended -> report the result once per match (stats)
        if (e.winner != 0 && lastWinner == 0) {
            lastWinner = e.winner;
            winnerAtNs = now;
            if (onExit != null) onExit.onMatchEnd((e.winner == 1) == host, e.maxRally, cfg.practice);
        } else if (e.winner == 0) {
            lastWinner = 0;
        }

        invalidate();
    }

    // ---------------------------------------------------------------- charge

    private void updateLocalCharge(long now, float dt) {
        boolean still = fingerDown && (now - lastMoveNs) > STILL_NS;
        if (still) {
            localCharge = Math.min(1f, localCharge + dt / GameEngine.CHARGE_TIME);
        } else if (!fingerDown) {
            localCharge = Math.max(0f, localCharge - dt * 1.6f);
        }

        if (localCharge >= GameEngine.SMASH_MIN && !chargeReadyPlayed) {
            chargeReadyPlayed = true;
            play(S_READY);
            buzz(10);
        } else if (localCharge < GameEngine.SMASH_MIN - 0.05f) {
            chargeReadyPlayed = false;
        }

        if (host) {
            e.chargeH = localCharge;
            if (cfg.practice) ai.update(e, dt, cfg.aiLevel, now);
        } else {
            e.chargeG = localCharge;
        }
    }

    // ---------------------------------------------------------------- stepping

    private void stepHost(long now, float dt) {
        updateLocalCharge(now, dt);
        acc += dt;
        int guard = 0;
        while (acc >= FIXED && guard++ < 4) {
            e.step(FIXED);
            acc -= FIXED;
            consumeEngineEvents();
        }
        if (e.ballAlive && !prevAlive) {
            goFlash = 0.55f;
            play(S_READY);
        }
        prevAlive = e.ballAlive;

        if (!cfg.practice && link != null) {
            // reliable event line (never dropped) whenever something happened
            if (outEv != 0) {
                Protocol.NetEvents ev = new Protocol.NetEvents();
                ev.evSeq = evSeq++;
                ev.tick = e.tick;
                ev.ev = outEv;
                ev.paddleOwner = outPaddleOwner;
                ev.shieldOwner = outShieldOwner;
                ev.smashOwner = outSmashOwner;
                ev.scorer = outScorer;
                ev.winner = e.winner;
                link.sendReliable(Protocol.encodeEvents(ev));
                outEv = 0;
            }
            // latest-only state at ~30 Hz
            if (now - lastStateSendNs >= SEND_STATE_NS) {
                lastStateSendNs = now;
                link.offerLatest(Protocol.encodeState(e, matchSeq, guestSmashSeq));
            }
        }
    }

    private void stepGuest(long now, float dt) {
        updateLocalCharge(now, dt);
        e.stepGuestView(dt);
        if (e.ballAlive && !prevAlive) {
            goFlash = 0.55f;
            play(S_READY);
        }
        prevAlive = e.ballAlive;
        detectDerivedPopups();

        if (link != null) {
            // input: keyboard-fast when position/charge changes, heartbeat every 250 ms otherwise
            boolean changed = Math.abs(e.targetG - lastSentX) > 0.05f
                    || Math.abs(localCharge - lastSentCharge) > 0.02f
                    || localEpoch != lastSentEpoch;
            boolean fast = changed && now - lastInputSendNs >= INPUT_FAST_NS;
            boolean heartbeat = now - lastInputSendNs >= INPUT_HEARTBEAT_NS;
            if (fast || heartbeat) {
                lastInputSendNs = now;
                lastSentX = e.targetG;
                lastSentCharge = localCharge;
                lastSentEpoch = localEpoch;
                link.offerLatest(Protocol.encodeInput(e.targetG, localCharge, localEpoch));
            }
        }
    }

    // ---------------------------------------------------------------- events

    private void consumeEngineEvents() {
        if (e.evPaddle) {
            play(S_HIT);
            buzz(18);
            shake = Math.max(shake, 3.5f);
            burst(e.bx, e.by, e.evPaddleOwner == 1 ? C_HOST : C_GUEST, 12, 60f);
            outEv |= Protocol.EV_PADDLE;
            outPaddleOwner = e.evPaddleOwner;
        }
        if (e.evShield) {
            play(S_SHIELD);
            buzz(28);
            shake = Math.max(shake, 6f);
            burst(e.bx, e.by, C_WALL, 18, 70f);
            outEv |= Protocol.EV_SHIELD;
            outShieldOwner = e.evShieldOwner;
        }
        if (e.evBumper) {
            play(S_OVERDRIVE);
            shake = Math.max(shake, 5f);
            burst(e.bx, e.by, C_DANGER, 14, 80f);
            outEv |= Protocol.EV_BUMPER;
        }
        if (e.evWall) {
            play(S_WALL);
            burst(e.bx, e.by, 0xFFB9C6FF, 5, 35f);
            outEv |= Protocol.EV_WALL;
        }
        if (e.evPower) {
            play(S_POWER);
            buzz(30);
            burst(e.pwX, e.pwY, C_WIDE, 18, 70f);
            outEv |= Protocol.EV_POWER;
        }
        if (e.evScore) {
            play(S_SCORE);
            buzz(60);
            shake = 9f;
            scorePop = 1f;
            burst(e.bx, e.by, e.evScorer == 1 ? C_HOST : C_GUEST, 26, 95f);
            outEv |= Protocol.EV_SCORE;
            outScorer = e.evScorer;
        }
        if (e.evWin) {
            boolean iWon = (e.winner == 1) == host;
            play(iWon ? S_WIN : S_LOSE);
            buzz(140);
            shake = 14f;
            outEv |= Protocol.EV_WIN;
        }
        if (e.evSmash) {
            // host: consume only the local player's charge; the guest's charge is cleared on the
            // guest itself when guestSmashSeq advances (B4)
            if (e.evSmashOwner == 1) {
                if (host) localCharge = 0f;
                if (cfg.practice) ai.clearCharge();
            } else {
                if (host) {
                    guestSmashSeq++;
                    if (cfg.practice) ai.clearCharge();
                }
                if (!host) localCharge = 0f;
            }
            if (host) {
                play(S_SMASH);
                buzz(40);
                shake = Math.max(shake, 8f);
                burst(e.bx, e.by, C_SMASH, 22, 110f);
                addPopup(S.t("g_smash"), e.bx, e.by - 6f, C_SMASH, 1.35f);
                outEv |= Protocol.EV_SMASH;
                outSmashOwner = e.evSmashOwner;
            }
        }
        if (e.evOverdrive) {
            play(S_OVERDRIVE);
            buzz(50);
            shake = Math.max(shake, 7f);
            addPopup(S.t("g_overdrive"), GameEngine.W / 2f, GameEngine.H / 2f - 16f, C_DANGER, 1.5f);
            outEv |= Protocol.EV_OVERDRIVE;
        }
    }

    /** Popups both phones derive from the state line (no extra messages needed). */
    private void detectDerivedPopups() {
        int maxScore = Math.max(e.sh, e.sg);
        if (e.winner == 0 && maxScore == GameEngine.WIN_SCORE - 1 && prevMaxScore < GameEngine.WIN_SCORE - 1) {
            play(S_MATCHPOINT);
            addPopup(S.t("g_matchpoint") + "!", GameEngine.W / 2f, GameEngine.H / 2f - 12f, C_FREEZE, 1.4f);
        }
        prevMaxScore = maxScore;
    }

    private void play(int id) {
        if (!cfg.sound) return;
        switch (id) {
            case S_HIT: sfx.hit(); break;
            case S_WALL: sfx.wall(); break;
            case S_POWER: sfx.power(); break;
            case S_SHIELD: sfx.shield(); break;
            case S_SCORE: sfx.score(); break;
            case S_WIN: sfx.win(); break;
            case S_SMASH: sfx.smash(); break;
            case S_OVERDRIVE: sfx.overdrive(); break;
            case S_READY: sfx.ready(); break;
            case S_MATCHPOINT: sfx.matchPoint(); break;
            case S_LOSE: sfx.lose(); break;
            default: break;
        }
    }

    private void buzz(int ms) {
        if (!cfg.vibrate || vib == null || !vib.hasVibrator()) return;
        try {
            vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Throwable ignored) {}
    }

    private void addPopup(String text, float x, float y, int color, float size) {
        Popup pop = new Popup();
        pop.text = text;
        pop.x = x;
        pop.y = y;
        pop.color = color;
        pop.size = size;
        pop.max = 0.9f;
        pop.life = pop.max;
        if (popups.size() < 12) popups.add(pop);
    }

    private void updatePopups(float dt) {
        for (int i = popups.size() - 1; i >= 0; i--) {
            Popup pop = popups.get(i);
            pop.life -= dt;
            pop.y += (host ? -1f : 1f) * dt * 14f;   // drifts "up" on each player's screen
            if (pop.life <= 0) popups.remove(i);
        }
    }

    private void burst(float x, float y, int color, int count, float speed) {
        if (particles.size() >= 260) return;
        for (int i = 0; i < count; i++) {
            Particle pt = new Particle();
            double a = rnd.nextDouble() * Math.PI * 2;
            float s = speed * (0.25f + rnd.nextFloat() * 0.9f);
            pt.x = x; pt.y = y;
            pt.vx = (float) Math.cos(a) * s;
            pt.vy = (float) Math.sin(a) * s;
            pt.max = 0.25f + rnd.nextFloat() * 0.35f;
            pt.life = pt.max;
            pt.r = 0.5f + rnd.nextFloat() * 1.4f;
            pt.color = color;
            if (particles.size() < 260) particles.add(pt);
        }
    }

    private void updateParticles(float dt) {
        for (int i = particles.size() - 1; i >= 0; i--) {
            Particle pt = particles.get(i);
            pt.life -= dt;
            if (pt.life <= 0) { particles.remove(i); continue; }
            pt.x += pt.vx * dt;
            pt.y += pt.vy * dt;
            pt.vx *= (1f - dt * 2.4f);
            pt.vy *= (1f - dt * 2.4f);
        }
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        // nothing is laid out / drawn yet: scale is still 0, so mapping the touch would divide by
        // zero and push NaN into the engine
        if (scale <= 0f) return true;
        if (waiting) return true;
        int action = ev.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            // in-game exit button lives in the empty bottom margin, below the arena
            if (exitRect.contains(ev.getX(), ev.getY())) {
                if (onExit != null) onExit.onExitRequested();
                return true;
            }
            activePointer = ev.getPointerId(0);
            fingerDown = true;
            lastMoveNs = System.nanoTime();
            lastTouchX = (ev.getX() - ox) / scale;
            if (e.winner != 0) {
                // X2: ignore taps for ~1s after the match ends (prevents accidental rematch)
                if (System.nanoTime() - winnerAtNs < REMATCH_GUARD_NS) return true;
                if (host) {
                    hostResetMatch();
                } else if (link != null) {
                    link.sendReliable(Protocol.REMATCH);
                    guestWaiting = true;
                }
                return true;
            }
        }
        if (action == MotionEvent.ACTION_POINTER_UP) {
            // X3: the active finger was lifted while another finger is still down -> switch to it,
            // or release the paddle if no finger remains
            int upId = ev.getPointerId(ev.getActionIndex());
            if (upId == activePointer) {
                int other = ev.getActionIndex() == 0 ? 1 : 0;
                if (other < ev.getPointerCount()) {
                    activePointer = ev.getPointerId(other);
                    lastTouchX = (ev.getX(other) - ox) / scale;
                    lastMoveNs = System.nanoTime();
                } else {
                    activePointer = -1;
                    fingerDown = false;
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            activePointer = -1;
            fingerDown = false;
            return true;
        }

        int idx = ev.findPointerIndex(activePointer);
        if (idx < 0) idx = 0;
        float ax = (ev.getX(idx) - ox) / scale;
        if (Math.abs(ax - lastTouchX) > 0.6f) {
            lastTouchX = ax;
            lastMoveNs = System.nanoTime();   // moving resets the "hold still to charge" timer
        }
        float half = e.paddleW(host) / 2f;
        ax = GameEngine.clamp(ax, half, GameEngine.W - half);

        if (host) {
            e.targetH = ax;
        } else {
            e.targetG = ax;
        }
        return true;
    }

    // ---------------------------------------------------------------- drawing

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.drawColor(C_BG);

        scale = Math.min(w / GameEngine.W, h / GameEngine.H);
        ox = (w - GameEngine.W * scale) / 2f;
        oy = (h - GameEngine.H * scale) / 2f;

        float sx = 0, sy = 0;
        if (shake > 0 && !cfg.reduceMotion) {
            sx = (rnd.nextFloat() - 0.5f) * shake * scale;
            sy = (rnd.nextFloat() - 0.5f) * shake * scale;
        }

        c.save();
        c.translate(ox + sx, oy + sy);
        c.scale(scale, scale);
        if (!host) {
            c.translate(0, GameEngine.H);
            c.scale(1, -1);
        }

        drawArena(c);
        drawShields(c);
        drawTrail(c);
        drawPowerup(c);
        drawPaddles(c);
        drawBall(c);
        drawParticles(c);
        drawPopups(c);

        c.restore();

        drawHud(c, w, h, sx, sy);
        if (e.winner != 0) drawResult(c, w, h);
        if (waiting || countdown > 0f) drawPause(c, w, h);
    }

    private void drawArena(Canvas c) {
        float t = SystemClock.uptimeMillis() / 1000f;
        boolean od = e.overdrive();
        boolean still = cfg.reduceMotion;

        // moving scan line for a live feel (static when reduce-motion is on)
        p.setStyle(Paint.Style.FILL);
        float scanY = still ? 0f : (t * 26f) % GameEngine.H;
        p.setColor(od ? 0x18FF5A5A : 0x0D35F0FF);
        rect.set(0, scanY, GameEngine.W, scanY + 10f);
        c.drawRect(rect, p);

        // grid (turns red in overdrive)
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.35f);
        p.setColor(od ? 0x33FF5A5A : 0x1A5B7CFF);
        for (int i = 1; i < 8; i++) {
            float y = GameEngine.H * i / 8f;
            c.drawLine(0, y, GameEngine.W, y, p);
        }
        for (int i = 1; i < 5; i++) {
            float x = GameEngine.W * i / 5f;
            c.drawLine(x, 0, x, GameEngine.H, p);
        }

        // centre line (dashed)
        p.setColor(od ? 0x55FF5A5A : 0x3335F0FF);
        p.setStrokeWidth(0.5f);
        p.setPathEffect(dash);
        c.drawLine(0, GameEngine.H / 2f, GameEngine.W, GameEngine.H / 2f, p);
        p.setPathEffect(null);

        // centre circle with a soft pulse
        float pulse = still ? 14f : 14f + 1.6f * (float) Math.sin(t * 2.2f);
        p.setColor(od ? 0x33FF5A5A : 0x2235F0FF);
        c.drawCircle(GameEngine.W / 2f, GameEngine.H / 2f, pulse, p);

        // overdrive bumper
        if (od) {
            float br = GameEngine.BUMPER_R + (still ? 0f : 0.7f * (float) Math.sin(t * 9f));
            glowCircle(c, GameEngine.W / 2f, GameEngine.H / 2f, br, 0xFFFF6B4A, 1f);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(0.6f);
            p.setColor(0xAAFFFFFF);
            c.drawCircle(GameEngine.W / 2f, GameEngine.H / 2f, br * 0.55f, p);
        }

        // border
        p.setColor(od ? 0x88FF5A5A : 0x5535F0FF);
        p.setStrokeWidth(1.1f);
        rect.set(1.1f, 1.1f, GameEngine.W - 1.1f, GameEngine.H - 1.1f);
        c.drawRoundRect(rect, 3f, 3f, p);

        // goal zones (+ flash on the side that just conceded)
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x18FFFFFF);
        rect.set(0, 0, GameEngine.W, 2.2f);
        c.drawRect(rect, p);
        rect.set(0, GameEngine.H - 2.2f, GameEngine.W, GameEngine.H);
        c.drawRect(rect, p);

        if (e.goalFlash > 0) {
            int base = e.goalFlashSide == 1 ? C_HOST : C_GUEST;
            int a = (int) (e.goalFlash * (cfg.reduceMotion ? 35 : 90));
            p.setColor(Color.argb(a, Color.red(base), Color.green(base), Color.blue(base)));
            if (e.goalFlashSide == 1) rect.set(0, GameEngine.H - 13f, GameEngine.W, GameEngine.H);
            else rect.set(0, 0, GameEngine.W, 13f);
            c.drawRect(rect, p);
        }
    }

    private void drawShields(Canvas c) {
        if (e.wallH > 0) drawShield(c, e.wallHx, GameEngine.WALL_Y_HOST, C_HOST, e.wallH / GameEngine.WALL_TIME);
        if (e.wallG > 0) drawShield(c, e.wallGx, GameEngine.WALL_Y_GUEST, C_GUEST, e.wallG / GameEngine.WALL_TIME);
    }

    private void drawShield(Canvas c, float cx, float cy, int tint, float life) {
        float x0 = cx - GameEngine.WALL_W / 2f, y0 = cy - GameEngine.WALL_H / 2f;
        glowRoundRect(c, x0, y0, GameEngine.WALL_W, GameEngine.WALL_H, 1.2f, C_WALL, 0.85f);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.35f);
        p.setColor(0x99FFFFFF);
        for (float x = x0 + 2.5f; x < x0 + GameEngine.WALL_W - 1.5f; x += 3.5f) {
            c.drawLine(x, y0 + 0.35f, x + 1.6f, y0 + GameEngine.WALL_H - 0.35f, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x44000000);
        rect.set(x0, y0 - 1.6f, x0 + GameEngine.WALL_W, y0 - 1.0f);
        c.drawRoundRect(rect, 0.3f, 0.3f, p);
        p.setColor(tint);
        rect.set(x0, y0 - 1.6f, x0 + GameEngine.WALL_W * GameEngine.clamp(life, 0f, 1f), y0 - 1.0f);
        c.drawRoundRect(rect, 0.3f, 0.3f, p);
    }

    private void drawPaddles(Canvas c) {
        float hw = e.paddleW(true), gw = e.paddleW(false);

        glowRoundRect(c, e.ph - hw / 2f, GameEngine.HOST_Y - GameEngine.PADDLE_H / 2f,
                hw, GameEngine.PADDLE_H, 1.4f, C_HOST, e.freezeH > 0 ? 0.35f : 1f);
        glowRoundRect(c, e.pg - gw / 2f, GameEngine.GUEST_Y - GameEngine.PADDLE_H / 2f,
                gw, GameEngine.PADDLE_H, 1.4f, C_GUEST, e.freezeG > 0 ? 0.35f : 1f);

        // effect bars: wide = green, freeze = yellow
        if (e.wideH > 0) effectBar(c, e.ph, GameEngine.HOST_Y - 4.4f, C_WIDE, e.wideH / GameEngine.WIDE_TIME);
        if (e.freezeH > 0) effectBar(c, e.ph, GameEngine.HOST_Y - 4.4f, C_FREEZE, e.freezeH / GameEngine.FREEZE_TIME);
        if (e.wideG > 0) effectBar(c, e.pg, GameEngine.GUEST_Y + 4.4f, C_WIDE, e.wideG / GameEngine.WIDE_TIME);
        if (e.freezeG > 0) effectBar(c, e.pg, GameEngine.GUEST_Y + 4.4f, C_FREEZE, e.freezeG / GameEngine.FREEZE_TIME);

        // charge bars (gold + pulsing once a smash is armed)
        drawCharge(c, e.ph, GameEngine.HOST_Y - 6.4f, e.chargeH, C_HOST);
        drawCharge(c, e.pg, GameEngine.GUEST_Y + 6.4f, e.chargeG, C_GUEST);
    }

    private void effectBar(Canvas c, float x, float y, int color, float frac) {
        frac = GameEngine.clamp(frac, 0f, 1f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x33000000);
        rect.set(x - 8f, y - 0.5f, x + 8f, y + 0.5f);
        c.drawRoundRect(rect, 0.5f, 0.5f, p);
        p.setColor(color);
        rect.set(x - 8f, y - 0.5f, x - 8f + 16f * frac, y + 0.5f);
        c.drawRoundRect(rect, 0.5f, 0.5f, p);
    }

    private void drawCharge(Canvas c, float x, float y, float charge, int tint) {
        if (charge <= 0.01f) return;
        boolean armed = charge >= GameEngine.SMASH_MIN;
        float w = 20f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x33000000);
        rect.set(x - w / 2f, y - 0.45f, x + w / 2f, y + 0.45f);
        c.drawRoundRect(rect, 0.45f, 0.45f, p);
        int col = armed ? C_SMASH : tint;
        p.setColor(col);
        rect.set(x - w / 2f, y - 0.45f, x - w / 2f + w * charge, y + 0.45f);
        c.drawRoundRect(rect, 0.45f, 0.45f, p);
        if (armed) {
            float pulse = cfg.reduceMotion ? 0.8f : 0.55f + 0.45f * (float) Math.sin(SystemClock.uptimeMillis() / 90.0);
            p.setColor(Color.argb((int) (120 * pulse), 255, 138, 61));
            c.drawCircle(x, y, 1.9f, p);
        }
    }

    private void drawBall(Canvas c) {
        if (!e.ballAlive) return;
        float x = e.bx, y = e.by;
        boolean slowed = e.slow > 0;
        boolean hotBall = e.hot > 0;
        int col = hotBall ? 0xFFFFB26B : (slowed ? 0xFFCFE4FF : C_BALL);
        if (hotBall) {
            // extra heat halo
            float r = GameEngine.BALL_R * (1.15f + (cfg.reduceMotion ? 0f
                    : 0.12f * (float) Math.sin(SystemClock.uptimeMillis() / 70.0)));
            p.setStyle(Paint.Style.FILL);
            for (int i = 3; i >= 1; i--) {
                p.setColor(Color.argb(26 / i, 255, 120, 40));
                c.drawCircle(x, y, r * (1f + i * 1.0f), p);
            }
        }
        glowCircle(c, x, y, GameEngine.BALL_R, col, 1f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x99FFFFFF);
        c.drawCircle(x - 0.9f, y - 0.9f, 1.0f, p);
        if (slowed) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(0.5f);
            p.setColor(0x99B388FF);
            c.drawCircle(x, y, GameEngine.BALL_R + 2.6f, p);
        }
    }

    private void drawTrail(Canvas c) {
        if (e.ballAlive) {
            trailX[trailHead] = e.bx;
            trailY[trailHead] = e.by;
            trailHead = (trailHead + 1) % TRAIL_MAX;
            if (trailCount < TRAIL_MAX) trailCount++;
        } else {
            trailCount = 0;
            trailHead = 0;
        }
        if (trailCount == 0) return;

        p.setStyle(Paint.Style.FILL);
        boolean slowed = e.slow > 0;
        boolean hotBall = e.hot > 0;
        int start = (trailHead - trailCount + TRAIL_MAX) % TRAIL_MAX;
        for (int i = 0; i < trailCount; i++) {
            int idx = (start + i) % TRAIL_MAX;
            float a = (i + 1f) / trailCount;
            if (hotBall) p.setColor(Color.argb((int) (a * 110), 255, 130, 50));
            else if (slowed) p.setColor(Color.argb((int) (a * 70), 190, 170, 255));
            else p.setColor(Color.argb((int) (a * 70), 200, 230, 255));
            c.drawCircle(trailX[idx], trailY[idx], GameEngine.BALL_R * a * 0.85f, p);
        }
    }

    /** Counter-flips a small drawing region around its own centre on the mirrored guest view (B6). */
    private void flipIsolated(Canvas c, float cx, float cy) {
        if (host) return;
        c.save();
        c.translate(cx, cy);
        c.scale(1, -1);
        c.translate(-cx, -cy);
    }

    private void flipRestore(Canvas c) {
        if (!host) c.restore();
    }

    private void drawPowerup(Canvas c) {
        if (e.pwType == GameEngine.PW_NONE) return;
        float pulse = 1f + (cfg.reduceMotion ? 0f : 0.12f * (float) Math.sin(SystemClock.uptimeMillis() / 140.0));
        int color = powerColor(e.pwType);
        float r = 4.4f * pulse;
        glowCircle(c, e.pwX, e.pwY, r, color, 0.9f);

        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF0A0C14);
        c.drawCircle(e.pwX, e.pwY, r * 0.62f, p);

        // icon is orientation-sensitive: draw it un-mirrored so the guest sees it upright
        flipIsolated(c, e.pwX, e.pwY);
        p.setColor(color);
        p.setStrokeWidth(0.8f);
        p.setStyle(Paint.Style.STROKE);
        float cx = e.pwX, cy = e.pwY;
        switch (e.pwType) {
            case GameEngine.PW_WIDE:   // double arrow
                c.drawLine(cx - 2.6f, cy, cx + 2.6f, cy, p);
                c.drawLine(cx - 2.6f, cy, cx - 1.5f, cy - 1.1f, p);
                c.drawLine(cx - 2.6f, cy, cx - 1.5f, cy + 1.1f, p);
                c.drawLine(cx + 2.6f, cy, cx + 1.5f, cy - 1.1f, p);
                c.drawLine(cx + 2.6f, cy, cx + 1.5f, cy + 1.1f, p);
                break;
            case GameEngine.PW_FREEZE: // asterisk
                for (int k = 0; k < 3; k++) {
                    double a = Math.PI * k / 3.0;
                    float dx = (float) Math.cos(a) * 2.4f, dy = (float) Math.sin(a) * 2.4f;
                    c.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, p);
                }
                break;
            case GameEngine.PW_WALL:   // small shield
                path.reset();
                path.moveTo(cx, cy - 2.6f);
                path.lineTo(cx + 2.3f, cy - 1.5f);
                path.lineTo(cx + 2.3f, cy + 0.6f);
                path.lineTo(cx, cy + 2.6f);
                path.lineTo(cx - 2.3f, cy + 0.6f);
                path.lineTo(cx - 2.3f, cy - 1.5f);
                path.close();
                c.drawPath(path, p);
                break;
            default:                   // slow: clock hands
                c.drawCircle(cx, cy, 2.4f, p);
                c.drawLine(cx, cy, cx, cy - 1.6f, p);
                c.drawLine(cx, cy, cx + 1.3f, cy + 0.5f, p);
                break;
        }
        flipRestore(c);
    }

    private static int powerColor(int type) {
        switch (type) {
            case GameEngine.PW_WIDE: return C_WIDE;
            case GameEngine.PW_FREEZE: return C_FREEZE;
            case GameEngine.PW_WALL: return C_WALL;
            default: return C_SLOW;
        }
    }

    private void drawParticles(Canvas c) {
        p.setStyle(Paint.Style.FILL);
        for (Particle pt : particles) {
            float a = pt.life / pt.max;
            p.setColor(Color.argb((int) (a * 220), Color.red(pt.color), Color.green(pt.color), Color.blue(pt.color)));
            c.drawCircle(pt.x, pt.y, pt.r * a, p);
        }
    }

    private void drawPopups(Canvas c) {
        for (Popup pop : popups) {
            float a = Math.min(1f, pop.life / pop.max * 1.6f);
            flipIsolated(c, pop.x, pop.y);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTextSize(pop.size * 4.2f * (1f + (1f - pop.life / pop.max) * 0.25f));
            tp.setColor(Color.argb((int) (a * 255), Color.red(pop.color), Color.green(pop.color), Color.blue(pop.color)));
            c.drawText(pop.text, pop.x, pop.y, tp);
            flipRestore(c);
        }
    }

    private void glowCircle(Canvas c, float x, float y, float r, int color, float intensity) {
        p.setStyle(Paint.Style.FILL);
        for (int i = 3; i >= 1; i--) {
            p.setColor(Color.argb((int) (18 * intensity / i), Color.red(color), Color.green(color), Color.blue(color)));
            c.drawCircle(x, y, r * (1f + i * 0.85f), p);
        }
        p.setColor(color);
        c.drawCircle(x, y, r, p);
    }

    private void glowRoundRect(Canvas c, float x, float y, float w, float h, float rad,
                               int color, float intensity) {
        p.setStyle(Paint.Style.FILL);
        for (int i = 3; i >= 1; i--) {
            p.setColor(Color.argb((int) (22 * intensity / i), Color.red(color), Color.green(color), Color.blue(color)));
            rect.set(x - i * 1.1f, y - i * 1.1f, x + w + i * 1.1f, y + h + i * 1.1f);
            c.drawRoundRect(rect, rad + i, rad + i, p);
        }
        p.setColor(intensity < 0.5f ? 0x88FFFFFF : color);
        rect.set(x, y, x + w, y + h);
        c.drawRoundRect(rect, rad, rad, p);
        p.setColor(0x55FFFFFF);
        rect.set(x + 1.2f, y + 0.35f, x + w - 1.2f, y + 0.85f);
        c.drawRoundRect(rect, 0.3f, 0.3f, p);
    }

    private void drawHud(Canvas c, int w, int h, float sx, float sy) {
        float base = Math.min(w, h) * 0.055f;
        tp.setTypeface(bold);

        float top = oy * 0.45f + base * 0.7f;
        if (top < base * 0.7f) top = base * 0.7f;

        int myScore = host ? e.sh : e.sg;
        int oppScore = host ? e.sg : e.sh;
        int myColor = host ? C_HOST : C_GUEST;
        int oppColor = host ? C_GUEST : C_HOST;
        if (myScore != cacheMyScore) { cacheMyScore = myScore; strMyScore = String.valueOf(myScore); }
        if (oppScore != cacheOppScore) { cacheOppScore = oppScore; strOppScore = String.valueOf(oppScore); }

        float pop = 1f + 0.35f * scorePop;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setColor(myColor);
        tp.setTextSize(base * 0.9f);
        c.drawText(S.t("g_you"), base * 0.9f, top, tp);
        tp.setTextSize(base * 1.9f * pop);
        c.drawText(strMyScore, base * 0.9f, top + base * 1.7f, tp);

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(oppColor);
        tp.setTextSize(base * 0.9f);
        c.drawText(S.t("g_opp"), w - base * 0.9f, top, tp);
        tp.setTextSize(base * 1.9f * pop);
        c.drawText(strOppScore, w - base * 0.9f, top + base * 1.7f, tp);

        // centre column: target score, series, rally, latency
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(base * 0.7f);
        tp.setColor(0x99AAB4CC);
        c.drawText(S.f("g_to_points", GameEngine.WIN_SCORE), w / 2f, top + base * 0.4f, tp);

        // series (best of 3)
        tp.setTextSize(base * 0.72f);
        tp.setColor(0xFFE0E8FF);
        int mySeries = host ? e.seriesH : e.seriesG;
        int oppSeries = host ? e.seriesG : e.seriesH;
        if (mySeries != cacheSeriesMy || oppSeries != cacheSeriesOpp) {
            cacheSeriesMy = mySeries;
            cacheSeriesOpp = oppSeries;
            strSeries = S.f("g_series", mySeries, oppSeries);
        }
        c.drawText(strSeries, w / 2f, top + base * 1.05f, tp);

        if (e.rally >= 3 && e.winner == 0) {
            tp.setTextSize(base * 0.72f);
            tp.setColor(e.overdrive() ? C_SMASH : 0xFFE0E8FF);
            if (e.rally != cacheRally) {
                cacheRally = e.rally;
                strRally = S.f("g_rally", e.rally);
            }
            c.drawText(strRally, w / 2f, top + base * 1.68f, tp);
        }

        // latency is hidden when no fresh ping arrived (stale numbers never shown, N7)
        boolean fresh = latencyMs >= 0 && System.nanoTime() - latencyAtNs < 5_000_000_000L;
        if (fresh && !cfg.practice && e.winner == 0) {
            int col = latencyMs < 60 ? 0xFF7CFF6B : (latencyMs < 140 ? 0xFFFFD23F : 0xFFFF5A5A);
            tp.setTextSize(base * 0.6f);
            tp.setColor(col);
            if (latencyMs != cacheLatency) {
                cacheLatency = latencyMs;
                strLatency = S.f("g_latency", latencyMs);
            }
            c.drawText(strLatency, w / 2f, top + base * 2.1f, tp);
        }

        // match point banner: compact pill at the very top + pulsing red frame around the arena
        if (e.matchPoint()) {
            float pulse = cfg.reduceMotion ? 0.85f
                    : 0.6f + 0.4f * (float) Math.sin(SystemClock.uptimeMillis() / 160.0);
            float pw = base * 3.4f, ph = base * 1.0f;
            float py = base * 0.22f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb((int) (200 * pulse), 120, 20, 26));
            rect.set(w / 2f - pw / 2f, py, w / 2f + pw / 2f, py + ph);
            c.drawRoundRect(rect, ph / 2f, ph / 2f, p);
            tp.setTextSize(base * 0.72f);
            tp.setColor(Color.argb((int) (150 + 105 * pulse), 255, 235, 235));
            c.drawText(S.t("g_matchpoint"), w / 2f, py + ph * 0.7f, tp);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(base * 0.09f);
            p.setColor(Color.argb((int) (110 * pulse), 255, 90, 90));
            rect.set(base * 0.5f, oy - base * 0.2f, w - base * 0.5f, oy + GameEngine.H * scale + base * 0.2f);
            c.drawRoundRect(rect, base * 0.5f, base * 0.5f, p);
        }

        // serve countdown / GO!
        if (e.winner == 0) {
            if (!e.ballAlive && e.serveTimer > 0.05f) {
                int n = (int) Math.ceil(e.serveTimer - 0.35f);
                if (n > 0) {
                    tp.setTextSize(base * 3.2f);
                    tp.setColor(0xCCFFFFFF);
                    c.drawText(String.valueOf(n), w / 2f + sx, h / 2f + sy + base, tp);
                } else {
                    tp.setTextSize(base * 1.1f);
                    tp.setColor(0xCCFFFFFF);
                    if (strReady.isEmpty()) strReady = S.t("g_ready");
                    c.drawText(strReady, w / 2f + sx, h / 2f + sy + base * 0.4f, tp);
                }
            } else if (goFlash > 0) {
                tp.setTextSize(base * 2.4f * (0.6f + goFlash));
                tp.setColor(Color.argb((int) (255 * Math.min(1f, goFlash * 2.2f)), 255, 255, 255));
                c.drawText(S.t("g_go"), w / 2f + sx, h / 2f + sy + base * 0.6f, tp);
            }
        }

        // in-game exit button, bottom margin (outside the arena)
        float bw = w * 0.22f, bh = base * 1.15f;
        float bx0 = w / 2f - bw / 2f;
        float by0 = h - bh - exitPad * 0.6f;
        exitRect.set(bx0, by0, bx0 + bw, by0 + bh);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x1AFFFFFF);
        c.drawRoundRect(exitRect, bh / 2f, bh / 2f, p);
        tp.setTextSize(base * 0.62f);
        tp.setColor(0x99E8EEFF);
        tp.setTextAlign(Paint.Align.CENTER);
        c.drawText(S.t("g_exit"), w / 2f, by0 + bh * 0.68f, tp);
    }

    private void drawResult(Canvas c, int w, int h) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xCC05060C);
        c.drawRect(0, 0, w, h, p);

        boolean iWon = (e.winner == 1) == host;
        float base = Math.min(w, h) * 0.07f;
        int myScore = host ? e.sh : e.sg;
        int oppScore = host ? e.sg : e.sh;
        boolean seriesDecided = e.seriesWon(1) || e.seriesWon(2);

        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(base * 1.5f);
        tp.setColor(iWon ? C_WIDE : C_DANGER);
        c.drawText(iWon ? S.t("g_win") : S.t("g_lose"), w / 2f, h / 2f - base * 1.2f, tp);

        tp.setTextSize(base * 0.95f);
        tp.setColor(0xFFFFFFFF);
        c.drawText(myScore + "  -  " + oppScore, w / 2f, h / 2f + base * 0.1f, tp);

        if (seriesDecided) {
            boolean iWonSeries = e.seriesWon(host ? 1 : 2);
            tp.setTextSize(base * 0.62f);
            tp.setColor(iWonSeries ? C_FREEZE : 0xFFB9C6FF);
            c.drawText(iWonSeries ? S.t("g_series_win") : S.t("g_series_lost"), w / 2f, h / 2f + base * 0.8f, tp);
        } else if (e.maxRally > 0) {
            tp.setTextSize(base * 0.5f);
            tp.setColor(0xFFB9C6FF);
            c.drawText(S.f("g_best_rally", e.maxRally), w / 2f, h / 2f + base * 0.8f, tp);
        }

        tp.setTextSize(base * 0.55f);
        tp.setColor(0xB3FFFFFF);
        String hint = host ? S.t("g_tap_replay") : S.t("g_tap_request");
        c.drawText(hint, w / 2f, h / 2f + base * 1.8f, tp);

        if (!host && guestWaiting) {
            tp.setColor(C_FREEZE);
            c.drawText(S.t("g_waiting_host"), w / 2f, h / 2f + base * 2.7f, tp);
        }
    }

    /** Pause / waiting / resume-countdown overlay (N4). */
    private void drawPause(Canvas c, int w, int h) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xB305060C);
        c.drawRect(0, 0, w, h, p);
        float base = Math.min(w, h) * 0.062f;
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTypeface(bold);
        tp.setTextSize(base * 1.1f);
        tp.setColor(C_HOST);
        c.drawText(S.t("paused"), w / 2f, h / 2f - base * 0.6f, tp);
        tp.setTextSize(base * 0.6f);
        tp.setColor(0xFFE8EEFF);
        String msg = waitMsg != null ? waitMsg : "";
        if (!msg.isEmpty()) c.drawText(msg, w / 2f, h / 2f + base * 0.4f, tp);
        if (countdown > 0f) {
            int n = (int) Math.ceil(countdown);
            if (n != cacheCountdown) {
                cacheCountdown = n;
                cacheCountdownStr = S.f("resume_in", n);
            }
            tp.setTextSize(base * 1.4f);
            tp.setColor(0xFFFFFFFF);
            c.drawText(cacheCountdownStr, w / 2f, h / 2f + base * 1.9f, tp);
        }
    }

    private String cacheCountdownStr = "";
}
