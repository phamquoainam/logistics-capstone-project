# AGENTS.md — ArgoPost E-Logistics

Dự án đồ án 3 thành viên, phát triển theo SDD và Milestone-first Task-based Full-stack Delivery. Trao đổi bằng tiếng Việt; identifier code/API bằng tiếng Anh rõ nghĩa. Ưu tiên phần mềm hoạt động thật, quy trình tinh gọn và không mở rộng scope tùy ý.

## 1. Nguồn yêu cầu và thứ tự ưu tiên

- Báo cáo DOCX nghiệp vụ (BR-01–21, FR/NFR Chương 2, state machine/domain model Chương 3); quyết định nghiệp vụ mới nhất đã được Owner xác lập hợp lệ.
- `docs/prd.md`, `docs/principles.md`, `docs/domain/`, `docs/architecture/`, quyết định `ACCEPTED`, canonical specs và hợp đồng API/event đã thống nhất. Đọc [delivery principles](docs/implementation/delivery-principles-v3.md), [spec index](specs/INDEX.md), [account-first decision](docs/decisions/customer-account-merchant-admission.md), [portal coverage](docs/portal/group-ab-coverage.md) theo phạm vi liên quan. Canonical specs003–030 thay legacy/planning active tree; giữ 001/002 và accepted evidence.
- `specs/<feature>/spec.md` → `design.md` → `tasks.md`: yêu cầu chi tiết của feature. `docs/tasks/` là backlog thực thi và hướng dẫn nghiệm thu, không tự ghi đè business rules, accepted security/architecture hoặc contract.
- Với mọi task mới, đọc toàn bộ [Project North Star](docs/implementation/ARGOPOST_PROJECT_NORTH_STAR.md) trước planning/edit/test/completion; không mặc định Admin/ADM-01. Yêu cầu mới nhất của Owner xác định current task (Section 5); chỉ Owner được yêu cầu sửa current-task slot. Nếu North Star không đọc được, báo trước khi sửa code.
- Nếu có mâu thuẫn thực sự, thiếu policy/contract hoặc thông tin `[PROPOSED]` chưa có authority cần thiết, không tự phát minh field/schema/permission/provider; cô lập phần vướng, báo rõ xung đột và tiếp tục phần độc lập hợp lệ. Accepted security/architecture chỉ đổi qua controlled amendment. Không coi prompt hoặc Task Pack tham khảo là tự cấp quyền.

## 2. Milestone-first và cách nhận lệnh

Đọc [Task Directory](docs/tasks/README.md), [Workflow](docs/tasks/WORKFLOW.md), [UX/UI Standards](docs/tasks/UX-UI-STANDARDS.md), [Runtime Testing](docs/tasks/RUNTIME-TESTING.md), [Contracts](docs/tasks/CONTRACTS.md), [Task Mapping](docs/tasks/TASK-MAPPING.md) và toàn bộ file task tương ứng trước khi triển khai. Khi resume, đối chiếu các thay đổi tài liệu và checkpoint; không audit lại phần không đổi.

**MASTER UX/UI QUALITY LOCK — bắt buộc cho Nam, Hoàng và Triết:** tuân thủ đầy đủ
[UX/UI Standards](docs/tasks/UX-UI-STANDARDS.md) cho Customer (Personal/Business),
Carrier Operations, Carrier Business & Finance, Administration Console và Courier
Mobile; áp dụng hồi tố M0–M6, kể cả chức năng đã DONE, theo gap và ownership thực tế.
Giữ brand cam–xanh, actual Design System, Accelerated Execution Strategy và Full DoD;
không tạo governance/approval mới hoặc redesign phần đã đạt. **Public Website bị loại
trừ hoàn toàn khỏi Quality Lock này:** giữ nguyên giao diện/behavior, kiểm Public
consumers khi sửa shared styles/components. Source canonical của chi tiết là UX/UI
Standards; chỉ reopen affected scope khi material gap làm mất DoD.

