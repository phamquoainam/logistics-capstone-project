# PROPOSED — L2_SOLO_EXECUTION — controlled test-only exception

DECISION_ID: `L2-SOLO-TEST-20261130`
VERSION: `0.1-PROPOSED`
STATUS: **PROPOSED / NOT_EFFECTIVE / WAITING_AFFECTED_OWNER_APPROVAL**
PROPOSER: Nam V1-A,30/11/2026. Không có independent approval hoặc policy waiver.

## Authority check và approval record

Current `TEAM-COOWNER-DELEGATION-2026-11-27` được ghi giống nhau ở Mục0 của
[Member01](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md),
[Member02](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md),
[Member03](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md).
L2 row43 yêu cầu affected Co-Owners thống nhất một writer và reviewer khác writer;
nếu ảnh hưởng ba domain thì cả ba đồng thuận. Row47 không tự approve PROPOSED;
row49 yêu cầu COOWNER_DECISION_RECORD khi shared decision chưa được thống nhất.
[Team calendar](../implementation/v1-team/ArgoPost_V1_Team_Execution_Calendar_2026-11-29_to_2026-12-07.md)
và ba Daily Playbooks tham chiếu cùng cơ chế. AGENTS giữ controlled amendment
cho accepted security/architecture và không cho Co-Owner tự mở technical rights.

Repository chưa có delegated unilateral power cho Nam thay governance chung.
Đây là proposal sửa team-wide L2 ở cả ba assignment, nên cần Nam/Hoang/Triet
đồng thuận exact proposal revision. Không áp chính ngoại lệ mới để tự approve
amendment đang tạo ra nó. Governance change được chấp thuận theo luật cũ.

| Approver / authority | Actual evidence | Disposition |
|---|---|---|
| Nam V1-A | Owner chat yêu cầu đề xuất controlled Solo và verify authority | PROPOSER; không ghi thay joint approval |
| Hoang V1-B / HiHonnn | Chưa có approval cho amendment này | NOT_RECEIVED |
| Triet V1-C / trietnguyenminh1502-nmt | Chưa có approval cho amendment này | NOT_RECEIVED |

Approval phải ghi: exact proposal commit/blob, policy version, affected domains,
scope/exclusions, approver identity + accessible decision reference, effective
date, sunset/review date và revocation. Silence/offline không là consent.

## Exact amendment text — chỉ áp dụng SAU valid approval

Default mode tiếp tục là **L2_INDEPENDENT_REVIEW**. Exception bên dưới không thay
L0, L1 consumer verification, L3/protected approval hoặc team release signoff.

### Eligibility — tất cả phải đạt

1. Named CODE_WRITER có approved exact scope; không concurrent source lock.
2. Lý do Solo được ghi nhận, ví dụ affected Co-Owner/reviewer tạm inactive.
3. Bounded test-only/diagnostics change trong risk allowlist được joint decision
   phê duyệt rõ; không có excluded effect ở code, config hoặc semantics.
4. Source/fixture dependencies và applicable gates có actual evidence; không dùng
   self-audit như independent review nếu policy chưa có hiệu lực.
5. Có per-use decision `L2_SOLO_GATE_APPROVED` bind exact final source SHA, scope,
   authority/evidence refs và rollback plan, sau khi policy có hiệu lực.
6. GitHub protections, external approvals và security rules không bị thay thế.

### Solo quality gates — không được waive

| Gate | Evidence bắt buộc |
|---|---|
| Exact source/scope | Final SHA, diff manifest, baseline/ancestry, owner/source-lock disposition |
| Structured self-audit | Correctness, race/deadlock, resource cleanup, privacy/security và residual risks; writer review phải được gắn nhãn SELF_AUDIT |
| Domain/DB regression | Applicable negative/owner/site/current-grant/replay/race/rollback tests; actual HTTPS/PG18 khi task áp dụng |
| Assertions/timeouts | Mandatory assertions/case inventory/timeouts preserved; không skip/relax để tạo PASS |
| Required CI | All actual required checks PASS trên exact integrated HEAD; old baseline/local PASS không thay thế |
| Excluded effect check | No unauthorized production/API/schema/ACL/policy/CI-control change |
| Merge eligibility | Normal merge, exact-head guard, conversations resolved, all active protections unchanged |
| Publication/rollback | Public sanitized evidence, retained failure history, controlled revert-by-PR plan; no reset/force/data mutation |

