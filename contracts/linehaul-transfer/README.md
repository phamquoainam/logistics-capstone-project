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


Ops handover UI source checkpoint —04/12/2026: `/ops/handovers` reuses the existing
Operations shell/site selector. It displays assigned/completed Trip metadata,
current own seal/Parcel scans, separate Driver confirmation, final OPS action and
own immutable receipt. Closed native client validates physical vs assignment
versions without weakening planning-v1. Unknown outcomes retain the exact original
key/body/If-Match; no automatic mutation retry. Original receipts are displayed as
history and current workspace/list are refreshed separately. A failed current read
cannot turn known commit into unknown outcome or claim historical Station custody.
401/403 clear cargo/receipt; unavailable source is not successful empty data.
Typecheck/lint and both bundles PASS;15 focused frontend units PASS (5handover,
5planning,5Workforce);8 intercepted browser UI cases PASS (4handover+4planning),
covering independent Driver fact, lost-response recovery/current-read unavailable,
revocation cleanup and390px layout. These are explicit presentation fixtures,
not Mobile or original5743 runtime evidence. Earlier failed locator results are
preserved privately; the select locator now uses its actual accessible combobox
role/name, with no timeout/retry/assertion weakening. Backend60-case evidence at
71fa3e7 remains compatible; required new-head CI and genuine scoped DoD remain open.


### OPS-07.b independent producer commit ordering — verified component checkpoint

`linehaulIndependentPhysicalCommitsRetainOrderedShipmentFeedAcrossReaderRestart`
passes on source-unchanged isolated PostgreSQL18 in private evidence
`transfer-focused-f3099c8598da4d7383b7ca4970d8b472` (1 executed/1 PASS/0 skips).
Two independently browser-booked two-Parcel Shipments pass actual intake,
sorting, sealing, assignment and owning native handover commands. Actual PostgreSQL
writer PIDs prove writer B blocks behind writer A: before A commits the reader sees
no occurrence; with A committed/B uncommitted it sees only A; polling after A's
position returns B after its independent commit. The two persisted event/movement
identities and exact Shipment/Parcel bindings remain distinct and stable on
original-key replay, fresh indexed Shipment/event reads and a new external Runtime
reader process. All four current holders are the assigned Courier; immutable
Booking/price/UNPAID/Orders Tracking and Seal history remain unchanged during handover.

Native verifier/checklist inputs remain component fixtures. The external reader
process proves persisted source behavior, not a restarted Mobile/backend consumer,
recipient delivery or original5743 physical runtime acceptance. The two earlier
fixture-scope failures are retained privately; expired ACTIVE Manifest grants are
renewed only by canonical SYSTEM revoke/regrant, with no direct state edits.
Reviewed required inventory becomes IdentityGrant537, H2=993+17allowed skips and
PG=1647+5allowed skips; these are discovery expectations, not full CI PASS.

Retained-feed cursor clarification: `nextPosition` is a bounded-page lookahead,
not a durable acknowledgment or permanent end-of-stream marker. A consumer stores
the last atomically processed occurrence position together with its own dedup/
effect, and polls again after that position even when the previous page had no
lookahead. An empty read keeps the existing cursor. Shipment/event queries remain
indexed owning reads; do not build a process-local UUID cache or rescan the global
feed per notification. No source ACK, recipient authority or worker is introduced.

### OPS-07.b completed-origin detail — verified compatible fix

Normal develop3f70669/PR108 now supplies Nam's separate `originTransferLabels`.
Dispatch issues `View.requireCommittedOrigin` only inside a live exact-origin OPS
DETAIL callback for a genuine committed movement/Trip/Seal/exact Parcel binding.
It cannot be obtained from an ASSIGNED Trip, Courier context, COMMAND/own receipt,
wrong Shipment binding or escaped callback. The existing four read prerequisites
remain SITE_READ + STATION_INVENTORY_READ + STATION_MANIFEST_READ + TRANSFER_READ
at that exact origin; no write permission or another actor's original-key receipt
is disclosed. Current-held and OWN recorded-receipt proofs remain distinct.

Fresh native PostgreSQL continuation PASS (1 executed/0 skips/source unchanged),
private evidence `transfer-focused-eccdbb64526c4263879cb895d7453887`: own and
separate activated read-only OPS get exactly the three immutable label fields
after real two-sided component handover; missing read scopes/foreign binding/
Courier proof/escaped lifetime/another actor's receipt are denied. Revocation
invalidates the old native session; a fresh native session still denies the
revoked exact-site read. Booking/price/UNPAID/Tracking/Seal history remains equal.
Previous43 unit/Orders/architecture cases PASS; the original44-case attempt's
failed fixture and subsequent failed attempts are retained, not called PASS.
Native verifier/checklist/activation delivery inputs are component fixtures;
original5743/Mobile runtime acceptance remains incomplete.

The finite fixture helper now floors both intent/JDBC end times to PostgreSQL
microseconds, retaining the original deadline or shortening by less than1us.
Read-only fixed-time diagnostic confirms JDBC .123456500 -> .123457 while text
parse -> .123456 on this PG/JDBC combination. This removes a concrete fixture
precision mismatch without changing production policy, SQL guards or ACLs.
All previous source ordering, receipt/race/rollback and UI evidence is retained
within its scope. Combined inventory997+17H2/1651+5PG is not full CI PASS. No
new authority, target activation, original actor/grant or physical fact is added.

<a id="ops08-localtest5743-proposal"></a>
### OPS-08 — accepted LOCAL/TEST transport and receiving

**M3-OPS08-LOCAL-20261204: ACCEPTED for the named LOCAL/TEST5743 and19443 targets.**
The effective Owner Nam decision is recorded in
[PR106/comment7388805457](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7388805457).
Canonical AGENTS8 applies that standing Owner authority project-wide. The prior
separate pending5743 interpretation was incorrect; no repeat decision or extra
administrative ACK is required. This is deployment/authority scope, not evidence
of source completion, activation, physical acceptance or Production permission.
Existing OPS07a/b/query decisions and immutable evidence remain effective.
The historical anchor above is retained for already-published links.

**Existing assessment.** Actual5743 remains genuine d80/.a, V61latest/58scripts,
original Trip/Seal/exact two-Parcel cohort and unchanged volumes; B is off and
not yet applied there. V64 now supplies genuine outbound/current-holder/receipt
engines in source, not arrival or receiving. Canonical013/OPS-08 requires genuine
Driver arrival, exact destination, partial valid receiving, discrepancies and
one holder per Parcel. No existing production Arrival/Receiving public port or
owner function was found in Dispatch. Reuse native purposes, current session
bridges, Network/IAM, immutable Trip/assignment/manifest history, command receipt/
audit, existing custody projection/movement/items and retained source. Do not
bootstrap another lifecycle, invent a Hub holder or reinterpret S1 acceptance.

**Accepted physical policy.** A currently assigned native Courier explicitly
records DEPART then ARRIVE on the actual Trip; both actions attest a real physical
step through Mobile, with server-derived actor/session/assignment/time, not GPS,
sensor, signature-provider or automatic proof. DEPART needs completed outbound
handover and every remaining Parcel held by that Driver. ARRIVE additionally
needs the genuine departure, current exact destination and unchanged assignment.
Neither action moves custody. Trip lifecycle advances independently of assignment.

At the destination, admitted OPS scans the expected seal and actual Parcel codes,
reconciles expected vs actual, and confirms only a nonempty valid scanned subset
still held by that assigned Driver. Wrong destination/seal/current authority,
stale versions or conflicting holder deny physical receiving. Missing expected
Parcels stay with the Driver; extras are recorded as provided scan identifiers
without resolving another customer's Shipment or taking their custody. Wrong seal,
missing/extra/wrong/damaged inputs create typed OPEN discrepancies/relevant holds;
no silent close, fake acceptance, automatic case resolution or Delivered fact.
Only a genuine receiving confirmation changes the accepted subset to the actual
registered destination Site and appends immutable receipt/items/audit/source.
Multiple partial receipts may receive remaining valid Parcels later, never the
same Parcel twice. Existing OPEN cases remain OPEN until an independently
accepted applicable case workflow resolves them. They are not deleted to pass
eligibility. Happy flow is case-free; negative cohorts remain valid evidence.

