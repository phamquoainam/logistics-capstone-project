# CUR-06 / BC-240: first incident-report producer increment

Decision: **M3-CUR06-REPORT-SOURCE-TEST-20261208**.
Disposition: **ACCEPTED SOURCE/TEST LOCAL/TEST; source implemented, scoped runtime PASS; full DoD pending**. Baseline
`2436c14a98ba1742eddadc69cfb6546a04ba2489`. Owner: Hoang / Dispatch;
consumer: Triet / CUR-06. Authenticated Owner Hoang accepted the exact bounded SOURCE/TEST delta in the current chat on 08/12/2026: “Chốt SOURCE/TEST đúng delta”. Original reviewed proposal SHA256 `2d9e7c894a9ea8b3d589f9621bdb8824fae7bc989bd374877882cc589ef37628`; [public exact proposal](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490250182). This accepts only this bounded source/test policy and authority, not target activation or missing full BC-240 policies.

## Verified obligation and existing boundary

Triet's [request on PR119](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490018910)
is verified against CUR-06 workflow3/UI01 and Spec013 BC-240. Incident reporting
is CORE, not DEFER. The actual public `LinehaulTransport.Operation` contains only
DEPART/ARRIVE; its workspace contains departure/arrival and held-Parcel facts.
No incident-report API, provider or accepted permission is supplied by those
commands. Accepted V65 transport receipts authorize exactly those two operations.
DEC-14 remains OPEN/CONFIG in the canonical decision register. Before this bounded approval, no accepted
incident-specific reason/evidence/escalation/SLA supplement was found in the
canonical contract or decision records inspected.

This proposal unblocks the smallest **report-only** producer. It does not close
full BC-240, CUR-06, M3 or the shared M0–M4 Goal. Explicit remaining obligations
are listed below. It does not change frozen PR1362436, its running CI, APK2217,
or Nam's approved one-window proposal96fb (V72–V74/43 scopes). No target, grant,
volume, READY, clock or migration activation is included.

## Accepted bounded business policy

1. A currently assigned, currently authorized native Driver may record a report
   against the exact current Trip/assignment/version. Closed report types:
   `DELAY`, `INCIDENT`, `ROUTE_CHANGE_REQUEST`.
2. Require an explicitly entered trimmed reason, 1–1000 Unicode characters,
   without control characters. No sample/default reason. The UI identifies this
   as the Driver's declaration, not a verified accident, GPS observation, ETA,
   or proof that any route actually changed. Do not log free text in diagnostics.
3. The minimum evidence for this increment is the **actual server-bound Trip
   observation**: Trip/assignment/version, immutable Manifest/Seal references,
   current lifecycle state and existing handover/departure/arrival references
   when actually present. A missing reference is allowed only after the owning
   source was successfully checked; unavailable source fails closed. The report
   reason remains a declaration, never manufactured sensor/photo evidence.
4. No media upload, attachment URI, POD reuse, new AV/storage/retention policy or
   caller-supplied evidence/actor/time is accepted. Physical-photo evidence and
   external evidence policy remain explicit BC-240 decision work.
5. Proposed new-report states: ASSIGNED, HANDOVER_CONFIRMED, IN_TRANSIT,
   ARRIVED, RECEIVING. Fully RECEIVED is closed to new reports. Existing report
   history remains readable under current authority after closure. Reports never
   block/authorize departure, arrival, Receiving or Release by themselves.
6. A route-change **request** records no actual route change or authorization.
   No custody, Trip state/version, assignment, manifest, Booking/price, financial,
   Recipient/POD/Delivered, Shipment Tracking or Notification mutation follows.
7. A persisted report becomes visible in a separate exact-site Operations report
   inbox at the Trip's actual origin/destination. This proves availability to
   authorized Ops readers, **not** delivered notification, accepted escalation,
   acknowledgment or resolution. Those statuses must not be fabricated.
8. No invented SLA duration, deadline or severity routing. This first output
   explicitly reports `handlingPolicyStatus=NOT_CONFIGURED`; the UI says the
   report was recorded and does not promise an acknowledgment deadline.
   This is an unresolved full-task obligation, not a waiver or DEFER decision.
9. Retain append-only report/receipt/audit metadata with the existing operational
   history; no delete, expiry job or silent history rewrite in this increment.

## Exact accepted authority delta — SOURCE/TEST LOCAL/TEST only

Two accepted finite site permissions, provisionable only through existing SYSTEM IAM:

| Subject | Accepted action | Required existing/current checks |
|---|---|---|
| Native COURIER | `LINEHAUL_INCIDENT_REPORT` | SITE_READ + LINEHAUL_TRIP_READ + this action at BOTH exact Trip ends; current admitted credential/session/environment and current assignment to this Driver |
| Native OPERATIONS | `TRANSFER_INCIDENT_READ` | SITE_READ + this action at the selected exact origin/destination; no regional/global or implicit Admin/SYSTEM read |

The Courier action includes only its current-Trip **own-authored** report history,
report creation and own original-key recovery. It does not disclose another
Driver's free-text report. Operations readers may read the report declarations
and minimal reporter account ID/time for their selected Trip end; no email,
contact, customer/recipient, coordinates or unrelated Staff directory.

Use current principal-purpose restrictions, two-site finite grants, environment
gates and Native admission. No reuse of LINEHAUL_TRANSPORT as report-write
authority. No new purpose, account, login, role, membership, Identity issuer,
private-table Runtime DML, direct sequence access or Production access. Default
OFF; not enabled by any existing handover/transport/receiving flag.

Exactly **one new private Dispatch append-only table**
`dispatch.linehaul_incident_report`, owned by the existing Dispatch NOLOGIN
owner. Store server-issued report ID, per-Trip report sequence, exact Trip and
assignment snapshot, report type/reason, original actor/session/environment/key,
server time, server-observed evidence references, receipt/audit references and
policy version. Unique actor/environment/original-key; unique Trip/report-sequence.
Reuse existing receipt/audit engines; only additive closed operation/permission
constraints and existing IAM/site-capability allowlists change as required.
No alteration of historical applied SQL or other domain facts.

Exactly **three accepted Runtime EXECUTEs**, all existing Native session-bound:

```text
dispatch.linehaul_incident_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB)
dispatch.linehaul_incident_courier_report(UUID,UUID,BIGINT,TEXT,UUID,UUID,JSONB)
dispatch.linehaul_incident_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)
```

Only closed modes TRIP / COMMAND for Courier read; SITE / TRIP / REPORT for Ops
read. The report function has exactly one operation, REPORT. PUBLIC EXECUTE and
Runtime table access remain denied. Reuse existing private Identity session and
scope bridges; no new cross-owner bridge or privilege. If those bridges prove
insufficient, stop and expose the concrete delta rather than silently add one.

V75 is now reserved for this Owner-accepted SOURCE/TEST delta after an actual 15-open-PR HEAD migration inventory (maxV74). Nam acknowledged no collision on [PR119](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490250506), 07/12 17:39Z. The earlier proposal-stage non-reservation wording is superseded. This is source coordination only: no target application or change to the separately approved Nam V72–V74/43scope activation/window.

## Accepted wire and public API seam

Closed `/api/v1` JSON, current Native Bearer admission, no-store/security headers.
Body limit16KiB. Canonical nonzero lowercase UUIDs, positive JS-safe versions.

| Method/path | Input / output |
|---|---|
| POST `/api/v1/courier/trips/{tripId}/incidents` | original UUID Idempotency-Key; If-Match `"iN"` = current Trip version; body `{assignmentId,assignmentVersion,type,reason}`; first201/replay200 `{report,receipt}` |
| GET `/api/v1/courier/trips/{tripId}/incidents` | `afterSequence?,limit?` (1–50); own current-Trip report history, scoped before paging |
| GET `/api/v1/courier/incident-commands/{originalKey}` | own original result/receipt after current Trip/assignment/site authorization; unknown/foreign cannot return a success or empty attestation |
| GET `/api/v1/ops/sites/{siteId}/linehaul-incidents` | bounded site inbox, `tripId?,after?,limit?`; authorized before count/paging; snapshot pagination, not a committed-event feed |
| GET `/api/v1/ops/sites/{siteId}/linehaul-incidents/{reportId}` | exact authorized immutable report and server-observed references |

Application port `dispatch.api.LinehaulIncidentReports` has separate
`courierContexts`, `courierHistory`, `report`, `recover`, `opsHistory`, `opsDetail` entrypoints. Issued
views are callback-only, bound to the original admitted physical transaction,
Connection/thread/actor/session and current policy. Workflow composes public
ports; no cross-module `internal` import or second Operations engine.

### Minimal current own-Trip context (additive source/test read projection)

