# [CUR-06] Line-haul Driver: nhận chuyến, vận chuyển và đến đích

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUR-06` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cur-06) (nguồn duy nhất) |
| Branch đề xuất | `feature/cur-06` |
| Portal / menu | Courier Mobile / Trips, Handover, Arrival |
| Dependency tham chiếu (xem increment bên dưới) | [OPS-07.a](../02-hoang/OPS-07.md), [CUR-02.a](../01-triet/CUR-02.md) |
| Đầu ra được dùng bởi | [CUR-08](../01-triet/CUR-08.md), [OPS-08](../02-hoang/OPS-08.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §10 R13, §25 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện line-haul driver: nhận chuyến, vận chuyển và đến đích trong phạm vi Courier Mobile / Trips, Handover, Arrival. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [OPS-07](../02-hoang/OPS-07.md), [CUR-02](../01-triet/CUR-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Line-haul Driver, Station Clerk, Hub receiver.

**Không thuộc phạm vi / tránh dư thừa:** Không có CTA giao Recipient hoặc xác nhận thay Hub. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Departure/arrival proof là đầu ra; Hub nhận thật thuộc OPS-08.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

Trip/Manifest/Handover thuộc Hoàng; Triết triển khai client Driver và consumer qua contract Spec013. Việc import task này không xác lập transport issuer/key/proof authority chưa có.

**Legacy scope:** [B-S3-01](../TASK-MAPPING.md#b-s3-01), [B-S3-02](../TASK-MAPPING.md#b-s3-02)

## 3. Business workflow & rules

1. Hiển thị chuyến và manifest hợp lệ.
2. Xác nhận nhận hàng với seal/exact set qua contract OPS-07.
3. Ghi thời điểm và proof vận chuyển, báo đến đích hoặc sự cố.

**Ràng buộc hành vi:** Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử.

**Data invariants:** TripAssignment, manifest reference, transport proof, trip event; unique event operation, FK trip/seal/actor; không lưu bản sao mutable manifest.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Courier Mobile / Trips, Handover, Arrival. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUR-06 — Chuyến trung chuyển](../wireframes/CUR-06.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Trips list/detail có origin/destination, manifest/seal, expected count; Handover scanner và proof, nút depart/arrival theo trạng thái; incident form; không có CTA giao Recipient.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Chuyến trung chuyển | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Trip list; Incident form; Operations: Transfer detail đối chiếu proof và trạng thái |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Điểm đi → điểm đến | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Manifest / seal | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Danh sách kiện và bằng chứng | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Trạng thái chuyến | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận bàn giao | CTA chính | Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử |
| Khởi hành / Đến điểm | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không có CTA giao Recipient hoặc xác nhận thay Hub. Mọi biến thể phải giữ được thao tác chính và điều kiện: Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET assigned trip; POST acknowledge/handover/depart/arrival/incident theo OPS-07; xác minh driver, seal, exact set, source proof và state; dùng custody service chung, arrival không chuyển holder Hub.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử |
| Transaction / retry | TripAssignment, manifest reference, transport proof, trip event; unique event operation, FK trip/seal/actor; không lưu bản sao mutable manifest. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

TripAssignment, manifest reference, transport proof, trip event; unique event operation, FK trip/seal/actor; không lưu bản sao mutable manifest.

**Tiêu chí read-back riêng:** Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Trip mobile
- transport proof
- custody service consumer

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/013-linehaul-trip-hub-transfer/spec.md); reuse: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Accepted LOCAL/TEST producer contract: [linehaul-transfer](../../../contracts/linehaul-transfer/README.md) and [planning schema](../../../contracts/linehaul-transfer/planning.schema.json). Courier reads are `GET /api/v1/courier/trips?after=&limit=1..50` and `GET /api/v1/courier/trips/{tripId}` in [LinehaulPlanningHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/LinehaulPlanningHttp.java); mobile integration is [courierNativeApi.ts](../../../app/frontend/mobile/src/platform/api/courierNativeApi.ts), [courierLinehaulService.ts](../../../app/frontend/mobile/src/features/linehaul/courierLinehaulService.ts) and [LinehaulTripScreen.tsx](../../../app/frontend/mobile/src/features/linehaul/LinehaulTripScreen.tsx). |
| Permission / scope / state enums | The producer derives the actor from the native COURIER session and requires the finite `LINEHAUL_TRIP_READ` grant, both exact site grants and current trip assignment; see [linehaul-transfer](../../../contracts/linehaul-transfer/README.md). Assignment is not custody or transport proof. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** The accepted LOCAL/TEST producer now supports genuine authenticated assigned-trip list/detail reads; its scoped post-merge OPS-07.a evidence is recorded in [PR106](https://github.com/phamquoainam/logistics-capstone-project/pull/106#issuecomment-7388020025). The mobile app uses its native session for those reads. This is producer evidence, not CUR-06 Mobile acceptance: there is no approved handover, departure, arrival, incident, transport-proof or custody operation, and no Production activation is implied. Network facts remain owned by Hoàng; do not create grants, proof or custody transitions in the client.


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
| CUR-06-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo chuyến OPS-07 từ seal thật, mở app Driver, đối chiếu seal/kiện, xác nhận bàn giao, departure và arrival; xem chuyến ở Operations. | Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08. |
| CUR-06-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Nút khởi hành sau bàn giao; đến điểm không chuyển holder Hub; incident giữ lịch sử; Không có CTA giao Recipient hoặc xác nhận thay Hub |
| CUR-06-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08. |
| CUR-06-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08; không tạo thêm side effect khi chỉ đọc. |
| CUR-06-N01 | Dữ liệu test riêng; đúng hoặc sai role theo case | Sai Driver hoặc seal | Không xác nhận bàn giao |
| CUR-06-N02 | Dữ liệu test riêng; đúng hoặc sai role theo case | Depart trước handover | Không IN_TRANSIT |
| CUR-06-N03 | Dữ liệu test riêng; đúng hoặc sai role theo case | Thiếu proof | Không ghi vận chuyển hợp lệ |
| CUR-06-N04 | Dữ liệu test riêng; đúng hoặc sai role theo case | Retry arrival | Một event hợp lệ |
| CUR-06-N05 | Dữ liệu test riêng; đúng hoặc sai role theo case | Driver báo đến Hub | Holder chưa chuyển Hub trước OPS-08 |

**Toàn bộ negative coverage gốc cần bảo toàn:** Sai driver/seal, thiếu proof, depart trước handover, retry arrival; chặn chuyển trạng thái không hợp lệ.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Không IN_TRANSIT trước bàn giao hợp lệ.
- [ ] Sai driver/manifest/seal bị từ chối.
- [ ] Arrival không tự chuyển holder sang Hub.
- [ ] Trip/transport proof đúng nguồn, holder thuộc vận chuyển theo contract; Hub chưa nhận cho đến OPS-08.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cur-06).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Nguồn proof do actor được giao tạo trong app; không fake producer hoặc ghi thẳng event.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
