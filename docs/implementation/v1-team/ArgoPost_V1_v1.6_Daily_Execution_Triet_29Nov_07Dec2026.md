# ARGOPOST V1.6 — DAILY EXECUTION PLAYBOOK / TRIẾT (V1-C)

> **Active schedule:** 29/11–07/12/2026 · 9 ngày (T1–T9), không quy định giờ cố định.  
> **Co-Owner:** Triết · **Domain:** Dispatch & Courier Delivery.  
> **Loại:** *Hướng dẫn thao tác hằng ngày bổ sung*, dựa trên 4 file V1.6. KHÔNG sửa Task ID, authority, hard gates hay mốc từ tài liệu gốc.  
> **Mục tiêu:** `V1_OPERATIONAL_E2E_ACCEPTED — SOURCE/TEST` vào 07/12 **nếu** tất cả gates thực sự PASS; nếu thiếu thì `PARTIAL/NO-GO`.

## BẢNG ĐIỀU KHIỂN — MỞ FILE NÀY LÀ THẤY VIỆC

**Việc Triết sở hữu:** Dispatcher Web, DeliveryRun/assignment, Courier Identity/Mobile, Pickup execution, Courier handover, Delivery Attempt/POD, failed/retry/return execution.  
**Ranh giới:** KHÔNG tạo Station Intake/Manifest/Hub inventory của Hoàng; không viết Booking/Pickup Request/Finance của Nam; không tự tạo Delivered/PAID/POD giả.

