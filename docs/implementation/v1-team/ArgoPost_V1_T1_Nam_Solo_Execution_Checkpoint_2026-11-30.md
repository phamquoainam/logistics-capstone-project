# Nam V1-A — SOLO T1 carry-over close — 30/11/2026

**T1_EXECUTION_CLOSED_WITH_CARRY_OVER**. Không phải T1_ALL_TASKS_ACCEPTED.
Phase2 execution; giữ nguyên historical29/11 register/playbooks/checkpoints.

## Baseline và actual work

| Item | Source / disposition |
|---|---|
| PR54 | MERGED, tested0f3d9c7 có Architecture/H2/PG18/Compose PASS; actual merge/develop `a9184adf1ecd367ebdf98687aa335ed1b2dde975` |
| Develop post-merge CI | At single baseline observation: Backend46299695695 IN_PROGRESS; Compose46299695655 SUCCESS. Không claim terminal Backend result chưa đọc |
| PR55 | `b6c9d086a71847d5e39e44051a3619e415f15c8c`, OPEN/DIRTY; historical four checks PASS, reviews empty; L2 review và actual baseline sync/CI còn thiếu |
| PR57 | `197a88196351eec2948a042ec350d5c612ade80b`, OPEN/DRAFT on55, remote/history giữ nguyên, own required CI chưa chạy |
| Self technical audit | [PR55_SELF_TECHNICAL_AUDIT](../PR55_SELF_TECHNICAL_AUDIT.md): NO_FINDINGS; SELF_AUDIT_PASS / INDEPENDENT_REVIEW_PENDING; không correction/self-approval |
| Independent bulk candidate | Branch `integrate/nam-bulk-independent`, commit1d88808, basea9184ad; unique57 changes, không55 ancestry/source; LOCAL_ONLY vì focused regression FAIL |

Self-audit đi qua scheduler/actual worker/transaction-lock/concurrency/cleanup,
assertion preservation, diagnostics/privacy/correlation, negative/replay và CI
side effects. Bốn source files review, không audit lại toàn repository/playbooks.

## Independent candidate57 — actual result

Actual Customer Entry code gọi `S003CustomerBrowserRuntime`, không gọi PR55
`AdminCoreBrowserRuntime.OwnedDeliveryScheduler`. Hai source files của candidate
byte-identical original57; production/contracts/specs/scripts/workflows giữ nguyên
actual develop. Commit79ffb7d và197a881 được cherry-pick riêng; traceability giữ
develop history và chỉ unique multi-row section, không chép55 context.

```powershell
# .demo/nam-bulk-independent
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\ci\run-cskh-focused.ps1 -Tests 'IdentityGrantApplicationTests#customerEntryBrowserUsesActualHttpsPostgresAndSmtp' -Offline
```

Run `9b0794d4e5cc472a8bbb1db5e1672381`: **1JUnit FAIL**, Maven1,
sourceUnchanged=true. Browser **9PASS /1timedOut /9skipped**. Business multi-row
case PASS và hai bulk PDFs được tạo. Failure ở unchanged Merchant Facilities,
HANDOVER,25s; diagnostic catch tại `customer-entry.spec.ts:407`. Handover PDF/PNG
cũng tồn tại; điều này không chứng minh toàn bộ reload/logout hoặc test PASS.

Java exact row/Parcel/barcode postconditions sau browser **NOT_REACHED**. Không
dùng riêng Business browser PASS/PDF presence để gọi full candidate acceptance.

Historical b6/patch controlled2CPU failures ở cùng unmodified case/stage được
giữ nguyên. Lượt mới không ép2CPU; không dùng evidence cũ để chứng minh exact
resource/transport cause của lượt này. **ROOT_CAUSE_UNPROVEN** cho timeout hiện
tại; không gọi flaky, không sửa timeout/assertions hoặc production behavior.

Source independence đã được chứng minh ở call graph/diff và Business case chạy
không55. **Integration readiness chưa đạt**. Không publish/retarget57 hoặc mở full
CI khi focused gate còn FAIL. Existing57 được giữ nguyên; không force/rewrite,
đổi assertions, bỏ Facilities test hay tạo replacement PR để né failure.

## Task register và T2 carry-over

