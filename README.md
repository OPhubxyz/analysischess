# Mychess

Ứng dụng Android phân tích cờ vua trực tiếp trên màn hình bằng **Stockfish 19**, đi kèm **GUI nổi** và **mũi tên chỉ nước đi tốt nhất**.

App sử dụng kiến trúc gọn nhẹ: **máy chủ web riêng chạy Stockfish 19** (`web-engine/`), còn **app Android gửi thẳng FEN lên web** để nhận nước đi tốt nhất (không cần nhét file binary ~100MB vào APK!). Vẫn hỗ trợ chế độ offline nội bộ nếu muốn.

## 1. Chạy Web Engine Stockfish 19 (`web-engine/`)

Server viết bằng Node.js thuần (không cần `npm install` thư viện ngoài):

```bash
cd web-engine
npm run setup   # Tự tải Stockfish 19 chính thức (sf_19) vào web-engine/bin/
npm start       # Chạy API tại http://0.0.0.0:3000
```

Hoặc deploy bằng Docker (Render, Railway, Fly.io, VPS...):
```bash
cd web-engine
docker build -t mychess-engine .
docker run -p 3000:3000 mychess-engine
```

### API Endpoints
- `GET /` — Giao diện web để kiểm tra nhanh FEN ngay trên trình duyệt.
- `GET /health` — Kiểm tra trạng thái Stockfish 19.
- `POST /analyze` — Gửi JSON:
  ```json
  { "fen": "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1", "depth": 16, "movetime": 1500, "multiPv": 2 }
  ```
  Trả về: `bestMove`, `ponder`, `scoreText`, `scoreCp`, `mateIn`, `depth`, `pv`, `lines`.

## 2. Kết nối từ ứng dụng Android Mychess
1. Mở app **Mychess**.
2. Bật **Dùng Stockfish 19 Web API** (mặc định đã bật).
3. Nhập địa chỉ Web Engine của bạn (VD: `http://192.168.1.x:3000` hoặc `https://ten-mien-cua-ban.onrender.com`).
4. Bấm **Lưu URL & Kiểm tra kết nối**.
5. Cấp quyền hiển thị nổi (`SYSTEM_ALERT_WINDOW`), bấm **Bắt đầu Chia sẻ & Bật GUI Nổi**.

## 3. Tính năng chính của app
- **Chia sẻ màn hình Android (`MediaProjection`)** để đọc bàn cờ.
- **Nhận diện bàn cờ & Khung căn chỉnh thủ công** (kéo để di chuyển, kéo góc xanh để chỉnh kích thước).
- **Mũi tên chỉ nước đi tốt nhất** vẽ trực tiếp lên bàn cờ (hỗ trợ 1–3 mũi tên MultiPV + nhãn điểm).
- **GUI nổi (Overlay)**: kéo thả, thu gọn thành bong bóng tròn, bật/tắt tự động quét (`Auto`), đổi góc nhìn (`Trắng/Đen`), đổi lượt đi (`Trắng/Đen`), bật/tắt mũi tên.
- **Thử nhanh bằng FEN** ngay trong màn hình chính.

## 4. Build APK
- **Tự động trên GitHub Actions**: push lên `main`, tải file `Mychess-debug-apk` trong tab **Actions**.
- **Thủ công**: `gradle assembleDebug` (file APK nằm tại `app/build/outputs/apk/debug/app-debug.apk`).
  - Nếu muốn nhúng Stockfish 19 chạy offline trực tiếp trong APK: chạy thêm `gradle downloadStockfish19` trước khi build.