| T# | Ngày | Công việc/đích chính | Kiểm tra xong? | Status thực tế |
|---|---|---|---|---|
| [T1](#t1-2911) | 29/11/2026 | Audit Courier và yêu cầu Hub/Dispatch contract trước | ☐ | `CHƯA XÁC MINH` |
| [T2](#t2-3011) | 30/11/2026 | Chốt DispatchEligibility + Courier foundation | ☐ | `CHƯA XÁC MINH` |
| [T3](#t3-0112) | 01/12/2026 | Dispatcher Web + Mobile job vertical | ☐ | `CHƯA XÁC MINH` |
| [T4](#t4-0212) | 02/12/2026 | Consume Nam Pickup source và implement Attempt/POD flow | ☐ | `CHƯA XÁC MINH` |
| [T5](#t5-0312) | 03/12/2026 | Dispatcher/Courier full-stack core and Hub integration readiness | ☐ | `CHƯA XÁC MINH` |
| [T6](#t6-0412) | 04/12/2026 | Real Hub→Courier receive → Attempt/POD first E2E | ☐ | `CHƯA XÁC MINH` |
| [T7](#t7-0512) | 05/12/2026 | S4 Full-Stack PASS và POD/Finance facts bàn giao | ☐ | `CHƯA XÁC MINH` |
| [T8](#t8-0612) | 06/12/2026 | S5 Pickup, S6 Retry/Return và rehearsal | ☐ | `CHƯA XÁC MINH` |
| [T9](#t9-0712) | 07/12/2026 | Final Mobile/Dispatch E2E và Courier signoff | ☐ | `CHƯA XÁC MINH` |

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

### Đầu vào Triết phải chủ động kiểm tra
- Hoàng `B2C-S4-DISPATCH-READY`: CONTRACT sớm, real Hub physical proof sau; không gán Parcel chỉ vì Manifest sealed.
- Nam `A2C-S5-PICKUP-REQUEST`: CONTRACT rồi actual source, PERSONAL/BUSINESS auth và cancel semantics.
- Spec014/015/029/POD/Identity Courier và retry-return phải có đúng approved authority; Expo starter không tự thành Courier app PASS.
- Không dùng account Customer/Admin/OPS thay dedicated Courier identity.


## 1. LỊCH 9 NGÀY CHI TIẾT — CHỈ ĐỌC NGÀY CẦN LÀM

<a id="t1-2911"></a>
### T1 — 29/11/2026 | Audit Courier và yêu cầu Hub/Dispatch contract trước

**Slice liên quan:** S1 preparation + S4 preflight.  
**Goal hôm nay:** Audit Courier và yêu cầu Hub/Dispatch contract trước.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **C-S1-01 / C-S1-02** — Audit Courier Mobile Expo/auth/current Identity context, DeliveryRun interfaces, Spec014/015/029 approval state, existing tests; gửi Hoàng nhu cầu `DispatchEligibility`, exact Parcel set/holder/site/version.
- [ ] **C-S1-03** — Xác định source/worktree và integration writer; không edit Nam/Hoàng Station/V48/Workflow shared trong lúc baseline đang phát hành.
- [ ] **C-S4-01** — Đưa Hoàng bản field contract DeliveryRun preview/assignment, phân biệt CONTRACT_ONLY với genuine ready Hub evidence.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **C-S4-03** — Kiểm kê dedicated Courier login/session, Mobile app routes (login/list/detail/scan/attempt/POD/sync/error), emulator wiring thực tế; chỉ code auth nếu authority đã approved.
- [ ] **C-S4-09** — Build/mobile test smoke và denial plan, không dùng Expo starter để claim Delivered.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **C-S5-03** — Pickup UI map/list/accept design chỉ trong source được duyệt.
- [ ] **C-S4-06** — POD privacy/proof policy proposal gửi reviewer, không tự lưu ảnh/chữ ký nếu chưa approved.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Nam baseline/develop actual SHA; Hoàng S1 custody source/baseline readiness, existing Dispatch interface; dedicated Courier identity authority if approved.
- **OUTBOX (phải gửi/nhận ACK):** `B2C-S4-DISPATCH-READY` requirement message → Hoàng; `A2C-S5-PICKUP-REQUEST` fields request → Nam; Spec014/015/029 scope/approval gap register.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Có source-first inventory Courier/Dispatch và approved vs proposed spec list.
- [ ] Hoàng/Nam đã nhận fields request hoặc có notice chưa được gửi rõ ràng.
- [ ] Mobile build/navigation status và engine/core gaps đúng thực tế.
- [ ] Không có shared-source conflict/new physical events.

**RISK trigger / action:** AMBER nếu Dispatch contract chưa chốt hoặc courier identity/proof policy chưa approved; không chờ passively.  
**End-of-day:** ghi `T1 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t2-3011"></a>
### T2 — 30/11/2026 | Chốt DispatchEligibility + Courier foundation

**Slice liên quan:** S2 consumer + S4 Dispatch contract.  
**Goal hôm nay:** Chốt DispatchEligibility + Courier foundation.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **C-S2-01 / C-S2-02** — Chốt với Hoàng `B2C-S4-DISPATCH-READY`: holder/current Hub, Parcel exact-set, route/version/denial; nhận reviewed contract và producer field ACK. Không assign từ Manifest SEALED đơn thuần.
- [ ] **C-S4-01 / C-S4-02** — Đối chiếu Spec014 DeliveryRun/Assignment authority, chỉ code runtime trong approved boundary; security/identity right grant thiếu → BLOCKED_APPROVAL.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **C-S4-03** — Tạo/hoàn thiện Mobile foundation (screen/navigation/error/loading/session) và dedicated Courier actor flow được duyệt, emulator start/build.
- [ ] **C-S4-01 / C-S4-02** — DeliveryRun candidate/assignment domain API+PG18 sau approved scope; dispatcher Web skeleton và contract tests fail closed when not ready.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **C-S4-06** — POD proof/consent/storage/privacy bounded proposal (Spec015/029).
- [ ] **C-S5-01 / C-S5-03** — Pickup request DTO consumer và Mobile task list/test design chờ Nam contract.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Hoàng B2C contract version, Nam A2C Pickup DTO pre-notice, baseline/source writer statuses.
- **OUTBOX (phải gửi/nhận ACK):** B2C consumer ACK hoặc revision questions cho Hoàng; Mobile/DeliveryRun preliminary source and required approvals to team.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Contract DispatchEligibility fields + test deny stale/nonlocal reviewed.
- [ ] Mobile login/navigator app builds or exact blocker.
- [ ] Assignment API chưa mở rộng quyền trái contract; NO premature Courier evidence.
- [ ] Source writer locks tách shared Dispatch custody vs Triết DeliveryRun.

**RISK trigger / action:** RED nếu chưa có B2C contract để build S4 interface; vẫn tiếp tục Mobile/auth độc lập.  
**End-of-day:** ghi `T2 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t3-0112"></a>
### T3 — 01/12/2026 | Dispatcher Web + Mobile job vertical

**Slice liên quan:** S4 foundation + S5 interface.  
**Goal hôm nay:** Dispatcher Web + Mobile job vertical.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **C-S4-01 / C-S4-02** — Gửi Hoàng latest DeliveryRun assignment/candidate consume spec, khóa version/actor/stale fields; không cần đợi S3 physical ready để code contract-level.
- [ ] **C-S5-01** — Chốt Nam Pickup Request consumer fields và time/cancel/owner permission; nếu chưa approved gửi DEPENDENCY_NOTICE.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **C-S4-01 / C-S4-02 / C-S4-09** — Implement Dispatcher Web create/list/detail/assign + eligible Parcel read → HTTPS→PG18 under approved scope; candidate NOT_ELIGIBLE shown instead of assigning fake parcel.
- [ ] **C-S4-03** — Courier Mobile dedicated login/session, job list/detail/accept design with emulator UI, empty/loading/expired/revoked, refresh if approved.
- [ ] **C-S5-03** — Pickup Mobile task UI reusable component, không claim actual pickup.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **C-S4-05 / C-S4-06** — Attempt and POD API/DB negative/policy test design, capture approval requests.
- [ ] **C-S6-01** — Failed-delivery reasons/status UX contract.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Hoàng CONTRACT_READY DispatchEligibility, Nam Pickup contract approved or gap, Spec014 scope review.
- **OUTBOX (phải gửi/nhận ACK):** Hoàng Mobile/Courier acceptance field expectations; Nam planned POD scoped facts contract; integration source SHA when available.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Dispatcher Web basic authenticated workflow and tests, real assignment only for actual eligible Parcel.
- [ ] Mobile emulator UI real build/login or auth BLOCKED.
- [ ] No `DELIVERED`/POD evidence without valid Hub release.
- [ ] Any shared Interface changes have CODE_WRITER + reviewer.

**RISK trigger / action:** AMBER nếu S4 authorizations still pending; P2 tests/UI but no protected runtime.  
**End-of-day:** ghi `T3 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t4-0212"></a>
### T4 — 02/12/2026 | Consume Nam Pickup source và implement Attempt/POD flow

**Slice liên quan:** S5 consumer + S4 commands.  
**Goal hôm nay:** Consume Nam Pickup source và implement Attempt/POD flow.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **C-S5-01 / C-S5-02** — Nhận `A2C-S5-PICKUP-REQUEST` actual source + API/PG18 from Nam, run consumer contract and ACK (version, owner, cancellation, scope). Không tạo request riêng.
- [ ] **C-S3-01 / C-S3-02** — Đối chiếu Hub→Courier handover contract của Hoàng: writer network release vs writer Courier acceptance rõ ràng.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **C-S5-02 / C-S5-03** — Dispatcher pickup assignment/queue + Mobile pickup list/details/task acceptance; deny cancel/expired/wrong courier.
- [ ] **C-S4-05 / C-S4-06 / C-S4-08** — Backend Attempt/POD/failed reason commands và Mobile screens theo approved proof policy; actual POD chỉ khi Courier đã có physical custody, privacy/retention enforced.
- [ ] **C-S4-03** — Test session expiry/revocation and mobile error/retry states.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **C-S6-01 / C-S6-02** — Soạn retry/failure policy and negative matrix, không tự quyết max attempts.
- [ ] **C-S4-09** — Offline replay/idempotency test harness without fake success event.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Nam A2C contract + actual source; Hoàng Hub release contract; Spec015/029 proof policy/authority.
- **OUTBOX (phải gửi/nhận ACK):** Pickup consumer ACK → Nam; Hub handover contract questions → Hoàng; scoped POD reader field need → Nam.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Pickup consumer test on Nam source + SHA/ACK; blocked if request unavailable.
- [ ] Dispatcher/Mobile pickup task flows visible via real backend where approved.
- [ ] Attempt/POD security/negative tests pass at available level (not E2E without Hub).
- [ ] No fabricated Delivered or fake sender collection.

**RISK trigger / action:** RED if Nam A2C source missing after 02/12; escalate while continuing POD/Mobile independently.  
**End-of-day:** ghi `T4 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t5-0312"></a>
### T5 — 03/12/2026 | Dispatcher/Courier full-stack core and Hub integration readiness

**Slice liên quan:** S4 prep + S3 consumer.  
**Goal hôm nay:** Dispatcher/Courier full-stack core and Hub integration readiness.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **C-S3-01 / C-S3-02** — Cùng Hoàng rà actual Hub receiving availability, physical handover command and receipt; chạy contract tests, giữ EVIDENCE_PENDING trước 04/12 nếu Hub chưa ready.
- [ ] **C-S4-09** — Báo sớm exact bugs cần Hoàng source fix, không viết `dispatch.pilot_custody` private thay Hoàng.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **C-S4-01 / C-S4-02 / C-S4-03** — Dispatcher Web+Courier Mobile list/accept/navigation/session versioning, correct candidate/assignment+errors; PG18/HTTPS targeted tests.
- [ ] **C-S4-04 / C-S4-05 / C-S4-06** — Courier receive/attempt/POD source code/contract tests under approved scope; actual E2E vẫn đợi Hub evidence.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **C-S5-03 / C-S5-04 / C-S5-06** — Pickup Mobile scan/failure/reassign UI trong phần approved; test fake/duplicate scanning denied.
- [ ] **C-S7-01** — Immutable courier facts reader DTO/test plan cho Nam.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Hoàng B2C CONTRACT and subsequent Hub release evidence; Nam Pickup API and approved proof/access rules.
- **OUTBOX (phải gửi/nhận ACK):** Triết S4 `INTEGRATION_READY` subset → Hoàng/Nam with source SHA and test notes; cannot mark `EVIDENCE_READY` for physical Hub until actually accepted.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Dispatcher+Mobile current UI ↔ Backend/PG18 tested for approved foundation.
- [ ] Hub physical receipt status exact, no guess.
- [ ] S4 read/command auth, stale, replay tests and known gaps documented.
- [ ] Triết notifies Hoàng what is required by 04/12 for actual E2E.

**RISK trigger / action:** AMBER if Hub is on target, RED if S3 cannot provide real courier release on 04/12.  
**End-of-day:** ghi `T5 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t6-0412"></a>
### T6 — 04/12/2026 | Real Hub→Courier receive → Attempt/POD first E2E

**Slice liên quan:** S3 handover + S4 first actual.  
**Goal hôm nay:** Real Hub→Courier receive → Attempt/POD first E2E.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **C-S3-01 / C-S3-02 / C-S4-04** — Nhận Hoàng `B2C-S4-DISPATCH-READY` actual Parcel set with current Hub holder and physical release proof; Courier scans exact parcels and ACK versioned receipt. Reject wrong courier, duplicate, mismatch.
- [ ] **C-S4-06** — Chốt privacy/authorized POD proof method review và scoped facts consumer contract với Nam (POD refs, not public blob URL).

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **C-S4-05 / C-S4-06 / C-S4-07** — Courier Mobile actual Attempt→approved POD→Delivered only after physical custody, PG18 read-back. Partial Parcel delivery must not mark Shipment fully delivered.
- [ ] **C-S4-09** — Test wrong courier/site/recipient, stale/version, retry/offline idempotency, rollback, proof access denial.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **C-S6-01 / C-S6-04** — Delivery failed/return negative/race tests, no early Return state.
- [ ] **C-S5-01** — Pickup consumer regression + UI error states.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Hoàng S3 actual Hub receiving/custody + B2C evidence; Nam Customer POD reader expectations, approved proof method.
- **OUTBOX (phải gửi/nhận ACK):** POD scoped event/receipt reader contract notice → Nam; courier acceptance ACK → Hoàng. Distinguish `CONTRACT/INTEGRATION/EVIDENCE_READY`.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] One real Hub→Courier chain on current source SHA or explicit missing evidence.
- [ ] Attempt/POD never precedes actual courier custody.
- [ ] Mobile/emulator command ↔ HTTPS→PG18 plus privacy negative tests.
- [ ] S4 05/12 remaining defects/approval blockers prioritized.

**RISK trigger / action:** RED nếu không thể nhận actual Hub custody từ Hoàng ngày 04/12, kéo S4 target.  
**End-of-day:** ghi `T6 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t7-0512"></a>
### T7 — 05/12/2026 | S4 Full-Stack PASS và POD/Finance facts bàn giao

**Slice liên quan:** S4 target PASS 05/12.  
**Goal hôm nay:** S4 Full-Stack PASS và POD/Finance facts bàn giao.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **C-S4-04 / C-S4-07** — Đóng actual courier receiving, attempt, authorized POD, `DELIVERED` with genuine Hub→Courier custody; correct shipment aggregate and tracking consumer evidence.
- [ ] **C-S7-01 / C-S7-02** — Giao Nam `C2A-S4-POD-FACTS` và `C2A-S7-FINANCE-EVIDENCE`: immutable event refs, fee triggers (if approved), audit, no fake PAID/COD.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **C-S4-01 / C-S4-02 / C-S4-03 / C-S4-05 / C-S4-06 / C-S4-08 / C-S4-09** — Full Dispatcher Web → Courier Mobile emulator → Backend HTTPS → PG18 → read-back, status/errors/denials/race/offline retry + POD privacy; test both relevant owner types on Drop-off.
- [ ] **C-S4-08** — Failure reason and attempt history separate from successful Delivered, prep S6.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **C-S5-02 / C-S5-03 / C-S5-04** — Pickup assignment/mobile collection module if approved, source only until real request.
- [ ] **C-S6-02 / C-S6-03** — Reverse/return policy and handover test plan with Hoàng.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Hoàng real Hub release/eligible parcels, Nam reader contract and customer tracking ACK.
- **OUTBOX (phải gửi/nhận ACK):** `C2A-S4-POD-FACTS`, `C2A-S7-FINANCE-EVIDENCE` → Nam; actual courier custody receipt ACK → Hoàng; S4 ready packet → both.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] S4 `SLICE_E2E_PASS` only with real hub→courier→attempt→POD→delivered via Browser+Mobile+PG18.
- [ ] Both Personal/Business Drop-off cases where applicable; wrong actor, duplicate, stale, proof privacy tests.
- [ ] Nam consumer POD ACK; Hoàng physical handover ACK.
- [ ] If gap remains, state PARTIAL/RED and preserve raw evidence.

**RISK trigger / action:** RED if S4 cannot meet full-stack 05/12; avoid fake delivered screenshot success.  
**End-of-day:** ghi `T7 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t8-0612"></a>
### T8 — 06/12/2026 | S5 Pickup, S6 Retry/Return và rehearsal

**Slice liên quan:** S5/S6 target PASS 06/12.  
**Goal hôm nay:** S5 Pickup, S6 Retry/Return và rehearsal.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **C-S5-04 / C-S5-05 / C-S5-07** — Personal+Business actual Pickup Request → Dispatcher assignment → Courier Mobile scan Sender→Courier → `C2B-S5-PICKUP-HANDOVER` → Hoàng Station ACK; same S2–S4 engine.
- [ ] **C-S6-03** — Actual failed→return Courier→Hoàng reverse handover `C2B-S6-RETURN-HANDOVER` with current holder, version/actor/receipt.
- [ ] **C-S8-01** — Chạy `TEAM-S8-REHEARSAL` cùng Nam/Hoàng trên source SHA thống nhất.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **C-S5-01 / C-S5-02 / C-S5-03 / C-S5-06** — Pickup queue/assign/mobile task/scan/failed/cancel/retry UI+Backend+PG18, reject wrong account/org/courier/site and cancellation races.
- [ ] **C-S6-01 / C-S6-02 / C-S6-04 / C-S6-05** — Failed pickup/delivery, approved retry, reverse custody, immutable attempt history, race/replay/privacy proof reader; no premature RETURNED.
- [ ] **C-S8-01** — Rehearsal both Drop-off and Pickup with valid Mobile actors.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **C-S7-01 / C-S7-02** — Evidence reader/Claims metadata adapter + no COD/payment editor.
- [ ] **C-S8-04** — Mobile offline retry/privacy/negative regression suites independent of entire E2E.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Nam A2C approved real Personal/Business requests; Hoàng Station Pickup receiving + reverse/return contracts, approved retry policy.
- **OUTBOX (phải gửi/nhận ACK):** `C2B-S5-PICKUP-HANDOVER` and `C2B-S6-RETURN-HANDOVER` → Hoàng; pickup/delivery proof facts → Nam; `TEAM-S8-REHEARSAL` to both.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Two Pickup owner types reach Hoàng station with actual collection evidence.
- [ ] One failed delivery→retry or return + failed pickup path, all approved state transitions.
- [ ] Mobile/UI PG18 negative/race/replay tests and reverse custody ACK.
- [ ] S5/S6 actual status PASS or PARTIAL/RED disclosed prior final day.

**RISK trigger / action:** RED nếu Hoàng chưa thể ACK Station Pickup/Return physical handover 06/12.  
**End-of-day:** ghi `T8 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t9-0712"></a>
### T9 — 07/12/2026 | Final Mobile/Dispatch E2E và Courier signoff

**Slice liên quan:** S8 final.  
**Goal hôm nay:** Final Mobile/Dispatch E2E và Courier signoff.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **C-S8-01 / C-S8-05** — Lock exact same SHA as Nam/Hoàng, provide four-journey Courier task/actor/proof readiness and signed Courier report, no self-declared team GO.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **C-S8-01 / C-S8-02 / C-S8-03** — For Personal/Business × Drop-off/Pickup, real Dispatcher Web → Courier Mobile/Emulator → backend PG18, custody handover, attempt/POD/Delivered, consumer ACKs.
- [ ] **C-S8-04** — Failed attempt, retry/return, wrong courier/recipient, replay/race/permission/offline idempotency and POD privacy on integrated SHA.
- [ ] **C-S8-05** — Record run IDs, source fingerprint, proof security, actual limitations; request team `TEAM-S8-SIGNOFF`.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **C-S8-04** — Only approved critical fixes and targeted reruns; avoid new features or unapproved COD/PII storage.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Hoàng S3/S4/S5/S6 actual custody/return evidence and release, Nam real Booking/Pickup/Tracking/Finance constraints.
- **OUTBOX (phải gửi/nhận ACK):** Signed Courier readiness → Nam/Hoàng; joint `TEAM-S8-REVALIDATION`, `TEAM-S8-SIGNOFF`, `TEAM-V1-GO-NOGO`.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] All 4 real Mobile/Dispatcher paths exercised on same integrated source/environment.
- [ ] POD proof/owner privacy and return negative tests PASS or documented blocker.
- [ ] Nam/Hoàng ACK consumption of Courier facts.
- [ ] Triết signs only own domain; GO needs unanimous 3-Co-Owner decision.

**RISK trigger / action:** NO-GO if any full journey, proof/custody, privacy or signoff gate missing.  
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
Tôi là Triết, Co-Owner V1-C. Hôm nay ngày hiện tại theo giờ Việt Nam (hoặc ngày/T# tôi chỉ định trong tin nhắn); kiểm chứng với lịch (T# theo 29/11–07/12).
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
Tôi là Triết (V1-C). Đọc file daily của tôi ở ngày hiện tại, last checkpoint, V.1–V.3 và VI handoffs.
So sánh source revision/test evidence mới nhất trước khi thực thi; phân biệt đã có source, đã có test, đã có ACK và còn thiếu.
Tiếp tục task P0/P1 còn thiếu nhỏ nhất có authority. Nếu dependency không sẵn, tạo thông báo và chuyển P2 độc lập. Không redo S1 đã PASS, không fake E2E, không sửa người khác đang lock.
Trả sau code: TASK_ID | CHANGED_PATHS | EXACT_SHA | TESTS PASS/FAIL | HANDOFF_LEVEL/CONSUMER_ACK | G0-G7 | BLOCKER | NEXT_TASK.
```

### Prompt CLOSE / NGHIỆM THU CUỐI NGÀY

```text
MỤC 5 — ARGOPOST V1.6 DAILY CLOSE
Tôi là Triết (V1-C); hôm nay ngày hiện tại theo giờ Việt Nam (hoặc ngày/T# tôi chỉ định trong tin nhắn); kiểm chứng với lịch/T#.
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

#### S1 — COURIER FOUNDATION, NO UNSCOPED S1 EDIT (C-S1-01 → C-S1-03)

- [ ] **C-S1-01 / audit:** Chỉ đọc source Courier Mobile, Identity Courier audience, Dispatch interfaces, network site role; lập dependency table cho S4/S5. Không sửa Business Intake/Station shared source Nam/Hoàng khi chưa được giao.
- [ ] **C-S1-02 / contract:** Soạn Spec014/015/029 minimal review: Courier identity/session, active assignment, task lifecycle, scan/custody, attempt/POD, receipt and security, no unauthorized grants. Có thể làm mock UI prototype **nếu ghi rõ prototype, không coi E2E evidence**, và chỉ trong source đã được Owner cho phép.
- [ ] **C-S1-03 / readiness:** Chuẩn bị independent tests cho API DTO validation, Mobile app build/navigation; không sử dụng fake Courier success events để claim DELIVERED.

**PASS khi:** Courier source audit + bounded proposed contracts + path ownership approved; S1 overall PASS vẫn do Nam/Hoàng nghiệm thu, Triết không block nếu phần này chỉ là preparation.

#### S2 — MANIFEST / INVENTORY CONSUMER CONTRACT (C-S2-01 → C-S2-02)

- [ ] **C-S2-01:** Thỏa thuận với Hoàng `B2C-S4-DISPATCH-READY` (Parcel set, location, holder, route, version, dispatch eligibility); không đọc `dispatch.pilot_custody` private trực tiếp.
- [ ] **C-S2-02:** Define retry-safe Task Preview / candidate delivery run using Hoàng approved *read-only* output; tuyệt đối không assign packages chỉ vì manifest SEALED khi chưa Hub receive và handover.

**PASS khi:** versioned contract tests deny missing/stale/nonlocal/invalid parcel; chưa claim Courier delivery.

#### S3 — DESTINATION HUB HANDOVER CONTRACT (C-S3-01 → C-S3-02)

- [ ] **C-S3-01:** Với Hoàng, chốt current-holder transfer cho Courier: Hub receiver has accepted, route/destination correct, Ops authorized, exact Parcel IDs. Điều kiện version/stale/access rõ.
- [ ] **C-S3-02:** Chốt event command of Hub-to-Courier physical handover, acceptance and rollback; Hoàng writer network release, Triết writer Courier acceptance/assignment; không có hai bên tự ghi current-holder cùng lúc.

**PASS khi:** contract integration confirms only Hub-received parcels eligible; no custody teleport.

#### S4 — DISPATCH / COURIER MOBILE / POD (C-S4-01 → C-S4-09)

**Runtime prerequisites:** approved Spec014/015/029 authority + genuine Courier audience/proof method + Hoàng dispatch eligibility and custody handover. **Không** dùng Customer/Admin/OPS login làm Courier.

- [ ] **C-S4-01 / Dispatch:** Tạo DeliveryRun theo route/site/window supported; manual/rule-based route assignment V1 là đủ; không cần AI optimization.
- [ ] **C-S4-02 / assignment:** Chỉ assign current eligible parcels, đúng station/route/courier current active duty; `ASSIGNED → ACCEPTED → IN_PROGRESS → CLOSED` lifecycle chính thức do contract duyệt; idempotency and version.
- [ ] **C-S4-03 / Mobile auth:** Dedicated Courier login/session, refresh/revoke and role/site scope; screens: login, assigned list, task detail, scan, delivery attempt, POD, sync/error. UI không phải authority, backend kiểm quyền mỗi command.
- [ ] **C-S4-04 / receive:** Courier nhận exact set với physical scan và handover evidence từ Hoàng; reject wrong courier, wrong parcel/site, duplicate accept, no fake event.
- [ ] **C-S4-05 / attempt:** Ghi attempt per Parcel/Shipment theo approved aggregation (at least valid delivery attempt, reason/time/actor/site); không đánh đồng `ASSIGNED` với `OUT_FOR_DELIVERY` hoặc `ATTEMPT` với `DELIVERED`.
- [ ] **C-S4-06 / POD:** Xác nhận người nhận theo approved method (ví dụ consent-based recipient confirmation/OTP/signature/photo **chỉ nếu policy/proof storage approved**); proof metadata, time, actor, chain of custody, signed/authorized retrieval, retention/privacy. Không gắn file arbitrary để giả proof.
- [ ] **C-S4-07 / delivered:** Chỉ `DELIVERED` sau successful attempt + valid POD + transfer of custody, idempotent exact same result; partial parcel delivery không tự mark cả Shipment Delivered.
- [ ] **C-S4-08 / failure:** Giao không thành công có code/reason/evidence, không tự chuyển `RETURNED` hoặc tạo charge/compensation; hand off S6.
- [ ] **C-S4-09 / tests:** PG18 + real HTTPS Courier auth/assignment/accept/attempt/POD/Delivered; Mobile real UI/device/emulator interaction; wrong courier/recipient/parcel, replay, stale, outage/retry (server idempotency), late-failure rollback, signed proof privacy.

**PASS khi:** Hoàng valid Hub receive→dispatch eligibility→Courier accepted→genuine attempt/POD→Delivered, Parcel + Shipment aggregate + customer tracking đúng; không claim from screenshots or Expo starter.

#### S5 — FIRST-MILE PICKUP EXECUTION (C-S5-01 → C-S5-07)

- [ ] **C-S5-01:** Consume Nam Pickup Request with mode, address/window/coverage, source owner/account/org/facility and idempotency. Deny Customer-supplied courier override, expired or canceled request.
- [ ] **C-S5-02:** Authorized Carrier dispatcher assigns genuine Courier and feasible pickup job (same site/service window, allowed capacity per approved policy); exactly one active pickup assignment unless explicit reassignment event.
- [ ] **C-S5-03:** Courier Mobile list/details/accept task; verify current actor/session/site, time and pickup address access restricted to assigned job.
- [ ] **C-S5-04:** At sender location, scan **exact booked Parcel IDs** and record genuine collection evidence (sender handover acknowledgment according to approved policy), time/actor/geo **only if authorized**; create custody transfer Sender→Courier.
- [ ] **C-S5-05:** Courier handover same Parcels to Hoàng Station, Hoàng performs Station receiving and releases task; no direct Courier call into private Hoàng DB.
- [ ] **C-S5-06:** Failed/no-show/canceled/rescheduled Pickup with reason, idempotency, reassignment and return to ready state; no fake collected state.
- [ ] **C-S5-07:** Test both Personal and Business Pickup with Nam request and Hoàng station intake, duplicate scans, wrong account/org/courier/site, changed appointment, retry/race/rollback.

**PASS khi:** both owner types go Pickup Request→assigned Courier→physical scan/custody→Station handover→Hoàng Inventory; then same S2–S4 downstream engine. Không build second shipment/parcel model cho Pickup.

#### S6 — RETRY/FAILED DELIVERY/RETURN EXECUTION (C-S6-01 → C-S6-05)

- [ ] **C-S6-01:** Explicit reasons and proof for Failed Delivery/Pickup; expose status via owner port, never invent failure because job overdue without policy.
- [ ] **C-S6-02:** Retry policy (max attempts/window/eligibility) requires Owner business decision; only authorized retry creates new attempt, preserves attempt history.
- [ ] **C-S6-03:** Reverse logistic return journey: Courier scan/reverse handover to Hoàng Hub/Station, Hoàng executes reverse transfer, immutable audit/tracking; do not directly close `RETURNED` before handover.
- [ ] **C-S6-04:** Prevent conflicting assignments, simultaneous return vs delivery, duplicate POD, wrong courier, stale session; rollback + race tests.
- [ ] **C-S6-05:** Support claim-proof metadata for Nam/CSKH through scoped reader, no compensation/cash mutation.

**PASS khi:** one actual Failed Delivery→Retry→success OR Return custody chain end-to-end + negative evidence; plus one failed Pickup reattempt/cancel path.

#### S7 — COURIER FACTS FOR FINANCE & CLAIMS (C-S7-01 → C-S7-02)

- [ ] **C-S7-01:** Publish immutable references to valid Pickup collected, Delivery attempted/POD, failed/return/fee-trigger events for Nam's Finance and CSKH; no payment-state writer in Mobile.
- [ ] **C-S7-02:** COD/cash collection **excluded unless exact Owner-approved policy, rights, receipt, reconciliation and custody of money exist**; unsupported field shows `UNAVAILABLE`, never `PAID` by dropdown.

**PASS khi:** Nam can reconcile/read proof via authorized port; no unauthorized payment, PII leaks, or fake completed delivery.

#### S8 — COURIER FINAL E2E ACCEPTANCE (C-S8-01 → C-S8-05)

- [ ] **C-S8-01:** Run real Courier delivery for four matrix IDs; cover correct actor/device identity and native/mobile UI.
- [ ] **C-S8-02:** Demonstrate both Pickup origin modes (Personal/Business) converge to Hoàng Station, not duplicated courier/custody engine; Drop-off does not require pickup task.
- [ ] **C-S8-03:** Evidence attempted delivery/POD/Delivered with Hoàng proof of Hub release; Customer reads through Nam; no bypass via direct SQL.
- [ ] **C-S8-04:** Failed attempt→retry/return and privacy/consent/permission, race, replay, offline retry/idempotency tests; retention policy applied only if approved.
- [ ] **C-S8-05:** Send signed Courier readiness report and limitations to Nam/Hoàng; no full V1 claim independently.

**PASS khi:** four full journeys have real Courier task+POD evidence, negative gates pass, and Nam/Hoàng accept cross-domain integration.

---
**SƠ ĐỒ CÔNG VIỆC V1:** Nam Booking/Pickup Request → Hoàng Station/Inventory/Manifest/Hub → Triết Courier/Delivery; ở nhánh Pickup, Nam Request → Triết Collection → Hoàng Station → cùng chuỗi downstream. Ba Co-Owners quyết định GO/NO-GO trên **cùng integrated source revision**, không tự chứng nhận thay nhau.

