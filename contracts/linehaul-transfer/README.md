# OPS-07.a — M3 line-haul planning, LOCAL/TEST proposal

Decision ID: **M3-OPS07A-LOCAL-20261203**. **ACCEPTED LOCAL/TEST**.
Bounded owned5743 schema/runtime and genuine browser/native API/PG acceptance
are recorded below. OPS-07.a scoped DoD is met on normal-merged developd80c435
with actual-develop postmerge verification. Full M3/M4 and later physical workflow
remain separate. This does not activate another target.
This is the concrete first increment for `feature/ops-07`, based on actual
develop `396843179083ce9d34c1e6d93f4d523aa629dd2a`. Owner Hoang explicitly accepted
this exact bounded proposal in the current chat: “Chốt phạm vi LOCAL/TEST này,
triển khai tiếp.” This covers the three actions, four private Dispatch tables,
three runtime EXECUTEs and two private Identity bridges described below.
The M3–M4 goal authorizes
implementation and collaboration, but its section8 explicitly preserves this
security boundary. This disposition is not producer readiness, activation or runtime PASS,
and does not authorize later handover/receiving/release permissions or EXECUTEs.

Sources: [OPS-07](../../docs/tasks/02-hoang/OPS-07.md),
[CUR-06](../../docs/tasks/01-triet/CUR-06.md),
[increment handoff](../../docs/tasks/CONTRACTS.md),
[accepted M2 binding](../station-inventory/sorting-manifest-dependency.md#ops-05-06-actual-develop-e0fc8fb).
The unmerged TRH proposal in PR60 is historical design input; its proposed runtime
table grants, transport authority and partial receiving policy are not activated.

## Existing outputs and remaining implementation

M2 OPS-04/05/06 and Nam CUS-05.c are integrated and verified. Existing
`StationManifest` supplies the immutable seal, version, route and exact set;
`StationInventory`, `StationParcelReads`, `OperationsCoverageReads` and
`StationNetworkRoutes` supply owning current facts. Existing native `OPS` and
`COURIER` admission and SYSTEM Workforce invitation/grant/revoke remain canonical.
V59/V60 are applied/frozen. No new authentication engine or custody balance is needed.

Triet PR101 exact `85b6f2db4b3f94a1bd6ad79b1ca4b76626f0f180` has a fixture-only
`CourierLinehaulService`/`LinehaulTransport`. It has no genuine Trip/assignment
backend to consume. Its UI tests are useful scoped evidence, not real handover.

This increment delivers persisted planning/assignment and genuine assigned-trip
reads. Native handover acknowledgement, departure, arrival, receiving and release
remain subsequent operations; no fixture transition is accepted as their source.

## Bounded first-increment policy

- Create a trip from one existing **SEALED, nonempty** Manifest, exactly its seal
  ID/version, origin/destination, route and complete distinct Parcel set. Bound is
  **1–200**, inherited from applied V60, superseding the old proposal's 100 limit.
- Origin is the existing active Station; destination is its exact active direct
  Station/Hub destination. No client-selected substitute route/site/Parcel set.
  Current owner Coverage/Network validity is required at planning commit. A
  historical seal itself does not expire or become rewritten when Coverage changes.
- Validate current Station custody and all existing sealed Parcel allocations;
  preserve the immutable booked price, handling facts and M2 decisions/seal.
- One active trip allocation per sealed Manifest. Creating another trip against
  the same active allocation conflicts atomically, including concurrent requests.
- Creation includes one explicitly selected eligible Driver and yields
  **ASSIGNED**. Assignment changes are versioned and allowed only before genuine
  handover; revoke the prior assignment's resource access immediately. No implicit
  driver selection, workload engine, vehicle provider, cancellation or rerouting.
- Assignment creates no custody movement, physical proof, IN_TRANSIT, Customer
  Tracking milestone, money fact or automatic downstream dispatch.
- This first direct leg does not authorize multi-hop shortcuts. Later legs must
  consume actual receiving/current-holder facts and an approved route transition.

## Exact new action authority

| Subject | New action | Required current authority |
|---|---|---|
| OPS Staff | `TRANSFER_READ` | explicit origin-site grant plus existing SITE_READ, STATION_INVENTORY_READ and STATION_MANIFEST_READ for the reused source readers |
| OPS Staff | `TRANSFER_PREPARE` | explicit origin-site grant; same source-read prerequisites; does not imply TRANSFER_READ or any handover permission |
| COURIER Driver | `LINEHAUL_TRIP_READ` | explicit finite grant plus SITE_READ at **both exact origin and destination**, current active COURIER principal, and the trip's current assignment to that same account |

No role label, SYSTEM/Admin read, M2 write/Seal grant or caller-supplied driver ID
is authority. SYSTEM IAM's existing native grant/revoke workflow provisions these
three actions; it keeps its current actor isolation, reason, optimistic versions,
mandatory audit, session/refresh revocation and exact-site boundary. Courier grants
cannot contain OPS actions; OPS grants cannot contain LINEHAUL_TRIP_READ.
No new purpose, region/global scope, role, login, membership or standing grant.

Eligible-driver lookup exposes only canonical accountId/displayName and an opaque
current eligibility revision, filtered to the exact route's two sites and these
explicit grants. It does not expose email, contacts, IAM grants or all Staff records.
It is a new bounded disclosure requiring this disposition, not reuse of SYSTEM IAM
directory permission. Driver eligibility and assignment are rechecked at commit.

## Concrete proposed wire

All objects are closed JSON; IDs are canonical nonzero UUIDs. Page limit1–50,
UUID keyset cursor, code filter trimmed/max80, no unsupported filters ignored.
Every success/denial has no-store and the existing transport security headers.

| Method and path | Exact input / result |
|---|---|
| GET `/api/v1/ops/sites/{siteId}/transfers` | query `code?,driverId?,after?,limit?`; scoped Page of Trip summaries |
| GET `/api/v1/ops/sites/{siteId}/transfers/eligible-manifests` | `after?,limit?`; genuine SEALED, currently held, unallocated sources |
| GET `/api/v1/ops/sites/{siteId}/transfers/drivers` | `manifestId,after?,limit?`; minimal eligible Driver page |
| POST `/api/v1/ops/sites/{siteId}/transfers` | `{manifestId,manifestVersion,sealId,driverId}` → Trip and immutable command receipt |
| GET `/api/v1/ops/sites/{siteId}/transfers/{tripId}` | Trip detail, exact expected set and current assignment; no private owner/financial fields |
| POST `/api/v1/ops/sites/{siteId}/transfers/{tripId}/assignment` | `{driverId}` → versioned Trip and receipt; old assignment becomes inaccessible |
| GET `/api/v1/ops/sites/{siteId}/transfer-commands/{originalKey}` | original actor/site/key receipt and original result, subject to current TRANSFER_PREPARE; never another actor's operation |
| GET `/api/v1/courier/trips` | Bearer COURIER session; `after?,limit?`; only current actor's assigned trips |
| GET `/api/v1/courier/trips/{tripId}` | same native admission plus current assignment/two-site grants; detail with exact immutable manifest/seal/set |

Ops commands require original UUID Idempotency-Key and `If-Match: "iN"`
(`i0` for create); body bound64KiB. Reassignment additionally requires the current
Trip version. Original-key same-input recovery precedes fresh-fact/stale-version
checks after current action authorization. Changed input conflicts. The receipt
retains its original committed result; clients reload current Trip after recovery.
Unknown result uses original-key recovery, not a fresh operation key.

The exact closed structural definitions are in [planning.schema.json](planning.schema.json).
Versions are positive JavaScript-safe integers; UUID keys/cursors are canonical
lowercase and nonzero. Ops Page is `{siteId,items,total,nextAfter,canPrepare}`;
Driver Page is `{items,total,nextAfter}`, with counts scoped before pagination.
Trip detail includes `{id,code,version,state,manifestId,manifestVersion,seal,
route,assignment,items,createdAt,updatedAt,provenance}`. Reuse the existing M2
`StationNetworkRoutes.Route` and source identities. The wire seal deliberately
narrows `StationManifest.Seal` to `{id,manifestVersion,sealedAt}`; it omits the
Ops actor and operation key. Assignment is `{id,version,driverId,driverDisplayName}`.
Each item is `{parcelId,shipmentId,barcode}`. Barcode labels are resolved
through owning Orders ports inside the issued scoped callback, not invented from
client data or copied into a second mutable cargo model. Driver responses omit
Ops actor/request IDs and command/audit receipts. Schema validation alone does
not authorize reads or prove current custody/route/assignment, cross-field seal
identity, unique Parcel identity or exact-set equality; owning live ports/SQL and
negative/rollback/race tests must prove those semantic constraints.

Errors:400 VALIDATION_FAILED;401 SESSION_INVALID;403 AUTHORITY_REQUIRED;
404 RESOURCE_NOT_FOUND for non-owned assignment/site/resource;409 STATE_CONFLICT,
IDEMPOTENCY_CONFLICT or ROUTE_STALE;412 PRECONDITION_STALE;428 precondition missing;
503 TRANSFER_UNAVAILABLE. Unavailable never becomes an empty successful trip list.

## Exact protected persistence/ACL delta for decision

Published forward version is **V61**, now applied and frozen on owned5743:
SHA256 `3fbd614523bb494904c93f51e908036ca0eabc1db65a41d854e1505eeabce8e8`.
Nam coordinates V62/V63 and target19443 independently; neither an unverified
second-target activation nor an out-of-order migration is authorized here.
No V1–V61 edit, repair, reset or drop of historical business data.

1. Four private Dispatch relations: `linehaul_trip`, immutable
   `linehaul_trip_revision`, immutable `linehaul_trip_assignment`,
   `linehaul_manifest_allocation` (unique Manifest and active Trip binding).
   Current Trip revision/assignment use deferred matching FKs; source seal/version
   reference the applied M2 records. No second Parcel inventory/current-holder table.
2. Reuse `station_command_receipt` and `station_command_audit`. Extend closed
   operation/permission checks only for TRIP_CREATE/TRIP_REASSIGN with
   TRANSFER_PREPARE. Extend the private completion guard for those operations;
   leave every M2 branch, owner, OID/ACL and mandatory audit condition intact.
3. Extend existing Workforce permission constraints/closed allowlists for the
   three action codes above, with exact purpose restrictions and existing site
   capability validation. Preserve every existing permission and guard. Forward
   replacements of `identity.prepare_workforce_site_change`,
   `dispatch.grant_workforce_site`, `dispatch.guard_operational_site_assignment`
   retain their owner/signatures/ACLs; no old-function privilege grant.
4. Two new **private Identity-owner** bridges, granted only to the existing
   canonical Dispatch NOLOGIN owner, never runtime/PUBLIC:
   `identity.linehaul_courier_session_bound(UUID,UUID,BIGINT,TEXT) RETURNS BOOLEAN`
   and `identity.linehaul_driver_snapshot(UUID,TEXT) RETURNS JSONB`. Reuse existing
   native eligibility/account/session/credential checks; the second returns only
   the eligible Driver tuple above, and Dispatch filters the current two-site grants.
5. Runtime receives **exactly three new closed EXECUTEs**, owned by the existing
   canonical Dispatch NOLOGIN owner, SECURITY DEFINER with search_path=pg_catalog:

```sql
dispatch.linehaul_trip_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) RETURNS JSONB
dispatch.linehaul_trip_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB) RETURNS JSONB
dispatch.courier_linehaul_trip_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB) RETURNS JSONB
```

The staff read function's closed operations are LIST/DETAIL/ELIGIBLE/DRIVERS/
COMMAND/REPLAY; command is CREATE/REASSIGN. Courier read is LIST/DETAIL only.
All SQL is schema-qualified. Runtime/PUBLIC get **zero new relation SELECT/DML,
schema CREATE, private-helper EXECUTE or role membership**. Revoke PUBLIC EXECUTE
on every new function; private trigger/helper functions remain inaccessible.

## Transaction, activation and acceptance

Use the existing physical READ_COMMITTED callback transaction from native
Identity admission. Keep the existing Identity authority lock5279420865908921433
then Network lock(730021,1), followed by sealed Manifest, Trip/assignment and sorted
canonical custody rows. No second connection, REQUIRES_NEW, untrusted no-op Access
callback, fake context or private Orders SQL. Native authority, finite grants,
Driver eligibility, current source and assignment must remain valid through commit;
revoke/expire/race and failed audit/receipt roll back the complete command.

Default-off flag `ARGOPOST_LINEHAUL_PLANNING_ENABLED=false`; require all existing
native Staff/Workforce/M2 gates and matching LOCAL/TEST/SANDBOX bindings. Production
is denied. First activation only on the existing owned5743 and authorized Nam19443
targets after compatible migration/native setup coordination. Do not access Nam's
credentials or mutate his target on his behalf. Preserve all volumes/cohorts.

Tests must cover fresh/upgrade migrations and unchanged old checksums/ACL/roles;
zero private runtime DML; exact three EXECUTEs; native positive Ops-create/read and
assigned Driver reads; wrong-purpose/site/driver/forged access; stale/duplicate/
concurrent allocation/reassignment; real finite-grant/Coverage expiry at commit;
audit/receipt rollback and original-key response-loss recovery. Confirm no custody,
Booking, price, payment or public Tracking changes. Reuse genuine M2 seals and
retain original IDs. Required CI, normal merge and postmerge UI/API/PG evidence
remain mandatory; later full M3/M4 E2E and fresh M4 cohorts remain outstanding.

Hoang owns this producer. Triet keeps Mobile/driver actions; Nam keeps Customer
event consumption. After source + contract + scoped tests are genuinely available,
publish exact SHA/PR/wire and limitations to PR101 and the relevant Nam handoff.
No proof/departure/arrival/receipt is fabricated to advertise producer readiness.

The owning `StationParcelReads.Access/get()` contract on developc360da8 now
documents bounded assigned native Courier compatibility: exact current assigned
TripView, both finite end-site grants, original held Manifest set and the same
physical transaction; no
`resolve()`/arbitrary barcode lookup, customer data or new Orders DB privilege.
Nam's [bounded compatibility disposition](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7387005471)
confirms existing `get()` is technically compatible under those exact caller
conditions; no new issuer, ACL or authority is approved or needed. Native
Courier→TripView→Orders.get positive/foreign/old-Driver checks passed in the
genuine M2-cohort PostgreSQL continuation at source4e666bd. This is scoped component
evidence, not positive native HTTP/Mobile acceptance. `shipping.pilot.linehaul-courier-labels-enabled`
stays false by default; disabled Courier detail returns `TRANSFER_UNAVAILABLE`
before invoking Orders. The main planning flag may independently enable Ops planning and native
Courier summary lists on an authorized LOCAL/TEST target. Both flags default false.
This boundary is not another Owner approval round or a substitute for completing
Courier detail acceptance.

Current [PR106 runtime evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7388020025):
normal-merged developd80c435 on original5743, exact tested head4f6e6d6 required
CI5/5 SUCCESS. Independently verified PG artifact15798720825 SHA256
`6c6a51ea2b98d7d37de0e95697c99855e7de33b418b02d4b6e005d5bfbec7a71`:
1608discovered/1603PASS/5allowed skips/0problems; all previous cases retained.
Earlier4e666bd/36f9b98 evidence remains in that same chronological PR record.

Owner explicitly confirmed the exact two-Courier/13-scope45-minute LOCAL/TEST5743
acceptance. Actual IAM/SMTP/native activation and12distinct genuine premerge
browser/native API groups PASS, including real after-commit response loss and
original-key browser recovery, versioned reassign/current/foreign/old-Driver,
replay/conflict/stale/purpose denial, reload/filter/mobile390 and revoked UI clearing.
Actual-develop postmerge8groups PASS using the same two existing Couriers; no new
account, Trip, planning command or physical mutation. SELECT-only read-back proves
one Trip/two revisions/two assignments/one allocation, complete receipt/audit pairs
and exact2original Parcels. Both finite windows revoke all13scopes, disable both
Couriers and end with0effective scopes/raw/current sessions/refresh.152old business
tables unchanged+2shared receipt/audit tables append-only; no Booking-price, custody,
financial or Tracking movement. All58history entries/eight volumes retained.

Postmerge checkout differed only in V61 CRLF. The main Git tree and all1624compiled
production classes were identical; the verified4f6e6d6 payload was reused with its
builtSource recorded separately, preserving all58migration bytes and frozenV61
SHA2563fbd. No SQL source edit, repair or migration rerun. Backend/web revision
labels/source binding are actual developd80c435; fresh Web and real API/PG smoke
confirm the deployment. Synthetic/test-only operators/evidence remain outside core.

OPS-07.a meets its scoped DoD and supplies the normal-integrated producer for
CUR-06. Parent OPS-07 remains IN_PROGRESS; .b/08/09 physical permission/proof,
Mobile consumer/DEV-01.b and same-target M3/M4 E2E remain incomplete. Neither
assignment nor the completed .a acceptance authorizes handover/receiving/release,
fabricated source events or Production. Task Directory closure is synchronized through normal PR110/8938662,
exact5/5 required CI and digest-qualified PG1603+5. Production trees/config are
identical to actual runtime d80 and its two healthy images; docs-only acceptance
reuses that genuine runtime proof without new actors/grants/business mutations.


## OPS-07.b — accepted LOCAL/TEST5743 scope

Decision **M3-OPS07B-LOCAL-20261204**, ACCEPTED by Owner Hoang on 04/12/2026 in
this chat: “Chốt đúng phạm vi LOCAL/TEST5743 này”.
[Exact accepted proposal](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7399441908).
This grants the bounded implementation/activation and verification delta below;
it does not imply source readiness, successful activation, runtime acceptance or
Production. Physical activation still requires the genuine Mobile and historical
receipt dependencies described here. No version is reserved or applied by this record.

**Accepted bounded OPS-07.b scope.** Builds on normal PR106/developd80c435. .a genuine12 premerge +8actual-develop groups/PG/cleanup PASS; exact4f CI5/5/PG1603+5 verified. README closure PR110 is docs-only; parent/M3/M4 remain incomplete.

**Physical policy accepted for LOCAL/TEST5743:** Driver performs genuine native seal/each-distinct-Parcel scans and its authenticated manual vehicle/load checklist/confirmation; origin Operations performs its own scans and final confirmation. Server derives actor/purpose/session/request/time and immutable source bindings. Driver acknowledgment alone leaves holder at Station. The final two-sided transaction must recheck both current native sessions/credentials/finite grants, current assignment revision, exact sealed set/current origin holdings/route under existing Identity→Network→Trip/sorted-custody locks. Only then persist one immutable handover/receipt/audit and change holder to the assigned Courier, state HANDOVER_CONFIRMED. Departure/arrival/receiving/Delivery/POD are subsequent genuine owner workflows; no server-fabricated Driver proof or automatic IN_TRANSIT/Hub holder. Manual checklist is an authenticated LOCAL/TEST attestation, not an external vehicle/sensor/signature-provider claim. No new provider or Production activation.

**Exact accepted schema/authority delta:**
- Two new finite action codes: OPS TRANSFER_HANDOVER at the exact origin; COURIER LINEHAUL_HANDOVER at that origin plus existing SITE_READ/LINEHAUL_TRIP_READ at both exact endpoints/current assignment. No purpose/login/role/membership/global scope.
- Evolve the existing dispatch.pilot_custody projection with current_holder_kind, current_site_code, current_courier_id, custody_version, current_movement_id. Keep every original acceptance/scan/site/actor/time/FK immutable; initialize only from genuine initial acceptance, never invent carrier-site IDs or events. Exactly one current holder per Parcel. Existing initial INSERT must initialize only the valid initial Site projection; no caller-supplied holder shortcut.
- Five private Dispatch relations: linehaul_handover_scan, linehaul_handover_confirmation, custody_movement, custody_movement_item, linehaul_shipment_occurrence. Immutable scans/confirmations bind actor/session/Trip+assignment revision/seal/set/operation receipt; movement+items+current projection+receipt/audit are atomic. Each affected Shipment gets a genuine persisted unique occurrence ID in the same physical commit, unique(movement,Shipment), exact Parcel subset/causal references, retained commit-ordered position; no per-Shipment ID synthesized on read from a shared Trip event.
- Decouple Trip lifecycle version from assignment revision via forward replacement of linehaul_current_assignment and the Trip-revision assignment composite FK, retaining all old rows/IDs/versions. New UNIQUE(id,trip_id) assignment identity supports physical revisions without inventing a new assignment. Forward-update the closed Trip/completion/current-holder guards, M2 current-inventory/sort/manifest predicates and Network open-custody predicate together; historical receipt/read authorization remains distinct from present holder. Frozen V1–V61 source bytes and old function identity/owner/ACL remain intact.
- Existing canonical NOLOGIN owner already owns custody/Trip/receipt (actual catalog verified); no new column-UPDATE grant/role/membership or Runtime SELECT/DML on the five new private tables. Reuse station_command_receipt/audit with purpose-specific closed scan/confirmation operations; preserve every old branch/audit/replay condition.
- Exactly five new closed Runtime EXECUTEs, existing canonical NOLOGIN owner, SECURITY DEFINER/search_path=pg_catalog, zero PUBLIC EXECUTE:
  1. dispatch.linehaul_handover_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)
  2. dispatch.linehaul_handover_ops_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB)
  3. dispatch.courier_linehaul_handover_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB)
  4. dispatch.courier_linehaul_handover_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB)
  5. dispatch.linehaul_occurrences_read(TEXT,TEXT,UUID,BIGINT,INTEGER)
  Human command operations are only SCAN/CONFIRM, reads LIST/DETAIL/own original-key recovery. The fifth is an explicitly internal existing-DB-principal metadata reader, no HTTP/user-identity impersonation: only committed occurrence ID/position/Shipment/exact Parcel subset/type/time/site-code/causal reference, bounded page<=50, installed-environment check. No actor/proof/contact/address/price/PDF or generic query.
