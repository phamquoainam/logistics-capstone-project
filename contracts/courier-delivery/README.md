# Non-COD Delivery/POD ? bounded SOURCE/TEST LOCAL/TEST

Effective authority is recorded in [Spec015](../../specs/015-lastmile-attempt-pod/design.md#non-cod-deliverypod-sourcetest-delta-approved-2026-12-06).
The shared starting ABI and owner handoff are [PR132 comment7456650645](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7456650645).
Approval covers exactly three append-only Orders tables with bounded Runtime
SELECT/INSERT, terminal Attempt/event/server-time extension and one Courier Site
DELIVERY_CONFIRM. No new Runtime EXECUTE/role/login/grant/target activation.

## Existing producer and ownership

Current assignment comes from DeliveryAssignments; labels are immutable owning
Orders labels. Actual StationDeliveryRelease supplies the two-party movement,
not an inferred delivery. Consumer baseline is normally integrated PR135/1b1d6022
with56Java/PG including5actual PG,14Webunits/10browserfixtures, unchanged56Mobile
source tests. This is scoped component evidence, not actual native shared E2E.

Nam implements Orders CourierDeliveryCompletions Attempt/POD/terminal/event
source; Hoang supplies current released native proof/finite IAM/Platform adapter;
Triet implements workflow/native photo/action/consumer. Initial contract names
below are the concrete proposed cross-owner seam; actual producer SHA and any
technical ABI correction must be supplied before claiming consumer integration.

## Current released proof

A Dispatch-issued callback proves exact current assignment ID/version/Site,
Courier, Parcel/Shipment membership, actual STATION_DELIVERY_RELEASE movement/item
and current COURIER holder/version. It expires with the callback and is pinned
to the original native RC ConnectionHolder/connection/thread. A copied DTO,
old release receipt or immutable assignment observation cannot authorize delivery.
Private current-native/grant/holder/assignment checks remain through commit.
Use the fixed ReleasedDeliveryAssignments.withCurrent(CourierAccess, Reference,
Binding, callback) ABI and its View.snapshot/binding/requireReleased/requireCurrent.
Snapshot holder versions are actual released CURRENT versions. The closed
RELEASED mode uses existing delivery_release_courier_read with only assignmentId,
assignmentVersion,parcelId,shipmentId, under SITE_READ+DELIVERY_ASSIGNMENT_READ+
DELIVERY_CONFIRM. No historical DELIVERY_LOAD_CONFIRM is required. No extra
Runtime EXECUTE or direct private Dispatch table grant is authorized. The new completion action must not
silently depend on a new grant to an old action merely to read released proof;
name any genuine unsatisfied helper restriction to the owning member.

Retain native Identity/registry -> physical/Orders -> sorted terminal ->
assignment prefix. Orders pending writer locks terminal before acquiring later
assignment/release proof; no later physical locks inside assignment callbacks.
Public source views expire normally; the owning terminal writer checks expected
NEW Attempt/terminal/POD privately at commit. No fabricated recipient custody
movement is supplied by this contract; existing holder is the last genuine
physical observation and terminal outcome is separately authoritative.

## Owning Orders command seam

Proposed operations: detail; reservePod(mime,bytes,sha256,expectedParcelVersion,
originalKey); uploadPermit; acceptCleanPod(issuedPermit,serverBlobMetadata);
complete(podId,delivered=true,expectedParcelVersion,originalKey,issuedReleasedProof).
Every operation binds current original native account/session/resource,
assignment ID/version and exact Parcel/Shipment. CompletionVersion is the latest per-Parcel terminal revision: genuine baseline1
NONE -> next2 DELIVERED for this bounded one-success increment; assignmentVersion
is separate. No second mutable Parcel aggregate is introduced. Actor/time/attempt/event IDs and CLEAN status
are server owned. Request JSON cannot assert them. Duplicate/trailing/unknown
fields and unexpected query parameters fail closed.

External bounded image I/O, MIME/digest verification, actual ClamAV and private
create-only storage run outside a DB transaction. Short metadata acceptance and
completion transactions revalidate original current authority, proof and bytes.
The browser/native client cannot mark a locally captured image CLEAN. Only the
owning accepted server record can be consumed by the exact attempt. Explicit
original-key retry preserves one effect; changed binding/payload conflicts,
stale versions deny and current authorization precedes receipt disclosure.

Storage: delivery_pod_reservation retains exact actor/reference/key/hash/private
object UUID/declared bytes+MIME+digest; delivery_pod_evidence retains server matched
metadata/actual CLEAN/server timestamps/expiry; delivery_attempt retains server
attemptId/eventId/exact assignment+release+Parcel binding/acceptedPod/DELIVERED/
audit-receipt/server occurredAt. Each row itself carries the immutable receipt/audit envelope: server operation ID,
actor/session/security/request/environment/site, exact source references, original
key/canonical digest, expected/result revision and server time. Existing Booking/
organization receipts are not generic Courier stores and must not be broadened.
Exact unique/FK/deferred guards are owning Orders implementation, not a second
mutable aggregate/custody engine or fourth receipt/audit/outbox table. All three
remain append-only. Nam selected the approved SELECT+INSERT path with INVOKER
guards; proposed SDEF Runtime EXECUTE and conditional owner-only Dispatch bridge
are NOT active or authorized under this scope.

Extend terminal_delivery_revision forward only for monotonic DELIVERED with
attempt_id/event_id/occurred_at consistency to the genuine attempt/event. Keep
fresh Booking revision1 NONE and old source reference/history/checksums. Missing
row/source/schema/policy remains UNAVAILABLE, never inferred NONE or Delivered.
Partial Parcel success does not complete a whole Shipment. No financial mutation;
original non-COD price/UNPAID/obligation snapshots remain intact.

## Native wire starting proposal

Own Courier GET /api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}/delivery;
POST .../pod-reservations {shipmentId,assignmentVersion,mime,bytes,sha256};
PUT .../pod/{podId} raw accepted image bytes;
POST .../delivered {shipmentId,assignmentVersion,podId,delivered:true}.
HTTPS Bearer, no-store, closed finite errors, original UUID idempotency keys and
plain numeric If-Match. This describes the proposed seam; these routes are not
implemented/registered at this checkpoint and no mock success may stand in for
an actual owning source. A consumer must report unavailable until it exists.

