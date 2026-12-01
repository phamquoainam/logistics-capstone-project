# Codex Project Instructions (must read before changing code)

Bạn đang làm việc trên nền tảng E-Logistics theo SDD. Ngôn ngữ trao đổi với nhóm: **tiếng Việt**, tên identifier trong code/API: tiếng Anh rõ nghĩa.

## Thứ tự tài liệu có thẩm quyền
1. Báo cáo DOCX do người dùng cung cấp, đặc biệt BR-01–21, FR và NFR tại Chương 2; state machine và domain model Chương 3.
2. `docs/prd.md`, `docs/principles.md`, `docs/domain/*`, `docs/architecture/*`, quyết định `ACCEPTED`.
3. `specs/<feature>/spec.md` → `design.md` → `tasks.md`.
4. Hợp đồng chuẩn OpenAPI/event sau khi được review; không tự phát minh field.

Nếu mâu thuẫn, **dừng và nêu xung đột**, không sửa nghĩa báo cáo im lặng. Các path/DTO/bảng ghi `[PROPOSED]` phải được duyệt trước khi làm production feature.

## Workflow bắt buộc
1. `git status --short`, `git branch --show-current`; không xóa/reset/force push code đang có, không commit thẳng main.
2. Đọc tài liệu feature, kiểm tra `docs/codex/definition-of-ready.md`.
3. Tạo plan ngắn cho **task đầu tiên chưa tick**; giải thích những file dự kiến đổi.
4. Viết test tương ứng trước hoặc cùng feature logic; implement ít nhất một vertical slice hoạt động thật.
5. Chạy lint/typecheck/build/test/migrate; báo chính xác lệnh, trạng thái pass/fail, lý do không chạy nếu vướng môi trường.
6. Chỉ đánh dấu task DONE sau khi chứng minh gate; cập nhật `docs/quality/traceability.md`, ADR nếu có design change.
7. Kết thúc trả summary: changed files, tests run, failing tests, dependencies, open questions, next task.

## Hard constraints
- Một Spring Boot backend artifact với nine domain modules, DDD ownership; không tự đổi thành microservices.
- Không import `othermodule.internal.*`; `workflow` phối hợp qua `api` cùng local DB transaction.
- Không bypass DB invariant bằng kiểm tra frontend, Redis lock, queue hoặc mock.
- Không tính số dư từ user body; không trừ tiền/hold tồn nhiều lần; không tự sửa closed reconciliation.
- Không chạy Flyway `repair` bừa bãi hoặc sửa migration đã triển khai; schema không cho Hibernate tự update.
- Không thêm JWT secrets/payment credentials hay sample PII thực; `.env.example` chỉ placeholders.
- Không tự chọn map/payment/storage providers ngoài decision log.
- Không tự ghi `DONE` nếu chưa chạy test thật, không bịa benchmark.
- Kích thước thay đổi phải nhỏ và kiểm chứng được. Nếu còn `BLOCKING`, ưu tiên foundation và spike.


## Student project workflow — one-time transition, 2026-12-01

Đọc [Student Lean Workflow](docs/implementation/v1-team/ArgoPost_V1_Student_Lean_Workflow.md).
Đây là amendment đề xuất, chỉ có hiệu lực theo điều kiện xác nhận chung và merge
tại mục 1; không tự coi branch này là policy đã được kích hoạt. Sau khi có hiệu
lực, workflow đó thay các gate hành chính cũ về L1/L2/L3, reviewer/writer assignment,
approval packages và G7/ba chữ ký trong development/test. Công việc kỹ thuật thông
thường trong domain không cần từng approval riêng. Giữ nguyên Task IDs, ownership,
required CI, runtime auth/SoD/ACL/privacy, DB/transaction invariants và quy tắc bảo
toàn source/evidence. Contract/business/trust chưa rõ vẫn cần giải quyết; workflow
không tự cho phép production, real credentials hoặc thay đổi dữ liệu thật.

## Canonical V3 — latest Owner direction, 2026-10-27

Đọc [delivery principles](docs/implementation/delivery-principles-v3.md), [index](specs/INDEX.md), [account-first decision](docs/decisions/customer-account-merchant-admission.md) và [portal coverage](docs/portal/group-ab-coverage.md). Phương pháp hiện hành: Spec-first → Spec-by-Spec → Full-stack End-to-end Delivery → Full Spec Acceptance; vertical slice chỉ decomposition nội bộ, không partial feature acceptance.

Explicit latest Owner business decision có precedence trước reference cũ; accepted security/architecture chỉ đổi qua controlled amendment. Canonical specs003–030 thay legacy/planning active tree;001/002 và accepted evidence giữ nguyên. Public registration chỉ personal account, Merchant application sau verified customer login, no Guest Owner/self-grant, no anonymous Shipment/no mandatory Recipient IAM. Exact schema/API/permission/provider còn proposal cần review trước code. Docs-only task không phải chỉ đạo implement vertical slice/runtime; không tự bắt đầu production coding. Menu→BC/REQ→owning spec→screen/API/data/current permission/test/delivery status; product portal acceptance cross-Spec riêng.

### ArgoPost project-wide North Star — mandatory read first
For every new task in any ArgoPost area (public/customer/ops/courier/finance/admin,
backend, DB or infrastructure), read the entire
`docs/implementation/ARGOPOST_PROJECT_NORTH_STAR.md` before planning, editing,
testing, or declaring completion. It is portal-neutral: do not default to Admin
or repeat a prior ADM-01 task. Use the Owner's latest explicit task as Section 5;
only the Owner may request edits to the current-task slot. Prioritize genuine
cross-portal Quote→Booking→Pickup→Station/Hub→Delivery/Return→Finance→Support E2E.
Inspect existing source and PASS evidence; avoid redundant implementation/tests.
Keep domain boundaries and security/transaction gates. This file does not expand
authority or permit deployments. If unreadable, report this before code changes.
