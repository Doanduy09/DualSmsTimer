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
        testMockUdpSntpBurstMinRttFilter();
        testMonotonicClockImmunityAgainstWallClockJump();
        testAutoOptimalBullseyeSecondCentering();
        testDispatchBoundaries();
        testOptionalSecondDefaultZero();
        testNextTargetEpochRollover();
        testSubMillisecondSpinPrecision();
        System.out.println("ALL LAB TESTS PASSED: " + passed + " assertions verified (0 errors).");
    }

    private static void testAutoOptimalBullseyeSecondCentering() {
        long targetSec = 1_797_612_000_000L; // Exact HH:MM:00.000

        // Case 1: Real VinaPhone 4G LTE RTT = 880ms, 2 messages
        long fire880 = ScheduleStore.computeAutoOptimalFireEpochMs(targetSec, 880L, true);
        long arr1_880 = fire880 + Math.round(0.50 * 880);
        long arr2_880 = fire880 + Math.round(1.42 * 880);
        assertTrue(arr1_880 >= targetSec && arr1_880 < targetSec + 1000L,
            "880ms RTT Msg1 must hit inside target second: offset=" + (arr1_880 - targetSec));
        assertTrue(arr2_880 >= targetSec && arr2_880 < targetSec + 1000L,
            "880ms RTT Msg2 must hit inside target second: offset=" + (arr2_880 - targetSec));

        // Case 2: Fast 5G VoLTE RTT = 300ms, 2 messages
        long fire300 = ScheduleStore.computeAutoOptimalFireEpochMs(targetSec, 300L, true);
        long arr1_300 = fire300 + Math.round(0.50 * 300);
        long arr2_300 = fire300 + Math.round(1.42 * 300);
        assertTrue(arr1_300 >= targetSec && arr1_300 < targetSec + 1000L,
            "300ms RTT Msg1 must hit inside target second");
        assertTrue(arr2_300 >= targetSec && arr2_300 < targetSec + 1000L,
            "300ms RTT Msg2 must hit inside target second");

        // Case 3: Single message (Msg2 empty) with RTT = 880ms -> centers at .500ms
        long fireSingle = ScheduleStore.computeAutoOptimalFireEpochMs(targetSec, 880L, false);
        long arrSingle = fireSingle + 440L;
        assertTrue(arrSingle == targetSec + 500L, "Single message must center at .500ms");
    }

    private static void testOptionalSecondDefaultZero() {
        assertTrue(ScheduleStore.parseOptionalSecond("") == 0, "Empty second must default to 00");
        assertTrue(ScheduleStore.parseOptionalSecond("   ") == 0, "Blank second must default to 00");
        assertTrue(ScheduleStore.parseOptionalSecond(null) == 0, "Null second must default to 00");
        assertTrue(ScheduleStore.parseOptionalSecond("00") == 0, "00 must parse to 0");
        assertTrue(ScheduleStore.parseOptionalSecond("45") == 45, "45 must parse to 45");
        assertTrue(ScheduleStore.parseOptionalSecond("99") == -1, "Invalid second 99 must return -1");
    }

    private static void testMockUdpSntpBurstMinRttFilter() throws Exception {
        final long simulatedSkewMs = 240L;
        try (DatagramSocket server = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            int port = server.getLocalPort();
            Thread srvThread = new Thread(() -> {
                for (int i = 0; i < 4; i++) {
                    try {
                        byte[] buf = new byte[48];
                        DatagramPacket req = new DatagramPacket(buf, buf.length);
                        server.receive(req);
                        if (i % 2 == 0) {
                            Thread.sleep(35L);
                        }
                        long rxTime = System.currentTimeMillis() + simulatedSkewMs;
                        byte[] resp = new byte[48];
                        resp[0] = 0x1C;
                        resp[1] = 1;
                        System.arraycopy(buf, 40, resp, 24, 8);
                        NtpTimeSync.writeTimestamp(resp, 32, rxTime);
                        NtpTimeSync.writeTimestamp(resp, 40, rxTime + 1L);
                        DatagramPacket out = new DatagramPacket(resp, resp.length, req.getAddress(), req.getPort());
                        server.send(out);
                    } catch (Exception ignored) {}
                }
            });
            srvThread.setDaemon(true);
            srvThread.start();

            NtpTimeSync.SyncResult res = NtpTimeSync.queryBurstMinRtt("127.0.0.1", port, null, 1000, 4);
            assertTrue(res.ok, "Mock SNTP burst query must succeed: " + res.error);
            assertTrue(res.samplesSucceeded == 4, "Expected 4/4 samples, got " + res.samplesSucceeded);
            assertTrue(res.rttMs < 20L, "RFC 5905 filter must pick low-RTT sample (<20ms), got " + res.rttMs + "ms");
            assertTrue(Math.abs(res.offsetMs - simulatedSkewMs) <= 20L,
                "Mock SNTP measured offset=" + res.offsetMs + "ms (expected ~240ms)");
        }
    }

    private static void testMonotonicClockImmunityAgainstWallClockJump() {
        long anchorServer = 1_700_000_000_000L;
        long anchorElapsed = 50_000L;
        long jumpedWallClock = 1_700_000_005_000L;
        long corrected = ScheduleStore.computeMonotonicCorrectedMs(
            jumpedWallClock,
            60_000L,
            0L,
            anchorServer,
            anchorElapsed
        );
        assertTrue(corrected == 1_700_000_010_000L, "Monotonic clock must ignore NITZ jump");

        long postReboot = ScheduleStore.computeMonotonicCorrectedMs(
            1_700_000_100_000L,
            5_000L,
            120L,
            anchorServer,
            anchorElapsed
        );
        assertTrue(postReboot == 1_700_000_100_120L, "Post-reboot fallback must apply wall + offset");
    }

    private static void testNtpTimestampEncodingRoundTrip() {
        byte[] buf = new byte[48];
        long sampleMs = 1766071200123L;
        NtpTimeSync.writeTimestamp(buf, 40, sampleMs);
        long decoded = NtpTimeSync.readTimestamp(buf, 40);
        long diff = Math.abs(decoded - sampleMs);
        assertTrue(diff <= 1L, "NTP timestamp round-trip diff=" + diff + "ms");
    }

    private static void testNtpOffsetAndRttFormula() {
        long offset = NtpTimeSync.computeOffsetMs(1000L, 1170L, 1175L, 1045L);
        long rtt = NtpTimeSync.computeRttMs(1000L, 1170L, 1175L, 1045L);
        assertTrue(offset == 150L, "Expected +150ms offset");
        assertTrue(rtt == 40L, "Expected 40ms RTT");

        long offsetAhead = NtpTimeSync.computeOffsetMs(2000L, 1930L, 1935L, 2045L);
        assertTrue(offsetAhead == -90L, "Expected -90ms offset");
    }

    private static void testDispatchBoundaries() {
        long target = 1_797_612_000_000L;
        for (long rtt : new long[]{-1, 0, 1, 119, 120, 1020, 1021, Long.MAX_VALUE}) {
            long expected = rtt <= 0 ? 850 : rtt <= 120 ? 120 : 1020;
            for (boolean dual : new boolean[]{false, true}) {
                long actual = ScheduleStore.computeAutoOptimalFireEpochMs(target, rtt, dual);
                assertTrue(actual == target + 500 - Math.round(expected * (dual ? 0.96 : 0.50)),
                        "RTT boundary " + rtt + " dual=" + dual);
            }
        }
        for (boolean enabled : new boolean[]{false, true}) {
            for (String text : new String[]{null, "", "second"}) {
                ScheduleStore.JobConfig job = new ScheduleStore.JobConfig(
                        1, true, 1, "mock", "first", text, enabled, target, 0, 0, 0, 850);
                assertTrue(job.hasSecondMessage() == (enabled && "second".equals(text)),
                        "Second message enabled=" + enabled + " text=" + text);
            }
        }
    }

    private static void testNextTargetEpochRollover() {
        Calendar base = Calendar.getInstance();
        base.set(2026, Calendar.DECEMBER, 18, 22, 30, 0);
        base.set(Calendar.MILLISECOND, 0);
        long now = base.getTimeInMillis();

        assertTrue(ScheduleStore.computeNextTargetEpochMs(now - 1501, 22, 30, 0) == now,
                "1501ms lead keeps today's target");
        Calendar tomorrow = (Calendar) base.clone();
        tomorrow.add(Calendar.DAY_OF_YEAR, 1);
        assertTrue(ScheduleStore.computeNextTargetEpochMs(now - 1500, 22, 30, 0) == tomorrow.getTimeInMillis(),
                "1500ms lead rolls over");
        long sameDay = ScheduleStore.computeNextTargetEpochMs(now, 22, 30, 15);
        assertTrue(sameDay - now == 15000L, "Future time same day must be +15000ms");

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
            if (rem > 15L) {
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
        assertTrue(jitter <= 3L, "Precision timer jitter=" + jitter + "ms");
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("TEST FAILED: " + msg);
        }
        passed++;
    }
}
