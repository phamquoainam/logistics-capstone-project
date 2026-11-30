# ARGOPOST V1.6 — DAILY EXECUTION PLAYBOOK / NAM (V1-A)

> **Active schedule:** 29/11–07/12/2026 · 9 ngày (T1–T9), không quy định giờ cố định.  
> **Co-Owner:** Nam · **Domain:** Customer & Commercial.  
> **Loại:** *Hướng dẫn thao tác hằng ngày bổ sung*, dựa trên 4 file V1.6. KHÔNG sửa Task ID, authority, hard gates hay mốc từ tài liệu gốc.  
> **Mục tiêu:** `V1_OPERATIONAL_E2E_ACCEPTED — SOURCE/TEST` vào 07/12 **nếu** tất cả gates thực sự PASS; nếu thiếu thì `PARTIAL/NO-GO`.

## BẢNG ĐIỀU KHIỂN — MỞ FILE NÀY LÀ THẤY VIỆC

**Việc Nam sở hữu:** Customer Portal, Merchant/Business Shipping, Orders public ports, Pickup Request, Bulk Booking, Finance theo policy đã duyệt, Claims/CSKH; tích hợp Customer E2E.  
**Ranh giới:** KHÔNG sửa runtime Inventory/Manifest/Hub (Hoàng), DeliveryRun/Mobile/POD (Triết), không tạo PAID/COD từ UNPAID.