## Genuine output and retention

Owning immutable DELIVERY_COMPLETED_1 source metadata contains eventId,attemptId,
shipmentId,parcelId,assignmentId,assignmentVersion,releaseMovementId,courierId and
server occurredAt from the committed attempt. Attempt/terminal/audit/receipt are
atomic. sourcePosition/UNIQUE/indexes stay in the same attempt table and are
allocated by re-reading indexed max+1 AFTER one fixed owning transaction lock
held through COMMIT. A sequence or timestamp is not commit order. Retained
CompletedDeliveryOccurrences.read/forShipment(limit<=50)/find supports restart
and stable causality, delayed commits/rollback/interleaved reads. Nam retains
existing consumer dedup/privacy policies for Tracking/Notice. Whole-Shipment
success requires the entire immutable Parcel set and anchors to the genuine final
Parcel event (max committed sourcePosition); replaying an earlier Parcel cannot
create another whole-Shipment success notice.
Reservation/photo upload/load confirmation alone never emits delivery completion.
No private photo path/key/URL/bytes/recipient PII enters that event.

Require one genuine JPEG/PNG<=5MiB, actual server ClamAV CLEAN, private existing
filesystem adapter, explicit Courier delivered attestation and server timestamp.
Photo read expires at acceptedAt+7days; exact DB-issued orphan/expiry cleanup
must keep canonical Attempt/event history and avoid cross-feature files. Existing
PrivateEvidenceStore lacks accepted-blob deletion; its bounded Platform extension
and exact runtime verification remain an owning dependency, not a fake cleanup
claim. Native temporary captures are scoped to its app cache and current actor;
cleanup must delete only its own captured files and invalidate late work.

