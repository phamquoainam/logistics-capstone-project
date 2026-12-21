# [CUR-04] Giao hàng thành công và Proof of Delivery

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUR-04` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cur-04) (nguồn duy nhất) |
| Branch đề xuất | `feature/cur-04` |
| Portal / menu | Courier Mobile / Delivery Detail, POD |
| Dependency tham chiếu (xem increment bên dưới) | [CUR-03](../01-triet/CUR-03.md) |
| Đầu ra được dùng bởi | [CUR-07](../01-triet/CUR-07.md), [FIN-02](../03-nam/FIN-02.md), [CUR-08](../01-triet/CUR-08.md), [CUS-05](../03-nam/CUS-05.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §10 R12, §26, §42 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện giao hàng thành công và proof of delivery trong phạm vi Courier Mobile / Delivery Detail, POD. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUR-03](../01-triet/CUR-03.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Delivery Courier, Recipient test, Customer.

**Không thuộc phạm vi / tránh dư thừa:** Không thêm KPI cá nhân, không COD ở P0. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

P0 — non-COD POD thành công, tracking integration dùng CUS-05.e khi có; FIN-02 mở rộng COD ở P1, không sửa phạm vi P0 thành thu tiền giả.

POD và delivered event là đầu ra; Customer read-back CUS-05.e là kiểm tích hợp M4, không bắt CUR-04 chờ CUS-05 parent.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S8-01](../TASK-MAPPING.md#a-s8-01), [C-S1-02](../TASK-MAPPING.md#c-s1-02), [C-S4-05](../TASK-MAPPING.md#c-s4-05), [C-S4-06](../TASK-MAPPING.md#c-s4-06), [C-S4-07](../TASK-MAPPING.md#c-s4-07), [C-S4-09](../TASK-MAPPING.md#c-s4-09), [C-S7-01](../TASK-MAPPING.md#c-s7-01), [C-S8-01](../TASK-MAPPING.md#c-s8-01), [C-S8-03](../TASK-MAPPING.md#c-s8-03)

## 3. Business workflow & rules

1. Hiển thị thông tin giao cần thiết theo quyền.
2. Ghi delivery attempt và bằng chứng được policy hỗ trợ.
3. Xác nhận thành công qua Backend, đóng nhiệm vụ và phát event thật.
4. Luồng P0 chỉ giao không COD, COD nối ở FIN-02.

**Ràng buộc hành vi:** Bắt đầu khi đã nhận tải; hoàn tất khi proof hợp lệ; lỗi giữ bản nháp và không báo delivered.

**Data invariants:** DeliveryAttempt, POD evidence link, assignment, shipment/parcel event; unique completion theo attempt, FK proof, immutable event; trạng thái tiền độc lập.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Courier Mobile / Delivery Detail, POD. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUR-04 — Chi tiết giao hàng](../wireframes/CUR-04.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Delivery detail có địa chỉ liên hệ tối thiểu, thông tin kiện và CTA bắt đầu giao; POD form theo policy, preview proof, confirm; success receipt, timeline, lỗi khi thiếu proof; P0 chỉ non-COD.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Chi tiết giao hàng | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | POD form: preview proof, xác nhận, receipt; Customer: timeline mốc thực tế |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Bắt đầu khi đã nhận tải; hoàn tất khi proof hợp lệ; lỗi giữ bản nháp và không báo delivered |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Mã nhiệm vụ và trạng thái | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Địa chỉ/ liên hệ tối thiểu | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Kiện thuộc nhiệm vụ | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Bằng chứng POD theo policy | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận giao hàng | CTA chính | Bắt đầu khi đã nhận tải; hoàn tất khi proof hợp lệ; lỗi giữ bản nháp và không báo delivered |
| Bắt đầu giao | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không thêm KPI cá nhân, không COD ở P0. Mọi biến thể phải giữ được thao tác chính và điều kiện: Bắt đầu khi đã nhận tải; hoàn tất khi proof hợp lệ; lỗi giữ bản nháp và không báo delivered. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

#### Trạng thái hành động Mobile

| Control | Điều kiện |
|---|---|
| Bắt đầu giao | Đã nhận tải, đúng Courier, assignment active |
| Proof | Loại proof theo policy, preview/upload progress; chỉ hiển thị thông tin tối thiểu |
| Xác nhận giao | Đủ proof và điều kiện non-COD P0; không cho submit khi pending |
| Receipt / kết quả | Chỉ hiện sau Backend commit; event thật được đọc tại Customer Tracking |

Runtime: nhận tải thật CUR-03 → Start → bổ sung proof test đúng policy → Confirm → mở lại task/receipt → đối chiếu PostgreSQL attempt/POD/event → tracking CUS-05.e khi có. Không được dùng thao tác thu COD chưa triển khai để giả P0 PASS.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET task scoped; POST start delivery và complete attempt với proof ref; kiểm assigned actor, custody, state, proof và non-COD eligibility; transaction đóng attempt/assignment, cập nhật sự kiện, chống replay.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Bắt đầu khi đã nhận tải; hoàn tất khi proof hợp lệ; lỗi giữ bản nháp và không báo delivered |
| Transaction / retry | DeliveryAttempt, POD evidence link, assignment, shipment/parcel event; unique completion theo attempt, FK proof, immutable event; trạng thái tiền độc lập. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

DeliveryAttempt, POD evidence link, assignment, shipment/parcel event; unique completion theo attempt, FK proof, immutable event; trạng thái tiền độc lập.

**Tiêu chí read-back riêng:** Một attempt thành công, POD liên kết đúng và event DELIVERED đúng contract; không tạo collection COD.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Delivery attempt
- POD
- event publisher

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/015-lastmile-attempt-pod/spec.md); reuse: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Mobile App.tsx hiện là điểm vào để inspect; chưa có evidence genuine Courier/Driver auth/assignment/POD của task. Network facts do Hoàng sở hữu, không tự tạo grants/proof/custody.


### 7.1. Binding Delivery/POD và khôi phục yêu cầu hiện hành

Binding ban đầu ở trên giữ lịch sử; implementation hiện hành là
[Assignments panel](../../../app/frontend/mobile/src/features/delivery/CourierDeliveryAssignmentsPanel.tsx),
[Completion panel/Recovery](../../../app/frontend/mobile/src/features/delivery/CourierDeliveryCompletionPanel.tsx),
[completion service](../../../app/frontend/mobile/src/features/delivery/courierDeliveryCompletionService.ts),
[protected journal](../../../app/frontend/mobile/src/platform/secure-storage/courierCompletionStorage.ts)
và [contract Delivery/POD](../../../contracts/courier-delivery/README.md).
Home → phân công hiện hành → chọn kiện là luồng thật; chọn kiện thay vùng scanner
bằng chi tiết POD. Phân công/release/accepted POD không tự xác nhận Delivered.

Follow-up08/12 trên source Nam `69bc8490a09828f553b5cdeea04cc212ac629e05`:
đã consume bình thường correction Orders kiểm accepted POD trước terminal INSERT,
giữ nguyên additive regression của Nam. Nam và Hoàng đã có scoped P/B PG evidence
riêng; đây không phải Triết chạy lại PG hay shared-target acceptance.

Nam phát hiện Home và chi tiết kiện đồng thời mount hai Recovery, mỗi bộ giữ
pending state riêng. Combined component regression dùng service/journal thật và
API/file/camera fixtures tái hiện hai lỗi: có hai nút đối soát và journal đã clear
nhưng chi tiết chưa cho xác nhận. Smallest correction chỉ mount Recovery ngoài
khi chưa chọn kiện; chi tiết được chọn sở hữu Recovery của mình. Không thêm store,
subscription, API, permission hay tự động gửi Delivered. Ba additive cases kiểm một
owner; original UPLOAD → đọc accepted POD → clear đúng ảnh/journal → xác nhận giao
tường minh → quay lại/mở kiện; và late response sau mất account scope giữ original
pending, không phục hồi dữ liệu riêng. Giữ nguyên 13 test invocation/callback/
assertion cũ và tất cả 113 danh tính test trước; final serial Mobile116/13 PASS,
0skip, lint/types PASS. Initial full run115PASS/1Auth timeout5000ms được giữ riêng,
exact RCA chưa xác lập; không sửa timeout/assertion để đạt GREEN.

[Handoff và SHA/evidence thực](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7502498620).
Đây là SOURCE_READY/component verification. N04 actual interruption/restart/server
readback trên Native đã cài, genuine same-target camera/POD/HTTPS/PG và Customer
Tracking/Notice, required final-head CI, legal merge/postmerge vẫn còn; không tick
Task/M4 DONE từ fixture tests hoặc export. Scope96fb và incident/V75 tách riêng.

### 7.2. Tách bằng chứng giao và thu hộ trong FIN-02

Triết · 16/12 · M5 SOURCE/TEST LOCAL/TEST. Giữ nguyên luồng non-COD đã nghiệm thu. [Kiểm tra trên Mobile](../../../app/frontend/mobile/src/features/delivery/courierCodCollection.ts) dùng [hợp đồng nội bộ Finance của Nam](https://github.com/phamquoainam/logistics-capstone-project/blob/a93841ea216e964d6d3b5ebb0d0d6ab9dbec98fb/app/backend/src/main/java/com/elogistic/backend/finance/api/CourierCodCollections.java) và các bộ đọc Release, Delivery hiện có. Chỉ đối chiếu sau khi nguồn có thẩm quyền đã xác minh Business Drop-off, phiên bản chính sách, quyền hiện tại và lần giao chung.

Đối chiếu tập kiện theo từng vận đơn trong tải đã xuất, đúng Courier, trạm, phân công và từng POD được chấp nhận. Cần xác nhận riêng số tiền mặt mô phỏng khớp số nguyên từ 1 đến 10.000.000 VND. Khi tra cứu, đối chiếu biên nhận thu riêng với khóa và chứng cứ ban đầu. Không dùng ảnh hoặc trạng thái giao làm bằng chứng thu tiền. Chưa có HTTP, nút thu, ghi Finance, thay đổi quyền hoặc chạy APK cho COD. Nam giữ nguồn Finance và lần giao chung.

**Kiểm ngày 16/12.** [Sáu ca COD](../../../app/frontend/mobile/__tests__/CourierCodCollection.test.tsx) trong 391/391 Jest, 29/29 ca cấu hình tin cậy, TypeScript và ESLint đạt. Xuất Hermes với hai cờ Pickup, SHA-256 `6D5415961058EB53289B3F0AAA043B6414B84CE1D24615707F1DF5B601E79602`. Bộ kiểm COD chưa nối vào đường chạy. Chưa nghiệm thu thu hộ bằng thiết bị.

### 7.3. Đối chiếu khoản chờ thu trước POD

Triết · 16/12 · M5 LOCAL/TEST SOURCE/TEST. [Bộ đọc JDBC của Nam](https://github.com/phamquoainam/logistics-capstone-project/blob/8305cecc80a603cd52d383d30c5af98d28b372d1/app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcCourierCodPending.java) trả Pending chưa có POD. [Mobile](../../../app/frontend/mobile/src/features/delivery/courierCodCollection.ts) đối chiếu riêng khoản chờ thu với tải đã Release. Từng kiện phải cùng movement và đúng phiên bản custody sau Release bằng phiên bản lúc phân công cộng một theo [V73](../../../app/backend/src/main/resources/db/migration/V73__station_delivery_release.sql#L391). Đối chiếu đúng tập kiện của Shipment trong tải nhiều đơn. INCOMPLETE, SOURCE_UNAVAILABLE và OUTSIDE_POLICY_SCOPE đều không cung cấp số tiền. Xác nhận thu vẫn cần POD từng kiện trên cùng lần giao và xác nhận riêng của Courier.

Chạy riêng 10/10 ca JdbcCourierCodPendingTests H2 của PR220, thêm bước xuất kết quả nội bộ trong bản sao test. Chuyển trực tiếp Pending và INCOMPLETE qua JSON thử sang TypeScript đã biên dịch. Đối chiếu đúng hai kiện, không trả số tiền khi thiếu kiện, từ chối khi đổi phiên bản custody. Dùng Release mô phỏng, chưa qua Identity thật hoặc HTTP. SHA-256 log Java `AECF7A27B460D68A14A164EA5EA7A73949B2A14F51A63ABD427982775B822C65`. TypeScript, ESLint và [8 ca COD](../../../app/frontend/mobile/__tests__/CourierCodCollection.test.tsx) trong 396/396 Jest đạt. Chưa nối UI, thu tiền, kích hoạt quyền hoặc ghi Finance. Nghiệm thu M4 non-COD giữ nguyên.

### 7.4. Đối soát biên nhận COD theo khóa gốc

Triết · 16/12 · M5 LOCAL/TEST SOURCE/TEST. Theo [CourierCodRecovery của Nam](https://github.com/phamquoainam/logistics-capstone-project/blob/e46174cf60860625f9587a3ae1e6c00ecada55dd/app/backend/src/main/java/com/elogistic/backend/workflow/internal/CourierCodRecovery.java), server kiểm lại đủ năm quyền CONFIRM tại Station. [Mobile](../../../app/frontend/mobile/src/features/delivery/courierCodCollection.ts) đối chiếu Courier và Station với yêu cầu ban đầu. Hai lần SOURCE_UNAVAILABLE liên tiếp vẫn là UNVERIFIED. Không phát lệnh mới. Chỉ Recorded khớp khóa, số tiền, nghĩa vụ, tải và POD từng kiện mới trả mã biên nhận cùng thời điểm thu. Pending và phản hồi lẫn nhiều trạng thái bị chặn.

TypeScript, ESLint và 415/415 Jest đạt, gồm [hai ca mới](../../../app/frontend/mobile/__tests__/CourierCodCollection.test.tsx). SHA-256 log `9448a106c88f1e6469bb54eeb1f3dfad50106fd749bc1d7b0a081c319c12f3b7`. Đây là kiểm thử dữ liệu nội bộ. Chưa nối HTTP, UI hoặc xác minh quyền trên thiết bị, chưa thu tiền.

### 7.5. Chuẩn bị yêu cầu FIN-02 trên Mobile

Triết phụ trách `prepareCourierCodSubmission` trong `courierCodCollection.ts`.
Sau khi kiểm lại tải đã xuất, lần giao và từng cặp kiện/POD, Mobile yêu cầu
Courier xác nhận riêng việc giao và thu đủ VND. Giữ khóa gốc, gửi phiên bản
nghĩa vụ trong `If-Match`, chỉ đưa các trường của `CourierCodSubmission` vào
JSON. Chặn yêu cầu vượt 65.536 byte trước khi gửi. Giữ dữ liệu đối soát riêng.

Kiểm tra SOURCE/TEST trên PR144 gồm typecheck, ESLint, 420/420 Jest. Trong
cây kiểm thử cô lập của PR220 tại `2b21d2f4`, bộ đọc Java nhận hai header và
JSON do TypeScript tạo cho hai kiện. Ca bổ sung đảo POD bị từ chối với 412.
Tổng 9/9 ca đọc yêu cầu và kiểm tra phân công qua. Chưa kết nối HTTP, ghi
tiền hay nghiệm thu Android COD. Giữ nguyên phạm vi nghiệm thu non-COD M4.

### 7.6. Tra lệnh gốc từ Mobile

Triết · 17/12 · M5 LOCAL/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Spec017 trên revision 0ff19dae](https://github.com/phamquoainam/logistics-capstone-project/blob/0ff19dae6d2b1cf8f52935c512e94d631c690820/specs/017-cod-collection-cashier-remittance/design.md#tra-lệnh-gốc-từ-courier-mobile).
Sau khi mất phản hồi, gọi `CourierDeliveryAssignmentService.recoverCodReceipt`
với origin, ý định và lệnh ban đầu còn trong bộ nhớ. Mobile kiểm lại phiên,
Courier và Station, gửi POST chỉ đọc đến `cod/receipt` với nguyên JSON,
If-Match và Idempotency-Key. Không cần phân công còn mở. Chỉ nhận biên nhận
khớp lệnh từ HTTP 200 có no-store. Khi gặp xung đột, lỗi hoặc mất quyền,
giữ nguyên lệnh để đối chiếu. Không gọi thu lại hoặc suy ra đã nộp tiền.

SOURCE/TEST dùng phản hồi HTTP giả lập. TypeScript và ESLint đạt, 455/455
Jest gồm [29 ca COD](../../../app/frontend/mobile/__tests__/CourierCodCollection.test.tsx).
SHA-256 log `BDDD352C05718C13F6752E75DEB89B7D4206F3F919A2F04743C51B1152216194`.
Chờ API đọc khoản và ghi thu của Nam để nối UI, khôi phục sau restart và
kiểm chứng bằng Android HTTPS cùng PostgreSQL 18. Chưa bật cờ hoặc thu tiền.

### 7.7. Đọc và xác nhận COD qua Native client

Triết · 17/12 · M5 LOCAL/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
ghép [hợp đồng HTTP của Nam 9d7b1da6](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7795627648).
`CourierDeliveryAssignmentService.codDetail` đọc theo phiên bản phân công, đối chiếu
đúng trạm, Courier, Shipment, tập kiện, ETag nghĩa vụ và từng POD. Thiếu cặp phiên bản
lần giao thì chưa thể xác nhận. `collectCod` dùng lệnh tám trường và khóa gốc.
Sau khi gửi, cùng phiên dịch vụ chỉ cho tra biên nhận, kể cả nếu bấm đồng thời,
làm mới phiên hoặc mất phản hồi. Thu hồi quyền trong lúc chờ làm mất hiệu lực
kết quả. Không suy ra đã nộp quỹ.

TypeScript và ESLint các tệp đổi đạt. Jest 461/461 qua, 20 bộ, gồm 35 ca COD.
SHA-256 log `846A577152DDF0C9F615A66E94FAED444E771AC2293FA2AC44A7E707746C8F7E`.
SOURCE/TEST với HTTP mô phỏng. Chưa bật UI thu tiền. Còn cần phân luồng COD từ
dữ liệu máy chủ, khôi phục sau restart, Android HTTPS và PostgreSQL cùng lô với FIN-03.
Không thay đổi phạm vi M4 non-COD.

### 7.8. Đối chiếu COD sau khi khởi động lại

Triết · 17/12 · LOCAL/TEST SOURCE/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
với [hợp đồng của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7795627648).
Chỉ Android debug với `EXPO_PUBLIC_COURIER_COD_RECEIPTS=1` mới truyền
[kho lệnh gốc](../../../app/frontend/mobile/src/platform/secure-storage/courierCodJournal.ts)
cho [dịch vụ](../../../app/frontend/mobile/src/features/delivery/courierDeliveryAssignmentService.ts).
Mặc định tắt. Cờ này không hiển thị nút thu, không cấp quyền và không mở target.

- Trước POST, GET trực tuyến và so khớp nghĩa vụ, phân công, số tiền, từng kiện và POD.
  Lưu đúng nội dung lệnh, mã phân công, Shipment cùng hai header nghiệp vụ.
  SQLite chỉ giữ mã phân vùng và bản mã xác thực bằng khóa thiết bị theo origin,
  Courier và Station. Tách tệp, bảng và khóa khỏi SCAN Pickup. Không lưu token hoặc ảnh.
- Sau restart, `recoverStoredCod` chỉ gửi tới `/cod/receipt` theo yêu cầu, có kiểm lại phiên.
  Nếu phân công đã đóng, chỉ tra khi xác định được đúng một lệnh hoặc có mã Shipment
  cụ thể. Không tự chọn giữa nhiều đơn. Chỉ xóa lệnh khớp. Mất khóa, bản ghi,
  phản hồi hoặc quyền không cho phép tự thu lại. Không có chế độ thu ngoại tuyến.
- Jest 471/471 trên 20 bộ, TypeScript và ESLint toàn Mobile đạt. SQLite và AES-GCM
  chạy trên Node với cầu nối Expo và kho khóa mô phỏng. SHA-256 log
  `9F5B9CFC4CB73A2063BE0CD7A3204AEFD7075C6539C9D0ED3481B1C435DD5114`. Hermes Android debug
  `2DD0F663B257DD8E86D1714BC0DB2AAC86048F05A01949B030420BAFC132A247`.
- Kiểm chéo riêng 10/10 Java gồm lệnh Mobile đi qua parser của Nam, Mobile đọc
  phản hồi trước và sau POD cùng biên nhận Java. Dùng dữ liệu thử và lớp HTTP
  trong bộ nhớ. SHA-256 log Java `8713716BBE51AD666A063904EAED53E5D6A18103511110355DB28D6C0E963080`.
  Còn [phân loại trước POD](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7795791158),
  giao diện, xác minh keystore sau khi tắt tiến trình, HTTPS và PG18 cùng lô với FIN-03.

### 7.9. Tra biên nhận khi phân công đã đóng

Triết · 17/12 · LOCAL/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144).
Trong Giao hàng, [mục đối chiếu](../../../app/frontend/mobile/src/features/delivery/CourierCodRecovery.tsx)
chỉ hiện cho trạm đang có lệnh chưa rõ kết quả trong kho đã bật ở mục 7.8.
Khi mở chỉ đọc số lệnh cục bộ. Courier chủ động đối chiếu đúng tập lệnh tại trạm.
Chỉ gửi lệnh gốc đến đường tra cứu. Giữ lại lệnh khi 404, mất quyền, đổi khóa hoặc
mất phản hồi. Dừng tra các lệnh còn lại khi rời màn hình. Không suy ra đã nộp quỹ.

Jest 475/475, TypeScript và ESLint đạt, gồm ca mở lại khi phân công không còn
trong danh sách. SHA-256 log `D516149512A4D7DD104945E4A8F83AD9A8F8180BBC2425C5E2CA871EB36813AD`.
Hermes debug `E53F4DCA6A1BDDDBA04870560F10742FD50D14ACEA4C5AE2BEB1C0219934F1F3`.
HTTP và cầu nối Android dùng mô phỏng. Còn luồng tạo lệnh, Android thực và PG18.

### 7.10. Phân loại thu hộ trước POD

Triết · 17/12 · LOCAL/TEST SOURCE/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [contract của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7796045437).
Android debug dùng `EXPO_PUBLIC_COURIER_COLLECTION_MODE=1` cùng
`EXPO_PUBLIC_COURIER_COD_RECEIPTS=1` để nối [luồng giao theo đơn](../../../app/frontend/mobile/src/features/delivery/CourierCollectionFlow.tsx).
Cả hai mặc định tắt. Thiếu kho lệnh thì chặn thu. Không bật cờ trên máy chủ hoặc runner Pickup.

- Tại Giao hàng → Xem danh sách kiện → Xem chi tiết kiện, kiểm GET collection-mode
  theo phân công, phiên bản, Shipment và Parcel. Chỉ nhận HTTP 200 no-store và
  đúng năm trường. Không dùng lỗi, thiếu quyền hoặc trạng thái chưa biết để chọn NON_COD.
- COD đối chiếu tải đã Release, số tiền VND và POD từng kiện cùng Shipment.
  Không cho hoàn tất riêng kiện. Khi đủ bằng chứng, Courier xác nhận đã giao đủ và
  đã nhận đúng số tiền mô phỏng, kiểm lại rồi mới gửi. Trước khi ghi, kiểm lại
  phân loại và dữ kiện thu trên máy chủ. Tách chưa gửi, mất phản hồi và đã có
  biên nhận. Không coi POD hay đã thu là đã nộp quỹ theo [PR228](https://github.com/phamquoainam/logistics-capstone-project/pull/228).
- NON_COD dùng luồng giao theo kiện, kiểm lại trước khi ghi và khi khôi phục.
  Có ca đổi phân loại, thu hồi quyền sau giữ chỗ, sai ràng buộc, hai đơn chung
  phân công, mất phản hồi, đối chiếu sau restart và quyền thay đổi trong lúc chờ.

TypeScript, ESLint, Jest 485/485 trên 20 bộ và Hermes Android debug đạt.
SHA-256 log Jest `AD191F574AFA4E5ABF22DA4DD2F4BA8193656246E0F200B65019F690008DBA1D`.
Hermes `9C372B38D3D8F8EF693E33045BE389A1055FF816D34ED8B3FF8D05F07BAA3C4D`.
HTTP, camera, cầu nối và keystore Android mô phỏng. Chưa nghiệm thu với producer
collection-mode thật, APK, HTTPS, PostgreSQL hoặc đối soát FIN-03 trên cùng lô.

### 7.11. Đối chiếu Mobile và Java trước POD

17/12 · [Mobile 9c1ed2d2](https://github.com/phamquoainam/logistics-capstone-project/commit/9c1ed2d260fc69710ceaae64f61ecca2b517700d)
và [producer 3323aca1](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7796205559)
· ACK_INTEGRATED ở mức SOURCE/TEST. Bộ thử cô lập xuất JSON từ
`CourierCodHttp.mode` bằng Jackson với admission và operations thử.
`createCourierNativeApiClient` đọc được COD và NON_COD trên URL đã chốt.
Mỗi mode từ chối đủ sáu biến thể sai phân công, phiên bản, Shipment, kiện,
mode rỗng hoặc thừa trường. Lệnh gốc từ Mobile qua `CourierCodSubmission.parse`
và `bind`, rồi Mobile đọc đúng kết quả trước POD, đủ POD và biên nhận đã khớp.
Java 54/54 gồm 53 ca Orders, workflow, HTTP và một ca ghép hai chiều.
SHA-256 log `E950898EEB38413405B696CEBF43AE9C3E2A2A95C7FD35FFA1EF40506CE55503`.

Bổ sung bốn ca Mobile. Đã tái hiện ba lỗi trước khi sửa. Khi ở nền ứng dụng
không bắt đầu đọc khoản. Biên nhận đã khớp giữ nguyên khi quay lại.
Khi Courier chủ động đối chiếu nhiều lệnh, HTTP 404 giữ lệnh gốc và
tiếp tục tra lệnh khác trong cùng trạm. HTTP 403 dừng ngay. Không gửi lại lệnh thu.
Jest 489/489, TypeScript, ESLint và Hermes debug đạt. SHA-256 log Jest
`08245C3256047C92E5BF5D7D411BD9BF204D3CF709F65BB639134F10570E37A6`.
Hermes `3E1FFBA859847654C112E7582E9B747CE634FB941013CFFA21C932AA5AEB779D`.
Còn thiếu nghiệm thu APK, HTTPS và PostgreSQL 18 cùng lô, thu hồi quyền thật
và đối chiếu FIN-03. Giữ nguyên trạng thái M4 non-COD.

### 7.12. Đối chiếu từng khoản nộp quỹ trên Mobile

Hỗ trợ [FIN-03](../03-nam/FIN-03.md) sau thu hộ, LOCAL/TEST SOURCE/TEST · 17/12.
Theo [bàn giao của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7797069360),
[Mobile](../../../app/frontend/mobile/src/features/delivery/courierRemittanceReview.ts)
ghép số Courier khai với số Finance báo còn phải nộp theo từng mã thu gốc.
So lại Courier, trạm của ca, mã và phiên bản ca, phiên bản phân công từng khoản
và số còn phải nộp khi đọc mới. Theo [hợp đồng ca](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7797334093),
kiểm cả `shiftAssignmentId` và `shiftAssignmentVersion`. Đổi một trong hai thì
dừng ngay cả khi mã ca và trạm không đổi. Không cần danh tính Cashier. Phiên bản
phân công giao lấy riêng từ khoản thu gốc. Giữ từng dòng lệch dù tổng khớp.
Chỉ Cashier kiểm đếm. Không tính nghĩa vụ từ POD, trạm giao hay sổ lệnh COD chưa rõ kết quả.

Đối chiếu [Finance 0559c401](https://github.com/phamquoainam/logistics-capstone-project/blob/0559c4018b8e68fc22b0f51c940d18cb3bae5e43/app/backend/src/test/java/com/elogistic/backend/finance/internal/domain/CashierCountReviewTests.java)
trên bản sao thử. Java đạt 27/27 gồm một ca xuất dữ liệu tổng hợp từ
`CashierCountReview.compare` cho TypeScript. Dùng scope của fixture, lấy
`collectionId`, phiên bản phân công gốc và `comparison.dueVnd` theo từng dòng.
Hai số phải nộp 100.000 và 125.000 đồng đã trừ phần ghi nhận trước.
Đảo thứ tự vẫn khớp. Khai 91.000 và 134.000 đồng vẫn báo hai dòng lệch.
Bản đầu chặn bảy ca. Bổ sung phân công ca giả lập vào cùng dữ liệu Java,
chặn đủ chín ca. SHA-256 log đã lọc
`06CD8C5E6715CEF33A78FAEB5710A421D4CFAE7DA4A002DD043E41024FA9E17F`.

PR144 đạt TypeScript, lint và Jest 502/502 trên 21 bộ kiểm, gồm 11 ca FIN-03.
Đã tái hiện [hai lỗi phân công ca](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7797400428)
trên 5123e33d và kiểm lại 4ada9eab với dữ liệu thử cùng cấu trúc. Ca v7,
phân công ca v8, hai phân công giao v4 và v6. Bản cũ không chặn 10 biến thể.
Bản sửa chặn 2 thay đổi ở dữ liệu mới, 2 ở ngữ cảnh, 2 ở cả hai và
4 trường hợp JSON thiếu một trường. Không suy từ dữ liệu của lần giao.
SHA-256 log so sánh `95B5D8187B28FB5A39161EE9BCF49DF0E97DBDF61DE0F840E6E95B92BE6FA028`.
Đã bổ sung các biến thể vào bộ kiểm, Jest 502/502. SHA-256 log
`E166F07F644E148C8189E2A85E9BE46FA63A6E507977B7C6396D43E6BA065C66`.
[Nam xác nhận tích hợp Java và TypeScript](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7797450133)
bằng JSON từ Finance cục bộ 7f535b6b và Mobile 4ada9eab. Hai ca trước đó
đều bị chặn, thêm 13 biến thể đạt. Nguồn Finance này chưa được đẩy vào lúc kiểm.

Chỉ kiểm dữ liệu trong bộ nhớ. Còn chờ Finance cấp hợp đồng đọc, gửi và
tra theo khóa gốc, quyền Station và ca hiện hành. Chưa đăng ký màn hình,
gửi lệnh, lưu lệnh nộp quỹ hoặc xác nhận thực nhận. Cần kiểm riêng mất phản hồi,
khởi động lại, thu hồi quyền và nghiệm thu cùng Cashier qua HTTPS.

### 7.13. Tra nguyên lệnh nộp quỹ trong phiên

Triết · 17/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) ·
[Finance 78391414](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7798717145).
Sau khi kiểm lại toàn bộ khoản và khai báo trên ca mở, dùng
[bindRemittanceOriginal](../../../app/frontend/mobile/src/features/delivery/courierRemittanceOriginal.ts)
với origin từ cấu hình, khóa gốc và hàm kiểm phiên do caller giữ. Hàm kiểm
phải gắn với đúng thế hệ phiên, hết hiệu lực khi đổi scope hoặc đăng xuất.
Chỉ giữ tham chiếu trong phiên đó. Khi tra, đối chiếu lại origin, Courier,
trạm thu tiền và khóa. Không thay ca hay phân công lịch sử bằng bản đóng ca.

Đối số cho `recover` gồm đúng originalKey, reviewed và submitted. Selection
giữ mã và phiên bản ca, phân công ca, mã từng khoản thu, phiên bản phân công
giao và số còn phải nộp. Khai báo chỉ gồm collectionId và declaredVnd.
Không gửi dữ liệu đếm tiền, trạng thái nhận, chênh lệch hoặc tổng do Mobile tính.
Finance phải kiểm quyền đọc hiện hành độc lập. Kết quả khớp chỉ xác nhận
đề nghị đã ghi. Thiếu kết quả vẫn cần xác minh, không tự nộp lại.

Dùng lại [ca đối chiếu trước](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7798830436),
bổ sung truyền cả khóa gốc từ Java qua TypeScript rồi về Java. 26/26 ca
gồm 25 ca Finance và 1 ca ghép trong thư mục thử. Phân công ca v3,
phân công giao v1. Đảo thứ tự hai dòng, vẫn nhận ra từng chênh lệch khi
tổng là 225.000 VND. Chặn đổi khóa, trạm hoặc thay số khai cùng tổng.
SHA-256 log `80DC596596E944A354C70871FB833EE65298A0D8B7CFE95FFA343578DEABE217`.

Typecheck và lint đạt. Jest lúc chạy đồng thời với Java đạt 504/506.
DEPART quá 5 giây và kiểm màn hình ARRIVE thất bại. Chạy lại độc lập cùng
timeout và điều kiện đạt 506/506 trên 21 bộ, gồm 15 ca nộp quỹ.
SHA-256 log `D49D1CC8B9EDE0525449BF82CDD8158AE155B7F06761C3A7960ABA591908ED70`.
Chưa lưu khóa xuống thiết bị, chưa có HTTP hoặc UI nộp quỹ, quyền thật,
khôi phục sau khi tắt app hoặc nghiệm thu cùng Cashier. Không đổi luồng M4.

### 7.14. Ngắt bước xác nhận thu hộ trên Android

Triết · 17/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
và [bản ghép với Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7796814881).
Giữ hai cờ Android debug `EXPO_PUBLIC_COURIER_COLLECTION_MODE` và
`EXPO_PUBLIC_COURIER_COD_RECEIPTS` mặc định tắt. Không đổi API hoặc dữ liệu lưu.

Trước sửa, mất tiêu điểm ở bước cuối vẫn có thể đi tới POST. Nếu về nền
sau POST, ứng dụng có thể xóa lệnh đã khớp nhưng báo chưa biết kết quả.
[Màn hình](../../../app/frontend/mobile/src/features/delivery/CourierCollectionFlow.tsx)
gắn lần nhấn với lần kiểm tra đang hiển thị. Khi mất tiêu điểm, hủy xác nhận
chưa gửi và yêu cầu kiểm tra lại. Không tự thu khi có lại tiêu điểm.
Nếu đang gửi, chỉ nhận kết quả đã đối chiếu đúng phiên và màn hình ban đầu.
Lệnh chưa rõ kết quả sau khi ghi SQLite chỉ được tra bằng khóa gốc.

[Ca kiểm thử](../../../app/frontend/mobile/__tests__/CourierCodCollection.test.tsx)
gồm mất tiêu điểm trước khi nhấn, mở lại cùng khoản, gián đoạn lúc kiểm mode,
kiểm số tiền, ghi lệnh, mất phản hồi và nhận biên nhận hợp lệ sau khi vào nền.
Khi gián đoạn sau ghi lệnh trước POST, không gửi tiền. Lần tra sau khởi động
lại dùng nguyên nội dung, 404 giữ nguyên lệnh. Sau mất phản hồi chỉ có một
lần POST thu tiền. HTTP và sự kiện Android mô phỏng, SQLite cục bộ mã hóa.

- Nhánh Triết đạt 515/515 Jest, TypeScript và ESLint. SHA-256 log
  `9C00F776035ED6EBBBDBEF7D8A0491E9DB2E178B8253DFDFCABA28780D41C65F`.
- Bản ghép cô lập trên eed5f870 chỉ cập nhật ba tệp so với bản ghép trước.
  Mobile tree `5344016527ad7c991589383cf02809e3df6edc45`.
  Jest 480/480, TypeScript và ESLint đạt. SHA-256 log
  `3C22F62542D85D99D23A3CB8BF5626973FF06FCBC67B9DDA6DDA5ABB19ACC18B`.
  Expo Android dev, Hermes SHA-256
  `A019B422948AAEF974901EDADFF5730052939E4A040A5F8CCB0CA2A5AB828ACA`.

Còn kiểm trên APK, HTTPS và PostgreSQL cùng lô từ Release tới POD từng
kiện, biên nhận toàn đơn và thu hồi quyền. Chưa nghiệm thu nộp quỹ.

### 7.15. Kiểm ca trước khi nộp COD

Triết · LOCAL/TEST SOURCE/TEST · [phối hợp FIN-03](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7801840084)
trên Finance 0aee1378. Trước khi chuẩn bị lệnh, caller cần đọc lại từ
Finance đúng Courier, trạm, ca, phân công thu ngân và phiên bản từng mục.
Ở tầng Mobile, `cashierOpened` chỉ đúng khi Cashier đã chủ động mở ca hiện hành.
`submitAuthorized` yêu cầu quyền nộp riêng theo `RemittanceAccess.Action.SUBMIT`.
Đây là hai điều kiện nội bộ của [hàm kiểm](../../../app/frontend/mobile/src/features/delivery/courierRemittanceReview.ts),
không thêm trường vào Selection, khai báo hoặc lệnh tra biên nhận.

Thiếu một trong hai xác nhận thì chặn, kể cả khi ca chưa đóng hoặc Courier
có quyền thu tiền. Đổi phiên bản ca hoặc phân công làm mất hiệu lực bản
xem lại cũ. Cần tải lại và rà soát mới sau khi thu ngân mới mở ca.
Biên nhận của lệnh cũ vẫn dùng khóa và phiên bản gốc với quyền đọc hiện hành.
Không thêm lưu trữ, POST hoặc tự gửi lại.

- Jest Mobile 517/517, 21 bộ kiểm. TypeScript và ESLint qua.
- Thử riêng Java → Mobile → Java trên nguồn #229 đạt 26/26, gồm ca ghép
  dùng bằng chứng mở ca và quyền nộp mô phỏng. Giữ nguyên khóa, phiên bản,
  số tiền từng dòng và chặn hai chênh lệch bù trừ bị thay thế dù tổng khớp.
  SHA-256 log `63B96881F3CF8D659C0090A348A7C067811F571702480043E02073F9C52E2E87`.
- Còn thiếu nguồn mở ca và quyền thật qua HTTPS, nộp và kiểm đếm trên cùng
  lô Android. Không suy trạng thái mở ca từ V96 cũ. Chưa ghi nhận nộp quỹ.

### 7.16. Tra biên nhận khi mất tiêu điểm Android

FIN-02 · LOCAL/TEST SOURCE/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144).
Khi màn hình bị che hoặc ứng dụng chạy nền,
[CourierCodRecovery](../../../app/frontend/mobile/src/features/delivery/CourierCodRecovery.tsx)
ẩn số lệnh đang chờ và dừng trước lệnh tra kế tiếp. Nút cũ không được
dùng lại. Khi trở về, chỉ đọc danh sách đã mã hóa trên máy sau khi yêu cầu
đang xử lý đã kết thúc. Nếu biên nhận đầu khớp trong lúc bị che, chỉ lệnh
còn lại được đưa ra để Courier chủ động tra. Không tự thu lại hoặc gửi lại.

[Kiểm tra Mobile](../../../app/frontend/mobile/__tests__/CourierCodCollection.test.tsx)
tái hiện hai lỗi khi mất tiêu điểm và một lỗi khi phản hồi về muộn.
Trước sửa, lượt đối chiếu tiếp tục gọi hai lần dù màn hình đã bị che.
Sau sửa, chỉ gọi một lần và giữ nguyên lệnh chưa xác minh.
Typecheck và ESLint đạt. Jest 523/523, gồm bốn ca mới. SHA-256 log
`11C28741AB82E7F1FE7305562A2A9549A71D75B08510C99F65C1A14B5097B2AC`.
Còn cần APK và HTTPS thật. Không thay đổi định dạng lưu trữ hay quyền.

[Nam đã ghép 71862ae7 vào COD và Pickup](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7806574207)
trên cây Mobile `08e8551cd5bd62cbacb02632fa6aae4844906b88`.
Typecheck, lint và 71/71 ca giao diện thu COD đạt trên bản ghép.
HTTP và sự kiện thiết bị được mô phỏng. Cần kiểm hai lệnh cùng trạm
khi đưa APK xuống nền và khi quay lại qua HTTPS.

[FIN-03 với nguồn 558a40b1](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7805646988)
đạt 28/28 ca Java gồm kiểm qua Mobile với ca đã mở v5 và phân công v3.
Đây là bằng chứng ở tầng nghiệp vụ. Còn thiếu cấp quyền thực, nộp và kiểm
đếm trên cùng khoản thu.

### 7.17. Đối chiếu biên nhận kiểm đếm theo từng khoản

FIN-03 · LOCAL/TEST SOURCE/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144).
[Bộ đọc Mobile](../../../app/frontend/mobile/src/features/delivery/courierRemittanceHistory.ts)
đối chiếu [kiểu nội bộ của Finance](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7802420078)
với đúng khóa, trạm, Courier, phiên bản ca, phân công quầy và từng khoản gốc.
Phải kiểm lại phiên sau phản hồi. Chỉ nguồn Finance có quyền COURIER_HISTORY
trong giao dịch mới được xác minh kết quả sau commit. Không tự nộp lại.

Với [Finance 034046a1](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7807660122),
bộ ghép riêng tạo CourierReceipt và Allocation bằng kiểu Java thật với dữ liệu
thử. TypeScript giữ hai khoản chờ khi chưa đếm. Khi đã đếm, một khoản
thiếu 9.000 đồng và một khoản thừa 9.000 đồng vẫn tách riêng. Mất quyền
trong khi chờ thì loại kết quả. Không kết luận đã quyết toán.
Java 29/29, TypeScript và ESLint đạt, Jest 534/534. SHA-256 log Java và Jest
`903061657C95794D30666D9A190991295C97E73E4508DE850905CF2A98AE762D`
và `EBAF8A7621F98C8D58D563931F387136AE8FC21887655260FD34D17A0D53FCBD`.
Chưa gọi JDBC history hay HTTP trong lượt này. Chưa thêm lưu trữ hoặc giao
diện tài chính. Còn ghép nguồn nộp và kiểm đếm thật trên cùng khoản thu.

### 7.18. Tra biên nhận nộp tiền trong phiên Courier

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Phạm vi được duyệt](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7808670012)
· [API tra biên nhận](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7808885101).
LOCAL/TEST SOURCE/TEST. Chỉ truyền `remittanceHistory: true` cho
`createCourierNativeApiClient` trong bộ ghép thử. Mặc định không có
`recoverRemittanceReceipt`. Khi mất phản hồi, giữ lệnh đã kiểm trong
bộ nhớ phiên. Tra thủ công bằng khóa gốc, đúng Courier, trạm nộp và
máy chủ. Giữ phiên bản ca và quầy lúc nộp dù ca đã đóng. Phía máy chủ
phải kiểm lại COURIER_HISTORY trong giao dịch mới tới commit.

Chỉ chấp nhận HTTP 200 và Cache-Control no-store. Loại bỏ phản hồi sau
đổi phiên, sai khoản, lệch kết quả tính, thiếu trường hoặc thừa dữ liệu.
Không tự gửi lại, không thêm lưu trữ hay suy ra đã quyết toán.

TypeScript và ESLint đạt. Bổ sung 11 ca Jest cho tra biên nhận, gồm cả
ánh xạ 400 VALIDATION_FAILED riêng của API này. Lần đầu 543/545, DEPART
quá 5 giây và ARRIVE không tìm thấy phần tử. Không đổi mã hay timeout.
Chạy riêng hai ca đạt, chạy lại toàn bộ đạt 545/545 trên 21 bộ trong
11,93 giây. Chưa xác định nguyên nhân lỗi ban đầu. SHA-256 lần chạy lại
`B9CE5ED600FD1049D2DFC4FCAAC3D7D236AE9F2B09C2E867E6C4283A3C7234AD`.

[Controller của Nam tại 99f96902](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7809091975)
được kiểm qua MockMvc. Host TEST/SANDBOX với Native guard, các profile
customer, identity, postgres, test và cờ mặc định tắt
`shipping.pilot.courier-remittance-history-enabled`. Chạy 5 test của Nam
và 1 test ghép riêng. Cả 6 qua. TypeScript đã biên dịch tạo yêu cầu POST
của adapter. Bộ ghép chuyển đường dẫn, khóa và JSON vào MockMvc, đưa
status, Cache-Control và JSON của controller về cùng lời gọi Mobile.
Đủ 8 lượt gồm chờ đếm, đủ, thiếu, dư, lệnh không khớp (503), phiên hết
hạn (401), thu hồi quyền trước và sau đọc (403). Mỗi lượt gọi đúng một
lần. Log SHA-256
`804CB94F52C41C3643E3DD7D44644E32258005E5E0B10D6D474E831F8AA0F09C`.
Admission và history dùng dữ liệu thử của controller. [PG18 kiểm thu hồi
của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7809412310)
là lượt riêng.

Trên Finance `034046a1`, bộ ghép thử ánh xạ kiểu Java sang JSON đã đề
xuất, kiểm nội dung yêu cầu theo từng khoản và đối chiếu phản hồi qua
TypeScript. Qua 29/29 ca, giữ tách biệt khoản thiếu và khoản thừa cùng
9.000 đồng. Xuất được Hermes Android debug. SHA-256 log Java và bytecode
`42DAF49083EBF156691630DECAFC50503E55B934460A4611441B890E50FCBCB3`
và `B00A2BB7DC4BAD0BC41597E6B56E51468C82E781B8139F0CD5016BBA3A6DB71F`.
Chưa có nghiệm thu với API Finance qua HTTPS, màn hình nộp trên APK
hoặc thu và kiểm đếm cùng lô.

### 7.19. Tra trước và sau đóng ca trên PostgreSQL 18

17/12 · FIN-03 LOCAL/TEST · [Mobile 14dc0c59](https://github.com/phamquoainam/logistics-capstone-project/commit/14dc0c59e1899939c4c24bf24f937fd028151901)
· [Finance 99f96902](https://github.com/phamquoainam/logistics-capstone-project/commit/99f96902bf45cb45df7b3cf4044ec9ed4d35b2c9).
Bộ ghép riêng dùng ca `cashierRemittanceRejectsDuplicateClaimsAndLateCounts`
của PR229. Giữ nguyên các kiểm tra khóa, lịch sử và đọc đồng thời.
Chỉ kiểm biên nhận trên V96. Sau đó bộ thử nâng cấp lên V96.1 và kiểm
khởi tạo mới riêng. Không áp migration lên môi trường dùng chung.

Tại ba lần gọi `CourierRemittanceReceiptPostgresCases.verify`, chuyển
đường dẫn, khóa và nội dung của adapter TypeScript vào MockMvc. Dùng
cùng một tiến trình Node và lệnh gốc trong bộ nhớ từ lần tra đầu.
So từng phản hồi với kết quả đọc Finance qua JDBC trước khi chuyển cho
Mobile. Cả bốn lần POST chỉ tra biên nhận, đều trả 200 và no-store.

| Thời điểm | Kết quả ở Mobile |
| --- | --- |
| Trước kiểm đếm | Cả hai khoản chưa có kết quả đếm. |
| Sau kiểm đếm | Khoản 100.001 đồng đếm được 91.001, còn thiếu 9.000. Khoản 125.000 đồng đếm được 134.000, dư 9.000. Cả hai có cờ lệch. |
| Sau đóng ca | Biên nhận và từng khoản trùng với lần tra sau kiểm đếm. |
| Phiên Mobile mất hiệu lực trước khi nhận kết quả cuối | Loại phản hồi và vô hiệu hóa lệnh đã giữ. |

Tăng riêng phiên bản ca khi tra tại controller trả 503. Bộ thử đạt
1/1 trong 55,90 giây, 0 bỏ qua. SHA-256 log lọc
`9F7966F9BBF7242D92018DAEF5B1EDE11E1E0B062D1FA9D21E32B5FBF3AC9D36`.
Identity, quyền, Station, nguồn mở ca và dữ kiện thu hộ V91 dùng dữ liệu
thử. MockMvc tạo controller trực tiếp, chưa kiểm bật cờ qua Spring.
Còn chờ HTTPS, APK, thu hộ và kiểm đếm trên cùng lô. Không suy ra kết
quả quyết toán hoặc thay đổi trạng thái M4.

### 7.20. Đối chiếu nhiều lệnh COD

17/12 · FIN-02 LOCAL/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Nguồn ghép 1b31002d](https://github.com/phamquoainam/logistics-capstone-project/commit/1b31002da43eaaa829a1d48f314b8f09c16b2ac7).
Thay cách xử lý 404 ở mục 7.11. Khi Finance không xác minh được lệnh,
`CourierCodSubmission.requireReplay` trả 503. Trước sửa, lệnh này ở đầu
danh sách sẽ chặn các lệnh sau mỗi khi Courier tra lại. 404 cũng không
chứng minh biên nhận chưa tồn tại.

- Tại Giao hàng → Thu hộ, chọn **Đối chiếu biên nhận**. Khi nhận HTTP
  404 hoặc 503, giữ nguyên lệnh đó và dừng. Nếu còn lệnh chưa tra,
  hiện số lượng và nút **Đối chiếu … lệnh còn lại** tại đúng trạm.
- Mỗi lần tiếp tục chỉ xét lệnh chưa tra trong danh sách ban đầu. Kiểm lại
  phiên, trạm, Shipment và khóa gốc trước khi gửi. Không lấy thêm lệnh
  vừa tạo. Xóa riêng lệnh đã khớp. Không POST thu hộ hoặc lưu thêm dữ liệu.
- Không có nút tiếp tục sau mất kết nối, 401, 403 hoặc 409. Mất tiêu điểm
  hủy thao tác cũ. Khi quay lại chỉ đọc danh sách cục bộ.

Trước sửa, 5 ca đỏ trong bộ kiểm COD. Sau sửa và bổ sung kiểm tra đổi
quyền, lỗi mạng, nhiều lần tạm dừng, TypeScript và ESLint đạt, Jest
553/553 trên 21 bộ. SHA-256 Jest và Hermes Android debug
`AB2BFF4055E85CDF91300EF836827292290540CDC6AA857F993FEF20CA156ECA`
và `24F3B3C181FD0F032B31765FFEBBD00809601D44029E17EF82F535CF3037953F`.

Bộ ghép riêng dùng lớp dịch vụ Mobile và adapter TypeScript, MockMvc
và `CourierCodReceiptHttp` trên 1b31002d. Chỉ hai POST đến đường
`/cod/receipt` với từng khóa và lệnh gốc. 503 giữ cả hai lệnh, chủ động
tiếp tục nhận 200 khớp đúng lệnh sau, còn lệnh đầu. Java 19/19, 0 bỏ qua,
gồm 7 ca JDBC, 11 ca submission và 1 ca ghép. SHA-256 log
`DAEB17F56E30137165332AD36296E5AC7C14B1688E43A28CFAE1B3A881D6B069`.
Admission, nguồn tra và kho lệnh trong ca ghép dùng dữ liệu thử.
[PG18 sau Release của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7810816818)
là lượt riêng. Còn thiếu APK, HTTPS, POD và thu hộ trên cùng lô.

### 7.21. Ảnh giao hàng theo từng kiện COD

17/12 · FIN-02 LOCAL/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Bản ghép sau Release](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7811111010).

Trước sửa, số kiện thiếu ảnh được tính lúc mở đơn. Sau khi máy chủ nhận
ảnh, số đó có thể vẫn tính cả kiện vừa chụp. Nay màn chi tiết dùng kết quả
máy chủ mới nhất của kiện đang mở và số ảnh còn thiếu ở các kiện khác
trong cùng Shipment. Ảnh xem trước và lần gửi đang chờ chưa được tính.
Khi đã nhận ảnh, **Mở kiện tiếp theo cần ảnh** chuyển sang đúng kiện
và kiểm lại quyền, chế độ thu, Release và chi tiết trước khi mở camera.
Nếu bị từ chối, không hiện lại số tiền hoặc camera. Đủ ảnh vẫn phải
**Kiểm tra ảnh của cả đơn** để lấy lần giao và số tiền từ máy chủ.
Không xác nhận giao lẻ hoặc tự thu tiền.

Bốn ca đỏ trước sửa. Hai bộ COD và POD đạt 131/131, gồm điều hướng từ
danh sách và từ chối 403 trên kiện thứ hai. Lượt Jest toàn bộ đầu tiên
bị ngắt, chạy lại đạt 559/559 trên 21 bộ. TypeScript và ESLint đạt.
SHA-256 log Jest và Hermes Android debug với hai cờ COD
`63CD33BC088C7EDFC95D1E218C924AB0591592769DE858250EFDEEA1D2269B2B`
và `9335970B0FAE9FB13AE226A677159D604B565C0F292BB4431798AEECBAAFC37E`.

Ghép riêng năm tệp Mobile trên cây 37e85e55 của 1b31002d, giữ màn giao
lẻ của bản tích hợp. Cây mới `08b6bf14ffbdf2ec1bfc3834f6471b9ae1d7a029`,
Mobile `e5c9b9b2202809395ca83c0e04dd7f3572aaa688`. TypeScript, ESLint
và Jest 498/498 đạt. SHA-256 log
`38473F09DCCD9F5D9508D0CDDF5AFD2CB91FF3EFCBF1DCDD1BEDE564E4B9D72E`.
Camera và HTTP dùng mô phỏng. Còn kiểm APK qua HTTPS, ảnh quét sạch
và biên nhận thu đúng lô theo [điểm nối của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7811252711)
và [cấu hình của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7811285018).

### 7.22. APK thử nghiệm thu hộ cả đơn

17/12 · FIN-02 LOCAL/TEST · [Bàn giao APK trên PR220](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7812903073).

Bản ghép riêng dùng 1b31002d, [diff 09 của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7812004624),
phần Mobile cần thiết từ PR144 `65b88d72` và bộ kiểm sau Station Release.
Commit TEST cục bộ `80d8c4ee9ea15160d609f3ec9b6fbcbf0589647c`,
cây Git `29cfaf7a3e1d081c9cc4e606b7b62dcdf7f4d2fb`.
[Bộ kiểm và JAR](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7812165393)
đạt 75/75 JUnit và 5/5 ca Python kiểm điều khiển, chưa dùng thiết bị.

Gradle tạo được APK debug x86_64. SHA-256 của APK là
`27d30ba6a2627352ae0d10cfb8cec6b4b595523d330c22f7bfbb59e4d27051c5`.
Chữ ký v2 hợp lệ. Đã kiểm quyền camera, CameraX, ZXing, Expo Camera
và chứng thư TEST trong APK. Cấu hình PREPARED khớp mã nguồn, helper
và JAR. Bước kiểm READY từ chối đúng vì chưa có phiên.

Expo Dev Client cần Metro từ cùng mã nguồn. Bản kiểm riêng bật
`EXPO_PUBLIC_COURIER_COLLECTION_MODE` và `EXPO_PUBLIC_COURIER_COD_RECEIPTS`
bằng `1`, dùng địa chỉ từ cấu hình TEST. Đã kiểm nút mở kiện kế,
xác nhận cả đơn và nhánh tra `/cod/receipt` trong bundle debug.
Hermes biên dịch thành công, SHA-256 của bytecode kiểm riêng là
`b9c718eea1e75c48f7940804762891237f890a78ca5421d9cde0f52503a60a29`.
APK không chứa bytecode này.

Còn chờ lượt Android sau Pickup và kiểm lại CI, quyền, hạn chứng thư.
Trên cùng lô Business cần đối chiếu Release, hai ảnh camera CLEAN,
một lần thu cho cả đơn, Tracking và Notice. Kiểm riêng mất phản hồi
bằng lệnh gốc, không tự thu lại. Chưa nghiệm thu FIN-02 trên thiết bị.

### 7.23. Kiểm tra trước lượt Android thu hộ

17/12 · FIN-02 LOCAL/TEST · [APK thay thế và điều kiện chạy](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7813358540).

Dùng bản 55 cho lượt kế tiếp. Bản 54 chỉ còn giá trị kiểm đóng gói.
Bộ điều khiển trước đây chờ màn xác nhận ngay sau khi đủ ảnh. Trên app,
Courier còn cần nhập số tiền và xác nhận đã giao đủ kiện, đã nhận đủ
tiền mô phỏng. Bộ kiểm mới đối chiếu đúng hai kiện và 7.654.321 VND,
chọn đúng ô nhập, kiểm trạng thái trước và sau mỗi lần chọn. Nếu sai,
dừng trước khi gửi. Bước kiểm tra và bước gửi một lần tách riêng.

Bản TEST cục bộ `eb4e3b3d3ba2b848061d9e82f94ef379bff69aaf` chỉ đổi
mã băm bộ điều khiển so với 80d8c4ee. Đã dựng lại cây
`89e4e8b0ce07f63a92bf25541e8e1068d286fecb` từ 1b31002d.
Năm ca mới thất bại trước sửa. Sau sửa, bộ điều khiển đạt 10/10
không dùng ADB. Java đạt 75/75, không bỏ qua. JAR khớp đủ 2.892 tệp.
Sau khi build API client, Web qua TypeScript và build Ops, Customer.

APK debug x86_64 có SHA-256
`479304da3f5452bd77517b365bcd5a8279e85ea84490645dcf6d54a6b8d575c7`.
Đã đối chiếu chữ ký, chứng thư TEST, 46 lớp helper, thư viện camera,
hai cờ COD và bundle Hermes riêng có bước nhập tiền. Kiểm tra cấu hình
từ chối dùng PREPARED làm READY và từ chối sai nguồn, helper hoặc JAR.

[Điều phối lượt chạy](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7813420246).
Còn kiểm CI, lịch thiết bị và tài nguyên trước khi mở phiên.
Chưa có bằng chứng giao, thu hoặc đối chiếu khách hàng trên lô này.

### 7.24. Chọn ca và khoản thu hộ trên Mobile

18/12 · FIN-03 LOCAL/TEST · [Mobile 682ed9e7](https://github.com/phamquoainam/logistics-capstone-project/commit/682ed9e733d173c97711a29545f1f736f8d433aa)
· [Ghép API của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7814394803).

Trên Android debug bật `EXPO_PUBLIC_COURIER_REMITTANCE_SELECTION=1`
để hiện mục Nộp quỹ. Mặc định tắt. Courier chọn trạm từ danh sách
hiện hành rồi chọn ca đang mở và từng khoản của mình. Máy chủ kiểm
quyền nộp ở trạm đó. App không chọn thay, không suy trạm từ nơi giao
và không đọc lại lệnh thu hộ đã xóa. Khi đổi phiên, đổi trạm, lỗi hoặc
mất quyền, phải kiểm lại danh sách. Các lựa chọn chỉ ở trong bộ nhớ.

POST `/api/v1/courier/sites/{stationId}/remittances/selection` dùng
JSON, không query hay khóa lệnh. Kiểm lại hai mã và hai phiên bản ca,
thời gian, tối đa 25 dòng và con trỏ cuối trang. Từ chối trùng khoản.
TypeScript, ESLint và Jest 581/581 trên 22 bộ đạt. Ghép client TS
với controller Spring của PR229 `05ed20045` qua MockMvc, 14/14 ca
Java, không bỏ qua. Ca ghép đọc ca, 25 khoản, khoản thứ 26 và bị từ
chối 403 sau khi thu hồi quyền. SHA-256 log
`844BFA78C9BFF40415C95E167FFDFF3AB866E2B33A18EEA97B321B602C8FF4B0`.
Nguồn quyền và khoản dùng fixture. Chưa nghiệm thu HTTPS hay Android.
Chưa bật kiểm tra đề nghị hoặc gửi nộp quỹ trên Mobile.

Cập nhật [Mobile e0e80bf0](https://github.com/phamquoainam/logistics-capstone-project/commit/e0e80bf088bc92c65efb609aaf68f40c6cfed9b4)
sửa lỗi vẫn thấy khoản đã chọn hoặc nhận trang cũ khi phiên thay đổi
dù Courier và trạm giữ nguyên. Hai ca này đều thất bại trước khi sửa.
Khi nhận 401, app bỏ con trỏ cũ kể cả khi làm mới phiên thành công.
Nếu phiên bị thu hồi, app xóa thông tin đăng nhập và danh sách trạm.
Đã qua TypeScript, ESLint và 585/585 Jest trên 22 bộ, gồm bốn ca mới
dùng trình quản lý phiên của app với phản hồi HTTP mô phỏng.
[Bằng chứng PG18 của Hoàng và Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7814645334)
thuộc lượt ghép riêng. Chưa nghiệm thu cùng lô trên Android.

### 7.25. Bộ chạy Android thu hộ độc lập

18/12 · FIN-02 LOCAL/TEST · [Bàn giao APK 57](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7814432426).

Bộ kiểm báo cáo ở bản ghép trước đạt 193/196. Cả ba lỗi do ghi thêm
một ca chỉ chạy trên thiết bị vào danh sách JUnit bắt buộc. Bản TEST
cục bộ `e62472b2c08652814b7f319712f47b54f8696fea` dùng điểm vào riêng
và kiểm vòng đời PostgreSQL trước khi đóng. Không thay danh sách CI.
Đã kiểm lại 3/3 ca bị ảnh hưởng, 75/75 Java và 10/10 ca điều khiển.
Chưa chạy lại trọn bộ 196 ca. Đã đối chiếu 28 tệp Web.

Dùng APK 57 thay 55. SHA-256
`7797a73ac96bfd62067bd64a49818d1db0f9c3dad418e096863fa5300c645c7a`.
Chữ ký, leaf TEST, 46 lớp helper, CameraX, ZXing, Expo Camera và
Hermes riêng đã kiểm. Chỉ PREPARED. APK này không gồm phần chọn ca
FIN-03. Còn lịch Android, kiểm CI và tài nguyên trước lượt Business
hai kiện. Chưa có kết quả thu hộ, ảnh hay đối chiếu khách hàng cùng lô.

### 7.26. Kiểm tra Android và lỗi kết nối nội bộ trên Windows

18/12 · FIN-02 LOCAL/TEST · [Đóng lượt 59](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7815958257) · [Đối chứng Tomcat](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7816077076).

Bản ghép TEST cục bộ `cf29026e1276eeb379f016d58f3015efbe020e22`
dùng nền PR220 `1b31002da`. Đã kiểm 79/79 ca Java, 10/10 ca điều khiển,
13/13 ca kiểm danh sách và 51 lớp hỗ trợ. Bản debug chạy qua Metro,
đã đối chiếu SHA-256 APK cài trên Android và đọc được màn hình đăng nhập.
Mã băm APK là
`6630fee3acd7168c7df1b1e4677311fb9e36587688c434fffbd76996d70c9b2c`.

PostgreSQL 18 đã chạy migration. Host Customer dừng trước Booking tại
`UnixDomainSockets.connect0`. Chưa có Shipment, quyền thu hộ, POD
hay giao dịch COD. Đã dừng PostgreSQL và các tiến trình của lượt thử,
kiểm tra không còn cổng bị giữ, không còn khóa riêng TEST và giữ đủ
43/43 volume gốc. ClamAV trả PONG, nhận mẫu sạch và phát hiện mẫu thử
trực tiếp. Cần kiểm tra lại lỗi healthcheck của image trước lượt kế.

Cùng máy và JDK 21.0.13, cấu hình mặc định lỗi 120/120 lần mở Selector
và 120/120 lần mở Poller của Tomcat 11.0.24. Khi đặt riêng
`-Djdk.net.unixdomain.tmpdir` vào thư mục ngắn giới hạn quyền, kết nối
UNIX, 120/120 Selector và 120/120 Poller đều đạt. JVM con với cùng
danh sách biến môi trường cho phép đạt thêm 120/120 Poller.
Còn kiểm host thật, luồng Business hai kiện, Release, POD, thu đúng
một lần, biên nhận, thu hồi quyền và đối chiếu cùng lô.

### 7.27. Lượt 61 và đối chứng tạo Station

18/12 · FIN-02 LOCAL/TEST · [Cài APK](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7816462793) · [Đóng lượt](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7816622736) · [Đối chứng](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7816742620).

Giữ bản ghép TEST riêng `cf29026e`. APK debug x86_64 cài trên Android
có SHA-256
`bb07136a31635dc13591abd6e5f370d4b10a4d28b251f8c632a2ef2d760db0b4`.
Đã kiểm chữ ký, chứng thư mới, 51 lớp hỗ trợ, 2.892 tệp trong JAR
và ba lần đọc màn hình đăng nhập qua Metro. ClamAV nhận mẫu sạch và
phát hiện mẫu thử qua IPv4. Healthcheck của image qua localhost thất bại.

PostgreSQL 18.6 đã chạy 39 + 50 migration đến V91. Tạo Station đầu
tiên trả `SERVICE_UNAVAILABLE` tại `NetworkRegistryPostgresCases:309`
trước host Customer. Chưa kiểm được bản sửa socket trong luồng đầy đủ.
Không phát sinh Booking, quyền thu hộ, POD hay thu tiền. Đã xác minh
đóng phiên, PostgreSQL, scanner và Android, không còn khóa riêng,
cổng hay tiến trình giữ lại. AVD gốc và 43/43 volume còn nguyên.

Hai ca PostgreSQL độc lập cùng fixture tạo Station trong 476 ms và
473 ms, đọc lại đúng biên nhận. Ca thứ hai giữ khóa giao dịch để
kiểm tra timeout, thu được `55P03` và `SERVICE_UNAVAILABLE`.
Mốc hiệu lực đã qua trả `23514` và `VALIDATION_FAILED`. Sau khi nhả
khóa, Hub hợp lệ tạo thành công. Cả hai cụm đều đã dừng.
Lượt 61 không lưu SQLSTATE của lệnh lỗi nên chưa kết luận nguyên nhân.
Còn kiểm luồng Business hai kiện trên thiết bị, biên nhận, thu hồi
quyền và đối chiếu cùng Shipment.

### 7.28. Đối chiếu hai kiện và bộ kiểm tra COD

18/12 · FIN-02 LOCAL/TEST · [Bản ghép TEST](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7817154407) · [Đóng lượt 64](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7817597722).

Bản TEST cục bộ `40b32c0fc3225ce454608cd4140b12bd45a158fb` đạt
81/81 ca Java. Gradle hoàn thành 346 tác vụ. Đã kiểm 52 lớp hỗ trợ
và khớp SHA-256 của APK debug x86_64 cài trên Android
`5b787c865d4f7db240b8142970f5803563447ca9c3dafbfd4fb3310297d9338a`.
Ứng dụng chạy với Metro. Ba lần đọc màn hình đăng nhập đều đạt.

Đã vượt bước tạo Station và host Customer. Edge HTTPS và PostgreSQL
18.6 V91 xác nhận Booking Business, Intake hai kiện, nghĩa vụ thu hộ
7.654.321 VND mô phỏng và chưa có khoản thu. Android khởi động sau
Web. Kịch bản tạo được phân công và đi qua bước Release trước khi
gọi bộ kiểm tra COD. Đây là bằng chứng ở tầng thành phần cho Release.
Chưa nghiệm thu Courier nhận tải bằng camera, POD hoặc thu tiền trên APK.

Bộ kiểm dừng trước đăng nhập Courier ở `COD_FRESH_GROUP_REQUIRED`.
Đã xác minh thu hồi 34/34 quyền tạm, gồm hai quyền COD. PostgreSQL
đã xác minh và dừng. Scanner, emulator, ADB và Metro đã đóng.
Không còn khóa riêng TEST, cổng hoặc tiến trình giữ lại. Giữ đủ 43/43
volume và AVD gốc.

Đã tái hiện trên schema V91 mới. Bộ lọc theo chuỗi con xóa nhầm
`commercial:orders.cod_delivery_attempt` cùng với bảng giao thường.
Bản sửa trong PR144 chỉ loại đúng năm khóa của luồng giao thường và
POD. Cùng ca kiểm trên PostgreSQL 18 sau sửa đọc được `EMPTY` do
catalog trả về cho cả ba bảng cần kiểm. Trường hợp thiếu khóa hoặc
đã có dữ liệu vẫn bị chặn. Đã chạy lại 13/13 ca Java với đường dẫn
socket riêng cho JVM Surefire. Còn chạy bản sửa trên thiết bị và
đối chiếu biên nhận với Nam, Hoàng trên cùng Shipment.

### 7.29. Kiểm tra Release trước khi thu hộ trên Android

[FIN-02 lượt 66](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7819156658)
dùng bản TEST cục bộ `2a2e4295bca94396791610f144fe89db7f585d85` với
[bản sửa bộ lọc trên PR144](https://github.com/phamquoainam/logistics-capstone-project/commit/71a7bdea093730cb52936affca225793ef43949f).
Đã kiểm 83/83 ca Java, 2.892 tệp khớp JAR, 53 lớp hỗ trợ và 28 tệp Web.
APK debug x86_64 cài trên emulator Android khớp SHA-256
`e14d34f55773573e4d1d97c1c1d759d4d5ad11c01c462b904f41b584a57cdddb`.
Metro phục vụ ứng dụng. Ba lần đọc màn hình đăng nhập đều đạt.
ClamAV đã kiểm mẫu sạch và mẫu phát hiện qua 127.0.0.1. IPv6 localhost không đáp.

Edge HTTPS và PostgreSQL 18 đã qua Booking Business, Intake hai kiện,
phân công và Release ở tầng thành phần trên cùng lô. Máy chủ xác thực
được Courier và mở phân công. Bước kiểm trước khi giao phiên cho ứng dụng
dừng tại GET `collection-mode` sau 10 giây ở `NativeCodPreflight:38`.
Chưa có POD, lệnh thu hoặc biên nhận. Đã đóng host, kiểm thu hồi 34/34
quyền gồm hai quyền COD, dừng các tiến trình TEST và giữ đủ 43/43 volume.

PR144 bổ sung `ReleasedDeliveryAssignments.currentSnapshot`. Mỗi lần kiểm
trên JDBC đọc lại bằng chứng Release và đối chiếu dấu vân tay quyền một lần
thay cho ba lần liên tiếp. Vẫn kiểm đúng giao dịch, kết nối, luồng, kiện,
Shipment và quyền hiện hành đến commit. Các provider cũ giữ trình tự kiểm cũ.
Không thay thời hạn HTTP, DB, IAM hoặc dữ liệu trả về.

Bộ kiểm JDBC tái hiện ba lần đọc trước sửa và một lần sau sửa.
12 suite Maven đạt 64/64, không bỏ qua ca nào. Trên bản ghép TEST,
19 phương thức của `CourierCodDeliveryTests` đạt trên cả hai bản.
Phép đo riêng dùng fixture hai kiện chưa có POD, adapter Release thật và
PreparedStatement giả lập. Với một lần gọi `mode` cho một kiện, số lần
`executeQuery` của adapter giảm từ 308 xuống 108. Cả hai bản đều có thêm
hai lần kiểm trước commit. Số đếm này chưa xác định nguyên nhân duy nhất
của timeout hoặc thời gian đáp ứng PostgreSQL. Còn kiểm lại trên PostgreSQL,
Android, POD, thu hộ, biên nhận gốc và đối chiếu cùng lô với Nam và Hoàng.

### 7.30. Đổi quyền trong khi xem kiện hoặc tra thu hộ

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· LOCAL/TEST SOURCE_READY · Hồi quy CUR-04 và FIN-02. Trên `eec837252`,
khi quyền bị thu hồi rồi khôi phục trước lần hiển thị tiếp theo, màn hình
vẫn có thể hiện mã kiện hoặc trạng thái tra biên nhận cũ. Sáu ca tái hiện
với trạm, định danh Courier, phiên bản bảo mật và ba trạng thái tra thu hộ
gồm chờ tra, đang tra và đã khớp.

Ứng dụng theo dõi từng thay đổi quyền trong phiên. Khi mất phạm vi,
đóng chi tiết kiện và phần đối chiếu. Bấm **Tải lại nhiệm vụ giao hàng**
để đọc lại danh sách từ đầu. Không tự mở lại kiện hay gửi lệnh. Phản hồi
đến muộn không được khôi phục giao diện cũ hoặc xóa lệnh chưa xác minh.

- TypeScript, ESLint và Jest 603/603 qua trên 22 bộ. Git blob của
  `courierDeliveryAssignmentService.ts` là `d78043a54ce279d9114841a99b699ff77299e150`.
- SHA-256 log Jest `A39A5A0945541F48626D6B45EA726569BCE28BD01D91D6F7D51A48BB833F731B`.
- Bytecode Hermes Android debug có SHA-256 `7C13A82CEE6265E1C872553ADB773FA22E425811D0A106A9C8BFA856CB3AED29`.
  Biên dịch thành công, cùng 64 cảnh báo như bản trước.
- Ghép thử năm tệp Mobile trên nền FIN-02 cục bộ `81f3440a`. Nền này chưa
  có tính năng báo giao thất bại nên chỉ ghép phần theo dõi quyền và kiểm
  thử tương ứng. TypeScript, ESLint và Jest 504/504 qua trên 20 bộ.
  SHA-256 log `EA647E6E0743158A0712F37E9CD480F35B3F58956F384C240FF088C24A3E0E43`.

HTTP và thay đổi phiên trong các ca này được mô phỏng. APK đã chuẩn bị cho
lượt 68 giữ nguyên. Còn kiểm trên Android qua HTTPS với quyền trạm thực.

### 7.31. Đối chiếu biên nhận với ca gốc

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· FIN-03 Courier LOCAL/TEST · [Bàn giao Cashier tại PR229](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7828754566).

Khi tra lệnh nộp sau mất phản hồi, Mobile dùng thời gian của ca đã chọn.
Truyền `startsAt` và `endsAt` từ kết quả chọn ca vào `current` khi gọi
`bindRemittanceOriginal`. Giữ hai mốc này trong bộ nhớ cùng phiên. Giờ nộp
phải từ đầu ca đến trước cuối ca. Giờ đếm phải từ lúc nộp và trước cuối ca.
So sánh UTC đến nano giây. Đóng ca không làm mất khả năng đọc khi còn
quyền. Lệnh, khóa, cấu hình mặc định tắt và dữ liệu trả về giữ nguyên.

- Trước sửa tại `e4b81b0c`, 10 ca không chặn được thời gian sai hoặc thiếu.
  Sau sửa, hai bộ FIN-03 đạt 69/69, toàn bộ Mobile 614/614 trên 22 bộ.
  TypeScript và ESLint đạt. SHA-256 log Jest
  `A9BE9076BAD6F8EF23121CD8793C7BDBDA8AA5660038BD30AF67F4CF80FB1365`.
- Đối chiếu riêng hàm thời gian Cashier `79623d514` và bộ đọc Courier
  trên 156 mẫu. Hai phía nhận cùng 21 mẫu và từ chối cùng 135 mẫu.
- Bản ghép TEST riêng với Finance `79623d514`, PostgreSQL 18 và
  `IdentityGrantApplicationTests#cashierRemittanceRejectsDuplicateClaimsAndLateCounts`
  đạt 1/1 trong 63,49 giây. Bộ thử truyền mốc của đúng ca từ Finance cho
  bộ đọc Mobile chạy qua Node. Bốn POST MockMvc với đúng khóa và lệnh
  gốc đều trả 200 no-store. Hai khoản thiếu và dư được giữ riêng. Kết quả
  sau đóng ca khớp trước đóng. Mất phiên trong lượt cuối làm Mobile bỏ
  phản hồi. SHA-256 log đã lọc
  `5843912564E2EA41CD4548DB883D49C355C7417FBE6B269609C89A9F33A3A64D`.

