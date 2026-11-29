package com.medical.simulator.ble;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ReconnectBackoffTest {
    @Test
    public void delaysGrowThenStayAtTheCap() {
        ReconnectBackoff b = new ReconnectBackoff();
        long[] expected = {1_000, 2_000, 4_000, 8_000, 15_000, 30_000, 30_000, 30_000};
        for (long e : expected) assertEquals(e, b.nextDelayMs());
        assertEquals(expected.length, b.attempts());
    }

    @Test
    public void resetStartsAgainFromOneSecond() {
        ReconnectBackoff b = new ReconnectBackoff();
        for (int i = 0; i < 10; i++) b.nextDelayMs();
        b.reset();
        assertEquals(0, b.attempts());
        assertEquals(1_000, b.nextDelayMs());
    }
}
