package com.hermes.duel;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Bluetooth Classic (RFCOMM) link. One side hosts a server socket, the other connects.
 * All callbacks are delivered on the main thread.
 *
 * Threading (N1/N2/N3):
 *  - socket writes happen on a dedicated writer thread; the main thread only enqueues text
 *  - reliable lines go through a FIFO queue; high-frequency state/input keeps only the latest
 *  - connect() registers the pending socket before connecting, so close() can cancel it
 *  - generation-guarded sockets, threads and callbacks live in {@link LinkState} (JVM-tested)
 */
// Every Bluetooth call here is reached only after MainActivity.hasBtPermissions()/requestBtPermissions()
// has granted BLUETOOTH_CONNECT / BLUETOOTH_SCAN / BLUETOOTH_ADVERTISE (or ACCESS_FINE_LOCATION on
// Android 11-); lint cannot follow that cross-class guard, so MissingPermission is suppressed here.
@SuppressLint("MissingPermission")
public class BtLink {

    public static final UUID UUID_SPP =
            UUID.fromString("8ce255c0-200a-11e0-ac64-0800200c9a66");
    /** Longest line a peer may send; longer lines are dropped instead of buffered. */
    public static final int MAX_LINE = 512;
    private static final long CONNECT_TIMEOUT_MS = 12_000L;

    public interface Listener {
        void onConnected(String peerName);
        void onLine(String line);
        void onDisconnected(String reason);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object sync = new Object();
    private final LinkState state = new LinkState();

    private volatile BluetoothSocket socket;
    private volatile BluetoothSocket connecting;
    private volatile BluetoothServerSocket serverSocket;
    private volatile BufferedWriter out;        // only the writer thread writes to it
    private volatile Listener listener;

    private Runnable connectTimeout;

    public void setListener(Listener l) { this.listener = l; }

    public void host(final BluetoothAdapter adapter) {
        final int myGen;
        final BluetoothServerSocket old;
        final BluetoothSocket oldSock;
        synchronized (sync) {
            myGen = state.begin();
            old = serverSocket;
            serverSocket = null;
            oldSock = socket;
            socket = null;
            connecting = null;
            out = null;
        }
        closeQuietly(old);
        closeQuietly(oldSock);
        new Thread(() -> {
            try {
                BluetoothServerSocket ss = adapter.listenUsingRfcommWithServiceRecord("NeonDuel", UUID_SPP);
                synchronized (sync) {
                    if (!state.isCurrent(myGen)) { closeQuietly(ss); return; }
                    serverSocket = ss;
                }
                BluetoothSocket s = ss.accept();
                synchronized (sync) {
                    if (!state.isCurrent(myGen)) { closeQuietly(s); return; }
                    serverSocket = null;
                }
                closeQuietly(ss);
                attach(s, myGen);
            } catch (IOException e) {
                if (state.isCurrent(myGen)) {
                    closeServerSocket(myGen);
                    notifyDisconnected(myGen, S.f("bt_host_failed", e.getMessage() == null ? "" : e.getMessage()));
                }
            }
        }, "bt-host").start();
    }

    public void connect(final BluetoothDevice device) {
        final int myGen;
        final BluetoothSocket oldSock;
        final BluetoothServerSocket oldServer;
        synchronized (sync) {
            myGen = state.begin();
            oldSock = socket;
            oldServer = serverSocket;
            socket = null;
            serverSocket = null;
            connecting = null;
            out = null;
        }
        closeQuietly(oldSock);
        closeQuietly(oldServer);
        new Thread(() -> {
            BluetoothSocket s = null;
            try {
                s = device.createRfcommSocketToServiceRecord(UUID_SPP);
                synchronized (sync) {
                    if (!state.isCurrent(myGen)) { closeQuietly(s); return; }
                    connecting = s;          // visible to close() before the blocking connect
                }
                startConnectTimeout(s, myGen);
                s.connect();
                cancelConnectTimeout();
                synchronized (sync) {
                    connecting = null;
                    if (!state.isCurrent(myGen)) { closeQuietly(s); return; }
                }
                attach(s, myGen);
            } catch (IOException e) {
                cancelConnectTimeout();
                closeQuietly(s);
                synchronized (sync) { if (connecting == s) connecting = null; }
                if (state.isCurrent(myGen)) notifyDisconnected(myGen, S.t("bt_connect_failed"));
            }
        }, "bt-connect").start();
    }

    private void startConnectTimeout(final BluetoothSocket s, final int myGen) {
        connectTimeout = () -> {
            if (!state.isCurrent(myGen)) return;
            synchronized (sync) {
                if (connecting != s) return;
            }
            closeQuietly(s);
        };
        main.postDelayed(connectTimeout, CONNECT_TIMEOUT_MS);
    }

