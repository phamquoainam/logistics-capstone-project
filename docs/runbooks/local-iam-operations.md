# Lời mời và thao tác quản trị IAM — D7

Dành cho tài khoản SYSTEM chỉ có quyền IAM trong Docker Local/Test đã được bind.
Dùng tài khoản hiện có, không cần reset hoặc tạo lại dữ liệu.

1. Mở `https://127.0.0.1:8443/admin/account`, Ctrl+F5, đăng nhập. Bộ Staff riêng
   dùng9443 và Root riêng; dùng context trình duyệt khác nếu mở cả hai bộ Admin.
2. Vào mục6 **Danh bạ IAM**, mở chi tiết tài khoản IAM thường bạn đã cấp. Liên
   kết **Trạng thái lời mời** và **Thao tác của tôi trên tài khoản này** xuất hiện
   sau khi máy chủ xác nhận nguồn D7 và quyền với target. Không có liên kết cho
   self, Root, dedicated Admin hoặc Staff; không đoán loại tài khoản từ username.
3. Mục7 **Lời mời IAM** (`/admin/platform/iam-invitations`) cho nhập mã UUID hoặc
   nhận target từ chi tiết. Xem bản ghi gửi gần nhất và thời điểm máy chủ quan sát.
   Đây là persisted state; nút **Làm mới kết quả IAM** chỉ đọc lại.
4. Mục8 **Thao tác IAM của tôi** (`/admin/audit/iam`) hiển thị tối đa25 event/trang,
   chỉ cấp tài khoản/gửi lại lời mời/khóa/mở lại do chính bạn thực hiện trên target.
   Lọc thời gian và loại; tối đa31 ngày, giờ nhập theo máy bạn và gửi bằng UTC.
   Phân trang giữ cửa sổ đã chọn. Không có lý do audit gốc hoặc event người khác.
5. Liên kết **Tài khoản của tôi** về mục9, nơi xem current role/scope và đăng xuất.
   Thiếu nguồn/quyền hiển thị riêng, không biến thành dữ liệu0 hoặc báo thành công.

## Hiểu trạng thái gửi

| Trạng thái | Ý nghĩa được phép kết luận |
|---|---|
|PENDING|Bản ghi đang chờ; chưa khẳng định worker sẽ gửi ngay |
|LEASED|Worker đã nhận lượt xử lý; chưa có xác nhận gửi thành công |
|SENT|Transport đã ghi nhận nhà cung cấp nhận yêu cầu gửi |
|FAILED|Lượt giao vận đã kết thúc vì lỗi hoặc hết số lần thử |
|EXPIRED|Bản ghi không còn đủ điều kiện gửi; không mặc định chỉ do hết hạn thời gian |

SENT không chứng minh email tới inbox, được mở hoặc tài khoản đã kích hoạt. Số
attempts là số claim của worker, không phải số email nhận được. Mốc thử tiếp theo
đã lưu không bảo đảm lịch gửi. Không suy sức khỏe SMTP/worker/queue toàn cục.
Không có bản ghi chỉ nghĩa không có ordinary invitation row được phép trả về.

Đổi UUID sẽ ẩn kết quả cũ. Mất phiên quay về login; lỗi nguồn/audit503 không phải
kết quả rỗng. Mã ngoài phạm vi/self/Root/Staff/dedicated đều từ chối tương đương.
Quan sát trạng thái không xác nhận một POST OUTCOME_UNKNOWN đã commit: giữ mã,
body và If-Match cũ theo luồng retry hiện hữu, không tạo thao tác mới từ trang này.

## Cấu hình và giới hạn

`identity.iam-operations-read.enabled=false` mặc định. Docker test Compose opt-in
`ARGOPOST_IAM_OPERATIONS_PREVIEW=true` sau approval D7. Chỉ identity/postgres,
SANDBOX, Admin enabled + physical LOCAL/TEST, direct TLS và forwarded NONE.
Không yêu cầu sender bật để đọc persisted metadata. Read không gửi/claim/purge/
decrypt, sửa account/session/grants hoặc kéo dài idle. Mỗi200 có một immutable
read audit target account, cùng transaction với final authority/binding check.

IAM access tới hai view này không cấp quyền Service Health kỹ thuật, công việc
Merchant hoặc audit Merchant. Các trang hiện hữu của các quyền đó giữ nguyên.
Danh sách Staff/audit D4B vẫn tạm dừng. No export/general log/queue control/MFA/
incident/retention authority được mở bằng D7. Production rollout chưa được duyệt.

[Core menus6–9](admin-core-menus-6-9.md) ·
[Contract](../../contracts/openapi/admin-iam-operations.yaml) ·
[Evidence](../implementation/admin-personnel-security-v1.md).
