# D9 — Thông báo phân công thẩm định hiện hành

Owner đã duyệt D9A–D9C ngày 2026-11-27. Xem
[ADR-0025](../architecture/decisions/ADR-0025-current-assignee-admin-notifications.md),
[API](../../contracts/openapi/admin-work-notifications.yaml) và
[evidence](../implementation/admin-work-notifications.evidence.md).
Đây là projection phân công hiện hành; không phải inbox lịch sử hoặc full ADM-17.

## Mở đúng luồng

Dedicated SYSTEM Admin cần entry + Merchant read, và một POLICY scope hiện hành
chứa cả task.read, application.read, application.review. Backend kiểm tra lại
current session, physical Realm/environment, scope và người được giao việc.
IAM Root, Staff, Customer, Technical-only hoặc Auditor-only không kế thừa quyền.
Không cấp thêm grant vào hai bộ preview để làm màn hình xuất hiện.

Trong môi trường Local/Test đã cấu hình đúng, mở
`/admin/account?tab=notifications` → **Thông báo phân công của bạn**.
Mặc định lọc bảy ngày; có thể đổi thời điểm từ/đến, tối đa 31 ngày.
Chọn **Mở hồ sơ được phân công** để đọc lại hồ sơ và quyền thao tác hiện hành.
My Queue và audit giữ kiểm tra quyền riêng. Profile và đăng xuất dùng luồng có sẵn.

Chỉ thông báo ASSIGN_REVIEWER của current assignment/revision được trả về.
Phân công lại thay event/version; replay cùng lệnh không nhân đôi. Hồ sơ chuyển
NEEDS_INFORMATION hoặc nộp lại revision mới làm thông báo cũ rời projection.
READY_FOR_DECISION vẫn có thể còn thông báo phân công; không dùng số dòng này làm
số công việc chờ. Không có unread, mark-read, dismiss hoặc polling tự động.
Các nhóm quyết định, bảo mật, dịch vụ/mạng lưới, tích hợp và lịch sử báo thiếu nguồn.

Lỗi quyền/phiên, snapshot thay đổi hoặc nguồn không sẵn sàng xóa các dòng cũ.
Làm mới/lọc quay về trang đầu; các trang là projection hiện hành, không phải
snapshot cố định qua nhiều request. Không có tổng số thông báo hoặc delivery count.

## Cấu hình và kiểm thử

`notifications.admin-work-feed.enabled` mặc định **false**. Chỉ bật trên target
LOCAL/TEST vật lý phù hợp, SANDBOX, identity/customer/postgres, direct TLS,
forward-headers NONE và Merchant governance/business contact/step-up đã hợp lệ.
Startup từ chối opt-in sai môi trường/binding. Nguồn đọc không phụ thuộc SMTP.
Không có migration, role/code quyền, provider hoặc nguồn inbox mới.

Hai preview 8443/9443 hiện hữu không được tự bật flag, rebuild/restart, đổi tài
khoản/mật khẩu hoặc grant bởi D9. Code mới cần build trong target đã được quản lý
phù hợp; chỉ refresh trình duyệt không cập nhật image đang chạy.

Các lệnh kiểm chứng trong repository:

```powershell
node contracts/admin-work-notifications-review/validate.mjs
cd app/frontend/web
npm.cmd test -- work-notifications.spec.ts
npm.cmd run test:customer-ui -- work-notifications.spec.ts
```

UI unit dùng intercepted fixtures; không gọi đó là kiểm thử full stack.
PG/native dùng lifecycle testcontainers-postgres hiện hữu, TASK_C_EXECUTION_ID mới
và TASK_C_PRIVATE_DIRECTORY riêng cho mỗi lần chạy. Trong backend chọn:

```text
-Ptestcontainers-postgres
-Dtest=IdentityGrantApplicationTests#adminNotifications*+merchantV42RealHttpsReviewerFlow
```

Chạy qua pinned Maven/cache như evidence. Fixture tạo và dọn đúng tài nguyên sở
hữu; không dùng database URL của người dùng, không prune, reset hoặc Flyway repair.
