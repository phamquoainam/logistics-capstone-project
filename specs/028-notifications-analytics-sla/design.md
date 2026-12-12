# Design 028 — notifications-analytics-sla

<a id="shipment-in-app-persistence"></a>
## CUS-05.f Shipment in-app persistence — Owner approved, not activated

Business policy `OWNER-CUS05F-LOCAL-20261203` already accepts in-app handover,
destination receiving and completed-delivery notices for the current Personal
owner or current Business initial Owner with exact Shipment read authority.
It explicitly does not add DB/runtime privilege. Existing Merchant-application
and organization-action notice tables are source-bound and cannot be repurposed.

Owner Nam approved the exact additive storage/ACL exception on 2026-12-04:
`OWNER-CUS05F-NOTICE-LOCAL-20261204` (authenticated execution directive
“SHIPMENT IN-APP NOTIFICATION PERSISTENCE & BOUNDED DATABASE ACL”). This amends
only the earlier no-new-runtime-privilege restriction for this one new table.
Production-oriented shared implementation; LOCAL/TEST activation authority only.

Approved exact additive storage scope:

- One new `notification.shipment_notice` relation under the existing canonical
  NOLOGIN migration owner. Metadata only: notice ID, Shipment/source-event IDs,
  source kind, approved notice type, recipient account, owner kind/Organization
  scope, channel IN_APP, QUEUED/PUBLISHED/BLOCKED/FAILED state, bounded attempts
  (0–5), next retry, failure classification, created/published/read timestamps.
  No contacts/address/body/POD/media/financial data or persistent auth context.
- Existing runtime gets only SELECT, INSERT and column-scoped UPDATE of
  `state,attempts,next_attempt_at,failure_class,published_at,read_at` on this one
  table. No DELETE, direct DML elsewhere, DDL, function EXECUTE, role/login/
  membership, grant option or Production. Reuse existing schema USAGE.
- Unique `(source_event_id,recipient_account_id,notice_type,channel)`; required
  non-null bindings, exact type/channel/state checks, valid retry/read timestamps,
  Shipment/account/Organization foreign keys where canonical schema permits.
  Immutable source/recipient/scope refs guarded by an owner-created SECURITY
  INVOKER trigger (trusted pg_catalog search_path, no PUBLIC grant/new definer).
- Reuse Notifications module/public ports and genuine current Identity/Merchant/
  Orders/source admission. Enqueue only verified committed authoritative events;
  recheck current approved recipient at creation, delivery and every list/deep-
  link/read. Never trust body actor/scope or a no-op callback, persist a live
  admission, send to all Staff or fall back to another recipient. No new issuer,
  key lifecycle or anonymous mutation endpoint is implied. Producer readiness and
  trusted current-source integration remain mandatory before activation.
- PUBLISHED means genuinely persisted availability in the authorized in-app inbox,
  not email/SMS/push delivery; read_at changes only on an explicit authorized read.
  Durable bounded retry retains failures, replay creates one logical notice, no
  lifecycle/custody/money mutation. API/Inbox behavior binds the existing policy;
  user-facing source errors never become an empty successful inbox.
- Files: new coordinated forward migration after OPS07V61/NamV62 (check actual
  available version before use), `notifications/api/ShipmentNotices.java`, owning
  JDBC implementation/configuration, Workflow HTTP/composition and Customer/
  Merchant Notification Center. No existing migration/ACL or policy rewrite.
- Verification: fresh+upgrade, exact old-ACL equality and only stated new table
  grants, denied PUBLIC/unauthorized update/DELETE, immutable binding/NULL/FK/
  timestamp checks, genuine source/current-recipient/privacy, dedup/retry/race/
  rollback and persisted read/unread, UI/HTTPS/PG read-back, required CI, normal
  merge/postmerge. Missing authoritative producer stays BLOCKED, never fabricated.

Migration coordination: actual develop fd77e4f ends at V60; PR106 owns frozen V61,
Nam's unpublished public-reference change owns V62. All open PR migration file
lists were checked on 2026-12-04: no V63. Reserve V63 for this table; recheck before
publication/application. No shared-target migration or activation is implied.
This approved exception does not authorize any wider source/Identity/DB disclosure
bridge. Genuine committed-source replay and current recipient admission remain
mandatory integration dependencies before activation; component fixtures do not
prove either. Do not lose events between source commit and inbox persistence:
reconcile retained authoritative events through the existing durable retry path,
with atomic notice deduplication, before acknowledging source processing.

Implementation checkpoint, 2026-12-04: V63 and the owning ShipmentNotices/JDBC
component implement the approved storage, atomic dedup, bounded attempt/retry,
publication/mark-read and scoped list/unread persistence. Storage and owning
composition are configured only behind the explicit default-off consumer flag
below. The HTTP/UX boundary is fail-closed until genuine source integration exists.
SourceAdmission must hold actual
owning source/Identity/Merchant locks before the notice row lock, and verify the
stable source event's exact Shipment/scope plus current approved recipient.
No caller-constructed Source, metadata FK, fixture callback or transaction alone
establishes that authority. Source identity must genuinely support the accepted
dedup binding; never synthesize per-Shipment event UUIDs from a multi-Shipment
Transfer event to bypass a conflict. Missing producer contract stays inactive.
InboxAccess must be backed by current Customer/Merchant admission (including
initial-Owner verification); SQL scope filters precede paging, source/read checks
run again before returning data and current admission after mutation can roll
back the entire transaction. Source outage cannot become a successful empty inbox.
Selected PG18 source/storage/core tests PASS; genuine producer/background-recipient
composition, durable retained-source reconciliation and full live
runtime/CI/merge/postmerge DoD remain incomplete. This is not full Spec acceptance.

### Owning Shipment/initial-Owner binding preparation — 04/12

`orders.api.ShipmentNoticeBindings` and its unwired JDBC reader discover only
confirmed Shipment owner kind, Personal owner or Business Org/facility from the
exact source Shipment/Parcel subset. The source must issue current proof for the
actual shared READ_COMMITTED resource before/after the read. This is discovery,
not recipient eligibility or private-read authority. Canonical V26 Business has
`owner_id IS NULL`; Organization is `organization_id`, and creator is never used
as the Business initial-Owner substitute. No contact, quote, money, public
reference or private snapshot is returned; no cross-domain SQL or new DB ACL.

`merchant.api.customer.ShipmentNoticeRecipients` and its unwired JDBC reader
discover the genuine initial-owner membership/account and recheck active Org,
membership, initial Owner, current `shipment.draft.read` and facility through
the existing BusinessWorkspaces engine. The separate Access requires genuine
source/Org binding plus owning Identity worker eligibility/locks, not a role
label, legacy AccountAccess lookup or fabricated CustomerAdmission.Context.
Discovery alone grants nothing. A recipient need not have an active browser
session to be eligible; current Identity state/read authority must still hold.
There is no fallback to the Booking creator or another member, new IAM purpose,
issuer, native session, privilege, bean or worker activation.

Verification: two Orders H2 cases and24architecture cases PASS; the existing
PostgreSQL18 notice wrapper passes fresh/upgrade/ACL/state/retry/dedup/rollback
plus both canonical owner bindings and real Merchant initial-Owner-vs-Manager,
unknown facility and ineligible-subject denial. Initial PG RED exposed the new
reader/H2 fixture's incorrect Business owner_id assumption; both were corrected
to V26, preserving the failure record. GREEN source hashes and selected owned
resource/credential absence audits PASS. These source/admission callbacks remain
component fixtures, not genuine background admission or notification acceptance.

