# TRH-V1 — Transfer / Hub Receiving exact review candidate

2026-11-30 · Hoàng V1-B · **PROPOSED / BLOCKED_CONTRACT / NOT_IMPLEMENTED**.
Candidate `TRH-V1-PROPOSED-20261130`, source reviewed `8db9c621aa5ad0cb4c5cadf796017a811804dd8d`.
This is a concrete review artifact for B-S3-01…06, not runtime authority, a new
execution plan, physical evidence or full Spec013 acceptance. Every new name,
field, state, permission and database object below is **[PROPOSED]**.

Sources: [Spec013](../../specs/013-linehaul-trip-hub-transfer/spec.md),
[existing S2/S3 disposition](v1-team/ArgoPost_V1_T2_Hoang_S2_S3_Readiness_2026-11-30.md),
[SPM-V1](spec012-station-preparation-contract.proposed.md),
[S1 verified consumer packet](v1-team/ArgoPost_V1_T2_Hoang_S1_Consumer_Handback_2026-11-30.md).
S1 ends at Station AT_STATION. Nothing in the S1 approval/ACK or PR59 docs merge
approves this candidate or new privileges. Original S3 target remains 04/12.

## 1. Existing source and exact prerequisites

Existing Dispatch pilot intake/custody and NWS site/version/link/assignment
remain canonical. Accepted custody is immutable intake provenance; no existing
movement ledger, valid transport-driver admission, trip/leg/checklist/seal
execution or Hub receive API was found. A Hub registry row is not a receipt.

| Prerequisite | What must be approved/tested before corresponding first use |
|---|---|
| SPM sealed source | Exact `station_manifest` revision/digest/service/next Hub and canonical set from approved S2; SPM is still a proposal |
| Transport actor | Genuine assigned line-haul actor/context, effective trip/leg/from/to, expiry, approved seal/checklist and transport acceptance receipt; no OPS body field, role label or synthetic driver identity substitutes for it |
| Network authority | Current dedicated OPS context and exact effective site capabilities/assignment; permissions below require L3 review before allowlist changes |
| Orders operational snapshot | Existing canonical immutable Booking/Parcel references consumed at origin through approved ports; a separately approved minimal read capability if additional Hub fields are needed |
| Current holder | One verifiable committed custody history per Parcel, not `AT_STATION`, topology, a Manifest field or customer status text |
| Consumer event read | Reviewed scope/owner/site/event/version contract before Nam wiring; no application private Orders/Dispatch SQL |

Station staff cannot acknowledge on behalf of a driver. Arrival acknowledged by
driver does not equal Hub receiver acceptance. Trip scheduling, driver app,
vehicle/checklist policy, delay/reroute and proof sources stay explicit canonical
Spec013 requirements; this candidate neither implements nor waives them.
Missing transport authority/proof source is a **hard blocker**, not an optional field.

## 2. Policy and state decisions requiring explicit review

| Decision | Concrete proposed semantics | Unapproved consequence / reviewer |
|---|---|---|
| TRH-POL-01 | One sealed Manifest revision, origin, destination Hub, service and transport leg per transfer; no split outbound loading; exact 1–100 distinct booked Parcels consistent with SPM | Affected Network/transport owner approves bounds; not inherited from assignment |
| TRH-POL-02 | Whole exact set must be actually scanned and acknowledged by independently authorized transport actor before one atomic sender→transport handover | Approve proof/current-assignment port and one transaction writer; OPS cannot act as driver |
| TRH-POL-03 | Hub may receive a nonempty actually scanned expected subset. Unreceived expected Parcels remain with transport; discrepancy stays open. Extra/foreign observations never change custody | Explicit partial receive/discrepancy policy; not a silent full Manifest completion |
| TRH-POL-04 | Additional receiving sessions may receive remaining expected Parcels while transport authority/history remains valid. One Parcel cannot be received twice | Approve multiple-session versioning/receipt behavior and final reconciliation conditions |
| TRH-POL-05 | Reconcile only after every expected Parcel is received and no unresolved discrepancy remains. Missing/unsafe/unknown excess is never resolved by changing expected set or marking received | Shortage close/loss/damage/compensation/return need separate exact policy; blocked unresolved transfer is permitted |
| TRH-POL-06 | Existing S2 Manifest reservations stay immutable after Seal; transfer exclusivity and current custody prevent reuse; no unseal/delete/reservation release workaround | Review SPM compatibility; this is not a second inventory balance |

