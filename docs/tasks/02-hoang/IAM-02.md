# [IAM-02] Staff provisioning, Internal Shell và phân quyền địa điểm

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `IAM-02` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#iam-02) (nguồn duy nhất) |
| Branch đề xuất | `feature/iam-02` |
| Portal / menu | Admin / Staff, Roles & Scope; Internal Staff Login |
| Dependency tham chiếu (xem increment bên dưới) | [IAM-01.a](../02-hoang/IAM-01.md) |
| Đầu ra được dùng bởi | [CUR-01](../01-triet/CUR-01.md), [DSP-01](../01-triet/DSP-01.md), [DSP-02](../01-triet/DSP-02.md), [OPS-07](../02-hoang/OPS-07.md), [ADM-01](../02-hoang/ADM-01.md), [MER-02](../03-nam/MER-02.md), [PRC-01](../03-nam/PRC-01.md), [SUP-01](../03-nam/SUP-01.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §7, §13 R29–30 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện staff provisioning, internal shell và phân quyền địa điểm trong phạm vi Admin / Staff, Roles & Scope; Internal Staff Login. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [IAM-01](../02-hoang/IAM-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Identity Admin, Staff, Courier, Customer.

**Không thuộc phạm vi / tránh dư thừa:** Không cho public tự đăng ký Staff; không show quyền ngoài scope. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S1-04](../TASK-MAPPING.md#b-s1-04), [B-S2-06](../TASK-MAPPING.md#b-s2-06), [B-S4-03](../TASK-MAPPING.md#b-s4-03), [C-S1-01](../TASK-MAPPING.md#c-s1-01)

## 3. Business workflow & rules

1. Cấp/thu hồi quyền Staff qua actor được phép.
2. Cấu hình Station/region scope và Courier audience.
3. Dùng chung shell cho /ops,/finance,/admin theo quyền.
4. Audit thay đổi grant.

**Ràng buộc hành vi:** Grant không vượt quyền inviter; revoke có xác nhận và hiệu lực backend; portal switch theo quyền.

**Data invariants:** StaffGrant, role/scope mapping, invite proof, audit history; FK identity/facility khi áp dụng, unique active grant, expiry; revoke không xóa lịch sử.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Admin / Staff, Roles & Scope; Internal Staff Login. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![IAM-02 — Nhân sự & phân quyền](../wireframes/IAM-02.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Admin Staff list/detail, invitation/provision form, role/scope selector, trạng thái grant, revoke confirm; Staff Login và Internal Shell portal switch chỉ menu được cấp; denied screen.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Nhân sự & phân quyền | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Invitation form: identity, role, site, expiry; Staff detail và revoke; internal portal switch |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Grant không vượt quyền inviter; revoke có xác nhận và hiệu lực backend; portal switch theo quyền |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm nhân viên | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Role | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Facility | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Nhân viên | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Role | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Scope | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Grant status | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Thao tác | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Mời nhân viên | CTA / row action | Grant không vượt quyền inviter; revoke có xác nhận và hiệu lực backend; portal switch theo quyền |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không cho public tự đăng ký Staff; không show quyền ngoài scope. Mọi biến thể phải giữ được thao tác chính và điều kiện: Grant không vượt quyền inviter; revoke có xác nhận và hiệu lực backend; portal switch theo quyền. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET staff/grants, POST provision/invite/accept/revoke; validate actor authority, no privilege escalation, site scope; session revalidation; audit mọi thay đổi.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Grant không vượt quyền inviter; revoke có xác nhận và hiệu lực backend; portal switch theo quyền |
| Transaction / retry | StaffGrant, role/scope mapping, invite proof, audit history; FK identity/facility khi áp dụng, unique active grant, expiry; revoke không xóa lịch sử. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

StaffGrant, role/scope mapping, invite proof, audit history; FK identity/facility khi áp dụng, unique active grant, expiry; revoke không xóa lịch sử.

**Tiêu chí read-back riêng:** Grant và audit đúng actor/scope; revoke hiệu lực, nghiệp vụ lịch sử còn nguyên.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Staff identity
- internal routing
- grants
- audit

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/002-identity-access/spec.md) · [spec.md](../../../specs/027-platform-admin-audit-governance/spec.md); reuse: [ProductionStaffDirectoryHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionStaffDirectoryHttp.java) · [ProductionIamInvitationHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionIamInvitationHttp.java) · [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [ProductionStaffDirectoryHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionStaffDirectoryHttp.java) · [ProductionIamInvitationHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionIamInvitationHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có staff provisioning/scope và Internal Shell; Courier provisioning và toàn bộ resource matrix còn cần xác minh.

**M0-v1 runtime binding (02/12/2026, LOCAL/TEST):**
[accepted contract](../../../contracts/m0-foundation/README.md) và
[Workforce OpenAPI](../../../contracts/openapi/workforce-management.yaml) quy định
namespace `/api/v1/admin/workforce`, invitation/state/site commands và receipt;
route `/admin/security/staff?tab=workforce` tái sử dụng Internal Shell/session.
Identity `StaffAdministration`/`WorkforceCommands`/`WorkforceQueries` phối hợp qua
Workflow với Dispatch `WorkforceSiteAssignments`; V53 giữ assignment canonical,
audit/receipt và thu hồi session trong cùng transaction. Không thay frozen Staff
directory, không tạo HR facts hoặc cấp Finance/Pricing authority qua Workforce.
Trạng thái publication/acceptance và evidence mới nhất chỉ ở
[Task Directory checkpoint](../README.md#m0-hoang-workforce-20261202).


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
| IAM-02-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Identity Admin cấp Staff test tại site A; chấp nhận lời mời, login /ops theo route thật; kiểm portal switch rồi revoke. | Grant và audit đúng actor/scope; revoke hiệu lực, nghiệp vụ lịch sử còn nguyên. |
| IAM-02-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Grant không vượt quyền inviter; revoke có xác nhận và hiệu lực backend; portal switch theo quyền; Không cho public tự đăng ký Staff; không show quyền ngoài scope |
| IAM-02-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Grant và audit đúng actor/scope; revoke hiệu lực, nghiệp vụ lịch sử còn nguyên. |
| IAM-02-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Grant và audit đúng actor/scope; revoke hiệu lực, nghiệp vụ lịch sử còn nguyên; không tạo thêm side effect khi chỉ đọc. |
| IAM-02-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Customer login Staff | Từ chối context staff |
| IAM-02-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Staff site A gọi B | Không lộ dữ liệu B |
| IAM-02-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Invite hết hạn | Không cấp membership/grant |
| IAM-02-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Cấp role vượt quyền | Từ chối và không đổi grant |

**Toàn bộ negative coverage gốc cần bảo toàn:** Customer login staff, Staff site A gọi site B, invite hết hạn, cấp role vượt quyền; chặn.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Staff không tự đăng ký quyền từ Public.
- [x] Thu hồi grant làm mất quyền.
- [x] Staff chỉ thấy workspace/site được cấp.
- [x] Grant và audit đúng actor/scope; revoke hiệu lực, nghiệp vụ lịch sử còn nguyên.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#iam-02).

Nghiệm thu trong accepted M0-v1 LOCAL/TEST: [current integrated evidence](../README.md#m0-hoang-closure-20261202), actual develop0f99018, full required CI và source-bound Compose/API/PG/browser sau merge. Shared Mobile/ba máy hoặc security purpose tương lai không được suy ra từ checklist này. Trạng thái chỉ ở Task Directory.

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Giữ nguyên business approval và tách quyền runtime; không nhầm với reviewer của nhóm dev.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
