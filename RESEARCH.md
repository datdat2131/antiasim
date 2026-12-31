# Tham khảo kiến trúc (tóm tắt từ tài liệu công khai, không sao chép mã)
- Grim: mô phỏng di chuyển, bản sao thế giới theo người chơi, bù trễ, chạy trên netty. Mạnh về di chuyển.
- Intave: mô phỏng phía client cộng heuristic cho aim/click.
- Vulcan, Matrix: nhiều check có cấu hình; dễ dùng, cần chỉnh ngưỡng.
- Polar, MLSAC: phân tích/ML trên cloud; tốt cho combat, đổi lại phải gửi dữ liệu ra ngoài.
Hạn chế của AstraxAnti so với chúng: chưa đồng bộ bằng transaction/ping packet, chưa mô phỏng di chuyển,
chưa kiểm tra vật cản (đánh xuyên tường), ML mới là logistic regression.