For a required Hub-to-destination-Station leg, repeat the real inventory/sort/new
manifest/seal/plan/Driver handover/transport/receiving workflow. Do not reuse the
old sealed manifest as a new leg or fabricate a direct route. Preserve original
Booking/service/dataset/destination/price/UNPAID facts. Leg eligibility must use
current genuine Network links and Nam's owning compatible coverage/service port;
no private Merchant SQL, second pricing engine or new quote/fee/credit/COD facts.
A missing leg/coverage producer blocks that dependent leg, not independent work.

**Accepted action/resource delta.** Keep existing OPS and COURIER purposes.
Add only `LINEHAUL_TRANSPORT` for COURIER at both exact Trip endpoints (plus current
assignment and existing endpoint SITE_READ/LINEHAUL_TRIP_READ), and OPS
`RECEIVING_READ`/`RECEIVING_CONFIRM` at the exact destination. Receiving writes are
closed SCAN/RECONCILE/CONFIRM, not arbitrary holder/case edits. Add one explicit
Network capability `LINEHAUL_RECEIVING` for registered Hub/Station receiving;
existing ADMIN_NETWORK_WRITE controls its real effective-dated configuration.
It grants no subject authority by itself.

Allow the existing finite STATION_INVENTORY_READ, STATION_SORT_WRITE,
STATION_MANIFEST_READ/WRITE/SEAL and TRANSFER_READ/PREPARE/HANDOVER at a Hub **only**
with that capability and the corresponding explicit site grant/current genuine
received holdings. This explicitly amends the former Station-only resource scope;
do not silently union permissions or permit initial Customer STATION_INTAKE at a
Hub. Current inventory/sort/manifest/source checks use current registered Site and
custody causality, retaining immutable initial acceptance fields separately.
The same functions/engines support the next genuine leg; no parallel Hub engine.

**Accepted DDL/DB authority.** One actually free forward migration after
V64, rechecked against develop/all open PRs immediately before publication/apply;
V65 is coordinated/reserved for this increment, subject to the final collision
check; no repair, out-of-order or V1–V64 rewrite. Exactly five new private
Dispatch relations:

| Relation | Required persisted binding |
|---|---|
| `linehaul_transport_event` | UUID, Trip/lifecycle version, assignment identity/revision, DEPART/ARRIVE, exact destination/route/seal/current set, native Driver/session/security/request, original key/time, causal handover and departure refs |
| `linehaul_receiving_scan` | UUID, Trip/arrival/assignment revision, exact destination, native OPS/session/security/request, closed seal/Parcel input and classification, original key/time; no foreign Orders resolution |
| `linehaul_receiving_receipt` | UUID, Trip/lifecycle/arrival/assignment, exact destination/seal/expected remaining and accepted set, current native OPS/session/security/request, original key/time and immutable discrepancy result |
| `linehaul_receiving_item` | receipt/Parcel/Shipment, actual scan and previous/current custody versions, exact causal movement; unique receipt/Parcel and Parcel/custody version |
| `linehaul_receiving_discrepancy` | UUID, Trip/destination/receipt or reconcile command, closed category, exact authorized expected Parcel or caller-provided extra locator, actor/time/reason, OPEN state and affected hold binding; no arbitrary resolution API |

Evolve existing `custody_movement` with `movement_kind` and optional
`receiving_receipt_id`; retain all original columns/rows and original outbound
confirmation anchors. Replace Trip/confirmation uniqueness with explicit
OUTBOUND_HANDOVER-only uniqueness plus unique receiving receipt: one outbound
movement per Trip, several genuine partial receiving movements. Receiving rows
keep origin handover confirmations as causal anchors, **not receiver proof**;
their own receipt proves destination actor/time/scans/arrival/accepted items.
Reuse `custody_movement_item` and the same five current-holder projection columns,
forward its FK/check/deferred guards for Courier-to-Site and next-leg Site-to-
Courier transitions; every update has an actual native movement/receipt.
Forward Trip lifecycle/revision/assignment/completion guards for
ASSIGNED -> HANDOVER_CONFIRMED -> IN_TRANSIT -> ARRIVED -> RECEIVING/RECEIVED,
retaining immutable assignment identity/seal/manifest and historical receipts.
Retire/rebind only current Parcel allocation projections after actual receiving;
keep all sealed manifest items/revisions/allocations and Trip history as evidence.
No old physical row is fabricated, reset or edited into another event.

Reuse `linehaul_shipment_occurrence` for genuine per-Shipment exact accepted
subsets. Add private typed transport/receiving causal references and extend
closed event categories only for committed DEPARTED, ARRIVED and
RECEIVING_CONFIRMED facts. Keep global commit-ordered positions under the existing
Network writer lock through commit; retain stable event UUIDs. Keep existing v1
FEED/SHIPMENT/EVENT signatures/DTOs HANDOVER-only and compatible. Extend that same
five-argument metadata function with exactly three closed versioned modes
FEED_LIFECYCLE/SHIPMENT_LIFECYCLE/EVENT_LIFECYCLE, same selectors/max50/environment,
for typed v2 records adding only `causeKind` and `causeId` to the existing metadata
allowlist. No sixth B EXECUTE or new recipient/public/HTTP authority. Nam must
compose the v2 source/current recipient and use a separate compatible checkpoint,
not reinterpret a v1 cursor or publish unverified transport/receiving claims.
Source/lifecycle consumer flags stay off until genuine compatible composition.

Exactly **four new Runtime EXECUTEs**, canonical existing Dispatch NOLOGIN owner,
SECURITY DEFINER/search_path=pg_catalog, zero PUBLIC and no new Runtime private
SELECT/DML, roles/membership/login/key/purpose or Identity bridge:

1. `dispatch.linehaul_transport_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB)`
2. `dispatch.linehaul_transport_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB)`
3. `dispatch.linehaul_receiving_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)`
4. `dispatch.linehaul_receiving_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB)`

Inputs are only current native identifiers supplied by admission, environment,
exact site for OPS, original key/request and closed operation/payload. Read modes
are LIST/DETAIL/own COMMAND/REPLAY; transport commands DEPART/ARRIVE and receiving
commands SCAN/RECONCILE/CONFIRM. Reuse receipt/audit with closed new operation codes.
Recheck both source/actor/current grants/assignment/Network/actual custody at commit
under existing Identity -> Network -> Trip/receipt/sorted custody locks. Missing
required audit/proof/source or expired/revoked authority rolls everything back.

**Accepted wire/producer contract.** Original canonical nonzero UUID key and
Trip `If-Match: "iN"`; closed JSON, no actor/state/holder/time/route/set authority.
Courier GET `/api/v1/courier/trips/{tripId}/transport`, POST its `/departures` and
`/arrivals` with `{}`, GET own `/api/v1/courier/transport-commands/{originalKey}`.
The existing GET `/api/v1/courier/trips` also accepts the additive exact selector
`view=TRANSPORT_1` with optional `after`/`limit`1..50. It delegates to the same
V65 `LinehaulTransport.list`/closed transport-read LIST and returns
`transport.schema.json#/$defs/CourierTripPage` (ASSIGNED, HANDOVER_CONFIRMED,
IN_TRANSIT, ARRIVED, RECEIVING, RECEIVED). Current assignment and both exact
endpoint SITE_READ/LINEHAUL_TRIP_READ/LINEHAUL_TRANSPORT remain mandatory.
Omitting the selector retains the original first-leg assigned list. Unknown/duplicate view
is400; disabled/unavailable transport is503, never a successful empty substitute.
This uses the existing HTTP route and native admission, no new EXECUTE/DDL/role/
permission. A fresh Mobile transport screen must use this selector to find its
actual in-transit Trip after restart, then the separate transport workspace;
do not feed six-state transport facts into the frozen two-state handover decoder.
OPS GET `/api/v1/ops/sites/{siteId}/incoming-trips`, GET
`/api/v1/ops/sites/{siteId}/transfers/{tripId}/receiving`, POST its `/scans`,
`/reconciliations` and `/confirmations`, GET own
`/api/v1/ops/sites/{siteId}/receiving-commands/{originalKey}`. Confirm binds actual
scan IDs/remaining version; reconciliation returns exact expected/actual/missing/
extra and typed OPEN cases. Service decides the accepted subset from owning facts.
Receipt/replay/version/error semantics retain the current finite vocabulary.

