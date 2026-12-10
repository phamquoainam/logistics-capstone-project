# UX/UI Standards — ArgoPost Professional Product Experience

**MASTER UX/UI QUALITY LOCK — Owner Nam, 10/12/2026.** Tiêu chuẩn bắt buộc cho
Nam, Hoàng, Triết và toàn bộ Task/Increment M0–M6, kể cả chức năng đã DONE.
Hợp nhất tiêu chuẩn hiện có; đây là nguồn canonical chung về thiết kế và trải
nghiệm, không tạo Design System, nguồn trạng thái hoặc quy trình duyệt thứ hai.
UX và UI phải cùng đạt: đầy đủ chức năng, dễ hiểu, hiệu quả, nhất quán và chỉn chu.
Mục tiêu là sản phẩm logistics có chất lượng sử dụng thực tế, không chỉ prototype,
template, màn hình đẹp riêng lẻ hoặc tập hợp API PASS.

## Phạm vi, nguồn thiết kế và ranh giới

Áp dụng cho đúng năm nền tảng: **Customer Portal** (Personal/Business), **Carrier
Operations Portal**, **Carrier Business & Finance Portal**, **Administration
Console** và **Courier Mobile App**. Cùng ngôn ngữ thương hiệu cam–xanh và semantic
patterns; bố cục, mật độ và thao tác phù hợp từng workspace và thiết bị.

**PUBLIC WEBSITE IS STRICTLY EXCLUDED.** Không redesign, restyle hoặc thay đổi
content, navigation, layout hay behavior Public Website theo Quality Lock này.
Giữ nguyên giao diện hiện tại, kể cả khi thay shared styles, fonts, tokens,
components hoặc assets. Trước shared change, xác định Public consumers; scope
portal styles/components phù hợp và kiểm regression Public bị ảnh hưởng. Quy tắc
cũ về thông tin dịch vụ rõ ràng, không testimonial/thống kê bịa vẫn giữ hiệu lực;
baseline responsive Public hiện hữu không trở thành yêu cầu redesign mới.

Nguồn thiết kế: [North Star](../implementation/ARGOPOST_PROJECT_NORTH_STAR.md),
[AGENTS](../../AGENTS.md), accepted business/security contracts, [canonical specs](../../specs/INDEX.md),
task specifications/wireframes, [portal navigation](../portal/navigation-permissions.md),
[journeys](../portal/journeys.md) và actual Design System/source/runtime. Trạng thái
thực tế lấy từ [Task Directory](README.md), không suy từ bảng target design cũ.
Không phụ thuộc external visual references, clone sản phẩm/brand khác hoặc lấy
benchmark lịch sử làm chuẩn visual mới. Không thay business scope, quyền, dữ liệu,
menu hay acceptance để đạt thẩm mỹ; tài liệu PROPOSED không tự thành contract.

## Brand identity và Design System hiện hữu

Binding nguồn tại develop `0aee9a7248b528caabbbfcffd5fda393cf966349`; khi triển khai
đối chiếu delta của actual source. Bảng dưới phân biệt token đang có với gap cần
rà soát, không khẳng định cả năm nền tảng đã thống nhất implementation.

