# Hoàng V1-B — S2/S3 approval disposition and executable acceptance matrix

2026-11-30 / T2. Execution request targets S1 then S2 then S3 today if gates
permit. Original targets remain S2 03/12, S3 04/12, S4 05/12.
**Design/test-plan deliverable only. S2/S3 runtime BLOCKED_APPROVAL.**

## G0 disposition and canonical reuse

Baseline `a9184adf1ecd367ebdf98687aa335ed1b2dde975`, fetched remote matches local.
Read AGENTS/North Star, Hoàng assignment V.1–V.3/VI, active calendar, actual
Spec012/013 source and S1 public ports. Current open PRs #55/#57/#58 do not
provide Spec012/013 approval. Nam Solo proposal remains PROPOSED/NOT_EFFECTIVE.

- Reuse Dispatch `pilot_custody`, `pilot_intake_acceptance`, scans/audit/receipts,
  site/version/link/assignment and dedicated OPS admission; Orders owns canonical
  Parcel/Shipment/owner/immutable route/Booking facts through public ports.
- Actual `/ops/station` UI already performs intake, not an Inventory query.
  `CarrierNetworkReads` and Admin Hub metadata are not Inventory or Hub Receiving.
- `OperationalStationIntake.require` is intake authority, not an approved
  Inventory/Sort/Manifest permission. Do not reuse the BIA ACTIVE-Org wrapper
  for post-acceptance custody without a policy decision.
- No second Inventory table/balance, new Orders private SQL or duplicated
  acceptance engine. Merchant packing/handover documents are not Carrier manifests.

## Spec012 consolidated review register

Reference: [unchanged SPM-V1 proposal](../spec012-station-preparation-contract.proposed.md).
All decisions below are **PENDING**, not approved by this execution order.

| Item | Exact decision / boundary | Required disposition |
|---|---|---|
| SPM-POL-01 | Read/prepare already-held cargo after sender Org suspension; fail-closed hold dependency; no new intake | Approve bounded physical-custody policy; distinguish Merchant admission from existing goods |
| SPM-POL-02 | 1–100 distinct Parcels; one Station/service/next Hub; whole held Shipment set, no split; mixed customers without PII | Approve exact-set and capacity/split boundary |
| SPM-POL-03 | Draft replace/cancel with reason; immutable Seal; no unseal/sealed cancellation | Approve allowed transitions/correction exclusion |
| SPM-POL-04 | Explicit effective destination→next-hop rules using approved NWS links/SIM tuples | Approve trusted Local/Test rule publication; outgoing link alone is insufficient |
| SPM-PERM-01…03 | Proposed PARCEL_INVENTORY_READ/PARCEL_SORT/MANIFEST_PREPARE plus existing SITE_READ | Exact privilege/capability delta and independent security review; no implicit grant |
| SPM-API-01…11 / DTO-01…15 / PORT-01 | Inventory, sort, manifest/receipt operations and errors/version/key semantics | Provider/consumer review before any production route/DTO/port |
| SPM-DB-01…07 | Rule/sort/manifest/reservation/audit/receipt facts, canonical custody remains sole location source | Exact schema/FKs/invariants/ownership reviewed; no migration version reserved |
| SPM-SQL-01 / ACL-01 | Bounded operator function/private guards/runtime privileges | Independent technical/security review, fixed ownership/search_path and no broad cross-private access |
| Writer/reviewer | Hoàng proposed for Network source; shared Workflow/nav/migration each separately assigned | Affected-owner agreement names sole writer and independent reviewer; currently UNASSIGNED |

The existing proposed whole-Station decomposition is not full Spec012 acceptance;
bag hierarchy/capacity/variance and other canonical requirements remain separately
traceable. No approval heading, policy, migration or allowlist is rewritten.

## B-S2-05 UI gap map — proposed screens, no route implemented

| Task/actor | Existing source to reuse | Missing UI/API workflow | Required states / acceptance |
|---|---|---|---|
| B-S2-01/05 assigned OPS | OperationsApp, InternalShell, staff-client, canonical intake/custody | Site-scoped Inventory list/search/filter/paging and Parcel detail/current holder | Loading/empty/unavailable/denied/revoked/error; cohort-safe totals; persisted exact holder, no client site override |
| B-S2-02/05 sorting worker | Effective site assignment and immutable Orders route facts | Barcode + explicit route-rule/version decision, reasoned re-sort history | Wrong route/service/site/holder/stale rule denied; display committed sort/version only |
| B-S2-03/05 manifest preparer | Canonical Parcels, sort decisions after approval | Exact-set Draft/create/replace/cancel/detail/preview | Duplicate/foreign/held/partial set rejected; show current version/set digest, preserve input on conflict |
| B-S2-04/05 sealer | Same Draft/ordered reservation mechanism after approval | Review exact list then Seal/read receipt | Prevent double submit; stale/conflict/unknown outcome recovery; no editable Seal and no movement badge |
| B-S2-06 verification | Existing test lifecycle and real HTTPS/PG18 harness | Personal/Business actor journeys + security/race/rollback assertions | UI→HTTPS→same PG18; screenshots are supporting evidence, not fake success fixtures |

Existing shared shell/nav/generated client must not be edited without its own
writer agreement. No mock UI is exposed as a usable runtime feature.

## B-S2-06 acceptance matrix — NOT_RUN, gated on approved Spec012

