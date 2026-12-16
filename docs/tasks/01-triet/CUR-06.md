# [CUR-06] Line-haul Driver: nhận chuyến, vận chuyển và đến đích

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUR-06` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cur-06) (nguồn duy nhất) |
| Branch đề xuất | `feature/cur-06` |
| Portal / menu | Courier Mobile / Trips, Handover, Arrival |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-07.a](../02-hoang/OPS-07.md), [CUR-02.a](../01-triet/CUR-02.md) |
| Đầu ra được dùng bởi | [CUR-08](../01-triet/CUR-08.md), [OPS-08](../02-hoang/OPS-08.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §10 R13, §25 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện line-haul driver: nhận chuyến, vận chuyển và đến đích trong phạm vi Courier Mobile / Trips, Handover, Arrival. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-07](../02-hoang/OPS-07.md), [CUR-02](../01-triet/CUR-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Line-haul Driver, Station Clerk, Hub receiver.

**Không thuộc phạm vi / tránh dư thừa:** Không có CTA giao Recipient hoặc xác nhận thay Hub. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Departure/arrival proof là đầu ra; Hub nhận thật thuộc OPS-08.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

Trip/Manifest/Handover thuộc Hoàng; Triết triển khai client Driver và consumer qua contract Spec013. Việc import task này không xác lập transport issuer/key/proof authority chưa có.

**Legacy scope:** [B-S3-01](../TASK-MAPPING.md#b-s3-01), [B-S3-02](../TASK-MAPPING.md#b-s3-02)

## 3. Business workflow & rules

1. Hiển thị chuyến và manifest hợp lệ.
2. Xác nhận nhận hàng với seal/exact set qua contract OPS-07.
3. Ghi thời điểm và proof vận chuyển, báo đến đích hoặc sự cố.

**Ràng buộc hành vi:** Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử.

**Data invariants:** TripAssignment, manifest reference, transport proof, trip event; unique event operation, FK trip/seal/actor; không lưu bản sao mutable manifest.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Courier Mobile / Trips, Handover, Arrival. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUR-06 — Chuyến trung chuyển](../wireframes/CUR-06.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Trips list/detail có origin/destination, manifest/seal, expected count; Handover scanner và proof, nút depart/arrival theo trạng thái; incident form; không có CTA giao Recipient.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Chuyến trung chuyển | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Trip list; Incident form; Operations: Transfer detail đối chiếu proof và trạng thái |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Điểm đi → điểm đến | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Manifest / seal | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Danh sách kiện và bằng chứng | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Trạng thái chuyến | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận bàn giao | CTA chính | Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử |
| Khởi hành / Đến điểm | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không có CTA giao Recipient hoặc xác nhận thay Hub. Mọi biến thể phải giữ được thao tác chính và điều kiện: Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET assigned trip; POST acknowledge/handover/depart/arrival/incident theo OPS-07; xác minh driver, seal, exact set, source proof và state; dùng custody service chung, arrival không chuyển holder Hub.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử |
| Transaction / retry | TripAssignment, manifest reference, transport proof, trip event; unique event operation, FK trip/seal/actor; không lưu bản sao mutable manifest. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

TripAssignment, manifest reference, transport proof, trip event; unique event operation, FK trip/seal/actor; không lưu bản sao mutable manifest.

**Tiêu chí read-back riêng:** Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Trip mobile
- transport proof
- custody service consumer

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/013-linehaul-trip-hub-transfer/spec.md); reuse: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Bảng baseline trên là lịch sử.** Không dùng câu “chưa có source” của baseline để triển khai lại các producer/consumer đã tích hợp. Binding hiện hành ở mục 7.1; Network/Operations facts vẫn thuộc Hoàng, không tự tạo grants/proof/custody.

<a id="cur06-current-binding"></a>
### 7.1. Current source binding — 07/12/2026

Baseline support `28a871cf1c924c8b636e2851169c13999acd717a` và candidate `4315bc7e486cf6ced52a9c0e32486d1439c74e5f` có cùng Backend/main, dedicated Mobile Handover/Transport/API. Sau441, follow-up CUR02 bổ sung input mã nhãn thủ công khi camera chưa được cấp quyền trong Handover; trước đó không có fallback này. Wire/service/backend/Native trust giữ nguyên, nhưng UI/bundle và client source binding thay đổi: frozen4315/APK893f không bao phủ UI mới. Cần reconcile final source/artifact/CI trước finite clock. Task IN_PROGRESS, full DoD chưa đạt.

| Phần | Source / registration hiện có và boundary |
|---|---|
| Native entry và UI | [CourierShell](../../../app/frontend/mobile/src/features/navigation/CourierShell.tsx) gọi [CourierLinehaulHandoverScreen](../../../app/frontend/mobile/src/features/handover/CourierLinehaulHandoverScreen.tsx) và [CourierLinehaulTransportScreen](../../../app/frontend/mobile/src/features/transport/CourierLinehaulTransportScreen.tsx). Service [courierLinehaulHandoverService](../../../app/frontend/mobile/src/features/handover/courierLinehaulHandoverService.ts) + [courierNativeApi](../../../app/frontend/mobile/src/platform/api/courierNativeApi.ts) dùng authenticated HTTPS/current session, exact Trip/Seal/full Parcel set, durable original-key/ETag recovery. Không dùng fixture Trip để nhận handover/transport thật. |
| Wire / owning source | [Linehaul contract](../../../contracts/linehaul-transfer/README.md), `handover.schema.json` và `transport.schema.json`: actual Handover discovery là GET `/api/v1/courier/handovers`, GET `/api/v1/courier/trips/{tripId}/handover`, POST suffix `/scans` và `/confirmations`; actual Transport discovery GET `/api/v1/courier/trips?view=TRANSPORT_1`, GET `/{tripId}/transport`, POST suffix `/departures` và `/arrivals`, original-key recovery. Exact path/body/header/error ABI giữ theo contract và actual [LinehaulHandoverHttp](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/LinehaulHandoverHttp.java) / [LinehaulReceivingHttp](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/LinehaulReceivingHttp.java) (own Courier transport routes). |
| Runtime registration / config | [LinehaulPlanningConfiguration](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/LinehaulPlanningConfiguration.java), [LinehaulHandoverConfiguration](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/LinehaulHandoverConfiguration.java), [LinehaulTransportConfiguration](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/LinehaulTransportConfiguration.java) register JDBC owners under `customer & identity`. Handover requires planning + `shipping.pilot.linehaul-handover-enabled`; Transport additionally requires `shipping.pilot.linehaul-transport-enabled`. Defaults OFF, exact LOCAL/TEST environment/current policy and native authority required; source registration không kích hoạt target. |
| Authorization / persistence | Current assigned COURIER, finite Site grants: SITE_READ + LINEHAUL_TRIP_READ tại hai đầu, LINEHAUL_HANDOVER tại origin, LINEHAUL_TRANSPORT theo exact two-end contract. Owning sealed Manifest/labels, Trip/assignment versions, native principal/session, original physical proof, receipt/audit/commit guards giữ canonical Dispatch tables/migrations. Scan/checklist chưa phải Ops custody finalization; DEPART cần actual handover; ARRIVE không nhận thay Hub/Station. OPS08 Receiving vẫn riêng. |
| Verification được tái sử dụng | [CourierLinehaulHandover.test.tsx](../../../app/frontend/mobile/__tests__/CourierLinehaulHandover.test.tsx) và [CourierLinehaulNegative.nam.test.tsx](../../../app/frontend/mobile/__tests__/CourierLinehaulNegative.nam.test.tsx): camera callback/manual checklist, current private state, original-key journal/recovery, authorized DEPART/ARRIVE. Ba case mới kiểm denied-camera input mã nhãn, draft isolation và shared synchronous manual/camera dispatch guard, causal RED→GREEN; mọi input của component test vẫn là fixture. Owning PG methods `linehaulNativeTwoSidedHandoverKeepsHistoryAndRetainsShipmentOccurrences`, `linehaulTransportAndPartialReceivingRetainActualHoldersAndOpenDiscrepancies` và `linehaulIndependentPhysicalCommitsRetainOrderedShipmentFeedAcrossReaderRestart` kiểm genuine owning persistence/proofs/receipts/custody/feed; token/scan inputs của component PG proof không thành actual Native runtime. |

**Acceptance còn lại:** giữ nguyên toàn bộ U01/UI01/D01/R01/N01–05 và checklist dưới đây. Reuse exact historical5743 native/Operations proof trong records/scope gốc, không ghép với hai POD SourceTest DB hoặc shared cohort mới. Shared M3 phải ghi cùng actual Trip/Seal/assignment/Parcel IDs qua Native scan/handover → DEPART → ARRIVE → actual Operations Receiving + API/PG/reload, checkpoint ARRIVE chưa chuyển holder Hub, đủ wrong actor/seal/missing proof/pre-handover depart/retry invariants; PG race/rollback đã qualified không chạy lại vô cớ. Exact old Business current-leg SECONDARY→PRIMARY recovery và separate partialReceiving/OPEN discrepancy không được thay bằng fresh happy cohort. [Team same-target execution responsibility/input](https://github.com/phamquoainam/logistics-capstone-project/pull/136#issuecomment-7482427197) và [current source/CI context](https://github.com/phamquoainam/logistics-capstone-project/pull/136#issuecomment-7485038841) giữ nguyên; both old windows CLOSED, không tự start/renew/grant. Required final CI, legal merge, postmerge và full M3/M4 còn thiếu. SYNC_PENDING tới canonical merge; không tick DONE bằng build/component proof.

<a id="native-linehaul-phase-inputs"></a>
### 7.2. Native phase inputs cho existing Nam-host operator

Đây là source/selector/observation handoff, không phải operator mới hay runtime PASS. Reuse existing host device executor, original fixed deadline/receipt, installed-APK/source verification, beforeAction guard và cleanup owner. Thiếu proof/IO boundary thì dừng trước thao tác; không tạo READY/permission/receipt từ bảng này. `testID` chỉ là source reference: phải đối chiếu actual installed Android hierarchy; không mặc định đó là Android resource-id. Các tuple/code dưới đây lấy từ same-record owning source, không hardcode cohort.

| Phase | Entry/control hiện có | Actual observation phải giữ |
|---|---|---|
| Own assigned Handover | `tab-handover` / “Bàn giao”; `handover-trip-{actualTripId}` có text actual Trip code; `handover-load-more` nếu cần. Screen có thể tự chọn item đầu, operator phải chọn/kiểm đúng Trip. | GET own `/courier/handovers` và exact Trip workspace/ETag; đúng origin/destination/Seal/Manifest/version/full Parcel set/current Driver. Không suy assignment là physical handover. |
| Primary camera scan | `handover-request-camera`, `handover-camera`; camera QR/Code128 đọc actual same-cohort Seal trước, từng distinct Parcel label sau. | Actual camera/label path riêng; không invoke JS callback hoặc direct POST để gọi đó là Native camera. Owning workspace xác nhận `sealVerified`/exact `parcelIds`; wrong/duplicate phản hồi tại chỗ, chưa custody. |
| Denied-camera fallback riêng | Từ chối actual OS camera; input `handover-manual-code` / label “Mã Seal hoặc kiện”; CTA `handover-manual-submit` / “Đối chiếu mã đã nhập”. | Source mới sau441; từng giá trị lấy từ nhãn thật, thao tác nhập tường minh, không tự điền từ fixture. Cùng exact guards/journal/ETag/receipt; không fake GRANTED hay gọi nhập tay là camera proof. Đổi Trip/denial phải xóa draft/private view. |
| Driver attestation | Sau đủ scans: `handover-vehicle-check` / “Tôi đã kiểm tra phương tiện.”, `handover-load-check` / “Tôi đã kiểm tra hàng hóa và Seal.”, `handover-courier-confirm` / “Gửi xác nhận Courier”. | Genuine authenticated LOCAL/TEST checklist theo accepted policy, không sensor/provider claim. Record actual Courier confirmation receipt; `driverConfirmed` chưa là completed handover/custody. Ops vẫn cần own scans và final confirm riêng. |
| Observe Ops finalization | `handover-refresh` / “Làm mới”; cùng original Trip. | Actual Ops receipt/movement và workspace `handover`/HANDOVER_CONFIRMED; API/PG exact set/holder. Không click Driver confirm lần nữa hoặc suy completed từ trạng thái pending. |
| DEPART | `tab-transport` / “Vận chuyển”; `transport-trip-{actualTripId}` / actual code; `transport-depart` / “Ghi nhận khởi hành” chỉ khi server `canDepart`. | GET `/courier/trips?view=TRANSPORT_1` + exact workspace; actual DEPART receipt/server event/time/IN_TRANSIT, cùng handover cause/Parcel set. Không command retry/key mới từ host. |
| ARRIVE | Cùng Trip; `transport-arrive` / “Ghi nhận đến nơi” chỉ khi server `canArrive`. | Actual ARRIVE receipt/event/time/ARRIVED, holder vẫn Courier trước actual Ops Receiving. Không infer Hub holder/inventory/next-leg eligibility từ arrival. |
| Original-operation recovery | `handover-refresh` hoặc `transport-refresh` hiển thị “Khôi phục” khi pending; app service sở hữu durable original key/body/ETag. | GET original `/courier/linehaul-commands/{key}` hoặc `/courier/transport-commands/{key}`; app mới replay exact stored request nếu canonical recovery cho phép. Host ghi actual receipt/read-back theo existing authorized tooling, không phát minh key/click lại mutation/nhảy stage. Thiếu receipt/currentness thì giữ ambiguous và chạy bounded cleanup. |

Sau actual Ops Receiving mới lập next leg theo current physical source; lặp đúng từng leg, không dùng final Parcel assignment/release/POD để thay bằng chứng line-haul trước đó. Camera-denied/manual không thay primary camera case. Same-record Native receipt/API/PG checkpoints và các negative còn thiếu vẫn phải chạy trên authorized target; source handoff này chỉ giúp hoàn thiện pre-clock wiring.


<a id="native-incident-v1-consumer"></a>
### 7.3. Native incident-v1 consumer — SOURCE/TEST, 08/12/2026

Consume producer Hoàng `8953c9d37779b93b62a553e9251233ed5c0536d6` và
[accepted report-only contract](../../../contracts/linehaul-transfer/incident-report.md).
Delta được duyệt là SOURCE/TEST LOCAL/TEST, hai action/ một bảng private/ ba
EXECUTEs, V75/default-OFF; không tự cấp quyền kích hoạt target. Native consumer
không đổi producer, schema, permission hay policy. Handling-r2 vẫn PROPOSED.

| Phần | Binding và hành vi thực |
|---|---|
| Native registration | [App](../../../app/frontend/mobile/App.tsx) tạo service/store và truyền qua [CourierShell](../../../app/frontend/mobile/src/features/navigation/CourierShell.tsx) → tab Vận chuyển → [Transport screen](../../../app/frontend/mobile/src/features/transport/CourierLinehaulTransportScreen.tsx) → [Incident panel](../../../app/frontend/mobile/src/features/incidents/CourierIncidentPanel.tsx) của đúng Trip/assignment. Account/security/Site context thay đổi remount màn riêng tư; đổi assignment remount form/history. |
| Wire / decoder | [Native API client](../../../app/frontend/mobile/src/platform/api/courierNativeApi.ts) dùng lại authenticated HTTPS transport cho POST `/courier/trips/{tripId}/incidents`, GET history và GET `/courier/incident-commands/{originalKey}`. Body đúng bốn field assignmentId/assignmentVersion/type/reason, Idempotency-Key gốc và If-Match `"iN"` của Trip. [Closed incident decoder](../../../app/frontend/mobile/src/features/incidents/courierLinehaulIncidents.ts) giữ reportId, server operationId và original key riêng; receipt target=reportId/version1, không phải Transport workspace/Trip ETag. |
| Currentness / recovery | [Incident service](../../../app/frontend/mobile/src/features/incidents/courierIncidentService.ts) bind Driver hiện hành, hai Site, Trip/assignment/version, immutable Manifest/Seal; giữ generation fence qua await, current server authority vẫn do owning source kiểm. [Separate protected journal](../../../app/frontend/mobile/src/platform/secure-storage/courierIncidentStorage.ts) lưu origin/account/security/Trip/two-Site/assignment/original key/input trước POST, không sửa journal SCAN/CONFIRM/DEPART/ARRIVE. Storage lỗi thì0POST. Mất response đọc lại original trước; chỉ explicit retry, sau unknown-result404 còn kiểm current workspace + report-history authority trước khi gửi lại đúng key/input/expected version.409/412/unavailable giữ original; không tự đổi key/version. |
| Declaration / availability | Type chọn tường minh DELAY/INCIDENT/ROUTE_CHANGE_REQUEST; reason nhập thật,1–1000 Unicode codepoints, không control chars, không default/sample. Không có caller actor/time/evidence/photo/GPS/ETA; evidence do server bind.503/provider thiếu là unavailable, không empty. Chỉ history source thành công mới có empty state; foreign/currentness denial xóa private view/draft. Đọc report cũ sau Trip advance giữ original observation; không hạ version Trip đang xem. |
| Runtime config | Owning [LinehaulIncidentReportsConfiguration](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/LinehaulIncidentReportsConfiguration.java), profile `customer & identity`, planning enabled và `shipping.pilot.linehaul-incident-reports-enabled` mặc định OFF. Reader/writer cần current Native assignment và exact accepted permissions ở hai đầu; không suy LINEHAUL_TRANSPORT thành report authority. Frontend wiring không provision permission, flag hay Runtime privilege. |

**Actual scoped verification:** thêm17 cases tại
[CourierIncidents.test.tsx](../../../app/frontend/mobile/__tests__/CourierIncidents.test.tsx).
Final whole Mobile133/14 PASS0skip9.066s, full lint/types PASS, Android Hermes
export646modules/1,842,937B/SHA256
`f84914fbfbbfa3924629814d9e7d48c231f51703eb34c314b12a76a610d0c324`.
Giữ nguyên mọi116 danh tính test trước và toàn bộ13 file test cũ; Backend/Web/
contract/SQL/Native trust/CI/infra và manifest/lockfile byte-compatible với8953.
Các case kiểm actual App login/navigation/registered form; request wire/closed
DTO/three IDs; original persistence before POST; restart/recover sau Trip advance;
same-key retry;409/412/503 giữ original; OS protected-store failure0POST;
wrong Driver/Site/assignment/origin/security, late logout/assignment result;
foreign Seal history và simultaneous submission. API/server/OS storage trong
component tests là fixtures rõ ràng, không phải genuine Native/PG acceptance.

Initial worktree thiếu package đã có trong lock được khôi phục bằng canonical
npm ci, không đổi manifest. Hai lỗi fixture mới (thiếu tokenStore.origin và
expected text thiếu prefix có sẵn) cùng hook-lint failure được giữ riêng; sửa
fixture hoặc dùng existing deferred-read/invalidation pattern, không hạ guard,
assertion, timeout hay lint rule.

**Remaining:** actual installed Native → owning HTTPS/PG → scoped Ops inbox cùng
report IDs và original replay/currentness; final consumer-source required CI,
legal merge/postmerge. BC240 handling/escalation/SLA/evidence extensions/actual
reroute vẫn giữ nghĩa vụ đầy đủ theo contract, không được coi report-only là full
CUR06/M3 DONE. Nam frozen03a/APK8ea/96fb giữ riêng; V75 và consumer này chưa thuộc
target window đó. [Consumer handoff/current SHA](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7490018910).

<a id="native-incident-readmission"></a>
### 7.4. Current re-admission recovery correction — 08/12/2026

Initial consumer4d9579 ở mục7.3 có một guard quá chặt: coi securityVersion lưu
lúc gửi là điều kiện vĩnh viễn để đọc lại pending. Cùng Driver/assignment đăng
nhập lại hợp lệ với securityVersion mới bị chặn trước khi đến owning source.
V75 `linehaul_incident_courier_read` COMMAND dùng Native session/security hiện
hành, kiểm own Trip/current assignment và original actor/environment/key; không
đòi securityVersion hiện hành bằng metadata của report cũ.

Additive re-admission case là causal RED trên source4d9579
(`INCIDENT_PENDING_OTHER_CONTEXT`). Smallest correction chỉ bỏ so sánh equality
securityVersion trong local journal-context check; metadata gốc vẫn nguyên và
không phải grant proof. Origin/account/twoSite/Trip/assignment binding, closed
journal, in-flight generation/session fences và mọi owning authorization vẫn
giữ. Reconcile/retry luôn đi qua current `runAuthenticated`; không dùng token hay
quyền đã lưu. Thay vì test kỳ vọng mọi version mới đều bị chặn cục bộ, negative
case kiểm fresh current authority bị server403: original vẫn giữ, không có write.
Late logout/relogin vẫn bị SESSION_CHANGED; re-admission được current server cho
phép chỉ đọc lại original, không POST thêm hoặc đổi key/input/version.

Whole Mobile134/14 PASS0skip9.112s,18 incident cases; mọi116 danh tính test và13
file test gốc vẫn nguyên. Full lint/types PASS; Hermes646modules/1,842,879B,
SHA256 `6099e3d97dec059c5c51574dff8e89a54ee8e3db89a0baf810550e011f2a9aa1`.
Đây là component proof với API/session/OS fixtures, không phải test đã cấp lại
quyền thật hay genuine Native/PG. Exact follow-up SHA tại
[owning handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7505379981).
Initial133case/Hermesf849 evidence giữ riêng cho4d9579, không relabel thành bản
sửa này. Genuine re-admission với quyền hiện hành/Trip host, remaining BC240,
finalCI/legalmerge/postmerge ở trên vẫn còn.

### 7.5. Combined scalar-decoder and re-admission verification

Hoàng consumed4d9579 và cung cấp bounded fixf030/e919: `evidence.lifecycleState`
phải là scalar string, không dùng String coercion để chấp nhận JSON array.
Triết normal-consume e919 cùng correction463 trong merge5a61a689; giữ nguyên
decoder fix và additive malformed-response case của Hoàng, đồng thời giữ fresh
re-admission/current-server403 cases. Actual combined Mobile135/14 PASS0skip8.357s,
19incident cases, full lint/types PASS. Decoder/service/receipt/ETag và journal
không bị fork thành hai implementation; cả invalid scalar response và late/mất
quyền đều giữ original request. Mọi116 test identities/13 file trước incident
vẫn nguyên; source thật không đổi Backend/schema/IAM/trust/config/CI.

Hosted Mobile463 đã content/digest-qualified riêng:134tests/14 exact suite files,
29exact trust titles0skip, lint/types/Hermes646, artifact16135356208/SHA583744bb.
Đây là source463 trước khi ghép decoder, không thay CI của source kết hợp.
CI dùng budget15000ms vốn có; local suites dùng5000ms, không đổi timeout.
Nonverbose CI không công bố từng Jest title; không khẳng định từng title CI
được độc lập quan sát. Full identities có proof JSON của local run riêng.
Genuine Native/HTTPS/PG, accepted Trip-host seam, final-source required checks,
remaining BC240 và legalmerge/postmerge vẫn còn như trên.

<a id="native-report-only-context"></a>
### 7.6. Independent report-only Native entry and current-context retry

Normally consumed producer `ba2c98f5eba49fb547dfcabdf042c93548d3e0e1`
(current-context implementation1a and actual Trip-host source049) in merge
`3342ea61270e7af714aca271115e0970fad8813b`; owning Mobile correction is
`5595c5b9a1f13a28b48cdf6a8eb96971c094e796`. Backend/SQL/ACL/contracts and
test Host remain the owning producer's exact source, not a parallel engine.

- App → CourierShell → existing Transport tab now offers an explicit choice
  before either read: **Vận chuyển** or **Báo trễ và sự cố**. The latter opens
  `CourierIncidentScreen` without Transport list/detail or a physical action.
  An automatic Transport403 used to invalidate the current Native session;
  preserving existing403 invalidation requires avoiding that unrequested read.
- `getCourierIncidentTripContexts` uses the published closed
  `INCIDENT_CONTEXT_1` view, bounded limit/UUID cursor and current Native Bearer.
  Only the13 actual report-context fields are projected to a minimal report Trip;
  no labels, Parcel set, custody, action permissions or Transport workspace are
  invented. Checked AVAILABLE/empty stays distinct from503/denial/malformed data.
- Unknown-original404 retry freshly finds the exact Trip/current assignment
  through at most20 pages of50, checks current history, then sends the unchanged
  saved key/input/Trip version. Missing, foreign/reassigned, unavailable, cyclic
  or exhausted discovery retains the original with no retry POST. RECEIVED is
  history-only. Account/security/two-end/generation fences, immutable source
  references, strict receipt/report IDs and the protected journal remain intact.

Two additive cases reproduce the original204 reachability and retry failures.
Actual final whole Mobile **150/14PASS0skip**,34incident cases, lint/typesPASS;
all135 previous identities and13 other test files retained. Two existing incident
case bodies deliberately follow the new explicit navigation and assert the new
reader instead of Transport on retry. Initial20PASS/1FAIL exposed the automatic
Transport403/session interaction; corrected the entry, not authentication.
Next32PASS/2new fixture failures retained: the App fixture needed an explicit
valid native UUID and the RECEIVED assertion needed its actual text prefix.
No timeout, assertion policy, permission or403 guard was relaxed.

This is component/API/OS/native-UUID fixture proof, not installed Native. Hoàng's
actual full-main-JAR/minimal-six-prerequisite HTTPS/PG proof starts ASSIGNED;
its all-six-state JDBC proof has broader fixture permissions and does not prove
every-state minimum-role Native acceptance. Current consumed-head required CI,
prepared/installed Source/Test APK/Trip Host, genuine report/history/recovery and
Ops same-record evidence, full BC240 policies, legal merge/postmerge remain.
The V75 increment stays separate from Nam's frozen03a/APK8ea physical window;
parent remains IN_PROGRESS/SYNC_PENDING. [Owning handoff and source pins](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7498264659).

<a id="native-handling-v2-consumer-20261209"></a>
### Native handling-v2 consumer — 9 December, SOURCE/TEST

Consumed owning [8b0d5c1a](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7528142957)
by normal fast-forward, including docs141 and a98 M0 hooks. The explicit Native
opt-in `EXPO_PUBLIC_COURIER_INCIDENT_HANDLING_V2=1` defaults OFF and grants no
server authority. New typed client methods send `view=INCIDENT_HANDLING_2` on the
existing report/history/original-key paths, preserving exactly four body fields,
original key and Trip If-Match. No Transport workspace/ETag or physical fact changes.

The strict v2 decoder retains immutable report/receipt/handling-at-report fields,
including explicit null/NOT_CONFIGURED legacy projections. A fresh non-replayed
v2 success requires its configured case. Current handling uses the separate
minimal own-Driver endpoint and an explicit read button; it exposes no Ops
notes/actors/queue data or client-invented overdue state. First ACK, policy,
deadlines, current version and terminal-state regression checks remain distinct
from the original report. Source failure clears the displayed current status;
the last verified snapshot remains a validation fence until context unmounts.

Protected pending schema2 records its original wire view in the existing single
incident slot. Schema1 remains readable and is never rewritten or hidden behind
a new key. Original-result lookup uses the saved view; an unknown-result retry
cannot switch protocol after a feature-mode change. No new key/input/version is
copied from fresh context. Lookup404 is classified as unknown only after fresh
own context and history pass; denial/unavailable scope hides private UI while
retaining the protected intent. Explicit retry repeats its own admission checks.

Actual component verification: **172/15 Mobile PASS, 0 skip**, all14 previous test
files/150 identities unchanged plus22 new cases; typecheck/lint,29 native trust
cases and Hermes Android export650modules PASS. A causal unknown404 UI RED was
fixed without relaxing authentication/resource guards. The first UI fixture used
the wrong synchronous render call for RNTL14; corrected to its existing async API.
These tests are component/transport fixtures, not installed v2 or authenticated
M0 acceptance. The owning v2 SDK/policy/flag/tuple preparation, genuine Native/Ops/PG,
current required CI, legal merge and postmerge remain pending. Named targets and
shared cap43 remain CLOSED/unchanged. Actual reroute has a separate accepted Owner planned-Final decision; its genuine issuer/producer and integrated Native remain separate dependencies.


**Current dependency reconciliation — 09/12:** normal integration includes owning
handling-r2 SDK ba95686c/17ordered helper classes and its optional same-owner-thread
`afterHandling(host)` callback, after actual Ops UI and before original Host/JAR
closure. Native source already selects explicit v2/default-OFF and retains original
receipt/journal semantics. The next installed v2/pending/original-key/unknown404 and
post-Ops current RESOLVEDv5 proof requires a **fresh** source/JAR/helper/leaf/APK tuple;
auth-only16 and SDK6b/a98 preparations are CLOSED and never retagged. [N01](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7546266400) plus
[781 recovery/logout/denial](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7544693077) supplies only compatible M0 auth criteria.
Genuine actual reroute remains with the owning producer; accepted policy is not
physical movement, POD or task DONE.

### Phiên Driver khi khôi phục lệnh — 16/12/2026

Triết · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · LOCAL/TEST · SOURCE/TEST bổ sung. Khi Driver đăng xuất rồi đăng nhập lại trong lúc app đọc hoặc ghi lệnh chờ, thao tác đang chạy có thể dùng phiên mới, kể cả cùng tài khoản. Handover và Transport nay giữ phiên từ trước khi truy cập bộ nhớ máy, kiểm lại khi gọi API, sau phản hồi 404 và trước khi xóa lệnh. Nếu đổi phiên, dừng thao tác cũ và giữ khóa gốc để đối soát. Vẫn kiểm tra tuyến và quyền hiện hành với ROUTING_2.

Bốn ca tái hiện lỗi trước sửa đều đạt sau sửa. Jest 354/354, kiểm tra cấu hình tin cậy Native 29/29, TypeScript, ESLint và xuất Hermes Android đạt. Chưa nghiệm thu thay đổi này trên APK cài thật. [Kế hoạch Roles V2](https://github.com/phamquoainam/logistics-capstone-project/pull/222#issuecomment-7761320804) chưa cấp quyền tại các Site trên tuyến. Khi chạy từng chặng cần đối chiếu phân công Driver, hai đầu tuyến, niêm phong và người đang giữ kiện.

### Native recovery và Transport theo tuyến hiện hành — 11/12/2026

- Lượt Android cài thật `34eea9c7` trên `dbf9b970` đã PASS pending qua restart,
  original-key 404 sau khi kiểm lại scope, retry đúng intent tạo một report,
  Ops xử lý đến RESOLVED v5, Android đọc lại và logout xóa private context.
  Bằng chứng PostgreSQL giữ nguyên nghiệp vụ vật lý. [Evidence và tuple](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7608829254)
  · [Hoàng ACK](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7608928875).
- Courier Transport đọc danh sách `TRANSPORT_ROUTING_2` và dùng `ROUTING_2` cho
  chi tiết, DEPART, ARRIVE và tra biên nhận. Giao diện phân biệt đích hiện hành,
  đích trên chứng từ và đích tại thời điểm mỗi sự kiện. Hãy bật
  `EXPO_PUBLIC_COURIER_TRANSPORT_ROUTING_V2=1` khi build/bundle Native cho
  acceptance LOCAL/TEST với producer đã provision. Cấu hình hiện có vẫn mặc định
  tắt. Khi bật, lỗi nguồn được hiển thị và app giữ chế độ đọc V2.
- Journal giữ origin, account, Trip, ETag, route reference và idempotency key
  của yêu cầu V2. Sau 404, app đối chiếu lại Trip và tuyến hiện hành trước
  khi mời Courier gửi lại đúng yêu cầu đã lưu. Biên nhận lịch sử không thay
  workspace hiện hành. Logout hoặc đổi máy chủ ngăn gửi lại.
- Handover sử dụng `ROUTING_2` khi bật
  `EXPO_PUBLIC_COURIER_HANDOVER_ROUTING_V2=1` cho bản Native LOCAL/TEST.
  Courier thấy đích hiện hành và đích trên chứng từ, có thể nhập Seal/Parcel
  khi camera bị từ chối, rồi đối chiếu và xác nhận kiểm tải với cùng route
  reference và ETag. Mỗi yêu cầu giữ key riêng. Xác nhận Courier vẫn chờ
  Operations hoàn tất chuyển giao. Flag Handover mặc định tắt.
- [Bàn giao Transport](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7609160989)
  có 187/187 Jest và typecheck/lint. Runtime Handover theo tuyến mới,
  Transport/Release trên APK cài, M0-07, required CI và hậu kiểm develop còn mở.

## 8. Implementation plan & Docker Compose

1. Đối chiếu code/evidence hiện có và thực hiện mục 7; không viết lại phần đã đạt.
2. Chuẩn bị contract và dữ liệu đầu vào; triển khai business logic + persistence + API, sau đó nối UI/consumer (có thể làm song song).
3. Chạy test liên quan, khởi động môi trường dev/test bằng `docker compose up -d`; dùng build/recreate service thay đổi khi cần, xác minh revision và readiness. Chi tiết lệnh ở [RUNTIME-TESTING](../RUNTIME-TESTING.md).
4. Thao tác thật qua emulator / thiết bị Mobile kết nối Backend Compose và Web consumer liên quan; kiểm UI, DevTools/API, PostgreSQL.
5. PR + required CI, merge hợp lệ, kiểm lại luồng bị ảnh hưởng trên actual develop. Không rebuild toàn bộ stack sau mỗi chỉnh sửa nhỏ nếu không cần.

## 9. Test cases — runtime acceptance

**Dữ liệu:** test account đúng scope và account đối chứng; tạo upstream bằng luồng nghiệp vụ thật hoặc fixture chỉ cho scoped tests. Kịch bản U01 dưới đây giữ phạm vi liên module của V2; nếu có read-back downstream chưa sẵn sàng, kiểm output của task trước và kiểm downstream tại increment/milestone ghi ở mục 2. Không tick parent DONE nếu tiêu chí bắt buộc của parent còn thiếu.

| Case | Precondition | Steps / input | Expected result |
|---|---|---|---|
| CUR-06-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo chuyến OPS-07 từ seal thật, mở app Driver, đối chiếu seal/kiện, xác nhận bàn giao, departure và arrival; xem chuyến ở Operations. | Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08. |
| CUR-06-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử; Không có CTA giao Recipient hoặc xác nhận thay Hub |
| CUR-06-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08. |
| CUR-06-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08; không tạo thêm side effect khi chỉ đọc. |
| CUR-06-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Sai Driver hoặc seal | Không xác nhận bàn giao |
| CUR-06-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Depart trước handover | Không IN_TRANSIT |
| CUR-06-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Thiếu proof | Không ghi vận chuyển hợp lệ |
| CUR-06-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Retry arrival | Một event hợp lệ |
| CUR-06-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Driver báo đến Hub | Holder chưa chuyển Hub trước OPS-08 |

**Toàn bộ negative coverage gốc cần bảo toàn:** Sai driver/seal, thiếu proof, depart trước handover, retry arrival; chặn chuyển trạng thái không hợp lệ.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Không IN_TRANSIT trước bàn giao hợp lệ.
- [ ] Sai driver/manifest/seal bị từ chối.
- [ ] Arrival không tự chuyển holder sang Hub.
- [ ] Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cur-06).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Nguồn proof do actor được giao tạo trong app; không fake producer hoặc ghi thẳng event.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
