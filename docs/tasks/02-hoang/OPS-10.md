# [OPS-10] Tiếp nhận hàng Pickup từ Courier về Station

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-10` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-10) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-10` |
| Portal / menu | Operations / Pickup Inbound, Receipt |
| Dependency tham chiếu (xem increment bên dưới) | [CUR-05](../01-triet/CUR-05.md), [OPS-02.a](../02-hoang/OPS-02.md) |
| Đầu ra được dùng bởi | Nghiệm thu milestone tương ứng |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §22, §24 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện tiếp nhận hàng pickup từ courier về station trong phạm vi Operations / Pickup Inbound, Receipt. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUR-05](../01-triet/CUR-05.md), [OPS-02](../02-hoang/OPS-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Pickup Courier, Station Clerk.

**Không thuộc phạm vi / tránh dư thừa:** Không tạo lại chức năng Pickup của app. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S5-01](../TASK-MAPPING.md#b-s5-01), [B-S5-02](../TASK-MAPPING.md#b-s5-02), [B-S5-03](../TASK-MAPPING.md#b-s5-03), [B-S8-01](../TASK-MAPPING.md#b-s8-01), [C-S5-05](../TASK-MAPPING.md#c-s5-05), [C-S5-07](../TASK-MAPPING.md#c-s5-07), [C-S8-02](../TASK-MAPPING.md#c-s8-02)

## 3. Business workflow & rules

1. Đọc actual pickup handoff và exact set.
2. Scan, đối chiếu, ghi sai lệch.
3. Station xác nhận nhận thật qua custody service.
4. Cho kiện đã nhận vào Inventory.

**Ràng buộc hành vi:** Đúng Station, exact set và proof; lỗi không cập nhật holder hoặc inventory.

**Data invariants:** Pickup inbound receipt/items, pickup attempt refs, custody event/holder; unique handoff receiving, transaction; discrepancy refs nếu có.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Pickup Inbound, Receipt. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-10 — Nhận hàng từ Pickup](../wireframes/OPS-10.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Pickup Inbound queue có courier, request, exact set và proof; detail scan, expected/actual, mismatch và receipt; xác nhận chỉ khi đạt policy.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Nhận hàng từ Pickup | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Pickup Inbound queue: courier/request/status; receipt và Inventory sau giao dịch |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Đúng Station, exact set và proof; lỗi không cập nhật holder hoặc inventory |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Request / Courier | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Bằng chứng lấy hàng | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Expected / actual | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Quét và sai lệch | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận nhận hàng | CTA chính | Đúng Station, exact set và proof; lỗi không cập nhật holder hoặc inventory |
| Xem biên nhận | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không tạo lại chức năng Pickup của app. Mọi biến thể phải giữ được thao tác chính và điều kiện: Đúng Station, exact set và proof; lỗi không cập nhật holder hoặc inventory. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET actual pickup handoff từ CUR-05; POST receiving scan/confirm qua custody service; validate assigned site, proof, state, exact set; phát event sau commit.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Đúng Station, exact set và proof; lỗi không cập nhật holder hoặc inventory |
| Transaction / retry | Pickup inbound receipt/items, pickup attempt refs, custody event/holder; unique handoff receiving, transaction; discrepancy refs nếu có. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Pickup inbound receipt/items, pickup attempt refs, custody event/holder; unique handoff receiving, transaction; discrepancy refs nếu có.

**Tiêu chí read-back riêng:** Receipt đúng và holder Station, pickup thất bại không nhập kho; event tracking hợp lệ.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Station receiving
- pickup proof reader
- custody

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/010-pickup-dispatch-execution/spec.md) · [spec.md](../../../specs/011-station-intake-walkin-custody/spec.md); reuse: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Station/Orders ports là reuse points, không phải implementation task này. S2/S3/Return/Partner source và genuine producer phải được xác minh trước runtime acceptance.


### Nhận Pickup tại Station trong SOURCE/TEST

