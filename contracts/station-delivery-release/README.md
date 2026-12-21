# OPS-09.b actual Station release — accepted source/test LOCAL/TEST

Owner Hoang explicitly approved this exact bounded delta in chat on 2026-12-06: “Chốt source/test LOCAL/TEST đúng delta”. Approval is source/test only; shared-target deployment, grants and windows remain excluded. Migration ordering is coordinated in the existing PR124/131 comments, not inferred from this contract.
Base: M3 PR119/82d7b9c9 + actual single-provider assignment/Dispatcher PR131/19499bd0, keeping V71 and V72 separately coordinated.

## Existing facts retained

Hoang owns actual release/custody; Triet owns Dispatcher/Native UI and Delivery assignment.
The existing DeliveryAssignments detail/courierDetail issues the whole immutable assignment ID/version/Site/Courier/Parcel+Shipment set. Orders owns immutable labels and restriction/terminal facts. Candidate discovery is not release authority.
Existing pilot_custody, custody_movement/items and station_command_receipt/audit stay the only custody/history/receipt stores. No fake Trip, Seal, second holder table or mutable copied assignment.

## Accepted authorization increment

Policy reference M4-STATION-DELIVERY-RELEASE-LOCAL-20261206/version1. Two finite exact-Site action codes: DELIVERY_RELEASE for native OPERATIONS; DELIVERY_LOAD_CONFIRM for native COURIER. Both still require SITE_READ and DELIVERY_ASSIGNMENT_READ at that Station. Courier must be the current assigned Courier; Ops and Courier are distinct current native actors, original purpose/session/credential version/environment. No role label implies a grant.
Source/test LOCAL/TEST only, default OFF, current accepted assignment/source policies and current approved environment required. No principal/role/login/membership or shared-target grant, migration application, flag/window activation, Production, Finance, attempt/POD mutation.

## Accepted storage increment

Two new private append-only Dispatch tables: delivery_release_scan and delivery_release_confirmation. Each carries genuine assignment ID/version, Site/environment, exact actor/session/security version, command key/receipt/audit provenance. Scans bind Parcel+Shipment/current custody version and canonical original barcode. Confirmation binds the complete current assignment set, exact own scan IDs and actual side; Courier gives its explicit load-confirmed attestation. No partial release.

Extend existing custody_movement with four nullable typed-cause columns: delivery_assignment_id, delivery_assignment_version, release_ops_confirmation_id, release_courier_confirmation_id. Add movement_kind STATION_DELIVERY_RELEASE. Only this cause may have NULL trip_id/trip_version/linehaul assignment_id/linehaul confirmation IDs; all existing linehaul rows/causes keep their original NOT-NULL-equivalent checks/FKs and semantics. New cause references current genuine delivery assignment and the two release confirmations, one complete movement per assignment version, same Site/Courier. Reuse custody_movement_item and its previous+1 version/unique-current-holder keys. No new pilot_custody columns.

Forward-only extension of existing typed-cause/current-holder/deferred completion guards and receipt operation-to-permission checks. Preserve the old OUTBOUND_HANDOVER and DESTINATION_RECEIVING branches byte-for-byte semantically and every applied migration checksum/old ACL. Runtime gets no direct access to the two new private tables or existing custody private DML. No existing private-table grant or cross-domain private read added.

## Exact four proposed Runtime EXECUTEs

All SECURITY DEFINER under the existing Dispatch NOLOGIN owner, fixed pg_catalog search_path, PUBLIC denied. Reuse existing private Identity native Ops/Courier session-bound helpers and driver truth; no new Identity bridge or grant.

- dispatch.delivery_release_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)
- dispatch.delivery_release_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB)
- dispatch.delivery_release_ops_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,JSONB)
- dispatch.delivery_release_courier_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,JSONB)

Read modes are closed DETAIL/COMMAND/REPLAY, with required assignment reference for DETAIL and exact original-key/input recovery. Command operations are closed SCAN/CONFIRM. Native IDs come exclusively from admission. Closed fields, typed bounded body, canonical hash and exact idempotency key; no generic arbitrary action/SQL/session setter.
Only Ops CONFIRM may finalize after its current exact scans plus an already committed current assigned-Courier confirmation and all revalidation. Courier confirmation alone never moves custody. On finalization write the movement/items, update existing holder, persist one original receipt/audit atomically. Confirm response/reload exposes actual movement ID and whole released set, not an inferred delivery status.

## Java/HTTP and source/currentness

Dispatch StationDeliveryRelease is the public write/read port. Workflow coordinates existing public Orders routing/restriction/terminal/immutable-label and DeliveryAssignments capabilities. Discover the assignment reference first, then revalidate the whole unchanged reference under original native transaction: Identity -> registry/physical/Orders -> terminal -> assignment Site/ID/per-Parcel locks. No physical/terminal locks acquired inside an already issued assignment read callback.

Introduce a write-owned pending physical capability retaining the expected new state after its own release. Do not retain the old DestinationDeliveryFacts current-held view through an intentional custody transition or weaken that read contract. All source/session/grants, connection/holder/thread and assignment expected version stay current through private commit; unavailable source stays unavailable and delivered/conflicting assignment denies all writes.

Proposed closed HTTP: GET/POST scans/POST confirm on /api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}/release and equivalent own-current /api/v1/courier/delivery-assignments/{assignmentId}/release. Command endpoints require original Idempotency-Key and current assignment version. Hoang supplies genuine Ops panel; Triet consumes public wire in Native camera/manual confirmation. Nothing starts Delivery or emits POD from assignment/release alone.

## Required verification before runtime readiness

Fresh Personal+Business same-target loads; 1-of-N/extra/wrong/duplicate scans; same-party/incomplete confirmations; expired/revoked/disabled/foreign-Site/native purpose; stale/reassigned/revoked assignment and custody changes; unavailable/terminal source; resource/connection/thread substitution and callback expiry; real expiry through commit; original retry/response-loss recovery and changed-key payload; concurrent finalization/assignment mutation; audit failure rollback; fresh+upgrade old ACL/checksums/causes preserved; exactly four new runtime EXECUTEs and zero new private Runtime DML. Genuine Web/Native/HTTPS/PG release and receipt reload, required exact-HEAD CI, legal merge/postmerge remain mandatory later under a separately approved target/window.

## Readiness