Activation still requires retained committed source lookup by actual event ID
for persisted notice revalidation/retry and indexed Shipment lookup for Tracking,
commit-order/replay proof, genuine Identity worker eligibility/locks and atomic
source/recipient composition. The published LinehaulOccurrences feed alone is
not recipient authority. No synthetic per-Shipment event ID, private Ops SQL,
metadata-only readiness claim or empty-success fallback is permitted. Full
runtime/CI/integration/positive notices and M3/M4 DoD remain incomplete.

### Bounded Business initial-Owner reference proof — 05/12

`RetainedShipmentNotices.process` discovers the initial-Owner account from the
owning Merchant port before the synchronous Identity callback and verifies that
same discovery again after the callback. V23 makes the Organization initial-owner
membership and Membership account/Organization/role immutable; this reference is
not current membership, permission, eligibility or recipient authorization.

Every Identity References currentness call still verifies the actual retained
source, current exact Shipment scope, physical transaction resource and thread;
foreign subjects remain denied. It must not recursively rediscover the immutable
initial-Owner reference on each nested Identity/Merchant check. This amplified
EVENT queries until the original10second transaction expired on genuine Business
composition. No retained source or current authority result is cached.

Actual enqueue/publication still performs current Identity eligibility/security
version and Merchant initial Owner/active Organization/membership/read permission/
facility checks using the existing Identity→Merchant locks. Identity beforeCommit
verification, source/recipient denial, unavailable handling, rollback and replay
remain mandatory. The post-callback discovery check cannot reuse an expired public
Identity view. A changed owning reference fails the enclosing transaction; no
fallback recipient is chosen. Existing5second SQL and10second transaction budgets,
ACL, issuer, environment activation and disclosure scope remain unchanged.

### Customer/Merchant inbox consumer boundary

[Exact same-origin API](../../contracts/openapi/shipment-notices.yaml), implemented
by Workflow ShipmentNoticesHttp, reuses CustomerAdmission and BusinessPreparationHttp.
BusinessWorkspaces.Scope.requireInitialOwner compares the genuinely admitted account
with the existing database initial-Owner binding under the same locked scope; the
OWNER label is not sufficient. Every row reuses owning PilotShipments/BusinessShipments
read authorization plus requireSourceCurrent; row scope is checked before return
or read mutation, and current admission after it. No direct Ops/source SQL, new
issuer, actor, IAM permission, DB grant or authority-bearing caller field.

Personal `/api/v1/customer/shipment-notices` and Business
`/api/v1/merchant-organizations/{organizationId}/shipment-notices` offer GET
capability/list/unread-count and body-free POST `/{noticeId}/read`. The latter
follows the already-used action-notice natural-idempotent read pattern: current
actor+notice, first persisted read_at retained; current CSRF and Origin still
required, no blind retry. Pagination is exactly20 with current SQL scope before
OFFSET, and DTOs echo only current actor/Organization scope for strict client
binding. Notice payload is id/Shipment/type/publication/read times, no source
event ID, PII, private evidence, operational details or financial snapshot.

A repeat POST still verifies the current recipient, Shipment and source. If
the scoped published row already has a committed read_at, V63 protects both
timestamps and the binding from change. Return that receipt without locking
the notice again. A first read still locks and rechecks the row after owning
authorization so concurrent readers keep the same persisted timestamp.

If the customer leaves the inbox during acknowledgement, the header for
that same workspace refreshes its count from the API when the request settles.
This includes an uncertain outcome. Never infer a decrement or repeat the POST.

Storage presence/enable flag alone cannot assert source readiness. Both owning
API source checks default to NOTICE_SOURCE_UNAVAILABLE. No bean is registered
without the genuine source implementation. A current admitted capability probe
returns SOURCE_NOT_READY (not empty inbox/count0); list/unread/read remain503.
Storage failures are sanitized503. This keeps the existing Portal header usable
without activating a fake source or repeatedly polling unavailable data.

`/personal/notifications` and `/merchant/{org}/notifications`, existing Workspace
header indicator, scope-bound parsers/current client, read/unread, reload, explicit
retry, authorized Tracking links and pagination are implemented. Source errors or
denial clear the previous private list/count. Unknown read outcome recovers through
GET only. No localStorage, external channel or event synthesis. UI/source fixtures
prove presentation/transport only. The real retained-source/current-recipient
provider and durable publication/replay path remain mandatory before runtime
activation/positive notification acceptance.

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## Construction

BE: Outbox/inbox/templates/scoped projection/retry/DLQ; minimum notification first use; personal/Merchant/team dashboards và notifications; KPI source facts, declared freshness, no fabricated counts.

FE: Role dashboards/inbox/SLA freshness/lag/export theo scope; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Notification/inbox ở notification; không duplicate source ledger/event. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-017

REQ-V3-BC-017: Xem KPI, báo cáo chi phí, tỷ lệ giao. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem KPI, báo cáo chi phí, tỷ lệ giao; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem KPI, báo cáo chi phí, tỷ lệ giao; action «Xem KPI, báo cáo chi phí, tỷ lệ giao» có success/deny/recovery states. Authorization: Chỉ dữ liệu Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-017-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-035

REQ-V3-BC-035: Theo dõi SLA và báo cáo vận hành. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi SLA và báo cáo vận hành; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi SLA và báo cáo vận hành; action «Theo dõi SLA và báo cáo vận hành» có success/deny/recovery states. Authorization: Chỉ phạm vi được phép; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R04, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-035-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-053

REQ-V3-BC-053: Theo dõi SLA, cảnh báo quá hạn. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi SLA, cảnh báo quá hạn; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi SLA, cảnh báo quá hạn; action «Theo dõi SLA, cảnh báo quá hạn» có success/deny/recovery states. Authorization: Không tự sửa tracking; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R06, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-053-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-061

REQ-V3-BC-061: Xem KPI cá nhân. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem KPI cá nhân; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem KPI cá nhân; action «Xem KPI cá nhân» có success/deny/recovery states. Authorization: Không có quyền giám sát toàn đội; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-061-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-090

REQ-V3-BC-090: Xuất báo cáo COD, phí. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xuất báo cáo COD, phí; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xuất báo cáo COD, phí; action «Xuất báo cáo COD, phí» có success/deny/recovery states. Authorization: Đúng phạm vi Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-090-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-122

REQ-V3-BC-122: Theo dõi KPI/SLA và năng lực ca. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi KPI/SLA và năng lực ca; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi KPI/SLA và năng lực ca; action «Theo dõi KPI/SLA và năng lực ca» có success/deny/recovery states. Authorization: Đúng trạm; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R16, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-122-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-130

REQ-V3-BC-130: Xuất báo cáo audit. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xuất báo cáo audit; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xuất báo cáo audit; action «Xuất báo cáo audit» có success/deny/recovery states. Authorization: Bảo vệ PII; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R17, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-130-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-165

REQ-V3-BC-165: Xem báo cáo COD, giao thành công, đơn hoàn, chi phí. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem báo cáo COD, giao thành công, đơn hoàn, chi phí; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem báo cáo COD, giao thành công, đơn hoàn, chi phí; action «Xem báo cáo COD, giao thành công, đơn hoàn, chi phí» có success/deny/recovery states. Authorization: Dữ liệu Merchant; không lộ tenant khác; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-165-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-172