| Nguồn hiện hữu | Giá trị / binding đã xác minh | Cách sử dụng và bảo toàn |
|---|---|---|
| [Customer workspace CSS](../../app/frontend/web/src/customer/workspace.css) | `--pw-orange: #ff7a00`, `--pw-navy: #0b2d5b`; `--pw-muted: #65758b`, `--pw-border: #e5e9f0`; `--pw-font` dùng system/Segoe UI stack | Cam–xanh của workspace hiện có; tái sử dụng semantic intent và tokens, không tự chọn palette mới |
| [Internal shell CSS](../../app/frontend/web/src/internal/internal.css) | `--iw-orange: #ff7a00`, `--iw-navy: #0b2d5b`; nền `#f4f6fa`; Inter/system fallback, base `14px/1.6` | Operations, Business & Finance, Admin dùng nền tảng shell chung; không union session/permissions |
| [Admin CSS](../../app/frontend/web/src/admin/admin.css) | Cùng cam `#ff7a00` và xanh `#0b2d5b`, còn nhiều literals | Hợp nhất usages qua tokens khi có gap thực sự; không tạo palette/DS riêng |
| [Mobile shell](../../app/frontend/mobile/src/features/navigation/CourierShell.tsx), [Login](../../app/frontend/mobile/src/features/auth/LoginScreen.tsx) | Native StyleSheet còn literals như `#0f52ba`, `#12263a`, nền `#f4f6f8`; chưa có token layer chung với Web | Rà soát mapping về brand cam–xanh hiện hữu và semantic roles theo ownership; không gọi màu legacy là brand mới hoặc ép CSS/layout Web sang Native |
| [Public CSS](../../app/frontend/web/src/customer/public.css) | Token riêng `--mp-orange: #ff6801`, `--mp-blue: #164b80`, `--mp-navy: #012451` | **Giữ nguyên**. Customer auth có tái sử dụng Public styles/header/brand; thay auth/portal cần scoped adaptation và kiểm Public consumers, không đổi toàn cục `--mp-*` |

Đối chiếu [WorkspaceShell](../../app/frontend/web/src/customer/WorkspaceShell.tsx),
[InternalShell](../../app/frontend/web/src/internal/InternalShell.tsx),
[InternalApp](../../app/frontend/web/src/internal/InternalApp.tsx) và Native shell
trước khi bổ sung UI. Global/demo styles hoặc tài liệu architecture PROPOSED
không ghi đè actual brand hay tự cho phép thay frontend architecture.

- Một Design System được tái sử dụng và cải thiện theo gap. Chuẩn hóa semantic
  colors, typography (size/weight/line-height), spacing/grid, borders/radius,
  elevation, icons, focus, breakpoints và states từ foundations hiện hữu. Không
  đặt bộ font/màu/spacing/style riêng theo từng màn hình hoặc thêm thư viện chỉ
  để tạo phong cách mới; giữ fallback có thể chạy thực tế.
- Cam/xanh dùng có chủ đích cho brand, CTA, action, selected/active navigation và
  highlights/chart có nghĩa; nền trung tính, nội dung dễ đọc. Không phủ accent
  khắp màn hình. Success/warning/error/info/neutral/pending/disabled/unavailable
  có semantic khác nhau, text/icon khi cần và contrast được kiểm; màu không phải
  tín hiệu duy nhất. Không coi màu thương hiệu tự động đạt contrast ở mọi cỡ chữ.
- Reuse buttons/icon buttons, inputs/selects/check/radio/date-time, search/filter,
  tabs, tables/pagination, menus, modal/drawer/sheet, tooltips, badges, alerts/toasts,
  loaders/skeleton, empty/error/confirmation, header/breadcrumb/navigation. Các
  trạng thái default/hover/focus/active/disabled/pending/error phải đúng khi áp dụng.
- Dùng patterns chung cho list/detail/create-edit, multistep form, queues, audit,
  timeline, master-detail, dashboard, responsive, denied/recovery. Web và Native
  thống nhất ý nghĩa, thương hiệu và interaction conventions; giữ native controls,
  navigation và touch behavior phù hợp thay vì thu nhỏ desktop.

## Nguyên tắc thiết kế

- Mỗi màn hình trả lời: ai dùng, đang ở đâu, quyết định gì, thao tác tiếp theo,
  dữ liệu nào cần và cách quay lại đúng context. Hierarchy rõ, một primary action
  theo current state; secondary actions dễ tìm, không trình bày mọi action cùng
  mức ưu tiên. Minimalism vẫn giữ đủ business facts, cảnh báo, số tiền và audit.
- IA nhóm theo nghiệp vụ, active navigation rõ, không lồng nhiều tầng vô ích,
  duplicate navigation, dead end, tab không cần thiết hoặc menu giả vờ đã có
  functionality. Giữ canonical menus/routes và capability/delivery availability;
  unavailable có giải thích, không dead button. UI visibility không thay Backend
  authorization; không hợp nhất authority chỉ vì dùng chung shell.
- Role/resource-aware UX; selector tổ chức/facility/site chỉ hiện khi có nhiều
  authorized contexts và cần cho tác vụ. Chuyển context phải tránh dữ liệu cũ lộ
  sang context mới; giữ current membership/permission checks và logout cleanup.