| T# | Ngày | Công việc/đích chính | Kiểm tra xong? | Status thực tế |
|---|---|---|---|---|
| [T1](#t1-2911) | 29/11/2026 | Khóa S1 handoff và xác định baseline thật | ☐ | `CHƯA XÁC MINH` |
| [T2](#t2-3011) | 30/11/2026 | Chốt Pickup contract và nghiệm thu baseline S1 | ☐ | `CHƯA XÁC MINH` |
| [T3](#t3-0112) | 01/12/2026 | Pickup Request Full-Stack và Bulk Booking | ☐ | `CHƯA XÁC MINH` |
| [T4](#t4-0212) | 02/12/2026 | Bàn giao Pickup source cho Triết, bảo toàn Orders | ☐ | `CHƯA XÁC MINH` |
| [T5](#t5-0312) | 03/12/2026 | Nhận S2 events, hoàn thiện Bulk/Claims UI | ☐ | `CHƯA XÁC MINH` |
| [T6](#t6-0412) | 04/12/2026 | Hub tracking và Finance theo policy đã duyệt | ☐ | `CHƯA XÁC MINH` |
| [T7](#t7-0512) | 05/12/2026 | Nhận POD của Triết, Claims và Finance facts | ☐ | `CHƯA XÁC MINH` |
| [T8](#t8-0612) | 06/12/2026 | Hoàn tất S7, Pickup convergence và rehearsal | ☐ | `CHƯA XÁC MINH` |
| [T9](#t9-0712) | 07/12/2026 | Final Customer/Commercial chứng cứ và Co-Owner GO/NO-GO | ☐ | `CHƯA XÁC MINH` |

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

### Đầu vào cần Nam phải chủ động kiểm tra
- S1 source evidence PASS ngày 27/11; clone/develop/Compose là gate riêng.
- Hoàng custody/manifest/Hub events chỉ được đọc qua approved ports.
- Triết genuine Pickup, POD, return facts; Nam không tự tạo source physical.
- Finance/payment cần approved bounded method; nếu chưa, S7 vẫn BLOCKED_CONTRACT.


## 1. LỊCH 9 NGÀY CHI TIẾT — CHỈ ĐỌC NGÀY CẦN LÀM

<a id="t1-2911"></a>
### T1 — 29/11/2026 | Khóa S1 handoff và xác định baseline thật

**Slice liên quan:** S1 reuse + S8 chuẩn bị.  
**Goal hôm nay:** Khóa S1 handoff và xác định baseline thật.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **A-S1-04 / A-S1-05 / A-S1-06** — Đối chiếu báo cáo S1 PASS 27/11 với source hiện tại: CarrierCargo/Booking.createdAt, Parcel IDs, ownerType, V48/V49, Merchant review owner, Customer AT_STATION; không rebuild hoặc sửa migration lịch sử.
- [ ] **A-S8-01** — Đối chiếu root workspace (191 WIP đã được báo cáo), checkout baseline riêng và origin/develop; lập danh mục ALREADY_IN_DEVELOP / UNPUBLISHED / LOCAL_ONLY / CONFLICT. Chỉ claim clean-clone khi có run ID và exact SHA.
- [ ] **A-S1-04 / A-S2-01** — Gửi `A2B-S1-BOOKED-CARGO` tới Hoàng: approved Orders public reader, canonical Shipment/Parcel, owner/facility/service, booking createdAt, contract version, negative scope, run IDs. Yêu cầu ACK đúng revision.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **A-S1-06** — Đối chiếu Customer/Business `WAITING_FOR_HANDOVER` và `AT_STATION` theo accepted events; kiểm tra Personal/Business HTTPS evidence còn phù hợp với source hiện tại.
- [ ] **A-S8-01** — Tạo matrix 4 journeys, actor/login và evidence thiếu; đánh dấu baseline/dev Docker `VERIFIED` hoặc `BLOCKED`, không đánh dấu theo lời kể.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **A-S7-01** — Audit Excel/CSV import hiện có từ Draft → Quote → Booking, ghi gap có bằng chứng.
- [ ] **A-S7-02 / A-S6-02** — Audit obligations UNPAID và CSKH intake, không sửa Finance/Claims vượt approved contract.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Nhận `B2A-S1-ACCEPTED-EVENT` từ Hoàng (hoặc trích exact S1 evidence đã có) để đối chiếu accepted/custody/tracking. Xác thực Git SHA của baseline phát hành, không suy đoán merge.
- **OUTBOX (phải gửi/nhận ACK):** `A2B-S1-BOOKED-CARGO` → Hoàng (`CONTRACT_READY` và nguồn đủ để consume); `A2C-S5-PICKUP-REQUEST` → Triết dưới dạng **DEPENDENCY_NOTICE sớm** (không tự gọi APPROVED). `TEAM-BASELINE-29NOV` → cả ba: SHA, Compose status, locks.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] S1 provenance được ghi: `SOURCE/TEST PASS 27/11` tách biệt `DEVELOP_BASELINE_READY`.
- [ ] Hoàng có đủ contract/source S1 hoặc blocker chính xác để tiếp tục Spec012; có ACK hoặc trạng thái AWAITING_ACK.
- [ ] Triết đã nhận notice các trường cần cho Pickup; lập 4-journey matrix và danh sách gap.
- [ ] Không xóa WIP/reset; có revision và log kiểm thử hoặc chỉ rõ chưa chạy.

**RISK trigger / action:** AMBER nếu chưa có clean-clone develop; RED nếu không thể cung cấp canonical Booking/Parcel contract để Hoàng làm S2.  
**End-of-day:** ghi `T1 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t2-3011"></a>
### T2 — 30/11/2026 | Chốt Pickup contract và nghiệm thu baseline S1

**Slice liên quan:** S5 contract + S7 import + S1 baseline.  
**Goal hôm nay:** Chốt Pickup contract và nghiệm thu baseline S1.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **A-S5-01 / A-S5-02 / A-S5-03** — Cùng Triết chốt request DTO và actor semantics Personal/Business: `DROP_OFF|PICKUP`, owner/Org/facility, address/window/coverage, status, cancel/reschedule, quote fee, version, idempotency; ghi approved decision nếu thật sự được phê duyệt.
- [ ] **A-S1-01 / A-S1-06** — Chạy/đối chiếu S1 regression trên clean-clone Compose khi baseline sẵn; nếu chưa, ghi `RESOURCE/RELEASE_BLOCKED` kèm SHA và blocker, không ghi PASS.
- [ ] **A-S2-01** — Cung cấp Hoàng exact Parcel read/denial semantics (không private SQL), nhận contract-test feedback.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **A-S7-01** — Triển khai phần được phép của Bulk import: upload/parse XLSX/CSV, validate từng dòng, preview, idempotent Draft, Quote, explicit Booking và label. Không dừng ở Draft.
- [ ] **A-S5-01 / A-S5-03** — Chuẩn bị Customer/Business Pickup flow UI theo contract, chỉ wiring runtime khi approved.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **A-S7-03** — Đề xuất payment policy có actor/receipt/idempotency/reversal, chuyển review chứ chưa write `PAID`.
- [ ] **A-S6-02** — Đánh giá Claims intake/read UI có sẵn, lên test plan.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Cần Triết ACK field contract/consumption; Hoàng phản hồi Orders reader. Có thể còn chờ baseline release.
- **OUTBOX (phải gửi/nhận ACK):** `A2C-S5-PICKUP-REQUEST` → Triết cấp `CONTRACT_READY` chỉ khi source policy/technical approval hợp lệ; S1 baseline report → Hoàng/Triết (exact SHA/test IDs).
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Pickup contract có fields, state/cancel/idempotency/errors/owner rights, người review và version; nếu chưa duyệt thì `BLOCKED_APPROVAL`.
- [ ] Bulk import có milestone cụ thể (Draft/Quote/Booking) và tests; không gọi complete khi chỉ Draft.
- [ ] S1 baseline regression PASS trên SHA xác định hoặc chính xác vì sao BLOCKED.
- [ ] Hoàng/Triết nhận và ACK/đặt câu hỏi các interfaces.

**RISK trigger / action:** AMBER khi Pickup contract chưa approved hoặc baseline chưa có; nguy cơ S5 nếu sau T2 vẫn không có đường tích hợp.  
**End-of-day:** ghi `T2 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t3-0112"></a>
### T3 — 01/12/2026 | Pickup Request Full-Stack và Bulk Booking

**Slice liên quan:** S5 Customer vertical + S7 Bulk.  
**Goal hôm nay:** Pickup Request Full-Stack và Bulk Booking.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **A-S5-03 / A-S5-04** — Hoàn thiện public Pickup Request API contract và test fixtures hợp lệ; cho Triết biết ngay route/DTO/permission/version/error contract để consumer code song song.
- [ ] **A-S2-01** — Trả lời ngay các câu hỏi từ Hoàng về Parcel set/ownerType/route snapshot và negative read, giữ source writer đúng domain.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **A-S5-01 / A-S5-02 / A-S5-03 / A-S5-04** — Implement Personal/Business UI mode chọn Pickup, request/read/cancel → HTTPS backend → PG18, response read-back; phủ out-of-coverage, wrong Org, duplicate, cancel/assign race và price snapshot.
- [ ] **A-S7-01** — Hoàn thành Excel/CSV valid rows → Draft → Quote → explicit Booking/label thực, lỗi dòng, retry/idempotency, không double booking.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **A-S3-02** — Test bất biến Booking charge snapshot khi routing/network đổi, không cần Hub event.
- [ ] **A-S6-02 / A-S6-03** — Thực hiện CSKH support lifecycle độc lập nếu contract đã duyệt.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Pickup DTO được Triết ACK; Finance tariff/coverage source đã duyệt; không cần đợi Courier đã lấy hàng để PASS request creation.
- **OUTBOX (phải gửi/nhận ACK):** Trước cuối T3 chuyển Triết `A2C-S5-PICKUP-REQUEST` source integration preview (revision/API path/smoke tests) nếu đủ; nêu những bằng chứng chưa có.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Cả hai owner types mở UI và tạo request thật, reload PG18 thấy đúng request (không phát sinh Courier custody).
- [ ] Bộ tests denied/dup/cancel/race đạt PASS hoặc liệt kê testcase FAIL.
- [ ] Bulk valid row đã thật sự Booking, hoặc ghi PARTIAL theo Draft/Quote còn thiếu.
- [ ] Triết có source/reference để consume và thời điểm source lock release.

**RISK trigger / action:** RED nếu Pickup contract chưa phê duyệt khiến ngày 02/12 không giao được source; AMBER nếu Bulk Booking mới dừng ở Draft.  
**End-of-day:** ghi `T3 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t4-0212"></a>
### T4 — 02/12/2026 | Bàn giao Pickup source cho Triết, bảo toàn Orders

**Slice liên quan:** S5 contract/evidence + S2 Orders + S7 finance.  
**Goal hôm nay:** Bàn giao Pickup source cho Triết, bảo toàn Orders.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **A-S5-01 / A-S5-04** — Xuất `A2C-S5-PICKUP-REQUEST` với actual source/API/PG18, Personal/Business owner denial, request statuses, cancel-vs-assignment race; nhận Triết consumer ACK.
- [ ] **A-S2-01** — Đảm bảo Hoàng consume Orders Parcel reader có exact booked Parcel IDs + service/destination/owner without private table access.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **A-S7-02** — Đối chiếu charge breakdown, tariff/version, pickup surcharge nếu approved, Personal vs Business obligations và UNPAID snapshot.
- [ ] **A-S5-04** — Hoàn thiện Customer error/loading/conflict/duplicate UX và test browser hiện tại.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **A-S7-03 / A-S7-04** — Chuẩn bị approval/payment reconciliation model; chỉ code Finance khi method + ACL approved.
- [ ] **A-S6-02** — CSKH intake/claim UI smoke và privacy test độc lập.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Triết trả ACK tiêu thụ Pickup contract; Hoàng trả Orders/manifest reader gap nếu có.
- **OUTBOX (phải gửi/nhận ACK):** `A2C-S5-PICKUP-REQUEST` ở `INTEGRATION_READY` khi Triết smoke trên cùng revision; `A2B-S1-BOOKED-CARGO` ACK cập nhật nếu source đổi.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Triết đã ACK exact source/DTO revision hoặc có blocker nhận rõ.
- [ ] Pickup Personal/Business policy/denial/idempotency UI+API+PG18 có run IDs.
- [ ] Hoàng nhận Orders read contract và không cần đọc private SQL.
- [ ] Finance không có thay đổi PAID/COD trái policy.

**RISK trigger / action:** RED nếu Triết chưa nhận được source Pickup để làm S5; xử lý P0 trước P1.  
**End-of-day:** ghi `T4 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t5-0312"></a>
### T5 — 03/12/2026 | Nhận S2 events, hoàn thiện Bulk/Claims UI

**Slice liên quan:** S2 consumer + S7 + S8 matrix.  
**Goal hôm nay:** Nhận S2 events, hoàn thiện Bulk/Claims UI.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **A-S2-02** — Nhận `B2A-S2/S3-EVENTS` phần S2 từ Hoàng, kiểm tra event IDs, owner scope, order, revision; chạy consumer test/read-back ngay khi có source.
- [ ] **A-S8-01** — Cập nhật matrix 4 journeys và đối chiếu source revision tích hợp đang dùng, cảnh báo nếu S2 không có Full-Stack PASS tại T5.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **A-S7-01** — Củng cố import validation, duplicate replay, row-level errors, approved Booking/labels; Browser/PG18 evidence.
- [ ] **A-S7-05** — Dùng Claims CSKH đã approved: list/detail/intake/reply và bằng chứng chỉ theo access, không fake compensation.
- [ ] **A-S2-02** — Customer/Business tracking trình bày đúng sort/manifest read events, không suy diễn custody/location.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **A-S5-04** — Pickup coverage/cancel/conflict UI negative tests.
- [ ] **A-S7-02** — Obligation and fee read-only integrity tests.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Hoàng gửi genuine Inventory/Manifest S2 `B2A-S2/S3-EVENTS` khi có. Nếu S2 bị chặn, không fabricate network event.
- **OUTBOX (phải gửi/nhận ACK):** Consumer ACK cho Hoàng cùng run ID khi event reader tích hợp; update S8 readiness matrix cho Triết/Hoàng.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Customer tracking đọc được real S2 event nếu Hoàng có EVIDENCE; nếu không báo WAITING_FOR_HANDOFF.
- [ ] Bulk retry/duplicate + CSKH UI tests PASS hoặc documented failures.
- [ ] S2 T5 Full-Stack target có trạng thái nguồn rõ, không mặc định PASS.
- [ ] Nhóm nhận cập nhật matrix và risk đường găng S2→S3→S4.

**RISK trigger / action:** RED nếu S2 chưa đạt G0–G6 ngày 03/12; cảnh báo ngày S3/S4 bị ảnh hưởng.  
**End-of-day:** ghi `T5 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t6-0412"></a>
### T6 — 04/12/2026 | Hub tracking và Finance theo policy đã duyệt

**Slice liên quan:** S3 consumer + S7 + S8.  
**Goal hôm nay:** Hub tracking và Finance theo policy đã duyệt.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **A-S3-01** — Nhận actual Hub receiving/transfer event từ Hoàng, chạy Customer tracking consumer test và ACK với event order, tenant scope, version; báo fail nếu có teleport.
- [ ] **A-S8-02** — Chuẩn bị dữ liệu test 4 journeys Personal/Business ở cả Drop-off/Pickup; không tự tạo Hub/Delivered/POD facts.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **A-S7-03 / A-S7-04** — Triển khai một payment/reconciliation method V1 **chỉ nếu** đã approved actor/evidence/ACL/reversal; kiểm tra no double charge, Personal/Org attribution, refunds/partials theo policy.
- [ ] **A-S7-06** — Finance/Business portal obligation vs collected vs reconciled display; không coi UNPAID là doanh thu.
- [ ] **A-S3-01 / A-S3-02** — Customer/Business Hub timeline, giữ Booking price/route snapshot immutable.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **A-S6-01 / A-S6-02** — Chuẩn bị failure/claims consumer từ Triết và support ticket lifecycle.
- [ ] **A-S8-01** — Rehearsal harness Browser/PG18, actor matrix và negative test inputs.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Hoàng `B2A-S2/S3-EVENTS` genuine Hub; Finance method decision technical/security review.
- **OUTBOX (phải gửi/nhận ACK):** ACK/blocked reason cho Hoàng; Finance method state/fields và no-payment writer boundary cho cả nhóm.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Hub tracking đúng source event và denied wrong owner, hoặc ghi thiếu event.
- [ ] Payment method có approved reference + evidence; nếu chưa thì `S7 BLOCKED_CONTRACT` và no PAID.
- [ ] Finance UI phân biệt nghĩa vụ/thu/đối soát theo dữ liệu thật.
- [ ] S3 target 04/12 được kiểm chứng hoặc báo RED có recovery.

**RISK trigger / action:** RED nếu thiếu S3 Hub evidence; RED cho S7 nếu payment policy chưa duyệt mà ngày 06/12 là mục tiêu full PASS.  
**End-of-day:** ghi `T6 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t7-0512"></a>
### T7 — 05/12/2026 | Nhận POD của Triết, Claims và Finance facts

**Slice liên quan:** S4 consumer + S6/S7.  
**Goal hôm nay:** Nhận POD của Triết, Claims và Finance facts.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **A-S4-01 / A-S4-02** — Nhận `C2A-S4-POD-FACTS`: real attempt/POD refs, scoped authorized reader, source SHA; thử wrong tenant/Org/recipient denied trước Customer `DELIVERED`.
- [ ] **A-S7-04** — Nhận `B2A-S7-NETWORK-FACTS` và `C2A-S7-FINANCE-EVIDENCE`, đối chiếu chỉ là logistics event, không phải chứng từ PAID.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **A-S4-02** — Personal/Business detail và Admin oversight hiển thị `OUT_FOR_DELIVERY`, `DELIVERED`, `FAILED_ATTEMPT` chỉ từ valid events; confirmation/readback.
- [ ] **A-S6-01 / A-S6-02 / A-S6-03** — Customer failure/return UI và CSKH ticket/claim link đúng Shipment/Parcel; closure có decision/audit.
- [ ] **A-S7-05** — Proof/claims privacy, approved storage; không tự thực hiện compensation.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **A-S7-01** — Bulk retry/import negative regression.
- [ ] **A-S8-02 / A-S8-03** — Browser/E2E test harness cho finance + proof privacy và unsupported payment.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Triết C2A actual POD, Hoàng physical event/finance references; nếu không có, UI đọc trạng thái UNKNOWN, không tự đặt DELIVERED.
- **OUTBOX (phải gửi/nhận ACK):** C2A consumer ACK với Triết (valid & denied), finance event consumer ACK với cả hai; status Customer/Claims về cho team.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] POD reader wrong owner denial test và tracking UI nối event thật, không expose blob URL.
- [ ] Claims lifecycle có audit/authorization hoặc ghi PARTIAL.
- [ ] S4 05/12 actual Full-Stack target verified/RED, không suy diễn từ mobile screenshots.
- [ ] Finance facts chỉ read/audit, không synthetic payment.

**RISK trigger / action:** RED nếu Triết chưa có genuine S4 handover/POD để Customer tracking tích hợp.  
**End-of-day:** ghi `T7 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t8-0612"></a>
### T8 — 06/12/2026 | Hoàn tất S7, Pickup convergence và rehearsal

**Slice liên quan:** S5/S7 + S8 rehearsal.  
**Goal hôm nay:** Hoàn tất S7, Pickup convergence và rehearsal.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **A-S5-01 / A-S5-04** — Thực hiện Customer Personal/Business Pickup UI journey với Triết pickup và Hoàng Station Receiving; cùng Shipment/Parcel IDs và chính sách custody đã được phê duyệt.
- [ ] **A-S8-01 / A-S8-03** — Tổ chức rehearsal bốn journeys, yêu cầu run IDs/cùng SHA/real actor; xuất blocker cho mọi chặng thiếu. Không chốt GO theo demo riêng.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **A-S7-01 / A-S7-06** — Chốt import→Booking labels, Finance/Business obligations/payment/reconciliation UI theo approved method, claims/CSKH với real facts.
- [ ] **A-S5-04** — Negative: wrong Org pickup, cancel race, denied slot, duplicate, price snapshot.
- [ ] **A-S8-03** — Evidence security privacy, no double charge; ghi residual risk nếu thanh toán hoặc claims chưa đủ.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **A-S6-02 / A-S6-03** — Rà Claims close/audit/appeal không vượt compensation policy.
- [ ] **A-S8-02** — Targeted auth/browser test hỗ trợ S8 khi thiếu physical event.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Triết `C2B-S5-PICKUP-HANDOVER` và pickup outcome; Hoàng Station ACK; `TEAM-S8-REHEARSAL` source SHA.
- **OUTBOX (phải gửi/nhận ACK):** Nam rehearsal report S5 + S7 và exact blockers đến cả ba; S7 không READY nếu payment chưa approved/tested.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Hai owner types có Pickup Request UI → Courier→Station cùng canonical ID hoặc ghi missing physical gate.
- [ ] S7 target 06/12 chỉ FULL_STACK_PASS nếu thực sự payment method approved + settlement test + Bulk + Claims.
- [ ] 4-journey rehearsal có PASS/FAIL từng leg, từ UI tới PG18.
- [ ] NO-GO risk S5/S6/S7 công khai trước 07/12.

**RISK trigger / action:** RED khi S5/S6/S7 còn mandatory gap ngày 06/12; không hạ tiêu chí để khớp deadline.  
**End-of-day:** ghi `T8 | ACTUAL_SOURCE_SHA | TASK_ID_STATUS | G0–G7 | UI/API/PG18 TEST_RUNS | HANDOFF_LEVEL+ACK | BLOCKERS | TOMORROW_P0 | GREEN/AMBER/RED`.

<a id="t9-0712"></a>
### T9 — 07/12/2026 | Final Customer/Commercial chứng cứ và Co-Owner GO/NO-GO

**Slice liên quan:** S8 final.  
**Goal hôm nay:** Final Customer/Commercial chứng cứ và Co-Owner GO/NO-GO.

#### P0 — Bắt buộc xử lý/sớm giao để người khác không bị chờ
- [ ] **A-S8-01 / A-S8-05** — Khóa exact integrated SHA, matrix 4 journeys + consumer ACK; đối chiếu Hoàng Network signoff và Triết Mobile/POD signoff, cả ba phải nhìn cùng source evidence.

#### P1 — Runtime/Full-Stack của domain mình (chỉ khi approved)
- [ ] **A-S8-02** — Chạy/ghi chứng cứ Customer/Business onboarding, authorized Quote/Booking/Label, Drop-off/Pickup, tracking và immutable price.
- [ ] **A-S8-03** — Finance approved method, Bulk→Booking, Claims/CSKH, PII/no cross-tenant, replay/race/rollback tests.
- [ ] **A-S8-04 / A-S8-05** — Tổng hợp run IDs/fingerprint/migration checksums, residual risks và đề xuất `GO` hoặc `PARTIAL/NO-GO` cho ba Co-Owners cùng ký.

#### P2 — Task độc lập khi upstream/approval/lock bị chặn
- [ ] **A-S8-04** — Chỉ sửa lỗi critical đã có authority và rerun đúng test; không mở feature mới để lấy thêm điểm.

#### Phối hợp bắt buộc — xác minh nhận và giao
- **INBOX (phải nhận/kiểm thử):** Hoàng `B-S8-04` signed physical network readiness; Triết `C-S8-05` signed Courier readiness; all team `TEAM-S8-REVALIDATION` same SHA.
- **OUTBOX (phải gửi/nhận ACK):** `TEAM-S8-SIGNOFF`/`TEAM-V1-GO-NOGO` đồng thuận ba người; release report phân biệt SOURCE/TEST với UAT/Production.
- **Quy tắc:** Nếu phần cần chỉ ở `CONTRACT_READY` thì consumer chỉ code contract-adapter/test; không được chạy physical E2E hoặc đánh Delivered/PAID giả. Packet phải có version/SHA/run IDs; người dùng chuyển packet cho Co-Owner khác và kiểm tra ACK.

#### Exit criteria — kiểm chứng trước khi kết thúc ngày
- [ ] Bốn journeys có real Web/Backend/PG18, Courier Mobile tương ứng và canonical custody/POD; có negative/security runs.
- [ ] S2–S7 mandatory gates có evidence PASS trên revision phù hợp; nếu không NO-GO/PARTIAL.
- [ ] Finance/Claims/Bulk không bị bỏ ngoài; không fake settlement.
- [ ] Ba Co-Owners ký đúng source SHA; quyết định không thay production/deploy rights.

**RISK trigger / action:** RED/NO-GO nếu thiếu bất cứ hard gate nào; GO chỉ khi bằng chứng và đủ 3 signoffs.  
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
Tôi là Nam, Co-Owner V1-A. Hôm nay ngày hiện tại theo giờ Việt Nam (hoặc ngày/T# tôi chỉ định trong tin nhắn); kiểm chứng với lịch (T# theo 29/11–07/12).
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
Tôi là Nam (V1-A). Đọc file daily của tôi ở ngày hiện tại, last checkpoint, V.1–V.3 và VI handoffs.
So sánh source revision/test evidence mới nhất trước khi thực thi; phân biệt đã có source, đã có test, đã có ACK và còn thiếu.
Tiếp tục task P0/P1 còn thiếu nhỏ nhất có authority. Nếu dependency không sẵn, tạo thông báo và chuyển P2 độc lập. Không redo S1 đã PASS, không fake E2E, không sửa người khác đang lock.
Trả sau code: TASK_ID | CHANGED_PATHS | EXACT_SHA | TESTS PASS/FAIL | HANDOFF_LEVEL/CONSUMER_ACK | G0-G7 | BLOCKER | NEXT_TASK.
```

### Prompt CLOSE / NGHIỆM THU CUỐI NGÀY

```text
MỤC 5 — ARGOPOST V1.6 DAILY CLOSE
Tôi là Nam (V1-A); hôm nay ngày hiện tại theo giờ Việt Nam (hoặc ngày/T# tôi chỉ định trong tin nhắn); kiểm chứng với lịch/T#.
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

### V.1. Nhiệm vụ theo từng Slice — task IDs cố định

#### S1 — CUSTOMER BOOKING + MERCHANT ADMISSION (A-S1-01 → A-S1-06)

**Input:** current Identity session, Personal account, Merchant Organization canonical approval, supported route/price policies. **Handoff:** `BookedCargo`/immutable Booking metadata, Parcel exact-set/labels, verified owner and financial obligation cho Hoàng.

- [ ] **A-S1-01 / audit:** Đối chiếu Personal registration/login/verification, genuine quote, Booking, multi-Parcel label; đối chiếu evidence HTTPS hiện hữu; không xây lại thành phần PASS. Registration-public UI nếu chưa có end-to-end evidence phải ghi gap riêng, không tự công bố đã PASS.
- [ ] **A-S1-02 / Merchant admission:** Kiểm chứng Business Application → reviewer độc lập → approved → Org activation. Activation chỉ cấp `dashboard.read` theo contract hiện hành; shipping grants và tariff phải thiết lập bằng operator setup **được duyệt, test-only**. Deny pending/rejected/inactive Org, self-approval, wrong facility và không tự grant.
- [ ] **A-S1-03 / Quotes & Booking:** Xác minh đúng owner `PERSONAL: account`, `BUSINESS: Organization/facility`; đúng tariff, coverage, quote TTL, snapshot bất biến, booking idempotency, Parcel IDs/Code128/PDF, Personal/Business `UNPAID` policy riêng. Không coi creator account là Business owner.
- [ ] **A-S1-04 / Orders interface:** Với BIA-TIMESTAMP-01, sau approved exact delta, bổ sung/kiểm chứng immutable Booking `createdAt` trên Orders-owned `CarrierCargo`; cung cấp owner-neutral cargo/tracking reads qua approved port. Không cho Hoàng đọc private Orders SQL từ application code.
- [ ] **A-S1-05 / Security ownership:** Lỗi `merchant.application_review_comment` owner của LOGIN migrator thuộc trách nhiệm tổ chức remediation **Merchant/migration owner**; sau exact approval điều phối một forward-only migration đúng canonical owner, kiểm chứng catalog/ACL và data/checksum preservation. **Không tự sửa V46 lịch sử.** Nếu DB guard thuộc Orders cần sửa, Nam giữ source writer/DB reviewer theo exact BIA-DB-GUARD authority; phối hợp Hoàng với guard Dispatch.
- [ ] **A-S1-06 / Customer presentation & E2E:** Personal và Business nhìn `WAITING_FOR_HANDOVER`/`AT_STATION` từ events thực; không sửa immutable Booking snapshot như live status; hỗ trợ Hoàng chạy consolidated HTTPS Business: Admin approval → explicit shipping config → quote/booking hai kiện → Hoàng station acceptance → Customer/Business reads.

**PASS khi:** Personal 2-Parcel HTTPS+PG18 scenario fresh/unchanged evidence hợp lệ; Business independent approval→explicit setup→Book 2 parcels→Hoàng accept→AT_STATION; correct tariff/UNPAID/owner/Org/Facility; right audience denied; no cross-tenant leaks; DB ownership gate PASS. *Nam không tự nhận S1 PASS nếu Hoàng chưa có Station evidence.*

#### S2 — CANONICAL ORDER FACTS FOR INVENTORY (A-S2-01 → A-S2-02)

- [ ] **A-S2-01:** Công bố versioned Orders Parcel/Shipment read-only port cho Hoàng: exact Parcel IDs, ownerType, origin/destination/route/service snapshot, acceptance eligibility facts **đã có source**; trả lỗi rõ cho wrong-owner/not-booked.
- [ ] **A-S2-02:** Customer tracking/status projection chỉ đọc real network events được public qua approved owner port; không tạo inventory mirror hoặc tự gán `SORTED`/`MANIFESTED` từ Booking.

**PASS khi:** Hoàng test query exact booked Parcel set và unaccepted/mismatched org/site denial; Nam consumer hiển thị đúng event đã phát sinh và không tiết lộ private customer data cho Ops ngoài quyền.

#### S3 — TRACKING OF HUB TRANSFER (A-S3-01 → A-S3-02)

- [ ] **A-S3-01:** Tiếp nhận event/version contract từ Hoàng, trình bày Transfer/Hub arrival qua shipment/parcel tracking theo quyền Personal/Org/facility; không sửa code Hoàng hoặc tự ghi event.
- [ ] **A-S3-02:** Đối chiếu route/pricing Booking snapshot bất biến khi hàng di chuyển; việc sửa route policy mới không thay giá/nghĩa vụ của Booking cũ.

**PASS khi:** customer tracking hiển thị chain nguồn Hoàng, correct ordering/idempotency, không suy diễn `DELIVERED` hoặc cập nhật ngược dữ liệu Booking.

#### S4 — DELIVERY READERS + CUSTOMER NOTIFICATIONS (A-S4-01 → A-S4-02)

- [ ] **A-S4-01:** Consume DeliveryRun/Attempt/POD fact do Triết sở hữu bằng public approved contract. Bảo vệ recipient PII/ảnh bằng scope và signed/authorized access; không lưu blob URL lộ ra public.
- [ ] **A-S4-02:** Cập nhật Customer Business/Personal detail và Admin V1 oversight cho `OUT_FOR_DELIVERY`, `DELIVERED`, `FAILED_ATTEMPT` **chỉ khi có events/proof hợp lệ**; notifications chỉ ở phương thức được duyệt/kiểm thử.

**PASS khi:** live read sau Triết delivery phản ánh đúng Parcel và Shipment aggregate, wrong account/Org cannot see POD.

#### S5 — PICKUP REQUEST / CUSTOMER CONTRACT (A-S5-01 → A-S5-04)

- [ ] **A-S5-01:** Trong Quote/Booking, hỗ trợ chọn `DROP_OFF | PICKUP` cho cả Personal/Business; kiểm tra pickup coverage, địa chỉ, thông tin liên hệ, slot/window nếu policy cho phép, fee/version snapshot. Không giả định mọi tuyến hỗ trợ Pickup.
- [ ] **A-S5-02:** Định nghĩa Pickup Request với canonical Shipment/Parcel, sender authorization, desired window/address, cancel/reschedule admissibility, idempotency key. Trạng thái yêu cầu khách hàng **không** đồng nghĩa Courier đã lấy hàng.
- [ ] **A-S5-03:** Public owner-specific request/read/cancel contract để Triết phân công Courier. Nam **không** ghi courier assignment/pickup scan/custody; Hoàng nhận station handover từ Triết.
- [ ] **A-S5-04:** Test cả Personal/Business: confirmed pickup request, rejected out-of-coverage address, duplicate request, revoked access, conflicting cancel vs assignment, quote fee integrity.

**PASS khi:** 2 owner types gửi/cancel/read Pickup Request đúng scope, Triết có contract version đầy đủ, không có phantom pickup evidence.

#### S6 — CUSTOMER EXCEPTIONS / CLAIMS (A-S6-01 → A-S6-03)

- [ ] **A-S6-01:** Consume Hoàng/Triết thực tế `PICKUP_FAILED`, `DELIVERY_FAILED`, `REATTEMPT`, `RETURN` events; Customer view nêu lý do vừa đủ, có history và quyền riêng tư.
- [ ] **A-S6-02:** Link đúng Shipment/Parcel và actor tới Ticket/Claim; tái sử dụng CSKH intake, review, request supplement, reply, closure; không tự suy diễn mất hàng, bồi thường/approved payout.
- [ ] **A-S6-03:** Trạng thái đóng claim cần quyết định CSKH hợp lệ + audit, không phải bằng chứng đã thu/hoàn tiền.

**PASS khi:** một failed delivery thật từ Triết tạo được ticket và kết quả CSKH có audit, không tự thay physical state.

#### S7 — BULK BOOKING, FINANCE & CLAIMS (A-S7-01 → A-S7-06)

- [ ] **A-S7-01 / import:** XLSX/CSV Worker → server-side validation/row errors → Preview → idempotent commit thành Draft → từng Draft hợp lệ nhận Quote → explicit Booking → mã vận đơn/Parcel/Label thật; ghi tổng valid/invalid, retry không tạo double Booking. **Import thành Draft không phải Bulk Booking hoàn thành.**
- [ ] **A-S7-02 / pricing:** Verify per Booking immutable charge breakdown, tariff/contract/version, pickup surcharge nếu được duyệt, obligations Personal/Business tách biệt.
- [ ] **A-S7-03 / payment policy gate:** Trình Owner một phương thức thanh toán V1 có thể kiểm chứng (actor, external/internal evidence, receipt, idempotency, reversal, data/ACL) trước khi phát triển; trạng thái `UNPAID` hiện hữu không tự chuyển thành `PAID`.
- [ ] **A-S7-04 / reconciliation:** Chỉ triển khai và đối soát phương thức đã được approved; đảm bảo số tiền, Shipment/Org attribution, fees, duplicate/partial/cancel/refund handling; không giả COD expected/collected/remitted/settled. COD chỉ khi có contract/policy độc lập.
- [ ] **A-S7-05 / support:** Reuse Claims V35/V38 và evidence storage đã được phê duyệt, hạn chế PII, truy xuất delivery proof từ Triết; compensation execution là **ngoài V1** nếu chưa có quyết định mới.
- [ ] **A-S7-06 / finance UI:** Customer/Business/Finance portal hiển thị obligation/payment/reconciliation **theo nguồn Finance**, phân biệt khoản phải thu/đã thu/đối soát/doanh thu và các bất thường.

**PASS khi:** XLSX/CSV valid row → Booked; duplicate import/duplicate payment deny; genuine supported payment + reconciliation có full PG18+HTTPS evidence hoặc công khai `BLOCKED_CONTRACT` nếu phương thức chưa được phê duyệt (không tự tuyên bố S7 READY).

#### S8 — CUSTOMER + COMMERCIAL FINAL ACCEPTANCE (A-S8-01 → A-S8-05)

- [ ] **A-S8-01:** Nam lead Customer/Commercial, cả ba Co-Owners cùng lập matrix đủ 4 kịch bản, phối hợp Hoàng/Triết chuẩn bị PG18 test network, login Business/Personal và real-only simulation.
- [ ] **A-S8-02:** Chứng minh Account/Business lifecycle, correct tariff/quote/booking, drop-off/pickup policy cho từng owner; Business import Booking là kịch bản riêng.
- [ ] **A-S8-03:** Chứng minh finance obligation/payment theo approved method, no double charge; claim lifecycle; PII/privacy/tenant isolation.
- [ ] **A-S8-04:** Tổng hợp run evidence, exact source fingerprint, migration checksum, residual risks; **không tuyên bố Production Ready**.
- [ ] **A-S8-05:** Chỉ đề xuất nghiệm thu đồng thuận ba Co-Owners khi Hoàng physical custody + Triết POD evidence đã ký và toàn bộ blocking tests PASS.

**PASS khi:** 4 E2E do ba người ký + finance/claims/bulk/negative security gates PASS; báo cáo chính xác `V1_OPERATIONAL_E2E_ACCEPTED — SOURCE/TEST` nếu cả ba Co-Owners thống nhất nghiệm thu.

---
**SƠ ĐỒ CÔNG VIỆC V1:** Nam Booking/Pickup Request → Hoàng Station/Inventory/Manifest/Hub → Triết Courier/Delivery; ở nhánh Pickup, Nam Request → Triết Collection → Hoàng Station → cùng chuỗi downstream. Ba Co-Owners quyết định GO/NO-GO trên **cùng integrated source revision**, không tự chứng nhận thay nhau.

