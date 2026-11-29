# Chạy thử mục 6 bằng Docker Desktop

Phạm vi: Local/Test IAM đã duyệt tại [ADR-0019](../architecture/decisions/ADR-0019-local-test-iam-invitations.md).
Đây là preview dùng dữ liệu thử riêng: danh bạ tài khoản IAM, cấp/gửi lại lời mời,
xác minh và đặt mật khẩu, đăng nhập, khóa/mở lại. Chưa nghiệm thu toàn bộ mục 6.

## Khởi động

Mở Docker Desktop, đợi **Engine running**. Mở PowerShell tại thư mục
`logistics-capstone-project` và chạy:

```powershell
.\scripts\dev\iam-docker.ps1 up
.\scripts\dev\iam-docker.ps1 status
```

Lần đầu Docker tải image, cài dependency và build; cần Internet. Node, Maven và
Java cho ứng dụng đều chạy trong Docker. Trình duyệt chạy trên máy bạn.
Lệnh `up` chờ health check thành công trước khi in địa chỉ.

| Thành phần | Địa chỉ / trạng thái mong đợi |
|---|---|
| Admin | https://127.0.0.1:8443/admin/login |
| Hộp thư thử Mailpit | http://127.0.0.1:8025 |
| `app`, `postgres`, `inbox` | running / healthy |
| `secrets`, `setup` | exited (0): tác vụ khởi tạo đã hoàn thành |

HTTPS dùng chứng chỉ tự ký dành riêng cho preview, có hiệu lực một ngày từ lần
khởi tạo. Trình duyệt có thể cảnh báo chứng chỉ: chỉ tiếp tục với đúng địa chỉ
loopback ở trên. Không tắt kiểm tra TLS toàn trình duyệt hoặc cài CA toàn máy.
Hết hạn chứng chỉ là giới hạn hiện tại của preview; đừng xóa volume database để
né lỗi chứng chỉ.

## Lần đầu: tự đặt mật khẩu Root

1. Mở Mailpit, tìm thư **ArgoPost — Xác minh tài khoản quản trị** mới nhất.
   Thư chứa tên đăng nhập được sinh riêng và liên kết xác minh; không có mật khẩu mặc định.
2. Mở liên kết `/admin/activate`, tự đặt mật khẩu (ít nhất 15 ký tự, tối đa 72 byte UTF-8).
   Liên kết chỉ dùng một lần, hiệu lực 24 giờ. Ghi nhớ tên đăng nhập trong thư.
3. Sau khi giao diện báo đã xác minh, chạy lệnh offline:

   ```powershell
   .\scripts\dev\iam-docker.ps1 activate
   ```

   Lệnh này chỉ thành công sau khi Root thực sự xác minh và đặt mật khẩu.
4. Đăng nhập Admin bằng tên trong thư và mật khẩu bạn vừa đặt.
   Mở https://127.0.0.1:8443/admin/security/staff để thử phần IAM của mục 6.

Nếu chưa nhận được thư hoặc liên kết hết hạn khi Root còn chờ kích hoạt:

```powershell
.\scripts\dev\iam-docker.ps1 resend-root
```

Đợi vài giây, mở thư mới nhất; liên kết cũ bị thay thế. Không dùng lệnh này như
cơ chế khôi phục mật khẩu của tài khoản đã kích hoạt.

## Thử cấp tài khoản IAM

Trong mục 6, tab cấp tài khoản IAM: điền username, tên hiển thị và email thử,
xác nhận cấp. Thư xuất hiện trong Mailpit (không gửi ra Internet). Mở liên kết
bằng cửa sổ riêng tư để người nhận đặt mật khẩu, sau đó đăng nhập riêng.
Thử gửi lại khi tài khoản còn chờ, kiểm tra link cũ bị từ chối; thử khóa tài khoản
và kiểm tra phiên của người nhận hết quyền. Mở lại yêu cầu đăng nhập mới.

Các tài khoản này dùng quyền IAM đã có; đây chưa phải hồ sơ nhân sự gắn site,
quản lý security incident, privileged review hoặc privacy/retention đầy đủ.