Transfer status proposal: `PREPARED → IN_TRANSIT → PARTIALLY_RECEIVED → RECEIVED → RECONCILED`;
`IN_TRANSIT → RECEIVED` is allowed for a full first session. `PREPARED → CANCELLED`
is allowed with reason before handover only; it does not unseal or mutate S2.
No cancellation/teleport/reverse after handover without separate approval.
`discrepancyOpen` is a derived flag, not a state that rewrites physical location.
`RECEIVED` describes the complete expected set; `RECONCILED` also requires approved
exception closure. Neither means Courier dispatch, Delivered, Returned or PAID.

Per-Parcel location comes only from custody facts: Station acceptance→transport
handover→Hub receipt. New movement revision0 is a **proposed initial projection**
over an exact valid S1 acceptance, not an existing field or fabricated scan.
Handover appends revision1; Hub receipt appends revision2. These are unrelated
to Manifest/transfer aggregate versions, Orders handling version1 or site versions.
Further movements require a separately reviewed transition, never version reuse.

## 3. Proposed permissions and transaction authority

Proposed site-bound capabilities: `TRANSFER_READ`, `TRANSFER_PREPARE`,
`TRANSFER_HANDOVER`, `HUB_RECEIVE`, `TRANSFER_RECONCILE`, each also requiring
current `SITE_READ`. Read applies only at the transfer's authorized origin or
destination; mutation is operation-specific. No privilege is inherited from
STATION_INTAKE, role R08/R23/R25/R26, Admin network READ or Merchant Owner.

Transport current authority is provided by its owning approved public interface,
not a newly invented OPERATIONS principal. A proposed transport acknowledgement
reference is an opaque immutable reference verified against genuine source;
passing a UUID is insufficient. No token/key/signature format is selected here.
Actor, holder, assignment and time derive from validated server context/proof.

Workflow composes approved public ports in one local transaction. Proposed lock
order must be reviewed across owners before implementation: existing Identity
authority lock→NWS authority→SPM Manifest→transfer→transport assignment/proof→
sorted original custody rows. If the transport owner already needs another
order, resolve it before code; do not introduce a circular lock or independent
release transaction. Recheck current authority and both participants at commit.

## 4. Exact proposed HTTP/query and input surface

Root `/api/v1/ops/sites/{siteId}`. Existing OPS HTTPS/session/CSRF transport only.
All IDs UUID, nonzero; all versions nonnegative integers within signed64-bit;
all sets are unique, canonical UUID order. Unknown/duplicate JSON fields rejected.
Server rejects actor/owner/holder/timestamp/ready flags in bodies. These routes
are not registered or callable by publication of this document.

| ID | Method / relative route | Body or query → result |
|---|---|---|
| TRH-API-01 | GET `/transfers` | `state?,direction=INBOUND|OUTBOUND,page,size` → `TransferPage` |
| TRH-API-02 | POST `/transfers` | `PrepareInput` → `TransferDetail` |
| TRH-API-03 | GET `/transfers/{transferId}` | none → `TransferDetail` |
| TRH-API-04 | POST `/transfers/{transferId}/handover-scans` | `BarcodeInput` → `TransferScan` |
| TRH-API-05 | POST `/transfers/{transferId}/handover` | `HandoverInput` → `TransferDetail` |
| TRH-API-06 | POST `/transfers/{transferId}/receiving-sessions` | `ReceiveStartInput` → `ReceiveSession` |
| TRH-API-07 | POST `/transfers/{transferId}/receiving-sessions/{sessionId}/observations` | `BarcodeInput` → `ReceiveObservation` |
| TRH-API-08 | POST `/transfers/{transferId}/receiving-sessions/{sessionId}/confirmation` | `ReceiveConfirmInput` → `TransferDetail` |
| TRH-API-09 | POST `/transfers/{transferId}/reconciliation` | `ReconcileInput` → `TransferDetail` |
| TRH-API-10 | POST `/transfers/{transferId}/cancellation` | `ReasonInput` → `TransferDetail` |
| TRH-API-11 | GET `/transfer-receipts/{operationKey}` | none → `TransferReceipt` |
| TRH-API-12 | GET `/transfers/{transferId}/events` | `afterSequence?,size` → `TransferEventPage` |

Pagination: page>=0, size1–50, direction required; filter/count/items from one
scoped cohort. No authorized site means authority denial, not global discovery.
All mutations require UUID Idempotency-Key. Except Prepare, commands also require
transfer `If-Match: "vN"`; confirmation additionally binds receiving session version.
Create transfer/session/scan/observation returns201; replay returns original
authorized status/result; other success200. ETag always names committed transfer
aggregate version, not Parcel custody or receiving-session version.