The production `LinehaulReceivingHttp`/`LinehaulReceivingWorkflow` now implement
these ten routes with separate native admissions. Fresh commands return201,
original-key replay200; workspace responses carry `ETag: "iN"`. The incoming
list accepts only optional `after` UUID and `limit`1..50. Scan body is exactly
`{kind,value}`; reconciliation `{scanIds,damagedParcelIds}`; confirmation
`{scanIds}`. References are distinct, bounded201scans/200damaged; confirmation
requires at least one reference. GETs reject bodies/unknown or duplicate query
fields. Mutation bodies are closed and bounded32KiB (transport4KiB); caller
cannot supply actor, time, accepted set, custody or transport proof.
Known errors:400validation,401session,403authority,404resource,409state/key/route
conflict,412stale version,503unavailable. Deferred SQL failures preserve only
this finite vocabulary; unavailable never becomes an empty successful list.
Expected labels use Nam's live ExpectedTransferAccess with the exact current
physical connection and expected bindings. No destination-held proof is forged.
Local41/41 HTTP/ingress/architecture/native-PG workflow/schema tests PASS,
source unchanged/0skip, `transfer-focused-b014b397f63246398fafb47d004b0364`;
five report/source guards PASS. This is component/source evidence, not genuine
Mobile or named-target UI/API/PG acceptance. No target migration/flag/grant was
activated. The JSON schemas alongside this contract remain the payload authority.

Handover/transport/receiving views must expose current lifecycle honestly, while
original-key results keep their historical state; evolve/version the public views
rather than disguise ARRIVED as ASSIGNED/HANDOVER_CONFIRMED. Minimal booked labels
need Nam's owning expected-Trip-membership reader, bound to Dispatch's live issued
same-physical-transaction view/current origin TRANSFER_READ, assigned Driver or
new destination RECEIVING_READ and exact sealed set. This is distinct from present
held proof and own original-receipt proof; no no-op callback or fake holder. The
concrete compatible Orders/coverage ports are producer dependencies, not a new
administrative ACK chain. Backend/OPS belongs Hoang; real Mobile actions belong
Triet; customer/public interpretation and recipient eligibility belong Nam.

**Named targets/one shared finite cohort.** LOCAL/TEST5743 and Nam-owned19443.
Preserve both targets' volumes/cohorts/business history; flags default off. No
Production authority or cross-host access is conferred.
Reuse the same original OPS and same two synthetic Couriers, zero new accounts.
For a genuine two-leg path, at most three exact registered sites derived from
that same Booking destination/approved Network path: origin Station, transit Hub,
final destination Station. No arbitrary site/global/region scope. Max45-minute
windows and at most **43 temporary scopes**, exact upper-bound inventory:

- OPS original six B scopes at origin; at Hub SITE_READ, RECEIVING_READ/CONFIRM,
  STATION_INVENTORY_READ, STATION_SORT_WRITE, STATION_MANIFEST_READ/WRITE/SEAL,
  TRANSFER_READ/PREPARE/HANDOVER (11); final Station SITE_READ,
  RECEIVING_READ/CONFIRM, STATION_INVENTORY_READ (4):21total.
- Each of the same two Couriers: SITE_READ and LINEHAUL_TRIP_READ at three sites
  (6), LINEHAUL_HANDOVER at the two actual origins (2), LINEHAUL_TRANSPORT at the
  three exact sites (3):11each,22total. Grant only the subset actually required
  by the current test window;43 is a cap, not an automatic grant.

Provision only the necessary subset through existing accepted SYSTEM IAM/Network/
native activation, after source/CI/legal integration/migration/ACL/readiness. The
43-scope cap is shared across targets/actors/windows: no multiplication, automatic
renewal, new account, Networkwriter, login or membership. Use only the existing
authorized Networkwriter. Expiry does not authorize a new lease. Then
logout/revoke finite scopes/disable those two Couriers after each window. Keep
real custody/history/OPEN discrepancies on cleanup. Never reset physical state or
invent arrival/receiving to obtain a PASS. No new business/finance/Production
privilege. Actual Mobile/source/labels/TLS and current compatible integration target
remain prerequisites for their respective acceptance, not for independent source.

Verification: old rows/checksums/function owner/ACL/roles/volumes preserved;
exact four added EXECUTEs/no private Runtime DML; fresh/forward migration; genuine
Mobile departure/arrival and destination UI/API/PG exact sets; wrong actor/site/
Driver/seal/extra/missing/stale/revoked/expired and audit failure; partial receive,
no duplicate holder or auto-close; original-key response loss/races/rollback;
retained commit ordering/restart and Nam Tracking composition; genuine second
leg and final Station custody/eligibility; CI/normal merge/postmerge/full M3/M4.
This accepted scope does not mark OPS-08, OPS-07.b, DEV-01.b or either milestone DONE.

Normal source integration of develop3f70669/PR108 retains both owning label proof
families and all new Shipment/initial-Owner binding cases, plus the accepted V64
handover and independent source-ordering case. The combined required inventory is
H2=997+17allowed skips, PG=1651+5allowed skips, IdentityGrant537 and61migrations.
These are reviewed discovery expectations, not a full new-head CI result. Frozen
V61/V62/V63 per-file byte attributes and V64 protection are both retained. No
original5743 migration, actor, grant, flag or physical command is changed here.


### OPS-08 source increment — native transport and destination contracts

`feature/ops-08` starts from published B `8f9079773692c49729e5188bbed52088f947385a`
with normal develop3f70669 ancestry. Separate
[transport.schema.json](transport.schema.json) (`LINEHAUL_TRANSPORT_1`) and
[receiving.schema.json](receiving.schema.json) (`LINEHAUL_RECEIVING_1`) preserve
frozen planning/handover-v1 shapes and historical receipts. The transport body is
exactly `{}`; receiving scan is `{kind,value}`, reconcile is
`{scanIds,damagedParcelIds}` and confirm is `{scanIds}`. IDs are nonzero UUIDs;
scan references <=201 distinct, damaged expected Parcels <=200 distinct. No caller
authority, actor/time/state/holder or selected accepted Parcel set is accepted.
SQL decides the valid confirmed subset from actual scoped observations and holds.

Public `LinehaulTransport` and `LinehaulReceiving` ports and default-off JDBC beans
call exactly the four approved function ABIs above. They require the actual
writable READ_COMMITTED ConnectionHolder **and connection**, current native
admission before identifier extraction, same thread/lifetime, owning stable
snapshot and before-commit checks. Own command recovery precedes fresh mutation;
receipt recovery cannot grant current possession. Receiving separately exposes
immutable `receivingReceipts` and fresh `destinationHeldParcelIds`: onward handover
can remove current Site possession without rewriting any receiving history.
`requireRecorded` is restricted to this actor's own original-key CONFIRM receipt
and its accepted subset; a scan/reconcile/detail view cannot supply that proof.
`requireExpected` proves only authorized exact sealed membership. No callback
alone is an issuer of new authority.

Actual scoped verification:44/44 Java input/config/architecture cases,0skips,
source unchanged, private evidence `transfer-focused-3afab05a9fc244e9876015cd90ea70cc`;
earlier41-case evidence retained. Strict structural checks planning36/handover37/
transport20/receiving33 PASS; structural fixtures are not business transactions.
The reviewed expected inventory adds20 unit cases to B: H2=1017+17allowed skips,
PG=1671+5allowed skips, unchanged537 IdentityGrant cases/three container owners/
61 migration files. These are source expectations, not whole-head CI results.

Remaining: actual V65 owner SQL/fresh+forward invariants/exact ACL, finite action/
Hub scope evolution, lifecycle source v2, HTTP/workflow/owning expected-label and
current-leg composition, Ops UI, genuine Mobile+same-target UI/API/PG, required
CI/legal integration/postmerge. No V65 file or activation exists yet; this draft
increment is available for consumer contract review, **not live producer-ready**.

