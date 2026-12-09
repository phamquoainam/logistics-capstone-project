# [MER-02] Merchant Review, kích hoạt Organization và quyền gửi hàng

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `MER-02` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#mer-02) (nguồn duy nhất) |
| Branch đề xuất | `feature/mer-02` |
| Portal / menu | Admin / Merchant Applications, Review, Directory; Customer / Merchant Workspace |
| Dependency tham chiếu (xem increment bên dưới) | [MER-01](../03-nam/MER-01.md), [IAM-02](../02-hoang/IAM-02.md), [PRC-01.a](../03-nam/PRC-01.md) |
| Đầu ra được dùng bởi | [FIN-05](../03-nam/FIN-05.md), [MER-03](../03-nam/MER-03.md), [CUS-03](../03-nam/CUS-03.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §5, §17, §13 R28 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện merchant review, kích hoạt organization và quyền gửi hàng trong phạm vi Admin / Merchant Applications, Review, Directory; Customer / Merchant Workspace. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [MER-01](../03-nam/MER-01.md), [IAM-02](../02-hoang/IAM-02.md), [PRC-01](../03-nam/PRC-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Business Admin, applicant, Merchant Owner.

**Không thuộc phạm vi / tránh dư thừa:** Không auto grant shipping khi ACTIVE; không hiển thị chứng từ trái quyền. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

MER-02.a — review/activation/membership và shipping grant theo policy; CUS-03 Business cần .a. .b — quote/booking read-back trong M1; không chờ CUS-03 để xây admission.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S1-02](../TASK-MAPPING.md#a-s1-02), [A-S1-05](../TASK-MAPPING.md#a-s1-05), [A-S8-02](../TASK-MAPPING.md#a-s8-02), [B-S1-02](../TASK-MAPPING.md#b-s1-02), [B-S1-06](../TASK-MAPPING.md#b-s1-06)

## 3. Business workflow & rules

1. Business Admin xử lý yêu cầu bổ sung/approve/reject có lý do.
2. Atomic tạo Organization và Owner Membership.
3. Thiết lập shipping entitlement và tariff qua cơ chế được phép.
4. Customer chuyển ngữ cảnh đúng.

**Ràng buộc hành vi:** Quyết định đúng role/version, lý do theo policy; rollback nếu activation fail; grant riêng.

**Data invariants:** ApplicationDecision, Organization, Membership, shipping entitlement, tariff reference, audit; unique activation per application, transaction rollback, FK and scope.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Admin / Merchant Applications, Review, Directory; Customer / Merchant Workspace. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![MER-02 — Xét duyệt Merchant](../wireframes/MER-02.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Admin applications table status/search, review detail hồ sơ và chứng từ, action require info/reject/approve với reason; directory và activation status; Customer context switch, shipping entitlement hiển thị rõ.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Xét duyệt Merchant | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Review detail: chứng từ, lý do bổ sung/reject/approve; directory, activation và grant/tariff; Customer context |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Quyết định đúng role/version, lý do theo policy; rollback nếu activation fail; grant riêng |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm hồ sơ | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Ngày nộp | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Hồ sơ | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Tên tổ chức | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Ngày nộp | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Chi tiết | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Mở hồ sơ | CTA / row action | Quyết định đúng role/version, lý do theo policy; rollback nếu activation fail; grant riêng |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không auto grant shipping khi ACTIVE; không hiển thị chứng từ trái quyền. Mọi biến thể phải giữ được thao tác chính và điều kiện: Quyết định đúng role/version, lý do theo policy; rollback nếu activation fail; grant riêng. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET scoped review queue/document; POST review decision với version, kiểm không self-approval; atomic Organization + Owner Membership, grant/tariff riêng theo policy; GET context and shipping eligibility.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Quyết định đúng role/version, lý do theo policy; rollback nếu activation fail; grant riêng |
| Transaction / retry | ApplicationDecision, Organization, Membership, shipping entitlement, tariff reference, audit; unique activation per application, transaction rollback, FK and scope. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

ApplicationDecision, Organization, Membership, shipping entitlement, tariff reference, audit; unique activation per application, transaction rollback, FK and scope.

**Tiêu chí read-back riêng:** Một Organization và Owner đúng applicant, quyết định có lịch sử; grant/price riêng, lỗi rollback không active dở.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Merchant approval
- organization/membership
- admin web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/003-sender-merchant-onboarding/spec.md); reuse: [BusinessShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessShippingHttp.java) · [BusinessWorkspaceHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessWorkspaceHttp.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [BusinessShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessShippingHttp.java) · [BusinessWorkspaceHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessWorkspaceHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có genuine independent review/Organization/shipping S1; không coi ACTIVE tự cấp shipping/tariff.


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
| MER-02-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Applicant submit; Business Admin yêu cầu bổ sung rồi approve; Customer login đổi context, thử quote trước và sau grant/tariff; tạo booking khi đủ quyền. | Một Organization và Owner đúng applicant, quyết định có lịch sử; grant/price riêng, lỗi rollback không active dở. |
| MER-02-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Quyết định đúng role/version, lý do theo policy; rollback nếu activation fail; grant riêng; Không auto grant shipping khi ACTIVE; không hiển thị chứng từ trái quyền |
| MER-02-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Một Organization và Owner đúng applicant, quyết định có lịch sử; grant/price riêng, lỗi rollback không active dở. |
| MER-02-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Một Organization và Owner đúng applicant, quyết định có lịch sử; grant/price riêng, lỗi rollback không active dở; không tạo thêm side effect khi chỉ đọc. |
| MER-02-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Self-approval bị cấm | Từ chối |
| MER-02-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Duplicate approval | Không tạo org/owner thứ hai |
| MER-02-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Failure tạo membership | Rollback activation |
| MER-02-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Pending/rejected/inactive | Không có quyền shipping trái policy |
| MER-02-N05 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | ACTIVE thiếu grant/tariff | Không cấp shipping eligibility |

**Toàn bộ negative coverage gốc cần bảo toàn:** Self-approval, duplicate approval, failure tạo membership, pending/rejected/inactive, ACTIVE thiếu grant; không cấp quyền quá mức.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Self-approval bị chặn.
- [x] Lỗi tạo membership rollback activation.
- [x] Pending/rejected/inactive không book.
- [x] ACTIVE chưa có shipping grant vẫn bị chặn.
- [x] Một Organization và Owner đúng applicant, quyết định có lịch sử; grant/price riêng, lỗi rollback không active dở.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#mer-02).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.


Actual M1 acceptance03/12: existing product source `374c0c66f22094f646958e6027481da340780fd9` (tested8f tree-identical, all required CI PASS) now has genuine Personal and Business same-cohort UI/API/PG proof. Approved Business operator decision `NAM-M1-LOCAL-BUSINESS-FINANCE-20261203`, exact7 OWNER grants/one standard contract, manual two-Parcel Draft/Quote/Booking/replay/PDF/Code128/Station physical acceptance/receipt/custody/AT_STATION/reload/privacy PASS; UNPAID preserved. Booking initially had no custody; later authorized intake is retained as a separate genuine lifecycle event. Named expiry/revocation/race/rollback PG cases reused on identical product source. [Evidence and preserved partial-helper history](https://github.com/phamquoainam/logistics-capstone-project/pull/76#issuecomment-7353407914). Only metadata publication/CI remains pending on this task branch; no full Spec/Finance/M1 acceptance is inferred.

## 12. Common gotchas

> [!TIP]
> Merchant approval là nghiệp vụ sản phẩm, không phải developer approval.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
