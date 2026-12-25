# Design 015 — lastmile-attempt-pod

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## Construction

BE: Orders attempt/POD/result, dispatch authority, finance collection cùng workflow.

FE: Courier scan/POD/failure/retry; Recipient đưa evidence ngoài account; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Orders attempt/POD metadata; finance collection; storage chưa chọn. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-073

REQ-V3-BC-073: Ghi DELIVERED kèm POD. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi DELIVERED kèm POD; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi DELIVERED kèm POD; action «Ghi DELIVERED kèm POD» có success/deny/recovery states. Authorization: Bằng chứng hợp lệ; chống trùng; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-073-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-074

REQ-V3-BC-074: Ghi DELIVERY_FAILED kèm lý do/attempt. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi DELIVERY_FAILED kèm lý do/attempt; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi DELIVERY_FAILED kèm lý do/attempt; action «Ghi DELIVERY_FAILED kèm lý do/attempt» có success/deny/recovery states. Authorization: Không xóa thất bại; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-074-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-081

REQ-V3-BC-081: Nhận hoặc từ chối kiện; xác nhận POD/OTP khi có. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Nhận hoặc từ chối kiện; xác nhận POD/OTP khi có; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Verified Recipient channel — Nhận hoặc từ chối kiện; xác nhận POD/OTP khi có; action «Nhận hoặc từ chối kiện; xác nhận POD/OTP khi có» có success/deny/recovery states. Authorization: Courier ghi nhận; không cấp role IAM; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R10, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-081-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-084

REQ-V3-BC-084: Thông tin giao lại/chỉ dẫn qua Merchant hoặc Courier. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Thông tin giao lại/chỉ dẫn qua Merchant hoặc Courier; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Verified Recipient channel — Thông tin giao lại/chỉ dẫn qua Merchant hoặc Courier; action «Thông tin giao lại/chỉ dẫn qua Merchant hoặc Courier» có success/deny/recovery states. Authorization: Nhân sự được quyền xử lý theo state; Recipient không thao tác backend; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R10, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-084-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-227

REQ-V3-BC-227: Ghi nhận bằng chứng và tăng số lần giao thất bại. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi nhận bằng chứng và tăng số lần giao thất bại; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi nhận bằng chứng và tăng số lần giao thất bại; action «Ghi nhận bằng chứng và tăng số lần giao thất bại» có success/deny/recovery states. Authorization: Lý do, timestamp, evidence, attempt ID độc lập; không xóa history; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-227-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-299

REQ-V3-BC-299: Đối chiếu delivery attempts và bằng chứng POD. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đối chiếu delivery attempts và bằng chứng POD; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đối chiếu delivery attempts và bằng chứng POD; action «Đối chiếu delivery attempts và bằng chứng POD» có success/deny/recovery states. Authorization: Chứng cứ nguồn gốc; xử lý tranh chấp; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R15, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-299-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-355

REQ-V3-BC-355: Không được giả POD/DELIVERED. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Không được giả POD/DELIVERED; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Không được giả POD/DELIVERED; action «Không được giả POD/DELIVERED» có success/deny/recovery states. Authorization: Không bypass chứng cứ dù là Super Admin; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R31, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-355-SUCCESS/DENY/RECOVERY và no PII leak. Không tạo positive endpoint/role grant cho prohibition.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).


## DES-AB-RECIPIENT

Trace REQ-AB-RECIPIENT. Verified scoped delivery response/Courier/CS; BE/application: Notify/limited tracking, POD/OTP when policy, requested reschedule/instructions/alternate receiver/refusal/address change request; no forced IAM; authorized workflow owns final change. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Token cannot cancel/alter COD/final shipment facts or grant Merchant authority; expired/replayed verification denied; approved request produces separate attempt/event with evidence; current guard và failure/replay/recovery, no mock-only success.


## POD non-COD LOCAL/TEST evidence policy, approved 2026-12-06

Triết explicitly approved this bounded DEC-15/16 proposal in the active session.
The Courier completes delivery on its current exact assignment only after the
genuine release prerequisite has been verified. One JPEG or PNG photo is required,
with a maximum size of 5 MiB and a CLEAN ClamAV result. The Courier explicitly
confirms delivery. The server records the authoritative timestamp.

