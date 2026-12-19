# [OPS-12] Walk-in Counter và Partner Workspace

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-12` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★☆☆ |
| Mức độ ưu tiên | P2 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-12) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-12` |
| Portal / menu | Operations / Station Counter; Partner / Intake |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-03](../02-hoang/OPS-03.md), [OPS-01](../02-hoang/OPS-01.md), [PRC-02.a](../03-nam/PRC-02.md) |
| Đầu ra được dùng bởi | Nghiệm thu milestone tương ứng |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §23, §35 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

<a id="release-v1"></a>
### [Phạm vi v1.0](../README.md#release-v1) · REDUCED_SCOPE

Giữ J3 tại Station với Staff được phép, xác minh liên hệ và đồng ý, báo giá,
assisted Booking, chứng từ thu đủ cước mô phỏng được xác minh trước Intake,
nhãn, receipt và custody. Giữ Network, mã Partner, implementation và kiểm từ chối sai
Partner hoặc site. Hoãn Workspace Partner dương trừ yêu cầu học thuật bắt buộc.

Các tiêu chí bên dưới giữ đầy đủ backlog. Áp dụng Full DoD cho phần giữ lại.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện walk-in counter và partner workspace trong phạm vi Operations / Station Counter; Partner / Intake. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-03](../02-hoang/OPS-03.md), [OPS-01](../02-hoang/OPS-01.md), [PRC-02](../03-nam/PRC-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Station Clerk, Partner Operator, Guest.

**Không thuộc phạm vi / tránh dư thừa:** Không bắt Guest tạo tài khoản nếu policy không yêu cầu; không cấp Merchant ngầm. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** Không có legacy ID trực tiếp; theo canonical spec tại mục7, không suy diễn DONE.

## 3. Business workflow & rules

1. Tạo counter transaction theo policy từ thông tin khách đã xác minh.
2. Dùng Quote/Booking chính thức, in nhãn và nhận hàng.
3. Cấp Partner scope tại điểm, bàn giao vào mạng lưới.
4. Cung cấp dữ liệu đối chiếu phí cho Finance.

**Ràng buộc hành vi:** Validate thông tin và quote thật; label từ booking; partner không xem ngoài site.

**Data invariants:** Counter transaction link booking/receipt, partner grant/site, fee reference; reuse shipment/parcel, FK, unique operation; không tạo customer role ngầm.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Operations / Station Counter; Partner / Intake. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-12 — Gửi hàng tại quầy](../wireframes/OPS-12.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Counter form nhập sender/recipient, kiện, quote và consent theo policy; nhãn/receipt, partner scoped list, handoff; không mặc định Guest có tài khoản hoặc Merchant quyền.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Gửi hàng tại quầy | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Partner workspace: danh sách scoped, handoff; Station receipt |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Validate thông tin và quote thật; label từ booking; partner không xem ngoài site |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Người gửi / nhận | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Thông tin kiện | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Dịch vụ / tuyến | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Quote và consent theo policy | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận tạo đơn | CTA chính | Validate thông tin và quote thật; label từ booking; partner không xem ngoài site |
| In nhãn | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không bắt Guest tạo tài khoản nếu policy không yêu cầu; không cấp Merchant ngầm. Mọi biến thể phải giữ được thao tác chính và điều kiện: Validate thông tin và quote thật; label từ booking; partner không xem ngoài site. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST counter quote/booking qua service chính thức, accept/handoff qua OPS-03/02; validate identity theo policy, partner site/contract, idempotency; finance refs.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Validate thông tin và quote thật; label từ booking; partner không xem ngoài site |
| Transaction / retry | Counter transaction link booking/receipt, partner grant/site, fee reference; reuse shipment/parcel, FK, unique operation; không tạo customer role ngầm. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Counter transaction link booking/receipt, partner grant/site, fee reference; reuse shipment/parcel, FK, unique operation; không tạo customer role ngầm.

**Tiêu chí read-back riêng:** Booking/receipt/custody có nguồn thật; phí đúng contract, không duplicate và audit actor.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

**16/12 · SOURCE/TEST** trên develop `5f528ba8`. [Chính sách J3 của lô đầu](https://github.com/phamquoainam/logistics-capstone-project/pull/222#issuecomment-7760345468) giới hạn hàng thường non-COD. Nhân viên xác minh trực tiếp thông tin liên hệ, ghi nhận đồng ý, không lưu ảnh giấy tờ và không tạo tài khoản Guest. Partner phải có liên kết hiện hành đúng tổ chức, điểm và trạm.

[CounterIntakeWorkflow.review](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CounterIntakeWorkflow.java) gọi [CounterIntakeReview.check](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/CounterIntakeReview.java) qua API Java của Dispatch. Sau khi kiểm tra nhân viên, trạm, điểm Partner, liên hệ và sự đồng ý, Workflow đối chiếu [ba nguồn của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/224) trong cùng giao dịch. Nguồn phải kiểm tra lại quyền ở mỗi lần đọc. Dispatch kiểm tập kiện trong cùng lần đối chiếu và từ chối dùng lại callback đã đóng.

Đầu vào gồm phạm vi hiện hành và giao dịch quầy đã xác minh, Quote đã dùng cho Booking, tập kiện thực tế và biên nhận tiền mặt mô phỏng đã cam kết. Kết quả chỉ biểu thị chứng từ khớp hoặc lý do dừng. Khi chưa rõ kết quả thu cước, phải đối soát biên nhận theo khóa gốc trước khi tiếp tục. Không tự thu lại. Quyền không hợp lệ phải dừng trước khi đọc chứng từ.

Khi có ánh xạ thực và thẩm quyền, dùng ca [Partner trong Demo Pack V2](https://github.com/phamquoainam/logistics-capstone-project/blob/a1c091955d6195ec653c1fb0a9db6a4bc6112913/scripts/dev/demo/extended/workflows.json) cho U01/N01. Đối chiếu `agent-vt` tại `VT-P` thuộc `PARTNER-VT`, bàn giao đúng `VT-1`. Với `agent-sg`, từ chối cả đọc lẫn ghi tại `VT-P`. Thử mất quyền khi đang tra biên nhận, không trả kết quả cũ. Alias và mã điểm chỉ để chọn kịch bản, không thay cho ID hay quyền thật.

Phần ghép đã có ở tầng Java. Chưa có triển khai nguồn PostgreSQL cho giao dịch quầy, endpoint HTTP, thay đổi IAM hay DB. [Nam giữ nguồn Pricing, Orders và Finance](https://github.com/phamquoainam/logistics-capstone-project/pull/222#issuecomment-7760259901). Còn thiếu nguồn liên kết Partner, quyền giao dịch quầy, đối chiếu phí, ghi giao dịch, bàn giao và nghiệm thu thật. Không dùng Cargo của Personal hoặc Business làm giao dịch khách vãng lai.

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Counter booking adapter
- partner scope
- receipt

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/011-station-intake-walkin-custody/spec.md) · [spec.md](../../../specs/024-partner-franchise-station-ops/spec.md); reuse: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [PilotHandling.java](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java). |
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
| OPS-12-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Guest test tại quầy, Clerk tạo quote/booking và in nhãn, tiếp nhận; Partner test chỉ truy cập site được giao, bàn giao mạng lưới. | Booking/receipt/custody có nguồn thật; phí đúng contract, không duplicate và audit actor. |
| OPS-12-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Validate thông tin và quote thật; label từ booking; partner không xem ngoài site; Không bắt Guest tạo tài khoản nếu policy không yêu cầu; không cấp Merchant ngầm |
| OPS-12-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Booking/receipt/custody có nguồn thật; phí đúng contract, không duplicate và audit actor. |
| OPS-12-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Booking/receipt/custody có nguồn thật; phí đúng contract, không duplicate và audit actor; không tạo thêm side effect khi chỉ đọc. |
| OPS-12-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Partner site khác | Không đọc/ghi ngoài scope |
| OPS-12-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thiếu xác minh/consent theo policy | Không tạo booking trái quy định |
| OPS-12-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Retry booking | Không duplicate |
| OPS-12-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Guest submit | Không tự cấp tài khoản/grant Merchant |

**Toàn bộ negative coverage gốc cần bảo toàn:** Partner site khác, thiếu xác minh, retry booking; không lộ PII hoặc tự mở rộng grant.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Không tạo identity giả.
- [ ] Partner sai site bị từ chối.
- [ ] Walk-in có receipt và custody thật.
- [ ] Booking/receipt/custody có nguồn thật; phí đúng contract, không duplicate và audit actor.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-12).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Guest online quick shipment là luồng khác, chưa tự enable; phí Partner phụ thuộc policy.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
