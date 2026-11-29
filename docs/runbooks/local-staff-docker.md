# Chạy thử tra cứu Staff CSKH bằng Docker riêng

Owner yêu cầu thực hiện môi trường Docker Staff riêng ngày2026-11-26, sau khi
duyệt D4 và giữ danh sách tạm dừng. Bộ này cho bạn tự kích hoạt Root và Staff qua
email rồi tra cứu masked Staff detail. Nó không chuyển đổi stack IAM đang dùng.

## Địa chỉ và khởi động

Từ PowerShell tại thư mục `logistics-capstone-project`, với Docker Desktop đã
báo Engine running:

```powershell
.\scripts\dev\staff-docker.ps1 up
.\scripts\dev\staff-docker.ps1 status
.\scripts\dev\staff-docker.ps1 info
```

Lệnh up build frontend/Java bên trong Docker, tạo project và volume riêng rồi chờ
app/PostgreSQL/inbox healthy. secrets/setup exited(0) là hoàn thành khởi tạo.
Trình duyệt chạy trên host; không chạy JVM/Node ứng dụng riêng trên host.

| Nguồn | Địa chỉ |
|---|---|
| Admin của bộ Staff | https://127.0.0.1:9443/admin/login |
| Staff activation/login | https://127.0.0.1:9443/staff/login |
| Tra cứu Staff | https://127.0.0.1:9443/admin/security/staff?tab=staff-directory |
| Hộp thư thử riêng | http://127.0.0.1:9025 |
| IAM cũ, giữ nguyên | https://127.0.0.1:8443/admin/login và hộp thư8025 |

Project có prefix `argopost-staff-`, state pointer nằm tại
`.demo/staff-docker/instance.json`; launcher IAM cũ dùng state/project riêng.
`info` chỉ in username Root, trạng thái tài khoản, UUID Staff và email thử; không
in password, proof hoặc secret. Không xóa pointer hoặc gán volume từ stack cũ.

HTTPS dùng chứng chỉ tự ký dành riêng cho loopback, hiệu lực một ngày như bộ IAM.
Khi trình duyệt cảnh báo, chỉ tiếp tục với đúng127.0.0.1:9443; không tắt TLS toàn
trình duyệt hoặc cài CA toàn hệ thống. Không xóa database để né chứng chỉ hết hạn.
Cổng9443 và9025 chỉ bind127.0.0.1.

## Lần đầu tự xác minh hai tài khoản

1. Mở hộp thư9025. Có hai thư riêng:
   **ArgoPost — Xác minh tài khoản quản trị** cho Root và
   **ArgoPost — Kích hoạt tài khoản CSKH** cho Staff.
2. Mở liên kết trong thư Root, tự đặt mật khẩu. Username được sinh riêng, nằm
   trong thư Root và output `staff-docker.ps1 info`. Root này khác Root ở8443;
   không dùng mật khẩu cũ nếu bạn chưa tự đặt cùng mật khẩu trên bộ mới.
3. Khi Root xác minh thành công, chạy:

   ```powershell
   .\scripts\dev\staff-docker.ps1 activate
   ```

   Lệnh offline chỉ bật realm sau khi Root thực sự xác minh và có mật khẩu.
   Không kích hoạt thay việc xác minh email.
4. Mở thư Staff bằng cửa sổ ẩn danh, theo liên kết `/staff/activate` và tự đặt
   mật khẩu Staff. Email đăng nhập thử là `staff-local@example.invalid`.
   Liên kết chỉ dùng một lần và hết hạn sau24 giờ. Không có mật khẩu mặc định.

Hai cửa sổ giúp tránh nhầm context. Staff dùng cookie/session/audience riêng,
không có quyền IAM/Admin hay quyền xử lý Ticket/Claim mặc định.

## Tra cứu chi tiết

Chạy `staff-docker.ps1 info`, sao chép `staffAccountId`. Đăng nhập Admin9443 bằng
Root của bộ mới, mở tab **Staff CSKH**, dán UUID vào **Mã tài khoản Staff** và
bấm **Tra cứu Staff**.

Sau khi Staff đã xác minh, kết quả cần hiển thị **Đang hoạt động**, **Danh tính
Staff đã xác minh**, email `s•••@example.invalid` và version hiện hành. Trước khi
xác minh, trạng thái chờ phải hiển thị đúng nguồn; không tự suy ra employment.
Employment, đơn vị/Station/Hub, MFA và phiên vẫn được báo chưa có nguồn.

Mã Root/IAM, UUID lạ hoặc sai phạm vi không được trả về detail Staff. Staff token
không gọi được API này; chuyển route hoặc sửa giao diện không tạo authority.
Tab không gọi API danh sách: list vẫn503, không xuất items hoặc bỏ audit, đúng
lựa chọn giữ D4B cũ. D4B-1 không được triển khai.

