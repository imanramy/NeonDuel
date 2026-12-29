package com.hermes.duel;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Bluetooth Classic (RFCOMM) link. One side hosts a server socket, the other connects.
 * All callbacks are delivered on the main thread.
 */
public class BtLink {

    public static final UUID UUID_SPP =
            UUID.fromString("8ce255c0-200a-11e0-ac64-0800200c9a66");

    public interface Listener {
        void onConnected(String peerName);
        void onLine(String line);
        void onDisconnected(String reason);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile BluetoothSocket socket;
    private volatile BufferedWriter out;
    private volatile boolean running;
    private Listener listener;

    public void setListener(Listener l) { this.listener = l; }

    private volatile BluetoothServerSocket serverSocket;

    public void host(final BluetoothAdapter adapter) {
        running = true;
        new Thread(() -> {
            try {
                serverSocket = adapter.listenUsingRfcommWithServiceRecord("NeonDuel", UUID_SPP);
                BluetoothSocket s = serverSocket.accept();
                closeQuietly(serverSocket);
                serverSocket = null;
                if (!running) { closeQuietly(s); return; }
                attach(s);
            } catch (IOException e) {
                closeQuietly(serverSocket);
                serverSocket = null;
                if (running) notifyDisconnected("اتصال برقرار نشد: " + e.getMessage());
            }
        }, "bt-host").start();
    }

    public void connect(final BluetoothDevice device) {
        running = true;
        new Thread(() -> {
            try {
                BluetoothSocket s = device.createRfcommSocketToServiceRecord(UUID_SPP);
                s.connect();
                if (!running) { closeQuietly(s); return; }
                attach(s);
            } catch (IOException e) {
                if (running) notifyDisconnected("اتصال برقرار نشد. مطمئن شوید طرف مقابل در حالت میزبانی است.");
            }
        }, "bt-connect").start();
    }

    private void attach(final BluetoothSocket s) throws IOException {
        socket = s;
        out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
        BufferedReader in = new BufferedReader(
                new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
        running = true;
        final String name = safeName(s.getRemoteDevice());
        main.post(() -> { if (listener != null) listener.onConnected(name); });

        String line;
        String reason = "ارتباط قطع شد";
        try {
            while (running && (line = in.readLine()) != null) {
                final String msg = line;
                main.post(() -> { if (listener != null) listener.onLine(msg); });
            }
        } catch (IOException e) {
            reason = "ارتباط قطع شد";
        }
        if (running) notifyDisconnected(reason);
        closeQuietly(s);
        socket = null;
        running = false;
    }

    private static String safeName(BluetoothDevice d) {
        try { return d.getName() == null ? "بازیکن" : d.getName(); }
        catch (SecurityException e) { return "بازیکن"; }
    }

    private final Object sendLock = new Object();
    private volatile boolean sending = false;

    /**
     * Sends one line. Returns false if it was dropped because a write was already in flight
     * (used for high-frequency state/input traffic where dropping a frame is harmless).
     */
    public boolean send(String line) {
        final BufferedWriter w = out;
        if (w == null || !running) return false;
        if (sending) return false;
        sending = true;
        try {
            synchronized (sendLock) {
                w.write(line);
                w.write('\n');
                w.flush();
            }
            return true;
        } catch (IOException e) {
            notifyDisconnected("ارسال پیام ناموفق بود");
            return false;
        } finally {
            sending = false;
        }
    }

    /** Sends a line that must not be lost (retries briefly). */
    public void sendReliable(String line) {
        for (int i = 0; i < 40; i++) {
            if (send(line)) return;
            if (!running) return;
            try { Thread.sleep(5); } catch (InterruptedException ignored) { return; }
        }
    }

    public boolean isConnected() { return running && socket != null && socket.isConnected(); }

    public void close() {
        running = false;
        final BluetoothSocket s = socket;
        socket = null;
        out = null;
        closeQuietly(s);
        final BluetoothServerSocket ss = serverSocket;
        serverSocket = null;
        closeQuietly(ss);
    }

    private void notifyDisconnected(final String reason) {
        if (!running) return;
        running = false;
        main.post(() -> { if (listener != null) listener.onDisconnected(reason); });
    }

    private static void closeQuietly(BluetoothServerSocket s) {
        if (s != null) try { s.close(); } catch (IOException ignored) {}
    }

    private static void closeQuietly(BluetoothSocket s) {
        if (s != null) try { s.close(); } catch (IOException ignored) {}
    }
}
