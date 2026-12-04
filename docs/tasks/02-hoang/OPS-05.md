# [OPS-05] Sorting và quyết định tuyến phân loại

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-05` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-05) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-05` |
| Portal / menu | Operations / Sorting Workspace |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-04](../02-hoang/OPS-04.md), [OPS-01](../02-hoang/OPS-01.md) |
| Đầu ra được dùng bởi | [OPS-06](../02-hoang/OPS-06.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §24, §11 R17 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện sorting và quyết định tuyến phân loại trong phạm vi Operations / Sorting Workspace. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-04](../02-hoang/OPS-04.md), [OPS-01](../02-hoang/OPS-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Sorting Staff, Station/Hub supervisor.

**Không thuộc phạm vi / tránh dư thừa:** Không tự chuyển custody khi scan hoặc sort. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Sort decision và eligible set là đầu ra; Manifest UI không phải prerequisite.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S2-02](../TASK-MAPPING.md#b-s2-02), [B-S2-05](../TASK-MAPPING.md#b-s2-05), [B-S2-06](../TASK-MAPPING.md#b-s2-06), [B-S8-01](../TASK-MAPPING.md#b-s8-01)

## 3. Business workflow & rules

1. Scan kiện thuộc Inventory.
2. Xác định tuyến theo route/service policy có version.
3. Ghi decision, lý do re-sort và invalidation khi stale.
4. Hiển thị kiện sai tuyến.

**Ràng buộc hành vi:** Confirm chỉ khi holder/route hợp lệ; re-sort theo quyền và policy; lỗi giữ input.

**Data invariants:** SortingDecision, parcel ref, route version, destination, actor/time/reason; unique current valid decision theo model, history giữ nguyên.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Sorting Workspace. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-05 — Phân loại kiện](../wireframes/OPS-05.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Sorting workspace có scan field, current site, parcel summary, suggested route/destination, confirm/re-sort theo quyền, lý do và danh sách mismatch; stale route cảnh báo.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Phân loại kiện | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Queue kiện đủ điều kiện Manifest; mismatch list và stale route warning |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Confirm chỉ khi holder/route hợp lệ; re-sort theo quyền và policy; lỗi giữ input |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Station / barcode | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Tóm tắt kiện | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Tuyến / điểm đến theo nguồn | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Lý do nếu cần phân loại lại | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận phân loại | CTA chính | Confirm chỉ khi holder/route hợp lệ; re-sort theo quyền và policy; lỗi giữ input |
| Xem danh sách sai lệch | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không tự chuyển custody khi scan hoặc sort. Mọi biến thể phải giữ được thao tác chính và điều kiện: Confirm chỉ khi holder/route hợp lệ; re-sort theo quyền và policy; lỗi giữ input. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET eligible parcel/route, POST sorting decision/re-sort; validate actual custody, route version, actor scope; idempotency, invalidate stale decision theo policy; không đổi holder.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Confirm chỉ khi holder/route hợp lệ; re-sort theo quyền và policy; lỗi giữ input |
| Transaction / retry | SortingDecision, parcel ref, route version, destination, actor/time/reason; unique current valid decision theo model, history giữ nguyên. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

SortingDecision, parcel ref, route version, destination, actor/time/reason; unique current valid decision theo model, history giữ nguyên.

**Tiêu chí read-back riêng:** Decision đúng parcel/route version, holder giữ nguyên, chỉ eligible decision dùng cho Manifest.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Sorting decision
- route policy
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

**Published implementation binding (PR102/PR103, actual develop e0fc8fb):** Operations `/ops/sorting` uses `StationSorting.tsx`, `station-sorting.ts` and the existing native `operations-client.ts`/shell. `StationSortingHttp` exposes GET `/api/v1/ops/sites/{siteId}/sorting`, GET detail/history, POST `/sorting-decisions` and GET `/commands/{key}`. POST requires the original UUID `Idempotency-Key` and `If-Match: "iN"` (`i0` for the initial decision), with a closed body containing parcelId, handlingVersion, five route references and nullable reason; re-sort requires a reason. Errors follow400/401/403/404/409/412/428/503. Actor/session/security version/current physical transaction and immutable source facts are server-owned.

`StationSortingWorkflow` coordinates only public `StationInventory`, `StationParcelReads`, `StationParcelRoutingReads`, `OperationsCoverageReads`, `StationNetworkRoutes` and `StationSorting` ports inside the issued OPS transaction. Owner-local Orders/Pricing bean wiring is Nam's original21cce53, normal-merged into PR102. `JdbcStationSorting` invokes only the two narrow owner functions published in the [V59 contract](../../../contracts/station-inventory/sorting-manifest-dependency.md#ops-05-concrete-persistence-contract--v59); five new Dispatch tables stay private and Sorting never changes custody/Booking/Tracking/payment. Default activation remains off.

**Historical focused evidence / pre-native gap:** Java21 compile and frontend typecheck/lint PASS. Disposable PostgreSQL18 fresh/V58 upgrade, old checksum/ACL/role/membership preservation, private-table denials and exact two-function runtime EXECUTE case PASS; this is not genuine cohort/browser acceptance. Exact26b344b scoped10PASS covers seven closed HTTP cases, genuine upstream browser Booking/Intake with native IAM/issued OPS owner-port command/re-sort/history/replay/concurrency/audit rollback/revoked and real late-expiring write grants, plus two populated migration regressions. This scoped claim-verifier test does not replace actual original Personal/Business Sorting UI/HTTPS/PG; those, full required CI, legal merge and postmerge remain mandatory. Re-sort of an allocated/sealed parcel must also be proved with the real OPS-06 producer; no task DONE or M2 PASS is claimed.

Historical assessment03/12: actual developc84; `feature/ops-05` consumes Inventory97ea843 and
Nam's original routing/Pricing commits through a normal merge. The approved
Station subset now has the minimal current
[Network route port](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/StationNetworkRoutes.java),
an owning read-only adapter and6 scoped SQL tests. It is not wired to API/UI and
does not create Sorting decisions. [Exact source/authority/dependency binding](../../../contracts/station-inventory/sorting-manifest-dependency.md#ops-05-implementation-assessment-03122026)
records the missing current coverage bridge, new-object runtime-ACL conflict
sent to Nam, and remaining persistence/history/permissions/replay/race/UI/PG/
Compose/CI/legal merge/postmerge criteria. No upstream recreation is needed.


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
[Task Directory](../README.md#ops-05). Full Spec012/M3/Production is not inferred.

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
| OPS-05-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Nhận kiện OPS-03, mở Inventory/Sorting, scan và xác nhận tuyến A→B; xem danh sách ready for Manifest. | Decision đúng parcel/route version, holder giữ nguyên, chỉ eligible decision dùng cho Manifest. |
| OPS-05-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Confirm chỉ khi holder/route hợp lệ; re-sort theo quyền và policy; lỗi giữ input; Không tự chuyển custody khi scan hoặc sort |
| OPS-05-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Decision đúng parcel/route version, holder giữ nguyên, chỉ eligible decision dùng cho Manifest. |
| OPS-05-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Decision đúng parcel/route version, holder giữ nguyên, chỉ eligible decision dùng cho Manifest; không tạo thêm side effect khi chỉ đọc. |
| OPS-05-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Kiện sai site | Từ chối sort |
| OPS-05-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Route stale | Yêu cầu refresh/resolve theo policy |
| OPS-05-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Wrong barcode | Không sinh sort decision |
| OPS-05-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Replay | Không duplicate decision ngoài quy tắc |
| OPS-05-N05 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Re-sort kiện đã seal | Từ chối trái policy |

**Toàn bộ negative coverage gốc cần bảo toàn:** Kiện sai site, route stale, wrong barcode, replay hoặc re-sort kiện đã seal; từ chối theo policy.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Kiện sai site hoặc route bị từ chối.
- [x] Re-sort lưu lịch sử.
- [x] Không tự chuyển custody chỉ vì sort.
- [x] Decision đúng parcel/route version, holder giữ nguyên, chỉ eligible decision dùng cho Manifest.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-05).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Actual record: [postmerge e0fc](https://github.com/phamquoainam/logistics-capstone-project/pull/103#issuecomment-7381530328). Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tự suy đoán route hoặc đọc private Orders SQL.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