Bạn có thể đăng nhập Staff tại9443/staff/login để kiểm tra identity/session riêng.
Màn hình CSKH có thể báo thiếu nguồn hoặc quyền nghiệp vụ; bộ thử này không tạo
Organization, assignment, Ticket/Claim, SUPPORT_TRIAGE/HANDLE hay dữ liệu tài chính.

## Thư hết hạn và chạy lại

Khi tài khoản tương ứng còn chờ xác minh, có thể yêu cầu thư mới:

```powershell
.\scripts\dev\staff-docker.ps1 resend-root
.\scripts\dev\staff-docker.ps1 resend-staff
```

Mở thư mới nhất; proof cũ được thay thế qua operation hiện hữu. Đây không phải
cơ chế reset password của tài khoản đã kích hoạt. Thư chỉ đi vào Mailpit local,
không gửi đến mailbox thật.

```powershell
.\scripts\dev\staff-docker.ps1 stop
.\scripts\dev\staff-docker.ps1 up
.\scripts\dev\staff-docker.ps1 info
```

stop giữ nguyên volume DB/runtime/hộp thư. up lại không cấp account mới, reset
mật khẩu, phát lại proof hoặc tự bật realm. Không cần lặp activate nếu đã xong.
Không có reset/delete-volume command trong launcher này.

## Ranh giới bootstrap và runtime

Compose overlay `infra/compose/iam-staff-local.yaml` dùng cùng pinned build/runtime
với IAM nhưng image tag `argopost-staff-preview:local`, project, port và volume
riêng. `ARGOPOST_STAFF_PREVIEW=true` là mode test entrypoint tường minh; init chỉ
chấp nhận cluster PostgreSQL18 mới/rỗng. Mode được lưu trong bootstrap/runtime
state và kiểm lại khi setup/restart/operator: không thể dùng overlay để đổi bộ
IAM cũ thành Staff preview hoặc đổi ngược lại.

Khởi tạo qua migration hiện hữu đến V40, approved role prerequisites và các
operator/bind functions đã có. Schema owner bind Staff LOCAL trên database mới;
Staff operator là login tách riêng với Admin/realm operators. Chỉ tạo Root và một
SUPPORT Staff ở trạng thái chờ, với protected outbox/proof thật. Không seed
password/verified/ACTIVE, không cấp quyền nghiệp vụ hay sửa migration/ACL/policy.

Web runtime UID1000 chỉ mount runtime volume read-only, không có bootstrap/
operator/migrator credentials. Staff dùng ProductionStaffConfiguration/guard/
activation/sender hiện hữu, signing keys riêng với SYSTEM, physical Staff binding,
TLS/CSRF/refresh isolation hiện hữu. SMTP vẫn TEST_LOOPBACK127.0.0.1:1025 nhờ
Mailpit chia sẻ network namespace của app. Hộp thư có volume lưu riêng.

Image đóng gói test source hỗ trợ preview, không dùng cho Production. Đây là
Local/Test manual preview, không full platform/Local UAT/Production acceptance.
Chưa có S3 bucket/region và không kiểm thử upload ảnh trong bộ này.

## Kiểm tra tự động thay người dùng

Sau khi `staff-docker.ps1 up` đã build image, có thể chạy từ repo root:

```powershell
node scripts/dev/verify-staff-docker.mjs --owned-local-staff-check
```

Runner cần Node24.13.0, dependency Playwright hiện có ở frontend và Edge. Nó dùng
project `argopost-staff-check-<random>`, port19443/19025, database/volume mới,
và chỉ dọn project kiểm thử do nó tạo. Bộ Staff9443 và IAM8443 không bị dùng làm
fixture, không dùng mất lời mời hoặc đổi mật khẩu của người dùng. Nếu port thử
đang bận hoặc image chưa có, runner phải báo lỗi, không dừng container khác.

Các bước được kiểm tra: Root/Staff SMTP và UI activation, explicit Root realm
activation, login từng context, masked Staff detail và reload/mobile,401 khi
gọi chéo SYSTEM/STAFF, unknown detail404, list503, cookie Secure/HttpOnly/
SameSite, TLS pin và wrong-host denial, no browser storage, mode mismatch và
premature realm activation denial. API client chỉ trust certificate của fixture;
không có global TLS bypass. Kết quả an toàn là `safe-result.json` trong thư mục
`.demo/menu6-review/argopost-staff-check-*`; không chia sẻ file private credentials,
mail hoặc lỗi riêng. Runner này là local verification, chưa là hosted CI gate.
