package com.hermes.duel;

import java.util.ArrayDeque;

/**
 * Connection state + send queues for {@link BtLink}. Pure Java (no Android imports) so close(),
 * disconnect and queue behaviour are JVM-testable.
 *
 * All queue mutations and notifyAll() calls happen inside this object's monitor. Every connection
 * attempt gets a generation number from begin(); close() and disconnect(gen) both advance the
 * generation, clear the queues and make every older generation stale, so late callbacks or
 * queued lines from a dead connection can never leak into a newer one.
 */
public final class LinkState {

    public static final int MAX_RELIABLE = 64;
    public static final int MAX_DROPPABLE = 32;

    private final Object lock = new Object();
    private int gen = 0;
    private boolean active = false;
    private boolean attached = false;
    private final ArrayDeque<String> reliable = new ArrayDeque<>();
    private final ArrayDeque<String> droppable = new ArrayDeque<>();
    private String latest;
    private boolean latestDue;

    /** Starts a new connection attempt and returns its generation number. */
    public int begin() {
        synchronized (lock) {
            gen++;
            active = true;
            attached = false;
            clearQueues();
            lock.notifyAll();
            return gen;
        }
    }

    public boolean isCurrent(int myGen) {
        synchronized (lock) { return myGen == gen && active; }
    }

    public boolean isActive() {
        synchronized (lock) { return active; }
    }

    public boolean isAttached() {
        synchronized (lock) { return attached; }
    }

    /** Marks the socket of generation myGen as attached (writer/reader may start). */
    public void attach(int myGen) {
        synchronized (lock) {
            if (myGen != gen) return;
            attached = true;
            clearQueues();
        }
    }

    /** User-initiated close: invalidates the current generation and drops everything queued. */
    public void close() {
        synchronized (lock) {
            gen++;
            active = false;
            attached = false;
            clearQueues();
            lock.notifyAll();
        }
    }

    /**
     * Peer/socket disconnect for generation myGen. Returns true exactly once for the live
     * connection (the caller then delivers onDisconnected); false for stale/duplicate calls.
     */
    public boolean disconnect(int myGen) {
        synchronized (lock) {
            if (myGen != gen || !active) return false;
            gen++;
            active = false;
            attached = false;
            clearQueues();
            lock.notifyAll();
            return true;
        }
    }

    private void clearQueues() {
        reliable.clear();
        droppable.clear();
        latest = null;
        latestDue = false;
    }

    /** Reliable FIFO line; ignored when there is no live connection. */
    public void offerReliable(String line) {
        if (line == null) return;
        synchronized (lock) {
            if (!active) return;
            if (reliable.size() >= MAX_RELIABLE) reliable.pollFirst();
            reliable.addLast(line);
            lock.notifyAll();
        }
    }

    /** Droppable line (heartbeat echo); oldest dropped when the queue is full. */
    public void offerDroppable(String line) {
        if (line == null) return;
        synchronized (lock) {
            if (!active) return;
            if (droppable.size() >= MAX_DROPPABLE) droppable.pollFirst();
            droppable.addLast(line);
            lock.notifyAll();
        }
    }

    /** Latest-only line: replaces any unsent previous version. */
    public void offerLatest(String line) {
        if (line == null) return;
        synchronized (lock) {
            if (!active) return;
            latest = line;
            latestDue = true;
            lock.notifyAll();
        }
    }

    /**
     * Waits up to waitMs for the next line of generation myGen: reliable first, then droppable,
     * then the latest line. Returns null on timeout or once the generation is stale/closed.
     */
    public String next(long waitMs, int myGen) {
        synchronized (lock) {
            long deadline = System.currentTimeMillis() + waitMs;
            while (active && myGen == gen && attached
                    && reliable.isEmpty() && droppable.isEmpty() && !latestDue) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) return null;
                try {
                    lock.wait(remain);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            if (!active || myGen != gen || !attached) return null;
            if (!reliable.isEmpty()) return reliable.pollFirst();
            if (!droppable.isEmpty()) return droppable.pollFirst();
            if (latestDue) {
                latestDue = false;
                return latest;
            }
            return null;
        }
    }

    public int reliableSize() { synchronized (lock) { return reliable.size(); } }

    public int droppableSize() { synchronized (lock) { return droppable.size(); } }

    public boolean hasLatest() { synchronized (lock) { return latestDue; } }
}