`GET /api/v1/courier/incident-trip-contexts?view=INCIDENT_CONTEXT_1&limit=25`
accepts only the required exact view, optional server-issued `after` UUID cursor
and limit1–50. `LinehaulIncidentReports.courierContexts` returns a callback-only
`ContextPage`: schema `LINEHAUL_INCIDENT_CONTEXT_PAGE_1`, `availability=AVAILABLE`,
`items`, nullable `nextAfter`. Each exact `LINEHAUL_INCIDENT_CONTEXT_1` item has
`tripId`, `tripCode`, `tripVersion`, `lifecycleState`, `driverId`, `assignmentId`,
`assignmentVersion`, `originSiteId`, `destinationSiteId`, `manifestId`,
`manifestVersion`, `sealId`. No report/receipt/history-v1 fields change.

This reuses the **existing accepted** V66 Handover `LIST` read projection via
`courier_linehaul_handover_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB)`; it is NOT a
fourth new Runtime EXECUTE. That existing mode enumerates current own assignments
through all six states, including RECEIVED, with current SITE_READ/TRIP_READ at
both ends. Do not use Courier Handover DETAIL (possession/state restricted),
Planning ASSIGNED-only LIST/label enrichment, or Transport's stronger action.
The adapter additionally invokes the accepted V75 incident `TRIP` read for every
candidate, checking REPORT at both ends even with **zero** historical reports.
No new DB mode/function/permission/grant/table/bridge; historical SQL and exact
three-report-function delta remain unchanged. The report configuration alone
controls this read; Handover and Transport flags may remain OFF.

Current admission and complete existing-list/history fingerprints are checked
on the same READ COMMITTED physical connection in the callback and through
commit. A denied candidate fails the page403, never filtered into a false empty
result. 401/403/503 propagate. Empty AVAILABLE means a checked page in the
current scoped own-Trip source, **never** parcel NONE/CLEAR/ELIGIBLE. UUID keyset
pages are bounded reads, not a cross-page snapshot. Consumer retry must freshly
locate the exact Trip/current assignment, follow returned cursors and fail closed
when missing/unavailable/stale or its page budget is exhausted; retain the
original key/input/version. Report creation still rechecks live assignment,
version and state through commit. Never take current Trip version from a report.
No labels, parcel list, reporter free text, Staff directory, physical side effects
or extra Transport grants are exposed by this context wire.

### Trip-specific full-main-JAR Source/Test Host

`LinehaulIncidentNativeHttpsRuntime` and `LinehaulIncidentNativeHttpsHost` are
**test-classpath only**. They reuse the existing TLS preparation, packaged-JAR
launcher and genuine Booking → Intake → Seal → Planning fixture. They do not
reuse a Delivery assignment reference/two-Parcel Host shape, inject App Trip data,
create a duplicate business engine or apply V75 into a named/shared target.

The default `verify` consumer executed on source
`049917cf00208bcab2abba53493f8f96a8a327a2`: actual BackendApplication/JarLauncher,
2,276 main class/resource entries byte-compared, no test-class/provider injection;
JAR SHA256 `b43e5b35b430482b73bd037793a09fa871a12b4bda518b64cde8ffbd501d1c54`
(73,528,517 bytes), helper SHA256
`7f556d1a81ef697d169f5e1e6527eb5bd3b4cd18a989b6cbefae2bb267a3c0c7`.
Actual HTTPS Native login/context200, unauthenticated401, disabled Transport503,
report201, own history, same original-key report/receipt recovery, logout204 and
token401 PASS. Owning PG verifies current actor/Trip/assignment, corresponding
report/receipt/audit counts and unchanged physical/commercial snapshots. The
current Courier has **zero** Handover/Transport actions and exactly six finite
SITE_READ/TRIP_READ/REPORT prerequisites across its two ends. Initial fixture is
ASSIGNED; this is not an installed Native or every-state minimum-role UI claim.

Full application retains the **existing accepted M0 composition gates** for
Admin/Network/Operations/Planning/Coverage; Handover and Transport flags remain
OFF. These flags do not replace actor authority or add runtime grants. The first
standalone attempt was rejected before PG allocation because the JVM lacked the
explicit Task-C profile flag. The next exposed missing M0 gates before readiness.
Both failures/cleanup are retained; only the test runner/settings were corrected,
without changing a guard, product code, authorization, assertion or timeout.
Final safe proof `incident-trip-host-full-jar-qualified-safe.json` SHA256
`92e30cfb1861929a235301b6bac07b7046dc8883c1b3c462712780502fc942c6`;
credential audit, CLOSED descriptor/private-material removal and actual absence
of the exact owned PG container/volume PASS. No shared19443/5743/window action.

**SDK call and preparation:** build the real main JAR/test classes with the
existing `testcontainers-postgres` profile and qualified locked dependencies.
Use `CourierNativeHttpsPreparation` with the existing
`test.pod.full-application=true`, `test.pod.full-application-jar` and private
`TASK_C_PRIVATE_DIRECTORY`/`TASK_C_EXECUTION_ID` conventions. A standalone parent
JVM explicitly receives `task.c.enabled=true` from that accepted profile, with
all existing immutable-image/Ryuk/checks/reuse/ownership guards retained.
`LinehaulIncidentNativeHttpsRuntime verify` performs the bounded HTTP/PG
Source/Test verification; it does **not** attest Native UI behavior.

For a real Native consumer, prepare the exact Source/Test certificate/origin,
source/JAR/helper/APK binding **before creating the cohort or starting finite
leases**, then supply `test.pod.native-host-prepared` and a public no-argument
Consumer class in the owning test package implementing
`LinehaulIncidentNativeHttpsHost.Consumer`. Pass that class name instead of
`verify`. This is the existing Source/Test trust model, not a change to the
shared-target CA/leaf, Main/Release/Metro or Nam's frozen APK/window.

The synchronous callback exposes only `origin()`, `publicDescriptor()`,
`publicCertificate()`, actual owning-HTTP readiness `context()`, redacted
`credentials()` and `requireCurrent()`. It supplies no permission issuer or DB
handle. Context is for assertions/navigation identification; the real App must
still discover its Trip via the real context API. Keep credentials/token and
operator artifacts private; never put them in GitHub comments/logs. Callback
metadata/credentials cannot escape to another thread or survive process/close.
Consumer must honor the descriptor's fixed original deadline and return for
cleanup; it must not clear existing app data/cohorts/journals to force a result.

The deadline is the **earliest actual expiry of all six original prerequisites**,
bounded by the prepared certificate; no lease renewal. PREPARED source/JAR/helper
bindings and one-shot consumption are checked before cohort use. On return the
owner verifies genuine report/receipt/audit/unchanged physical facts, revokes its
two test REPORT grants and closes only its owned disposable fixture. Closed
TLS preparations cannot be reused. New Source/Test preparation is not a named
shared physical window or part of Nam's43scope/96fb activation.

Native independent App entry, actual report/history/recovery/unknown404 retry,
privacy/currentness and installed Android artifacts remain the owning consumer's
next acceptance. Full CUR-06/BC240 handling-r2, shared M3/M4 acceptance, current
required CI, legal merge and postmerge remain open. No task is DONE from this
Source/Test Host proof.

Report DTO: `schemaVersion=LINEHAUL_INCIDENT_REPORT_1`, `reportId`,
`tripId`, `tripVersionAtReport`, `assignmentId`, `assignmentVersion`,
`reportSequence`, `type`, `reason`, `declarationKind=DRIVER_REPORTED`,
`reporterAccountId`, `reportedAt`, `evidence` (server-observed refs only),
`handlingPolicyStatus=NOT_CONFIGURED`. Reuse the canonical receipt envelope;
operation ID is distinct from report ID and original key.

Errors: existing validation400/session401/action403/resource404,
stale-precondition412, state/idempotency-conflict409 and source-unavailable503.
Require If-Match: the existing canonical header parser returns428 when missing and400 when malformed; unknown fields/body facts rejected. Do not
disclose foreign Trip/report IDs or free text in denial/receipt/error logs.

## Transaction/currentness and recovery

Reauthenticate and validate current purpose, credential/security version,
environment, both exact sites and current assignment inside the same real
transaction. Acquire existing canonical Trip lock before checking new-report
version/state and allocating its per-Trip report sequence; do not update Trip
version or custody for a report. Keep the existing physical/Orders lock order.

After current authorization, same original actor/environment/key and identical
canonical input replays the original committed report/receipt even if the Trip
version later advanced; changed input conflicts. A lost response remains pending
and reconciles the original key before any retry, not a fresh report/key. Current
reassignment, revoke, actual expiry or changed scope still denies replay/read.
Current authority and original snapshot/expected-NEW report proof are rechecked
through commit; report/receipt/audit append either all commit once or roll back.

Per-Trip history sequence allocation is serialized by the same Trip lock through
commit; a concurrent reader cannot skip an uncommitted earlier report sequence.
Site inbox is a bounded snapshot UI query only, never advertised as a lifecycle
publication cursor or Customer/Notification source. No I/O or arbitrary evidence
inspection inside the transaction.

## Required consumer acceptance for this increment

The following are **accepted contract fixtures, NOT executed test results**.
`R/C/A` mean new report / existing-engine command receipt / audit rows. All
non-report Trip/assignment/manifest/custody/Orders/financial tables retain the
exact before snapshot. Each scenario starts from an isolated legitimate fixture
or its explicitly committed previous report; no shared cohort is modified.

