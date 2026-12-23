# [FIN-03] Nộp COD và Cashier kiểm đếm

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `FIN-03` |
| Nhóm công việc | Customer, Commercial & Finance |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#fin-03) (nguồn duy nhất) |
| Branch đề xuất | `feature/fin-03` |
| Portal / menu | Finance / Cashier, Shift; Courier Mobile / Remittance |
| Dependency tham chiếu (xem increment bên dưới) | [FIN-02](../03-nam/FIN-02.md) |
| Đầu ra được dùng bởi | [FIN-04](../03-nam/FIN-04.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §30.2, §12 R23 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện nộp cod và cashier kiểm đếm trong phạm vi Finance / Cashier, Shift; Courier Mobile / Remittance. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [FIN-02](../03-nam/FIN-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Station Manager, Courier, COD Cashier, Finance.

**Không thuộc phạm vi / tránh dư thừa:** Không để Courier xác nhận tiền cashier đã nhận. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

Finance/ledger/payment owner là Nam theo Member01/Member03 hiện hành; Triết cung cấp Courier UI/collection facts theo contract. Không chuyển quyền ghi Finance chỉ vì Task Pack cũ đặt file dưới thư mục Triết.

**Legacy scope:** [A-S7-04](../TASK-MAPPING.md#a-s7-04), [C-S7-02](../TASK-MAPPING.md#c-s7-02)

## 3. Business workflow & rules

1. [Station Manager phân ca và Cashier mở ca](../../../specs/017-cod-collection-cashier-remittance/spec.md#fin03-station-assignment). Operations hiển thị ca của trạm, ứng viên đủ điều kiện, thao tác chỉ định hoặc đổi, lý do bị chặn và lịch sử.
2. Cashier kiểm tra ca được giao và mở ca trên Finance. Tổng hợp nghĩa vụ theo Courier và ca.
3. Courier tạo đề nghị nộp, Cashier kiểm đếm và xác nhận thực nhận.
4. Lưu chênh lệch, biên nhận, thời điểm và đối chiếu trước khi đóng ca.

**Ràng buộc hành vi:** Chênh lệch hiện rõ, xác nhận theo policy; tiền chưa nhận vẫn là nghĩa vụ.

**Data invariants:** Remittance, remittance items, count receipt, difference, ledger reference; unique allocation của collection theo policy; decimal/currency; atomic confirmation.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Finance / Cashier, Shift; Courier Mobile / Remittance. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![FIN-03 — Nộp COD tại quầy](../wireframes/FIN-03.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Mobile Remittance có tổng phải nộp, list khoản và nút gửi đề nghị; Cashier workspace có số dự kiến/thực nhận/chênh lệch, confirm và receipt, filter ca; số thực nhận chỉ Cashier nhập.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Nộp COD tại quầy | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Cashier detail: danh sách khoản, số dự kiến, thực nhận nhập bởi cashier, lý do, receipt; app: đề nghị nộp |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chênh lệch hiện rõ, xác nhận theo policy; tiền chưa nhận vẫn là nghĩa vụ |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Courier | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Ca / kỳ | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Đề nghị | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Courier | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Phải nộp | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Thực nhận | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Chênh lệch | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Kiểm đếm | CTA / row action | Chênh lệch hiện rõ, xác nhận theo policy; tiền chưa nhận vẫn là nghĩa vụ |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không để Courier xác nhận tiền cashier đã nhận. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chênh lệch hiện rõ, xác nhận theo policy; tiền chưa nhận vẫn là nghĩa vụ. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

Cashier xem [sổ ca đang mở](../../../specs/017-cod-collection-cashier-remittance/design.md#fin03-cashier-journal-http)
trong TEST cô lập. Kiểm ca trống, đề nghị chờ và đã đếm, lọc theo người nộp,
phân trang, tổng toàn ca, thu hồi và thay phân công. Người chỉ có quyền xem
cước không được đọc sổ. Quyền đọc sổ không cho phép kiểm đếm hoặc đóng ca.
Với [phiếu kiểm đếm](../../../specs/017-cod-collection-cashier-remittance/design.md#fin03-cashier-count-http)
kiểm đủ khoản, số tờ, xác nhận 0 đồng, khóa gốc khi mất phản hồi, thu hồi quyền,
thiếu/thừa và tra sau đóng ca. Đối chiếu PostgreSQL với từng biên nhận.

Courier dùng [chọn ca và khoản thu](../../../specs/017-cod-collection-cashier-remittance/design.md#fin03-courier-selection-http),
[kiểm ca, đề nghị nộp](../../../specs/017-cod-collection-cashier-remittance/design.md#fin03-courier-submission-http)
và [tra biên nhận](../../../specs/017-cod-collection-cashier-remittance/design.md#fin03-courier-history-http) trong SOURCE/TEST cô lập.
Xác minh riêng quyền nộp khi gửi trùng và quyền đọc khi khôi phục sau đóng ca.

**Logical use cases (không phải endpoint đã xác minh):** GET outstanding obligations; POST remittance request; POST cashier confirm counted amount; kiểm actor separation theo policy, scope, collection availability, lock/idempotency; ghi difference không sửa khoản gốc.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chênh lệch hiện rõ, xác nhận theo policy; tiền chưa nhận vẫn là nghĩa vụ |
| Transaction / retry | Remittance, remittance items, count receipt, difference, ledger reference; unique allocation của collection theo policy; decimal/currency; atomic confirmation. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Remittance, remittance items, count receipt, difference, ledger reference; unique allocation của collection theo policy; decimal/currency; atomic confirmation.

**Tiêu chí read-back riêng:** Receipt duy nhất, tổng thực nhận và chênh lệch khớp, số dư giảm đúng một lần.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Remittance
- cash receipt
- courier balance read

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/017-cod-collection-cashier-remittance/spec.md); reuse: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java). |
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

Kiểm phân công đúng trạm và từ chối sai trạm, sai người quản lý, tự phân công
kể cả qua phiên khác, Cashier không đủ điều kiện và thu hồi giữa giao dịch.
Thử phân công cạnh tranh, sai phiên bản, mở ca trước giờ, đúng giờ và sai người.
Đổi Cashier trước khoản đầu tiên rồi kiểm người cũ bị chặn và lịch sử còn nguyên.
Thử đổi đồng thời với nộp, đổi khi có khoản đang chờ, đã đếm hoặc đã có hoạt động
nhận tiền. Kiểm không tự chuyển trách nhiệm, không tính tiền hai lần, rollback,
khôi phục biên nhận và chặn người phân ca kiểm tiền ca đó.

**Dữ liệu:** test account đúng scope và account đối chứng; tạo upstream bằng luồng nghiệp vụ thật hoặc fixture chỉ cho scoped tests. Kịch bản U01 dưới đây giữ phạm vi liên module của V2; nếu có read-back downstream chưa sẵn sàng, kiểm output của task trước và kiểm downstream tại increment/milestone ghi ở mục 2. Không tick parent DONE nếu tiêu chí bắt buộc của parent còn thiếu.

| Case | Precondition | Steps / input | Expected result |
|---|---|---|---|
| FIN-03-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Có collection FIN-02; Courier tạo đề nghị, Cashier xác nhận số test đúng hoặc thiếu; mở receipt và kiểm số còn phải nộp. | Receipt duy nhất, tổng thực nhận và chênh lệch khớp, số dư giảm đúng một lần. |
| FIN-03-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chênh lệch hiện rõ, xác nhận theo policy; tiền chưa nhận vẫn là nghĩa vụ; Không để Courier xác nhận tiền cashier đã nhận |
| FIN-03-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Receipt duy nhất, tổng thực nhận và chênh lệch khớp, số dư giảm đúng một lần. |
| FIN-03-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Receipt duy nhất, tổng thực nhận và chênh lệch khớp, số dư giảm đúng một lần; không tạo thêm side effect khi chỉ đọc. |
| FIN-03-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Courier gọi Cashier confirm | Backend từ chối |
| FIN-03-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Collection đã nộp | Không ghi remittance trùng |
| FIN-03-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Khoản khác ca/site ngoài scope | Từ chối |
| FIN-03-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thực nhận thiếu | Ghi chênh lệch đúng theo policy, không coi đủ |

**Toàn bộ negative coverage gốc cần bảo toàn:** Courier gọi confirm Cashier, retry, collection đã nộp hoặc khác ca/site; từ chối.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Courier không tự xác nhận Cashier đã nhận.
- [ ] Thiếu/thừa được ghi rõ.
- [ ] Nộp lặp không làm giảm số dư hai lần.
- [ ] Receipt duy nhất, tổng thực nhận và chênh lệch khớp, số dư giảm đúng một lần.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#fin-03).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không đồng nhất collected với remitted; không ghi đè collection gốc.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
