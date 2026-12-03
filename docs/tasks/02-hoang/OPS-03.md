# [OPS-03] Station Intake cho Personal và Business Drop-off

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-03` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-03) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-03` |
| Portal / menu | Operations / Station Intake, Receipt |
| Dependency tham chiếu (xem increment bên dưới) | [CUS-03](../03-nam/CUS-03.md), [CUS-04.a](../03-nam/CUS-04.md), [OPS-02.a](../02-hoang/OPS-02.md) |
| Đầu ra được dùng bởi | [OPS-04](../02-hoang/OPS-04.md), [OPS-12](../02-hoang/OPS-12.md), [CUS-05](../03-nam/CUS-05.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §20, §24, §42 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện station intake cho personal và business drop-off trong phạm vi Operations / Station Intake, Receipt. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUS-03](../03-nam/CUS-03.md), [CUS-04](../03-nam/CUS-04.md), [OPS-02](../02-hoang/OPS-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Retail Sender, Merchant Operator, Station Clerk.

**Không thuộc phạm vi / tránh dư thừa:** Không có KPI dashboard riêng; không tiếp nhận thiếu set. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Station receipt/custody là đầu ra; Customer tracking read-back tại CUS-05.b, M1; không chờ toàn bộ CUS-05.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S1-04](../TASK-MAPPING.md#a-s1-04), [A-S1-06](../TASK-MAPPING.md#a-s1-06), [A-S8-01](../TASK-MAPPING.md#a-s8-01), [B-S1-01](../TASK-MAPPING.md#b-s1-01), [B-S1-02](../TASK-MAPPING.md#b-s1-02), [B-S1-03](../TASK-MAPPING.md#b-s1-03), [B-S1-04](../TASK-MAPPING.md#b-s1-04), [B-S1-07](../TASK-MAPPING.md#b-s1-07), [B-S8-01](../TASK-MAPPING.md#b-s8-01)

## 3. Business workflow & rules

1. Tra cứu Booking từ Orders port, kiểm tra owner/site và nghĩa vụ tài chính.
2. Scan exact Parcel set.
3. Atomic ACCEPT tạo custody, tracking event và receipt.
4. Hiển thị loading, denied, missing và duplicate.

**Ràng buộc hành vi:** Accept khi đủ đúng kiện và quyền; scan sai/trùng hiện lý do; rollback không tạo receipt dở.

**Data invariants:** Intake receipt/items, shipment/parcel refs, custody, event/audit; unique accepted transaction, FK, exact-set invariant, transaction rollback.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Station Intake, Receipt. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-03 — Station Intake](../wireframes/OPS-03.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Intake search theo mã shipment/barcode, thông tin service/site, expected set và scanned count; bảng scan có thiếu/sai/trùng; nút Accept chỉ khi đủ điều kiện, receipt detail/in biên nhận.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Station Intake | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Receipt detail/in; Customer: trạng thái sau acceptance |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Accept khi đủ đúng kiện và quyền; scan sai/trùng hiện lý do; rollback không tạo receipt dở |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Mã Shipment / barcode | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Thông tin dịch vụ và Station | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Expected set / đã quét | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Danh sách lỗi scan | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận tiếp nhận | CTA chính | Accept khi đủ đúng kiện và quyền; scan sai/trùng hiện lý do; rollback không tạo receipt dở |
| Xem biên nhận | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không có KPI dashboard riêng; không tiếp nhận thiếu set. Mọi biến thể phải giữ được thao tác chính và điều kiện: Accept khi đủ đúng kiện và quyền; scan sai/trùng hiện lý do; rollback không tạo receipt dở. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

#### Control tiếp nhận

| Control | Quy tắc |
|---|---|
| Tra cứu mã | Exact identifier; không trả thông tin ngoài scope |
| Scan list | Expected và scanned set; không đếm trùng; ghi mã không khớp tại dòng |
| Accept | Disable khi chưa đủ set hoặc pending; backend phải kiểm lại độc lập |
| Receipt | Read-only, mã thật, thời gian, actor, exact parcel set; in nếu có |

Runtime: thực hiện riêng Personal và Business, mỗi đơn 2 kiện; thử 1/2 trước, quét sai rồi đủ set, confirm, reload receipt và Customer tracking ở CUS-05.b. Kiểm exact-set atomic transaction và PG records theo spec.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET booking eligibility từ Orders/Finance, POST scan/accept exact set; kiểm site, owner, trạng thái và nghĩa vụ; transaction tạo receipt/custody/tracking; idempotency chống accept lặp.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Accept khi đủ đúng kiện và quyền; scan sai/trùng hiện lý do; rollback không tạo receipt dở |
| Transaction / retry | Intake receipt/items, shipment/parcel refs, custody, event/audit; unique accepted transaction, FK, exact-set invariant, transaction rollback. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Intake receipt/items, shipment/parcel refs, custody, event/audit; unique accepted transaction, FK, exact-set invariant, transaction rollback.

**Tiêu chí read-back riêng:** Receipt và holder Station đúng cho 2 kiện, event theo contract; nghĩa vụ phí không tự PAID, timeline có mốc tiếp nhận.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Station intake
- cargo reader
- receipt
- ops web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/011-station-intake-walkin-custody/spec.md); reuse: [OperationalStationHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/OperationalStationHttp.java) · [OperationsApp.tsx](../../../app/frontend/web/src/customer/OperationsApp.tsx) · [JdbcStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [OperationalStationHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/OperationalStationHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** S1 Personal/Business uses the existing closed v2 carrier DTO and same exact-set engine. `/ops/station` controls now explicitly keep the selected unfinished Shipment, reject another Shipment's barcode without a scan POST, explain an already-scanned parcel without another POST, and support AP-SIM lookup using existing GET shipment authority. AP-SIM is converted only to the canonical identifier; server reads still authorize the exact site/Shipment. Choosing another Shipment clears actor-memory view/proof and navigation hints, and is disabled while pending/unknown. No API, permission, migration, custody or financial mutation contract is added. [Current scoped evidence](../README.md#m1-hoang-ops03-controls-20261202); genuine Business entitlement/Booking/intake and full DoD remain pending.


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
| OPS-03-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo Personal và Business Drop-off mỗi đơn 2 kiện, in nhãn; Station mở intake, scan đủ, Accept; Customer reload tracking. | Receipt và holder Station đúng cho 2 kiện, event theo contract; nghĩa vụ phí không tự PAID, timeline có mốc tiếp nhận. |
| OPS-03-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Accept khi đủ đúng kiện và quyền; scan sai/trùng hiện lý do; rollback không tạo receipt dở; Không có KPI dashboard riêng; không tiếp nhận thiếu set |
| OPS-03-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Receipt và holder Station đúng cho 2 kiện, event theo contract; nghĩa vụ phí không tự PAID, timeline có mốc tiếp nhận. |
| OPS-03-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Receipt và holder Station đúng cho 2 kiện, event theo contract; nghĩa vụ phí không tự PAID, timeline có mốc tiếp nhận; không tạo thêm side effect khi chỉ đọc. |
| OPS-03-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Quét một trong hai kiện | Không nhận thiếu exact set |
| OPS-03-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Quét kiện sai shipment | Từ chối, không cập nhật custody |
| OPS-03-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Quét cùng barcode hai lần | Không tăng số kiện hợp lệ |
| OPS-03-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Nhân viên sai Station | Từ chối backend |
| OPS-03-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Xác nhận lại cùng request | Receipt/event không trùng |
| OPS-03-N06 | Dữ liệu test riêng; đúng hoặc sai role theo case | Giả lập lỗi transaction bằng integration test | Không nhận một phần |

**Toàn bộ negative coverage gốc cần bảo toàn:** Thiếu 1/2, mã sai, site khác, replay, failure giữa transaction; không tiếp nhận một phần trái policy.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Cả Personal/Business được nhận đúng scope.
- [x] Thiếu/sai kiện không accept.
- [x] Duplicate/replay không sinh receipt/event trùng.
- [x] Receipt và holder Station đúng cho 2 kiện, event theo contract; nghĩa vụ phí không tự PAID, timeline có mốc tiếp nhận.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-03).

## 11. Evidence — một record trong PR

Record hiện hành: [Personal/Business Station intake và own-history closure03/12](../README.md#m1-hoang-business-intake-20261203), kế thừa source/CI/normal merge/owned postmerge374 và genuine Nam Business continuation trên cùng source. Không suy thành full M1 hoặc các transition Custody ở milestone sau.

## 12. Common gotchas

> [!TIP]
> Tận dụng S1 evidence/source nếu hợp lệ; không reopen engine nếu không có gap.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
