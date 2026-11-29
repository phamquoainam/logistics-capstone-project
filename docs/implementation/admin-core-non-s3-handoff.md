# Bàn giao lõi Admin6–9 không cần S3

Ngày29/11/2026. **READY_FOR_OWNER_REVIEW — SELECTED_CORE_SOURCE_TEST_VERIFIED**.
Hồ sơ bàn giao đã chuẩn bị; quyết định nghiệm thu của Owner chưa ghi nhận.
Branch `feature/admin-personnel-security`, base
`d5a0c240841bdb35d9ef6064cddba696a5b2fa62`, implementation đang ở working tree.

## Căn cứ và phạm vi

North Star yêu cầu E2E có nguồn thật, đúng domain/authority và tái sử dụng bằng
chứng còn hợp lệ. Admin Full DOCX vẫn giữ9 menu cha/ADM-01–23; phạm vi lượt này
là phần lõi đã được duyệt trong menu6–9, không nghiệm thu toàn bộ đặc tả.
DOCX SHA256 `58f43be7ba88255fb1483fe3c3222f02822e2a668c6079d785d168f4d7987a46`.
Các đoạn XML tham chiếu: ADM-12:0467–0493, ADM-13:0494–0519,
ADM-14:0520–0546, ADM-15:0547–0572, ADM-16:0573–0599, ADM-17:0600–0624.
Nhóm mở rộng ADM-20/21/22/23 bắt đầu lần lượt0663/0682/0701/0720.

Image sandbox manual được marker bind:
`sha256:27039abe900d4bc59e64ee4c6ab1f80f7840354c1f646c0ee0ade8dc664bdf71`.
Hai image tags checker của đợt non-S3 bind cùng digest
`sha256:19dd879509ee7318fd2a50bd314ed5f6ceea04d567b5746aa07fef7bc3010e66`.
Không đồng nhất image checker với image manual hoặc coi mọi bằng chứng chạy
trên cùng một instance; authority/context của từng lớp được mô tả ở dưới.

Authority kỹ thuật: ADR-0019–0025 và các accepted contracts trong repository.
Owner đã yêu cầu để AWS/S3 làm sau; Staff-list audit vẫn paused theo quyết định
trước. Các quyết định này không dừng việc dùng IAM/Staff/Technical đã có.

## Kết quả bàn giao theo menu

| Menu / module | Luồng đã có và bằng chứng | Giới hạn bàn giao |
|---|---|---|
| 6 · ADM-12/15/23 | Cấp ordinary IAM → SMTP → recipient kích hoạt → login/Profile; disable/reactivate đã kiểm thử trên fixture; Root tra cứu Staff theo UUID; own SYSTEM security events | Không phải danh bạ nhân viên toàn hãng. Staff-list audit paused; incident/privileged review/privacy/retention/legal hold chưa hoàn thiện |
| 7 · ADM-13/14/21/22 | Lời mời IAM và trạng thái provider acceptance; dedicated Technical đọc8 startup flags/filter/refresh → API health | Chỉ đọc cấu hình startup. Chưa có config editor/approval/rollout, jobs/queues/webhooks hoặc release/recovery console |
| 8 · ADM-16/20 | Own IAM audit theo ordinary target; positive/empty type filtering trên sandbox người dùng; source/test giữ scope/actor checks | Không phải audit toàn hệ thống; chưa có management reports/export/lineage. Audit Merchant có source/test evidence riêng, UAT target deferred |
| 9 · ADM-17 | Own Profile, own security history/filter, logout, role/context boundaries; D9 current-assignment Notifications có source/test evidence riêng | Chưa có MFA, session inventory/revoke-others, server preferences hay inbox lịch sử. UAT Merchant/D9 chưa nằm trong đợt không S3 |

UI ghi rõ thiếu nguồn và không tự cộng quyền giữa SYSTEM, Staff và Customer.
Một màn hình disabled/UNAVAILABLE không tính là nghiệp vụ đã triển khai đầy đủ.

## Bằng chứng đủ để bàn giao đợt này

1. [Core regression](admin-core-regression.evidence.md):15 gate PASS cùng một lần
   chạy;150 backend gồm19 PG,39 FE unit,69 intercepted UI và5 native browser
   groups; các lớp bằng chứng được phân biệt trong report.
2. [Non-S3 verification](admin-non-s3-verification.evidence.md): hai fixture Docker
   riêng PASS ngày29/11, có real PG/SMTP/direct HTTPS/Edge. Bao gồm API401/403,
   actor override400, foreign target404, Technical logout-token401, mobile390px,
   localStorage/sessionStorage trống và TLS hostname checks.
