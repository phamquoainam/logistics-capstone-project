# [OPS-08] Hub/Station đích nhận hàng và đối chiếu sai lệch

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-08` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-08) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-08` |
| Portal / menu | Operations / Incoming Trips, Receiving, Discrepancy |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-07.a](../02-hoang/OPS-07.md), [CUR-06](../01-triet/CUR-06.md) |
| Đầu ra được dùng bởi | [OPS-09](../02-hoang/OPS-09.md), [ADM-01](../02-hoang/ADM-01.md), [CUS-05](../03-nam/CUS-05.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §25, §42 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện hub/station đích nhận hàng và đối chiếu sai lệch trong phạm vi Operations / Incoming Trips, Receiving, Discrepancy. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-07](../02-hoang/OPS-07.md), [CUR-06](../01-triet/CUR-06.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Hub Supervisor, Station Clerk điểm đích, Driver.

**Không thuộc phạm vi / tránh dư thừa:** Không thêm ETA giả; không nhận thay Driver. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S3-03](../TASK-MAPPING.md#b-s3-03), [B-S3-04](../TASK-MAPPING.md#b-s3-04), [B-S3-06](../TASK-MAPPING.md#b-s3-06), [B-S6-01](../TASK-MAPPING.md#b-s6-01), [B-S8-01](../TASK-MAPPING.md#b-s8-01), [B-S8-02](../TASK-MAPPING.md#b-s8-02)

## 3. Business workflow & rules

1. Hiển thị chuyến dự kiến và trạng thái vận chuyển thật.
2. Quét expected/actual, ghi missing/extra/wrong/seal mismatch.
3. Confirm receipt chỉ cho kiện hợp lệ theo policy.
4. Ghi holder và event.

**Ràng buộc hành vi:** Chỉ nhận tại Hub đúng scope; missing/extra theo policy; giữ manifest gốc và holder chưa nhận.

**Data invariants:** ReceivingReceipt/items, discrepancy records, trip refs, custody/events; unique receipt/idempotency; accepted set FK, lock chống nhận hai lần; unresolved giữ holder theo policy.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Incoming Trips, Receiving, Discrepancy. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-08 — Tiếp nhận tại Hub](../wireframes/OPS-08.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Incoming Trips table có ETA nếu thật, source/destination, status; Receiving detail có seal, expected/actual count, scan list, missing/extra/wrong indicators, discrepancy reason, confirm và receipt; chỉ role hợp lệ nhận.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Tiếp nhận tại Hub | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Incoming Trips list: chuyến, nguồn, trạng thái, ETA nếu có thật; Receipt & Inventory đích |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ nhận tại Hub đúng scope; missing/extra theo policy; giữ manifest gốc và holder chưa nhận |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Chuyến / seal | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Điểm đi và đích | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Expected / actual | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Scan list và sai lệch | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận tiếp nhận | CTA chính | Chỉ nhận tại Hub đúng scope; missing/extra theo policy; giữ manifest gốc và holder chưa nhận |
| Ghi nhận sai lệch | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không thêm ETA giả; không nhận thay Driver. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ nhận tại Hub đúng scope; missing/extra theo policy; giữ manifest gốc và holder chưa nhận. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET incoming trip và expected set; POST scan/reconcile/confirm; kiểm transport proof, destination, holder, seal, scope, exact/partial policy; atomic accepted items, discrepancy không tự đóng.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ nhận tại Hub đúng scope; missing/extra theo policy; giữ manifest gốc và holder chưa nhận |
| Transaction / retry | ReceivingReceipt/items, discrepancy records, trip refs, custody/events; unique receipt/idempotency; accepted set FK, lock chống nhận hai lần; unresolved giữ holder theo policy. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

ReceivingReceipt/items, discrepancy records, trip refs, custody/events; unique receipt/idempotency; accepted set FK, lock chống nhận hai lần; unresolved giữ holder theo policy.

**Tiêu chí read-back riêng:** Các kiện thực nhận có holder Hub, receipt/events đúng; discrepancy còn mở nếu chưa giải quyết, không DELIVERED.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Hub receiving
- custody
- discrepancy
- ops web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/013-linehaul-trip-hub-transfer/spec.md); reuse: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap (04/12):** published Draft PR116 core
`a55876045978f9f52f65a3a91e969782f818d8c4`, normal ancestry of qualified B aded595.
[V65/typed lifecycle-v2 and accepted contract](../../../contracts/linehaul-transfer/README.md)
now provide actual owner functions/partial receiving/OPEN discrepancies/current
custody/retained metadata; Nam ExpectedTransferAccess/expectedTransferLabels is
reused. Exact LF V65 hash is pinned; frozenV1–V64 unchanged. Component Java30PASS,
classpathPG6PASS and exact-bytePG2PASS/source unchanged/0skip, no target activation.
Core Portable/guard/H2/Architecture PASS; exact-head full PG remains separately
tracked at existing PR, not inferred green. Exacta558 fullPG subsequently FAIL:
1677PASS/5FAIL/5allowed skips. All five stale V65 fixture expectations reproduced
RED then corrected with5/5PGGREEN/source unchanged/0skip
(`transfer-focused-89a9bd6ec3374db1a6302a5045eaefe1`), plus6source guards; old
schema/owner/ACL/checksum/data/history assertions remain. Required correction-head
CI is still mandatory. Exact7fPortable47338050339 SUCCESS is a separate source.