| Fixture | Controlled before / operation | Expected HTTP and exact durable delta |
|---|---|---|
| IR01 | Current Driver, both sites/all actions, IN_TRANSIT/current versions, original new key | 201; R/C/A +1/+1/+1, immutable server evidence equals the source, handling policy NOT_CONFIGURED |
| IR02 | IR01 committed, same original key/input; Trip version advances legitimately while current assignment/authority remains | 200 replay or GET200 original result; R/C/A +0/+0/+0; original report and observation unchanged |
| IR03 | IR01 committed, same key/different reason or assignment input | 409 IDEMPOTENCY_CONFLICT; R/C/A +0/+0/+0 |
| IR04 | Missing new report action at either end; independently current admission otherwise valid | 403; R/C/A +0/+0/+0; no private report/receipt disclosure |
| IR05 | Trip assigned to a different Driver, or own report key after assignment leaves this Driver | 404; R/C/A +0/+0/+0; no foreign existence/content disclosure |
| IR06 | Same Driver still assigned but stale expected Trip or assignment version | 412; R/C/A +0/+0/+0 |
| IR07 | Fully RECEIVED before a fresh report, otherwise authorized | 409 STATE_CONFLICT; R/C/A +0/+0/+0; existing own history remains readable |
| IR08 | Successfully checked current Trip/history, no own reports | GET200 empty items/total0; no new rows; source unavailable or provider absent instead503, never fake empty |
| IR09 | Report insertion followed by forced audit failure inside transaction | No success; full transaction rollback R/C/A +0/+0/+0, no leaked receipt/result |
| IR10 | Two same-key/input writers; separate changed-scope/reassignment/actual-expiry-before-commit cases | At most one complete R/C/A triplet for the former; no commit for the denied latter; never partial/double effect |
| IR11 | Authorized Ops origin/destination reader vs unrelated site or missing new read action | Exact same persisted report ID/server evidence for authorized reader; foreign404 or missing-action403, no data/row change |
| IR12 | Missing header/unknown body field/caller timestamp/photo URI/control-character or oversized reason | Missing If-Match428; other invalid wire400; R/C/A +0/+0/+0; no raw reason/identity in diagnostic error |

- Genuine current Driver creates a report; Native reload/original-key recovery,
  exact-site Ops inbox and read-only PG show the same report ID/actor/server time,
  Trip/assignment/version/Manifest/Seal references; no business/custody changes.
- Empty source-ready history is verified empty; unavailable/missing provider is
  unavailable. Foreign site/Driver/report, missing action, stale assignment,
  changed Trip, revoked session/credential, actual lease expiry and default-OFF
  deny without private data, report, receipt or audit leakage.
- Same-key replay once; changed payload conflict; concurrent report/currentness
  races; reassignment/expiry between callback and commit; late receipt/audit error
  rolls back everything; original-key ambiguity/reload uses the original result.
- Explicit reason validation and user declaration label, real loading/empty/error/
  forbidden/pending/recovery states, private clearing on account/resource changes.
- Never auto-create a report from a timer/scan fixture; never call recorded report
  delivered notification, resolved incident, accepted reroute, physical evidence,
  SLA compliance, custody transfer, Delivered or full BC-240 acceptance.

Full applicable automated tests, exact final-head required CI, genuine authorized
Web/Native/API/PG, legal merge/postmerge and Task Directory synchronization remain.
No current2436 checks or APK2217 qualify future changed incident source/client.

## Explicit remaining full BC-240 / CUR-06 work

Owner policy must still define reason/evidence extensions, severity, receiving
Operations authority, acknowledgment/resolution states, escalation recipient and
delivery/ack evidence, actual SLA clocks/deadlines/breach handling and any actual
route-change approval. The first report-only increment is insufficient for those
obligations. They remain mandatory CORE / POLICY_DEPENDENT, not removed, waived,
renamed DONE, or silently deferred beyond the Goal. Only affected incident work
waits on those decisions; currently approved2436 acceptance preparation continues.

