# [MER-03] Merchant Staff Invitation và Facility Membership

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `MER-03` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#mer-03) (nguồn duy nhất) |
| Branch đề xuất | `feature/mer-03` |
| Portal / menu | Merchant / Staff & Permissions, Facilities |
| Dependency tham chiếu (xem increment bên dưới) | [MER-02.a](../03-nam/MER-02.md) |
| Đầu ra được dùng bởi | [MER-04](../03-nam/MER-04.md), [INT-01](../03-nam/INT-01.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §6, §9 R04–09, §17 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện merchant staff invitation và facility membership trong phạm vi Merchant / Staff & Permissions, Facilities. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [MER-02](../03-nam/MER-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Merchant Owner/authorized Manager, invited staff.

**Không thuộc phạm vi / tránh dư thừa:** Không dùng chung tài khoản Owner; không tạo role vượt quyền. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** Không có legacy ID trực tiếp; theo canonical spec tại mục7, không suy diễn DONE.

## 3. Business workflow & rules

1. Mời nhân viên với role/scope được phép.
2. Token có hạn, revoke và accept đúng identity.
3. Cấu hình facility/pickup points.
4. Thu hồi quyền và lưu audit.

**R08 SOURCE/TEST amendment:** Owner approved
MER03-FINANCE-INVITATION-TEST-1 (`ea8aaedc`), using the existing verified
Owner → invitation → accepted OPERATOR membership workflow for exactly three
explicit Organization-level financial reads. See the
[accepted bounded contract](../../implementation/organization-team-contract.proposed.md#mer03-finance-invitation-test-1--accepted-isolated-amendment).
Manager ceilings, default-off behavior and all current authorization remain in
force. This does not authorize shared-target activation or complete M5.4-02.

**Ràng buộc hành vi:** Token đúng identity/expiry; revoke có xác nhận; một membership hợp lệ theo policy.

**Data invariants:** MerchantMembership, Invitation, role/scope mapping, Facility, audit; FK identity/org/site, unique active membership, token hash/expiry, concurrency lock.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Merchant / Staff & Permissions, Facilities. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![MER-03 — Nhân sự doanh nghiệp](../wireframes/MER-03.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Staff & Permissions list có role/facility/status; invite dialog email, role, site, expiry theo policy; Invitations list resend/revoke; accept screen, Facilities form; đổi quyền và revoke confirm.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Nhân sự doanh nghiệp | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Invite dialog email/role/site/expiry; invitations list, accept/revoke; facility form |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Token đúng identity/expiry; revoke có xác nhận; một membership hợp lệ theo policy |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm thành viên | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Role | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Facility | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Thành viên | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Role | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Facility | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Thao tác | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Mời thành viên | CTA / row action | Token đúng identity/expiry; revoke có xác nhận; một membership hợp lệ theo policy |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không dùng chung tài khoản Owner; không tạo role vượt quyền. Mọi biến thể phải giữ được thao tác chính và điều kiện: Token đúng identity/expiry; revoke có xác nhận; một membership hợp lệ theo policy. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST invite/accept/revoke, GET memberships/facilities, PATCH allowed scopes; validate inviter grant ceiling, verified identity, expiry/replay; atomic accept, revoke sessions theo policy.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Token đúng identity/expiry; revoke có xác nhận; một membership hợp lệ theo policy |
| Transaction / retry | MerchantMembership, Invitation, role/scope mapping, Facility, audit; FK identity/org/site, unique active membership, token hash/expiry, concurrency lock. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

MerchantMembership, Invitation, role/scope mapping, Facility, audit; FK identity/org/site, unique active membership, token hash/expiry, concurrency lock.

**Tiêu chí read-back riêng:** Một membership đúng org/site, invite consumed một lần, revoke effective và audit đầy đủ.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Membership
- invitations
- merchant settings

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/003-sender-merchant-onboarding/spec.md) · [spec.md](../../../specs/008-parcel-label-merchant-fulfillment/spec.md); reuse: [BusinessFacilities.tsx](../../../app/frontend/web/src/customer/BusinessFacilities.tsx) · [BusinessWorkspaceHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessWorkspaceHttp.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [BusinessWorkspaceHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessWorkspaceHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có team/facility primitives; full invitation/membership task cần xác minh scope và consumer evidence.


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
| MER-03-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Owner mời Operator tại facility A; người nhận verify và accept, login Merchant workspace; revoke, kiểm lại quyền. | Một membership đúng org/site, invite consumed một lần, revoke effective và audit đầy đủ. |
| MER-03-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Token đúng identity/expiry; revoke có xác nhận; một membership hợp lệ theo policy; Không dùng chung tài khoản Owner; không tạo role vượt quyền |
| MER-03-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Một membership đúng org/site, invite consumed một lần, revoke effective và audit đầy đủ. |
| MER-03-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Một membership đúng org/site, invite consumed một lần, revoke effective và audit đầy đủ; không tạo thêm side effect khi chỉ đọc. |
| MER-03-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Token hết hạn hoặc sai identity | Không accept |
| MER-03-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Inviter vượt grant ceiling | Từ chối |
| MER-03-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Concurrent accept | Một membership hợp lệ |
| MER-03-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Tenant khác | Không xem/sửa thành viên |

**Toàn bộ negative coverage gốc cần bảo toàn:** Token hết hạn/sai identity, inviter vượt quyền, concurrent accept, tenant khác; deny.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Sai người hoặc token hết hạn không accept.
- [ ] Không cấp quyền vượt người mời.
- [ ] Hai accept đồng thời chỉ một membership.
- [ ] Một membership đúng org/site, invite consumed một lần, revoke effective và audit đầy đủ.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#mer-03).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tạo mật khẩu thay nhân viên, không cross-tenant.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
