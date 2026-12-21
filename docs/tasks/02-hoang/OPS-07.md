# [OPS-07] Transfer planning và bàn giao điểm đi

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-07` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-07) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-07` |
| Portal / menu | Operations / Transfer, Outbound Handover |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-06](../02-hoang/OPS-06.md), [OPS-02.a](../02-hoang/OPS-02.md), [IAM-02](../02-hoang/IAM-02.md) |
| Đầu ra được dùng bởi | [CUR-06](../01-triet/CUR-06.md), [OPS-08](../02-hoang/OPS-08.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §25, §10 R13 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện transfer planning và bàn giao điểm đi trong phạm vi Operations / Transfer, Outbound Handover. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-06](../02-hoang/OPS-06.md), [OPS-02](../02-hoang/OPS-02.md), [IAM-02](../02-hoang/IAM-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Station Clerk/Manager, Network Operations, Line-haul Driver.

**Không thuộc phạm vi / tránh dư thừa:** Không báo IN_TRANSIT khi chỉ tạo trip; không giả proof. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

OPS-07.a — tạo trip/assign từ genuine Seal; CUR-06 có thể tiêu thụ .a. OPS-07.b — outbound handover phối hợp CUR-06, dùng proof thật từ test flow; không tạo proof giả. OPS-08 cần handover/arrival thật.

Checkpoint OPS-07.a tại [PR106](https://github.com/phamquoainam/logistics-capstone-project/pull/106): normal merge developd80c435; tested head4f6e6d6 required CI5/5 SUCCESS, qualified PG1603PASS/5allowed skips/0problems. Genuine premerge12 browser/native API groups và actual-d80 postmerge8 groups PASS trên original5743: original two-Parcel M2 Seal, create/reassign/version2, real after-commit response loss/original-key browser recovery, replay/duplicate/stale/purpose/foreign/old-Driver denial, reload/filter/mobile390 và real revoked-UI clearing. SELECT-only1Trip/2revisions/2assignments/1allocation/2receipt-audit pairs/exact2Parcels;152old business tables unchanged+2shared append-only, giá/custody/Tracking giữ nguyên. Hai finite45-minute windows dùng lại đúng2Couriers/13scopes, tất cả REVOKED/CouriersDISABLED/0effective scopes/raw sessions/refresh. V61/58history/eight volumes giữ nguyên. [Evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7388020025). .a meets scoped DoD; canonical status chỉ tại Task Directory. Parent .b/08/09 và CUR-06/DEV-01.b/shared M3/M4 physical/consumer acceptance vẫn chưa hoàn thành.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S3-01](../TASK-MAPPING.md#b-s3-01), [B-S3-02](../TASK-MAPPING.md#b-s3-02), [B-S3-06](../TASK-MAPPING.md#b-s3-06), [B-S8-01](../TASK-MAPPING.md#b-s8-01)

## 3. Business workflow & rules

1. Lập chuyến từ sealed manifest và driver hợp lệ.
2. Tạo expected exact set, seal, origin/destination.
3. Cung cấp command để sender/driver xác nhận handover theo contract.
4. Kiểm soát actor và version.

**Ràng buộc hành vi:** Tạo từ genuine seal; chỉ chuyển holder sau bàn giao đúng hai phía theo contract.

**Data invariants:** Transfer/Trip, manifest allocation, trip assignment, outbound receipt/items; unique active allocation, FK seal/driver, immutable expected set theo policy; transaction handoff.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Transfer, Outbound Handover. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-07 — Chuyến trung chuyển](../wireframes/OPS-07.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Transfer list/detail có origin/destination, driver, manifest/seal, expected set và state; Create Trip chọn sealed manifests và driver; outbound handover có scan, discrepancy, xác nhận, receipt.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Chuyến trung chuyển | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Create Trip: sealed manifests + Driver; Outbound Handover: scan, seal, discrepancy, receipt |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Tạo từ genuine seal; chỉ chuyển holder sau bàn giao đúng hai phía theo contract |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm chuyến | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Điểm đi / đến | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Mã chuyến | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Điểm đến | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Driver | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Manifest | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Tạo chuyến | CTA / row action | Tạo từ genuine seal; chỉ chuyển holder sau bàn giao đúng hai phía theo contract |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không báo IN_TRANSIT khi chỉ tạo trip; không giả proof. Mọi biến thể phải giữ được thao tác chính và điều kiện: Tạo từ genuine seal; chỉ chuyển holder sau bàn giao đúng hai phía theo contract. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET eligible sealed manifest/driver, POST transfer plan, POST outbound handoff theo OPS-02 và CUR-06 contract; kiểm seal, site, route, trip assignment/version; chỉ chuyển custody khi genuine proof đủ.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Tạo từ genuine seal; chỉ chuyển holder sau bàn giao đúng hai phía theo contract |
| Transaction / retry | Transfer/Trip, manifest allocation, trip assignment, outbound receipt/items; unique active allocation, FK seal/driver, immutable expected set theo policy; transaction handoff. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Transfer/Trip, manifest allocation, trip assignment, outbound receipt/items; unique active allocation, FK seal/driver, immutable expected set theo policy; transaction handoff.

**Tiêu chí read-back riêng:** Trip đúng seal/set, planned chưa đổi holder; receipt và custody thay đổi đúng khi handover thật.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Trip planning
- manifest read
- transport handoff

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/013-linehaul-trip-hub-transfer/spec.md); reuse: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Station/Orders ports là reuse points, không phải implementation task này. S2/S3/Return/Partner source và genuine producer phải được xác minh trước runtime acceptance.


**Current assessment —04/12/2026:** base actual develop `3968431` already has
M2 immutable SEALED source and original current Station custody; reuse the public
`StationManifest`, `StationInventory`, `StationNetworkRoutes`, native OPS/COURIER
admission and SYSTEM Workforce producers. `feature/ops-07` implements only .a first.
[M3-OPS07A-LOCAL-20261203](../../../contracts/linehaul-transfer/README.md) is explicitly
accepted by Owner Hoang for the bounded LOCAL/TEST permission/DDL/EXECUTE delta.
Closed structural wire validation36 checks PASS; this is not actual Trip/API/PG
acceptance. V61 is published/applied/frozen on original5743; V59/V60 stay frozen.
Actual create/reassign/Driver readers/UI and native finite-authority/race/rollback
scoped tests are implemented. Source4e666bd CI5/5 SUCCESS, PostgreSQL1601PASS/5allowed
skips/0problems; native Courier labels compatibility is canonical on developc360da8.
Genuine premerge12groups and actual-developd80 postmerge8groups browser/native
HTTP/PG acceptance PASS; normal merge and exact4f6e6d6 required CI5/5 are complete.
All temporary authority is cleaned up as detailed above. Source/runtime/scoped
.a DoD is met; full Mobile consumers and same-target M3/M4 integration remain
under CUR-06/DEV-01.b and the milestone, not an administrative producer gate.
No .b handover, proof or custody movement is implied. Canonical progress remains
only in [Task Directory](../README.md#ops-07).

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
| OPS-07-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Seal thật OPS-06, tạo transfer và gán Driver; mở outbound workspace, đối chiếu scan và app CUR-06 nếu sẵn sàng. | Trip đúng seal/set, planned chưa đổi holder; receipt và custody thay đổi đúng khi handover thật. |
| OPS-07-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Tạo từ genuine seal; chỉ chuyển holder sau bàn giao đúng hai phía theo contract; Không báo IN_TRANSIT khi chỉ tạo trip; không giả proof |
| OPS-07-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Trip đúng seal/set, planned chưa đổi holder; receipt và custody thay đổi đúng khi handover thật. |
| OPS-07-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Trip đúng seal/set, planned chưa đổi holder; receipt và custody thay đổi đúng khi handover thật; không tạo thêm side effect khi chỉ đọc. |
| OPS-07-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Chọn draft manifest | Không tạo chuyến từ manifest chưa seal |
| OPS-07-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sai destination hoặc Driver | Từ chối assignment/trip |
| OPS-07-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Seal mismatch | Không confirm outbound |
| OPS-07-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Retry/concurrent active trip | Không phân bổ trùng manifest |

**Toàn bộ negative coverage gốc cần bảo toàn:** Draft manifest, sai destination/driver, seal mismatch, retry hoặc duplicate active trip; chặn.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Unsealed hoặc sai holder không tạo chuyến.
- [x] Driver sai scope không nhận.
- [x] Bàn giao hai phía tạo HANDOVER_CONFIRMED; chỉ genuine Native DEPART tiếp theo tạo IN_TRANSIT, đúng contract đã chốt.
- [x] Trip đúng seal/set, planned chưa đổi holder; receipt và custody thay đổi đúng khi handover thật.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-07).

### Scoped closure — genuine Native handover, 06/12/2026

OPS07.a historical DoD is retained. PR111/aded is actually mergedc3057036; it is
not an unmerged Draft blocker. Original5743 OpsWeb and realNative23c camera inputs
record3+3scans and independent Courier/Ops confirmations. PostgreSQL proves
HANDOVER_CONFIRMEDv3, one movement/exact2Parcels to Courier/custodyv2, eight matching
receipts/audits; NativeDEPARTv4 occurs later. Planned/assignment never transfers
custody, and handover does not itself mark IN_TRANSIT. Actual refresh and cold-start
after cleanup show login only;43scopesREVOKED/twoCouriersDISABLED/0validsessions/
refresh; fivehealthy/eightvolumes/originalflags/history retained.

Twelve owning Backend boundary files and 26actualOpsUIfiles are byte-identical between
runtime93 and integrateddevelop138;16actualMetroNativefiles match common23c.
Reviewed shared Identity deltas add the separately accepted eligibility permission
and preserve OPS/Courier admission/command behavior. Compatible requiredsourceCI,
PGschema/replay/duplicate/race/late-audit rollback/source-ordering cases remain
qualified. Their Native verifier/checklist inputs are component fixtures; the
separately recorded owned5743 Native flow supplies actual Mobile acceptance.

No new authority or fake proof. This closes current accepted OPS07 task scope,
not OPS08Receiving/finalsecondleg, OPS09eligibility/release, freshPersonalBusiness
integratedMobile, DeliveryPOD or wholeM3M4. Canonical status metadata is SYNC_PENDING
through PR119 until normal integration. [Full scoped evidence](../../quality/traceability.md#ops07-native-handover-closure-20261206).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không phát proof thay driver; không chờ CUR-06 mới tạo transfer plan.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
