# [CUS-03] Personal và Business Booking, Shipment/Parcel

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUS-03` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cus-03) (nguồn duy nhất) |
| Branch đề xuất | `feature/cus-03` |
| Portal / menu | Customer / Create Shipment, My Shipments; Merchant / Shipments |
| Dependency tham chiếu (xem increment bên dưới) | [CUS-01](../03-nam/CUS-01.md), [MER-02.a](../03-nam/MER-02.md), [PRC-02.a](../03-nam/PRC-02.md), [FIN-01.a](../03-nam/FIN-01.md) |
| Đầu ra được dùng bởi | [FIN-02](../03-nam/FIN-02.md), [FIN-06](../03-nam/FIN-06.md), [OPS-03](../02-hoang/OPS-03.md), [CUS-04](../03-nam/CUS-04.md), [CUS-05](../03-nam/CUS-05.md), [CUS-06](../03-nam/CUS-06.md), [CUS-07](../03-nam/CUS-07.md), [MER-04](../03-nam/MER-04.md), [SUP-01](../03-nam/SUP-01.md), [INT-01](../03-nam/INT-01.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §14, §19–20 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện personal và business booking, shipment/parcel trong phạm vi Customer / Create Shipment, My Shipments; Merchant / Shipments. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUS-01](../03-nam/CUS-01.md), [MER-02](../03-nam/MER-02.md), [PRC-02](../03-nam/PRC-02.md), [FIN-01](../03-nam/FIN-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Retail Sender, Merchant Operator/Owner.

**Không thuộc phạm vi / tránh dư thừa:** Không thêm lựa chọn dịch vụ chưa hỗ trợ; không tự đánh dấu paid hoặc accepted. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

CUS-03.a — Personal Booking sau CUS-01, PRC-02 và FIN-01.a; CUS-03.b — Business Booking sau MER-02/grant/tariff. CUS-03 không chờ FIN-01.b. Kiểm từng context độc lập; parent DONE sau cả hai.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S1-01](../TASK-MAPPING.md#a-s1-01), [A-S1-03](../TASK-MAPPING.md#a-s1-03), [A-S1-04](../TASK-MAPPING.md#a-s1-04), [A-S2-01](../TASK-MAPPING.md#a-s2-01), [A-S3-02](../TASK-MAPPING.md#a-s3-02), [A-S8-01](../TASK-MAPPING.md#a-s8-01), [A-S8-02](../TASK-MAPPING.md#a-s8-02), [B-S1-05](../TASK-MAPPING.md#b-s1-05), [B-S1-07](../TASK-MAPPING.md#b-s1-07)

## 3. Business workflow & rules

1. Khai báo sender/recipient, parcel, service và Drop-off.
2. Xác nhận quote hợp lệ và ownerType PERSONAL/BUSINESS, organizationId riêng cho BUSINESS.
3. Atomic booking tạo exact Parcel set và obligation qua Finance contract.
4. Idempotency, snapshot, scoped list/detail.
5. COD chỉ bật khi FIN-02 đủ điều kiện.

**Ràng buộc hành vi:** Confirm chỉ quote hợp lệ và đủ quyền; khi quote hết hạn yêu cầu báo giá lại; chống submit trùng.

**Data invariants:** Shipment, Parcel, booking snapshot, owner type/ref, quote ref, fee obligation; FK, unique booking/idempotency, exact parcel count, decimal money; rollback nếu obligation fail.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Customer / Create Shipment, My Shipments; Merchant / Shipments. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUS-03 — Tạo đơn gửi hàng](../wireframes/CUS-03.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Create Shipment theo bước Sender/Recipient, Parcel, Service/Drop-off, Quote review, Confirm; danh sách kiện thêm/bỏ, validation cân đo, breakdown phí, expiry, duplicate submit guard; My Shipments filter và detail hiển thị owner, nhãn và trạng thái.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Tạo đơn gửi hàng | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | My Shipments: list/filter; detail: mã, parcel, snapshot, label, nghĩa vụ |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Confirm chỉ quote hợp lệ và đủ quyền; khi quote hết hạn yêu cầu báo giá lại; chống submit trùng |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Người gửi / người nhận | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Danh sách kiện | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Dịch vụ và Station | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Báo giá / breakdown / hạn | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận tạo đơn | CTA chính | Confirm chỉ quote hợp lệ và đủ quyền; khi quote hết hạn yêu cầu báo giá lại; chống submit trùng |
| Quay lại chỉnh sửa | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không thêm lựa chọn dịch vụ chưa hỗ trợ; không tự đánh dấu paid hoặc accepted. Mọi biến thể phải giữ được thao tác chính và điều kiện: Confirm chỉ quote hợp lệ và đủ quyền; khi quote hết hạn yêu cầu báo giá lại; chống submit trùng. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

#### Bố cục bước xác nhận

![Booking review](../wireframes/CUS-03-review.svg)

| Bước | Input / control | Điều kiện qua bước |
|---|---|---|
| 1. Người gửi / người nhận | Họ tên, liên hệ, địa chỉ theo contract; address selector nếu đã có | Validate từng field; không dùng dữ liệu người khác |
| 2. Kiện | Repeatable parcel group, trọng lượng/kích thước, loại hàng theo policy | Số kiện và giới hạn theo spec; không tạo parcel DB khi mới nhập |
| 3. Dịch vụ / Drop-off | Service, station, quote breakdown, TTL | Coverage và giá từ server; quote hết hạn tính lại |
| 4. Xác nhận | Summary read-only, phương thức/nghĩa vụ, chỉnh sửa, Confirm | Đúng quote snapshot và owner context; pending chống duplicate |
| Thành công | Shipment ID, Parcel IDs, trạng thái thực, đường dẫn nhãn/chi tiết | Chưa nhận hàng không hiện AT_STATION; UNPAID không hiện Paid |

**API logic:** quote reference/version + exact parcel inputs + owner context → create booking command; server resolve grant/coverage/price/obligation, trả identity/state/parcel refs; read/list scoped; duplicate command phải xử lý theo idempotency. Kiểm Personal và Merchant riêng, dùng tariff test có giá expected độc lập.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST booking từ quote ID/version và expected parcel input; GET scoped list/detail; kiểm quote expiry, eligibility, organization grant, site, service, amount do server xác định; atomic shipment/parcel/obligation qua FIN-01, idempotency; non-COD P0.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Confirm chỉ quote hợp lệ và đủ quyền; khi quote hết hạn yêu cầu báo giá lại; chống submit trùng |
| Transaction / retry | Shipment, Parcel, booking snapshot, owner type/ref, quote ref, fee obligation; FK, unique booking/idempotency, exact parcel count, decimal money; rollback nếu obligation fail. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Shipment, Parcel, booking snapshot, owner type/ref, quote ref, fee obligation; FK, unique booking/idempotency, exact parcel count, decimal money; rollback nếu obligation fail.

**Tiêu chí read-back riêng:** Một shipment/2 parcel đúng owner, snapshot và obligation nhất quán, trạng thái chờ handover, chưa có custody Station.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Orders booking
- parcel model
- finance port
- customer web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/006-order-shipment-parcel-contract/spec.md) · [spec.md](../../../specs/007-shipment-booking-sender-payments/spec.md); reuse: [PilotShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PilotShippingHttp.java) · [BusinessShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessShippingHttp.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [PilotShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PilotShippingHttp.java) · [BusinessShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessShippingHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Reuse Quote/Booking Personal+Business 2 Parcels, immutable UNPAID và privacy đã PASS; full task vẫn cần đối chiếu DoD.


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
| CUS-03-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Personal và Merchant có grant: tạo 2 kiện mỗi đơn, xem quote, confirm, mở My Shipments và detail sau reload; đối chiếu phí FIN-01. | Một shipment/2 parcel đúng owner, snapshot và obligation nhất quán, trạng thái chờ handover, chưa có custody Station. |
| CUS-03-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Confirm chỉ quote hợp lệ và đủ quyền; khi quote hết hạn yêu cầu báo giá lại; chống submit trùng; Không thêm lựa chọn dịch vụ chưa hỗ trợ; không tự đánh dấu paid hoặc accepted |
| CUS-03-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Một shipment/2 parcel đúng owner, snapshot và obligation nhất quán, trạng thái chờ handover, chưa có custody Station. |
| CUS-03-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Một shipment/2 parcel đúng owner, snapshot và obligation nhất quán, trạng thái chờ handover, chưa có custody Station; không tạo thêm side effect khi chỉ đọc. |
| CUS-03-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Quote hết hạn | Yêu cầu báo giá lại; không tạo booking |
| CUS-03-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Sửa amount client | Backend không dùng giá giả; giữ snapshot đúng |
| CUS-03-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Business ACTIVE nhưng thiếu grant/tariff | Từ chối booking |
| CUS-03-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Submit lại cùng request | Một booking, exact parcels, nghĩa vụ không trùng |
| CUS-03-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Truy cập shipment của owner khác | Không lộ chi tiết |
| CUS-03-N06 | Dữ liệu test riêng; đúng hoặc sai role theo case | Lỗi khi ghi obligation | Rollback/consistency theo contract; không success giả |

**Toàn bộ negative coverage gốc cần bảo toàn:** Quote hết hạn, sai org, thiếu tariff, double submit, lỗi tạo obligation; không tạo đơn một phần.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Personal/Business tạo đúng owner và giá.
- [x] Retry không sinh đơn trùng.
- [x] Wrong org/expired quote bị chặn.
- [x] Obligation khớp snapshot.
- [x] Một shipment/2 parcel đúng owner, snapshot và obligation nhất quán, trạng thái chờ handover, chưa có custody Station.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cus-03).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.


Actual M1 acceptance03/12: existing product source `374c0c66f22094f646958e6027481da340780fd9` (tested8f tree-identical, all required CI PASS) now has genuine Personal and Business same-cohort UI/API/PG proof. Approved Business operator decision `NAM-M1-LOCAL-BUSINESS-FINANCE-20261203`, exact7 OWNER grants/one standard contract, manual two-Parcel Draft/Quote/Booking/replay/PDF/Code128/Station physical acceptance/receipt/custody/AT_STATION/reload/privacy PASS; UNPAID preserved. Booking initially had no custody; later authorized intake is retained as a separate genuine lifecycle event. Named expiry/revocation/race/rollback PG cases reused on identical product source. [Evidence and preserved partial-helper history](https://github.com/phamquoainam/logistics-capstone-project/pull/76#issuecomment-7353407914). Only metadata publication/CI remains pending on this task branch; no full Spec/Finance/M1 acceptance is inferred.

## 12. Common gotchas

> [!TIP]
> Tái sử dụng S1; không đồng nhất Order/Shipment/Parcel hoặc tự ghi Station acceptance.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)


CUS-03.a verification02/12: actual developa448dd9 (PR75 tested3a4 tree identical), owned Compose nam-m0-cus01 HTTPS15443/SMTP18025, source reused. Actual Personal `/personal/create` UI two700g/1100g Parcels at10cm → Quote59000 → Booking; canonical API accountId and PG ownerTypePERSONAL/one receipt/UNPAID/two exact Parcels/zero custody, original-key replay, reload/Fee Summary and wrong-owner404 PASS. Existing exact-source required PG expiry/race/mandatory Finance rollback cases were digest-verified, not rerun needlessly. Initial runner expected the wrong personal DTO field; continued only the missing checks on the already committed Booking. Status/evidence and remaining parent/Business/Station scope only at [M1 checkpoint](../README.md#m1-nam-20261202); metadata SYNC_PENDING, not full parent acceptance.
