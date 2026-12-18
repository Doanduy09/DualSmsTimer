// [VERIFIED-GOLDEN: sntp-burst-filter-monotonic | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
package com.doanduy.dualsms;

import android.net.Network;
import android.os.SystemClock;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

public final class NtpTimeSync {
    private static final long NTP_UNIX_EPOCH_DIFF_SEC = 2208988800L;
    private static final int NTP_PORT = 123;
    private static final int NTP_PACKET_SIZE = 48;
    private static final int DEFAULT_TIMEOUT_MS = 1800;
    private static final int DEFAULT_BURST_SAMPLES = 4;
    private static final String[] SERVERS = {
        "time.cloudflare.com",
        "time.google.com",
        "pool.ntp.org"
    };

    public static final class SyncResult {
        public final boolean ok;
        public final long offsetMs;
        public final long rttMs;
        public final long anchorServerEpochMs;
        public final long anchorElapsedRealtimeMs;
        public final int samplesSucceeded;
        public final String server;
        public final String error;

        public SyncResult(
                boolean ok,
                long offsetMs,
                long rttMs,
                long anchorServerEpochMs,
                long anchorElapsedRealtimeMs,
                int samplesSucceeded,
                String server,
                String error) {
            this.ok = ok;
            this.offsetMs = offsetMs;
            this.rttMs = rttMs;
            this.anchorServerEpochMs = anchorServerEpochMs;
            this.anchorElapsedRealtimeMs = anchorElapsedRealtimeMs;
            this.samplesSucceeded = samplesSucceeded;
            this.server = server;
            this.error = error;
        }
    }

    private NtpTimeSync() {}

    public static SyncResult queryBestOffset(Network boundNetwork) {
        return queryBestOffset(boundNetwork, DEFAULT_TIMEOUT_MS, DEFAULT_BURST_SAMPLES);
    }

    public static SyncResult queryBestOffset(Network boundNetwork, int timeoutMs) {
        return queryBestOffset(boundNetwork, timeoutMs, 3);
    }

    public static SyncResult queryBestOffset(Network boundNetwork, int timeoutMs, int samplesPerServer) {
        String lastErr = "timeout";
        int count = Math.max(1, Math.min(samplesPerServer, 6));
        for (String host : SERVERS) {
            SyncResult best = queryBurstMinRtt(host, NTP_PORT, boundNetwork, timeoutMs, count);
            if (best.ok) {
                return best;
            }
            lastErr = best.error;
        }
        return new SyncResult(false, 0L, -1L, 0L, 0L, 0, "", lastErr);
    }

    /**
     * RFC 5905 clock-filter burst: sends N SNTP probes and selects the sample with minimum RTT
     * (lowest queuing jitter), anchored to monotonic elapsedRealtime if available on Android.
     */
    public static SyncResult queryBurstMinRtt(
            String host,
            int port,
            Network boundNetwork,
            int timeoutMs,
            int sampleCount) {
        SyncResult best = null;
        int okCount = 0;
        String lastErr = "no response";
        for (int i = 0; i < sampleCount; i++) {
            SyncResult sample = querySingleServer(host, port, boundNetwork, timeoutMs);
            if (sample.ok) {
                okCount++;
                if (best == null || sample.rttMs < best.rttMs) {
                    best = sample;
                }
            } else {
                lastErr = sample.error;
            }
        }
        if (best != null) {
            return new SyncResult(
                true,
                best.offsetMs,
                best.rttMs,
                best.anchorServerEpochMs,
                best.anchorElapsedRealtimeMs,
                okCount,
                best.server,
                null
            );
        }
        return new SyncResult(false, 0L, -1L, 0L, 0L, 0, host, lastErr);
    }

    public static SyncResult querySingleServer(String host, int port, Network boundNetwork, int timeoutMs) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setSoTimeout(Math.max(200, timeoutMs));
            if (boundNetwork != null) {
                boundNetwork.bindSocket(socket);
            }
            InetAddress addr = (boundNetwork != null)
                ? boundNetwork.getByName(host)
                : InetAddress.getByName(host);

            byte[] buf = new byte[NTP_PACKET_SIZE];
            buf[0] = 0x1B; // LI = 0, VN = 3, Mode = 3 (Client)

