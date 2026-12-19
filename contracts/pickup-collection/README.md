# CUR-05 · Khởi tạo người giữ khi lấy đủ kiện

Triết phụ trách phần khởi tạo Courier v1 trong LOCAL/TEST ở mức SOURCE/TEST. Hoàng phụ trách tích hợp V90 và chuyển về Station v2. [Chốt ranh giới](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7764197717) và [thứ tự ghép của OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7764403537).

## Ghép trong cơ sở dữ liệu thử cô lập

1. Giữ nguyên [V89](../../app/backend/src/main/resources/db/migration/V89__pickup_assignment_and_collection.sql). Trong cùng migration thử của Hoàng, ghép lần lượt private-storage, station-scope, station-read, station-command từ [PR217](https://github.com/phamquoainam/logistics-capstone-project/tree/f0dc8f6f0fb39b8dfade78ba352e510b33fc3558/contracts/pickup-receiving), sau đó [initial-holders.sql](initial-holders.sql). Dùng owner NOLOGIN và placeholder runtimeRole của Flyway hiện có. Không chạy từng tệp trên target.
2. Thử cài mới và nâng cấp từ V89, kiểm lại Flyway không còn thay đổi. Chạy [verify-runtime.sql](verify-runtime.sql) bằng runtime. Khi tích hợp, riêng ca nâng cấp V43 trong IdentityMigrationTests phải đòi quyền SELECT cấp bảng của pilot_custody bằng false và kiểm quyền theo cột thay thế. V89 độc lập giữ nguyên kỳ vọng cũ.
3. Đối chiếu Intake với quyền SELECT 12 cột hiện hữu, INSERT 7 đầu vào cũ. Năm cột trạng thái do trigger xác định. Runtime không có quyền trực tiếp trên hai cột proof, không được gọi hai hàm trigger. Hàm kiểm đủ tập V89 giữ thân hàm, owner, ACL và search_path, chạy dưới owner để đọc tham chiếu riêng lúc commit.

## BC-049 · Đổi Courier trước lượt quét đầu

Triết phụ trách [ứng viên V92](reassignment.sql) trong LOCAL/TEST. Tệp nằm ngoài Flyway của ứng dụng trong lúc [đối chiếu số migration](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7772495870). V89 không đổi. Dùng lại SELECT và INSERT hiện hữu, không thêm bảng, EXECUTE hay quyền IAM. Khi kiểm cô lập, ghép V90 như trên và kiểm V91 của Finance khi có bản tương thích. Phải kiểm nâng cấp khi đã có BOOK, ASSIGN và biên nhận gốc. Không chạy trên target dùng chung.

Lệnh nội bộ đi qua `PickupAssignmentWorkflow.execute` và `PickupAssignmentCommands.Selection`. Giữ nguyên bốn trường của lần đầu. Khi đổi người, truyền thêm `Replacement(previous, reason)` với đúng ID và phiên bản hiện hành. Lý do bắt buộc, giới hạn kỹ thuật 250 ký tự Unicode, không có ký tự điều khiển hoặc khoảng trắng đầu cuối. Cờ `shipping.pilot.pickup-reassignment-enabled` mặc định tắt. Chỉ thử khi đã có nguồn V92, đầy đủ cấu hình Pickup, lịch Courier và profile hiện hành. Cờ này không mở route Web.

- Dispatcher phải còn SITE_READ, PICKUP_ASSIGNMENT_READ và PICKUP_ASSIGNMENT_WRITE ở đúng Station. Kiểm lại yêu cầu, khung giờ, Coverage, quyền của người mới và suất theo lịch. Khóa yêu cầu, khung giờ, hai Courier theo thứ tự UUID và toàn bộ kiện. Chặn ngay khi đã có SCAN, FAIL hoặc COLLECT, kể cả khi chưa tạo custody.
- Giữ một BOOK và chuỗi ASSIGN. Mỗi bản có `entry_id = assignment_id` mới, phiên bản tăng đúng một, cùng yêu cầu, Shipment, Station và toàn bộ kiện. Chỉ bản cuối cùng còn tính suất và cấp quyền xem nhiệm vụ. Sau commit, người cũ không còn quyền xem chi tiết hay quét. Không chuyển custody khi đổi người.
- Mất phản hồi thì dùng đúng khóa và đầu vào cũ với `submit=false`. Không gửi lý do trong URL hoặc nhật ký. Tra lại phân công lịch sử không mở quyền hiện hành. Đổi lý do dưới cùng khóa là xung đột. OPS-10 nối đúng ID và phiên bản trên proof COLLECT. Phiên bản phân công độc lập với phiên bản custody.

## Lệnh trực tuyến sau khi làm mới phiên

Khi POST của Courier trả 401 và phiên được làm mới, ứng dụng chỉ được
tra lệnh đã gửi. So sánh bản gốc trong kho bảo mật, kiểm lại tài khoản,
trạm và quyền trong phiên rồi dùng GET theo đúng phân công và khóa lệnh.
Áp dụng cho SCAN, COLLECT và FAIL. Không tạo thêm khóa hay tự ghi lại.

Nếu GET trả 404, giữ bản gốc. Courier bấm **Tải lại danh sách lấy hàng**
để tra lại. Chỉ đề nghị thử lại sau khi tra vẫn chưa rõ kết quả và người
dùng xác nhận lại đúng nội dung. Áp dụng quy tắc bên dưới khi Dispatcher
đã đổi người. Cơ chế này không thay đổi hàng đợi SCAN ngoại tuyến.

## Tra lệnh của Courier sau khi đổi người

GET `/api/v1/courier/pickup-assignments/{assignmentId}/commands/{operationKey}` chỉ đối soát, không gửi lại. Tra đúng Courier gốc, phiên, Station, quyền đọc và xác nhận Pickup. Kiểm lại định danh dưới khóa CHANGE rồi đối chiếu Booking, mã băm, tập kiện, phiên bản và khóa lệnh của Courier.

- Lệnh đã ghi trả biên nhận khớp. Khóa đã dùng ở phân công khác trả `409 IDEMPOTENCY_CONFLICT`. Không rõ kết quả hoặc không tìm thấy trả 404, thiết bị giữ khóa.
- Chỉ trả `409 STATE_CONFLICT` khi bản kế tiếp đã commit cho người khác, phân công gốc không có lần lấy nào và khóa gốc chưa dùng. Không trả địa chỉ, thông tin người mới hay nội dung nhiệm vụ. GET chi tiết và POST trên bản cũ vẫn bị từ chối.
- Với kết quả từ chối dứt khoát trên, Mobile kiểm phản hồi HTTP riêng tư có `no-store`, mã lỗi và mã yêu cầu. Chỉ xóa đúng lệnh chờ của tài khoản và nguồn hiện hành. Không tự gửi lại, không tạo biên nhận. Khi mất quyền, phản hồi sai, xung đột khóa hoặc nguồn lỗi, giữ nguyên khóa.

## Giao dịch

[JdbcPickupCollection](../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupCollection.java) dùng đúng actor, phiên, Site, phân công và lần lấy của máy chủ. Khóa Identity, Network, yêu cầu CHANGE, khóa lệnh của Courier rồi khóa kiện theo thứ tự UUID của PostgreSQL. Kiểm quyền tới commit. Chỉ SCAN đã commit cùng lần lấy mới dùng cho COLLECT. Khi có đủ item và xác nhận nhận thật, trigger tạo toàn bộ holder từ proof trong cùng giao dịch. Sai số lượng hoặc thiếu liên kết phải rollback. SCAN và FAIL không chuyển holder.

Cần kiểm tiếp trên Booking Pickup thật hai kiện, gồm quét dở, sai nhãn, hết giờ, mất quyền, đua xác nhận, rollback, đọc lại biên nhận sau khi chuyển về trạm và khớp Tracking cùng Shipment. Không dùng kiểm tra kế hoạch SQL làm bằng chứng nghiệp vụ.