Identity, Station và mở ca dùng fixture trong bộ thử. Chưa kiểm chọn ca
xuyên luồng và phục hồi trên APK qua HTTPS. Không thêm chức năng nộp tiền,
lưu lệnh trên đĩa hoặc tự gửi lại. Trạng thái FIN-03 vẫn mở.

### 7.45. Mở camera sau khi kiểm tra lại kiện

20/12 · LOCAL/TEST SOURCE/TEST · [Bốn ca hồi quy](../../../app/frontend/mobile/__tests__/CourierCompletionPanel.test.tsx)
tái hiện hai lỗi. Bấm lần nữa khi đang chờ Android cho phép camera gây
hai yêu cầu quyền. Mất tiêu điểm rồi quay lại khi đang đọc kiện vẫn kích
hoạt yêu cầu cũ. Chưa xác định được hai lỗi này có xảy ra ở lượt 167.

[Màn hình POD](../../../app/frontend/mobile/src/features/delivery/CourierDeliveryCompletionPanel.tsx)
chỉ cho một yêu cầu quyền tại một thời điểm. Nếu app vào nền, Courier
phải chủ động mở lại. Hộp thoại quyền có thể che màn hình trong lúc chờ.
[Bộ đọc](../../../scripts/runtime/cod_device.py) trả `POD_PERMISSION_PENDING`
khi thấy thông báo chờ trên đúng phân công. Tín hiệu này chưa chứng minh
Android hiện hộp thoại, cấp quyền, mở camera hay ghi ảnh.