Current local API binding: [LinehaulReceivingHttp](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/LinehaulReceivingHttp.java)
and [LinehaulReceivingWorkflow](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/LinehaulReceivingWorkflow.java)
implement the ten accepted Courier transport/destination OPS routes listed in the
contract, original UUID key/Trip If-Match, fresh201/replay200 and exact native
OPS/COURIER admission. Expected labels use live same-physical issued views, never
fake destination holdings or S1 state. Local41HTTP/ingress/architecture/native-PG
workflow/schema cases PASS/source unchanged/0skip (transfer-focused-b014b397f63246398fafb47d004b0364), plus5source/inventory guards. This API increment is a source
checkpoint in PR116, not an actual-target producer-ready claim. Source, authority,
profile/default-off and runtime readiness remain distinct.

Receiving UI source: `/ops/receiving` in the existing Operations shell,
`StationReceiving.tsx`, strict `linehaul-receiving.ts` and operations-client.
The existing `/ops/sites` producer already returns authorized Hubs; the client
now accepts the exact LINEHAUL_RECEIVING capability and exposes eligible
Hub/Station entries to Receiving, while initial intake still filters Stations.
Current/historical receipts, partial sets, damaged/OPEN cases and opaque extras
remain distinct. Unknown outcomes preserve the original key/body/version for
recovery or same-key retry; failed current reads never display receipt holdings
as current. Incoming pre-arrival rows cannot open the receiving action.
16parser/regression cases and7Receiving browser presentation cases PASS,
including partial receipt, damage, revoke, lost response/recovery404/same-key
retry and390px geometry; the previous4Handover browser cases also PASS.
These use explicit intercepted synthetic API inputs, not genuine target evidence.

Hub Inventory source now reuses `JdbcStationInventory` with the exact accepted
LINEHAUL_RECEIVING/explicit SITE_READ+STATION_INVENTORY_READ scope and owning
immutable labels. Current holder and original intake anchors remain separate;
legacy wire shape is unchanged, UI explicitly labels initial intake as history.
Actual8/8native-PG workflow/old scope+revoke/schemaACL/HTTP cases PASS/source
unchanged/0skip (`transfer-focused-bc7b874555964d54a0582f269b9765e6`);8Receiving/
Hub Inventory intercepted browser cases PASS; frontend typecheck/lint PASS.
No new ACL/DDL/route or actual-target action. The concrete actual next-leg source
and registry gap are bound in the existing linehaul contract, preserving booked
SIM-A1→SIM-A2 separately from physical Hub SIM-A2→finalStation SIM-A2.

Remaining: actual HTTP/UI integration, Hub
sort/next-leg composition, expanded negatives/historical
physical upgrade, Native201/debugTLS and same-target UI/API/PG, required new-head
CI/legal merge/postmerge/full M3–M4. Hoang5743 currently has no running project
services; accepted old.a/D80/V61 pointer/cohorts/volumes are preserved, no new
migration/grant/flag/physical action. Nam19443 remains Nam-owned candidate. No
runtime U01, parent task or milestone DONE is asserted.

Additional source verification: explicit `GET /api/v1/courier/trips?view=TRANSPORT_1`
reuses the V65 transport list (six states) and native admission; omitted selector
keeps assigned-only v1. Native restart can recover the actual in-transit Trip ID.
Historical V64 persisted handover→V65 then Receiving, damaged subset,
different-key race, genuine Workforce revoke/fresh-login denial/actual finite
expiry are now covered. Final40/40HTTP/architecture/native-PG cases PASS/source
unchanged/0skip (`transfer-focused-864591bb09b6448faff24cc2b24c68a1`), no fourth
suite, new skip, SQL/ACL or target mutation. Native observations are component
fixtures, not Mobile U01. Current source inventory1032+17H2/1690+5PG/541IG/62scripts;
full new-head CI remains mandatory. Existing b5 fullCI is4green/PGpending and
cannot qualify this later source by SHA. Old B current/history read continuity
after transport is a concrete remaining gap; preserve genuine held vs committed
membership rather than weakening its proof. Current develop9fcf0a5 merged117;
118e2c845c has source201/scheme fixes, native CA trust/physical acceptance remains.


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
| OPS-08-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo trip thật từ OPS-07/CUR-06; Driver arrival; Hub mở Incoming, scan đủ, confirm; xem receipt và inventory đích. | Các kiện thực nhận có holder Hub, receipt/events đúng; discrepancy còn mở nếu chưa giải quyết, không DELIVERED. |
| OPS-08-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ nhận tại Hub đúng scope; missing/extra theo policy; giữ manifest gốc và holder chưa nhận; Không thêm ETA giả; không nhận thay Driver |
| OPS-08-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Các kiện thực nhận có holder Hub, receipt/events đúng; discrepancy còn mở nếu chưa giải quyết, không DELIVERED. |
| OPS-08-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Các kiện thực nhận có holder Hub, receipt/events đúng; discrepancy còn mở nếu chưa giải quyết, không DELIVERED; không tạo thêm side effect khi chỉ đọc. |
| OPS-08-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Hub không đúng scope | Từ chối nhận |
| OPS-08-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Scan kiện thừa/sai | Ghi discrepancy, không nhận sai |
| OPS-08-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Thiếu kiện | Xử lý theo policy; không giả đủ |
| OPS-08-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Retry confirm | Không duplicate receipt/custody |
| OPS-08-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Driver tự xác nhận thay Hub | Từ chối khi policy yêu cầu actor riêng |

**Toàn bộ negative coverage gốc cần bảo toàn:** Thiếu/extra/sai seal, Hub khác, chưa transport proof, concurrent receive; reject hoặc partial đúng policy, không nhận giả.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Wrong destination bị chặn.
- [ ] Duplicate scan không tạo receipt trùng.
- [ ] Partial/missing giữ sai lệch, không tự đóng sạch.
- [ ] Các kiện thực nhận có holder Hub, receipt/events đúng; discrepancy còn mở nếu chưa giải quyết, không DELIVERED.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-08).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Arrival của Driver không tự chuyển custody sang Hub.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
