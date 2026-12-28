# Project-wide Acceptance Criteria

## Phạm vi nội bộ của bản ứng viên · 28/12/2026

Nam ưu tiên chất lượng luồng vận đơn và khả năng bảo vệ kết quả bằng dữ liệu
có thể kiểm tra lại. Với **Functional Release Candidate**, áp dụng bảng dưới cho
các tiêu chí tự đặt trong [academic-v1](traceability.md#academic-v1). Giữ nguyên
đề cương đã duyệt và yêu cầu chính thức của giảng viên. Nếu hai nguồn này yêu cầu
phạm vi rộng hơn, ghi rõ mục chênh lệch cho Nam xử lý trước khi kết luận đạt.

| Tiêu chí gốc | Cách đánh giá bản ứng viên |
| --- | --- |
| AC-01–03 | Theo dõi đúng vận đơn và từng kiện qua Booking, Pickup hoặc Drop-off, tiếp nhận, phân loại, Manifest, vận chuyển, phân công, phát và POD. Kiểm riêng hủy, hoàn, COD và Finance. Giữ bất biến về người giữ kiện, quyền, phiên bản, chống trùng và tiền. |
| AC-04–07 và [NFR](non-functional-requirements.md) | Đo API đại diện, ghi tải và cấu hình thực tế. Kiểm quyền, tính nhất quán, phục hồi, tương thích Web và Android, lưu bền PostgreSQL, khởi động và khôi phục bằng Compose. Đối chiếu từng [ca trong 23 ca v1.0](../tasks/README.md#release-v1) với revision và bằng chứng tương thích. Chỉ chạy bù phần quan trọng còn thiếu hoặc bị ảnh hưởng, giữ đủ CI bắt buộc. |
| AC-08, hướng A · Nhất quán và phục hồi | Dùng số liệu cạnh tranh sức chứa Pickup, quét trùng, rollback, thu và nộp COD, gửi lại lệnh và tra biên nhận sau mất phản hồi. Đối chiếu với RQ1 và RQ3 trong phạm vi đã đo. Giữ thực nghiệm Redis và RQ2 làm bằng chứng bổ trợ, chỉ công bố mức sử dụng thực tế. |
| AC-08, hướng B · Tối ưu tuyến | Với RQ4, so sánh thứ tự gốc, láng giềng gần nhất và OR-Tools trên cùng tập TEST, ma trận và ràng buộc. Báo số ca hợp lệ, thiếu đường, vô nghiệm, hết giờ và giới hạn suy rộng. Chỉ so quãng đường và thời gian khi có tuyến hợp lệ tương ứng. |

Để tránh xây thêm phân hệ chỉ phục vụ đo kiểm, dành WMS đầy đủ theo SKU
(giữ tồn, pick/pack, QC), ví, VNPay Sandbox, GPS thời gian thực, điều phối động,
khóa Redis phân tán mới, triển khai nhiều bản sao ứng dụng ở quy mô lớn,
hạ tầng và benchmark nâng cao, khởi tạo Production thương mại cho giai đoạn sau.
Giữ mã và kết quả cũ, kể cả FAIL. Không tính phần hoãn hoặc thiếu chứng cứ là PASS.

**READY_FOR_UX_UI** chỉ khi xác định được SHA tích hợp ổn định, CI bắt buộc đạt
trên SHA đó, API và nghiệp vụ cốt lõi ổn định, không còn lỗi nghiêm trọng cản trở
UI, có checkpoint, bằng chứng và danh sách phần chưa hoàn thành. Mốc này cho phép
bắt đầu cải thiện giao diện. Vẫn phải tuân thủ điều kiện merge, hậu kiểm trên
develop và Full DoD. Phần nghiên cứu nội bộ đã hoãn không chặn mốc này.

**Trọng số tham khảo** gồm độ khó 10%, thực tiễn 10%, phương pháp nghiên cứu 10%,
giải pháp, cài đặt và mô phỏng 15%, hình thức báo cáo 15%, thuyết trình 10%,
trả lời phản biện 30%.

## Tiêu chí gốc để truy vết

**Nguồn:** [REPORT] Chương 2 §2.7.5.

| ID | Định nghĩa |
| --- | --- |
| AC-01 | Hoàn thành các yêu cầu P0 trên web, ứng dụng React Native và backend; nội dung chưa hoàn thành phải được công bố rõ ràng. |
| AC-02 | Trình diễn được luồng: tạo/import đơn → xác nhận địa chỉ → tính và thu cước → xử lý kho → điều phối và trung chuyển → gợi ý tuyến và theo dõi GPS → giao có POD → thông báo → thu, nộp và đối soát COD. |
| AC-03 | Không vi phạm các bất biến về số dư, bút toán, tồn kho, trạng thái, phân công, báo giá và kỳ đối soát trong các kiểm thử đã công bố. |
| AC-04 | Đạt các kiểm thử chức năng, tích hợp, end-to-end, bảo mật, đồng thời, tải và phục hồi cốt lõi; lỗi còn lại phải được ghi nhận và đánh giá ảnh hưởng. |
| AC-05 | Các mục tiêu hiệu năng được đánh giá theo môi trường, dữ liệu và tải thử nghiệm công bố tại Chương 6. |
| AC-06 | Hệ thống có thể triển khai lại bằng Docker Compose từ mã nguồn, migration, dữ liệu mẫu và tài liệu hướng dẫn. |
| AC-07 | Có đặc tả, mô hình, ma trận truy vết và bằng chứng kiểm thử tương ứng với các yêu cầu đã công bố. |
| AC-08 | Hoàn thành thực nghiệm cho RQ1–RQ4 và báo cáo cả kết quả đạt, không đạt hoặc bác bỏ giả thuyết. |

## Kiểm tra nghiệm thu tối thiểu
- Không mở rộng kết luận ngoài cấu hình tải/điều kiện thử nghiệm đã công bố.
- Mỗi AC phải có một hoặc nhiều test ID và bằng chứng tại `docs/quality/traceability.md`.
- Báo cáo danh sách tính năng chưa hoàn thành thay vì đánh dấu P0 đạt theo cảm tính.