Đạt 46/46 ca màn hình POD trong 770/770 Jest Mobile. TypeScript, ESLint,
74/74 ca Python, 3/3 ca cấu hình Node và xuất Hermes mặc định đạt.
Cần đối chiếu trên APK của lô E với thời gian từng bước từ lần chạm,
quyền, nút chụp, xem trước tới hai POD được máy chủ chấp nhận.

### 7.44. Đối chiếu mã khoản từ FIN-02 khi chọn khoản nộp ở FIN-03

20/12 · LOCAL/TEST SOURCE/TEST · Triết đã duyệt hiển thị mã khoản thu và
giờ thu của chính Courier tại trạm hiện hành. [Sau khi thu](../../../app/frontend/mobile/src/features/delivery/CourierCollectionFlow.tsx)
hoặc [tra lệnh gốc](../../../app/frontend/mobile/src/features/delivery/CourierCodRecovery.tsx),
chỉ hiện các khoản đã khớp với Finance, theo giờ Việt Nam. Lệnh chưa rõ
kết quả vẫn chờ đối chiếu. Khi mất tiêu điểm, rời màn hình hoặc đổi phiên,
ẩn thông tin này kể cả khi phản hồi về muộn. Không lưu thêm, thu lại hoặc
tự chọn khoản nộp.

