# [OPS-06] Manifest Draft và Seal

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-06` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-06) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-06` |
| Portal / menu | Operations / Manifest List, Create, Seal |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-05](../02-hoang/OPS-05.md) |
| Đầu ra được dùng bởi | [OPS-07](../02-hoang/OPS-07.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §24–25 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện manifest draft và seal trong phạm vi Operations / Manifest List, Create, Seal. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-05](../02-hoang/OPS-05.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Station Clerk, Sorting Staff theo quyền, Station Manager.

**Không thuộc phạm vi / tránh dư thừa:** Không cần KPI cards Draft/Sealed/Total nếu filter đủ dùng; không Depart. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Genuine Seal và read contract là đầu ra; không yêu cầu trip hoàn thành để nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S2-03](../TASK-MAPPING.md#b-s2-03), [B-S2-04](../TASK-MAPPING.md#b-s2-04), [B-S2-05](../TASK-MAPPING.md#b-s2-05), [B-S2-06](../TASK-MAPPING.md#b-s2-06), [B-S8-01](../TASK-MAPPING.md#b-s8-01)

## 3. Business workflow & rules

1. Tạo draft theo exact eligible set và destination.
2. Thêm/bỏ kiện hợp lệ, optimistic version.
3. Seal bất biến và phát handoff contract.
4. Chặn double allocation.

**Ràng buộc hành vi:** Chỉ add kiện eligible; Seal khi exact set hợp lệ; stale version refresh; sealed không sửa được.

**Data invariants:** Manifest, ManifestItem, SealEvent/receipt, route version, actor/time; FK parcel, unique active allocation, optimistic lock/transaction; immutable sealed set, index site/status.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Manifest List, Create, Seal. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-06 — Quản lý Manifest](../wireframes/OPS-06.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Manifest list có mã, site, destination, count, trạng thái, filter; Create/Edit Draft có eligible parcels, scan/add/remove, summary; detail có version, exact set, seal confirmation, receipt; sealed read-only; không có nút Depart.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Quản lý Manifest | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Draft: chọn tuyến/điểm đến, eligible parcels, scan/add/remove, version và Seal; Sealed detail: exact set, receipt read-only |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ add kiện eligible; Seal khi exact set hợp lệ; stale version refresh; sealed không sửa được |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm mã | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Station nếu đa scope | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Tuyến | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Mã | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Điểm đến | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Số kiện | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Chi tiết | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Tạo Manifest | CTA / row action | Chỉ add kiện eligible; Seal khi exact set hợp lệ; stale version refresh; sealed không sửa được |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không cần KPI cards Draft/Sealed/Total nếu filter đủ dùng; không Depart. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ add kiện eligible; Seal khi exact set hợp lệ; stale version refresh; sealed không sửa được. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

#### Draft / Seal — bố cục thao tác

![Manifest Draft](../wireframes/OPS-06-draft.svg)

| Trường / hành động | Kiểu / điều kiện | Phản hồi |
|---|---|---|
| Điểm đi | Read-only theo active facility context; chỉ switch nếu grant cho phép | Không nhận site từ client làm quyền |
| Điểm đến / tuyến | Select theo route catalog; bắt buộc trước khi add | Không hiện tuyến inactive/không hợp lệ |
| Barcode / eligible selector | Scan hoặc nhập mã; bảng đúng các kiện đủ điều kiện | Mã sai/trùng/ngoài scope: lỗi tại control, không add |
| Danh sách kiện Draft | Mã, tuyến, eligibility, remove; version từ server | Chỉ sửa khi Draft; stale version yêu cầu tải lại |
| Lưu nháp | Validate required fields theo contract | Sau save có mã thật và state Draft |
| Seal | Confirm dialog nêu exact set, destination, số kiện và khóa chỉnh sửa | Pending khóa submit; success chuyển sealed read-only, receipt |

**API logic bổ sung:** list (scope, search, status, route, page) → page/total; eligible read (route, facility context) → parcel refs; create Draft (destination/route) → identity/version; mutate items (manifest ref, parcel refs, expected version) → exact set/version; Seal (manifest ref, expected version, operation key nếu contract dùng) → sealed version/receipt. Field names là logic, không phải schema thật.

**Runtime U01 chi tiết:** tạo 2 kiện qua Station Intake → Sorting → chọn Manifest → Tạo Manifest → chọn điểm đến/tuyến → thêm từng barcode → Lưu nháp → reload → Seal và confirm → reload sealed detail → đọc PostgreSQL theo manifest ID, đối chiếu 2 item, 1 seal event, holder Station. Không tạo Transfer trong task này.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET eligible parcels/list/detail; POST draft, update items theo expected version, POST seal; kiểm current holder, route, duplicate allocation và exact set; seal atomic, immutable và trả handoff contract; replay không tạo seal mới.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ add kiện eligible; Seal khi exact set hợp lệ; stale version refresh; sealed không sửa được |
| Transaction / retry | Manifest, ManifestItem, SealEvent/receipt, route version, actor/time; FK parcel, unique active allocation, optimistic lock/transaction; immutable sealed set, index site/status. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Manifest, ManifestItem, SealEvent/receipt, route version, actor/time; FK parcel, unique active allocation, optimistic lock/transaction; immutable sealed set, index site/status.

**Tiêu chí read-back riêng:** Một sealed manifest với exact 2 item, một seal event, holder vẫn Station; transfer chưa được tạo tự động.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Manifest lifecycle
- allocation
- ops web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/012-sorting-hub-manifests/spec.md); reuse: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Published implementation binding (PR103 with original OPS-05 ancestry, actual develop e0fc8fb):** Operations `/ops/manifests` uses `StationManifests.tsx`, strict `station-manifest.ts` parsers and the existing native `operations-client.ts`/InternalShell. `StationManifestHttp` exposes scoped GET list/routes/eligible/detail/original-command and POST create/items/seal under `/api/v1/ops/sites/{siteId}/manifests`. Mutations require original UUID Idempotency-Key, conditional `If-Match: "iN"`, closed route plus at most200 distinct parcel/decision/handling references and a64KiB bound; CREATE usesi0. The exact schemas, permissions/errors and narrow SQL signatures are published in the [V60 contract](../../../contracts/station-inventory/sorting-manifest-dependency.md#ops-06-concrete-persistence-contract--v60).

`StationManifestWorkflow` coordinates genuine issued Inventory, public Orders parcel labels, owning Coverage and Dispatch Manifest/Sorting facts; no foreign internal import/private SQL. `JdbcStationManifest` calls only two new runtime-EXECUTE functions. V60 adds private current Manifest/immutable revision/items/unique Seal event, extends the V59 receipt guard without changing old function ACLs, and adds the single Manifest FK to active Parcel allocation. CREATE/REPLACE/SEAL are atomic, optimistic and original-key replay-safe; sealed records/items/events cannot be edited and holder/Booking/Tracking/UNPAID are unchanged. Default Manifest activation is off and requires every existing Sorting LOCAL/TEST gate.

**Historical scoped evidence / pre-native gap:** disposable PG18 fresh/V59 upgrade and old-checksum/ACL/role/membership/private-table/exact-EXECUTE preservation PASS, with V59 regression retained. Current Java21 HTTP/gating/Sorting regression PASS16; frontend typecheck/lint/customer build and seven parser cases PASS. The existing genuine browser Booking/Intake→native IAM/issued OPS component continuation PASS1 proves Draft/add/remove/re-sort, optimistic/key replay, two Drafts competing for one Parcel, late failed Seal audit rollback, concurrent Seal replay/one event, immutable sealed set and allocated/sealed re-sort denial; seven old cargo/Tracking snapshots are identical. This scoped claim-verifier test is not actual Manifest HTTP/UI UAT. Extra unsorted eligibility/wrong-route/foreign-Parcel/keyset assertions PASS in exacteba0 focused19; Architecture24 and full verify-reports file157PASS. The Nam2c producer/current-window cutover passes combined31Java/PG and later genuine real-clock empty-Draft/Seal Coverage expiry + finite-write-grant expiry rollback cases, preserving all seven Manifest tables and seven old cargo snapshots, with original-key retry/replay. Parent Coverage is mandatory for an empty Draft; selected immutable decision fields exclude the historical birth-window metadata while current source bounds authorize the new command. Real original Personal/Business Sorting→Draft/reload/Seal UI/HTTPS/PG, full required CI/legal merge/postmerge and README final synchronization remain mandatory. No OPS-06/M2 DONE.


**Actual-develop verification —03/12:** normal PR103 merge `e0fc8fb` also
merges PR102, with original producer/Nam ancestry retained. Qualified805 full CI
PASS: Architecture24, H2 938+17declared skips, PG1586+5declared skips,
guard/Portable57; every1581 producer case remains. Original5743 native96,
presentation69 and genuine Draft-removal116 checks, [Nam original Personal and
Business15-group acceptance](https://github.com/phamquoainam/logistics-capstone-project/pull/103#issuecomment-7380545463), and [actual-e0fc postmerge75 checks](https://github.com/phamquoainam/logistics-capstone-project/pull/103#issuecomment-7381530328)
prove the real workflow and privacy/permission boundaries. READ ONLY PG preserves
all145 old business plus9 M2 tables after postmerge smoke, all205 across refresh;
same8volumes/57migrations/no rerun, all temporary scopes revoked/0OPS sessions
or refresh, original Staff ACTIVE. V59/V60 are applied and immutable. This
supersedes the historical gaps above; canonical progress remains only in
[Task Directory](../README.md#ops-06). Full Spec012/M3/Production is not inferred.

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
| OPS-06-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo 2 kiện từ intake, sort đúng tuyến; mở Manifest, tạo draft, thêm hai kiện, lưu, mở lại, seal; kiểm detail và output OPS-07. | Một sealed manifest với exact 2 item, một seal event, holder vẫn Station; transfer chưa được tạo tự động. |
| OPS-06-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ add kiện eligible; Seal khi exact set hợp lệ; stale version refresh; sealed không sửa được; Không cần KPI cards Draft/Sealed/Total nếu filter đủ dùng; không Depart |
| OPS-06-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Một sealed manifest với exact 2 item, một seal event, holder vẫn Station; transfer chưa được tạo tự động. |
| OPS-06-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Một sealed manifest với exact 2 item, một seal event, holder vẫn Station; transfer chưa được tạo tự động; không tạo thêm side effect khi chỉ đọc. |
| OPS-06-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Thêm kiện sai tuyến | Không thêm item; giữ draft |
| OPS-06-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Thêm kiện thuộc Station khác | Từ chối theo scope; không lộ dữ liệu |
| OPS-06-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Hai draft tranh cùng kiện | Tối đa một active allocation |
| OPS-06-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Seal với stale version | Từ chối conflict; không ghi seal |
| OPS-06-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Seal lại cùng operation | Không tạo seal/event thứ hai |
| OPS-06-N06 | Dữ liệu test riêng; đúng hoặc sai role theo case | Sửa danh sách sau Seal | Từ chối; exact set không đổi |
| OPS-06-N07 | Dữ liệu test riêng; đúng hoặc sai role theo case | Kiểm trạng thái sau Seal | Holder vẫn Station; không IN_TRANSIT |

**Toàn bộ negative coverage gốc cần bảo toàn:** Sai tuyến, duplicate, stale version, hai manifest cạnh tranh cùng kiện, sửa sealed, retry seal; từ chối đúng, không IN_TRANSIT.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Thiếu/sai tuyến hoặc duplicate không seal.
- [x] Seal replay trả cùng kết quả.
- [x] Seal không chuyển IN_TRANSIT.
- [x] Một sealed manifest với exact 2 item, một seal event, holder vẫn Station; transfer chưa được tạo tự động.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-06).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Actual record: [postmerge e0fc](https://github.com/phamquoainam/logistics-capstone-project/pull/103#issuecomment-7381530328). Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Đầu ra cho OPS-07 là manifest thật, không fake event.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)


### 09/12 — Current custody in Manifest Eligible (P0 correction)

Nam's [genuine producer request](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7524411688)
confirmed frozen03a source AND applied V60 reader: unfiltered6candidate rows
included4Parcels already out of Hub; the retained requireHeld guard rejected the
page404 while current Draft detail/exact held-barcode reads were200. This is a
material current-read regression, not a timeout/selector correction. Historical
M2 single-cohort evidence stays valid; affected current eligibility is reopened.

Forward `V74_1__manifest_eligible_current_custody.sql` (Flyway74.1) replaces only
`dispatch.station_manifest_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)` and adds
canonical SITE/exact-site/currentCourier-null plus original environment/provenance
predicates BEFORE both total and keyset/limit selection. No applied migration,
Java requireHeld/currentness/auth, write rule, object/role/membership/EXECUTE or ACL
is changed.74.1 follows NamV74 without forcing independent incidentV75.

Own genuine issued-native PG continuation creates real Booking/Intake→HubReceiving,
sorts both Parcels, leaves the existing empty Hub Draft, moves one Parcel through
a separate sealed second leg/Handover/Transport/FinalReceiving, and keeps the
other at Hub. Mixed2historical/1moved/1held detail/exact/unfiltered/total/cursor
and unchanged custody/sort/allocation/receipt snapshots PASS. Separate actual
V74→74.1 and fresh74.1 PASS: all old checksums, functionOID/owner/ACL/search_path,
roles/memberships/relations and every other function definition unchanged;
preexisting legacy pilot_custody SELECT remains exactly as baseline, not a new
grant. This is2scopedPGPASS across compatible runs, not one combined green run.
Safe proof260173deb48ccacd8de930d529965554e06b35ca30e24584bfd793d10d90d460; migrationSHAdb5a4b4ffacc99c17cebf407eeed53be7874ab66667fdada1cc1b729e09203dc, FlywayCRC477691195.
Initial compiler/setup/count and false baseline-SELECT assumptions are retained
as test preparation failures, not relabelled genuineRED. Nam's genuineRED is
reused. Product fix bytes are identical across the mixed PASS and final schema
PASS; only the schema fixture expectation was corrected between them.

Source/test handoff is usable; post-fix genuine ManifestHTTP/browser/shared19443,
new-head requiredCI/legalmerge/postmerge remain. No target/flags/grants/window
was opened. Nam3482 is CLOSED43revoke/0authority; keep all retained business
records and9volumes, no replay/reset. FullM3/M4/OPS06currentDoD is not DONE.


### 9 December — current-custody source CI verified

The source-only Manifest correction is present in Namdb2 and Hoang4347. Both
have six content/digest-qualified checks, respectivelyPG2053+5 and2067+5 exact
allowed skips; both new Manifest methods pass with original guard/owner/ACL/
history assertions retained. [Current source artifacts and limits](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7528142957).
This supersedes only the earlier pending-CI observation. Post-fix unfiltered
Manifest HTTP/browser on the shared cohort, legal merge and postmerge remain
unverified. Historical M2 evidence stays valid in its recorded scope; the current
regression remains TESTING/SYNC_PENDING in the Task Directory. No target apply,
new scope/window, changed migration or new runtime acceptance is claimed here.
