# Workflow V3 — 3 thành viên, không thêm thủ tục hành chính

Một Task ID, một Owner chính, một feature branch chính khi có work; chia increment/branch nhỏ nếu cần tích hợp độc lập. Giữ canonical functional ownership và100legacy IDs theo TASK-MAPPING; không dùng Task Pack đề xuất để chuyển Finance sang Triết. Theo chỉ thị integration hiện tại, sau normal merge vào develop, [Task Directory](README.md) thay Team Execution Calendar là bảng trạng thái duy nhất; calendar giữ lịch sử. Lean đã active từ PR66; không có vòng xác nhận hành chính mới cho lần đổi địa chỉ này. `TODO → IN_PROGRESS → TESTING → DONE`, `BLOCKED` ghi dependency cụ thể. WIP 1–2 task/người. Có thể hỗ trợ cùng task bằng branch nhỏ, tránh sửa cùng module/file shared.

## Git và phát triển

Từ develop mới nhất, inspect source/contract/schema/UI, tái sử dụng code, map ID cũ, mở branch `feature/<task-id>`, thực hiện task. Pull Request + required CI, merge theo quyền và branch rules đang hiệu lực. Không tạo reviewer/approval mới; không bypass review/branch protection nếu repo hiện vẫn bắt buộc. Chỉ owner có thẩm quyền thay đổi rules. Không giả approval hoặc xóa lịch sử.

Tôn trọng scope prompt: Task ID cụ thể chỉ thực hiện task đó; chọn task khác khi prompt giao chuỗi/next-task cho phép. Khi blocked vẫn làm increment độc lập hợp lệ trong scope. Thống nhất shared API/model/event/migration version trực tiếp với member liên quan. Không tự đặt business policy chưa có; giữ business approvals trong sản phẩm (Merchant, finance, claims) và runtime authorization.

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

Một task có source cũ nhưng thiếu full DoD có thể còn TODO/TESTING; đọc Evidence và
mục7 trước khi code. Không coi TODO là thiếu toàn bộ feature, không coi CI xanh của
S1 là Pickup/POD/S2/S3/full spec PASS. Source paths/ports chỉ là reuse points khi
target implementation còn thiếu. Parent dependency được xét theo output trong
[Contracts](CONTRACTS.md), không theo trạng thái DONE đơn thuần.

## Milestone-first scheduling

Ưu tiên mốc chưa DONE sớm nhất M0–M6, output giải phóng critical path, rồi P0/P1/P2. Không waterfall: output verified có thể mở task mốc sau trước parent DONE. Task/increment dùng branch nhỏ; một branch cho cả Milestone không thay Git/CI/DoD từng change-set. Các case Mx-yy trong README bổ sung acceptance liên module, không thay test riêng hoặc nới full Task DoD. Theo đúng phạm vi member/mốc trong prompt, không tự nhận việc domain khác.
