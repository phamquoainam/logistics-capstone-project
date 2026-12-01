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

1. Kiểm tra `git status --short`, `git branch --show-current`, actual origin/develop, HEAD và worktree; hoàn tất Brownfield assessment trước khi quyết định tạo branch, implement hoặc test. Bảo toàn thay đổi của người dùng/thành viên khác; không reset, xóa WIP, force-push hoặc commit thẳng main. Chỉ tạo `feature/<task-id-lowercase>` từ develop mới nhất khi có work còn thiếu và cần branch; tái sử dụng branch/checkpoint khi resume. DONE với evidence còn hợp lệ: bỏ qua implementation, branch creation và rerun không cần thiết.
2. Plan ngắn, bind đặc tả vào source paths, Portal/menu/route, actual OpenAPI, permissions, schema/migration và Compose config. Tái sử dụng chức năng đã có; không tạo module/API/engine trùng. Viết test trước hoặc cùng implementation. Chia increment nhỏ nếu cần, không hạ full feature acceptance.
3. Frontend: thực hiện theo wireframe, Design System hiện hành và UX/UI Standards; được điều chỉnh layout cho thực tế nhưng giữ scope, behavior, role và DoD. Một hành động chính rõ ràng; table/form/filter theo nhu cầu, loading/empty/error/success/forbidden, responsive và accessibility phù hợp. Không KPI/biểu đồ/card trang trí, hardcoded metrics, fake events, filter không có API hoặc AI slop. Không tạo UI vô nghĩa cho task Backend-only/hạ tầng.
4. Backend/DB: đúng business workflow, API, validation, auth/scope, state transitions, transaction, constraints, idempotency, concurrency và audit theo phạm vi. Chạy lint/typecheck/build/test/migrate phù hợp; không thay required suite bằng targeted tests. Ghi kết quả thực, sửa lỗi trong scope và kiểm thử lại. Cập nhật `docs/quality/traceability.md` và ADR nếu có design change theo yêu cầu hiện hành; không thêm tài liệu trùng lặp.
5. Runtime acceptance theo mục 5. Khi local acceptance đạt, commit/push/PR nếu được phép; required CI PASS và merge hợp lệ theo quyền/rules thực tế. Sau merge kiểm actual develop và integrated runtime. Không bypass hoặc báo merge khi chưa merge.
6. Chỉ tick DONE khi DoD đạt đầy đủ (mục 6). Khi tất cả deliverable bắt buộc của mốc đã đủ, chạy các case tích hợp trong README nếu thuộc scope được giao; lưu evidence mốc và suy ra DONE. Không đòi chữ ký/gate hành chính mới sau activation hợp lệ. Nếu còn lỗi hoặc thiếu runtime, giữ TESTING/BLOCKED đúng thực tế; chỉ block phần phụ thuộc, tiếp tục executable work trong scope. Không dừng ở plan/checkpoint khi còn việc hợp lệ; không polling vô hạn hoặc lặp audit/test không cần thiết.

Thực thi theo [trạng thái và evidence đã xác minh](docs/tasks/WORKFLOW.md#state-driven-execution), không ép đi lại các trạng thái trung gian. Chỉ implement gap, test phần chưa chứng minh/ảnh hưởng và giữ mandatory CI/acceptance. Đồng bộ ngay thay đổi trạng thái Task/Increment cùng SHA/evidence, branch/PR, criteria còn thiếu và blocker tại README theo [quy trình đồng bộ](docs/tasks/WORKFLOW.md#status-synchronization); chưa merge thì ghi synchronization pending trên branch/PR, không coi local là đã đồng bộ nhóm. Checkpoint/resume dùng README/PR hiện có, không tạo board hoặc approval chain mới. Sau mỗi DONE, đánh giá output vừa giải phóng và Milestone liên quan; giữ scope được giao và full runtime DoD.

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
