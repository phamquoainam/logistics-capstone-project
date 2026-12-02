# Merchant → Notifications → Audit — manual UAT readiness

2026-11-28. **D9_SOURCE_TEST_VERIFIED / MANUAL_TARGET_BLOCKED**.
Task đầu tiên chưa hoàn tất: `D9-REAL-TARGET-UAT` trong
[Spec028 tasks](../../specs/028-notifications-analytics-sla/tasks.md).
Đây là kết quả discovery và kế hoạch mở dependency; không phải approval triển khai
target mới, cấp quyền hoặc sử dụng tài nguyên AWS.

## Phạm vi và nguồn đã kiểm tra

Admin Full DOCX ADM-16 đoạn0577–0583 yêu cầu audit truy về bản ghi nguồn; ADM-17
đoạn0604–0609/0613–0618/0622–0624 yêu cầu công việc theo người được phân công,
context/quyền hiện hành, kiểm soát stale/revoked và phiên đăng nhập. Đối chiếu
[approved D9](admin-work-notifications.local-test.proposed.md),
[ADR-0025](../architecture/decisions/ADR-0025-current-assignee-admin-notifications.md),
[API](../../contracts/openapi/admin-work-notifications.yaml) và
[core regression](admin-core-regression.evidence.md).

Luồng cần thử: applicant nộp hồ sơ qua workflow → người có quyền phân công →
dedicated reviewer nhận Notifications → mở đúng hồ sơ/revision → review →
independent decider quyết định → scoped audit → bản ghi nguồn → Profile/logout.
Không gộp IAM Root, Technical, Staff và Merchant vào một tài khoản.

## Kết quả discovery

| Dependency | Bằng chứng hiện có | Điều kiện còn thiếu trên target manual |
|---|---|---|
| D9 source/API/UI | Component đã có source và native PG/HTTPS evidence; bộ core regression PASS, source không đổi tại checkpoint13:26 | Chưa có phiên reviewer manual và hồ sơ được phân công trên target đó |
| IAM/Staff/D8 sandbox21443 | Root/Staff ACTIVE; Technical login, D8 và health đã quan sát; Merchant governance tắt | Target này không cung cấp applicant workflow/policy/assignments; không bật D9 đơn lẻ |
| Application/reviewer policy | V42 có canonical operator `publish_local_application_policy`, `configure_local_reviewer_scope` | Cần exact policy/consent, actor/scope/expiry và target được quản lý trước khi chạy operator |
| Applicant/evidence | Workflow có immutable revision, business-contact attestation, private store và screening | Phải tạo hồ sơ/chứng từ qua workflow thật trên target manual, không chèn SQL giả trạng thái đã nộp |
| Private Amazon S3 | Code cấu hình region `ap-southeast-2`, bucket `elogistics-dev-media-160905` | Chưa xác minh quyền private-evidence của tài khoản/target hiện tại; tên bucket có trong code không chứng minh quyền AWS |
| Screening | Ngày29/11 scanner thật PASS: PING, clean PNG qua production adapter, antivirus marker, MIME denial, timeout denial; [runbook](../runbooks/local-merchant-scanner.md) | Adapter chỉ cho loopback; target Merchant cần cùng network namespace phù hợp, nối bridge network đơn thuần không đủ. Chưa thử workflow/upload S3 |
| Identity/decision | Identity entry+Merchant riêng; business permissions theo cùng POLICY; step-up hiện hữu | Cần reviewer và decider độc lập, đúng scope; người nhận tự kích hoạt/đặt mật khẩu |
| Browser/manual acceptance | Technical D8/health/Profile/logout đã quan sát, UAT-10 PASS theo checklist | IAM denial, mobile và Merchant UAT còn thiếu; cần phiên IAM Root để tiếp tục |

Kiểm tra máy chỉ đọc ngày28/11: không tìm thấy AWS CLI, profile `elogistics-dev`
trong hai config mặc định đã kiểm tra, `AWS_PROFILE`, đường dẫn credentials qua
`AWS_SHARED_CREDENTIALS_FILE` hoặc file credentials mặc định của Windows user.
Không đọc nội dung credentials và không gửi request AWS. Đây là quan sát các vị
trí đó, không chứng minh mọi container/tài khoản đều không có quyền. AWS CLI không
phải điều kiện bắt buộc của AWS SDK; credential mechanism cho container cần được
nhóm cung cấp qua cách bảo vệ đã chọn, không gửi secret trong chat hoặc Git.

Các nguồn triển khai:

- [MerchantGovernanceConfiguration](../../app/backend/src/main/java/com/elogistic/backend/merchant/internal/MerchantGovernanceConfiguration.java): startup dependencies và public-port composition.
- [PrivateEvidenceConfiguration](../../app/backend/src/main/java/com/elogistic/backend/platform/internal/infrastructure/PrivateEvidenceConfiguration.java): private S3 allowlist, scanner và fail-closed configuration.
- [V42 canonical operators](../../app/backend/src/main/resources/db/migration/V42__merchant_application_governance.sql): operator-only policy/scope, receipt và guards; không chỉnh migration.
- [Native browser runtime](../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/web/AdminBrowserRuntime.java) và [business-contact fixture](../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/BusinessContactPostgresCases.java): test ngắn hạn dùng synthetic credentials, filesystem và controlled ClamAV daemon. Không chuyển fixture này thành tài khoản/môi trường người dùng hoặc gọi nó là AWS/ClamAV live acceptance.

## Bước mở dependency nhỏ nhất

1. Nhóm cung cấp cơ chế AWS access dùng được trong Docker và scanner target;
   xác nhận private-evidence được phép trên bucket dev đã quy định. Không cần hỏi
   lại tên bucket/region, không tự tạo bucket hoặc đổi policy AWS. Public SVG smoke
   hoặc quyền đọc ảnh public chưa đủ chứng minh quyền lưu chứng từ private.
