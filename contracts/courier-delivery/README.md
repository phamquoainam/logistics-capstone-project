# Non-COD Delivery/POD ? bounded SOURCE/TEST LOCAL/TEST

Effective authority is recorded in [Spec015](../../specs/015-lastmile-attempt-pod/design.md#non-cod-deliverypod-sourcetest-delta-approved-2026-12-06).
The shared starting ABI and owner handoff are [PR132 comment7456650645](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7456650645).
Approval covers exactly three append-only Orders tables with bounded Runtime
SELECT/INSERT, terminal Attempt/event/server-time extension and one Courier Site
DELIVERY_CONFIRM. No new Runtime EXECUTE/role/login/grant/target activation.

## CUR-04 delivery address on detail reads

[CUR-04 §4](../../docs/tasks/01-triet/CUR-04.md#4-frontend-uxui--screen-specification)
requires the delivery destination. [BC-223](../../specs/014-delivery-dispatch-and-route/spec.md#req-v3-bc-223--xem-tuyến-giao-bản-đồ-và-điểm-dừng)
limits this disclosure to the following LOCAL/TEST decision accepted on 2026-12-15.
See the [Orders handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7731282078).
The decision adds no grant, database privilege, runtime window or Production access.

* Orders provides `CourierDeliveryCompletions.Pending.deliveryAddress(ReleasedProof)`
  returning `Optional<DeliveryAddress>` in the existing GET callback. The only fields
  are `addressLine`, `locality`, `administrativeArea` from the recipient address in
  the immutable Booking snapshot, limited to 500, 160 and 160 Unicode code points
  respectively. Bind both Shipment and Parcel. Do not read a current address book,
  Merchant facility, label, eligibility result or caller-supplied address.
* Limit to LOCAL/TEST Personal and Business non-COD. Require current native
  SITE_READ, DELIVERY_ASSIGNMENT_READ and DELIVERY_CONFIRM at the exact Site,
  current assignment and version, genuine Release and current Courier custody.
  Verify the original issued proof before and after reading on the same physical
  transaction and retain existing checks through commit. Deny a stale or foreign
  binding. Return empty only after verified DELIVERED. Missing or invalid source
  for an active delivery fails with SOURCE_UNAVAILABLE.
* Triết owns the [GET detail adapter](../../specs/015-lastmile-attempt-pod/design.md#bounded-non-cod-native-completion-abi--06122026).
  On `GET /api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}/delivery`,
  send `shipmentId` and `assignmentVersion` once each. Without a selector the
  response is the original eight-field `NativeDetail`. Only “Xem địa chỉ giao”
  adds `view=destination`. This returns exactly `{detail, deliveryAddress}`.
  `detail` has the same shape and values as the original response for that
  version. While the parcel is pending, `deliveryAddress` contains all three
  fields above. After verified delivery it is explicitly `null`. Invalid or
  repeated selectors return 400. Missing source data for an active delivery
  returns 503. Authorization failures must never produce a successful response.
* Keep `Cache-Control: no-store`. Hide the address on refresh, loss of focus,
  starting delivery, completion, lost authority or a change of selection or session.
  Do not include names, phone numbers or instructions. Keep the shared
  `NativeDetail`, completion and replay responses, receipts, events, journals,
  logs, caches, list results and Customer Tracking/Notice free of the address.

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
plain numeric If-Match. The four routes are implemented/registered by the workflow checkpoint below.
A missing/disabled owning provider remains unavailable; no mock response may
stand in for the actual writer, current release or opaque inspection.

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
must keep canonical Attempt/event history and avoid cross-feature files. Dedicated PodPrivateEvidenceInspection/retention and owning expiry metadata
are now consumed from PR134/136. The callable bounded purge processor exists;
operational scheduling/recovery and actual retention acceptance remain required. Native temporary captures are scoped to its app cache and current actor;
cleanup must delete only its own captured files and invalidate late work.

## Readiness

Approved source/test scope and concrete starting contract exist. Actual owning
Orders writer/event/terminal adapter, V74, Dispatch released proof and dedicated
Platform ports are integrated at source level. Native completion routes and
camera/recovery UI are now mounted; genuine integrated runtime remains pending.
Canonical forward migration ordering after Station Release V73, exact-head CI,
actual ClamAV/private storage, genuine same-target Web/Mobile/API/PG and legal
merge/postmerge are still required. No parent/spec/milestone DONE is implied.

## Historical e485 native capture seam checkpoint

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
The original GET uses exactly `shipmentId` and `assignmentVersion`. The
[address view](#cur-04-delivery-address-on-detail-reads) is opt-in. Writes use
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

A completion POD identity must be the exact accepted POD for the current Parcel
binding. The owning writer rejects an unknown/unaccepted POD with
RESOURCE_NOT_FOUND before the terminal INSERT; immutable DB guards remain.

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

## Mounted native POD and original-intent recovery ? 2026-12-07

App -> CourierShell -> Home -> full assignment -> exact selected Parcel now mounts
CourierDeliveryCompletionPanel and the actual Camera/FileSystem/Crypto capture.
Selecting a Parcel unmounts the release scanner, so only one camera is active.
Current server detail gates capture; accepted POD gates a separate explicit
Courier delivered checkbox and command. Account/security/Site remounts and origin
shell remounts discard private UI. Source/feature errors never infer NONE or
logout an otherwise valid Courier realm. No new navigation/provider/native deps.

Dedicated bounded SecureStore journal binds account+HTTPS origin+exact reference,
original key and finite metadata. STAGING is persisted BEFORE writing the private
owned copy; RESERVE/UPLOAD/COMPLETE intents precede their network writes. Ambiguous
keys and payloads survive service restart, remount and logout. Explicit retry only;
no automatic offline delivery. An actual server accepted-POD read may reconcile a
lost upload response without another upload. Accepted photo cleanup is journaled
before exact local deletion; failures preserve recovery. Only unsent STAGING can
be discarded. Credentials/image bytes/private URI/server object never enter the
journal. The separate owned cache verifies size/MIME/hash/current scope on reuse,
wipes transient buffers and only removes its own unreferenced UUID files, at most
50 per pass. Camera cache and other feature paths are never enumerated/deleted.

Final full91Mobile/12suites PASS0skip, lint/typecheck PASS.17new cases =9recovery,
4private files and4mounted UI; prior74 remain. Initial full90 had88PASS/2oldAuth
failures (first5000ms timeout, second assertion); both isolatedPASS and final91
GREEN, no retrospective timing RCA. Earlier panel2/4 then3/4 RED retained: async
FireEvent calls were awaited per installed14.1 API, and one PowerShell-stdin text
encoding defect in the new Parcel action was corrected. Guards/timeouts unchanged.
Actual mounted Hermes export643modules/1.8MB PASS, bundle6c09a9c0d815c635f38db6cc62370d17.
This proves source bundle inclusion, not native hardware execution.

Remaining: actual device/HTTPS/current IAM/ClamAV/private bytes/Delivery/Tracking/
Notice acceptance on one target, exact CI and legal merge/postmerge. Evicted local
bytes or expired unaccepted upload needs bounded explicit supersession recovery;
current implementation preserves the ambiguous original and reports unavailable
instead of silently creating a replacement or claiming delivery. No target flags,
grants, new permissions, cloud/EAS/signing or physical cohort changes are made.

CI47678784273/b2f guard269 had268PASS/1FAIL: inherited terminal Booking proof
fixture count2 lagged the actual mandatory3 source methods. Three Java jobs were
blocked at Require successful report guards BEFORE Maven, not Java test failures.
Corrected exactly count2->3;4affected guardsPASS, all identities retained. Original
logs remain private; no rerun/bypass/timeout/cache change or missing-case waiver.

### Supersession file retention prerequisite

The private upload-file store can protect exactly two original UUID files during
replacement preparation. It rejects duplicate, foreign-path or larger protected
sets before deleting anything. Six focused file tests PASS, lint/typecheck PASS.
Existing single-file calls remain valid. This is a local retention capability;
the journal/service/UI replacement protocol is still pending. No reservation,
accepted POD, upload authority or delivery can be inferred from retaining a file.

### Explicit native photo replacement

The selected-Parcel UI now permits an explicit replacement only for its own
unaccepted RESERVE/UPLOAD intent. The service re-reads authoritative current
detail, retains one bounded prior original in the same account/origin/reference
journal, stages the new file before sending, and protects both files until a
validated new reservation ACK. A known old podId cannot masquerade as the new
reservation. Only then does the journal advance to the new upload and remove the
superseded local file. Unknown replies preserve both originals across restart;
discarding unsent replacement STAGING restores the exact previous intent. No
nested third replacement is allowed while the prior outcome is unresolved.

If the original upload is accepted during replacement, a fresh server detail
matching that immutable old podId reconciles the original upload and cleans the
replacement without another acceptance/completion. Local expiry/cache loss never
proves NONE or authorizes writes. All replacements still use the owning serialized
reservation API, current released proof, real server inspection and fresh native
admission; no new server schema/IAM/provider/config authority is introduced.

Final full98Mobile/12suites PASS0skip, lint/typecheck and mounted Hermes export
PASS. Seven additive tests over91 cover bounded dual-file retention, ambiguous
replacement/restart, staging restoration, cache eviction, accepted-old race and
explicit UI replacement. Backend/SQL inputs remain unchanged from the67Java
checkpoint. These are component/file fixtures, not real camera/NativeHTTPS/AV/POD
target acceptance. Conflicting or unresolved prior requests remain saved; no
automatic replacement, dropped ambiguous key or inferred Delivered is permitted.


### Bounded optional retention scheduling — 07/12/2026

CourierPodRetentionSchedule reuses the existing owning CourierPodExpiryReads ->
CourierPodRetention -> dedicated PrivateEvidenceRetention path. It reads at most25
due objects per tick, outside business transactions. Actual PostgreSQL time,
original metadata, exact UUID/content/digest and dedicated namespace remain the
purge authority. Its application clock controls only30second failure backoff and
60second replay pacing, never the seven-day/unaccepted expiry decision. No human
session/grant renewal, role, table, source event, metadata deletion or new queue.

The optimization cursor advances only after a complete successful bounded batch;
invalid/nonprogressing cursors and failures leave it unchanged. Restart begins at
zero and exact-object ALREADY_ABSENT replay is safe. No overlapping batches on the
same worker; source/sink retain their own current-policy checks at every I/O.
Only a constant sanitized failure warning is emitted. Background scanning cannot
use caller-selected object IDs or files without the existing original due proof.

ARGOPOST_COURIER_POD_RETENTION_WORKER_ENABLED defaultsfalse. Explicit registration
requires the accepted LOCAL/TEST SANDBOX POD policy, original retained-expiry source
and private-store flags/profiles; losing policy stops future batches. The writer
and original Courier session may remain disabled/expired. Production/demo/migration
profiles cannot activate this worker. Enabling a flag is not named-target authority;
all existing source/CI/activation prerequisites and cleanup limits still apply.
Four new scoped schedule/policy cases are implemented; current automated checks
are pending. Existing genuine DB-time expiry/real private-sink PG proofs retain
their scope, not elapsed-seven-day or actual scheduled-target acceptance. No19443/
5743 flag/grant/window/volume change or fullDoD claim accompanies publication.


Schedule qualification:40Java/5suites PASS0skip (all7retention cases,4private sink,
5owning configuration and24architecture),1098backend inputs frozen. Full exact
Linux CIguard command269/269PASS0skip118.880s,2174tracked/new source inputs frozen,
executable-temp preflight and exact-owned-container absence PASS. Four mandatory
IDs are additive;1378H2/2045PG totals retain17/5old allowed skips. Compose example
configuration validates. No source object, file, database or named target is touched
by registration/default-off policy tests. Existing genuine DB-time expiry/private
sink and13a P/B Notice/HTTPS proofs are reused only for unchanged ports; actual
scheduled-target/elapsed-seven-day/native camera/sharedM4 and current hostedCI/
legalmerge/postmerge remain required in their own scope.
