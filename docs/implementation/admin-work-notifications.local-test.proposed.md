# D9 — Notification Center: phân công thẩm định Merchant hiện hành

Ngày 2026-11-27. **OWNER_APPROVED_D9A_D9C / IMPLEMENTED_SOURCE_TEST_D9.**
Owner đã duyệt rõ D9A–D9C ngày 2026-11-27. Wire đề xuất được giữ nguyên,
promote tại contracts/openapi/admin-work-notifications.yaml.
Các gate đã pass; xem [implementation/evidence](admin-work-notifications.evidence.md).

Trạng thái lịch sử lúc gửi duyệt: PROPOSED_NOT_APPROVED / NOT_IMPLEMENTED. Owner yêu cầu làm
Notification Center đúng đặc tả. Đây là bản cụ thể để duyệt API/capability mới,
không phải thay đổi runtime. [OpenAPI đề xuất](admin-work-notifications.contract.proposed.json)
và [review controls](../../contracts/admin-work-notifications-review/README.md)
không đăng ký route, flag hoặc đọc/ghi database.

## Nguồn, mục tiêu và giới hạn

ADM-17 đoạn0605/0613/0617/0622–0624 của Admin Full DOCX yêu cầu thông báo theo
sở hữu công việc và context hiện hành, không cộng quyền portal. Đoạn0604/0606
yêu cầu liên kết công việc/handoff; ADM-16 đoạn0577–0583 cho trace về nguồn khi có
quyền riêng. Số đoạn theo XML `w:body//w:p`, không phải số trang.
DOCX SHA256 `58f43be7ba88255fb1483fe3c3222f02822e2a668c6079d785d168f4d7987a46`.

[Spec028](../../specs/028-notifications-analytics-sla/spec.md) yêu cầu notifications
từ committed facts, dedup/scoped projection; chưa có exact Admin inbox contract.
[Spec027](../../specs/027-platform-admin-audit-governance/spec.md) giữ ranh giới
Admin/Identity; [DoR](../codex/definition-of-ready.md) và [AGENTS](../../AGENTS.md)
yêu cầu review wire/quyền trước feature. North Star hiện tại ở
`../ARGOPOST_PROJECT_NORTH_STAR.md`, mục0–3/6/9: tái sử dụng nguồn, không làm menu
giả hoặc biến acceptance một component thành platform acceptance.

Inventory đã đối chiếu:

- `MerchantApplicationNotices`/`MerchantApplicationNoticeEvents` và
  `MerchantNoticeComposition` hiện gửi thông báo kết quả cho **Customer applicant**;
  không phải Admin inbox, không được chuyển recipient hoặc lấy trạng thái SENT làm
  thông báo cá nhân Admin.
- `MerchantGovernance.work` trả **công việc còn actionable**. WorkItem ID được
  suy từ kind/application/revision/assignmentVersion; nó không phải notification ID
  hay source event ID. Không đổi nhãn nguyên My Queue thành Notification Center.
- V42 có `merchant.application_reviewer_assignment`: reviewer_account_id,
  reviewer_scope_id, policy_id, version, event_id, assigned_at. `event_id` FK vào
  immutable `merchant.governance_event`/receipt, operation `ASSIGN_REVIEWER`.
  Đây là sự kiện phân công thực đã commit; có thể làm projection thông báo cho
  đúng current assignee mà không tạo bảng inbox thứ hai.
- Chưa có readAt/unread, dismissed state, receipt of notification delivery,
  historical recipient inbox, preference, incident/network/integration feed.
  Không suy chúng từ command audit hoặc email outbox.

Outcome D9: Admin được phân công hiện hành → **Notifications** thấy sự kiện phân
công thật → mở hồ sơ và đọc lại authority → My Queue/kiểm toán khi đã có quyền →
Profile/logout. Đây là **P1_ENHANCEMENT / OWNER_APPROVED_D9A_D9C** cho control plane,
không thay đổi Quote→Booking→Pickup→Network→Delivery/Return→Finance→Support/Claim,
không phải blocker vận đơn hoặc full ADM-17/Spec028 acceptance.

## D9A — Người nhận và canonical source

