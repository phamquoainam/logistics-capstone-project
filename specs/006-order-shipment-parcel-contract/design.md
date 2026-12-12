# Design 006 — order-shipment-parcel-contract

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## Construction

BE: Aggregate/state ownership, direct/WMS cancel cutoff/hold; workflow qua API.

FE: Trang Shipment trình bày state/errors, không UI riêng cho contract; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Orders giữ Shipment/Parcel/snapshot/tracking/attempt/POD. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-034

REQ-V3-BC-034: Giám sát Shipment và ngoại lệ. Backend application boundary: orders xử lý Order/Shipment/Parcel/snapshots; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Giám sát Shipment và ngoại lệ; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource Order/Shipment/Parcel/snapshots. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Giám sát Shipment và ngoại lệ; action «Giám sát Shipment và ngoại lệ» có success/deny/recovery states. Authorization: Không giả lập DELIVERED; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R04, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-034-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).


## DES-AB-SHIPPING-FACTS

Trace REQ-AB-SHIPPING-FACTS. Single-shipment form/detail facts; BE/application: Order != Shipment != Parcel; sender/recipient/address/schedule/goods category/name/quantity/parcel count/actual weight/dimensions/declared value/instructions/handling/restricted goods validation; multiple parcels only supported policy. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Invalid quantity/unit/measurement/unsupported handling/service fail safely; forbidden goods blocked; versioned snapshots survive profile/catalog edits; no direct status patch; current guard và failure/replay/recovery, no mock-only success.


## Destination Delivery Eligibility Policy V1

**ACCEPTED bounded business policy — Owner Nam, authenticated04/12/2026 reply.**
Reference `M3-OPS09A-LOCAL-20261204`, version `1`. This supplements the existing
canonical Orders contract; it does not accept the full Spec006 or activate M5.
Scope: Personal/Business Drop-off non-COD, approved LOCAL/TEST targets and genuine
records only. Core implementation remains environment-independent; deployment,
policy applicability and provisioning remain explicitly isolated/default-off.

### Ownership and decision

Orders owns current restriction, hold, cancellation and Return disposition.
Dispatch owns genuine final-destination Receiving, current physical holder,
canonical route/required legs and applicable Parcel discrepancies. The owning
Dispatcher/Courier workflows supply current assignment/terminal Delivery facts.
The read decision transfers no custody, assignment, release, money or Delivery.

ELIGIBLE requires every applicable source to verify: valid exact Shipment/Parcel,
immutable booked facts/non-COD service, actual Receiving at the correct Final
Station, current custody and completed required path, no active delivery-blocking
restriction/hold/effective or policy-blocking pending cancellation/Return,
no affected blocking discrepancy/incompatible terminal Delivery/conflicting
assignment, and current compatible policy/source versions. A genuine blocker
means INELIGIBLE; missing/incomplete/stale/incompatible source or policy means
UNKNOWN/POLICY_UNAVAILABLE, never an assignable pool row. Existing canonical
response/error enums are reused where present; these are read decisions, not a
new Shipment lifecycle.

Absence of a record, NULL, empty result, unsupported operation, historical
Tracking state, Seal, ARRIVE or a receipt's mere existence cannot prove CLEAR.
A complete authoritative source and applicable policy must establish absence.
N/A for dormant M5 features additionally requires an explicit versioned policy
and enforceable environment/service restrictions. This approval does not make
all Orders CLEAR because M5 is absent. Propagation is exact Parcel scope; no
whole-Shipment clear/hold is inferred from one Parcel. If propagation semantics
are unknown, the affected scope fails closed.

### Exact owning contract

[DeliveryRestrictionReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/DeliveryRestrictionReads.java)
and [cross-domain contract](../../contracts/orders-delivery-eligibility/README.md)
define `ORDERS_DELIVERY_RESTRICTIONS_1`. Complete Available contains exact binding,
source reference/positive revision, policy and four compatible dispositions;
incomplete/unavailable is a separate closed variant. No PII, raw Orders payload,
pricing/Finance facts or operational authority is returned. The live callback
uses the same issued current-held Operations proof, actual writable
READ_COMMITTED connection/thread and commit-time source/policy consistency.
Assignment/release must recheck; a copied snapshot never grants write authority.

The additive public `readAvailability(issuedAccess, projection)` supports a
genuine authorized physical page with zero bindings. It returns only owning
schema/current-policy readiness, never a fake Parcel, CLEAR disposition or
eligibility. It requires the same writable READ_COMMITTED resource/thread and
live issued native Operations/site authority. Its private source/policy check
survives public callback expiry through commit; the issuer retains private
authority/physical-currentness checks. A prepared zero-row SELECT verifies V69
column compatibility and existing effective SELECT without reading/initializing
rows. Disabled, unavailable or incompatible source/policy fails closed even on
an empty page. Nonempty rows still use exact-held `read`; historical missing
revisions remain UNKNOWN. No new policy/schema/ACL/permission/HTTP/writer is
introduced. See the owning contract for composition and lifetime requirements.

Existing immutable V20/V26 confirmed bookings and legacy Draft CANCEL or Merchant
preparation/internal-action states cannot supply current restriction completeness.
Discovery at contract-only2e8141f found no implemented authoritative source.
The subsequently approved V69 supplement below now supplies the owning provider
and initial fresh Booking writer; historical missing facts remain unavailable.

### Hoang read authority — accepted, separate from OPS08

