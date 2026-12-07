# Design 009 — tracking-event-core-public-lookup

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## Construction

BE: Canonical append-only events, privacy projection/rate limit.

FE: Public masked tracking; Sender owned/Merchant scoped timeline; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Orders event nguồn; projection không ghi lại state. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-003

REQ-V3-BC-003: Tra cứu tracking giới hạn. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tra cứu tracking giới hạn; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Public — Tra cứu tracking giới hạn; action «Tra cứu tracking giới hạn» có success/deny/recovery states. Authorization: Không lộ PII, COD nhạy cảm; tăng xác minh khi cần; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R01, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-003-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-013

REQ-V3-BC-013: Theo dõi mọi Shipment thuộc Merchant. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi mọi Shipment thuộc Merchant; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Theo dõi mọi Shipment thuộc Merchant; action «Theo dõi mọi Shipment thuộc Merchant» có success/deny/recovery states. Authorization: Không cross-tenant; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-013-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-027

REQ-V3-BC-027: Tra cứu trạng thái Shipment thuộc scope. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tra cứu trạng thái Shipment thuộc scope; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Tra cứu trạng thái Shipment thuộc scope; action «Tra cứu trạng thái Shipment thuộc scope» có success/deny/recovery states. Authorization: Merchant isolation; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R03, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-027-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-051

REQ-V3-BC-051: Theo dõi sự kiện và nhiệm vụ vận chuyển. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi sự kiện và nhiệm vụ vận chuyển; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi sự kiện và nhiệm vụ vận chuyển; action «Theo dõi sự kiện và nhiệm vụ vận chuyển» có success/deny/recovery states. Authorization: Không truy cập ngoài region; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R06, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-051-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-060

REQ-V3-BC-060: Xem lịch sử nhiệm vụ cá nhân. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem lịch sử nhiệm vụ cá nhân; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem lịch sử nhiệm vụ cá nhân; action «Xem lịch sử nhiệm vụ cá nhân» có success/deny/recovery states. Authorization: PII tối thiểu; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-060-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-068

REQ-V3-BC-068: Xem trạng thái kiện tại Station. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem trạng thái kiện tại Station; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem trạng thái kiện tại Station; action «Xem trạng thái kiện tại Station» có success/deny/recovery states. Authorization: Đúng station scope; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R08, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-068-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-078

REQ-V3-BC-078: Xem thông tin liên hệ người nhận tối thiểu. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem thông tin liên hệ người nhận tối thiểu; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem thông tin liên hệ người nhận tối thiểu; action «Xem thông tin liên hệ người nhận tối thiểu» có success/deny/recovery states. Authorization: Chỉ trong assignment; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-078-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-080

REQ-V3-BC-080: Nhận/tra cứu thông tin trạng thái giới hạn. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Nhận/tra cứu thông tin trạng thái giới hạn; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Verified Recipient channel — Nhận/tra cứu thông tin trạng thái giới hạn; action «Nhận/tra cứu thông tin trạng thái giới hạn» có success/deny/recovery states. Authorization: Không login; xác minh phù hợp; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R10, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-080-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-106

REQ-V3-BC-106: Tra tracking, POD và điểm quét cuối. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tra tracking, POD và điểm quét cuối; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tra tracking, POD và điểm quét cuối; action «Tra tracking, POD và điểm quét cuối» có success/deny/recovery states. Authorization: Chỉ ticket/scope được phân công; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-106-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-126

REQ-V3-BC-126: Xem lịch sử tracking/custody có chứng cứ. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem lịch sử tracking/custody có chứng cứ; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem lịch sử tracking/custody có chứng cứ; action «Xem lịch sử tracking/custody có chứng cứ» có success/deny/recovery states. Authorization: Chỉ dữ liệu được cấp; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R17, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-126-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-143

REQ-V3-BC-143: Tra cứu tất cả Shipment do mình tạo. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tra cứu tất cả Shipment do mình tạo; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Personal — Tra cứu tất cả Shipment do mình tạo; action «Tra cứu tất cả Shipment do mình tạo» có success/deny/recovery states. Authorization: Resource owner isolation; không cross-account; permission code DECISION_REQUIRED (no runtime allowlist expansion); PERSONAL_OWNER. Test fixtures riêng: valid R18, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-143-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-170

REQ-V3-BC-170: Theo dõi giao chậm, vận đơn bất thường và tiến độ. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi giao chậm, vận đơn bất thường và tiến độ; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Theo dõi giao chậm, vận đơn bất thường và tiến độ; action «Theo dõi giao chậm, vận đơn bất thường và tiến độ» có success/deny/recovery states. Authorization: Đúng scope Merchant/branch; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R19, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-170-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-186

REQ-V3-BC-186: Theo dõi trạng thái kiện đã bàn giao cho hãng. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi trạng thái kiện đã bàn giao cho hãng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Theo dõi trạng thái kiện đã bàn giao cho hãng; action «Theo dõi trạng thái kiện đã bàn giao cho hãng» có success/deny/recovery states. Authorization: Chỉ kho/đơn thuộc scope; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R20, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-186-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-194

REQ-V3-BC-194: Theo dõi giao chậm, giao thất bại và thông báo bất thường. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi giao chậm, giao thất bại và thông báo bất thường; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Theo dõi giao chậm, giao thất bại và thông báo bất thường; action «Theo dõi giao chậm, giao thất bại và thông báo bất thường» có success/deny/recovery states. Authorization: Chỉ dữ liệu cần cho CSKH; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R21, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-194-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-293

REQ-V3-BC-293: Xử lý yêu cầu giao chậm qua điểm quét cuối. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xử lý yêu cầu giao chậm qua điểm quét cuối; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xử lý yêu cầu giao chậm qua điểm quét cuối; action «Xử lý yêu cầu giao chậm qua điểm quét cuối» có success/deny/recovery states. Authorization: Không giả lập tracking event; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-293-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-315

