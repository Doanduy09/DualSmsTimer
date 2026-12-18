// [VERIFIED-GOLDEN: dual-sms-zero-alloc-engine-v1.1 | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
package com.doanduy.dualsms;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.TelephonyNetworkSpecifier;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class SmsSchedulerService extends Service {
    private static final String CHANNEL_ID = "dual_sms_timer_channel";
    private static final int NOTIF_ID = 1001;
    private static final long PREWAKE_LEAD_MS = 14000L;
    private static final long GC_HINT_LEAD_MS = 6500L;
    private static final long RADIO_WARM_LEAD_MS = 4500L;
    private static final long PREBUILD_IPC_LEAD_MS = 2200L;
    private static final long SPIN_THRESHOLD_MS = 15L;

    private volatile Thread workerThread;
    private volatile long activeJobId = 0L;

    /**
     * Pre-allocated dispatch payload built at T - 2.2s so the T = 0 hot path performs
     * ZERO object allocations, ZERO PendingIntent IPCs, and ZERO SharedPreferences writes
     * between Message 1 and Message 2.
     */
    private static final class PreparedBurstPlan {
        final long jobId;
        final long batchId;
        final SmsManager smsMgr;
        final String dest;

        final String singleBody1;
        final ArrayList<String> multiParts1;
        final PendingIntent singleSent1;
        final PendingIntent singleDeliv1;
        final ArrayList<PendingIntent> multiSent1;
        final ArrayList<PendingIntent> multiDeliv1;

        final boolean hasMsg2;
        final String singleBody2;
        final ArrayList<String> multiParts2;
        final PendingIntent singleSent2;
        final PendingIntent singleDeliv2;
        final ArrayList<PendingIntent> multiSent2;
        final ArrayList<PendingIntent> multiDeliv2;

        PreparedBurstPlan(
                Context ctx,
                ScheduleStore.JobConfig job,
                SmsManager smsMgr,
                long batchId) {
            this.jobId = job.jobId;
            this.batchId = batchId;
            this.smsMgr = smsMgr;
            this.dest = job.destination;

            int flags = PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;

            ArrayList<String> p1 = smsMgr.divideMessage(job.msg1);
            if (p1 == null || p1.size() <= 1) {
                this.singleBody1 = job.msg1;
                this.multiParts1 = null;
                this.singleSent1 = buildPi(ctx, AlarmReceiver.ACTION_SMS_SENT, batchId, 1, 1, 1, flags);
                this.singleDeliv1 = buildPi(ctx, AlarmReceiver.ACTION_SMS_DELIVERED, batchId, 1, 1, 1, flags);
                this.multiSent1 = null;
                this.multiDeliv1 = null;
            } else {
                int c = p1.size();
                this.singleBody1 = null;
                this.multiParts1 = p1;
                this.singleSent1 = null;
                this.singleDeliv1 = null;
                this.multiSent1 = new ArrayList<>(c);
                this.multiDeliv1 = new ArrayList<>(c);
                for (int i = 0; i < c; i++) {
                    this.multiSent1.add(buildPi(ctx, AlarmReceiver.ACTION_SMS_SENT, batchId, 1, i + 1, c, flags));
                    this.multiDeliv1.add(buildPi(ctx, AlarmReceiver.ACTION_SMS_DELIVERED, batchId, 1, i + 1, c, flags));
                }
            }

            this.hasMsg2 = job.enableMsg2 && !job.msg2.isEmpty();
            if (this.hasMsg2) {
                ArrayList<String> p2 = smsMgr.divideMessage(job.msg2);
                if (p2 == null || p2.size() <= 1) {
                    this.singleBody2 = job.msg2;
                    this.multiParts2 = null;
                    this.singleSent2 = buildPi(ctx, AlarmReceiver.ACTION_SMS_SENT, batchId, 2, 1, 1, flags);
                    this.singleDeliv2 = buildPi(ctx, AlarmReceiver.ACTION_SMS_DELIVERED, batchId, 2, 1, 1, flags);
                    this.multiSent2 = null;
                    this.multiDeliv2 = null;
                } else {
                    int c = p2.size();
                    this.singleBody2 = null;
                    this.multiParts2 = p2;
                    this.singleSent2 = null;
                    this.singleDeliv2 = null;
                    this.multiSent2 = new ArrayList<>(c);
                    this.multiDeliv2 = new ArrayList<>(c);
                    for (int i = 0; i < c; i++) {
                        this.multiSent2.add(buildPi(ctx, AlarmReceiver.ACTION_SMS_SENT, batchId, 2, i + 1, c, flags));
                        this.multiDeliv2.add(buildPi(ctx, AlarmReceiver.ACTION_SMS_DELIVERED, batchId, 2, i + 1, c, flags));
                    }
                }
            } else {
                this.singleBody2 = null;
                this.multiParts2 = null;
                this.singleSent2 = null;
                this.singleDeliv2 = null;
                this.multiSent2 = null;
                this.multiDeliv2 = null;
            }
        }

        void fireMsg1() {
            if (multiParts1 == null) {
                smsMgr.sendTextMessage(dest, null, singleBody1, singleSent1, singleDeliv1);
            } else {
                smsMgr.sendMultipartTextMessage(dest, null, multiParts1, multiSent1, multiDeliv1);
            }
        }

        void fireMsg2() {
            if (!hasMsg2) {
                return;
            }
            if (multiParts2 == null) {
                smsMgr.sendTextMessage(dest, null, singleBody2, singleSent2, singleDeliv2);
            } else {
                smsMgr.sendMultipartTextMessage(dest, null, multiParts2, multiSent2, multiDeliv2);
            }
        }

        private static PendingIntent buildPi(
                Context ctx,
                String action,
                long batchId,
                int msgIndex,
                int partIndex,
                int totalParts,
                int flags) {
            Intent intent = new Intent(ctx, AlarmReceiver.class);
            intent.setAction(action);
            intent.setData(Uri.parse("dualsms://cb/" + action + "/" + batchId + "/" + msgIndex + "/" + partIndex));
            intent.putExtra("batchId", batchId);
            intent.putExtra("msgIndex", msgIndex);
            intent.putExtra("partIndex", partIndex);
            intent.putExtra("totalParts", totalParts);
            return PendingIntent.getBroadcast(ctx, (msgIndex * 100) + partIndex, intent, flags);
        }
    }

    public static void armSchedule(Context ctx, ScheduleStore.JobConfig job) {
        long now = ScheduleStore.currentCorrectedTimeMs(job);
        long delta = job.effectiveFireEpochMs() - now;
        if (delta <= PREWAKE_LEAD_MS + 2000L) {
            cancelAlarmOnly(ctx);
            startEngineService(ctx);
        } else {
            ctx.stopService(new Intent(ctx, SmsSchedulerService.class));
            scheduleExactWakeup(ctx, job.effectiveFireEpochMs());
        }
    }

    public static void scheduleExactWakeup(Context ctx, long effectiveFireEpochMs) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        if (am == null) {
            return;
        }
        long nowWall = System.currentTimeMillis();
        long wakeAt = Math.max(nowWall + 500L, effectiveFireEpochMs - PREWAKE_LEAD_MS);
        PendingIntent alarmPi = buildPrewakePendingIntent(ctx);

        Intent showIntent = new Intent(ctx, MainActivity.class);
        PendingIntent showPi = PendingIntent.getActivity(
            ctx,
            0,
            showIntent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
        AlarmManager.AlarmClockInfo clockInfo = new AlarmManager.AlarmClockInfo(wakeAt, showPi);
        am.setAlarmClock(clockInfo, alarmPi);
    }

    public static void cancelSchedule(Context ctx) {
        ScheduleStore.setArmed(ctx, false);
        cancelAlarmOnly(ctx);
        ctx.stopService(new Intent(ctx, SmsSchedulerService.class));
    }

    private static void cancelAlarmOnly(Context ctx) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        if (am != null) {
            am.cancel(buildPrewakePendingIntent(ctx));
        }
    }

    private static PendingIntent buildPrewakePendingIntent(Context ctx) {
        Intent intent = new Intent(ctx, AlarmReceiver.class);
        intent.setAction(AlarmReceiver.ACTION_PREWAKE_ALARM);
        return PendingIntent.getBroadcast(
            ctx,
            777,
            intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
    }

    public static void startEngineService(Context ctx) {
        Intent svc = new Intent(ctx, SmsSchedulerService.class);
        ctx.startForegroundService(svc);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        promoteToForeground("Đang canh giờ chuẩn mili-giây (Monotonic Clock)...");
        ScheduleStore.JobConfig job = ScheduleStore.load(this);
        if (job.armed && job.jobId != activeJobId) {
            Thread prev = workerThread;
            if (prev != null) {
                prev.interrupt();
            }
            final long boundJobId = job.jobId;
            activeJobId = boundJobId;
            Thread next = new Thread(() -> runCountdownAndFire(boundJobId), "DualSmsFireThread-" + boundJobId);
            next.setPriority(Thread.MAX_PRIORITY);
            workerThread = next;
            next.start();
        }
        return START_NOT_STICKY;
    }

    private void promoteToForeground(String statusText) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                "Hẹn Giờ Gửi SMS Chính Xác",
                NotificationManager.IMPORTANCE_LOW
            );
            nm.createNotificationChannel(ch);
        }
        Intent openUi = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
            this,
            0,
            openUi,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
        Notification notif = new Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Dual SMS Timer v1.1 đang kích hoạt")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    @SuppressWarnings("deprecation")
    private PowerManager.WakeLock acquireScreenBoostWakeLock(PowerManager pm) {
        try {
            int flags = PowerManager.SCREEN_DIM_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP;
            PowerManager.WakeLock wl = pm.newWakeLock(flags, "dualsms:ZFlipScreenBoost");
            wl.acquire(22000L);
            return wl;
        } catch (Exception e) {
            return null;
        }
    }

    private void runCountdownAndFire(final long boundJobId) {
        PowerManager pm = getSystemService(PowerManager.class);
        PowerManager.WakeLock cpuWakeLock = null;
        PowerManager.WakeLock screenWakeLock = null;
        final ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        final AtomicReference<ConnectivityManager.NetworkCallback> cellCbRef = new AtomicReference<>(null);
        boolean shouldStopService = false;

        try {
            ScheduleStore.JobConfig job = ScheduleStore.load(this);
            if (!job.armed || job.jobId != boundJobId) {
                return;
            }

            long fireEpochMs = job.effectiveFireEpochMs();
            long initialNow = ScheduleStore.currentCorrectedTimeMs(job);

            if (pm != null) {
                cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dualsms:PrecisionFireLock");
                long maxHoldMs = Math.max(20000L, (fireEpochMs - initialNow) + 12000L);
                cpuWakeLock.acquire(Math.min(maxHoldMs, 180000L));
            }

            boolean gcHinted = false;
            boolean radioWarmed = false;
            boolean screenWoken = false;
            PreparedBurstPlan preparedPlan = null;

            while (!Thread.currentThread().isInterrupted()) {
                // Stop reloading SharedPreferences in final 1.2s to guarantee zero-allocation hot path
                long correctedNow = ScheduleStore.currentCorrectedTimeMs(job);
                long remainingMs = fireEpochMs - correctedNow;

                if (remainingMs > 1200L) {
                    ScheduleStore.JobConfig latest = ScheduleStore.load(this);
                    if (!latest.armed || latest.jobId != boundJobId) {
                        return;
                    }
                    job = latest;
                    fireEpochMs = job.effectiveFireEpochMs();
                    correctedNow = ScheduleStore.currentCorrectedTimeMs(job);
                    remainingMs = fireEpochMs - correctedNow;
                }

                if (!screenWoken && job.wakeScreenFinal15s && remainingMs <= 15000L && pm != null) {
                    screenWoken = true;
                    screenWakeLock = acquireScreenBoostWakeLock(pm);
                }

                if (!gcHinted && remainingMs <= GC_HINT_LEAD_MS && remainingMs > RADIO_WARM_LEAD_MS) {
                    gcHinted = true;
                    System.gc();
                }

                if (!radioWarmed && remainingMs <= RADIO_WARM_LEAD_MS) {
                    radioWarmed = true;
                    final int warmSubId = job.subId;
                    Thread warmThread = new Thread(() -> {
                        ConnectivityManager.NetworkCallback cb = prewarmCellularAndRefreshNtp(cm, warmSubId);
                        cellCbRef.set(cb);
                    }, "CellularPrewarmThread");
                    warmThread.setDaemon(true);
                    warmThread.start();
                }

                if (preparedPlan == null && remainingMs <= PREBUILD_IPC_LEAD_MS) {
                    // Refresh job one last time to pick up newly saved monotonic NTP anchor from prewarm
                    ScheduleStore.JobConfig latest = ScheduleStore.load(this);
                    if (!latest.armed || latest.jobId != boundJobId) {
                        return;
                    }
                    job = latest;
                    fireEpochMs = job.effectiveFireEpochMs();
                    preparedPlan = buildPreparedPlan(job);
                    correctedNow = ScheduleStore.currentCorrectedTimeMs(job);
                    remainingMs = fireEpochMs - correctedNow;
                }

                if (remainingMs <= 0L) {
                    break;
                }

                if (remainingMs > 250L) {
                    Thread.sleep(Math.min(remainingMs - 120L, 250L));
                } else if (remainingMs > SPIN_THRESHOLD_MS) {
                    Thread.sleep(1L);
                } else {
                    Thread.onSpinWait();
                }
            }

            if (!Thread.currentThread().isInterrupted()) {
                if (preparedPlan == null) {
                    preparedPlan = buildPreparedPlan(job);
                }
                executeZeroAllocBurst(job, preparedPlan);
                ScheduleStore.disarmIfMatchingJob(this, boundJobId);
                shouldStopService = true;
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            ScheduleStore.appendLog(this, "Lỗi Engine: " + e.getClass().getSimpleName() + " - " + e.getMessage());
            ScheduleStore.disarmIfMatchingJob(this, boundJobId);
            shouldStopService = true;
        } finally {
            ConnectivityManager.NetworkCallback cb = cellCbRef.getAndSet(null);
            if (cm != null && cb != null) {
                try {
                    cm.unregisterNetworkCallback(cb);
                } catch (Exception ignored) {}
            }
            if (screenWakeLock != null && screenWakeLock.isHeld()) {
                try {
                    screenWakeLock.release();
                } catch (Exception ignored) {}
            }
            if (cpuWakeLock != null && cpuWakeLock.isHeld()) {
                try {
                    cpuWakeLock.release();
                } catch (Exception ignored) {}
            }
            if (shouldStopService || !ScheduleStore.load(this).armed) {
                activeJobId = 0L;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        }
    }

    private PreparedBurstPlan buildPreparedPlan(ScheduleStore.JobConfig job) {
        SmsManager baseMgr = getSystemService(SmsManager.class);
        int targetSubId = job.subId;
        if (targetSubId == SubscriptionManager.INVALID_SUBSCRIPTION_ID || targetSubId < 0) {
            targetSubId = SubscriptionManager.getDefaultSmsSubscriptionId();
        }
        SmsManager smsMgr = (baseMgr != null && targetSubId >= 0)
            ? baseMgr.createForSubscriptionId(targetSubId)
            : SmsManager.getSmsManagerForSubscriptionId(targetSubId);
        return new PreparedBurstPlan(this, job, smsMgr, System.currentTimeMillis());
    }

    private void executeZeroAllocBurst(final ScheduleStore.JobConfig job, final PreparedBurstPlan plan) throws InterruptedException {
        final boolean parallelZeroGap = plan.hasMsg2 && (job.gapMs == 0);
        final AtomicBoolean buddyRelease = parallelZeroGap ? new AtomicBoolean(false) : null;
        final CountDownLatch buddyReady = parallelZeroGap ? new CountDownLatch(1) : null;
        final CountDownLatch buddyDone = parallelZeroGap ? new CountDownLatch(1) : null;
        // [0]=t2StartMonoNs, [1]=t2CorrectedMs, [2]=t2WallMs, [3]=t2IpcUs
        final long[] buddyStats = parallelZeroGap ? new long[4] : null;

        if (parallelZeroGap) {
            Thread buddy = new Thread(() -> {
                buddyReady.countDown();
                while (!buddyRelease.get()) {
                    Thread.onSpinWait();
                }
                long sMono = System.nanoTime();
                long cMs = ScheduleStore.currentCorrectedTimeMs(job);
                long wMs = System.currentTimeMillis();
                plan.fireMsg2();
                long ipcUs = (System.nanoTime() - sMono) / 1000L;
                buddyStats[0] = sMono;
                buddyStats[1] = cMs;
                buddyStats[2] = wMs;
                buddyStats[3] = ipcUs;
                buddyDone.countDown();
            }, "DualSmsParallelBuddy");
            buddy.setPriority(Thread.MAX_PRIORITY);
            buddy.start();
            buddyReady.await(200, TimeUnit.MILLISECONDS);
        }

        // === HOT PATH START: ZERO ALLOCATION & ZERO DISK I/O ===
        if (parallelZeroGap) {
            buddyRelease.set(true);
        }
        long t1StartMonoNs = System.nanoTime();
        long t1CorrectedMs = ScheduleStore.currentCorrectedTimeMs(job);
        long t1WallMs = System.currentTimeMillis();
        plan.fireMsg1();
        long t1IpcUs = (System.nanoTime() - t1StartMonoNs) / 1000L;

        long t2CorrectedMs = 0L;
        long t2WallMs = 0L;
        long t2IpcUs = 0L;
        long gapActualUs = 0L;

        if (plan.hasMsg2) {
            if (parallelZeroGap) {
                buddyDone.await(5000, TimeUnit.MILLISECONDS);
                gapActualUs = Math.abs(buddyStats[0] - t1StartMonoNs) / 1000L;
                t2CorrectedMs = buddyStats[1];
                t2WallMs = buddyStats[2];
                t2IpcUs = buddyStats[3];
            } else {
                long targetMonoNs = t1StartMonoNs + (job.gapMs * 1_000_000L);
                while (true) {
                    long remNs = targetMonoNs - System.nanoTime();
                    if (remNs <= 0L) {
                        break;
                    }
                    if (remNs > 15_000_000L) {
                        Thread.sleep(1L);
                    } else {
                        Thread.onSpinWait();
                    }
                }
                long t2StartMonoNs = System.nanoTime();
                gapActualUs = (t2StartMonoNs - t1StartMonoNs) / 1000L;
                t2CorrectedMs = ScheduleStore.currentCorrectedTimeMs(job);
                t2WallMs = System.currentTimeMillis();
                plan.fireMsg2();
                t2IpcUs = (System.nanoTime() - t2StartMonoNs) / 1000L;
            }
        }
        // === HOT PATH END: BOTH SMS DISPATCHED TO MODEM ===

        ScheduleStore.recordDispatchTimestamp(this, plan.batchId, 1, t1CorrectedMs);
        ScheduleStore.appendLogAt(
            this,
            t1CorrectedMs,
            "PHÁT LỆNH [TIN 1] -> " + plan.dest
                + " (" + job.msg1 + ") | Chuẩn NTP=" + ScheduleStore.formatPreciseTime(t1CorrectedMs)
                + " | Giờ máy=" + ScheduleStore.formatPreciseTime(t1WallMs)
                + " (Binder IPC=" + (t1IpcUs / 1000.0) + "ms)"
        );

        if (plan.hasMsg2) {
            ScheduleStore.recordDispatchTimestamp(this, plan.batchId, 2, t2CorrectedMs);
            ScheduleStore.appendLogAt(
                this,
                t2CorrectedMs,
                "PHÁT LỆNH [TIN 2] -> " + plan.dest
                    + " (" + job.msg2 + ") | Chuẩn NTP=" + ScheduleStore.formatPreciseTime(t2CorrectedMs)
                    + " | Giờ máy=" + ScheduleStore.formatPreciseTime(t2WallMs)
                    + " (Cách Tin 1=" + (gapActualUs / 1000.0) + "ms, Binder IPC=" + (t2IpcUs / 1000.0) + "ms)"
            );
        }
    }

    private ConnectivityManager.NetworkCallback prewarmCellularAndRefreshNtp(ConnectivityManager cm, int subId) {
        if (cm == null) {
            return null;
        }
        try {
            NetworkRequest.Builder builder = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && subId >= 0) {
                builder.setNetworkSpecifier(
                    new TelephonyNetworkSpecifier.Builder().setSubscriptionId(subId).build()
                );
            }
            final CountDownLatch latch = new CountDownLatch(1);
            final Network[] cellNet = new Network[1];

            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    cellNet[0] = network;
                    latch.countDown();
                }
            };
            cm.requestNetwork(builder.build(), cb, 900);
            boolean gotCell = latch.await(850, TimeUnit.MILLISECONDS);
            if (gotCell && cellNet[0] != null) {
                NtpTimeSync.SyncResult res = NtpTimeSync.queryBestOffset(cellNet[0], 650, 3);
                if (res.ok) {
                    ScheduleStore.saveNtpSync(this, res);
                    ScheduleStore.appendLog(
                        this,
                        "Pre-warm 4G/5G RRC_CONNECTED + Lọc SNTP (" + res.samplesSucceeded + " mẫu, minRTT="
                            + res.rttMs + "ms, offset=" + res.offsetMs + "ms)"
                    );
                } else {
                    ScheduleStore.appendLog(this, "Đã đánh thức sóng Cellular 4G/5G RRC_CONNECTED trước giờ bắn.");
                }
            }
            return cb;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public void onDestroy() {
        Thread t = workerThread;
        if (t != null) {
            t.interrupt();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
// [/VERIFIED-GOLDEN]