- Mật độ phù hợp tác vụ: internal gọn, readable, dễ quét và thao tác lặp; Customer
  rõ từng bước; Native thuận tiện tác nghiệp. Progressive disclosure cho metadata,
  UUID/log/event codes, technical detail và thông tin phụ; không dump API payload
  lên màn hình. Không giấu thông tin, warning hoặc controls bắt buộc theo contract.
- Bố cục sạch, cân bằng, purposeful; không thêm maps/GPS/ETA, route optimization,
  fleet visibility hoặc kết quả nghiệp vụ khi chưa có genuine source và scope.

## Tables, forms và dashboards

Tables là workspace chính khi người dùng cần so sánh, tìm và xử lý nhiều records.
Chọn đúng cột, width/alignment/row height/density; text dễ quét, số/currency/weight/
quantity căn phù hợp, date/time/timezone/units/status nhất quán. Search, filters,
sort, paging, selection và row/bulk actions phải có authoritative API/permission
support; không thêm controls chỉ vì mẫu có. ID dài và audit metadata đưa vào detail.
Loading/empty/error rõ, keyboard dùng được; table overflow có chủ đích khi cần.
Không biến mọi list thành giant cards; card list phù hợp mobile/visual tasks,
master-detail/drawer chỉ dùng khi giúp giữ context và giảm thao tác.

Forms có labels, required/optional rõ, validation gắn field, input phù hợp, summary
và confirmation đúng policy. Giữ input hợp lệ khi lỗi, unsaved-change protection
khi phù hợp, focus đúng lỗi, không submit trùng khi pending. Multistep cho form
phức tạp; giảm nhập lại và redundant steps nhưng giữ authorization, validation,
confirmation/SoD và nghiệp vụ bắt buộc.

Dashboard/KPI/chart chỉ khi có quyết định nghiệp vụ cụ thể, genuine source,
định nghĩa/calculation, scope/filter/time range, freshness/as-of/lag và action hoặc
drill-through phù hợp. Chọn chart dễ hiểu, không filler widgets, donut/map/animated
counters hoặc metric lặp. Phân biệt zero, no data, loading, unavailable, forbidden
và error. Không hardcode counts, revenue, SLA, financial metrics hoặc progress;
UNPAID không phải revenue/PAID, unavailable không phải zero.

## Customer Portal — Personal và Business

Personal cần hành trình dễ hiểu: dashboard, Quote/Booking/summary, shipment list/
detail/Parcels, labels/documents, Tracking, addresses/profile, pickup, cancellation/
amendment, reattempt/Return, notifications, support/claims theo accepted scope.
Booking phức tạp có các bước sender → recipient → Parcels → service → Quote →
confirm; tái sử dụng dữ liệu hợp lệ, giữ input, làm rõ giá/điều kiện trước xác nhận.
Shipment Detail ưu tiên mã dễ nhận biết, genuine status/timeline, transport và
Parcel progress, financial information được phép, actions/documents/support liên
quan; không tràn UUID, event codes hay private operational payload.

Business là workspace xử lý nhiều shipment/người dùng: dashboard, single/bulk
Booking, team/membership, facilities/profile, billing/COD statements/settlement,
integrations/API/webhooks và support theo canonical delivery scope. Dùng tables,
filters và context phù hợp, không chỉ thêm menu vào Personal. Tái sử dụng components
và patterns; giữ organization/resource isolation và current authority. Không hiển
thị switcher vô nghĩa khi chỉ có một context hoặc cấp quyền từ membership đơn thuần.
Customer Web phải dùng tốt trên mobile; không biến responsive Web thành bằng chứng
Native camera/POD/offline acceptance.

## Carrier Operations Portal

Theo canonical scope: Intake, Inventory, Sorting, Manifest Draft/Seal, Planning,
Driver Assignment, Handover, Transport, Receiving/discrepancy, incidents/handling,
Actual Reroute, Eligibility, delivery assignment/release, Pickup, Return/reverse
logistics và walk-in/partner. Danh sách này giữ target coverage, không mở thêm
authority hoặc yêu cầu triển khai các mốc sau ngoài task đang giao.

