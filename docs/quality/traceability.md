# Traceability Matrix (living document)

### Goal 4.2B · Operations and Courier, isolated TEST

- OPS-033. Under the existing Pickup assignment and reassignment switches, the scoped Dispatcher can POST `/api/v1/ops/sites/{siteId}/pickup-requests/{requestId}/assignments/revoke` and recover via `/revoke/lookup`. V127 retains the original assignment, customer reservation and custody. See `PickupAssignmentHttpTests`, `IdentityGrantApplicationTests.pickupAssignmentRevocationIsolated` and `pickup-dispatch.spec.ts`.
- AND-038. The existing Courier parcel failure and receipt commands accept an optional note and requested time. A proposed time does not schedule delivery. V126 requires a complete uncollected COD group. Handback verification covers both eligible groups and legacy non-COD receipts. Returning custody to a station does not complete a return. See `CourierFailureReportingTests`, `JdbcCourierHandbacksTests` and `ShipmentJourneyTests`.
- AND-049 and D04. The TEST correction switch requires case-specific assignments, original parties and current HOLD for a new correction. Resolution is independent of the two physical confirmations. See `UnifiedCorrectionDutiesTests`, `CorrectionBrowserAdmissionTests` and `ReconciliationJournalTests`. A simulated period transition proves journal logic only. Verify the same case through the following real period, settlement, simulated payout and statement before runtime acceptance.
- The disposable PostgreSQL upgrade and booking checks are `unifiedCodPreservesTestBaseline` and `roadServiceBookingIsolated`. They do not establish cross-portal runtime acceptance. Integrated status pending.

### Goal 4 · Continuous operations on isolated TEST (2027-01-01)

- Owner-approved exception for the isolated road demo. Apply `continuous-operations-test` V122 after V121 and opt in with `shipping.pilot.continuous-operations-enabled=true` only on the TEST/SANDBOX service-booking stack. Standard deployments omit both. No new grants or historical edits.
- Intake accepts out-of-hours scans. Receipt recovery and the 16:00 service cutoff retain the original SLA. Publish twelve prospective two-hour windows per full local day through Admin, ending at next midnight. Align Courier slots across the three services, with ten bookings per shared physical window. An already published interval may be booked until its exclusive end. V113 recovery proposals stay future-only.
- Evidence in `StationIntakeCalendarTests`, `RoadBookingTests`, `PickupQuoteSnapshotTests`, `PickupSlotSelectionTests`, `PickupDispatchContextTests` and `IdentityGrantApplicationTests.roadServiceBookingIsolated` (V121 refusal, V122 upgrade, duplicate publication race and 36 service slots). Deployment, genuine booking, receiving and custody require separate runtime evidence.

### Goal 2.5 · Operational completeness and business integration

| Workflow | Verification and limits |
|---|---|
| Operations register, KPI and exceptions | `ShipmentJourneyTests` checks mixed parcels, receipt-backed returns and current authority. `OperationsDashboardTests` covers multiple source pages. `operations-workspace.spec.ts` checks site filters, counts, unavailable and denied data, and links to the filtered register. |
| Station readiness | `site-readiness.spec.ts` and `carrier-sites.spec.ts` check configuration visibility. For `roadServiceBookingIsolated` outside physical mode, build the customer portal with `VITE_PICKUP_CALENDAR=1` and enable `test.pickup.calendar.https` and `test.pickup.calendar.web`. The `network.spec.ts` browser case checks two destinations across three services, capacity revisions 4 → 5, reload and read-only access. Staff authority remains unverified in the Network session. |
| First shipment | For the physical PostgreSQL path, require `ARGOPOST_ROAD_FLOW_TEST=true`, `ARGOPOST_REQUIRE_RECEIVED=true`, the receiving window, and results `ROAD_FLOW_RECEIVED=4` and `ROAD_FLOW_POD=8 TRACKING=4 NOTICE=4`. A booking-only run cannot prove delivery. |
| Customer and Merchant after-sales | `CustomerLinehaulTrackingHttpTests` and `private-shipment-tracking.spec.ts` cover scoped history. [V121](../../app/backend/src/test/resources/road-services-test/V121__scoped_shipment_movements.sql) is confined to disposable road TEST. `NetworkRegistryPostgresCases` checks function access without direct receipt-table reads. |
| Merchant COD and statement | `MerchantStatementHttpTests` and `merchant-statement.spec.ts` cover authorized lookup. End-to-end verification requires the same three shipments, six PODs, collection receipts, remittance, reconciliation including HOLD, simulated payout and Merchant reads. Separate cohorts cannot be combined. |
| Merchant Excel and Public services | `business-grid-ui.spec.ts` checks row handling and draft continuation. `public-estimate.spec.ts` covers the public catalog and estimates. Browser fixtures establish UI behavior only. |

### Goal 1.5 · PRC-02, DSP-02, OPS and Admin

- [Publication contract](../../contracts/openapi/pricing-tariff-publication.yaml). V120 is confined to the disposable road TEST fixture after V119. Exact service and all affected routes are checked on every draft/publication. V55 writer CREATE is transaction-local and revoked before commit. `tariffGenuinePublisherDraftPreviewPublishReplayAndImmutableReader` checks ACLs, 500/501 g, three services, cutover, replay and original editions. Public/Personal follow effective editions, Pickup retains the approved fee, Merchant requires its own contract or supplement, Walk-in remains STANDARD. No additional service coverage is implied by a price band.
- Pickup candidate GET accepts `Prefer: pickup-recommendation`. Optional `recommendedCourierId` selects the greatest remaining capacity from a complete eligible page. Delivery ranks by assigned parcels on complete pages at the selected site. Neither suggestion performs assignment. The existing write commands remain authoritative. See `PickupRecommendationTests`, `PickupPoolHttpTests`, `pickup-dispatch.spec.ts` and `delivery-assignments.spec.ts`.
- `operations-workspace.spec.ts`, `linehaul-incident-handling.spec.ts` and `admin-dashboard.spec.ts` cover permission-scoped totals, missing data, site links and separate sign-in contexts with browser fixtures. R20 has no delegated Workforce write path. No SSO or demo activation.

### PRC-02 · SERVICE-BOOKING-TEST-1 / SERVICE-DB-1

[Spec005](../../specs/005-pricing-contracts-quotation/spec.md) · [Quote](../../contracts/openapi/personal-pilot-booking.yaml) · [Intake](../../contracts/m0-foundation/station-intake-history.md).
Isolated PostgreSQL TEST only. `IdentityGrantApplicationTests#roadServiceBookingIsolated`
checks V106 → V107 → V108 (SERVICE-LOCAL-DB-2), target rejection, effective ACL, published forward and reverse
coverage, contract supplements, Personal and Business quotes, conflicting keys,
Booking replay, original obligations and PDF labels. `PublicComparisonTests`
covers per-parcel bands and `RoadBookingTests` covers measurement validation
and cutoff. Nine local bookings cover three tariffs for Personal and two
Business contracts. With `ARGOPOST_ROAD_FLOW_TEST=true` and
`ARGOPOST_REQUIRE_RECEIVED=true` during opening hours, the same test requires
four interprovincial bookings to pass intake, sorting, seal, handover, transport,
receiving, assignment, release and per-parcel completion with receipt replay.
Customer tracking must contain both deliveries, notice processing must remain
idempotent and freight must match the original unpaid obligation after delivery.
The STANDARD component fixture supplies scans and synthetic POD inputs.
Browser fixtures cover UI contracts only. Device capture, integrated HTTPS and
persistent Compose verification remain separate.

<a id="academic-v1"></a>
## Đối chiếu học thuật và sản phẩm v1.0 · 17/12/2026

Ngày 28/12/2026, Nam điều chỉnh cách đánh giá nội bộ cho
[Functional Release Candidate](acceptance.md). Bảng dưới giữ nguyên phạm vi
gốc để đối chiếu với đề cương và truy vết kết quả trước đây.

[Requirements Catalog](../domain/requirements-catalog.md) và [AC-01 đến AC-08](acceptance.md)
giữ các yêu cầu đồ án. [Task Directory](../tasks/README.md#release-v1) quy định
năng lực bắt buộc của sản phẩm và phần nâng cao hoãn. Bảng này mô tả chứng cứ cần
đối chiếu, không ghi trạng thái thực hiện hoặc xác nhận nghiệm thu.

| Yêu cầu bắt buộc | Hành trình và chứng cứ |
|---|---|
| FR-M04 | M5.4-03, J-AB-05. Import Excel, preview, lỗi từng dòng, chống trùng. Tái dùng CSV đã có cho phần tương thích, chứng minh Excel riêng. |
| FR-M07, FR-M09 | J-AB-04/05, M6-06. Số dư, lịch sử, nạp VNPay Sandbox, Quote còn hạn, thu cước và giữ đủ tồn WMS khi áp dụng. Thử thiếu tiền, thiếu hàng, lệnh trùng, kết quả chưa rõ. UNPAID của pilot không chứng minh đã thanh toán. |
| FR-W01, FR-W02, FR-W03 | M5.1-01, J-AB-05/10. Chủ hàng, SKU, kho/vị trí, nhận, QC, putaway, biến động, giữ/giải phóng và pick/pack/xuất đúng đơn. |
| FR-W04, FR-W05, FR-W06, FR-W07, FR-W08 | M5.2-03, M6-06. Scan Hub, Manifest, bàn giao, cảnh báo lưu Hub, chứng từ chuyển vị trí, kiểm kê/chênh lệch, quyền điều chỉnh riêng và nhập hoàn hoặc cách ly chống trùng. |
| FR-D03, FR-D04, FR-D05, FR-S03 | J-AB-10, M6-06. Tạo, chỉnh, xác nhận và lưu phiên bản tuyến, GPS trong phiên, độ mới và xử lý ngoại lệ. |
| FR-F04, FR-AD03 | M5.3-04/05/06 và M6-03. Chi mô phỏng, hoàn cước, điều chỉnh, truy vết audit và tác vụ lỗi. Thử xử lý thủ công hoặc retry có quyền, lý do, lịch sử và chống trùng. |
| AC-01, AC-02, AC-03 | M6-06. Đối chiếu P0, tạo/import → địa chỉ → tính và thu cước → kho → điều phối và trung chuyển → tuyến/GPS → POD → thông báo → thu, nộp và đối soát COD. Kiểm riêng bất biến số dư, sổ, tồn, trạng thái, Assignment, Quote và kỳ đóng. |
| AC-04, AC-05, AC-06, AC-07 | M6-05/06. Kiểm chức năng, bảo mật, đồng thời, tích hợp, [tải và phục hồi](non-functional-requirements.md), môi trường Chương 6, Compose tái lập, upgrade, restart, restore, đặc tả, mô hình, truy vết và kết quả trên SHA thực. |
| AC-08 | [Spec030](../../specs/030-capstone-e2e-hardening-release/spec.md#release-v1). RQ1 so sánh DB với khóa Redis bổ trợ khi cạnh tranh. RQ2 so pricing không cache, lạnh, nóng, đổi giá và mất cache. RQ3 đo retry, trùng, đảo thứ tự và restart với outbox/inbox so baseline. RQ4 so tuyến baseline và solver cùng ma trận, ràng buộc, quãng đường, thời gian và tính hợp lệ. Báo cả kết quả không đạt. |

**Thiếu chứng cứ** nghĩa là chưa có kết quả tương thích cho yêu cầu, kể cả khi đã có code.
**Chưa rõ yêu cầu bên ngoài** áp dụng khi chưa xác định được ràng buộc của hồ sơ gốc
(xem [inventory](../reconciliation/v3/inventory.md)). Báo Nam nếu ảnh hưởng luồng dương
Partner, bồi thường hoặc Enterprise. Khi bắt buộc, giữ phần cần thiết. Không suy ra
miễn trừ từ thiếu DOCX, fixture, role matrix hay kết quả của luồng khác.

## CUR-01 — installed Native auth-only subset, 2026-12-09

Source d07/APK6c222e53, execution7ae533e6: real existing Customer denied, Driver
login/current Profile, exact six original grants unchanged/one Native session;
cold restart returns same Profile/session with refresh rows1→2. Overall FAILED:
the operator wrongly treated revokedAt=null as unused, while canonical
JdbcIdentitySessionStore also checks consumed_at. No Identity behavior change or
counterfactual fullR01 PASS. CLOSED original expiry retained; exact five stages,
actual PG/Ryuk/volume/run-label absence, private-input retirement and canonical
credential audit14files PASS (a067ca0d). Explicit logout/N03/revokeN01 remain
unrun; local postclosure credential retirement is not server ACK. [Evidence,
readiness and remaining criteria](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7543288772).

## CUR-01 — current Profile recheck, 2026-12-09

CUR-01 U01/UI01/N01 and M0 Native acceptance: explicit Profile refresh calls the
existing authenticated `reloadContext()` (`/courier-auth/me` + Sites). Current
subject updates atomically; unavailable errors allow retry; revoked401/403 use
the existing session manager to clear protected context and secure credentials.
Four new App component cases PASS, existing seven auth cases retained. No new
endpoint, business task, schema, permission or grant. Installed Native and PG
acceptance remain separate; [current gap/evidence](../tasks/01-triet/CUR-01.md#7-repository-binding-điền-lúc-bắt-đầu-task-không-thêm-gate).

## OPS-09.a — current Orders restriction predicate, 2026-12-04

REQ-V3-BC-048/071/072 and OPS-09.a: `DestinationRestrictionChecks` consumes
`DeliveryRestrictionReads` under accepted M3-OPS09A-LOCAL-20261204 V1. Exact binding,
policy and compatible complete dispositions; unavailable remains unavailable;
authority/holder/resource rechecks surround the owning live callback. This is one
predicate, never assignment/release eligibility by itself. No SQL/provider/HTTP/
provisioning/activation in this increment. Physical facts, actual owning restriction
provider and Triết current assignment/terminal facts still precede genuine
eligibility. [Contract, verification scope and remaining DoD](../../contracts/destination-delivery-eligibility/README.md).

## Admin parent menu 6 Personnel and Security — 2026-11-25

Owner requested ADM-12/15/23 on `feature/admin-personnel-security`.
The next two paragraphs record the initial frontend checkpoint; current approved
onboarding implementation/evidence follows them.
Existing-contract ADM-12 frontend implements SYSTEM IAM directory/detail,
server cursor pagination, masked email, role/scope catalogs and reasoned
disable/reactivate with ETag/idempotency/explicit unknown-outcome retry.
Trace: Feature002/REQ-002-01..05 and canonical027 governance; no full-spec claim.
Uses accepted Identity administration HTTP routes and existing SYSTEM session;
no new Backend/permission/schema/grant, cross-purpose login or Carrier authority.
Dashboard READ denies IAM access; self and last-admin Backend guards retained.

Typecheck/lint/default+Customer builds PASS;58 affected unit tests and38 Edge UI
fixture tests PASS. Desktop/mobile visually inspected. Initial selector and
historical keyboard-tab expectation failures retained and corrected without
changing production guards. Backend/PG/full HTTPS/live UAT/CI NOT RUN.
Ordinary IAM provisioning has an accepted contract/initial same-realm grant pair,
but remains runtime-security blocked by ADR-0011/0012. Broad Staff directory/
assignment, incidents/privilege reviews and privacy/retention/legal-hold remain
contract-blocked, not implemented features.
See [scope, exact commands, results and dependencies](../implementation/admin-personnel-security-v1.md).

Owner approved D1–D3 on2026-11-25 (“tôi duyệt hãy làm cho tôi”).
[ADR-0019](../architecture/decisions/ADR-0019-local-test-iam-invitations.md) admits
default-off ordinary IAM provision/resend/accept in the existing physically bound
Local/Test environment, exact same-realm management pair only. Protected ordinary
outbox delivery, bounded independent maintenance and in-transaction issuance health
checks reuse existing crypto/receipts/SQL; no new migration, ACL or business role.
UI provides explicit grant confirmation, pending-account resend and a separate
fragment-scrubbing activation route; unknown outcomes retain the exact command.

Final combined Backend run137 PASS/0 failure/error/skip (including23 architecture
checks and1 owned PG18/SMTP loopback case),
frontend unit38 PASS, Personnel UI11 PASS + activation UI2 PASS, focused CI report
controls8 PASS and unchanged contract530/45 mutation controls PASS are recorded in
the [implementation evidence](../implementation/admin-personnel-security-v1.md).
Contract-only PASS does not model the new adapter's infrastructure503; that exact
contract amendment, real HTTPS deployment/full concurrency/fault/CI and full-spec
acceptance remain open. No real account/mailbox/grant or production rollout.
Broad Staff/site scope, ADM-15 and ADM-23 remain unavailable contract dependencies.

Follow-up2026-11-26, [ADR-0020](../architecture/decisions/ADR-0020-iam-invitation-unavailable-contract.md):
the invitation503 contract gap and genuine HTTPS lifecycle are now closed for
bounded Local/Test IAM. Exactly three operation-specific SERVICE_UNAVAILABLE503
responses/components added;550 checks/52 mutation controls and exact additive
semantic comparison PASS. Existing request/success/authority/migration semantics
retained; resend unauthorized-target masking and Bearer-Origin errors align with
the accepted contract. New owned HTTPS browser scenario passes through actual
Spring configuration/guard, PG18, protected ordinary SMTP, resend/revoked-proof
denial, activation/no-auto-session, login, disable/session revocation, reactivation
and fresh login. TLS pin/hostname preflight enforced; no API interception or
blanket TLS bypass. Backend86/86, report controls8/8, Customer build/typecheck and
lint PASS. Current credential/privacy audit PASS. Full fault/concurrency/CI/live
and broad menu6 acceptance remain unclaimed. See the current implementation evidence.

## Organization Support Hub / V1 authority manifest — 2026-11-17

Owner approved V1 BUSINESS scope with conditions; exact API/DTO/schema/permission
confirmation remains pending by explicit Owner instruction, not implicitly
accepted. Canonical020/BC-016/030 links; Claim021 remains excluded.
[Authority split/evidence](../implementation/organization-support-technical-review.md)
and [exact manifest](../implementation/organization-support-technical-manifest.json).
OSC-01/02/03a DONE: preserved19 preceding WIP sources; root Business support hub,
same-Organization Shipment context and safe return, factual guide search and
separate Ticket/change/Claim availability use existing accepted APIs only.
12 unit /15 support+Business UI PASS, plus9 Shipping Tools regressions in a
separate run; typecheck/lint/default+Customer build PASS. Real HTTPS/PG18/test-SMTP
Browser parent1 PASS with18 cases PASS, including Shipment→support→tracking→return.
Credential privacy, recorded-resource absence and backup integrity PASS.
OSC-03b and all new Ticket runtime/permissions/schema gates remain pending; no
Backend production change, V33 creation/execution, localhost migration/grant,
production activation, Claim/Finance/Carrier write or merge performed.

## Business Tracking / Quotation and Labels / Utilities — 2026-11-16

Owner-directed BTU-01–06 LOCAL DONE within accepted BSC-06/OSM-03/WFP contracts.
BC-013/BC-026 and canonical L005/L008/L009 are target links, not new full-spec
acceptance. [Scope, commands and evidence](../implementation/business-shipping-tools-review.md).
New root Business menus use only Organization/current Membership/facility-scoped
APIs: bounded exact Shipment/Parcel/reference lookup and authorized no-PII export;
saved-Draft batch Quotes with receipts/current-contract checks and explicit
existing-Quote Booking review; filtered authorized original PDF/ZIP and private
preview; existing real preparation/handover navigation; measured-weight, service
and approved coverage tools. No Personal price fallback, new wire/schema/right,
SQL migration, live grant, Carrier acceptance, COD or Payment mutation.

Final frontend169 units and9 new UI cases PASS, typecheck/lint/default+Customer
build PASS. Focused Backend/Architecture39 PASS including18 real HTTPS/PG18/
test-SMTP Browser cases. The new tools now participate in the actual two-Parcel
Merchant Quote→Booking→lookup→private-PDF journey. Separate existing shell9 and
facility-work3 UI regressions PASS. Credential privacy and independent recorded
focused-resource absence checks PASS; no full H2/PG suite or hosted CI claimed.
Official local HTTP readiness and strict-CA200 for new routes/module confirmed;
existing PostgreSQL healthy, V1–V32 and application data unchanged. Commercial
ETA/Pickup/COD, Carrier receipt/POD, other printers/templates and print-history
remain unavailable pending their actual sources/authority.

## Merchant Operations Reports & Finance V1 — Owner-directed, 2026-11-15

Subsequent explicit Owner activation approval: verified build is now running on
localhost; the exact NamShop Demo Owner received only the two new report/Finance
read grants through audited operator request
`e523cf7f-42c2-4ea6-acc3-46598f2863d4`. HTTPS readiness and unchanged source-data/
other-authority/migration fingerprints PASS; V28 was already applied and no
migration ran. Live authenticated UI/API verification awaits the Owner because
Computer Use stopped on Windows browser URL-confidence policy. The historical
implementation-only deployment limitations below are superseded only for this
explicitly approved target; see the updated checkpoint for the exact scope.

Owner accepted [MRF-01–07 and the exact read/export contract](../implementation/merchant-reports-finance-contract.proposed.md).
Business **Quản lý → Báo cáo vận hành Merchant / Cước, COD & Đối soát** reuses
spec002 current Identity, spec003 Organization/Membership, spec006 immutable
Shipment/Parcel snapshots and existing Pricing/Finance APIs. This is bounded
Local/Test reporting, not full Merchant Finance or Carrier acceptance.

MRF-03 maps to scoped Business menu/screens, exact chart filters, bounded unbound
contributions and safe same-Organization report/detail return. MRF-04 maps to
Orders `BusinessReportSources` and notifications `BusinessReportingService`:
whole-cohort Booking/Parcel/weight/calendar/dimension sums plus separately labelled
current preparation states and CREATE/BOOK events. MRF-05 maps to independent
`shipment.finance.read`, immutable Quote/contract/UNPAID binding validation and
exact integer VND/grams; missing Finance scope is null, including empty cohorts.
MRF-06 maps to literal CSV/XLSX, explicit scoped export permission and append-only
V28 access history; no contacts or raw search are retained. Reopening history
recomputes current data and rechecks current grants, not an archived invoice.

MRF-01–07 LOCAL IMPLEMENTATION DONE: PG18 1,132 PASS/5 policy skips, H2 685 PASS/17
policy skips, Architecture23, migration61, actual HTTPS/PG18/test-SMTP Browser16
and parent1, Frontend unit145/affected UI37, lint/typecheck/builds, report-policy132,
source validator and privacy/cleanup PASS. Final frontend-only 366-day mobile
chart containment was reproduced, corrected and passed reporting9 UI/build/lint;
Backend source remains the revision verified by the full PG gate.
Details and environment limitations: [implementation checkpoint](../implementation/merchant-reports-finance-checkpoint.md).
V1–V27 remain unchanged, V28 test databases only, no automatic/real account grants
or localhost migration. The original PostgreSQL container was restored HEALTHY
with its identity/data intact after the owned disposable test. No new hosted
PR/CI, commit/push/merge, scheduled email, COD/collection/payout, commercial
invoice, payment write or Carrier source is claimed.

## Organization Shipment Management V1 — Owner-directed, 2026-11-15

Owner accepted [OSM-01–07 and the exact management contract](../implementation/organization-shipment-management-contract.proposed.md).
This bounded Local/Test extension reuses spec002 current Identity admission,
spec003 Organization/Membership, spec006 immutable Shipment/Parcel facts, the
accepted BSC-06 shared Booking/UNPAID contracts and Orders-owned private labels.
It does not declare any complete canonical spec or Carrier/Finance lifecycle accepted.

Menu **Business → Quản lý → Quản lý vận đơn** maps to a scoped captured Orders
cohort, independently checked Finance obligations, existing Draft workflow, eight
distinct detail tabs, authorized CSV/XLSX/PDF output and separate internal
assignment history. OSM-04 maps to `OrganizationShipmentManagementHttp` and
`JdbcBusinessShipmentManagement`; OSM-05 to explicit export/PII permissions and
append-only access audit; OSM-06 to current Identity/Merchant scope, ETag `aN`,
HMAC receipts and V27 deferred event/receipt invariants. Facility-only menu
visibility is checked through the accepted management read, not widened grants.

Observed evidence and remaining gate/deployment status are maintained in the
[implementation checkpoint](../implementation/organization-shipment-management-checkpoint.md).
OSM-01–07 LOCAL DONE: PG18 1,115 PASS/5 policy skips, H2 674 PASS/17 policy skips,
Architecture23, actual HTTPS/PG18/test-SMTP Browser16 plus parent1, frontend
unit136/UI28, lint/typecheck/builds, report-policy130, source validator and
Testcontainers privacy/cleanup PASS. No failures were bypassed. These are local
observations, not hosted CI or a declaration of full Merchant acceptance.
V1–V26 and localhost data are preserved; V27 is exercised on disposable databases.
Future lifecycle categories explain their missing source rather than manufacturing
transit/delivery/return/cancellation/Claim facts. No PAID, COD, Pickup, Carrier
acceptance, Production enablement, runtime grant or actual customer PII is added.

## ArgoPost Milestone B — bounded Station intake, 2026-11-02

BC140/182 (Orders-owned labels), spec009 tracking and spec011 Station/custody map
to [bounded tasks and capability matrix](../implementation/milestone-b-station-acceptance.md),
[exact OpenAPI](../../contracts/openapi/personal-station-intake.yaml),
[ADR0014](../architecture/decisions/ADR-0014-local-station-intake.md) and the explicitly
accepted [BR13-LOCAL-INTAKE-01](../decisions/br13-local-intake-01.md).
Baseline is PR38 merge0704a6bfb42455a89bcffb16eb731108d0b3e121, not an assumed open PR.
V21 adds approved simulation Station records without Staff seeds, scoped immutable
scan/acceptance/custody/audit/receipts and Orders Shipment/Parcel events. V1–V20 and
immutable booking/UNPAID snapshots remain unchanged. Workflow joins existing current
Identity admission with public Orders/Dispatch/Finance APIs in one transaction.

Observed local checks: actual rendered/decoded private PDF labels; ten Station PG
security/concurrency/fault cases and three upgrade/provisioning cases; focused
13-case real HTTPS/PostgreSQL18/test-SMTP browser; frontend55 unit and37 isolated UI
cases, typecheck/lint/build; report-policy/privacy130 cases. Full H2656 PASS/17 policy
skips. The first full PG run had three stale V20 migration-list assertions (1052
PASS,3 FAIL,5 skips); they were corrected to include V21, without weakening checksum
or data-preservation assertions. The final regression/local preservation and hosted
exact-source gates are recorded in the milestone tracker and publication metadata.
No prior revision or mock success substitutes for those gates. Physical scanner/
printer, Production/Merchant, In Transit/Delivered, collection/PAID and full Personal
acceptance are not claimed. Original local database receives no automatic Staff grant.

## ArgoPost approved Personal pilot quote/booking — 2026-11-02

Final Owner coverage/BR13 approval supersedes the earlier draft-only checkpoint.
See [current tasks/evidence](../implementation/shipping-personal-v1.md),
[pilot contract](../implementation/personal-pilot-booking-contract.md) and
[bounded BR13 amendment](../decisions/br13-local-pilot-01.md).

| Scope | Observed scoped disposition |
| --- | --- |
| BC138 / BR10–12 quote subset | DONE / VERIFIED_LOCAL: actual DB versioned ROAD_STANDARD quote, exact per-parcel integer price/limits/TTL15m, approved4 synthetic directed routes only; receipt/replay, invalid/foreign/stale/expired denial |
| BC139/140/160/181 booking/management subset | DONE / VERIFIED_LOCAL: actual immutable own Shipment/Parcel/address/quote snapshots, filter-before-paging/search/detail and source-driven pending-handover presentation |
| BR13-LOCAL-PILOT-01 / BR01/02/19 | Atomic booking consumes one quote, converts one owned draft, appends audit/receipt and immutable UNPAID obligation. No PAID, collection, COD or Carrier event; PG race/fault/revoke/foreign tests preserve isolation |
| Data / ownership | V20 forward only; approved immutable master rows, quote price constraints, Parcel count/measurement checks and narrow runtime privileges. V1–V19 unchanged; no client authority/price or inferred real coverage |
| Local focused / frontend | Backend41 PASS including actual HTTPS/PG18/test-SMTP browser12/12; H2654 PASS/17 skips. Frontend51 unit/33 UI and affected2 UI after alignment PASS; typecheck/lint/builds; report-policy130/130; OpenAPI/source validators PASS |
| Full local regression / data | PG1040 PASS/5 policy skips; actual browser12/12 PASS, report guard/privacy/owned cleanup PASS. Official local V20 migrate/HTTPS readiness PASS; Identity/profile/PW03/PW04 aggregate fingerprints and V1–V19 checksums unchanged; trusted HTTPS guest8 routes/7 APIs denied |
| Integration evidence / limits | Exact published source/integration hosted CI follows in PR38 metadata. No merge or Full Personal/Spec/operational acceptance inferred; Carrier/Finance Collection/Support remain BLOCKED |

## ArgoPost shared shipping preparation — Owner directive, 2026-11-01

Baseline develop fecd646 (PR37 manually merged). [Tracker and evidence](../implementation/shipping-personal-v1.md), [draft contract](../implementation/personal-shipping-drafts-contract.md), [activation decision packet](../decisions/shipping-policy-v1-owner-packet.md).

| Scope | Observed disposition |
| --- | --- |
| REQ-AB-SHIPPING-FACTS / BC139/140/160/181 preparation subset | DONE / VERIFIED_LOCAL: shared Orders draft create/resume/list/detail/edit/archive; PW03 snapshots and1..5 parcel facts; no booking, carrier, money or credential authority |
| BR01/02/12/19, ownership/PII | V19 only, current/history FK and immutable scope/state/version; owner-scoped HMAC receipts/audit atomic, rollback/race/revoke/foreign negatives; no client owner, event or price fields |
| Regression | H2652 PASS/17 policy skips; PG1026 PASS/5 skips; Architecture23 included. Privacy/report guard/cleanup PASS; original DB volume preserved |
| Browser/frontend | Actual HTTPS/PG18/test-SMTP11/11 PASS/CLEANUP; real unknown POST receipt recovery plus PW03 reuse. Frontend47 units/31 UI/typecheck/lint/builds/OpenAPI/source validator PASS |
| Local data | Official V19 migration/HTTPS readiness PASS; existing Identity/profile/application/PW03 current/history fingerprints and prior Flyway checksums unchanged; no test Customer data inserted into dev |
| Pricing candidate | Exact integer dimensional/per-parcel base-fee golden tests only. No activated service, quote, tax/fee treatment or real region inference |
| Acceptance boundary | Personal PARTIAL, not Full Feature Ready. Coverage/Quote/Booking/Carrier/Payment/Labels/Support require the packet's explicit approved data/policy/authority; BR13 unchanged. Source checkpoint pre-publication; exact hosted SHA/CI follows in PR metadata |

## ArgoPost Personal Address Book — BC136, 2026-11-01

Owner approved exact [contract](../implementation/personal-address-book-contract.md)
with conditions; [PW-03 evidence/tasks](../implementation/argopost-personal-workspace.md#personal-address-book--completed-vertical-slice-2026-11-01).

| Scope | Observed result |
| --- | --- |
| PW-03 / BC136 manual contact subset | DONE / IMPLEMENTED: actual self-owned CRUD/archive, sender/recipient/default, filter-before-paging, raw UNVERIFIED contacts only; no provider/Identity credential/Business or shipping grant |
| Backend/PG | V18 new tables, current-history FK, immutable owner/version/archive, partial unique default, audit/receipt and narrow DML. HTTP negatives, Customer A/B, races, replay/conflict, audit/receipt rollback and revoke tested on real PG18 |
| Regression checkpoint | Local clean H2646 PASS/17 skips; Architecture23 included. CI-style local PG1011 PASS/5 skips,0 failures/errors; full sanitized report guard/privacy/owned cleanup PASS. New browser case makes10/10 actual HTTPS/PG/test-SMTP cases PASS/CLEANUP |
| Final refinement | Domestic0 phone search normalization preserves parenthesized self-scope. Final affected architecture/HMAC/domain/address/migration/browser46 Maven tests PASS, including domestic-phone Customer A/B denial; browser10/10 PASS. Full1011-case receipt precedes this final scoped search adjustment |
| Frontend/contracts | Unit44, UI30 PASS; final screenshot refinement address3 PASS; desktop/mobile viewed. Typecheck/lint/default+customer builds, OpenAPI validator and implementation source validator PASS; unknown POST never blindly retried |
| Report-policy |130/130 PASS. Added finite required tests and adjusted exact migration/table/source inventories; previous negative controls remain. Initial stale-count/runner failures retained accurately in execution record |
| Local data | Official V18 migration and LOCAL_FULL_STACK_HTTP_READY. Existing account/identifier/profile/application aggregate fingerprints and prior migration checksums unchanged; exact original container restored healthy after owned CI fixture cleanup, no volume reset |
| Limits | No real Gmail/S3 retest, new PR/hosted CI/merge or Full Spec004/Personal acceptance claim. Source uncommitted on feature/argopost-personal-workspace. Shipping/coverage/pricing/geocoding/Business dependencies remain outside the approved address scope |

## ArgoPost Personal shell/account — historical checkpoint before PW-03, 2026-11-01

Owner-directed implementation, baseline developcefd318; subsequent Owner response
leaves shipment creation closed until service/coverage/tariff/funding inputs exist.
See [bounded inventory/tasks/evidence](../implementation/argopost-personal-workspace.md).

| Scope | Observed evidence / disposition |
| --- | --- |
| PW-01 SHELL | DONE: responsive header/sidebar, Personal-only workspace disclosure, user/logout and protected deep links. No Business authority inferred from approved applications/URL, no notification source invented |
| PW-02 ACCOUNT | DONE for existing profile/account integration: dashboard reads current self-profile, loading/error/retry, actual profile editor/receipt recovery and Merchant draft routes retained; authenticated security entry uses confirmed logout before existing recovery |
| Dashboard / switcher limits | PARTIAL for full dashboard; no shipment statistics source. Business switch BLOCKED by missing current org/member provider. Deferred modules expose descriptions, not functional shipping/financial controls or fake empty-success/counts |
| Frontend | Typecheck/lint/default+customer build,41/41 units and final full27/27 isolated UI cases PASS. Desktop/mobile reviewed, widths360–1440, keyboard dismissal, cross-tab revocation, approved-application non-authority, absent sources and confirmed/unknown logout covered |
| Backend / policy | Fresh clean verify PASS:658 discovered/641 passed/17 policy skips, zero failure/error, includes Architecture23/23. H2 sanitized report guard PASS; report/privacy controls130/130 PASS |
| Focused actual PG18/browser | Existing integration method customerEntryBrowserUsesActualHttpsPostgresAndSmtp PASS; final build executes9/9 real HTTPS/PG18/test-SMTP browser cases. Adds actual dashboard/profile read, Personal-only switcher and post-save refresh checks. PASS/CLEANUP/NONE, LOCAL_UNPUBLISHED; not full993-case PG regression, hosted CI or live Gmail |
| Local / data safety | Launcher restarted owned processes only after Windows JAR lock prevented repackaging. LOCAL_FULL_STACK_HTTP_READY; existing local DB preserved at V17, no production migration delta or test account inserted. Actual local HTTPS guest5/5 denied, validated TLS; test-owned PG resources cleaned |
| Accurate failures | First offline .demo cache lacked mail; existing default cache resolved. Initial H2 tests passed but live JAR lock failed package; mixed stale reports failed report guard. Fresh clean verify fixed both, without weakening gates. Raw diagnostics retained privately/ignored |
| Dependencies at this checkpoint | Address Book was awaiting Owner approval; it is now approved and implemented in PW-03 above. Booking remains closed; tracking/pickup/labels/support/Finance sources are not implemented |

Source remains uncommitted on feature/argopost-personal-workspace. No PR or new
hosted CI/merge claim; prior PR36 evidence belongs to its exact revision.

## ArgoPost commit checkpoint — 2026-11-01

Owner requested commit/push of the completed public/auth presentation work on
`feature/argopost-public-auth-ui`. Final local checks: `npm.cmd run lint`,
`npm.cmd run build` (includes TypeScript), `npm.cmd test`41/41 and
`npm.cmd run test:customer-ui`20/20 (includes customer build) PASS. Implementation
source validator and `git diff --check` PASS. Removed a duplicate theme-color
meta tag and restored punctuation in the welcome message before those checks.
No backend, API, authentication lifecycle or migration changes. This checkpoint
does not rerun real Gmail delivery or full-stack registration/recovery; hosted
integration CI remains separate from these local checks. Prior uncommitted
status statements below describe their historical checkpoints.

## ArgoPost banner copy removal — Owner presentation request

ARGOPOST-BANNER-COPY-REMOVAL DONE: removed banner kicker, promotional heading,
description and two CTAs; retained/centered original illustration and an accessible
screen-reader-only ArgoPost page heading. Removed exact utility label SẮP RA MẮT,
retaining truthful development descriptions/statuses. Existing focused public UI
cases3/3 and customer build PASS; responsive screenshots viewed. Runtime browser
expectation now checks the semantic page heading and visible illustration; that
full-stack suite was updated but not executed for this bounded UI increment.
No backend/API/data change; earlier authentication/CI results remain historical.

## ArgoPost reasons hover — Owner visual adjustment

ARGOPOST-WHY-HOVER DONE: all four reasons cards now highlight orange, lift/scale
slightly and retain readable navy text/icons, then return to white after pointer
leave. Existing focused UI cases2/2 and customer build PASS. Actual localhost
HTTPS browser checks4/4 orange/scale/reset states, mobile no-overflow and
reduced-motion PASS; screenshot `.demo/argopost-ui/why-hover-final.png` viewed.
Only CSS changed for this increment; no new business logic or persistent tests
added. Earlier full regression evidence remains separate and was not rerun.

## ArgoPost hero/service interaction V4 — latest Owner direction

| Scope | Current implementation / observed evidence | Status |
|---|---|---|
| ARGOPOST-HERO-SERVICE-INTERACTION-V4 | Restored original parcel/vehicle SVG on compact navy hero with white/orange heading. Three portrait service cards retain gray unavailable air/sea and navy road defaults. All cards become bright orange and scale slightly on hover; road CTA also supports focus state | DONE for visual scope |
| Interaction / availability | Browser checks each card's default color, orange hover, scale greater than1.01 and reset after pointer leaves. Air/sea continue showing not-developed status with no link/button. Existing road information page still describes development status | PASS; hover is presentation, not service enablement |
| UI regression | `typecheck`, `lint`, default/customer builds,41/41 frontend units and20/20 isolated UI cases PASS. First UI run19 PASS/1 FAIL: stale truck-image locator; corrected expected restored hero illustration and full20-case rerun PASS | No remaining failure or weakened security test |
| Visual/local | Desktop1280/mobile360 and hover screenshots viewed; responsive navigation/reduced-motion checks retained. Actual local HTTPS guest8/8 PASS at1280/390, images load, trusted TLS validation enabled, no uncaught page error, protected profile denies guest | No email/account mutation or fresh full authentication acceptance claim |

Latest four-point reasons section, removal of homepage FAQ and final account/help
rows remain unchanged. This interaction checkpoint supersedes V3's no-hover gray
cards and warm road default; previous evidence remains historical. No asset bytes,
backend contracts, data or migrations changed. Work remains uncommitted on the
existing UI feature branch; no hosted CI or merge performed for this increment.

## ArgoPost composition V3 — latest Owner presentation direction

| Task / scope | Actual evidence | Status |
|---|---|---|
| ARGOPOST-PUBLIC-COMPOSITION-V3 | Removed three-pillar navy strip; replaced orange/staircase reasons layout with a balanced intro and four-point grid. Bright hero uses navy typography, orange CTA and the road illustration from the existing atlas. No asset/logo regeneration | DONE for requested presentation |
| Service state | Air/sea cards are neutral gray, imagery grayscale; hover causes no animation, transition, transform, shadow or color change. Actual browser test runs with reduced-motion disabled to prove the static state. Road card has orange border/top rail/title/button, stronger hover/focus lift and scene zoom | PASS; availability and development statuses remain truthful |
| Homepage order | Hero → utilities → reasons → services → account/help rows. Homepage FAQ block removed; standalone FAQ route retained. UI tests verify action section is last and retired strip/FAQ nodes are absent | PASS |
| Current checks | Frontend typecheck/lint/default build/customer build PASS;41/41 frontend units,20/20 isolated UI cases PASS. Desktop1280/mobile360 screenshots viewed, no horizontal overflow. Existing OTP/resend/reset/success-navigation/authorization regression included | No failing tests; no BE/schema change requiring new migration |
| Local / limits | Actual HTTPS guest presentation8/8 PASS at1280/390, images load, trusted TLS enabled, zero uncaught page errors, protected profile denies guest to login. No email/enrollment/reset command submitted by this smoke | Presentation smoke only; no new full authentication E2E/hosted CI claim |

This visual checkpoint supersedes the earlier dark air/sea presentation and
homepage reasons/FAQ arrangement; prior verification records remain historical.
Source changes remain on `feature/argopost-public-auth-ui`, uncommitted.

## ArgoPost homepage layout refinement — 2026-10-31

| Task / scope | Evidence | Status |
|---|---|---|
| ARGOPOST-PUBLIC-LAYOUT-REFINEMENT | Reasons/pillars/mosaic inserted above help/actions. Pillar01/02/03 are ordinal labels, not customer/fleet counts. No unsupported7M/30K/3500 metrics or logistics SLA copied from the template | DONE for presentation scope |
| Compact action rows | Three horizontal rows stacked vertically, all neutral white initially; pointer hover and keyboard focus apply orange highlight. Actual UI tests verify ordering, equal row geometry, reset/selection state and focus equivalent | PASS |
| Service portraits/media | Three equal portrait columns on desktop; mobile stack. Navy unavailable air/sea, bright road focus. Detailed generated background atlas; accessible headings/tags/status and road-only service link remain real HTML. Existing service page still states development status | PASS; no service-runtime acceptance inferred |
| Regression / test correction | `npm.cmd run typecheck`, `npm.cmd run lint`, `npm.cmd run build`, UI runner's customer build, frontend41/41 units and full UI19/19 PASS. Initial UI18 PASS/1 FAIL: static test server lacked PNG MIME; added `image/png`, retained nosniff/ownership/API refusal and reran full19 PASS. Final blend-only correction reran affected3/3 UI cases PASS | Zero remaining test failures; no security guard weakened |
| Actual local / visual | HTTPS guest smoke8/8 at1280/390, trusted TLS validation enabled, zero uncaught page errors, protected profile denied to login. Desktop1280/mobile360 screenshots reviewed. Reduced-motion setting disables entrance/hover animation. Owner's five logo hashes unchanged; existing hero retained | Presentation smoke only; no email/account mutation requested or new full-stack auth-cycle claim |
| Governance | Explicit source manifest includes new PNG; `validate.py --implementation` PASS with zero errors. Work remains uncommitted on the existing UI feature branch; hosted CI not run for this increment | No backend/schema/API changes; no publish/merge implied |

[Generated asset, provenance and final built-in ImageGen prompt](../implementation/argopost-public-ui-assets.md).

## Owner-directed ArgoPost public/auth presentation — 2026-10-31

| Scope / gate | Observed evidence | Disposition |
|---|---|---|
| ARGOPOST-PUBLIC-AUTH-UI | Header/footer use supplied primary/white logos; about panel uses stacked logo; app icon supplies favicon. Five Owner PNG SHA-256 fingerprints unchanged. Shared navy `#012451`, orange `#ff6801`, white/neutral surfaces | Presentation refresh only; existing hero SVG retained; no external template assets copied |
| Public layout | Compact navigation, utility tabs, account/help actions, original code-native freight illustrations, FAQ. Road card highlighted with development status; air/sea gray, explicitly unavailable and no actionable controls. Removed hero feature checklist/caption and repeated end CTA; no homepage news/testimonials/download section | Road emphasis is visual/product direction, not shipping-service acceptance |
| Account UI / regressions | `npm.cmd run typecheck`, `npm.cmd run lint`, `npm.cmd run build`, UI runner's `build:customer` PASS; `npm.cmd test`41/41 PASS; `npm.cmd run test:customer-ui`17/17 PASS | OTP expiry/resend, unknown responses, reset capability, success popup/redirect, guest/profile/Merchant denial retained. UI uses explicit API fixtures, not backend acceptance |
| Visual/accessibility | Desktop1280 and mobile360 screenshots reviewed; supplied images load, no horizontal overflow, keyboard utility/menu navigation and reduced-motion tests PASS. Corrected inherited column layout on consent checkbox | No new API, schema, permission or security-contract change |
| Actual local HTTPS smoke |8 page/viewport checks across home/login/register/recover at1280/390 PASS, TLS validation enabled, all images loaded, zero uncaught page errors; guest `/personal/profile` redirected to login | Existing full-stack launcher READY; smoke submitted no enrollment, email or password-reset command. No repeat live-email or full authentication E2E claim |
| Source governance | `python -B docs/reconciliation/v3/validate.py --implementation` PASS, zero errors; exact supplied asset paths declared in current source manifest | Task DONE within visual scope; current branch uncommitted pending review, hosted CI not run for these changes |

Local screenshots/results: ignored `.demo/argopost-ui/`; reproducible UI cases in
`app/frontend/web/ui-unit-tests/customer-ui.spec.ts`. Privacy/Terms approval and
previously recorded Foundation/Identity acceptance limits remain unchanged.

## Owner-directed mobile directory rename — 2026-10-30

| Scope | Evidence | Disposition |
|---|---|---|
| `app/frontend/shipper-mobile` → `app/frontend/mobile` | All 37 tracked file blobs unchanged; API-client consumer checker uses the new path; relative dependency depth unchanged | Directory rename only; no API, migration or security-contract change |
| Mobile regression | Lint/typecheck PASS; Jest 1/1 PASS; actual Expo/RN compiler, four negative controls and Metro/Hermes SDK-entry bundle PASS (23 modules/14 SDK modules) | DONE for local rename verification; required PR integration CI remains a separate merge gate |

[Current commands and historical-path handling](../runbooks/local-development.md#mobile-directory-rename--2026-10-30).

## Foundation pending changes — reconciliation 2026-10-27

| Trace / gate | Evidence | Disposition |
|---|---|---|
| T-001-10; REQ-001-05 / AC-001-04 subset; TEST-001-S3A-SEED-01 | Production preflight +74 tests already integrated by c59a3f0/PR20; actual develop84e72ac CI: Arch23, H2 483 PASS/17 skip, PG18 758 PASS/5 skip;74 preflight PASS in both DB jobs | Do not duplicate Java/Identity changes; scoped test evidence, not full AC acceptance |
| Historical six-file debt / preservation | Root has1 modified +8 untracked paths (six Foundation +three V3 sources); all9 bytes/hash preserved; two docs ADAPT, four checkpoint tools OBSOLETE for this integration, three sources ALREADY_INTEGRATED | Docs-only reconciliation proposed; no deletion/restore/cleanup authorization implied |
| Current policy / historical harness compatibility | Current report-policy128, isolation43, historical runner24 and observer310 controls PASS; current500-identity H2 artifact rejected by old248 contract; legacy H2 launch remains blocked | No weakened guard, unreviewed harness integration or runtime acceptance claim |
| AC-001-04/05 / security boundaries | Historical35 telemetry violations, raw-cache/legacy-store findings, S3AR1-07 LOW/open, Wrapper/observer and S3-B/S4 remain outstanding | NOT ACCEPTED; Feature001/D1-08/Day1 remain PARTIAL |

[Inventory, per-file decisions, exact tests/CI and safe consolidation proposal](../implementation/foundation-pending-changes-resolution.md).
Existing Identity/V3/earlier evidence below is retained. A scoped business task
uses its actual dependencies; historical file debt alone adds no new feature gate.

## S2-R1 nonblank configuration and CI inventory checkpoint — 2026-10-19

| Trace/gate | Evidence | Disposition |
| --- | --- | --- |
| REQ-001-05 / AC-001-04 subset; TEST-001-CONFIG-01 | Token: original 3 RED assertions preserved, byte/blank/raw-padding/JWT controls; 20 local PASS | S2-R1-01 RESOLVED for approved blank/length contract |
| TEST-001-CONFIG-02 | Seed: original 5 RED assertions preserved; conditional, bounds, padding/idempotency and pre-encode checks; 38 local PASS | S2-R1-02 RESOLVED; no full process/transaction acceptance claim |
| TEST-001-CONFIG-03/04 | Foundation context17 and PostgreSQL properties34 local PASS | Context/property evidence only; real startup/authentication matrix UNVERIFIED |
| TEST-001-CI-CONFIG-01 | Explicit109-case S2 inventory; 37 report/privacy controls PASS; actual clean H2 guard174 identities PASS | Local integration PASS; hosted evidence requires actual PR/run review |
| Regression | ArchUnit23 PASS; full H2 clean verify157 PASS/17 expected skips | No local PostgreSQL/Docker run; architecture and existing semantics preserved |

[Sanitized S2 evidence](../implementation/ac-001-04-s2-evidence.md).
S1 assessment complete; AC-001-04/05 remain NOT ACCEPTED. Real credential
migration BLOCKED; legacy ACL/root owner and historical raw-cache FAIL/npm
attribution remain OPEN. Feature001/D1-08/Day1 PARTIAL; original REQ/AC unchanged.

## Protected-store final review and portable fixture regression — 2026-10-19

| Trace/gate | Actual evidence | Disposition |
| --- | --- | --- |
| REQ-001-05 / AC-001-04 subset; TEST-001-STORE-04/05 | Independent review: all five PCS findings RESOLVED for Phase1; current Windows72 PASS/0 skips | REVIEW_PASS_READY_FOR_PR_PREPARATION, not full AC acceptance |
| TEST-001-STORE-05 portable negatives | Original Ubuntu58 PASS/1 FAIL/13 skips preserved; scoped fixture-only correction; exact GREEN1, adjacent4, full59 PASS/13 Windows-only skips | Portable fixture execution PASS; Linux production protected mode unsupported |
| TEST-001-STORE-03 | Prior publication Web28 unit PASS and lint/source typecheck/build PASS | Retained, not rerun for fixture correction; standalone test-source typing not newly proven |
| Publication/hosted boundary | Existing backend jobs do not execute protected-store or Web suites | Actual remote checks pending checkpoint publication; no hosted store/Web claim |

[Evidence](../implementation/ac-001-04-credential-store-evidence.md).
Literal REQ/AC unchanged; legacy ACL/root action, consumer cutover, raw-cache
scanner FAIL/npm attribution and privacy review2026-10-25 remain OPEN.
AC-001-04/05 NOT ACCEPTED; Feature001/D1-08/Day1 PARTIAL.

## PCS-RR-01 strict presence — 2026-10-19

| Trace/gate | Actual evidence | Disposition |
| --- | --- | --- |
| REQ-001-05 / AC-001-04 subset; TEST-001-STORE-05 |72 focused tests PASS/0 skips:57 regressions +15 query/namespace/uncertainty controls; actual native replacement denied on unknown backup presence | PCS_RR01_PATCH_READY_FOR_REVIEW; independent final disposition pending |
| TEST-001-STORE-02 | Guarded12-row actual dry-run; strict target/parent ABSENT proof; source unsafe/root owner action;0 content reads/writes | Migration BLOCKED, not eligible through UNKNOWN |
| TEST-001-STORE-03 | No Web edits; prior28 unit/lint/src typing/build retained | Historical only; no newly executed Web/hosted/Linux/runtime claim |

[Evidence](../implementation/ac-001-04-credential-store-evidence.md),
[contract](../architecture/decisions/ADR-0008-protected-credential-store.md).
No original REQ/AC changes or acceptance; raw-cache scanner FAIL/npm attribution
and legacy exposure remain OPEN. Feature001/D1-08/Day1 PARTIAL.

## AC-001-04 corrective checkpoint — PCS-01..04, 2026-10-18

| Trace/gate | Evidence | Disposition |
| --- | --- | --- |
| REQ-001-05 / AC-001-04 subset; TEST-001-STORE-04 |57 focused tests PASS/0 skips:21 corrective controls for reserved names, ABA/object substitution, actual process exit/concurrency, injected partial failure and bounded reconciliation | CORRECTIVE_PATCH_READY_FOR_REVIEW; subsequent security review required before PR |
| TEST-001-STORE-02 revised preflight |12 actual metadata rows; content-open/mutation guards; explicit incompatible-owner/unsafe-namespace/blocker classifications | Migration BLOCKED; root OWNER_ACTION_REQUIRED; no real credential access/cutover |
| TEST-001-STORE-03 regression |28 Web unit PASS; lint/src typecheck/build PASS | Local only; no clean-install typing, Docker/backend/browser/native or hosted claims |

[Updated evidence](../implementation/ac-001-04-credential-store-evidence.md) and
[ADR-0008](../architecture/decisions/ADR-0008-protected-credential-store.md).
No literal REQ/AC changes. Prior findings and original raw scanner FAIL/npm-source
attribution remain OPEN; AC-001-04/05 unaccepted, Feature001/D1-08/Day1 PARTIAL.

## AC-001-04 protected-store Phase 1 — 2026-10-18

[Evidence](../implementation/ac-001-04-credential-store-evidence.md),
[ADR-0008](../architecture/decisions/ADR-0008-protected-credential-store.md).

| Trace/gate | Executed evidence | Disposition |
| --- | --- | --- |
| REQ-001-05 / AC-001-04 security subset; TEST-001-STORE-01 |36 local Python/Win32/mock-launcher tests PASS, no skips; immutable vs mutable policy, exclusive creation, fail-closed source/purpose/hash/namespace and rollback negatives | IMPLEMENTATION_READY_FOR_REVIEW; not full config/secret audit acceptance |
| AC-001-04 migration preflight; TEST-001-STORE-02 |12 actual allowlisted metadata rows,5 active/7 historical,0 credential reads/0 destination writes; root owner1005 | OWNER_ACTION_REQUIRED; migration/legacy retirement not authorized; Docker consumers UNVERIFIED |
| Demo001/Web regression; TEST-001-STORE-03 |28 Web unit PASS, lint/src typecheck/build PASS; explicit C04/synthetic fixture settings, no developer fallback | Local only; browser/CI/real developer runtime not executed |
| Legacy/raw/privacy boundary | Legacy ACL exposure still confirmed; original scanner FAIL/attribution and evidence preserved | AC-001-04/05 unaccepted; S2/S3/S4 not resumed; Feature001/D1-08/Day1 PARTIAL |

**Formal owner decision — 2026-10-18: AC-001-01 DONE / PASS_WITH_DOCUMENTED_FINDINGS.**
[Acceptance record, E01–E08 and follow-up register](../implementation/ac-001-01-final-acceptance.md).
Original wording in Feature001 spec is unchanged; integrated SHA
`242e3d31192fb493938b09b398b4cd1ddd29a83b`. Earlier checkpoints below are historical;
their AC-001-01 blocked/pending labels are superseded only by this scoped approval.

| Trace / gate | Accepted evidence | Current disposition |
| --- | --- | --- |
| AC-001-01; REQ-001-01/02/04 cold-start clauses | E01/E02/E05/E06: new clone, approved tools, three isolated dependencies, V1/V2/roles, full-profile health/API, web build and new native APK/install/render | DONE / PASS_WITH_DOCUMENTED_FINDINGS; literal clause matrix in acceptance record |
| AC-001-01; original25 gates | E02 original22 PASS/1 FAIL/1 PARTIAL/1 UNVERIFIED; E03–E07 reconciliation24 PASS/0 FAIL/1 UNVERIFIED | Broad raw-artifact privacy assurance remains UNVERIFIED; historical failures retained |
| SDK/native verification deviations | E03/E04 complete SDK aggregates incl uninstrumented PASS; E06 new APK/runtime and independent review of wrapper exit1 | Accepted scope, not a Node/root-cause/parser fix; F-AC01-02/04/05/06/07 OPEN |
| Privacy/preservation; AC-001-04 boundary | E07 raw-cache scan FAIL/header origin UNDETERMINED; seven summaries PASS; E08 owned cleanup/foreign metadata preserved | F-AC01-01 OPEN; raw PRIVATE / NOT APPROVED FOR PUBLICATION; no comprehensive content-integrity claim |
| AC-001-04 / AC-001-05 / parent scope | Independent configuration/security and other-developer reproduction still require acceptance | Independently unaccepted; F-AC01-08/09 OPEN; Feature001/D1-08/Day1 PARTIAL |

**Historical checkpoint — 2026-10-18: AC-001-01 Windows blocker remediation.**
[Evidence](../implementation/ac-001-01-windows-remediation.md).

| Trace / gate | Actual current evidence | Status |
|---|---|---|
| AC-001-01; isolated resource ownership | Approved failed-session recovery complete; fresh a677c73052e94396b1cd8501127335c8 cleanup/idempotence PASS, foreign4 containers/5 volumes/4 networks equal; stable bridge/Engine | PASS local recovery/lifecycle subset; no owned resources remain |
| AC-001-01 SDK generation/build subset | Narrow LF policy, actual Git checkout2/2; strict16 outputs, C01 41 + SDK44 PASS | PASS local Windows; Linux/hosted fixes UNVERIFIED |
| AC-001-01 Rabbit cookie safety subset | Fresh cold-start/restart/recreate: actual server999:999, cookie999:999/0400/readable; non-root diagnostics, no EACCES, real AMQP auth/denials and persistent metadata; safety43 PASS | LOCAL_DONE / READY_FOR_REVIEW; not full AC acceptance, exact old cookie creator unproven |
| AC-001-01 runtime/native acceptance | Libuv not reproduced in40 probes/current SDK run; old new-APK timeout | OPEN; no Node root-cause fix/new APK claim |
| AC-001-01 / AC-001-05 / parent tasks | Full new-clone and independent developer acceptance not complete | AC01 BLOCKED; AC05 not complete; Feature001/D1-08/Day1 PARTIAL |

Original REQ/AC text and historical evidence are unchanged. Later local PASS does
not erase the failed fresh-clone run. No fixes were published in this iteration.

**AC-001-01 isolated-bootstrap implementation — 2026-10-17, local evidence only.**
[Evidence](../implementation/ac-001-01-isolated-bootstrap-evidence.md),
[runbook](../runbooks/clean-clone-verification.md).

| Trace / test ID | Scope | Current result |
|---|---|---|
| REQ-001-05; TEST-001-CCB-01 | Isolation/collision/inherited environment/secret privacy/owned cleanup controls | 40 focused tests PASS; existing bootstrap7/guards25 PASS |
| REQ-001-02/04; TEST-001-CCB-02 | Empty owned PG DB, V1/V2, schema/table ownership, runtime no-DDL/history, rerun/checksums | Final controlled local PASS |
| REQ-001-04; TEST-001-CCB-03 | Authenticated Redis/active AMQP, least privilege, full readiness/liveness/Demo auth | Final controlled local PASS9-gate scenario |
| AC-001-02 subset; TEST-001-CCB-04 | Owned PG restart/marker/history and live binding refresh/new backend | PASS local; not full cold-clone acceptance |
| REQ-001-01/04; TEST-001-CCB-05 | Temporary Vite proxy targets owned backend on dynamic ports | HTTP/auth smoke PASS; browser UI/native UNVERIFIED |
| REQ-001-05; TEST-001-CCB-06 | Final captured-resource cleanup/idempotence and foreign inventory equality | PASS final session; earlier bridge drift/manual recovery OPEN and preserved |
| REQ-001-02/03/04; TEST-001-CCB-REG | Existing architecture/H2/PG/Task A/C and Task B tests | Arch23, H2 48/17, PG73/5 exact reports; Task B5/5+16 gates via disclosed same-byte image/cache adapters PASS |
| AC-001-01/05 | Official cold-clone and independent developer reproduction | UNVERIFIED; must publish/integrate then use NEW clone; parent Feature001/Day1 PARTIAL |

**D1-08 Task D —2026-10-17: scoped DONE / AC-001-03 PASS.**
[Evidence](../implementation/d1-08-ci-red-green-evidence.md), Draft PR #13 (unmerged).

| Trace | Actual verification | Status |
|---|---|---|
| REQ-001-03; AC-001-03; TEST-001-CI-RED-GREEN-01 | Same production MODULE_BOUNDARIES rejects compiled Finance fixture -> Orders internal repository. RED73dac74/run39006911313 fails exactly financeCannotUseOrderInternalRepository, Maven exit1; correction c52819f removes fixture/restores implementation; GREEN39007163856 passes exact inventories | PASS hosted paired experiment; no rule/guard bypass |
| CI/privacy regression | GREEN architecture23/0, H2 48/17, PG73/5; guards25 each; sanitized reports/digests, credential/owned cleanup checks | PASS within backend coverage; Redis/RabbitMQ5 remain skipped |
| Integration/full acceptance | Experiment Draft PR remains unmerged; evidence transfer needs separate documentation approval; AC-001-01/04/05 and security/coverage disposition remain open | Feature001/Day1 PARTIAL |

This dated Task D entry supersedes earlier red-experiment UNVERIFIED snapshots
only; it does not rewrite original REQ/AC, other historical results or Task A/B/C.

**D1-08 Task C —2026-10-17: LOCAL_DONE / READY_FOR_REVIEW.**
[Decision](../architecture/decisions/ADR-0006-testcontainers-verification.md),
[exact method/command evidence](../implementation/d1-08-testcontainers-evidence.md).

| Requirement / test | Verified scope | Status |
|---|---|---|
| REQ-001-02; TEST-001-TC-01/02/05/06 | Actual pinned PostgreSQL18, empty V1/V2, schema/object ownership, independent restricted roles | PASS local Testcontainers |
| AC-001-02 subset; TEST-001-TC-03/04/07 | Validate/rerun checksums/data, V1->V2 marker, same-container restart with live random-port rediscovery | PASS local |
| REQ-001-05 / AC-001-04 subset; TEST-001-TC-POLICY | Immutable allowlist, non-privileged Ryuk/socket/loopback, no reuse/check bypass, credentials and owned cleanup guards | PASS6 Java/25 Python tests plus actual Docker assertions/audits |
| REQ-001-03 and Task A regression | Architecture23 incl12 fixture tests; PostgreSQL73 incl4 JDBC safety cases,5 named foundation skips; H2 unchanged48/17 | PASS local; exact report inventory |
| REQ-001-04 contract regression | OAS41, actual wire27/108 responses/11 operations/no mismatch | PASS local |
| Task C hosted CI / full T-001-09 / AC-001-01/03/04/05 | New profile configured in existing PG job; remote execution, full onboarding, literal red CI and broader security gates | UNVERIFIED/PARTIAL; no parent DONE claim |

Task A/B and D1-07 scoped DONE are approved; older entries below retain historical
states. Task C does not waive any original requirement, AC or remaining full-quality gate.

**D1-08 Task B — 2026-10-17, LOCAL_DONE / READY_FOR_REVIEW for approved scope.**
[Approved ADR](../architecture/decisions/ADR-0005-foundation-dependencies.md),
[exact results](../implementation/d1-08-foundation-evidence.md).

| Requirement / test | Verification scope | Status |
|---|---|---|
| REQ-001-04, AC-001-01 subset, NFR-O02; TEST-001-FOUNDATION-01 | Pinned real Redis/Rabbit, real PostgreSQL, full readiness and independent liveness; each pause/stop/recovery same backend | PASS final runtime; detection12s/recovery30s targets met, not an SLA |
| REQ-001-05, AC-001-04 subset; TEST-001-FOUNDATION-02 | Least privilege, incorrect credentials/vhost, restricted endpoints, actual missing config/profile startup fail-fast, Windows private ACL, bounded logs/reports | PASS; JUnit5/bootstrap7/report guard17; no full security certification |
| EC-001-02, AC-001-01 subset; TEST-001-FOUNDATION-03 | Redis loses fixture key, Rabbit retains test-created metadata across restart/recreate; owned cleanup | PASS; baseline containers/volumes/networks preserved |
| REQ-001-01/02/03/04; TEST-001-FOUNDATION-04 | Default/demo/demo,postgres isolation, unchanged V1/V2 and JDBC safety, real architecture/H2/PG/OAS/wire regressions | Arch23/H2 48+17skips/PG60+5skips/OAS41/wire27 PASS; exact5 foundation cases run separately; prior Node/libuv wire failure disclosed |

Task A actual post-merge develop run38959330146/f20c8c6 PASS23/44+12skips/56,
guards15 per job; previous local-only snapshots below retain their dated scope.
No full-feature, independent onboarding, Testcontainers, deliberate red CI,
business messaging or remote full-infrastructure coverage claim is made.

**D1-08 Task A - 2026-10-17 / baseline26afba7, local DONE.**
[Exact policy, commands, runtime/cleanup/privacy evidence](../implementation/d1-08-health-readiness-evidence.md).

| Requirement / new test ID | Actual evidence | Status / scope |
|---|---|---|
| REQ-001-04, AC-001-01 subset, NFR-O02; TEST-001-HEALTH-01 | FoundationHealthTests: real H2 and PostgreSQL DataSource, status-only UP, readiness OUT_OF_SERVICE503, real pool exhaustion DOWN503 and recovery; liveness stays200 | PASS local PostgreSQL-aware health subset; Redis/Rabbit/full cold-start still missing |
| REQ-001-05, AC-001-04 subset; TEST-001-HEALTH-02 | Anonymous exact GET probes; other methods/management paths rejected, even ADMIN cannot access denied health details; strict response JSON and bounded secret audits | PASS tested exposure/privacy, not comprehensive security certification |
| NFR-O02; TEST-001-HEALTH-03 | Real owned PG18.6/tmpfs paused/unpaused; HTTP200 ->503 ->200 on same backend, two outage observations with bounded JDBC/pool waits | PASS observed runtime failure/recovery; no Flyway startup-recovery or arbitrary-network SLA claim |
| REQ-001-02/03 and DEC-29 regressions; TEST-001-HEALTH-04 | Arch23, H2 44+12 named PG-only skips, PG56/no skips; guards15, contract41, wire27/108 responses/11 operations | PASS local; V1/V2/OAS/generated SDK/business behavior unchanged; new remote CI UNVERIFIED |

TEST-001-HEALTH-05 adds four mandatory real PostgreSQL safety tests under the
actual demo,postgres profile: long reads before/after probe and same physical
reuse, concurrent query/probe on a one-slot runtime test pool, terminated physical
connection replacement, socket-stall timeout/recovery and zero leaked pool workers.
No global socket read deadline remains; native isValid(1) restoration/eviction is
verified. These four tests are explicitly PG-only skips in H2 and mandatory PASS
in PostgreSQL mode; no arbitrary skip allowance was added. This addresses
REQ-001-04/05, AC-001-04 subset and NFR-O02/M02; not an HTTP SLA.

Task A does not close Feature001/Day1 or perform D1-07 post-merge documentation
closure. Earlier dated D1-07 execution statements below remain historical snapshots.

**Current C-06 final combined verification - 2026-10-17 /1f26854.**
[Final evidence/commands/security/CI coverage](../implementation/d1-07-c06-final-evidence.md).
C-05 committed; C-06 LOCAL_DONE, D1-07 PARTIAL / READY_FOR_PR, no publish.

| Requirement/test subset | Fresh actual evidence | Status/limit |
|---|---|---|
| SC-01/02; TEST01/02; SC-AC-01 | Strict lint/source11/41 tests, actual two generations and independent16-file raw-byte/source comparison,44 SDK tests | PASS local; no schema/generated/pin changes |
| SC-03/04; TEST04-08; SC-AC-02/03/04 | Web24 tests, real wire27/108 responses and browser7 twice on fresh PG; SQL ownership/replay/concurrency, loss/retry/session/error fixtures | PASS scoped; explicit intercepted branches distinguished from actual backend responses |
| SC-05; TEST03/09; SC-AC-05 | All three lockfile clean installs; web/mobile quality, Jest1/compiler4/actual SDK Hermes23 modules/14 SDK +starter576/0 SDK | PASS local compile/bundle, no device/business network claim |
| TEST10/SC-AC-06 local; BR-01/02/NFR-S01/S02/C02 subsets | Arch23 incl11 negative/1 positive; H2 40+8 named skips; real PG48+0; fail-closed guard14,15-value/30-safe-file bounded audit/cleanup | PASS local; not the literal CI red-then-fixed parent experiment |
| Dependency findings | Web0/0; SDK4 high/0; mobile58 full/35 omit-dev,7 distinct root advisories across scopes | Audit FAIL/OPEN, impact/path/owner disposition recorded; no remediation/risk waiver |
| D1-07 official DoD / remote integration | Existing three required backend checks not run on unpublished HEAD; no new frontend CI | PARTIAL / READY_FOR_PR; remote UNVERIFIED, merge NO-GO |
| Full001/Day1 | Readiness/full infra/Testcontainers/independent onboarding/native business/security maintenance/D1-08 | PARTIAL; original REQ/AC unchanged |

Older dated checkpoints below retain historical scope.

**Historical C-05 mobile consumer — 2026-10-17 /6656753.**
[Evidence/inventory](../implementation/d1-07-c05-mobile-evidence.md).
C-04 reviewed/committed23 files; C-05 DONE local/uncommitted, no publish.

| Requirement/test subset | Actual evidence | Status/limit |
|---|---|---|
| SC-05; TEST-001-CONTRACT-03/09; SC-AC-05 mobile subset; REQ-001-05/NFR-M01 subset | Local SDK public exports, actual Expo Bundler/react-native compiler,9 type assertions/four negative controls, clean install/lint/typecheck/Jest1 | PASS compile-only, no mobile business requests |
| SC-05 portability/import packaging | Actual SDK-entry Metro/Hermes23 modules/14 SDK, no Node-only tooling dependency; separate unchanged starter export576 modules/zero SDK | PASS bundle scope; not native execution/network/device integration |
| SC-02 package regression |41 contract+44 SDK/no skips, exact pins/build/typecheck/two-directory16-file deterministic output | PASS local |
| Dependency security review | Mobile before58 full/35 omit-dev, after59/35; additional Testing Library meta-finding via unchanged RN, same underlying advisory URLs; SDK4 high/runtime0 | Audits FAIL/OPEN, not remediation/risk acceptance; propagation difference root cause UNVERIFIED |
| TEST09/10 combined, SC-AC-06, D1-07/full001/Day1 | C-06 not started; remote after new checkpoints NOT RUN | PARTIAL / UNVERIFIED; no original REQ/AC edits |

Prior dated checkpoint statements below are historical.

**Historical C-04 web adoption — 2026-10-16 /a2609f9.**
[Evidence/mapping/inventory](../implementation/d1-07-c04-web-evidence.md).
C-03 checkpoint committed with approval; C-04 DONE local/uncommitted, no publish.

| Requirement/test subset | Executed evidence | Status/limit |
|---|---|---|
| SC-03; TEST-001-CONTRACT-04/08; SC-AC-02 web; DEMO-01..04/NFR-U02 subsets |11 generated operations/public exports;24 adapter +7 actual browser tests including original5/3, merchant/admin journeys | PASS local, isolated PG/backend; no handwritten wire DTOs |
| SC-04; SC-AC-03/04 web; BR-01/02/NFR-S01/S02/C02 subsets | Actual403/401 invalid/expired/missing/404 owner/409/429; committed create/cancel response loss/replay, retained input/key; explicit simulated nonJSON503/poll403 fixtures distinguished | PASS scoped; no new backend behavior or client authorization |
| SC-05; TEST03/09 web compiler/package subset | Local file dependency, clean install176 packages, lint/typecheck/build, existing versions unchanged | PASS web; mobile consumer NOT RUN/C-05 |
| TEST01/02/05/06/07 regressions; TEST10 H2/privacy subset |41+44 package tests,27 real PG wire tests/108 responses, Maven40 incl23 architecture/eight named PG-only skips, cleanup/privacy | PASS scoped; combined C-06 and48-test PG backend suite not newly claimed |
| Dependency findings | Web full/runtime0; SDK dev4 high OPEN/runtime0, generator mitigation intact | No remediation/implicit risk acceptance; pins retained |
| Full SC-AC-05/06, TEST09/10 combined, D1-07/full001/Day1 | C-05/06 not started; remote on C-04 NOT RUN | PARTIAL / UNVERIFIED; original REQ/AC unchanged |

Prior dated checkpoint statements below are historical.

**Historical C-03 actual HTTP/PostgreSQL checkpoint — 2026-10-15 /b385244.**
[Evidence](../implementation/d1-07-c03-wire-evidence.md). C-01/C-02 checkpoint
43 files committed under user authorization; C-03 changes uncommitted, no push.

| Requirement/test subset | Actual evidence | Status/limit |
|---|---|---|
| SC-01/04; REQ-001-04 contract subset; TEST-001-CONTRACT-05 |11 successful operations via real generated SDK/Fetch/backend/PG18.6, response/header/schema validation, required/nullability;27 tests per run | PASS two final runs; canonical input caveats retained |
| SC-04; NFR-S01/S02; TEST-001-CONTRACT-06 | Missing/invalid/expired/tampered JWT, wrong issuer, untrusted role claim, live role/enabled/scope, RBAC/owner404, invalid inputs, login429 | PASS actual HTTP; no developer account/data modified |
| BR-01/02; NFR-C02; TEST-001-CONTRACT-07 | Merchant-scoped keys/references; create/cancel replay/conflicts; two-way concurrent requests plus actual aggregate/per-resource SQL event/receipt assertions | PASS real PostgreSQL, not mocked DB invariants |
| TEST05/06/07 repeatability/isolation | Two fresh final databases, each34 success/74 negative responses, zero mismatches; safe reports same SHA256; owned cleanup/privacy PASS all six attempts | PASS local; initial libuv and SQL-guard FAIL attempts retained, not hidden |
| TEST01–04 regression / backend baseline | C-0141 + SDK44 PASS/no skips; Maven40 PASS incl23 architecture/eight named PG-only skips | PASS scoped; not a new48/48 PG backend-suite claim |
| Security/advisories | Refreshed dev npm audit FAIL4 high/runtime0, no graph/pin change; bounded loader mitigation unchanged | OPEN maintenance finding, not remediation/risk acceptance |
| Full SC-AC-02/04 UI/05/06 and TEST08–10 | Web/mobile adoption/browser/combined final gates still C-04–06 | UNVERIFIED / NOT RUN; D1-07/full001/Day1 PARTIAL |

Older wire NOT RUN/no-commit statements below are prior dated checkpoints.

**Historical C-01 acceptance / C-02 checkpoint — 2026-10-15 /20072b6.**
[Evidence and advisory disposition](../implementation/d1-07-c02-sdk-evidence.md).
C-01 final technical acceptance DONE; conditional user authorization satisfied;
C-02 local DONE, C-03–06 NOT STARTED; D1-07/full001/Day1 PARTIAL.

| Requirement/test subset | Actual execution | Status/limit |
|---|---|---|
| SC-01/02; REQ-001-04 subset; SC-AC-01; TEST01/02 | C-0141 pass;11 generated operations/16 files; two independent generations equal source bytes; stale/missing/extra controls fail | PASS local validation/generation/determinism |
| SC-02/05; TEST03 package portion | Strict TS6 package build, NodeNext/Bundler self-consumer declarations; ten diagnostic-checked compile negatives | PASS package; actual mobile/web consumers UNVERIFIED until C-04/05 |
| SC-03/04; TEST04 transport portion | Eleven actual SDK functions/injected Fetch, body/path/header/auth, raw status/error/network/retry-key controls; SDK44 pass/no skips total | PASS transport; real HTTP truth C-03, ApiError adapter/browser C-04 UNVERIFIED |
| REQ-001-05 subset; dependency review | Dev graph59 locked entries; npm audit FAIL4 high via js-yaml; runtime0; actual loader-trap/local-ref mitigation verified | OPEN dev maintenance finding; no zero-vulnerability/risk-acceptance claim |
| SC-AC-02–06; TEST05–10 | No real wire/consumer/browser/backend regression execution in this C-02 task | UNVERIFIED / NOT RUN; no full001 or Day1 closure |

Older C-01 audit0/no-SDK notes below retain the earlier checkpoint scope.

**Current D1-07 C-01 checkpoint — 2026-10-15 /20072b6.**
[C-01 evidence](../implementation/d1-07-c01-contract-evidence.md): local contract
foundation DONE; owner review pending before C-02. D1-07/slice IN_PROGRESS /
PARTIAL; C-02–06 NOT STARTED. This supersedes earlier implementation NOT STARTED
notes below without changing their historical evidence or original REQ/AC.

| Requirement / test mapping | Actual evidence | Status / limit |
|---|---|---|
| SC-01; REQ-001-04 contract subset; NFR-M02; TEST-001-CONTRACT-01 |11 source/OAS operations, strict Redocly lint0 errors/warnings/ignored;41 tests pass,37 negatives detected,31 documented JSON examples validate | PASS local C-01; source/schema fixtures, not HTTP conformance |
| SC-AC-01 validation portion | Clean lockfile install, approved validator pins, unique operationIds/local refs/auth/status/header/schema guards | PASS portion; generation/determinism portion UNVERIFIED, not full AC complete |
| SC-02–05; TEST-001-CONTRACT-02–10 | SDK not generated; consumer files unchanged; no wire/browser/backend execution for this slice | UNVERIFIED / NOT RUN, C-02–06 |
| REQ-001-05 security subset | Private dev-only tooling; npm audit new graph0; protected source/config diff empty | PASS bounded C-01; bundled-code audit limit and existing consumer advisories remain open |
| Full Feature001 / Day1 | Other infrastructure/readiness/onboarding/quality obligations retained | PARTIAL; no acceptance criteria changed |

The following D1-06 entry records its earlier documentation-only closure.

**D1-06 official DoR closure — 2026-10-15, baseline develop3186f01 / PR#7 merged.**
[Assessment and DoR](../implementation/d1-06-slice-readiness.md),
[subordinate spec](../../specs/001-platform-foundation/slices/demo-contract-client/spec.md),
[design/tests](../../specs/001-platform-foundation/slices/demo-contract-client/design.md),
[D1-07 tasks](../../specs/001-platform-foundation/slices/demo-contract-client/tasks.md).
**DEC-29 ACCEPTED** by explicit user approval, not metadata inference.
**D1-06 DONE** for assessment/selection/DoR; chosen slice READY_FOR_IMPLEMENTATION.
Source drift PASS: HEAD3186f01, eleven source-operation hashes/protected paths
unchanged; accepted contract/tooling scope and all mandatory planning gates recorded.
Consumer TS6 stays unchanged; test-only Ajv purpose, source/wire/drift/determinism
and application-only rollback preserved. **D1-07 NOT STARTED**; all implementation
test IDs below remain PLANNED/NOT RUN. Full Feature001/Day1 remain PARTIAL.

| Source/requirement subset | Accepted slice / planned test mapping | Current evidence/status |
|---|---|---|
| REQ-001-04 contract/client; NFR-M02/O03 | SC-01/02; TEST-001-CONTRACT-01/02/03/05 | Source11-operation inventory and generator metadata reviewed; actual OpenAPI/generated client absent |
| DEMO-01..04; FR-A01/A02/M01/M04/M05/AD01 subsets; NFR-U02 | SC-03; TEST-001-CONTRACT-04/05/08 | Existing web/API implementation confirmed; generated-client journey NOT RUN |
| BR-01/02 demo subset; NFR-S01/S02/C02 | SC-04; TEST-001-CONTRACT-06/07/10 | Preserve existing RBAC/owner/replay/concurrency; new wire-conformance tests NOT RUN |
| REQ-001-05; NFR-M01/S02; AC-001-04 subset | SC-05 / SC-AC-06; TEST-001-CONTRACT-09/10 | No new dependencies/source; documentation-only safety checks, not an installed-tool security claim |
| AC-001-01/05; REQ-001-04 infrastructure; Testcontainers full tasks | GAP-C03/04/05/06/09 | OPEN full001 obligations, outside this independent slice; no implicit DEFERRED |
| FR-S01..05 /009/010/015 | GAP-C02/07 | Mobile starter verified previously; business/native/API networking still NOT IMPLEMENTED/UNVERIFIED |

Full Feature001/Day1 remain PARTIAL. D1-01..05 completed task scopes are retained;
new gaps/status above distinguish literal full AC from those scopes. Prior D1-02
and older evidence below are dated checkpoints, not new execution claims.

| Closure evidence ID | Verified documentation gate | Status |
|---|---|---|
| DOC-001-D106-APPROVAL | Explicit user “DEC-29 — APPROVED / D1-06 Definition of Ready Closure”; scope/pins recorded in decision register/ADR/slice | PASS acceptance; no runtime compatibility claim |
| DOC-001-D106-DOR | Required DoR categories, source drift, source-to-contract inventory, fixtures/tasks/gates/rollback and links/protected REQ/AC checks | PASS documentation; D1-06 DONE, unpublished |

**D1-02 execution — 2026-10-15: DONE for approved local toolchain/native starter scope.**
Baseline2dcffd5, uncommitted feature/d1-02-toolchain-closure.
[Detailed commands/hashes/disposition](../implementation/d1-02-toolchain-evidence.md).

| Trace/test ID | Executed evidence | Status/limit |
|---|---|---|
| REQ-001-01/05; TEST-001-D102-PIN-01 | Node24.13.0/npm11.6.2, .nvmrc/exact engines/packageManager, engine-strict=true, lockfile clean installs | PASS; no framework major/patch upgrade |
| TEST-001-D102-WEB-01 | ESLint/typecheck/Vite build;5 API-client assertions and3 existing Edge regressions | PASS; isolated H2 in-memory backend, existing data untouched |
| TEST-001-D102-MOBILE-01 | SDK57 ESLint/Jest/RNTL, strict types, starter mount/remount, Android Hermes export | PASS; no real native behavior claimed from mocks/bundle |
| AC-001-01 native subset; TEST-001-D102-NATIVE-01 | Gradle304 tasks/APK SHA256/signature, install previously absent com.elogistic.shipper.dev on Pixel7/API37 | PASS debug/x86_64; not release/iOS/all-device coverage |
| TEST-001-D102-RUNTIME-01 | Two native cold launches, real starter UI/screenshot, PID/socket/exit-info evidence, no fatal/ANR/JS-fatal in bounded windows | PASS; upstream nonfatal colorScheme/ReactHost warnings recorded |
| TEST-001-D102-LOG-01 | Go and native PID comparison plus pre-launch UWB vendor-process evidence | PASS source/impact classification; upstream fixes/background readiness UNVERIFIED |
| TEST-001-D102-SDK-ADVISORY-01 | Online expo install --check recommends57.0.29/Metro57.0.17; frozen baseline57.0.27/57.0.16 | FAIL advisory recorded, no --fix or offline substitution |
| Dependency advisory review | npm audit graph22 baseline vs35 current omit-dev findings, zero critical; SDK/Jest deprecations | OPEN maintenance/security review; not APK reachability proof or a clean security audit |
| Full Feature001/Day1 | Full other-developer onboarding/health/contracts/infrastructure/native business and remaining DoR/quality tasks | PARTIAL, original REQ/AC unchanged |

D1-01/02/03/04/05 task scopes DONE; D1-06–08 remain open. Older task statuses
below are historical checkpoints, not an assertion of current missing tooling.

**Official post-merge closure — 2026-10-14:** D1-05 DONE for approved backend CI;
D1-03 DONE for PostgreSQL Phases A–E. PR #5 merged as
`f50c8972a3a4d0a9c877d6e7e99d2a918cd866fd`; develop push
[run 38512345091](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/38512345091)
/ attempt 1, three jobs success. [Detailed evidence](../implementation/d1-05-ci-evidence.md#post-merge-verification-and-official-closure--2026-10-14).

| Trace / test ID | Verified evidence | Status / limit |
|---|---|---|
| REQ-001-03; TEST-001-CI-REMOTE-01 / ARCH-01 | Architecture 23 executed/pass, zero skip; exact production/fixture inventory | PASS for implemented code; six absent business modules N/A |
| EC/AC-001-03; TEST-001-CI-NEG-01 | 11 fixtures detect dependency/cycle/direction and assert production rule throws; positive actor control PASS | PASS detection on CI; deliberately red-then-fixed production workflow experiment UNVERIFIED, not performed/claimed |
| TEST-001-CI-DISC-01 / REG-01 | Guard 14 per job; H2 48 discovered/40 pass/eight named PG-only skips; PG48/no skip | PASS exact inventory and fail-closed report policy |
| REQ-001-02; TEST-001-CI-PG-01 | Isolated PG18 V1/V2, ownership/permission/validate/rerun/upgrade/rollback/concurrency | PASS; historical named-volume persistence/web/H2 proof retained; not Testcontainers implementation |
| REQ-001-05 subset; TEST-001-CI-SEC-01 | Three ZIP SHA256 digests, JSON/XML allowlists, credential audit and selected log token patterns | PASS bounded scope; no full-history/provider audit claim |
| TEST-001-CI-ENFORCE-01 | Active ruleset25049940; effective rules/develop; three contexts/app15368; strict policy/no bypass | PASS configuration enforcement; no deliberate blocked-merge experiment |
| TEST-001-CI-MERGE-01 | PR API merged=true; f50c897; push run matches merge/current develop | PASS integration; new docs branch uncommitted/unpublished |
| D1-03 approved task DoD | Original Phases A–E, local persistence/web/H2 proof, hosted backend run | DONE; native/tooling/full onboarding belong to D1-02/Feature001 |
| Full Feature001 / Day1; AC-001-01/05 | Contracts/client/health/full infrastructure/native/onboarding and broader quality still open | PARTIAL; no criteria reduced or implicitly deferred |

Earlier entries below retain historical scope. The table above defines current
CI/enforcement/merge/task status; old UNVERIFIED/PARTIAL notes are not current blockers.

**Nguồn:** [REPORT] Chương 3 §3.7. Tạo ma trận trong triển khai, trạng thái ban đầu tất cả `NOT_IMPLEMENTED`.

| Level | Mapping bắt buộc |
| --- | --- |
| Business source | Chương/mục báo cáo và mã BR, FR, NFR, UC |
| Feature | `specs/<id>/spec.md` `REQ-<id>-NN` |
| Acceptance | `AC-<id>-NN` mô tả Given/When/Then |
| Design | `specs/<id>/design.md` API/table/event/transaction |
| Task | `T-<id>-NN` trong `tasks.md` |
| Test | `TEST-<id>-UNIT/INT/E2E/CONC/FAULT-NN` |
| Evidence | Result + commit + environment + dataset + timestamp |

## Regeln / consistency
- Không đánh dấu DONE bằng nhận xét tay nếu chưa có test hoặc bằng chứng kiểm tra thủ công được ghi rõ.
- Không khai số liệu performance trước benchmark thật.
- BR-01–21 và toàn bộ NFR phải có coverage ít nhất một dòng trước nghiệm thu P0.
- Bất kỳ change tác động đến contract phải được liên kết đến OpenAPI/event schema và web/mobile generated client.

## Trạng thái khởi tạo
- Toàn bộ feature: `DRAFT_SPEC` / `NOT_IMPLEMENTED`.
- Tất cả test/evidence: `NOT_RUN`.

## Demo 001 — evidence bổ sung 13/10/2026

Mốc khởi tạo trên được giữ làm lịch sử; bảng này chỉ chứng minh demo scope do người dùng duyệt, không hoàn thành feature 001/002/003/005 hoặc thay AC gốc.

| Demo REQ / source subset | Implementation | Test / evidence | Status |
|---|---|---|---|
| DEMO-01; REQ-002-01/02/03/05, FR-A01/A02 | identity signed short-lived token, BCrypt, account status/role lookup, throttling | DemoAuthenticationTests (7); browser invalid login/admin | PASS demo; session/revocation/multi-scope P0 pending |
| DEMO-02; REQ-003-01 profile subset; FR-M01 | merchant read-only own organization | DemoShipmentTests.ownDraftAndCrossMerchantIsolation | PASS demo; pickup CRUD/catalog/geocoding pending |
| DEMO-02; REQ-005-01/03/04/05 subsets; BR-01/02/03 | owned DRAFT create/list/detail/cancel, durable operation receipts, events | DemoShipmentTests (6), concurrentCreateHasOneEffect; Edge A/B isolation | PASS demo; CONFIRMED/Finance/WMS/shipping pending |
| DEMO-03; REQ-002-04 subset | sanitized admin overview, no Finance mutation | anonymousUnauthorizedAndWrongRoleForbidden, admin browser test | PASS demo; role administration/audit pending |
| DEMO-04; FR-M04/M05 | React portal with real APIs, retained failed forms | 3 Playwright tests + typecheck/build | PASS demo |
| DEMO-05; REQ-001-02 persistence subset | isolated H2 file, Flyway demo V1 | smoke-demo.py create → backend restart → verify | PASS H2 demo; PostgreSQL foundation UNVERIFIED |

Environment/commands/artifacts: [demo evidence](../implementation/demo-001-evidence.md). No commit yet. Source contract: [demo design](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/demo-001-auth-merchant-shipment/design.md). Original feature tasks remain unchanged.

## D1-03 PostgreSQL milestone — 2026-10-13

Historical D1-03 records below retain their execution scope. Latest architecture
and closure assessment: [D1-04 evidence](../implementation/d1-04-architecture-evidence.md).

Demo-001 baseline was merged in 08c0c34 before this work. DEC-26 approved for this scope; current branch changes uncommitted. Original AC remain intact. [Execution evidence](../implementation/d1-03-postgresql-evidence.md).

| Trace / test ID | Executable evidence | Status / scope |
|---|---|---|
| REQ-001-02; TEST-001-INT-PG-01 | Migration job cold-start; PostgresFoundationTests.nineSchemasAndTablesBelongToOwner / actualPostgresAndSeparateMigrationPrincipal | PASS nine schemas/role separation on PG18; only approved demo tables |
| REQ-001-02; AC-001-02 subset; TEST-001-INT-PG-02 | validateAndRerunPreserveDataAndChecksums; versionOneToTwoUpgradePreservesExistingTechnicalData | PASS checksum/validate/rerun/V1→V2 technical-data upgrade; full P0 upgrade not claimed |
| REQ-001-02; TEST-001-INT-PG-03 | runtimeCannotDdlAssumeOwnerOrReadHistory; eventsAndReceiptsCannotBeChangedByRuntime | PASS runtime no DDL/history/owner and event/receipt immutability |
| BR-01/02; DEMO-01/02/03 | DemoAuthenticationTests (7), DemoShipmentTests (6) on PostgreSQL test DB | PASS demo auth/ownership/guards/conflicts/admin; P0 feature gates stay open |
| BR-02; TEST-001-CONC-PG-01 | concurrentCreateHasOneEffect; concurrentCancelHasOneEventAndReceipt | PASS one effect/event/receipt under two concurrent requests |
| Local ACID; TEST-001-INT-PG-04 | failedForeignKeyRollsBackWholeTransaction | PASS invalid FK rolls back earlier write on PostgreSQL |
| DEMO-05; AC-001-02 restart subset; TEST-001-E2E-PG-01 | smoke-demo.py create/verify --database postgres + container/backend restart + direct SQL | PASS named-volume persistence, same shipment/timestamp/event/receipt |
| DEMO-04; TEST-001-E2E-PG-02 | Web typecheck/build + three Edge Playwright tests before/after restart | PASS actual PostgreSQL APIs/render/negative/retry |
| Existing H2 demo compatibility | 14 original tests; original H2 runtime/proof at 8082 | PASS unchanged applied V1 and original persistent shipment |
| REQ-001-03; AC-001-03; CI; clean-machine AC-001-05 | No execution in the D1-03 slice; local architecture subsequently verified in D1-04 below | CI/reproduction UNVERIFIED; D1-03 PARTIAL, feature 001 not DONE |

## D1-04 — Architecture verification, 2026-10-13/14

Clean merged baseline `ccafeb4c339ffdfeb23181c245440b61176c2c31`; branch
`feature/d1-04-architecture-verification`, uncommitted changes. User-approved
minimal trusted actor and ArchUnit integration: [ADR-0004](../architecture/decisions/ADR-0004-architecture-verification.md).
[Actual scopes, commands, fixtures and reports](../implementation/d1-04-architecture-evidence.md).
Original REQ/AC and unchecked full-feature tasks are unchanged.

| Trace / test ID | Executable test/evidence | Status / limit |
|---|---|---|
| REQ-001-03; AC-001-03 local subset; TEST-001-ARCH-01 | productionScopeIsRealAndExcludesNegativeFixtures, packagesMatchApprovedModuleStructure, modulesOnlyUsePublicApis | PASS 37 real classes/four packages; six missing business modules N/A, not verified |
| REQ-001-03; EC-001-03; TEST-001-ARCH-02 | financeCannotUseOrderInternalRepository: same MODULE_BOUNDARIES evaluate + check throws AssertionError | PASS forbidden finance→Orders repository detected, exact dependency in failure report; no violation in production |
| DDD ownership; TEST-001-ARCH-03 | publicApisDoNotLeakInternals, modulesFollowApprovedDependencyDirection + API/direction fixtures | PASS approved collaborators only; no Orders AccountView/broad Identity API or domain actor dependence |
| Modular monolith; TEST-001-ARCH-04 | moduleGraphHasNoCycles + moduleCycleIsDetected | PASS real graph acyclic; isolated finance/pricing cycle detected |
| Selective Clean Architecture; TEST-001-ARCH-05 | domain/application/web/infrastructure direction tests + matching negative fixtures; controllersDoNotOwnTransactions | PASS nonempty actual layer scopes and wrong-direction/controller-transaction detection |
| Trusted principal; BR-01; TEST-001-SEC-01 | actorMerchantOwnershipIsRecheckedFromDatabase; existing live-role/tampered/expired/disabled/forged-owner tests | PASS H2 and real PG; existing token uses DB-derived merchant scope, old owner refused |
| REQ-001-05; AC-001-04 demo subset; TEST-001-SEC-02 | credentialsAndBearerTokenDoNotAppearInApplicationLogs; signingConfigurationFailsFastWhenMissingOrWeak; bounded Git-visible/artifact audit | PASS tested credentials/log/config/artifact scope; not a full history/provider/P0 security audit |
| D1-03/Demo-001 regression; TEST-001-REG-01 | Final Maven H2 and PostgreSQL verify, browser/typecheck/build | PASS H2 40 executed/eight PG-only skip; PG 48/no skip; three Edge tests; unchanged V1/V2/Compose/business semantics |
| REQ-001-03/AC-001-03 CI requirement; AC-001-01/05 | No executable GitHub workflow or independent clean-runner execution | UNVERIFIED; local tests do not close CI/reproducibility/full feature 001 |

D1-04 local verification satisfies the approved execution checklist; **propose DONE**.
D1-03 DB milestone is complete locally; overall D1-03 stays PARTIAL due to documented
environment/reproducibility prerequisites. No implicit DEFERRED or AC reduction.

## D1-05 — CI gate, 2026-10-14

Latest baseline `develop/2c609c42863505d0e28400eaa26f36c72b062769`, clean and
remote-matched; D1-03/04 merged. User confirms D1-04 reviewer closure; approved
local D1-04 task is DONE, with earlier execution scope preserved above.
Current branch `feature/d1-05-ci-verification`, HEAD unchanged, no publish.
[Evidence/commands/hashes](../implementation/d1-05-ci-evidence.md),
[workflow](../../.github/workflows/backend-verification.yml),
[operations](ci-verification.md). Original feature REQ/AC are unchanged.

| Trace / test ID | Evidence | Current status / limit |
|---|---|---|
| REQ-001-03, EC-001-03; TEST-001-CI-ARCH-01 | Clean Linux Wrapper architecture verify: 11 production/scope + 12 isolated fixture tests | PASS local 23/no skips; 37 classes/four implemented groups; missing six business modules N/A |
| AC-001-03; TEST-001-CI-NEG-01 | Same production MODULE_BOUNDARIES detects Finance→Orders repository; fixture asserts detail/throw; cycle/direction controls execute | PASS detection locally; actual remote red-PR/enforcement UNVERIFIED |
| REQ-001-03; TEST-001-CI-DISC-01 | 14 report-guard tests plus actual Surefire reports | PASS missing/zero/skipped/duplicate/malformed/count mismatch/nonzero Maven/conflicting PG failure+skip fail closed; known parameter-name alias covered |
| REQ-001-01 / EC-001-04 backend subset; TEST-001-CI-REG-01 | Uncached Linux Wrapper default/H2 clean verify | PASS 48 discovered/40 executed/eight named PG-only conditional skips; not full PostgreSQL or web/mobile verification |
| REQ-001-02 / AC-001-02 subset; TEST-001-CI-PG-01 | Fresh pinned PG18 tmpfs container, isolated DB/upgrade DB/roles; existing V1/V2 suite | PASS local 48/zero skip; ownership/permission, migration validate/rerun/upgrade, rollback/concurrency. Restart/persistence remain original D1-03 evidence |
| REQ-001-05, EC-001-05 / AC-001-04 evidence subset; TEST-001-CI-SEC-01 | Public artifact allowlist, synthetic secret stripping test, generated PG password log/artifact audit | PASS bounded tested outputs; no real repo credentials or raw diagnostic upload, no full-history/provider audit claim |
| REQ-001-03 / AC-001-03 actual CI; TEST-001-CI-REMOTE-01 | Workflow PR→develop/push develop, actionlint/ShellCheck and SHA provenance | Configuration PASS / READY FOR REMOTE VERIFICATION; no Actions run URL/tested remote SHA, required-check settings UNVERIFIED |
| AC-001-01/05 full cold-start/reproducibility | Local fresh Linux backend only | PARTIAL; full web/mobile/Redis/RabbitMQ/health and independent developer onboarding not verified |

D1-03 local DB milestone remains PASS, overall task PARTIAL for D1-02/full
onboarding prerequisites. D1-04 approved local task DONE; D1-05 overall PARTIAL
until real hosted runner execution and required-check enforcement. A successful
fixture test proves detection, not that a deliberately violating remote PR has
been blocked. No production violation, acceptance change or implicit deferral.

## V3 business reconciliation — planning only, 2026-10-26

[371 BC](../reconciliation/v3/capability-crosswalk.csv), [legacy IDs](../reconciliation/v3/legacy-crosswalk.csv), [roadmap](../implementation/roadmap-v3.md), [validation](../reconciliation/v3/validation.md). Mapping PROPOSED, target test IDs là kế hoạch. Không thay REQ/AC acceptance/auto VERIFIED. Feature001/D1-08/Day1 PARTIAL; T-002-05/06 PARTIAL; Feature002/AC-002-01..05 NOT ACCEPTED; GRANT_MUTATION_FUNCTIONALITY_LIMITED. Sáu Foundation files gốc nguyên vẹn; append chỉ worktree mới từ origin/develop.


## Canonical V3 rebuild — target traceability, not runtime acceptance

[371 BC](../reconciliation/v3/capability-crosswalk.csv) → canonical003–030 per-BC REQ/AC/DES/T-BC tasks;002 target delta separate,001/002 actual statuses preserved. [112 A/B coverage](../portal/group-ab-coverage.csv) provides UI/API behavior/data owner/permission/dependencies/planned tests/status/gap; [23 supplemental requirements](../portal/supplemental-requirements.csv) close Owner portal scope beyond old BC labels; [J-AB-01..10](../portal/journeys.csv) → [product gates](../portal/group-ab-acceptance.md). All target evidence PLANNED_NOT_EXECUTED. History preserved in retirement/legacy crosswalk/promotion-history; no current runtime PASS inferred from old ID match or moving folders.

## Spec003 controlled decisions and candidate readiness — 2026-10-27

[Owner six decisions](../decisions/spec003-six-decisions.md) → [exact13 CORE+DENY045 coverage](../../specs/003-sender-merchant-onboarding/contracts/coverage.csv) → reviewed77 operations/55 HTTP+3 dependency schemas, business rules, data ownership, frontend routes, per-BC layer tasks and declared security/concurrency/fault scenarios. [DoR](../../specs/003-sender-merchant-onboarding/readiness.md) records completed conditional technical review, SPEC003_READY_FOR_OWNER_IMPLEMENTATION_AUTHORIZATION and the still-pending single production authorization. REQ-AB-ENTRY/CONTEXT mapped in003 tasks; legacy pickup consumer obligation stays004 command-owned. All business/runtime evidence remains PLANNED_NOT_EXECUTED; no prior Foundation/Identity acceptance evidence changed.


## Spec003 authorized implementation — customer admission kernel,2026-10-27

[Full Owner authorization and execution record](../../specs/003-sender-merchant-onboarding/implementation.md): all T003-01..12 authorized; current T003-01/02 IN_PROGRESS. Customer purpose storage and exact verified-email eligibility, owned current-subject transaction with final request/deadline checks and post-commit meaningful activity implemented. Existing SYSTEM defaults/username/session domain and V1–V6 preserved.

Actual local `mvnw -o -B ... clean verify`: H2 report527 discovered/510 PASS/17 policy skips/0 failure/error; new27 customer session/admission unit cases and original regressions included. Focused Architecture23 PASS including negative fixtures. Twelve new PG migration/customer cases authored and exact inventory extended; PG runtime and current PR CI pending, no older run substituted. No customer enrollment/HTTP/browser/full journey acceptance claimed. All61 business scenarios remain PLANNED_NOT_EXECUTED until complete runtime evidence. Source manifest explicitly scopes implementation changes; `validate.py --implementation` retains canonical371-BC gates and immutable migrations/contracts/runtime cleanup/report collector protection.

### Spec003 kernel CI and enrollment application increment

Kernel source5a10187 / integrationd02157c verified [CI40522928949](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/40522928949): Architecture23 PASS, H2510 PASS/17 expected skips, PG18 797 PASS/5 expected skips,0 failure/error; exact checkout, artifact digests and owned cleanup in [receipt](../../specs/003-sender-merchant-onboarding/evidence/customer-kernel-ci.json). Earlier83ce24f PG failure retained in execution record, not reported PASS.

BC134/T003-01/02/03: pending enrollment,24h proof/resend/single-use atomic verified personal account, encrypted recipient+proof delivery intent, uniform/keyed receipts and no public grants implemented at application/JDBC boundary. Forward V8 only; prior migrations unchanged. Local H2 build550 discovered/533 PASS/17 expected skips;23 new domain/crypto cases included. Eleven new PG cases authored pending current CI. HTTP admission/durable quota, actual SMTP, recovery/profile/Merchant/UI/browser and all61 full behavioral scenarios remain pending; T003-01..12 are not marked DONE or ACCEPTED.

Enrollment source3b1677f / integration719279d: [CI40526551675](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/40526551675) verified Architecture23/H2533/PG18 831 PASS with expected17/5 skips, no failures/errors; [exact receipt](../../specs/003-sender-merchant-onboarding/evidence/customer-enrollment-ci.json). The previous63c6a14 overall PG FAIL remains recorded, not silently rewritten.

BC134/IAM-CUSTOMER-01/S003-DELIVERY T003-01/02/03/11: actual customer HTTPS/Origin/CSRF Spring chain, purpose-disjoint RS256/cookies/quotas and real configured SMTP/fenced delivery worker implemented. Local H2 build587 discovered/570 PASS/17 expected skips; real loopback SMTP/TLS9 and HTTP negatives15 included, report/privacy130 PASS. Thirteen new PG cases are authored pending current revision CI; [execution record](../../specs/003-sender-merchant-onboarding/implementation.md) and [sandbox runbook](../runbooks/customer-onboarding-sandbox.md) distinguish supported enrollment/session delivery from remaining full Spec003 and browser gates. No full behavioral scenario is marked PASS solely from these component cases.

HTTP/SMTP sourceb113464 / integration6bf7ef2: [CI40534890983](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/40534890983) verified Architecture23/H2570/PG18 881 PASS,17/5 expected skips,0 failures/errors; [receipt](../../specs/003-sender-merchant-onboarding/evidence/customer-http-delivery-ci.json). Current Spring customer+SYSTEM chain/SMTP/session and all13 PG increment cases have actual evidence, distinct from still-pending browser acceptance.

BC134/S003-RECOVERY/S003-PROOF-REPLAY: version-bound15min recovery, exact verified destination, uniform202, atomic password/version/session invalidation, HMAC-rechecked recipient evidence, V10 purpose-scoped receipts and CSRF-rotation replay implemented. Local clean H2 599 discovered/582 PASS/17 expected skips,12 additional unit/HTTP cases included; report/privacy130 PASS. Twelve new PG cases authored pending current CI. Privileged invitations/grants/contact remain unchanged. Full61 behavioral scenarios and complete Spec003 remain pending full runtime/browser/business evidence.

BC135/S003-PROFILE/S003-PROFILE-INJECTION - independent Merchant-owned personal profile and public workflow GET/PUT implemented with current Identity self-admission, mandatory versions/keyed original-response receipts, immutable profile history and redacted atomic audit. No organization/member or security-contact authority in profile input. V11 forward migration only. Actual local clean backend595 PASS/17 expected skips, Architecture23 included;13 new unit cases PASS. Ten new PG18 HTTP/race/migration cases authored/compiled pending current CI; profile browser and sensitive-contact operations remain. Completed internal unit/local tasks checked in [task checklist](../../specs/003-sender-merchant-onboarding/tasks.md), without promoting full T003-04/Spec003 acceptance.

Profile sourceede1e50 / integrationab498d6: verified [CI40622633558](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/40622633558) Architecture23/H2595/PG18 928 PASS,17/5 expected skips,0 failures/errors; [receipt](../../specs/003-sender-merchant-onboarding/evidence/customer-profile-ci.json). Ten new profile/V11 cases and recovery population correction now have runtime evidence and their internal task checkboxes are DONE. Additional receipt-lookup/Customer UI increment is tracked separately; no full003/browser/BC acceptance inferred.

BC134/IAM-CUSTOMER-01/T003-03 - reviewed current-self password reauthentication implemented with durable existing customer budgets, session/authVersion-bound15min reference, V12 immutable keyed receipts, no idle extension or SYSTEM authority. Identity public consumption joins current admission; final earliest-proof-deadline check protects long business transactions. Nine new unit cases plus one admission deadline case PASS in clean backend606 PASS/17 expected skips; H2 report guard PASS. Five PG/HTTP and two migration/privilege cases remain pending current integration CI. [Execution/task record](../../specs/003-sender-merchant-onboarding/implementation.md) distinguishes completed bounded unit gate from incomplete sensitive-contact/link and full Spec003 acceptance.

BC133/PRIVACY-01/T003-04 - Owner-approved private filesystem quarantine byte adapter implemented;10 real Windows filesystem component tests PASS (focused21 including architecture11). Strict owner permissions, outside-web-root/server UUID naming, exact5MiB boundary, bounded digest reads and owned failure cleanup verified. POSIX link tests await Linux CI. Scanner/parser/application scope/quota/submitted immutability and full upload/download runtime gates remain open; no CLEAN or complete BC133 acceptance.

BC133/T003-04 - applicant application draft aggregate, public owner API, strict HTTP adapters and additive V14 authored. Ten actual unit cases PASS in focused44; no organization/Owner authority or submission success. BC032/T003-03: nine Owner-consent unit cases PASS with V13 pending PG. Implementation follows Owner acceleration directive7a138b96: focused development checks, early FE and real journey verification, full mandatory CI at integration checkpoint; full003 remains IN_PROGRESS/NOT_ACCEPTED.

## Owner-directed public website and customer entry, 2026-10-29

BC132/public website UI and Customer Auth entry: DONE for the reviewed increment on source 30893ade3628d55c99f3a312a8e5c296b3895234. Public pages, responsive navigation, honest utility placeholders, original hero illustration, auth visual shell, registration with unverified E.164 phone contact (forward V15), verification, login/session/logout and recovery reuse existing Identity. Registration confirmation stays client-only; phone grants no login/recovery/role authority. [CI 40837207925](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/40837207925) on exact source: Architecture PASS; H2 639/639 executed PASS, 17 policy skips; PostgreSQL18 991/991 executed PASS, 5 policy skips; zero failures/errors. Its integration revision 1b6be1518d79e59e78761617dc187cb5ea17acc9 records REAL_HTTPS_POSTGRES18_SMTP_BROWSER 9/9 PASS with CLEANUP PASS. Local frontend unit 40/40, customer UI fixture 9/9, contract validator 530/530 and local/S3-mock media 2/2 PASS. Local PG18 Task C was blocked before tests by missing Docker, so CI supplies the PG/browser evidence. `/merchant` remains PENDING for positive ACTIVE membership/organization-context shell; the route denies private access. Tracking, quote, coverage and stations remain explicit pending utilities. Owner-approved legal policy text and live S3 credentials/bucket are unavailable, so policy pages and live S3 evidence remain PENDING. This increment does not claim full Spec003 acceptance. See [sandbox runbook](../runbooks/customer-onboarding-sandbox.md).

## Owner-directed local S3/Gmail runtime — 2026-10-30 checkpoint

The historical BC132 paragraph above describes its exact earlier revision. In this new unmerged workspace: the backend AWS SDK probe has actually uploaded/read/validated private access/removed only a synthetic `dev-smoke/` object, and the fixed original SVG was uploaded to the private development bucket and read back by `S3PublicMediaStore` with matching SHA-256. The existing PostgreSQL18.6 container was reused, Flyway migration profile succeeded, backend HTTPS+PG18+S3 media readiness passed in a local test-transport smoke, and Vite HTTPS/CA validation passed. Focused SMTP/S3 tests and frontend typecheck/build passed. **Gmail live delivery, Owner browser journey and trusted browser certificate remain pending** because the Owner has not yet stored the App Password/trusted the self-signed certificate. The private evidence provider remains the approved filesystem sandbox; no S3 business upload/metadata flow or positive Merchant membership is claimed. See the local launcher procedure in [customer onboarding sandbox runbook](../runbooks/customer-onboarding-sandbox.md).

## Owner-directed customer entry and OTP amendment — 2026-10-30 working tree

IAM-CUSTOMER-01 enrollment now uses the Owner-approved six-digit OTP/120-second amendment; V16 preserves already-issued 24-hour links and keeps account creation atomic after verification. New registration accepts a domestic Vietnamese mobile number and stores its canonical unverified `+84` contact; phone login/recovery remains unavailable. Recovery still uses the 15-minute email link. The E-Logistics branded login/register layouts follow the supplied compact visual reference. Local frontend typecheck/lint/customer build, 41/41 unit cases and 10/10 isolated UI cases PASS. Backend H2 and Architecture Maven commands exit 0; PostgreSQL18 Testcontainers Identity 282/282, migration 45/45 and container safety 7/7 PASS, with real HTTPS/PostgreSQL/loopback SMTP browser 9/9 PASS. The broader local PostgreSQL command exits 1 because 30 Demo/Health context tests lack `PG_TEST_DB_URL`; it is not reported as full-suite PASS. Contract-only validator 530/530 PASS. [CI 41015191920](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/41015191920) on exact source `0dfd4a4e641a0c3d19f1c905b96f1e5b392bf9ae`: Architecture and H2 PASS; PostgreSQL18 993/993 executed PASS, 5 policy skips, zero failures/errors; real HTTPS/PostgreSQL/test-SMTP browser 9/9 PASS. Local launcher applied V16 and reported `LOCAL_FULL_STACK_HTTP_READY` using the existing trusted certificate, PostgreSQL18.6 and configured Gmail transport. On 2026-10-30 the Owner reported receiving a live Gmail OTP, successful login and password recovery through the emailed link. An aggregate, PII-free local PostgreSQL check found one enrollment delivery `DELIVERED`, its proof/enrollment `CONSUMED` within 58 seconds, one matching account created, and one recovery delivery `DELIVERED` with its proof `CONSUMED`. **Live Gmail registration and recovery delivery: DONE for this Owner-controlled local test.** Old-password denial and all remaining full-journey checks are not asserted from this evidence. Full Spec003 acceptance is not inferred.

## Owner-directed movapost. immediate OTP entry — 2026-10-30

The later Owner amendment changes new recovery delivery to six-digit/120-second OTP and immediately opens the OTP screen after registration/recovery requests. Recovery verifies the code before the password screen; its domain-separated in-memory reset capability retains the original OTP deadline and final atomic consumption/session invalidation. Uniform request responses, five-guess OTP quotas, resend revocation and legacy-link compatibility remain. V17 is forward-only; the new backend rejects V16-only startup. movapost. replaces public/account display branding with blue/white/orange, a wordmark and an original SVG; unavailable logistics utilities and legal policies remain explicit. Navigation/button/scroll motion supports reduced-motion preferences.

Observed working-tree evidence: frontend typecheck/lint/customer build PASS; unit41/41 and isolated UI13/13 PASS, then four affected visual/resend cases PASS after the final style/interaction changes; desktop/mobile/OTP screenshots inspected. Focused backend54/54 PASS. Initial PostgreSQL run334 had eight fixture/assertion failures (old request ID, six migration-count assertions, and an intentionally conflicting live-proof insert), not a full-suite PASS; all real HTTP/browser recovery cases passed, with real HTTPS/PostgreSQL18/test-SMTP browser9/9 and cleanup PASS. Corrected assertions passed a focused enrollment case and migration45/45; the final V17 startup-guard/checksum migration45/45 rerun also PASS. Contract schema/mutation validator PASS for78 operations/57 wire schemas; documentation100/100 and CI report-policy/privacy130/130 PASS. Required current-revision CI remains pending until linked. The earlier Owner live Gmail result above predates the changed recovery OTP/template and does not establish live verification of this increment. No full Spec003, Merchant-positive or legal-policy acceptance is inferred.

Final implementation source `1ccf508fa6d2576c2c5e2854883c8a9d20b14087`: [CI41073130099](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/41073130099) completed SUCCESS for Architecture23/23, H2641/641 executed (17 policy skips), PostgreSQL18993/993 executed (5 policy skips), zero failures/errors. Its integration `1c8fb535473a2cbdff7ce2f82fa5bfaf7a726e21` records real HTTPS/PostgreSQL18/test-SMTP browser9/9 PASS and CLEANUP PASS. This supersedes the pending-CI sentence for that exact implementation source. Existing Windows PostgreSQL18.6 was upgraded through the migration principal to V17; backend/frontend HTTPS startup and subsequent launcher status both returned `LOCAL_FULL_STACK_HTTP_READY`. The four bounded MOVAPOST tasks are DONE for their stated automated/UI scope. PR35 remains Draft/unmerged; changed-flow live Gmail and approved legal-policy text remain pending.

Owner later confirmed both new OTP/Gmail journeys succeeded; aggregate local DB checks found enrollment and recovery delivery `DELIVERED` and proofs `CONSUMED` within120s. Final documentation HEAD4aafa77 passed all required CI41074816179. This live Owner checkpoint is recorded in PR35 and supersedes the preceding changed-flow Gmail pending status; legal-policy acceptance remains pending.

The subsequent Owner-requested success-navigation increment changes frontend presentation only: header label `ĐĂNG NHẬP / ĐĂNG KÝ`, automatic replace-navigation to login after a confirmed enrollment/reset, and a top-center welcome/success popup with polite status announcement, manual dismissal and10s expiry. No popup or redirect occurs for an accepted-but-unverified registration, pending response, invalid proof or uncertain reset outcome. The exact-key retry still waits for confirmed success. Typecheck/lint/customer build and15/15 isolated UI cases PASS; desktop/mobile layout and popup placement inspected. Real-browser assertions were updated to require automatic redirects with the existing real backend/SMTP fixture; exact-revision PR CI is recorded separately. No API, security, database or migration change is part of this increment.


## Owner-directed Personal banner removal ? 2026-11-03

DONE for this bounded UI-only change: remove the shared Local/Capstone Pilot banner from Personal create/edit, draft list/detail, booked Shipment list/detail, lookup and billing pages. Remove its unused component/import/wrapper and desktop/mobile CSS; no replacement global environment banner or badge. Business-specific UNPAID, unsupported-route/coverage and validation messages remain. Backend guards, SIM data, API/business behavior, migrations and printable Shipping Label/document simulation identity are unchanged.

Observed local gates: `npm.cmd --prefix app/frontend/web run typecheck`, `run lint` and `run build` PASS. `run test:customer-ui -- pilot-ui.spec.ts` PASS 4/4 (its web server also runs `build:customer`): eight routes at both 1280px and 390px have no banner or horizontal overflow; UNPAID remains visible; original unknown-booking recovery and quote-expiry denial cases PASS. The new regression first failed against the original banner as expected. Desktop/mobile synthetic screenshots inspected. `python -B docs/reconciliation/v3/validate.py --implementation` and whitespace checks PASS. UI fixture results are not real PostgreSQL/full-stack acceptance or hosted CI evidence. No backend/database test rerun is needed for deletion-only presentation changes; no production or Milestone C capability is opened.


## Owner-approved Personal Analytics V1 ? 2026-11-03

L028/REQ-012-04/REQ-AB-PERSONAL-DASH and BC143/147: approved bounded [metric and read contract](../implementation/personal-analytics-contract.md), [OpenAPI](../../contracts/openapi/personal-analytics.yaml). New read-only Orders/Finance public projections feed notifications; current CustomerAdmission self authority and LOCAL/TEST guards remain. Six exact Booking-cohort KPIs, observed status/time/service/route/Parcel/fee breakdowns and seven URL-driven Overview/drill routes use the same contributing cohort. No schema migration or shipping/payment/Carrier mutation; no Business activation, collected revenue, fake Delivery/SLA or real-data seed.

A/B audit/contract DONE; C/D/E/F VERIFIED_LOCAL for their bounded implementation, with10 aggregation,4 real PG HTTP,61 frontend unit and47 initial UI tests PASS; final focused refinements and hosted CI are recorded in the PR. Source/money/ownership/date/empty/denominator/production denial and session-generation checks are explicit. Real HTTPS/PG18/browser receipt reached13-case PASS/CLEANUP, but its local parent Maven run remains incomplete on Docker ownership inspection with Windows C full. No full local E2E process/cleanup PASS inferred. G required exact-revision CI/PR is pending at this source checkpoint. Full L028, Personal, Delivery/Return/Support/Finance lifecycle and Business acceptance remain unclaimed.

## Owner-directed Customer Portal visual refresh — 2026-11-03

Scope: presentation of the existing Personal workspace and shared customer typography,
based on Owner's supplied dashboard reference. Branch
`feature/argopost-customer-portal-ui` preserves the unmerged PR41 Analytics dependency
at `e7de0c50157913b19da1d8ef4cf0e04709ce5ac6`; it does not assume PR41 is in develop.

- [x] UI-01 — DONE: primary supplied logo in white sidebar, slim white topbar,
  current-page context, consistent system typography and Navy/Orange visual tokens.
  Remove the disabled search placeholder and redundant workspace explanation.
- [x] UI-02 — DONE: compact KPI icon cards, separate chart/table regions and
  collapsible advanced filters; URL-driven cohort/drill/search/page behavior retained.
  Remove the repeated future-capability paragraph; unavailable metrics remain absent.
- [x] UI-03 — DONE: consistent card/form/control spacing for addresses, shipment
  preparation, management, lookup, billing, profile, security and application pages.
  Combine Shipment search/status controls; retain UNPAID, raw-contact identity,
  validation, uncertainty handling, deferred capabilities and printable label policy.
- [x] UI-04 — DONE locally: typecheck, lint, default/customer production builds,
  61 frontend units, the 50-case Customer UI regression and one additional 30-view
  layout case (10 Personal routes at 1440/768/390) PASS. After consolidating Analytics
  responsive CSS, its 10-case focused regression also PASS. Desktop/mobile synthetic
  screenshots inspected for Overview, address book, profile and shipment preparation.
  Screenshots/fixtures are isolated UI evidence, not real API/PostgreSQL acceptance.
  Source/contract manifest validator and whitespace checks PASS. Final three-viewport
  Analytics layout recheck PASS; HTTPS Vite serves the new stylesheet with the
  existing trusted certificate and HTTP 200.

No backend, API contract, permission, data, migration or environment guard changes.
No new provider/font dependency, worktree, commit, push or merge in this UI checkpoint.
Local launcher status observed `LOCAL_FULL_STACK_HTTP_READY`; no new live Gmail,
AWS or database acceptance is inferred. Required hosted CI for this uncommitted
visual diff remains unrun; earlier PR41 CI is not evidence for these edits.

## Owner-directed domestic order entry — 2026-11-03

REQ-AB-SHIPPING-FACTS/BC139/140/160/181 and BR01/02/10–13/19: presentation refresh
and existing-flow orchestration under the Owner screen-reference request; see
[preparation contract](../implementation/personal-shipping-drafts-contract.md)
and [current shipping checkpoint/gaps](../implementation/shipping-personal-v1.md).

- [x] CE-01 — DONE: inspect contracts/approved policy and preserve the existing
  uncommitted Portal diff in ignored SHA-256 checkpoint archive before edits.
- [x] CE-02 — DONE: domestic two-column entry, contact snapshots/address reuse,
  multi-Parcel cm/mm conversion, exact fact totals, notes, payer and sticky summary.
- [x] CE-03 — DONE: persist then review/quote using existing APIs; preserve legacy
  save/detail, version/idempotency/receipt recovery and unknown-booking edit lock.
- [x] CE-04 — DONE for local scope:65 units,55 UI cases and13 real HTTPS/PG18/test-SMTP
  browser cases PASS, with focused cleanup/privacy PASS. No full backend regression,
  hosted CI, production service or real Gmail/AWS acceptance inferred.
  Typecheck/lint/default and Customer builds, source/contract manifest validator and
  whitespace checks PASS. Final mobile action-bar8-case recheck PASS; localhost
  launcher remains READY and serves the new entry/helper over validated HTTPS.

No production Backend, migration, security gate, SIM dataset or tariff changed.
No worktree, source discard, automatic commit/push or merge. Existing Portal WIP
and unmerged PR41 dependency remain preserved on the current feature branch.

## Owner-approved Personal Management workspace — 2026-11-03

Owner approved the exact read extension in
[Personal Management contract](../implementation/personal-management-contract.md).
Maps BC139/140/143/147/160/181 and REQ-AB-SHIPPING-FACTS/PERSONAL-DASH; canonical
Carrier/Finance transitions are unchanged. PM01–PM05 DONE locally; PM06 VERIFIED_LOCAL.

Read-only local audit found0 Customer Draft/Shipment/Quote/Parcel/UNPAID/tracking
records; all owners therefore legitimately see an empty Shipment list. Configuration
seed is distinct:3 SIM areas,4 approved routes and1 tariff; Flyway V21 preserved.
No demo seed or unauthorized Staff grant executed. Existing18 WIP paths archived
with fingerprints before management edits; no worktree/reset/discard.

New additive GET mode `view=management` leaves legacy requests/responses intact.
Orders captures owner/date/search/recipient/service/route/payment/sort/status KPI
and page identity in one materialized SQL cohort, then hydrates bounded immutable
snapshots. Workflow checks Finance owner/quote/amount/currency/UNPAID bindings.
No second financial analytics engine, cross-module internal dependency, schema
change or mutation. New selector/duplicate/foreign/Production denial tests remain
mandatory in the report inventory (Identity326, PG1071 expected after two new cases).

Quản lý groups Shipment, action-required and Fees Analytics. Nine categories share
existing resources; unsupported Carrier/Return/Cancel/Support categories expose
dependencies rather than fake rows/zero metrics or unsupported actions. Fee view
reuses accepted Analytics; documents deep-link to the existing private Shipment tab.
Keyboard collapse, deep links, URL/Back/Forward and responsive scroll table verified.

Observed local gates:2 focused PG tests,68 unit tests,63 UI cases and13 actual
HTTPS/PostgreSQL18/test-SMTP browser cases PASS. Source/contract validator and
whitespace checks PASS. Report-policy initially had6 stale-count assertions; the
exact affected6 now PASS after inventory update, and all130 remain required in CI.
Do not claim a full local PG/H2/report-policy rerun or hosted CI before that evidence.
Commit/PR and exact required CI closure are recorded in the PR/final checkpoint.


## Owner premium Personal Dashboard refinement — 2026-11-03

Authority661f6fab-d341-4d74-b338-1016f35deb53; presentation amendment in
[Personal Analytics contract](../implementation/personal-analytics-contract.md).
Reuses L028/REQ-012-04/REQ-AB-PERSONAL-DASH/BC143/147 and the same authenticated
read transport, exact VND/metrics and captured source cohort. Main Overview now
prioritizes four KPIs, real volume/status charts and at most five source records.
Six metrics and all route/weight/service/fee/source controls remain in deep dive.
No repeated empty charts or null-comparison copy; unavailable still has no counters.
7/30/90 presets and dd/MM/yyyy custom dates preserve existing query semantics;
URL/Back/Forward, keyboard focus, Escape tooltips and responsive tables tested.
Shared normal-flow header replaces the fixed overlap; sidebar remains scrollable.

Observed local gates: typecheck/lint,68 frontend units, default/Customer builds,
75 Customer UI regressions PASS, including9 synthetic empty/few/many visual cases
at1440/768/390. Final custom-date negative case additionally PASS (invalid31/02
never changes URL or submits an invalid query). Source validator errors[] and
semantic ownership CONSISTENT. First new empty-CTA assertion counted the persistent
sidebar navigation too; scoped to the Dashboard, preserving both usable links.
No Backend/client DTO/OpenAPI/migration/provider/security/policy changes or runtime
data seed. Real API/HTTPS/PostgreSQL/browser acceptance and required CI are tracked
on this refinement PR's exact source/integration revision; not inferred from PR42.

## Owner Personal navigation polish — 2026-11-03

UI-only follow-up after PR43: remove duplicate sidebar Account group and left
header context; retain Profile/Security/Merchant application links in the header.
Rename Management to Quản lý. Replace native controlled-details/onToggle and
pathname remount with a stable button disclosure, aria-expanded/aria-controls,
explicit hidden items and Escape/keyboard behavior. Initial deep links within
Management expand it; manual expansion/collapse persists across internal routes.
No route, authority, API, Backend, migration or business policy changes.
Regression covers repeated clicks, Enter/Space/Escape, route persistence,
desktop/mobile visibility and the header account destinations. Source tests that
previously navigated Profile in the sidebar now use its real header link.

Local verification DONE:77/77 Customer UI cases,68/68 frontend units, typecheck,
lint, default and Customer builds PASS; source validator errors[]/CONSISTENT and
whitespace check PASS. Visual desktop/mobile fixtures reviewed. Initial two test
locator failures were specific to the moved workspace popover and a mismatched
synthetic display name; corrected click target/name, then full77-case run PASS.
This is local UI evidence, not a new hosted CI or Backend acceptance claim.

Owner follow-up: Management now shares the exact sidebar typography rule rather
than losing font-size/weight to the shared button font shorthand. Workspace
chooser aligns with the trigger's left edge, remains within the viewport and
uses two compact rows: current Personal and disabled gray Business with
Chưa kích hoạt. No Business link/handler/activation or authority is created;
Merchant application remains reachable from the separate account menu.
Disabled-row pointer interaction retains focus without closing the chooser;
Escape, outside focus/click, scroll and resize close it appropriately.
Four synthetic geometry/noninteraction cases cover1440/768/390/360; exact computed
menu font properties are compared in desktop/mobile navigation tests.
Final81-case full Customer UI regression PASS. Two existing broad locators were
made precise (h1 vs breakdown h2; completed recovery popup after login redirect);
no Analytics or Identity runtime logic changed. Screenshot fixtures are synthetic.

Publication checkpoint05/11/2026:Owner explicitly authorizes commit, push and merge
after repository gates. Preserve all9 pending paths in ignored fingerprinted
checkpoint before edits. Real-browser Profile/Merchant navigation now uses header
links; revoked secondary session still must deny direct protected Profile access.
No runtime permission/business/migration change. Current CI and actual merge SHA
are recorded on the integration PR, not inferred from earlier UI/PR43 evidence.


## Personal Overview completion — Owner direction, 2026-11-09

Bounded presentation/drill-through delivery LOCAL DONE under the accepted
PERSONAL_ANALYTICS_1 contract and [checkpoint](../implementation/personal-overview-checkpoint.md).
Four priority KPIs plus Parcel/fee summaries share the authoritative read cohort;
Overview → Breakdown → contributing Shipments → existing private detail/label.
Router state restores the exact source Overview/report; individual active filters
are visible/removable, route pair removal is atomic, empty pages recover to page0,
fee chart routes to Fees and date presets include Today with local range validation.
Status and route/service money inconsistencies fail closed at the client decoder.
Unsupported Carrier/Exception/Paid/COD/Support/notifications remain dependency-bound,
not fake zeros, payment success or fabricated customer alerts. No API/DTO/schema,
authorization, simulation isolation, immutable snapshot or Backend source change.

Final typecheck/lint,69 frontend units,87 isolated UI cases, default/Customer builds,
contract530 and implementation validator errors[]/CONSISTENT PASS. Desktop/tablet/
mobile synthetic visual review completed. Existing10 aggregation and4 real PG18
Analytics HTTP cases PASS; final actual HTTPS/PG18/test-SMTP browser13/13 PASS,
receipt PASS/CLEANUP/NONE/LOCAL_UNPUBLISHED and parent Maven browser gate exit0.
Initial missing execution identity and stale browser return-link locator were
identified rather than bypassed; final verification corrected only setup/test
navigation, retaining all business/security assertions. No new live Gmail claim.
Local original PostgreSQL18.6/Flyway and Backend/Frontend HTTPS startup READY;
no reset, database reseed or applied migration edit. Source is uncommitted on
feature/argopost-overview-completion; hosted exact-revision CI/publication pending.


### Owner Overview/report chart refinement — 2026-11-09

OV-05/06 LOCAL DONE in [Overview checkpoint](../implementation/personal-overview-checkpoint.md).
Overview is a bounded summary; Shipping Report is same-cohort breakdown/drill
without a second engine. Shared native SVG volume line/area and orange fee columns,
supported status ring and Parcel weight bars preserve exact units, time basis,
source filters/return context and private detail/label reads. Decorative arrows
removed; route direction remains. PreviousValue is aggregate comparison only,
not a fabricated prior-period series. No fee/UNPAID stacking or delivery inference.

73 units and92 full UI cases PASS; final tablet-only CSS recheck33 cases PASS.
Typecheck/lint/default+Customer builds PASS, synthetic desktop/tablet/mobile
visuals reviewed. Shell SVG sizing conflict corrected with geometry assertions;
axis dates align with point targets; huge VND/tooltip/no-fake-comparison checks pass.
Actual HTTPS/PG18/test-SMTP browser13/13 PASS, parent Maven exit0, receipt
PASS/CLEANUP/NONE/LOCAL_UNPUBLISHED; last tablet CSS separately UI-verified.
Contract530 PASS; implementation manifest adds exactly three new chart/helper/test
paths after initial undeclared-file rejection; validator errors[]/CONSISTENT.
No backend/data/migration/security-policy changes; original WIP and private evidence
preserved. Source remains uncommitted; hosted exact-revision gates/publication pending.


### Owner single Overview and direct source-list drill — 2026-11-09

OV-07/08 LOCAL DONE; supersedes the duplicated Report/dimension Dashboard UX in
previous entries. [Accepted presentation amendment](../implementation/personal-analytics-contract.md)
retains the same self-only Analytics read DTO/cohort and security definitions.
One Overview, four KPIs, one volume/fee plot, status distribution, Parcel breakdown,
five recent rows. No separate Report CTA, dimension tabs, duplicate summary cards
or sparklines. Presets/selects/grouping apply immediately; custom dates confirm once.
Canonical drills show contextual rows/filters only; legacy dimension/row-selector
bookmarks remain compatible. Zero KPI/status links cannot expand a filtered cohort.
Source page/Overview/chart measure and safe Personal alias returns survive private
detail/label navigation. Retired CSS removed and recent mobile rows use a card grid.

73 units PASS;94 distinct UI cases pass across92 full-run cases plus2 specifically
corrected/verified test cases. Final list scroll CSS checked by2 focused responsive
cases; typecheck/lint/default+Customer builds PASS. Actual HTTPS/PG18/test-SMTP
browser13/13 PASS, parent Maven exit0, receipt PASS/CLEANUP/NONE/LOCAL_UNPUBLISHED;
new row assertions preserve actual Parcel/cost evidence after duplicate KPI removal.
No data, Backend, migration, source contract fields or security-policy changes.
Original13-path WIP/checkpoints preserved. Hosted exact-revision publication remains
pending; no push/merge is inferred from local evidence.


### Owner compact / vivid Overview — 2026-11-09

OV-09/10 LOCAL DONE in [Overview checkpoint](../implementation/personal-overview-checkpoint.md).
Latest presentation amendment adds4 true metric sparklines without KPI info buttons,
compact date/status/route toolbar and bounded two-month calendar. Six main views
cover volume/confirmed fees, current status, route volume, route confirmed fees,
Parcel weights and created Parcel trend. No fabricated prior period/event/paid/COD
series. BigInt VND, accepted cohort and list-only drill/return context retained.

77 units/100 full UI cases PASS;2 final calendar visual/dismissal cases PASS at
1440/390px after test-only capture correction. Typecheck/lint/default+Customer builds
PASS. Synthetic desktop/tablet/mobile visuals reviewed. Actual HTTPS/PG18/test-SMTP
browser13/13 PASS, Maven parent exit0, PASS/CLEANUP/NONE/LOCAL_UNPUBLISHED receipt.
Contract530 PASS; implementation/source validation recorded in checkpoint.
No Backend/schema/migration/DB-data/security-policy change. Original15-path WIP
and earlier archives preserved; final snapshot remains ignored/local. No new live
Gmail verification or hosted exact-revision CI/publication claimed.


### Owner Create Shipment completion audit — 2026-11-09

CS-01–04 LOCAL DONE under [checkpoint](../implementation/create-shipment-review.md),
reusing accepted shipping preparation/Quote/Booking and bounded BR13 contracts.
Measured facts required; explicit default-contact copy including later pages;
full saved Parcel/reference/instructions review; actionable catalog preflight;
authoritative fee/actual/chargeable weight and fail-closed tariff explanation.
No new API/schema/Backend authority; no invented Pickup/COD/ETA/insurance/legal
terms/paid or Carrier event. Ordinary-goods attestation/UNPAID/current guards stay.

81 final units PASS; full105 UI PASS plus17 final affected UI PASS; typecheck/lint/
default+Customer build PASS. Synthetic desktop/mobile visuals reviewed. Actual
HTTPS/PG18/test-SMTP browser13/13 PASS, parent1/0/0/0 exit0 and safe receipt
PASS/CLEANUP/NONE/LOCAL_UNPUBLISHED. Final fee explanation followed that Browser
run and has focused unit/UI/build coverage; no redundant full-stack run claimed.
Contract530 PASS, source errors[]/CONSISTENT. Original17-path WIP retained by hash.
No migration/app-data/credential mutation or publication. Commercial dependencies
remain explicit in checkpoint; bounded core completion is not full-service acceptance.


### Owner Shipment Management completion audit —2026-11-09

SM-01–04 LOCAL DONE under [checkpoint](../implementation/shipment-management-review.md).
Existing accepted self-only management GET unchanged. Canonical WAITING filter,
empty-page context, source return/query/page/columns and URL/keyboard eight tabs
corrected. One current handling projection shared across views, exact Parcel-set
binding and no stale acceptance on failure. Customer has no Tracking/cancel/Carrier
mutation authority. Future lifecycle/Support/Finance sources remain explicitly absent.

Current-page visible-column CSV/selection and20-record private-label ZIP reuse
existing owned reads, with formula-safe cells, simulation provenance, bounded
memory, per-Shipment authorization, no partial bundle and URL disposal. No new
Backend API/schema/migration or public storage. Original25-path WIP preserved.
85 units PASS,115 distinct UI cases PASS across114 full-run plus1 corrected fixture
case; final responsive/CSV/ZIP5 cases PASS, typecheck/lint/default+Customer builds
PASS. Actual HTTPS/PG18/test-SMTP Browser13/13 PASS, parent exit0 and
PASS/CLEANUP/NONE/LOCAL_UNPUBLISHED receipt, including real CSV/ZIP. Independent
zipfile CRC/member checks PASS. Final responsive layout separately UI verified.
Contract530 PASS; implementation errors[]/CONSISTENT. No full PostgreSQL suite,
hosted exact-commit CI, live Gmail or commercial service acceptance is inferred.
No publication performed; local original DB and migrations preserved.

### Owner Shipping Reports / Fees and RF-05 —2026-11-09

RF-01–05 LOCAL DONE under [checkpoint](../implementation/shipping-reports-fees-review.md).
Owner approved additive self-only RF-05. Existing Analytics wire stays unchanged;
one captured Booking cohort supplies report/source drill, exact acceptance sample
timing and immutable chargeable weights before20-row pagination. Distinct Management
Reports regroup day/week/month/quarter/year within366 days; list-only drill returns
to the original section/group/filters. Whole-cohort aggregate CSV is PII-free.
Fees uses exact confirmed/UNPAID totals, current-page charge CSV and lazy owned
immutable Parcel/tariff details. No source-page-derived totals or fake paid/COD/
delivery/refund/overdue metrics. Unsupported workflows remain explicitly unavailable.

92 units/128 full UI PASS plus13 final affected UI PASS; typecheck/lint/default+
Customer builds PASS. H2:666 PASS/17 profile skips, report policy130 PASS.
PostgreSQL Testcontainers7+54+326=387 PASS with privacy/lifecycle audits; final
focused RF-05/real Browser parent5/5 PASS, Browser13/13 PASS and safe receipt
PASS/CLEANUP/NONE/LOCAL_UNPUBLISHED. Final submillisecond guard is focused tested;
the earlier broad runs are not represented as rerun after it. Exact commands and
resolved Docker/test-host failures are retained in checkpoint. Identity contract530
and independent RF-05 AJV/legacy compatibility PASS; source errors[]/CONSISTENT.
No old migration, app data, security authority or production isolation changed.
Original34-path archive retained. No commit/push/merge or hosted CI claim.

### Owner Action Center / Address Book / Fees audit —2026-11-09

AA-01–05 bounded work LOCAL DONE under [checkpoint](../implementation/action-address-review.md).
Existing self-only Address APIs supply explicit formatting normalization, advisory
full-query duplicate scan, default PUT/receipt recovery and authorized fresh-contact
copy into a new unsaved draft. Address list/filter/page recovery and Management
placement refined. Raw recipient contacts remain UNVERIFIED and never Identity
accounts; no official geographic validation/coverage claim or restore API added.
Action Center has pending/sent boundary views and response-category guidance, not
fake cases/counters/priority/deadline/commands. Live exception/ticket/response sources
remain BLOCKED. Fees empty-page recovery retains actual selectors and immutable
confirmed/UNPAID semantics; no Payment/COD/refund authority introduced.

94 frontend units/141 final full UI PASS; typecheck/lint/default+Customer builds
PASS. Ten focused PG18 Address tests PASS including default/update/archive races,
replay/ownership/admission/revocation/audit rollback. Real HTTPS/PG18/test-SMTP
Browser13/13 PASS; final parent1/1 PASS with exact updated address postconditions.
Privacy and owned cleanup PASS. Source errors[]/CONSISTENT; no production Backend,
API/schema/migration changes in this task. Backend changes are test host route and
exact test postconditions for additional default writes only. No broader suite or
hosted CI is claimed rerun; old locator, Docker-off and old postcondition failures
are retained with their resolutions. Original53-path WIP archive hashes preserved.
No reset/data purge/account seed/key rotation/worktree/publication performed.

### Owner peer Tracking / quotation / Labels utilities —2026-11-09

TL-01–05 LOCAL DONE under [checkpoint](../implementation/lookup-label-review.md).
Dedicated peer-level pages reuse current self-auth/catalog/Shipment/handling/PDF
contracts. At most10 unique exact codes, bounded source scan and unknown vs
not-found distinction; no contact fields/public Guest exposure or new event.
Indicative BigInt per-Parcel calculator uses approved catalog limits/routes only;
raw preparation handoff never carries money/quoteId/contacts/authority, cannot
overwrite a draft, and still requires explicit save/fresh Backend Quote/TTL and
Booking checks. No client price or estimate is treated as persisted authority.

Owned paged labels list/selection, original private PDF/20-record32MB ZIP and safe
source return are reused. Existing P2 continuation pages are correctly explained;
Parcel count is not fabricated as PDF page count.100x150mm/Code128/simulation and
UNPAID provenance intact. Receipt/POD/real Station/ETA/extra service/Guest/Finance
capabilities remain absent, not fake documents, places, prices or events.

100 units PASS;154 distinct UI cases pass across152 full-run plus corrected/final
affected54-case validation. Typecheck/lint/default+Customer builds PASS. PG13/13
focused Quote/Booking/Label/security/browser-parent PASS; real Browser13/13 PASS,
then final parent1/1 and Browser13/13 PASS for continuation-page correction.
Safe receipt PASS/CLEANUP/NONE/LOCAL_UNPUBLISHED and privacy/owned cleanup PASS.
Source errors[]/CONSISTENT. No production Backend/API/schema/migration/CI gate
change, no actual customer data/credential reset or publication. Original59 WIP
paths retained by hash. See checkpoint for exact commands and honest run scope.

## Owner2026-11-10 — Personal Support Ticket V1 / Avatar Account

Scope: BC153/Orders020 bounded LOCAL/TEST Ticket workflow, with separately accepted
[exact contract](../implementation/personal-support-ticket-contract.proposed.md).
[Checkpoint and commands](../implementation/support-account-review.md) map
Customer list/create/conversation/reply/review/acknowledgement, Staff triage/current
grant/current assignment/transitions, V22 messages/audit/receipts/quota and UI.
Ticket, Shipment change request and Claim are distinct. Claims021/compensation,
attachments, commercial SLA, outbound Ticket notifications and Carrier/Finance
mutations remain unavailable; this is not Full Spec020/021/platform acceptance.

Reused existing Identity transaction/TLS/Bearer/Origin/CSRF and self profile/ETag/
receipts/OTP reset. Avatar disclosure and settings reflect actual supported data;
profile contacts do not change verified login Identity. No fabricated MFA/device/
security history/notification preferences, legal policy, data-request receipt or
Business membership. Staff grant setup is explicit audited operator action only;
no new account or runtime self-grant.

V1–V21 untouched; additive V22 upgrade preserves old data/checksums. Current
Customer/Staff authority, ownership, concurrency/replay/stale/denial, mandatory
evidence rollback and Production/disabled modes are covered by5 PG Ticket tests.
Existing54 migration cases plus the new V21→V22 case pass; architecture23/23 PASS.
Actual HTTPS/PG18/test-SMTP Browser15/15 and parent1/1 PASS, including two-role Ticket
closure and existing PW03/PW04/Booking/labels/intake/UNPAID/recovery/RF05 regression.
Refresh throttling was not relaxed: redundant Browser document reloads were
replaced by actual in-app refresh controls after observed429.

104 units, affected70 UI cases, typecheck/lint and both builds PASS. Report policy:
129/130 final full run PASS, then the exact inventory-count case corrected for55
migration cases and rerun1/1 PASS;130 distinct cases pass, not a claimed single
130/130 run. All required old tests retained; exact inventories add6 PG cases.
Focused private credential audit and recorded test-resource absence PASS.
Full-job/all-suite hosted collectors/H2/PR CI are not claimed rerun by this local
checkpoint. Source validation and preserved files are recorded in the checkpoint.

Official local launcher READY, existing PG18 container reused and V21/V22 success
observed. Zero Support Staff grants/Tickets seeded in actual local DB; both new
protected API groups deny anonymous401. No Gmail live delivery or S3 live smoke
claim in this checkpoint. No commit/push/merge/new worktree or discarded WIP.


### Owner 2026-11-10: Business Local/Test Dashboard

BC-017 / BC-172 and current organization access: Owner accepted BUSINESS-LOCAL-ACCESS-01.
Implementation/tests and exact source/runtime limits: [Business checkpoint](../implementation/business-dashboard-checkpoint.md).
Additive V23, current Identity + organization/membership/explicit permission admission, operator audit/receipts,
Backend-connected permission-redacted shell and truthful disconnected-source states.
PG18 authorization/concurrency/upgrade, architecture23 and real Browser16 cases PASS;
no Personal-to-Merchant source reassignment or Production/Payment/Carrier authority.
After exact Owner UUID confirmation, official V23 migration and audited Local/Test provisioning completed for one target; zero other-account memberships. Before/after source-data SHA-256 and V1-V22 checksums match. Local HTTPS READY; Owner subsequently confirmed the actual authenticated switcher/Dashboard and Personal/Business separation. Manual Owner acceptance is distinguished from automated Browser evidence. No hosted CI or PR published.


### Owner 2026-11-10: Business orange theme / Shipment Creation preparation gate

BSC-01/02 verified: Business-only orange styling, Personal navy retained; UI14/14, contrast/mobile isolation, lint/typechecked builds PASS.
[Business creation execution contract](../implementation/business-shipment-creation-contract.proposed.md) records exact proposed APIs/data/RBAC and independent preparation vs Merchant pricing/BR13 decisions.
BSC-03+ pending Owner acceptance; no new Business write privilege, migration or fake Booking/Carrier event.

| BUSINESS-PREPARATION-V1 / BSC-04 | Owner accepted Business preparation 2026-11-10 | Organization Draft manual UI/HTTP/Orders persistence, scoped Merchant permissions, V24 immutable local | PG3 + upgrade1 + Business5 + architecture23 PASS; real HTTPS Browser16 PASS; FE unit9/UI14, typecheck/lint/build, inventory3 and validator PASS | Manual Draft DONE; facility CRUD/import/templates/packing/Quote/Booking incomplete; no Carrier/payment effect |

| BUSINESS-PREPARATION-V1 / BSC-05a | Owner accepted Business preparation 2026-11-10 | CSV V1 scoped preview/job/rows, explicit 20-row commits through shared Draft command, current RBAC and receipts, V25 | PG import2 + Draft3 + populated upgrade1 + architecture23 PASS; real HTTPS Browser16; FE unit11/UI11 + responsive2; report-policy130; source validator PASS | CSV-to-Draft DONE; facilities/defaults/templates/packing and confirmed Business Shipping incomplete; no Quote/Booking/Carrier/Finance activation |

| BUSINESS-IMPORT-WORKSHEET / IG-01–05 | Owner 2026-11-10 CSV+Excel worksheet direction; same accepted CSV V1 API | Editable scoped worksheet, bounded XLSX Worker/CSV adapters, five-Parcel fidelity, templates/history, invalidation and selected20-row chunk commits | Unit18, focused UI6 and existing Business UI9 PASS; actual HTTPS/PG18 Browser16 PASS; lint/typechecked builds/source validator PASS | File-to-Draft LOCAL DONE; [evidence and limits](../implementation/business-import-grid-checkpoint.md); no Backend/schema/business authority changes or false Booking/payment success |

PR45 integration checkpoint,2026-11-11: first hosted PostgreSQL run42989038315
reported1085 passed/4 failures/1 error. Four Foundation assertions still described
the V21/61-table inventory; the accepted current stream is V1–V25/80 tables. The
Support upgrade fixture also assigned activated_at twice in one UPDATE. Corrected
only exact test inventory/fixture expectations, retaining the exhaustive table set,
ownership/least-privilege/checksum/data-preservation assertions and all mandatory
test identities. No deployed migration or application rule changed. Focused real
PostgreSQL18 Testcontainers4/4 PASS after correction. The first CI failure remains
recorded; fresh required CI on the correction revision is the merge gate.

### Owner 2026-11-13: Personal / Business shipment-entry parity and BSC-06

Authority: [exact accepted BSC-06 contract](../implementation/business-confirmed-shipping-contract.proposed.md),
including explicit nullable-owner and BOOK guard/audit confirmations. Scope is
source/disposable-test databases first; localhost V26 migration is not authorized
by those confirmations. [Checkpoint and commands](../implementation/shipment-entry-parity.md)
record task completion and all remaining boundaries. Accepted design amendment:
[Business owner variants](../decisions/business-shipping-owner-variants.md).

SEP-01–04 / BSC06-01–05 DONE: shared contact/measured-Parcel/notes/review UI,
purpose-specific admission and transport, current Organization/Membership/RBAC/
facility checks, versioned Merchant contract Quote on the four approved SIM routes,
TTL15min, actor-bound HMAC receipts, and atomic BOOKED preparation + common
Shipment/Parcels + consumed Quote + UNPAID + audit/receipt. Read/list/detail/private
PDF use the same Shipping domain without disclosing employee Personal contacts or
Personal shipments. Business barcodes cannot enter Personal-only Station intake.
No Pickup, COD, collection, PAID, Carrier Acceptance or Production authority added.

V26 only; populated V25 upgrade preserves original rows/receipts and V1–V25
checksums. Seven new Business PG methods cover exact fees/all four routes,
expiry/stale/unsupported requests, actor/Org/facility isolation and revocation,
mandatory-evidence rollback, concurrency/idempotency and contract-suspension race.
Full Testcontainers invocation: 1,086 PASS / 17 SKIP, including348 Identity
application and59 migration cases, architecture23, labels2, real HTTPS/PG18/test-
SMTP Browser16 and parent PASS. It did not run12 legacy external-DB Foundation/
health methods. A separate disposable Linux run passed11/12; final stalled-socket
health scenario lacked Docker CLI, so BSC06-06 remains OPEN. Automated approval
review rejected the proposed brief localhost DB stop needed by the existing
host-port5433 harness; command never executed and local DB remains untouched.

H2 report-policy666 PASS /17 expected SKIP. Frontend126 units and39 distinct
affected UI cases PASS, final parity rerun10, lint and both typechecked builds
PASS. Report-policy128 PASS then exact2 corrected inventory-order cases PASS;
validator/diff checks and credential/resource audits PASS. Original diagnostics
and failed infrastructure attempts retained privately; no single complete PG
gate or current hosted CI PASS is claimed. No localhost migration/activation,
commit/push/merge or new worktree. Remaining Organization masters/packing/batch
Booking and Dashboard adapter are explicitly not completed by this checkpoint.

Owner UI follow-up, 2026-11-13: CM-01–05 DONE. Business sidebar no longer renders
standalone Import; Create Shipment owns a shared route-aware Manual / CSV-Excel
mode switch and highlights correctly for both existing routes. Unsaved navigation
requires confirmation; busy/unknown write outcomes block switching. Current
permissions still decide import access. Existing import history/bookmarks and
explicit preview/commit behavior retained, no save or Booking on mode change.
Five new regression cases plus affected UI total30/30 PASS; lint and both
typechecked builds PASS; visual mobile390 and desktop1440 checked. Updated actual
HTTPS/PG18/test-SMTP Browser16/16 and parent1/1 PASS. This UI-only follow-up does not
resolve the earlier Foundation health runner blocker or authorize localhost V26
migration. No local DB interruption, grants, business rule changes or commit/push.

Subsequent Owner integration direction: CM-06/07 DONE. Remove Shipment and Draft
from the Business sidebar, preserve routes/data and in-flow links; current-path
Create highlighting includes their list/detail screens. UI30/30, lint and both
typechecked builds PASS. Owner authorized normal push/PR/merge after mandatory
hosted CI; local V26 migration and operator activation remain outside this command.

### Owner 2026-11-15: Organization Action Center and Address Book

OAA-01-06 DONE under the [Owner-accepted V1 contract](../implementation/organization-action-address-contract.proposed.md).
All57 prior pending paths preserved with SHA-256; no worktree or source discard.
Merchant owns contact/current versions, lifecycle/default bindings, actor-bound
receipts and metadata audit. Directory/search/import/export enforce current
Organization/facility grants and PII boundaries; contacts remain UNVERIFIED and
separate from Identity, Personal and Coverage. Snapshot copying re-reads active
contacts and cannot overwrite newer input or an existing Booking.

Orders owns durable internal work, scoped assignment, responder replies/review,
manager completion, deadlines and immutable history. Workflow composes Orders and
Notifications APIs atomically. Own in-app notices contain task metadata only and
recheck current target access. Completing work never mutates Carrier Tracking,
Shipment acceptance/delivery, Finance, COD or compensation. Existing Draft and
unassigned queues keep actual source filters, paging and return context.

Observed gates: nine new PostgreSQL HTTP/race tests PASS; migration61 and pinned
PostgreSQL18 suite7 PASS for additive V29/V30 with populated-upgrade preservation.
Architecture23 PASS; H2 clean verify702 discovered/685 PASS/17 expected PG skips,
report policy PASS. Actual HTTPS/PostgreSQL/test-SMTP Browser17 and parent1 PASS,
including database assertions and session cleanup. Affected UI13 and StrictMode
UI8 PASS, focused units7 PASS, typecheck/lint/Customer build PASS; report-policy132
PASS and accepted contract/source validators PASS. Earlier failures and corrected
causes are retained privately, not counted as PASS. See the
[checkpoint](../implementation/organization-action-address-checkpoint.md) for exact
scope and exact verification commands. OAA-07 source/local verification DONE:
full Identity PostgreSQL370/370, PostgreSQL Foundation8/8, privacy and owned-resource
audits PASS; frontend whole unit155, production UI13 and development UI8 PASS.
CI adds only the development regression for the observed StrictMode file-worker
defect; existing gates/assertions/TLS remain intact. Hosted PR CI remains pending.

OAA-08 DONE2026-11-16 after separate explicit Owner deployment approval: same
existing PostgreSQL container healthy; verified JAR classes/migrations matched;
Flyway28->30; all pre-existing table fingerprints and V1-V28 checksums preserved.
Exactly six new Organization contact/action permissions granted to the confirmed
NamShop Demo Customer, with one operator audit/receipt; other grants and data
preserved. HTTPS Frontend/Backend200 and anonymous private APIs401/no-store PASS.
Owner confirmed both authenticated directory/internal-work screens open without
errors. Computer-use initialization was unavailable and is not reported as a live
automated browser PASS. No synthetic local contacts/tasks or Carrier/Finance facts.
Runtime remains ready; no commit/push/PR/merge or new hosted-CI claim in this run.
No full-platform acceptance or external notification/Claim/Carrier expansion.


## Merchant facilities V1 checkpoint - 2026-11-16

Owner accepted WFP-02. WFP-03/04/05/06 DONE with focused PG18/HTTP/domain/PDF,
UI and actual HTTPS Browser evidence: Merchant directory/defaults/current
responsibilities -> explicit site-bound Booking -> real Parcel preparation ->
internal handover reconciliation and private PDF. Root Business menu and source
reports preserve Organization/site/financial scope; no Personal data reuse.

Merchant owns site master/default/team; Orders owns internal work/checks/lists;
Workflow composes current Identity/Merchant admission in the same transaction.
V31/V32 are additive source migrations tested on disposable PG18; V1-V30 remain
unchanged. Responsibilities do not grant rights. Ready-to-handover is not Carrier
acceptance, payment, pickup or custody. Every printable list says simulation and
not-Carrier-acceptance. Current permission/replay/receipt/ETag and DB evidence
invariants are covered, including races/fault rollback and Production denial.

WFP-07 local gates DONE:691 H2/architecture PASS (17 configured skips),163
Frontend units,36 distinct affected UI tests,18 real HTTPS Browser journeys;
corrective PG run102 PASS (5 configured skips), all62 migration cases. Combined
unedited raw regression reports verify1155 PASS/5 skips/0 failures;739 production
class/resource hashes identical across original and corrective runs. Original
failed counts and later corrections retained; this is incremental local evidence,
not one fresh hosted CI run. Report-policy selftests132 OK, credential privacy,
cleanup, source manifest and whitespace checks PASS. WFP-08 live migration/
real-account grants required separate GO, subsequently received and executed below. See
[checkpoint](../implementation/merchant-facilities-checkpoint.md) for exact tested
scope, evidence and bounded deployment proposal. No new hosted CI or PR claim.


WFP-08 separate Owner GO received and executed2026-11-16: original local PG18.6
container started, V30 -> V32 via official Flyway launcher, private custom backup
and before/after original-column data fingerprints/history/checksums preserved.
Exactly the confirmed NamShop Demo target has the six approved Facility/internal
handover rights with operator audit; unrelated grants/memberships/data unchanged.
Existing secrets/TLS retained. Backend8443 and Frontend5173 HTTPS ready, public
checks200 and protected anonymous API/proxy checks401. No fixture/site/Shipment
seed, Carrier/Pickup/Payment expansion or hosted CI claim. WFP-08 local deployment
DONE; Owner-session visual check requested because both computer-use backends
failed kernel-assets initialization. Existing18-journey synthetic-runtime Browser
evidence remains distinct from the subsequent manual Owner confirmation: directory
and Add Site button display correctly without permission/loading errors. WFP-08
manual screen verification CLOSED; no additional real-account CRUD/Booking or
Carrier workflow was inferred from this confirmation.


### Organization Team V1 ? verification checkpoint 2026-11-17

OTA-01 DONE: accepted IAM-INVITE-03 / Owner policy and actual V23/V32 compared;
29 previous WIP paths preserved with verified SHA-256. OTA-02 LOCAL DONE: new
same-level Team menu/current-self Membership and Org-grant projection uses existing
GET business-contexts, truthful Warehouse scope limitation, refresh failure/revoke
clears old rights; no directory/administration success inferred from a role label.
2 units,19 affected UI (10 Team +9 Business), typecheck/lint/default+Customer build
PASS. Focused PG18 parent1/1 and18 actual HTTPS/test-SMTP Browser journeys PASS,
including current-self Team read/refresh; privacy and independent recorded-resource
absence/binding audit PASS. Original local PG healthy/HTTP full-stack ready.

OTA-03 DONE: Owner technical GO accepted [exact core manifest](../implementation/organization-team-technical-manifest.json)
SHA-256 `f6e21ee3ec3f742035d37f2c10d624031cc450a9b590939df878e9397952f426`:
15 APIs/20 DTOs/five rights/five tables/four amendments and six clarifications.
Frozen JSON remains byte-for-byte. Bounded guard and runtime ACL source patches
were separately confirmed after automatic review rejection; see [execution](../implementation/organization-team-execution.md),
[guard disposition](../implementation/organization-team-guard-blocker.md) and
[ACL disposition](../implementation/organization-team-runtime-acl-checkpoint.md).

OTA-04 DONE / OTA-05 LOCAL SOURCE-TEST CHECKPOINT DONE: V34 (V33 absent;
V1–V32 untouched), canonical Merchant Membership/grants, current Identity
reauth/admission and protected proof/outbox, all15 HTTP routes, Team
directory/invitations/scoped rights/member administration/audit and recipient UI.
Only synthetic fixtures/isolated PostgreSQL18 were used. H2698 PASS/17 expected
skips; migration64/64; frontend182 units and21 Team UI fixtures; lint/typecheck,
default+Customer build; report-policy132/132; manifest/whitespace validation PASS.
Actual HTTPS/PG/test-SMTP Browser18/18 PASS, including invitation acceptance and
suspend/resume/revoke with Personal preserved. Protected credential UTF8/UTF16
and independent resource-absence audits PASS;37 checkpoint hashes intact.

Verification provenance: full PG run1172 PASS/one synthetic UUID assertion FAIL/
five expected mode-specific skips; corrected Browser parent plus nine Team tests
then10/10 PASS on real PG. Production classpaths are byte-identical between runs;
only the test class changed. All1173 executed identities have observed passing
outcomes across those runs. The original full invocation/report remains **FAIL**;
no XML rewrite, single-run full PASS or hosted CI PASS is claimed. Earlier stale
table inventory/unconfigured-Foundation failures also remain historical evidence.
See the [execution log](../implementation/organization-team-execution.md) for
commands, boundaries and private evidence pointers.

Initial Owner remains immutable/active OWNER. Owner transfer and extra role
templates stay outside scope. No localhost grants/migration, Production expansion,
credentials/certificates/demo mutation, commit/push or merge. No full Team or
local deployment acceptance is inferred from unit tests or UI fixtures.

OTA-07 CONTROLLED LOCAL DEPLOYMENT DONE / WRITE UAT PENDING,2026-11-17:
subsequent Owner Local/Test GO explicitly accepted V34 and five ORGANIZATION
Team rights for NamShop Demo's verified Initial Owner only. [Deployment evidence](../implementation/organization-team-local-checkpoint.md):
stopped-cluster backup206069760 bytes, isolated no-network restore/crash recovery
and114-table live/restore fingerprint match PASS. Exactly32 historical checksums
match; V33 absent from source/JAR/history; onlyV34 pending and then applied,
checksum667729765. All113 old data tables unchanged by migration. Canonical
independent operator added exactly five Team grants, preserving20 old rows and
Membership identity/Role/state; counters6→7 once. One audit/receipt; same-request
replay adds nothing. Pre-runtime preservation found only five expected changed
old tables; no unexpected delta. Original instance/volume reused, no recreation.

Local HTTPS/owned-process readiness PASS; HTTP6/6 and guest Browser5/5 PASS,
with TLS validation enabled. Four focused mocked launcher lifecycle cases PASS.
Owner confirmed authenticated Team directory/role-template/audit UI and the five
rights. Owner clarified that write journeys had not actually been run; readback
initially showed0 invitations/Team audit/receipts and that snapshot was not counted
as write PASS. Subsequent concrete Owner UAT produced real Gmail receipt and one
accepted OPERATOR invitation: one SMTP attempt, exact72h proof consumed once,
cleared delivery payload and one INVITE/ACCEPT audit+receipt. Subsequent
readback confirmed SUSPEND: test Membership SUSPENDED/version2/authority2,
one audit/receipt, Personal still ACTIVE/verified. RESUME was subsequently
corroborated at ACTIVE/version3/authority3 with one audit/receipt. A55-table
read-only Shipping/Pricing/Finance/Carrier/global-grant preservation check matched.
Resend/decline/revoke-invitation, REVOKE_MEMBER and Warehouse live UAT remain
pending; no result is inferred for them. Protected config/cert hashes
unchanged; isolated restore helper removed, verified backup preserved. No new
Support/Claim/Finance/Carrier/Production authority or Git commit/push/merge.
Original full PostgreSQL FAIL and focused10/10 PASS retain their exact provenance.

## Organization Support V1 — source/test checkpoint, 2026-11-18

Owner technical authority is the frozen manifest SHA-256
`9484c415356e601ee8192e84a09af2e39f2f448d07244457de1ef79a09c3a940`, plus explicit
approval for the existing workspace operator name, VARCHAR(32) permission column
with exact allowlist, and the read-only Identity eligibility port. The historical
V33 placeholder resolves to forward-only V35 after the already-applied V34 Team.
See [execution and evidence](../implementation/organization-support-execution.md).

| Approved requirement | Implementation | Observed verification |
| --- | --- | --- |
| OSC-API-01–23 / DTO-01–28 | `OrganizationSupportTickets`, `OrganizationSupportHttp`, strict Frontend projections/client and Merchant/CSKH Ticket screens | Nine focused Organization HTTP/PG cases; nineteen real HTTPS Browser journeys |
| OSC-PERM-01–05 / REUSE-STAFF-01–02 | Current Membership/scope checks, canonical SUPPORT_TRIAGE/HANDLE plus explicit Organization binding, separate Merchant/Carrier assignments | Cross-Organization/facility denial, grant/membership/Staff revocation and Team offboarding PASS; no Support rights added to Team ceilings |
| OSC-DB-01–12 / AMEND-01–04 / OPERATOR-01 | V35 typed target FKs, append-only message/audit/receipt, same-transaction evidence and owner-only audited offline operators | Direct-DML negatives, rollback, replay/concurrency and notification uniqueness PASS; V34→V35 preservation PASS; seven PG18 metadata/lifecycle checks PASS |
| OSC-MODULE-01–03 | Merchant-scoped member discovery; Identity eligibility before pagination; shared pure Support policy preserving Personal semantics | >100-member candidate case PASS; five Personal Support cases PASS; eight Support/Team policy cases and twenty-three Architecture checks PASS |
| OSC-CONFIG-01 | Default-off flag and existing LOCAL/TEST/SANDBOX/non-Production guards | Disabled/default/Production rejection without writes PASS; no localhost activation |
| Reports, privacy and UX | Creation cohort in Vietnam time, real first CSKH response/resolution samples, no inferred SLA; current self notices from committed events | Fifteen Frontend units, eleven UI cases, typecheck/lint/customer build PASS; desktop/mobile visual inspection |

Final Browser Java gate also asserts one CLOSED/version10 Organization Ticket,
ten messages, one internal assignment, thirteen audit/receipt pairs and one read
notice, with zero active test sessions. Early fixture/session-cleanup failures
and the single existing Facility journey timeout remain recorded in the execution
report; no timeout/assertion was weakened. Report-policy132 tests PASS (native
exit0). These are focused source/test results, not full PostgreSQL-suite, GitHub
CI, live SMTP, localhost deployment or Production acceptance.

Original89-path WIP archive verified89/89; historical migrations and accepted
Personal/Shipping contracts preserved. No reset/clean/worktree, demo mutation,
new real-account grant or Git commit/push/merge. Claim/Compensation, evidence
upload and Shipment/Finance mutation are still outside the approved Ticket V1.
OSC-04/05/06 source/test DONE after canonical implementation/source validator
exit0, zero errors and semantic status CONSISTENT. Local/Test deployment remains
a separate Owner decision; no Full Support/Claims or full-suite acceptance claimed.

### Organization Support V35 — Owner-approved Local/Test schema checkpoint

2026-11-18: **LOCAL_SUPPORT_V35_SCHEMA_READY**, schema only. Exact original
`elogistics-d1-postgres18` / `elogistics_dev` / volume
`elogistics_d1_pg18_dev_data`, system ID7696150062350938155. A read-only stopped-
volume backup (206602240 bytes, SHA-256
`f7583e07eaf718775f6aa5565321d98b9b7268bb87895e5609192a4eda638368`) was recovered
on a network-isolated tmpfs copy before starting the exact original container.
All119 live table fingerprints/history/catalog matched that restored copy.

Official Flyway migration profile target35 exited0; read-only post-validate PASS.
History is exactly1–32,34,35, with one V35 row/checksum **-599636176**. No V33,
historical edit, clean/repair/reset, or manual bypass. All118 old data tables
unchanged; only history gained the expected row. Twelve new Support tables are
empty, manifest columns/validated constraints/enabled guards present. Existing
table ACLs preserved; permission column32/exact allowlists support five new rights
without granting them or expanding Team ceilings. Support grants/bindings delta0.

Organization Support remains default-off. No Backend/Frontend restart, Ticket UAT,
new permission/Staff binding, credentials/certificate/global setting change or Git
commit/push/merge. All105 current WIP paths archived and verified. Backup/evidence
retained under the private path pointer in
`.demo/organization-support/local-schema-path.txt`; only owned restore resources
were cleaned, not the original volume. See the schema-only deployment section in
[execution report](../implementation/organization-support-execution.md).
Exact demo grants, Staff bindings, feature enablement and UAT require a separate
Owner checkpoint; previous full-suite/CI limitations are not relabeled PASS.

### Organization Support Local/Test activation — exact Merchant grants, Staff pending

2026-11-18: **STAFF_BINDING_APPROVAL_REQUIRED**. Fresh V35/current Owner preflight
PASS. Before grants, a new V35-state custom DB/global-role backup was actually
restored on network-none/tmpfs, with131/131 table fingerprints matched. Standard
restore needed the original PostgreSQL18 bootstrap grantor and Tariff-before-Quote
TOC ordering; no guard/constraint disabled or original data changed. Catalog/ACL
equivalence was verified, including documented PG deparse/generated-name forms.

Approved exact5 `support.*` rights granted solely to the existing NamShop Demo
Initial Owner, ORGANIZATION scope. Operator request
`9400d8a1-9815-45a5-a513-5fa788797cf5` via canonical workspace operator produced one
audit/receipt; same-key replay no-op. All26 old grants and other Membership rows
preserved. Target counters7→8; identity/ownership/role/state unchanged. Only the
four expected Merchant admin tables changed; other127 tables, including V35
history/Personal Support/Team/Shipping/Finance/Support resources, unchanged.

Canonical Staff discovery returned zero SUPPORT_TRIAGE/HANDLE rows and zero
Organization bindings. No Staff target selected, no canonical grant created.
Single blocker is absence of current canonical Staff authority to confirm.
Feature remains default-off; runtime activation and HTTP/Browser UAT NOT RUN.
Backup/evidence remain private under `.demo/organization-support/local-activation-path.txt`;
owned restore helper removed, original volume preserved. Source WIP/configuration
intact, no source/test or migration rerun, credentials/global changes, Git
commit/push/merge or full-suite/CI PASS claim. See the subsequent activation
section in [execution report](../implementation/organization-support-execution.md).

### Organization Support Staff discovery — read-only Owner checkpoint

2026-11-18: single READ ONLY / REPEATABLE READ discovery DONE on the verified
Local/Test V35 database. Three Identity accounts: Merchant Owner explicitly
excluded; two Customer-only eligible accounts have no Staff role/assignment and
are not nominated as CSKH. Existing Identity/Station/Support Staff signals0;
canonical SUPPORT_TRIAGE/HANDLE rows0/0, NamShop Staff bindings0. Thus no exact
Staff candidate/Grant UUID exists to present. SYSTEM realm INACTIVE is recorded,
not activated or used to infer authority. Five Merchant Support grants unchanged.

SECURITY BLOCKED remains: dedicated verified Local/Test Staff identity and exact
least-privilege canonical authority are proposal only, awaiting separate Owner
selection/provisioning approval. TRIAGE assigns; HANDLE needs actual assignment
for case handling. Existing self-claim UI needs both explicitly, without implying
other Carrier/Finance/Platform or Merchant rights. No target selected/provisioned,
grant/binding/flag/config mutation, restart, UAT, migration, backup or source/test
rerun. Private sanitized evidence and proposal are in the latest
[execution report](../implementation/organization-support-execution.md) section.

### Dedicated CSKH provisioning — existing-mechanism security gate

2026-11-18: **SECURITY_BLOCKED — CANONICAL_STAFF_PROVISIONING_REQUIRED** before
mutation. Read-only exact Local/Test/V35 gate PASS; SYSTEM INACTIVE, eligible
management actors0, accounts3, Support grants0, Organization bindings0, existing
Merchant Support grants5 unchanged. Existing Identity provisioning/verification
components require the exact ACTIVE SYSTEM/IDENTITY_MANAGEMENT authority and
initial grant; no approved non-admin Local/Test Staff provisioning path exists
under the required inactive-Realm boundary. Customer relabel/direct DML/schema-
owner/session fabrication are not substitutes.

Existing canonical `configure_local_support_staff(uuid,text,text)` was confirmed
operator-only/audited/state-idempotent, not absent. It lacks request-bound receipt/
payload correlation; the V22 operator audit deliberately has null request_id.
Separate bounded Identity Staff-provisioning/admission and canonical operator-
receipt amendments need an approved technical manifest before implementation.
No Organization Support API/DTO/DB reapproval is requested. No Staff/Grant UUID,
proof, audit/receipt or database change created; no backup/migration/tests/runtime
restart, feature enablement or Git mutation. Exact code/catalog evidence and
required deltas are recorded in the latest
[mechanism gate](../implementation/organization-support-execution.md) section.


## CSKH technical authority design review, 2026-11-18

Owner scope: technical contract design only; no source/migration/runtime execution.
Design packet: [contract](../implementation/cskh-staff-authority-contract.proposed.md),
[exact manifest](../implementation/cskh-staff-authority-technical-manifest.json),
[technical review](../implementation/cskh-staff-authority-technical-review.md).

CSKH-DESIGN-01: DONE (source/authority inventory, exact proposed deltas and reuse evidence).
CSKH-DESIGN-02: DONE (design only): JSON/IDs/status/references/source fingerprints PASS;
repository validator exit 0, errors=[], semantic ownership CONSISTENT (182 Markdown,
10 pre-existing broken links retained); git diff --check exit 0. No implementation acceptance.
CSKH-IMPLEMENT-01/CSKH-DEPLOY-01: NOT STARTED, awaiting the separate exact-manifest decision.

Proposals: dedicated STAFF/SUPPORT marker and real 24h invitation; reuse Identity
credential/proof/outbox/session engines, fixed Staff audience/context; preserve
Customer notification-reference eligibility without admitting Customer as Staff.
Canonical grant engine/codes retained; durable operator-bound receipts, revoke-safe
replay and deny-only legacy signature. V35 binding target-eligibility dependency
explicit; V36/V37 available in source, not created or executed. Every new/changed
manifest item is [PROPOSED]. No new Staff/Grant UUID, Organization binding, role
grants, enabled feature or live SMTP/UAT evidence. No database/credential access,
backup/restore repetition, runtime restart, commit/push/merge in this checkpoint.
Historical original full Team PG run 1 FAIL/focused rerun 10/10 PASS remains;
no full PostgreSQL/GitHub CI PASS claimed. CSKH-T-01..10 are unexecuted test plans.

## CSKH-IMPLEMENT-01 approved artifact and preflight, 2026-11-19

Owner source/test approval binds the revised exact manifest SHA-256
`acf43f4ed06ac77bf3c405376adc2d7d9e0aa7db2598782b59eef35f4971ebb4`.
Actual manifest bytes match; JSON delta is only CSKH-ACL-02.grants. Historical
approval-pending statements above describe their original checkpoints and do not
override this approval. Original Git blob/CRLF reconstruction and all four incoming
WIP paths were preserved with archive CRC/read-back SHA-256 verification outside
the repository. Frozen V34/V35/Support-manifest hashes match; V36/V37 remain free.

Execution is **BLOCKED at slice A preflight**, not SOURCE_TEST_READY: the Docker
CLI finds no running Linux Engine, and approved ACL-05 role creation in the Flyway
transaction conflicts with accepted NOCREATEROLE owner/migrator prerequisites.
This authority mismatch is established from source, not a claimed executed SQL
failure. No role escalation, alternative migration authority, historical migration
edit or application implementation was attempted. CSKH-T-01–10 are NOT RUN.

Exact evidence, preservation location and the minimal bootstrap/ownership
prerequisite delta are in the
[CSKH execution report](../implementation/cskh-staff-authority-execution.md).
No demo DB/provision/grant/binding/activation/restart or commit/push/merge occurred.

This execution's docs validator exits 1: unchanged historical CSKH technical
review contains corrupt authored text, and incoming root `README-unblock.md` is
undeclared implementation source. Exact diagnostics are retained in the execution
report; no docs-validator PASS or CSKH application-test PASS is claimed.

Subsequent Owner-started Docker Engine verification: `version`/`info` exit 0,
Client/Server 29.6.2 Linux amd64. Engine blocker resolved without container mutation;
ACL-05/bootstrap authority dependency remains BLOCKED. CSKH-T-01–10 still NOT RUN.

## CSKH Staff and Claims intake source/test closure - 2026-11-20

Current bounded checkpoint: **CSKH_STAFF_AUTHORITY_SOURCE_TEST_READY**.
The historical preflight/Docker/ACL blockers above were resolved by subsequent
explicit Owner standing authorization; they are retained as history, not current
blockers. [Staff execution](../implementation/cskh-staff-authority-execution.md)
contains the CSKH-T-01..10 matrix, exact changed manifest hash, failures and reruns.

| Capability / source ownership | Data / authority | Executed evidence |
| --- | --- | --- |
| Dedicated CSKH Identity (Identity, workflow, Staff UI) | V36 sealed pending principal; genuine invitation/password activation; fixed Staff audience; no SYSTEM/Customer/Owner substitution | Staff crypto/outbox/HTTP and real SMTP/HTTPS/PG Browser PASS |
| Canonical request-bound Support grants (Orders) | V37 exact operator/environment/request receipt; current admission; legacy deny-only; revoke safe | Direct-DML/ACL, concurrent replay, late rollback and binding denial PASS |
| Organization Support compatibility | Existing V35 Tenant/Ticket/assignment authority, Merchant notices and preferences retained | Current Staff/Customer/Personal/Team regression; all 19 existing Browser journeys PASS |
| Claim document intake (Orders/workflow) | V38 real same-Organization Shipment + Ticket; immutable events/receipt; no award or Carrier mutation | Intake HTTP, concurrency, direct DML, scope/revoke/late-failure PASS |
| Private evidence (Platform storage/scanner; Orders metadata) | Persisted server UUID/content reservation; bounded screen; current auth on read/finalize; recoverable private orphan | Real HTTP/PG/private filesystem, controlled S3 SDK/INSTREAM transports; upload/download Browser PASS |
| Intake reporting/notifications | Full scoped cohort and actual timestamps; existing preferences; unique event/recipient | Report/notice/warehouse/rollback/replay and Browser deep-link tests PASS |

Affected final run: 382 PASS/1 obsolete-navigation FAIL out of 383, zero skips;
72/72 migration cases PASS. Corrected Browser rerun: 1/1 JUnit and all 19 UI cases
PASS. Final Claims mobile/evidence Browser rerun: 1/1 PASS. No production logic
changed between those reruns. Frontend typecheck/lint/build and 13 focused unit
tests PASS; report/bootstrap/validator Python tests 187/187 PASS. Accepted collector
function ASTs and pinned ownership protocol remain intact. No full-suite/CI claim.

V1-V35 unchanged, no V33 placeholder; V36-V38 executed only on owned PG18 test
databases. Existing demo data/Staff grants/bindings/flags/runtime untouched.
Commercial Claim eligibility/windows/appeal/SoD/compensation and financial execution
remain BLOCKED. Live AWS/ClamAV and deployment acceptance remain NOT VERIFIED.
[Claims manifest](../implementation/organization-claims-intake-technical-manifest.json)
and [evidence report](../implementation/organization-claims-intake-execution.md)
separate the delivered intake slice from full commercial Claims acceptance.

## 2026-11-21 — Admin Portal initial authentication boundary

REQ-V3-BC-031 / Spec027: frontend contract slice only, not full acceptance.
New `/admin/login` uses accepted SYSTEM auth/CSRF/refresh/current-account/logout;
no demo ADMIN, Customer or SUPPORT-purpose Staff substitution. Frontend contract
tests: 11 Admin + 4 Staff + 19 Customer = 34 PASS. Intercepted browser tests:
7 Admin + 36 Customer/Public = 43 PASS; these are not live Backend/PostgreSQL UAT.
Typecheck, lint, demo build and browser-owned Customer build PASS. Backend,
historical migrations, real account grants and SYSTEM activation unchanged.

REQ-V3-BC-031 / BC-035: business-read authority and scoped KPI/drill-through remain
AWAITING_TECHNICAL_APPROVAL; no canonical task marked DONE. See
[bounded contract](../implementation/admin-dashboard-contract.proposed.md) and
[execution evidence](../implementation/admin-portal-execution.md). No claim that
Identity-management grants authorize Carrier/Finance metrics, no simulated network
as official network, and no UNPAID-as-revenue inference.

## 2026-11-22 — Owner-approved bounded Admin source/test delivery

REQ-V3-BC-031 / BC-035, ADM-02–08:
**ADMIN_DASHBOARD_SOURCE_TEST_READY**. The exact-hash Owner approval supersedes
the earlier pending technical decision above; original contract bytes preserved.
Six persisted read permissions, six GET APIs, owner-local public ports composed
in one read-only repeatable-read callback, exact canonical Booking/Parcel/UNPAID
metrics, authenticated15-minute same-cohort drill-through and responsive Admin UI.
No implicit business permission from Root/IAM, Merchant, Customer or CSKH authority.

Observed: complete Backend H2730PASS/17 profile SKIP after Windows Temp ACL rerun;
Architecture23PASS included. Isolated PG18 Admin/security/Identity12/12PASS and
additional Customer/CSKH HTTP regression2/2PASS; actual HTTPS Browser4/4PASS.
Frontend contracts40PASS and intercepted Customer/Public/Admin UI47PASS; lint,
typecheck and both build modes PASS. Report-policy: original127 unaffected methods
PASS, seven inventory-affected methods plus two new negatives rerun9/9PASS; no
single-run full-policy PASS claim. Implementation validator zero errors, semantic
ownership CONSISTENT, ten preexisting broken links retained. No full PG/CI claim.

Source/test tasks ADM-01–08 DONE within this bounded approval. Full BC-031/035
acceptance, real Admin onboarding/deployment and unsourced business workflows are
not inferred. Merchant submission/review, official network, advanced lifecycle,
SLA/priority, collection/COD/reconciliation and absent telemetry remain unavailable.
All37 migrations and original WIP preserved; no real account/grant/SYSTEM activation
or demo/runtime change. No commit/push/merge.
See [execution evidence](../implementation/admin-portal-execution.md) and
[ADR-0016](../architecture/decisions/ADR-0016-bounded-carrier-admin-reads.md).

## 2026-11-22 — Admin real-onboarding readiness boundary

Previous ADM-01–08 source/test acceptance remains unchanged. Real Local/Test
onboarding is BLOCKED_AUTHORITY: ordinary provisioning/invitation admits only the
management pair, not the read-only Admin set. A first SYSTEM realm also needs a
genuine initial verification path, not fixture activation. No existing Customer,
Staff or Root is converted or granted new privileges.

[One technical delta](../implementation/admin-onboarding-technical-review.md)
specifies proposed V39 core issuance/verification and separately sensitive optional
V40 first bootstrap for a NEW isolated realm only. Neither is implemented/approved
by this preparation. The [runbook](../implementation/admin-local-readiness-runbook.md)
and [coverage](../implementation/admin-local-functional-coverage.csv) distinguish
DONE source capabilities from BLOCKED real UAT and UNAVAILABLE business sources.

Read-only Docker discovery found the existing demo container exited; SQL/Flyway/
realm state was not reverified. No container start, database/Root/grant/flag/runtime
change or Git publication.46 WIP files and37 migration hashes preserved. Manifest
and Markdown/CSV consistency checks run; no repeated old suite or fabricated live
onboarding/rollback result. ADMIN_DASHBOARD_LOCAL_UAT_READY is not claimed.

## 2026-11-22 — AON Option B source/test starts, narrow ACL dependency blocked

Historical start checkpoint below is superseded by the source/test closure at
the end of this section; its failed evidence is preserved.

Owner approved exact manifest025ae708... for V39/V40 source/test.51 WIP paths and
all37 prior migrations preserved. Fixed NOLOGIN prerequisite generators have
4/4 Python checks PASS; existing outer ownership/bootstrap hooks remain intact.
New V39 schema/guard prototype and two mandatory migration/regression cases are
WIP, not complete implementation. V40/operator/HTTP/Browser remain unfinished.

PG18 TDD observed missing target40; a trigger NEW-record error was corrected.
Catalog tests then caught ineffective ACL-after-owner-transfer; fixing order
correctly revoked PUBLIC access but exposed a legitimate Staff writer call denied
by local_admin_registered. The mandatory focused regression remains FAIL and
blocks source/test readiness. No test/assertion bypass or extra ACL was applied.
Automatic review rejected a broader SECURITY DEFINER/xmin guard rewrite; it was
not applied. See [execution](../implementation/admin-onboarding-execution.md) and
[exact AON-ACL-01 proposal](../implementation/admin-onboarding-staff-predicate-acl.delta.md).
No real grants, Root/realm activation, demo/Production migration or publication.

### AON Option B closure — ADMIN_ONBOARDING_SOURCE_TEST_READY

Exact immutable parent manifest025ae708... and Owner-approved AON-ACL-01/02
implemented within source/test boundary. V39/V40 + dedicated offline Admin/Root
operators + protected SMTP + real Identity activation/SYSTEM session + activation
UI and Dashboard now have actual owned PostgreSQL18/HTTPS fixture evidence.
No rejected broad definer/xmin provenance rewrite was used.

AON-T-01–10 PASS: current physical binding/ACL/direct-DML denial, transactional
proof/outbox/audit/receipt, replay/current revoked operator/concurrency, quotas,
genuine proof before V4 realm activation, six READ APIs/snapshots and terminal
disable/revocation. Consolidated41/41 PG cases plus final affected5/5 PASS;
actual HTTPS Browser5/5, frontend unit21/21/UI13/13, typecheck/lint/two builds PASS.
Final fresh H2 collector731 PASS/17 expected skips, architecture23/23,
report-policy136/136, prerequisite4/4 and contract validator530/530 PASS.
Repository ownership CONSISTENT; ten preexisting link findings retained.
Privacy audit and owned test-resource absence checks PASS.

Final DTO Unicode validation was TDD RED→GREEN within approved exact UTF8/no-NUL
contract. A mixed-report H2 collection was rejected, preserved and rerun with
fresh build output; no test/collector weakening. Historical ACL failures remain
evidence, not relabeled PASS. Complete gate mapping, source hashes and commands:
[execution](../implementation/admin-onboarding-execution.md).

All51 starting WIP archive entries and37 prior migrations verified unchanged;
parent manifest bytes preserved, no V33 placeholder. Branch/HEAD unchanged,
no staged changes or Git publication. No demo/shared/Production mutation, real
Root/Admin/grants/operator membership, deployment or feature activation.
Real isolated target/operator/selected READ set and controlled-mailbox UAT remain
the next separately authorized deployment dependency; runbook/coverage prepared.
No full PostgreSQL-suite, GitHub CI or ADMIN_DASHBOARD_LOCAL_UAT_READY claim.

### Admin isolated Local/Test preparation — exact execution approval pending

Owner authorized new empty infrastructure and consolidated approval preparation.
Created only container `argopost-admin-uat-pg18-15f3f2a22479`, new dedicated volume
and DB `argopost_admin_uat_15f3f2a22479` on127.0.0.1:5543. Pinned PG18.6 healthy,
physical OID/system identifier verified; zero app tables/custom roles/Flyway history.
Baseline custom dump/list PASS; restore rehearsal NOT RUN. Gmail verified STARTTLS
TLS1.3 handshake only, no AUTH/email. Existing trusted localhost cert read-only;
new target keyrings/config private and all Admin flags off. Owner-selected Root/
Admin mailboxes are private/hash-bound, not stored in Git. No application/source
logic, old migration, demo/runtime, existing Root or grant changed.

[Exact target/operator approval record](../implementation/admin-uat-deployment-approval.md)
binds container/volume/database/realm, distinct pending operator logins/memberships,
selected six READ grants, private mailbox selection, source/JAR checksums and safe
rollback/UAT sequence. It remains PENDING OWNER APPROVAL per Owner directive step5.
No privileged bootstrap, migration, membership, provisioning, SYSTEM activation,
application deployment, SMTP delivery or real Browser UAT before that decision.
No repeated already-passing source suites or false Local UAT READY/CI claim.

### Admin real target deployment — partial execution and runtime blocker

Owner approved immutable deployment manifest9e0773d7...; no repeat deployment or
technical approval is needed.12 integrity checks PASS. CRLF executable SQL matches
JSON hashbb9792c0...; stale Markdown LF hash corrected without editing SQL/manifest.
Exact recovery restore PASS;11 new roles/six custom memberships audited;39 migration
versions1–40 except33 applied successfully; physical environment bound canonically.
Initial Root `b7d9f111-db7e-4374-a412-3b84dbe74eec` is pending, generated by actual
canonical provisioning. Same request replay returns same result. SYSTEM remains
unactivated; no dedicated READ Admin or genuine mailbox acceptance yet.

HTTPS Backend startup failed binding Hikari data-source properties to an already
sealed pool. Extra underscores in compound Hikari environment names are the
bounded candidate cause; correction and verification have NOT run. Automatic
approval review failed from usage limit before executing that config patch/restart.
No bypass, alternate privileged edit or false retry PASS. Workspace evidence and
coverage updated; source/JAR and historical migrations preserved. See
[actual execution](../implementation/admin-uat-deployment-execution.md).
Real SMTP delivery/login/Browser/permission/rollback acceptance remains incomplete;
ADMIN_DASHBOARD_LOCAL_UAT_READY and GitHub CI PASS are not claimed.

### Admin isolated live UAT closure — ADMIN_DASHBOARD_LOCAL_UAT_READY

Subsequent PR51 integration initially failed17 PostgreSQL regression cases from
stale37-migration/140-table inventories and incorrectly incremented repeat-migrate
assertions. Three representative isolated cases reproduced all three expected/
actual mismatches. Test-only correction retains exact ownership, history, data
and no-op guarantees; no migration/runtime/authority change. Required CI must
verify the corrected revision independently of earlier bounded UAT acceptance.

Supersedes the historical runtime blocker above under exact Owner deployment
manifest9e0773d7... on127.0.0.1:5543/argopost_admin_uat_15f3f2a22479.
Automatic review restored; bounded Hikari config correction succeeded, actual
pool4/2000ms and JDBC PG18 runtime role verified.39 migrations validated;12 callable
SQL privilege denials and20 function ACL signatures verified. Real Gmail delivery,
Owner genuine Root/Admin verification, canonical SYSTEM activation and six READ
Admin admission observed. Root retains only IAM, no implicit Dashboard access.

Real isolated Chrome/HTTPS UAT23/23 PASS: six API outcomes, actual empty source
cohort and same-snapshot drill, filters, responsive states, session refresh,
canonical Finance reduction/restoration with genuine re-logins, target-only
flag-off denial/restore, natural915039ms access expiry, valid refresh recovery and
actual logout/protected-route/API denial. No fake clock or deadline mutation.
See [execution](../implementation/admin-uat-deployment-execution.md) and
[coverage](../implementation/admin-local-functional-coverage.csv).

Six operator receipts have audit references; exactly two verified accounts,
Root one IAM/Admin six READ grants; mail payloads erased.575 source fingerprints,
37 historical migrations and original51-entry WIP ZIP CRC/hash preserved.
Implementation validator PASS/ownership CONSISTENT;10 preexisting links retained.
No source/JAR alteration in deployment, no staged changes or commit/push/merge.
Demo/shared/Production unchanged. Readiness is bounded to this real empty cohort:
positive-data aggregation NOT VERIFIED; missing canonical Merchant/Network/Carrier/
SLA/Finance/telemetry sources remain UNAVAILABLE. No full PG suite/GitHub CI claim.

### Internal Administration Console restructuring — 2026-11-23

Owner's two complete DOCX sources reconciled to23 business modules and9 parent
groups. See [coverage CSV](../implementation/admin-console-functional-coverage.csv),
[architecture](../implementation/internal-web-admin-architecture.md),
[roles](../implementation/admin-console-role-capability-mapping.md) and
[execution evidence](../implementation/admin-console-implementation-execution.md).
ADR0018 accepts the shared UI boundary with separate canonical admissions.

InternalApp/InternalShell now serve Admin and actual STAFF/SUPPORT workflows;
Operations remains unavailable, cross-purpose switching denied. Six Dashboard
tabs reuse approved context/aggregate/list/platform reads and snapshot/cohort
rules; own account context and read-only Shipment/Finance/platform views work.
No new Backend production API/DTO/permission/schema or business-source records.

Final frontend unit30/30, UI22/22, architecture/aggregation28/28 PASS. Eight focused
PG18 cases all have a passing relevant run: initial7/8 plus corrected Admin/Staff
HTTPS2/2; final Admin HTTPS1/1 with5 Browser cases PASS after visual corrections.
Initial failures remain documented. Validator PASS, ownership CONSISTENT;39 SQL
hashes, original51-entry archive and approved manifests preserved. No full suite,
current-revision CI or new real-target deployment claim; HEAD248d651 unchanged.

Shared shell and existing read slice source/test READY; full ADM-01 and console
remain PARTIAL. Role-code collision, contexts/scopes, missing canonical sources
and all6 proposed extensions are tracked in one
[unapproved amendment](../implementation/admin-console-contract-amendment.proposed.md).

### Administration P0 contract consolidation and READ refinement — 2026-11-23

See [P0 readiness](../implementation/admin-p0-contract-readiness.md),
[bounded manifest](../implementation/admin-p0-implementation-manifest.proposed.json)
and [execution evidence](../implementation/admin-p0-implementation-execution.md).
IWA-01/02 common linking/discovery is deferred; existing SYSTEM/STAFF/Customer
admissions remain separate. Role semantic aliases resolve documentary R28–R32
collision without changing IDs or grants. New Merchant submission/review/atomic
activation, purpose-bound step-up, scoped governance and metadata v2 remain
PROPOSED and require the single exact-manifest approval.

Existing Admin READ source improved with calendar bucket validation, correct
grain spark labels and keyboard-accessible permission-aware tabs. Current unit
32/32, UI24/24, lint/typecheck/build and real PG18/HTTPS Admin Browser5/5 PASS;
granular permission/snapshot focused PG cases2/2 PASS. Initial2/3 PG attempt and
test navigation synchronization correction remain recorded. No full-suite/CI or
new real-target deployment claim. P0-T-01–15 for new authority remain NOT RUN.

All23 module coverage rows retained:8 PARTIAL,5 BLOCKED,3 UNAVAILABLE,1 MISSING,
6 PROPOSED; no new fully complete module. No new Backend production API/schema,
permission/grant, migration file, policy publication or demo/UAT mutation.39 SQL
files and approved parent manifests preserved; WIP archived before edits. No
commit/push/merge. Next work depends on consolidated technical approval, not
repeat approval of accepted READ/UI functionality.


### Administration P0 implementation - Identity bridge / masked Oversight,2026-11-23

Owner exact-manifest approval90c795bd... and P0-BC-01/02 are recorded in
[active execution evidence](../implementation/admin-p0-source-test-execution.md).
P0-IMPL-01 and02 core DONE;06.1 masked Shipment Oversight DONE. This supersedes
only the approval-pending status above, not its historical evidence. Current
SYSTEM/STAFF/Customer admission stays separate; no new Identity role/grant code.

New V41 contains three purpose-bound proof/attestation/receipt tables. Focused
PG18 evidence covers SMTP payload clearing, genuine confirmation, exact email
consumption, wrong account/session/application, replay, quota, expiry/tamper,
concurrency, direct-DML receipt binding and physical transaction suspension.
68 architecture/security/SMTP unit regressions PASS; frontend26 units and23 UI
units PASS; actual PG18/Spring HTTPS Browser6/6 PASS includes immutable Parcel and
intake detail with no contact or private-document payload. See execution report
for exact commands/artifacts and retained failed attempts.

No ADM module status promoted to fully complete. ADM-08 now has a source-backed
masked detail in addition to the same-cohort list, but advanced Carrier lifecycle
remains unavailable. ADM-02/03 await V42/V43; ADM-01 v2 metadata/scope/queue is
incomplete. Full P0-T-01..15, current GitHub CI and real-target UAT are not claimed.
Historical39 SQL files, approved manifest and WIP archive retain SHA/CRC integrity.
No demo mutation or commit/push/merge. Exact offline receipt canonicalization
[P0-OP-01](../implementation/admin-p0-offline-receipt-digest.delta.md) was subsequently approved by Owner for source/test;
no unapproved key/authority workaround was implemented.


P0-IMPL-05.1 subsequently DONE: approved P0-CUST-04/05 Business Contact request and
confirmation HTTP endpoints now enforce current Customer admission, editable
self-owned Draft, strict payload/idempotency, CSRF, proof purpose and protected
SMTP. Two focused PG18 HTTP/quota tests PASS;23 architecture and3 configuration
negative tests PASS. Production/default-off/V41 startup checks added without
changing existing Customer activation or any runtime flag. Applicant proof UI
and submission are still incomplete; this does not make ADM-02 READY.


### V42 Merchant Governance continuation -2026-11-24

[Current execution](../implementation/admin-p0-source-test-execution.md): actual
private evidence, Business Contact consume, immutable Submit, scoped assignment/
BEGIN/Request Information, archive/withdrawal and protected audit/replay implemented.
Eight focused PG18/legacy tests PASS; frontend24 unit and38 UI-unit tests PASS.
These are component gates, not Full P0 acceptance or a deployed feature.

New negative test FAILS both substituted-context denial assertions;
[P0-CTX-01](../implementation/admin-p0-context-ownership.delta.md) proposes exact
Identity-issued-context checks. [P0-BC-03](../implementation/admin-p0-submitted-contact-fact.delta.md)
proposes authoritative submitted contact fact reads. Both remain unimplemented
pending exact Owner decisions. V42 is not READY; V43, final decision/activation,
v2 dashboard/queue and full P0 HTTPS remain incomplete. No approved manifest,
V1-V41, runtime flag, real grant/database or Git publication changed.


### P0 remediation continuation2026-11-24 (supersedes pending status above)

Owner approved P0-CTX-01 and P0-BC-03 exactly for isolated source/test. Both are now
implemented and have passing focused PostgreSQL evidence; the original FAIL
artifact remains historical. Identity owns exact context/source/lifetime checks;
Merchant consumes those before reading actor/scope. Business Contact submitted
fact readers preserve authoritative verification and historical TTL semantics.
V42 now additionally verifies immutable fact/content, resubmission revision2,
complete READY, audited evidence disclosure, scoped queue/context/revisions and
independent rejection with canonical consumed proof, rollback and receipt replay.
Execution artifacts/counts are in [source/test report](../implementation/admin-p0-source-test-execution.md).
These component passes do not complete V42/P0: remaining APIs/UI/concurrency,
V43 atomic activation/lifecycle/notices, metric v2 and full HTTPS E2E are pending.
No historical migration, approved manifest, real target or Git publication changed.

### P0-POL-UX-01 approved implementation continuation (2026-11-24)

Owner approved the exact self-owned requirements API and structured policy
statements for isolated source/test. Original publication consentText and parent
manifest remain preserved. Customer UI now reads the actual policy version,
requires two explicit unchecked attestations, uploads private screened evidence,
and performs versioned draft preparation followed by submit/resubmit. Same-key
lost-response retry preserves the original body/ETag; success requires a canonical
GET reread. No Organization activation or Membership is implied.

Evidence: four newly written transport tests first failed for missing methods
(TDD RED), then nine workflow/contact unit tests PASS. Typecheck and lint PASS.
Three targeted intercepted Customer UI tests PASS, including no-policy denial and
lost-submission retry. Customer build PASS; pre-existing >500kB chunk advisory
retained. These UI units do not replace real PG/HTTPS acceptance.

The first requirements PG run (25ec1f57867c4c2fbc9d0ce6495cdf28) was interrupted
by a Docker InspectContainer hang during fixture cleanup: zero completed fresh
reports, Maven exit1, sourceUnchanged=true. Only the verified owned Surefire JVM
was stopped; no database/container/volume was deleted. Owner restarted Docker;
read-only Engine version29.6.2 responded. Focused rerun
c148f677979a4b66aba768676126abce remains IN_PROGRESS until observed completion.
Full V42/V43/P0 remains IN_PROGRESS; no live target or Git publication changes.


### P0 notice delivery / atomic activation continuation (2026-11-24)

Owner approved P0-NOTICE-DELIVERY-01 without altering parent manifest bytes.
Platform MerchantNoticeMail is implemented by the same SmtpCustomerDelivery
instance/TLS/sendPrepared configuration. Four fixed business status templates
accept no proof/body/HTML override. Isolated SMTP regression artifact
251f80bb318c41a9809629502025e588:14/14 PASS. Provider acceptance is not delivery.
V43 schema/ACL artifact8b339413bc5b4452a9a9729c5a23d3b1:1/1 PASS.
V43 atomic approval, private event-bound outbox, current exact recipient, replay,
rollback and post-commit worker are IN_PROGRESS; no full P0/CI/runtime acceptance.
No shared/UAT database, real grants/email, historical migrations or Git publication.


### V43 current evidence continuation (2026-11-24)

205d9171034c4614b36e1b478912645c: actual HTTPS independent Admin approval and
post-commit existing SMTP loopback1/1 PASS. e27b164838884a52a82d2335f0e09d23:
notification/current context and recipient, forged bindings, self withdrawal/replay,
rollback, concurrent workers and bounded5-attempt recovery1/1 PASS. No real mail.
dacdee56e2094385ab59949708850fb8: scoped Organization directory/lifecycle1/1 PASS
(domain); P0-GOV13..16 HTTP and affected Business/Team tests IN_PROGRESS, not DONE.
P0 metadata v2, scope snapshots, canonical queue/audit/work readers and full P0-T
acceptance remain pending. No full PostgreSQL suite/GitHub CI/runtime UAT claim.

### Owner local preview while P0 is paused (2026-11-24)

Launcher `start` now uses a SHA-pinned previously verified Backend and the existing
V35 demo database without build/migration. Synthetic focused PowerShell tests,
actual HTTPS startup/status and read-only V35 history verification PASS. Existing
PID evidence archived; no P0 migration, new grants or Admin UAT mutation. See
[local demo checkpoint](../implementation/local-demo-start-checkpoint.md). This is
runtime readiness for preview, not acceptance/deployment of unfinished V41–V43.


### P0 resume: V43 conflict guards, scoped Audit and canonical facts (2026-11-24)

Exact activation SQL conflicts map to approved finite409/422 problems; unrelated
SQL/security failures still fail closed. Actual PG18 legacy clearance and
concurrent opposite-decision tests PASS (e399b5164d764ca096ee3d5fa7477b55), activated
legal-key reuse denial PASS (96a23f27ab65467f972969a826a28ac3), rejection notice
commit/replay/after-commit dispatch PASS (1760fb0f4d0648c38fa6d23372d3139b). Test
fixture and compiler failures retained in execution ledger; no assertion relaxed.

P0-READ-02 bounded Audit metadata source/HTTP PASS9b7dace0e2084eb4a7e72ae300567da5;
audit-only role lacks Merchant detail authority, foreign/escaped/revoked access
denies. Frontend typecheck/lint,31 unit tests and6 intercepted UI regressions PASS.
P0-FACTS-CTX-01 Owner approved; canonical first-submission reader/page and genuine
Identity ownership checks PASS832b6846c2414fe0ad6772940f2c6fc1. Extended current
context/physical-source/suspension and original READ/COMMAND assertions plus
Architecture13/13 PASS8b03f519aac54f10b51b2bfd07fdc3c8. Source remains v1-compatible.

Metric core4/4 PASS19da974f92c144d5aeca1ed473fcdad9; later architecture graph failure
retained, helper moved into Workflow and affected rerun tracked in execution
report. No full P0, GitHub CI, deployment or new real-target UAT claim. Parent
manifest unchanged, original103-entry archive SHA/CRC and40 historical migrations
verified. See [current execution](../implementation/admin-p0-source-test-execution.md).

Final affected architecture/metric rerun d4f1b8002ba04ef9bfce4af93198bc91:15/15 PASS,
sourceUnchanged=true. This supersedes the graph failure without deleting history.
P0 remains IN_PROGRESS; no current execution failure is counted as a PASS and no
old-revision CI result is substituted for current source tests.


### Overview ADM-01/17/18 approved-scope checkpoint (2026-11-25)

Executive Dashboard, My Approvals, Operational Risk and Service Health are grouped
under Overview with current permission-aware navigation. Canonical Dashboard v2
first-submission/Shipment/fee snapshots and safe drill-through: PG18 registry/HTTP
5/5 PASS. Work/Audit current identity/scope/eligibility1/1 PASS; architectural
boundary and metric15/15 PASS retained from unchanged dependencies.

Integrated actual HTTPS Customer submission/contact/evidence/consent -> independent
review/decision -> atomic Organization/Initial Owner -> Dashboard/Work/Audit/mail
loopback/mobile/logout PASS. Deterministic advisory-lock contention exposed an
actual session-storage401 misclassification; corrected narrowly to503, invalid
session still401. Final affected runner e341ff862d8b40c09d87fdca83db0892:45/45 PASS
(security44 plus integrated Browser/PG18 case1), sourceUnchanged=true. Explicit UI
retry preserves key/body/ETag and commits once. Original failure evidence retained.

Final lint/typecheck/customer build and targeted Work/Profile/Authority UI1/1 PASS;
only same-policy task.read+application.read can see the approval link. Validator
errors0, ownership CONSISTENT; ten old mobile-path links retained. Manifest,40
historical V1..V41 migration hashes and103-entry WIP archive preserved. V33 absent.

ADM-01 PARTIAL / ADM-17 PARTIAL / ADM-18 PROPOSED: canonical Network/SLA/advanced
Finance/telemetry and Admin notification/MFA/session/preferences/general delegation
contracts remain dependencies. This checkpoint does not accept whole modules,
full P0-T-01..15, GitHub CI or live deployment. No demo/UAT/Production mutation, real
mail/grant, commit/push/merge. See [execution evidence](../implementation/admin-p0-source-test-execution.md)
and [coverage matrix](../implementation/admin-console-functional-coverage.csv).


### PR51 failed PostgreSQL integration correction (2026-11-25)

Run45539754551/HEAD36bb401:1314 PASS,4 failure,9 error,5 expected skips; PR remained
OPEN, no merge occurred. Root causes: old Foundation V40 inventory; schema-owner
facility fixture could not execute the intentionally runtime-scoped V43 origin
predicate; stale Browser menu counts/profile path and ambiguous page-level alert.
Only test fixtures/assertions/selectors corrected. No production ACL, guard, SQL
migration or business rule changed. Focused PG18 scope2/2 and remaining9/9 PASS,
including real HTTPS Customer19/19 and Admin6/6 Browser checks; typecheck/lint PASS.
Exact revision full CI required before merge; historical failure evidence retained
in [execution report](../implementation/admin-p0-source-test-execution.md).


### PR51 CI runtime budget (2026-11-25)

Run45544523333 atb35ab4a was cancelled by the explicit30-minute GitHub job limit,
not a published test-failure result. Increase only PostgreSQL job budget to45
minutes; architecture/H2 stay30. Structural YAML comparison PASS: triggers, steps,
test inventory/assertions, permissions, timeouts within tests and cleanup intact.
No application/migration/runtime change or new full-suite PASS claim. Owner North
Star/AGENTS WIP preserved and excluded; current task remains resolving CI + merge.
See [failure evidence](../implementation/admin-p0-source-test-execution.md).

### ADM-12 Local Docker IAM preview (2026-11-26)

Bounded manual preview for the approved menu6 IAM core: pinned Docker image,
isolated PostgreSQL18, actual SMTP inbox, HTTPS frontend/backend and explicit
offline Root activation. Image build/test-compile/frontend build PASS; Compose
config/health PASS; premature realm activation rejected. Separate fresh Docker
project passed real Root invitation acceptance and explicit activation, then the
existing genuine HTTPS Edge provisioning/resend/activation/login/disable/reactivate
scenario (1 PASS/0 non-pass) with TLS preflight; repeat setup preserved state.
Only the owned validation stack/volumes were removed. User preview Root remains
pending for manual password selection. S3 bucket/region are not provisioned and
uploads were not verified. This is test packaging, not Production or full menu6
acceptance. [Runbook](../runbooks/local-iam-docker.md),
[scope/evidence](../implementation/admin-personnel-security-v1.md#local-docker-preview--2026-11-26).

### ADM-12 navigation after Dashboard context failure (2026-11-26)

Corrected Dashboard shell presentation: an authenticated IAM session retains its
navigation when the independent operational context returns403/404/503; Refresh
retries context, source errors are not mislabeled as denied access,401 still
invalidates the session. Pre-fix404 reproduction failed as expected; post-fix
Dashboard/IAM UI units38 PASS, lint/build/typecheck PASS. Fresh owned Docker
validation with real Root invitation, explicit activation and HTTPS Edge IAM
lifecycle1 PASS now includes failed Dashboard -> IAM sidebar navigation. Updated
user preview healthy with existing volumes retained. No new permissions, backend
or migration changes. [Evidence](../implementation/admin-personnel-security-v1.md#dashboard-fallback-preserves-the-iam-session--2026-11-26).

### ADM-12 Owner manual checkpoint (2026-11-26)

Owner reported successful completion of the guided manual IAM check: reopen the
corrected workspace, member login in a private window, Root disables the member,
the member session returns to login, Root reactivates, fresh member login succeeds.
Recorded as Owner-reported manual PASS for this sequence; automated results remain
the separate evidence recorded above. Full menu6/spec acceptance and outstanding
IAM fault/concurrency/rotation gates are unchanged. Staff/site, ADM-15 and ADM-23
remain contract-dependent. [Checkpoint](../implementation/admin-personnel-security-v1.md#owner-manual-iam-verification--2026-11-26).

### ADM-12 Staff reader proposal and IAM worker fault coverage (2026-11-26)

Owner requested continued menu6 work. Source review verified V36's existing
SUPPORT principal/runtime SELECT; employment/site governance has no accepted
source contract. Prepared [D4](../implementation/admin-staff-directory-local-test.proposed.md)
with an [exact OpenAPI proposal](../implementation/admin-staff-directory-contract.proposed.json)
for two masked Local/Test read APIs. Status PROPOSED, not an implemented or
accepted Staff directory, permission expansion or Spec027 completion.

Approved IAM worker test coverage increased3->7 methods: provider outcomes and
delivery closure, provider exception, lost acknowledgement without same-attempt
resend, scheduled maintenance while SMTP blocks and binding revocation denies
issuance. IAM unit22 PASS/0 failures/errors/skips; report inventory controls8 PASS.
Both report modes require exact method inventory. Proposal structural/ref/link
checks PASS; accepted Identity API fingerprint unchanged. No production source,
DB migration, grants, Docker runtime or S3 change; actual PG fault/race/rotation
acceptance remains open. [Evidence](../implementation/admin-personnel-security-v1.md#staff-directory-review-and-iam-worker-fault-gates--2026-11-26).

### ADM-12 D4 detail lookup and paused list (2026-11-26)

Owner approved D4A–D4C, then retained original D4B and paused list audit after its
Realm target conflicted with V3's account FK. D4B-1 alternative was not chosen.
Detail GET and Staff CSKH lookup by UUID now use shared exact current IAM admission,
matching physical Admin/Staff bindings, backend-masked email, canonical Staff
states and atomic immutable detail audit. No employment/site/MFA/session facts
or Staff mutation granted. List remains503 with no source read or audit bypass.

Final focused backend114 PASS; D4 unit+PG13 PASS including real SMTP/canonical
Staff activation and HTTPS Edge detail/revocation scenario1 PASS; parser/session
units33 PASS; Personnel+Staff UI18 PASS plus final4 Staff UI PASS; report controls9
PASS; contract48 PASS. Build/typecheck/lint/Docker health PASS; credential scan and
owned validation-resource absence checks PASS within their recorded limits.
First2 PG fixture errors and1 initial UI locator failure retained with corrections
in [evidence](../implementation/admin-personnel-security-v1.md#d4-implementation-with-owner-paused-list-audit--2026-11-26).
Accepted Identity contract and historical migrations unchanged. Docker preview
preserves user data and Staff binding stays disabled. Detail source/test verified;
list/full D4/menu6/Spec027 acceptance unclaimed. [ADR-0021](../architecture/decisions/ADR-0021-local-staff-directory.md),
[runbook](../runbooks/local-iam-docker.md#staff-cskh-sau-d4).

### ADM-12 separate Staff Docker manual preview (2026-11-26)

Owner authorized the next isolated runtime step. New Staff Compose overlay and
launcher use their own image/project/volumes/9443+9025, fresh approved LOCAL Staff
binding, pending Root/Staff and real protected invitations. Existing Staff
activation/authentication/sender and D4 detail read are reused. Explicit persisted
mode prevents conversion of the existing IAM8443 stack; no business grants or
automatic password/verified/realm seed. List audit remains paused.

Focused backend32 PASS; inventory controls8 PASS; build/config/health PASS.
Fresh owned Docker+Edge/TLS run passed actual Root/Staff mail/UI activation,
separate login, masked detail/reload/mobile, secure cookies, cross-audience401,
foreign404, paused list503, mode mismatch and premature activation denial.
Validation resources removed; real user Staff preview restart preserved pending
accounts and both letters. Prior IAM preview stayed healthy. Limited actual
credential scan PASS. First test-client certificate trust failure is retained in
[evidence](../implementation/admin-personnel-security-v1.md#separate-staff-docker-manual-preview--2026-11-26).
Manual verification is pending Owner action, not full menu6/Spec027 acceptance.
[Runbook](../runbooks/local-staff-docker.md).

### ADM-12 delegated verification and ADM-15 next packet (2026-11-26)

Owner delegated Staff verification. Fresh owned Docker+PG+Edge/TLS checks PASS
under `argopost-staff-check-960b32cca58a`; reusable explicit local runner added at
`scripts/dev/verify-staff-docker.mjs` and executed successfully under
`argopost-staff-check-f9f14d075257`. Actual SMTP/activation, separate sessions,
masked detail, cross-audience401, paused list503, foreign404, secure cookies,
reload/mobile/storage and bootstrap denial checks passed. Validation resources
removed; user previews/invitations/password choice preserved. This records the
agent's integration test, not Owner manual or full-menu acceptance.

Prepared [D5 own SYSTEM event history](../implementation/admin-security-events-local-test.proposed.md)
and [proposed contract](../implementation/admin-security-events-contract.proposed.json)
for ADM-15. Status PROPOSED, awaiting explicit permission/API review; no runtime
event reader or broad audit authority implemented. Proposal checks30 PASS at
schema/reference level only. [Evidence](../implementation/admin-personnel-security-v1.md#owner-delegated-staff-verification-and-next-adm-15-contract--2026-11-26).

### ADM-15 D5 own SYSTEM history (2026-11-27)

Subsequent Owner direction authorized D5A–D5C; [ADR-0022](../architecture/decisions/ADR-0022-own-system-security-events.md)
supersedes the preceding pending-proposal status for this bounded packet.
Current exact IAM can read only its own canonical SYSTEM session events through
`GET /api/v1/admin/security-events`. Closed ID/type/time DTO, bounded UTC/filter/
keyset query and one atomic self-target read audit reuse existing admission/DB
privileges. Default-off runtime; explicit isolated Local/Test Docker opt-in.
Frontend provides **Sự kiện của tôi**, unavailable/empty separation and safe
late-response handling. No other-user audit or incident authority added.

Focused backend34 PASS, final D5-only11 PASS; genuine PG1 PASS with actual session
replay/logout and transaction fault/expiry rollback; frontend units33 PASS;
Personnel+D5 UI18 PASS and final D5 UI4 PASS; inventory controls9 PASS; contract31
PASS, Identity550 PASS; lint/build/Docker PASS. Fresh owned Edge/HTTPS/PG/SMTP
scenario passed own history, Staff401, actor override400, filter/mobile and prior
Staff isolation. Owned resources removed; user data preserved. Initial failures
and bounded privacy/fingerprint checks are retained in
[evidence](../implementation/admin-personnel-security-v1.md#d5-own-system-session-history--2026-11-27).

COMPONENT_SOURCE_TEST_READY only for the approved D5 subset. BC043/313/314,
full ADM-15/Spec027/menu6/platform acceptance remain open; D4 list audit paused.
[Contract](../../contracts/admin-security-events/README.md),
[runbook](../runbooks/local-security-events.md).

### Menus6–9 core-first: ADM-17 account and ADM-14 availability (2026-11-27)

Latest Owner direction prioritizes a connected core across menus6–9 before deeper
per-menu completion. Source Full Admin paragraphs0097–0126 require nine parent
menus; the prior eight-group UI is corrected while retaining all23 ADM IDs and
Overview shortcuts. ADM-17 paragraphs0602–0624 map to own account/context/grants,
help/logout and independently authorized work. New IAM account screen reuses the
accepted Feature002 `/auth/me`, with masked immutable projection and subject/
authorization consistency; it does not require Dashboard admission or inherit
task/audit/technical/Staff authority. Existing scoped Dashboard work remains.

ADM-14 paragraphs0522–0546 map to the existing platform availability contract.
Its direct technical page now reads independently from business aggregates;
missing telemetry remains unavailable and failed refresh clears the old result.
No new API/DB/ACL/role or policy. ADM-16 Merchant audit and ADM-17 work are reused
and freshly verified at their existing scope, not reclassified as general IAM audit.

Unit40 PASS; affected UI29 PASS and unchanged Personnel/D5 UI19 PASS; lint/
typecheck/both builds PASS. Real PG2 methods PASS with6+1 genuine HTTPS browser
cases, including technical health, Customer→independent review/decision→work/
audit/SMTP. Owned Docker check PASS for IAM own profile/nine menus/mobile/reload/
security link/work denial plus prior Staff/history protections. Initial broad UI
selector and missing Chromium executable failures are retained and corrected;
Windows uses installed Edge, with unchanged strict TLS checks. User Docker data
preserved; owned resource absence, bounded credential scan and fingerprints PASS.
[Evidence and commands](../implementation/admin-personnel-security-v1.md#core-implementation-checkpoint--menus79-and-existing-menu8),
[runbook](../runbooks/admin-core-menus-6-9.md).

Only the recorded components are source/test verified. Full menus6–9/Spec027 and
shipment E2E remain unaccepted. General IAM audit and operational integration/job
readers still need exact reviewed contracts; Staff list audit remains paused.

### D7 ordinary IAM operations readers — proposal only (2026-11-27)

Next Owner continuation maps ADM-12 provisioning/access history, ADM-14 truthful
integration observation and ADM-16 scoped Identity trace to existing Identity
outbox plus current-actor administration audit. No reader is yet approved by
Spec002/027 or the existing D5 own-session capability. Prepared
[D7A–D7C](../implementation/admin-iam-operations-read.local-test.proposed.md)
and [exact two-GET proposal](../implementation/admin-iam-operations-read.contract.proposed.json).
Restricted current ordinary target, current IAM, no cross-actor history, closed
secret-free projection, atomic account-target read audits and default-off physical
Local/Test gates are explicit. Staff list audit remains paused.

Proposal validation114 PASS/12 mutation controls/9 schemas/7 links; accepted
Identity fingerprint unchanged. No runtime/DB/browser claim or new permission,
schema, accepted API, sender/Docker change. Status PROPOSED_NOT_APPROVED;
[evidence](../implementation/admin-personnel-security-v1.md#d7-next-core-readers--review-preparation-2026-11-27)
and [validator](../../contracts/iam-operations-review/README.md). Owner review of
this specific capability/wire is the next gate, not another approval of prior work.

### D7 approved ordinary IAM operations core (2026-11-27)

Owner explicitly approved D7A–D7C; [ADR0023](../architecture/decisions/ADR-0023-ordinary-iam-operations-read.md)
and [accepted contract](../../contracts/openapi/admin-iam-operations.yaml) supersede
the preceding proposal gate. ADM-12/14/16/17 source mapping remains bounded to
ordinary IAM target delivery state and current-actor administration events.
Exact current SYSTEM IAM, target/Realm exclusions and final transactional checks
reuse existing admission. No secret/contact/reason/correlation projection;
account-target read audits satisfy current FK. Default-off physical Local/Test
configuration and explicit Docker opt-in, without schema/ACL/grant/sender changes.

Menu6 eligible detail links→menu7 latest invitation metadata→menu8 own operations
with bounded filter/keyset→menu9 current account/logout works through real
PG/SMTP/HTTPS/Edge on owned Docker validation. SENT is provider acceptance only;
empty/null/unavailable are distinct. Other roles retain separate technical/work/
Merchant-audit admission; Staff list audit remains paused.

Focused backend41 PASS checkpoint and10 D7 unit methods after HTTP preflight;
three distinct real PG cases PASS across two2-case final runs, including locked
source timeout/recovery, stopped-delivery persisted read, audit/expiry rollback
and concurrent reader revocation/advisory serialization. Frontend44 unit/4 final
D7 UI PASS; existing UI evidence retained with scope; lint/typecheck/build/Docker
PASS; report controls10 PASS. Contract127 PASS is structural evidence only.
Bounded scan51 diagnostics/49 actual fixture values PASS;34 source fingerprints,
unchanged Identity API/42 historical migration contents, owned cleanup and user
data preservation PASS. Initial failures and real small-fixture plan/scale limits
are recorded in [evidence](../implementation/admin-personnel-security-v1.md#d7-approved-implementation-and-verification--2026-11-27).

COMPONENT_SOURCE_TEST_READY only for approved D7. No full menus6–9/Spec027,
Production or platform acceptance claim. [Runbook](../runbooks/local-iam-operations.md).

### Menu9 account navigation and proposed D8 configuration read (2026-11-27)

Historical pre-approval checkpoint; current D8 implementation is recorded below.

ADM-17 → `AdminWorkCenter.tsx` → existing account/work source: keyboard roving
focus and tab/panel binding; duplicate/unknown/foreign query denied before work
mount; selecting a known tab recovers. No authority expansion or new API.
Edge intercepted-fixture UI suite27 PASS (two new cases), lint and both build
modes including typecheck PASS. Backend/PG/Docker not rerun for UI-only change;
existing preview images not rebuilt. [Evidence and limits](../implementation/admin-personnel-security-v1.md#menu9-work-center-hardening-and-d8-review-packet--2026-11-27).

ADM-13 registry/environment → Spec027 BC350/351 → proposed platform public source
and workflow read → **BLOCKED_CONTRACT / NOT_IMPLEMENTED**. [D8 packet](../implementation/admin-platform-configuration-read.local-test.proposed.md)
defines current dedicated Admin entry+technical authority, eight immutable startup
flags, explicit source gaps and closed GET/DTO/errors. [Review controls](../../contracts/platform-configuration-review/README.md)
are proposal-only structural/negative/mutation evidence, not runtime acceptance.
Current controls112 PASS, including15 mutations/7 schemas; prior34 selected D7
source fingerprints and Admin source DOCX fingerprint remain unchanged.
No feature write, rollout, approval, audit write, migration, grant, accepted
permission/API change or full menu/Spec acceptance. D4 list audit stays paused.

### D8 approved readonly startup configuration inventory (2026-11-27)

ADM-13 registry/environment + ADM-14 technical observation → bounded Spec027
BC350/351 support → [ADR-0024](../architecture/decisions/ADR-0024-local-test-startup-configuration-read.md)
/ [accepted GET/DTO](../../contracts/openapi/admin-platform-configuration.yaml).
Current dedicated SYSTEM entry+technical → public Platform immutable snapshot of
eight allowlisted non-secret booleans → Workflow readonly RR composition →
`/admin/platform/configuration` → health → own account/logout. LOCAL/TEST physically
bound, SANDBOX/direct TLS, default off; no permission union, new SQL/grants/read
audit, idle writes, flag mutation or inferred health. Staff-list audit paused.

Focused backend35 PASS checkpoint plus six-case final HTTP (36 distinct methods),
final real PG3 PASS, frontend17 units, existing Dashboard27 UI + final D8 four UI
PASS, lint/typecheck/build both modes, contract/schema controls and10 focused
report inventories PASS. Real owned Docker/PG/SMTP/HTTPS/Edge dedicated invitation,
activation/login/read/refresh/filter/mobile/keyboard/health/account/logout PASS;
IAM403/entry-only403/Staff401. Customer audience denial is a focused signed-bearer
guard test, not Customer signup E2E. Actual native DTO validates accepted schema.
Owned PG/native cleanup and bounded privacy/fingerprint/migration preservation
checks PASS. Broad report controls were stopped incomplete after initial stale
inventory failures; corrected focused inventories PASS, no full CI claim.

**COMPONENT_SOURCE_TEST_READY for approved D8 only.** Two user preview images/
grants are unchanged and D8 stays off there. No full ADM-13/BC350/351/Spec027,
menu6–9, shipment/platform or Production acceptance. [Evidence and retained failures](../implementation/admin-personnel-security-v1.md#d8-approved-startup-configuration-read--2026-11-27),
[runbook](../runbooks/local-platform-configuration.md).

### Existing core queue → audit → source navigation (2026-11-27)

ADM-17 own work (0604/0606/0624) → accepted Merchant application read/commands →
ADM-16 approval metadata/source drill-through (0577–0583) → fresh authoritative
application/organization read → own Profile/logout. No new backend wire/grant,
permission taxonomy, SQL/source, audit export or role union. Staff-list audit
remains paused. Closed UI query/date/page binding, explicit applied window,
target-bound response, safe source links and audit-only denial preserve current
scope. Organization deep link avoids directory enumeration; pending lifecycle
intent survives browser Back/Forward query changes with the same retry key/proof.

Nine frontend units PASS;30 distinct Edge UI methods complete across a29-pass
checkpoint and final two-case organization rerun after a corrected fixture enum.
Native PG18.6/SMTP/HTTPS/Edge reviewer flow PASS: queue→review→persisted exact
audit→source→Back→Profile/logout; original DB/foreign/anonymous/mobile/TLS/storage
checks retained. Lint/typecheck/build both modes and two report inventories PASS.
[Evidence and limits](../implementation/admin-personnel-security-v1.md#core-work--scoped-audit--source-navigation--2026-11-27).
This is existing-capability UI/source-test completion, not full menus6–9/Spec027,
shipment or Production acceptance. Preview state and accepted D7/D8 APIs unchanged.

### D9 Admin current-assignment notifications (Owner approved 2026-11-27)

ADM-17 paragraphs0605/0613/0617/0622–0624 → Spec027 current Admin scope + Spec028
committed-fact notifications → MerchantAdminAssignmentNotices current assignment /
ASSIGN_REVIEWER event → Workflow public composition → AdminWorkNotificationReads
closed GET `/api/v1/admin/notifications` → `/admin/account?tab=notifications` → exact
application/current authority → My Queue/audit with separate permissions → account/logout.
[ADR-0025](../architecture/decisions/ADR-0025-current-assignee-admin-notifications.md),
[accepted API](../../contracts/openapi/admin-work-notifications.yaml),
[approved packet](../implementation/admin-work-notifications.local-test.proposed.md),
[runbook](../runbooks/local-admin-work-notifications.md),
[evidence](../implementation/admin-work-notifications.evidence.md).

**IMPLEMENTED_SOURCE_TEST_D9**: 31 distinct backend/architecture/real PG/native
cases PASS across checkpoint + fixture-only focused retest,
40 intercepted UI PASS, six FE unit PASS,22 CI inventory PASS,110 contract checks
and15 mutations; lint/typecheck/normal+Customer build PASS. Current recipient,
same-policy task/read/review, replay/reassign/resubmit, revocation/expiry,
same-session binding, Customer/Staff audience denial, concurrent assignment/
final-scope snapshot409, timeout/deadline503/recovery/no DML are exercised. Native owned
PG18.6/SMTP/HTTPS/Edge without API interception PASS. No Task C containers/volumes
remain after final retest; user preview data/images/grants unchanged (containers
were found stopped when Docker Engine was reopened on resume).42 canonical migration contents,
Identity/D7/D8 accepted wire and canonical Admin DOCX remain unchanged.

No durable/historical inbox, read tracking, new category source, provider, DDL,
new role/code/grant, read audit or idle extension. Flag defaults off; no user
preview activation/rebuild/grant change. Staff-list audit pause remains. Full
ADM-17/Spec027/028, portal acceptance, full CI/merge regression are still open.


### Combined core Admin6–9 regression (2026-11-27)

Existing approved IAM/Staff/own security → D7 delivery/own audit → D8 startup
configuration → D9 current-assignment notifications/work/audit/account flows.
[One-command checker](../../scripts/dev/verify-admin-core.ps1),
[runbook](../runbooks/verify-admin-core.md),
[evidence](../implementation/admin-core-regression.evidence.md).
**PASSED_SELECTED_CORE_REGRESSION**: final15 gates PASS in one invocation,
150 selected backend tests (exact19 existing PG methods, five native Edge groups),
39 FE units,69 intercepted UI units, six validators,22 CI inventory controls,
lint/build both modes and two owned Docker verifiers. Source1,040 files and
existing preview ID/image/status/start snapshots unchanged;42 migrations/Admin
DOCX unchanged; owned execution/project containers/volumes absent. No new API,
permission, source, provider, migration or Production behavior; one D9 UI
teardown fixture and D8 Docker request sequencing hardened without weaker assertions.

Raw partial attempts are retained with their failures; final all-green UUID is
`core-check-2d3f984b-b013-4c20-ba79-083ed3c549c9`. Existing Staff-list audit pause,
D8/D9 default-off, full manual UAT/portal/spec acceptance and unsupported sources
remain unchanged. No user preview restart/rebuild/grant/credential mutation.


### Admin manual UAT sandbox preparation (2026-11-28)

North Star change-based reuse + Admin ADM-12/13/14/16/17 → approved IAM/Staff/D7/D8
runtime → separate owned synthetic manual sandbox. [Launcher](../../scripts/dev/admin-uat.ps1),
[runbook](../runbooks/admin-manual-uat.md),
[manual checklist](admin-core-manual-uat.md),
[focused evidence](../implementation/admin-manual-uat-preparation.evidence.md).
**OWNED_SANDBOX_PREPARED / OWNER_MANUAL_UAT_PENDING**: healthy app/PG/SMTP at
21443/21025, Root and Staff remain pending activation, no password/proof consumed.
Probe verified six negative/ownership cases, stop/resume identity preservation,
owned cleanup/retirement, trusted HTTPS/hostname denial, anonymous401, genuine
pending mail and real Edge login pages. Same public checks pass on handoff target.

All1,040 previous core source files unchanged; existing accepted evidence reused
without full-suite rerun. Two previous preview ID/image/status/start snapshots
unchanged. No new runtime capability/API/schema/permission/provider/grant on user
previews. New Technical actor can be invited only after verified Root/Realm using
existing owned D8 operator; ordinary IAM and Technical/Merchant scopes stay separate.
Manual rows are NOT_RUN; Merchant/D9 manual target remains BLOCKED_MERCHANT_TARGET.
Full Spec/portal, LOCAL_UAT_READY and Production readiness remain unaccepted.


### Assisted D8 manual-session observation (2026-11-28)

Recipient verified/entered password and logged in; agent observed the live LOCAL
Technical actor at21443 and tested eight startup flags, owner/key/empty filtering,
refresh preserving startup snapshot, table keyboard focus, health refresh and
explicit absent telemetry. Technical work/notification UI boundaries were shown.
See [manual checklist](admin-core-manual-uat.md). No new runtime code or grants.
Profile/logout could not be observed after browser control disconnected; one
recovery attempt/native fallback failed. UAT stays PARTIAL, owner/full acceptance
pending; no automated evidence substituted for those missing manual steps.

Read-only resume check at2026-11-28 13:26 UTC+07:00: same sandbox/image healthy,
Root/Staff ACTIVE,1,040 source fingerprints and canonical Admin DOCX unchanged;
TLS-validated login documents200 and three anonymous API401/no-store checks PASS.
Receipt is linked in [preparation evidence](../implementation/admin-manual-uat-preparation.evidence.md).
Runbook resumes at Technical Profile/logout; browser access remains unavailable,
so UAT status and acceptance are unchanged. No business source/authority change.

### D9 real-target UAT dependency discovery (2026-11-28)

[Readiness record](../implementation/admin-merchant-manual-uat-readiness.md) maps
ADM-16/17 to existing D9 source/evidence and the first unchecked real-target task.
It distinguishes configured dev S3 identifiers from unverified private-evidence
access, controlled test scanning from a live scanner, and native synthetic fixtures
from recipient-owned manual accounts. Default AWS config-presence checks only;
no credentials read or AWS requests. Stale pre-approval/pending-invitation prose
is labeled/corrected without changing approved wire or component acceptance.
No target, flags, grants, migrations or runtime source changed; UAT-11–13 remain
BLOCKED_MERCHANT_TARGET and Profile/logout remain unobserved.


Technical manual session resumed on 2026-11-28: Profile confirmed the two exact
D8 capabilities in SYSTEM/LOCAL; logout and subsequent protected-route navigation
both reached login. UAT-10 closes for its recorded local scenario. UAT-09 negative
IAM branch and UAT-14 mobile remain partial; no wider acceptance is inferred.

Scanner dependency checkpoint2026-11-29: Docker Engine resumed; existing scanner
restarted from its marker. Corrected probe tmpfs YAML quoting after actual invalid
mount failure. Compose config and real-engine probe PASS for PING, production
adapter PNG, standard antivirus marker, unsupported MIME and bounded timeout.
[Scanner runbook](../runbooks/local-merchant-scanner.md); safe receipt in
`.demo/merchant-scanner/current/safe-result.json`. Shared namespace of the probe
preserves adapter loopback admission. No S3/DB access or Merchant UAT claim.

Owner screenshot2026-11-29 confirms authenticated IAM Root at the exact D8
configuration route with denied content and no flag inventory. UAT-09 records
UI denial, leaving direct API denial pending; UAT-01 records Root login evidence
without claiming the unobserved pre-verification negative. See manual checklist.

Owner screenshot2026-11-29 confirms successful ordinary IAM provisioning for
`uat.iam01`, PENDING_ACTIVATION and queued invitation under SYSTEM Identity scope.
UAT-02 records a partial observation, with recipient delivery/activation pending;
no duplicate provision or resend was requested from this evidence.

UAT-03 Owner screenshot2026-11-29: exact ordinary target2465a988-d3dc-4f2f-9194-
ded90230c945 has SENT delivery projection with attempts1 and bounded invitation
expiry. Provider acceptance is not recorded as inbox delivery or activation.
Ordinary detail separately shows pending/unverified/v1 and exact IAM-only scope;
UAT-04/05 remain pending. See manual checklist for source screenshots/timestamps.

Owner audit screenshot2026-11-29 binds the same ordinary target to one own
PROVISION event25922282-aacc-4b0e-ac0f-6e24b6a27c52 at00:27:54. UAT-05 records
the visible one-row result; changed-filter/multi-page/foreign-actor behavior
was not observed in this manual session. Activation remains pending.

Ordinary recipient checkpoint2026-11-29: Owner reports activation; Incognito
Profile screenshot confirms `uat.iam01` on the same target UUID, masked email,
SYSTEM context and sole IAM scope. Activation-fragment scrubbing/mail headers
were not observed; profile/logout/storage acceptance remains partial. No secrets
were collected. See manual UAT-02/04/08 notes.

Ordinary own-history screenshot2026-11-29 shows login00:31:35 and refresh00:31:42
in the current SYSTEM account journey. UAT-07 records that partial branch; Root
and actor-override negatives are still unobserved. No MFA/session-inventory
capability or logout success is inferred from this history screen.

Owner reports completion of ordinary login filtering and logout/protected Profile
check2026-11-29. Evidence is tagged OWNER_REPORTED; browser storage/API revocation
was not independently observed. Manual acceptance remains bounded by checklist.

Staff lookup Owner screenshot2026-11-29 confirms active/verified principal, masked
email, versions2/2 and readonly projection for the supplied synthetic Staff UUID.
UAT-06 remains partial for Staff login and Admin-denial branches; Staff-list
audit pause remains in force. No new grants or staff lifecycle action occurred.

Owner screenshots2026-11-29 show Staff-to-Admin navigation reaching Admin login
and subsequent authenticated `/staff/cases` in the Incognito context. UAT-06 now
records Staff lookup/login/UI separation; direct Admin API denial remains pending.
No organization binding, business queue eligibility or Support permission claim.

Staff logout checkpoint2026-11-29: Owner screenshot shows `/staff/login` after
logout/protected cases navigation instructions. Terminal UI state recorded; API
revocation remains unverified. Manual checklist consolidates ordinary IAM and
Staff evidence and outstanding gates without promoting full portal acceptance.

Assisted Chrome checkpoint2026-11-29:390px visual Staff/Profile, mobile menu
open/close, active verified ordinary account in Root directory, and Root14-event
history observed. Filter apply remains unverified after native-geometry/capture
mismatch. UAT-07/14 remain partial; no overflow metric/direct API claim.
Merchant target plan JSON records fixed dependencies and unresolved deployment/
policy/actor/AWS inputs; it is not an executable manifest or target approval.

Root own-history login filter was applied in assisted Chrome and yielded only
two login rows. Owner audit screenshot2026-11-29 then shows Cấp tài khoản filter
and the matching ordinary PROVISION event. UAT-05/07 retain isolation/negative
branches pending; AWS/S3-dependent Merchant UAT is deferred per Owner direction.

Owner screenshot2026-11-29 confirms the RESEND audit filter returns the explicit
empty own-history state for the ordinary target, clearing the prior PROVISION
row. Positive/empty manual filtering is now observed; cross-resource/actor and
multi-page scenarios remain separate. No resend or AWS operation occurred.

### Completed non-S3 source/test verification batch —2026-11-29

[Evidence](../implementation/admin-non-s3-verification.evidence.md): existing
Staff/IAM verifier and D8 verifier both passed on isolated Docker/PG/SMTP/HTTPS/
Edge projects. Actual API negatives cover Staff audience401, own-history actor
override400, foreign target404, IAM/entry-only D8 denial403 and former Technical
token401 after logout. Empty browser storage, mobile390px, strict TLS and fixture
cleanup passed. Three existing user-project snapshots and1,040 source hashes
match; bounded privacy scan15 files/11 fixture secrets has zero matches.
No AWS/S3 request, business source/contract change or full manual acceptance.

### Non-S3 core handoff packet —2026-11-29

[Handoff](../implementation/admin-core-non-s3-handoff.md) maps menus6–9 to Admin
Full DOCX module/paragraph references, component/native verification and Owner
manual observations. Exact source baseline/checker/manual image identities,
existing synthetic account contexts, resume commands, deferred Merchant/S3,
paused Staff-list audit and missing broader contract/source obligations are
explicit. Packet is ready for Owner review; no Owner signature/full manual/Spec/
portal acceptance is inferred. Docs/task status only, no runtime change or rerun
of unchanged tests. Historical checkpoints remain labeled rather than deleted.


### Owner Menu1 bounded core acceptance review (2026-11-25)

Latest task retains four Overview entries and limits ADM-18 to existing authority
controls. ADM-01 CORE READY and ADM-17 CORE READY at SOURCE/TEST; ADM-18 core
security controls verified, general extension still PROPOSED. Existing canonical
read/work/decision/Identity engines reused without new source or repeated tests.

Exact-head CI45548559303/6e4e1c3 SUCCESS: Architecture23, H2753, PostgreSQL1327 PASS;
expected skips0/17/5 and zero failures/errors. Genuine Customer submission to
independent approval/atomic activation, Dashboard/cohort/drill, Work/Audit and
revocation/expiry/context-negative cases PASS. No production/deployment inference.
Missing Network/SLA/COD/telemetry remain BLOCKED_CANONICAL_SOURCE/UNAVAILABLE;
dueAt stays null without policy; advanced notifications/security/policy editors
remain contract dependencies. Existing8 vs target9 parent-group taxonomy recorded
as NAV-PARENT-COUNT outside bounded Menu1 core; four entries/23 IDs retained.
See [acceptance matrix](../implementation/admin-p0-source-test-execution.md).

Owner-merged PR51 developd5a0c24 has identical source tree to tested6e4e1c3;
post-merge CI45557771726 SUCCESS (all three gates). Current Menu1 review changes
documentation only, not that source/test revision.

### Menu1 closure and nine-parent navigation (2026-11-25)

**MENU_1_ADMIN_CORE_ACCEPTED — SOURCE/TEST**. Owner accepted ADM-01/ADM-17 core
and ADM-18 existing security controls. NAV-PARENT-COUNT is now resolved against
the supplied nine-row taxonomy and the Full Administration Console DOCX table.
The ninth parent reuses ADM-17 `/admin/account`; the four Overview entries and
23 unique modules remain intact. No new task engine, permission or Backend change.

Navigation TDD preserved missing-group failure, then 6/6 PASS; focused overview/
Work Inbox UI regression 2/2 PASS; configured TypeScript/customer build and targeted
four-file ESLint PASS. UI uses explicit intercepted fixtures, not live UAT. Runtime
count assertion synchronized but HTTPS/full Backend suites not rerun. Prior CI
remains evidence for its own revision, not the current uncommitted menu patch.

AGENTS tracked; Owner North Star initially untracked and prepared as a documentation
addition with its READ-FIRST hook. Owner bytes/WIP preserved. No commit/push/merge,
deployment or data mutation. Full-spec PARTIAL/PROPOSED classifications unchanged.
Next missing E2E dependency: authoritative Carrier sites plus operational Staff
site-scoped admission/assignment (ADM-05/ADM-12), coordinate ADM-04 catalogue and
ADM-07 tariff publication, reuse implemented SIM eligibility/Quote/Booking/intake.
See the [closure, evidence and dependency handoff](../implementation/admin-p0-source-test-execution.md#menu1-closure--nav-parent-count-reconciliation---2026-11-25).

### ADM-05/ADM-12 Carrier site and operational Staff foundation (2026-11-25)

Read full AGENTS/North Star for the new Owner task. First incomplete contract gate
belongs to spec011 (BC-063 Station intake/custody), coordinated with spec027
Identity/IAM and spec004 coverage; spec012 sorting/manifests remains downstream.
No product source/schema/permission or runtime changed in this review.

Reused 13/13 Station/V21 PASS cases from exact-head CI45548559303/6e4e1c3.
Current committed/working Backend and Station OpenAPI match that verified source.
Positive intake stores complete Parcel custody/tracking/audit/receipt with UNPAID;
wrong/revoked/site-disabled authority, races/replay and transaction-fault negatives
are already covered. No repeated full Backend or integration run.

This evidence is only the approved Customer-admitted PERSONAL Local/Test pilot;
it does not prove dedicated Ops Staff or general Station/Hub readiness. V36 locks
Staff purpose SUPPORT; current `/ops` is correctly unavailable. NWS-V1 proposes
versioned Dispatch site source, OPERATIONS/OPS Identity admission, current scoped
assignment and compatible linkage into the same intake evidence. Exact public
ports/HTTP/SQL/schema/ACL and a narrow architecture exception are NOT_APPROVED;
candidate V44/V45 are not created/applied. **BLOCKED_CONTRACT** pending review of
the [bounded contract](../implementation/carrier-network-operational-staff-contract.proposed.md)
and [manifest](../implementation/carrier-network-operational-staff-technical-manifest.proposed.json).
See [source/evidence readiness](../implementation/carrier-network-operational-staff-readiness.md).
No real site/Staff/grant/dataset chosen, deployment, DB mutation or Git publication.
After foundation acceptance, next is spec012 Parcel/site inventory + Sorting and
immutable Manifest/custody set, then receiver-confirmed Transfer/Dispatch contracts.

## 2026-11-25 — NWS-V1 foundation implementation acceptance

**NWS-V1 FOUNDATION SOURCE/TEST READY**, under Owner-approved manifest
`8adc4229ff00e728f322dd9341cb146a82e2dc16e1470dc077ec05eb55ac4ce5`
and bounded NWS-ACL-02. The preceding BLOCKED_CONTRACT review remains historical
evidence; it is superseded for this bounded foundation by the
[execution report](../implementation/carrier-network-operational-staff-execution.md).

Identity owns V44 OPERATIONS/OPS invitation/verification and current admission;
Dispatch owns V45 site/version/link/assignment/receipt; Workflow reuses the same
PERSONAL all-Parcels Station Intake, Orders tracking and Finance UNPAID transaction.
Admin has two existing-permission directory GETs and no operational write grant.
Architecture exception is bounded in [ADR-0019](../architecture/decisions/ADR-0019-dedicated-operations-staff-foundation.md).

NWS-T-01..06 PASS: core7/7, complementary5/5, CSKH/STARTTLS regression3/3;
architecture/isolation PASS records retained with their original mixed-run status.
Actual HTTPS/PG18/test-SMTP browser verifies two-Parcel Customer Booking -> Ops
scan/accept -> Customer Station event/UNPAID -> logout. Frontend unit16/16, UI6/6
and affected portal-selector1/1 PASS; typecheck/lint/build and ownership validator
PASS. Synthetic isolated test data only. All 42 historical migrations/parent
manifest bytes preserved; no real deployment/grants, full-suite or GitHub CI claim.

Owning-spec trace: Identity/spec002 admission under approved NWS amendment;
Dispatch/spec011 receiving + spec012 site/custody foundation; shared Orders/Pricing/
Finance behavior unchanged. This does not accept Full ADM-05/12 or Carrier Ops E2E.
Next dependency is the exact Parcel Inventory/Sorting/Manifest contract for
spec012, then receiver-confirmed Transfer/spec013 and Dispatch/spec014. No such
downstream source/schema/permissions were implemented by NWS.

### Admin Menu 1–2 full-coverage reconciliation — 2026-11-25

Latest Owner limits this checkpoint to Menu1/2 and selects
`docs/implementation/admin-console-functional-coverage.csv` as primary checklist.
Trace: Menu2 → ADM-02/03 → spec003 Merchant application/organization ownership →
approved P0-GOV readers/commands, V41–V43 and controlled contact/context/notice
amendments. Menu1 → ADM-01/17/18 consumes the existing sources and shared inbox.

Evidence and per-capability classifications:
[admin-menu12-readiness.md](../implementation/admin-menu12-readiness.md).
Nine parents/23 IDs preserved; no ADM-17/20 implementation or other-team source
was changed. Added only Menu2 consumers: five local entries, existing scope/reviewer
filters and UUID lookup, disclosed address/consent/evidence presentation, immutable
revision metadata pagination and validated exact Organization activation links.
No API, Backend, migration or permission changes. Existing independent decisions,
atomic activation, canonical audit/notices and lifecycle are reused.

13/13 parser/navigation PASS. UI initial8/8 PASS; expanded run8 PASS/1 locator FAIL;
corrected accessible combobox locator and affected new cases2/2 PASS. Original
failure remains recorded; assertions were not relaxed. Typecheck, affected lint,
Customer build, ownership validator and unstaged diff check PASS. Intercepted UI
fixtures are not live PostgreSQL/HTTPS acceptance; prior canonical P0 evidence is
reused without rerunning the full Backend suite.

Menu1: `MENU_1_ADMIN_OWNED_READY — SOURCE/TEST` for approved Admin-owned scope,
with unavailable external sources and shared/proposed extensions explicit.
Menu2: `MENU_2_APPROVED_CAPABILITIES_READY — SOURCE/TEST`; full Admin-owned
specification remains PARTIAL/BLOCKED_CONTRACT for richer projections, historical
payload comparison, notice-status reads, lifecycle restrictions and Owner Transfer.
Bounded proposal: [remaining contracts](../implementation/admin-menu2-remaining-contracts.proposed.md).
No Full Specification/Production/Local UAT or new CI PASS claim. No deployment or
Git mutation. Next proposed task: Menu3, not started in this checkpoint.

### Menu2 contract completion — latest Owner priority, 2026-11-25

Owner supersedes the earlier Menu3 handoff: stay on ADM-02/03. Existing source/test
evidence remains intact. Trace M2-REQ-01..14 to primary coverage CSV; mandatory
advanced search/revision comparison/member oversight/notice status/lifecycle/
ownership are separated from optional automation/editors/recovery extensions.

New **PROPOSED ONLY** package:
[contract](../implementation/admin-menu2-completion-contract.proposed.md),
[technical manifest](../implementation/admin-menu2-completion-technical-manifest.proposed.json),
[review/decisions](../implementation/admin-menu2-completion-technical-review.md).
Exact API/DTO/schema/permission/ports/SQL, source ownership, migration candidates,
negative cases, DEC-R1/DEC-L1..L4/DEC-O1..O4 and coordination gates are inventoried.
No blanket approval, additional role grant, direct DML or Initial Owner rewrite.

This checkpoint changes documentation only. All M2-T-01..08 runtime/security/PG18/
HTTPS acceptance tests remain NOT RUN pending exact approval/policies/coordination.
Only document-integrity/manifest/ownership/preservation checks apply; no repeated
Backend suite. Do not mark Menu2 FULL READY or move to Menu3.

### ADM-02/03 — Owner-approved M2-R01 Phase1 (2026-11-26)

Exact manifest `6d072d9b649ab144c2fb9b8b780c8f077757387bcef58536a31618f9154251a2`
approved only Merchant-owned R01 search/comparison/comments/member/check readers
and sourced profile blocks. M2-REQ-02/03/04/07/08 now have actual Backend + UI
implementation, new forward-only V46 and isolated source/test evidence. Existing
M2-REQ-01/05/09/13 core is reused, not replaced. No notice/timing/L/O authority.

Evidence and consolidated remaining DEC-L1..4/DEC-O1..4 checkpoint:
[Menu12 readiness](../implementation/admin-menu12-readiness.md#owner-phase1-implementation--2026-11-26).
Backend/PG18/architecture/HTTP regression **45/45 PASS**; final genuine HTTPS+PG18
R scenario and forward-upgrade preservation **2/2 PASS**, same source fingerprint
`0fdf2be01d10d91e7da136b79284de22d1544860af77166f9c5d3cad7a39f9cf`.
Frontend typecheck/lint/customer build and **30 unit tests PASS**. Tests include
global cohort→cursor pages, exact legal match, source drift, genuine context /
DataSource denial, current scope revocation, encrypted append-only comments,
replay/concurrency/rollback and immutable revision→activated Organization reads.

M2-T-01 and approved subset of02 PASS;02 notice scope remains BLOCKED.03–07
NOT RUN/unapproved.08 R integration PASS but full Lifecycle/Owner Transfer scenario
BLOCKED. M2-REQ-06/10/11/12/14 remain contract/integration dependent. All historical
FAIL evidence, approved artifacts and V1–V45 bytes preserved. No real grants,
mail, deployment, GitHub CI claim or Menu3 handoff. Do not mark FULL SPEC READY.

### Menu2 next execution gate — 2026-11-26

Owner accepted M2-R01; no source/test work repeated. M2-L01/M2-O01 remain
BLOCKED_EXACT_OWNER_APPROVAL for the existing DEC-L1..L4/DEC-O1..O4 candidates
and technical entries. Updated the existing Menu12 readiness report with the
Lifecycle-first order, early M2-DB-07/current-owner bridge dependency on DEC-O2,
exact Identity/Team/Notifications interfaces requiring coordination, and missing
Orders/Finance closure clearance. AWS IAM/S3 infrastructure is Owner-controlled
and not the transfer blocker. Existing Initial Owner/Team/Identity code unchanged.

Read-only GitHub integration/relevant branch trees and open PR inventory checked;
no observed V47/V48, no reservation claimed or SQL created. This is a docs-only
gate update; runtime tests NOT RUN, no new L/O acceptance claimed. Reuse accepted
R evidence only for unchanged R source. Menu2 FULL_SPEC_READY remains pending.
# M2-L01 Policy V1 Step A — 2026-11-26 incremental evidence

Owner Policy V1 authorizes isolated preparation/current-owner bridge only;
DEC-O3 clarification selects ACTIVE OPERATOR with exactly explicit dashboard.read.
Parent Menu2 manifest remains `6d072d9b649ab144c2fb9b8b780c8f077757387bcef58536a31618f9154251a2`.
V47 is a new unapplied-to-demo candidate; V1–V46 and accepted R01 evidence retained.

| Requirement | Source / evidence | Current status |
|---|---|---|
| M2-DB02–07; M2L preparation | OrganizationCasePolicy, JdbcOrganizationGovernanceCases, V47; focused c5a809e… 2/2 PASS | Earlier populated PG18 migration and prepare/review flow verified; newer HTTP/policy-reader/concurrency tests pending |
| M2-L-POLICY-PORT-01 | Owner-approved exact policies(AdminReadContext,UUID); API14 existing DTO/org.read | Binding implemented; endpoint registration blocked until required negative/positive tests PASS |
| Lifecycle UI / transport | OrganizationCases, organization-cases parser, SYSTEM session transport | 3/3 unit, typecheck/lint/customer build PASS; pinned HTTPS test prepared, not yet PASS |
| Current revision Backend | Maven offline test OrganizationCasePolicyTests | Compile +1/1 policy unit PASS; no full Backend suite run |
| M2-O3-01–06 | outgoing-owner-operator bounded MD/JSON delta | Business policy approved; shared Team/Identity dependencies pending, no transfer |
| Execution / evidence / applied holds | policy/proof/clearance/retention coordination | BLOCKED as detailed in admin-menu12-readiness.md; no fake CLEAR/holds or state activation |

Historical failure logs and earlier accepted source fingerprints remain available;
earlier PASS must not substitute for newer HTTP/security/Browser gates. Automatic
approval review usage-limit failure prevented elevated evidence inspection; no
bypass attempted. No deploy, real grants or Git mutation.

## M2-L01 approved preparation subset — final evidence, 2026-11-26

This supersedes the pending statuses immediately above; it preserves their history.
Owner separately approved M2-L-POLICY-PORT-01 and M2-L-DISCLOSURE-01. Both endpoints
were registered only after required isolated PG18 positive/negative gates PASS.

| Requirement | Final evidence | Acceptance limit |
|---|---|---|
| M2-DB02–07 / preparation flow | `1fd0bca391534af3bf936e1d9c55ead2`, 2/2 focused PASS, source unchanged; snapshot `259e08ba8ec95d5eea7d5322169e8666d695a6df72262aa6c066c5d7dee26efc` | RESTRICT/CLOSE/RISK_HOLD case preparation only; no applied state/hold |
| Policy reader | `e4de5f4b…` 2/2 PG18 PASS before API14 registration | Exact existing DTO/org.read; no fake policy |
| Private case disclosure | `191afe7f…` 1/1 PG18 PASS before registration; final run adds former-reviewer denial | Maker/current assigned reviewer only; encrypted audit, allowlisted payload/RFI, no state/version mutation |
| HTTPS + UI + real PG18 | Child safe Browser report 1/1 PASS; actual SYSTEM login/list/detail/disclosure/submit; 428/401/404 negatives | Isolated synthetic accounts, no API interception or Local demo deployment |
| Client contracts | `npm.cmd test -- admin-organization-cases.spec.ts` 4/4 PASS; typecheck/lint/customer build PASS | Existing chunk warning; no full suite claim |
| Public boundaries | ArchitectureTests four impacted module/API/direction/cycle methods 4/4 PASS | No shared Identity/Team/Notifications engine rewrite |

Mobile screenshot inspected at390px; bounded table scroll, no document overflow.
History retains migration/compiler/browser failures; final focused scenario passed
without reducing assertions. **M2-L01 APPROVED PREPARATION SUBSET SOURCE/TEST READY**;
not Menu2 FULL_SPEC_READY or Lifecycle execution/Owner Transfer READY. Remaining
clearance, admission/proof, applied-hold and retention dependencies are in Menu12
readiness. No V1–V46 edit, real grant/mail/deploy or Git mutation.

### Menu2 Step B — exact technical review checkpoint, 2026-11-26

| Requirement | Current finding / artifact | Acceptance limit |
|---|---|---|
| ORG_CASE_DECIDE / ORG_CASE_EXECUTE | `admin-menu2-step-b-technical-manifest.proposed.json`, M2-B-IDENTITY-01 | Existing Identity engine reused in proposal; no new purpose implemented or proof test run |
| Independent decision/execution, holds | M2-B-DISCLOSURE-01 / EFFECT-01 / STATE-01 | Exact endpoint/DTO/schema/ACL approval required; V47 preparation acceptance unchanged |
| RESTRICTED capability enforcement | M2-B-ADMISSION-01 | Shared-owner coordination and action-aware Backend/DB gates proposed; no Team/Identity/Orders/Pricing source change |
| CLOSE clearance | Parent M2-PORT-05/06 absent implementations | BLOCKED_CANONICAL_SOURCE; no mock CLEAR or financial mutation |
| Preservation and verification | `.demo/menu2-step-b-preflight.json`, GitHub inventory, document gates recorded in Menu12 readiness | Documentation-only review, not PG18/HTTP/HTTPS acceptance; no full suite rerun |

Readiness: **STEP_B_TECHNICAL_REVIEW_PREPARED — BLOCKED_EXACT_TECHNICAL_APPROVAL**.
R01 and preparation remain SOURCE/TEST READY. All Step B behavior gates are
NOT RUN pending approval; no Step C or `MENU_2_FULL_SPEC_READY` claim.

### Owner priority — V1 operational E2E first, 2026-11-26

Step B technical proposal is **DEFERRED_POST_V1**, not rejected/completed and not
approved for execution. Original manifest hash and accepted Menu1/R01/preparation/
NWS source/test history preserved. Current plan:
`docs/implementation/v1-operational-e2e-critical-path.md`.

| V1 requirement | Actual source/evidence | Current gap |
|---|---|---|
| Enrollment→Merchant activation | V41–V43, protected P0 XML parsed: historical 45/45 PASS | Some fingerprints changed; consolidated current Slice1 integration still required; activation grants only dashboard.read |
| Business Quote/Booking/Parcel/label/import | Existing Business Shipping and XLSX Worker→server Draft evidence | Explicit per-Org shipping grants/contract; imported Draft is not automatically Shipment |
| Dedicated Ops intake/custody | NWS V44/V45, protected XML parsed: historical 7/7 PASS | PERSONAL only; BIA-V1 Business Intake/UNPAID exception and typed tracking extension proposed, not implemented |
| Inventory→Sort→Manifest→Transfer | Intake custody source exists | Canonical scope/API/schema/transition approval and implementation missing; Merchant WFP documents are not Carrier transfer |
| Dispatch→Courier→POD/return | Mobile is Expo starter; no canonical attempt/Dispatch/POD engine | Spec014/015/016/029 dependencies, no fake Delivered |
| Finance/Claims completion | Real UNPAID obligations; Support/Claim intake/review/closure implemented | Verified payment/reconciliation and physical exception sources missing; compensation remains blocked |

Evidence metadata `.demo/v1-e2e-evidence-audit.json`; preservation preflight
`.demo/v1-e2e-preflight.json`. No new business/PG18/Browser test PASS, real grant,
email, deployment, migration or Git publication claimed. Current milestone:
**V1_CRITICAL_PATH_AUDITED — SLICE_1_BLOCKED_CONTRACT**. BIA-V1 is one consolidated
next approval, not a resumed Admin Lifecycle workstream.

### Dual-audience Slice1 execution — 2026-11-27

Owner approved BIA-V1 SOURCE/TEST in the V1 DUAL-AUDIENCE directive. Historical
proposal/readiness records above stay unchanged; current execution:
`docs/implementation/v1-dual-audience-source-test-execution.md`.

| Requirement | Actual current evidence | Readiness limit |
|---|---|---|
| V1-S1-P Personal | Real HTTPS/PG18 scenario PASS in `7d8233a9539343cb8dbea4fafea926c7`; same batch four architecture checks PASS | Synthetic controlled Identity/site setup; no deployment/full registration claim |
| Business owner-bound read/Booking | `bad063ec46f84ba1910aaf06562a74c2` 3/3 PASS: schema, Business handling/Management V2/UNPAID, Personal intake regression | Not Merchant-approval→Business-acceptance E2E |
| V48 cold/upgrade | `623c8b70941047b7ac0d2535e76f6ca6`: cold 47-migration stream and populated V43 preservation PASS | Catalog ownership FAIL: V46 comment table owned by LOGIN migrator; no historical rewrite |
| Customer presentation | 13 parser/management tests + 1 fixture UI test PASS; typecheck/build/targeted lint exit0 | Fixture UI does not prove Business custody/tracking |
| BIA Dispatch/HTTPS | Default-deny overloads retained; pending Booking.createdAt DTO approval | BIA-TIMESTAMP-01 BLOCKED_CONTRACT; complete concurrency/direct-DML/rollback/dual HTTPS gates remain unfinished |
| Canonical schema ownership | `v1-review-comment-owner.delta.md` BIA-OWNER-01 | Proposed forward repair only, not applied or approved |

Status: **V1_SLICE_1_PARTIAL — BUSINESS_INTAKE_BLOCKED_CONTRACT;
SCHEMA_OWNERSHIP_FIX_REQUIRED**. Step B remains DEFERRED_POST_V1; Spec012 is the
next shared execution contract after Slice1, not authority to start its engine.

### V1 Slice1 acceptance superseding the initial PARTIAL record — 2026-11-27

**V1_SLICE_1_DUAL_AUDIENCE_READY — SOURCE/TEST.** Historical failures above are
retained; the timestamp, canonical owner and complete atomic-pipeline blockers
are resolved under exact Owner-approved BIA amendments. No deployment/CI claim.

| Requirement | Exact bounded evidence |
|---|---|
| BIA-T-01 | V48/V49 cold/populated upgrade/owner/ACL gates PASS;46 historical migration bytes unchanged. |
| BIA-T-02/03/04 | `1bdee7cb12a24555809a0b0d23f48d3a`: genuine Business HTTP/PG18 acceptance, chronology, wrong scope/finance/context denial,11 malformed commit groups,5 late rollbacks, replay/concurrency/Organization revoke race PASS. |
| BIA-T-05 Personal | `4221778d40bc40d29782196b94f8ae62`: actual Personal HTTPS/PG18 scenario PASS; same final production source. |
| BIA-T-05 Business | `2e00170d4f234bbfb9897d3dd72262c8`: actual canonical application/review/activation → explicit shipping setup → Quote/Booking/labels → Ops verification/login → all-Parcel acceptance → Merchant AT_STATION PASS,1/1. |
| Presentation/dependency |11/11 focused units,2/2 UI regressions, Customer build/typecheck, targeted lint, architecture4/4 and implementation validator PASS. |

Full commands, fingerprints, failure history, effective privilege checks and
scope limits: [dual-audience execution](../implementation/v1-dual-audience-source-test-execution.md).
Booking snapshots/UNPAID remain immutable. No Pickup/payment/COD/movement event
or new real grants. Next unimplemented owner is Spec012 Dispatch inventory/sort/
manifest; exact API/schema/permissions require approval. Spec012 is not READY.

## Develop portable baseline (Owner release exception, 2026-11-27)

Compose cold/restart PG18.6 +48 migrations, BRC-ACL-01 boundary and actual HTTPS/SMTP Customer smoke PASS. Fresh dual-audience S1 focused regression6/6; frontend typecheck/lint and272 units PASS. See [execution](../implementation/develop-baseline-release.md) and [runbook](../runbooks/portable-compose.md). Clean-clone/CI/merge remain pending; no Production or Spec012 acceptance.

Final cold clean clone d6f2586 and same-volume restart PASS; real HTTPS/SMTP Customer + Business Contact verification PASS (Merchant stays DRAFT). See baseline-verification.json; CI/merge remain pending.

PR52 CI follow-up: deterministic Merchant deep-link refresh RED to GREEN; five
review/disclosure/replay UI regressions PASS; genuine Merchant approval/Business
S1 PASS in focused61ad48 and Core PASS in focused72dbeb. Background actor
contention is removed from fixture sequencing, not from Backend security; explicit
503/replay remains. Exact-head CI and merge required; see baseline execution.

CI46029129596:1345 PASS,2 FAIL,5 allowed skips; Business BIA and Personal
browser PASS. Merchant Directory duplicate H1 reproduced in genuine two-CPU
HTTPS/PG18 and deterministic UI; wrapper heading ownership fixed. Six UI and
two genuine resource-bounded scenarios PASS. Core CI acceptance remains pending
exact-head rerun; fixed-label/source-line diagnostics retain private data locally.

CI46094578163:1346 PASS/1 FAIL/5 allowed skips, only Business BIA assignment
selector remained. Shared Core/BIA test now follows real SPA navigation and
checks canonical reviewer availability explicitly. Focused08aa954c under2 CPU
2/2 PASS; typecheck/lint PASS. No production source/migration/authority change;
exact-head full CI and merge still required.

## BIA REVIEW diagnostics — Nam T1 fast-track, 29/11/2026

Explicit Owner instruction assigns Nam the four-file diagnostics CODE_WRITER;
independent review remains required. See [bounded scope and evidence](../implementation/bia-review-bounded-diagnostics.md).
Fixed REVIEW substeps, strict allowlisted metadata and test-only correlation
are diagnostic only; sanitizer/acceptance, all assertions/timeouts, production
source and historical migrations remain unchanged. Schema/privacy13/13,
TypeScript typecheck and focused lint PASS. Genuine HTTPS/PG18 BIA run
`4674994a6fee49f6a70759e5414d9f36` **1/1 PASS**, Maven0, source unchanged;
actual diagnostic schema/correlation verified. Root cause remains unproven,
not reproduced locally; no behavioral correction or exact-HEAD CI PASS claimed.
A-S8-01/A-S1-06 remain PARTIAL; shared review and required CI remain gates.

PR55 exact c918369 CI46239210971 retained one BIA failure: REVIEW completed200,
then APPROVAL HTTP expected200/received503 at browser line163. Cause is still
unproven. Follow-up diagnostics add strict operation-scoped admission/SQL reason
codes and approval response observations, without new queries or altered
assertions. Classifier/privacy14/14, typecheck/lint PASS; real focused run
`23fca53bd4ba41e7a9d4a09a83a091aa` **2/2 PASS**, Maven0, unchanged source.
The known held-admission scenario records REVIEW_SQL_TIMEOUT, while normal BIA
records no resource failure. This is probe validation, not a fix for CI503.

PR55 exact42a8ada CI46250340432: Architecture stopped before tests with Maven
WRAPPER_VERSION/DOWNLOAD_FAILED (environment dependency); PG18 retained one BIA
APPROVAL failure, line165 expected200/received503, now confirmed
APPROVAL_READ_LOCK_BUSY. Competing holder remains unproven. Bounded test-only
acquisition tracking adds fixed holder categories with release/reacquire guards;
no business/security/assertion/timeout change. Classifier/privacy14/14 and local
observer unit fixtures5/5 PASS. Initial holder tracker genuine BIA/Core run
`3209c310f8d14cc2b89def023b307f90`2/2 PASS; final caller-category BIA run
`c8490c0b84fb4c118e14f0823d91ae76`1/1 PASS, Maven0, unchanged source, approval200,
cleanup CLOSED, no resource fault. Full cause remains INSUFFICIENT_EVIDENCE /
NOT_REPRODUCED_LOCAL / CI_REGRESSION_OPEN. Review and new exact-HEAD required CI
remain gates; no behavioral fix, integration acceptance or merge claimed.

PR55 exact833ff0e CI46256756828 failed Admin Core decision-control readiness
at browser line157, with revisions503/OTHER_READ_LOCK_BUSY; Architecture/H2/
Compose PASS. Investigation found the acceptance host's real delivery worker
polling the same population lock every1000ms. A mandatory real PG18 worker
overlap/release proof now confirms busy=false then available=true try-lock
results around that worker's transaction. The Java acceptance host owns scheduled
task timing and runs actual delivery tasks at nonce-protected SMTP observation
boundaries; production scheduling, security, browser assertions and intentional
503/same-key/body replay are unchanged. Classification TEST_ISOLATION/RACE for
the demonstrated fixture overlap; exact historical holder remains unavailable.
Focused run `f08a3cb5a3d04c62aeeac04ac8dadd1d`2/2 PASS, Maven0, unchanged source,
both proof records valid, approval200, cleanup CLOSED. Observer-only units5/5
PASS. Full regression resolution still requires exact-revision CI and review;
PR54 stays docs-only. See the bounded diagnostics evidence document for commands,
initial instrumentation failure, manifest and scope limits.

Final two-CPU process-tree run `e44068a0bb4d4153b219afb801cc0c38`2/2 PASS,
Maven0, source unchanged, same manifest10c28527 as the normal focused run.
Both mandatory real-worker contention/release probes and HTTP200/CLOSED outcomes
validated. This is focused correction evidence; exact-HEAD full CI, independent
review, consumer ACK and full V1 acceptance remain separate gates.

## V1.6 Nam T1 — 29/11/2026 documentation, handoffs and focused verification

Owner-approved Phase2 produced [S1 handoff / Pickup notice](../implementation/v1-team/ArgoPost_V1_T1_Nam_P0_Handoffs_2026-11-29.md),
[four-journey and Bulk reuse matrix](../implementation/v1-team/ArgoPost_V1_T1_Nam_Evidence_Matrix_2026-11-29.md)
and [daily checkpoint](../implementation/v1-team/ArgoPost_V1_T1_Nam_Daily_Checkpoint_2026-11-29.md).
A-S1-04/A-S2-01 remain consumer ACK_PENDING; A-S5-01/02/03 remain
BLOCKED_APPROVAL. A-S8-01 records both matrix and CI investigation under one task.
Three original V1.6 playbooks and packets were published in docs-only PR54;
repository availability is not delivery or consumer ACK.

Runtime baseline bb007e7, tested docs commit6aa4057: real isolated HTTPS/PG18
focused run `4f35b1ef72944a0fb9f3bb98899d9a9e`, Business BIA + Personal S1 +
Admin Core **3/3 PASS**, Maven0, no skips, unchanged source. Exact tree binding
and command are in the matrix; helper snapshot hashes uncommitted paths only.
Develop CI46226688065 Business BIA Assignment failure remains open: local PASS
did not reproduce or prove correction. No runtime/test/migration source changed.

A-S7-01 audit found existing imported Draft→Quote→Booking and current CI
HTTP/PG18 import/replay/deny tests PASS; genuine multi-row browser→Booking→labels
acceptance is still a gap. No task/Slice/Spec is marked DONE by this docs update;
historical S1 SOURCE/TEST acceptance remains unchanged.

### Admin menus6–9 integration with develop (2026-11-29)

Owner authorized local comparison and conflict resolution for feature921ef46 and
developbb007e7. All15 Git conflicts are combined without dropping either branch's
required tests or released migrations. Frontend311 units and final79 intercepted
UI cases PASS; default backend837 PASS/17 opt-in skips; six contract validators and
148 report guards PASS. Initial selected PG batch33/35 PASS; Operations native
rerun1 PASS after Windows Edge adapter correction. Business BIA remains failed at
approval503. Separate develop comparison also fails in approval preparation, at
different read endpoints; identical cause/no-regression is not established.
Conflict resolution is not full integration acceptance or permission to merge the
remote PR. See [integration evidence](../implementation/admin-develop-merge.evidence.md).

PR55 synchronization: develop advanced to a9b3852 via PR56 while independent
review was being requested. Both histories above are retained. The prior c9d4794
CI_PASS belongs to its old baseline; the synchronized PR55 requires fresh exact-
revision checks and independent review. Production source and required workflows
are inherited intact from develop, with no additional production correction.

Approved T1 continuation: [daily close](../implementation/v1-team/ArgoPost_V1_T1_Nam_Approved_Execution_Checkpoint_2026-11-29.md)
records exact c9d4794 CI46281083539 PG18 1347 PASS/0 FAIL/error/5 allowed skips,
Architecture/H2/Compose PASS and reused current Personal/BIA/Core/Import/
pricing/Support/Claim evidence. No runtime rerun/source change in this continuation.
Hoàng mapping HiHonnn confirmed by Owner; direct P0 handoff and proposed
multi-row source-lock CR sent in PR54 comment7259101903, ACK still pending.
PR55 independent review, PR54 integration, Pickup contract and actual PR56
IdentityGrantApplicationTests.java source conflict remain blockers. Historical
failure observations above are retained; no new full Task/Spec/Slice acceptance.
# Nam T1 carry-over publication — 30/11/2026

[PR54 publication and task register](../implementation/v1-team/ArgoPost_V1_T1_Nam_PR54_Publication_Checkpoint_2026-11-30.md)
supersedes deferring docs publication until55 merge. Fresh PR54 ancestry includes
developa9 and approved6a docs, excludes unmerged55/57. Both historical traceability
sections and all original playbooks/packets remain. Actual exact-head CI and legal
integration are separate gates; no voluntary review is newly requested. Required
L2 review, consumer ACK, Pickup approval and full journey acceptance are retained.

## Nam T1 carry-over — Business multi-row acceptance, 30/11/2026

[Actual test implementation](../implementation/business-bulk-multirow-acceptance.md)
and [carry-over checkpoint](../implementation/v1-team/ArgoPost_V1_T1_CarryOver_Nam_Checkpoint_2026-11-30.md):
CSV/XLSX3rows (2valid/1invalid), one explicit commit, two real UI quote/book/receipt
flows, private PDFs decoded to exact persisted Parcel IDs, wrong Organization404,
unchanged Identity/Dispatch/Support assertions and existing negative/rollback
tests. Normal Customer Entry1/1JUnit and19/19browser PASS; two Backend replay/
isolation/late-failure cases PASS reused at unchanged definitions. No production,
security, schema, provider, workflow or timeout change. PR56 active overlap is
gone; scoped Nam L0 test work proceeds with independent review/integration still
required. Full Task/S7/S8 and required CI on this new change-set are not claimed.

Published as [draft PR57](https://github.com/phamquoainam/logistics-capstone-project/pull/57),
source79ffb7d, stacked on55 pending its legal integration. Triet independent
review requested; absent develop-only checks are CI_NOT_RUN_DEPENDENCY.
Controlled2CPU comparison reproduced the same unmodified Merchant Facilities
25s timeout on baselineb6 and newsource; both resource runs remain FAIL, separate
from the normal19/19browser PASS. Full new-revision CI remains unverified.
Independent Bulk integration verified on developa9184ad without55 ancestry:
source2519472, focusedrun57c6121d7eae4a6eaa2d73e3f5c5acee1/1JUnit and
19/19browser PASS; all Java final mapping/Identity/Dispatch/Support checks reached.
Private Facilities diagnostics preserve original failure and expose finite
timings only; original timeout25000ms/cases/assertions/production unchanged.
DONE23875ms does not prove historical timeout root cause or full resource-suite
resolution. Separate integration PR/ownCI required; original57 history retained.

<!-- S1-PERSONAL-NAVIGATION-20261130 -->
### S1 Personal form navigation — Nam V1-A, 2026-11-30

Owner S1 complete-product execution; bounded L0 Customer UX, baseline
`8db9c621aa5ad0cb4c5cadf796017a811804dd8d`. `ShippingDrafts.tsx` now asks before
same-window link navigation abandons unsaved Personal fields or an uncertain
operation. Cancel retains the form; confirmed navigation does not save implicitly.
Keyboard link activation is covered. Pristine forms, new-tab/modified clicks,
downloads and same-page anchors retain normal behavior. The existing native
reload/close warning remains. History Back/Forward and programmatic router
navigation are outside this bounded link guard; no full navigation guarantee.

Regression first reproduced the missing confirmation (expected one dialog,
actual zero). `npm.cmd run test:customer-ui -- pilot-ui.spec.ts
shipment-entry-parity.spec.ts`: **35/35 PASS** after correction. Original Business
tracking assertion is preserved; its synthetic management fixture now uses the
existing `ORGANIZATION_MANAGEMENT_2` response with exact matching waiting Parcel
handling. V1 omitted handling and could not establish an empty Carrier timeline.
An intermediate wrong-schema fixture and hidden-menu selector failure were
corrected and are not counted as PASS. Product lint/typecheck and Customer build
PASS. These intercepted UI units are not genuine HTTPS/PG18 acceptance.

One Customer-owned runtime navigation now explicitly confirms leaving the edited
Personal form. All original business assertions, deadlines and zero-retry settings
are preserved. Dedicated Operations source agreement remains pending at PR59
comment 7271762115; `operations-entry.spec.ts` is unchanged. Business real E2E run
`6fcb43f3-9689-4b1f-87e4-30d6ae4d322e` remains valid for its unchanged runtime paths.
Targeted real Customer run `425ae11d-e6d3-4cfd-bb8c-03d0ac252521` now PASS:
JUnit 1/1, browser 19/19, five own Personal two-page PDFs independently rendered/
decoded against exact PG18 Parcels, all saved before first scan, owned cleanup
STOPPED. Product UI regressions total 67/67 PASS. PR55 exact e5 required CI PASS,
normal merge into develop `746a5196886082c528448db4f58a02716e6e8f88`; root clean.
Final product correction exact-head hosted checks/review remain pending. Dedicated
Personal OPS source agreement and transcript remain pending; legacy Staff proof
is not relabeled dedicated OPS PASS. S1 whole-product and formal G7 **PARTIAL**.
See [S1 product execution](../implementation/v1-team/ArgoPost_V1_S1_Product_Execution_Nam_2026-11-30.md).


## 2026-11-30 ? S1 Personal History implementation (Nam V1-A)

CR-S1-PERSONAL-HISTORY-20261130 is effective through Hoang L2 ACK7274542379:
Nam sole writer, Hoang independent reviewer. Customer data-router provider and
Personal useBlocker implemented within exact allowlist; InternalApp/demo, all
Personal/Business menus/routes and proof initialization order preserved.
Desktop/mobile History Back/Forward, Cancel/Confirm, programmatic navigation,
known-save/unknown-receipt recovery, keyboard/anchor/new-tab regressions PASS.
Consolidated selected UI units76/76 PASS; lint/typecheck/Customer build PASS.
No production ACL/API/DB/CI/shared fixture changes or implicit personal storage.
PR61-F01 independently closed:17/17 PASS, formal APPROVE6109841734 on9a7caaa.
Fresh PR62 exact-head CI/review, genuine changed-provider HTTPS/PG18 verification
and actual integration remain mandatory; S1 real full-stack/G7 PARTIAL.
See [History completion](../implementation/v1-team/ArgoPost_V1_S1_History_Completion_Nam_2026-11-30.md).


### 2026-11-30 emergency S1-S3 execution - Nam

PR61 MERGED4288abc all4checksPASS; PR62 exact94aa HoangAPPROVE6110690947,
Architecture/H2/ComposePASS andPG18pending. No oldheadCI/substitutedmerge.
Implemented new Customer-only facility timing collector +6/6privacy/bounds/
cleanup/disabled reportingunits, ESLint/typecheckPASS at29636ea. Sharedcase
hookupWAITING_L2_ACK CR-S1-FACILITY-TIMING-20261130/comment7276026345; no
sharedreporter/Identity/Backend/ACL/DB/CI/assertion/deadline/retrychanges andno
third unchangedgenuinerun. Two FacilitiesHANDOVER25000msfailures retained
ROOT_CAUSE_UNPROVEN. Nam source/traceconsumerACK verifiesHoang actual4288
producer6c364be8manifest bindings, notnewNamrun/producerPDFdownload. Existing
Ordersreaderreused; SPM/TRH/NER remainproposed/D02-D05blocked. No fabricated
Networkevents/Hubarrival/consumerimplementation. S1PARTIAL,G7PARTIAL,S2/S3
BLOCKED_APPROVAL. [Actual execution report](../implementation/v1-team/ArgoPost_V1_Emergency_S1_S3_Nam_2026-11-30.md).

### Student development workflow transition - 2026-12-01

One proposed [Student Lean Workflow](../implementation/v1-team/ArgoPost_V1_Student_Lean_Workflow.md)
replaces administrative per-task approval/reviewer/writer/G7 chains only after
one valid joint confirmation and normal merge. Canonical Task IDs, domain split,
runtime security/SoD, DB invariants, required CI and genuine E2E acceptance remain.
No runtime, policy activation, signature, completed task or repository setting
change is claimed by this docs-only proposal. Existing Team Calendar is the one
progress board; historical PASS/FAIL/signoffs remain intact.

### CI Maven bootstrap recovery - 2026-12-01

PR66 c925 PG18 attempts1/2 failed WRAPPER_VERSION/DOWNLOAD_FAILED before Backend
tests. The POSIX wrapper stopped at failed wget without trying available curl.
Anonymous network/protocol/server failures now fall back to curl on the same
pinned Maven3.10.0 URL; bounded download retries/timeouts, partial-file removal,
fatal certificate/auth/filesystem failures, optional checksum/extraction and
credentialed Java branch are preserved. Runner exposes finite transport failure
codes only; raw bootstrap logs/URLs/credentials remain private. No test/job
timeouts, mandatory assertions, CI protections or application behavior changed.

Actual verification: offline wrapper failover regression RED on original;
13/13 focused tests and209/209 full CI privacy/report guards PASS in isolated
Linux (`python -B -m unittest discover -s scripts/ci -p 'test_*.py' -v`),0skip.
Fresh-home Linux/JDK21 smoke forced wget network failure and used real curl to
download/install the pinned distribution; actual Maven3.10.0 --version PASS.
Underlying hosted DNS/TLS/HTTP subtype was unavailable in old logs; correction
closes the failover gap, not every possible network outage. Required hosted CI
must PASS on the corrected revision before merge/acceptance.

### CI report-guard prerequisite and PG18 budget - 2026-12-01

Source9f74108 PG18job142415221287 reached the45minute job deadline after bootstrap
verified and actual Customer20/20PASS/CLEANUP. Artifact15455899946 digest27df5877
contains only that partial receipt, no full summary/tests.xml. Finite classifiers
observed no failure cases; tail-truncated progress had no known markers, so no
last-suite/culprit or full-suite success is inferred. Historical cancellation stays.

Identical profile-independent Python report/privacy guards consumed79s inside
each matrix job. They now execute once in an Ubuntu24.04 prerequisite job.
All three original required checks depend on it, always run and explicitly fail
unless its result is success; failed/skipped/cancelled/missing guards cannot
produce a skipped passing required check. Their names/limits, PG45m, complete
Maven suite, UI/negative checks, artifact/privacy and cleanup remain unchanged.
No branch protection/settings, application source or approved policy text changed.

Four prerequisite regression tests include all dependency outcomes and required
names/limits. Actual isolated Linux full guard command:
`python -B -m unittest discover -s scripts/ci -p 'test_*.py' -v`:
213/213PASS,0skip,54.363s. Original matrix steps except the relocated guards are
byte-identical. This removes duplicate work and isolates its budget; it does not
speed up Maven or prove the complete timeout cause resolved. Exact-source hosted
required CI must still PASS before merge and workflow activation.

### 2026-12-01 — bounded CI performance evidence and frontend build deduplication

Owner's FULL CI PERFORMANCE OPTIMIZATION directive; scoped baseline PR66
`08aa095a657234c76acd7b0bf459c8ecb842582f`, separate optimization branch.
See [measured audit and limitations](ci-performance-2026-12-01.md).
Historical PG18 successful sample n3: median2632s, range1992–2665s;
backend class timing unavailable in prior sanitized reports. Existing45min
cancellations and bootstrap HTTP failures remain recorded, with no flaky/product
root-cause claim. PR66 HEAD is preserved while its required job runs.

Verifier now exports only accepted canonical class/method identifiers and finite,
bounded integer timing, with explicit incomplete/unavailable inventory. Existing
test-discovery/status/privacy guards remain; the two exact artifact whitelists
include performance.json and continue checking every file for private markers.
Cancellation/failure snapshots use nonzero Maven exit and remain FAIL. Fixed-label
numeric phase records add no raw logs. No test assertion is weakened, no application,
DB, ACL, policy, permission, timeout, retry or isolation change is introduced.

Both real frontend bundles reuse one immediately preceding mandatory typecheck;
normal developer build commands retain their own typechecks. Three counterbalanced
local pairs on Node24.13.0: build-command median28.273→10.502s, both output trees
SHA256-identical each time. This is a local focused benchmark, not hosted CI speedup.
Frontend lint and320/320unit tests PASS. Seven focused timing/privacy/fail-closed
tests PASS. Full final Windows guard discovery:220run,207PASS,13POSIX-only skips,
0failure/error,474.068s. Linux execution and exact optimized hosted CI remain gates;
Docker/Linux are unavailable on the current local Windows host. No full-PG18 or
Compose PASS is claimed for this new revision before hosted results exist.

Required inventory equality with08aa: architecture23, H2854, PostgreSQL1449,
foundation5. Caching/sharding/fixture reuse remain deferred until measurement and
isolation evidence support them. CI_OPTIMIZATION=PARTIAL/TESTING, not DONE.

### 2026-12-01 — Task Directory and Milestone-first integration

Owner-directed documentation integration: [Task Directory](../tasks/README.md)
is the single task/increment/E2E progress source after normal merge; the former
Team Calendar remains historical. [Mapping](../tasks/TASK-MAPPING.md) preserves
100 legacy S1–S8 IDs and existing functional ownership.48 full-stack task specs,
50 unchanged SVG wireframes and57 unchanged Milestone acceptance cases are retained;
M0–M6 ordering does not replace canonical specs or reduce four-journey S8 acceptance.
Lean PR66 is effective; no reviewer/writer/L1/L2/L3/G7 administrative gate is recreated.
Only scoped DEV-01.a reuses complete Compose/CI evidence as DONE; broader parents
and business journeys remain unaccepted until their actual DoD. Source/runtime,
schema/ACL/security, mandatory CI and accepted provider/business policy are unchanged.
Current integration evidence and exact-revision required CI are recorded in its PR.

### 2026-12-01 — OPS-01 Carrier directory denied/recovery consumer

OPS-01 UI/negative acceptance and Spec004 scoped read privacy/recovery map to
`CarrierSites.tsx` and five `ui-unit-tests/carrier-sites.spec.ts` cases: deny clears
prior rows; successful detail retry clears stale error; list retry preserves the
applied query; detail ID matches the requested site; late detail cannot repopulate
a changed filter. Backend workflow retains existing Merchant checks and runs the
five Carrier cases. These are synthetic presentation regressions, not new
Backend/PG18/M0 acceptance. No API/permission/schema/provider contract changes.
Full M0 assessment and unresolved Courier/network authority remain at the single
[Task Directory checkpoint](../tasks/README.md#m0-hoang-20261201); no full parent
DONE or extra approval workflow is introduced.

### 2026-12-01 — CUS-01 existing account lifecycle on real Compose

CUS-01/REQ-AB-ENTRY uses existing PublicWebsite, CustomerApp and Spec003
enrollment/recovery contracts. `runtime-tests/cus-01.mjs` executes eleven real
HTTPS/browser/SMTP cases: public/responsive/keyboard, enrollment/verification,
wrong password, reload, cookie/privacy, Staff audience denial, logout, duplicate
email, reset/login, prior-session revocation and real OTP expiry. The test-owned
`scripts/dev/verify-cus01.py` uses an exact Compose target and read-only SQL;
counts prove one active identifier, no expired-account activation, no current
session after logout and zero System grants/Organization memberships.
Local SUT0d98278 and integrated portable smoke passed; no business API/schema,
Customer/Business feature or mandatory assertion is removed. CI publishes only
sanitized result JSON, not cohort inputs, credentials or screenshots. Historical
baseline PG18 Station failure is retained; PR72 producer correction is integrated
separately. Current progress/evidence remain at [CUS-01](../tasks/README.md#cus-01).

### 2026-12-01 — IAM-02 scoped R28 publication producer contract

Nam PR74 comment7316069141 requests current account/session + service/resource
scope + permission/version/revocation in one physical transaction. The four Pricing
business decisions remain accepted; no reapproval is requested. The proposed
[Identity producer contract](../../contracts/pricing-publication-authority/README.md)
records the actual missing-purpose/current-admission conflict and exact callback
surface, genuine invitation/provision/revoke flow and required security tests.
This change is contract-only: no permission, schema, auth, Pricing or CI behavior
changes, no runtime acceptance or new DONE. Publication/checkpoint is at
[Task Directory](../tasks/README.md#m0-hoang-r28-20261201).

### 2026-12-01 — DEV-01 Station logout pending and genuine session revocation

DEV-01.b and IAM-01 session/revocation criteria map to the existing Station logout
consumer in `StationOperations.tsx`. `station-ui.spec.ts` reproduces the enabled
logout/form while POST is pending and an earlier Station read clearing the shared
loading flag, then verifies busy/single-flight behavior across both cases.
The genuine `customer-entry.spec.ts` Station journey now binds the actual logout
POST204 and checks the original bearer 200 before/401 after logout, retaining the
login UI assertion. No timeout/retry/security relaxation or business mutation is
added. Existing private tokens stay private; public diagnostics remain the same
finite source/kind/line schema. Post-merge FAIL, local partial/failed executions
and the new revision's actual outcomes are retained in the single
[DEV-01 checkpoint](../tasks/README.md#m0-hoang-dev01-20261201).

### 2026-12-02 — Approved R28 Identity producer implementation

Owner explicitly approved the concrete LOCAL/TEST contract: “Chốt R28 LOCAL/TEST,
triển khai producer”. ADR-0027 and the contract bind the new PRICING purpose,
V50 forward migration, current scoped callback, controlled capability issuer,
protected SMTP invitation and existing browser session transport. Additive tests
cover fresh/upgrade, purpose/scope isolation, R29 limits, receipt/audit rollback,
context lifetime and concurrent revocation; actual results/CI/integrated status
remain in [PR76](https://github.com/phamquoainam/logistics-capstone-project/pull/76)
and the [checkpoint](../tasks/README.md#m0-hoang-r28-20261201). Source/test work is
not a tariff publication result or full IAM-02/PRC-01.a/M0 DONE. Historical contract-only
assessment above describes its own revision and is retained.

## M0 Pricing — issued Quote snapshot amendment, 2026-12-01

Owner Nam approved [four bounded business decisions](../decisions/shipping-policy-v1-owner-packet.md#m0-pricing-amendment--owner-nam-accepted-2026-12-01); execution [PRC-01](../tasks/03-nam/PRC-01.md#m0-pricing-decisions). `PilotQuoteSnapshotTests` verifies historical pricing, exclusive TTL, owner/revocation/stale draft denial, absent historical version and fee/line/tax/classification tampering. `pilotTariffSupersessionKeepsIssuedQuoteAndUnpaidBookingSnapshot` verifies new Personal Quote selects new effective tariff while old unexpired Quote books its original UNPAID amount. `businessContractTariffDoesNotFollowUnrelatedPublicSupersession` protects the Organization's existing contract from unrelated public rate changes. Current contract/Org/facility/entitlement/eligibility and all original booking assertions remain. Version insertion is an isolated PG fixture, not actual R28 publication acceptance.

Local verification: Architecture23/23 + Pricing7/7 PASS; focused PG18 suites6/6 and5/5 PASS for snapshot, ownership, expiry, negative Business, positive Business, races and mandatory Finance rollback. Compose `nam-m0-cus01`, HTTPS localhost15443, real SMTP localhost18025: genuine self registration/verification/login → draft two Parcels → server quote59000VND → no-client-money/wrong-owner denial → Booking/replay/scoped readback, six consumer cases PASS. Read-only PG18 confirms one immutable UNPAID obligation, one Shipment, two Parcels, one receipt, consumed quote and booking audit; no foreign or PAID obligation. This is scoped FIN-01.a consumer evidence; no Charges UI, collection, full Finance task or M0 completion implied. Required CI/normal merge/postmerge verification remain mandatory.

## M0 public estimate — PRC-02.a, Owner-approved 2026-12-01

[Public OpenAPI](../../contracts/openapi/public-shipping-estimates.yaml) binds two exact anonymous HTTPS operations to the existing simulation tariff/coverage: GET catalog and POST non-consumable estimate. Current tariff parcel ceiling retained in backend and UI; no client money/owner/Org/contract/quote inputs, no private Merchant/Ops SQL, no new Quote/Shipment/obligation, migration or Identity issuer. Existing authenticated owner-bound Booking and Walk-in remain separate. Composition owns the enforced read-only PG transaction outside HTTP; original architecture rules/assertions/timeouts/retry0 preserved.

Evidence: Architecture23/23, fresh PG18 public4/4 (`2b780e0661a290404548c0cc14099b5217fd6665de93979cc4344ff23bcd9aac`, source unchanged), UI fixtures4/4 (not full-stack), strict Redocly0/0/0 + Ajv actual wire5 checks, real Compose browser12/12 desktop/mobile and PG counts unchanged. Local screenshots reviewed after checkbox/timer corrections; no CI browser artifact upload. Existing browser smoke keeps every prior Customer/Business-contact/CUS-01/security assertion and adds public coverage. Finite report inventory now requires5 snapshot unit tests and6 new PG cases across the two Pricing change-sets; every pre-existing identity/negative/skip identity remains. Local149 report+72 other guard checks PASS; required CI/legal merge/postmerge acceptance pending. Task status only [Task Directory](../tasks/README.md#m0-nam-20261201); R28 publication remains a genuine producer/integration dependency, not a reviewer approval loop.

### 2026-12-02 — R28 integration regressions caught by unchanged CI

Architecture `webDoesNotUsePersistenceAdapters` and default `contextLoads` both
reproduce FAIL/ERROR on37daec4: web referenced the JDBC adapter, and the test
probe was scanned outside its owned host. Transport now uses an inward application
port; the probe requires its explicit test-only profile. Portable Compose proved
all five services healthy and49 successful migrations; its exact count changes
48→49 for V50, retaining all source/migration/ACL/health checks. These are source/
harness/verifier corrections, not an architecture exception or relaxed acceptance.
Historical failures and the new revision's actual CI/integration outcomes remain
in PR76 and the R28 checkpoint.

### 2026-12-02 — R28-A03 independent capability lease boundary

`r28ContextLifetimeSuspensionExpiryAndMandatoryAuditFailClosed` now distinguishes
capability expiry from access/session expiry: a genuine issued60-second capability
expires at beforeCommit while the signed access token and session remain valid.
The protected callback and its audit roll back, a new self-metadata read remains
admissible, and protected scope use denies afterward. The same case marks meaningful
activity before an injected mandatory-audit failure and checks last_activity_at is
unchanged after rollback. No live SQL authority seed, product timeout or permission
rule changes; only the missing lease/atomic-activity verification is added.

### 2026-12-02 — R28 complete migration inventory and finite CI budget

Nam identified the stale foundation cold-start count48/stream ending49. The
current V50 stream requires49 scripts and all four authority tables; ownership
assertions now require their exact dedicated `identity_staff_writer` owner while
preserving every prior table and owner. The first focused run reproduced ownership
FAIL9/10; the corrected suite passed10/10, with a report-guard file change during
execution explicitly invalidating its all-source fingerprint. Two affected cases
then passed2/2 on stable source (`5aeca2bd455c404688eecaee90398572`); no migration/ACL
assertion removed. Report-budget guards passed3 with one POSIX-only local skip.

Hosted run46718078561 reached its45-minute ceiling with709 PASS, zero reported
failures/errors and an incomplete inventory. Digest-verified artifact15531760364
does not prove the unreported cases. Increase only the finite PG scheduling budget
to60 minutes and keep its regression guard explicit. Application/test timeouts,
retry0, all1468 required/allowed-skip identities, Docker ownership and sanitization
remain unchanged. This permits collecting complete evidence; it is not CI_PASS
until the exact new HEAD actually finishes. Nam's PR77 source-consumer ACK is
bounded LOCAL/TEST evidence; producer normal merge/postmerge remains mandatory.

### 2026-12-02 — IAM-01 native Courier producer, approved M0-v1

ADR0026/M0-v1 maps to fixed COURIER session/audience, native closed JSON transport,
existing Staff invitation/password/session/RS256 engines and public CourierAdmission.
V52 is forward-only; V51 remains Nam's Pricing reservation. Recovery reuses15-minute
RECOVERY proofs with Courier-only HMAC/AAD, sealed outbox format3 and typed atomic
password/security-version/session-revocation/audit/receipt transitions. Existing
invitation/Staff formats and historical migration bytes are retained. Dispatch's
CourierSites owning projection uses a Workflow-mapped Access callback and exact
physical-resource verification; no new dependency exception or site grant is inferred.

Owned HTTPS/SMTP/PG18 verifies actual activation/login/me/refresh-replay/logout and
recovery; an unassigned authenticated Courier gets current empty sites, and browser
cookies/Origin, other audiences, query injection, unknown/duplicate/trailing JSON
are denied. Positive site-grant and runtime Workforce UI remain separate work.
The broad local run completed103 PASS/1 worker-fixture ERROR across104 cases;
the error was at completion's current lease-row guard. The fixture mixed real moving
time with virtual+6/+8s steps. Fixed logical clocks preserve the5s lease and add an
explicit still-live cancellation assertion; final affected3/3 passed unchanged source.
No production timeout/retry, required case or deadline was weakened. Historical
failure/evidence paths and publication status are in the Task Directory checkpoint.
OpenAPI courier-native-auth.yaml passes the existing recommended-strict configuration.
Scoped producer evidence is not full IAM-01.a/IAM-02/M0 or mobile acceptance.

## M0 Workforce — accepted M0-v1 / ADR-0026, LOCAL/TEST

`StaffAdministration` issues current exact SYSTEM IAM callbacks bound to the physical
transaction. `WorkforceCommands`/`WorkforceQueries` and
[Workforce OpenAPI](../../contracts/openapi/workforce-management.yaml) provide closed
invitation, resend/cancel, verified state, masked list/detail and actor-scoped receipt
operations. `/admin/security/staff?tab=workforce` reuses Internal Shell/session and
displays actual backend states. No HR fields or Admin READ→IAM elevation.

Workflow maps issued contexts to Dispatch `WorkforceSiteAssignments`; the existing
assignment table remains canonical. Runtime cannot seal an Identity scope intent;
only the fixed Dispatch writer can seal after writing its matching receipt/fact.
Deferred checks reject either half alone. Security version/session revocation and
both owner receipts/audits roll back together. Existing NWS offline paths and
Staff/Courier/R28 purpose/proof rules remain in force, through forward V53 only.

Evidence on `feature/iam-02-workforce`: component scope+Architecture12/12
(`c80a06545bd544c48a8a9565bd351ef7`), genuine TLS/SMTP/PG18 invitation/state/recovery/
site grant/native read/revoke plus architecture/config13/13
(`665495f0e09e40d7900645429db057cc`), source unchanged. Genuine browser2/2 on owned
HTTPS/SMTP/PG18 (`6d10aeff3640433bb25cde7e68381a4f`): Root UI command→native API
consumer with the same Staff/site IDs, immediate old-session denial and persisted
revoked assignment; dedicated Admin READ is denied in UI and API. Screenshots
1440/1024 inspected locally. The earlier browser run failed in its fetch-response
status accessor, retained as FAIL; no production assertion/timeout was weakened.
Final visual adjustments were inspected at1440/1024 in consolidated run
`9daff57c0cad4085b4bd0c718cf9f7ba`:110 PG cases,108 PASS and2 stale exact-inventory
assertions FAIL. All6 Workforce cases passed, including genuine browser2/2 and
V52→V53 preserving a live Courier session/refresh, checksums and narrow ACL.
Only the exact V53 table/owner and migration-version lists were corrected;
affected2/2 PASS (`ecea3877925345429ed7ee41d342222d`), source unchanged.
Web unit325/325, lint/typecheck/build, strict OpenAPI lint and local CI guards221
tests PASS (11 existing POSIX/symlink platform skips; Linux checks stay required).
Publication update: PR79 normal-merged to actual develop`d09ed73`; same tree as
tested head`b96c982`. All5 head checks PASS: PG1477/5 allowed skips, H2845/17 skips,
Architecture23, Compose cold/restart healthy with51 exact scripts. Verified PG
artifact15572172488 SHA256`350d1cd1d740793023f7b2f15002b6a07e77efbb23728d1228c405e57be08169`.
Architecture attempt1 Maven-download HTTP failure is retained; isolated rerun
attempt2 PASS without source/policy changes. Exact merged-develop PG18/TLS/SMTP
integration3/3 PASS (`33e07badee1945499f7a07231fca1512`), source unchanged, genuine
browser2/2 and canonical PG read-back. [READY contract/evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/79#issuecomment-7335626621)
requests consumer ACK. This scoped producer result does not prove full shared
Compose/Mobile M0 or parent IAM-02 acceptance. Consumer/full-scope checks remain.
Task/Milestone status remains solely in [Task Directory](../tasks/README.md).
## M0 Network — accepted ADR0026 / M0-v1, LOCAL/TEST candidate

`CarrierNetworkCommands` consumes genuine issued Admin command context and exact
physical-resource verification; six READ codes remain separate from explicit WRITE.
Forward V54 preserves old offline evidence, the V53 Workforce proof branch and
canonical registry IDs/history. Registry writes own receipts/audit and validate
complete facts at deferred commit. Orders booking and Dispatch custody checks stay
behind fixed owner read/lock predicates; no private foreign table access is added.

Core Network PG/config/architecture27/27 PASS, source unchanged
(`7553bfdbe135495ead14ba4b4fa90642`), including strict negative type-exception fixture,
missing-binding503, actor revoke/expiry/resource lifetime, create/version, duplicate/
stale/inactive denial, exact replay/race and commit-fault rollback. Earlier V54
owner/deferred-proof/custody-permission/commit-wrapper failures remain in the Task
Directory checkpoint. HTTP/UI, real booking-use denial, coverage/public consumers,
full migration/regression CI and publication/integrated acceptance remain pending.


### 2026-12-02 — M0 Pricing publisher consumer, PRC-01.a

BC-319–328/R28 bound to default-off TariffPublicationCommands → genuine Workflow/Identity physical callback → Pricing JDBC/V51 writer; strict [HTTP contract](../../contracts/openapi/pricing-tariff-publication.yaml), Finance `/finance/pricing` reuses Staff/Internal shell. All current affected route scopes, immutable history/Quote snapshots, original-key receipts, audit/rollback/lease/same-instant races and R29 deny are preserved. No private cross-domain SQL, new issuer, direct runtime DML, Production activation or browser artifact upload. Source8db2640; integrationb09f2f9. Local genuine Compose UI/SMTP/grants/publication/new Quote/historical Quote Booking/read-back/revoke12 scoped cases and SELECT-only PG invariants PASS;5 focused PG cases/configuration1,14 core unit/Architecture23 and Web client10/UI3/OPS1 PASS. Historical setup/adapter/owner/test-assertion failures retained; exact required CI, legal merge and postmerge remain necessary. Single status/evidence [checkpoint](../tasks/README.md#m0-nam-20261201); .a TESTING, parent/M0 not DONE.

Separate Spring Foundation inventory follow-up: PR76 exact960 PG artifact15535822363 (digest verified in checkpoint) exposes a stale version list through49 in `PostgresFoundationTests.validateAndRerunPreserveDataAndChecksums`, plus `merchantR01SearchCommentsAndScope` with insufficient sanitized causal detail. Combined V51 correction appends50/51 without removing old versions, keeps validate/checksum/rerun/data assertions and accounts for exactly five additional canonical-owner Pricing tables (176); V50's four Identity tables remain owned by identity_staff_writer. Static migration/table binding and offline test-compile PASS, targeted Spring PostgreSQL execution BLOCKED by Docker Engine API timeout. Prior TC foundation10/10 does not prove this separate Spring class. Producer R01 owner diagnosis, exact-head CI, legal merge and postmerge acceptance remain mandatory; no new production/schema/ACL mutation or relaxed assertion/timeout/retry.

R01 causal source follow-up: its guarded V46→latest upgrade still expected3 scripts through V49. Consumer V51 requires exactly5 (47–51); producer V50 requires4. Correct only the consumer migration delta and preserve protected-comment bytes/checksums, exact owner/ACL, illegal-write denials, atomic rollback, replay/current authority, cursor expiry and race deadlines. Static actual-script binding and final offline test-compile PASS; TEST_FIXTURE_DEFECT with high static confidence, not a flaky/runtime-defect classification. Fresh corrected-head required PostgreSQL CI and legal producer integration still prove final closure; local targeted PG unavailable while Docker Engine API is unresponsive. Source handoff is linked at the existing Task Directory checkpoint.

Corrected producer949 fixture support is published without runtime/API/migration changes. Consumer4c H2/PG bootstrap failures executed0 tests: WRAPPER_VERSION/DOWNLOAD_FAILED, CURL22/WGET8; they are not evidence of a product regression. Add finite HTTP400–599 diagnostics only when cURL returns22, with strict private-log parsing and ambiguity/injection rejection. No headers/body/URLs/credentials, trust/version/TLS/checksum/retry changes, workflow/protection edits or disabled required test. Offline real-wrapper/privacy17 and full CI guards225 PASS. Instrumented exact-head CI must supply the server status and full required inventory before acceptance; bounded recovery history and actual run timestamps are retained in the single checkpoint.

Evidence: Architecture23/23, fresh PG18 public4/4 (`2b780e0661a290404548c0cc14099b5217fd6665de93979cc4344ff23bcd9aac`, source unchanged), UI fixtures4/4 (not full-stack), strict Redocly0/0/0 + Ajv actual wire5 checks, real Compose browser12/12 desktop/mobile and PG counts unchanged. Local screenshots reviewed after checkbox/timer corrections; no CI browser artifact upload. Existing browser smoke keeps every prior Customer/Business-contact/CUS-01/security assertion and adds public coverage. Finite report inventory now requires5 snapshot unit tests and6 new PG cases across the two Pricing change-sets; every pre-existing identity/negative/skip identity remains. Local149 report+72 other guard checks PASS; required CI/legal merge/postmerge acceptance pending. Task status only [Task Directory](../tasks/README.md#m0-nam-20261201); R28 publication remains a genuine producer/integration dependency, not a reviewer approval loop.


## M0 Network HTTP/UI — registry checkpoint02/12

[Network wire contract](../../contracts/openapi/carrier-network.yaml) maps current
SYSTEM ENTRY+NETWORK_READ+explicit NETWORK_WRITE to immutable registry commands,
strong versions and own actor/Realm receipts. READ history exposes committed future
configurations while original current-effective site semantics stay unchanged.
The private existing SYSTEM transport retains unknown commands by actor in memory,
never bearer/browser storage or automatic retries. Six READ projections stay intact.

HTTP/history28/28 + trailing JSON1/1 PASS; genuine browser2/2 within owned PG18/TLS
case PASS (`09d1d9f3b5ac4eaeabd9896dad5529f4`, source unchanged), persisted site/link
read-back,1440/1024 visual review. Web331 unit +6 presentation cases PASS, strict
OpenAPI/lint/typecheck/build PASS; historical failures and their bounded corrections
remain at the Task Directory. V54 candidate is renamed byte-for-byte to V56 after
Nam's V55 reservation; only stale V54 build output was removed after duplicate
function failure. Corrected V56 cohort36/36 PASS
(`d3116b1c0c3a4eea88cc0831cd1d6b34`, source unchanged), including current-source
browser2/2, fresh/upgrade/checksums/owners and Staff/native/architecture regression.
Local CI guards221 tests PASS/11 existing Windows skips. No integrated migration,
Nam Pricing implementation, lock guard or old checksum was changed. Merchant
coverage/public, actual open-work guards, full CI/enabled Compose/normal merge and
postmerge remain required; no full OPS-01/M0 result is inferred.


## M0 Coverage producer/read — unmerged continuation02/12

Merchant owns immutable coverage DRAFT1/PUBLISHED2, three bounded private tables,
receipts/audit and interval CAS. Dispatch supplies fixed key/reference/redaction
ports, without private foreign relation privileges. Shared current Network issuer
and physical transaction checks serialize cross-owner command keys; exact replay
precedes stale preconditions. Fresh/owner/core3/3 PASS after a retained PL/pgSQL
CASE syntax failure. HTTPS create/publish/receipt/current denial proof PASS with
existing genuine registry browser2/2; no production admission/lock guard changes.

Admin latest committed list/detail and public current published stations/coverage
are bound in [Network OpenAPI](../../contracts/openapi/carrier-network.yaml).
One physical read-only RR snapshot provides server asOf to existing published
Pricing owner facts; exact canonical dataset/service/route is checked first.
The additive public tariff read overload performs no mutation or calculation.
Fresh/owner/architecture/actual HTTPS/public27/27 PASS
(`a54b6f2d88ea477980f9ec5aa13df068`, source unchanged), including controlled source
failure503 with no fabricated zero/success and restored ACL. Nam's interface-shape
ACK is scoped; V55 combined publication cutover, Coverage browser, genuine open-work
guards, enabled Compose and full publication/integration remain required. The
PR77 merge-order hold was released after normal merge b6adfa0. Combined source
e3641ca ran20 PG18/TLS/config/architecture cases:19 PASS/one genuine browser FAIL;
retained evidence confirms a finite read-lock busy response, while refresh/me/context
all succeeded. Explicit manual read recovery and real publication cutover checks
continue at48d304c; no production admission changes. Combined Web342 and local
report/privacy149 checks PASS. Full current-source acceptance remains pending;
task status only in README.


Current Coverage HTTPS acceptance1/1 PASS (`13cd7fc8f0cd4ea0a87df49b163526ac`,
source snapshot ab30a442abb5d25a61f2323961ab1df76dcadd501fe89358435050664903bab1,
unchanged): genuine Admin/READ/guest browser3/3, Coverage draft/publication/reload,
actual active public site/hours and390px layout; owner read-only DRAFT/PUBLISHED
read-back, runtime private SELECT still denied. Genuine R28 publication cutover
uses physical server snapshot and exact old/new published tariff version, no Quote
mutation. Historical browser/selector/private-read assertion failures remain at
[Task Directory](../tasks/README.md#m0-hoang-network-20261202). Full enabled Compose,
open-work guard acceptance, required CI/normal merge/postmerge and consumer ACK
still remain; this is scoped producer evidence, not parent/M0 completion.


Network open-work continuation: real Customer signup/OTP, Quote/Booking and scoped
Operations SMTP/intake browser precede guard assertions; cohort69fa7da1 PASS1/1,
genuine Ops browser1/1. Registry deactivation/capability/link changes deny while
preserving actual immutable snapshots and UNPAID. Owned enabled portable Compose
has READ/WRITE2 scoped PASS and corrected guest1 PASS after exact proxy security
header deduplication; no weaker browser validation. SELECT-only PG confirms53
migrations,9 registry receipts/audits and4 Coverage versions/receipts/audits, with
runtime private privileges still denied. Bootstrap flags off after genuine invitation
activation. Historical prerequisite/compiler/read-back/header/orchestration failures
and remaining exact-source publication work stay at the single Task Directory.


Corrected current HTTPS/Pricing/browser acceptance7129078990d04368a6d554372ae324e7
PASS1/1, genuine browser3/3, source unchanged. Core/open-work487c83ef PASS includes
exact-coordinate public producer denial before DB rounding. Manual read recovery
remains bounded user actions with framework/mutation retries0. Owned current Compose
restart SELECT-only checksum/count/ACL comparison and existing READ browser smoke
PASS; no new records from verification. Full exact-head CI and legal integration
remain pending; authoritative state only in Task Directory. Existing SYSTEM
Business Admin producer contract for Nam's PR82 is SOURCE_AVAILABLE, not a Merchant
DB-principal grant or a claim of three already-provisioned actors on Nam's target.

Portable Compose continuation at application sourcee99940be: real Workforce
browser2/2 and SELECT-only8 invariants PASS; native Courier invitation/activation,
site grant/revoke, auth-version/session invalidation and disable/reactivate use
existing M0 producers. Real Personal Operations browser1/1 plus SELECT-only11
invariants PASS through Customer OTP→Quote/Booking→Workforce invitation/site scope
→two scans→atomic custody/receipt/tracking→Customer timeline. Eleven negative/replay
cases include simultaneous original-key replay; immutable accepted/negative snapshot
MD5ed519c15b6d53fc7707c4fc35f0b0d35 is identical, UNPAID53000 unchanged.
Earlier zero-business Network cohort remains historical; new canonical link raises
registry receipts9→10 before genuine business acceptance. No Business/Merchant or
full M0/M1 completion is inferred. PR83 current Architecture24 and H2862/17 PASS;
verified cold Compose53-script inventory exposes verifier's stale52 constant.
Bounded inventory correction preserves all existing boundary checks; current PG
CI terminal evidence and exact correction-head publication remain pending.
Same-cohort Operations revoke/new-grant6 checks PASS: old-session401/current
without-INTAKE403, replacement grant invalidates the intermediate session401,
fresh original-history200. SELECT-only11 invariants and immutable business hash
remain identical. Wrong-site403 and Customer-audience401 use genuine sessions.
Native portable Courier refresh/replay/logout/genuine SMTP recovery4 stages PASS,
41 checks in that run, with no mobile/OS-storage completion claim. Terminal PR83
PG artifact15590834591 proves1503 executed/1447 PASS/56 failed/5 allowed skips.
Shared Merchant callbacks had an unconditional Network binding check; scoped
conditional fix preserves normal Merchant admission and explicit Network guards.
Nineteen upgrade-count expectations gain only the unpublished V56 script, retaining
all history/checksum/ACL checks. Frozen-source59-case regression is pending, followed
by exact correction-head full CI. Current PG failure is not a PASS or infra retry.
Frozen59-case continuation ends56 PASS/3 failed on snapshot11b40e07; two stale
schema-wide FK expectations become the exact five accepted Coverage evidence/registry
edges, with every other cross-module FK denied. Legacy-key case's single wrapped
SERVICE_UNAVAILABLE is retained without guessing SQL cause; existing safe test SQL
observer is reused, no product retry/timeout changes. Targeted3/3 then PASS on
unchanged snapshotf67b85f6. Compatible prior56 cases remain evidence, not an earlier
59/59 claim. Local guard225 total:212 executed PASS/13 Windows skips. Current Nam develop7296814 adds
only accepted Merchant policy/docs, ready for source-compatible integration.

Corrected PR83 published59d9b44 all5 CI SUCCESS: PG1503 executed PASS/5 allowed
skips (verified artifact15598450441), H2862/17, Architecture24 and cold/restart
Compose53/current scripts/ACL/no automatic accounts. Owned source-labelled59d
rebuild: five-stage28-check smoke, READ browser1/1 and PG11+8+9 read-back PASS;
immutable business snapshot retained through restart and genuine scope lease renewal.
Source-compatible Nam PR85 normal-merged5a744ac after verified exact-head PG1498/5
and Compose/header/browser PASS. Shared Nginx bytes match; new TLS-header assertion
and inventory53 are both retained in the merge, as are both evidence histories.
No application/migration delta versus tested59d; final strict merged-head CI remains
required. Native on-target SYSTEM/Org-context receipts from Nam release the old V42
operator gap; Business shipping authority/contract remains independently pending.

### 2026-12-02 — MER-01/02 real Compose evidence download

Genuine LOCAL/TEST Customer submit→information request→resubmit→independent SYSTEM approval/atomic Organization+Owner reuses V42/V43 and actual SMTP/private storage/ClamAV. TLS edge duplicated Backend security headers, so the strict Admin evidence consumer rejected HTTP200 `nosniff, nosniff`. The exact existing PR83 Nginx correction is reused to hide upstream duplicates and emits exactly one existing no-store/nosniff/no-referrer value; client validation, auth, evidence privacy and DB invariants remain unchanged. Existing Compose verifier now exercises real static200/publicAPI200/privateAPI401 header contracts (RED before, GREEN after correction). Reviewer UI downloads both original SHA256-matched files; exact current-scope/revocation/activation/race/rollback source coverage is reused from digest-verified PR82 PG artifact (104 Merchant-named cases PASS, no new Backend delta). [Single task/runtime record](../tasks/README.md#m1-nam-20261202) distinguishes current patch CI/integration from completed local checks and Business/Station/Finance dependencies. No full M1 or Production acceptance inferred.


### 2026-12-02 — Hoàng M0 integrated foundation closure

PR83 normal protected merge0f9901895f8d6277390a6605f3ff8b2b45d573f3 preserves tested
de07 product trees and all5 exact-head CI PASS. Digest-verified PG15599814957:
1503 executed PASS/5 allowed skips; Architecture24, H2=862/17 allowed skips;
Compose15599940522 cold/restart53/source/ACL/headers/noAutomaticAccounts PASS.
Both owned backend/web images rebuilt at actual0f99018; postmerge API/native/public
28 checks/5 stages + READ browser1/1(retries0), verifier and SELECT-only Intake11/
Network8/native9 PASS. Original two-parcel business snapshot remainsed519c15b6d53fc7707c4fc35f0b0d35,
UNPAID preserved, bootstrap/onboarding off. Actual populated-target accounts/grants
are distinguished from clean CI zero-account checks. Native current-scope expiry,
explicit regrant/old-session revocation and recovery/logout preserve original facts.
Task-level accepted IAM01/02/OPS01 DoD and M0 scoped increments are documented at
[the single current Task Directory record](../tasks/README.md#m0-hoang-closure-20261202).
Nam993681 genuine Merchant/Business-context acceptance contribution is preserved;
IAM-01.b does not imply shipping authority. Shared M0 Courier emulator/PR86, parent
DEV01/OPS02 future scope and genuine Business/Finance M1 dependencies remain explicit.
Status publication remains pending the normal acceptance-change merge. No new
purpose/provider/permission, private cross-domain SQL, historical migration edit,
production activation, fabricated receipt/assignment or financial state is implied.

### 2026-12-02 — OPS-02.b own initial intake receipt reload

OPS-02.b remaining-gap assessment on PR83/de07 found that the existing Ops view
restored Handling events after reload but retained its command receipt only in
React memory. Additive [contract](../../contracts/m0-foundation/station-intake-history.md)
and [closed OpenAPI](../../contracts/openapi/operations-intake-history.yaml) bind
one current OPERATIONS actor/site/shipment to the stored Dispatch acceptance,
ACCEPT receipt and authoritative exact custody set. Existing physical transaction,
SITE_READ/STATION_INTAKE, organization/route/UNPAID policies remain mandatory;
no migration, grant, purpose, mutation, holder editor or second engine is added.
The legacy Station consumer and closed station-cargo v2 DTO remain compatible.

PG scoped current-authority/privacy/read-purity1/1 PASS (`dc4414c10fb544a39eba7902d696fb38`,
source snapshot4004efa397c35edeec0dd5141d56969d3e607c58844bba8c472f12a7d93557a2).
Business canonical pipeline + genuine HTTPS browser/PG2/2 PASS
(`d9d7594b46ea4c5390486dadb5f8f9dc`, snapshotb6a9b74b403e72de6f39b62577885800c143e01cd9cc17792bb340b136966ad7),
including receipt persistence for two genuinely booked/scanned/accepted Personal
parcels after reload, own actor/site/time, unchanged UNPAID and exact PostgreSQL
custody. Scoped Business fixture coverage is distinguished from pending genuine
Business entitlement/booking acceptance. Both runner snapshots remained unchanged.
Final wording/reload genuine browser1/1 PASS (`ba642f65e1464339937515b63d2eec71`);
Architecture24/24 PASS (`f3edb98bf4a44ca4a9f8fdf7813bddf5`). Both final source
snapshots35acd179a080c30914f87e4ef3873d6a0b4e1ba1b67e23f0511702f7d19f9e31
remain unchanged. Mobile390 screenshot inspected. Web unit344/344, presentation17/17, full lint/typecheck/customer build and
strict OpenAPI PASS. Initial OpenAPI metadata lint failures (missing server/summary,
then localhost publishing rule) were corrected without rule exceptions. Required
CI now includes this contract's strict lint. Source-labelled b589 backend/web
images are healthy on owned Compose; genuine original two-parcel browser1/1 PASS,
receipt persists after reload with actor/site/time, no Intake writes, three API
denials and desktop/mobile390 screenshots inspected. SELECT-only11 checks before/
after preserve original snapshoted519c15b6d53fc7707c4fc35f0b0d35. Required exact-head
CI, normal merge, postmerge and full OPS-02.b DoD remain pending. Task status remains
solely in the [Task Directory](../tasks/README.md#ops-02).


### 2026-12-02 — OPS-03 selected Shipment and scan feedback

Task controls require rejecting a wrong-Shipment parcel during unfinished intake,
explaining duplicate scan progress, and lookup by exact Shipment/barcode. Existing
UI silently changed Shipment and described duplicates as another scan. It now
keeps the selected expected set, rejects that barcode before any scan POST, reads
already-scanned facts with a clear unchanged-progress message, and provides explicit
navigation/current-site AP-SIM lookup through the existing GET. No production
Backend/API/migration/permission or custody/finance engine change. Pending/unknown
commands still lock navigation; private prepared labels cannot cross Shipments.

Presentation20/20 and Web344/lint/typecheck/build PASS. Historical19/20 fixture
failure is retained: private-label navigation now explicitly chooses the other
Shipment and keeps all binding assertions. Genuine HTTPS/PG browser1/1 PASS on
unchanged9e869f178929e629f541e39f394938a22c17c270c5058e6673462f56ebb20b78
(1e54f80f8209486daf450ca2a06f2d52): two real two-Parcel Bookings; exactly two scan
POSTs for the chosen Shipment despite lookup/duplicate/foreign barcode; one
acceptance,2 custody rows, receipt/reload/Customer tracking and two UNPAID
obligations. Foreign Shipment0 scans/acceptance/tracking and2 actual Parcels are
asserted against PostgreSQL. Desktop/mobile390 inspected. Accessible help text
association adds no business behavior. [Single current record](../tasks/README.md#m1-hoang-ops03-controls-20261202)
keeps Compose/current-head CI/normal integration and genuine Business still pending.


OPS-03 owned portable Compose continuation at source-labelled d36aac4 backend/web:
genuine browser1/1 PASS, retries0, actual two new two-Parcel Bookings via existing
Customer/Operations actors; no invitation/proof replay or new grant. Current-site
lookup/duplicate/foreign barcode leave exactly two chosen scan POSTs; one acceptance,
exact custody/receipt/reload/Customer event. SELECT-only17 checks PASS, other Shipment
has0 scan/acceptance/tracking and2 real Parcels, both UNPAID53000. Scoped snapshot
91f518d887b4eeb15efb80e08aa9ffe9; original cohort11 checks still match unchanged
ed519c15b6d53fc7707c4fc35f0b0d35. Compose desktop/mobile390 screenshots inspected.
Current-head CI/legal integration/postmerge and genuine Business stay pending.
Nam PR88's cross-JVM immutable-submission hash regression blocks publishing the old
MER-01 DONE contribution unchanged; source review7346391629 preserves strict facts,
48 historical byte orders and no data/ACL rewrite, pending exact new-head CI and
actual restart evidence. Do not conflate this with Hoàng's completed M0 foundation.

### 2026-12-02 — PR87 required PG failure and Merchant regression reconciliation

PR87 exact26fabb3 PostgreSQL inventory1503 executed retains1502 PASS/one network
HTTPS lifecycle assertion; digest-verified artifact15609380292 remains FAIL. The
unchanged exact case then passed genuine PostgreSQL/HTTPS1/1 locally, which does
not identify the original cause or replace required CI. Diagnostic-only classifier
adds a case-bound allowlisted Java source line, without raw messages, response
bodies, stacks, identity values or any change to test acceptance. All44 sanitizer
tests PASS, including foreign/malformed/injected-frame denial. MER-01 current row
reopened to TESTING after Nam's genuine cross-JVM immutable-snapshot regression;
old acceptance history is preserved. PR88 current PG bootstrap separately failed
with literal HTTP429 before test discovery; only that terminal job was rerun once.
[Current integration evidence](../tasks/README.md#m0-hoang-closure-20261202) keeps
Hoang M0 completion evidence distinct from pending PR87/88 integration and Business
entitlement/Station acceptance. No product code or migration changes in this batch.

### 2026-12-02 — Merchant submission snapshots across JVM restarts

Postmerge develop0f99018 genuine reviewer read returned409 STATE_CONFLICT after Backend replacement while all25 canonical business-table fingerprints remained unchanged. Two independent offline JVMs each verified both stored revisions against exactly one of48 historical nested Map.of key orders; default-JVM serialization matched neither. MerchantSubmissionSnapshot now sorts both nested contact/evidence maps for new writes and verifies historical digests against the bounded original key orders without changing stored hashes, authenticated contact/submission facts, evidence order or privacy/authority checks. Command HMAC fingerprints and historical migrations are unchanged. MerchantSubmissionSnapshotTests:3 focused tests PASS covering all48 map orders, stable new hashes and changed input/name/policy/contact/evidence denial. Existing runtime/CI evidence remains historical; current full MER-01 acceptance stays TESTING pending corrected runtime, required CI, merge and postmerge restart verification.


### 2026-12-02 — OPS03 reusable Network fixture count correction

The Operations browser deliberately creates a second real Customer Booking to
prove wrong-Shipment rejection without scan/custody. Reused Network open-work
assertions now expect2 Bookings/4 Parcels/2 UNPAID, keeping2 custody and all original
exact-set/replay/rollback/source protection plus comparison0scan/acceptance/tracking.
Historical e0fb fullPG remains FAIL1505/1506; a separate local run also observed
Acceptance503 before aggregate assertions. Its cause remains unresolved. The
strict200 requirement is unchanged and exactlyonePOST is additionally asserted;
there is no recovery-as-success branch or command retry. Test-only admission
wrapper preserves the original failure and logs only enum/source locations.
Fresh genuine Registry runs41fe8c6 and519344c PASS1/1, with source snapshots unchanged;
these do not replace required current-head CI/integration or Business acceptance.
[Single current record](../tasks/README.md#m1-hoang-ops03-controls-20261202).

### 2026-12-02 — Combined PR87 verification and strict actual-base update

Combinedba2343e keeps Nam f83c810 Merchant commits unchanged and MER-01 TESTING.
All five latest checks PASS: PG1506/5 allowed skips, H2865/17, Architecture24,
Compose53 cold/restart and real Customer11/PG; all artifact digests verified.
Owned labelled backend/web plus genuine API/native/public28, receipt browser1/1
and SELECT-only11 preserve the original immutable two-Parcel facts and UNPAID.
Both screenshots inspected; native scoped lease renewal preserves old history and
revokes the old session. Historical Network assertion failures remain explicit;
three fresh JVMs and combined87/89 fullPG pass the same HTTPS case without a claim
that its original cause is fixed. Separate OPS03 current Registry/browser503 issue
remains under investigation with original Acceptance200, no mutation retry.

Actual develop advanced925b967 through PR84; normal PR87 merge was rejected by the
existing strict three-check rule, so47be5bb preserves that source via a normal
merge. No rule/required status is changed or bypassed. Backend/Web/contract trees
match testedba; mobile/Compose lifecycle delta is preserved and new exact-head
CI remains mandatory. Diagnostic-only46 privacy guard tests pass; new labels carry
only allowlisted source locations and bounded HTTP/enums, not raw messages or
credentials. [Current evidence](../tasks/README.md#m0-hoang-closure-20261202) keeps
feature publication and genuine Business dependencies distinct from proven M0.

### 2026-12-03 — FIN-01.b read-only Charges consumer

Nam `feature/fin-01` reuses the public Identity contract3cf and existing Finance
obligations. Finance filters current exact scope before keyset paging; workflow
checks the actual Resource and physical transaction with Identity, then uses the
Orders-owned minimal immutable Booking snapshot port. `/finance/charges` retains
the Internal shell and Staff session engine with isolated FINANCE audience/me,
Realm, scoped grants, fragment-scrubbed invitation and GET-only data requests.
UNPAID remains distinct from payment/revenue; no money mutation, Nam migration,
runtime privilege, private cross-domain SQL or Production behavior is added.

Focused reader/snapshot/bridge/HTTP/architecture27 and shared Staff/Pricing/Station
frontend21 tests PASS; five isolated Finance browser cases PASS across3 initial
cases, one corrected synchronization rerun and one invitation retry case. An
additional invitation-scrub unit also PASS; no source assertion was weakened. These synthetic units do not prove
native Identity producer or full runtime acceptance. Genuine provisioning, HTTPS,
PG18 read-back, revoke/race evidence, required CI and normal merge/postmerge remain
required. [Canonical API and binding](../../specs/018-billing-ledger-fees-invoices/design.md#m1-finance-charges-consumer-api)
and [single Task status](../tasks/README.md#fin-01) preserve IN_PROGRESS.


## Identity Finance Charges producer — ADR0028

IAM-01/IAM-02 supply the bounded FIN-01.b authority dependency under the accepted
[Owner decision](../../specs/018-billing-ledger-fees-invoices/design.md#m1-finance-charges-admission-20261203)
and [ADR0028](../architecture/decisions/ADR-0028-local-finance-charges-identity.md).
[Producer contract](../../contracts/finance-charges-authority/README.md) and
[closed Identity OpenAPI](../../contracts/openapi/finance-charges-identity.yaml)
bind isolated FINANCE Staff invitation/SMTP/activation/authentication, current
SYSTEM Workforce capability grants/revokes/receipts, finite exact scopes and
current same-ConnectionHolder callback admission. V57 is forward-only, reusing
existing NOLOGIN owners; default-off LOCAL/TEST, with no money or provider mutation.

Source checks: FinanceChargesPostgresCases exercises genuine controlled SYSTEM
invitation/SMTP/activation/login, purpose isolation, canonical scoped grant/replay,
receipt/admission failure rollback, future/expired lease, no idle extension,
stale/revoked session, forged/escaped/thread/physical contexts and concurrent revoke.
ProductionFinanceCapabilitiesHttpTests binds strict DTO/precondition/sibling receipt
routing to the application port. Nam's Finance/Orders/workflow tests preserve
scope-before-paging, immutable Booking references and current Resource admission.
Admin Finance transport/browser units cover exact scopes, separate target/capability
versions, original-key outcome recovery and READ-role denial. Scoped fixtures do
not replace genuine acceptance on the two existing obligations; that integrated
HTTPS/browser/PG evidence, full required CI and normal feature merge/postmerge remain.

FinanceHttpsRuntime now exercises the actual trusted TLS server, SYSTEM invitation,
SMTP fragment/activation, isolated secure cookies/CSRF/login/refresh, current `me`,
grant/replay/revoke/receipt and real Finance-owner query in the bound transaction.
Its scoped Organization fixture contains no Finance obligations and does not replace
the genuine two-obligation Business/Personal acceptance. FinanceUpgradePostgresCases
proves populated V56→V57 byte-preservation of11 Identity fact sets, unchanged53
historical checksums/cluster roles, old Staff replay/current reads, zero new grants,
and narrow runtime/writer/PUBLIC privileges. These two new PG cases are mandatory;
the published V57 migration remains unchanged.

FIN-01.b original-cohort continuation03/12 on actual develop208: clean-source owned
Compose V56→V57/54scripts/ACL/readiness PASS, prior53 checksums/eight volumes retained.
Native SYSTEM invitation/SMTP/Finance activation/login, exact Personal/Business
obligation grants, scoped list/detail/keyset/filter/reload/mobile/immutable snapshots
and current denial/revoke PASS. SELECT-only27-table fingerprints unchanged; both
charges59000VND/UNPAID. Two grants revoked, actor disabled, zero active sessions/refresh,
four receipts/four audit links verified. Original Customer Personal/Business Tracking
and UNPAID read-back also PASS, with helper failures preserved separately. No new
Booking/intake/financial mutation, credentials or CI browser artifact publication.
[Actual cases and independently verified terminal CI](../tasks/README.md#m1-nam-finance-genuine-20261203),
[consumer handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/93#issuecomment-7364797814).

Full fd PostgreSQL artifact15649557201, SHA256
`037000ee707cc754ecefd4b30bf86bda54c6b064fbd9d6dd5ed52349e11ff925`,
retains FAIL1523/1526 executed with three current-stream inventory assertions.
Exact local RED3/3 at source889c386 reproduces both missing57 version lists and
the missing four Finance authorization table/owner entries. Additive fixture
correction keeps every old expected version/table/owner and all checksum,
unchanged-row and replay checks. GREEN3/3/sourceUnchanged on fresh owned PG18;
both temporary fixture cleanups PASS. No migration, product source or required
gate is changed; corrected-head full CI remains pending.

Orders support for OPS-04 request7360896285: public `StationParcelReads` and the
unwired `JdbcStationParcelReads` prepare an exact six-field projection for at most100
Dispatch-held parcel/shipment pairs and a canonical barcode resolver. Current
authority is checked against the actual physical transaction before/after reads;
Dispatch supplies current held-binding verification. Orders validates the complete
existing Station handling event/parcel set without returning contact/owner/price
data. No new runtime wiring, route, permission, migration or business mutation;
the separate Inventory/Sorting/Manifest proposals remain PROPOSED. Adapter security,
missing/inconsistent facts, bounded exact refs and revocation tests are scoped
preparation, not genuine M2 acceptance. [Contract binding](../../contracts/station-inventory/README.md#orders-projection-preparation--nam).

03/12 bounded Station M2 amendment: actual Owner decision
[NAM-M2-STATION-OPS-LOCAL-20261203](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7364956843)
supersedes the preceding PROPOSED status only for the accepted exact-Station
Inventory/Sorting/Manifest scope. OPS-04 current implementation binds
`StationInventory`/`JdbcStationInventory` → issued current OPS physical resource →
`StationInventoryQueries` → original `StationParcelReads`/canonical labels;
GET list/detail `/api/v1/ops/sites/{siteId}/inventory` and UI `/ops/inventory`.
V58 preserves prior migrations, data and function ACLs; explicit Workforce M2
permissions use existing active Station capability with no implicit Staff grant.
HTTP closed query/body/projection failures, current grant/resource lifetime,
revoke/expiry and V57 upgrade/ACL cases are bound in `StationInventoryHttpTests`,
`StationInventoryScopePostgresCases` and the owning `IdentityGrantApplicationTests`.
Frontend typecheck/lint, Orders6/HTTP5/Architecture11, PG scope/V57-upgrade/resource3
and Finance/Courier/Workforce/cold-start4 PASS. Runtime ada0135/HTTPS5743/PG18.6:
original M1 two-parcel Personal cohort inside six current held parcels, genuine
SYSTEM invitation/SMTP/browser activation for a distinct viewer, future403/
current200/expired403 on the same session, exact barcode/detail/keyset,196-table
unchanged GET snapshot, full desktop/mobile/reload/offline/revoke/private clearing
and mobile navigation PASS. Temporary viewer DISABLED; PG3 grants REVOKED/v2,
6 assignment receipts/8 commands+8 audits/0 scope/session/refresh. Original Staff
ACTIVE,145 cargo/business tables unchanged, V58/54 prior checksums/ACLs/8 volumes
preserved. Masked screenshots visually inspected. Earlier driver failures retained;
final cross-actor browser run passed fully. Full153 report guards PASS on c046;
Backend/CI trees unchanged at ada. Inventory-specific PG recheck1 PASS after
adding a foreign-thread denial, lease expiry at physical beforeCommit and a real
overlapping revoke/read: pg_locks confirms the revoke waits on the existing
Identity lock until the issued Inventory read commits; the old session then fails.
Required feature CI/legal merge/
postmerge and Nam's original Business cohort integration remain outstanding;
no OPS-04 or full M2 DONE. [Detailed binding](../../contracts/station-inventory/README.md#inventory-implementation-binding-and-scoped-runtime-evidence).

Subsequent Owner decision NAM-M2-STATION-OPS-LOCAL-20261203 (PR95 comment7364956843,
Hoang ACK7365203877) authorizes the bounded site Inventory and separate
Sorting/Manifest policy. For Hoang request7365685422, additive
`StationParcelRoutingReads` reuses the existing six-field Inventory reader and
original complete Parcel/event binding, reads immutable confirmed Booking route
facts and resolves the exact historical service through Pricing's public
`HistoricalTariffServices`. It returns nine non-sensitive facts, no current price,
customer/organization data, foreign private SQL or inferred service. Actual joined
resource/current held-pair checks surround disclosure; changed handling or missing
facts fail closed. Orders routing4 + Pricing historical3 + existing Inventory6 +
Architecture11 targeted PASS; seven additive cases are mandatory in both full H2
and PG inventories with missing/renamed/failure/error/skip rejection. Source remains
unwired with no endpoint, grant, migration, custody/Tracking/payment side effect.
Required integrated CI, genuine Hoang OPS UI/API/PG acceptance and postmerge gates
remain outstanding; preparation is not OPS-05/06 or M2 DONE. [Contract](../../contracts/station-inventory/README.md#additive-booked-routing-facts-for-ops-0506).

OPS-05 bounded Station current-route preparation03/12: Dispatch's new
StationNetworkRoutes port/adapter uses existing registry SELECT only and the
genuine held OPS callback contract; exact direct link, current-effective
site/link versions, environment, capability, service/dataset/areas/drop-off and
expiry are checked without mutation or PII. Scoped SQL6 + original Orders4 +
Pricing3 + Architecture11 =24 PASS with unchanged source fingerprint. No runtime
Bean/API/UI or Sorting persistence is claimed. The explicit new-object ACL
conflict and current coverage transaction bridge remain documented in the
[implementation assessment](../../contracts/station-inventory/sorting-manifest-dependency.md#ops-05-implementation-assessment-03122026);
Nam clarification7368187164 pending, V58 immutable. Required full catalogs retain
all previous methods/skips and add the six cases; no OPS-05/M2 DONE.
The existing mandatory PG18 NetworkRegistry method additionally PASS with the
new projection on actual producer-created site/link rows under existing runtime
SELECT ACLs, current-version/stale denial and unchanged link fingerprint. Its
scoped held-pair/clock fixture is not issued OPS acceptance. Existing genuine
HTTPS Booking/SMTP Ops intake/open-work regression also PASS in that same case;
initial missing-bundle failure retained, matching-source artifacts restored, no
source workaround. Five affected report guard methods PASS. Metadata48parents/
39increments/73anchors/530local targets validated, no broken local target, no
Nam/Triet status change or new Sorting migration/ACL.

OPS-04 update03/12: PR98 normal merge developf301a28 preserves original Nam PR96
history. Premerge97 all5 checks PASS; digest-verified exact catalogs Architecture24,
H2902PASS+17allowed skips, PG1548PASS+5allowed skips/0failure/error, guard and
clean Compose. Actual-f301 production Compose original-Personal native/browser/
PG postmerge PASS116checks;2original M1 Parcels inside6held; same Staff, no new
actor/upstream replay. All196 table hashes equal during GET,145cargo fingerprints,
holder/Tracking/UNPAID,55checksums/frozenV58, ACLs/roles/membership and8volumes
preserved. Final PG2read scopes REVOKED/v2,4assignment receipts/4commands/4audits,
0current scope/session/refresh, original Staff ACTIVE. Original cross-Staff/
future/expiry/offline/visual/race proofs remain source-compatible. Actual-f301
all5 CI PASS, including independently
verified PG15693438798/1548PASS+5allowed skips/exact catalog and clean Compose
artifact15691718679. PR99 initial9aa PG job144057992359 failed at CURL429 bootstrap
before Java tests; failure retained, current docs-head CI still required.
Nam's [final original Business19443 receipt](https://github.com/phamquoainam/logistics-capstone-project/pull/99#issuecomment-7371668151) closes the consumer gap
on the same actualf301:7Inventory UI/API/PG groups for exact2Business+2Personal
inside total4 and6Customer groups PASS;142tables unchanged during GET,
140cargo/business fingerprints/holder/acceptance/Tracking/UNPAID preserved after
cleanup, both finite scopes REVOKED/v2, original Ops ACTIVE,0sessions/refresh.
No new actor/upstream replay. This is attributed Nam-target evidence; Hoang's
separate5743 postmerge verification remains above. PR99 oldhead2d CURL429 and
its single20-minute-backoff PG retry remain historical; closure head must pass
its own mandatory CI. OPS-04 DONE/evidence publication is SYNC_PENDING until
normal PR99 integration; no M2 DONE inference.
[Current binding](../../contracts/station-inventory/README.md#actual-develop-postmerge-f301a28).

### M2 original Business consumer and additive Operations coverage —03/12/2026

On actual developf301, original target19443 upgraded only V58 through the canonical
migrator;55 successful resources,54 old checksums, existing ACL/memberships and
8volumes preserved. Genuine Inventory7groups PASS for the original2Business plus
2Personal Parcels in canonical total4: native finite site grants/current login,
minimal list/search/detail/keyset, privacy/denial, desktop/reload/mobile,142-table
GET read-only and revoke/private clearing. Final2scopes REVOKED/v2, original Ops
ACTIVE with0OPS sessions/refresh; only native assignment/receipt tables changed,
140cargo/business fingerprints unchanged. Customer6groups verify both original
AT_STATION timelines/owner denial, amount/UNPAID/reload and genuine PDF reprint.
[Producer handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/99#issuecomment-7371668151).

The [additive Operations coverage port](../../contracts/station-inventory/sorting-manifest-dependency.md#operations-coverage-preparation)
uses only existing public coverage SQL/ACL inside the issued live Inventory View's
physical READ_COMMITTED transaction, with before/after current-resource checks.
Its owner-local fail-closed bean exposes the public API without cross-module
internal imports; it activates no Sorting/Manifest caller or HTTP endpoint.
It creates no transaction, route decision, DDL/ACL or business
event and leaves existing public/Admin REPEATABLE_READ readers unchanged. Eight
adapter tests plus ten existing Orders projection/routing tests and24architecture
cases PASS; eight new cases are mandatory in H2/PG catalogs with fail-closed
missing/rename/failure/error/skip guards. These are scoped source tests, not a
genuine Sorting/Manifest consumer or full M2/Task DONE. Required exact-head CI,
normal integration and Hoang's consumer wiring/acceptance remain outstanding.


PR99 integration update03/12: e1d all5 CI PASS, independently verified
PG15702476300/SHA99fe0e51ccde88713c3f10b87dd070ce7c269680e286cb3dbd1983076befc66c,
1553discovered/1548PASS+5allowed skips/exact catalog. Closure now incorporates
actual develop46a923b/PR100, preserving both members' traceability and CUS-05.c
TODO evidence. Delta against46a is four docs; existing Inventory/dependencies/
UI/schema/ACLs are unchanged and genuine f301 proof remains compatible. Current
head CI and normal merge remain required. [Binding](../../contracts/station-inventory/README.md#actual-develop-postmerge-f301a28).

OPS-05 resume03/12 after OPS-04 closure PR99/develop9f17185: earlier new-object
ACL blocker is superseded by accepted Owner7371471168, and Operations Coverage
is integrated through PR100. Existing route preparation is retained; current
Sorting/Manifest implementation and runtime remain outstanding. No historical
PASS is relabeled as genuine Sorting acceptance.

03/12 OPS-05 Nam producer-wiring follow-up to
[Hoang request7374887844](https://github.com/phamquoainam/logistics-capstone-project/pull/102#issuecomment-7374887844):
Orders and Pricing now compose their existing booked-routing/historical-service
adapters in owner-local beans. Workflow injects public APIs; matching LOCAL/TEST,
SANDBOX, Operations/Inventory and the default-off Sorting opt-in are required,
with production/prod denied. No SQL/ACL/schema, authority, transaction or
Quote/price/lifecycle behavior changes.33 focused Java21 tests (including24
architecture) and5affected guard methods PASS; both new wiring cases are additive
in mandatory H2/PG catalogs. [Contract and scoped evidence](../../contracts/station-inventory/README.md#additive-booked-routing-facts-for-ops-0506).
This is source support for PR102, not a claim of genuine Sorting/Manifest runtime,
CUS-05.c DONE or M2 acceptance; final combined CI/integration/consumer evidence is
still required. Existing M0/M1 acceptance and all original cohorts remain intact.

03/12 OPS-05 checkpoint26b344b / PR102: owner Sorting persistence/adapter,
public-port Workflow, native Operations closed HTTP allowlist and scoped Sorting
web route are implemented. Java21 focused verification on that exact committed
source PASS10: seven closed HTTP cases; one existing Registry case extended with
real browser Booking/Intake to two held Parcels, native SYSTEM Workforce invitation/
finite grants and issued OPS admission through the actual owning ports; two
populated migration regression cases. The component verifier uses real issued
session claims but is explicitly scoped, not a substitute for Sorting HTTP/UI UAT.
It proves initial/re-sort/history/key replay/recovery/conflict, same-key and
distinct-key/version races, read-only/revoked denial, deferred audit rollback and
a real eight-second write grant expiring after a decision was staged but before
commit. Pointer/history/receipt/audit roll back, original Booking/custody/UNPAID
snapshots remain identical, and no active allocation exists. The seven HTTP
methods are required in both catalogs; expected totals are H2925PASS+17allowed
and PG1572PASS+5allowed, not full-CI execution claims. Catalog guards5PASS.
Separate disposable PG18 fresh/V58-upgrade/old checksum+ACL/role/membership/
private relation denial/exact runtime EXECUTE proof PASS1 is retained.

Original runtime remains V58/55 migrations; neither its cohort nor Nam's19443
cohort was replayed or changed. [Coverage commit-validity producer gap7376046611](https://github.com/phamquoainam/logistics-capstone-project/pull/102#issuecomment-7376046611)
remains open. The published [V60 Manifest contract](../../contracts/station-inventory/sorting-manifest-dependency.md#ops-06-concrete-persistence-contract--v60)
prepares the second explicitly requested task; source is stacked on feature/ops-06.
Genuine original Personal/Business Sorting/Draft/Seal UI/API/PG, allocation/sealed
re-sort denial, full required CI, legal merge and postmerge remain outstanding.
No OPS-05/OPS-06/M2 DONE. README synchronization remains pending normal integration.

03/12 Operations Coverage completion-gap support:
[request7376046611](https://github.com/phamquoainam/logistics-capstone-project/pull/102#issuecomment-7376046611)
and [coordinated consumer7376739462](https://github.com/phamquoainam/logistics-capstone-project/pull/102#issuecomment-7376739462).
Merchant adds public `resolve`/typed validity while keeping the eight-field legacy
Availability and existing public/Admin reader policies. The owner adapter derives
the exact published route/window using existing runtime-granted SQL projections
and original physical database time/precision; no DDL/ACL/history/authority,
transaction or business-state change. Four additive finite component cases join
the unchanged eight Coverage cases. Native deferred Sorting/Manifest expiry
checks and genuine late-expiry rollback belong to the coordinated consumer and
must pass before activation/acceptance. [Contract](../../contracts/station-inventory/sorting-manifest-dependency.md#source-bound-coverage-validity-through-native-completion).
This producer change does not establish CUS-05.c/M2 DONE or resolve the separate
historical develop9f Network test failure (single reproduction NOT_REPRODUCED).

03/12 Coverage completion cutover in PR102: original Nam2c5 is normal-integrated
with21 wiring and dd24 preserved. Public resolve maps its actual four-field
Validity to private Dispatch CoverageWindow; V59 facts require the closed finite
PUBLISHED2 window and recheck clock_timestamp at native deferred completion.
Focused Java21/PG18 PASS45, source unchanged: Coverage12/HTTP7/Architecture24/PG2.
The real browser-produced two-held cohort receives two actual adjacent published
windows through protected existing Network commands; a decision is staged under
the first, its real expiry occurs before commit, all four write effects roll back,
and the original command/key commits once under the second window then replays.
No fake clock/metadata/private Merchant seed or original-cohort replay. Existing
permission-expiry, audit rollback, races/history and old cargo preservation remain.
Follow-up owner-only invalid/infinite/unknown-field window validation plus fresh/
V58-upgrade/old-ACL schema PASS1. Current expected H2929+17/PG1576+5 are source
expectations, not full CI receipts. V59/V60 retained originals remain unapplied;
original Personal/Business UI/HTTPS/PG, exact required CI, normal merge/postmerge
and final README synchronization remain pending. No task/M2 DONE.

03/12 OPS-06 source preparation on feature/ops-06 stacked26b344b: added public
StationManifest, owner-only V60 current/revision/item/Seal persistence, native
scoped JDBC/Workflow/closed HTTP and the `/ops/manifests` web surface. No new
runtime table privilege, membership, role or private cross-domain SQL. Two exact
runtime EXECUTEs only; V59 Sorting completion/old ACLs remain preserved.
Disposable fresh/V59 upgrade/role/membership/old-ACL schema proof PASS with V59
regression; later compile/schema/Sorting HTTP PASS8. Actual component continuation
on the same genuine browser-produced two-held-Parcel cohort PASS1 covers native
finite IAM/issued OPS Draft/create/add/remove/version/key conflicts, re-sort after
Draft removal, competing Draft allocation, failed deferred Seal audit rollback,
concurrent original-key Seal/one event, immutable sealed exact set and sealed
re-sort denial. Original seven cargo/Tracking snapshots are identical. Native
claim verification is scoped and is not Sorting/Manifest HTTPS/browser UAT.
Retained failed SQL diagnostics identified local-variable qualification and
ambiguous facts; corrected in the unapplied V60 draft without any privilege change.
Java21 HTTP/gating/Sorting regression PASS16; frontend typecheck/lint/customer build
and seven strict parser cases PASS. Added negative/eligibility/keyset assertions
still need their next run. Current expected catalogs H2934+17/PG1582+5 are source
expectations, not full CI receipts. Producer Coverage validity-through-commit,
original Personal/Business UI/API/PG, required CI, normal integration/postmerge
and final README synchronization remain outstanding; no OPS-05/06/M2 DONE.

03/12 PR103 current-window completion: after normal-integrating6ab/Nam2c, Manifest
Facts require parent current Coverage including empty Draft; fresh selected facts
share it while matching immutable decision fields apart from historical birth
window metadata (OwnerACK7377598148). Combined31Java/PG PASS, followed by two
genuine native component runs PASS: four adjacent real protected publications
exercise independent empty Draft/Seal expiry at commit, complete seven-table
rollback, original-key retry/replay under the next publication; the final run also
expires a real finite Manifest-write grant after staging and verifies identical
rollback/no receipt. Existing route/scope/version/allocation/Seal immutability and
seven old cargo/Tracking snapshots remain preserved. No fake clock/private seed
or original-cohort replay. Expected H2938+17/PG1586+5 are source expectations only.
Original Personal/Business native HTTP/UI/PG, required full CI/legal merge/postmerge
and final README synchronization still remain; no task/M2 DONE.

OPS-07.a / FR transfer planning / accepted M3-OPS07A-LOCAL-20261203 →
`LinehaulPlanning`, `JdbcLinehaulPlanning`, `LinehaulPlanningWorkflow`,
`LinehaulPlanningHttp`, forward V61 and `/ops/transfers`. Source uses genuine M2
Seal/current custody, versioned assignment, minimal native assigned-Driver reads,
existing command receipt/audit, default-off LOCAL/TEST activation. V60→V61
schema/ACL/role preservation PASS; genuine Booking/Intake/Sort/Seal continuation
PASS for create/replay/concurrent same key, duplicate allocation denial, reassignment,
old-Driver denial, audit rollback and real finite Driver expiry at commit with
unchanged cargo/price/Tracking/UNPAID snapshots. HTTP/config10 + architecture24
and frontend Trip/parser5 PASS are scoped checks; required CI/runtime/Mobile,
Orders native Courier label-boundary coordination, merge and postmerge remain.
PR106 contains the source-bound evidence and remaining acceptance; no M3 DONE.

03/12 Nam CUS-05.d/f preparation on actual develop3968431: TEST-V3-BC-143,
TEST-V3-BC-027 and REQ-005-03/05 preparation use strict proposed NER-V1 decoder
and preserved live PilotHandling boundaries, 20 explicit fixture cases PASS.
Foreign Shipment/Parcel, private fields, unsupported type/source, duplicate,
missing predecessor, skewed timestamp, invalid calendar date and S1 identity
reuse reject; no lifecycle/financial state is inferred. Typecheck/lint and both
Vite bundles PASS; candidate decoder has no active importer and zero built-bundle
matches. This is contract preparation, not M3/M4 runtime acceptance. Owner decision
OWNER-CUS05F-LOCAL-20261203 is recorded in canonical009/028 and D-V3-06/DEC-20;
genuine Transfer/Receiving/Delivery producers, independent safe public reference,
notification persistence/ACL, CI/legal merge and integrated runtime remain pending.
CUS-05.a–c/M2 accepted history is preserved; no new permission or DB mutation.

04/12 CUS-05.f continuation on developc360da8 after normal PR105 integration:
REQ-005-05/public privacy, TEST-V3-BC-027/143 and in-app source/scope/replay invariants
bind `PublicShipmentTracking`, owning JDBC projection, Workflow exact body lookup/
private reference, `PublicTracking`/`PublicTrackingShare`, V62 and the explicit
public-tracking OpenAPI.16 Java source/HTTP/old Station cases,49 frontend parser/
boundary cases,6 public UI and3 Personal sharing UI,24 architecture checks PASS;
Business sharing/retained Intake UI3/3 PASS after correcting missing fixture
sources/no-store headers (original new-test failures retained, no timeout/assertion
weakened). UI uses intercepted fixtures, not genuine E2E. Canonical Station grammar replaces
only three synthetic code literals; server authorization is preserved.

Owner `OWNER-CUS05F-NOTICE-LOCAL-20261204` explicitly authorizes only V63's
`notification.shipment_notice`, SELECT/INSERT plus six column updates. Owning
ShipmentNotices/JDBC component remains unwired: source/current recipient proof
must come from owning ports, not fixtures or body metadata. Owned PG18 public
reference + notice schema wrappers2/2 PASS, then extended notice core wrapper1/1
PASS: old ACL/function/role/member/fact preservation, exact new ACL, FK/NULL/state/
immutable/dedup/race/replay/retry/read/rollback checks. Selected lifecycle resources
absent and generated credential log audits PASS; not the full three-suite gate.
Real HTTPS Nginx quota/body/JSON/header/route-isolation test PASS after fixing
location error_page inheritance; temporary container removed, no original target
migration or business mutation. No notification worker/live inbox/Producer/E2E,
M3/M4 or full parent DoD inferred; same-target genuine source, exact-HEAD required
CI, legal merge/postmerge and complete inbox UX remain mandatory.

04/12 same-PR108 continuation implements the inbox consumer (no source/worker
activation): ShipmentNoticesHttp + exact shipment-notices OpenAPI reuse current
CustomerAdmission, Merchant initial-Owner binding and owning Shipment reads;
source availability/current-event defaults deny. Scope DTOs prevent foreign actor/
Organization responses entering UI. Personal/Business Center/header/count/read/
paging/reload/unknown-outcome behavior uses current client/CSRF, no blind POST retry
or localStorage. Source unavailable is explicit readiness, never empty/count0.
Added6 HTTP cases PASS; architecture24, frontend57, selected UI15 and PG notice
wrapper1 PASS including actual initial Owner/Manager/closed-scope query. Fixtures
do not prove genuine source/current background recipient or runtime acceptance.
No new ACL/migration/issuer; V61 ordering, real source/recovery, genuine same-target
API/UI/PG and exact-head required CI/legal merge/postmerge still required.


04/12 Nam CUS-05.d owning support for Hoàng PR101/7387165410: additive
`StationParcelReads.labels` separates immutable booked identity from historical
S1 handling. TEST-V3-BC-143/REQ-005-03/05 retain original get/resolve regressions;
two additional mandatory cases enforce exact three-field disclosure, source
independence, actual physical transaction/current held binding rechecks, bounded
inputs, complete confirmed source and all-or-nothing denial. This is isolated
source/component preparation only. No future Driver/current-holder authority,
post-transfer lifecycle, runtime wiring or M3/M4 acceptance is implied; genuine
native physical producer/issued-view integration remains required. Existing
barcode, scopes, permissions, SQL ACL and persisted business data are unchanged.


04/12 PR108 PG18 TEST_FIXTURE_DEFECT correction: actual approved V62/V63 bring
reviewed migration count57 to59 and add exactly notification.shipment_notice.
Isolated RED confirms shared fixture57/59, V53-to-latest upgrade6/8 and one-table
inventory delta. All original object-owner/ACL/history/checksum assertions and17
upgrade paths remain; populated historical Booking comparisons preserve every
pre-existing value, validating the new public reference separately. No production
behavior, migration, permission or historical evidence is changed by this test
correction. PR109 labels source normally integrated at developeb035f4, exact5e
CI5/5 (PG1588PASS+5allowed skips); no physical-holder authority/E2E implied.

Focused correction verification:21/21 PG18 cases PASS (17 previously failing
upgrades + shared fixture + schema/public-reference/notice3), and3 inventory/
negative checks PASS. All-three-suite selected lifecycle/resource-absence and
generated credential-log audits PASS; full required CI on the new revision is
still mandatory. No original stack migration or business mutation performed.

04/12 OPS-07.a checkpoint4e666bd required CI5/5 SUCCESS. Independently verified
PostgreSQL artifact15761709560 SHA256
`4a3a018cf2ae268a8322786640cc473544943e824555646d1900aad4485720a1`:
1606discovered/1601executed/1601PASS/5allowed skips/0problems.
Normal merge02957a8 integrates actual developc360da8 (Nam PR105) without changing
Orders query/DTO/ACL or activating the proposed NER consumer. Combined frontend
typecheck/lint,25 Trip/live-tracking/proposed-contract parser cases and36 structural
wire checks PASS; combined-head required CI remains separate. V61 is applied/frozen
on original5743; source4e666bd healthy images and seven unauthenticated HTTP401
probes preserve205 old-table fingerprints/eight volumes. Positive authorized
browser/native API acceptance remains blocked by the exact pending two-Courier/
finite actor-grant disposition after automatic approval review rejected setup
before execution; no actor setup ran. Native Courier label component verification
is now complete under the owning compatibility contract, not Mobile/runtime ACK.
Keep [PR106](https://github.com/phamquoainam/logistics-capstone-project/pull/106)
draft; no producer-ready, full OPS-07/M3/M4 or Production claim.



04/12 Nam CUS-05.d owning support for Hoàng PR101/7387165410: additive
`StationParcelReads.labels` separates immutable booked identity from historical
S1 handling. TEST-V3-BC-143/REQ-005-03/05 retain original get/resolve regressions;
two additional mandatory cases enforce exact three-field disclosure, source
independence, actual physical transaction/current held binding rechecks, bounded
inputs, complete confirmed source and all-or-nothing denial. This is isolated
source/component preparation only. No future Driver/current-holder authority,
post-transfer lifecycle, runtime wiring or M3/M4 acceptance is implied; genuine
native physical producer/issued-view integration remains required. Existing
barcode, scopes, permissions, SQL ACL and persisted business data are unchanged.

04/12 Hoang OPS-07.a genuine acceptance on exact source36f9b98: Owner explicitly
approved two synthetic application Couriers and the exact13 finite45-minute scopes
on original5743. Real SYSTEM IAM/SMTP/native activation and12 distinct genuine
browser/native API groups PASS: sealed two-Parcel source, create, response loss
after real commit/original-key browser recovery, replay/binding/duplicate denial,
current assignment reads/foreign and old-Driver denial, actual reassign/reload,
scope/namespace/stale-version negatives, filters, mobile390 and revoked UI clearing.
SELECT-only read-back verifies one Trip/two revisions/two assignments/one allocation,
two complete receipt/audit pairs and exact original two Parcels. All13 scopes
REVOKED, both Couriers DISABLED, original Ops ACTIVE,0 raw/current sessions and0
current refresh.152 old business tables unchanged and2 shared receipt/audit tables
append-only; old function authority/roles/membership/history preserved,58scripts/
last61. Exact36f9b98 CI5/5 SUCCESS; verified PG artifact15768531405 SHA256
`1becaad09b09e8e1a3a5802c3f65e0250ecfb9785383d00afd18d375185be7da`:
1601PASS/5allowed skips/0problems. Source-bound evidence/sanitized checkpoint at
[PR106 runtime record](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7388020025).
Owner actor approval blocker is resolved. Additive Nam PR109/developeb035f4 labels
integration retains original get/resolve/Driver authorization and adds both owner
cases; combined source expectations are H2954+17/PG1603+5, not CI results.
Current compatible-head required CI, legal merge/postmerge and consumer Mobile/
same-target M3/M4 acceptance remain; .b/08/09 physical authority is separate.

04/12 OPS-07.a normal merge PR106→developd80c435, tested4f6e6d6 CI5/5;
qualified PG artifact15798720825 SHA2566c6a51ea2b98d7d37de0e95697c99855e7de33b418b02d4b6e005d5bfbec7a71,
1603PASS/5allowed skips/0problems. Genuine12 premerge groups plus8 actual-develop
postmerge browser/native API groups PASS on original5743;0postmerge business
writes, same exact two-Parcel Trip/version2/receipt/audit. Both13-scope finite
windows cleaned, same2Couriers disabled,0effective scopes/raw/current sessions/
refresh.152old business tables unchanged+2append-only,58history/eight volumes kept.
Postmerge preserves verified payload/frozenV61 bytes at identical main Git tree
and1624class bytes despite one checkout-only CRLF difference; no migration edit/
repair/rerun. .a scoped DoD met; README closure sync pending; parent .b/08/09,
DEV-01.b/Mobile and shared M3/M4 integration remain. Existing PR106 evidence is
the single detailed record; no Group/Milestone/Production completion inferred.



OPS-07.b / Hoang — M3-OPS07B-LOCAL-20261204 explicitly ACCEPTED by Owner for named
LOCAL/TEST5743; exact delta and activation/cleanup boundaries remain in the existing
linehaul contract/PR106 comment7399441908. Separate handover-v1/native port and
default-off retained-metadata JDBC/configuration preparation add no runtime
mutation or notification authority. Eight new adapter/config cases plus existing
two planning gates/24architecture cases PASS; three focused report guards PASS;
planning36/handover37 structural checks PASS. Source/SQL physical commands and
genuine UI/Mobile/PG/CI/merge/postmerge are not yet accepted. Current-holder versus
historical-receipt proof remains distinct; no frozen migration/current custody or
M0–M2 evidence was changed. Canonical increment progress is only in Task Directory.


04/12 OPS-07 continuation: PR110 normal merge8938662 synchronizes common .a DONE,
all5 required checks/qualified PG1603+5. Identical production trees/config and
healthy original d80 images permit docs-only evidence reuse;0new actors/grants/
business mutations. OPS-07.b Draft PR111 normally integrates compatible Nambe5
as0bec7de;22 scoped combined cases PASS. Closed native JDBC handover adapter
retains physical READ_COMMITTED/current IDs/original-key/lifetime/held-versus-
recorded proof boundaries;40 focused adapter/config/planning/architecture and3
report guards PASS. Inventory adds only6mandatory adapter methods, combined
H2984+17/PG1635+5. SQL functions/current-holder migration/UI/Mobile/real physical
acceptance and required new-head CI/merge/postmerge remain incomplete; no .b
producer-ready or whole M3/M4/Production claim. Frozen migration bytes untouched.


04/12 Nam CUS-05.d recorded-receipt owning contribution, Hoàng PR106/7388455742:
`StationParcelReads.recordedLabels(RecordedAccess,List<Binding>)` separates genuine
OWN original-key receipt bindings from current-holder Access. Existing get,
labels, resolve and all original thirteen parcel/routing cases remain unchanged.
Three mandatory additional cases RED→GREEN prove exact immutable three-field
receipt identity even when historical S1 source is absent; actual physical
READ_COMMITTED/current/recorded proof before/after, revoked/changed proof and
whole-read malformed/foreign/partial/unconfirmed denial.16parcel/routing and
24architecture cases PASS;3exact/negative report guards PASS. Source inventories
are H2 957+17/PG1606+5 on developd80, not full CI results. No new runtime caller,
endpoint, bean, DB privilege/migration/issuer or business mutation. Genuine issued
Dispatch original actor/key/receipt/Seal/action/site proof is still mandatory
before .b consumer wiring; fixture callbacks do not qualify. Full M3/M4 and
CUS-05.d DoD remain incomplete. Publication SYNC_PENDING on the owning branch.


04/12 CUS-05.d second distinct Hoàng history requirement: separately typed
OriginTransferAccess/originTransferLabels for current native OPS/SITE_READ/
TRANSFER_READ at exact origin plus genuine committed movement/Trip/Seal/exact-set
proof. Three immutable label fields only; no current holding, Inventory, other
actor original-key receipt, destination/Driver authority, PII/PDF/new privilege.
Existing held and OWN RecordedAccess retain their distinct purposes. Producer
must supply the corresponding live issued origin-detail proof; currently OWN-
operation View.requireRecorded cannot silently be reused for this purpose.
Two new component cases plus all prior cases:18parcel/routing+24architecture PASS;
3exact/negative report guards PASS, inventories H2 959+17/PG1608+5 on developd80.
No active caller/bean/HTTP/DB migration or physical side effect. Full CUS-05.d/M3
still needs actual producer/native integration, CI/normal merge/postmerge.


04/12 Nam CUS-05.f owning recipient bindings: Orders.ShipmentNoticeBindings
returns only confirmed Personal-owner or Business Org/facility metadata for the
exact genuine source Shipment/Parcel subset, actual same READ_COMMITTED/current
source proof before/after. Canonical V26 Business owner_id is NULL, never Org ID
or creator-as-initial-Owner. Merchant.ShipmentNoticeRecipients discovers genuine
initial Owner and reuses BusinessWorkspaces current membership/read/facility
policy; Identity eligibility/lock callback remains genuinely owning, not a
fabricated human session or broad AccountAccess lookup. No bean/worker/context
issuer/new privilege/schema mutation. New2unit+24architecture/3report guards PASS;
selected PG18 notice wrapper fresh+upgrade/exact ACL/state/retry/race/rollback
plus genuine owning SQL and current initial-Owner-vs-Manager/facility/ineligible
checks PASS. First RED revealed only the new reader/fixture canonical owner
assumption; corrected, preserved exact source hash and resource/credential audits.
Scoped fixture source/admission is not genuine worker/runtime acceptance. Stable
retained-source event/Shipment indexed readers, genuine Identity worker admission,
reconciliation/publish/retry and full positive/private/public/fresh E2E remain.


OPS-07.b / V64 implementation delta —04/12/2026, Draft PR111:
accepted M3-OPS07B-LOCAL-20261204 and SOURCE-QUERY amendment keep exactly five
Runtime EXECUTEs/default-off LOCAL/TEST5743 scope. Add the current-holder projection,
five private relations, native two-sided handover/receipt/audit, retained committed
per-Shipment occurrence and indexed feed/Shipment/event selector. Workflow/HTTP use
native OPS/COURIER contexts and owning current-held vs own recorded-label proofs.
58 focused API/native ingress/metadata/config/architecture cases and3report guards
PASS; V63 upgrade/fresh privilege/history and genuine upstream native-component
handover/source selector cases PASS. Frontend typecheck/lint+5Workforce units PASS.
Required inventories now H2=993PASS/17allowed skips, PG=1646PASS/5allowed skips;
these are reviewed discovery expectations, not a full new-head CI result.
Original5743 remains unchanged d80/.a, no V62/63/64/B activation. Full Ops UI/Mobile,
source independent physical commit ordering, dependent completed-origin labels,
required CI/normal merge/postmerge and integrated M3/M4/fresh M4-06 remain mandatory.


Final backend checkpoint:60/60 source-unchanged focused cases PASS in private
`transfer-focused-54e9af36228b4957bd56fdac6c25c1f0`, including exact catalog index
keys/five-argument function, fresh/forward preservation and actual native owning
workflow continuation. Same-key finalization races return one physical effect;
late audit failure rolls back holder/movement/occurrence/Trip revision/receipt.
The compatible `.a` issued `RecordedView` now binds its own original receipt on the
live physical transaction and reads only Nam's recordedLabels; genuine post-handover
`.a` recovery equals its pre-handover result. This repairs an affected historical
receipt gap without pretending original custody is current. It adds no DB authority.
Independent two-movement commit ordering and real Mobile/runtime remain unproven.


Ops handover UI source checkpoint —04/12/2026: `/ops/handovers` reuses the existing
Operations shell/site selector. It displays assigned/completed Trip metadata,
current own seal/Parcel scans, separate Driver confirmation, final OPS action and
own immutable receipt. Closed native client validates physical vs assignment
versions without weakening planning-v1. Unknown outcomes retain the exact original
key/body/If-Match; no automatic mutation retry. Original receipts are displayed as
history and current workspace/list are refreshed separately. A failed current read
cannot turn known commit into unknown outcome or claim historical Station custody.
401/403 clear cargo/receipt; unavailable source is not successful empty data.
Typecheck/lint and both bundles PASS;15 focused frontend units PASS (5handover,
5planning,5Workforce);8 intercepted browser UI cases PASS (4handover+4planning),
covering independent Driver fact, lost-response recovery/current-read unavailable,
revocation cleanup and390px layout. These are explicit presentation fixtures,
not Mobile or original5743 runtime evidence. Earlier failed locator results are
preserved privately; the select locator now uses its actual accessible combobox
role/name, with no timeout/retry/assertion weakening. Backend60-case evidence at
71fa3e7 remains compatible; required new-head CI and genuine scoped DoD remain open.


04/12 Nam CUS-05.d indexed retained-source consumer: actual3f+published95f77eb
candidate only; CustomerLinehaulTracking reuses current PilotHandling Personal/
Business owning read and LinehaulOccurrences.forShipment in the same real
READ_COMMITTED transaction. Exact retained milestone identity/site/Parcel subset
only, source causal order despite clock skew, no Trip/Driver/movement/PII/price,
no synthetic whole-Shipment transit/receiving/Delivered.4new cases RED→GREEN and
50related owning/source/architecture cases PASS. No global scan, copied source,
private SQL, endpoint/worker/DB authority or activation. Catalog adds exactly4
mandatory cases; integrated source expectations H2 1001+17/PG1654+5, not CI.
Full producer/native/current-recipient/HTTP/UI/fresh M3/M4 acceptance remains.


04/12 OPS08 owning expected labels contribution, approved exact proposal:
separate ExpectedTransferAccess/expectedTransferLabels, no current-Site-held or
OWNreceipt claim, exact three immutable fields and physical/current expected-set
proof before/after.2additional cases RED→GREEN; all15old/new label cases retained.
Event-ID cursor preparation checks current owned resource before one indexed
source lookup and hides global source position;5tracking component cases PASS.
Combined57Java PASS, catalogs H2 1004+17/PG1657+5, no fullCI or genuine physical
proof inferred. Existing roles/ACL/migrations/active callers are untouched by the
owning contribution. OPS08 activation still requires effective producer/CI/merge/
readiness/current scopes; exact43cap is shared, no newactors/automaticrenewal.

04/12 Nam PR113 private Tracking HTTP/UI follow-up: current Customer admission
and owning Personal/Business Shipment read precede retained source availability
and event-cursor lookup, and are rechecked before response. Two GETs in the existing
tracking OpenAPI expose only approved private handover milestones/Parcel subset,
never global positions or Trip/movement/Driver/receipt/PII/financial/POD details.
Existing source flags/LOCAL policy stay default-off; no DB/ACL/IAM/provisioning or
business mutation. Existing Personal/Business tabs, menus, labels and history stay.
New4HTTP boundary cases +5existing composition +6notice +24architecture =39PASS;
5frontend decoder/client cases and7desktop/mobile presentation cases PASS.
Typecheck/lint/customer build and19existing Personal management/navigation/label/privacy
browser regressions PASS. Initial Mockito restub and invalid UI ETag/
Station-binding fixtures were corrected under unchanged product validators;
earlier RED logs retained locally. Required catalogs add4 only: H21008+17,
PG1661+5, no old assertion/timeout/skip removed. Full required CI/merge/runtime
producer qualification and genuine native/Receiving/Delivery/POD/fresh E2E remain;
no CUS05.d/f, M3 or M4 full DoD inferred. Same-branch README synchronization pending.
OPS-07.b source ordering follow-up —04/12/2026: the additional named PostgreSQL
case `linehaulIndependentPhysicalCommitsRetainOrderedShipmentFeedAcrossReaderRestart`
PASS/1 executed/0 skips/source unchanged, private evidence
`transfer-focused-f3099c8598da4d7383b7ca4970d8b472`. Two genuine upstream browser
Booking→Intake→Sort→Seal→assignment cohorts produce separate physical handover
commits. Actual writer PIDs/blocking, reads before A commit/while B uncommitted,
after-A cursor, exact distinct persisted IDs/sets, original-key replay and a new
external Runtime reader prove no cursor skip; price/UNPAID/Orders Tracking/Seal
snapshots stay unchanged during handover. Expired ACTIVE fixture scopes use genuine
SYSTEM revoke/regrant. Earlier failures retained; no bypass or weakened assertions.
This closes the component ordering gap, not actual Mobile/backend consumer restart
or original5743 runtime acceptance. Mandatory report inventory explicitly includes
the third B PG case: IdentityGrant537/H2=993+17allowed skips/PG=1647+5allowed skips
are expectations only. Previous full corrected guard at1edcbe:238tests PASS with
13platform skips; new-head required CI remains separate. Actual5743 still d80/.a;
OPS-08 new authority proposal remains pending, no new grant/activation performed.
04/12 CUS-05.d second distinct Hoàng history requirement: separately typed
OriginTransferAccess/originTransferLabels for current native OPS/SITE_READ/
TRANSFER_READ at exact origin plus genuine committed movement/Trip/Seal/exact-set
proof. Three immutable label fields only; no current holding, Inventory, other
actor original-key receipt, destination/Driver authority, PII/PDF/new privilege.
Existing held and OWN RecordedAccess retain their distinct purposes. Producer
must supply the corresponding live issued origin-detail proof; currently OWN-
operation View.requireRecorded cannot silently be reused for this purpose.
Two new component cases plus all prior cases:18parcel/routing+24architecture PASS;
3exact/negative report guards PASS, inventories H2 959+17/PG1608+5 on developd80.
No active caller/bean/HTTP/DB migration or physical side effect. Full CUS-05.d/M3
still needs actual producer/native integration, CI/normal merge/postmerge.


04/12 Nam CUS-05.f owning recipient bindings: Orders.ShipmentNoticeBindings
returns only confirmed Personal-owner or Business Org/facility metadata for the
exact genuine source Shipment/Parcel subset, actual same READ_COMMITTED/current
source proof before/after. Canonical V26 Business owner_id is NULL, never Org ID
or creator-as-initial-Owner. Merchant.ShipmentNoticeRecipients discovers genuine
initial Owner and reuses BusinessWorkspaces current membership/read/facility
policy; Identity eligibility/lock callback remains genuinely owning, not a
fabricated human session or broad AccountAccess lookup. No bean/worker/context
issuer/new privilege/schema mutation. New2unit+24architecture/3report guards PASS;
selected PG18 notice wrapper fresh+upgrade/exact ACL/state/retry/race/rollback
plus genuine owning SQL and current initial-Owner-vs-Manager/facility/ineligible
checks PASS. First RED revealed only the new reader/fixture canonical owner
assumption; corrected, preserved exact source hash and resource/credential audits.
Scoped fixture source/admission is not genuine worker/runtime acceptance. Stable
retained-source event/Shipment indexed readers, genuine Identity worker admission,
reconciliation/publish/retry and full positive/private/public/fresh E2E remain.

Normal source integration of develop3f70669/PR108 retains both owning label proof
families and all new Shipment/initial-Owner binding cases, plus the accepted V64
handover and independent source-ordering case. The combined required inventory is
H2=997+17allowed skips, PG=1651+5allowed skips, IdentityGrant537 and61migrations.
These are reviewed discovery expectations, not a full new-head CI result. Frozen
V61/V62/V63 per-file byte attributes and V64 protection are both retained. No
original5743 migration, actor, grant, flag or physical command is changed here.


### OPS-07.b completed-origin detail — verified compatible fix

Normal develop3f70669/PR108 now supplies Nam's separate `originTransferLabels`.
Dispatch issues `View.requireCommittedOrigin` only inside a live exact-origin OPS
DETAIL callback for a genuine committed movement/Trip/Seal/exact Parcel binding.
It cannot be obtained from an ASSIGNED Trip, Courier context, COMMAND/own receipt,
wrong Shipment binding or escaped callback. The existing four read prerequisites
remain SITE_READ + STATION_INVENTORY_READ + STATION_MANIFEST_READ + TRANSFER_READ
at that exact origin; no write permission or another actor's original-key receipt
is disclosed. Current-held and OWN recorded-receipt proofs remain distinct.

Fresh native PostgreSQL continuation PASS (1 executed/0 skips/source unchanged),
private evidence `transfer-focused-eccdbb64526c4263879cb895d7453887`: own and
separate activated read-only OPS get exactly the three immutable label fields
after real two-sided component handover; missing read scopes/foreign binding/
Courier proof/escaped lifetime/another actor's receipt are denied. Revocation
invalidates the old native session; a fresh native session still denies the
revoked exact-site read. Booking/price/UNPAID/Tracking/Seal history remains equal.
Previous43 unit/Orders/architecture cases PASS; the original44-case attempt's
failed fixture and subsequent failed attempts are retained, not called PASS.
Native verifier/checklist/activation delivery inputs are component fixtures;
original5743/Mobile runtime acceptance remains incomplete.

The finite fixture helper now floors both intent/JDBC end times to PostgreSQL
microseconds, retaining the original deadline or shortening by less than1us.
Read-only fixed-time diagnostic confirms JDBC .123456500 -> .123457 while text
parse -> .123456 on this PG/JDBC combination. This removes a concrete fixture
precision mismatch without changing production policy, SQL guards or ACLs.
All previous source ordering, receipt/race/rollback and UI evidence is retained
within its scope. Combined inventory997+17H2/1651+5PG is not full CI PASS. No
new authority, target activation, original actor/grant or physical fact is added.

04/12 PR113 normal source integration of published producer8f90797 retains all
consumer/UI bytes and old cases, adds the producer independent-commit ordering PG
case and completed-origin physical proof.60focused integrated Java cases PASS;
8source/inventory and10affected inventory/negative guards PASS. Current required
catalog: H21008+17allowed skips, PG1662+5allowed skips/IdentityGrant537, not CI
results. No new target activation, actors/grants, migration or custody mutation.
Producer111 remains Draft; consumer113 remains Draft pending qualified upstream,
required exact integrated-head CI and genuine same-target native/runtime evidence.
04/12 Hoang M3 Identity recipient producer support: compatible
CustomerRecipientEligibility public port + Jdbc adapter/bean reuse canonical
Customer predicate, existing population/sorted-account locks and caller's actual
READ_COMMITTED holder/Connection. No human context/purpose/recipient authority,
private cross-domain SQL, new DB privilege/migration or worker activation.5unit,
24architecture and final5native/enrollment/locking PostgreSQL cases PASS; actual
writer PID blocks behind reader, canonical Customer recovery increments current
securityVersion, Admin out-of-scope disable stays denied, stale eligibility at
precommit rolls back. Proof fixtures are component-only; failed attempts retained.
[Contract](../../contracts/m0-foundation/README.md#worker-customer-recipient-eligibility).
Reviewed discovery982+17H2/1635+5PG/536IdentityGrant, not full CI PASS. Three original
container owners and all old gates preserved. CUS-05.f real owning recipient/source
composition, positive runtime notices and same-target M3/M4 remain incomplete.

04/12 Nam CUS-05.f retained consumer: LinehaulOccurrences→Orders scope→genuine
worker CustomerRecipientEligibility→current initial Owner/read→existing V63 notice
storage. Actual shared READ_COMMITTED physical resource/Connection and live exact
references, current admission, no forged Customer Context/AccountAccess. Metadata
initial-Owner discovery survives inactivity only to block the same queued subject;
current BusinessWorkspaces authorization is preserved. Configured source-bound
inbox/worker remain default-off LOCAL/TEST SANDBOX/outside Production. No DB/IAM
privilege, schema, issuer, custody/tracking/financial mutation or target activation.
11new mandatory units cover ownership/current identity/member denial, source scope/
escaped proof, actual precommit failure/no cursor advance, restart replay, malformed
feed/outer tx, source-probed readiness and policy isolation.48selected Java PASS;
10inventory/negative guards PASS, all old assertions/skips retained. Catalog only
H21024+17/PG1680+5/IG539; not CI. Selected PG storage wrapper adds owning SQL/Identity/
composition dedup/rollback checks under explicit source fixtures; genuine source,
Mobile/positive notice runtime and fresh complete M4-06 remain mandatory.

04/12 selected PG18 notification wrapper1/1PASS/0skip/source unchanged,
pg-f3f39e93-d54c-4f5a-b688-3f91f43c2714: all original fresh/upgrade/ACL/immutability/
state/dedup/race assertions retained, plus actual owning SQL/Identity/current
recipient composition, Personal+Business publication, same-event replay1row,
late source loss rolling back enqueue, subsequent recovery1row and unchanged
Booking/Quote/Tracking/UNPAID facts. All five lifecycle stages/owned resource absence
and generated-secret audit PASS. The retained source is an explicit Java fixture;
this does not prove genuine Dispatch/Mobile events, positive runtime inbox or
M3/M4 E2E. No shared-target cohort, volume, actor or grant was mutated.

04/12 CUS-05.d causal pagination correction: exact producer V64 SQL uses a
limit+1 lookahead and returns nextPosition only when more committed records exist;
the published JDBC port accepts a full terminal page with null continuation.
Consumer had incorrectly equated full count with has-more and rejected that valid
page. New fullTerminalPageWithoutLookaheadIsValidAndCannotInventAnotherPage is RED
on the old consumer (TRACKING_SOURCE_UNAVAILABLE), then checks Personal/Business
terminal and actual-continuation behavior. Fix preserves the owning nullable
cursor, all mandatory assertions/limits/security and the external event-ID cursor.
Current catalog adds only1: H21009+17/PG1663+5. Targeted verification and required
exact corrected-head CI remain separate; no unrelated CI/environment regression
or full CUS05/M3/M4 resolution is inferred.

04/12 PR115 Public retained follow-up: independent APT resolves only inside Orders;
internal exact confirmed Shipment/Parcel binding/acceptance anchor is not a private
credential or HTTP payload. Existing indexed source callback emits only coarse
HANDOVER_RECORDED+timestamp. Existing V1, Public foundation/Coverage/Estimate RR
are unchanged; separately default-off Public retained mode uses enforced readonlyRC,
actual holder/Connection and immutable base/scope before/after, accepted policy only.
No identity/site/Parcel count/details/Trip/movement/POD/money disclosure or mutation.
V2 exact three-entry tuple/closed decoder/UI keeps privacy/error/retry/responsive.
68combined Java PASS,11client+8browser fixtures PASS, typecheck/lint/build/strict
OpenAPI PASS. Public PG final1/1PASS readonly25006/old facts+references unchanged/
fresh-upgrade-ACL and full50terminal cursorNULL, all5lifecycle/ownedcleanup/secret
auditsPASS. Source fixture explicitly not genuine Dispatch/native/runtime. New7
mandatory Public units preserve all original cases; total H21032+17/PG1688+5/IG539.
Producer SQL lookahead permits full terminal null cursor; d14c6 RED→GREEN and worker
b298/Public tests correct that prior consumer assumption, no limit/timeout/assertion
weakening. New required exact-head CI and legal/genuine postmerge acceptance remain.

### OPS-08 — accepted transport/receiving source increment (Hoang)

Effective M3-OPS08-LOCAL-20261204 Owner decision covers named5743+19443, one shared
43finite scopes/45min/3sites; see existing linehaul-transfer contract/PR111comment7402008502.
No repeat approval, new writer/login/membership or activation. Separate versioned
transport/receiving schemas preserve planning/handover v1; native ports and the
four exact-ABI default-off JDBC/configurations pin current admission and physical
connection, exact sealed membership, own receipt versus actual current holdings,
recovery/rollback boundaries. History cannot confer next-leg present possession.
44/44 input/config/architecture cases PASS/source unchanged/0skips:
`transfer-focused-3afab05a9fc244e9876015cd90ea70cc` (component fixtures only).
Strict schema checks36/37/20/33 PASS. Reviewed H21017+17/PG1671+5, IdentityGrant537,
61migrations are expected inventory, not whole CI or runtime acceptance. Task state
IN_PROGRESS; synchronization pending normal branch integration. Remaining V65/
owner SQL/fresh+upgrade/ACL/Hub reuse/source-v2/HTTP/workflow/labels/leg contracts/
Ops UI/real Mobile/same-target UI/API/PG/requiredCI/merge/postmerge remain explicit.
Actual5743 d80/.a/latest61 unchanged; original cohorts, finite-authority cleanup,
volumes, migration bytes and prior M0–M2/.a evidence retained.

### OPS-07.b required-CI continuation — fixture history and finite job ceiling

Exact8f run47280839202 is terminal CANCELLED. Check-run annotation explicitly
reports maximum execution time; PG job144866458211 ran60m19s. Digest-verified
sanitized artifact15818467197 (f2cfeb98fb4f2f05c13206949f6f5e27e4d33270b8c10233bdb1c63c2af7b4db)
is partial:775of1656 cases discovered,774PASS/1FAIL. The reported failure is
IdentityMigrationTests.coldStartValidateAndRerunPreserveHistoryAndIdentityData:
its explicit version list still ended63 despite applied V64. Appending64 retains
the full exact-list, checksum/history/data and migrate-again assertions. Real
isolated PG case1/1PASS/source unchanged/0skips, private evidence
`transfer-focused-2313eec707904537a1d518a73c4f4480`. This is TEST_FIXTURE_DEFECT,
not evidence of a broken migration or full physical producer readiness.

The PG job retains a finite90-minute ceiling, adjusted from the confirmed60min
ceiling without changing any case/assertion/test timeout/skip/runtime/privacy
policy. Nam's qualified baseline PG class takes~38min; the two additional genuine
B multi-portal cases each measured~4min locally. Whole-head execution and all
remaining suites still have to complete. No green result is inferred from partial
timing, no observation-timeout retry, and no original5743/19443 mutation occurs.

Complete local guard suite:238total,225PASS/13existing platform skips,0failures
(685.855s on Windows). No additional skip or weakened prerequisite/inventory.

04/12 PG18 V64 fixture continuation (test-only, no runtime delta): exact upstream
PR111/812 run47292276738 finished1656discovered=1646PASS/5FAIL/5allowed skips;
SHA256-qualified sanitized artifact15825231362 identifies five failed methods.
The five existing cases reproduced RED on owned PG18, then all5PASS/0skip after
pure correction55560976d3f16a721c25c3eaef88fe6904ab7808: append64 to two exact
history lists, owner-table190->195 for the five frozen V64 relations, Workforce
upgrade10->11 and Courier/Pricing upgrade11->12. Cold-start total61 and the other
upgrade12 were already correct and are retained. No history/checksum/data/ACL/
replay assertion, test name, required inventory, skip, test timeout, workflow,
production Java/UI/SQL or privilege changed. Two Testcontainers owners' exact
five-stage lifecycle/owned-resource/secret audits and the two external tmpfs
Foundation targets' cleanup/credential audits PASS. Corrected source/inventory/
prerequisite guards5PASS+1existing POSIXskip onWindows; an initial guard selection
named a class absent on this d branch, retained as a selector error then corrected.
This proves TEST_FIXTURE_DEFECT for these five cases, not full CI/M3/M4 acceptance.
Required exact-new-head CI/legal integration and genuine native/OPS08/Delivery/POD
remain mandatory. PR115/2b1 had separate WRAPPER_VERSION/DOWNLOAD_FAILED/HTTP429
before tests (0discovery); carry this causal fix normally instead of rerunning
known-stale source. Same PR113/115 progress path; synchronization pending merge.


### OPS-07.b complete PG inventory correction after exact812 CI

Exact812 Backend run47292276738 is terminal FAIL, not timed out. Digest-verified
artifact15825231362 (8cfc2a45eef0798bfbf730c3bc24bdd0140ad66c2bbcfff5406614fba6266122)
contains all1656required cases:1646PASS/5FAIL/5allowed skips. The failures are
PostgresTestcontainersTests.coldStartAppliesV1AndV2, the Foundation exact owner
count/history checks, and the Workforce/Courier historical upgrade counts.
The isolated RED run transfer-focused-245500fa5d4e466a9a5ecde8a2ce90e9 reproduced
three: exact list omitted64, Workforce expected10/actual11, Courier expected11/
actual12. Correct only the V64 expectations; Foundation retains its exact-list,
checksum/data/rerun assertions and now expects195 canonical-owner tables (old190
plus exactly five V64 tables). The existing handover schema case additionally
proves190 atV63,195 afterV64 and195 on freshV64, with original5EXECUTE/oldACL/
roles/membership/history checks unchanged. No new test/case/skip or authority.
Four focused actual PostgreSQL cases PASS/source unchanged/0skip, evidence
transfer-focused-f778c6848ef341efa87353b1865cd076. The Foundation Spring/CI cases
still require new-head full CI; no full-green/Mobile/runtime/merge claim.
Published schemas, all migration bytes, production sources, required gates and
90-minute finite ceiling remain unchanged. Original5743/19443 are untouched.

04/12 normal upstream aded595 integration keeps the four5556097 fixture statements
and all production/wire/migration/ACL bytes unchanged. Incoming existing handover
schema case now additionally proves owner-table190 at V63 and195 at upgraded/fresh
V64, retaining old functions/roles/history/exact five EXECUTEs. Only that affected
PG case rerun:1PASS/0skip in pg-50862d8a-471e-4a9a-b9ba-674ebf5e1f56; selected
IdentityGrant owner five-stage/resource/secret audit PASS, not full three-suite CI.
The five earlier RED->GREEN cases remain byte-compatible and are reused. No new
JUnit method or expected-inventory change; exact-head required CI remains separate.

OPS-08 core/v2 producer increment: public LinehaulTransport/LinehaulReceiving,
additive LinehaulOccurrences lifecycle API and exact approved V65 SQL. Nam-owned
expected labels source reused; no extra owner port/authority. Default-off and
accepted finite target scope retained. Java30PASS; classpath PG6PASS and final
Network/custody/partial-receive/lifecycle/rollback/same-key proof2PASS, all source
unchanged/0skip. Final evidence transfer-focused-8169cbc2c45e47ec95a8554fd941e6af;
preceding classpath evidence transfer-focused-f5f2aa4d84964ba39d51eadc66377b39.
Current Trip JSON derives true event/receipt lifecycle at its original requested
version; past results remain historical. Existing Network private predicate now
retains unfinished endpoint work during transit/partial receiving. Exact4new
Runtime EXECUTEs/5private tables/oldACLroleshistory/checksums,195→200owner tables,
zero new role/member/login/purpose/private Runtime DML. Reviewed inventory
1026+17H2/1682+5PG/539IdentityGrant/62scripts; no old cases/assertions/skips removed.
Full source CI, HTTP/OpsUI/Hub next-leg composition, expanded negatives, actual
Mobile+same-target acceptance/legal merge/postmerge remain mandatory. Draft source
component proof is not M3/M4/Delivery/POD acceptance. See existing linehaul contract
and OPS08 Task Directory row; no target5743/19443 bootstrap or physical mutation.


OPS08 first dc CI stopped before Backend tests at stale labels13/actual15; Portable cold62/all recorded boundaries PASS failed only exact61 expectation. Two reviewed constants corrected15/62; six targeted guardsPASS and digest-qualified cold AST predicate RED→GREEN. New-head full CI remains mandatory; domain Java/SQL/V65 hash and actual targets unchanged. Detailed existing linehaul contract records runs/artifact/root cause; no blind retry or weakened checks.

OPS08 native HTTP/workflow source ee94c8756755987e6771672d8bd0a682a350a738
published in PR116: exact ten accepted transport/receiving routes, separate
native ingress, strict bodies/keys/version, fresh201/replay200 and finite deferred
failures. Actual41focused HTTP/ingress/architecture/native-PG workflow/schema
cases PASS/source unchanged/0skip plus5source/report guards; no named target
activation. Source authority/payload binding remains the existing linehaul
contract. H2 expectation1032+17allowed/PG1688+5allowed/IdentityGrant539/62scripts.

OPS08 Receiving UI uses existing Operations shell `/ops/receiving`, same API and
session client. Strict incoming six-state and destination workspace decoders keep
assignment and lifecycle revisions separate, validate typed receipt/arrival/scan/
Parcel/Shipment/current-custody continuity and leave planning/handover v1 closed.
Initial intake remains Station-only; Receiving can select an authorized Hub with
the already-accepted LINEHAUL_RECEIVING capability from the existing directory.
Original-key receipt history is never substituted for a failed current holder
read.16focused parser/regression tests PASS;7Receiving presentation browser tests
PASS (partial/missingOPEN,damage,no-prearrival,revocation,response-loss/recovery,
exact same-key retry,390px), plus4unchanged Handover browser cases PASS. Browser
API inputs are intercepted synthetic fixtures; no genuine Mobile/target/runtime
acceptance is inferred. Hub inventory/sort/next-leg and expanded physical
negatives/old-cohort upgrade, exact-source requiredCI/normal merge/postmerge and
full M3/M4 remain open. Actual5743/19443 migration/grant/flag/custody unchanged.

OPS08 current Hub Inventory continuation: accepted LINEHAUL_RECEIVING resource
scope reuses JdbcStationInventory/current custody and the same explicit finite
SITE_READ+STATION_INVENTORY_READ; owning immutable Orders labels replace S1
handling fields in Inventory composition. No initial Customer intake at Hub, new
permission/ACL/private Runtime reads/DDL/route/DTO. Legacy lastCustody fields remain
original intake history and are labelled explicitly in UI, current holder remains
independent. Actual8/8native-PG workflow/old scope+revoke/schemaACL/HTTP cases
PASS/source unchanged/0skip (transfer-focused-bc7b874555964d54a0582f269b9765e6),
including0before receiving/1after partial/2after final with exact current labels,
unreceived detail denial and unchanged original intake/financial/history hashes.
8Receiving/Inventory synthetic browser cases/typecheck/lint PASS. Actual next-leg
bindings and the still-customer-dropoff-bound Network validator gap documented in
the existing linehaul contract; no fabricated same-area coverage or path. Original
named targets unchanged; genuine runtime, required source CI/integration and full
M3/M4 remain incomplete.

OPS08 exact a558 full-PG diagnosis: Backend47328438969 terminalFAIL with
digest-qualified artifact15841982693/f9886018adee3ebd2e5b5a60106e8bfcbd30444127cdfebe6abb62565c8761d5,
1687discovered=1677PASS+5FAIL+5allowed skips,0errors. Unchanged local5/5RED
(`transfer-focused-580303a889884393b1a720b9001ef036`) proves stale notice2→3,
reference3→4,Merchant16→17,Finance8→9 migration expectations and exactly the
five missing V65 Dispatch names in the exact schema/owner set. Correct only
these expectations;5/5PGGREEN/source unchanged/0skip
(`transfer-focused-89a9bd6ec3374db1a6302a5045eaefe1`) and6source/inventory guards
PASS. All old checksum/data/ACL/role/history/rerun assertions preserved, no
production/SQL/skip/catalog/authority change. Required new-head CI remains
mandatory;7fPortable47338050339 SUCCESS belongs exact7f, not the correction HEAD.
No named-target migration/grant/flag/data action or full DoD claim.

OPS08 transport-list/remaining physical-component coverage: additive selector
`GET /api/v1/courier/trips?view=TRANSPORT_1` reuses V65 transport.list and the
existing native admission. It returns the already-defined six-state CourierTripPage,
while omission keeps assigned-only v1. No extra HTTP route/DDL/EXECUTE/permission/
role, unavailable503 and invalid/duplicate view400 remain finite. Native PG
composition proves IN_TRANSIT/ARRIVED/RECEIVED discoverable; actual Mobile screen
integration remains Triet-owned. Current old B read/history continuity after
transport is a separate follow-up, never weaken current-held proof to obtain it.

Two mandatory wrappers extend the existing IdentityGrant owner/lifecycle: genuine
browser upstream + persisted native-component V64 handover before65 with unchanged
physical/financial/receipt/S1/checksum/source identities, then receiving; and actual
damaged exclusion/different-key race/revoke/fresh-login denial/finite lease expiry.
Initial2/2PGPASS/source unchanged/0skip (`transfer-focused-d28bd74827aa4b6cb499cdaebbb5722a`).
Final40/40HTTP/architecture/native-PG cases PASS/source unchanged/0skip
(`transfer-focused-864591bb09b6448faff24cc2b24c68a1`),7source/count guardsPASS.
Expected new-source H21032+17allowed/PG1690+5allowed/541IdentityGrant/62scripts;
no old test/assertion/skip removed, no fourth suite. Observations/native claims
remain explicit component fixtures, not real Mobile/target acceptance. Exactb5
CI has guard/Architecture/H2/Portable SUCCESS and PG running at checkpoint; these
results cannot qualify a later head by SHA. Actualdevelop9fcf0a5 merges Native117;
118e2c845c source201/scheme fix reviewed, generated native CA trust still separate.
V1–V65 and original5743/19443/cohorts/volumes/authority remain untouched.


OPS08 original-site post-receiving read compatibility (PR116, stacked on111):
explicit OPS `view=LIFECYCLE_2`/`LinehaulHandover.detailLifecycle` retains six-state
current Trip plus immutable original OUTBOUND_HANDOVER evidence. Legacy v1
receipt/held validators remain closed; no completed view may issue held proof.
V66 keeps existing Runtime signatures/EXECUTE/owners/ACL and adds only one
private invoker helper, denied Runtime/PUBLIC. Existing original-site exact-set
label port reused; no new data disclosure or named-target activation. Focused
RED→PG1PASS; consolidated16/16HTTP+PG fresh/upgrade/ACL/physical PASS,
source unchanged/0skip;7source/count guards+176structural checksPASS;
17parser+10intercepted presentation cases,
typecheck/lint/both bundles PASS. [Binding, schema, evidence and remaining DoD](../../contracts/linehaul-transfer/README.md#ops08-original-site-lifecycle-read-compatibility).



04/12 Nam current-leg source continuation: normal9fc native history and published
OPS08b5 producer are retained, with all required JUnit/guard methods from both
parents and unchanged old migration/V65 bytes. Existing OperationsCoverageReads
adds a minimal original booked-service publication projection: genuine whole
coverage identity/version/half-open window under the same current OPS physical
transaction; no physical Site/link identity, new query privilege or target action.
Existing12Coverage cases now also verify the new projection, stale dataset/window,
legacy fail-closed and final authority recheck; with11architecture cases23PASS.
Two existing native PG cases include fresh/upgrade V65 plus actual same-view
booked-service assertions, still running at this source checkpoint. Old exact
PR11305ae32 PG1663+5 and PR1157851 PG1688+5 qualify only those historical heads,
not this integrated revision. Full M3/M4/native acceptance remains incomplete.


04/12 CUS05.d private lifecycle consumer: explicit schemaVersion2 uses retained
forShipmentLifecycle/findLifecycle and a separate position space; omitted/V1
remains handover-only. Current owner/Org/resource proof precedes source availability
and indexed event lookup and is rechecked on the same physical RC connection.
Typed cause identity permits legitimate multiple facts on one outbound movement,
while duplicate/foreign/mismatched causes and Parcel subsets fail closed. Only
source UUID/type/time/site/authorized Parcel IDs are projected, no Trip/cause/
movement/Driver/financial/POD data. DEPART, ARRIVE and partial Receiving remain
distinct facts; no whole-Shipment status is inferred.21Backend/HTTP/architecture
cases PASS;5strict client cases and8responsive Personal/Business presentation
cases PASS, including retained V1 fallback explicitly labelled handover-only,
separate pagination, revocation and malformed-version clearing. Final Web lint/
typecheck/both bundles PASS; OpenAPI preserves old private/Public contracts and
validates V2 allowlists/negative fixtures. These are component/presentation tests,
not genuine named-target/native/full M3/M4 acceptance. No activation/DB grant/
migration/new IAM permission or target change; required current-head CI and legal
integration/postmerge remain separate.


04/12 Nam CUS-05.f lifecycle-v2 notification composition: normal merge retains
actual develop9fc/PR113a34/OPS08b5/Identity114bf ancestry and every mandatory case.
Explicit existing lifecycle flag selects separate readLifecycle/findLifecycle
position space; legacy constructors/read behavior remain. Validate typed causes,
actual source identity/site/Shipment/authorized Parcel scope; reuse genuine worker
Identity eligibility and current Personal owner/Business initial Owner admission.
Only existing V63 HANDOVER/RECEIVING catalog is used; DEPART/ARRIVE produce no notice.
No schema/ACL/recipient/activation expansion.20 focused Java/architecture PASS;
original no-effect malformed-feed assertion caught a constructor interaction and
remains intact after correction. Native source PG18 existing case1/1PASS/0skip,
246.461s: actual handover/depart/arrive/two Receiving retained SQL facts feed the
production worker, exactly3published/attempt1, no transport notices or replay
duplicates, unchanged Booking/Pricing/UNPAID/history. Selected Identity lifecycle
five-stage/owned-resource-absence/credential-log audit PASS. Source component PG
is not named19443 Web/Mobile/full Business/M3/M4 acceptance. Required current-head
CI/legal integration, genuine inbox/privacy/restart and two fresh M4-06 remain.


04/12 CUS-05.f Public lifecycle source v2: same indexed owning adapter validates
closed typed causes/stable IDs/exact Shipment+Parcel subset and read-only physical
resource, then emits only latest genuine activity/type/time in persisted causal
order. PUBLIC_TRACKING_3/MOVEMENT_RECORDED is a coarse activity summary, never whole
Shipment IN_TRANSIT/AT_HUB/received/DELIVERED. No UUID/site/Parcel identity/count/
Trip/cause/POD/financial metadata. Partial Receiving remains accurately scoped;
private Tracking keeps exact subsets. All old V1/V2 methods/schemas remain closed.
Existing explicit lifecycle/source/Public flags select the new projection, default
off; no schema, ACL, issuer, recipient or target authority expansion.26 focused
Java +11architecture,11client,10desktop/mobile presentation cases PASS; final
typecheck/lint/both bundles and OpenAPI privacy/version/uniqueness checks PASS.
Actual upstream PG18 case1/1PASS/0skip/262.902s: genuine retained transport/partial
Receiving→real Public V3 six type/time milestones, unchanged V2 and original
Booking/Pricing/UNPAID/history; production notice worker still exactly3published,
no transport notices or duplicate replay. Selected five-stage lifecycle/owned
cleanup/credential-log audit PASS. This is native-source component/PG proof, not
named-target full Web/Mobile/Business/M3/M4 acceptance. Required exact-head CI,
legal integration/postmerge, Delivery, live inbox/public progression/privacy and
two fresh M4-06 remain mandatory.


04/12 PR115 exactdef48ff CI run47357877892 guard job145127172747:
TEST_FIXTURE_DEFECT, five stale finite-total assertions expected539, actual541.
Normal Identity114 integration adds exactly the already-published
customerRecipientWorkerReadsOnlyReferencedCurrentSubjectsWithoutHumanSession and
customerRecipientWorkerSerializesCanonicalIdentityChangesAndRechecksVersion;
all539 previous required methods remain. Local exact-five RED reproduced; only
those five expectations now541, exact identities/negative/sanitizer/skip rules
unchanged, five GREEN. Backend matrices fail closed at their guard prerequisite
before Maven; this run is not a product/PG regression result. Full Linux243 CI guards PASS/0fail before publication. Historical CI failure and local
runner noexec-/tmp wrapper-fixture failure are retained; the latter is corrected
only in the disposable verification container's tmpfs, not CI or runtime policy.
No product source, schema, ACL, assertion semantics or timeout changed.
OPS08 physical Hub-link increment (V67, current feature/ops-08/PR116): original
whole-service dataset/area/drop-off binding remains mandatory; a current registered
receiving Hub may have a different physical origin area. One table-owner private
INVOKER guard, denied Runtime/PUBLIC EXECUTE, atomically rebinds the existing
trigger; old writer-owned function/OID/owner/ACL, schema privileges, roles/member
and all physical/financial/history facts retained. No CREATE grant or ownership
transfer. Exact final schemaPG1PASS and actual post-Receiving registry/replay/
wrong-original-binding/receipt-audit rollbackPG1PASS, source unchanged/0skip;
7source/count guardsPASS. [Evidence, prepared f8 payload and remaining current-leg/Full DoD](../../contracts/linehaul-transfer/README.md#ops08-physical-next-leg-remediation-in-progress).


Nam compatible integrated candidate d459747 normally merges qualified consumer
ancestry, published OPS08/40fce V66/V67 and Native118e2. Both parent REQUIRED case
sets and historical SQL blobs preserved; frozen incoming V66/V67 bytes exact.
Combined inventory now543Identity cases (two114 worker + two d8 native wrappers),
H21065+17/PG1725+5 expectations.73Java/HTTP/architecture,243full Linux CI guards,
30client,28desktop/mobile presentation tests/typecheck/lint/both bundles PASS.
Four affected native PG cases4/4PASS/0skip/738.866s, selected five-stage/owned
resource/credential-log audit PASS: physical V64 upgrade/source continuity,
damaged/concurrent/revoke/finite expiry, receiving plus production Notice/Public
composition and exact schema/ACL. Tracked Native files byte-match verified e2;
prior20Jest/5status/Android app-local TLS proofs reused. No Named-target physical
acceptance or full CUS05/M3/M4 claim. Required exact-new-HEAD CI remains mandatory.

Nam19443 readonly readiness discovers the actual zero Network write authority,
missing Hub receiving capability and final Station/link; Owner's authenticated
M3-NAM-NETWORK-SETUP-20261204 decision now permits only the bounded15minute SYSTEM
Network setup in the existing linehaul contract, after all source/CI/merge/target
preconditions. It is not activated and creates no standing authority/DBprivilege/
Production scope. Existing cohorts/volumes and all prior evidence remain intact.

OPS08 current-leg continuation04/12 (Hoàng, PR116, unpublished V68 WIP): reuse
Nam's original-booked-service port and the genuine current-held Inventory View;
separate actual Hub/final-Site physical route from original drop-off/customer
areas. Four existing private Dispatch function bodies retain ABI/owner/ACL with
zero new function/relation/column/Runtime privilege. Additive existing-endpoint
`view=LEG_2` exposes only a bounded opaque global decision baseline and a
current-site decision, never the prior site's actor/reason. Old counters,
sealed history, active-allocation retirement, original receipts and first-leg
contracts remain. [Exact wire and composition](../../contracts/station-inventory/sorting-manifest-dependency.md#current-held-physical-leg--leg_2-continuation).
Initial unchanged-source RED is retained. Schema/route adapter7PASS and
HTTP/architecture39PASS/source unchanged/0skip; all30affected
Sorting/Manifest/Planning/Handover/Receiving parsers PASS. Lint/typecheck/both
bundles and13existing+4new intercepted browser presentation cases PASS, including
actual Hub selection, opaque baseline, original-key response-loss recovery,
revoke/private clearing and390px controls. Three initial test locator/order
failures are retained; correction waits for the actual selected detail and
locates the committed success separately from the in-progress status.
Full second-leg component/native workflow is still running; no named-target migration/authority
or physical activation and no genuine Mobile/shared-target acceptance claim.
The observed fixture revoke denial is retained and corrected to use the grant
version instead of the account security version. The next fixture denial exposed
Courier handover scope at the receiving endpoint instead of the departing Hub;
the same finite scope count now uses the genuine origin action, without
weakening production authorization. Current full required CI/legal merge/postmerge still remain.

The full second-leg regression then reached final outbound confirmation and
exposed a genuine current-leg composition defect: a nested ordinary Planning
DETAIL registered its ASSIGNED/current-holder snapshot for beforeCommit, so it
rejected the same transaction's legitimate Handover/custody mutation. Existing
read guards remain unchanged. The correction uses additive internal
`LinehaulHandover.commandWithSource`, supplying the native owner-read exact Trip
to whole-service coverage immediately before the existing locked command; its
result still uses the existing receipt/lifetime/commit rechecks. No SQL ABI/ACL
delta or current native/HTTP wire change. Existing adapter negatives and
same-key next-leg Handover replay are extended in place; combined native-PG/
HTTP/adapter/architecture verification is running. Failed unchanged-source run
`transfer-focused-806e6784a1844a9288326a9cc655316c` is retained:39PASS/1STATE_CONFLICT/0skip.

Final consolidated current-leg result:
`transfer-focused-45f023fd94634e5298f6899c27032eb0` **47/47PASS/source unchanged/
0skip**. Same two original Parcel IDs complete Hub sorting, empty Draft/replace/
Seal, planning, independent native-component Driver/OPS confirmation, same-key
handover replay, transport and final Receiving. Current Hub inventory0/final
inventory2, exact final held set, immutable origin handover evidence, old
Trip/Manifest and original Orders/Pricing/Finance/intake hashes, and the old
retained lifecycle prefix are preserved; exactly4new typed occurrences result.
This supersedes the pending component result above, not named-target or Mobile
acceptance. Published producer/CI and actual integration are tracked in PR116;
Full DoD and M3/M4 remain incomplete.

Exact published d8 Backend47349017093 is terminal SUCCESS. Downloaded PG
artifact15855589409 SHA256
`22085fe20a09cd3cac1b6a91e53058d7624db0581b1dfba5078033d94c13a4c0`
matches API digest:1695discovered=1690PASS+5allowed skips,0failure/error/problems.
Exact published40fc Portable47358707341 artifact15854525221 SHA256
`676ea270c75530968b1068048582af1e71236ee30f89045088d79d6a39edbbd7`
is independently qualified:64source-matching migrations at cold/restart,
health/headers/no automatic accounts and HTTPS foundation browser PASS. Neither
artifact qualifies unpublished V68 or whole M3/M4 acceptance.


Nam multi-hop consumer continuation04/12: source `d9cc558` normally retains
Hoang OPS0893eedbb/V68 in mergeae6c1bd. All parent required method sets and Git SQL
blobs remain; no migration is modified or new privilege introduced by Nam.
99Java/HTTP/architecture,243Linux report guards,42parsers,23intercepted desktop/
mobile presentation tests/typecheck/lint/both bundles PASS. Two separate PG
Receiving/upgrade baselines PASS266.896s. The actual historical wrapper selecting
nextLeg=true separately PASS263.784s: same genuine two-Parcel Booking/Receiving
cohort completes the second physical component leg,9retained occurrences retain
the old prefix/typed identities,5current Identity-admitted Personal notices
publish once, no DEPART/ARRIVE notice or replay duplicate; PublicV3 latest coarse
activity/private-field denial/V2 compatibility and immutable Booking/Pricing/
UNPAID/custody/history remain. Both selected Identity owner lifecycle/credential/
resource-absence audits PASS; this is not the full CI-owner inventory or genuine
Mobile proof. Required new-head CI, legal merge/postmerge, real Personal+Business
named19443 workflows/Delivery/POD/restart and fresh M4-06 remain mandatory.

New P1 OPS09 restriction-source request is acknowledged in existing PR111:
legacy draft CANCEL, Merchant preparation/internal responsibility and original
handling facts are not current Shipment hold/cancellation/return clearance.
No effective source/policy or new DELIVERY_ELIGIBILITY_READ/DB EXECUTE approval
is inferred; unknown remains unavailable. Owner clarification requested, while
independent Tracking integration continues. Current Nam19443 operator catalog
read is valid/nonprivileged/no SET ROLE; no account/grant/DB change or lease was
started. Existing target V63/cohorts/volumes and flags remain untouched.


05/12 Nam dependency-first OPS09 Orders restriction source, approved supplement
on2e8141f: V69 adds only delivery_restriction_revision metadata with runtime
SELECT/INSERT, INVOKER fresh-receipt/immutable/exact-set guards and existing
advisory transaction locks. Old schemas/functions/ACL/roles/members and frozen
migrations are preserved; historical source remains unavailable, never backfilled.
The shared READ_COMMITTED provider requires issued exact-held proof, rechecks
policy/source through commit, expires public callbacks, and retains exact-Parcel
shared locks. The original fresh Personal/Business Booking transaction exclusively
initializes its exact set; same-key replay never writes source and mandatory
persistence failure rolls back Booking/receipt/obligation/Parcel changes.

Scoped evidence: V69 fresh/upgrade1PASS (pg-e6af9f48), expanded native HTTP/PG
writer+source/SQL-negative/deadlock1PASS (pg-b49c0f9c),33reader/config/architecturePASS.
Real rows/lock contention/policy invalidation/query-timeout recovery are verified;
Identity/Organization/Operations proof are explicit fixtures, not genuine named
runtime or M5 writer acceptance. Test catalog adds2mandatoryPG and9unit cases,
preserving all prior test names/skips. Compose activation is default-off with
explicit LOCAL/TEST SANDBOX approved policy. No19443 mutation, actor/grant/lease,
old-table ACL or Production activation. Required CI/legal merge, genuine native
consumer, Personal/Business Browser/HTTPS/PG and postmerge still required. Existing
PR111 handoff is updated on publication; SOURCE_READY is not PRODUCER_READY.

OPS09.a owning physical source continuation (Hoàng PR119): accepted V1 read
authority binds `DestinationDeliveryFacts` to the single native
`dispatch.destination_delivery_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)` in
V70. Closed LIST/DETAIL proves current exact-site Operations grants, current
SITE custody and consecutive actual outbound/Receiving/arrival/receipt chain;
initial intake/Hub facts remain distinct from final eligibility. Applicable
OPEN cases use exact persisted affected Parcel IDs, not all historical cases.
No Dispatch table, role/member, private Runtime DML, assignment, custody or POD
fact is added by this read. Frozen V1–V68 and Nam V69 bytes remain unchanged.

Nam PR120/eb41867 is normally integrated in7a8ea31; the physical View composes
its actual restriction provider under issued current-held proof. Historical
pre69 Bookings remain SOURCE_INCOMPLETE, never backfilled/CLEAR. The native
schema/ACL/history case PASS1/0skip with selected five-stage/cleanup/credential
audit (`transfer-focused-26a3c552aed34835916cd9680fcdcbc1`). Initial combined
64 cases had63PASS/one expired-public-Access error beforeCommit; correction
uses the existing private native admission/source recheck pattern and keeps
the negative assertions. Affected verification then PASS11/11/0skip/source
unchanged (`transfer-focused-6cd1034a14d94b0894f46fc5b40b436a`), including10
boundary cases and actual two-leg/current-held V69 historical consumer; selected
five-stage/cleanup/credential audit PASS. The other53 combined-run cases passed
unchanged; these are two runs, not a single64-case GREEN run. Required CI remains
pending in PR119. Final eligibility HTTP/UI, Triết assignment/terminal source,
Native privacy/race/transport and Delivery/POD, named same-target integration,
legal merge/postmerge and full M3/M4 acceptance are still required.

Hoàng OPS09.a original-booking/final-Station composition continuation:
`DestinationPhysicalChecks` reuses public `DestinationDeliveryFacts.View` and
`StationParcelRoutingReads` on the live issued native held binding/resource.
It checks final STATION/Receiving against original booked service/dataset/final
area, without equating a current Hub origin with the Customer origin. A Hub in
the final area remains intermediate; unreceived, wrong area/route and exact
affected OPEN cases retain blockers. Missing/incomplete source stays unavailable;
foreign/thread/expired/currentness failures deny the read. No assignment, release,
custody, POD, new permission, SQL resource or named-target activation is added.

Consolidated54/54PASS/0skip/source unchanged:
`transfer-focused-42441135ac0540e6ac5314186cd7e95d` covers12new boundary cases,
17restriction,24architecture/negative and the existing real native two-leg case
with actual original Orders/Pricing ports. Hub/final original area bindings,
affected OPEN blockers, missing historical V69 source and immutable physical
history preservation are verified. Selected five-stage/cleanup/credential audit
PASS; all5compiled WIP fingerprints match. Four affected catalog/count guards
PASS with only additive12case totals;546Identity/67migrations unchanged. Native
observations/checklist are explicit fixtures, not genuine Mobile or full M3/M4.

## V69/V70 upgrade inventory correction — 05/12

Parent9d4 Backend47396374222 completed with1741PASS/25assertions/0errors/
5allowed skips across1771 discovered cases. Digest-qualified PG artifact15881348879
(SHA256715712e5a947945abd86e3c8adc0c04e8e53375d9d9c8db2e44e2c40ecf14576)
identifies stale latest-upgrade/table inventory, not a timeout. All existing
preservation, data, checksum, owner, ACL, negative and rerun-zero checks remain.
Nam PR120 correction2bfed8da1daf1b322980a5a9ba487799e5b6ef75 is normally integrated;
its V69 producer has66 resources, while this V70 consumer has67. Eight numeric/
comment/version-list conflicts retain the exact nine-file locally verified V70
bytes. No production, SQL, test identity, skip policy or CI timeout is changed.

Local RED verifies four representative failures (schema inventory, two historical
upgrades and Merchant R01). Corrected selected native-PG run
`transfer-focused-df0a874ed787442094ed6d549ff7aff6` executes24/24PASS/0skip:
17 Identity migrations, four delegated Courier/Workforce/Finance/Merchant cases
and three schema/Tracking/Notice cases. All compiled WIP fingerprints are unchanged.
Three owner suites retain15 coherent lifecycle stages; actual container/volume/
reaper absence and credential audit PASS. Exact table-owner inventory additionally
cross-checks201 canonical-owner tables. The separate Foundation case was NOT
executed locally; it remains required in full corrected-head CI. This is selected
local evidence, not25/25 or full-CI success.

Application sourcec9e6a57 Portable47400212156 attempt2 is SUCCESS with qualified
artifact15877442147/SHA256f429082b7c04d0c6be21a55e3b3357bb9ddc536042404627f44eedc438854006:
67 exact source migrations, cold/restart, ACL/operator boundary and HTTPS foundation.
Original attempt1 HTTP429/zero Java and exactly one bounded recovery are retained.
Corrected integration-head required CI remains mandatory. Named5743 stays93eedbb,
V69/V70 uninstalled and new flags OFF; actors, grants, leases and volumes unchanged.
Native/privacy/transport/assignment/Delivery-POD and full same-target acceptance
remain open with their owning producers; no task or milestone DONE is claimed.
OPS09 fresh Personal consumer continuation: actual post69 Booking writer creates
source; the same two held Parcels pass the native-component two-leg flow and
consume actual Orders restriction provider within issued Operations Views at Hub
and final Station. Fresh and historical cases independently PASS1/1/0skip, same8
compiled WIP fingerprints; each selected five-stage/cleanup/credential audit PASS.
Historical source remains incomplete; complete fresh source does not clear Hub/
OPEN physical blockers or imply full eligibility. Seven affected catalog guards
PASS. No production/migration/authority/target change; required follow-up CI and
fresh Business/genuine Native/full eligibility remain. [Exact scope/evidence](../../contracts/destination-delivery-eligibility/README.md#fresh-personal-source-through-both-physical-legs--0512).
OPS09 Business consumer reproduction: actual enrolled Customer + isolated canonical
Organization/tariff setup + Business browser Booking/labels/Operations intake PASS.
The same original pair reaches first-leg retained-notice composition, where actual
worker publication is RED (zero rather than one); a same physical writable RC
transaction exposes NOTICE_SOURCE_UNAVAILABLE in repeated EVENT/current-source
verification through initial-Owner/Identity/notification enqueue. Root cause is
not yet assigned to producer/consumer/timeout. Evidence `transfer-focused-f9a47f711c8540a4bc44069af7e1bbfe`
is ERROR1/1/source unchanged/0skip; selected five-stage/owned-resource-absence/
credential audit PASS retains the test ERROR. No source/currentness/recipient check,
original notice count or transport exclusion is removed. Full Business two-leg
predicate and shared M3/M4 acceptance remain unproven. Catalog Identity548 and
PG1780+5allowed expected; full existing165 report guardsPASS. Exact evidence and
owning coordination remain in the [contract](../../contracts/destination-delivery-eligibility/README.md#fresh-business-retained-notice-reproduction--0512).

Personal regression on this same reproducer helper PASS1/1/0skip/source unchanged
(`transfer-focused-8d1ad5d2b3f14d859ae273189882e382`), seven compiled fingerprints
identical to the Business ERROR run; selected lifecycle/cleanup/credential audits
PASS for both with their distinct test outcomes retained. The165-guard finite
catalog bytes remain unchanged. Draft publication is for reproduction/support,
not a replacement full-CI or Business/native/eligibility readiness assertion.

Actual Business source timing on42+test-only delegate confirms the10second
transaction deadline already expired before the final EVENT call:1752calls,
10040ms total,6302ms summed source,max16ms/call; same writableRC resource.
`transfer-focused-d463a5d1579e443eb7709f1898061998` remains ERROR1/1 with five-stage/
actual-resource-absence/credential auditsPASS. Exact observation bytes archived;
active app/CI sources restored to42. Nam consumer correction is pending; no
removed checks or timeout increase. [Measured scope](../../contracts/destination-delivery-eligibility/README.md#measured-business-deadline-mechanism--0512).

Peer integration05/12 normally composes Nam Networkfb47058 and Tracking UIe2af575
at0cdaf102. Unit10/lint/Customer build PASS; presentation30PASS/1FAIL followed by
the unchanged isolated failing casePASS covers31identities across two executions.
Genuine isolated Network firstFAIL at valid tariff snapshot is retained; the
failure-diagnostic-only follow-upPASS includes3browser cases/API/PG and both
selected cleanup/credential auditsPASS. No cause or flake fix is inferred from
non-reproduction, no production/schema/authority change, and no named M3 readiness
claim. [Exact scope and remaining DoD](../../contracts/destination-delivery-eligibility/README.md#peer-integration-verification--0512).

Producer metadata reconciliation05/12 rechecks actual Draft111aded/Draft11693ee
heads, terminal canonical checks and the retained PG artifact digests (1651+5 and
1690+5 respectively). Task Directory now distinguishes qualified sourceCI and
actual93ee/V68 schema/readiness from still-missing genuine Native/same-target
physical acceptance, preserving historical failures and IN_PROGRESS statuses.
No application/schema/configuration mutation or repeated runtime suite is needed
for this documentation correction. [Exact source/runtime/recovery scope](../../contracts/linehaul-transfer/README.md#producer-checkpoint-reconciliation--2026-12-05).

OPS09.a consumer continuation05/12 now normally consumes Nam1bf/af4b and common
Native23c/develop19a7, then Triet PR123/124's typed proposed contract/helper. The
owning `DestinationCurrentDeliveryChecks` bridges list/detail native identity to
the issued physical View and only then the exact same resource to the current
source, including empty pages. Sixteen new boundary cases plus70related cases
PASS86/86/0skip/source unchanged;5affected guardsPASS, expectedH21144+17/PG1809+5.
Nam8b artifact15931952368 digest/full1787identities independently qualified;
seven actual source/fixture files match, supporting scoped Personal/Business
evidence reuse, not current-head or genuine Native acceptance. Sourceprovider
remains Triet-owned and missing; no defaultNone/provider/HTTP/activation is added.
[Exact boundary/readiness](../../contracts/destination-delivery-eligibility/README.md#hoàng-consumer-of-the-issued-physicalcurrent-delivery-boundary--0512).


05/12 owning Business retained-notice correction: consumer nested immutable
initial-Owner rediscovery amplified source checks until the original10s transaction
expired (1752EVENTcalls measured on42, maximum16ms/query). V23 keeps the reference
immutable; Identity References still checks current retained source/Shipment scope,
actual physical resource/thread and exact subject on each invocation. Discovery is
verified before and after the synchronousIdentitycallback; current Identity and
Merchant admission/locks, source unavailability, revocation, rollback and replay
are preserved, with no source/admission cache or5sSQL/10sTX increase.

The amplification unit reproduces42discoverycalls againstbudget3 before correction;
all6consumercases thenPASS, including changed-reference denial. RelatedJava and
architecture50PASS; fullCIguards244PASS. Same-source/compiled-fingerprint genuine
Personal+BusinessBrowser/HTTPS/PGcomponent regression2PASS/0skip548.463s
(`pg-591aba18-4e9d-444b-9f12-a5318bd98a03`), canonical selectedowner five-stage,
actualresourceabsence/credential auditsPASS. OriginalBusinessERROR and local
Mockito bootstrapfailure remain distinct evidence. Driver/checklist observations
are componentfixtures; this is not named19443/Mobile/fullM3/M4 acceptance.
Canonical semantics: [Notification design](../../specs/028-notifications-analytics-sla/design.md),
[owning handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/111#issuecomment-7407012152).
Required exact-candidateCI/legalmerge/postmerge and genuineNative/DeliveryPOD remain.

### CUS-05 / PR121 CustomerEntry runtime display regression — 05/12

Exact1bf PG artifact15927507930/SHA25640648b38a4b3a5ec2bddb2a70c92bd5474ac57abdfe73dbc96f32aefee037169:1781PASS/1FAIL/5allowed. The only failure is IdentityGrantApplicationTests.customerEntryBrowserUsesActualHttpsPostgresAndSmtp, actual Station acceptance/customer visibility case. Local frozen-source RED reproduces customer-entry.spec.ts581:223 expected old Tại Station versus current Đã tiếp nhận tại Station. TEST_FIXTURE_DEFECT: initial-intake label changed deliberately; AT_STATION/filter/business source did not.

One test-only correction asserts the exact .pm-status-AT_STATION text. No product, SQL, ACL, original case/assertion count, timeout or retry policy change. Local GREEN wrapper1PASS/0skip133.368s, all20genuineHTTPS/PG/SMTPBrowsercases and Java PDF/receipt/readbackPASS. RED137.2s and both selected lifecycle/resourceabsence/credential audits retained; typecheck and runtime-filelintPASS. These targeted results do not qualify the new revision requiredCI or fullM3/M4. Named19443c305/V69 fresh Personal/Business baseline and restart proof are linked in PR121; no operational grants/window started. PR12223c32 Native scoped independent36tests/typecheck/lintPASS and owning-boundary clarification: https://github.com/phamquoainam/logistics-capstone-project/pull/122#issuecomment-7436715751; actualMobile/assignment-terminal/DeliveryPOD remain separate.

## OPS-09.a Orders availability for an authorized empty physical page — 05/12

Hoang PR119 comment7440970767 identified an actual public-port gap: registered
reader presence cannot attest enabled/current Orders policy for zero held rows.
Nam extends `DeliveryRestrictionReads` with `readAvailability(Access, projection)`
and separate schema/policy-only availability variants. `JdbcDeliveryRestrictionReads`
checks existing activation/policy and a prepared zero-row V69 ABI/SELECT probe,
under the same writable READ_COMMITTED resource/thread and issued native Site
proof. The callback expires; private source/policy currentness remains through
commit while the issuer retains its private authority/physical checks. No fake
binding, per-Parcel CLEAR, reader initialization, new schema/ACL/permission/HTTP
or business writer. Nonempty exact-held reads and historical UNKNOWN remain.

Evidence:15Orders reader unit cases,17existing restriction-consumer cases,
24architecture checks PASS; one targeted PG18 original native Booking/source
wrapper PASS23.442s with new empty-table/no-init, policy/commit and callback
probes. Exact5lifecycle stages/resource absence/credential audit PASS. Identity,
Org and Operations Access are explicit fixtures, not named-target native UAT.
Full requiredCI/legalmerge/postmerge/consumer verification still pending; no
PRODUCER_READY, OPS-09.a or M3/M4 completion is inferred. See the owning contract
and PR evidence for the published source revision and later integration results.


<a id="ops09-orders-availability-consumer-20261206"></a>
## OPS-09.a issued empty-page Orders availability consumer — 06/12

Normal local integration of Nam PR125 exact235936ed489c8ed391221f9c63e3b37a57d4685c
at03178bb preserves all existing consumer cases and the draft wire WIP.
`DestinationRestrictionChecks.readAvailability` consumes the additive owning
schema/policy attestation inside the issued physical resource/thread callback.
It does not require or invent a Parcel/Shipment binding, call the row reader,
assert CLEAR, create eligibility, or make metadata later assignment authority.
Missing/legacy providers fail closed; incomplete and incompatible policy remain
distinct. Both provider and original issued Access are rechecked before and after
projection; a replacement resource, other thread or attempted held check is denied.
The physical issuer and Orders provider retain their separate private checks
through commit; public callback Access is not extended past its lifetime.

Verification: exact85case identities/outcomes PASS, zero skips, source unchanged:
15owning reader,17row restriction consumer,13new availability consumer,
16current-delivery consumer and24architecture. Four scoped report guards PASS,
including rejection of every missing/skipped new case and combined catalog totals
H2=1163PASS+17allowed andPG=1828PASS+5allowed. These totals describe the required
catalog, not a claim that full new-head CI ran. Evidence retained in
`.demo/transfer-focused-0a5871f5c29e404aa454d18af3bb6306` and the existing checkpoint.
An initial offline invocation used the default empty Maven cache and executed no
tests; the successful run used the existing isolated cache/settings, without
changing dependencies or assertions. No new DB/HTTP/IAM permission or activation.

Readiness: component/source consumer verified only. Genuine native empty-page
HTTP/UI, owning current-assignment/terminal source, final combined read/UI and
release remain pending. CI/legal merge/postmerge remain required; OPS-09.a and
M3/M4 are not DONE. Local integration is held from push while the unchanged4fac
PG job is live, preserving its required evidence and avoiding cancellation.


### Native-issued PostgreSQL follow-up for empty-page availability — 06/12

The existing Personal fresh-Booking/two-physical-leg wrapper now additionally
reads the actual emptied prior Hub through `JdbcDestinationDeliveryFacts` V70,
the real current Operations session/site proof and the new Orders availability
consumer. All four cases execute inside the issued resource/transaction: ready,
source disabled, policy absent and policy incompatible. No fake held binding,
row initialization, eligibility/assignment/POD or physical mutation. Original
custody/Trip/receipt/manifest hashes remain unchanged across these reads.
The shared assertions also run in the existing Business/historical wrappers;
this targeted invocation selected Personal only, with other mandatory variants
remaining in the full required CI catalog rather than reported as rerun locally.

Exact `IdentityGrantApplicationTests#destinationDeliveryFreshPersonalSourceRemainsCompleteThroughBothPhysicalLegs`:
1PASS/0skip,300.617s,source unchanged. Existing selected-suite lifecycle schema
validated at all5stages with exact recorded container/volume absence and generated
credential diagnostic audit PASS. This is selected-suite evidence, not the full
three-suite CI cleanup audit. Private evidence and sanitized qualifier retained
at `.demo/transfer-focused-3bf1a89bdab045229f6bb0f4d256be33` and the existing checkpoint.
Neither named5743 nor19443 changed; Native Mobile, final empty-page HTTP/UI,
current-assignment/terminal source and full eligibility/M3/M4 remain pending.

<a id="ops01-receiving-capability-consumer-20261206"></a>
### OPS-01 — Receiving capability consumer compatibility, 05–06/12/2026

Owner Hoàng; classification REMEDIATION_REQUIRED on current common965f. Nam's
genuine19443 projections establish the accepted third capability, not a new
capability/authority proposal. CarrierSites rejected that code, history rejected
more than two/any nonlegacy codes, and NetworkEditor dropped Receiving from a new
version and treated it as Station intake when deciding destructive confirmation.

The smallest correction shares the accepted three-code validator across current
list/detail/history, updates the four existing OpenAPI capability arrays, and
tracks Receiving explicitly in the editor for both Station and Hub. Unrelated
edits preserve all selected capabilities; removal still requires confirmation.
Unknown, duplicate and non-string/nested capability values fail closed. Existing
native Admin admission/WRITE conjunction, current version/key/recovery and owning
server open-work checks are unchanged; no Backend/policy/schema/ACL/actor/grant.

Scoped evidence: original positive history regression RED1 with RESPONSE_INVALID;
after correction all11 Network units and13 Carrier/Receiving UI cases PASS,
typecheck/lint/customer build PASS, Redocly recommended-strict reports0errors/
warnings/ignored. Existing denied/foreign/stale/retry cases remain executed.
UI fixtures prove consumer behavior, not genuine Network/PG or fullM0/M3 DoD.
Evidence is retained in the existing Hoàng checkpoint; [request and ACK](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7440970767).
Genuine patched-target read/edit preservation, exact-head requiredCI, legal merge
and postmerge remain pending. Historical accepted M0-v1 closure is preserved;
only the affected current Task is reopened TESTING on the feature branch.


<a id="ops01-receiving-capability-postmerge-20261206"></a>
### OPS-01 Receiving consumer — merged and scoped postmerge verified, 06/12

The earlier REMEDIATION_REQUIRED Network finding is COMPLIANT within the affected
consumer scope. Exact4faafe88 has all6project checks SUCCESS. Digest/frozen case
qualification: H21117PASS+17allowed skips, PG1782PASS+5allowed/all8Foundation,
Architecture24, Mobile36/5exact suites+Android export, Portable67source migration
checksums/cold+same-volume restart/23browsercases/read-onlyPG/security. Original
H2 HTTP429 bootstrap0test failure and run-state403 recovery rejections retained.
One accepted job-specific recovery145779179535 ran18:27:13–18:29:13Z; PG attempt2
record145779181176 carries original17:05:52–18:18:30Z execution/artifact15945748895,
not another PG run. No full-workflow dispatch/cancellation or source/assertion change.

Normal PR126 merge13852969d90997c4fe6b1659d34ec9b15f729497 is actualdevelop; its
entire committed tree equals reviewed4fa. Scoped premerge genuine Chrome/API/PG
name-only revision/replay201/cold-login preserves all3capabilities. Postmerge actual
list/detail/history/editor/removal-confirmation-without-write and independent
cold-login/reload PASS, sessions logout204. Before/after SELECTs prove all168selected
domain tables, roles/members/migrations unchanged. Existing firstTrip RECEIVEDv7,
OPEN discrepancy, secondTrip ASSIGNEDv1 and exact custody/history are preserved.

Runtime remains Web4fa imagea427fc02/Backend93-V68, with15Network/session/proxy
sources byte-identical to the integrated Network consumer. Whole-tree/image proof
allows unchanged qualified image reuse; Compose config/refresh and actual Chrome
smoke were performed. This is compatible scoped Network postmerge acceptance,
not a whole Backend upgrade, V70/Notice activation or combined5743/19443M3E2E.
No new writer/grant/physical window or Production authority. Historical M0 closure
is retained; closure metadata SYNC_PENDING through the preserved OPS09 branch.
[Published handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/126#issuecomment-7443288945).
Safe local proof: `.demo/network-receiving-4faafe88-20261206/postmerge-13852969/postmerge-qualified-safe.json`.

OPS09 dependency state: PR121 Notice/currentness and PR125 Orders availability
are already in publishede245 and consumer-verified; Nam's30case/4guard ACK retained.
The missing producer is Triet CURRENT_DELIVERY_FACTS_1 authoritative current
last-mile assignment/terminal implementation+registration with both zero-binding
availability attestations and live issued resource/thread/transaction/private
commit currentness. [Direct exact request/consumer cases](https://github.com/phamquoainam/logistics-capstone-project/pull/124#issuecomment-7443208777).
No unavailable source is mapped toNONE/CLEAR/ELIGIBLE. FinalHTTP/UI, secondNative
leg/finalreceiving/freshPersonalBusiness integrated acceptance/release/POD remain.

Genuine5743 first leg:3Ops+3cameraCourier scans/two confirmations, handoverv3,
NativeDEPARTv4/ARRIVEv5, partialRECEIVINGv6 (Native1held matchesPG), fullRECEIVEDv7
with2receipts/bothSITEHub custodyv3; OPEN MISSING retained. SecondTrip ebe5b388
ASSIGNEDv1 with actualWebSorting/Draft/Seal/Planning and3Ops/0Courier scans;0physical
movement/transport/receiving. Exact43scope cleanup independently verified all
REVOKED/twoCouriersDISABLED/0effective;3flagsrestored/5healthy/8originalvolumes.
An explicit cleanup and watcher overlapped Docker restoration, leaving a retained
watcher name-conflict diagnostic; independent IAM/runtime checks establish the
successful actual final state. Nam was notified that5743uses0/shared43, and must
reconcile current19443/approved scope before its first window. No auto-renewal.
[Existing physical evidence/capacity handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7440970767).

Nam current PR125 e3878883fcd8f8109ac7175166ac23af4f6ddd97 normally composes138; its own requiredCI is pending. Nam18:38Z independently ACKed cleanup and verified19443 V70/67migrations,0current/0ACTIVEsitegrants/0validCouriers; first approved window remains unstarted and will publish deadline/count before grant. No shared-cap overlap or new approval is inferred.

Current-window Native cleanup was subsequently verified by user refresh: expired/revoked notice plus login only, no Trip/Parcel screen. Existing app force-stop/cold-launch returns plain login with no restored private session; Metro/reverses ready,0fatal log matches. Both actual screenshots are saved, exact HTTP rejection class is not claimed. No auth/permission action, credential extraction or userdata wipe by agent. New same-seal/two-barcode medium-ECC/mask0 input qualifies6actual video frames offline, preserving original unreadable source; emulator remains unchanged and no second-leg scan/window is inferred.

Published e245 requiredCI finished all6SUCCESS before the next normal push. PG145765578244 completed18:53:22Z; artifact15948166529/SHA2560039c68b78f24deba8b788b07d16055bc6955ff73c5286eafffb0ea7644be312 independently qualifies1828PASS+5allowed/1833exactidentities,8Foundation and both freshPersonalBusinesscases. H21163+17allowed/Architecture24/Mobile36+export/Portable67+23browsercases were separately qualified. Local common-base candidate retains these Backend/SQL/CI bytes, accepted Network138 change and current Native cleanup docs. Its own new6checks remain mandatory; no cancellation or old-headCI substitution. Contract wire WIP stays uncommitted and exact-hash unchanged.


<a id="ops07-native-handover-closure-20261206"></a>
### OPS-07.a/.b — scoped task closure after genuine Native handover, 06/12

Current DoD audit preserves accepted OPS07.a evidence and supersedes only stale
missingNative/legalmerge/postmerge observations for .b. GitHub PR111 is mergedtrue
at c30570369e325297f749dc271ca74512002f0a79, actualdevelop138 normally containsaded.
Own5743 runtime93 has12unchanged B/planning/admission/HTTP boundary files and an
identical 26actualOpsUIfiles versus138. ActualMetroNative16sourcefiles equal common23c;
shared Identity changes were reviewed: accepted eligibility permission addition
and equivalent Customer/population-lock extraction, no existing OPS/Courier
admission, handover or DBpermission weakening. This is bounded source compatibility,
not a whole Backend138/V70 rollout or Production readiness.

Genuine existingM2Seal/Trip15370/Manifest3c94v3/twoParcels on5743: realOpsWeb3scans,
actualNativecamera3scans, user's assignedCourier manual checks/confirmation, then
separateOpsWeb confirmation. Trip HANDOVER_CONFIRMEDv3, one custody movement19a3fb03
with exact2items, bothCourier44cf/custodyv2. Current read-only joins prove8receipt/
auditpairs,6scan and2confirmation receipt bindings. NativeDEPARTv4 occurs later,
not on plan/assignment/handover alone. Full Hubreceiving later retains the original
immutablehandover chain; nextTripassigned does not imply another handover.

Compatible acceptedsourceaded CI:1651PASS+5allowed, all5gates qualified. Full frozen
sourcee245 PG1828PASS+5allowed/1833identities and8Foundation includes actual owning
handover-schema, native-two-sided/receipt/replay/duplicate/late-audit rollback,
independent commits/feed restart/order cases. H21163+17allowed/Architecture24/
Mobile36+export/Portable67+23browser also qualified. Native token/checklist inputs
in these componentcases remain explicitly fixtures, not claimed realMobile; actual
owned5743 Native/Web/API/PG flow above supplies the missing physical consumer layer.
Currente2d44 requiredCI is separate/live and is not declared PASS from these results.

Cleanup:43exact grantsREVOKED/twoCouriersDISABLED/0effective; SELECT-only actual
OPS+COURIER sessions and refresh currently valid0, also0unrevoked absolute-live
sessions. Native userRefresh shows expired/revoked login/noTrip; appcoldlaunch
shows plainlogin/no restoredprivate session. Original3flags/fivehealthy/eightvolumes
and allcohorts/history preserved. No token/payload was selected, no privateDML,
newaccount/grant/Production or automaticrenewal. Evidence:
`.demo/hoang-phase2-20261130/ops07b-native-postmerge-qualified-safe.json`,
`.demo/mobile5743-5d676aa7d1654d968941764a66571414/native-outbound-handover-pg-safe.json`,
`handover-ledger-cleanup-readback-safe.json` and`native-revoked43-ui-safe.json`.

Scoped OPS07/a+b criteria are met; TaskDirectory closure metadata SYNC_PENDING
through preservedPR119 at its next safe publication. This is not fullM3M4: second
Nativeleg/finalReceiving/freshPersonalBusinessMobile, authoritative currentDelivery
provider, finaleligibility/readUI/release/DeliveryPOD still need genuine acceptance.
[Current shared handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7440970767).


<a id="ops09-read-consumer-20261206"></a>
### OPS-09.a local final read consumer — 06/12

Closed native Operations GET LIST/DETAIL, minimal
`DESTINATION_DELIVERY_ELIGIBILITY_1` composition and readonly
`/ops/delivery-eligibility` UI implement the accepted bounded read authority.
[OpenAPI](../../contracts/openapi/destination-delivery-eligibility.yaml) and
[scoped results/limits](../../contracts/destination-delivery-eligibility/README.md#read-consumer-verification--0612):
80Java+24Architecture PASS/0skip,8parser/5intercepted UI/typecheck/lint/Customerbuild
and3catalog guards PASS;22new identities mandatory in H2/PG. No provider, migration,
ACL, grant/window, assignment/release or named-target deployment. Missing current
source stays503 even on empty physical rows. Initial fixture failures retained;
production currentness unchanged. Local source awaits e2d44PG terminal/safe publish,
its own CI and genuine integrated acceptance. Existing Nam/physical/Native/cleanup
evidence retained; sharedM0–M4 remains open, not source-fixture UAT.

Same consumer follow-up: local fullH21185PASS+17allowed/1202exact identities and
447Web unit cases PASS on076765d; no missing/duplicate/new skip. Initial Site
lookup failure now offers retry; current component-only typecheck/lint/Customer
build and6intercepted UI cases PASS. Backend/CI unchanged; still no GitHub check,
producer readiness or genuine runtime claim. See the existing contract record.


<a id="ops09-e2d44-terminal-b3-20261206"></a>
### OPS09 common b3 and exact-head CI failure retained — 06/12

Normal merge37e8cde incorporates acceptedPR125/b3 with application/CI bytes equal
local5da; both append-only empty-peer conflicts retain full local history. Nam's
requested CUS05.d/f metadata append is scoped to its own reported19443 acceptance,
current IN_PROGRESS/history preserved; no same-target E2E combination.

Exact e2d44PG is FAIL1827PASS/1NoticeERROR/5allowed over1833complete identities;
artifact15950799283/digestce3b9084 independently qualified. Both freshPersonal/
Business cases PASS; overallFAIL retained. Owning source unchanged from Nam235;
selected exact Notice PG1PASS/0skip/5lifecycle/cleanup/credential audits, no root
cause inferred and no workflow recovery dispatched. [Details and limits](../../contracts/destination-delivery-eligibility/README.md#safe-publication-after-e2d44-terminal-and-common-b3--0612).
Bounded exact-case kind/source-line diagnostics have48privacy testsPASS; full
report guards173PASS on unchanged source/catalog. Current6UIcases include390px
containment/navigation and inspected local fixture screenshots, never genuineUAT.
New source publication still needs its own requiredCI plus real provider/runtime.

CUS-05.f Notification storage fixture correction — 06/12/2026. The existing rollback-clone INSERT read `clock_timestamp()` twice for `next_attempt_at` and `created_at`, although frozen V63 requires next >= created. A read-only PG18 expression probe observed 1886/100000 violating pairs. Use the same transaction-stable `CURRENT_TIMESTAMP` for both fields; an explicit earlier-next negative still requires SQLSTATE23514. The original rollback/concurrency/ACL/immutable/state/replay assertions and timeouts are preserved. Production, migrations, IAM/DBACL, workflows, sanitization and frozen JUnit names are unchanged.

Failed PR119 e2 artifact15950799283 is digest-qualified:1827PASS/1ERROR/5allowed, all1833 identities, wrapper `shipmentNoticeFreshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency`; original exception is sanitized/UNCLASSIFIED. One unmodified local PG18 run PASS, one corrected run PASS; both selected five-stage lifecycle, credential-log and resource-absence audits PASS. This proves a fixture defect, not the exact original CI causal linkage or full runtime/M3/M4 acceptance. Current branch required CI/legal merge pending. Evidence and superseding named19443/public/postmerge qualification are in the [existing Nam handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7437755022).


<a id="ops09b-release-readiness-20261206"></a>
### OPS09.b assignment/load and custody boundary assessment — 06/12

Source4b1dc31 / actualdevelopa30cc2e9: CurrentDeliveryFacts1 reads supplied0..50
bindings using Operations access; it cannot issue an assignment's complete load or
admit Courier. Pool `None` and positive release assignment have distinct predicates.
V64/V65 movement/current-holder guards remain closed to actual linehaul causes;
no fake Trip/Seal, reused linehaul authority or second custody store can implement
last-mile release. [Exact existing bindings, smallest producer gap and planned cases](../../contracts/destination-delivery-eligibility/README.md#ops09b-release-boundary-20261206).
Documentation/source inspection only: no new contract authority, API/DDL/permission,
provider implementation or runtime acceptance. OPS09.a remains independent/first;
M4 release requires owning complete-load/currentness input and an exact authorized
write delta. Status is only the Task Directory; synchronization pending publication.

### DEV-01 — PostgreSQL CI resource budget, 06/12/2026

Hoang; REMEDIATION_REQUIRED for the finite CI job budget only. Actual develop
`a30cc2e9e7e4d5d96cb8a577b4c5a9c888c35be9`, run47576200581/job145850772096
was cancelled with GitHub annotation `JOB_EXECUTION_TIME_LIMIT` at the configured
90-minute cap. Digest-qualified artifact15958999148
(`fe2ada2a74a4102ceb64e00f4e2bbb4456597e4ce6f50738be6a5da258b4ba32`)
contains1436PASS/0failure/0error/0skip and357missing of1793frozen cases; not PASS.
Performance metadata reports86.893minutes for completed suites. Remaining suites
from qualified identical-source0ef project88.256minutes suite-only, excluding
setup/report/upload/cleanup. These timings justify finite110minutes capacity,
about22% above the former cap, without a blind retry of the cancelled revision.

Only the existing PostgreSQL matrix job budget and its exact guard expectation
change; test methods, assertions, business/SQL/transaction timeouts, catalogs,
allowlisted skips, report sanitization, check names, permissions and cleanup stay
unchanged. No product/schema/ACL/Compose/bootstrap change; UI/business runtime
mutation is N/A for this CI-only delta. Existing compatible product/runtime
proof is retained. Required automatic current-head CI and normal merge/postmerge
remain pending; parentDEV01 and sharedM3/M4 are not DONE. Original cancelled run
and earlier qualified0ef/4b evidence remain separate in the
[existing handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/127#issuecomment-7446591958).


DEV01 CI-budget scoped closure — 06/12/2026: [PR128](https://github.com/phamquoainam/logistics-capstone-project/pull/128)
source76948bf qualified all6 exact-head checks, normal-merged to actual develop
d7ee71688f52d28fc8a03b4ee61e2a0a54a15c93 (whole tree equal qualified source).
Independent postmerge all6 artifacts/checks qualified: PG1788+5/all1793 with8Foundation
and both fresh Personal/Business component cases; H21123+17/all1140; Architecture24;
guard245; Mobile36/5suitefiles+Hermes; Portable67frozen sourceCRCs/cold+same-volume
restart/23browser/PGreadback/privacy/no privileged provisioning. Original a30 job
limit cancellation and explicit bootstrap429 failures remain separate retained
records. Only proven failed jobs recovered once after each owning run terminal;
successful mirrored checks retain original execution times, not claimed reruns.
No full dispatch, cancellation, assertion/timeout/catalog/skip/security relaxation.
Product/core/wire/schema/ACL/runtime authority unchanged; no named target activation,
actor/grant/window or genuine M3/M4 claim. The resource-budget finding is closed;
parentDEV01 and shared milestones still require owning producers and genuine
same-target acceptance. Proof `dev01-budget-final-merged-postmerge-qualified-safe.json`
in the existing Hoang checkpoint; combined OPS09 metadata remains LOCAL_ONLY until
normal publication/integration. Prior accepted evidence/remaining criteria retained.

### CURRENT_DELIVERY_FACTS_1 owning Orders source (06/12/2026)

Owner-approved four-table read-source scope is recorded in [Spec006](../../specs/006-order-shipment-parcel-contract/design.md#current-delivery-facts--bounded-owning-source-increment-06122026). The unified Orders `TerminalDeliveryFacts` port preserves both availability and exact 0..50 ordered binding predicates, explicit verified absence versus Unavailable, and short-lived issued resource proofs. Its issued `BookingView` binds the original operation and complete immutable single-Shipment Parcel set; it grants no historical initialization or Delivery/POD write authority. Provisional60a contracts were verified46PASS before supplied22ea adoption; their boundary checks are transferred to the real TerminalDeliveryFacts/configuration and existing PG source cases. No duplicate API/provider remains. This is component evidence only. Triet owns the coordinated V71 migration/Dispatch composition; genuine fresh Booking/provider/consumer/CI/merge/postmerge remain necessary. Current task status stays in Task Directory.

### DSP-01 current-delivery read-source increment, 2026-12-06

Owner-approved read-source supplement is recorded in the existing
[destination eligibility contract](../../contracts/destination-delivery-eligibility/README.md#owner-approved-read-source-supplement-2026-12-06).
V71 adds the four bounded source/revision relations. CurrentDeliveryConfiguration,
TerminalDeliveryConfiguration and FreshDeliveryBaselineWorkflow register and
compose genuine fresh-Booking initialization with source/currentness guards.
`CurrentDeliveryFactsTests.snapshotRejectsDuplicateBindingsAndMissingSourceRevision`
now also rejects one Parcel under two Shipment bindings, reproduced RED before
its fix. Mandatory PG cases `currentDeliveryReadSourcesInitializeFreshBookingsAndRejectHistoricalBackfill`
and `currentDeliveryReadSourceV71UpgradePreservesExistingAclAndChecksums` verify
production Booking persistence, explicit absence/history isolation, rollback,
shared locks, source invalidation and forward schema/ACL preservation. Their
physical admission fixture is scoped source evidence. Native same-target consumer
acceptance, actual assignment/release and Delivery/POD events remain pending.

### Hoang consumer composition of initial-absence source — 06/12

Pinned producer `de33435429b8f27968b5197e39773c61001862dd` is normally
composed with public1194b/localdd87833. Scoped run77 gave75PASS+2ERROR/0skip:
explicit S003 browser testHost had not imported the new registration/Booking
initializer, so native consumer correctly returned ELIGIBILITY_UNAVAILABLE.
Only the fixture imports/configuration were completed; genuine Booking must now
persist4NONE revisions per owning source. No backfill/fallback/producer change,
permission or deadline relaxation. Both affected fresh Personal/Business native
component regressions then PASS/0skip/source unchanged. They compose the real
V71 provider with the consumer at Hub/finalStation/emptyHub, preserving known
OPEN holds as INELIGIBLE, verified initial absence, disabled-source failure,
original15s grant expiry, source/commercial fingerprints and real two-leg state.
The inherited75cases (including owning2PG) remain compatible;173reportguardsPASS.

Private qualified evidence is `producer123-de334-consumer-qualified-safe.json`
in the existing Hoang checkpoint; the original2ERROR run is retained. This is
component integration, not V71 Mobile/same-target/fullM3M4 E2E or new-headCI.
5743 genuine Web/Mobile/Receiving and cap0 evidence is separately published at
[existing119handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7440970767).
New owning Nam786/F01 and TrietF02/b777 output is received and must be consumed
at its own exact source; the results above do not replace its required checks.


Owning adaptation of Triet22ea: F01 explicit requested-on invalid policy rejects activation/mandatory initialization (RED3executed/2FAIL to GREEN3PASS), preserving explicit OFF Booking behavior. The real supplied TerminalDeliveryFacts ABI replaces the unused provisional60a ABI. Its source/order/uniqueness/batch/absence assertions are retained in5actualDTO cases plus3policy cases; the2original-set immutability/lifetime checks now exercise the actual JDBC-issued BookingView, with source/receipt exact-set and rollback additionally retained in the existing2PG cases. Combined54JavaPASS is scoped component verification, not a genuine runtime/producer/M3/M4 claim. Single V71 ownership remains Triet; no historical migration or shared-target changes.

The same private Booking commit check also pins the original physical JDBC
connection, rather than accepting a reused holder containing another connection.
The existing two-case issued-proof test was strengthened without removing its
policy/lifetime assertions: equivalent metadata on a replacement connection
reproduced one failure, then passed after the identity check. Combined54Java
again PASS/0skip. This is a scoped proof-substitution regression, not evidence of
an actual shared-target transaction escape; required PG/consumer/CI gates remain.

### Current Nam/Triet source consumption — 06/12

Normal composition now consumes PR123 `b77795c21f27c20ba429e7a127e4867b7978b934`,
which already normally includes Nam `786cfc1b2eda041d42bd31025e2264a2a0d84921`.
No duplicate Nam merge or rewritten owning source: F01 policy/environment guards,
immutable original BookingView/validated DTOs, F02 bounded item checks and V71
catalog SELECT-only/revision SELECT+INSERT remain exact supplied bytes.
Clean Maven compilation and85selectedJava cases PASS/0skip/source unchanged,
including24architecture, owning fresh/upgrade2PG and Nam10boundary cases.
Five affected catalog guards PASS with the full union: H21195+17allowed/1212,
PG1862+5allowed/1867, all550IdentityGrant identities. Full new-head requiredCI
is pending; those expected totals are not a fullCI PASS. The two native physical
component cases passed against de334 after the explicit testHost fix above;
the new-head requiredPG must execute them again. Their results are never relabeled
as b777 CI or genuine shared-target Native acceptance.

Qualified local record: `producer123-b777-consumer-qualified-safe.json` in the
existing checkpoint. 5743 remains CLOSED0/twoCouriersDISABLED/originalflags and
PG/volumes preserved; V71 and the current-source flags are not activated there.
Actual assignments/completeCourierload/release/DeliveryPOD and legal merge,
postmerge and fresh same-target acceptance remain separate. This unblocks source
composition; it does not declare the parent tasks or M3/M4 DONE.



### Owning immutable Delivery Assignment labels, 06/12/2026

[Spec009 scoped contract](../../specs/009-tracking-event-core-public-lookup/design.md#delivery-assignment-immutable-labels--06122026)
binds the additive `StationParcelReads.deliveryAssignmentLabels` response to
Triet's DSP01/CUR03 request7452445139. Existing immutable label query/renderer and
three-field DTO are reused with a distinct issued assignment proof; no held/Trip
capability, SQL privilege or custody transition is repurposed. Six new cases
reproduced the missing provider RED, then PASS alongside20existing Parcel/routing
and24architecture cases (50total/0skip). Report guards require all six cases in
H2 and PostgreSQL and reject each missing/renamed/failed/error/skipped identity.
Source preparation is unwired; genuine Assignment issuer/current native consumer,
PG integration/CI/legal merge/postmerge are not claimed by component tests.

### M4 Workforce assignment compatibility support — 2026-12-06

Spec014 accepted assignment delta → existing Workforce commands/site grants →
[forward compatibility fragment](../../contracts/identity-access/assignment-native-permissions.sql)
for Triết's single V72 integration, with original private V61 eligible-Courier
truth reused. Exactly READ/WRITE catalog delta; Courier READ-only, finite Site,
existing receiving capability, native admission/environment/credential/currentness
retained. Web Workforce repairs its missing accepted Transport/Receiving/Eligibility
codes and limits purpose options. Mandatory PG identity:
workforceAssignmentCatalogPurposeAndExistingIdentityTruth; existing Workforce
upgrade/revoke cases retained, Web admin-workforce purpose/parser regression.
[Consumption scope and remaining native wrapper/runtime acceptance](../../contracts/identity-access/README.md#localtest-assignment-compatibility--2026-12-06).
Support source only / synchronization pending; no shared migration, target grant,
window activation, assignment/custody/POD or parent Task DONE implied.

The same private Booking commit check also pins the original physical JDBC
connection, rather than accepting a reused holder containing another connection.
The existing two-case issued-proof test was strengthened without removing its
policy/lifetime assertions: equivalent metadata on a replacement connection
reproduced one failure, then passed after the identity check. Combined54Java
again PASS/0skip. This is a scoped proof-substitution regression, not evidence of
an actual shared-target transaction escape; required PG/consumer/CI gates remain.

### F03 original JDBC connection guard consumption — 06/12

Nam/Triet producer03d6a4b64b5676f9e05f936e16fd42b0672b2e11 is normally
composed after published0a. Only the two supplied Orders implementation/test files
change application/CI source: the private fresh-Booking proof now pins the original
physical JDBC connection as well as its holder/resource/thread. Strengthened
existing cases cover replacement during projection and before commit. Scoped
consumer/policy/DTO/currentness plus genuine freshBookingPG:43PASS/0skip/source
unchanged. No ABI, migration, table privilege, permission, flag or skip/count
change. Previous85clean/173local/5affected and exact0a5CI artifacts remain labeled
with their actual revisions; they do not replace the new HEAD's6requiredchecks.

New publication is justified by this transaction/resource guard fix. Existing
workflow concurrency may supersede the old0aPG run; no manual cancel/full rerun
or old-head recovery is requested. The old0a image/config remains an unactivated
artifact, not the current runtime candidate. SourceV71/flags/grants/windows are
still not activated on5743. Nam's actual ACK_RECEIVED of the original5743
Web/Mobile/Receiving proof is recorded; protected source and owning Customer/
Public acceptance remain distinct. New PR129assignment labels were received,
not used as a current-held or complete-load proof. Actual assignment/release/POD
and same-target freshPersonalBusiness scope remain separate.


### V71 exact-head PostgreSQL inventory correction, 2026-12-06

PR123 source03d full PostgreSQL CI discovered1810/executed1805 with1801PASS,
4FAIL,0ERROR,5allowed skips. Artifact15976125699 was independently downloaded
and SHA256-qualified (ceecac612a9bf7ed796ffb27315e6a909b1e68ce150253249bf27ae78e42761f).
The exact four cases reproduced locally as4FAIL: PublicTrackingReference expected9
versus10 migrations, ShipmentNotice8versus9, WorkforceV52 17versus18 and
FinanceV56 14versus15. Four literal expectations now include V71. No test identity,
ACL/checksum/receipt/rollback assertion, runtime source, migration, policy or
report total was removed or changed. The corrected four complete cases PASS,
0errors/0skips; both owned suites have all10 lifecycle stages, all recorded
containers/volumes absent and registered-credential privacy PASS. Evidence is
source03d-green4-39ff15ad-e43a-4bec-b936-4120463eae50/qualified-safe.json in the private
checkpoint. Original CI/RED evidence remains. Two affected inventory guards PASS.
This is the correction of four demonstrated failures, not a full new-head CI or
native eligibility/M3/M4 acceptance claim. Required automatic exact-head checks
and compatible consumer integration remain pending.


### DSP-01 actual assignment and complete-load source, 2026-12-06

Accepted Spec014 two-table/finite-Site delta now has an owning JDBC producer,
V72, default-off registration, native Ops write/read and own Courier read HTTP,
exact [wire contract](../../contracts/openapi/delivery-assignments.yaml) and
[complete-load consumer contract](../../contracts/delivery-assignments/README.md).
PR123/a1cbc3f8 (including03d/F03), PR119/0a, PR129/b1e labels and Hoangf84 native
compatibility are normally composed or exactly cherry-picked on this task branch.
V72 embeds the supplied permission fragment once, with no new runtime EXECUTE.
Real current Identity Courier truth and the V70 physical kernel are reused under
the original native transaction; public Orders route/restriction/terminal checks
remain live while only the assignment state intentionally changes. Both tables
are append-only, retain original command/receipt/audit provenance and complete
versioned sets. ACTIVE and genuine revoke NONE come from exact owning versions.

Scoped48Java/HTTP/architecture checks PASS, including strict body/precondition and
full201-item label batching. The first genuine clean Booking/two-leg receiving
producer case PASS275.9s. Its original missing-Web-prerequisite failure is retained;
pinned Node24.13/npm11.6.2, exact offline installs, SDK build and Web build thenPASS.
Token verification and scan observations are explicit component fixtures, not
Mobile UAT. The latest integrated seven selected PG cases PASS348.0s: actual
assignment create/reassign/revoke/receipt replay/rollback/sameParcel race,
unchanged custody/terminal NONE, V72 fresh-upgrade+oldACL/checksums/new-table owner,
current fresh Booking/source2 and supplied IAM compatibility plus Finance/Workforce
upgrades. Expanded regression completed154executed/153PASS/1FAIL/0ERROR/0skip;
all87IdentityMigration and7IdentityGrant cases passed. The sole Demo owner-count
205vs207 failure is retained. Its focused correction rerun passed2PG/0skip,
including the owner case and strengthened V72 runtime-EXECUTE denial checks.
This is not a single154GREEN execution. The matching Foundation count is207;
that external-environment case awaits mandatory CI. Full local Python CI guards
completed258cases:245PASS/13POSIX-only platform skips on Windows. Original
case identities/assertions remain. Strict OpenAPI lint gives0problems.

This is SOURCE_READY for bounded owning-source review/integration, not genuine
native HTTP/UI/shared-target acceptance, PRODUCER_READY, parent DSP01/CUR03 or
M4 DONE. Assignment moves no custody. Actual StationRelease/two-sided confirmation,
Delivery/POD source/events, Dispatcher UI/Courier delivery screen, finalCI/legal
merge/postmerge and applicable target activation remain separate required work.
Private records: assignment-native-ready-e1dc7b00-0aad-4c6d-9d1f-52e272566c8f;
assignment-http-tests-e04fd4ad-2a9d-4783-8401-f085b6b84ac0;
assignment-final-regression-ab778e42-4466-4598-be60-7571eec672fb;
assignment-owner-check-67f87d9e-bc50-4d09-9350-c2711eb16975. Both final
qualified-final-safe.json records use BOM-aware registered-credential scans,
strict complete lifecycle stages and successful-daemon owned-resource absence
checks. Focused rerun selects only its two new XML reports, excluding stale XML.

### DSP-01 native Courier assignment consumer source, 2026-12-06

Home now calls actual native own-current assignment list/detail through the existing
HTTPS Bearer client/session manager. Closed response parsing verifies exact
Courier/Site, version/state and every immutable Parcel+Shipment/label binding.
The complete201-item load is retained, with progressive rendering. Auth/scope
changes or disposal discard late results; unavailable is never empty/NONE.
Delivery READ denial stays local to this feature, preserving a valid linehaul
session; actual401/revocation retains the unchanged refresh/credential clearing
path. No release/scan/POD action is inferred from an assignment.

Pinned Node24.13.0/npm11.6.2: Mobile lint and typecheck PASS; all45Jest tests in
six suites PASS/0skip, including nine assignment parser/native transport/session
and UI tests. Android Hermes export PASS,614modules. This is source/component
verification, not emulator/device/backend/shared-target acceptance. Existing
CUR01/CUR06 evidence and all prior36tests remain. Dispatcher picker and real
load/release/runtime integration remain required; parent status stays IN_PROGRESS.

### DSP-01 approved candidate-read source, 2026-12-06

The user-approved Spec014 candidate supplement is implemented inside the single
unactivated forward V72. One scoped runtime EXECUTE exposes only Courier
ID/displayName plus cursor, with existing Dispatch NOLOGIN SECURITY DEFINER owner,
fixed pg_catalog path/PUBLIC denied/private V61 helpers still runtime denied.
Current native Ops, Station/environment and finite actor/candidate Site grants
are filtered before paging. CandidatesView pins original resource/connection/
thread, expires after callback and retains private source/session/page checks
through commit under the canonical Identity-to-registry prefix. Discovery never
writes assignments/custody and does not authorize future writes by copied ID.

Actual isolated PG source+V72 upgrade cases2PASS, architecture24PASS, assignment
unit/nativeHTTP20PASS, no skips. Genuine native-issued workflow verifies two
Couriers across limit1 pages (Ops excluded), foreign/no-Site denial, forged raw
session rejection, escaped view/resource denial, genuine Workforce revocation
filtering and actual grant expiry before private commit rejection. Prior actual
assignment create/reassign/revoke/replay/rollback/race/custody assertions remain.
Upgrade verifies new function owner/security/search_path/PUBLIC denial, private
Identity denial and inherited ACL/checksums. StrictOpenAPI and three affected
inventory/aggregate guards PASS; totals H21221+17allowed/PG1891+5allowed include
two new mandatory candidateHTTP identities. Required final LinuxCI remains pending.

Private PG evidence: app/backend/.demo/assignment-candidate-c5cf5975-257a-4287-87a1-cfa48652fce0/qualified-safe.json,
26total/0skip,5strict lifecycle stages/3owned resources absent after successful
Docker-daemon check/BOM-aware registered-credential auditPASS. Explicit token and
scan component-fixture limits remain; not native Mobile/shared-target acceptance.
Dispatcher UI/transport WIP remains separate until its scoped checks pass.


### Bounded same-Site Courier picker producer — 2026-12-06

Owner Hoàng accepted exactly one read function/runtime EXECUTE, source/test only.
IAM02 support → DSP01 Dispatcher picker: DeliveryAssignmentCandidates API,
JdbcDeliveryAssignmentCandidates and existing default-OFF assignment configuration;
[exact contract/fragment](../../contracts/identity-access/README.md#owner-approved-site-courier-candidates--2026-12-06).
Reuses private V61 Identity eligibility and native/registry prefix, no new directory
or assignment/custody engine. Runtime/PUBLIC boundaries, same-Site finite grants,
filter-before-pagination, original connection/thread/private commit and expiry
are mandatory. Mandatory inventory adds five unit cases and one genuine-producer
PG case workforceDeliveryAssignmentCandidatesAreScopedAndCommitBound, preserving
all source identities/skips/union. Consumer HTTP/UI and actual same-target runtime
remain Triết-owned and separate. No shared migration/window activation or parent
DONE implied; synchronization pending on feature/iam-assignment-candidates.

### DSP-01 candidate producer reconciliation and Dispatcher consumer, 2026-12-06

Hoang0cfc is consumed as17642fd6 with union case catalogs/evidence. Final source
uses exactly DeliveryAssignmentCandidates/JdbcDeliveryAssignmentCandidates and
embeds the exact owning fragment once in unactivated V72. The overlapping reader
in DeliveryAssignments/JdbcDeliveryAssignments is removed; native HTTP maps the
owning minimal accountId to the existing id wire. Supplied ca0 strict-projection
five case identities are preserved/adapted to this surviving owning decoder,
including unknown/private/missing/trailing/duplicate/cursor rejection.

Actual integrated run52cases/51PASS/1FAIL/0ERROR/0skip is retained: its exact new
object expectedset missed delivery_assignment_revision_command_parcel, a genuine
new unique index on the existing source table. The assertion now includes exactly
that index, retaining all old object owner/ACL/checksum checks. Focused final
run55cases/55PASS/0skip combines1affectedPG+30assignment/candidateJava+24architecture.
The earlier same integrated source2PG cases (native assignment including candidate
expiry/revocation and V72 upgrade) passed in the52run. This is not a fictitious
single57GREEN run. Both qualified-safe.json audits have5strict lifecycle stages,
3owned resources absent after successful-daemon check and BOM-aware registered
credential privacyPASS. No shared target/fixture business DML was used.

Five affected union/aggregate guards PASS. Final expected catalogs are H21231PASS
plus17allowed and PG1902PASS plus5allowed, IdentityGrant554. Required finalLinuxCI,
legalmerge and genuine shared-target/native acceptance remain pending.
Dispatcher page source uses the existing Ops shell/session, real eligibility and
candidate API, whole exact assignment/detail, explicit-confirm create/reassign/
revoke and original-key explicit retry. Common Staff transport gets a closed
assignment-only path with quoted numeric IfMatch; existing Station iN and all
other purpose boundaries remain. All Web lint/typecheck and452unitcasesPASS.
Earlier5BrowserFAIL were exact accessible-label lookup failures (plus one later
unclosed JSX label compile error); both fixed without changing expected outcomes.
Affected5Browsercases thenPASS, original6eligibilityBrowsercases alsoPASS. These
are intercepted UI fixtures only; final layout Browser evidence remains separate
from genuine Web/Mobile/API/PostgreSQL acceptance.

Final Dispatcher layout affected5Browsercases PASS after visual review at1280px
and390px: compact explicit checkbox, wrapped actions and keyboard-focusable bounded
scroll region retain all201 labels. New UI cases are mandatory in the PostgreSQL
workflow alongside the unchanged six eligibility UI cases. Customer buildPASS
inside the isolated static-server harness; no screenshots/PII uploaded by CI.
Private final fixture screenshots and results are archived under
.demo/assignment-dispatcher-ui-final. Original5FAIL+6eligibilityPASS remains
.demo/assignment-ui-red-first; no full runtime/producer readiness claim follows.

### CUR-03 native release consumer source, 2026-12-06

Scoped feature/cur-03-native-load consumes PR13119499 assignment/full-load source
and Hoang134 planned native release wire verified against cb5d1bc0. No duplicate
Operations/Orders/custody producer. Actual Native HTTPS GET detail and POST scan/
confirm use current Bearer, omitted cookies, numeric assignment IfMatch and one
original key. Closed parsing verifies full201 binding set, exact own side/Courier/
Site/version/scanned membership, receipt operation/key and genuine completed
movement; no assignment or Courier-only attestation becomes release/Delivered.

Dedicated existing ExpoSecureStore adapter persists only the bounded original
command/account/reference/key, before sending, with this-device-only access.
Corruption/unavailable storage/other account fail closed. Recovery preserves exact
input/key across remount, stays reachable on Home after assignment disappearance,
and never transfers an action across logout/login during storage. Scope changes
or late responses cannot restore former private data. Existing session refresh/
revocation stays intact; feature403 remains local. Full immutable labels come
from the actual assignment label endpoint and must match the entire release set.

Home inline panel uses actual camera barcode callback or explicitly typed printed
code, rejects foreign/duplicate code locally, disables partial or unattested
confirmation and reports waiting for Station after Courier confirms. Only server
completed movement shows release completion. No GPS/sensor/POD/Delivery fake.
Pinned Node24.13/npm11.6.2: lint/typecheck and56Jest/7suitesPASS, including11new
negative/transport/secure recovery/session/UI fixtures plus45prior cases. Android
Hermes export618modulesPASS. These are SOURCE_READY consumer/component proofs,
not actual camera/device/owningBackend/sharedPG acceptance. Hoang134 source still
needs Courier/kernel/JDBC/HTTP/final custody completion; source-compatible target
activation, native Web/Mobile/PG, requiredCI/legalmerge/postmerge remain mandatory.
Existing M0-M3 evidence/WIP/cohorts/volumes remain; parentCUR03/M4 notDONE.


### Historical owning support branch evidence before single-provider reconciliation

The following source layout records the preserved cb5d/ca0 branch checkpoint.
Current composition retains the single supplied standalone reader per19b8;
the additional strict decoder regressions remain on that surviving provider.



## Hoang retained support/release evidence after owning19499 composition

The historical ca0 unified-candidate paragraph below is superseded by the single owning provider on19499. Its five strict cases survive in the adapted owning decoder. Subsequent release evidence remains scoped and valid on its recorded source; final combined-source verification is still required.

### OPS09/DSP01 unified Courier candidate projection correction, 2026-12-06

Hoang PR133 reconciles the overlapping standalone 0cfc reader with actual owning
PR131 ea9a0ca4. The owning DeliveryAssignments API/JDBC/native HTTP and single
unapplied V72 SQL function remain the only candidate engine. No SQL, ACL,
permission, migration, table or target/window delta accompanies this correction.
Candidate-only strict response parsing denies unexpected privacy fields, missing
properties and trailing documents; five mandatory regressions preserve the whole
inherited catalog (owning ea9 baseline plus5: H21226+17allowed/PG1896+5allowed).

Verification: 34Java/nativeHTTP/config/architecture PASS, affected genuine fresh
Booking through both physical legs and native-issued candidate/assignment PG
rerun1PASS, affected catalog guards10PASS, zero skipped. Original projection RED
3PASS/2FAIL and combined34PASS/one missing-dist-customer prerequisite failure
remain; the rerun followed pinned offline prerequisite builds, with no test,
TLS, assertion or timeout relaxation. Evidence is 35 distinct executed PASS
identities across the verified runs, not one combined35GREEN execution.
Private `candidate-unified-projection-qualified-safe.json` binds exact source
fingerprints and all reports. Native token/scan component fixtures remain
explicit; genuine shared-target Mobile/CI/legal merge/postmerge still pending.
No existing parent DONE record is reset or newly inferred from this support.


### OPS09.b accepted Station release IAM/ABI increment, 2026-12-06

Owner Hoang explicitly accepted the exact source/test LOCAL/TEST write delta in
chat; [contract](../../contracts/station-delivery-release/README.md) records its
four closed SQL signatures/two native permissions/two private evidence tables/
existing custody-engine extension. No shared target or temporary scope/window
was activated. Native assignment ea9 and privacy correction ca0 are normally
retained on feature/ops-09-release; no duplicate candidate reader was created.

Smallest first output is `station-release-native-permissions.sql` outside Flyway,
not a competing V72: two codes only, existing native purpose/Workforce/Network
engine, zero object/EXECUTE/role/member additions. Real disposable PostgreSQL
Workforce invitation/activation/grant/revoke verifies Ops RELEASE vs Courier
LOAD_CONFIRM, both wrong-purpose denials, intake-only capability denial, exact
auth-version rollback, existing driver kernel Runtime denial, full existing
relation/function owner+ACL equality and Flyway checksums/history unchanged.
Runtime private custody SELECT is denied; owner read-back confirms zero movement.

Clean scoped run: 31PASS/0FAIL/0ERROR/0skip/source unchanged (24architecture,
6contract-boundary,1genuineIAM PG). The first PG run retained an unauthorized
private-read assertion error and changed-source fingerprint; it is not accepted
as PASS. Correction moves only its read-back to migration owner and asserts
Runtime denial. Production assertions/privilege boundaries remain unchanged.
New six contract identities and one PG identity are mandatory in catalogs:
baseea9+ca0+this increment = H21232PASS+17allowed/PG1903PASS+5allowed, IG554;
these are expected requiredCI totals, not a fullCI result.

Public StationDeliveryRelease ABI distinguishes complete assignment load,
manual scans/two parties, immutable receipt/replay and pending write-owned
physical proof. Complete201 load is explicitly tested, without arbitrary page
truncation. Planned native OpenAPI is contract-only; no HTTP endpoint or actual
custody writer/runtime/DeliveryPOD acceptance is claimed by this increment.


### OPS09.b public-source command orchestration, 2026-12-06

StationDeliveryReleaseCommands consumes original public Orders routing/restriction/
terminal and issued Assignment whole-load/immutable labels, with native pending
writer proof. Current physical Site and custody version must match the assignment
observation; missing/terminal/held/route/stale/foreign/incomplete inputs cannot
reach commit. No copied source result is a capability. Orders callbacks close
before mutation and retain owning private commit checks; actual assignment proof
stays live, the later writer must verify expected NEW custody privately. Existing
DestinationPhysicalChecks read behavior is retained; new write-before predicate
uses the genuine pending writer. DeliveryAssignmentLoadReads projection is reused
package-locally inside the actual assignment callback, no duplicated label engine.

58scopedJavaPASS/0skip/source unchanged:12newworkflow+6contract+12unchangedphysical+
4unchangedwhole-load+24architecture. Complete201 checks assert terminal batches
50/50/50/50/1 and labels100/100/1 without truncation, no held/source callback across
mutation and callback proof denial afterwards. Initial52PASS/4fixtureFAIL retained;
all four were Mockito restubbing invoking its old callback with a null argument.
Single fixture setup correction gives56PASS, two current physical guards add the
final58PASS. These are explicit issued-port fixtures, not an executable SQL writer,
Native camera/shared target/requiredCI or parent DONE. Private evidence retained
at .demo/transfer-focused-ee305a706a5245839699399d85d9bc18.


Private release evidence assembly fragment: actual isolated PG1PASS/0skip/source
unchanged, two new private append-only tables only. All old relation/function/
schema owners+ACLs and function identities remain, Flyway history/checksums valid;
Runtime private SELECT and default INSERT denied42501, zero movement and both
immutable triggers/deferred original-receipt FKs verified. This is not a FlywayV73
upgrade or native scan/confirmation acceptance. Seven affected source/catalog
report guards PASS; strict planned OpenAPI lint PASS. Required final catalog at
this increment: H21244+17allowed/PG1916+5allowed/IG555 (expected, not fullCI PASS).
Private storage evidence .demo/transfer-focused-314954e3f5df488e978d80d5fc85627e.


### OPS09.b native pending release read, 2026-12-06

Approved Ops release read signature plus two PRIVATE helpers are implemented in
native-read.sql OUTSIDE Flyway, exactly1of4 approved Runtime release EXECUTEs and
zero mutation. Current native Ops/assigned Courier truth/finite Site grants,
original immutable V70 path binding/current Site+version+movement, no Manifest
conflict, exact whole assignment and OPEN discrepancy facts are required.
Mandatory genuine fresh Booking→two physical legs→native-issued assignment PG
case now also executes the read. Final affected case1PASS/0skip/source unchanged,
original assignment/rollback/replay/reassign/revoke/race/expiry/custody assertions
retained; private helper Runtime denial, foreign purpose and unknown input deny.
No new case ID or skip replaces the existing native producer case.

Failure history: original SQLERROR ambiguous permission variable, corrected by
renaming only; subsequent pre-kernel Browser Booking headingFAIL (cause unknown,
not a demonstrated product regression). Test-only existing private protocol now
records real Booking response/status before the unchanged heading assertion;
final real two Bookings201 and intake/customer read-back PASS. No timeouts/TLS/
assertions/privacy relaxation or fake Booking source. Private final PG evidence
.demo/transfer-focused-ad04b9cd69344dc2a42647149e9cf128; both failures preserved.
This is native issued-source/component evidence, not release/camera/sharedtarget
or fullDoD. Full write kernel/custody/JDBC/HTTP/actual portals remain pending.

### CUR03 normal composition of owning release cb5d, 2026-12-06

The normal merge retains actual native56Mobile source from db161d55 and owning
release contract/workflow/native-pending-read/storage/IAM fragments from cb5d.
Conflicts preserve one supplied candidate provider and strict ca0 tests, all
three candidate/native/upgrade PG cases and both release PG cases. Union catalog
is H21249+17allowed/PG1922+5allowed/IG556; source method order is exact. Original
11guard run10PASS/1method-orderFAIL retained; moving the two release entries to
their actual Java declaration order gives the affected guardPASS without removing
identities/assertions. Every inherited owner/ACL/checksum/expiry check remains.

Scoped Java/architecture71PASS/0skip; strict plannedOpenAPIPASS; pinned offline
Web/APIclient installation and fresh customer buildPASS. Owning PG5PASS/0skip,
503.225s: genuine Booking/twoReceiving/nativeassignment/candidate+pendingOpsread,
V72 upgrade, candidate expiry/revocation, release private-storage preservation
and native finite permission compatibility. These are source/native-issued
component checks, not actual six HTTP paths/final release/camera/sharedtarget.
Private .demo/cur03-release-composed-pg-a8594680-9bf4-482f-b68a-98133f1780f5 has
archived exact5XML/qualified-safe.json,5complete lifecycle stages/3owned resources
absent after successful-daemon check/BOM-aware registered-credential auditPASS.
Application backend and native helper bytes match Hoang5ecc3d28 composition;
newer release cc13 source still requires actual consumption/verification.
No shared target/actor/grant/window/schema/custody changed; CUR03 remains IN_PROGRESS.



OPS-09.b native Courier read / typed-custody preservation continuation (06/12):
normal19499→5ecc single-provider composition77PASS/9guards/currentWebbuild retained.
Affected genuinePG2PASS/0skip/source unchanged verifies assigned-Courier pending
read, purpose/foreign/input denial, minimal authority fingerprint/detail pagination,
old ACL/owners/checksums and exact original Handover/Receiving branches. Exactly
2of4 approved SQLentrypoints; typed custody extension OUTSIDE Flyway, no actual
Release write/command/JDBC/HTTP/Web/Mobile/fullCI/runtime claim or shared activation.
Task remains IN_PROGRESS/SYNC_PENDING; actual two-sided writer and genuine acceptance
are the next executable work, no additional approval gate for approved source/test.


OPS-09.b closed native command source continuation06/12: `native-command.sql` now supplies the other TWO exact approved Runtime EXECUTEs,
so all FOUR SQL entrypoints exist in the source/test assembly. Closed canonical
SCAN/CONFIRM bodies, current original native purpose/session/credential/Site,
current immutable assignment and full held set, original-key digest/replay,
existing receipt/audit and current two-party exact-set checks are mandatory.
Only final Ops CONFIRM after an already committed assigned-Courier confirmation
writes STATION_DELIVERY_RELEASE/items and moves the whole current holder set.
Courier confirm/partial scans never move custody. Commands remain OUTSIDE Flyway.

Genuine native/storage PostgreSQL2PASS/0skip/source unchanged: fresh genuine
Booking→two physical Receiving legs→actual assignment→two-sided exact2Parcel
release, current holder versions5→6, one typed movement/two items, no fakeTrip or
Delivered/POD. Missing/partial set, foreign Courier, wrong barcode, duplicate scan,
missing Courier confirm and false manual attestation deny. Same-key replay leaves
all records unchanged; a changed body conflicts. Injected mandatory audit failure
and a forced after-write exception roll back all movement/holder/evidence/receipt
effects. Two independent finalization transactions produce exactly one success.
Original Booking/Pricing/financial UNPAID, Intake provenance, Manifest/Trip and
assignment records remain immutable. All prior case identities remain mandatory;
new owning case `stationDeliveryReleaseUsesNativeTwoPartyExactSetAndPreservesReceipts`
is also mandatory (expected PG1923+5allowed/IG557; H21249+17 unchanged, not fullCI).

Storage preservation includes the intentionally extended original Courier-key
unique index: exact logical index/keys, old four operations plus the two release
operations, owner and ACL retained. All other old OIDs/ACL/owners/history and
original Handover/Receiving branches remain. Initial command CASE syntax ERROR
and the old index-OID expectation FAIL are retained; only the syntax and the exact
metadata comparison for the approved index replacement changed. No assertion on
old business behavior, ACL, checksums or original key uniqueness was removed.

Native token verification and scan/manual observations in this test are explicit
component fixtures, not actual HTTP/Camera/Mobile/shared-target acceptance. The
JDBC pending writer must still orchestrate original Orders/terminal/labels and
retain expected NEW state/current authority privately through commit. Completed
read/reload, active HTTP/Ops panel/native integration, full final CI, legal merge
and postmerge remain pending. No target/grant/flag/window or Production authority
was activated. This is a scoped SQL producer output, not full SOURCE/PRODUCER_READY
for the end-user Release workflow or parent task DONE.


## Completed movement read/reload and exact ABI authority

`native-detail.sql` (after native-command) supplies the private pending/completed
read projection used by both existing approved read entrypoints. Pending reads
retain the current Station-held before-snapshot; completed reads instead verify
the actual original typed movement, whole current Courier-held set and genuine
two-party receipt/audit. No old held proof survives the intentional move. Both
sides reload the same real movement/whole immutable assignment, with canConfirm
false; no fake Station-held page is returned after release. Raw credential/grant
metadata stays private. The original Courier confirmation's earlier receipt is
still the original waiting result on replay, not authority for a later action.

Clean affected PostgreSQL3PASS/0skip/source+HEAD/index unchanged verifies the
original assignment/reassign/revoke/race/expiry regression, actual two-party SQL
release plus both completed reloads, and private storage/ACL preservation. Exactly
FOUR runtime EXECUTEs/13owner functions, PUBLIC denied on all13 and private helpers
unavailable to Runtime; all owners/fixed search_path checked. Audit-failure test
now verifies the actual injected constraint; old movement/items/receipts/audit,
terminal revisions and operational source events remain unchanged. Custody guard
also requires the Courier confirmation to be from an already committed transaction.

Complete source/test assembly order: private-storage→native-read→custody-extension
→native-command→native-detail, after the accepted IAM permission fragment and V72.
These fragments are interdependent, OUTSIDE Flyway and not a shared-target release.
Write-owned JDBC/private beforeCommit proof, active HTTP/OpsWeb/native integration,
final required CI/legal merge/postmerge remain pending. No named target changed.


## JDBC/native HTTP source continuation

`JdbcStationDeliveryRelease` now joins the original native RC transaction,
ConnectionHolder/physical Connection/thread/synchronization and live policy. It
uses ONLY the four accepted closed SQL functions. Public View/Pending capabilities
expire with their callback. Private beforeCommit re-reads native admission/source
and the expected NEW workspace/movement after its own write; no old held view or
expired public Orders/assignment callback is retained. Whole immutable assignment
and physical page projection, original-key replay and unknown/foreign source fail
closed. `StationDeliveryReleaseCommands` retains the original public Orders routing,
restriction/terminal and full immutable-label/assignment pipeline.

`StationDeliveryReleaseConfiguration` is default OFF; requested ON requires the
accepted release/assignment/current-source/restriction policies, same LOCAL/TEST
environment and SANDBOX rollout, rejecting Production profiles. Live gate loss is
rechecked. Workflow registration and `StationDeliveryReleaseHttp` implement the
six agreed native GET/scans/confirm paths with separate original Ops/Courier
admission. Closed64KiB bodies, duplicate/trailing/unknown fields, strong numeric
If-Match, unambiguous original Idempotency-Key, no-store/ETag and finite error
codes are enforced. No new recovery endpoint or actor/session input was added.
These are implemented source endpoints, NOT a shared runtime activation claim.

Separate compatible verification: focused51JavaPASS/0skip (24architecture,
18existingcontract/workflow and9newpolicy/wire cases); all relevant behavioral
file hashes match. Genuine current JDBC/workflow PostgreSQL1PASS/0skip/source
unchanged after actual freshBooking/twoReceivinglegs/nativeassignment. It exercises
both original native audiences, full2Parcel Orders/terminal/labels checks,
unavailable terminal denying a write, foreign/escaped resource denial, policy loss
after public callback before private commit, stale reference, partial/missing
Courier denial, original-key replay, audit-failure and after-write rollback,
concurrent finalization one success and both actual completed movement reloads.
Original historical movements/receipts/audit/operational events, terminal revisions,
Booking/Pricing/UNPAID/Intake/Manifest/assignment remain unchanged. Token verifier
and manual scan/check observations remain component inputs, not real Camera UAT.
Prior native SQL3PG and earlier77composed proofs remain separately bound, not
combined into a fabricated single run or substituted for final CI/runtime.

Web IAM gap found and fixed within the approved two codes: Workforce parser now
accepts DELIVERY_RELEASE (Ops only) and DELIVERY_LOAD_CONFIRM (Courier only).
Existing SYSTEM/finite-Site transport and server authority are unchanged. Six
affected Web units/customer build PASS. Ten affected exact source/catalog guards
PASS; new mandatory catalogs1258+17H2/1933+5PG/IG558 are expected inventories,
not fullCI results. Every old case remains mandatory and V72 is byte-exact owning19499.

Remaining: Ops Release panel, genuine native HTTPS/device acceptance/fresh Business
Release coverage, required final exact-head six CI checks, complete coordinated
forward migration, legal merge/postmerge and same-target integrated acceptance.
All SQL remains outside Flyway at this checkpoint; no shared schema/actor/grant/
flag/window/Production action occurred. Full task remains IN_PROGRESS/SYNC_PENDING.


Fresh Business source/component continuation: the existing genuine Business
Booking/two-leg fixture now exercises the SAME native JDBC release/Orders/terminal/
labels pipeline as Personal, with no second implementation. Business1PGPASS/0skip/
source unchanged. It retains the complete two-party/unknown-source/private-commit/
replay/audit-failure/rollback/race/completed-reload assertions. All actual tables
in Orders/Pricing/Finance/Merchant are digest-compared before/after, including
Business quote/contract/organization/obligation records; all remain unchanged.
The first run hit an observer-only private Network audit SELECT denial, preserved
as fe379ERROR. Observer now adopts each table's EXISTING NOLOGIN owner through
the existing migration test connection; no new role, membership, ACL or Runtime
privilege. No application logic, business assertion or table was skipped.

Mandatory catalog now1258+17H2/1934+5PG/IG559, expected not fullCI results. Personal
and Business are separately qualified disposable component cohorts, NOT a stitched
same-target Web/Mobile E2E. Current bounded Backend source has all4SQL/sixnativeHTTP/
write-owned JDBC and defaultOFF policy; Ops panel/canonicalV73/finalCI/legalmerge/
postmerge and genuine same-target native acceptance remain pending. Both named
targets stay untouched/closed. Task remains IN_PROGRESS/SYNC_PENDING.

#### OPS-07.a current-leg REASSIGN regression — 2026-12-06

Nam genuine19443e31 reported403/rolled-back assignment. The original mandatory
Planning fixture used the legacy constructor and missed the current-leg branch.
Retain CREATE assertions and wire the actual producer for REASSIGN: 776ed49
reproduces AUTHORITY_REQUIRED at JdbcLinehaulPlanning.beforeCommit; first
fixture-only failure0ed63 remains retained. Scoped pre-write ReassignmentView
closes before mutation; ordinary DETAIL and native/private post-write guards
remain. Expanded same mandatory case covers proof lifetime/resource/thread,
changed source, replay, stale/revoked/expiry and audit/postwrite rollback.
Qualified evidence: planning-reassignment-currentness-qualified-safe.json;
source inventory: planning-currentness-source-inventory-safe.json. Both are
private existing checkpoint artifacts. All mandatory case IDs and69 SQL files
unchanged; no target/IAM/schema/HTTP delta. See OPS-07.a for actual scoped totals
and remaining exact-head CI/shared runtime/merge/postmerge. Old acceptance and
all physical cohorts/volumes are preserved, no full M3/M4 readiness inferred.


### CUS-05.e Orders retained completion source — 2026-12-06

[Bounded policy and implementation](../../specs/006-order-shipment-parcel-contract/design.md#courier-completion-sourcetest-increment--06122026)
→ [native DTO contract](../../specs/015-lastmile-attempt-pod/design.md#bounded-non-cod-native-completion-abi--06122026)
→ CourierDeliveryCompletions/CompletedDeliveryOccurrences/JdbcCompletedDeliveryOccurrences.
Normally consumes119/1ae and123/7cc; no duplicated Reassignment change or SQL.
Twelve synthetic H2 metadata/decoder cases PASS, no skips;44 unchanged affected
Station reader/architecture cases PASS. Both H2/PostgreSQL report catalogs add
exactly12 identities, zero old identity removed (1224/1879 discovered; allowed skips
are unchanged). Two decoder fixtures use explicitly test-only H2 advisory syntax,
not lock/currentness proof. New terminal decoder preserves NONE1 without new
storage and requires exact retained provenance for DELIVERED2. Historical absence
stays UNAVAILABLE. No bean/endpoint/storage/writer/ACL/runtime window activation.
Real released source, genuine photo/storage/AV, commit-safe writer/races, PostgreSQL
fresh/upgrade/ACL, Native/same-target/current-head CI/merge/postmerge remain; no
SOURCE_READY/PRODUCER_READY, full CUS05 or M4 acceptance from these fixtures.


#### CUS-05.e current private consumer and all-Parcel summary

The next increment normally follows136/eae8ddc: actual CustomerDeliveryTracking
joins current Personal/Business owning reads and indexed DELIVERY_COMPLETED_1.
Eight new contract fixtures PASS; final affected batch50PASS =8consumer+12reader+
6unchanged Linehaul+24architecture.20Station reader cases are unchanged and their
previous scoped PASS is retained. No fixture is counted as genuine Delivery.
Exact all-Parcel set, foreign/currentness denial, bounded101Parcel paging and
last actual committed Parcel event anchoring are verified; no aggregate event,
Public/Notice activation or source-position/Operational/POD leakage. Required
H2/PostgreSQL catalogs now1232/1887 discovered (+20vs119/1ae), architecture24;
zero old case/allowed skip removed. [Canonical composition](../../specs/009-tracking-event-core-public-lookup/design.md#retained-delivery-composition--06122026)
records remaining genuine producer/PG/Native/runtime/CI/integration limitations.


The local174-method report-guard run retained two expected-total subtest failures
(+12 after the first metadata increment) and one missing sparse browser fixture.
Only the two totals are updated for all20 new cases: H21215PASS+17allowed skips,
PostgreSQL1882PASS+5allowed skips; old case and skip sets are unchanged. The browser
fixture is restored by sparse checkout, not changed. All three affected guard
methods now PASS; the174-method whole run is not retrospectively relabeled GREEN.
Actual final-head automatic CI guard remains the required independent result.

## CUR03 consumer composition ? 2026-12-06

Triet PR135 normally consumes owning PR134/014907fb (cc13 JDBC/native HTTP,
b3c9 Business and Ops panel); functional source60d94ca1 contains9b89f9db's
three default-OFF Release env/property/Compose mappings and four exact V72
migration inventory assertion corrections. Six native endpoints/four owning SQL
functions/one writer are retained. Native still uses the three agreed Courier
paths and original POST recovery; Ops panel uses the existing assignment route.
Neither copied immutable assignment custodyVersion nor Courier confirmation is
new possession or Delivered authority. Owning private commit guards retain the
expected NEW holder/movement on the original resource/connection/thread.

Integrated56Java/PG PASS/0failure/0error/0skip =51Java/architecture +5actual PG
cases906.4s: two preserved V72 upgrade cases and genuine Personal/Business
Booking/twolegs/native assignment/two-sided release, including replay, unknown
source, auditfailure/rollback/race and actual holder5->6/one movement. Local
2upgradeRED (19vs20,23vs24) is retained before correction; the separate old db161
CI135 artifact remains1899PASS/3ASSERTION_FAIL/5allowed. Foundation's exact V72
list is statically verified against all69 canonical files; its environment-bound
runtime still requires final CI. No ACL/checksum assertion was removed and
V71/V72 bytes are unchanged. Seven exact current XML files, five lifecycle stages,
successful daemon plus three owned resources ABSENT and BOM-aware registered/
URI credential audit PASS are private under cur03-release-final-green-c2483dda.
All1049 captured backend/config inputs remain byte-identical through completion.

Web14units/10browserfixtures/lint/typecheck/customerbuild PASS; visual1280/390,
full201 and owned-nonce server cleanup verified. Mobile remains byte-identical
to db161; its56Jest/lint/typecheck/Hermes618 evidence is reused. These are scoped
source/component results with explicit token/scan and intercepted UI fixtures,
not a stitched genuine shared-target E2E. Twelve union guards PASS; expected
catalog1258+17H2/1934+5PG/IG559 is an inventory, not a fullCI result.

Readiness is SOURCE_READY / ACK_INTEGRATED_SCOPED_SOURCE. CanonicalV73,
exact-head sixCI, target authority/readiness, genuine Web+Mobile/camera/API/PG,
legal merge/postmerge remain pending. Both named windows stay closed; no target
schema/grant/flag/window, terminal/POD or invented custody was produced. CUR04's
newly approved three-Orders-table/terminal/oneCourier-permission SOURCE/TEST
delta is coordinated separately in PR132 comment7456650645; its actual writer/
event source remains next. No parent/milestone DONE is claimed.

#### OPS-07.a current-leg REASSIGN regression — 2026-12-06

Nam genuine19443e31 reported403/rolled-back assignment. The original mandatory
Planning fixture used the legacy constructor and missed the current-leg branch.
Retain CREATE assertions and wire the actual producer for REASSIGN: 776ed49
reproduces AUTHORITY_REQUIRED at JdbcLinehaulPlanning.beforeCommit; first
fixture-only failure0ed63 remains retained. Scoped pre-write ReassignmentView
closes before mutation; ordinary DETAIL and native/private post-write guards
remain. Expanded same mandatory case covers proof lifetime/resource/thread,
changed source, replay, stale/revoked/expiry and audit/postwrite rollback.
Qualified evidence: planning-reassignment-currentness-qualified-safe.json;
source inventory: planning-currentness-source-inventory-safe.json. Both are
private existing checkpoint artifacts. All mandatory case IDs and69 SQL files
unchanged; no target/IAM/schema/HTTP delta. See OPS-07.a for actual scoped totals
and remaining exact-head CI/shared runtime/merge/postmerge. Old acceptance and
all physical cohorts/volumes are preserved, no full M3/M4 readiness inferred.


### CUS-05.e Orders retained completion source — 2026-12-06

[Bounded policy and implementation](../../specs/006-order-shipment-parcel-contract/design.md#courier-completion-sourcetest-increment--06122026)
→ [native DTO contract](../../specs/015-lastmile-attempt-pod/design.md#bounded-non-cod-native-completion-abi--06122026)
→ CourierDeliveryCompletions/CompletedDeliveryOccurrences/JdbcCompletedDeliveryOccurrences.
Normally consumes119/1ae and123/7cc; no duplicated Reassignment change or SQL.
Twelve synthetic H2 metadata/decoder cases PASS, no skips;44 unchanged affected
Station reader/architecture cases PASS. Both H2/PostgreSQL report catalogs add
exactly12 identities, zero old identity removed (1224/1879 discovered; allowed skips
are unchanged). Two decoder fixtures use explicitly test-only H2 advisory syntax,
not lock/currentness proof. New terminal decoder preserves NONE1 without new
storage and requires exact retained provenance for DELIVERED2. Historical absence
stays UNAVAILABLE. No bean/endpoint/storage/writer/ACL/runtime window activation.
Real released source, genuine photo/storage/AV, commit-safe writer/races, PostgreSQL
fresh/upgrade/ACL, Native/same-target/current-head CI/merge/postmerge remain; no
SOURCE_READY/PRODUCER_READY, full CUS05 or M4 acceptance from these fixtures.


#### Current released-Parcel proof — 2026-12-06

PR1327457076688/7457118859/7456650645 fixes the issuer ABI and selects the approved
three Orders tables SELECT+INSERT/INVOKER path. Hoang extends the existing Courier
reader with closed RELEASED mode, reusing13private functions/fourRuntime signatures.
Current SITE_READ+DELIVERY_ASSIGNMENT_READ+DELIVERY_CONFIRM is independent of prior
LOAD_CONFIRM. Native same RC holder/Connection/thread, complete current assignment,
actual release movement/items/current COURIER holders, original two-party receipt
and audit remain privately checked through commit; public proof expires normally.
No terminal NONE capture, new Dispatch table privilege, Runtime EXECUTE or target.

55Java/architecture/API/configPASS, separately2storage/IAM PASS and2genuine fresh
Personal+Business release/proofPGPASS; first de56 revoked-session fixture failure
and317 wrong-thread error-classification failure retained. Genuine reauthentication
corrects fixture; cross-thread now fails AUTHORITY_REQUIRED before unrelated TX
lookup, covered by one added public API unit and both PG reruns. Runtime/physical
security checks never removed.14Webunit/lint/10focusedguardsPASS. Full report guard
remains live at initial publication, final requiredCI/shared native/AV/POD acceptance
are not inferred. Proof: released-delivery-proof-qualified-safe.json in checkpoint.
No Delivered/POD fact or invented recipient custody from this physical read.



OPS-09.b canonical V73 (2026-12-06): exact accepted release components promoted to forward Flyway migration; historical69SQL unchanged; separate genuine PG1fresh/upgrade+2Courier/Merchant+2latestCandidate/release proof PASS0skip,23sourceguards and CustomerbuildPASS. Qualified source/evidence and remaining same-target/CI/merge DoD: [release contract](../../contracts/station-delivery-release/README.md#canonical-v73-forward-migration-qualification-2026-12-06). No target/schema/grant/window activation.


Platform support for OPS-09.b/CUR-04: [dedicated POD exact-object retention](../../contracts/station-delivery-release/README.md#dedicated-pod-exact-object-retention-primitive-2026-12-06), approved132/e485 source/test policy, 24regression PASS0skip and3guards. Existing feature stores remain unable to purge; actual owning due issuer/runtime processor/AV/acceptance pending. No target/window action.

### Orders native ABI feedback and released source integration

Normal fb940 source union retains both119/1ae and the peer's equivalent813cdf
Reassignment commits, all4functional/test blobs identical.63focused consumer/
Released/labels/config/architecture cases PASS0skip before ABI refinement. Two
new receipt/real JSON response tests PASS, with12metadata+8Customer cases alsoPASS
on the corrected ABI. Native operation IDs are distinct server UUIDs; one stable
podId spans reservation/evidence/attempt; internal original-reservation discovery
closes before the fresh write transaction. Guarded server object and opaque actual
inspection are kept out of Native DTOs. [Exact contract and limitations](../../specs/015-lastmile-attempt-pod/design.md#native-adapter-corrections-after-eae8-abi-feedback).
Current union inventory1301H2/1965PG discovered with17/5allowed skips,0removed
parent case. No table/ACL/flag/window/target mutation or genuine POD acceptance.
Three-table writer/forward assembly, actual Platform inspection/retention, PG races,
full requiredCI and named same-target Native/HTTPS/PG acceptance remain required.


### Orders Delivery persistence SOURCE/TEST continuation

CanonicalV73/5f289938 normally integrated (no named target apply). Exact new
three-table SQL assembly and unregistered JdbcCourierDeliveryCompletions implement
original lookup, reserve/replay, committed short object permit, opaque-inspection
acceptance and atomic attempt+terminal append. [Boundaries and actual tests](../../specs/006-order-shipment-parcel-contract/design.md#three-table-storage-and-jdbc-source-continuation).
One actual scopedPG storage/ACL case PASS17.219s/0skip; source1072unchanged,
selected five-stage/credential/owned-resource absence auditPASS. Class-init RED
is retained and not called a product failure. Final48Java admission/API/reader/
Customer/architecturePASS, positive writer/realAV/Native tests remain unfinished.
Inventory now1303H2/1968PG with17/5allowed skips, Identity560; all parent methods
retained. No canonicalV74/fullsuite/runtime/producer-ready/DONE claim.


Platform/CUR-04 support: [opaque POD inspection/defaultOFF wiring](../../contracts/station-delivery-release/README.md#opaque-pod-inspection-and-default-off-wiring-2026-12-06), corrected Nam9e1 original permit bridge,57scopedJavaPASS0skip/3guards; actual ClamAV/native/writer/due processor/shared acceptance remain. No target/authority activation.

DEV-01.b/PR135 pre-report H2 support06/12: exact44 H2 job146076116889, artifact15987007048 digest7c47183d1ee2f27cd230e9506ae656c85397a96290bcf5c70433901e905ae346 confirms0cases, old failure root cause UNCLASSIFIED. Bounded private maven.log reader supplies closed pre-report build-phase/error/transport marker vocabulary only, no messages/URLs/coordinates/PII. Unknown stays unknown; observed markers are not root-cause or retry authority. Existing four CLI records/exit/tests/skip/ACL/workflow/cache/timeouts/trust remain.51classifier/privacy tests PASS including5new meaningful pre-report cases. Final consumer source/CI remains, no blind rerun.


Platform POD crash-orphan remediation: [dedicated staging recovery](../../contracts/station-delivery-release/README.md#dedicated-pod-crash-staging-recovery-and-orphan-correction). Actual child-JVM crash RED left49KiB random orphan despite falseABSENT. Original server-UUID-derived private stage/exclusive lock/exact-prefix resume and due cleanup implemented only in dedicated POD path;64unit/port/storage/architecturePASS0skip+3guards,2actual crash recovery/purgeGREEN,4mandatory IDs additive. Initial Windows hardlinkFAIL preserved/fixed. No API/schema/IAM/provider/RuntimeEXECUTE/target delta; genuine due issuer/native/POD acceptance remains.

### CUS-05.e genuine released-cohort JDBC component continuation

Actual Personal upstream Browser→two-leg Receiving→Assignment→two-party Release
then Orders reserve/lookup/opaque fixture acceptance/terminal2/retained event/
replay/rollback PASS1PG273.524s,1591inputs unchanged and selected cleanup/privacy
PASS. First reader-outside-original-TX helper RED retained; guard unchanged.
Union Platform134/725 application88d consumed normally,60Java/0skip. Business
concurrent same-key case PASS1PG273.803s, same production/DDL inputs,1591 frozen
inputs unchanged and selected five-stage/credential/resourceabsence auditPASS. [Current scope and exclusions](../../specs/006-order-shipment-parcel-contract/design.md#genuine-released-cohort-writer-component-verification--2026-12-06).
This is SOURCE/TEST component evidence, not actual AV/camera/POD/shared runtime
or canonicalV74/fullCI/merge/DoD. No named target/window/grant action. All old
source/test identities preserved; new totals1315H2/1982PG include17/5allowed.


Orders CUS-05.e default-off wiring:30affected JavaPASS0skip (4new configuration,
2admission,24architecture), actual isolated Spring single public beans/zeroDB
interactions; independent retained reads and owning writes under original accepted
POD policy. [Scope](../../specs/006-order-shipment-parcel-contract/design.md#default-off-orders-completion-port-wiring--2026-12-06).
Existing provider/DDL PG inputs unchanged, no target/window or fullDoD claim.

Platform POD crash-orphan remediation: [dedicated staging recovery](../../contracts/station-delivery-release/README.md#dedicated-pod-crash-staging-recovery-and-orphan-correction). Actual child-JVM crash RED left49KiB random orphan despite falseABSENT. Original server-UUID-derived private stage/exclusive lock/exact-prefix resume and due cleanup implemented only in dedicated POD path;64unit/port/storage/architecturePASS0skip+3guards,2actual crash recovery/purgeGREEN,4mandatory IDs additive. Initial Windows hardlinkFAIL preserved/fixed. No API/schema/IAM/provider/RuntimeEXECUTE/target delta; genuine due issuer/native/POD acceptance remains.


CUS-05.e consumer ACK for Platform0a5a crash-stage fix:44focusedJava/8suites
PASS0skip+2unionguards, source scopes retained, four case IDs additive. Generic
stores and owning Orders writer/SQL unchanged. [Evidence/limits](../../specs/006-order-shipment-parcel-contract/design.md#platform-crash-stage-correction-consumption--2026-12-06).
Not an independent actual AV/crash/device/shared-target certification or DoD.


Platform/CUR-04 consumer integration06/12: [actual Orders JDBC plus real private POD inspection](../../contracts/station-delivery-release/README.md#actual-orders-jdbc-plus-real-private-pod-inspection-consumer-verification). Namdd6 consumed normally;17focusedJava+3guardsPASS; separate selected3PG and actualAV/private-bytes2PG PASS, source/lifecycle/privacy/cleanup qualified. Synthetic photo/attestation, no Native/shared-UAT/finalDoD. Both windows closed; owning due/V74 and Native integration remain.


CUS-05.e bounded expiry source:11new required cases additive;36focused Java plus
3synthetic SQL PASS,2guards; actual Personal fresh-native-reservation→DB due lease
→existing private-store purge selectedPG1PASS281.465s/1600unchanged inputs and
selected lifecycle/credentials/resourceabsence auditPASS. Accepted/sibling files
and all domain/history digests preserved; Business case PASS1PG281.172s with
1601inputs unchanged and selected lifecycle/credential/resourceabsence auditPASS. [Exact source and
boundaries](../../specs/006-order-shipment-parcel-contract/design.md#authoritative-pod-expiry-source-and-bounded-processor--2026-12-06).
No schema/ACL/role/scheduler/HTTP/target delta, no realAV/camera/fullM4 acceptance.


Platform/CUR-04 consumer integration06/12: [actual Orders JDBC plus real private POD inspection](../../contracts/station-delivery-release/README.md#actual-orders-jdbc-plus-real-private-pod-inspection-consumer-verification). Namdd6 consumed normally;17focusedJava+3guardsPASS; separate selected3PG and actualAV/private-bytes2PG PASS, source/lifecycle/privacy/cleanup qualified. Synthetic photo/attestation, no Native/shared-UAT/finalDoD. Both windows closed; owning due/V74 and Native integration remain.


CUS-05.e canonical V74: [exact storage/permission composition and current proof](../../specs/006-order-shipment-parcel-contract/design.md#canonical-v74-storage-integration--06122026).
70 old SQL files unchanged; fresh/upgrade storage1PG PASS23.539s, genuine Personal
populatedV73→V74 then completion/expiry PASS264.904s and separate BusinessfreshV74
PASS271.039s; four affected consumers PASS. One historical CRLF/LF comparison RED
retained; exact-normalization rerun1PASS,19affected Identity upgrades+3foundation
casesPASS (23/23,0skip),1602inputs unchanged and all recorded lifecycle/privacy/
owned-resource cleanupPASS. No source IDs,
assertions, target authority or fullDoD claim removed; selected lifecycle/privacy/
owned-resource cleanup PASS. Canonical scoped regression qualified; finalCI/native/shared acceptance
remain. Synchronization pending normal merge; both target windows CLOSED.


CUS-05.e private Delivery HTTP/UX: [source binding and scoped verification](../../specs/009-tracking-event-core-public-lookup/design.md#private-delivery-http-and-customer-presentation--06122026).
Explicit Delivery selection reuses existing private GET and current owner/org
admission; original Linehaul schemas/menus preserved.52focusedJavaPASS0skip,
16Webunit+16browserfixtures/typecheck/lint/buildPASS, genuine V74 HTTPS-host
preflight1PGPASS32.832s/1612frozen inputs/selected cleanup/privacy auditPASS.
Actual completed P/B Customer HTTPS reads PASS2/2 (Personal264.987s, Business276.008s),
1627inputs including builtWeb unchanged; genuine login/paging/allowlist/source
deactivation/logout-revocation checked and selected lifecycle/privacy/resources
auditPASS. Synthetic inspection/photo/attestation, not fullPOD/sharedUAT.
No new endpoint/permission/ACL or named target activation; source flags defaultOFF.

PR136/f9 H2 CI RCA: exact run47668606111/job146146938850, artifact15996471201
SHA256e1f06563643865bf08814f193d39fcfe5e53202fea1d880c2242c9fe7f4e4ccd.
All1334identities present/17allowed skips,1315PASS/2ERROR in both original Booking
proof methods. Fixture mocked NONE but omitted getLong(2), yielding revision0;
production correctly requires original NONE1 and failed closed. Local2ERROR
reproduced. Fixture now supplies revision1; added0/2-negative commit-currentness
case, production decoder/guards unchanged.55affectedJavaPASS0skip, source1612inputs
unchanged. Current catalog1340H2/2007PG adds6mandatory cases, no old ID/skip removed.
Exact two-file fix4b7f202a is published on136; production/V74 bytes unchanged.
Current-head CI is still required; no remote recovery or merge is inferred.


CUS-05.f Public Delivery: [closed projection/source binding](../../specs/009-tracking-event-core-public-lookup/design.md#public-delivery-projection-20261206) adds optional PUBLIC_TRACKING_4 to the existing opaque-reference lookup. Every immutable Parcel must have retained success before whole-Delivery summary; final persisted event/time is the anchor. Existing Public/private schemas, auth, source facts and SQL remain unchanged.77affectedJava/13reportguards/30Webunits/28presentationfixtures PASS; storage/HTTPS preflight1PGPASS with selected owned-resource/privacy audit. Corrected genuine P/B same-record Customer/PublicHTTPS2PASS0skip545.139s,1630inputs unchanged and selected cleanup/privacy auditPASS; retained initial2BOOT failures were closed-host canonical Network prerequisites, not a product guard change. Synthetic photo/inspection/attestation remain scoped. Current CI/legalmerge/postmerge/Native/Notice/sharedM4 are not implied.




Hoang consumer07/12: [canonicalV74/due/Tracking source integration](../../contracts/station-delivery-release/README.md#canonical-v74-due-source-and-tracking-integration-on-7-december), Nam a5 exact application/Web/SQL retained;53focused consumerJava/0skip+3guardsPASS. ActualAV/same-root/JDBC+HTTPS+due batch LIVE, no terminal/genuineNative/sharedUAT/DoD claim. Native b2f is next owning integration; both windows CLOSED.

### CUR-04 native completion registration - 2026-12-07

Actual four-route CourierDeliveryCompletionHttp and public-port
CourierDeliveryCompletionCommands consume PR136/e935 and PR134/1111.17mandatory
new cases prove closed wire/native phase boundaries, Orders-before-Dispatch proof,
original resource/thread/lifetime and isolated defaultOFF single-bean registration;
24architecture cases PASS.41scoped tests0skip; owning upstream74Java and Mobile74
are separately qualified at540ada0c. Same-target real camera/AV/POD and finalCI/
legalmerge/postmerge remain required; no source-only producer-ready/fullDoD claim.


CUS-05.e actual native Workflow consumer: [source/evidence](../../specs/006-order-shipment-parcel-contract/design.md#native-workflow-consumer-20261207), normal132/b2f source union;94Java/14suitesPASS0skip/14inventoryguardsPASS. Existing genuine fresh P/B upstream→real ReleasedDeliveryAssignments→actual completion Workflow/JDBC→current Customer/PublicHTTPS2PGPASS0skip552.088s,1635inputs unchanged/selected lifecycle/privacy/exact-owned-resource cleanupPASS. Original replay/race/rollback/expiry/custody/price/UNPAID assertions retained; no fixture photo/admission transformed into camera/NativeHTTP/sharedM4 proof. Both-parent1365H2/2032PG catalog preserved,17/5oldallowedskips. Exacta5CIguard269/one stale2vs3secondarycardinality failure beforeMaven; actualsource has3mandatory Booking-proof tests. Minimal fixturecount3 qualified by exactfull269Linux guardcommandPASS0skip113.621s,1704sourceinputs unchanged and exact-owned-container absence verified; interruptedWindowslog retained as incomplete, not PASS. No runtime/SQL/security/workflow change; new hostedCI still required.

### CUR-04 mounted producer consumer - 2026-12-07

Native Home full assignment/selected Parcel mounts actual camera/POD detail,
preview/upload and separate explicit delivery. Dedicated bounded original-intent
journal/private UUID cache survive remount/service restart and protect late auth
scope/results; only actual server DTOs establish accepted/DELIVERED facts.
Final91Mobile/12suites PASS0skip/lint/typecheck/Hermes643 PASS;17new recovery/file/UI
cases retain prior74. Full90oldAuth2failures and newpanel diagnostics retained;
no timeout relaxation or claimed hardware/target/AV acceptance. Source-only gaps
and exact CI269 inherited count correction are in courier-delivery contract.


Hoang07/12 [genuine Native workflow consumer](../../contracts/station-delivery-release/README.md#genuine-native-workflow-consumer-and-affected-personal-retest-on-7-december): original issued admission/released proof→production Commands→realClamAV/private bytes→JDBC/CustomerPublicHTTPS/due, Business1PASS366.065s +affected Personal1PASS340.259s with explicit compatible inputs. Original pre-stage SortingRED preserved; same deadline/boundary/rollback assertions. Prior canonical3PG and Mobile91/export remain scoped. Scanner19f/222 cleaned;0volume/sharedtarget actions. Camera/actualNativeHTTP/sharedM4/fullDoD remain.

CUS-05.f Public Delivery: [closed projection/source binding](../../specs/009-tracking-event-core-public-lookup/design.md#public-delivery-projection-20261206) adds optional PUBLIC_TRACKING_4 to the existing opaque-reference lookup. Every immutable Parcel must have retained success before whole-Delivery summary; final persisted event/time is the anchor. Existing Public/private schemas, auth, source facts and SQL remain unchanged.77affectedJava/13reportguards/30Webunits/28presentationfixtures PASS; storage/HTTPS preflight1PGPASS with selected owned-resource/privacy audit. Corrected genuine P/B same-record Customer/PublicHTTPS2PASS0skip545.139s,1630inputs unchanged and selected cleanup/privacy auditPASS; retained initial2BOOT failures were closed-host canonical Network prerequisites, not a product guard change. Synthetic photo/inspection/attestation remain scoped. Current CI/legalmerge/postmerge/Native/Notice/sharedM4 are not implied.


### CUR-01 P0 credential origin isolation

Responds to Nam132/7468991993 and Hoang independent actual-source2RED: global
legacy credential must never be forwarded to another origin. Shared courierOrigin,
Native client metadata, scoped closed OS credential envelope, keyed App subtree,
serialized per-origin storage and lifecycle epoch guards implement the boundary.
Nine additive actual client/manager/OS-adapter fixture tests; full107Mobile/13suites
PASS0skip, lint/typecheck/Hermes PASS. Initial104/105PASS retained: legitimate
storage-write failure classification was restored without weakening stale-result
checks. No server/schema/IAM/target authority change or hardware acceptance claim.
Independent peer replay, exact-head CI and full M0-M4 acceptance remain required.

Hoang07/12 [Mobile25 replacement consumer98](../../contracts/station-delivery-release/README.md#replacement-recovery-mobile98-consumer-verification-on-7-december):98actual cases/12exact suites/0skip, lint/typecheck, Android643modules/1805935bytes,3parentguards+correctedsourcepredicatePASS. Native25 source exact, Backend/test inputs unchanged109; compatible P/B NativeCommands/realAV/due/HTTPS proofs reused. No physical target/window/hardware/UAT/fullDoD.

CUR-04/CUS-05.e native consumer25bdd: all11Mobile changed paths consumed normally,
98/98 tests in all12suites PASS0skip14.350s plus lint/typecheck,117inputs frozen.
Production Backend/V74 identical to the qualified actual Workflow/PB2PG source;
no redundant PG or Hermes export, no named-target action or fullDoD inference.

CUS-05.f Delivery Notice: [existing retained source/inbox composition](../../specs/028-notifications-analytics-sla/design.md#retained-completed-delivery-notices), owning whole immutable Parcel binding and real final-event anchor; same Identity/initial-Owner/read admission, independent default-off flag and separate commit-after-effect replay cursor.59focusedJava/9suitesPASS0skip;9mandatory IDs added/0removed. New fixture restub RED retained; actual P/B PG/HTTPS and current CI/integration remain pending. No schema/ACL/recipient/Production delta or named-target action.

CUS-05.f corrected Delivery Notice qualification:59Java/9suites and full269Linux guardsPASS0skip; actual P/B2PGPASS0skip Business355.673s/Personal309.775s,2186inputs frozen. Existing genuine upstream and production Commands -> retained whole-Parcel final event -> Identity/current initial-Owner -> one V63 notice -> actual Customer HTTPS inbox/read/unread/replay/source-off -> PG readback. Original10sec Business timeout retained; duplicate nested probes removed while actual source/policy before/after and all physical/binding/current recipient checks remain. Selected five-stage/privacy/exact-owned-resource cleanupPASS; no named-target/ACL/schema/recipient delta. Component fixture boundaries, Native/sharedM4/currentCI/legalmerge/postmerge remain explicit in the canonical design.

Hoang [Notice13a consumer and passive503 observation](../../contracts/station-delivery-release/README.md#delivery-notice-consumer-and-passive-business-tracking-diagnostics): normal05fc/59Java+Personal PASS; Business first TrackingGET503 RED retained, affected Business diagnostic1PASS/NOT_REPRODUCED. No production fix/RCA or one61GREEN/Native/sharedUAT/fullDoD inference; original assertions/deadlines/currentness and four inventory guards retained.



Nam source integration of Hoang3b released-cohort hook: normal parent union,
production Backend/Web/Mobile/V74 zero delta from13a,41Java/5suitesPASS0skip with
1096inputs frozen and4source/count guardsPASS3.971s. Retains genuine Notice P/B2PG
proof, default original-issuer consumer and both-parent replay/real-AV assertions;
actual owning NativeHTTPS callback remains Triet's next integration. No new runtime
acceptance or target authority is inferred from test-helper compilation.

CUS-05.e bounded retention schedule uses existing DB-issued due objects/private sink,
no new storage/authority. Source defaultsOFF; batch25, original-cursor retry,
restart replay, current policy and no-business-TX guard.40Java/5suitesPASS0skip,
1098inputs frozen, full269LinuxguardsPASS0skip118.880s/2174inputs frozen and owned
container removed.4mandatory cases added/0removed; existing owning DB-time/private
sink proofs reused for unchanged ports. No named-target activation/elapsed7day/
Native/sharedM4/fullDoD/currentCI/merge/postmerge claim.


CUS-05.e/f build qualification, 07/12: exact136/4159 Portable47690287894/job146210969584 failed during Docker dependency:go-offline with official Maven Central429 for Spring Boot parent4.1.1, before any product/runtime test. Original failure retained (log SHA256 fd0af73e63c2c17a857977658a78ba9c8bf8476139ffce66c259b2f6c4a5159c). Existing Docker COPY includes new app/backend/.mvn/maven.config: only Central transport4retries,15/30/45/60s fallback and60s maximum server Retry-After; upstream status policy/TLS/checksums/tests unchanged. Actual pinned Maven3.10.0/Resolver2.0.24 loopback qualification8/8 expected outcomes: old default exhausts, configured fourth-retry recovery, persistent429 exhausted,403 no retry, excessive Retry-After denied, advertised wait obeyed, default503 preserved and measured15s fallback. Actual Backend offline validate PASS; first PowerShell argument-splitting invocation error retained, corrected via literal argument array. No domain/SQL/workflow/target change, full feature/runtime evidence reused only within its original scope. New exact-head hosted CI/legalmerge/postmerge and genuine Native/sharedM4 remain mandatory. [Coordination](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7457740465).


CUS-05.e/f [same-record Customer browser qualification](../../specs/028-notifications-analytics-sla/design.md#delivery-customer-browser-20261207): production Commands/whole-Parcel source/current Notice -> actual built Customer UI/HTTPS/ownedPG, Personal c3 case317.916s and Business60de case372.654s separatelyPASS0skip; each actualbrowser1PASS,2192inputs unchanged/five-stage/credential/exact owned-resource cleanupPASS. Original API/replay/race/rollback/custody/UNPAID checks retained; real UI Delivery+Linehaul/Notice mark-read+reload/authorized link/anonymous Public privacy/private401/invalidlegacy lookup verified. Production+SQL+UI+fixture+browser fingerprints equal; only unrelated IdentityMigration history list differs. Original05fc Business503 remains RED/not reproduced, not causally fixed. Native/photo/Business-provisioning component boundaries and fullM4/currentCI/merge/postmerge gaps remain.

CI migration recovery60de3451: exact68 PG110m terminal has verified partial846PASS/1FAIL/1185unreported, not only a deadline problem. Exact unchanged IdentityMigrationTests.coldStartValidateAndRerunPreserveHistoryAndIdentityData RED5.136s proved69expected vs71actual versions, missing onlyV73/V74. Append those two canonical versions and retain all prior69/checksum/noop/account-data assertions; actual corrected cold/rerun4.259s +V2upgrade5.664s2PASS0skip,2192source inputs unchanged/owner cleanup+credential auditPASS;4inventoryguardsPASS2.645s. No main/SQL/ACL/assertion relaxation or old-headPASS substitution. Full3c artifact16004450666/digestca757f09 independently verifies1788PASS+5allowed/1793full IDs, IdentityGrant548cases79.528min/all suites84.956min. Current562retainsall548+14new; bounded job capacity is a separate measured Platform change, not permission to extend individual test/SQL/transaction deadlines. [Coordination](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7457740465).

Producer snapshot retained from7e04 (its pending observations below are historical):
OPS-09.b/DEV-01.b exact-head CI remediation07/12: historical134/68 PG110minute
cancellation retains partial846PASS/1stale-history FAIL and1185unreported IDs.
Normal support da4a consumes Nam60de V73/V74 explicit-history correction and
Customer browser harness; own RED→2PGGREEN/lifecycle/privacy/cleanup preserved.
Two-file9410 job-only110→150 capacity follows measured84.956+35.624min suite
projection, Nam independent baseline ACK and full269LinuxguardsPASS0skip; no test,
SQL/transaction deadline or inventory/skip policy changes. Both-parent inventories/
71SQL and4affected guardsPASS. No additional diagnostics framework. Personal
Customer same-record browser317.916s is producer evidence in its original scope;
Business browser/new exact-head CI/native/sharedM4/legalmerge/postmerge pending.
[Evidence and boundaries](../../contracts/station-delivery-release/README.md#exact-head-ci-capacity-and-migration-history-fixture-correction-on-7-december).
Subsequent Nam Business browser372.654s PASS is recorded above; this supersedes only the pending-browser observation, not CI/Native/sharedM4/merge/postmerge gates.

CUS-05.e/f [authenticated foreign-owner Customer qualification](../../specs/028-notifications-analytics-sla/design.md#delivery-customer-foreign-owner-20261207): actual paired execution6533ce7e on b8+S003blob56824cb4e3b0, Personal308.959s/Business370.914s2PGPASS0skip/Maven693.055s, two actual Customer browsersPASS,2192inputs unchanged/selected five-stage+credential+exact-resource absencePASS. Genuine second Customer enrollment/SMTP/login exercises wrong-owner Tracking/reference/notice404, Personal empty/unread0, cross-Business404, owner unread PG preservation and logout401. All original production Commands/current source/replay/rollback/race/custody/UNPAID checks retained. No new case IDs or production/SQL/IAM/API/recipient changes. Named windows CLOSED; NativeHTTPS/camera/realAV same-case/sharedM4/currentCI/merge/postmerge still required. Exact60de Portable47695976531/job146228924277 exhausted bounded official Central429 while resolving parent4.1.1 before tests (private log SHA256 ea956288dfe8ced36ef514bb2078844cd8f23fa11179acd6f45ad0ef7ecd49f1); retained as bootstrap failure, no product regression or blind rerun claimed. [Current handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/136#issuecomment-7464469800).

CUS-05.e/f [Business Notice-return regression](../../specs/028-notifications-analytics-sla/design.md#delivery-business-return-diagnostic-20261207): new actualc788/AV consumerRED retained (same URL, Delivery0vs2 after12s), cause unknown. Bounded private passive collector preserves original assertions/deadlines/TLS and logs no IDs/URLs/bodies/headers. Actual typecheck/lintPASS; owned component Business381.105s/1PG+1browserPASS0skip,2192inputs unchanged/selected lifecycle-privacy-owned-resource absencePASS. Return879ms/all5GET200/Delivery2rows and noalert; does not reproduce or causally fix the actualAV report. Corrective source selection awaits matching return evidence; no product patch or flaky label. Exact78 Portable artifact16009275539/c2019754 independently71SQLchecksums/cold+restart/23foundationbrowserPASS, separate from full Delivery/currentBackendCI/sharedM4/merge/postmerge.

CUS-05.e/f matching actualAV Business consumer on1249:391.208s1PG/1CustomerbrowserPASS0skip,2192inputs unchanged/owner+scanner cleanupPASS; original retained source/current Notice/private bytes/ClamAV and actual Customer return879ms/all5GET200/rows2/alerts0. Originalc788 returnRED remains OPEN/NOT_REPRODUCED, no causalfix/flaky label or Native/sharedM4 claim. [Current evidence](../../specs/028-notifications-analytics-sla/design.md#delivery-business-return-diagnostic-20261207).

CI focusedde4ca16d [V73/V74 fixture correction](../../specs/028-notifications-analytics-sla/design.md#foundation-v74-fixture-correction-20261207): completec788 artifact2045identities/2037PASS/3FAIL/5allowed identified exactly three stale Foundation inventory/history assertions. Unchanged method actualRED4.949s proves228→233tables with exact5added/0removed; corrected exact233table-owner map/212canonical count and71history preserve every prior entry and security/checksum/runtime-denial assertion. Separate TC3PGPASS0skip34.723s/2192frozen/owner auditPASS plus canonical tmpfs Foundation4PGPASS0skip19.987s/2177frozen/credential audit+exact container absencePASS;4sourceguardsPASS2.566s. No main/SQL/ACL/role/CI/deadline/test-ID/skip change. New exact-head requiredCI/legalmerge/postmerge and open Business/native/sharedM4 gates remain.


CUS-05.e/f [registered Native HTTPS consumer qualification](../../specs/028-notifications-analytics-sla/design.md#native-https-customer-acceptance-20261207): source5ef5d905 adds two mandatory cases over original released-cohort/Commands proofs; production Native login/reserve/rawPUT/explicitComplete/replay/logout, actual Platform private bytes+ClamAV, same-record Customer/Public browser/Notice/foreign-owner/PG. Separate Personal309.421s and Business348.995s each1PG+1browserPASS0skip,2193inputs unchanged, selected lifecycle/credential/exact resource absence and owned scanner cleanupPASS. Initial host-advice503 and strict JWT-registry failures retained/corrected only in test composition/privacy; no production correction claimed. New Native secrets stay separate from unchanged DB43registry, five privacy guards; first275guard run one additive-count RED, final275LinuxPASS0skip121.272s. CI9ba5842e makes obsolete successful-guard verification cancellable while preserving the strict cancelled-guard POSIX denial and all required suites/deadlines. H2 unchanged, PG expected2042+5allowed; final hostedCI still required. Business return894ms/all5GET200/rows2 does not close Hoang originalRED. Synthetic photo/attestation/Business provisioning, actual camera/device/sharedUAT/merge/postmerge remain explicit boundaries; three upload seams ACK_INTEGRATED, named windows CLOSED, no parent/M4DONE.


OPS-09.b/DEV-01.b Nam8cdb normal source consumption07/12: original released
callback now has registered Native HTTPS/realAV/Customer browser producer proof
(P309.421/B348.995s, separate cases), preserved alongside unchanged main/SQL/Mobile.
Hoang14affected Linux privacy/inventory/prerequisite guardsPASS0skip;275producer
guards reused only with exact tree identity. Additive2mandatory Native methods,
2047PG/1378H2 expected IDs; no old case/skip removed. Focusedde4 corrects the three
Foundation inventory assertions independently confirmed in fullc788 CI artifact
16012696866/digest597b678a:2037PASS/3FAIL+5allowed, all2045IDs,0missing/duplicates.
Own coupled runtime retains Personal330.201PASS/Business423.669Notice-returnRED;
all owning resource/privacy cleanup qualified.1249bounded collector consumed;
new affected Business diagnosticLIVE, original RCA remainsOPEN/UNDETERMINED.
[Evidence and scope](../../contracts/station-delivery-release/README.md#native-https-consumer-and-foundation-recovery--7-december).
No mounted-camera/sharedM4/newcurrentCI/legalmerge/postmerge/DONE claim.



Hoang07/12 [origin P0 consumer and Notice contention](../../contracts/station-delivery-release/README.md#courier-origin-isolation-and-observed-notice-contention--7-december): normal Triet0f8 consumption through895bb876, independent identical actual-source harness old14d3 11RED -> owning0f8 11PASS, eight loaded Git hashes frozen/real network blocked/OS vault+fetch synthetic. Producer107/13/lint/types/Hermes remain scoped, not device UAT. Business original case preserved425.342sFAIL/Shipment5035015ms; bounded read-only sampler74polls/36snapshots/0readfail/closed,50actual pg_blocking_pids edges, scheduler retained Delivery holder5.417s/HTTP advisory waiter4.707s. No timeout/assertion/admission/SQL changes; owning composition remediation and new-head CI/native/shared/fullDoD remain. Diagnostics WIP preserved outside source after exact original-blob restoration; selected resources cleaned, shared five services/eightvolumes unchanged.

Hoang07/12 [completion source availability probe candidate](../../contracts/station-delivery-release/README.md#completion-source-availability-probe-candidate--7-december): all51columns/fourrelation privileges/live catalog and ready/physical/event predicates retained in one constant-false LEFT JOIN catalog statement, no caching or policy/timeout/admission/worker change. Separate current candidate23focusedPASS/0skip incl actual PG table and booking-key column SELECT negatives/exact ACL restoration, selected lifecycle/credential/resource audit. Earlier variant browserGREEN5439ms/all5GET200/rows2 but complete422.043caseFAIL at later NoticePOST503 retained; whole-case refinement acceptance still pending, not product/fullDoD. Both named windows CLOSED.

CUS-05.e/f [retained binding currentness](../../specs/028-notifications-analytics-sla/design.md#retained-binding-currentness-20261207), source daf80bed: full retained-source bracket + original live physical/exact-binding callback with bounded lifetime; redundant Transfer pre-probe removed, Delivery whole/current predicate and every Identity/member/commit lock/check unchanged. Three additive mandatory cases; old escaped callback RED, candidate62Java/9suites/24architecture PASS0skip and275LinuxguardsPASS; first Mockito-restub failure preserved/corrected only in fixture, affected exact inventory guardPASS. Original Business Commands+actualAV+Customer case361.275s PASS/Maven374.109s, return892ms/all5GET200/2rows,2194inputs unchanged/lifecycle-credential-owned cleanupPASS/shared5services+8volumes unchanged. Independent Hoang503 causal closure remains open. Normalc291 consumes Triet0f8;12actual-source origin/lifecycle consumerPASS with network blocked, exact Mobile tree compatibility; no camera/sharedUAT/finalCI/legalmerge/postmerge/fullDoD claim, named windows CLOSED.

OPS-09.b/DEV-01.b07/12 [combined currentness consumer](../../contracts/station-delivery-release/README.md#combined-currentness-consumer-and-live-source-probes--7-december): normal5bb/daf80+own89ce→fb576ad9,14PASS0skip incl all13retained and whole genuine originalBusiness379.310sPASS/return879ms/all5GET200/2rows. Real Commands/ClamAV/private bytes/CustomerHTTPS/PG, post-browser Notice/due/expiry and selected credential/lifecycle/owned-resource/shared-baseline auditPASS. Earlier414.036wholePASS and422.043mixedFAIL retained. Reader/ACL23 and Native0f8 evidence reused only with exact byte compatibility; all parentIDs/71SQL preserved, exactly3mandatory additions/H2expected1381/PG2050. Current-head CI, actualMobile/sharedfreshM4/legalmerge/postmerge remain; both windows CLOSED, no authority expansion or DONE.

CUS-05.e/f [same-cohort Native HTTPS Host/exporter](../../specs/028-notifications-analytics-sla/design.md#native-https-host-exporter-20261207), source3aeede06: original8arg seam preserved/additive original-deadline callback; pure PREPARED TLS/build before cohort, actual main-JAR Sites/list/detail/exact labels/release/logout before READY, same original deadline, CLOSED/private key+handle retirement. Actual017 consumer independently accepts original source/helper/JAR/origin/DER;80Java+275Linuxguards and subsequent6TLS PASS. Fresh Personal full-JAR/realAV/NativeHTTPS/Customer1PGPASS315.810s/Maven328.614s,2204inputs unchanged/selected privacy-owned cleanupPASS/shared9STOPPED+8volumes unchanged. Prior detail503 caused missing test-only reader activation; RED preserved, no product/ACL/deadline weakening. Business full-JAR/device/sharedM4/currentCI/legalmerge/postmerge remain; source-level normal consumption of017/31 includes owning live catalog probe correction without duplicate implementation.

CUR-02 retrospective correction (07/12/2026, PR132): authenticated Scan no longer creates FixtureM0 transport/assignment or reports camera GRANTED without a native result. Missing general producer is explicitly unavailable, with task navigation guidance. Old sample-file/M0 component UI now lives only in __tests__/fixtures with required service+assignment injection and no implicit permission success; engine retry/orphan/duplicate/foreign cases preserved. Authenticated App-to-Scan-to-Home and absent-action/permission negatives covered; 110Mobile/13suites PASS. An initial expanded login test exceeded its unchanged5s limit during concurrent Java compile; split the additional Scan assertion into its own restored-session case and verified all110 at unchanged deadlines in6.536s. Historical RED retained privately. Actual dedicated Home release/POD and handover native camera paths unchanged; this correction is not full general Scan runtime acceptance or full M0-M4.

Approved SOURCE/TEST Native shared TLS delta (07/12/2026, PR132): separate default-OFF SHARED_TARGET debug profile, existing verified CA+leaf DER, exact loopback origin/port and frozen producer/client/helper/JAR/build/installedAPK plus original finite authority. SourceTest validator unchanged. 29tooling tests PASS0skip (15existing+14shared), seven actual JVM TLS handshakes including same-CA wrong leaf/same-key reissue/wrong CA/host/port/closed, actual2048bit and expired-certificate negatives and Java runtime lifecycle/reused-connection binding negatives. Real Expo CNG PREPARED0/CLOSED expectedPHASE1/disabled0 and owned-output cleanup; final actual Android Gradle debug Java compile+Release manifest/resources SUCCESS43s, three native source copies byte-equal, Release provider/resources absent. Lint/types/Hermes642PASS; unchanged App/src/component test inputs retain owning5b8 local/hosted110Mobile proof. Synthetic configuration/JVM handshakes are not actual Android TLS or shared-target acceptance. Main/Release/system/Metro and historical SourceTest proofs retained; no target/grant/DB/flag/private-key action. First sanitizer test RED (invalid URL leaked a raw TypeError) corrected to bounded ORIGIN denial; first private CLOSED fixture BOM denial corrected only in operator encoding, retained. [Approved contract and exact consumer mapping](../../app/frontend/mobile/plugins/shared-target-trust-proposal.md).

Native shared trust Android follow-up07/12: actual AndroidAPI36/Conscrypt via existing SDK javac+D8/app_process on owned read-only Medium_Phone_API_36.1. Same seven real loopback TLS cases PASS, common RuntimeBinding lifecycle/reuse/expiry/APK negatives PASS; actual X509TrustManagerExtensions ordered-chain positive and same-CA wrong leaf/same-key reissue/wrong host/CLOSED negatives PASS. Device DEX SHA256c23ff8c921a7d705227381905649aa9a84d41eff53a6ffd50a8d3a2bbeed56ac equals host; published5e8 native core classes unchanged. Synthetic fixture keys/password removed from both device and exact owned local temp dir; owned emulator normal poweroff and isolatedADB5039 exit,0ownedlisteners; originalAVDconfig86cd12f4 unchanged. No installed app/provider/OkHttp/genuine shared CA/READY/target acceptance claim; no business records or authority created. Optional Android component runner is excluded from generated debug code.

Shared TLS original-context consumer correction07/12 (Nam7481986433/Hoang7482048730): original a825/5e8 RuntimeBinding accepted valid-shaped deadline/receipt drift despite Node independent binding. Owning added deadline-extension denial is causal RED on unchanged core. Corrected synchronized first-valid receipt+expiry latch rejects extension/shortening/replacement, including after original expiry; invalid first reads do not latch and32 competing two-context races each accept exactly1. Actual Native Gate creates/syncs a separate app-private original snapshot once, reads it before READY on every check/reconstruction and never rewrites it from READY; corrupt/partial/expired/foreign retained context denies. Explicit independently authorized new window requires controller closure/revocation/force-stop and bounded removal of both context files, then independently verified new receipt/expiry; restart/READY edits never renew old context. Actual29tooling PASS0skip15.940s, lint/types PASS, actual AndroidGradle debugJava+Release manifest/resources SUCCESS2m11s. Actual AndroidAPI36 runner invokes the real AGP-compiled private Gate with actual JSONObject/file persistence and resolved SDK runtime libraries (synthetic Context/source-file hash only): first-valid/invalid-first/drift/reconstruction/original-expiry/explicit reset/corrupt retained/concurrent read cases PASS. Device DEX0e3e38b8b3bc08b6f2fdf29fdd12bcb887d1bb8e2d2006a30cb1b235f4e00298 equals host. No stubs/installed-app/target/authority claims; fixture and owned readonly emulator/ADB cleaned, originalAVD unchanged. Previous old proofs remain scoped; NativeP/B/Scan not rerun.

CUR02/CUR06 denied-camera manual-label correction07/12, follow-up after source441: earlier33db/64f mapping incorrectly described an existing Handover TextInput; actual old Handover was camera-only. Added explicit denied-camera label input through unchanged `submitScan`/service/native wire/original journal: exact Seal first, complete current Parcel set, foreign/duplicate rejection, no generated code/permission or automatic confirmation, draft reset after server ACK and on Trip/resource context clearing. Two additive control cases fail on unchanged old UI because input is absent, then PASS. A third queued-camera/manual case proves2service entries before the shared synchronous guard and1after it; both inputs now pass that same ref guard before awaiting. All110prior identities/assertions retained; final113Mobile/13suites/lint/types/Hermes642 export verification recorded in the owning handoff. The preliminary112case run and first unsupported test-query bootstrap RED are retained separately; no test assertion/timeout relaxation or Native runtime claim. Component fixtures are not actual Native/PG acceptance. Backend/API/SQL/IAM/Native trust unchanged; no new authority/target activation. [Corrected eight-case mapping](../tasks/01-triet/CUR-02.md#71-binding-hiện-hành-và-acceptance-cur-02ab) and [actual Native phase controls/checkpoints](../tasks/01-triet/CUR-06.md#native-linehaul-phase-inputs) preserve primary camera proof separately from denied/manual fallback. Frozen4315/APK893f lacks this UI; reconcile final source/client/APK/CI before any clock, no old-artifact relabelling. Actual shared runtime, legalmerge/postmerge and fullDoD remain; earlier source-only ACKs/CI/proofs retain their own scope.


<a id="cur06-incident-report-contract-20261208"></a>
### CUR-06 / Spec013 BC-240 — bounded report contract, 08/12/2026

Owner Hoang accepted exact SOURCE/TEST policy/action/storage delta at
[PR119 proposal7490250182](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490250182),
reply “Chốt SOURCE/TEST đúng delta”. [Normative contract](../../contracts/linehaul-transfer/incident-report.md),
[closed schema](../../contracts/linehaul-transfer/incident-report.schema.json) and
`dispatch.api.LinehaulIncidentReports` are CONTRACT_READY on isolated
`feature/ops-07-incident-report`, baseline2436. Actual JDK21/Maven compile and
11ArchitectureTests PASS/0skip;34Ajv8.20 closed-wire fixtures PASS, source unchanged.
This proves typed boundary/wire validation only, not an implemented DB/provider,
HTTP, installed Mobile, actual report, escalation, SLA or full BC240/Goal acceptance.
Two finite actions/one private table/three Runtime EXECUTEs remain the exact limit;
no SQL or shared target/window/grants applied. Original report12 acceptance vectors
are a contract, not claimed as executed product tests. Current2436 CI/APK2217 and
Nam's independently approved V72-V74/43scope window retain their original scope.
Provider/PG/consumer/runtime/requiredCI/legalmerge/postmerge work continues; unresolved
evidence/escalation/SLA/actual route-change policy remains mandatory, not waived.


### CUR-06 report producer source/test implementation — 08/12/2026

Accepted delta and current exact source SHA are linked through the existing
[PR119 handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490250182).
This supersedes the earlier contract-only implementation observation above;
it preserves its original11Architecture/34schema evidence and its scope limits.

- Production-path implementation: `JdbcLinehaulIncidentReports`, `LinehaulIncidentWorkflow`,
  `LinehaulIncidentHttp`, V75; no environment-specific duplicate engine. Exactly2
  finite actions/1private table/3closed Runtime EXECUTEs. Default-OFF config and
  exact Native purpose/site/session/credential/expiry/revoke/current assignment
  checks retained on the original writable READ COMMITTED physical transaction.
- Actual owned PG18 component3PASS/0skip/source unchanged: existing same-record
  genuine Booking/Intake/Seal/two-party Handover/Transport/partial+full Receiving,
  explicit Driver declarations, server facts, two-end action denial, actual SQL
  INSERT followed by deferred finite-expiry rollback, audit/callback rollback,
  same-key race/original-input replay/recovery, stale/conflict/foreign denial,
  closed-trip history/new-report denial, private-view lifetime, cursor scope,
  report<->Transport key conflict409, unchanged custody/Booking/Pricing/Finance.
  Native verifier/physical observations are explicit component fixtures, not
  Android/camera or shared-target acceptance. Prior failures retained: grant
  validator omitted new actions; new commit callback incorrectly reused closed
  public Native context; same-site receipt key collision initially returned503.
  Corrections keep native lifetime/authority/rollback; unrelated unique errors
  remain unavailable. Diagnostic fixture compile errors retained separately.
- Compatible owning schema PG1 PASS: V74->V75 and fresh72 migrations, all71 old
  SQL/checksums/ACL/rows/roles preserved, one private table, exactly3 Runtime
  EXECUTEs/12new functions total (3Runtime/9private) and no PUBLIC or private-table Runtime DML.
  Existing latest-only positive upgrade counts gain1; historical targets and
  no-op zeros stay unchanged, no Flyway repair/out-of-order/destructive reset.
- HTTP4/closed schema34 PASS; both strict OpenAPI descriptions zero errors,
  warnings or ignored problems; Compose validates defaultOFF. Ops readonly
  inbox/navigation source, types/lint/customer build and8Web units PASS.
  Actual Ops inbox/browser/Mobile incident acceptance still outstanding.
- Exactly10new required test methods registered; affected9guard methods PASS
  after exact count/order updates (H21378+17allowed, PG2061+5allowed expected).
  Earlier188guard run/10metadata assertion failures are retained; do not claim
  a new full188/279GREEN or use frozen2436 checks for this feature revision.

No shared5743/19443 apply/grants/flags/window/renewal. V75 is outside Nam96fb's
approved V72-V74 activation and frozen2436/APK2217. Consumer ACK_INTEGRATED,
remaining report phase/reassignment cases, full source requiredCI, applicable
runtime/legalmerge/postmerge remain. SLA/escalation/media/actual reroute policies
are still mandatory unresolved scope, not waived/full CUR-06 or sharedM0-M4DONE.

Final affected source batch:20PASS/0skip/source unchanged (11Architecture,2configuration,4HTTP,2actual historical-upgrade cases and1fresh PG18 cold start). The preceding final report/conflict batch3PASS/0skip remains separately bound. No shared target/window or new-head CI result is implied.


## Genuine owned HTTPS/Native API/Ops browser verification — 08/12/2026

The owning same-record PG18 lifecycle case now includes real Spring Native JWT
login/report/replay/recovery and the actual Operations Web inbox over strict
loopback HTTPS. Four tests PASS/0skip with source unchanged: the owning cohort
and three existing production operational-guard tests. Browser report:1PASS,
0failed/errors; desktop1280/mobile-Web390 screenshots inspected. Native HTTP
creates the fourth declaration against actual ARRIVED facts; partial RECEIVING
creates the fifth without custody/business changes. Fully RECEIVED retains all
five reports/original-key recovery while rejecting a fresh declaration.

The real Ops request exposed a production routing gap: approved incident GET
paths were absent from ProductionOperationalGuard. Add exactly the two existing
readonly paths; preserve purpose/session/scope checks and all negative paths.
The browser verifies actual login/navigation/site+Trip filter/detail/reload,
wrong-site403, missing-report404, unknown-filter400, wrong-purpose401, no browser
token storage, actual disabled-source503 clearing (never fake empty), and logout.
Existing Design System styles now apply at desktop and narrow Web widths.

Evidence: private transfer-focused-06069f32b92043cc8e71c96104b69ce6,
incident-http-browser-qualified-safe.json; exact source SHA in the existing
[PR119 handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490250182).
The earlier real403 failure and final Receiving count4-vs5 assertion failure
remain retained, superseded only for these affected cases. Owned PG18 lifecycle
stop/absence verified; transient private credentials/key removed. No API
interception, fake business writes, timeout extension or required-CI bypass.

This is SOURCE/TEST isolated runtime, not installed Android/camera or shared
19443/5743 acceptance. ASSIGNED/reassignment/revocation cases, actual consumer
ACK_INTEGRATED, exact new-head required CI, legal merge/postmerge and full BC240
policies remain. V75 stays outside Nam96fb; no target/grant/flag/window/renewal.


## Assignment isolation and canonical revoke regression — 08/12/2026

`IdentityGrantApplicationTests#linehaulIncidentAssignmentLossAndRevocationKeepDeclarationsPrivate`
PASS231.962s/0skip/source unchanged on a separate genuine pre-Handover PG18
Booking/Intake/Sort/Seal/ASSIGNED cohort. ASSIGNED declarations carry successfully
checked absent Handover/DEPART/ARRIVE references. Genuine current-leg REASSIGN
makes old Driver history/report/recovery404; new Driver's checked own-history0
excludes the previous assignment. Stale assignment412; authorized Ops retains
original declarations. Returning the same account under another assignment
cannot recover its old reports. Current assignment report succeeds; exact final
report/receipt/audit counts4/4/4 and all sealed cargo/custody/Booking/Pricing/Finance
hashes are unchanged.

Two independent Native actor transactions verify actual pg_blocking_pids:
reassignment waits on the reporter's owning Native/command locks through report
commit, then legitimately reassigns; its observed waiting PID is checked inside
the admitted Ops callback. Do not claim an impossible nested Native transaction
or specifically a Trip-row lock when admission itself is the earlier gate.
Existing transaction-purpose ownership denies nested Courier->Ops callbacks and
rolls back the staged report. No production lock, issuer or timeout was changed.
Genuine SYSTEM IAM report-action revoke invalidates the old Native session;
fresh admission without the action cannot history/report/recover (403). Ops
READ revoke similarly invalidates its session and fresh read403. No direct
fixture scope/Trip/custody writes are used.

Private qualification: incident-assignment-qualified-safe.json / cohort
transfer-focused-03747e03f05b45939011a299739ddfea. Earlier two harness failures
(nested Native admission; observing after an admission lock) remain retained,
not product regressions or weakened assertions. Owned five-stage PG lifecycle
cleanup verified. One additive required PG method preserves all old IDs:
expected PG2062PASS+5allowed/2067; H21378PASS+17allowed/1395 unchanged. Two affected
inventory guard methods PASS1.622s; not a new full guard-suite or CI claim.

Nam actually ACK_RECEIVED exact6c06814 via existing PR1197490250506; attributed
source/readback and producer-reported evidence, not ACK_INTEGRATED/Native shared
runtime. No Orders/Tracking/Notice delta is needed for this increment. Current
source SHA/feature PR/required checks are published through the existing handoff.
Remaining: exact feature-head required CI, Triet consumer verification, installed
Android/shared acceptance, legal merge/postmerge and mandatory full BC240 policy
work. Nam96fb remains approved-unconsumed/frozen2436/APK2217/V72-V74; V75 stays
outside it. Hoang5743 CLOSED/0reserved; no target/grant/window/renewal.


### Initial feature CI metadata correction — 08/12/2026

PR138 first exactbb5e80bd CI is retained as FAILED, not substituted by2436 or
scoped tests. Guard ran279/273PASS/6FAIL: six unchanged inventory assertions
still pinned566 IdentityGrantApplication methods after the additive567th case.
Backend matrix failed its prerequisite before product tests; no backend suite
PASS is implied. Update exactly those six finite assertions to567, preserving
all method identities/skip rules and every business/security assertion.

Portable47912245403 cold-start artifact16099973358/digest5f18e38f proves all five
services healthy, actual72 successful migrations with exact source script names,
strict headers/operator boundary/no automatic accounts. Every existing predicate
passes except verifier's stale explicit71 pin; update to72 for additiveV75.
Evaluating the unchanged remaining predicate against that captured actual catalog
passes with72; this is diagnostic replay, not a fresh Compose/restart/browser
run. Eight affected inventory guard methods PASS0.940s. Full new-head CI remains
mandatory; no workflow/timeout/authority/migration SQL changes or old-run retry.
Hosted Mobile exactbb remains independently content-qualified113tests/13files,
29trust cases/Hermes642modules, scoped tobb, not installed Android/shared acceptance.

Orders Delivery/POD correction08/12 (Nam, PR136 follow-up): unknown/unaccepted POD previously reached the immutable SQL guard and became SOURCE_UNAVAILABLE503. Causal PG RED on unchanged production source expected RESOURCE_NOT_FOUND, observed SOURCE_UNAVAILABLE; owning validation now rejects before terminal INSERT using the existing accepted-POD reader. Existing fresh Personal/Business genuine-release source tests both PASS (2/0fail/0error/0skip, 640.401s); all original assertions retained, source hashes unchanged during run, canonical credential privacy audit and five selected-suite lifecycle stages PASS, exact owned PG/Ryuk/volume absent after completion. XML SHA256 `0a6190664e68604e6ed1f6db6bd84c9d60d096d0478226d19c1dcd76d2c9dead`. Initial fresh-evidence bootstrap error retained separately (0 methods ran), corrected by a fresh private execution directory. No API shape/schema/ACL/IAM change; immutable DB guards unchanged. [Published RCA/evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7484819442). This is scoped source-test proof, not installed-Android/shared19443/full-CI/Milestone acceptance. Final-source CI/artifacts, premerge runtime, legalmerge/postmerge remain.

Hoang consumer verification08/12 for Nam69bc8490 accepted-POD correction: normal integrationb5517eb75134300e7133ec501ad9ce7319b323a3 preserves exact owning Orders/Writer blobs and every additive assertion; all six Hoang currentV75/historicalV74 fixture blobs remain exact0306. Actual fresh released Personal312.499s and Business363.376s pass2/0fail/0error/0skip on owned PG18 through existing Native application/Orders ports; unknown/unaccepted POD returns RESOURCE_NOT_FOUND and unrelated/custody/commercial invariants retain their original values. Source HEAD/tree unchanged during execution, canonical generated-credential audit PASS; five owning lifecycle stages and actual PG/Ryuk/volume absence verified. Evidence transfer-focused-8298f8adb1be4603ae7fa6091c93515b; [ACK/source/evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/136#issuecomment-7482427197). Nam producer2PG proof remains separately attributed. This consumer proof is Source/Test, not installed Android/shared19443 or full M4; current integrated-head CI and legalmerge/postmerge remain. Separate Nam N04 combined-recovery finding is confirmed only from source, owning Mobile RED/GREEN/runtime still pending; no Mobile implementation changed here.

CUR04 N04 recovery composition correction08/12 (Triết; normal base Nam69bc): combined Home/selected-Parcel component with real completion service/protected journal reproduces two causal REDs, duplicate recovery controls and stale selected pending after outer recovery clears the journal. Only the selected Parcel mounts completion Recovery while selected; Home recovery returns after close. Three additive cases verify one owner, accepted-original-UPLOAD reconciliation without resending/automatic Delivered, explicit Delivered and list/reopen currentness, plus late account-scope loss without private data restoration or erasing the original request. Original13 test invocation bodies/assertions and all113 prior full test identities retained; final serial Mobile116/13 PASS0skip, lint/types PASS. Initial full115PASS/1unchangedAuth5000ms timeout retained, exact RCA not established; no timeout/assertion relaxation. API/file/camera boundaries are fixtures, not actual Native/server acceptance. No service/HTTP/schema/ACL/IAM/Native trust/controller delta. [Exact handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7502498620), [binding and remaining acceptance](../tasks/01-triet/CUR-04.md#71-binding-deliverypod-và-khôi-phục-yêu-cầu-hiện-hành); genuine installed N04/shared P/B/CI/legalmerge/postmerge/fullDoD remain.


Hoang N04 consumer verification08/12: normal integration5d81531d7c39b1e3ce894b1298715eead5f14d68 consumes exact Triet03a7540f11db1c37658dc1ec8c2c38c18ad19af0; only five producer paths differ from e395, both appended evidence blocks retained. Actual combined Mobile116/13 suites PASS0fail0skip, affected Recovery16/16, lint/types PASS; all13 original invocation/callback/assertion bodies unchanged after CRLF/LF normalization. Source HEAD/tree stayed unchanged throughout tests. Private JSON report SHA256 `7e50594ef45dba15994db15f173f212aa88e6a07581a85efaa23885fab97dda1`; first private qualifier compared Git LF to Windows CRLF and was corrected only for newline normalization, without changing source/tests. Existing Nam69bc Orders fix and all Hoang V75 fixtures remain unchanged. [Consumer ACK and remaining work](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7498264659). Component API/file/camera fixtures remain explicit; no installed Android/shared N04/M4 acceptance, new target/window/grant or r2 authority. E395 hosted PG run47963513836 remains its original execution, not final integrated-head CI. Final-head required CI, compatible artifacts and genuine shared Native acceptance/legalmerge/postmerge remain.

CUR06 incident-v1 Native consumer08/12 (Triết, source base8953): App/CourierShell/Transport now registers current Trip/assignment report/history/original-key recovery, through existing Native authenticated transport and incident-specific closed decoder; no Transport receipt/ETag coercion. Separate device-only protected intent leaves old SCAN/CONFIRM/DEPART/ARRIVE journal unchanged; original input/key/version is durable before POST, explicit retry first reconciles and rechecks current source after unknown404.17 additive component/API-client/service/journal/App-navigation cases; final Mobile133/14 PASS0skip9.066s, lint/types PASS, Hermes646/1,842,937B/SHAf84914fbfbbfa3924629814d9e7d48c231f51703eb34c314b12a76a610d0c324. All116 prior identities and13 test files retained verbatim after Git newline normalization; Backend/Web/SQL/contracts/Native trust/config/CI/infra unchanged. Scope is component with API/OS storage fixtures, not installed Native/owning HTTP/PG. Initial locked-dependency absence, origin-bound fixture denial, exact-text fixture mismatch and hook-lint failure retained/corrected without policy/guard/assertion/timeout relaxation. [Actual binding and full remaining acceptance](../tasks/01-triet/CUR-06.md#native-incident-v1-consumer), [current handoff/SHA](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490018910). V75/report-only accepted SOURCE/TEST is separate from frozen Nam03a/APK8ea/96fb activation; unaccepted handling-r2/full BC240/genuine Native/shared acceptance/finalCI/legalmerge/postmerge remain open, no Task/Milestone DONE claim.

CUR06 re-admission correction08/12, following4d9579: canonical V75 COMMAND recovery reauthenticates the current Native actor/session/security and checks own current Trip/assignment; the initial client incorrectly required current securityVersion to equal its saved provenance before reaching that source. New case causal RED on4d9579; smallest local equality removal keeps original journal unchanged and always uses fresh runAuthenticated, with all account/origin/twoSite/assignment/generation fences retained. The initial new test's blanket-security-version-denial expectation was corrected to a current-server403 denial preserving original/no write; not treated as business authority or kept as an incorrect rule. New actual component18incident/whole134Mobile/14suites PASS0skip9.112s, all116 prior identities/13 original files unchanged. [Current binding/cause/evidence boundary](../tasks/01-triet/CUR-06.md#native-incident-readmission); actual re-admission/Native-owningHTTPS-PG/current CI/legalmerge/postmerge still required. No provider/schema/ACL/IAM/flag/window/Native trust change; original4d9579 proofs remain scoped to that source.


Hoang Native incident-v1 consumer verification08/12: normal e70d4a3ba37223b057dbb282ff609878fde08f06 consumes exact Triet4d9579b46a3f813c167368be576d04f460eb4d47, preserving producer8953, all13 previous test/fixture blobs and every original17 incident case body. Causal invalid-response RED on unchanged4d parser: JSON lifecycleState array passed String coercion; actual service outcome rejected=false/originalPreserved=false. Bounded f030f521c497accc675c1a47b4afbea3b0086c4f enforces the existing scalar enum, no Backend/schema/authority delta. Same additive regression now rejects502 and retains original key/input/version; whole combined Mobile134/14PASS0fail0skip, incident18, lint/typesPASS, all133 original identities retained, source HEAD/tree unchanged during final run. Actual JSON SHA256 `1862b6cf564482fcc5d19e3207e33744d0e48e27ee5f9b8617fa94240bde9785`. Initial full130PASS/3FAIL (two5000ms timeouts plus TypeError) retained; unchanged selected17PASS, exact initial RCA remains unestablished and is not claimed fixed by the decoder guard. No timeout/assertion relaxation; Source/Test API/OS-store/camera fixtures remain explicit. [Consumed SHA/ACK/current CI boundary](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7498264659). Live8953 CI retained; final consumed-head checks, genuine installed Native/owning HTTP/PG report acceptance, legalmerge/postmerge/fullCUR06 remain. Nam03a/APK8ea/96fb and all target/grant/flag/clock/volume state unchanged; handling-r2 still unaccepted.


Hoang report-only current-Trip producer08/12: verified Triet204 request7506044828 exposed App/unknown-original retry coupling to Transport action. Additive explicit ContextPage/TripContext wire reuses accepted V66 Courier Handover LIST all-state projection and V75 incident TRIP current REPORT check at both ends. No historical SQL, DB mode/function/Runtime EXECUTE, grants, physical flags or report/history/receipt-v1 shape changed. Configured report bean tested with Handover/Transport flagsOFF. Actual focused distinct21 Java identities PASS0skip:3owning PG,5HTTP wire,2configuration,11architecture; live metadata/assignment/immutable Manifest/Seal/two-end binding through all6states, current actor without Handover/Transport actions at ASSIGNED, assignment loss/revoke/callback currentness/physical business fingerprints. Privacy scan and actual owned PG container/volume absence PASS. Proof `incident-context-source-qualified-safe.json` SHA256 d2e44680d839c2ad61ccfc40284f038527a680949d1400eaf3d7fc1a8967cd79. Initial compile factory-visibility failure and20PASS/1new Mockito-restubbing ERROR preserved; test obtains configured bean through Spring and isolates mock restubbing, no product visibility/guard/assertion/timeout relaxation. Only corrected HTTP5 rerun; actual PG/source fingerprint compatibility verified. Does not claim a full fresh21-test invocation or minimum-role Native acceptance through every state. Original Native token/physical-observation fixtures remain component scope; owning full-main-JAR Trip Host/installed Native/context App/retry consumer and final-head CI remain open.

Same checkpoint normally consumes exact Triet204c920c383a15a87c557a808cf0bc0c05cc2709 via fd8aafd155233473c4d8d1ddc29dac0cc9523a9d, preserving Root scalar-response regression and Triet current-session re-admission correction. Own whole Mobile135/14PASS0skip/lint/types; Mobile tree byte-identical204, JSON SHA256 A2B886A541A2055C2FE9D87BB2BA9303191149F1897F0A783D2AFEDA2CD6624C. This is unchanged current consumer component proof, not independent report-only reachability. Existing11 schema definitions preserved; context adds13 metadata fields and explicit AVAILABLE keyset page; missing/unavailable/denied never means parcel NONE/CLEAR. [Exact source/contract/ACK and remaining acceptance](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7498264659). Nam03a/APK8ea/96fb and frozen8953 CI untouched; shared5743 remains CLOSED0reserved, no Production or handling-r2 authority.


Hoang Trip-specific Native Host08/12: runtime-tested049917cf00208bcab2abba53493f8f96a8a327a2 adds test-only Host/standalone consumer hooks over the existing genuine Planning fixture, TLS preparation and full packaged Backend launcher. No application main source, SQL, permission/Runtime EXECUTE, purpose, role/member or shared target change relative to1a. Actual JAR b43e5b35b430482b73bd037793a09fa871a12b4bda518b64cde8ffbd501d1c54,73,528,517B,2,276main entries compared, actual Native JWT auth (no verifier fixture), report-only current Driver with zero Handover/Transport actions, six original finite prerequisites, original minimum expiry/no renewal. HTTPS context/report/history/original recovery/logout and owning PG actor/Trip/assignment/receipt/audit/physical-commercial invariants PASS; sourceHEAD/tree stayed frozen. Credential audit/CLOSED TLS/private material removal/exact owned PG container+volume absence PASS. Safe proof SHA25692e30cfb1861929a235301b6bac07b7046dc8883c1b3c462712780502fc942c6. Native Host/lifetime/HTTP/architecture focused23PASS, final helper-binding/lifetime7PASS0skip; initial wrong-package import compile failure retained. Standalone Task-C opt-in guard rejected first attempt before PG creation; second actual main composition rejected missing accepted M0 Admin/Network gates, owned cleanup PASS. Only test runner/settings corrected, no guard/assertion/timeout/product-code relaxation. Final M0 gates retain accepted control-plane configuration while physical Handover/Transport flags remainOFF; no new actor authority.

[SDK interface/preclock, immutable artifacts, callback/deadline and limitations](../../contracts/linehaul-transfer/incident-report.md#trip-specific-full-main-jar-sourcetest-host). Default verifier is actual HTTPS/PG Source/Test, not installed Native/camera/shared E2E. All original required JUnit routes remain intact; the separate standalone Native consumer hook is not a substitute for those cases. Triet must integrate the independent App entry/context/unknown404 retry and supply actual consumer ACK/artifacts. Nam03a/APK8ea/96fb remains isolated; no named grant/window/Production/handling-r2 activation. Required current-head CI, fullCUR06/sharedM3-M4/legalmerge/postmerge remain open.


Incident CI inventory synchronization08/12: register the two actual additive Java identities (current-context closed HTTP view; Trip Host original-deadline/thread/process lifetime) in `scripts/ci/verify-reports.py`, without removing an inherited case or changing skip/validation policy. Compare complete actual PASS XML sets for both affected suites with the new catalogue: exact match; expected totals become H21380+17allowed/all1397 and PG2064+5allowed/all2069, Architecture24 unchanged. These are expected counts, not observed remote outcomes. Preserve full local279 guard invocation: two failing subtests of the reviewed-counts test exposed its old1378/2062 snapshot;13 existing local cases require the POSIX CI shell. Update only the reviewed expected totals by the same two mandatory identities; rerun that one test/all four modes PASS. Do not claim a fresh full279PASS; current Ubuntu required CI must still execute the entire suite. Original run/log/proofs retained. Own b2 Backend47996960139 was cancelled as structurally superseded by this verified catalogue gap, before wasting its full PG execution; not a product regression/failed test workaround. Frozen8953 original Backend completed normally and all6checks remain qualified (PG2062+5/2067, artifact16140060111/1878e65d...), while b2 Mobile/Portable source-specific evidence is retained. No Java/main/helper/SQL/authority/target change after the verified049 full-JAR producer; [actual handoff/current-source/check status](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7498264659). Task/fullNative/sharedM3-M4 DoD remains open, SYNC_PENDING.


CUR06 report-only Native adaptation08/12 (Triet): actual5595c5b9 and normal producerba2 consumption3342ea61 use the explicit13-field INCIDENT_CONTEXT_1 projection. App offers independent workflow selection before any Transport read; preserves canonical403 session invalidation instead of triggering it speculatively for report-only Drivers. Unknown404 retry freshly finds exact own Trip/current assignment with bounded20x50 pages and then replays unchanged key/input/version; missing/unavailable/foreign/reassigned/cyclic/exhausted context never causes another POST. Actual150/14MobilePASS0skip,34incident cases, lint/typesPASS; all135 prior identities and13 other test files retained. Two prior incident bodies explicitly follow the changed entry/reader. Two causalREDs, first20PASS1FAIL session interaction, next32PASS2new fixture errors remain preserved; valid native UUID/text-prefix fixture corrections, no guard/timeout/policy relaxation. [Binding and scope](../tasks/01-triet/CUR-06.md#native-report-only-context). Component API/OS/UUID fixtures only; genuine installed Native/owning HTTPS-PG/Ops, current finalCI/legalmerge/postmerge/fullBC240 remain open. No Root target/grant/flag/window action; frozenNam03a/APK8ea unchanged.


<a id="cur06-minimum-role-lifecycle-consumer-20261208"></a>
### CUR06 minimum-role lifecycle and report-only Native consumer — 08/12/2026

Hoang's existing three owning PG identities remain mandatory and unchanged.
Only two test fixtures are strengthened: all five post-Handover report phases
revoke every physical action through genuine IAM, reject the old admission,
re-admit from an actual fresh session, and preserve all old incident statements
while running report/history/original recovery/race/rollback/RECEIVED checks
with precisely six report prerequisites. Physical scopes return at exactly their
old expiries, with the parent component verifier bound to the fresh issued
session; the existing actor/session guard is retained. Actual3PG PASS0skip,
source unchanged, phase deltas1/1/2/1/0, actual ARRIVED Native HTTPS/JWT and1Ops
browser PASS, credential and scoped owned-resource absence audits PASS.
Proof23e3688edf53541a7a73a05f57a2a14cc3b71c4f3c3753084796da333808ca80.
This does not turn the component physical inputs/verifier into installed Android
or full-main-JAR every-state proof. [Exact scope](../../contracts/linehaul-transfer/incident-report.md#incident-minimum-role-lifecycle-20261208).

Normal mergea9a62f60074c4ff4b21eef38e8cbb34cf83cd2e8 consumes exactTriet02b732b5,
whose Mobile tree is6782dad0efa9bc12d7b1ff3037d210ced7d515aa. Own150/14 Mobile,
lint/types PASS0skip, all135 prior identities plus15 new,13other files unchanged;
two old incident bodies intentionally follow the new independent entry/reader.
Root scalar guard and Triet current re-admission protections remain. Proof
c3dca29ed6c5f3372be3d58a2dd406493a260f56607cd44849fb602ddb9e3115. OwningHermes649
is reused, not rebuilt/APK/Native. Frozen02b SDK preparation stays explicitly
bound; newer helper fingerprints require their own binding if adopted.

Frozenba2 now6exact checks/content PASS: PG2064+5/2069,8Foundation,
artifact16148930476/ac70b3f4601029a935948fa836a9de2c45afb3c6fa4b7aa0bb8b059211eb591a;
Guard279/Architecture24/H21380+17/Mobile135+29trust/Portable72CRCs+23browser remain
source-specific. Aggregate0159a8d701032056be58b521a134b0de28c91cb3271eece5fcfe712840ccfd85
explicitly excludes the new local fixture/02b batch. Final HEAD CI, actual Native
report/HTTP/PG/Ops, same-target shared P/B, handling-r2, lawful merge/postmerge
and fullM0–M4 stay open. No main/SQL/ABI/Runtime privilege/named target/window
change, no task status tick. [Actual ACK/current source](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7498264659).


#### CUR-06 owning Ops SDK acceptance, 8 December

[Same-record SDK scope](../../contracts/linehaul-transfer/incident-report.md#owning-ops-sdk-20261208)
binds runtime9e72e5ed10b1d235e5f4239830ec5330ef3a8312 to real Native JWT
HTTP→same full-main-JAR Ops browser→owning PostgreSQL.19binding/architecture
and4inventory guards PASS; exact report/receipt/audit/current-assignment and
physical/commercial invariants, credential/owned-resource cleanup qualified.
Proofffd3b963e1621cb80e1c96d345bd26b5cef52aba16c30c2cf3c9377a98cf9182.
The API-only-JAR404 and server TLS component error are retained/remediated;
the first upstream reload cause stays OPEN. No Android/every-state/shared
E2E/handling-r2/fullDoD inference. Public42 full6CI evidence3e99a159 remains
frozen42 only; new exact-head CI and consumer fresh binding remain required.


#### CUR-06 installed report consumer and test Web logo, 8 December

[Scoped current evidence](../../contracts/linehaul-transfer/incident-report.md#native6b-logo-correction-20261208)
records owning Triet actual Android→report API→same-record Ops/PG on6b/helper85c,
with closed host/cleanup. Hoang consumes the exact source/runtime handoff with
owning attribution; original-key pending/recovery did not pass. Nam57f cleanup
and original FinalReceiving/freshHubReceiving are retained checkpoints, not full
shared acceptance. Exact primary-logo route regression is causal7PASS/1RED→19PASS,
no case identities/assertions/timeouts removed, product main/SQL/Mobile unchanged.
New helper/source bindings and final-head CI remain required, no APK retagging,
named target activation or fullDoD/DONE claim.

#### OPS-06 current-custody eligibility, 9 December

[Producer correction and scoped evidence](../tasks/02-hoang/OPS-06.md#0912--current-custody-in-manifest-eligible-p0-correction)
reuses Nam3482 genuineRED and forward74.1, preserving V1-V74/functionowner-ACL-OID
and all auth/currentness guards. Native mixed held/moved two-leg workflow/PG and
separate fresh/upgrade schema proof PASS; no post-fix ManifestHTTP/browser/shared
acceptance or new-headCI/merge/postmerge claim. Existing M2 evidence is retained;
only current eligibility regression reopens OPS-06 TESTING/SYNC_PENDING.


Earlier09/12 Hoang report/current-custody Source/Test integration: normal b7f5c508 preserves both1e/baa and559f histories. Both immutable migrations74.1+75 coexist in73-script stream; exact569IdentityGrant methods and2067PG+5/H21381+17 remain mandatory. Same-tree actual4PGPASS covers fresh/upgrade74.1, mixed held/moved, V74→74.1→75/exact3incidentEXECUTEs and cold full-stream history;19SDK/Architecture and12inventoryguards PASS0skip. Selected two-suite five-stage identity/actualDocker absence/registeredcredential audit passed without claiming the global three-suite verifier. Individual WebHostclass digest3bb0034d does not replace the previously recorded85c/0ef bindings; new preparation binds actual source/JAR/helper/cert/APK before cohort. Safe proofSHA 8195a331fd8adf0a09480ba39603e0775337769e3e3e5501a80062ee68bee7c1. No named target/apply/grants/window or new installedNative/shared/fullDoD/merge/postmerge PASS. Prior revision-specific evidence and frozen bytes remain intact.


Earlier09/12 final fixture compatibility consumer (Hoang): normal71f9 consumes Namdb2f0fd6359a8557a038213bb0b6c051b8967239, preserving1c79/baa/1e and report75 ancestry. Actual single frozen-source9PGPASS0skip/865.668s covers6retained upgrade cases, genuine component/PG Personal and Business completion after release, and storageV74fresh/upgrade/ACL/history. The full73source lists and all7latest expectations are exact; V74boundaries remain pinned, currenthelper allowlist74/74.1/75 fails unknown future, canonical history stays whole and throughV74prefix equality stays exact. Root-only populatedPersonal V74→75 applies exactly74.1+75.19SDK/ArchitecturePASS0skip/sourceunchanged and actual two-suite five-stage/resource/registeredcredential checks pass; global3suite verifier and standalone SpringFoundation runtime are not inferred. Safe proofSHA fb294a0a566f41016f10acf4bde358767854618e7dd09ab937c801c9689d6875. Individual WebHostclass SHA3bb0034d7cf6e855bf1a5d02004b6aa98388575593bc51ff991660e5f524279f was labeled helper in that checkpoint; the actual descriptor aggregate is clarified in the verified4347 record below. Fresh source/JAR/aggregate-helper/cert/APK binding remains required; no old6b/559f tuple retag or installedNative/sharedUAT claim. Main/SQL/API/Mobile/build inputs equal earlierreport8412. New finalHEADrequiredCI and genuine same-targetFreshP+B/fullM3M4/protecteddevelop merge/postmerge remain; no target/window/authority change.


#### Verified4347 source evidence and helper digest distinction — 9 December

[Current source/CI/full-package record](../../contracts/linehaul-transfer/incident-report.md#current4347-verified-evidence-20261209)
binds actual source4347 six checks (PG2067+5/all2072) and independent Namdb2
six checks (PG2053+5). It supersedes the pending-CI observations in earlier
dated checkpoints. Old19SDK/9PG and installed6b proofs remain scoped and retained;
the current source's6native producer cases pass, without proving missing installed
Native revoke/Customer/expired/private-clear or shared-M0 acceptance.
Actual full-package descriptor aggregate663e2686 hashes eleven compiled classes;
3bb0034d is only the individual `CourierNativeOpsWebHost.class` digest. Full-JAR
proof3274c162 verifies current report→same-record Ops/PG, JARd19597d9,2,277main
entries/73SQLfiles, logo visualization and owned-resource/private-credential cleanup.
It does not retag the CLOSED6b/559f preparations or turn HTTP-only verification
into installed Android acceptance. Published source/CI and exact outstanding scope:
[Hoang handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7528142957),
[M0 criterion mapping](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7530625253).
No task/increment status, business rule, schema, authority, app/config source or
new hosted-CI result is changed by this docs-only sync. Named windows stay CLOSED;
full handling-r2, shared freshP+B, legalmerge/postmerge and canonical sync remain.
09/12 Hoang CUR01 owning SDK input gap (SOURCE/TEST): request7538614423 reuses the existing genuine Customer and exact Driver from the incident fixture. Test-only `CourierNativeIdentityControl` and three guarded Host methods provide private Customer input, exact read-only account/grant/site/COURIER-session snapshots and a bounded existing Workforce REVOKE_SITE command. Original selected grant expiry/currentness is retained; no regrant/Main/SQL/Mobile/runtime-authority delta. Owner-thread/closed/expiry/absent-source unit cases and a genuine same-fixture IAM/component case are required before SOURCE_READY; installed U01/D01/N01/N02/UI01 remain the consumer's actual device criteria. Existing4347/6b evidence and unrelated Native recovery are preserved; no shared/physical window or Goal DONE is inferred. Contract: [focused M0 SDK hooks](../../contracts/m0-foundation/README.md#native-identity-m0-hooks).


09/12 CUR01 SDK scoped verification completed:11PASS0skip on frozen component inputs, including actual same-fixture PG245.675s, exact original-grant-only revoke/session invalidation and existing Customer control. Current safe proofSHA5b9c6b3c223e24a6a6eaa2adc99991dc08fc8a83f6f6c24fd4c8eb6ece55ed97 covers canonical typed/private credential audit, preserved old DB/JWT rules/case identities/skips, exact lifecycle/actual owned resource absence and compiled12-class helper01171eb8. Source/Main/SQL/Web/Mobile/package trees remain unchanged from4347. Guard suite is observed separately; hosted current-head CI, actual Native U01/D01/N01/N02/UI01 and fullM0/shared/legalmerge/postmerge remain unclaimed. No shared target/window/account/permission/Runtime authority is added.


09/12 approved handling-r2 source increment (Hoang / BC240): Owner decision7538698386 accepts exactf92 proposal Source/Test LOCAL/TEST, not target activation. ForwardV76 reuses existing IAM/receipt/audit and adds exact1finiteHANDLE/3private tables/2RuntimeRPCs/owner-only explicit policy. Typed public Dispatch port, closed opt-in v2 HTTP/schema, immutable legacy/original report receipt and current own minimal status are source implemented. Genuine same-cohort PG lifecycle243.077s +11Architecture PASS, compatible8schema/HTTP/config checks and144strict wire fixtures remain scoped. Safe lifecycleee21266e verifies73earlier SQL frozen/privacy/exact selected-suite cleanup. Initial xmin-subtransaction defect fixed without weakening completion; audit fault fixture now excludes historical rows only. All new case identities remain mandatory; latest76 inventories advance explicitly while historical targets/ACL/checksums remain. Native/Web handling/full HTTP composition/revoke/race/current-head6CI/merge/postmerge/sharedM0–M6 remain incomplete; no task DONE, target/window/cap/cert authority expansion. [Accepted contract and current verification](../../contracts/linehaul-transfer/incident-report.md#handling-r2-accepted-20261209).

09/12 Triet Native handling-v2 consumer (SOURCE/TEST, SYNC_PENDING): normal8b0d5c1a consumption supplies the accepted closed ABI. Mobile now explicitly selects view2, preserves four-field body/key/Tripversion and protected original wire view across restart/mode changes, keeps immutable report/receipt separate from minimal current handling, and rejects Ops disclosure/changed policy/deadlines/firstACK/status regression. Lookup404 is shown as unknown only after fresh own context/history; denial/unavailability clears private UI without deleting protected intent. Actual172Mobile/15suites PASS0skip (14old files/150identities unchanged,22new), typecheck/lint/29trust/Hermes650PASS. Causal unknown404 RED and initial RNTL14 async-fixture failure are retained in scope. Source code only: owning v2 SDK/policy/flags/fresh tuple, actual Native/Ops/PG, current6CI/legalmerge/postmerge/fullCUR06 remain. Existing6b actual subset and a98 Guest UI01 proofs47bff90b/d36b5045 are preserved; failed31e/41c9 remain CLOSED/cleaned, not authenticated M0 recovery PASS. [Native scope](../tasks/01-triet/CUR-06.md#native-handling-v2-consumer-20261209); [M0/fixture dependency](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7541090428). No named-target/window/cap/authority expansion or actual reroute implementation.

09/12 Hoang independent CUR01 M0 SDK unblocker (SOURCE/TEST): actual peer request7541090428 and Nam7531370377 require no duplicate Identity controls, but a standalone full-Main-JAR auth runner independent of Booking/Intake/Sorting/Seal/Planning/report/browser output. Add CourierNativeAuthOnlyFixture/Host/Runtime and reuse the delivered a98 controls, genuine Network/IAM/SMTP/verified Customer providers, exact original six finite two-Site prerequisites, fixed expiry and prepared TLS/source/compiled-helper/JAR binding. No dummy Trip/context, new Main/SQL/API/Runtime privilege, named-target principal/grant/window or Production action. Nine commercial/physical tables remain empty through callback/cleanup; existing full CUR06 acceptance is retained. Existing M0 contract now documents the [auth-only consumer seam](../../contracts/m0-foundation/README.md#native-auth-only-m0-runner).

Scoped actual checks:11TLS/descriptor/owner/process/control unit cases PASS0skip (c8eb136f); the mandatory new PG case aborts the actual consumer after genuine original-grant revoke and proves remaining scopes/sessions/refreshes cleanup preserves the SAME thrown exception (8796e690,1PASS0skip). These are separate executions, not a freshly run12-case suite. Original root-proof/password setup failure (4634ddc9:10PASS/1FAIL) and earlier missing-import compile failure are retained; the corrected fixture binds its genuine original Root activation to the known transient test password, without changing Main or weakening admission. Exact required catalogue retains every prior case/skip, adds this PG identity and one lifetime unit identity: reviewed expected H21384+17allowed and PG2072+5allowed/Identity571, not full-suite execution. Current required CI, full packaged Main HTTP consumer, actual installed M0 recovery/denial/logout and legalmerge/postmerge remain unclaimed at this checkpoint; the owning existing PR138 M0 handoff publishes later qualification.

09/12 Hoang independent CUR01 M0 SDK unblocker (SOURCE/TEST): actual peer request7541090428 and Nam7531370377 require no duplicate Identity controls, but a standalone full-Main-JAR auth runner independent of Booking/Intake/Sorting/Seal/Planning/report/browser output. Add CourierNativeAuthOnlyFixture/Host/Runtime and reuse the delivered a98 controls, genuine Network/IAM/SMTP/verified Customer providers, exact original six finite two-Site prerequisites, fixed expiry and prepared TLS/source/compiled-helper/JAR binding. No dummy Trip/context, new Main/SQL/API/Runtime privilege, named-target principal/grant/window or Production action. Nine commercial/physical tables remain empty through callback/cleanup; existing full CUR06 acceptance is retained. Existing M0 contract now documents the [auth-only consumer seam](../../contracts/m0-foundation/README.md#native-auth-only-m0-runner).

Scoped actual checks:11TLS/descriptor/owner/process/control unit cases PASS0skip (c8eb136f); the mandatory new PG case aborts the actual consumer after genuine original-grant revoke and proves remaining scopes/sessions/refreshes cleanup preserves the SAME thrown exception (8796e690,1PASS0skip). These are separate executions, not a freshly run12-case suite. Original root-proof/password setup failure (4634ddc9:10PASS/1FAIL) and earlier missing-import compile failure are retained; the corrected fixture binds its genuine original Root activation to the known transient test password, without changing Main or weakening admission. Exact required catalogue retains every prior case/skip, adds this PG identity and one lifetime unit identity: reviewed expected H21384+17allowed and PG2072+5allowed/Identity571, not full-suite execution. Current required CI, full packaged Main HTTP consumer, actual installed M0 recovery/denial/logout and legalmerge/postmerge remain unclaimed at this checkpoint; the owning existing PR138 M0 handoff publishes later qualification.


09/12 Hoang source integration8f56 normally preserves auth-only349 and handling-r2 source/Web/security checkpoints. Three exact source/inventory/missing-skip guards PASS9.795s; source expectations now H21390+17allowed, PG2080+5allowed, Identity573. Auth-only actual full-Main-JAR/HTTPS/JWT/PG qualification at immutable34939067 PASS, JAR803b187a/16-class helperf289f31b/all2277Main entries, zero business facts, exact owned cleanup/private audit; safe aggregatea5fb2f91. Triet actually normal-merged scoped source d07b4e49 and Nam independently reviewed349+3guardPASS/proof4ba59b9e; neither is a new installed authenticated Native PASS. [PR145](https://github.com/phamquoainam/logistics-capstone-project/pull/145) remains Draft/scoped source-ready.

09/12 Platform finite-inventory producer97535b62 corrects only Portable count73to74 and adds4strict positive/negative condition fixtures. Independently downloaded/hashed exact PR144f2ad/run48238685633 artifact16254021175/d7068b20: actual cold74/source-equal/0failed migration/all original health/ACL/ownership/header/binding gates true; old73predicate causedFAIL. All73prior SQL bytes frozen.4guardPASS0skip/proof7ff78780 is not a new actual Portable/CI PASS; current source needs its own checks. [Existing handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7528142957), no blind retry or authority expansion.

09/12 handling-r2 owning SDK/Web acceptance preparation: new explicit seventeen-class runner reuses genuine business fixture and the accepted owner-only policy/IAM delta in an owned disposable DB, same original deadline and full Main JAR. Explicit v2 Host marker, narrow real-command Web relay and same-original-report UI/Driver/PG checks are added; no Main/SQL/ACL or shared-target change.17focused JavaPASS0skip include strict legacy selector/config and TLS/relay/lifetime; Web typecheckPASS. The new genuine browser/Full-JAR path is still NOT_RUN at this source checkpoint. [SDK contract](../../contracts/linehaul-transfer/incident-report.md#handling-r2-owning-native-sdk). Actual Native, current requiredCI/legalmerge/postmerge and shared FullDoD remain open.


09/12 actual handling-v2 owning runtime88abe7c1 PASS: full packaged Main JARfd98f028/73,621,258B/all2318Main entries independently matched, actual17-class helperef35dfa2, sourceHEAD/tree frozen. Genuine original Booking/Intake/Seal/Planning → Native HTTPS/JWT v2 report → same-ID Ops browser ACK/escalate/other-endACK/resolve → Driver minimal current RESOLVEDv5 PASS. Original Driver report/policy/deadlines and original ACK receiptv2 remain immutable after currentv5/reload; actual stale412/unknown404/wrongSite403/private storage/logout/390viewport checks PASS. Owning PG verifies1case/5events/4handle receipts+audits and all18physical/commercial table hashes unchanged. Both actual browser journeys PASS; desktop/narrow images inspected. Exact five-stage owned resource absence/private input+settings+key retirement/canonical credential audit PASS; safe proof4f9e2a531dbfc99c29b852f400e18717117f39df6e8ff5077bf7b66bce18e1ca. Original Ops receipt90s failure did not recur here; no product RCA or timeout/assertion relaxation is claimed. Compatible17component and prior ed95 security/race/commit-expiry evidence retain their exact scopes. Not installed Android/shared target/fullCUR06/currentCI/legalmerge/postmerge.

Additive Native follow-up seam after88: Consumer.afterHandling(host) defaults empty for original SAM/source compatibility; explicit r2 invokes it on the original owner thread after actual Ops UI and before closing Main/Host/deadline. This lets installed Native observe real current state without racing closure or moving Host authority across threads. Current11TLS/lifetime/control checks PASS0skip, including old SAM compatibility and guarded callback lifetime (7e449986). Full exact new-source after-callback runtime remains NOT_RUN;88proof is retained, never retagged. No Main/SQL/Web/ACL/grant/lease authority delta in this follow-up.


09/12 Triet actual installed Native N01 b1b0eb11 PASS/CLOSED: execution27bf46fc/APK4a5fa9d5/JAR01228dc9/16-helperdf9179b9/leaf082a98c6; original expiry09:30:26.014381Z retained, closed09:16:31.6533274Z. Exact original6grants, genuine selected original scope revoke only, other5records/all dates unchanged, account/security version+1, same session/refresh family revoked; next real Native Home /me refresh denies and clears private context. Exact5stage/actual PG-Ryuk-volume-run-label absence/private input+settings+keystore retirement/credential audit13files PASS. Proof366996bcf1fd6f4dc856f4d7c8b0df42586510a84e83836ecda50a02c21b3dd4; [published handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7546266400), scoped ACK requested. Combine with already ACKed781/af78 R01/Logout/N03/N02 without rerun. All prior failed executions retained; fullM0/current-all6/legalmerge/postmerge/business incident pending/unknown404/sharedFullDoD remain unclaimed. Host RAM work preserved original AVD/base/userdata, all user apps/WIP/cohorts/volumes; actual emulator RAM clamped2048/resolution540x1200/density210, guest preflight PASS before authority.
## CUR-06 / OPS-07 — Actual Reroute typed source increment, 2026-12-09

BC240/CORE retains actual reroute in addition to handling-r2. Owner Nam accepted
exact bb5 SOURCE/TEST scope in PR138/7531370377. Public `LinehaulEffectiveRoute`
and separate `LinehaulRoutingOccurrence` bind explicit versions without turning
approval into physical arrival, movement, disclosure or current admission. The
three additive routing readers default to Unavailable for legacy providers.
Strict six-definition JSON Schema and actual Java serialized component fixtures
are exercised by the existing API-client contract suite. No Main adapter, HTTP,
permission, migration, policy activation or runtime acceptance is supplied by this
wire-only increment; original-final semantics/Orders Trip proof and the complete
approved implementation remain. [Scope and remaining DoD](../../contracts/linehaul-transfer/actual-reroute.md).


### Orders Trip-routing immutable reader — 2026-12-09

Hoang dependency7542789738 / accepted Actual Reroute bb5: additive eight-field
`StationParcelRoutingReads.bookedForTrip` with distinct current-Trip proof;
[contract and limits](../../specs/006-order-shipment-parcel-contract/design.md#orders-trip-routing-read).
Legacy Inventory semantics remain. Same physical READ_COMMITTED resource and
current authority/bindings before/after owner reads, exact ordered whole batch,
immutable historical service, no SQL writes or new schema/ACL/HTTP. Independent
default-off matching LOCAL/TEST gate does not enable Sorting/Inventory.
12unit/H2 cases and3report guards PASS0skip; scoped proof `c9be1bf3392320af24f15e65616b24cb585b8fccb714162c7a4786d99c3e3951`.
Genuine Dispatch Reroute issuer/Network/PG/Native consumer, current6CI, legal
integration/postmerge and shared acceptance remain pending; these scoped fixtures
are not producer/full-M3/Full-DoD evidence. The real Owner planned-Final clarification is accepted and recorded in the linked
contract; no named-target activation or authority expansion.

Hoang consumed ca9 normally at137cc6e / composed6fd12626 and verified exact reader
files. Hosted ca9 guard failure was deterministic reviewed-total drift, not a
PostgreSQL/runtime defect: seven new methods require H21390→1397 and PG2080→2087,
with unchanged17/5allowed skips and all source identities. The exact count test
was reproduced RED locally; only those two literals are corrected. New-source
full guard/CI evidence follows separately; no blind retry or old-green transfer.

Full corrected-source guard command subsequently PASS285/285,0skip,116.263s in
cached Linux Python3.12.16 with read-only source/rootfs, no network/named volumes;
all2270tracked inputs unchanged during execution and owned container absent.
Proof `b7f9c14caf997bc57a96a56067f3b864df6421cc77e78e19ee7ea0ff51553f1b`; unchanged Main/test Java retains the12case
H2 source evidence above. An initial local runner used noexec on ephemeral /tmp,
which denied existing offline Maven downloader shims and produced16fixture-only
failures. That failure log is retained; correcting only the isolated runner /tmp
execution mount restored the full standard command without source/assertion,
network, DB, grant or named-target changes. Hosted exact-new-head CI remains
required; old ca9 failed run is not retried or labelled green.

09/12 accepted planned-Final refinement OWNER-ACTUAL-REROUTE-PLANNED-FINAL-20261209
is now bound in the canonical Reroute contract: unique authoritative original
continuation/Carrier-planned Final before first approval, exact immutable source
versions and same Final on all alternatives; booked AREA/service/pricing unchanged.
Orders ca9 was normally merged137cc6e; actual total-count RED1390/2080→1397/2087
fixed with additive3guardPASS/proof9976c23d. No duplicate Orders source or new
approval is pending for this already accepted meaning.

Reroute retained-read adapter extends the existing closed five-argument occurrence
function with three typed routing modes, separate default-OFF retained flag and
strict privacy/version/paging/transaction failure. Old constructors/physical streams
remain.61actual focused Java cases PASS0skip,5catalogue guardsPASS; ten new identities
are additive (expected H21407+17/PG2097+5, Identity573 unchanged). SQL routing storage/
modes and genuine current Trip issuer remain unavailable/unimplemented, not a checked
empty source or full producer acceptance. No migration/shared target action.

Current ba95 afterHandling full-JAR/Web/PG was subsequently executed fresh and PASS:
same Main fd98f028 bytes independently matched to ba95 and actually executed,
current17-helper4a3c039a, original owner-thread callback after real Ops UI/current
RESOLVEDv5. Safe proofa252421fc176871d0db69d3acc652f9e768d50414d4bea9e4d72c0e81da1019d;
actual five-stage cleanup/privacy PASS. This supersedes the earlier NOT_RUN checkpoint
only at ba95; installed Native/shared FullDoD remains independently open.

09/12 owning Network extension for accepted Reroute reuses StationNetworkRoutes/
JdbcStationNetworkRoutes, independent default-OFF source gate, no new SQL/ACL. It
verifies unique reachable Carrier-planned Final through the original registered
continuation (multiple converging paths allowed), explicit current alternate links
to the frozen Final, finite actual Site/Parcel proof, immutable booked tuple, current
physical Hub areas, no loops/backtracking/Station transit and exact versions/windows.
The original zero-hop Final includes its actual current Site version. No arrival,
custody or automatic future Trip is inferred.40actual JDBC/H2/Architecture cases
PASS0skip +3catalogue guardsPASS;10new identities additive, old6Network retained.
Expected H21417+17/PG2107+5, Identity573 unchanged; not an executed full-suite total.
Genuine Reroute issuer, V77/private commit validation and same-record Ops/Native/PG
acceptance remain. [Current Network binding](../../contracts/linehaul-transfer/actual-reroute.md#current-network-source-extension).

<a id="orders-trip-restriction-source-20261209"></a>
### Orders Trip restriction source extension — 09/12/2026

Dependency-first support for Hoang BC-240/Actual Reroute and Nam affected CUS-05.d
integration. [Canonical contract](../../specs/006-order-shipment-parcel-contract/design.md#orders-trip-restriction-read),
[request](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7542789738).
Additive `DeliveryRestrictionReads.readForTrip` uses the already-delivered genuine
TripAccess. Original held read/availability, V69 source/locking/policy and View
currentness stay intact. No schema/ACL/HTTP/policy/permission/target delta.
Actual boundary/negative tests and exact CI catalog are recorded in the increment
PR. Genuine issued-Trip/PG/Reroute consumer, required CI, merge and post-merge
acceptance remain required before full DoD. Routing approval creates no Customer
milestone or notification.

<a id="reroute-issued-context-20261209"></a>
### Actual Reroute current Trip source — 09/12/2026

Accepted bb5 read-source phase: V77 private proof foundation and V78 finite Ops
TRANSFER_REROUTE/one closed Runtime read, actual native current Trip/assignment/
report/Seal/current custody issuer and same-physical Orders1c97 consumer.
[Exact scope/remaining work](../../contracts/linehaul-transfer/actual-reroute.md#issued-trip-context-and-orders-consumer).
21Java/0skip PASS including genuine existing HTTPS Booking/Intake/Sort/Seal/Trip
cohort and actual Ops/Orders PG source reads;19commercial/physical hashes unchanged.
Proof27092c78.2actual PG cold76-script/exact219owner-table cases PASS/0skip,
proof6d2259ca. Both five-stage/actual owned resource absence/credential audit PASS.
285fullLinux guards PASS/0skip; historical failures retained without retagging.
Identity574/H21433+17/PG2124+5 are reviewed catalogue expectations, not full CI PASS.
Only ASSIGNED source consumer is genuinely verified; approval RPC2, recorded
completion/routing feed/route-aware physical engines/Native/full CI/legalmerge/
postmerge remain. All named targets/windows CLOSED/cap43 unchanged. SYNC_PENDING.

<a id="v76-pg-fixture-reconciliation-20261209"></a>
### V76 PostgreSQL fixture reconciliation — 09/12/2026

Triet oldf2 run48238682232/artifact16262066016 reports nine assertions. Nam
reproduced seven inventory/upgrade wrappers on exact1c97 using owned pinned PG18:
six-case Testcontainers run plus separate canonical Foundation bootstrap. Numeric
REDs are73/74 migrations,213/216 owner tables,14/15Notice,15/16public-reference,
23/24Workforce and24/25Courier; exact owner-table set omits only the three accepted
V76 handling tables. [Coordinated ownership/evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7531370377).

Reconcile only these reviewed fixture literals/set with frozen V76; keep every old
table, checksum, owner/ACL, role/membership, immutable fact, replay/race/rollback
assertion. No migration/Main/permission/policy change or new test identity/skip.
The later Courier V50-to-latest expectation25 was already correct and remains25.
Actual GREEN and lifecycle/privacy evidence is recorded in the correction PR.
The two Personal completion failures remain separate unresolved RCA, owned by
Triet with Nam/Hoang producer support; these fixes do not establish Delivery/POD,
Native/shared-target acceptance or fullDoD. Existing live CI heads stay attributed
to their actual source; do not retry the known-drifting fixtures unchanged.

Nam PG76 fixture reconciliation2e4b86dc is normally consumed on the Reroute branch.
Its approved current inventories are preserved, with exactly two own frozen V77/
V78 resources added to four latest-upgrade counts. Actual four wrappers PASS0skip
(Courier Native purpose/ACL + Workforce historical evidence + public tracking
backfill/privacy + Notice immutability/dedup/race/rollback); proof9023b90b, both owned
five-stage/actual cleanup/canonical audit PASS. The already qualified current cold
schema/full table-owner map remains76scripts/219owner tables. Main/resources/Web/
API-client/CI bytes equal tested6717; these are consumer fixture compatibility
changes, not another runtime acceptance. All earlier assertions/case identities
remain. No duplicate Nam producer or named target action. SYNC_PENDING.

<a id="sdk-customer-multicohort-20261209"></a>
09/12 DEV-01.b/CUR01 SDK private collector remediation: actual full-ba95 PG error
and new two-genuine-cohort RED reproduce CUSTOMER_CONTROL_AUDIT_IDENTITY_CHANGED.
Preserve legacy single-account v1, add bounded atomic multi-account private v2
without overwriting earlier credentials; strict canonical auditor scans every
retained password with all old DB/JWT/refresh rules unchanged. New PG case stays
mandatory; Identity574/PG2081+5allowed on the owning V76 stream. Actual13Java
PASS0skip/three controlled Customers, five-stage cleanup/resource absence/privacy
qualified proof664e9692ad4c8a13605dd7170d2eac6503e03fb429779bf5092d540ad22241d5;
287Linux guards PASS0skip/216.771s, log30e549bc1b54c8fb906aa834dbcde3116e8124a341a70447724bed3fb13973da.
Interrupted predecessor remains non-PASS. Normally consume Nam b962 standalone
six-fixture V76 correction; eightPG/285guard evidence remains Nam-attributed
(b5e0c4a1d8d792a7df0f2ddff7c0a89679968ec405675e641fac7b214c813927).
No Main/SQL/API/IAM/trust/runtime authority delta; no old Native/JAR tuple retag.
Next fresh helper binding/current-head CI and actual Native/handling/shared
FullDoD/legalmerge/postmerge remain. See [private audit contract](../../contracts/linehaul-transfer/incident-report.md#sdk-customer-multicohort-20261209).
## CUS-02 booked address snapshot verification — 2026-12-09

`feature/cus-02` starts from actual develop `3c164686e2704ab13b1dc4001f101c4927b2676c`.
Focused Brownfield assessment reuses BC-135 self Profile, BC-136 Personal Address,
existing V11/V18 persistence, Customer admission and approved Address contract.
Main/API/schema/ACL/policies are unchanged. Parent CUS-02 is TESTING, not DONE;
publication is SYNC_PENDING until a normal develop merge contains this update.

The existing genuine Customer enrollment → SMTP verification → Profile/Address →
Quote/Booking HTTPS/browser parent now edits and archives the sender contact after
Booking. Every comparison reads the actual authorized complete Shipment, Quote,
exact two Parcels and UNPAID obligation anew; PG separately requires the changed
archived source, original booked sender/address and unchanged 53,000 VND obligation.
Original Address CRUD/default/replay/revocation/rollback assertions remain. The
parent now expects exactly eight Address versions/receipts for the original five
plus the booked source's create/edit/archive, preserving the exact version-five
original contact and zero active defaults.

Executed source-bound isolated PG18 subset: 17 Profile/Address regressions PASS,
0 skipped; the browser parent initially FAILed at its final return-to-list check.
Its earlier whole-snapshot comparisons after edit/archive passed, but this does
not close the parent case. Actual read-only route and HTTP-status diagnostics
then reproduced Customer refresh HTTP429. Extra full-document loads in the new
journey consumed the unchanged 30-per-300-second session allowance. The correction
uses genuine existing SPA menu/detail links for added hops; original reload tests,
Backend limits, TLS/auth, timeouts, result comparisons and downstream cases remain.
Actual corrected browser parent PASSes in143.746s, all20 browser cases PASS with
zero non-pass; the subsequent PG parent verifies exact eight versions/receipts,
archived changed source and immutable booked sender/53,000 VND UNPAID facts.
Combined proofSHA256 `5999c1ffe89b67bfde7d608d2c935d859390f674c5d79db78f4933aa67fe7d94`
reuses the17 already-PASS PG methods because all1504 other source inputs are byte
identical; this is not mislabeled as one new18-case execution. Current browser
reportSHA256 `bb03d3c26868c72c3fddcd67751ce6ffac6b714683ca5ad3ada13ed7ecb62bd7`;
actual run proof `0092cdcb1605c72dbd77489c75e4a00163dc985a68ef915192f89cb20239356a`.
All failed attempts remain historical; correction did not alter Main/security or
required CI. Current private credential audit and exact selected-suite cleanup PASS.

Typecheck, lint, both Web bundles and Java21 Backend/test compilation PASS. Existing
owned failures and private diagnostics are retained. Source snapshots are fixed
per execution, generated credentials are audited, and exact five-stage selected
suite lifecycle plus actual PG/Ryuk/volume/run-label absence is independently
checked. A selected suite is not mislabeled as the full CI cleanup suite. Existing
nine named19443 volumes/container are preserved; no shared migration, grant,
window, actor or business transition is performed by this work.

Remaining Full DoD: finish runtime case evidence (including applicable responsive,
owner-isolation and default-switch paths on compatible Compose), required exact-HEAD
CI, valid protected merge and postmerge verification. Fixture/isolated source-test
results do not imply full CUS-02, M5 or platform acceptance.


### PR143 diagnostic line fence follow-up

Exact c6346573 CI guards executed250 tests with one stale source-fence failure;
Architecture/H2/PG18 stopped at their required prerequisite, before Maven/tests.
The added Customer coverage moves the unchanged Station case from520–582 to581–643.
Body SHA256 `6244a25fae1f2b37e20791749b5fd3ae1836b64c08f5a3f9fee00235fe9b8882`
is identical to actual develop, and the allowlisted range remains exactly63 lines.
Only the literal classifier fence and its own boundary/privacy fixtures shift61;
foreign/ambiguous/out-of-range frames still return null, and Customer diagnostics
still disclose neither raw messages nor HTTP comparisons. No assertion, test
identity, required check or skip policy is removed.

Causal local source-fence test RED reproduced, then relevant Windows checks11PASS
with one host-denied symlink skip retained. The exact CI discover command on Linux
then PASSes250/250, zero skips, 83.721s; all2270 source inputs are unchanged,
owned container absence verified. ProofSHA256 `edfe404a6a5168b853f14554934f96d76e577fe00567a7fa487c4fd3ad038eea`.
The first local Linux harness had wrapper-fixture failures because its temporary
mount was noexec; an actual isolated RED/GREEN execution probe diagnosed this.
Only the owned fixture tmpfs was corrected, retaining network-none/read-only
source/cap-drop/no-new-privileges; no product/host security change. Original CI
and local failures remain retained. Product/Java/Web bytes and the earlier17PG
plus actual20-browser evidence remain unchanged; this is not a new Backend run.
A normal follow-up push requires new exact-HEAD hosted checks; no remote rerun,
old-green transfer, protected merge or full CUS-02/M5 acceptance is claimed here.


### CUS-02 full Task acceptance — 2026-12-09

[PR143](https://github.com/phamquoainam/logistics-capstone-project/pull/143)
reuses the existing Profile/Address implementation, accepted owner policy and
V11/V18. Exact candidate6d4372e passed6/6 content-qualified checks: Architecture24;
H2 1123passed/17catalog-allowed skips; PG18 attempt2 1788passed/5allowed skips,
1793exact identities and20genuine browser cases;250report guards; Mobile36;
Portable same-volume67migrations/23browser cases. Wrapper429 before tests remains
retained; one bounded failed-job recovery succeeded without changing assertions.
Normal protected merge produced actual develop4d3c7a0e, byte-equal source tree.

Premerge own Compose on25443 covered genuine verified Customers, Profile save and
reload, Address empty/field validation/two-address default displacement/edit,
foreign-owner read/write404, invalid400, explicit archive cancellation/confirmation,
reload and390/desktop layouts. Read-only PG confirms owner/version/history/receipt/
default/archive correctness before/after same-volume restart. The compatible
same-Booking genuine20-browser/PG journey separately verifies editing/archiving
its actual used source Address preserves the complete old Shipment/Quote/exact
Parcel/UNPAID snapshots. It is not a Booking created on this own Compose target
or a joined cross-database shipment E2E. Combined premerge proofa5396ce8 retains
exact component hashes and the reused5999c1ff source-bound evidence.

Actual-develop postmerge: canonical rebuild/refresh, exact retained database and
deployment, same two original Customers,5healthy services,67source-matching
migrations, unchanged effective ACL/header fences, actual Main JARb1ebb6f0.
7/7genuine browser groups PASS: canonical same-account recovery/SMTP/login,
Profile persisted state/reload, Address/default/archive persistence,390width,
wrong-owner read/write404 without change, invalid400 without write, logout.
Read-only PG business facts exactly match premerge, including Profilev2/history1,
Address2/active1/default0/history6/receipts5,0foreign addresses,0liveCustomer
sessions and0SYSTEM grants/sessions. No new accounts/Addresses/Bookings/grants.
Postmerge proof `9571b4328f67e5a1d8ee4fc8a0db10ec4ea2d4e2def32665c29e8253e3238117`;
[full record and screenshots](https://github.com/phamquoainam/logistics-capstone-project/pull/143).
Own stack STOPPED;8own and9existing19443volumes preserved. No19443 activation.

CUS-02 U01/UI01/D01/R01/N01–N03 meet their scoped requirements using compatible
genuine evidence. No new schema/ACL: fresh/upgrade delta N/A; no new Mobile flow:
native N/A. Docs synchronization changes no product behavior/config or source
artifact, so a new runtime mutation/rebuild is N/A for this docs batch; required
CI and normal merge still apply. DONE publication is SYNC_PENDING on its branch/PR
until this update is present on actual origin/develop. This is full CUS-02 scope,
not full M5, current shared M3–M4 or Production readiness.

<a id="whole-load-network-plan-20261209"></a>
09/12 OPS07 Actual Reroute source preparation: existing workflow uses actual
Ops/Trip/Orders/restriction/Network ports, verifies every Parcel and exact Shipment
selection, original unique Carrier-planned Final/current alternate to same Final,
one whole-load direct leg and immutable prior witness; no approval/movement.
11source cases PASS0skip +33byte-compatible component/Architecture cases (two-run
44identity union), proof0e2710058ca449328d3e47b08613b1abd1f50c533f37b64d9a61e6cc83cb8545.
Actual same-cohort PG18 PASS257.677s, genuine Network commands, two original Parcels,
19unchanged business digests, five-stage actual cleanup/privacy proof264c6cbdef841ea11287e1a50e879bbfa66e94d697bd6a1ed55c249363ede5cb.
Normal SDK composition keeps both PG cases (Identity575); six merged574count
expectations corrected,11affected guards PASS; first287run281PASS/6FAIL retained,
not relabeled as fresh fullGREEN. Frozen77/78/authority unchanged. ApprovalRPC2,
physical/Native/shared/CI/legalmerge/postmerge remain; see [contract](../../contracts/linehaul-transfer/actual-reroute.md#whole-load-network-plan-20261209).
### Personal completion — populated V75 to current V76 fixture reconciliation

09/12/2026, dependency-first support for CUS-05.e and the two existing Personal
completion regressions. Exact unchanged b962 / owned PG18 / fresh Web reproduces
one failure at `DeliveryAssignmentNativePostgresCases.java:103`: the populated
Personal path preserves V73 -> V74 -> V75 but calls latest validation while V76
is resolved and unapplied. RED proof `46cc42e156fb66e903c682e7936eecc2e293510ce76fcce7f33f3d75782b4ff7`
retains the failure after genuine Final Receiving and before Assignment.

Eight fixture-only lines retain both historical upgrade counts and checksum
prefixes, assert pending exactly V76, canonically migrate exactly one resource,
verify the whole prior applied history unchanged and retain latest validation.
Both existing Personal cases now PASS (2/2, zero failures/errors/skips), including
the original-record Source/Test TLS HTTP consumer. Qualification
`661b101ae24bcefb17b43ab6ed4b8f48d6125e3deb72d846ea9711343ab0c85a`
binds base b962 plus the exact fixture hash, all 2270 inputs unchanged during
execution, selected Identity five-stage lifecycle, actual owned PG/Ryuk/volume/
run-label/bootstrap absence, all credential audits and retired Native preparation
handles. The full canonical three-suite audit, installed Android and full Main
JAR/shared-target acceptance are not claimed by this selected run.

The correction is carried unchanged onto owning `feee0963` (normal SDK collector,
Nam b962 and canonical develop integration). Main/SQL/IAM/ACL/policy/catalog/skip
changes are none; nine named volumes and all shared cohorts remain untouched.
The six earlier inventory fixtures and their separately qualified eight-case
proof remain unchanged. Current-head required CI, normal integration and eventual
develop/postmerge Full DoD remain pending. A consumer on an additional reviewed
V77/V78 stream must reconcile that exact pending list and supported-version
fixture assertions without removing historical checks or admitting unknown SQL.
[Coordination and current evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7531370377).

<a id="nam151-consumer-integrated-20261209"></a>
09/12 OPS07/DEV01 ACK_INTEGRATED_SCOPED Nam151 on actualb9e41210: normal46 source,
exact pending76/77/78 and bounded storage/action guards; all pinnedV74/fresh71script
equality and old ACL/data/checksum/business assertions preserved. Original Personal
completion339.727s/HTTPS original-record consumer301.413s/storage19.870s,3PGPASS0skip,
two genuine browser upstreams, actual lifecycle/resource absence/privacy/private
preparation retirement PASS. Proofb4342ec24807eeb02fd0660636b5f7302b8242f2571a6244c3275711e13a7b10.
Main/SQL/Web/API/CI unchanged from verified Network8926; no missing Nam Personal
producer. Actual46 five-content-qualified proofd2212f84 and old000595CI retain
their source attribution. ApprovalRPC2/physical/Native/shared/currentCI/legalmerge/
postmerge remain; no DONE or new shared authority.


### Staff command response recovery — 2026-12-09

SUP-01 / affected Staff Web mutations in M3–M4. Focused assessment on owning
producer46dd identifies a critical retry-integrity gap: HTTP success with an
invalid DTO becomes RESPONSE_INVALID, so the workbench clears its pending key
although the original command may have committed. The unchanged source regression
reproduces RED; no new permission, API, Backend, SQL, policy or Native contract.

The shared Staff client now separates transport/HTTP rejection from successful
response parsing. Unusable successful writes yield OUTCOME_UNKNOWN; known HTTP
code/status and existing GET failures remain unchanged. It never retries itself.
The Personal workbench keeps the exact-case submitted input disabled and labels
it explicitly as the pre-command snapshot, rather than hiding it or claiming a
current outcome. Explicit retry retains the original key, version and payload.

Actual verification: all473 Web unit identities PASS0skip, including malformed
write, unchanged read denial and explicit403 semantics; final typecheck/lint PASS.
Actual Edge390px response-fault UI PASS confirms locked retained input, the
pre-command snapshot notice, no automatic second write and equal original retry
binding. A subsequent403 retry hides prior private detail and retains the same
pending binding for later authorized verification, without claiming the first
command did not commit. This browser uses intercepted transport fixtures, not genuine business
or PostgreSQL E2E. Initial incomplete-history fixture failure and the later actual
unknown-form RED are retained separately; no parser guard or assertion was removed.
Source/Test proof `ba1d0c54676ac6289528c4e1b3054296a3ef4b76aa9b48176082ec6874a3f7a4` binds exact source inputs and owned
loopback server absence. UI/Backend/schema/runtime-policy mutations on19443/5743
are none; nine retained volumes/cohorts remain untouched.

This small corrective output does not close full SUP-01, IAM-02, M3 or M4.
Attachments/SLA and full Support/owning workflows still require their applicable
policy and genuine evidence. Current-head required CI, normal owning integration,
develop merge and postmerge verification remain pending. Canonical status note is
synchronization pending until merged; existing historical evidence is preserved.
[Current dependency handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7531370377).


<a id="actual-reroute-rpc2-v79-producer-20261209"></a>
09/12 OPS07/CUR06 accepted bb5 Actual Reroute producer: V79 adds only RPC2 and
retained metadata/open-work extensions over frozen77/78, exactly2Runtime reroute
EXECUTEs, no new storage/ref/role/ACL/window authority. Native original-key probe
savepoint and read-only validation exception block keep the actual root-XID
receipt/audit/commit proof; public pre-write and recorded lifetimes remain closed.
Whole-load actual Orders/Network preparation preserves immutable booked AREA,
Carrier-planned Final/witness, original Trip/Manifest/Seal/assignment and custody.
36Java PASS0skip (14adapter+11workflow+11Architecture), canonical schema4PG proof
88a83b63 and same-cohort canonicalV79 genuine approval258.543s/1PGPASS proofb552c61f,
actual5stage/owned resource absence/credential audit qualified. Expiry rollback,
replay/recovery/history/routing-after-commit and genuine Network open-work denials
are verified. Full287Linux result remains283PASS/4finitefixtureFAIL; exact4affected
inventory fixtures corrected/rerunPASS, all old denial/assertions preserved.
Source-ready RPC2/metadata increment only; route-aware physical/incident/HTTP/UI,
Courier-held/new-report/race/alternate Receiving, Native, changed-head requiredCI,
legal merge/postmerge and fulltask/sharedDoD remain explicit. NamedtargetsCLOSED.

<a id="actual-reroute-v79-inventory-remediation-20261209"></a>
09/12 OPS07/CUR06 V79 migration composition regression:8test files correct only27
positive latest/upgrade counts and2finite version lists to77resources. Preserve all
historical targets/checksum/rows/ACL/owner/zero-rerun assertions and test IDs; no Main,
SQL migration, permission or target delta. Current causal RED expected74/actual77;
affected100PG run retained99PASS/1cold-listFAIL/0skip, then only that list corrected
and closure2PG PASS/0skip.101distinct affected cases covered by unchanged-body/source
compatibility, actual five-stage/owned cleanup/bootstrap/credential audits, not an
invented all-green full rerun. Final source proofca30d247; closure proofef9bb96d.
Existing4f5/6content-qualified checks remain attributed to4f and PG stays separate;
new-head CI/route-aware physical/Native/legal merge/postmerge/fullDoD remain open.
Task Directory status unchanged, synchronization pending normal develop integration.

<a id="actual-reroute-native-read-component-20261209"></a>
09/12 OPS07/CUR06 typed route-aware Native read component: separate immutable Trip
and effective-route projection, default-unavailable ports, same existing6arg closed
reader, strict complete data/cursor validation and native physical/thread/private
commit fences. Unsupported old SQL mode fails UNAVAILABLE. Initial34Java+6guards
qualified; latest8run7PASS/1Mockito restubERROR retained, exact1closurePASS after
test-only restub fix. SQL mode producer/HTTP/UI/physical V80 still PENDING; no new
EXECUTE/storage/IAM/target/window. Separately fix only reviewedNative schema set
through79, full genuine original-route Release/POD/CustomerTracking1PGPASS341.582s
0skip proof8411835b, originalProtectedSessionCredentials still used. Required
new-head CI/normal integration/postmerge/fullreroute/sharedDoD remain open.

### SUP-01 original Staff receipt recovery — 2026-12-09

Accepted Ticket V1 requires unknown writes to resolve through scoped receipts.
Contract-only b88d00d6 specifies the additive original-actor Staff metadata read;
Nam owns Orders/HTTP/client, Hoang owns the existing SUPPORT transport match.
Baseline actual PG/current-filter-chain RED20fa512c reaches expected200/actual401:
unsupported Staff path is correctly denied before handler. All1452source inputs,
selected Identity five-stage/actual owned PG-Ryuk-bootstrap absence and credential
privacy were verified. This is not a reason to manufacture a request context.

Own implementation reuses existing Receipt rows/DTO/SELECT, current issued Staff
admission, Support lock and current TRIAGE or HANDLE+exact assignment. It reads
only actor/operation/key-bound original metadata, never current Ticket data or
write authority. Customer routes and original snapshots/ACLs stay unchanged.
Client/UI verifies exact operation/target/result version with GET, loads current
case separately, and cannot infer noncommit from404 or create a replacement key.
Known denial hides private cached data; no automatic write retry.

Actual local477unit identities and4Edge response-fault/receipt cases PASS0skip;
current own Main24Architecture PASS reused unchanged, full typecheck/lint PASS and
final Java test compilation PASS (build only). Browser cases use intercepted API
fixtures; genuine new HTTP/PG positive and full SUP-01 are NOT claimed. Consumer
PG tests keep actual Staff guard/context and all prior assertions; they must be
run against Hoang's real additive matcher, with wrong actor/current permission,
immutable receipt and no read-side business effects. No default/mock/escaped
context or Customer fallback substitutes for that dependency.

Own-source proof `f9e2f6e72f34582dd7670535955808c4936f2047523405dfcab7dab2048da57e`. Existing test-lock harness
failure and duplicate test-local compile error are retained/corrected, not hidden
as successful execution. No new JUnit catalogue IDs, table/migration/ACL/permission,
issuer, principal provisioning on shared targets or activation. Current PR152/eed
CI stays separate/frozen. Full SLA/attachments/Agent scope, required CI, legal
integration/develop merge/postmerge remain mandatory. Task synchronization pending.

<a id="identity-support-receipt-hook-20261209"></a>
09/12 IAM shared SUPPORT receipt correction for Nam SUP-01 (request b88): existing
Staff chain gains only the exact own-command receipt path and GET ASSIGN/TRANSITION
predicate, retaining all issuer/session/purpose/default-off and currentness controls.
No Orders writer/reader, DB permission, authority, target, grant or window change.
Canonical own-command access and key/query checks remain in Nam's owning handler.
RED on unchanged predicate; 61/61 Java guard/configuration/security/Architecture
PASS0skip after correction, including actual production Spring matcher/default-off
before-controller behavior. One finite guard case is added to H2/PG inventories;
all inherited IDs and declared skips remain. Source/Test handoff only, not full
SUP-01/IAM-02/M0 or shared runtime/CI/merge/postmerge completion.

<a id="dev01-credential-audit-read-once-20261209"></a>
09/12 DEV01 Platform bounded CI-auditor I/O remediation: retain every database,
issued Native and Customer-control credential parser/deny rule; pre-encode all
accepted values and read each completed diagnostic once, keeping one file in memory.
Causal512DB+1Native+1Customer regression observed514reads EACH of2files; new source
reads each once and still rejects first/last DB, Native/Customer secrets in the later
file plus read errors. Focused4PASS; full289Linux guards PASS0skip217.335s, all287old
identities plus2new tests, source frozen and actual owned container absent. No Main,
SQL/IAM, workflow, test skip, deadline, timeout or gate change. Source proof below is
scoped I/O evidence, not proof that post-Maven Python caused the reported8812s Maven
or140.227m Identity testcase tail. Genuine-case profiling remains independent;
new-head CI/normal integration/postmerge remain open. Named targets CLOSED/cap43.
Evidence SHA256 `90897d3f56f3bf6d946ddab08e9c56770746b3a320f5ae186051792fab5fcfc9`.

<a id="dev01-process-dummy-bcrypt-20261209"></a>
09/12 DEV01/IAM owning Main performance remediation from actual private JFR:
main test-thread1073ExecutionSamples included893BCrypt.key leaves;357owning frames
ProtectedSessionCredentials constructor,448verify,95invitationhash. SocketRead4.622s.
First genuine case258.305s failed at an unreviewedV79 Native fixture, not auth; full
current79 fixture closure later341.582sPASS with ORIGINAL Main, proof8411835b. These
are different failed/completed paths and not a controlled latency comparison.

ProtectedSessionCredentials now derives one process-random non-authenticating dummy
BCrypt12 verifier. Every valid stored-verifier comparison and unusable-verifier
BCrypt12 attempt remains; return still requires usable verifier. No password/success/
permission/session cache, enrollment-round reduction, token entropy, admission,
DB/IAM/timeout/skip/workflow or environment-activation delta. Causal constructor RED
observed unnecessary encode; missing-verifier full-cost denial alreadyPASS. NewMain
81Java PASS0skip (26session/44production-security/11architecture), genuine3PG PASS
wrong-password quota/disabled-realm denial/native SDK original-scope revoke; actual
5stage/PG-Ryuk-volume-run-label absence/allcredentialaudit qualified (f1ee6207).

Full289guard run retained288PASS/1finite catalogue-orderFAIL; after order correction,
4affected guards exposed the separate old24-unit literal. Correct only24to26 and
final4catalogue/negative guards PASS0skip. All original identities/assertions retained;
no relabelled all-green full run. Current-head CI/owning integration/postmerge and
fulltask/sharedDoD remain open. Named19443/5743 CLOSED/cap43 unchanged.
Final source/test binding `1752247029bc9edf319ab576aa07b286da07b248ba7852d0c45c3a915296cdfd`.


09/12 Triet resume: actual PR138 advanced to b2c3985b; normal composition now includes private multi-cohort collector8ed6, standalone Nam b962/PR150, populated V75→V76 Personal fixture46dd (peer2/2PASS/proof661b101a, original RED DeliveryAssignmentNativePostgresCases:103), and standalone process-local non-authenticating BCrypt12 dummy062. Legacy real password comparison/currentness/realm/receipt checks remain; original Mobile tree equals a256/b1. Unused a256 source/JAR17helper/leaf/APK preparation is SDK-CLOSED with authorityExpiresAt=null, no cohort-consumed marker/DB/principal/listener; p12/private handle retired and all artifacts preserved. No old tuple is retagged or reopened. N01/781 installed coverage already has peer ACK_INTEGRATED_SCOPED2ca39833. Final composition tests/currentCI/new exact Native tuple/legalmerge/postmerge/fullM0–M6 remain open.

<a id="ops07-v80-native-route-read-20261209"></a>
09/12 OPS07/CUR06 approved actual-reroute V80 read producer: existing six-argument
Native RPC gains LIST_ROUTING_2/DETAIL_ROUTING_2 with strict original/effective
projections; exact current Courier/assignment/both endpoints, whole-list validation
before pagination and private transaction-currentness checks retained. No extra
RuntimeEXECUTE/table/IAM/policy activation or physical mutation. V77/V78/V79 frozen.
Genuine Native admission + Orders expected labels/context/approval closure2PGPASS
0skip; original schema2PASS reused from retained4run2PASS2fixtureERROR. Test-only
Orders enable flag corrected; no product safeguard weakened. Populated79to80
OID/ACL/owner/role/data/checksum preservation and seven inventory guards qualified.
Actual selected five-stage/owned PG-Ryuk-volume-run-label absence/allcredentialaudit
PASS. [Contract/current limits](../../contracts/linehaul-transfer/actual-reroute.md#v80-explicit-native-read-sql-producer--2026-12-09).
Source/test only; HTTP/physical/installedNative/currentCI/merge/postmerge/fullDoD
remain. Task statuses unchanged, SYNC_PENDING via Draft146; named windows CLOSED.
Evidence `f2304e3eeaec670a82992ee7159c9cfb7b483e05735f2814ed8caf3e26e9a6b9`.

<a id="ops07-routing2-http-read-20261209"></a>
09/12 OPS07/CUR06 source/test HTTP read increment: same two Courier GET routes
select ROUTING_2 through actual Spring mapping, keeping legacy selectors unchanged.
Workflow adds immutable expected labels via existing Orders port in whole ordered
<=100 batches; original route/effective route/ETag/exact set preserved. No new
permission/RuntimeEXECUTE/ingress/purpose/flag. 32Java and9guards PASS0skip; actual
source hashes and owned guard-container absence qualified, proof95998e103a70df3051315a5159f9288175bb6a1427864378445721779503f5cf.
Full Main HTTPS/PG, installed Native, physical reroute, finalCI/merge/postmerge remain;
source-ready only, task status unchanged/SYNC_PENDING through Draft146.

<a id="ops07-routing2-genuine-main-read-20261209"></a>
09/12 genuine source9df route-aware Native READ producer: actual packaged Main
JAR0ff18570/2392exact Main entries,17helper4ce7144f plus3new compiled consumer classes,
fresh exact leaf04576142. Same real upstream/Trip/approval records; actual native
login/JWT/HTTPS/list/detail/ETag/whole Orders labels, original/effective route split,
unknown404/duplicate400/legacy503, genuine IAM revoke401/fresh-login endpoint403 even
past cursor and logout PASS. Owning approval1PGPASS0skip269.199s; original deadline
retained, descriptorCLOSED, Main process/settings/keystore/handle retired; exact
5stage/actual PG-Ryuk-volume-run-label absence/allregistered credentialaudit PASS.
[Source, tuple and limits](../../contracts/linehaul-transfer/actual-reroute.md#genuine-main-httpsjwtpg-read-acceptance--2026-12-09).
Proof19b816d357328528cd0395c532da9f9b0f0a831df939b44a065b1f54850c5cf9.
PRODUCER_READY_SCOPED for READ only; targetCLOSED. InstalledNative/physical reroute/
fullCUR06/M3M4/currentCI/merge/postmerge remain; task status unchanged/SYNC_PENDING.

<a id="ops07-v81-legacy-reroute-paging-20261209"></a>
09/12 owning CUR06/OPS07 actual-reroute REMEDIATION_REQUIRED: enabled legacy
Handover(Courier/Ops), Transport and Receiving(old/newSite) lists could return
unrepresentable/checked-empty data past cursor. Genuine5assertionRED1FAIL0ERROR
0skip262.065s retained. ForwardV81 only3existing reader bodies, current native/Site/
phase admission then existing reroute guard before count/paging; same OIDs/ACLs,
no new Runtime authority/schema facts/custody. Fresh81/populated78to81 and genuine
approval/Native5denials3PGPASS0skip; populated79to80to81 role/ACL/rows/checksums and
zero-rerun preserved. Nine guardsPASS0skip; actual owned resources absent/credential
audit qualified. [Evidence/limits](../../contracts/linehaul-transfer/actual-reroute.md#v81-legacy-phase-list-integrity-remediation--2026-12-09).
GREENf8cb10c966e7b6e4242b01e56cff4a1900e38d9a489e6476191604646b9037a9;
RED54efa6d5aa3ac9e25320a1805a20e837763c068e55251e6eb771d337037f34f6.
19b read-v2 Main proof remains its own tuple; not proof of physical/Android/fullDoD.
Versioned physical producers/finalCI/merge/postmerge remain, task status unchanged,
SYNC_PENDING through Draft146; namedwindowsCLOSED/cap43 unchanged.

<a id="ops07-v82-route-bound-handover-20261210"></a>
10/12 owning OPS07/CUR06 actual-reroute Handover SOURCE_READY_SCOPED: V82 and
same-entrypoint view=ROUTING_2 Java/workflow/HTTP preserve original route/Seal/Booking,
require exact current route/Trip proof, version-bound immutable scans/confirmation,
and only final Ops confirmation after both sides transfers the exact2Parcel set.
Original-key replay precedes fresh Inventory coverage and never repeats movement.
No new RuntimeEXECUTE/IAM/purpose/table/column/target activation. Existing79migration
bytes frozen.34component/HTTP/Architecture PASS0skip (cdf2d711);9finalLinux guards
PASS0skip/actual container absent. Canonical default genuine case PASS0skip includes
fresh metadata preflight and actual populatedV81to82 before physical handling:
14helpers private/3body replacements/2unique revisions, existingOID/owner/ACL/roles/
members/defaults/columns/otherconstraints/history/business rows preserved.
[Contract and exact scope](../../contracts/linehaul-transfer/actual-reroute.md#ops07-v82-route-bound-handover).
Canonical proof699b682b37351811ac1b42b8b622a2ee0828bf7470b3cf8dc3adf4abb126b843;
compatible2schemaPASS reuse explicitly retains preceding2PASS1test-helperERROR5168441b.
Actual5stage/ownedPG-Ryuk-volume-run-label absence/allcredentialaudit qualified.
MainHTTPS/Ops/installedNative and route-aware Transport/Receiving/incident/onward
frozenFinal, finalCI/legalmerge/postmerge/fullDoD remain. No DONE tick; parent status
unchanged/SYNC_PENDING via Draft146. Named19443/5743 CLOSED/cap43 unchanged.

<a id="ops07-main-handover-web-routing2-20261210"></a>
10/12 route-aware Handover packagedMain consumer sourcee00/JARdb306 now genuine
NativeJWT+Opscookie/CSRF/HTTPS/PG1PASS0skip298.181s, proofe3f0ecb9; exact physical
custody/receipt/replay/denial/revoke/cleanup verified at that original tuple only.
Owning Ops Web ROUTING_2 source adds current/original destination separation,
captured original-command route proof and strict projection/currentness rejection;
TypeScript/ESLint,15parser/legacy +6Edge presentation fixtures PASS0skip,
prooff5cbb908b3ed8f6d24059989ecd97ccd73ccc8f7534ae92eaf0cc3aea5965ef8. [Evidence and remaining fullDoD](../../contracts/linehaul-transfer/actual-reroute.md#ops07-main-handover-web-routing2-20261210).
No genuine browser/Main/PG or installed Native claim from intercepted fixtures;
route-aware Transport/Receiving/incident/onward Final and finalCI/merge/postmerge
remain. Parent IN_PROGRESS/SYNC_PENDING preserved, no shared target authority.


<a id="ops07-v83-route-bound-transport"></a>
### OPS07/CUR06 routed Transport — source/test only, 2026-12-10

Same closed Runtime wrappers and shared core V83;8private helpers/3old bodies,
no Runtime/IAM/schema authority expansion. Effective route distinct from original
Trip and immutable historical departure/arrival route. Mandatory genuine approval
case executes3full upstream cohorts at ASSIGNED/HANDOVER_CONFIRMED/IN_TRANSIT,
1PASS/785.026s/0skip; staged rollback/current endpoint-before-cursor,
replay and original DEPART history verified,2Courier-held/1movement/0Receiving.
Proof863c0935e9a956e618ae94fd595a53220ece3301baf40e9d61c85bf2ede7de55; actual cleanup/full registered credential audit PASS37201176.
Compatible2schema/39Java/9guards retain their original bindings, not full new-headCI.
[Wire, authority, failures and remaining genuine runtime/FullDoD](../../contracts/linehaul-transfer/actual-reroute.md#ops07-v83-route-bound-transport).
No Task DONE; SYNC_PENDING via Draft146, named targets CLOSED/cap43 unchanged.

### MER-04 multi-row acceptance resume — 2026-12-09

Reused existing PR58/841ff622 and normally integrated canonical developfed43070.
Only prior two-row acceptance intent and evidence are carried; runtime Main/API/
DB/ACL/permission/contracts/CI/timeouts remain canonical unchanged. Upstream
Facilities observer/test and all20browser identities retained; both histories and
old FAIL evidence preserved. No obsolete administrative chain is reactivated.

Actual3PG/20real HTTPS-PostgreSQL-SMTP browser cases PASS0skip, two valid imports
explicitly booked and PDF barcodes bound to exact persisted Parcels, invalid row
unbooked, source/replay/current-scope/late-rollback and original final assertions
PASS. All1510inputs unchanged, selected Identity lifecycle/actual owned cleanup/
credential audit/nine named volumes verified. Controlled Source/Test actor setup
is not a new Merchant-admission/shared19443/M5 E2E. Build/typecheck/lint PASS.
[Current scope and preserved history](../implementation/business-bulk-multirow-acceptance.md#current-resume--2026-12-09).
Proof `1c4bdd071ee9a9d7a9076fd6868e5e038b86c4aa5bbc33fbcaee18e86a2cf137`. Required final-headCI, protected develop merge and
postmerge/full-task verification pending; MER-04 TESTING, synchronization pending.


### MER-04 source-bound diagnostic fence — 2026-12-09

Preserved initialfdc red250guards/one stale Station-line assertion and the dependent
unexecuted Backend jobs; independent PortableWrapper429 remains red history.
Fixed the exact literal-case boundary using bounded fixed-checkout source discovery,
not broader numeric ranges or report-controlled source. All250guards remain plus
2shift/unavailable/ambiguity regressions; Linux252PASS0skip,2272inputs unchanged,
networkNone/read-only and owned-container absence verified. Runtime Main/UI/SQL/
HTTP tests remain byte-identical, so prior3PG/20actual HTTPS-browser/PDF acceptance
is reused, not rerun or retagged. Compatibility `050743bb41b623213344ccbe9eda9557f46962ab1926a7255517e820979e4f44`.
Required suites, assertions, timeout and security/disclosure stay unchanged. Current
headCI/normal develop/postmerge still required; Task remains TESTING/sync pending.

### Native auth touch target retrospective — 2026-12-10

Triết, CUR-01/CUR-06, [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144).
Actual developb7 quality lock is normally integrated atb123d31a; both diagnostic
helpers and all evidence are retained,59affected diagnostic guards PASS. Master
M0–M6, Accelerated Execution Strategy and Full DoD stay unchanged; retro audit
includes completed owned screens. Public Website is strictly excluded.

Actual540x1200/density210, installed03bba APKf8263f1c guest navigation and fresh
sequenced UI snapshots measured secondary recovery/activation targets19dp high,
versus primary48dp. `ACCESSIBILITY_GAP` and `DESIGN_INCONSISTENCY`: unstyled
secondary Pressables and legacy per-screen blue literals. Smallest remediation
maps existing workspace orange#ff7a00/navy#0b2d5b and neutral roles into one Native
foundation, reused by Login/restoring/shell. Buttons/fields have48dp minimum;
secondary actions wrap, expose button/disabled semantics and pressed feedback;
primary retains its accessible name and busy state while sending. Existing labels,
input/privacy/currentness/session/operation-key logic and canonical nav stay intact.
No new Web DS/library, decorative dashboard, business source or authority delta.

Lint/typecheck PASS. Initial full Mobile run175PASS/1timeout across176identities
retained; isolated unchanged Auth suite11PASS2.382s, failed first case now472ms
under original5000ms. Same four source-file digests verified across both runs;
all existing176identities covered, no assertion/timeout change. Source verification
also checks contrast: muted on white4.697:1 and white/navy13.631:1; restoring
text on the neutral canvas uses ink, avoiding the muted/canvas4.341:1 pairing.
This final token-only adjustment does not change auth behavior. Source verification
does not replace updated installed Native touch/keyboard/error/navigation/visual
acceptance, populated owned-screen audit, current required CI, legal merge and
postmerge. These remain open; no Task/Milestone or Professional Product Experience
completion is claimed.

Exact03bba previous-source six checks are independently content/digest-qualified:
289guards,H21393+17allowed,PG2084+5allowed and20real HTTPS/SMTP/PG Browser cases,
Architecture24,Mobile176/15+29trust/Hermes650,Portable74GitCRCs/cold==same-volume
restart/5healthy/least-privilege/headers/genuineBrowser. Proof52174121; original
Portable429 and one failed-job recovery preserved. They are not new-head CI.
Handling executionbeb5408d ended before Native callback/authority: own launcher
NODE_OPTIONS was correctly rejected by S003CustomerBrowserRuntime.node. Original
expiry stayed null; CLOSED/exact5stage/actual ownedPG-Ryuk-volume-run-label absence,
all-credential audit and private retirement verified (0796297f). Fix the next
launcher environment; never weaken the guard or reopen/renew the closed tuple.
[Full handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7572323241).
Previously ACKed N01/781 criteria are retained without duplicate execution;
handling pending/original404/retry/afterOps and full five-platform acceptance remain.

Actual47db Native follow-up: APK6dcf4058/17helper93eb8689/leaf2c3f4156 and actual
Metro039fb1d2 verified. Targets are48dp at font1.0 and49.52–53.33dp at font1.3,
with genuine recovery/activation navigation and wrapped secondary actions.
These criteria pass (6395a683); actual visual review found a separate
`USABILITY_DEFECT`: Android keyboard obscures the primary CTA after validation
adds content. The old Android `KeyboardAvoidingView` had no behavior, while this
Expo edge-to-edge window does not resize. Set the existing view to `padding` on
both platforms, following the current Expo keyboard guide; no new dependency,
API, permission, form logic or navigation change. Original screenshots and scoped
target evidence remain; whole auth UX remains remediation-required until fresh
keyboard-visible/error/large-text checks pass. Unused47db SDK was owning-CLOSED
with null authority/no consumed marker; handle/p12 retired, all artifacts retained.
No Native business callback or cohort ran. Mobile47db CI is independently
content/digest-qualified (cffd75ed):176/15,29trust,Hermes651/1879744B; do not retag
it as CI for this subsequent keyboard correction.

<a id="ops07-v83-main-transport-20261210"></a>
### OPS07/CUR06 genuine Main routed Transport and canonical integration

Main5d7/consumer6b70/JAR9484205a,2410exact entries; one same-record genuine
Handover→DEPART→ARRIVE HTTPS NativeJWT/OpsCSRF/PG casePASS286.693s/0skip,
2events+2Transport receipt-audit pairs/unchanged2Courier-held/1movement/0Receiving.
Original key/history/currentness/revoke/denials/privacy/actual cleanup PASS,
proof96fa7a10d43bd53bb15d7f635f46b80832a7ec89f9a2b89b50eb5772369c095d.
First failed Main cohort lacked83; retainedff3c736d, fixed fixture only. Normal
canonicalb7 mergeeb92 preserves both histories/guards and actual68LinuxPASSaa003d4b.
[Exact binding, limitations and remaining FullDoD](../../contracts/linehaul-transfer/actual-reroute.md#ops07-v83-main-transport-20261210).

<a id="professional-experience-owner-amendment-20261210"></a>
### Professional Product Experience — Owner Master Goal amendment, 10/12

Owner explicitly retains fullM0–M6/Accelerated Execution/FullDoD and adds retroactive
actual Browser/Native UX+UI review for every owned actor-facing screen, including
DONE, plus remainingM5M6 and final five-platform acceptance. Canonical AGENTS and
full UX/UI Standards at actualdevelopb7 are normally consumed ineb92; no Public
Website change, new authority, milestone/governance or unsupported compliance claim.

Owning Operations routes are actual OperationsApp /ops/login,activate,station,
inventory,sorting,manifests,transfers,handovers,receiving,linehaul-incidents,
delivery-eligibility and delivery-assignments/release; Administration routes use
AdminApp/PersonnelSecurity/Network/Workforce/owning dashboard. Inspect actual current
role/resource states and genuine integration before declaring each reviewed scope
compliant. Nam/Triet retain their owning Customer/Finance/Native responsibilities;
shared internal patterns reuse existing iw-orange#ff7a00/iw-navy#0b2d5b foundations.

First evidence-based retrospective: actual genuine88 Browser desktop+narrow
handling screenshots e3560fb3/19aea998 match the qualified original runtime; current
handling panels/internal shell/CSS remain byte-identical. They reveal a
DESIGN_INCONSISTENCY: report/history mode switches use unstyled default buttons;
and a USABILITY_DEFECT to address: historical command/recovery status and current
resolved case/queue compete in one hierarchy with prominent full technical keys.
Preserve every original result/key/required field, clarify current vs original
receipt, use existing internal action/tab patterns and progressive disclosure.
Fresh affected genuine Browser+API/PG/responsive/keyboard verification remains;
these retained screenshots are not a new runtime or all-screen UX acceptance.
Prioritize those workflow clarity gaps and current Receiving producer ahead of
nonblocking polish; preserve valid screens/evidence and do not reset Task states.

### Incident handling retrospective closure — 10/12

Actual e7b8adb6 Browser/Main/PG remediation closes the specific unstyled-mode,
current-vs-receipt hierarchy and keyboard READ-focus defects above. Fresh real
four-command same-case flow and screenshots1440/1024/390, immutable v2 receipt vs
current v5, five events/four receipts-audits,18 unchanged physical/commercial hashes,
source/JAR/helper binding and genuine cleanup/privacy PASS. Qualified proof
`d04f8bbce0ed2fb271339731f286a239f85571271287c2d219419c9ab4caf9b5`; causal first failure05f6e5a3 retained. Four separate intercepted
regressions and nine Java preparation cases have their own attribution.
[Exact scope and remaining acceptance](../../contracts/linehaul-transfer/incident-report.md#incident-professional-experience-20261210).
This is one owned screen, not all M0–M6/Native/five-platform compliance. Shared
Design System reused, Public Website excluded, P0 routed Receiving continues.

Genuine Personal V83 fixture regression separately closes at30346788,1PASS0skip
331.299s/all1780inputs frozen/actualcleanup+credential auditPASS;
proofbf0ba439c7885327f42b222b56c18d642c8206c60e2301319903d4b095aa26f3. First old82allowlist failure0dc10a6e retained, smallest reviewed-set
fix/no MainSQLPOM change. [Exact scope](../../contracts/linehaul-transfer/actual-reroute.md#personal-reviewed-v83-regression-20261210); not camera/Native/fullM4.

### Receiving explicit route-aware component continuation — 10/12

OPS08 existing API/JDBC/workflow/HTTP now prepares ROUTING_2/current destination/
captured arrival/original-key history without replacing the physical engine.
42componentJavaPASS0skip/c0bdecf490108da041e14d9c2652478eaf0d3eeb23f7ba09389bb8b7307eeacc; first Mockito fixtureFAIL retained/corrected.
9Linux inventory/negative guardsPASS/1b75b6a2829a42e733df4a50a4b0cb894316551994c02d982611a6c0e6268788, actualcontainer absent and old
identities/skips retained. No SQL/runtime producer claim; coordinated V84 candidate
is private/unapplied. [Contract and remaining acceptance](../../contracts/linehaul-transfer/actual-reroute.md#receiving-routing2-api-component-20261210).

### OPS08 V84 genuine route-aware partial Receiving producer — 10/12

Same actual Booking→Handover→DEPART→IN_TRANSIT reroute→ARRIVE→partial Receiving,
1PASS0skip270.431s, one new Site-held/one same Courier-held, replay/recovery/stale/
wrongroute/unknown404/rollback/immutable parents and actual cleanup/privacy PASS.
Qualifiedc30c468cc034a7203d318f0d0dd35a20a1a2dc2a72c01d54fe37b885696a494f; fresh+genuine83→84 schema91982808, unchanged SQL raw87dc7744/published GitLF7e62e53d,
seven private helpers/three old bodies/zero new authority or table/column/constraint.
Dedicated exact partial expectations preserve old zero-Receiving consumers and
every first failure. Nine Linux negative/inventory guards PASS after one metadata
boundary correction. [Source/readiness/remaining acceptance](../../contracts/linehaul-transfer/actual-reroute.md#receiving-v84-genuine-partial-20261210).
API/SQL producer readiness is scoped; actual Receiving Web/Native, onward frozen
Final/Eligibility, currentCI/legalmerge/postmerge/fullGoal/professionalUX remain.

Personal current84 compatibility closes separately: existing genuine two-leg
Receiving→Assignment→Release→Orders terminal case1PASS0skip329.083s, all1783
inputs frozen/actualcleanup+credential auditPASS, proof37d9eed9172efc19d0c739de6a4534a8f38f657ffa6b03c390fcd0708d5c71c1.
First stale POD test reviewed-set83 FAIL9b1f9bdc retained; only explicit set/history
adds84, no product/SQL/authority change. [Scope/remaining](../../contracts/linehaul-transfer/actual-reroute.md#personal84-compatibility-regression-20261210).

### OPS08 genuine Web/Main/PG and gap-driven UX remediation — 10/12

Source d61c079d, one owning Java test invoking one actual Browser case
PASS0skip283.072s, Main JAR58005400/PG18/same genuine upstream Trip. Four real
Receiving commands, lost-response same-key recovery/reload/current destination,
exact1Site+1sameCourier hold/one receipt-item-movement/MISSING/four audits,
wrong-route/stale/foreign/unknown denials and storage/logout privacy qualified
713840fb3c5b1b533fb7ad26327faf4cc66c3d846bd86aa9773bbbe8e221f2d3; actualcleanup/credential audit a0bffbda, first test-config/CSRF
failures19fff49d/53888f9a retained. Three actual1440/1024/390 images viewed/hash-bound
show a real remaining controls/table/narrow-action UX gap. Reuse existing shared
Ops pattern and already-admitted Site directory; no Public/new palette/engine/
authority.9affectedUI fixtures plus lint/types/build/Java compile pass; actual
post-remediation runtime/visual acceptance remains. Prior scan-focus6RED→9GREEN
proofd457e508 and22Node proof609f2f9f retained under their original attribution.

Nam V84 actual scoped ACK e4→localb4d3b147/50Java received, not a new Host.
Owning c3d6d127 immediately corrects ONLY adjacent two PG catalogue-name literals;
same methods/totals/assertions/skips. Own source-order RED reproduced and13Linux
PASS0skip20.818s, frozen inputs/actual containers absent/nonroot/readonly/nonet,
proofed27aad8720c1daea3b25040d732fb7405e096c1ad079600f26484b2398e113f. No unchanged-source CI rerun requested.
[Detailed source, runtime, visual gap and remaining FullDoD](../../contracts/linehaul-transfer/actual-reroute.md#receiving-genuine-web-ux-20261210).
Full OPS08/actualReroute/onwardFinal/Eligibility/Native/incident/currentCI/legalmerge/
postmerge/fullGoal/professionalUX remain; named windows CLOSED/cap43 unchanged.

Post-remediation882eee7c actual Browser/Main/PG PASS0skip304.854s, proof
eca4ee9d9a6101fa1cb7f577e57f2661e9b0c28132b74385a9f918848db8123e, actualcleanup/privacy65733104. All three actual1440/1024/390
captures viewed/hash-bound; shared controls/current Site labels/narrow action gaps
closed in captured states, all prior functional/negative/custody guards retained.
This scoped UX closure does not mark fullOPS08/M3/M4/all-ownedUX/fullGoal DONE.

### OPS08 complete intermediate Receiving / unfinished Carrier Final guard — 10/12

Forward V85 fixes a genuine268.528s RED: after exact2Parcel Receiving at approved
alternate Hub, Trip RECEIVED must not permit disabling its unfinished frozen Final.
Existing function body only; no authority/schema expansion or old migration edit.
Current276.297s genuine PG and10.457s fresh schema PASS0skip, same populated84→85
preservation; POD reviewed85 compatibility separately RED→GREEN and15source/portable/
finite-count guards PASS. Full Linux198 original192PASS/6stale-totalFAIL retained;
full current-head CI not inferred. Combined proofcf14a380, exact source/detailed
facts and remaining acceptance at [owning contract](../../contracts/linehaul-transfer/actual-reroute.md#unfinished-carrier-final-network-guard-20261210).
SOURCE/TEST only: full onwardFinal/Eligibility/Native/professionalUX and legal
integration remain, OPS08 TESTING/SYNC_PENDING; named windows CLOSED/cap43 unchanged.

<a id="customer-shipment-and-notice-ux-20261210"></a>
### Customer Shipment detail and Notice navigation UX — 10 December

Retroactive gap-driven increment on `feature/cus-03-shipment-detail-ux`, from
actualdevelop b7c1257a963fcc4db1c04d9b905cdd3b1f51cf81. Existing native
details/summary progressively reveals original creator/import/facility identifiers;
source/channel/reference and warehouse presence stay readable. No invented names,
new fields or API. Documents explain label semantics without asserting unverified
receipt/POD absence or availability. Reuses exactly the two-file Notice layout fix
already qualified on PR159: caption remains inside its hit target, current-state
tooltip preserved, compact mobile badge. Existing brand/components retained;
no new Design System or Public Website change.

Actual final f9f3a7b9 execution:1Java plus all20original Browser identities PASS,
0skip, real HTTPS/PostgreSQL18/SMTP and original snapshot/receipt/audit/custody/
UNPAID read-back assertions. Exact1618source inputs and15served Customer files,
canonical selected five-stage lifecycle, actual owned PG/Ryuk/volume/run-label/
bootstrap absence and registered-credential audit qualified. Four same-execution
1440/390 overview/documents images actually reviewed: keyboard Enter/open and
Space/close, no page overflow and caption within target. Genuine proof
`61efbc772c483b9dcc9595c066fbcd1b2b3d626723cd0455925cf4460dff0acf`;
combined local proof
`02d3ec6b9fecbd81a5aca561369fcbab34877a26a2f010a39b203f217e14bb10`.
Nine existing Notice UI fixture regressions also PASS, separately attributed;
loopback fixture server actually absent. Fixtures are not genuine source evidence.

Earlier3-file candidate8a/20Browser PASS and four images retained; those images
show the remaining Notice caption defect before exact source reuse. Preserved
previous Customer outputs and original test identities/assertions/deadlines.
Current increment changes only five Customer product files and one existing
Browser test. Main/API/schema/ACL/workflows/policies/Native unchanged; nine named
volumes preserved, no shared-target activation or new authority.

Required exact final-head CI, normal protected merge and postmerge verification
remain. Existing CUS-03 M1 Booking acceptance and Task status stay intact; this
is not all-owned-screen/five-platform UX, full CUS-05/SUP-01 or M0–M6 completion.
Task Directory metadata synchronization is pending until normal integration.

<a id="nam-pr160-network-consumer-correction-20261210"></a>
### PR160 Network consumer correction — 10 December

Original exact4d6a PG run48401758533/job148655066298/artifact16339132619
ZIP528eb4a729235dceeb34b8974cc166e6709b080567048cd112d05af4d6fef558
has1793exact IDs:1787PASS/1Networkfailure/5allowed. All20Customer Browser cases
pass. The deeper private CI child substep is unavailable in sanitized evidence;
local unchanged4d a6f62df7 1Java/3Browser PASS77.465s is not proof of original
CI cause. Retain failure/RCA NOT_ESTABLISHED; no blind unchanged-head retry.

Consume owning Hoang4893fab2/619126b8/d693bed9 with cherry-pick provenance:
finite Network scenario/observed-line privacy diagnostics, current compatible
source fence, explicit Coverage detail reselect and fresh completed-GET recovery.
Keep existing Customer fences/newer Task Directory metadata. No write retry,
assertion, timeout, product/Backend/API/schema/ACL/authority change. Proven helper
corrections are not asserted to be the cause of that particular hosted failure.

Corrected consumer ec25ec14:57classifier methods on Windows =55PASS+2platform
skips;9Coverage UI PASS0skip0flaky/retries0; typecheck/scopedlint/fresh Admin and
Customer builds PASS. Actual original Network HTTPS/SMTP/PG18 programme8a12d3af
1Java/3genuine Browser PASS0skip70.302s,1619frozen inputs/13Admin+15Customer
served artifacts unchanged. Actual five-stage/PG-Ryuk-volume-run-label/bootstrap
absence, registered-credential audit and nine persisted volumes qualified;
cleanup a3ec862f8b259bae303167ffa64bd9b91840452f40e04bf8fe4925027dc2d0ca;
combined proof74ee8f95a20d7b09d79818eb2fdc9741d692487bb4ee4988c3f04b6873d31f81.
Prior Customer20 UX proof61efbc772c483b9dcc9595c066fbcd1b2b3d626723cd0455925cf4460dff0acf
is reused under unchanged Customer/Backend source. Final-head CI remains required.
No named19443/5743 migration/grants/window, fullDEV01/Task/Milestone DONE or newHost.

<a id="nam-staff-scope-ux-develop-20261210"></a>
### SUP-01 Staff entry and workspace scope UX — 10 December

Actual retrospective identified misleading Local/Test troubleshooting guidance and
duplicated broken scope links: Business header linked back to Business; Personal
header led outside the Staff realm. The existing shared iw-tabs anchor pattern now
owns one Personal/Business switch with current-page semantics,44px targets and
original orange/navy tokens. Headers retain the task hierarchy and plain-language
guidance. Only four existing Staff-facing product files change. Public Website,
Backend/API/SQL/ACL/policies and develop's receipt workflows are unchanged.

Develop-based feature/sup-01-staff-navigation retains b7c1257a and does not import
the separate receipt or Operations integration branches. Typecheck/scopedESLint/
Customer build PASS. Existing genuine Staff programme5eeabd54 passes1Java/1Browser,
0skip24.894s: real SMTP activation/HTTPS/PG18, cookies/Customer/foreign-Organization/
Admin/disabled-portal denials, reload/logout/old-token401 unchanged. Additional
network-offline-before-CSRF recovery and keyboard exact Personal/Business routes,
current scope and stable actual no-scope403 pass.1618inputs/15served Customer files
are frozen. Eight new1440/390 captures are byte-identical to the eight actually
reviewed da549520 views; no page overflow. Canonical selected-five-stage cleanup,
actual owned PG/Ryuk/volume/run-label/bootstrap absence and registered-credential
audit PASS; nine named volumes preserved. Qualified proof a6e18959a6f978b2cc158312c799230de13186ba1f177b27cb2b7e14b5ed8a2d.

This verifies entry/recovery/navigation/no-scope states, not full assigned Support,
Finance workflows, all-screen compliance or shared19443 acceptance. Source has no
new authority or target activation. Current-head requiredCI, protected merge and
actual develop postmerge remain; full SUP-01 SLA/attachments/independent-agent
acceptance is not complete. Parent IN_PROGRESS, metadata synchronization pending.


<a id="dev01-official-maven-bootstrap-20261210"></a>
### DEV-01 assistance — official pinned Maven bootstrap, 10 December

PR161 d505 PG original48409323460/job148681443799 and one narrow recovery job
148828139050 fail at WRAPPER_VERSION download HTTP429 before any test starts.
Retain both failures; do not retry unchanged source again. Existing12521e52
candidate is reused on current develop: same Maven3.10.0/Wrapper3.3.4/Java21,
official ASF archived ZIP +SHA2561f6d9909266510f039f59aa0e13dcd2c66da85f043e56276e41f2918f8bddaff.
No wrapper code/workflow/settings/version/cache/timeout/assertion/skip change.

Actual cold bootstrap with empty owned home and no repository override PASS on
LinuxJava21+realunzip/nonroot/read-only executable temp filesystem, and canonical
native Windows mvnw.cmd/Java21; both execute real Maven3.10.0 after existing
checksum/TLS validation. A real official ZIP with a wrong pin in a separate
ignored copy is rejected before Maven execution (proof 160189818beb16a0732a78db3825fd4f6106a430c0abfbdf3690ef21e548573a).
Original proof aa53c0336e1813ebf5f42073cb34fbfabcad6a296b94f8683f17ec1e43ea54f1
correctly proves those cold bootstraps, but its existing-builder assertion was
bound to composed Root d7 rather than actual PR162/develop b7. Preserve that
evidence and correction: PR162 3d29 Portable job148847525300 fails at Dockerfile
line6 because the minimal JDK builder lacks unzip; Wrapper selects TAR fallback
then correctly rejects the ZIP pin. This is a source-binding/prerequisite error,
not evidence of a compromised upstream artifact. Add only the already published
build-stage unzip prerequisite; runtime stage is byte-preserved. Wrapper, version,
checksum, cold home, workflows and all gates stay unchanged. The runbook names
the prerequisite; no unchanged-HEAD retry is requested.
Corrected-source Docker prefix probe installs the actual prerequisite and runs
real cold Maven3.10.0 with the ZIP pin: PASS, proof
7f8654a108258507690ef498e8cf312381592d1fd15e6550ddc988ad9bf01ba5.
This prerequisite probe is not dependency/package/Compose acceptance; required
new-head CI and Portable verification remain.
Earlier invalid test prerequisites (missingunzip/noexec) and local GitBash TLS35
remain failures, not a general Windows/GitBash portability claim. No sharedtarget,
volume, role, grant, policy or Production change. RequiredCI/normalmerge/postmerge
and fullDEV01/sharedGoal remain; source/test readiness is not fullDoD.

PR160 corrected420 Portable job148860021619 is a separate build-stage HTTP429
while downloading the distribution, before tests; raw log SHA256
c64ef74c32ca7e6bdb2b5a361b0954edb026a147754d635643cbd9c8ef52af71.
Consume exact a8d9 Maven producer, whose corrected-source cold probe and exact
Portable cold/same-volume restart/67migration CRC/11Customer+12PublicEstimate
Browser are qualified (386652de99a3127826e6323471b237f3810aa003ab503a5d8e94dd11a4008e3d).
Mobile36/5suite/Hermes qualified separately; four Backend gates still pending.
This source consumption preserves every Customer/Network/Backend source blob and
reuses their original runtime evidence by exact affected-source compatibility,
not by relabeling prior tests as a new execution. No unchanged-source CI retry;
final merged-candidate six gates and legal merge/postmerge remain mandatory.

PR161 d505 original PG148681443799 and one recovery148828139050 remain
HTTP429/0tests failures, not PASS and not retried a third time. Normal consumption
of a8d9 official ZIP+pin/build-prerequisite producer changes only its five scoped
infra/docs files; all Staff/Backend/Browser/permission source blobs are unchanged.
Reuse actual d505 Staff5eeabd54 1Java/1Browser PASS0skip24.894s and eight qualified
1440/390 views under exact source compatibility; no new Staff execution is claimed.
The a8d9 producer's cold two-platform bootstrap, wrong-pin rejection and exact
Portable cold/restart/67CRC/23Browser are separately scoped. Required six checks
must PASS on the resulting candidate, then normal merge/postmerge; full SUP01,
Finance and five-platform UX remain open. No named target/grants/window change.

The obsolete3d Backend run48457004486 stays in progress and exacta8 run48459100045
has0jobs/pending after normal cancellation, under the same PR concurrency group.
Actual develop uses job-level always(), which GitHub documents as continuing on
cancellation: [workflow cancellation](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-cancellation).
Reuse existing published9ba5842e, not a duplicate implementation: current verify
is !cancelled() OR cancelled prerequisite, preserving failed/skipped/missing and
cancelled-guard fail-closed checks while successful obsolete verification can stop.
No required name, assertion, suite, timeout(30/30/110), permission, upload or cleanup
step changes. Linux/POSIX actual5guard tests PASS0skip0.038s on exact9e227273,
including the full predicate matrix and real Bash fail-closed statuses; proof
70378294dd1136a72d372292b570837000758dd12e22adc2d34664c3234e614a.
This is not a GitHub cancellation E2E claim. The pinned Maven/Docker producer bytes
are unchanged from qualifieda8; its Portable/36Mobile evidence keeps original
attribution. Final combined HEAD requires its own complete six CI gates.

### Routed physical V86 producer / 2026-12-10

OPS08 -> OPS09.a/DSP01: existing physical read now follows the immutable Receiving
revision/ARRIVE/as-of version after genuine alternate-Hub receipt; original paths
and schema1 remain, no new authority. Causal RED266.673s; current107PG PASS0skip
(87migration+12foundation+8genuine/upgrade), actual three-suite cleanup/privacy
57ef0156 and199Linux PASS7f7c44e4. Personal/Business original two-leg cases remain
genuine and pass. Finite reviewed84script baseline fixes stale latest expectations
without weakening historical data/checksum/ACL or unknown-script guards.
[Contract/evidence and remaining DoD](../../contracts/linehaul-transfer/actual-reroute.md#routed-current-physical-v86-20261210).
Hub remains INTERMEDIATE_SITE; frozen Final/onward completion/eligibility and
genuine Native/currentCI/merge/postmerge remain. No task/Milestone/fullUX DONE;
named windows CLOSED/cap43 unchanged, Public Website untouched.

### Shared internal focus / 2026-12-10

Professional Product Experience retrospective: actual Edge Internal navigation
focus2.613301:1 ->13.630609:1 using existing navy semantic foundation. Internal/Admin
root fix preserves selected orange, Manifest button styling and Public Website;
no duplicate DS/authority/business changes. Component before/after reviewed d25fab9c;
12parser+13UI (9Receiving/4PublicEstimate), types/lint/bundles/Java compile pass,
source frozen/server closed a6ab62b6. Genuine same-case Receiving keyboard contrast
and Main86 source binding added, actual execution remains pending at this checkpoint.
[Contract/current limits](../../contracts/linehaul-transfer/actual-reroute.md#internal-focus-remediation-20261210).
This is a scoped accessibility remediation, not full actor/Native/M0-M6/five-platform UX DONE.

### Main86 genuine Receiving / 2026-12-10

Actual d1fa8091/fresh Main JAR140371f5 with84SQL and2421Main entries:
1Java/1actual Ops Browser/Main/PG18 PASS0skip291.090s; source/HEAD frozen,
genuine upgrade83->84->85->86 preserves schema/history/ACL before Main.
Current actor keyboard focus13.630609:1, original4commands/lost-response same-key
recovery/reload/denials/privacy and exact1Site-v3+1sameCourier-v2 partial custody
PASS09858e93; actual cleanup/privacy/retired relay+p12/handles2ccfbfce.
Three current1440/1024/390 captures viewed, hashes and limits at
[scoped closure](../../contracts/linehaul-transfer/actual-reroute.md#main86-genuine-receiving-focus-20261210).
Earlier pending statements retain their historical revision attribution.
No Native/camera/all-owned/five-platform UX/fullTask or current CI/merge claim;
Public Website unchanged, named windows CLOSED/cap43. Continue frozen-Final/onward
current-leg eligibility and remaining Master Goal M0–M6.

### PR160 bounded Station observations and current genuine Customer verification — 10/12

Old d546 CI PG148872224795 retains1793identities/1787PASS/1Customerfailure/5allowed;
Station timedOut at old diagnostic catch690, with five later serial cases skipped.
That line does not prove the failed business substep. Preserve the original error:
remove awaited DOM reads from the catch, guard diagnostic filesystem writes, and
record only finite last-entered phases in the existing private Station file.
The classifier reconstructs only an approved enum, refuses oversized/malformed/
symlink inputs through existing limits, never publishes DOM/path/PII and cannot
change test outcomes. Original business operations/assertions/deadlines/retries/
case inventory and public artifact allowlist remain unchanged.

Exact3ce280567e63240582f358876ed0fbafb7b78720 normally includes actual develop0e51.
New phase privacy regression RED retained, then Linux60PASS0skip/nonroot/readonly/
networkNone and Windows58PASS+2existing platform skips/60; types/scopedlint/build
PASS. Actual29f0d3c4 original1Java/20genuine HTTPS/SMTP/PG Customer Browser cases
PASS0skip123.118s,1619inputs/28served files unchanged; actual five-stage/credential/
owned PG-Ryuk-volume-run-label/bootstrap absence/nine volumes qualified19bbd402.
Proof 22a5ff33ab4349283aebe01eff37f29f48b6a33bdff92676a263346bd909ae78.
Original CI cause remains NOT_ESTABLISHED; local PASS is not a CI repair claim.
Reuse exact unchanged Customer product UX screenshots/evidence; no new design,
Public Website behavior, authority, sharedtarget or Native acceptance. New-head
six checks, normal develop merge/postmerge and full sharedM0-M6 remain required.


<a id="customer-station-logout-observer-20261210"></a>
### PR160 Station timeout: finite logout/context observation — 10 December

Exact39 PG48485545236/job148944180984 terminalFAIL, artifact16378416281/
150d79d3. All1793expected IDs verified:1787PASS/1CustomerBrowser wrapper FAIL/
5allowed. Actual20Browser inventory:14PASS/StationtimedOut/5SKIP. Syntheticmerge
e6985parents/tree match39; safe classifier lastEnteredPhaseLOGOUT,line706
`finally await staff.close`. This narrows location, not the primary cause.
Failure proof870a8dd9 and raw private log4e266de1 retained; no unchanged-head retry.

Same local genuine programme with passive finite logout-step/cleanup-state/
operation-failed markers passes1Java/20Browser0skip121.760s, execution8e7b10a2.
Actual final observationANALYTICS/cleanupCOMPLETED/logoutCOMPLETE/false and
1619runtime inputs/28served files stayed frozen. All original source is recovered
byte-exact by reversing only observer statements: no business request, assertion,
case, operation key, timeout, close behavior or Main/API/schema/authority change.
Selected five-stage/registered-credential/actual PG-Ryuk-volume-runlabel-bootstrap
absence PASS94af9b74; nine named volumes retained. Actual code was local dirty
observer8089dd66, not frozen39 execution. Qualified scoped proof
96c227f0d04f93c920419a0ca4abbc1b105141e1f54fcdb4ed6da6209bdfcaf7.
Original CI cause remains NOT_REPRODUCED; no causal product-fix claim.

Classifier now retains only finite optional observer triples, backward-compatible
with oldphase reports. Missing/invalid/unknown/type-confused metadata fails closed;
DOM/path/contact/credential fields never publish, fixed4KiB reader/symlink and
case/status allowlists remain. All62Linux classifier tests PASS0skip4.842s,
nonroot/readonly/nonet/owned-container absent, including two added privacy tests.
This is diagnostic readiness, not actual resource cleanup or fullDoD evidence.
Required new-head six checks, legal merge and actual-develop postmerge remain.
MER04 actualbf4 programme also failed at Station after14PASS; Import is inside
the passed Business case, not a completed20/finalPG run. Its failure/cleanup
027af4e1 stays separate. No named window/renewal/migration/Production action.

### PR161 current Network consumer and retained Pricing observation — 10/12

Normal-consumed actual develop0e51 plus owning Network4893fab2/619126b8/d693bed9,
without changing Staff product source. Initial current95d owned e5b0ab67 failed
before Browser at TariffPublisherPostgresCases102: AVAILABLE expected/UNAVAILABLE
actual. Its1failure and cleanup96c0f173 are retained; this is distinct from old
CI e456 NetworkHttpsRuntime183 and does not establish either original cause.
Only passive DB/app clock-relation assertion text was added, with no application,
SQL, workflow, timeout, operation, assertion or authority change. Actual b53bf174
then1Java/3genuine Network HTTPS/SMTP/PG18 Browser PASS0skip73.087s;1619inputs and
28served Admin/Customer files unchanged, actual five-stage/registered-credential/
PG-Ryuk-volume-run-label/bootstrap absence/nine volumes qualified392de382.
Proof ad64a7c9d849e09fd79654ce66766178e20b826a8d38bba909d6a36d5f7e5961.
Original failure remains RCA_OPEN/NOT_REPRODUCED, not a proved product repair.
Classifier55PASS+2Windows-platform skips/57, types/scopedlint/build and9CoverageUI
PASS remain under their original source attribution. Reuse unchanged Staff
5eeabd54 acceptance; no new Staff execution or full Support/Finance/Goal claim.
Exact new-head six checks, legal develop merge and postmerge remain mandatory.
Named19443/5743 CLOSED, no apply/grants/window/renewal; Public unchanged.


Final normal composition690aac2e consumes actualdevelopbec93. Rebuilt Admin and
Customer bundles/typecheck/scopedlint PASS. Fresh original programme5878a6b8:
1Java/20genuine HTTPS/SMTP/PG Browser PASS0skip136.441s,1619inputs/28served
files frozen; all logout checks and context close complete, finalANALYTICS.
Actual cleanup/privacy ee392146, all9namedvolumes retained; qualified
0bd5eb15bfe37d5f45469758c730263b59fd552bb788d06a3206658a9951aaa2.
This remains scoped PASS with original CI cause NOT_REPRODUCED, not a causal fix.

All262 mandatory CI guard tests now PASS0skip99.866s on nonroot/readonly/nonet
Linux, using an explicitly executable ownedtmpfs after an actual exec preflight.
Initial full262 attempt had16wrapper subtest failures/exit126 on noexec temporary
files, retained as local test-prerequisite failure. All17wrapper cases then pass
6.018s on the corrected precondition; final full262 current-source run also passes.
No source, assertion, timeout, TLS, checksum or CI environment weakening.
Exact new-head remoteCI/normalmerge/actualdeveloppostmerge remain mandatory.

### Developbec93 Staff merge composition / 2026-12-10

Normal integration preserves both bef3b843 and actual developbec93/PR161 histories.
SupportTickets conflict retains unknown-response/input/replay protection and
Nam's single canonical Staff scope navigation; no business assertion is removed.
Both Task Directory evidence columns and all traceability sections remain.
Merged types/scopedlint/dual bundles PASS; Linux classifier59PASS0skip3.537s,
nonroot/read-only/network-none/source frozen/container actually absent,
proof2a22225337684364fa5eb10f638e783700168189e209992fa51813b1decf7d6d.

Explicit UI comparison retained RED: same13original cases on isolated exactbef3
source archive and merged source each9PASS/4FAIL0skip0flaky, exact same identities,
outcomes AND failure message hashes; proof
f523c038b4b243862f4e7d28ab71aea4b3b50ea8f0087d14017592d47949dd0b.
The4preexisting cases are Organization support root/API scope, foreign selector/
API scope, Claims/change guidance and legacy operations/customer denial.
This proves no new failure from the merge, not full Support PASS or an established
root cause; owner-specific test/current-contract alignment remains. All selected
Staff unknown-command/key-retention cases pass. No case/assertion is dropped.

No Backend Main/SQL, internal/Admin focus or owning Receiving programme delta.
Tariff test delta adds only passive clock observation/assertion text, no outcome,
condition/deadline/timeout change. Genuine d1fa8091 Receiving proof09858e93 keeps
its actual source attribution; this merge does not relabel execution. Required
CI must bind the new final HEAD. No Native/fullUX/fullTask/merge-to-develop claim;
named19443/5743 CLOSED/cap43, no shared apply/grants/window/renewal/Production.


### SUP-01 receipt consumer integration — 2026-12-09

Normally consumed Hoang PR154 exact549676391418b61b047336aab6d1b7955b40a5de
on Nam receipt153/677fa561, preserving both source/test inventories and traceability.
Existing SUPPORT matcher and closed GET stay owning Identity code; Orders reads
existing immutable own receipts with current TRIAGE or HANDLE/exact assignment.
No schema/ACL/permission/provider/target activation change.

Actual current-filter-chain/PG18 consumer2/2 PASS0skip: original ASSIGN/TRANSITION
receipt/version retained after closure; wrong Customer/Staff, unknown key,
unsupported operation/query and current revoked permission denied; no read-side
receipt/message/business-audit/Tracking/Finance effect. Initial run1PASS/1FAIL is
retained: the new audit assertion included two genuine operator GRANT/REVOKE
writes. V37 proves one business audit per write; corrected test asserts exactly
one for each authorized write and zero within every receipt-read boundary. No
production/status/auth assertion or historical test removed.

All1691 source inputs unchanged during the successful run, selected Identity
five-stage lifecycle and actual owned PG/Ryuk/volume/run-label/bootstrap absence,
canonical all-credential audit and nine named volumes verified. This is scoped
actual Staff filter-chain/PG, not full Staff onboarding, installed Native, genuine
Browser-to-PG Workbench or shared-target acceptance. Current merged24Architecture
PASS; unchanged477Web/4actualEdge response-fixture cases/typecheck/lint reused
with source hash equality. Required CI/legal develop integration/postmerge and
full SUP-01 remain open. Synchronization pending.

Combined source/consumer proof `274dd98c72c73142eae0b7c5566637277d888611322b8affded2e93a471ed556`.

### SUP-01 genuine Browser receipt recovery — 2026-12-09

Follow-up on frozen PR153/753fa3e, branch `codex/sup01-browser-receipts`.
The existing real Personal Support case now drops the actual committed ASSIGN
and START HTTP200 responses. Explicit GET of the original actor/operation/key
receipt verifies v2/v3, then a separate current authorized case read refreshes
state. Exactly one POST per operation, distinct original keys and exact v1/v2
If-Match, locked uncertain input, cleared successful input and all original
conversation/review/closure assertions are retained. No mocked committed result,
new permission, Main/API/schema/ACL or shared-target operation.

Actual owned PostgreSQL18/HTTPS/SMTP Browser consumer:1PG plus all20original
Browser identities PASS0skip. All1691source inputs and13built Web artifacts
unchanged during execution0693cd27-0f99-4b1c-ac40-9bb456ba55cc; original PG
postconditions preserve exact10messages/receipt counts and commercial/custody
invariants. Selected Identity five-stage lifecycle, actual ownedPG/Ryuk/volume/
run-label/bootstrap absence and canonical all-credential audit qualified; nine
named volumes remain intact. Proof26c08f6242f51c29876f4c1bc6c03c5ceb33a20917999418ad9d8b9f80fb61b2.

First run1PGFAIL is retained, with5BrowserPASS/1FAIL/14unrun: the new generic
status locator matched both the genuine committed receipt and legitimate loading
of the separate current case. Only two new selectors were narrowed to the receipt
status; no timeout, response, authorization or business assertion was relaxed.
Failed-run cleanup/privacy proofce6586d429cfec81be3825c25288408444930e7be7aa33bade1689ab0d9e9550.

The inserted assertions shift the unchanged Station case. Reproduced the known
static diagnostic-fence RED and reused the exact e227 semantic fence functions
and Station test class, preserving this branch's newer unrelated classifiers and
all287original guard identities plus2new cases. Affected Station diagnostics PASS.
Full Linux289/289guards PASS0skip, all original287identities retained plus2.
Read-only/network-none owned container absent;2522archived inputs unchanged.
Only two diagnostic files differ after genuine Browser acceptance; all other1691
runtime inputs and13built Web artifacts remain compatible. Combined proof58c0ab52415724075e859c52091ceb8239d105e6dc4ba5eec37d710116e6741a.
Current receipt CI on753 is separate and must not be retagged as this follow-up's
final-head CI.

This closes the scoped genuine Workbench receipt-consumer gap, not full SUP-01
Agent/SLA/attachments or shared M5 E2E. Required final-head CI, legal integration
and postmerge verification remain. Task Directory synchronization pending merge.

<a id="sup-01-shipment-ticket-and-navigation-ux--2026-12-10"></a>
### SUP-01 Shipment-bound Ticket and Customer navigation UX — 2026-12-10

Child `codex/sup01-browser-receipts`, baseline d226e7f2. Two appended real Browser
scenarios reuse the genuine original Personal/Business Booking records; no extra
Booking or fabricated Shipment binding. Personal CREATE → assigned Agent START →
REQUEST_INFORMATION → Customer REPLY → RESOLVE → ACK/CLOSED (7 messages/revisions);
Business CREATE → assign/START → approved public reply → RESOLVE → ACK/CLOSED (6).
Original20 cases and both original10-message General cases remain. Foreign bindings
deny before write; API read-back preserves exact Shipment snapshots, prices,
UNPAID obligations and custody. Only the accepted Personal transition catalog is
used, never an invented standalone Personal Agent REPLY.

Genuine execution b58ffc21: **1PG/22 Browser PASS0skip**, actual HTTPS/PG18/SMTP,
source1690 and15 real Customer artifacts frozen, canonical selected5stage,
actual owned PG/Ryuk/volume/run-label/bootstrap absent, registered-credential audit
and nine named19443 volumes preserved. Exact qualification
`eef401d63b586db34b89042fe13160441eb93cd9211b9abc61e9f83acffe8cdc`.
Five unchanged Java Support methods from1e remain individually PASS; that whole
run stays historical FAIL. Combined scope/evidence
`a6bfbece6a91963e083ae6b625906caa406d71b4cfcb147da883d7d7a29d1945`.

Actual retrospective UX finding: generic `.pw-icon-button` grid overrode the
Notification Entry layout, putting its desktop label outside the hit target.
Smallest fix uses the shared component's compound selector, current-state tooltip
and compact mobile badge. No palette/route/permission/data contract change.
Eight current genuine screenshots inspected across Personal/Business form/detail
at1440×900 and390×844, alongside retained Personal before captures; they verify no page overflow and
label inside target.9existing Notice UI fixture cases/typecheck/lint/build PASS;
fixtures are not notification-source or full E2E evidence. Public Website is
strictly excluded and unchanged. Business context-theme convergence remains
subject to broader actual-runtime audit; no blanket compliant/redesign claim.

Retained failures:9ee refresh429 from reused test-session burst;84 matched SPA
HTML rather than API JSON;1e ambiguously selected both Shipment and Ticket facts.
The test fixes use a fresh genuine Customer login/logout, API-only responses and
the actual Ticket heading region. Limiter, timeouts, strict snapshots, original
case assertions and failure artifacts are preserved. Main/API/schema/ACL/CI workflows and business policies unchanged. Existing
d226 fail-closed diagnostic source-fence coverage is retained; no shared target
activation or new authority.

Remaining: current final-head requiredCI, legal owning integration/postmerge,
fullSUP01 SLA/attachments/independent roles, full owned-screen audit and shared
M0–M6 acceptance. Parent remains IN_PROGRESS, SYNC_PENDING; no fullDoD claim.

<a id="mer04-import-context-readability-20261210"></a>
### MER04 import context explanation and readable headers — 10 December

Actual existing saved-draft Import UI had disabled warehouse/default actions
without a reason. Reuse its existing se-hint: explain the immutable saved-draft
context and new-file recovery; keep every existing guard/API/row/receipt/amount.
Baseline e859 genuine385351cc 1Java/20Browser PASS0skip129.186s,1532inputs/15served
files unchanged, two1440/390 images actually viewed; proof080f8847 retained.
That runtime also exposed a separate accessibility gap: global styles.css th
leaked10px/#92a1ac into the Import grid, measured2.340–3.494:1 on both fixtures.
Two existing import viewport cases reproducibly RED, preserving that evidence.

Smallest production change: ONLY existing scoped Import header/frozen-header rules
use the existing navy token and12px. Global styles/brand/Public Website/logic stay
unchanged. Existing cases add actual computed contrast/font checks, not hex mirrors;
2Import+4PublicEstimate fixtures PASS0skip0flaky/retry0, types/lint/build PASS.
Actual16206ef8/b7129172 then1Java/20genuine HTTPS/SMTP/PG18 Browser PASS0skip127.136s,
all1532inputs/15served files unchanged. Original import→Draft→explicit per-row
Quote/Booking/PDF and final PG/commercial/privacy assertions retained and pass.
Both actual1440/390 images viewed; headers12px/min12.024861:1/no page overflow,
warehouse/default controls remain disabled with a readable reason and recovery.
Actual owned five-stage/PG-Ryuk-volume-run-label/bootstrap absence/credential audit
and nine volumes qualified37a7798a. Current proof
**da7d293d710d4269e5ab11322171c197de7f4efaa579e58ad97d45cfd10c137d**.

Normal alignment b98c0532 consumes verified develop0e51 infra/docs; ALL business
Java/tests/UI/package/schema inputs remain byte-identical to the actual16206 test.
Compatibility dac17d67a597cb538e63db1955a9ef9295ea5ce4e9584d98fc2bf156c337647d; do not retag
that run as new execution. Exact new-head CI, scoped PR/normal merge/postmerge,
full MER04/M5 and whole-portal retrospective remain. Existing desktop Notice caption
gap belongs frozenPR160; no duplicate change. No Main/API/schema/ACL/IAM/policy/
namedtarget/grant/window/Production change or full Merchant-admission claim.

<a id="mer04-operator-facility"></a>
### Nhập Excel theo kho của Operator · 20/12/2026

[PR #178](https://github.com/phamquoainam/logistics-capstone-project/pull/178)
trên `feature/mer-04-import-context-ux`, nguồn `bfcc9684c2e800b1ba4b96aef2163305e409560d`.
Từ danh mục kho hoặc khi chuyển từ tạo thủ công, Web kiểm tra lại kho và
quyền nhập hiện hành. Mã kho trên liên kết điều hướng chỉ giúp chọn địa điểm.
Server quyết định quyền trên từng yêu cầu. Nếu phản hồi sai kho, Web giữ khóa
gốc, chặn gửi lặp và yêu cầu tra lại biên nhận. Đợt nhập không chọn kho cũng
phải giữ nguyên phạm vi khi đọc lại.

- Edge qua 47/47 ca với API mô phỏng, có đọc XLSX bằng Web Worker, kiểm tra
  thu hồi quyền, sai kho, khôi phục, nhập lưới và hồi quy Public. TypeScript
  và lint đạt. 536 kiểm thử đơn vị Web đạt ở `bed9dc8b` trước sửa chuyển chế độ.
- PostgreSQL 18 và MockMvc qua 4/4 ca với mã Backend tại `ed68fb1f`.
  Dùng bộ quyền TEST có sẵn. Operator lưu hai nháp tại đúng kho, tra cứu
  biên nhận của mình và đọc lại từng dòng. Gửi lại cùng khóa trả kết quả gốc.
  Đổi nội dung cùng khóa bị từ chối. Nhập lại bằng khóa mới báo hai dòng
  trùng. Số nháp không tăng, không phát sinh vận đơn hoặc nghĩa vụ cước.
  Ca xác nhận Booking và quyền tải nhãn chạy riêng.
- Ngày 20/12, commit [b9d68143](https://github.com/phamquoainam/logistics-capstone-project/commit/b9d681437cce0ae109fd507ac78031bc525c79f8) qua 22/22 ca Browser HTTPS, SMTP và PostgreSQL 18 cô lập.
  Operator nhận lời mời đúng một kho qua Web. Dòng XLSX lỗi chưa tạo nháp.
  Sau khi sửa và kiểm tra lại, Operator lưu một nháp, đặt một vận đơn,
  mở lại và tải nhãn. PostgreSQL xác nhận đúng người tạo, kho và cước UNPAID.
  Ba nhãn của hai đợt nhập khớp từng kiện. Danh sách bàn giao hai kiện tại
  cùng kho loại trừ kiện của Operator. Sau thu hồi, kiểm tra mất quyền truy cập
  và không còn grant của thành viên. Giữ kiểm tra hồi quy và giới hạn phiên.
  Còn CI trên HEAD cuối, merge hợp lệ và hậu kiểm. MER-04 vẫn TESTING.

### CUS-06 — Pickup composition on the V5 candidate (2026-12-22)

The preparation branch starts at `bb6823f4` and reuses existing source from
`86bb870f`: owning Dispatch providers, Orders request/Booking sources, Pricing,
scoped Quote/Booking and management workflows, Pool/context, Personal/Business
HTTP adapters and private Booking/PDF handling. Existing COD policy calls,
Drop-off behavior, UNPAID obligations and source checks are retained. Pickup
is default-off; no schema, ACL, permission, target or activation flag changes.

Java21 compilation and twelve affected unit suites PASS with113 distinct tests;
repeat runs are not counted twice. They cover provider configuration, request
views, policy and snapshots, legacy Personal Quote, Business COD policy, fresh
Booking callbacks, slot selection, HTTP helpers, PDF/barcodes and Dispatch
context. The canonical read-only POD observer repair is also present, with
36 Python tests PASS. These are scoped checks, not whole-feature acceptance.

At source `582fda6382a5c69658dd7caff7c561f0582df0b1`, isolated PostgreSQL execution
`9ef5d2b3-6ef7-4017-ba3f-5bc7c456dd4e` PASS1/1 for the original
`IdentityGrantApplicationTests#pickupBookingV88BindsBothOwnersAndRollsBackIncompleteHistory`.
The original case exercises Personal/Business Booking, history/source binding,
rollback and current route/Station policy. Sender and history callbacks are
explicit test boundaries; this does not prove real Browser/Native/IAM acceptance.
Canonical bootstrap cleanup exit0,106 existing volumes verified and source
unchanged. No 19443/5743 target or E attempt was activated by this test.

Remaining: complete Dispatch/Receiving composition and UI, verify broader
PostgreSQL compatibility and genuine Native/Station same-cohort acceptance,
required CI, valid merge and final integrated verification. Source reuse is not
authority to activate a target. The separately approved E candidate and its
source/artifact bindings remain unchanged.


### V5 Customer Pickup composition — 2026-12-22

Reused qualified Pickup UI/client from `86bb870f` on the separate final candidate; preserved the newer Merchant statement reader, both Excel Facility response bindings and import navigation. Changed scope: explicit slot selection, immutable Quote/Booking method binding, current request change/recovery and scoped Pickup styles. Typecheck/lint PASS; 61 Browser fixture UI cases and 39 client/regression cases PASS; Customer and main Web builds PASS. Public Website source unchanged; eight CSS rules target Pickup classes only. These are scoped source/UI checks, not genuine Native/Station or final unified runtime acceptance. No target, migration, IAM or business activation.


### V5 physical Pickup composition — 2026-12-22

Reused existing qualified Pickup Assignment/Courier/Station Receiving workflow and default-off HTTP from `86bb870f`. Reused same-package parser overloads and admission adapter after preserving both current helper files. Current Finance shift/remittance Station scope and inventory implementation are byte-identical to the candidate base. Verification: 66 tests across 10 HTTP/config/workflow classes PASS, including Station Release regression and shared parser/admission use by Courier Pickup; all Main/test sources compile. No migration, grant, target flag or business runtime activated. Genuine Native/Station and combined-source CI remain required.


### V5 Pickup Operations UI composition — 2026-12-22

Reused qualified Pickup Dispatch/Receiving screens, typed clients and existing Browser helper from `86bb870f`; integrated additively with current Cashier, Finance admission, reconciliation and settlement. Shared transport and Finance tail preserved byte-for-byte; explicit Pickup request-version header and existing default-off route/menu gates. Localized Operations loading message. Verification:608Web unit tests PASS;88/89enabled Browser fixture cases initially PASS, affected loading case PASS after translation;2default-off cases PASS after restoring exact route guards. Customer/main builds,typecheck and scoped lint PASS. These are synthetic Browser fixtures, not genuine Native/Station acceptance. No target flags, grant, migration or runtime activated.


### V5 candidate observer synchronization — 2026-12-22

The final candidate includes byte-identical read-only observer/test files from `90fcf4f3`:38Python tests and3canonical readiness cases PASS in the owning observer branch. No application code changed in that observer increment; exact observer CI51064104609 is still in progress. This does not claim full candidate CI or genuine POD acceptance. E279 remains CLOSED with cleanup verified.


### V5 Pickup CI inventory reconciliation - 2026-12-22

Combined-source CI51069006610 stopped before application tests: the finite evidence inventory lacked the genuine Pickup Booking PG entry and 138 added unit cases across17 suites. Three source/inventory assertions correctly failed. Added exactly these reviewed methods to the mandatory inventory, preserving original order and all old cases. Added source-binding and missing/renamed/failed/errored/skipped-report denial checks. Updated exact totals by138unit+1PG: H2=2112PASS/17catalog skips; PG=2822PASS/5catalog skips; Identity PG=593cases. Targeted12distinct inventory/count/denial tests PASS. The first local full run was stopped after known stale total assertions failed; it is not recorded as full PASS. No workflow timeout, assertion bypass, application, DB, IAM or runtime change. Required full guard and CI remain pending on the corrected revision.


### V5 Pickup diagnostic capacity and genuine Customer regression - 2026-12-22

CI51072585843 ran331guard tests;330passed and one rejected the unchanged258-suite diagnostic ceiling after the finite catalog grew to274real classes. Raised only that finite ceiling to274; pending16/output8192/read limits and privacy remain unchanged. MavenProgressDiagnosticTests:16PASS,1host symlink-creation skip; mocked link/reparse refusal still executes. Full CI must pass on the new revision.

Genuine affected Customer regression on application source8154800c, execution26f3f398-5d14-44f4-bc5b-217ec53b1b1b:22Browser and1JUnit PASS, HTTPS/SMTP/PostgreSQL; source unchanged and106existing volumes preserved after owned PG cleanup. Covers existing profile/address/Staff/Excel-to-Booking/labels paths touched by Pickup composition. This is not Pickup Native/Station or E/FIN03 acceptance, not final rehearsal or FullDoD.


### V5 Pickup V88/V89 producer schema coverage — 2026-12-22

The combined candidate reused Main V88/V89 but lacked the owning producer's PostgreSQL storage regression selectors. Reuse four unchanged test helpers from OPS-10 d819bb7fedf8d91cdd416324075ae5e23c1b68e2 after verifying both migration blobs identical, and wire the two existing Identity PG selectors. Execution40c1e69b-1487-4d3e-8bc5-16f925c12e34:2JUnit PASS, fresh/upgrade/reapply, legacy ACL preservation, exact least privileges, missing policy/slot/request rejection and denied unbound scan/custody evidence; canonical cleanup preserved106volumes. No Main code, migration, permission or business fact changed. This is isolated SOURCE/TEST coverage, not a genuine Native Pickup/Station flow. Native integration and final release gates remain pending.


### V5 qualified Pickup device and HTTPS adapters — 2026-12-22

Reuse PickupNativeHttpsRuntime, the narrowly scoped Ops relay overload, AndroidUI and47driver tests from qualifiedA86bb870f. Preserve every E-specific helper-hash class and original deadline method when adding the five Pickup binding types. Existing NodeOpsJourney client remains the owning Web consumer.14NativeHttpsPreparation Java cases PASS, including three reused Pickup settings/relay/handover cases;47Python driver contracts PASS on the current consumer. Main code/API/migrations/authority unchanged. No emulator, cohort or grant opened. A concrete Journey implementation, current-slot genuine Browser/Native/Station acceptance, requiredCI and final release gates remain outstanding; these source tests do not attest Native business completion.


### Solo V5 Pickup genuine Booking browser increment — 22 December 2026

`pickupBookingUsesGenuineHttpsBrowserAndPostgres` reuses the existing protected
Network fixture and SMTP-verified customer. The actual Personal UI chooses a
published Pickup slot, quotes, books exactly two Parcels, downloads their PDF,
and reloads the same Shipment without a second Booking POST. PostgreSQL read-back
checks the exact slot/request, V89 BOOK observation (no ASSIGN), V69 initial
restrictions and both versioned V71 sources, UNPAID obligation and zero custody.
No Main source, schema, IAM grant, fake Assignment or collection is introduced.
The final execution `22648687-b80c-4f1a-b791-33dfc215919d` passed one Browser and
one PostgreSQL JUnit case; canonical cleanup preserved 106 existing volumes.
This is a genuine Booking checkpoint, not complete M5.1 Native/Station acceptance.
The branch remains pending exact-final-source CI, legal merge and post-merge
verification; no parent Task or Milestone is marked DONE.

### V5 D composition with Pickup and Finance - 2026-12-22

Selective reuse of65d2edc7:3plain Orders ports,6test-only D files and5TEST SQL resources match canonical Git blobs. CustomerCancellationHttp and persistence remain test-only/default-off; no shared-target migration, IAM or Main HTTP activation. Optional Intake cancellation callback is the exact qualified D implementation; legacy constructors and original receipt replay remain unchanged. Frontend preserves Pickup/statement/Excel content, gates D on explicit localhost HTTPS test configuration and bypasses Drop-off cancellation for Pickup snapshots.15client/Pickup regressions,typecheck,scoped lint,separate Web build and all Main/test compilation PASS.

The D sixth boolean and the newer COD sixth boolean had different meanings. Added a named runCancellationOperations entry, retained all COD overloads/FreshCoverage callbacks and reject mixed D/COD browser configuration. D uses a separate built Web root; default Customer/E bundles are untouched. Genuine D acceptance on this composed revision and required CI remain pending. No new test database or grants yet.


<a id="d-noncod-combined-test"></a>
### D non-COD cancellation with the combined COD schema — isolated TEST only

Owner decision `D-NONCOD-FREIGHT-COVERAGE-COMPAT-TEST-1` (22/12/2026), proposal SHA256 `70fce2000dc77d63585f42f4fea6943e153752f774beb6cacf4fc5a47e903b73`, admits `pilot_shipping_obligation` as the complete freight source for the NEW isolated D non-COD Drop-off cohort. V95.21 remains unchanged. Forward TEST migration V95.22 amends only its existing INVOKER guard: four exact V91 function bodies, thirteen enabled trigger bindings, five validated FK bindings, the finite Finance relation set and absence of any target COD facts must all hold. Unknown or missing financial coverage still denies cancellation. No Main migration/HTTP, tables, ACL/IAM, shared-target activation or money mutation authority is added.

The combined pre-fix genuine Personal D run at e4fb6e12 failed the positive cancellation with409 because the original blanket Finance-relation guard rejected V91 COD relations; canonical cleanup preserved106volumes. Existing NWS cancellation acceptance now checks fresh/upgrade/reapply and unchanged historical checksums, runtime ACLs, and actual runtime gate evaluation after an unknown Finance table, disabled booking guard, changed writer body, missing obligation/Parcel FK, or changed quote-trigger condition. Reuse the original genuine Web late-denial/positive/replay/reload and Intake-block scenarios. Compilation PASS; post-amendment PG/Browser and required CI remain pending until verified. This is SOURCE/TEST composition, not full D or V5 acceptance.

Verified on application/test source `82ac5e1d2d74246a16bfdf41dbd80e1ab1b48b60`: Personal execution `28bc9591-db22-4653-ba74-38ba4b5e8ddd` and Business execution `eabbe4d7-89ad-489f-bc95-0446974c5b5d`, each1JUnit/1genuineBrowser PASS (44.56s/48.68s). Each exercises migration95.21→95.22/reapply/checksum/ACL and six actual catalog tamper-denials, separate accepted-late-denial and cancellation orders with two Parcels each, exact receipt/reload without POST, stale-tab denial, Ops scan409 and disabled scan/acceptance until fresh read, original accepted order Tracking/UNPAID and canonical cleanup106volumes. The Ops refresh behavior reuses the exact reviewed65d2edc7 component after the combined Browser exposed the missing disabled-input state. Scoped lint, fullWebtypecheck/build and1syntheticOpsUI regression PASS. Required CI/merge/postmerge/final rehearsal remain pending; no broader M5.2 or V5 DONE claim.


### V5 POD nonvisual accessibility geometry — 2026-12-22

E279 completed genuine Native load of both Parcels and Station Release, then failed BEFORE1: a retained POD descendant parsed numeric bounds but failed positive area. Exact node identity was not retained; no POD/COD/FIN03 claim. The read-only projection now tolerates only anonymous zero-area layout nodes with no text, content description or resource ID; every semantic descendant must still have positive bounds inside the proven panel. Missing/reversed geometry, zero-area semantic evidence, denial markers, foreign IDs and escaping children remain rejected. Regression RED:8topology errors; GREEN:38Python methods plus3canonical readiness cases PASS. Product/API/DB/IAM/deadlines unchanged. Genuine runtime and required CI remain outstanding for this delta.


### V5 POD off-panel clipped siblings — 2026-12-22

E90041397 provided the missing latest-frame evidence: after the complete POD panel was scrolled into view, its subtree had zero invalid nodes, but `flattened_content` still rejected a clipped sibling outside that panel at the pre-projection bounds check. No POD or COD was submitted. Original five FIN-02 grants, sessions and owned runtime were cleaned;106 existing volumes were preserved. The read-only photo projection now excludes an entire off-panel sibling whose numeric rectangle is reversed; excluded nodes supply no facts. Assignment/load/panel markers and every retained panel descendant still require their original bounds and identity checks. Missing photo facts cannot be supplied by excluded siblings. Exact-stack regression RED, then41reader methods GREEN; product, API, DB, IAM, ACK order and90-second timeouts unchanged. Required CI and genuine Native rerun remain pending; no Runtime Acceptance or Full DoD claim.


### V5 coherent candidate affected acceptance and finite CI inventory — 23 December 2026

Normal local integration preserves current develop d9d6f406, Pickup844f2189,
qualified cancellation041cfeb9 and the exact POD reader/tests1fc0098b.
At integration base5f4b6a21, Customer22Browser/oneJUnit passed in execution
c5e86533-ac7e-4224-b5dc-2c5011e2598d. That batch also retained two failures:
a just-issued fixture invitation observed before its createdAt, and D's final
accepted-Shipment reload lacking its heading after cancellation had completed.
No customer assertion or product security/business guard was removed.
The fixture now waits at most100ms using real time before opening a slightly
future invitation; materially future/expired proofs still fail. The D change
only records bounded auth/shipment HTTP metadata and a private screenshot on
that unchanged assertion failure. Its original cause is not claimed resolved.
Followup1547ba29-9856-4aad-8a21-a6ce62649b36 passed both genuine Pickup Booking
and D Personal Browser/HTTPS/PG cases, with cleanup preserving106volumes.

Add the three new Pickup PostgreSQL cases and three Native preparation cases
to the explicit required CI inventory. A guard test verifies every added case
cannot be missing/skipped in its applicable lane; nine existing partition
tests also pass. These guard tests use synthetic report fixtures and are not
product PostgreSQL acceptance results. Required full CI, genuine Native
Pickup/Station and E POD/COD/FIN03, protected merge/postmerge and the measured
final rehearsal remain outstanding. No task, milestone or V5 completion claim.


### PR237 finite CI self-test count correction

Backend run51119447340 at562fa1e0 stopped at the report guard, before application
tests: six Identity total assertions, one exact Pickup PG list and two mode-total
subcases still described the catalog before the six additive Pickup tests.
Pin the reviewed totals to596Identity PG methods,2115H2 and2828PostgreSQL required
passed invocations (catalog sizes, not claimed product execution results), with
the existing skip catalog unchanged. The exact four Pickup PG names are checked
against source. All18 missing/skipped negative checks remain; their fixture setup
is reused to avoid redundant file writes. The nine affected guard methods PASS;
the full332guard suite and required exact-HEAD CI remain separate evidence.
No Main/Web/Mobile code, business rule, security clock, timeout or permission changes.

### V5 POD camera preview: shutter overlay regression (2026-12-23)

`CourierDeliveryCompletionPanel` disables only the optional CameraView shutter animation.
Expo Camera57 sets a delayed white foreground on `rootView`; the captured-photo
transition unmounts that camera before its cleanup can clear the original root.
A guest-only actual Native capture reproduced a white screen with both default
and swangle renderers. Keeping the default renderer and setting
`animateShutter={false}` produced two visible captured-image previews, with both
local guest images removed through the UI. The existing capture implementation,
photo bytes, explicit upload, current authorization and COD confirmation remain
unchanged. This is camera/preview qualification, not successful POD upload or
FIN-02/FIN-03 acceptance. Required current-source CI and the remaining genuine
E workflow, protected merge and post-merge verification still apply.

### V5 Pickup Customer handling binding correction (2026-12-23)

The same-cohort Pickup run3225a8db reached genuine Native collection and Station
Web receiving: two scans, one collection, one receipt, both custody versions2,
and unchanged UNPAID freight in the read-only PostgreSQL result. Native pending
and received observations matched the committed receipt. Customer Tracking did
not finish: its existing Drop-off-only guard compared the authoritative Station
event code with the Pickup Booking's intentionally null dropOffCode, rejected
handling and never mounted the later timeline requested by the Browser helper.

Keep exact Shipment and numbered Parcel bindings. For decoded Drop-off Bookings,
retain exact booked Station matching. For decoded Pickup Bookings, display the
Station from the authenticated owning handling source; do not invent a booked
Station or modify the Quote. The server's existing pickup receiving proof,
current request, actor and transaction checks remain unchanged. Regression tests
cover Pickup acceptance, Drop-off Station mismatch, foreign Shipment, wrong,
missing, extra or repeated Parcels, and absence of an acceptance event before
receiving. This source correction does not claim final Browser/Native integrated
PASS, protected merge, post-merge verification or Full DoD.

### V5 FIN-03 Counter Host site directory (2026-12-23)

The isolated Counter Host served the cashier assignment APIs without the existing
`OperationalStationHttp` owning `/api/v1/ops/sites`, which the actual Web page
requires to select an authorized Station. Import the existing controller,
Station Intake and Booking configurations, and construct the existing JDBC
coverage reader on the same DataSource and current Operations admission.
No application source, endpoint contract, migration, ACL, grant or policy changes.
The existing `emptyRemittanceHandoffCannotCreateAuthority` PostgreSQL test now
requires the controller mapping and HTTP401 for unauthenticated directory reads;
it passed on both supported schema preparations with no financial records or
authority manufactured. This proves isolated host readiness, not successful
same-cohort Native remittance, independent Cashier counting or full runtime DoD.

### Persistent TEST Admin Network provisioning compatibility (2026-12-24)

Owner approved existing `ADMIN_NETWORK_WRITE` for the current six-read Admin in
LOCAL/TEST. The V56 catalog and Web accept seven codes, but the closed
`configure_local_admin_permissions` command still rejects more than six inputs.
The opt-in TEST-only `persistent-admin-compatibility/V96_3` forward migration
changes that single input capacity to seven. Historical V56, the function
signature/owner/ACL/search_path, existing code allowlist, version checks,
transaction locks, original-key replay, audit and session revocation remain intact.

`networkSevenPermissionsForwardTestAmendmentPreservesAcl` verifies fresh Main91,
the actual96.2 optional composition, then96.3; six-code rejection before upgrade,
seven-code canonical configuration and replay afterwards, stale versions,
eighth/unsupported codes, missing Network read, and denied runtime EXECUTE.
The required PG catalog includes the new case; no accepted case or skip is removed.
The shared PG fixture retains original startup errors and checks foreign volume
consumers from Docker's complete list mount metadata, including stopped containers,
avoiding docker-java parsing unrelated valid Windows drive-letter bind paths.
This is isolated SOURCE/TEST evidence, not Coverage publication, Native acceptance,
a target migration activation, protected merge or Full DoD.

### Persistent Pickup management and finite workforce wiring (2026-12-24)

The genuine APD003 Business Pickup booked once, but its detail page then rejected
management data: the detail endpoint included the approved four-field Pickup
summary while OrganizationShipmentManagementHttp omitted it from the same
Shipment record. Reuse PickupShipping.shipmentView for both owning HTTP views;
keep the existing admission, obligation validation, exact fields and immutable
Booking. The existing projection privacy regression now covers the same Shipment
and obligation references, the exact Pickup summary and unchanged Drop-off shape.
No source proof, policy metadata or additional personal data is disclosed.

Identity already admitted the approved optional Pickup/COD permission catalog,
while the Spring Dispatch adapter hard-disabled both participants. Match the
existing Identity feature opt-ins only in the explicit TEST/SANDBOX composition,
requiring current Operations/Courier environments and customer/identity/postgres/
test profiles. Default-off, unsupported input, missing/mismatched environments,
unsafe profiles and independent Pickup/COD flags remain tested. This wiring
creates no grant and does not activate a physical command or financial outcome.
Six focused Java cases and24architecture cases passed. Genuine management reload,
finite grant readback and current source integration remain required before DoD.

### Business Pickup receiving projection (2026-12-24)

Genuine persistent APD003 reached Native two-label scans, one Collection, and
Station Receiving for the same two Parcels. PostgreSQL confirmed one receiving
receipt/movement and custody v2 at Origin, but Merchant list/detail rejected the
valid event because the Web management parser compared its Station to the null
Pickup Drop-off code. The parser now uses the already source-verified handling
event for a Pickup record with null Drop-off, retaining exact Shipment/Parcel/
state binding and the existing Drop-off Station comparison. Missing Pickup
provenance and mixed Pickup/Drop-off records still fail closed. No API disclosure,
schema, authority, custody or financial behavior changes. The reproducing parser
regression failed before remediation; focused tests and same-record runtime
verification qualify the correction, not a new Booking or repeated Collection.

Verification:28affected Web unit cases, TypeScript and lint passed. The corrected
Docker Web build succeeded, and genuine same-APD003 Merchant Tracking/received
page/reload passed without repeating the Booking or Collection. Native reads the
same Station receipt. Read-only PostgreSQL confirms two Courier scans, one
Collection, two receiving scans, one receipt/movement, both exact Parcels at
Origin with custody v2 and one source-bound Tracking event. Nine Shipments,
thirteen Parcels,58site grants and370000VND UNPAID remain intact. This is a scoped
Business Pickup happy path; Personal/mandatory negatives, other M5–M6 workflows,
new-head CI and legal merge/postmerge remain distinct requirements.

### Persistent Compose assignment station selection — 24/12/2026

The real Ops account has directory access at Origin and Final, but Assignment
READ/WRITE only at Final. Automatic selection of the first directory Station
caused a correct403 at Origin and cleared the choices, preventing access to
Final. With multiple directory Stations the screen now waits for explicit
selection; a verified pending command still restores its exact original Station,
and a single Station retains its existing behavior. Server authorization and
all denial/private-data clearing remain unchanged.

Thirty affected Browser UI cases PASS, including the two-site regression and
fresh-directory recovery after a denial; typecheck, focused lint and Docker Web
build PASS. Genuine persistent Web confirms Origin403, fresh directory and Final
COD pool with the exact two APD004 Parcels. Same Booking progressed through
Intake, Sorting, Seal, Trip, actual Native camera scans, two-party Handover, Native
DEPART/ARRIVE and Final Receiving. Read-only PostgreSQL confirms two current
Final custodyv3 records, one Handover movement and one Receiving movement, keeping
9Shipments/13Parcels/58grants/370000VND UNPAID. A single full-Shipment COD Delivery
Assignment was then created through Ops Web. This does not prove Release, POD,
COD collection/remittance or full M0–M6 DoD. Required exact-head CI, legal merge
and postmerge verification remain mandatory. Private receipts and original keys
are preserved in the existing persistent-runtime checkpoint, never committed.

### Essential release persistent COD and scanner — 24/12/2026

The current APD004 Booking continued without recreation: Native camera produced
two accepted PODs, then one simulated425000VND collection. Courier Mobile submitted
one remittance to the existing Final shift; the independent Cashier counted
2x200000+1x20000+1x5000 through Web. Read-only PG confirms2POD,2Delivery,1Collection,
1Remittance and1Count receipt; declared/count/accepted425000, outstanding/excess0,
no discrepancy,58grants unchanged. Receipt/reload PASS. FIN04-06 remains excluded.

A Backend restart left the scanner and Mail sidecars attached to an obsolete
network namespace. Unix-socket scanner ping was green while Backend loopback
3310 refused connections. Recreating only both sidecars preserved their named
volumes and restored the current namespace. Scanner health now requires protocol
PONG over3310 and Backend listener8443. Real healthy namespace PASS; either wrong
port fails. No scanner, TLS or privacy guard was bypassed. The first unaccepted
POD reservation expired during diagnosis; canonical replacement retained its
history, with no repeated Booking/Release/collection.

CI75c9 primary discovered2541, executed2536, passed2535, failed1, skipped5.
Identity lane PASS; only staffAuthorityBrowserUsesActualHttpsPostgresAndSmtp
failed in primary. A focused local PostgreSQL18/realHTTPS/SMTP/Browser reproduction
PASS (one test) does not establish the hosted root cause or full CI PASS. Include
existing staff-browser private reports in the bounded diagnostic classifier using
one exact case allowlist; output only source/status/category/source line, never
messages, headers or secrets.73classifier tests OK with2existing skips. No CI
assertions, retries or required coverage changed. Mandatory new-head CI remains.

Personal Pickup follow-up (24/12/2026): one genuine Personal Booking, Native
camera scan and COLLECT, independent Ops Station receipt and read-only PostgreSQL
custody SITE v2 PASS. Reopening its Pickup tab still showed schedule management;
use the already validated AT_STATION handling source to show receipt completion,
matching Business behavior. No new API, permission or financial mutation.
Two viewport regressions plus affected Pilot/Tracking Browser suites:86 PASS;
typecheck/lint and Docker Web build PASS. The existing unsaved-form test now waits
for its asynchronous dialog observation, retaining both denial and navigation
assertions. Classifier standalone execution includes its existing Staff case:
73 tests OK,2 existing skips. Compose Stop/Start preserved12 accounts,58 grants,
10 Shipments/14 Parcels,398000VND UNPAID, APD004 financial receipts and3 published
source-bound notices without duplicates. Essential-release M5.2 runtime and final
exact-head CI/merge remain unverified; FIN04–06 are outside the current goal.

CUS-07 packaging follow-up: move the existing cancellation contracts, provider,
admission and HTTP handler from test to main without changing their business or
database guards. Register one provider for HTTP and Intake only under the explicit
pre-intake-test profile with TEST/SANDBOX and existing Operations/restriction
policy; excluded production/demo/migration profiles remain inactive. The Browser
host now consumes this same configuration instead of replacing the Intake bean.
Configuration tests2 PASS. Existing Personal cancellation HTTPS/Browser/PG18
scenario1 PASS; Business equivalent plus Architecture gates25 PASS. Fresh/upgrade
and ACL assertions in the existing scenarios still execute. These results prove
isolated SOURCE/TEST only: the persistent database lacks the approved compatible
action schema and activation, so no cancellation was attempted there. No new
grants, migration application or live flag was included in this change.

Reuse PR201 source65d2edc7 for the18 missing Orders/Dispatch contract and provider
files needed by failed delivery, Handback and Return, plus its4 existing test
files. Keep existing COD load/Release implementation; do not replace it with the
older PR201 variant. The shared POD proof gains only the reviewed default-deny
successor contract; existing issuers cannot authorize a successor implicitly.
Policy28, Handback view3, Return handover view5, current Return evidence3 and
Architecture24 tests PASS (63 total). Providers remain unregistered and no live
schema/grant is changed. Genuine failure/reattempt/Return runtime remains pending.

CUR-07 consumer integration reuses27 existing non-Pickup-team files from
PR144 sourceab502eeb and16 existing tests. Three-way merge preserves the current
Assignment implementation; add only the immutable Courier Handback lookup to the
current Station scope, retaining its newer Pickup confirmation hints and all
COD/shift/remittance paths.18 selected classes execute159 tests PASS, including
Architecture. Existing COD/Cashier/Release regressions35 PASS. Default-off flags
remain unchanged; no failure/Handback permission or live migration is activated.

Station Handback integration reuses sourceb45120a6: queue, scans, confirmation,
original receipt lookup, closed HTTP DTOs and existing Ops Web. Keep TEST-only
default-off activation and no-store disclosure, including alongside current
Finance/Cashier privacy handling. Station/Sorting/Handover tests99 PASS; enabled
Handback/Pickup Browser tests18 PASS at desktop/mobile, default-off cases4 PASS,
Staff/Operations/Pickup client tests38 PASS; typecheck/lint PASS. Shared parsing
and Ops access adapters are reused without weakening duplicate-field, byte-limit,
query, current-session or transaction checks. Failure HTTP/configuration also
exclude production/prod/demo/migration profiles, with explicit regression.
After removing only generated class outputs (prior JUnit evidence retained),
Personal cancellation HTTPS/Browser/PG18 plus configuration/Architecture31 PASS;
Business cancellation1 PASS; normal Backend package PASS.7 expected command/API
classes are present in the executable JAR; test migrations are not automatically
packaged. Candidate artifact is not the currently running Compose artifact.
Persistent-target exception schema/permissions and genuine M5.2 acceptance remain
pending; these SOURCE/TEST results must not be reported as runtime completion.

CUS-07 opt-in composition now connects the existing Orders failure store to new
non-COD Release confirmations in the same transaction. Known COD loads are
excluded; original-key replay and Courier-first incomplete confirmation do not
initialize a source. Orders retains independent exact source/transaction guards.
Existing Dispatch assignment adapters and authoritative Booking mode callbacks
are reused; Dispatcher reattempt remains separately default-off. Station Handback
uses its existing confirmation-scope issuer with current actor/site checks.
Focused composition/Release/COD tests41 PASS; Architecture24 PASS; affected
Station Handback/scope/HTTP/Architecture batch81 PASS. A sandbox Mockito attach
failure was isolated to the test environment; the controlled external execution
passed without changing application assertions. No persistent migration, grant,
M5.2 flag or current Compose artifact was changed. Genuine M5.2 runtime is pending.

Release/source integration now passes the existing genuine PostgreSQL18 Release
case, including rollback, concurrent final confirmations, original-key replay
and exact two-Parcel source/assignment/movement/custody bindings. The commercial
snapshot permits only these independently verified newly created source roots;
all other facts remain immutable. Source roots also participate in rollback/replay
digests. Reuse this existing case instead of repeating the full physical cohort.
All257 affected unit tests PASS. CI inventory adds242 reviewed cases, preserving
all inherited case names and skip policy; focused fail-closed/report count tests2
and PostgreSQL partition guard suite PASS. TEST-only V94 is reused byte-identical
from ab502eeb; it is not applied to persistent storage. Full report guard suite
remains in progress. Current M5.2 runtime acceptance remains pending.

Native Handback composition reuses the existing confirmation, candidate projection
and immutable receipt recovery provider. Its Booking check is exposed through
the owning Dispatch API so Workflow never imports another module internal class.
One complete Orders reader supplies history/recovery/candidates; incomplete or
non-TEST sources fail startup. The provider creates neither designation nor
Station receipt/custody. Native provider/HTTP/recovery/Architecture61 tests PASS;
updated required-count and fail-closed guards2 PASS; normal Backend package PASS.
Persistent flags, schema and grant cap58 remain unchanged.

Customer Return composition reuses the approved group E owning request/provider
and Customer admission. Default-off TEST HTTP adds only request, original receipt
and own submitted-history reads, with current Personal ownership or Business
actions permission at the frozen Booking Facility. Strict payloads, HTTPS/Origin,
no-store and six-field receipt disclosure remain enforced; recovery never writes
on a miss. Focused workflow/configuration/HTTP/Architecture39 tests PASS, including
history reload without disclosure of an original key. Native Return or physical
handover is not established by these tests.

The frozen Drop-off source reads genuine committed Intake and its historical
Station version under the existing shared advisory lock and rechecks before
commit. It requires no new privilege. Initial isolated PG verification rejected
the unnecessary row lock because runtime has SELECT but no UPDATE; retain that
failure evidence. The corrected reader passes the existing genuine PG18 Release
scenario (one case,256.5s), including exact historical origin for both Parcels,
wrong-code/unbound-resource/disabled-policy rejection, SELECT-without-UPDATE
privileges, existing rollback/concurrency/replay checks and owned cleanup. No
Customer Return or persistent M5.2 runtime PASS is inferred from this source test.

PR238 at e39fd4f5 failed before application tests: the frozen Release catalog
expected15 methods although source now contains17, and the finite diagnostic
catalog capacity still covered276 rather than the current306 classes. Match the
exact source order and reviewed finite capacity; preserve every inherited case,
assertion and skip. Focused catalog/count/diagnostic19 tests OK with1 existing
host symlink skip. Full final-head CI and persistent M5.2 acceptance remain open.
Final affected Return/configuration/Architecture package executes42 tests PASS,
then builds the normal executable Backend JAR. The actual Dispatch origin bean
also composes with the owning Orders provider only when Return is explicitly
enabled; no runtime database provisioning occurs at startup.

BC-077 request integration now resolves one Parcel's command history on the
server and reuses the existing Orders designation and Network/Assignment proofs.
Native offers an explicit request after a matched failure, retains the original
key in session memory and uses read-only receipt lookup on refresh/uncertainty.
The existing pending/confirmation and Station receiving screens consume the
committed request; this action never acknowledges physical handover.
Source tests38 PASS, including the existing genuine PG18 Release case extended
with an Orders failure, exactly one designation, original lookup, wrong-key
denial and no successful-delivery receipt (273s). Operation callbacks in that
isolated case are contract fixtures, so it is not Native acceptance. Owned PG
cleanup PASS. Affected Mobile170 tests, typecheck, lint and Android bundle export
PASS; normal Backend package PASS after the qualified tests. Ten new required
cases/two classes are additive (308 finite suites); count/catalog and fail-closed
guards3 PASS. Persistent schema, permissions and M5.2 flags remain unchanged.

Customer Return preview reuses the same owning Booking/origin/designation checks
without an original key, request insert or meaningful-activity mutation. It
returns only the verified Shipment/Parcel set and CAN_REQUEST; request commit
revalidates all sources. Two additional current-scope/disclosure tests are
required by both report catalogs. Affected Backend41 tests PASS. This is Source/
Test evidence, not persistent Return activation or physical Return acceptance.

M52-COMPOSE-EXCEPTION-COMPATIBILITY-1 (Owner24/12) now has an explicit isolated
forward V99 migration after96.3. Twenty-three reviewed exception SQL inputs are
reused with exact TEST binding, current eleven-table Finance coverage and four
finite purpose-bound permission definitions. Original migration bytes/checksums,
all inherited fixture rows and current function owner/search-path/ACL metadata
are preserved. Wrong target rolls back; repeat migrate is a no-op. The existing
coverage probes reject unknown Finance tables, missing COD triggers/FKs and changed
guard bodies. Isolated PG18 upgrade PASS; then consolidated genuine HTTPS/Browser
Personal cancellation/late denial plus historical read compatibility and the
upgrade case execute2 tests PASS (51.63s). Reinstalling the identical guard after
genuine Bookings verifies historical non-cancelled Intake checks still work while
committed cancellation still blocks; no business fact is rewritten.

Affected Backend/configuration/Architecture33 tests PASS. Workforce Web9 client
tests, whole-project typecheck and affected ESLint PASS. The default form options
are preserved; the four approved exception options are explicit opt-in and current
Pickup/COD/Cashier history stays readable. Current report guard2 focused tests
PASS with only additive cases. All evidence is Source/Test; persistent activation,
actual four grants, genuine Native failure/reattempt/Handback, final-head CI,
protected merge and affected post-merge verification remain open. Physical Return
movement/recipient receipt is outside this activation packet and remains a gap.

The isolated V99 case also passes genuine SYSTEM invitation/SMTP activation and
all four finite exact-site grant/revoke paths, original-key replay and wrong-purpose
denial for Operations versus Courier. Initial test-only envelope parse errors are
retained and corrected to each existing canonical format; Identity product guards
are unchanged. One PG case PASS (17.83s); no persistent actor or grant was created.
Backend executable package and five Compose verification checks PASS.

The essential Operations reattempt consumer is now available behind its own
TEST UI switch on the existing Assignment page. It reuses the approved POST
and original-receipt lookup, submits exactly one current Assignment/Parcel
binding, retains the original key on uncertainty and never automatically retries.
Current Courier, evidence, remaining attempts and less-than24h eligibility stay
server-owned; no new Backend endpoint/DB/IAM/custody behavior is introduced.
Client8 tests and typecheck/lint PASS. Browser run32/33 initially passed: the
201-label assertion matched the new option and existing list. Scope that selector
to the existing semantic list, retaining the full201/responsive assertions.
Affected4 Browser cases then PASS, including explicit confirmation, lost-response
lookup-only/original binding and policy denial. Other29 unchanged cases reuse the
initial pass. CI explicitly enables this feature for that existing UI step.
This is presentation-fixture evidence, not genuine persistent reattempt acceptance.

The actual persistent TEST canonical migrator preflight validates all94 applied
migrations at96.3 and resolves exactly one pending forward99. No migration,
grant, Site version, flag or business write was executed. Validation of applied
history uses its unchanged catalog; pending99 is inspected separately, not ignored.

The cancellation wrapper preserves already-authorized Business detail when a
member has no shipment.actions.manage, instead of querying an action-only
receipt and hiding the entire page on403. It grants no cancellation/read authority
and displays an explicit boundary note. Five client/component cases PASS, including
this provider-enabled regression. An attempted HTTP-only Browser assertion could
not activate the HTTPS-only cancellation switch, so it is not counted as a passing
HTTPS runtime check; the existing genuine isolated HTTPS evidence is retained.

M5.2 POD composition now supplies the existing Orders failure-history predicate to
new successful POD writes and the current Dispatch recorded-successor issuer to
the workflow. Missing enabled producer/lineage fails closed. Immutable Booking
membership uses the existing owning selector, retaining the separate COD path and
its V91 guards. Original receipt lookup is unchanged. The final focused PostgreSQL
run and source qualification are recorded in PR238; this does not authorize a
new SQL function body or claim Native reattempt acceptance.

The added genuine PG compatibility case increases the frozen Identity inventory
from597 to598 and Network cases from4 to5. Seven stale guard assertions were
corrected without removing any suite, method, skip policy or required check;
all seven previously failing source-inventory assertions pass locally.

Final focused qualification24/12:30 PASS (11 Architecture,18 completion/configuration
cases and1 genuine PostgreSQL Release/failure case). The latter includes Browser
Booking/Intake, original two-party Release/source initialization, committed refusal,
rejected POD reservation on that original Assignment (STATE_CONFLICT), zero POD
rows and retained Handback request/recovery assertions. Owned PostgreSQL cleanup
is confirmed by its stopped lifecycle record. Failure-operation callbacks remain
SOURCE/TEST fixtures; this is not Native failure/reattempt/Handback UAT. New COD
or accepted APD004 operations were not replayed. Persistent schema/grants/flags
remain unchanged; the closed Release reader and metadata SQL amendment still
require explicit bounded authority before target activation.

Owner-approved2c428e56 successor/POD delta is implemented as explicit TEST-only
V100 after V99. It replaces only the two frozen existing function bodies, with
unchanged signatures, owner, SECURITY mode, trusted search_path and effective ACL.
Migration tests prove wrong target/fingerprint rejection with full rollback,
unchanged inherited rows/checksums/ACL, no-op repeat/validate and denied runtime
mutation privileges. No target migration or grant is implied by these tests.

Final affected batch:28 PASS (2 genuine isolated PG cases,11Architecture,
5configuration and10completion-workflow cases). The existing genuine
Booking/Intake/two-party Release case now proves: committed failure; direct SQL
POD denial despite bypassing the optional application gate; canonical Dispatcher
successor and original-key recovery; old/stale assignment and absent live lineage
denial; rollback without a reservation; successor POD acceptance, explicit
Delivered and replay exactly once; custody version unchanged by reattempt.
Inspection is the existing COMPONENT fixture, not Camera/Native UAT. The original
refusal/Handback request and recovery assertions remain. PG lifecycle stopped
records confirm owned cleanup. Actual persistent Native/Web acceptance and the
required final-source CI/merge/postmerge remain pending. Physical Return is excluded
from this amendment. Accepted APD004/COD and Pickup records were not replayed.


Persistent Compose M5.2 acceptance25/12: the existing Personal/Business non-COD
cohorts completed Intake, Sorting, one three-Parcel Seal/Trip, Native camera
Handover and DEPART/ARRIVE, Final Receiving, one Delivery Assignment and two-party
Release. The Personal first failed attempt committed; PostgreSQL confirms one
attempt, zero POD and unchanged Courier custody v4. A fresh Personal cancellation
has a genuine Customer UI receipt and reload evidence. These do not prove Return
or completed reattempt/POD.

The first Ops reattempt returned403 before its controller: the fixed Operations
browser allowlist omitted the already-approved reattempt and Station Handback
routes. Existing workflow/PG component tests did not exercise that filter.
A regression reproduced the rejection, then32 affected guard/configuration and
workflow/HTTP tests passed after wiring only those exact routes behind their
independent existing TEST/default-off switches. Current browser admission,
Origin/CSRF, session, site/action authorization and downstream transaction checks
remain; the switch and original path/method/query/key/version are retained during
request admission. No DB/IAM delta, new endpoint or Production activation.
Required CI on the new revision and genuine resumed reattempt/Handback remain
pending; do not replay the committed Release, failed attempt or transport.

Follow-up on the same persistent cohort: both Business Parcels now have one
genuine Native REFUSED attempt each, an Orders-designated Handback Request and
an independent Courier confirmation per request. Native original receipt lookup
returns the same confirmation. PostgreSQL proves two attempts, two requests,
two confirmations, zero Station receipt and unchanged Courier custody v4.
Station receiving and the Personal successor/POD are still pending; no Return
completion is implied. Previously accepted APD004 COD/POD and Pickups remain.

The minimal Customer Return Web consumer now reuses the approved
CustomerReturnHttp preview/request/receipt/history API. Personal/Business detail
Support tabs share one component, default-off via VITE_CUSTOMER_RETURN_ENABLED.
It binds the original account, Organization/Facility and exact Parcel selection;
current server authorization and business predicates remain authoritative.
Empty history is not eligibility; response loss permits only original-key receipt
lookup. The receipt explicitly describes a request, not physical Return.
Ten affected client/cancellation tests, typecheck, targeted lint and customer
build passed. Four browser presentation cases now pass after reviewed execution:
360/1280px selection/preview/confirmation/request receipt, original-command
recovery after response loss, unavailable/read-only/default-off states and no
horizontal overflow. The first sandbox attempt failed before assertions because
Edge exited at launch (Crashpad named-pipe error); that failure remains recorded.
The passing browser cases use an explicit fixture, not genuine Return acceptance.
No persistent Return flag, grant, schema or business state was changed for this UI.

Follow-up M5.2 on exact `6241f85d`: all eight required CI checks passed. The
prebuilt Backend JAR `70a6ff2a…` was refreshed on the existing Compose installation;
full preservation readback matched before business operations. The Personal
original-key reattempt now has exactly one committed successor, the same Courier,
and unchanged v4 custody/original Release movement. Both Business Parcels now have
genuine Operations Station Handback receipts; each moved once to SITE v5. These
are not final Return receipts. Personal successor Native POD remains pending.

Owner approved `a71542d5` only for isolated Return SOURCE/TEST. The recipient
provider reuses the earlier C-T14 mandate storage and its append-only event model,
including frozen membership authority version and explicit revocation. V101 is
test-classpath only; no persistent migration, grant or Return activation occurred.
Final recovered-source verification: seven recipient component checks, 24
Architecture/negative-fixture checks and the PG18 migration/ACL/checksum/rollback
case passed (32 total). The first combined PG attempt stopped because Docker was
offline after the credits wait; the same PG case passed after normal engine start.
No Return approval/receipt was seeded. This qualifies the scoped provider and
storage increment; final Dispatch writer, positive physical Return integration
and target activation remain outstanding. It is not PRODUCER_READY for the full
Return workflow or integrated Return acceptance.


V102 now composes the existing approved reverse-planning SQL from Ops49ead839
and the prior Orders V95.23 binding into an explicit isolated TEST location. The
PG18 case verifies wrong-target rollback, unchanged inherited checksums/runtime
EXECUTE ABI, private planner data, revoked temporary schema CREATE, and no seeded
plan or business receipt. It retains the inherited physical-source denial until
the current-source lifecycle extension and final recipient writer are complete.
The current persistent target stays at100. Scanner was recreated against the
refreshed Backend network namespace after Docker restart; Backend-local ClamAV
PING returns PONG. Both runtime data and exact M52 checkpoints survived restart.


V103 adds the approved isolated two-party Return boundary, without a Main Flyway
location or a default Spring bean. The only new runtime ABI is the two closed
read/command functions; the three receipt tables remain owner-private. Typed
recipient custody keeps every old custody branch and the driver's non-null rule
for all pre-existing movement kinds. A committed recipient confirmation precedes
an independent Station completion; the final movement/items/custody are atomic,
with owner-only INVOKER deferred completeness checks and original-key recovery.
Existing Return routing, Transport and Receiving resolvers retain their ABI/ACL;
the forward extension rechecks current requester/Merchant/V38 and physical lineage.
The owning workflow must still establish complete authoritative cohort coverage.

Final local qualification on 25 December: `ReturnHandoverBoundaryTests` 7 PASS,
`ArchitectureTests` 11 PASS and the extended PG18
`IdentityGrantApplicationTests#networkPersistentExceptionsPreserveFinanceAndAuthorization`
1 PASS (19 total, zero failures/errors/skips). The PG case covers fresh resolved
composition, exact102 upgrade, wrong-target denial, injected late migration
rollback, checksum/owner/ACL preservation, exact two wrapper EXECUTEs, private-table
DML denial, deferred INVOKER guard metadata, no new grant and missing-source denial.
Four finite CI inventory tests also PASS; the new seven-case suite is mandatory
in H2 and primary PG, suite capacity310, totals2405/3120, existing skips unchanged.
This is component/migration qualification only: no genuine Return approval or final
receipt was fabricated, no positive physical Return PASS, no target activation.
The next admission/planning delta preserves the public callback lifetime: private
SQL and original transaction bindings are rechecked at commit after the public
Access closes. ReturnPlan is an exact, server-derived sidecar on existing
Sorting/Manifest/Trip operations; default forward payloads remain unchanged.
Current-source component verification: 11 ReturnHandoverBoundaryTests, seven
ReturnRecipientMandateTests and 11 ArchitectureTests PASS (29 total, zero skip).
The finite CI catalog now requires all 11 boundary methods: H2/primary totals
2409/3124, capacity310 and existing skip catalog unchanged. Isolated PG migration
verification is recorded separately; none of these component cases proves a
positive physical Return or authorizes persistent activation. The current-source
PG18 case also PASS after supplying its required fresh local execution identity
and private lifecycle directory (one case, zero skip; runtime resources cleaned).
Evidence: persistent workspace private/m52-return-planning-final.log and
private/m52-return-planning-pg-qualified.log; the earlier invocation without the
required execution identity failed before opening a database and is not PASS.

Remaining: connect owning current-source/decision workflow, exercise positive
reverse transit and receipt/replay/revocation, then Web and separately authorized
persistent activation.

On 25 December, existing Personal APD006 successor
54a11958-79a4-4820-998f-b4113a7071b4 completed genuine Native camera upload:
one JPEG84498bytes, ClamAV CLEAN, POD ea822636-9bbe-4704-81fc-856816b5d22c.
Explicit Native ACK/Delivered produced e22b5524-0566-4182-b4bb-1667671c1a22 and
event90f2e360-aea6-435b-807d-7af5214fd69a. PG confirms exactly one successful
attempt/POD, original Release26af0621/custodyv4 unchanged, first failure retained
and neither Business Handback Parcel delivered. Genuine Customer Tracking and
one Delivered Notice for this exact Shipment pass reload; cancellation lookup204
is the canonical no-request result, not a failed Tracking read. Evidence in the
persistent workspace: m52-reattempt-pod-safe.json,
m52-reattempt-customer-safe.json and associated Native/Customer screenshots.
No Booking/Assignment/Release or previously accepted COD workflow was replayed.
The isolated Return component delta also passes66 report/inventory guard checks.
No physical Return or Essential Release completion is claimed.

The next SOURCE/TEST increment reuses the reviewed historical-service reader as
JdbcBusinessReturnService, implementing the internal ReturnRoutingReads.Services
port. It shares the existing strict Booking snapshot parser within Orders and
resolves only the exact original HistoricalTariffServices version. No new pricing,
routing, persistence, grant or endpoint is introduced. CurrentReturnEvidence.plan
binds that source and exact committed Handbacks to the existing Sorting, Manifest
and Trip Access interfaces for one planner/physical callback; wrong Parcel,
transaction/thread and escaped Access are denied.
Affected verification: ReturnHandoverViewTests8, CurrentReturnEvidenceTests7,
StationParcelRoutingReadsTests12, ReturnHandoverBoundaryTests11 and Architecture11
PASS (49, zero skip). Three focused finite-inventory/count checks PASS; all seven
new cases are mandatory in H2/primary PG (2416/3131, unchanged17/5 skips and310
suite capacity). Log: private/m52-return-service-planning-final.log in the persistent
workspace. This proves component/source composition, not an approved physical
reverse trip or a final recipient receipt. Positive owning eligibility, Network
publication/physical transitions and final Web acceptance remain required.

T14 original-requester/coverage producer: reuse JdbcBusinessReturnEligibility and
JdbcBusinessReturnHandoverReads from the existing reviewed source. Identity and
Merchant orchestration is in workflow.BusinessReturnRequester through owning
public APIs; Orders receives only its OriginalRequester/RequesterAccess contract.
No new migration, table, privilege, bean or HTTP activation. The first Main-copy
attempt was rejected by Architecture for Orders->Identity coupling; that evidence
is retained, and the corrected composition passes the unchanged architecture gate.

Current qualification: 50 checks PASS, zero failures/errors/skips, including real
PG18 fresh Business Quote/Booking, pre-Booking coverage boundary, wrong Facility,
missing approval/foreign transaction, source-coverage loss, concurrent requester
revoke, concurrent V38 Claim, rollback and CLOSED_WITHOUT_DECISION denial.
The Quote/Booking/Claim commands use the existing authenticated MockMVC host and
canonical PostgreSQL writes, not SQL-seeded approvals. This is source/transaction
qualification, not genuine Browser/Mobile physical Return acceptance. Evidence:
private/m52-return-current-source-qualified.log in the persistent workspace.
Four finite inventory tests PASS; the new PG case is mandatory, with primary-PG
expected3132/H22416, unchanged5/17 skips and310 suites. Persistent schema100,
12accounts, cap62 and existing expiry/flags are unaffected.

The same owning source now implements ReturnHandoverReads.Approval and feeds the
minimal two-party ReturnHandoverWorkflow. Current Customer/Operations admission
is retained independently from Orders eligibility. Recipient confirmation must
precede Station completion; original actor/key/content receipt recovery precedes
any write, and a receipt-only miss never creates a confirmation or movement.
Escaped/wrong-resource Access and authority revoked during recovery are denied.
Current combined qualification: 59 PASS, zero failures/errors/skips, including
Architecture11 and the genuine PostgreSQL Booking/Claim/requester-revoke case.
Log: private/m52-return-owning-workflow-final.log. Four affected finite inventory
tests PASS; all new workflow methods remain required (H22419/primaryPG3135,
unchanged17/5 skips and310 suite capacity). These are component/source transaction
checks, not positive physical Return, Browser/Native acceptance or target authority.

Final recipient/Station HTTP source: six POSTs in ReturnHandoverHttp and
contracts/openapi/return-handover.yaml. No workflow/provider bean or activation
is issued. The existing Operations filter originally rejected these new paths;
its exact default-off TEST switch now binds method/path/key to existing current
native session and CSRF admission. Existing callers retain switch=false.
CustomerReturnHttpTests12 + CustomerReturnWorkflowTests9 + OperationsGuard3 +
OperationsConfiguration1 + Architecture11 =36 PASS, zero skip/fail/error.
The first HTTP run had one Mockito restubbing error (the previous denial fired
while replacing the stub); corrected with doReturn, with no production guard or
assertion weakened. Final log: private/m52-return-http-filter-final.log.
Four affected CI finite-inventory tests PASS; required totals H22423/PG3139,
unchanged17/5 skips and310 suite capacity. Contract JSON/local refs/exact six
controller mappings checked; strict external OpenAPI CLI was unavailable locally.
These are isolated component checks; final Web consumer, positive physical
Return/receipt and target activation remain unverified/not authorized.

Reverse-leg composition now retains frozen DropOff code/Origin in BookedRoute and
requires the metadata from its live issued PlanningAccess. Reuse Coverage.resolve
for the separate reverse publication and Network.validate for its exact physical
link; reject changed dataset/service, foreign Parcel/holder, different frozen
Station/version or incomplete publication before producing Sorting facts. Quote,
original DropOff metadata and fees remain unchanged; no duplicate routing engine.
ReturnViews8 + CurrentEvidence9 + forwardRouting12 + handoverBoundary11 +
CustomerReturnWorkflow9 + Architecture11 =60 PASS, zero fail/error/skip.
Evidence: private/m52-return-reverse-leg-final.log. Finite counts include two new
mandatory component cases. New fresh Business producer qualification is being
added separately and remains unverified; none of these checks proves a physical
reverse journey, final recipient Web or persistent activation.

Fresh Business producer qualification now PASSes one real PG case (261s,
zero failure/error/skip): freshBusinessReturnStartsFromCanonicalReleaseAndSeparateFailedAttempts.
Reuses the existing isolated Network/Booking/Intake/two-party Release driver;
a WebMvc interceptor captures exclusive V38 coverage before the real Booking
command, checking the current original Facility and canonical Facility receipt.
Facility itself is genuinely created in the Browser. The first fixture attempt
omitted required Facility evidence and was correctly rejected; it was replaced
with the existing Web create flow, without fabricated Facility receipt/audit or
weakened DB constraints. An earlier Java lambda-capture compile error and finite
inventory declaration-order mismatch were corrected before this runtime run.

The same two Business Parcels then traverse genuine owning physical workflow
commands to Release. Each records its own REFUSED/RECIPIENT_REFUSED attempt and
Handback Request using real release/source/custody bindings. Read-back proves
exact original Booking key/Facility, two failed attempts/two request items,
zero successful delivery attempts/POD and unchanged Courier possession. These
are Source/Test command evidence; only Facility/Booking/Intake use Browser here.
No actual Station Handback, reverse transport, recipient mandate or final Return
receipt is claimed by this case. No target changes. Evidence:
private/m52-return-fresh-release-browser.log and its owned disposable lifecycle.
TypeScript noEmit PASS for the affected existing Browser operator. Four focused
CI inventory checks PASS; required totals H22425/primaryPG3142, unchanged17/5
skips and310 suite capacity. Existing release/reattempt/POD case is retained;
its per-operation count assertions now assert exact +1, allowing the same owning
failure helper for the second independent Parcel without weakening old results.


### Return recipient Web/source discovery — 2026-12-25

Same six default-off HTTP paths now support closed `{shipmentId}` current lookup.
Orders derives the frozen approved decision/selection before existing Customer or
independent Station admission; no client-selected recipient or mandate. Strict
approval null input marks rollback-only. Reused claim/revoke PG case and affected
workflow/HTTP/views/planning/Architecture batch:50 PASS; final null-guard PG
retest:1 PASS, zero failure/error/skip (m52-return-screen-source-final.log and
m52-return-discovery-null-guard-final.log, private local evidence).

Customer ReturnRecipient uses existing request history, scoped client transport
and orange/blue components; server-derived current eligibility, explicit actual
receipt ACK, independent Station completion and original-key-only unknown-result
lookup. Local tsc/affected ESLint/build PASS;8 client cases and7 presentation UI
cases PASS. Two affected UI widths360/1280 rerun with local-only screenshots PASS;
360px inspected without horizontal overflow. Presentation fixtures are not owning
HTTP/PG acceptance. New UI switch remains default OFF and loopback HTTPS only;
no Public Website style, target flag, schema, grant or provider-bean change.

PR238 exact4b6f7f82 CI: Mobile and Portable Compose PASS; evidence guard FAIL
because six assertions retained598 Identity methods after two explicit required
Return PG methods increased the exact catalog to600. All six expected counts
updated to600, retaining exact source/method/skip checks. Six affected assertions
plus source/catalog identity check PASS7; no production behavior or required
case removed. Full required CI on the next published source remains mandatory.
Positive reverse transport/final recipient receipt, separately authorized target
activation, protected merge and affected post-merge verification remain open.


Operations final Return consumer follow-up (same isolated source scope):
StationReturnHandover resolves the existing Parcel label at the selected Station,
then uses the existing current endpoint to bind the Return action/Shipment/exact
set. Current real recipient confirmation and server canCompleteHandover are
required before explicit independent Ops ACK. Existing Staff session/CSRF and
closed decoder are reused. No query-key transport, recipient impersonation,
new endpoint or mutation retry. Unknown results retain the exact original key,
confirmation and payload;204 is unresolved. Logout clears pending state. The new
menu/route is default OFF, loopback HTTPS and TEST Operations only. Styles are
scoped under so-return; Public Website is unaffected.

14 affected client/session tests PASS (four new receipt-boundary cases plus ten
existing operator/purpose cases), tsc/affected ESLint PASS. All11 Return
presentation UI cases PASS, including four new Operations cases:360/1280 explicit
ACK, waiting/denial and unknown original receipt lookup. Actual360px local
screenshot inspected without horizontal overflow. Tests also execute the existing
customer bundle build, with its existing >500KiB warning. These presentation and
transport fixtures do not prove actual Return/custody or grant any authority.

Hosted exact347dfbb1 confirms the prior CI fix: evidence guard, Mobile, Portable
Compose, Architecture and H2 SUCCESS; primary/identity PostgreSQL still running
at observation. No workflow rerun/cancellation, target change or merge performed.
The later Operations consumer is local WIP until the next qualified publication;
exact-source CI remains required. Final physical Return is still unverified.

Final affected client batch including the unchanged Customer Return contract:
22 PASS, zero failure/skip. No source/test/target authority is inferred from this
result; current physical Return positive qualification is still pending.


Default-off Return Spring composition follow-up: Dispatch binds the existing
JdbcReturnHandovers with a live supplier requiring explicit TEST/SANDBOX,
Operations enabled and isolated profiles. Workflow uses only owning public ports
and requires the genuine Orders Approval bean; missing Approval fails startup,
with no fallback/coverage issuer. Off mode creates neither workflow nor adapter;
construction opens no DB connection and performs no migration/grant/mandate write.
No target property was changed. Existing HTTP six-path contract is retained.

50 affected Java/HTTP/Architecture checks PASS, zero failure/error/skip, including
two additive configuration cases;3 affected finite-inventory/source checks PASS.
Log: private/m52-return-spring-wiring-final.log. Required exact totals now
H22427/primaryPG3144, unchanged17/5 skips,600 Identity grant cases and310 suite
capacity. Source classes added no new test suite. Local initial test launch was
blocked by private-directory ACL before Maven executed; the approved normal
execution path then completed successfully, with no security/ACL bypass.

Collected obsolete local report-guard process1923:204 tests,198 PASS and six stale
598-vs600 assertions from its pre-fix in-memory module, matching the earlier
hosted failure exactly. Seven corrected targeted checks and current hosted full
evidence guard PASS; do not rerun unchanged full local guard solely for this old
process. Positive physical Return and isolated grant decision23e966b7 remain
pending. Persistent runtime config validates and all five existing services are
healthy, without restart, grant or data change.


Return physical-fixture preflight follow-up: the existing genuine fresh Business
PG case now prepares two closed Courier Handback selections from current Orders
views inside real Courier/Release admission. Before disclosure it matches each
request/version, designated Station, Shipment, Courier, original Assignment and
single Parcel. It generates six distinct original keys for the two later Courier
confirmations, scans and Station receipts before any added physical-operation
authority. Read-back retains two Courier holders; preparation cannot confirm,
scan, receive, grant or move custody. No new test suite or test identity added.

Initial test compilation rejected a lambda because HandbackRequestReads.Access
has two mandatory checks. Both current and designation checks are now supplied;
no guard was omitted or weakened. That attempt stopped before JUnit/PG and its
private failure log is retained. Affected original PG case then PASS1,0fail/error/
skip; log private/m52-return-handback-preflight-r2-final.log. Its exact isolated
lifecycle has all five stages, including stopped/verified; read-only Docker audit
finds0 owned containers remaining. Neither audit nor preflight touched persistent
data/volumes or applied the pending four grants. The positive physical Return
chain still awaits actual authority and execution; SOURCE preflight is not PASS
for Station receiving or final recipient Return.


<a id="m52-return-physical-source"></a>
### CUS-07 Essential Return — isolated Source qualification, 25/12/2026

[PR238](https://github.com/phamquoainam/logistics-capstone-project/pull/238),
`feature/cus-07-compose-runtime`; e32c79b6 has8/8CI PASS. The subsequent Source
checkpoint commits c3ee7c85/59b089e1 and current Web approval batch still require
CI on their exact final pushed HEAD. No merge or persistent Return acceptance.

Approvals a71542d5,23e966b7,7d10e612 and95904d64 are isolated SOURCE/TEST only.
The existing fresh Business Browser/Intake/Release case completes two failed
attempts, two genuine Courier/Station Handbacks, Customer request, independent
APPROVEDv2, separately published reverse Network, Sorting/Manifest/Seal/Trip,
two-party Handover, DEPART/ARRIVE/original Station Receiving and recipient/Station
Return completion. Read-back verifies two correct recipient-held Parcels, exactly
three custody increments after Handback, one final receipt, no successful POD and
freight UNPAID. Original receipt lookup is retained. R8 PASS1; the affected current
approval reader case plus HTTP/guard/Architecture PASS19,0fail/error/skip in
`private/m52-return-approval-current-pg-r2.log`. Cleanup verifies15/15 grants,
independent decision/planning duties, dedicated recipient mandate, new sessions/
refresh credentials and all five container lifecycle stages;0ownedcontainers.

Current Approval supports read-only screen reload before/after the independent
decision, with no original key or actor disclosure. Three closed Operations POSTs
are added to the existing [contract](../../contracts/openapi/return-handover.yaml);
all Return interfaces remain default-off.37component HTTP/guard/workflow checks,
15affected Return client checks,10Staff regression checks and15presentation cases
PASS, including360/1280px and original-receipt-only recovery; typecheck, affected
lint and the opt-in Web build PASS. These are component/Source checks, not genuine
Web/Native Return acceptance on the persistent installation.

The original pre-Booking coverage can be persisted by its TEST owner and restored
with exact cohort/database/transaction binding. Spring consumes only its pinned
five-field file with an explicit exclusive-V38 declaration, default-off, with
file/digest checks retained through commit. Spring/PG28checks PASS, including
changed-file denial, restored original source, concurrent Claim and requester
revocation. No source declaration is recreated from an empty historical query.

The first current-reader fixture failed before any Return grants at Customer
read-back while a parallel visual runner rebuilt the shared dist-customer bundle;
retain its FAIL evidence. The sequential R2 above froze the bundle and verified
its unchanged hash, then passed. Do not run Web artifact builders or another Java
compile against a live genuine fixture; no new automation/locking framework.

Docker Engine was found stopped and the existing Desktop was started without
reset, pruning, configuration or volume changes. All five persistent services
returned healthy. Read-only schema100 snapshot matches the accepted checkpoint:
12accounts,62grants,11Shipments/15Parcels,3POD,one425000VND collection,one remittance
and one independent count receipt. This proves preserved existing data, not new
Return activation or post-merge Stop/Start acceptance. Remaining: Web reverse
planning, exact target authority, genuine installed Return workflow, final CI,
normal protected merge and affected actual-develop/Stop-Start verification.


CUS-07 reverse preparation, same isolated approvals, 25/12/2026: the normal
`StationReturnPlanningWorkflow` now composes existing exact T14_PLAN/Orders,
Sorting, Manifest CREATE/SEAL and Trip CREATE in one owning transaction per step.
The existing full Return PostgreSQL case uses this coordinator and recovers every
original receipt; altered content/operation is rejected. Batch32PASS including
one full physical Source case (`private/m52-return-planning-workflow-pg-r1.log`,
363.8s),0failure/error/skip. Cleanup15/15 grants, all5 lifecycle stages,
actualTaskRun3fbabe94-8167-4321-9bf2-ffab5a91d6e0 and0ownedcontainers verified.
No accepted persistent Booking/POD/COD or target authority was changed.

Three closed default-off `planning/current|command|receipt` POSTs and the existing
`/ops/returns` screen expose the separate preparation stages and original-key-only
recovery. Source facts/duty/route stay server-derived; HTTP projections omit domain
receipt operationIds (original keys), actors and private source proof. Current
supports selecting an existing exact-set Manifest and restoring its Trip without
reissuing a command. HTTP/source config/guard/Architecture26PASS; Return client12
PASS; presentation18PASS including mobile/desktop and recovery. These are Source/
component results, not genuine installed Web/Native Return acceptance.

PR238 d62ef3e1 H2 reports2427passed,0failure/error, but report guard rejects the two
new Source configuration/approval HTTP test classes missing from the explicit
inventory. Register both and the new planning HTTP tests; source-method matching
and omission/skip-denial verification PASS. Keep the required gate; do not classify
this as a business failure or bypass it. Portable attempt1 failed Maven-wrapper
HTTP429; one bounded failed-job-only retry attempt2PASS. Both Backend PG partitions
were still running at this checkpoint; no CI cancellation or claim of all-green.

Normal Compose packaging check found the Station Return switch tested the opposite
Web mode: actual Customer/Internal routes share the `customer` bundle. Align it
with the existing Customer Return gate (`customer`, explicit flag, loopback HTTPS),
keep the flag default OFF in Dockerfile/Compose, and verify the compiled fixture
accepts loopback HTTPS but denies HTTP/foreign hosts. Presentation batch19PASS;
final small/large table visual review and command recovery remain PASS. Compose
config confirms the existing argopost-submission-test project and Return OFF; no
container, flag, user, grant, migration or business mutation was activated.

Pinned Redocly2.64.0 recommended-strict validates Return OpenAPI1.2.0 after expressing
ApprovalView as two complete closed object variants. The same five fields and
REQUESTED/APPROVED correlations remain unchanged; both valid variants and four
mismatched/null/extra-disclosure variants are checked with the existing AJV2020.
No contract rule disabled, HTTP behavior/permission changed, or runtime activated.

CI9eed guard fails before PostgreSQL: three new reviewed suites require updated
exact aggregate expectations (H2 2439PASS+17catalog skips, PG3156PASS+5catalog skips)
and the bounded observer catalog capacity313 instead of310. Register only those
three existing Source suites; keep all older cases, skip rules,16pending names,
8192output bytes and other privacy/file limits unchanged. The three affected guard
tests PASS; the full339-case local suite is still running, not claimed PASS.
Mobile and Portable9eedPASS; final source still requires all mandatory CI gates.

### Admin and Operations console — isolated TEST qualification, 2026-12-28

- ADR-0026, ADM-01 / OPS-01. Optional `infra/local/compose.admin-capacity.yaml`
  adds V117 for the isolated portable stack. It changes only the operator's
  compatible set limit to seven. Network write still requires Network read.
  Identity management, approval and Finance duties stay separate. No grants
  are issued. Keep the migration location when restarting an upgraded database.
- Delegation proposal only. Retain the separate LocalAdminProvisioner operation
  for specialist setup and revocation. A future TEST portal command would need
  an explicit delegation decision for a distinct operator, same realm, exact
  allowed subset, no self-change, expected version, original key, audit and
  invalidation of affected sessions. Workforce authority alone cannot grant
  Admin or promote network managers.
- The opt-in sites media types `application/vnd.argopost.ops-sites.v2+json`
  and `application/vnd.argopost.workforce-sites.v2+json` expose respectively
  current per-site capabilities to act with their earliest permission expiry,
  and the grantable catalog for the selected subject. Default clients retain
  the old shape. Commands still authorize each action at its resource.
- Disposable PostgreSQL only. V118 links successor assignments without
  transferring custody. V119 journals slot revisions and station-local closures.
  GET and POST `/api/v1/admin/carrier-sites/{stationId}/pickup-calendar`
  require Dashboard and Network read. POST additionally requires Network write,
  same Origin, Idempotency-Key and the station and target versions. The API
  requires TEST and `shipping.pilot.pickup-calendar-enabled=true`, with
  `VITE_PICKUP_CALENDAR=1` at Web build. Both default off. Preserve existing
  bookings. Roll back the feature by disabling both flags, retaining history
  and database guards. Never attach these test migrations to the demo.
- Evidence paths in source include NetworkAdministrationPostgresCases,
  PickupCalendarPostgresCases, PickupBookingPostgresCases, WorkforceHttpsRuntime
  and browser specs network-receiving-capability and operations-workspace.
  Browser fixture checks cover presentation and interactions only.

<a id="goal-3-local-test"></a>
### Goal 3 · LOCAL/TEST · 30/12/2026

Nam tiếp quản thực thi SOLO trên `feature/goal-3-integration` từ develop `1873fb44`.
Bản nghiệm thu `7a63b274` đã tích hợp develop `fd5c51f6` trên nhánh PR.
[CI #248](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/52666330377)
đạt 8/8, gồm 3 kiểm tra bắt buộc. Bản nháp chưa merge hoặc hậu kiểm.
Các ghi chú theo từng SHA dưới bảng phản ánh thời điểm kiểm thử tương ứng.
Các thay đổi đang chờ tích hợp. Dòng task tại Task Directory giữ trạng thái chính thức.

| Luồng | Nguồn và ràng buộc | Kiểm chứng cục bộ | Phần còn thiếu |
|---|---|---|---|
| R11–R14 · Courier | `CourierShell`, `ShiftOverview`, `JdbcCourierSites` và sổ thao tác SQLite. Chỉ trả quyền tại địa điểm hiện hành qua định dạng v2. | `a3553787` · 819 ca Jest, lint, typecheck, 29 ca cấu hình tin cậy và xuất gói Android. Kiểm tra ẩn và chặn đồng bộ theo quyền từng trạm sau khởi động lại. [Pickup và giao lại](#goal3-noncod) đạt xuyên portal tại `7a63b274`. | Lô trả trạm xác minh một lần chuyển quyền giữ nhưng bộ kiểm thử giao thành công báo lỗi. Chưa có nguồn phân đội cho C24. |
| R23–R25 · Cước | [Finance Charges](../../contracts/finance-charges-authority/README.md), `JdbcSimulatedFreightRefunds` và V98.7 trong tài nguyên kiểm thử. Giữ COD riêng. | `f24899d0` · 26 ca Java gồm thử đồng thời, replay và rollback bằng H2. PostgreSQL mới và nâng cấp kiểm ACL không cho runtime ghi hoàn. | Chưa có nguồn hủy hợp lệ cho khoản tiền mặt đã thu, người duyệt và người thực thi độc lập. Chưa bật ghi hoàn. |
| R23–R25 · Thu hộ và Pricing | `CashierJournal`, `CashierCountSheet`, `ReconciliationPage`, `MerchantStatement`. Chỉ xác nhận theo chứng từ được máy chủ cho phép. | `bf035b10` · 113 ca Edge gồm cả Support và Pricing với API chặn tại trình duyệt. `7a63b274` · BL501-GOAL3-9 đã đối chiếu thu, nộp, HOLD, quyết toán, chi mô phỏng và sao kê API cùng lô. G3-CASH-DIFF-2 xác minh riêng kiểm đếm lệch. | Chưa xác nhận quyền điều chỉnh. Sao kê cùng lô mới kiểm qua API. |
| R21–R22 · Hỗ trợ | `JdbcSupportInbox`, `SupportDesk`, `StaffClaimIntakes`. Lọc quyền trước phân trang. Xử lý hồ sơ đã giao, xem xét lại từ RESOLVED, giữ CLOSED. | `9a71c01e` · 15 ca PostgreSQL, 14 ca chính sách. Staff, Customer và Claim chạy bằng HTTPS, trình duyệt và PostgreSQL. `d05547c3` · 6 ca Edge cho chọn vận đơn và khôi phục. | Chưa có hợp đồng mở ghi chú nội bộ, chuyển cấp và khiếu nại Personal. Không suy ra quyền đọc chứng cứ từ ticket. |

Phạm vi API Support đã kiểm tra trên nhánh Goal 3

- Hai GET `/api/v1/support-operations/queue` và `/api/v1/support-operations/organization-queue`
  giữ phản hồi cũ khi bỏ `box`. Với `box=UNASSIGNED`, nhân viên cần `SUPPORT_TRIAGE`
  và chỉ thấy NEW chưa giao. Với `box=MINE`, nhân viên cần `SUPPORT_HANDLE` và phân
  công hiện hành. Truy vấn doanh nghiệp luôn ràng buộc `organizationId`.
- Chế độ có `box` trả thêm `total`. Máy chủ lọc quyền trước khi tính tổng, áp dụng
  `state`, `category`, `code`, `deadline`, `shipmentId`, `linked` và phân trang 20 dòng.
  Liên kết SHIPMENT chỉ dành cho MINE. CLAIM còn cần phạm vi doanh nghiệp và nguồn
  Claim đang bật. Không cấp quyền tra cứu vận đơn hoặc chứng cứ độc lập.
- Phản hồi công khai của CSKH trong IN_PROGRESS giữ nguyên trạng thái. Personal dùng
  `/cases/{id}/transitions` với hành động `REPLY` và biên nhận TRANSITION.
  Merchant dùng `/organization-cases/{id}/replies` với biên nhận CARRIER_REPLY.
  Cả hai kiểm tra phân công, quyền, phiên bản và khóa thao tác.

Kiểm tra bổ sung trên PostgreSQL TEST cô lập và trình duyệt HTTPS

- `dd02fbfb` · Hai ca Pickup đạt, gồm trình duyệt đặt lịch cho hai kiện, tải lại
  biên nhận và ca PostgreSQL về giao dịch, phiên bản và rollback. 133 ca bổ sung đạt,
  gồm ba ca PostgreSQL về phiên Courier, hết hạn và đặt dịch vụ đường bộ, cùng 130 ca
  trên lớp xử lý nghiệp vụ và HTTP cho lấy hàng, tiếp nhận, giao thất bại, bàn giao
  và xác nhận giao. Chưa chứng minh E2E trên cùng kiện với Android.

- `bc711ab4` · 3/3 ca PostgreSQL TEST trong `IdentityGrantApplicationTests` đạt.
  Hai ca `courierCompletionNativeHttps*` kiểm tra giao không COD cho Personal và
  Business bằng HTTPS. Ca `stationDeliveryReleaseWorkflowRetainsOriginalNativeResourceAndExpectedNewCustody`
  kiểm tra yêu cầu trả trạm và giao lại ở hai kiện riêng. Với kiện giao lại,
  `verifyReattemptCompletion` đối chiếu đúng một lần thất bại, một liên kết
  phân công kế tiếp và một lần giao thành công sau khi gửi lại cùng khóa.
  Kiểm tra POD ở cấp thành phần. Chưa nghiệm thu camera, quét an toàn tệp
  hoặc Android xuyên portal. Backend không đổi đến `638bfcbf`.
- `638bfcbf` · Đã tách số tiền khai nộp và mã chứng từ, kiểm tra lại bố cục
  biên nhận trên Android 14. Jest 832/832, lint, typecheck và xuất gói đạt.
  Ảnh C20 chỉ minh họa lịch sử quét. C21 minh họa xác nhận của Courier,
  C22 minh họa phiếu nộp khi chỉ có quyền đọc và chưa kiểm đếm. Cả ba dùng
  dữ liệu mẫu ngoại tuyến. Đã tắt giả lập và Metro, kiểm tra cổng đã đóng.
  Tổng cộng 73 ảnh QA cho 49/54 mẫu, gồm các màn hình mới kiểm tra một phần.
  C11 và C13 thiếu ảnh nghiệp vụ phù hợp. C24, S07 và S11 thiếu nguồn hoặc chính sách.
  Edge hiển thị đủ 127 ảnh gồm cả mẫu ở khung 1280 và 390 px.
- `2d6989d3` · 832/832 ca Jest, lint, typecheck và xuất gói Android đạt.
  Kiểm tra quyền từng trạm khi xác nhận tải, báo giao thất bại, yêu cầu trả
  và xác nhận trả trạm. Mất quyền khi đang mở camera làm hết hiệu lực phiên chụp.
  Khi gửi lại POD trên hồ sơ v2, ứng dụng đọc lại đúng phân công và phiên bản
  trước khi dùng khóa gốc. Biên nhận chưa rõ vẫn được giữ khi bị thu hồi quyền.
  Đây là kiểm thử thành phần, còn thiếu xác minh trên thiết bị đã đăng nhập.
- `bc711ab4` · Android 14, 720 × 1280. Tách giờ bắt đầu và kết thúc khỏi mã ca
  và mã phân công lấy hàng. Kiểm tra ca qua ngày với giờ Việt Nam và nhãn đọc
  đầy đủ. Jest 824/824, Python Pickup 48/48, lint, typecheck và xuất gói đạt.
  Thêm 13 ảnh thành phần ngoại tuyến, gồm kiểm tra mã ngoài tải bị từ chối
  trước khi gửi và hộp thoại xin quyền camera. Đã đóng giả lập và Metro riêng.
- `f7329cb3` · 389/389 ca Java liên quan Finance đạt trên nhánh thử ghép
  với Goal 2.5 `628c466c`. Các ca này không sử dụng lượt BL501.
- `047ed8c9` · Android 14, 720 × 1280. Kiểm tra bố cục thành phần bằng dữ liệu mẫu
  ngoại tuyến tại C01, C03, C05 (chọn nhiệm vụ), C12 (chọn trạm), C14, C17 và C23.
  Ba thẻ công việc vừa một hàng. Bộ điều khiển Pickup phân biệt chữ con trong nút với
  hai nút độc lập. 48/48 ca Python đạt, đã kiểm tra với cây giao diện thật. Jest
  823/823, lint, typecheck và xuất gói đạt. Đã đóng G3Screen và Metro riêng.
- `250a3495` · 823/823 ca Jest, lint, typecheck và xuất gói Android đạt. Thu hộ cần
  quyền đọc và xác nhận tại cùng trạm. Muốn chọn ca nộp quỹ cần cả quyền đọc lẫn
  quyền nộp tại trạm đó. Người chỉ có quyền đọc vẫn tra được phiếu nộp đã lưu.
  Hai luồng dùng quyền khác nhau để tra biên nhận gốc.
- `047b15c2` · 11/11 ca PostgreSQL TEST đạt. Kiểm tra quyền và công bố giá đồng thời,
  ghi nhận sự cố và thu hồi phân công, ACL Pickup, nộp quỹ trùng, kiểm đếm muộn
  và lưu trữ đối soát. Hai ca `courierCompletionPersistsFresh*` dùng bàn giao thật
  và bộ kiểm tra ảnh cấp thành phần. Chưa nghiệm thu camera hoặc POD trên Android.
- `250a3495` · `roadServiceBookingIsolated` bật riêng `ARGOPOST_PICKUP_RECOVERY_TEST`
  và bản Web TEST điều phối. Đạt cả hai nhánh lấy hàng thất bại và lỡ lịch.
  Đã kiểm tra đề xuất, xác nhận đổi lịch, phân công lại và chống lặp. Dữ liệu quét
  do ca kiểm thử cung cấp, chưa nghiệm thu giao nhận từ thiết bị.
- `797fd0dc` · 821/821 ca Jest, lint, typecheck và xuất gói Android đạt. Khi rút một
  trạm, Trang chủ chỉ tải danh sách một lần theo quyền mới. Nếu bảng thông báo
  Android che ứng dụng khi trạm thay đổi, danh sách chờ người dùng làm mới.
  Hai ca hồi quy chạy trên React Native Testing Library.
- `915fcf91` · `customerEntryBrowserUsesActualHttpsPostgresAndSmtp` đạt 22/22 ca
  Chromium trên HTTPS với SMTP và PostgreSQL TEST. Personal khôi phục biên nhận
  sau mất phản hồi. Hai phiên khách hàng và CSKH trả lời, giải quyết, mở lại rồi đóng.
  PostgreSQL xác nhận hai ticket GENERAL của Personal và Merchant cùng ở CLOSED
  phiên bản 10. Đã đối chiếu hạn SLA, lịch sử trao đổi và các hồ sơ gắn vận đơn.
- `92b06e89` · APK debug `6d119a1c` và giao diện qua Metro trên Android 14,
  720 × 1280. Đã mở màn khách, kiểm tra bỏ trống, điều hướng khôi phục, kích hoạt
  và xác nhận nút đăng nhập nằm trên bàn phím. Không đăng nhập vào hệ thống.
  Đã dừng giả lập và Metro riêng. 819 ca Jest, lint, typecheck và xuất gói Android đạt.
- `d9c317f0` · 32 ca Edge với fixture cho Support, gồm tìm theo mã hiển thị có dấu #.
- `47dfe854` · `nwsRealHttpsBrowserAndPostgres` đạt cho PERSONAL và BUSINESS với
  bản Web bật riêng `VITE_PRE_INTAKE_TEST=true`. Xác nhận hủy trước tiếp nhận, từ chối hủy
  muộn, xung đột khi hủy lại và kiểm tra ràng buộc của nghĩa vụ gốc. Cả hai đều UNPAID.
- `6b9fb7bb` · `claimIntakeBrowserUsesRealMerchantStaffAndPostgres` đạt. Sau tiếp nhận
  Claim, hai phiên Merchant và CSKH mở cùng ticket từ hàng đợi, phản hồi, giải quyết,
  đề nghị xem xét, mở lại, giải quyết lần hai và đóng. Đọc lại CLOSED, đối chiếu các
  sự kiện trong PostgreSQL. Không có hành động bồi thường.
- `4f746cfd` · BL501-GOAL3-1 trên nhánh thử riêng kết hợp với Goal 2.5 `994874ab`
  thất bại ở lần đăng nhập Operations cho bàn giao đầu tiên sau ba phân công Web.
  Trình duyệt chờ `/ops-auth/me` hết 90 giây. Chưa xác định mã HTTP cho đăng nhập.
  Đã xác minh `BL501_FIN02_FIVE_REVOKED_VERIFIED` và dọn tài nguyên riêng.
  Không còn lượt. Chưa đến POD, thu hộ, nộp quỹ, đối soát hoặc chi mô phỏng.
  `9fb99d3e` bổ sung phân biệt mã trạng thái ba bước đăng nhập, 10 ca kiểm thử đạt.
- `0c0bb47e` · Nhánh thử kết hợp với Goal 2.5 `628c466c` đã qua 14 kiểm thử host
  HTTPS và ba kiểm tra danh mục CI cục bộ. Edge đạt 45 ca phân công và quyết toán.
  Ba ca giao lại ban đầu bỏ qua đã đạt khi bật riêng `VITE_DISPATCH_REATTEMPT_ENABLED`
  cho kiểm thử giao diện. Chưa xác định nguyên nhân lỗi đăng nhập của lô đã đóng.

Các ca trình duyệt dùng API giả lập chỉ chứng minh thao tác giao diện.

#### FIN-02 đến FIN-05 · BL501-GOAL3-9 · 30/12/2026

[PR #248](https://github.com/phamquoainam/logistics-capstone-project/pull/248)
ở `7a63b274` trên `fd5c51f6`. [CI](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/52666330377)
đạt 8/8. Đồng bộ nhóm còn chờ merge và hậu kiểm trên develop.

Lượt 2–8 đều đóng trước khi hoàn tất bàn giao cho quầy. Lượt 9 dùng lô mới
trên HTTPS và PostgreSQL TEST cô lập. Ca
`IdentityGrantApplicationTests#businessCodThroughFinalAssignmentWithOriginalReceipt`
đạt, không bỏ qua bước nào trong cấu hình BL501_THREE và BL501-END-TO-END-1.

- Web đạt 7/7. Android xác minh ba biên nhận thu hộ và sáu POD. Đã thu hồi
  năm quyền FIN-02 trước khi chuyển sang quầy.
- PostgreSQL ghi đúng một đề nghị, một biên nhận 1.037.034 ₫ và một ca đóng.
  Android đọc lại đúng mã biên nhận của Web. Đã thu hồi cả sáu quyền FIN-03.
- Đối soát từ chối đóng sớm. Hai dòng khớp vào quyết toán, một dòng HOLD
  ở ngoài quyết toán. Tổng 691.356 ₫, khấu trừ 106.000 ₫, chi mô phỏng 585.356 ₫.
- Merchant đọc ba vận đơn trên Web. API sao kê khớp cùng quyết toán và
  từ chối sau thu hồi. Đã đóng quyền Finance và dọn tài nguyên riêng.

Lượt này chưa kiểm tra chênh lệch tiền đếm tại quầy hoặc hoàn cước DEC-09.
Kết quả chỉ áp dụng cho lô TEST trên nhánh PR.

Lượt TEST chênh lệch riêng dừng sau khi Web xác minh ba phân công.
Công cụ đọc một phân công yêu cầu tệp không có trong luồng xuất giao theo lô.
Đã thu hồi 5/5 quyền FIN-02 trước khi mở quầy. Chưa thu, nộp hoặc kiểm đếm
trong lượt này. Kết quả đối soát của lô trước giữ nguyên.

Lượt kiểm đếm thứ hai trên lô mới đạt. Ba khoản cùng khai 345.678 ₫.
Android, Web và PostgreSQL khớp một đề nghị, một biên nhận và một ca đóng.
Tổng khai và đếm đều là 1.037.034 ₫, chấp nhận 1.028.034 ₫. Sổ giữ riêng
9.000 ₫ thiếu và 9.000 ₫ thừa. Thu hồi 5/5 quyền FIN-02 trước khi mở quầy,
6/6 quyền FIN-03 sau khi đóng ca. Không chạy quyết toán trên lô này.

<a id="goal3-noncod"></a>
#### CUR-05 và CUR-07 · Kiểm tra không COD ngày 30/12/2026

Các lượt độc lập tại `7a63b274` của [PR #248](https://github.com/phamquoainam/logistics-capstone-project/pull/248)
dùng dữ liệu tổng hợp trên PostgreSQL TEST cô lập. Hai lượt đầu dừng ở công cụ
nghiệm thu. Mỗi lượt tiếp theo dùng lô, chứng thư và quyền tạm riêng.

- **CUR-05** · Web đặt một đơn cá nhân hai kiện, xuất PDF và đổi lịch lên
  phiên bản 2. PostgreSQL khớp. Java kiểm tra SHA từ sai thư mục và từ chối
  chạy trước khi phân công. Đã thu hồi 8/8 quyền tạm và khóa hai tài khoản.
  Còn kiểm tra quét, mất mạng, khởi động lại, gửi lại và nhận tại trạm.
- **CUR-07** · Hai kiện đã qua tiếp nhận, vận chuyển và bàn giao tại trạm.
  Android đăng nhập thành công. Công cụ tìm phân công ở Trang chủ khi chưa
  mở tab Nhiệm vụ. Chưa có POD, báo thất bại hoặc quyết định giao lại trong
  lượt này. Đã thu hồi 55/55 quyền tạm. Bản sửa công cụ nhận đúng sáu vị trí
  kiện trên ba bố cục ngoại tuyến. Cần xác minh lại cùng mã kiện trên Android,
  Web điều phối và PostgreSQL.

Hai lượt đầu đã đóng. Trong hai lượt tiếp theo, Web đặt đơn thành công.
Backend của Pickup từ chối cấu hình thiếu profile TEST. Đã thu hồi 8/8 quyền,
khóa hai tài khoản và xác minh không còn phiên. Ở lô giao lại, Android xác
nhận POD cho kiện đầu và nhận biên nhận giao thất bại cho kiện thứ hai.
Web điều phối chưa đăng nhập thành công. Chưa có quyết định giao lại hoặc
POD tiếp theo. Đã thu hồi 55/55 quyền. Cả hai lô được dọn độc lập.

Ở lượt Pickup thứ ba, Web đã phân công thành công. Tiến trình bị ngắt trước khi
ghi kết quả nhận tại trạm. PostgreSQL tạm đã bị dọn. Đã đóng máy ảo, Metro và
khóa TEST. Thiếu bằng chứng đọc lại từng quyền sau thu hồi.

Ở lượt giao lại thứ ba, Android ghi POD cho kiện đầu và báo vắng người nhận
cho kiện thứ hai. PostgreSQL xác nhận kiện thứ hai chưa giao thành công và
chưa có lần giao lại. Web hết thời gian chờ phản hồi đăng nhập. Đã thu hồi
55/55 quyền và dọn lô TEST. Chưa có bằng chứng POD sau giao lại trên lô này.

Ở lượt giao lại thứ tư, Android ghi nhận POD đầu và báo vắng người nhận
trên kiện thứ hai. Trình duyệt mất kết nối khi lấy CSRF trước khi gửi
đăng nhập. Đã thu hồi 55/55 quyền. Không có quyết định giao lại ở lượt này.

Lượt giao lại thứ năm bị ngắt khi Android đang xử lý lượt giao đầu.
JVM và PostgreSQL tạm đã dừng trước khi có biên bản thu hồi. Không có
kết quả cho phân công kế tiếp hoặc POD sau giao lại. Đã dọn thiết bị,
Metro, chứng thư riêng và ClamAV. Chưa xác minh được số quyền thu hồi.

**CUR-07 · Giao lại lần 6 PASS trên 7a63b274.** Android ghi nhận POD
kiện đầu và biên nhận vắng người nhận cho kiện thứ hai. Operations đăng
nhập một lần, duyệt giao lại đúng kiện. PostgreSQL xác nhận liên kết với
phân công gốc và biên nhận, cùng vận đơn, trạm và Courier. Android giao
thành công trên phân công mới. Hai kiện có hai POD hợp lệ và hai kết quả
giao cuối. Đã thu hồi 55/55 quyền, đóng thiết bị và dọn lô. Kết quả chỉ
áp dụng cho giao lại, chưa kết luận toàn bộ CUR-07.

Ở lượt Pickup thứ tư, Android chặn quét trùng nhãn đầu, đưa nhãn thứ hai
vào hàng đợi và hiển thị trạng thái chờ đồng bộ. Sau khi gỡ chuyển tiếp cổng,
công cụ chưa quan sát được thông báo mất kết nối. Chưa xác minh khôi phục,
đồng bộ và nhận tại trạm. Đã thu hồi 8/8 quyền, khóa cả hai tài khoản và
xác minh không còn phiên hoặc mã làm mới có hiệu lực.
Lượt thứ năm đã chờ đóng kết nối cũ sau khi gỡ chuyển tiếp. Bộ kiểm tra
vẫn không quan sát được thông báo mất kết nối. Đã thu hồi 8/8 quyền,
khóa hai tài khoản và xác nhận không còn phiên.

Lượt Pickup thứ sáu chặn nhãn trùng, ngắt chuyển tiếp API và kiểm tra
không còn kết nối. Android giữ một nhãn chờ với số lần đối soát bằng 0.
Sau khi khởi động lại, ứng dụng đồng bộ và xác nhận lấy hàng. Công cụ
không tìm được duy nhất thẻ bàn giao và nút đối soát trong cùng một ảnh
cây giao diện. Chưa kiểm biên nhận tại trạm hoặc tra cứu của khách hàng.
Đã thu hồi 8/8 quyền, khóa hai tài khoản và kiểm tra không còn phiên.
Ở lượt Pickup thứ bảy, Web đặt đơn thành công. Công cụ dừng trước khi
gửi lệnh phân công vì chưa nhận được tín hiệu sẵn sàng từ Web điều phối.
Đã thu hồi 8/8 quyền. Thử nghiệm ngoại tuyến xác minh cách đọc thẻ trên
Android nhưng chưa chứng minh trạm nhận hàng trong lô này.
Lượt thứ tám đã khởi tạo phiên Web, đăng nhập một lần và phân công
thành công. Công cụ Android từ chối mã phạm vi cũ trước bước quét.
Đã thu hồi 8/8 quyền. Đối chiếu phạm vi được chuyển lên trước khi mở lô.

**CUR-05 · Pickup lần 9 PASS trên 7a63b274.** Web đặt đơn cá nhân hai kiện
và phân công thành công. Android chặn quét trùng, lưu một nhãn chờ khi API
mất kết nối, chưa ghi lần đối soát nào. Sau khi khởi động lại và đồng bộ,
Courier xác nhận lấy đủ hàng. Thẻ chờ và thẻ đã nhận cùng phân công và hai
kiện. Web trạm nhận hàng. PostgreSQL xác nhận hai lần quét, một lần lấy,
một biên nhận và hai phiên bản custody cùng bằng 2. Cước vẫn UNPAID.
Khách hàng mở và tải lại trang, cùng sự kiện tiếp nhận tại trạm và thời điểm
ghi trong PostgreSQL. Đã thu hồi 8/8 quyền, khóa hai tài khoản, không còn
phiên hoặc mã làm mới. Chưa kết luận toàn bộ CUR-05.

Ở lô trả trạm riêng, Courier xác nhận và đọc lại cùng biên nhận. PostgreSQL
xác minh chưa chuyển kiện ở bước này. Operations đăng nhập, quét và nhận
đúng một kiện. Quyền giữ kiện chuyển về trạm đúng một lần, không có POD,
giao lại hay thay đổi tài chính. Sau khi thu hồi sớm một quyền, Android bị
từ chối đọc, không phát sinh chuyển kiện mới. Đã thu hồi 58/58 quyền.
Kết quả toàn lượt **FAIL**. Phép kiểm cuối của bộ kiểm thử giao thành công
`DeliveryAssignmentNativePostgresCases.assertDeliveryFacts` đòi phiên bản 2
của từng kiện đã giao. Lô trả trạm không có bản ghi giao thành công.

**Kiểm tra giao diện ngoại tuyến trên Android 14.** Với các thành phần ở
`7a63b274`, QA 50 mở Nhiệm vụ, chọn đúng kiện khi thứ tự trên màn hình đảo
ngược, chụp hai ảnh bằng camera máy ảo và báo thất bại giữa hai lần chụp.
Kiện đã chọn xuất hiện trong phân công mới một kiện. QA 51 đi từ Trang chủ
đến hàng đợi Pickup trống, tải lại, đọc cả hai mã kiện và mở camera. Hai ca
dùng dữ liệu mẫu, không đăng nhập hoặc gửi lệnh đến Backend. Kết quả này
bổ sung bằng chứng giao diện C11. Mẫu C13 chỉ có đối chiếu Web vì
`ReturnHandoverHttp` dành bước xác nhận hoàn cho khách hàng và trạm.

#### FIN-03 và FIN-06 · Giới hạn bằng chứng tài chính

- Bộ 113 ca giao diện đã đạt gồm 33 ca `cashier-count.spec.ts`. Các ca này
  kiểm tra hiển thị thiếu và thừa riêng, từ chối bù trừ và bảo toàn khóa
  khi mất phản hồi. Lượt 9 kiểm đếm khớp tiền. Dòng HOLD trong đối soát
  không chứng minh đã kiểm đếm thiếu hoặc thừa tiền tại quầy.
- `CodCorrectionHttp` tách thao tác của Courier và Cashier. Ở `7a63b274`,
  chưa có triển khai `Admission.assignedPreview` cho phiên chạy thực và
  ứng dụng Courier chỉ hiển thị kết quả đếm. Không kích hoạt thu bù hoặc
  xác nhận trả tiền thừa bằng quyền đọc.
- Bộ kiểm thử Finance Charges đạt 26/26, gồm ba ca H2 cho
  `JdbcSimulatedFreightRefundsTests`. [Hợp đồng Finance Charges](../../contracts/finance-charges-authority/README.md)
  giới hạn migration hoàn cước V98.7 ở cơ sở dữ liệu TEST riêng. Chưa có
  nguồn hủy hợp lệ sau thu tại trạm và trước dịch vụ, cặp quyền duyệt và
  thực thi độc lập, hoặc quyền ghi cơ sở dữ liệu theo phạm vi. Chưa chạy
  hoàn cước DEC-09 xuyên hệ thống. Ngày 30/12, Nam hoãn thực thi ca này
  trong đợt nộp hiện tại. Giữ BLOCKED theo phạm vi FR-F04 và M5.3-05.
  Trong phép thử H2 bổ sung, hai phê duyệt độc lập tranh cùng khoản thu
  53.000 ₫ bằng hai khóa khác nhau. Một giao dịch ghi biên nhận, giao dịch
  kia bị từ chối. Tra theo từng khóa chỉ trả biên nhận của giao dịch đã ghi.
  Chưa xác minh số dư qua phiên Finance thực trên cùng đơn hủy.


### Goal 4.1 · Unified COD in isolated TEST

[ADR-0029](../architecture/decisions/ADR-0029-unified-test-cod.md) binds
Spec005, Spec017 and Spec019. V123 upgrade and baseline rejection are covered
by `IdentityGrantApplicationTests.unifiedCodPreservesTestBaseline`.
`roadServiceBookingIsolated` covers service variants, multi-parcel Booking,
replay and pre-intake cancellation. It also verifies V124 owner-only statement
provisioning, rejection, replay, audit and revocation. The upgrade test checks
that the function authority and current grants survive V124. `CodHistoryTests` and
`MerchantStatementReadTests` cover the read boundary. These are scoped
checks, not evidence of a complete Booking-to-Statement run.

V125 uses the same isolated upgrade suite. `ReconciliationJournalTests`
covers the preview boundary, carry-forward and midnight. `SettlementPeriodTests`
checks settlement regressions. `ReconciliationReceiptHttpTests` and
`reconciliation-read.spec.ts` exercise the optional cutoff contract.
