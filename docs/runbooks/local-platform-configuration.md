# D8 — đọc cấu hình khởi động Local/Test

Owner đã duyệt D8A–D8C ngày 2026-11-27; xem
[ADR-0024](../architecture/decisions/ADR-0024-local-test-startup-configuration-read.md).
Trang `/admin/platform/configuration` thuộc mục7, ADM-13. Chỉ dành cho dedicated
SYSTEM Admin có cả `ADMIN_DASHBOARD_READ` và `ADMIN_TECHNICAL_READ` đang hiệu lực,
trong đúng physical Admin binding. IAM Root, Staff và Customer không tự có quyền.

Reader mặc định tắt: `platform.admin-configuration-read.enabled=false`. Opt-in chỉ
được cấu hình trước startup với identity/postgres, SANDBOX, LOCAL/TEST, direct TLS,
forwarded NONE và physical binding hợp lệ. Sai isolation hoặc binding khi opt-in
phải fail startup. Không tự cấp grant/bind realm để làm menu sáng lên.

## Cách sử dụng trong deployment đã được cấu hình hợp lệ

1. Đăng nhập dedicated Technical Admin của deployment đó, mở **Nền tảng & Tích hợp
   → Cấu hình & Feature Flags**.
2. Xem môi trường, thời điểm chụp tại startup và thời điểm đọc của server. Danh
   sách chỉ gồm tám key đã review, owner, BOOLEAN, phân loại metadata không bí mật
   và trạng thái **được cấu hình bật/tắt**. Đây không phải chứng minh feature đã
   được cấp quyền, worker healthy, SMTP gửi thành công hoặc rollout đã được duyệt.
3. Tìm key/chọn owner là lọc cục bộ; không query giá trị môi trường khác. **Làm mới
   cấu hình** đọc lại cùng snapshot startup. Thay đổi config cần restart deployment;
   không có save/toggle hoặc tự reload Environment từ màn hình.
4. Link **Xem tình trạng API quản trị** mở nguồn health hiện hữu. Sau đó mở
   **Tài khoản & Công việc → Profile**, kiểm tra quyền của mình và đăng xuất.
5. Khi refresh lỗi/quyền bị từ chối/response sai, dữ liệu cũ được đóng. Cờ tắt khác
   nguồn unavailable; version, approval và scheduled rollout vẫn thiếu nguồn.

Hai bộ preview người dùng tại8443/9443 giữ nguyên dữ liệu và grants. Launcher
`iam-docker.ps1`/`staff-docker.ps1` không bật D8 và không tự tạo Technical Admin.
Không dùng IAM Root hiện có để kỳ vọng reader này trả200.

## Kiểm thử tích hợp cô lập đã được cho phép trong D8

Chạy từ root repository với Docker Desktop/Engine đang hoạt động:

```powershell
docker build --file infra/docker/iam-local.Dockerfile --tag argopost-configuration-check:local .
node scripts/dev/verify-configuration-docker.mjs --owned-local-configuration-check
```

Dùng Node24.13.0 và Edge đã có trên Windows. Verifier tạo project riêng
`argopost-configuration-check-<random>`, ports20443/20025 và bốn volumes riêng.
Nó không dùng instance/pointer, passwords hoặc thư của hai bộ preview hiện hữu.
Image tag riêng không ghi đè `argopost-iam-preview`/`argopost-staff-preview`.

Root và Staff được xác minh/đặt mật khẩu qua UI và SMTP loopback của fixture;
Realm activation là lệnh operator riêng. Technical Admin và entry-only Admin
được provision qua offline operator hiện hữu với đúng purpose, rồi nhận invitation
và tự kích hoạt/đăng nhập thật. Operator tạo hai invitation này chỉ chạy khi
explicit owned-instance marker khớp. Không có default password/direct grant seed.
Backend web vẫn dùng runtime DB role. Browser chỉ tin SPKI của cert fixture;
trusted CA và wrong-hostname denial được kiểm tra riêng, không trust-all.

Verifier kiểm tra đọc cấu hình/refresh/filter/mobile/keyboard, health/account/
logout, IAM403, entry-only403 và Staff401. Bộ unit/HTTP/PG kiểm tra phần không
phụ thuộc trình duyệt như source invalid, expiry/final denial, concurrent revoke,
timeout recovery và không ghi audit/idle. Fixture này không nghiệm thu quy trình
vận đơn hoặc Production rollout.

Artifacts dưới `.demo/menu6-review/<owned-project>/`: `safe-result.json`,
`safe-configuration-response.json`, `safe-cleanup.json`, screenshot. Private
credentials/cert artifacts chỉ ở thư mục ignored; không chia sẻ hoặc commit.
`finally` dọn đúng project/volumes đã tạo, kiểm tra không còn tài nguyên cùng label.
Không chạy prune, xóa volume preview, sửa migration hoặc Flyway repair.

Phạm vi vẫn readonly: versioned registry, approval/change window, rollout theo
role/Organization, kill switch, rollback/break-glass cần contract/source riêng.
Staff-list/audit vẫn tạm dừng theo quyết định trước của Owner.