SOURCE_READY for the accepted source/test LOCAL/TEST release delta. Canonical V73 now implements the four closed Runtime entrypoints below; genuine owning Identity/PostgreSQL exact-set/two-party/replay/rollback/race/currentness and CUR03 consumer proofs are recorded in the continuation sections. Main PR134 source31 has six independently qualified checks; later integrated support838/b931 includes compatible Backend4893, corrected Nativebcf and PREPARED2a, with final-union required CI still pending. [Current source, consumer ACK and limitations](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7482048730); [exact reusable PG negatives and minimum optional foreign-read scope](https://github.com/phamquoainam/logistics-capstone-project/pull/136#issuecomment-7483508796). The earlier standalone compatibility fragment is historical source/test evidence, not an additional migration to apply on V73/V74. Shared-target runtime readiness, legally integrated-develop fresh Personal+Business acceptance, merge/postmerge and parent DoD remain unproven. The separate release approval covers exactly this source/test write delta; no shared-target schema/grant/flag/window action or automatic cap expansion is authorized.


## First verified bounded output

`contracts/identity-access/station-release-native-permissions.sql` extends only
the existing Workforce/Network engine with the two accepted codes. It remains
outside Flyway until the single coordinated forward release migration is ready.
Java public ABI: `dispatch.api.StationDeliveryRelease`; planned HTTP schema:
[`station-delivery-release.yaml`](../openapi/station-delivery-release.yaml).
31 scoped Java/real-IAM-PG/architecture cases PASS, source unchanged, zero skips.
This verifies IAM compatibility/contract boundaries only. Actual release SQL,
JDBC/workflow, Web/Native and same-target acceptance remain unimplemented here.


## Workflow source continuation

`workflow.internal.StationDeliveryReleaseCommands` now composes only public owning
Orders routing/restriction/terminal and genuine DeliveryAssignments capabilities.
The pending writer's locked before-snapshot must match current Station, exact
Parcel+Shipment and assignment-observed custody version. Physical routing checks
reuse DestinationPhysicalChecks; labels reuse the existing complete-load projection
inside the real issued assignment callback. No copied DTO/ETag grants a write.

Order is pending native/physical -> original Orders routing/restrictions -> terminal
batches<=50 -> actual assignment proof/full immutable labels in existing100 batches.
The entire201 load is preserved. Orders public callbacks close before custody
mutation; each owning provider must retain its private original resource/connection/
thread/policy/source checks through commit independently. No expired public source
callback or old current-held read View is retained by the writer. The pending writer
must retain and revalidate the expected NEW custody state after its own write.

Workflow/contract/unchanged physical/load readers/architecture: clean58scopedJava
PASS/0skip/source unchanged. Twelve workflow cases include complete201, Courier
own reader, original receipt recovery, terminal unavailable/delivered, blocking
restriction, wrong route, stale assignment/foreignSite, incomplete labels/scan,
current physical-version/Site mismatch and authority/resource loss. These use
explicit issued-port fixtures, not an actual SQL writer or camera acceptance.
Original first workflow run52PASS/4fixtureFAIL and subsequent56PASS are preserved;
fixture correction initializes Mockito stubs once rather than invoking an old
callback during restubbing. No production assertion or business check was removed.

`private-storage.sql` is the next assembly fragment for the two accepted private
append-only evidence tables; no Runtime table SELECT/DML or new EXECUTE. It is NOT
a separately deployable migration. Full typed-cause/current-holder/receipt guards,
four native functions, JDBC/policy, HTTP/actual Web/Mobile and integration remain
required before assembling forwardV73 or claiming SOURCE/PRODUCER_READY for release.


Private evidence fragment verification: isolated genuine PostgreSQL1PASS/0skip,
source unchanged. Exactly two new tables; Runtime SELECT/INSERT and every table
privilege denied; zero custody movement; immutable update/delete triggers and
original deferred receipt FKs present. All prior relation/function/schema owners
and ACLs, all old functions, and Flyway history/checksums remain unchanged.
This is fragment compatibility, not a FlywayV73 migration, native evidence or
actual handover. New12workflow/6contract/2PG identities are mandatory; owning
baseline union now expects H21244+17allowed/PG1916+5allowed/IG555. Seven affected
source/catalog guards PASS; strict planned OpenAPI lint PASS. Do not substitute
these expected totals/scoped cases for required exact-final-head CI.


## Native pending-read kernel continuation

`native-read.sql` implements private native admission/pending snapshot and the
approved `dispatch.delivery_release_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)`
entrypoint (one of the four approved release EXECUTEs). No mutation exists here.
Actor original native purpose/session/credential/environment, current Station and
three finite Site actions remain mandatory. The current assigned Courier needs
its real Identity truth and finite READ/LOAD_CONFIRM grants. Original immutable
V72-generated V70 path facts are reused only after checking exact current held
Site, custody version/movement, full assignment version/set and current affected
OPEN discrepancies; current Manifest allocation prevents conflicting release.
Unknown metadata/unsupported sources never become a successful empty load.

The actual owning PG case now runs this function inside its original native Ops
transaction AFTER genuine fresh Booking and two physical Receiving legs and
assignment. Full2-Parcels/current custody5/load/version projection, Runtime
private-helper denial, wrong native purpose and closed input denial PASS. All
original assignment/reassign/revoke/replay/rollback/race/source/expiry/custody
assertions remain in the mandatory PG case. This is not actual HTTP/Mobile or
physical-window acceptance; token/scan component-fixture limits remain.

Original kernel run failed on an ambiguous PL/pgSQL permission variable; only
that local identifier was corrected. The next run failed earlier in the Browser
Booking heading assertion before the new SQL ran (root cause UNDETERMINED).
A narrow test-only Booking HTTP response/status trace was added to the existing
private protocol, keeping original UI assertions, timeouts, TLS, flow and privacy.
Final affected PG case1PASS/0skip/source unchanged; both fresh Bookings returned201,
original intake/labels/receipt/customer read-back passed. This does not claim a
product Booking remediation or erase the earlier Browser failure.

This remains an assembly fragment OUTSIDE Flyway, not a deployable release or
completed Workspace/JDBC/HTTP implementation. No shared-target schema/grants/flags/
window action occurred. The other three release entrypoints, typed custody final
write/completion, JDBC/policy and actual portals remain required. Unverified typed
custody extension is preserved separately as WIP until scoped preservation tests.


## Current composed source and native Courier read

Normal source composition5ecc3d28 consumes owning19499bd0 (one original candidate
provider/strict decoder, supplied SQL byte-exact and embedded once). Clean77PASS:
73Java/architecture +4genuinePG,0skip/source+index+HEAD unchanged;9affectedguards
and currentWebbuild PASS. Both parent mandatory inventories retained; expected
combined totals H21249+17allowed/PG1922+5allowed/IG556 are catalog expectations,
not a final-head fullCI result. Earlier incompatible candidate dispositions and
catalog totals above are historical, superseded by this composition.

Native assembly now implements TWO of the FOUR approved Runtime functions:
Ops read plus `delivery_release_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB)`.
Courier Site is derived from the genuine latest assignment or its own original
receipt, after native purpose/session authentication. Foreign Courier, Ops purpose
on the Courier function and caller-supplied Site metadata fail closed. Returned
pending metadata contains a SHA256 change detector instead of raw credential,
principal or finite-grant snapshots; this fingerprint is not a bearer capability.
Each exact physical detail has total1/no cursor, avoiding unrelated Site counts.
Assignee Identity truth and expiring finite grants are checked again after building
the full immutable load. Future JDBC must retain private checks through commit;
this SQL statement alone does not claim that complete writer boundary.

Affected genuinePG2PASS/0skip/source unchanged: existing full fresh native assignment
case exercises both reads/negative cases and every prior assignment assertion;
private storage/custody assembly case verifies oldACL/owners/history/checksums,
exact2newprivate tables/4custody references and the original Handover/Receiving
guard suffixes unchanged. Network open-custody protection only gains a blocking
path for a real last-mile Courier holder. No actual release movement was written.

`custody-extension.sql` is source/test preservation-verified OUTSIDE Flyway.
Its new typed-cause positive/two-party/race/rollback path still needs the actual
closed command writer and completion receipts before deployment or producer-ready.
The other TWO Runtime command functions, JDBC/policy/active HTTP, actual Ops panel
and native/shared-target acceptance remain pending. No shared target was changed.


## Closed native command kernel — scoped genuine PostgreSQL output

`native-command.sql` now supplies the other TWO exact approved Runtime EXECUTEs,
so all FOUR SQL entrypoints exist in the source/test assembly. Closed canonical
SCAN/CONFIRM bodies, current original native purpose/session/credential/Site,
current immutable assignment and full held set, original-key digest/replay,
existing receipt/audit and current two-party exact-set checks are mandatory.
Only final Ops CONFIRM after an already committed assigned-Courier confirmation
writes STATION_DELIVERY_RELEASE/items and moves the whole current holder set.
Courier confirm/partial scans never move custody. Commands remain OUTSIDE Flyway.

Genuine native/storage PostgreSQL2PASS/0skip/source unchanged: fresh genuine
Booking→two physical Receiving legs→actual assignment→two-sided exact2Parcel
release, current holder versions5→6, one typed movement/two items, no fakeTrip or
Delivered/POD. Missing/partial set, foreign Courier, wrong barcode, duplicate scan,
missing Courier confirm and false manual attestation deny. Same-key replay leaves
all records unchanged; a changed body conflicts. Injected mandatory audit failure
and a forced after-write exception roll back all movement/holder/evidence/receipt
effects. Two independent finalization transactions produce exactly one success.
Original Booking/Pricing/financial UNPAID, Intake provenance, Manifest/Trip and
assignment records remain immutable. All prior case identities remain mandatory;
new owning case `stationDeliveryReleaseUsesNativeTwoPartyExactSetAndPreservesReceipts`
is also mandatory (expected PG1923+5allowed/IG557; H21249+17 unchanged, not fullCI).

Storage preservation includes the intentionally extended original Courier-key
unique index: exact logical index/keys, old four operations plus the two release
operations, owner and ACL retained. All other old OIDs/ACL/owners/history and
original Handover/Receiving branches remain. Initial command CASE syntax ERROR
and the old index-OID expectation FAIL are retained; only the syntax and the exact
metadata comparison for the approved index replacement changed. No assertion on
old business behavior, ACL, checksums or original key uniqueness was removed.

Native token verification and scan/manual observations in this test are explicit
component fixtures, not actual HTTP/Camera/Mobile/shared-target acceptance. The
JDBC pending writer must still orchestrate original Orders/terminal/labels and
retain expected NEW state/current authority privately through commit. Completed
read/reload, active HTTP/Ops panel/native integration, full final CI, legal merge
and postmerge remain pending. No target/grant/flag/window or Production authority
was activated. This is a scoped SQL producer output, not full SOURCE/PRODUCER_READY
for the end-user Release workflow or parent task DONE.


## Completed movement read/reload and exact ABI authority

`native-detail.sql` (after native-command) supplies the private pending/completed
read projection used by both existing approved read entrypoints. Pending reads
retain the current Station-held before-snapshot; completed reads instead verify
the actual original typed movement, whole current Courier-held set and genuine
two-party receipt/audit. No old held proof survives the intentional move. Both
sides reload the same real movement/whole immutable assignment, with canConfirm
false; no fake Station-held page is returned after release. Raw credential/grant
metadata stays private. The original Courier confirmation's earlier receipt is
still the original waiting result on replay, not authority for a later action.

Clean affected PostgreSQL3PASS/0skip/source+HEAD/index unchanged verifies the
original assignment/reassign/revoke/race/expiry regression, actual two-party SQL
release plus both completed reloads, and private storage/ACL preservation. Exactly
FOUR runtime EXECUTEs/13owner functions, PUBLIC denied on all13 and private helpers
unavailable to Runtime; all owners/fixed search_path checked. Audit-failure test
now verifies the actual injected constraint; old movement/items/receipts/audit,
terminal revisions and operational source events remain unchanged. Custody guard
also requires the Courier confirmation to be from an already committed transaction.

Complete source/test assembly order: private-storage→native-read→custody-extension
→native-command→native-detail, after the accepted IAM permission fragment and V72.
These fragments are interdependent, OUTSIDE Flyway and not a shared-target release.
Write-owned JDBC/private beforeCommit proof, active HTTP/OpsWeb/native integration,
final required CI/legal merge/postmerge remain pending. No named target changed.


## JDBC/native HTTP source continuation

`JdbcStationDeliveryRelease` now joins the original native RC transaction,
ConnectionHolder/physical Connection/thread/synchronization and live policy. It
uses ONLY the four accepted closed SQL functions. Public View/Pending capabilities
expire with their callback. Private beforeCommit re-reads native admission/source
and the expected NEW workspace/movement after its own write; no old held view or
expired public Orders/assignment callback is retained. Whole immutable assignment
and physical page projection, original-key replay and unknown/foreign source fail
closed. `StationDeliveryReleaseCommands` retains the original public Orders routing,
restriction/terminal and full immutable-label/assignment pipeline.

`StationDeliveryReleaseConfiguration` is default OFF; requested ON requires the
accepted release/assignment/current-source/restriction policies, same LOCAL/TEST
environment and SANDBOX rollout, rejecting Production profiles. Live gate loss is
rechecked. Workflow registration and `StationDeliveryReleaseHttp` implement the
six agreed native GET/scans/confirm paths with separate original Ops/Courier
admission. Closed64KiB bodies, duplicate/trailing/unknown fields, strong numeric
If-Match, unambiguous original Idempotency-Key, no-store/ETag and finite error
codes are enforced. No new recovery endpoint or actor/session input was added.
These are implemented source endpoints, NOT a shared runtime activation claim.

Separate compatible verification: focused51JavaPASS/0skip (24architecture,
18existingcontract/workflow and9newpolicy/wire cases); all relevant behavioral
file hashes match. Genuine current JDBC/workflow PostgreSQL1PASS/0skip/source
unchanged after actual freshBooking/twoReceivinglegs/nativeassignment. It exercises
both original native audiences, full2Parcel Orders/terminal/labels checks,
unavailable terminal denying a write, foreign/escaped resource denial, policy loss
after public callback before private commit, stale reference, partial/missing
Courier denial, original-key replay, audit-failure and after-write rollback,
concurrent finalization one success and both actual completed movement reloads.
Original historical movements/receipts/audit/operational events, terminal revisions,
Booking/Pricing/UNPAID/Intake/Manifest/assignment remain unchanged. Token verifier
and manual scan/check observations remain component inputs, not real Camera UAT.
Prior native SQL3PG and earlier77composed proofs remain separately bound, not
combined into a fabricated single run or substituted for final CI/runtime.

Web IAM gap found and fixed within the approved two codes: Workforce parser now
accepts DELIVERY_RELEASE (Ops only) and DELIVERY_LOAD_CONFIRM (Courier only).
Existing SYSTEM/finite-Site transport and server authority are unchanged. Six
affected Web units/customer build PASS. Ten affected exact source/catalog guards
PASS; new mandatory catalogs1258+17H2/1933+5PG/IG558 are expected inventories,
not fullCI results. Every old case remains mandatory and V72 is byte-exact owning19499.

Remaining: Ops Release panel, genuine native HTTPS/device acceptance/fresh Business
Release coverage, required final exact-head six CI checks, complete coordinated
forward migration, legal merge/postmerge and same-target integrated acceptance.
All SQL remains outside Flyway at this checkpoint; no shared schema/actor/grant/
flag/window/Production action occurred. Full task remains IN_PROGRESS/SYNC_PENDING.


Fresh Business source/component continuation: the existing genuine Business
Booking/two-leg fixture now exercises the SAME native JDBC release/Orders/terminal/
labels pipeline as Personal, with no second implementation. Business1PGPASS/0skip/
source unchanged. It retains the complete two-party/unknown-source/private-commit/
replay/audit-failure/rollback/race/completed-reload assertions. All actual tables
in Orders/Pricing/Finance/Merchant are digest-compared before/after, including
Business quote/contract/organization/obligation records; all remain unchanged.
The first run hit an observer-only private Network audit SELECT denial, preserved
as fe379ERROR. Observer now adopts each table's EXISTING NOLOGIN owner through
the existing migration test connection; no new role, membership, ACL or Runtime
privilege. No application logic, business assertion or table was skipped.

Mandatory catalog now1258+17H2/1934+5PG/IG559, expected not fullCI results. Personal
and Business are separately qualified disposable component cohorts, NOT a stitched
same-target Web/Mobile E2E. Current bounded Backend source has all4SQL/sixnativeHTTP/
write-owned JDBC and defaultOFF policy; Ops panel/canonicalV73/finalCI/legalmerge/
postmerge and genuine same-target native acceptance remain pending. Both named
targets stay untouched/closed. Task remains IN_PROGRESS/SYNC_PENDING.


Ops Web continuation: existing `/ops/delivery-assignments` now opens an explicit
Release panel using the SAME three native Ops paths. Complete immutable labels,
per-actor persisted scan progress, waiting for Courier, manual whole-load check,
actual completed movement/reload and original immutable-key retry across same-tab
remount are wired. No credential/attestation is persisted in browser storage.
Principal replacement hides old DTOs synchronously and refetches native directory;
lost Release authority independently rechecks Assignment READ before retaining
labels. Unknown/503 never becomes an empty authorized load. The complete201 table
scrolls at desktop/390px rather than hiding/truncating items.

14 focused Web units PASS; first10 browser fixtures PASS (old5 Dispatcher + new5
Release), final5 affected Release fixtures PASS after bounded scrolling change;
all7 affected TypeScript files lint PASS, pinned customer typecheck/build PASS,
10 union catalog guards PASS. Browser API interception is explicit component
evidence, NOT actual Backend/PG/device acceptance. Mandatory catalogs unchanged
1258+17H2/1934+5PG/IG559 (expected). Private proof: release-ops-panel-qualified-safe.json.
Actual Nam cc13 bounded source review and Triet local b44e composition ACK received;
no genuine shared-target ACK_INTEGRATED inferred. Canonical forward migration,
final exact-head required CI, genuine same-target Web/Mobile acceptance, legal
merge and postmerge remain. Source/test only; named targets remain untouched.

## CUR03 consumer composition ? 2026-12-06

Triet PR135 normally consumes owning PR134/014907fb (cc13 JDBC/native HTTP,
b3c9 Business and Ops panel); functional source60d94ca1 contains9b89f9db's
three default-OFF Release env/property/Compose mappings and four exact V72
migration inventory assertion corrections. Six native endpoints/four owning SQL
functions/one writer are retained. Native still uses the three agreed Courier
paths and original POST recovery; Ops panel uses the existing assignment route.
Neither copied immutable assignment custodyVersion nor Courier confirmation is
new possession or Delivered authority. Owning private commit guards retain the
expected NEW holder/movement on the original resource/connection/thread.

Integrated56Java/PG PASS/0failure/0error/0skip =51Java/architecture +5actual PG
cases906.4s: two preserved V72 upgrade cases and genuine Personal/Business
Booking/twolegs/native assignment/two-sided release, including replay, unknown
source, auditfailure/rollback/race and actual holder5->6/one movement. Local
2upgradeRED (19vs20,23vs24) is retained before correction; the separate old db161
CI135 artifact remains1899PASS/3ASSERTION_FAIL/5allowed. Foundation's exact V72
list is statically verified against all69 canonical files; its environment-bound
runtime still requires final CI. No ACL/checksum assertion was removed and
V71/V72 bytes are unchanged. Seven exact current XML files, five lifecycle stages,
successful daemon plus three owned resources ABSENT and BOM-aware registered/
URI credential audit PASS are private under cur03-release-final-green-c2483dda.
All1049 captured backend/config inputs remain byte-identical through completion.

Web14units/10browserfixtures/lint/typecheck/customerbuild PASS; visual1280/390,
full201 and owned-nonce server cleanup verified. Mobile remains byte-identical
to db161; its56Jest/lint/typecheck/Hermes618 evidence is reused. These are scoped
source/component results with explicit token/scan and intercepted UI fixtures,
not a stitched genuine shared-target E2E. Twelve union guards PASS; expected
catalog1258+17H2/1934+5PG/IG559 is an inventory, not a fullCI result.

Readiness is SOURCE_READY / ACK_INTEGRATED_SCOPED_SOURCE. CanonicalV73,
exact-head sixCI, target authority/readiness, genuine Web+Mobile/camera/API/PG,
legal merge/postmerge remain pending. Both named windows stay closed; no target
schema/grant/flag/window, terminal/POD or invented custody was produced. CUR04's
newly approved three-Orders-table/terminal/oneCourier-permission SOURCE/TEST
delta is coordinated separately in PR132 comment7456650645; its actual writer/
event source remains next. No parent/milestone DONE is claimed.


### Issued current released-Parcel proof for Delivery/POD

Accepted source/test decision and two-way corrections: PR132 comments7456650645,
7457118859,7457076688. Exact three Orders append-only tables SELECT/INSERT and
INVOKER guards remain Nam-owned. The proposed SDEF command/new Runtime EXECUTE
or Orders-owner bridge is NOT active and unnecessary for the chosen path.

ReleasedDeliveryAssignments.withCurrent(CourierAccess,
StationDeliveryRelease.Reference(assignmentId,assignmentVersion),
StationParcelReads.Binding(parcelId,shipmentId),Function<View,T>) is implemented
by the existing JdbcStationDeliveryRelease bean. Native current admission and
SITE_READ+DELIVERY_ASSIGNMENT_READ+DELIVERY_CONFIRM at the actual assigned Station
are mandatory. Historical DELIVERY_LOAD_CONFIRM is deliberately not a prerequisite.
The existing release-write gate continues to require that original action.

Snapshot = {reference,siteId,courierId,movementId,releasedAt,items:[{binding,
custodyVersion}]}; the complete exact set uses actual CURRENT COURIER holder
versions, not assignment-time observations. Snapshot copies confer no authority.
View.snapshot()/binding()/requireReleased(exactBinding)/requireCurrent(resource)
expire at callback exit and require the same original RC ConnectionHolder,
physical Connection and thread. Private native/policy/assignment/source/movement/
whole-current-holder checks remain through commit without using expired public
access. No captured Orders terminal NONE guard is retained across completion.
Acquire native/physical/Orders/sorted pending terminal locks BEFORE Dispatch proof;
no earlier locks or external I/O may be acquired inside this callback.

SQL reuses exactly dispatch.delivery_release_courier_read(UUID,UUID,BIGINT,TEXT,
TEXT,JSONB), mode RELEASED, exact JSON assignmentId/assignmentVersion/parcelId/
shipmentId. Its private completed-movement verifier validates the latest actual
assignment, accepted source, genuine STATION_DELIVERY_RELEASE + exact movement
items/current COURIER holders and original two-party receipt/audit. Assignment
or one confirmation fails STATE_CONFLICT; unavailable source fails closed,
foreign reference/resource is denied, stale version fails PRECONDITION_STALE,
expired/revoked/wrong-purpose authority is denied before metadata disclosure.
This adds no function/signature, Runtime EXECUTE, private table privilege, role
or membership. All13 owning functions retain fixed search_path/PUBLIC denial and
exactly4 Runtime entrypoints. No new HTTP route/terminal/POD mutation is added.

One separately accepted finite Courier-only DELIVERY_CONFIRM IAM delta is in
contracts/identity-access/delivery-confirm-native-permission.sql; the earlier
release two-action fragment stays preserved. Operations/Support/Finance cannot
receive this action; a Station receiving capability and finite current scope
remain mandatory. It is source-only, not a granted session or target activation.
The forward release V73 reservation remains Hoang-owned; coordinate this separate
one-action fragment once with the owning Orders forward migration, never reapply
an old migration or grant LOAD_CONFIRM merely to use completion proof.

Orders records actual terminal success from this issued proof and its own accepted
POD/current expected version, preserving last genuine physical COURIER custody.
No RECIPIENT holder/movement is invented. Terminal success excludes subsequent
active delivery/new completion; all-Parcel terminal facts, not a single Parcel,
control whole-Shipment Delivered/notice. Release itself is not Delivered/POD.

Verification and limitations: see released-delivery-proof-qualified-safe.json in
the existing private checkpoint for exact qualified sources and separate runs.
Initial scope-change fixture failure and subsequent cross-thread error-classification
failure remain retained; no native guard was removed. Source/test and disposable
component evidence are not actual shared Web/Mobile-camera/AV/POD acceptance.
Canonical forward migration, final exact-head required CI, genuine same-target
Personal+Business integrated acceptance, legal merge and postmerge remain.

Qualified continuation:55Java/architecture/API/policy PASS; separately2ACL/IAM
PASS and2genuine fresh Personal/Business PostgreSQL PASS/0skip/source unchanged.
Actual complete release→issued proof keeps current holder6, same key/rollback/race
and commercial facts; historical LOAD_CONFIRM revoked with genuine reauthentication
still allows the proof, while revoked/actual finite expiry DELIVERY_CONFIRM denies
before commit. Wrong holder/thread/escaped proof denied.14Webunits/affectedlint
and10focused catalog guardsPASS. Exact264reportguard continuation is still RUNNING
at publication; not claimed PASS or finalCI. Expected catalog1262+17H2/1938+5PG/IG559.

Actual Triet1351b1 source is normally composed, its verified9metadata corrections
from44a31da6 are consumed with four mandatory proof cases added. M3 current-leg
correction1ae0325d's four tested source files remain byte-identical in this stack.
No target apply/grant/window/Production action; canonical V73 remains next.


### Canonical V73 forward migration qualification (2026-12-06)

V73__station_delivery_release.sql now embeds the exact six accepted source
components once: two-action IAM compatibility, private storage, native read,
existing custody extension, native commands and completed detail. All 69 prior
canonical SQL files remain byte-identical. Exactly two private tables, four
custody references, 13 owning functions and the original four Runtime entrypoints
are preserved; no new role, membership or private-table Runtime grant. The separate
Courier DELIVERY_CONFIRM fragment is NOT in V73; coordinate it once with the
owning Orders forward continuation. Do not apply the component fragments again
after V73 or edit historical migrations.

Five genuine disposable PostgreSQL cases PASS/0skip in three explicitly separate
runs: forward V72→V73 and fresh latest/checksum/no-op/ACL qualification (1), existing
Courier and Merchant upgrades (2), latest candidate reader and whole two-party
release/current released proof (2). Every captured source input remained unchanged.
The V71→V72 candidate upgrade case is explicitly pinned to V72 to retain its exact
historical object-set assertion; the current candidate path also PASSes on V73.
Only 27 positive latest-migration counts and the exact Foundation version/table
inventory were advanced; no case or assertion was removed. 23 source/union guards
and the pinned Customer build PASS. Existing public fb940 unit55, separate ACL2,
fresh Personal/Business2 and full report-guard183 PASS evidence is retained with
its original scope; 264 was the earlier consumer aggregate, not that report-only
run. The previously published running status is superseded by the actual183 result.

Private qualified evidence: v73-canonical-qualified-safe.json and
v73-latest-metadata-delta.json in the existing checkpoint. Fresh/upgrade tests here
do not claim a populated shared-target migration or genuine Web/Mobile/AV/POD UAT.
Required exact-head CI including environment-bound Foundation, consumer ACK,
authorized compatible same-target acceptance, legal merge and postmerge remain.
Both named targets remain closed, with no migration, flag, scope or lease action.


### Dedicated POD exact-object retention primitive (2026-12-06)

Accepted policy/source delta: Triet PR132/e485, Spec015 seven-day JPEG/PNG photo
policy and approved three-table Orders continuation. Platform now supplies
PrivateEvidenceRetention: purge(DueBlob), with expected server Blob, immutable
notBefore and callback requireCurrent. Platform checks the server clock itself,
the original capability before I/O and immediately before deletion, immutable
metadata/deadline, exact private-root identity/owner/permissions, regular-file
identity and bounded actual bytes/hash. Work runs OUTSIDE DB transactions. Only
the exact UUID child is deleted; there is no path input, directory enumeration,
glob, recursion, arbitrary orphan discovery or domain-history mutation.

Existing PrivateEvidenceStore.retention() remains unavailable by default.
Existing Claim/Merchant and S3 configuration is unchanged and cannot purge.
Only explicit FileSystemPrivateEvidenceStore.withDedicatedRetention(root,
excludedRoots) can issue the primitive; wiring must list EVERY public and other
feature private namespace and keep the POD root disjoint. Both directions of
overlap are denied. PURGED and actual ENOENT/ALREADY_ABSENT are distinct results;
identity/permission/I/O errors are unavailable and never reported as absence.

Four new mandatory cases plus existing private-store/config/S3/architecture
regression =24PASS/0skip/source unchanged; three affected report/source guards
PASS. Coverage includes exact expiry boundary, future denial, wrong digest/size,
active-TX denial, revoked/changed capability, replacement root, preservation of
other POD/Claim files, original stores still disabled and concurrent idempotent
purge. All filesystem mutations were limited to owned JUnit TempDir fixtures.
Evidence: pod-retention-qualified-safe.json in the existing checkpoint. Catalog
adds exactly four cases, retaining all old IDs: H2 expected1266+17, PG1942+5;
these totals describe the inventory, not a full-suite result.

This is the safe deletion primitive, NOT yet actual runtime retention. Owning
Orders must issue DueBlob from exact persisted POD object/content and the server
deadline (acceptedAt+7days or expired original unaccepted reservation), preserve
append-only Attempt/event history, bound the due batch and close discovery TX
before file I/O. A copied reservation/request DTO is not a due capability. Source
activation must bind only a dedicated POD namespace and accepted environment/
feature policy. Actual expiry/orphan processor and real filesystem/AV/same-target
acceptance remain; neither shared target nor a feature/lease was activated.
Nam's corrected actual PR136/9e1dbf73 supplies guarded UploadPermit.serverObjectId
and opaque InspectedPod; Platform inspection must bind the ORIGINAL issued
permit, real scanner/bytes/object, never construct authority from metadata alone.


### Actual Orders ABI/reader consumption (PR136/9e1dbf73)

Normal integration retains Nam9e1 and Hoang ebdedcd6 histories, current V73 and
all mandatory identities/frozen SQL from both parents. Only additive report totals
and V73 latest counts were resolved; both traceability histories and the actual
Hoang release state are retained. 41scopedJava PASS/0skip/source unchanged:
22owning Orders ABI/reader/Customer Tracking,4Platform retention,4released proof
and11ArchitectureTests; this is not the full24architecture gate. Three affected
report/source guards PASS. Expected H21288+17 / PG1964+5 are catalog totals only.
Evidence: nam9e1-hoang-union-qualified-safe.json in the existing checkpoint.

Receipt.operationId is a distinct persisted server UUID, not the original key;
RESERVE/ACCEPT target stable podId/version1, COMPLETE targets Parcel/version2.
Original reservationBinding is an authorized short discovery transaction, then
fresh pending/released authorization. Guarded INTERNAL UploadPermit.serverObjectId
stays outside Native DTOs. InspectedPod is opaque and binds original permit,
not a constructed metadata/claimed CLEAN record. New-key unaccepted replacement
does not restore old-key/old-permit currentness. Nam reserves V74 for exactly the
three owning tables/terminal/one-action IAM integration after public V73; there
is no competing reservation or shared-target apply. Actual writer, Platform
inspection/due processor, consumer registration/runtime, fresh same-target UAT
and exact finalCI/legalmerge/postmerge remain. No parent/task DONE is claimed.


### Opaque POD inspection and default-OFF wiring (2026-12-06)

PodPrivateEvidenceInspection now composes existing PrivateEvidenceBytes,
PrivateEvidenceScreening/ClamAvEvidenceScreening and private create-only storage;
there is no second scanner/storage engine. It requires the ORIGINAL current
upload permit, exact server object/content/expiry, JPEG/PNG only, <=5MiB, actual
byte count/digest, successful scanner MIME result, create-only matched metadata
and integrity-checked private persistence. External I/O is denied in a DB TX.
Private buffers are wiped. Late revocation, expiry, changed metadata or live
policy loss fails closed. A stored-but-not-accepted object remains private for
the exact owning due cleanup, never an accepted POD.

The opaque issuer result retains original permit identity and observed server
metadata; a copied Observation cannot issue it. Verification performs only
memory/lease/policy checks, so fresh owning metadata acceptance may use it inside
its transaction without running scanner/file I/O there. CourierPodInspection in
workflow bridges only the public Platform and corrected Nam9e1 Orders APIs; it
issues Orders.InspectedPod.requireOriginal/metadata bound to that exact original
Orders permit. Server object/inspection capabilities are not Native DTOs, and no
HTTP route/Delivered/Attempt/receipt/custody effect was added here.

PodPrivateEvidenceConfiguration supplies distinct qualified courierPodEvidenceStore,
courierPodEvidenceScreening, courierPodEvidencePolicy and courierPodEvidenceRetention.
shipping.pilot.courier-pod-evidence-enabled defaults false. The technical policy
reference M4-COURIER-POD-LOCAL-20261206/version1 names the already accepted Spec015
JPEG/PNG/5MiB/7day policy; it adds no business or Production authority. Enabled
wiring requires customer+identity+postgres, LOCAL/TEST, SANDBOX, exact policy and
explicit absolute dedicated private-root plus every excluded public/other-feature
namespace. Existing Claim/Merchant private-root is automatically excluded when
configured, and is required when those features are active. Production/prod/demo/
migration and overlapping namespaces deny. Existing Claim/Merchant/S3 features,
grants and providers are unchanged. Inspector and retention recheck the live flag/
policy; no scheduler or shared target is activated by this source increment.

57focused Java tests PASS/0skip/source unchanged: real private-file tests, opaque
original/revoke/expiry/flag/active-TX checks, defaultOFF/isolation configuration,
existing scanner protocol/MIME negatives, released-proof and Nam ABI/reader/Tracking
plus11ArchitectureTests. Scanner transport/unit fixtures are explicit; this does
NOT certify actual ClamAV, camera, AV→Orders acceptance or shared-target runtime.
Three report/source guards PASS, all parent IDs/frozen migrations retained;
eight mandatory cases additive, expected H21296+17/PG1972+5 are inventory only.
Evidence: pod-inspection-qualified-safe.json. Actual owning due-object issuer/
bounded processor, Orders V74/writer, native upload/accept/complete, genuine
same-target Personal/Business Web/Mobile/ClamAV/API/PG, exact finalCI/legalmerge/
postmerge remain. Both named windows stay closed with no target/grant/flag action.


### Post-union PostgreSQL and Platform CI diagnostic follow-up

On actual source88d9c06b, three affected PostgreSQL cases PASS/0skip/source
unchanged: Finance V56→latestV73 (17forward), Workforce V52→latestV73
(20forward), genuine fresh Personal Booking/twolegs/native assignment/whole
two-party release/current issued proof. All original ACL/history/session and
commercial/custody/currentness assertions remain. This is disposable component
acceptance, not a physical shared window. Actual default-OFF Spring bean chain
also starts correctly with no private-root creation/scanner/DB request.
Qualified pod-union-pg3-qualified-safe.json and pod-default-context-qualified-safe.json
are retained in the existing private checkpoint. App inputs remain identical;
the later merge adds only CI diagnostics/docs.

Triet PR135 exact44 H2job146076116889/artifact15987007048/digest7c47183d
executed0cases; private Maven content is not published, so root cause remains
UNCLASSIFIED. Platform support96559465 adds only a bounded pre-report observation
inside existing SAFE_MAVEN_PROGRESS: closed build-phase/failure/transport enums,
no raw message/URL/coordinate/credential. Existing four CLI records/exit/report
inventory/workflows/trust/caches/timeouts/retry behavior are unchanged. All48
exact44 classifier case IDs retained; normal union53PASS including5new privacy/
phase/unknown/bounds cases. Markers are not root-cause proof or retry authority.
No old job was rerun/cancelled and no product/CI-PASS claim is inferred.


### Actual ClamAV and filesystem component evidence (2026-12-06)

The unchanged source0aa674ea/app88d now has actual provider I/O evidence, beyond scanner protocol fixtures. A dedicated labelled container used approved clamav/clamav@sha256:64e30c0bf976198024deb3dc6d5cfe2485fb969c0f73549ba0fdb364b9469614 and the existing definition data mounted READ-ONLY. Actual engine1.5.5/database28202 passed PING/VERSION and independently rejected the harmless standard EICAR test marker. The real Spring configuration/inspection/workflow bridge processed actual generated PNG and JPEG bytes through ClamAV INSTREAM, create-only private filesystem persistence, integrity read-back, exact retry, opaque original-permit checks, wrong-MIME/oversize/live-flag denial and exact fixture-file cleanup. After authoritative container cleanup, the actual unavailable endpoint also denied without storing a POD file.

These are explicit synthetic upload/due authority fixtures, not Orders-issued reservations or current released-assignment/native proof. No Orders/POD/Delivered event, receipt, database mutation, Actor scope, shared flag, target activation or lease was created. No seven-day expiry, real Mobile camera or genuine POD acceptance is claimed. Actual DB-issued due source/processor and real Orders acceptance remain necessary. The initial internal-only Docker network did not allocate HostPort; the confirmed-live scanner was attached to a dedicated bridge with loopback-only publication, not restarted. Both owned networks and the exact owned scanner were removed by recorded ID+execution label;0volumes deleted, five shared services remained healthy. Private versioned component/probe logs and pod-real-av-component-qualified-safe.json retain actual observations and limits. No application/scanner-policy/provider implementation changed for this evidence.


### Dedicated POD crash staging recovery and orphan correction

Actual process-termination RED on source725 left49KiB under a random staging UUID;
purge by the persisted object returned ALREADY_ABSENT while those bytes remained.
The accepted orphan cleanup contract therefore had a verified Platform gap.
Dedicated-POD storage now derives exactly one private .pod-stage-<server UUID>
from the existing persisted object ID. Nonblocking exclusive file locks coordinate
writers/recovery/purge. Exact persisted byte prefixes resume after restart;
different prefixes deny and completed objects are never overwritten or truncated.
Atomic hardlink publication and its interrupted second-link state recover safely.
Due cleanup targets only the exact derived stage plus final UUID, including an
incomplete unpublished stage without a full digest. Stage root/owner/type/size/
file identity and live immutable due capability are checked; full final-blob
digest/integrity checks remain. Active writers deny cleanup, and any actual stage
deletion is PURGED rather than false ALREADY_ABSENT. No directory scan/glob/path
input or public filename is introduced. Existing Claim/Merchant reserved-write
body and S3 configuration are unchanged; only the dedicated retention factory
uses this staging path. API, IAM, table, role, Runtime EXECUTE and deployment
authority remain unchanged.

64consolidated Java/port/storage/config/architecture tests PASS0skip/source
unchanged, including4new mandatory staging cases. Initial37PASS/1Windows
interrupted-handoff assertionFAIL retained and fixed without weakening assertions.
Three inventory/report guards PASS; all old IDs/migrations retained, expected
H21300+17/PG1976+5 are catalog totals only. Two actual owned child-JVM crash
cases recover or purge unpublished5MiB stages and verify both paths absent after
authorized fixture cleanup. Constructed partial-prefix/changed-prefix/active-lock/
hardlink/other-object cases separately prove those states. The RED49KiB real
orphan evidence is preserved. Private pod-stage-fix-qualified-safe.json records
exact sources/cases and limits. These capabilities are explicit fixtures, not
Orders/native authorization or genuine7day/POD acceptance. Actual ClamAV I/O is
being requalified for the changed filesystem path before its newer evidence is
claimed. Owning DB-issued due source/processor, writer/Native/same-target CI/
legalmerge/postmerge remain; no shared window or target was activated.


### Actual Nam407 Orders writer integration with dedicated crash fix

Normal union consumes exact407eface JdbcCourierDeliveryCompletions and owning
three-table storage fragment unchanged; Hoang0a5a deterministic crash staging
and all old inventory/migrations are retained. 66consolidated Java/consumer/
storage/inspection/architecture cases PASS0skip/source unchanged,3union guards
PASS. All4new staging cases retained alongside Nam2admission+3PG identities;
expected H21302+17/PG1981+5/IG562 are inventory, not fullCI results. Actual AV/
private-I/O/unavailable-provider evidence was requalified on exact0a5a and the
owned scanner/network cleanup verified before integration. Actual Nominal Orders
registration/due issuer/native writer/HTTP and same-target acceptance remain
owning work. CanonicalV74 is still Nam's reserved outside-Flyway continuation;
no shared-target/schema/flag/grant/window action. Existing Nam fresh Personal/
Business writer evidence uses an explicit inspection issuer fixture and keeps
that boundary. Consumer PostgreSQL on this newer union is next, not yet PASS.
Private nam407-hoang-union-qualified-safe.json records consumed sources and
verification. No duplicate scanner bridge, new Runtime EXECUTE or parentDONE.


### Actual Orders JDBC plus real private POD inspection consumer verification

Normal source union consumes Nam136/dd6debbe (single independently default-off
writer/retained-reader configuration and exact Portable V73 count69→70 correction)
via99d9fd50. Own crash correction0a5a remains byte-identical. New focused consumer
batch on99d:17PASS0skip/source unchanged =4configuration+2admission+11ArchitectureTests;
3source guards preserve all parent case identities/skips and canonical migrations.
Inventory1306H2+17allowed/1985PG+5allowed is not a full-suite execution claim.

Exact37e147f7 isolated PostgreSQL consumer batch3PASS0skip/source unchanged covers
three-table storage/ACL/history and fresh Personal+Business genuine upstream
Booking→two legs/Receiving→Assignment→two-sided Release→Orders completion. Its
inspection issuer is explicitly synthetic. A separate batch on37 plus the test
incrementd788db62 gives2PASS0skip with the original Orders-issued upload permit,
actual PNG bytes, actual approved ClamAV INSTREAM and real private create-only
storage through the existing Workflow bridge, then actual JDBC completion/events.
Only the optional test I/O provider changes; default cases/assertions and IDs stay.
Both selected runs have five-stage resource lifecycle, secret-diagnostic audit,
exact owned PG/Ryuk/volume absence and frozen source/index qualification. Actual
ClamAV fixture7230da05 container/network are absent after this run, no shared
volume deletion; all five existing shared services remain healthy. New standalone
real-provider output extends the prior0a5a component evidence without replacing it.

Photo pixels and delivered attestation remain synthetic test inputs. This does
not establish Native camera/HTTP, genuine human POD, due policy/7-day retention,
shared5743/19443 runtime, integrated UAT or full DoD. Owning writer/storage/bridge
inputs from37 are unchanged by the later wiring-only source union; test payload
matches its recorded fingerprint and committedd788 source. Nam retains due issuer/
processor/canonicalV74; Triet retains actual Native/controller/camera integration.
No target/flag/IAM/window action. Private dd6-real-jdbc-union-qualified-safe.json
records exact scopes. Final required CI/legal merge/postmerge remain outstanding.


Combined default-off wiring qualification on publishedddd65f46 uses actual
Orders+Platform+Workflow Spring context: exactly one writer, one retained reader,
one private inspection provider; all calls deny while disabled, zero DataSource
interactions and no configured private root creation. Compiled application inputs
are from99d9fd50 and unchanged through later test/docs-only commits. This is a
combined component context, not full Boot/Compose/Native runtime acceptance.
Private orders-pod-default-context-qualified-safe.json preserves exact scope.


### Canonical V74 due-source and Tracking integration on 7 December

Normal389ad0d5 consumes Nam136/a5bf36b3, including canonicalV74, DB-issued
CourierPodExpiryReads and callable CourierPodRetention, independent defaultOFF
ports, Customer/Public Delivery read composition and corrected additive inventory.
All owning application/Web/SQL blobs equal Nam source; all parent case identities,
skip policy and historical migration bytes remain. 53focused consumer/expiry/
retention/staging/inspection/Tracking/architecture cases PASS0skip/source unchanged;
3source inventory guards PASS. Expected1331H2+17allowed/2010PG+5allowed are catalog
counts, not a full-suite claim. Private a5-consumer-qualified-safe.json has exact
sources/cases. The old missing due-source/V74 source blocker is superseded only
for SOURCE_READY; operational execution and genuine acceptance remain separate.

Test-only optional realAV mode now uses the same owned private root for actual
opaque upload and due retention; accepted bytes are created through the original
permit, rather than preseeded in that mode. Default Nam fixture/assertions remain.
New isolated V74+Personal+Business actualAV/private-bytes/JDBC/Customer-PublicHTTPS/
due metadata/purge consumer batch is LIVE; no terminalPASS yet. Synthetic photo/
delivered-attestation and fixture Business prerequisites remain explicit. No
scheduled worker, Native-camera/actualNativeHTTP/shared-target or fullM4/DoD claim.
Triet132/b2f now supplies owning registered Native routes; consuming that output
and verifying its real workflow is next. Both named windows remain CLOSED, no
schema/flag/grant/RuntimeEXECUTE/role/volume action.


### Genuine Native workflow consumer and affected Personal retest on 7 December

The existing fresh released-cohort fixture now calls Triet's production
CourierDeliveryCompletionCommands using original JdbcCourierAdmission on each
phase. Genuine reserve, closed original-reservation lookup, committed short
permit, outside-TX opaque actual ClamAV/private upload, fresh accept and concurrent
complete/replay all use the owning adapter and actual ReleasedDeliveryAssignments.
Existing provider-focused rollback, stale, original-key, exact-binding, receipt,
custody/Finance digests, Customer/Public HTTPS and DB-issued due assertions remain.
No second Booking/Receiving/assignment/custody engine or new case/authority.

Business scoped consumer PASS366.065s on cdefb61c+test fixture. Paired Personal
RED143.674s was upstream Sorting's staged=false assertion at line178, before any
Native/POD phase. Raw failure remains. The exact pre-stage denial cause is
unclassified; no unsupported product/timing RCA is claimed. Prepare login/list
outside the existing final five-second Coverage staging window; retain real
producer boundary, two-second active check,90/8second deadlines, required staging,
deferred ROUTE_STALE and complete rollback checks. Only affected Personal rerun
PASS340.259s on a049c3f0+recorded fixture changes. No timeout/assertion weakened.
Original Native consumer test bytes and production main tree match across these
compatible isolated runs; Business is reused with that explicit scope. Both have
source/index freeze, selected five lifecycle stages, registered-secret diagnostic
audit and exact owned PostgreSQL/Ryuk/volume absence qualification. Scanner19f and
affected-retest scanner222 containers/networks are absent;0volumes deleted and
five existing shared services remain healthy. Prior separate canonicalV74/realAV
storage+Personal+Business3PG PASS remains valid in its recorded provider scope.

Mobile80 normal union a049 is independently consumer-verified91PASS/12exact
suites/0skip+lint/typecheck+Android643module/1800268byte export,3parent source guards
and the corrected TerminalProof source predicate. Initial missing built APIclient
and Windows absolute-rootDir glob0test host failures retained; correct API-client
prerequisite and exact relative same12suite glob executed91, timeout15000 unchanged.
New Mobile-only replacement25bdd535 is received/integrating on separate support
checkout; its98test result is not yet claimed.

Photo/attestation and Business provisioning remain explicit synthetic component
inputs. This is actual Native workflow/ClamAV/JDBC/HTTPS consumer evidence, not
device camera, actual Native HTTP adapter UAT, elapsed seven days, MerchantApproval
or shared5743/19443 finalM4 acceptance. Both named windows CLOSED; no target flag,
grant/schema/role/EXECUTE/volume action. Exact tests/hashes/compatible sources and
first RED are in private genuine-native-command-consumer-qualified-safe.json.
Final exact CI/legal integration/postmerge/genuine shared UAT remain outstanding.


### Replacement recovery Mobile98 consumer verification on 7 December

Normal support fa8ba25f consumes Triet132/25bdd535; main Hoang normalc03540a9
retains exact tested109a29f0 Backend/test inputs and exact Mobile25 source. New
consumer98PASS/12exact frozen suitefiles/0skip, lint/typecheck and Android export
643modules/1805935bytes PASS. Three both-parent inventory/migration guards and the
corrected TerminalProof source predicate PASS. All previous91 identities remain,
seven additive replacement/recovery cases are present, timeout15000 unchanged;
host uses relative same12suite glob after the recorded Windows rootDir issue.
Backend/SQL0delta means compatible genuine Personal/Business NativeCommands and
canonicalV74 realAV/due/HTTPS evidence above is reused, no redundant PG rerun.
Private native25-mobile-consumer-qualified-safe.json captures exact source, every
case, bundle SHA and actual result. Earlier paragraph's25verification-pending
status is now superseded only for scoped consumer verification.

Explicit replacement retains original ambiguous intent/files until validated new
reservation or reconciled actual accepted old POD; no silent upload/completion.
This is a mounted-source component/build result, not hardware camera, actual
Native HTTPS/device/shared-target UAT, final requiredCI/legalmerge/postmerge or
fullM4 DoD. Both named windows stay CLOSED; no target/schema/grant/flag/role/
EXECUTE/volume action. Existing rolling132 handoff records actual ACK scope.

### Test-only released-cohort callback for the owning Native HTTPS consumer

`ReleasedCompletionCohortConsumer` is package-private test infrastructure in
`com.elogistic.backend.identity.internal.infrastructure`, not a production port.
Use the existing constructor and genuine cohort; do not build a second Booking,
Receiving, assignment or release engine:

```java
new NetworkRegistryPostgresCases(POSTGRES,
    (fixture, source, originalIssuer, release, reference, labels,
     courierLogin, syntheticPassword) -> {
        // Invoke the owning Native HTTPS acceptance helper here.
        // Close its HTTP host and sessions before returning.
    }).genuineCourierCompletionFromFreshCleanReceiving(business);
```

The synchronous callback is reached only after genuine Customer Booking, both
physical legs, final Receiving, assignment and two-party Station release, with
canonical V74 installed and no active business transaction. It receives the
original fixture/DataSource, original JdbcCourierAdmission, actual release port
and reference, an immutable copy of the original two Parcel labels and existing
synthetic Courier credentials. The fixture retains teardown ownership. Do not log
credentials or carry this context beyond the callback. It issues no new account,
permission, session, provider, target activation or production endpoint.

A Native HTTP consumer must exercise its actual owning registration, login and
HTTPS requests, preserve fresh authority/resource/transaction checks, and leave
canonical terminal revision2 for each original Parcel before returning. The
existing caller checks that postcondition; a no-op callback fails. The default
consumer still invokes CourierCompletionWriterPostgresCases with actual
CourierDeliveryCompletionCommands and explicit inspection/physical fixtures.
Neither supplying this context nor passing the default consumer proves camera,
Native HTTPS, same-target Mobile UAT, or full M4 acceptance.

The existing Personal case checks one callback, immutable labels, nonblank test
credentials and no active transaction, then delegates to that same default.
Business and all other callers retain the default path. No case ID, catalog,
production implementation, SQL, permissions or timeout changes.

On base68ce5a42 plus these six test-only Java changes, actual selected Personal
PostgreSQL PASS344.001s/0skip with frozen source and index. All five selected
Task-C lifecycle stages and registered-credential diagnostic audit are qualified;
exact owned PostgreSQL/Ryuk/volume are absent. Architecture11 and three source
inventory guards PASS; all parent case IDs and migration bytes remain unchanged.
Default inspection is explicitly a fixture in this callback verification; existing
compatible realAV evidence above is reused separately, not claimed for this run.
Private pod-current-released-callback-pg-qualified-safe.json records fingerprints
and exact scoped results. No shared5743/19443 action or finalUAT/DoD claim.


### Delivery Notice consumer and passive Business Tracking diagnostics

Normal support05fc3211 integrates Nam13a7bd11 with the original Hoang3b released
cohort hook. Owning main/config/SQL match13a and later e031; both Native fixture
histories, actual original-issuer commands, optional same-root realAV handling,
whole-Parcel Notice/rollback/replay/HTTPS assertions and all old IDs/SQL remain.
Four affected inventory guards PASS;1374H2/2041PG are catalogue totals, not new CI.

Actual combined61-case consumer batch:59Java/architecture and Personal PG326.431s
PASS; Business434.266s FAIL at its first private Customer Tracking GET (phaseREAD,
HTTP503 versus200), after terminal and one committed Notice assertions and before
its Notice HTTP phase. Source/index frozen,0skip; exact identities, selected five
lifecycle stages, credential diagnostics and ownedPG/Ryuk/volume absence qualified.
The immutable05fc RED reproducer is public; it is not the earlier Notice enqueue
deadline failure and its cause is UNDETERMINED.

The test host now adds a passive, bounded private exception observation before
the same real HTTP resolver and always returns null. Unexpected first-read status,
elapsed time and bounded body remain only in the owned private test directory;
no worker, source policy, admission, response, timeout or assertion is changed.
Affected Business alone PASS386.427s/0skip on05fc+that recorded test-only
change; source/index, selected lifecycle, credential and exact owned-resource
cleanup qualified. It observes the intended negative responses; the unexpected
first-read503 did not recur. There is no production correction or verified RCA.

These are explicitly separate compatible runs, not one61GREEN result. Preserve
the first RED and diagnostic for future failure evidence; no repeated unchanged
full suite merely to erase it. Private notice13a-first-red-qualified-safe.json,
pod-current-notice-business-diagnostic-pg-qualified-safe.json and
notice-business-diagnostic-observation-safe.json retain exact cases/fingerprints.
Default photo/inspection/attestation/Business setup remain component fixtures;
existing realAV evidence is reused separately. NativeHTTPS/camera/shared-target,
new exact-head requiredCI/legal integration/postmerge/fullM4 remain outstanding.
Both named targets remain CLOSED; no grants/flags/migration/window action.

Nam normal-consumer integration of support3b785d26 on7December retains the
original paired parent histories and all Notice assertions from13a7bd11. The
single original-issuer Commands adapter retains native detail/reservation/accept/
completion replay checks; the real-AV producer's shared private-root/create-only
path and accepted-photo-is-not-Delivered guard are preserved. Production Backend,
Web/Mobile and canonical V74 have zero byte delta from qualified13a.

Actual integration41Java/5suites PASS0skip (registered native Commands/HTTP/single
Spring registration and24architecture),1096backend inputs frozen;4affected source/
count/mandatory-case guards PASS3.971s. Catalog1374H2/2041PG retains every parent ID
and17/5allowed skips. Existing qualified13a Personal/Business Notice/HTTPS/PG proof
is retained in its scope; no redundant PG run solely for this additive test hook.
The helper owner3b Personal1PG proof retains its separate scope. This is compiled
source integration, not execution of Triet's owning NativeHTTPS callback, device/
camera/AV/shared-target acceptance or fullDoD. Triet remains the actual native
consumer owner; callback credentials stay private and fixture teardown owns all
resources. Both named targets remain CLOSED, no new source/DB/actor/window authority.


### Exact-head CI capacity and migration-history fixture correction on 7 December

Exact PR134 `68ce5a420acd94a23db3cfc20975c68fcd8b1ac8` PostgreSQL run
47682861073/job146188365192 reached the actual110minute job limit. Digest-verified
artifact16006636325 (`d7a45ee949c56496b0bbe4fc27b4224903dccf069163c71904f5365f70794f4d`)
is partial:847reported identities,846PASS/1FAIL/0skip,1185required identities
unreported. It is FAIL/CANCELLED; five other exact68 checks remain separately
qualified. No old or peer HEAD evidence replaces the current required checks.

The actual assertion is the explicit IdentityMigration cold-start history list
endingV72 instead of canonicalV74. Nam producer `60de34513a517b345f1773b3d577f958abd35128`
is normally integrated with its one-line correction and same-record Customer
browser harness, preserving all71SQL blobs, checksum/rerun/account-data and V2
upgrade assertions. Hoang's independent unchanged-method RED5.917s and corrected
cold-start/rerun4.861s +V2upgrade6.524s (2PASS/0skip) remain historical evidence;
selected lifecycle/credentials/exact-owned-resource cleanup qualified. The local
matching WIP was preserved before consuming the equivalent owning Nam commit.

Public capacity commit `9410ad4f84f79a7e719ecf42e9b2e74bff675fce` changes only the
PostgreSQL job limit110→150 and its exact guard expectation. All commands, pins,
permissions, required names, skip/report policy and test/SQL/transaction deadlines
are unchanged. Full269Linux guards PASS0skip/209.745s on frozen inputs. Qualified
full3c reports show548IdentityGrant methods79.528min/all suites84.956min;14new
methods have compatible passing scoped timings totaling2137.431s. The resulting
120.580min estimate precedes setup/evidence/cleanup, justifying finite150capacity.
It is a capacity estimate across separate runs, not a combined E2E PASS or proof
of which method was running when the old job stopped. Nam independently verified
and ACKed the baseline. No additional timing-listener framework is published.

Normal support integration `da4a0beb249ac7bf1f001226c0a560d2d467e77a` retains exact
9410+60de parents, both inventories and all migration bytes;4affected source/count
guards PASS. Main/SQL/Mobile equal the owning qualified producer. Nam reports
actual Personal same-record Customer browser317.916s PASS (original c3f2 source,
runtime inputs equal60de); Business owning browser remains pending at the last
verified handoff. Those records use genuine Commands/JDBC/retained source/Notice,
real login/Timeline/reload/read persistence/Public disclosure. Photo/attestation
and Business provisioning remain component fixtures; actual NativeHTTPS/camera,
shared-target Personal+Business integration, new exact-head CI/legal merge/postmerge
and fullM3/M4 DoD remain outstanding. Earlier Business first-read503 stays
UNDETERMINED/NOT_REPRODUCED; no causal production fix is claimed.

Exact0a Backend candidate is built/content-qualified after one bounded Wrapper
network/timeout recovery; all71migration raw bytes match Git and Notice/retention
are packaged defaultOFF. Its compatible68Web build inputs match0a. Neither image
has been deployed; both named windows remain CLOSED and retained five services/
eightvolumes are unchanged. No migration/flag/grant/session/cap reservation or
Production authority follows. See the [existing producer/consumer handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7457076688).


### Native HTTPS consumer and Foundation recovery — 7 December

Nam public `8cdb9ae158ddf8695ef984bdb6ad94f306b0dca0` is normally consumed via support
`14d3bf5a109f361561e60aa91f39083e4d96a38a`; the app and entire source tree match the
producer. The existing released-cohort hook now has the owning registered Native
HTTPS consumer `5ef5d905d7e18109bbecbfb805d5e7214e024b62`, preserving original
Booking/two-leg Receiving/assignment/two-party Release records, original Native
login/session/resource, reserve/raw PUT/explicit Complete/receipt replay/logout,
real private bytes and AV, retained Tracking/Notice and Customer/Public browser.
Nam's separate actual-AV Personal309.421s and Business348.995s cases each passed
1PG+1browser, source-frozen with selected lifecycle/privacy/owned-resource absence.
These are compatible producer proofs, not independently rerun Hoang cases or one
combined batch. Synthetic photo/attestation/Business provisioning remain fixtures;
mounted Mobile camera and same-target shared M3/M4 acceptance are still missing.
See [the owning scope and evidence](../../specs/028-notifications-analytics-sla/design.md#native-https-customer-acceptance-20261207).

The canonical strict43char DB credential registry is unchanged; issued Native
JWT/refresh diagnostics use a separate bounded private registry and the existing
credential audit. Five privacy guards and additive two Native HTTPS method IDs are
retained. Current expected totals:1378H2 (1361+17allowed),2047PG (2042+5allowed),
24architecture. Full275Linux producer guards are reused only with exact tree
identity; Hoang independently ran14affected privacy/inventory/prerequisite guards
on Linux PASS0skip, source/index frozen. No case/skip/SQL/transaction deadline,
production source, API, ACL, issuer authority or shared activation changed.

Historical exactc788 full PostgreSQL146235456692 completed normally within150min:
2045frozen identities,2037PASS/3assertionFAIL/5allowed,0missing/duplicates/errors.
The three failures are strict Foundation owner/table/history expectations, not a
budget cancellation. Nam focused `de4ca16d` corrects exact V73/V74 table sets,
owner212 and history71; migrations, runtime ownership and all old assertions stay.
The full hosted Personal246.797s and Business263.355s cases passed atc788; those
Linux results do not erase the independent local Windows Business return RED.
Source `9ba5842e22e37f0dfb92afbc8cf8c917c469f111` makes obsolete successful-guard
matrix work cancellable while cancelled-guard work still enters the original
strict deny step; names,150min capacity and always-run cleanup/evidence remain.
The new integrated HEAD requires its own automatic checks; no old-head CI or
unchanged workflow rerun substitutes for them.

Hoang currentc788 coupled real-AV/Commands/CustomerBrowser batch is immutable:
Personal330.201sPASS; Business423.669sFAIL on Notice→same-Shipment Tracking return,
expected2rows/actual0 within12s. Initial Timeline/reload/Notice read persistence
passed. Selected five-stage/privacy audit and exact ownedPG/Ryuk/volume/scanner/
network absence are qualified; retained shared five services/eightvolumes are
unchanged. Business post-browser expiry assertions were not reached; Personal
whole-case DB-due purge/replay passed. Raw original return GET timing/UI busy/alert
state was not captured, so no cause is inferred. Nam collector1249 is consumed
without reimplementation; its matching actual-AV391.208sPASS/return879ms and later
NativeHTTPS348.995sPASS/return894ms are NOT_REPRODUCED observations, not a causal
fix for the original RED. Hoang's affected Business diagnostic with that same
bounded collector is running on frozen support14d3; no result is inferred yet.

Both named windows remain CLOSED. No grant/session/flag/schema/volume/Production
action or task/milestoneDONE follows from this source/test integration. Existing
[coordination](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7457076688)
retains actual ACKs, exact source and remaining Native/shared/fullDoD work.


## Courier origin isolation and observed Notice contention — 7 December

Owning Triet `0f8a88cb84f0dbcdc8dbb713ee4bf3d8e4ddb00e` is consumed normally
through support `895bb8766d75f9581d47c5ba30f0a0a01b59843d`. The accepted M0
COURIER purpose/audience contract is unchanged: trusted normalized HTTPS origin,
closed version2 scoped OS envelope/key, keyed App subtree and lifecycle epochs.
Unknown/legacy/mismatched credentials are never forwarded, guessed, migrated or
erased; other-origin credentials and unrelated operation journals/photos remain.
Hoang ran the identical independent consumer harness against actual Git snapshots:
old14d3 **11RED**, owning0f8 **11PASS/zeroFAIL**, eight loaded source hashes frozen,
real network blocked, OS vault/fetch fixtures only. It covers original legacy
restore/logout, explicit mismatch restore/refresh/logout, same-origin rotation and
logout with preservation, failed restore/new login, refresh/logout, disposal and
strict origin normalization. Initial missing local TypeScript path was a harness
startup error with zero executed cases; retained separately, not product evidence.
Producer full107Mobile/13suites/lint/typecheck/Hermes is compatible scoped evidence;
Hoang does not claim a mounted App/device/camera/shared-UAT result from this harness.

The earlier Business return diagnostic is terminal, not LIVE. Original14d3 case
424.733sFAIL identified management503/5066ms with Identity population SQLSTATE55P03.
Two test-only READ ONLY observer runs preserve the same expected2row/12sec path:
426.624sFAIL and425.342sFAIL, final Shipment503/5021ms and503/5015ms respectively.
The initial32-snapshot budget ended early; the refined sampler completed74polls,
36snapshots/zero read failures,50actual pg_blocking_pids edges, below its256 cap,
and closed cleanly. A scheduler retained-Delivery transaction reached5.417s while
HTTP admission waited4.707s on the global Identity advisory lock. Actual frames
include RetainedShipmentNotices.Frame current/readScope/retained, nested Identity
recipient references and current Merchant checks, with repeated Linehaul and
CompletedDelivery source/isolation/schema-policy queries. This is observed lock
contention and an owning composition remediation lead; no causal product fix or
completed Business acceptance is claimed. No timeout increase, skipped predicate,
source cache, worker disabling or speculative UI patch is introduced. Nam received
the exact source paths and observations. Both diagnostic versions/WIP are preserved
privately; the canonical Java test blob was restored exactly before P0 merging.
Selected five-stage/credential audit/exact PG-Ryuk-volume/scanner-network absence
and unchanged shared five services/eightvolumes are verified for terminal runs.

Exact40fd five hosted checks were independently artifact-qualified: H2 1361+17
allowed/1378, Architecture24, guards275/zero skip, Mobile98/12+Hermes643 and Portable
71sourceCRC/cold+same-volume restart/23foundationbrowser/ACL/no automatic accounts.
That is historical compatible evidence once this material P0 source is integrated;
the new PR HEAD requires its own automatic checks. Both named5743/19443 windows
stay CLOSED, zero reserved scopes/target actions. Native hardware/shared freshM4,
Business remediation, legal merge/postmerge and full task DoD remain open.

## Completion-source availability probe candidate — 7 December

Bounded source/test continuation for the observed Business/Notice advisory-lock
contention, coordinated on the existing132 thread. JdbcCompletedDeliveryOccurrences
retains every live source predicate, all51required columns across the original four
relations, catalog reference/revision/environment/schema/policy binding, before/after
readiness and exact physical transaction, original event causality/retention/paging.
Five availability roundtrips become one: the catalog SELECT projects the identical
schema columns through constant-false LEFT JOINs. Joined rows are always NULL;
required columns/SELECT privileges must still resolve. No cached availability,
worker disabling, source/Identity lock removal, timeout/assertion/ACL/API change.

The first four-schema-to-one variant plus separate catalog had23focusedPASS and
improved the original return to5439ms/all5GET200/rows2/browserPASS, but the complete
422.043s case still FAILED at the later idempotent Notice POST503. That mixed result
is retained in probe-candidate-business-partial-qualified-safe.json; no full fix
or product-ready claim follows. A failure-only bounded private observation records
the later Notice response if repeated; owning resolver responses remain unchanged.

The refined single-statement candidate separately passes23focused tests/zero skip:
12projection,10retained currentness and1actual PG storage/migration/ACL case. Empty
read/exact event deny after each table SELECT revoke and after withholding only the
schema-only booking_operation_key column. Exact original table/column ACLs restored;
missing required schema columns, live policy and original integrity/currentness
negatives remain. Frozen identities/inputs, five selected lifecycle stages,
registered credential audit and exact PG/Ryuk/volume absence are verified. Static
semantic proof confirms all51columns, catalog predicate/decoder and all code outside
available() preserved. Evidence: completed-source-single-query-focused23-qualified-safe.json
and completed-source-single-query-semantic-qualified-safe.json. No new test IDs/skips.
Original Business+realClamAV/Customer-browser whole-case regression is next; until it
passes this is SOURCE/TEST candidate only. Named5743/19443 stay CLOSED; no target,
scope, account, schema, grant, volume, hardware-UAT or full task DoD action.


## Combined currentness consumer and live source probes — 7 December

This supersedes the earlier diagnostic LIVE/pending observations above, preserving
all original REDs and the failed intermediate variant. Public support
`fb576ad9225253e5013f890d213054ef78af1d98` normally consumes Nam
`5bb1c53cdb294f73b32efb971dd26bdbe10356fa`/focused`daf80bed`, keeping the non-overlapping
Orders probe correction from`89ce98a8`. Full retained source/policy checks bracket
the exact owning metadata read; physical ConnectionHolder/Connection/thread and
Shipment/Parcel binding remain live, and the synchronous read callback expires
before later notification work. Three additive mandatory regressions cover nested
rediscovery, changed source across the read and escaped same-transaction callback.
No Identity/Merchant/commit lock, worker, timeout, UI, source mutation or authority
is removed. Delivery whole/final-event predicates remain as the owning producer.

Orders availability retains the live catalog binding and all51required columns of
four relations in one statement. Constant-false LEFT JOIN columns are always NULL;
actual PG table/column privilege and missing-source negatives verify fail-closed
empty/exact reads. No availability is cached. The single-query candidate's original
whole Business case first PASSED414.036s, return4920ms/all5GET200/rows2; post-browser
Notice and original due/expiry/replay assertions completed. Earlier422.043s whole
FAIL after browserGREEN remains retained, not relabeled.

The combined exactfb576ad9 consumer then PASSED14tests/zero skip: all13retained
currentness tests including the three new mandatory methods, plus original genuine
Business Commands+actual pinnedClamAV/private bytes+same-record Customer browser,
HTTPS and PostgreSQL. Whole Business379.310sPASS; Notice→same-Shipment Tracking
879ms, all5GET200, Timeline present/not busy/2rows/zero alerts. Original12sUI,
5sSQL/10sTX, source/revoke/privacy/replay/race/rollback/expiry/UNPAID checks remain.
Selected five lifecycle stages, all registered credentials across private diagnostics,
exact PG/Ryuk/volume/scanner/network absence and unchanged shared five services/eight
volumes are verified. Evidence: currentness-union-consumer14-qualified-safe.json.
The reader/ACL23PASS is reused with exact byte compatibility for its production/test
inputs; Mobile tree equals owning0f8 and all71historical SQL blobs are unchanged.
Currentness-union-source-compatibility-safe.json verifies every parent case identity
and exactly three additions: expected1381H2 (1364+17allowed),2050PG (2045+5allowed),
24architecture. Mobile remains107/13. These expectations do not claim new full CI.

Business source regression is CLOSED_SCOPED on these exact inputs. Native origin
independent11PASS and actual0ea hostedMobile107/13+Hermes644 remain compatible scoped
evidence; old0ea five hosted checks do not qualify the new integration HEAD. New
automatic required checks, legal merge/postmerge, actual mounted Mobile camera and
same-target fresh Personal+Business acceptance still remain. Old0a Backend image is
not this changed Backend revision; existing CustomerWeb bundle remains compatible.
No shared deploy/migration/activation has occurred. Both5743/19443 windows CLOSED,
zero reserved cap43, no actor/grant/flag/schema/volume/Production action or taskDONE.


### Same-Courier reattempt (isolated TEST, V94.1)

On a fresh isolated admin UAT database, include the test resource location
`classpath:reattempt-migration` for both migration and validation. Use V94
from Dispatch #144 (blob `65ccf859`) after V93, then V94.1. Do not install
into a target already past V94, repair history or enable out-of-order migration.

After a committed first failure and Dispatcher approval, call the existing
`ReleasedDeliveryAssignments.withCurrent` with the successor reference v1
and the affected binding. Expect one member, original site, Courier, movement,
release timestamp and current custody version. Repeat the lookup. Reject
the previous reference for that parcel, the successor for a sibling, and v2.
The sibling keeps its original reference. V73 still checks the physical
movement and authority. Orders and Dispatch must check the committed V93
decision, V94 link and terminal state under the same transaction through commit.
A Release read alone cannot authorize a second POD.

The Dispatcher guard admits only POST to the assignment's `/reattempt` and
`/reattempt/receipt` with `shipping.pilot.dispatcher-reattempt-enabled=true`,
test profile and both Operations and pilot environments set to TEST.
The existing OPS session, Origin, CSRF and Station checks still apply.
The receipt handler requires the original key, version and binding.
