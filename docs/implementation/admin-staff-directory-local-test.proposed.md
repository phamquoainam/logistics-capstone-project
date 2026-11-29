# Đề xuất D4 Staff Directory trong môi trường Local Test

Ngày 2026-11-26. Trạng thái **D4A–D4C ĐÃ ĐƯỢC OWNER DUYỆT CHO SOURCE/TEST**.
Owner xác nhận trong chat: “tooi duyet”, trả lời trực tiếp yêu cầu duyệt gói này.
Xem [ADR-0021](../architecture/decisions/ADR-0021-local-staff-directory.md).
Các nhãn đề xuất bên dưới giữ nguyên làm lịch sử nội dung đã được duyệt; không
đồng nghĩa hoàn tất implementation, acceptance toàn mục6 hoặc rollout thật.
Owner sau đó giữ D4B cũ và tạm dừng audit danh sách. Vì V3 target_id chỉ tham chiếu
tài khoản, list hiện phải fail503, không đọc/xuất dữ liệu hoặc bỏ audit. Chỉ tiếp
tục detail theo Staff ID với audit target Staff account; xem ADR-0021 và
[D4B-1 chưa được chọn](admin-staff-directory-audit-binding.delta.md).
Yêu cầu hiện tại của Owner: tiếp tục mục6 theo North Star và đặc tả Admin sau
khi Owner đã kiểm tra thành công luồng IAM. D1–D3 chỉ duyệt IAM cùng SYSTEM realm;
không suy diễn sự phê duyệt đó thành quyền đọc hoặc quản trị Staff.

Đề xuất D4 mở danh sách và chi tiết **danh tính Staff CSKH đã đăng ký trong nguồn
Local/Test hiện hữu**. Nó giúp quản trị viên nhận biết nhân sự có danh tính nội bộ,
phục vụ dependency Identity của E2E Support/Claim. Chưa tạo hồ sơ lao động, phân
công Station/Hub, MFA, Access Request hoặc cấp thêm quyền nghiệp vụ.

## Nguồn yêu cầu và kiểm kê đã xác minh

| Nguồn | Điều khoản liên quan | Kết quả đối chiếu |
|---|---|---|
| Admin Full DOCX, đoạn0469–0493 | Staff directory, employment/unit, provisioning, security, role/scope, access request/history | Business target rộng hơn IAM. D4 chỉ bổ sung phần danh tính có nguồn; phần employment/unit phải hiển thị chưa khả dụng. |
| Admin Full DOCX, đoạn0549–0572 | Events, incident register, PII, privileged review, retention | ADM-15 cần contract/policy riêng; D4 không làm incident hay đọc session/audit rộng. |
| Admin Full DOCX, đoạn0720–0738 | Privacy, retention, legal hold | ADM-23 là proposed extension; không tự đặt retention period, export hoặc deletion. |
| Carrier Full DOCX, đoạn0482–0486 | Assignment dùng active grants; Ops không tạo Staff Identity/role | Không nhân bản pool phân công, tự cấp Staff role hoặc ghi nguồn vận hành từ Admin. |
| [North Star](../../../ARGOPOST_PROJECT_NORTH_STAR.md), mục2/3/8/9 | E2E-first, canonical owner, reuse, controlled amendment | Source/test, read-only projection; không tự đổi quyền hoặc kích hoạt môi trường thật. |
| [Spec027](../../specs/027-platform-admin-audit-governance/spec.md), BC031/306/313/314 | Admin authority, staff delegation, Identity events/history | Các BC này vẫn BLOCKED_FOR_IMPLEMENTATION/DECISION_REQUIRED. D4 là dependency tối thiểu, không nghiệm thu các BC đó. |
| [ADR-0015](../architecture/decisions/ADR-0015-local-staff-and-private-claim-evidence.md) và V36/V37 | Dedicated Staff audience, pending activation, business grants riêng | Tái sử dụng danh tính Staff CSKH; không biến account ACTIVE thành có quyền triage/handle. |
| [ADR-0019](../architecture/decisions/ADR-0019-local-test-iam-invitations.md) | Chỉ exact IAM pair, Staff riêng | Cần Owner duyệt explicit khả năng đọc Staff của IAM cho D4. |