### DTO definitions — all PROPOSED, not approved runtime types

- `PrepareInput {manifestId,manifestVersion,manifestSetDigest,transportLegRef}`.
  origin/next Hub/service/exact set derive from immutable sealed source. Digest
  is lowercase64hex; leg reference resolves current approved transport source.
- `BarcodeInput {barcode}`: exact canonical `AP-P-` +32lowercasehex, max37chars.
- `HandoverInput {scanIds,expectedCustodyVersions,transportAcknowledgementRef}`.
  each expected version entry `{parcelId,movementRevision}`; both sets exactly
  match Manifest; scan IDs belong to current operation/site/actor and current set.
- `ReceiveStartInput {transportArrivalRef}`: verified actual destination arrival
  source, not an acceptance on behalf of the Hub receiver.
- `ReceiveConfirmInput {sessionVersion,observationIds,receivedParcelIds,expectedCustodyVersions}`.
  received set is nonempty observed expected subset; duplicates/already received
  fail. Client cannot assert shortage/excess resolution, holder or acceptedAt.
- `ReconcileInput {expectedSetDigest}`; server requires complete expected receipt
  set and no open discrepancy. No client force/waive/missing-as-received flag.
- `ReasonInput {reason}`: trimmed1–500chars, bounded safe text/no private attachment.
- `TransferDetail {id,version,state,originSiteId,destinationSiteId,serviceCode,
  manifestId,manifestVersion,manifestSetDigest,transportLegRef,expectedParcelIds,
  receivedParcelIds,discrepancyOpen,createdAt,handedOverAt,receivedAt,reconciledAt}`.
  IDs/versions/sites are authoritative result fields, never body authority.
- `TransferPage {items,total,page,size}`: items omit full Parcel arrays and proof refs.
- `TransferScan {id,transferId,parcelId,siteId,actorId,observedAt}`.
- `ReceiveSession {id,transferId,version,state,expectedRemainingParcelIds,observationIds}`,
  state `OPEN|CONFIRMED`; confirmed session immutable.
- `ReceiveObservation {id,sessionId,classification,parcelId,observedAt}`,
  classification `EXPECTED|ALREADY_RECEIVED|UNEXPECTED`. Unknown/foreign Parcel
  returns `UNEXPECTED,parcelId:null`; never reveals another shipment/contact.
- `TransferReceipt {operation,targetId,resultVersion,eventIds,outcome}`,
  outcome COMMITTED. Lookup bound to original actor/site/key and current rights.
- `TransferEvent {id,transferId,sequence,type,manifestId,manifestVersion,setDigest,
  parcelIds,siteId,actorId,occurredAt,sourceReceiptRef}`. Per-transfer sequence
  increments1 under lock; immutable and unique. `TransferEventPage {items,nextSequence,hasNext}`.

Proposed errors:400 VALIDATION_FAILED;401 SESSION_INVALID;403 AUTHORITY_REQUIRED;
404 RESOURCE_NOT_FOUND for foreign resources;409 STATE_CONFLICT/KEY_CONFLICT/
SOURCE_CHANGED;412 PRECONDITION_STALE;422 PARCEL_SET_INCOMPLETE/TRANSPORT_PROOF_INVALID/
DISCREPANCY_OPEN;503 SOURCE_UNAVAILABLE. Permission check precedes private
existence/error details. Unavailable proof/grant source fails closed, not READY.

## 5. Custody, discrepancy and concurrency invariants

- Prepare snapshots exact sealed source; custody remains at Station. Each Parcel
  may have only one nonterminal transfer. Different manifest/version/route conflict.
- Outbound scans are actor/site/transfer-bound. Handover requires exact scan set,
  valid independent transport acknowledgement, version match and current holder.
  All Parcel movements, source event, audit and receipt commit together or roll back.
- Receiving observations do not themselves create custody. Confirmation appends
  movement only for exact nonempty observed expected subset; sender/transport
  cannot mark arrival as receipt. Expected-minus-received creates explicit SHORT
  discrepancy; unknown/excess creates EXTRA without fabricating canonical identity.
- Repeated expected barcode in one session returns original observation for its
  scoped key; a conflicting command is denied. Do not overwrite scan provenance.
- Adding a new observation or receiving confirmation increments locked aggregate/
  session versions as applicable. Competing sessions cannot receive the same
  Parcel twice; stale confirmation fails with no partial side effect.
- Already received goods remain at Hub; missing goods remain with transport.
  Reconciliation cannot erase discrepancy/history or label missing goods received.
  Resolution beyond later actual receipt is a separate reviewed policy dependency.
