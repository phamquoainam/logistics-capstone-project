# [CUR-08] Courier Team Leader, offline queue và đồng bộ

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUR-08` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★☆☆ |
| Mức độ ưu tiên | P2 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cur-08) (nguồn duy nhất) |
| Branch đề xuất | `feature/cur-08` |
| Portal / menu | Courier Mobile / Team, Sync |
| Dependency tham chiếu (xem increment bên dưới) | [CUR-04](../01-triet/CUR-04.md), [CUR-05](../01-triet/CUR-05.md), [CUR-06](../01-triet/CUR-06.md), [CUR-07](../01-triet/CUR-07.md) |
| Đầu ra được dùng bởi | Nghiệm thu milestone tương ứng |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §10 R14, §49 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện courier team leader, offline queue và đồng bộ trong phạm vi Courier Mobile / Team, Sync. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUR-04](../01-triet/CUR-04.md), [CUR-05](../01-triet/CUR-05.md), [CUR-06](../01-triet/CUR-06.md), [CUR-07](../01-triet/CUR-07.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Courier Team Leader, Courier trong/ngoài đội.

**Không thuộc phạm vi / tránh dư thừa:** Không báo đồng bộ thành công nếu server chưa xác nhận; không thêm map/KPI không nguồn. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Tách .a Team Leader workload/overdue; .b Offline sync và replay/conflict. Hai deliverable không cần chung một branch lớn.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [C-S1-02](../TASK-MAPPING.md#c-s1-02), [C-S8-04](../TASK-MAPPING.md#c-s8-04)

## 3. Business workflow & rules

1. Hiển thị nhiệm vụ và KPI đội trong scope.
2. Lưu thao tác offline theo policy, có client ID/time và retry.
3. Server xác thực lại assignment, version và quyền khi đồng bộ.

**Ràng buộc hành vi:** Retry chỉ các operation chưa xác nhận; conflict yêu cầu refresh/xử lý theo policy, không tự ghi đè.

**Data invariants:** Client queue lưu local an toàn, server idempotency record, assignment/event reference và sync result; không lưu secret plaintext; dedup theo operation.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Courier Mobile / Team, Sync. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUR-08 — Đồng bộ nhiệm vụ](../wireframes/CUR-08.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Team dashboard có workload, overdue, filter theo đội; app có offline banner, pending queue, sync/retry, lỗi conflict và thao tác xem lại; không hiển thị PII vượt nhiệm vụ.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Đồng bộ nhiệm vụ | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Team workspace: workload theo người, nhiệm vụ quá hạn có nguồn và bộ lọc đội |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Retry chỉ các operation chưa xác nhận; conflict yêu cầu refresh/xử lý theo policy, không tự ghi đè |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Trạng thái kết nối | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Hàng đợi thao tác chờ gửi | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Kết quả sync / conflict | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Đồng bộ lại | CTA chính | Retry chỉ các operation chưa xác nhận; conflict yêu cầu refresh/xử lý theo policy, không tự ghi đè |
| Xem chi tiết lỗi | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không báo đồng bộ thành công nếu server chưa xác nhận; không thêm map/KPI không nguồn. Mọi biến thể phải giữ được thao tác chính và điều kiện: Retry chỉ các operation chưa xác nhận; conflict yêu cầu refresh/xử lý theo policy, không tự ghi đè. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET team tasks/KPI scoped; POST sync batch với operation ID, version và server reauthorization; trả kết quả từng item, conflict rõ; không cho ghi POD bằng quyền Team Leader.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Retry chỉ các operation chưa xác nhận; conflict yêu cầu refresh/xử lý theo policy, không tự ghi đè |
| Transaction / retry | Client queue lưu local an toàn, server idempotency record, assignment/event reference và sync result; không lưu secret plaintext; dedup theo operation. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Client queue lưu local an toàn, server idempotency record, assignment/event reference và sync result; không lưu secret plaintext; dedup theo operation.

**Tiêu chí read-back riêng:** Không event trùng, thao tác bị từ chối không đổi DB nghiệp vụ; KPI đúng scope và nguồn.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Mobile sync queue
- team task view
- conflict handling

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/029-courier-offline-sync/spec.md); reuse: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

### Ghép kiểm khởi động lại với Pickup hai kiện

19/12 · M5.1-02, M5.1-03 và M6-01 · LOCAL/TEST. Dùng [#217 d819bb7fe](https://github.com/phamquoainam/logistics-capstone-project/commit/d819bb7fedf8d91cdd416324075ae5e23c1b68e2)
với [hai thay đổi Mobile đã ghép](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7864780506).
Giữ cách nhận diện nút đồng bộ có số thứ tự từ 3814bc2fa.
Bản trước của #144 không qua ba ca của #217. Sau khi ghép, 50/50 ca đạt.

1. Với Demo Pack #222, dùng `APD-003` làm đầu vào gợi ý cho Business B1,
   Pickup hai kiện non-COD. `NET-0055` và `NET-0064` chỉ có một kiện.
   Phải xác minh kho, quyền, vùng phục vụ, lịch, Station và sức chứa trên
   nguồn thật. Chỉ dùng ID của Booking và phân công đã commit. Đối chiếu
   hai nhãn in gốc và hàng đợi trống. Quét kiện đầu khi kết nối.
2. Trong [PickupDevice](../../../scripts/runtime/pickup_device.py), chỉ bật
   `verify_restart=True` khi có `offline_window` và lượt đã duyệt. Lưu lượt
   quét thứ hai khi mất mạng. Bộ chạy của người vận hành phối hợp khởi động
   lại app trong lúc rời khối ngoại tuyến, khôi phục mạng kể cả khi lỗi và
   trả điều khiển ở phiên Courier đã xác minh. Giữ nguyên hạn. Bộ kiểm chỉ
   đọc PID, không dừng app, thao tác mạng, đăng nhập hay cấp quyền.
3. Kiểm lại APK, đúng Courier và đơn, tiến trình đã đổi và giữ ổn định
   trước đồng bộ. Mở lại hàng đợi, kiểm đúng một lượt đang chờ và chưa
   đối soát, đồng bộ một lần. Kiểm biên nhận tại máy chủ theo khóa gốc,
   đúng hai kiện của phân công. Courier quyết định COLLECT trên app.
   Hoàng xác nhận tại Station rồi Courier đọc lại biên nhận. Kiểm tồn,
   custody, Tracking và Notice cùng lô. Dùng lô riêng cho thu hồi và xung đột.

Đã kiểm 56/56 ca Python cô lập trên #144 và khi áp phần chênh lệch lên
#217, bốn tệp trùng nhau. Chưa có bằng chứng Android khởi động lại hoặc
giao nhận thực tế. Lệnh kiểm từ gốc kho mã

```powershell
python -B -m unittest discover -s scripts/runtime -p 'test_pickup*.py'
```

### Khóa theo Courier khi đọc việc của đội

18/12 · BC-244 · [PR #144 · 68aa9062d](https://github.com/phamquoainam/logistics-capstone-project/commit/68aa9062d770a1ef90b306bee232642e34923566)
· SOURCE/TEST trên PostgreSQL 18.6, hai cơ sở dữ liệu Testcontainers độc lập.

- **V89, nhánh #144**. Hai ca trong `PostgresTestcontainersTests` đạt 2/2,
  không bỏ qua. Ca `pickupScheduleRequiresSlotLockAndSerializesCourierAcrossConnections`
  kiểm thêm khóa của cả hai Courier trong đội bằng kết nối thứ hai. Courier
  ngoài đội không bị khóa. Khóa được trả sau commit và sau rollback khi đổi
  phiên bản danh sách đội hoặc chính sách Orders. Thiếu thành viên, sai trạm
  hoặc đọc ngoài giao dịch đều bị chặn. Ca còn lại là
  `pickupStationRequiresCurrentGrantsAndCommittedAssignmentBeforeOrders`.
- **V90, bản ghép riêng** theo [hướng dẫn bên dưới](#ghép-team-read-với-dispatcher-pickup)
  với #217 `b33c162e4` và #225 `1c5db61f0`. Ca kiểm riêng đạt 1/1.
  `JdbcStationReceivingScope.pickupTeamAuthority()` chặn tài khoản thiếu
  quyền trước khi đọc tên. Khi kiểm khóa, dùng quyền mô phỏng cho hai
  thành viên, truy vấn Dispatch và Orders bằng tài khoản runtime thật.
  Không có phân công, lượt lấy hoặc custody được tạo.

Cả hai lượt đều giữ nguyên 43 volume. Đã đối chiếu từng container PostgreSQL
và Ryuk sau khi dừng, còn 0/2 mỗi lượt. Không cấp quyền nghiệp vụ. Còn
kiểm quyền thật trên đội có phân công, thu hồi quyền qua HTTPS và Android.
Bằng chứng này không thay thế lượt Pickup trên thiết bị.

### Đối soát từng lượt quét Pickup

[PR #144 · 83bb02e53](https://github.com/phamquoainam/logistics-capstone-project/commit/83bb02e536668447c9ad8bb649c3f1c71ef265be)
· SOURCE_READY cho CUR-08.b, LOCAL/TEST.

Trước khi sửa, 11 biên nhận cũ xuất hiện trước lượt thứ 12 đang chờ.
Hàng đợi nay ưu tiên lượt chưa xử lý và lượt cần đối soát. Sau khi Courier
chủ động kiểm tra, chỉ biên nhận đúng khóa vừa tra được hiện riêng. Nếu mất
phản hồi, lượt quét vẫn chờ. Lịch sử mở theo nhóm 10 lượt, gần nhất trước,
không gọi mạng. Vẫn giữ số thứ tự trên tổng số lượt và chỉ gắn
`pickup-sync-single` khi cả hàng đợi có đúng một lượt chưa xác nhận và không
có lượt khác. Không đổi cách lưu, thời hạn, phân quyền hay hợp đồng máy chủ.

Đã kiểm lại trên bản ghép riêng từ [#217 · b33c162e4](https://github.com/phamquoainam/logistics-capstone-project/commit/b33c162e4cbd559b24e894cc5320fcf3b7cd87c6).
Lấy lần lượt phần `app/frontend/mobile` của `aa4d32fe3`, `1f736f79d` và
`83bb02e53` bằng `git diff --binary -U1 <sha>^ <sha> -- app/frontend/mobile`.
Kiểm tra từng patch trước khi ghép. Git tree của thư mục Mobile phải là
`65a06154d5f9e339d8e5c9c661fe95626d38f7c8` (đã đối chiếu 129/129 tệp).
Giữ nguyên bản đã chuẩn bị cho lượt 1196.

- #144 qua 86/86 ca Pickup và 652/652 ca toàn bộ Mobile.
- Bản ghép #217 qua 426/426 ca Mobile. Cả hai qua TypeScript và ESLint.
- 47/47 ca Python kiểm hợp đồng bộ chạy #217, không kết nối ADB.
- Còn kiểm APK qua HTTPS, quét nhãn Booking bằng camera, mất mạng,
  khởi động lại, thu hồi quyền, đối soát đúng biên nhận và bàn giao tại trạm.

### Ghép Team Read với Dispatcher Pickup

18/12 · BC-244 · SOURCE/TEST · [Pickup #217](https://github.com/phamquoainam/logistics-capstone-project/commit/b33c162e4cbd559b24e894cc5320fcf3b7cd87c6)
· [IAM #225](https://github.com/phamquoainam/logistics-capstone-project/commit/1c5db61f0b1c0d7c66e4258495078f9066496d40)
· [Dispatch và Mobile #144](https://github.com/phamquoainam/logistics-capstone-project/commit/1784e686d47407d4b91b1e39599c541ee1a8eb46).

Trên bản ghép thử riêng từ #217, đối chiếu 15 tệp backend của #225 so với
`faac0f396`. Trong `JdbcStationReceivingScope`, giữ `pickupCandidate` của
#217 cùng `pickupMembers`, `pickupTeamAuthority` và các kiểm tra quyền theo
thao tác của #225. Đã kiểm 14 tệp còn lại cùng nền. Giữ nguyên V88–V90
và cấu hình mặc định tắt. Không bật cờ Team trong lượt camera đang chuẩn bị.

Để xem đúng phần bổ sung của Triết, chạy tại gốc kho mã có ba revision trên.
Thiếu `PickupJdbc` sẽ lỗi biên dịch tại `JdbcPickupTeamReads:106` vì thiếu
`lockParcels`. Hàm này giữ thứ tự khóa kiện theo UUID của PostgreSQL.

```powershell
$teamFiles = @(
  '*/PickupTeamReads.java', '*/CourierPickupConfiguration.java', '*/PickupTeamRoster.java',
  '*/JdbcPickupCourierSchedule.java', '*/JdbcPickupTeamReads.java', '*/PickupJdbc.java',
  '*/PickupTeamHttp.java', '*/PickupTeamReadsTests.java', '*/CourierPickupConfigurationTests.java',
  '*/CourierPickupHttpTests.java'
)
git diff --binary --full-index b33c162e4 1784e686d '--' @teamFiles
```

Trên JDK 21, chạy `mvnw.cmd -o "-Dtest=*Pickup*Tests,StationReceivingScopeTests" test`
từ `app/backend` của bản ghép. Đạt 340/340, không bỏ qua. SHA-256 log
`6d770d61b3c6519a7ab4cf2ca79824f544578c151b14e14b2ba68753466de061`.

Thử riêng client TypeScript của Mobile bằng Node qua Spring MockMvc.
Hai Courier trùng tên vẫn là hai dòng, có hai việc và một việc quá hạn.
Đúng trạm trả 200, sai trạm và thu hồi quyền trả 403, rollback trả 503,
phiên hết hạn trả 401. Cả năm phản hồi có `no-store`. Phiên và nguồn công việc
dùng fixture. Chưa kiểm quyền thật qua HTTPS, Android hay PostgreSQL trên
bản ghép này. Bằng chứng PostgreSQL ngày 16/12 chỉ áp dụng cho bản ghi bên dưới.

### Mất quyền khi đọc hàng đợi

18/12 · CUR-08.b và CUR-05 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· SOURCE/TEST Mobile trên nền `899bd5d9`.

Khi ứng dụng nhận thay đổi quyền trạm trong lúc đọc bộ nhớ, thao tác cũ
hết hiệu lực dù quyền được cấp lại ngay. Courier phải mở lại chi tiết
trước khi thêm lượt quét. Nếu đã rời màn hình, kết quả đọc cũ không
hiện lại. Nếu đổi quyền trong lúc tìm khóa lệnh, ứng dụng không gọi
máy chủ bằng thao tác cũ. Giữ nguyên các lượt đã lưu và kiểm quyền ở máy chủ.

Bốn ca hồi quy trong `CourierPickup.test.tsx` đều lỗi trước sửa và đạt sau sửa.
TypeScript, ESLint và Jest đạt trên PR144 (618/618) và khi ghép hai tệp
Mobile vào [PR217](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7829594384)
nền `3ca74ffd` (421/421). Trên SQLite lưu ra đĩa với AES-GCM của Node,
thu hồi trước khi nhận lệnh để lại 0 lượt. Sau một lượt hợp lệ, thao tác
đọc bị hủy trả lỗi nội bộ 409 và phiên dịch vụ mới đọc lại đúng 1 lượt.
Khóa và phiên thử đều giả lập. Còn kiểm APK với kho khóa Android, đổi
quyền qua HTTPS và đối chiếu biên nhận với PostgreSQL trên cùng lô.

### Nhãn hết hạn khi từ chối lượt quét

19/12 · CUR-08.b · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [c484e487a](https://github.com/phamquoainam/logistics-capstone-project/commit/c484e487a326b37bf1d50a351b1d67b21041a6ce)
· SOURCE/TEST Mobile.

Sau 24 giờ, lần truy cập có quyền tiếp theo xóa nội dung nhãn trong
giao dịch SQLite. Trước đây, quét trùng, tra sai mã hoặc nhận phản hồi
của lượt đã bị thay thế có thể làm SQLite hoàn tác việc xóa. Cả ba
ca đã tái hiện và được sửa. Lượt hết hạn vẫn giữ khóa gốc và trạng thái
xung đột để tra biên nhận. Nếu thời gian trên thiết bị lùi lại, ứng dụng
vẫn không gửi nhãn cũ. Khi chưa có hàng đợi, tra sai mã không tạo khóa.

TypeScript, ESLint và 734/734 Jest đạt. Ghép hai tệp hàng đợi và kiểm thử
vào bản sao PR217 `d819bb7fe` đạt TypeScript và 443/443 Jest. Kiểm SQLite
trên đĩa với AES-GCM của Node bằng bốn tiến trình. Tiến trình đầu dừng ngay
sau khi từ chối quét trùng. Lần mở sau, tra lệnh gốc trả 404 vẫn giữ xung
đột. Biên nhận khớp chuyển lượt sang ACK và lần mở cuối vẫn giữ ACK.
Không POST. HTTP và kho khóa đều mô phỏng. Còn kiểm trên APK với Android
Keystore, thu hồi quyền và HTTPS/PostgreSQL cùng lô.

### Thời điểm thử lại từng lượt quét

18/12 · CUR-08.b và CUR-05 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· SOURCE/TEST Mobile trên nền `9b3ecc623`.

Hàng đợi dùng cùng thời điểm thử lại với bộ đối soát. Sau lỗi, ứng dụng
hiện giờ có thể thử lại và tạm khóa nút của đúng lượt quét. Courier vẫn
có thể xử lý kiện khác. Hết thời gian chờ chỉ mở lại nút. Courier phải
bấm để tra biên nhận, kể cả khi đã nối mạng. Với xung đột, chỉ tra
biên nhận gốc. Giữ nguyên kiểm quyền và phiên bản ở máy chủ.

Đã kiểm TypeScript, ESLint và 586/586 ca Jest. Khi lần tra đầu mất kết nối,
nút còn khóa ở 999 ms và mở ở 1.000 ms. Không phát sinh yêu cầu khi
hết giờ hoặc sau khi rời hàng đợi. Lần bấm tiếp theo đọc đúng biên nhận
và dừng. Với hai kiện, lỗi ở kiện thứ hai giữ nút của kiện đầu khả dụng.
Còn kiểm trên Android sau khi ghép với bản Pickup của Hoàng, gồm đọc
nhãn thật, mất mạng, khởi động lại, đổi tài khoản và thu hồi quyền.

### Đối soát SCAN sau khi mất phản hồi

17/12 · CUR-08.b và CUR-05 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Mobile 14dc0c59](https://github.com/phamquoainam/logistics-capstone-project/commit/14dc0c59e1899939c4c24bf24f937fd028151901)
· [Backend c9def06f](https://github.com/phamquoainam/logistics-capstone-project/commit/c9def06f79ee88381419618bb0f5d493740c8fa3)
· SOURCE/TEST cô lập, PostgreSQL 18 V90 và ca nâng cấp đến V92.
[Điều kiện kiểm Android của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7810350476).

**Business, 120,3 giây**. Booking và Dispatcher tạo phân công hai kiện.
Sau GET danh sách và chi tiết, lưu cả hai nhãn khi chưa gửi lệnh. Dùng
bốn tiến trình Node mở lại cùng SQLite trên đĩa, mỗi tiến trình kết thúc
trước khi tiến trình tiếp theo bắt đầu. Kiểm tra tệp không chứa nhãn rõ.

| Bước | Phản hồi máy chủ | Kết quả |
| --- | --- | --- |
| Gửi lần đầu | GET khóa 404, GET chi tiết 200, POST SCAN 200 | Ngắt phản hồi ở cầu nối sau khi máy chủ ghi. Hàng đợi vẫn chờ. |
| Khởi động lại | Một GET 200 theo khóa đã gửi | Đúng biên nhận, chuyển sang ACK. Không POST lại. |
| Thu hồi PICKUP_CONFIRM, đăng nhập lại, đồng bộ kiện còn lại | Một GET 403 | Giữ xung đột DENIED và ACK cũ. Không gửi nhãn. |

Tổng một POST, đúng một bản ghi quét trong PostgreSQL và chưa có custody.
Thu hồi hết 9 quyền thử, 0 quyền trạm hoạt động. SHA-256 log đã lọc
`7B1AA2C4EB3AF26EA0B221A9FB037C11C9BB0AA0E722D298D223DCAFC6057C56`.
Lượt chuẩn bị đầu tiên gọi nhầm lookup trước khi tạo phân công. Máy chủ
từ chối RESOURCE_NOT_FOUND. Đã sửa bộ ghép và dùng cơ sở dữ liệu mới.

**Personal, 113,3 giây**. Khởi tạo Booking trên V90, sau đó áp dụng và
kiểm tra đúng hai migration V91 và V92 trong cơ sở dữ liệu thử riêng.
V92 lấy từ `contracts/pickup-collection/reassignment.sql` của c9def06f.
Đây là ca nâng cấp riêng, không phải schema của APK do Hoàng chuẩn bị.

1. Courier cũ xếp hàng hai nhãn. Dispatcher đổi sang Courier khác trước
   khi máy chủ nhận lượt quét đầu tiên. Biên nhận khớp phiên bản 2.
2. Tra bằng tài khoản cũ trả 409. Hàng đợi giữ xung đột CHANGED, chưa
   POST. Tài khoản mới mở cùng SQLite và chỉ thấy hàng đợi của mình.
3. Với nhãn của phân công mới, GET 404, GET chi tiết 200, POST 200.
   Sau khi mất phản hồi và khởi động lại, chỉ GET 200 theo khóa gốc.
4. Đổi người sau lượt quét bị chặn PRECONDITION_STALE. Đăng nhập lại
   tài khoản cũ vẫn nhận 409 và giữ xung đột. Tổng một POST, một lượt
   quét, chưa có custody. Thu hồi 9 quyền thử, 0 quyền trạm hoạt động.

SHA-256 log đã lọc
`E0C8F11EE30CF234EDAFD8475396E25C66EAC6068C16807564F8BB6B8968D119`.
Lượt đầu thiếu cột liên kết bản trước trên V90. Nạp V91/V92 ngay từ đầu
bị chặn bởi kiểm tra baseline. Đã giữ nguyên kiểm tra này, sửa lỗi import
trong bộ thử và kiểm chứng nâng cấp sau Booking trên cơ sở dữ liệu mới.

**Cách kiểm lại**. Bộ ghép riêng dùng tài khoản TEST, lịch khai báo và
đồng hồ máy chủ trong khung giờ thật. Đọc nhãn qua PilotLabelRenderer
từ đúng Parcel đã đặt. Nạp PickupScanQueue, pickupScanJournal và
courierNativeApi từ Mobile. Cầu nối chuyển yêu cầu qua MockMvc,
ProductionCourierGuard và JdbcCourierAdmission. Phiên và token thử chỉ
ở JVM. Dùng SQLite và AES-GCM trên Node với bộ thay thế API Expo và
kho khóa trong bộ nhớ. Không lưu khóa trong tệp. Sau mỗi lượt kiểm
quyền, container và volume. Mã hàng đợi và journal trùng giữa hai SHA.
Bằng chứng này chưa bao gồm camera, Android Keystore, mất mạng thật,
HTTPS, COLLECT hoặc Station Receiving trên cùng lô.

### Thu hồi quyền khi đội đang có việc

Triết · 19/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) ·
Mobile trên nền `3f0c1fc77`. [Hai ca bổ sung](../../../app/frontend/mobile/__tests__/CourierPickup.test.tsx)
dùng Home, trình quản lý phiên và dịch vụ Pickup của ứng dụng. HTTP và bộ nhớ
thiết bị được mô phỏng. Trước khi tải lại, trưởng đội thấy hai thành viên,
một phân công hai kiện và số việc quá hạn.

| Phản hồi khi tải lại | Kết quả |
|---|---|
| 403 khi thành viên mất quyền | Xóa tên, phân công và số liệu. Báo thiếu quyền tại trạm. Giữ phiên, không làm mới token. |
| 401 và lần làm mới phiên cũng bị từ chối | Xóa dữ liệu đội, kết thúc phiên. Không gửi thêm yêu cầu đọc đội. |

Pickup và nhật ký quét đạt 99/99. SHA-256 log
`775E735EF52F59FF9D18133E394972C2EA720384667920D186824D337AAA1E52`.
[Hoàng đã kiểm HTTPS và PG18 với đội chưa có việc](https://github.com/phamquoainam/logistics-capstone-project/pull/225#issuecomment-7859270720).
[SQL TEST của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7859390652)
giữ V90 và phần Booking của V91. Cần dùng bản có quyền Team khi kiểm APK,
đọc phân công thật và thu hồi quyền trong cùng ca. Lượt FIN-02 riêng trên
`c386ca2e4` dùng V91 trước khi thêm quyền Team và không kiểm màn hình này.

### Chặn thao tác cũ trên màn hình đội

Triết · 19/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) ·
SOURCE/TEST trên nền `a650ee031`, tệp [CourierPickupPanel](../../../app/frontend/mobile/src/features/pickup/CourierPickupPanel.tsx)
ở Git blob `e06afcea2029b5d04e902ae6df6c3dfd6e32ce72`.

Hai ca tái hiện trước sửa trong [CourierPickup.test.tsx](../../../app/frontend/mobile/__tests__/CourierPickup.test.tsx)
dùng sự kiện và HTTP mô phỏng. Khi Android mất rồi lấy lại tiêu điểm trong cùng lượt xử lý,
thao tác chọn trạm cũ gửi thêm một GET. Khi phiên bản quyền đổi rồi trở lại,
nút tải lại cũ làm hiện lại tên thành viên. Màn hình đội nay dùng chung cách
vô hiệu hóa thao tác cũ với màn hình lấy hàng cá nhân, ngay cả khi React chưa vẽ lại.

Sau sửa, cả hai thao tác cũ đều không gửi GET. Khi người dùng chọn trạm trên màn hình mới,
ứng dụng gửi đúng một GET. Pickup và nhật ký quét đạt 97/97, toàn bộ Mobile đạt
701/701 trên 23 bộ Jest. TypeScript và ESLint đều đạt. SHA-256 log Mobile
`ADC9F330E1683FB9D41137802287FAEAE9514776D5E2052E8EB0A3D474A36BBD`.
Khi kiểm APK qua HTTPS, cần lặp lại trên ca thật, kiểm trạm thứ hai và thu hồi
quyền trong lúc đang xem. Giữ nguyên API, cờ mặc định tắt và quyền của trưởng đội.

### Ẩn đội khi Android mất tiêu điểm

Triết · 17/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) ·
SOURCE/TEST trên Mobile. Dùng lại [hợp đồng IAM 1c5db61f](https://github.com/phamquoainam/logistics-capstone-project/pull/225#issuecomment-7778001975).
Endpoint, cờ và dữ liệu trả về giữ nguyên.

Trước sửa, sau khi nhận `blur` trong lúc đang tải, một lần chọn trạm
đến muộn tạo GET thứ hai dù Android chưa trả tiêu điểm. Kiểm riêng
trạng thái hoạt động và tiêu điểm tại [màn hình đội](../../../app/frontend/mobile/src/features/pickup/CourierPickupPanel.tsx).
Sau khi bị che, yêu cầu cũ hết hiệu lực. Chỉ chọn lại trạm khi đủ cả hai
điều kiện mới đọc lại. Không tự tải khi trở về màn hình.

- Đã có dữ liệu, sau đó vào nền. Có lại tiêu điểm trước khi ứng dụng hoạt động
  vẫn ẩn tên và chặn GET. Khi ứng dụng hoạt động, chọn lại trạm mới thấy dữ liệu.
- Đang tải thì mất tiêu điểm. Dù trạng thái hoạt động được báo trước, thao tác
  đến muộn vẫn bị chặn. Bỏ phản hồi cũ kể cả khi tiêu điểm đã trở lại.
  Nếu lần chọn mới trả 403 thì không hiện đội, thành viên hay mã phân công.

[Kiểm thử Mobile](../../../app/frontend/mobile/__tests__/CourierPickup.test.tsx)
dùng sự kiện và HTTP mô phỏng. TypeScript và ESLint đạt, Jest 508/508 trên
21 bộ, gồm 7 ca Team. SHA-256 log
`020F12B1EE28BC0A5D2BAFE5B81AEC5FC2371FF54321F14979ACD6C90EDEC377`.
Cần kiểm trên APK và HTTPS cùng ca thật với quyền bị thu hồi.

### Trưởng đội xem việc lấy hàng

Triết · [CUR-08.a, BC-244](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7776995236) · LOCAL/TEST SOURCE/TEST. R14 trong [ma trận V2](https://github.com/phamquoainam/logistics-capstone-project/blob/c1d6211953c52eb85476c52611b1146e8f9c8a4b/docs/portal/role-scenarios.md) tương ứng R24 cũ. Chỉ đọc Pickup non-COD. Không ghi thay Courier, phân công, xem địa chỉ, thông tin liên hệ, POD hay tiền. Mốc chạy camera riêng vẫn là 6c6d725f.

- [GET /api/v1/courier/pickup-team](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PickupTeamHttp.java) nhận duy nhất stationId. Phiên Native xác định trưởng đội. Trả no-store với teamCode, openCount, overdueCount và members. Mỗi thành viên có displayName, openCount, overdueCount và tasks gồm assignmentId, slot (start, end, zone) và parcelCount. Giữ từng thành viên kể cả khi tên trùng hoặc không có việc. Không nhận mã đội hay thời điểm từ client. Từ chối đầu vào sai 400, phiên sai 401, ngoài phạm vi 403. Nguồn lỗi hoặc rollback trả 503, không hiện như đội rỗng.
- [Nguồn đội](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/domain/PickupTeamRoster.java) do người vận hành khai báo trong `shipping.pilot.pickup-team-roster-json` gồm environment, version và shifts. Mỗi ca có teamCode, station (id, version), leader, members là danh sách UUID, start và end theo UTC. Ca tính từ start đến trước end. Từ chối trùng mã đội hoặc trùng người trong các ca chồng lấn. Không suy từ lịch, tài khoản demo hoặc grant. Để giữ đúng phạm vi ca, chỉ tính việc có toàn bộ khung giờ lấy nằm trong ca. Quá hạn tính từ lúc tới cuối khung giờ mà nhiệm vụ vẫn mở.
- [Dispatch](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupTeamReads.java) dùng cùng khóa Courier và Parcel với phân công, phân công lại, COLLECT và FAIL. Orders cung cấp assignedSlots theo toàn bộ phân công hiện hành. Đọc đúng tập kiện BOOK, loại phân công cũ, nhiệm vụ đã đóng hoặc kiện đã có người giữ. Kiểm phiên, phiên bản nguồn, trạm, ca, tập công việc và giao dịch đến commit. Không thêm bảng hoặc quyền DB.
- Mặc định tắt. Để cấu hình thử cần `shipping.pilot.pickup-team-read-enabled=true`, chính sách Pickup và Native cùng môi trường, cùng [provider của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7777179722). Thiếu provider hoặc roster thì chặn khởi động khi bật. Trưởng đội cần SITE_READ + PICKUP_TEAM_READ. Mỗi Courier phải còn SITE_READ + PICKUP_TASK_READ đúng trạm. Không cấp grant hoặc mở phiên qua cấu hình này.

Kiểm thử Java chọn lọc toàn bộ *Pickup*Tests và hai bộ kiến trúc đạt 280/280, không bỏ qua. Danh mục CI kiểm thêm 8 ca hai chế độ. SHA-256 log `f7c391a2c2810ca9256a0f3fa4c494b1811a4fbe805e0a71ab182ef0fb6ab7ca`. Chưa nghiệm thu Team Delivery.

**[Ghép quyền trưởng đội trên PostgreSQL 18](https://github.com/phamquoainam/logistics-capstone-project/pull/225#issuecomment-7778001975)** · 16/12 · SOURCE/TEST. Triết ghép riêng [IAM 1c5db61f](https://github.com/phamquoainam/logistics-capstone-project/commit/1c5db61f0b1c0d7c66e4258495078f9066496d40) với [Dispatch và Workflow a60c3921](https://github.com/phamquoainam/logistics-capstone-project/commit/a60c3921775597f9a813ca9243bbeec4f533ae89). Bản thử giữ cả pickupCandidate và pickupMembers. Dùng V90 ghép thử, V92 Pickup và provider chỉ bật trong TEST. Chưa ghép SQL COD V91 cuối cùng. Không bật Team trong bản camera M5.1.

Trong bản sao bài Business hai kiện, khai báo một trưởng đội, hai Courier và ca chứa toàn bộ khung lấy 15 phút. Gọi trực tiếp controller Spring với request và claim TEST, đăng nhập Workforce, cấp và thu hồi quyền bằng lệnh trong fixture. Kiểm từng tên theo nguồn Identity, mã phân công và số kiện. Sáu lần đọc no-store lần lượt trả 0, 1, 1, 1, 1 và 0 việc mở trước phân công, sau phân công, sau đổi Courier, sau từng lượt quét và sau COLLECT. Sai trạm và thu hồi PICKUP_TASK_READ của một thành viên đều chặn toàn đội. Cùng bài xác minh bàn giao đủ hai kiện về SITE v2. Đạt 1/1 trong 92,70 giây. Sau thu dọn còn 0 quyền test hoạt động, 0 container và 0 volume của lượt. SHA-256 log Maven `c25e9dacdf8d8107ebc677a582f9906ab47d9d5404b6f7ad6cc1dd23e391ba2a`. Còn kiểm trên HTTPS, Android thật, CI và sau merge.

[Mobile Android dev](../../../app/frontend/mobile/src/features/pickup/CourierPickupPanel.tsx) dùng riêng `EXPO_PUBLIC_PICKUP_TEAM_READ=1`. Từ Trang chủ → **Đội lấy hàng**, chọn trạm khi có nhiều trạm, lọc người có việc quá hạn hoặc xem cả đội. Không mở lịch cá nhân hoặc hàng đợi bằng cờ này. Chỉ đọc khi chọn, xóa nội dung khi tải lại, đổi trạm, mất quyền hoặc ứng dụng bị che. Không gộp Courier trùng tên. Kiểm tra đủ tổng, mã phân công duy nhất và no-store. Phản hồi chứa trường ngoài phạm vi hoặc thiếu nguồn phải báo lỗi.

Trên [API 7c9e9b6d](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7777228229), kiểm hợp đồng Mobile bằng HTTP mô phỏng. TypeScript, ESLint, Jest 413/413 đạt. Gói Android dev bật riêng Team, tắt bốn cờ Pickup cá nhân, đã biên dịch Hermes SHA-256 `33ecd812c417a11d5a635a34a5878c3b66f3fb35892c594105c27b2a5c19833e`. Chưa có APK hoặc bằng chứng R14 trên trạm thật.

### Đồng bộ lượt quét Pickup

Triết · 16/12 · [CUR-08.b](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7774878118) · LOCAL/TEST SOURCE/TEST. Chỉ nhãn Pickup non-COD từ chi tiết đã đọc trực tuyến trong phiên hiện hành. Mặc định tắt. Cần bản Android dev có expo-sqlite và ba biến `EXPO_PUBLIC_COURIER_PICKUP_READ`, `EXPO_PUBLIC_COURIER_PICKUP_COMMAND`, `EXPO_PUBLIC_COURIER_PICKUP_OFFLINE` cùng bằng `1`. Không cấp thêm quyền. Không hỗ trợ COLLECT, FAIL, POD, COD, custody hay hoàn tất ngoại tuyến.

- [Lịch lấy hàng](../../../app/frontend/mobile/src/features/pickup/CourierPickupPanel.tsx) → chi tiết → **Quét để gửi sau**. Chỉ nhãn đúng một kiện chưa quét mới được lưu. Lượt chờ không tăng số kiện máy chủ ghi nhận. Mở **Hàng đợi quét nhãn** để đối soát từng lượt.
- [Nhật ký SQLite](../../../app/frontend/mobile/src/platform/secure-storage/pickupScanJournal.ts) dùng AES-256-GCM và khóa SecureStore theo origin và tài khoản. Ghi nguyên tử mã thao tác, trạm, phân công và phiên bản, thời điểm trên máy, nhãn, mã Shipment và Parcel, số lần thử, kết quả. Không lưu địa chỉ, ảnh, GPS, token. Xóa payload khi có ACK hoặc lần truy cập đầu sau 24 giờ, chặn gửi khi hết hạn. Giữ dấu vết xung đột. Đăng xuất hoặc mất phạm vi trạm khóa truy cập.
- [Đồng bộ](../../../app/frontend/mobile/src/features/pickup/pickupScanQueue.ts) dùng lại `/api/v1/courier/pickup-assignments/{assignmentId}`. Luôn GET `/commands/{operationKey}` trước. Chỉ 404 RESOURCE_NOT_FOUND đúng phản hồi riêng của server mới cho đọc lại chi tiết và POST `/scans` với Idempotency-Key gốc, If-Match phiên bản gốc và đúng ba trường parcelId, shipmentId, barcode. Server kiểm lại SITE_READ, PICKUP_TASK_READ khi đọc, PICKUP_CONFIRM cho lệnh và biên nhận, Courier, Station, phiên bản, khung giờ và kiện. Chỉ ACK khi khớp biên nhận SCAN. Chờ 1–60 giây giữa các lần thử do người dùng yêu cầu. Xung đột chỉ cho tra biên nhận, không ghi đè.

Node 24.13.0 · typecheck, ESLint, Jest 404/404 và trust 29/29 đạt. Hai ca dùng SQLite và AES-GCM của Node qua adapter kiểm thử, giả lập cầu nối Expo và kho khóa. Kiểm thử giao diện dùng camera và HTTP mô phỏng. SHA-256 của bytecode Hermes biên dịch từ gói dev là `8b13728561b3318200c2e4f8810c0fcb88c5e8f40f9202cb7d93373ca842f332`. Chưa có APK và phiên tích hợp để nghiệm thu keystore, mất mạng, khởi động lại, thu hồi quyền, đối soát HTTP/PG và audit cùng lô. CUR-08.a Team Leader còn riêng.


Đã kiểm thêm ở a595dc74. Gradle debugRuntimeClasspath phân giải expo.modules.sqlite 57.0.7 qua project Expo. AAR chứa x86_64 và arm64-v8a, SHA-256 `f9037ca314a4344b39e5a2590c4b9187ef923be330dab351e36f238fdc158c36`. TypeScript, ESLint, trust 29/29, Jest 406/406 và export Hermes đạt. [Đối chứng Business](CUR-05.md#đối-soát-biên-nhận-trên-mobile) xác minh hành vi tra khóa và phát lại phía server trong tiến trình. Còn kiểm SQLite, khóa và đồng bộ trên Android thật.

Hai lần đối soát cùng mã thao tác có thể chồng nhau khi lần đầu chờ mạng lâu hơn khoảng chờ thử lại. Đã tái hiện lỗi lần đầu vẫn gọi POST sau khi lần sau nhận 403 trong Jest. Trước khi gửi, ứng dụng đọc lại bản ghi trong giao dịch SQLite, kiểm đúng lần thử, nội dung, hạn và trạng thái PENDING_SYNC. Nếu một lần mới hơn đã nhận biên nhận hoặc bị từ chối, lần cũ dừng. Khi có xung đột, màn hình chỉ hiện số thứ tự, thời điểm lưu, số lần thử, lý do và nút tra biên nhận gốc. Không lộ mã kiện, trạm và mã thao tác. Giữ nguyên quyền quyết định và kiểm tra cuối trong giao dịch phía máy chủ.

TypeScript, ESLint, Jest 409/409 và trust 29/29 đạt. [Hai ca quyền và giao diện](../../../app/frontend/mobile/__tests__/CourierPickup.test.tsx) đã thất bại trước sửa và đạt sau sửa. [Ca hai phiên bản hàng đợi](../../../app/frontend/mobile/__tests__/PickupScanJournal.test.tsx) trên Node dùng SQLite và AES-GCM, xác minh biên nhận mới giữ nguyên, payload đã xóa và lần đọc chậm không gửi thêm SCAN. SHA-256 log Jest `7f00be49f20e9b7f269ce24f756b64f5b3fbcac74c6cd0c986c99665dfc5bca2`. Chưa nghiệm thu mất mạng hoặc thu hồi trên APK.

### Kiểm tra kết nối trong hàng đợi

Triết · 16/12 · CUR-08.b LOCAL/TEST SOURCE/TEST. **Quét để gửi sau** chỉ cho biết cách lưu trên máy. Tại **Hàng đợi quét nhãn**, **Kiểm tra kết nối** đọc danh sách phân công có xác thực với `limit=1`. Hiển thị giờ thiết bị nhận phản hồi hợp lệ, phân biệt lỗi kết nối, dịch vụ tạm ngừng và mất quyền. Không tự gọi khi mở hàng đợi, không hiển thị dữ liệu trả về, không gửi nhãn hay tăng số lần đối soát. Khi người dùng mở lại hàng đợi sau từ chối, chỉ hiện thứ tự lượt quét, thời gian và trạng thái xử lý. Mã kiện, mã thao tác và trạm được giữ riêng.

[Hai ca kiểm tra](../../../app/frontend/mobile/__tests__/CourierPickup.test.tsx) thất bại trước sửa. Sau sửa TypeScript, ESLint và Jest 417/417 đạt. SHA-256 log `fa68ba9ea4e4aea9a6369aaa64904f83c8983cd7af69cb10d2ed7125c2a06147`. HTTP và camera mô phỏng, còn kiểm Android thật.

### Khôi phục hàng đợi qua phiên bản

17/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · CUR-08.b / CUR-05 · LOCAL/TEST SOURCE/TEST.
Hai ca [SQLite Pickup](../../../app/frontend/mobile/__tests__/PickupScanJournal.test.tsx) thất bại trước sửa.
Khi còn khóa thiết bị mà mất dòng dữ liệu, Mobile chặn đọc và thêm lượt quét,
giữ khóa, không coi hàng đợi trống. Khi thao tác đầu bị từ chối, không để lại khóa
mới. Giao dịch độc quyền chỉ kết thúc sau khi kiểm lại khóa. Giữ định dạng
mã hóa, tên kho và cách tách từng tài khoản, origin. Không thay đổi quyền SCAN.

Kiểm riêng với [PR217 eb6277b4](https://github.com/phamquoainam/logistics-capstone-project/commit/eb6277b4f482fdfc33bb64cfb6dd59e4cf8f5e74).
Journal bản cũ ghi một lượt chờ. Bản mới đọc đúng dữ liệu, giữ nguyên bản mã
khi chỉ đọc. Sau một lần tra thấy biên nhận, không gọi ghi SCAN. Mở lại bằng
journal cũ đọc được ACK với cùng khóa. Harness cô lập sử dụng Node SQLite và
AES-GCM, mô phỏng Expo, keystore và máy chủ. SHA-256 harness
`62DA07E2AD5D87732FF7059CC8852CB719A838F231F3DCDC1388F5F56CFDB77C`.

Jest 491/491, TypeScript, ESLint và 47/47 ca Python driver đạt.
SHA-256 log Jest `410861D4BDED200F8971C9E3B1C18EF459E26F7DCB8E8532A51B9FF4F0EE665B`.
Hermes Android debug với Pickup READ, COMMAND, OFFLINE và HANDOVER
`0ABB9DF9428856D2386564712BD01DE35F08FA51AE6AA96B5C26CEC869948438`.
Còn kiểm restart, reconnect, thu hồi quyền, CameraX và biên nhận Station
trên APK cùng lô. Không dùng gói Hermes làm bằng chứng cài APK.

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
| CUR-08-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Mở đội test trên app/web theo quyền, tắt mạng trên emulator, tạo thao tác được phép, bật lại và sync hai lần; đối chiếu task thật. | Không event trùng, thao tác bị từ chối không đổi DB nghiệp vụ; KPI đúng scope và nguồn. |
| CUR-08-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Retry chỉ các operation chưa xác nhận; conflict yêu cầu refresh/xử lý theo policy, không tự ghi đè; Không báo đồng bộ thành công nếu server chưa xác nhận; không thêm map/KPI không nguồn |
| CUR-08-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Không event trùng, thao tác bị từ chối không đổi DB nghiệp vụ; KPI đúng scope và nguồn. |
| CUR-08-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Không event trùng, thao tác bị từ chối không đổi DB nghiệp vụ; KPI đúng scope và nguồn; không tạo thêm side effect khi chỉ đọc. |
| CUR-08-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thu hồi assignment khi offline | Sync bị từ chối, hiển thị conflict |
| CUR-08-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Gửi stale version | Không ghi đè state server |
| CUR-08-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thao tác ngoài đội | Từ chối theo scope |
| CUR-08-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sync cùng operation hai lần | Không duplicate event |

**Toàn bộ negative coverage gốc cần bảo toàn:** Thu hồi assignment trong lúc offline, gửi version cũ hoặc thao tác ngoài đội; server reject, UI hiển thị conflict.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Offline replay không tạo event trùng.
- [ ] Assignment bị thu hồi bị từ chối khi sync.
- [ ] Team Leader không tự sửa POD.
- [ ] Không event trùng, thao tác bị từ chối không đổi DB nghiệp vụ; KPI đúng scope và nguồn.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cur-08).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không hiển thị success trước server xác nhận; không thu GPS ngoài phạm vi.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
