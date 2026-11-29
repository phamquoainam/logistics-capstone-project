# Tasks 027 — platform-admin-audit-governance

NOT_STARTED; thứ tự là contract/fixture → DB → BE/HTTP → UI/channel → verification → full acceptance. Mỗi BC là gói end-to-end nội bộ, không thay phương pháp Spec-by-Spec. Không task nào DONE trong rebuild docs.

## D8 — approved Local/Test readonly startup inventory (not full BC350/351)

- [x] D8-CONTRACT — Owner approved D8A–D8C on 2026-11-27; ADR-0024 and exact accepted OpenAPI. Existing entry+technical authority; no new SQL/grants/read audit.
- [x] D8-BE — Platform immutable allowlist snapshot, Identity physical binding, Workflow GET with current/final authority and closed errors.
- [x] D8-UI — ADM-13 strict decoder, readonly/filter/refresh, health link, denial/source/late-response/mobile/keyboard gates.
- [x] D8-VERIFY — Focused source/config/HTTP/architecture tests, real PG expiry/revocation/timeout/no writes, owned Docker/SMTP/HTTPS/Edge, privacy/fingerprints/cleanup/runbook/traceability. [Evidence](../../docs/implementation/admin-personnel-security-v1.md#d8-approved-startup-configuration-read--2026-11-27). Component source/test only; full Spec acceptance remains open.

The remaining canonical targets retain their original NOT_STARTED/BLOCKED status.

## Selected non-S3 core handoff —2026-11-29

- [x] NON-S3-HANDOFF-PACKET — Consolidated existing component/isolated-fixture PASS evidence, actual manual observations, resumable sandbox instructions and residual scope in the [handoff](../../docs/implementation/admin-core-non-s3-handoff.md). Documentation deliverable only; no new runtime authority or full-spec task closure.
- [ ] NON-S3-OWNER-ACCEPTANCE — Owner acceptance decision is not yet recorded. Manual partial cases retain their evidence limits; AWS/S3-dependent Merchant UAT is deferred and Staff-list audit paused by Owner.

## REQ-V3-BC-031 / BC-031: Truy cập admin bằng quyền nghiệp vụ

- [ ] **T-BC-031-CONTRACT** — Chốt operation «Truy cập admin bằng quyền nghiệp vụ»: allowed actor R04, guard «Không mặc nhiên có Identity quyền; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-031-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-031-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-031-BE** — Implement «Truy cập admin bằng quyền nghiệp vụ» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-031-UI** — Tích hợp Internal scoped channel — Truy cập admin bằng quyền nghiệp vụ; action «Truy cập admin bằng quyền nghiệp vụ», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-031-VERIFY** — Chạy testcase riêng TEST-V3-BC-031-FLOW và AC-BC-031-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-031 trong traceability.

## REQ-V3-BC-036 / BC-036: Tra cứu audit nghiệp vụ liên quan

- [ ] **T-BC-036-CONTRACT** — Chốt operation «Tra cứu audit nghiệp vụ liên quan»: allowed actor R04, guard «Không xóa/sửa audit; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-036-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-036-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-036-BE** — Implement «Tra cứu audit nghiệp vụ liên quan» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-036-UI** — Tích hợp Internal scoped channel — Tra cứu audit nghiệp vụ liên quan; action «Tra cứu audit nghiệp vụ liên quan», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-036-VERIFY** — Chạy testcase riêng TEST-V3-BC-036-FLOW và AC-BC-036-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-036 trong traceability.

## REQ-V3-BC-043 / BC-043: Xem sự kiện bảo mật Identity

- [ ] **T-BC-043-CONTRACT** — Chốt operation «Xem sự kiện bảo mật Identity»: allowed actor R05, guard «Least privilege; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-043-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-043-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-043-BE** — Implement «Xem sự kiện bảo mật Identity» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-043-UI** — Tích hợp Internal scoped channel — Xem sự kiện bảo mật Identity; action «Xem sự kiện bảo mật Identity», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-043-VERIFY** — Chạy testcase riêng TEST-V3-BC-043-FLOW và AC-BC-043-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-043 trong traceability.

## REQ-V3-BC-124 / BC-124: Xem audit vận hành của Station

- [ ] **T-BC-124-CONTRACT** — Chốt operation «Xem audit vận hành của Station»: allowed actor R16, guard «Chỉ đọc; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-124-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-124-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-124-BE** — Implement «Xem audit vận hành của Station» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-124-UI** — Tích hợp Internal scoped channel — Xem audit vận hành của Station; action «Xem audit vận hành của Station», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-124-VERIFY** — Chạy testcase riêng TEST-V3-BC-124-FLOW và AC-BC-124-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-124 trong traceability.

## REQ-V3-BC-125 / BC-125: Đọc audit events đúng phạm vi

- [ ] **T-BC-125-CONTRACT** — Chốt operation «Đọc audit events đúng phạm vi»: allowed actor R17, guard «Read only, không sửa/xóa; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-125-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-125-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-125-BE** — Implement «Đọc audit events đúng phạm vi» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-125-UI** — Tích hợp Internal scoped channel — Đọc audit events đúng phạm vi; action «Đọc audit events đúng phạm vi», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-125-VERIFY** — Chạy testcase riêng TEST-V3-BC-125-FLOW và AC-BC-125-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-125 trong traceability.

## REQ-V3-BC-128 / BC-128: Xem lịch sử phân quyền và thu hồi quyền

- [ ] **T-BC-128-CONTRACT** — Chốt operation «Xem lịch sử phân quyền và thu hồi quyền»: allowed actor R17, guard «Không quản lý tài khoản; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-128-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-128-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-128-BE** — Implement «Xem lịch sử phân quyền và thu hồi quyền» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-128-UI** — Tích hợp Internal scoped channel — Xem lịch sử phân quyền và thu hồi quyền; action «Xem lịch sử phân quyền và thu hồi quyền», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-128-VERIFY** — Chạy testcase riêng TEST-V3-BC-128-FLOW và AC-BC-128-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-128 trong traceability.

## REQ-V3-BC-252 / BC-252: Thao tác thay đổi assignment/chấp nhận tổn thất cần quyền riêng

- [ ] **T-BC-252-CONTRACT** — Chốt operation «Thao tác thay đổi assignment/chấp nhận tổn thất cần quyền riêng»: allowed actor R24, guard «Không mặc định có privilege đặc biệt; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-252-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-252-DB** — Chứng minh không ghi effect bị cấm; không thêm positive schema/seed.
- [ ] **T-BC-252-BE** — Implement «Thao tác thay đổi assignment/chấp nhận tổn thất cần quyền riêng» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, deny all unauthorized states, không positive branch.
- [ ] **T-BC-252-UI** — Tích hợp Internal scoped channel — Thao tác thay đổi assignment/chấp nhận tổn thất cần quyền riêng; không nút cấp hành vi cấm; direct API denial vẫn bắt buộc.
- [ ] **T-BC-252-VERIFY** — Chạy testcase riêng TEST-V3-BC-252-DENY và AC-BC-252-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-252 trong traceability.

## REQ-V3-BC-279 / BC-279: Audit quyết định chuyển tuyến và ngoại lệ

- [ ] **T-BC-279-CONTRACT** — Chốt operation «Audit quyết định chuyển tuyến và ngoại lệ»: allowed actor R27, guard «Chỉ quyền được ủy quyền, không xóa log; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-279-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-279-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-279-BE** — Implement «Audit quyết định chuyển tuyến và ngoại lệ» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-279-UI** — Tích hợp Internal scoped channel — Audit quyết định chuyển tuyến và ngoại lệ; action «Audit quyết định chuyển tuyến và ngoại lệ», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-279-VERIFY** — Chạy testcase riêng TEST-V3-BC-279-FLOW và AC-BC-279-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-279 trong traceability.

## REQ-V3-BC-306 / BC-306: Phân công vai trò nghiệp vụ nhân sự theo ủy quyền

- [ ] **T-BC-306-CONTRACT** — Chốt operation «Phân công vai trò nghiệp vụ nhân sự theo ủy quyền»: allowed actor R04, guard «Không tự cấp admin bảo mật/Identity; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-306-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-306-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-306-BE** — Implement «Phân công vai trò nghiệp vụ nhân sự theo ủy quyền» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-306-UI** — Tích hợp Internal scoped channel — Phân công vai trò nghiệp vụ nhân sự theo ủy quyền; action «Phân công vai trò nghiệp vụ nhân sự theo ủy quyền», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-306-VERIFY** — Chạy testcase riêng TEST-V3-BC-306-FLOW và AC-BC-306-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-306 trong traceability.

## REQ-V3-BC-308 / BC-308: Xem báo cáo doanh thu, sản lượng, chất lượng dịch vụ

- [ ] **T-BC-308-CONTRACT** — Chốt operation «Xem báo cáo doanh thu, sản lượng, chất lượng dịch vụ»: allowed actor R04, guard «Theo tổ chức/vùng được cấp phép; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-308-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-308-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-308-BE** — Implement «Xem báo cáo doanh thu, sản lượng, chất lượng dịch vụ» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-308-UI** — Tích hợp Internal scoped channel — Xem báo cáo doanh thu, sản lượng, chất lượng dịch vụ; action «Xem báo cáo doanh thu, sản lượng, chất lượng dịch vụ», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-308-VERIFY** — Chạy testcase riêng TEST-V3-BC-308-FLOW và AC-BC-308-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-308 trong traceability.

## REQ-V3-BC-313 / BC-313: Giám sát thay đổi quyền và sự kiện Identity

- [ ] **T-BC-313-CONTRACT** — Chốt operation «Giám sát thay đổi quyền và sự kiện Identity»: allowed actor R05, guard «Chỉ phạm vi bảo mật, append-only audit; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-313-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-313-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-313-BE** — Implement «Giám sát thay đổi quyền và sự kiện Identity» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-313-UI** — Tích hợp Internal scoped channel — Giám sát thay đổi quyền và sự kiện Identity; action «Giám sát thay đổi quyền và sự kiện Identity», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-313-VERIFY** — Chạy testcase riêng TEST-V3-BC-313-FLOW và AC-BC-313-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-313 trong traceability.

## REQ-V3-BC-314 / BC-314: Xem lịch sử thay đổi quyền và quản trị

- [ ] **T-BC-314-CONTRACT** — Chốt operation «Xem lịch sử thay đổi quyền và quản trị»: allowed actor R17, guard «Read-only, scoped, immutable source; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-314-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-314-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-314-BE** — Implement «Xem lịch sử thay đổi quyền và quản trị» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-314-UI** — Tích hợp Internal scoped channel — Xem lịch sử thay đổi quyền và quản trị; action «Xem lịch sử thay đổi quyền và quản trị», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-314-VERIFY** — Chạy testcase riêng TEST-V3-BC-314-FLOW và AC-BC-314-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-314 trong traceability.

## REQ-V3-BC-348 / BC-348: Quản lý tenant và quyền quản trị nền tảng cấp cao

- [ ] **T-BC-348-CONTRACT** — Chốt operation «Quản lý tenant và quyền quản trị nền tảng cấp cao»: allowed actor R31, guard «Privilege boundary, approval và session assurance; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-348-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-348-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-348-BE** — Implement «Quản lý tenant và quyền quản trị nền tảng cấp cao» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-348-UI** — Tích hợp Internal scoped channel — Quản lý tenant và quyền quản trị nền tảng cấp cao; action «Quản lý tenant và quyền quản trị nền tảng cấp cao», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-348-VERIFY** — Chạy testcase riêng TEST-V3-BC-348-FLOW và AC-BC-348-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-348 trong traceability.

## REQ-V3-BC-349 / BC-349: Cấu hình phân vùng tổ chức ở cấp nền tảng

- [ ] **T-BC-349-CONTRACT** — Chốt operation «Cấu hình phân vùng tổ chức ở cấp nền tảng»: allowed actor R31, guard «Không tự có quyền sở hữu Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-349-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-349-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-349-BE** — Implement «Cấu hình phân vùng tổ chức ở cấp nền tảng» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-349-UI** — Tích hợp Internal scoped channel — Cấu hình phân vùng tổ chức ở cấp nền tảng; action «Cấu hình phân vùng tổ chức ở cấp nền tảng», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-349-VERIFY** — Chạy testcase riêng TEST-V3-BC-349-FLOW và AC-BC-349-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-349 trong traceability.

## REQ-V3-BC-350 / BC-350: Quản lý feature flags theo kiểm soát thay đổi

- [ ] **T-BC-350-CONTRACT** — Chốt operation «Quản lý feature flags theo kiểm soát thay đổi»: allowed actor R31, guard «Audit, rollback và rollout scope; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-350-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-350-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-350-BE** — Implement «Quản lý feature flags theo kiểm soát thay đổi» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-350-UI** — Tích hợp Internal scoped channel — Quản lý feature flags theo kiểm soát thay đổi; action «Quản lý feature flags theo kiểm soát thay đổi», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-350-VERIFY** — Chạy testcase riêng TEST-V3-BC-350-FLOW và AC-BC-350-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-350 trong traceability.

## REQ-V3-BC-351 / BC-351: Quản lý chính sách nền tảng được phân quyền

- [ ] **T-BC-351-CONTRACT** — Chốt operation «Quản lý chính sách nền tảng được phân quyền»: allowed actor R31, guard «Policy versioning và phê duyệt; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-351-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-351-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-351-BE** — Implement «Quản lý chính sách nền tảng được phân quyền» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-351-UI** — Tích hợp Internal scoped channel — Quản lý chính sách nền tảng được phân quyền; action «Quản lý chính sách nền tảng được phân quyền», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-351-VERIFY** — Chạy testcase riêng TEST-V3-BC-351-FLOW và AC-BC-351-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-351 trong traceability.

## REQ-V3-BC-352 / BC-352: Phê duyệt tác vụ quản trị đặc biệt theo quy trình

- [ ] **T-BC-352-CONTRACT** — Chốt operation «Phê duyệt tác vụ quản trị đặc biệt theo quy trình»: allowed actor R31, guard «Dual approval khi policy yêu cầu; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-352-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-352-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-352-BE** — Implement «Phê duyệt tác vụ quản trị đặc biệt theo quy trình» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-352-UI** — Tích hợp Internal scoped channel — Phê duyệt tác vụ quản trị đặc biệt theo quy trình; action «Phê duyệt tác vụ quản trị đặc biệt theo quy trình», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-352-VERIFY** — Chạy testcase riêng TEST-V3-BC-352-FLOW và AC-BC-352-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-352 trong traceability.

## REQ-V3-BC-353 / BC-353: Giám sát thao tác đặc quyền và break-glass

- [ ] **T-BC-353-CONTRACT** — Chốt operation «Giám sát thao tác đặc quyền và break-glass»: allowed actor R31, guard «Reason, expiry, immutable audit; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-353-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-353-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-353-BE** — Implement «Giám sát thao tác đặc quyền và break-glass» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-353-UI** — Tích hợp Internal scoped channel — Giám sát thao tác đặc quyền và break-glass; action «Giám sát thao tác đặc quyền và break-glass», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-353-VERIFY** — Chạy testcase riêng TEST-V3-BC-353-FLOW và AC-BC-353-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-353 trong traceability.

## REQ-V3-BC-361 / BC-361: Vận hành production có kiểm soát

- [ ] **T-BC-361-CONTRACT** — Chốt operation «Vận hành production có kiểm soát»: allowed actor R32, guard «Approval, least privilege, audit; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-361-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-361-DB** — Review forward schema/index/constraint của identity cho policy/audit/read projection nếu persistence mới; migrate empty/upgrade V1–V6, runtime DML/no DDL, rollback compatibility. Query-only phải chứng minh không cần DDL, không tạo bảng thừa.
- [ ] **T-BC-361-BE** — Implement «Vận hành production có kiểm soát» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, transaction/audit/receipt, fail-closed dependency, conflict/unknown/recovery; no internals access.
- [ ] **T-BC-361-UI** — Tích hợp Internal scoped channel — Vận hành production có kiểm soát; action «Vận hành production có kiểm soát», loading/empty/error/conflict/pending/revoked, scope-safe navigation/cache và accessibility; không mock success.
- [ ] **T-BC-361-VERIFY** — Chạy testcase riêng TEST-V3-BC-361-FLOW và AC-BC-361-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-361 trong traceability.

## REQ-V3-BC-362 / BC-362: Không impersonate Merchant tùy ý

- [ ] **T-BC-362-CONTRACT** — Chốt operation «Không impersonate Merchant tùy ý»: allowed actor R32, guard «Session/account controls và evidence; permission code DECISION_REQUIRED (no runtime allowlist expansion)», resource policy/audit/read projection, exact input/result/error/state/version/key/retention; viết fixtures AC-BC-362-SUCCESS/DENY/RECOVERY với expected DB changes trước code.
- [ ] **T-BC-362-DB** — Chứng minh không ghi effect bị cấm; không thêm positive schema/seed.
- [ ] **T-BC-362-BE** — Implement «Không impersonate Merchant tùy ý» qua application/public API/HTTP hoặc machine/channel đúng contract; current guard/scope, deny all unauthorized states, không positive branch.
- [ ] **T-BC-362-UI** — Tích hợp Internal scoped channel — Không impersonate Merchant tùy ý; không nút cấp hành vi cấm; direct API denial vẫn bắt buộc.
- [ ] **T-BC-362-VERIFY** — Chạy testcase riêng TEST-V3-BC-362-DENY và AC-BC-362-SUCCESS/DENY/RECOVERY: unit/contract/HTTP/PG/browser hoặc channel tương ứng; race/replay/fault nếu mutation; lưu exact source+integration SHA/artifacts, map REQ-V3-BC-362 trong traceability.


- [ ] T-LEGACY-L027: map từng obligation legacy ở spec sang implementation/negative/compatibility testcase, bao gồm phần consumer; không đóng full spec khi requirement legacy còn chưa được chứng minh hoặc disposition rõ.

## Closure toàn Spec

- [ ] T-L027-FULL: từng REQ có AC/design/task/code/API/DB/UI/test/receipt; lint/typecheck/build/test theo app liên quan, required Architecture/H2/PG18 CI exact revision, report/privacy/owned cleanup và backward compatibility giữ nguyên; no unresolved blocking findings.
- [ ] T-L027-ACCEPT: scoped PR integration PASS → Owner merge → regression trên merge SHA → Owner full-spec acceptance riêng. Chưa tick vì docs promotion.

## D9 — approved current-assignee notification component

- [x] D9-CONTRACT — Owner explicitly approved D9A–D9C on 2026-11-27; ADR-0025 and exact accepted OpenAPI retain the reviewed source/authority/wire boundary.
- [x] D9-BE — Merchant-owned bounded current-assignment/event projection; existing Identity read/referenced-subject admissions; Notifications DTO; Workflow public composition; default-off physical Local/Test gate; no DML/DDL/grants/provider.
- [x] D9-UI — Notifications pane, strict decoder, own source link, same-policy mount, local time window/page/refresh, error and late-response clearing; explicit missing categories/history/read tracking.
- [x] D9-LOCAL-VERIFY — 31 distinct targeted backend/architecture/real PG/native tests (checkpoint + fixture-only retest), 40 UI units, six FE units, 22 CI inventory tests, 110 contract checks/15 mutations, lint/build both modes PASS. See [evidence](../../docs/implementation/admin-work-notifications.evidence.md). Existing42 migration contents and user previews preserved.
- [ ] D9-REAL-TARGET-UAT — No new target enabled or user preview rebuilt/granted; controlled real-target validation remains separate. This does not block the completed source/test component or imply full Spec/ADM-17 acceptance.

Remaining canonical obligations and full-spec acceptance checkboxes above stay open.

## Selected core6–9 regression tooling (no new business capability)

- [x] CORE-REGRESSION-RUNNER — One explicit owned-check command; finite existing contract/PG method selection, fresh/all-pass receipts, sequential real Docker verifiers with separate image tags, source/preview preservation and bounded owned cleanup observation.
- [x] CORE-REGRESSION-VERIFY — Final15 gates PASS in one run:150 backend including19 PG/five native,39 FE units,69 UI units, two Docker verifiers, lint/build/contract/inventory. See [evidence](../../docs/implementation/admin-core-regression.evidence.md).
- [ ] CORE-MANUAL-UAT — Controlled real-target manual UAT remains separate; user preview defaults/grants remain unchanged. Full Spec acceptance and canonical BC tasks above remain open.

## Manual core UAT preparation (2026-11-28)

- [x] CORE-MANUAL-SANDBOX-PREP — Separate owned launcher/image/project/volumes and blank case checklist; probe verifies pending-invitation guards, ownership, stop/resume, cleanup, TLS/mail/Edge pages; handoff sandbox21443/21025 healthy. [Evidence](../../docs/implementation/admin-manual-uat-preparation.evidence.md).
- [ ] CORE-MANUAL-OWNER-EXECUTION — Recipient verification/password choice and case-by-case actual UAT results remain pending. Merchant/D9 manual target is still a dependency; no full acceptance checkbox changed.
