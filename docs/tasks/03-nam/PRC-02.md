# [PRC-02] Quote Engine và kiểm tra vùng phục vụ

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `PRC-02` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#prc-02) (nguồn duy nhất) |
| Branch đề xuất | `feature/prc-02` |
| Portal / menu | Public / Estimate, Station Locator; Customer / Quote |
| Dependency tham chiếu (xem increment bên dưới) | [PRC-01.a](../03-nam/PRC-01.md), [OPS-01](../02-hoang/OPS-01.md) |
| Đầu ra được dùng bởi | [OPS-12](../02-hoang/OPS-12.md), [CUS-03](../03-nam/CUS-03.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §18–19 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện quote engine và kiểm tra vùng phục vụ trong phạm vi Public / Estimate, Station Locator; Customer / Quote. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [PRC-01](../03-nam/PRC-01.md), [OPS-01](../02-hoang/OPS-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Guest, Retail Sender, Merchant Operator.

**Không thuộc phạm vi / tránh dư thừa:** Không tự đặt giá hoặc hiện contract private ở Public. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

PRC-02.a — quote/coverage/TTL dựa PRC-01.a, gồm UI và DB quote. .b — kiểm Booking snapshot khi CUS-03 có; CUS-03 cần .a, không chờ .b.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S1-01](../TASK-MAPPING.md#a-s1-01), [A-S3-02](../TASK-MAPPING.md#a-s3-02), [A-S5-01](../TASK-MAPPING.md#a-s5-01), [A-S8-02](../TASK-MAPPING.md#a-s8-02)

## 3. Business workflow & rules

1. Nhận origin/destination, service, số kiện và cân đo.
2. Tính cước từ version tariff/contract.
3. Lưu quote snapshot và TTL theo policy.
4. Hiển thị Station/coverage hợp lệ và lỗi.

**Ràng buộc hành vi:** Tính server theo version thật; CTA Booking chỉ khi quote/coverage hợp lệ; hết hạn tính lại.

**Data invariants:** QuoteSnapshot, rate version, route/service/parcel input, amount/currency, expiry, owner context nếu applicable; decimal precision, immutable snapshot, index expiry/owner.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Public / Estimate, Station Locator; Customer / Quote. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![PRC-02 — Tính cước vận chuyển](../wireframes/PRC-02.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Public Estimate và Customer Quote form origin/destination, service, parcel weight/dimensions, station; kết quả breakdown/currency, TTL và CTA Booking khi hợp lệ; unsupported/expired hiển thị rõ.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Tính cước vận chuyển | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Kết quả: breakdown, currency, thời hạn quote; unsupported/expired state; Public estimate redacted |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Tính server theo version thật; CTA Booking chỉ khi quote/coverage hợp lệ; hết hạn tính lại |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Điểm đi / đến | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Dịch vụ | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Trọng lượng / kích thước kiện | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Station | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Tính cước | CTA chính | Tính server theo version thật; CTA Booking chỉ khi quote/coverage hợp lệ; hết hạn tính lại |
| Tiếp tục tạo đơn | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không tự đặt giá hoặc hiện contract private ở Public. Mọi biến thể phải giữ được thao tác chính và điều kiện: Tính server theo version thật; CTA Booking chỉ khi quote/coverage hợp lệ; hết hạn tính lại. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST estimate/quote từ coverage và tariff reader, validate units/bounds, eligibility, compute amount server, snapshot/TTL, GET scoped quote nếu cần; public response redacted.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Tính server theo version thật; CTA Booking chỉ khi quote/coverage hợp lệ; hết hạn tính lại |
| Transaction / retry | QuoteSnapshot, rate version, route/service/parcel input, amount/currency, expiry, owner context nếu applicable; decimal precision, immutable snapshot, index expiry/owner. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

QuoteSnapshot, rate version, route/service/parcel input, amount/currency, expiry, owner context nếu applicable; decimal precision, immutable snapshot, index expiry/owner.

**Tiêu chí read-back riêng:** Quote đúng tariff/version và TTL, không lộ contract riêng, booking dùng đúng snapshot.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Quote service
- coverage client
- pricing form

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/005-pricing-contracts-quotation/spec.md); reuse: [PilotShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PilotShippingHttp.java) · [JdbcPilotQuoteStore.java](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/infrastructure/JdbcPilotQuoteStore.java) · [JdbcBusinessQuotes.java](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/infrastructure/JdbcBusinessQuotes.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [PilotShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PilotShippingHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có owner-scoped pilot quotes/TTL/coverage; public/Guest quote chỉ triển khai nếu actual public contract cho phép.

M0 implementation01/12, branch `feature/prc-02`, based on integrated CUS-01/develop `fafae52` plus Pricing snapshot commits from [PR74](https://github.com/phamquoainam/logistics-capstone-project/pull/74). Public `/quote` now uses real `GET /api/v1/public/shipping/catalog` and `POST /api/v1/public/shipping/estimates`: [OpenAPI](../../../contracts/openapi/public-shipping-estimates.yaml). Source: [PublicEstimate.tsx](../../../app/frontend/web/src/customer/PublicEstimate.tsx), [PublicShippingHttp](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PublicShippingHttp.java), [read-only composition](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PublicShippingConfiguration.java), [existing Pricing engine consumer](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/application/PilotEstimateApplication.java). Coverage uses Merchant's approved synthetic catalog public port; no private Ops SQL or fake Customer context. No new table, migration, issuer or privileged grant.

Input contains route codes, ordinary-goods attestation and integer parcel measurements only. Reject amount/owner/Org/contract/quote fields, unsupported routes, invalid bounds and excess parcels; enforce current tariff `maxParcels`, preserving D1 five-parcel pilot ceiling. Require HTTPS and exact same-Origin for POST, strict4096-byte JSON/duplicate-field/query checks, no-store. Computation joins an externally composed, enforced read-only PG transaction. Response `PUBLIC_ESTIMATE` has no Quote/owner/contract ID and `bookingAllowed:false`. Authenticated Booking still requires a separate owner-bound Quote. Merchant prices, Station Walk-in, Personal/Business menus/routes and existing shipping features are unchanged.

Local evidence: four new PG18 cases PASS for public computation/no business writes, privacy/input/bounds (including6 parcels denied), TLS/Origin/method boundary and disabled/production fail-closed. Four isolated UI cases PASS for unavailable/retry, malformed result/input preservation, expiry/stale result and timeout; these fixtures are not full-stack evidence. Genuine Compose `nam-m0-cus01` HTTPS15443/PG18: [runtime helper](../../../app/frontend/web/runtime-tests/prc-02.mjs)12/12 PASS at1440×900 and390×844, including2 parcels→59000VND, reload, keyboard, unsupported route/weight/private fields/Guest Booking denial. Read-only before/after confirms Quote1→1, Shipment1→1, obligation1→1, tariff1→1, contract0→0 (existing synthetic cohort; no new business rows). Screenshots reviewed locally, no CI browser artifact upload. Initial keyboard test attempted focus on a disabled destination after reload; corrected test prerequisite, preserving assertions. Runtime review also corrected checkbox flex direction and timer floating-point overshoot; UI tests4/4 and real browser12/12 PASS afterward. Redocly strict lint0 errors/warnings/ignored; Ajv validates actual request/catalog/estimate/error and denies private-field input.

M0 increment PRC-02.a accepted02/12 on actual develop `a448dd9aac355300d2c535c512cd8f2bd20917c3`: PR75 exact3a4 all required CI/Compose PASS (PG1455/5 allowed skips; H2842/17), merged/tested tree identical. Actual develop rebuilt healthy; public browser12/12 desktop/mobile, HTTPS schema/privacy5/5 and read-only PG before/after3Quotes/3Shipments/3UNPAID obligations/1tariff/0contracts PASS. Reuse compatible existing Personal/Business owner-bound Quote/coverage/TTL and contract/privacy tests verified in the full exact-head PG inventory. This closes only M0 .a; parent and .b M1 acceptance remain separate. Status publication SYNC_PENDING on the next existing publisher change-set. PRC-01.a R28 publication needs genuine IAM producer and draft/publish runtime; this does not block consuming the existing approved tariff/coverage reader. Full parent/M0 not DONE merely from this scoped evidence. Source snapshots/commands and final integrated SHA are recorded in the PR and Task Directory row, not a second status board.

M0 assessment01/12 trên `0d98278`: private pilot Quote/TTL/coverage đã có. Nam đã chấp thuận [bốn quyết định nghiệp vụ M0](PRC-01.md#m0-pricing-decisions): Guest public estimate redacted, authenticated owner-bound Quote cho Booking, snapshot cũ còn TTL và R28 scoped publication. Triển khai theo [canonical amendment](../../decisions/shipping-policy-v1-owner-packet.md#m0-pricing-amendment--owner-nam-accepted-2026-12-01), giữ current entitlement/eligibility, ownership/expiry và không lộ giá Merchant. Không gọi private-pilot PASS là full PRC-02.a PASS. Hoàng cung cấp Network/IAM outputs, Nam sở hữu Pricing consumer; không đợi toàn bộ OPS-01 parent khi read contract đã hợp lệ. Không thay đổi Station Walk-in hoặc coi approval là runtime evidence.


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
| PRC-02-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Dùng tariff test có expected amount đã tính độc lập, nhập 2 kiện trên Public/Customer, xem kết quả; thử quote Business, hết hạn và booking. | Quote đúng tariff/version và TTL, không lộ contract riêng, booking dùng đúng snapshot. |
| PRC-02-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Tính server theo version thật; CTA Booking chỉ khi quote/coverage hợp lệ; hết hạn tính lại; Không tự đặt giá hoặc hiện contract private ở Public |
| PRC-02-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Quote đúng tariff/version và TTL, không lộ contract riêng, booking dùng đúng snapshot. |
| PRC-02-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Quote đúng tariff/version và TTL, không lộ contract riêng, booking dùng đúng snapshot; không tạo thêm side effect khi chỉ đọc. |
| PRC-02-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Route không hỗ trợ | Không tạo quote hợp lệ |
| PRC-02-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Weight/dimension sai | Lỗi field/backend |
| PRC-02-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Quote hết hạn | Không booking bằng quote cũ |
| PRC-02-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Client sửa amount | Tính và kiểm server |
| PRC-02-N05 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Public yêu cầu private contract | Không lộ giá riêng |

**Toàn bộ negative coverage gốc cần bảo toàn:** Route unsupported, weight sai, expired quote, client sửa amount, public yêu cầu contract private; reject.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Giá đúng test matrix.
- [ ] Quote hết hạn không dùng book.
- [ ] Route unsupported bị từ chối.
- [ ] Guest quote chỉ trả dữ liệu công khai.
- [ ] Quote đúng tariff/version và TTL, không lộ contract riêng, booking dùng đúng snapshot.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#prc-02).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Public estimate không phải booking confirmation; không hard-code phí trong UI.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