Ba ca [Jest COD](../../../app/frontend/mobile/__tests__/CourierCodCollection.test.tsx)
tái hiện thiếu thông tin trước sửa. Sau sửa đạt 126/126 ca COD và
765/765 ca Mobile tính cả COD. TypeScript và ESLint đạt. Còn đối chiếu mã
trên APK với một khoản thu thật của lô E trong TEST và danh sách của ca
Cashier. Chưa xác nhận nộp quỹ hoặc nghiệm thu xuyên suốt.

### 7.43. FIN-03 đối chiếu biên nhận sau khi làm mới

20/12 · SOURCE/TEST · [V96 của Finance](https://github.com/phamquoainam/logistics-capstone-project/blob/3003d3852d67e732e8efc964fe8cdcf7355cf8c2/app/backend/src/test/resources/cod-remittance-migration/V96__cod_cashier_remittance.sql#L73)
chỉ cho một biên nhận kiểm đếm trên mỗi lần nộp. Trước sửa, trong năm ca
phản hồi giả lập, Mobile chấp nhận giờ nộp thay đổi, kết quả đếm biến mất,
mã biên nhận khác, giờ đếm khác hoặc số đếm khác dù cùng mã lần nộp.

[Mobile](../../../app/frontend/mobile/src/features/delivery/courierDeliveryAssignmentService.ts)
cho phép chuyển từ chờ đếm sang đã đếm. Khi đọc lại cùng lệnh trong phiên,
ứng dụng đối chiếu từng mã khoản, kể cả khi thứ tự trả về thay đổi. Nếu
phản hồi mâu thuẫn, chặn thao tác từ màn hình cũ và giữ dữ kiện đã xác minh
để tra lại. Không lưu thêm trên thiết bị, không tự gửi lại.

[Kiểm thử](../../../app/frontend/mobile/__tests__/CourierRemittanceSelection.test.tsx)
đạt 119/119 ca FIN-03 trong tổng số 763/763 Jest Mobile. TypeScript và
ESLint đạt. Còn kiểm trên Android qua HTTPS với khoản thu E và Cashier
đúng ca trên cùng PostgreSQL.

<a id="fin03-holder-time"></a>
### 7.42. Kiểm tra giờ khai báo người giữ tiền

19/12 · FIN-03 · [Mobile #144 eb9cfaf28](https://github.com/phamquoainam/logistics-capstone-project/commit/eb9cfaf28a8524c0a3364e5f792ff82791449349)
· SOURCE_READY. Theo [Finance #229 V96.2](https://github.com/phamquoainam/logistics-capstone-project/blob/2b9901392962aee77f58b12d64a9bd138f12fe90/app/backend/src/test/resources/cod-remittance-migration/V96_2__cod_pending_holder_statement.sql),
thời điểm khai báo phải từ lúc mở ca đến trước lúc kết thúc ca gốc.
Trước sửa, ứng dụng chấp nhận cả thời điểm sớm hơn lúc mở một nano giây
và thời điểm đúng lúc kết thúc. Mobile nay kiểm cùng quy tắc khi khai báo
và khi tra biên nhận. Giờ sai giữ lại lệnh trong bộ nhớ để tra cứu.

Ba ca hồi quy kiểm hai biên và việc tra cứu bằng khóa cùng nội dung gốc.
Trong mỗi ca giờ sai chỉ có một lần khai báo. Hai lần tra cứu tiếp theo
đều gọi `/holder/receipt`. TypeScript, ESLint ba tệp và Jest 743/743 đạt.
HTTP mô phỏng. Còn nghiệm thu Android, HTTPS và PostgreSQL cùng lô FIN-02.
Trạng thái DONE của CUR-04 M4 chỉ áp dụng cho giao hàng non-COD.

### 7.41. Đối chiếu khoản đã đếm và biên nhận COD

19/12 · **FIN-02 vẫn chờ nghiệm thu Android.**
[Lượt 138](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7861205542)
dừng trước khi tạo lô do bộ kiểm đọc trường tên volume trên bind mount.
[Lượt 143](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7861408997)
dùng nguồn TEST `c386ca2e4`, V91 COD của #220 `97e77a23b`, APK
`e7975bc5a7df6b1e4a5ac6efbbec672970a5de1113671fad38bbd797deed4505`.
Trên cùng lô Business hai kiện, Edge HTTPS và PostgreSQL 18 đã qua Booking,
Intake, phân công và Release. Backend đọc chế độ cả hai kiện cùng số tiền
thành công. APK đã cài khớp SHA. Sau thao tác đăng nhập, bộ chạy chờ Home
45 giây rồi dừng. Chưa biết nguyên nhân. Chưa chọn phân công trên Android,
chưa có POD và chưa gửi lệnh thu. Đã thu hồi 34/34 quyền, đóng host, trả
thiết bị và kiểm đủ 43 volume. Giữ riêng [kết quả đọc hai nhãn ở lượt 132](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7850505925).

Bản thử cục bộ `fe2da24fd` chỉ thay mã kiểm tra phiên bản của bộ điều khiển
Android. Bộ điều khiển kiểm đúng nút thuộc APK và chỉ ghi mã trạng thái cùng
thời gian. Giữ hạn chờ 45 giây, không gửi lại đăng nhập. 135 ca cô lập và
4/4 Java đạt, bộ điều khiển cũ bị từ chối. Chưa có APK cho bản này.
Lần nghiệm thu tiếp theo cần kiểm Home, biên nhận Release, POD từng kiện
và đúng một lần thu trên cùng lô mới. Nếu mất phản hồi, chỉ tra lệnh gốc.

18/12 · [FIN-04, PR #230](https://github.com/phamquoainam/logistics-capstone-project/pull/230#issuecomment-7845795724)
· Ba ca MockMvc trên `f1d30c629` trả JSON khớp kiểu TypeScript của Mobile
`82c282e81`. Từ dòng FIN-03 đã đếm, Courier chỉ gửi `collectionId` để xem trước.
Đã kiểm bốn bước và ba thao tác. Máy chủ từ chối khi trộn hai dạng yêu cầu
hoặc xác nhận chỉ bằng mã khoản (400), khi thu hồi quyền (403) và khi thiếu
nguồn (503). Kết quả 503 chưa đủ để kết luận khoản không có hồ sơ.
Phần phân quyền và Finance dùng dữ liệu kiểm thử. Còn kiểm trên APK với
chứng từ thật của môi trường TEST qua HTTPS và PostgreSQL.

**FIN-02.** [Lượt 117](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7844875716)
đã qua Release lô Business hai kiện, đọc được chế độ và số tiền, dừng trước
đăng nhập và thu hồi đủ 34 quyền tạm. [Lượt 124](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7846425380)
dừng trước khi cấp quyền Courier. Bộ thử đã nhận cả hai cách Android ghi
đúng tên MainActivity. Cả 43 ca cô lập đạt.

[Lượt 126](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7846959122)
trên bản ghép TEST `21b3c9c26` đã qua Booking và Intake hai kiện mới bằng
Edge HTTPS và PostgreSQL 18. APK cài đúng SHA-256
`c8732d6ec0f097c8b624e2aee54dbb8ebe42b3bbf80d8950fd772e352a5cdf70`.
Sau 116 giây trên màn hình 540 × 1200, ứng dụng có focus và đủ ba điều khiển
đăng nhập. Khi dựng chặng vận chuyển, bước kiểm phiên trước commit của DEPART
trả `SESSION_INVALID`. Đã xác minh thu hồi sáu quyền tạm, chưa cấp quyền COD.
Hoàng và Triết cần đối chiếu phiên Driver trước lượt mới. Còn xác minh
Release, POD từng kiện, thu một lần và tra biên nhận trên cùng lô.

[Lượt 128](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7847997829)
· Bản TEST `3cdc67f73` ghép [đồng hồ PostgreSQL của Driver](https://github.com/phamquoainam/logistics-capstone-project/commit/4c7b62017c2b1f1a4ca0b078adfe16a6113d2356).
Cả hai chặng qua DEPART và ARRIVE với kiểm tra hoạt động trên phiên gốc.
Trên cùng lô Business hai kiện, Edge HTTPS và PG18 qua Assignment, Release.
Backend trả 200 cho cả hai lần đọc chế độ COD và lần đọc số tiền.
APK `f30ac0be` đạt kiểm tra ba điều khiển. Sau `LOGIN_READY`, bộ thử
dừng trước khi xác minh trang chủ. Đã thu hồi 34/34 quyền gồm hai quyền COD,
kiểm phiên và dọn thiết bị. Chưa ghi nhận POD hay biên nhận thu tiền.

[Lượt 130](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7848790710)
· 19/12, TEST `441ed72fc`. Lô Business mới qua Booking và Intake.
APK `7e6c1639` đúng mã băm. Bộ thử dừng khi chờ xác nhận đọc màn hình số 8.
Sau đó đã thấy xác nhận hợp lệ trên emulator, cách số 7 khoảng 19 giây.
Phiên đóng trước khi cấp quyền Native. Không có bằng chứng riêng cho từng
dòng thu hồi quyền Web. Đã kiểm thiết bị, các cổng và container đều đóng,
43 volume không đổi. Còn kiểm đăng nhập, POD và thu hộ cùng lô.

[Lượt 131](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7849705976)
và [lượt 132](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7850373120)
· 19/12, TEST cục bộ `73f8c3174`, hai lô Business riêng. Lượt 131 dừng
trước cấp quyền Courier khi hộp thoại Android biến mất. Lượt 132 đã qua
Booking, Intake, vận chuyển, phân công và Release. APK `71979b36` đăng nhập,
mở đúng phân công và hiển thị hai mã kiện gốc. Đây là dữ liệu đọc từ danh
sách kiện, chưa có bằng chứng quét bằng camera. Đã thu hồi 34/34 quyền,
đóng phiên và đối chiếu đủ 43 volume.

[Chẩn đoán](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7850505925)
cho thấy bộ thử chờ biên nhận trước khi mở bảng “Nhận tải từ Station”.
Bản TEST cục bộ `a75189488` mở bảng một lần, kiểm trạng thái hoàn tất
và mã bàn giao trước khi vào chi tiết. Đã tái hiện lỗi cũ, kiểm 8/8 ca
đọc biên nhận, 44/44 Jest Release và 148/148 Java. Còn xác minh biên nhận
trên APK, ảnh POD của từng kiện và biên nhận thu hộ cả đơn trên cùng lô.

### 7.40. Nộp quỹ và khai báo người giữ

19/12 · [Mobile #144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
× FIN-03 #229 `2b9901392` · SOURCE_READY. Trên `279c5b293`, thao tác xác nhận
cũ đến ngay sau khi chọn sửa số tiền vẫn gọi API nộp quỹ trong Jest. Khi
đổi người giữ tiền, thao tác cũ cũng gửi lựa chọn trước đó. Sau sửa, cả
hai ca giữ nguyên số yêu cầu HTTP đến khi Courier xác nhận lại. Lệnh mới
chỉ gửi một lần. Nếu chữ số cuối đến cùng lúc với thao tác xem lại, Mobile
giữ số tiền mới nhập và chờ xem lại. Toàn bộ Mobile đạt 713/713 Jest,
TypeScript và ESLint hai tệp đạt. SHA-256 log Jest
`06486e615d796088d103587bae1cb1476e4ea9cf159b92a6f814bc86a1b811c6`.
Chưa xác minh trên APK, HTTPS và PostgreSQL cùng lô.

19/12 · [Mobile #144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
× [FIN-03 #229](https://github.com/phamquoainam/logistics-capstone-project/pull/229)
`2b9901392` · SOURCE_READY. Khi hai ca trùng giờ, Courier thấy mã trạm và
mã ca đến bước xác nhận. Nếu biên nhận có nhiều khoản, trình đọc màn hình
phân biệt từng khoản khi chọn người giữ tiền, xác nhận và tra biên nhận khai báo.
Hai ca tái hiện lỗi trước sửa. Sau sửa đạt 217/217 Jest COD và nộp quỹ,
TypeScript và ESLint. Mã nguồn của màn hình có Git blob `a8bc4f5bd`.
SHA-256 log Jest `d3fc0e605d467284fb836abf376882395d4e4d7331dee166dc4aa464ef9becf4`.
Vẫn cần kiểm TalkBack và xác nhận đúng ca trên Android qua HTTPS với dữ liệu TEST.

18/12 · [Mobile aa5e6db1c](https://github.com/phamquoainam/logistics-capstone-project/commit/aa5e6db1c994fc9f23c9d8dbfe3cd12066f406cd)
dùng chung `useCourierFocus` với Pickup và bàn giao. Khi Android che màn hình,
đưa ứng dụng xuống nền hoặc trả lại thao tác chạm cũ, Mobile không đọc danh sách ca.
Sau khi quay lại, Courier phải chọn lại trạm hoặc bấm tra biên nhận. Tra cứu giữ
nguyên lệnh và khóa gốc. Ba ca chọn trạm tái hiện lỗi trước sửa. Sau sửa, cả ba
và ca tra biên nhận đều đạt trong 699/699 Jest, TypeScript và ESLint đạt.
SHA-256 log Jest `122f5ed27bb12acfbedbf9d87200553d843c81421fe5ba679c14e55fcce5e7ce`.
Cần nghiệm thu trên Android qua HTTPS với khoản thu thật của lô TEST.

18/12 · [Mobile 20428ed36](https://github.com/phamquoainam/logistics-capstone-project/commit/20428ed3685844541ecdc347aea4d39499c0b379)
chặn thao tác chạm cũ làm hiện lại số tiền hoặc biên nhận khi phiên thay đổi.
Trạm chỉ chọn được sau khi lần đối chiếu cũ kết thúc. Bốn ca hồi quy tái hiện lỗi
trước sửa và đạt sau sửa. TypeScript, ESLint và 695/695 ca Jest đạt.
SHA-256 log Jest `06cd0f4d894c4c410a2fcf23f2e1ba4020c55d5d2a5d34ba73a723771e2de4e4`.

[Đối chiếu consumer với Finance](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7841299937)
trên bản Mobile trước sửa dùng TypeScript, MockMvc và PostgreSQL 18 V96.2.
Sau mất phản hồi lúc nộp và khai báo người giữ, mỗi lệnh ghi đúng một lần.
Đã đối chiếu biên nhận gốc khi còn chờ, sau kiểm đếm và sau đóng ca.
Nguồn khoản thu trong ca kiểm thử được dựng sẵn. Còn kiểm trên APK qua HTTPS
với phiên thật và cùng khoản thu từ FIN-02. [Lượt 110](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7840948257)
đã đóng sau HTTP 503 ở Intake, chưa có kết quả thu hộ.

18/12 · FIN-03 · [Mobile ca4346c42](https://github.com/phamquoainam/logistics-capstone-project/commit/ca4346c424e50baff4eaaab213a7b307a66a8021)
với [Finance 2b9901392](https://github.com/phamquoainam/logistics-capstone-project/commit/2b9901392962aee77f58b12d64a9bd138f12fe90).
SOURCE_READY cho Android debug LOCAL/TEST. Hai cờ `EXPO_PUBLIC_COURIER_REMITTANCE_SELECTION`
và `EXPO_PUBLIC_COURIER_REMITTANCE_SUBMISSION` mặc định tắt, cần cùng bằng `1`.
Phía #229 cần các API chọn khoản, xem lại, nộp, tra biên nhận và khai báo người giữ.

Courier chọn trạm, ca mở và từng khoản, nhập số khai nộp rồi xem lại chênh lệch.
Trước khi gửi, Mobile đọc lại đúng ca, phân công, tập khoản, phiên bản và số phải nộp.
Sau khi gửi, chỉ tra bằng lệnh và khóa gốc trong phiên. Kể cả khi đổi token,
không gửi lại lệnh ghi. Mỗi khoản chưa đếm cho phép khai báo riêng người giữ.
Biên nhận khai báo không thay cho kiểm đếm. Nếu `count=null`, kể cả khi đã đóng
ca, không suy ra tiền đã được chấp nhận. Đăng xuất hoặc mất phạm vi xóa liên kết
trong bộ nhớ. Không lưu dữ liệu nộp quỹ trên thiết bị.

TypeScript, ESLint và 691/691 ca Jest đạt, gồm 15 ca mới. Kiểm tra mất phản hồi,
401, 404, nhấn lặp, khác nguồn, sai biên nhận, thay đổi ca và số tiền.
SHA-256 log Jest `60d50bbe5c989e282086223450fdc92e363a574fcc6a1ab98d598898d5949685`.
Phản hồi HTTP được mô phỏng. Chưa nghiệm thu ghi qua APK và HTTPS trên lô thu COD.
[FIN02-100](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7840562517)
bị ngắt trước khi có bằng chứng thu và thu hồi từng quyền. Không tái sử dụng lô này.

### 7.39. Tra khoản chờ kiểm đếm sau khai báo người giữ tiền

18/12 · FIN-03 · [Mobile 72c99bec4](https://github.com/phamquoainam/logistics-capstone-project/commit/72c99bec47b190030d6db180744947ee9fb4c857)
và [Finance 2b9901392](https://github.com/phamquoainam/logistics-capstone-project/commit/2b9901392962aee77f58b12d64a9bd138f12fe90)
· ACK_INTEGRATED ở tầng client TypeScript, MockMvc và PostgreSQL 18 TEST.
Bộ thử `cashierRemittanceRejectsDuplicateClaimsAndLateCounts` đạt 1/1,
không bỏ qua, 70,91 giây. Có kiểm tra nâng cấp và khởi tạo mới. Phần
Mobile dùng ca mới V96.2 của `ShiftLifecyclePostgresCases.verifyCounting`.

Trong bản sao TEST, giữ khóa của lần nộp sẵn có trong ca thử. Dùng một
tiến trình Node với client của #144. Tại mỗi mốc, đối chiếu khóa, đường
dẫn và nội dung gốc của POST `/remittances/receipt`, so phản hồi với
`JdbcRemittanceRequests.lookup` qua giao dịch chỉ đọc. Bảy lần đều trả
200 và `no-store`. Đổi phiên bản ca trong phép kiểm âm ở phía Java trả 503.

| Lần tra | Kết quả ở client |
| --- | --- |
| 1–4 | Trước khai báo, sau Courier khai, sau Cashier khai và sau rollback đóng ca đều cùng biên nhận, `count=null`. |
| 5 | Sau kiểm đếm, khoản thử 125.000 đồng được chấp nhận đủ, thiếu và dư đều bằng 0, không có cờ lệch. |
| 6 | Sau đóng ca, biên nhận và kết quả đếm giữ nguyên. |
| 7 | Khi mất phiên trong lúc chờ, client chặn kết quả và không cho dùng tiếp lệnh trong phiên cũ. |

Dùng nguồn thử cho V91, Identity và Station. Các bước nộp, khai báo và
kiểm đếm do bộ kiểm Finance thực hiện. Mobile chỉ tra biên nhận. Chưa
nghiệm thu thao tác trên APK, HTTPS hoặc khoản từ lượt thu FIN-02.
Sau thử không còn container của lượt này, 43 volume ban đầu giữ nguyên.

### 7.38. Xác minh URL trước khi đối soát

18/12 · [PR144, fe4d4abe6](https://github.com/phamquoainam/logistics-capstone-project/commit/fe4d4abe6c2505d9812b7d7124389d62ab45adc8)
· Trước sửa, client có thể báo khớp và xóa lệnh chờ khi biên nhận
đúng nội dung nhưng thiếu URL phản hồi. Nay client kiểm URL đích
trước mã trạng thái và nội dung. Phản hồi thiếu URL không được dùng
để chọn nhánh non-COD, hiển thị tiền, ghi nhận thu, kết luận thiếu
biên nhận hoặc tiếp tục chọn ca. Khi kết quả thu chưa rõ, lệnh gốc
vẫn được giữ qua lần mở lại. Chỉ biên nhận khớp mới giải phóng lệnh.

Tái hiện 10 ca lỗi trước sửa. Sau sửa đạt 211/211 ca liên quan,
671/671 ca Mobile, TypeScript, ESLint và 29/29 ca Native trust.
Bản xuất Android mặc định có header và checksum Hermes hợp lệ
(SHA-256 `d0de97e6f019702fa930e7e5eb9f16646981319c2d2f42cc57cd60a26c25cdb0`).
Kiểm riêng bản sao
`ff7ef4b3f` với client đã sửa và 7 ca COD mới, đối chiếu 136 tệp,
cây Mobile `730e0a74d880f89cda62624dceedc9f5589251a2` đạt
512/512, TypeScript và ESLint. APK 100 đã chuẩn bị trước đó giữ
nguyên phiên bản cũ. Chưa xác minh biên nhận qua Android và HTTPS.

### 7.37. FIN-03 giữ đúng mã ca khi chọn khoản

[PR #144 · 7e237fa40](https://github.com/phamquoainam/logistics-capstone-project/commit/7e237fa40bc8a16fafdc0546c59a5dbfb37e5fc1)
· [Hợp đồng chọn ca #229](https://github.com/phamquoainam/logistics-capstone-project/blob/2b9901392962aee77f58b12d64a9bd138f12fe90/specs/017-cod-collection-cashier-remittance/design.md#fin03-courier-selection-http).

Hai ca trùng giờ có thể bị nhầm sau khi chọn vì danh sách khoản thu chỉ
còn hiển thị khung giờ. Đã tái hiện với hai ca và 26 khoản trên hai trang.
Mobile giữ mã ca ngay trên danh sách, cho xem riêng các khoản đã đánh dấu
mà không gọi mạng. Bỏ chọn khoản cuối sẽ trở lại danh sách. Đổi ca hoặc
đổi phiên sẽ xóa lựa chọn, kể cả khi cùng mã khoản xuất hiện lại.

SOURCE_READY · 79/79 ca FIN-03, 653/653 ca Mobile, TypeScript và ESLint đạt.
Dùng HTTP giả lập với duy nhất đường dẫn chọn ca trong ca kiểm mới.
Còn kiểm APK và HTTPS. Không thay đổi hợp đồng, lưu trên máy hay gửi
đề nghị nộp tiền. Giữ nguyên nghiệm thu CUR-04 non-COD.

### 7.36. FIN-03 phân trang và tra biên nhận theo phiên

18/12 · [PR #144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Phân trang](https://github.com/phamquoainam/logistics-capstone-project/commit/94469fcab74abad201cf8fc142c4da6914325486)
· [Tra biên nhận](https://github.com/phamquoainam/logistics-capstone-project/commit/6f4367fa7ed60a158aad1dd416ea10d54d3b5a13)
· [Hợp đồng Finance](https://github.com/phamquoainam/logistics-capstone-project/blob/2b9901392962aee77f58b12d64a9bd138f12fe90/specs/017-cod-collection-cashier-remittance/design.md#fin03-courier-selection-http).

Mobile từ chối cả trang nếu mã ca hoặc mã khoản đi lùi so với con trỏ
hay dòng trước. Đã tái hiện bốn trường hợp trước khi sửa. Khi cần tra lại,
`bindRemittanceReceipt` chỉ dùng khóa và lệnh gốc trong bộ nhớ của
đúng phiên Courier, trạm và máy chủ. Sau 401 chỉ gọi lại `/receipt`.
Chặn lượt tra đồng thời, bỏ phản hồi khi rời màn hình và từ chối dùng
lại lệnh cũ sau khi mất trạm hoặc đăng nhập lại bằng cùng tài khoản.

TypeScript, ESLint, Jest FIN-03 78/78 và toàn Mobile 648/648 đạt.
Ca Pickup từng quá 5 giây ở bản phân trang. Chạy lại nguyên trạng đạt
82/82 ca Pickup và 644/644 toàn Mobile trước khi ghép phần tra cứu.
Dùng trình quản lý phiên của app với HTTP giả lập. Chưa nối màn hình
kiểm tra số tiền và gửi đề nghị. Chưa nghiệm thu trên APK qua HTTPS.

### 7.35. FIN-02 trên APK và lô Business

20/12 · [Mobile ea4f1d6f1](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7879874067)
đã có đường đọc kết quả giao sau khi tải lại. Mỗi bước dưới đây chỉ quan sát
màn hình đang mở trên host TEST còn hạn, cùng phân công và hai mã kiện.

- Khi app hiện biên nhận thu trong phân công, dùng `reference` với trường `collection` ở cấp
  ngoài cùng của JSON qua stdin. Lấy `collectionId` và `collectedAt` UTC từ
  biên nhận Finance của đúng đơn. Kiểm mã và giờ Việt Nam tới phút. Bước
  `receipt` cũ chỉ nhận diện thông báo chung.
- Nếu mất phản hồi, không thu lại. Đóng chi tiết phân công và chọn **Đối chiếu
  biên nhận** tại đúng trạm để tra lệnh gốc. Sau khi khớp, dùng `recovered`
  với cùng nguồn `collection` từ Finance. Bước này yêu cầu một thẻ kết quả
  duy nhất có đúng mã và giờ thu, app có tiêu điểm trước và sau lần đọc, không
  có phân công mở. Bản Mobile thiếu dấu nhận diện `courier-cod-recovered`
  không hỗ trợ bước này. Không lấy mã trên màn hình làm dữ liệu đầu vào.
- Sau khi tải lại, chọn **Xem kết quả giao kiện** cho từng nhãn. Dùng
  `delivered1` và `delivered2` theo thứ tự `pair.parcelIds`. Mỗi màn hình
  cần đúng một nhãn, thông báo đã giao kèm thời gian và xác nhận ảnh POD.
  Nếu không khớp, dừng đối chiếu và kiểm tra nguồn. Không gửi lại lệnh.

Các mã `UI_ONLY` chỉ chứng minh nội dung hiển thị. Vẫn cần xác minh một
biên nhận thu và hai POD đã ghi nhận tại nguồn trên cùng đơn. Chưa có
nghiệm thu Android cho các bước này.

20/12 · Kiểm riêng bộ đọc cho lượt E, chưa chạy lại Android.
[Bộ đọc chỉ quan sát](../../../scripts/runtime/cod_device.py) kiểm đúng dòng
phân công khi đọc trong chi tiết tải. Riêng `recovered` kiểm thẻ ở màn hình
trạm sau khi đã đóng chi tiết tải và không xác nhận phân công.
Khi cuộn, dòng mở giữ mã phân công. Với APK cũ cần thấy nút tiêu đề của đúng
dòng. Nếu thiếu mã hoặc hai mã mâu thuẫn, dừng đối chiếu.

Ở bước `camera`, lưu mã trạng thái và thời gian của bộ điều phối. Phân biệt
đọc lại dữ liệu, chuyển nền cần kiểm lại đơn, mất quyền, mở camera lỗi, nút
chụp chưa sẵn sàng và xem trước. Hộp thoại hệ thống không chứng minh đã cấp
quyền. Chỉ đối chiếu bước `after1` hoặc `after2` khi thấy đúng nhãn, số tiền,
tiến độ và trạng thái máy chủ. `MATCHED_UI_ONLY` vẫn cần đọc lại một biên nhận
thu và hai POD theo mã gốc. Không tự gửi lại.

[Ca kiểm cô lập](../../../scripts/runtime/test_cod_device.py) đạt 17/17,
56/56 ca Pickup và 3/3 ca cấu hình. Mobile đạt 756/756 Jest. Chưa xác định
nguyên nhân lần 167 từ dữ liệu mô phỏng.

19/12 · [Lượt 167](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7866787246)
· TEST `e1823692076b11241f71d148f20053024eb539a6`. APK đã cài có SHA-256
`3f6e6ebf30d6e4daf3f588a770bb9b9ceb20ed2215923bb002187eae40372618`.
Trên cùng lô Business hai kiện mới, Edge hoàn tất Booking và Intake, Java
thực hiện phân công và Release trên PostgreSQL 18. Android đăng nhập, mở
phân công, đọc Release, chi tiết và số tiền. Sau yêu cầu mở camera, bộ thử
hết thời gian sau 30,219 giây. Chưa quan sát được hộp thoại hoặc camera.
Chưa có ảnh xem trước, lệnh tải POD, lệnh thu hay biên nhận COD.
Đã thu hồi 34/34 quyền, đóng phiên và kiểm nguyên vẹn 43 volume.
Cần kiểm vùng chạm và chuyển trạng thái trước khi nghiệm thu lại trên APK.

19/12 · [Lượt 165](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7866241178)
· TEST `09d5fe84a`, APK `b7b93978`. Edge hoàn tất Booking và Intake cho hai kiện
Business. Java gọi nghiệp vụ phân công và Release trên cùng PostgreSQL 18.
Android đăng nhập, mở đúng phân công, kiểm tra Release và đến bước mở camera.
Chưa thấy ảnh xem trước, chưa tải POD và chưa gửi lệnh thu. Đã thu hồi 34/34 quyền.
Hai bước phân công và Release chưa chứng minh được thao tác trên trình duyệt.

[Bộ thử 166](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7866510657)
· TEST `e18236920`. Khi hộp thoại xin quyền camera xuất hiện sau 6 giây,
bộ thử cũ bỏ lỡ và vuốt 15 lần. Bản mới chờ có giới hạn, kiểm lại hộp thoại
trước khi chọn quyền tối đa một lần. Đạt 28/28 ca camera cô lập, 148/148 Java,
2.893 tệp biên dịch khớp JAR. Chưa xác định được nguyên nhân duy nhất của lượt 165.

[Lượt 162](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7865597366)
· TEST `09d5fe84a`, APK `7e24b3c1`. Dừng trước khi cấp quyền Native do ứng dụng
không phản hồi sau Booking và Intake. [Kiểm riêng 163](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7865736094)
hiện đủ ba điều khiển đăng nhập sau khi chuẩn bị Metro. Chưa nhập tài khoản ở lần kiểm này.

18/12 · [Chuẩn bị lượt 100](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7837848816)
· Bản TEST riêng `ff7ef4b3f`, APK debug x86_64 SHA-256
`e3ce13bdf2fc3104fc226a09369759dd543e061c2109097789e00ffdaac872d9`.
Sau [lỗi trước đăng nhập](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7837723220),
runner phân biệt bước kiểm chứng thư, gói cài và màn hình đăng nhập.
Chỉ kiểm lại một lần nếu thao tác đọc quá hạn trước khi nhận thông tin đăng nhập.
Giữ hạn quyền gốc và số lần gửi lệnh. 148/148 Java, 47/47 ca driver cô lập,
53 lớp hỗ trợ, chữ ký v2, CameraX, chứng thư riêng của debug và Hermes đạt.
Chưa chạy APK. Còn lịch thiết bị, quyền chạy và đối soát thu hộ trên lô mới.

18/12 · [APK lượt 91](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7835119827)
· TEST cục bộ `c567e8a45`, APK debug `c2371f05`. Đã kiểm build,
camera trong gói, chứng thư và Hermes. [Kết quả và thu hồi](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7837524283)
· Business hai kiện trên PG18 mới và Edge HTTPS. Booking, Intake, phân công,
Release và đọc nhóm trên JAR đạt. Hai lượt đọc chế độ và một lượt đọc số tiền
đều trả 200. APK cài khớp SHA-256
`c2371f05abb300788e367795ab80a310b226fca9a9529852f5de99369989b89c`.
Đã kiểm màn đăng nhập ba lần trước khi mở quyền. Lúc kiểm lại, runner dừng
với `COD_APK_NOT_READY` trước khi chuyển thông tin đăng nhập. Chưa có POD,
lệnh thu hoặc biên nhận trên lô này. Đã đóng lượt, thu hồi 34/34 quyền gồm
hai quyền COD. Giữ nguyên 43 volumes. Cần xác định bước kiểm nào dừng
trước đăng nhập và kiểm lại với lô mới khi có quyền.

18/12 · [Lượt 83 và thời điểm trả thiết bị](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7832549876)
· Bản TEST `719e856f`, Android debug x86_64 SHA-256
`b7f9315b65e56bcc88d36c2e210563c43ec48e58572b9bd2b46eff3515c1560b`.
Java 148/148. Edge mở bước xác nhận của cả hai đơn, Intake đủ hai kiện,
Assignment và Release cùng lô. Cài APK khớp từng byte, ba lần kiểm màn
đăng nhập đạt. JAR kiểm trước hai kiện và số tiền qua HTTPS trả 200.
Các mã này do bước kiểm trước trên máy chủ ghi lại.

Runner dừng `COD_DEVICE_PROGRESS_INVALID` tại vòng chờ POD. Chưa chứng minh
đủ hai ảnh, chưa tới lệnh thu tiền hoặc nộp quỹ. Đã thu hồi 34/34 quyền
thử, giữ 43/43 volume và đóng thiết bị, ADB, Metro, AV, host. Lượt đã hết.
Cần xác định bước dừng trên Mobile và kiểm lại bằng lượt mới được phép.

### 7.34. Theo dõi đơn đối chứng FIN-02

18/12 · [Lượt 81](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7830733641)
· Mobile `da2d36e1`, bản TEST `1f697edf`. Đơn chính đã BOOKED. Đơn đối
chứng vẫn tải bản nháp sau 12 giây, dừng trước Intake và Android.
Đã đóng lượt, giữ 43/43 volume. Chưa phát sinh POD hay thu hộ.
[Bản TEST 719e856f](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7831315440)
ghép phần chẩn đoán của Nam `ce8e04a7`. TS strict, ESLint và 16/16 kiểm tra
bộ theo dõi đạt. Chưa xác định nguyên nhân. Còn kiểm URL đích qua cấu hình
TEST, APK đúng bản, thu đúng một lần và đối chiếu Finance cùng lô.

### 7.33. Tra đúng lệnh COD khi đổi token

18/12 · FIN-02 Mobile · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
trên nền `6d4c147ef`. Giữ nguyên nghiệm thu CUR-04 non-COD.

Khi Courier mở danh sách đối chiếu, ứng dụng giữ trong bộ nhớ mã Shipment
và SHA-256 của từng lệnh đã kiểm định dạng. Trước khi tra, đọc lại lệnh
từ SQLite mã hóa và so khớp toàn bộ nội dung. Nếu đổi phân công, phiên bản
nghĩa vụ, tiền hoặc POD dù giữ nguyên khóa, dừng trước khi gửi. Sau 401,
chỉ tra lại đúng lệnh đã gửi lần đầu. Khi lệnh bị thay thế, giữ bản đang
lưu để Courier kiểm tra lại. Không gửi lại lệnh thu, không đổi dữ liệu
trên đĩa, hợp đồng HTTP, quyền hoặc thời hạn phiên.

Sáu ca hồi quy từng lỗi và một ca đổi token hợp lệ đều đạt trong
`CourierCodCollection.test.tsx`. TypeScript, ESLint và 625/625 Jest đạt.
SQLite và AES-GCM chạy trên Node với khóa thử, HTTP mô phỏng. Đã ghép
bốn tệp vào bản TEST cục bộ `1f697edfc` từ `81f3440a0`. Còn kiểm APK,
camera, biên nhận và trạng thái Finance trên cùng lô Business hai kiện.

### 7.32. Chọn lại ca khi đổi người trực quỹ

[Bằng chứng ghép PR144 và PR229](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7829067834)
· Mobile `b62bc138` và Finance `79623d514`. Bộ thử Node dùng client
Courier với MockMvc và PostgreSQL 18 trong `ShiftLifecyclePostgresCases`.
Tám lần đọc đều có `no-store`. Khi thu hồi quyền, nguồn trả 403. Bản cũ
trả 503 cả trước lẫn sau khi người mới mở ca. Đọc lại đúng mã ca với
hai phiên bản mới. Danh sách 26 ca chia hai trang 25 và 1, không lặp.

Đạt 1/1 trong 61,97 giây với Identity và Station dùng fixture. Chưa có
nghiệm thu Web và Android xuyên luồng. Không gửi lệnh nộp từ Mobile.
SHA-256 log đã lọc
`44148AE5C34BE52B231F355A6083182C54A7A3E435A4E9A53EB090F1AECE5512`.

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
| CUR-04-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Nhận tải CUR-03, mở app bắt đầu giao, cung cấp POD test hợp lệ và xác nhận; mở Customer tracking kiểm tra mốc phát sinh. | Một attempt thành công, POD liên kết đúng và event DELIVERED đúng contract; không tạo collection COD. |
| CUR-04-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Bắt đầu khi đã nhận tải; hoàn tất khi proof hợp lệ; lỗi giữ bản nháp và không báo delivered; Không thêm KPI cá nhân, không COD ở P0 |
| CUR-04-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Một attempt thành công, POD liên kết đúng và event DELIVERED đúng contract; không tạo collection COD. |
| CUR-04-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Một attempt thành công, POD liên kết đúng và event DELIVERED đúng contract; không tạo collection COD; không tạo thêm side effect khi chỉ đọc. |
| CUR-04-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Chưa nhận tải | Không bắt đầu/hoàn tất giao |
| CUR-04-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Thiếu proof | Không DELIVERED |
| CUR-04-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Courier khác assignment | Từ chối |
| CUR-04-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Submit POD hai lần | Một successful attempt và event |
| CUR-04-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Shipment COD trong P0 non-COD | Không bỏ qua COD policy; xử lý tại FIN-02 |

**Toàn bộ negative coverage gốc cần bảo toàn:** Thiếu proof, actor sai, chưa nhận tải, submit hai lần; không được DELIVERED nếu chưa đạt điều kiện.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Không có POD hợp lệ thì không DELIVERED.
- [ ] Courier sai assignment bị từ chối.
- [ ] Retry chỉ có một kết quả giao và Customer đọc được event.
- [ ] Một attempt thành công, POD liên kết đúng và event DELIVERED đúng contract; không tạo collection COD.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cur-04).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

Rà soát UX dựa trên lượt Android Personal và Business đã bàn giao ở PR144. Màn Home dành vùng đầu cho nhiệm vụ, chuyển địa điểm được cấp quyền vào phần có thể mở khi cần. Màn giao kiện đặt trạng thái máy chủ trước thao tác, dùng CTA chính theo từng bước camera, gửi ảnh và xác nhận đã giao. Các nút giữ kích thước tối thiểu của theme Courier. Component suite kiểm nhiệm vụ vẫn hiển thị khi địa điểm thu gọn, mở lại thấy đúng địa điểm hiện hành và không gọi lại danh sách chỉ vì mở phần này. Cần kiểm lại bố cục mới trên Native với dữ liệu thật, cỡ chữ lớn và các bước POD trên candidate tích hợp. [Personal](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7594423528) · [Business](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7595046027)

## 12. Common gotchas

> [!TIP]
> Không dùng ảnh mẫu hoặc nút UI để tự tạo DELIVERED.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)

<a id="e300"></a>
### E300 · Đọc trạng thái Release trong XML Android

Observer TEST scripts/runtime/cod_device.py đọc thông báo Release và mã
movement trong hàng đã xác minh đúng Assignment. Cách đọc này hỗ trợ
Android đưa nội dung ra cạnh node delivery-full-load rỗng. Mỗi frame vẫn
cần đúng một load, đúng header đầy đủ hoặc ID hàng expanded. Phân công
lồng thêm, nhiều header, dòng Release trùng hoặc movement khác đều bị chặn.
Các bước camera, POD và thu tiền tiếp tục dùng phạm vi đọc hiện có.

Nam đã báo cấu trúc Android thật của lượt E đã đóng tại
[PR220](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7912117229).
Hai ca với cấu trúc tương ứng đã tái hiện lỗi trước sửa. Sau sửa, 90/90 ca
Python về observer và driver đạt, gồm các ca sai Assignment, nhãn thuộc
hàng kế bên, thiếu Release, sai movement và nguồn chưa rõ. Cây kiểm thử
được tạo lại từ mô tả đã lọc. Còn Nam đối chiếu trực tiếp snapshot và hai
tệp Mobile của bản ghép E. Kết quả RELEASE_VISIBLE chỉ xác nhận giao diện.
Biên nhận máy chủ và custody từng kiện vẫn cần đọc lại trên cùng lô.

<a id="e301"></a>
### E301 · Đối chiếu các marker Android của lần Release

Theo [snapshot đã lọc của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7912199683),
Android đặt cả marker expanded, header, load và workspace thành các sibling.
Observer đọc nhánh này khi bốn marker duy nhất có chung parent, header và
expanded khớp ID phân công đầy đủ. Marker load, workspace và expanded phải rỗng.
Header và load nằm trong expanded, workspace trong load, thông báo Release
và movement nằm trong workspace. Chỉ lấy đúng hai dòng trạng thái cùng parent.
Mất marker, nhiều phân công, movement khác hoặc tọa độ không khớp bị chặn.
Khi load rỗng trong parent ẩn danh, mất cả expanded và workspace vẫn bị
chặn. Nhánh đọc này cần đủ bốn marker của cấu trúc Android thực tế.

Cây dựng từ đúng mô tả gồm 30 child đã lỗi trước sửa. Sau sửa, 91/91 ca
observer và driver đạt. Bao gồm cấu trúc nested cũ, các ca thiếu marker,
trùng marker cùng tọa độ, sai ID đầy đủ, movement ở hàng bên và ngoài vùng.
Nam còn cần kiểm trên snapshot riêng của APK E. Kết quả vẫn là
RELEASE_VISIBLE ở mức giao diện, cần biên nhận và custody từ host/PostgreSQL.

<a id="e303"></a>
### E303 · Đọc POD và COD trong cấu trúc XML phẳng

Observer hỗ trợ camera, trước/sau ảnh từng kiện, rà số tiền, xác nhận,
biên nhận và kết quả giao hàng khi Android xuất load thành leaf. Header
và expanded phải khớp ID phân công đầy đủ, cùng parent với load duy nhất,
có bounds hợp lệ và nằm trong vùng expanded. Chỉ lấy node trong vùng load.
Các bước ảnh cần thêm panel completion duy nhất, nằm trong load và mã kiện
đúng. Panel và header khác, nhiều load hoặc thiếu marker đều bị từ chối.
Các kiểm tra VND, thời gian, ảnh, mã khoản thu và từng kiện tiếp tục áp dụng.

Đã tái hiện cả 11 bước gồm camera với cây XML dựng từ source bị phẳng.
Sau sửa, 92/92 ca observer và driver đạt. Kết quả của cây phẳng khớp
kết quả cây nested trước đó, gồm kiểm sai VND, collection reference,
sai kiện, marker cùng bounds, thiếu panel và node ở ngoài vùng.
Chưa có snapshot POD hoặc COD thực tế để xác minh bố cục này trên APK.
Đây là hỗ trợ SOURCE/TEST, biên nhận và custody vẫn do host/PostgreSQL đối chiếu.


<a id="e311"></a>
### E311 · Giữ đúng phân công khi header bị cuộn khỏi XML

Đã tích hợp contribution [e17758f1 của Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/e17758f1d95812e5a6206fa8ea8e30869c64f981)
vào branch PR144. Chỉ các bước nội dung POD/COD phẳng được đọc khi header
không còn trong frame, với đúng một marker expanded chứa ID phân công
đầy đủ, cùng parent với load và panel, bounds hợp lệ. Header nếu còn phải
đúng ID. Thiếu, trùng, sai, vô hiệu hoặc lồng marker vẫn bị chặn. Không dùng
trạng thái của frame cũ. Assignment và Station Release giữ luật header cũ;
các điều kiện tiền, mã khoản thu, thời gian và từng kiện không đổi.

Triết tái hiện 11 lỗi trên source E303 cũ khi chạy các ca bị cắt header.
Sau ghép, 92/92 ca Python observer/Pickup đạt, gồm header còn hoặc mất và
các ca từ chối. Hash SHA256 của blob LF là
45B9DD4409554D0A09B7DD5B46D6F589DA9F739C9EAFF9BBF035B9A910D49741
cho observer và
FE241D73219673EA3CC340C0BB9D7E7F985105C579B1B7D78FB2CA66878CF4E5
cho tests. Bản CRLF có hash khác, nội dung LF đã đối chiếu khớp.

[Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7915653904)
đã kiểm thêm snapshot Release thật đã lưu, tổng 93/93 tại máy Nam.
[Hoàng E1522](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7915811948)
đã kiểm cấu trúc cuộn cùng journal Station tổng hợp. Những kết quả này
chỉ chứng minh SOURCE/TEST. Còn XML POD/COD thực tế, biên nhận máy chủ,
custody và Android xuyên suốt trên cùng lô được duyệt; không mở lại E đã đóng.