Current runtime handoff: Hoang `https://localhost:5743` still runs d80c435/.a with
V61latest; .b/OPS08 unapplied/off. Nam-owned `https://localhost:19443` is the agreed
native Android candidate, with Nam reporting real f7cbe67 app startup but not
Backend TLS/auth/physical acceptance. Each localhost is host-local; neither is
reachable from another host by changing the URL string. Use one compatible owned
integrated target, source-bound debug app-scoped localhost trust with normal
platform hostname verification, ordered62→63→64→65 and exact scoped readiness.
No LAN/trust-all/new issuer/Production expansion. Triet's real camera/checklist/
SecureStore same-key WIP and debug TLS configuration must be published for that
composition; reported local18-test PASS is not a published Mobile SHA.

The receiving snapshot includes `ObservedScan.parcelId` only for MATCHED or
ALREADY_RECEIVED expected Parcels; SEAL and EXTRA observations have null parcelId.
An extra locator never resolves a foreign Parcel/Shipment. Adapter metadata checks
reject wrong destination, broken arrival/accepted-scan causality and invented
current holdings before issuing a live view. Two dedicated owner-metadata fixture
cases verify these boundaries and own receipt/current possession separation.
The first44-case attempt retained one fixture failure: a single mock response
replaced COMMAND recovery with DETAIL metadata. The corrected fixture dispatches
by actual closed function mode, preserves all assertions and passes44/44. This
is not a product authorization bypass or a physical receiving acceptance claim.

### OPS-07.b required-CI continuation — fixture history and finite job ceiling

Exact8f run47280839202 is terminal CANCELLED. Check-run annotation explicitly
reports maximum execution time; PG job144866458211 ran60m19s. Digest-verified
sanitized artifact15818467197 (f2cfeb98fb4f2f05c13206949f6f5e27e4d33270b8c10233bdb1c63c2af7b4db)
is partial:775of1656 cases discovered,774PASS/1FAIL. The reported failure is
IdentityMigrationTests.coldStartValidateAndRerunPreserveHistoryAndIdentityData:
its explicit version list still ended63 despite applied V64. Appending64 retains
the full exact-list, checksum/history/data and migrate-again assertions. Real
isolated PG case1/1PASS/source unchanged/0skips, private evidence
`transfer-focused-2313eec707904537a1d518a73c4f4480`. This is TEST_FIXTURE_DEFECT,
not evidence of a broken migration or full physical producer readiness.

The PG job retains a finite90-minute ceiling, adjusted from the confirmed60min
ceiling without changing any case/assertion/test timeout/skip/runtime/privacy
policy. Nam's qualified baseline PG class takes~38min; the two additional genuine
B multi-portal cases each measured~4min locally. Whole-head execution and all
remaining suites still have to complete. No green result is inferred from partial
timing, no observation-timeout retry, and no original5743/19443 mutation occurs.

Complete local guard suite:238total,225PASS/13existing platform skips,0failures
(685.855s on Windows). No additional skip or weakened prerequisite/inventory.


### OPS-07.b complete PG inventory correction after exact812 CI

Exact812 Backend run47292276738 is terminal FAIL, not timed out. Digest-verified
artifact15825231362 (8cfc2a45eef0798bfbf730c3bc24bdd0140ad66c2bbcfff5406614fba6266122)
contains all1656required cases:1646PASS/5FAIL/5allowed skips. The failures are
PostgresTestcontainersTests.coldStartAppliesV1AndV2, the Foundation exact owner
count/history checks, and the Workforce/Courier historical upgrade counts.
The isolated RED run transfer-focused-245500fa5d4e466a9a5ecde8a2ce90e9 reproduced
three: exact list omitted64, Workforce expected10/actual11, Courier expected11/
actual12. Correct only the V64 expectations; Foundation retains its exact-list,
checksum/data/rerun assertions and now expects195 canonical-owner tables (old190
plus exactly five V64 tables). The existing handover schema case additionally
proves190 atV63,195 afterV64 and195 on freshV64, with original5EXECUTE/oldACL/
roles/membership/history checks unchanged. No new test/case/skip or authority.
Four focused actual PostgreSQL cases PASS/source unchanged/0skip, evidence
transfer-focused-f778c6848ef341efa87353b1865cd076. The Foundation Spring/CI cases
still require new-head full CI; no full-green/Mobile/runtime/merge claim.
Published schemas, all migration bytes, production sources, required gates and
90-minute finite ceiling remain unchanged. Original5743/19443 are untouched.


### OPS-08 retained lifecycle v2 and expected labels — current implementation

The additive `LinehaulOccurrences` API has `LifecycleType`, `CauseKind`,
`LifecycleOccurrence` (the existing nine metadata fields plus `causeKind/causeId`)
and `LifecyclePage`. Methods are `readLifecycle(afterPosition,limit)`,
`forShipmentLifecycle(shipmentId,afterPosition,limit)` and `findLifecycle(eventId)`.
V1 read/forShipment/find remain HANDOVER-only. Default interface methods fail
unavailable for legacy providers; existing consumers need no fake v2 implementation.

| Lifecycle type | Typed causeKind | Persisted causeId |
|---|---|---|
| HANDOVER_CONFIRMED | OUTBOUND_HANDOVER | actual outbound movement UUID |
| DEPARTED / ARRIVED | TRANSPORT_EVENT | actual committed transport event UUID |
| RECEIVING_CONFIRMED | RECEIVING_RECEIPT | actual committed partial/final receiving receipt UUID |

The same JDBC reader and exact existing five-argument function issue closed
FEED_LIFECYCLE/SHIPMENT_LIFECYCLE/EVENT_LIFECYCLE queries. No sixth B EXECUTE,
private-table read, HTTP source route or recipient authority is added. It checks
the actual original RC ConnectionHolder and Connection before/after, selectors,
positions, immutable exact Parcel subset, typed unique cause/Shipment, bounds and
strict eleven-field JSON. Several transport/receiving causes may share the same
outbound movement; dedup uses typed cause identity rather than dropping them as a
single movement/Shipment. V2 must use its own compatible consumer checkpoint. A per-Shipment occurrence contains only that physical command's exact Parcel subset: partial receiving does not declare the whole Shipment received, and no line-haul event is Delivery/POD.

`ARGOPOST_LINEHAUL_LIFECYCLE_SOURCE_ENABLED=false` is a separate opt-in, requiring
all existing source/transport/receiving/native gates. No worker is enabled here.
Current recipient/initial Owner/read authorization, durable consumer effect/dedup
and private/public projection remain Nam-owned; metadata alone grants none of them.
Delivery/POD source remains Triet CUR-04, not a fabricated receiving interpretation.

Reuse Nam PR113's already-published `ExpectedTransferAccess` and
`expectedTransferLabels` exactly (three owning source/test blobs, original
b4e3f916 contribution). Dispatch live View.requireCurrent/requireExpected maps
directly to current physical resource/exact expected Parcel+Shipment membership,
<=100 per batch, without inventing current destination possession or adapting a
held/own-receipt proof. Existing label/get/resolve/history APIs remain distinct.

Actual30/30 focused Java cases PASS, source unchanged/0skip, evidence
transfer-focused-e936d33fa5f74605a91b6cd74088de5f. This is adapter/config/owning
reader evidence; the current PostgreSQL core continuation and full source CI,
HTTP/OpsUI, genuine Mobile TLS/same-target physical acceptance and normal
integration/postmerge remain separate. V65 is now a real forward classpath migration (62 scripts total), with the temporary
filesystem/environment assembly loader removed. Original5743/19443 remain unapplied.
Actual6/6 classpath PG cases PASS/source unchanged/0skip in
transfer-focused-f5f2aa4d84964ba39d51eadc66377b39: receiving/v2 core plus fresh/
upgrade/exactACL/history/roles, legacy V1 isolation, cold-start/version lists,
Workforce/Courier upgrades and truthful current/historical Trip JSON. Canonical-owner
tables are195 atV64 and200 atV65/freshV65; original pinned versions/rerun/checksum/
data assertions remain. A further targeted run verifies the Network open-work
predicate through ASSIGNED/HANDOVER_CONFIRMED/IN_TRANSIT/ARRIVED/RECEIVING: no
premature retirement while Driver still holds items; completed receipt history
never pretends to be current Site possession. The same existing private function,
owner, ACL, Identity boundary and locks are retained, no new EXECUTE/role.

Draft source publication is separate from full Receiving/transport DoD. Remaining
HTTP/workflow/native ingress, Hub Inventory/sort/next-leg composition and Ops UI,
expanded damage/revoke/different-key race coverage, genuine native app-scoped TLS/
201 receipt compatibility and same-target Mobile/UI/API/PG, required full CI,
normal integration/postmerge and all M3/M4 acceptance are still incomplete.