- One new private Identity Boolean bridge identity.linehaul_source_environment_bound(TEXT), available only to the existing Dispatch NOLOGIN owner, not Runtime/PUBLIC. It binds the internal metadata reader to the actual existing approved local installation/environment; no new trust key/issuer/human or machine account.

**Concrete wire/activation boundaries:** reuse current native OPS/COURIER ingress/physical transaction and Ops shell. Add GET handover-workspace list/detail, POST handover scans/confirmations and own original-key recovery under the exact native Trip/site. Bodies contain scan/proof references, not actor/holder/time/state authority; original UUID key/If-Match/closed JSON/recovery preserved. Physical DTO has an explicit separate handover contract; .a v1 never falsely reports ASSIGNED after physical completion. Backend/Operations producer belongs Hoang; genuine Mobile scan/checklist/confirmation belongs Triet. Source metadata never becomes notification/public/recipient authority by itself; Nam rechecks current owner/initial Owner/Shipment read and dedups before acknowledgment/retry/publish/read.

**Forward ordering/dependencies:** no version is reserved here. Only an actually free forward slot after canonical Nam V62/V63 may be used, sequentially, no repair/out-of-order. Proposal includes mirroring the already accepted V62 reference and V63 metadata dependency onto this named5743 before the later .b migration: V63 only notification.shipment_notice Runtime SELECT/INSERT and column UPDATE(state,attempts,next_attempt_at,failure_class,published_at,read_at), as accepted in Nam's existing contract; no additional Notice/Finance/DB authority. Public/Inbox/worker flags remain off until genuine source/recipient composition. No use of Nam19443 credentials/target.

