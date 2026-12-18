// [VERIFIED-GOLDEN: schedule-store-autosmart-v2.0 | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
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
    public static final long DEFAULT_LTE_SMSC_RTT_MS = 850L;

    public static final class JobConfig {
        public final long jobId;
        public final boolean armed;
        public final int subId;
        public final String destination;
        public final String msg1;
        public final String msg2;
        public final boolean enableMsg2;
        public final long targetEpochMs;
        public final long ntpOffsetMs;
        public final long ntpAnchorServerMs;
        public final long ntpAnchorElapsedMs;
        public final long smscRttMs;

        public JobConfig(
                long jobId,
                boolean armed,
                int subId,
                String destination,
                String msg1,
                String msg2,
                boolean enableMsg2,
                long targetEpochMs,
                long ntpOffsetMs,
                long ntpAnchorServerMs,
                long ntpAnchorElapsedMs,
                long smscRttMs) {
            this.jobId = jobId;
            this.armed = armed;
            this.subId = subId;
            this.destination = destination;
            this.msg1 = msg1;
            this.msg2 = msg2;
            this.enableMsg2 = enableMsg2;
            this.targetEpochMs = targetEpochMs;
            this.ntpOffsetMs = ntpOffsetMs;
            this.ntpAnchorServerMs = ntpAnchorServerMs;
            this.ntpAnchorElapsedMs = ntpAnchorElapsedMs;
            this.smscRttMs = smscRttMs;
        }

        public boolean hasSecondMessage() {
            return enableMsg2 && msg2 != null && !msg2.isEmpty();
        }

        /**
         * Automatically computes exact phone dispatch epoch millisecond so that
         * BOTH Message 1 and Message 2 arrive at the carrier SMSC symmetrically centered
         * around .500ms inside the target [HH:MM:SS.000 .. HH:MM:SS.999] second.
         */
        public long autoOptimalFireEpochMs() {
            return computeAutoOptimalFireEpochMs(targetEpochMs, smscRttMs, hasSecondMessage());
        }
    }

    private ScheduleStore() {}

    /**
     * Symmetric Bullseye Second-Centering Formula:
     * - Message 1 arrives at SMSC at ~ T_fire + 0.50 * RTT
     * - Message 2 (on 1 SIM) arrives at SMSC at ~ T_fire + 1.42 * RTT
     * Centering midpoint at TargetSecond + 500ms places both messages squarely inside [Target.000, Target.999].
     */
    public static long computeAutoOptimalFireEpochMs(long targetSecondEpochMs, long measuredRttMs, boolean dualMsg) {
        long effectiveRtt = (measuredRttMs > 0L) ? measuredRttMs : DEFAULT_LTE_SMSC_RTT_MS;
        long clampedRtt = Math.max(120L, Math.min(effectiveRtt, 1020L));
        long midpointAfterFireMs = Math.round((dualMsg ? 0.96 : 0.50) * clampedRtt);
        return (targetSecondEpochMs + 500L) - midpointAfterFireMs;
    }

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
            sp.getLong("ntpOffsetMs", 0L),
            sp.getLong("ntpAnchorServerMs", 0L),
            sp.getLong("ntpAnchorElapsedMs", 0L),
            sp.getLong("lastSmscRttMs", DEFAULT_LTE_SMSC_RTT_MS)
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
            long targetEpochMs) {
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

    public static long currentCorrectedTimeMs(JobConfig job) {
        if (job == null) {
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
        if (msgIndex == 1 && rtt >= 80L && rtt <= 4000L) {
            long prev = sp.getLong("lastSmscRttMs", -1L);
            long smoothed = (prev > 0L && prev <= 4000L)
                ? Math.round((0.65 * rtt) + (0.35 * prev))
                : rtt;
            ed.putLong("lastSmscRttMs", smoothed);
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

    /**
     * Parses optional second box: blank/empty defaults cleanly to 00 seconds (e.g., "23:59" -> 23:59:00).
     */
    public static int parseOptionalSecond(String rawSec) {
        if (rawSec == null || rawSec.trim().isEmpty()) {
            return 0;
        }
        try {
            int s = Integer.parseInt(rawSec.trim());
            return (s >= 0 && s <= 59) ? s : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    public static long computeNextTargetEpochMs(long nowMs, int hour, int minute, int second) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.HOUR_OF_DAY, clamp(hour, 0, 23));
        cal.set(Calendar.MINUTE, clamp(minute, 0, 59));
        cal.set(Calendar.SECOND, clamp(second, 0, 59));
        cal.set(Calendar.MILLISECOND, 0);
        long candidate = cal.getTimeInMillis();
        if (candidate <= nowMs + 1500L) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
            candidate = cal.getTimeInMillis();
        }
        return candidate;
    }

    public static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    public static String formatPreciseTime(long epochMs) {
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
        return sdf.format(new Date(epochMs));
    }

    public static String formatTargetSecond(long epochMs) {
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss (dd/MM)", Locale.US);
        return sdf.format(new Date(epochMs));
    }

    public static String formatFullDateTime(long epochMs) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
        return sdf.format(new Date(epochMs));
    }
}
// [/VERIFIED-GOLDEN]
