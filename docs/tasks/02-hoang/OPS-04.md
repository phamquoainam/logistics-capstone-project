# [OPS-04] Station Inventory và current location

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-04` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-04) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-04` |
| Portal / menu | Operations / Inventory, Parcel Detail |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-03](../02-hoang/OPS-03.md) |
| Đầu ra được dùng bởi | [OPS-05](../02-hoang/OPS-05.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §24, §11 R16–19 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện station inventory và current location trong phạm vi Operations / Inventory, Parcel Detail. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-03](../02-hoang/OPS-03.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Station Clerk/Manager, Sorting Staff theo grant.

**Không thuộc phạm vi / tránh dư thừa:** Không có preparationState, sort/manifest fields chưa duyệt; không thêm action mutate. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S2-01](../TASK-MAPPING.md#b-s2-01), [B-S2-05](../TASK-MAPPING.md#b-s2-05), [B-S2-06](../TASK-MAPPING.md#b-s2-06), [B-S8-01](../TASK-MAPPING.md#b-s8-01)

## 3. Business workflow & rules

1. Đọc kiện đang do Station giữ từ custody thật.
2. Tìm kiếm, lọc theo site và trạng thái được contract hỗ trợ.
3. Hiển thị holder, last event và detail.

**Ràng buộc hành vi:** Scope cố định theo grant; server pagination/search; read-only không sinh event.

**Data invariants:** Dùng custody projection/event và parcel refs; index hỗ trợ site/holder/search; nếu có projection riêng phải nhất quán, không tự tạo inventory source; không ghi state khi đọc.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Inventory, Parcel Detail. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-04 — Station Inventory](../wireframes/OPS-04.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Inventory page: site context, search barcode, bộ lọc được contract hỗ trợ, bảng mã kiện/holder/last event, pagination và detail; empty khi không có hàng; không thêm preparationState hoặc field sort/manifest chưa được duyệt.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Station Inventory | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Parcel detail chỉ dữ liệu được phép, current custody/history |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Scope cố định theo grant; server pagination/search; read-only không sinh event |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Station scope | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Tìm barcode | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Bộ lọc contract cho phép | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Mã kiện | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Current holder | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Sự kiện gần nhất | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Chi tiết | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Xem kiện | CTA / row action | Scope cố định theo grant; server pagination/search; read-only không sinh event |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không có preparationState, sort/manifest fields chưa duyệt; không thêm action mutate. Mọi biến thể phải giữ được thao tác chính và điều kiện: Scope cố định theo grant; server pagination/search; read-only không sinh event. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

#### Control Inventory-first

| Trường | Nguồn / hành vi |
|---|---|
| Site context | Grant thật, không tự set từ URL; selector chỉ khi đa scope |
| Search | Barcode hoặc mã được contract cho phép; reset page khi đổi query |
| Mã kiện / holder / last event | Read model từ current custody; event time theo nguồn |
| Detail | Chỉ đọc, privacy theo scope; không có nút cập nhật holder |

Không triển khai filter preparationState, bốn field preparation/sort/manifest đang ngoài Inventory-first intent; chỉ mở rộng khi canonical contract đã đổi hợp lệ. Kiểm Station A có 2 kiện, Station B không có quyền; list, tìm từng mã, page/reload, DB holder không thay đổi.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET scoped inventory list/detail từ custody thật, filter/paging/sort allowlist; xác thực capability và site/organization; privacy projection tối thiểu; read-only, không tạo holder.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Scope cố định theo grant; server pagination/search; read-only không sinh event |
| Transaction / retry | Dùng custody projection/event và parcel refs; index hỗ trợ site/holder/search; nếu có projection riêng phải nhất quán, không tự tạo inventory source; không ghi state khi đọc. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Dùng custody projection/event và parcel refs; index hỗ trợ site/holder/search; nếu có projection riêng phải nhất quán, không tự tạo inventory source; không ghi state khi đọc.

**Tiêu chí read-back riêng:** Cohort bằng đúng kiện đang do A giữ, count không double; DB nghiệp vụ không thay đổi sau GET.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Inventory projection
- scoped read API
- ops web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | PR98 normal merge and actual production runtime f301a28; original scoped cross-Staff runtime ada0135 remains compatible. Canonical [spec](../../../specs/012-sorting-hub-manifests/spec.md), accepted [contract](../../../contracts/station-inventory/README.md). Public owning [StationInventory](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/StationInventory.java), [StationParcelReads](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/StationParcelReads.java); composition [StationInventoryQueries](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/StationInventoryQueries.java). |
| Portal route / UI components / design tokens | `/ops/inventory`, [StationInventory.tsx](../../../app/frontend/web/src/customer/StationInventory.tsx), [operations-client.ts](../../../app/frontend/web/src/customer/operations-client.ts), existing Operations session/InternalShell and design tokens. Actual desktop/mobile/cross-actor runtime evidence linked below; no native Mobile implementation is required by this web task. |
| API method/path + request/response + errors | GET `/api/v1/ops/sites/{siteId}/inventory[/{parcelId}]`, closed barcode/limit/after input and minimal holder/custody DTO; [StationInventoryHttp](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/StationInventoryHttp.java) and [wire/errors](../../../contracts/station-inventory/README.md#accepted-minimal-wire). No mutation or private Customer/Staff/price fields. |
| Permission / scope / state enums | Issued current OPERATIONS context and actual physical transaction; both explicit current SITE_READ + STATION_INVENTORY_READ at exact ACTIVE STATION. V58 enables only bounded separate M2 permission codes; no role-derived/inherited permission or implicit Intake/Sorting/Manifest authority. |
| Physical table/column / migration / indexes | Existing Dispatch pilot_custody + pilot_intake_acceptance + pilot_intake_scan/site/version/assignment facts, Orders public projection only. Forward [V58](../../../app/backend/src/main/resources/db/migration/V58__station_m2_explicit_permissions.sql) adds grant binding/indexes, no shadow inventory or seeded data. V58 is applied/frozen on owned target. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Station/Orders ports là reuse points, không phải implementation task này. S2/S3/Return/Partner source và genuine producer phải được xác minh trước runtime acceptance.

Focused assessment03/12 trên actual develop `97ebb3fd8e4fb276f6cb175681957deafb57ab50`
(Dispatch/Orders custody source unchanged from380/fcc):
M1 đã có genuine initial Station custody, nhưng chưa có Inventory list/detail UI/API
hoặc generic current-holder projection. `OperationalStationIntake.ownHistory` chỉ
trả initial receipt của chính actor; không tự mở thành quyền xem kiện của mọi Staff.
[Inventory-first v1](../../../contracts/station-inventory/README.md) đã được chốt
bounded LOCAL/TEST bởi Owner Nam qua
[NAM-M2-STATION-OPS-LOCAL-20261203](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7364956843), baseline actual208:
explicit `STATION_INVENTORY_READ` + SITE_READ tại exact Station, minimal closed DTO,
Orders public references, read-only current custody/search/paging. Original Orders
port commit67d95d/final CI inventoryc6a1082 đã được giữ nguyên trong feature/ops-04.
Implementation/runtime `ada0135` đã nối public
StationInventory/StationParcelReads qua StationInventoryQueries, GET list/detail
`/api/v1/ops/sites/{siteId}/inventory`, forward V58 và UI `/ops/inventory`.
Genuine scoped grant/runtime đã PASS trên hai kiện M1 gốc trong sáu kiện Personal
đang giữ, có Staff xem khác Staff nhận, grant tương lai/hết hạn/revoke, mobile/
offline/reload và cleanup PostgreSQL. [Evidence và giới hạn](../../../contracts/station-inventory/README.md#inventory-implementation-binding-and-scoped-runtime-evidence).
Required CI, legal merge/postmerge và tích hợp Business còn phải kiểm chứng;
không suy DONE hoặc full M2 từ scoped acceptance.

Update03/12: source97ea843 passed all5 checks and normal-merged as developf301a28.
Actual-f301 production Compose original-Personal native/browser/PG postmerge
PASS116checks; all196 tables read-only during GET,145cargo tables unchanged,
2read scopes revoked/4receipts/4audits/0session-refresh, original Staff ACTIVE,
8volumes and frozenV58 retained with no new actor or migration. Earlier scoped
proof above is retained as history. [Current evidence/remaining criteria](../README.md#ops04-postmerge-f301a28):
actual-f301 all5 CI now PASS, including independently verified PG1548PASS+5allowed
skips and clean Compose. Nam's [final original Business19443 receipt](https://github.com/phamquoainam/logistics-capstone-project/pull/99#issuecomment-7371668151)
closes the consumer gap: original2Business+2Personal/canonical total4,7Inventory
UI/API/PG groups and6Customer groups PASS;142tables unchanged across GET,
140cargo/business fingerprints and holder/Tracking/UNPAID preserved after cleanup,
both finite scopes REVOKED/v2, original Ops ACTIVE,0sessions/refresh. No new actor
or upstream replay. The technical checklist below is satisfied; Task Directory
DONE/evidence synchronization takes effect only after current PR99 required CI
PASS and normal integration. Historical bootstrap429 failures remain retained.
Full M2 Sorting/Seal and integrated E2E are separate outstanding deliverables.



PR99 integration update03/12: e1d all5 CI PASS, exact PG1548PASS+5allowed skips.
Closure now incorporates actual develop46a923b/PR100 and preserves Nam's source/
evidence. Existing Inventory/dependencies/UI/schema/ACL source is unchanged;
original-f301 genuine proof remains compatible. Four-doc delta/current-head CI
and normal synchronization are still required; [binding](../../../contracts/station-inventory/README.md#actual-develop-postmerge-f301a28).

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
| OPS-04-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo 2 kiện qua OPS-03 tại A, mở Inventory A, tìm barcode, xem detail; đối chiếu B và reload. | Cohort bằng đúng kiện đang do A giữ, count không double; DB nghiệp vụ không thay đổi sau GET. |
| OPS-04-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Scope cố định theo grant; server pagination/search; read-only không sinh event; Không có preparationState, sort/manifest fields chưa duyệt; không thêm action mutate |
| OPS-04-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Cohort bằng đúng kiện đang do A giữ, count không double; DB nghiệp vụ không thay đổi sau GET. |
| OPS-04-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Cohort bằng đúng kiện đang do A giữ, count không double; DB nghiệp vụ không thay đổi sau GET; không tạo thêm side effect khi chỉ đọc. |
| OPS-04-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Tìm barcode thuộc Station khác | Không lộ kiện ngoài scope |
| OPS-04-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Đổi site bằng request trực tiếp | Backend từ chối nếu không có grant |
| OPS-04-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Kho chưa có hàng | Empty state, không sinh row giả |
| OPS-04-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Lọc preparationState không được contract hỗ trợ | Không có control này; API xử lý input theo contract |
| OPS-04-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Reload / phân trang | Cùng nguồn custody; không tạo event |

**Toàn bộ negative coverage gốc cần bảo toàn:** Role thiếu capability, site B, mã không tồn tại, filter không hỗ trợ; không leak PII, không trả record ngoài scope.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Kiện nhận từ OPS-03 xuất hiện đúng Station.
- [x] Sai site không đọc được.
- [x] Empty/error phản ánh thật.
- [x] Cohort bằng đúng kiện đang do A giữ, count không double; DB nghiệp vụ không thay đổi sau GET.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-04).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tạo Inventory truth thứ hai hoặc hiển thị field sorting/manifest chưa có nguồn.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
