# Dual SMS Precision Timer (`com.doanduy.dualsms`)

Ứng dụng Android siêu gọn (**~32 KB**, 100% Native Android SDK, không thư viện ngoài) dùng để **hẹn giờ gửi 2 tin nhắn SMS trên cùng 1 SIM (hoặc eSIM) vào cùng Giờ : Phút : Giây** tới bất kỳ đầu số tổng đài hoặc số điện thoại nào. Tối ưu chuyên biệt cho **Samsung Galaxy Z Flip 5 trở lên (One UI 6 / 7 / 8 — Android 13–16)**.

---

## Tính năng cốt lõi

1. **Hẹn giờ chính xác tới từng mili-giây (`HH:MM:SS.mmm`)**:
   - Đánh thức SoC từ trạng thái Deep Sleep bằng `AlarmManager.setAlarmClock` trước giờ phát hỏa `12 giây` + nâng lên `ForegroundService` (`PARTIAL_WAKE_LOCK`).
   - Vòng lặp canh giờ phân tầng (ngủ thô -> `1ms` step -> `Thread.onSpinWait()` ở `12ms` cuối) đạt độ lệch phát lệnh **< 1–2 ms**.
2. **Đồng bộ giờ chuẩn SNTP (RFC 4330)**:
   - Đo trực tiếp độ lệch đồng hồ máy so với `time.cloudflare.com` / `time.google.com` / `pool.ntp.org` để tự động bù sai số đồng hồ nội bộ.
3. **Pre-warm sóng 4G/5G (`RRC_IDLE` -> `RRC_CONNECTED`) bất đồng bộ**:
   - Ở `T - 4.0s`, luồng phụ tự động kích hoạt `TRANSPORT_CELLULAR` trên đúng `subId` của SIM được chọn (kể cả khi máy đang kết nối Wi-Fi) để đánh thức Modem trước giờ bắn mà không gây nghẽn luồng phát hỏa.
4. **2 Chế độ bắn vào cùng 1 đầu số**:
   - **Song song (`Gap = 0ms`)**: Bắn 2 tin liên tiếp ngay tại điểm bắn đầu giây (mặc định `.080s`).
   - **Giữ thứ tự Tin 1 -> Tin 2 (`Gap = 100ms`)**: Tin 1 bắn tại `.080s`, Tin 2 tại `.180s` — tránh hiện tượng đảo thứ tự trên cụm IMS/SMPP đa luồng mà vẫn nằm gọn trong cùng 1 giây `[.000 -> .999]`.
5. **Hỗ trợ Dual-SIM / eSIM & Tiếng Việt UCS-2 dài**:
   - Quét trực tiếp `SubscriptionManager` theo `subId` thực tế trên Samsung One UI.
   - Tự động nhận diện và chia gói `divideMessage` -> `sendMultipartTextMessage` cho tin nhắn Tiếng Việt có dấu dài > 70 ký tự.
6. **Nhật ký đối chứng `RP-ACK` từ tổng đài**:
   - Ghi lại chính xác mili-giây lệnh rời máy và mili-giây tổng đài SMSC trả về `RESULT_OK` (`ACTION_SMS_SENT`) hoặc mã lỗi chi tiết.

---

## Cấu hình khuyến nghị trên Samsung One UI (Galaxy Z Flip 5+)

1. Mở ứng dụng **Dual SMS Timer**, cấp quyền `SMS`, `Điện thoại (SIM)` và `Thông báo`.
2. Nếu gửi tới **đầu số tổng đài ngắn (3–8 chữ số như `191`, `888`, `999`, `8xxx`...)**:
   - Vào **Cài đặt -> Ứng dụng -> Truy cập đặc biệt (Special access) -> Sử dụng dịch vụ tin nhắn đặc biệt (Premium SMS access) -> Dual SMS Timer -> chọn `Luôn cho phép (Always allow)`** để hệ thống không bật hộp thoại xác nhận cước khi máy đang tắt màn hình.
3. Đảm bảo SIM gửi tin đang bật **4G/5G VoLTE (`SMS over IMS`)** để đạt tốc độ phản hồi tổng đài ~80–250ms/tin.

---

## Cấu trúc mã nguồn

```text
├── AndroidManifest.xml                  # Cấu hình quyền & ForegroundService Android 13-16
├── src/com/doanduy/dualsms/
│   ├── MainActivity.java                # Giao diện điều khiển Dark UI (tương thích One UI Edge-to-Edge)
│   ├── SmsSchedulerService.java         # Engine canh giờ mili-giây, Pre-warm 4G/5G & bắn Dual-SMS
│   ├── AlarmReceiver.java               # Bộ nhận RTC Wakeup, Boot Restore & Callback RP-ACK tổng đài
│   ├── NtpTimeSync.java                 # Client SNTP UDP đo độ lệch đồng hồ & RTT
│   └── ScheduleStore.java               # Lưu trữ nguyên tử có khóa thế hệ jobId chống race condition
├── test/com/doanduy/dualsms/
│   └── SchedulerLogicTest.java          # Bộ kiểm thử Lab tự động (18 assertions + Mock UDP SNTP Server)
├── scripts/build_apk.sh                 # Script build & test trên Linux / GitHub Actions CI
└── build_apk.ps1                        # Script build & test trên Windows PowerShell
```

---

## Biên dịch & Chạy Test Lab

- **Trên Linux / macOS / CI**:
  ```bash
  bash scripts/build_apk.sh
  ```
- **Trên Windows (PowerShell)**:
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\build_apk.ps1
  ```