- Same actor/site/operation/key+canonical input+original versions recovers original
  receipt after current-authority recheck, before stale ETag rejection. Changed
  key binding/input conflicts; revoke/expire never replays private receipts.
- Lost reply uses GET receipt then authoritative read-back; no automatic second
  physical command. Injected scan/audit/event/receipt failure leaves zero partial
  movement; late revocation/transport change serializes to valid commit or denial.

## 6. Proposed Dispatch persistence/security manifest

No migration number reserved; no SQL applied. Next free forward version must be
checked against all active sources after approval. V1–V49/S1 rows stay immutable.

| Proposed object | Keys / constraints / source |
|---|---|
| `network_transfer` | UUID PK; origin/destination site FK, exact SPM Manifest revision/digest; positive aggregate version; legal states/times; immutable identity/source; unique active Manifest binding |
| `network_transfer_parcel` | transfer/Parcel PK; exact canonical SPM item/custody FK + original acceptance; immutable expected set/snapshot; no owner invented from actor |
| `network_handover_scan` | UUID PK, exact transfer/Parcel/site/actor/request/time binding; immutable, uniqueness per actor/transfer/Parcel |
| `network_receive_session` | UUID PK; transfer/site/current receiver; positive version; OPEN→CONFIRMED; immutable confirmed data |
| `network_receive_observation` | UUID PK; session/version/expected-or-redacted-extra barcode digest classification; immutable scan evidence; no raw foreign contact/Shipment data |
| `network_custody_movement` | PK(Parcel,movementRevision); FK prior original acceptance and previous movement for revision>1; from/to SITE/TRANSPORT holder variants, exact transfer/receipt/event source; strictly append-only |
| `network_transfer_discrepancy` | UUID PK; expected-set/observed-set/received-set digests and SHORT/EXTRA fact, source session/event; immutable history, no silent correction |
| `network_transfer_event` | UUID PK and UNIQUE(transfer,sequence); event type/time/exact set/source audit/receipt; immutable ordered facts |
| `network_transfer_audit` | UUID PK; actor/site/request/operation/target/input digest/time; append-only required evidence |
| `network_transfer_receipt` | PK(actor,site,key); operation/input digest/original aggregate+session versions/result version/audit/event refs; immutable committed recovery |

Current holder is a Dispatch-owned projection over valid original acceptance plus
latest committed movement; no second Inventory balance/current-holder table. Lock
the original custody row for movement serialization even when no movement exists.
If chain is incomplete, unavailable or ambiguous, read/mutation fails closed.
Direct-DML constraints/deferred checks must enforce complete exact-set handover,
matching source versions/holders/scan/audit/receipt, single movement and rollback.

Proposed private trigger functions: `guard_network_transfer()`,
`require_complete_network_transfer()`, `require_network_transfer_authority()`.
First two SECURITY INVOKER under canonical schema owner; authority checks use
only reviewed current-actor predicates and fixed search_path. If definer access
is necessary, exact owner/signature/ACL/read allowlist needs independent approval;
this document grants no access. No PUBLIC EXECUTE, operator/runtime direct private
guard EXECUTE, new Identity/Orders/Finance SELECT or membership is authorized.

Runtime candidate grants: SELECT/INSERT on new immutable facts/events/audit/receipts;
column-bounded UPDATE only on unlocked mutable transfer/session headers according
to legal transitions. No UPDATE/DELETE on custody/event/scan/receipt history;
no runtime DDL or route/assignment configuration. Existing trusted operator functions
stay unchanged; new permissions need reviewed allowlists/operator manifest.
Exact generated ACL/owner/FK catalog and all referenced column types remain an
implementation gate; proposing these names is not SQL review acceptance.

## 7. B2A-S2/S3 event consumer contract decision

Proposed read-only `dispatch.api.NetworkExecutionFacts` owns scoped immutable
operational events. [NER-V1 / A-NET-EVENT-READ-01](network-customer-event-contract.proposed.md)
now specifies the exact owner-scoped authorization candidate in response to Nam's
concrete consumer finding. Signature candidate:

```java
NetworkEventPage shipmentEvents(NetworkEventReadAuthorization.Permit permit,
                               String afterCursor, int size);
```

Orders issues the permit inside its owning Personal/Business callback; Dispatch
asks the approved issuer to validate current instance/source/owner/grants before
and after the read. Arbitrary caller-constructed fields/interfaces cannot grant
access. Exact issuer and permission reuse remain **PENDING_NAM_REVIEW**, not an
existing public port or new grants.

