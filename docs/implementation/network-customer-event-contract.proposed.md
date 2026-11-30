# NER-V1 — Customer Network events / A-NET-EVENT-READ-01

2026-11-30 · `NER-V1-PROPOSED-20261130` · **PROPOSED / NOT_APPROVED / NOT_IMPLEMENTED**.
Provider Hoàng V1-B (Dispatch facts); consumer Nam V1-A (Orders/Customer).
Tasks B-S2-01/06, B-S3-05/06; consumers A-S2-02/A-S3-01. Not a new execution plan.

Responds to [Nam finding/input disposition7271443756](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7271443756).
Approved `CarrierCargo/carrierLookup/carrierAtStation` is reusable at its current
booked-Station actor/site/purpose; no Orders edit lock or replacement engine is
required there. Its contacts/price fields must not be serialized into mixed-owner
Inventory/events. SPM `StationParcelPreparation` remains an OPS-context port,
not a Customer authorization adapter. No OPS credentials cross over.

This is a **new public Customer event boundary** needing affected Orders/Dispatch
and independent technical/security review. S1 ACK and A-S2-01_INPUT_READY do not
approve it. Every new field/type/route/name below is **[PROPOSED]**.

## 1. Exact authorization candidate

Actual owning interfaces: `ShippingDrafts.Access`, `BusinessPreparations.Access`,
`PilotHandling.self/businessSelf`, `PilotShipments`/`BusinessShipments`, genuine
Identity Customer admission and Merchant `BusinessWorkspaces.Scope`.
Existing HTTP composition creates access inside trusted admission callbacks;
these are never deserialized request grants.

Proposed **Orders-owned** `orders.api.NetworkEventReadAuthorization`:

```java
<T> T personal(ShippingDrafts.Access actor, UUID shipmentId,
               Function<Permit,T> read);
<T> T business(BusinessPreparations.Access actor, UUID shipmentId,
               Function<Permit,T> read);
void requireCurrent(Permit permit);
```

Proposed permit properties: `shipmentId,ownerType,canonicalParcelIds,
scopeFingerprint,requestId`. This is an issued capability, not an authority-
bearing public JSON record or constructor accepting owner IDs. Issuer runtime
belongs to Nam; this proposal does not assign or edit that source.

Required behavior:

1. Issue only within actual owning Personal/Business authorized callback and the
   same physical Identity transaction. Revalidate canonical Shipment/Parcel set.
   Personal account is owner; Business uses actual Organization and immutable
   facility, never creator account as owner.
2. Reuse current owning handling/Shipment read permission only if Nam explicitly
   approves (including `shipment.draft.read` where current code uses it). Recheck
   current membership/authority version, facility scope/active facility. Null
   facility requires Org-wide authority and never widens a facility grant.
3. `requireCurrent` validates the actual issued instance, issuer/datasource,
   transaction/callback lifetime and current owner/grants, before and after read.
   Copied/constructed/escaped/foreign-source permit denies; matching public fields
   or a no-op callback never grants authority. Exact issuance design needs review.
4. No business mutation/meaningfulAction, token retention or extended callback
   lifetime. No new role/permission/grant or SPM physical policy bypass.

Proposed **Dispatch-owned** `dispatch.api.NetworkExecutionFacts`:

```java
NetworkEventPage shipmentEvents(NetworkEventReadAuthorization.Permit permit,
                               String afterCursor, int size);
```

Dispatch calls the approved Orders issuer's `requireCurrent` before any data/
cursor/receipt query and again before return. Queries remain within authorized
canonical Shipment/Parcel IDs. Workflow composes public ports; Orders does not
import Dispatch internals. Dispatch→Orders public dependency follows current
direction, but exact architecture/transaction review remains mandatory.
This replaces the vague NetworkFactsAccess placeholder: caller-supplied
authorization interfaces cannot be accepted without issuer verification.

## 2. HTTP, paging and denial candidate

| Audience | Proposed GET path | Admission |
|---|---|---|
| PERSONAL | `/api/v1/customer/shipments/{shipmentId}/network-events` | Genuine Customer + Orders personal owner check |
| BUSINESS | `/api/v1/merchant-organizations/{organizationId}/shipments/{shipmentId}/network-events` | Current Business context + owning Org/facility check |

Only optional `afterCursor` and `size` once each; default20/range1–50. Reject
unknown/duplicate query parameters, body owner/actor/site overrides. Nonzero
canonical UUID path IDs; route Org equals verified resource Org. Read-only,
no Idempotency-Key/write ETag; response private,no-store and no cross-subject cache.

Errors proposed:400 VALIDATION_FAILED/CURSOR_INVALID;401 SESSION_INVALID;
403 AUTHORITY_REQUIRED for absent current audience/permission;404
RESOURCE_NOT_FOUND for foreign resource;409 CURSOR_STALE when scope/watermark
changes;503 SOURCE_UNAVAILABLE. Recheck permission before private existence/count/
receipt details. Unknown/missing/corrupt source must not become empty timeline.

