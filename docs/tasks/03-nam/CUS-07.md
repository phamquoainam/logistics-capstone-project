# [CUS-07] Yêu cầu hủy, sửa thông tin, giao lại và hoàn hàng

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUS-07` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cus-07) (nguồn duy nhất) |
| Branch đề xuất | `feature/cus-07` |
| Portal / menu | Customer / Shipment Actions; Merchant / Support |
| Dependency tham chiếu (xem increment bên dưới) | [CUS-03](../03-nam/CUS-03.md), [CUS-05](../03-nam/CUS-05.md) |
| Đầu ra được dùng bởi | Nghiệm thu milestone tương ứng |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §28–29 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

<a id="release-v1"></a>
### [Phạm vi v1.0](../README.md#release-v1) · REDUCED_SCOPE

Giữ hủy theo BR-03, WMS và điều kiện riêng Pickup trước phân công. Sau tiếp nhận chỉ
gửi yêu cầu khi policy cho phép. Orders xác minh lần giao thất bại theo kiện, hiển thị
đúng quyền, lưu quyết định có phiên bản, lịch sử, yêu cầu giao lại, bàn giao và hoàn.
Truy vết hành trình ngược, Tracking và nhận hoàn tới chứng từ cuối cùng. Hoãn sửa
phức tạp sau tiếp nhận, đổi địa chỉ và đổi tuyến nâng cao. Giữ nghiệp vụ M3 đã có.

Với lô Personal/Business non-COD mới theo quyết định 15/12, tối đa hai lần thực tế
mỗi kiện. Chỉ xét vắng mặt có xác nhận của người nhận hoặc Courier đã tới đúng điểm,
đã liên hệ và xác minh tại chỗ không có người đủ điều kiện nhận, hoặc hẹn lại do người
nhận xác nhận. Tách kết quả liên hệ, xác minh tại chỗ và lý do. Không suy từ cuộc gọi
không trả lời, cửa đóng hay không tiếp cận được. Sai địa chỉ phải xác minh riêng.
Thiếu bằng chứng thì chặn. Dispatcher cùng trạm chỉ duyệt Assignment mới cho chính
Courier còn giữ kiện khi đủ điều kiện và chưa đủ 24 giờ, không bắt buộc trả trạm trước.
Từ chối do người nhận xác nhận, đủ 24 giờ hoặc hết lượt chỉ yêu cầu bàn giao về trạm. Không tự
chuyển custody hoặc tạo Return. Bảo toàn policy và lịch sử lô cũ.

Các tiêu chí bên dưới giữ đầy đủ backlog. Áp dụng Full DoD cho phần giữ lại.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện yêu cầu hủy, sửa thông tin, giao lại và hoàn hàng trong phạm vi Customer / Shipment Actions; Merchant / Support. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUS-03](../03-nam/CUS-03.md), [CUS-05](../03-nam/CUS-05.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Retail Sender, Merchant Operator/Support, CSKH.

**Không thuộc phạm vi / tránh dư thừa:** Không sửa tracking/custody trực tiếp từ request. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S6-01](../TASK-MAPPING.md#a-s6-01)

## 3. Business workflow & rules

1. Cho hủy trước acceptance khi policy cho phép.
2. Sau acceptance tạo request phù hợp thay vì đổi status.
3. Ghi yêu cầu giao lại/sửa/return kèm reason và scope.
4. Chuyển cho domain xử lý.

**Ràng buộc hành vi:** Backend quyết định eligibility; từ chối giữ lịch sử; kết quả request khác trạng thái Shipment.

**Data invariants:** Request record, type, shipment ref, reason, actor/time, state/version; audit, unique idempotency; giữ original event và snapshot.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Customer / Shipment Actions; Merchant / Support. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUS-07 — Yêu cầu thay đổi đơn](../wireframes/CUS-07.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Shipment detail có action menu theo state, cancel/amend/reattempt/return form với reason và confirm; request history/status; hiển thị lỗi không đủ điều kiện, giữ timeline.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Yêu cầu thay đổi đơn | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Action menu chỉ hiện thao tác hợp lệ; form cancel/amend/reattempt/return; CSKH xử lý theo policy |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Backend quyết định eligibility; từ chối giữ lịch sử; kết quả request khác trạng thái Shipment |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Shipment và trạng thái | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Loại yêu cầu | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Lý do | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Lịch sử và kết quả | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Gửi yêu cầu | CTA chính | Backend quyết định eligibility; từ chối giữ lịch sử; kết quả request khác trạng thái Shipment |
| Quay lại đơn | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không sửa tracking/custody trực tiếp từ request. Mọi biến thể phải giữ được thao tác chính và điều kiện: Backend quyết định eligibility; từ chối giữ lịch sử; kết quả request khác trạng thái Shipment. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST cancel trước acceptance nếu policy cho phép; POST scoped amendment/reattempt/return request sau acceptance; kiểm owner/state/version, route sang domain xử lý; không trực tiếp sửa custody hoặc fee.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Backend quyết định eligibility; từ chối giữ lịch sử; kết quả request khác trạng thái Shipment |
| Transaction / retry | Request record, type, shipment ref, reason, actor/time, state/version; audit, unique idempotency; giữ original event và snapshot. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Request record, type, shipment ref, reason, actor/time, state/version; audit, unique idempotency; giữ original event và snapshot.

**Tiêu chí read-back riêng:** History còn nguyên; request hợp lệ có ID; không xóa custody hoặc tự đổi phí.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Shipment request workflow
- customer UI
- ops/finance contracts

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/007-shipment-booking-sender-payments/spec.md) · [spec.md](../../../specs/015-lastmile-attempt-pod/spec.md) · [spec.md](../../../specs/016-returns-reverse-logistics/spec.md); reuse: [OrganizationShipmentManagementHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/OrganizationShipmentManagementHttp.java) · [PersonalShipmentManagement.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PersonalShipmentManagement.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [OrganizationShipmentManagementHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/OrganizationShipmentManagementHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có scoped management/actions; không suy ra Return/reattempt producer hoặc quyền sửa snapshot đã có.


**15/12/2026 · Nguồn đọc cho CUR-07 và OPS-11.** [Lô mới](../../../specs/015-lastmile-attempt-pod/design.md#cur07-20261215)
dùng hai lần giao. Chỉ xét giao lại trước 24 giờ cho cùng Courier còn giữ kiện
khi đáp ứng điều kiện. Lịch sử ba lần giữ nguyên phiên bản trước.
 [DEC-16](../../../specs/015-lastmile-attempt-pod/design.md#dec16-failed-delivery)
chốt phạm vi nghiệp vụ. `FailedDeliveryReads` là hợp đồng Orders nội bộ.
`FailedDeliveryPolicyTests` kiểm phân loại theo từng kiện. Chưa có provider, HTTP,
migration, cấp quyền hay kích hoạt. Yêu cầu của Customer không duyệt giao lại hoặc chuyển custody.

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
| CUS-07-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo booking chưa nhận và hủy theo policy; tạo booking đã nhận, gửi request thay đổi/giao lại/hoàn, xem history và CSKH. | History còn nguyên; request hợp lệ có ID; không xóa custody hoặc tự đổi phí. |
| CUS-07-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Backend quyết định eligibility; từ chối giữ lịch sử; kết quả request khác trạng thái Shipment; Không sửa tracking/custody trực tiếp từ request |
| CUS-07-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | History còn nguyên; request hợp lệ có ID; không xóa custody hoặc tự đổi phí. |
| CUS-07-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | History còn nguyên; request hợp lệ có ID; không xóa custody hoặc tự đổi phí; không tạo thêm side effect khi chỉ đọc. |
| CUS-07-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Wrong owner | Từ chối xem/tạo yêu cầu |
| CUS-07-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Cancel sau acceptance | Chỉ xử lý theo policy, không hủy tùy tiện |
| CUS-07-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Request trùng | Không duplicate operation |
| CUS-07-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Client sửa COD trực tiếp | Không thay nghĩa vụ |

**Toàn bộ negative coverage gốc cần bảo toàn:** Wrong owner, cancel sau acceptance, request trùng, attempt thay COD tùy ý; backend từ chối hoặc mở đúng request.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Sai owner không yêu cầu được.
- [ ] Hủy không xóa custody.
- [ ] Request sau acceptance không tự đổi trạng thái hoặc giá.
- [ ] History còn nguyên; request hợp lệ có ID; không xóa custody hoặc tự đổi phí.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cus-07).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> OPS-11/CUR-07 xử lý thực tế; không dùng status request để giả vận chuyển hoàn.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
