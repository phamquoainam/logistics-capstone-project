# Local/Test ordinary IAM onboarding — ADM-12

Authority: [ADR-0019](../architecture/decisions/ADR-0019-local-test-iam-invitations.md).
Đây là cấu hình source/test đã duyệt, mặc định tắt; không phải hướng dẫn triển khai
Production hoặc quyền thay đổi tài khoản/realm/mailbox hiện hữu.

## Hướng chạy theo lưu ý nhóm trưởng — Owner cung cấp 2026-11-26

Database dùng PostgreSQL; ảnh dùng Amazon S3; các dịch vụ ứng dụng chạy bằng
Docker Engine trong Docker Desktop. S3 là dịch vụ AWS bên ngoài, được backend
container truy cập qua cấu hình bucket/region và credential injection.

Đã có [bộ chạy Docker IAM cô lập](local-iam-docker.md) cho backend + frontend
IAM và PostgreSQL, kèm hộp thư thử. Dùng hướng dẫn đó để chạy thử thủ công.
Đây là preview Local/Test thuộc test source, chưa phải image Production.
Nhóm chưa cấp bucket/region S3; có adapter S3 không đồng nghĩa bucket đã được
cấu hình hoặc mọi chức năng ảnh đã dùng S3.

Các lệnh Node/Maven ở phần kiểm thử bên dưới là phương án verification đã có:
PostgreSQL chạy container, JVM/Node/browser chạy trên host. Chúng không phải
launcher Docker; bộ chạy thủ công được tách riêng ở liên kết trên, giữ HTTPS,
physical binding, runtime/operator separation và IAM bootstrap hiện hữu.
Không có bucket/credentials hoặc môi trường thật nào được tạo/chuyển đổi từ lưu ý này.

## Điều kiện runtime

Chỉ bật trên database Admin Local/Test đã được bind bằng cơ chế offline hiện hữu,
physical identity và SYSTEM realm đúng với `identity.local_admin_environment_matches`.
Realm phải ACTIVE và người thực hiện đang giữ đúng cặp IAM trong realm đó.
Không dùng demo database hoặc tài khoản chỉ có Admin READ, Customer hay Staff.
Không tự tạo binding, bootstrap, cấp quyền hay chạy SQL để vượt điều kiện.

Giữ cấu hình Identity hiện hữu theo [runbook security](production-identity-security.md):
identity/postgres profiles, direct HTTPS, exact origin, external RS256 JWK/issuer/
audience và limiter HMAC. Không bật prod/production/demo/migration profile;
`customer.rollout=SANDBOX`, `identity.admin-dashboard.environment=LOCAL` hoặc `TEST`,
`server.forward-headers-strategy=NONE`.

Hai boolean exact `true`/`false`, default `false`:

```properties
identity.iam-onboarding.enabled=false
identity.iam-onboarding.delivery-enabled=false
```

Sau khi chuẩn bị đúng môi trường và external keys, bật onboarding để cài ba API.
Nó bắt buộc có proof verifier/encryption rings hiện hữu, current key IDs và khóa
limiter riêng biệt. Dùng tên `customer.security.proof-verifier-keys`,
`customer.security.delivery-encryption-keys`, `customer.security.current-proof-key`
và `customer.security.current-encryption-key`; không lưu khóa trong Git hoặc log.
Hikari pool tối thiểu2, acquisition timeout không quá10 giây.

Delivery chỉ bật cùng onboarding và approved transport. Reuse `customer.smtp.*`;
`identity.security.origin` phải bằng `customer.security.origin`. Kiểm thử tự động
dùng TEST_LOOPBACK đến hộp thư thử riêng; không tự chọn provider/mailbox thật.
Không bật delivery nếu chưa có quyền sử dụng mailbox đó.

Maintenance chạy riêng mỗi giây, tối đa1000 row/tick, kể cả khi delivery tắt.
Nếu purge lỗi, binding mất hiệu lực hoặc maintenance quá5 giây không thành công,
issuance fail closed. Chỉ log finite status; backlog không phải cam kết xóa vật lý
đúng hạn ở MVCC/backups. Sender tối đa10 claim/tick, giữ lease/retry30 giây và3 lần.

## Luồng giao diện

