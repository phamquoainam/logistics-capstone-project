# Gói D5 Xem sự kiện phiên SYSTEM của chính mình

**Cập nhật2026-11-27: COMPONENT_SOURCE_TEST_READY trong phạm vi D5 đã duyệt.**
Backend, contract, UI và opt-in Docker Local/Test đã triển khai; focused gates,
PostgreSQL và lượt Docker/HTTPS/Edge thực tế đã PASS. Xem
[evidence](admin-personnel-security-v1.md#d5-own-system-session-history--2026-11-27)
và [runbook](../runbooks/local-security-events.md). Các câu “chưa triển khai/cần
duyệt” trong nội dung bên dưới thuộc bản review lịch sử, được cập nhật trạng thái
bởi ADR-0022 và evidence này. Không đổi trạng thái full ADM-15/Spec027/menu6.

- [x] D5A: current exact IAM admission, own canonical source, atomic self-read audit.
- [x] D5B: accepted bounded GET/closed DTO/cursor/errors; no schema/ACL amendment.
- [x] D5C: own-history UI, default-off configuration, explicit Local/Test Docker opt-in.
- [x] Focused contract/backend/frontend/PG and genuine Docker HTTPS verification.

Ngày2026-11-26. **D5A–D5C ĐƯỢC OWNER CHO TIẾP TỤC TRIỂN KHAI SOURCE/TEST**.
Owner yêu cầu “tiếp tục thực hiện” sau câu hỏi duyệt packet và xác nhận đây vẫn
là mục6. [ADR-0022](../architecture/decisions/ADR-0022-own-system-security-events.md)
ghi phạm vi. Nội dung đề xuất bên dưới giữ làm lịch sử review; không tự nghiệm
thu full ADM-15/Spec027 hoặc cho phép Production rollout.
Owner giao kiểm tra Staff và thực hiện bước tiếp theo của mục6. D5 là bước chuẩn
bị cho ADM-15; không suy việc duyệt D4 thành quyền xem audit bảo mật tổng thể.

Đề nghị bổ sung màn hình **Sự kiện bảo mật của tôi**, chỉ đọc sự kiện phiên SYSTEM
của chính tài khoản IAM đang đăng nhập. Dùng audit canonical sẵn có, không tạo
incident engine, dữ liệu giả hoặc mở quyền xem hoạt động người khác. Đây là phần
tối thiểu giúp kiểm chứng truy vết Identity của E2E-06 theo North Star; chưa hoàn
thành Security Events/ADM-15 hoặc Spec027 BC043/313/314.

## Nguồn và phát hiện đã kiểm tra

| Nguồn | Điều khoản hoặc code | Kết quả |
|---|---|---|
| Full Admin DOCX, đoạn0549–0572 | Security events, session activity, no destructive audit | Yêu cầu rộng hơn dữ liệu đã có; không gọi own history là telemetry toàn hệ thống. |
| [Spec027](../../specs/027-platform-admin-audit-governance/spec.md) BC043/313/314 | Least privilege, audit append-only, permission DECISION_REQUIRED | Cần duyệt capability/wire cụ thể trước code. |
| [Feature002 tasks](../../specs/002-identity-access/tasks.md), dòng489 | Activity feed/audit-query pagination chưa thuộc contract slice | Không có reader đã duyệt để lắp UI trực tiếp. |
| `IdentitySessions` + `JdbcIdentitySessionStore.audit` | Bốn SYSTEM event types, source IDENTITY_APPLICATION, actor=target=account | Có nguồn canonical để đọc own session events. Staff dùng prefix STAFF_, Customer dùng CUSTOMER_, source riêng. |
| V3 `identity.audit_entry` | account FK, runtime SELECT/INSERT, append-only history | Read audit target current actor account phù hợp FK; không cần migration/ACL. |
| [North Star](../../../ARGOPOST_PROJECT_NORTH_STAR.md) mục2/6/9 | E2E-first, change-based testing, controlled amendment | Chỉ đọc bounded Local/Test, không dựng governance engine trước critical path. |

Admin Full DOCX fingerprint đã đối chiếu:
`58f43be7ba88255fb1483fe3c3222f02822e2a668c6079d785d168f4d7987a46`.
Đoạn tính theo thứ tự XML `w:body//w:p`, gồm ô bảng; không phải số trang.

Failed authentication/unknown-user attempts không tạo bốn audit session events
này. Không đọc bảng limiter rồi gọi đó là log failed-auth; không suy IP/device,
severity, impossible travel, export anomaly hoặc incident status từ dữ liệu thiếu.
Chỉ ghi nhận refresh replay đã được engine phát hiện, không tuyên bố tìm được mọi
token abuse. Existing attempt/session policies và behavior giữ nguyên.

## D5A Phạm vi quyền và nguồn

Chỉ current exact `IDENTITY_MANAGEMENT / IDENTITY / current ACTIVE SYSTEM realm`
qua existing persisted SYSTEM admission được đọc. Mỗi request/page kiểm tra
account/session/authVersion/revocation/idle/absolute deadline và quyền hiện tại
trong cùng transaction trước/sau query/audit. Không mở runtime allowlist R28–R32
hoặc grant mới; đây là controlled amendment đúng một read capability cho IAM.

Predicate cố định trong backend:

```sql
actor_id = current_actor_id
AND target_id = current_actor_id
AND source = 'IDENTITY_APPLICATION'
AND event_type IN ('IDENTITY_LOGIN','IDENTITY_REFRESH',
                   'IDENTITY_REFRESH_REPLAY','IDENTITY_LOGOUT')
```

Current actor lấy từ admission, không từ client. Không join bảng riêng của domain
khác. Không cho targetAccountId, actorId, scopeId, email hoặc env query parameter.
Không trả Staff/Customer events, người khác hoặc security-read audit event.
Lịch sử là own SYSTEM account history, không gán Realm lịch sử: audit gốc không
lưu Realm snapshot. Current ACTIVE Realm là admission gate hiện tại, không phải
bằng chứng rằng event đã xảy ra dưới một grant/Realm lịch sử cụ thể.

Không thêm endpoint xem người khác, sửa/xóa audit, revoke session, reset password,
MFA, break-glass, export, incident handling hoặc privilege review. Không đụng phần
danh sách Staff D4 đang tạm dừng và không áp dụng D4B-1 đã không được chọn.

## D5B API và dữ liệu cụ thể cần duyệt

[OpenAPI proposal](admin-security-events-contract.proposed.json), chưa thêm vào
accepted contract hay backend runtime:

`GET /api/v1/admin/security-events`

| Query | Quy tắc |
|---|---|
| from / to | Bắt buộc UTC ISO8601Z, <=40 ký tự, canonical Instant serialization với0/3/6 decimal digits; inclusive from, exclusive to; from<to, tối đa31 ngày, to<=server now |
| type | Optional, đúng một trong bốn event types trên |
| before | Optional opaque canonical base64url cursor <=512 ký tự, không phải authority |
| limit |1–50, default25 |

Từ chối query lạ/trùng, GET body, malformed UTC/range/cursor hoặc percent-encoded
path không canonical. Actor admission trước validation nhạy cảm; lỗi không echo
query, contact, raw exception hoặc provider message.

Response200 đóng đúng fields:

```json
{
  "items": [{"id":"<audit UUID>","type":"IDENTITY_LOGIN","occurredAt":"<UTC instant>"}],
  "nextCursor": null,
  "scope": "CURRENT_ACCOUNT",
  "coverage": {
    "sessionEvents":"AVAILABLE",
    "failedAuthentication":"SOURCE_NOT_IMPLEMENTED",
    "privilegeChanges":"SOURCE_NOT_IMPLEMENTED",
    "unusualExports":"SOURCE_NOT_IMPLEMENTED",
    "incidents":"SOURCE_NOT_IMPLEMENTED"
  }
}
```

Không trả username, contact, session/refresh IDs, token/proof/hash, IP/device,
free-text audit reason/source/requestId gốc hoặc người khác. Response header
X-Request-Id là correlation UUID mới của lượt đọc, không là quyền tra event khác.
Cache-Control:no-store trên mọi response; giữ existing TLS/Bearer/Origin security.

Pagination dùng `(occurred_at DESC,id DESC)`, fetch limit+1 trong source predicate
trước LIMIT. Cursor canonical UTF8 JSON array đóng chứa
`[1,currentActorUuid,currentRealmUuid,from,to,typeOrNull,lastOccurredAt,lastId]`,
base64url không padding. Backend decode/re-encode exact, validate all tuple fields
và bind actor/Realm/window/type hiện tại. Cursor chỉ là keyset boundary, không
chứa secret và không cần HMAC mới: sửa cursor không thay predicate self/current
admission. Unknown subject/window/type hoặc before ngoài window trả400.
Client giữ from/to/type khi chuyển trang; không lấy lại defaults mỗi lần.

Không cam kết snapshot xuyên các trang. New late/backdated audit có thể xuất hiện
khi refresh; không dùng page history làm chứng cứ rằng không có sự kiện bị lỡ.
Empty chỉ nghĩa không có event thuộc own scope/window được yêu cầu, không phải
“hệ thống an toàn”. Không global total, severity score hoặc export.

| HTTP | Existing Identity shape/code |
|---|---|
|400 | VALIDATION_FAILED |
|401 | SESSION_INVALID; frontend clear phiên và chuyển login |
|403 | AUTHORITY_REQUIRED; không trả dữ liệu hoặc cấp quyền |
|503 | SERVICE_UNAVAILABLE khi flag/dependency/binding/DB/audit không khả dụng; không empty200 |

Mọi object additionalProperties:false. Error reuse schema Identity hiện hữu; không
thêm response field hay sửa code của API khác.

### Audit lượt đọc và không thay đổi schema

Sau query, trong chính Identity administration transaction append một event:
`SECURITY_SELF_EVENTS_READ`, actor_id=current actor, target_id=current actor,
source=IDENTITY_APPLICATION, reason cố định `Own SYSTEM session event history read`,
request_id=server correlation UUID, occurred_at=clock hiện tại. Sau đó recheck
physical binding/current authorization trước commit. Final expiry/authorization
loss hoặc audit exception rollback cả audit read và không xuất private result.

Target là account, đúng FK đã kiểm tra; không lưu realm UUID vào target_id, không
vận dụng delta D4B-1. Reader chỉ chọn bốn session event types, không chọn audit read
nên không tự lặp nguồn. Read retry tạo audit read mới; không đổi account/session/
proof/grant/receipt, không meaningful activity/idle extension, không sender I/O.

Reuse runtime SELECT/INSERT hiện có. Không DDL/migration/new role/index/ACL.
Bounded range/limit và timeout3 giây; nếu actual PG runtime plan/timeout không đáp
ứng, ghi lỗi/dependency, không tự thêm index hoặc nới guard dưới approval này.

## D5C Runtime UI và rollout

Flag mới đề xuất `identity.security-events.enabled`, default false. Chỉ identity/
postgres, SANDBOX, direct TLS (`server.ssl.enabled=true`, forwarded NONE), Admin
enabled và matching physical LOCAL/TEST Admin binding. Không cần Staff binding
vì nguồn này là own SYSTEM events; không tự bind/bootstrap khi bật flag.
Flag true với dependency sai phải fail startup; binding/DB lỗi sau startup503.
Production không hỗ trợ trong packet này.

Giữ nguyên menu6/ADM-15 route `/admin/security`; thêm tab/link **Sự kiện của tôi**
tại `/admin/security?tab=events`. Incident register và Privilege Review vẫn hiện
đúng nguồn chưa khả dụng, không thay bằng own-session history. Cửa sổ mặc định UI
là7 ngày tới một instant lúc tải màn hình, cho đổi trong31 ngày. Filter theo bốn
types, phân trang keyset, refresh rõ ràng; loading/empty/unavailable/denied/retry
riêng. Không dashboard health xanh, export hoặc action mutation.

Clear rows/cursors khi đổi subject/authVersion/window/type/tab/logout/401; late
body sau rời tab hoặc mất authority không được lấp lại dữ liệu. Không private
browser storage hoặc gửi token trong query. Selected coverage values chỉ do server
trả, parser không chấp nhận source giả. Actual runtime chạy trên owned isolated
fixture/Docker, không biến hệ thống dữ liệu hiện hữu thành acceptance fixture.

## Các gate phải đạt sau khi duyệt

| Case | Outcome cần chứng minh |
|---|---|
| D5-01 | Genuine SYSTEM login/logout/refresh/replay tạo audit thật rồi current IAM đọc đúng own types/time window |
| D5-02 | Other IAM, dedicated Admin READ, Customer/Staff, revoked/expired token và inactive Realm không lộ event hoặc authority |
| D5-03 | Cursor tuple/query/actor/Realm tamper, malformed range/body/query, duplicate/unknown input bị từ chối trước source read |
| D5-04 | Stable timestamp ties/keyset không duplicate trong nguồn ổn định; limit/filter/from/to được áp dụng trước LIMIT |
| D5-05 | Flag off, wrong profiles, missing/mismatched physical binding, DB/audit fault fail closed; không empty-success |
| D5-06 | One immutable audit read, correct account FK; final expiry rollback; no account/session/grant/proof/receipt changes or idle extension |
| D5-07 | Sensitive original reason, unknown event types, customer/staff and foreign actor/target rows không xuất hiện trong DTO |
| D5-08 | Real HTTPS/Edge/PG login→events→filters/pages/reload→logout/revoke; no API mocks; mobile/keyboard/storage/late-response safeguards |

Before implementation freeze exact fixtures/error/schema, source fingerprint and
decision record. Sau đó implement Identity read+audit, HTTP, parser/UI, focused
contract/unit/architecture/PG/HTTPS gates và evidence. Không mark full ADM-15 hoặc
Spec027 accepted khi chỉ có own history.

Approval cần cho D5A capability tự xem history, D5B GET/DTO/query/audit và D5C flag/
UI Local/Test. Không bao gồm sự cố, quyền người khác, retention/deletion hoặc
reopening Staff list. Các file proposal chưa cho phép runtime triển khai D5.