- Workspace gọn: site context, queues/tables/filter, scan/action panel, master-detail
  và history/timeline khi có ích; không landing page, analytics filler hay giant
  Parcel cards. Hỗ trợ keyboard/scan, repeated operations và feedback rõ.
- Hiển thị current operation/site, expected và actual exact Parcel set/count,
  discrepancies, current state, next actions và blockers. Seal/Handover/Receiving/
  Release/Reroute có validation, confirmation và failure/recovery đúng policy;
  không optimistic success cho custody hoặc irreversible transition.
- Trip Detail: identity/state, assigned Driver, origin, **effective receiving
  destination**, route/continuation, Seal/Manifest, Parcel summary, history,
  incidents và allowed actions. Không gọi Carrier-planned Final là Customer-booked
  Station khi Booking chỉ chốt vùng đích; không dùng fake GPS/ETA/map.
- Incident inbox thể hiện state, severity theo policy, thời điểm, ACK/resolution
  deadlines/overdue, site và actions; chỉ nhấn mạnh urgency thực sự. Handling,
  Actual Reroute và custody movement là các kết quả khác nhau; UI phản ánh đúng
  authoritative facts, không suy trạng thái từ HTTP success hoặc chỉ từ Seal.

## Carrier Business & Finance Portal

Ưu tiên precision, traceability, audit, trust và hiệu suất xử lý tài chính. Theo
ownership/contracts: Commercial/pricing/tariff/policy, obligations, COD collection/
remittance, cashier verification, reconciliation/discrepancy, settlement/statements,
billing/receivables/adjustments, support/claims. Không chuyển Merchant governance
khỏi Administration hoặc tạo quyền tài chính từ portal label.

Tables đọc được với currency/amount căn nhất quán, source references, period/dates,
status, expected/actual/difference, actions và history. Phân biệt collected, remitted,
reconciled, settled, unpaid, outstanding; không frontend sums thay canonical amounts,
generic fintech cards hoặc ambiguous success. Amount/source validation, reason,
policy confirmation, duplicate prevention, SoD và genuine receipt/audit phải giữ.
Metadata chi tiết nằm đúng chỗ; không có approval shortcut hoặc sửa immutable ledger.

## Administration Console

Enterprise governance theo canonical dashboard, Identity/IAM/roles/permissions/
scopes, Merchant, Network/sites/coverage/routes, SLA/risk/health, policy, audit và
configuration. Giữ **chín menu cha, ADM-01…ADM-23** và mandatory tabs; không biến
Admin thành dashboard chứa mọi workflow của domain khác. Metrics có scope và
source thật, thiếu source hiển thị unavailable.

Permission UX thể hiện actor, current role/context, resource, effective capability,
grant state/expiry và actions. Raw codes trong authorized details khi cần; role
label không phải authority. Grant/revoke/disable/policy operations cần confirmation,
audit và server-side authorization đúng contract, không thao tác đặc quyền chỉ
vì UI hiển thị action. Giữ riêng các admission/session contexts.

## Courier Mobile App

Thiết kế Native cho thao tác hiện trường, một tay, ngoài trời: readable text,
touch targets phù hợp, navigation/header/task cards/status/primary hoặc bottom
actions nhất quán, sheet/confirmation khi hữu ích. Một cột, không desktop thu nhỏ,
oversized headers hoặc nested cards. CTA không bị keyboard, bottom navigation,
safe area, modal hoặc scrolling che; kiểm focus, validation và acknowledgement.

Theo accepted scope: login/tasks/Trip, ACK, DEPART/ARRIVE, incidents/effective route,
delivery assignment, scan/load, delivery attempt/POD/COD, pickup, failed delivery,
reattempt, handback/team lead và offline queue/sync. Mỗi current state có action
chính rõ. Scanner phân biệt valid/invalid/duplicate/wrong/missing, denied permission,
camera failure và retry; capture, upload và confirmation là những bước khác nhau.