Approval granted here is only the exact bounded first increment above, not
those unspecified future policies or any target activation. This is required by
[AGENTS8.1](https://github.com/phamquoainam/logistics-capstone-project/blob/2436c14a98ba1742eddadc69cfb6546a04ba2489/AGENTS.md#81-chất-lượng-implementation-và-quyền-kích-hoạt-môi-trường)
and Goal11: ordinary implementation autonomy does not add business actions, DB
ACL or disclosure authority. The authenticated Owner reply above accepts this bounded delta; a technical ACK alone does not authorize any further change.


## Typed contract slice

`dispatch.api.LinehaulIncidentReports` and [incident-report.schema.json](incident-report.schema.json)
freeze the typed callback boundary and closed wire shapes. The public API compiled with
11ArchitectureTests PASS/0skip and34actual Ajv8.20 closed-wire fixtures PASS; input hashes
remained unchanged. This is CONTRACT_READY only. The schema is a contract,
not an executed producer. Native `LinehaulTransport` remains DEPART/ARRIVE only.
The new policy/provider/HTTP/SQL will be published as SOURCE_READY only after their
actual scoped verification; no consumer should treat absence as an empty history.


## Implementation handoff — source/test, 08/12/2026

The implemented port/JDBC/native HTTP handlers and V75 now accompany this contract
on `feature/ops-07-incident-report`. [OpenAPI](../openapi/linehaul-incident-reports.yaml)
has five operations on four distinct paths and references the versioned schema.
Ops readonly inbox source is `/ops/linehaul-incidents`. The existing
[PR119 handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490250182)
publishes the exact source SHA and current scoped evidence; it is not an authority
receipt. The owning PG18 component passed same-record declaration/history/replay,
finite expiry after INSERT, rollback, same-key race, lifecycle binding/closed-trip
and cross-command key conflict while preserving custody/Booking/Pricing/Finance.
DefaultOFF, physical/native context and the exact2/1/3 authority limit are unchanged.
Missing If-Match uses existing canonical428; malformed input400. Server operationId,
reportId and client original key are distinct. No media/SLA/escalation/reroute
approval or live target readiness is implied. Actual consumer/runtime/CI/legalmerge/
postmerge and remaining mandatory cases continue; full CUR-06 is not DONE.

Final affected source batch:20PASS/0skip/source unchanged (11Architecture,2configuration,4HTTP,2actual historical-upgrade cases and1fresh PG18 cold start). The preceding final report/conflict batch3PASS/0skip remains separately bound. No shared target/window or new-head CI result is implied.


## Genuine owned HTTPS/Native API/Ops browser verification — 08/12/2026

The owning same-record PG18 lifecycle case now includes real Spring Native JWT
login/report/replay/recovery and the actual Operations Web inbox over strict
loopback HTTPS. Four tests PASS/0skip with source unchanged: the owning cohort
and three existing production operational-guard tests. Browser report:1PASS,
0failed/errors; desktop1280/mobile-Web390 screenshots inspected. Native HTTP
creates the fourth declaration against actual ARRIVED facts; partial RECEIVING
creates the fifth without custody/business changes. Fully RECEIVED retains all
five reports/original-key recovery while rejecting a fresh declaration.

The real Ops request exposed a production routing gap: approved incident GET
paths were absent from ProductionOperationalGuard. Add exactly the two existing
readonly paths; preserve purpose/session/scope checks and all negative paths.
The browser verifies actual login/navigation/site+Trip filter/detail/reload,
wrong-site403, missing-report404, unknown-filter400, wrong-purpose401, no browser
token storage, actual disabled-source503 clearing (never fake empty), and logout.
Existing Design System styles now apply at desktop and narrow Web widths.

Evidence: private transfer-focused-06069f32b92043cc8e71c96104b69ce6,
incident-http-browser-qualified-safe.json; exact source SHA in the existing
[PR119 handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490250182).
The earlier real403 failure and final Receiving count4-vs5 assertion failure
remain retained, superseded only for these affected cases. Owned PG18 lifecycle
stop/absence verified; transient private credentials/key removed. No API
interception, fake business writes, timeout extension or required-CI bypass.

This is SOURCE/TEST isolated runtime, not installed Android/camera or shared
19443/5743 acceptance. ASSIGNED/reassignment/revocation cases, actual consumer
ACK_INTEGRATED, exact new-head required CI, legal merge/postmerge and full BC240
policies remain. V75 stays outside Nam96fb; no target/grant/flag/window/renewal.


## Assignment isolation and canonical revoke regression — 08/12/2026

`IdentityGrantApplicationTests#linehaulIncidentAssignmentLossAndRevocationKeepDeclarationsPrivate`
PASS231.962s/0skip/source unchanged on a separate genuine pre-Handover PG18
Booking/Intake/Sort/Seal/ASSIGNED cohort. ASSIGNED declarations carry successfully
checked absent Handover/DEPART/ARRIVE references. Genuine current-leg REASSIGN
makes old Driver history/report/recovery404; new Driver's checked own-history0
excludes the previous assignment. Stale assignment412; authorized Ops retains
original declarations. Returning the same account under another assignment
cannot recover its old reports. Current assignment report succeeds; exact final
report/receipt/audit counts4/4/4 and all sealed cargo/custody/Booking/Pricing/Finance
hashes are unchanged.

Two independent Native actor transactions verify actual pg_blocking_pids:
reassignment waits on the reporter's owning Native/command locks through report
commit, then legitimately reassigns; its observed waiting PID is checked inside
the admitted Ops callback. Do not claim an impossible nested Native transaction
or specifically a Trip-row lock when admission itself is the earlier gate.
Existing transaction-purpose ownership denies nested Courier->Ops callbacks and
rolls back the staged report. No production lock, issuer or timeout was changed.
Genuine SYSTEM IAM report-action revoke invalidates the old Native session;
fresh admission without the action cannot history/report/recover (403). Ops
READ revoke similarly invalidates its session and fresh read403. No direct
fixture scope/Trip/custody writes are used.

Private qualification: incident-assignment-qualified-safe.json / cohort
transfer-focused-03747e03f05b45939011a299739ddfea. Earlier two harness failures
(nested Native admission; observing after an admission lock) remain retained,
not product regressions or weakened assertions. Owned five-stage PG lifecycle
cleanup verified. One additive required PG method preserves all old IDs:
expected PG2062PASS+5allowed/2067; H21378PASS+17allowed/1395 unchanged. Two affected
inventory guard methods PASS1.622s; not a new full guard-suite or CI claim.

Nam actually ACK_RECEIVED exact6c06814 via existing PR1197490250506; attributed
source/readback and producer-reported evidence, not ACK_INTEGRATED/Native shared
runtime. No Orders/Tracking/Notice delta is needed for this increment. Current
source SHA/feature PR/required checks are published through the existing handoff.
Remaining: exact feature-head required CI, Triet consumer verification, installed
Android/shared acceptance, legal merge/postmerge and mandatory full BC240 policy
work. Nam96fb remains approved-unconsumed/frozen2436/APK2217/V72-V74; V75 stays
outside it. Hoang5743 CLOSED/0reserved; no target/grant/window/renewal.


### Initial feature CI metadata correction — 08/12/2026

PR138 first exactbb5e80bd CI is retained as FAILED, not substituted by2436 or
scoped tests. Guard ran279/273PASS/6FAIL: six unchanged inventory assertions
still pinned566 IdentityGrantApplication methods after the additive567th case.
Backend matrix failed its prerequisite before product tests; no backend suite
PASS is implied. Update exactly those six finite assertions to567, preserving
all method identities/skip rules and every business/security assertion.

Portable47912245403 cold-start artifact16099973358/digest5f18e38f proves all five
services healthy, actual72 successful migrations with exact source script names,
strict headers/operator boundary/no automatic accounts. Every existing predicate
passes except verifier's stale explicit71 pin; update to72 for additiveV75.
Evaluating the unchanged remaining predicate against that captured actual catalog
passes with72; this is diagnostic replay, not a fresh Compose/restart/browser
run. Eight affected inventory guard methods PASS0.940s. Full new-head CI remains
mandatory; no workflow/timeout/authority/migration SQL changes or old-run retry.
Hosted Mobile exactbb remains independently content-qualified113tests/13files,
29trust cases/Hermes642modules, scoped tobb, not installed Android/shared acceptance.


<a id="incident-minimum-role-lifecycle-20261208"></a>
## Minimum report authority across the committed lifecycle — 08/12/2026

The strengthened existing owning PG lifecycle case now runs its report work at
HANDOVER_CONFIRMED, IN_TRANSIT, ARRIVED, RECEIVING and RECEIVED with **zero active
LINEHAUL_HANDOVER/LINEHAUL_TRANSPORT actions and exactly six SITE_READ /
LINEHAUL_TRIP_READ / LINEHAUL_INCIDENT_REPORT prerequisites at the two ends**.
This supplements the earlier minimal-role ASSIGNED proof; no new permission,
function/mode/EXECUTE, migration, main code or named-target activation is added.

The disposable fixture uses genuine existing Workforce revoke/grant commands.
A pre-revoke Native admission must fail SESSION_INVALID; a real fresh
IdentitySessions login supplies the next component-verifier claims. Transport
DETAIL still denies AUTHORITY_REQUIRED. Existing declaration, history, original
key recovery after actual fixture lifecycle advancement, replay, concurrency,
audit rollback and closed-trip assertions run inside this minimal authority.
The fixture then restores physical actions with their exact original expiry,
without renewing it, and refreshes the physical fixture's real admission before
its next existing transition. The old assertions remain, including the
cross-command Transport key collision tested after physical authority returns.

Actual focused run `transfer-focused-fd15d907699c4493a2627203a1356407`: **3 owning
PG cases PASS / 0 skip**, source unchanged during execution. The five observed
report deltas are 1/1/2/1/0; received-trip history/recovery remains readable while
a fresh declaration is denied. The ARRIVED window includes the existing real
Spring Native HTTPS/JWT and actual Operations browser case, now also with the
minimum six Courier prerequisites. Credential audit PASS; five strict owned
Identity lifecycle records and actual PG/Ryuk/volume/run-label absence PASS.
The full three-suite CI cleanup audit is not relabelled as a focused-run audit.
Safe proof SHA256 `23e3688edf53541a7a73a05f57a2a14cc3b71c4f3c3753084796da333808ca80`.
Physical observations and the fixture Native verifier remain component inputs:
this is **not installed Android or full-main-JAR every-state acceptance**.
The separate verified049/b43e5b35 full-main-JAR Host remains initially ASSIGNED.

Normal merge `a9a62f60074c4ff4b21eef38e8cbb34cf83cd2e8` consumes Triet's exact
`02b732b56c9d92fa21e8d4676b5ea981d52e5437` report-only App/context/retry output.
Own whole150/14 Mobile, lint and types PASS / 0 fail or skip; all135 earlier test
identities and13 other test files are retained. Two prior incident bodies follow
the explicit entry/reader; the scalar decoder remains byte-identical. Own proof
SHA256 `c3dca29ed6c5f3372be3d58a2dd406493a260f56607cd44849fb602ddb9e3115`.
Owning02b Hermes649 evidence is reused at the identical Mobile tree, not claimed
as a new export or APK. Keep pre-cohort Native SDK/artifacts explicitly pinned:
adopting these fixture changes changes helper hashes; never relabel a descriptor
or APK from an earlier helper. Existing frozen02b preparation may proceed with
its unchanged producer API/main JAR and original binding.

Exact **ba2** six checks are independently content-qualified, including PG2064
PASS +5 exact allowed skips /2069 identities,8Foundation, artifact16148930476,
ZIP SHA256 `ac70b3f4601029a935948fa836a9de2c45afb3c6fa4b7aa0bb8b059211eb591a`.
This qualifies ba2 only, **not the stronger fixture bodies or newly integrated
Mobile batch**; the final published HEAD needs its own required CI. No installed
Native/shared M0–M4, legal merge/postmerge or full BC240/handling-r2 closure is
implied. [Current source, scoped ACK and remaining acceptance](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7498264659).


<a id="owning-ops-sdk-20261208"></a>
### Same-record full-main-JAR Ops acceptance — 8 December

The owning Source/Test SDK now provisions only the accepted origin
TRANSFER_INCIDENT_READ action for its existing upstream Ops actor, reusing
SITE_READ. Both Ops and Driver prerequisites retain their original expiry;
the deadline is the earliest relevant expiry, bounded by the existing
certificate. Driver authority remains exactly six report prerequisites and no
Handover/Transport actions. All temporary additions are revoked in owning
cleanup. Native Host.Consumer, product API, SQL, Runtime EXECUTEs and default-off
policy are unchanged.

After the real Native consumer returns, the owner reads the actual report IDs
from the same PostgreSQL fixture and verifies Ops list/detail/reload through the
same real BackendApplication/JarLauncher. Backend is API-only; the test Web tier
serves built Ops assets and transparently relays only existing Ops reads/auth,
using the same owned Source/Test leaf/key and strict upstream TLS. Its separate
loopback Web origin is configured as the existing browser origin; the Native
origin is unchanged. No business response is fulfilled, report created by the
browser, issuer added or client TLS validation relaxed. The new frontend
lifetime is bounded by the original deadline and closes before the Host.

Actual runtime source **9e72e5ed10b1d235e5f4239830ec5330ef3a8312**:
one real Native-JWT HTTP report, original receipt/history/logout and exact
same-record Ops browser list/detail/reload PASS. Foreign-site/missing-report/
malformed-query denials, desktop/390px browser views, owning report/receipt/audit
actor/current-assignment counts and unchanged physical/commercial snapshots
PASS. The packaged JAR remains
b43e5b35b430482b73bd037793a09fa871a12b4bda518b64cde8ffbd501d1c54
(73,528,517 bytes), all2,276 main entries byte-compared and no test providers.
Helper fingerprint is
85c6d83b6eddf98884105902999cfcb9d5c323c550f4bf27a0522c2f06955be6.
Strict focused five-stage lifecycle, actual PG/Ryuk/volume/run-label absence,
private input/keystore/handle/settings removal, process cleanup and captured
Native/Ops credential audit PASS. Safe proof
incident-owning-ops-sdk-qualified-safe.json SHA256
ffd3b963e1621cb80e1c96d345bd26b5cef52aba16c30c2cf3c9377a98cf9182.

The19 binding/architecture cases retain all18 prior identities and add a real
TLS/asset/traversal/foreign-namespace/write-denial/closure regression. Four
affected inventory guards PASS; future exact-head H2/PG counts are1381/2065,
with existing17/5 skips unchanged. Frozen public42's full six-check proof
(2064+5 PG) is retained and does not qualify this SDK revision.

Retained failures:30d upstream Ops reload failed at its original12s assertion;
cause remains OPEN. Later unchanged-boundary upstream runs passed with actual
refresh/me/sites200; no product fix or timeout increase is claimed.518 then
exposed the missing Web tier through real404 at /ops/login. Initial frontend
component18/19 exposed a client-only SSLContext used as a server; existing-key
server key managers corrected this, with19/19 thereafter. Both failed JAR runs'
owned cleanup/privacy audits PASS; their evidence is retained.

Build the existing Customer Web assets and have the pinned browser/Node
toolchain ready before starting a cohort or finite lease. Prepare a fresh
source/JAR/helper/certificate/APK tuple for the new helper; do not mutate or
retag a pinned02b/e744/7f556 preparation. Compatible Mobile source evidence can
be reused, but installed artifacts retain their actual source/bindings.

This run used the default HTTP consumer, not installed Android. Initial state
is ASSIGNED, not every-state Native acceptance; genuine same-target M3/M4,
handling-r2/full CUR-06, current required CI, legal merge and postmerge remain.
No named5743/19443 target/window was opened by this increment.


<a id="native6b-logo-correction-20261208"></a>
### Installed Native consumer and bounded logo correction — 8 December

Triet's [actual installed Native handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7510358922)
consumes exact6b9ab6054e98914a3695ea722ca2e219b3f0ded1/helper85c6d83b,
APKd99553f8/JAR e744fd7d/leaf e6605ac3. Owning executiona717e5d2 finished16:19:14Z:
App login/current minimum-role Driver, independent report declaration, history,
force-stop/restart and logout passed, followed by owning SDK same-report Ops
browser/PG. One report/receipt/audit and unchanged physical/commercial facts are
owning-verified, not a second Hoang private-artifact download or device run.
Safe owning aggregate9d437d0d7278eed38c4d636cb313eb606092b12405024d13f9eef3283b7e84d8;
[scoped ACK](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7513403774).
Actual listener removal did not produce pending; original-key interruption/recovery
and further Native denials remain unaccepted. This closes the missing actual
Native core report consumer, not fullCUR06/sharedM3M4/legalmerge/postmerge.

The test Web tier omitted the real InternalShell primary logo. The smallest
correction admits GET only for `/media/argopost-logo-primary.png`, returns exact
bytes with deterministic image/png, and retains existing realpath/traversal,
verb/namespace, TLS, deadline and no-store/nosniff guards. The existing test
identity now checks logo bytes/MIME/headers plus private/missing/traversal/POST
media denials; no test identity, old assertion or timeout was removed. Causal
unchanged-host RED7PASS/1FAIL (expected200/actual404), corrected focused
19PASS/0skip/source unchanged. Safe prooffb3191a3ecf45306733603c9cdebd7a59ed8cb7a63873dc4b61fcb727ae0870d. No main/API/SQL/Mobile/business
asset or Runtime authority change. New compiled helper is0ef2700d5b65274b6bf61463a02c1714123c7069653bc5d3d4b8f8bd9a4102cf; any future
preparation adopting it must bind its actual source/helper/cert/APK before cohort,
without retagging or replaying the completed6b execution. New final-head required
CI and visual/runtime binding remain distinct from this focused TLS regression.

Nam's [57f cleanup/checkpoint](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7523586060)
reports43revoke/0temporary grant-session-refresh-liveSession, twoCouriers disabled,
flags restored/handles closed/reservation released. Original cohorts reached
Final Receiving; freshPersonal+Business reached Hub Receiving. FreshPersonal has
Hub Sorting and an empty Manifest Draft, not items/Seal; freshBusiness HubSortSeal
is unfinished. Preserve committed operations. The HubDraft timeout's exact UI
substep remains unknown and Nam is adding diagnostics/resume; no producer contract
or permission mismatch is established. No new target/window authority follows.


### 9 December — compatible current-custody stream, pre-full-CI checkpoint

Normal integration b7f5c508 retains both published75report and74.1 Manifest
correction bytes, plus Nam baa exact latest-count correction.73scripts,
569IdentityGrant methods,2067PGPASS+5allowed are reviewed expectations; the
new exact-head requiredCI is still mandatory. Same tested tree4PGPASS and
19SDK/Architecture+12inventoryguards do not replace shared Native acceptance.
Actual freshly compiled `CourierNativeOpsWebHost` SHA256 is
`3bb0034d7cf6e855bf1a5d02004b6aa98388575593bc51ff991660e5f524279f`;
record it in a fresh pre-cohort tuple rather than borrowing helper85c/0ef or
retagging completed6b. MainJava/Mobile/API and75SQL bytes equal559f, while the
new74.1resource requires its actual source/JAR fingerprint. Source74.1GitLF
SHA remainsdb5a4b4f/CRC477691195; WindowsCRLF8aaa8fb1 is separately bound.
Current Nam baa72-script image/readiness is separate: no silent75activation
on19443, fresh grant, window, business replay or production authority.
Native pending/original-key recovery, broader denials/fullhandling-r2 and
genuine sharedM3M4/legalmerge/postmerge remain incomplete.


### Final fractional fixture compatibility — 9 December, pre-full-package checkpoint

Normal71f9 consumes exactNamdb2. Seven latest-count expectations and three
complete version lists match73scripts, including74.1 before75. Existing
throughV74 checksum/ACL/data snapshots and pinnedV73→V74/fresh74 counts stay
exact; source-test helpers accept only known74/74.1/75 and deny unknown future.
The populatedPersonal V74→75 transition applies exactly74.1+75. No Main,SQL,
API,Mobile,RuntimeEXECUTE or environment authority is added by this fixture batch.
Actual same-run9PGPASS0skip/sourceunchanged includes both Personal and Business
component continuations, six upgrade cases and storage.19SDK/ArchitecturePASS
is separate; actualSpringFoundation, final-headCI and sharedNative remain distinct.
The individual compiled `CourierNativeOpsWebHost.class` has SHA256
`3bb0034d7cf6e855bf1a5d02004b6aa98388575593bc51ff991660e5f524279f`.
It is not the runtime descriptor aggregate `helperSha256`; that field hashes
eleven named compiled classes with length prefixes. The actual4347 full-package
execution below records aggregate663e2686. Each preparation recomputes its own
actual binding; no closed6b/559f preparation is retagged.
Nam72-script named target remains separate and receives no silent75activation.
Safe consumer proofSHA256 `fb294a0a566f41016f10acf4bde358767854618e7dd09ab937c801c9689d6875`.


<a id="current4347-verified-evidence-20261209"></a>
### Current4347 verified CI and full-package binding — 9 December

This record supersedes pending-CI and ambiguous helper labels in earlier
checkpoints, without changing their historical results. Source434766698610139f548e16450874e486202eb877
has six exact-source checks SUCCESS/content-qualified:279guard,24Architecture,
H21381+17allowed, PG2067+5allowed/all2072 identities, Mobile150/14suitefiles
+29trust/lint/types/Hermes649, Portable73GitCRCs/cold+same-volume restart
+23browser/security/PG read-back. PG147748331628 completed21:46:29Z; sanitized
artifact16220876806 ZIP SHA256f448ff0c03bb59bba141705e183550db4c403c70c02c885d4af0c244b949702a.
All3incident and2Manifest74.1 cases plus8Foundation cases pass; exact case
identities/outcomes, discovery/privacy/upload/owned-PG cleanup are qualified.
Six-proof7f3f12d7e46b659dcb18cbab97a64534fe998ebe11284ab612aef9ea18c2d7cb;
[published verification](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7528142957).
Namdb2 independently has six checks/PG2053+5; no check is transferred between heads.
These are source-commit results; no new hosted CI run is claimed for this docs-only update.

The actual4347 Source/Test full-main-JAR run binds JAR
d19597d9ac30e30891b1c967bd8026aa99bfbe72d19082404e1e2bb88682d5b7
(73,531,807bytes;2,277main entries and73migration files byte-compared) and
the descriptor's eleven-class aggregate `helperSha256`
663e26861c2ca17d8f243878b07196658f9654794a5efcc984c36b6614512c2b.
The single WebHostclass digest3bb above stays valid for that class; substituting
it for the aggregate is the metadata error, not an authority or trust change.
Actual NativeJWT/HTTPS report/history/original-receipt recovery/logout and owning
same-record Ops browser list/detail/reload/negative reads/PG pass. Desktop and390px
screenshots were inspected; the corrected desktop logo renders. No installed
Android run is claimed by this HTTP consumer. Safe full-JAR proof
3274c162af541fd501f4bd1d1d2e26fb45d4f5572f10180af01fad829e0ac377.
Its61816/ec85d420 preparation is CLOSED; original expiry19:58:34Z was retained,
private P12/handle/runtime credentials removed, owned PG/Ryuk/volume absent.

The installed6b/APKd995 evidence keeps its original source/binary/signature;
tracked Mobile tree6782dad0 is equal at4347. Reuse its genuine happy/history/
completed-restart/logout subset, while true pending/original-key/404-retry,
denial/currentness and M0 private-clear cases still need owning Native evidence.
At that checkpoint handling-r2 was PROPOSED; the accepted source/test amendment below now controls. Named19443/5743 stay
CLOSED/cap43, with no74.1/75/policy/grant/window activation. Prospective46/49
scope calculations do not authorize them. Strict up-to-date develop rules and
PR association must be reconciled before any valid final integration merge;
empty stacked-PR rollup is not missing CI and does not justify a duplicate run.
Full shared freshPersonal+Business, legalmerge/postmerge and task synchronization
remain incomplete. This documentation change creates no new runtime evidence,
authority, implementation or task-DONE record.


<a id="handling-r2-accepted-20261209"></a>
## Accepted handling-r2 — 9 December 2026

**ACCEPTED SOURCE/TEST LOCAL/TEST; implementation/verification in progress.**
The authenticated Owner accepted the exact proposal at PR119 in the current chat:
“Chốt handling-r2 SOURCE/TEST LOCAL/TEST đúng đề nghị tại PR119.”
[Published Owner decision](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7538698386)
binds proposal SHA256 `f92d8ca172f0b98cd27ba7af246efd2cad48bc42241d995097d4922238dfb8fc`.
This supersedes the earlier pending decision **only within the following delta**.
It does not accept full BC-240, full CUR-06, shared-target policy installation,
5743/19443 activation, new certificate/APK trust, Production or a physical window.
Current shared cap43 and CLOSED windows remain unchanged; prospective46/49
inventories are not grants. The report-only V75 history/receipts stay immutable.

### Policy, state and transaction contract

- A new explicit v2 report creates its report, case, initial REPORTED event,
  existing-engine receipt and audit in one current physical transaction. Original
  report ID/key/input/version and `handlingAtReport` never change after commit.
- Queue starts at the Trip's actual origin. States are NEW → ACKNOWLEDGED →
  RESOLVED; NEW/ACKNOWLEDGED may ESCALATE to the **other actual Trip end**;
  ESCALATED requires a new receiving-queue ACK before resolution. No arbitrary
  recipient, region, external channel or synthetic notification is introduced.
- Every ACKNOWLEDGE/ESCALATE/RESOLVE requires an entered, trimmed, control-free
  reason of1–1000 Unicode characters, current case version and original UUID key.
  First ACK time, policy snapshot and both deadlines survive escalation unchanged.
  Queue ACK resets only on escalation. Queue availability is not receiver ACK.
- Accepted profile `CUR06_LOCAL_V1`: ACK deadline = reportedAt +15 minutes;
  resolution deadline = reportedAt +120 minutes. UTC server times; immutable
  per-case snapshot. Overdue status is a read-time fact, not a fabricated event,
  timer-generated acknowledgment or proof of delivered notification.
- `CUR06_COMPONENT_V1` (2 seconds /5 seconds) is only an explicitly provisioned,
  isolated component clock-boundary test policy. Use actual elapsed time; never
  backdate report/policy timestamps or configure this as a shared/production SLA.
- Forward V76 adds private `linehaul_incident_policy`, `linehaul_incident_case`,
  `linehaul_incident_case_event` and nullable report `handling_case_id`. Historical
  v1 NULLs remain NULL; no backfill, receipt rewrite or implicit handling case.
  Policy/event versions are append-only. Case updates have optimistic version,
  transition/immutable-field guards and deferred receipt/audit/authority checks.
- The policy table is empty after migration. No startup seed or HTTP provisioner.
  Existing Dispatch NOLOGIN owner alone may explicitly call
  `dispatch.configure_local_incident_policy(TEXT,BIGINT,TEXT,INTERVAL,INTERVAL,TEXT,TIMESTAMPTZ)`
  in an original-authority operator transaction with matching SET LOCAL
  `argopost.operator_environment=LOCAL|TEST`. Expected policy version is CAS;
  latest state must be ACTIVE and its explicit expiry current for v2 admission.
  Runtime/PUBLIC cannot execute it. Missing/inactive/expired policy is503, not
  NOT_CONFIGURED, empty, a default SLA or a new permission to renew policy.
- No physical reroute, custody, Trip/assignment, Receiving, Release, Orders,
  finance, Delivery/POD, Customer Tracking/Notification, media or GPS mutation.
  RESOLVED means only the accepted operational handling record was concluded.

### Exact additional authority and closed entrypoints

Exactly one new finite Operations site permission `TRANSFER_INCIDENT_HANDLE`.
Read requires current SITE_READ + TRANSFER_INCIDENT_READ at the selected actual
Trip end. Mutation additionally requires HANDLE at the current queue; escalation
requires all three current permissions at **both** ends. Purpose/session/credential,
expiry/revoke and environment are checked in the same admitted transaction and
through commit. Read-only Ops receives no allowed actions. No implicit Admin or
SYSTEM business read/write; no new role/account/membership/private-table DML or
Identity bridge. Independent flag
`shipping.pilot.linehaul-incident-handling-enabled=false`; existing flags do not
activate it. Existing report/native/planning composition gates remain mandatory.

Exactly two **additional** Runtime EXECUTEs (the original three remain unchanged):

```text
dispatch.linehaul_incident_case_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)
dispatch.linehaul_incident_case_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB)
```

Read modes INBOX/DETAIL/HISTORY/COMMAND, commands ACKNOWLEDGE/ESCALATE/RESOLVE.
All helpers and the three private tables remain Runtime/PUBLIC-denied.
Reuse existing receipt/audit with closed operation `LINEHAUL_INCIDENT_HANDLE`.
Public port `dispatch.api.LinehaulIncidentHandling`; workflow composes current
Identity and Dispatch public ports, with callback-only physical-transaction views.

### Closed v2 HTTP ABI and compatibility

Existing report/history/recovery endpoints opt in with exactly
`view=INCIDENT_HANDLING_2`. Driver POST body remains exactly four fields
`{assignmentId,assignmentVersion,type,reason}`, with original Idempotency-Key and
If-Match `"iN"` for current Trip version. No caller policy/actor/evidence/time.
V2 report schema adds **only** `handlingAtReport` to the existing report fields;
status is CONFIGURED with `{caseId,policyVersion,policyProfile,ackDueAt,
resolutionDueAt,initialQueueSiteId}` for a new report. Projection of a checked
legacy report uses NOT_CONFIGURED and null; its stored row/receipt are untouched.

Original v1 own-record recovery is retained for a representable legacy result.
Active handling cannot be bypassed by a fresh v1 write. Mixed v2 data makes a
v1 history/read fail503 across the entire scoped source before paging, instead
of filtering into fake empty or allowing an old strict parser to drop fields.
V2 own original-key recovery returns the original immutable report/receipt even
after Ops actions. Mutable status is a separate, minimal own-Driver projection.

| Method/path under `/api/v1` | Closed input/output |
|---|---|
| GET `/courier/trips/{tripId}/incidents/{reportId}/handling` | required view=INCIDENT_HANDLING_2; `LINEHAUL_INCIDENT_OWN_HANDLING_2`: reportId/caseId/policyVersion/state/version/deadlines/firstAcknowledgedAt/updatedAt only; no Ops reason/actor/event history |
| GET `/ops/sites/{siteId}/linehaul-incident-cases` | after?,limit1–50; current queue scoped before count/paging; `LINEHAUL_INCIDENT_CASE_INBOX_2` with observedAt, case snapshots and overdue flags |
| GET `/ops/sites/{siteId}/linehaul-incidents/{reportId}/handling` | `LINEHAUL_INCIDENT_CASE_DETAIL_2`: case, observedAt, overdue flags, currently authorized allowedActions; action hints confer no authority |
| GET `/ops/sites/{siteId}/linehaul-incidents/{reportId}/handling/history` | afterVersion?,limit1–50; immutable event snapshots with scoped reason/actor/time; total and nextAfterVersion |
| POST `/ops/sites/{siteId}/linehaul-incidents/{reportId}/handling/commands` | exact `{action,reason}`; original Idempotency-Key, If-Match `"iN"` = case version; first201/replay200 + case/event/receipt, ETag current committed version |
| GET `/ops/sites/{siteId}/incident-case-commands/{originalKey}` | same original actor/site/current authority; original case/event/receipt, not the later mutable case |

All responses no-store; existing Bearer/browser admission and CSRF preserved.
Unknown fields/modes/body/query400, missing precondition428, invalid session401,
missing scope/wrong queue403, foreign/missing resource404, state/key conflict409,
stale version412, default-OFF/policy/source unavailable503. Unknown command404
never proves rollback; preserve original key/input and revalidate current scope
before an explicit retry. Concurrent identical keys commit at most once; different
intent conflicts. Late audit/receipt/callback/currentness failure rolls back all
rows. Read snapshots and current allowed actions are rechecked before commit.

### Required acceptance and remaining scope

Closed DTO/API/SQL source is in progress, **not** a completed producer/runtime
handoff. Required verification includes fresh/upgrade V75→76 and exact2 new
EXECUTEs/no ACL expansion; real standard deadlines and actual short-profile
clock boundaries; origin ACK→escalate→receiver ACK→resolve; preserved first ACK,
policy/deadlines/original replay; no-HANDLE/foreign/wrong queue/stale/revoke/expiry;
late failure rollback, concurrency and same-record physical/commercial invariants.
Ops must have genuine responsive Inbox/Detail/History/actions and pending/recovery;
Triet consumes v2 on Native only after exact source/ABI/evidence handoff. Existing
v1 Native recovery/M0 work remains independent. Required final-head CI,
authorized runtime, legal merge/postmerge and canonical synchronization remain.
Severity, external escalation delivery, media and actual reroute retain their
explicit unaccepted boundaries; do not claim full BC-240 from this increment.


### Scoped source/test verification — handling-r2 producer increment

Actual source-frozen genuine upstream/IAM/PG18 lifecycle passed243.077s; same
execution11ArchitectureTests PASS (12 total,0skip). Original legacy report remains
unchanged, v2 report creates its case atomically, origin ACK → other-end escalation
→ receiver ACK → resolve passes with immutable original replay/deadlines/first ACK.
Standard15m/120m snapshot and real2s/5s overdue boundary, read-only/wrong-queue/stale
denial, late audit/callback rollback and unchanged physical/commercial snapshots
are covered. Full before/after currentness/revoke/race and actual HTTP filter-chain
composition still need additional verification; this is not full producer readiness.

Earlier compatible same-SQL batch504ac0 had8PASS: fresh/V75→76 exact2 additional
Runtime EXECUTEs/private ownership/no policy auto-seed, three config/default-OFF
cases and four closed HTTP/admission cases. Its lifecycle fault fixture was RED
because adding a check validated old successful audit rows; NOT VALID now injects
failure only into new rows, retaining enforcement. An earlier genuine ACK RED
exposed a PL/pgSQL exception subtransaction changing xmin; validation is isolated
before durable writes, preserving the owning top-transaction completion guards.
The successful lifecycle retains both failures; no security/audit assertion was
removed to obtain PASS. The unrelated Docker-daemon absence was corrected by
starting the already-authorized desktop, with no reset/prune/volume deletion.

Safe lifecycle proofSHA256
`ee21266ece5f3836b312709063c97a3e1a65098e1c54b58ea17cd5a7c33e5da4`:
exact five-stage single-suite identity, actual owned PG/Ryuk/volume/run-label
absence, canonical registered-credential audit and73 frozen earlier SQL files.
This is a scoped selected-suite audit, not the global three-suite CI verifier.
Closed [v2 schema](incident-handling.schema.json) has18 compiled definitions and
144 strict Ajv wire fixtures PASS; the [OpenAPI](../openapi/linehaul-incident-reports.yaml)
retains original operation IDs/v1 shapes and adds six closed paths. No actual
Native v2, Web handling UI/browser, current6CI, named/shared target, protected
merge/postmerge or full CUR-06/M0–M6 DONE is inferred. Consumers may implement
against these typed inputs without waiting for the owning Web UI; each later
runtime must bind its actual source/JAR/helper/certificate/APK and authority.

### Native v2 consumer source increment — 9 December

The Native consumer opts in only with
`EXPO_PUBLIC_COURIER_INCIDENT_HANDLING_V2=1` (default OFF). It uses the four-field
body and original key/Trip version, strict v2 report/history/result projections,
and separate explicit minimal-current-status reads. No Ops notes/actor/queue
details, locally computed SLA events, Transport ETag or physical mutation are
introduced. A protected pending-v2 record carries its original view; existing
pending-v1 remains in the same slot and is never silently migrated. Original
lookup may use its old view after a mode change, but an unknown write cannot be
resent under a different view. Lookup404 is classified as unknown only after
fresh own context/history; denial/unavailability clears private UI while the
protected original intent remains intact.

[Implementation/evidence scope](../../docs/tasks/01-triet/CUR-06.md#native-handling-v2-consumer-20261209):
172 Mobile cases/15 suites (all150 previous identities retained),22 additive
v2/recovery cases, typecheck/lint/29trust/Hermes650 PASS. SOURCE/TEST consumer only;
no installed v2, owning policy/SDK preparation, shared runtime or fullDoD claim.

### Additional genuine currentness/race verification

The same genuine upstream/IAM/PG fixture now also passes concurrent identical
report keys and concurrent ACK keys (one durable effect and original replay),
changed-intent409/unknown-key404, actual finite HANDLE revocation invalidating
old admission, an8-second HANDLE expiry and a3-second explicit policy expiry
**after SQL writes and before commit**. Actual deferred SQL guards reject with
42501 AUTHORITY_REQUIRED or23514 TRANSFER_UNAVAILABLE; report/case/receipt/audit
changes roll back. No timestamps/grants/physical facts are directly edited.
Policy expiry cannot fall back to a fresh report-only write. Separate actual
Spring selector dispatch proves strict v1 and explicit v2 handlers coexist;
five old HTTP fixtures remain mandatory and pass. This is a controller fixture,
not a full filter-chain/JAR/device claim.

Source-frozen batch11/11PASS0skip; safe proofSHA256
`ed95ff7311a5d27b5c63715225571af11d944f159e11449a8654bb1dc53980aa`
includes canonical credential audit, exact selected-suite lifecycle/actual owned
resource absence and73old SQL unchanged. Main/API/SQL/SDK/Mobile/Web bytes remain
those of public8b0d5c1; only test/CI catalog coverage advances. Two inventory guards
PASS with the newly mandatory selector (H21389+17allowed/PG2078+5 expected identities,
not executed full-suite totals). Remaining: full HTTP filter-chain/packaged v2 SDK,
Ops Web handling/browser, Native v2, all6current CI, valid merge/postmerge and shared
Full DoD. Actual reroute is a separate proposed policy delta, never inferred from
these handling checks.


### Owning Web workflow source checkpoint

The existing Operations incident route now provides an explicit handling view:
current queue, immutable report/policy/deadlines, scoped allowed actions, required
reason, ACK/escalate/resolve, paged event history and original-key lookup. Private
projections bind current actor/site; denied access clears old decisions. Ambiguous
writes preserve original key/input; unknown404 never authorizes a new key, and
retry first rechecks the current resource. Original receipt is displayed separately
from later case state; a failed refresh cannot relabel a known committed result as
unknown. No Ops notes/credentials are placed in browser storage.

Executed scoped Web checks:8parser/legacy tests PASS;4actual browser presentation
fixtures PASS47.9s, covering read-only/unavailable/revoked, lost response/original
receipt versus later state, unknown404/same-key retry, site/logout clearing and
390px layout. These are explicitly intercepted UI fixtures, not genuine Backend/PG
or Native acceptance. Actual desktop/narrow fixture screenshots were inspected;
source lint/typecheck/customer build passed with the existing chunk-size warning.
Initial locator failures (report text also appears in history; controlled textarea
and select label contents) are retained; corrected region/accessible-role selectors
keep every behavioral assertion. No timeout, security or mutation rule is relaxed.

Web source remains checkpointed pending actual full-main-JAR HTTPS/PG browser
verification and an explicit owning v2 SDK mode. Independent M0 source support
request7541090428 now takes priority: separate auth-only full-JAR runner, reusing
existing Identity/Customer/three owner-bound controls, without faking a Trip or
weakening the unchanged CUR06 upstream acceptance. Full current6CI, valid merge,
postmerge/shared acceptance and task synchronization remain pending.


<a id="handling-r2-owning-native-sdk"></a>
### Handling-r2 owning Native/Full-JAR/Web SDK — SOURCE/TEST

The additive entrypoint `LinehaulIncidentHandlingNativeHttpsRuntime` uses the
existing genuine business Native fixture, full packaged Main launcher and
`LinehaulIncidentNativeHttpsHost.Consumer`. The same Host now has guarded
`incidentHandling()`: old v1 entrypoints return false; this explicit r2 entrypoint
returns true. Context/Site/Driver/assignment facts and the three M0 controls keep
their existing types and currentness. Consumers must explicitly use the accepted
`INCIDENT_HANDLING_2` query and DTOs; there is no implicit v1 coercion.

Use exact owning Backend cwd, original Task-C opt-in/pinned PG/private directory,
qualified Main JAR and **fresh PREPARED source/compiled-helper/JAR/leaf/APK binding
before any cohort**. The existing helper aggregate adds the handling runner (17
ordered classes); do not reuse the auth-only16 or a98/6b preparation. External
consumer class is the sole argument; `verify` uses a genuine Native HTTPS/JWT
Source/Test comparator, not installed Android.

Only inside the owned disposable DB, after genuine Booking/Intake/Seal/Planning,
the existing owner-only `configure_local_incident_policy` installs the explicitly
accepted CUR06_LOCAL_V1 snapshot (15/120minutes), expectedVersion0, TEST and the
original finite expiry. Existing SYSTEM Workforce commands supply only missing
SITE_READ/TRANSFER_INCIDENT_READ/TRANSFER_INCIDENT_HANDLE prerequisites at the two
actual Trip ends, with the SAME original minimum expiry. All added scopes are
tracked and genuinely revoked even after failure; no renewal. Courier keeps its
original six minimum prerequisites and no Handover/Transport action. This does
not install policy/migrations/scopes onto named19443/5743 or open a shared window.

The existing owning Web relay retains its v1 read-only boundary by default. Only
the explicit r2 constructor permits POST to the exact existing per-Site/per-report
`handling/commands` route; every request still reaches the real Main auth/CSRF,
transaction/currentness/IAM/SQL/receipt/audit implementation. All other business
POST routes stay closed; no test-owned business response or verifier replacement.

After Native creates current v2 report(s), the same Main JAR/PG report IDs feed the
actual Ops UI. It performs origin ACK, manual escalation, other-end ACK, resolution,
reload and original-key receipt recovery, plus stale-version, unknown404, privacy,
logout and390width checks. Driver history/immutable report/policy/deadline snapshots
are read before/after; the current minimal status must then be RESOLVEDv5 without
Ops notes/actor/queue disclosure. Owning PG checks exact case/event/receipt/audit
counts and unchanged physical/commercial hashes. This is not a physical reroute,
Receiving, Delivered or Customer-notice event. The old full business/v1 runner
and independent auth-only M0 runner retain their separate contracts.

The default HTTP comparator declares synthetic Source/Test input; actual installed
Native validation remains Triet's owning criterion. Runtime/CI/readiness results
are published with the exact tested source in the existing PR138 handoff; no
SOURCE_READY/PRODUCER_READY/fullDoD is inferred merely from this preparation code.


The existing Consumer remains a compatible single-abstract-method interface.
The explicit r2 runner additionally invokes its optional default
`afterHandling(host)` **on the same original owner thread while the Host/JAR and
original deadline are still current**, after the real Ops UI finishes the same
report and before closure. An installed Native consumer can refresh the App and
verify actual RESOLVEDv5/current minimal status, retained original receipt and
privacy in this callback; it need not race process shutdown or escape a Host
capability to another thread. Existing accept-only/v1/auth-only consumers retain
their contracts. A callback failure still closes the same process/preparation and
runs every owning cleanup; this adds no command, grant or lease authority.

<a id="sdk-customer-multicohort-20261209"></a>
### Private Customer audit input across SDK cohorts — 09/12/2026

The full ba95 PostgreSQL job exposed a test-SDK collector defect: different
genuine M0/Trip Customers share one execution-private audit input, while its
original single-record writer rejected the second account. A new genuine paired
auth-only cohort regression first reproduced CUSTOMER_CONTROL_AUDIT_IDENTITY_CHANGED
on that unchanged writer; an isolated single-cohort PASS was not causal evidence.

The same private file keeps legacy v1 for a single account. Only a second distinct
account upgrades it to schemaVersion2 / COURIER_M0_CUSTOMER_CONTROLS, containing
the complete ordered list of strict v1 records. Previous records are retained;
same-account identical registration is idempotent and changed credentials still
fail closed. Bounds are64 unique accounts/65536bytes (legacy v1 remains16384),
strict duplicate-key/schema/UUID/text validation, no symlink/nonregular input,
and an atomic replace whose owned temporary input is retired in finally.
The canonical credential auditor validates both forms and scans EVERY retained
password alongside the unchanged DB and Native JWT/refresh registries. These are
private credential inputs, never diagnostic evidence or an API payload.

Actual owning verification:13Java PASS0skip (two genuine M0 SDK flows plus11
Architecture), three distinct controlled Customers in one registry, retained
prior records, original-grant-only/failure cleanup, exact five-stage lifecycle,
actual owned PG/Ryuk/volume/run-label absence and all registered credential scans.
Qualified RED/GREEN proof SHA256
664e9692ad4c8a13605dd7170d2eac6503e03fb429779bf5092d540ad22241d5.
All287 Linux guards PASS0skip/216.771s; raw log SHA256
30e549bc1b54c8fb906aa834dbcde3116e8124a341a70447724bed3fb13973da.
The interrupted earlier execution has no PASS claim; its owned resources were
independently confirmed absent. All old cases/skips remain mandatory; the new
paired-cohort PG case is additive (Identity574, owning PG2081+5allowed).

Nam's standalone V76 fixture correction b962e3a4dadf4be36cc3e8445418e36b62cef288
was normally consumed without Main/SQL/API/IAM/trust changes. Its eight actual PG
cases are attributed to Nam, not rerun or reimplemented here. Two Personal
completion failures remain separate RCA, not proved fixed by either correction.
Public Native/Host contracts,17-helper family count and single-cohort v1 remain
compatible, but compiled helper bytes change: bind the NEXT fresh execution at a
CLOSED checkpoint; never relabel/reopen prior installed or full-JAR tuples.
This is SOURCE/TEST collector verification, not new installed-Android/full-JAR
handling/shared acceptance. Exact revised-head required CI, full scope, legal
merge and postmerge still apply. Named5743/19443 remain CLOSED/cap43 unchanged;
no target migration, scope, policy, account, window or Production action.

<a id="incident-professional-experience-20261210"></a>
### Owning incident handling UX retrospective — genuine scoped acceptance, 10/12

Canonical UX/UI Standards at develop b7c1257a are consumed normally. Source
`e7b8adb6ce9ce4172fd6d5ee2cf12511e494959e` remediates the actual retained Browser usability/design gaps:
existing shared orange-selected tabs, readable responsive case facts, separate
current case versus original immutable receipt, receipt-specific lookup error,
progressive technical detail and keyboard-focusable queue table. Existing shared
ArgoPost components/palette, genuine controls, versions, keys, privacy and business
invariants remain; Public Website has no source/style consumer change.

Fresh actual packaged Main HTTPS plus two real Browser consumers and the same
owned PG cohort PASS: genuine upstream records, Native report comparator and Ops
ACK→ESCALATE→receiver ACK→RESOLVE (four POSTs, versions2/3/4/5). Original receipt v2
remains distinct from current resolved v5 after reload/recovery. Five case events,
four receipts/audits and all18 physical/commercial table hashes are verified;
stale412/unknown404/wrong-site403/privacy/logout still deny. Actual served15 Web
artifacts, source/JAR/helper/leaf/original finite deadline are bound; real Main,
PG/Ryuk/volume/run-label absence and all registered credential audits PASS.

Actual screenshots at1440×900,1024×768,390×844 were viewed and hashes matched:
readable hierarchy/facts, wrapping keys, orange focus, responsive shell and scoped
receipt state. Runtime proof22676b1c6f5d61dc58e4c90a328e7bd632ceb22b83c94ea6b95e94409428d68b;
final visual/runtime qualification `d04f8bbce0ed2fb271339731f286a239f85571271287c2d219419c9ab4caf9b5`. Main JAR remains
9484205a20f94299e00ccc340641e12e8a6b8caa3a27e20184de5e0146f0eeef/2410 exact entries,
Main/SQL/POM identical5d7; this is owning Browser acceptance, not installed Android.

The first genuine keyboard failure is retained05f6e5a3329bc11ebe6be10780c39b60bb729e946aade4d251fcc54efbb6f863:
initial asynchronous READ disabled the focused mode button. The causal product fix
keeps navigation available during guarded reads, but locked during WRITE/unknown;
the original focus assertion is strengthened, not bypassed. Separate four UI
regressions PASS6e492bd2 (intercepted fixtures, not genuine PG) and nine preparation
Java cases PASS; current typecheck/affected lint/served build PASS.

This closes the identified incident-screen gaps only. Other owned Operations/Admin
screens, actual installed Native, final five-platform UX, routed Receiving/incident/
onward Final, exact-head required CI, legal merge and postmerge remain. Personal
V83 completion fixture correction is separately verified at30346788: genuine Personal1PASS0skip331.299s, proofbf0ba439c7885327f42b222b56c18d642c8206c60e2301319903d4b095aa26f3; first stale allowlist failure0dc10a6e retained, no Main/SQL/POM change or camera/installed Native claim. No full
task/Milestone/Goal DONE claim. Named5743/19443 CLOSED, cap43 unchanged, no target
migration/grants/policy/window/renewal or Production action.
