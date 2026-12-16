# [DEV-01] Môi trường chạy chung, dữ liệu demo và CI nền tảng

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `DEV-01` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#dev-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/dev-01` |
| Portal / menu | Toàn hệ thống / Development |
| Dependency tham chiếu (xem increment bên dưới) | Không có prerequisite task mới |
| Đầu ra được dùng bởi | [IAM-01](../02-hoang/IAM-01.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §45, §49–50 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện môi trường chạy chung, dữ liệu demo và ci nền tảng trong phạm vi Toàn hệ thống / Development. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): Không có prerequisite task mới. Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Cả ba thành viên, test principals.

**Không thuộc phạm vi / tránh dư thừa:** Không tạo dashboard trạng thái riêng chỉ để test. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

DEV-01.a — Compose, build/revision, PG, readiness, cấu hình URL test; các task nền tảng dùng .a. .b — kiểm các portal/role/emulator đã có khi module sẵn sàng; không yêu cầu toàn bộ portal hoàn thành để chạy stack.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S8-04](../TASK-MAPPING.md#a-s8-04), [A-S8-05](../TASK-MAPPING.md#a-s8-05), [B-S8-03](../TASK-MAPPING.md#b-s8-03), [B-S8-04](../TASK-MAPPING.md#b-s8-04), [C-S8-05](../TASK-MAPPING.md#c-s8-05)

## 3. Business workflow & rules

1. Kiểm kê stack, scripts và CI hiện hữu.
2. Chuẩn hóa hướng dẫn chạy Backend/Web/Mobile và PostgreSQL test.
3. Tạo seed test tách dữ liệu thật và kiểm tra build/lint/test tối thiểu.

**Ràng buộc hành vi:** Nghiệm thu bằng runtime và trang sẵn có; fail nếu build cũ, service không ready hoặc dữ liệu mất sau restart.

**Data invariants:** PostgreSQL dev/test có volume riêng, migration history, seed idempotent; backup/recovery theo repo; không dùng DB production, không xóa volume để chữa lỗi.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Toàn hệ thống / Development. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![DEV-01 — Kiểm tra môi trường hiện hữu](../wireframes/DEV-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Không tạo màn quản trị mới; nghiệm thu trang Public, Customer login, Internal login, trang chính theo role và mobile kết nối backend; ghi URL thực tế, không hardcode localhost trong app.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Kiểm tra môi trường hiện hữu | Chỉ truy cập các màn hình đã có để kiểm chứng runtime. |
| Chi tiết / luồng liên quan | Mở từng URL đã cấu hình; kiểm role landing page và app kết nối Backend |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Nghiệm thu bằng runtime và trang sẵn có; fail nếu build cũ, service không ready hoặc dữ liệu mất sau restart |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Các màn hình đã có | Nghiệm thu consumer | Không xây thêm giao diện. Kiểm tra URL, role, readiness và kết nối. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không tạo dashboard trạng thái riêng chỉ để test. Mọi biến thể phải giữ được thao tác chính và điều kiện: Nghiệm thu bằng runtime và trang sẵn có; fail nếu build cũ, service không ready hoặc dữ liệu mất sau restart. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** Kiểm kê Compose services, env, ports, healthcheck, migration startup, seed test và CI; health endpoint hiện có phải phản ánh readiness; không lộ secrets trong logs.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Nghiệm thu bằng runtime và trang sẵn có; fail nếu build cũ, service không ready hoặc dữ liệu mất sau restart |
| Transaction / retry | PostgreSQL dev/test có volume riêng, migration history, seed idempotent; backup/recovery theo repo; không dùng DB production, không xóa volume để chữa lỗi. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

PostgreSQL dev/test có volume riêng, migration history, seed idempotent; backup/recovery theo repo; không dùng DB production, không xóa volume để chữa lỗi.

**Tiêu chí read-back riêng:** Migration thành công, test data đúng và tồn tại sau restart; không truy cập production. Ghi hướng dẫn lệnh chính xác.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Build scripts
- Docker/local DB
- CI workflows
- test seed

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/001-platform-foundation/spec.md) · [spec.md](../../../specs/030-capstone-e2e-hardening-release/spec.md); reuse: [Dockerfile.backend](../../../infra/local/Dockerfile.backend) · [Dockerfile.web](../../../infra/local/Dockerfile.web) · [verify-compose.py](../../../scripts/dev/verify-compose.py). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [Dockerfile.backend](../../../infra/local/Dockerfile.backend) · [Dockerfile.web](../../../infra/local/Dockerfile.web) · [verify-compose.py](../../../scripts/dev/verify-compose.py); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Compose/CI nền tảng đã có; chưa có evidence đủ ba máy và mọi Portal/Mobile của task rộng này.


**M6-06 · dữ liệu trình diễn** — [Lệnh và giới hạn](../../runbooks/roles-demo.md) · [đầu vào và kiểm thử ngoại tuyến](../../../scripts/dev/demo) · [quyền và đối chứng](../../portal/role-scenarios.md). Dùng lại bootstrap, API và operator được cấp quyền. Tệp chuẩn bị cục bộ không phải biên nhận hoặc quyền ghi.

## 8. Implementation plan & Docker Compose

1. Đối chiếu code/evidence hiện có và thực hiện mục 7; không viết lại phần đã đạt.
2. Chuẩn bị contract và dữ liệu đầu vào; triển khai business logic + persistence + API, sau đó nối UI/consumer (có thể làm song song).
3. Chạy test liên quan, khởi động môi trường dev/test bằng `docker compose up -d`; dùng build/recreate service thay đổi khi cần, xác minh revision và readiness. Chi tiết lệnh ở [RUNTIME-TESTING](../RUNTIME-TESTING.md).
4. Thao tác thật qua các URL/consumer hiện hữu và kiểm health, API, DB; kiểm UI, DevTools/API, PostgreSQL.
5. PR + required CI, merge hợp lệ, kiểm lại luồng bị ảnh hưởng trên actual develop. Không rebuild toàn bộ stack sau mỗi chỉnh sửa nhỏ nếu không cần.

## 9. Test cases — runtime acceptance

**Dữ liệu:** test account đúng scope và account đối chứng; tạo upstream bằng luồng nghiệp vụ thật hoặc fixture chỉ cho scoped tests. Kịch bản U01 dưới đây giữ phạm vi liên module của V2; nếu có read-back downstream chưa sẵn sàng, kiểm output của task trước và kiểm downstream tại increment/milestone ghi ở mục 2. Không tick parent DONE nếu tiêu chí bắt buộc của parent còn thiếu.

| Case | Precondition | Steps / input | Expected result |
|---|---|---|---|
| DEV-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Từ checkout sạch và env test hợp lệ, chạy Compose build/up, mở từng portal, login role test, thử restart không xóa volume; mở app emulator nếu có. | Migration thành công, test data đúng và tồn tại sau restart; không truy cập production. Ghi hướng dẫn lệnh chính xác. |
| DEV-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Nghiệm thu bằng runtime và trang sẵn có; fail nếu build cũ, service không ready hoặc dữ liệu mất sau restart; Không tạo dashboard trạng thái riêng chỉ để test |
| DEV-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Migration thành công, test data đúng và tồn tại sau restart; không truy cập production. Ghi hướng dẫn lệnh chính xác. |
| DEV-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Migration thành công, test data đúng và tồn tại sau restart; không truy cập production. Ghi hướng dẫn lệnh chính xác; không tạo thêm side effect khi chỉ đọc. |
| DEV-01-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thiếu env test cần thiết | Fail rõ nguyên nhân, không dùng production fallback |
| DEV-01-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | DB chưa ready | Không tuyên bố stack ready |
| DEV-01-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Port conflict | Chỉ đúng service/port gặp lỗi |
| DEV-01-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Chạy seed hai lần | Không duplicate dữ liệu demo ngoài policy |

**Toàn bộ negative coverage gốc cần bảo toàn:** Thiếu env, DB chưa ready, port conflict; log và health phải chỉ đúng lỗi; seed chạy hai lần không trùng.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Ba máy chạy cùng cấu hình đã ghi.
- [ ] DB sạch migrate được.
- [ ] CI fail khi test bắt buộc lỗi.
- [ ] Migration thành công, test data đúng và tồn tại sau restart; không truy cập production. Ghi hướng dẫn lệnh chính xác.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#dev-01).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không xóa CI có giá trị hoặc dùng production secrets; reuse những gì đã PASS.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
