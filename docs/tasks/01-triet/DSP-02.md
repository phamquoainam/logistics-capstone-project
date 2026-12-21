# [DSP-02] Pickup Pool và phân công lấy hàng

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `DSP-02` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#dsp-02) (nguồn duy nhất) |
| Branch đề xuất | `feature/dsp-02` |
| Portal / menu | Operations / Pickup Dispatch |
| Dependency tham chiếu (xem increment bên dưới) | [CUS-06](../03-nam/CUS-06.md), [IAM-02](../02-hoang/IAM-02.md) |
| Đầu ra được dùng bởi | [CUR-05](../01-triet/CUR-05.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §22, §11 R15 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện pickup pool và phân công lấy hàng trong phạm vi Operations / Pickup Dispatch. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUS-06](../03-nam/CUS-06.md), [IAM-02](../02-hoang/IAM-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Dispatcher, Pickup Courier.

**Không thuộc phạm vi / tránh dư thừa:** Không giữ request đã hủy trong pool khả dụng. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Assignment pickup thật là đầu ra; CUR-05 kiểm execution sau.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S5-03](../TASK-MAPPING.md#a-s5-03), [C-S5-01](../TASK-MAPPING.md#c-s5-01), [C-S5-02](../TASK-MAPPING.md#c-s5-02), [C-S5-06](../TASK-MAPPING.md#c-s5-06)

## 3. Business workflow & rules

1. Đọc pickup request còn hiệu lực.
2. Gán Courier đúng scope và cửa sổ thời gian.
3. Hỗ trợ hủy/tái phân công theo trạng thái.

**Ràng buộc hành vi:** Chỉ phân công request còn hiệu lực; không trùng nhiệm vụ; hủy hiện rõ lý do.

**Data invariants:** Pickup assignment/items, request reference/version, courier/site, state; unique active assignment per request, audit actor.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Pickup Dispatch. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![DSP-02 — Điều phối lấy hàng](../wireframes/DSP-02.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Pickup Pool có time window, địa chỉ tối thiểu, request status, filter station/date; assign dialog có Courier, lịch, trạng thái, revoke/reassign; canceled request không còn trong pool.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Điều phối lấy hàng | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Dialog: Courier, lịch lấy, request set; xem/revoke/reassign theo policy |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ phân công request còn hiệu lực; không trùng nhiệm vụ; hủy hiện rõ lý do |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm request | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Ngày | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Station | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Request | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Khung giờ | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Địa chỉ rút gọn | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Thao tác | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Phân công | CTA / row action | Chỉ phân công request còn hiệu lực; không trùng nhiệm vụ; hủy hiện rõ lý do |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không giữ request đã hủy trong pool khả dụng. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ phân công request còn hiệu lực; không trùng nhiệm vụ; hủy hiện rõ lý do. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET eligible requests CUS-06; POST assign/reassign/revoke với request version; kiểm scope/time window/cancel status, xử lý race khi request hủy.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ phân công request còn hiệu lực; không trùng nhiệm vụ; hủy hiện rõ lý do |
| Transaction / retry | Pickup assignment/items, request reference/version, courier/site, state; unique active assignment per request, audit actor. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Pickup assignment/items, request reference/version, courier/site, state; unique active assignment per request, audit actor.

**Tiêu chí read-back riêng:** Một active assignment, đúng request/courier/time; request hủy không còn eligible.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

### Tìm theo mã yêu cầu

Triết · 16/12 · LOCAL/TEST SOURCE/TEST. [Web Dispatcher](../../../app/frontend/web/src/customer/StationPickupDispatch.tsx) chỉ hiển thị bộ lọc mã khi bật cả `VITE_PICKUP_DISPATCH=1` và `VITE_PICKUP_REQUEST_SEARCH=1`. Giữ mặc định tắt đến khi ghép [nguồn Orders của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7774383342). GET danh sách gửi thêm `requestId` là UUID đầy đủ, giữ ngày tại trạm và bỏ mốc phân trang. Không gửi mã sai, không nhận kết quả khác mã hoặc có trang tiếp. Giữ bộ lọc khi quay lại danh sách, xóa mã khi đổi trạm.

TypeScript, ESLint phần thay đổi và 15/15 ca Web đạt. Edge dùng API mô phỏng ở 390 và 1280 px, đạt 21/21 khi bật và 19/19 khi tắt tìm mã.

Đã ghép [API và JDBC Orders của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7774865579) vào Dispatch và HTTP. Lọc theo mã đầy đủ tại Station trước phân trang, cấm ghép cursor với mã. Xác minh lại quyền và ngày ngay cả với trang rỗng. Java 328/328, PostgreSQL 18 cô lập 1/1 qua controller và nguồn thật với phiên kiểm thử. Tìm đúng từng yêu cầu Personal và Business khi giới hạn một dòng, bao gồm dòng thứ hai, trả rỗng khi sai ngày hoặc không tồn tại. Hai cuộc đua đổi người với SCAN vẫn đạt. Không còn grant hiệu lực, container hoặc volume riêng. SHA-256 log PostgreSQL `6de4188f365ed8c2aadefdf344ca7685c1b813fe935a45f48be6ce8f30f2ed56`. Còn nghiệm thu Browser qua HTTPS và CI trên bản tích hợp.

### Đổi người và lượt quét đầu chạy đồng thời

Triết · 16/12 · PR144 · LOCAL/TEST SOURCE/TEST. PostgreSQL 18 cô lập trên `14724ec8`, ghép nguồn kiểm thử của Nam và Hoàng, V90 và ứng viên V92. Giữ khóa yêu cầu, chờ cả hai giao dịch bị chặn trực tiếp hoặc gián tiếp qua khóa Station rồi thả khóa. Kiểm cả kết quả từng lệnh và dữ liệu đã commit.

| Lô | Lệnh đi trước | Kết quả lệnh còn lại | Lịch sử và custody |
| --- | --- | --- | --- |
| Business | Đổi sang Courier khác | SCAN của người cũ trả RESOURCE_NOT_FOUND | v1 và v2, chưa có lần lấy hay holder |
| Personal | SCAN đầu trên v1 | Đổi người trả PRECONDITION_STALE | Chỉ v1, tra lại đúng một lượt quét, chưa có holder |

Đạt 1/1 ca tích hợp, không bỏ qua. SHA-256 log `AAEFB2765ED43ACF97FD5120CF31BB71C44BF687385153551DF08D104E2850E7`. Không còn grant thử, hai container và một volume đều đã được thu hồi. Nam [kiểm riêng nâng cấp V91 sang V92](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7773387944).

Đã tích hợp [guard của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7773207011) từ `8a2f77ad` và cập nhật danh sách test bắt buộc. Bản ghép đạt 328/328 ca Java ngoài PostgreSQL, gồm 24 ca kiến trúc và kiểm riêng danh sách và tổng số test 2/2. Còn kiểm qua HTTPS và APK trên cùng lô.

### Kiểm quyền khi quay lại màn hình

Triết · 17/12 · [PR #144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · LOCAL/TEST SOURCE/TEST.
Khi rời màn hình, ứng dụng ẩn biên nhận và bỏ qua phản hồi đến muộn.
Khi quay lại, quyền xem trạm chỉ cho tải danh sách trạm. Với lần phân công đầu,
ứng dụng tra biên nhận bằng khóa gốc sau khi kiểm trạm và phiên bản. Chỉ hiển thị
khi máy chủ xác nhận quyền và trả đúng biên nhận. Mất quyền, mất nguồn, 404 hoặc
biên nhận khác đều không mở lại thao tác gửi đối với lệnh đã xác nhận.
Biên nhận đổi người đã xác nhận không mở lại vì ứng dụng đã bỏ lý do riêng tư.
Nếu lệnh chưa rõ kết quả, kể cả khi từng nhận 404 trước khi rời màn hình,
phải tra lại trước khi cho gửi cùng khóa và nội dung.

[Ca hồi quy Edge](../../../app/frontend/web/ui-unit-tests/pickup-dispatch.spec.ts) trên
nền 8a2edcec tái hiện 4/4 lỗi trước sửa. Sau sửa, 16/16 ca đạt trên nhánh và
trên bản ghép cô lập với develop 154456b9, thêm 19/19 ca kiểm client trên bản ghép.
Các ca dùng dữ liệu thử được chặn tại trình duyệt. Còn kiểm thu hồi thật
sau phân công khi tài khoản vẫn còn SITE_READ, đối chiếu DB và nghiệm thu cùng Android.

### Tra và đổi người từ biên nhận

Triết · 16/12 · LOCAL/TEST SOURCE/TEST. [Màn hình Điều phối](../../../app/frontend/web/src/customer/StationPickupDispatch.tsx) cần cả `VITE_PICKUP_DISPATCH=1` và `VITE_PICKUP_REASSIGNMENT=1` để hiện nút đổi người. Từ biên nhận đang mở, kiểm lại danh sách người mới còn suất. GET couriers nhận thêm đúng cặp previousAssignmentId và previousAssignmentVersion. Loại người cũ, chặn khi đã quét, giữ nguyên giới hạn ID và tên hiển thị. Không lấy lại địa chỉ khi đã phân công.

[Controller](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PickupReassignmentHttp.java) cần cả hai cờ Backend phân công và đổi người. POST `/api/v1/ops/sites/{siteId}/pickup-requests/{requestId}/assignments/reassign` ghi toàn bộ yêu cầu. POST cùng đường dẫn thêm `/lookup` chỉ tra biên nhận. Hai lệnh dùng If-Match của yêu cầu, Idempotency-Key gốc, JSON gồm stationVersion, courierId, previousAssignmentId, previousAssignmentVersion và reason. Không trả lý do. Sau mất phản hồi chỉ cho gửi lại cùng khóa khi tra được 404 RESOURCE_NOT_FOUND. Giữ lệnh chưa rõ kết quả trong bộ nhớ của tab và phiên hiện tại. Bỏ lý do khi đã có kết quả cuối. Chưa khôi phục sau khi tải lại toàn bộ tab.

Java 335/335 ca, gồm 9 PostgreSQL và 24 kiến trúc. Business trên PostgreSQL 18 qua controller trong tiến trình đạt 1/1, kiểm hai khóa cùng tranh bản trước, tra trước lệnh không ghi, phát lại đúng v2, từ chối danh sách cũ, hai kiện về trạm và một sự kiện Tracking. SHA-256 log `317564AC5C2D93B0BFF544DAF5B194F4AEBBF3F6C6963EB8F1CCE41C38F25462`. TypeScript, ESLint và 50/50 ca Web đạt. Edge với API mô phỏng đạt 19/19 khi bật và 9/9 khi tắt đổi người, kiểm 390 và 1280 px. Khi đó còn [guard của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7772965582), kiểm HTTPS thực và APK cùng lô.

### Đổi Courier trước lượt quét đầu

Triết · 16/12 · PR144 · LOCAL/TEST SOURCE/TEST. [BC-049 và ứng viên V92](../../../contracts/pickup-collection/README.md#bc-049--đổi-courier-trước-lượt-quét-đầu) giữ nguyên V89, lưu liên kết bản trước và lý do, giữ cặp ID và phiên bản cho [OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7772523550). Cờ tắt mặc định. Lệnh qua Spring trong giao dịch đã xác thực.

Trên PostgreSQL 18 cô lập, tạo mới với ứng viên V92, kiểm tập đủ hai kiện, rollback, chặn bản trước sai, nhảy phiên bản, trùng người, thiếu lý do, thiếu kiện và tác vụ từ bản cũ. Personal dùng hai tài khoản Courier và hai lịch có sức chứa một yêu cầu. Sau khi ghi v2, chỉ người cũ còn suất. Đọc lại khóa v1 và v2 trả đúng từng biên nhận. Đổi lý do trên cùng khóa bị từ chối. Không tạo custody trước COLLECT. Bộ hồi quy V89 đạt 332/332 ca trên 37 nhóm, gồm 24 kiến trúc và 9 PostgreSQL. Cần kiểm lại với V91 Finance, Browser HTTPS và APK trên cùng lô trước nghiệm thu.

Business trên một cơ sở dữ liệu thử riêng. Tạo Booking và phân công v1 trước khi nâng từ V90 lên ứng viên V92, chưa ghép V91. Flyway thực thi đúng một migration, chạy lại không còn thay đổi và biên nhận v1 giữ nguyên. Hai lệnh đổi từ cùng bản trước, khác khóa, cùng xuất phát qua hàng rào đồng bộ. Chính xác một lệnh thành công và một lệnh trả PRECONDITION_STALE. Đây là kiểm cạnh tranh giữa hai lệnh đổi người. Lượt tranh chấp với SCAN đầu tiên được kiểm riêng ở trên.

### Nối Identity với danh sách Courier

Triết · 16/12 · LOCAL/TEST SOURCE/TEST. Dùng đúng [Identity và guard của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7772178298) tại `11ab75ff`. [PickupDispatchContext](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PickupDispatchContext.java) kiểm phiên Operations trên đúng tài nguyên giao dịch trước và sau khi lấy tên. Chỉ bỏ qua người đã được xác minh không đủ điều kiện. Thiếu nguồn hoặc thay đổi quyền phải chặn. Guard chỉ nhận GET đúng tuyến khi bật phân công. Cờ mặc định tắt. Không thay đổi ACL hoặc kích hoạt target.

37 bộ Java đạt 329/329, không bỏ qua. Cập nhật danh mục bắt buộc theo cấu hình và guard. Fixture báo cáo cũ chỉ tạo một kết quả, đã dùng bản sửa của Hoàng kiểm đầy đủ từng ca. Chạy lại 4/4 kiểm thử báo cáo đạt. [Demo R15](https://github.com/phamquoainam/logistics-capstone-project/pull/222#issuecomment-7772168155) tại `7c11951a` đạt 15/15 ngoại tuyến.

**PostgreSQL 18 · Personal.** Cây ghép Identity `11ab75ff`, OPS-10 `3eeb0973` và Orders `c13a91e2` đạt 1/1. Từ hai Booking, kiểm ID và tên duy nhất với tài khoản thật trong cơ sở dữ liệu cô lập. Chọn ID từ danh sách để POST, GET đúng khóa và phiên bản trả cùng biên nhận. Chỉ còn một yêu cầu, hết suất không trả Courier. Hai lượt quét và COLLECT tạo hai holder Courier v1. Station xác nhận thiếu bị chặn, đủ hai kiện chuyển SITE v2. Thu hồi WRITE và đăng nhập lại chặn danh sách người, lookup, replay và lệnh mới. Không còn quyền tạm, container hay volume của ca kiểm. SHA-256 log `DCAF701670FB074D56B3986BFD0018D3B9755C86BB7B9C96B2035E11CDCDDB4B`. Controller trong tiến trình, nhãn thử và xác minh token trong fixture. Còn Browser HTTPS và APK thật.

**BC-049.** Triết đã nhận [đổi Courier trước lượt quét đầu tiên](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7772289122) theo chính sách LOCAL/TEST đã duyệt. Giữ V89, phối hợp thứ tự migration với Nam và Hoàng. Không bật đổi Courier trên target.

### Courier còn suất tại trạm

Triết · 16/12 · LOCAL/TEST · SOURCE/TEST. [PickupPoolHttp](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PickupPoolHttp.java) nhận `GET /api/v1/ops/sites/{siteId}/pickup-requests/{requestId}/couriers` với phiên bản trạm và yêu cầu, tối đa 25 người mỗi trang. Dispatcher cần SITE_READ, PICKUP_ASSIGNMENT_READ và PICKUP_ASSIGNMENT_WRITE. Kiểm đúng Booking còn mở, chưa phân công, lịch khai báo, sức chứa, Site và quyền Pickup của Courier. Giữ khóa và kiểm lại tới commit. Chỉ trả ID và tên hiển thị, không lưu đệm. Khi còn trang, mốc phân trang là ID cuối đã hiển thị.

Ở `e54d209a`, đã kiểm 321/321 ca Java và 8/8 ca kiểm báo cáo trước khi ghép [nguồn tên của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7771365841). Nếu cần xác minh tên mà nguồn thiếu, trả lỗi dịch vụ. Chưa có bằng chứng phân công qua Browser với Identity thật.

**Kiểm chung PostgreSQL 18.** Trên cây ghép với OPS-10 của Hoàng và Orders của Nam, đã kiểm nguồn tên thiếu trả lỗi, yêu cầu đã phân công bị chặn và Courier đã hết suất không còn trong danh sách. Cùng hai kiện Personal, thử xác nhận thiếu lượt quét vẫn giữ Courier v1. Sau hai lượt quét, xác nhận và khôi phục cùng biên nhận Station v2. Lượt đầu thiếu phần `canConfirmPickup()` của OPS-10 trong bản ghép. Khôi phục đúng phần này rồi chạy lại đạt 1/1, không còn quyền tạm, container hay volume của lượt kiểm. SHA-256 log `DEE11C4F2278BC73BCA5C23B996A58345DF20BC4D4121AB22ED64DF83A94E09B`.

**Chọn người và tra biên nhận.** [Operations](../../../app/frontend/web/src/customer/StationPickupDispatch.tsx) dùng `VITE_PICKUP_DISPATCH=1`. Người điều phối chọn một nhân viên rồi xác nhận. [Lệnh phân công](../../../app/frontend/web/src/customer/pickup-command.ts) chỉ giữ lựa chọn gốc trong bộ nhớ của tab. Sau khi mất phản hồi phải tra lại biên nhận. Chỉ cho gửi lại cùng khóa sau khi GET trả 404 RESOURCE_NOT_FOUND. Không giữ tên hoặc địa bàn trong lệnh. Chưa hỗ trợ phục hồi khóa sau khi đóng hoặc tải lại toàn bộ tab. TypeScript, ESLint và 46/46 ca Web đạt. Edge với API mô phỏng đạt 17/17 ca gồm Pickup, Delivery và Release tại 390 và 1280 px, thêm 1/1 ca tắt cờ.

**Demo.** [Đồng bộ R15 bdc7e5f0](https://github.com/phamquoainam/logistics-capstone-project/pull/222#issuecomment-7771745832), kiểm ngoại tuyến 13/13. NET-0055 dừng khi chờ lấy. NET-0064 cần ánh xạ VT-1, lịch và quyền đúng trạm để nghiệm thu CUR-05 và OPS-10.

**R15 sau thu hồi WRITE.** [Bằng chứng PostgreSQL 18](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7771967880) · `e54d209a`, Orders `c13a91e2`, OPS-10 `3eeb0973`. Trong fixture cô lập, thu hồi PICKUP_ASSIGNMENT_WRITE qua L010 rồi đăng nhập lại. Dispatcher vẫn đọc được một yêu cầu Business. Danh sách Courier, tra cứu và gửi lại lệnh Personal cùng lệnh mới Business đều bị chặn. Còn đúng một ASSIGN và hai kiện SITE v2. Đạt 1/1, không còn quyền tạm, container hoặc volume của bài kiểm. SHA-256 log `DD453450015EDDAD361E42F9424257FC35909FF724BEE4B00F03811F46641D44`. Controller trong tiến trình và workflow, chưa kiểm qua HTTP.

### Danh sách Dispatcher trên Edge

Triết · SOURCE/TEST LOCAL/TEST · [Hợp đồng](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770972001).
Operations → Điều phối lấy hàng tại `/ops/pickup-requests`. Cờ build
`VITE_PICKUP_DISPATCH=1` bật riêng giao diện đọc. Khi tắt, không có mục
menu, route riêng hoặc yêu cầu đến Pool. Quyền trên máy chủ vẫn bắt buộc.
Mở danh sách theo Station, ngày địa phương và trang. Đổi trạm hoặc ngày
bỏ cursor. Xóa dữ liệu cũ khi rời trang, kiểm lại quyền khi quay về.

Edge với API chặn tại trình duyệt, 14/14 ca gồm 4 ca Pickup, 5 ca phân công
giao và 5 ca Release. Đã kiểm ở 390 và 1280 px, không tràn bảng hoặc mã yêu
cầu, chuyển qua trang trống còn cursor, đổi trạm, mất quyền và lỗi nguồn.
Thêm 1/1 ca khi tắt cờ. TypeScript và ESLint theo tệp đạt. Có cảnh báo Vite
về kích thước bundle. Còn nguồn chọn Courier đủ quyền, xác nhận phân công
qua UI, mất quyền khi đang thao tác và nghiệm thu HTTP, Browser và APK cùng lô.

[Hoàng đã kiểm đến Station](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7771036033)
với PR144 `f7ad77a5`, PR217 `3eeb0973`, PR218 `c13a91e2`, PostgreSQL 18
native và Spring Orders. Ca Personal qua hai holder Courier v1 đến hai
holder Station v2. Không tính ca này là nghiệm thu thiết bị.

### Địa bàn và đối chiếu biên nhận trên Web

Triết · SOURCE/TEST LOCAL/TEST. Đã ghép [hai tệp Orders f5835702](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770252643)
và [staff-client của Hoàng ac235fab](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770456023).
Chỉ sau khi xác minh yêu cầu còn mở, Dispatch gọi `currentPoolArea`.
Kiểm đúng phiên, Station, phiên bản, toàn bộ Booking và lịch sử trước và
sau khi chiếu hai trường `locality`, `administrativeArea`. Giữ kiểm tra riêng
tới commit và hủy quyền đọc tạm ngay khi callback kết thúc.
Không ghi địa bàn vào log, cache, biên nhận hoặc sự kiện.

Web giữ nguyên cursor micro giây, kiểm ngày theo múi giờ trạm, từ chối
trường thừa, sai phiên bản, trùng yêu cầu và sai tập phản hồi. Tra khóa GET
và xác nhận POST đối chiếu cùng Station, yêu cầu, phiên bản, Courier, khóa
và số kiện trước khi trả biên nhận. Chỉ POST gửi CSRF và Idempotency-Key.
Đã kiểm TypeScript, ESLint theo tệp và 45/45 ca Playwright unit chọn lọc.

Java 315/315 trong 35 bộ, gồm 9 PostgreSQL, 24 kiến trúc và 10 ca Pool.
Danh mục đạt 8/8. Lượt ghép PostgreSQL 18 riêng 1/1 với cả hai Booking.
Đã đối chiếu hai trường theo từng yêu cầu khi còn mở với dữ liệu chi tiết
đúng Courier sau phân công mà không in giá trị. Phiên mất READ không xem
được danh sách kể cả khi rỗng. 0 quyền thử nghiệm ACTIVE và 0 tài nguyên
tạm còn lại. Chưa nghiệm thu màn hình Dispatcher hoặc APK.

### Danh sách chờ lấy tại Station

Triết · SOURCE/TEST LOCAL/TEST · [Orders a17f8f6e](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770252643)
· [bộ lọc và transport của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770456023)
· [đối chiếu Demo R15](https://github.com/phamquoainam/logistics-capstone-project/pull/222#issuecomment-7770675404).
Giữ nguyên `PickupRequestReads` và `JdbcPickupRequestReads` của Nam tại SHA trên.
Chỉ bật theo cấu hình phân công hiện có. Không cấp thêm quyền.

- GET `/api/v1/ops/sites/{siteId}/pickup-requests` cần `stationVersion`.
  Tùy chọn `date` dạng YYYY-MM-DD theo ngày bắt đầu ở múi giờ của slot,
  `limit` 1–25 và cặp `afterRecordedAt`, `afterRequestId` từ `next`.
  Giữ nguyên dấu thời gian của máy chủ đến micro giây. Một lượt xét tối đa
  25 ứng viên. Nếu có `next`, còn ứng viên để xét kể cả khi trang hiện tại
  trống. Dừng đúng ứng viên đã xét cuối cùng. Đổi bộ lọc phải bỏ cursor.
- Kiểm SITE_READ và PICKUP_ASSIGNMENT_READ cả khi rỗng. Chỉ đọc revision
  hiện hành từ Orders, giữ khóa chia sẻ qua commit. Kiểm mốc BOOK gốc và
  đủ tập kiện, loại yêu cầu từng ASSIGN. Đối chiếu Station, giờ làm việc,
  Coverage và thời hạn slot. Thiếu nguồn trả lỗi, không suy chưa phân công.
  POST và tra khóa cần giao dịch khác với WRITE. Chọn Courier phải kiểm
  lịch và sức chứa lại khi ghi.
- Phản hồi no-store có trạm và phiên bản, yêu cầu và phiên bản, cửa sổ,
  múi giờ, số kiện, địa bàn đã duyệt và vị trí trang tiếp. Không lộ Shipment,
  giá, liên hệ hay mã vùng nội bộ. Không suy từ mã vùng hay gọi chi tiết của Courier.

Ca PostgreSQL 18 cô lập dùng cùng [fixture](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770410856)
với hai tệp Orders mới. Đọc qua controller trong tiến trình. Hai trang lần
lượt trả Personal và Business với limit 1. Sau phân công Personal chỉ còn
Business. Sau lần phân công thứ hai hết việc. Thu hồi WRITE và đăng nhập
lại vẫn xem được danh sách, không tra được khóa phân công. Thu hồi READ và
đăng nhập lại bị từ chối ngay cả khi danh sách rỗng. Đã kiểm 0 quyền ACTIVE
và 0 tài nguyên tạm còn lại. Chưa qua bộ lọc HTTP, Browser hoặc Android.

Hồi quy PR144 đạt 313/313 ca Java trong 35 bộ, 0 bỏ qua, gồm 9 PostgreSQL,
24 kiến trúc, 4 kiểm tra cửa sổ và 4 kiểm tra controller danh sách.
Đã kiểm 8/8 ca danh mục. Ca ghép Booking nói trên chạy riêng 1/1.

### Phân công trên PostgreSQL với Workforce L010

Triết · SOURCE/TEST LOCAL/TEST · [Kết quả tích hợp](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7770213567).
PR144 `76eedd05`, PR217 `c1f0ad14`, PR218 `68cac06d`. Mở rộng ca
`pickupBookingV88BindsBothOwnersAndRollsBackIncompleteHistory` trên bản ghép
cô lập, dùng V89 và sáu phần SQL cho V90 theo thứ tự trong OPS-10.
Giữ giờ máy chủ, tạo Station và khung giờ kiểm thử hiện hành. Hai Booking
cùng trạm và khung giờ, mỗi đơn hai kiện. Người gửi và xác minh token dùng
phạm vi test. Đăng nhập thật sau khi mời, kích hoạt và cấp sáu quyền qua Workforce.

Lịch Courier phiên bản 1 có sức chứa một yêu cầu. Personal nhận một ASSIGN
và đúng hai kiện. Lookup và POST lại qua Workflow trả cùng kết quả. Business
bị chặn khi hết suất. Không tạo custody khi phân công. Đọc qua controller
Courier bên trong tiến trình trả một nhiệm vụ đúng Shipment và cả hai kiện.
Sau thu hồi PICKUP_CONFIRM, kiểm Courier đích từ chối. Đã đối chiếu 0 quyền
ACTIVE sau thu hồi và 0 tài nguyên Docker tạm còn lại. Ca này chưa qua bộ lọc
HTTP, Web hoặc thiết bị. Hoàng đã [kiểm bộ lọc bằng MockMvc](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770249413)
riêng. Nam đã bàn giao [danh sách theo trạm](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770252643)
ở `a17f8f6e` để ghép tiếp. Lượt [Business và thu hồi quyền](CUR-05.md#thiếu-lượt-quét-business-thất-bại-và-thu-hồi-quyền)
đã xác minh Dispatcher mất quyền ghi cũng bị chặn khi tra khóa cũ.
Chỉ Dispatcher còn SITE_READ và PICKUP_ASSIGNMENT_READ tại đúng Station
được xem địa phương và tỉnh/thành khi yêu cầu còn mở, chưa phân công.
Không đưa dòng địa chỉ, thông tin liên hệ, dữ liệu vị trí vào log, cache hay event.

### Phân công lần đầu và tra biên nhận qua Operations

Triết · SOURCE/TEST LOCAL/TEST. [Hợp đồng](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7769978562)
và [phân công kiểm soát đường dẫn](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770025614).
GET và POST dùng phiên Operations hiện hành, SITE_READ, PICKUP_ASSIGNMENT_READ
và PICKUP_ASSIGNMENT_WRITE cùng Station. Dùng cấu hình Booking và môi trường
Operations trùng khớp. `shipping.pilot.pickup-assignment-enabled` mặc định tắt.
Lịch Courier là nguồn riêng, không suy ra từ dữ liệu demo. Không có lịch hợp lệ
thì chặn lệnh mới. Khôi phục biên nhận đã commit không cần lịch còn mở.

- POST `/api/v1/ops/sites/{siteId}/pickup-requests/{requestId}/assignments`
  cần CSRF, If-Match là phiên bản request, Idempotency-Key và JSON chỉ chứa
  stationVersion, courierId.
- GET thêm `/commands/{operationKey}` vào đường dẫn trên, cùng If-Match và
  hai tham số stationVersion, courierId. Không nhận body hay Idempotency-Key.
- Trả biên nhận gốc sau commit với no-store. Sai phiên bản request trả 412,
  khóa xung đột trả 409, khóa đã xác minh chưa dùng trả 404 khi tra cứu.
  Nguồn chưa xác minh trả 503. Không thay đổi người giữ kiện.

305/305 Java gồm 6 ca API và cấu hình, 9 PostgreSQL, 24 kiến trúc. 8/8 kiểm
tra danh mục. Sáu ca mới dùng đầu vào kiểm thử, chưa chứng minh bộ lọc HTTP
hay ghi phân công thật. [L010](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7769976359)
đã có bộ thử quyền riêng. [Địa chỉ rút gọn](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7769987296)
chỉ dành cho danh sách chưa phân công, chưa tích hợp nguồn Orders.

### Đăng ký lịch sử phân công cho Booking

Triết phụ trách Dispatch V89. `PickupAssignmentHistoryConfiguration` cung cấp một
`PickupAssignmentHistory.Factory` cho giao dịch của Booking khi có đủ profile
`customer`, `identity`, `postgres` và `shipping.pilot.pickup-enabled=true`.
Mặc định tắt. Cần SANDBOX, `shipping.pilot.environment` trùng
`identity.admin-dashboard.environment` trong LOCAL/TEST và phiên bản
`shipping.pilot.pickup-policy-version` tường minh. Pricing của Nam kiểm tra biểu phí.
Khi cấu hình thay đổi, lịch sử từ chối ghi hoặc hủy giao dịch trước commit.
Mỗi BOOK gồm đúng các kiện của revision đầu tiên và chưa tạo ASSIGN hay custody.
Việc bật lệnh Courier và nhận tại Station có điều kiện riêng.

[Kiểm ghép PostgreSQL 18](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7769619479)
với PR144 `c9943e7b` và PR218 `68cac06d`. Lấy duy nhất một Factory qua Spring,
gọi trong callback của ca Booking của Nam trên cùng DataSource. Personal và Business
ghi 2 BOOK và 4 item. Ngắt sau ghi hoặc đổi policy trước commit đều rollback về 0.
Hai yêu cầu Business tranh suất cuối, chỉ một thành công. Gửi lại Personal không
tạo thêm bản ghi. [Nam xác nhận](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7768236234)
ở mức SOURCE/TEST. Phiên người gửi do ca kiểm thử cung cấp. Còn phân công trên
[quyền L010](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7769639923)
và tranh sức chứa của Courier.

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Pickup assignment
- pickup pool
- ops web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/010-pickup-dispatch-execution/spec.md); reuse: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Mobile App.tsx hiện là điểm vào để inspect; chưa có evidence genuine Courier/Driver auth/assignment/POD của task. Network facts do Hoàng sở hữu, không tự tạo grants/proof/custody.


### Đối chiếu tải và quyền đích

Triết · PR144 · SOURCE/TEST. Đã ghép [Orders b6ed3618](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7766855875) và [Station, Identity 8abe713d](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7767064826). Giữ nguyên PickupAssignmentHistory và PickupRequestLock dùng chung với OPS-10.

1. [PickupDispatchContext](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PickupDispatchContext.java) giữ phiên Ops gốc cho Dispatcher. Station giữ khóa Network trước CHANGE. Lệnh mới gọi withPickupNetwork trong cùng giao dịch đã giữ khóa đó. Đối chiếu tuyến của Booking, phiên bản Coverage, slot và đúng một Station bằng PickupSlotSelection. Không đọc offer mới khi tra biên nhận cũ.
2. [Dispatcher.currentCourier](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupStationCommands.java) gọi requirePickupCourier trước khi kiểm tải. Cần SITE_READ, PICKUP_TASK_READ và PICKUP_CONFIRM của đích tại đúng trạm đến commit. Không tạo phiên Courier để phân công.
3. Sau khóa tải, Dispatch lấy toàn bộ ASSIGN đã commit theo đúng Courier và Station. Orders trả assignedSlots đúng thứ tự request/revision. Xác minh đủ tập trước và sau, kể cả tập rỗng. Không gộp hai yêu cầu cùng slot. Khóa kiện sau cùng. Chặn đổi quyền, kết nối, lịch gốc hoặc tập kiện.

Đã kiểm 273/273 ca Java chọn lọc, 0 bỏ qua. Trong đó có 24 kiến trúc, 9 PostgreSQL 18, 19 StationReceivingScope và 6 ca mới về [ngữ cảnh quyền và Coverage](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/PickupDispatchContextTests.java) cùng [tải đã phân công](../../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/PickupAssignedSlotsTests.java). PostgreSQL dùng caller tổng hợp, đã chạy truy vấn V88 thật trên tập rỗng dưới khóa và từ chối khi lịch rỗng. Kiểm danh mục chọn lọc đạt 8/8.

### Tuyến của Booking khi phân công

Triết · PR144 · SOURCE/TEST. Đã ghép [nguồn của Nam tại 9b4aa98f](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7767211983). Trong callback Orders của ASSIGNMENT hoặc COLLECTION, lấy dịch vụ, phiên bản dữ liệu và hai mã vùng bằng `view.bookedRoute(resource)`. [PickupDispatchContext](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PickupDispatchContext.java) kiểm lại Booking, Quote, phiên bản yêu cầu, khung giờ hiện hành và quyết định Coverage. Quyền đọc Network chỉ dùng trong callback cho đúng giao dịch và slot. Không đọc tuyến khi phục hồi biên nhận.

Đã đối chiếu 4/4 tệp Orders với 9b4aa98f. 277/277 ca Java đạt, 0 bỏ qua, gồm 27 PickupRequestView, 5 PickupDispatchContext, 24 kiến trúc và 9 PostgreSQL 18. Kiểm danh mục đạt 8/8. Các ca tuyến dùng dữ liệu kiểm thử ở mức callback. Chưa chạy truy vấn tuyến trên Booking thực.

Các cấu hình runtime vẫn tắt. Bước nghiệm thu kế tiếp cần hai Booking thực, một suất còn lại và hai kết nối. Xác nhận đúng một ASSIGN rồi đọc lại bằng khóa gốc sau khi hết giờ.

### Lịch và sức chứa của Courier

Triết · 16/12 · SOURCE/TEST LOCAL/TEST. Owner duyệt lịch khai báo theo phiên bản. [PickupCourierSchedule](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/PickupCourierSchedule.java) tách lịch khỏi kiểm tra tài khoản và quyền Pickup. Không dùng tài khoản Demo, quyền Delivery, giờ mở cửa hoặc hạn mức Merchant làm số suất của Courier.

- Mặc định `currentRoster()` trả về rỗng và chặn phân công mới. Khi ghép, issuer dùng [operatorRoster](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupCourierSchedule.java) để đọc lại cấu hình tại thời điểm xét và trước commit. Phải có profile customer, identity, postgres, rollout SANDBOX và đúng môi trường LOCAL hoặc TEST. Không bật bằng profile demo, migration hay production.
- Hai khóa cấu hình là `shipping.pilot.pickup-courier-roster-enabled` và `shipping.pilot.pickup-courier-roster-json`. Tài liệu JSON đóng gồm environment, version nguyên dương và shifts. Mỗi phần tử gồm courier (UUID), station (id, version), slot (ref gồm id, version cùng start, end, zone) và capacity nguyên dương tính theo số yêu cầu. Không có giá trị mặc định cho ca hoặc mã người. Các ca của một Courier không được giao nhau, kể cả ở trạm khác. Cho phép hai ca kề nhau.
- Với lệnh mới, giữ quyền và Network, khóa CHANGE, lấy khóa slot của Merchant, khóa Courier rồi mới khóa kiện. Không trừ lại sức chứa Booking. [Tính tải](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/domain/PickupCourierCapacity.java) từ các phân công đã ghi của đúng Courier tại Station. Kiểm cả tập rỗng. Thiếu lịch gốc, sai phiên bản, lịch trùng hoặc hết suất thì chặn. COLLECT hay FAIL không hoàn lại suất. Trước commit phải thấy đúng tập cũ cộng yêu cầu vừa giao, còn khóa và lịch không đổi. Khôi phục biên nhận cũ không xét suất mới.

[Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7766855875) giữ lịch gốc của Orders. [Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7766891658) giữ kiểm tài khoản và quyền Courier đích. Chưa kích hoạt cấu hình, đăng ký bean, cấp quyền hoặc chạy trên target.

PR144 đạt 224/224 Java chọn lọc, gồm 9 PostgreSQL 18 và 24 kiến trúc, cùng 8/8 ca danh mục. [Kiểm chính sách](../../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/domain/PickupCourierCapacityTests.java) cho phép dùng suất cuối, sau đó chặn khi đủ số yêu cầu. [Hai kết nối PostgreSQL](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/PickupRequestLockPostgresCases.java) xác minh phải giữ khóa yêu cầu và slot trước khóa Courier. Khi bị từ chối, khóa cùng Courier vẫn chặn kết nối thứ hai đến rollback, Courier khác độc lập. Chưa kiểm hai phân công thật tranh suất cuối. Cần tích hợp nguồn Orders, Identity và Coverage rồi đối chiếu đúng một lần ghi trên lô thật.

### Quyền phân công tại Station

Triết · 16/12 · PR144 · SOURCE/TEST. [JdbcPickupStationCommands](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupStationCommands.java) dùng [Station của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/commit/43c5eb35b9a2a2dc412cd5459228f77a883ed7c5) và [Orders của Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/b2e2e7cce8dcf8573ed2f67cccf8d405a7230f46). Phân công và tra kết quả cần SITE_READ, PICKUP_ASSIGNMENT_READ và PICKUP_ASSIGNMENT_WRITE cùng trạm. Sau khi giữ khóa Identity và Network, Workflow cấp CHANGE trên đúng yêu cầu. Dùng originalBooking cho lịch sử BOOK và bản hiện hành cho khung giờ, phiên bản Station, Coverage và toàn bộ kiện. Tra khóa cũ trước khi xét lịch Courier cho lệnh mới.

[Ca PostgreSQL](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/PickupRequestLockPostgresCases.java) dùng đầu vào người gọi tổng hợp, không có grant hoặc Booking. Khi thiếu quyền, cả hai đường đều bị từ chối trước khi giữ khóa yêu cầu và khóa lệnh. Bắt lỗi bên ngoài vẫn rollback. [Ca Java](../../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupStationCommandsTests.java) kiểm đổi lịch, mất quyền và thay kiện. Cùng lượt với [CUR-05](CUR-05.md#chi-tiết-nhiệm-vụ-đang-mở). Cần nguồn Coverage và lịch Courier thật có kiểm tra tới commit, Booking, đăng ký API và nghiệm thu Dispatcher. NET-0055 dừng ở chờ lấy.

### Rollback khi lớp gọi bắt lỗi

Triết · 16/12 · SOURCE/TEST. [Hai ca PostgreSQL](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/PickupRequestLockPostgresCases.java) trên dc01d3a3 đã tái hiện việc lớp gọi có thể bắt lỗi từ chối tạo mốc Booking hoặc phân công rồi kết thúc giao dịch bình thường. Sau sửa, cả hai giao dịch buộc phải rollback. Dùng lại đối tượng đã hết hạn không thể hủy giao dịch mới. Bộ kiểm tra đạt 125/125 Java, gồm 7 PostgreSQL, và 8/8 ca kiểm danh mục. Lỗi được tiêm ở bước kiểm quyền trước ghi. Còn kiểm thu hồi giữa lúc ghi với Booking thật.

### Ghi và đối soát phân công đầu tiên · 16/12/2026

Triết · LOCAL/TEST · SOURCE/TEST. [JdbcPickupAssignments](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupAssignments.java) dùng khóa CHANGE của Workflow và [lịch sử Booking](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7762913792). Khóa lệnh theo Dispatcher và khóa idempotency trên mọi trạm. Chỉ ghi sau khi kiểm quyền, nguồn non-COD, điều kiện trạm, Courier, khung giờ và từng kiện. Ghi ASSIGN cùng các dòng kiện, đối chiếu biên nhận trước khi trả về và kiểm lại trước commit. Không chuyển custody.

Khi mất phản hồi, đọc lại bằng khóa gốc. Kiểm dấu vân tay của toàn bộ lựa chọn đã chuẩn hóa, bao gồm các phiên bản và tập kiện. Thay đổi thứ tự kiện không đổi nội dung lệnh. Thiếu mốc Booking trả UNAVAILABLE, kể cả khi chưa tìm thấy biên nhận.

PR144 đạt 122/122 ca đã chọn, gồm 6 ca PostgreSQL và 24 ca kiến trúc. Cây ghép [Orders 09c05467](https://github.com/phamquoainam/logistics-capstone-project/commit/09c054672c891498ab8c494d88c0c99e7b0af24c) đạt 121/121, gồm cả kiểm từ chối khi thiếu nguồn từ V88. Hai tập chồng lấp. [Kiểm khóa](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/PickupRequestLockPostgresCases.java) dùng hai kết nối độc lập, kiểm không giữ khóa khi bị từ chối, cùng người và khóa phải đợi, tách người hoặc khóa và giải phóng sau rollback. Chưa có đăng ký runtime, chưa chứng minh INSERT thành công từ Booking thật. Cần ghép nguồn quyền Dispatcher, Coverage, lịch Courier và xác nhận biên nhận qua API khi tranh chấp với hủy hoặc đổi lịch.

### Lịch sử Pickup trên PostgreSQL · 16/12/2026

Triết · LOCAL/TEST · SOURCE/TEST. [JdbcPickupAssignmentHistory](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupAssignmentHistory.java) ghi mốc BOOK và từng kiện bằng cùng kết nối của Workflow. Dùng PickupRequestLock.history với khóa CHANGE và bản gốc đã xác minh từ Orders ở revision 1. Sau đổi lịch vẫn truyền bản gốc khi mở lịch sử, đối chiếu với yêu cầu hiện hành khi đọc. Thiếu mốc hoặc thiếu bất kỳ kiện nào trả UNAVAILABLE. Không cho phép suy ra chưa phân công từ tập rỗng.

Kiểm PostgreSQL 18 cho thấy không có nguồn thì không mở quyền đổi lịch. Từ chối khi chỉ có khóa đọc, dùng lại giao dịch đã đóng, thiếu policy hoặc mất policy trước commit. 35/35 gồm 5 ca về khóa và lịch sử trên PostgreSQL, 6 ca lịch sử Java và 24 ca kiến trúc. Chưa đăng ký runtime, chưa có giao dịch Booking Pickup thành công. [Hồi quy V89 trước đó](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7762655861) đã qua cả Intake và Release.

### V89 · Ràng buộc phân công và khởi tạo người giữ kiện

Triết · 16/12 · LOCAL/TEST · SOURCE/TEST. [V89](../../../app/backend/src/main/resources/db/migration/V89__pickup_assignment_and_collection.sql) tham chiếu đúng năm cột của [V88](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7761993835). Mốc BOOK chỉ được ghi trong giao dịch đặt ban đầu. ASSIGN lần đầu cần mốc đã commit và toàn bộ kiện. Khóa theo request ID, kiểm lại revision và hạn, tách phiên bản phân công khỏi phiên bản Orders. Chưa mở thao tác tái phân công.

[Kiểm PostgreSQL 18](../../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/PickupStoragePostgresCases.java) đạt cài mới và V88 → V89, chạy lại không phát sinh migration, giữ ACL và hai khóa ngoại Intake cũ. Đã kiểm từ chối thiếu nguồn và sai digest. Còn kiểm đường ghi từ Booking thật, cạnh tranh giữa phân công và thay đổi của người gửi, cùng API và UI.

### Khôi phục phân công đầu tiên sau khi mất phản hồi

Triết · 16/12 · LOCAL/TEST · SOURCE/TEST. [FirstPickupAssignment](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/FirstPickupAssignment.java) dùng lại điều kiện phân công và lịch sử từ Booking. Chỉ xét ghi sau khi kiểm quyền Dispatcher, xác minh khóa lệnh chưa dùng, đúng yêu cầu, trạm, Courier, khung giờ và chưa từng phân công. Khi nguồn thiếu hoặc lịch sử không đầy đủ, dừng trước khi ghi. Sau ghi phải đọc được đúng biên nhận, toàn bộ kiện và đúng một phân công. Không chuyển người giữ kiện.

Khi mất phản hồi, đối soát theo khóa gốc và kiểm lại quyền. Biên nhận cũ chỉ xác nhận thao tác trước đây. Không suy ra quyền nhận kiện hiện tại. [Sáu ca](../../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/domain/FirstPickupAssignmentTests.java) gồm đổi nội dung, hủy hoặc hết giờ, thiếu bằng chứng, mất quyền và phục hồi sau ghi. PR144 đạt 90/90 ca được chọn. Bản ghép đạt 163/163 gồm 24 ca kiến trúc và 9 ca tích hợp trong bộ nhớ. Hai tập có phần trùng.

Nguồn lệnh trong các ca này còn dùng bộ nhớ. Đã nhận khóa ngoại cụ thể từ [V88](https://github.com/phamquoainam/logistics-capstone-project/blob/5df339cf63cfb6741429d03c53c67319f53ae3b0/specs/010-pickup-dispatch-execution/design.md) để nối V89. Cần kiểm ghi đồng thời với hủy và đổi lịch, rollback, quyền qua commit và API thật. [Phạm vi V2](https://github.com/phamquoainam/logistics-capstone-project/pull/222#issuecomment-7761692535) chưa xác nhận Dispatcher tại VT-1.

### Khóa yêu cầu trước khi đọc trạng thái

[PickupRequestLock](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PickupRequestLock.java) dùng chung tại Workflow theo [thỏa thuận với Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7760734962). Sau kiểm quyền và Network, khóa theo ID yêu cầu, giữ nguyên qua mọi phiên bản. Đọc lại trong câu lệnh mới ở READ_COMMITTED rồi mới khóa từng kiện. Dùng CHANGE từ đầu cho mọi lệnh ghi, kể cả Booking, phân công, hủy và đổi lịch. READ chỉ dùng cho lượt đọc. Khóa không thay quyền truy cập hoặc kiểm tra phiên bản.

PostgreSQL 18 cô lập đạt 4/4 ca và kiểm kiến trúc Java 24/24. Xác minh trực tiếp transaction thứ hai phải đợi, yêu cầu khác không bị chặn, chia sẻ lượt đọc, từ chối nâng khóa và từ chối khi mất khóa do rollback về savepoint. Còn nối writer và chứng minh đúng một kết quả nghiệp vụ khi hai lệnh tranh chấp trên V88 và V89.

### Lịch sử phân công trước khi hủy hoặc đổi lịch

[PickupAssignmentHistory](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/PickupAssignmentHistory.java) dùng sau khi Workflow kiểm người gửi và đọc lại đúng yêu cầu dưới khóa độc quyền. Chỉ Booking mới ở phiên bản 1 được tạo mốc chưa phân công bằng FreshBooking trong cùng giao dịch. [LockedPickupHistory](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/LockedPickupHistory.java) đối chiếu nguồn ban đầu với Booking, Station và toàn bộ kiện. Đổi lịch phải giữ mốc này. Bất kỳ lần phân công nào, kể cả đã thu hồi, đều trả ASSIGNED. Thiếu mốc, dữ liệu không đầy đủ hoặc sai liên kết trả UNAVAILABLE. Đổi phiên giao dịch hoặc mất quyền phải hủy thao tác.

Đã kiểm điều kiện ở mức SOURCE/TEST. [Nam tích hợp phía người gửi](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7758519364). Còn tích hợp bộ đọc ghi V89 với Booking và kiểm song song với hủy, đổi lịch và phân công.

### Đối chiếu trước khi phân công · LOCAL/TEST · SOURCE/TEST

[PickupAssignmentPolicy](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/domain/PickupAssignmentPolicy.java) áp dụng [chính sách M5.1](https://github.com/phamquoainam/logistics-capstone-project/blob/08e35711f975b0b920f0432f6b07cb4a18a5cfe0/specs/010-pickup-dispatch-execution/design.md#m51-pickup-local-test-policy) với dữ liệu nội bộ do các nguồn có thẩm quyền phát hành.

- Đối chiếu lựa chọn đã hiển thị với request hiện hành, Booking, Shipment và từng Parcel. Hủy, đổi phiên bản hoặc đổi tập kiện làm mất hiệu lực lựa chọn. Phải có xác nhận rõ từ Dispatch rằng chưa có phân công.
- Coverage phải trả về đúng một Station đang hoạt động. Kiểm lại phiên bản quyết định, Station, khung giờ, múi giờ và lịch Courier. Chỉ xét Pickup non-COD còn hiệu lực tại thời điểm máy chủ. Không suy Station từ điểm Drop-off.
- ELIGIBLE chỉ cho biết các dữ liệu đã khớp. Lúc ghi phải khóa cùng request với thao tác hủy hoặc đổi lịch, kiểm quyền và các nguồn đến commit, bảo đảm duy nhất một phân công hiện hành và giữ biên nhận theo khóa gốc.
- [OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/217) cần thêm phiên bản phân công đã ghi, bằng chứng lấy hàng từ CUR-05 và người giữ từng kiện. Phân công không làm thay đổi custody. Chưa có nguồn CUS-06, Coverage, lịch và quyền Pickup thực để chạy M5.1-02.

**Tích hợp ngày 16/12.** Triết dùng trực tiếp [PickupRequestReads.Snapshot](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PickupRequestReads.java) của Nam. Khóa tham chiếu Booking gồm ID bản chuẩn bị và phiên bản trước xác nhận, quoteId cùng shipmentId. Không tạo bookingId rời. Trong currentForAssignment, kiểm nguồn Orders và quyền theo thao tác, đối chiếu [giờ phục vụ của Station](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/PickupStationHours.java) với toàn bộ khung giờ lấy. Nguồn bị hủy, sai phiên bản hoặc không khả dụng đều chặn. [Phạm vi quyền và lưu trữ](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7757345416) chỉ ở mức SOURCE/TEST.

## 8. Implementation plan & Docker Compose

1. Đối chiếu code/evidence hiện có và thực hiện mục 7; không viết lại phần đã đạt.
2. Chuẩn bị contract và dữ liệu đầu vào; triển khai business logic + persistence + API, sau đó nối UI/consumer (có thể làm song song).
3. Chạy test liên quan, khởi động môi trường dev/test bằng `docker compose up -d`; dùng build/recreate service thay đổi khi cần, xác minh revision và readiness. Chi tiết lệnh ở [RUNTIME-TESTING](../RUNTIME-TESTING.md).
4. Thao tác thật qua website đúng Portal/menu/role; kiểm UI, DevTools/API, PostgreSQL.
5. PR + required CI, merge hợp lệ, kiểm lại luồng bị ảnh hưởng trên actual develop. Không rebuild toàn bộ stack sau mỗi chỉnh sửa nhỏ nếu không cần.

## 9. Test cases — runtime acceptance

**Dữ liệu:** test account đúng scope và account đối chứng; tạo upstream bằng luồng nghiệp vụ thật hoặc fixture chỉ cho scoped tests. Kịch bản U01 dưới đây giữ phạm vi liên module của V2; nếu có read-back downstream chưa sẵn sàng, kiểm output của task trước và kiểm downstream tại increment/milestone ghi ở mục 2. Không tick parent DONE nếu tiêu chí bắt buộc của parent còn thiếu.

| Case | Precondition | Steps / input | Expected result |
|---|---|---|---|
| DSP-02-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Customer tạo pickup request; Dispatcher mở pool, chọn Courier phù hợp, confirm; app hiển thị lịch; thử hủy theo policy. | Một active assignment, đúng request/courier/time; request hủy không còn eligible. |
| DSP-02-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ phân công request còn hiệu lực; không trùng nhiệm vụ; hủy hiện rõ lý do; Không giữ request đã hủy trong pool khả dụng |
| DSP-02-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Một active assignment, đúng request/courier/time; request hủy không còn eligible. |
| DSP-02-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Một active assignment, đúng request/courier/time; request hủy không còn eligible; không tạo thêm side effect khi chỉ đọc. |
| DSP-02-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Request hủy/hết hiệu lực | Không còn assignable |
| DSP-02-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Courier sai scope/lịch | Từ chối theo contract |
| DSP-02-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Double click hoặc concurrent assign | Một assignment hợp lệ |

**Toàn bộ negative coverage gốc cần bảo toàn:** Request hủy/hết hiệu lực, Courier sai scope, double click hoặc concurrent assign; không tạo assignment trùng.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Request bị hủy không được assign.
- [ ] Không double assignment khi retry.
- [ ] Courier nhận đúng lịch lấy hàng.
- [ ] Một active assignment, đúng request/courier/time; request hủy không còn eligible.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#dsp-02).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tạo pickup request giả thay Customer.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
