# Portable baseline handoff — Nam / Hoàng / Triết

Packet status: prepared; not sent and not independently ACKed. Use the exact
merged SHA from the release report/PR, not a dirty local develop checkout.

1. Clone or fetch that SHA in a clean worktree; follow
   [Compose runbook](../runbooks/portable-compose.md).
2. Run `docker compose up --build -d`; trust only this installation's public CA.
   Open https://localhost:5443 and synthetic inbox http://localhost:8025.
3. Record host/OS, Git SHA, five service health results,48 migrations and startup/
   restart verification. Use `scripts/dev/verify-compose.py` if Python available.
4. Explicitly create synthetic Customer via register → actual local OTP → login.
   Optional browser smoke also verifies Business Contact while retaining DRAFT.
5. ACK that existing personal profiles/credentials/demo volumes were unnecessary.
   Do not claim another member's machine PASS. Fresh volumes contain no internal
   identity/grant; canonical Business/Admin/OPS onboarding still requires authority.

Nam (V1-A) is temporary CODE_WRITER for root Compose, infra/local, baseline
workflow, orchestration/runbook and release integration until baseline handback.
No new domain authority follows from this assignment. Check current PR/branch
before touching shared source; coordinate actual conflicts, never drop WIP.

Hoàng (V1-B) receives [accepted dual-audience S1 evidence](v1-dual-audience-source-test-execution.md),
[BIA contract](v1-business-station-intake.delta.md),
[completeness guard approval](v1-intake-completeness-guards.delta.md) and
[NWS foundation](carrier-network-operational-staff-readiness.md).
Next Inventory → Sorting → Manifest is
[Spec012 PROPOSED/BLOCKED_CONTRACT](spec012-station-preparation-contract.proposed.md).
No SPM, Transfer or Dispatch runtime/permission is delivered by this baseline.

Triết (V1-C) receives the same source revision/S1 snapshot and the preserved
Parcel/custody/tracking/public boundary. Dispatch/Courier/Pickup/POD need their
own contracts; no implicit Admin/Finance/Operations grant is introduced.

Member assignments and calendar under [v1-team](v1-team/) remain original Owner
documents. Older planning S1 PARTIAL is superseded by accepted S1 execution;
calendar/assignment versions are recorded in the release report. No broad S2–S8
implementation or unknown team decision has been inferred.

## T1 follow-up — 29/11/2026 (documentation publication, not recipient ACK)

Runtime source is published on develop at
`bb007e76cd3e846f17da937aacf6fef03097ac0f`; PR52 merged as `8189d8e`.
The earlier preparation/publication history is retained above. Current
[Nam S1 packet and Pickup notice](v1-team/ArgoPost_V1_T1_Nam_P0_Handoffs_2026-11-29.md),
[evidence matrix](v1-team/ArgoPost_V1_T1_Nam_Evidence_Matrix_2026-11-29.md) and
[daily checkpoint](v1-team/ArgoPost_V1_T1_Nam_Daily_Checkpoint_2026-11-29.md)
are published through [docs-only PR54](https://github.com/phamquoainam/logistics-capstone-project/pull/54).
Packet/notice remain prepared, not directly sent or independently ACKed.

Develop CI46226688065 has one Business Assignment browser failure. Fresh local
genuine HTTPS/PG18 run `4f35b1ef72944a0fb9f3bb98899d9a9e` passed all three
Business BIA, Personal S1 and Admin Core tests on unchanged source. Root cause is
unproven; local PASS does not close CI_REGRESSION_OPEN or release shared locks.
No Orders API, schema, permissions, physical events or payment policy changed.