## Readiness

Approved source/test scope and concrete starting contract exist. Actual owning
Orders writer/event/terminal adapter, Dispatch released proof, IAM compatibility,
Platform cleanup and native producer integration are in progress/dependent.
Canonical forward migration ordering after Station Release V73, exact-head CI,
actual ClamAV/private storage, genuine same-target Web/Mobile/API/PG and legal
merge/postmerge are still required. No parent/spec/milestone DONE is implied.

## Native capture seam checkpoint

CourierPodPhotoCapture and createExpoPodPhotoCapture use actual SDK57 camera,
private app-cache FileSystem and Crypto. The direct expo-file-system dependency
is the SAME57.0.7/integrity already nested under Expo, exposed through the SDK
installer; no native provider/version change. Camera-ready/current-scope gates,
one active photo, bounded5MiB/signature preflight, digest, private preview,
zeroed temporary upload/hash buffers, late-result rejection and exact retriable
file cleanup are implemented. Successful cleanup is idempotent even if a later
camera call reuses a URI. A local signature/digest is not server image validation,
ClamAV CLEAN, accepted POD or Delivered. EXIF result export is disabled; this does
not claim binary EXIF stripping.

Eight new scoped adapter tests and final full64Mobile/8suites PASS/0skip,
lint/typecheck PASS. Original0-discovery/transform errors and first full54/56PASS,
2old UI failures plus1transform-error suite are retained privately; two old UI
cases isolatedPASS and final whole64GREEN. Their initial timing cause is not
retrospectively asserted. Native photo adapter is not yet mounted in the App:
that consumer registration awaits the actual owning Orders detail/reservation/
accepted-image/completion ABI and server readiness. Existing scanner fixture is
not used as POD authority. No device/camera/real server AV/Delivery acceptance is
claimed from these component tests or the App bundle.

Android Hermes App export618modules PASS with unchanged8ec8e013 bundle: the new
capture adapter is not yet mounted, so this export does not prove its native
execution. Actual App registration, process-restart/orphan recovery and real
camera/AV/private-storage/same-target acceptance remain before producer-ready.

## Native completion consumer checkpoint

Consumed owning Orders eae8ddcaf60eba2f0ea56e0d93110429c021ca3b and the
9e1dbf73c5b2c68cc14eb561805278b9e142d1ea wire refinements: closed eight-field
NativeDetail, distinct server receipt operationId, stable reservation/evidence
POD ID, reserve/accept target POD/version1 and complete target Parcel/version2.
Native GET uses exactly shipmentId and assignmentVersion queries; writes use
original UUID key and numeric completion If-Match1; PUT sends bounded raw image
bytes on the podId path without invented binding queries. Upload copies are
zeroed after success or failure. Explicit delivered:true is mandatory and an
accepted photo remains NONE until the owning completion commits. Source missing
is503, malformed successful DTO is502; neither becomes authoritative NONE.
Own-Courier/Site/Parcel/Shipment checks and auth-generation late-result rejection
also apply to the read service. These local checks are not server authority.

Ten new completion tests and full74Mobile/9suites PASS/0skip, lint/typecheck PASS.
Earlier full70 had69PASS/1old auth UI timeout; retained without an inferred RCA.
Backend composition at444b00c7 plus legacy mock revision1 fix:58PASS/0skip,
including12 owning retained-reader tests,24architecture and one genuine fresh
Booking/two-leg/assignment/Station Release PostgreSQL case. Initial55PASS/1FAIL/
2ERROR retained: missing prerequisite Web build and old mock revision0 were
corrected. Exact XML, BOM-aware registered/URI-secret scan, five lifecycle stages
and all three owned resources absent after a successful daemon query qualified.
This is source/component integration, not an actual device or shared target.
Native writes still need an original-intent recovery service and mounted UI;
server routes/provider registration and genuine Delivery writes remain pending.


