// [VERIFIED-GOLDEN: oneui-simple-onetap-ui-v2.0 | 2026-12-18 | DO NOT MODIFY UNLESS TARGETED]
package com.doanduy.dualsms;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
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
    private EditText msg2Input;
    private EditText hourInput;
    private EditText minInput;
    private EditText secInput;
    private TextView statusBanner;
    private TextView radioRadarBanner;
    private TextView clockView;
    private TextView logView;
    private Button unrestrictBatteryBtn;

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
        refreshRadioAndBatteryRadar();
        refreshStatusAndLogs();
        syncNtpSilently(null);
        handleQuickArmIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleQuickArmIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(ScheduleStore.ACTION_LOG_UPDATED);
        registerReceiver(logReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        refreshSimList();
        refreshRadioAndBatteryRadar();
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
        refreshRadioAndBatteryRadar();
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
        title.setText("Hẹn Giờ Gửi 2 Tin Nhắn Cùng Giây");
        title.setTextColor(Color.parseColor("#F8FAFC"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        clockView = new TextView(this);
        clockView.setTextColor(Color.parseColor("#38BDF8"));
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        clockView.setTypeface(Typeface.MONOSPACE);
        clockView.setPadding(0, dp(4), 0, dp(8));
        root.addView(clockView);

        radioRadarBanner = new TextView(this);
        radioRadarBanner.setTextColor(Color.WHITE);
        radioRadarBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        radioRadarBanner.setPadding(dp(12), dp(8), dp(12), dp(8));
        root.addView(radioRadarBanner, marginParams(0, 0, 0, dp(8)));

        statusBanner = new TextView(this);
        statusBanner.setTextColor(Color.WHITE);
        statusBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        statusBanner.setTypeface(Typeface.DEFAULT_BOLD);
        statusBanner.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(statusBanner, marginParams(0, 0, 0, dp(12)));

        // Main Single Simple Card: SIM + Number + Msg1 + Msg2 + Time + 1 Button
        LinearLayout mainCard = createCard();

        mainCard.addView(fieldLabel("SIM gửi tin:"));
        simSpinner = new Spinner(this);
        simSpinner.setBackground(roundedBg("#1E293B", "#334155"));
        simSpinner.setMinimumHeight(dp(44));
        simSpinner.setPadding(dp(10), dp(4), dp(10), dp(4));
        simSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                refreshRadioAndBatteryRadar();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        mainCard.addView(simSpinner, marginParams(0, dp(4), 0, dp(12)));

        mainCard.addView(fieldLabel("Số điện thoại hoặc Đầu số nhận (VD: 888, 191, 999, 09xxxx):"));
        destInput = createInput("Nhập số hoặc đầu số...", InputType.TYPE_CLASS_PHONE);
        mainCard.addView(destInput, marginParams(0, dp(4), 0, dp(12)));

        mainCard.addView(fieldLabel("Nội dung Tin nhắn 1:"));
        msg1Input = createMultilineInput("Nhập nội dung tin 1...");
        mainCard.addView(msg1Input, marginParams(0, dp(4), 0, dp(12)));

        mainCard.addView(fieldLabel("Nội dung Tin nhắn 2 (bắn cùng giây với Tin 1 — bỏ trống nếu chỉ gửi 1 tin):"));
        msg2Input = createMultilineInput("Nhập nội dung tin 2...");
        mainCard.addView(msg2Input, marginParams(0, dp(4), 0, dp(14)));

        mainCard.addView(fieldLabel("Giờ hẹn gửi (Ví dụ nhập 23 : 59 -> tự động căn đúng 23:59:00):"));
        LinearLayout hmsRow = new LinearLayout(this);
        hmsRow.setOrientation(LinearLayout.HORIZONTAL);
        hourInput = createNumberBox("23");
        minInput = createNumberBox("59");
        secInput = createNumberBox("00");
        hmsRow.addView(wrapLabeled("Giờ", hourInput), weightParams(1f, dp(8)));
        hmsRow.addView(wrapLabeled("Phút", minInput), weightParams(1f, dp(8)));
        hmsRow.addView(wrapLabeled("Giây (mặc định 00)", secInput), weightParams(1.1f, 0));
        mainCard.addView(hmsRow, marginParams(0, dp(6), 0, dp(16)));

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        Button armBtn = createPrimaryButton("HẸN GIỜ GỬI", "#16A34A", v -> onArmClicked());
        Button cancelBtn = createPrimaryButton("HỦY", "#DC2626", v -> onCancelClicked());
        actionRow.addView(armBtn, weightParams(1.6f, dp(8)));
        actionRow.addView(cancelBtn, weightParams(0.7f, 0));
        mainCard.addView(actionRow);

        unrestrictBatteryBtn = createSmallButton("Bật Pin Không Hạn Chế (One UI)", "#B45309", v -> requestIgnoreBatteryOpt());
        mainCard.addView(unrestrictBatteryBtn, marginParams(0, dp(10), 0, 0));

        root.addView(mainCard, marginParams(0, 0, 0, dp(12)));

        // Compact Logs Card
        LinearLayout logCard = createCard();
        LinearLayout logHeader = new LinearLayout(this);
        logHeader.setOrientation(LinearLayout.HORIZONTAL);
        logHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView logTitle = sectionTitle("Nhật ký gửi & Xác nhận Tổng đài");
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

    private void handleQuickArmIntent(Intent intent) {
        if (intent == null || !"true".equalsIgnoreCase(intent.getStringExtra("auto_arm"))) {
            return;
        }
        intent.removeExtra("auto_arm");
        String dest = intent.getStringExtra("dest");
        String m1 = intent.getStringExtra("msg1");
        String m2 = intent.getStringExtra("msg2");
        int subId = intent.getIntExtra("sub_id", -1);
        int targetH = intent.getIntExtra("hour", -1);
        int targetM = intent.getIntExtra("min", -1);
        int targetS = intent.getIntExtra("sec", 0);

        if (dest != null) destInput.setText(dest);
        if (m1 != null) msg1Input.setText(m1);
        if (m2 != null) msg2Input.setText(m2);
        if (subId >= 0) {
            for (int i = 0; i < simSubIds.size(); i++) {
                if (simSubIds.get(i) == subId) {
                    simSpinner.setSelection(i);
                    break;
                }
            }
        }
        if (targetH >= 0 && targetM >= 0) {
            hourInput.setText(String.format("%02d", targetH));
            minInput.setText(String.format("%02d", targetM));
            secInput.setText(String.format("%02d", targetS));
        }
        onArmClicked();
    }

    private void syncNtpSilently(Runnable onComplete) {
        new Thread(() -> {
            NtpTimeSync.SyncResult res = NtpTimeSync.queryBestOffset(null, 1400, 4);
            uiHandler.post(() -> {
                if (res.ok) {
                    ScheduleStore.saveNtpSync(this, res);
                }
                if (onComplete != null) {
                    onComplete.run();
                }
            });
        }).start();
    }

    private void onArmClicked() {
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            ensureRuntimePermissions();
            Toast.makeText(this, "Vui lòng bấm Cho phép quyền Gửi SMS!", Toast.LENGTH_LONG).show();
            return;
        }
        if (Settings.Global.getInt(getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) != 0) {
            Toast.makeText(this, "Máy đang bật Chế độ máy bay — hãy tắt trước khi hẹn giờ!", Toast.LENGTH_LONG).show();
            return;
        }

        final String dest = destInput.getText().toString().trim();
        final String m1 = msg1Input.getText().toString();
        final String m2 = msg2Input.getText().toString();
        final boolean hasM2 = !m2.isEmpty();

        if (dest.isEmpty()) {
            Toast.makeText(this, "Vui lòng nhập số điện thoại hoặc đầu số!", Toast.LENGTH_SHORT).show();
            return;
        }
        if (m1.isEmpty()) {
            Toast.makeText(this, "Vui lòng nhập nội dung Tin nhắn 1!", Toast.LENGTH_SHORT).show();
            return;
        }

        final int hour = parseIntSafe(hourInput.getText().toString(), -1);
        final int min = parseIntSafe(minInput.getText().toString(), -1);
        final int sec = ScheduleStore.parseOptionalSecond(secInput.getText().toString());
        if (hour < 0 || hour > 23 || min < 0 || min > 59 || sec < 0) {
            Toast.makeText(this, "Giờ / Phút không hợp lệ!", Toast.LENGTH_SHORT).show();
            return;
        }
        secInput.setText(String.format("%02d", sec));

        int pos = simSpinner.getSelectedItemPosition();
        final int subId = (pos >= 0 && pos < simSubIds.size())
            ? simSubIds.get(pos)
            : SubscriptionManager.getDefaultSmsSubscriptionId();

        statusBanner.setBackground(roundedBg("#1E3A8A", "#3B82F6"));
        statusBanner.setText("Đang tự động chuẩn hóa giờ quốc tế & khóa lịch...");

        // Auto-sync SNTP first so user never has to press any NTP button manually
        syncNtpSilently(() -> {
            ScheduleStore.JobConfig current = ScheduleStore.load(this);
            long refNow = ScheduleStore.currentCorrectedTimeMs(current);
            long targetEpochMs = ScheduleStore.computeNextTargetEpochMs(refNow, hour, min, sec);

            ScheduleStore.saveJob(this, true, subId, dest, m1, m2, hasM2, targetEpochMs);
            ScheduleStore.JobConfig saved = ScheduleStore.load(this);
            SmsSchedulerService.armSchedule(this, saved);

            long autoPreFireDeltaMs = targetEpochMs - saved.autoOptimalFireEpochMs();
            ScheduleStore.appendLog(
                this,
                "ĐÃ HẸN GIỜ: Gửi tới " + dest
                    + " đúng " + ScheduleStore.formatTargetSecond(targetEpochMs)
                    + " (" + (hasM2 ? "2 tin cùng giây" : "1 tin")
                    + ", tự động bù đồng hồ=" + saved.ntpOffsetMs + "ms, tự căn sóng=" + autoPreFireDeltaMs + "ms)"
            );
            refreshStatusAndLogs();
            Toast.makeText(
                this,
                "Đã hẹn gửi lúc " + String.format("%02d:%02d:%02d", hour, min, sec) + "!",
                Toast.LENGTH_SHORT
            ).show();
        });
    }

    private void onCancelClicked() {
        SmsSchedulerService.cancelSchedule(this);
        ScheduleStore.appendLog(this, "Đã hủy lịch hẹn gửi tin nhắn.");
        refreshStatusAndLogs();
    }

    private void refreshRadioAndBatteryRadar() {
        boolean airplane = Settings.Global.getInt(getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
        PowerManager pm = getSystemService(PowerManager.class);
        boolean batteryFree = (pm != null) && pm.isIgnoringBatteryOptimizations(getPackageName());

        if (unrestrictBatteryBtn != null) {
            unrestrictBatteryBtn.setVisibility(batteryFree ? View.GONE : View.VISIBLE);
        }

        if (airplane) {
            radioRadarBanner.setBackground(roundedBg("#7F1D1D", "#EF4444"));
            radioRadarBanner.setText("CẢNH BÁO: Máy đang bật CHẾ ĐỘ MÁY BAY!");
            return;
        }

        String netLabel = "Sóng di động";
        boolean highSpeedImsCapable = true;
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            try {
                int pos = simSpinner.getSelectedItemPosition();
                int subId = (pos >= 0 && pos < simSubIds.size())
                    ? simSubIds.get(pos)
                    : SubscriptionManager.getDefaultSmsSubscriptionId();
                TelephonyManager tm = getSystemService(TelephonyManager.class);
                if (tm != null && subId >= 0) {
                    tm = tm.createForSubscriptionId(subId);
                }
                if (tm != null) {
                    int dataType = tm.getDataNetworkType();
                    int voiceType = tm.getVoiceNetworkType();
                    int effectiveType = (dataType != TelephonyManager.NETWORK_TYPE_UNKNOWN) ? dataType : voiceType;
                    netLabel = describeNetworkType(effectiveType);
                    highSpeedImsCapable = (effectiveType == TelephonyManager.NETWORK_TYPE_LTE
                        || effectiveType == TelephonyManager.NETWORK_TYPE_NR
                        || effectiveType == TelephonyManager.NETWORK_TYPE_IWLAN);
                }
            } catch (Exception ignored) {}
        }

        if (highSpeedImsCapable) {
            radioRadarBanner.setBackground(roundedBg("#064E3B", "#10B981"));
            radioRadarBanner.setText("Sẵn sàng: " + netLabel + " • Tự động đồng bộ giờ & tự động căn sóng");
        } else {
            radioRadarBanner.setBackground(roundedBg("#78350F", "#F59E0B"));
            radioRadarBanner.setText("Lưu ý: SIM đang ở " + netLabel + " — nên bật 4G/5G VoLTE để gửi 2 tin cùng giây");
        }
    }

    private static String describeNetworkType(int type) {
        switch (type) {
            case TelephonyManager.NETWORK_TYPE_NR:
                return "5G NR";
            case TelephonyManager.NETWORK_TYPE_LTE:
                return "4G LTE (VoLTE)";
            case TelephonyManager.NETWORK_TYPE_IWLAN:
                return "VoWiFi (IMS)";
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_UMTS:
                return "3G HSPA";
            case TelephonyManager.NETWORK_TYPE_EDGE:
            case TelephonyManager.NETWORK_TYPE_GPRS:
            case TelephonyManager.NETWORK_TYPE_GSM:
                return "2G GSM";
            default:
                return "Mạng(" + type + ")";
        }
    }

    private void requestIgnoreBatteryOpt() {
        try {
            PowerManager pm = getSystemService(PowerManager.class);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
            refreshRadioAndBatteryRadar();
        } catch (Exception ignored) {}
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
                        String label = type + " - " + (carrier != null ? carrier : "Nhà mạng");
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
            labels.add("SIM mặc định");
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
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                tv.setPadding(dp(4), dp(8), dp(4), dp(8));
                return tv;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setTextColor(Color.parseColor("#F8FAFC"));
                tv.setBackgroundColor(Color.parseColor("#1E293B"));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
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
        msg2Input.setText(job.msg2);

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

    private void updateLiveClock() {
        ScheduleStore.JobConfig job = ScheduleStore.load(this);
        long ntpNow = ScheduleStore.currentCorrectedTimeMs(job);
        String text = "Giờ chuẩn: " + ScheduleStore.formatPreciseTime(ntpNow);
        if (job.armed) {
            long rem = job.autoOptimalFireEpochMs() - ntpNow;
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
                "ĐÃ HẸN GIỜ: Gửi " + (job.hasSecondMessage() ? "2 tin cùng giây" : "1 tin")
                    + " tới " + job.destination
                    + " đúng " + ScheduleStore.formatTargetSecond(job.targetEpochMs)
            );
        } else {
            statusBanner.setBackground(roundedBg("#1E293B", "#475569"));
            statusBanner.setText("CHỜ LỆNH: Nhập số + nội dung + giờ hẹn rồi bấm HẸN GIỜ GỬI");
        }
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
        tv.setTextColor(Color.parseColor("#CBD5E1"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        return tv;
    }

    private EditText createInput(String hint, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextColor(Color.WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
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
        et.setTypeface(Typeface.DEFAULT_BOLD);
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
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        b.setBackground(roundedBg(colorHex, colorHex));
        b.setPadding(dp(14), dp(14), dp(14), dp(14));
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
        b.setPadding(dp(12), dp(9), dp(12), dp(9));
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
