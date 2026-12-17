# [OPS-11] Return Logistics, hold/release và xử lý ngoại lệ mạng lưới

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-11` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-11) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-11` |
| Portal / menu | Operations / Returns, Holds, Exceptions |
| Dependency tham chiếu (xem increment bên dưới) | [CUR-07](../01-triet/CUR-07.md), [OPS-02.a](../02-hoang/OPS-02.md) |
| Đầu ra được dùng bởi | Nghiệm thu milestone tương ứng |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §28–29, §36 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện return logistics, hold/release và xử lý ngoại lệ mạng lưới trong phạm vi Operations / Returns, Holds, Exceptions. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUR-07](../01-triet/CUR-07.md), [OPS-02](../02-hoang/OPS-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Station/Hub manager, Dispatcher, Sender/Merchant, Finance.

**Không thuộc phạm vi / tránh dư thừa:** Không đổi ngược shipment status để giả hoàn; không sửa tiền trực tiếp. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S6-01](../TASK-MAPPING.md#b-s6-01), [B-S6-02](../TASK-MAPPING.md#b-s6-02), [B-S6-03](../TASK-MAPPING.md#b-s6-03), [B-S6-04](../TASK-MAPPING.md#b-s6-04), [B-S8-02](../TASK-MAPPING.md#b-s8-02), [C-S6-03](../TASK-MAPPING.md#c-s6-03)

## 3. Business workflow & rules

1. Tạo reverse flow liên kết Shipment gốc theo quyết định hợp lệ.
2. Nhận kiện chưa giao và lập chuyển ngược.
3. Xử lý hold/release theo policy.
4. Bàn giao Sender/Merchant và phát receipt.
5. Phối hợp Finance xử lý nghĩa vụ.

**Ràng buộc hành vi:** Return theo quyết định/policy; hold chỉ role đúng; receipt thật mới đóng hoàn.

**Data invariants:** Return flow, reverse shipment/route refs, hold case, return receipt, custody events; FK shipment gốc, unique active flow theo policy; history bất biến.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Returns, Holds, Exceptions. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-11 — Hoàn hàng & ngoại lệ](../wireframes/OPS-11.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Returns list/detail có shipment gốc, reason, quyết định, reverse route, holder và fee status; Hold/Release form theo quyền; scan nhận kiện hoàn, receipt người gửi, timeline riêng.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Hoàn hàng & ngoại lệ | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Detail: reverse route, fee status, hold/release theo quyền, receipt sender và timeline |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Return theo quyết định/policy; hold chỉ role đúng; receipt thật mới đóng hoàn |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm Shipment | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Loại case | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Case | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Shipment gốc | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Lý do | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Holder | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Xem hồ sơ | CTA / row action | Return theo quyết định/policy; hold chỉ role đúng; receipt thật mới đóng hoàn |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không đổi ngược shipment status để giả hoàn; không sửa tiền trực tiếp. Mọi biến thể phải giữ được thao tác chính và điều kiện: Return theo quyết định/policy; hold chỉ role đúng; receipt thật mới đóng hoàn. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST return authorization/plan/handoff/complete và hold/release theo policy; kiểm failed attempt/decision, holder, reason, actor; dùng custody chung, phát finance obligation event đúng policy.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Return theo quyết định/policy; hold chỉ role đúng; receipt thật mới đóng hoàn |
| Transaction / retry | Return flow, reverse shipment/route refs, hold case, return receipt, custody events; FK shipment gốc, unique active flow theo policy; history bất biến. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Return flow, reverse shipment/route refs, hold case, return receipt, custody events; FK shipment gốc, unique active flow theo policy; history bất biến.

**Tiêu chí read-back riêng:** Reverse history và holder đúng, original shipment không bị xóa; phí/COD xử lý theo nguồn Finance.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Trong BC-077, [StationHandbackReview.inspectScan](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/StationHandbackReview.java) kiểm tra yêu cầu hiện hành, xác nhận của Courier, lần giao thất bại và người giữ trước khi đối chiếu nhãn. Chỉ đối chiếu một kiện thuộc tập chỉ định và chưa được quét. Kết quả `SCAN_CANDIDATE` chưa ghi quét, chưa đủ điều kiện cấp biên nhận. Chỉ `confirm` kiểm lại toàn bộ tập quét đã lưu để nhận hàng.

[Orders đã bàn giao phép so khớp nhãn](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7765876992). `inspectScan` đối chiếu nguyên mã trên nhãn trong giao dịch hiện hành. Với lượt quét đã lưu, kiểm lại SHA-256 của chuỗi UTF-8 gốc dưới dạng 64 ký tự hex thường. Khi ghi nhận trả, tất cả lượt quét phải qua kiểm tra này trước khi lập biên nhận. Gửi lại đúng lệnh đã hoàn tất chỉ đọc biên nhận gốc sau kiểm quyền.

[StationHandbackScans.register](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/StationHandbackScans.java) dùng lại bước kiểm nhãn trên. Chỉ ghi khi khóa lệnh đã được xác minh chưa dùng. Trong cùng giao dịch, khóa cả tập quét trước đó, lấy thời điểm từ lần đọc đã khóa, ghi dấu băm và đối chiếu bản ghi đọc lại. Chỉ trả mã lượt quét sau commit. Gửi lại cùng khóa phải khớp nhân viên, trạm và phiên bản, yêu cầu, xác nhận Courier, kiện và nhãn gốc. Quyền hiện tại vẫn bắt buộc. Khóa chưa rõ trạng thái hoặc thiếu lịch sử phải dừng. Lượt quét chưa chuyển người giữ kiện.

Bộ kiểm thử riêng dùng mã sinh nhãn và view Orders tại [822640d1](https://github.com/phamquoainam/logistics-capstone-project/commit/822640d195e963f844cb3c59aace508334befa95). Đã kiểm nhãn sai kiện, quyền bị từ chối, gửi lại và đọc lại dấu băm. Kho kiểm thử trong bộ nhớ chưa chứng minh khóa đồng thời, rollback hay lưu bền trên PostgreSQL.

Trạm chưa giữ kiện nên không dùng tra cứu tồn kho để xác minh. Nguồn chỉ định phải ràng buộc đúng nhân viên có quyền xác nhận, yêu cầu, phiên bản trạm và giao dịch. Quyền đọc của Courier không cho phép đối chiếu nhãn. Chưa có nguồn chỉ định đã lưu và giao dịch ghi nhận trả thật.

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Return lifecycle
- network holds
- custody

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/016-returns-reverse-logistics/spec.md); reuse: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Station/Orders ports là reuse points, không phải implementation task này. S2/S3/Return/Partner source và genuine producer phải được xác minh trước runtime acceptance.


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
| OPS-11-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo failed attempt CUR-07, quyết định hoàn theo test policy, nhận lại và chuyển ngược qua màn Operations, xác nhận người gửi nhận hoàn. | Reverse history và holder đúng, original shipment không bị xóa; phí/COD xử lý theo nguồn Finance. |
| OPS-11-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Return theo quyết định/policy; hold chỉ role đúng; receipt thật mới đóng hoàn; Không đổi ngược shipment status để giả hoàn; không sửa tiền trực tiếp |
| OPS-11-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Reverse history và holder đúng, original shipment không bị xóa; phí/COD xử lý theo nguồn Finance. |
| OPS-11-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Reverse history và holder đúng, original shipment không bị xóa; phí/COD xử lý theo nguồn Finance; không tạo thêm side effect khi chỉ đọc. |
| OPS-11-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Không có quyết định hoàn hợp lệ | Không tạo return movement trái policy |
| OPS-11-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Release trái quyền | Không bỏ hold |
| OPS-11-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thiếu receipt người gửi | Không RETURNED |
| OPS-11-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Return có COD chưa xử lý | Không tự hoàn tiền |

**Toàn bộ negative coverage gốc cần bảo toàn:** Không có quyết định, release trái quyền, thiếu receipt, retry; không RETURNED giả hoặc tự hoàn tiền.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Không rollback status để giả Return.
- [ ] Hold chặn dispatch.
- [ ] Chỉ đóng return khi có nhận hoàn thật.
- [ ] Reverse history và holder đúng, original shipment không bị xóa; phí/COD xử lý theo nguồn Finance.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-11).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