Giữ input và recovery qua keyboard/rotation/interruption/restart/network theo
policy; online/offline/pending sync/sending/confirmed/failed/conflict/action-required
phải dễ phân biệt. Local pending không phải Delivered/Paid/custody transfer.
Giữ original operation key, current assignment/session, expiry/revocation/logout,
private-data cleanup và PII tối thiểu. Không giả native outcomes bằng fixture/API
hoặc responsive screenshots.

## Interaction states, responsive và accessibility

Mọi workflow có các trạng thái áp dụng: initial, loading, empty, populated,
validation error, business rejection, unauthenticated, forbidden, unavailable,
stale/version conflict, pending, success, failure, retry và disabled. Loading giữ
layout ổn định; empty có next step khi được phép. Error dễ hiểu, reason/recovery
phù hợp, không raw internals/exception hoặc lộ private data. Giữ input hợp lệ;
success chỉ sau genuine confirmed outcome; không retry mutation mù khi mất response.

Baseline Web để chọn viewports kiểm: internal 1440×900 và 1024×768; Customer thêm
390×844, cùng actual target laptop/mobile khi khác biệt. Native kiểm actual
emulator/device, keyboard, camera và supported configurations. Không page-wide
horizontal overflow, clipping, overlap, unreadable text, inaccessible navigation
hoặc CTA bị khuất; intentional table overflow được phép nếu dùng được.

Kiểm contrast, keyboard navigation, visible focus, labels/action names, field-error
association, non-color cues và touch usability. Không tự claim WCAG certification
hoặc Figma/pixel match khi chưa có audit/nguồn. Không bắt users đi thêm bước chỉ
để bù bố cục; cũng không bỏ controls bảo vệ nghiệp vụ để giảm số lần bấm.

## Anti-AI-slop và nội dung

Mọi element phải có mục đích. Không generic template, arbitrary gradient/glass,
quá nhiều radius/shadows/floating hoặc nested cards, icon mọi label, badge mọi
cột, oversized KPI, fake chart/illustration, animation vô nghĩa, workspace hero,
marketing copy, placeholder/dead buttons, hardcoded demo outcomes, repeated
headings/text/status/actions, duplicate navigation hay unnecessary tabs. Tránh
cả whitespace lãng phí và màn hình quá chật; không random fonts/spacing/colors/
borders hoặc technical documentation dump. Chất lượng không đo bằng số components.

## Quy tắc điều chỉnh wireframe

Wireframe là functional hierarchy, không phải mockup pixel-perfect. SVG không
chứa runtime data; dấu — và mã/số lượng ghi rõ minh họa không là test evidence.
Được đổi layout, giảm cards, gộp controls, dùng drawer thay page hoặc ngược lại
khi giữ actor/quyền/scope, mandatory data/actions, acceptance và Design System.
Không tự xóa required functionality hoặc thêm disclosure ngoài contract. Ghi lý
do ngắn và actual desktop/mobile evidence phù hợp trong PR; không thêm UI approval
chain. Khi chưa có pattern phù hợp, chọn bố cục đơn giản dựa trên foundations có
sẵn và bổ sung reusable pattern nhỏ nhất, không tạo DS khác.

## Retrospective M0–M6 và phối hợp

