# [FIN-01] Nghĩa vụ cước và sổ giao dịch tài chính cơ bản

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `FIN-01` |
| Nhóm công việc | Customer, Commercial & Finance |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#fin-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/fin-01` |
| Portal / menu | Finance / Charges; Customer / Fee Summary |
| Dependency tham chiếu (xem increment bên dưới) | [IAM-01.a](../02-hoang/IAM-01.md) |
| Đầu ra được dùng bởi | [FIN-02](../03-nam/FIN-02.md), [FIN-06](../03-nam/FIN-06.md), [CUS-03](../03-nam/CUS-03.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §15, §20, §31, §43 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện nghĩa vụ cước và sổ giao dịch tài chính cơ bản trong phạm vi Finance / Charges; Customer / Fee Summary. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [IAM-01](../02-hoang/IAM-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Finance, Customer/Merchant, Booking service.

**Không thuộc phạm vi / tránh dư thừa:** Không hiện UNPAID là doanh thu; không có nút sửa số dư. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

FIN-01.a — obligation contract/service + PostgreSQL transaction tests; không cần CUS-03 full DONE. FIN-01.b — Charges UI + Booking read-back từ CUS-03; parent DONE sau cả hai. CUS-03 chỉ cần FIN-01.a đã tích hợp và contract tests PASS.

M0 assessment/acceptance01/12: reuse [Personal obligation port](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java), [Personal adapter](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcPilotObligations.java), [Business adapter](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java) and existing Booking consumers; no new engine, ledger/collection policy or Finance UI. Actual Compose `nam-m0-cus01` HTTPS15443/PG18: genuine registration/SMTP verification/login →2 parcels700g/1100g→Quote59000VND→Booking. Six scoped consumer cases PASS: canonical quote, reject client money, wrong owner denial, real UNPAID obligation, replay same outcome, scoped reload. Read-only SELECT by generated IDs confirms one obligation59000VND/UNPAID, one Shipment, two Parcels, one receipt, quote consumption and booking audit; zero foreign/PAID obligation. Existing PG18 positive Business, owner/TTL, same/different-key races and mandatory Finance/evidence rollback remain PASS on compatible source (see [PR74 evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/74)). No live SQL mutation or mocked producer used for the Compose cohort.

Postmerge FIN-01.a closure01/12 on actual develop `fafae52`: rebuilt healthy Compose; six genuine HTTPS consumer cases and scoped read-only PG assertions PASS again, correlation `0631259f-ad80-4f38-ad60-3feb70970ab6`. Required PR73 CI tested source tree identical to merge (`4ae8f144cb5a4014f3ca26d84e8384ccc50dbf39`);14 relevant Personal/Business transaction/ownership/TTL/race/rollback cases explicitly verified PASS in sanitized artifact15507905453. This closes the existing obligation contract/service/PG-test increment without new Finance source or fixtures substituting for the real consumer. Status publication pending PR75; parent and FIN-01.b remain incomplete.

FIN-01.a is Backend/consumer-only: new Charges UI is N/A here and remains FIN-01.b/M1; this does not waive API/DB/runtime/security or CI. No payment receipt, collection, PAID revenue, full ledger/Finance parent or M0 completion is claimed. Source required CI/normal merge/postmerge verification for .a is complete and tracked at the single [Task Directory](../README.md#fin-01); do not rebuild already functioning obligations.

03/12 Owner explicitly approved the bounded LOCAL/TEST FINANCE Staff purpose and FINANCE_CHARGES_READ, exact organization/site/resource/current-version/lease/revocation and same-transaction public owner callback. [Canonical scope](../../../specs/018-billing-ledger-fees-invoices/design.md#m1-finance-charges-admission-20261203), decision `NAM-M1-LOCAL-BUSINESS-FINANCE-20261203`; [Identity implementation handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/76#issuecomment-7353407914). The previous approval blocker is resolved. Hoang supplies the genuine Identity public port/provisioning/negative evidence; Nam owns Charges consumer/runtime integration. Producer implementation is still pending, so FIN-01.b/full M1 is not DONE. No approval repeat or administrative reviewer gate is required inside the accepted bounds.


Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

Finance/ledger/payment owner là Nam theo Member01/Member03 hiện hành; Triết cung cấp Courier UI/collection facts theo contract. Không chuyển quyền ghi Finance chỉ vì Task Pack cũ đặt file dưới thư mục Triết.

**Legacy scope:** [A-S1-03](../TASK-MAPPING.md#a-s1-03), [A-S7-02](../TASK-MAPPING.md#a-s7-02), [A-S7-03](../TASK-MAPPING.md#a-s7-03), [A-S7-06](../TASK-MAPPING.md#a-s7-06), [A-S8-03](../TASK-MAPPING.md#a-s8-03), [B-S1-02](../TASK-MAPPING.md#b-s1-02), [B-S7-01](../TASK-MAPPING.md#b-s7-01), [B-S7-02](../TASK-MAPPING.md#b-s7-02), [C-S7-01](../TASK-MAPPING.md#c-s7-01)

## 3. Business workflow & rules

1. Định nghĩa obligation/charge và contract ghi nhận từ Booking.
2. Dùng amount/currency/price snapshot bất biến.
3. Tách trạng thái UNPAID và receipt thanh toán.
4. Ghi giao dịch idempotent và truy xuất theo owner.

**Ràng buộc hành vi:** Read-only cho người xem; tạo nghĩa vụ qua Booking/service hợp lệ, không qua nút giả.

**Data invariants:** Obligation, price snapshot ref, ledger/transaction records theo model hiện có, currency và decimal chính xác; unique booking+charge type/operation; append-only điều chỉnh.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Finance / Charges; Customer / Fee Summary. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![FIN-01 — Nghĩa vụ cước](../wireframes/FIN-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Charges list/detail hiển thị mã Shipment, khoản phí, currency, trạng thái nghĩa vụ, payment receipt nếu có; Customer Fee Summary chỉ khoản của mình; filter status và kỳ, không hiển thị UNPAID là doanh thu.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Nghĩa vụ cước | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Charge detail: phí gốc, snapshot, receipt nếu có; Customer Fee Summary chỉ dữ liệu owner |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Read-only cho người xem; tạo nghĩa vụ qua Booking/service hợp lệ, không qua nút giả |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm Shipment | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Kỳ | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Shipment | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Loại phí | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Số tiền / tiền tệ | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Chi tiết | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Xem chi tiết | CTA / row action | Read-only cho người xem; tạo nghĩa vụ qua Booking/service hợp lệ, không qua nút giả |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không hiện UNPAID là doanh thu; không có nút sửa số dư. Mọi biến thể phải giữ được thao tác chính và điều kiện: Read-only cho người xem; tạo nghĩa vụ qua Booking/service hợp lệ, không qua nút giả. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** Command ghi obligation từ Booking snapshot, GET charge list/detail scoped; nếu có receipt dùng nguồn xác nhận thật, idempotency theo booking/charge type; không cho client tự đặt amount hoặc PAID.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Read-only cho người xem; tạo nghĩa vụ qua Booking/service hợp lệ, không qua nút giả |
| Transaction / retry | Obligation, price snapshot ref, ledger/transaction records theo model hiện có, currency và decimal chính xác; unique booking+charge type/operation; append-only điều chỉnh. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Obligation, price snapshot ref, ledger/transaction records theo model hiện có, currency và decimal chính xác; unique booking+charge type/operation; append-only điều chỉnh.

**Tiêu chí read-back riêng:** Một obligation đúng snapshot, UNPAID riêng, không có receipt/tiền đã thu giả; đối chiếu tổng bằng ledger.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Finance obligations
- ledger
- booking contract

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/018-billing-ledger-fees-invoices/spec.md); reuse: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Reuse Finance UNPAID obligations/readers; chưa chứng minh full ledger/collection/remittance/reconcile/settlement. Payment/COD/provider policy còn thiếu chỉ chặn increment liên quan; không giả PAID.

FIN-01.b consumer implementation03/12: [actual GET contract and source binding](../../../specs/018-billing-ledger-fees-invoices/design.md#m1-finance-charges-consumer-api), [closed owner OpenAPI](../../../contracts/openapi/finance-charges.yaml) on `feature/fin-01`, reusing Hoang's unchanged public port3cf. Finance owns [scoped reads](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/FinanceChargeReads.java); Orders owns [minimal Booking facts](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/BookingChargeFacts.java); workflow joins public ports and verifies actual Resource under genuine admission. Finance `/finance/charges` reuses existing Internal shell/Staff client with isolated FINANCE session, strict me/Realm/scopes, list/detail/filter/keyset paging/reload and private-data clearing after denial. This source does not replace the unfinished genuine Identity implementation or prove runtime readiness. No Nam migration/DB privilege/payment mutation. Follow Task Directory for IN_PROGRESS and remaining producer/consumer acceptance; isolated reader/transport/UI tests are not full DoD.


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
| FIN-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo nghĩa vụ bằng luồng Booking CUS-03 khi tích hợp; với test cô lập dùng contract test; mở Charges và Customer detail, refresh. | Một obligation đúng snapshot, UNPAID riêng, không có receipt/tiền đã thu giả; đối chiếu tổng bằng ledger. |
| FIN-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Read-only cho người xem; tạo nghĩa vụ qua Booking/service hợp lệ, không qua nút giả; Không hiện UNPAID là doanh thu; không có nút sửa số dư |
| FIN-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Một obligation đúng snapshot, UNPAID riêng, không có receipt/tiền đã thu giả; đối chiếu tổng bằng ledger. |
| FIN-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Một obligation đúng snapshot, UNPAID riêng, không có receipt/tiền đã thu giả; đối chiếu tổng bằng ledger; không tạo thêm side effect khi chỉ đọc. |
| FIN-01-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Retry tạo nghĩa vụ cùng operation | Một obligation theo idempotency contract |
| FIN-01-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Sửa số tiền ở client | Không chấp nhận giá ngoài snapshot |
| FIN-01-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Truy cập phí của org khác | Không lộ dữ liệu |
| FIN-01-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Nghĩa vụ UNPAID | Không ghi nhận paid/revenue |
| FIN-01-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Transaction thất bại | Không để dữ liệu tài chính dở |

**Toàn bộ negative coverage gốc cần bảo toàn:** Retry Booking, sai merchant, gửi amount khác hoặc trạng thái PAID không proof; từ chối.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Cùng booking chỉ tạo một nghĩa vụ.
- [ ] UNPAID không được tính là tiền đã thu.
- [ ] Truy cập sai Merchant bị từ chối.
- [ ] Một obligation đúng snapshot, UNPAID riêng, không có receipt/tiền đã thu giả; đối chiếu tổng bằng ledger.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#fin-01).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

03/12 genuine integrated continuation: [Task Directory evidence](../README.md#m1-nam-finance-genuine-20261203)
and [producer PR93 consumer receipt](https://github.com/phamquoainam/logistics-capstone-project/pull/93#issuecomment-7364797814)
bind actual develop208/native Finance activation, exact two original obligation grants,
Charges UI/API/current-scope/revoke and PostgreSQL preservation. Both original
Personal/Business snapshots remain UNPAID; actor/grants/sessions were cleaned up.
Earlier pending-producer statements above are historical and superseded by merged
PR93/94. All5 exact208 checks and independently verified PG1528PASS/5allowedskips now close the assigned .b gate; final metadata publication remains at the single Task Directory. Parent full scope is not inferred DONE;
this does not enable payment, full ledger, COD, credit, settlement or Production.

## 12. Common gotchas

> [!TIP]
> Chốt contract với CUS-03 trước; CUS-03 gọi nguồn Finance thật, không dựng ledger riêng.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