ArgoPost là Brownfield. Trước khi bắt đầu, tiếp tục hoặc chọn Task/Increment/Milestone, bắt buộc làm [assessment có trọng tâm](docs/tasks/WORKFLOW.md#brownfield-assessment): đối chiếu từng acceptance criterion với actual develop/branch/worktree, Repository Binding, canonical specs, dependencies, source/UI/API/migrations và evidence hiện có. Xác định phần đạt, gap, blocker và trạng thái thực tế trước khi chọn hành động; TODO không đồng nghĩa chưa có code, TESTING không phải lệnh triển khai lại. Không audit toàn repository nếu delta không đòi hỏi.

- `Triển khai Task [TASK-ID].` (cũng nhận `Triển khai TASK-ID`): tra đúng ID, owner, priority, dependency, đặc tả và branch; kiểm tra `docs/codex/definition-of-ready.md` theo policy hiện hành. Thực hiện đúng task được yêu cầu, không mặc định task đầu tiên chưa tick.
- `Tiếp tục Task [TASK-ID].`: kiểm tra branch, worktree, diff, commit/PR/CI, evidence và DoD còn thiếu; giữ WIP, tiếp tục từ trạng thái thực tế, không viết lại phần đã đạt. Nếu không có ID và không xác định được duy nhất task hiện hành, hỏi một câu ngắn.
- `Nghiệm thu và sửa lỗi Task [TASK-ID].`: kiểm chứng theo đặc tả/runtime và sửa defect trong scope; với lệnh chỉ nghiệm thu thì không tự mở scope sửa source; không tự tuyên bố DONE.
- `Thực hiện Task tiếp theo của [MEMBER].`: resolve Nam/V1-A, Hoàng/Hoang/V1-B, Triết/Triet/V1-C; chọn task ready thuộc ownership, ưu tiên mốc chưa DONE sớm nhất, sau đó output giải phóng critical path và P0 → P1 → P2. Nếu chỉ yêu cầu một task, không tự mở rộng sang task khác ngoài phạm vi được giao; nếu yêu cầu chuỗi task, tiếp tục trong phạm vi đó.
- `Triển khai M0–M6 — [MEMBER]` (ví dụ `Triển khai M2 — Hoàng`): tra Milestone Directory trong README; chọn đúng các Task/Increment bắt buộc chưa đạt của member, kiểm dependency và evidence, thực hiện từng task branch đến DoD trong phạm vi được giao. Nếu chỉ nhận `Triển khai M2`, xác định member/scope từ context và authority hiện hành; nếu không rõ thì hỏi một câu ngắn, không tự nhận toàn bộ ownership của nhóm.
- `Tiếp tục M2 — Hoàng`: khôi phục branch/worktree/checkpoint từng task chưa đạt, tiếp tục việc còn thiếu; không lặp audit/test đã có evidence tương thích. Khi một task blocked, tiếp tục task/increment ready thuộc scope được giao và nêu dependency thật. Không tự nhảy sang mốc khác nếu người dùng chỉ giao một mốc.
- `Nghiệm thu M2`: kiểm tất cả deliverable bắt buộc và kịch bản tích hợp M2 trên actual develop theo README; không chỉ đếm task DONE. Chỉ sửa lỗi khi yêu cầu cho phép; nếu thiếu quyền/producer/runtime, ghi BLOCKED/TESTING, không claim PASS.
- `Kiểm tra tiến độ M0–M6`: đọc Task Directory, Increment Directory, evidence và actual Git/CI nếu khả dụng; báo số task cha DONE, deliverable của từng M, E2E status, blocker/next action. Không tự sửa source nghiệp vụ; chỉ đồng bộ tiến độ khi đã xác minh thay đổi thực tế theo Workflow.
- `Thực hiện Milestone tiếp theo — [MEMBER]`: chọn mốc sớm nhất chưa đạt có công việc ready trong ownership; nếu mốc đó bị block, làm output giải phóng dependency hoặc task độc lập phù hợp trong phạm vi được giao.
- Yêu cầu docs-only chỉ sửa tài liệu; không tự bắt đầu implementation/runtime hay deploy.

### Quy tắc ưu tiên Milestone

M0 Foundation → M1 Booking/Station Intake → M2 Inventory/Sorting/Seal → M3 Transfer/Receiving → M4 Delivery/Tracking (MVP non-COD) → M5 Extended Operations → M6 Advanced/Final Integration. Danh sách task, owner, increment và tiêu chí nghiệm thu chi tiết duy nhất ở [Task Directory](docs/tasks/README.md); không sao chép bảng vào AGENTS. M1–M4 gần đúng S1–S4 cũ, không tự coi hai hệ ID tương đương.

- Milestone quy định ưu tiên và kết quả tích hợp, không phải waterfall. Cho phép chuẩn bị task mốc sau nếu dependency đủ; không chờ parent DONE khi output/increment đã tích hợp và verified theo contract. Giữ WIP 1–2 task/người; ưu tiên giải phóng đường găng, hỗ trợ thành viên khác khi đã phối hợp, không sửa shared model/migration trùng lặp.
- Một task/increment một branch phù hợp; không tạo một branch lớn cho cả Milestone. Task cha giữ full scope; scoped tests hoặc partial output không đồng nghĩa task cha DONE.
- Milestone DONE chỉ khi mọi deliverable bắt buộc tại mốc đạt DoD tương ứng và kịch bản E2E của mốc PASS trên revision develop tương thích. M0 có thể DONE trước FIN-01/OPS-02/CUR-02 parent; M3 có thể DONE trước OPS-09.b; xem README để biết ranh giới chính xác. M5 có bốn nhóm nghiệm thu, M6 phân biệt scoped demo với full backlog. Không tự loại bỏ scope hoặc giả lập nghiệp vụ để đạt mốc.

## 3. Phối hợp 3 thành viên và chuyển đổi workflow

Ownership đã có hiệu lực và được giữ khi tích hợp: Triết (Courier/Dispatch/Mobile), Hoàng (Network/Operations/Platform), Nam (Customer/Merchant/Commercial/Finance/Claims). Sáu FIN task thuộc Nam; Triết cung cấp Courier collection/POD facts theo contract; mapping Task ID cũ S1–S8 sang task/increment mới theo scope + source + evidence. Không viết lại S1 hoặc đánh dấu backlog TODO thành DONE chỉ theo tên.

Đọc [Student Lean Workflow](docs/implementation/v1-team/ArgoPost_V1_Student_Lean_Workflow.md). Lean đã có hiệu lực từ PR66: đủ xác nhận Nam/Hoàng/Triết, merge develop6154120 ngày01/12/2026. Không yêu cầu lại activation cho từng task. Không tái tạo L1/L2/L3, reviewer/writer assignment, approval packages hoặc G7/ba chữ ký hành chính đã được thay thế. Không giả approval, không bypass branch protection. Không thay ownership hay quy trình chính thức chỉ vì Task Pack được chép vào repo.

Theo chỉ thị Owner tích hợp Milestone-first hiện tại, khi change-set được normal merge vào develop, Task Directory thay Team Execution Calendar làm nguồn tiến độ chung. Chỉ cập nhật trạng thái Task cha và Increment tại các bảng tương ứng trong `docs/tasks/README.md`: TODO, IN_PROGRESS, TESTING, DONE, BLOCKED. Milestone Directory chỉ lưu E2E result/evidence; suy ra trạng thái mốc từ deliverable + E2E, không ghi bản sao tiến độ task. File task giữ checklist kỹ thuật; không tạo nguồn trạng thái thứ hai. Giữ lịch sử/evidence cũ và traceability cần thiết. Một task một owner, một branch chính; hỗ trợ qua increment/branch riêng có phối hợp. WIP 1–2 task/người. Shared contract/model/migration cần phối hợp với member liên quan; không chờ parent DONE nếu output cần thiết đã sẵn sàng. Giữ business approvals trong sản phẩm (Merchant/Finance/Claims).

## 4. Quy trình thực thi task

1. Kiểm tra `git status --short`, `git branch --show-current`, actual origin/develop, HEAD và worktree; hoàn tất Brownfield assessment trước khi quyết định tạo branch, implement hoặc test. Bảo toàn thay đổi của người dùng/thành viên khác; không reset, xóa WIP, force-push hoặc commit thẳng main. Chỉ tạo branch theo [quy ước tên nhánh](#branch-naming) từ develop mới nhất khi có work còn thiếu và cần branch; tái sử dụng branch/checkpoint khi resume. DONE với evidence còn hợp lệ: bỏ qua implementation, branch creation và rerun không cần thiết.
2. Plan ngắn, bind đặc tả vào source paths, Portal/menu/route, actual OpenAPI, permissions, schema/migration và Compose config. Tái sử dụng chức năng đã có; không tạo module/API/engine trùng. Viết test trước hoặc cùng implementation. Chia increment nhỏ nếu cần, không hạ full feature acceptance.
3. Frontend: thực hiện theo wireframe, Design System hiện hành và UX/UI Standards; được điều chỉnh layout cho thực tế nhưng giữ scope, behavior, role và DoD. Một hành động chính rõ ràng; table/form/filter theo nhu cầu, loading/empty/error/success/forbidden, responsive và accessibility phù hợp. Không KPI/biểu đồ/card trang trí, hardcoded metrics, fake events, filter không có API hoặc AI slop. Không tạo UI vô nghĩa cho task Backend-only/hạ tầng.
4. Backend/DB: đúng business workflow, API, validation, auth/scope, state transitions, transaction, constraints, idempotency, concurrency và audit theo phạm vi. Chạy lint/typecheck/build/test/migrate phù hợp; không thay required suite bằng targeted tests. Ghi kết quả thực, sửa lỗi trong scope và kiểm thử lại. Cập nhật `docs/quality/traceability.md` và ADR nếu có design change theo yêu cầu hiện hành; không thêm tài liệu trùng lặp.
5. Runtime acceptance theo mục 5. Khi local acceptance đạt, commit/push/PR nếu được phép; required CI PASS và merge hợp lệ theo quyền/rules thực tế. Sau merge kiểm actual develop và integrated runtime. Không bypass hoặc báo merge khi chưa merge.
6. Chỉ tick DONE khi DoD đạt đầy đủ (mục 6). Khi tất cả deliverable bắt buộc của mốc đã đủ, chạy các case tích hợp trong README nếu thuộc scope được giao; lưu evidence mốc và suy ra DONE. Không đòi chữ ký/gate hành chính mới sau activation hợp lệ. Nếu còn lỗi hoặc thiếu runtime, giữ TESTING/BLOCKED đúng thực tế; chỉ block phần phụ thuộc, tiếp tục executable work trong scope. Không dừng ở plan/checkpoint khi còn việc hợp lệ; không polling vô hạn hoặc lặp audit/test không cần thiết.

Thực thi theo [trạng thái và evidence đã xác minh](docs/tasks/WORKFLOW.md#state-driven-execution), không ép đi lại các trạng thái trung gian. Chỉ implement gap, test phần chưa chứng minh/ảnh hưởng và giữ mandatory CI/acceptance. Đồng bộ ngay thay đổi trạng thái Task/Increment cùng SHA/evidence, branch/PR, criteria còn thiếu và blocker tại README theo [quy trình đồng bộ](docs/tasks/WORKFLOW.md#status-synchronization); chưa merge thì ghi synchronization pending trên branch/PR, không coi local là đã đồng bộ nhóm. Checkpoint/resume dùng README/PR hiện có, không tạo board hoặc approval chain mới. Sau mỗi DONE, đánh giá output vừa giải phóng và Milestone liên quan; giữ scope được giao và full runtime DoD.

<a id="branch-naming"></a>
### 4.1. Quy ước tên nhánh

Áp dụng cho cả Nam, Hoàng, Triết và công cụ hỗ trợ. Nhánh công việc mới dùng:

```text
<type>/<task-id>-<short-scope>
```

- `task-id` lấy từ Task/Increment hiện có, viết thường; bỏ dấu chấm giữa Task và suffix increment: `CUS-05.f` → `cus-05f`, `PRC-01.a` → `prc-01a`.
- `short-scope` mô tả outcome cụ thể bằng tiếng Anh, dùng chữ thường ASCII, chữ số và dấu `-` (kebab-case); chỉ một dấu `/` sau type. Tên ngắn, đủ phân biệt increment và có thể hiểu khi xem danh sách PR.
- Chọn một type theo mục đích chính của change-set:

| Type | Mục đích | Ví dụ |
|---|---|---|
| `feature` | Bổ sung chức năng nghiệp vụ | `feature/cus-05f-public-tracking` |
| `fix` | Sửa defect | `fix/cur-06-native-ack` |
| `refactor` | Tổ chức lại code, giữ hành vi | `refactor/cus-05-tracking-projection` |
| `perf` | Tối ưu có evidence đo lường | `perf/iam-01-credential-initialization` |
| `test` | Bổ sung/sửa automated tests hoặc acceptance | `test/int-01-personal-business-e2e` |
| `docs` | Tài liệu và hướng dẫn | `docs/dev-01-runtime-guide` |
| `ci` | Pipeline, build và kiểm chứng CI | `ci/dev-01-maven-download` |
| `chore` | Dependency/tooling/bảo trì không đổi nghiệp vụ | `chore/dev-01-toolchain-update` |

Tài liệu/cấu hình chung không gắn với Task/Increment hiện có được dùng `<type>/<short-scope>`, ví dụ `docs/branch-naming-conventions`; nêu phạm vi và yêu cầu Owner/issue liên quan trong PR, không tự tạo Task ID để đặt tên.

`main` và `develop` giữ vai trò hiện có. Với nhánh công việc mới, không dùng `codex/`, tên thành viên/công cụ, tên trạng thái như `final`, `done`, `latest`, số lần retry hoặc một Milestone chung thay cho type và scope. Một Task/Increment giữ một branch chính; tiếp tục branch/checkpoint hiện hữu khi resume.

Các nhánh đã có WIP, PR hoặc acceptance evidence trước quy định này giữ nguyên tên, base và lịch sử đến khi tích hợp hợp lệ; không bulk-rename, tạo PR thay thế hoặc force-push chỉ để đổi tên. Quy ước tên không đổi ownership, branching/merge authority, required CI hay Full DoD và không tạo thêm CI gate.

## 5. Runtime acceptance bắt buộc

Dùng môi trường Compose development/test cô lập, không trỏ production. Đọc [Runtime Testing](docs/tasks/RUNTIME-TESTING.md). Xác minh đúng source revision, cấu hình, readiness, migration và DB connectivity; container Running chưa đủ. Dùng cấu hình/profile/env thực tế:

```bash
docker compose config --quiet
docker compose up -d
docker compose ps
```

Rebuild service bị ảnh hưởng bằng `docker compose up -d --build <service>` khi cần; chỉ rebuild cả stack nếu cần. Không xóa volume/dữ liệu dùng chung để ép PASS.

- Web: mở browser thật (Playwright nếu khả dụng), đúng URL, role, scope, Portal/menu. Thực hiện task-specific happy/negative path, UX/UI, validation, reload/persistence, cross-portal flow; ghi screenshot/video local đã sanitize khi phù hợp; không tự bật CI upload browser artifacts hoặc bỏ sanitizer/security review hiện hành.
- Mobile: emulator/thiết bị test kết nối Backend Compose; kiểm kết quả trên Portal liên quan. Backend-only/hạ tầng: consumer thực hoặc API/DB/health theo đặc tả, không bắt buộc UI mới.
- Backend: đối chiếu Network/API/logs, business outcome, error, auth, state/event/side effects; HTTP 200 không đủ. PostgreSQL: read-only SELECT theo ID trước/sau; kiểm record, invariant, custody/ledger, rollback/retry/race nếu áp dụng. Test migration fresh + upgrade nếu đổi schema. Không sửa DB hoặc fake event để nghiệm thu.
- Sau merge, refresh Compose đúng actual develop revision, chạy smoke/E2E, negative cases và DB read-back của luồng bị ảnh hưởng. Full regression theo required policy/milestone, không lặp toàn suite cho mọi sửa nhỏ. Fixture chỉ dùng scoped tests, không chứng minh genuine producer hoặc full E2E. Milestone E2E dùng cohort test tạo qua luồng nghiệp vụ thật, cùng IDs xuyên portal; M0 chỉ nghiệm thu foundation trong phạm vi hiện có. Kiểm tra các case ID Mx-yy và expected UI/API/PG trong README; evidence tương thích được tái sử dụng, regression phải xử lý trước PASS.
- Nếu thiếu browser/emulator/runtime/dependency, báo blocker cụ thể, giữ TESTING/BLOCKED. Không tuyên bố PASS khi chưa chạy. Không lưu secret/PII thật trong evidence.

## 6. Definition of Done và báo cáo

DONE = đầy đủ scope/acceptance criteria + UX/UI/consumer thực + Backend/API/PostgreSQL đúng nghiệp vụ + security/invariants + relevant automated tests và required CI PASS + runtime acceptance trước merge + merge hợp lệ + integrated verification sau merge + evidence thực. Hạng mục N/A phải nêu lý do. Increment scoped PASS không đồng nghĩa parent task/full spec/full Slice DONE. Milestone DONE = deliverable bắt buộc đạt DoD + integrated acceptance PASS; không thay thế full spec acceptance. Nếu regression làm mất điều kiện, mở lại task/increment bị ảnh hưởng và cập nhật E2E result, giữ lịch sử.

Docs-only integration: kiểm Task/Milestone/Increment metadata, links/anchors/SVG, ownership/mapping và prompt resolution; runtime/UI/DB mutation mới là N/A khi không đổi behavior/source/config, vẫn giữ required CI. Không dùng N/A để bỏ runtime của feature task; không rerun unchanged full suite chỉ vì merge nếu policy không yêu cầu.

Một record evidence trong PR hoặc link tại dòng Task Directory: revision/PR/CI, Compose readiness, URL/menu/actor (không mật khẩu), test case expected/actual PASS/FAIL/SKIP/N/A, UI screenshot nếu áp dụng, API/PG read-back đã che dữ liệu nhạy cảm, integrated result. Cập nhật trạng thái tại nguồn chính thức; không giả historical G7 PASS.

Báo cáo tiếng Việt ngắn: Task/branch/commit, phần đã làm và file chính, test/runtime/CI thực tế, status, blocker thật, next action. Với lệnh milestone thêm deliverable đã đạt/còn thiếu, E2E status, evidence link và task ready tiếp theo. Không lặp lại evidence không đổi; không khẳng định đã chạy lệnh/website/CI nếu chưa thực hiện.

## 7. Hard constraints — giữ nguyên kiến trúc và bảo mật

- Một Spring Boot backend artifact với nine domain modules, DDD ownership; không tự đổi microservices. Không import `othermodule.internal.*`; `workflow` phối hợp qua `api` cùng local DB transaction.
- Giữ runtime auth/SoD/RBAC/ACL/privacy, organization/facility/assignment scope, DB/transaction invariants, shipment/parcel/custody/assignment/payment lifecycles, genuine producer events. Không bypass DB invariant bằng frontend, Redis lock, queue hoặc mock.
- Không tính số dư từ user body, không trừ tiền/hold tồn nhiều lần, không tự sửa closed reconciliation. Không coi UNPAID là PAID. Không chạy Flyway `repair` bừa bãi, sửa migration đã triển khai hoặc cho Hibernate tự update schema.
- Public registration chỉ personal account; Merchant application sau verified customer login; no Guest Owner/self-grant, no anonymous Shipment/no mandatory Recipient IAM. Giữ mapping menu → BC/REQ → owning spec → screen/API/data/current permission/test/delivery status và product portal acceptance cross-Spec riêng.
- Admin giữ chín menu cha và ADM-01…ADM-23; Task Directory ADM-01 không đổi taxonomy này.
- Không thêm JWT secrets/payment credentials/PII thật; `.env.example` chỉ placeholders. Không tự chọn map/payment/storage providers ngoài decision log; không tự thiết lập trust/issuer/key lifecycle chưa xác định. Không deploy production, dùng real credentials hoặc thao tác phá hủy dữ liệu thật nếu chưa được phép.
- Ưu tiên cross-portal Quote → Booking → Pickup → Station/Hub → Delivery/Return → Finance → Support E2E theo scope. Không fake test/benchmark/business evidence, không hạ tiêu chuẩn để tick DONE. Chỉ xin quyết định khi business/contract/authority/risk thực sự yêu cầu; không tái tạo thủ tục hành chính đã hết hiệu lực.

<a id="production-oriented-delivery"></a>
## 8. Production-oriented implementation, environment isolation và retrospective compliance

**Mandatory standing instruction — Owner Nam, 03/12/2026.** Áp dụng cho Nam, Hoàng,
Triết, mọi Portal/Domain/Task/Increment và M0–M6, bao gồm source đã nghiệm thu.
Đây là nguồn quy định chung duy nhất cho nội dung này; Workflow/Runtime Testing
chỉ dẫn chiếu và hướng dẫn áp dụng. Giữ North Star, canonical specs, accepted ADR,
business decisions, ownership, Lean Workflow, security và required CI hiện hành.
Không dùng chỉ thị này để tự thay policy/contract hoặc mở scope Task Directory.

### 8.1. Chất lượng implementation và quyền kích hoạt môi trường

ArgoPost là nền tảng logistics E2E, không chỉ CRUD/prototype hoặc ứng dụng chỉ chạy
demo. Core business capabilities phải hướng đến tái sử dụng cho STAGING/PRODUCTION
qua cấu hình, provisioning và release phù hợp; không yêu cầu viết lại domain chỉ
vì đổi môi trường. Giữ modular monolith, existing engines/public contracts và mô
hình nghiệp vụ độc lập môi trường; chọn giải pháp đơn giản đáp ứng workload mục
tiêu, không mặc định thêm microservices, streaming hay hạ tầng phức tạp.

LOCAL/TEST trong approval giới hạn deployment/activation, policy, dữ liệu synthetic,
actor/grant, DB authority, operator và verification được phép; không hạ tiêu chuẩn
nghiệp vụ, kiến trúc, UX/UI, security hoặc integrity. Phân biệt implementation hướng
Production, acceptance LOCAL/TEST, STAGING readiness và commercial Production
readiness. Accepted ADR/policy bắt buộc gate LOCAL/TEST vẫn giữ nguyên đến khi có
amendment hợp lệ; không xóa safeguard hoặc bật môi trường khác để chứng minh tính
portable. Thiếu policy/config/authority phải fail closed.

Chỉ thị này không cấp Production deployment/access/permissions, dữ liệu khách thật,
commercial Merchant/tariff policies, giao dịch tiền thật hay legal/compliance scope.
Không tự mở rộng data disclosure, financial authority, IAM, DB ACL, role membership
hoặc runtime privileges. Tái sử dụng approval còn hiệu lực đúng target/scope/lease/
cleanup; không hỏi lại quyết định đã duyệt hoặc tạo reviewer/approval chain mới.

### 8.2. Shared core và cấu hình cô lập

- Giữ genuine business logic/API/PostgreSQL, canonical state machines, configurable
  policies, current resource-scoped authorization, least privilege/deny-by-default,
  transaction/idempotency/replay/concurrency/constraints/audit/privacy và query/index
  phù hợp. Không nhân bản engine hoặc canonical facts theo môi trường.
- Không gắn cứng synthetic actor/account/Station/Hub/Merchant IDs, simulated routes,
  tariff values, credentials/secrets, fake permissions/events hoặc fixture-specific
  behavior vào shared core. Phân biệt dữ liệu/policy pilot đã duyệt với giới hạn
  sản phẩm vĩnh viễn; giữ immutable history và không đổi policy qua refactor.
- Tách bootstrap, fixture/test-data loaders, test-only operators, temporary grants,
  sandbox integrations/policies/datasets, endpoints/secrets và activation settings
  khỏi shared implementation. Environment flag không thay auth hoặc business
  invariants; công cụ/quyền thử nghiệm không tự bật trên Production.
- User-facing deliverable cần toàn workflow với genuine data, Design System hiện
  hữu, responsive/accessibility, navigation, validation, role/resource-aware loading/
  empty/error/forbidden/retry, reload/persistence và cross-portal consistency. Không
  thay UI thật bằng API PASS, mock/placeholder actions hay metrics/results bịa.

### 8.3. Retrospective có trọng tâm và remediation theo gap

Rà soát nhẹ M0–M2 theo actual develop/branch/worktree, canonical contract và evidence;
mỗi member phụ trách ownership của mình. M0: bootstrap/Compose, Identity/IAM/Staff,
Network/Coverage, catalog/tariff/Quote, obligations/custody, DB ACL/migration. M1:
Personal/Business, Merchant policy/consent/review/activation/entitlement, multi-Parcel
Booking/Label, Intake/Receipt/Custody/Tracking, snapshots và obligations. M2:
Inventory/Sorting/Draft/Seal, exact-site/action permissions, DB functions/ACL,
current custody, concurrency/audit/replay và producer output cho M3. Không suy ra
toàn M0–M2 đã COMPLIANT chỉ từ một số source/tests hoặc một member.

Trong evidence/PR hiện có, phân loại đúng phạm vi đã kiểm:
`COMPLIANT`, `REMEDIATION_REQUIRED`, `POLICY_DEPENDENT`, `DEFERRED_HARDENING`,
`BLOCKED`, `NOT_APPLICABLE`. Đây là classification compliance, **không** thêm Task
Status ngoài năm trạng thái tại README. Mỗi finding ghi Task/Increment + owner,
exact file/function/config/contract/evidence, root cause/impact, smallest safe
remediation, authority/dependency, verification cần thiết và ảnh hưởng DoD.

Phân biệt critical gap (security/privacy/integrity/business correctness/current
acceptance), functional gap, portability gap và future hardening. Ưu tiên critical
gap đang ảnh hưởng integration; chỉ sửa đúng ownership/authority, phối hợp cross-
domain qua PR hiện có. Không mặc định implementation cũ sai, reset DONE về TODO,
hủy evidence hoặc refactor/rerun toàn Milestone. Chỉ mở lại Task/Increment/E2E bị
ảnh hưởng khi material gap làm mất điều kiện DoD; giữ historical evidence. Ghi
functional/portability remediation vào task/PR phù hợp; hardening tương lai chưa
thuộc accepted DoD không tự thành blocker mọi task hiện tại.

Áp dụng trực tiếp cho M3–M4 đang làm và từ design/contract đến acceptance của M5–M6.
Giữ checkpoint/WIP, cohort/volumes và producer facts; không chặn mọi công việc mới
để audit hết source cũ. Không suy Seal thành handover/IN_TRANSIT, assignment thành
custody/release, arrival thành receiving, hoặc operational event thành tiền/POD.

### 8.4. Reproducibility, acceptance và readiness

Tái sử dụng scripts/operators hiện hữu để giữ cùng canonical schema, compatible
source, migration ordering, approved reference data/policies, bootstrap/readiness
và cleanup tái lập được cho ba thành viên. Không yêu cầu ba DB có dữ liệu nghiệp
vụ giống hệt; cross-portal E2E phải dùng cùng compatible integration target và
genuine shared records. Không ghép acceptance từ ba DB thành một integrated E2E.

Synthetic data chỉ là input LOCAL/TEST; các thao tác, producer events, custody,
tracking, financial facts, POD và notification outcomes phải genuine. Giữ full
DoD tại mục 5–6: UI/Mobile khi áp dụng, API/PG read-back, security/negative,
concurrency/replay/rollback, required CI, legal merge và postmerge verification.
Reuse evidence tương thích, chỉ chạy verification còn thiếu/bị ảnh hưởng; không
claim DONE từ source/contract-ready, fixture/API hoặc CI PASS riêng lẻ.

Khi hoàn thành M0–M6, đánh giá functional completeness và stable integration/
STAGING candidate: genuine scope/E2E, UX/UI, security/privacy, integrity,
reproducible deployment, representative performance, backup/restore, monitoring
và user/deployment docs theo canonical scope/DoD. Tách điều kiện release/hardening
còn thiếu; không tự gọi Production-ready hoặc mở rộng commercial authorization.
Không tạo audit package, bootstrap framework, board hoặc nguồn trạng thái trùng.
