# [DSP-01] Delivery Pool và phân công giao hàng

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `DSP-01` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#dsp-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/dsp-01` |
| Portal / menu | Operations / Delivery Dispatch |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-09.a](../02-hoang/OPS-09.md), [IAM-02](../02-hoang/IAM-02.md) |
| Đầu ra được dùng bởi | [CUR-03](../01-triet/CUR-03.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §11 R15, §26 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện delivery pool và phân công giao hàng trong phạm vi Operations / Delivery Dispatch. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-09](../02-hoang/OPS-09.md), [IAM-02](../02-hoang/IAM-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Dispatcher, Courier được cấp quyền, Station Clerk.

**Không thuộc phạm vi / tránh dư thừa:** Không dùng bản đồ nếu không có định tuyến; không biến assignment thành custody. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Assignment thật là đầu ra; Mobile nhận tải thuộc CUR-03. Verify assigned task qua API/consumer hiện hữu, không chờ delivery.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S3-05](../TASK-MAPPING.md#b-s3-05), [C-S1-01](../TASK-MAPPING.md#c-s1-01), [C-S2-01](../TASK-MAPPING.md#c-s2-01), [C-S2-02](../TASK-MAPPING.md#c-s2-02), [C-S4-01](../TASK-MAPPING.md#c-s4-01), [C-S4-02](../TASK-MAPPING.md#c-s4-02), [C-S6-04](../TASK-MAPPING.md#c-s6-04)

## 3. Business workflow & rules

1. Đọc danh sách kiện đủ điều kiện từ Network.
2. Chọn Courier, khu vực và tạo assignment có version.
3. Hỗ trợ thu hồi/tái phân công trong điều kiện cho phép và hiển thị queue.

**Ràng buộc hành vi:** Chọn nhiều kiện chỉ khi cùng điều kiện; confirm khi Courier hợp lệ; conflict tải lại queue.

**Data invariants:** Assignment và assignment items, actor, site, version, state; unique active parcel/task theo loại, FK canonical refs; transaction khi assign/revoke.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Delivery Dispatch. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![DSP-01 — Điều phối giao hàng](../wireframes/DSP-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Delivery Pool table có parcel/shipment, destination, eligibility, filter site và queue; panel assign có Courier availability, selected set, confirm; trạng thái assigned/reassign và lỗi conflict.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Điều phối giao hàng | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Panel chọn Courier: danh sách khả dụng, selected set, xác nhận; assignment detail/reassign |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chọn nhiều kiện chỉ khi cùng điều kiện; confirm khi Courier hợp lệ; conflict tải lại queue |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm mã | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Điểm vận hành | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Eligibility | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Kiện | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Shipment | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Điểm đến | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Điều kiện | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Phân công | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Phân công | CTA / row action | Chọn nhiều kiện chỉ khi cùng điều kiện; confirm khi Courier hợp lệ; conflict tải lại queue |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không dùng bản đồ nếu không có định tuyến; không biến assignment thành custody. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chọn nhiều kiện chỉ khi cùng điều kiện; confirm khi Courier hợp lệ; conflict tải lại queue. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET eligible parcels từ OPS-09, GET scoped couriers, POST assign/reassign/revoke; kiểm holder tại đích, capacity nếu policy có, grant, version; unique active assignment, không thay custody tại assign.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chọn nhiều kiện chỉ khi cùng điều kiện; confirm khi Courier hợp lệ; conflict tải lại queue |
| Transaction / retry | Assignment và assignment items, actor, site, version, state; unique active parcel/task theo loại, FK canonical refs; transaction khi assign/revoke. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Assignment và assignment items, actor, site, version, state; unique active parcel/task theo loại, FK canonical refs; transaction khi assign/revoke.

**Tiêu chí read-back riêng:** Assignment và exact set đúng, holder không đổi trước CUR-03, Courier khác không đọc được.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Dispatch assignments
- delivery pool
- ops web

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | feature/dsp01-assignment normally contains PR123/a1cbc3f8 (including03d/F03), PR119/0a, PR129/b1e label source and Hoang f84 compatibility cherry-picked57ccf08c. Canonical Spec014 accepted bounded supplement; [owning source/contract](../../../contracts/delivery-assignments/README.md). |
| Portal route / UI components / design tokens | Existing OperationsApp/InternalShell and StationDeliveryEligibility supply the pool shell/read consumer. [StationDeliveryAssignments](../../../app/frontend/web/src/customer/StationDeliveryAssignments.tsx) implements current assignment controls/candidate read/full labels/original-key recovery; [CourierDeliveryAssignmentsPanel](../../../app/frontend/mobile/src/features/delivery/CourierDeliveryAssignmentsPanel.tsx) and assignment service implement own current Home list/detail/full load. Reuse existing Web/Mobile tokens/navigation. UI source exists; genuine Dispatcher-to-Native same-target acceptance remains. |
| API method/path + request/response + errors | [Exact native OpenAPI](../../../contracts/openapi/delivery-assignments.yaml): Ops Site list/create/detail/reassign/revoke and own Courier list/detail. [DeliveryAssignments.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/DeliveryAssignments.java), DeliveryAssignmentCommands and DeliveryAssignmentLoadReads. Finite400/401/403/404/409/412/428/503, original-key replay and quoted version preconditions. |
| Permission / scope / state enums | Existing native OPS/COURIER issuers; finite exact-Site DELIVERY_ASSIGNMENT_READ/WRITE, SITE_READ and current receiving capability/environment. Courier READ-only/own-current. V70 physical read permissions and V69/terminal policies remain separate predicates. ASSIGNED/REVOKED header versions, ACTIVE/NONE source observations. No target activation/grants or custody/Delivery authority. |
| Physical table/column / migration / indexes | Single forward V72 integrates the exact Hoang native compatibility fragment and two append-only Dispatch tables delivery_assignment/delivery_assignment_item. Existing assignment source revisions bind exact header/version and complete set. NOLOGIN owner, bounded SELECT/INSERT on new tables; writer adds no runtime EXECUTE. Separately Owner-approved candidate-read supplement adds exactly one SECURITY DEFINER `dispatch.delivery_assignment_candidates(UUID,UUID,BIGINT,TEXT,UUID,UUID,INTEGER)` EXECUTE, no PUBLIC, no new login/role/table. Native Identity/physical private kernels and deferred commit checks retained; historical migrations frozen. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | CurrentAssignmentSourceReadsTests, DeliveryAssignmentConfigurationTests, DeliveryAssignmentLoadReadsTests, DeliveryAssignmentWritesHttpTests; required PG identities deliveryAssignmentV72UpgradePreservesExistingAclAndChecksums and deliveryAssignmentsUseGenuineNativeFreshDestinationAndPreserveCustody. Genuine clean Booking/two-leg/native-issued mutation component test PASS275.9s with exact labels, reassignment/revoke/replay/rollback/race and unchanged custody; token verifier/scans remain fixtures. Latest expanded migration/source regression and new-head CI remain separately required. |

**Current source / remaining gap — 07/12/2026:** support28a and frozen candidate4315 already contain actual JDBC assignment/candidate producers, [DeliveryAssignmentConfiguration](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/DeliveryAssignmentConfiguration.java), workflow registration, native HTTP/full-load proof and both UI consumers. Source registration is `customer & identity`, default OFF; all three `ARGOPOST_DELIVERY_ASSIGNMENTS_*` policy values plus compatible current-delivery source/LOCAL-TEST/SANDBOX gates are mandatory, as [owning contract](../../../contracts/delivery-assignments/README.md#public-source-and-registration) specifies. No actor/grant/flag/target activation follows from source.

Exact original5b8 PG artifact16066105356/SHA2564d399ffcc9eddd55eadd4e94358d6e1f968be0f14202a3dd30e30766c5f04b24 has all2056frozen IDs:2050PASS/1unrelatedNetworkFAIL/5allowed. `deliveryAssignmentsUseGenuineNativeFreshDestinationAndPreserveCustody` PASS proves actual fresh Booking/two receiving legs/own-current assignments/reassign/revoke/replay/race and no assignment custody change; scan/token inputs are explicit component fixtures. [Six exact reusable owning cases](https://github.com/phamquoainam/logistics-capstone-project/pull/136#issuecomment-7483508796) and [Nam actual Native P/B](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7468790691) retain their own scope: native P/B begins at genuine released source, not proof of native load scans or Dispatcher Web creation. This is not whole CI GREEN or shared M4-06.

Remaining DSP-01-U01/UI01/D01/R01/N01–04 must retain genuine Dispatcher creation/current candidate/immutable full-set labels → same current Courier Home/load → reload/API/PG, no holder change until separate CUR03 finalization, wrong scope/ineligible denial and single active assignment under concurrency. Existing PG resource-boundary/race/rollback proof can be reused per task guidance; no extra SECONDARY grant is demanded merely to rerun it and no absent current shared foreign-Courier HTTPS proof is claimed. Candidate43DISTINCT rows/SECONDARYdisabled remain per [existing bounded scope disposition](https://github.com/phamquoainam/logistics-capstone-project/pull/136#issuecomment-7483264787). Final required CI/legal merge/postmerge and genuine same-target full acceptance remain; IN_PROGRESS/SYNC_PENDING, no parentDONE. Assignment never establishes release/POD.


## 8. Implementation plan & Docker Compose

1. Đối chiếu code/evidence hiện có và thực hiện mục 7; không viết lại phần đã đạt.
2. Chuẩn bị contract và dữ liệu đầu vào; triển khai business logic + persistence + API, sau đó nối UI/consumer (có thể làm song song).
3. Chạy test liên quan, khởi động môi trường dev/test bằng `docker compose up -d`; dùng build/recreate service thay đổi khi cần, xác minh revision và readiness. Chi tiết lệnh ở [RUNTIME-TESTING](../RUNTIME-TESTING.md).
4. Thao tác thật qua website đúng Portal/menu/role; kiểm UI, DevTools/API, PostgreSQL.
5. PR + required CI, merge hợp lệ, kiểm lại luồng bị ảnh hưởng trên actual develop. Không rebuild toàn bộ stack sau mỗi chỉnh sửa nhỏ nếu không cần.

## 9. Test cases — runtime acceptance

**Dữ liệu:** test account đúng scope và account đối chứng; tạo upstream bằng luồng nghiệp vụ thật hoặc fixture chỉ cho scoped tests. Kịch bản U01 dưới đây giữ phạm vi liên module của V2; nếu có read-back downstream chưa sẵn sàng, kiểm output của task trước và kiểm downstream tại increment/milestone ghi ở mục 2. Không tick parent DONE nếu tiêu chí bắt buộc của parent còn thiếu.

| Case | Precondition | Steps / input | Expected result |
|---|---|---|---|
| DSP-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Hoàng tạo kiện đủ điều kiện OPS-09; Dispatcher chọn 2 kiện và Courier, confirm; mở app Courier xem task; kiểm tracking chưa chuyển giao. | Assignment và exact set đúng, holder không đổi trước CUR-03, Courier khác không đọc được. |
| DSP-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chọn nhiều kiện chỉ khi cùng điều kiện; confirm khi Courier hợp lệ; conflict tải lại queue; Không dùng bản đồ nếu không có định tuyến; không biến assignment thành custody |
| DSP-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Assignment và exact set đúng, holder không đổi trước CUR-03, Courier khác không đọc được. |
| DSP-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Assignment và exact set đúng, holder không đổi trước CUR-03, Courier khác không đọc được; không tạo thêm side effect khi chỉ đọc. |
| DSP-01-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Chọn kiện chưa đến đích | Không đủ eligibility |
| DSP-01-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Courier sai scope | Không tạo assignment |
| DSP-01-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Hai Dispatcher assign cùng kiện | Tối đa một active assignment |
| DSP-01-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Đã assign nhưng chưa load | Custody không đổi |

**Toàn bộ negative coverage gốc cần bảo toàn:** Chọn kiện chưa đến, Courier sai scope, hai Dispatcher assign đồng thời; chỉ một assignment được tạo.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Kiện chưa nhận tại Hub/Station đích không được assign.
- [ ] Hai lần phân công đồng thời không tạo hai assignment active.
- [ ] Courier nhìn thấy đúng nhiệm vụ.
- [ ] Assignment và exact set đúng, holder không đổi trước CUR-03, Courier khác không đọc được.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#dsp-01).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không coi SEALED là đủ điều kiện giao; Dispatcher không tạo POD.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