2. Chuẩn bị exact target manifest riêng: source/image hash, loopback ports, owned
   project/volumes, physical LOCAL/TEST binding, các flags phụ thuộc, policy/consent
   và tập actor/scope/expiry. Tái sử dụng canonical provisioning/operator, không
   thêm API/schema/role hoặc dùng credentials runtime để gọi operator. Target
   rollout/authority review phải hoàn tất trước khi tạo hoặc thay đổi target đó.
3. Trên target đã được quản lý, recipient thực sự kích hoạt các synthetic accounts;
   applicant tạo business-contact fact, upload/screen evidence và submit qua
   canonical workflow. Phân công review qua command hiện hữu để sinh committed
   event; không tạo notification trực tiếp.
4. Thử UAT-11–13 trong [checklist](../quality/admin-core-manual-uat.md): current
   assignee thấy đúng event/revision, foreign account không thấy; reassign/resubmit/
   revoke/stale session bị kiểm tra lại; reviewer và decider khác nhau; audit và
   source giữ authority riêng; cuối cùng Profile/logout.

Gate giữ nguyên: chỉ các case có actual evidence mới được ghi PASS. D9 component
không cần viết lại hoặc rerun toàn bộ regression khi source/dependencies không
đổi. Staff-list audit vẫn paused; IAM/Staff previews8443/9443 và sandbox21443 không
được đổi grants/image/data để lấp dependency Merchant.

Không có runtime/Compose/SQL/flag, AWS object, tài khoản hay quyền nào được thay
đổi trong bước discovery này. Manual UAT và full Spec/portal acceptance vẫn mở.
Read-only Docker inspection đồng thời tìm thấy scanner trong project riêng
`argopost-scanner-e85f134385c0`, status healthy, image
`clamav/clamav:1.5.5@sha256:9b2f34be1f8be02f58edb1c8868dca99d6e04f8f8daf191f8448c762f563dde3`.
Network ID của scanner khác network sandbox IAM. Quan trọng hơn, scanner và
production adapter đều ràng buộc loopback; chỉ nối mạng không đáp ứng được.
Checkpoint29/11 đã kiểm chứng scanner riêng qua shared namespace của probe,
chưa bind nó vào workflow Merchant. Xem runbook scanner cho actual result.

Verification của bước docs-only: D9 contract validator110/110 PASS,15 mutation
controls; relative links của bốn tài liệu liên quan hợp lệ; git diff --check PASS
(còn cảnh báo LF/CRLF). Cả1.040 source fingerprints giữ nguyên; không rerun BE/PG/UI
vì không đổi source/dependencies. Safe receipt:
`.demo/menu6-review/manual-uat-preparation-20261128/safe-merchant-readiness-discovery.json`.

## Target preparation checkpoint —2026-11-29

[Target plan](admin-merchant-uat-target.plan.json) now lists candidate isolated
ports, required existing properties, separate actors and policy permissions,
S3 adapter prefix/operations, scanner shared-namespace constraints and acceptance
branches. Null values are unresolved inputs; the plan is deliberately not an
executable deployment manifest. Current IAM image is test tooling without the
canonical Merchant/Customer composition and cannot simply enable D9.

AWS readiness question is pending with Owner. No credential/SSO state is inferred
from lack of response. No target, bucket/policy/object, grants or business rows
were created. Root ordinary-account active/verified state and partial390px
visual verification were observed separately in the manual checklist.

## Owned LOCAL/TEST continuation — 2026-12-02

Owner accepted [Merchant Application Policy V1](../decisions/customer-account-merchant-admission.md#merchant-application-policy-v1) and a bounded dedicated4h database operator for the existing nam-m0-pricing-current target. This supersedes only the policy/operator inputs above, not permission for arbitrary AWS/Production or shared-target changes. Existing portable filesystem private-evidence adapter and ClamAV shared namespace were used; no AWS target required or modified. Native SYSTEM producer [Hoang receipt7340703330](https://github.com/phamquoainam/logistics-capstone-project/pull/82#issuecomment-7340703330) supplied existing contracts; actual synthetic actor IDs/receipts remain private locally, without invented cross-target IDs.

Dedicated operator: NOSUPERUSER/NOCREATEROLE/NOCREATEDB/NOREPLICATION/NOBYPASSRLS; exact existing merchant_governance_operator membership INHERIT true/SET false/ADMIN false, CONNECT only explicit application target, SCRAM authentication, fixed4h lease. Verify effective inherited/PUBLIC privileges and physical cluster/target before use. Existing V47 third callable operator was identified but unused; approved execution remained limited to V42 publish_local_application_policy/configure_local_reviewer_scope. No runtime privileges/private DML/owner membership added. Publication/current policy replay and three actor scopes succeeded; operator then NOLOGIN, membership removed, sessions0. Temporary Admin onboarding/invitation-delivery flags restored off; Root bootstrap never enabled. Existing volumes/M0/M1 cohorts retained.

Genuine UI/HTTPS/PG run now reaches submitted revision2, private screened evidence, reviewer information request and independent password-step-up approval with atomic one Organization/Owner and dashboard.read only. Shipments/contract/COD/credit are not implicitly granted. The evidence-download proxy defect and RED→GREEN headers/download checks are tracked in [Task Directory](../tasks/README.md#m1-nam-20261202); required patch CI/normal integration still pending. Additional schema-owner calls for standard pilot shipping entitlement are outside this two-function operator execution scope and remain unexecuted pending an explicit bounded decision or an already-authorized producer. This is a concrete privilege boundary, not a new administrative reviewer gate.
