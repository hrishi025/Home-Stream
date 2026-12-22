package com.homestream;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

final class ServerStats {
    private static final long ACTIVE_WINDOW_MS = 120_000;
    private static final long REPLAY_GAP_MS = 30_000;

    private static final AtomicLong BYTES = new AtomicLong();
    private static final AtomicInteger PLAYS = new AtomicInteger();
    private static final AtomicInteger STREAMS = new AtomicInteger();
    private static final Map<String, Long> DEVICES = new ConcurrentHashMap<>();
    private static volatile String lastTitle = "";
    private static volatile String lastDevice = "";
    private static volatile long lastPlayedAt;

    private ServerStats() {
    }

    static void reset() {
        BYTES.set(0);
        PLAYS.set(0);
        STREAMS.set(0);
        DEVICES.clear();
        lastTitle = "";
        lastDevice = "";
        lastPlayedAt = 0;
    }

    static void seen(String address) {
        if (address != null && !address.isEmpty()) {
            DEVICES.put(address, System.currentTimeMillis());
        }
    }

    static synchronized void streamStarted(String address, String title, boolean fromStart) {
        long now = System.currentTimeMillis();
        String name = title == null ? "" : title;
        STREAMS.incrementAndGet();
        seen(address);
        if (fromStart && (!name.equals(lastTitle) || now - lastPlayedAt > REPLAY_GAP_MS)) {
            PLAYS.incrementAndGet();
        }
        lastTitle = name;
        lastDevice = address == null ? "" : address;
        lastPlayedAt = now;
    }

    static void addBytes(long count) {
        BYTES.addAndGet(count);
    }

    static void streamEnded() {
        STREAMS.decrementAndGet();
        lastPlayedAt = System.currentTimeMillis();
    }

    static long bytes() {
        return BYTES.get();
    }

    static int plays() {
        return PLAYS.get();
    }

    static int activeStreams() {
        return Math.max(0, STREAMS.get());
    }

    static int devicesSeen() {
        return DEVICES.size();
    }

    static int activeDevices() {
        long cutoff = System.currentTimeMillis() - ACTIVE_WINDOW_MS;
        int count = 0;
        for (long seen : DEVICES.values()) {
            if (seen >= cutoff) {
                count++;
            }
        }
        return count;
    }

    static String lastTitle() {
        return lastTitle;
    }

    static String lastDevice() {
        return lastDevice;
    }

    static long lastPlayedAt() {
        return lastPlayedAt;
    }
}