**Same approved actor cohort for .b acceptance:** reuse original Ops + the same two synthetic Couriers, no new account. Max45-minute windows: Ops original five .a actions + TRANSFER_HANDOVER (6); each Courier's four endpoint read grants + LINEHAUL_HANDOVER at origin (5each), total16temporary scopes. Revoke/logout/disable those two Couriers after each acceptance window, retain audit and genuine physical state; cleanup must never reset custody/history. Default-off b/source flags, LOCAL/TEST5743 only. Physical activation additionally requires the real Mobile confirmation source and effective historical-label/receipt bindings; no constructed callback or fixture is runtime acceptance.

Verification: fresh/forward migrations and unchanged old grants/checksums/fields; no raw Runtime private DML; genuine wrong-purpose/site/Driver/seal/missing-extra-duplicate/stale/reassigned/revoked/expired/audit-failure rollback; exact-set/one-holder/concurrent finalization/original-key response-loss recovery; no movement on one-side acknowledgment; stable retained Shipment occurrences; old price/financial/Tracking snapshots preserved; actual UI/native/PG/cleanup, required CI/normal merge/postmerge. Missing recorded-label consumer/Driver source only blocks the dependent activation/acceptance; independent implementation/tests may now proceed under this exact accepted scope. This is the existing contract/PR coordination, not a new governance/reviewer chain.

