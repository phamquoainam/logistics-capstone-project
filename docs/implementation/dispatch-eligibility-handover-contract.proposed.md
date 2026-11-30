# B2C-S4-DISPATCH-READY — DEH-V1 bounded proposal

2026-11-30 / T2. Producer Hoàng V1-B; consumer Triết V1-C.
**PROPOSED / CONTRACT_PENDING. No new runtime, permission, schema or physical evidence is approved by this document.**

Task: B-S4-01; consumer C-S2-01/02 and C-S3-01/02. Contract target 30/11;
actual Hub evidence target 04/12; S4 target 05/12. No deadline is moved.
Reviewed source baseline: `a9184adf1ecd367ebdf98687aa335ed1b2dde975`.
Implementation revision: **NOT_IMPLEMENTED**. Contract revision: **DEH-V1-PROPOSED-20261130**;
published document commit identifies its bytes, not an implementation revision.

## Existing source and missing boundary

- Dispatch `OperationalStationIntake`, `StationIntake`, `JdbcStationIntake` and
  `pilot_custody` implement Station acceptance, not Hub receipt or movement.
- Orders `PilotHandling.CarrierCargo` supplies canonical immutable Shipment/Parcel
  and owner/route/Booking facts at the booked Station through approved access.
  It is not permission to read a Parcel at any future Hub.
- `CarrierNetworkReads` supplies site/topology metadata, not physical eligibility.
- No approved `DispatchEligibility` port, current-holder movement version or
  Hub-to-Courier handover implementation was found at this baseline.
- S2 SEALED is preparation. It never establishes IN_TRANSIT, Hub received or
  READY_FOR_DISPATCH. Missing sources mean unavailable, never an empty eligible set.

## Proposed read contract for consumer review

Exact transport path, Java signature, permission code and wire DTO require review;
none is added to a runtime allowlist. A future port must expose only these bounded
operational facts, with IDs originating in the owning domain:

| Logical field | Required binding / proposed semantics |
|---|---|
| contractVersion | Exact approved version; consumer rejects unknown/incompatible version |
| shipmentId, ownerType | Canonical Shipment and PERSONAL/BUSINESS branch; no creator-account substitution |
| ownerReference | Personal account or Business Organization/facility verified server-side; expose only references explicitly needed/authorized by consumer, no contacts or fee payload |
| parcelIds, parcelSetDigest | Distinct exact requested/eligible set, each canonical Parcel belongs to the Shipment; no silent partial success |
| hubSiteId, siteVersion | Actual effective Hub site; reading topology alone cannot supply readiness |
| currentHolder, custodyVersionByParcel | Actual current custodian and concurrency version per Parcel; no invented shipment-wide version or reuse of intake version as movement version |
| hubReceivingReferenceByParcel | Genuine committed receiving source/receipt linking each Parcel to the Hub |
| serviceCode, routeReference/version | Immutable approved service/route facts plus effective downstream routing decision; preserve Booking snapshot |
| eligibility, denialReasons | Determined from current custody, route, hold/return/allocation and assignment restrictions; no client-supplied ready flag |
| observedAt, provenanceReferences | Server observation time and immutable source refs; observation time is not a version token or physical scan |

Proposed semantics: read-only evaluation makes no reservation, acceptance, grant
or custody change. Results are advisory until the handover command revalidates
all facts atomically. One ineligible/unavailable Parcel prevents success for the
requested exact set; any future partial-set mode requires separate approval.

## Authorization and denial proposal

- Genuine current authenticated Dispatcher/OPS context, effective site assignment,
  exact operation permission and consumer audience are rechecked for list/detail,
  paging, read-back and replay. Role label or STATION_INTAKE alone grants nothing.
- Triết consumer uses the approved public port, never private custody SQL.
  Workflow remains composition/transaction owner only under an approved writer.
- Foreign owner/site resources must not disclose existence, contacts, counts,
  receipts or detailed hold reasons. PII minimization applies to both owner types.
- Proposed error categories: invalid/duplicate set, invalid session, authority
  required, resource not found, not Hub received, wrong/current holder changed,
  held/returned/already allocated, route unavailable, stale custody/version,
  key conflict and source unavailable. Exact codes/HTTP mapping remain undecided.
