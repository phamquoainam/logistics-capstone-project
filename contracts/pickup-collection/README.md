# CUR-05 · Khởi tạo người giữ khi lấy đủ kiện

Triết phụ trách phần khởi tạo Courier v1 trong LOCAL/TEST ở mức SOURCE/TEST. Hoàng phụ trách tích hợp V90 và chuyển về Station v2. [Chốt ranh giới](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7764197717) và [thứ tự ghép của OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7764403537).

## Ghép trong cơ sở dữ liệu thử cô lập

1. Giữ nguyên [V89](../../app/backend/src/main/resources/db/migration/V89__pickup_assignment_and_collection.sql). Trong cùng migration thử của Hoàng, ghép lần lượt private-storage, station-scope, station-read, station-command từ [PR217](https://github.com/phamquoainam/logistics-capstone-project/tree/f0dc8f6f0fb39b8dfade78ba352e510b33fc3558/contracts/pickup-receiving), sau đó [initial-holders.sql](initial-holders.sql). Dùng owner NOLOGIN và placeholder runtimeRole của Flyway hiện có. Không chạy từng tệp trên target.
2. Thử cài mới và nâng cấp từ V89, kiểm lại Flyway không còn thay đổi. Chạy [verify-runtime.sql](verify-runtime.sql) bằng runtime. Khi tích hợp, riêng ca nâng cấp V43 trong IdentityMigrationTests phải đòi quyền SELECT cấp bảng của pilot_custody bằng false và kiểm quyền theo cột thay thế. V89 độc lập giữ nguyên kỳ vọng cũ.
3. Đối chiếu Intake với quyền SELECT 12 cột hiện hữu, INSERT 7 đầu vào cũ. Năm cột trạng thái do trigger xác định. Runtime không có quyền trực tiếp trên hai cột proof, không được gọi hai hàm trigger. Hàm kiểm đủ tập V89 giữ thân hàm, owner, ACL và search_path, chạy dưới owner để đọc tham chiếu riêng lúc commit.

## Giao dịch

[JdbcPickupCollection](../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupCollection.java) dùng đúng actor, phiên, Site, phân công và lần lấy của máy chủ. Khóa Identity, Network, yêu cầu CHANGE, khóa lệnh của Courier rồi khóa kiện theo thứ tự UUID của PostgreSQL. Kiểm quyền tới commit. Chỉ SCAN đã commit cùng lần lấy mới dùng cho COLLECT. Khi có đủ item và xác nhận nhận thật, trigger tạo toàn bộ holder từ proof trong cùng giao dịch. Sai số lượng hoặc thiếu liên kết phải rollback. SCAN và FAIL không chuyển holder.

Cần kiểm tiếp trên Booking Pickup thật hai kiện, gồm quét dở, sai nhãn, hết giờ, mất quyền, đua xác nhận, rollback, đọc lại biên nhận sau khi chuyển về trạm và khớp Tracking cùng Shipment. Không dùng kiểm tra kế hoạch SQL làm bằng chứng nghiệp vụ.
