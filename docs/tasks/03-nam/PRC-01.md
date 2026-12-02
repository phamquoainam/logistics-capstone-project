# [PRC-01] Service Catalog, Tariff và Contract Rates

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `PRC-01` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#prc-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/prc-01` |
| Portal / menu | Finance / Pricing, Tariffs, Contracts; Admin / Services |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-01](../02-hoang/OPS-01.md), [IAM-02](../02-hoang/IAM-02.md) |
| Đầu ra được dùng bởi | [FIN-06](../03-nam/FIN-06.md), [MER-02](../03-nam/MER-02.md), [PRC-02](../03-nam/PRC-02.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §18–19, §12 R25–26 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện service catalog, tariff và contract rates trong phạm vi Finance / Pricing, Tariffs, Contracts; Admin / Services. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-01](../02-hoang/OPS-01.md), [IAM-02](../02-hoang/IAM-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Pricing/Billing Admin, Sales, Business Admin.

**Không thuộc phạm vi / tránh dư thừa:** Không show chart giá không giúp publish; không sửa published version. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

PRC-01.a — catalog/tariff publish và reader contract test, không chờ PRC-02; .b — quote/booking snapshot read-back sau PRC-02/CUS-03. PRC-02 cần .a; nghiệm thu xuyên module ở milestone.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S3-02](../TASK-MAPPING.md#a-s3-02), [A-S7-02](../TASK-MAPPING.md#a-s7-02)

## 3. Business workflow & rules

1. Quản lý service, zone, weight rule, phụ phí và hợp đồng theo phiên bản.
2. Kiểm tra effective-date và xung đột.
3. Publish giá theo quyền và chính sách.
4. Cung cấp reader cho Quote.

**Ràng buộc hành vi:** Validate overlap/decimal/currency; publish theo quyền; snapshot cũ bất biến.

**Data invariants:** Service, TariffVersion, RateRule, ContractRate, effective range, audit; FK route/service/merchant; constrain overlap theo policy, decimal money, immutable published version.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Finance / Pricing, Tariffs, Contracts; Admin / Services. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![PRC-01 — Bảng giá & hợp đồng](../wireframes/PRC-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Catalog/Tariff list có service, zone, weight band, surcharge, version/effective dates; edit draft, validate overlap, preview, publish theo quyền; Contract Rate detail theo Merchant, lịch sử version.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Bảng giá & hợp đồng | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Rate editor: weight bands/surcharge/effective dates; preview/publish; contract rate detail và version history |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Validate overlap/decimal/currency; publish theo quyền; snapshot cũ bất biến |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Dịch vụ | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Vùng | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Phiên bản | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Hiệu lực | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Bảng giá | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Vùng / dịch vụ | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Phiên bản | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Hiệu lực | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Tạo bản nháp | CTA / row action | Validate overlap/decimal/currency; publish theo quyền; snapshot cũ bất biến |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không show chart giá không giúp publish; không sửa published version. Mọi biến thể phải giữ được thao tác chính và điều kiện: Validate overlap/decimal/currency; publish theo quyền; snapshot cũ bất biến. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET/POST/PATCH service/rate draft và publish theo business policy; validate coverage, decimal currency, bands/effective dates, overlap; reader resolve version theo quote context; không đổi snapshot cũ.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Validate overlap/decimal/currency; publish theo quyền; snapshot cũ bất biến |
| Transaction / retry | Service, TariffVersion, RateRule, ContractRate, effective range, audit; FK route/service/merchant; constrain overlap theo policy, decimal money, immutable published version. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Service, TariffVersion, RateRule, ContractRate, effective range, audit; FK route/service/merchant; constrain overlap theo policy, decimal money, immutable published version.

**Tiêu chí read-back riêng:** Version có hiệu lực đúng, old booking amount unchanged, quote reader chọn đúng rule.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Pricing policy
- tariff versions
- commercial web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/004-address-coverage-service-catalog/spec.md) · [spec.md](../../../specs/005-pricing-contracts-quotation/spec.md); reuse: [RoadTariffCalculation.java](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/domain/RoadTariffCalculation.java) · [PilotPricingConfiguration.java](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/PilotPricingConfiguration.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [RoadTariffCalculation.java](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/domain/RoadTariffCalculation.java) · [PilotPricingConfiguration.java](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/PilotPricingConfiguration.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có ROAD_STANDARD pilot; không coi full service/tariff publish/contract-rate management đã đạt.

<a id="m0-pricing-decisions"></a>
### M0 business decisions — Owner Nam APPROVED 01/12/2026

Assessment01/12 trên develop `0d98278`: đã có bốn tuyến `ARGO-SIM-COVERAGE-1`, quote reader và công thức D3; chưa có tariff draft/publish API, current R28 publication capability hoặc Public Guest estimate contract. Đây không phải yêu cầu phục hồi L1/L2/L3/reviewer. Lean cho Nam tự thiết kế API/DDL trong domain sau khi business/security scope rõ; không tự suy ra authority mới từ Task Pack.

Nam đã chấp thuận cả bốn điểm dưới đây trong phiên thực thi M0. Canonical decision: [M0 pricing amendment](../../decisions/shipping-policy-v1-owner-packet.md#m0-pricing-amendment--owner-nam-accepted-2026-12-01). Quyết định cho phép triển khai trong scope; không tự chứng minh runtime/DoD đã đạt.

1. R28 Pricing/Billing Administrator được tạo draft và publish tariff trong scope LOCAL/TEST được cấp; R29 Sales chỉ đề xuất, không publish. Identity/IAM phải cung cấp current capability/scope và revoke semantics thật; không cấp quyền từ role label hoặc tự thêm grant cho tài khoản Customer.
2. Giữ ROAD_STANDARD, bốn tuyến mô phỏng và công thức/giới hạn D1/D3 đã được Owner chấp thuận; không thêm COD, thuế, surcharge, coverage thật hoặc commercial payment. Catalog/phiên bản mới có UTC effectivity, tối đa một giá áp dụng theo route/service; supersession append-only, không sửa published values hay Booking snapshots.
3. Quote đã phát hành và còn TTL tiếp tục dùng snapshot cũ; chỉ quote mới lấy tariff mới. Sửa current-version recheck tương ứng, giữ ownership, expiry, current entitlement/eligibility, draft/contract binding và business invariants.
4. Public Guest chỉ xem estimate đã redacted theo tariff public; không trả Merchant contract, identity hoặc quote dùng Booking. Muốn Booking phải đăng nhập và tạo owner-bound quote theo contract hiện hành; không anonymous Shipment.

Các quyết định trên đã được Owner chấp thuận; không yêu cầu lại approval nghiệp vụ này. Căn cứ: Spec005 BC-002/131/319–328, [bounded pilot approval](../../decisions/br13-local-pilot-01.md), [shipping policy](../../decisions/shipping-policy-v1-owner-packet.md) D1/D3 và amendment M0, [business variants](../../decisions/business-shipping-owner-variants.md). Giữ quyền R25 và RBAC/delegation/SoD hiện hành; R28/R29 không tự được cấp quyền từ nhãn trong Task Pack. Bốn tuyến/giới hạn D1/D3 chỉ là pilot policy, không là giới hạn vĩnh viễn.

Technical producer decision02/12: Owner Nam explicitly approved Hoang's [PR76 exact84a0844](https://github.com/phamquoainam/logistics-capstone-project/pull/76), recorded in [decision7319844795](https://github.com/phamquoainam/logistics-capstone-project/pull/76#issuecomment-7319844795). Permit isolated PRICING Staff purpose and exact canonical service/dataset/route TARIFF_PROPOSE/DRAFT/PUBLISH in LOCAL/TEST, reusing existing Identity issuer/key/auth/invitation/session engines. Hoang implements the genuine producer, R28-A01..A05 and bounded directly related ADR-0009/0019/0021 amendments; Nam owns Pricing mutation and Workflow consumer mapping. Preserve purpose separation, R28/R29/R25/delegation/SoD, default-deny/current permission/version/expiry/revoke and atomic audit/receipt/replay/rollback. No independent Portal/Identity System, Production activation or permanent pilot limits. Approval authorizes scoped implementation; it is not implemented authority, genuine publication evidence or IAM-02/PRC-01.a/M0 DONE. For a service-wide pilot tariff, verify all affected canonical route scopes rather than one route grant.

Nam triển khai publication/reader trong Pricing theo quyết định đã được chấp thuận; dùng public Network readers đã có, không đợi OPS-01 parent DONE và không sửa registry private SQL. Hoàng là dependency producer cho current IAM publication capability hiện chưa có. Acceptance: wrong/revoked scope deny, UTC boundary/overlap/concurrent publication, immutable history, snapshot/TTL, actual publish→quote và PG18 rollback; không cần vòng review hành chính mới.

Implementation01/12, branch `feature/prc-01`, base `8aa7d9f`: historical tariff lookup at issuance; new Personal Quote selects latest effective ROAD_STANDARD tariff, tie fails closed; new Business Quotes keep the active Organization contract tariff instead of following unrelated public supersession; Personal/Business consumption validates original fee lines/total/tax/TTL. Keeps current owner/Org/facility/contract/draft/route checks and UNPAID invariant. No migration, publisher grant, UI/menu removal or production activation. `PilotQuoteSnapshotTests`5/5 + `RoadTariffCalculationTests`2/2; Architecture23/23; focused PG18 runs6/6 +5/5 +5/5 (overlapping regression cases, not16 unique cases) including supersession→old Quote Booking, owner denial, TTL, Finance rollback and Business denial. The supersession PG fixture inserts a version as test owner only; **not genuine R28 publication evidence**. Compose Backend rebuilt with matching mail/scanner network namespace; real HTTPS Booking consumer six cases PASS and read-only PostgreSQL obligation/Shipment/two Parcels/receipt/audit counts PASS. Reader correction PR74 exactf243 required CI/Compose PASS and normal-merged develop34f92e0. PG18 1451 PASS/5 allowed skips; H2 recovery842 PASS/17 allowed skips after distribution HTTP download failure before tests. Actual develop34f rebuilt healthy: genuine HTTPS consumer6/6 and scoped read-only PG obligation/Shipment/two Parcels/receipt/audit PASS, reference048988f1-2f99-48fc-b05f-92b99d65311e. Draft/publish remains incomplete; no R28 actor/publication acceptance claimed.


Consumer implementation02/12, branch `feature/prc-01-publisher`, actual develop base34f92e0: [TariffPublications](../../../app/backend/src/main/java/com/elogistic/backend/pricing/api/TariffPublications.java), [application](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/application/TariffPublicationApplication.java) and [storage port](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/application/port/TariffPublicationStore.java). Owner-approved [PR76 decision](https://github.com/phamquoainam/logistics-capstone-project/pull/76#issuecomment-7319844795); genuine producer source now exists atd01fd05 but still needs its own required CI/normal merge/integrated acceptance. No repeated approval is needed.

Core implements immutable draft versions, UTC/microsecond effectivity without backdating, exact actor/key/operation/target/original-version receipts, append-only publication intent, current permission checks before disclosure/replay and after work, default-disabled LOCAL/TEST admission, all affected route scopes for global tariff, and protected preview audit. Preview reuses the existing integer ROAD_STANDARD engine; formula/limits/TTL/tax remain server policy. Technical safe-integer/overflow checks do not define a new rate or payment policy. Workflow will adapt the genuine Identity callback; Pricing imports no Identity internal classes and no new broad architecture permission is introduced.

Merchant's [PilotCoverage](../../../app/backend/src/main/java/com/elogistic/backend/merchant/api/customer/PilotCoverage.java) adds owner-public `publicationCatalog`/`publicationScopeExists`: only approved public simulation resource facts, exact physically bound write transaction and LOCAL/TEST. This predicate does not authenticate, issue grants or prove publication. Anonymous read-only estimate contract stays separate. No private Ops SQL, migration or privilege added. Local core14/14 and unchanged Architecture23/23 PASS, with existing calculator/snapshot7/7 PASS; new resource predicate plus existing Personal/Business snapshot PG regressions3/3 PASS. Storage/authority doubles are unit preparation only. An initial duplicate declaration compile failure ran0 tests, was corrected, and is not counted PASS.

Remaining own work: physical persistence/atomic audit+receipt adapter, migration coordination, Workflow/HTTP/OpenAPI and usable Pricing UI, real publisher/negative/rollback/race acceptance. No runtime bean/HTTP route or fake authority provider is registered by this core increment. Genuine publish→new Quote→historical Quote and full PRC-01.a DoD remain unproven; task/increment are not DONE. CUS-01 and FIN-01.a evidence already accepted is reused.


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
| PRC-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo draft tariff test cho tuyến A→B và publish, tạo quote; publish version mới, tạo quote mới; mở booking cũ so snapshot. | Version có hiệu lực đúng, old booking amount unchanged, quote reader chọn đúng rule. |
| PRC-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Validate overlap/decimal/currency; publish theo quyền; snapshot cũ bất biến; Không show chart giá không giúp publish; không sửa published version |
| PRC-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Version có hiệu lực đúng, old booking amount unchanged, quote reader chọn đúng rule. |
| PRC-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Version có hiệu lực đúng, old booking amount unchanged, quote reader chọn đúng rule; không tạo thêm side effect khi chỉ đọc. |
| PRC-01-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Rate band overlap | Từ chối theo pricing policy |
| PRC-01-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Ngày hiệu lực sai | Không publish |
| PRC-01-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Role sai publish | Từ chối |
| PRC-01-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thiếu route/service hợp lệ | Không publish rule không dùng được |
| PRC-01-N05 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sửa published version | Giữ immutable snapshot |

**Toàn bộ negative coverage gốc cần bảo toàn:** Overlap, ngày sai, role sai publish, thiếu route; từ chối, không sửa version đã chốt.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Không có hai giá hiệu lực mâu thuẫn.
- [ ] Wrong scope không publish.
- [ ] Booking cũ dùng snapshot cũ.
- [ ] Version có hiệu lực đúng, old booking amount unchanged, quote reader chọn đúng rule.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#prc-01).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Network sở hữu route, Pricing sở hữu tariff; không tự suy diễn discount hoặc COD policy.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)


M0 publisher implementation02/12: source `8db2640`, combined producer `b09f2f9` on `feature/prc-01-publisher`. Actual UI [PricingApp](../../../app/frontend/web/src/customer/PricingApp.tsx) at `/finance/pricing`, reusing [Staff client](../../../app/frontend/web/src/customer/staff-client.ts) and Internal shell; existing Personal/Business menus unchanged. Actual strict [OpenAPI](../../../contracts/openapi/pricing-tariff-publication.yaml): GET/POST tariffs, GET/PATCH tariff detail, POST saved preview/publication, GET actor-bound operation receipt; current PRICING DRAFT/PUBLISH on every affected canonical route. [Workflow bridge](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PricingPublicationExecution.java) binds genuine Identity physical callback to [Pricing adapter](../../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/infrastructure/JdbcTariffPublicationStore.java). [V55](../../../app/backend/src/main/resources/db/migration/V55__scoped_tariff_drafts_and_publications.sql) preserves SELECT/EXECUTE-only runtime/NOLOGIN writer/append-only audit and history. Local genuine Compose UI/SMTP/R28→publish→new Quote→historical Quote Booking and read-only PG/revocation evidence: [single checkpoint](../README.md#m0-nam-20261201). Scoped .a remains TESTING pending required CI/merge/postmerge; full parent/contract-rate administration not inferred complete. No duplicate approval framework or historical migration rewrite.
