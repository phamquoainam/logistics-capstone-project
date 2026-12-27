# [FIN-04] Đối soát COD và xử lý chênh lệch

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `FIN-04` |
| Nhóm công việc | Customer, Commercial & Finance |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#fin-04) (nguồn duy nhất) |
| Branch đề xuất | `feature/fin-04` |
| Portal / menu | Finance / Reconciliation |
| Dependency tham chiếu (xem increment bên dưới) | [FIN-03](../03-nam/FIN-03.md) |
| Đầu ra được dùng bởi | [FIN-05](../03-nam/FIN-05.md), [ADM-01](../02-hoang/ADM-01.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §30.3, §43 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện đối soát cod và xử lý chênh lệch trong phạm vi Finance / Reconciliation. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [FIN-03](../03-nam/FIN-03.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Finance Reconciliation.

**Không thuộc phạm vi / tránh dư thừa:** Không chỉnh trực tiếp ledger; không thêm biểu đồ tiền nếu không hỗ trợ quyết định. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

Finance/ledger/payment owner là Nam theo Member01/Member03 hiện hành; Triết cung cấp Courier UI/collection facts theo contract. Không chuyển quyền ghi Finance chỉ vì Task Pack cũ đặt file dưới thư mục Triết.

**Legacy scope:** [A-S7-04](../TASK-MAPPING.md#a-s7-04), [A-S7-06](../TASK-MAPPING.md#a-s7-06), [A-S8-03](../TASK-MAPPING.md#a-s8-03)

## 3. Business workflow & rules

1. Đối chiếu Shipment, POD, collection và remittance theo kỳ.
2. Hiển thị match/mismatch và lý do.
3. Điều chỉnh bằng giao dịch mới có audit và khóa kỳ đã chốt.

**Ràng buộc hành vi:** Chạy lại không nhân đôi; đóng kỳ khi policy cho phép; chênh lệch chưa giải quyết phải hiện.

**Data invariants:** Reconciliation batch/items, source refs, mismatch, adjustment ledger entries, period status/version; unique source allocation, exact monetary arithmetic.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Finance / Reconciliation. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![FIN-04 — Đối soát COD](../wireframes/FIN-04.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Reconciliation workspace có kỳ, filter Merchant/Courier, expected/collected/remitted/difference, match status; detail nguồn POD/receipt, reason điều chỉnh; nút close kỳ với cảnh báo.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Đối soát COD | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Detail: nguồn POD/collection/remittance, difference, lý do adjustment, lịch sử; close kỳ theo quyền |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chạy lại không nhân đôi; đóng kỳ khi policy cho phép; chênh lệch chưa giải quyết phải hiện |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Kỳ | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Merchant | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Courier | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Kết quả khớp | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Khoản | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Đã thu | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Đã nộp | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Chênh lệch | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Chạy đối soát | CTA / row action | Chạy lại không nhân đôi; đóng kỳ khi policy cho phép; chênh lệch chưa giải quyết phải hiện |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không chỉnh trực tiếp ledger; không thêm biểu đồ tiền nếu không hỗ trợ quyết định. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chạy lại không nhân đôi; đóng kỳ khi policy cho phép; chênh lệch chưa giải quyết phải hiện. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

#### Workspace đối soát

| Control | Quy tắc |
|---|---|
| Kỳ đối soát | Date/period theo policy; timezone thống nhất |
| Merchant/Courier | Select theo scope, không tải danh sách ngoài quyền |
| Expected/Collected/Remitted/Difference | Decimal money/currency từ nguồn ledger; không gộp các trạng thái tiền |
| Match/Discrepancy | Drill-through tới collection, remittance, POD và receipt; nguồn thiếu phải hiện |
| Adjustment/Close | Reason, quyền và điều kiện kỳ; không sửa ledger gốc |

Runtime: tạo một khoản nộp đủ và một khoản thiếu qua FIN-02/03; đối soát bằng UI, kiểm từng dòng và tổng chênh lệch theo dữ liệu test, chạy lại không duplicate; close chỉ khi policy cho phép.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET eligible reconciliation sources; POST run/recompute period; POST adjustment/close theo business policy; dedup source refs, kiểm unresolved difference, lock kỳ; không overwrite ledger.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chạy lại không nhân đôi; đóng kỳ khi policy cho phép; chênh lệch chưa giải quyết phải hiện |
| Transaction / retry | Reconciliation batch/items, source refs, mismatch, adjustment ledger entries, period status/version; unique source allocation, exact monetary arithmetic. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Reconciliation batch/items, source refs, mismatch, adjustment ledger entries, period status/version; unique source allocation, exact monetary arithmetic.

**Tiêu chí read-back riêng:** Tổng match/mismatch đúng, không double-count, điều chỉnh append-only và kỳ khóa đúng.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Reconciliation batch
- ledger adjustments

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/019-cod-reconciliation-merchant-settlement/spec.md); reuse: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java). |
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

**DEC-19 · Nhiều vận đơn cùng Merchant (BL-501).** Trong TEST cô lập, dùng cùng
`FreshCodReviewCoverage(dataSource, organization, maxBookings)` từ Booking đến
đóng kỳ. Hạn mức mặc định là một đơn. Truyền trực tiếp đối tượng này để giữ
đúng tập kiện của từng Booking. Không dùng đồng hồ E dành cho một đơn để đổi
ngày của nhiều đơn. Giữ nguyên hạn quyền thực và chỉ dùng khoản thu mô phỏng.

1. Cấu hình riêng lô TEST ba đơn với V98.7 và `maxBookings=3`. Tại Customer
   Business, xác nhận ba đơn COD hai kiện cùng Merchant. Kiểm `originalBatch()`
   trong transaction sau commit. Giữ cùng nguồn suốt lượt, không dựng lại
   sau khi mất tiến trình. Trình chạy `E_FINAL_SINGLE` chỉ dành cho một đơn.
2. Thao tác thật từ trạm đến Android. Mỗi đơn cần cùng Courier, đúng phân công
   và Release cho hai kiện, hai POD được nhận và một biên nhận thu. Chuyển
   ba biên nhận gốc cho `NativeCounterDesk.completeBatch` khi đã đủ sáu POD.
   Kiểm thu hồi năm quyền giao trước khi dùng sáu quyền tại quầy.
3. R19 phân một ca, R23 mở ca. Trên Android chọn cả ba khoản, gửi một lần.
   R23 kiểm đếm riêng từng khoản và đóng ca. Đối chiếu `countedBatch()`
   với một đề nghị, một biên nhận kiểm đếm, ba khoản đủ và một ca đã đóng.
4. Trước cutoff, Finance đối chứng độc lập trên chứng từ có nguồn gốc.
   Cần một kiểm soát tổ chức không bị chặn, hai vận đơn đủ điều kiện và
   một HOLD riêng theo vận đơn. Gắn `installReviewedBatch` trước khi khởi
   tạo host Finance với một `CaseFile` cho từng nghĩa vụ và hai hồ sơ
   CONTROL/BALANCE riêng. Ghi và tra biên nhận bằng quyền hiện hành.
   Thiếu nguồn phải dừng tại bước này. Không suy kết quả từ COD đã nộp đủ.

Kiểm tra trước và đúng mốc 00:00 giờ Việt Nam. Dùng hai vận đơn đủ điều kiện
và một vận đơn có HOLD riêng. Đối chiếu từng dòng, tổng COD và các khoản cước
đã duyệt. Khoản bị giữ phải hiện khi đối soát và không được chi hoặc trừ cước.
Kiểm cả HOLD phát sinh sau chốt kỳ, trước khi lập quyết toán. Khi mất phản hồi,
tra biên nhận gốc và đối chiếu bảng kê Merchant. Phải có đúng một lần chi mô phỏng
thành công cho quyết toán có số ròng dương.

**Dữ liệu:** test account đúng scope và account đối chứng; tạo upstream bằng luồng nghiệp vụ thật hoặc fixture chỉ cho scoped tests. Kịch bản U01 dưới đây giữ phạm vi liên module của V2; nếu có read-back downstream chưa sẵn sàng, kiểm output của task trước và kiểm downstream tại increment/milestone ghi ở mục 2. Không tick parent DONE nếu tiêu chí bắt buộc của parent còn thiếu.

| Case | Precondition | Steps / input | Expected result |
|---|---|---|---|
| FIN-04-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo dữ liệu FIN-02/03 gồm khoản khớp và thiếu; chạy đối soát trên Finance, mở detail, xử lý bằng policy test và chạy lại. | Tổng match/mismatch đúng, không double-count, điều chỉnh append-only và kỳ khóa đúng. |
| FIN-04-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chạy lại không nhân đôi; đóng kỳ khi policy cho phép; chênh lệch chưa giải quyết phải hiện; Không chỉnh trực tiếp ledger; không thêm biểu đồ tiền nếu không hỗ trợ quyết định |
| FIN-04-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Tổng match/mismatch đúng, không double-count, điều chỉnh append-only và kỳ khóa đúng. |
| FIN-04-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Tổng match/mismatch đúng, không double-count, điều chỉnh append-only và kỳ khóa đúng; không tạo thêm side effect khi chỉ đọc. |
| FIN-04-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Khoản thu chưa nộp hoặc thiếu | Hiển thị chênh lệch đúng, không tự match |
| FIN-04-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Chạy đối soát lại | Không tạo dòng ledger trùng |
| FIN-04-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Adjustment thiếu lý do hoặc quyền | Từ chối, giữ lịch sử |
| FIN-04-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Đóng kỳ còn discrepancy chưa đủ policy | Không đóng trái policy |
| FIN-04-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Xem Merchant ngoài scope | Không lộ số tiền |

**Toàn bộ negative coverage gốc cần bảo toàn:** Đóng kỳ có chênh lệch chưa xử lý, rerun, sửa ledger cũ hoặc actor sai; không mất nguồn lịch sử.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Chênh lệch chưa xử lý không đủ điều kiện settlement.
- [ ] Rerun không double-count.
- [ ] Ledger cũ không bị sửa.
- [ ] Tổng match/mismatch đúng, không double-count, điều chỉnh append-only và kỳ khóa đúng.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#fin-04).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Tách quyền tạo adjustment và quyền duyệt nếu policy yêu cầu.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