    private void cancelConnectTimeout() {
        if (connectTimeout != null) {
            main.removeCallbacks(connectTimeout);
            connectTimeout = null;
        }
    }

    private void closeServerSocket(int myGen) {
        BluetoothServerSocket ss;
        synchronized (sync) {
            if (!state.isCurrent(myGen)) return;
            ss = serverSocket;
            serverSocket = null;
        }
        closeQuietly(ss);
    }

    private void attach(final BluetoothSocket s, final int myGen) throws IOException {
        synchronized (sync) {
            if (!state.isCurrent(myGen)) { closeQuietly(s); return; }
            socket = s;
            out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
            state.attach(myGen);
        }
        startWriter(myGen);
        final String name = safeName(s.getRemoteDevice());
        main.post(() -> {
            if (state.isCurrent(myGen) && listener != null) listener.onConnected(name);
        });

        String reason = S.t("bt_disconnected");
        StringBuilder sb = new StringBuilder(128);
        boolean overlong = false;
        try {
            // Bounded line reader: a misbehaving/hostile peer must not be able to grow one line
            // without limit and run the app out of memory.
            InputStreamReader in = new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8);
            int ch;
            while (state.isCurrent(myGen)) {
                ch = in.read();
                if (ch == -1) break;
                if (ch == '\r') continue;
                if (ch == '\n') {
                    if (!overlong && sb.length() > 0) {
                        final String msg = sb.toString();
                        main.post(() -> {
                            if (state.isCurrent(myGen) && listener != null) listener.onLine(msg);
                        });
                    }
                    sb.setLength(0);
                    overlong = false;
                    continue;
                }
                if (overlong) continue;
                if (sb.length() >= MAX_LINE) {
                    sb.setLength(0);
                    overlong = true;   // drop the rest of this line
                    continue;
                }
                sb.append((char) ch);
            }
        } catch (IOException e) {
            reason = S.t("bt_disconnected");
        }
        closeQuietly(s);
        synchronized (sync) {
            if (state.isCurrent(myGen)) {
                socket = null;
                out = null;
            }
        }
        notifyDisconnected(myGen, reason);
    }

    private void startWriter(final int myGen) {
        Thread t = new Thread(() -> {
            while (true) {
                if (!state.isCurrent(myGen)) return;
                BufferedWriter w = out;
                if (w == null) return;
                String line = state.next(120, myGen);
                if (line == null) {
                    if (!state.isCurrent(myGen)) return;
                    continue;
                }
                try {
                    synchronized (sync) {
                        if (!state.isCurrent(myGen) || out != w) return;
                    }
                    w.write(line);
                    w.write('\n');
                    w.flush();
                } catch (IOException e) {
                    if (state.isCurrent(myGen)) notifyDisconnected(myGen, S.t("bt_send_failed"));
                    return;
                }
            }
        }, "bt-writer");
        t.setDaemon(true);
        t.start();
    }

    /** Queues a line that must not be lost (HELLO, rematch, pause, events, ping). Never blocks. */
    public void sendReliable(String line) { state.offerReliable(line); }

    /** Queues a droppable line (heartbeat echo). Dropped when the queue is full. */
    public void sendDroppable(String line) { state.offerDroppable(line); }

    /** Offers the newest state/input line; older unsent versions are replaced (latest-only). */
    public void offerLatest(String line) { state.offerLatest(line); }

    public boolean isConnected() {
        BluetoothSocket s = socket;
        return state.isAttached() && s != null && s.isConnected();
    }

    public void close() {
        state.close();
        BluetoothSocket s, c;
        BluetoothServerSocket ss;
        synchronized (sync) {
            s = socket;
            c = connecting;
            ss = serverSocket;
            socket = null;
            connecting = null;
            serverSocket = null;
            out = null;
        }
        cancelConnectTimeout();
        closeQuietly(s);
        closeQuietly(c);
        closeQuietly(ss);
    }

    private void notifyDisconnected(final int myGen, final String reason) {
        main.post(() -> {
            // disconnect() returns true exactly once for the live connection; stale generations
            // and duplicate disconnects are ignored, so onDisconnected fires at most once
            if (state.disconnect(myGen) && listener != null) listener.onDisconnected(reason);
        });
    }

    private static String safeName(BluetoothDevice d) {
        try { return d.getName() == null ? S.t("player") : d.getName(); }
        catch (SecurityException e) { return S.t("player"); }
    }

    private static void closeQuietly(BluetoothServerSocket s) {
        if (s != null) try { s.close(); } catch (IOException ignored) {}
    }

    private static void closeQuietly(BluetoothSocket s) {
        if (s != null) try { s.close(); } catch (IOException ignored) {}
    }
}
