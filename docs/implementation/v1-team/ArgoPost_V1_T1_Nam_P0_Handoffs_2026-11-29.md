# ArgoPost V1.6 — Nam T1 P0 handoffs — 29/11/2026

> Delivery follow-up: Owner confirmed Hoàng = `HiHonnn`. Both Hoàng and Triết
> (`trietnguyenminh1502-nmt`) were directly mentioned in
> [comment7259101903](https://github.com/phamquoainam/logistics-capstone-project/pull/54#issuecomment-7259101903).
> Current state SENT/ACK_PENDING; Pickup still BLOCKED_APPROVAL. The packet
> and earlier PREPARED/NOT_SENT observations below are preserved as history.
> [Latest checkpoint](ArgoPost_V1_T1_Nam_Approved_Execution_Checkpoint_2026-11-29.md)
> also records current CI_PASS and the shared-fixture change request; no ACK inferred.

ROLE_ID: V1-A — Nam, Customer & Commercial. Authority: Owner's reviewed T1
Phase 2 instruction in this session. Documentation and reuse only; no new
API/schema/permission/Pickup/Finance authority. Runtime source baseline:
`develop@bb007e76cd3e846f17da937aacf6fef03097ac0f` (remote verified 29/11).

## A2B-S1-BOOKED-CARGO — chuyển cho Hoàng (V1-B)

```text
TASK_IDS: A-S1-04 / A-S2-01
PROVIDER / CONSUMER: Nam V1-A / Hoàng V1-B
STATUS: PACKET_PREPARED; SENT=NO; ACKED=NO
LEVEL: producer contract/source/evidence supplied for consumer verification;
       CONTRACT_READY / INTEGRATION_READY / EVIDENCE_READY not jointly ACKed
SOURCE_BRANCH / SHA: develop / bb007e76cd3e846f17da937aacf6fef03097ac0f
SOURCE_DELIVERY: already published via PR52 merge 8189d8e and current develop;
                 no runtime repush required; consumer checkout NOT_VERIFIED
CONTRACT_VERSION: BIA-V1; application/vnd.argopost.station-cargo.v2+json
CODE_WRITER: no Orders/Dispatch/runtime changes in this packet;
             existing temporary Nam baseline lock has no recorded handback;
             confirm affected paths/writer/reviewer before any shared patch
RECEIVER_ACK: WAITING_FOR_HOANG; do not infer ACK from producer publication
NEXT_INDEPENDENT_TASK: B-S2-01 proposal/source audit within Hoàng's authority
```

### Approved source and exact semantics

- [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java)
  provides `CarrierCargo`, `carrierLookup(CarrierAccess, barcode)` and
  `carrierAtStation(CarrierAccess, shipmentId)`: Shipment ID/code, exact canonical Parcel list, quote/route/input,
  owner binding, total and immutable Booking `createdAt`. PERSONAL uses account
  ownership; BUSINESS uses Organization/facility ownership, not creator account.
- [JdbcPilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcPilotHandling.java)
  reads Orders-owned persisted Booking time/Parcel set and rechecks live access.
  Lookup is scoped to the booked drop-off site; unauthorized/mismatched site
  resources are not disclosed. Business intake policy remains required.
- [OperationalStationHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/OperationalStationHttp.java)
  composes approved public ports. Existing reads are
  `GET /api/v1/ops/sites/{siteId}/parcels/{barcode}` and
  `GET /api/v1/ops/sites/{siteId}/shipments/{id}` with the exact V2 Accept header.
  `CarrierAccess` is server-created scoped authority, not a client grant.
- Source facts contain customer data: preserve current actor/site/owner scope;
  do not copy private Orders SQL into Network code or publish payloads/PII.
  Booking does not mean Carrier Accepted; UNPAID does not mean collected/revenue.

### Authority and evidence supplied, with limits

- [S1 execution authority and final acceptance](../v1-dual-audience-source-test-execution.md)
  supersede historical PROPOSED headings in the preserved BIA delta artifacts.
  BIA-V1, BIA-TIMESTAMP-01, BIA-OWNER-01 and exact BIA-DB-GUARD-01 are
  isolated SOURCE/TEST scope, not downstream permissions or deployment authority.
- Business HTTPS/PG18 final run `2e00170d4f234bbfb9897d3dd72262c8`: 1/1 PASS,
  real approval/setup/Booking/2-Parcel Station acceptance/AT_STATION; immutable
  snapshot and UNPAID. Personal run `4221778d40bc40d29782196b94f8ae62` passed its
  Personal case; its historical Business fixture failure remains recorded.
- Security/transaction run `1bdee7cb12a24555809a0b0d23f48d3a`: Business pipeline
  PASS including scope/chronology/finance denial, replay/race, eleven invalid
  DML groups and five late rollback points. These are historical test results.
- Current source V48 SHA256:
  `be5fc80332e19aa89302e2548e8c7fc4402192da18f7f84e60889d81aea15321`;
  V49: `92976319fb025afb313d97373f83956488ea1c1957ca4f0c059dee27247a0316`.
  Phase 1 verified all 48 migration files against baseline hashes. Do not edit
  historical migrations or infer the consumer DB catalog from these file hashes.
- [Current Backend CI 46226688065](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46226688065)
  on exact `bb007e7`: Architecture/H2 PASS; PG18 1346 PASS, one FAIL, five
  allowed skips. Failure: `biaRealHttpsCustomerApplicationToBusinessStation`,
  `BIA_STAGE_ASSIGNMENT`, browser `CORE:74 ACTION_TIMEOUT`. Root cause unproven;
  `CI_REGRESSION_OPEN`. Historical S1 acceptance is retained separately.
- [Current Portable Compose CI 46226688149](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46226688149)
  PASS. Hoàng/Triết machine parity and current consumer test are NOT_VERIFIED.
- Fresh T1 local run `4f35b1ef72944a0fb9f3bb98899d9a9e` on docs commit6aa4057:
  Business BIA, Personal S1 and Admin Core 3/3 PASS, Maven0, unchanged source.
  The [matrix/investigation](ArgoPost_V1_T1_Nam_Evidence_Matrix_2026-11-29.md)
  binds exact source trees and command. CI failure remains unproven/open;
  local producer PASS does not supply consumer ACK or new downstream authority.

### Consumer action / response requested

1. Record checkout SHA and verify approved V2/public reader signature; use the
   [portable runbook](../../runbooks/portable-compose.md) for an owned test target.
2. Query actual booked two-Parcel PERSONAL and BUSINESS shipments through the
   approved adapter. Verify exact Parcel set, owner/Org/facility/site, route,
   quote and Booking time; deny wrong site/owner/unbooked/revoked access.
3. Reuse historical evidence only with matching source/dependencies. Report the
   open Business browser regression independently; do not fake acceptance events.
4. Return `ACK_ACCEPTED` or `REQUEST_CHANGES`, level, consumer SHA, real test/run
   IDs and any missing fields. Provide `B2A-S1-ACCEPTED-EVENT` refs/read path for
   Nam's tracking verification and explicitly disposition shared path locks.

## A2C-S5-PICKUP-REQUEST — chuyển cho Triết (V1-C), Hoàng FYI

```text
TYPE: DEPENDENCY_NOTICE + BOUNDED_PROPOSAL_FOR_REVIEW
TASK_IDS: A-S5-01 / A-S5-02 / A-S5-03
FROM / TO / CC: Nam V1-A / Triết V1-C / Hoàng V1-B
NEEDED_LEVEL: approved CONTRACT; INTEGRATION and physical EVIDENCE later
NOTICE_STATUS: NOTICE_PREPARED_NOT_DELIVERED
DELIVERY_PROOF / RECEIVER_ACK: NOT_DELIVERED / WAITING
SOURCE_SHA: bb007e76cd3e846f17da937aacf6fef03097ac0f
APPROVAL_STATUS: no exact approved Pickup request contract found;
                 BLOCKED_APPROVAL, not CONTRACT_READY
TARGET: CONTRACT by 30/11 T2; source/integration target 02/12 T4;
        Personal+Business pickup E2E target 06/12 T8, conditional on gates
BLOCKS: Triết pickup request consumer; later Courier -> Station convergence
NEXT_INDEPENDENT_TASK: Nam A-S7-01 reuse/gap audit;
                       Triết C-S4-01 contract audit within existing authority
```

### Bounded questions requiring domain agreement and technical review

These are proposed business semantics and review questions, **not an executable
DTO, API path, state enumeration, permission allowlist or schema**.

| Review topic | Proposed boundary / exact decision needed |
|---|---|
| Owner and resource | Reuse canonical Shipment/Parcel. PERSONAL owner is account; BUSINESS is current Organization/facility scope. Confirm request owner/data domain and Dispatch consumer port; member assignment does not redefine domain ownership. |
| Eligibility | Require approved service/coverage and sender authorization. Review pickup address/contact, address change cutoff and desired window policy; do not infer all routes support Pickup. |
| Price | Reuse immutable approved quote/version. No pickup fee/window/version default is approved by this notice; decide whether a bounded pricing amendment is required. |
| Lifecycle | Distinguish customer request from assignment, collection and Station acceptance. Agree admissible cancellation/reschedule, assignment/cancel race, stale version and failure recovery. Exact states remain undecided. |
| Security and replay | Revalidate current owner/Org/facility grants; deny revoked/cross-owner reads and changes. Agree key binding, duplicate/conflicting retries, receipt/read-back and privacy/error behavior. No new permission is granted. |
| Courier consumer | Triết to specify minimal read/claim/assignment needs, request revision freshness, contact minimization, cancellation observation and consumer tests; Nam does not write Courier assignment/scan/POD. |
| Station convergence | Hoàng to confirm Courier-to-Station handover contract, exact Parcel set, current holder/receipt/version and acceptance boundary. Request creation never creates custody or an accepted event. |
| UI and acceptance | Personal/Business form/read/cancel feedback must reach real HTTPS/PG18. Review loading/denial/conflict/retry and negative coverage/owner/replay/cancel-vs-assignment/rollback cases before implementation. |

Requested reply: affected Co-Owners record agreed scope, sole writer per shared
path, independent reviewer, exact approved contract/version and test gates.
Security/ACL/payment/proof changes retain their separate required review.
No runtime Pickup/schema/shared DTO is changed while this packet is pending.

## Delivery boundary

Repository publication makes these packets available; it does not prove either
recipient has read them. Nam must forward the relevant section/link through the
team's real channel, then record delivery and each level's actual ACK. No direct
message was sent by Codex and no teammate ACK is recorded here.

## 30/11 — S1–S3 current-source handoff update

This annex adds new integrated evidence to the previously delivered packet;
earlier preparation/delivery snapshots above remain historical. See the
[current execution report](ArgoPost_V1_S1_S3_Nam_Execution_2026-11-30.md) and
[sanitized evidence manifest](ArgoPost_V1_S1_S3_Nam_Evidence_2026-11-30.json).

```text
HANDOFF_ID: A2B-S1-BOOKED-CARGO
FROM / TO: Nam V1-A / Hoang V1-B (@HiHonnn)
TASK_IDS: A-S1-04 / A-S1-06 / A-S2-01
SOURCE_SHA: a9184adf1ecd367ebdf98687aa335ed1b2dde975
CONTRACT: BIA-V1 / application/vnd.argopost.station-cargo.v2+json
PUBLIC_PORT: PilotHandling.CarrierCargo / carrierLookup / carrierAtStation
LEVEL: SOURCE_TEST_VERIFIED; consumer integration NOT_ACKNOWLEDGED
BACKEND_RUN: 46299695695; PG18 1444 PASS / 0 FAIL / 0 ERROR / 5 allowed skips
COMPOSE_RUN: 46299695655 PASS
OTHER_REQUIRED_CHECKS: Architecture + H2 PASS on same exact source
BOOKING_IDS: not exported by sanitized artifact; none invented
RECEIVER_ACK: ACK_PENDING
B2A_S1_ACCEPTED_EVENT: NOT_RECEIVED
DELIVERY: DIRECT_MENTION_SENT; PR54 comment 7269326458
PUBLISHED_PACKET: 5cefd1697e7f9ddd9aa180acb801b133a4ac70e6
```

Unchanged approved signatures:
`CarrierCargo carrierLookup(CarrierAccess actor, String barcode)` and
`CarrierCargo carrierAtStation(CarrierAccess actor, UUID shipment)`.
Existing HTTP reads are `/api/v1/ops/sites/{siteId}/parcels/{barcode}` and
`/api/v1/ops/sites/{siteId}/shipments/{id}` with the V2 Accept header.
Server-created `CarrierAccess` rechecks current actor/site authority. Cargo binds
Shipment ID/code, exact Parcel set, PERSONAL account or BUSINESS Org/facility,
immutable Booking time, route/input/quote/total and handling. UNPAID remains a
separate Finance obligation; it is not a new Cargo field or collected revenue.

**Hoàng's concrete S1 response needed:** verify the two-Parcel Personal and
Business public-reader/Station paths on the same integrated revision; return
`ACK_ACCEPTED` or `REQUEST_CHANGES` with consumer SHA, contract version and real
HTTPS/PG18 run IDs. Supply `B2A-S1-ACCEPTED-EVENT`: authorized Station actor/site,
exact Parcel set, genuine receipt/custody/audit/event refs and read-back path.
Use the approved safe channel for any private identifiers. Confirm current path
locks before any shared edit. Producer CI does not stand in for this response.

**Additional S2/S3 input request — `B2A-S2/S3-EVENTS`:** Hoàng to provide exact
approved Spec012/013 scope/decision refs, public event-reader version/signature,
owner/Org/site authorization, event ID/Parcel/Shipment binding, lifecycle/version,
ordering/replay/error semantics and real source/test runs. These are requested
contract topics, not newly approved fields or an executable DTO. Existing SPM-V1
is still PROPOSED/BLOCKED_CONTRACT; no accepted Manifest/Transfer reader was found
on current develop. Nam will wire Customer tracking only after this authority
exists and verify immutable booked price/route across actual movement. Site/link
configuration and Merchant handover PDFs cannot substitute for physical events
or a Carrier Manifest. No Hoàng/Triết ACK or signoff is fabricated.

Delivery receipt:
[PR54 comment 7269326458](https://github.com/phamquoainam/logistics-capstone-project/pull/54#issuecomment-7269326458)
directly mentions `@HiHonnn` and links the published packet plus current CI.
`SENT` is confirmed; recipient read/consumer test/ACK and B2A handback are not.

## Latest S1 closure — genuine receiver ACK and scoped signoff

Earlier pending snapshots above are historical. Hoàng's
[actual A2B ACK7269273762](https://github.com/phamquoainam/logistics-capstone-project/pull/54#issuecomment-7269273762)
is **ACK_ACCEPTED_VERIFIED**. Nam has now issued and read back
[B2A receiver ACK7270619763](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7270619763)
as `phamquoainam`: **ACK_ACCEPTED / SOURCE_TEST_EVIDENCE_ACCEPTED**.
Approved BIA-V1/V2 contract; producer/consumer runtime both
`a9184adf1ecd367ebdf98687aa335ed1b2dde975`; Hoàng packet at PR59
`7c6f74eab6f2e644b91440d2aebd7aa56f3086d2`.

**S1_G5_HANDOFF_PASS** is now closed for those compatible S1 handoffs.
[Actual independent review6107768664](https://github.com/phamquoainam/logistics-capstone-project/pull/59#pullrequestreview-6107768664)
records **S1_G6_JOINT_E2E_PASS** scoped SOURCE/TEST Personal/Business Drop-off
and **Nam SIGNED_V1_A_SOURCE_TEST**, with exact evidence, unchanged-source reuse,
CRLF canonicalization and all private/cross-scenario limits.
No new source/test/API/DB/permission or physical event was introduced.

Hoàng has been requested to provide V1-B S1 signoff, not repeat A2B ACK. Triết
has been requested to record the applicable G7 decision under Member01 G7.
Those signatures remain unrecorded at this observation. PR59 exact7c6f74e
Architecture/H2/Compose PASS; PG18 run46357116815 attempt2 remains IN_PROGRESS,
PR OPEN/BLOCKED and not merged. G7/CI/integration remain mandatory, so
**S1_FINAL_DECISION = PARTIAL**, not S1_FULL_STACK_ACCEPTED.

## Latest PR59/G7 receipt — integration confirmed, Triết decision missing

The preceding CI_PENDING/NOT_MERGED/missing-Hoàng snapshot is historical.
Exact PR59 HEAD7c6f74e has all four checks SUCCESS, including Backend46357116815
attempt2 PG18 job141665575369. Hoàng normally merged the docs PR at
`8db9c621aa5ad0cb4c5cadf796017a811804dd8d`; API receipt, ancestry, full tree
equality to reviewed7c6f74e and runtime/dependency equality to a9184ad verified.
Nam's root develop fast-forwarded cleanly to actual origin/develop8db9c62.

Hoàng actual [V1-B signature7270967903](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7270967903)
and [integrated confirmation7270990477](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7270990477)
are VERIFIED. Nam confirms his own S1 SOURCE/TEST signature on integrated8db9c62
in [the single final G7 request/updated receipt7270984737](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7270984737).
No repeat Hoàng ACK/signature request remains outstanding. Triết is REQUIRED
by all three Member Assignments' G7 line190, not N/A under the L1/G5 exception.
His legitimate decision remains NOT_RECORDED. No formal review or signature is
inferred from an issue comment; Nam's formal APPROVED review remains6107768664.

G0–G6 PASS scoped; G7 PARTIAL_MISSING_TRIET; final S1 remains PARTIAL, not full
acceptance. Automatic postmerge Backend46368591165/Compose46368591243 on8db9c62
were IN_PROGRESS at the single observation; premerge PASS is retained separately.
No source/contract/dependency delta, new PR, test rerun or CI polling by Nam.

## Current coordination — S1 technical PASS; no Triết S1 assignment

Latest Owner direction accepts S1 technical execution/verification by Nam V1-A
and Hoàng V1-B only: approved SOURCE/TEST Personal/Business Booking → Station
Acceptance → AT_STATION. G0–G6 and both real signatures/ACKs remain PASS on
integrated8db9c62; no repeat audit/test. Prior requests for Triết to perform/sign
S1 are no longer active work assignments in this phase; their history is retained.

Formal G7 remains **S1_PARTIAL_G7** until a lawful
[S1-only scoped amendment](../../decisions/PROPOSED_S1_SCOPED_ACCEPTANCE_2026-11-30.md)
becomes effective. Proposal is NOT_EFFECTIVE, not a policy bypass or third-owner
signature by proxy. No new S1 task/request is sent to Triết.

Nam confirms **A-S2-01_INPUT_READY** for the existing approved V2 Orders public
reader under its original actor/site/purpose scope. Exact canonical booked Parcel
set and immutable owner/route/quote/time remain available; do not expose complete
Cargo/private contact/Finance payloads in Inventory DTOs or expand permissions.
S1 formal release G7 is not a dependency hold for approved S2/S3 implementation.

**A-NET-EVENT-READ-01:** proposed SPM port is OPS-only and does not provide the
approved owner/Org/facility-scoped event reader needed by Nam's Customer Tracking.
Hoàng supplies the exact approved event contract/source/version/provenance and
authority semantics, Nam reviews/consumes it. Spec012/SPM and Spec013 approvals,
actual Inventory/Manifest/Transfer source and writer/reviewer remain their own
G0 blockers. This confirms existing A-owned facts, not a new API/DB/ACL approval.
