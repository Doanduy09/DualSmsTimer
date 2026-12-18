package com.doanduy.dualsms;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Calendar;

public final class SchedulerLogicTest {
    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        testNtpTimestampEncodingRoundTrip();
        testNtpOffsetAndRttFormula();
        testMockUdpSntpServerEndToEnd();
        testSingleSecondWindowCheck();
        testNextTargetEpochRollover();
        testSubMillisecondSpinPrecision();
        System.out.println("ALL LAB TESTS PASSED: " + passed + " assertions verified (0 errors).");
    }

    private static void testMockUdpSntpServerEndToEnd() throws Exception {
        final long simulatedSkewMs = 240L;
        try (DatagramSocket server = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            int port = server.getLocalPort();
            Thread srvThread = new Thread(() -> {
                try {
                    byte[] buf = new byte[48];
                    DatagramPacket req = new DatagramPacket(buf, buf.length);
                    server.receive(req);
                    long rxTime = System.currentTimeMillis() + simulatedSkewMs;
                    byte[] resp = new byte[48];
                    resp[0] = 0x1C; // Mode 4 Server
                    resp[1] = 1;    // Stratum 1
                    System.arraycopy(buf, 40, resp, 24, 8); // Originate = Transmit
                    NtpTimeSync.writeTimestamp(resp, 32, rxTime);
                    NtpTimeSync.writeTimestamp(resp, 40, rxTime + 2L);
                    DatagramPacket out = new DatagramPacket(resp, resp.length, req.getAddress(), req.getPort());
                    server.send(out);
                } catch (Exception ignored) {}
            });
            srvThread.setDaemon(true);
            srvThread.start();

            NtpTimeSync.SyncResult res = NtpTimeSync.querySingleServer("127.0.0.1", port, null, 1000);
            assertTrue(res.ok, "Mock SNTP UDP query must succeed: " + res.error);
            assertTrue(Math.abs(res.offsetMs - simulatedSkewMs) <= 25L,
                "Mock SNTP measured offset=" + res.offsetMs + "ms (expected ~240ms)");
            assertTrue(res.rttMs >= 0L && res.rttMs <= 50L,
                "Mock SNTP loopback RTT=" + res.rttMs + "ms");
        }
    }

    private static void testNtpTimestampEncodingRoundTrip() {
        byte[] buf = new byte[48];
        long sampleMs = 1766071200123L;
        NtpTimeSync.writeTimestamp(buf, 40, sampleMs);
        long decoded = NtpTimeSync.readTimestamp(buf, 40);
        long diff = Math.abs(decoded - sampleMs);
        assertTrue(diff <= 1L, "NTP timestamp round-trip diff=" + diff + "ms (expected <= 1ms)");
    }

    private static void testNtpOffsetAndRttFormula() {
        // Local clock is 150ms BEHIND server, symmetric 20ms one-way delay (40ms RTT)
        // t1 = 1000, arrives server at 1000 + 150 + 20 = 1170 (t2)
        // server replies at 1175 (t3), arrives client at 1175 - 150 + 20 = 1045 (t4)
        long offset = NtpTimeSync.computeOffsetMs(1000L, 1170L, 1175L, 1045L);
        long rtt = NtpTimeSync.computeRttMs(1000L, 1170L, 1175L, 1045L);
        assertTrue(offset == 150L, "Expected +150ms offset, got " + offset);
        assertTrue(rtt == 40L, "Expected 40ms RTT, got " + rtt);

        // Local clock is 90ms AHEAD of server, symmetric 20ms one-way delay
        // t1=2000 (true 1910), arrives t2=1930, replies t3=1935, arrives true 1955 -> local t4=2045
        long offsetAhead = NtpTimeSync.computeOffsetMs(2000L, 1930L, 1935L, 2045L);
        assertTrue(offsetAhead == -90L, "Expected -90ms offset, got " + offsetAhead);
    }

    private static void testSingleSecondWindowCheck() {
        assertTrue(ScheduleStore.fitsWithinSingleSecondWindow(80, 0), "80ms + 0ms must fit");
        assertTrue(ScheduleStore.fitsWithinSingleSecondWindow(80, 120), "80ms + 120ms must fit");
        assertTrue(ScheduleStore.fitsWithinSingleSecondWindow(100, 750), "100ms + 750ms boundary must fit");
        assertTrue(!ScheduleStore.fitsWithinSingleSecondWindow(200, 700), "200ms + 700ms = 900ms must warn");
        assertTrue(!ScheduleStore.fitsWithinSingleSecondWindow(-1, 0), "Negative offset must fail");
    }

    private static void testNextTargetEpochRollover() {
        Calendar base = Calendar.getInstance();
        base.set(2026, Calendar.DECEMBER, 18, 22, 30, 0);
        base.set(Calendar.MILLISECOND, 0);
        long now = base.getTimeInMillis();

        // Future time same day: 22:30:15
        long sameDay = ScheduleStore.computeNextTargetEpochMs(now, 22, 30, 15);
        assertTrue(sameDay - now == 15000L, "Future time same day must be +15000ms, got " + (sameDay - now));

        // Past time today: 09:00:00 -> rolls to next day 09:00:00
        long nextDay = ScheduleStore.computeNextTargetEpochMs(now, 9, 0, 0);
        Calendar check = Calendar.getInstance();
        check.setTimeInMillis(nextDay);
        assertTrue(check.get(Calendar.DAY_OF_MONTH) == 19, "Past time must roll to Dec 19");
        assertTrue(check.get(Calendar.HOUR_OF_DAY) == 9, "Hour must be 9");
        assertTrue(check.get(Calendar.MINUTE) == 0 && check.get(Calendar.SECOND) == 0, "MM:SS must be 00:00");
        assertTrue(check.get(Calendar.MILLISECOND) == 0, "Millisecond base must be .000");
    }

    private static void testSubMillisecondSpinPrecision() {
        long target = System.currentTimeMillis() + 65L;
        while (true) {
            long rem = target - System.currentTimeMillis();
            if (rem <= 0L) {
                break;
            }
            if (rem > 12L) {
                try {
                    Thread.sleep(1L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } else {
                Thread.onSpinWait();
            }
        }
        long actual = System.currentTimeMillis();
        long jitter = Math.abs(actual - target);
        assertTrue(jitter <= 3L, "Precision timer jitter=" + jitter + "ms (expected <= 3ms)");
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("TEST FAILED: " + msg);
        }
        passed++;
    }
}
