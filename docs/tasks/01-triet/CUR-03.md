# [CUR-03] Nhận tải và bàn giao Hub/Station → Courier

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUR-03` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cur-03) (nguồn duy nhất) |
| Branch đề xuất | `feature/cur-03` |
| Portal / menu | Courier Mobile / Delivery Tasks, Load Scan; Operations / Handover |
| Dependency tham chiếu (xem increment bên dưới) | [DSP-01](../01-triet/DSP-01.md), [CUR-02.a](../01-triet/CUR-02.md), [OPS-09.a](../02-hoang/OPS-09.md) |
| Đầu ra được dùng bởi | [CUR-04](../01-triet/CUR-04.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §26, §42 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện nhận tải và bàn giao hub/station → courier trong phạm vi Courier Mobile / Delivery Tasks, Load Scan; Operations / Handover. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [DSP-01](../01-triet/DSP-01.md), [CUR-02](../01-triet/CUR-02.md), [OPS-09](../02-hoang/OPS-09.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Dispatcher, Station Clerk, Delivery Courier.

**Không thuộc phạm vi / tránh dư thừa:** Không có nút bắt đầu giao trước khi giao dịch bàn giao hoàn tất. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Receipt + holder Courier là đầu ra; delivery attempt thuộc CUR-04.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S4-02](../TASK-MAPPING.md#b-s4-02), [B-S4-03](../TASK-MAPPING.md#b-s4-03), [C-S3-01](../TASK-MAPPING.md#c-s3-01), [C-S3-02](../TASK-MAPPING.md#c-s3-02), [C-S4-04](../TASK-MAPPING.md#c-s4-04), [C-S4-09](../TASK-MAPPING.md#c-s4-09), [C-S8-01](../TASK-MAPPING.md#c-s8-01)

## 3. Business workflow & rules

1. Hiển thị nhiệm vụ được giao và exact Parcel set.
2. Quét nhận tải và xác nhận từ hai bên theo contract custody.
3. Ghi receipt và cho bắt đầu giao khi bàn giao hợp lệ.

**Ràng buộc hành vi:** Chỉ xác nhận đúng actor và đủ set; hiển thị mã thiếu/sai; khóa submit khi đang gửi.

**Data invariants:** Assignment, handoff receipt/items, custody events/current holder; FK parcel/assignment, unique active holder, lock hoặc optimistic version; không viết holder song song ngoài OPS-02.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Courier Mobile / Delivery Tasks, Load Scan; Operations / Handover. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUR-03 — Nhận tải giao hàng](../wireframes/CUR-03.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Delivery Tasks có hàng đợi/chi tiết, exact set và số đã scan; màn nhận tải phía Courier và Handover phía Station có xác nhận, lý do thiếu/sai, receipt; CTA start chỉ khả dụng sau giao dịch hoàn tất.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Nhận tải giao hàng | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Operations: Handover detail với expected set, scan, hai phía xác nhận và receipt; App: delivery task detail |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ xác nhận đúng actor và đủ set; hiển thị mã thiếu/sai; khóa submit khi đang gửi |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Mã nhiệm vụ | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Danh sách kiện dự kiến | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Mã quét và số đã đối chiếu | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận nhận tải | CTA chính | Chỉ xác nhận đúng actor và đủ set; hiển thị mã thiếu/sai; khóa submit khi đang gửi |
| Xem biên nhận | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không có nút bắt đầu giao trước khi giao dịch bàn giao hoàn tất. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ xác nhận đúng actor và đủ set; hiển thị mã thiếu/sai; khóa submit khi đang gửi. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET assignment và parcel set; POST scan/confirm theo contract OPS-09/OPS-02; kiểm assignment active, holder, version, actor hai phía; commit custody và receipt atomic, idempotent.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ xác nhận đúng actor và đủ set; hiển thị mã thiếu/sai; khóa submit khi đang gửi |
| Transaction / retry | Assignment, handoff receipt/items, custody events/current holder; FK parcel/assignment, unique active holder, lock hoặc optimistic version; không viết holder song song ngoài OPS-02. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Assignment, handoff receipt/items, custody events/current holder; FK parcel/assignment, unique active holder, lock hoặc optimistic version; không viết holder song song ngoài OPS-02.

**Tiêu chí read-back riêng:** Exact 2 kiện chuyển holder đúng Courier, receipt duy nhất, assignment có trạng thái đúng, event không nhân đôi.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Courier tasks
- assignment read
- custody service consumer

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | Branch feature/cur-03-native-load from PR13119499bd0; canonical Spec014 and normally consumed owning release PR134/014907fb (cc13 JDBC/six HTTP, b3c9 Business, Ops panel). Actual Mobile CourierDeliveryReleasePanel, courierDeliveryReleaseService, courierDeliveryRelease closed models, existing Courier native API and dedicated ExpoCourierDeliveryReleaseStore. |
| Portal route / UI components / design tokens | Existing Courier Home assignment accordion exposes actual release detail/camera/manual-code/load attestation. Existing native colors/touches/session/shell retained; no new navigation or permission provisioning. Global Home recovery remains reachable if the original assignment disappears. Ops uses the existing /ops/delivery-assignments release panel with full set/scans/waitCourier/manual finalization/reload and original-key same-tab recovery. |
| API method/path + request/response + errors | Consumes GET /api/v1/courier/delivery-assignments/{assignmentId}/release, POST .../release/scans and .../release/confirm from the actual owning PR134 HTTP implementation and OpenAPI; original Idempotency-Key and numeric quoted If-Match. Closed Workspace/Result; exact full Parcel+Shipment/source version, own Courier/Site and immutable assignment label match. Unavailable403/503 and conflict/unknown stay distinct; explicit same-input/key retry only. Actual owning six Ops/Courier endpoints, write-owned JDBC/workflow and four SQL functions are normally consumed; canonical forward migration/shared-target acceptance remain pending. |
| Permission / scope / state enums | Existing native COURIER admission with SITE_READ + DELIVERY_ASSIGNMENT_READ + approved DELIVERY_LOAD_CONFIRM; backend owns current credential/session/grants and both-party release. Courier confirmation alone never means custody or delivery. 401 refresh/revocation path retained; feature403 remains local. |
| Physical table/column / migration / indexes | Mobile adds no schema/ACL/mutation engine. Hoang owns the approved two private evidence tables/four SQL functions/typed existing custody guard outside Flyway/V72; V73/shared-target activation remains separate. Original assignment/current facts/Orders labels are consumed, not fabricated. |
| Compose service / profile / URL / test account role | Configurable native HTTPS endpoint and existing customer/identity backend; no hardcoded actor/Site/cohort in product logic. No target/schema/grant/window/AVD reset or deployment was performed. Existing V71-only19443 scope excludes this source. ARGOPOST_STATION_DELIVERY_RELEASE_ENABLED defaults false; separate POLICY_REFERENCE/POLICY_VERSION are mapped through Compose and Spring properties, with all owning policy gates retained. |
| Test commands / SELECT read-back | Pinned Node24.13/npm11.6.2 exact offline installation; Mobile lint/typecheck PASS, all56Jest tests/7suites PASS (11new release cases plus45unchanged); Android Hermes export PASS/618modules. Unchanged Mobile evidence is reused as explicit transport/session/store/camera presentation fixtures. Normally composed producer source60d94ca1 additionally passes56Java/PG (5PG906.4s+51Java/architecture),14Webunits/10browserfixtures/lint/typecheck/customerbuild,12unionguards and Compose config validation; original2upgradeRED and old CI1353FAIL remain retained. Genuine camera/device/shared-target, canonicalV73 and final exact-head sixCI/legalmerge/postmerge remain pending. |

**Existing source / remaining gap:** CUR01/CUR06 existing acceptance is retained. DSP01 producer and both source consumers are published at19499. Native CUR03 source exists with secure original command persistence, own-scope/late response denial, closed receipts, exact scan/attestation and reload. Native consumer56 tests remain byte-identical to db161. Actual owning release source and Ops panel are now normally composed, including private expected-NEW-holder guards through commit; the final source verification is recorded in the existing PR135 handoff. Canonical V73, exact-head six CI, compatible target authority, genuine two-sided Mobile/Web/PG acceptance and legal merge/postmerge remain mandatory. No holder, terminal state, POD or event is invented.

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
| CUR-03-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo assignment thực từ DSP-01 cho 2 kiện đủ điều kiện; mở Station Handover và app, scan đủ rồi xác nhận hai bên theo contract; refresh cả hai. | Exact 2 kiện chuyển holder đúng Courier, receipt duy nhất, assignment có trạng thái đúng, event không nhân đôi. |
| CUR-03-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ xác nhận đúng actor và đủ set; hiển thị mã thiếu/sai; khóa submit khi đang gửi; Không có nút bắt đầu giao trước khi giao dịch bàn giao hoàn tất |
| CUR-03-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Exact 2 kiện chuyển holder đúng Courier, receipt duy nhất, assignment có trạng thái đúng, event không nhân đôi. |
| CUR-03-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Exact 2 kiện chuyển holder đúng Courier, receipt duy nhất, assignment có trạng thái đúng, event không nhân đôi; không tạo thêm side effect khi chỉ đọc. |
| CUR-03-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Scan 1/2 kiện | Không confirm exact set |
| CUR-03-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Scan kiện ngoài set | Báo sai mã, không chuyển holder |
| CUR-03-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Retry confirm | Receipt và events không trùng |
| CUR-03-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Hai Courier tranh cùng kiện | Chỉ một holder hợp lệ |

**Toàn bộ negative coverage gốc cần bảo toàn:** Chỉ scan 1/2, scan kiện ngoài set, xác nhận lại cùng request và tranh chấp hai Courier; không được tạo holder thứ hai.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Thiếu kiện hoặc sai assignment không hoàn tất bàn giao.
- [ ] Replay không tạo holder thứ hai.
- [ ] Tải lại app hiển thị trạng thái thật.
- [ ] Exact 2 kiện chuyển holder đúng Courier, receipt duy nhất, assignment có trạng thái đúng, event không nhân đôi.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cur-03).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Dùng custody service của OPS-02, không ghi trực tiếp bảng Network.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