Reuse the existing `platform.api.PrivateEvidenceStore` and
`platform.api.PrivateEvidenceScreening` with private filesystem storage. POD
bytes use a separate server-owned reservation/resource namespace and remain
private. Retain the photo for seven days under this LOCAL/TEST policy. Access,
upload/read, digest, quota, screening and cleanup must remain resource-scoped.
Client paths, public storage URLs or a claimed CLEAN status cannot confer proof.

This decision supplies the bounded evidence/storage policy for non-COD delivery.
It does not activate a target, create an IAM action/grant, expand old-table ACL,
write an assignment/release/DeliveryAttempt or create a terminal event. The exact
owning write/schema contracts remain to be coordinated with Nam and Hoàng.
DEC-16 retry/failed-delivery/return cutoffs retain their existing unresolved scope.
Production, COD and external recipient channels remain outside this decision.
Genuine native evidence and source/consumer runtime acceptance remain necessary.

## Non-COD Delivery/POD source/test delta, approved 2026-12-06

Triet explicitly approved: "Duy?t delta Delivery/POD SOURCE/TEST LOCAL/TEST".
This supplements the accepted one-photo evidence policy above. Exact authority:
three append-only Orders tables `delivery_pod_reservation`,
`delivery_pod_evidence`, `delivery_attempt`, bounded Runtime SELECT/INSERT on
those new tables; a forward extension of terminal revision for genuine
attempt/event/server timestamp/DELIVERED; and one exact-Site COURIER permission
`DELIVERY_CONFIRM`, retaining SITE_READ, DELIVERY_ASSIGNMENT_READ and the current
actually released assignment. Mandatory audit/receipt/replay/currentness,
concurrency and accepted CLEAN POD remain required. No new Runtime EXECUTE,
role/login, target grant or target/window activation is authorized.

Nam owns Orders Attempt/POD/terminal/event implementation. Hoang owns native IAM,
private current release/custody proof and Platform adapter integration. Triet
owns workflow and genuine native evidence/action/consumer. Reuse existing
engines/public ports. The concrete starting ABI and implementation handoff are
[PR132 comment7456650645](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7456650645)
and [bounded contract](../../contracts/courier-delivery/README.md). Ordinary
technical refinements within this exact scope do not require another approval.
An actual additional ACL/EXECUTE/business-policy delta must be named rather than
silently added, while independent approved work continues.

This is effective SOURCE/TEST LOCAL/TEST authority, not a delivered event or
acceptance. Genuine released proof must be issued on the original native
resource/connection/thread and retained privately through commit. Orders must
append terminal plus Attempt/event/audit/receipt atomically and retain expected
NEW terminal state, rather than a pre-write NONE guard that self-invalidates.
Fresh Booking explicit NONE is preserved; missing source/NULL stays UNAVAILABLE.
Only genuine complete Parcel outcomes may support a whole-Shipment conclusion.
Public tracking/notification do not receive private photo paths, bytes or keys.
COD, failed delivery/return/recipient verification and Production remain outside
this bounded delta. Source authority is no longer the CUR04 blocker; actual
owning writer/proof/IAM and compatible runtime integration are still required.

## Bounded non-COD native completion ABI — 06/12/2026

