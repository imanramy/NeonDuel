package com.hermes.duel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Random;

/**
 * Canvas renderer + input + loop. Host runs the authoritative simulation and broadcasts state;
 * guest only sends input and extrapolates what it receives.
 */
public class GameView extends View {

    public interface Host {
        void onExitRequested();
        void onMatchEnd(boolean won, int maxRally);
    }

    /** Runtime options handed over by the activity. */
    public static class Config {
        public boolean practice = false;
        public boolean sound = true;
        public boolean vibrate = true;
        public int aiLevel = 1;   // 0 easy, 1 normal, 2 hard
    }

    private static final float FIXED = 1f / 60f;
    private static final long SEND_NS = 33_000_000L;
    private static final long PING_NS = 1_000_000_000L;
    private static final long STILL_NS = 110_000_000L;   // finger must rest this long to charge

    private final GameEngine e;
    private final boolean host;
    private final Config cfg;
    private final BtLink link;
    private final Sfx sfx;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random rnd = new Random();
    private final Vibrator vib;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
    private final DashPathEffect dash = new DashPathEffect(new float[]{4f, 4f}, 0f);
    private final RectF rect = new RectF();
    private final RectF exitRect = new RectF();
    private final Path path = new Path();

    private final ArrayDeque<float[]> trail = new ArrayDeque<>();
    private final ArrayList<Particle> particles = new ArrayList<>();
    private final ArrayList<Popup> popups = new ArrayList<>();

    private long lastNs, lastSendNs, lastInputNs, lastPingNs;
    private float acc;
    private float shake;
    private float scale, ox, oy;
    private int activePointer = -1;
    private boolean running;
    private boolean guestWaiting = false;
    private boolean prevAlive = false;
    private int lastWinner = 0;
    private float goFlash = 0f;
    private float scorePop = 0f;
    private int latencyMs = -1;
    private int exitPad;

    // charge
    private float localCharge = 0f;
    private float aiCharge = 0f;
    private boolean fingerDown = false;
    private long lastMoveNs = 0;
    private float lastTouchX = -999f;
    private boolean chargeReadyPlayed = false;