### Đối chiếu trạm và giao hoàn

Khi Orders yêu cầu trả trạm, gọi [HandbackStations.with](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/HandbackStations.java) trong giao dịch đã kiểm quyền, trước khi khóa người giữ. Triết cung cấp `Assignments` từ phân công hiệu lực và chứng cứ từng kiện theo [BC-077](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7794756610). Trong callback, chuyển proof cho Orders để chỉ định trạm. [JdbcHandbackStations](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcHandbackStations.java) kiểm cùng Station và phiên bản, trạng thái hoạt động, SITE_READ và LINEHAUL_RECEIVING tại thời điểm kiểm và trước commit. Mỗi bên giữ kiểm tra riêng đến commit. Không lấy trạm từ lần xuất hoặc từ client.

[ReturnHandoverReview](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/ReturnHandoverReview.java) chỉ dùng sau quyết định hoàn thật theo [T14](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7794607155). Đối chiếu Booking, điểm gốc, người nhận, tập kiện, hai nguồn bằng chứng giữ kiện và từng điều kiện chặn. Thiếu nguồn thì dừng. Bước này không chuyển custody, đóng Return, cộng tồn WMS hoặc thay biên nhận.

## 12. Common gotchas

> [!TIP]
> Không tự đặt phí hoàn hoặc bồi thường chưa có chính sách.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