Proposed NER-V1 page declares contractVersion; event projection fields are
`{sourceEventId,shipmentId,parcelIds,type,occurredAt,sourceKind,
previousMovementRefs,siteId}`. Operational source IDs/versions/sequences, counts
and full mixed-Manifest sets stay internal pending separate disclosure approval.
No customer contacts, tariffs/payment state, arbitrary proof URLs or actor PII.
SPM events expose preparation only; TRH events expose actual handover/receipt only.
Internal per-source sequence and authorized per-Parcel movement links are explicit;
NER4.1 defines deterministic topological display pages, never timestamp causality.
Its encrypted cursor candidate binds a stable cross-request authority fingerprint,
watermarks/digest and continuation while each request needs a fresh genuine permit.
Exact protection/key/lifetime decisions remain pending independent review.
Source event IDs immutable; mixed-source projection dedup uses
`(sourceEventId,shipmentId)`; repeats have no business effect.
No missing-source event or mutable Booking-state rewrite as a tracking shortcut.

Read unavailable→503, foreign resource→404, revoked authority→denial before
existence/receipt; no empty-array substitution for unavailable movement source.
Nam confirms minimal fields, idempotent rendering/order/owner-safe read-back and
canonical Customer tracking requirements. Approval, implementation SHA, consumer
run/ACK and actual event refs remain separate handoff levels.

Nam review6108611530 approves only bounded NER-D01 existing permission reuse;
NER-C01…03 responses now specify causal pages, cursor/permit lifetime separation,
reduced disclosure and proposed CURRENT_READER_PARITY facility history. No new
issuer/security/key/facility policy or TRH/SPM runtime approval is inferred. These
post-Station proposals are not prerequisites for S1 product verification in PR61.

## 8. Required tests and review ownership

| Task | Required proof after approval (all NOT_RUN here) |
|---|---|
| B-S3-01/02 | Two-Parcel Personal/Business real S1→S2 sealed set→sender scans→genuine transport acknowledgement→one atomic movement/receipt; Seal alone remains at Station |
| B-S3-03/04 | Destination Hub actor scans full set and receives via actual Web→HTTPS→PG18; partial expected subset leaves missing with transport and explicit discrepancy |
| B-S3-03/06 | Extra/foreign/duplicate/wrong site/expired assignment/proof/state/version; zero unauthorized disclosure/effect; source unavailable is distinct from empty |
| B-S3-04/06 | Competing sessions/actors, replay/lost response, revoke or assignment-change race, late scan/event/audit/receipt faults; exactly one valid holder or full rollback |
| B-S3-05 | Nam scoped immutable event consumption; current Hub custody/eligibility read only from actual receipt; no Courier/POD scope opened |
| B-S3-06 | Cold + populated forward upgrade, historical checksum/row preservation, owner/ACL/private guard/direct-DML denial, architecture boundaries and required exact-head CI |

Proposed actor UI: sender transfer list/detail, exact sealed-set review, scan/
handover confirmation and committed receipt; Hub inbound queue, expected/scanned/
received/missing/excess comparison, receiving confirmation and discrepancy history.
Pending/empty/denied/unavailable/stale/unknown-write recovery and persisted read-back
are mandatory. Proposed routes/nav/shared shell changes need separate sole writer.

| Review item | Required actor / current status |
|---|---|
| TRH-POL-01…06, physical semantics | Affected Network/transport Co-Owners; **PENDING** |
| API/DTO/read consumer | Hoàng provider + Nam Customer event consumer; affected actor interfaces also reviewed; **PENDING** |
| Transport identity/leg/proof source | Owning authority + independent technical/security reviewer; **MISSING_APPROVED_SOURCE** |
| New permissions/DDL/guards/ACL | Independent L3 review + exact approved delta; **PENDING** |
| Implementation source | Hoàng proposed Network writer; actual assignment per path plus reviewer different from writer; **NOT_ASSIGNED** |
| Shared Workflow/Orders reader/nav/migration | Affected owners agree exact change-set/writer/reviewer; no broad lock claimed; **PENDING** |
| Runtime/slice evidence | Accessible tested SHA, actual UI/PG18 refs, consumer ACK and G0–G7; **NOT_RUN/BLOCKED** |

Hoàng authored this candidate only; no technical approval, third-party signoff,
role grant, transport fact, DDL or production code is generated. Approval must
name the exact candidate digest/decision items and unresolved exceptions. A docs
review/merge approves truthful publication only unless it explicitly supplies
the required technical/affected-owner decisions. Full Spec013 CORE acceptance
cannot be inferred from a bounded Station/Hub decomposition.
