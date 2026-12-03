# [OPS-02] Custody Engine và lịch sử bàn giao kiện

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-02` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-02) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-02` |
| Portal / menu | Backend / Network & Custody; Operations / Parcel History |
| Dependency tham chiếu (xem increment bên dưới) | [IAM-01.a](../02-hoang/IAM-01.md), [OPS-01](../02-hoang/OPS-01.md) |
| Đầu ra được dùng bởi | [CUR-05](../01-triet/CUR-05.md), [CUR-07](../01-triet/CUR-07.md), [OPS-03](../02-hoang/OPS-03.md), [OPS-07](../02-hoang/OPS-07.md), [OPS-10](../02-hoang/OPS-10.md), [OPS-11](../02-hoang/OPS-11.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §14–15, §42 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện custody engine và lịch sử bàn giao kiện trong phạm vi Backend / Network & Custody; Operations / Parcel History. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [IAM-01](../02-hoang/IAM-01.md), [OPS-01](../02-hoang/OPS-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Station Clerk, Courier, Hub receiver và actor trái scope.

**Không thuộc phạm vi / tránh dư thừa:** Không có nút sửa holder trực tiếp; không tạo engine thứ hai. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

OPS-02.a — custody service, invariant, transaction test trên PostgreSQL cô lập; OPS-03 có thể dùng .a. OPS-02.b — history/receipt consumer từ OPS-03. Parent nghiệm thu sau integration, không ép OPS-03 chờ OPS-02.b.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S1-03](../TASK-MAPPING.md#b-s1-03), [B-S1-05](../TASK-MAPPING.md#b-s1-05), [B-S1-06](../TASK-MAPPING.md#b-s1-06), [B-S2-04](../TASK-MAPPING.md#b-s2-04), [B-S3-04](../TASK-MAPPING.md#b-s3-04), [B-S3-06](../TASK-MAPPING.md#b-s3-06), [B-S5-02](../TASK-MAPPING.md#b-s5-02), [B-S6-03](../TASK-MAPPING.md#b-s6-03), [B-S7-01](../TASK-MAPPING.md#b-s7-01), [B-S7-02](../TASK-MAPPING.md#b-s7-02), [B-S8-02](../TASK-MAPPING.md#b-s8-02), [B-S8-03](../TASK-MAPPING.md#b-s8-03)

## 3. Business workflow & rules

1. Tái sử dụng cơ chế current holder chính thức.
2. Định nghĩa handoff command theo actor, exact set, source/destination, version và proof.
3. Atomic write, audit, idempotency và scoped read.
4. Cho Courier/Operations gọi cùng service.

**Ràng buộc hành vi:** Read-only history; một holder tại một thời điểm; receipt exact set và nguồn hợp lệ.

**Data invariants:** CustodyEvent, current holder projection, HandoffReceipt/items, operation ID; unique current holder per parcel, FK parcel, locking/version; history append-only.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Backend / Network & Custody; Operations / Parcel History. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-02 — Lịch sử quản lý kiện](../wireframes/OPS-02.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Dùng Parcel History/Receipt hiện có: mã kiện, holder, timeline actor/site/time, receipt detail; thao tác handover qua màn nghiệp vụ thích hợp; không thêm nút sửa holder trực tiếp.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Lịch sử quản lý kiện | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Dùng Parcel Detail/Receipt đang có; handover thực hiện ở màn nghiệp vụ tương ứng |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Read-only history; một holder tại một thời điểm; receipt exact set và nguồn hợp lệ |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Mã kiện | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Current holder | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Timeline actor / site / time | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Biên nhận liên quan | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xem biên nhận | CTA chính | Read-only history; một holder tại một thời điểm; receipt exact set và nguồn hợp lệ |
| Quay lại danh sách | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không có nút sửa holder trực tiếp; không tạo engine thứ hai. Mọi biến thể phải giữ được thao tác chính và điều kiện: Read-only history; một holder tại một thời điểm; receipt exact set và nguồn hợp lệ. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** Command chuyển custody nhận exact set, source/destination, actor, proof, version, idempotency; kiểm current holder và allowed transition; atomic events/holder/receipt; GET scoped history.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Read-only history; một holder tại một thời điểm; receipt exact set và nguồn hợp lệ |
| Transaction / retry | CustodyEvent, current holder projection, HandoffReceipt/items, operation ID; unique current holder per parcel, FK parcel, locking/version; history append-only. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

CustodyEvent, current holder projection, HandoffReceipt/items, operation ID; unique current holder per parcel, FK parcel, locking/version; history append-only.

**Tiêu chí read-back riêng:** Mỗi parcel một holder, event/receipt cùng transaction, replay không ghi thêm. Không cần thêm trang UI nếu backend-only.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Custody service
- event store
- transaction guards

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/011-station-intake-walkin-custody/spec.md) · [spec.md](../../../specs/013-linehaul-trip-hub-transfer/spec.md) · [spec.md](../../../specs/014-delivery-dispatch-and-route/spec.md) · [spec.md](../../../specs/016-returns-reverse-logistics/spec.md); reuse: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [JdbcStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java) · [JdbcStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcStationIntake.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

OPS-02.b initial-intake read binding: [contract](../../../contracts/m0-foundation/station-intake-history.md), [OpenAPI](../../../contracts/openapi/operations-intake-history.yaml); `GET /api/v1/ops/sites/{siteId}/shipments/{id}/intake-receipt`, current own actor + SITE_READ/STATION_INTAKE, no query/body or business writes. Existing `/ops/station` restores persisted receipt, actor/site/time and exact custody set on reload. Broader parent transitions and full integrated DoD stay pending.

**Existing source / remaining gap:** Có Station custody/exact-set guards; custody Transfer/Hub/Courier/Return chưa được chứng minh đầy đủ.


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
| OPS-02-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Qua Station Intake khi OPS-03 sẵn sàng hoặc harness dev cô lập gọi service hợp lệ; mở history/receipt, đối chiếu hai kiện. | Mỗi parcel một holder, event/receipt cùng transaction, replay không ghi thêm. Không cần thêm trang UI nếu backend-only. |
| OPS-02-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Read-only history; một holder tại một thời điểm; receipt exact set và nguồn hợp lệ; Không có nút sửa holder trực tiếp; không tạo engine thứ hai |
| OPS-02-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Mỗi parcel một holder, event/receipt cùng transaction, replay không ghi thêm. Không cần thêm trang UI nếu backend-only. |
| OPS-02-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Mỗi parcel một holder, event/receipt cùng transaction, replay không ghi thêm. Không cần thêm trang UI nếu backend-only; không tạo thêm side effect khi chỉ đọc. |
| OPS-02-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sai source holder | Không bàn giao |
| OPS-02-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thiếu proof | Không chuyển custody |
| OPS-02-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Duplicate/concurrent handoff | Một holder, event/receipt không trùng |
| OPS-02-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Lỗi transaction | Rollback theo policy, không có dữ liệu nhận dở |

**Toàn bộ negative coverage gốc cần bảo toàn:** Sai source holder, thiếu proof, duplicate hoặc concurrent handoff; rollback toàn giao dịch theo policy.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Mỗi kiện chỉ có một holder hợp lệ.
- [ ] Wrong site/stale/replay bị chặn.
- [ ] Lỗi giữa transaction rollback đầy đủ.
- [ ] Mỗi parcel một holder, event/receipt cùng transaction, replay không ghi thêm. Không cần thêm trang UI nếu backend-only.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-02).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không để Mobile hoặc Finance trực tiếp sửa custody; không tạo second truth.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
