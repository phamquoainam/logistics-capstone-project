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
2. Nam [review6108611530](https://github.com/phamquoainam/logistics-capstone-project/pull/60#pullrequestreview-6108611530)
   **approves bounded NER-D01 permission reuse only**: current Personal owner or
   Business `shipment.draft.read` at the immutable Shipment facility. Current
   membership/authority and scope still revalidate. Null facility requires
   Org-wide authority. This is not approval of the new issuer or event runtime.
   Current `JdbcPilotHandling.businessSelf` uses `scope.permits`; it does **not**
   call `requireActiveFacility`. Additional facility policy is proposed in4.4.
3. `requireCurrent` validates the actual issued instance, issuer/datasource,
   transaction/callback lifetime and current owner/grants, before and after read.
   Copied/constructed/escaped/foreign-source permit denies; matching public fields
   or a no-op callback never grants authority. Concrete issuer design for D02:
   private final Permit implementation, no exported constructor; an issuer-private
   IdentityHashMap binds actual object identity to canonical facts, issuing
   datasource, actual transaction/physical connection and callback-lifetime flag.
   The registry is scoped to that transaction through a private synchronization
   resource key; callback exit invalidates its permits in finally, and transaction
   completion clears the registry. No static/global permit cache or caller
   validator. The validator resolves the actual Orders issuer, checks this live
   registry/connection/callback and revalidates current owning authority before
   and after read. RequestId is correlation only. This remains an unimplemented
   candidate requiring distinct security review and genuine forgery/lifetime tests.
   **Issuance provenance is a separate unresolved D02 boundary:** the existing
   `ShippingDrafts.Access` and `BusinessPreparations.Access` are public interfaces,
   not themselves issuer-registered Identity capabilities. A caller-created
   Access with matching account fields and a no-op `requireCurrent` must not be
   allowed to obtain a genuine Permit merely by opening a transaction. The exact
   trusted admission-to-issuer bridge, source ownership and current-context proof
   must be specified and independently approved before implementation. A private
   Permit registry protects Permit validation after issuance; it does not alone
   authenticate that input bridge. Do not add private Identity/Merchant SQL or
   treat transaction presence, RequestId or a callback as that proof. This is a
   design review requirement, not an assertion of an implemented vulnerability.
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
403 AUTHORITY_REQUIRED only where the actual owning admission maps that denial;
404 RESOURCE_NOT_FOUND for unavailable Business context or resource-bound
Org/facility/permission denial, consistent with the current owning reader;409 CURSOR_STALE when scope/watermark
changes;503 SOURCE_UNAVAILABLE. Recheck permission before private existence/count/
receipt details. Unknown/missing/corrupt source must not become empty timeline.

## 3. Exact source envelope and truthful visibility

```text
NetworkEventPage {contractVersion:"NER-V1",shipmentId,items:NetworkEvent[],
                  nextCursor:string|null,hasNext:boolean,observedAt:serverInstant}
NetworkEvent {sourceEventId,shipmentId,parcelIds,sourceKind,type,occurredAt,siteId,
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

Internal `sourceId/sourceVersion/sourceSequence` bind real immutable owning facts;
**they are not Customer fields**. Mixed-Manifest counts, full sets and operational
revision/sequence disclosures are excluded until separately approved. Manifest,
movement and S1 handling versions remain distinct inside the provider.
`previousMovementRefs` includes only `{parcelId,sourceEventId}` whose Parcel and
authentic predecessor event are independently known and authorized for this same
Shipment. Unknown/foreign references never enter the page or cursor. Missing
required authentic predecessor makes the source unavailable, not silently causal.
Exclude contacts, addresses, money/payment, actor/driver PII,
scan/private proof URLs, credentials and operational receipt keys.

Publishing/reading does not mutate immutable Booking snapshot or S1 Handling.
New UI status mappings need separate approval; partial movement cannot silently
become whole-Shipment state. Finance/Claims fee triggers are outside this reader.

## 4. NER-C01…03 response — exact candidate, still subject to review

### 4.1 Deterministic causal pages (NER-C01)

1. In one consistent authorized read capture each relevant owning aggregate's
   immutable maximum source sequence. Filter by exact authorized Shipment/Parcel
   intersection **before** building the projection. Watermarks remain internal.
   The source must guarantee append-only monotonic sequences and no late insertion
   below a captured watermark; otherwise503 SOURCE_UNAVAILABLE, no partial page.
2. Node key is `(sourceEventId,shipmentId)`. Edges are previous authorized projected
   event of the same source, actual per-Parcel movement predecessor, and transfer
   handover's genuine referenced sealed-Manifest event. Resolve authorized S1
   acceptance predecessors through existing owning handling facts as validated
   anchors; do not fabricate a new SPM event for S1. Unknown/foreign mandatory
   predecessors or cycles fail503; never publish a successor first.
3. Compute a complete deterministic Kahn topological order. Among currently ready
   nodes choose ascending `(sourceKindRank,sourceEventId)`; ranks SORT_DECISION10,
   MANIFEST20, TRANSFER30, UUID canonical lowercase unsigned-byte order. Timestamp
   is display metadata only. Ties within one source remain constrained by its
   source-sequence edges. Projected source gaps from other Shipments reveal no
   count/sequence and do not become visible nodes.
4. Page1 returns the first size nodes; cursor records emittedCount and last node,
   source watermarks and graph digest. Next request recomputes the identical
   ordered projection at those watermarks, verifies digest/count/last node, then
   returns the next size. A predecessor can be an authorized S1 anchor or on a
   previous page; never after its successor. Same cursor deterministically replays
   the same page. New events above the watermark wait for a fresh first query.
   No cursor reset, skip, duplicate tuple or mutable dedup business table.

Example, page size1: sortA(timestamp10:05), sealM(timestamp10:10, depends sortA),
handoverT(timestamp09:59 due clock skew, depends sealM/S1 anchor), receiveR(10:00,
depends T). Pages are **sortA → sealM → T → R**, not timestamp order. T's predecessor
M is on page2, already emitted when T appears on page3; R cannot appear before T.
An independent ready sortB is placed by the fixed rank/UUID tie-break, identically
on recomputation. New arrivalR2 beyond the captured source watermarks is absent
from all pages of that snapshot. A missing authentic M is unavailable, not omitted.

Candidate work bounds: maximum10000 projected nodes and64 source-watermark entries,
not a silent truncation. Exceeding bounds is503 SOURCE_UNAVAILABLE with no partial
timeline/count/cursor. These limits and cost need explicit NER-D03 review before
implementation; this candidate does not assert all future histories fit them.

### 4.2 Stable scope across fresh request permits (NER-C02)

`scopeFingerprint = SHA-256(canonical length-prefixed binary encoding of realm,
authenticated account UUID, PERSONAL/BUSINESS, canonical owner UUID, immutable
facility UUID-or-null, Shipment UUID, sorted canonical Parcel IDs, sorted current
account/membership/permission-scope authority revisions, NER facility-policy ID)`.
Only actual owning sources supply these values. No requestId, access-token jti,
physical transaction ID, callback object identity or permit instance enters this
fingerprint. Two legitimate page requests issue two different permits while the
fingerprint stays equal if authority/resource facts are unchanged. Both new
permits still require genuine issuer/current validation before and after read.

Revoked membership/session/account denies through current admission before cursor
replay. A valid reader whose relevant grant revision or canonical resource binding
changed gets409 CURSOR_STALE, not an expanded/rebased snapshot. A foreign-resource
cursor is400 CURSOR_INVALID after current resource authorization, without foreign
existence/source details. No foreign or unknown previousMovementRefs are serialized.

### 4.3 Concrete protected cursor candidate — NER-SEC-CURSOR-01 [PROPOSED]

Bound token4096 ASCII bytes, decoded plaintext2048 bytes, lifetime15minutes from
server issue time (no sliding renewal), page size1–50 fixed for continuation.
Reject expired/future/unknown-version/unknown-key/malformed/oversize token as400
CURSOR_INVALID; missing required configured protection/source is503, never an
unsigned/base64 fallback. Authentication/resource authority always precede private
cursor/source detail.

Proposed encoding `NER1.kid.base64url(nonce || ciphertext || tag)` with canonical
unpadded base64url, approved-registry kid1–16 ASCII alphanumerics,96-bit random
nonce, AES-256-GCM128-bit tag, AAD UTF-8 encoding of `ARGOPOST:NER-V1:cursor:` concatenated with kid. Canonical binary
plaintext binds fingerprint32bytes, Shipment16, graph digest32, size1byte,
emittedCount unsigned32, last sourceEventId16 plus presence byte, issued/expires
unsigned64, and vector count unsigned16 followed by sorted unique entries
`(sourceKind1byte,aggregateUUID16,maxSequence unsigned64)`, maximum64. Only
internal owning references occur inside authenticated **encrypted** payload;
no operational sourceVersion/count is returned as a Customer field. Every
encoding/width/range and duplicate entry is validated before allocation/query.

**Key decision is not approved or provisioned:** propose a dedicated cursor-only
32-byte server key, purpose-separated from IAM/CSRF/receipt/mail keys; current and
previous kid accepted only during remaining15minute token lifetime, retired kid
rejected. No client/derived public key or nonce reuse. Exact owning key registry,
provisioning/rotation/retention authority and independent cryptographic review
must be recorded under NER-SEC-CURSOR-01; no new provider/secret/storage policy is
selected or reused without approval. Algorithm text is a review candidate, not
activation. D02/D03 runtime stays blocked until this exact decision is approved.

### 4.4 Immutable facility history policy (NER-C03)

Proposed **NER-FAC-HISTORY-01: CURRENT_READER_PARITY**, awaiting Nam's affected-owner
decision. Event history reuses current `businessSelf` authority semantics, not
an additional ACTIVE-facility shipping-creation gate:

| Case | Proposed read disposition |
|---|---|
| Current admitted Personal owner | Existing current owner/admission checks |
| Business valid current Org/member + draft.read at immutable facility | Allow authorized immutable history even if that facility is now inactive; no new shipment/action authority |
| Null facility | Require current Org-wide draft.read; a facility grant cannot widen |
| Current scope no longer permits that Shipment/facility or foreign Org |404 RESOURCE_NOT_FOUND, no existence/count leak |
| Requesting account/session admission is invalid or ineligible | Preserve the actual owning CustomerAdmission denial; no status inferred from stored Shipment creator |
| Business Org/member/initial-Owner context cannot be admitted, including current inactive Org/member or ineligible initial Owner | Current `BusinessWorkspaces` raises BUSINESS_CONTEXT_UNAVAILABLE; `BusinessPreparationHttp` returns HTTP404 with that existing code. Proposed NER RESOURCE_NOT_FOUND normalization needs explicit review; do not silently replace with a blanket401/403 |
| Source cannot establish current authority/facility binding/history |503 SOURCE_UNAVAILABLE, not empty events or inferred access |

The suspended-context classification must be mapped to the actual owning adapter
under review, not inferred from a stored Shipment creator or a UI flag. A future
ACTIVE-only-history rule would be an explicit additional policy amendment, not
byte-for-byte existing S1 reuse. Existing S1 reads are unchanged by this proposal.

### 4.5 Actual adapter/source mapping — review evidence, not activation

Read on actual develop `4288abcadf60a6cb7ffdf78d97e4aef68e31e3bd` and candidate
`4480ec7b9d8530b63b687c56e80b04a2e67bf942`; the relevant production adapter files
are byte-identical between those revisions. These are existing S1 readers, not
an implemented NER issuer, event API or runtime approval.

| Boundary | Actual existing source / behavior | Remaining NER decision |
|---|---|---|
| Personal owning read | `orders/internal/infrastructure/JdbcPilotHandling.java`, `owned`/`self`: current `ShippingDrafts.Access`, joined owning datasource transaction, `shipments.find(accountId, shipmentId)` and canonical Parcel projection. `workflow/internal/web/StationIntakeHttp.java` exposes the current Personal handling read. | New issuer must bind the genuine current admission and canonical resource/set; the public Access interface alone is not issuance provenance. Explicit pre/post NER validation remains mandatory. |
| Business owning callback | `workflow/internal/web/BusinessPreparationHttp.java`, `executeWithContext`: discover referenced subjects, genuine CustomerAdmission callback, then `BusinessWorkspaces.inOrganization`; Access.requireCurrent delegates to both admission and current scope. | Keep the actual physical transaction/callback and owning denial mapping. No fake Access, escaped scope or new audience grant. |
| Immutable Org/facility read | `JdbcPilotHandling.businessSelf`: exact canonical Org equality plus `scope.permits("shipment.draft.read", immutableFacility)`; no `requireActiveFacility` call. `merchant/api/customer/BusinessWorkspaces.Scope` requires Org-wide authority for null facility. | Nam's functional CURRENT_READER_PARITY ACK6109687706 applies as intent; exact new endpoint/issuer/security activation is still pending. |
| Current Business-context eligibility | `merchant/internal/infrastructure/JdbcBusinessWorkspaces.java`: active Org/member/initial Owner and eligible initial-Owner account are required for `inOrganization`; unavailable context raises BUSINESS_CONTEXT_UNAVAILABLE. `BusinessPreparationHttp` maps that and RESOURCE_NOT_FOUND to404. | Distinguish this current requesting/context decision from immutable Shipment creator and from privileged physical-custody policy. No blanket401/403 claim. |
| Stable authority revision inputs | `BusinessWorkspaces.Context.authorityVersion` exposes the membership authority version. `ShippingDrafts.Access` and `BusinessPreparations.Access` do not themselves expose all account/grant/facility revision inputs listed in4.2. | Name approved owning revision sources/bridge and change semantics for each fingerprint input. Do not fabricate revision values, read private tables across modules or substitute RequestId. This remains D02/D03 review work. |
| Event sequence/cost bounds | SPM/TRH authentic sequence/causal-source implementations still do not exist under approved runtime contracts. | The10000-node/64-watermark limits remain candidates; exact source mapping, cost and failure tests require review. No benchmark or resource-limit approval is claimed from this adapter inspection. |

All paths above are relative to `app/backend/src/main/java/com/elogistic/backend/`.
No existing S1 source, HTTP error behavior, authority, DB role, migration or read
policy was changed by this clarification. Constructed-Access issuance denial,
actual context expiry/escape, revoked-grant fingerprint change and Business
unavailable-context404 are required new-boundary tests after effective approval.
Any normalization of existing BUSINESS_CONTEXT_UNAVAILABLE into the proposed
NER RESOURCE_NOT_FOUND envelope is a new adapter decision for explicit review,
not a claim that the current owning reader already returns that code.

## 5. Review decisions and tests

| ID | Required decision / owner | Status |
|---|---|---|
| NER-D01 | Nam: bounded current Personal/Business permission reuse | APPROVED_BOUNDED_REUSE_ONLY review6108611530; new issuer/history policy not approved |
| NER-D02 | Nam/Hoàng + independent security reviewer: private issuer registry/lifetime/current validation, NER-SEC-CURSOR-01 | PENDING_INDEPENDENT_SECURITY; no key/provider/source assignment |
| NER-D03 | Hoàng source/Nam consumer: reduced envelope, deterministic DAG pages/cursor bounds, NER-FAC-HISTORY-01 | FUNCTIONAL_PARITY_INTENT_ACK6109687706; actual adapter/error/revision mapping and final source/cost limits still require exact review |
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
