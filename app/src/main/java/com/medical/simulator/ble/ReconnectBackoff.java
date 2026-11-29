package com.medical.simulator.ble;

/**
 * Delay before each automatic reconnect attempt after the Bluetooth link to the Pi was lost: 1, 2, 4, 8, 15 s, then
 * every 30 s. Bounded so a Pi that stays away (out of range, app restarting, Bluetooth off) costs at most one short
 * connect attempt per half minute; quick at first because most drops are a brief range or Pi-side restart.
 */
public final class ReconnectBackoff {
    static final long[] DELAYS_MS = {1_000, 2_000, 4_000, 8_000, 15_000};
    static final long MAX_DELAY_MS = 30_000;

    private int attempt;

    /** Delay before the next attempt; each call moves one step further. */
    public long nextDelayMs() {
        long delay = attempt < DELAYS_MS.length ? DELAYS_MS[attempt] : MAX_DELAY_MS;
        if (attempt < Integer.MAX_VALUE) attempt++;
        return delay;
    }

    /** Attempts scheduled since the last reset. */
    public int attempts() {
        return attempt;
    }

    /** After a successful connection, or when the user connects or disconnects by hand. */
    public void reset() {
        attempt = 0;
    }
}
