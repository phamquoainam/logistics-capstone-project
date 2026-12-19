# Canonical V3 remaining decisions and controlled amendments

Business authority: latest Owner account-first/promotion decision2026-10-27. D01/D02 direction no longer awaiting reapproval; accepted runtime contracts remain effective until bounded technical amendment. No production implementation approved in docs rebuild.

| ID / source alias | Current disposition | Exact missing decision / recommended resolution | Blocks / owner |
|---|---|---|---|
| D-V3-01 → IAM-CUSTOMER-01 | OWNER_APPROVED_WITH_REFINEMENTS; technical CANDIDATE_REVIEW_PENDING | Exact Spec003 policy/contract package defined; [Owner record](../../decisions/spec003-six-decisions.md), [candidate package](../../../specs/003-sender-merchant-onboarding/contracts/README.md), [DoR](../../../specs/003-sender-merchant-onboarding/readiness.md); no runtime acceptance |003/002 affected code; Identity+Security |
| D-V3-02 → IAM-CONTEXT-02 | OWNER_APPROVED_WITH_REFINEMENTS; technical CANDIDATE_REVIEW_PENDING | Exact Spec003 policy/contract package defined; [Owner record](../../decisions/spec003-six-decisions.md), [candidate package](../../../specs/003-sender-merchant-onboarding/contracts/README.md), [DoR](../../../specs/003-sender-merchant-onboarding/readiness.md); no runtime acceptance |003 staff/context; Identity+Merchant+Architecture |
| IAM-INVITE-03 | OWNER_APPROVED_WITH_REFINEMENTS; technical CANDIDATE_REVIEW_PENDING | Exact Spec003 policy/contract package defined; [Owner record](../../decisions/spec003-six-decisions.md), [candidate package](../../../specs/003-sender-merchant-onboarding/contracts/README.md), [DoR](../../../specs/003-sender-merchant-onboarding/readiness.md); no runtime acceptance |003 invitation; Identity+Merchant+Security |
| POLICY-003-01 | OWNER_APPROVED_WITH_REFINEMENTS; technical CANDIDATE_REVIEW_PENDING | Exact Spec003 policy/contract package defined; [Owner record](../../decisions/spec003-six-decisions.md), [candidate package](../../../specs/003-sender-merchant-onboarding/contracts/README.md), [DoR](../../../specs/003-sender-merchant-onboarding/readiness.md); no runtime acceptance |003 affected workflow; Owner+Business/Security |
| DATA-01 / D-V3-05 detail | OWNER_APPROVED_WITH_REFINEMENTS; technical CANDIDATE_REVIEW_PENDING | Exact Spec003 policy/contract package defined; [Owner record](../../decisions/spec003-six-decisions.md), [candidate package](../../../specs/003-sender-merchant-onboarding/contracts/README.md), [DoR](../../../specs/003-sender-merchant-onboarding/readiness.md); no runtime acceptance |First affected DDL/API; domain owners |
| D-V3-03 / DEC05/06 | BLOCKED at first use | Dataset/version/coverage/provenance/coordinate confidence and approved provider or explicit manual fallback; no guessed confirmed address |004 and consumers; Ops+Owner/Tech |
| PRIVACY-01 / D-V3-06 first-use | OWNER_APPROVED_WITH_REFINEMENTS; technical CANDIDATE_REVIEW_PENDING | Exact Spec003 policy/contract package defined; [Owner record](../../decisions/spec003-six-decisions.md), [candidate package](../../../specs/003-sender-merchant-onboarding/contracts/README.md), [DoR](../../../specs/003-sender-merchant-onboarding/readiness.md); no runtime acceptance |Public exposure/evidence/delivery; Security+Owner |
| D-V3-04 / DEC09/10/11/12/19 | OPEN downstream | Preserve canonical states and exact money; reviewed booking/cancel/refund/funding/COD cutoff/settlement simulation protocol |006/007/015/017–019 first use; Finance/Ops; not unrelated profile blocker |
| D-V3-07 | OPEN downstream | SoD limits/proposal/approval/payer/risk/exception reason/expiry |First applicable claims/privileged action; not blanket onboarding blocker |
| D-V3-06 Tracking / DEC-20 Shipment P0 | OWNER_APPROVED_BOUNDED_LOCAL_TEST, 2026-12-03 | `OWNER-CUS05F-LOCAL-20261203`: current authorized Personal/Business milestones and exact owned Parcel/site-code projection; anonymous coarse progress/timestamps only; in-app Personal owner/Business current initial Owner, no fallback or external channels. [Exact scope and remaining technical gaps](../../../specs/009-tracking-event-core-public-lookup/design.md#cus-05f-disclosurerecipient-decision--owner-approved-2026-12-03). No DB/IAM/runtime privilege/Production authority or blanket other privacy/KPI decision. | CUS-05.d/e/f; existing source/trust/lookup/persistence dependencies and full DoD still required |
| D-V3-06 Tracking lookup identifier | OWNER_APPROVED_BOUNDED_LOCAL_TEST, 2026-12-03 | `OWNER-CUS05F-REFERENCE-LOCAL-20261203`: independent immutable unique APT-64hex Shipment public reference; forward column/backfill/default using existing SELECT/INSERT only, no new runtime privilege/ACL/Production. [Exact adjustment](../../../specs/009-tracking-event-core-public-lookup/design.md#safe-public-lookup-reference-adjustment--owner-approved-2026-12-03). AP-SIM/internal UUID is not a public credential. | CUS-05.f; migration ordering (OPS07 V61/Nam V62), fresh/upgrade/security/runtime/CI/merge acceptance still required |
| DEC-20 Shipment notice persistence exception | OWNER_APPROVED_BOUNDED_LOCAL_TEST, 2026-12-04 | `OWNER-CUS05F-NOTICE-LOCAL-20261204`: one metadata-only `notification.shipment_notice`; existing runtime SELECT/INSERT plus UPDATE(state,attempts,next_attempt_at,failure_class,published_at,read_at), no DELETE/TRUNCATE/table-wide UPDATE/new role/member/SDEF/Production or other-table ACL. [Exact scope](../../../specs/028-notifications-analytics-sla/design.md#shipment-in-app-persistence). Explicit bounded exception to the earlier no-new-runtime-privilege condition; no wider source/Identity bridge. | Nam reserves V63 after actual open-PR migration inventory; genuine retained source/current recipient and complete runtime/CI/merge DoD still required |
| D-V3-08 | DOC_PROMOTION_AUTHORIZED | Canonical003–030/aliases now in index; no implementation acceptance. Full366 CORE effort/milestone estimate still needed before schedule commitment |No remaining namespace permission loop; Owner+Tech for estimates |
| DEC17 và DEC24 · RQ4 | OWNER_APPROVED_TEST, 2026-12-19 | [Giới hạn thí nghiệm](../../../specs/025-network-ops-routing-optimization/spec.md#dec-17--rq4-trên-test-cô-lập) và [cách đo](../../../specs/030-capstone-e2e-hardening-release/spec.md#dec-24--rq4-trên-test-cô-lập) | Chỉ RQ4 tổng hợp. Các mục khác giữ nguyên. |
| DEC07/08/13/14/15/16/17/18/20/21/22/23/24 | OPEN per source | Pricing units/formula/rounding; WMS/pickup/custody/POD/return/routing; KPI/notification/admin; bulk limits/partial outcome; native offline; release/load/RQ configuration reviewed in owning specs |Only affected first use; [historical register](../../decisions/open-questions.md) |

[Bounded CC-V3-IDENTITY-01 proposal](identity-customer-amendment.md) preserves session-owned TX, full-target/last-admin/RS256/CSRF/limiter/strict refresh. Source+schema/fixtures/PG/filter-chain/browser/revoke/migration regression evidence mandatory. No CC-V3-FOUNDATION production delta required by this rebuild, no weakening CI/security. Fixed structural defects are tracked in [review resolution](spec003-review-resolution.md); technical missing contracts do not become fabricated approvals.


## Owner bounded supplement — M3-OPS09A-LOCAL-20261204

ACCEPTED by authenticated Owner Nam04/12/2026: Destination Delivery Eligibility
Policy V1 for Personal/Business Drop-off non-COD, with exact-site finite
DELIVERY_ELIGIBILITY_READ and one Dispatch read-only
`destination_delivery_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)` EXECUTE on
confirmed LOCAL/TEST targets/current limits. No assignment/release/write/custody,
new Dispatch table/principal/member/direct private-table authority or Production.
[Canonical policy, typed Orders contract and limits](../../../specs/006-order-shipment-parcel-contract/design.md#destination-delivery-eligibility-policy-v1).
Missing/incomplete/stale Orders restriction facts remain UNKNOWN; no implicit
CLEAR from absent M5 features. The first read-policy approval excluded storage;
the subsequent authenticated Owner approval on exact2e8141f adds only one
append-only orders.delivery_restriction_revision table with existing-runtime
SELECT/INSERT, INVOKER immutable/exact-set guards and existing advisory locks.
No historical CLEAR backfill, old-table ACL, new SDEF/principal/member, M5 writer
or Production activation is included. See the accepted persistence subsection
in canonical Spec006. This bounded supplement does not accept unrelated
DEC09/10/14/17/18, full Spec006/014 or M3/M4 acceptance.