### OPS-07.b native wire and implementation checkpoint

The separate [handover-v1 schema](handover.schema.json) supports `ASSIGNED` and
`HANDOVER_CONFIRMED`; planning-v1 remains unchanged. Trip lifecycle version may
advance independently of the immutable assignment revision. Both versions bind
the persisted source. Existing planning-v1 routes must never disguise a completed
handover as an `ASSIGNED` current Trip.

| Method/path | Closed input/result |
|---|---|
| GET `/api/v1/ops/sites/{siteId}/handovers` | `after?,limit?` (1–50), `OpsTripPage` with current `canHandover` |
| GET `/api/v1/ops/sites/{siteId}/transfers/{tripId}/handover` | `Workspace`, current Trip ETag |
| POST `/api/v1/ops/sites/{siteId}/transfers/{tripId}/handover/scans` | `ScanRequest`, immutable own-operation `Result` |
| POST `/api/v1/ops/sites/{siteId}/transfers/{tripId}/handover/confirmations` | empty `OpsConfirmRequest`; final two-sided transaction only |
| GET `/api/v1/ops/sites/{siteId}/handover-commands/{originalKey}` | original actor/site/key `Result`, current original action required |
| GET `/api/v1/courier/handovers` | `after?,limit?`, current native actor's `CourierTripPage` |
| GET `/api/v1/courier/trips/{tripId}/handover` | `Workspace`, current assignment and both exact endpoint read grants |
| POST `/api/v1/courier/trips/{tripId}/handover/scans` | `ScanRequest`, original native actor/key `Result` |
| POST `/api/v1/courier/trips/{tripId}/handover/confirmations` | `CourierConfirmRequest`, never a custody transition by itself |
| GET `/api/v1/courier/linehaul-commands/{originalKey}` | own original-key `Result`; no caller-selected actor/Driver/site |