            long t1Wall = System.currentTimeMillis();
            long t1MonoNs = System.nanoTime();
            writeTimestamp(buf, 40, t1Wall);

            DatagramPacket req = new DatagramPacket(buf, buf.length, addr, port);
            socket.send(req);

            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            socket.receive(resp);
            long t4MonoNs = System.nanoTime();
            long t4ElapsedMs = safeElapsedRealtimeMs();
            long monoFlightMs = Math.max(0L, (t4MonoNs - t1MonoNs) / 1_000_000L);
            // Derive t4 wall from t1Wall + monotonic flight so mid-flight NITZ wall-clock jumps cannot corrupt offset!
            long t4WallImmune = t1Wall + monoFlightMs;

            int stratum = buf[1] & 0xFF;
            if (stratum == 0 || stratum > 15) {
                return new SyncResult(false, 0L, -1L, 0L, 0L, 0, host, "invalid stratum " + stratum);
            }

            long t2 = readTimestamp(buf, 32);
            long t3 = readTimestamp(buf, 40);
            if (t2 <= 0 || t3 <= 0) {
                return new SyncResult(false, 0L, -1L, 0L, 0L, 0, host, "empty server timestamp");
            }

            long rtt = computeRttMs(t1Wall, t2, t3, t4WallImmune);
            long offsetFromT1Wall = computeOffsetMs(t1Wall, t2, t3, t4WallImmune);
            long trueServerAtT4 = t4WallImmune + offsetFromT1Wall;
            long liveWallOffset = trueServerAtT4 - System.currentTimeMillis();

            return new SyncResult(true, liveWallOffset, rtt, trueServerAtT4, t4ElapsedMs, 1, host, null);
        } catch (Exception e) {
            return new SyncResult(false, 0L, -1L, 0L, 0L, 0, host, host + ": " + e.getMessage());
        } finally {
            if (socket != null) {
                socket.close();
            }
        }
    }

    private static long safeElapsedRealtimeMs() {
        try {
            return SystemClock.elapsedRealtime();
        } catch (Throwable t) {
            // Host JVM unit-test environment where android.os.SystemClock stub throws RuntimeException
            return 0L;
        }
    }

    public static long computeOffsetMs(long t1, long t2, long t3, long t4) {
        return ((t2 - t1) + (t3 - t4)) / 2L;
    }

    public static long computeRttMs(long t1, long t2, long t3, long t4) {
        return Math.max(0L, (t4 - t1) - (t3 - t2));
    }

    public static void writeTimestamp(byte[] buf, int offset, long unixMs) {
        long seconds = (unixMs / 1000L) + NTP_UNIX_EPOCH_DIFF_SEC;
        long millis = unixMs % 1000L;
        long fraction = (millis * 0x100000000L) / 1000L;
        writeUint32(buf, offset, seconds);
        writeUint32(buf, offset + 4, fraction);
    }

    public static long readTimestamp(byte[] buf, int offset) {
        long seconds = readUint32(buf, offset);
        long fraction = readUint32(buf, offset + 4);
        if (seconds == 0 && fraction == 0) {
            return 0L;
        }
        long unixSec = seconds - NTP_UNIX_EPOCH_DIFF_SEC;
        long millis = Math.round((fraction * 1000.0) / 4294967296.0);
        return (unixSec * 1000L) + millis;
    }

    private static void writeUint32(byte[] buf, int offset, long val) {
        buf[offset] = (byte) ((val >> 24) & 0xFF);
        buf[offset + 1] = (byte) ((val >> 16) & 0xFF);
        buf[offset + 2] = (byte) ((val >> 8) & 0xFF);
        buf[offset + 3] = (byte) (val & 0xFF);
    }

    private static long readUint32(byte[] buf, int offset) {
        return ((long) (buf[offset] & 0xFF) << 24)
            | ((long) (buf[offset + 1] & 0xFF) << 16)
            | ((long) (buf[offset + 2] & 0xFF) << 8)
            | ((long) (buf[offset + 3] & 0xFF));
    }
}
// [/VERIFIED-GOLDEN]