    // derived-event trackers (work for host and guest alike)
    private float prevHot = 0f;
    private int prevRally = 0;
    private int prevMaxScore = 0;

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
        this.exitPad = Math.round(16 * ctx.getResources().getDisplayMetrics().density);
        tp.setTypeface(bold);
        tp.setTextAlign(Paint.Align.CENTER);
        setBackgroundColor(C_BG);
        setKeepScreenOn(true);
    }

    public void setOnExit(Host h) { this.onExit = h; }
    private Host onExit;

    public void setLatency(int ms) { this.latencyMs = ms; }

    public void setGuestWaiting(boolean v) { this.guestWaiting = v; }

    public void start() {
        // onResume() calls start() again after a permission/install dialog; without this guard a
        // second loop runnable was posted and the game stepped at double speed
        if (running) return;
        running = true;
        lastNs = System.nanoTime();
        handler.post(loop);
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(loop);
    }

    private final Runnable loop = new Runnable() {
        @Override public void run() {
            if (!running) return;
            long now = System.nanoTime();
            float dt = (now - lastNs) / 1e9f;
            lastNs = now;
            if (dt > 0.05f) dt = 0.05f;
            if (dt < 0f) dt = 0f;

            if (host) stepHost(now, dt);
            else stepGuest(now, dt);

            detectDerivedEvents();

            if (goFlash > 0) goFlash = Math.max(0, goFlash - dt);
            if (scorePop > 0) scorePop = Math.max(0, scorePop - dt * 3.2f);
            updateParticles(dt);
            updatePopups(dt);
            if (shake > 0) shake = Math.max(0, shake - dt * 40f);

            // match just ended -> report the result once (stats)
            if (e.winner != 0 && lastWinner == 0) {
                lastWinner = e.winner;
                if (onExit != null) onExit.onMatchEnd((e.winner == 1) == host, e.maxRally);
            } else if (e.winner == 0) {
                lastWinner = 0;
            }

            invalidate();
            handler.postDelayed(this, 15);
        }
    };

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
            play(8);
            buzz(10);
        } else if (localCharge < GameEngine.SMASH_MIN - 0.05f) {
            chargeReadyPlayed = false;
        }

        if (host) {
            e.chargeH = localCharge;
            if (cfg.practice) {
                // AI charge: only when the ball is coming and the difficulty allows it
                boolean want = e.ballAlive && e.vy < 0 && e.by > 40f && cfg.aiLevel >= 1
                        && (cfg.aiLevel == 2 || (e.rally % 2 == 0));
                if (want) aiCharge = Math.min(1f, aiCharge + dt / GameEngine.CHARGE_TIME);
                else aiCharge = Math.max(0f, aiCharge - dt * 1.6f);
                e.chargeG = aiCharge;
            }
        } else {
            e.chargeG = localCharge;
        }
    }

    // ---------------------------------------------------------------- stepping

    private void stepHost(long now, float dt) {
        if (cfg.practice) stepAi(now);
        updateLocalCharge(now, dt);
        acc += dt;
        int guard = 0;
        while (acc >= FIXED && guard++ < 4) {
            e.step(FIXED);
            acc -= FIXED;
            consumeEvents();
        }
        if (e.evSmash) {
            if (e.evSmashOwner == 1) localCharge = 0f; else aiCharge = 0f;
            if (host) e.chargeH = localCharge;
        }
        if (e.ballAlive && !prevAlive) goFlash = 0.55f;
        prevAlive = e.ballAlive;

        if (!cfg.practice && now - lastSendNs >= SEND_NS) {
            lastSendNs = now;
            if (link != null) link.send(Protocol.encodeState(e));
        }
    }

    private void stepGuest(long now, float dt) {
        // the host zeroes our charge when our paddle lands a smash
        if (e.lastHitter == 2 && e.hot > 0f && e.chargeG < 0.05f && localCharge > 0.3f) {
            localCharge = 0f;
            chargeReadyPlayed = false;
        }
        updateLocalCharge(now, dt);
        e.stepGuestView(dt);
        if (e.ballAlive && !prevAlive) goFlash = 0.55f;
        prevAlive = e.ballAlive;

        if (link != null) {
            // keep-alive: re-send the paddle target even while the finger is still, so the host's
            // mirror heals after a dropped frame or a host-side rematch reset
            if (now - lastInputNs > 250_000_000L) {
                lastInputNs = now;
                link.send(Protocol.encodeInput(e.targetG, localCharge));
            }
            if (now - lastPingNs > PING_NS) {
                lastPingNs = now;
                link.send(Protocol.encodePing(System.currentTimeMillis()));
            }
        }
    }

    /** Solo practice opponent: tracks the ball with human-ish reaction lag and error. */
    private void stepAi(long now) {
        final long[] think = {260_000_000L, 170_000_000L, 100_000_000L};
        final float[] err = {34f, 22f, 10f};
        final float[] spd = {0.55f, 0.72f, 0.95f};
        final float[] lead = {0f, 4f, 8f};
        int lv = Math.max(0, Math.min(2, cfg.aiLevel));

        if (now - aiThinkNs > think[lv]) {
            aiThinkNs = now;
            aiError = (rnd.nextFloat() - 0.5f) * err[lv];
            float l = e.vy < 0 ? lead[lv] : 0f;
            aiTargetX = GameEngine.clamp(e.bx + aiError + l, 12f, GameEngine.W - 12f);
        }
        float dt = 1f / 60f;
        e.targetG = GameEngine.approach(e.targetG, aiTargetX, GameEngine.PADDLE_SPEED * spd[lv] * dt);
    }

    private long aiThinkNs;
    private float aiTargetX = GameEngine.W / 2f;
    private float aiError;

    // ---------------------------------------------------------------- events

    private void consumeEvents() {
        if (e.evPaddle) {
            play(0);
            buzz(18);
            shake = Math.max(shake, 3.5f);
            burst(e.bx, e.by, e.evPaddleOwner == 1 ? C_HOST : C_GUEST, 12, 60f);
        }
        if (e.evShield) {
            play(3);
            buzz(28);
            shake = Math.max(shake, 6f);
            burst(e.bx, e.by, C_WALL, 18, 70f);
        }
        if (e.evBumper) {
            play(7);
            shake = Math.max(shake, 5f);
            burst(e.bx, e.by, C_DANGER, 14, 80f);
        }
        if (e.evWall) {
            play(1);
            burst(e.bx, e.by, 0xFFB9C6FF, 5, 35f);
        }
        if (e.evPower) {
            play(2);
            buzz(30);
            burst(e.pwX, e.pwY, C_WIDE, 18, 70f);
        }
        if (e.evScore) {
            play(4);
            buzz(60);
            shake = 9f;
            scorePop = 1f;
            burst(e.bx, e.by, e.evScorer == 1 ? C_HOST : C_GUEST, 26, 95f);
        }
        if (e.evWin) {
            play((e.winner == 1) == host ? 5 : 6);
            buzz(140);
            shake = 14f;
        }
    }

    /** Events both phones can derive from the state line (no extra messages needed). */
    private void detectDerivedEvents() {
        // smash: the ball turns hot
        if (e.hot > prevHot + 0.25f) {
            play(6);
            buzz(40);
            shake = Math.max(shake, 8f);
            int col = e.lastHitter == 1 ? C_HOST : C_GUEST;
            burst(e.bx, e.by, C_SMASH, 22, 110f);
            addPopup("SMASH!", e.bx, e.by - 6f, C_SMASH, 1.35f);
            if (e.lastHitter == 1) localCharge = 0f; else aiCharge = 0f;
            chargeReadyPlayed = false;
        }
        // overdrive starts
        if (e.rally >= GameEngine.OVERDRIVE_RALLY && prevRally < GameEngine.OVERDRIVE_RALLY) {
            play(7);
            buzz(50);
            shake = Math.max(shake, 7f);
            addPopup("OVERDRIVE!", GameEngine.W / 2f, GameEngine.H / 2f - 16f, C_DANGER, 1.5f);
        }
        // match point
        int maxScore = Math.max(e.sh, e.sg);
        if (e.winner == 0 && maxScore == GameEngine.WIN_SCORE - 1 && prevMaxScore < GameEngine.WIN_SCORE - 1) {
            play(9);
            addPopup(S.t("g_matchpoint") + "!", GameEngine.W / 2f, GameEngine.H / 2f - 12f, C_FREEZE, 1.4f);
        }
        prevHot = e.hot;
        prevRally = e.rally;
        prevMaxScore = maxScore;
    }

    private void play(int id) {
        if (!cfg.sound) return;
        switch (id) {
            case 0: sfx.hit(); break;
            case 1: sfx.wall(); break;
            case 2: sfx.power(); break;
            case 3: sfx.shield(); break;
            case 4: sfx.score(); break;
            case 5: sfx.win(); break;
            case 6: sfx.smash(); break;
            case 7: sfx.overdrive(); break;
            case 8: sfx.ready(); break;
            case 9: sfx.matchPoint(); break;
            default: sfx.lose(); break;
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
            pop.y -= dt * 14f;
            if (pop.life <= 0) popups.remove(i);
        }
    }

    private void burst(float x, float y, int color, int count, float speed) {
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
                if (host) {
                    e.reset();
                    trail.clear();
                    particles.clear();
                    popups.clear();
                    lastSendNs = 0;
                    guestWaiting = false;
                    localCharge = 0f;
                    aiCharge = 0f;
                } else if (link != null) {
                    link.sendReliable(Protocol.REMATCH);
                    guestWaiting = true;
                }
                return true;
            }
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
            long now = System.nanoTime();
            if (now - lastInputNs > 18_000_000L) {
                lastInputNs = now;
                if (link != null) link.send(Protocol.encodeInput(ax, localCharge));
            }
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
        if (shake > 0) {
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
    }

    private void drawArena(Canvas c) {
        float t = System.currentTimeMillis() / 1000f;
        boolean od = e.overdrive();

        // moving scan line for a live feel
        p.setStyle(Paint.Style.FILL);
        float scanY = (t * 26f) % GameEngine.H;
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
        float pulse = 14f + 1.6f * (float) Math.sin(t * 2.2f);
        p.setColor(od ? 0x33FF5A5A : 0x2235F0FF);
        c.drawCircle(GameEngine.W / 2f, GameEngine.H / 2f, pulse, p);

        // overdrive bumper
        if (od) {
            float br = GameEngine.BUMPER_R + 0.7f * (float) Math.sin(t * 9f);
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
            int a = (int) (e.goalFlash * 90);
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
            float pulse = 0.55f + 0.45f * (float) Math.sin(System.currentTimeMillis() / 90.0);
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
            float r = GameEngine.BALL_R * (1.15f + 0.12f * (float) Math.sin(System.currentTimeMillis() / 70.0));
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
        if (e.ballAlive) trail.addLast(new float[]{e.bx, e.by});
        else trail.clear();
        while (trail.size() > 12) trail.removeFirst();

        p.setStyle(Paint.Style.FILL);
        int i = 0, n = trail.size();
        boolean slowed = e.slow > 0;
        boolean hotBall = e.hot > 0;
        for (float[] pt : trail) {
            float a = (i + 1f) / n;
            if (hotBall) p.setColor(Color.argb((int) (a * 110), 255, 130, 50));
            else if (slowed) p.setColor(Color.argb((int) (a * 70), 190, 170, 255));
            else p.setColor(Color.argb((int) (a * 70), 200, 230, 255));
            c.drawCircle(pt[0], pt[1], GameEngine.BALL_R * a * 0.85f, p);
            i++;
        }
    }

    private void drawPowerup(Canvas c) {
        if (e.pwType == GameEngine.PW_NONE) return;
        float pulse = 1f + 0.12f * (float) Math.sin(System.currentTimeMillis() / 140.0);
        int color = powerColor(e.pwType);
        float r = 4.4f * pulse;
        glowCircle(c, e.pwX, e.pwY, r, color, 0.9f);

        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF0A0C14);
        c.drawCircle(e.pwX, e.pwY, r * 0.62f, p);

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
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTextSize(pop.size * 4.2f * (1f + (1f - pop.life / pop.max) * 0.25f));
            tp.setColor(Color.argb((int) (a * 255), Color.red(pop.color), Color.green(pop.color), Color.blue(pop.color)));
            c.drawText(pop.text, pop.x, pop.y, tp);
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

        float pop = 1f + 0.35f * scorePop;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setColor(myColor);
        tp.setTextSize(base * 0.9f);
        c.drawText(S.t("g_you"), base * 0.9f, top, tp);
        tp.setTextSize(base * 1.9f * pop);
        c.drawText(String.valueOf(myScore), base * 0.9f, top + base * 1.7f, tp);

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(oppColor);
        tp.setTextSize(base * 0.9f);
        c.drawText(S.t("g_opp"), w - base * 0.9f, top, tp);
        tp.setTextSize(base * 1.9f * pop);
        c.drawText(String.valueOf(oppScore), w - base * 0.9f, top + base * 1.7f, tp);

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
        c.drawText(S.f("g_series", mySeries, oppSeries), w / 2f, top + base * 1.05f, tp);

        if (e.rally >= 3 && e.winner == 0) {
            tp.setTextSize(base * 0.72f);
            tp.setColor(e.overdrive() ? C_SMASH : 0xFFE0E8FF);
            c.drawText(S.f("g_rally", e.rally), w / 2f, top + base * 1.68f, tp);
        }

        if (latencyMs >= 0 && !cfg.practice && e.winner == 0) {
            int col = latencyMs < 60 ? 0xFF7CFF6B : (latencyMs < 140 ? 0xFFFFD23F : 0xFFFF5A5A);
            tp.setTextSize(base * 0.6f);
            tp.setColor(col);
            c.drawText(S.f("g_latency", latencyMs), w / 2f, top + base * 2.3f, tp);
        }

        // match point banner: compact pill at the very top + pulsing red frame around the arena
        if (e.matchPoint()) {
            float pulse = 0.6f + 0.4f * (float) Math.sin(System.currentTimeMillis() / 160.0);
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
                    c.drawText(S.t("g_ready"), w / 2f + sx, h / 2f + sy + base * 0.4f, tp);
                }
            } else if (goFlash > 0) {
                tp.setTextSize(base * 2.4f * (0.6f + goFlash));
                tp.setColor(Color.argb((int) (255 * Math.min(1f, goFlash * 2.2f)), 255, 255, 255));
                c.drawText("GO!", w / 2f + sx, h / 2f + sy + base * 0.6f, tp);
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
}