Chỉ dedicated ACTIVE SYSTEM Admin, current physical LOCAL/TEST binding, có cả
`ADMIN_DASHBOARD_READ` và `ADMIN_MERCHANT_READ`. Cần current POLICY assignment có
**cùng** `task.read`, `application.read`, `application.review` trên hồ sơ được phân
công. Không cấp role/code mới, không suy từ R28–R32 label; IAM Root, Technical-only,
Auditor-only, Customer/Staff/Partner không tự có reader này. Không thêm real grant
vào hai preview của người dùng.

Recipient lấy từ `application_reviewer_assignment.reviewer_account_id`, phải bằng
current actor. Không có actorId/recipientId/realm/policy override trong input.
Chỉ trả assignment hiện hành khi:

1. Source event chính là assignment.event_id; event `ASSIGN_REVIEWER`, actor kind
   SYSTEM, target APPLICATION, app/policy/Realm/assigned timestamp/revision khớp.
   Không giải mã protected_payload/reason hoặc dùng assignee từ HTTP body.
2. Hồ sơ đang SUBMITTED/UNDER_REVIEW, submitted_revision=current_revision và source
   event.revision=current_revision; notification của revision trước không tự
   đại diện lần resubmit. Đây không phải toàn bộ lịch sử nhận phân công.
3. Recipient/reviewer còn dedicated eligible trong cùng Realm; reviewer scope còn
   ACTIVE, chưa hết hạn, còn application.review. Applicant còn eligible qua
   Identity public admission; actor không là applicant. Không mở quyền review/
   decision từ thông báo. READY_FOR_DECISION có thể vẫn hiện thông báo phân công,
   nhưng quyền thao tác phải đọc lại tại hồ sơ; nó không phải pending-task count.
4. Current policy scope vẫn hợp lệ cho cả ba permissions nói trên. Nếu không có
   policy nào cho phép reader thì403. Có policy hợp lệ nhưng không có assignment
   khớp thì200 empty. Source/binding/storage lỗi không được biến thành empty.

Reassignment thay current event/version: thông báo cũ rời projection; reassign lại
cùng reviewer là event/version mới, không hai bản ghi cho một current assignment.
Replay cùng canonical command giữ event ID hiện hữu. Không backfill, enqueue,
mark-read/dismiss hoặc sửa assignment/event/receipt trong GET.

## D9B — Owner, transaction và wire

Merchant giữ SQL private/source eligibility. Đề xuất public source port mới
`MerchantAdminAssignmentNotices`, trả facts của event phân công hiện hành đã được
lọc đúng current actor. Notifications giữ public `AdminWorkNotificationReads`
để tạo DTO/coverage; Workflow phối hợp **public** ports. Không import internal
chéo owner, không Notifications/Workflow SELECT private Merchant tables.

Tái sử dụng **cách kiểm tra subjects hiện có của Work reader**, không gọi lồng
`work()` vào một admission callback. Merchant source sở hữu các admissions:
initial bounded AdminAdmission readonly RR lấy current scope; batch candidates
tối đa50; AdminCommandAdmission READ_COMMITTED hiện hữu khóa/kiểm tra referenced
subjects, so authorityVersion/session/assignment trước và sau từng batch; final
admission trước xuất response. Đây là **GET không ghi dữ liệu**, nhưng reference
admission không phải transaction read-only RR; không tuyên bố khác code hiện có.
Không dùng command admission để thực hiện DML hoặc nâng quyền người nhận.

Lọc eligible trước pagination. Candidate scan keyset theo `(assigned_at,event_id)`
DESC, authority/assignment thay đổi trong lượt đọc→409 SNAPSHOT_EXPIRED và không
xuất trang trộn. Max5000 candidates, deadline projection10s; source statement
timeout3s. Các admission giữ bounded timers hiện hữu, không sửa chung timer của
command/read khác; không coi10s là benchmark/HTTP latency guarantee. Vượt giới hạn/
source không kiểm chứng được→503, không partial/empty success. Reference sets phải
disjoint, loại applicant=current actor trước khi tạo references. Deadline và
final expiry/revocation phải được kiểm thử bằng fault injection thật.

**Không migration/DDL/DB grant mới.** Reuse V42 SELECT hiện hữu và approved
Identity subject locks; không sửa SQL đã triển khai hoặc thêm index để làm test
PASS. Đo EXPLAIN trên fixture, chỉ ghi nhận quy mô đã chạy. Nếu query không đủ
bounds thì dừng ở failure gate và đề xuất thay đổi riêng, không sửa schema ngầm.