- Dependency unavailable fails closed; it is not a business denial or READY.

## Physical release and Courier acceptance boundary proposal

1. Triết owns valid DeliveryRun/Courier assignment and Courier acceptance action.
2. Hoàng owns Hub release eligibility and Dispatch-owned physical custody facts.
3. A command binds assignment/Courier identity, Hub/site, exact Parcel set,
   expected per-Parcel custody versions, scan/proof refs and scoped idempotency key.
   Actor, current holder, owner and occurrence time derive from trusted context/source.
4. A single approved transaction owner must revalidate assignment/current grants,
   lock in approved order, verify exact scans and versions, and commit release,
   Courier acceptance, one custody transition per Parcel, audit and receipt together.
   If one transaction cannot cover both sides, a reviewed pending/cancel recovery
   protocol is required before implementation; a release-then-forget gap is forbidden.
5. Releasing goods does not produce POD/DELIVERED or Finance state. Source facts
   remain authoritative; consumers cannot manufacture acceptance from the read DTO.

Proposed replay: same actor/site/operation/key + same canonical set/version/input
returns the original committed receipt only after current authority is checked.
Changed key binding/input conflicts; different stale command cannot move custody.
Lost response uses scoped receipt recovery, no automatic second physical release.
Assignment revocation, changed holder, two competing couriers, partial scan and
late audit/receipt failure must resolve to one valid transition or full rollback.
Exact lock order, transaction owner and receipt lookup surface need approval.

## Proposed ownership/decision register — not assignments granted

| Decision | Affected owners | Proposal / required reply |
|---|---|---|
| DEH-D01 read fields/privacy/errors | Hoàng + Triết; Nam for any new Orders exposure | Triết confirms minimum fields and adapter requirements; Nam reviews only changed Orders boundary |
| DEH-D02 custody version/current holder | Hoàng + Triết | Approve version source and stale semantics after Spec013 movement model exists |
| DEH-D03 release/accept transaction | Hoàng + Triết + shared Workflow reviewer | Choose one transaction writer and independent reviewer; no double custody writer |
| DEH-D04 permissions/ACL/proof | Affected owners + independent technical/security reviewer | Exact bounded manifest before any L3 implementation |
| DEH-D05 test/source delivery | Hoàng + Triết | Approve contract version; later accessible implementation SHA and real consumer run/ACK |

Hoàng authors this proposal. Runtime CODE_WRITER and independent reviewer are
**UNASSIGNED/PENDING_AFFECTED_OWNER_AGREEMENT**. No broad Workflow/Identity lock
is claimed. Triết is the requested consumer reviewer; this is not recorded ACK.

## Consumer acceptance and delivery levels

| Proposed test | Required expected outcome |
|---|---|
| exact two-Parcel Personal/Business at valid Hub | Correct holder/site/route/version; no owner/contact leak |
| SEALED only / missing receive / missing source | No eligible dispatch or runnable physical task |
| wrong site/owner/audience, revoked actor/Courier | Denial without private data or custody effect |
| stale holder/version, held/returned/moved, foreign/duplicate Parcel | Exact-set rejection; no partial release |
| duplicate/lost response, concurrent Courier assignments | Same receipt or conflict, exactly one holder transition |
| partial scan, dependency/audit/receipt late failure | No orphan release; atomic rollback or approved recovery |
| Hub Web and Courier UI integration | Real HTTPS + PG18 + actual scans/read-back on matching revisions |

CONTRACT_READY requires approved version + Triết consumer ACK. INTEGRATION_READY
also requires delivered tested implementation SHA + consumer adapter test/ACK.
EVIDENCE_READY additionally requires actual Hub receive/release/Courier evidence
and consumer verification. All three are **NOT_ACHIEVED** at proposal creation.
Triết may prepare independent design/test expectations while approval is pending;
this document does not authorize wiring an unapproved shared contract.

Packet: B2C-S4-DISPATCH-READY / B-S4-01 / DEH-V1-PROPOSED-20261130.
Delivery receipt is recorded in the Hoàng T2 checkpoint; reader feedback/ACK remains
separate. Next independent task: B-S2-05/06 UI gap and acceptance matrix.
