// [VERIFIED-GOLDEN: schedule-store-monotonic-v1.1 | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
package com.doanduy.dualsms;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public final class ScheduleStore {
    public static final String ACTION_LOG_UPDATED = "com.doanduy.dualsms.ACTION_LOG_UPDATED";
    private static final String PREFS = "dual_sms_prefs";
    private static final int MAX_LOG_CHARS = 14000;

    public static final class JobConfig {
        public final long jobId;
        public final boolean armed;
        public final int subId;
        public final String destination;
        public final String msg1;
        public final String msg2;
        public final boolean enableMsg2;
        public final long targetEpochMs;
        public final int intraSecondOffsetMs;
        public final int gapMs;
        public final int uplinkLeadMs;
        public final boolean wakeScreenFinal15s;
        public final boolean useNtpOffset;
        public final long ntpOffsetMs;
        public final long ntpAnchorServerMs;
        public final long ntpAnchorElapsedMs;
        public final long lastSmscRttMs;

        public JobConfig(
                long jobId,
                boolean armed,
                int subId,
                String destination,
                String msg1,
                String msg2,
                boolean enableMsg2,
                long targetEpochMs,
                int intraSecondOffsetMs,
                int gapMs,
                int uplinkLeadMs,
                boolean wakeScreenFinal15s,
                boolean useNtpOffset,
                long ntpOffsetMs,
                long ntpAnchorServerMs,
                long ntpAnchorElapsedMs,
                long lastSmscRttMs) {
            this.jobId = jobId;
            this.armed = armed;
            this.subId = subId;
            this.destination = destination;
            this.msg1 = msg1;
            this.msg2 = msg2;
            this.enableMsg2 = enableMsg2;
            this.targetEpochMs = targetEpochMs;
            this.intraSecondOffsetMs = intraSecondOffsetMs;
            this.gapMs = gapMs;
            this.uplinkLeadMs = uplinkLeadMs;
            this.wakeScreenFinal15s = wakeScreenFinal15s;
            this.useNtpOffset = useNtpOffset;
            this.ntpOffsetMs = ntpOffsetMs;
            this.ntpAnchorServerMs = ntpAnchorServerMs;
            this.ntpAnchorElapsedMs = ntpAnchorElapsedMs;
            this.lastSmscRttMs = lastSmscRttMs;
        }

        public long effectiveFireEpochMs() {
            return targetEpochMs + intraSecondOffsetMs - uplinkLeadMs;
        }
    }

    private ScheduleStore() {}

    public static JobConfig load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new JobConfig(
            sp.getLong("jobId", 0L),
            sp.getBoolean("armed", false),
            sp.getInt("subId", -1),
            sp.getString("destination", ""),
            sp.getString("msg1", ""),
            sp.getString("msg2", ""),
            sp.getBoolean("enableMsg2", true),
            sp.getLong("targetEpochMs", 0L),
            sp.getInt("intraSecondOffsetMs", 50),
            sp.getInt("gapMs", 0),
            sp.getInt("uplinkLeadMs", 0),
            sp.getBoolean("wakeScreenFinal15s", true),
            sp.getBoolean("useNtpOffset", true),
            sp.getLong("ntpOffsetMs", 0L),
            sp.getLong("ntpAnchorServerMs", 0L),
            sp.getLong("ntpAnchorElapsedMs", 0L),
            sp.getLong("lastSmscRttMs", -1L)
        );
    }

    public static void saveJob(
            Context ctx,
            boolean armed,
            int subId,
            String destination,
            String msg1,
            String msg2,
            boolean enableMsg2,
            long targetEpochMs,
            int intraSecondOffsetMs,
            int gapMs,
            int uplinkLeadMs,
            boolean wakeScreenFinal15s,
            boolean useNtpOffset) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sp.edit()
            .putLong("jobId", System.currentTimeMillis())
            .putBoolean("armed", armed)
            .putInt("subId", subId)
            .putString("destination", destination != null ? destination.trim() : "")
            .putString("msg1", msg1 != null ? msg1 : "")
            .putString("msg2", msg2 != null ? msg2 : "")
            .putBoolean("enableMsg2", enableMsg2)
            .putLong("targetEpochMs", targetEpochMs)
            .putInt("intraSecondOffsetMs", clamp(intraSecondOffsetMs, 0, 900))
            .putInt("gapMs", clamp(gapMs, 0, 900))
            .putInt("uplinkLeadMs", clamp(uplinkLeadMs, 0, 500))
            .putBoolean("wakeScreenFinal15s", wakeScreenFinal15s)
            .putBoolean("useNtpOffset", useNtpOffset)
            .apply();
    }

    public static void setArmed(Context ctx, boolean armed) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("armed", armed)
            .apply();
    }

    public static synchronized void disarmIfMatchingJob(Context ctx, long expectedJobId) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.getLong("jobId", 0L) == expectedJobId) {
            sp.edit().putBoolean("armed", false).apply();
        }
    }

    public static void saveNtpSync(Context ctx, NtpTimeSync.SyncResult res) {
        if (res == null || !res.ok) {
            return;
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong("ntpOffsetMs", res.offsetMs)
            .putLong("ntpAnchorServerMs", res.anchorServerEpochMs)
            .putLong("ntpAnchorElapsedMs", res.anchorElapsedRealtimeMs)
            .apply();
    }

    /**
     * Returns true NTP-synchronized epoch time using monotonic hardware clock (elapsedRealtime),
     * completely immune to mid-countdown NITZ / system wall-clock jumps.
     */
    public static long currentCorrectedTimeMs(JobConfig job) {
        if (job == null || !job.useNtpOffset) {
            return System.currentTimeMillis();
        }
        return computeMonotonicCorrectedMs(
            System.currentTimeMillis(),
            safeElapsedRealtimeMs(),
            job.ntpOffsetMs,
            job.ntpAnchorServerMs,
            job.ntpAnchorElapsedMs
        );
    }

    public static long computeMonotonicCorrectedMs(
            long wallNowMs,
            long elapsedNowMs,
            long fallbackOffsetMs,
            long anchorServerMs,
            long anchorElapsedMs) {
        if (anchorServerMs > 0L && anchorElapsedMs > 0L && elapsedNowMs >= anchorElapsedMs) {
            return anchorServerMs + (elapsedNowMs - anchorElapsedMs);
        }
        return wallNowMs + fallbackOffsetMs;
    }

    private static long safeElapsedRealtimeMs() {
        try {
            return SystemClock.elapsedRealtime();
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static void recordDispatchTimestamp(Context ctx, long batchId, int msgIndex, long dispatchCorrectedMs) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong("dispatch_" + batchId + "_" + msgIndex, dispatchCorrectedMs)
            .apply();
    }

    public static long consumeDispatchTimestampAndSaveRtt(Context ctx, long batchId, int msgIndex, long ackCorrectedMs) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String key = "dispatch_" + batchId + "_" + msgIndex;
        long sentAt = sp.getLong(key, -1L);
        if (sentAt <= 0L || ackCorrectedMs < sentAt) {
            return -1L;
        }
        long rtt = ackCorrectedMs - sentAt;
        SharedPreferences.Editor ed = sp.edit().remove(key);
        // Only record unqueued Message 1 RTT as true single-SMS radio+SMSC round-trip time
        if (msgIndex == 1 && rtt < 10000L) {
            ed.putLong("lastSmscRttMs", rtt);
        }
        ed.apply();
        return rtt;
    }

    public static synchronized void appendLog(Context ctx, String line) {
        JobConfig job = load(ctx);
        appendLogAt(ctx, currentCorrectedTimeMs(job), line);
    }

    public static synchronized void appendLogAt(Context ctx, long timestampMs, String line) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String ts = formatPreciseTime(timestampMs);
        String entry = "[" + ts + "] " + line;
        String prev = sp.getString("logs", "");
        String combined = prev.isEmpty() ? entry : (prev + "\n" + entry);
        if (combined.length() > MAX_LOG_CHARS) {
            combined = combined.substring(combined.length() - MAX_LOG_CHARS);
            int nl = combined.indexOf('\n');
            if (nl >= 0 && nl + 1 < combined.length()) {
                combined = combined.substring(nl + 1);
            }
        }
        sp.edit().putString("logs", combined).apply();
        Intent upd = new Intent(ACTION_LOG_UPDATED);
        upd.setPackage(ctx.getPackageName());
        ctx.sendBroadcast(upd);
    }

    public static String getLogs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("logs", "");
    }

    public static void clearLogs(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("logs", "").apply();
        Intent upd = new Intent(ACTION_LOG_UPDATED);
        upd.setPackage(ctx.getPackageName());
        ctx.sendBroadcast(upd);
    }

    public static long computeNextTargetEpochMs(long nowMs, int hour, int minute, int second) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.HOUR_OF_DAY, clamp(hour, 0, 23));
        cal.set(Calendar.MINUTE, clamp(minute, 0, 59));
        cal.set(Calendar.SECOND, clamp(second, 0, 59));
        cal.set(Calendar.MILLISECOND, 0);
        long candidate = cal.getTimeInMillis();
        if (candidate <= nowMs + 1000L) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
            candidate = cal.getTimeInMillis();
        }
        return candidate;
    }

    public static boolean fitsWithinSingleSecondWindow(int intraSecondOffsetMs, int gapMs) {
        return intraSecondOffsetMs >= 0
            && gapMs >= 0
            && (intraSecondOffsetMs + gapMs) <= 850;
    }

    public static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    public static String formatPreciseTime(long epochMs) {
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
        return sdf.format(new Date(epochMs));
    }

    public static String formatFullDateTime(long epochMs) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
        return sdf.format(new Date(epochMs));
    }
}
// [/VERIFIED-GOLDEN]
