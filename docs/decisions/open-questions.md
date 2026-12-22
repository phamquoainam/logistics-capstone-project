# Open Decisions / Assumptions Register

**DEC-02 foundation execution — 2026-10-15:** user explicitly approved Phases B–F
and reuse of feature/d1-02-toolchain-closure. ACCEPTED/IMPLEMENTED for this local
scope: Node24.13.0/npm11.6.2 exact pin, existing Expo57.0.27/RN0.86.3 baseline,
SDK-compatible lint/test tooling and Pixel7 native debug starter target with
com.elogistic.shipper.dev. Gates PASS with [execution evidence](../implementation/d1-02-toolchain-evidence.md).
Online latest-patch advisory remains FAIL/OPEN and upstream nonfatal findings/
security maintenance remain open; no upgrade or zero-warning/security assertion.
DEC-02 table stays BLOCKING for broader native scan/location/SQLite/business
feature decisions in009/015, not for already verified local starter tooling.

**Quy tắc:** mọi `[BLOCKING]` phải có owner và ADR/decision trước khi Codex triển khai feature liên quan. `PROPOSED` có thể dùng làm phương án để review nhưng không được gắn nhãn [REPORT]. `CONFIG` phải có default được phê duyệt trước demo.

| ID | Mức | Quyết định còn mở | Feature | Cách chốt / evidence |
| --- | --- | --- | --- | --- |
| DEC-01 | BLOCKING | Phiên bản Spring Boot, Spring Modulith và Java distribution/patch | 001 | Maven wrapper build smoke + compatibility verified |
| DEC-02 | BLOCKING | Node/package manager/React/Vite/Expo SDK, Android emulator & dev build | 001,009,015 | lockfile + native scan/location/SQLite spikes |
| DEC-03 | ACCEPTED — browser design only, 2026-10-20 | JWT access15m, rotating opaque refresh, backend revocation, absolute8h/idle30m; separate production trust | 002 | Owner baseline-recovery approval; [ADR-0009](../architecture/decisions/ADR-0009-production-identity-lifecycle.md); runtime smoke UNVERIFIED |
| DEC-04 | ACCEPTED — design only, 2026-10-20 | Admin provisioning, verified-email invitation24h/recovery15m, no public registration; default-deny scopes | 002 | Owner baseline-recovery approval; [ADR-0009](../architecture/decisions/ADR-0009-production-identity-lifecycle.md); sandbox only, production provider unapproved |
| DEC-05 | BLOCKING | Danh mục địa chỉ/vùng tính cước áp dụng ở VN | 003,004 | sample data, catalog version and business approval |
| DEC-06 | BLOCKING | Map tiles, geocoding, matrix provider, coverage, pricing/quota/license | 003,010 | provider integration + fallback spike |
| DEC-07 | BLOCKING | Khối lượng quy đổi, đơn vị, bậc giá, VAT/fees, discount order và rounding | 004 | golden tariff cases signed off |
| DEC-08 | CONFIG | Quote TTL, tariff effective time zone và cache invalidation TTL | 004 | choose config values + tests |
| DEC-09 | PARTIALLY_ACCEPTED | [Hoàn cước và điều chỉnh FR-F04](../../specs/018-billing-ledger-fees-invoices/spec.md#dec09-refund) và [bàn giao hoàn T14](../../specs/016-returns-reverse-logistics/spec.md#t14-return) trong LOCAL/TEST. Giữ nguyên quyết định riêng về Shipment identity, external reference, draft và quyền hủy. | 005 | Nam, 17/12/2026 |
| DEC-10 | BLOCKING | Trình tự lock khi confirm transaction order/wallet/reservation; retry on deadlock | 005,006,007 | concurrent real DB tests |
| DEC-11 | BLOCKING | Wallet representation VND, account mapping cho double entry, fee funding | 006,011 | accounting sample reconciled |
| DEC-12 | BLOCKING | VNPay Sandbox keys/signing/version/callback/IPN validation | 006 | signature verified in sandbox tests |
| DEC-13 | BLOCKING | Inventory SKU units, QC quarantine, reservation source ownership | 007 | warehouse sample cases |
| DEC-14 | CONFIG | Hub backlog threshold; manifest/leg SLA and custody signoff method | 008 | demo use cases + edge tests |
| DEC-15 | BLOCKING | POD object provider, private bucket, max size/type, retention and signed read | 009 | secure upload/read/delete smoke |
| DEC-16 | PARTIALLY_ACCEPTED | [Giao thất bại và giao lại](../../specs/015-lastmile-attempt-pod/design.md#dec16-failed-delivery) · Personal/Business non-COD LOCAL/TEST. Giữ lịch sử 13/12. [Lô mới từ quyết định 15/12](../../specs/015-lastmile-attempt-pod/design.md#cur07-20261215) có hai lần giao và thời hạn dưới 24 giờ. | 015/016 | Chưa cấp quyền ghi hoặc kích hoạt. Giữ ranh giới POD, COD và Finance. |
| DEC-17 | BLOCKING | Route solver OR-Tools compatibility; matrix origin, fallback, constraints | 010 | native/Java solver spike and dataset |
| DEC-18 | CONFIG | GPS accuracy and stale thresholds, background permission, transport polling/socket | 010,015 | device tests + latency measurement |
| DEC-19 | ACCEPTED LOCAL/TEST | [Chốt ngày, chênh lệch, quyết toán và chi mô phỏng](../../specs/019-cod-reconciliation-merchant-settlement/spec.md#dec19-settlement). Chưa cấp quyền kỹ thuật hoặc xác nhận nghiệm thu. | 011 | Nam, 17/12/2026 |
| DEC-20 | PARTIALLY_ACCEPTED — LOCAL/TEST Shipment P0 2026-12-03 + bounded storage exception 2026-12-04; other KPI/notification scopes CONFIG | `OWNER-CUS05F-LOCAL-20261203`: in-app current Personal owner/Business initial Owner; genuine handover/receiving/completed-delivery only, dedup/current access/read-unread, no external channels. `OWNER-CUS05F-NOTICE-LOCAL-20261204` permits exactly one metadata table and six mutable columns; [storage/ACL scope](../../specs/028-notifications-analytics-sla/design.md#shipment-in-app-persistence). [Business policy](../../specs/009-tracking-event-core-public-lookup/design.md#cus-05f-disclosurerecipient-decision--owner-approved-2026-12-03) | 009/028; legacy012 alias | Genuine retained source/current recipient, effective ACL, runtime/CI/merge evidence remain required; no blanket dashboard KPI or wider privilege approval |
| DEC-21 | CONFIG | Audit retention, manual retry permission and config hot reload | 013 | security review |
| DEC-22 | BLOCKING | Excel format, preview errors, partial import vs atomicity, limits | 014 | sample workbook and contract |
| DEC-23 | BLOCKING | Offline mutation allowlist, conflict resolution UX, queue/media retention | 015 | Android airplane mode/crash tests |
| DEC-24 | BLOCKING | RQ1–RQ4 fixed datasets, load machine, comparable mode and metric export | 016 | experiment design approved before runs |
| DEC-25 | PROPOSED | REST `/api/v1`, JSON envelope, error taxonomy, `Idempotency-Key` name | all | OpenAPI review and ADR |
| DEC-26 | ACCEPTED (D1-03, 2026-10-13) | PostgreSQL 18.6 pinned digest; one DB/nine schemas; global V1/V2 stream; platform history; owner/migrator/runtime; local/test migrations and shared job | 001+ | Explicit user approval; ADR-0002; real PostgreSQL cold-start/upgrade/rerun/permissions PASS; P0 contracts outside demo remain pending |
| DEC-27 | PROPOSED | RabbitMQ event envelope/versioning, outbox retry backoff and DLQ tooling | 001,012 | fault-injection and schema review |
| DEC-28 | PROPOSED | `workflow` owner for multi-module orchestration; single transaction manager | 005,009 | integration test + Modulith verification |
| DEC-29 | ACCEPTED — explicit user approval2026-10-15 | Existing11-operation /api/demo/v1 contract; preserve JSON/status/errors/JWT/RBAC/ownership/idempotency/V1/V2; OpenAPI3.1 + private generated Fetch SDK/web adoption, mobile compile-only. Approved pins: HeyAPI0.99.0, Redocly2.64.0, TS6.0.3, test-only Ajv8.20.0/formats3.0.1; no deprecated standalone Fetch package or consumer compiler upgrade | 001 independent slice | Approval source: “DEC-29 — APPROVED / D1-06 Definition of Ready Closure”; [decision/evidence/DoR](../implementation/d1-06-slice-readiness.md#decision-requiring-owner-confirmation). Source drift PASS; slice READY_FOR_IMPLEMENTATION, D1-06 DONE; D1-07 NOT STARTED/tests NOT RUN. Broader ADR-0003 remains PROPOSED |

## Chốt từng quyết định
1. Mở issue ghi owner, problem, constraints, alternatives, tradeoffs, evidence, chosen/decisionDate.
2. Nếu thay đổi kiến trúc, thêm ADR ở `docs/architecture/decisions/` rồi sửa affected design/spec/tests.
3. Đánh dấu `ACCEPTED` hoặc `DEFERRED` có lý do; không xóa dòng còn mở. Nếu chưa chốt nhưng không ảnh hưởng code ngay, Codex chỉ scaffold phần độc lập.
4. Không dùng số liệu demo hoặc source code đã viết để suy ngược thành quyết định đúng mà không đánh giá.
## D1-08 Task B configuration approval — 2026-10-17

User explicitly accepted B-01..B-09: exact Redis8.4.7-trixie/Rabbit4.3.6
digests, Redis AGPLv3, explicit foundation profile, Boot-managed clients,
least-privilege credentials/vhost, loopback ports, Redis ephemeral/Rabbit
persistent data, authenticated active readiness and bounded timeout targets.
[ADR-0005](../architecture/decisions/ADR-0005-foundation-dependencies.md)
records the bounded decision; [execution evidence](../implementation/d1-08-foundation-evidence.md)
separates measured gates from remaining full-feature work. No other open decision
or business cache/messaging/provider choice is accepted by this approval.


### DEC-15/16 bounded Courier POD supplement, 2026-12-06

Triết approved the non-COD LOCAL/TEST evidence/storage policy in the active
session. One JPEG/PNG image at most 5 MiB, CLEAN ClamAV, explicit assigned Courier
confirmation after genuine release, server timestamp, private filesystem through
existing adapters, photo retention of seven days. The exact bounded decision is recorded
in [Spec015 design](../../specs/015-lastmile-attempt-pod/design.md#pod-non-cod-localtest-evidence-policy-approved-2026-12-06).
IAM/writer/schema and target activation remain independently scoped. Broader
DEC-15/16 and retry/failed-delivery/return policy are not closed by this supplement.
