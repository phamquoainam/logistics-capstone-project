# [CUS-04] Nhãn vận chuyển, barcode và in danh sách kiện

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUS-04` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cus-04) (nguồn duy nhất) |
| Branch đề xuất | `feature/cus-04` |
| Portal / menu | Customer / Shipment Detail, Labels |
| Dependency tham chiếu (xem increment bên dưới) | [CUS-03](../03-nam/CUS-03.md) |
| Đầu ra được dùng bởi | [OPS-03](../02-hoang/OPS-03.md), [CUS-06](../03-nam/CUS-06.md), [MER-04](../03-nam/MER-04.md), [INT-01](../03-nam/INT-01.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §20–21, §14 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện nhãn vận chuyển, barcode và in danh sách kiện trong phạm vi Customer / Shipment Detail, Labels. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUS-03](../03-nam/CUS-03.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Retail Sender, Merchant Operator, Station Clerk.

**Không thuộc phạm vi / tránh dư thừa:** Không dùng mã demo làm barcode thật; không lộ nhãn owner khác. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

CUS-04.a — PDF/barcode đúng Parcel, preview/download/print; OPS-03 cần .a. .b — scan nhãn qua Station Intake tại M1. Không ép OPS-03 chờ consumer read-back.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S1-01](../TASK-MAPPING.md#a-s1-01)

## 3. Business workflow & rules

1. Tạo mã/nhãn riêng cho mỗi kiện theo contract hiện có.
2. Cho tải/in lại nhãn có kiểm soát.
3. Hiển thị exact set và hướng dẫn Drop-off.

**Ràng buộc hành vi:** Label ổn định theo parcel; nút retry khi render lỗi; scan thật đọc đúng ID.

**Data invariants:** Label reference/version nếu persist, barcode unique theo canonical parcel, FK shipment/parcel; no duplicate parcel on print; private document access.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Customer / Shipment Detail, Labels. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUS-04 — Nhãn vận chuyển](../wireframes/CUS-04.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Shipment Detail Labels có mã Shipment, danh sách Parcel, preview PDF/label, tải/in từng kiện hoặc set, hướng dẫn Drop-off; lỗi render rõ; không hiển thị nhãn của owner khác.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Nhãn vận chuyển | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Shipment detail: tải từng kiện hoặc cả set; lỗi render/download |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Label ổn định theo parcel; nút retry khi render lỗi; scan thật đọc đúng ID |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Mã Shipment | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Danh sách Parcel | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xem trước nhãn PDF / barcode | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Hướng dẫn Drop-off | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Tải nhãn | CTA chính | Label ổn định theo parcel; nút retry khi render lỗi; scan thật đọc đúng ID |
| In nhãn | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không dùng mã demo làm barcode thật; không lộ nhãn owner khác. Mọi biến thể phải giữ được thao tác chính và điều kiện: Label ổn định theo parcel; nút retry khi render lỗi; scan thật đọc đúng ID. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET authorized label per parcel/set; tạo hoặc render từ canonical parcel barcode, không tạo parcel khi reprint; kiểm scope và format, content-type và access; scan compatibility với OPS-03.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Label ổn định theo parcel; nút retry khi render lỗi; scan thật đọc đúng ID |
| Transaction / retry | Label reference/version nếu persist, barcode unique theo canonical parcel, FK shipment/parcel; no duplicate parcel on print; private document access. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Label reference/version nếu persist, barcode unique theo canonical parcel, FK shipment/parcel; no duplicate parcel on print; private document access.

**Tiêu chí read-back riêng:** Hai mã phân biệt, lookup đúng, số parcel không đổi, không public PII.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Label generator
- parcel read
- PDF/download UI

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/008-parcel-label-merchant-fulfillment/spec.md) · [spec.md](../../../specs/011-station-intake-walkin-custody/spec.md); reuse: [PilotLabelRenderer.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/PilotLabelRenderer.java) · [BusinessShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessShippingHttp.java) · [PilotLabelTests.java](../../../app/backend/src/test/java/com/elogistic/backend/orders/internal/infrastructure/PilotLabelTests.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [BusinessShippingHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessShippingHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có PDF/Code128 và Station scan evidence S1; cần đối chiếu list/print/reload và toàn bộ negative/runtime criteria.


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
| CUS-04-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo booking 2 kiện, preview/tải/in nhãn, quét mỗi barcode tại Station Intake, tải lại và so mã. | Hai mã phân biệt, lookup đúng, số parcel không đổi, không public PII. |
| CUS-04-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Label ổn định theo parcel; nút retry khi render lỗi; scan thật đọc đúng ID; Không dùng mã demo làm barcode thật; không lộ nhãn owner khác |
| CUS-04-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Hai mã phân biệt, lookup đúng, số parcel không đổi, không public PII. |
| CUS-04-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Hai mã phân biệt, lookup đúng, số parcel không đổi, không public PII; không tạo thêm side effect khi chỉ đọc. |
| CUS-04-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Wrong owner | Không lộ label |
| CUS-04-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Mã parcel không tồn tại | No-result/error theo contract |
| CUS-04-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | In lại nhãn | Barcode giữ nguyên, không thêm parcel |
| CUS-04-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Render lỗi | Thông báo retry, không tải PDF lỗi như thành công |

**Toàn bộ negative coverage gốc cần bảo toàn:** Wrong owner, mã không tồn tại, thử in lại và lỗi render; không tạo mã/kiện mới.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Mỗi Parcel có mã đúng.
- [x] Barcode đọc được tại OPS-03.
- [x] Wrong owner không tải nhãn.
- [x] In lại không tạo Parcel mới.
- [x] Hai mã phân biệt, lookup đúng, số parcel không đổi, không public PII.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cus-04).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.


Actual M1 acceptance03/12: existing product source `374c0c66f22094f646958e6027481da340780fd9` (tested8f tree-identical, all required CI PASS) now has genuine Personal and Business same-cohort UI/API/PG proof. Approved Business operator decision `NAM-M1-LOCAL-BUSINESS-FINANCE-20261203`, exact7 OWNER grants/one standard contract, manual two-Parcel Draft/Quote/Booking/replay/PDF/Code128/Station physical acceptance/receipt/custody/AT_STATION/reload/privacy PASS; UNPAID preserved. Booking initially had no custody; later authorized intake is retained as a separate genuine lifecycle event. Named expiry/revocation/race/rollback PG cases reused on identical product source. [Evidence and preserved partial-helper history](https://github.com/phamquoainam/logistics-capstone-project/pull/76#issuecomment-7353407914). Only metadata publication/CI remains pending on this task branch; no full Spec/Finance/M1 acceptance is inferred.

## 12. Common gotchas

> [!TIP]
> Không dùng mã mẫu cố định; không lộ dữ liệu ngoài phạm vi nhãn.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
