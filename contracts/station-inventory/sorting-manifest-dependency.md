# M2 Sorting and Manifest — accepted LOCAL/TEST dependency contract

ACCEPTED bounded policy and published LOCAL/TEST implementation. Original authority:
[NAM-M2-STATION-OPS-LOCAL-20261203](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7364956843),
repository Owner Nam,03/12, baseline develop208. The decision explicitly approves
both this scope and [Inventory-first](README.md); it does not imply runtime PASS.

<a id="ops-05-06-actual-develop-e0fc8fb"></a>
## Published runtime binding —03/12/2026

Normal [PR103](https://github.com/phamquoainam/logistics-capstone-project/pull/103)
integration `e0fc8fb4080c88f1bd256b097fb7a15d79888597` also actually merges PR102,
preserving original Nam21/dd24/2c and producer8b ancestry. Both original retained
LOCAL/TEST targets now have57 successful migrations through V60; all55 prior
checksums remain unchanged. **V59 and V60 are applied/frozen; every correction
must be a new forward migration, never an edit/repair/reset of this history.**

- V59 SHA256: `1d471b2e6e84d9065080ac8814026749a5efbbe3a94da735604495e28e1a9244`.
- V60 SHA256: `3faec78c8e556c5e493f5c42a51e00b2bc13b944b31265ab6854682547fe3ef3`.

The concrete V59/V60 signatures/closed schemas below are published and exercised.
Runtime ACL delta is exactly the four specified Dispatch EXECUTEs, with no new
private-table privilege/login/membership/privileged flag; existing NOLOGIN owners,
old function security metadata and PUBLIC denials are preserved. All activation
defaults and matching LOCAL/TEST/SANDBOX gates remain unchanged.

[Final805 full CI](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/47115314384) is qualified at Architecture24/H2 938+17declared skips/
PG1586+5declared skips/guard/Portable57; all1581 producer cases retained.
[Actual-e0fc native UI/API/PG](https://github.com/phamquoainam/logistics-capstone-project/pull/103#issuecomment-7381530328) PASS75, preserving all154 old+M2 business
table hashes after readonly/denied-write smoke and all205 tables across refresh.
Three finite read grants are revoked/6IAM receipts+audits/0live OPS sessions or
refresh; same8volumes and no migration rerun. [Original19443 Personal/Business
consumer](https://github.com/phamquoainam/logistics-capstone-project/pull/103#issuecomment-7380545463) independently PASS15 groups and final PG on the original four
Parcels; no actor/Booking/Intake recreation or invented custody/Tracking/payment.
These are source/runtime receipts, not permission expansion or full Spec012/M3
acceptance. Canonical Task/E2E progress is only in [Task Directory](../../docs/tasks/README.md#m2).

The dated pre-implementation/scoped assessments below are retained for traceability;
their missing/unreleased/pending observations are superseded by this publication.

## Current-held physical leg — `LEG_2` continuation

OPS-08 remediation on PR116 extends the existing Sorting/Manifest engine after
genuine destination Receiving. This is compatible implementation work within
the accepted OPS08 LOCAL/TEST scope, not a new authority or activation decision.
Published V59–V67 remain frozen. Forward V68 replaces exactly four existing
Dispatch-private function bodies with their existing signatures, owners and
ACLs; it creates no function, table, column, permission, role or membership and
adds no Runtime privilege. Named-target acceptance and exact-head full CI remain.

The original Orders booking tuple (dataset, service, origin/final areas and
drop-off) remains immutable. Nam's `OperationsCoverageReads.resolveBookedService`
validates the current publication window for that original whole service. The
Dispatch registry separately supplies the explicit currently effective physical
Hub-to-final-Site link and actual Site areas/versions. Neither a first-leg
availability result nor initial handling metadata proves the current holder.
The issued Inventory View must independently verify actual current custody
before and after every projection, on the same Operations transaction.

The existing endpoints opt into this continuation with one exact query value
`view=LEG_2`; unknown/duplicate selectors and unrelated query keys are rejected.
No selector preserves the legacy closed contract. There is no new HTTP route.

| Existing operation | `LEG_2` response/behavior |
|---|---|
| GET `sorting` | `{siteId,items,total,nextAfter}`, where each item is the wrapper below; same barcode, limit and keyset rules |
| GET `sorting/{parcelId}` | Exactly `{item,expectedDecisionVersion}`; `item` retains the original closed Sorting item fields |
| GET `sorting/{parcelId}/history` | Original closed history wire, restricted to decisions at the currently held Site |
| POST `sorting-decisions` | Original four-field body, original Idempotency-Key and `If-Match: "iN"`; N is the supplied opaque baseline; original result wire |
| GET `commands/{originalKey}` | Original own-key receipt wire; read under current authority, not current-custody evidence |
| GET `manifests/routes` | Original route-page wire from current registered physical links; a listed link alone proves neither coverage nor Parcel eligibility |
| GET `manifests/eligible` | Original eligible-page wire; re-resolve each actual current-held Parcel and its current-site decision |
| POST Manifest create/items/seal | Original closed command/result wires; validate the exact selected bindings and their common genuine whole-service window |

`expectedDecisionVersion` is an integer 0–9007199254740990, exclusively a
concurrency precondition from the existing global per-Parcel projection. It is
not a previous-site decision, actor, reason or custody claim. A newly receiving
Hub may therefore return `currentDecision=null` with a nonzero baseline. Never
reset the counter or copy the prior site's actor/reason into the Hub decision.
A visible current decision belongs to this exact Site/Parcel/Shipment and its
version equals the baseline. Its immutable `dropOffCode` may refer to the original
Station while its route origin identifies the genuine current Hub. A successful
next decision is N+1 and retains the original drop-off/dataset separately.
Existing reason, allocation, stale-version, original-key replay and conflict
rules continue to apply; nonzero baseline requires a reason. Legacy decoders
do not accept the wrapper or reinterpret a Hub as the initial drop-off.

Empty initial-Station Draft creation retains its existing published coverage
behavior. An empty Hub Draft has no selected Parcel yet, so its publication
window must come from an actual currently held original booking on that exact
explicit physical route; no matching source means unavailable. Replace/Seal,
Trip Planning and outbound Handover revalidate the exact selected Parcel set
through the existing public ports in the same transaction. Ambiguous next links,
missing publication, changed scope/version or lost current custody fail closed.
For final outbound Handover, additive internal `LinehaulHandover.commandWithSource`
supplies the owning pre-command Trip to the coverage callback. Its native DETAIL
uses the existing authority/SQL and must match command ID/version/origin/route;
the command then independently locks/revalidates the exact set and records the
receipt/custody atomically. It does not register a separate mutable Planning
DETAIL snapshot across the same command's legitimate ASSIGNED-to-handover
transition. Own-key replay skips source recomputation and revalidates the
immutable owner receipt under current authority. Ordinary Planning reads retain
their strict stable-read beforeCommit guard; no guard is removed or bypassed.
V65's receipt-bound retirement of accepted active allocations is reused;
immutable old manifests, seals, decisions, trips and receipts remain intact.

The Operations Web site selector includes authorized receiving Hubs through the
existing Inventory-site read. Sorting, Manifest, Planning and Handover remain in
the existing screens, with no fabricated Delivery/POD, inferred route graph,
new data disclosure or automatic scope. Component tests and intercepted Web
presentation cases do not replace same-target genuine Web/Mobile/API/PG
acceptance with Triết and Nam.

Component verification: `transfer-focused-45f023fd94634e5298f6899c27032eb0`
has47/47PASS/source unchanged/0skip (HTTP, Handover adapter, Planning wiring,
architecture and the full native PostgreSQL current-leg chain). The same two
original genuinely booked/intaken/first-leg-received Parcels complete Hub sort,
empty Draft/replace/Seal, Trip, both-sided native-component handover, own-key
replay, DEPART/ARRIVE and final Receiving. Exact final held set, empty Hub
inventory, original outbound historical evidence, old Trip/Manifest hashes,
Booking/Pricing/Finance/initial-intake hashes and the retained lifecycle prefix
are verified. Native verification/checklist inputs are component fixtures;
they do not represent real Mobile proof or named-target acceptance.
Earlier schema/route7PASS proves forward/rerun/old physical and ACL preservation.
Thirty affected Web parsers and13existing+4new intercepted browser cases PASS,
plus lint/typecheck/both bundles; presentation cases cover Hub scope, concurrency
baseline, original-key recovery, revoke/private clearing and narrow viewport.
Initial RED and later fixture/transaction failures remain retained, without
removing assertions or relaxing authority. Required CI/legal integration,
same-target genuine Web/Mobile/API/PG and postmerge acceptance remain mandatory.

## Source binding and authority gap

[OPS-05](../../docs/tasks/02-hoang/OPS-05.md) needs inventory plus versioned
route decisions; [OPS-06](../../docs/tasks/02-hoang/OPS-06.md) needs that exact
eligible set, durable Draft allocation and immutable Seal. Their outputs do not
depend on a completed trip. The current source has no Sorting/Manifest owner
implementation. The bounded amendment to ADR-0019/Spec012 now permits the
following exact Station operations. SITE_READ/STATION_INTAKE
and an accepting actor's own receipt cannot authorize these operations.

Accepted LOCAL/TEST authority:
immutable OPERATIONS Staff, current SITE_READ and STATION_INVENTORY_READ at one
exact Station, plus explicit `STATION_SORT_WRITE`, `STATION_MANIFEST_READ`,
`STATION_MANIFEST_WRITE` or `STATION_MANIFEST_SEAL` for the corresponding action.
Draft write does not grant Seal; Seal does not grant Draft write. Read and receipt
recovery require current read scope. No automatic role-derived grant, Station
wildcard, region inheritance, SYSTEM business operation or new login/membership.
Existing SYSTEM Workforce finite grants, version bump, revocation, receipt and
audit remain the only management path. The decision authorizes the directly
affected catalog, implementation and necessary forward migrations; no automatic
grant, DB login, membership or production expansion is allowed. Runtime privileges
remain unchanged except for the exact Dispatch function exception below.

## Bounded Dispatch function ACL amendment —03/12/2026

Owner Nam approved
[NAM-M2-DISPATCH-EXECUTE-LOCAL-20261203](https://github.com/phamquoainam/logistics-capstone-project/pull/96#issuecomment-7371471168)
in response to [the concrete ACL gap](https://github.com/phamquoainam/logistics-capstone-project/pull/96#issuecomment-7368187164).
Only the earlier prohibition on new runtime privileges is amended: the existing
LOCAL/TEST runtime may EXECUTE the exact narrow Dispatch Sorting and Manifest
read/Draft/write/Seal functions, owned by an existing NOLOGIN domain owner.
No new login, role, membership, authorization engine, direct runtime SELECT/DML
on new private tables, GRANT OPTION, SET ROLE, privileged flags or Production.

Hoang publishes exact signatures, closed input/output, DDL, owner/effective
privileges, function ACL delta and acceptance criteria in the existing PR before
activation; this is technical disclosure, not another approval chain. Each
SECURITY DEFINER uses trusted search_path, schema-qualified references, narrow
validation, no arbitrary SQL, REVOKE EXECUTE FROM PUBLIC and only the exact runtime
EXECUTE allowlist in the same forward migration transaction. Check the next free
version after frozen V58; never edit applied migrations or expand unrelated ACLs.

Each operation verifies genuine current OPS/session/security version, LOCAL/TEST,
finite exact-site and operation-specific grants, physical transaction and
Identity→Network lock order through completion. Retain original-key recovery,
mandatory audit, exact immutable facts, races/revocation and atomic rollback.
Fresh/upgrade, PUBLIC/unauthorized/direct-table denials, owner privileges,
expired/revoked/forged scope, stale/concurrent allocation/Seal and genuine original
Personal/Business UI/HTTPS/PG plus CI/merge/postmerge remain required. This changes
authority only; it proves no Sorting/Manifest implementation or acceptance.

## Reuse and missing producer outputs

Dispatch owns current custody, Sorting decisions, allocation and Manifest.
Workflow coordinates public ports in one physical transaction. Orders must supply
a minimal public projection of parcel/shipment/barcode, immutable booked service
and route, current handling version and permitted hold/eligibility facts. The
existing `PilotHandling.CarrierCargo` exposes contact/price/owner information;
it must not become the Inventory/Sorting wire DTO or a new PII-bearing cache.

Merchant `NetworkCoverageReads.availability(fromAreaCode,toAreaCode,serviceCode)`
already returns current dataset/service and exact origin/destination/link/version.
Its public availability is not Operations authority and is not a durable route
plan. Dispatch `CarrierNetworkReads` owns current-effective site/link versions;
its Admin access context must not be forged for an Operations request. Define a
minimal Operations-compatible public route validation projection, retaining these
owners and their physical snapshot/version checks. Do not query private Merchant
tables from Dispatch, use a Customer/Admin session as a surrogate or infer a
multi-hop route from a registry link.

The booked destination/service snapshot must remain unchanged. A routing choice
must match the genuine held parcel, current route/coverage and an explicit
versioned destination; no hardcoded suggested route or rewrite of Booking fees.
Unavailable/contradictory source fails closed, without creating a decision.

## Proposed operation semantics

Historical logical wires are under `/api/v1/ops/sites/{siteId}`; the concrete
published V59/V60 bindings below govern the implemented endpoints. Closed inputs, trusted browser Origin/CSRF and current scope
apply. Commands use an original Idempotency-Key; updates use current If-Match.

| Operation | Proposed wire and result |
|---|---|
| Route/eligibility read | GET `/sorting/{parcelId}` returns minimal current holder, handling/version, current decision and admissible versioned route references; no mutation or PII |
| Confirm/re-sort | POST `/sorting-decisions` takes parcelId, handlingVersion, route reference/version, expected current decision version (0 for initial) and reason; returns immutable decision identity/version/actor/time/provenance receipt |
| Manifest list/detail | GET `/manifests` and `/manifests/{id}` return current scoped Draft/Sealed state, exact item IDs, route/destination versions, total/version and Seal receipt when present |
| Create Draft | POST `/manifests` takes exact destination and route reference/version; returns server ID and version |
| Replace Draft set | PUT `/manifests/{id}/items` takes the exact distinct parcel IDs and their current decision versions; empty Draft is allowed, changed allocation is atomic |
| Seal | POST `/manifests/{id}/seal` has no caller-supplied actor/state/count; current nonempty exact set and route versions are revalidated under lock and returned as an immutable Seal receipt |
| Lost command result | GET `/commands/{originalKey}` recovers the original caller/operation binding under current permission; it does not replay a command with a new key |

Dispatch retains immutable decision history. Re-sort requires a reason and is
rejected for any active Manifest allocation; the operator must first remove the
parcel from an editable Draft. A Sealed allocation cannot be edited/re-sorted.
One current valid decision and at most one active allocation per parcel are DB
invariants. Stale custody, route, decision or manifest version cannot be silently
overwritten. Seal locks the Manifest and exact parcel/decision/allocation rows in
stable order, rechecks current authority and dependencies through completion, then
commits state, receipt and mandatory audit atomically. Faults roll back all facts.

Same key plus same canonical command/version returns the original result under
current authority; changed binding conflicts. Distinct keys cannot double-seal or
double-allocate. Use existing safe error conventions: malformed400, invalid
session401, absent authority403, unknown/out-of-scope404, stale If-Match412,
missing precondition428, state/key/allocation conflict409, unavailable canonical
source503. A timeout is unknown outcome; recover by the original key.

Sorting and Seal never change custody, create a trip, mark IN_TRANSIT/DELIVERED,
generate a payment or rewrite Tracking history. A genuine immutable Seal public
port supplies M3 identity/version/origin/destination/route/exact set/receipt;
departure remains the later owner operation. Any public Customer milestone needs
its own accepted visibility contract before emission.

## Operations coverage preparation

[OperationsCoverageReads](../../app/backend/src/main/java/com/elogistic/backend/merchant/api/OperationsCoverageReads.java)
adds `availability(access, fromAreaCode, toAreaCode, serviceCode)` for the existing
issued OPS READ_COMMITTED transaction. Workflow supplies immutable booked facts
from Orders and `view::requireCurrent` from the live Dispatch Inventory View;
that owner retains both site grants and Network lock730021 in Identity→Network
order. An Access callback is an internal owner boundary, never caller JSON or a
replacement for genuine OPS admission. Do not retain the View after its callback.

The additive
[JDBC adapter](../../app/backend/src/main/java/com/elogistic/backend/merchant/internal/infrastructure/JdbcOperationsCoverageReads.java)
calls only existing `merchant.public_network_coverage` with existing ACLs and
checks the actual ConnectionHolder before/after. It verifies logical and physical
READ_COMMITTED with autocommit off, propagates current-authority rejection and
returns only the existing eight-field Availability projection. Closed strict JSON
rejects private/extra/duplicate/trailing or contradictory data. NOT_COVERED and
NETWORK_CONFIGURATION_UNAVAILABLE remain distinct; neither invents a route.

The [owner-local configuration](../../app/backend/src/main/java/com/elogistic/backend/merchant/internal/OperationsCoverageConfiguration.java)
exposes only the public port for cross-module injection. Eligibility requires
matching LOCAL/TEST bindings, SANDBOX and the existing Operations/Inventory/Network
opt-ins; defaults and production/prod fail closed. Hoang never imports Merchant
internals. This bean alone activates no Sorting/Manifest caller or HTTP endpoint.
No new transaction, fake context/transaction flags,
DDL/ACL, current tariff lookup, custody/Tracking/money write or routing decision
is introduced. Existing public/Admin read-only REPEATABLE_READ policies and source
remain unchanged. Hoang composes this additive port with Orders booked routing
and current Network validation; wiring and genuine consumer acceptance remain
separate from the scoped adapter tests.

## Acceptance boundary

### OPS-05 implementation assessment —03/12/2026

`feature/ops-05` starts from actual developc84 and normal-merges Inventory97ea843,
including Nam's original52f2332/2b1c035 routing producer commits. Existing custody,
issued OPS admission, finite IAM and immutable booked service/route are reused.
Only the missing current Network projection is implemented so far:
[`StationNetworkRoutes`](../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/StationNetworkRoutes.java)
and its owning
[`JdbcStationNetworkRoutes`](../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcStationNetworkRoutes.java).
The Candidate combines the held parcel/shipment/origin binding, immutable booked
service/destination/drop-off, and the current Merchant coverage's exact
origin/destination/link/version/dataset reference. The caller must derive those
facts through genuine public owner ports, never from client claims. The Access
bridge must recheck the synchronous Inventory view, same physical resource and
exact held origin before/after the read; that view retains the existing Network
writer lock. No Admin context is synthesized.

The adapter checks only Dispatch registry facts: both current-effective active
same-environment sites with SITE_READ capability, current exact direct link,
service/dataset/areas/drop-off and version. It returns minimal site/link versions
and effective dates. Latest expired/inactive revisions do not resurrect older
rows; future revisions do not shadow the current version. Wrong/stale/unsupported
references fail closed. It neither supplies coverage availability nor grants
Sorting permission, produces a decision or interprets a registry link as a
multi-hop plan. It is not yet wired to a Bean, HTTP operation or UI.

Scoped SQL/producer/architecture batch24/24 PASS (new routes6, original Orders4,
Pricing3, Architecture11), source fingerprint unchanged. This is fixture-based
component evidence, not genuine PG/OPS/UI acceptance. Six new cases are included
in both required H2 and PG catalogs; original methods/skips stay intact.
Subsequent targeted PG18 NetworkRegistry case PASS with unchanged source:
the route query runs as the existing runtime role over genuine Registry producer
outputs, checks current origin3/destination1/link1, rejects stale link2 and leaves
the link fingerprint unchanged. Its held-pair/access and effective-time inputs
are explicit scoped fixtures; genuine issued OPS route composition is still
missing. The same existing case also retains and passes real HTTPS Customer
Booking/SMTP Ops activation/intake and Network open-work protection. Its first
local run failed because the new worktree lacked the required frontend bundle;
matching frontend tree20a575818a35593372934d5371914c81f0c6cb35 bundle/dependencies
and the existing pinned browser cache were reused, without source changes, then
the whole case passed. The failure is retained. Five affected report guard
methods PASS; no required full CI is claimed for this component branch.

Concrete DB dependency discovered: existing migrations define only explicit ACLs
on named objects, with no default grants, and no Sorting/Manifest persistence.
The accepted decision forbids new runtime privileges, so new private persistence
cannot be activated under that literal restriction. [Clarification7368187164 to
Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/96#issuecomment-7368187164)
proposes only narrow existing-runtime EXECUTE on new owner-protected Station M2
functions, without direct new-table runtime DML, new roles/login/membership,
old-ACL changes or Production. No such ACL/migration has been implemented or
approved by this note. V58 is frozen; V59 has been requested for coordination,
not allocated/applied. Do not repurpose existing IAM/network/intake functions or
evidence tables to bypass the boundary. Current coverage inside the issued
READ_COMMITTED OPS transaction also needs an owner-port binding: the existing
public availability reader deliberately requires a read-only REPEATABLE_READ
transaction. Do not call it under a fake transaction marker or change isolation
after admission. Decisions, receipts/history, UI and genuine integrated
acceptance remain outstanding; continue independent read-side work meanwhile.

### Source-bound Coverage validity through native completion

For [request7376046611](https://github.com/phamquoainam/logistics-capstone-project/pull/102#issuecomment-7376046611)
and [the coordinated shape7376739462](https://github.com/phamquoainam/logistics-capstone-project/pull/102#issuecomment-7376739462),
the additive public `OperationsCoverageReads.resolve(access, fromAreaCode,
toAreaCode, serviceCode)` returns `Resolution(availability, validity)`.
Availability retains its original eight fields. `Validity` contains only
`coverageId`, `publishedVersion`, `effectiveFrom`, and nullable `effectiveTo`;
unavailable coverage has no validity. The old `availability(...)` method remains
compatible, but cannot by itself authorize a time-sensitive mutation. Legacy
implementations of `resolve` fail closed rather than invent an infinite window.

Merchant's existing adapter internally reuses only already-runtime-granted V56
`merchant.public_network_coverage` and `merchant.read_network_coverage` SQL
projections. It matches the same actual immutable PUBLISHED2 route, dataset,
service, origin/destination/link and original transaction snapshot, and binds its
real window to database TIMESTAMPTZ precision on that same physical connection.
It checks database clock time before disclosure, strict closed metadata and
keyset pages, and the live issued View/resource before/after. Draft/config pages
remain owner-internal; only the typed validity projection leaves Merchant.
This does not fabricate AdminReadContext, call the Admin Java reader, retain a
View, create a transaction or widen any SQL/table/runtime privilege. Existing
public/Admin REPEATABLE_READ behavior, V56/history, old ACLs and owner-wiring21
are unchanged. No new function, migration, issuer or authorization engine is used.

Workflow must obtain the window from this genuine public producer and map its
four fields to Dispatch's `StationSorting.CoverageWindow`, as server-only
`coverage` Facts. No HTTP accepts a window. Dispatch owns the original physical
transaction's deferred completion check: `clock_timestamp()` must be within the
half-open source window, with non-null effectiveFrom and effectiveTo greater than
effectiveFrom when finite. Recheck current Identity/Network and exact facts as
well. Sorting and each Manifest command, including an empty Draft's parent route,
must roll back decision/state/receipt/audit when expiry occurs after resolution
but before native completion. A Java-only beforeCommit check is insufficient.
V59/V60 and any forward-only correction if already applied remain Hoang-owned;
Nam does not change those migrations or rewrite historical facts.

Four additional scoped H2 cases cover actual-resource/closed validity metadata,
stale/contradictory/expired windows, revoked context/default legacy rejection,
pagination and unavailable-without-validity. All eight original cases remain
mandatory in both H2/PG catalogs. This is producer source/component evidence,
not genuine PG late-expiry rollback or full consumer acceptance: final combined
CI, original-cohort native/UI/API/PG proof, legal merge and postmerge remain required.

Under the accepted bounded authority, implement owner ports and coordinated
forward migrations after V57, preserving applied history and all original volumes.
Required proof: current/revoked/cross-site scope, valid/re-sort/stale routes,
two-parcel genuine intake to Sorting to Draft/reload/Seal, concurrent allocation
and Seal, original-key recovery, forced late rollback, immutable Sealed set and
unchanged holder/UNPAID/Booking snapshot. Real UI/API/PG read-back, scoped negative
cases, required exact-head CI, normal merge and postmerge are mandatory.

Permission policy is accepted; Sorting/Manifest implementation and acceptance are
still outstanding. This document alone proves no endpoint/runtime PASS,
OPS-05/OPS-06 DONE or full Spec012 acceptance.

## OPS-05 concrete persistence contract — V59

Technical publication under Owner7371471168, normal-integrated at e0fc8fb and
applied to the original LOCAL/TEST targets. V58/V59/V60 are frozen; V59 owns
Sorting and V60 owns Manifest. Future corrections are forward-only; no applied
migration or unrelated ACL is edited.

The existing canonical NOLOGIN schema owner creates five private Dispatch tables:
`station_sort_decision` (append-only history, unique parcel/version),
`station_sort_current` (one FK-backed current pointer per Parcel),
`station_command_receipt` + `station_command_audit` (atomic original-key result,
current actor/session/version/site/operation/request, payload digest and mandatory
matching audit), and `station_parcel_allocation` (one active allocation per Parcel,
initially empty; V60 supplies the Manifest FK and sole allocation writer).
The tables reference genuine existing custody. Runtime/PUBLIC receive no new
relation privilege, ownership, membership, login or privileged flag.

Exact new runtime EXECUTE allowlist, both SECURITY DEFINER with search_path
`pg_catalog` and fixed schema-qualified SQL:

- `dispatch.station_sort_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)` returns JSONB.
  Arguments: current actor/session/security version/environment/exact site,
  closed operation and closed input. CURRENT takes parcelId; HISTORY takes
  parcelId/beforeVersion/limit1..50; COMMAND takes original key; internal REPLAY
  takes key/canonical command and requires SORT_WRITE. Other reads require both
  SITE_READ + STATION_INVENTORY_READ. No read creates a business fact.
- `dispatch.station_sort_confirm(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,JSONB,JSONB)`
  returns JSONB. Arguments add original key/requestId/canonical command and
  workflow-resolved facts. Command fields: parcelId, handlingVersion, route
  reference (destinationSiteId/destinationSiteVersion/originSiteVersion/linkId/
  linkVersion), expectedDecisionVersion and reason (required for re-sort).
  Facts contain only parcelId/shipmentId/handlingVersion/bookingDatasetVersion/
  dropOffCode, the current typed Network Route and server-resolved `coverage`:
  coverageId/publishedVersion/effectiveFrom/nullable effectiveTo. The last four
  fields map the owning public `OperationsCoverageReads.resolve` Validity exactly;
  the private native guard verifies the closed PUBLISHED2 half-open window against
  clock_timestamp both before writing and at deferred completion. No fallback to
  availability-only or invented infinite bounds. They are internal owner-port
  values resolved through live issued Inventory -> Orders -> Operations Coverage
  -> Network; HTTP never accepts these facts or caller actor/session/state.

All new helper functions are owner-only, with PUBLIC/runtime EXECUTE revoked.
`identity.station_operations_session_bound(UUID,UUID,BIGINT,TEXT)` is an
Identity-owned private predicate, not a new runtime Identity permission or
authority issuer. It is owned by existing identity_staff_writer and grants
EXECUTE only to the existing canonical Dispatch NOLOGIN owner; PUBLIC/runtime
are revoked. No existing function/table ACL or role membership changes. The
initial shared-owner predicate could not call the old private Identity helpers;
the unpublished-runtime draft was corrected to the owning Identity writer,
retaining the failed scoped receipt rather than widening any old ACL. It checks
the actual active OPS session, security version, finite deadlines, registered
Operations principal and matching LOCAL/TEST binding. Dispatch's private guard
uses existing Identity5279420865908921433 -> Network730021/1 locks and all current
finite exact-site grants. No Customer/Admin surrogate or transaction flags.

Confirm appends one immutable decision and matching receipt/audit, advances the
current pointer under custody/decision locks, and rejects any active allocation.
Same key/body/version recovers the original result; changed binding conflicts.
Deferred completion rechecks session/grants/site/current route/held binding and
the exact decision/audit receipt at commit, rolling back all effects on failure.
The original Booking/service/destination/price, custody and Tracking are untouched.
Current Coverage is read through Nam's existing public port in the same issued
physical transaction; it is never repricing or a caller-supplied authority.

Required acceptance before activation/completion: Java/source/closed HTTP tests,
PG18 fresh + V58 upgrade/old checksum and ACL preservation, owner/PUBLIC/direct
relation denials, forged/expired/revoked/cross-site authority, route stale,
initial/re-sort history, original-key conflict/recovery, allocation denial,
concurrency and forced late audit/authority/route rollback; real original
Personal/Business UI/HTTPS/PG, required CI, legal merge and postmerge. These are
planned criteria, not test receipts. Sorting defaults disabled; no grants seed.

Coverage correction03/12: original Nam producer2c5c1f9 is normal-integrated with
21 owner wiring and dd24's guard correction preserved. V59/V60 remain unreleased
drafts on retained targets (still V58); only released disposable tests/CI have
applied the drafts. Updating their closed internal facts before original-target
activation uses no repair/reset or edit to retained applied history. Native
late-expiry verification publishes real adjacent Coverage windows through the
existing protected administration path, stages under the first window, crosses
its expiry at commit, asserts full rollback, then retries the original command
under the next window. Actual focused Java21/PG18 proof PASS45 (12Coverage,7HTTP,24Architecture,
2PG including the genuine staged-window-expiry/rollback/original-key retry case),
source unchanged. Follow-up owner-only finite/closed metadata validation and
fresh/V58-upgrade/old-ACL proof PASS1. These scoped receipts do not establish
original-cohort native Sorting/Manifest UI/HTTPS acceptance or a deployment.

## OPS-06 concrete persistence contract — V60

Technical publication under Owner7371471168, applied as frozen V60 and
normal-integrated at e0fc8fb; the runtime receipts above qualify its execution.
Keep the same canonical NOLOGIN Dispatch owner, existing
runtime identity, trusted `pg_catalog` search path and schema-qualified SQL.
No new runtime relation privilege, role, login, membership or old-function ACL.

Exact new runtime EXECUTE allowlist:

- `dispatch.station_manifest_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)`
  returns JSONB. Arguments are actor/session/security version/environment/exact
  site, closed operation and input. LIST supports exact generated manifest code,
  DRAFT/SEALED, linkId, destinationSiteId and bounded UUID keyset pagination;
  DETAIL takes manifestId. ROUTES returns current directed Network references;
  ELIGIBLE returns current sorted decisions for a selected exact route, excluding
  another active allocation. COMMAND takes the original key; REPLAY takes the
  original operation/key/command. Reads require MANIFEST_READ plus the existing
  SITE_READ/INVENTORY_READ base; internal replay checks its original write/seal
  permission before returning anything. Returned results are site-scoped and
  contain no Customer PII.
  ROUTE is the closed internal current-route lookup with route/operation:
  READ requires MANIFEST_READ; CREATE/REPLACE/SEAL metadata requires the same
  explicit permission as that command, preserving write/seal-only API authority
  without implicitly granting Manifest reads. It returns only the typed directed
  Network route needed for owning Coverage resolution, not a Manifest or Parcel.
- `dispatch.station_manifest_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB,JSONB)`
  returns JSONB. Arguments add original key/requestId/CREATE, REPLACE or SEAL,
  the closed command and Workflow-resolved current facts. CREATE fixes a current
  directed route and an exact set (possibly empty, at most200 distinct items).
  REPLACE takes manifestId,
  expectedVersion and a distinct exact set of parcelId/decisionId/decisionVersion/
  handlingVersion references. SEAL takes manifestId/expectedVersion and the
  current exact set; it requires a nonempty set. HTTP accepts references only,
  never actor/session/environment/state/custody or source facts. CREATE/REPLACE
  require explicit MANIFEST_WRITE; SEAL requires explicit MANIFEST_SEAL, each with
  the same current finite site/base grants and OPS authority through commit.

Server-only Manifest Facts contain exactly route, coverage and items. The parent
coverage maps the current producer's four fields and is mandatory even for an
empty Draft. All selected fresh facts carry that same current window; native
completion checks its half-open real database-time validity before checking the
exact revision/set. Sorting's immutable birth window remains historical metadata:
selected parcel/Booking/handling/route fields must still match the current decision,
while a real adjacent current Coverage publication supplies authority for this
new command. It neither rewrites the old decision nor reprices the Booking.

Private persistence comprises a current Manifest identity/state/version pointer,
append-only revisions, normalized immutable revision items and a unique immutable
Seal event bound to its original command receipt. Current Manifest route identity
is fixed at creation; changing destination uses a new Draft after releasing any
old Draft items. Revisions store the exact typed route/version and selected
Sorting decision/version/handling facts. The V59 active-allocation table gains
the Manifest FK; it remains the single active-allocation index for each Parcel.
No allocation is created by a read. REPLACE atomically releases only removed
items of its own editable Draft and allocates its exact selected set. Another
Draft/Sealed allocation, unsorted/stale/wrong-site/wrong-route/current-custody
mismatch or duplicate reference rejects the whole command. Removing an item
allows a later explicit re-sort; a Sealed allocation cannot be released here.

V60 extends the V59 command receipt's finite operation/permission constraints and
its private deferred completion guard, retaining the existing Sorting branch and
all old function ACLs. Every new command has one immutable receipt and matching
mandatory audit; same original key/body returns its original result, a changed
binding conflicts. Seal creates exactly one immutable event and exact sealed
revision, advances the version and converts its existing allocations to SEALED
atomically. The event/receipt exposes manifest identity/version, origin/destination,
route version, exact parcel/decision set, actor/time and LOCAL_TEST provenance for
OPS-07. It creates no Transfer, departure, IN_TRANSIT, Tracking or payment fact.

HTTP binding will use the existing Operations site namespace: GET `/manifests`,
`/manifests/routes`, `/manifests/eligible`, `/manifests/{manifestId}` and
`/manifests/commands/{key}`; POST `/manifests`,
`/manifests/{manifestId}/items` and `/manifests/{manifestId}/seal`.
The separate Manifest command-recovery path preserves the existing Sorting
`/commands/{key}` mapping. Mutations retain UUID Idempotency-Key and `If-Match:
"iN"` (initial CREATE `i0`), closed bounded JSON and the existing native
Origin/CSRF/session guard. Errors remain400/401/403/404/409/412/428/503.
Every mutation body contains exactly route and items; manifest identity is taken
from the path and expected version from the conditional header. The route has
exactly destinationSiteId/destinationSiteVersion/originSiteVersion/linkId/linkVersion;
each item has exactly parcelId/decisionId/decisionVersion/handlingVersion.
Bodies are bounded at64KiB, duplicate fields/items are rejected, and selection
references are canonically sorted by Parcel UUID before hashing the command.
GET routes filters actual current Network choices through owning Coverage; a
bounded keyset page may contain fewer available options than its underlying
Network page, while retaining the real continuation cursor.
The web route `/ops/manifests` reuses the Operations shell and assigned Station;
it provides scoped list/search/filters, route and eligible selectors, exact Draft
editing, reload, explicit Seal confirmation and immutable detail/receipt. Unknown
outcomes retain the original request/key in memory and recover/retry that command.
`shipping.pilot.station-manifest-enabled` defaults false and additionally requires
all Sorting LOCAL/TEST gates. No grants are seeded.

Current Coverage must be resolved through its owning public port, not private
Merchant SQL. [Concrete producer gap7376046611](https://github.com/phamquoainam/logistics-capstone-project/pull/102#issuecomment-7376046611)
requests an owner-local validity-through-commit correction: the current V56
public query uses transaction start time. Current Network/IAM deferred guards
already use real current time. This gap does not authorize a hidden ACL expansion
or an edit to V56. Manifest implementation, genuine original Personal/Business
Draft/reload/Seal, concurrency/late rollback and sealed re-sort denial, exact-head
CI, legal merge and postmerge remain required; none are claimed by this section.

03/12 combined consumer proof: source after normal integration of6ab into PR103
passes focused31Java/PG cases (Coverage12, HTTP/gating16, PG3), source unchanged.
Two subsequent genuine native runs prove independent real Coverage expiry at
empty Draft and Seal completion, seven-table exact rollback, same-key retry/replay
under actual adjacent publications, and real finite Manifest-write-grant expiry
after staging with the same complete rollback. Four windows are published through
the existing protected administration API, using the original disposable browser
Booking/Intake/Sorting cohort; no fake clock/private Merchant seed or original
cohort replay. All seven old cargo/Tracking snapshots remain equal. These are
scoped component receipts, not original Personal/Business native HTTP/UI, required
full CI, legal merge or postmerge acceptance. Retained original targets remainV58.