| ID / tasks | Actual setup/action required | Expected invariant / evidence |
|---|---|---|
| SPM-T01 / B-S2-01/06 | Real Personal and Business Booking→2 scans→accept→Inventory | Exactly canonical accepted set/current site; no custody balance duplicate; HTTPS/PG18 refs |
| SPM-T02 / B-S2-01/05 | Wrong site/actor, revoked/expired assignment, page/filter/search | Deny before private existence/count/receipt; same filtered cohort for items/total |
| SPM-T03 / B-S2-02 | Current explicit route rule + literal canonical barcode | Persist immutable sort/version; wrong service/destination/link/rule or held/moved Parcel has zero effect |
| SPM-T04 / B-S2-03/04 | Exact Draft→replace/cancel or Seal | Complete whole-Shipment set, distinct Parcels; immutable history, Seal does not change custody/tracking to movement |
| SPM-T05 / B-S2-04/06 | Competing manifests and stale ETag/sort revision | At most one active reservation per Parcel; stale/duplicate/foreign sets cannot commit |
| SPM-T06 / B-S2-04/06 | Lost reply/same key versus changed payload/actor/site | Recover original authorized receipt; conflicting binding denied; no duplicate command effects |
| SPM-T07 / B-S2-06 | Inject late item/reservation/audit/receipt failure | Full rollback; no partial seal, allocation or phantom inventory; prior Booking/UNPAID intact |
| SPM-T08 / B-S2-01/06 | Cold + populated forward upgrade and direct-DML negatives | Correct PG18 owners/FK/CHECK/ACL; historical checksums/rows preserved, no PUBLIC or foreign private-read expansion |
| SPM-T09 / B-S2-05/06 | Assigned Ops browser list→sort→Draft→Seal→reload | Real HTTPS/read-back, empty/deny/stale/retry/loading/responsive states; downstream consumer tests + ACK |

## Spec013 / B-S3-01…06 bounded contract proposal

[Spec013](../../../specs/013-linehaul-trip-hub-transfer/spec.md) is
NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION; design is a candidate. No exact approved
runtime contract was found. The following is **PROPOSED**, not wire API/schema.

| Boundary | Minimal decision needed before runtime |
|---|---|
| Source set | Reference immutable sealed Manifest revision/digest, exact canonical Parcel IDs and actual sender holder/site; topology/config/PDF cannot supply physical custody |
| Sender→transport | Authenticated sender + independently valid transport actor/assignment; actual scan/handover/proof; exact expected per-Parcel custody version; no body-created authority/time |
| Transfer | Record IN_TRANSIT only after valid handover; one current holder per Parcel, immutable event/receipt/audit in the same approved transaction |
| Hub arrival | Effective destination Hub + assigned receiver; read expected set, scan actual Parcels, keep expected/scanned/received/discrepant sets distinct |
| Discrepancy | Explicit missing/extra/wrong/damaged/partial-arrival evidence and reason; no silent whole-Manifest completion, loss/compensation or reconciliation policy invented |
| Receive/reconcile | Approve partial-receive rules and authorized resolution; exact accepted subset updates only corresponding holder/location/version; never teleport unscanned goods |
| Recovery | Scoped key/version/set binding, replay receipt, concurrent sender/receiver/revocation/moved Parcel denial, full late-failure rollback or separately approved pending recovery |
| Publication | Authenticated redacted event reader to Nam; actual received eligible Parcel set to Triết via reviewed DEH contract; immutable event provenance |
| Security/schema | New actor/proof/permission/state/API/DB/ACL manifest, independent L3 review when applicable; one writer and different reviewer per shared change-set |

Proposed actor UI: sender sealed-Manifest review→scan/handover/receipt;
destination Hub arrival queue→expected-versus-observed scan comparison→explicit
discrepancy→receive/read-back. Include loading/empty/denial/stale/unknown recovery.
Routes and permissions remain undecided until review.

| Proposed test / tasks | Required actual result (NOT_RUN) |
|---|---|
| TRH-T01 / B-S3-01/02 | Approved sender→transport handover creates one genuine movement/current holder transition; Seal alone never does |
| TRH-T02 / B-S3-03/04 | Destination Hub scans exact set and receives; wrong destination/actor/stale handover denied |
| TRH-T03 / B-S3-03/04 | Missing/extra/wrong/partial scans produce explicit discrepancy and preserve each unreceived Parcel holder |
| TRH-T04 / B-S3-02/04/06 | Two operators/replay/revocation race and injected late receipt/audit failure: one valid outcome or full rollback |
| TRH-T05 / B-S3-05 | Dispatch read only after actual received eligible custody; held/returned/moved/stale Parcels denied |
| TRH-T06 / B-S3-06 | PG18 catalog/checksum/upgrade + sender/Hub UI→HTTPS→PG18→Nam/Triết consumers on tested revision |

S3's primary dependency is internal S2 evidence + Spec013 authority; it is not a
blanket wait for Nam/Triết. Consumer changes are coordinated separately.

## Pickup receiving preparation / B-S5-01

Request from Triết: actual Sender→Courier collection event/proof, exact Parcel
set, current Courier holder/version/site and valid assignment. Proposed Station
receive reuses canonical custody pipeline with scan/compare/ACK/receipt and
rollback; it must not disguise Pickup as Customer Drop-off or accept twice.
Nam supplies only approved customer Request/Booking context, not collection facts.
C2B-S5 and C2B-S6 evidence/approved reverse contract remain WAITING; no runtime
Pickup/Return is opened by this plan.

## Decision and next executable work

S2/S3 G0 runtime **BLOCKED**; G1–G4/G6 new runtime **NOT_RUN**; G5/G7 **BLOCKED**.
UI gap/test-plan artifact is completed, not FEATURE_FULL_STACK_PASS.
Review request: affected Co-Owners decide SPM consolidated scope and Spec013
minimal handover/receive/discrepancy policy, with exact writer/reviewer and security
disposition. Hoàng does not self-approve. While waiting, finish S1 verification,
publish B2A/DEH evidence/proposal and handle concrete consumer findings in scope.
