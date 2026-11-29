# Xem sự kiện bảo mật của tài khoản IAM

Chức năng D5 nằm trong **mục6 — Nhân sự & Bảo mật**, phần ADM-15. Nó hiển thị
lịch sử phiên SYSTEM của chính tài khoản IAM đăng nhập, không phải sự cố hoặc
telemetry toàn hệ thống.

## Dùng trên Docker local

Sau khi Docker đã cập nhật, dùng Root/IAM hiện có tại:

- Bộ IAM: https://127.0.0.1:8443/admin/security?tab=events
- Bộ Staff riêng: https://127.0.0.1:9443/admin/security?tab=events

Nếu giao diện cũ còn trong tab, Ctrl+F5, đăng nhập lại khi được yêu cầu. Chọn
**Sự kiện của tôi** trong mục6. Root của mỗi bộ là tài khoản riêng; tên trong thư
tương ứng hoặc lệnh info của bộ Staff. Không cần cấp lại tài khoản/reset mật khẩu
để xem các sự kiện đã có. Dùng context trình duyệt riêng (ví dụ cửa sổ thường và
ẩn danh) nếu mở đồng thời hai bộ Admin: cookie bảo mật cùng host không được phân
biệt theo port.

Mặc định là7 ngày. Chọn thời gian và loại sự kiện rồi bấm **Áp dụng bộ lọc**.
Trường nhập thời gian theo giờ của máy bạn, gửi lên server bằng UTC; tối đa31
ngày và không ở tương lai. Đổi bộ lọc quay lại trang đầu. Các trang tiếp theo
giữ nguyên cửa sổ thời gian; **Làm mới sự kiện** tải lại cửa sổ đang chọn.

| Loại | Nguồn có thể hiển thị |
|---|---|
| Đăng nhập | Một lần SYSTEM login thành công của chính tài khoản |
| Làm mới phiên | Refresh thành công được engine ghi nhận |
| Phát hiện dùng lại refresh token | Strict replay đã được engine phát hiện và audit |
| Đăng xuất | Lượt logout thực sự thu hồi family, được engine ghi nhận |

Không có event trong khoảng đã chọn chỉ là kết quả truy vấn rỗng. Không suy ra
hệ thống an toàn hoặc không có đăng nhập thất bại. Các nguồn failed auth, thay
đổi đặc quyền, xuất dữ liệu bất thường và hồ sơ sự cố chưa có trong D5.

Bạn có thể thử bằng thao tác bình thường: đăng nhập, mở lịch sử, đăng xuất rồi
đăng nhập lại và mở lịch sử lần nữa. Không cần cố tạo refresh replay trên phiên
đang dùng vì đúng cơ chế bảo vệ sẽ thu hồi family. Kịch bản replay đã được chạy
trong PostgreSQL fixture cô lập.

401 đưa về đăng nhập;403 nghĩa không có exact IAM authority.503 là nguồn/flag/
physical binding/storage/audit chưa khả dụng và không được hiển thị thành số0.
Dedicated Admin READ, Customer hoặc Staff không được xem history bằng endpoint
này. IAM chỉ xem tài khoản mình, không nhập mã người khác hoặc export dữ liệu.

## Cấu hình và bảo toàn dữ liệu

`identity.security-events.enabled=false` mặc định trong production-path config.
Để bật Local/Test phải có identity/postgres, SANDBOX, Admin enabled và môi trường
LOCAL/TEST đã bind vật lý, TLS trực tiếp, forwarded headers NONE. Startup kiểm
tra điều kiện và không tự bind/provision. Mất binding/DB/audit sau startup fail503.

Test entrypoint Docker nhận opt-in tường minh
`ARGOPOST_SECURITY_EVENTS_PREVIEW=true` từ Compose, rồi truyền đúng flag vào
config runtime. Điều này không sửa file private keys/passwords, migrations hoặc
binding trên các volume. Khởi động lại bằng launcher hiện hữu giữ dữ liệu:

```powershell
.\scripts\dev\iam-docker.ps1 up
# Hoặc dùng bộ Staff riêng:
.\scripts\dev\staff-docker.ps1 up
```

Nguồn là `identity.audit_entry` hiện hữu, exact actor/target=current account,
source IDENTITY_APPLICATION và bốn loại trên. DTO chỉ gồm mã event, type,
occurredAt. Mỗi lượt đọc thành công có `SECURITY_SELF_EVENTS_READ` target là
tài khoản người đọc (đúng FK hiện hữu), trong cùng transaction với final
authorization check. Không xóa/sửa audit hoặc kéo dài idle session do polling.

Danh sách Staff vẫn tạm dừng theo D4B. Tab sự cố, rà soát đặc quyền và privacy/
retention không được mở quyền chỉ vì D5 đã có history.

## Kiểm tra tự động

`node contracts/admin-security-events/validate.mjs` kiểm tra contract local.
Sau khi build Staff image, runner thực tế có thêm bước D5:

```powershell
node scripts/dev/verify-staff-docker.mjs --owned-local-staff-check
```

Runner tạo/dọn stack riêng19443/19025, không dùng account trên8443/9443. Kiểm tra
Root login→own events→filter empty, Staff cross-audience denial, actor override
denial, mobile, cùng luồng Staff đã có. Không API mocks; TLS chỉ trust certificate
của fixture. Xem kết quả và giới hạn trong
[implementation evidence](../implementation/admin-personnel-security-v1.md).
