# AstraxAnti 0.7.0 (bản thử nghiệm, CHƯA kiểm chứng trên server)

## Build bằng GitHub (không cần cài gì)
1. Tải toàn bộ file lên gốc repo.
2. Trên GitHub: Add file > Create new file, đặt tên `.github/workflows/build.yml`, dán nội dung file `build.yml`.
3. Tab Actions > chạy xong thì tải artifact `AstraxAnti` (file jar).

## Thử check
Xoá `plugins/AstraxAnti/config.yml` cũ. Người thử phải ở survival, không có quyền astrax.bypass.
`/astrax debug` để xem mọi tín hiệu, `/astrax status <tên>` để biết có bị miễn kiểm tra không.

## Yêu cầu
Paper 1.21.4+, plugin PacketEvents khớp phiên bản server, JDK theo yêu cầu server (tối thiểu 21), Maven. Không hỗ trợ Folia.

## Build, cài đặt
1. `mvn package` 
2. Chép `target/AstraxAnti-0.2.0.jar` và PacketEvents vào `plugins/`
3. Nâng từ 0.1: xoá `plugins/AstraxAnti/config.yml` cũ

## Module
| File | Nhiệm vụ |
|---|---|
| PacketListener | nhận gói xoay/click trên luồng netty, phát hiện lag |
| RotationAnalyzer | GCD, xoay đều, snap, đặc trưng ML |
| AimAnalyzer | khoá mục tiêu theo thời gian |
| ClickAnalyzer | autoclicker |
| TargetHistory | bù trễ hitbox người chơi |
| CombatListener | reach, silent aim, multi-aura, trạng thái |
| MlModel + tools/train.py | phân loại, huấn luyện offline |
| ViolationManager | buffer, VL, đồng thuận nhiều nhóm |
| Discord, Dashboard | cảnh báo, giao diện |

Bằng chứng: `plugins/AstraxAnti/evidence.jsonl`. VL mất khi restart, file bằng chứng thì còn.

## Lệnh
`/astrax review | vl <tên> | ban <tên> | clear <tên> | record <tên> legit|cheat|off | reload`

## Dashboard
Đặt `dashboard.enabled: true`, khởi động lại, lấy token trong config. Từ máy khác dùng SSH tunnel:
`ssh -L 8765:127.0.0.1:8765 user@server` rồi mở http://127.0.0.1:8765

## ML
1. `/astrax record <tên> legit` hoặc `cheat` (cheat chỉ thu trên server test riêng của bạn)
2. Cần ít nhất 5 người mỗi nhãn để script chạy; để tin được thì cần nhiều hơn hẳn
3. `python train.py dataset.csv model.properties`, chép vào `plugins/AstraxAnti/`, `/astrax reload`
ML không được tính vào ngưỡng review hay ban.

## Aim Replay Lab (0.4)
Mỗi lần có vi phạm (tối đa 1 lần/10 giây/người), plugin lưu `plugins/AstraxAnti/replay/<mã>.json`.
Tải file đó về máy, mở `replay.html` bằng trình duyệt rồi chọn file. Chạy offline, không cần mở cổng.
File cũ không tự xoá; hãy dọn định kỳ. `confidence` là điểm heuristic, không phải xác suất.

## Chưa làm
Mạng nơ-ron theo chuỗi, embedding, hiệu chỉnh độ tin cậy, phát hiện model drift, so sánh phiên,
integration test với server thật, benchmark. Các phần này cần dữ liệu thật.

## Xử phạt (0.7)
Cấu hình trong `plugins/AstraxAnti/punishments.yml`. Mặc định `mode: dry-run`: chỉ ghi vào
`punishments.log`, không phạt. Đổi thành `enforce` rồi `/astrax reload` để phạt thật.
- Nhóm check, ngưỡng số lần, bậc phạt tăng dần, ban wave, cầu chì chống phạt hàng loạt.
- Lệnh tempban cần plugin quản lý ban (ví dụ LiteBans, EssentialsX).
- Miễn trừ: `exempt.worlds`, `exempt.names`, quyền `astrax.bypass.<check>`.
- `/astrax help` xem lệnh.
