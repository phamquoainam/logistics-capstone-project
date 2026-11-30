# S1 scoped G7 exception — bounded governance proposal

- **Decision ID:** S1-SCOPED-G7-20261130
- **Status:** PROPOSED / NOT_EFFECTIVE
- **Author:** Nam V1-A, 30/11/2026
- **Scope:** S1 SOURCE/TEST Personal + Business Drop-off only.

## Already valid technical decision

Latest Owner coordination limits current S1 execution/technical acceptance to
Nam V1-A and Hoàng V1-B. No additional S1 work or signoff is assigned to Triết
in this phase. Nam/Hoàng technical acceptance is **PASS** for Personal/Business
Booking → two-Parcel Station scan/atomic acceptance → AT_STATION, preserving
immutable Booking/UNPAID, actor/owner/site scope and transaction invariants.

Integrated source: `8db9c621aa5ad0cb4c5cadf796017a811804dd8d`, runtime/dependencies
unchanged from tested a9184ad and tree-identical to reviewed PR59 HEAD7c6f74e.
Existing G0–G6, two-way ACKs, signatures, CI and evidence limitations remain.
This technical decision does not need a third owner to redo L1 handoff checks.

## Current formal authority and the exact conflict

All three canonical Member Assignments explicitly state G7 **Three Co-Owner
sign-off**, signed role-specific Slice reports and three-owner GO/NO-GO:

- [Member01 G7](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md#L190).
- [Member02 G7](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md#L190).
- [Member03 G7](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md#L190).

The L1 rule allows provider/consumer-only compatible handoff confirmation; it
closes G5 and does not expressly waive G7. Current Owner coordination establishes
technical work scope, not an already effective amendment of that shared G7 rule.
The historical 27/11 SOURCE/TEST acceptance and PROPOSED Solo mode are not such an
amendment. Therefore current formal state is **S1_PARTIAL_G7**, despite technical
PASS. No active assignment, protected setting or approval history is rewritten.

## Exact proposed exception text — not active policy

> For S1 only, scoped SOURCE/TEST Personal/Business Drop-off technical full-stack
> acceptance may satisfy G7 using explicit Nam V1-A and Hoàng V1-B signatures on
> the same integrated revision or proved runtime-identical documentation-only
> descendant, provided G0–G6, required exact-revision CI, independent review and
> all existing technical/security/transaction gates pass. No S1 technical task or
> signature from V1-C is required for this bounded exception. The accepted record
> must identify this exception, exact scope, source/evidence, limitations and both
> actual signatures. S2–S8 and team/release/UAT/Production signoff rules remain
> unchanged.

Proposed canonical delta, after lawful approval: add this S1-only footnote and
accepted decision reference to each Member Assignment's G7 row. Keep the default
three-owner rule intact for every other case. No general two-owner or Solo mode.

## Authority, approval and activation

This changes a G7 condition maintained jointly by three equal Co-Owners,
including the third owner's existing governance participation right. It is a
**shared team-governance amendment**, not an L0 Customer implementation decision
or a new L1 ACK. Required approval is the legitimate joint decision of the
affected governance owners, or a verifiable existing delegation granting exactly
this amendment authority. No such delegation/accepted exception was found.
Two technical signatures are not silently converted into governance votes.

| Required record | Actual status |
|---|---|
| Latest Owner technical-scope direction | RECORDED; Nam + Hoàng only; no Triết S1 assignment |
| Nam/Hoàng technical signatures on integrated8db9c62 | VERIFIED; evidence preserved |
| Exact amendment approval by authorized governance owners/delegate | NOT_RECORDED |
| Named independent document reviewer and canonical consistency review | TO_BE_RECORDED for the amendment; not inferred from PR59 review |
| Accepted canonical publication / effective decision | NOT_EFFECTIVE |

No request for Triết to execute, retest or sign S1 is issued by this proposal.
If the required governance-level decision cannot be completed in this phase,
leave the proposal inactive and formal S1_PARTIAL_G7; continue permitted S2/S3
work once its own independent G0 contracts/authority/source gates are satisfied.

Activation requires actual approval refs, approver identities/role, exact delta,
scope/effective revision, independent review and normal protected publication.
A branch-only proposal or documentation review is insufficient. Only after
activation and all remaining mandatory checks PASS may S1_FULL_STACK_ACCEPTED be
recorded under this explicit SOURCE/TEST exception. No activation is performed now.

## Controls, exclusions and expiry

No change to IAM/ACL, guards, DB/migrations, APIs, payment/UNPAID policy, required
CI, independent technical/security review, branch protections or consumer ACK.
No Pickup/Courier/POD/Hub/Transfer/Finance/whole-platform acceptance is inferred.
The exception would be valid only for the named S1 scope and pinned evidence;
any runtime/contract/dependency/security delta requires reassessment and invalidates
automatic reuse. It ends at a scope expansion or superseding accepted policy;
authorized governance owners may revoke it by a recorded decision. No retroactive
signature or changed historical failure/approval record is permitted.

## S2/S3 dependency disposition

S1 technical G0–G6 and approved Orders facts are available inputs independently
of this formal G7 proposal. SPM-V1/Spec012 and Spec013 still require their own
approved bounded policy/API/DB/ACL/reader contracts and writer/reviewer assignment.
This exception neither grants those approvals nor blocks an otherwise authorized
S2/S3 implementation. Missing contracts, rather than a missing S1 release-level
signature, remain the actual current runtime blockers.