## Actual owning Orders source continuation — 2026-12-06

Nam PR136 supplies CourierDeliveryCompletions + unregistered
JdbcCourierDeliveryCompletions, exact three-table INVOKER assembly and retained
DELIVERY_COMPLETED_1 query. [Actual ABI and component verification](../../specs/006-order-shipment-parcel-contract/design.md#genuine-released-cohort-writer-component-verification--2026-12-06).
Normal Platform134/725 consumption includes CourierPodInspection for the original
opaque permit; reuse it rather than constructing CLEAN metadata. Personal and
Business genuine upstream + JDBC component cases PASS separately, inspection
issuer explicitly a fixture. CanonicalV74/bean/due issuer/native/private-I/O/
current-headCI/legalmerge/postmerge remain; SOURCE_READY within that scope,
not genuine POD PRODUCER_READY or parentDONE. Both named windows remain CLOSED.


## Owning expiry metadata output — 2026-12-06

CourierPodExpiryReads.due(Cursor,limit1..50) supplies opaque original DueObject
(server UUID/content/notBefore/requireCurrent) under current policy and actual
DB due time. CourierPodRetention.purgeBatch calls only existing Platform exact-
object retention outside business TX; source/processor are defaultOFF and no
scheduler/HTTP/target activation is introduced. [Contract and actual scoped proof](../../specs/006-order-shipment-parcel-contract/design.md#authoritative-pod-expiry-source-and-bounded-processor--2026-12-06).
Personal and Business genuine fresh-reservation→actual DB lease→private-file
consumer cases PASS separately; accepted seven-day objects/sibling/history stay.
Synthetic accepted-past-deadline unit fixtures and PNG/inspection inputs retain
that scope. No actual camera/AV/elapsed-seven-day/sharedUAT or fullDoD inferred.

## Registered native completion workflow ? 2026-12-07

CourierDeliveryCompletionCommands and CourierDeliveryCompletionHttp are actual
Spring components on customer+identity, consuming SINGLE owning
CourierDeliveryCompletions / ReleasedDeliveryAssignments ports and the existing
CourierPodInspection. Four routes described above are now implemented: GET exact
two-query binding, POST closed reservation body, PUT bounded raw JPEG/PNG on the
original podId path, POST explicit delivered:true. Original UUID key + numeric
completion If-Match apply to writes; Native DTO allowlists exclude server objects,
content metadata, private path and issued proofs. Source/config unavailable is503,
current native denial401/403, missing404, stale412, conflict409, rejected photo422.

Each command enters original native admission. Orders withPending takes original
physical/Orders/sorted terminal locks BEFORE Dispatch withCurrent. The adapter
uses current released item custodyVersion (not assignment observation), exact
Parcel+Shipment/reference/Courier, same resource/thread and callback lifetime;
owning expected-NEW/private beforeCommit checks remain. No new Runtime EXECUTE.
PUT closes original reservation discovery TX, separately commits current released
upload permit, calls opaque inspection outside all business TX, then reenters
fresh native/pending/released admission for acceptance. Actual acceptedAt comes
from owning receipt. Accepted photo is not delivered; only genuine committed
completion projects terminal2/event. No physical recipient custody is fabricated.

Default-OFF owning writer/source/expiry and existing Platform policy/config are
unchanged; canonical V74 is consumed without history edits. Runtime activation,
actual Native HTTPS/camera/AV/private-I/O end-to-end and named targets remain
closed/pending.41Java PASS/0skip =8command+8HTTP+1actual isolated Spring registration
and24architecture. First39/40PASS/1fixtureFAIL retained: Mockito restubbing invoked
the old live-only Answer outside its fixture callback; corrected with doReturn.
Current source catalogs retain every old identity and add17 mandatory cases.
