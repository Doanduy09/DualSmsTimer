// [VERIFIED-GOLDEN: oneui-dark-dashboard | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
package com.doanduy.dualsms;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int REQ_PERMS = 101;

    private final List<Integer> simSubIds = new ArrayList<>();
    private Spinner simSpinner;
    private EditText destInput;
    private EditText msg1Input;
    private CheckBox enableMsg2Check;
    private EditText msg2Input;
    private EditText hourInput;
    private EditText minInput;
    private EditText secInput;
    private EditText offsetMsInput;
    private EditText gapMsInput;
    private CheckBox useNtpCheck;
    private TextView statusBanner;
    private TextView clockView;
    private TextView ntpInfoView;
    private TextView logView;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable clockTicker = new Runnable() {
        @Override
        public void run() {
            updateLiveClock();
            uiHandler.postDelayed(this, 100L);
        }
    };

    private final BroadcastReceiver logReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshStatusAndLogs();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getWindow() != null) {
            getWindow().setStatusBarColor(Color.parseColor("#0B0F19"));
            getWindow().setNavigationBarColor(Color.parseColor("#0B0F19"));
        }
        setContentView(buildContentView());
        ensureRuntimePermissions();
        loadSavedFields();
        refreshSimList();
        refreshStatusAndLogs();
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(ScheduleStore.ACTION_LOG_UPDATED);
        registerReceiver(logReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        refreshSimList();
        refreshStatusAndLogs();
        uiHandler.post(clockTicker);
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(clockTicker);
        try {
            unregisterReceiver(logReceiver);
        } catch (Exception ignored) {}
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshSimList();
    }

    private View buildContentView() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0B0F19"));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        final int pad = dp(16);
        root.setPadding(pad, dp(52), pad, dp(40));
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime()
            );
            int safeTop = Math.max(bars.top, dp(38)) + dp(12);
            int safeBottom = Math.max(bars.bottom, dp(20)) + dp(20);
            root.setPadding(pad, safeTop, pad, safeBottom);
            return insets;
        });

        TextView title = new TextView(this);
        title.setText("Dual SMS Precision Timer");
        title.setTextColor(Color.parseColor("#F8FAFC"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        clockView = new TextView(this);
        clockView.setTextColor(Color.parseColor("#38BDF8"));
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        clockView.setTypeface(Typeface.MONOSPACE);
        clockView.setPadding(0, dp(4), 0, dp(10));
        root.addView(clockView);

        statusBanner = new TextView(this);
        statusBanner.setTextColor(Color.WHITE);
        statusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusBanner.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(statusBanner, marginParams(0, 0, 0, dp(12)));

        // Card 1: SIM & Destination
        LinearLayout simCard = createCard();
        simCard.addView(sectionTitle("1. Chọn SIM & Đầu số / Số nhận"));

        LinearLayout simRow = new LinearLayout(this);
        simRow.setOrientation(LinearLayout.HORIZONTAL);
        simRow.setGravity(Gravity.CENTER_VERTICAL);
        simSpinner = new Spinner(this);
        simSpinner.setBackground(roundedBg("#1E293B", "#334155"));
        simSpinner.setMinimumHeight(dp(44));
        simSpinner.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        spLp.rightMargin = dp(8);
        simRow.addView(simSpinner, spLp);

        Button reloadSimBtn = createSmallButton("Quét SIM", "#334155", v -> refreshSimList());
        simRow.addView(reloadSimBtn);
        simCard.addView(simRow, marginParams(0, dp(6), 0, dp(10)));

        simCard.addView(fieldLabel("Đầu số tổng đài hoặc SĐT nhận (VD: 191, 888, 999, 09xxxx):"));
        destInput = createInput("Nhập đầu số hoặc SĐT...", InputType.TYPE_CLASS_PHONE);
        simCard.addView(destInput, marginParams(0, dp(4), 0, 0));
        root.addView(simCard, marginParams(0, 0, 0, dp(12)));

        // Card 2: Messages
        LinearLayout msgCard = createCard();
        msgCard.addView(sectionTitle("2. Nội dung 2 Tin nhắn (Hỗ trợ Tiếng Việt & Tin dài)"));

        msgCard.addView(fieldLabel("Nội dung TIN 1:"));
        msg1Input = createMultilineInput("Nhập tùy ý nội dung Tin 1...");
        msgCard.addView(msg1Input, marginParams(0, dp(4), 0, dp(10)));

        enableMsg2Check = new CheckBox(this);
        enableMsg2Check.setText("Bắn kèm TIN 2 trong cùng giây");
        enableMsg2Check.setTextColor(Color.parseColor("#E2E8F0"));
        enableMsg2Check.setButtonTintList(ColorStateList.valueOf(Color.parseColor("#38BDF8")));
        enableMsg2Check.setChecked(true);
        enableMsg2Check.setOnCheckedChangeListener((btn, checked) -> msg2Input.setEnabled(checked));
        msgCard.addView(enableMsg2Check);

        msg2Input = createMultilineInput("Nhập tùy ý nội dung Tin 2...");
        msgCard.addView(msg2Input, marginParams(0, dp(4), 0, 0));
        root.addView(msgCard, marginParams(0, 0, 0, dp(12)));

        // Card 3: Exact Timing
        LinearLayout timeCard = createCard();
        timeCard.addView(sectionTitle("3. Hẹn Giờ : Phút : Giây & Căn chỉnh Mili-giây"));

        LinearLayout hmsRow = new LinearLayout(this);
        hmsRow.setOrientation(LinearLayout.HORIZONTAL);
        hourInput = createNumberBox("Giờ (0-23)");
        minInput = createNumberBox("Phút (0-59)");
        secInput = createNumberBox("Giây (0-59)");
        hmsRow.addView(wrapLabeled("Giờ (HH)", hourInput), weightParams(1f, dp(6)));
        hmsRow.addView(wrapLabeled("Phút (MM)", minInput), weightParams(1f, dp(6)));
        hmsRow.addView(wrapLabeled("Giây (SS)", secInput), weightParams(1f, 0));
        timeCard.addView(hmsRow, marginParams(0, dp(8), 0, dp(10)));

        Button fillPlus20sBtn = createSmallButton("Test nhanh (+20 giây tính từ hiện tại)", "#1E3A8A", v -> fillTimeOffsetSeconds(20));
        timeCard.addView(fillPlus20sBtn, marginParams(0, 0, 0, dp(10)));

        LinearLayout msRow = new LinearLayout(this);
        msRow.setOrientation(LinearLayout.HORIZONTAL);
        offsetMsInput = createNumberBox("80");
        gapMsInput = createNumberBox("0");
        msRow.addView(wrapLabeled("Điểm bắn đầu giây (ms)", offsetMsInput), weightParams(1f, dp(6)));
        msRow.addView(wrapLabeled("Độ trễ Tin 1 -> Tin 2 (ms)", gapMsInput), weightParams(1f, 0));
        timeCard.addView(msRow, marginParams(0, 0, 0, dp(8)));

        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        Button p0 = createSmallButton("Song song (Gap 0ms)", "#0F766E", v -> gapMsInput.setText("0"));
        Button p100 = createSmallButton("Giữ thứ tự 1->2 (Gap 100ms)", "#4338CA", v -> gapMsInput.setText("100"));
        presetRow.addView(p0, weightParams(1f, dp(6)));
        presetRow.addView(p100, weightParams(1f, 0));
        timeCard.addView(presetRow, marginParams(0, 0, 0, dp(10)));

        useNtpCheck = new CheckBox(this);
        useNtpCheck.setText("Tự bù độ lệch đồng hồ máy theo giờ chuẩn NTP");
        useNtpCheck.setTextColor(Color.parseColor("#E2E8F0"));
        useNtpCheck.setButtonTintList(ColorStateList.valueOf(Color.parseColor("#38BDF8")));
        useNtpCheck.setChecked(true);
        timeCard.addView(useNtpCheck);

        ntpInfoView = new TextView(this);
        ntpInfoView.setTextColor(Color.parseColor("#94A3B8"));
        ntpInfoView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        ntpInfoView.setPadding(0, dp(4), 0, dp(8));
        timeCard.addView(ntpInfoView);

        Button syncNtpBtn = createSmallButton("Đồng bộ giờ chuẩn NTP ngay", "#334155", v -> triggerManualNtpSync());
        timeCard.addView(syncNtpBtn);
        root.addView(timeCard, marginParams(0, 0, 0, dp(12)));

        // Action Buttons
        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        Button armBtn = createPrimaryButton("KÍCH HOẠT HẸN GIỜ", "#16A34A", v -> onArmClicked());
        Button cancelBtn = createPrimaryButton("HỦY LỊCH", "#DC2626", v -> onCancelClicked());
        actionRow.addView(armBtn, weightParams(1.4f, dp(8)));
        actionRow.addView(cancelBtn, weightParams(0.8f, 0));
        root.addView(actionRow, marginParams(0, 0, 0, dp(12)));

        // One UI Settings Helper Card
        LinearLayout permCard = createCard();
        permCard.addView(sectionTitle("4. Cấu hình Samsung One UI (Cho đầu số ngắn & Chạy ngầm)"));
        TextView hint = new TextView(this);
        hint.setText("Lưu ý trên Samsung Z Flip 5+: Để gửi vào đầu số ngắn (191, 888, 999, 8xxx...) không bị hỏi popup khi tắt màn hình, hãy vào Cài đặt -> Ứng dụng -> Truy cập đặc biệt -> Sử dụng dịch vụ tin nhắn đặc biệt (Premium SMS) -> chọn 'Luôn cho phép'.");
        hint.setTextColor(Color.parseColor("#CBD5E1"));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        permCard.addView(hint, marginParams(0, dp(4), 0, dp(8)));

        LinearLayout settingsRow = new LinearLayout(this);
        settingsRow.setOrientation(LinearLayout.HORIZONTAL);
        Button appInfoBtn = createSmallButton("Mở Cài đặt App & Pin", "#334155", v -> openAppDetailsSettings());
        Button reqPermBtn = createSmallButton("Cấp quyền SMS/SIM", "#334155", v -> ensureRuntimePermissions());
        settingsRow.addView(appInfoBtn, weightParams(1f, dp(6)));
        settingsRow.addView(reqPermBtn, weightParams(1f, 0));
        permCard.addView(settingsRow);
        root.addView(permCard, marginParams(0, 0, 0, dp(12)));

        // Logs Card
        LinearLayout logCard = createCard();
        LinearLayout logHeader = new LinearLayout(this);
        logHeader.setOrientation(LinearLayout.HORIZONTAL);
        logHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView logTitle = sectionTitle("5. Nhật ký phát lệnh & Phản hồi tổng đài (ms)");
        logHeader.addView(logTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        logHeader.addView(createSmallButton("Xóa log", "#334155", v -> ScheduleStore.clearLogs(this)));
        logCard.addView(logHeader);

        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        logView.setTextColor(Color.parseColor("#A7F3D0"));
        logView.setBackground(roundedBg("#020617", "#1E293B"));
        logView.setPadding(dp(10), dp(10), dp(10), dp(10));
        logView.setMinLines(6);
        logCard.addView(logView, marginParams(0, dp(8), 0, 0));
        root.addView(logCard);

        scroll.addView(root);
        return scroll;
    }

    private void ensureRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        String[] perms = {
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.POST_NOTIFICATIONS
        };
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                needed.add(p);
            }
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMS);
        }
    }

    private void refreshSimList() {
        simSubIds.clear();
        List<String> labels = new ArrayList<>();
        int savedSubId = ScheduleStore.load(this).subId;
        int selectedIdx = 0;

        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            try {
                SubscriptionManager sm = getSystemService(SubscriptionManager.class);
                List<SubscriptionInfo> active = (sm != null) ? sm.getActiveSubscriptionInfoList() : null;
                if (active != null) {
                    for (SubscriptionInfo info : active) {
                        int subId = info.getSubscriptionId();
                        int slot = info.getSimSlotIndex() + 1;
                        String type = info.isEmbedded() ? "eSIM" : ("SIM " + slot);
                        CharSequence carrier = info.getCarrierName();
                        String label = type + " - " + (carrier != null ? carrier : "Nhà mạng") + " (subId=" + subId + ")";
                        if (subId == savedSubId) {
                            selectedIdx = simSubIds.size();
                        }
                        simSubIds.add(subId);
                        labels.add(label);
                    }
                }
            } catch (Exception ignored) {}
        }

        if (labels.isEmpty()) {
            int defSub = SubscriptionManager.getDefaultSmsSubscriptionId();
            simSubIds.add(defSub);
            labels.add("SIM mặc định gửi SMS (subId=" + defSub + ")");
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
            this,
            android.R.layout.simple_spinner_item,
            labels
        ) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(Color.parseColor("#F8FAFC"));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                tv.setPadding(dp(4), dp(8), dp(4), dp(8));
                return tv;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setTextColor(Color.parseColor("#F8FAFC"));
                tv.setBackgroundColor(Color.parseColor("#1E293B"));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                tv.setPadding(dp(14), dp(12), dp(14), dp(12));
                return tv;
            }
        };
        simSpinner.setAdapter(adapter);
        if (selectedIdx >= 0 && selectedIdx < labels.size()) {
            simSpinner.setSelection(selectedIdx);
        }
    }

    private void loadSavedFields() {
        ScheduleStore.JobConfig job = ScheduleStore.load(this);
        destInput.setText(job.destination);
        msg1Input.setText(job.msg1);
        enableMsg2Check.setChecked(job.enableMsg2);
        msg2Input.setText(job.msg2);
        msg2Input.setEnabled(job.enableMsg2);
        offsetMsInput.setText(String.valueOf(job.intraSecondOffsetMs));
        gapMsInput.setText(String.valueOf(job.gapMs));
        useNtpCheck.setChecked(job.useNtpOffset);

        Calendar cal = Calendar.getInstance();
        if (job.targetEpochMs > System.currentTimeMillis()) {
            cal.setTimeInMillis(job.targetEpochMs);
        } else {
            cal.add(Calendar.MINUTE, 1);
            cal.set(Calendar.SECOND, 0);
        }
        hourInput.setText(String.format("%02d", cal.get(Calendar.HOUR_OF_DAY)));
        minInput.setText(String.format("%02d", cal.get(Calendar.MINUTE)));
        secInput.setText(String.format("%02d", cal.get(Calendar.SECOND)));
    }

    private void fillTimeOffsetSeconds(int addSeconds) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.SECOND, addSeconds);
        hourInput.setText(String.format("%02d", cal.get(Calendar.HOUR_OF_DAY)));
        minInput.setText(String.format("%02d", cal.get(Calendar.MINUTE)));
        secInput.setText(String.format("%02d", cal.get(Calendar.SECOND)));
    }

    private void triggerManualNtpSync() {
        ntpInfoView.setText("Đang đo độ lệch đồng hồ qua NTP...");
        new Thread(() -> {
            NtpTimeSync.SyncResult res = NtpTimeSync.queryBestOffset(null);
            uiHandler.post(() -> {
                if (res.ok) {
                    ScheduleStore.saveNtpOffset(this, res.offsetMs);
                    ScheduleStore.appendLog(
                        this,
                        "Đồng bộ NTP (" + res.server + "): lệch=" + res.offsetMs + "ms, RTT=" + res.rttMs + "ms"
                    );
                    refreshStatusAndLogs();
                } else {
                    ntpInfoView.setText("Lỗi NTP: " + res.error);
                }
            });
        }).start();
    }

    private void onArmClicked() {
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            ensureRuntimePermissions();
            Toast.makeText(this, "Vui lòng cấp quyền Gửi SMS trước!", Toast.LENGTH_LONG).show();
            return;
        }

        String dest = destInput.getText().toString().trim();
        String m1 = msg1Input.getText().toString();
        boolean useM2 = enableMsg2Check.isChecked();
        String m2 = msg2Input.getText().toString();

        if (dest.isEmpty()) {
            Toast.makeText(this, "Chưa nhập đầu số / SĐT nhận!", Toast.LENGTH_SHORT).show();
            return;
        }
        if (m1.isEmpty()) {
            Toast.makeText(this, "Chưa nhập nội dung Tin 1!", Toast.LENGTH_SHORT).show();
            return;
        }
        if (useM2 && m2.isEmpty()) {
            Toast.makeText(this, "Chưa nhập nội dung Tin 2 (hoặc bỏ tích Tin 2)!", Toast.LENGTH_SHORT).show();
            return;
        }

        int hour = parseIntSafe(hourInput.getText().toString(), -1);
        int min = parseIntSafe(minInput.getText().toString(), -1);
        int sec = parseIntSafe(secInput.getText().toString(), -1);
        if (hour < 0 || hour > 23 || min < 0 || min > 59 || sec < 0 || sec > 59) {
            Toast.makeText(this, "Giờ:Phút:Giây không hợp lệ!", Toast.LENGTH_SHORT).show();
            return;
        }

        int offsetMs = ScheduleStore.clamp(parseIntSafe(offsetMsInput.getText().toString(), 80), 0, 900);
        int gapMs = ScheduleStore.clamp(parseIntSafe(gapMsInput.getText().toString(), 0), 0, 900);

        if (useM2 && !ScheduleStore.fitsWithinSingleSecondWindow(offsetMs, gapMs)) {
            Toast.makeText(
                this,
                "Cảnh báo: Offset + Gap > 850ms có thể làm Tin 2 tràn sang giây kế tiếp!",
                Toast.LENGTH_LONG
            ).show();
        }

        int pos = simSpinner.getSelectedItemPosition();
        int subId = (pos >= 0 && pos < simSubIds.size())
            ? simSubIds.get(pos)
            : SubscriptionManager.getDefaultSmsSubscriptionId();

        long targetEpochMs = ScheduleStore.computeNextTargetEpochMs(System.currentTimeMillis(), hour, min, sec);
        boolean useNtp = useNtpCheck.isChecked();

        ScheduleStore.saveJob(this, true, subId, dest, m1, m2, useM2, targetEpochMs, offsetMs, gapMs, useNtp);
        ScheduleStore.JobConfig saved = ScheduleStore.load(this);
        SmsSchedulerService.armSchedule(this, saved);

        ScheduleStore.appendLog(
            this,
            "ĐÃ KHÓA MỤC TIÊU: Đầu số=" + dest
                + " | SIM subId=" + subId
                + " | Mốc bắn=" + ScheduleStore.formatFullDateTime(targetEpochMs + offsetMs)
                + " | Gap=" + gapMs + "ms"
        );
        refreshStatusAndLogs();
        Toast.makeText(this, "Đã hẹn giờ bắn SMS chính xác!", Toast.LENGTH_SHORT).show();
    }

    private void onCancelClicked() {
        SmsSchedulerService.cancelSchedule(this);
        ScheduleStore.appendLog(this, "Đã hủy lịch hẹn gửi SMS.");
        refreshStatusAndLogs();
    }

    private void openAppDetailsSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", getPackageName(), null));
        startActivity(intent);
    }

    private void updateLiveClock() {
        ScheduleStore.JobConfig job = ScheduleStore.load(this);
        long now = System.currentTimeMillis();
        long ntpNow = now + job.ntpOffsetMs;
        String text = "Giờ máy: " + ScheduleStore.formatPreciseTime(now)
            + " | NTP: " + ScheduleStore.formatPreciseTime(ntpNow);
        if (job.armed) {
            long rem = (job.targetEpochMs + job.intraSecondOffsetMs) - (job.useNtpOffset ? ntpNow : now);
            if (rem > 0) {
                text += String.format(" (Còn %.1fs)", rem / 1000.0);
            }
        }
        clockView.setText(text);
    }

    private void refreshStatusAndLogs() {
        ScheduleStore.JobConfig job = ScheduleStore.load(this);
        if (job.armed) {
            statusBanner.setBackground(roundedBg("#064E3B", "#10B981"));
            statusBanner.setText(
                "TRẠNG THÁI: ĐANG CANH GIỜ -> " + job.destination
                    + "\nMốc phát hỏa: " + ScheduleStore.formatFullDateTime(job.targetEpochMs + job.intraSecondOffsetMs)
                    + " (Tin 2: " + (job.enableMsg2 ? ("BẬT, gap=" + job.gapMs + "ms") : "TẮT") + ")"
            );
        } else {
            statusBanner.setBackground(roundedBg("#1E293B", "#475569"));
            statusBanner.setText("TRẠNG THÁI: CHỜ LỆNH (Chưa có lịch hẹn kích hoạt)");
        }
        ntpInfoView.setText("Độ lệch NTP đã lưu: " + job.ntpOffsetMs + " ms (dương = đồng hồ máy đang chậm hơn chuẩn)");
        String logs = ScheduleStore.getLogs(this);
        logView.setText(logs.isEmpty() ? "Chưa có nhật ký." : logs);
    }

    private static int parseIntSafe(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg("#111827", "#1F2937"));
        int p = dp(14);
        card.setPadding(p, p, p, p);
        return card;
    }

    private GradientDrawable roundedBg(String fillHex, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(dp(10));
        gd.setStroke(dp(1), Color.parseColor(strokeHex));
        return gd;
    }

    private TextView sectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#F1F5F9"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView fieldLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#94A3B8"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        return tv;
    }

    private EditText createInput(String hint, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextColor(Color.WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        et.setInputType(inputType);
        et.setBackground(roundedBg("#1E293B", "#334155"));
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        return et;
    }

    private EditText createMultilineInput(String hint) {
        EditText et = createInput(hint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(2);
        et.setMaxLines(4);
        et.setGravity(Gravity.TOP | Gravity.START);
        return et;
    }

    private EditText createNumberBox(String hint) {
        EditText et = createInput(hint, InputType.TYPE_CLASS_NUMBER);
        et.setGravity(Gravity.CENTER);
        return et;
    }

    private LinearLayout wrapLabeled(String label, View child) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(fieldLabel(label));
        box.addView(child, marginParams(0, dp(4), 0, 0));
        return box;
    }

    private Button createPrimaryButton(String text, String colorHex, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setBackground(roundedBg(colorHex, colorHex));
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        b.setOnClickListener(listener);
        return b;
    }

    private Button createSmallButton(String text, String colorHex, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(Color.parseColor("#E2E8F0"));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setBackground(roundedBg(colorHex, "#475569"));
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setOnClickListener(listener);
        return b;
    }

    private LinearLayout.LayoutParams marginParams(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private LinearLayout.LayoutParams weightParams(float weight, int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            weight
        );
        lp.rightMargin = rightMargin;
        return lp;
    }

    private int dp(int val) {
        return Math.round(
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                val,
                getResources().getDisplayMetrics()
            )
        );
    }
}
// [/VERIFIED-GOLDEN]