REQ-V3-BC-172: Theo dõi hiệu suất giao hàng theo Merchant/đơn vị được giao. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi hiệu suất giao hàng theo Merchant/đơn vị được giao; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Theo dõi hiệu suất giao hàng theo Merchant/đơn vị được giao; action «Theo dõi hiệu suất giao hàng theo Merchant/đơn vị được giao» có success/deny/recovery states. Authorization: Không xem KPI Merchant khác; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R19, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-172-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-192

REQ-V3-BC-192: Xuất báo cáo tài chính theo thời gian, kho và đơn vị kinh doanh. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xuất báo cáo tài chính theo thời gian, kho và đơn vị kinh doanh; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xuất báo cáo tài chính theo thời gian, kho và đơn vị kinh doanh; action «Xuất báo cáo tài chính theo thời gian, kho và đơn vị kinh doanh» có success/deny/recovery states. Authorization: Giới hạn Merchant/branch scope; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-192-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-209

REQ-V3-BC-209: Giám sát tỷ lệ pickup/delivery thành công và tải công việc. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Giám sát tỷ lệ pickup/delivery thành công và tải công việc; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Giám sát tỷ lệ pickup/delivery thành công và tải công việc; action «Giám sát tỷ lệ pickup/delivery thành công và tải công việc» có success/deny/recovery states. Authorization: KPI có định nghĩa, dữ liệu trong vùng được phân quyền; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R06, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-209-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-215

REQ-V3-BC-215: Báo cáo số điểm đã ghé, số kiện lấy và nhiệm vụ thất bại. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Báo cáo số điểm đã ghé, số kiện lấy và nhiệm vụ thất bại; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Báo cáo số điểm đã ghé, số kiện lấy và nhiệm vụ thất bại; action «Báo cáo số điểm đã ghé, số kiện lấy và nhiệm vụ thất bại» có success/deny/recovery states. Authorization: Chỉ hiệu suất cá nhân; dựa trên event và attempt; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-215-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-229

REQ-V3-BC-229: Xem KPI số kiện giao, tỷ lệ thành công và COD còn phải nộp. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem KPI số kiện giao, tỷ lệ thành công và COD còn phải nộp; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem KPI số kiện giao, tỷ lệ thành công và COD còn phải nộp; action «Xem KPI số kiện giao, tỷ lệ thành công và COD còn phải nộp» có success/deny/recovery states. Authorization: Chỉ dữ liệu cá nhân; COD chưa nộp không được coi là remitted; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-229-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-246

REQ-V3-BC-246: Theo dõi hiệu suất và năng suất đội giao nhận. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi hiệu suất và năng suất đội giao nhận; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi hiệu suất và năng suất đội giao nhận; action «Theo dõi hiệu suất và năng suất đội giao nhận» có success/deny/recovery states. Authorization: Dữ liệu đúng team/scope và nguồn sự kiện; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R24, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-246-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-268

REQ-V3-BC-268: Theo dõi KPI, throughput và thời gian tồn Hub. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi KPI, throughput và thời gian tồn Hub; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi KPI, throughput và thời gian tồn Hub; action «Theo dõi KPI, throughput và thời gian tồn Hub» có success/deny/recovery states. Authorization: Chỉ số định nghĩa và provenance; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R26, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-268-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-275

REQ-V3-BC-275: Theo dõi SLA, cảnh báo và năng suất mạng lưới. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi SLA, cảnh báo và năng suất mạng lưới; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi SLA, cảnh báo và năng suất mạng lưới; action «Theo dõi SLA, cảnh báo và năng suất mạng lưới» có success/deny/recovery states. Authorization: Định nghĩa thống nhất, phân quyền dữ liệu; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R27, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-275-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-291

REQ-V3-BC-291: Xuất báo cáo công nợ và COD tồn chưa đối soát. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xuất báo cáo công nợ và COD tồn chưa đối soát; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xuất báo cáo công nợ và COD tồn chưa đối soát; action «Xuất báo cáo công nợ và COD tồn chưa đối soát» có success/deny/recovery states. Authorization: Theo kỳ, có nguồn bút toán; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R13, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-291-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-333

REQ-V3-BC-333: Theo dõi KPI và chỉ tiêu kinh doanh. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi KPI và chỉ tiêu kinh doanh; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi KPI và chỉ tiêu kinh doanh; action «Theo dõi KPI và chỉ tiêu kinh doanh» có success/deny/recovery states. Authorization: Dữ liệu theo account/region scope; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R29, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-333-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-356

REQ-V3-BC-356: Kiểm tra sức khỏe hệ thống và tín hiệu vận hành. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Kiểm tra sức khỏe hệ thống và tín hiệu vận hành; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Kiểm tra sức khỏe hệ thống và tín hiệu vận hành; action «Kiểm tra sức khỏe hệ thống và tín hiệu vận hành» có success/deny/recovery states. Authorization: Chỉ telemetry cần thiết; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R32, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-356-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-359

REQ-V3-BC-359: Giám sát hàng đợi, dead-letter và backlog. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Giám sát hàng đợi, dead-letter và backlog; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Giám sát hàng đợi, dead-letter và backlog; action «Giám sát hàng đợi, dead-letter và backlog» có success/deny/recovery states. Authorization: Có hạn mức retry và cảnh báo; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R32, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-359-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-363

REQ-V3-BC-363: Khắc phục lỗi phát thông báo/tracking event. Backend application boundary: notification xử lý notification/inbox/scoped KPI projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Khắc phục lỗi phát thông báo/tracking event; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: notification; resource notification/inbox/scoped KPI projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Khắc phục lỗi phát thông báo/tracking event; action «Khắc phục lỗi phát thông báo/tracking event» có success/deny/recovery states. Authorization: Không giả mạo sự kiện giao hàng; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R32, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-363-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).


## DES-AB-PERSONAL-DASH

Trace REQ-AB-PERSONAL-DASH. Personal dashboard; BE/application: Owned shipment stats/date range/status summaries/trend/top-volume if meaningful, safe notifications, global scoped search; metric definitions/source/as-of/lag explicit. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Counters and chart tie to eligible owned source rows and timestamps; empty data zero/empty not fabricated; foreign shipment search denied; current guard và failure/replay/recovery, no mock-only success.


## DES-AB-NOTIFICATIONS

Trace REQ-AB-NOTIFICATIONS. Personal/Merchant inbox; verified Recipient channel; BE/application: Post-commit source events, dedup per subject/purpose; safe content and authorized deep links; recipients scoped external channel not IAM. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Duplicate/reorder/revoked recipient no leak/double effect; mark-read only owned; failure retained with bounded retry; current guard và failure/replay/recovery, no mock-only success.


## DES-AB-PORTAL-SHELL

Trace REQ-AB-PORTAL-SHELL. Shared customer/Merchant shell; BE/application: Persistent sidebar/topbar/breadcrumb/context; responsive and keyboard; menu capability/spec/delivery status mapping; actual backend gates. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Each visible interactive action calls supported API or deliberate disabled availability explanation; no mock-only dashboards; no privileged menu by role label alone; current guard và failure/replay/recovery, no mock-only success.

## Approved D9 current-assignee projection

[ADR-0025](../../docs/architecture/decisions/ADR-0025-current-assignee-admin-notifications.md)
composes Merchant current assignment/event facts through public ports, with
Notifications owning its DTO and Workflow bridging the module boundary. This is
not the Customer email outbox or a durable notification inbox. Existing Identity
admissions own current authority/referenced subjects; no independent authorization
engine or cross-role permission union. Default-off physical Local/Test startup
checks and bounded source failures are mandatory. [Evidence](../../docs/implementation/admin-work-notifications.evidence.md)
closes only this approved decomposition, leaving canonical inbox/KPI/SLA obligations open.