Thực hiện gap-driven trong task/PR/evidence hiện có, theo [Brownfield assessment](WORKFLOW.md#brownfield-assessment)
và [production-oriented delivery](../../AGENTS.md#production-oriented-delivery):

1. Kiểm kê screens/routes/roles/workflows liên quan trên actual source/runtime,
   canonical specifications và evidence: implemented, missing/incomplete,
   placeholder hoặc unavailable. Đây là mô tả coverage, không tạo Task Status mới.
2. Kiểm actual populated/loading/empty/error, responsive và permission-dependent
   states. Không kết luận compliant chỉ từ source hoặc static screenshots.
3. Phân loại findings: `COMPLIANT`, `VISUAL_REFINEMENT`, `DESIGN_INCONSISTENCY`,
   `USABILITY_DEFECT`, `FUNCTIONAL_GAP`, `ACCESSIBILITY_GAP`, `DEFERRED_POLISH`.
   Đây là nhãn review UX, không status/gate mới; giữ compliance classifications
   khác tại AGENTS mục 8. Ghi affected Task/owner, exact source/runtime evidence,
   impact, root cause, smallest remediation, authority/dependency và verification.
4. Sửa shared root cause khi phù hợp, phối hợp affected owners, publish usable
   components/patterns sớm và kiểm consumers; giữ Public Website nguyên trạng.
5. Sửa portal-specific hierarchy/density/navigation/interaction và mandatory
   screens/controls/states còn thiếu, kết hợp UX và UI; không chỉ đổi CSS/màu.
6. Verify affected behavior/responsive/regressions; chỉ reopen material affected
   Task/Increment/E2E mất DoD, giữ lịch sử và valid evidence, không reset Milestone.
7. Áp dụng ngay từ design của remaining M5–M6, không đợi cuối dự án redesign toàn bộ.

Ownership theo Task Directory: Nam Customer/Commercial/Finance và screens được
giao; Hoàng Operations/Admin/internal shared patterns và screens được giao; Triết
Courier Mobile/Dispatch và screens được giao. Không thay domain ownership. Trước
shared change inspect/reuse, thống nhất pattern và impact với owner liên quan,
bàn giao reusable output sớm và chạy applicable cross-portal regressions. Không
tạo ba Design Systems hoặc quy trình ký duyệt mới.

Giữ Accelerated Execution Strategy, Full DoD Quality Lock và P0 critical path.
Ưu tiên: critical security/business/usability defects → acceptance blockers →
mandatory missing screens/controls/states → shared inconsistencies → portal
refinement → non-blocking polish. Làm independent authorized work lúc chờ CI hoặc
dependency, quay lại P0 tại safe checkpoint khi được gỡ. Không thay frozen
candidate ngoài authorized scope, trì hoãn material agreed-quality gaps vô hạn,
redesign phần đã tốt, thêm milestone/governance hoặc kéo dài bằng cosmetic
perfectionism. Bảo toàn Goal, WIP, branches/worktrees, approvals, cohorts, volumes
và checkpoints.

## Visual acceptance

Mở actual runtime đúng revision/config, URL/menu, actor/role/resource scope sau
Compose readiness; dùng Browser và Native khi áp dụng theo [Runtime Testing](RUNTIME-TESTING.md).
Kiểm hierarchy, typography/brand/spacing/density, navigation, table/form readability,
primary/secondary actions, states/validation, keyboard/focus/touch, responsive,
operational efficiency, accessibility, error/recovery, permission-dependent UI,
reload/persistence và genuine API/PostgreSQL outcomes. Không dùng build/unit/API
PASS hoặc screenshot đẹp thay mandatory functional/runtime acceptance.

Material changes cần before/after screenshots hoặc runtime evidence khi có giá
trị, relevant viewports và genuine populated data; thêm negative states liên quan.
Synthetic LOCAL/TEST inputs theo testing policy, business outcomes phải do genuine
approved workflows; không fabricate visual completeness hoặc lộ secrets/PII.
Ghi expected/actual, defects/fixes và limitations ở evidence hiện có. Backend-only/
infrastructure không có actor-facing UI: ghi UI N/A có lý do và kiểm actual consumer/
health/API/DB, không tạo màn hình vô nghĩa.

Trước công bố ArgoPost v1.0 hoàn chỉnh, ba member kiểm năm nền tảng như một sản
phẩm: canonical functionality, unified orange–blue identity/DS, visual hierarchy,
density/navigation/workflows/states, efficiency/responsive/basic accessibility,
genuine data/security/privacy/recovery, không placeholders/fake KPIs/dead ends/
material usability defects/AI slop; **Public Website không bị đổi ngoài ý muốn**.
Gap-only remediation, reuse compatible evidence, giữ fresh integration, required
CI, protected merge và post-merge verification theo Full DoD. Không công bố
Professional Product Experience khi còn material gaps; chất lượng UX thương mại
không tự xác nhận Production readiness hoặc cấp deployment/business authority.

UX đẹp nhưng khó dùng, hoặc đủ chức năng nhưng thiếu nhất quán/khó hiểu, đều chưa
đạt. Giữ business correctness, authorization/security/privacy, financial/custody
integrity và genuine producer facts; không giảm quality gates để tăng tốc.