Owner approved exact-site finite `DELIVERY_ELIGIBILITY_READ` and exactly one new
runtime EXECUTE `dispatch.destination_delivery_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)`.
Only the confirmed proposal's LOCAL/TEST targets/current target-specific limits
apply; no multiplication of actors/grants/leases. Closed LIST/DETAIL, current
native admission/scope, strict parameters, read-only semantics, existing NOLOGIN
owner/trusted search_path/qualified objects/REVOKE PUBLIC/effective ACL remain.
No new Dispatch table, role/login/membership/direct private-table DML/SELECT,
issuer/SYSTEM, assignment/write/release/custody/Finance/Delivery/POD/Production
is authorized. The current candidate targets are5743 and19443, subject to exact
proposal/readiness verification. This policy grants no new Orders storage ACL.

<a id="smallest-orders-persistence-delta--proposed-not-authorizedapplied"></a>
### Smallest Orders persistence delta — ACCEPTED bounded supplement

Owner Nam approved this exact supplement after reviewing commit2e8141f on04/12/2026. No named-target activation has occurred.

A genuine source needs explicit persisted completeness. Exactly one metadata-only
append-only table `orders.delivery_restriction_revision` with exact Parcel/Shipment
binding, positive revision, stable source reference, source kind/original Booking
operation key, policy reference/version, four dispositions and creation time.
No duplicate Shipment snapshot, PII, pricing, financial or operational payload.
Use exact FK/association, unique revision/source, NOT NULL/CHECK/immutable guards
and a bounded latest-per-Parcel index. Do not modify historical migrations.

Approved runtime delta is SELECT and INSERT on this new table only; no UPDATE,
DELETE/TRUNCATE/DDL/ownership/GRANT OPTION, old-table privileges, new SDEF, principal
or membership. Existing PostgreSQL transaction advisory read/write locks may be
reused only if their effective EXECUTE is already allowed: owning readers hold
an exact-Parcel shared transaction lock and every insert trigger takes the
matching exclusive lock, serializing current-source verification through commit.
No caller-selected lock key or unguarded alternate insertion path is exposed.
Verify existing global lock ordering/namespace, timeout/contention and actual
privileges before implementing; if unavailable, report the exact extra delta.
This supplements FK/version constraints; it never substitutes for authorization.

Initial revision is created only inside genuine fresh Personal/Business Booking
with its original receipt/immutable exact Parcel set and active applicable
policy; mandatory failure rolls back the whole Booking. Enforce same-transaction
fresh-source binding, idempotency and no later reader-side initialization.
Historical cohorts without an authoritative initial revision remain UNKNOWN;
no SQL/backfill/reader fabricates CLEAR. Fresh M4-06 cohorts can exercise the new
source after integration. No current M5 hold/cancel/Return write workflow is
activated; future owning writers must append authentic revisions under the same
protocol and their separately accepted authority, without rewriting this reader.

The bounded Owner amendment explicitly permits this new schema/INSERT authority;
no repeated approval is required. Actualdevelop9fc and all11openPR full file pages
were checked; existing111 coordination reserves NamV69 after frozenV68. Existing
runtime advisory shared/exclusive/hash/transaction-ID EXECUTEs were verified by
forced-readonly catalog inspection; no extra function privilege is granted.
Required evidence: fresh/upgrade, exact ACL/association/NULL/immutable checks,
genuine fresh Personal+Business baseline/replay/rollback, missing historical
source denial, blocked/unknown policy semantics, concurrent source invalidation,
scoped API/browser/PG/required CI/legal merge/postmerge. Blocking M5 fixtures
prove source/consumer behavior only, never completed M5 business workflows.

## Current delivery facts — bounded owning source increment (06/12/2026)