### Retained Shipment consumer composition — 04/12/2026

`workflow.internal.RetainedShipmentNotices` now composes the published retained
`LinehaulOccurrences.find`, owning `ShipmentNoticeBindings`, genuine
`CustomerRecipientEligibility.read`, owning `ShipmentNoticeRecipients.current`
and existing V63 `ShipmentNotices` storage. One actual writable READ_COMMITTED
ConnectionHolder/Connection, thread and callback lifetime are required. Stable
source identity/exact Shipment+Parcel scope are reread through the indexed owning
port, then exact subject references are discovered. Identity population/account
locks precede current Merchant membership/initial-Owner/facility/read verification,
which precedes the notice row/effect. No constructed human Context, broad
AccountAccess, role label, new IAM purpose/issuer/DB authority or private cross-
domain SQL is used. Personal recipient is the owning eligible Customer; Business
recipient is the genuine initial Owner, never the Booking creator or all Staff.

Initial-Owner discovery preserves the immutable referenced account even if Org/
membership is inactive, solely so current Identity/read denial can block that same
queued recipient. This is internal source-bound metadata, not current authority:
`current()` still uses the existing live BusinessWorkspaces engine. Revocation
never chooses a replacement recipient or exposes a historical notice to a former
reader. Inbox source verification rereads the stable source and exact owning
binding; existing Customer/Business HTTP admission still owns every list/count/
read/linked Shipment check. No positive capability comes from storage alone.

`ARGOPOST_SHIPMENT_NOTICES_ENABLED=false` is the explicit default in existing
Compose/customer configuration. The source-bound primary inbox and existing
Spring scheduled reconciliation are created only when enabled under the accepted
LOCAL/TEST SANDBOX policy, outside Production profiles, with the existing retained
source flag. Actual source readiness is probed on the physical transaction; a
missing/disabled/unavailable source is503, never a successful empty inbox. Existing
source/target/CI/legal integration prerequisites still apply; a flag grants no
business authority. This publication does not activate any named target.

Reconciliation reads at most10 retained events per tick and processes one event
per independently committed transaction. Advance the volatile optimization cursor
only after `TransactionTemplate.execute` returns from the real commit, including
Identity precommit checks. Reject caller-owned outer transactions. No source ACK,
process-local dedup cache or new checkpoint relation is introduced. Restart replays
from zero; durable V63 uniqueness/effect is idempotent. Keep polling after a partial
page without lookahead, and periodically replay retained history to recover queued
retries and changed eligibility. Source/readiness failure backs off30seconds with a
constant sanitized warning; V63 retains its separate bounded publication attempt/
retry/state machine. Do not claim exactly-once transport or delivered/read outcomes.

Lifecycle source v2 extends this same composition when the existing
`shipping.pilot.linehaul-lifecycle-source-enabled` flag is explicitly enabled.
`readLifecycle` and `findLifecycle` use a separate feed position space; each worker
starts from zero in its selected source version. Preserve the V1 constructor and
handover-only behavior. Validate persisted event ID, Shipment/Parcel binding and
closed lifecycle/cause pairing before processing. Several genuine lifecycle facts
may share one movement; deduplicate by the stable source event, never movement.

The existing V63 catalog already supports HANDOVER and RECEIVING. Only genuine
HANDOVER_CONFIRMED and RECEIVING_CONFIRMED enqueue those respective notice types;
DEPARTED and ARRIVED remain Tracking-only and are acknowledged by the local
optimization cursor only after source validation/transaction commit, without
creating a notice. Delivery still requires its effective typed producer. No new
schema, ACL, recipient, notice type or activation flag is introduced. Existing
source reread, worker Identity eligibility, initial Owner/current Merchant access,
precommit authorization, bounded retry and durable dedup remain mandatory.

Verification:20 focused Java/architecture cases PASS; the original malformed-feed
no-effect assertion first caught constructor interaction, then passed after the
constructor selected its explicit mode without calling the effect. One existing
PG18 case also consumed actual SQL handover/depart/arrive/two partial Receiving
facts: three published notices, no transport notices, replay without duplicates,
unchanged Booking/Pricing/UNPAID/history. All five selected Identity resource stages,
cleanup and credential-log checks PASS. This is genuine upstream component/PG
integration, not named-target Web/Mobile or full Business runtime acceptance.
Positive named-target inbox, actual same-target retry/restart, required current-HEAD
CI/legal merge/postmerge and fresh M4-06 remain mandatory. No milestone is inferred
from assignment, Seal, arrival or a successful command.


<a id="retained-completed-delivery-notices"></a>
### Retained completed-Delivery inbox composition — 07/12/2026

The accepted V63 DELIVERY/DELIVERY_COMPLETED catalog now consumes the existing
Orders CompletedDeliveryOccurrences provider; no new event, storage, ACL, recipient
or Notification engine. ShipmentNoticeBindings.whole is an additive internal owning
read of the confirmed Shipment scope, immutable whole Parcel set and creation time.
Its proof is the exact genuine source subset on the original READ_COMMITTED holder,
connection and thread, before/after the read. Existing SELECT authority suffices;
no PII, commercial snapshot or additional HTTP disclosure is returned.

RetainedShipmentNotices retains the original Transfer/lifecycle constructors and
validation. Delivery must match its own genuine indexed event and source policy,
then every immutable Parcel must have one retained success. Partial success and
non-anchor earlier events do no work. Only the actual final committed Parcel event
anchors one whole-Shipment notice. No synthetic aggregate UUID or inferred delivery.
Current source/scope and immutable whole-set checks precede and surround the same
existing Identity eligibility and Business initial-Owner/current-read admission.
No fallback recipient, authority cache or public callback reused after expiry.

The existing reconciliation worker adds a separate volatile Delivery cursor and
backoff. Each event/dedup effect commits before advancing that cursor. Dispatch
and Orders position namespaces never mix; one source outage does not acknowledge
or suppress the other. Restart and periodic retained replay recover durable V63
publication retries without another table, queue or exactly-once transport claim.
The source-bound inbox rechecks its configured real sources even when empty and
revalidates genuine final-event/whole-set binding on list, unread and mark-read.

During retained Transfer or Delivery replay, a terminal PUBLISHED row can
avoid a redundant insert and publication lock only when the stored source
binding matches and the owning transaction verifies the source and current
recipient. This covers handover, receiving and whole-Shipment delivery.
It neither publishes transport milestones nor sets read_at. A missing or
pending publication follows normal reconciliation. A conflicting binding
fails closed. Inbox reads still require their own current authorization.

ARGOPOST_DELIVERY_SHIPMENT_NOTICES_ENABLED defaults false independently of the
existing M3 inbox. Opt-in requires the existing retained Delivery source and
accepted M4 POD policy; losing policy/source fails closed instead of returning an
empty successful inbox. This does not activate any target, grant or window.

59 focused Java cases in9suites PASS0skip: owning whole-binding, Transfer and
Delivery composition, current recipients, replay/commit/cursor/config/HTTP and
architecture. Nine additive mandatory method identities retain every old case and
17H2/5PG allowed skips. The initial58PASS/1FAIL was a new Mockito fixture restub
invoking the old transaction-only Answer outside a transaction; doThrow corrects
only setup, preserving the guard and denial assertions. Historical RED retained.
Actual fresh P/B PostgreSQL composition/HTTPS notification readback, full CI guard
command and hosted current-HEAD CI remain pending. Native photo/inspection and
Business provisioning in those fixtures retain their explicit component scope;
no camera/NativeHTTP/shared-target/fullM4 acceptance or DONE is inferred.


