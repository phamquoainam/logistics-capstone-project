# [ADM-01] Admin Dashboard, Audit, SLA và Platform Health

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `ADM-01` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★☆☆ |
| Mức độ ưu tiên | P2 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#adm-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/adm-01` |
| Portal / menu | Admin / Overview, Audit, Platform, Risk; Operations / SLA |
| Dependency tham chiếu (xem increment bên dưới) | [IAM-02](../02-hoang/IAM-02.md), [OPS-08](../02-hoang/OPS-08.md), [FIN-04](../03-nam/FIN-04.md) |
| Đầu ra được dùng bởi | Nghiệm thu milestone tương ứng |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §13, §36–37 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

<a id="release-v1"></a>
### [Phạm vi v1.0](../README.md#release-v1) · REDUCED_SCOPE

Giữ dashboard thật, Shipment metrics, Merchant Queue, Network, Finance theo quyền,
Audit, Platform Health, filters và drill-down có kiểm quyền. Giữ xử lý tác vụ lỗi
theo FR-AD03. Bảo toàn chín menu cha. Hoãn phân tích nâng cao, dự báo, chấm điểm
rủi ro nâng cao và tự động hóa SLA phức tạp.

Các tiêu chí bên dưới giữ đầy đủ backlog. Áp dụng Full DoD cho phần giữ lại.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện admin dashboard, audit, sla và platform health trong phạm vi Admin / Overview, Audit, Platform, Risk; Operations / SLA. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [IAM-02](../02-hoang/IAM-02.md), [OPS-08](../02-hoang/OPS-08.md), [FIN-04](../03-nam/FIN-04.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Business Admin, Platform Admin, Auditor, Risk, IT theo quyền.

**Không thuộc phạm vi / tránh dư thừa:** Không dựng chart khi thiếu nguồn; không dùng UNPAID làm doanh thu; không hiện widget kỹ thuật trái role. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Tách theo output khi cần: .a Dashboard số liệu có nguồn; .b Audit Explorer; .c SLA/Risk theo policy; .d Platform Health. Mỗi increment có nguồn riêng; không dựng placeholder widgets cho producer chưa có.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S4-02](../TASK-MAPPING.md#a-s4-02)

## 3. Business workflow & rules

1. Tổng hợp KPI từ nguồn thật theo scope.
2. Drill-through shipment/custody/finance references.
3. Hiển thị health/logs/job status có thật.
4. Risk case đọc hoặc xử lý theo policy, SLA versioned.

**Ràng buộc hành vi:** Chỉ KPI phục vụ quyết định và có nguồn; unavailable thay vì 0 giả; drill-through khớp số liệu.

**Data invariants:** Read models từ shipment/custody/finance/audit/health; metric version/source refs; risk case nếu có policy, audit append-only, index scope/time; không sửa ledger khi đọc KPI.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Admin / Overview, Audit, Platform, Risk; Operations / SLA. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![ADM-01 — Giám sát hệ thống](../wireframes/ADM-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Dashboard filter thời gian/site, KPI nguồn thật và freshness, drill-through; Audit list/detail chỉ đọc; Health có trạng thái jobs/services thực; Risk Case và SLA theo policy; không dùng số ảo khi thiếu nguồn.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Giám sát hệ thống | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Audit Explorer: actor/action/time/record; Health: service/job trạng thái thật; SLA/Risk Case theo policy |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ KPI phục vụ quyết định và có nguồn; unavailable thay vì 0 giả; drill-through khớp số liệu |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Thời gian | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Facility | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Nhóm chỉ số | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Chỉ số / nguồn | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Giá trị | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Độ mới | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Phạm vi | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Drill-through | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Xem bản ghi | CTA / row action | Chỉ KPI phục vụ quyết định và có nguồn; unavailable thay vì 0 giả; drill-through khớp số liệu |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không dựng chart khi thiếu nguồn; không dùng UNPAID làm doanh thu; không hiện widget kỹ thuật trái role. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ KPI phục vụ quyết định và có nguồn; unavailable thay vì 0 giả; drill-through khớp số liệu. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET scoped KPI/audit/health/SLA, case actions chỉ nếu được phép; thống nhất metric numerator/denominator, source/timezone; phân quyền technical widgets; no fabricated revenue.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ KPI phục vụ quyết định và có nguồn; unavailable thay vì 0 giả; drill-through khớp số liệu |
| Transaction / retry | Read models từ shipment/custody/finance/audit/health; metric version/source refs; risk case nếu có policy, audit append-only, index scope/time; không sửa ledger khi đọc KPI. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Read models từ shipment/custody/finance/audit/health; metric version/source refs; risk case nếu có policy, audit append-only, index scope/time; không sửa ledger khi đọc KPI.

**Tiêu chí read-back riêng:** KPI đối chiếu query nguồn đúng, không double-count; filter và drill-through cùng scope; DB read-only trừ case command hợp lệ.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Admin projections
- audit reader
- health metrics

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/027-platform-admin-audit-governance/spec.md) · [spec.md](../../../specs/026-risk-fraud-compliance/spec.md) · [spec.md](../../../specs/028-notifications-analytics-sla/spec.md); reuse: [AdminDashboardHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/AdminDashboardHttp.java) · [DashboardV2.tsx](../../../app/frontend/web/src/admin/DashboardV2.tsx) · [AdminApp.tsx](../../../app/frontend/web/src/admin/AdminApp.tsx). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [AdminDashboardHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/AdminDashboardHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có Dashboard/Audit/Health reads; từng metric cần nguồn thật. Task Directory ADM-01 không đổi taxonomy9menu/ADM-01…23 của Portal.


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
| ADM-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo dữ liệu thật từ Booking/Intake/Finance test; mở dashboard theo từng role, filter, drill-through và đối chiếu counts; mở health. | KPI đối chiếu query nguồn đúng, không double-count; filter và drill-through cùng scope; DB read-only trừ case command hợp lệ. |
| ADM-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ KPI phục vụ quyết định và có nguồn; unavailable thay vì 0 giả; drill-through khớp số liệu; Không dựng chart khi thiếu nguồn; không dùng UNPAID làm doanh thu; không hiện widget kỹ thuật trái role |
| ADM-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | KPI đối chiếu query nguồn đúng, không double-count; filter và drill-through cùng scope; DB read-only trừ case command hợp lệ. |
| ADM-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | KPI đối chiếu query nguồn đúng, không double-count; filter và drill-through cùng scope; DB read-only trừ case command hợp lệ; không tạo thêm side effect khi chỉ đọc. |
| ADM-01-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Role sai xem logs/PII | Widget/endpoint không lộ dữ liệu |
| ADM-01-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | UNPAID charges | Không tính thành doanh thu đã thu |
| ADM-01-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Nguồn stale hoặc chưa có | Hiện freshness/unavailable, không 0 giả |
| ADM-01-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Không có dữ liệu trong filter | Empty state và drill-through cùng phạm vi |

**Toàn bộ negative coverage gốc cần bảo toàn:** Role sai xem logs/PII, số UNPAID, stale source, empty data; hiện unavailable/empty đúng thay vì fake KPI.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Auditor chỉ đọc.
- [ ] KPI không double count hoặc coi UNPAID là revenue.
- [ ] Health không giả success.
- [ ] Drill-through đúng scope.
- [ ] KPI đối chiếu query nguồn đúng, không double-count; filter và drill-through cùng scope; DB read-only trừ case command hợp lệ.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#adm-01).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Chỉ triển khai hành động risk đã rõ policy; không gom mọi role vào Super Admin.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