Flag đề xuất `notifications.admin-work-feed.enabled=false`. Opt-in chỉ khi
identity/postgres/customer, SANDBOX, LOCAL/TEST, direct TLS, forwarded NONE,
physical Admin binding đúng và Merchant governance composition đã enable hợp lệ.
Feature tắt/thiếu source/schema→authorized503; wrong production/profile/isolation
khi opt-in phải fail startup. Không phụ thuộc SMTP/provider health để đọc event
đã commit. Không bật D8 hoặc cấp IAM quyền Merchant theo D9.

### GET `/api/v1/admin/notifications`

Bearer SYSTEM hiện hữu. Không request body. Query đóng:

| Tham số | Quy tắc |
|---|---|
| `from` | Bắt buộc UTC `Z`, tối đa6 fractional digits; inclusive |
| `to` | Bắt buộc UTC `Z`; exclusive; from<to<=server now; cửa sổ tối đa31 ngày |
| `page` | Optional, mặc định0, canonical integer0..100 |

Không size/limit/cursor/type/category/actorId/recipientId/targetId/policyId hoặc
key trùng. Authority kiểm tra trước source và validation nhạy cảm. Không method
ghi được đăng ký; không payload gửi từ client để tạo notification.

200 đúng fields và không thêm:

```json
{
  "scope": "CURRENT_ASSIGNEE",
  "observedAt": "2026-11-27T00:00:00Z",
  "items": [{
    "id": "<canonical source ASSIGN_REVIEWER event UUID>",
    "kind": "MERCHANT_REVIEW_ASSIGNED",
    "applicationId": "<application UUID>",
    "revision": 1,
    "assignmentVersion": 1,
    "occurredAt": "2026-11-26T00:00:00Z",
    "targetPath": "/admin/merchants/applications?applicationId=<same UUID>"
  }],
  "page": 0,
  "size": 20,
  "hasNext": false,
  "coverage": {
    "merchantReviewAssignments": "CURRENT_ASSIGNMENTS_ONLY",
    "decisionAlerts": "SOURCE_NOT_IMPLEMENTED",
    "securityIncidents": "SOURCE_NOT_IMPLEMENTED",
    "serviceNetworkChanges": "SOURCE_NOT_IMPLEMENTED",
    "integrationAlerts": "SOURCE_NOT_IMPLEMENTED",
    "readTracking": "SOURCE_NOT_IMPLEMENTED",
    "historicalInbox": "SOURCE_NOT_IMPLEMENTED"
  }
}
```

UUID lowercase/nonzero. items tối đa20, không trùng id/application, DESC timestamp
rồi PostgreSQL unsigned UUID ordering; occurredAt thuộc[from,to), <=observedAt.
`hasNext=true` chỉ khi có20 visible rows và thêm ít nhất một eligible row thật.
Page offset có thể thay đổi giữa các request do current assignment thay đổi;
không phải frozen historical inbox hoặc guaranteed complete snapshot xuyên trang.
Mở lại/làm mới bắt đầu page0; không có total/unread count hoặc claim đã gửi/đã đọc.

Error đóng `{code,message,requestId}`, message luôn `Request rejected.`:
400 VALIDATION_FAILED;401 SESSION_INVALID;403 ACCESS_DENIED;409 SNAPSHOT_EXPIRED;
503 SERVICE_UNAVAILABLE. Không echo input, raw role/PII/SQL/provider, reason,
email, proofs, tokens, ciphertext hoặc recipient ID. Mọi response do route sở hữu
có Cache-Control:no-store, X-Request-Id safe UUID, Referrer-Policy:no-referrer,
X-Content-Type-Options:nosniff và JSON. Không ETag/mutation receipt. Không audit
read mới hoặc idle extension, không trả read receipt của command.

## D9C — UI, kiểm thử và trình tự sau approval

Mục9 `/admin/account?tab=notifications`: **Thông báo phân công của bạn**, mặc định
7 ngày. Danh sách hiển thị thời gian, thông điệp từ fixed kind, application UUID,
revision/assignment version và link canonical mở hồ sơ. Không tên doanh nghiệp,
lý do, email, recipient/actor ID hoặc free-form HTML/URL từ source.

