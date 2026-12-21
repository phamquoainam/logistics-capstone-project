# Native delivery assignments and complete load

Owner: Triết / Dispatch. Accepted scope is the [LOCAL/TEST assignment
increment](../../specs/014-delivery-dispatch-and-route/design.md#owner-approved-localtest-assignment-increment-2026-12-06).
This contract supplies DSP-01 and the assignment predicate for CUR-03/OPS-09.b.
Actual Station Release, custody movement and Delivery/POD remain separate commands.

## CUR-07 Courier failure and receipt

LOCAL/TEST SOURCE/TEST only, default off. Both routes require native
Courier admission. DeliveryAssignmentConfiguration now publishes one
DeliveryFailureAccess.Reporting bean from the existing JdbcDeliveryAssignments.
It binds current selections, failure access and the recorded successor check.
The Courier failure switch alone never publishes the Dispatcher command port.
The separate Dispatcher opt-in below reuses the same assignment store.
Both Dispatch policies (delivery assignments and current delivery facts)
must remain enabled with their pinned references and versions, and
customer.rollout must remain SANDBOX. Loss of the failure switch or either
policy invalidates access through commit.

The host still supplies CourierFailureAdmission.BookingCheck backed by
PendingCodBookings.Modes.verifyMode from #220. Allow only verified NON_COD.
Supply a single FailedDeliveryCommands implementing FailureAttemptReads
using [JdbcFailedDelivery c85a020d](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7808054795).
The profiles are `customer & identity & postgres`. Registration requires
`shipping.pilot.courier-failure-enabled=true` plus an explicit
`shipping.pilot.environment` of LOCAL or TEST. No default producer, IAM
grant, shared target activation or schema change is included.

Under `/api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}`:

* `POST /failures` confirms one non-COD observation.
* `POST /failures/receipt` only checks the original command in a fresh
  top-level transaction. No automatic resubmission or new key on timeout.

Both require JSON, a single UUID `Idempotency-Key`, and a single quoted
assignment version in `If-Match`. Send exactly `siteId` and `shipmentId`
(UUID), `completionVersion` (integer 1), `reason`, `contactOutcome`,
`siteVerification` (exact Orders enums) and `confirmed` (boolean true).
No query, free text, media, private proof, actor, history or custody
input. Preserve all original fields and headers for receipt lookup.
The operation does not authorize additional persistent client storage.

The issuer verifies SITE_READ, DELIVERY_ASSIGNMENT_READ and
DELIVERY_FAILURE_CONFIRM for the current Courier, Station, assignment,
version and held parcel. Resolve v1 in the same READ COMMITTED transaction
as first confirmation or lookup. Only a verified V94 link supplies v3.
Orders checks the reason against contact and on-site evidence.
No answer alone cannot establish absence. A successful response is 200,
`Cache-Control: no-store`, with only `attemptId` and `recordedAt` (UTC)
after commit. Never use the internal receipt UUID as the attempt ID.
A conflict, unavailable source or unverified lookup leaves the outcome
unresolved. No failure response establishes permission to issue a new command.

### Android failure review in the active session

The debug app needs both `EXPO_PUBLIC_COURIER_COLLECTION_MODE=1` and
`EXPO_PUBLIC_COURIER_FAILURE=1` on Android. Both stay off by default.
Open the parcel through its current assignment. The client requires an
explicit NON_COD mode for the exact selection, then a fresh parcel with
no completion, accepted POD or pending photo operation. The form uses
the six approved reason codes. Orders remains authoritative for the
evidence, eligibility, idempotency and the recorded result.

A final press rechecks the mode. A single transmission is permitted,
including across session refresh callbacks. An uncertain response keeps
only an in-memory original for this authenticated scope. The Courier
chooses **Tra biên nhận** to check that command. Reopening the exact
parcel with an unresolved original goes directly to the lookup option.
It makes no automatic call. Only the receipt endpoint can resolve the
command after checking current authority. If the original disappears
during navigation, close the lookup without offering a new report.
Fresh selections still require the mode check. The app never retries
the write, uses the COD journal, queues a failure offline or moves custody.
A change of authenticated scope, disposal or process termination loses
the in-memory original. After that point this increment cannot recover
the key. Do not report another physical attempt based on a missing reply.

## CUR-07 reattempt storage for isolated tests

[V94](../../app/backend/src/test/resources/reattempt-migration/V94__delivery_reattempt_link.sql)
is a separate TEST migration after [Orders V93](https://github.com/phamquoainam/logistics-capstone-project/blob/b192b29901c1618b53d011eff85f5ff2c5887522/app/backend/src/test/resources/failed-delivery-migration/V93__orders_failed_delivery_and_handback.sql).
Keep both outside default Flyway locations. Use the existing migration owner
and runtime role. V94 registers no endpoint, permission or activation flag.

1. Admit the Dispatcher and verify current authority, Station, eligible non-COD
   cohort, holder and restrictions. Lock the original request and call
   `FailedDeliveryCommands.approveReattempt` for the first failed attempt
   with history v2. A retry must first recover the original receipt and match
   the original command, user, binding and key.
2. On the first submission, use the same READ COMMITTED transaction, actor,
   key and decision v3 for the new one-item CREATE at version 1. Write the
   header, `dispatch.delivery_reattempt_link`, item and next ACTIVE revision
   in that order. Roll back the whole transaction on any failure.
3. Bind the new assignment to the exact original source, attempt, decision,
   Ops confirmation key, release movement, Shipment, Parcel and held custody
   version. Use the same Station and Courier before the exclusive 24-hour
   deadline. For Business the Finance COD source must be available.
4. Recheck authority and the retained evidence through commit. Read back
   the successor by its own ID. Keep the original proof immutable and leave
   all other parcels on their original history. Creating the successor
   writes no receipt for a second Release, custody movement or delivery.

The original RELEASED lookup remains bound to its own assignment. It cannot
authorize a successor command. Use the separate lineage checks in
[`DeliveryReattemptLink`](../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/DeliveryReattemptLink.java)
before enabling any second-attempt workflow.

### Running the PostgreSQL probe with the Orders provider

Use a disposable test checkout. On the PR144 base, include the V93 SQL,
FailedDeliveryCommands, FailedDeliveryReads, FailedDeliveryLedger,
JdbcFailedDelivery, JdbcCourierDeliveryCompletions, FailedDeliveryPolicy and
StationDeliveryReleaseCommands from the linked Orders revision. Use the existing
two-parcel `stationDeliveryReleaseWorkflowRetainsOriginalNativeResourceAndExpectedNewCustody`
fixture with its HTTPS Web Intake prerequisite. Install V93 then V94 via the test
migration connection with the fixture runtime role. Supply the same enabled
JdbcFailedDelivery to the release workflow in that test only. Apply the
[Orders release assertions](https://github.com/phamquoainam/logistics-capstone-project/blob/b192b29901c1618b53d011eff85f5ff2c5887522/app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/StationReleaseWorkflowPostgresCases.java)
for both new rows and verify all other immutable snapshots.

After a confirmed recipient reschedule on one released parcel, recover the
first failure by original key and compare its receipt. Pass the native staff
issuer, original assignment Station and a second eligible Courier to
[DeliveryReattemptPostgresCases](../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/DeliveryReattemptPostgresCases.java).
Bind the test Dispatcher to the supplied context on each invocation. Its
actor ID must come from the context. Check the current admission, original
Release and physical transaction holder on every callback.

```java
var expected = new Expected(release, receipt.attempt(), receipt.history());
DeliveryReattemptPostgresCases.verify(data, issuer, site, binding, courier, other,
    receipt.attempt(), (context, key) ->
        store.approveReattempt(dispatcherFor(context), key, expected));
```

For the separate Business denial test, use
`stationDeliveryReleaseWorkflowSupportsFreshBusinessWithoutChangingCommercialFacts`
and the same V93/V94 adapter on a fresh database without V91. After both
parcels have been released and one reschedule has been recorded, call
`DeliveryReattemptPostgresCases.verifyMissingFinance` with the same arguments.
It checks the Business owner and absence of `finance.cod_obligation` first.
Only SQLSTATE `23514` with `REATTEMPT_COD_SOURCE_REQUIRED` qualifies. Verify
that the approval, header and link roll back, the original failed attempt
survives and neither parcel changes assignment history or custody.
This case cannot establish Business eligibility with Finance available.

The probe supplies storage writes in the same transaction as the decision.
It runs only when called by the combined fixture. It does not register an
HTTP writer, assert Courier authorization or exercise Mobile.

### Dispatcher command and recovery in an isolated test

Compose `JdbcDeliveryAssignments.reattempts(enabled)` explicitly in LOCAL/TEST
only. Both the main assignment switch and this separate switch must hold
through commit. The optional Dispatcher adapter below registers the factory
only on explicit opt-in. Use a writable READ COMMITTED transaction on the same
physical connection as the native staff admission and Orders.

Resolve the original release, release operation, first attempt (v1) and
expected history (v2) on the server. Pass these as a
[Request](../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/DeliveryReattempts.java).
The workflow must bind the supplied proof to the actor and resource,
verify restrictions, non-COD, the current holder and authorization with
the owning sources, and retain those checks until commit. The approval
callback calls Orders with the same key and returns its decision v3.
Never supply an untrusted callback or a decision from the client.

Use `submit` once. On lost response use `recover` with the original
Station, key and request. A miss leaves the outcome unresolved. Recovery
must pass current Dispatcher checks including the workflow's receipt
check. It reads the original link and compares the one-item assignment
without invoking approval. A repeated submit with the same binding takes
this same read path. The digest distinguishes ordinary CREATE from a
reattempt. Propagate errors and roll back both owners' changes together.

Inside `OperationalStaffAdmission.execute`, use the issued context with
[DispatcherReattemptCommands](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/DispatcherReattemptCommands.java).
Construct it explicitly for LOCAL or TEST with the same admission, the
Dispatch port above and the Orders commands on the same data source.
Let failures escape the transaction. Publish the result only after commit.
The Orders approval proof expires as soon as Orders returns. The recovery
path exposes only read access to the original command. Neither proof
can be reused in another thread, transaction or command.

For a fresh two-parcel fixture, replace the storage probe above with
`DeliveryReattemptPostgresCases.verifyCommand(data, issuer, site, request, failures)`.
Use the matching V93 release operation ID and the actual JdbcFailedDelivery
provider as `failures`. The probe verifies both rows before withdrawing the
feature switch, then checks rollback, recovery, replay and unchanged custody.
The lower-level storage probes still use their original callback.

### Resolve the original assignment before the Orders lookup

Use `JdbcDeliveryAssignments.reattemptOriginals(enabled).withOriginal` in
the native Dispatcher transaction. Supply the original Station, command key,
Shipment/Parcel binding and assignment revision. Hold the same assignment
and reattempt switches as the write path. This scope takes the command lock
before the Station and assignment locks. It checks current Site, read and write
grants and keeps private checks through commit. The view expires at callback exit.

- `CANDIDATE` means only that this actor has no recorded command at this Station
  for that key. A recovery miss must stop here. For a new submission, resolve
  the first failure with Orders and authorize the write using the original
  transaction. An absent key alone cannot authorize a reattempt.
- `RECORDED` requires a matching V94 link to the same original assignment,
  version, Shipment and Parcel. Resolve the recorded Orders history and use
  `recover`, including for a repeated submission. Never downgrade to a new write.
- A different parcel, a command without a matching link, or incompatible
  bindings fail closed. Propagate exceptions to the enclosing transaction.
  No holder change, permission, migration or default registration is added.

The Dispatcher scope can be verified separately from the Orders lookup with
`verifyCommand`. Passing the original request in the fixture is not evidence
of recovery from a fresh session.

### Select the held parcel before reporting a failure

Inside the issuing Courier transaction use
`JdbcDeliveryAssignments.failureSelections(enabled).withCurrent(actor, site, parcel, assignment, work)`.
Supply the exact Shipment/Parcel binding, assignment ID and version. Resolve the
Station server-side. Retain the assignment switch and the independent failure
switch until commit. The selection only supplies the physical facts for the
command. It cannot authorize a write or a receipt.

- The first assignment must match current custody after one physical Release.
  The selected parcel must have no V94 link. Use the immutable initial revision
  from Orders for the original failure input.
- A reattempt must match a one-item assignment at the same custody version
  and movement, with its V94 source at v3. Use the selected effective Release
  and approval revision with `confirmReattempt` or exact-command `recover`.
- Never send history, movement or holder proof to the client. Missing custody,
  a stale version, another Courier, mixed bindings and unavailable sources
  cannot enter the callback. Private checks survive callback expiry.
- In an isolated two-parcel test call `verifySelection` with the original
  Release before the first attempt. `verifySuccessor` checks both the new
  selection and denial of the original assignment after reallocation.

### Read the original failure from Orders

Use `DispatcherFirstFailure` inside the native staff callback. Bind
`JdbcFailedDelivery` from Orders [eb7742a0](https://github.com/phamquoainam/logistics-capstone-project/commit/eb7742a0666afc97fc7ab20e18c3c80d525610a8)
as both `FirstFailureReads` and the existing command provider. Use the same
READ COMMITTED transaction, feature gates and Station as the original scope.
The inputs are the original assignment revision, Shipment/Parcel pair and
operation key. The client cannot supply a Release or failure evidence.

- New submission uses `withCandidate`. Verify the original Courier, binding,
  assignment and custody version against Dispatch. Build the request from
  the server result, then submit inside that callback.
- A recorded key uses `withRecorded` and only recovers the receipt, including
  after a second failure or handback request. An unknown recovery key never
  starts a submission. A repeated submission cannot approve a new decision.
- In the two-parcel TEST workflow use the overload of `verifyCommand` taking
  the binding, assignment revision and both Orders ports. Call `verifyRecorded`
  after the history reaches v5 with the returned replay result for comparison.

### Dispatcher Web and HTTP for the second delivery

LOCAL/TEST only, default off. The adapter needs the existing assignment
and current-facts policies, `shipping.pilot.courier-failure-enabled=true`,
`shipping.pilot.dispatcher-reattempt-enabled=true` and the same Orders
provider for both ports. The Web build switch is `VITE_DISPATCHER_REATTEMPT=1`.
Identity must admit both exact POST paths as Operations requests. Keep
the existing Station checks for SITE_READ and DELIVERY_ASSIGNMENT_READ/WRITE.

Use [the assignment contract](../openapi/delivery-assignments.yaml) with
`POST /api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}/reattempt`
for a single non-COD parcel still held by the same Courier. Use the original
assignment ID, its quoted version in `If-Match`, one UUID `Idempotency-Key`
and only `parcelId` and `shipmentId` in JSON. Orders must approve before 24 hours.
Release and custody are unchanged. After commit the no-store response contains
only `assignmentId`, `assignmentVersion`, `receiptId` and `committedAt`.

After an uncertain response append `/receipt` and POST the same inputs.
An unknown receipt never authorizes resubmission. The Web client retains the
command in memory across view changes within the same tab and actor session.
Reloading the document or ending the session clears it. If the key is lost,
reconcile with the Station before any further action.

### Recover a Courier handback receipt in a new session

In TEST only, pass the same Orders provider as `CourierRecovery` to
`JdbcCourierHandbackLookup`. The original Courier must be admitted again.
Call `recover(actor, site, requestRevision, operationKey)` inside that
transaction. Validate current Station and both grants before reading V93.
The callback binds the exact actor, resource, request, Station and key.
Only the original server designation can be used with the temporary History.
V95 must prove RECORDED before History verifies the designation. No fallback
to confirmation, no clerk key or Station scans. The returned evidence stays
internal. Propagate denial to roll back and publish only after commit.

The Dispatch JDBC writer registers a Spring transaction synchronization before
issuing the confirmation. Both public recovery paths reject that transaction,
including lookup by request before entering Orders. Only the original writer
may verify its own provisional result through the live locked callback. Publish
after commit and retry a read in a fresh transaction. The marker belongs to
the transaction, expires on rollback or commit, and stores no identifiers.
The guard applies to writes through the Dispatch adapter. Existing Station SQL
functions and database privileges remain unchanged.

Run `DeliveryReattemptPostgresCases.verifyPendingLookup` before the successful
Courier confirmation on a fresh TEST cohort. The two negative cases must
observe a staged result, abort recovery, then prove the original key is unused.

No extra bean, endpoint, SQL privilege, migration or environment activation.

### BC-074 Courier failure admission and successor verification

Use the exact public Orders interfaces from [PR201, 712599b4](https://github.com/phamquoainam/logistics-capstone-project/blob/712599b4a9717fc34f9ff0dbd77eea19a285e4b1/app/backend/src/main/java/com/elogistic/backend/orders/api/FailedDeliveryCommands.java).
Only the two API files are synchronized here. Use that revision's owning
provider and V93 in the isolated combination. Dispatch V94 retains the
immutable decision link. No migration, HTTP registration, permission code
or grant is installed by these Java adapters.

Compose [CourierFailureCommands](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CourierFailureCommands.java)
inside the native Courier transaction, with the Orders provider,
`assignments.failureAccess(failureEnabled)` and
`assignments.reattempts(reattemptEnabled)`. Both switches require explicit
LOCAL/TEST composition. Resolve the Station, original release, effective
assignment and predecessor request from retained owner records. Pass an
independently issued proof for the operation, restrictions, non-COD, exact
release and POD/terminal checks. The issuer must retain its own private
checks through commit. Do not retain a public callback.

- For the first failure supply no predecessor. For a second failure from
  a fresh Courier session use `CourierFailureAdmission.confirmReattempt`
  with server-resolved history v3. Under the locked Orders history,
  `requireRecordedSuccessor` matches the source and approval to the unique
  V94 row before and after append and through commit. V94 binds the first
  attempt and Release operation at insertion. No Dispatcher request or
  session is needed. Do not expose the link to Mobile or resolve it on
  receipt-only recovery.
- The explicit predecessor path still requires the original verified
  request containing first attempt v1 and history v2.
  Orders supplies its prior decision v3. Dispatch verifies the link, source,
  decision, attempt, release operation, holder, movement, exact single-item
  successor and latest ACTIVE assignment revision. A previous receipt does
  not establish a current assignment.
- Every `requireReceipt` call checks the key, actor, resource, exact Station,
  current assignment and holder, plus SITE_READ, DELIVERY_ASSIGNMENT_READ
  and DELIVERY_FAILURE_CONFIRM. The native issuer checks the session.
  DELIVERY_CONFIRM cannot substitute. Losing scope denies access, even if
  Orders has already stored the original receipt.
- Use `recover` with the complete original input after an unknown response.
  An unavailable or denied lookup never falls back to `confirm`. Recovery
  cannot invoke the append callbacks. Confirm checks current facts and
  lineage on both sides of the append. Retain the same physical transaction
  throughout and propagate every denial to roll back.

On an isolated two-item cohort, call `verifySuccessor` after `verifyCommand`.
Supply two independent Courier admissions. For the second failure use the
same command key across rollback, confirmation, recovery and replay.
Use history v3, completion v1 and a confirmed recipient refusal. In the
absence of a real BC-074 grant the positive lineage probe must be labeled
as using fixture failure authorization. Run `verifyMissingFailurePermission`
and exercise the real workflow's denied confirm, replay and receipt paths
separately. Stop before any Station receipt or custody transition.

## Public source and registration

`dispatch.api.DeliveryAssignments` is the owning command/current-load port.
`DeliveryAssignmentConfiguration` registers `JdbcDeliveryAssignments` under the
existing `customer & identity` profile. `DeliveryAssignmentWorkflowConfiguration`
registers the command composition. `DeliveryAssignmentLoadReads` renders every
immutable Orders label through the distinct assignment-issued proof supplied by
PR129, rather than substituting a held/Trip/receipt proof.

Activation defaults OFF. Set all three `ARGOPOST_DELIVERY_ASSIGNMENTS_*` values:
`ENABLED=true`, `POLICY_REFERENCE=M4-DELIVERY-ASSIGNMENT-LOCAL-20261206`,
`POLICY_VERSION=1`. Existing LOCAL/TEST environment, SANDBOX rollout, compatible
current-delivery source policy and actual owning physical/Orders gates are also
mandatory. Invalid requested activation fails closed. This configuration does
not provision any actor, permission, target or physical window.

V72 integrates the exact [Hoàng compatibility fragment](../identity-access/assignment-native-permissions.sql)
once, retaining the original sixteen codes and adding only assignment READ/WRITE.
It creates exactly two append-only Dispatch tables: `delivery_assignment` and
`delivery_assignment_item`. Header versions carry immutable command/receipt/audit
provenance and the complete versioned set. Runtime has SELECT/INSERT on these new
tables. The writer adds no runtime function EXECUTE. The separately approved
candidate-read supplement adds exactly one scoped read EXECUTE, described below.
Existing table/function ACL and historical migration bytes remain protected by
fresh/upgrade checks.

The original V61 Identity snapshot is reused inside the new owning trigger kernel.
It verifies the actual current Courier account/principal/environment/credential,
retains its private versions, and rechecks through commit. Private snapshot fields
are excluded from API DTOs. V70 supplies the exact current physical path, Site,
Shipment/Parcel, receiving and custody version; its complete result is retained
privately and checked again through commit. The workflow additionally composes
the original booked route, current V69 restrictions and terminal source. Missing
source or historical revision is unavailable. No missing row/NULL becomes NONE.

[Exact OpenAPI wire schema](../openapi/delivery-assignments.yaml) is validated with
the repository pinned strict configuration.

## Native HTTP

All responses use no-store. Ops uses genuine OPS admission and finite exact-Site
scope. Courier uses genuine COURIER admission and can read only its own current
assignment. Courier WRITE has no endpoint or allowed permission.

| Method and path | Request | Result |
| --- | --- | --- |
| GET `/api/v1/ops/sites/{siteId}/delivery-assignment-candidates` | Optional after/limit1..50 | Minimal current eligible Courier ID/displayName and nextAfter |
| GET `/api/v1/ops/sites/{siteId}/delivery-assignments` | Optional canonical `after` UUID and `limit` 1..50, default25 | Current summaries and nextAfter |
| GET `/api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}` | No query/body | Complete Assignment and ordered immutable labels |
| POST `/api/v1/ops/sites/{siteId}/delivery-assignments` | Idempotency-Key, JSON `{courierId,items:[{parcelId,shipmentId,custodyVersion}]}` | 201 Assignment + immutable receipt, ETag |
| POST `.../{assignmentId}/reassign` | Idempotency-Key, If-Match, JSON `{courierId}` | 200 new version + receipt, ETag |
| POST `.../{assignmentId}/revoke` | Idempotency-Key, If-Match, JSON `{}` | 200 REVOKED version + receipt, ETag |
| GET `/api/v1/courier/delivery-assignments` | Optional after/limit | Own current ASSIGNED summaries |
| GET `/api/v1/courier/delivery-assignments/{assignmentId}` | No query/body | Own complete current load and labels |

UUIDs must be canonical, nonzero. If-Match is one quoted positive safe-integer
version, for example `"2"`; a missing version returns428. Bodies reject unknown
fields, duplicate JSON keys, trailing tokens and more than64KiB. Actor/session,
authority, assignment version and replacement Parcel sets are never accepted in
reassign/revoke bodies. Request custody versions are optimistic locators and must
match the actual owning physical proof. They do not establish custody.

Failures retain400 validation,401 session,403 authority,404 absent/foreign own
resource,409 state/idempotency conflict,412 stale version and503 unavailable.
No unavailable source is represented by a successful empty assignment list.

## Current candidate discovery

The explicitly user-approved Spec014 supplement implements exactly
`dispatch.delivery_assignment_candidates(UUID,UUID,BIGINT,TEXT,UUID,UUID,INTEGER)`.
The existing Dispatch NOLOGIN owner owns its SECURITY DEFINER body with fixed
pg_catalog search_path. PUBLIC remains denied; runtime receives this one EXECUTE,
while private Identity snapshot/credential helpers remain inaccessible. No extra
role, membership, table, login, permission code or target provisioning is added.

Original native Ops account/session/security version/environment, active receiving
Station and exact finite actor SITE_READ plus DELIVERY_ASSIGNMENT_READ are mandatory.
Candidate same-Site grants and actual private V61 COURIER Identity truth are filtered
before bounded UUID-text pagination. Only ID/displayName and cursor leave SQL.
Ops staff, foreign environment, missing/expired/revoked grants and incompatible
Identity truth cannot become candidates.

`DeliveryAssignmentCandidates.list` is the single owning reader. The HTTP adapter
projects its minimal accountId to the published id field; no raw Identity truth
leaves this boundary. Native Identity population then registry locks remain held;
original resource/physical connection/thread, enabled policy, private session and
selected eligible page are checked through commit, including real grant expiry
after the public native callback closes. Empty current pages
are distinct from unavailable/forbidden. Discovery has no assignment/custody effect
and copied IDs never authorize a future command. The writer revalidates actual
current candidate truth and all physical/Orders/terminal/assignment predicates.
The assignment feature/policy remains default OFF.

## Version, replay and currentness

Create requires explicit authoritative current NONE for every exact binding.
Reassign/revoke require the expected current ASSIGNED version and the unchanged
whole set still valid at its Site, before any actual release. All header/items and
ACTIVE/NONE source revisions commit atomically. Same actor/environment/Site/key
and canonical payload replay the original receipt without another effect.
Changed payload conflicts. A historical receipt does not restore old authority.

The original synchronized writable READ_COMMITTED holder, physical connection and
thread are mandatory. Native Identity population precedes registry/physical/
Orders predicates, then terminal source, assignment Site/ID and per-Parcel source
locks in canonical UUID-text order. Public callback proofs expire. Owning private
checks survive to commit and verify the expected new assignment state rather than
requiring the intentionally replaced old NONE/current version.

## Complete-load consumers

`detail`/`courierDetail` issue a live `View` over current identity/version, Site,
assigned Courier and the entire canonical Parcel+Shipment set. List pagination
never truncates this set. `DeliveryAssignmentLoadReads` renders all labels in
bounded100-item Orders batches and denies any incomplete/reordered/foreign result.
An old Courier loses access after reassignment/revocation. Assignment-time custody
versions are observations, not proof of present release or possession.

A release consumer must first discover the requested load, then revalidate that
exact reference inside its own original native command after its physical/Orders
and terminal prefix, before issuing the assignment proof. Do not acquire later
physical/terminal locks from inside an assignment-read callback or reuse a copied
DTO/ETag as authority. Two-sided scans/confirmations, actual release/custody and
their race/rollback/receipt semantics belong to the separate owning release writer.

## Verification boundary

Scoped source/label/policy/load/HTTP and architecture tests cover exact binding,
explicit absence, latest assignment/revocation, proof expiry/substitution, full201
load batching, strict bodies and native adapter delegation. V71→V72 preservation
and the supplied native permission compatibility execute on isolated PostgreSQL.
The clean genuine Booking/two-leg/assignment fixture additionally exercises the
actual producer with native issued Ops/Courier contexts; its token verifier and
scan observations are component fixtures. None of these tests alone is genuine
Mobile acceptance or proof that shared M3/M4, release or Delivery/POD is complete.

The independently supplied strict projection regression from ca0bc6d8 is retained
against the surviving JdbcDeliveryAssignmentCandidates decoder. The overlapping
DeliveryAssignments.candidates implementation is removed. V72 embeds the exact
forward fragment once; private function invocation remains denied to runtime.


## Superseded supporting-source history

The following describes the earlier ca0 revision only. Current candidate engine is the single supplied provider integrated on19499; its adapted five strict projection identities are retained. Do not restore a competing reader from the historical paragraph.

### Candidate projection compatibility correction — Hoang support, 2026-12-06

Hoang PR133 now supports the owning unified `DeliveryAssignments.candidates`
reader from `ea9a0ca4`; the earlier standalone reader/SQL fragment is retired in
preserved Git history, not composed as a duplicate engine or extra EXECUTE.
The existing id/displayName/nextAfter wire, original callback/currentness, SQL,
V72 and native HTTP remain. A candidate-specific strict JsonMapper rejects
unknown fields at either level, missing creator properties and trailing JSON;
invalid/duplicate/unordered/oversized pages and inconsistent cursors remain
ASSIGNMENT_UNAVAILABLE, while a genuinely current empty page stays successful.

Five projection regressions are mandatory in both database CI catalogs; the
inherited case union/skips remain. Scoped verification: 34 Java/HTTP/architecture
PASS plus the affected genuine fresh Booking/two-leg/native-issued assignment PG
case PASS on its prerequisite-corrected rerun; 10 affected report guards PASS.
The first five-case run retained two strictness failures. The first combined
35-case run retained 34PASS/one missing-Web-build prerequisite failure; it is not
reported as one clean 35-case execution. Original reports and source fingerprints
are retained privately. This is source/component verification, not Mobile/shared-
target acceptance, final-head CI, merge/postmerge or parent DSP01/OPS09 DONE.
