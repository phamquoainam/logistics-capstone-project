# Sandbox thử thủ công Admin 6–9

Sandbox này dùng lại runtime kiểm thử đã được duyệt, PostgreSQL, SMTP loopback và
HTTPS. Đây là target synthetic riêng để người dùng bắt đầu UAT; chưa phải kết
quả manual UAT, LOCAL_UAT_READY hay Production deployment. Không dùng dữ liệu
thật hoặc credentials của hai preview8443/9443 trong sandbox này.

## Trạng thái sandbox đã chuẩn bị

Trạng thái bàn giao mới nhất29/11 xem
[hồ sơ lõi không S3](../implementation/admin-core-non-s3-handoff.md). Ordinary
`uat.iam01` đã kích hoạt/login và Root thấy active/email verified; Staff lookup,
login/context/logout và Technical Profile/logout đã ghi nhận. Các hướng dẫn
bootstrap/"bước tiếp theo" trong checkpoint cũ dưới đây phục vụ lịch sử hoặc bộ
mới; không yêu cầu tạo lại tài khoản. AWS/S3 và UAT Merchant làm sau theo Owner.

Ngày2026-11-28: bộ21443/21025 đang chạy, Root/Staff đã ACTIVE và Realm đã được
kích hoạt. Người dùng đã kích hoạt và đăng nhập Technical; phiên Technical đã
được quan sát khi thử D8 và health. Không cần chạy lại build, activate hoặc
technical-invitation. Dùng status/info để kiểm tra. Các lệnh tạo môi trường phía
dưới dành cho bộ mới.

Checkpoint mới ngày29/11/2026: Profile/logout của Technical đã quan sát thành công
ở lượt trước (UAT-10). Không cần thử lại bước đó. Sandbox được khôi phục bằng
`up` trên cùng marker/image; bước tiếp theo là đăng nhập IAM Root, thử UAT-02–08
và nhánh IAM không được đọc D8 trong UAT-09. Cần mật khẩu Root do người dùng đã
chọn. Sau login, làm theo checklist; không kích hoạt lại hoặc tạo lời mời Root mới.

Kịch bản Technical đã hoàn tất, giữ lại để tham chiếu:

1. Trong browser profile của Technical, mở
   `https://127.0.0.1:21443/admin/account?tab=profile`. Nếu phiên đã hết hạn, đăng
   nhập bằng tài khoản Technical đã kích hoạt và mật khẩu do bạn chọn.
2. Kiểm tra tên Technical và hai quyền `ADMIN_DASHBOARD_READ`,
   `ADMIN_TECHNICAL_READ` trong context SYSTEM/Administration Console; Profile
   Technical hiện không có field email. Không có
   quyền IAM hoặc Merchant. Ghi kết quả UAT-10 trước khi đổi tài khoản.
3. Bấm **Đăng xuất**, kiểm tra trở lại login, rồi mở lại URL Profile phía trên:
   phải yêu cầu đăng nhập. Thao tác này chưa chứng minh API401 hoặc không lưu
   bearer trong storage; các nhánh đó cần bằng chứng riêng.

Kiểm tra server chỉ đọc lúc13:26 ngày28/11/2026 (UTC+07:00): hai trang login200,
ba API configuration/users/notifications khi không đăng nhập trả401 với
SESSION_INVALID và no-store; xác minh TLS bằng đúng chứng thư sandbox. Source
1.040 file giữ nguyên. Đây không phải kết quả Profile/logout hay owner acceptance.

## Mở môi trường

Từ PowerShell7 trong repository, với Docker Desktop Linux Engine đã chạy:

```powershell
.\scripts\dev\admin-uat.ps1 build
.\scripts\dev\admin-uat.ps1 up
.\scripts\dev\admin-uat.ps1 info
```

Image riêng `argopost-admin-uat:local`, project ngẫu nhiên
`argopost-admin-uat-<id>`, volumes riêng. Metadata không chứa mật khẩu ở
`.demo/admin-uat/current/instance.json`. `up` không rebuild ngầm; image bị thay
so với metadata phải được xử lý như thay phiên bản, không reset DB để chạy lại.

- Admin: `https://127.0.0.1:21443/admin/login`
- Staff: `https://127.0.0.1:21443/staff/login`
- Hộp thư **chỉ của sandbox**: `http://127.0.0.1:21025`

Runtime tự tạo thư mời Root và Staff ở trạng thái chờ. Người nhận mở thư, xác minh
và tự chọn mật khẩu; launcher không tạo mật khẩu mặc định, không tự xác minh hoặc
tiêu thụ proof. `info` trả tên đăng nhập Root và UUID Staff để tra cứu, không có
password/access token. Không gửi mật khẩu hoặc đường dẫn proof khi báo lỗi.

