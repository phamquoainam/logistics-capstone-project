# [FIN-06] Billing, công nợ và điều chỉnh phí

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `FIN-06` |
| Nhóm công việc | Customer, Commercial & Finance |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#fin-06) (nguồn duy nhất) |
| Branch đề xuất | `feature/fin-06` |
| Portal / menu | Finance / Billing, Adjustments; Merchant / Invoices |
| Dependency tham chiếu (xem increment bên dưới) | [FIN-01.a](../03-nam/FIN-01.md), [PRC-01.a](../03-nam/PRC-01.md), [CUS-03](../03-nam/CUS-03.md) |
| Đầu ra được dùng bởi | [SUP-02](../03-nam/SUP-02.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §31, §43 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

<a id="release-v1"></a>
### [Phạm vi v1.0](../README.md#release-v1) · DEFERRED_TO_V1.1

Giữ cước, khấu trừ, hoàn cước, điều chỉnh và lịch sử bắt buộc theo FIN-01, FIN-05
và FR-F04 trong v1.0. Hoãn billing nâng cao, tín dụng, công nợ và quản lý hóa đơn.

Ca E chỉ hiển thị [phần cước trong quyết toán theo DEC-19](../../../specs/019-cod-reconciliation-merchant-settlement/spec.md#freight-discharge)
tại Finance → Đối soát COD. Dùng `SettlementFreight` với dự tính hoặc lịch sử
đã xác minh của FIN-05. Đối chiếu trước khi lập, sau duyệt, khi chờ chi,
khi có kết quả và sau tải lại. Không cộng phần này với COD phải trả Merchant
hoặc suy ra tổng công nợ toàn tổ chức.

Các tiêu chí bên dưới giữ đầy đủ backlog. Áp dụng Full DoD cho phần giữ lại.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện billing, công nợ và điều chỉnh phí trong phạm vi Finance / Billing, Adjustments; Merchant / Invoices. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [FIN-01](../03-nam/FIN-01.md), [PRC-01](../03-nam/PRC-01.md), [CUS-03](../03-nam/CUS-03.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Finance, Merchant Finance, Pricing Admin.

**Không thuộc phạm vi / tránh dư thừa:** Không tự phát hành hóa đơn pháp lý hoặc sửa snapshot. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

Finance/ledger/payment owner là Nam theo Member01/Member03 hiện hành; Triết cung cấp Courier UI/collection facts theo contract. Không chuyển quyền ghi Finance chỉ vì Task Pack cũ đặt file dưới thư mục Triết.

**Legacy scope:** [A-S7-02](../TASK-MAPPING.md#a-s7-02), [A-S7-03](../TASK-MAPPING.md#a-s7-03), [A-S7-04](../TASK-MAPPING.md#a-s7-04), [A-S7-06](../TASK-MAPPING.md#a-s7-06)

## 3. Business workflow & rules

1. Tổng hợp charge theo kỳ và contract snapshot.
2. Lập bảng kê, công nợ, chứng từ nội bộ.
3. Điều chỉnh qua record đối ứng và reason.
4. Hiển thị cho Merchant Finance.

**Ràng buộc hành vi:** Điều chỉnh qua command có quyền, giữ phí gốc và audit; số tiền theo ledger.

**Data invariants:** Bill/statement items, original charge reference, adjustment entries, currency, status; unique source per bill; snapshot bất biến; hóa đơn pháp lý ngoài phạm vi nếu chưa có policy.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Finance / Billing, Adjustments; Merchant / Invoices. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![FIN-06 — Billing & công nợ](../wireframes/FIN-06.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Billing list theo kỳ/merchant, phí gốc, điều chỉnh, công nợ và chứng từ nội bộ; detail line items và reason; màn Merchant Invoices chỉ đọc đúng scope.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Billing & công nợ | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Detail: line items và fee adjustments với reason; Merchant Invoices read-only |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Điều chỉnh qua command có quyền, giữ phí gốc và audit; số tiền theo ledger |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Kỳ | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Merchant | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Chứng từ | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Phí gốc | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Điều chỉnh | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Còn phải thu | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Xem chứng từ | CTA / row action | Điều chỉnh qua command có quyền, giữ phí gốc và audit; số tiền theo ledger |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không tự phát hành hóa đơn pháp lý hoặc sửa snapshot. Mọi biến thể phải giữ được thao tác chính và điều kiện: Điều chỉnh qua command có quyền, giữ phí gốc và audit; số tiền theo ledger. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET charges/snapshots; POST bill generation/adjustment theo policy; validate amount, reason, source, scope, version; idempotency và ghi nhận reversal/adjustment thay vì sửa gốc.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Điều chỉnh qua command có quyền, giữ phí gốc và audit; số tiền theo ledger |
| Transaction / retry | Bill/statement items, original charge reference, adjustment entries, currency, status; unique source per bill; snapshot bất biến; hóa đơn pháp lý ngoài phạm vi nếu chưa có policy. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Bill/statement items, original charge reference, adjustment entries, currency, status; unique source per bill; snapshot bất biến; hóa đơn pháp lý ngoài phạm vi nếu chưa có policy.

**Tiêu chí read-back riêng:** Bảng kê tổng đúng, mỗi khoản một lần, phí gốc giữ nguyên, ledger adjustment có audit.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Billing statements
- fee adjustment
- finance reads

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/018-billing-ledger-fees-invoices/spec.md); reuse: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Reuse Finance UNPAID obligations/readers; chưa chứng minh full ledger/collection/remittance/reconcile/settlement. Payment/COD/provider policy còn thiếu chỉ chặn increment liên quan; không giả PAID.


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
| FIN-06-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo Booking và obligation, mở Billing, lập bảng kê, tạo điều chỉnh test theo quyền; Merchant đối chiếu phí gốc và mới. | Bảng kê tổng đúng, mỗi khoản một lần, phí gốc giữ nguyên, ledger adjustment có audit. |
| FIN-06-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Điều chỉnh qua command có quyền, giữ phí gốc và audit; số tiền theo ledger; Không tự phát hành hóa đơn pháp lý hoặc sửa snapshot |
| FIN-06-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Bảng kê tổng đúng, mỗi khoản một lần, phí gốc giữ nguyên, ledger adjustment có audit. |
| FIN-06-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Bảng kê tổng đúng, mỗi khoản một lần, phí gốc giữ nguyên, ledger adjustment có audit; không tạo thêm side effect khi chỉ đọc. |
| FIN-06-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Điều chỉnh thiếu lý do | Từ chối theo policy |
| FIN-06-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sai Merchant | Không đọc/ghi ngoài scope |
| FIN-06-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Lặp batch | Không nhân đôi billing |
| FIN-06-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thay tariff sau booking | Snapshot phí gốc không đổi |

**Toàn bộ negative coverage gốc cần bảo toàn:** Điều chỉnh không lý do, wrong Merchant, lặp batch; không đổi quote snapshot.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Một charge không vào hai kỳ sai quy tắc.
- [ ] Snapshot giá lịch sử không đổi.
- [ ] Không phát hành hóa đơn thuế giả.
- [ ] Bảng kê tổng đúng, mỗi khoản một lần, phí gốc giữ nguyên, ledger adjustment có audit.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#fin-06).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Hóa đơn pháp lý/tích hợp thuế chỉ mở khi có điều kiện; đồ án dùng chứng từ nội bộ ghi rõ.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
