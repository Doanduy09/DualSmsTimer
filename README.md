# Dual SMS Precision Timer v1.1 (`com.doanduy.dualsms`)

Ứng dụng Android siêu gọn (**~36 KB**, 100% Native Android SDK, không thư viện ngoài) dùng để **hẹn giờ gửi 2 tin nhắn SMS trên cùng 1 SIM (hoặc eSIM) vào cùng Giờ : Phút : Giây : Mili-giây (`0.0ms` gap)** tới bất kỳ đầu số tổng đài hoặc số điện thoại nào. Tối ưu chuyên biệt cho **Samsung Galaxy Z Flip 5 trở lên (One UI 6 / 7 / 8 — Android 13–16)**.

---

## Điểm mới đột phá trong bản `v1.1.0`

1. **Song luồng Binder (`Dual-Thread Parallel Binder Dispatch — 0.0ms Gap`)**:
   - Khi đặt `Gap = 0ms`, 2 luồng `MAX_PRIORITY` được dựng sẵn và nhả chốt nguyên tử cùng lúc tại `T = 0`, triệt tiêu hoàn toàn `55–90ms` trễ tuần tự của `ISms` Binder IPC — giúp **Tin 1 và Tin 2 rời máy cùng một mili-giây (`Cách Tin 1 = 0.0ms`)**.
2. **Khóa thạch anh phần cứng Monotonic (`SystemClock.elapsedRealtime`) + Lọc chùm 4 mẫu SNTP (RFC 5905)**:
   - Bắn chùm 4 gói SNTP chọn mẫu có `min-RTT` thấp nhất, neo trực tiếp vào nhịp đồng hồ đơn điệu phần cứng -> **miễn nhiễm 100%** với hiện tượng trạm phát sóng `NITZ` nhảy giờ hệ thống sát giờ bắn (thực tế đo trên Galaxy Z Flip 5 bù chính xác `+475ms` lệch đồng hồ máy).
3. **Zero-Allocation Pre-Build tại `T - 2.2s`**:
   - Khởi tạo sẵn `SmsManager`, cắt gói `divideMessage` và đăng ký toàn bộ `PendingIntent` trước `2.2 giây`; dọn bộ nhớ sớm ở `T - 6.5s`. Tại `T = 0` hoàn toàn **0 cấp phát bộ nhớ, 0 ghi đĩa** cho tới khi cả 2 tin đã xuống Modem.
4. **Tự đo `SMSC_RTT` Tổng đài thực tế & Bắn đón đầu (`Bù sóng / Lead Time ms`)**:
   - Tự đo thời gian khứ hồi `SMSC_RTT` của Tin 1 và cho phép 1-chạm bù `~40% RTT` để cả 2 tin cập bến máy chủ tổng đài gọn trong cùng 1 cửa sổ giây `[HH:MM:SS.000 .. .999]`.
5. **Rada Sóng 4G/5G VoLTE + 1-Chạm Mở khóa Pin `Unrestricted` + Đánh thức màn hình Z Flip 15s cuối**:
   - Cảnh báo trực tiếp nếu bật Chế độ máy bay hoặc rớt 2G/3G; giữ xung nhịp Snapdragon & Modem tối đa ngay cả khi gập máy Z Flip 5.

---

## Bằng chứng thực chiến trên Samsung Galaxy Z Flip 5 (`SM-F731B`, SIM VinaPhone -> `888`)

```text
[23:11:50.096] Đồng bộ SNTP (time.cloudflare.com, 4/4 mẫu): offset=478ms, minRTT=59ms
[23:11:55.206] Pre-warm 4G/5G RRC_CONNECTED + Lọc SNTP (3 mẫu, minRTT=45ms, offset=475ms)
[23:11:59.022] PHÁT LỆNH [TIN 1] -> 888 (DATA) | Chuẩn NTP=23:11:59.022 | Giờ máy=23:11:58.546 (Binder IPC=54.271ms)
[23:11:59.022] PHÁT LỆNH [TIN 2] -> 888 (TG)   | Chuẩn NTP=23:11:59.022 | Giờ máy=23:11:58.546 (Cách Tin 1=0.0ms, Binder IPC=54.74ms)
[23:11:59.930] ACK Tổng đài [TIN 1]: THÀNH CÔNG (RESULT_OK / RP-ACK lúc 23:11:59.930 | SMSC_RTT=908ms)
[23:12:00.181] Báo cáo [TIN 1]: Đã tới đích (DELIVERED).
[23:12:00.629] ACK Tổng đài [TIN 2]: THÀNH CÔNG (RESULT_OK / RP-ACK lúc 23:12:00.629 | SMSC_RTT=1607ms)
[23:12:01.129] Báo cáo [TIN 2]: Đã tới đích (DELIVERED).
```

---

## Biên dịch & Chạy Test Lab (21 Assertions)

- **Trên Linux / macOS / GitHub Actions CI**:
  ```bash
  bash scripts/build_apk.sh
  ```
- **Trên Windows (PowerShell)**:
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\build_apk.ps1
  ```