These paths define the implementation contract; they are **not implemented or
activated endpoints at this checkpoint**. Existing `.a` routes continue unchanged.
POST uses original nonzero canonical UUID `Idempotency-Key` and current Trip
`If-Match: "iN"`; recheck source/assignment/set and native authority. Scan body is
exactly `{kind:"SEAL",value:<seal UUID>}` or
`{kind:"PARCEL",value:<canonical AP-P barcode>}`. Match only the issued exact
expected set through owning Orders labels; no arbitrary lookup/synthesized label.
Driver confirmation requires literal `vehicleChecked:true,loadChecked:true`, an
authenticated manual checklist. OPS confirmation is `{}` after its own scans.
Client actor, holder, timestamp, route, state or substitute expected set are denied.

`Workspace.scans` belongs only to the caller/current assignment; `driverConfirmed`
is a server fact and `canHandover` a current UI capability, never submit authority.
Scans/Driver confirmation retain their original result/version without inventing
a Driver assignment. Reassignment invalidates earlier scans/confirmation. Only
final OPS confirmation advances to `HANDOVER_CONFIRMED` and changes holder in the
same transaction. Same-key original-input replay retains the receipt; changed
binding conflicts; response loss recovers the original key. Error vocabulary/status
remains the existing planning contract.

`LinehaulHandover` is public owning-contract preparation. Its issued view separates
current-held proof from recorded-own-receipt proof; arbitrary callbacks are never
issuers. `LinehaulOccurrences`/JDBC use only the approved closed
`dispatch.linehaul_occurrences_read(TEXT,TEXT,UUID,BIGINT,INTEGER)` on the existing physical
READ_COMMITTED connection. Minimal persisted ID/position/Shipment/Parcel/causality
metadata supplies no HTTP/recipient authority, acknowledgment or worker.
`ARGOPOST_LINEHAUL_HANDOVER_ENABLED`/`ARGOPOST_LINEHAUL_SOURCE_ENABLED` default false,
inheriting existing native planning/environment/SANDBOX gates. Missing schema/source
is unavailable, never an empty successful feed.

