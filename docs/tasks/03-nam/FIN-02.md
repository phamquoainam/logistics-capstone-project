# [FIN-02] Thu COD và xác nhận bằng chứng thanh toán

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `FIN-02` |
| Nhóm công việc | Customer, Commercial & Finance |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#fin-02) (nguồn duy nhất) |
| Branch đề xuất | `feature/fin-02` |
| Portal / menu | Courier Mobile / COD; Finance / Collection |
| Dependency tham chiếu (xem increment bên dưới) | [FIN-01.a](../03-nam/FIN-01.md), [CUR-04](../01-triet/CUR-04.md), [CUS-03](../03-nam/CUS-03.md) |
| Đầu ra được dùng bởi | [FIN-03](../03-nam/FIN-03.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §30.1, §43 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện thu cod và xác nhận bằng chứng thanh toán trong phạm vi Courier Mobile / COD; Finance / Collection. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [FIN-01](../03-nam/FIN-01.md), [CUR-04](../01-triet/CUR-04.md), [CUS-03](../03-nam/CUS-03.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Delivery Courier, Recipient test, Finance.

**Không thuộc phạm vi / tránh dư thừa:** Không dùng ô sửa COD gốc; không báo settled. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

Finance/ledger/payment owner là Nam theo Member01/Member03 hiện hành; Triết cung cấp Courier UI/collection facts theo contract. Không chuyển quyền ghi Finance chỉ vì Task Pack cũ đặt file dưới thư mục Triết.

**Legacy scope:** [A-S7-03](../TASK-MAPPING.md#a-s7-03), [A-S8-03](../TASK-MAPPING.md#a-s8-03), [C-S7-02](../TASK-MAPPING.md#c-s7-02)

## 3. Business workflow & rules

1. Mở rộng Booking/Delivery theo chính sách COD đã thống nhất.
2. Đọc số phải thu bất biến từ server.
3. Ghi bằng chứng thu tiền và nghĩa vụ Courier, liên kết attempt/POD.
4. Hiển thị số tiền và lỗi mismatch.

**Ràng buộc hành vi:** Chỉ thu đúng actor và amount/policy; mismatch bị chặn; retry không thu hai lần.

**Data invariants:** COD obligation/collection, attempt/POD reference, amount/currency, proof, courier, time; unique collection theo obligation/operation; transaction theo policy.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Courier Mobile / COD; Finance / Collection. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![FIN-02 — Thu COD](../wireframes/FIN-02.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Delivery detail có COD amount chỉ đọc, currency, phương thức theo policy, confirm collection và proof; Finance Collection có list/detail và trạng thái; lỗi mismatch rõ ràng.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Thu COD | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Finance: collection list/detail, receipt và trạng thái thực |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ thu đúng actor và amount/policy; mismatch bị chặn; retry không thu hai lần |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Nhiệm vụ / Shipment | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Số COD phải thu (chỉ đọc) | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Phương thức được phép | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Bằng chứng | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận đã thu | CTA chính | Chỉ thu đúng actor và amount/policy; mismatch bị chặn; retry không thu hai lần |
| Báo không thu được | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không dùng ô sửa COD gốc; không báo settled. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ thu đúng actor và amount/policy; mismatch bị chặn; retry không thu hai lần. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET expected COD từ snapshot; POST collection với attempt, amount, proof và idempotency; xác thực assignment, exact amount và policy; phối hợp completion COD với CUR-04, DELIVERED không tự tạo collection.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ thu đúng actor và amount/policy; mismatch bị chặn; retry không thu hai lần |
| Transaction / retry | COD obligation/collection, attempt/POD reference, amount/currency, proof, courier, time; unique collection theo obligation/operation; transaction theo policy. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

COD obligation/collection, attempt/POD reference, amount/currency, proof, courier, time; unique collection theo obligation/operation; transaction theo policy.

**Tiêu chí read-back riêng:** Collection duy nhất, số phải nộp Courier đúng; chưa có cashier remittance hoặc settlement tự động.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- COD collection
- delivery integration
- ledger

| Mục | Actual repository binding |
|---|---|
| Business COD LOCAL/TEST | [Quy tắc thu một lần](../../../specs/017-cod-collection-cashier-remittance/spec.md#thu-hộ-business-bằng-tiền-mặt-mô-phỏng) · [CourierCodCollections](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/CourierCodCollections.java) · [đối chiếu](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CodCollectionCheck.java). Cần nguồn nghĩa vụ COD, lần giao chung, từng POD và giao dịch thu. Chưa có API, quyền ghi hay provider. |
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/017-cod-collection-cashier-remittance/spec.md); reuse: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Reuse Finance UNPAID obligations/readers; chưa chứng minh full ledger/collection/remittance/reconcile/settlement. Payment/COD/provider policy còn thiếu chỉ chặn increment liên quan; không giả PAID.


### Ranh giới đọc và xác nhận thu hộ cho Courier

Trên develop 8542efc8, `finance.pilot_shipping_obligation` và hai port ở trên
chỉ có cước vận chuyển. Không lấy cước, khai giá, tổng từ thiết bị hay bằng chứng
giao thành số COD. Theo [BR-16](../../domain/business-rules.md) và
[state machine 5](../../domain/state-machines.md), Finance sở hữu nghĩa vụ COD
theo vận đơn. Bước nộp quỹ, xác nhận, đối soát và chi trả có chứng từ riêng.

[CourierCodCollections](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/CourierCodCollections.java) và [CodCollectionCheck](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CodCollectionCheck.java) phục vụ BC-075/225, chưa có HTTP hoặc quyền runtime. Workflow
phải xác minh lại Courier, đúng trạm, phân công hiện hành, tập kiện, custody sau
xuất và quyền với vận đơn trên cùng giao dịch. Chỉ chiếu cho ứng dụng số tiền
bất biến, tiền tệ, phiên bản nghĩa vụ và phương thức được phép sau khi có
quyết định disclosure. Không cho sửa số COD gốc. [Chính sách hiện hành](../../../specs/017-cod-collection-cashier-remittance/spec.md#thu-hộ-business-bằng-tiền-mặt-mô-phỏng)
áp dụng cho Business Drop-off mới. Chỉ thu tiền mặt mô phỏng một lần khi cùng
Courier giao đủ kiện trong cùng lần giao, có POD từng kiện và xác nhận tiền riêng.
Chưa có quyền kỹ thuật triển khai nguồn ghi, cấp quyền hoặc mở phiên.

| Fixture trước khi triển khai | Kết quả cần kiểm khi có thẩm quyền ghi |
|---|---|
| Nghĩa vụ có phiên bản, đúng phân công, phương thức, số tiền và chứng từ thu riêng, POD đúng lần giao | Một khoản thu và nghĩa vụ nộp của Courier trong cùng giao dịch với kết quả giao, POD và Tracking. Không tự nộp, đối soát hoặc chi trả |
| Cùng khóa, cùng ràng buộc sau xác minh lại quyền | Trả đúng biên nhận gốc kể cả sau mất phản hồi. Không ghi thêm |
| Cùng khóa khác nội dung hoặc khác khóa trên khoản đã thu | Conflict hoặc đã thu. Không tạo khoản thu thứ hai |
| Sai Courier, bị thu hồi quyền, phiên bản cũ, thiếu nguồn, thiếu chứng từ hoặc chỉ có POD | Từ chối. Không ghi tiền hay hoàn tất giao COD |
| Hai lệnh đồng thời hoặc lỗi trước commit | Khóa và unique theo nghĩa vụ, một kết quả. Rollback cả giao dịch khi lỗi |

Xem [ranh giới transaction](../../architecture/transactions-events.md).
Chỉ dùng fixture để kiểm tra hợp đồng. Chưa có nguồn xác nhận đã thu, chưa cấp
quyền kích hoạt COD và không đổi luồng non-COD.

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
| FIN-02-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo shipment COD bằng sandbox, nhận nhiệm vụ, thao tác thu tiền giả lập được phép trong app, hoàn tất proof; Finance xem collection và Customer tracking. | Collection duy nhất, số phải nộp Courier đúng; chưa có cashier remittance hoặc settlement tự động. |
| FIN-02-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ thu đúng actor và amount/policy; mismatch bị chặn; retry không thu hai lần; Không dùng ô sửa COD gốc; không báo settled |
| FIN-02-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Collection duy nhất, số phải nộp Courier đúng; chưa có cashier remittance hoặc settlement tự động. |
| FIN-02-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Collection duy nhất, số phải nộp Courier đúng; chưa có cashier remittance hoặc settlement tự động; không tạo thêm side effect khi chỉ đọc. |
| FIN-02-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Nhập số tiền khác COD obligation | Không ghi collection trái policy |
| FIN-02-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Courier khác assignment | Từ chối |
| FIN-02-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Delivered nhưng thiếu proof thu | Không ghi COD collected |
| FIN-02-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Retry confirm | Không nhân đôi khoản thu |

**Toàn bộ negative coverage gốc cần bảo toàn:** Số tiền sai, replay, Courier khác hoặc delivered không proof thu; không tạo khoản đã thu.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Không thu số khác số đã chốt.
- [ ] Không đánh dấu thu tiền chỉ vì DELIVERED.
- [ ] Retry không tạo collection trùng.
- [ ] Collection duy nhất, số phải nộp Courier đúng; chưa có cashier remittance hoặc settlement tự động.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#fin-02).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Chỉ dùng tiền/test provider trong đồ án; không thu tiền thật hoặc giả settlement.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