## Staff CSKH sau D4

Owner đã yêu cầu tạo bộ Docker Staff riêng sau checkpoint dưới đây. Dùng
[hướng dẫn Staff Docker](local-staff-docker.md) ở9443/9025 để thử positive lookup;
bộ IAM8443/8025 ở phần này vẫn được giữ nguyên, không bind hoặc chuyển đổi.

Owner đã duyệt D4A–D4C, sau đó yêu cầu giữ nguyên D4B và tạm dừng audit danh sách.
Vì vậy tab **Staff CSKH** hiện chỉ có **Tra cứu chi tiết Staff CSKH** bằng UUID
tài khoản được cung cấp từ quy trình Staff đã được cấp phép. Danh sách Staff
không được tải; API list trả503 và không đọc dữ liệu, không ghi audit thay thế.

Sau khi nhận bản Docker này, Ctrl+F5 rồi mở:
https://127.0.0.1:8443/admin/security/staff?tab=staff-directory

Root và `iam.test01` là tài khoản IAM, không phải Staff CSKH; không dùng các ID đó
làm ví dụ thành công. UUID hợp lệ cũng không tạo quyền hoặc tạo nhân viên mới.
Giao diện không có nút cấp/khóa/mở lại Staff; dữ liệu chi tiết chỉ đọc và email
đã được che tại backend. Employment, đơn vị/Station/Hub, MFA và sessions chưa có
nguồn và không được suy ra từ trạng thái ACTIVE.

**Giới hạn stack hiện tại:** launcher IAM không bật Staff Directory, không bind
Staff environment và không tạo Staff thử. Do đó trên stack này, nhập mã rồi tra
cứu sẽ báo **Chi tiết Staff chưa khả dụng**. Đây là thiếu cấu hình nguồn đã được
kiểm soát, không phải danh sách rỗng hoặc lỗi mật khẩu. Không cần activate Root
lại, reset dữ liệu hay dùng API IAM để tạo một tài khoản được gọi là Staff.

Để có positive lookup, môi trường Local/Test riêng phải có cả hai physical
Admin/Staff bindings cùng LOCAL hoặc cùng TEST, Staff SUPPORT đã được đăng ký
bằng offline provisioner hiện có, và flag `identity.staff-directory.enabled=true`.
Cần các profile identity/postgres, `customer.rollout=SANDBOX`, direct HTTPS
`server.ssl.enabled=true`, forwarded headers NONE và Admin runtime LOCAL/TEST.
Flag mặc định false; bật sai dependency phải fail startup. Không sửa volume cấu
hình private hoặc dùng nhãn environment thay physical binding. Việc chuẩn bị
nguồn Staff hiện hữu thuộc người vận hành có quyền; D4 không thêm quyền bind/
provision vào web runtime hoặc tự thay đổi stack người dùng.

Luồng positive đã được kiểm tra trên fresh owned PG18: mời Staff bằng SMTP thật,
canonical invitation acceptance, Root login, nhập Staff ID trong tab, xem masked
detail, rồi thu hồi phiên IAM. Chạy lại verification tự động từ repo root:

```powershell
npm.cmd --prefix app/frontend/web run build:customer
$env:TASK_C_EXECUTION_ID=[guid]::NewGuid().ToString()
$privateTestPath=Join-Path (Get-Location) ('.demo/d4-check-'+$env:TASK_C_EXECUTION_ID)
New-Item -ItemType Directory -Path $privateTestPath | Out-Null
$env:TASK_C_PRIVATE_DIRECTORY=$privateTestPath
Push-Location app/backend
try {
    .\mvnw.cmd -Ptestcontainers-postgres '-Dtest=IdentityGrantApplicationTests#staffDirectoryScopeMaskAuditAndRollback+staffDirectoryGenuineHttpsLifecycle' test
} finally {
    Pop-Location
}
```

