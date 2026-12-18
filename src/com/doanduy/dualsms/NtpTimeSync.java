// [VERIFIED-GOLDEN: sntp-offset-engine | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
package com.doanduy.dualsms;

import android.net.Network;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

public final class NtpTimeSync {
    private static final long NTP_UNIX_EPOCH_DIFF_SEC = 2208988800L;
    private static final int NTP_PORT = 123;
    private static final int NTP_PACKET_SIZE = 48;
    private static final int TIMEOUT_MS = 2500;
    private static final String[] SERVERS = {
        "time.cloudflare.com",
        "time.google.com",
        "pool.ntp.org"
    };

    public static final class SyncResult {
        public final boolean ok;
        public final long offsetMs;
        public final long rttMs;
        public final String server;
        public final String error;

        public SyncResult(boolean ok, long offsetMs, long rttMs, String server, String error) {
            this.ok = ok;
            this.offsetMs = offsetMs;
            this.rttMs = rttMs;
            this.server = server;
            this.error = error;
        }
    }

    private NtpTimeSync() {}

    public static SyncResult queryBestOffset(Network boundNetwork) {
        return queryBestOffset(boundNetwork, TIMEOUT_MS);
    }

    public static SyncResult queryBestOffset(Network boundNetwork, int timeoutMs) {
        String lastErr = "timeout";
        for (String host : SERVERS) {
            SyncResult r = querySingleServer(host, NTP_PORT, boundNetwork, timeoutMs);
            if (r.ok) {
                return r;
            }
            lastErr = r.error;
        }
        return new SyncResult(false, 0L, -1L, "", lastErr);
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

            long t1 = System.currentTimeMillis();
            writeTimestamp(buf, 40, t1);

            DatagramPacket req = new DatagramPacket(buf, buf.length, addr, port);
            socket.send(req);

            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            socket.receive(resp);
            long t4 = System.currentTimeMillis();

            int stratum = buf[1] & 0xFF;
            if (stratum == 0 || stratum > 15) {
                return new SyncResult(false, 0L, -1L, host, "invalid stratum " + stratum);
            }

            long t2 = readTimestamp(buf, 32);
            long t3 = readTimestamp(buf, 40);
            if (t2 <= 0 || t3 <= 0) {
                return new SyncResult(false, 0L, -1L, host, "empty server timestamp");
            }

            long offset = computeOffsetMs(t1, t2, t3, t4);
            long rtt = computeRttMs(t1, t2, t3, t4);
            return new SyncResult(true, offset, rtt, host, null);
        } catch (Exception e) {
            return new SyncResult(false, 0L, -1L, host, host + ": " + e.getMessage());
        } finally {
            if (socket != null) {
                socket.close();
            }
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