Final Network continuation verification:2/2 actual PostgreSQL cases PASS,
source unchanged/0skip (transfer-focused-0561dc710fd740af87a455e238781c4a).
The owner-only read probe uses actual existing admitted Network subject metadata,
not an escaped application context: when every expected Parcel is Courier-held,
both endpoints still report unfinished work; partial receiving keeps origin open;
only complete receiving closes origin while destination is protected by real Site
holdings. No private Runtime read or DML is granted. Fresh/upgrade checks retain
exact four new EXECUTEs, old function identities/ACL/owners/roles/history,195→200
canonical-owner tables and unchanged original data. New V65 bytes are pinned
with the existing per-file -text convention; V1–V64 are unchanged.

Strict structural checks36/37/20/37/18 and Compose config --quiet PASS;
structural checks never replace physical/source acceptance. Five selected
source/inventory/omit/skip guards PASS with reviewed H2=1026+17allowed skips,
PG=1682+5allowed skips,539IdentityGrant cases and62migration files. These are
new-source expectations, not current full CI results. The original33baseline
IdentityGrant methods and all three existing PostgreSQL container owners remain.


Publication-byte qualification: final canonical-LF V65 SHA256
773370a029d54ccfa380f166c75d85fca80bbb65d529747fb407031b55b14c3c,
actual2/2PostgreSQL/source unchanged/0skip in
transfer-focused-8169cbc2c45e47ec95a8554fd941e6af. This reruns the complete owning
receiving/v2/Network/rollback/race and fresh/upgrade/ACL cases on the exact pinned
bytes. Prior CRLF experimental evidence is retained above; the new unpublished
migration alone was normalized before first publication. No V1–V64 SQL or applied
Named-target history was edited. Historical physical-cohort upgrade verification,
remaining business negatives and genuine same-target acceptance still precede
any full DoD/activation claim.


First exactdc CI root cause, not a domain failure: Backend47326799890 stopped
at its report prerequisite because StationParcelProjectionInventoryTests still
expected13methods while the two accepted expected-label cases make15. Other237
of238Linux guard tests passed; Backend/H2/Architecture did not run. Portable
47326804685 built successfully and produced digest-qualified cold artifact
15835544433 (513c04e427a5a5ec6906f324ad10fd64e11f0f7dda17770bbf76ae9614cd1f2e):
actual62scripts, source names match,200owner-table schema already verified, all
recorded health/header/role/environment/no-automatic-account boundaries pass.
Its verifier alone still demanded61. Correct exact reviewed counts to15/62,
retaining every source/privilege/header/health/cleanup check. The original AST
predicate on those real artifact facts returnsFAIL and the corrected predicate
PASS; this is metadata diagnosis, not a fresh complete Portable acceptance.
Six targeted source/inventory/negative guards PASS. New-head required workflows
must run; no retry of known-stale dc or Source/Mobile/full DoD green claim.
Java/SQL/runtime authority and V65 bytes are unchanged by this two-line fix.

### Receiving Operations UI source

The existing Operations shell now routes `/ops/receiving` to `StationReceiving`:
authorized incoming list, actual arrival prerequisite, exact expected labels,
seal/Parcel scans, explicit damaged observations/reconciliation, partial valid
confirmation, retained OPEN discrepancies and receipt read-back. No ETA or
Driver action is synthesized. The existing site directory already returns
finite SITE_READ Hubs; its client recognizes LINEHAUL_RECEIVING for this screen.
Initial intake still selects Stations. All physical commands recheck their own
specific native permission on the server; directory visibility is not authority
to confirm. Backend/DB default-off boundaries and accepted scope are unchanged.

The strict client validates the additive six-state incoming Trip model without
loosening planning/handover v1. Arrival/receipt IDs, exact expected Parcel+Shipment,
scan labels, disjoint remaining/damaged/valid/missing sets, custody version steps
and receipt proofs are checked. Current destination-held IDs may be fewer than
historic accepted IDs; receiving history is not asserted as current possession.
Response loss locks the original request for lookup or exact-key/body/version
retry. A known receipt survives an unavailable current read without displaying
historic holdings as live. A401/403 clears the resource view.

16targeted parser/regression and7Receiving browser presentation cases PASS,
plus4existing Handover browser cases. Browser fixtures are explicit synthetic
presentation inputs, not Mobile/API/PG or full M3 evidence. Same-target genuine
acceptance, Hub inventory/sort/next-leg, expanded physical negatives and historical
physical-cohort upgrade, required source CI/legal integration/postmerge remain.

### OPS08 current-leg binding and remaining registry gap

This is the concrete remaining binding, not a published next-leg provider or
runtime activation. Reuse the owning ports, keeping three facts separate:

| Fact | Existing owning source | Meaning |
|---|---|---|
| Original booked service | `StationParcelRoutingReads.get` on the genuine current-held Inventory view | Exact Parcel/Shipment, original service/dataset/origin/final destination/classification/dropOff and initial handling revision; never current Hub origin |
| Current customer-service eligibility | `OperationsCoverageReads.resolve` with the original booked origin/final destination/service | Genuine published coverage ID/version/half-open window; its first-leg availability/link is not a Hub leg |
| Physical next leg | Dispatch current custody plus actual effective Carrier Network link/site versions | Actual currently held Site to an explicitly registered destination Station in the booked final area, matching service/dataset; new Manifest/Seal/Trip and genuine Mobile handover/arrival/receiving required |

The read-only retained5743 metadata at original developd80 has Trip
`15370a20-006e-4cbc-8cfd-3afe41498ce8` ASSIGNEDv2, origin
`7cf292cd-f98f-4cfa-9165-f43f61a11630`/SIM-DROP-A1 in SIM-A1 and destination
`aefc099e-0186-4d2a-973b-7c4cfce8d321`/M2-HUB-A2 in SIM-A2. Original link
`9fb5662f-2bb7-45f6-8f62-81c2c0d8dde8`v1 is ROAD_STANDARD /
ARGO-SIM-COVERAGE-1, begins2026-12-03T12:47:44.564Z, no end. The five original
bookings retain SIM-A1→SIM-A2, SIM-DROP-A1 and ARGO-ROAD-TARIFF-1. This target
has no registered final Station in SIM-A2 or configured Hub-origin next link;
no ID/window/arrival/receipt is fabricated for either missing fact. This old
read-only snapshot is not current V65/Receiving or integration evidence.

The same-area physical Hub SIM-A2→finalStation SIM-A2 must retain the original
whole customer-service SIM-A1→SIM-A2 window. It must not invent a new same-area
customer route, coverage ID, drop-off or tariff. Each held Parcel keeps its own
original booking reference and real receiving/custody causal chain. Whole-service
availability and physical link identity cannot be required to be the same link.

Concrete code gaps: StationSortingWorkflow currently equates current holder code
with original dropOff and requires current coverage origin to equal that holder;
JdbcStationNetworkRoutes and private sort/manifest validators still require
STATION/original intake custody. V65 extends grants/site capability, not these
remaining leg validators. Existing registry `manage_network_link` and its
`guard_carrier_site_link` permit a genuine runtime-mapped Hub code, but still
require physical origin area to satisfy `merchant.pilot_drop_off_bound` with a
configured customer-origin route. That is insufficient for this actual same-area
last leg; neither changing only Java nor relabelling the original coverage makes
it valid. Keep the customer/drop-off predicate for its original use and coordinate
the smallest owning service/physical-leg binding with Nam before activating this
leg. No new Merchant private SQL/Runtime table access, fake window, duplicate
pricing/routing engine, public drop-off or additional Production authority follows
from this assessment. Preserve V1–V65 bytes; any needed forward change requires
actual develop/open-PR collision coordination and the existing accepted authority
boundaries. Independent Receiving/v2/Hub Inventory work continues.

#### Nam owning booked-service projection

`OperationsCoverageReads.resolveBookedService(access, BookedService)` reuses the
existing owner queries and publication window. `BookedService` contains the
original Orders-derived dataset, service, customer origin area and final area.
It returns `PublishedService(booked, validity)`, where validity is the genuine
coverage ID/publication version/database-rounded half-open window. The current
issued OPS physical READ_COMMITTED view is checked before and after these reads;
missing, expired, contradictory or different-dataset publication fails closed.
Legacy providers have a fail-closed default. No SQL object, grant, HTTP endpoint,
new actor or target activation accompanies this additive Java projection.

