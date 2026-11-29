# D8 — Đọc cấu hình khởi động và feature flags, Local/Test

**Cập nhật 2026-11-27: Owner đã duyệt rõ D8A–D8C.**
[ADR-0024](../architecture/decisions/ADR-0024-local-test-startup-configuration-read.md)
và [accepted OpenAPI](../../contracts/openapi/admin-platform-configuration.yaml)
đóng băng phạm vi triển khai source/test. Nội dung PROPOSED bên dưới giữ làm lịch
sử review; không phải trạng thái approval hiện hành. Kết quả hiện hành:
**COMPONENT_SOURCE_TEST_READY cho D8 đã duyệt**, gồm PostgreSQL/SMTP/HTTPS/Docker/
Edge cô lập. Xem [evidence](admin-personnel-security-v1.md#d8-approved-startup-configuration-read--2026-11-27)
và [runbook](../runbooks/local-platform-configuration.md). Chưa nghiệm thu toàn bộ
ADM-13/Spec027 hoặc bật D8 trong hai preview người dùng.

Ngày 2026-11-27. **PROPOSED_NOT_APPROVED; NOT_IMPLEMENTED.**
Đây là packet xin review capability/API mới, không phải chỉ thị triển khai hoặc
nghiệm thu ADM-13. [OpenAPI cụ thể](admin-platform-configuration-read.contract.proposed.json)
và [validator](../../contracts/platform-configuration-review/validate.mjs) chỉ kiểm
tra hợp đồng tách biệt. Chưa đăng ký route, reader, flag hoặc Docker option D8.

## Yêu cầu, ưu tiên và inventory

Owner yêu cầu hoàn thiện phần chính xuyên mục 6–9, sau đó làm sâu từng mục.
Luồng Identity đã có evidence D7. D8 bổ sung quan sát cấu hình cho mục 7 và nối
với trang health hiện hữu; không trực tiếp mở khóa một bước vận đơn mới. Phân
loại **P1_ENHANCEMENT / BLOCKED_CONTRACT**, không tự gọi là P0 E2E blocker.
Quote → Booking → Pickup → Network → Delivery/Return → Finance → Support/Claim
không đổi command, dữ liệu, invariant, custody, ledger hoặc quyền thực thi.

| Nguồn | Mapping và giới hạn |
|---|---|
| Admin Full DOCX ADM-13, đoạn 0494–0519 | Registry có owner/schema/sensitivity; phân loại môi trường; yêu cầu version, rollout, approval, rollback chưa có nguồn |
| Admin Full DOCX ADM-14, đoạn 0520–0546 | Liên kết quan sát kỹ thuật; cấu hình bật không chứng minh API/worker/provider healthy |
| North Star mục 0–3, 6, 9 | Canonical source, quyền đã review, không tự dựng source hoặc nghiệm thu cả menu |
| [Spec027](../../specs/027-platform-admin-audit-governance/spec.md), [design](../../specs/027-platform-admin-audit-governance/design.md), [tasks](../../specs/027-platform-admin-audit-governance/tasks.md) | BC350/R31 feature flags và BC351 policies có guard/audit/rollout; exact permissions còn DECISION_REQUIRED; D8 không hoàn thành các capability này |
| [DoR](../codex/definition-of-ready.md), [AGENTS](../../AGENTS.md) | Cần duyệt path/DTO/quyền trước production feature; chia phần độc lập khi còn blocking |

DOCX chuẩn tại `docs/business-references/ArgoPost_Administration_Console_Admin_Portal_Functional_Menu_Specification_Full.docx`,
SHA256 `58f43be7ba88255fb1483fe3c3222f02822e2a668c6079d785d168f4d7987a46`.
Số đoạn theo XML `w:body//w:p`, gồm ô bảng; không phải số trang.
North Star hiện nằm ngoài repo tại `../ARGOPOST_PROJECT_NORTH_STAR.md`.

Inventory: các configuration class Identity/Merchant đọc các key đã tồn tại bên
dưới. Platform chưa có ConfigVersion, FeatureFlag registry, RolloutPlan hay
ChangeApproval public port/table. Không dùng env dump, Actuator env hoặc tạo
version/approval giả để lấp khoảng trống. Mọi nội dung dưới đây là quyết định đề
xuất mới; chưa mở rộng accepted `identity-access.yaml`, grants hoặc migrations.

## D8A — Authority, nguồn và isolation

- Reader chỉ dành cho current ACTIVE SYSTEM dedicated Admin đã có cả
  `ADMIN_DASHBOARD_READ` và `ADMIN_TECHNICAL_READ`, qua public `AdminAdmission` /
  `AdminReadContext`. Không suy R29/R31 từ tên vai trò, không tạo permission code.
  Exact IAM, Staff, Customer, Technical-only thiếu entry hoặc session khác đều
  không được kế thừa quyền. Hai preview IAM/Staff của người dùng giữ nguyên grant.
- Flag opt-in mới được đề xuất: `platform.admin-configuration-read.enabled`,
  mặc định `false`. Chỉ identity/postgres, SANDBOX, environment LOCAL hoặc TEST,
  direct TLS, forwarded NONE và physical Admin binding hiện hữu khớp môi trường.
  Production/prod/demo/migration hoặc cấu hình isolation sai phải fail startup
  khi opt-in. Không biến localhost hoặc profile thành bằng chứng quyền.
- Platform sở hữu public port mới dự kiến `platform.api.AdminConfigurationFacts`.
  Implementation chỉ đọc đúng tám key allowlist một lần sau startup thành công;
  giữ immutable snapshot. Workflow adapter phối hợp port này với public Identity
  admission; Platform không import Identity internal hoặc nhận token/Environment
  tùy ý từ request. Không tạo transaction/authority engine thứ hai.
- Tám giá trị chỉ nhận chuỗi canonical `true`/`false`; key vắng dùng mặc định
  `false` vốn có của owner. Giá trị không canonical làm reader unavailable;
  không ép kiểu, bỏ dòng lỗi hoặc trả false giả. Không sửa cách owner hiện tại
  parse/enable feature. Owner có thể tự fail startup theo policy riêng.
- Trước startup-ready, flag tắt hoặc snapshot lỗi: authorized GET nhận 503. Không
  gọi network/provider, enumeration PropertySources, env-prefix lookup, raw SQL
  xuyên owner hoặc đọc secret để xây response. Mỗi lần refresh vẫn đọc snapshot
  khởi động này; chỉ restart mới chụp lại cấu hình.
- Một admission read-only REPEATABLE READ kiểm tra entry/technical/current session
  trước source và final trước xuất body. Dùng environment từ binding hiện hành;
  mismatch với snapshot hoặc clock observedAt < capturedAt phải 503. Read không
  kéo dài idle. Bảo toàn timeout/lock/revocation semantics của admission hiện hữu.
- D8 không append read audit vào read-only transaction. Chỉ metadata không bí mật,
  trace bằng request ID; **không có persisted config-read audit mới**. Đây là một
  phần cụ thể cần review. Change audit/approval/rollback vẫn thiếu và mọi write
  bị loại khỏi D8. Không dùng `AdminCommandAdmission` của Merchant để ghi audit,
  không sửa audit FK và không mở lại Staff-list audit mà Owner đã tạm dừng.

Danh sách cố định theo đúng thứ tự (owner dưới đây là owner của key, không phải
người dùng được giao quyền):

| Key | Owner | Schema | Sensitivity |
|---|---|---|---|
| `identity.admin-dashboard.enabled` | identity | BOOLEAN | NON_SECRET_OPERATIONAL_METADATA |
| `identity.admin-onboarding.enabled` | identity | BOOLEAN | NON_SECRET_OPERATIONAL_METADATA |
| `identity.iam-onboarding.enabled` | identity | BOOLEAN | NON_SECRET_OPERATIONAL_METADATA |
| `identity.iam-onboarding.delivery-enabled` | identity | BOOLEAN | NON_SECRET_OPERATIONAL_METADATA |
| `identity.staff-directory.enabled` | identity | BOOLEAN | NON_SECRET_OPERATIONAL_METADATA |
| `identity.security-events.enabled` | identity | BOOLEAN | NON_SECRET_OPERATIONAL_METADATA |
| `identity.iam-operations-read.enabled` | identity | BOOLEAN | NON_SECRET_OPERATIONAL_METADATA |
| `merchant.admin-governance.enabled` | merchant | BOOLEAN | NON_SECRET_OPERATIONAL_METADATA |

Đây là inventory được duyệt riêng, không phải toàn bộ config và không tự thêm key
khi code có flag mới. Không trả TLS/key material, origins/URLs, JDBC, AWS/S3,
SMTP, email, user/realm IDs, credentials, providers hoặc giá trị môi trường khác.

## D8B — Wire đề xuất đóng băng để review

GET `/api/v1/admin/platform/configuration`, bearer auth hiện hữu. Không query,
không request body. Auth/current permissions được kiểm tra trước đọc source và
validation nhạy cảm. Unknown/duplicate query hoặc body đều 400; các method ghi
không được đăng ký. Không có ETag, mutation receipt, pagination hoặc custom filter.

200 gồm đúng các field:

```json
{
  "scope": "CURRENT_DEPLOYMENT_STARTUP",
  "environment": "LOCAL",
  "rollout": "SANDBOX",
  "capturedAt": "2026-11-27T00:00:00Z",
  "observedAt": "2026-11-27T00:00:01Z",
  "access": "READ_ONLY_RESTART_REQUIRED",
  "flags": [
    {
      "key": "identity.admin-dashboard.enabled",
      "owner": "identity",
      "schema": "BOOLEAN",
      "sensitivity": "NON_SECRET_OPERATIONAL_METADATA",
      "configuredEnabled": true
    }
  ],
  "coverage": {
    "configurationVersions": "SOURCE_NOT_IMPLEMENTED",
    "changeApprovals": "SOURCE_NOT_IMPLEMENTED",
    "scheduledRollouts": "SOURCE_NOT_IMPLEMENTED",
    "runtimeHealth": "NOT_INFERRED"
  }
}
```

Đoạn JSON trên chỉ rút gọn mảng để giải thích; response thật bắt buộc đủ đúng
tám phần tử theo bảng, key/owner không được tráo/nhân đôi. OpenAPI là schema
đầy đủ. UTC canonical `Z`, tối đa 6 chữ số thập phân; observedAt >= capturedAt.
Validation quan hệ thời gian là application invariant, không giả vờ JSON Schema
chuẩn có thể kiểm tra so sánh hai timestamp. LOCAL/TEST là hai giá trị duy nhất.

Các error đóng `{code,message,requestId}`: 400 `VALIDATION_FAILED`, 401
`SESSION_INVALID`, 403 `ACCESS_DENIED`, 503 `SERVICE_UNAVAILABLE`. Message cố định
`Request rejected.`; safe UUID requestId trùng header. Reuse finite public Admin
failure codes; envelope mới được review rõ ở đây, không đổi envelope Dashboard.
Mọi response do route sở hữu có `Cache-Control: no-store`, UUID `X-Request-Id`,
JSON, `Referrer-Policy: no-referrer`, `X-Content-Type-Options: nosniff`.
Không echo query, môi trường thô, key bất kỳ, SQL/provider exceptions hoặc token.

## D8C — UI, test và delivery gate sau khi được duyệt

UI `/admin/platform/configuration` sử dụng route placeholder ADM-13 hiện hữu,
chỉ khả dụng với đúng hai quyền D8A. Bảng readonly hiển thị key, owner, BOOLEAN,
sensitivity, “Được cấu hình bật/tắt”, môi trường và thời điểm snapshot; chỉ có
refresh, lọc key/owner cục bộ và link `/admin/platform/health` đã có. Nêu rõ cấu
hình cần restart và không chứng minh health/capability/delivery/approval.
Version/approval/rollout hiển thị chưa có nguồn. Không có toggle, save, draft,
approve, kill switch, break-glass, rollback, recovery hoặc link thay secret.
Không dùng permissions/phạm vi IAM để cấp reader Technical.

Loading/401/403/503/malformed response đóng dữ liệu cũ; hủy/ignore late response
khi unmount hoặc authority thay đổi. Không đọc khi query route lạ. Bảng mobile
cuộn cục bộ; focus/labels/keyboard đầy đủ, không page overflow, không persist dữ
liệu/bearer vào browser storage. Không đồng nhất unavailable với tám giá trị false.

Thứ tự công việc, chỉ bắt đầu runtime sau approval D8A–D8C:

1. Ghi ADR-0024 nếu số còn trống và accepted contract; giữ packet này làm lịch sử.
   Bổ sung decomposition vào Spec027, không tick full BC350/351 acceptance.
2. Tests source/authority/HTTP trước hoặc cùng implementation; platform public
   port, immutable source, workflow reader và default-off gated composition.
3. FE strict decoder và route/navigation theo quyền đã review, giữ health view
   hiện hữu và các cross-links Identity; không sửa Dashboard aggregates.
4. Unit/architecture/HTTP: tám key, wrong key/owner/type/extra field/order/count,
   invalid/offset/future timestamp, snapshot missing, config invalid/default,
   secret sentinel, auth-before-source, flags false != health, methods/query/body.
5. Real PostgreSQL: current physical binding/session, entry+technical deny matrix,
   session expiry, grant revocation/final denial, no read audit/idle writes;
   clock-back/source failure 503, timeout recovery. Không dùng H2 thay fixture.
6. Real owned Docker/PostgreSQL/SMTP/HTTPS/Edge: dedicated Technical Admin đi
   qua invitation/activation fixture hiện hữu, đăng nhập → configuration →
   health → account/logout; IAM/Staff/Customer denied, UI refresh/failure clears,
   keyboard/mobile và storage. Không cấp quyền/reset hai preview người dùng.
7. Lint/typecheck/build, contract controls, source/privacy scan, traceability,
   runbook, cleanup riêng fixture và kết quả có scope trước khi DONE component.

DoR chưa đóng: approval chính xác cho D8A (quyền/read tracing/snapshot semantics),
D8B (GET/DTO/errors) và D8C (UI/test/delivery). Chưa có migration, DB grant, provider
mới hoặc accepted API thay đổi. Full ADM-13 gồm versioned mutation, rollout theo
role/Organization, dual approval, audit và rollback cần nguồn/contract riêng;
không được nghiệm thu bằng readonly D8 hoặc 27 UI tests của mục 9.
