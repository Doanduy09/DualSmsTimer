# Dual SMS Precision Timer v2.0 (`com.doanduy.dualsms`)

Ứng dụng Android siêu gọn (**~36 KB**, 100% Native Android SDK, không thư viện ngoài) giúp **hẹn giờ gửi 2 tin nhắn SMS trên cùng 1 SIM (hoặc eSIM) vào đúng Giờ : Phút : Giây** chỉ với **1 thao tác bấm**. Tối ưu chuyên biệt cho **Samsung Galaxy Z Flip 5 trở lên (One UI 6 / 7 / 8 — Android 13–16)**.

---

## Cách dùng cực kỳ đơn giản (Bản `v2.0.0` Auto-Smart)

1. Nhập **Số điện thoại / Đầu số nhận** (ví dụ `888`, `191`, `999`, `09xxxx`).
2. Nhập **Nội dung Tin 1** và **Nội dung Tin 2** (bỏ trống Tin 2 nếu chỉ gửi 1 tin).
3. Nhập **Giờ : Phút** (ví dụ `23 : 59` — ô Giây tự động mặc định là `00`, tức `23:59:00`).
4. Bấm **`HẸN GIỜ GỬI`** — toàn bộ quy trình phức tạp bên dưới được App tự động hóa 100%:
   - **Tự động chuẩn hóa đồng hồ quốc tế SNTP (4 mẫu lọc min-RTT)** khóa vào thạch anh phần cứng `SystemClock.elapsedRealtime` (tự bù sai số đồng hồ máy, miễn nhiễm nhảy giờ `NITZ`).
   - **Tự động căn tâm giây đích (`Symmetric Bullseye Second-Centering`)**: Dựa trên `SMSC_RTT` đo thực tế của SIM, App tự động tính thời điểm phát hỏa để **cả Tin 1 và Tin 2 chạm máy chủ tổng đài đối xứng quanh điểm `.500s` ngay chính giữa giây đích `[HH:MM:SS.000 .. .999]`**.
   - **Song luồng Binder giữ chuẩn thứ tự (`0.8ms` Ordered Parallel Dispatch)**: Nã song luồng dưới `< 1ms` đồng thời đảm bảo Tin 1 luôn vào hàng đợi Modem trước Tin 2 100%.
   - **Tự động đánh thức CPU (`RTC AlarmClock`), mở trước sóng 4G/5G (`RRC_CONNECTED`) ở `T - 4.5s` và Pre-Build gói tin Zero-Allocation ở `T - 2.2s`**.

---

## Bằng chứng thực chiến trên Samsung Galaxy Z Flip 5 (`SM-F731B`, SIM VinaPhone -> `888`)

Khi chỉ nhập `888`, `DATA`, `TG` và hẹn `23 : 28` (tự khóa `23:28:00`):
- Máy tự bù lệch đồng hồ `+476ms` và tự động căn sóng bắn sớm `372ms` tại `23:27:59.628` (2 tin lệch nhau `0.001ms` - `< 1ms`).
- **Tin thứ nhất chạm tổng đài VinaPhone lúc `~23:28:00.078`** (`RP-ACK` về lúc `23:28:00.528`, `DELIVERED` lúc `23:28:00.855`).
- **Tin thứ hai chạm tổng đài VinaPhone lúc `~23:28:00.849`** (`RP-ACK` về lúc `23:28:01.170`) — **cả 2 tin đều cập bến máy chủ tổng đài gọn trong đúng giây `23:28:00`!**

---

## Biên dịch & Chạy Test Lab (27 Assertions)

- **Trên Linux / macOS / GitHub Actions CI**:
  ```bash
  bash scripts/build_apk.sh
  ```
- **Trên Windows (PowerShell)**:
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\build_apk.ps1
  ```