| Task ID | Classification | Actual completed scope | Remaining / responsible owner |
|---|---|---|---|
| A-S1-04 / A-S2-01 | ALREADY_VERIFIED producer; BLOCKED_EXTERNAL consumer | Producer public source/packet accessible, giữ direct handoff | Hoang consumer SHA/tests/ACK và B2A accepted-event/receipt; ACK_PENDING |
| A-S1-05/06 | ALREADY_VERIFIED component; REQUIRES_INTEGRATION | Reuse authentic Station/Tracking/owner-safe reads; không phát hiện producer gap cần code mới | Hoang current consumer catalog/ownership/accepted-event verification; integrated acceptance |
| A-S5-01/02/03 | BLOCKED_EXTERNAL | Chỉ giữ contract notice; không có approved independent missing component để triển khai | Triet/Hoang approve context/lifecycle/coverage/window/fees/cancel/version/replay/Courier/Station contract |
| A-S7-01 | REQUIRES_INTEGRATION; local regression blocker owned by Nam | Original57 normal19/19 + backend2/2 evidence retained; independent source candidate created/tested | Nam bounded diagnosis unmodified Facilities timeout; then focused PASS, publish/own exact CI/applicable gates |
| A-S7-02 | ALREADY_VERIFIED component; BLOCKED_EXTERNAL full acceptance | Exact tariff/scoped receipt/Business UNPAID and existing rollback evidence reused | Applicable operational Finance/payment evidence and acceptance; no new COD/payment policy |
| A-S6-02 | ALREADY_VERIFIED component; BLOCKED_EXTERNAL full acceptance | Claim intake/history/facility/membership/replay/rollback evidence reused | Triet genuine failed-delivery/POD evidence, outcome policy and joint acceptance |
| A-S8-01 | REQUIRES_INTEGRATION / BLOCKED_EXTERNAL | [Four-journey matrix](ArgoPost_V1_T1_Nam_Evidence_Matrix_2026-11-29.md) updated from real evidence | Pickup/Courier/POD/custody/Finance and three Co-Owner same-SHA acceptance |

EXECUTABLE_NOW work completed this session: PR55 technical self-audit and units;
independent57 source separation and focused reproduction; current task/matrix and
daily close publication. No unproven runtime correction was manufactured.

## Tests và acceptance levels

- Newly run for self-audit: privacy/classifier14/14PASS; observer5/5PASS (unit
  proxies only, no network/SQL claim). Static62browser expect and Java12→19,
  unchanged timeout and production delta checks PASS.
- New integration experiment: candidate1d88808 genuine HTTPS/PG18 parentFAIL as
  above. No repeat2CPU comparison and no full suite rerun.
- Reuse reviewedb6 required CI1444PASS/0FAIL/error/5allowed skips, BIA/Core real
  worker proof and selected Tracking/Import/Finance/Claims tests. Revision/scope
  limits retained; these do not grant candidate/develop/task/full-slice PASS.
- Existing57 original source79ffb7d/receipt197a881 LOCAL_PASS still valid in its
  original environment. New candidate CI_NOT_RUN / INTEGRATION_NOT_READY.

| Scope | G0 | G1 | G2 | G3 | G4 | G5 | G6 | G7 |
|---|---|---|---|---|---|---|---|---|
| PR55 reviewed source/component evidence | PASS | PASS | PASS | PASS | PASS | BLOCKED | PARTIAL | BLOCKED |
| Independent bulk candidate current run | PASS | PARTIAL | PARTIAL | PARTIAL | PARTIAL | BLOCKED | PARTIAL | BLOCKED |
| S1 producer component / consumer acceptance | PASS | PASS | PASS | PASS | PASS | BLOCKED | PARTIAL | BLOCKED |
| Full A-S1-05 catalog/ownership acceptance | PARTIAL | PARTIAL | PARTIAL | N/A | N/A | BLOCKED | PARTIAL | BLOCKED |
| Pickup unapproved chain | BLOCKED | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN | BLOCKED | NOT_RUN | BLOCKED |
| Four journeys full acceptance | PASS | PARTIAL | PARTIAL | PARTIAL | PARTIAL | BLOCKED | BLOCKED | BLOCKED |

G0 never waives mandatory independent review at G7. G1–G4 PASS above refers only
to reviewed/reused exact component evidence, not the failed candidate or whole V1.

## Handoff, publication và next action

Hoang `HiHonnn` / Triet `trietnguyenminh1502-nmt` chưa phản hồi actual consumer
verification/Pickup decision ở single baseline check. Giữ SENT/ACK_PENDING;
không nhắc lại, tự ký, giả approval/event hoặc chiếm shared writer khác.

Self-audit/daily close được publish trên docs-only branch `docs/nam-t1-solo-close`,
không thay source/HEAD55/57 và không mở docs PR gây thêm required full CI.
Actual publication commit/remote receipt ghi trong fast-recovery checkpoint và
live PR metadata sau push; không cần self-referential commit SHA trong file.

Next executable technical step thuộc Nam: bounded per-substep timing/failure
diagnosis cho unchanged Facilities/HANDOVER, giữ assertions/timeouts/security;
chỉ correction khi có causal evidence. External priority: actual55 independent
review hoặc valid affected-owner amendment, rồi baseline sync/exact CI/legal merge.

Milestone risk AMBER: S2 03/12 consumer/B2A; S3 04/12 Hub; S4 05/12 Courier/POD;
S5–S7 06/12 Pickup/physical/Finance; S8 07/12 four journeys/joint same-SHA signoff.
T1 closes execution with explicit T2 carry-over, không đổi blocked thành PASS.
