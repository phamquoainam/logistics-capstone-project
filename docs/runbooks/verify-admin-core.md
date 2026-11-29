# Kiểm tra liên thông cốt lõi Admin 6–9

Đây là bộ điều phối các contract, source tests và fixture đã được duyệt D4/D7/D8/D9.
Không thêm business capability, API, role/grant hay schema. Không đồng nghĩa với
manual UAT, Production readiness hoặc full Spec027/028/portal acceptance.
Staff-list/audit vẫn tạm dừng theo quyết định Owner.

## Chạy một lệnh

Từ PowerShell 7 tại repository, khi Docker Desktop Linux Engine đã chạy:

```powershell
.\scripts\dev\verify-admin-core.ps1 -OwnedLocalCheck
```

Lệnh yêu cầu Node24.13.0, Edge, Java21, dependencies đã cài và Maven/Python cache
cục bộ hiện có dưới `.demo/toolchain` và `.demo/iam-onboarding`. Nếu pinned Node
đã có trong workspace, script chọn bản đó. Không tải/cài toolchain, không chấp
nhận Docker remote/custom Node options, không reset hoặc tự mở preview hiện hữu.
Docker build có thể lấy các pinned base images/dependencies khi cache thiếu.

Script dừng ở gate đầu tiên lỗi; stdout chỉ báo phase và đường dẫn artifacts.
Các raw logs, fixture credentials, SMTP/certificate và JUnit ở thư mục ignored;
không chia sẻ hoặc commit. Kết quả safe ở
`.demo/menu6-review/core-check-<UUID>/safe-result.json`. Mỗi lần chạy có UUID và
TASK_C_PRIVATE_DIRECTORY mới, không tái sử dụng token/invitation của lần trước.

## Các gate

1. Sáu contract validators: Identity, Staff detail/list-pause, own security events,
   D7 invitation/own IAM operations, D8 configuration và D9 Notifications.
2. CI exact source/report inventory, frontend lint/typecheck/normal build.
3. Unit decoder/session/navigation và UI fixtures cho các menu6–9. UI dùng
   intercepted fixtures và safe reporter, không được gọi là full-stack evidence.
   Customer-mode build chạy trước các native tests; không ghi dist đồng thời.
4. Unit/backend architecture và **19 methods** đã đăng ký trong
   IdentityGrantApplicationTests: IAM lifecycle, Staff detail, own security,
   D7 scope/timeout/revocation, D8 nguồn/binding/no-DML, D9 event/replay/reassign/
   resubmit/deadline/revocation và ba native Reviewer/Reject/Approve flows.
   Năm methods trong nhóm này dùng trình duyệt HTTPS/SMTP/PG thật, không API
   interception. Module/sql ownership và ba-suite lifecycle hiện hữu giữ nguyên;
   không thêm suite alias, đổi report guard hoặc thay PG bằng H2.
5. Build image kiểm thử mới từ source: `argopost-core-check:local` và
   `argopost-configuration-check:local`. Không ghi đè tag IAM/Staff preview.
6. Hai Docker/SMTP/HTTPS/Edge verifiers hiện hữu. Staff checker dùng override
   `iam-core-check.yaml`, tạo project/volumes mới; kiểm tra Staff, IAM ordinary
   invitation → status ở mục7 → own audit ở mục8 → security/profile/logout ở mục9.
   Configuration checker dùng dedicated Technical/entry-only invitation và kiểm
   tra D8, IAM/Staff denial, health/account/logout. Merchant D9/approvals được
   kiểm tra bởi các native owned PG flows ở gate4, không giả là đã enable trong
   Docker IAM fixture hoặc preview người dùng.
7. JUnit phải không failure/error/skip và exact19 PG methods; safe browser report
   phải toàn passed. Kiểm tra cleanup theo đúng execution/project labels, source
   fingerprints và ID/image/status/startedAt của preview trước/sau phải giữ nguyên.

Ports fixture:19443/19025 và20443/20025. Nếu bị chiếm, verifier fail và dọn đúng
project mới; không stop dịch vụ đang dùng port. Không prune hoặc xóa/reset volume
preview. Image/build cache của hai tag kiểm thử có thể còn sau khi chạy.

## Đọc kết quả

Chỉ khi safe-result ghi `status=passed` mới kết luận các gate đã chọn pass trên
cùng snapshot source. Không dùng log cũ hoặc một lần partial run làm all-green.
Nếu runtime thiếu Docker/dependency, lỗi vẫn được ghi là lỗi môi trường; không
thay bằng mock/H2 hoặc tự tick task. Nếu người dùng đổi preview trong lúc chạy,
gate preservation báo sai khác và không tự khôi phục trạng thái của người dùng.

Các nguồn thiếu còn lại và UAT target dùng hằng ngày xem
[luồng6–9](admin-core-menus-6-9.md); core regression không tạo thêm quyền trên
hai preview8443/9443 hoặc đóng các chức năng mở rộng đang thiếu contract/source.

## Kết quả đã kiểm chứng

Lần chạy `core-check-2d3f984b-b013-4c20-ba79-083ed3c549c9` ngày2026-11-27:
**15 gate PASS trong cùng một invocation**;150 backend (gồm19 PG và5 native),
39 frontend units,69 UI units, hai Docker verifiers và cleanup/preservation PASS.
Xem [evidence](../implementation/admin-core-regression.evidence.md). Đây là kiểm
tra hồi quy cốt lõi đã chọn; manual UAT/full Spec acceptance vẫn là bước riêng.
