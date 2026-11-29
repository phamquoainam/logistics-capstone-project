# Luồng quản trị cốt lõi — mục6–9

D7 đã được Owner duyệt và đã qua kiểm thử Local/Test: xem
[luồng lời mời → thao tác IAM](local-iam-operations.md) cho hai view riêng ở mục7/8.
Chỉ ordinary target và thao tác của chính người đọc; giới hạn phía dưới về general
IAM audit/global jobs vẫn áp dụng.

Phạm vi hiện tại là Docker Local/Test và các contract đã có. Trang hiển thị
UNAVAILABLE/FORBIDDEN không được tính là đã hoàn tất chức năng nghiệp vụ.

## Chuẩn bị thử thủ công

Checkpoint29/11: [bàn giao lõi không S3](../implementation/admin-core-non-s3-handoff.md)
đã tổng hợp evidence/manual status và phần còn mở; hai verifier non-S3 PASS.
Technical Profile/logout, ordinary activation/login và Staff lookup/context đã
được ghi nhận. Owner để Merchant/S3 làm sau; không cần lặp lại các bước đã có
evidence hợp lệ. Đoạn chuẩn bị28/11 bên dưới là checkpoint lịch sử.

Ngày2026-11-28 đã chuẩn bị một [sandbox riêng21443/21025](admin-manual-uat.md)
với Root/Staff hiện đã ACTIVE; Technical đã kích hoạt và đăng nhập, D8/health đã
được quan sát một phần tại checkpoint28/11. Profile/logout hoàn tất ở checkpoint
mới phía trên; không tạo lại lời
mời hoặc build lại bộ hiện tại. Dùng
[checklist UAT](../quality/admin-core-manual-uat.md), không dùng bộ automated
regression thay nghiệm thu của người dùng. Sandbox hỗ trợ IAM/Staff/D7/D8;
Merchant/D9 manual vẫn cần target và dữ liệu đúng scope; xem
[dependency readiness](../implementation/admin-merchant-manual-uat-readiness.md).
Hai preview8443/9443
không được rebuild, restart hoặc cấp thêm quyền bởi bước chuẩn bị này.

## Phạm vi cốt lõi hiện có

| Mục | Luồng đã có source và kiểm thử thành phần | Phần còn thiếu nguồn/contract hoặc nghiệm thu riêng |
|---|---|---|
| 6 — Nhân sự & Bảo mật | Cấp/kích hoạt và quản lý tài khoản IAM; tra cứu Staff theo ID; sự kiện phiên SYSTEM của chính người đọc | Danh bạ nhân viên toàn hãng; audit danh sách Staff đang tạm dừng; incident/privileged review; privacy/retention/legal hold |
| 7 — Nền tảng & Tích hợp | Trạng thái lời mời IAM; đọc tám cờ cấu hình startup; availability của Administration API | Sửa/phê duyệt/rollout cấu hình; jobs/queues/webhooks; integration/release/recovery console |
| 8 — Kiểm toán & Báo cáo | Lịch sử thao tác IAM do chính người đọc thực hiện trên ordinary target; audit Merchant theo scope và mở lại bản ghi nguồn | Audit toàn hệ thống; báo cáo quản trị/export; data lineage |
| 9 — Tài khoản & Công việc | Profile, lịch sử phiên của tôi, My Queue/Approvals Merchant, thông báo phân công hiện hành, logout | MFA, danh sách/thu hồi các phiên khác, inbox lịch sử/read tracking, các nhóm thông báo khác và preferences lưu trên server |

Mỗi luồng áp dụng quyền và context riêng. Kết quả kiểm thử tự động liên thông
được gom bằng [một lệnh core-check](verify-admin-core.md); kết quả thực thi nằm
trong [evidence tổng hợp](../implementation/admin-core-regression.evidence.md).
Manual UAT và full acceptance của từng Spec/portal vẫn được ghi riêng.

## Tài khoản IAM hiện có

1. Mở `https://127.0.0.1:8443/admin/account`, Ctrl+F5 và đăng nhập bằng tài khoản
   đã dùng trước đây. Nếu dùng bộ Staff riêng, thay port thành9443 và dùng tài
   khoản Root của bộ đó. Dùng context trình duyệt riêng khi mở cả hai bộ.
2. Menu cha **Tài khoản & Công việc** là mục9, độc lập với shortcut Tổng quan.
   **My Profile** hiển thị tên đăng nhập, email đã ẩn và role/scope từ `/auth/me`.
   UUID scope không phải đơn vị hoặc Station/Hub; API chưa cấp môi trường cho
   nguồn này nên giao diện không suy ra LOCAL chỉ từ địa chỉ localhost.
3. **MFA & Sessions → Xem sự kiện phiên của tôi** mở lịch sử SYSTEM của tài khoản
   hiện tại. Xem [hướng dẫn sự kiện](local-security-events.md) để lọc/phân trang.
4. Từ My Profile mở **Nhân sự & Bảo mật** để dùng luồng IAM đã có. Không tự khóa
   tài khoản đang đăng nhập hoặc quản trị viên cuối cùng. Luồng thử cấp tài khoản
   phải đi qua thư mời, xác minh và mật khẩu do người nhận chọn.
5. **My Queue/Approvals** của tài khoản chỉ có IAM báo thiếu quyền công việc.
   Notifications phân công cần quyền Merchant riêng; nhóm thông báo bảo mật,
   MFA và quản lý phiên khác còn thiếu nguồn. Không dùng API Customer/Staff
   để thay credential SYSTEM. **Help** hướng dẫn báo lỗi an toàn.