For a current-held Hub parcel, derive input from owning immutable booked facts,
keeping the original customer areas even when the physical Hub and next Station
share an area. The result carries no physical Site/link IDs. Dispatch/Network
must independently prove current holdings, permitted next-hop/link/site versions,
destination eligibility and transaction-time publication validity. It must not
compare the whole-service first-leg link identity to the actual Hub leg or invent
a same-area coverage/public drop-off. The registry/Sorting/Manifest native
validators described above still require their owning forward correction; this
projection neither changes those predicates nor claims multi-hop runtime PASS.

### Exact a558 full PG fixture correction

Backend47328438969/job145027116588 is terminal FAIL, not a timeout/retry.
Digest-qualified artifact15841982693 SHA256
f9886018adee3ebd2e5b5a60106e8bfcbd30444127cdfebe6abb62565c8761d5 contains
all1687discovered cases:1677PASS/5FAIL/5allowed skips,0errors. The five failures
were reproduced unchanged in `transfer-focused-580303a889884393b1a720b9001ef036`:
notice upgrade expected2/actual3, public-reference3/4, V46Merchant16/17,
V56Finance8/9 and exact table inventory missing only the five approved V65
Dispatch relations. This is a TEST_FIXTURE_DEFECT, not a changed business rule.

Correct only those four counts and append the exact five V65 table names to the
existing owner map/set; no table/assertion/history/checksum/data/ACL/role/rerun/
skip is removed or relaxed. Actual5/5focused PG cases PASS/source unchanged/0skip,
`transfer-focused-89a9bd6ec3374db1a6302a5045eaefe1`; six source/inventory guards
PASS. All production Java/HTTP/UI/config and V1–V65 bytes remain unchanged by
this test-only correction. Current7f Portable47338050339 SUCCESS is a separate
exact-source result; required full checks must qualify the new correction HEAD.
No repeat of a558 or original5743/19443 mutation follows from this correction.

### Historical cohort, authority negatives and transport list verification

Two new mandatory cases reuse the existing IdentityGrant container/ownership/
lifecycle; no fourth container suite, new skip or assertion removal. The V64
cohort is produced by the existing real browser Booking/SMTP/intake/sort/seal
flow and persisted native-component handover before installing65. Exact old
physical/receipt/financial/intake/history hashes, V1 event ID/position/set and
checksum history survive;65 invents no transport/receiving/case rows. Typed v2
retains the same handover ID/cause and genuine subsequent native-component
transport/partial/final receiving succeeds. Physical observations/native verifier
inputs remain component fixtures, not actual Mobile acceptance.

The negative cohort scans both real expected Parcels and marks one DAMAGED.
It remains Driver-held/OPEN; concurrent different keys at the same version yield
exactly one partial receipt and one PRECONDITION_STALE, only the valid Parcel
moves. Original key consumption/receipt/source counts remain exact. Genuine
SYSTEM Workforce revoke invalidates the old native OPS session; a fresh session
cannot write through the revoked action. A separately regranted8-second lease
permits a scan while active then rejects after actual expiry, with no new scan,
custody or lifecycle event on the denied command. Existing SITE_READ/RECEIVING_READ
still permits the appropriate current read. No case is closed or financial/S1
fact changed to pass these tests.

Both new PG cases initially2/2PASS/source unchanged/0skip in
`transfer-focused-d28bd74827aa4b6cb499cdaebbb5722a`. The final wire/architecture/
native-PG verification is40/40PASS/source unchanged/0skip,
`transfer-focused-864591bb09b6448faff24cc2b24c68a1`: includes8Planning HTTP,
6Receiving HTTP,24architecture and these2PG cases. It also proves transport-list
IN_TRANSIT/ARRIVED/RECEIVED remains discoverable through the actual native
composition. The existing assigned-only HTTP list stays unchanged without the
selector; duplicate/unknown view is400 and unavailable transport503. Seven
source/catalog/count guards PASS; local expected H2=1032+17allowed,
PG=1690+5allowed,541IdentityGrant methods,62scripts. These are new-source
expectations, not results of an older full-CI HEAD. V1–V65 bytes and named targets
are unchanged; full new-head CI/integration/actual same-target acceptance remains.

Current follow-up gap: old B DETAIL/current-held validation is limited to the
pre-transport two-state workflow. Preserve its actual-held checks and frozen
v1 decoder. A compatible explicit current/history view must use the already
approved original-site committed-set proof, never claim a received Parcel is
still Driver-held. Its private renderer must select OUTBOUND_HANDOVER rather
than an arbitrary later receiving movement. No such forward read fix or new
migration is claimed here; V66 was found free in actual develop9fcf0a5 and all11
open PR file inventories, but must be rechecked/coordinated before publication.
Current Hub next-leg/physical registry gap remains as bound above. PR117 is now
normal-merged at9fcf0a5; PR118e2c845c supplies source HTTP201/HTTPS-scheme fixes,
not generated Android localhost CA trust or genuine physical runtime acceptance.


### OPS08 original-site lifecycle read compatibility

`view=LIFECYCLE_2` is an additive selector on existing OPS GET
`sites/{siteId}/handovers`, `sites/{siteId}/transfers`, and
`sites/{siteId}/transfers/{tripId}/handover`. It reads the actual six Trip states
and current Trip version. The detail's `handover.tripVersion` remains the
original outbound revision (assignment.version+1), and `confirmedAt` remains
that original movement time. It is not current Driver custody evidence.
[Closed structural schema](handover-lifecycle-v2.schema.json); native/current
read authorization and exact immutable membership remain owning invariants.
Unknown/duplicate selector is400; unavailable source503. Omitted selector keeps
the existing v1 contract; commands/original-key receipts and all Courier handover
reads stay v1. Courier transport discovery remains `view=TRANSPORT_1`.

Implementation reuses `LinehaulHandover.detailLifecycle`, original-site
`OriginTransferAccess`/immutable labels and existing native admission/physical
transaction. Explicit private `LIFECYCLE_DETAIL` is OPS-only and retains current
origin read scope. After outbound handover, it proves original Manifest/Seal,
assignment, both immutable confirmations/checklist, audited receipts, outbound
movement and exact Parcel/Shipment membership. It does not require expired
original write grants or claim original Driver still holds received goods.
Legacy DETAIL/current-source checks remain intact; `requireHeld` is denied on
any completed lifecycle view. The renderer explicitly selects OUTBOUND_HANDOVER,
so later receiving movements cannot replace original proof.

Forward V66 adds exactly one Dispatch-private INVOKER helper with Runtime/PUBLIC
EXECUTE denied and replaces two existing private function bodies with identical
signatures/owners/ACLs. No relation/column/data DML/permission/role/member/purpose/
Identity bridge/new Runtime EXECUTE or named-target activation. V1–V65 resources
remain frozen. V66 was coordinated on existing PR111 comment7402008502; recheck
actual develop and open PRs immediately before publication.

The real persisted V64→65 transport/receiving cohort first failed at the missing
lifecycle implementation (`transfer-focused-675ba8ea4f2f4254b712d96235d56a63`).
After the compatible fix, one native-PG case PASS/source unchanged/0skip
(`transfer-focused-93b9dd62316849a29f196a0070e103bc`): RECEIVED origin detail,
original handover version/labels, and denial of current-held proof. Consolidated16/16PASS/source unchanged/0skip
(`transfer-focused-65c35cb72ece4acaa96962d7982037df`):14HTTP cases plus
existing schema/physical cases, complete V65 physical/transport/receiving/
discrepancy hashes, effective function ACL/owner/OID/roles/membership preservation
and fresh/upgrade/rerun V66. Seven source/count guards PASS; structural schema
checks176 across six groups PASS. All latest-positive
Flyway counts advance exactly one to63 scripts; pinned64/65 and zero-reruns
remain unchanged. No new test method/skip or reduced assertion.

