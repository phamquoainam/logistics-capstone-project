# ArgoPost V1.6 — T3 Triet handoff decision requests

Execution date: **01/12/2026 / T3 / Asia/Ho_Chi_Minh**.  
Consumer: Triet, V1-C. Producer owners: Nam V1-A and Hoang V1-B.  
Status: **decision request / proposal only**. This document grants no contract,
runtime, permission, source lock, approval, ACK, or business-policy decision.

## A2C-S5-PICKUP-REQUEST — Nam → Triet, Hoang consulted

**Status: SENT / ACK_PENDING / BLOCKED_APPROVAL.** Nam published the request in
[PR #54 comment 7252651185](https://github.com/phamquoainam/logistics-capstone-project/pull/54#issuecomment-7252651185)
and reiterated it in
[comment 7259101903](https://github.com/phamquoainam/logistics-capstone-project/pull/54#issuecomment-7259101903).
No approved contract version or consumer decision is evidenced by those notices.
The existing
[Nam T1 handoff packet](ArgoPost_V1_T1_Nam_P0_Handoffs_2026-11-29.md)
references proposal baseline `bb007e76cd3e846f17da937aacf6fef03097ac0f`;
that historical SHA is not the current consumer baseline (`4fb09f6`).

| Decision still required | Questions for the responsible owners | Gate / receiver |
|---|---|---|
| Owner and canonical resource | Confirm PERSONAL account vs BUSINESS Organization/facility scope, canonical Shipment/Parcel binding, request owner, and how current grants are revalidated. Do not substitute creator-account ownership for Organization ownership. | Nam; Triet consumer requirements |
| Service, coverage, address and contact | Which approved service/routes support pickup? What address validation/change cutoff applies? Which contact fields can the assigned Courier read, and when are they masked? | Nam policy; Triet minimum-read proposal |
| Pickup window | Define accepted window/timezone, expiry, cutoff, late/expired behavior, and whether a reschedule changes the request version. | Nam; consumer freshness requirements from Triet |
| Fees and quote snapshot | Confirm whether an existing approved quote/version covers pickup or whether a pricing decision is required. No pickup fee or default is inferred. | Nam; do not create a payment/COD fact |
| Lifecycle and cancellation | Decide request vs assignment vs collection vs Station acceptance states; cancellation/reschedule rules; assignment/cancel race and recovery. No state transition is approved by this request. | Nam + Triet; Hoang for Station receipt boundary |
| Version, idempotency and errors | Define version source, scoped key binding, same-request replay/read-back, changed-payload conflict, stale/revoked behavior, and non-disclosing error categories. | Affected owners and independent technical review where required |
| Dispatcher/Courier consumer | Specify the minimal read/list/detail/assignment inputs, freshness checks, privacy-safe contact access and cancellation observation. Customer input must not select or override a Courier. | Triet consumer response; no consumer ACK recorded |
| Station Receiving convergence | Confirm exact Parcel set, current holder/site/version, receipt and Station acceptance boundary for Courier→Station handover. Request creation or Courier collection must not manufacture Station receipt. | Hoang + Triet; physical evidence remains separate |

Requested response format:

```text
DECISION_ID | TASK_ID | APPROVED / PROPOSED / BLOCKED
OWNER_DECISION | CONTRACT_VERSION | SOURCE_SHA
CODE_WRITER | INDEPENDENT_REVIEWER | SECURITY/ACL IMPACT
CONSUMER_FIELDS | TEST_GATES | OPEN QUESTIONS
```

Until approved: keep `CONTRACT_PENDING`; do not implement Pickup runtime or
represent this publication as a new ACK.

## B2C-S4-DISPATCH-READY — Hoang → Triet

**Status: proposal delivered / CONTRACT_PENDING / consumer ACK not observed.**
Hoang published the proposal and review request in
[PR #59 comment 7269293550](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7269293550).
The proposal is
[DEH-V1-PROPOSED-20261130](../dispatch-eligibility-handover-contract.proposed.md),
reviewed against source baseline
`a9184adf1ecd367ebdf98687aa335ed1b2dde975`; it explicitly says
`NOT_IMPLEMENTED`. The current baseline is `4fb09f6`. No accepted contract
version or actual Hub→Courier custody event is established by the proposal.

| Review question (no ACK) | Required evidence or decision |
|---|---|
| Exact eligible Parcel set | Define canonical exact set/digest and all-or-nothing vs any separately approved partial mode. A SEALED Manifest alone is not eligibility. |
| Hub/site and physical receipt | Bind each Parcel to actual destination Hub/site and committed receiving reference; topology or a Manifest is not physical receipt. |
| Current holder/version | Identify authoritative current holder and a concurrency version **per Parcel**, with stale/moved/held/returned behavior. Do not reuse Station intake version as a custody-movement version. |
| Route and operational status | Define immutable service/route provenance and allowed current status; identify how unavailable source differs from an empty eligible result. |
| Denial and races | Specify wrong-site/owner, missing receive, stale version, concurrent assignment, duplicate/foreign Parcel and changed-holder outcomes, without leaking private data or partially assigning an invalid set. |
| Reader vs physical handover | Keep a read-only eligibility evaluation distinct from Hub release and Courier acceptance. Specify one custody/transaction writer, assignment binding, scan/receipt provenance, replay and late-failure rollback/recovery. |
| Contract/source delivery | Name approved contract version, CODE_WRITER and independent reviewer; later provide accessible implementation SHA, producer tests and consumer test/ACK. |

**Consumer disposition:** review questions recorded; no approval or ACK given.
`CONTRACT_READY` is not achieved. `INTEGRATION_READY` requires tested accessible
source and consumer test/ACK. `EVIDENCE_READY` additionally requires genuine
Hub receipt/release and Courier acceptance evidence.

### T1/T2 carry-over — C-S4-01 / C-S4-02 DeliveryRun consumer boundary

The T1/T2 playbook also requires a DeliveryRun preview/assignment consumer
request to Hoang. This is a **partial, proposal-only** review captured on T3;
the DEH proposal review is not an approved DeliveryRun contract or ACK. The
logical questions below are for review, not an exact DTO, API, permission, or
state machine:

| Consumer concern | Decision/evidence needed |
|---|---|
| Candidate preview | Define how a read-only candidate identifies an exact canonical Parcel set and digest, requested site/route/service context, per-Parcel eligibility, denial category, source provenance and freshness. A candidate read must not reserve cargo or mutate custody. |
| Assignment intent | Define the binding among DeliveryRun, exact Parcel set, authorized dispatcher/site and dedicated Courier assignment; specify the expected source/custody version and how server-side authority is revalidated. |
| Physical readiness | Define how assignment checks Hoang's current Hub/site/holder/receipt facts. Assignment or `Manifest SEALED` must not create Hub release, Courier acceptance, `OUT_FOR_DELIVERY`, or movement. |
| Stale, denial and replay | Decide wrong-site/actor, revoked Courier, held/moved/returned Parcel, stale version, duplicate assignment, same-key replay and changed-input conflict behavior without private-data disclosure or partial mutation. |
| Writer and transaction | Name one writer for DeliveryRun/assignment and the affected custody writer/reviewer; specify atomicity or an approved recovery protocol before any runtime work. |

T1 requested the fields/consumer boundary; T2 required Spec014 authority review
and fail-closed behavior before runtime. Those tasks were **not completed on
their original dates**. This T3 note records the remaining questions and keeps
runtime `BLOCKED`; it does not backdate completion or move the 05/12 S4 target.

## C-S4-06 / C-S6-01 — PROPOSAL, not policy

This design/test matrix is the bounded independent fallback while A2C and B2C
remain pending. It records questions and negative coverage only; it does not
select proof methods, reason codes, retention, retries, or lifecycle policy.
No tests or runtime changes were made.

| Area | Decision still open | Proposed test/deny cases (NOT_RUN) | No-fake-evidence rule |
|---|---|---|---|
| POD provenance and linkage (C-S4-06) | Approved proof method, actor/recipient consent, attempt/assignment/Parcel linkage, trusted timestamp/site source and proof retrieval boundary. | Missing/foreign attempt; wrong Courier or Parcel; no valid Hub release; invalid/revoked actor; duplicate submission; mismatched attempt/version; ensure no private proof or receipt is disclosed. | Do not create Attempt, POD, proof file, or Delivered fact. Photo/OTP/signature is not selected by this proposal. |
| POD privacy and storage (C-S4-06) | Allowed PII, contact visibility, storage/access controls, retention/deletion, and any location/recipient proof policy. | Unauthorized proof read/download, wrong owner/site, expired/revoked scope, overbroad contact/proof response, audit/receipt failure and rollback. | Do not upload arbitrary files, log proof/PII, or infer retention/consent policy. |
| Failure reason (C-S6-01) | Approved reason vocabulary, evidence requirement, actor/time/site provenance, and which states may be reported as failed. | Wrong Courier/assignment/site; missing required evidence; invalid state; stale version; duplicate same-key replay vs changed payload; concurrent failure/assignment; late audit failure. | Do not invent reason codes or mark a task failed because it is overdue. |
| Retry and return boundary (C-S6-01) | Retry eligibility, maximum attempts/window, reassignment, cancellation and when a return is permitted; exact reverse-custody writer/receipt. | Repeated offline replay, two-device race, revoked session, stale assignment, retry-vs-return race, partial scan, and rollback after failed receipt. | No automatic retry/Returned transition, no duplicate mutation, no reverse custody without actual handover and receipt. |

Candidate reply must identify the business-policy owner, contract version, source
revision, test fixture/evidence and required independent reviewer. Until then,
all rows remain proposal-only and `NOT_RUN`.