6. **Đăng xuất** ở header thu hồi phiên hiện tại. Thử mở lại trang cần đăng nhập
   phải quay về login. Không lưu bearer/password trong browser storage.

## Người có quyền kỹ thuật hoặc công việc/audit riêng

Các trang dưới đây cần identity và quyền đã được cấp riêng; tài khoản IAM không
tự có những quyền này. Không thêm grant để chỉ làm menu sáng lên.

- `/admin/platform/health`: cần Dashboard entry và `ADMIN_TECHNICAL_READ`. Trang
  chỉ đọc availability của Administration API và thời điểm máy chủ kiểm tra.
  Nó không chờ báo cáo vận đơn. Queues/jobs/integration telemetry chưa có nguồn,
  không có số0 hoặc kết luận “toàn hệ thống khỏe”. Lỗi refresh đóng kết quả cũ.
- `/admin/account?tab=queue` hoặc `tab=approvals`: giữ nguồn công việc Merchant
  hiện hữu khi cùng phạm vi có `task.read` và `application.read`.
- `/admin/audit`: giữ audit Merchant hiện hữu khi có `audit.read` đúng phạm vi.
  Đây chưa phải audit toàn hệ thống hoặc audit quản trị IAM tổng quát.

### Công việc → hồ sơ → kiểm toán → bản ghi nguồn

Với dedicated Admin có đúng assignment hiện hành:

1. Mục9 **My Queue** → **Mở hồ sơ**. API vẫn kiểm tra phân công/quyền hiện tại.
2. Trong lịch sử hồ sơ, **Mở kiểm toán hồ sơ** xuất hiện khi assignment policy
   của hồ sơ có `audit.read` và không có command đang bận/chưa rõ kết quả.
3. Mục8 mở đúng domain và UUID hồ sơ. Từ ngày/đến ngày mặc định30 ngày gần nhất,
   giờ Việt Nam; muốn tìm sự kiện cũ hơn thì đổi bộ lọc. Không khẳng định đây là
   toàn bộ lịch sử của hồ sơ. Ngày/domain/đối tượng/trang được giữ trên URL khi áp
   dụng/phân trang và khi dùng Back/Forward.
4. **Mở bản ghi nguồn** hoặc **Mở nguồn** chỉ hiện khi context cũng có quyền đọc
   nguồn tương ứng (`application.read` hoặc `org.read`, cùng Dashboard/Merchant
   entry). Nguồn được đọc lại qua API hiện hữu; link không cấp authority hoặc
   quyền viết. Người chỉ có `audit.read` vẫn chỉ xem metadata kiểm toán.
5. Với audit tổ chức, link nguồn mở đúng `organizationId`; không tự đọc directory
   trước. UUID/query sai bị chặn. Khi thao tác tổ chức chưa rõ kết quả, Back/Forward
   trong route này giữ nguyên yêu cầu đang chờ và khóa điều hướng thao tác.
6. Quay về mục9 **Profile** và đăng xuất. Không thêm CSV/PDF/export hoặc suy audit
   Merchant thành audit IAM/Staff toàn cục.

URL giao diện audit chỉ nhận `domain`, `targetId`, `from`, `to`, `page`, mỗi key
tối đa một lần. Không nhận actor/role/organization override hoặc URL quay lại tùy
ý. API audit/schema/permissions giữ nguyên; source/revocation denial đóng dữ liệu.

Các luồng cấp quyền, phân công, xét duyệt độc lập và audit thực tế được kiểm tra
trong fixture cô lập. Tài khoản trên hai bộ preview không được tự cấp thêm quyền
hoặc đổi mật khẩu bởi bộ kiểm tra.

## Phần còn lại

Audit cho danh sách Staff vẫn tạm dừng theo quyết định của Owner. Tra cứu chi tiết
Staff theo ID giữ luồng đã triển khai. Config/flag editor,
queue/webhook console, các nhóm thông báo ngoài phân công hiện hành, general IAM audit/report/export,
incident/privilege-review, MFA/session inventory và privacy/retention cần contract
hoặc nguồn/policy riêng. Các module mở rộng ADM-18–23 vẫn giữ trạng thái đã ghi
trong tài liệu; không đổi thành hoàn thành do nối được các màn hình cốt lõi.

[D8 — Đọc cấu hình khởi động](local-platform-configuration.md) đã được duyệt và
kiểm thử qua dedicated Technical Admin trên Docker/PG/SMTP/HTTPS/Edge cô lập.
Route `/admin/platform/configuration` chỉ đọc tám cờ startup và cần cả entry+
technical, mặc định off. Không suy trạng thái cấu hình thành health. Hai bộ Docker
người dùng hiện hữu giữ nguyên grants/image; IAM Root không tự được mở D8.

[D9 — Notifications phân công hiện hành](local-admin-work-notifications.md)
đã được Owner duyệt. Nguồn là sự kiện phân công thật cho current reviewer trong
cùng policy đủ ba quyền; không biến Customer email hoặc My Queue thành inbox.
Thông báo mở đúng hồ sơ; reassign/resubmit/revoke được kiểm tra lại. Không có badge
chưa đọc hoặc inbox lịch sử. Mặc định off; không tự bật flag/cấp quyền/rebuild
hai bộ preview của người dùng. Kết quả gate nằm trong evidence D9.

[Implementation và evidence](../implementation/admin-personnel-security-v1.md)
phân biệt phần mới, phần tái sử dụng và giới hạn nghiệm thu.
