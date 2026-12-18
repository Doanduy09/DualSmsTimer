// [VERIFIED-GOLDEN: alarm-and-smsc-rtt-receiver-v1.1 | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
package com.doanduy.dualsms;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telephony.SmsManager;

public final class AlarmReceiver extends BroadcastReceiver {
    public static final String ACTION_PREWAKE_ALARM = "com.doanduy.dualsms.ACTION_PREWAKE_ALARM";
    public static final String ACTION_SMS_SENT = "com.doanduy.dualsms.ACTION_SMS_SENT";
    public static final String ACTION_SMS_DELIVERED = "com.doanduy.dualsms.ACTION_SMS_DELIVERED";

    @Override
    public void onReceive(Context context, Intent intent) {
        ScheduleStore.JobConfig snapshot = ScheduleStore.load(context);
        long rxCorrectedMs = ScheduleStore.currentCorrectedTimeMs(snapshot);

        if (intent == null || intent.getAction() == null) {
            return;
        }
        String action = intent.getAction();
        if (ACTION_PREWAKE_ALARM.equals(action)) {
            if (snapshot.armed) {
                ScheduleStore.appendLogAt(context, rxCorrectedMs, "RTC Alarm đánh thức CPU trước giờ bắn -> Khởi chạy Engine...");
                SmsSchedulerService.startEngineService(context);
            }
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            if (snapshot.armed && snapshot.autoOptimalFireEpochMs() > rxCorrectedMs + 2000L) {
                SmsSchedulerService.scheduleExactWakeup(context, snapshot.autoOptimalFireEpochMs());
                ScheduleStore.appendLogAt(context, rxCorrectedMs, "Khôi phục lịch hẹn SMS sau khi khởi động lại máy.");
            } else if (snapshot.armed) {
                ScheduleStore.setArmed(context, false);
            }
        } else if (ACTION_SMS_SENT.equals(action)) {
            long batchId = intent.getLongExtra("batchId", 0L);
            int msgIdx = intent.getIntExtra("msgIndex", 1);
            int partIdx = intent.getIntExtra("partIndex", 1);
            int totalParts = intent.getIntExtra("totalParts", 1);
            int resultCode = getResultCode();
            int radioErr = intent.getIntExtra("errorCode", -1);
            String partTag = totalParts > 1 ? (" (phần " + partIdx + "/" + totalParts + ")") : "";

            if (resultCode == Activity.RESULT_OK) {
                long rttMs = (partIdx == 1 && batchId > 0L)
                    ? ScheduleStore.consumeDispatchTimestampAndSaveRtt(context, batchId, msgIdx, rxCorrectedMs)
                    : -1L;
                String rttInfo = (rttMs >= 0L) ? (" | SMSC_RTT=" + rttMs + "ms") : "";
                ScheduleStore.appendLogAt(
                    context,
                    rxCorrectedMs,
                    "ACK Tổng đài [TIN " + msgIdx + partTag + "]: THÀNH CÔNG (RESULT_OK / RP-ACK lúc "
                        + ScheduleStore.formatPreciseTime(rxCorrectedMs) + rttInfo + ")"
                );
            } else {
                ScheduleStore.appendLogAt(
                    context,
                    rxCorrectedMs,
                    "ACK Tổng đài [TIN " + msgIdx + partTag + "]: LỖI code="
                        + describeSmsError(resultCode) + " (rilErr=" + radioErr + ")"
                );
            }
        } else if (ACTION_SMS_DELIVERED.equals(action)) {
            int msgIdx = intent.getIntExtra("msgIndex", 1);
            ScheduleStore.appendLogAt(context, rxCorrectedMs, "Báo cáo [TIN " + msgIdx + "]: Đã tới đích (DELIVERED).");
        }
    }

    private static String describeSmsError(int code) {
        switch (code) {
            case SmsManager.RESULT_ERROR_GENERIC_FAILURE:
                return "GENERIC_FAILURE(1)";
            case SmsManager.RESULT_ERROR_RADIO_OFF:
                return "RADIO_OFF(2)";
            case SmsManager.RESULT_ERROR_NULL_PDU:
                return "NULL_PDU(3)";
            case SmsManager.RESULT_ERROR_NO_SERVICE:
                return "NO_SERVICE(4)";
            case SmsManager.RESULT_ERROR_LIMIT_EXCEEDED:
                return "LIMIT_EXCEEDED(5)";
            case SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED:
                return "SHORT_CODE_NOT_ALLOWED(7 - Bật quyền Gửi SMS đặc biệt/Premium SMS trong Cài đặt)";
            case SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED:
                return "SHORT_CODE_NEVER_ALLOWED(8 - Bật quyền Gửi SMS đặc biệt/Premium SMS trong Cài đặt)";
            default:
                return "ERR(" + code + ")";
        }
    }
}
// [/VERIFIED-GOLDEN]
