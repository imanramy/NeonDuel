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
import java.util.ArrayDeque;
import java.util.UUID;

/**
 * Bluetooth Classic (RFCOMM) link. One side hosts a server socket, the other connects.
 * All callbacks are delivered on the main thread.
 *
 * Threading (N1/N2/N3):
 *  - socket writes happen on a dedicated writer thread; the main thread only enqueues text
 *  - reliable lines (HELLO, rematch, pause, events, pings) go through a FIFO queue so none are lost
 *  - high-frequency "latest" lines (state / input) keep only the newest version
 *  - nothing can be sent on the main thread, and sendReliable never sleeps
 *  - connect() registers the pending socket before connecting, so close() can cancel it
 *  - every connection has a generation number: sockets, threads and queued callbacks of an old
 *    connection can never affect a newer one or revive a closed link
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
    private static final int MAX_RELIABLE = 64;
    private static final int MAX_DROPPABLE = 32;
    private static final long CONNECT_TIMEOUT_MS = 12_000L;

    public interface Listener {
        void onConnected(String peerName);
        void onLine(String line);
        void onDisconnected(String reason);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object sync = new Object();
    private final Object qLock = new Object();
    private final ArrayDeque<String> reliable = new ArrayDeque<>();
    private final ArrayDeque<String> droppable = new ArrayDeque<>();

    private volatile int gen = 0;               // guarded by sync (volatile for cheap reads)
    private volatile boolean active = false;
    private volatile BluetoothSocket socket;
    private volatile BluetoothSocket connecting;
    private volatile BluetoothServerSocket serverSocket;
    private volatile BufferedWriter out;        // only the writer thread writes to it
    private volatile Listener listener;

    private String latest;
    private boolean latestDue;
    private boolean writerStarted;

    public void setListener(Listener l) { this.listener = l; }

    private Runnable connectTimeout;

    public void host(final BluetoothAdapter adapter) {
        final int myGen;
        final BluetoothServerSocket old;
        final BluetoothSocket oldSock;
        synchronized (sync) {
            myGen = ++gen;
            active = true;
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
                    if (myGen != gen) { closeQuietly(ss); return; }
                    serverSocket = ss;
                }
                BluetoothSocket s = ss.accept();
                synchronized (sync) {
                    if (myGen != gen) { closeQuietly(s); return; }
                    serverSocket = null;
                }
                closeQuietly(ss);
                attach(s, myGen);
            } catch (IOException e) {
                if (isCurrent(myGen)) {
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
            myGen = ++gen;
            active = true;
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
                    if (myGen != gen) { closeQuietly(s); return; }
                    connecting = s;          // visible to close() before the blocking connect
                }
                startConnectTimeout(s, myGen);
                s.connect();
                cancelConnectTimeout();
                synchronized (sync) {
                    connecting = null;
                    if (myGen != gen) { closeQuietly(s); return; }
                }
                attach(s, myGen);
            } catch (IOException e) {
                cancelConnectTimeout();
                closeQuietly(s);
                synchronized (sync) { if (connecting == s) connecting = null; }
                if (isCurrent(myGen)) notifyDisconnected(myGen, S.t("bt_connect_failed"));
            }
        }, "bt-connect").start();
    }

    private void startConnectTimeout(final BluetoothSocket s, final int myGen) {
        connectTimeout = () -> {
            synchronized (sync) {
                if (myGen != gen || connecting != s) return;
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

    private boolean isCurrent(int myGen) {
        synchronized (sync) { return myGen == gen && active; }
    }

    private void closeServerSocket(int myGen) {
        BluetoothServerSocket ss;
        synchronized (sync) {
            if (myGen != gen) return;
            ss = serverSocket;
            serverSocket = null;
        }
        closeQuietly(ss);
    }

    private void attach(final BluetoothSocket s, final int myGen) throws IOException {
        synchronized (sync) {
            if (myGen != gen) { closeQuietly(s); return; }
            socket = s;
            out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
            synchronized (qLock) {
                reliable.clear();
                droppable.clear();
                latest = null;
                latestDue = false;
            }
            if (!writerStarted) {
                writerStarted = true;
            }
        }
        startWriter(myGen);
        final String name = safeName(s.getRemoteDevice());
        main.post(() -> {
            if (isCurrent(myGen) && listener != null) listener.onConnected(name);
        });

        String reason = S.t("bt_disconnected");
        StringBuilder sb = new StringBuilder(128);
        boolean overlong = false;
        try {
            // Bounded line reader: a misbehaving/hostile peer must not be able to grow one line
            // without limit and run the app out of memory.
            InputStreamReader in = new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8);
            int ch;
            while (active && myGen == gen) {
                ch = in.read();
                if (ch == -1) break;
                if (ch == '\r') continue;
                if (ch == '\n') {
                    if (!overlong && sb.length() > 0) {
                        final String msg = sb.toString();
                        main.post(() -> {
                            if (isCurrent(myGen) && listener != null) listener.onLine(msg);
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
        synchronized (qLock) {
            latestDue = false;
            reliable.clear();
            droppable.clear();
        }
        qLock.notifyAll();
        closeQuietly(s);
        synchronized (sync) {
            if (myGen == gen) {
                socket = null;
                out = null;
            }
        }
        notifyDisconnected(myGen, reason);
    }

    private void startWriter(final int myGen) {
        Thread t = new Thread(() -> {
            while (true) {
                String line;
                BufferedWriter w;
                synchronized (sync) {
                    if (myGen != gen) return;
                    w = out;
                }
                if (w == null) return;
                synchronized (qLock) {
                    while (active && myGen == gen && reliable.isEmpty() && droppable.isEmpty() && !latestDue) {
                        try { qLock.wait(120); } catch (InterruptedException ignored) { return; }
                    }
                    if (!active || myGen != gen) return;
                    if (!reliable.isEmpty()) line = reliable.pollFirst();
                    else if (!droppable.isEmpty()) line = droppable.pollFirst();
                    else { line = latest; latestDue = false; }
                }
                if (line == null) continue;
                try {
                    synchronized (sync) {
                        if (myGen != gen || out != w) return;
                    }
                    w.write(line);
                    w.write('\n');
                    w.flush();
                } catch (IOException e) {
                    if (isCurrent(myGen)) notifyDisconnected(myGen, S.t("bt_send_failed"));
                    return;
                }
            }
        }, "bt-writer");
        t.setDaemon(true);
        t.start();
    }

    /** Queues a line that must not be lost (HELLO, rematch, pause, events, ping). Never blocks. */
    public void sendReliable(String line) {
        if (line == null) return;
        synchronized (qLock) {
            if (reliable.size() >= MAX_RELIABLE) reliable.pollFirst();   // bounded; oldest dropped
            reliable.addLast(line);
            qLock.notifyAll();
        }
    }

    /** Queues a droppable line (heartbeat echo). Dropped when the queue is full. */
    public void sendDroppable(String line) {
        if (line == null) return;
        synchronized (qLock) {
            if (droppable.size() >= MAX_DROPPABLE) droppable.pollFirst();
            droppable.addLast(line);
            qLock.notifyAll();
        }
    }

    /** Offers the newest state/input line; older unsent versions are replaced (latest-only). */
    public void offerLatest(String line) {
        if (line == null) return;
        synchronized (qLock) {
            latest = line;
            latestDue = true;
            qLock.notifyAll();
        }
    }

    public boolean isConnected() {
        BluetoothSocket s = socket;
        return active && s != null && s.isConnected();
    }

    public void close() {
        BluetoothSocket s, c;
        BluetoothServerSocket ss;
        synchronized (sync) {
            gen++;                  // invalidates every thread / queued callback of this connection
            active = false;
            s = socket;
            c = connecting;
            ss = serverSocket;
            socket = null;
            connecting = null;
            serverSocket = null;
            out = null;
        }
        cancelConnectTimeout();
        synchronized (qLock) {
            reliable.clear();
            droppable.clear();
            latest = null;
            latestDue = false;
        }
        qLock.notifyAll();
        closeQuietly(s);
        closeQuietly(c);
        closeQuietly(ss);
    }

    private void notifyDisconnected(final int myGen, final String reason) {
        main.post(() -> {
            synchronized (sync) {
                if (myGen != gen || !active) return;
                active = false;
                gen++;              // a disconnect ends this connection; late callbacks are ignored
            }
            if (listener != null) listener.onDisconnected(reason);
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