Checkpoint: eight new adapter/config unit cases, two unchanged planning config
cases and24architecture cases PASS; three focused report source/inventory/negative
guards PASS; planning36/handover37 strict structural checks PASS. Fixtures are
component evidence, not genuine handover/retained occurrences. No new migration,
EXECUTE, IAM action, actor/grant, worker or custody fact has been applied on5743.
Physical owner functions, forward fresh/upgrade/ACL/transaction tests, genuine
Ops UI/Mobile/PG acceptance, required CI/merge/postmerge remain incomplete.


OPS-07.b adapter checkpoint after compatible Nam integration: normal merge
0bec7de preserves be5ce84/PR108 and all source/report/evidence cases.22 focused
combined tests PASS, including V60→V61 PostgreSQL ACL/history upgrade, owning
Orders label/routing and source adapter/configuration. The closed handover JDBC
adapter now binds the four approved function signatures to original native IDs,
the same writable READ_COMMITTED physical connection, current SQL rechecks at
commit, original-key recovery and lifetime-bound held/recorded views. It validates
scan/checklist/version/key inputs before owner calls and never lets OPS submit
Driver proof. Completed workspaces cannot offer another handover. No new human
HTTP/workflow or source worker is wired, and absent owner functions fail closed.
40 focused handover/source/config/planning/architecture tests and3report guards
PASS; planning36/handover37 strict schema checks PASS. Combined required inventory
is H2984+17 and PG1635+5, with no cases/skips removed; full new-head CI is separate.
No forward migration or physical SQL command is yet applied/published, no actual
two-sided Mobile/Operations/custody acceptance claimed. The next implementation
is the accepted V64 current-holder/command/completion delta; draft assembly is
kept outside Flyway until complete and tested. Nam's owning recorded-label port
and Triet's genuine Mobile confirmation remain dependent activation requirements.