## 3. Exact source envelope and truthful visibility

```text
NetworkEventPage {contractVersion:"NER-V1",shipmentId,items:NetworkEvent[],
                  nextCursor:string|null,hasNext:boolean,observedAt:serverInstant}
NetworkEvent {sourceEventId,shipmentId,parcelIds,sourceKind,sourceId,
              sourceVersion,sourceSequence,type,occurredAt,siteId,
              previousMovementRefs}
```

`parcelIds` is the nonempty authentic source set intersected with the authorized
canonical Shipment. A mixed Manifest may appear in multiple Shipment views;
dedup key is **(sourceEventId,shipmentId)**. No fabricated replacement event is
persisted just to publish a timeline. Foreign Shipment IDs/Parcel counts/full
Manifest lists cannot leak. `siteId` exposes only reviewed operational location.

| Proposed type/sourceKind | Required authentic source | Never implies |
|---|---|---|
| SORT_DECISION_RECORDED / SORT_DECISION | Committed reviewed sort decision for actual accepted Parcel | Transfer/Hub custody |
| MANIFEST_SEALED / MANIFEST | Committed exact sealed revision including these Parcels | IN_TRANSIT/current-holder transition |
| TRANSFER_HANDED_OVER / TRANSFER | Actual sender/transport handover + committed movement | Hub receive/Delivered/PAID |
| HUB_PARCELS_RECEIVED / TRANSFER | Actually confirmed received subset/destination receiver | Missing Parcels received/shortage resolved |
| TRANSFER_RECONCILED / TRANSFER | Complete expected receipts and approved exception closure | Courier/POD/Finance outcome |

`sourceId/sourceVersion/sourceSequence` bind real immutable owning facts;
Manifest version, movement revision and S1 handling version are different.
`previousMovementRefs` includes only authorized `{parcelId,movementRevision,
sourceEventId}`. Exclude contacts, addresses, money/payment, actor/driver PII,
scan/private proof URLs, credentials and operational receipt keys.

Publishing/reading does not mutate immutable Booking snapshot or S1 Handling.
New UI status mappings need separate approval; partial movement cannot silently
become whole-Shipment state. Finance/Claims fee triggers are outside this reader.

## 4. Causal order, cursor and replay

- Preserve per-source sequence and per-Parcel movement chain. Timestamp sorting
  is display only, not invented global causal order across Manifest/transfer.
- First query captures consistent source watermark vector in its transaction.
  Cursor binds version, verified subject/resource scope fingerprint, page size,
  watermarks and last source keys. Opaque integrity-protected encoding/key use
  must be reviewed; raw unvalidated base64 JSON is insufficient. No new provider/
  secret/key policy is selected by this candidate.
- Same current-authority cursor gives stable page membership; later events beyond
  captured watermark appear only in a fresh first query. Changed/unavailable scope
  or source cannot reset to global data. Foreign account/Org/facility/Shipment
  cursor denies before enumeration; revocation invalidates page/receipt replay.
- No runtime mutation/dedup table is needed for the read. Nam deduplicates by
  projection tuple; repeated pages cannot create custody/payment effects.

## 5. Review decisions and tests

| ID | Required decision / owner | Status |
|---|---|---|
| NER-D01 | Nam: Personal/Business issuer and exact current read-permission reuse | PENDING_NAM_REVIEW |
| NER-D02 | Nam/Hoàng + independent security reviewer: genuine permit/source/lifetime/current validation | PENDING |
| NER-D03 | Hoàng source/Nam consumer: envelope/types/privacy/order/cursor/dedup | PENDING |
| NER-D04 | Approved SPM/TRH source/schema/guards; no private cross-read workaround | BLOCKED_SPEC012_SPEC013 |
| NER-D05 | Sole writer per Orders/Dispatch/Workflow/client path + different reviewer | UNASSIGNED; Hoàng authors docs only |

Tests required after approval: owner/foreign account; Business Org/facility/null-
facility/current membership; revoked/expired/constructed/escaped/foreign-source
permit; wrong cursor resource/size/authority; two-owner Manifest projection privacy;
exact source/Parcel/version binding; Seal not movement; partial Hub not whole-set
success; stable watermark paging/dedup; unavailable distinct from empty; real
Customer/Business UI→HTTPS→PG18→read-back with actual upstream events. Relevant
DB-role/architecture/transaction regressions remain mandatory. New reader tests
are **NOT_RUN**; producer implementation SHA/event refs do not yet exist.

`B2A-S2/S3-EVENTS`: approved version+consumer ACK, accessible tested source+
consumer run/ACK and actual event provenance+verification are separate levels.
This publication is not CONTRACT_READY and creates no runtime/API/DDL/grant,
writer assignment or third-party approval. Nam input-ready is reused only in scope.
