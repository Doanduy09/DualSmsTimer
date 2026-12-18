// [VERIFIED-GOLDEN: alarm-and-smsc-ack-receiver | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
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
        if (intent == null || intent.getAction() == null) {
            return;
        }
        String action = intent.getAction();
        if (ACTION_PREWAKE_ALARM.equals(action)) {
            ScheduleStore.JobConfig job = ScheduleStore.load(context);
            if (job.armed) {
                ScheduleStore.appendLog(context, "RTC Alarm đánh thức CPU trước giờ bắn -> Khởi chạy Engine...");
                SmsSchedulerService.startEngineService(context);
            }
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            ScheduleStore.JobConfig job = ScheduleStore.load(context);
            if (job.armed && job.targetEpochMs > System.currentTimeMillis() + 2000L) {
                SmsSchedulerService.scheduleExactWakeup(context, job.targetEpochMs);
                ScheduleStore.appendLog(context, "Khôi phục lịch hẹn SMS sau khi khởi động lại máy.");
            } else if (job.armed) {
                ScheduleStore.setArmed(context, false);
            }
        } else if (ACTION_SMS_SENT.equals(action)) {
            int msgIdx = intent.getIntExtra("msgIndex", 1);
            int partIdx = intent.getIntExtra("partIndex", 1);
            int totalParts = intent.getIntExtra("totalParts", 1);
            int resultCode = getResultCode();
            int radioErr = intent.getIntExtra("errorCode", -1);
            String partTag = totalParts > 1 ? (" (phần " + partIdx + "/" + totalParts + ")") : "";
            if (resultCode == Activity.RESULT_OK) {
                ScheduleStore.appendLog(
                    context,
                    "ACK Tổng đài [TIN " + msgIdx + partTag + "]: GỬI THÀNH CÔNG (RESULT_OK / RP-ACK)"
                );
            } else {
                ScheduleStore.appendLog(
                    context,
                    "ACK Tổng đài [TIN " + msgIdx + partTag + "]: LỖI code="
                        + describeSmsError(resultCode) + " (rilErr=" + radioErr + ")"
                );
            }
        } else if (ACTION_SMS_DELIVERED.equals(action)) {
            int msgIdx = intent.getIntExtra("msgIndex", 1);
            ScheduleStore.appendLog(context, "Báo cáo [TIN " + msgIdx + "]: Đã tới đích (DELIVERED).");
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
                return "SHORT_CODE_NOT_ALLOWED(7 - Hãy bật quyền Gửi SMS đặc biệt/Premium SMS trong Cài đặt)";
            case SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED:
                return "SHORT_CODE_NEVER_ALLOWED(8 - Hãy bật quyền Gửi SMS đặc biệt/Premium SMS trong Cài đặt)";
            default:
                return "ERR(" + code + ")";
        }
    }
}
// [/VERIFIED-GOLDEN]
