package com.hermes.duel;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Bluetooth game session logic on top of {@link BtLink}: handshake, reliable events / input
 * dispatch, two-way heartbeat + timeout (N4), latency measurement with elapsedRealtime (N7) and
 * pause/resume notifications. Keeps all connection logic out of the Activity (X16).
 */
public class LinkSession implements BtLink.Listener {

    public interface Callback {
        void onConnected(String peerName);
        void onDisconnected(String reason);
        void onVersionMismatch(String peerVersion);
        void onStateLine(String line);
        void onEventsLine(String line);
        void onInputLine(String line);
        void onRematchRequest();
        void onPeerPause(boolean paused);
        void onPeerSilent(boolean silent);
        void onLatency(int rttMs);
        void onTimeout();
    }

    private static final long HB_PERIOD_MS = 250L;
    private static final long SILENT_MS = 4000L;
    private static final long DEAD_MS = 12000L;

    private final BtLink link;
    private final boolean host;
    private final Callback cb;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean started, stopped, silent, timedOut;
    private long lastPeerRxMs;

    public LinkSession(BtLink link, boolean host, Callback cb) {
        this.link = link;
        this.host = host;
        this.cb = cb;
        link.setListener(this);
    }

    public void start() {
        started = true;
        stopped = false;
        lastPeerRxMs = SystemClock.elapsedRealtime();
        handler.removeCallbacks(beat);
        handler.postDelayed(beat, HB_PERIOD_MS);
    }

    public void stop() {
        stopped = true;
        started = false;
        handler.removeCallbacks(beat);
    }

    public void sendHello() { link.sendReliable(Protocol.HELLO); }

    public void requestRematch() { link.sendReliable(Protocol.REMATCH); }

    public void sendPaused(boolean paused) {
        link.sendReliable(paused ? Protocol.PAUSE : Protocol.RESUME);
    }

    public boolean isHost() { return host; }

    private final Runnable beat = new Runnable() {
        @Override public void run() {
            if (stopped || !started) return;
            long now = SystemClock.elapsedRealtime();
            if (link.isConnected()) {
                // heartbeat: every side pings; the peer echoes, so liveness is checked both ways
                link.sendDroppable(Protocol.encodePing(now));
                if (now - lastPeerRxMs > SILENT_MS && !silent) {
                    silent = true;
                    cb.onPeerSilent(true);
                }
                if (now - lastPeerRxMs > DEAD_MS && !timedOut) {
                    timedOut = true;
                    cb.onTimeout();
                    return;
                }
            }
            handler.postDelayed(this, HB_PERIOD_MS);
        }
    };

    @Override public void onConnected(String peerName) {
        if (stopped) return;
        lastPeerRxMs = SystemClock.elapsedRealtime();
        cb.onConnected(peerName);
    }

    @Override public void onLine(String line) {
        if (stopped || line == null) return;
        lastPeerRxMs = SystemClock.elapsedRealtime();
        if (silent) {
            silent = false;
            timedOut = false;
            cb.onPeerSilent(false);
        }
        if (line.startsWith(Protocol.PING_PREFIX)) {
            // echo the peer's payload verbatim: it is the peer's clock
            try {
                long payload = Protocol.decodePing(line);
                link.sendDroppable(Protocol.encodeEcho(payload));
            } catch (Exception ignored) {}
            return;
        }
        if (line.startsWith(Protocol.ECHO_PREFIX)) {
            try {
                long payload = Protocol.decodeEcho(line);
                long now = SystemClock.elapsedRealtime();
                long rtt = now - payload;
                if (rtt >= 0 && rtt < 5000) cb.onLatency((int) rtt);
            } catch (Exception ignored) {}
            return;
        }
        if (line.startsWith("HELLO")) {
            String v = line.trim().substring(5).trim();
            if (!Protocol.VERSION.equals(v)) cb.onVersionMismatch(v);
            return;
        }
        if (line.startsWith(Protocol.STATE_PREFIX)) { cb.onStateLine(line); return; }
        if (line.startsWith(Protocol.EVENTS_PREFIX)) { cb.onEventsLine(line); return; }
        if (line.startsWith(Protocol.INPUT_PREFIX)) { cb.onInputLine(line); return; }
        String t = line.trim();
        if (Protocol.REMATCH.equals(t)) { cb.onRematchRequest(); return; }
        if (Protocol.PAUSE.equals(t)) { cb.onPeerPause(true); return; }
        if (Protocol.RESUME.equals(t)) { cb.onPeerPause(false); }
    }

    @Override public void onDisconnected(String reason) {
        handler.removeCallbacks(beat);
        started = false;
        if (stopped) return;
        cb.onDisconnected(reason);
    }
}
