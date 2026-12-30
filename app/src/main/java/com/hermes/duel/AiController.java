package com.hermes.duel;

import java.util.Random;

/**
 * Solo practice opponent. Pure Java (no Android imports) so the behaviour is testable on the JVM.
 * Movement uses the real frame delta, not a fixed per-frame amount, so difficulty does not depend
 * on the device frame rate.
 */
public final class AiController {

    private static final long[] THINK_NS = {260_000_000L, 170_000_000L, 100_000_000L};
    private static final float[] ERR = {34f, 22f, 10f};
    private static final float[] SPD = {0.55f, 0.72f, 0.95f};
    private static final float[] LEAD = {0f, 4f, 8f};

    private final Random rnd;
    private long thinkNs = 0;
    private float targetX = GameEngine.W / 2f;
    private float error = 0f;
    private float charge = 0f;

    public AiController() { this(new Random()); }

    public AiController(Random random) { this.rnd = random; }

    public void reset() {
        thinkNs = 0;
        targetX = GameEngine.W / 2f;
        error = 0f;
        charge = 0f;
    }

    public float targetX() { return targetX; }

    public float charge() { return charge; }

    public void clearCharge() { charge = 0f; }

    /** Moves the guest paddle target and updates the AI charge. Call once per frame on the host. */
    public void update(GameEngine e, float dt, int level, long nowNs) {
        if (dt <= 0f) return;
        int lv = Math.max(0, Math.min(2, level));
        if (nowNs - thinkNs > THINK_NS[lv] || nowNs < thinkNs) {
            thinkNs = nowNs;
            error = (rnd.nextFloat() - 0.5f) * ERR[lv];
            float lead = e.vy < 0 ? LEAD[lv] : 0f;
            targetX = GameEngine.clamp(e.bx + error + lead, 12f, GameEngine.W - 12f);
        }
        float half = e.paddleW(false) / 2f;
        targetX = GameEngine.clamp(targetX, half, GameEngine.W - half);
        float step = GameEngine.PADDLE_SPEED * SPD[lv] * dt;
        e.targetG = GameEngine.approach(e.targetG, targetX, step);

        // AI charge: only when the ball is coming and the difficulty allows it
        boolean want = e.ballAlive && e.vy < 0 && e.by > 40f && lv >= 1
                && (lv == 2 || (e.rally % 2 == 0));
        if (want) charge = Math.min(1f, charge + dt / GameEngine.CHARGE_TIME);
        else charge = Math.max(0f, charge - dt * 1.6f);
        e.chargeG = charge;
    }
}