Bản ghép thử sau V88 và V89 dùng lần lượt [lưu trữ](../../../contracts/pickup-receiving/private-storage.sql), [quyền](../../../contracts/pickup-receiving/station-scope.sql), [đọc](../../../contracts/pickup-receiving/station-read.sql) và [ghi](../../../contracts/pickup-receiving/station-command.sql), [khởi tạo Courier v1 của CUR-05](https://github.com/phamquoainam/logistics-capstone-project/blob/dc01d3a3a42ddae20aafc71d65e58de77dd0545b/contracts/pickup-collection/initial-holders.sql), cuối cùng là [liên kết Tracking của Orders](https://github.com/phamquoainam/logistics-capstone-project/blob/f09adb8465f67e81af98665e242f19ed6b23c3d4/contracts/pickup-receiving/orders-tracking.sql). Các tệp nguồn vẫn nằm trong contracts. [V90](../../../app/backend/src/main/resources/db/migration/V90__pickup_station_receiving.sql) ghép đủ sáu phần trong một giao dịch. Chưa áp dụng lên target chung.

V89 đứng riêng vẫn kế thừa quyền đọc và ghi cả bảng từ V21. Giữ Runtime tắt đến khi đã ghép phần thu hẹp quyền và [kiểm tra bằng đúng vai trò Runtime](https://github.com/phamquoainam/logistics-capstone-project/blob/dc01d3a3a42ddae20aafc71d65e58de77dd0545b/contracts/pickup-collection/verify-runtime.sql). Sau khi ghép, Runtime chỉ đọc 12 cột cũ và chỉ ghi 7 đầu vào Intake. Hai cột `pickup_proof_id` và `pickup_scan_id` phải từ chối cả đọc lẫn ghi trực tiếp. [Kết quả PostgreSQL 18 cô lập](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7765384986) chưa chứng minh COLLECT và CONFIRM thành công trên đơn Pickup thật.

- Theo [Demo Pack V2](https://github.com/phamquoainam/logistics-capstone-project/blob/79f74d8f2e6f5a41ae7d3b7ad5d575c52bce46af/docs/runbooks/roles-demo.md#pickup-scope), xem cần `SITE_READ` và `PICKUP_RECEIVING_READ` còn hạn tại cùng Station. Quét, xác nhận và khôi phục lệnh của chính mình cần thêm `PICKUP_RECEIVING_CONFIRM`. Chưa có ánh xạ VT-1 được duyệt cho target.
- [Identity](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/infrastructure/JdbcWorkforceCommands.java) và [Dispatch](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcWorkforceSiteAssignments.java) dùng lại lệnh Workforce hiện có. [Workforce cho Station](https://github.com/phamquoainam/logistics-capstone-project/commit/5b1f99c5d5d0d885f0db451c7d5ff32abb800455) dùng quyền quản trị SYSTEM IAM. Cờ `identity.workforce-management.pickup-receiving-enabled` mặc định tắt. Chỉ bật được khi Workforce, Operations và Pickup Receiving cùng sẵn sàng trong LOCAL/TEST. Dispatch cần đúng một dịch vụ nhận hàng. Hai mã quyền chỉ áp dụng cho nhân viên Operations tại Station.
- Tại `/admin/security/staff?tab=workforce`, `VITE_WORKFORCE_PICKUP_RECEIVING_ENABLED=true` hiện lựa chọn cho Operations đang hoạt động. Mặc định tắt. Biểu mẫu cảnh báo nếu các quyền cần thiết của nhân viên tại cùng trạm không bao phủ thời gian đã chọn. Quản trị viên cấp từng quyền riêng. Máy chủ kiểm tra lại khi thao tác.
- Kiểm tra mã nguồn đạt 42 ca Maven, 13 ca Web, TypeScript, ESLint và 5 ca kiểm tra báo cáo CI. Chromium cô lập ở 1366, 390 và 320 px dùng phản hồi giả lập có ETag, kiểm tra cảnh báo và đổi sang Courier. Chưa cấp quyền thật hoặc nghiệm thu với máy chủ và dữ liệu chung.
- [Lịch sử L010](https://github.com/phamquoainam/logistics-capstone-project/commit/7f5ec009486c63f3ef5c6c1c3987a98813cd6ea0) trong hồ sơ Staff chỉ hiển thị bốn quyền phân công và lấy hàng của DSP-02/CUR-05. Trước khi sửa, một dòng L010 khiến toàn bộ hồ sơ báo `RESPONSE_INVALID`. Đã kiểm tra lịch sử có cả quyền đang hoạt động và quyền đã thu hồi trong Chromium cô lập. Không hiện nút cấp hoặc thu hồi bốn quyền này. Mã lạ và dữ liệu sai nhân viên vẫn bị từ chối.
- [L010 cho DSP-02/CUR-05](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7765508835) dùng cùng khóa Identity và Network, với cờ riêng mặc định tắt. Dispatcher dùng `operations` với `PICKUP_ASSIGNMENT_READ` hoặc `PICKUP_ASSIGNMENT_WRITE`. Courier dùng `pickupTask` với `PICKUP_TASK_READ` hoặc `PICKUP_TASK_CONFIRM`. Thao tác cuối yêu cầu mã quyền `PICKUP_CONFIRM` của Courier. Trong mã Java, thao tác `Operation.PICKUP_CONFIRM` thuộc nhân viên trạm và yêu cầu `PICKUP_RECEIVING_CONFIRM`.
- Mọi thao tác cần `SITE_READ` và quyền đọc cùng Station. Ghi hoặc khôi phục lệnh cần thêm quyền ghi đúng loại. Trong `Work.apply(resource, actor, scope)`, DSP-02/CUR-05 còn phải khóa yêu cầu và kiểm phân công, Courier, lượt lấy, tập kiện và phiên bản. Kiểm quyền Station không chứng minh phân công. Không giữ callback sau khi giao dịch kết thúc.
- [PickupReceivingInbox](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/PickupReceivingInbox.java) cung cấp danh sách theo thứ tự UUID PostgreSQL, tối đa 50 lượt mỗi trang. Chi tiết chỉ tính các lượt quét của nhân viên đang xem. Biên nhận đã ghi được tra theo proof tại trạm, không trả khóa lệnh hoặc thông tin cá nhân. Nguồn lỗi không được trả danh sách rỗng.
- [JdbcStationInventory](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcStationInventory.java) chỉ đọc cột custody cũ để giữ luồng tại quầy khi siết quyền V89. [Hợp đồng Inventory](../../../contracts/station-inventory/README.md) còn yêu cầu mã tiếp nhận và mã quét tại quầy. Không dùng mã proof của Courier thay hai mã này.
- [Chọn Courier Pickup](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7771810355) chỉ qua GET trên `/api/v1/ops/sites/{siteId}/pickup-requests/{requestId}/couriers`, cùng cờ phân công mặc định tắt. Sau khi kiểm quyền đọc và ghi, đúng Station, lịch và sức chứa, Workflow chuyển đúng ngữ cảnh đã cấp và tài nguyên giao dịch cho `OperationalStaffAdmission.pickupCourierDisplayName`. Chỉ trả tên khi tài khoản Courier hợp lệ, giữ khóa và kiểm lại tên cùng phiên bản xác thực trước commit. Tài khoản được xác minh không đủ điều kiện cho kết quả rỗng. Không tra được tài khoản, mất nguồn hoặc mất phiên phải dừng. Chọn tên chưa tạo phân công.
- Đã ghép riêng [DSP-02](https://github.com/phamquoainam/logistics-capstone-project/commit/e54d209a8fe09ec2405a31b45e8aa74aed48f1a5) và Orders `c13a91e2` với đoạn chuyển tiếp trong PickupDispatchContext tại bộ kiểm thử. PostgreSQL 18 cô lập, controller trong tiến trình, hai kiện Business. Một Courier đúng ID và tên, chỉ hai trường, cấm lưu cache. Sau phân công, yêu cầu cũ bị từ chối, yêu cầu khác cùng ca hết suất trả danh sách rỗng. Nhận đủ hai kiện tại Station, gửi lại vẫn một biên nhận và một sự kiện, thu hồi hết quyền tạm. Chưa nghiệm thu Web qua HTTPS hoặc Android.
- [Kiểm tra Courier đích khi phân công](https://github.com/phamquoainam/logistics-capstone-project/commit/6ba7f5821b9988fffb5f06a72f322ba13c172efb) hỗ trợ DSP-02. Workflow dùng `PickupDispatcher` gắn với đúng phiên Ops. Sau khi kiểm quyền phân công, `JdbcStationReceivingScope.requirePickupCourier` kiểm đủ `SITE_READ`, `PICKUP_TASK_READ`, `PICKUP_CONFIRM` còn hiệu lực của Courier đích ở cùng Station và phiên bản. Identity dùng `OperationalStaffAdmission.requirePickupCourier` kiểm tư cách Courier và phiên bản xác thực của tài khoản. Cả hai kiểm lại trước commit. Chỉ dùng cho phân công mới. Không dùng quyền để suy ra lịch rảnh hoặc để kiểm lại biên nhận cũ.
- Kiểm tra này mặc định tắt. Java đạt 50/50, danh mục 2/2. Bản ghép thử điểm gọi trên [mã của Triết](https://github.com/phamquoainam/logistics-capstone-project/commit/93fac4001103d531fe0839aca920ae1b009e9254) biên dịch và đạt 6/6 ca sẵn có. PostgreSQL 18 Runtime thực thi được truy vấn và từ chối tài khoản không tồn tại. Còn ghép Workflow, lịch, sức chứa, ca tài khoản hợp lệ và thu hồi thực tế.
- [Nguồn JDBC của trạm](https://github.com/phamquoainam/logistics-capstone-project/commit/e741ad71b34cd71ca7da64afdf05bd1fb585bb1b) đối chiếu phiên bản phân công, bằng chứng COLLECT, tập kiện Orders và Courier đang giữ từng kiện ở phiên bản 1. Sau khi xác minh quyền tại trạm, Workflow cấp khóa CHANGE trong cùng giao dịch. Dispatch khóa mã lệnh trước khi tra biên nhận, khóa các kiện theo thứ tự UUID của PostgreSQL rồi đọc lại dữ liệu hiện hành. DETAIL và LIST chỉ tính bản quét đã commit khớp nhãn.
- [Station dùng chung khóa yêu cầu](https://github.com/phamquoainam/logistics-capstone-project/commit/f9cabf4adfd27111e549dfe0546689d7fc30c080) với [Workflow của Triết](https://github.com/phamquoainam/logistics-capstone-project/commit/d5d6b9335bc6b73f624ad4a005a003d5735261eb). Khi nối Workflow, truyền `PickupRequestLock.change(source)` vào `scanPickup` và `confirmPickup`. Station chuyển đúng tài nguyên giao dịch đã kiểm quyền và ID yêu cầu vào `Change.acquire`. Hai kết nối PostgreSQL 18 đã kiểm khóa yêu cầu và khóa lệnh cùng hiệu lực, giải phóng sau commit và rollback, từ chối nhầm giao dịch, sai yêu cầu và dùng lại khóa đã đóng.
- Kiểm thử chọn lọc đạt 110/110 ca, gồm 6 ca JDBC và 24 ca kiến trúc. Bản ghép với Triết và [Booking của Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/6034a0403ed759950e1f98494d54fe2ee9eb655b) đạt 182/182 ca trong 19 lớp. Hai bộ có ca trùng. Khi [Triết bổ sung chi tiết Courier](https://github.com/phamquoainam/logistics-capstone-project/commit/93fac4001103d531fe0839aca920ae1b009e9254) và [Nam bổ sung Coverage](https://github.com/phamquoainam/logistics-capstone-project/commit/b7a58c6210a8754a3dd64477fffba7ee298185e3), 28/28 ca trong ba lớp kiểm thử thay đổi đã qua trên bản ghép. PostgreSQL 18 cô lập đã kiểm khóa cùng mã lệnh trên hai kết nối, giải phóng khi rollback và từ chối khi thiếu bằng chứng. Chưa chứng minh hai lệnh hợp lệ tranh chấp trên cùng lô thật. Chỉ xác nhận sau khi COLLECT và đủ bản quét đã commit. Dùng lại khóa lệnh gốc khi mất phản hồi. Biên nhận lịch sử không cho biết ai đang giữ kiện hiện tại.
- Hàm ghi trả `{replayed, entry}`. PostgreSQL quyết định `replayed` khi đang giữ khóa của nhân viên, trạm và mã lệnh. Lịch sử chỉ lưu `entry`. Danh sách kiện, người thao tác và thời điểm lấy từ bằng chứng gốc.
- Chỉ xác nhận mới qua đối chiếu đủ tập mới gọi `TrackingWriter.append` với giao dịch đang mở, tham chiếu nội bộ `tracking` (mã sự kiện, đơn, trạm, nhân viên, môi trường, thời điểm) và tập kiện bất biến. Orders phải kiểm lại Booking, Request và tập kiện trước khi ghi. Thiếu bộ ghi hoặc lỗi ghi phải hủy giao dịch. Quét, phát lại và khôi phục không tạo sự kiện. Thiếu ràng buộc hai chiều với Tracking phải chặn xác nhận. [Bản ghép PostgreSQL 18](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7765866872) đã kiểm hai khóa ngoại và quyền Runtime. `TrackingWriter.orders` dùng `PilotHandling.acceptPickup` với đúng request và Station của giao dịch gốc. Workflow phải cung cấp `PickupConfirmation` còn hiệu lực và cấu hình Orders có nguồn Pickup. Chưa nghiệm thu chuỗi Booking, COLLECT và CONFIRM thật.

#### Courier đối chiếu bàn giao sau khi lấy hàng

Theo [CUR05-HANDOVER-READ đã chốt](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7774750562), Hoàng phụ trách [nguồn đọc V90](../../../contracts/pickup-receiving/station-read.sql) trong SOURCE/TEST LOCAL/TEST. Triết phụ trách Dispatch consumer, GET và Mobile. Dùng lại `dispatch.pickup_receiving_read(uuid,uuid,bigint,text,uuid,text,jsonb)`. Giữ luồng Courier riêng với các lệnh của nhân viên trạm.

| Chế độ | Điều kiện | Biên nhận |
|---|---|---|
| `COURIER_PENDING` | Đã ghi nhận COLLECT của chính Courier, đủ tập kiện thuộc phân công, từng kiện vẫn do Courier giữ ở v1. Trạm quét một phần vẫn thuộc danh sách này. | `receiptId` và `receivedAt` đều null. |
| `COURIER_RECEIVED` | Biên nhận trạm khớp với lần lấy, trạm, Courier, lần chuyển `PICKUP_STATION_RECEIVING` và đủ tập kiện v1 → v2. | Trả mã và giờ nhận gốc. Kiện chuyển đi sau đó vẫn giữ lịch sử này. |

- Chỉ phiên Courier còn hiệu lực với `SITE_READ` và `PICKUP_TASK_READ` hữu hạn tại đúng Station gốc. Kiểm lại phiên, phiên bản trạm và các quyền sau truy vấn. Consumer kiểm lại quyền trên cùng giao dịch đến khi commit. Không dùng quyền xác nhận của trạm, không cấp thêm EXECUTE hoặc truy cập bảng riêng.
- Mỗi lần đọc một chế độ tại một trạm. Đầu vào đúng `{after,limit}` với `after` là UUID phân công hoặc null, `limit` từ 1 đến 50. Kết quả `{items,nextAfter}` sắp theo UUID PostgreSQL tăng dần, trang kế tiếp loại trừ chính mốc. Không có trang kế tiếp thì `nextAfter` là null.
- Mỗi dòng chỉ gồm `assignmentId`, `assignmentVersion`, `stationId`, `parcelIds`, `collectedAt`, `receiptId` và `receivedAt`. Trạng thái do chế độ đọc xác định. Không trả địa chỉ, mã bằng chứng, khóa lệnh, nhân viên hay lịch sử quét. Nếu đối chiếu thất bại, dừng cả trang. Consumer không biến lỗi thành danh sách rỗng hoặc tự xác nhận nhận hàng.

| Tình huống kiểm thử | Kết quả bắt buộc |
|---|---|
| Hai kiện đã lấy, Station chưa nhận hoặc mới quét một | PENDING trả đúng hai kiện, RECEIVED rỗng. Phân công đã bị thay và Courier khác không thấy lô này. |
| Station nhận đủ, phát lại cùng khóa | PENDING rỗng, RECEIVED trả cùng mã biên nhận và thời gian. Không ghi thêm movement hoặc sự kiện. |
| Đổi quyền Workforce | Phiên trước khi đổi bị từ chối. Đăng nhập lại còn quyền đọc nhưng không có `PICKUP_CONFIRM` vẫn đọc được. Mất `PICKUP_TASK_READ` thì cả hai chế độ bị từ chối. |
| Sai trạm, sai loại phiên, sai cursor, thêm khóa ngoài hợp đồng | Dừng đọc. Không trả các trường riêng của nhân viên trạm. |

#### Luồng nhận hàng của nhân viên trạm

[Workflow](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PickupReceivingWorkflow.java) nhận ngữ cảnh do `OperationalStaffAdmission.execute` phát hành. [Cổng nội bộ của Dispatch](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/PickupStationReceiving.java) chỉ trả thông tin để thao tác tại trạm. [Bộ nối JDBC](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupStationReceiving.java) lấy nhân viên từ phiên và tái sử dụng các lệnh, truy vấn và biên nhận đã có.

| Thao tác | Dữ liệu dùng để đối chiếu | Kết quả |
|---|---|---|
| `pending`, `detail` | Station, con trỏ và giới hạn 1–50 hoặc mã proof | Lô chờ nhận và số kiện đã quét của nhân viên hiện tại. Chi tiết có mã kiện, mã lượt quét và thời điểm. |
| `receipt` | Station và proof | Mã biên nhận, lô hàng, phiên bản trạm, thời điểm và số kiện đã nhận. |
| `scan` | Khóa lệnh, bộ chọn, kiện thuộc đơn và nhãn đã quét | Mã lượt quét và thời điểm. Lượt quét không có quyền ghi Tracking. |
| `confirm` | Khóa lệnh, bộ chọn và toàn bộ mã lượt quét | Biên nhận. Chỉ lần ghi mới được chuyển sự kiện sang Orders trong cùng giao dịch. |
| `recover` | Khóa lệnh gốc và bộ chọn gốc | Kết quả đã ghi của chính nhân viên. Không phát lại lệnh và không suy ra vị trí hiện tại của kiện. |

Bộ chọn gồm Station, yêu cầu, phân công, lần lấy hàng theo đúng phiên bản và mã proof. Khi ghép, cấp `PickupRequestLock.change(source)` của Workflow. Quyền đọc Orders cho lệnh mới chỉ có hiệu lực sau khi khóa đúng yêu cầu, đúng giao dịch và đúng mục đích `RECEIVING`. Mã trạm ghi Tracking lấy từ Network theo phiên bản đã chọn. Kết thúc callback thì quyền hết hiệu lực. Chỉ trả kết quả ra ngoài sau commit.

[Bản kiểm thử](https://github.com/phamquoainam/logistics-capstone-project/commit/728195f4b53aacd329da14d3071b36ce16db39d2) đạt 122/122 Java gồm 24 ca kiến trúc, hai kiểm tra danh mục và 117/117 ca trên bản ghép chọn lọc với [Triết](https://github.com/phamquoainam/logistics-capstone-project/commit/28d29dd6c7272481d8b04ed2881d4b8f49b394ef) và [Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/9b4aa98f5e3c3a040f4fafa0fc2666e62eb6fc82). Các bộ có ca trùng. [Triết đã tích hợp kiểm tra quyền Courier đích](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7767247060). Ở revision này chưa đăng ký bean hoặc mở HTTP. Xem các bước nối tiếp bên dưới.

#### Giao diện HTTP nhận Pickup cho Operations

Phạm vi SOURCE/TEST dưới `/api/v1/ops/sites/{siteId}/pickup-receiving`, chỉ trong phiên Ops của nhân viên. Mặc định tắt. Chỉ mở qua cấu hình riêng của bộ lọc Operations. Chưa kích hoạt target. Mọi phản hồi cần `Cache-Control: no-store`. Các trường UUID dùng dạng chuẩn chữ thường, khác UUID rỗng.

| Phương thức và phần đường dẫn | Đầu vào | Kết quả 200 |
|---|---|---|
| GET tại đường dẫn gốc | `after` tùy chọn và `limit` từ 1 đến 50, mặc định 25 | `Page` |
| GET `/{proofId}` | Trạm và mã proof trên đường dẫn | `Detail` |
| GET `/{proofId}/receipt` | Trạm và mã proof trên đường dẫn | `Receipt` |
| POST `/{proofId}/scans` | Bộ chọn, `parcelId`, `shipmentId` và `barcode` dạng `AP-P-` kèm 32 chữ số hex thường | `Scanned` |
| POST `/{proofId}/confirm` | Bộ chọn và `scanIds` không rỗng, không trùng, đủ toàn bộ kiện | `Receipt` |
| POST `/{proofId}/recovery` | Bộ chọn gốc và khóa lệnh gốc, chỉ đọc bằng chứng của người gửi | `Scanned` hoặc `Receipt` |

Dùng [kiểu kết quả của Dispatch](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/PickupStationReceiving.java). GET cần `SITE_READ` và `PICKUP_RECEIVING_READ`. POST cần thêm `PICKUP_RECEIVING_CONFIRM`, một `Idempotency-Key` dạng UUID và một object JSON tối đa 65.536 byte. Bộ chọn gồm `stationVersion`, `request`, `assignment`, `attempt`. Ba tham chiếu cuối chỉ chứa `id` và `version`. Mỗi phiên bản là số nguyên dương an toàn cho JavaScript. ID trạm và proof chỉ lấy từ đường dẫn. Không nhận trường thừa, thông tin phiên hoặc quyền trong body.

Lỗi 400 cho đầu vào sai, 401 cho phiên không hợp lệ, 403 cho thiếu quyền, 409 cho lượt quét hoặc tập kiện không khớp, 412 cho phiên bản Pickup đã cũ và 503 khi chưa thể kiểm chứng nguồn. Không tự tạo khóa mới sau lỗi không rõ kết quả. Khôi phục bằng khóa gốc và bộ chọn ban đầu.

[Bộ xử lý HTTP](https://github.com/phamquoainam/logistics-capstone-project/commit/b204fdaa8bb029d785fd4fbbd0c795686e370ee2) yêu cầu `shipping.pilot.pickup-receiving-enabled` và hai profile customer, identity. Kiểm thử cục bộ đạt 143/143 Java gồm 24 ca kiến trúc và 7 ca HTTP. Spring MVC độc lập đã kiểm đường dẫn danh sách, xác nhận thiếu kiện trả 409 và khôi phục không lộ Tracking. Bản ghép chọn lọc với [Triết](https://github.com/phamquoainam/logistics-capstone-project/commit/30f5ea8515a3d1c57150945cb646f488fedb84f6) và [Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/e266df67fb791ec1c9ca0c92d1e8834ed88ca982) đạt 100/100 ca, gồm kiểm thử dùng chung bộ đọc HTTP. Có ca trùng giữa các bộ. Bộ kiểm thử tại revision này chưa chạy qua bộ lọc Operations, máy chủ HTTPS, Web hoặc giao dịch nhận hàng thật.

#### Cấu hình nhận tại trạm

[Adapter Dispatch, Workflow và bộ lọc Operations](https://github.com/phamquoainam/logistics-capstone-project/commit/1b1f2afc4c3044d2bf636878a828e13aa4c6253a) dùng các điều kiện sau trong SOURCE/TEST.

- Cấu hình Operations đã hợp lệ với các profile `customer`, `identity`, `postgres`, rollout `SANDBOX` và cùng một môi trường `LOCAL` hoặc `TEST` cho `identity.operations.environment` và `shipping.pilot.environment`.
- `shipping.pilot.pickup-enabled` và `shipping.pilot.pickup-receiving-enabled` đều phải là `true`. Cờ riêng mặc định tắt. Cờ lệnh Courier độc lập. Phiên bản `shipping.pilot.pickup-policy-version` phải có giá trị và không thay đổi trong phạm vi nhận hàng.
- Cần đúng nguồn `PickupRequestReads` của Orders, `PilotHandling`, `CarrierNetworkReads` và phiên Staff. Thiếu nguồn Orders khi bật thì Spring không khởi tạo được adapter. Dùng chung `PickupRequestLock.change(source)` với CUS-06 và CUR-05. Không đăng ký nguồn thay thế ở Dispatch.
- Khi bật, bộ lọc cho phép đúng sáu cặp phương thức và đường dẫn nhận hàng ở trên, vẫn yêu cầu phiên Operations và kiểm tra CSRF cho POST. Quyền Site được kiểm tra trong giao dịch. Không cấp quyền từ cấu hình.

Kiểm thử cục bộ đạt 67/67 Java, gồm 24 ca kiến trúc, và 3/3 kiểm tra danh mục CI. Kiểm tra khởi tạo Spring cô lập dùng `JdbcPickupRequestReads` của Nam cùng đầu vào phiên và DataSource mô phỏng. Mặc định không có adapter, workflow hoặc controller nhận hàng. Khi bật có đúng một thành phần mỗi loại, không gọi DB. Đã kiểm thêm [cấu hình Orders và Pricing của Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/638dff271e0a0b0fbf6cae461f6c8685cc9568ba) trong Spring cô lập với cấu hình Pickup chung bật. Xác minh được cả hai bean `PickupRequestReads` và `FreshPickupBookings`. Khi chỉ thay đổi cờ nhận tại trạm, số adapter, workflow và controller OPS-10 lần lượt là 0 khi tắt và 1 khi bật. Chưa khởi tạo toàn bộ Booking, kiểm migration chính thức hoặc chạy phiên HTTPS được cấp quyền.

#### Ghép Booking và Station trong SOURCE/TEST

[Factory V89 của Triết](https://github.com/phamquoainam/logistics-capstone-project/commit/c9943e7b398f75312d46770376b6cd8ecde4d27d) và [Booking của Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/68cac06daf33daa8ec83a645ce89d5c97303539b) đã ghép chọn lọc với [Java của OPS-10](https://github.com/phamquoainam/logistics-capstone-project/commit/6723d4fa72074e49c406cd100fe60c256015895d). Dùng cùng bản của Nam cho `PickupSlotSelection`, `OperationsCoverageReads` và `JdbcOperationsCoverageReads` để có lịch trước khi báo giá. Dùng chính sách phân công và Factory từ Triết, kiểm tra phạm vi Station của Hoàng.

Đã đạt 302/302 ca Java trong 38 lớp. Trong Spring cô lập với DataSource và phiên Operations mô phỏng, mặc định không có Factory, Booking hoặc Receiving. Khi bật Pickup có đúng một Factory và một Booking. Khi bật thêm Receiving có đúng một dịch vụ, workflow và controller nhận hàng. [Kết quả ghép](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7769691965) không bao gồm giao dịch nhận hàng trên lô thật.

Với [Courier 8006600a](https://github.com/phamquoainam/logistics-capstone-project/commit/8006600aa470cef1ed13a26793fe160b52e8dc77), đã kiểm thêm 5/5 ca cấu hình và 9/9 tổ hợp Spring cô lập, gồm mặc định tắt và tám tổ hợp đọc Courier, ghi Courier và nhận tại Station khi Pickup bật. Cờ của một bên không tự bật bên còn lại.

#### Kiểm tra phân quyền L010 trên PostgreSQL cô lập

[PickupWorkforceFixture](../../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/PickupWorkforceFixture.java) chỉ dùng trong gói kiểm thử Identity với phiên SYSTEM thực của fixture TEST và Station còn hiệu lực. Dùng sau khi ghép các phần SQL ở trên.

1. Khởi tạo bằng DataSource Runtime, `JdbcStaffAdministration`, `fixture.protection()` và mã yêu cầu đã được tiếp nhận. Dùng tài khoản tổng hợp đã nhận lời mời và kích hoạt qua Identity.
2. Gọi `grant(key, staff, staffVersion, station, permission, from, until)` cho từng quyền riêng. Mỗi nhân viên cần `SITE_READ`, Operations cần thêm `PICKUP_ASSIGNMENT_READ` và `PICKUP_ASSIGNMENT_WRITE`, Courier cần `PICKUP_TASK_READ` và `PICKUP_CONFIRM`. Dùng `receipt().committedVersion()` cho lần cấp mới tiếp theo của cùng nhân viên. Giữ khóa gốc và toàn bộ tham số khi tra lại cùng lệnh.
3. Đăng nhập Operations sau khi cấp xong. `StationSortingCommandPostgresCases.admission(source, access, () -> true)` chỉ bật kiểm tra Courier đích trong fixture. Trong callback của `execute`, dùng `PickupDispatchContext.dispatcher` của Triết với `JdbcStationReceivingScope.requirePickupCourier`. Kiểm tra phiên và phạm vi trên cùng giao dịch.
4. Thu hồi bằng `revoke(key, issued, assignmentVersion)` với phiên bản của quyền địa điểm. Đối chiếu quyền còn hoạt động trước khi đóng fixture.

PostgreSQL 18 cô lập đã xác thực 88 migration đến bản ghép V90. Hai lần cấp sai nhóm bị từ chối. Đã cấp sáu quyền bằng luồng Workforce, kiểm tra gửi lại cùng khóa, chấp nhận đúng Courier rồi từ chối sau khi thu hồi quyền xác nhận. Đã kiểm tra thu hồi và gửi lại cho cả sáu quyền, còn 0 quyền hoạt động tại Station thử nghiệm. Cụm tạm đã dừng. Mã biên dịch của hai fixture trùng với bản kiểm tra, 28/28 ca Java và 3/3 kiểm tra danh mục đạt. Bộ kiểm tra dùng phiên đăng nhập thật với bộ xác minh token trong phạm vi test. Chưa kiểm HTTP, APK, dữ liệu dùng chung hoặc phân công thật.

#### Bộ lọc Operations cho DSP-02

[Phần Identity của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/commit/a5ffaed42c70745c3962d6034410acc3befc6d25) ban đầu cho qua hai cặp phương thức và đường dẫn của [đề nghị phân công đầu tiên](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7769978562).

| Phương thức | Đường dẫn sau `/api/v1/ops/sites/{siteId}/pickup-requests` | Mục đích |
|---|---|---|
| GET | Đường dẫn gốc | Danh sách yêu cầu đủ điều kiện tại Station |
| POST | `/{requestId}/assignments` | Tạo phân công đầu tiên, cần CSRF của phiên Operations |
| GET | `/{requestId}/assignments/commands/{operationKey}` | Tra cứu theo khóa lệnh đã gửi |

Cờ `shipping.pilot.pickup-assignment-enabled` mặc định tắt. Để khởi tạo cần Operations hợp lệ, Pickup bật, cùng môi trường LOCAL/TEST giữa Operations, Admin và Shipping, phiên bản policy Booking không rỗng, không có khoảng trắng hai đầu và tối đa 64 ký tự. Bộ lọc kiểm lại cấu hình, môi trường và phiên bản gốc. Kiểm tra Courier đích dùng cùng điều kiện tại thời điểm kiểm và trước commit. Cờ nhận tại Station và hai cờ của Courier độc lập.

Bộ lọc không cấp quyền địa điểm. Controller và Workflow của Triết vẫn phải kiểm tra phiên bản, khóa lệnh, đầu vào, tài khoản và quyền trên cùng Station. Chưa nghiệm thu qua HTTP với dữ liệu thật.

Ngày 16/12/2026, 64 kiểm thử Maven và 3 kiểm thử danh mục CI đạt. Ghép mã [DSP-02](https://github.com/phamquoainam/logistics-capstone-project/commit/76eedd05c55ca9402d2052e7a3ffbbf910a47a6c) với [Booking](https://github.com/phamquoainam/logistics-capstone-project/commit/68cac06daf33daa8ec83a645ce89d5c97303539b), 14 kiểm thử liên quan đạt. Một ca MockMvc cô lập đi qua bộ lọc, controller và workflow thật với phiên và cổng lệnh giả lập. POST và GET trả cùng biên nhận, chỉ POST ghi nhận thao tác. Cả hai yêu cầu gửi `If-Match` là phiên bản request trong dấu ngoặc kép. GET truyền đúng `stationVersion` và `courierId` qua query, không gửi `Idempotency-Key`. Chưa nghiệm thu Web, phân công PostgreSQL hay quyền trên target chung.

[Client Operations](https://github.com/phamquoainam/logistics-capstone-project/commit/0c61c4293b5d18468a8d51c353dc3de4accef444) dùng `pickupAssignmentRequest(selection, parse, method)`. Lựa chọn gồm mã và phiên bản Station, mã và phiên bản request, mã Courier và khóa lệnh. Giữ nguyên lựa chọn đầu tiên để tra cứu khi chưa rõ kết quả POST. Client kiểm tra tài khoản và môi trường sau khi lấy khóa phiên. Gặp phản hồi ghi không đọc được thì trả `OUTCOME_UNKNOWN`, không tự ghi lại. Kiểm thử Web liên quan đạt 51/51.

[Tra danh sách theo Station](https://github.com/phamquoainam/logistics-capstone-project/commit/93c5b6584b47c308e4bf7c97a8fd44e783a0892b) bổ sung riêng GET tại đường dẫn gốc của danh sách theo [bàn giao của Triết](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770323514). Dùng `operationsRequest` để đọc JSON. Triết kiểm tra query và quyền `SITE_READ` cùng `PICKUP_ASSIGNMENT_READ` tại Station, không yêu cầu quyền ghi. Chỉ hiển thị yêu cầu còn mở chưa phân công khi Orders và Dispatch cùng xác nhận. Kiểm thử sau thay đổi này đạt 8/8 Java và 21/21 Web, TypeScript và ESLint đạt. Các bộ kiểm thử có ca trùng. Chưa xác minh controller danh sách hay giao diện trên dữ liệu thật.

#### Nhận hàng lấy tận nơi trên Web Operations

[Khôi phục bằng bàn phím](../../../app/frontend/web/ui-unit-tests/pickup-receiving.spec.ts) giữ tiêu điểm ở nút tra cứu lệnh gốc khi mất phản hồi, kể cả khi rời trang và quay lại. Nếu quét đủ, tiêu điểm chuyển đến tiêu đề tiến độ. Nhấn Enter thêm lần nữa không xác nhận nhận hàng. Người vận hành chủ động chuyển đến nút xác nhận sau khi kiểm đủ kiện.

[Mã nguồn Web](https://github.com/phamquoainam/logistics-capstone-project/commit/fc8e6fe220ea27297132db2fcf4803d52ae3e894) dùng lại phiên Staff, danh sách trạm, bộ quét và điều hướng Operations. Trong bản dựng customer, menu **Nhận hàng lấy tận nơi** và đường dẫn `/ops/pickup-receiving` chỉ xuất hiện khi `VITE_PICKUP_RECEIVING_ENABLED=true`. Mặc định tắt. Cấu hình Web không cấp quyền hoặc bật dịch vụ.

1. Chọn trạm, mở yêu cầu và kiểm tra nhân viên lấy hàng, mã bằng chứng cùng danh sách kiện. Khi không xác minh được nguồn, màn hình báo lỗi và yêu cầu tải lại.
2. Trường `Detail.canConfirm` cho biết quyền thao tác tại thời điểm đọc. Máy chủ kiểm lại quyền và phiên bản khi ghi. Quét nhãn trên từng kiện. Nhãn ngoài lô, nhãn sai và kiện đã ghi nhận không tạo lệnh mới.
3. Chỉ xác nhận khi đã quét đủ và đã kiểm tra hàng thực nhận. Nếu mất phản hồi, giữ màn hình mở và chọn **Tra cứu yêu cầu gốc**. Khóa chỉ giữ trong bộ nhớ màn hình. Không tự phát lại lệnh. Sau khi nhận đủ, chọn **Kiểm tra lại biên nhận** để đọc lại kết quả tại trạm. Biên nhận không chứng minh vị trí hiện tại của kiện.
4. Nếu lô đã rời danh sách chờ, chọn đúng trạm và mở **Tra cứu biên nhận đã lưu**. Nhập mã bằng chứng lấy hàng đầy đủ rồi chọn **Xem biên nhận**. Chức năng này chỉ đọc biên nhận đã lưu, không khôi phục khóa của lệnh chưa rõ kết quả. Khi chưa tra cứu được, kiểm tra lại trạm và mã bằng chứng trước khi tiếp tục.

Kiểm thử SOURCE/TEST của Hoàng đạt 131/131 Java cho thay đổi quyền, 61/61 Web, TypeScript và ESLint. Trong Chromium cô lập ở 320, 390 và 1366 px, đã kiểm tra lô chờ nhận, sai nhãn, quét trùng, mất phản hồi, khôi phục, xác nhận đủ kiện, đọc biên nhận, chỉ đọc và thu hồi quyền. Dữ liệu tổng hợp chỉ phục vụ kiểm thử giao diện.

[Đối chiếu lại sau quét](https://github.com/phamquoainam/logistics-capstone-project/commit/6e6bb1b8eb2d9409086427e49a227c8acc7cdd30) yêu cầu giữ nguyên tập mã kiện và mọi mã quét, thời điểm đã quan sát cho từng kiện. Cho phép đảo thứ tự và ghi nhận thêm lượt quét hợp lệ. Khi dữ liệu không khớp, màn hình ẩn nút xác nhận, báo lỗi và yêu cầu đối chiếu lại. Đã tái hiện rồi kiểm tra lại ba ca thay mã kiện, mã quét và thời gian quét trước đó trong Chromium cô lập. Cả ba đều không gửi xác nhận. TypeScript, ESLint và 9 ca Web đạt. Luồng mất phản hồi, khôi phục bằng khóa gốc, kiểm tra biên nhận, chỉ đọc và từ chối vẫn đạt ở 1366, 390 và 320 px với dữ liệu tổng hợp.

Bản ghép chọn lọc với [CUR-05](https://github.com/phamquoainam/logistics-capstone-project/commit/3de599b090c62332b72d87961a4d8e754b912fdb) và [CUS-06](https://github.com/phamquoainam/logistics-capstone-project/commit/a85f853e839b27358f3901215a1b68f2bbcd506a) đạt 89/89 ca Java trong 8 lớp. Hai tệp HTTP dùng chung trùng bản của Triết. [Tra cứu sau khi mở lại Web](https://github.com/phamquoainam/logistics-capstone-project/commit/2254457a8ccb08fdd62e88b292bd673586ad618d) đạt 8/8 kiểm thử liên quan, TypeScript và ESLint. Chromium cô lập 320, 390 và 1366 px đọc lại đúng biên nhận sau khi tải lại với danh sách chờ trống, vẫn chỉ có hai lượt quét và một lần xác nhận. Chưa gồm bộ PostgreSQL của Nam, phiên HTTPS thực, Inventory, Tracking hoặc nghiệm thu theo mục 9.

#### Kiểm tra tích hợp ngày 16/12/2026

Hai ca SOURCE/TEST dùng PostgreSQL 18 cục bộ, mỗi ca có một cơ sở dữ liệu riêng. Bản ghép dùng [Orders của Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/c13a91e21ee7ed884b0203f1ef677ce3772d854f), [Dispatch của Triết](https://github.com/phamquoainam/logistics-capstone-project/commit/f7ad77a58d924f6cd873bf1a613aa2b3ece6af0b) và [Station của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/commit/3eeb097359eea45d6e9e0577d52c214b513bdb9f). Spring tạo `PilotHandling` từ cấu hình Orders và bộ đọc Pickup hiện hành. V90 là bản ghép sáu phần chỉ dành cho kiểm thử. Controller chạy trong tiến trình với bộ xác minh token dành cho test.

| Ca | Bằng chứng |
|---|---|
| [Personal và bản vá dùng chung](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7771036033) | Hai Booking cùng khung giờ, một chỗ trống. Sau phân công, danh sách chỉ còn yêu cầu Business. Đối chiếu đúng hai trường địa bàn. |
| [Business](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7771149457) | Ưu tiên yêu cầu Business và bật nhận hàng doanh nghiệp trong ca này. Trước xác nhận, tổ chức đọc được `WAITING_FOR_HANDOVER`. Sau xác nhận và gửi lại, tổ chức đọc được `AT_STATION`, một sự kiện cấp đơn và hai sự kiện cấp kiện. Đơn Personal còn lại không có sự kiện nhận. |

Cả hai ca đã kiểm tra hai kiện do Courier giữ ở phiên bản 1 sau COLLECT. Trạm thiếu một lượt quét bị từ chối. Quét đủ vẫn giữ nguyên bên giữ kiện đến khi xác nhận. Sau xác nhận, cả hai kiện thuộc trạm ở phiên bản 2, danh sách chờ trống và tra cứu hoặc gửi lại đều trả cùng biên nhận. Đã thu hồi hết quyền test và dừng hai máy chủ.

[Khôi phục trong cùng tab](https://github.com/phamquoainam/logistics-capstone-project/commit/f6819da44e2f1e9fb87d4989c09da83566ad55bf) giữ lệnh chưa rõ kết quả trong bộ nhớ của nhân viên hiện tại khi chuyển màn hình. Khi quay lại, đợi phản hồi đang xử lý và đối chiếu lại trạm. Chỉ tra cứu bằng khóa gốc, không gửi lại mã quét hay hiển thị lô cũ. Đổi nhân viên, mất phiên hoặc trạm không khớp sẽ bỏ lệnh chờ. Tải lại toàn trang vẫn cần tra cứu biên nhận theo mã bằng chứng. Playwright đạt khi bật và tắt cờ. Chromium với API mô phỏng ở 320, 390 và 1366 px chặn trạm có cùng mã nhưng khác ID.

[Kiểm phân công lại](https://github.com/phamquoainam/logistics-capstone-project/commit/d6637610232496f3b0a3662761772aebd666d49c) theo [BC-049](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7772423905). Khi bằng chứng lấy hàng trỏ đến phân công phiên bản 2, dữ liệu kiểm thử phải khớp cả ID, phiên bản và Courier mới. Phiên bản giữ kiện vẫn là 1 trước khi trạm nhận. Đã kiểm 70/70 Java, 8/8 Web và 3/3 kiểm tra danh mục. [Triết đã ghép Identity](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7772374226) với danh sách Courier của lượt phân công đầu.

**16/12 · Trạm nhận lô Business sau khi điều phối đổi Courier.** Đã ghép [V92 của Triết](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7772784417), Orders `c13a91e2` và OPS-10 `bc007cd4` trong Spring TEST với PostgreSQL 18 cô lập. Từ biên nhận phân công v1 trên V90, áp dụng ứng viên V92 một lần, kiểm lần hai không còn migration. Chưa ghép V91. Bật riêng hai cờ phân công và [Business Intake](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7772889161) trong bộ test trước khi tạo context. Tra đúng hai khóa cũ và mới. Sau COLLECT, nhận thiếu bị từ chối và cả hai kiện vẫn ở COURIER v1. Xác nhận đủ chuyển cả hai sang SITE v2. Đảo thứ tự hai mã quét khi phát lại vẫn nhận cùng biên nhận dù Java và PostgreSQL sắp UUID khác nhau. Business đọc AT_STATION với một sự kiện và hai kiện riêng biệt. Personal không đổi. Không còn grant thử và đã dừng cụm. SHA-256 log `e82c0fb74fb0ef220a08a7aea843f7d1cec65878ffbb7149f725abe84387ddee`. Đây là kiểm chứng qua controller trong tiến trình, chưa nghiệm thu Web hoặc Native.

[Guard Operations cho DSP-02](https://github.com/phamquoainam/logistics-capstone-project/commit/8a2f77ad074e5d2760bb2c69fc028b0afec031d0) theo [bàn giao HTTP](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7772831743) chỉ nhận hai POST dưới `/api/v1/ops/sites/{siteId}/pickup-requests/{requestId}/assignments` có hậu tố `/reassign` hoặc `/reassign/lookup`. Yêu cầu đồng thời `shipping.pilot.pickup-assignment-enabled` và `shipping.pilot.pickup-reassignment-enabled`, phiên Ops, CSRF và URL không có query. Tắt mặc định. Đạt 25/25 Java và 4/4 kiểm tra danh mục. Triết phụ trách controller, quyền nghiệp vụ, tra bằng khóa gốc và màn hình điều phối. Chưa mở endpoint trên môi trường dùng chung.

[Thay đổi phản hồi khi quét](https://github.com/phamquoainam/logistics-capstone-project/commit/bb0bf614113d54819d37d6b109224139b0c84461) xóa thông báo thành công trước đó ngay khi nhân viên nhập mã tiếp theo. Ca hồi quy Playwright đạt với cờ bật và tắt. Đã ghép thử [màn hình điều phối](https://github.com/phamquoainam/logistics-capstone-project/commit/61efe84661f64affa68cfdfd18db5e127428fa51) với màn hình nhận hàng trên Chromium ở 320, 390 và 1366 px bằng API mô phỏng. Kiểm tra riêng liên kết điều hướng, tải lại biên nhận, quét trùng, khôi phục theo khóa gốc và từ chối quyền.

**16/12 · Đối chiếu bàn giao trên lô Business.** Hoàng đã ghép bốn tệp của [Triết a595dc74](https://github.com/phamquoainam/logistics-capstone-project/commit/a595dc74f2e6f9f161634c6a8915dd8aa2cc2ef1) với nguồn đọc [V90 ở 3ea5246b](https://github.com/phamquoainam/logistics-capstone-project/commit/3ea5246b14c0588bcbfdf82ffca5eba2f9dbb193). Trên PostgreSQL 18 cô lập, controller trong tiến trình trả PENDING sau COLLECT rồi RECEIVED sau xác nhận đủ hai kiện tại Station. Cả hai phản hồi có no-store. Bảy trường khớp với phân công v2, thời điểm lấy hàng và biên nhận Station. Gửi lại trả cùng biên nhận. Sau thu hồi còn 0 quyền hiệu lực. Đã dừng cụm tạm. SHA-256 của log là `6b72cc4db05f0d51a9c86c78d979d8547a57ed517b83a8325c00f7b3079a8428`. Dùng lại [bằng chứng Personal của Triết](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7775678311).

[PickupNativeHttpsRuntime](../../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/PickupNativeHttpsRuntime.java) dùng lại bộ chuẩn bị HTTPS của Courier. Chỉ chạy `prepare <thư mục riêng mới>` với `test.pod.full-application=true` và `test.pod.full-application-jar` trỏ tới JAR đã ghép đủ Orders, phân công, nhận hàng và bàn giao. Cần đối chiếu SHA nguồn tích hợp, helper gồm các lớp lồng, JAR, chứng chỉ và APK trước khi chạy. JAR cũ thiếu lớp bị từ chối trước khi tạo PREPARED. Không gửi descriptor, thông tin phiên hoặc lịch nhân viên qua PR.

Khi được phép chạy, caller cung cấp fixture riêng, hạn gốc, cohort tường minh (`PERSONAL` hoặc `BUSINESS`), policy-version, tariff-version, surcharge-vnd tường minh bằng 0, effective-from, effective-to và courier-roster-json của TEST. Chỉ `BUSINESS` bật `shipping.pilot.business-intake-enabled` trong cấu hình riêng của JAR trước khi Orders khởi động. Callback dùng cùng lô từ phân công đến quét và COLLECT trên thiết bị. Đối chiếu PENDING với chi tiết Station trước khi nhận, sau đó đối chiếu RECEIVED với biên nhận. Không tự xác nhận thay Courier. Chưa ghép client điều khiển thiết bị, chưa có JAR và APK cùng revision tích hợp chính thức. Kiểm thử callback và controller trong tiến trình không thay nghiệm thu trên thiết bị.

**16/12 · Khởi động HTTPS trên PostgreSQL 18 cô lập.** Hoàng ghép thử phần Pickup của OPS-10 `93f4b8f8`, Orders `a06562e9` và Dispatch/Courier `6c6d725f`. JAR cục bộ có SHA-256 `c6eaeb4384cef74ae830cbad1e0e59e2f177fca0994bf928e31281fd8e4d5554`. Runner kiểm tra bằng kết nối runtime rằng cả Admin và Staff đều gắn với TEST trước khi dùng lượt `PREPARED`. Khi thiếu Staff, runner từ chối. Khi đủ cả hai, JAR khởi động và ba truy vấn chưa đăng nhập (danh sách Courier, bàn giao, trạm nhận) đều trả 401 kèm `Cache-Control: no-store`. Đã dừng JAR và PostgreSQL, kiểm tra thu dọn thành công. 12/12 kiểm thử chuẩn bị HTTPS đạt. Chưa kiểm tra quyền sau đăng nhập hoặc chuyển giữ kiện bằng JAR này.

**16/12 · Bản ghép M5.1 dành cho camera, SOURCE/TEST.** Hoàng giữ đầu mối #217. Nền `faac0f39` ghép Booking và nhãn #218 `a06562e9`, DSP-02 và CUR-05 #144 `6c6d725f` cùng bốn tệp kiểm tra kết nối từ `a60c3921`. Giữ luồng Delivery trên develop. Không ghép Team #225 hoặc Native COD vào bản camera.

- Flyway của bản ghép có 88 migration đến V90. Giữ V88, V89 và ghép sáu phần theo đúng thứ tự ở trên. V91 COD của Nam và V92 đổi Courier của Triết chỉ đã thử trên bản riêng. Không bật đổi Courier trên schema V90. Không dùng V89 riêng cho lượt chạy.
- PostgreSQL 18 TEST cô lập đã đối chiếu đúng 249 bảng, trong đó 228 thuộc owner chính. `CustodyPrivileges` và [kiểm tra bằng vai trò Runtime](../../../contracts/pickup-collection/verify-runtime.sql) đạt. JAR khởi động với HTTPS, ba GET chưa đăng nhập đều trả 401 và no-store. Cụm đã dừng, kiểm tra thu dọn đạt. SHA-256 log `1efd3a7e84ce96d0603f43b321eb160b8e77dab7d096f656658473fa4bdf5cd1`.
- Java 366/366. Web 27/27 ca client và 12/12 Playwright với dữ liệu kiểm thử. Mobile 150/150 ca liên quan, typecheck và lint đạt. Các ca giao diện chưa chứng minh giao dịch qua HTTPS hoặc quét bằng camera thật.
- JAR TEST cục bộ có SHA-256 `46cab85c7fc3131cd9ab3c7e1a473dcae8a180e1d73b1e30a45200e053525668`, helper `3547adcd1e255aa0689db30f2e00ef32b54d6a63fae00530920fc8bf41304df8`. Khi đóng gói ở máy khác, đối chiếu lại đúng revision và hash tại máy chạy. Chưa tạo PREPARED, APK hay phiên thực thi.

**17/12 · Web và JAR Pickup qua HTTPS trên PostgreSQL 18 TEST cô lập.** Hoàng đã ghép riêng bản sửa [đọc nhiệm vụ đóng của Triết](https://github.com/phamquoainam/logistics-capstone-project/commit/d63c9e7b6570197eb917fbb1c8f5dee71d56ee1d) vào nền `5f781284`. Giữ V90, chưa bật đổi nhân viên, Team hoặc COD.

- Truyền thư mục Web có `dist-customer` vào `PickupNativeHttpsRuntime.run` và đặt `test.reroute.ops-web-entry-sha256` theo tệp JS đầu vào của bản dựng. Web dùng origin của `CourierNativeOpsWebHost`, Android dùng origin JAR của descriptor. Cả hai dùng cùng chứng chỉ thử và hạn gốc. `Plan` lấy từ Booking hai kiện, yêu cầu và nhân viên theo lịch. Cần đối chiếu lại toàn bộ hash ở máy chạy.
- Chỉ chuyển tiếp POST phân công đúng trạm và yêu cầu trong bước phân công. Sau khi đối chiếu đúng lô chờ nhận với thiết bị, Web mới chuyển tiếp quét, tra lệnh gốc và xác nhận theo đúng proof. Khi mất phản hồi, đóng bước ghi và tra cứu theo khóa gốc trước khi thử tiếp. Kiểm thử HTTPS có kiểm sai trạm, sai yêu cầu, sai proof và chặn đổi nhân viên. 345/345 ca Java đạt, gồm 13 ca chuẩn bị HTTPS. Hai kiểm tra danh mục đạt.
- Trên Edge với JAR thật, nhân viên Operations TEST tổng hợp không có trạm đăng nhập thành công. Hai menu `/ops/pickup-requests` và `/ops/pickup-receiving` hiển thị đúng trạng thái trống ở 390 và 1280 px, không tràn ngang, không có thao tác chọn nhân viên hoặc nhập mã quét. GET sites trả 200 no-store và danh sách trống. Đăng xuất trả 204. Không có lệnh ghi nghiệp vụ, không cấp quyền trạm, cụm đã dừng. SHA-256 log `350973f1e9396a53a3fc802c6eaa3742598293cec8a41d2d72117cf54bfcdf19`.
- SHA-256 cục bộ của Web entry `82c5e7023e9371b340ee9c51e2e05f5945c8ce684217cae53528b809e41068d9`, JAR `ea37fd40c02dc849e65ab998b6813952c341cb0b7a30a98df41b4c15457d0d03`, helper `31d8118dfdde2a45acba5aa1af3aa58149fe23c04e2d56535c361e986e7294ae`. Chưa phát hành PREPARED cho thiết bị hoặc APK. Còn nối trình duyệt có phạm vi trạm và thiết bị thật qua callback cho từng lô Personal và Business.

**17/12 · Ghép các bước Web với lô Pickup hai kiện · Hoàng · SOURCE/TEST.** Trên nền `54fce0bb`, [pickupOperations](../../../app/frontend/web/runtime-tests/support/pickup-operations.ts) nhận trang Operations đã xác thực, kế hoạch cùng lô và hạn gốc. Gọi `assign()` khi đang ở `/ops/pickup-requests`. Sau khi Courier thu đủ trên thiết bị, dùng `readPending()` để đối chiếu trạm, yêu cầu, phân công, Courier, vận đơn và tập kiện. Chỉ sau bước kiểm bàn giao trên thiết bị, gọi `receiveAtStation(staffAction)` để nhân viên quét và xác nhận, rồi đọc lại biên nhận tại trạm. Khi kết quả không rõ, dừng và tra khóa gốc. Không tự phát lại lệnh.

- Đã tái hiện bộ chuyển tiếp HTTPS cho qua sai Courier ở đúng URL. Đã kiểm tra nội dung trước khi chuyển tiếp, gồm phiên bản yêu cầu và trạm, phân công, lần lấy, vận đơn, kiện và mã quét theo bước. Đạt 43/43 ca Java. JAR vẫn xác minh quyền, khóa và toàn bộ tập mã quét.
- Edge đạt 14/14 ca giao diện với HTTP mô phỏng, gồm trạng thái chờ xác thực tiếng Việt, hạn hết trước khi ghi, hai lần quét, một lần xác nhận và tra lại biên nhận. TypeScript, ESLint và bản dựng Web đạt. Web entry SHA-256 `caa987b62a092614d8f96f8e0f6b67f224119054e8124e29fab1c12450c52838`, helper `5018a25a1eddd9616c818a5f1d95cd6154bbd709b971f708fbd265ce60333d6b`. Giữ JAR trước. Phải nối các bước Web với thiết bị và phiên đúng quyền, kiểm tra lại hash khi chạy. Chưa cấp PREPARED hay nghiệm thu Android.

**17/12 · OPS-10 · Phân công từ Web qua HTTPS trên PostgreSQL 18 TEST cô lập.** Trên nền `0db62612`, đăng nhập và danh sách trạm trả 200 nhưng đọc yêu cầu lấy hàng trả 503, kể cả khi tìm theo đúng mã. Helper TEST thiếu cấu hình đọc vùng phục vụ của `OperationsCoverageConfiguration`.

- Dùng cấu hình Network M0-v1 và Station Inventory trong helper TEST. Giữ kiểm tra môi trường, HTTPS và quyền hiện có. Web Ops từ chối POST tạo trạm và vùng phục vụ trước khi chuyển tiếp. Đạt 43/43 ca Java. Helper SHA-256 mới `f315a367247c1fb4e0f8989c2d1302616d8925f0a8afda8083c8a6d2874b572c`. Giữ nguyên JAR và Web của lượt trước, kiểm tra lại binding trước khi chuẩn bị thiết bị.
- Dùng fixture Booking tạo một yêu cầu Personal và một Business qua nghiệp vụ trên V90. Trên Edge, đăng nhập Ops, tìm đúng yêu cầu tại trạm, chọn Courier, xác nhận rồi đăng xuất cho từng lô. Đọc yêu cầu và Courier, POST phân công đều trả 200 với `no-store`. PostgreSQL khớp yêu cầu, trạm, vận đơn, điều phối viên, Courier, phiên bản 1, khóa thao tác và đúng hai kiện mỗi lô. Mỗi lượt có một lệnh nghiệp vụ, chưa có lần lấy hàng. Thu hồi đủ sáu quyền thử nghiệm tại trạm, dừng cụm riêng. SHA-256 log `a64d1524d581a926446f633461566e8ca30f4dff02d93e936f37688b2a6689f6`.

**17/12 · OPS-10 · Nhận đủ tại trạm và đối chiếu hai phía.** [Kết quả trên `70379c72`](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7781270363) dùng hai Booking mới, một Personal và một Business trên cùng PostgreSQL 18 TEST V90. Bộ thử riêng dùng cấu hình cấp và thu hồi L010 và L011 đã kiểm cho Station. `PickupWorkforceFixture` mặc định chỉ nhận L010.

- Edge phân công từng lô. Bộ thử gọi API Courier HTTPS của JAR để quét hai mã thử, tra từng khóa và xác nhận lấy hàng. Trước khi xác nhận, cả hai kiện chưa có bản ghi custody. Sau khi xác nhận, cả hai thuộc Courier v1.
- Edge mở đúng lô chờ nhận, kiểm trùng dữ liệu với GET PENDING, quét đủ hai kiện, xác nhận rồi tra lại biên nhận. GET RECEIVED của Courier khớp biên nhận và thời gian trên Web. Cả hai kiện mỗi lô về đúng Station v2. Đã thu hồi tám quyền TEST và dừng cụm riêng. SHA-256 log `c6ba408a99ef1341e64ab5feae6ac23b3a05a7dd62878ffae0b9d8ea1527a3c0`. Chưa nghiệm thu nhãn Booking qua camera hoặc thao tác trực tiếp của Courier.

**17/12 · CUR-05 và OPS-10 · Tích hợp Mobile của Triết.** Ghép riêng [bản sửa hàng đợi SCAN](https://github.com/phamquoainam/logistics-capstone-project/commit/0726fb77ec3f6dafeee84b7546d419175dc16a72) để phản hồi đến muộn không ghi đè biên nhận đã đối soát. [Driver Android](../../../scripts/runtime/pickup_android.py) và [controller](../../../scripts/runtime/pickup_device.py) tại [aef5a27c](https://github.com/phamquoainam/logistics-capstone-project/commit/aef5a27c266666ef8bb2291b3276f70c7ca41356) kiểm tra APK trước lần truy cập UI đầu tiên. Đạt 40/40 ca Python và 9/9 ca ghép Journey trên ADB mô phỏng. Chỉ dùng ảnh chụp trạng thái UI trong bộ nhớ. Runner phải kiểm tra READY, đúng actor, lô, thiết bị, APK, nguồn, helper, JAR, TLS và hạn gốc. Cần build và ràng buộc APK theo bản Mobile mới. Courier tự quyết định quyền camera và xác nhận lấy hàng.

Còn nghiệm thu HTTPS, Web và Mobile trên cùng lô, Inventory sau Pickup, Tracking và thông báo phía khách, migration chính thức và kiểm tra sau tích hợp. Không suy ra đủ điều kiện giao hàng từ trạng thái nhận tại trạm đầu.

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
| OPS-10-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo pickup và Courier hoàn thành CUR-05; Station đúng mở Inbound, scan đủ, confirm; Inventory xuất hiện hàng thật. | Receipt đúng và holder Station, pickup thất bại không nhập kho; event tracking hợp lệ. |
| OPS-10-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Đúng Station, exact set và proof; lỗi không cập nhật holder hoặc inventory; Không tạo lại chức năng Pickup của app |
| OPS-10-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Receipt đúng và holder Station, pickup thất bại không nhập kho; event tracking hợp lệ. |
| OPS-10-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Receipt đúng và holder Station, pickup thất bại không nhập kho; event tracking hợp lệ; không tạo thêm side effect khi chỉ đọc. |
| OPS-10-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Pickup failed | Không xác nhận nhận hàng |
| OPS-10-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sai site | Từ chối |
| OPS-10-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thiếu kiện | Xử lý theo exact-set/policy, không giả đủ |
| OPS-10-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Duplicate receive | Không holder/receipt thứ hai |

**Toàn bộ negative coverage gốc cần bảo toàn:** Pickup failed, sai site, thiếu kiện, duplicate receive; không tạo holder Station sai.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Pickup chưa có proof không được nhận.
- [ ] Wrong Station/thiếu kiện xử lý đúng policy.
- [ ] Pickup → Station → Inventory E2E PASS.
- [ ] Receipt đúng và holder Station, pickup thất bại không nhập kho; event tracking hợp lệ.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-10).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tự xác nhận Pickup thay Courier.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