Authenticated Owner Nam accepted the bounded four-table read-source amendment
in the active execution session, following
[the exact proposal](https://github.com/phamquoainam/logistics-capstone-project/pull/124#issuecomment-7451662805)
and [owning coordination](https://github.com/phamquoainam/logistics-capstone-project/pull/124#issuecomment-7438297283).
This supplements the OPS09A read-only policy and V69 exception; it does not
activate Assignment, Release, DeliveryAttempt, DELIVERED, POD or Production.

Exactly `dispatch.delivery_assignment_source`,
`dispatch.delivery_assignment_revision`, `orders.terminal_delivery_source` and
`orders.terminal_delivery_revision` may hold metadata-only versioned evidence.
Existing runtime receives only necessary SELECT/INSERT on these new objects.
Immutable INVOKER guards, exact Shipment/Parcel FK binding, source/revision
uniqueness and existing ordered transaction locks remain mandatory. No
UPDATE/DELETE/TRUNCATE, SDEF, principal/role/member, old-table privilege, private
cross-domain SQL, PII/POD payload or duplicate lifecycle engine is authorized.

Triet owns Dispatch assignment source and `CURRENT_DELIVERY_FACTS_1`
composition. Nam owns Orders terminal source and original Booking integration.
Triet is the single coordinated migration integration owner, preserving the
existing V71 reservation; Nam does not create a competing migration. Exact DDL
and source-policy registry/lock protocol are published through that same
contract before JDBC wiring. No migration is applied to shared5743/19443 from
this source preparation. The closed19443 diagnostic is not renewed.

The additive Orders public contracts are
[`TerminalDeliveryFacts`](../../app/backend/src/main/java/com/elogistic/backend/orders/api/TerminalDeliveryFacts.java)
and its issued `BookingView`, composed by
[`FreshDeliveryBaselineWorkflow`](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/FreshDeliveryBaselineWorkflow.java).
The reader accepts the existing issued `StationParcelReads.Access` and exactly
0..50 ordered, distinct Parcel/Shipment bindings. Even empty input needs a
current source reference/revision with the separately verified owning policy; missing schema,
policy, source, record or completeness is UNAVAILABLE, never NONE. A verified
terminal predicate is not full Eligibility, a POD disclosure or a later write
capability. The callback View expires on return; each owner retains its private
source/policy checks through commit without calling an expired public proof.

Only a genuine new Personal/Business Drop-off non-COD original Booking receipt
transaction may establish explicit initial absence. The complete immutable
Parcel set and original operation must bind both owning initializations in the
same physical transaction with V69, Booking and receipt. Mandatory failure
rolls back all of them; replay never initializes historical sources. The Orders
initializer issues the short-lived original-receipt BookingView to the workflow hook;
Dispatch initializes its own objects through its public port. No reader or
caller-supplied UUID/boolean may establish authority or completeness.

Future authentic Assignment/Terminal writers require their separately accepted
authority and must append source revisions atomically with genuine owning
transitions, maintaining the same lock protocol. Existing historical cohorts
without these new sources remain UNAVAILABLE. New read-source contract tests
do not prove a genuine Assignment, Delivery/POD, producer-ready or M3/M4 PASS.
Required acceptance includes fresh/upgrade exact ACL, real fresh Personal and
Business Booking, exact multi-Parcel set, rollback/replay, history denial,
current source/policy/authorization/through-commit races, both-source empty
attestation, consumer verification, required CI, legal merge and applicable
post-merge verification.


## Courier completion source/test increment — 06/12/2026

The [authenticated three-table bounded approval](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7456650645)
supplies SOURCE/TEST LOCAL/TEST authority for `orders.delivery_pod_reservation`,
`orders.delivery_pod_evidence`, `orders.delivery_attempt`, necessary SELECT/INSERT,
and the forward terminal revision extension. It does not activate a named target,
new EXECUTE/role, grant window, Production, failed attempts or financial effects.
The earlier SDEF/owner bridge proposal is not selected. Existing Runtime-approved
Courier reader's closed RELEASED mode is the owning proof dependency; no private
Dispatch query or copied receipt establishes authority.

Actual additive owning interfaces are
[CourierDeliveryCompletions](../../app/backend/src/main/java/com/elogistic/backend/orders/api/CourierDeliveryCompletions.java)
and [CompletedDeliveryOccurrences](../../app/backend/src/main/java/com/elogistic/backend/orders/api/CompletedDeliveryOccurrences.java).
`withPending` joins the original native READ_COMMITTED transaction; acquire
Orders/terminal locks before `ReleasedDeliveryAssignments.withCurrent`, then use
only the original released proof in reserve/accept/complete callbacks. Public
views expire on return. A private expected-NEW completion guard survives through
commit; do not capture the old NONE reader across its own write. Real image I/O,
MIME/hash/ClamAV/private create-only storage is outside that transaction. An
opaque subject/reservation-bound short UploadPermit is not an escaped DB View;
acceptance always obtains fresh native admission and current released proof.
Plain InspectedPod/Content records, request UUIDs and claimed CLEAN are not proof.

The initial retained SELECT reader is implemented but deliberately not registered
as a bean: it requires compatible storage, the exact V71 source/policy catalog,
original physical RC connection/thread and source readiness, even for an empty
page. FEED/SHIPMENT pages are bounded to50; EVENT resolves one persisted event.
Each result joins exact reservation, accepted CLEAN evidence, attempt and terminal
revision2 DELIVERED with matching Parcel/Shipment/actor/environment/assignment,
object/content and server times. Broken provenance returns unavailable, not a
silently empty successful page. Seven-day file expiry does not erase retained
terminal facts. It writes no event, source row, checkpoint or recipient.

The column ABI consumed by this reader (not yet a migration) is:

- reservation: id/server_object_id/actor_id/environment/assignment_id/
  assignment_version/parcel_id/shipment_id/declared_mime/declared_bytes/declared_sha256;
- evidence: id/reservation_id/server_object_id/actor_id/environment/assignment_id/
  assignment_version/parcel_id/shipment_id/actual_mime/actual_bytes/actual_sha256/
  screening_status/screened_at/accepted_at/retain_until;
- attempt: id/event_id/source_position/source_schema/actor_id/assignment_id/
  assignment_version/release_movement_id/parcel_id/shipment_id/accepted_pod_id/
  result_version/outcome/occurred_at/environment;
- terminal revision forward extension: attempt_id/event_id/occurred_at, preserving
  original Parcel/Shipment/revision/source_reference/booking_operation_key.

The writer must add the approved immutable request/receipt/audit envelopes to
these same three tables, exact FKs/unique/INVOKER guards, no extra outbox/table.
`source_position` is allocated after an owning transaction lock retained through
commit, using persisted max+1 in the same attempt table; a sequence or server
clock alone cannot establish commit-safe order. No cursor-completeness claim is
made before concurrent PostgreSQL writer verification. Storage/migration owner
and version must be coordinated against actual develop/active V72/V73 work.
No migration is reserved/applied by this reader increment.

The compatible terminal decoder preserves V71-only NONE revision1 without any
new table/column probe. Historical missing rows stay UNAVAILABLE, with no reader
initialization/backfill. DELIVERED revision2 requires an exact retained attempt/
event binding. All-Parcel aggregation and the genuine last committed Parcel
event anchor remain mandatory before whole-Shipment Delivered/notice. Existing
Custody's last genuine COURIER observation and UNPAID facts stay unchanged.

Verification:12 H2 synthetic metadata/decoder fixtures plus unchanged affected
Station readers/architecture. H2 advisory syntax shims in two decoder fixtures
are explicitly not PostgreSQL locking/concurrency evidence. No genuine released
assignment, accepted photo/AV, completion writer, fresh/upgrade migration, exact
ACL, Native/HTTPS/named-target or full M4 acceptance is inferred. Required CI,
real PostgreSQL writer/proof integration, legal merge and postmerge remain.


The next source union normally consumes actual released issuer fb940e8. The four
Reassignment functional/test blobs are byte-identical to119/1ae even though fb940
has its own equivalent813cdf commit; the merge preserves BOTH ancestries. All
required parent case identities survive the union. No named-target state changes.
Receipt/discovery/object-capability and stable-pod corrections are specified in
[the native seam](../015-lastmile-attempt-pod/design.md#native-adapter-corrections-after-eae8-abi-feedback).
The selected writer remains approved SELECT/INSERT + INVOKER guards calling the
existing Courier reader RELEASED mode. No new EXECUTE/owner bridge is selected.


### Three-table storage and JDBC source continuation

Actual source now lives in [the bounded assembly](../../contracts/courier-delivery/orders-storage.sql)
and [JdbcCourierDeliveryCompletions](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcCourierDeliveryCompletions.java).
Assembly stays OUTSIDE Flyway in the coordinated V74 slot, after actual canonical
V73; do not apply components twice or to a named target. Exactly three tables,
SELECT/INSERT only, no SDEF/Runtime EXECUTE/role/member delta. Immutable inline
receipt/audit metadata binds original key and server operation ID. INVOKER guards
call the existing six-argument Courier RELEASED query, enforce actual exact
Courier/site/assignment/movement/current holder, genuine V69 completeness/CLEAR,
V71 baseline and current policy. Missing source fails closed. Ordered restriction/
terminal/assignment locks and private currentness survive callback expiry.

Reservation expiry is a bounded technical maximum5minutes; the caller receives
its actual server deadline. Original-operation replay retains the old row and
cannot restore a superseded reservation. One stable podId spans reservation and
accepted evidence. Actual inspection provenance is an opaque Platform result, not
metadata or client CLEAN. Private object I/O is outside business transactions.
A committed short upload permit can reauthorize through a separate SHORT native
SQL probe only outside a business callback; inside fresh acceptance it joins that
original resource. It never opens REQUIRES_NEW or publishes an escaped View.
Discovery metadata is not authority; the provider marks its transaction and
rejects using that same transaction to open a later pending writer.

COMPLETE appends the real attempt, explicit attestation and terminal revision2
atomically, retaining the original Booking operation/source and all immutable
NONE1 rules. The old terminal function OID/owner/ACL and exact original initial
branch are preserved. New sourcePosition is allocated by persisted max+1 after
the fixed owning lock and retained to COMMIT; source/receipt/audit rollback stays
atomic. Native/Private Currentness is checked with saved original native IDs by
the already-approved SQL issuer at commit, not an expired public callback or old
NONE snapshot. No custody, Tracking, financial or other domain fact is changed.

Scoped actual evidence: one isolated PostgreSQL18 case PASS17.219s/0skip for
storage on fresh and existingV73 schemas, old ACL/owners/memberships/defaultACL/
functionOID+initial branch preservation, exact new Runtime DML and denial of
unauthorized/default writes. Original harness class-init RED (missing explicit
execution ID) was corrected before any container/SQL; retained separately.
1072 source inputs unchanged through the successful run; all five selected suite
stages/owned PG+Ryuk+volume absence/registered-credential audit PASS. These are
NOT canonical V74 migration or positive completion/AV/Native acceptance.

The actual provider compiles. Final48 unit/contract/architecture cases PASS0skip,
including two new fail-closed admission cases. Provider remains UNREGISTERED.
Positive genuine released-cohort reserve/accept/complete/replay/currentness/races,
actual private filesystem/ClamAV, retention worker, real Mobile/HTTPS, required
CI/legal merge/postmerge and authorized same-target acceptance remain mandatory.
Do not label this partial source/DDL proof PRODUCER_READY or full M4 acceptance.


### Genuine released-cohort writer component verification — 2026-12-06

Normal source union1190d08f consumes Platform134/72560831 (application88d),
including original-permit opaque inspection, default-off dedicated namespace and
exact-object retention primitive. Actual union60Java/10suites PASS0skip. All old
required case IDs and17H2/5PG allowed skips remain; the three new mandatory PG
wrappers are additive. Exact totals are1315H2 identities (1298passed+17allowed)
and1982PG (1977passed+5allowed), Identity562; totals describe the catalog, not a
full CI run. Four affected report/source guards PASS; classifier51PASS/2existing
platform skips. Frozen historical migrations are retained.

First genuine Personal upstream run reached actual Browser Booking/Intake,
two-leg Receiving, owning Assignment and two-party Station Release. Its new
helper then called the retained reader outside an original active transaction;
the guard correctly rejected it BEFORE any POD write. This orchestration RED is
retained. The helper now invokes every retained read in a fresh original native
RC callback, preserving the existing reader guard and assertions.

Corrected Personal selectedPG case PASS1/1,0skip,273.524s: actual Orders JDBC
reservation, same-version abandoned supersession, immutable old-key replay,
changed-input conflict, exact original lookup and discovery transaction closure,
committed short permit, acceptance, explicit completionVersion1→2, immutable
receipt/event lookup, rollback, exact two-Parcel retained feed and unrelated
commercial/custody/initial-NONE digest preservation. All1591 execution inputs
unchanged. Existing selected lifecycle auditor PASS: five stages, exact owned
PostgreSQL/Ryuk/volume absence and generated credentials absent from the raw log.
Private qualified-safe.json under orders-writer-pg-a5358ea4 retains this scope.
Business selectedPG PASS1/1,0skip,273.803s on the same production implementation,
with added same-key concurrent completion: two original native transactions,
exactly one mutation and one replay with the identical operationId. All1591
inputs unchanged; selected five-stage/credential/owned-resource auditPASS.
Personal and Business are separate disposable component cohorts; not one shared
M4 E2E. Personal predates only the additional test race, all production/DDL
inputs are identical. Private orders-writer-pg-b6844e75/qualified-safe.json.

The inspection issuer in these JDBC tests is an EXPLICIT COMPONENT FIXTURE.
The tests establish owning persistence/currentness/transaction behavior after
genuine upstream workflows; they do NOT establish camera, actual AV/accepted
private photo, native HTTP, seven-day scheduled retention or same-target M4 UAT.
Platform separately supplied actual ClamAV/private I/O component evidence with
fixture capabilities; its newly reported crash-stage orphan gap is owned by
Hoang and still open. No duplicate filesystem remediation is introduced here.

V74 remains coordinated OUTSIDE Flyway until integration qualification; no
shared target/source deployment or lease activation. Default-off Orders bean,
actual due-object issuer/processor, Native adapter, final requiredCI, legalmerge,
postmerge and full Personal/Business acceptance remain mandatory. Keep CUS-05.e
IN_PROGRESS and M4 unfinished. Synchronization to develop is pending PR136.


### Default-off Orders completion port wiring — 2026-12-06

This continuation supersedes only the earlier UNREGISTERED writer/retained-port
statement. CourierDeliveryCompletionConfiguration now registers single
CourierDeliveryCompletions and CompletedDeliveryOccurrences public-port beans
under customer+identity. Both activations defaultFALSE and perform no DB/file/
scanner/provisioning operation on registration. Native HTTP and the private
Customer Tracking consumer remain separate unfinished integration.

New shipping.pilot.courier-delivery-completions-enabled controls new owning
mutations; shipping.pilot.delivery-completed-source-enabled independently controls
retained reads. Both require customer+identity+postgres, accepted LOCAL/TEST
captured environment, SANDBOX and existing M4-COURIER-POD-LOCAL-20261206/version1
policy configuration. Writes also require the existing accepted release/current-
facts/restriction policy activation. Stopped physical writes do not automatically
hide retained source history. Live deactivation/environment drift fails closed.
Reservation TTL is1second..5minutes, default5minutes, never a caller timestamp.
No new authority, route or target activation follows from bean registration.

Actual4new security/config cases +2admission +24architecture =30PASS/0skip,
including a real isolated Spring context with one bean per public port and zero
DataSource interactions by default. Existing Personal/Business JDBC production
and DDL blobs remain unchanged; the configuration proof is separate, not an
unchanged PG rerun. Four case IDs are additive; exact catalog1319H2/1986PG still
contains17/5allowed skips. FinalCI/native/private I/O/due issuer/canonicalV74/
legalmerge/postmerge/full acceptance remain required. Both named windows CLOSED.


### Platform crash-stage correction consumption — 2026-12-06

Nam normally consumes exact Hoang134/0a5a571490c9d43ddcb42a1f629d1c53f315348d.
Dedicated POD stages are now addressed by original persisted object UUID;
nonblocking file locks, exact-prefix recovery and bounded due-object purge cover
unpublished partial and hardlink handoff. The generic existing feature path and
public API/DB/role/provider boundary are preserved. The authoritative owning
crash/real-AV evidence remains Hoang's scope, not an independent Nam certification.

Actual consumer batch44Java/8suites PASS0skip: staging, retention, opaque
inspection, Platform+Orders default-off configuration and24architecture. Two
union source/report guards PASS, four Platform case IDs additive; exact catalog
now1323H2/1990PG includes unchanged17/5allowed skips. Orders provider/SQL and
Personal/Business behavioral evidence remain unchanged; no redundant PG rerun.
DB-issued due-object source/processor, native/actualPOD/requiredCI/legalmerge/
postmerge/fullM4 remain unfinished. No shared target/window/flag action.


### Authoritative POD expiry source and bounded processor — 2026-12-06

The existing accepted one-photo/7day policy now has an owning worker-only source:
CourierPodExpiryReads.due(Cursor,limit1..50) returns Page of opaque DueObject
(serverObjectId,content,notBefore,requireCurrent) and a stable internal next cursor.
This is not an HTTP/customer/native DTO, another lifecycle engine or a Courier
grant. JdbcCourierPodExpiryReads uses ONLY existing SELECT on the approved three
Orders metadata tables and current terminal-source policy. It creates no storage,
role/member/EXECUTE, writer, event, history update or filename-derived source.

Original unaccepted reservations become due at their immutable DB expiry; accepted
POD uses acceptedAt+7days even when its original reservation expired earlier.
Current database transaction time, not caller/app clock, bounds both indexed
query branches. Stable deadline/object ordering and original row rechecks bind
metadata-only RC discovery. Discovery closes before I/O. The issued capability
is current-policy/environment/original-row/thread-bound and expires within30sec
by both wall and monotonic time. Every purge phase rechecks a short closed
metadata transaction; an existing business transaction is rejected. The cleanup
policy outlives the original human lease, so this introduces no renewed Courier
or SYSTEM authority. Missing schema/policy is UNAVAILABLE even with zero results.

CourierPodRetention is a callable workflow bridge to the existing qualified
PrivateEvidenceRetention. It forwards only original DB-issued UUID/content/
deadline, never accepts a path or arbitrary object from a request. A failed batch
returns no advanced cursor; replay uses exact-object idempotency, and a fresh
processing pass restarts discovery. No scheduler, HTTP endpoint, target flag or
background activation is registered. The owning source bean and activation
shipping.pilot.courier-pod-retention-source-enabled defaultOFF under the existing
LOCAL/TEST/SANDBOX/PODpolicy gates. Actual worker scheduling/operational acceptance
remains unfinished. Domain metadata, receipts/events and seven-day history remain.

Actual focused verification:36Java/0skip for config/contracts/admission/processor/
architecture, plus3synthetic metadata SQL cases PASS after using actual stored DB
timestamp precision (not a clock-rounding assumption);2affected guardsPASS.
All11new case identities are additive; exact catalog1334H2/2001PG includes17/5
unchanged allowed skips. Synthetic accepted-deadline and policy/missing-schema
fixtures do not establish canonical migration, PG ACL or elapsed7day acceptance.

Genuine Personal upstream/Orders/expiry→actual private filesystem selectedPG case
PASS1/1,0skip,281.465s with1600inputs unchanged. Canonical selected lifecycle/
credential/owned PG+Ryuk+volume absence auditPASS. Two original2second abandoned
reservations were issued via the genuine owning Native writer after Booking/two
Receiving legs/Assignment/two-party Release. DB-issued bounded pages and original
capabilities drove actual exact-object deletion through the existing private
store; replay returned ALREADY_ABSENT. Accepted PNG objects still within7days and
an unrelated sibling remained; all metadata/terminal/custody/commercial/financial
digests were unchanged. Future app clock(+8days) could not make accepted objects
due before database time. Wrong thread, disabled source and business-TX use denied.

The PNG/private-I/O/inspection inputs in this PG case are explicit component
fixtures, not camera/actualAV/POD UAT. Business on identical production/DDL/expiry
inputs PASS1/1,0skip,281.172s;1601inputs unchanged (only added synthetic source
tests/catalog differ from Personal). Selected five-stage/credential/owned-resource
absence auditPASS. Both runs are separate disposable component cohorts; they are
not one sharedM4 E2E. CanonicalV74, final exact-head CI,
native camera/actual inspection/current scope, seven-day operational recovery,
legalmerge/postmerge and genuine sharedM4 acceptance remain. Both named windows
CLOSED; no existing volumes/cohorts or target19443 configuration changed.


## Canonical V74 storage integration — 06/12/2026

V74 composes the two accepted frozen components exactly once: the one-action
`DELIVERY_CONFIRM` native permission fragment and the three-table Orders storage
fragment. All70 previous migration files remain byte-identical. No new role,
membership, SECURITY DEFINER signature or runtime EXECUTE is introduced. Existing
runtime receives only the approved SELECT/INSERT on the three new metadata tables;
original terminal revision1 NONE, Booking source/history and currentness remain.
Canonical stream now has71 successful scripts throughV74; the Portable verifier
and latest-target test metadata require that exact count. Historical V72/V73
component checks retain their original targets and assertions instead of applying
accepted fragments twice on the new canonical stream.

Actual storage fresh/upgrade case PASS1/1,0skip,23.539s. It verifies canonical
V73→V74, freshV74, exact new table/ACL inventory, old ownership/function ACLs/
roles/memberships, original NONE branch, history/checksums/validate/no-op and
unchanged pre-existing data digests. The Personal case creates genuine Browser
Booking/Intake/V69/V71 onV73, upgrades those SAME populated records withV74 and
continues both physical legs/Receiving/Assignment/two-party Release→completion/
retained event/DB-issued expiry/private-file cleanup: PASS264.904s. Separate
Business freshV74 case PASS271.039s; four affected Finance/Workforce/Courier/IAM
cases also PASS. All1602 snapshotted inputs unchanged for that seven-case run;
selected five-stage/credential/exact-owned-PG+Ryuk+volume-absence audit PASS.

That seven-case run retains one RED: historical release branch preservation
compared CRLF from old SQL against LF in the composed V73 function. The two
normalized function suffixes are byte-identical; observation now normalizes ONLY
CRLF, preserving the exact original branch assertions and all migration bytes.
The corrected historical case now PASS1/1,0skip,19.003s. The19 affected
Identity migration/upgrade cases PASS96.840s and the3 foundation/Public-reference/
Notification migration cases PASS51.941s:23/23,0skip in the terminal Maven run.
All1602 inputs stayed unchanged; all three recorded suite lifecycles, generated
credential audit and exact owned PG/Ryuk/volume absence independently PASS.
The original RED remains preserved. This adds no new test identity or allowed
skip; the existing exact1334H2/2001PG catalog remains unchanged.

These are disposable component cohorts with synthetic PNG/attestation/inspection
inputs, not camera/actual-AV/HTTP/shared-target POD or seven-day elapsed UAT.
The optional actual-AV consumer fixture from Platform134/1111 is normally composed;
its existing independent provider evidence retains its own scope. No19443 window,
flag, grant, migration or business record was activated. Native/controller/camera,
Customer Delivery Tracking/Notice integration, operational retention scheduling,
final exact-head CI, legal merge, postmerge and sharedM4 acceptance remain. CUS-05.e
stays IN_PROGRESS/SYNC_PENDING; no parent or milestone DONE.


<a id="native-workflow-consumer-20261207"></a>
## Actual Native completion workflow consumer — 07/12/2026

Nam normally composes Triet PR132/b2f796648eb7214fd797cf88ef4aed734e399424
with the preserved Public/Customer source136/a5. This consumes the owning
CourierDeliveryCompletionCommands and four registered HTTP routes, not a copied
Orders/Platform engine or a new writer. Existing V74, all historical SQL/ACL and
Native ABI remain unchanged. Text/EOL/count/evidence merge conflicts retain both
parents. Every parent Java case identity remains in the union:1365H2/2032PG total,
with the original17/5allowed skips. Source remains default-off on named targets.

Independent consumer verification:94Java/14suites PASS0skip (17new
command/HTTP/registration plus77existing Public/private/Linehaul/architecture),
1620source inputs unchanged;14affected inventory/count tests PASS44.852s.
Registration proves one writer/command/controller and four route methods under
the original profiles, default-off/no external I/O. These admission/HTTP fixtures
are not a genuine Native camera or actual-target acceptance.

The existing Personal/Business released-cohort fixture now executes fresh
reserve, original-binding upload permit, opaque acceptance, reservation/completion
rollback, concurrent completion/replay and final detail through the ACTUAL
Workflow adapter and owning JDBC/ReleasedDeliveryAssignments provider. Internal
owning reserve replay retrieves metadata needed for unchanged storage/expiry
assertions; the Native reserve DTO never gains serverObjectId or file authority.
Provider-focused negative/escaped-view checks remain; no original assertion,
timeout, business prerequisite, grant/currentness predicate or scope is removed.
This reuses the existing genuine Browser Booking/Intake, two transport/receiving
legs, assignment and two-sided release instead of building another cohort engine.

Actual selected Personal (populatedV73 thenV74) and Business (freshV74) PASS2/2,
0skip,552.088s: Personal269.504s/Business276.293s. Existing genuine current
Customer and anonymous Public HTTPS readbacks still PASS on the same per-case
records. Exact Parcel/receipt/event, one-effect race/replay, rollback, original
NONE/history, custody/commercial/UNPAID and accepted-file/expiry invariants remain.
All1635source/built-Web inputs unchanged; selected five lifecycle stages,
generated-credential diagnostic audit and exact owned PG/Ryuk/volume absence PASS.
Default inspection/photo/attestation and native token-verifier inputs remain
explicit components; optional actual-AV provider evidence retains its separate
scope. This is genuine-upstream/actual-workflow/JDBC consumer verification, not
actual camera/Native HTTPS/device/elapsed-seven-day/shared-M4 acceptance.

Exact public136/a5 CI run47678643152 failed BEFORE Architecture/H2/PG18 Maven:
guardjob146177541856 ran269tests with one failure,2!=3 in
DestinationRestrictionInventoryTests.test_terminal_source_contract_catalog_is_mandatory_in_h2_and_postgres.
The mandatory0/NONE2 Booking-proof negative introduced by4b correctly makes
TerminalDeliveryBookingProofTests contain3 methods; only this secondary count
still said2. Exact local single-case RED reproduces it. Smallest correction
changes only that class-specific count2to3, retaining all3cases and missing/skip
denial, catalog, policy skips, SQL, workflow and product guards. It is not
HTTP429 or a PostgreSQL product regression. No remote rerun or old-head CI reuse.

The exact full CI guard command now PASS269/269,0skip,113.621s in an owned
read-only/network-none Linux Python3.12.16 container (cached image digest
5b5fe805d367f8f5a359ded6ab2652b7f9a206453ee6ee789c0045ba6ec15016).
All1704source inputs unchanged, logSHA256
ce21294a4e349562f217c106e72dadb6b50b102027b0ca369f6f3e7bc5a70164.
The exact owned container was removed and absence verified; no DB/socket/shared
volume access. The earlier Windows attempt was interrupted by Owner pause with
no terminal result; its partial log/fingerprint is retained, not called PASS or
product failure. Live-process absence was confirmed before replacement. This
qualifies the full guard command locally, not the new hosted required CI.

Native original-intent recovery/mounted UI/actual camera and Native HTTPS remain
Triet-owned output; Nam continues Delivery Notice current-source/whole-set/
recipient integration and operational retention. Current exact-head CI, normal
legal merge and compatible develop/postmerge/shared acceptance remain required.
CUS-05.e/f stay IN_PROGRESS; synchronization awaits normal merge. Both named
windows stay CLOSED, no19443 activation, actor/grant/schema/flag/volume/data action.

Native Mobile consumer follow-up: normal integration of132/25bdd5357f2143097378d44a41a982ef6ac6cadb
retains the byte-identical production Backend and canonical V74, then consumes
mounted camera/detail/actions, original-intent journal and explicit bounded
photo-replacement recovery. Independent current consumer98/98Mobile/12suites
PASS0skip14.350s, lint/typecheck PASS,117source inputs unchanged. Existing CI
15000ms per-case limit and full12suite relative discovery are preserved. Canonical
API client is built locally first; no root WIP/dependency tree is overwritten.
Mobile bytes match25bdd; qualified producer Hermes643 bundle evidence is retained,
not rerun unnecessarily. No camera hardware/Native HTTPS/AV/shared-UAT outcome
is inferred; the above qualified actual Workflow/PB2PG evidence remains compatible.


<a id="orders-trip-routing-read"></a>
### Immutable Orders Trip-routing read — Actual Reroute SOURCE/TEST

Owner's accepted bb5 Actual Reroute scope and Hoang's request
[7542789738](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7542789738)
require immutable booked routing while the actual causal holder may be a Courier.
Inventory `get(Access,Binding)` and its present-held checks stay unchanged. Do not
construct a no-op `requireHeld` or widen expected-transfer label admission.

`StationParcelRoutingReads.bookedForTrip(TripAccess,List<Binding>)` is additive;
legacy providers default to unavailable. The owning adapter returns eight immutable
booked fields, in exact input order or whole-read denial, at most100 distinct
Parcel/Shipment bindings per transport batch. This is not a product/200-Parcel
policy limit. The old ninth `handlingVersion` belongs to historical S1 intake;
it is intentionally absent from `BookedRouting`, which makes no current custody,
handling state, effective route or Customer-booked Final Station claim.

Dispatch must supply its genuine issued current OPS finite/exact-site
TRANSFER_REROUTE, Trip/assignment/Seal/exact-set and actual-causal-holder proof,
limited to the accepted states before ARRIVE/Receiving. Same original active
READ_COMMITTED physical resource/thread/connection and proof are checked before
and after Orders and public historical-tariff reads; Dispatch's private locks and
currentness guards must survive public callback expiry through commit. IDs,
client assertions and constructed callbacks are not authority. No new issuer or
runtime caller is created by this Orders API.

The adapter reuses confirmed Shipment/Parcel/snapshot SELECT and the existing
Pricing historical-service port, with strict exact quote/route parsing, missing
or foreign binding denial, one historical service lookup per distinct immutable
tariff version, bounded parameterized queries, source recheck and no writes.
The separate `shipping.pilot.linehaul-reroute-enabled` opt-in defaults false inside
the existing LOCAL/TEST matching-environment/SANDBOX/non-production fence; it
neither enables Inventory/Sorting nor removes their old gates. No migration,
private Dispatch access, ACL, HTTP, PII, financial payload or new permission.

Scoped evidence on the ba95-based Nam branch:12 H2 tests PASS0skip (five retained
Inventory regressions plus seven Trip-source/currentness/whole-read/rollback/gate
cases), three report guards PASS0skip. The catalog now requires all16 routing and
historical-service methods in H2/PG; its old9 count was reproduced RED and corrected
for exactly seven added methods, without weakening skip/missing denial. Proof
`c9be1bf3392320af24f15e65616b24cb585b8fccb714162c7a4786d99c3e3951`. These are explicit owning-port fixtures, not a genuine
Reroute issuer, authoritative Network decision, Mobile/shared-target acceptance,
current6CI, legal merge or Full DoD. Hoang supplies and verifies the owning issuer;
consumer integration and full source gates remain required. No19443/5743 apply,
policy/grant/window/lease, cap43 change or Production activation is granted.

Canonical Booking fixes destination AREA and origin drop-off, not a Final Station
UUID. Authenticated Owner accepted `OWNER-ACTUAL-REROUTE-PLANNED-FINAL-20261209`
in the existing [coordination decision](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7531370377): before the FIRST reroute,
authoritative Network must uniquely verify the Final Station via the original
continuation in the immutable booked area and freeze Carrier-planned Final plus
exact source versions in the approved route proof. Every alternate path retains
that same Final. Missing/ambiguous source fails closed; never call it Customer-booked
Station, rewrite Booking, or infer extra storage/ACL/activation authority. This
reader remains an immutable source only; Dispatch owns the genuine planned proof.

<a id="orders-trip-restriction-read"></a>
### Orders restrictions under current Reroute Trip proof

Hoang's [Trip caller request](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7542789738)
reuses accepted Actual Reroute SOURCE/TEST authority and existing authoritative
`ORDERS_DELIVERY_RESTRICTIONS_1` facts. Additive
`DeliveryRestrictionReads.readForTrip(StationParcelRoutingReads.TripAccess,Binding,projection)`
returns the same `View`/`Result`/source revision and dispositions. Legacy providers
fail unavailable. Old exact-held `read` and metadata-only `readAvailability` stay
unchanged; availability never supplies a Parcel snapshot or CLEAR.

A genuine Dispatch issuer binds current OPS TRANSFER_REROUTE, finite exact-Site
scope, Trip/assignment/Seal/full exact Parcel+Shipment set and actual causal holder
in accepted ASSIGNED/HANDOVER_CONFIRMED/IN_TRANSIT states before ARRIVE/Receiving.
The holder can be Station or Courier. Never fabricate `requireHeld`, reuse
historical intake handling, or trust client IDs/no-op callbacks. Both owning reads
join the actual writable READ_COMMITTED Connection/resource/thread. Recheck issued
proof and exact binding before/after source reads and projection. The issuer keeps
private Trip/authority/holder locks/checks through commit; Orders retains private
source/policy checks without reusing expired public TripAccess. Returned revisions
are immutable evidence, never subsequent mutation authority.

Reuse the existing exact-Parcel shared advisory transaction lock, stored parser,
source/policy semantics, query budget and private commit check. Batch consumers
acquire distinct Parcel locks in PostgreSQL UUID order, retain locks to completion
and evaluate the complete immutable Seal set. Missing/incomplete/incompatible or
inaccessible source stays unavailable, including historical missing revisions and
policy-incompatible N/A. No read-side initialization/CLEAR facts, schema, migration,
ACL, permission, HTTP, writer, policy or target activation is added. Existing
default-off LOCAL/TEST restriction configuration and genuine Reroute admission
remain mandatory. This read dependency does not implement or accept the actual
Trip issuer/SQL/Native Reroute workflow.
