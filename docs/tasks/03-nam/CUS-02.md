# [CUS-02] Hồ sơ cá nhân và sổ địa chỉ

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUS-02` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cus-02) (nguồn duy nhất) |
| Branch đề xuất | `feature/cus-02` |
| Portal / menu | Customer / Profile, Address Book |
| Dependency tham chiếu (xem increment bên dưới) | [CUS-01](../03-nam/CUS-01.md) |
| Đầu ra được dùng bởi | Nghiệm thu milestone tương ứng |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §8 R02, §16 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện hồ sơ cá nhân và sổ địa chỉ trong phạm vi Customer / Profile, Address Book. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUS-01](../03-nam/CUS-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Retail Sender.

**Không thuộc phạm vi / tránh dư thừa:** Không thêm profile completeness score; không thay booking cũ khi sửa địa chỉ. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Booking sử dụng địa chỉ và snapshot cũ kiểm thêm nếu CUS-03 sẵn sàng; không cần chờ để nghiệm thu Address Book.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** Không có legacy ID trực tiếp; theo canonical spec tại mục7, không suy diễn DONE.

## 3. Business workflow & rules

1. CRUD địa chỉ thuộc owner, đặt mặc định và validate.
2. Cập nhật hồ sơ theo chính sách xác minh.
3. Cho Booking tái sử dụng địa chỉ nhưng giữ snapshot riêng.

**Ràng buộc hành vi:** Validate từng trường; confirm xóa; mặc định duy nhất theo policy; giữ snapshot đơn cũ.

**Data invariants:** Profile và Address thuộc account, unique default theo scope nếu policy, FK owner; booking address snapshot immutable; không xóa lịch sử booking.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Customer / Profile, Address Book. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUS-02 — Hồ sơ và sổ địa chỉ](../wireframes/CUS-02.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Profile có thông tin cá nhân, lưu và lỗi từng field; Address Book dạng cards/list, add/edit/delete/default, empty state; Booking address selector dùng lại địa chỉ; xác nhận trước xóa.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Hồ sơ và sổ địa chỉ | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Address Book: list/card gọn, add/edit/delete/default; Booking selector dùng lại |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Validate từng trường; confirm xóa; mặc định duy nhất theo policy; giữ snapshot đơn cũ |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tên / liên hệ | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Địa chỉ đã lưu | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Địa chỉ mặc định | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Lưu thay đổi | CTA chính | Validate từng trường; confirm xóa; mặc định duy nhất theo policy; giữ snapshot đơn cũ |
| Thêm địa chỉ | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không thêm profile completeness score; không thay booking cũ khi sửa địa chỉ. Mọi biến thể phải giữ được thao tác chính và điều kiện: Validate từng trường; confirm xóa; mặc định duy nhất theo policy; giữ snapshot đơn cũ. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET/PATCH profile, CRUD addresses và set default; kiểm owner, validate address/contact, xác minh thay đổi nhạy cảm theo IAM; Booking copy snapshot không live reference.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Validate từng trường; confirm xóa; mặc định duy nhất theo policy; giữ snapshot đơn cũ |
| Transaction / retry | Profile và Address thuộc account, unique default theo scope nếu policy, FK owner; booking address snapshot immutable; không xóa lịch sử booking. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Profile và Address thuộc account, unique default theo scope nếu policy, FK owner; booking address snapshot immutable; không xóa lịch sử booking.

**Tiêu chí read-back riêng:** Address thuộc đúng owner, default nhất quán, booking snapshot không bị sửa.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Customer profile
- address book
- web forms

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `3c164686e2704ab13b1dc4001f101c4927b2676c` (actual develop assessed 09/12/2026); canonical: [spec.md](../../../specs/003-sender-merchant-onboarding/spec.md) · [spec.md](../../../specs/004-address-coverage-service-catalog/spec.md); reuse: [PersonalAddressHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PersonalAddressHttp.java) · [CustomerProfileHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CustomerProfileHttp.java) · [JdbcPersonalAddressStore.java](../../../app/backend/src/main/java/com/elogistic/backend/merchant/internal/infrastructure/JdbcPersonalAddressStore.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [PersonalAddressHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PersonalAddressHttp.java) · [CustomerProfileHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CustomerProfileHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Assessment 09/12/2026 reuses existing self Profile `GET/PUT /api/v1/customer/profile` at `/personal/profile` and Address CRUD/archive/receipts at `/personal/addresses`; accepted [Address contract](../../implementation/personal-address-book-contract.md), BC-135/136, V11/V18 and current Customer admission remain unchanged. There is no new business API/schema/permission or provider in this work. Existing [browser/PG evidence](../../implementation/action-address-review.md) proves a bounded subset; it does not establish full current Task DoD.

The existing real HTTPS/PG browser Booking journey is extended to edit and archive its actual sender Address **after** Booking, compare newly fetched complete Shipment/Quote/Parcel/UNPAID responses, and verify the immutable booked address in PG. Seventeen Profile/Address PG regressions are verified, and the corrected browser parent PASSes all20 real browser cases in143.746s; post-Booking edit/archive and exact PG assertions PASS. Combined evidence `5999c1ffe89b67bfde7d608d2c935d859390f674c5d79db78f4933aa67fe7d94` reuses unchanged1504 source inputs; it is not one newly executed18-case run. Excess full-document navigation reproduced actual refresh HTTP429, so the added hops use existing SPA menu/links while original reload tests, server limits and all assertions stay unchanged. See [current scoped verification](../../quality/traceability.md#cus-02-booked-address-snapshot-verification--2026-12-09). Subsequent complete Task acceptance uses genuine own Compose Profile/Address/UI/HTTPS/PG and compatible same-Booking snapshot evidence. PR143 passed all six exact-head checks, merged normally into develop `4d3c7a0e`, and genuine same-two-Customer postmerge verification passed. See [full measured evidence](../../quality/traceability.md#cus-02-full-task-acceptance--2026-12-09); full M5 integrated scope remains separate.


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
| CUS-02-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Login, mở Profile và Address Book, thêm hai địa chỉ, đặt mặc định, tạo Booking, sửa địa chỉ sau đó; mở lại đơn cũ. | Address thuộc đúng owner, default nhất quán, booking snapshot không bị sửa. |
| CUS-02-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Validate từng trường; confirm xóa; mặc định duy nhất theo policy; giữ snapshot đơn cũ; Không thêm profile completeness score; không thay booking cũ khi sửa địa chỉ |
| CUS-02-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Address thuộc đúng owner, default nhất quán, booking snapshot không bị sửa. |
| CUS-02-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Address thuộc đúng owner, default nhất quán, booking snapshot không bị sửa; không tạo thêm side effect khi chỉ đọc. |
| CUS-02-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sửa địa chỉ owner khác | Từ chối |
| CUS-02-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thiếu trường bắt buộc | Lỗi tại field, không lưu |
| CUS-02-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Xóa địa chỉ đã dùng | Xử lý theo policy, snapshot đơn cũ không đổi |

**Toàn bộ negative coverage gốc cần bảo toàn:** Thử sửa địa chỉ người khác, dữ liệu thiếu, xóa địa chỉ đã dùng; xử lý đúng không đổi đơn cũ.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Không xem/sửa địa chỉ người khác.
- [x] Sửa sổ địa chỉ không sửa Booking cũ.
- [x] Form xử lý lỗi và empty state.
- [x] Address thuộc đúng owner, default nhất quán, booking snapshot không bị sửa.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cus-02).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không log PII hoặc đổi thông tin xác thực mà không verify.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