REQ-V3-BC-315: Đọc tracking events để kiểm toán vận chuyển. Backend application boundary: orders xử lý source tracking event/scoped projection; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đọc tracking events để kiểm toán vận chuyển; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource source tracking event/scoped projection. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đọc tracking events để kiểm toán vận chuyển; action «Đọc tracking events để kiểm toán vận chuyển» có success/deny/recovery states. Authorization: Không sửa trạng thái/attempt; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R17, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-315-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).

## M3/M4 consumer preparation — Nam, 2026-12-03

Baseline develop `396843179083ce9d34c1e6d93f4d523aa629dd2a`: CUS-05.a–c
DONE scoped; current `PilotHandling` and Customer/Business client accept only
Booking/`CARRIER_ACCEPTED_AT_STATION`. M2 Sorting/Seal does not publish a Customer
milestone. Preserve those readers, permissions, label/PDF, financial snapshot and
all Personal/Business routes. Do not use private Dispatch SQL or a second engine.

CUS-05.d preparation reuses the exact **proposed**, not effective, NER-V1 envelope
at [PR60 source](https://github.com/phamquoainam/logistics-capstone-project/blob/5de7dca22bd680678d429bf348d6531f90227d4e/docs/implementation/network-customer-event-contract.proposed.md).
A pure decoder may be tested without a network adapter or UI activation. It must
reject unknown/private fields, foreign Shipment/Parcel references, conflicting or
duplicate events, unsupported source/type pairs and successors before their
authorized predecessor. Keep the server causal order despite clock skew; do not
sort by display timestamp or derive Shipment state/payment from events. Proposed
network types must still be rejected by the existing live handling reader.

No new endpoint, authorization issuer, cursor key, permission, database object,
ACL, notification delivery or public disclosure is activated by preparation.
Hoàng's genuine Transfer/Receiving port and Triết's handover/Delivery/POD facts
must supply exact effective contracts, source SHA, authorization and runtime
evidence before connection. Old NER reviewer/writer chains are superseded by
Lean; the actual missing source/trust/disclosure boundaries remain dependencies.

### CUS-05.f disclosure/recipient decision — Owner approved 2026-12-03

Owner accepted this bounded policy in the authenticated response titled
“BUSINESS DECISION — CUS-05.f TRACKING DISCLOSURE & NOTIFICATION POLICY”.
Reference: `OWNER-CUS05F-LOCAL-20261203`, D-V3-06 Tracking scope and DEC-20 P0
Shipment recipient/event catalog. The older Spec003 PRIVACY-01 Merchant evidence
policy is preserved; this does not approve every other D-V3-06/DEC-20 scope.

Effective bounded LOCAL/TEST business policy:

- Personal timeline: current authenticated Shipment owner. Business timeline:
  current Organization/facility `shipment.draft.read` authority, matching the
  immutable Shipment facility; never historical creator as Organization owner.
  Genuine handover/receiving/delivery events may expose only their event type,
  occurredAt, owned Parcel subset and operational site **code**, no private proof,
  driver/receiver identity, contact/address, price, full Manifest set or audit keys.
- Public: possession of the existing high-entropy Shipment code permits **only**
  coarse current progress and genuine milestone timestamps. No internal UUIDs,
  Parcel codes/counts, site codes, route, addresses, contacts, Organization,
  financial facts, POD/media or exception detail. Unknown code and unavailable
  source remain distinct safe outcomes; apply the existing public rate-limiter,
  no-store and HTTPS controls. Exact route is a technical choice, not permission
  to weaken authentication on any existing private endpoint. No new secret or
  verification channel/provider is introduced by this decision. Current `AP-SIM-`
  Shipment code is a reversible internal Shipment UUID, so it is **not** an approved
  public credential. A concrete independent opaque lookup identifier adjustment
  must be resolved before enabling public reads; never expose the internal UUID.
- P0 notification scope: in-app metadata only for genuinely committed handover,
  receiving and completed delivery events. Personal recipient is the current
  owner; Business recipient is the current active initial Owner with present
  Shipment read scope, not all members or a stale creator. One logical notice per
  `(sourceEventId, recipientId, purpose)`, recheck current access before delivery,
  list/deep-link/read. No external email/SMS/push, private body, artificial success
  or lifecycle mutation. Bounded retry retains failures. The existing notification
  engine is reused; any necessary DB ACL delta needs its own exact authorized
  scope, not implied by this business decision. Persisted read/unread behavior and
  the Notification Center are in scope; never record delivery/read without proof.
- No Production rollout, new IAM grant, trust/key lifecycle, database privilege
  or change to price/custody authority is authorized by this decision. Exact
  producer/read-back/negative/runtime/CI/merge evidence remains mandatory.

Disclosure/recipient policy is accepted; technical issuer/source, safe public
identifier and notification persistence/ACL readiness are separate. Keep new live
readers inactive until their concrete dependencies are verified. M3/M4 and parent
CUS-05 stay incomplete; preparation or targeted tests are not runtime acceptance.

### Safe public lookup reference adjustment — Owner approved 2026-12-03

The existing `AP-SIM-` code strips the dashes from `orders.pilot_shipment.id`.
Using it as an anonymous lookup credential would violate the accepted policy.
Recommended exact adjustment: add one independent immutable, unique
`public_tracking_reference` to the existing Orders Shipment row, with format
`APT-` plus 64 lowercase hex characters from two independently generated UUIDv4
values (244 random bits, no Shipment/Parcel/actor input). This is a public lookup
identifier, not a new identity/token issuer, encryption key or account authority.

Use an available forward migration after actual V60 (coordinate version collision
with Hoàng), a volatile random default for existing/new rows, NOT NULL, unique and
format checks. Preserve every existing ID, business column, immutable snapshot,
event, obligation, receipt and table grant. Existing runtime table-level SELECT/
INSERT covers the new column: no UPDATE, new role/membership/ACL or function grant.
Return it only through current Personal owner/Business scoped read admission;
do not replace the existing internal Shipment/label codes or change scan behavior.
Keep it out of logs, URLs to third parties and analytics. Public POST uses the exact
opaque reference in its bounded JSON body (not a query/path credential), returns the approved minimal projection only, no-store with the
existing anonymous limiter/security controls. Invalid/unknown reference has a safe
uniform outcome; unavailable source is an error, never a synthetic empty journey.

Owner explicitly accepted this exact adjustment in “APPROVED — SAFE PUBLIC
TRACKING REFERENCE ADJUSTMENT”, reference `OWNER-CUS05F-REFERENCE-LOCAL-20261203`.
It authorizes bounded LOCAL/TEST column/backfill/default/immutability implementation,
not extra ACL/runtime/IAM privilege or Production. Nam reserves V62 because OPS07
contract74db106 reserves V61; no V62 shared-target activation before compatible
ordering is resolved. Existing database history/volumes are retained; no repair or
out-of-order migration. Implementation, effective privilege verification and
genuine acceptance remain separate; this policy is not runtime PASS.
Fresh/upgrade migration and privilege/immutable-data tests, enumeration/privacy
negative tests, genuine browser/API/PG read-back, CI and postmerge verification
remain required. Notification storage now has its own exact Owner-approved
exception `OWNER-CUS05F-NOTICE-LOCAL-20261204`, recorded in
[Spec028](../028-notifications-analytics-sla/design.md#shipment-in-app-persistence).
It does not repurpose the source-bound Merchant application/task tables or
authorize any wider source/Identity/DB bridge. Source/current-recipient admission,
durable replay, inbox runtime and integrated acceptance remain separate gaps.

### M3 Orders minimal labels — bounded assigned-Driver compatibility

At developfd77e4f, `StationParcelReads.get` already validates the actual physical
resource/current owning callback, exact Dispatch-held bindings before/after each
read, <=100 distinct Parcel inputs and complete source consistency/input order.
For accepted OPS07.a first-leg pre-handover reads, Nam permits compatible use
through genuine native COURIER admission plus Dispatch's live issued Trip view:
current assignment, both endpoint finite LINEHAUL_TRIP_READ/SITE_READ grants,
exact sealed Manifest set and current original-site custody on that same physical
transaction. Return only existing six-field minimal projection; no CarrierCargo,
PDF/contact/price/Organization data, new Orders privilege or parallel reader.
`resolve`/arbitrary barcode enumeration and post-handover/multi-hop authority are
not included. S1 metadata is not current Dispatch custody. Source issuance,
constructed/escaped/revoked callback denial and genuine Courier/Trip integration
remain producer requirements; interface compatibility is not producer/runtime ACK.
[Exact owner response and migration coordination](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7387005471).


#### Immutable labels follow-up — 04/12/2026

[Hoàng's concrete post-handover request](https://github.com/phamquoainam/logistics-capstone-project/pull/101#issuecomment-7387165410)
identifies why the S1 six-field `get` cannot be used as current lifecycle evidence:
its source requires exactly the historical Station acceptance event. Keep that
reader and all existing callers unchanged. The smallest additive owning port is
`StationParcelReads.labels(Access, List<Binding>)`, returning only immutable
`Label(parcelId, shipmentId, barcode)` from confirmed Orders records, <=100
distinct exact bindings, original input order, whole-read denial on any mismatch.
It queries no Dispatch/private tables and neither derives nor returns holder,
site, state, handling version, contact, price, PDF or lifecycle events.

The same genuine issued current authority and exact held-set checks remain
mandatory before/after the owning read on the actual joined physical resource.
This is source preparation, with no bean, endpoint, IAM, ACL or caller expansion.
An eventual Driver/destination integration must use the separately approved
physical contract and live issued current-holder/assignment proof at that point;
a caller-created Access, historical S1 event or labels output supplies none of
that authority. No barcode resolve/enumeration permission is added. Original
S1 label/barcode bytes and existing `get`/`resolve` semantics remain unchanged.
The source tests deliberately remove S1 events only in an isolated H2 fixture to
prove labels/state separation; this is not genuine handover/custody acceptance.


#### Recorded receipt labels — 04/12/2026

[Hoàng's exact own-receipt request](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7388455742)
is distinct from current custody: after genuine handover, the origin actor may
need its immutable original-key receipt without claiming it still holds cargo.
Add `StationParcelReads.recordedLabels(RecordedAccess, List<Binding>)`; retain
the current-held `Access`/get/labels/resolve contracts unchanged. Return only the
same `Label(parcelId, shipmentId, barcode)`, <=100 distinct exact confirmed
bindings, original input order and whole-read denial.

`RecordedAccess` must bind Workflow's live issued Dispatch recorded-receipt view:
genuine current OPS/original action+site authorization, exact original actor/key/
immutable receipt/Seal set, and per-binding proof before/after disclosure. Orders
requires the actual joined READ_COMMITTED transaction, same physical resource,
complete confirmed identity source and current proof before/after the read. No
private Dispatch SQL, S1 state, current custody, PDF/contact/Org/price, arbitrary
enumeration or another actor's receipt is returned or authorized. RecordedAccess
cannot be used as current-held Access. No new issuer or DB privilege.

This additive contribution creates no bean, endpoint or runtime wiring. Hoàng's
effective physical producer must supply genuine issued original-key receipt
proof before consumption; constructed/no-op fixture callbacks are not authority.
Three cases first reproduce the missing reader RED, then verify immutable receipt
identity without S1 events, current/physical/isolation/exact-receipt checks,
malformed/foreign/partial/unconfirmed denial and three-field disclosure. Existing
thirteen parcel/routing cases remain mandatory; all sixteen parcel/routing and
twenty-four architecture cases PASS. Required CI/legal integration and genuine
producer/receipt runtime remain separate, not full CUS-05.d/M3 acceptance.

#### Origin completed-Trip detail labels — 04/12/2026

The distinct follow-up in [Hoàng's request](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7388455742)
also needs a completed Trip's immutable labels for a currently authorized origin
Operations reader, not another actor's own-key receipt. Add separately typed
`OriginTransferAccess` and `originTransferLabels`, returning the same three-field
Label projection only. The current native OPS admission plus finite SITE_READ/
TRANSFER_READ at the exact original site and live issued committed movement/
Trip/Seal/exact-set proof are mandatory before/after, on the same physical
READ_COMMITTED resource. No current possession, Inventory authority, original
actor/key receipt, new fields/issuer/permission, barcode resolver/enumeration or
destination/Driver authority is implied. Existing Access and RecordedAccess
cannot be reinterpreted as this purpose or vice versa.

This is an unwired owner contribution within the approved physical DETAIL use;
the producer must expose a separate genuine origin-detail binding proof. The
currently published View.requireRecorded documents OWN operation evidence and
must not silently be adapted for general completed detail. No native runtime
activation or new authority is established here. Two additional component cases
exercise the separate purpose, exact disclosure/equality, no S1/current-held/own-
receipt substitution, actual physical/current origin proof and binding changes,
bounded duplicate/partial denial. All existing cases remain mandatory. Full
native issued-view integration/required CI/legal merge/postmerge remain required.

### Indexed retained-source composition — 04/12/2026

Owner Nam explicitly accepted `M3-OPS07B-SOURCE-QUERY-20261204` for both named
LOCAL/TEST5743 and `nam-m0-pricing-current/19443`. The fifth, unapplied prototype
is replaced by `dispatch.linehaul_occurrences_read(TEXT,TEXT,UUID,BIGINT,INTEGER)`;
only closed FEED/SHIPMENT/EVENT queries, private `(shipment_id,position)` index and
the existing metadata allowlist. No sixth EXECUTE/obsolete accessible overload,
recipient/Identity authority, private-table access or Production authority.
Target-specific activation, finite grants and cleanup remain separate conditions.
The existing PR111 contract is the exact producer source; this is not NER issuer,
key, transport or public-network activation.

`workflow.internal.CustomerLinehaulTracking` composes existing owning
`PilotHandling.self` / `businessSelf` with typed
`LinehaulOccurrences.forShipment(shipmentId,after,limit)`. These are internal Java
methods behind the private HTTP projection below. Current genuine Customer/Business admission and
owning Shipment read are mandatory before and after the same physical
READ_COMMITTED transaction. No global-feed scan, per-inbox in-memory source index,
private Dispatch SQL, synthetic identity context or additional DB object is used.

The private projection contains only persisted occurrence ID, HANDOVER_CONFIRMED,
business timestamp, approved site code and the exact authorized Parcel subset.
Trip/movement/Driver/receipt metadata, barcode, PII, prices and proofs are omitted.
Preserve source position/cause order despite legitimate clock skew; a partial
Parcel movement never invents whole-Shipment IN_TRANSIT/receiving/DELIVERED or a
financial transition. Malformed/foreign/duplicate/unavailable pages fail closed.
Source pagination is internal and bounded to50. Public lookup remains the existing
coarse Booking/Station projection; this private adapter does not broaden it.

The composition bean delegates to the genuine owning source and does not change
its existing default-off LOCAL/TEST activation policy. No worker, state mutation,
DB object/privilege or target activation is added. Qualified producer CI/merge,
genuine native workflow, receiving/delivery and full CUS-05.d acceptance remain
mandatory. Unit source/admission callbacks are fixtures, not genuine authority.

Private HTTP uses GET `/api/v1/customer/shipments/{shipmentId}/tracking` and
`/api/v1/merchant-organizations/{organizationId}/shipments/{shipmentId}/tracking`.
See the additive [existing tracking OpenAPI](../../contracts/openapi/public-tracking.yaml).
Current owning resource denial precedes source availability and cursor lookup;
same admitted physical transaction/current ownership or exact Merchant resource
read is rechecked before responding. HTTPS, same Origin if supplied, no body,
closed nonrepeated `afterEvent`/`limit` (default20, range1..50), plus optional exact
`schemaVersion`. Omitted/`PRIVATE_LINEHAUL_TRACKING_1` retains the original
handover-only source and response. Explicit `PRIVATE_LINEHAUL_TRACKING_2` selects
the separate retained lifecycle query/position space and matching response. Both
versions return Shipment ID, the approved private milestone fields
and nullable `nextEventId`; no global position, Trip/movement/Driver/receipt/PII,
barcode, financial or POD metadata. Invalid/foreign event cursor shares400;
missing resource404, invalid session401, unavailable source503. No-store,
no-referrer and nosniff apply; errors never include raw source/SQL context.

Personal/Business existing Shipment timeline tabs retain Booking/Station history,
all menus/routes, labels and actions. The additive transport panel uses current
Customer client/session generation and exact Shipment/Parcel response binding,
event-UUID pagination, causal display order, numbered Parcel subsets and explicit
loading/empty/error/retry/denied states. Reload or denial clears old private
transport milestones; stale async responses cannot cross a scope/unmount change.
Handover is described as a genuine recorded handover only. V2 additionally maps
genuine DEPARTED, ARRIVED and RECEIVING_CONFIRMED facts with their exact Parcel
subsets. Multiple typed causes can share one outbound movement; deduplication uses
source event and typed cause identity, not movement alone. Cause/Trip/movement
metadata stays internal. Arrival does not prove Receiving, and partial Receiving
does not change whole-Shipment state or imply Delivery. Browser fixtures are not
genuine E2E.

UI first requests V2. Only an initial503 TRACKING_SOURCE_UNAVAILABLE can trigger
a fresh authorized V1 request; successful V1 remains visibly handover-only with
the later lifecycle source unavailable. Permission denial or malformed response
never falls back. Subsequent pages stay in that response version; reload retries
V2 from zero. No numeric V1 position is interpreted as a V2 checkpoint. Under both
versions owner/current scope checks precede indexed event lookup and page read.

External pagination preparation uses `personalAfter` / `businessAfter` with the
last already-disclosed retained event UUID. The source position remains internal;
no new cursor key/issuer is created. Current owning Shipment read precedes the
single indexed event lookup. Unknown and foreign event references produce the same
invalid-cursor result; they never authorize another Shipment. Revalidate current
scope and the actual physical transaction after lookup and page projection.

### OPS-08 expected Trip labels — Owner approved 04/12/2026

Nam explicitly accepted `M3-OPS08-LOCAL-20261204` (PR111comment7402008502) for both
named LOCAL/TEST5743 and19443. Exact producer business/DDL/permissions/lifecycle-v2
remain in the existing linehaul proposal/contract, with the shared43scope45minute
cap, at most3genuine path sites, existing actors/current Networkwriter only and
mandatory cleanup. This approval adds no Finance/Delivery/POD/OPS09/Production
authority and does not activate a target or qualify runtime readiness.

Owning `StationParcelReads.ExpectedTransferAccess` and
`expectedTransferLabels(access,bindings)` supply at most100 exact booked labels
in input order. They require a genuinely issued Dispatch same-physical-
READ_COMMITTED current expected-Trip/assignment/lifecycle/Seal/exact-set/causal-
holder view, bound to current native destination SITE_READ/RECEIVING_READ or the
assigned Courier/both endpoint read grants. Only Parcel ID, Shipment ID and the
unchanged canonical barcode are returned. This is distinct from present Site
possession, committed origin detail and OWN original-key receipt; none is cast or
silently broadened to another purpose. No arbitrary resolve, foreign receipt,
PII/PDF, DB privilege/migration, issuer or runtime caller is added. Genuine
receiving and live issued proof remain required before consumer activation.

### OPS-08 whole booked-service eligibility

The concrete Hub-to-final-Station binding uses three independent facts: immutable
Orders booking, current Merchant whole-service publication, and current physical
Dispatch/Network leg. `OperationsCoverageReads.resolveBookedService` accepts the
original dataset/service/origin/final-area tuple from the owning Orders reader
under the current issued OPS physical transaction. Its minimal `PublishedService`
returns that tuple and the actual publication identity/version/half-open window,
without physical Site or link identities. It reuses the existing bounded queries,
database-time checks and before/after physical authority verification; legacy
providers fail closed. There is no new DB/IAM/HTTP authority or activation.

The same-area physical final leg retains its original whole customer route.
Existing initial drop-off and Public/Admin policies retain their meanings.
Dispatch/Network own the remaining native registry/Sorting/Manifest next-leg
predicates and commit-time proof; no current Hub or next Station is fabricated by
this read port. Component checks do not establish genuine multi-hop acceptance.
See the existing linehaul contract's current-leg binding for the source boundary.


## DES-AB-TRACKING-PRIVACY

Trace REQ-AB-TRACKING-PRIVACY. Public limited lookup; private detail/timeline; BE/application: Shipment status != tracking event != delivery attempt != custody event != financial event; current owners get permitted detail, public code alone redacts identities/full contact/address/COD. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Direct code/UUID enumeration, token misuse, delayed/reordered duplicate events and revoked scope tests; trace sources; no event retroactively fakes POD; current guard và failure/replay/recovery, no mock-only success.


### Public retained handover projection — bounded existing policy, 04/12/2026

The same anonymous POST/opaque APT reference, strict body/origin/quota and public
allowlist remain. `PublicShipmentTracking.lookup(reference,RetainedMilestones)`
resolves that independent reference inside Orders before any source call, supplies
only an internal physical resource/confirmed Shipment/exact Parcel set/acceptance
anchor to the trusted composition, and validates immutable base plus scope again
before returning. The internal callback is not a private API credential or an HTTP
metadata endpoint. Only `PublicLinehaulMilestones` queries the existing indexed
forShipment port; no private Ops SQL, new issuer/permission/DB privilege/schema or
lifecycle mutation. Source records are validated in causal position order; site,
UUID, Parcel identity/count, Trip/movement/actor/proof/money never enter public DTOs.

Existing PublicShippingReads stays primary read-only REPEATABLE_READ for foundation,
Coverage and Estimate. `publicTrackingReads` returns that exact original boundary
when the separately default-off `ARGOPOST_PUBLIC_LINEHAUL_TRACKING_ENABLED=false`.
Only enabled retained Tracking uses a dedicated enforced read-only READ_COMMITTED
transaction, matching the published source port's physical contract. This does not
downgrade any shared snapshot or change financial/booking invariants. Actual PG
DML denial and before/after owning scope/base checks remain mandatory. Activation
also requires accepted LOCAL/TEST SANDBOX/non-Production, existing Public/source
flags and genuine producer/CI/merge/target readiness; a flag alone is no authority.

V1 exact Booking/Station tuples remain unchanged. V2 adds only
HANDOVER_RECORDED with exactly Booking, Station acceptance and the latest causal
handover timestamp. This coarse fact says a handover was recorded, never that all
Parcels departed, arrived, were received or delivered. No internal identity or
location/quantity is disclosed even for partial source subsets. No-source-events
returns the validated V1 foundation; source outage/foreign/malformed/oversized
work fails503, not a fabricated empty or partial successful history. Request work
is bounded to20pages of50 indexed records; this is an HTTP-work budget, not a
persistent route/event/domain limit. The unchanged V2 public payload stays bounded
to three milestones. With the existing lifecycle-source flag explicitly enabled,
the same adapter uses the effective OPS-08 v2 indexed source/cause contract and
returns `PUBLIC_TRACKING_3`: `MOVEMENT_RECORDED` plus Booking/Station acceptance
and at most four activity summaries, the latest genuine HANDOVER_RECORDED,
DEPARTURE_RECORDED, ARRIVAL_RECORDED and RECEIVING_RECORDED fact per type. Summaries
follow persisted causal positions, not wall-clock sorting or sequence allocation.
Each genuine timestamp is preserved; clocks do not establish source causality.

This is deliberately a coarse activity summary, not Shipment-level IN_TRANSIT,
AT_HUB, fully received or DELIVERED. A partial Receiving yields a recorded activity
without disclosing Parcel identities/count or claiming the remaining set received.
Private authorized Tracking retains the full exact-subset journey. Typed source
causes, stable IDs, exact Shipment/Parcel subset and physical resource are validated;
multiple lifecycle facts can share a movement, so dedup uses typed cause identity.
No additional public field, lookup credential, recipient, permission, schema/ACL or
source activation is introduced. Unknown/malformed/foreign/unavailable v2 source
fails503 without silently publishing a V1/V2 partial success. Old V1/V2 lookups and
JSON alternatives remain closed and compatible. Public Web explicitly describes
activity/partial processing, supports reload/error/retry and reveals only type/time.
Delivery still requires a genuine accepted producer and separate mapping.

Source pagination contract is the producer's actual limit+1 lookahead: a full page
may be terminal with null nextPosition. Keep nullable cursor semantics, validate
only non-null continuations, and never infer has-more from count. Private timeline,
notice reconciliation and Public projection have regression coverage for terminal
full pages without weakening existing source/authority/assertion/timeout checks.

UI retains Public V1 behavior and adds a closed V2 decoder/headline/milestone plus
explicit no-transit/arrival/delivery inference, same loading/invalid/unavailable/
retry/privacy states and responsive layout. Browser/source fixtures are scoped
component evidence; genuine same-target public progression and complete M3/M4
acceptance remain mandatory.

## Delivery Assignment immutable labels — 06/12/2026

Owning response to [Triet's exact request](https://github.com/phamquoainam/logistics-capstone-project/pull/124#issuecomment-7452445139)
supports the separately accepted native Assignment READ scope in
[Spec014](../014-delivery-dispatch-and-route/design.md#owner-approved-localtest-assignment-increment-2026-12-06).
This is source preparation, not a new caller activation or extension of the
four-table source amendment into Assignment/Release/Delivery writes.

`StationParcelReads.deliveryAssignmentLabels(DeliveryAssignmentAccess, List<Binding>)`
uses a distinct current-assignment proof and the existing immutable three-field
`Label` DTO: parcel ID, Shipment ID and canonical barcode. Reuse the owning
confirmed-Booking identity query and existing SELECT authority. No new schema,
ACL, permission, endpoint, principal, PDF/PII/POD or custody/financial change.
Existing held/receipt/origin/expected-Trip APIs retain their own proof families.
Legacy providers default to unavailable; never fall back to another proof.

The native issuer must enforce Ops exact-Site Assignment READ, or current assigned
Courier READ plus SITE_READ, current environment/session/security version and
finite grants. It issues exact assignment identity/version/Site/Courier/full-load
membership on the original resource/thread/transaction; client IDs or a role label
cannot issue that proof. The Orders adapter checks a synchronized actual
READ_COMMITTED connection, exact resource/connection/thread, current proof and
every assigned binding before and after its immutable query. Reads may join the
existing writable workflow or its admitted read transaction; they perform no DML.
The issuer retains private currentness checks through commit without calling an
expired public callback. Reassign/revoke must invalidate old native proof.

Batches contain 0..100 distinct exact Parcel/Shipment pairs, preserve input order
and reject malformed, duplicate, foreign, missing or unconfirmed records as a
whole. Empty input still needs current native admission. A returned batch is NOT
the complete assignment attestation: the owning consumer must obtain the entire
canonical load first and batch without truncation. No S1/current-custody state is
inferred from immutable labels. This adapter does not create an Assignment View,
register a native caller or bypass the producer's remaining acceptance.

Six component cases cover privacy/order/purity, whole-batch denials, exact100 and
invalid bounds, physical transaction/thread/isolation, reassignment/revocation
and private issuer commit responsibility, plus legacy fallback denial. Native
Assignment source/caller, scoped PG consumer integration, required CI, legal merge
and applicable postmerge verification remain necessary; these fixtures never
establish genuine Assignment or Delivery/POD/M4 acceptance.


## Retained Delivery composition — 06/12/2026

[CUS-05.e owning source](../006-order-shipment-parcel-contract/design.md#courier-completion-sourcetest-increment--06122026)
initially fed the unregistered CustomerDeliveryTracking component; current registration is
documented in [Private Delivery HTTP](#private-delivery-http-and-customer-presentation--06122026). Existing
PilotHandling.self/businessSelf performs current exact Personal/Business resource
admission before any retained event/cursor lookup. The same original RC holder,
Connection/thread and exact authorized Parcel set are rechecked before return.
Only indexed per-Shipment pages are used, bounded to the existing maximum200
Parcels; no global scan, private Operational SQL or direct Terminal reader is used
as Customer authority. Source unavailable is not an empty successful timeline.

Private events disclose only actual event ID, DELIVERED type, server time and the
exact authorized Parcel ID. Assignment/Courier/release/attempt/POD/content/storage/
Finance fields and internal source positions are absent. Paging exposes only a
previous authorized event UUID; a foreign/unknown/other-source cursor fails closed.
The adapter does not write Tracking, notification, custody or financial facts.

Whole-Shipment completion requires one genuine retained success for EVERY exact
immutable Parcel. Missing events remain partial. Duplicate Parcel/event, foreign
binding, invalid cause/order or source/ownership change fails closed. Summary
anchor is the actual final event by committed source position, even under clock
skew, never a new aggregate event or maximum timestamp. The projection may be
reused by the approved notification recipient/dedup path once producer-ready;
no Notice is published by this component and no Public projection is activated.

Eight consumer fixtures PASS/0skip cover Personal/Business/privacy/currentness,
partial/all-Parcel completion, stable replay, event cursor, unavailable/foreign/
revoked sources, original RC transaction and101Parcel indexed pagination. Twelve
metadata reader fixtures and six unchanged Linehaul consumer tests also PASS;
these are scoped source fixtures, not genuine Delivery/Native/AV acceptance.
Required owning writer/PG/ACL, current released proof, current-head CI, genuine
same-target Browser/Mobile/API/PG, legal merge and postmerge remain mandatory.


## Private Delivery HTTP and Customer presentation — 06/12/2026

The existing Personal/Business `/shipments/{shipmentId}/tracking` GET accepts
explicit `schemaVersion=PRIVATE_DELIVERY_TRACKING_1`. Omitted/V1/V2 Linehaul
semantics and cursor spaces remain unchanged. This selection returns the existing
retained Delivery composition: exact `schemaVersion`, `shipmentId`, `events`,
`nextEventId`, `completion`; each event has only `id`, `type=DELIVERED`, `occurredAt`
and one authorized Parcel ID. Completion is false with null anchor/time, or true
with the actual final committed Parcel event/time after ALL immutable Parcels have
genuine success. It is not a new aggregate event, maximum wall clock, custody
transition or a POD/photo read capability. [Canonical OpenAPI](../../contracts/openapi/public-tracking.yaml)
defines both existing and additive closed projections.

`CustomerDeliveryTrackingConfiguration` registers read composition independently
of Linehaul. Owning `CompletedDeliveryOccurrences` retains its default-off policy;
absent source in legacy closed Customer contexts does not break startup or cause
DB access. Source absence/disabled/currentness failure remains503 AFTER current
owning Personal/Business admission. Foreign/missing resource is denied first;
cursor is an already disclosed event UUID in the selected source, not numeric
position or authority. Current source, original RC holder/connection/thread and
ownership are rechecked before return; no meaningful write action is provided.

Existing Personal and Business Tracking tabs preserve Station/Linehaul history
and add a separate Delivery region. It displays genuine retained Parcel success
and server-verified whole-set completion without re-sorting causal facts by time.
Pagination, reload, loading/empty/error/retry and revoked/foreign-data clearing
are explicit. No private POD/object/hash/Assignment/Courier/price is displayed or
stored locally. Existing menus, routes, labels and original Parcel identity remain.
Source unavailable is not a successful empty timeline or whole delivery.

Actual source verification: four new HTTP cases initially RED400 (old schema
rejection), old four PASS. Initial50PASS/one fixture restub ERROR retained; use
Mockito doThrow when replacing an already throwing stub, no product guard changed.
An additional real Spring legacy-context/no-DataSource startup case is mandatory.
Final focused52JavaPASS0skip, followed by55affectedJavaPASS0skip including the
corrected Terminal Booking fixture/mandatory0-NONE2 commit negative. All original
test identities retained; the6 additive cases yield1340H2/2007PG with17/5 allowed
skips unchanged. Twelve affected report guards PASS.16Web units and16real-browser presentation fixturesPASS (including four
new Personal/Business desktop1280/mobile390 cases), typecheck/lint/customer build
PASS. These are intercepted presentation/transport fixtures, not genuine POD UAT.

Preflight canonical V74 storage/HTTPS host case1PG PASS32.832s,1612unchanged inputs;
actual unauthenticated401 and recorded five-stage/credential/exact-owned-resource
absence auditPASS. New selected actual Personal/Business upstream→completion→fresh Customer
HTTPS reads on the SAME disposable records PASS2/2,0skip,546.875s total: Personal
264.987s (populatedV73→V74) and Business276.008s (freshV74). Actual verified Customer
login/current Business scope, two event-UUID pages/exact Parcel set, whole-set
summary even with limit1, stable reread, unknown cursor400, missing resource404,
unauthenticated401, live source deactivation503/reactivation200 and genuine fresh
CSRF/logout204 followed by revoked-token401 PASS. The closed host imports actual
production source/config/controller and reuses original Customer engines with an
owned certificate-only trust store; no trust-all/TLS or authentication substitute.
All1627 inputs including the actual built Customer bundle remained unchanged.
Selected five lifecycle stages, generated-credential audit and exact owned PG/
Ryuk/volume absence PASS. These remain two independent disposable component cases;
synthetic photo/inspection/attestation and isolated Business policy prerequisites
are not camera/actualAV/Merchant-approval/shared-UAT or fullM4 acceptance. Public Delivery projection,
Delivery Notice source integration, full original Native/camera/actual inspection,
operational retention, final current CI/legalmerge/postmerge/sharedM4 remain.
Both named windows CLOSED; no19443 migration/grant/flag/source refresh or existing
volume/data mutation. CUS-05.e remains IN_PROGRESS/SYNC_PENDING.


<a id="public-delivery-projection-20261206"></a>
## Public Delivery projection and presentation — 07/12/2026

The existing opaque-reference POST lookup adds optional PUBLIC_TRACKING_4.
V1/V2/V3 schemas, private Tracking schemas, independent reference, Origin/body/
rate/privacy/cache controls and all HTTP paths remain unchanged. Public Delivery
uses only progress, genuine type/time milestones and the existing simulation
marker. No Shipment/Parcel/event/site/Assignment/Courier/POD/object/Finance fields
are disclosed. The reference is never private authentication or read authority.

PublicDeliveryMilestones composes the existing retained Linehaul projection with
CompletedDeliveryOccurrences. Shared read-only DeliveryCompletionSummary also
serves the existing private projection without changing its owning admission or
cursor. It reads only indexed exact-Shipment pages, validates immutable exact
Parcel membership and committed causal order, and requires success for EVERY
Parcel before publishing one DELIVERY_CONFIRMED milestone/DELIVERED summary.
The timestamp is the actual final committed Parcel event, not the largest clock
value or a fabricated aggregate event. Missing/partial success preserves known
coarse activity; unavailable, foreign, duplicate or invalid source fails closed.
Original physical read-only READ_COMMITTED holder/connection/thread, source
policy and immutable Orders base/scope are checked before and after composition.
No persistence, source fact, custody or financial state is created by lookup.

The one existing PublicLinehaulTrackingConfiguration primary port owns this
optional composition. ARGOPOST_PUBLIC_DELIVERY_TRACKING_ENABLED defaults false;
explicit activation additionally requires existing public/Linehaul/lifecycle/
completed-source flags and accepted POD policy. Live source/policy loss yields
503, not an empty successful result. Existing foundation reads keep their
repeatable-read snapshot; only explicit retained reads use their accepted RC
contract. No named target configuration or physical command is enabled here.

Public UI presents verified whole-set Delivery and preserves older partial
activity wording, loading/error/no-result/retry, reload, responsiveness and
existing menus/routes. Strict client decoding rejects contradictory completion,
older-version Delivery injection and extra/private fields. Closed OpenAPI1.4
adds Public4 partial/full variants; every pre-existing schema remains identical.
No new lookup credential, endpoint, permission, ACL, table or migration.

Verification: the two new owning Public tests first RED against the old default
method; original nine PASS. Final focused77JavaPASS0skip includes private/old
Linehaul/HTTP/configuration/architecture regressions. Thirteen affected report
guards PASS; eight additive mandatory identities yield1348H2/2015PG, with zero
old identities removed and17/5 allowed skips unchanged. Typecheck/lint/customer
build PASS,30Web unitPASS and28desktop/mobile browser presentation fixturesPASS;
all463Web inputs unchanged. These intercepted fixtures do not prove real POD.

Extended existing S003 owned HTTPS host imports actual Public source/config/
controller and reuses current Customer admission to obtain the opaque reference.
Anonymous lookup does not use a Customer cookie/token. Storage-only preflight has
no configured Staff realm and correctly keeps its operational source unavailable;
genuine completed cohorts separately admit their existing TEST source. Initial
test-only missing Instant qualification and isolation/realm failures are retained;
guards/credentials/assertions were not weakened. Final storage/HTTPS preflight
1PGPASS30.827s,1630frozen inputs, selected five-stage/generated-secret/exact-owned
PG/Ryuk/volume-absence auditPASS.

Corrected selected same-record Personal/Business component proof PASS2/2,0skip,
545.139s total: Personal263.257s (populatedV73 toV74), Business275.422s (freshV74).
Actual current Customer login/authorized reference GET plus anonymous HTTPS
Public lookup returns PUBLIC_TRACKING_4/DELIVERED and exact four-key allowlist,
with only type/time milestones and the same final event time as private Tracking.
Stable reread, internal-UUID/unknown-reference404, missing source503/restored200,
current private paging/privacy/logout-revocation and original physical/commercial
invariants PASS. All1630 source/built-Web inputs stayed unchanged. Recorded five
lifecycle stages, generated-credential audit and exact owned PG/Ryuk/volume absence
PASS. Earlier selected2/2 BOOT failures540.275s are retained: closed host omitted
dispatch.network-write.enabled and identity.admin-dashboard.enabled required by
the existing retained Linehaul configuration. Only the genuine TEST cohort host
now supplies those canonical prerequisites; product/security/SQL/assertions and
timeouts remain unchanged. This is no new target or standing Network authority.

These remain separate owned disposable Personal/Business component cases.
Synthetic photo/inspection/attestation and isolated Business prerequisites are not
Native camera, actual AV, Merchant approval UAT or shared M4 acceptance. Delivery
Notice source/current recipient, operational retention, full Native integration,
current-head required CI, legal merge and postmerge/shared M4 remain. Named
windows remain CLOSED; no19443 migration/grant/flag/restart/volume/data action.
CUS-05.e/f remain IN_PROGRESS; Task Directory synchronization awaits normal merge.


Subsequent producer feedback: Triet132/540ada0c explicitly ACK_INTEGRATED the
three owning upload corrections and actuale935. Nam independently verifies e935
is its merge-base ancestor and the backend/migration tree has no delta; strict
Native receipt/detail parsers match the owning ABI. Producer reports74Mobile/
74Java scoped PASS; Nam did not rerun those suites or claim Native runtime.
Original intent recovery, mounted UI and four registered server routes remain
Triet-owned work. No further Nam decision is pending for the three seams.

The same review exposed an inherited CI fixture total assertion still expecting
1317H2/1996PG passes. e935 adds6 mandatory cases; this Public continuation adds8.
Exact local RED reproduces only the stale totals. Correct expected passes are
1331H2/2010PG, plus unchanged17/5 allowed skips =1348/2015 total identities.
Only those two literals and their explanatory comment are corrected. Final
14affected report tests PASS44.443s; catalog, cases, skip rules, assertions,
workflow and runtime bytes do not change. Genuine PG/UI/Java proof above remains
compatible; it is not rerun or relabeled as full required CI. A new exact-head
CI result, legal merge and postmerge/shared acceptance remain mandatory.
