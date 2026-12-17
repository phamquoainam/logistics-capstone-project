# Workflow V3 — 3 thành viên, không thêm thủ tục hành chính

Khi chọn việc và đánh giá Full DoD, tra [Release Scope](README.md#release-v1)
rồi đối chiếu trạng thái task, increment và evidence. Xác minh cả phần dùng chung của
task hoãn. Ghi phạm vi đã nghiệm thu vào evidence hiện hành, không đánh dấu DONE cho
phần hoãn hoặc dùng kết quả v1.0 thay full backlog.

Một Task ID, một Owner chính, một feature branch chính khi có work; chia increment/branch nhỏ nếu cần tích hợp độc lập. Giữ canonical functional ownership và100legacy IDs theo TASK-MAPPING; không dùng Task Pack đề xuất để chuyển Finance sang Triết. Theo chỉ thị integration hiện tại, sau normal merge vào develop, [Task Directory](README.md) thay Team Execution Calendar là bảng trạng thái duy nhất; calendar giữ lịch sử. Lean đã active từ PR66; không có vòng xác nhận hành chính mới cho lần đổi địa chỉ này. Trạng thái phản ánh evidence thực tế theo bảng dưới, không phải chuỗi bước bắt buộc. WIP 1–2 task/người. Có thể hỗ trợ cùng task bằng branch nhỏ, tránh sửa cùng module/file shared.

## Git và phát triển

Đối chiếu actual origin/develop và worktree, assessment trước khi tạo branch. Khi còn implementation/verification cần thay đổi, mở hoặc tái sử dụng branch phù hợp `feature/<task-id>`; DONE hợp lệ không cần branch mới. Pull Request + required CI, merge theo quyền và branch rules đang hiệu lực. Không tạo reviewer/approval mới; không bypass review/branch protection nếu repo hiện vẫn bắt buộc. Chỉ owner có thẩm quyền thay đổi rules. Không giả approval hoặc xóa lịch sử.

Tôn trọng scope prompt: Task ID cụ thể chỉ thực hiện task đó; chọn task khác khi prompt giao chuỗi/next-task cho phép. Khi blocked vẫn làm increment độc lập hợp lệ trong scope. Thống nhất shared API/model/event/migration version trực tiếp với member liên quan. Không tự đặt business policy chưa có; giữ business approvals trong sản phẩm (Merchant, finance, claims) và runtime authorization.

## Production-oriented delivery và retrospective compliance

Áp dụng [mandatory standing instructions tại AGENTS mục 8](../../AGENTS.md#production-oriented-delivery)
cho toàn bộ M0–M6, kể cả source đã DONE. LOCAL/TEST là giới hạn authority/activation,
không phải lý do giảm chuẩn core business implementation. Accepted policy/ADR gates
và Lean Workflow vẫn giữ; chỉ thị không tự cấp Production hoặc DB/IAM authority.

Khi tích hợp quy định hoặc resume task liên quan, assessment có trọng tâm phải
phân biệt scope đã kiểm/chưa kiểm, intentional environment policy với accidental
core coupling, và critical/functional/portability/future-hardening gap. Ghi exact
source/evidence, affected Task/owner, smallest remediation và acceptance trong PR/
evidence hiện có; dùng classification mục 8, không thêm board/status/audit package.
Giữ acceptance tương thích; chỉ mở lại phần có material gap làm mất DoD. Rà soát
và remediation domain khác do owner tương ứng, phối hợp qua collaboration PR.
Ưu tiên gap chặn integration và tiếp tục work độc lập được giao, không audit lại
toàn repo hoặc dừng M3–M4 chỉ để kiểm tất cả M0–M2.

<a id="brownfield-assessment"></a>
## Existing Implementation Assessment

Trước khi bắt đầu, tiếp tục hoặc lựa chọn bất kỳ Task/Increment/Milestone nào:

1. Đọc Task Directory, toàn bộ Task Specification gồm Repository Binding (mục7), TASK-MAPPING, canonical specs, dependencies và DoD liên quan. Task cha và increment có ranh giới nghiệm thu riêng.
2. Kiểm tra actual origin/develop, feature branch/worktree/diff, source, UI, API, database migrations, tests, PR/CI, checkpoint và evidence trong phạm vi task cùng dependencies bị ảnh hưởng. Không mặc định code trên branch, runtime container và CI cùng revision.
3. Đối chiếu từng acceptance criterion: phần đã đạt và evidence; implementation còn thiếu; verification còn thiếu; blocker/owner/điều kiện tiếp tục. Ghi tóm tắt trong Evidence/checkpoint hiện có ở README hoặc PR; không tạo audit package hay bảng tiến độ khác.
4. Chọn hành động theo trạng thái thực tế dưới đây và đồng bộ khi xác minh có thay đổi. TODO không có nghĩa toàn bộ feature chưa tồn tại; TESTING không có nghĩa phải code lại. Khi resume chỉ đánh giá delta làm mất hiệu lực evidence, không bắt đầu assessment hoặc test lại phần còn hợp lệ.

<a id="state-driven-execution"></a>
## State-driven execution

| Status | Điều kiện đã xác minh | Hành động |
|---|---|---|
| TODO | Còn chức năng trong scope chưa triển khai; có thể đã có source/outputs hữu ích | Chỉ implement gap, reuse phần đã đạt |
| IN_PROGRESS | Có implementation đang thực hiện, chưa đủ scope sẵn sàng nghiệm thu | Tiếp tục source, branch, worktree và checkpoint hiện có |
| TESTING | Implementation của toàn scope Task/Increment đã sẵn sàng, còn điều kiện nghiệm thu | Hoàn tất criteria/test/runtime/CI/merge còn thiếu; chỉ sửa defect thực tế |
| BLOCKED | Có dependency, business contract, runtime hoặc quyền bắt buộc thực sự thiếu | Ghi blocker, owner và điều kiện tiếp tục; giải phóng blocker hoặc chọn work độc lập hợp lệ trong scope |
| DONE | Đầy đủ DoD, runtime, required CI, merge và integrated acceptance | Reuse evidence tương thích; bỏ qua implementation, branch mới và rerun không cần thiết |

Cho phép TODO → TESTING hoặc TODO → DONE khi assessment chứng minh đủ điều kiện; không ép đi lại IN_PROGRESS/TESTING đã đạt. Trạng thái parent xét toàn scope, không suy từ một increment PASS. Khi regression hoặc evidence không còn hợp lệ, mở lại đúng Task/Increment và E2E result bị ảnh hưởng; giữ lịch sử, không tự hạ trạng thái/evidence của member khác khi chưa đối chiếu công việc hiện hành.

## Evidence reuse và targeted verification

PASS evidence chỉ tái sử dụng khi source fingerprint/revision, contract, dependencies, môi trường và test scope còn tương thích. Khác SHA không tự làm evidence vô hiệu nếu diff/tree của phần chịu ảnh hưởng và môi trường được chứng minh tương thích; old-head CI không thay required checks của HEAD mới theo branch rules.

Chỉ implement phần thiếu, chạy case chưa chứng minh, regression bị ảnh hưởng và mandatory CI/acceptance. Không rebuild cả stack, rerun full regression hoặc tạo audit mới khi không có lý do kỹ thuật. Source-ready, scoped tests, mocks/fixtures không thay Full Runtime Acceptance. Nếu thiếu runtime evidence hợp lệ, chạy [Compose và consumer thật](RUNTIME-TESTING.md) theo scope: browser/Mobile, UX/UI, Backend/API/business outcome, PostgreSQL và cross-portal read-back. Không hạ assertions, security hoặc acceptance criteria để tạo PASS.

<a id="status-synchronization"></a>
## Task status synchronization và checkpoint

- README là nguồn trạng thái duy nhất cho Task/Increment. Ngay khi xác minh thay đổi thực tế, cập nhật đúng dòng: current status, branch/PR nếu có, commit SHA/evidence reference, criteria còn thiếu, blocker/owner và điều kiện tiếp tục. Dùng cột Evidence hiện có; không thêm status file. Không bịa branch/PR hoặc nghiệm thu chưa có.
- Đồng bộ qua commit/PR hiện có hoặc change-set phù hợp theo Git workflow; gộp cập nhật hợp lý, không tạo PR/commit riêng cho mọi thay đổi nhỏ. Không ghi đè WIP, trạng thái hoặc evidence của member khác; giữ historical failures và kết quả trước đó.
- Chưa merge vào develop: công bố checkpoint trên branch/PR tương ứng và ghi rõ `SYNC_PENDING`; local update không phải đã đồng bộ nhóm. Chỉ xác nhận `SYNCED` sau khi actual origin/develop chứa cập nhật. Các nhãn này mô tả publication trong Evidence, không phải trạng thái task thứ sáu.
- DONE chỉ tick sau post-merge acceptance có evidence thật. Đưa cập nhật DONE qua cơ chế tích hợp hợp lệ tiếp theo/PR batch phù hợp; không tick trước để dự đoán CI/merge, không commit thẳng protected develop hoặc bypass checks.
- Khi kết thúc, tạm dừng hoặc gián đoạn: bảo toàn source/branch/worktree; checkpoint ngắn trong README/PR hiện có ghi completed work, tests, current status, missing criteria, blocker và next action. Nếu chưa publish được, báo chính xác checkpoint còn local/pending và lý do.
- Khi nhận `Tiếp tục [TASK-ID]` hoặc `Tiếp tục [M-ID] — [MEMBER]`, khôi phục checkpoint, kiểm tra thay đổi liên quan rồi làm gap; không tạo task/branch lại hoặc lặp assessment/test còn hợp lệ.

## Definition of Done

- [ ] Đủ business scope/acceptance; không đổi mục tiêu để tick.
- [ ] UI/consumer thật, design system, role/scope, validation/error/loading/empty phù hợp. Không yêu cầu UI mới cho task hạ tầng/Backend-only.
- [ ] Backend/API và PostgreSQL đúng nghiệp vụ; security/invariants, negative cases và transaction/retry/race khi áp dụng.
- [ ] Docker Compose runtime đúng revision, browser/emulator hoặc consumer thật; kiểm happy path và negative cases, read-back DB, không dùng fixture làm full E2E.
- [ ] Relevant automated tests + required CI PASS, merge hợp lệ, integrated smoke/E2E đúng phạm vi; không có regression đã biết.
- [ ] Một record evidence trong PR hoặc link ở README, cập nhật `[x] DONE` sau tất cả tiêu chí.

N/A có lý do nếu không áp dụng. Không cần ký G7/reviewer mới nếu workflow cũ đã được thay thế hợp lệ. Increment có output kiểm chứng được có thể mở downstream trước parent DONE; không đánh dấu parent hoàn thành khi scope còn thiếu.

## Áp dụng cho docs-only và evidence reuse

Đối với change-set chỉ tài liệu: kiểm metadata48task,50wireframe, link/anchor, mapping,
ownership, prompt lookup và required CI; UI/DB mutation/runtime mới ghi N/A có lý do.
Đây là nghiệm thu change-set docs, không phải full DONE của business task. Không tạo
source changes, migrations hay automatic accounts để nghiệm thu tài liệu. Reuse
PASS evidence có cùng source/contract/dependencies; postmerge equal-tree verification
không đòi rerun nguyên full suite thủ công. Giữ automatic required develop CI.

Một task có source cũ vẫn phân loại theo gap thực tế trong bảng trạng thái; đọc Evidence và
mục7 trước khi code. Không coi TODO là thiếu toàn bộ feature, không coi CI xanh của
S1 là Pickup/POD/S2/S3/full spec PASS. Source paths/ports chỉ là reuse points khi
target implementation còn thiếu. Parent dependency được xét theo output trong
[Contracts](CONTRACTS.md), không theo trạng thái DONE đơn thuần.

## Milestone-first scheduling

Ưu tiên mốc chưa DONE sớm nhất M0–M6, output giải phóng critical path, rồi P0/P1/P2. Không waterfall: output verified có thể mở task mốc sau trước parent DONE. Task/increment dùng branch nhỏ; một branch cho cả Milestone không thay Git/CI/DoD từng change-set. Các case Mx-yy trong README bổ sung acceptance liên module, không thay test riêng hoặc nới full Task DoD. Theo đúng phạm vi member/mốc trong prompt, không tự nhận việc domain khác.

Bỏ qua deliverable DONE có evidence còn hợp lệ. Khi blocked, cho phép task độc lập ở mốc tiếp theo nếu nằm trong phạm vi đã giao; không đợi cả Task cha hoặc Milestone trước khi output cần thiết đã tích hợp và verified đúng contract. Sau mỗi Task/Increment DONE, đánh giá dependency vừa mở, đồng bộ dòng Task/Increment và E2E evidence Milestone liên quan tại README. Mốc chỉ DONE khi mọi deliverable bắt buộc đạt DoD đúng scope và genuine integrated E2E PASS trên develop tương thích.
