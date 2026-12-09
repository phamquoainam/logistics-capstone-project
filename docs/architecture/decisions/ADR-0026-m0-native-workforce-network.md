# ADR-0026 — M0 native Courier và Network/Staff writes

Status: **ACCEPTED FOR LOCAL/TEST SOURCE/TEST IMPLEMENTATION**, Owner01/12/2026.
Authority: Owner yêu cầu cung cấp contract để hoàn thiện M0, sau đó xác nhận nguyên
văn **“Chốt M0-v1 LOCAL/TEST, triển khai tiếp”** đối với bốn lựa chọn trong
[contract M0-v1](../../../contracts/m0-foundation/README.md#1-quyết-định-cần-chốt-một-lần).

## Controlled amendment

1. ADR-0009: thêm fixed COURIER purpose/audience và cookie-free native JSON refresh,
   OS secure storage; reuse session/password/proof/outbox/revocation engine và
   các deadlines đã accepted. Browser auth/CSRF/cookies không đổi.
2. ADR-0019 NWS: thêm Courier admission và runtime registry/site-assignment commands
   qua public ports, current SYSTEM authority, same physical binding, audit/receipt,
   idempotency/version và transaction/revoke locks. Không expose operator credentials.
3. ADR-0021: new workforce API quản trị SUPPORT/OPERATIONS/COURIER; exact SYSTEM IAM
   pair được invite/state/site-scope trong Realm. Frozen ordinary IAM và SUPPORT
   directory/paused list giữ semantics và historical evidence.
4. Dedicated Admin chỉ có network write khi explicit ADMIN_NETWORK_WRITE grant
   cùng ENTRY/NETWORK_READ. Không tự nâng read grants. Coverage thuộc Merchant;
   Dispatch/Workflow dùng public ports, không thêm calculator hoặc DML private chéo owner.

Các schema/ACL/API/context/flag/acceptance chi tiết bị ràng buộc bởi contract trên.
Chỉ thêm migrations mới sau recheck stream; không sửa lịch sử. Source/test mặc định
tắt; chỉ isolated LOCAL/TEST + SANDBOX + physically bound HTTPS. Không production,
real accounts/grants/provider hoặc business handoff/POD/ledger giả.

## Execution và trạng thái

Được phép triển khai theo từng task branch và kiểm thử genuine consumer/API/PG.
Contract blocker được giải quyết; implementation, required CI, normal merge và
integrated acceptance vẫn phải hoàn tất. Không suy ra task/milestone DONE từ ADR.
DEV-01.a giữ evidence hiện hữu, không dựng lại nền tảng đã đạt. Mobile của Triết và
Pricing/coverage consumer của Nam giữ ownership và contract handoff riêng.
