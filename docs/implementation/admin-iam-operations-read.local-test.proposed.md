# D7 — Trạng thái lời mời và lịch sử thao tác IAM

**Cập nhật2026-11-27: Owner đã trả lời “tôi duyệt” cho D7A–D7C.**
[ADR0023](../architecture/decisions/ADR-0023-ordinary-iam-operations-read.md) và
[accepted OpenAPI](../../contracts/openapi/admin-iam-operations.yaml) đóng băng
phạm vi source/test này. Nội dung PROPOSED bên dưới giữ làm lịch sử review;
runtime/full acceptance chỉ được ghi sau khi có evidence thực thi.

**Kết quả hiện hành: COMPONENT_SOURCE_TEST_READY trong đúng phạm vi D7.**
Hai read APIs, UI6–7–8–9, PostgreSQL/SMTP/HTTPS/Docker đã được kiểm thử thật.
Xem [kết quả và giới hạn](admin-personnel-security-v1.md#d7-approved-implementation-and-verification--2026-11-27)
và [hướng dẫn chạy](../runbooks/local-iam-operations.md). Các dòng PROPOSED và
expected evidence bên dưới là nội dung đã review, không phải trạng thái hiện tại.

Ngày2026-11-27. **PROPOSED — CHƯA ĐƯỢC DUYỆT API/CAPABILITY, CHƯA CÓ RUNTIME.**
Owner yêu cầu hoàn thiện core xuyên mục6–9 theo tài liệu. Bước này chuẩn bị đúng
hai read capability còn thiếu; không suy “tiếp tục làm” thành duyệt wire/quyền mới.
[Bản OpenAPI cụ thể](admin-iam-operations-read.contract.proposed.json) và
[bộ kiểm tra](../../contracts/iam-operations-review/validate.mjs) chỉ để review.

## Mục tiêu và nguồn yêu cầu

Luồng đích: IAM cấp tài khoản thường → biết trạng thái gửi lời mời được ghi nhận
→ người nhận tự xác minh/đặt mật khẩu → IAM khóa/mở lại theo policy → xem audit
các thao tác chính mình đã thực hiện trên tài khoản đó → đăng xuất.
Không cần làm general log explorer, queue control hay audit toàn hệ thống trước.
Đây là hỗ trợ Identity/E2E-06, không phải nghiệm thu luồng vận đơn của toàn dự án.

| Nguồn có thẩm quyền | Mapping và giới hạn |
|---|---|
| Admin Full DOCX0469–0493 / ADM-12 |Provisioning, lời mời, revocation và access history; không đặt mật khẩu hộ |
| Admin Full DOCX0522–0546 / ADM-14 |Quan sát kết quả integration thật, không lộ secret hoặc fake health |
| Admin Full DOCX0575–0599 / ADM-16 |Trace thao tác Identity theo phạm vi, immutable audit; chưa phải quyền Auditor R32 |
| Admin Full DOCX0602–0624 / ADM-17 |Current context, không cộng quyền, liên kết từ tài khoản/công việc riêng |
| North Star2/3/6/9 |Tái sử dụng source, controlled amendment cho API/quyền, kiểm thử thật và không full-menu acceptance giả |
| [Spec002](../../specs/002-identity-access/spec.md), [ADR-0019](../architecture/decisions/ADR-0019-local-test-iam-invitations.md), [ADR-0020](../architecture/decisions/ADR-0020-iam-invitation-unavailable-contract.md) |Accepted IAM lifecycle, outbox, admission; chưa có read wire này |
| [Spec027](../../specs/027-platform-admin-audit-governance/spec.md), [design027](../../specs/027-platform-admin-audit-governance/design.md) |BC036 audit, least privilege; exact readers/permission còn phải review |

Admin Full DOCX SHA256 đã đối chiếu:
`58f43be7ba88255fb1483fe3c3222f02822e2a668c6079d785d168f4d7987a46`.
Đoạn theo XML `w:body//w:p` (gồm ô bảng), không phải số trang. Mở rộng
ADM-18–23 vẫn là proposed; D7 không hoàn tất chúng hoặc sửa taxonomy9 menu.

### Source inventory thực tế

- `JdbcInvitationOutbox`/V5: status PENDING/LEASED/SENT/FAILED/EXPIRED, attempts,
  created/expires/next-attempt/finished timestamps và finite last_outcome có thật.
  `SENT` nghĩa transport ghi nhận provider accepted; không chứng minh inbox nhận,
  email được mở hoặc tài khoản đã kích hoạt. Mất ACK có thể gửi trùng theo at-least-once.
- `JdbcIdentityProvisionStore`: `IDENTITY_ACCOUNT_PROVISIONED`.
- `JdbcIdentityAdministrationStore`: `IDENTITY_INVITATION_RESENT`,
  `IDENTITY_ACCOUNT_DISABLED`, `IDENTITY_ACCOUNT_REACTIVATED`.
  Cả bốn source `IDENTITY_APPLICATION`, actor/target là account FK thật.
- Audit có thể chứa lý do tự nhập và correlation ID. D7 không SELECT/trả chúng.
  Activation và session history có nguồn/authority khác; không đổi tên bốn event
  trên thành toàn bộ lịch sử credential hoặc audit grant.
- V3 cấp runtime SELECT/INSERT audit, V5 cấp SELECT outbox. Không cần role/ACL mới.
  V3 có target/time và actor/time indexes. Outbox không có index account/time
  chuyên biệt: phải đo query plan trên fixture và giữ timeout3s; không hứa hiệu
  năng hay âm thầm thêm migration để vượt kiểm tra.

## D7A — Authority, môi trường, transaction

Controlled amendment **chỉ Local/Test**, current exact IAM:
`IDENTITY_MANAGEMENT / IDENTITY / current ACTIVE SYSTEM realm` qua persisted
SYSTEM admission và transaction/administration lock hiện hữu, kiểm tra trước/sau.
Không cho Dashboard READ/Technical/Auditor/Customer/Staff tự có reader này.
Tài khoản IAM không nhận `audit.read` Merchant hoặc `ADMIN_TECHNICAL_READ` mới.

Target được kiểm tra bằng same current management authority như getIdentityAccount,
**thêm loại trừ** self, bootstrap Root, `local_admin_registered`, mọi Staff/Customer,
khác Realm hoặc mixed/non-IAM grants. Chỉ exact một cặp IAM trong Realm hiện hành;
PENDING_ACTIVATION/ACTIVE/DISABLED hợp lệ nếu quyền target còn thuộc phạm vi.
Không đọc tài khoản đã rời phạm vi để suy lại quyền lịch sử. Missing/foreign/self/
Root/dedicated target cùng404, không lộ loại tài khoản. Admission kiểm tra trước
target existence/query validation nhạy cảm. Path UUID canonical, nonzero; thiếu
authority403, invalid session401. Không username/email lookup hoặc enumeration list.

Flag mới `identity.iam-operations-read.enabled=false` mặc định. Bật chỉ khi
identity/postgres, SANDBOX, direct TLS, forwarded NONE, Admin enabled và physical
Admin binding đúng LOCAL/TEST. Không phụ thuộc physical Staff binding. Docker
opt-in chỉ được thêm sau approval, không bind/provision/reset volume tự động.
Flag/physical binding/storage/audit lỗi503; không biến thành empty/null thành công.

Không yêu cầu sender/maintenance đang healthy để đọc persisted state: chính read
này giúp biết bản ghi đang có dù delivery bị tắt. **Không trả worker health**, SMTP
credentials/provider config hoặc suy backlog/dead-letter từ một bản ghi.

Mỗi200 có đúng một append-only read audit cùng transaction, kể cả null/empty:

| GET | event_type | actor_id | target_id | source | reason cố định |
|---|---|---|---|---|---|
|delivery|`IAM_INVITATION_DELIVERY_READ`|current actor|target account|IDENTITY_APPLICATION|`Scoped ordinary IAM invitation delivery read`|
|events|`IAM_OWN_ADMIN_EVENTS_READ`|current actor|target account|IDENTITY_APPLICATION|`Own IAM administration events read`|

Target là account thật, đúng FK V3. Final authority/binding/expiry hoặc INSERT lỗi
rollback audit và không xuất body. Không dùng cách thay target sang Realm; không
mở lại list Staff/D4B-1. Read không purge/claim/retry/decrypt, sửa account/proof/
receipt/session/outbox/grant hoặc kéo dài idle. Lặp GET tạo read audit riêng theo
lượt; nó không phải receipt xác nhận command đã thành công và không được tự động
thử lại POST hoặc mở khóa giao diện OUTCOME_UNKNOWN.

## D7B — Hai GET/DTO cụ thể

Server prefix `/api/v1`. GET không body; không query lạ/trùng; request ID do guard
kiểm soát. All responses `Cache-Control: no-store`, safe UUID `X-Request-Id`.
Chỉ errors400 VALIDATION_FAILED,401 SESSION_INVALID,403 AUTHORITY_REQUIRED,
404 ACCOUNT_NOT_ACCESSIBLE,503 SERVICE_UNAVAILABLE. Không echo input/SQL/provider.

### GET `/admin/users/{accountId}/invitation-delivery`

Không query. Response đóng:

```json
{
  "accountId":"<target UUID>",
  "observedAt":"<server UTC instant>",
  "coverage":"LATEST_ORDINARY_IAM_INVITATION",
  "invitation":{
    "createdAt":"<UTC>","expiresAt":"<UTC>",
    "status":"PENDING|LEASED|SENT|FAILED|EXPIRED",
    "attempts":0,"nextAttemptAt":"<UTC>",
    "lastOutcome":null,"finishedAt":null
  }
}
```

invitation nullable: **không có bản ghi ordinary invitation trong phạm vi**,
không có nghĩa chưa từng được gửi hoặc nguồn unavailable. Nếu có, chọn latest
`(created_at,id) DESC LIMIT1`, account/Realm/purpose INVITATION/format1, loại trừ
Root/Admin registered; predicate trước LIMIT. Không lọc mất các bản ghi SENT/
FAILED/EXPIRED hoặc proof cũ revoked/consumed, vì đó là trạng thái giao vận lưu
trữ chứ không phải “lời mời còn dùng được”. Giữ nguyên nextAttemptAt persisted
(không phải lịch retry chắc chắn). Không SELECT ciphertext/nonce, token/hash,
proof/message/lease IDs, email/username/destination hoặc verifier/encryption key IDs.

attempts là số claim, không phải số mail đã nhận. lastOutcome là null hoặc đúng
SENT/TRANSIENT_FAILURE/PERMANENT_FAILURE/NOT_ELIGIBLE/ATTEMPTS_EXHAUSTED.
finishedAt null cho PENDING/LEASED, bắt buộc timestamp cho terminal states.
observedAt là lúc query trong cùng transaction, không phải lần worker heartbeat.
UI ghi rõ trạng thái có thể đã thay đổi sau khi đọc, không suy email verified.
Validate server/parser: expiresAt=createdAt+24h, createdAt<=observedAt,
createdAt<=nextAttemptAt<=expiresAt và createdAt<=finishedAt<=observedAt nếu có;
no future created/finished timestamps. LEASED/SENT/FAILED có attempts>=1.
PENDING/LEASED chỉ lastOutcome null hoặc TRANSIENT_FAILURE; SENT→SENT,
FAILED→PERMANENT_FAILURE/ATTEMPTS_EXHAUSTED; EXPIRED→NOT_ELIGIBLE. Một record
không đáp ứng invariants làm503, không normalize thành trạng thái an toàn.

### GET `/admin/users/{accountId}/my-administration-events`

Required from/to canonical UTC Instant0/3/6 decimal digits, inclusive/exclusive,
from<to, tối đa31 ngày, to<=server now. Optional type đúng bốn codes dưới; limit
1–50 default25; before canonical base64url<=512. Không actorId/Realm/query scope.

Predicate cố định, server lấy actor/Realm từ admission, target từ path đã authorize:

```sql
actor_id = current_actor_id AND target_id = authorized_target_id
AND source = 'IDENTITY_APPLICATION'
AND event_type IN ('IDENTITY_ACCOUNT_PROVISIONED','IDENTITY_INVITATION_RESENT',
                   'IDENTITY_ACCOUNT_DISABLED','IDENTITY_ACCOUNT_REACTIVATED')
AND occurred_at >= :from AND occurred_at < :to
```

Response `{accountId,scope:"CURRENT_ACTOR_TARGET_ACCOUNT",items,nextCursor}`;
item **chỉ** `{id,type,occurredAt}`. Không raw reason/request ID, contact, snapshot
grant, session hoặc audit người khác. Authoritative current actor/target implicit
qua context/path. Empty chỉ là không có một trong bốn event do mình thực hiện
trong cửa sổ này; không chứng minh target chưa có hoạt động do người khác.

Keyset desc `(occurred_at,id)`, so UUID theo thứ tự PostgreSQL unsigned. Cursor
canonical UTF8 JSON tuple
`[1,actorUUID,realmUUID,targetUUID,from,to,typeOrNull,lastAt,lastId]`, không padding,
bound đủ subject/Realm/target/filter/window. Boundary nằm trong window; malformed/
foreign tuple400 trước source read. Đây là untrusted boundary, không authority,
không HMAC requirement; every page reauthorizes. Giữ window khi đổi trang; nguồn
có thể nhận thêm event trễ nên không tuyên bố snapshot repeatable/global total.

## D7C — UI nối các mục, giữ đúng quyền

Chỉ hiện với current IAM đã có, giữ nguyên9 menu cha/23 IDs:

- Mục6 chi tiết tài khoản thường: link **Trạng thái lời mời** và **Thao tác của
  tôi trên tài khoản này**; không hiện cho self/Root/dedicated/Staff.
- Mục7: view riêng **Lời mời IAM** `/admin/platform/iam-invitations`, chọn UUID
  target hoặc tới từ link chi tiết, rồi đọc delivery. Không làm IAM có technical
  health toàn hệ thống. Các module config/flag/release/recovery giữ trạng thái.
- Mục8: view riêng **Thao tác IAM của tôi** `/admin/audit/iam`, target/window/type/
  paging theo contract. Không thay `/admin/audit` Merchant, không gọi đó là audit
  mọi nhân viên hoặc mở auditor role chỉ đọc thành IAM management.
- Mục9: liên kết về hai view với chú thích quyền/phạm vi; không tạo task inbox
  hoặc Notification Center từ audit/outbox. Dùng self-profile/session hiện có.

Route/query UI chỉ dùng target UUID đã validated; bearer vẫn private. Clear old
rows/metadata ngay khi đổi target/tab/window/authVersion/logout/401, bỏ late body;
không private storage. Loading/authorized null-empty/unavailable/forbidden/404/
retry riêng, không raw diagnostics. No auto-poll/retry/send/replay/export button.
SENT label **Nhà cung cấp đã nhận yêu cầu gửi**, không “Email đã tới người nhận”.
No original audit reason reveal. Refresh thao tác tường minh; no invented totals.

## Task order và gate bắt buộc sau approval

- [x] Kiểm kê source canonical, docs/hash, quyền/DDL/read-audit FK và contract gap.
- [x] Chuẩn bị exact OpenAPI proposal + fixtures/schema/ref/mutation controls.
- [x] Owner duyệt D7A authority, D7B wire/audit và D7C Local/Test/UI.
- [x] Freeze accepted packet/ADR; test authority/target/query/DTO trước hoặc cùng code.
- [x] Identity projection/application/HTTP/config, shared current admission/transaction.
- [x] UI typed parsers, route links/cancel/privacy and existing read/command regressions.
- [x] Real PG index/query plan/timeout/rollback/concurrency; consolidated Docker HTTPS.
- [x] Source fingerprints, traceability và honest readiness theo phạm vi PASS.

| Gate | Expected evidence — chưa chạy runtime |
|---|---|
|D7-01|Ordinary IAM provision/resend tạo outbox thật; source query latest đúng và no secret columns; current-target eligibility trước limit |
|D7-02|Real SMTP provider acceptance→SENT; transient/permanent/exhaustion/expiry metadata; lost ACK không suy delivered; sending off vẫn đọc được persisted record |
|D7-03|No row/null phân biệt503; malformed persisted state fail503; raw ciphertext/destination/reason/correlation/private keys không tới DTO |
|D7-04|Real provision/resend/disable/reactivate audit; actor/target/type/time/keyset đúng; other actor/session/Customer/Staff/read-audit excluded |
|D7-05|Anonymous/expired/revoked/inactive Realm; dedicated READ/Technical/Customer/Staff denied; same404 for foreign/self/Root/dedicated target, no enumeration |
|D7-06|Canonical window/body/query/cursor/limit, cursor actor/Realm/target/filter tamper, timestamp ties/UUID ordering; no duplicate in stable source |
|D7-07|One read audit correct actor/target/source/fixed reason; final expiry/grant/binding loss/audit INSERT failure rollback; no session activity extension/business writes |
|D7-08|Wrong profiles/TLS/env/flag/default-off fail closed; source timeout with existing indexes; no migration/index addition without review |
|D7-09|Actual SMTP→PG→HTTPS UI6→7→8→9→logout and cross-authority denials; loading/retry/masked/mobile/keyboard/storage/late-body; command unknown state not resolved by observation |

Passing schema fixtures is **PROPOSAL_CONTRACT_ONLY_NOT_RUNTIME**, not API approval,
implementation/DB/browser evidence or full ADM-12/14/16/17/Spec027/menu acceptance.
No commit/push, new live grants, schema/ACL/provider, S3 or production deployment.
