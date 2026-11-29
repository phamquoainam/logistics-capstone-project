# ARGOPOST V1.6 — DAILY EXECUTION PLAYBOOK / HOÀNG (V1-B)

> **Active schedule:** 29/11–07/12/2026 · 9 ngày (T1–T9), không quy định giờ cố định.  
> **Co-Owner:** Hoàng · **Domain:** Carrier Network & Custody.  
> **Loại:** *Hướng dẫn thao tác hằng ngày bổ sung*, dựa trên 4 file V1.6. KHÔNG sửa Task ID, authority, hard gates hay mốc từ tài liệu gốc.  
> **Mục tiêu:** `V1_OPERATIONAL_E2E_ACCEPTED — SOURCE/TEST` vào 07/12 **nếu** tất cả gates thực sự PASS; nếu thiếu thì `PARTIAL/NO-GO`.

## BẢNG ĐIỀU KHIỂN — MỞ FILE NÀY LÀ THẤY VIỆC

**Việc Hoàng sở hữu:** Operations Station/Hub/Network; physical custody; Inventory, Sorting, Manifest, Transfer, Receiving, DispatchEligibility, Station Pickup Receiving và reverse network.  
**Ranh giới:** KHÔNG tạo Booking/tariff/merchant approval (Nam); KHÔNG tạo DeliveryRun, Courier Mobile, POD (Triết); KHÔNG ghi payment hoặc sửa private Orders SQL.

