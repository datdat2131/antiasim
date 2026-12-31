# Benchmark (chưa có kết quả)
Để `punish.auto: false`. Mỗi nhóm nên có 10+ người, mỗi người 30+ phút.

| nhóm | nội dung |
|---|---|
| normal | người chơi thường, PvP và sinh tồn |
| pro | PvP giỏi: flick, butterfly/jitter click, độ nhạy cao và thấp |
| ping100, ping250 | thêm trễ và jitter (Linux `tc netem` trên máy test) |
| lag | mất gói, đứng mạng 2 giây, server MSPT cao |
| compat | ViaVersion, Bedrock, tay cầm, camera điện ảnh |
| cheat-* | aim assist, silent aura, reach, autoclicker (server test) |

Ghi `sessions.csv`, chạy `python bench_report.py sessions.csv evidence.jsonl`.
Đo hiệu năng bằng `/spark profiler` khi có và không có plugin.
Chỉ cân nhắc phạt tự động khi nhóm legit không bị đưa vào REVIEW lần nào.
Ngay cả 0 lần trên 50 người cũng chỉ cho thấy tỉ lệ có khả năng dưới khoảng 6% (độ tin cậy 95%).
