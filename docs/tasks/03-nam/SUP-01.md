# [SUP-01] CSKH Ticket và hỗ trợ khách hàng

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `SUP-01` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#sup-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/sup-01` |
| Portal / menu | Customer / Support; Finance / Customer Service Desk |
| Dependency tham chiếu (xem increment bên dưới) | [CUS-03](../03-nam/CUS-03.md), [IAM-02](../02-hoang/IAM-02.md) |
| Đầu ra được dùng bởi | [SUP-02](../03-nam/SUP-02.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §32, §12 R21 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

<a id="release-v1"></a>
### [Phạm vi v1.0](../README.md#release-v1) · REDUCED_SCOPE

Giữ ticket Customer/Merchant gắn Shipment, bằng chứng đúng quyền, phân công, Staff
phản hồi, trạng thái, giải quyết, mở lại hợp lệ và audit. SLA LOCAL/TEST tính giờ
liên tục UTC từ khi mở, phản hồi công khai đầu tiên trong 24 giờ và giải quyết
trong 72 giờ. NEEDS_INFORMATION không đặt lại đồng hồ. REOPEN mở chu kỳ giải quyết
72 giờ mới và giữ lịch sử. Không gán hồi tố cho ticket chưa công bố SLA. Hoãn định
tuyến thông minh và tự động hóa SLA nâng cao.

Các tiêu chí bên dưới giữ đầy đủ backlog. Áp dụng Full DoD cho phần giữ lại.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện cskh ticket và hỗ trợ khách hàng trong phạm vi Customer / Support; Finance / Customer Service Desk. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUS-03](../03-nam/CUS-03.md), [IAM-02](../02-hoang/IAM-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Customer/Merchant Support, Customer Service Agent.

**Không thuộc phạm vi / tránh dư thừa:** Không nhầm note nội bộ với reply; không sửa shipment hoặc COD từ ticket. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S6-02](../TASK-MAPPING.md#a-s6-02)

## 3. Business workflow & rules

1. Tạo ticket gắn Shipment và quyền người yêu cầu.
2. Agent phân loại, assign, trả lời và close.
3. Tra cứu evidence read-only và chuyển Ops khi cần.
4. Theo dõi thời hạn theo policy.

**Ràng buộc hành vi:** Scope theo owner/agent; reply hiện cho customer; close đúng state; lỗi upload rõ.

**Data invariants:** SupportTicket, Message, assignment/status event, attachments, shipment refs, SLA timestamps; FK, append history, private object/scope, idempotency.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Customer / Support; Finance / Customer Service Desk. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![SUP-01 — Hỗ trợ khách hàng](../wireframes/SUP-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Customer Support list/create/detail theo Shipment, subject/category, message/attachment, status; CSKH Desk có queue, assign, priority/SLA theo policy, reply, close, evidence read-only; phân biệt note nội bộ và reply.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Hỗ trợ khách hàng | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Customer create/detail: subject/category/message/attachment; Agent queue/detail reply/note/assign/close |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Scope theo owner/agent; reply hiện cho customer; close đúng state; lỗi upload rõ |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm ticket | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Người phụ trách | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Ticket | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Shipment | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Chủ đề | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Cập nhật | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Mở ticket | CTA / row action | Scope theo owner/agent; reply hiện cho customer; close đúng state; lỗi upload rõ |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không nhầm note nội bộ với reply; không sửa shipment hoặc COD từ ticket. Mọi biến thể phải giữ được thao tác chính và điều kiện: Scope theo owner/agent; reply hiện cho customer; close đúng state; lỗi upload rõ. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST ticket/reply/assign/close, GET scoped ticket/queue; kiểm shipment access, agent permission, attachment policy; SLA theo nguồn policy; không sửa tracking/COD.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Scope theo owner/agent; reply hiện cho customer; close đúng state; lỗi upload rõ |
| Transaction / retry | SupportTicket, Message, assignment/status event, attachments, shipment refs, SLA timestamps; FK, append history, private object/scope, idempotency. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

SupportTicket, Message, assignment/status event, attachments, shipment refs, SLA timestamps; FK, append history, private object/scope, idempotency.

**Tiêu chí read-back riêng:** Ticket/message/history đúng actor, shipment/ledger không thay đổi.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Support ticket
- assignment
- customer/internal UI

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/020-customer-support-tickets-sla/spec.md); reuse: [SupportTicketHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/SupportTicketHttp.java) · [OrganizationSupportHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/OrganizationSupportHttp.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [SupportTicketHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/SupportTicketHttp.java) · [OrganizationSupportHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/OrganizationSupportHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có Personal/Organization support source; full agent workflow/SLA theo canonical policy vẫn cần acceptance.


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
| SUP-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Customer tạo ticket từ shipment, Agent mở Desk, assign, reply, close; Customer đọc đúng reply/status. | Ticket/message/history đúng actor, shipment/ledger không thay đổi. |
| SUP-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Scope theo owner/agent; reply hiện cho customer; close đúng state; lỗi upload rõ; Không nhầm note nội bộ với reply; không sửa shipment hoặc COD từ ticket |
| SUP-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Ticket/message/history đúng actor, shipment/ledger không thay đổi. |
| SUP-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Ticket/message/history đúng actor, shipment/ledger không thay đổi; không tạo thêm side effect khi chỉ đọc. |
| SUP-01-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Owner khác | Không xem ticket |
| SUP-01-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Agent sửa tracking | Không mutate shipment history |
| SUP-01-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Upload lỗi | Hiển thị lỗi, không lưu attachment giả |
| SUP-01-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Close trái state | Từ chối |
| SUP-01-N05 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Customer xem note nội bộ | Không lộ note |

**Toàn bộ negative coverage gốc cần bảo toàn:** Owner khác, agent cố đổi tracking, lỗi upload, close trái state; deny, note nội bộ không lộ.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Customer không xem ticket người khác.
- [ ] Agent không sửa tracking/COD.
- [ ] Lịch sử trả lời và trạng thái giữ nguyên.
- [ ] Ticket/message/history đúng actor, shipment/ledger không thay đổi.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#sup-01).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tự xử lý nghiệp vụ ngoài quyền CSKH.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