First actual paired PG/HTTPS run retained: Personal PASS312.037s including one
whole-Delivery notice, actual inbox/read/unread/replay/source-off checks; Business
FAIL279.538s at the existing10second notice transaction deadline before enqueue.
All2186source/built-Web inputs frozen, total604.195s. The same canonical selected
five-stage/credential/owned-resource audit eventually PASS after asynchronous
Ryuk exit; the initial immediate resource-absence failure is retained separately.
No shared volume/target mutation. This partial run is not full P/B acceptance.

Smallest causal correction removes duplicated nested Delivery source probes while
retaining the actual source/policy lookup immediately before/after each owning
Scope/whole read. Nested source callbacks still verify the original live physical
holder/connection/thread and exact binding. whole() already validates Scope and
source subset before/after SQL, so Delivery current() no longer repeats the separate
subset query as well. Every current() still rereads and compares the whole binding;
Identity/initial-Owner/current permissions and all enqueue/publication checks remain.
An added negative assertion withdraws the genuine source during the owning callback
and requires denial before any notice effect. No raised timeout, cached current
authority, missing-source fallback or assertion weakening. Corrected scoped Java,
full guard and actual P/B verification are pending on this final source.

Local full guards before that correction PASS269/269,0skip112.450s with2171inputs
frozen and exact owned container removal. Original earlier17failures retained:
16POSIX wrapper fixture attempts could not execute on an accidentally noexec local
tmpfs; one secondary notice-catalog count13lagged21after8additive cases. Explicit
owned tmpfs exec preflight and count21correct those test prerequisites only;
wrapper source, TLS/checksum/security, assertions and deadlines remain unchanged.


Corrected-source qualification completed:59Java/9suites PASS0skip,1095backend
inputs unchanged, including the callback source-withdrawal negative. Full exact
Linux CI guard command269/269PASS0skip120.038s,2171inputs frozen; executable-temp
preflight PASS and exact owned container removed. No deadline/assertion/skip change.

Actual corrected Personal/Business pair PASS2/2,0skip: Business355.673s,
Personal309.775s; Maven677.689s. All2186source/built-Web inputs unchanged; selected
five lifecycle stages, generated-credential diagnostic audit and exact owned
PG/Ryuk/volume absence PASS. Same genuine Booking/two legs/assignment/two-party
Release -> production Commands/JDBC terminal -> actual retained Delivery notice
with genuine Identity/current initial-Owner/read checks -> current Customer inbox
HTTPS, read/unread and idempotent mark-read -> PostgreSQL persisted readback.
Partial delivery creates no completed notice; the final genuine source event
creates exactly one, rollback leaves none, replay/restart preserve one publication
attempt. Existing current Customer + anonymous Public Delivery readback, metadata
expiry, custody, commercial snapshots and UNPAID invariants remain PASS. Source-off
inbox503/restore200 and anonymous401 are verified. Both cases retain the exact
10second notice transaction deadline. The earlier Business timeout remains RED
history, not reclassified flaky or hidden by a larger timeout.

These are qualified production-path upstream/workflow/JDBC/Customer-HTTPS
component results. Photo/inspection/token-verifier/Business provisioning inputs
retain their explicit fixture boundaries; actual camera/NativeHTTPS/realAV in
this same case, shared-target fullM4, final hosted exact-head CI, legal merge and
postmerge remain separate. Named19443/5743 stay CLOSED/untouched. CUS-05.e/f remain
IN_PROGRESS and synchronization awaits normal integration; no fullDoD claim.


<a id="delivery-customer-browser-20261207"></a>
### Same-record Customer browser qualification — 07/12/2026

The existing owning released/completed cohort now invokes
`playwright-delivery-runtime.config.ts` / `runtime-tests/delivery-customer.spec.ts`
from `S003CustomerBrowserRuntime.verifyDeliveryTracking`. It serves the actual
built Customer app and production HTTPS adapters over the same owned PostgreSQL18
records; no API fulfilment or fabricated Tracking/Notice response is used. The
registered private Linehaul reader and SPA notification routes are test-host
composition, not new production APIs or authority. Existing CA/hostname preflight,
exact SPKI pin, `ignoreHTTPSErrors: false`, retry0 and private-only diagnostics remain.
The passive HTTP resolver observer always returns null and preserves real failures.

Personal source `c3f2b1d49fb87a62c8673a1e4ae534a64af36264`: one PG case
PASS317.916s, browser1PASS0failure. Business source
`60de34513a517b345f1773b3d577f958abd35128`: one PG case PASS372.654s,
browser1PASS0failure. Each run froze2192 inputs with zero changes and passed the
selected owner's five lifecycle stages, credential-diagnostic and exact owned
PG/Ryuk/volume-absence audit. These are two separate one-case runs, not a claimed
single green batch. Their production/SQL/UI/producer/browser inputs are identical;
the only fingerprint difference is an unrelated IdentityMigration expected-history
correction adding canonicalV73/V74.

Each genuine scoped journey verifies verified Customer login, the exact owned
Shipment/two-Parcel Delivery timeline, existing Linehaul history, desktop/mobile
layout and reload; actual unread Notice, mark-read, persisted reload and link back
to Tracking; the authorized independent APT share link and anonymous Public lookup;
strict coarse Public response keys/no internal Shipment/Parcel/POD/financial fields;
anonymous private-read401 and legacy AP-SIM invalid-lookup UI. Original HTTPS/API,
source-off503/restore, receipt/replay/rollback/race, metadata, custody and UNPAID
assertions remain in the owning case. UI mark-read occurs before the original API
mark-read, which then verifies idempotent persisted state.

Historical Business first-read503 on Hoang05fc is retained. Its separate diagnostic
retest386.427s and this Business browser case passed without reproducing that
failure; no causal production correction or blanket flaky classification is claimed.
Photo/inspection/attestation and Business provisioning keep their original component
fixture boundaries. This is scoped Customer browser/HTTPS/PG verification, not
camera/device/registered NativeHTTP with actual AV in the same case, shared-target
UAT, fullM4, exact-current CI, legal merge or post-merge acceptance. Both named
integration targets remain CLOSED; no grant/schema/flag/window activation occurred.

[Current handoff and qualified evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7457740465)
records both original failures and subsequent scoped results. CUS-05.e/f and the
parent remain IN_PROGRESS; required Native/shared integration, exact-head CI,
legal merge and integrated post-merge verification still apply.

<a id="delivery-customer-foreign-owner-20261207"></a>
#### Authenticated foreign-owner qualification — 07/12/2026

