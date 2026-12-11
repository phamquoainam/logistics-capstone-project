# [OPS-01] Quản lý Station, Hub, vùng phục vụ và tuyến

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `OPS-01` |
| Nhóm công việc | Network, Operations & Platform |
| Người phụ trách | Hoàng |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#ops-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/ops-01` |
| Portal / menu | Admin / Network; Operations / Network Configuration |
| Dependency tham chiếu (xem increment bên dưới) | [IAM-01.a](../02-hoang/IAM-01.md) |
| Đầu ra được dùng bởi | [OPS-02](../02-hoang/OPS-02.md), [OPS-05](../02-hoang/OPS-05.md), [OPS-12](../02-hoang/OPS-12.md), [PRC-01](../03-nam/PRC-01.md), [PRC-02](../03-nam/PRC-02.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §18, §11 R20, §13 R28 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện quản lý station, hub, vùng phục vụ và tuyến trong phạm vi Admin / Network; Operations / Network Configuration. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [IAM-01](../02-hoang/IAM-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Business Admin, Network Operations Manager, Customer reader.

**Không thuộc phạm vi / tránh dư thừa:** Không thêm live map nếu chưa có nhu cầu/nguồn tọa độ. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Coverage preview và route reader là đầu ra; quote consumer kiểm tại M0/M1.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S2-02](../TASK-MAPPING.md#b-s2-02)

## 3. Business workflow & rules

1. Quản lý địa điểm active và tuyến hợp lệ.
2. Cung cấp reader coverage/route dùng chung cho Pricing/Booking.
3. Kiểm soát scope và lịch sử phiên bản khi đổi.

**Ràng buộc hành vi:** Điểm active mới dùng được; route sai/điểm trùng bị chặn; thay đổi không sửa lịch sử booking.

**Data invariants:** Facility, route, coverage, service link/version; unique code, FK endpoints, check origin/destination hợp lệ, không xóa record có lịch sử; index theo site/status.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Admin / Network; Operations / Network Configuration. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![OPS-01 — Mạng lưới vận hành](../wireframes/OPS-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Network list/detail với loại Station/Hub, mã, địa chỉ, vùng, trạng thái; Route form origin/destination/service, hiệu lực; coverage preview; filter active và scope.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Mạng lưới vận hành | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Route editor: origin/destination/service/hiệu lực; Coverage preview và lịch sử version |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Điểm active mới dùng được; route sai/điểm trùng bị chặn; thay đổi không sửa lịch sử booking |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Loại điểm | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Vùng | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Mã | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Loại | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Địa chỉ | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Vùng | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Tạo điểm | CTA / row action | Điểm active mới dùng được; route sai/điểm trùng bị chặn; thay đổi không sửa lịch sử booking |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không thêm live map nếu chưa có nhu cầu/nguồn tọa độ. Mọi biến thể phải giữ được thao tác chính và điều kiện: Điểm active mới dùng được; route sai/điểm trùng bị chặn; thay đổi không sửa lịch sử booking. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET/POST/PATCH facilities/routes/coverage theo quyền; validate unique code, endpoint active, route compatibility; version thay đổi; read-only coverage cho Quote.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Điểm active mới dùng được; route sai/điểm trùng bị chặn; thay đổi không sửa lịch sử booking |
| Transaction / retry | Facility, route, coverage, service link/version; unique code, FK endpoints, check origin/destination hợp lệ, không xóa record có lịch sử; index theo site/status. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Facility, route, coverage, service link/version; unique code, FK endpoints, check origin/destination hợp lệ, không xóa record có lịch sử; index theo site/status.

**Tiêu chí read-back riêng:** Facility/route có version hợp lệ, coverage trả đúng, history không mất.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Network facilities
- coverage
- route reference

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/004-address-coverage-service-catalog/spec.md) · [spec.md](../../../specs/011-station-intake-walkin-custody/spec.md); reuse: [CarrierNetworkHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CarrierNetworkHttp.java) · [JdbcCarrierNetworkReads.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcCarrierNetworkReads.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [CarrierNetworkHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CarrierNetworkHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có registry/site/route NWS; không đồng nhất pilot dataset với mọi policy coverage/route trong đặc tả đích.

Assessment 01/12/2026 trên `2a4b690`: actual UI `/admin/network` →
`GET /api/v1/admin/carrier-sites?state&type&areaCode&page&size` và
`GET /api/v1/admin/carrier-sites/{id}`. Cả hai yêu cầu current
`ADMIN_DASHBOARD_READ` + `ADMIN_NETWORK_READ`; lỗi 400/401/403/404/503 theo adapter.
Nguồn vật lý là V45 `dispatch.carrier_site`, `carrier_site_version` và
`carrier_site_link`; `CarrierNetworkReads` không có command ghi.
[ADR-0019](../../architecture/decisions/ADR-0019-dedicated-operations-staff-foundation.md)
giữ registry/assignment writes ở offline operator, không cấp quyền POST/PATCH qua
Task Pack. Full quản lý địa điểm/tuyến và public coverage cần controlled amendment
với API/permission/schema/version/audit/retry rõ ràng. Phần sửa consumer READ dùng
5 case `ui-unit-tests/carrier-sites.spec.ts`; kết quả, status và publication chỉ
ghi tại [README checkpoint](../README.md#m0-hoang-20261201).

Assessment resume02/12 trên actual develop`9d9c1f8`: read registry/versions/links
và consumer nói trên vẫn là reuse; runtime write và public network coverage chưa có.
[ADR0026](../../architecture/decisions/ADR-0026-m0-native-workforce-network.md) cùng
[M0-v1](../../../contracts/m0-foundation/README.md) đã được Owner chấp nhận cho
LOCAL/TEST, thay dependency thiếu quyết định bằng implementation. Dedicated Admin
cần explicit `ADMIN_NETWORK_WRITE` + ENTRY/NETWORK_READ; sáu READ grants hiện hữu
không đổi. Branch riêng `feature/ops-01-network-runtime`, worktree
`hoang-network-20261202`, forward candidate V56 (unmerged V54 released after Nam
renumbered Pricing to V55 at PR77/005cedd); V53 Workforce is integrated. Historical
checksums remain unchanged; no out-of-order or repair policy changes.
Identity issued command admission là reuse point; Dispatch giữ registry/links,
Merchant giữ coverage, Workflow chỉ public ports; open booking/custody checks thuộc
owning ports. Guarded HTTP/history and genuine browser/PG evidence are recorded
at the README checkpoint; coverage/public producer, full CI/Compose/integration
remain incomplete. Actual registry wire contract: [OpenAPI](../../../contracts/openapi/carrier-network.yaml).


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
| OPS-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo hoặc reuse Station A, Hub B, tuyến A→B; mở coverage preview và Customer quote khi PRC-02 có. | Facility/route có version hợp lệ, coverage trả đúng, history không mất. |
| OPS-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Điểm active mới dùng được; route sai/điểm trùng bị chặn; thay đổi không sửa lịch sử booking; Không thêm live map nếu chưa có nhu cầu/nguồn tọa độ |
| OPS-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Facility/route có version hợp lệ, coverage trả đúng, history không mất. |
| OPS-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Facility/route có version hợp lệ, coverage trả đúng, history không mất; không tạo thêm side effect khi chỉ đọc. |
| OPS-01-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Route trỏ facility inactive | Không publish/resolve trái policy |
| OPS-01-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sai scope | Từ chối sửa/xem ngoài quyền |
| OPS-01-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Duplicate code | Không tạo bản ghi trùng |
| OPS-01-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Deactivate theo policy | Không đổi snapshot booking cũ |

**Toàn bộ negative coverage gốc cần bảo toàn:** Route trỏ facility inactive, sai scope, duplicate code; chặn; deactivate theo policy không đổi booking snapshot cũ.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Station inactive không được chọn.
- [x] Tuyến không hỗ trợ bị chặn.
- [x] Thay đổi cấu hình không sửa snapshot Booking cũ.
- [x] Facility/route có version hợp lệ, coverage trả đúng, history không mất.
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#ops-01).

Nghiệm thu trong accepted M0-v1 LOCAL/TEST: [current integrated evidence](../README.md#m0-hoang-closure-20261202), actual develop0f99018, full required CI và source-bound Compose/API/PG/browser sau merge. Shared Mobile/ba máy hoặc security purpose tương lai không được suy ra từ checklist này. Trạng thái chỉ ở Task Directory.

### M3 Receiving capability consumer remediation — 05–06/12/2026

Actual common965f includes V65's accepted LINEHAUL_RECEIVING Site capability.
Nam's genuine19443 setup found the Admin list/detail decoder and history parser
still limited to the two original capabilities; the editor also reconstructed
only two values and misclassified Receiving as intake for removal confirmation.
This material consumer gap affects current Network use; historical M0-v1 closure
and unchanged Backend/permission/schema evidence remain retained.

- [x] List/detail/history and OpenAPI recognize exactly the three accepted codes,
  rejecting unknown, duplicate and non-string capability values.
- [x] Station and Hub name-only edits preserve Receiving; explicit Receiving
  removal uses the existing impact confirmation and current server enforcement.
- [x] Reproduced source RED1; related unit11/UI13, typecheck/lint/customer build and
  strict OpenAPI lint0problems PASS. UI cases are intercepted component fixtures.
- [x] Chrome, API và PostgreSQL xác nhận lần chỉnh tên Station giữ đủ ba capability,
  cùng operation key trả lại biên nhận gốc và dữ liệu vẫn đúng khi đăng nhập lại.
- [x] HEAD `4faafe88` đạt 6/6 required checks. PR126 merge vào `13852969`.
  Chrome xác minh danh sách, chi tiết, lịch sử, màn hình chỉnh sửa, xác nhận bỏ
  Receiving và đăng nhập lại. Đối chiếu PostgreSQL sau merge giữ nguyên 168 bảng.
  [Bằng chứng hậu kiểm trên Web 4faafe88 và Backend 93eedbb4](https://github.com/phamquoainam/logistics-capstone-project/pull/126#issuecomment-7443288945).

[Closure and limitations](../../quality/traceability.md#ops01-receiving-capability-postmerge-20261206): Network consumer only on compatible Web4fa/Backend93 target; no fullM3/M4 or Production claim.

[Current finding](../../quality/traceability.md#ops01-receiving-capability-consumer-20261206)
and the Task Directory retain the current status; this checklist adds no authority
or alternate status board. No Backend, SQL, ACL, role, account or grant changes.

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tạo route engine riêng ở Customer; tariff thuộc PRC-01.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
