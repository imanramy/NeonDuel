package com.hermes.duel;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** Tiny procedural sound effects: sine blips written as WAV into cache and played by SoundPool. */
public class Sfx {

    private static final int RATE = 22050;

    private SoundPool pool;
    private int sHit, sWall, sScore, sWin, sPower, sLose, sShield, sSmash, sOverdrive, sReady, sMatchPoint;
    private boolean ready;

    public void init(Context ctx) {
        try {
            AudioAttributes aa = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            pool = new SoundPool.Builder().setMaxStreams(6).setAudioAttributes(aa).build();

            File dir = new File(ctx.getCacheDir(), "sfx");
            if (!dir.exists() && !dir.mkdirs()) return;

            sHit = load(dir, "hit.wav", synth(70, 660, 990, 0.55f, 6f));
            sWall = load(dir, "wall.wav", synth(45, 300, 220, 0.40f, 8f));
            sScore = load(dir, "score.wav", synth(160, 420, 180, 0.55f, 4f));
            sPower = load(dir, "power.wav", synth(220, 520, 1180, 0.55f, 3f));
            sWin = load(dir, "win.wav", synth(520, 520, 1040, 0.6f, 1.6f));
            sLose = load(dir, "lose.wav", synth(520, 420, 150, 0.55f, 1.6f));
            sShield = load(dir, "shield.wav", synth(120, 260, 620, 0.5f, 5f));
            sSmash = load(dir, "smash.wav", synth(260, 220, 70, 0.8f, 3.2f));
            sOverdrive = load(dir, "overdrive.wav", synth(420, 180, 980, 0.55f, 2.2f));
            sReady = load(dir, "ready.wav", synth(110, 1250, 1850, 0.45f, 7f));
            sMatchPoint = load(dir, "matchpoint.wav", synth(420, 700, 700, 0.5f, 2.4f));
            ready = true;
        } catch (Throwable t) {
            ready = false;
        }
    }

    private int load(File dir, String name, byte[] wav) throws IOException {
        File f = new File(dir, name);
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(wav);
        }
        return pool.load(f.getAbsolutePath(), 1);
    }

    public void hit() { play(sHit, 1f); }
    public void wall() { play(sWall, 0.7f); }
    public void score() { play(sScore, 1f); }
    public void power() { play(sPower, 0.9f); }
    public void win() { play(sWin, 1f); }
    public void lose() { play(sLose, 1f); }
    public void shield() { play(sShield, 0.9f); }
    public void smash() { play(sSmash, 1f); }
    public void overdrive() { play(sOverdrive, 0.85f); }
    public void ready() { play(sReady, 0.7f); }
    public void matchPoint() { play(sMatchPoint, 0.8f); }

    private void play(int id, float vol) {
        if (!ready || id == 0) return;
        try { pool.play(id, vol, vol, 1, 0, 1f); } catch (Throwable ignored) {}
    }

    public void release() {
        if (pool != null) { try { pool.release(); } catch (Throwable ignored) {} }
        ready = false;
    }

    /** Generates a mono 16-bit WAV sweeping from f0 to f1. */
    private static byte[] synth(int ms, float f0, float f1, float vol, float decayPerSec) {
        int n = RATE * ms / 1000;
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        double phase = 0;
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float freq = f0 + (f1 - f0) * t;
            phase += 2 * Math.PI * freq / RATE;
            float env = (float) Math.exp(-decayPerSec * t * ms / 1000f);
            env *= Math.min(1f, i / (RATE * 0.004f));          // 4 ms attack
            env *= Math.min(1f, (n - i) / (RATE * 0.012f));    // 12 ms release
            short s = (short) (Math.sin(phase) * 32000 * vol * env);
            raw.write(s & 0xFF);
            raw.write((s >> 8) & 0xFF);
        }
        byte[] pcm = raw.toByteArray();
        int dataLen = pcm.length;
        int fileLen = 44 + dataLen;
        ByteArrayOutputStream w = new ByteArrayOutputStream(fileLen);
        // NOTE: OutputStream.writeBytes(byte[]) is a Java 11 API that only exists on Android 13+
        // (API 33); using it made init() throw NoSuchMethodError on Android 8-12 and silenced the
        // whole game. write(b, 0, b.length) is available on every supported API level.
        write(w, new byte[]{'R', 'I', 'F', 'F'});
        write(w, le32(fileLen - 8));
        write(w, new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
        write(w, le32(16));
        write(w, new byte[]{1, 0, 1, 0});                     // PCM, mono
        write(w, le32(RATE));
        write(w, le32(RATE * 2));
        write(w, new byte[]{2, 0, 16, 0});
        write(w, new byte[]{'d', 'a', 't', 'a'});
        write(w, le32(dataLen));
        write(w, pcm);
        return w.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, byte[] b) {
        out.write(b, 0, b.length);
    }

    private static byte[] le32(int v) {
        return new byte[]{(byte) (v & 0xFF), (byte) ((v >> 8) & 0xFF),
                (byte) ((v >> 16) & 0xFF), (byte) ((v >> 24) & 0xFF)};
    }
}
