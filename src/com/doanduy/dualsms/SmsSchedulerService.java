// [VERIFIED-GOLDEN: dual-sms-precision-engine | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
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
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class SmsSchedulerService extends Service {
    private static final String CHANNEL_ID = "dual_sms_timer_channel";
    private static final int NOTIF_ID = 1001;
    private static final long PREWAKE_LEAD_MS = 12000L;
    private static final long RADIO_WARM_LEAD_MS = 4000L;
    private static final long SPIN_THRESHOLD_MS = 12L;

    private volatile Thread workerThread;
    private volatile long activeJobId = 0L;

    public static void armSchedule(Context ctx, ScheduleStore.JobConfig job) {
        long now = System.currentTimeMillis();
        long delta = job.targetEpochMs - now;
        if (delta <= PREWAKE_LEAD_MS + 2000L) {
            cancelAlarmOnly(ctx);
            startEngineService(ctx);
        } else {
            ctx.stopService(new Intent(ctx, SmsSchedulerService.class));
            scheduleExactWakeup(ctx, job.targetEpochMs);
        }
    }

    public static void scheduleExactWakeup(Context ctx, long targetEpochMs) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        if (am == null) {
            return;
        }
        long wakeAt = Math.max(System.currentTimeMillis() + 500L, targetEpochMs - PREWAKE_LEAD_MS);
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
        PromoteToForeground("Đang canh giờ chuẩn mili-giây để gửi SMS...");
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

    private void PromoteToForeground(String statusText) {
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
            .setContentTitle("Dual SMS Timer đang kích hoạt")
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

    private void runCountdownAndFire(final long boundJobId) {
        PowerManager pm = getSystemService(PowerManager.class);
        PowerManager.WakeLock wakeLock = null;
        final ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        final AtomicReference<ConnectivityManager.NetworkCallback> cellCbRef = new AtomicReference<>(null);
        boolean shouldStopService = false;

        try {
            ScheduleStore.JobConfig job = ScheduleStore.load(this);
            if (!job.armed || job.jobId != boundJobId) {
                return;
            }

            final AtomicLong liveNtpOffset = new AtomicLong(job.useNtpOffset ? job.ntpOffsetMs : 0L);
            long fireCorrectedMs = job.targetEpochMs + job.intraSecondOffsetMs;

            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dualsms:PrecisionFireLock");
                long maxHoldMs = Math.max(15000L, (fireCorrectedMs - (System.currentTimeMillis() + liveNtpOffset.get())) + 10000L);
                wakeLock.acquire(Math.min(maxHoldMs, 180000L));
            }

            boolean radioWarmed = false;

            while (!Thread.currentThread().isInterrupted()) {
                ScheduleStore.JobConfig latest = ScheduleStore.load(this);
                if (!latest.armed || latest.jobId != boundJobId) {
                    return;
                }
                job = latest;
                fireCorrectedMs = job.targetEpochMs + job.intraSecondOffsetMs;

                long ntpOffset = liveNtpOffset.get();
                long correctedNow = System.currentTimeMillis() + ntpOffset;
                long remainingMs = fireCorrectedMs - correctedNow;

                if (!radioWarmed && remainingMs <= RADIO_WARM_LEAD_MS) {
                    radioWarmed = true;
                    final int warmSubId = job.subId;
                    final boolean applyNtp = job.useNtpOffset;
                    Thread warmThread = new Thread(() -> {
                        ConnectivityManager.NetworkCallback cb = prewarmCellularAndRefreshNtp(cm, warmSubId, applyNtp, liveNtpOffset);
                        cellCbRef.set(cb);
                    }, "CellularPrewarmThread");
                    warmThread.setDaemon(true);
                    warmThread.start();
                }

                if (remainingMs <= 0L) {
                    break;
                }

                if (remainingMs > 200L) {
                    Thread.sleep(Math.min(remainingMs - 100L, 250L));
                } else if (remainingMs > SPIN_THRESHOLD_MS) {
                    Thread.sleep(1L);
                } else {
                    Thread.onSpinWait();
                }
            }

            if (!Thread.currentThread().isInterrupted()) {
                ScheduleStore.JobConfig finalJob = ScheduleStore.load(this);
                if (finalJob.armed && finalJob.jobId == boundJobId) {
                    dispatchBurst(finalJob, liveNtpOffset.get());
                    ScheduleStore.disarmIfMatchingJob(this, boundJobId);
                    shouldStopService = true;
                }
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
            if (wakeLock != null && wakeLock.isHeld()) {
                try {
                    wakeLock.release();
                } catch (Exception ignored) {}
            }
            if (shouldStopService || !ScheduleStore.load(this).armed) {
                activeJobId = 0L;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        }
    }

    private ConnectivityManager.NetworkCallback prewarmCellularAndRefreshNtp(
            ConnectivityManager cm,
            int subId,
            boolean applyNtp,
            AtomicLong liveNtpOffset) {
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
                NtpTimeSync.SyncResult res = NtpTimeSync.queryBestOffset(cellNet[0], 750);
                if (res.ok) {
                    ScheduleStore.saveNtpOffset(this, res.offsetMs);
                    if (applyNtp) {
                        liveNtpOffset.set(res.offsetMs);
                    }
                    ScheduleStore.appendLog(
                        this,
                        "Pre-warm 4G/5G RRC_CONNECTED thành công (NTP offset=" + res.offsetMs + "ms, RTT=" + res.rttMs + "ms)"
                    );
                } else {
                    ScheduleStore.appendLog(this, "Đã đánh thức sóng Cellular 4G/5G trước giờ bắn.");
                }
            }
            return cb;
        } catch (Exception e) {
            return null;
        }
    }

    private void dispatchBurst(ScheduleStore.JobConfig job, long ntpOffset) throws InterruptedException {
        SmsManager baseMgr = getSystemService(SmsManager.class);
        int targetSubId = job.subId;
        if (targetSubId == SubscriptionManager.INVALID_SUBSCRIPTION_ID || targetSubId < 0) {
            targetSubId = SubscriptionManager.getDefaultSmsSubscriptionId();
        }
        SmsManager smsMgr = (baseMgr != null && targetSubId >= 0)
            ? baseMgr.createForSubscriptionId(targetSubId)
            : SmsManager.getSmsManagerForSubscriptionId(targetSubId);

        long batchId = System.currentTimeMillis();

        long t1Local = System.currentTimeMillis();
        sendSingleOrMultipart(smsMgr, job.destination, job.msg1, batchId, 1);
        long t1Done = System.currentTimeMillis();
        ScheduleStore.appendLog(
            this,
            "ĐÃ PHÁT LỆNH [TIN 1] -> " + job.destination
                + " | Giờ máy=" + ScheduleStore.formatPreciseTime(t1Local)
                + " | Giờ chuẩn NTP=" + ScheduleStore.formatPreciseTime(t1Local + ntpOffset)
                + " (IPC=" + (t1Done - t1Local) + "ms)"
        );

        if (job.enableMsg2 && !job.msg2.isEmpty()) {
            if (job.gapMs > 0) {
                long targetMsg2Ms = t1Local + job.gapMs;
                while (true) {
                    long rem = targetMsg2Ms - System.currentTimeMillis();
                    if (rem <= 0L) {
                        break;
                    }
                    if (rem > SPIN_THRESHOLD_MS) {
                        Thread.sleep(1L);
                    } else {
                        Thread.onSpinWait();
                    }
                }
            }
            long t2Local = System.currentTimeMillis();
            sendSingleOrMultipart(smsMgr, job.destination, job.msg2, batchId, 2);
            long t2Done = System.currentTimeMillis();
            ScheduleStore.appendLog(
                this,
                "ĐÃ PHÁT LỆNH [TIN 2] -> " + job.destination
                    + " | Giờ máy=" + ScheduleStore.formatPreciseTime(t2Local)
                    + " | Giờ chuẩn NTP=" + ScheduleStore.formatPreciseTime(t2Local + ntpOffset)
                    + " (Cách Tin 1=" + (t2Local - t1Local) + "ms, IPC=" + (t2Done - t2Local) + "ms)"
            );
        }
    }

    private void sendSingleOrMultipart(
            SmsManager smsMgr,
            String dest,
            String body,
            long batchId,
            int msgIndex) {
        ArrayList<String> parts = smsMgr.divideMessage(body);
        int flagMutable = PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;

        if (parts == null || parts.size() <= 1) {
            PendingIntent sentPi = buildCallbackPi(AlarmReceiver.ACTION_SMS_SENT, batchId, msgIndex, 1, 1, flagMutable);
            PendingIntent delivPi = buildCallbackPi(AlarmReceiver.ACTION_SMS_DELIVERED, batchId, msgIndex, 1, 1, flagMutable);
            smsMgr.sendTextMessage(dest, null, body, sentPi, delivPi);
        } else {
            int count = parts.size();
            ArrayList<PendingIntent> sentList = new ArrayList<>(count);
            ArrayList<PendingIntent> delivList = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                sentList.add(buildCallbackPi(AlarmReceiver.ACTION_SMS_SENT, batchId, msgIndex, i + 1, count, flagMutable));
                delivList.add(buildCallbackPi(AlarmReceiver.ACTION_SMS_DELIVERED, batchId, msgIndex, i + 1, count, flagMutable));
            }
            smsMgr.sendMultipartTextMessage(dest, null, parts, sentList, delivList);
        }
    }

    private PendingIntent buildCallbackPi(
            String action,
            long batchId,
            int msgIndex,
            int partIndex,
            int totalParts,
            int flags) {
        Intent intent = new Intent(this, AlarmReceiver.class);
        intent.setAction(action);
        intent.setData(Uri.parse("dualsms://cb/" + action + "/" + batchId + "/" + msgIndex + "/" + partIndex));
        intent.putExtra("msgIndex", msgIndex);
        intent.putExtra("partIndex", partIndex);
        intent.putExtra("totalParts", totalParts);
        return PendingIntent.getBroadcast(this, (msgIndex * 100) + partIndex, intent, flags);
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