[PR132 approved three-table SOURCE/TEST scope](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7456650645)
and [Orders owning implementation/limitations](../006-order-shipment-parcel-contract/design.md#courier-completion-sourcetest-increment--06122026)
now resolve this subset of the design candidate. Full Spec015 and failed/Recipient/
Finance scopes remain separate. The HTTP adapter uses `CourierDeliveryCompletions`
for the original responses and `CourierDeliveryCompletionCommands.Destination`
for the [CUR-04 address view](../../contracts/courier-delivery/README.md#cur-04-delivery-address-on-detail-reads)
approved on 15/12/2026 for LOCAL/TEST only.

Base route agreed with the native consumer:
`/api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}`.

| Operation | Request shape | Actual allowlisted response type |
|---|---|---|
| GET `/delivery` | exact shipmentId and assignmentVersion query values | NativeDetail: assignmentId, assignmentVersion, parcelId, shipmentId, completionVersion, state, acceptedPodId (nullable), deliveredAt (nullable) |
| GET `/delivery` with destination view | same two query values plus exactly one `view=destination` | `detail` (NativeDetail) and `deliveryAddress` (addressLine, locality, administrativeArea, or the entire object set to null after verified DELIVERED) |
| POST `/pod-reservations` | shipmentId, assignmentVersion, mime, bytes, sha256 | NativeReservation: podId, expiresAt, receipt |
| PUT `/pod/{podId}` | actual JPEG/PNG bytes; binding from original reservation and current native context | NativeAcceptedPod: podId, completionVersion, acceptedAt, receipt; returned only after genuine server CLEAN/metadata commit |
| POST `/delivered` | shipmentId, assignmentVersion, podId, delivered:true | NativeCompletion: detail (NativeDetail), receipt |

Receipt exact fields: operationId, targetId, committedVersion, replayed, recordedAt
(server Instant). Never serialize internal Reservation/serverObjectId, UploadPermit,
released proof, storage path/URL, hash/AV payload, source event or raw audit.
CompletionVersion1 (NONE, possibly an acceptedPodId) becomes2 only on genuine
successful completion; reservation/accepted photo alone is not DELIVERED.
AssignmentVersion is a different current owning version. No client actor, site,
time, CLEAN, attempt/event identity or source position is accepted.

Native HTTPS/Bearer/no-store and strict fields/duplicate/trailing/size rejection
follow the existing Courier adapter. Writes require the canonical plain numeric
If-Match of completionVersion and original UUID idempotency key; changed binding
conflicts, exact replay rechecks current authority before any receipt disclosure.
Lost upload/command response retains its original binding/key, no offline Delivered
queue. Native consumer must not infer success from local capture/upload attempt.
Finite owning error codes are in CourierDeliveryCompletions.Code; the workflow
maps them under the existing native error contract and never exposes exceptions.

`Pending.reservePod/uploadPermit/acceptCleanPod/complete` run inside `withPending`
to enforce Orders-before-Dispatch lock order. Platform inspection uses the issued
short permit for bounded outside-TX I/O; final acceptance reauthorizes in a fresh
callback. The required native permissions are SITE_READ + DELIVERY_ASSIGNMENT_READ
+ DELIVERY_CONFIRM, exact-site/finite/current own Courier and actual released
assignment. DELIVERY_LOAD_CONFIRM is not an implicit prerequisite. Hoang supplies
the original current released issuer; Triet supplies workflow/native mapping.
No new Runtime EXECUTE or named-target activation accompanies this ABI.


### Native adapter corrections after eae8 ABI feedback

Receipt.operationId is a distinct SERVER-generated persisted UUID, not the original
Idempotency-Key. It remains identical on replay (including recordedAt/target/version).
RESERVE and ACCEPT target the same podId with committedVersion1; COMPLETE targets
the exact Parcel with committedVersion2. Receipt.requireBinding enforces this
bounded command binding. The immutable original key/canonical payload stays in
its owning row; request/receipt keys are not interchangeable with Release receipts.

One podId is retained across reservation, accepted evidence and attempt:
evidence.id = evidence.reservation_id = reservation.id. Native PUT and delivered
therefore use the original reserved podId, never a client-selected evidence UUID.
The retained reader now rejects provenance with different evidence/reservation IDs.

PUT's path/raw bytes need no invented query parameter: reservationBinding(access,
assignmentId,parcelId,podId) resolves only the exact original authenticated actor,
environment and persisted path binding. It returns internal Reference/Binding/podId/
originalCompletionVersion, not photo/content or authority. Its short original-native
RC transaction CLOSES before the fresh withPending/released transaction. The latter
rechecks current grants, exact reference, current original reservation and precondition
before any I/O or acceptance. No Native DTO exposes discovery metadata as authority.

UploadPermit.serverObjectId is a guarded INTERNAL server capability; its implementation
checks the original short lease before returning it. It never enters Native DTOs.
InspectionMetadata is observation only. InspectedPod is now an opaque Platform-issued
interface whose requireOriginal(originalPermit) proves the actual server inspection
against the original permit identity. Orders must additionally match object/content/
server time and fresh native/released proof; constructed metadata or client CLEAN
cannot substitute. Existing private create-only store and actual screening are reused.

An abandoned unaccepted reservation may be superseded by a NEW original operation
key at completionVersion1 under the same serialized Parcel lock. Persist an ordered
reservation revision; never UPDATE/DELETE the older row. Original-key replay returns
its ORIGINAL receipt/pod/expiry and never makes it current again. Upload/accept require
the latest exact live reservation, so an old permit cannot activate a superseded photo.
An already accepted POD or DELIVERED outcome cannot be silently replaced. This handles
retaking a lost local photo without replaying a key with changed bytes. No writer or
runtime PASS is implied until these guards and genuine I/O are implemented/tested.

### BC-077 single-Parcel designation ingress — SOURCE/TEST

The approved automatic Station designation is exposed as an explicit Native
request under the existing default-off failure/handback flags. POST
`/api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}/handback-request`
and `/receipt` accept exactly `siteId` and `shipmentId`, an original
`Idempotency-Key` and assignment `If-Match`. Native HTTPS admission, current
SITE_READ, DELIVERY_ASSIGNMENT_READ, DELIVERY_FAILURE_CONFIRM and
DELIVERY_HANDBACK_CONFIRM remain required at the exact Station. IDs are locators;
the server resolves current possession, non-COD Booking, immutable Release,
committed failure, history and current receiving capability. No client history,
attempt count, destination or actor is accepted.

Reuse the owning Orders request and Network/Dispatch proofs. Only an actual
HAND_BACK_REQUEST_ONLY disposition may create the designation; eligible reattempt,
missing source, conflicting state or stale authority cannot authorize it.
Single-Parcel requests return the existing Courier Handback selection DTO only,
with no-store. Receipt204 is unresolved and never triggers a write. Original-key
recovery on this route still requires the same held-parcel scope; after receiving,
use the existing physical Handback receipt route rather than reopening a request.

Native keeps the original in current-session memory, switches refreshed/repeated
callbacks to receipt lookup, rejects stale results and never confirms physical
handover automatically. A committed request remains discoverable through the
existing pending queue after restart. This change adds neither device persistence,
DB/IAM authority nor persistent-target activation, and does not transfer custody,
approve Return or emit a successful-delivery/financial event.

### TEST successor Release/POD compatibility

Owner-approved `M52-REATTEMPT-POD-COMPATIBILITY-1` uses the explicit V100 TEST
migration location after V99. It changes only the bodies of the existing closed
`dispatch.delivery_release_courier_read` and INVOKER
`orders.guard_courier_delivery_metadata`, preserving signatures, owners, ACLs and
historical migrations. A committed V94 one-Parcel successor resolves its original
two-party Release and current same-Courier custody under current exact-site
Delivery permissions. It creates no second Release or custody movement.

Successful POD writes retain the owning Orders failure-history predicate and
Dispatch's live recorded-successor issuer. The DB repeats persisted history
checks before insert and at deferred commit, independently of feature flags.
The failed original Assignment cannot acquire a successful POD. An eligible first
failure needs its committed approval/link and a server time strictly before24h;
Handback, a second failure, stale or conflicting bindings fail closed. Existing
COD and historical first-delivery guards remain intact. Receipt replay remains
an original-key read under current authority, never a new attempt or movement.

This is conditional LOCAL/TEST compatibility, with no new table, function,
permission, grant, role or runtime EXECUTE. It does not authorize physical Return
or a RETURNED writer. Activation and genuine Native acceptance remain separate
from migration/source tests.


### Final recipient Return screen — isolated SOURCE/TEST

Reuse the existing Customer Return request history for the physical receipt panel.
Read only the same action and Shipment through the closed current endpoint; Orders
resolves original Station/version/exact Parcels before current recipient mandate
and session validation. No UUID entry, role-derived recipient or UI eligibility
fallback. A server-authorized recipient explicitly acknowledges actual receipt;
independent Station confirmation produces the final handover receipt/RETURNED.
Unknown results retain the original command in current-session memory and offer
receipt lookup only. Reload uses the authoritative current read, never automatic
resubmission. Existing request acceptance is not a physical return receipt.

Keep the panel default OFF on loopback HTTPS until the isolated positive workflow
and exact activation authority are qualified. No new endpoint, disclosure,
permission, DB ACL or persistent target activation is implied by UI fixtures.