3. [Manual checklist](../quality/admin-core-manual-uat.md): Owner screenshots và
   assisted observations cho provisioning/detail, SENT projection, own audit
   positive/empty filtering, ordinary Profile/history, Staff lookup/login/Admin
   boundary/logout; Technical D8/health/Profile/logout. Activation/filter/logout
   do Owner báo lại và các nhánh chưa quan sát vẫn được ghi riêng.
4. Non-S3 aggregate receipt dưới
   `.demo/menu6-review/non-s3-check-1795945223312-a344f581/safe-result.json`:
   status passed,1.040 source files unchanged, ba user-project snapshots giữ nguyên,
   hai fixture đã hết containers/volumes; bounded privacy scan15 files/11 fixture
   secret values không có match. Không có AWS/S3 request trong đợt này.

API/storage assertions ở mục2 chạy bằng synthetic accounts trên fixture mới,
không phải kiểm tra lại token của phiên Root/Staff người dùng ở21443. Các ca
manual PARTIAL không được đổi thành PASS bằng kết quả fixture. Không có selected
test failure chưa giải quyết; full manual/Spec/portal acceptance vẫn chưa chốt.

## Dùng lại sandbox hiện có

Từ PowerShell7 trong repository, Docker Desktop Linux Engine đang chạy:

```powershell
.\scripts\dev\admin-uat.ps1 status
.\scripts\dev\admin-uat.ps1 info
```

Nếu sandbox đã dừng, dùng `admin-uat.ps1 up` để khôi phục cùng marker/image/volumes.
Không build hoặc tạo lại lời mời để tiếp tục bộ hiện tại. Launcher có thể in
hướng dẫn bootstrap của bộ mới; bộ hiện tại đã activated nên không lặp lại bước đó.
Chứng thư local có thời hạn ngắn: nếu hết hạn, xử lý như dependency chứng thư;
không xóa DB/reset tài khoản để thay thế. Password do người nhận chọn.

| Vai trò | Điểm vào / dữ liệu thử | Context |
|---|---|---|
| IAM Root | Admin login21443; username lấy từ `info` | IAM quản trị SYSTEM, không tự có Technical/Merchant |
| Ordinary IAM | `uat.iam01`, account `2465a988-d3dc-4f2f-9194-ded90230c945` | Đã thấy active/email verified sau activation; dùng browser context riêng |
| Staff | Staff login21443; `staff-local@example.invalid`; UUID `696a80b9-e18d-4721-845b-a308db3ee071` | Đã xác minh; chưa có Organization binding nghiệp vụ CSKH trong lượt thử |
| Technical | Tài khoản riêng đã kích hoạt từ thư `d8-technical@example.invalid` | Chỉ entry+Technical; D8/health; không union IAM |

Admin URL `https://127.0.0.1:21443/admin/login`, Staff `/staff/login`, mailbox
`http://127.0.0.1:21025`. Chi tiết resume/stop ở
[runbook](../runbooks/admin-manual-uat.md). Ports không tách cookie theo tài khoản;
dùng browser profiles/context riêng. Chỉ hai checker mới được dọn; dữ liệu sandbox
người dùng được giữ. Không commit/push/merge/deploy trong đợt bàn giao này.

## Những việc còn mở theo tài liệu

| Nhóm việc | Trạng thái / điều kiện tiếp tục |
|---|---|
| Xác nhận bàn giao lõi không S3 | Hồ sơ đã sẵn sàng xem xét. Owner chưa ghi quyết định nghiệm thu; tài liệu này không ký thay |
| Manual checks còn PARTIAL | Nếu yêu cầu full manual acceptance trên chính target21443, tiếp tục đúng nhánh trong checklist: API/storage/revocation trên target, mail/fragment và isolation/paging chưa quan sát; không lặp kiểm thử fixture không bị ảnh hưởng |
| Merchant UAT-11–13, upload/evidence S3 | DEFERRED_BY_OWNER; trở lại khi Owner mở lại phạm vi và target/policy/actors/private-store sẵn sàng |
| Staff-list audit | PAUSED_BY_OWNER; không đổi binding audit/schema để tự mở lại |
| Chức năng mở rộng menu6–9 | Cần contract/source/policy tương ứng theo DoR; xem bảng giới hạn phía trên và tasks Spec027/028. Không tự gán tất cả là P0 hoặc đánh dấu full Spec DONE |

Lần bàn giao này không có runtime change nên tái sử dụng PASS evidence với source
fingerprints còn nguyên; chỉ kiểm tra tài liệu, liên kết và receipt. Sau mốc này,
next task phải chỉ rõ một outcome/contract còn thiếu theo North Star. Không tự
xây MFA/queue engine/audit toàn hệ thống chỉ để làm đầy menu.