Admin DOCX ngoài repo và bản tại `docs/business-references` có cùng SHA-256:
`58f43be7ba88255fb1483fe3c3222f02822e2a668c6079d785d168f4d7987a46`.
Đoạn văn đánh số theo thứ tự `w:body//w:p`, gồm cả ô bảng, trong bản trích nội bộ
`.demo/menu6-review/Administration_Console_Admin.txt`. Đây là số đoạn, không phải trang.

### Dữ liệu đã có và phần thực sự còn thiếu

`identity.local_staff_principal` tại V36 có `account_id`, exact email binding,
purpose SUPPORT, môi trường LOCAL/TEST, state PENDING/ACTIVE/CANCELLED, version và
provenance. `identity.user_account` có username, display name, account status,
verified flag và version. Hai state phải được trình bày riêng; không gọi chúng là
employment status. V36 đã GRANT SELECT marker table cho runtime ở dòng109; không
cần thêm DDL/ACL, writer role hoặc operator để xây projection này.

V36/V37 không phải sổ nhân sự toàn hãng: không có employment status, đơn vị lao
động hoặc Station/Hub assignment được duyệt cho Admin. Source owner nghiệp vụ
Orders giữ Support grants; danh tính Staff được đăng ký không tự có quyền xử lý
Ticket/Claim. SYSTEM IAM, dedicated Admin/Root, Customer và Merchant membership
không phải các hàng Staff trong D4.

Thiếu hiện tại: hai read API, bộ lọc principal/environment chính xác, scoped
admission cho người đọc, DTO đã che liên hệ, audit và UI dùng nguồn đó. Không có
accepted Staff directory reader; không dùng endpoint IAM `/admin/users` để lách
guard bảo vệ dedicated Staff.

## D4A Quyền đọc và ranh giới cần duyệt

Cho phép **current exact IDENTITY_MANAGEMENT / IDENTITY / current ACTIVE SYSTEM
realm** đọc projection Staff CSKH trong cùng database Local/Test đã bind. Đây là
controlled amendment bổ sung đúng hai read capability cho IAM; không thêm role
R28–R32 vào runtime allowlist, sửa grant pair, hoặc cấp role/grant mặc định.

Trước và sau đọc: dùng cùng current-session/account/authVersion/realm admission
và transaction guard như `IdentityAdministration.execute`; kiểm tra cả
`identity.local_admin_environment_matches(environment)` và
`identity.local_staff_environment_matches(environment)` trên chính datasource.
Hai binding phải cùng LOCAL hoặc cùng TEST, cùng physical database. Không đọc
environment label hoặc thông tin từ caller làm authority. Audience phải SYSTEM;
Staff/Customer/Admin READ đơn lẻ không được dùng API này.

Đặt chức năng mới trong Identity, reuse existing transaction/admission, không tạo
auth engine hoặc join bảng private của Orders/Merchant. Tuyệt đối không đi qua
IAM target mutation để disable/reactivate/resend Staff. D4 không có write button,
password reset, invite, session revoke, offboarding hoặc business assignment.

## D4B Hợp đồng đọc đề xuất

Máy đọc được: [OpenAPI proposal](admin-staff-directory-contract.proposed.json).
Server base `/api/v1`; các API dưới đây **chưa tồn tại** và không thay accepted
`contracts/openapi/identity-access.yaml` trước khi duyệt.

| API | Input | Output200 |
|---|---|---|
| `GET /api/v1/admin/staff` | `after`: optional nonzero UUID; `limit`:1–50, default25 | `{items, nextCursor, sources}`; không total count |
| `GET /api/v1/admin/staff/{accountId}` | Nonzero UUID | `{item, sources}`; đúng target được phép |

Item gồm đúng `id`, `username`, `displayName`, `emailMasked`, `accountStatus`,
`emailVerified`, `principalState`, `accountVersion`, `principalVersion`.
`sources` gồm employment, unitAssignments, accountSecurity, mỗi trường là
`SOURCE_NOT_IMPLEMENTED` trong D4. Không trả `null` như giá trị HR đã xác định,
fake MFA=false, session count=0, last activity hoặc tên site tự tạo.

