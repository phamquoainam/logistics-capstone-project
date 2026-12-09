# [CUS-05] Tracking công khai, Personal/Merchant Timeline và thông báo

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUS-05` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cus-05) (nguồn duy nhất) |
| Branch đề xuất | `feature/cus-05` |
| Portal / menu | Public / Tracking; Customer / Shipment Timeline; Merchant / Tracking |
| Dependency tham chiếu (xem increment bên dưới) | [CUS-03](../03-nam/CUS-03.md), [OPS-03](../02-hoang/OPS-03.md), [OPS-08](../02-hoang/OPS-08.md), [CUR-04](../01-triet/CUR-04.md) |
| Đầu ra được dùng bởi | [CUS-07](../03-nam/CUS-07.md), [SUP-02](../03-nam/SUP-02.md), [INT-01](../03-nam/INT-01.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §27, §37 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện tracking công khai, personal/merchant timeline và thông báo trong phạm vi Public / Tracking; Customer / Shipment Timeline; Merchant / Tracking. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUS-03](../03-nam/CUS-03.md), [OPS-03](../02-hoang/OPS-03.md), [OPS-08](../02-hoang/OPS-08.md), [CUR-04](../01-triet/CUR-04.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Guest, Recipient, Retail Sender, Merchant member.

**Không thuộc phạm vi / tránh dư thừa:** Không thêm mốc tương lai như đã xong; không hiển thị PII public; không map GPS giả. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

CUS-05.a — tracking foundation/booking; .b — Station Acceptance (OPS-03); .c — sorting/manifest nếu contract cho phép public milestone (OPS-05/06); .d — transfer/hub (OPS-07/CUR-06/OPS-08); .e — delivery/POD (CUR-04); .f — public/privacy/notifications theo event đã có. Từng increment có thể merge sau test; parent DONE sau toàn phạm vi. Producer không chờ parent CUS-05 DONE.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S1-04](../TASK-MAPPING.md#a-s1-04), [A-S1-06](../TASK-MAPPING.md#a-s1-06), [A-S2-02](../TASK-MAPPING.md#a-s2-02), [A-S3-01](../TASK-MAPPING.md#a-s3-01), [A-S4-01](../TASK-MAPPING.md#a-s4-01), [A-S4-02](../TASK-MAPPING.md#a-s4-02), [A-S6-01](../TASK-MAPPING.md#a-s6-01), [A-S8-01](../TASK-MAPPING.md#a-s8-01), [A-S8-05](../TASK-MAPPING.md#a-s8-05), [B-S1-07](../TASK-MAPPING.md#b-s1-07), [B-S3-02](../TASK-MAPPING.md#b-s3-02), [B-S7-01](../TASK-MAPPING.md#b-s7-01), [C-S4-07](../TASK-MAPPING.md#c-s4-07), [C-S8-03](../TASK-MAPPING.md#c-s8-03)

## 3. Business workflow & rules

1. Thiết kế event contract sớm để consumer làm song song.
2. Đọc canonical event từ Station/Sort/Seal/Transfer/Hub/Delivery.
3. Hiển thị public view đã lọc PII và private timeline theo scope.
4. Gửi thông báo trạng thái cơ bản từ event thật.

**Ràng buộc hành vi:** No result phân biệt lỗi mạng; sắp xếp theo contract; dedupe event và không vượt visibility.

**Data invariants:** Tracking projection/event refs, source event ID unique, notification delivery state; index shipment/time, privacy fields allowlist; booking price immutable.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Public / Tracking; Customer / Shipment Timeline; Merchant / Tracking. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUS-05 — Theo dõi vận đơn](../wireframes/CUS-05.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Public Tracking có ô mã, kết quả tối giản, no-result; private Shipment timeline có trạng thái, thời gian, địa điểm theo quyền, parcel detail và notification; loading/error, mốc tương lai không ghi đã hoàn thành.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Theo dõi vận đơn | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Public tracking: tối giản/redacted; private: parcel timeline và notifications theo policy |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; No result phân biệt lỗi mạng; sắp xếp theo contract; dedupe event và không vượt visibility |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Mã vận đơn / tìm kiếm | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Trạng thái hiện tại | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Timeline sự kiện thật | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Chi tiết kiện theo quyền | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Tra cứu | CTA chính | No result phân biệt lỗi mạng; sắp xếp theo contract; dedupe event và không vượt visibility |
| Xem chi tiết đơn | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không thêm mốc tương lai như đã xong; không hiển thị PII public; không map GPS giả. Mọi biến thể phải giữ được thao tác chính và điều kiện: No result phân biệt lỗi mạng; sắp xếp theo contract; dedupe event và không vượt visibility. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET public redacted tracking và scoped private timeline; consume canonical events từ producer, dedup/order theo contract, xử lý delayed events; notification idempotent, không ghi business lifecycle từ UI.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | No result phân biệt lỗi mạng; sắp xếp theo contract; dedupe event và không vượt visibility |
| Transaction / retry | Tracking projection/event refs, source event ID unique, notification delivery state; index shipment/time, privacy fields allowlist; booking price immutable. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Tracking projection/event refs, source event ID unique, notification delivery state; index shipment/time, privacy fields allowlist; booking price immutable.

**Tiêu chí read-back riêng:** Timeline khớp canonical events, không duplicate, đúng owner; notification chỉ gửi một lần theo policy.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Tracking read model
- event adapters
- notifications

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/009-tracking-event-core-public-lookup/spec.md) · [spec.md](../../../specs/028-notifications-analytics-sla/spec.md); reuse: [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java) · [ShipmentHandling.tsx](../../../app/frontend/web/src/customer/ShipmentHandling.tsx) · [BusinessShipmentTabs.tsx](../../../app/frontend/web/src/customer/BusinessShipmentTabs.tsx). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java) · [ShipmentHandling.tsx](../../../app/frontend/web/src/customer/ShipmentHandling.tsx) · [BusinessShipmentTabs.tsx](../../../app/frontend/web/src/customer/BusinessShipmentTabs.tsx); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**CUS-05.f current binding (04/12/2026, implementation/acceptance pending):**
[Exact API](../../../contracts/openapi/public-tracking.yaml): anonymous POST
`/api/v1/public/tracking/lookup` accepts only `{reference}`; private current owner
or Business Org/facility reader GETs `.../shipments/{id}/tracking-reference`.
Reuse Orders/PilotHandling and public read-only snapshot; new
`JdbcPublicShipmentTracking`/`PublicShipmentTrackingHttp` return an explicit minimal
allowlist. `/tracking` and authorized Shipment Detail share links use independent
APT references, no AP-SIM/internal-UUID fallback. Existing label/barcode/menu and
proof sanitization stay intact; only exact public APT fragment is retained for
share/reload, never an Identity proof. Current source exposes Booking/Station only,
not future transit/delivery. Edge quota60/min burst10 applies only lookup; test
real edge behavior before acceptance. Default-off
`SHIPPING_PILOT_PUBLIC_TRACKING_ENABLED`; migration NamV62 follows coordinated
OPS07V61. No shared-target migration or genuine E2E PASS yet. Public reference
adds no privilege; separate Owner-approved V63 adds only the notice ACL below.
Source: Orders `PublicShipmentTracking` port/adapter, Workflow controllers,
`PublicTracking.tsx`/`PublicTrackingShare.tsx`; existing `client.ts` accepts canonical
Station grammar instead of three synthetic code literals. Scoped tests do not
replace genuine producer/privacy/runtime/PG/read-back/CI/merge DoD.

Notification binding: Owner-approved `OWNER-CUS05F-NOTICE-LOCAL-20261204`,
[Spec028 exact scope](../../../specs/028-notifications-analytics-sla/design.md#shipment-in-app-persistence).
V63 adds one metadata table; existing runtime SELECT/INSERT and exactly six mutable
columns, no DELETE/table-wide UPDATE/SDEF/role/member. `ShipmentNotices` and owning
`JdbcShipmentNotices` implement dedup/retry/state/inbox/read persistence under
current owning admission and the same physical transaction. The storage is not
registered as a source/worker bean until real source/recipient ports are verified.
The HTTP/UX consumer boundary below fails closed while that provider is absent.
PG fixtures test storage, state, authorization callbacks and rollback; they never
constitute genuine source or live Identity proof. Read/write/unread UX/HTTP source
is implemented below; durable source replay and genuine cross-portal acceptance
remain mandatory.
Actual tests/branch/publication status are recorded only in the Task Directory
[04/12 evidence](../README.md#cus05f-local-20261204).

Notification HTTP/UX continuation: [exact consumer API](../../../contracts/openapi/shipment-notices.yaml)
uses existing Customer admission at `customer/shipment-notices` and current
Business initial Owner at `merchant-organizations/{org}/shipment-notices`:
GET list/page20, unread-count and capability; body-free POST `{noticeId}/read`
follows the existing natural-idempotent action-notice pattern with current CSRF.
No client actor/role/resource-scope fields. Capability SOURCE_NOT_READY is an
explicit readiness result, not inbox success/count0; list/count/read stay503 until
genuine source integration is configured. Shared core alone cannot enable it.
Scope-bound DTOs, source/read rechecks, approved recipient and existing Portal
routes/menus remain mandatory. These are consumer implementation details under
the existing approval, not a new source/Identity bridge or activation authority.

**M3 owning support (04/12):** Additive [StationParcelReads.labels](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/StationParcelReads.java)
and [JdbcStationParcelReads](../../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcStationParcelReads.java)
prepare immutable Parcel/Shipment/barcode only, exact <=100 distinct bindings,
actual physical/current held rechecks and whole-read denial. Existing get/resolve
remain unchanged; no runtime caller/authority is added. See [bounded contract](../../../specs/009-tracking-event-core-public-lookup/design.md#immutable-labels-follow-up--04122026).
Targeted `StationParcelReadsTests,StationParcelRoutingReadsTests` 13/13 and
`ArchitectureTests,ArchitectureNegativeFixtureTests` 24/24 PASS; report inventory
adds both cases without removing old assertions/skips. Genuine post-handover
Driver/destination integration still requires the effective native physical
contract/issued current-holder proof and same-target acceptance.

**Recorded-receipt owning support (04/12):** Separate `RecordedAccess` and
`recordedLabels` return the same three immutable label fields for exact own
original actor/key/receipt/Seal bindings. Same physical READ_COMMITTED resource,
current original OPS/action/site and exact recorded binding before/after read;
no current-held reinterpretation or other-actor enumeration. No new caller,
bean/HTTP/DB privilege or runtime activation. [Owning contract](../../../specs/009-tracking-event-core-public-lookup/design.md#recorded-receipt-labels--04122026).
Three new cases RED→GREEN; sixteen parcel/routing and twenty-four architecture
cases PASS, three exact/negative report guards PASS. Genuine live issued producer
proof, required CI/integration and full CUS-05.d acceptance remain pending.

**Existing source / remaining gap:** Có Booking/AT_STATION reads; Sorting/Transfer/Hub/POD/public/notification chỉ mở khi có genuine producer và contract tương ứng.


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
| CUS-05-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo shipment qua CUS-03, thực hiện OPS-03→OPS-08→CUR-04 thật khi sẵn sàng; refresh public/private sau mỗi mốc, so timeline. | Timeline khớp canonical events, không duplicate, đúng owner; notification chỉ gửi một lần theo policy. |
| CUS-05-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | No result phân biệt lỗi mạng; sắp xếp theo contract; dedupe event và không vượt visibility; Không thêm mốc tương lai như đã xong; không hiển thị PII public; không map GPS giả |
| CUS-05-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Timeline khớp canonical events, không duplicate, đúng owner; notification chỉ gửi một lần theo policy. |
| CUS-05-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Timeline khớp canonical events, không duplicate, đúng owner; notification chỉ gửi một lần theo policy; không tạo thêm side effect khi chỉ đọc. |
| CUS-05-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Mã không tồn tại | No-result theo contract; không leak dữ liệu |
| CUS-05-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Event trùng hoặc đến lệch thứ tự | Dedupe và sắp xếp theo contract |
| CUS-05-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Public truy cập PII | Không lộ trường private |
| CUS-05-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Chưa có producer milestone | Không hiển thị milestone hoàn thành |
| CUS-05-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | API lỗi mạng | Error/retry khác no-result |

**Toàn bộ negative coverage gốc cần bảo toàn:** Mã sai, truy cập khác owner, event trùng/đến muộn, source thiếu; không hiển thị mốc giả, public không lộ PII.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Public không lộ địa chỉ/PII.
- [ ] Event đến muộn/trùng không tạo mốc sai.
- [ ] Personal/Business E2E timeline đến DELIVERED.
- [ ] Không tự cập nhật giá gốc.
- [ ] Timeline khớp canonical events, không duplicate, đúng owner; notification chỉ gửi một lần theo policy.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cus-05).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Có thể test fixture trước, full DONE cần producer thật; không dùng UI để tự tạo event.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)


**04/12 indexed retained-source consumer binding:**
[CustomerLinehaulTracking](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CustomerLinehaulTracking.java)
composes current existing Personal/Business owning read with the approved typed
Dispatch per-Shipment source in one actual READ_COMMITTED transaction. Private
metadata only: retained occurrence ID/type/time/site/exact Parcel subset; no
Trip/movement/Driver/receipt/PII/barcode/price. Source causal order is retained,
including clock skew; partial handover is not whole-Shipment transit/Delivery.
No bean/HTTP/UI/worker activation is present in this component preparation.
The current [Spec009 composition contract](../../../specs/009-tracking-event-core-public-lookup/design.md#indexed-retained-source-composition--04122026)
records exact scope. Actual status/evidence remains only in Task Directory.


**OPS08 owning support:** `StationParcelReads.ExpectedTransferAccess` /
`expectedTransferLabels` use a distinct genuine current expected-Trip proof;
three immutable fields, exact bounded membership/order and whole-read denial,
never historical intake as current destination possession. No active caller or
new privilege. Tracking `personalAfter`/`businessAfter` use retained event UUIDs
only after current owning read, leaving source positions internal. Producer,
HTTP/UI, current recipient and genuine runtime/CI/integration remain mandatory.