The next actual paired batch uses base `b8c8fa47` plus the qualified test-only
`S003CustomerBrowserRuntime` blob `56824cb4e3b0a1805d9b7786bd352b1657784ac9`. Execution
`6533ce7e-e019-4917-83f4-ba9ab91d8627`: Personal308.959s and Business370.914s,
2PG PASS/0skip, Maven693.055s/exit0; each actual Customer browser1PASS.
All2192 source/build inputs were frozen with zero changes; selected owner five
lifecycle stages, credential diagnostics and exact PG/Ryuk/volume absence PASS.
A second verified Customer is created through genuine enrollment/SMTP/verification
before the read host starts, then logs in through actual HTTPS. Wrong-owner
Tracking/reference and Notice mark-read return404 without Shipment/Parcel/notice
IDs. Personal foreign inbox is empty/unread0; foreign Business scope returns404.
PG confirms the denied request leaves the owner's notice unread. Genuine logout
invalidates that foreign session (me401); the original owner's browser, replay,
source-off/restore, exact-Parcel, custody and UNPAID assertions remain intact.
No production API, grant, migration, permission, recipient or fixture deadline
changed. Original photo/inspection/attestation/Business-provisioning boundaries,
NativeHTTPS/camera/realAV same-case, shared UAT, exact-head CI, merge and postmerge
remain separate requirements. Both named integration windows remain CLOSED.
[Current scoped evidence/handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/136#issuecomment-7464469800).

<a id="delivery-business-return-diagnostic-20261207"></a>
#### Business return-leg consumer regression and passive diagnosis — 07/12/2026

Hoang's actual c788 Commands/ClamAV/private-bytes/Customer browser batch reported
Business RED: after Notice mark-read/reload and the genuine Xem hành trình link,
the exact Shipment URL matched but the Delivery region had0 rather than2 rows
within the unchanged12second assertion. Initial Timeline and Notice stages passed.
This remains OPEN/RCA_UNDETERMINED, distinct from the historical05fc first-read503.
No causal production correction or blanket flaky classification is established.

The test-only return collector (blob `88921760a639a21ef793b37880ee0da305160a65`) records at most24 GET observations:
closed request kind, status, elapsed time and failed boolean; plus same-URL boolean,
Delivery region presence/busy/row/alert counts. No URL, ID, body, header, token,
photo or screenshot is persisted. Listeners are removed immediately after the
original link/URL/two-row assertions; diagnostic errors never replace their result.
Original test/global/assertion timeouts, retries0 and strict TLS remain unchanged.
Actual typecheck and scoped lint PASS. Owned Business execution
`a56cbe26-63d5-4818-9e4d-fdba7f360a54` passed381.105s (Maven394.084s),
1PG/1actual Customer browser PASS/0skip,2192inputs unchanged and selected five-stage,
credential and exact owned-resource absence audit PASS. Return completed879ms;
Shipment/Preparation/Management/Linehaul/Delivery GETs all200 (67/76/81/88/88ms),
Delivery rows2/busyfalse/alerts0. This run retains component inspection and therefore
does not close the consumer's actualAV regression or prove Native camera/HTTPS,
shared UAT, finalCI, legalmerge or postmerge. Consumer safe return-leg status/loading
and exception evidence is requested before selecting a causal remediation.

Exact78add Portable run47699768318/artifact16009275539 digest
`c2019754bd9bd2a9aac6585d6a73d5a517c675397f06601d92048353aae8ab4e`
is independently qualified:71migration checksums match Git,0migration failures,
same deployment/DB/migrations/bind receipts over cold/restart,5healthy services,
zero automatic accounts/grants and23foundation browser cases PASS. It is scoped
foundation evidence, not Delivery acceptance or a replacement for current required
Backend checks. [Consumer RED and coordination](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7457076688).

Subsequent matching actualAV execution on source1249,
`6e41ee01-580d-4e83-b130-3240b24477d4`, is terminal Business391.208s1PG/1actual
Customer browserPASS0skip (Maven406.062s),2192inputs unchanged/selected owner audit
PASS. Actual Platform private bytes and pinned ClamAV feed production Commands,
retained Tracking/Notice and the same-record Customer browser. Return879ms:
Shipment/Preparation/Management/LinehaulV2/Delivery all200 (67/73/80/83/84ms),
Delivery2rows/busyfalse/alerts0. Owned scanner/network removal and PG/Ryuk/volume
absence are verified; existing definitions were mountedREADONLY and no named
service/volume/actor/grant/window was changed. A prior scanner preflight stopped
beforePG because an internal-network port was not effective; its owned resources
were removed. Successful setup uses a private owned bridge with one loopback-only
listener, nonroot100:101/read-only/no-caps/no-new-privileges. This stronger matching
result still does not reproduce or causally resolve Hoang's original consumerRED;
safe original return-leg HTTP/UI evidence is awaited. Photo/attestation/Business
provisioning and Native camera/HTTP/sharedUAT/fullM4 boundaries remain explicit.

<a id="foundation-v74-fixture-correction-20261207"></a>
#### Integration CI fixture inventory correction — 07/12/2026

Exact134/c788 PG job146235456692 finished with complete2045identities/200suites:
2037PASS/3FAIL/5allowed skips. Artifact16012696866 digest
`597b678afeedfe01ffa2d3182f78200404a71fb73a6e68394b4703ef491200a9`
identifies only PostgresFoundationTests.nineSchemasAndTablesBelongToOwner,
.validateAndRerunPreserveDataAndChecksums and
PostgresTestcontainersTests.schemasAndObjectsBelongToOwner as failures.
Focused correction `de4ca16dea92b92b5f1545bad360f61702211513` changes only the two
fixture files: preserve all228prior expected tables, add exactly both V73 release
and three V74 Orders POD/attempt tables, verify all233exact owners with212canonical
owner tables, and appendV74 to Foundation's70prior history versions. All existing
owner mappings, denial/checksum/noop/data assertions, method IDs and SQL/ACL/main/
CI/deadline/skip policy are unchanged.

Actual untouched inventory method RED4.949s proves228expected/233actual, exactly
five added names and zero removed;2192inputs unchanged/selected demo-owner cleanup
PASS. After correction, separate owned TC schema/validate-rerun/V1→V2 batch3PGPASS
0skip (3.858/4.634/1.653s; Maven34.723s),2192unchanged/demo-owner auditPASS.
Canonical prepare-postgres.py then supplied a new tmpfs-only5433target: both failed
Foundation methods plus runtimeDDL/history denial and immutable event/receipt
checks4PGPASS0skip (batch19.987s including bootstrap),2177tracked sources unchanged,
credential auditPASS and exact labeled container absent. These are separate3+4
batches, not a fabricated single runtime acceptance. Four source/inventory guards
PASS2.566s; all71canonical expected versions match source. New exact-head required
CI, the separate open Business regression, legalmerge and postmerge still apply.

<a id="native-https-customer-acceptance-20261207"></a>
#### Registered Native HTTPS to Customer consumer acceptance — 07/12/2026

Source `5ef5d905d7e18109bbecbfb805d5e7214e024b62`, helper blob
`3ddb8ad34bfb23323daa924641146e35b70b9237`, consumes the existing owning
released-cohort callback without rebuilding its upstream engines. Two additive
mandatory IdentityGrant cases preserve both original Commands cases. Actual
production Native login/JWT admission and registered completion routes perform
original reserve, raw image PUT, explicit delivered confirmation and same-key
completion replay over the exact original Personal/Business two-Parcel records.
Real Platform private-byte inspection uses pinned ClamAV. Customer browser, private
Tracking/current recipient notice/read-unread persistence, authenticated foreign
owner and anonymous coarse Public projection then read those same records.
Client-authored serverObjectId is rejected400; anonymous private access401;
accepted image alone remains NONE/version1; completion is DELIVERED/version2;
replay retains one server receipt. Native logout makes the old token401. Existing
custody, commercial baseline and UNPAID assertions remain unchanged. TLS verifies
the owned CA and hostname; no redirect, trust-all, cookie or cache-store fallback.

Personal execution `e5dcfd31-c533-423f-98e7-158cddab89a3`: one PG case PASS309.421s,
Maven322.118s/exit0. Separate Business execution
`05fd33af-731d-4f58-8e46-77d569ff7b49`: one PG case PASS348.995s,
Maven361.924s/exit0. Each includes one actual Customer browser PASS0skip;
2193source/build inputs frozen/zero changed, selected owner's five lifecycle stages,
credential-diagnostic and exact owned PG/Ryuk/volume absence audit PASS. Both owned
scanner/network removals PASS; the existing definitions volume was mountedREADONLY,
with nonroot/read-only/no-caps/no-new-privileges and a loopback-only listener.
Business Notice-return894ms/all5GET200/rows2/busyfalse/alerts0; Personal262ms/all4GET200.
These passes do not causally close Hoang's original c788 return-leg RED.

The initial Personal prototype RED261.710s is retained: the test host omitted the
existing OnboardingHttpErrors advice, yielding503 instead of the asserted400.
The full application already contains that advice; only the acceptance host was
corrected. Its initial audit also rejected a JWT put into the strict43character DB
registry. The correction keeps that registry unchanged and stores issued Native
JWT/refresh in a separate private registry audited against all existing diagnostic
and public artifact paths. Five new privacy guards cover malformed/oversize/link
and token leaks. No real secret is published. The first full275guard run retained
one stale additive-count assertion39vs41; only the exact two-case count is corrected.
Final Linux275PASS0skip/121.272s (owned wrapper123.013s), zero changed inputs and
exact container absence PASS. The required catalog now has2042PG PASS+5allowed
identities, not a claim that the full2047hosted cases already ran; H2 and every old
case/skip/deadline/security rule are preserved.

CI correction `9ba5842e22e37f0dfb92afbc8cf8c917c469f111` changes only the matrix
job condition and its guard: successful-prerequisite obsolete verification can
cancel, while a cancelled prerequisite still reaches the unchanged strict failure
step. Full Linux proof includes the real POSIX failed/cancelled/skipped/unknown
prerequisite checks; required names, suites, concurrency, timeouts and always-on
cleanup/evidence remain unchanged. Existing old-head47720794040 was cancelled via
normal then documented force-cancel after its always() job ignored normal cancel;
no tests were skipped or required check substituted. New-head CI remains required.

This is SOURCE/TEST consumer acceptance with synthetic photo/attestation and the
existing Business provisioning fixture. CI uses the explicitly labelled controlled
INSTREAM fixture unless the real-AV test port is supplied; that fixture is not AV
acceptance. Actual camera/device Mobile, shared-target fullM4, unresolved consumer
RCA, current hostedCI, legal merge and postmerge remain separate. Both named19443/
5743 windows stay CLOSED; no principal/grant/flag/migration/volume activation.
CUS-05.e/f and the parent remain IN_PROGRESS/SYNC_PENDING. Triet keeps owning Mobile
and camera acceptance; Hoang keeps physical/Platform sources. The three upload seams
remain ACK_INTEGRATED e935→540; no Nam business decision is pending for them.

<a id="retained-binding-currentness-20261207"></a>
#### Retained binding currentness correction — 07/12/2026

Source `daf80bedcab0e7665cf3a299e6020bd2555fbca1` bounds the synchronous
ShipmentNoticeBindings.read callback to its owning call. Full retained event/policy
checks bracket the immutable metadata read; callbacks retain the original live
ConnectionHolder, physical Connection, thread and exact Shipment/Parcel subset.
An escaped callback is rejected even in the same transaction. Transfer current()
removes only the adjacent duplicate pre-probe already present inside readScope.
Delivery whole/current and final-event aggregation predicates are unchanged.
Identity admission/population locks, current initial Owner/membership/read checks,
commit guards, source flags and all deadlines/assertions remain. No authority,
SQL, ACL, API, UI, schema or recipient delta is introduced.

Three additive mandatory cases preserve every previous ID. On the old source
the nested-probe regression fails and an escaped metadata callback is accepted;
the corrected callback regression is RED because the required exception is absent.
The first candidate batch61PASS/1FAIL was a Mockito restub invoking the pre-existing
fixture answer during setup, not a product failure. Correct doAnswer preserves the
new assertion. Final62Java/9suites PASS0skip40.675s includes24architecture and owning
Orders/Identity/Merchant/readiness/revocation/Delivery cases,2179frozen inputs.
Full275LinuxguardsPASS0skip120.465s uses read-only/nonroot/network-none source,
zero changed inputs and exact owned cleanup. The subsequent fixture-only restub
correction preserves the catalog/method inventory; its affected mandatory-inventory
guard separatelyPASS. H2 expected1364PASS+17allowed and PG2045PASS+5allowed retain
all parent identities/skips; these counts do not claim the full new CI has run.

Original affected courierCompletionPersistsFreshBusinessAfterGenuineRelease on
candidate source: execution a3cd8eb3-7c57-4a34-8b60-9a88c71a6746,
1PG PASS361.275s/Maven374.109s and actual same-record Customer browser1PASS0skip.
Registered production Commands, real pinned ClamAV/private bytes, retained inbox,
foreign-owner/privacy, original replay/race/rollback/expiry and UNPAID invariants
remain. Business Notice-return892ms, all5GET200, Timeline2rows/busyfalse/noalerts.
2194source/build inputs frozen; selected five-stage credential/exact-owned
PG/Ryuk/volume absence and scanner/network cleanupPASS. Shared5healthy services and
8volumes are identical before/after. The two private optional Full-JAR test files
were compiled but their Native-only hook was not invoked by this original case.
This proof is not camera/device/shared-UAT or a complete causal closure of Hoang's
original503. His50waiter/holder edges establish observed scheduler contention;
endpoint-request-to-PID linkage and independent affected-consumer closure remain.
His separate schema-only probe consolidation is not silently included here.

Normal merge c2910dfa consumes Triet0f8a88cb credential-origin correction; exact
Mobile subtree equals producer0f8. Nam independently verifies12actual-source
positive/negative/concurrency cases, eight source hashes frozen, OS vault/fetch
fixtures and real network blocked. Unknown/unbound manager calls correctly throw
SESSION_CHANGED; initial10PASS/2harness expectation failures are retained separately.
The producer107Mobile/App/Hermes evidence is reused only at its scoped source level.
No new issuer, target trust, credential, grant or activation is supplied.

CUS-05.e/f stay IN_PROGRESS/SYNC_PENDING. Current required CI/legal merge/postmerge,
real Mobile camera and shared M3/M4 acceptance remain. Both named windows stay
CLOSED. Existing returnRED and all previous CI failures remain historical evidence;
no flaky label, timeout increase, lock bypass or full-M4 claim is made.

<a id="native-https-host-exporter-20261207"></a>
#### Same-cohort Native HTTPS Host/exporter — 07/12/2026

The existing released-cohort seam remains the sole owner of its original records,
actors, finite grants and teardown. `ReleasedCompletionCohortConsumer` preserves
its original eight-argument method. An additive deadline-aware callback receives
that same fixture's `scope.until()`; a missing deadline is rejected, never replaced
with a new lease. Neither this tooling nor the public descriptor grants authority.

Prepare before creating the cohort or building the debug app. After the current
Backend/test classes are compiled, invoke the public test-classpath entry point:

```text
java -cp <qualified-test-classpath> -Dtest.pod.full-application=true   -Dtest.pod.full-application-jar=<matching-backend.jar>   com.elogistic.backend.identity.internal.infrastructure.CourierNativeHttpsPreparation   prepare <new-owner-private-directory>
```

This creates only owned TLS material, a frozen loopback HTTPS origin and
`native-host-public-safe.json` in PREPARED state; no database, cohort, actor,
grant, listener or authority deadline. Preserve its private handle/key locally.
Only the public leaf/descriptor may be supplied to the debug build. Use Triet's
`nativeTestTrust.cjs` build validator with independently captured source/helper/JAR
hashes. Helper SHA256 covers, in order, the four compiled classes
CourierCompletionCustomerNativeHttpsRuntime, CourierCompletionFullBackendProcess,
CourierNativeHttpsHost and CourierNativeHttpsPreparation. For each, hash big-endian
32-bit name length, UTF-8 fully-qualified name, big-endian 32-bit byte length and
actual class bytes. The descriptor is not its own independent expected value.

Resume the genuine original fixture with
`-Dtest.pod.native-host-prepared=<same-directory>` and the same FULL_JAR settings.
`forRun()` verifies the original source/helper/JAR/origin/leaf binding and consumes
that preparation once. `consumer(prepared, nativeConsumer)` attaches the synchronous
Native consumer to the original freshly released Personal or Business cohort.
Its scoped Host supplies the original assignment reference, exact two labels,
origin, public descriptor/leaf and credentials through private in-process access.
Keep credentials out of console, public descriptor, GitHub and artifacts.
The consumer must finish before the original deadline and return in the same
callback; escaped/foreign-thread/closed Host access is rejected. Existing original
PostgreSQL, customer browser, receipt, custody and UNPAID postconditions remain.

FULL_JAR uses the actual packaged Backend in its own JVM, exact current main
class/resource inventory and its own Runtime DataSource; no test classpath or
injected released provider. Existing accepted LOCAL/TEST configuration enables
Native completion, Assignment, Operations and the owning immutable Orders label
reader. Before READY, actual native admission must read Sites, discover the
original assignment, read its exact labels and genuine release workspace, then
logout the readiness session. READY retains the earliest original grant deadline
or certificate expiry. The consumer validates READY against its saved PREPARED
origin/DER/source/helper/JAR; no new900s, automatic renewal, trust-all, global CA,
LAN or Production activation. CLOSED retires the private key/handle and the owned
process; the public historical leaf/descriptor remains non-authorizing evidence.

Source `3aeede068e47226ab4b6a7e2a4297f2500ce8a77` is qualified over candidate
0f012590 plus the exact compiled helper bundle
`92d8652f9dc73d05d9f4ce15aef740e440ca6b7e95aa13a013d54f5b5bdee437`;
full main JAR SHA256
`22b7598303b54990f45ebc587a6dc23d8b0e9a374df1dada925e8bbf2855158c`.
Independent Java preparation plus Triet's actual017 build consumer accepts
PREPARED and rejects it for runtime. The actual READY observer separately accepts
the captured original source/helper/JAR/origin/DER and original deadline.
Six additive TLS/lifetime/compatibility cases preserve all previous IDs/skips:
H2 expected1370PASS+17allowed and PG2051PASS+5allowed, not full-suite execution
claims. Scoped80Java/11suitesPASS0skip35.686s, full275LinuxguardsPASS0skip
115.448s wrapper, and subsequent6TLS casesPASS24.371s are retained.

Actual corrected fresh Personal execution `bf811595-0cda-45fa-a630-3875c0b95e86`:
1PG PASS315.810s, Maven328.614s/exit0, actual same-record Customer browser and
production Native Sites/list/detail/release/reserve/rawPUT/explicitComplete/replay/
logout PASS. Real pinned ClamAV inspects private bytes. Initial image acceptance
remains NONE1, explicit confirmation DELIVERED2; original two-Parcel exact set,
receipt/custody/retention/UNPAID and current Customer/Public/Notice checks remain.
2204source/build inputs frozen, zero changed; selected lifecycle/credential/exact
PG-Ryuk-volume absence and owned scanner/network cleanup PASS. Descriptor CLOSED,
private key/handle retired; all9 previously stopped shared19443 containers and
8volumes remain exactly unchanged. Synthetic photo/attestation and existing
Business provisioning fixture are not actual camera or Merchant UAT.

Preserved earlier exporter attempt:1PG FAIL270.186s/Maven283.081s at normal
Assignment detail503 after Sites/list PASS. Causal inspection identifies missing
existing Operations+Inventory activation in the new owned full-JAR test helper;
the genuine Orders label reader correctly fails closed. Only test settings were
corrected. READY is now gated after exact normal App reads and readiness logout;
no product guard, ACL, assertion, timeout or grant was weakened. Earlier full-root
startup configuration failures and the separate legacy full-root Personal306.548s
proof remain historical, not substituted for this final exporter case. Business
full-JAR/exporter and actual device verification remain distinct next steps.


This is Source/Test Host interoperability, not actual Android camera/device,
shared-target M4 acceptance, hosted CI, legal merge or postmerge proof. Named19443
and5743 windows remain CLOSED; all original WIP, cohorts and volumes are preserved.
CUS-05.e/f remain IN_PROGRESS/SYNC_PENDING until their full DoD is met.


<a id="shared-target-native-preparation-20261207"></a>
#### Existing shared-target Native build preparation — 07/12/2026

The accepted [bounded shared trust contract](../../app/frontend/mobile/plugins/shared-target-trust-proposal.md)
is separate from the SourceTest callback above. Nam owns the public preparation
mapping; Triet owns the debug client and descriptor validator. The default-OFF
SOURCE/TEST approval does not authorize starting or migrating a shared target.

Use `scripts/runtime/prepare-shared-native.cjs` with explicit `--root`, `--origin`,
`--source-sha`, `--client-source-sha`, `--jar`, `--jar-sha256`, `--ca`,
`--ca-der-sha256`, `--leaf`, `--leaf-der-sha256` and a fresh `--output` directory.
Provide independently qualified source commits, packaged JAR digest and existing
public CA/leaf DER digests; do not copy expected values from an untrusted descriptor.
The actual Backend/Mobile source must match those commits. The helper digest is
SHA256 of the actual preparation script bytes. The existing consumer computes
`bindingDigest` and validates the exact profile, chain, host, public material and
frozen build binding. No duplicate TLS policy or authority engine is introduced.

The operator copies public certificates only, never rotates keys/certificates or
reads private keys. It creates PREPARED plus separate independently captured build
expectations and a successful preparation record. Existing output is never
replaced. This command has no READY, APK, receipt, expiry, grant, target-start,
migration, network-listener or business-operation option. PREPARED is rejected by
`readReadyDescriptor` and cannot produce `runtimePayload`.

Actual verified shared public CA/leaf plus the qualified image JAR were accepted
by the owning5e8 consumer at PREPARED; eight wrong-binding/unsupported-authority/
output-reuse cases denied.29 owning trust tests, lint and typecheck PASS locally.
These are source/build evidence, not shared Android/HTTPS/business acceptance.
The independently reproduced Native original-receipt/deadline replacement finding
at [PR132](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7481986433)
remains a separate consumer correction; do not infer runtime-gate acceptance.

The future owning target controller must publish READY only from current genuine
readiness and the original finite authority receipt/deadline, independently verify
installed APK/build bindings, recheck before credentials/actions, and mirror CLOSED
at cleanup. Its target activation and original window remain separately controlled.
No PREPARED material can reopen a CLOSED window or replace current API authority.
