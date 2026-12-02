# ArgoPost — Student Project Lean Workflow

**Ngày:** 01/12/2026 · **Phạm vi:** phát triển đồ án trong development/test cô lập.
**Transition:** ĐỀ XUẤT, CHƯA CÓ HIỆU LỰC cho tới điều kiện mục 1.

## 1. Chuyển đổi một lần

Theo chỉ thị của Nam, dùng một PR cho amendment này. Nam, Hoàng và Triết xác nhận
cùng nội dung một lần trong PR theo quy định nhóm hiện hành; không ký thay hoặc
suy ACK cũ thành xác nhận. Workflow tự có hiệu lực từ lúc PR được merge hợp lệ
vào develop sau các xác nhận đó. PR lưu references và thời điểm, không cần một
commit/PR kích hoạt khác. Trước đó quy trình cũ vẫn áp dụng.

Từ thời điểm có hiệu lực, tài liệu này thay thế các thủ tục phát triển xung đột
trong AGENTS, delivery principles, ba Member assignments, playbooks và các
checkpoint: phân loại L1/L2/L3, chỉ định writer/reviewer mỗi task, mandatory
independent/security/human review, ma trận reviewer, exact/protected-delta
approval chain, approval packages và chữ ký G7/ba thành viên cho mỗi Slice.
Không yêu cầu lại các approval đã bỏ. Giữ nguyên lịch sử/evidence; G7 cũ là
historical, yêu cầu thủ tục được supersede, không sửa thành historical PASS.

## 2. Ownership và phối hợp

- **Nam / V1-A:** Orders, Customer/Commercial và các Task ID được giao.
- **Hoàng / V1-B:** Network, Operations, Inventory, Sorting, Manifest, Transfer,
  Hub Receiving và các Task ID được giao.
- **Triết / V1-C:** Dispatch/Courier, Mobile, Delivery và các Task ID được giao.

Phạm vi và Task ID lấy từ ba Member assignments; không đổi functional split.
Mỗi người chủ động thiết kế, implement FE/Mobile/BE/API/DB/security, test, sửa
lỗi, refactor và tích hợp trong domain; không cần approval/assignment mỗi task.
Làm song song bằng feature branch/worktree riêng. Không cùng ghi một file/index;
trao đổi ngắn khi trùng shared file hoặc migration number, không mở writer matrix.

Khi ảnh hưởng shared API/DTO/schema/state machine/event/config hoặc consumer,
thông báo trong PR/task đang có về delta, compatibility và dependency. Giải quyết
đúng nội dung xung đột với thành viên bị ảnh hưởng. Contract/ownership rõ thì
triển khai ngay; không chờ cả nhóm duyệt. Không sửa private domain khác để né port.

## 3. Task và Git

Chỉ dùng **TODO, IN_PROGRESS, TESTING, DONE, BLOCKED**. BLOCKED ghi dependency thật,
nguyên nhân, người xử lý và hành động cần thiết; tiếp tục task độc lập khác.
Theo chỉ thị integration Task Directory01/12/2026, sau khi change-set được merge hợp lệ vào develop, bảng tiến độ duy nhất là [Task Directory](../../tasks/README.md). [Team Execution Calendar](ArgoPost_V1_Team_Execution_Calendar_2026-11-29_to_2026-12-07.md) giữ lịch sử/forecast; không ghi tiến độ song song. Đây chỉ là chuyển nguồn trạng thái, không đổi functional ownership hoặc required gates.
Các checkpoint/approval packages cũ chỉ là historical evidence, không thêm bản mới.

`develop → feature branch → implementation → relevant local tests → PR → required CI PASS → merge → integration verification`.
Người phụ trách được merge phần đã giao khi tests/required exact-revision CI PASS,
không conflict/lỗi nghiêm trọng/shared-contract break và quyền/rules cho phép;
không bắt người khác approve nếu repository cho phép. Không admin bypass, force
push, xóa/reset/stash WIP hoặc giả approval. Giữ required automated checks và
chống force-push/deletion. Admin chỉ đổi setting thực sự cần bằng quyền hợp lệ.

## 4. Một checklist nghiệm thu kỹ thuật

Giữ các tiêu chí có giá trị của G0–G6, bỏ thủ tục chữ ký/package. DONE cần đủ
các điều kiện áp dụng, hoặc giải thích ngắn vì sao một check không áp dụng:

1. Đúng requirement/AC, shared contract và ownership; reuse source/evidence còn hợp lệ.
2. Backend/state/validation/error handling đúng; auth/current grants và owner/Org/
   facility/site scope; privacy, idempotency/replay/race, không fake business fact.
3. DB thật: persistence, constraints/guards/ACL, atomicity/rollback; migration
   forward-only, cold/upgrade/checksum khi liên quan. Không sửa migration đã áp dụng.
4. Web/Mobile thật nối Backend/HTTPS/PG18, persisted read-back, navigation/actions,
   loading/empty/error/denied/conflict/retry/unknown, responsive và accessibility phù hợp.
5. Relevant automated tests/lint/typecheck/build PASS theo thay đổi/rủi ro; negative
   scope/revocation/replay/race/rollback khi liên quan. Required CI PASS, source
   tích hợp develop, integration/business-flow verification PASS, không regression nghiêm trọng.

PR/CI/tracker ghi source, command/run, kết quả và giới hạn đủ kiểm chứng; không
thêm acceptance package. Slice DONE khi toàn bộ mandatory Task ID và genuine
cross-portal E2E đạt; không bắt ba chữ ký mỗi Slice. Mock/fixture dùng development
và isolated tests phải ghi rõ; không thay real Backend/DB/physical workflow acceptance.
Không rerun unchanged full suite/audit hoặc dispatch CI trùng; không nới mandatory tests.

## 5. Security và quyết định thực sự cần thiết

Domain owner tự implement/test security, API, schema và migrations trong môi trường
development/test được phép, dùng test accounts/keys/credentials; không có chuỗi L3.
Giữ module boundaries, runtime RBAC/ACL, current scope, DB guards, genuine custody/
payment/event provenance, audit, secret protection và runtime separation of duties
(ví dụ Merchant application phải được actor độc lập review). Không đọc private SQL
chéo domain, tự mở quyền dữ liệu hoặc tạo transport/proof/state giả để vượt dependency.

Chỉ hỏi khi thiếu business rule quan trọng, shared contract xung đột, vượt ownership,
thiếu quyền/tài nguyên, trust/security policy chưa xác định, production/dữ liệu thật/
real credentials/provider hoặc thao tác phá hủy dữ liệu. Giải quyết đúng vấn đề;
không tự tạo source owner/key custodian hoặc bỏ DB/security requirements. Quyền
Git/DB/tools/cloud thực tế không được mở bởi tài liệu này; không bypass access denial.

## 6. Tiếp tục delivery

Giữ evidence S1 đúng source và kết quả CI thực tế; G7 hành chính không còn chặn
sau activation, nhưng CI FAIL/defect thật vẫn chặn DONE. S2 Inventory-first →
Sorting/Manifest/Seal và S3 Transfer/Hub/NER/Tracking giữ đúng hard dependencies;
task độc lập S2–S8 chạy song song. Workflow không giải quyết thay business/source gap.
Báo cáo chỉ: task xong/đang làm, actual tests, integration, real blockers, next task.