1. Đăng nhập IAM ở `/admin/login`, mở `/admin/security/staff?tab=provisioning`.
2. Nhập username chính xác (không trim/normalize), display name và email. Xác nhận
   rõ quyền IAM cùng realm; không có role Courier/Station/Finance trong form này.
3. 201 xác nhận account, ETag và Location. PENDING_ACTIVATION/queued chưa có nghĩa
   thư đã gửi hoặc tài khoản đã hoạt động.
4. Trong danh bạ, mở tài khoản pending để gửi lại: cần lý do, version và operation
   key. 202 chỉ xác nhận yêu cầu. Resend thu hồi proof chưa dùng và tạo lời mời24h.
5. Người nhận mở link `/admin/iam/activate#token=v1.<selector>.<verifier>` từ thư.
   Fragment được xóa trước mọi khôi phục phiên. Dùng phiên trình duyệt riêng;
   không gửi link cho người khác hoặc dán token vào URL query/log.
6. Đặt mật khẩu ít nhất15 Unicode code points, tối đa72 byte UTF-8. 204 xác nhận
   kích hoạt; sau đó đăng nhập riêng. Không tự tạo session hoặc cấp thêm role.

Lời mời IAM dạng bare verifier cũ không được đoán/tra quét; quản trị viên có quyền
phải gửi lại qua operation hiện hữu. Dedicated Admin/Root `/admin/activate` và
Staff có luồng khác, không đưa proof của các luồng đó vào IAM activation.

## Lỗi và kiểm chứng

Mất phản hồi hoặc infrastructure5xx sau POST: giữ nguyên key/body/If-Match và chỉ
explicit retry. UI khóa chỉnh sửa trong trạng thái chưa rõ kết quả; không tự tạo
key khác, đọc thấy account tương tự rồi coi là receipt, hoặc báo thành công từ202.
Không tự retry login/refresh. 412 cần đọc lại version và review;429 cần chờ.

Theo [ADR-0020](../architecture/decisions/ADR-0020-iam-invitation-unavailable-contract.md),
ba operation cấp/gửi lại/nhận lời mời đã khai báo503 SERVICE_UNAVAILABLE, envelope
lỗi và header no-store/X-Request-Id. Lỗi storage/maintenance không bị đổi thành
400/401 hoặc429 giả. Request/success/business policy và các operation khác giữ
nguyên. Contract và luồng HTTPS thật đã kiểm chứng; đây chưa phải production-ready.

## Kiểm thử HTTPS đầu cuối trong fixture

Kịch bản `IdentityGrantApplicationTests#iamOnboardingRealHttpsBrowserLifecycle`
tự tạo owned PostgreSQL18, Root fixture qua cơ chế canonical, server TLS, proof/
keys tổng hợp và SMTP loopback. Browser dùng bản build Customer hiện hành, kiểm
chứng pin/hostname trước khi chạy, không mock/intercept API hoặc bỏ qua TLS chung.

Sau khi có Node24.13.0/npm11.6.2, Java21 và Docker Engine, chạy từ repo root:

```powershell
npm.cmd --prefix app/frontend/web run build:customer
$env:TASK_C_EXECUTION_ID = [guid]::NewGuid().ToString()
$env:TASK_C_PRIVATE_DIRECTORY = Join-Path (Get-Location) ('.demo/iam-https-' + $env:TASK_C_EXECUTION_ID)
New-Item -ItemType Directory -Path $env:TASK_C_PRIVATE_DIRECTORY | Out-Null
Push-Location app/backend
try {
  .\mvnw.cmd --batch-mode --no-transfer-progress -Ptestcontainers-postgres '-Dtest=IdentityGrantApplicationTests#iamOnboardingRealHttpsBrowserLifecycle' test
} finally {
  Pop-Location
}
```

Không dùng directory cũ cho một lượt test mới. Edge được dùng trên Windows;
Chromium đã cài theo workflow trên Linux. Credential/log/proof fixture chỉ nằm
trong private directory được bỏ qua bởi Git; không gửi các file đó cho người khác.
Harness đóng đúng process/context/database/container/volume thuộc lượt test.

Evidence hiện hành và lệnh kiểm thử nằm trong
[implementation](../implementation/admin-personnel-security-v1.md).
PostgreSQL fixture tự tạo database/roles/account tổng hợp và cleanup theo lifecycle
được duyệt. Không dùng test kết quả để cấp quyền mở môi trường hoặc gửi thư thật.