Email được che ở backend, chỉ ký tự đầu + `•••` + domain; không trả exact email,
password hash, proof, token, outbox, operator receipt, IP hoặc device identifiers.
JSON objects đóng bằng `additionalProperties:false`. Không có avatar upload/S3
trong phạm vi này. Không cho client tự bật source availability.

Query lọc đúng registered principal purpose SUPPORT, principal environment đúng
binding và account/email binding hiện hữu. Bao gồm cả principal CANCELLED hoặc
account DISABLED để đọc trạng thái, không coi đó là eligible để thao tác nghiệp vụ.
Keyset theo account UUID tăng dần, exclusive `after`, fetch `limit+1`, trả tối đa
limit và cursor của item cuối nếu còn hàng. Không dùng count toàn hệ thống; empty
chỉ hợp lệ sau khi admission và hai binding đã được kiểm tra, nguồn thật trả rỗng.
Không cam kết snapshot xuyên trang; reload có thể phản ánh state mới.

Actor admission trước object lookup/validation nhạy cảm. Không nhận actor/scope/
environment trong URL/body; từ chối query lạ, query trùng, cursor invalid, JSON
body trên GET hoặc encoded path không canonical. Recheck authority mỗi trang và
chi tiết; cursor không chứa authority và không mở thêm phạm vi.

| HTTP | Ý nghĩa và xử lý |
|---|---|
|400 | VALIDATION_FAILED với cùng error shape Identity, không echo input |
|401 | SESSION_INVALID, xóa session client và về đăng nhập |
|403 | AUTHORITY_REQUIRED: thiếu exact IAM authority; không cấp quyền từ tên role |
|404 | ACCOUNT_NOT_ACCESSIBLE ở detail cho unknown/non-Staff/wrong environment; không lộ tồn tại |
|503 | SERVICE_UNAVAILABLE: flag tắt, binding/DB/audit/source unavailable; không trả items rỗng |

Mọi response có `Cache-Control:no-store`, safe server correlation `X-Request-Id`;
body lỗi reuse chính xác shape/code/schema Identity hiện hữu. Không đổi HTTP
authentication, CSRF, JWT lifetime, refresh, meaningful activity hoặc idle policy.
GET không có idempotency/If-Match vì không thay đổi trạng thái tài khoản. Versions
chỉ hiển thị, không phải lời hứa rằng có API update Staff.

### Audit và persistence

Reuse `identity.audit_entry`, runtime permissions hiện có. Mỗi read thành công
append một immutable event trong cùng transaction, trước khi xuất DTO:
`STAFF_DIRECTORY_READ` target là SYSTEM realm cho list, `STAFF_IDENTITY_READ`
target là principal account cho detail; actor là current IAM, source
`IDENTITY_APPLICATION`, reason cố định `Authorized masked Staff directory read`,
request_id là server correlation UUID. Không lưu payload, contact hoặc secret.
Mỗi retry GET có một audit read riêng; không có business mutation/receipt mới.
Audit failure trả503 và không xuất private DTO. Các transaction deny không tạo
success read event. Không sửa/xóa audit cũ để phục vụ màn hình.

No new table/column/function/grant/migration trong D4. Phải chứng minh bằng
PostgreSQL18 runtime-role test; nếu implementation phát hiện thiếu privilege hoặc
constraint thì dừng phần đó để bổ sung amendment, không tự GRANT hay sửa V36/V37.

## D4C Rollout source test và giao diện

Thêm flag đề xuất `identity.staff-directory.enabled`, default false. Chỉ được bật
trong identity/postgres + isolated physically bound Admin AND Staff LOCAL/TEST.
Flag true với dependency không hợp lệ phải fail startup; mất binding/DB sau
startup phải fail closed503. Production vẫn không được hỗ trợ.

Giữ nguyên 9 menu cha, ADM-12/15/23 và IAM tab đã kiểm thử. Thêm tab **Staff CSKH**
trong Nhân sự & Truy cập, dùng route đề xuất
`/admin/security/staff?tab=staff-directory`. Tab **Danh bạ IAM** vẫn là nguồn IAM
riêng. List/detail chỉ hiển thị masked data và nguồn employment/unit/security chưa
có; không đổi tên danh bạ CSKH thành danh bạ toàn hãng.