### Exclusions — vẫn cần current approval/review

- IAM/ACL, authentication/authorization, privileged linking/access hoặc security
  invariant change, kể cả thay assertion để ngừng kiểm tra các invariant đó.
- Production payment/COD/settlement/compensation/legal/provider policy.
- Destructive/applied migration, data-integrity guard hoặc ownership/ACL change.
- Security/CI settings, required test inventory, report acceptance/sanitizer
  weakening, upload allowlists hoặc GitHub protections/rulesets.
- Cross-domain contract chưa approved; active writer/source-lock conflict.
- Consumer ACK, physical custody/POD hoặc independent consumer verification.
- Any externally required independent technical/security review, automatic
  approval rejection hoặc risk category bắt buộc review độc lập.

Diagnostics reducer chỉ có thể thuộc allowlist nếu joint decision ghi rõ exact
paths và chứng minh finite-schema/privacy/byte-budget controls không suy yếu.
Không suy rằng mọi file dưới scripts/ci đều eligible chỉ vì không sửa YAML.

### Effectiveness, sunset và withdrawal

Đề xuất có hiệu lực chỉ khi: (a) actual joint approval bind exact policy revision,
(b) canonical policy + all three assignment references được cập nhật nhất quán,
(c) governance PR qua required CI/merge theo current workflow và hiện diện trên
develop, (d) effective date/decision references được ghi nhận. Branch publication
hoặc một proposal PR chưa merge không kích hoạt policy.

Proposed sunset: review lại khi các Co-Owners hoạt động trở lại, muộn nhất
07/12/2026 ICT. Exact sunset phải được joint approvers xác nhận. Bất kỳ affected
Co-Owner có thể suspend further Solo use; failed gate, source conflict, expired
policy hoặc excluded effect tự trả về default independent review. Không hồi tố
approval hoặc rewrite historical acceptance.

Canonical change-set sau approval: policy decision chuyển ACCEPTED; ba assignment
Mục0 thêm conditional exception + policy reference, giữ default/exclusions;
calendar và ba playbook L2 summaries chỉ thêm reference, không đổi Task DoD/G0–G7.
Không sửa GitHub protections/CI workflows. Hiện tại chưa sửa các file active này.

## PR55 eligibility assessment — conditional, chưa được áp dụng

Reviewed source `b6c9d086a71847d5e39e44051a3619e415f15c8c`; actual developa9184ad.
Approved writer Nam; shared test scheduler/JDBC observer, browser diagnostics và
finite CI reducer; no production/API/permission/migration/workflow change.
Self-audit NO_FINDINGS, privacy14/14, observer5/5, original62browser/Java12+7,
real worker contention/release and historical required CI PASS đã được published.

Potential risk allowlist phải nêu rõ:

- `app/backend/src/test/java/com/elogistic/backend/workflow/internal/web/AdminCoreBrowserRuntime.java`
- `app/frontend/web/runtime-tests/admin-core.spec.ts`
- `scripts/ci/classify-failures.py`
- `scripts/ci/test_classify_failures.py`

Các test IAM/security invariants gốc giữ nguyên; reducer changes không sửa guard
acceptance/upload controls. Tuy nhiên policy chưa approved/effective, chưa có
allowlist decision cho reducer, branch55 còn DIRTY và chưa sync baseline/fresh CI.
Current disposition: **SOLO_NOT_AUTHORIZED / INDEPENDENT_REVIEW_REQUIRED**.
Không ghi `L2_SOLO_GATE_APPROVED`, không sync/push/fullCI/merge55 để bypass gate.

Sau khi valid amendment có hiệu lực: reassess exact integrated delta/exclusions,
giữ history docs54 khi sync, reuse unchanged evidence hợp lệ, chạy applicable
targeted verification + own exact-head required CI, normal merge với head guard,
verify actual develop. Nếu có excluded change thì quay lại independent review.

Rollback proposal: normal revert PR của bounded test/diagnostic delta trên latest
develop, qua required CI và applicable governance; giữ failure/proof docs. Không
revert unrelated teammate source, reset history, sửa dữ liệu hoặc migration.

## Non-substitutable acceptance

Ngay cả khi policy được activate, Hoang consumer ACK/B2A, Triet/Hoang Pickup
contract, physical Courier/POD và three-Co-Owner final same-SHA signoff không
được thay bằng Solo QA. T1_ALL_TASKS_ACCEPTED chỉ khi actual T1 gates đủ proof.