Verification này cần Node24.13.0/npm11.6.2, Java21, Docker Engine và Edge trên host;
đây là test runner, khác launcher ứng dụng Docker ở phần đầu. Nó dùng database/
container cô lập và không đọc tài khoản từ stack đang chạy. Không chia sẻ thư mục
private test: nó chứa mật khẩu ngẫu nhiên, thư/proof và certificate test.

## Khi mở logo hoặc trang Tổng quan

Logo và breadcrumb Administration Console dẫn đến `/admin`. Preview này phục vụ
IAM tại `/admin/security/staff`; nguồn dữ liệu điều hành của Tổng quan chưa được
đóng gói vào runtime IAM. Vì vậy Tổng quan có thể báo **Chưa tải được dữ liệu điều
hành**. Thông báo đó không làm mất phiên hoặc quyền IAM: header vẫn hiển thị
**Phiên đã xác thực**, mục **Nhân sự & Truy cập** và nút **Mở Nhân sự & Bảo mật**
vẫn dẫn lại workspace. **Làm mới** chỉ thử tải lại nguồn Tổng quan.

Chỉ phản hồi xác thực401 mới xóa phiên và chuyển về đăng nhập. Không cấp thêm
quyền Dashboard để xử lý lỗi thiếu nguồn. Nhãn **Chưa xác minh môi trường** ở
header nghĩa là chưa nhận được environment từ nguồn context của Tổng quan;
việc xác minh email tài khoản được hiển thị riêng trong danh bạ IAM.

## Dừng và chạy lại

```powershell
.\scripts\dev\iam-docker.ps1 stop
.\scripts\dev\iam-docker.ps1 up
```

`stop` giữ nguyên database, khóa và hộp thư trong volume. `up` không cấp lại Root,
đổi mật khẩu hoặc reset dữ liệu. Không cần chạy lại bước xác minh/activate nếu đã
hoàn tất trước đó. Không xóa `.demo/iam-docker/instance.json`: file này định danh
stack và volume của preview; không chứa mật khẩu.

## Phạm vi Docker và S3

Compose mới: `infra/compose/iam-local.yaml`; image mới:
`infra/docker/iam-local.Dockerfile`. Backend Spring phục vụ frontend đã build
trong cùng container, PostgreSQL 18.6 giữ dữ liệu, Mailpit nhận thư thử. Không cần
chạy `npm`/Maven trên host hoặc bật nhóm container `compose` MySQL cũ.
Stack `Bump` và các project Docker khác không thuộc bộ chạy này.

Nhóm chưa cấp bucket/region Amazon S3 (Owner xác nhận 2026-11-26). Preview IAM
chưa kiểm thử tải ảnh lên S3; không thay bằng MinIO/local upload và không tự tạo
tài nguyên AWS. Các ảnh thương hiệu tĩnh vẫn là asset đóng gói của giao diện.

## Ranh giới kỹ thuật

Entry point `DockerIamLocalRuntime` thuộc test source, được đóng gói cùng dependency
test để chạy preview này; không dùng image đó cho Production. Bootstrap chỉ chấp
nhận cluster PostgreSQL 18 mới, rỗng, volume riêng theo instance. Nó chạy migration
đã có đến V40 như fixture IAM, bind LOCAL bằng operator hiện hữu và cấp Root ở
trạng thái chờ. Không sửa migration, seed password/verified/ACTIVE hoặc tự bật realm.

Web runtime chạy UID 1000, chỉ mount runtime volume read-only, dùng DB runtime role.
Bootstrap và lệnh offline giữ riêng operator/migrator credentials, không mount vào
web runtime. Mailpit chia sẻ network namespace với app để SMTP thử vẫn bind
`127.0.0.1:1025`; cổng web/hộp thư chỉ publish lên loopback của host. Khóa ngẫu nhiên
nằm trong Docker volume; build context loại `.demo`, private keys và `.env`.

Đây là môi trường kiểm thử cô lập, không phải cách nâng cấp database hiện hữu,
đóng gói toàn bộ module nền tảng, hay cấu hình S3 cho Production.