Frontend uses the explicit current parser, labels all six states truthfully,
shows original outbound proof as history and removes reassignment for later
states. The original-key result parser remains v1. Typecheck,17parser cases,
10intercepted browser presentation cases (including390px/revoke/unknown-outcome/
RECEIVED read), lint and both bundles PASS. These are scoped presentation/component
checks, not genuine same-target Mobile or integrated M3/M4 acceptance.

Previous published b5deaeb has all five required checks SUCCESS; digest-qualified
PG artifact15850135699 SHA256
`8c7af8373ea79f2f6aaeb265450f0cf86aaeb3e524bd3418bee8a5aceb801d08`
proves1693discovered=1688PASS+5allowed skips/0failure/0error. Published d8f444c
Portable47347517782 SUCCESS, artifact15848896240 SHA256
`3da91c24e3a24d40a9005465be1dd44532a5e6754837802089a3fcaf0db6ef1d`.
Those exact sources do not qualify the newer V66 candidate. Its required CI,
normal integration/legal merge/postmerge, current Hub next-leg/source/registry,
actual same-target Mobile/UI/API/PG and full M3/M4 remain open. No parent/milestone
DONE or live Receiving target is claimed. Delivery/POD producer remains Triet
CUR-04; lifecycle-v2 only emits genuine HANDOVER/DEPARTED/ARRIVED/RECEIVING.


Nam current-leg dependency update: published owning contribution
`30db0918aecee9be62022769008aac1b89781a37` in PR113 now provides
`OperationsCoverageReads.resolveBookedService(Access, BookedService)` →
`PublishedService(booked, Validity)` with no physical Site/link tuple. Its
original Orders-derived customer areas/service/dataset and genuine publication
window can compose with Dispatch/Network current-holder/physical-next-leg proof.
Nam reports23unit/architecture+2native-PG PASS and unchanged authority. Hoang
fetched and reviewed the contribution; bounded source consumption and own
Network/Sorting/Manifest validation correction follow this read increment.
The earlier lack of an owning whole-booked-service port is superseded; actual
registry/next-leg validation and same-target physical acceptance are still gaps.


### OPS08 physical next-leg remediation in progress

Actual develop9fc is normal-merged into OPS08; Nam30db091 is consumed with -x
at f8f68e9. The four contribution Java/test blobs exactly match Nam's source;
23Coverage/architecture checks PASS/source unchanged/0skip
(`transfer-focused-80bba20b25a6435d9eecfc1edf72d011`). Existing Receiving/v2/read
source remains published and default-off. Portable47353125054 runs exactf8;
old d8Backend47349017093 is preserved, not canceled/restarted by observation.

An unchanged native-PG historical physical cohort reaches RECEIVED and creates
an actual destination Station through the existing authorized Network writer;
its next createLink from the Hub to that same-area Station fails in the existing
registry path (`transfer-focused-2766e6664a1840fa9f1e28f097e70aff`,1ERROR,
source unchanged,0skip; frame physicalNextLegRegistry/createLink). Source binds
`carrier_site_link.area_code/drop_off_code` to the original customer service,
while guard_carrier_site_link also requires the current Hub area to equal that
original area. The different physical origin is therefore still rejected.

The V67 registry increment adds one private INVOKER guard and atomically rebinds
the existing carrier_site_link trigger, retaining its events/enabled mode and
the old writer-owned function/OID/owner/ACL unchanged:
an explicitly registered HUB with LINEHAUL_RECEIVING can be a physical origin
while retaining the genuine original dataset/service/area/drop-off binding.
The same-transaction existing Network receipt/current native writer remains
required. No new Runtime EXECUTE/relation/column/privilege/role/member/purpose/HTTP or
named-target activation; the new guard denies Runtime/PUBLIC EXECUTE. Current test also compares
all old function OID/owner/ACL, schema ACL, no writer CREATE privilege, role/
membership, complete physical/Receiving hashes and checksum history. Initial owner-replacement attempts fail closed on existing ownership/schema
CREATE checks; both failed evidence sets are retained. No temporary CREATE
grant, membership or function ownership transfer was added. The table-owner
private-guard/rebinding implementation now has1schemaPGPASS/source unchanged/
0skip (`transfer-focused-19b4734a950442eda3871d0a34ac781f`), including fresh64
scripts, forward67, full old function/role/schema ACL preservation and denied
writer CREATE. Final exact-resource schema verification also1PASS/source unchanged/0skip
(`transfer-focused-20dda7ee24b7444ab77e5c926703a7dc`). The physical cohort/
create/replay/original-service negatives now1PGPASS/source unchanged/0skip
(`transfer-focused-01df02bb6a5d4d4eb9251b970e7e1206`), including wrong dataset/
origin-area/drop-off denial, changed-key-body conflict and unchanged Network
receipt/audit/link and original physical/financial hashes. Existing current
physical/commit-bound Network authority case PASS in preserved two-case attempt
`transfer-focused-65bfe7e928a946919003090bf306208d`; that attempt retained a
test-observer error after create/replay, corrected only by reading Network
evidence under its existing NOLOGIN table owner, with no application grants.
Seven source/count guards PASS;64latest scripts,541IdentityGrant cases unchanged.
Registry component verification does not establish full next-leg/Full DoD.

Remaining current-leg implementation must independently prove actual current
Site custody, active physical link/Site versions and original Orders-derived
whole booked-service publication window. Initial handlingVersion remains
initial handling metadata, not a replacement for current custody. Sorting's
current projection is global per Parcel: a Hub read must expose a bounded
concurrency baseline without disclosing the previous site's actor/reason as a
current decision. Preserve all old immutable decision versions and constraints;
do not reset counters, fabricate a decision, remove old assertions or treat
initial drop-off as the Hub. Manifest/Planning/Handover coverage callbacks need
exact owning bindings for each selected Parcel, not a relabeled first-leg
availability tuple. Existing V65 receipt-bound active-allocation retirement is
reused; sealed manifest items/history are never deleted. Subsequent sorted/
sealed/assigned/outbound/transport/received steps still require their genuine
commands and same-target physical acceptance. No parent/milestone DONE.


Exact f8 Portable47353125054 is now SUCCESS. Downloaded artifact15850183567
SHA256 `74b50f8a0a0a88b39bda412b1036893cd7e4caca06e3f6d0b8a8715473f20dd4`
verified: cold/restart63migrations/0failures, exact scriptsMatchSource, no automatic
accounts, health and response headers PASS; genuine HTTPS foundation browser
result PASS/no privileged provisioning. This is f8/V66 foundation evidence,
not V67, actual Mobile physical lifecycle or whole-Milestone acceptance.


Prepared5743 build (not activated): detached exact f8 source has a fresh Backend
package and Customer Web bundle. Packaged63 migration resources all match that
snapshot, including all58 prior5743 resources byte-for-byte; no overlay/repair/
SQL source edit. Backend JAR SHA256
`4eb01205614e5610171f624cd447f4fe2451461fd8df3b4148e86705b835ab49`,1782production
classes. Two network-disabled image builds reuse verified old5743 images under
new tags; Backend272f25196d51/Web1b17ea761509. Existing runtime pointer, actors,
flags,58applied history/eight volumes and prior evidence remain unchanged.
This prepared f8/V66 payload does not contain V67 and is not a runtime-ready or
genuine physical/Mobile acceptance claim. Same-target migration/readiness and
actual native workflow still remain, alongside Sorting/Manifest/Planning fixes.


### Nam19443 bounded Network setup — Owner approved, not activated

Owner Nam's authenticated `M3-NAM-NETWORK-SETUP-20261204` decision applies only to
existing LOCAL/TEST `nam-m0-pricing-current/19443`, not5743/other targets/Production.
Forced-readonly preflight on the actual bound database found V63/60scripts/0failed,
Hub SITE_READ only, no current final Station in the booked destination area,
no outgoing Hub link and zero ADMIN_NETWORK_WRITE grants. No records were changed.

After relevant code/required CI/normal merge/ordered migrations/exact ACL and
Compose/HTTPS readiness, reuse a current legitimately authorized Network Writer.
If none is usable, existing authorized LocalAdminProvisioner may create at most
one dedicated synthetic SYSTEM Network Writer in the existing physical Realm,
with exactly ADMIN_DASHBOARD_READ, ADMIN_NETWORK_READ and ADMIN_NETWORK_WRITE
(the existing network_actor_bound predicate requires all three), lease at most
15minutes. No extra IAM/Workforce/Ops/Finance/Orders/Tracking/Delivery authority,
new Realm/issuer/engine, additional or renewed DBlogin/role/membership, automatic
renewal or standing SYSTEM authority. If the existing provisioner is not
currently authorized, retain a concrete blocker rather than bypass it.