UI có loading, authorized empty, dependency unavailable, retry và denied. Clear
list/detail khi đổi subject/authority, logout,401 hoặc đổi tab; không giữ private
data trong local/session storage.503 không hiển thị số Staff=0. Không bật action
Staff từ các nút IAM đang có. API vẫn tự deny khi gọi trực tiếp.

Không tự bật Staff binding, tạo Staff account, cấp Support grant, chuyển database
hoặc seed employment trên stack người dùng đang chạy. Sau approval, acceptance
dùng cluster PG18 disposable riêng, fixture/offline Staff bootstrap được duyệt,
actual invitation/activation và browser TLS. Chỉ cập nhật runtime local của Owner
sau khi implementation đã kiểm thử và có hướng chạy rõ ràng.

## Acceptance phải đạt sau khi duyệt

| ID | Kiểm tra thực tế | Kết quả cần chứng minh |
|---|---|---|
| D4-01 | IAM đủ quyền, hai binding cùng TEST | List/detail đọc đúng canonical Staff; exact DTO; backend masking |
| D4-02 | Staff PENDING/ACTIVE/CANCELLED, account pending/active/disabled | Hai trạng thái đúng nguồn; không suy ra employment hoặc Support business eligibility |
| D4-03 | Customer, dedicated Admin READ, Staff, revoked IAM, inactive realm |401/403 tương ứng; không DTO/audit success/grant mutation |
| D4-04 | ID của IAM/Root/Customer, unknown, foreign environment | Detail404 cùng shape; list không có các principal đó |
| D4-05 | Actor hết hạn/thu hồi trong read, logout/late response | Guard before/after; UI clear, không private response stale |
| D4-06 | Flag tắt, thiếu/mismatch binding, DB hoặc audit lỗi | Fail closed startup/503; không empty-success hoặc dữ liệu một phần |
| D4-07 | Nhiều trang, malformed/duplicate/unknown query, limit bounds | Keyset không duplicate ở nguồn ổn định; mỗi trang reauthorize;400 không echo PII |
| D4-08 | Audit success và rollback | One immutable read event/read; không đổi account/principal/grant/proof/receipt; không PII |
| D4-09 | Runtime role và schema fingerprint | Query/audit chạy với ACL hiện có; không DDL/GRANT/migration hoặc operator credentials ở web |
| D4-10 | HTTPS Edge -> Staff tab -> detail -> reload -> revoke | Genuine backend/PG/browser, no API interception/fake data, no secret storage |

Sau D4 vẫn chưa hoàn thành Staff Directory theo toàn bộ đặc tả. Employment,
unit/site assignment, access request/approval, expiry/revocation, MFA/recovery và
access history cần các packet tiếp theo với canonical owners/policies riêng.
ADM-15 và ADM-23 giữ nguyên BLOCKED_CONTRACT, không tự nâng acceptance.

## Thứ tự triển khai sau khi Owner duyệt D4A D4B D4C

- [ ] Freeze approved contract và fixtures D4-01..10; cập nhật decision record.
- [ ] Implement shared Identity admission + read projection + audit, no migration.
- [ ] Add HTTP current-session/object checks và exact contract/security tests.
- [ ] Integrate Staff CSKH tab/list/detail và source unavailable states.
- [ ] Run focused unit/architecture/contract/PG18/runtime-ACL/HTTPS Edge gates.
- [ ] Record evidence, then provide runnable Local/Test configuration; no full menu acceptance claim.

## Fingerprints của baseline

| File | SHA-256 |
|---|---|
| North Star ngoài repo | `150c84dc1dc0613cfe7b36edfd2b0964778d11edb43d6dff43fb7741b3120375` |
| V36 Staff identity | `bca8e9281fe45407afa00970a80413488273c3e60f30492017451bafaacc4ac8` |
| V37 Support grants | `9187f9f5b63be43e1d4f56f5ef7763b4aa0e101c880f09756142f481291d54e1` |
| Accepted Identity OpenAPI | `499b9134871b38250e8056096dc9415c8b6b522531484325c9d3922846335171` |

Phê duyệt cần thiết: chấp nhận D4A quyền đọc cross-principal tối thiểu; D4B hai GET,
DTO/audit/error/pagination; D4C default-off Local/Test và tab mới. Không có mục nào
trong packet này tự đánh dấu ACCEPTED hoặc cho phép rollout thật.
