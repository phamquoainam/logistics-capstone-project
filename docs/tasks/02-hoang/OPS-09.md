# [OPS-09] Destination Dispatch Eligibility và xuất kiện cho Courier

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-09` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-09) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-09` |
| Portal / menu | Operations / Destination Sorting, Dispatch Ready, Handover |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-08](../02-hoang/OPS-08.md) |
| Đầu ra được dùng bởi | [DSP-01](../01-triet/DSP-01.md), [CUR-03](../01-triet/CUR-03.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §26, §42 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện destination dispatch eligibility và xuất kiện cho courier trong phạm vi Operations / Destination Sorting, Dispatch Ready, Handover. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-08](../02-hoang/OPS-08.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Destination Station/Hub Staff, Dispatcher, Courier.

**Không thuộc phạm vi / tránh dư thừa:** Không có nút gán Courier trùng DSP-01; eligible không phải assigned. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

OPS-09.a — eligibility list/read contract từ OPS-08; DSP-01 cần .a. OPS-09.b — release/handover phối hợp CUR-03; parent DONE sau giao dịch thật. Không yêu cầu DSP-01/CUR-03 chờ .b.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S3-05](../TASK-MAPPING.md#b-s3-05), [B-S4-01](../TASK-MAPPING.md#b-s4-01), [B-S4-02](../TASK-MAPPING.md#b-s4-02), [B-S4-03](../TASK-MAPPING.md#b-s4-03), [B-S8-01](../TASK-MAPPING.md#b-s8-01), [C-S2-01](../TASK-MAPPING.md#c-s2-01), [C-S3-01](../TASK-MAPPING.md#c-s3-01), [C-S3-02](../TASK-MAPPING.md#c-s3-02), [C-S8-03](../TASK-MAPPING.md#c-s8-03)

## 3. Business workflow & rules

1. Xác định kiện đã nhận tại điểm đích và đúng route.
2. Cung cấp reader versioned cho DSP-01.
3. Cung cấp thao tác release/receipt khi CUR-03 xác nhận đúng assignment.

**Ràng buộc hành vi:** Tính eligibility từ receive/hold thật; chuyển custody chỉ qua handover.

**Data invariants:** Eligibility projection hoặc query, receipt/route refs, handoff receipt; index site/status; tránh duplicate custody engine; version kiểm stale.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Destination Sorting, Dispatch Ready, Handover. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-09 — Kiện đủ điều kiện phát](../wireframes/OPS-09.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Destination Sorting/Dispatch Ready list có parcel, route, holder, eligibility và reason; filter destination; Handover panel hiển thị assignment/expected set; không nhầm eligible với assigned/handed over.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Kiện đủ điều kiện phát | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Detail/handover: assignment thật và expected set; xuất kiện qua CUR-03 |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Tính eligibility từ receive/hold thật; chuyển custody chỉ qua handover |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Facility | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Tuyến | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Điều kiện | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Kiện | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Holder | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Tuyến | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Eligibility | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Lý do | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Xem bàn giao | CTA / row action | Tính eligibility từ receive/hold thật; chuyển custody chỉ qua handover |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không có nút gán Courier trùng DSP-01; eligible không phải assigned. Mọi biến thể phải giữ được thao tác chính và điều kiện: Tính eligibility từ receive/hold thật; chuyển custody chỉ qua handover. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET eligibility projection versioned; validate actual destination receipt, route, hold và custody; POST release qua OPS-02/CUR-03, kiểm assignment; không ghi holder tại GET/assign.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Tính eligibility từ receive/hold thật; chuyển custody chỉ qua handover |
| Transaction / retry | Eligibility projection hoặc query, receipt/route refs, handoff receipt; index site/status; tránh duplicate custody engine; version kiểm stale. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Eligibility projection hoặc query, receipt/route refs, handoff receipt; index site/status; tránh duplicate custody engine; version kiểm stale.

**Tiêu chí read-back riêng:** Eligible list khớp DB, holder giữ tại đích đến trước handoff, không tạo assignment/receipt trùng.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Eligibility reader
- outbound handoff
- custody

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/014-delivery-dispatch-and-route/spec.md); reuse: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Current binding continuation:** baseline `9d4ea34` trên `feature/ops-09` /
[Draft PR119](https://github.com/phamquoainam/logistics-capstone-project/pull/119)
normally retains Nam PR120/V69 và OPS08/current-leg93ee/V68. Own physical source:
[DestinationDeliveryFacts](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/DestinationDeliveryFacts.java)
→ [JdbcDestinationDeliveryFacts](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcDestinationDeliveryFacts.java)
→ frozen V70 `dispatch.destination_delivery_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)`.
Native OPERATIONS cần SITE_READ/STATION_INVENTORY_READ/RECEIVING_READ và accepted
DELIVERY_ELIGIBILITY_READ tại exact Site; không thêm assignment/release authority.
[DestinationPhysicalChecks](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/DestinationPhysicalChecks.java)
dùng issued current-held View và original Orders/Pricing routing port;
[DestinationRestrictionChecks](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/DestinationRestrictionChecks.java)
dùng owning V69 restriction provider. Mỗi kết quả chỉ là một predicate, không phải
final eligible set. V69/V70 bytes và các bảng/receipt/custody gốc giữ nguyên.

**Existing source / remaining gap:** consolidated54Java/native-PG/architecture
PASS/0skip/source unchanged; source/count guards4PASS. Actual hai chặng phân biệt
Hub cùng vùng đích với final Station, giữ OPEN affected blockers và historical
restriction SOURCE_INCOMPLETE. [Contract/evidence](../../../contracts/destination-delivery-eligibility/README.md).
Planned GET `/api/v1/ops/sites/{siteId}/delivery-eligibility` và exact Parcel detail
chưa exposed; final read/UI, Triết current assignment/terminal source và actual
release hai phía vẫn còn thiếu. Full consumer/same-target Mobile/Web/API/PG,
required CI/legal merge/postmerge bắt buộc; không thay bằng scoped fixture PASS.


### Empty-page source consumer — 06/12

- [x] Consume Nam235936e metadata-only availability under the genuine issued Site/resource/thread proof; never invent a held binding or per-Parcel CLEAR.
- [x] Preserve SOURCE_UNAVAILABLE, missing/legacy source failure, exact policy compatibility and before/after projection currentness.
- [x] Exact85 related unit/architecture cases PASS (13 new consumer boundaries);4source/count/missing-or-skipped guards PASS.
- [x] Selected genuine Personal two-leg PG wrapper PASS300.617s: prior Hub empty, current issued V70 Site proof, source-ready/off/missing/incompatible policy and no physical writes;5selected lifecycle stages/resource absence/credential audit PASS. This is not Mobile or empty-page HTTP UAT.
- [ ] Native zero-binding HTTP/UI acceptance, real assignment/terminal source and full final eligibility remain pending; this helper is one predicate and grants no release authority.

[Scoped evidence](../../quality/traceability.md#ops09-orders-availability-consumer-20261206).

### Final read/UI consumer — local checkpoint 06/12

Earlier missing-own-HTTP/UI statements are superseded by this continuation.
Closed GET LIST/DETAIL and `/ops/delivery-eligibility` are locally implemented
under accepted read authority; exact [OpenAPI](../../../contracts/openapi/destination-delivery-eligibility.yaml)
and [scoped evidence](../../../contracts/destination-delivery-eligibility/README.md#read-consumer-verification--0612).
80related Java +24Architecture, typecheck/lint/Customer build,8parser/5intercepted
UI and3catalog guards PASS. No source provider, grant/window, migration or ACL is
added. Nam Notice/currentness and Orders availability are consumed; actual Triết
assignment/terminal provider remains missing. Current-head publication/CI, genuine
same-target acceptance, actual release/POD and legal merge/postmerge remain open;
this is not Task/increment DONE or runtime acceptance.

Full local H2 continuation:1185PASS+17allowed/1202exact identities, no missing/new
skip; all447Web unit cases PASS. Component-only directory retry adds the sixth
current UI case, with typecheck/lint/Customer build PASS; Backend source unchanged.
These are local results and do not replace required current-head GitHub checks.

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
| OPS-09-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Nhận hàng OPS-08, mở Dispatch Ready; Dispatcher đọc đúng kiện; sau DSP-01 và CUR-03, xác nhận bàn giao trong workspace. | Eligible list khớp DB, holder giữ tại đích đến trước handoff, không tạo assignment/receipt trùng. |
| OPS-09-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Tính eligibility từ receive/hold thật; chuyển custody chỉ qua handover; Không có nút gán Courier trùng DSP-01; eligible không phải assigned |
| OPS-09-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Eligible list khớp DB, holder giữ tại đích đến trước handoff, không tạo assignment/receipt trùng. |
| OPS-09-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Eligible list khớp DB, holder giữ tại đích đến trước handoff, không tạo assignment/receipt trùng; không tạo thêm side effect khi chỉ đọc. |
| OPS-09-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Hàng chưa nhận thật | Không eligible |
| OPS-09-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sai route/site | Không release |
| OPS-09-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Eligibility stale | Kiểm lại trước chuyển giao |
| OPS-09-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Assignment khác | Không bàn giao cho Courier sai |

**Toàn bộ negative coverage gốc cần bảo toàn:** Hàng chưa nhận, hold, sai route/site, stale eligibility và assignment khác; chặn release.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Kiện chưa receive hoặc bị hold không eligible.
- [ ] Wrong site bị chặn.
- [ ] Release chỉ đổi holder qua OPS-02.
- [ ] Eligible list khớp DB, holder giữ tại đích đến trước handoff, không tạo assignment/receipt trùng.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-09).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không assign Courier ở đây; DSP-01 sở hữu assignment, CUR-03 thực thi nhận tải.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