Use the genuine existing Administration Network UI/HTTPS workflows: append the
approved receiving capability to the existing Hub; reuse valid final Station and
link, otherwise at most one Station and one directed physical link in the genuine
three-site booked path. Preserve original Booking/Quote/dataset/service/area/drop-
off facts; never fabricate same-area customer coverage or tariff. Check current
versions/effective time, direction, capabilities, native receipts/audit and PG
readback; preserve unrelated Network and business facts. No direct business DML.

Immediately after setup/scoped verification, failure, interruption or expiry,
revoke only the temporary permissions, invalidate own sessions and disable the
dedicated synthetic writer, verifying it cannot write. Retain valid Network
facts/audit/cohorts/volumes. This separate explicit SYSTEM delta does not multiply
or silently alter the already approved shared43 exact-site/45minute/max3site
OPS08 budget, and grants no physical Courier/Receiving, Finance, Delivery or POD
authority. Network setup alone is not OPS08/M3 acceptance. Credentials/session
material remain private; source/readiness precede the lease. No activation occurred
at this publication checkpoint.

### Owned5743 source/schema readiness — 2026-12-04, exact93ee

The actual owned5743 source is now `93eedbb40da087eb31362195f2085258495ac8f9`,
with65 applied migrations throughV68 and five healthy Compose services. Before/
after/app-start read-only proof preserves all209 old tables' original-column rows,
old58 migration checksums, existing function OIDs/owners/ACL, roles/membership and
all8 original volumes. There are220 total tables and exactly9 approved new Runtime
EXECUTEs; all11 new tables are empty. Zero new actors/grants/physical operations.
The clean-stop physical backup is retained with SHA256
`0ad29615c6d9ba2cee3f6e0ebfca82a5c549a27335bba31c0b3b5d9ed6fe69d4`;
a restore test is not claimed. The oldd80 runtime binding/evidence is archived.
Actual HTTPS login-page200 and9 unauthenticated native/OPS401/no-store/nosniff
boundaries PASS with TLS validation enabled and the existing LOCAL certificate.
B/transport/receiving/source/consumer flags remain OFF. This is environment/schema
readiness, not privileged UI, native physical acceptance or PRODUCER_READY.
Evidence: `.demo/ops08-runtime-preflight-c24025ee77be4d3aa3c1e37aa995a19c`
(read-only baseline/upgrade-after/upgrade-restart, runtime-source-binding-safe and
https-readiness-safe); [current shared handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/111#issuecomment-7402008502).
Nam19443 is unchanged. Native privacy/race/transport consumer and same-target
physical M3/M4/required CI/legal integration/postmerge remain outstanding.

### Producer checkpoint reconciliation — 2026-12-05

This supersedes earlier pending/failed-CI and oldd80 runtime observations above;
their historical evidence remains. OPS-07.b published source is
`aded595e385cce219b33073cd6d08275a6d446e4` in Draft111. Its canonical Backend
[47304917107](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/47304917107)
and Portable
[47304917139](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/47304917139)
are terminalSUCCESS, all5jobsSUCCESS. Existing qualified PG artifact15830480971
has1651PASS+5allowed/1656discovered,0failure/error; archive SHA256
`f0d1a3820ae45ab6ae8dd7e89000c0154b7f5b783bffd345763bda2b5af315e7`
was rechecked without rerunning the suite. Historical8f/812 failures are retained.

OPS-08/current-leg source remains published93ee in Draft116, normally containing
aded. All5canonical source checks are qualified: Backend47369532944 attempt2
SUCCESS and Portable47369538480 SUCCESS. PG artifact15863789778 has
1690PASS+5allowed/1695discovered,0failure/error; archive SHA256
`a63e02dc91d77fb5b661a5b1056299d1fb84a5c2e7286d80330a8c7199bed080`
rechecked. Architecture24PASS, H21032PASS+17allowed and Portable65migration
cold/restart/HTTPS foundation evidence remain compatible. Architecture attempt1
bootstrap429/0Java and its single recovery are preserved; no new PG execution is
inferred from attempt2. Source CI qualification does not replace required normal
PR association, legal merge/postmerge or business acceptance.

Actual5743 has been recovered after the pause using the same93ee images/five
containerIDs/eight volumes. Full frozen V68 read-only snapshot and strict existing-
CA HTTPS readiness PASS.65migrations/220tables/209oldtable hashes/old roles,
memberships/function OIDs/owners/ACL remain unchanged; feature flagsOFF and no new
login/grant/physical fact. Scoped offline backup restoration now also PASS: the
retained preV68 archive restores its original209tables/row hashes and58migration
history throughV61 with matching authority/catalog; only the owned network-none
disposable clone was used and cleaned. This supersedes the earlier unperformed-
restore observation; it is DEV-01.b recovery evidence, not M3 physical acceptance.

Source qualification above does not satisfy either increment's full DoD; consult the Task Directory for current status. Smallest remaining Triet outputs are
Native privacy/race correction and separate TRANSPORT_1/DEPART/ARRIVE consumer,
then compatible same-target genuine two-sided Mobile/Web/API/PG proof using exact
shared records. OPS-09.a additionally needs authoritative current assignment/
terminal source; full Delivery/POD remains the distinct M4 dependency. Nam's
Business notice deadline/currentness correction remains open. Environment/schema
readiness and component/source CI are not PRODUCER_READY or MilestoneDONE, and no
new activation/authority or lease is implied. Current evidence and exact requests
remain in the existing shared handoff; Task Directory publication is SYNC_PENDING
until normal develop integration.


### 2026-12-06 current-leg REASSIGN currentness correction

Nam genuine e31 on11982 exposed a pre-command immutable DETAIL check that
self-invalidates after a legitimate assignment/version update. The existing
mandatory Planning test now exercises the actual current-leg producer for
REASSIGN; all old CREATE assertions and runtime history remain retained.
See the current OPS-07.a Task Directory evidence for scoped RED/GREEN and DoD.

New owning Java source ABI only: LinehaulPlanning.reassignWithSource(OpsAccess,
UUID site, UUID key, Command, Function<ReassignmentView,CoverageWindow>,
Function<RecordedView,T>). Default unavailable. The actual JDBC owner issues the
view only after original-key replay admission and actual current Trip/version/
route read. Its trip()/requireCurrent(resource) deny another holder, physical
Connection, thread, changed source or escaped callback. It closes BEFORE mutation.
Original SQL still locks/validates expected version, sealed set, current native
Ops/Driver/route/coverage at write/deferred commit; original receipt proof remains
privately checked on the same physical transaction. No caller-supplied route or
bindings and no global read-guard removal, schema, EXECUTE or IAM change.

PR121 notification/currentness, PR125 Orders availability and PR126 Network
Receiving are normal-merged ancestors of develop d7ee7168. Reuse their existing
outputs/evidence. V71 initial NONE remains read-only, never Delivery/POD.
Both named physical windows remain CLOSED; this source correction grants no
target activation, regrant, renewal or runtime acceptance exemption.


### Current Reassignment correction exact-head CI qualification

PR119 source1ae0325d now has all six required checks SUCCESS. Newly terminal PGjob146071669039/run47646062720/artifact15989553872 ZIPsha256fc8e444f44ace9d806a3fc8167cab7e7fd147ed034104b4f88616f1400aa3e8e is independently bound to actual source/job and all1867 frozen identities:1862PASS/5allowed Foundation skips/169suites, no missing/duplicate/unexpected outcomes. Existing exact1ae H21195+17,Architecture24,Portable/Mobile/guard qualification retained. Private planning1ae-postgres-ci-qualified-safe.json stores actual verification. The real non-null current-leg producer RED-to-GREEN36 correction and historical106runtime evidence remain. This proves CI, not fresh shared e31 Reassign/Web-Mobile acceptance or parentDONE. Named windows remain closed; no target/schema/scope/flag/renewal action or old-head rerun. Next executable is owning coordinated same-target Reassign verification once compatible readiness and an already-valid approved window exist; no automatic lease or fabricated physical/custody fact.