| T# | Ngày | Công việc/đích chính | Kiểm tra xong? | Status thực tế |
|---|---|---|---|---|
| [T1](#t1-2911) | 29/11/2026 | Nhận S1, khóa source và review Spec012 | ☐ | `CHƯA XÁC MINH` |
| [T2](#t2-3011) | 30/11/2026 | Chốt Spec012 và trao DispatchEligibility contract sớm | ☐ | `CHƯA XÁC MINH` |
| [T3](#t3-0112) | 01/12/2026 | Sorting + Manifest Draft/Seal vertical | ☐ | `CHƯA XÁC MINH` |
| [T4](#t4-0212) | 02/12/2026 | Manifest hardening và mở S3 đúng approval | ☐ | `CHƯA XÁC MINH` |
| [T5](#t5-0312) | 03/12/2026 | S2 Full-Stack acceptance; Transfer vertical | ☐ | `CHƯA XÁC MINH` |
| [T6](#t6-0412) | 04/12/2026 | S3 Transfer/Hub receiving Full-Stack; handoff Triết | ☐ | `CHƯA XÁC MINH` |
| [T7](#t7-0512) | 05/12/2026 | Hub→Courier release, Pickup Station và Finance facts | ☐ | `CHƯA XÁC MINH` |
| [T8](#t8-0612) | 06/12/2026 | S5/S6 network completion và 4-journey rehearsal | ☐ | `CHƯA XÁC MINH` |
| [T9](#t9-0712) | 07/12/2026 | Final Network regression & signed Co-Owner checkpoint | ☐ | `CHƯA XÁC MINH` |

> **Cách cập nhật:** chỉ chuyển một dòng sang PASS khi Codex có run IDs/source revision/ACK thật. Nếu chưa kiểm chứng thì giữ `CHƯA XÁC MINH`; bảng trên là *mẫu điền*, không phải trạng thái source hôm nay.

## 0. ĐỌC TRANG NÀY TRƯỚC MỖI NGÀY

**Đây là tài liệu thao tác của một thành viên, không phải authority để code mọi thứ.** Nó triển khai chi tiết lịch V1.6 T1–T9; nếu báo cáo/sources mới hơn chứng minh trạng thái khác, **ghi actual trước rồi điều chỉnh phần việc còn thiếu**, không tự gọi DONE theo ngày. Dùng một ngày bất kỳ để bắt đầu/catch up, không giả rằng các ngày trước đã PASS.

**Tài liệu nguồn bắt buộc kiểm tra từ repo nếu có** (tài liệu này tóm tắt nhiệm vụ nên hằng ngày không phải mở đồng thời bốn file):

1. `AGENTS.md` root + nested phù hợp; approved ADR/spec/delta mới nhất và North Stars.
2. Assignment V1.6 cùng role + `ArgoPost_V1_Team_Execution_Calendar_2026-11-29_to_2026-12-07.md` (nguồn xác định trách nhiệm/milestone).
3. `docs/implementation/v1-dual-audience-source-test-execution.md`, execution/release reports và handoff packets hiện hành.
4. **Source thật**: `git status`, branch/HEAD, `origin/develop` exact SHA, `docker compose` actual baseline nếu có, migration list, source/tests và CODE_WRITER ledger. Nếu repo có nhiều checkout (`.baseline-release` và root) **không coi chúng là một**; giữ WIP, không reset/clean thẳng tay.

### Chu trình hằng ngày — không có giờ cố định

- [ ] **OPEN / read-only (G0):** xác nhận DATE/T#, role, HEAD/dirty WIP, approved contracts, last daily checkpoint, inbox handoffs/ACK, blocked dependencies; đọc hàng của hôm nay.
- [ ] **P0 trước:** bàn giao **smallest approved unblocker** (contract → source → evidence), gửi `DEPENDENCY_NOTICE` *trước* khi code phụ thuộc; nếu người nhận chưa ACK, vẫn làm P1 độc lập.
- [ ] **P1:** ưu tiên **1 runtime task chính + tối đa 1 task audit/contract/test plan**; `AUDIT → REUSE → GAP → CONTRACT → IMPLEMENT → PROVE`; viết UI cùng Backend/PG18 thay vì để UI cuối Slice.
- [ ] **P2 khi bị chặn:** ghi `BLOCKED_APPROVAL` / `WAITING_FOR_HANDOFF` với exact blocker, chuyển qua task độc lập đã có authority. P2 không phải cớ tự code module của người khác.
- [ ] **DELIVER:** gửi `HANDOFF_PACKET` ngay khi có `CONTRACT_READY`, `INTEGRATION_READY` hoặc `EVIDENCE_READY` tương ứng; consumer chạy test và xác nhận ACK cùng SHA. Codex không thể tự coi tin đã đến máy Codex khác nếu chưa có kênh gửi/ACK thật.
- [ ] **CLOSE:** đối chiếu *plan vs actual*, G0–G7, test run IDs, handoff, delayed milestones, next independent task; lưu báo cáo trong source control/work tracker theo quyền thực tế, chia sẻ cho 2 Co-Owners.

### Cách hiểu P0/P1/P2 và nghiệm thu

| Mức | Có nghĩa là | Không được làm |
|---|---|---|
| **P0** | Hợp đồng/API/evidence cần cho người khác trong hôm nay hoặc 1–2 ngày tiếp theo; gửi ngay, không đợi hoàn thành cả Slice | Không tự tạo policy/migration/permission trái review |
| **P1** | Phần được giao *đã có authority*, đủ UI Web/Mobile (khi áp dụng) → HTTPS API → PG18 → read-back + security/negative tests | Không gọi UI mockup hoặc Backend-only là Full-Stack PASS |
| **P2** | Contract/tests/UI skeleton/reuse audit độc lập khi upstream chưa sẵn sàng | Không chặn task khác; không dùng fixtures để fake physical/finance PASS |

**Gates**: `G0` source/reuse + authority; `G1` Backend semantics/auth/idempotency; `G2` PostgreSQL18/integrity/migrations/ACL; `G3` actor-facing Web/Mobile; `G4` UI ↔ real HTTPS ↔ PG18 read-back; `G5` packet + consumer ACK cùng revision; `G6` actual Slice E2E + negative/race/rollback; `G7` role-specific signoff và team 3-Co-Owner GO/NO-GO (không production authority). `CONTRACT_READY` ≠ `INTEGRATION_READY` ≠ `EVIDENCE_READY` ≠ `SLICE_E2E_PASS`.

### Chống conflict và chống phá dữ liệu

- **Domain L0**: role owner tự quyết phần đã approved. **L2 shared** (`Workflow`, shared DTO/ports, migrations registry, Compose/Bootstrap): affected Co-Owners thống nhất `CODE_WRITER` duy nhất + **reviewer khác người viết** cho mỗi change-set. **L3 protected** (role, ACL, DB guard, payment, S3/AWS, privileged security): exact approved delta + independent review. Không lấy quyền Co-Owner thay technical authorization.
- Trong đợt release baseline riêng, Nam được nêu là **integration writer tạm thời** cho Docker/Workflow/bootstrap *trong exact approved release scope*; sau khi source lock được bàn giao cần kiểm tra writer assignment mới, **không giữ vĩnh viễn**.
- Không sửa V1–V49 lịch sử, không suy ra `UNPAID ⇒ revenue/PAID`, không tạo custody, SORTED, IN_TRANSIT, POD, DELIVERED, RETURNED từ fixture/demo để nhận PASS. Không `reset --hard`, `clean`, force-push, delete volumes hoặc đụng credentials nếu chưa được duyệt.
- **Git publish/merge** chỉ khi exact Git authorization, CI, reviewer và branch protection cho phép. Source mới trên máy local không tự trở thành commit trên `origin/develop`.

### Mốc Slice và đường găng chung

| Slice | Mốc mục tiêu Full-Stack | Bắt buộc để đóng |
|---|---|---|

| S1 | PASS SOURCE/TEST 27/11; confirm Docker/develop by 30/11 | Điều kiện G0–G6 + consumer ACK; G7 team signoff khi scope áp dụng |
| S2 | 03/12 — Inventory/Sorting/Manifest | Điều kiện G0–G6 + consumer ACK; G7 team signoff khi scope áp dụng |
| S3 | 04/12 — Transfer/Hub Receiving | Điều kiện G0–G6 + consumer ACK; G7 team signoff khi scope áp dụng |
| S4 | 05/12 — DeliveryRun/Courier/POD | Điều kiện G0–G6 + consumer ACK; G7 team signoff khi scope áp dụng |
| S5 | 06/12 — Personal+Business Pickup | Điều kiện G0–G6 + consumer ACK; G7 team signoff khi scope áp dụng |
| S6 | 06/12 — Retry/Return | Điều kiện G0–G6 + consumer ACK; G7 team signoff khi scope áp dụng |
| S7 | 06/12 — Bulk/Finance/Claims | Điều kiện G0–G6 + consumer ACK; G7 team signoff khi scope áp dụng |
| S8 | 07/12 — 4 integrated journeys + GO/NO-GO | Điều kiện G0–G6 + consumer ACK; G7 team signoff khi scope áp dụng |

### Đầu vào Hoàng phải chủ động kiểm tra
- Nam `A2B-S1-BOOKED-CARGO` canonical Orders facts.
- **Spec012 proposal** là BLOCKED_CONTRACT cho S2 runtime tới khi approved; Spec013 còn phải xác minh authority.
- Triết cần Hub release/DispatchEligibility trước khi Delivered, và cung cấp actual Pickup/Return để Station nhận.
- Không lập inventory mirror hoặc coi Manifest SEALED là movement/custody.


## 1. LỊCH 9 NGÀY CHI TIẾT — CHỈ ĐỌC NGÀY CẦN LÀM

<a id="t1-2911"></a>
### T1 — 29/11/2026 | Nhận S1, khóa source và review Spec012

**Slice liên quan:** S1 reuse + S2 contract.  
**Goal hôm nay:** Nhận S1, khóa source và review Spec012.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **B-S1-01 / B-S1-05 / B-S1-06 / B-S1-07** — Đối chiếu S1 HTTPS PASS report, Dispatch ownership, V48/V49 và ACL, nhận `A2B-S1-BOOKED-CARGO` từ Nam; không sửa cùng shared guard/migration hoặc tái viết intake engine.
- [ ] **B-S2-01** — Đọc Spec012 station-preparation proposal, đối chiếu hiện trạng Dispatch custody/site/NWS, lập decision register SPM-POL-01..04, PERM/API/DB/ACL, owner/reviewer và blocker.
- [ ] **B-S1-07** — Trả `B2A-S1-ACCEPTED-EVENT` cho Nam với real event/read path và S1 source fingerprint; ACK baseline status chỉ khi có evidence.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **B-S2-01** — Audit Station Inventory projection từ accepted custody và current holder, không tạo inventory mirror; rà Ops site RBAC và UI hiện có.
- [ ] **B-S2-05** — Liệt kê UI Inventory/Sort/Manifest cần làm theo actor/site và trạng thái empty/denied/conflict.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **B-S2-02 / B-S2-03 / B-S2-06** — Soạn test cases route/sort/manifest exact set, bad/stale/race/rollback, không tạo schema chưa approved.
- [ ] **B-S3-01 / B-S3-02** — Soạn bounded Spec013 transport/handover contract và holder transition.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Nam `A2B-S1-BOOKED-CARGO` + source revision; Nam/Team `TEAM-BASELINE-29NOV`. Không coi S1 PASS là Docker clean-clone PASS.
- **OUTBOX (phải gửi/nhận ACK):** S1 Network `EVIDENCE/CONTRACT` packet → Nam; `SPM-S2-CONTRACT` review request tới affected Co-Owners/reviewer; Triết `B2C-S4-DISPATCH-READY` early fields notice.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] S1 inbound/outbound packets có SHA và ACK trạng thái rõ.
- [ ] Spec012 policy/API/ACL/DB status phân biệt PROPOSED/APPROVED; chưa tự viết SQL/runtime.
- [ ] Có inventory source audit và Ops UI gap register.
- [ ] Source locks Workflow/migration/Dispatch đang có owner rõ, không concurrent edits.

**RISK trigger / action:** RED nếu Hoàng không có canonical Orders reader; AMBER nếu Spec012 cần review, không tự coi proposal là approved.  
**End-of-day:** ghi `T1 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t2-3011"></a>
### T2 — 30/11/2026 | Chốt Spec012 và trao DispatchEligibility contract sớm

**Slice liên quan:** S2 bounded + S4 interface.  
**Goal hôm nay:** Chốt Spec012 và trao DispatchEligibility contract sớm.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **B-S2-01 / B-S2-02** — Đưa Spec012 bounded policy, API/schema/permissions/DB/SQL/ACL ra review, nhận decision thật; nếu block thì tiếp tục audit UI/test, KHÔNG runtime DDL.
- [ ] **B-S4-01** — Gửi Triết `B2C-S4-DISPATCH-READY` CONTRACT draft: exact Parcel IDs, Hub site, current holder, route/service/eligibility, version/stale/denial; nhận consumer fields ACK.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **B-S2-01 / B-S2-05** — Nếu Spec012 approved: triển khai Inventory scoped read + Operations Web list/filter/detail, current holder và empty/denied/error. Nếu chưa: UI wireframe/test plan không được ghi Full-Stack.
- [ ] **B-S2-02** — Triển khai sort decisions chỉ khi policy/rule/version/actor contract approved.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **B-S3-01 / B-S3-03** — Soạn Spec013 transfer/Hub Receiving actor/scans/discrepancy plan.
- [ ] **B-S5-01** — Hỏi Triết về Courier Pickup→Station receiving DTO & sender/current holder; thiết kế contract.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Nam Orders Parcel public read contract, Spec012 affected owners/technical decision, Triết B2C consumer requirements.
- **OUTBOX (phải gửi/nhận ACK):** `SPM-S2-CONTRACT` disposition approved/blocked với concrete decisions; `B2C-S4-DISPATCH-READY` contract draft → Triết.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Spec012 authority status verified (không suy diễn từ đề xuất).
- [ ] Triết có DispatchEligibility DTO/readiness denial và reviewer ACK hoặc exact open fields.
- [ ] Inventory UI/read progress đi theo đúng approved scope.
- [ ] Spec013 review blockers đã thông báo trước hạn S3.

**RISK trigger / action:** RED cho S2 nếu ngày T2 vẫn không có đường duyệt Spec012 sớm; không bypass technical review.  
**End-of-day:** ghi `T2 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t3-0112"></a>
### T3 — 01/12/2026 | Sorting + Manifest Draft/Seal vertical

**Slice liên quan:** S2 runtime nếu approved.  
**Goal hôm nay:** Sorting + Manifest Draft/Seal vertical.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **B-S2-01 / B-S2-02** — Hoàn tất công bố current custody inventory/parcel details và rule version cho Ops consumer; Nam chỉ nhận event readers, không ghi inventory.
- [ ] **B-S4-01** — Trả lời Triết DispatchEligibility contract tests/read-only preview; không tự đánh ready chỉ từ Manifest SEALED.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **B-S2-02 / B-S2-03 / B-S2-04** — Khi Spec012 approved: sort decision với explicit rule, tạo Manifest Draft exact Parcel set, version/Seal immutable, idempotency/race/receipt, **không tạo transfer/custody movement khi Seal**.
- [ ] **B-S2-05 / B-S2-06** — Ops Web search/sort/draft/edit/seal thực → HTTPS→PG18; negative wrong site/route/duplicate/stale/missing Parcel; rollback and catalog checks.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **B-S3-02 / B-S3-04 / B-S3-05** — Spec013 Hub receipt/discrepancy contract, Ops UI plan và seed fixtures hợp lệ (không fake completed event).
- [ ] **B-S4-01** — Static contract tests for B2C metadata/version/denial.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Approved Spec012 `SPM-S2-CONTRACT`; Nam canonical Parcel/Shipment public port; no overwrite historical V48/V49.
- **OUTBOX (phải gửi/nhận ACK):** S2 early `INTEGRATION_READY` subset cho Nam khi inventory/sort event reads đã test; Triết chỉ nhận readiness contract, không physical ready evidence.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Ops user có thể read/scan/sort và draft/seal bằng Backend+PG18 nếu approved.
- [ ] Seal không thay current physical holder; duplicate allocation & late rollback tests present.
- [ ] Nếu proposal chưa approved: ghi `BLOCKED_APPROVAL`, chỉ contract/UI audit/test-plan.
- [ ] Handoff consumers biết available source SHA và giới hạn chưa EVIDENCE_READY.

**RISK trigger / action:** RED nếu S2 chưa có approved contract khi đang nhắm 03/12 Full-Stack target.  
**End-of-day:** ghi `T3 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t4-0212"></a>
### T4 — 02/12/2026 | Manifest hardening và mở S3 đúng approval

**Slice liên quan:** S2 stabilize + S3 contract.  
**Goal hôm nay:** Manifest hardening và mở S3 đúng approval.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **B-S2-03 / B-S2-04 / B-S2-06** — Đóng các invariant Manifest exact-set, no duplicate reservations, freeze Seal, PG18 ownership/ACL/replay/rollback, chuyển Nam status event reader nếu đã tồn tại.
- [ ] **B-S3-01** — Yêu cầu Spec013 sender/transport/Hub permission/DDL/state review ngay; không code Transfer runtime khi chưa approved.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **B-S2-01 / B-S2-02 / B-S2-05** — Hoàn thiện Operations Inventory/Sort/Manifest UI end-to-end, loading/empty/denied/stale/duplicate, read-back persisted source.
- [ ] **B-S3-01** — Bắt đầu Transfer từ sealed manifest **chỉ khi** Spec013 approved; xử lý ownership và source writer.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **B-S5-01 / B-S5-02** — Soạn Station Pickup Receiving contract and UI skeleton dựa trên Triết collection proof; không ghi custody từ giả định.
- [ ] **B-S3-03** — Hub discrepancy negative test design và UI actor matrix.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Nam Booking/Parcel, Triết future Hub→Courier consumer; Spec013 approval decision; no fake transfer receipts.
- **OUTBOX (phải gửi/nhận ACK):** Nam `B2A-S2/S3-EVENTS` phần S2 preview hoặc ready; Triết S3 Hub/Dispatch contract update và expected timing.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] S2 near-pass gap list theo G0–G7 và critical tests.
- [ ] Spec013 status approved/blocked có refs, technical source owner rõ.
- [ ] Tất cả state sealed/custody tách biệt trong API/UI.
- [ ] Consumers nhận packet sớm, không phải đợi S2 full acceptance mới hỏi schema.

**RISK trigger / action:** RED nếu Spec013 chưa thể duyệt/khởi động trước 03/12; ảnh hưởng S3 04/12.  
**End-of-day:** ghi `T4 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t5-0312"></a>
### T5 — 03/12/2026 | S2 Full-Stack acceptance; Transfer vertical

**Slice liên quan:** S2 target PASS 03/12 + S3 first.  
**Goal hôm nay:** S2 Full-Stack acceptance; Transfer vertical.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **B-S2-01 / B-S2-06** — Đóng checklist S2 G0–G6: Personal/Business accepted parcels → Inventory → Sort → Draft → Seal trên Ops UI+HTTPS+PG18, wrong site/route/duplicate/stale/race/rollback.
- [ ] **B-S2-05** — Gửi Nam `B2A-S2/S3-EVENTS` hiện có và nhận consumer ACK; nhận Triết DispatchEligibility contract ACK.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **B-S3-01 / B-S3-02 / B-S3-03** — Khi Spec013 approved: Sender Handover → Transport custody → IN_TRANSIT → first Hub receiving/scans/discrepancy; UI and PG18 test vertical.
- [ ] **B-S2-05** — Nếu feature UI thiếu thì sửa theo source/authority; không chỉ báo API PASS.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **B-S4-01** — Implement/verify read-only DispatchEligibility metadata and negative tests; chưa claim parcel ready nếu chưa có Hub receive.
- [ ] **B-S6-01** — Inventory holds/discrepancy source-first test plan theo policy.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Spec012 approval + S1 source; Nam S2 consumer requirements and Triết readiness expectations.
- **OUTBOX (phải gửi/nhận ACK):** S2 `SLICE_E2E_PASS` packet → Nam/Co-Owners chỉ nếu G0–G6 + consumer ACK; S3 Transfer contract/first evidence → Triết early.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] S2 Full-Stack target 03/12 có source, UI browser run, PG18, security/race, actor/tenant, reviewer ACK.
- [ ] Seal not transfer/custody enforced.
- [ ] Nam read consumer ACK hoặc blocker.
- [ ] S3 vertical status và risk 04/12 thông báo.

**RISK trigger / action:** RED nếu S2 chưa PASS ngày 03/12; dời kỳ vọng S3/S4 bằng risk report, không tự sửa deadline.  
**End-of-day:** ghi `T5 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t6-0412"></a>
### T6 — 04/12/2026 | S3 Transfer/Hub receiving Full-Stack; handoff Triết

**Slice liên quan:** S3 target PASS 04/12.  
**Goal hôm nay:** S3 Transfer/Hub receiving Full-Stack; handoff Triết.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **B-S3-04 / B-S3-05 / B-S4-01** — Giao Triết `B2C-S4-DISPATCH-READY` genuine Hub parcel eligibility: actual site/holder/Parcel set, route/version, supported error/stale, run IDs. Tách CONTRACT và EVIDENCE.
- [ ] **B-S3-01 / B-S3-03** — Gửi Nam actual Hub transfer/received event references cho tracking; consumer ACK.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **B-S3-01 / B-S3-02 / B-S3-03 / B-S3-04** — Ops Web sender manifest handover → transport custody → Hub incoming queue/exact scan/discrepancy/confirm; PostgreSQL18 current holder và history.
- [ ] **B-S3-05 / B-S3-06** — Wrong destination/actor/partial receive, stale, replay, race, rollback; READY_FOR_DISPATCH chỉ sau real Hub receipt.
- [ ] **B-S4-02 / B-S4-03** — Prepare approved Hub→Courier physical release / receipt with Triết, one custody writer per transaction.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **B-S5-01 / B-S5-02 / B-S5-03** — Station Pickup Receiving implementation phần không đòi Triết collected proof, nếu approved.
- [ ] **B-S7-01** — Network immutable facts/reader contract cho Nam Finance.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Spec013 approved, S2 Sealed actual manifest, Triết courier acceptance contract. Nếu chưa đủ, nêu exact blocker.
- **OUTBOX (phải gửi/nhận ACK):** `B2A-S2/S3-EVENTS` actual Hub → Nam; `B2C-S4-DISPATCH-READY` `EVIDENCE_READY` → Triết sau real Hub receipt.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] S3 source end-to-end Transit→Hub đúng physical actors, Ops UI+HTTPS+PG18.
- [ ] Hub discrepancies không bị auto closed; no teleport
- [ ] Nam/Triết đã ACK source revision hoặc báo consumer fail cụ thể.
- [ ] S3 target PASS/PARTIAL/RED có run IDs.

**RISK trigger / action:** RED nếu không có genuine Hub receiving ngày 04/12; Triết không được đánh S4 Delivered.  
**End-of-day:** ghi `T6 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t7-0512"></a>
### T7 — 05/12/2026 | Hub→Courier release, Pickup Station và Finance facts

**Slice liên quan:** S4 upstream + S5 receiver + S7 facts.  
**Goal hôm nay:** Hub→Courier release, Pickup Station và Finance facts.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **B-S4-02 / B-S4-03** — Cùng Triết complete physical Hub→Courier release exact parcels; gửi receipt/custody version, check wrong courier/stale/double release/rollback.
- [ ] **B-S7-01 / B-S7-02** — Gửi Nam `B2A-S7-NETWORK-FACTS` accepted/transfer/received/handover readonly refs, no money claims.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **B-S5-01 / B-S5-02** — Theo approved contract: Ops Station Courier Pickup receive UI/scan/compare/ACK, current holder Courier→Station, converge vào Inventory S2; chưa có proof thì chỉ contract tests.
- [ ] **B-S4-01 / B-S4-02** — Hub eligible queues, handover browser UI real source/PG18.
- [ ] **B-S5-03** — Negative fake/drop-off bypass, duplicate partial, wrong Station, rollback tests.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **B-S6-01 / B-S6-04** — Exception hold/discrepancy UI and claim-proof reader trong phần đã approved.
- [ ] **B-S7-02** — Audit authenticity and privacy of network finance facts.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Triết Courier assignment/acceptance fields và C2B Pickup contract; Nam customer canonical parcel/source.
- **OUTBOX (phải gửi/nhận ACK):** `B2C-S4-DISPATCH-READY` final release receipt → Triết, `B2A-S7-NETWORK-FACTS` → Nam, Station Pickup receiving consumer contract → Triết.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Hub→Courier release acknowledged Triết, no duplicate holder.
- [ ] Nam ACK network evidence reader/metadata hoặc blocker.
- [ ] Station Pickup UI+Backend+PG18 status rõ không fake accept.
- [ ] S4 upstream gate verified trước S4 Full-Stack target 05/12.

**RISK trigger / action:** RED nếu Triết thiếu physical handover trước S4 nghiệm thu; AMBER nếu S5 Station Receiving chưa có source.  
**End-of-day:** ghi `T7 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t8-0612"></a>
### T8 — 06/12/2026 | S5/S6 network completion và 4-journey rehearsal

**Slice liên quan:** S5/S6 target 06/12.  
**Goal hôm nay:** S5/S6 network completion và 4-journey rehearsal.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **B-S5-02 / B-S5-03** — Nhận `C2B-S5-PICKUP-HANDOVER`: Courier collected exact Parcel IDs/custody → Station scans/ACK → Inventory, cho cả Personal+Business.
- [ ] **B-S6-02 / B-S6-03** — Nhận `C2B-S6-RETURN-HANDOVER`, verify reverse custody/return routing, không tự mark RETURNED từ status.
- [ ] **B-S8-01** — Tham gia `TEAM-S8-REHEARSAL` đủ 4 journeys, network evidence same SHA.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **B-S6-01 / B-S6-04** — Ops discrepancy/hold/return UI, admin role/site deny, immutable audit, no compensation decisions.
- [ ] **B-S5-01 / B-S5-03** — Full PG18 idempotency/replay/race/wrong actor/site for Station Pickup handover.
- [ ] **B-S8-02** — Verify Parcel physical custody consistency for each journey.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **B-S3-04** — Hub receive mismatch/partial regression suite.
- [ ] **B-S7-02** — Event scope/Finance reader negative privacy tests.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Triết actual C2B pickup and return proofs, Nam two owner Bookings/Pickup Requests, approved reverse policy.
- **OUTBOX (phải gửi/nhận ACK):** Station Pickup ACK + network return facts → Triết/Nam; `TEAM-S8-REHEARSAL` status/risks to all.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Personal/Business Pickup reaches correct Station inventory via actual Courier proof.
- [ ] Return has reverse custody events with right holders/ACL and negative tests.
- [ ] Four journeys show network chain no missing events.
- [ ] S5/S6 FULL_STACK_PASS only with joint actor evidence and ACK; otherwise PARTIAL/RED.

**RISK trigger / action:** RED nếu Pickup Station hoặc Reverse custody thiếu thật vào 06/12; ảnh hưởng S8.  
**End-of-day:** ghi `T8 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t9-0712"></a>
### T9 — 07/12/2026 | Final Network regression & signed Co-Owner checkpoint

**Slice liên quan:** S8 final.  
**Goal hôm nay:** Final Network regression & signed Co-Owner checkpoint.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **B-S8-01 / B-S8-04** — Lock same integrated SHA, cung cấp signed physical chain evidence cho 4 journeys và consumer ACK Nam/Triết; verify Branch/Compose/test environment.
- [ ] **B-S8-02** — Run negative custody/accessibility scope for wrong site/role, missing/hijacked parcel, concurrent movement.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **B-S8-01 / B-S8-02 / B-S8-03** — Real Ops UI Station→Inventory→Manifest→Transfer→Hub→Courier release và Pickup→Station cùng PG18 run refs; reverse/return exception chain, owners Personal/Business.
- [ ] **B-S8-04** — Nghiệm thu Network portion, owner/security/migration checksums, audit/receipt and residual risk.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **B-S8-03** — Only approved critical-path bug fix/retest, no new Spec012 unapproved extras.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Nam test Booking/Pickup owner, Triết Courier POD/return evidence, `TEAM-S8-REVALIDATION` exact revision.
- **OUTBOX (phải gửi/nhận ACK):** Hoàng signed Network readiness → Nam/Triết; join `TEAM-S8-SIGNOFF` → `TEAM-V1-GO-NOGO` unanimous.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Physical chain exactly-one-current-holder per Parcel, no phantom scan/teleport.
- [ ] Actor Ops UI + HTTPS+PG18 evidence and negative/replay/race on final SHA.
- [ ] Hoàng signoff includes actual limitations and risk.
- [ ] GO only with Nam+Triết signoff and all mandatory gates PASS.

**RISK trigger / action:** NO-GO nếu mandatory network custody, privacy or required signoff missing.  
**End-of-day:** ghi `T9 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

## 2. LỊCH MỐC TOÀN NHÓM (để kiểm tra người còn lại)

| Ngày | Milestone phải đánh giá cuối ngày | Người ảnh hưởng chính |
|---|---|---|
| 29/11 T1 | S1 handoff/source/develop status; Spec012 review; Courier source audit | Cả ba |
| 30/11 T2 | S1 clean-clone regression **nếu baseline ready**; Pickup & Dispatch contracts | Nam → Triết; Hoàng → Triết |
| 01/12 T3 | S2 first inventory→manifest source vertical; Courier/Dispatcher foundations | Hoàng; Triết |
| 02/12 T4 | Nam Pickup source/EVIDENCE; S2 Manifest hardening; S3/S4 early integration | Nam → Triết; Hoàng |
| 03/12 T5 | **S2 Full-Stack target** + Nam tracking ACK + S3 vertical | Hoàng → Nam |
| 04/12 T6 | **S3 Full-Stack target**, Hub/Dispatch eligibility EVIDENCE | Hoàng → Triết/Nam |
| 05/12 T7 | **S4 Full-Stack target**, actual POD/fee facts; pickup station ready | Triết → Nam; Hoàng |
| 06/12 T8 | **S5/S6/S7 Full-Stack targets**, rehearsal four journeys | Cả ba |
| 07/12 T9 | **S8 final 4 journeys same SHA + unanimous GO/NO-GO** | Cả ba |


**Rule:** Ngày mục tiêu trong bảng là *forecast*, không phải tự động PASS. Nếu một mắt xích critical path S2→S3→S4 fail, cả ba phải điều chỉnh risk/recovery trên checkpoint chung, không tự đổi release date hoặc định nghĩa Full-Stack.

## 3. TỔNG HỢP GIAO/NHẬN VÀ GIAO THỨC ACK

## Giao thức giao/nhận để hai Codex khác KHÔNG PHẢI CHỜ

| Handoff | Nhà cung cấp → Người nhận | Nội dung tối thiểu / thời điểm |
|---|---|---|
| `A2B-S1-BOOKED-CARGO` | Nam → Hoàng | Canonical booked Shipment/Parcel/owner/CarrierCargo và approved read port, SHA/tests; T1 (29/11) |
| `B2A-S1-ACCEPTED-EVENT` | Hoàng → Nam | Actual accepted/custody/tracking read + S1 evidence; T1 |
| `A2C-S5-PICKUP-REQUEST` | Nam → Triết | CONTRACT cuối T2; Source/Evidence lúc đủ khả năng T4 (02/12) |
| `B2C-S4-DISPATCH-READY` | Hoàng → Triết | Eligibility CONTRACT T2; real Hub custody EVIDENCE T6 (04/12) |
| `B2A-S2/S3-EVENTS` | Hoàng → Nam | S2 subset T5, genuine Hub T6 |
| `C2A-S4-POD-FACTS` | Triết → Nam | POD proof/ref/owner access từ actual delivery; T7 (05/12) |
| `B2A-S7-NETWORK-FACTS` | Hoàng → Nam | Event IDs/receipts/custody, no payment fiction; T7 |
| `C2A-S7-FINANCE-EVIDENCE` | Triết → Nam | Courier event/proof fee-trigger refs, not paid; T7 |
| `C2B-S5-PICKUP-HANDOVER` | Triết → Hoàng | Sender→Courier actual scan/custody → Station ACK; T7–T8 |
| `C2B-S6-RETURN-HANDOVER` | Triết → Hoàng | Courier→Hub/Station reverse handover event, holder/version/receipt; T8 |
| `TEAM-S8-REHEARSAL / REVALIDATION / SIGNOFF` | Cả ba | 4 journeys on same SHA, consumer ACKs, T8/T9 |

**Nội dung packet mẫu (copy để gửi qua PR/Jira/nhóm, không giả gửi):**

```text
HANDOFF_ID: <canonical ID>
FROM / TO: <name → name>
SLICE / TASK_IDS: <Sx + member task IDs>
LEVEL: <CONTRACT_READY | INTEGRATION_READY | EVIDENCE_READY>
CONTRACT_REF + APPROVAL: <file/version/approved vs proposed>
PRODUCER_BRANCH / SOURCE_SHA: <exact revision>
API_DTO_EVENT + OWNER/ACL: <documented public contract, no private SQL>
REAL_TEST_IDS / UI_PATH / DB_EVIDENCE: <run IDs or N/A with reason>
CURRENT_CUSTODY/FINANCE FACTS: <only observed facts>
CONSUMER_TEST: <what receiver must run>
CODE_WRITER_LOCK / CHANGED_PATHS: <who can edit>
BLOCKER / NEXT_INDEPENDENT_TASK: <exact>
RECEIVER_ACK: <ACK | REQUEST_CHANGES | WAITING, who, which source SHA>
```

**ACK hợp lệ** = người nhận thực sự xem source/contract ở revision nêu trong packet và chạy consumer smoke/contract test nếu level yêu cầu. Tin nhắn “xong rồi” hoặc chỉ gửi link không tự tạo `G5 PASS`.

### Phân loại trạng thái cuối ngày

- **GREEN:** các dependency cần hôm nay đã tới/ACK, task quan trọng có source/tests đúng kế hoạch; không có hard gate trễ.
- **AMBER:** còn approval/handoff quan trọng trong 1–2 ngày, nhưng có P2 thật sự độc lập và phương án khắc phục.
- **RED:** đã tới deadline của một hard gate mà thiếu Full-Stack evidence hoặc upstream khiến đường găng S2→S3→S4→S8 không thể khép.
- `PASS` chỉ cho bằng chứng; `PARTIAL`, `WAITING_FOR_HANDOFF`, `BLOCKED_APPROVAL`, `RESOURCE_BLOCKED` là trạng thái hợp lệ, không bị thay đổi để trông đúng lịch.


## 4. TEMPLATE DAILY CHECKPOINT (điền mỗi ngày và gửi cả nhóm)

```yaml
DATE: YYYY-MM-DD
TEAM_DAY: T#
ROLE_ID: <V1-A|V1-B|V1-C>
GIT:
  workspace: <root|worktree path>
  branch: <exact>
  source_sha: <exact>
  origin_develop_sha: <exact or NOT_VERIFIED>
  dirty_wip: <count, preserved>
P0:
  - task_id: <...>
    state: <PASS|PARTIAL|BLOCKED_APPROVAL|WAITING_FOR_HANDOFF>
    evidence: <source path + test run ID + approval ref>
P1:
  - task_id: <...>
    ui_actor_and_route: <...|N/A+reason>
    backend_api: <...>
    pg18_run_id: <...>
    security_negative_race_rollback: <...>
    state: <FEATURE_FULL_STACK_PASS|PARTIAL|BLOCKED>
P2:
  - task_id: <...>
    result: <...>
GATES:
  G0: <PASS|FAIL|N/A+reason>
  G1: <PASS|FAIL|N/A+reason>
  G2: <PASS|FAIL|N/A+reason>
  G3: <PASS|FAIL|N/A+reason>
  G4: <PASS|FAIL|N/A+reason>
  G5: <PASS|FAIL|N/A+reason>
  G6: <PASS|FAIL|N/A+reason>
  G7: <PASS|FAIL|NOT_YET_DUE>
HANDOFF_SENT: [<id, level, source_sha, receiver_ACK>]
HANDOFF_RECEIVED: [<id, source_sha, contract_test, ACK>]
BLOCKERS: [<exact approval/dependency/contract/security/release>]
NEXT_INDEPENDENT_TASK: <ID + what can proceed safely>
MILESTONE_RISK: <GREEN|AMBER|RED and why>
NEXT_DAY_P0: <IDs and deliverables>
NOT_CLAIMED: <features/evidence not actually done>
```

## Prompt dùng hằng ngày cho Codex (copy nguyên khối)

### Prompt OPEN / BẮT ĐẦU NGÀY

```text
MỤC 5 — ARGOPOST V1.6 DAILY START
Tôi là Hoàng, Co-Owner V1-B. Hôm nay ngày hiện tại theo giờ Việt Nam (hoặc ngày/T# tôi chỉ định trong tin nhắn); kiểm chứng với lịch (T# theo 29/11–07/12).
Đọc TOÀN BỘ file daily này, assignment V1.6 gốc, Calendar V1.6, AGENTS.md, North Stars, approved contracts và Git/source/test thật.
1) Báo Source-first preflight: root vs clean baseline checkout, branch/HEAD, dirty WIP, exact origin/develop SHA, Docker/PG18 status, last evidence, current CODE_WRITER locks.
2) Xác định hàng T# đúng ngày, phân loại P0/P1/P2 và ưu tiên P0 unblocker; làm 1 runtime task + 1 contract/audit/test plan.
3) Kiểm tra V.2 dependencies trước khi code; nếu cần bên khác, tạo DEPENDENCY_NOTICE để tôi chuyển, không tự claim đã gửi; nếu blocked, chuyển P2.
4) Chỉ IMPLEMENT phần đã approved; không chạy migrations/ACL/Payment/Proof policy khi thiếu review; giữ S1 SOURCE/TEST PASS và phân biệt develop baseline status.
5) Sau implement chạy UI/HTTPS/PG18/auth/negative tests phù hợp; giao packet khi đạt đúng level, yêu cầu consumer ACK.
BẮT ĐẦU bằng read-only audit và chọn smallest actionable approved task; không dừng ở planning.
Trả: TASK_ID | PLAN | ACTUAL | SOURCE_SHA | APPROVAL | CODE_WRITER | UI/API/PG18 TEST_RUNS | HANDOFF/ACK | BLOCKER | NEXT_INDEPENDENT_TASK | RISK.
```

### Prompt CONTINUE / TIẾP TỤC (khi Codex ngắt phiên)

```text
MỤC 5 — ARGOPOST V1.6 CONTINUE
Tôi là Hoàng (V1-B). Đọc file daily của tôi ở ngày hiện tại, last checkpoint, V.1–V.3 và VI handoffs.
So sánh source revision/test evidence mới nhất trước khi thực thi; phân biệt đã có source, đã có test, đã có ACK và còn thiếu.
Tiếp tục task P0/P1 còn thiếu nhỏ nhất có authority. Nếu dependency không sẵn, tạo thông báo và chuyển P2 độc lập. Không redo S1 đã PASS, không fake E2E, không sửa người khác đang lock.
Trả sau code: TASK_ID | CHANGED_PATHS | EXACT_SHA | TESTS PASS/FAIL | HANDOFF_LEVEL/CONSUMER_ACK | G0-G7 | BLOCKER | NEXT_TASK.
```

### Prompt CLOSE / NGHIỆM THU CUỐI NGÀY

```text
MỤC 5 — ARGOPOST V1.6 DAILY CLOSE
Tôi là Hoàng (V1-B); hôm nay ngày hiện tại theo giờ Việt Nam (hoặc ngày/T# tôi chỉ định trong tin nhắn); kiểm chứng với lịch/T#.
Dừng mở rộng scope; so sánh hàng T# trong file daily với thực tế HEAD/code/tests/approval/handoffs.
1) Checklist P0/P1/P2: PASS/PARTIAL/BLOCKED theo từng TASK_ID, nguồn đã reuse và gap chưa xong.
2) G0–G7 của chức năng/Slice tương ứng: đánh dấu PASS/N/A(reason)/BLOCKED và đưa source SHA, test run IDs thật, actor UI, API, PG18, security/race/rollback, consumer ACK.
3) Các packet phải gửi/nhận: ID, contract vs integration vs evidence, producer/consumer SHA, ACK/REQUEST_CHANGES.
4) Mốc ngày mai và tác động tới 03/12 S2, 04/12 S3, 05/12 S4, 06/12 S5/S6/S7, 07/12 S8.
5) Trả DAILY_CHECKPOINT ngắn, có thể gửi 2 Co-Owners; GREEN/AMBER/RED có lý do và một NEXT_INDEPENDENT_TASK.
Không declare Slice/Team PASS khi chưa đủ hard gates.
```


## 5. DANH MỤC TASK GỐC CỦA ROLE — tra ngay khi cần chi tiết kỹ thuật

**Trích từ mục V.1 của assignment V1.6 cùng role** để file này đủ nội dung khi cần tra cứu Task ID. Nếu bản repo cập nhật mới hơn, so sánh chứ không tự ghi đè quyền/contract.

### V.1. Nhiệm vụ từng Slice

#### S1 — OWNER-NEUTRAL STATION ACCEPTANCE (B-S1-01 → B-S1-07)

- [ ] **B-S1-01 / audit:** Reuse original NWS PERSONAL Station Intake/OPS admission/exact scan/custody/receipt. So sánh current source với PASS evidence, không fork engine hoặc đánh đồng unit tests với Business E2E.
- [ ] **B-S1-02 / Business eligibility:** Sau đúng BIA-V1 approval, sử dụng Merchant `PilotCoverage` (A-owned) và Orders `CarrierCargo` (A-owned) để chọn BUSINESS canonical owner; Staff phải có genuine current Ops, `SITE_READ + STATION_INTAKE` đúng origin. Policy `BR13-BUSINESS-INTAKE-01` với ACTIVE Org/facility được phép; `UNPAID` phải qua Finance exact obligation reader, không tự allow từ Personal exception.
- [ ] **B-S1-03 / scan & acceptance:** Implement shared owner-neutral scans for exact Parcel set; 1–5 Parcels theo approved pilot; atomic ACCEPT, matching site/operator/cargo, exact copies custody/tracking/audit/receipt; duplicate accept/replay trả cùng kết quả, concurrent actors không sinh double custody.
- [ ] **B-S1-04 / OPS HTTP:** V1 Personal unchanged; V2 opt-in scoped endpoints theo BIA contract, không đổi response cho legacy clients, không expose Merchant PII cho OPS hoặc cho Customer public.
- [ ] **B-S1-05 / DB completeness:** Hợp tác Nam (Orders function owner) cho `BIA-DB-GUARD-01`: Hoàng chỉ là writer của **Dispatch-owned** `dispatch.require_complete_pilot_custody`; Orders-owned `orders.require_complete_pilot_tracking` là Nam/domain owner. Cross-private reads vào Orders/Dispatch audit/receipt **chỉ** sau exact approval + automatic security review, `SECURITY INVOKER`/owner/signature/ACL giữ nguyên. Không nới `SELECT`, không workaround review, reject DML forged events.
- [ ] **B-S1-06 / migration:** Hoàng kiểm chứng V48/ownership FKs/checks/historical preservation; phối hợp Nam sửa Merchant review-comment owner đúng domain; không edit V46; kiểm thử PostgreSQL18 cold start + populated upgrade + owners/ACL/checksum.
- [ ] **B-S1-07 / business HTTPS:** Cùng Nam chạy Business independent approval → Org activation → operator shipping config → Business Booking 2 Parcels → dedicated OPS login → 2 scans → atomic acceptance → Parcel custody/1 Shipment event/2 Parcel events/receipt/audit → Merchant AT_STATION. Negative: wrong site/org/facility/audience/operator, finance mismatch, stale createdAt, absent parcel, duplicate/race/revocation, forced late rollback.

**PASS khi:** `V1-S1-P` + `V1-S1-B` genuine HTTPS/PG18 PASS **và** DB completeness, ownership catalog, architecture gates PASS. Nam có customer reads. Nếu Business E2E chưa chạy hoặc guard còn BLOCKED → `PARTIAL`, không đổi status bằng JSON fixture.

#### S2 — INVENTORY, SORTING, MANIFEST (B-S2-01 → B-S2-06)

**Required prior:** Spec012 bounded API/schema/permission/state contract **được phê duyệt trước runtime code**. Tái sử dụng accepted custody + immutable Orders Parcel IDs; không tạo inventory source of truth thứ hai.

- [ ] **B-S2-01 / inventory:** Current physical holder/location projection từ accepted/movement/custody facts, scope theo Station/Hub và quyền staff; tách kiện available, allocated, in-transfer, exception; query theo actual location, no client-supplied override.
- [ ] **B-S2-02 / sort decisions:** Authenticated worker tạo/version sort decision từ route/service/address policy approved; invalidate stale decision khi upstream policy/version thực sự thay đổi, nhưng không rewrite historical Booking; re-sort phải có reason/audit.
- [ ] **B-S2-03 / manifest draft:** Chọn exact Parcel set đang tại site và đủ điều kiện, tuyến/destination và trạng thái hợp lệ; manifest ID, lifecycle `DRAFT → SEALED → HANDOVER_ELIGIBLE` theo approved spec, audit actor/time/version; không mix wrong org/site/route or foreign Parcel.
- [ ] **B-S2-04 / seal & concurrency:** No duplicate parcel allocation across open manifests, optimistic version/idempotency/replay; seal validate exact set, count, weight nếu nguồn verified; **Seal ≠ movement ≠ custody transfer**.
- [ ] **B-S2-05 / Ops UI:** Inventory search, scan/sort, manifest list/draft/seal và error/empty/loading states theo staff site RBAC; không hiển thị quyền sửa finance, không dùng fixture cho E2E claims.
- [ ] **B-S2-06 / PG18 gates:** Personal+Business 2 parcels cùng policy nhưng owners riêng; missing/duplicate/foreign/cross-site/mismatched route/revoked staff/stale version/races/rollback; Manifest remains correct even if scan partial/failure; evidence audit.

**PASS khi:** genuine accepted parcels → location inventory → correct sort decision → exact sealed Manifest; no double inclusion/phantom custody. Handoff `B2C-S4-DISPATCH-READY` để Triết chỉ nhận kiện đã ở điểm phát hợp lệ.

#### S3 — TRANSFER & HUB RECEIVING (B-S3-01 → B-S3-06)

**Required prior:** Spec013 authorized contract; S2 sealed Manifest; current holder valid. `Transfer` không được suy luận từ route config hay Merchant packing PDF.

- [ ] **B-S3-01:** Tạo Transfer/Manifest Handover với valid sender role, exact sealed parcels, destination Hub/site, explicit acceptance custody by transport actor theo approved policy.
- [ ] **B-S3-02:** Ghi `IN_TRANSIT` chỉ sau bằng chứng handover; không ghi trạng thái trên Booking snapshot; source event/holder thay đổi một lần/transaction.
- [ ] **B-S3-03:** Hub receiving worker scan thực tế; đối chiếu expected vs scanned: đủ/thừa/thiếu/sai kiện, partial arrival và discrepancy record; không âm thầm complete toàn bộ Manifest.
- [ ] **B-S3-04:** Confirm receiving theo authorized receiver; cập nhật custody current holder/location đúng từng parcel; reject wrong destination/site/actor, duplicate receive, stale manifest.
- [ ] **B-S3-05:** Destination sorting nếu cần, publish `READY_FOR_DISPATCH` event/port với IDs/holder/site/owner/version; Triết không được tiếp cận parcel nếu chưa nhận hợp lệ.
- [ ] **B-S3-06:** Negative rollback/replay/concurrent sender/receiver/stale handover; receipt/audit reconciliation, checksum/history preservation; H2/fixture không thay PG18.

**PASS khi:** mỗi parcel đi qua sender→transport→Hub receiver có đúng một holder hiện tại, audit/tracking, matched count hoặc discrepancy rõ. No teleport.

#### S4 — FINAL HUB RELEASE TO DISPATCH (B-S4-01 → B-S4-03)

- [ ] **B-S4-01:** Chốt readonly `DispatchEligibility` for Triết: current Hub/location, actual parcel set, route/attempt eligibility, current holder/custody version, Ops site authority.
- [ ] **B-S4-02:** Cung cấp handover command/receipt giữa Hub và Courier theo approved Spec014; Hoàng xử lý release inventory, **Triết** xử lý Courier acceptance/task; không viết Triết DeliveryRun.
- [ ] **B-S4-03:** Negative parcel already moved/held/returned, wrong Courier, duplicate handover, rollback, no cross-tenant data.

**PASS khi:** Triết có thể nhận đúng parcels đã ở Hub đích bằng event bàn giao hợp lệ; không còn kiện phantom trong inventory.

#### S5 — PICKUP TO STATION HANDOVER (B-S5-01 → B-S5-03)

- [ ] **B-S5-01:** Định nghĩa Station receiving từ Courier Pickup được Triết xác nhận, có custody trước khi vào Station; tránh ghi nhận như Customer tự Drop-off hay nhận hai lần cùng Parcel.
- [ ] **B-S5-02:** Kiểm tra Courier source evidence, exact Shipment/Parcel, site, prior holder, assignment validity; qua approved command bàn giao trách nhiệm về Station; trạng thái sau handover hội tụ về cùng inventory/sort flow S2.
- [ ] **B-S5-03:** Test Personal/Business Pickup: Courier picked scan → Station receiving → inventory; reject fake/drop-off bypass, wrong Station, missing pickup event, duplicate/replay/partial parcel, rollback.

**PASS khi:** pickup chain custody Sender→Courier→Station→Hub hợp lệ, không có source-of-truth thứ hai.

#### S6 — NETWORK EXCEPTIONS / REVERSE LOGISTICS (B-S6-01 → B-S6-04)

- [ ] **B-S6-01:** Xử lý Manifest discrepancy, missing/extra parcel, unsafe/hold inventory, quarantine với reason/evidence; không tự đánh dấu hàng mất/bồi thường.
- [ ] **B-S6-02:** Khi Triết trả hàng/failed attempt, có approved reverse manifest/transfer/site receive và current-holder transitions; không tạo đường tắt `RETURNED` từ một status-only API.
- [ ] **B-S6-03:** Prevent duplicate return or cross-route transfers; retry/return handoff must match exact owner/parcel/site/custody.
- [ ] **B-S6-04:** CSKH access limited to approved evidence reader; read event for claims, no physical exception from CSKH ticket text.

**PASS khi:** one physical discrepancy and one failed-delivery return traceable through Hub/Station and final owner-return evidence, all rollback/replay/negative gates PASS.

#### S7 — PROVIDE AUDITABLE FACTS, NOT MONEY (B-S7-01 → B-S7-02)

- [ ] **B-S7-01:** Public readonly event IDs (acceptance, handover, transfer, receiving, return) with organization-safe/Personal-safe metadata to Nam Finance, preserving historical invariants.
- [ ] **B-S7-02:** Prove event authenticity/custody chain and transaction reference; no Finance table DML, no fake collection/COD/paid status.

**PASS khi:** Nam reconciliation can link to actual operational event without direct private read; mismatched event/Shipment/owner denied.

#### S8 — NETWORK END-TO-END GATES (B-S8-01 → B-S8-04)

- [ ] **B-S8-01:** Run physical chain for `V1-E2E-P-DROP/B-DROP/P-PICK/B-PICK` with genuine acceptance, inventory, exact Manifest, transfer, Hub receiving and dispatch handover.
- [ ] **B-S8-02:** Inject wrong site/actor, two-actor races, duplicate parcel, source mismatch, manifest missing, partial Hub receive, reversal/return, late failure; validate transaction rollback and single current holder.
- [ ] **B-S8-03:** Provide PG18 catalog/ACL, migration checksums/forward upgrade and architecture boundary evidence with sanitized logs.
- [ ] **B-S8-04:** Hand off signed network readiness to Nam/Triết, specify exclusions/unsupported route exceptions.

**PASS khi:** 4 E2E show exactly-one-holder and no event forgery across Station/Hub/reverse; no S8 final approval without Nam/Triết signoffs.

---
**SƠ ĐỒ CÔNG VIỆC V1:** Nam Booking/Pickup Request → Hoàng Station/Inventory/Manifest/Hub → Triết Courier/Delivery; ở nhánh Pickup, Nam Request → Triết Collection → Hoàng Station → cùng chuỗi downstream. Ba Co-Owners quyết định GO/NO-GO trên **cùng integrated source revision**, không tự chứng nhận thay nhau.

