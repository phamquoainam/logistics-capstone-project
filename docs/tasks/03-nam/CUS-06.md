# [CUS-06] Pickup Request và Merchant Warehouse Preparation

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUS-06` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cus-06) (nguồn duy nhất) |
| Branch đề xuất | `feature/cus-06` |
| Portal / menu | Customer / Pickup Requests; Merchant / Packing & Handover |
| Dependency tham chiếu (xem increment bên dưới) | [CUS-03](../03-nam/CUS-03.md), [CUS-04.a](../03-nam/CUS-04.md) |
| Đầu ra được dùng bởi | [DSP-02](../01-triet/DSP-02.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §21–22 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện pickup request và merchant warehouse preparation trong phạm vi Customer / Pickup Requests; Merchant / Packing & Handover. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUS-03](../03-nam/CUS-03.md), [CUS-04](../03-nam/CUS-04.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Retail Sender, Merchant Warehouse/Operator, Dispatcher.

**Không thuộc phạm vi / tránh dư thừa:** Không báo đã lấy hàng khi chỉ đặt lịch. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Pickup request và ready set là đầu ra; Dispatcher Pool kiểm tích hợp tại M5, không chờ DSP-02 full DONE.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S5-01](../TASK-MAPPING.md#a-s5-01), [A-S5-02](../TASK-MAPPING.md#a-s5-02), [A-S5-03](../TASK-MAPPING.md#a-s5-03), [A-S5-04](../TASK-MAPPING.md#a-s5-04), [A-S8-02](../TASK-MAPPING.md#a-s8-02), [C-S5-01](../TASK-MAPPING.md#c-s5-01), [C-S5-07](../TASK-MAPPING.md#c-s5-07), [C-S8-02](../TASK-MAPPING.md#c-s8-02)

## 3. Business workflow & rules

1. Cho chọn pickup, địa chỉ và time window.
2. Tạo request idempotent, cancel/reschedule nếu policy cho phép.
3. Chuẩn bị exact Parcel list, in nhãn và handover từ phía Merchant.
4. Cung cấp reader cho DSP-02.

**Ràng buộc hành vi:** Chỉ submit exact set và slot hợp lệ; hủy theo state; không tạo duplicate request.

**Data invariants:** PickupRequest, request items, pickup point/time window, packing evidence, version/status; unique active request theo policy, FK booking/parcel.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Customer / Pickup Requests; Merchant / Packing & Handover. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUS-06 — Yêu cầu lấy hàng](../wireframes/CUS-06.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Pickup Request form có địa chỉ, time window, service, exact parcel list, confirm/cancel/reschedule theo policy; Merchant packing workspace có check/scan, label, handover list; status chờ Courier rõ.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Yêu cầu lấy hàng | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Merchant packing: scan/label/ready set; request detail chờ Courier |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ submit exact set và slot hợp lệ; hủy theo state; không tạo duplicate request |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Địa chỉ lấy | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Khung giờ | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Danh sách kiện | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Dịch vụ và xác nhận | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Gửi yêu cầu | CTA chính | Chỉ submit exact set và slot hợp lệ; hủy theo state; không tạo duplicate request |
| Hủy / đổi lịch | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không báo đã lấy hàng khi chỉ đặt lịch. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ submit exact set và slot hợp lệ; hủy theo state; không tạo duplicate request. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST pickup request từ booking và coverage/time rules; GET scoped requests, PATCH cancel/reschedule với version; POST packing record; cung cấp eligibility reader DSP-02; packing không chuyển carrier custody.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ submit exact set và slot hợp lệ; hủy theo state; không tạo duplicate request |
| Transaction / retry | PickupRequest, request items, pickup point/time window, packing evidence, version/status; unique active request theo policy, FK booking/parcel. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

PickupRequest, request items, pickup point/time window, packing evidence, version/status; unique active request theo policy, FK booking/parcel.

**Tiêu chí read-back riêng:** Request/packing exact set đúng, canceled không eligible, custody chưa đổi.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Pickup request
- packing list
- warehouse web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/010-pickup-dispatch-execution/spec.md) · [spec.md](../../../specs/008-parcel-label-merchant-fulfillment/spec.md); reuse: [BusinessPreparationHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessPreparationHttp.java) · [BusinessPreparations.tsx](../../../app/frontend/web/src/customer/BusinessPreparations.tsx). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [BusinessPreparationHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessPreparationHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có Business preparation; chưa có genuine Personal/Business Pickup Request → Courier → Station hoàn chỉnh.


### Hợp đồng đọc cho M5.1

Nam phụ trách [PickupRequestReads](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PickupRequestReads.java)
theo [chính sách Pickup](https://github.com/phamquoainam/logistics-capstone-project/pull/193).
Đây là port Java nội bộ. Chưa đăng ký provider hay HTTP. Giao diện hiện tại
`PilotShipping` và `BusinessQuotation` vẫn dùng tuyến Drop-off. Không suy ra
Pickup từ địa chỉ đã lưu, Facility hay `dropOffCode`.

- Nhãn Personal và Business dùng `pickupSelection` trong snapshot Booking.
  Chỉ hiện phương thức lấy hàng, giữ Code128 của từng kiện và không in
  mã trạm, giờ hẹn hoặc mã slot. Thiếu cả lựa chọn Pickup và điểm Drop-off
  hoặc có đồng thời cả hai thì từ chối tạo nhãn.
- `Booking` dùng ID và phiên bản bản nháp khi xác nhận, quoteId và shipmentId.
  Với Personal lấy draft_id, draft_version và shipment_id từ biên nhận V20.
  Với Business lấy preparation_id, expected_version và target_id từ V26.
  Kiểm cả chủ thể trong Orders trước khi đối chiếu tập kiện của vận đơn.
- `currentForAssignment` dành cho DSP-02, `currentForCollection` cho CUR-05,
  `currentForReceiving` cho OPS-10. Chỉ trả `Current` khi biên nhận khớp và
  đủ đúng tập kiện. Phiên bản yêu cầu tham chiếu điểm lấy tại Orders. Không
  đưa địa chỉ, khóa thao tác hoặc dữ liệu giá vào các phép đối chiếu này.
- Khóa cùng yêu cầu với hủy, đổi lịch và phân công. Kiểm quyền theo thao tác,
  trạm và phiên bản trong cùng giao dịch đến commit. Từ chối trước khi tiết lộ
  trạng thái nếu sai quyền. `Cancelled` và `Unavailable` đều chặn xử lý.
  Thiếu phân công hoặc proof không chứng minh kiện đang sẵn sàng.
- Khi hủy hoặc đổi lịch, [Workflow](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PickupRequestChanges.java)
  đọc [lịch sử Dispatch](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/PickupAssignmentHistory.java)
  theo yêu cầu đã khóa. Chỉ chấp nhận `NEVER_ASSIGNED` cho đúng snapshot đang xử lý.
  Mốc gốc được tạo một lần ở Booking v1, giữ xuyên các lần đổi lịch. Một lần phân
  công dù đã thu hồi vẫn chặn thay đổi. Hủy lấy số phiên bản kế tiếp, đổi lịch
  giữ nguyên yêu cầu, Booking và toàn bộ kiện, cập nhật slot, Coverage và phiên
  bản của đúng trạm. Từ chối khi hết miền phiên bản. Kết quả chỉ để Orders
  chuẩn bị ghi, chưa phải biên nhận. [V88](../../../app/backend/src/main/resources/db/migration/V88__pickup_slot_and_request_revisions.sql)
  đã có khóa liên kết và [bộ đọc](../../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcPickupRequestReads.java)
  trong SOURCE/TEST. Dùng PickupRequestLock CHANGE ngay từ đầu cho thao tác ghi.
  Access phải do Workflow cấp và kiểm tới commit. Provider chưa kích hoạt.
- Với Booking Pickup mới, sau khi đã xử lý replay, khóa độc quyền request
  trước các khóa theo kiện. `FreshDeliveryBaselineWorkflow.recordFreshPickup`
  kiểm khóa CHANGE khi gọi [Orders](../../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcFreshPickupBookings.java).
  Writer chỉ nhận biên nhận mới trong giao dịch gốc, đối chiếu Quote và toàn bộ
  kiện trước khi ghi V69. `FreshDeliveryBaselineWorkflow.initializeFreshPickup`
  chỉ nhận request v1 đã đối chiếu receipt, đủ kiện và đúng quyết định Quote.
  Trong callback `TerminalDeliveryFacts.BookingView`, kiểm tra shipment, khóa
  thao tác và tập kiện. Khởi tạo nguồn giao chặng cuối và lịch sử Pickup của
  Dispatch trong cùng giao dịch. Thiếu callback, thay resource hay mất quyền
  phải làm hỏng giao dịch. Chỉ dùng `FreshBooking` của Dispatch trong callback.
  Nguồn sở hữu giữ các kiểm tra riêng tới commit.
- [PickupBookingWorkflow](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PickupBookingWorkflow.java)
  ghép báo giá với Booking Personal và Business trong giao dịch của người gửi.
  Khi đặt mới, kiểm lại lựa chọn, sức chứa và tuyến khi đã giữ khóa, ghi biên
  nhận và nghĩa vụ UNPAID, rồi khởi tạo request V88 cùng các nguồn V69/V71.
  Thiếu lịch sử phân công phải rollback toàn bộ. Khi phát lại, kiểm quyền
  và trả đúng biên nhận gốc kể cả khi khung giờ đã đầy.
  [Ca PostgreSQL](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/PickupBookingPostgresCases.java)
  dùng nguồn lịch sử Dispatch thay thế trong test. Đã thử ghép riêng V89 của DSP-02
  trên PG18. [Hai controller](../../../specs/010-pickup-dispatch-execution/design.md#pickup-sender-http)
  dùng quyền của phiên người gửi và lựa chọn từ Quote. Kiểm thử trực tiếp
  controller với phiên kiểm thử chỉ chứng minh SOURCE/TEST.
  [Lịch trên Customer Portal](../../../app/frontend/web/src/customer/PickupSchedule.tsx)
  dùng cùng bản nháp Personal hoặc Business. Đã kiểm Web bằng API fixture và
  kiểm riêng PG18 cho lịch thay phiên bản, hết chỗ và tranh suất cuối.
  [Đổi lịch và hủy](../../../specs/010-pickup-dispatch-execution/design.md#pickup-sender-change)
  dùng chung [ShipmentPickup](../../../app/frontend/web/src/customer/ShipmentPickup.tsx)
  cho hai loại người gửi. Đã ghép riêng Factory lịch sử V89 trên PG18,
  kiểm khóa, phiên bản, replay và giữ nguyên nghĩa vụ. Còn ghép đầy đủ
  với Dispatcher, quyền thật và HTTPS xuyên Web, Mobile và Station.
  Chưa kích hoạt trên target chung.
- Danh sách CUR-05 dùng `currentForCourierSummary(access, request, assignment, projection)`.
  Dispatch cấp `CourierDetailAccess` theo đúng Courier, trạm, phân công OPEN và phiên bản,
  kiểm lại trước và sau khi chiếu dữ liệu, giữ kiểm tra riêng tới commit.
  Dùng `Purpose.COURIER_DETAIL` và khóa đọc hiện có. Không đọc địa chỉ hoặc trả nguyên
  Snapshot. Dispatch lọc quyền trước phân trang và chỉ trả metadata của nhiệm vụ.
- Khi xác nhận nhận hàng, kiểm proof đã commit, đúng người giữ kiện và tập scan.
  Hạn slot áp dụng khi xét phân công. Kiện đã lấy vẫn cần được nhận về trạm.
  Đọc port không đổi custody và không tạo biên nhận.
- Trong callback đang hiệu lực, kiểm từng mã quét gốc bằng
  `View.requireCollectionScan` khi Courier lấy hàng hoặc
  `View.requireReceivingScan` khi Station nhận hàng. Truyền đúng resource
  và cặp kiện/vận đơn dự kiến. Dispatch đối chiếu quyền, nguồn, thời điểm,
  tập scan và chống trùng. Không tạo lại mã từ UUID thay cho thao tác quét.
- Khi đọc lại lượt quét đã lưu, Dispatch truyền SHA-256 của mã gốc UTF-8
  (64 ký tự hex thường) vào `View.requireRecordedCollectionScan` cho Courier
  hoặc `View.requireRecordedReceivingScan` cho trạm. Orders kiểm nhãn theo
  đúng cặp kiện/vận đơn trong callback tương ứng, không trả mã nhãn.
  Digest khớp chỉ xác nhận nhãn. Dispatch phải kiểm tra riêng nguồn lượt quét,
  người thực hiện, phân công, thời điểm và toàn bộ tập kiện trước khi xác nhận.
  Không dùng lượt quét của Courier thay lượt quét tại trạm.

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
| CUS-06-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo shipment pickup theo policy, chọn lịch, chuẩn bị 2 kiện/in nhãn, submit, mở Dispatcher Pool; hủy một request chưa assign. | Request/packing exact set đúng, canceled không eligible, custody chưa đổi. |
| CUS-06-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ submit exact set và slot hợp lệ; hủy theo state; không tạo duplicate request; Không báo đã lấy hàng khi chỉ đặt lịch |
| CUS-06-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Request/packing exact set đúng, canceled không eligible, custody chưa đổi. |
| CUS-06-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Request/packing exact set đúng, canceled không eligible, custody chưa đổi; không tạo thêm side effect khi chỉ đọc. |
| CUS-06-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Địa chỉ ngoài coverage | Không tạo request hợp lệ |
| CUS-06-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Window sai | Từ chối |
| CUS-06-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Request đã hủy | Không đưa vào pickup pool |
| CUS-06-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Packing scan | Không phát carrier acceptance |

**Toàn bộ negative coverage gốc cần bảo toàn:** Địa chỉ ngoài coverage, window sai, request hủy, retry; packing không tạo event carrier acceptance.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Coverage sai bị chặn.
- [ ] Request hủy không xuất hiện pool.
- [ ] Packing không tự xác nhận Carrier nhận kiện.
- [ ] Request/packing exact set đúng, canceled không eligible, custody chưa đổi.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cus-06).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tạo courier assignment hoặc custody event thay Courier.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
