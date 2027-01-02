# Mychess

Ứng dụng Android phân tích cờ vua trực tiếp trên màn hình bằng **Stockfish 19**, đi kèm **GUI nổi** và **mũi tên chỉ nước đi tốt nhất**.

## Tính năng chính
- **Engine Stockfish 19 (UCI)** chính thức (`sf_19`) chạy native trực tiếp trên Android từ `nativeLibraryDir/libstockfish.so` (tương thích Android 10–16 W^X).
- **Chia sẻ màn hình Android (`MediaProjection`)** để chụp và đọc bàn cờ từ bất kỳ ứng dụng cờ vua nào.
- **Nhận diện bàn cờ & Khung căn chỉnh thủ công** (kéo để di chuyển, kéo góc xanh để chỉnh kích thước chính xác 8×8).
- **Mũi tên chỉ nước đi tốt nhất** vẽ trực tiếp lên bàn cờ (hỗ trợ 1–3 mũi tên MultiPV và nhãn điểm đánh giá `+1.42`, `M3`, ...).
- **GUI nổi (Overlay)**: có thể kéo thả, thu gọn thành bong bóng tròn, bật/tắt tự động quét (`Auto`), đổi góc nhìn (`Trắng/Đen`), đổi lượt đi (`Trắng/Đen`), bật/tắt mũi tên.
- **Thử nhanh bằng FEN** ngay trong màn hình chính với bàn cờ xem trước.

## Cách build APK

### Tự động bằng GitHub Actions
Mỗi lần push lên nhánh `main`, workflow [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml) sẽ:
1. Tải binary chính thức **Stockfish 19** (`stockfish-android-arm64-universal.tar.gz`).
2. Chạy unit test.
3. Build file APK `Mychess-debug-apk` để bạn tải trực tiếp trong tab **Actions**.

### Build thủ công trên máy
```bash
# 1. Tải Stockfish 19 (arm64-v8a) vào app/src/main/jniLibs/arm64-v8a/libstockfish.so
gradle downloadStockfish19

# 2. (Tuỳ chọn) Tải thêm bản 32-bit armeabi-v7a
gradle downloadStockfish19 -PincludeArmv7=true

# 3. Build APK Debug
gradle assembleDebug
```

File APK sau khi build nằm tại: `app/build/outputs/apk/debug/app-debug.apk`.

## Quyền Android sử dụng
- `SYSTEM_ALERT_WINDOW`: Hiển thị GUI nổi và mũi tên chỉ nước đi trên ứng dụng khác.
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PROJECTION`: Đọc màn hình bằng `MediaProjection`.
- `POST_NOTIFICATIONS`: Hiển thị thông báo trạng thái dịch vụ trên Android 13+.
