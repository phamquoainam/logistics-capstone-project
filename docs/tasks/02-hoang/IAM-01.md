# [IAM-01] Identity, RBAC và resource scope dùng chung

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `IAM-01` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#iam-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/iam-01` |
| Portal / menu | Backend shared / Authentication, Authorization |
| Dependency tham chiếu (xem increment bên dưới) | [DEV-01.a](../02-hoang/DEV-01.md) |
| Đầu ra được dùng bởi | [CUR-01](../01-triet/CUR-01.md), [FIN-01](../03-nam/FIN-01.md), [IAM-02](../02-hoang/IAM-02.md), [OPS-01](../02-hoang/OPS-01.md), [OPS-02](../02-hoang/OPS-02.md), [CUS-01](../03-nam/CUS-01.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §3–4, §40, §44 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện identity, rbac và resource scope dùng chung trong phạm vi Backend shared / Authentication, Authorization. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [DEV-01](../02-hoang/DEV-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Guest, Customer, Staff, Merchant member, Courier.

**Không thuộc phạm vi / tránh dư thừa:** Không tạo login trùng; không cho client tự cấp role. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

IAM-01.a — identity/session/RBAC/scope nền tảng dùng consumer hiện hữu hoặc harness cô lập. IAM-02, CUS-01 và MER-02 dùng .a. .b — xác nhận context switch/Staff/Merchant thực ở milestone; không yêu cầu các consumer DONE trước foundation.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S1-05](../TASK-MAPPING.md#a-s1-05), [A-S8-03](../TASK-MAPPING.md#a-s8-03), [B-S8-03](../TASK-MAPPING.md#b-s8-03), [C-S1-01](../TASK-MAPPING.md#c-s1-01), [C-S8-04](../TASK-MAPPING.md#c-s8-04)

## 3. Business workflow & rules

1. Kiểm kê và tái sử dụng Identity.
2. Thống nhất Account, membership/grant, audience và resource scope.
3. Cung cấp session, verify/reset theo chính sách và server-side authorization.
4. Negative tests cross-tenant/cross-site.

**Ràng buộc hành vi:** Role/menu từ grant server; session hết hạn điều hướng đúng; không leak tài khoản qua lỗi.

**Data invariants:** Identity Account, Membership, StaffGrant, Permission, Session/verification proof; unique identity theo policy, FK scope, expiry/revocation, hash mật khẩu/token; transaction xác minh/cấp quyền.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Backend shared / Authentication, Authorization. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![IAM-01 — Xác thực và chọn ngữ cảnh](../wireframes/IAM-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Kiểm chứng UI hiện hữu: register/verify/login/reset, context switch, protected route và denied/expired session; không xây một hệ thống login mới; không hiện menu trái quyền.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Xác thực và chọn ngữ cảnh | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Register/verify/reset hiện có; Staff login tách context; protected route / denied state |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Role/menu từ grant server; session hết hạn điều hướng đúng; không leak tài khoản qua lỗi |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Email / tài khoản | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Mật khẩu | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác minh / reset theo flow | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Ngữ cảnh Personal / Merchant nếu có | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Đăng nhập | CTA chính | Role/menu từ grant server; session hết hạn điều hướng đúng; không leak tài khoản qua lỗi |
| Khôi phục mật khẩu | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không tạo login trùng; không cho client tự cấp role. Mọi biến thể phải giữ được thao tác chính và điều kiện: Role/menu từ grant server; session hết hạn điều hướng đúng; không leak tài khoản qua lỗi. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** Register/verify/login/refresh/reset/logout, current principal và authorization middleware theo contract; kiểm audience, active grant, resource scope, token expiry/replay, rate limit theo policy; deny mặc định.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Role/menu từ grant server; session hết hạn điều hướng đúng; không leak tài khoản qua lỗi |
| Transaction / retry | Identity Account, Membership, StaffGrant, Permission, Session/verification proof; unique identity theo policy, FK scope, expiry/revocation, hash mật khẩu/token; transaction xác minh/cấp quyền. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Identity Account, Membership, StaffGrant, Permission, Session/verification proof; unique identity theo policy, FK scope, expiry/revocation, hash mật khẩu/token; transaction xác minh/cấp quyền.

**Tiêu chí read-back riêng:** Không tạo role tự động ngoài policy; không có session active sau thu hồi theo contract; không lưu plaintext secret.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Identity
- auth middleware
- permission checks
- session

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/002-identity-access/spec.md); reuse: [ProductionAuthenticationHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionAuthenticationHttp.java) · [ProductionCustomerEnrollmentHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionCustomerEnrollmentHttp.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [ProductionAuthenticationHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionAuthenticationHttp.java) · [ProductionCustomerEnrollmentHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionCustomerEnrollmentHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có Customer/Staff/Ops admission; không suy ra Courier audience hoặc trust mới đã được triển khai.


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
| IAM-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Đăng ký tài khoản test, verify, login; dùng Merchant member hợp lệ đổi workspace, Staff login riêng; thử resource scoped. | Không tạo role tự động ngoài policy; không có session active sau thu hồi theo contract; không lưu plaintext secret. |
| IAM-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Role/menu từ grant server; session hết hạn điều hướng đúng; không leak tài khoản qua lỗi; Không tạo login trùng; không cho client tự cấp role |
| IAM-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Không tạo role tự động ngoài policy; không có session active sau thu hồi theo contract; không lưu plaintext secret. |
| IAM-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Không tạo role tự động ngoài policy; không có session active sau thu hồi theo contract; không lưu plaintext secret; không tạo thêm side effect khi chỉ đọc. |
| IAM-01-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Token hết hạn hoặc reuse trái policy | Từ chối phiên |
| IAM-01-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Customer gọi Staff API | Không cấp quyền staff |
| IAM-01-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Merchant ID ngoài membership | Không truy cập |
| IAM-01-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Grant revoked | Request tiếp theo bị chặn theo policy |

**Toàn bộ negative coverage gốc cần bảo toàn:** Token hết hạn/reuse, customer gọi staff API, ID Merchant khác, grant revoked; từ chối phía server.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Token hết hạn/thu hồi bị chặn.
- [x] Customer không vào staff scope.
- [x] Sai owner/facility bị từ chối.
- [x] Không tạo role tự động ngoài policy; không có session active sau thu hồi theo contract; không lưu plaintext secret.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#iam-01).

Nghiệm thu trong accepted M0-v1 LOCAL/TEST: [current integrated evidence](../README.md#m0-hoang-closure-20261202), actual develop0f99018, full required CI và source-bound Compose/API/PG/browser sau merge. Shared Mobile/ba máy hoặc security purpose tương lai không được suy ra từ checklist này. Trạng thái chỉ ở Task Directory.

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tạo IAM thứ hai; không chỉ dựa vào menu hoặc role ADMIN.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