### OPS-07.b V64 / native API implementation checkpoint

Owner explicitly accepted **M3-OPS07B-SOURCE-QUERY-20261204** on04/12/2026:
[exact amendment](https://github.com/phamquoainam/logistics-capstone-project/pull/111#issuecomment-7400254237).
It replaces only the fifth unpublished prototype; exactly five Runtime EXECUTEs
remain. `LinehaulOccurrences.read(after,limit)` stays compatible;
`forShipment(shipmentId,after,limit)` uses the private Shipment/position index and
`find(eventId)` uses the persisted occurrence primary key. The closed SQL arguments
are environment, mode `FEED|SHIPMENT|EVENT`, selector UUID, after and limit.
FEED requires null selector; SHIPMENT requires a nonzero exact Shipment UUID;
EVENT requires a nonzero event UUID, after0/limit1. Pages remain bounded<=50.
All modes return the same metadata allowlist, exclude the caller's uncommitted
rows, and use one statement snapshot for page/lookahead. No recipient authority,
worker, public projection, HTTP metadata endpoint or extra data is granted.

The new forward **V64__linehaul_two_sided_handover.sql** implements the accepted
five private relations/current holder projection, two finite action codes, native
scan/confirmation commands, atomic final origin transaction, immutable own receipt
and retained per-Shipment occurrence. Old migration source/checksums, function
identities/owners/ACL and role membership are preserved. Assignment revision is
independent of Trip lifecycle version; M2 inventory/sort/manifest and Network open
work use the actual current holder. The original acceptance anchor is immutable.
V62/V63 are integrated from Nam before V64; V64 is still unapplied on5743.

`LinehaulHandoverWorkflow` and `LinehaulHandoverHttp` implement the ten exact wire
routes above using existing native OPS/browser and COURIER ingress. Closed bodies,
original UUID key/If-Match, literal Driver checklist, current source/exact-set/
assignment/action/session checks, safe errors and owning Orders labels are retained.
The feature/source flags remain default off. Source implementation does **not**
mean these paths are live on the original5743 target, whose actual source remains
normal-developd80/OPS-07.a with all temporary scopes cleaned up.

Evidence:58 focused HTTP/native ingress/source/configuration/architecture cases
PASS;3 exact report guards PASS; frontend typecheck/lint and5Workforce units PASS.
Fresh/forward V63-to-V64 preservation/five-execute checks and genuine upstream
Booking/Intake/Seal-native-component continuation PASS, including two-sided custody,
original-key replay, own recorded labels and global/Shipment/event lookup equality.
The native verifier/manual inputs in that continuation are component fixtures,
not genuine Mobile or original5743 runtime acceptance. Race/late-audit rollback,
independent physical commit ordering, full Ops UI/Mobile, required exact-head CI,
normal merge/postmerge and same-target M3/M4 remain separately required.

Remaining completed-origin detail label binding for another authorized OPS actor
is coordinated with Nam; own receipt proof never grants another actor's receipt
or substitutes for current-held authority. OPS-08 has no live arrival/receiving
producer yet; HANDOVER_CONFIRMED is never IN_TRANSIT, arrival or Receiving.


Final backend checkpoint:60/60 source-unchanged focused cases PASS in private
`transfer-focused-54e9af36228b4957bd56fdac6c25c1f0`, including exact catalog index
keys/five-argument function, fresh/forward preservation and actual native owning
workflow continuation. Same-key finalization races return one physical effect;
late audit failure rolls back holder/movement/occurrence/Trip revision/receipt.
The compatible `.a` issued `RecordedView` now binds its own original receipt on the
live physical transaction and reads only Nam's recordedLabels; genuine post-handover
`.a` recovery equals its pre-handover result. This repairs an affected historical
receipt gap without pretending original custody is current. It adds no DB authority.
Independent two-movement commit ordering and real Mobile/runtime remain unproven.