Chứng thư HTTPS chỉ dùng local, có SAN127.0.0.1/localhost. Trình duyệt có thể báo
chưa tin cậy. Chỉ tiếp tục sau khi xác nhận đúng target local này. Cert fixture
có thời hạn một ngày; cert/proof hết hạn không được xử lý bằng xóa database cũ.
`resend-root`/`resend-staff` gửi lại thư trong đúng sandbox khi cần; không reset
mật khẩu tài khoản đã active.

## Bắt đầu bằng Root và Staff

1. Mở hộp thư21025, chọn thư mời Root chứa `/admin/activate#proofId=`. Mở liên kết
   và tự đặt mật khẩu. Không dùng thư trong hộp8025/9025 của preview khác.
2. Sau khi Root xác minh thành công, chạy:

   ```powershell
   .\scripts\dev\admin-uat.ps1 activate
   ```

   Lệnh operator hiện hữu chỉ kích hoạt Realm khi proof/account đáp ứng policy.
   Nó không bỏ qua xác minh email và không làm thay việc đặt mật khẩu.
3. Đăng nhập bằng tên Root do `info` trả về. Dùng **Nhân sự & Bảo mật** để cấp một
   ordinary IAM account thử, theo link trạng thái lời mời ở mục7 và own audit ở
   mục8. Kích hoạt ordinary account qua thư của chính nó; không cấp thêm quyền
   Admin/Technical/Merchant cho ordinary account để mở menu.
4. Mở thư mời `staff-local@example.invalid`, chọn mật khẩu Staff và đăng nhập
   tại `/staff/login`. Root tra cứu đúng UUID Staff từ `info`; danh sách Staff
   toàn cục vẫn tạm dừng. Kiểm tra sai context bị từ chối.
5. Mục9 kiểm tra Profile, lịch sử sự kiện phiên của chính người đọc và logout.
   Khi chuyển loại tài khoản, đăng xuất trước hoặc dùng browser profiles riêng.
   Các port khác nhau của127.0.0.1 không tự tách cookie theo tài khoản.

## Dedicated Technical Admin cho D8

Sau khi Root và Realm đã active:

```powershell
.\scripts\dev\admin-uat.ps1 technical-invitation
```

Đây là operator invitation D8 đã có, chỉ được bật trong owned sandbox. Mở thư
`d8-technical@example.invalid` trong hộp21025, nhận tên đăng nhập từ thư, xác minh
và tự đặt mật khẩu. Đăng nhập ở profile riêng hoặc sau khi logout Root/Staff.
Chỉ có entry+Technical read; không được kế thừa IAM/Merchant.

Mở `/admin/platform/configuration`: tám flag startup, filter cục bộ, refresh giữ
snapshot; đi tới health rồi Profile/logout. Với IAM Root, reader D8 phải bị từ
chối. Không suy configuredEnabled thành trạng thái healthy hay delivery.

Lệnh ghi receipt trước khi provision; gọi lại khi đã yêu cầu hoặc chưa rõ kết
quả sẽ dừng để tránh tạo lời mời trùng. Kiểm tra hộp thư/status, không xóa marker
để cố chạy lại. Launcher không thêm đường provision hay role code mới.

## Phạm vi Merchant/D9

Sandbox IAM/Staff này **chưa có Merchant governance/application/evidence source**.
Không biến IAM Root thành reviewer, không giả danh sách My Queue, không tự bật
D9. D9/Reviewer/Reject/Approve đã có native PG/SMTP/HTTPS evidence trong
[core regression](../implementation/admin-core-regression.evidence.md), nhưng
manual UAT nhóm này cần một target Merchant có policy, applicant, hồ sơ/evidence
và dedicated reviewer/decider đúng scope. Chưa có target đó thì ghi BLOCKED,
không tick PASS hoặc gọi toàn bộ6–9 đã nghiệm thu.

Checklist và expected outcomes: [manual UAT](../quality/admin-core-manual-uat.md).

## Điều khiển và bảo toàn dữ liệu

```powershell
.\scripts\dev\admin-uat.ps1 status
.\scripts\dev\admin-uat.ps1 stop
.\scripts\dev\admin-uat.ps1 up
```

`stop` giữ containers/volumes; `up` dùng lại đúng image/instance/ports. Không thay
instance của IAM/Staff preview. `config` chỉ validate Compose và không ghi metadata
cho instance mới. Ports bị chiếm thì báo lỗi, không stop dịch vụ đang chiếm port.

Khi người dùng muốn xóa **dữ liệu sandbox này**, lệnh riêng có chủ đích:

```powershell
.\scripts\dev\admin-uat.ps1 cleanup -RemoveOwnedData
```

Cleanup chỉ project được bind bởi metadata, kiểm tra container/volume đã hết rồi
retire session. Không prune, không sửa SQL, không xóa WIP hoặc volume8443/9443.
Session retired không tự tạo lại dữ liệu; dùng `-SessionName` mới nếu cần một bộ
khác. Tham số port chỉ đặt lúc tạo; không đổi port của instance đã có.