Chỉ source này available; các category khác báo chưa có nguồn. Không chuông badge
unread, mark-read, dismiss, preferences, toast tự phát, auto-poll, email/webhook
delivery hoặc liên kết Admin Notifications với Customer outbox. Làm mới/lọc ngày
reset page0; expiry/revocation/409/error/malformed response đóng dữ liệu cũ; ignore
late response sau đổi query/context/unmount. Tab IAM-only vẫn báo thiếu authority/
nguồn phù hợp, không gọi API Merchant bằng IAM. Người nhận đọc lại quyền tại hồ
sơ; audit link chỉ có nếu audit.read hiện hữu, không mở thêm permission.

Sau khi Owner duyệt D9A–D9C:

1. Ghi ADR-0025 nếu số còn trống và accepted contract; thêm decomposition vào
   Spec028/027, không tick full capability/menu acceptance.
2. Tests source eligibility/query/DTO/error trước hoặc cùng source/public ports,
   default-off composition, exact Spring Security GET admission. Không DB change.
3. UI strict decoder bound query/page/window/source path; fixture tests state,
   mixed role denial, expired assignment, paging/filter, keyboard/mobile/storage.
4. Real PG: current own assignee, wrong authority/scope/Realm/role403; another
   recipient không thấy rows của reviewer khác, recipient override400; expiry,
   revoke/reassign/resubmit, same-key assignment replay không duplicate, source
   timeout/binding/final failure không successful empty, audit/idle/receipt/row
   counts unchanged by GET; EXPLAIN/deadlines. Giữ lifecycle Testcontainers cũ.
5. Genuine owned PG/SMTP/HTTPS/Edge: dedicated assigner→reviewer receives new
   canonical assignment→Notifications→exact application→review→My Queue/audit khi
   đã có quyền→Profile/logout; reviewer khác không thấy thông báo này,
   IAM/Staff/Customer bị từ chối; mobile/
   keyboard/TLS/late response. Synthetic test identities, không đổi user preview.
6. Lint/typecheck/build/architecture/report controls, bounded privacy/source
   fingerprints/42 migrations unchanged/owned cleanup/runbook/traceability trước
   component DONE. Không commit/push/deploy nếu Owner chưa yêu cầu.

DoR tại thời điểm trước approval: **BLOCKED_CONTRACT**, chỉ proposal artifacts được tạo. Review khi đó phải chốt
projection hiện hành (không durable inbox), quyền D9A, admission boundaries,
bounded query/wire/default-off và giới hạn UI/test D9B–D9C. Muốn historical inbox,
unread/mark-read hoặc thêm notification category cần schema/contract riêng.
Staff-list/audit vẫn tạm dừng theo quyết định trước; D7/D8 accepted scopes giữ nguyên.

## Kết quả chuẩn bị review trước approval (2026-11-27, historical)

`node contracts/admin-work-notifications-review/validate.mjs`: **107 PASS**, gồm
15 mutation controls, tám schemas và sáu document links. Syntax check và
`git diff --check` PASS; Git vẫn báo một số cảnh báo LF/CRLF của WIP có trước.
Đây là structural/query/semantic fixture evidence, không phải Backend/PG/browser
runtime PASS. Không chạy lại Maven, UI, migration hoặc Docker vì task này chỉ
thêm proposal/review artifacts và cập nhật traceability/runbook.

Checkpoint `.demo/menu6-review/d9-review-checkpoint.json` xác nhận35 source/test/
configuration/contracts files từ checkpoint D8+core audit trước không đổi; accepted
Identity/D7/D8 wire fingerprints giữ nguyên. Không code runtime, flag registration,
DDL, DB grant, provider, preview rebuild/account/password hoặc S3 mutation.

## Implementation sau approval

Owner duyệt rõ D9A–D9C trong chat ngày 2026-11-27. Accepted API giữ nguyên wire và
source policy của bản review; [ADR-0025](../architecture/decisions/ADR-0025-current-assignee-admin-notifications.md)
cho phép implementation Local/Test. [Evidence](admin-work-notifications.evidence.md)
ghi 31 ca backend/architecture/PG/native khác nhau PASS qua checkpoint và
focused retest sửa fixture, 40 UI PASS, sáu FE unit PASS,
22 CI inventory PASS, 110 contract checks/15 mutations, lint và hai mode build PASS.
Không suy các gate này thành Production/full-spec acceptance. Hai preview của
người dùng không được bật flag, rebuild, cấp quyền hoặc đổi credential bởi D9.
