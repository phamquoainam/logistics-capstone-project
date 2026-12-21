# [CUR-05] Thực hiện Pickup và bàn giao về Station

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUR-05` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cur-05) (nguồn duy nhất) |
| Branch đề xuất | `feature/cur-05` |
| Portal / menu | Courier Mobile / Pickup Tasks |
| Dependency tham chiếu (xem increment bên dưới) | [DSP-02](../01-triet/DSP-02.md), [CUR-02.a](../01-triet/CUR-02.md), [OPS-02.a](../02-hoang/OPS-02.md) |
| Đầu ra được dùng bởi | [CUR-08](../01-triet/CUR-08.md), [OPS-10](../02-hoang/OPS-10.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §21–22, §10 R11 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện thực hiện pickup và bàn giao về station trong phạm vi Courier Mobile / Pickup Tasks. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [DSP-02](../01-triet/DSP-02.md), [CUR-02](../01-triet/CUR-02.md), [OPS-02](../02-hoang/OPS-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Pickup Courier, Sender/Merchant, Station Clerk.

**Không thuộc phạm vi / tránh dư thừa:** Không báo Station đã nhận trước OPS-10. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Pickup proof và holder Courier là đầu ra; Station confirm thuộc OPS-10, không phải prerequisite để hoàn thành pickup producer.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S5-01](../TASK-MAPPING.md#b-s5-01), [B-S5-03](../TASK-MAPPING.md#b-s5-03), [C-S5-03](../TASK-MAPPING.md#c-s5-03), [C-S5-04](../TASK-MAPPING.md#c-s5-04), [C-S5-05](../TASK-MAPPING.md#c-s5-05), [C-S5-06](../TASK-MAPPING.md#c-s5-06), [C-S5-07](../TASK-MAPPING.md#c-s5-07), [C-S8-02](../TASK-MAPPING.md#c-s8-02)

## 3. Business workflow & rules

1. Nhận/start task và đối chiếu kiện thực tế.
2. Ghi nhận pickup thành công/thất bại cùng proof.
3. Chuyển quyền giữ kiện theo contract khi nhận thật.
4. Gửi thông tin để Station nhận ở OPS-10.

**Ràng buộc hành vi:** Chỉ hoàn tất khi đủ điều kiện policy; failure giữ custody cũ; status bàn giao lấy từ server.

**Data invariants:** PickupAttempt, assignment, evidence, handoff receipt/items; unique completion và custody version; failure không tạo holder mới.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Courier Mobile / Pickup Tasks. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUR-05 — Lấy hàng](../wireframes/CUR-05.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Pickup list có lịch, địa điểm, nhiệm vụ; detail hiển thị expected parcels, scanner, proof, nút thành công/thất bại và lý do; màn bàn giao về Station hiển thị receipt/trạng thái đang chờ nhận.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Lấy hàng | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Pickup queue theo lịch; Return to Station: danh sách kiện chờ bàn giao và receipt |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ hoàn tất khi đủ điều kiện policy; failure giữ custody cũ; status bàn giao lấy từ server |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Lịch lấy và địa chỉ | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Danh sách kiện dự kiến | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Scan / bằng chứng | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Kết quả và lý do nếu thất bại | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận đã lấy | CTA chính | Chỉ hoàn tất khi đủ điều kiện policy; failure giữ custody cũ; status bàn giao lấy từ server |
| Báo không lấy được | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không báo Station đã nhận trước OPS-10. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ hoàn tất khi đủ điều kiện policy; failure giữ custody cũ; status bàn giao lấy từ server. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET pickup assignment; POST start/scan/complete/fail; kiểm pickup window, scope, exact set và evidence theo policy; chuyển custody qua OPS-02 chỉ khi nhận thật; xuất handoff cho OPS-10.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ hoàn tất khi đủ điều kiện policy; failure giữ custody cũ; status bàn giao lấy từ server |
| Transaction / retry | PickupAttempt, assignment, evidence, handoff receipt/items; unique completion và custody version; failure không tạo holder mới. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

PickupAttempt, assignment, evidence, handoff receipt/items; unique completion và custody version; failure không tạo holder mới.

**Tiêu chí read-back riêng:** Pickup attempt và holder Courier đúng; danh sách bàn giao exact; Station receipt chỉ xuất hiện sau OPS-10.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

### Đối chiếu độc lập tại Station sau khi đổi người

[Hoàng xác nhận tích hợp CUR-05 với OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7774549878) trên PR144 `86d3c3b2` và PR217 `2e5eea40`. PostgreSQL 18.6 cô lập, lô Business. Người cũ nhận 409 cho khóa chưa dùng, người khác nhận 404. Courier mới quét và xác nhận đủ hai kiện ở custody v1. Station nhận thiếu bị chặn, nhận đủ chuyển cả hai sang SITE v2. Phát lại giữ biên nhận, một sự kiện AT_STATION và hai sự kiện kiện hàng. Hết grant thử. Còn HTTPS, camera APK, Notice, Inventory và hậu kiểm trên bản tích hợp.

### Đổi lựa chọn trước khi gửi

19/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · SOURCE_READY.
Trước sửa, cả bốn ca chạm xác nhận cũ đều gửi thêm một yêu cầu trong Jest.
Mobile hủy hiệu lực của thao tác đó ngay khi Courier bỏ chọn nhận đủ, chuyển
sang báo thất bại, đổi lý do hoặc hủy báo cáo. Hai lần chạm nhanh vào ô nhận
đủ giữ ô ở trạng thái ban đầu. Xác nhận mới gửi đúng lý do vừa chọn một lần.

Pickup và hàng đợi đạt 104/104 trên #144. Áp riêng `PickupActions.tsx`,
`usePickupView.ts` và phần kiểm thử trong `CourierPickup.test.tsx` vào
[#217 3814bc2fa](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7839408771)
đạt 92/92. TypeScript và ESLint đạt trên cả hai bản. Với bản Jest `143b87f29`
của Hoàng đã ghép, cây Mobile `8f12574fb` thành `cf296c7e1d05452ca392e2886c4d0cac745c57d2`,
chạy không cache đạt 92/92. SHA-256 log `bff1c1ac4479ddc7906c3db0f882282aadde79594217b7ee0ec09db8d481f66b`.
Cần kiểm lại trên Android với nhãn thật, biên nhận và custody cùng lô.

### Kiểm tra Pickup khi Jest chưa có bộ nhớ đệm

18/12 · [#144 143b87f29](https://github.com/phamquoainam/logistics-capstone-project/commit/143b87f29702667269e05d34f1fa72d0eec420c7)
· [Hoàng đã ghép phần xử lý mất tiêu điểm vào #217](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7839123075).
Cây Mobile trên `3814bc2fa` trùng bản đã kiểm `029d02f8b829550803f267b225212e778c5664c2`.
Đây là thay đổi trong bộ kiểm thử. Không đổi bản ứng dụng hoặc driver.

Trên Windows, chạy `npm test -- --no-cache --verbose --runTestsByPath __tests__/CourierPickup.test.tsx`
tái hiện 80/81 trên bản sao #217. Ca Home đầu tiên mất 7.472 ms.
Đo riêng ghi nhận lần đầu truy cập `ScrollView` mất 3.335 ms.
Nạp thành phần này khi khởi tạo bộ kiểm. Giữ giới hạn 5 giây và toàn bộ
kiểm tra render, chuyển tab, đọc đúng hai lần và ẩn địa chỉ khi đổi tài khoản.
Chạy lại khi chưa có bộ nhớ đệm với cùng thay đổi đạt 81/81 trên bản sao #217
và 90/90 trên #144. Ca Home lần lượt mất 603 ms và 1.113 ms.
Toàn bộ Mobile #144 đạt 676/676, TypeScript và ESLint đạt.
Đây là số đo Jest, không đo hiệu năng thiết bị. Còn chạy APK mới qua
CameraX, mất tiêu điểm, đồng bộ và bàn giao cho cả Personal và Business.

### Ngăn thao tác cũ khi Android mất tiêu điểm

18/12 · [PR144, 39b915e0e](https://github.com/phamquoainam/logistics-capstone-project/commit/39b915e0ee2cf945187894e1edd875e8dbae084d)
· Đã tái hiện bốn lỗi. Khi Android che ứng dụng, một lần nhấn cũ có thể
gửi xác nhận đã lấy, báo không lấy được hoặc bắt đầu đồng bộ nhãn. Hàng
đợi cũng có thể được đọc lại khi chưa trở về ứng dụng. Nay màn hình hủy
thao tác cũ ngay khi mất tiêu điểm, kể cả khi nhận lại tiêu điểm trong
cùng lượt xử lý. Để tiếp tục, Courier phải trở về ứng dụng và chủ động
tải lại. Hàng đợi giữ nguyên số lần gửi. Không đổi API, quyền hoặc custody.

Trên PR144, Jest đạt 662/662. Bản ghép riêng từ [PR217, d054858b](https://github.com/phamquoainam/logistics-capstone-project/commit/d054858bc06d2f087a3b1c72a9be1978caf130f6)
chỉ lấy phần Pickup cá nhân, kiểm 129/129 tệp Mobile, cây Git
`029d02f8b829550803f267b225212e778c5664c2`. Lần đầu đạt 429/430,
ca mở Home vượt 5 giây. Chạy lại cùng mã và giới hạn đạt 430/430.
Hai lượt riêng đều đạt 81/81 Pickup. Ca mở Home mất 376 và 470 ms.
TypeScript và ESLint đạt trên hai cây mã. Còn kiểm thao tác khi mở thanh
thông báo, trả lời quyền camera và đồng bộ trên APK cài thật. Giữ nguyên
bản 1204 đã chuẩn bị trước thay đổi này.

### Kiểm tra URL phản hồi Pickup

18/12 · [PR #144, aa4d32fe](https://github.com/phamquoainam/logistics-capstone-project/commit/aa4d32fe33bd5bee0ab8c29928b520b67179b194)
· [Bản ghép thử trên #217](https://github.com/phamquoainam/logistics-capstone-project/commit/b33c162e4cbd559b24e894cc5320fcf3b7cd87c6).

Trước khi sửa, Mobile nhận biên nhận quét từ phản hồi chuyển hướng và đọc
địa chỉ từ URL khác. Nay yêu cầu Pickup dùng `redirect: 'error'`. App kiểm
URL cuối và trạng thái trước khi đọc nội dung, kể cả lỗi. Nếu tra sai URL
trả 404 thì giữ lệnh chờ. Kiểm thử ghi nhận một POST, sau đó hai GET cùng
khóa. Chỉ biên nhận đúng từ lần tra cuối mới xóa lệnh.

TypeScript và ESLint đạt ở cả hai bản. Jest đạt 85/85 ca Pickup và 651/651
toàn Mobile trên #144. Áp riêng hai tệp trên mã Mobile của #217 đạt 424/424.
HTTP giả lập. Còn kiểm URL do Android trả về qua HTTPS, camera và biên nhận
Station trên cùng lô. Chưa thay APK đã chuẩn bị của Hoàng.

### Tra lệnh sau khi làm mới phiên

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· LOCAL/TEST SOURCE_READY · [Hợp đồng](../../../contracts/pickup-collection/README.md#lệnh-trực-tuyến-sau-khi-làm-mới-phiên).
Trên `2c8c76f4`, cả ba lệnh trực tuyến SCAN, COLLECT và FAIL gửi lại
POST khi lần đầu nhận 401 và lấy được token mới. Đã tái hiện bốn ca lỗi
với trình quản lý phiên Mobile và HTTP giả lập.

Sau sửa, mỗi lần bấm chỉ gửi một POST. Kiểm GET theo khóa ban đầu sau
khi làm mới phiên, 404 rồi tra lại, mất quyền trạm tạm thời và trường hợp
màn hình khác đã xử lý xong. Giao diện chỉ báo đã lấy khi khớp biên nhận.
Bảy ca mới chạy cùng 22 bộ Jest, đạt 597/597. TypeScript, ESLint và biên
dịch Hermes Android debug đã qua.

Ghép riêng ba tệp Mobile vào [PR217](https://github.com/phamquoainam/logistics-capstone-project/pull/217)
tại `c9def06f`. TypeScript, ESLint và 417/417 ca Jest trên 19 bộ đã qua.
Không thay đổi API, quyền, dữ liệu hàng đợi hay phiên TEST. Còn kiểm
Android và HTTPS trên cùng lô với Station.

- Git blob `courierPickupService.ts` trên PR144 là `5573d45ca52bcd6e87a87c788fff64c6ba4e046b`.
- SHA-256 log Jest PR144 `972BEDE2E179CF7BBD36A912717CBD2F1F359423FCE12ECFC4FEBFF98A243C1D`.
- SHA-256 bytecode Hermes PR144 `BDD18C0888106794650D44854671923784BD73CF70C39C83E57B5C34C10C9B07`.
- SHA-256 log Jest ghép PR217 `EFC33B72162C281DF02C79B9A87E1D7B62800F0BB6560DCACF4642D42B1367CD`.

### Khôi phục lệnh khi đã đổi Courier

Triết · 16/12 · LOCAL/TEST SOURCE/TEST. [Quy tắc tra lệnh gốc](../../../contracts/pickup-collection/README.md#tra-lệnh-của-courier-sau-khi-đổi-người). Trước đây khi Dispatcher đổi người ngay trước SCAN và thiết bị mất phản hồi, 404 khiến Courier cũ không thể mở việc tiếp theo. Nay chỉ khi máy chủ xác nhận lệnh không thể đã ghi, ứng dụng mới bỏ khóa đó, thông báo và cho tải lại danh sách. Không suy ra thành công.

PostgreSQL 18 cô lập, chạy lại hai thứ tự với guard. Business đổi người trước, tra hai lần đều bị từ chối dứt khoát, không có lần lấy. Người khác tra khóa và người cũ mở chi tiết đều nhận 404. Personal quét trước, tra khóa đúng nhận biên nhận, khóa chưa dùng trả 404. Dùng khóa Personal tra phân công Business cũ trả IDEMPOTENCY_CONFLICT. Đạt 1/1, không còn grant, container hay volume thử. SHA-256 log `8231CABC9BDCD2D01B1755BF269F849F1B71B7C9D93372556193DEE80F56C322`.

Java 328/328 ngoài PostgreSQL, gồm kiểm nội dung lỗi và Cache-Control. TypeScript, ESLint và Jest 394/394 đạt. Kiểm giao diện bằng mô phỏng, giữ khóa khi phản hồi sai, thu hồi quyền hoặc không xác định kết quả. Còn kiểm trên HTTPS với nhãn thật, APK và Notice cùng lô.

### Quét trên phiên bản mới và mở lại ứng dụng

Triết · 16/12 · LOCAL/TEST SOURCE/TEST. [Kiểm Mobile](../../../app/frontend/mobile/__tests__/CourierPickup.test.tsx) đối chiếu chi tiết v2, đường dẫn mới, If-Match và khóa lệnh. Mất phản hồi khi quét thì mở lại app và tra khóa gốc. Ghép ID cũ với v2 hoặc ID mới với v1 đều bị từ chối và giữ khóa. Chỉ biên nhận khớp toàn bộ mới hoàn tất lượt quét. TypeScript và ESLint đạt. Lần đầu ca đổi tài khoản hết 5 giây. Chạy lại toàn bộ Jest cùng giới hạn đạt 392/392 trong 19 bộ. Dùng API mô phỏng, còn nghiệm thu camera APK.

Xem [hai thứ tự tranh chấp trên PostgreSQL 18](DSP-02.md#đổi-người-và-lượt-quét-đầu-chạy-đồng-thời). Không suy kết quả lệnh từ 404.

### Quyền của Courier sau khi đổi phân công

Triết · 16/12 · PR144 · LOCAL/TEST SOURCE/TEST. [JdbcPickupTask](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupTask.java) loại bản cũ ở danh sách, tra chi tiết và định vị lệnh. [JdbcPickupCollection](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupCollection.java) đối chiếu phiên bản mới với toàn bộ lịch sử và mã băm của phân công. [Hợp đồng BC-049](../../../contracts/pickup-collection/README.md#bc-049--đổi-courier-trước-lượt-quét-đầu).

Personal trên PostgreSQL 18 và Spring cô lập. Trước khi đổi, Courier cũ xem được địa chỉ. Sau commit, danh sách trống, mở chi tiết và quét trả RESOURCE_NOT_FOUND. Courier mới đọc đúng hai kiện. Sau SCAN đầu tiên, đổi tiếp bị chặn. Khi COLLECT, hai kiện cùng chuyển sang Courier mới ở custody v1. Station nhận đúng phân công v2, thiếu một lượt quét thì từ chối. Xác nhận đủ và tra biên nhận cho kết quả hai kiện tại Station ở custody v2. Dùng bộ xác minh phiên trong test và mã nhãn tạo từ ID kiện, chưa qua HTTPS hoặc camera Android.

Business đã [xác định lỗi 503 và kiểm lại](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7772889161). Khi thiếu cờ Business, JdbcPilotHandling từ chối ghi Tracking. Với `shipping.pilot.business-intake-enabled=true` trong Spring TEST cô lập, giao dịch xác nhận đủ hai kiện, biên nhận gốc, phát lại và tra cứu đều đạt. Hai holder SITE v2, một sự kiện Tracking của Business và hai mã kiện riêng biệt. Không còn grant thử, container hoặc volume của lượt kiểm. Không thay mặc định hay kích hoạt trên target chung. Còn Notice và nghiệm thu xuyên kênh.

### Từ Courier đến Station trên cùng hai kiện

Triết · 16/12 · [Đối chiếu OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7771399591) · PR144 `61efe846`, PR217 `3eeb0973`, PR218 `c13a91e2`. PostgreSQL 18 cô lập đạt 1/1. Sau COLLECT của Personal, trạm quét một kiện rồi xác nhận thiếu bị từ chối. Cả hai kiện vẫn thuộc Courier v1. Quét đủ, xác nhận, gửi lại, khôi phục và tra cứu cùng một biên nhận. Hộp chờ trống, cả hai kiện thuộc Station v2.

Chỉ sửa mốc bắt đầu trong fixture Network theo giờ PostgreSQL và tăng thời gian chờ Coverage sau lỗi khởi tạo Hub. Không đổi đồng hồ hệ thống. Đã thu hồi hết quyền tạm và xác minh cả hai lượt đều không còn container hay volume của bài kiểm. SHA-256 log đạt `76CA408A0A61AF89B283BB1122B4ED9F8F8EC58E42B94D1976C0BE564FA46F0B`. Controller chạy trong tiến trình với nhãn kiểm thử. Còn nghiệm thu HTTP, camera APK và đối chiếu Customer trên cùng lô.

### Nhận hai kiện trên PostgreSQL 18

Triết · SOURCE/TEST LOCAL/TEST · [Kết quả COLLECT](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770323514).
PR144 `76eedd05`, PR217 `c1f0ad14`, PR218 `68cac06d`. Trên bản ghép
cô lập của [ca phân công](DSP-02.md#phân-công-trên-postgresql-với-workforce-l010),
gọi controller trong tiến trình với hai mã AP-P kiểm thử khớp từng Parcel
của Booking Personal. Hai SCAN trả hai scanId khác nhau, đọc lại khớp từng
kiện. Sau mỗi lượt quét vẫn có 0 holder. COLLECT với cả hai scanId tạo đúng
một proof và hai holder Courier v1 cho đúng Shipment và người được phân công.
Gửi lại và tra theo khóa của từng lệnh đều khớp biên nhận gốc. Inbox rỗng.

Maven 1/1, 0 bỏ qua. Sau thu hồi còn 0 quyền ACTIVE và 0 container/volume
của ca. Chưa kiểm qua HTTP đầy đủ, camera APK hay Station receipt OPS-10.

### Thiếu lượt quét, Business thất bại và thu hồi quyền

Triết · SOURCE/TEST. Cùng ba SHA trên, mở rộng [fixture đã chuyển cho OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7770410856)
trong PostgreSQL 18 tạm. Personal xác nhận khi chỉ mới quét 1/2 kiện bị
STATE_CONFLICT, 0 COLLECT và 0 holder. Sau khi đủ lượt quét, kết quả như trên.
Trong cấu hình test, đổi lịch từ phiên bản 1 có một suất sang phiên bản 2
có hai suất rồi phân công Business. Thất bại SENDER_ABSENT ghi một FAIL,
tra khóa và gửi lại khớp. Đổi lý do cùng khóa bị IDEMPOTENCY_CONFLICT.
Không tự phân công lại, không tạo holder cho Business, inbox đã hết việc.

Hai lượt đầu dừng do kỳ vọng sai về người đọc và phiên. Thu hồi
PICKUP_CONFIRM vô hiệu phiên Courier cũ, đăng nhập lại vẫn bị từ chối tra
FAIL. Dispatcher còn quyền vẫn đọc được biên nhận phân công lịch sử.
Thu hồi PICKUP_ASSIGNMENT_WRITE vô hiệu phiên Dispatcher cũ, đăng nhập lại
cũng bị chặn tra biên nhận này. Chỉ sửa kỳ vọng và bổ sung đăng nhập lại
trong fixture. Lượt cuối 1/1, 0 bỏ qua, 0 quyền ACTIVE và 0 container/volume
tạm còn lại. SHA256 log riêng `2F2DC73A9D67AB82BB4A9B30B29514F2ADF1F6F13DB40FB82A3267874D2A8920`.

### Quét và ghi nhận kết quả trên Mobile

Triết · 16/12 · SOURCE/TEST. Bật giao diện lệnh bằng
`EXPO_PUBLIC_COURIER_PICKUP_COMMAND=1` cùng cờ đọc. Mặc định tắt.
Giao diện dùng bộ đọc nhãn Booking chung với nhận tải Delivery. Chỉ gửi quét
khi ảnh có một mã thuộc đúng kiện chưa quét và đã xóa tệp tạm. Xác nhận lấy
cần đầy đủ ID quét từ server và Courier xác nhận thực nhận. Khi báo thất bại,
chọn một trong bốn lý do đã duyệt. Biên nhận lấy hàng không xác nhận trạm đã nhận.

Mở lại sau mất phản hồi sẽ tra khóa cũ trước. Khi GET trả 404, giữ nguyên
khóa, chỉ cho phép thử lại đúng phân công và ý định ban đầu sau khi người dùng
xác nhận. Không tự POST. Từ chối quyền sẽ ẩn địa chỉ và giữ thao tác chờ đối chiếu.

TypeScript và ESLint đạt. 385/385 Jest gồm 31 Pickup. Camera, mạng và kho khóa
dùng dữ liệu kiểm thử. Xuất Hermes Android với cả hai cờ, SHA256 HBC
`ECCC9CA2C09D1FFBF2A4029A941F3A2F2ED71CD19E6ED4F1FA725E458AD1DDD9`.
Còn kiểm trên APK, nhãn in thật và PostgreSQL cùng lô đến OPS-10.

### Lịch lấy hàng trên Trang chủ Courier

Triết · 16/12 · Mobile SOURCE/TEST. `EXPO_PUBLIC_COURIER_PICKUP_READ=1`
hiển thị lựa chọn Lấy hàng khi phiên hiện hành có Station. Mặc định tắt.
Cờ giao diện không cấp quyền. Giữ luồng Giao hàng khi vào Trang chủ.
Chỉ gọi danh sách khi mở Lấy hàng. Dùng con trỏ của server, mỗi trang 10 nhiệm vụ.
Hiển thị trạm, khung giờ theo múi giờ của slot, số kiện và mã phân công.
Mỗi lần chọn nhiệm vụ, tải mới địa chỉ và trạng thái quét từ server.
Xóa chi tiết khi đổi phiên, đổi phạm vi, ra nền hoặc rời màn hình.

TypeScript và ESLint đạt, 381/381 Jest gồm 27 ca Pickup. Ba ca giao diện kiểm
tra đổi tài khoản, phân trang, từ chối quyền và phản hồi đến sau khi ra nền.
Dữ liệu HTTP trong các ca Mobile là dữ liệu kiểm thử. Còn thao tác quét,
xác nhận, báo thất bại và nghiệm thu trên thiết bị với đúng lô được phân công.

### Đăng ký đọc và ghi Pickup trên Mobile

Triết · 16/12 · SOURCE/TEST. Dùng cấu hình [Booking V89](DSP-02.md#đăng-ký-lịch-sử-phân-công-cho-booking)
và nguồn PickupRequestReads của Orders. Đòi hỏi Native Courier đã được cho phép
trong cùng môi trường, không dùng forwarded headers. Cả hai cờ dưới
`shipping.pilot` mặc định tắt và độc lập.

| Cờ | Phạm vi |
|---|---|
| `courier-pickup-read-enabled` | Danh sách và chi tiết. Không đăng ký bean ghi. |
| `courier-pickup-command-enabled` | Quét, xác nhận, báo thất bại và tra khóa. Dùng khóa CHANGE của Workflow, Network và Coverage của Booking. Không cấp quyền phân công. |

Khi mất cấu hình hoặc sai môi trường, chặn trước khi đọc dữ liệu. Kiểm nhân viên,
trạm, phân công, quyền và biên nhận trong giao dịch của Native Identity.
Chưa bật target. Còn xác nhận lô thật qua HTTPS, Android và Station.

### Danh sách Pickup từ Dispatch

Triết nối `JdbcPickupTask.list` với `currentForCourierSummary` của Nam
(PR218, `638dff27`). Lọc theo Courier và Station còn quyền trước khi phân trang.
Loại các nhiệm vụ có COLLECT, FAIL hoặc đã ghi người giữ kiện. Kiểm tra cả dòng
kế tiếp trước khi cấp con trỏ và đối chiếu lại phạm vi, phiên bản chính sách,
danh sách ngay trước commit. Danh sách không đọc địa chỉ từ Booking.
Thiếu quyền không trả danh sách rỗng. Dòng lặp ở ranh giới trang là lỗi dữ liệu.
Chưa nghiệm thu danh sách có phân công thật trên thiết bị.

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Pickup attempt
- scan
- custody consumer

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/010-pickup-dispatch-execution/spec.md); reuse: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Triết phụ trách nguồn Pickup cho OPS-10.** [Phạm vi LOCAL/TEST đã duyệt](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7757345416) gồm quét đủ nhãn Booking, đúng Courier, phân công và khung giờ, xác nhận thực nhận và thời gian do máy chủ ghi. Không thu ảnh hoặc GPS. Chỉ lần lấy thành công có đủ chứng cứ mới được khởi tạo custody Courier v1. Thất bại giữ nguyên người giữ kiện và không tự phân công lại.

[PickupAssignmentReads.currentForReceiving](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/PickupAssignmentReads.java) đọc trong callback [Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7757301099). Đối chiếu phiên bản request, Station, phân công, lần lấy và bằng chứng đã ghi. So khớp toàn bộ Booking tại thời điểm lấy với nguồn hiện hành, kiểm riêng holder từng kiện. [OPS-10](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/domain/PickupInboundReconciliation.java) kiểm từng lượt quét theo nhân viên, Station, bằng chứng và tập kiện. Không giới hạn giờ nhận tại trạm theo khung giờ lấy. Khi phát lại phải kiểm quyền và đọc lại biên nhận gốc, không chuyển custody lần nữa.

Đã ghép [kiểm mã gốc trong callback của Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7758434896). Trạm kiểm mã quét thực tế của từng kiện bằng quyền RECEIVING. Mã thiếu, thay đổi hoặc tráo giữa hai kiện không thể xác nhận. Lúc Courier lấy hàng dùng quyền COLLECTION riêng.

### Nguồn bằng chứng V89 và bàn giao OPS-10

Triết · 16/12 · LOCAL/TEST · SOURCE/TEST. [V89](../../../app/backend/src/main/resources/db/migration/V89__pickup_assignment_and_collection.sql) liên kết từng lượt quét với đúng Parcel, Shipment, phân công, phiên bản và lần lấy. Kiểm mã băm theo nhãn gốc, chặn dùng nhãn của kiện khác. Khi thành công phải có đủ bằng chứng và người giữ Courier v1 trong cùng giao dịch. Không tạo bằng chứng nhận thành công cho lần lấy thất bại.

[Hợp đồng với Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7762156365) giữ trạm gốc và hai tham chiếu Pickup bất biến. Chỉ V90 xử lý nhận vào Station. [NET-0064](https://github.com/phamquoainam/logistics-capstone-project/blob/70b5fd1b14e4bd2188b9e56c62cf1ea6380cc39d/docs/runbooks/roles-demo.md) cần cả quyền xem và xác nhận cùng SITE_READ tại VT-1. Chưa có quyền trên target hoặc bằng chứng thực nhận từ Android.

### Xác nhận thực nhận theo kiện

[PickupCollection](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/PickupCollection.java) kiểm lệnh mới sau khi xử lý biên nhận theo khóa gốc. Trong currentForCollection, chỉ kiểm mã gốc bằng [Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7758079879) cho đúng cặp Shipment và Parcel đã phân công. Dùng giờ máy chủ từ đầu khung giờ đến trước thời điểm kết thúc. Từng lượt quét phải thuộc cùng Courier, trạm, phiên bản yêu cầu, phân công và lần lấy.

Chỉ cho phép ghi nhận thực nhận khi Courier xác nhận, chưa có người giữ, đủ từng kiện đúng một lần và tập ID khớp hoàn toàn. Các lý do thất bại gồm người gửi vắng, hàng chưa đủ, từ chối giao và không tiếp cận được. Không khởi tạo custody hoặc tự phân công lại khi thất bại. Các kết quả kiểm điều kiện chưa phải biên nhận. Còn kiểm giao dịch thực, audit, IAM và xác nhận Android.

### Khôi phục sau khi mất phản hồi

[PickupCommandHistory](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/PickupCommandHistory.java) kiểm quyền hiện tại của chính Courier trước và sau khi đọc lệnh đã khóa. Trả biên nhận gốc theo trạm, phiên bản yêu cầu, phân công và lần lấy. Không suy ra người giữ hiện tại từ lịch sử. Khi gửi lại, cùng khóa nhưng thay mã, kiện, lý do, xác nhận hoặc tập ID quét sẽ bị từ chối. Lịch sử thiếu hoặc hỏng không cho phép ghi tiếp. Chỉ khi nguồn xác minh khóa chưa dùng mới xét lệnh mới trong cùng giao dịch.

Đã kiểm ở mức mã nguồn. Bộ đọc PostgreSQL phải khóa chung với bên ghi, đối chiếu proof và audit, giữ quyền tới commit và kiểm race cùng rollback. Chưa có kết quả API hoặc Native.

### Gửi lệnh và kiểm biên nhận

Triết · 16/12 · PR144 · SOURCE/TEST. Với lệnh mới, [nguồn tuyến từ Booking](DSP-02.md#tuyến-của-booking-khi-phân-công) dùng đúng phiên bản yêu cầu đang được phân công. Khi tra khóa cũ, chỉ kiểm phiên, quyền, phân công và bằng chứng gốc. Không đòi khung giờ còn mở. Còn kiểm PostgreSQL với lô đã đặt thật, kể cả trường hợp hết giờ hoặc bị thu hồi quyền.

PickupCollection.submit tra lịch sử theo khóa gốc trước khi xét thao tác mới. Gửi lại lệnh khớp chỉ trả biên nhận cũ. Khóa mới đã xác minh phải qua kiểm tra hiện hành, ghi rồi đọc lại đúng kết quả trên cùng giao dịch. Sai biên nhận, quyền bị thu hồi hoặc mất nguồn phải rollback. Không được hiển thị thành công trước khi commit.

Sau khi mở lại, [Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7760818684) đối chiếu từng SHA-256 đã lưu với đúng cặp kiện và Shipment ngay trong callback COLLECTION. Kiểm cả lượt quét dở trước khi nhận mã tiếp theo. Mã bị thay hoặc thiếu provider phải chặn trước khi ghi. Lượt quét mới vẫn dùng mã gốc. Trạm dùng quyền RECEIVING riêng theo [OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7761040704).

Đã kiểm trên Java với kho lệnh thử. [Khóa request](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7761300709) đã kiểm riêng trên PostgreSQL 18. Còn tích hợp giao dịch V88, V89 và kiểm đồng thời trên nghiệp vụ thật, API và Android.

### Đọc chi tiết qua HTTP và Mobile

Triết · 16/12 · SOURCE/TEST. [CourierPickupHttp](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierPickupHttp.java) dùng phiên Native hiện hành, trả GET chi tiết sau commit với Cache-Control no-store và ETag mạnh là phiên bản phân công. Cần profile customer và identity, `shipping.pilot.courier-pickup-read-enabled=true` cùng bean CourierPickupReads đã được cấp nguồn. Mặc định tắt. Đăng ký theo mục trên, chưa bật target. Chỉ phản hồi chi tiết nhiệm vụ mở với state OPEN. Mã phân công không thuộc Courier trả 404, thiếu quyền trạm trả 403 và rollback sau khi dựng dữ liệu trả 503.

[CourierPickupService](../../../app/frontend/mobile/src/features/pickup/courierPickupService.ts) đọc lại theo từng lần chọn. Loại bỏ phản hồi đến muộn sau khi đóng, đổi nhiệm vụ, đổi tài khoản, mất quyền tại trạm hoặc đăng xuất, kể cả khi đã khôi phục phạm vi cũ. [Bộ đọc](../../../app/frontend/mobile/src/features/pickup/courierPickup.ts) kiểm quyền riêng tư qua cấu trúc đóng, đối chiếu phiên bản, trạm, khung giờ, số kiện và tính duy nhất của mã quét. Không đưa địa chỉ vào danh sách hay lưu thiết bị.

[4 ca HTTP](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/web/CourierPickupHttpTests.java) trong 217/217 Java, gồm 8 PostgreSQL và 24 kiến trúc. Kiểm danh mục 8/8. Typecheck và ESLint đạt, [8 ca Pickup](../../../app/frontend/mobile/__tests__/CourierPickup.test.tsx) trong 362/362 Jest. HTTP và Mobile dùng đầu vào kiểm thử riêng. Còn nguồn Booking, quyền thật, danh sách, các lệnh, UI và APK trên cùng lô với OPS-10.

### Chi tiết nhiệm vụ đang mở

Triết · 16/12 · PR144 · SOURCE/TEST. [JdbcPickupTask](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupTask.java) lấy Station và yêu cầu từ phân công đã commit của Courier trong phiên hiện hành. Kiểm SITE_READ và PICKUP_TASK_READ trước khi đọc Orders. [Nguồn địa chỉ của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7766228304) chỉ dùng trong chi tiết. Kiểm phiên bản, dấu băm và toàn bộ kiện dưới khóa. Từ chối khi đã COLLECT, FAIL hoặc có người giữ. Kiểm lại trước commit mà không giữ địa chỉ trong đối tượng kiểm tra. HTTP còn phải đặt no-store.

[Lệnh và khôi phục](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupStationCommands.java) cần thêm PICKUP_CONFIRM. Cả hai dùng phân công gốc, không đọc địa chỉ. Chỉ kiểm điều kiện lấy mới sau khi đối chiếu khóa. Xem [cách khóa và kiểm lại lịch](DSP-02.md#quyền-phân-công-tại-station).

Lượt chọn trên PR144 đạt 196/196 Java, gồm 24 kiến trúc và 8 PostgreSQL 18, không bỏ qua. Kiểm thêm 8/8 ca danh mục. Ca PostgreSQL mới trên V89 xác nhận thiếu phân công thì không đọc được chi tiết, khôi phục hay ghi thất bại. Chưa chứng minh đọc địa chỉ thành công từ Booking thật hoặc thu hồi sau khi lấy trên Android. Cần ghép V90 trước khi kích hoạt. [Demo V2](https://github.com/phamquoainam/logistics-capstone-project/pull/222#issuecomment-7761718350) đạt 10/10 ngoại tuyến, dùng lại 48/48 đầu vào. NET-0064 còn chờ ánh xạ VT-1 và quyền thật.

### Lần lấy do máy chủ xác định

Triết · LOCAL/TEST · SOURCE/TEST. [JdbcPickupCollection](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupCollection.java) chỉ nhận tham chiếu phân công có phiên bản. Hàm requireCommand trả về Courier của phiên đã kiểm tại trạm, gồm cả quyền xác nhận cho đường khôi phục. Kiểm lại sau khi chờ khóa và trong cùng giao dịch. So khớp dấu vân tay phân công, Booking, từng kiện và trạm trước khi xét lịch sử lần lấy.

Lệnh đầu tiên mới có thể tạo mã lần lấy ở máy chủ. Lệnh sau dùng lại đúng mã và phiên bản đã commit. Không chấp nhận nhiều lần lấy, thiếu mốc đầu hay lịch sử chưa commit. Khi đọc lại, chỉ trả UNUSED sau khi xác minh phân công và khóa gốc của Courier. Không tạo lần lấy khi tra cứu. Thiếu mốc Booking hoặc không xác minh được phân công trả UNAVAILABLE.

[Kiểm thử lựa chọn lần lấy](../../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupCollectionTests.java) và [đổi Courier trong lúc chờ khóa](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/PickupRequestLockPostgresCases.java) nằm trong 127/127 ca Java đã qua. Kiểm danh mục đạt 8/8. Chưa có bằng chứng thực nhận kiện.

### Lệnh Pickup và khôi phục biên nhận trên Mobile

Triết · 16/12 · PR144 · SOURCE/TEST. Đường dẫn gốc `/api/v1/courier/pickup-assignments`. [HTTP](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierPickupCommandsHttp.java) dùng phiên Native, cần customer và identity cùng `shipping.pilot.courier-pickup-command-enabled=true` và [CourierPickupCommands](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/CourierPickupCommands.java) do Dispatch cung cấp. Mặc định tắt. Đã có cấu hình bean, chưa kích hoạt target. Kiểm SITE_READ và PICKUP_TASK_READ tại Station cho chính Courier. Ghi và phục hồi lệnh cần thêm PICKUP_CONFIRM. Phản hồi dùng Cache-Control no-store. Chi tiết và biên nhận thành công trả 200 và ETag mạnh của phân công.

[Mobile](../../../app/frontend/mobile/src/features/pickup/courierPickupService.ts) kiểm lại tập kiện và các lượt quét trước khi xác nhận. Khi phục hồi chỉ cần tham chiếu nhiệm vụ đã chọn, khóa gốc và loại thao tác, kèm mã kiện nếu quét hoặc lý do nếu thất bại. Không cần đọc lại địa chỉ hoặc mở lại nhiệm vụ đã đóng. Không tự gửi POST khi GET trả 404. Xem [khôi phục qua lần mở app tiếp theo](#khôi-phục-khi-mở-lại-app).

[Kiểm thử HTTP](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/web/CourierPickupHttpTests.java) dùng phiên mô phỏng, kiểm 9 ca gồm từ chối sai quyền, khóa, dữ liệu và rollback. PR144 đạt 283/283 ca Java, gồm 9 PostgreSQL 18 và 24 kiến trúc. Kiểm danh mục chọn lọc đạt 8/8. [Mobile](../../../app/frontend/mobile/__tests__/CourierPickup.test.tsx) đạt 13 ca Pickup, typecheck và ESLint. Jest lượt đầu 365/367, DEPART quá hạn 5 giây và ARRIVE không thấy nút. Chạy lại không đổi test hoặc timeout đạt 24/24 Handover rồi 367/367 trên cả 18 bộ.

Cây ghép thử với [OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7767360062) và [Quote của Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/e266df67fb791ec1c9ca0c92d1e8834ed88ca982) đạt 288/288 ca Java chọn lọc, gồm 24 kiến trúc. Kết quả này có phần trùng với PR144, chưa chứng minh giao dịch thực từ Booking đến trạm. Chưa nghiệm thu API chạy thật, APK, quyền hay thay đổi custody.

| Phương thức và đường dẫn tương đối | Đầu vào và dữ liệu tối thiểu |
|---|---|
| GET tại gốc | after, limit theo quy ước phân trang Delivery. Lọc trước phân trang. Từng mục gồm assignmentId, assignmentVersion, stationId, slot (start, end, zone), parcelCount và state. Không có địa chỉ. |
| GET /{assignmentId} | Chi tiết thêm shipmentId, parcels gồm parcelId và scanId đã ghi hoặc null. Chỉ trả pickupAddress gồm addressLine, locality và administrativeArea khi nhiệm vụ còn mở và đúng người. Chặn khi thiếu nguồn cần thiết. |
| POST /{assignmentId}/scans | parcelId, shipmentId, barcode của nhãn gốc. Khi thành công trả mã lượt quét đã ghi và mã kiện. |
| POST /{assignmentId}/confirm | received phải là true, scanIds khớp toàn bộ lượt quét của lần lấy. Chỉ xác nhận lấy hàng sau commit. |
| POST /{assignmentId}/failures | reason thuộc SENDER_ABSENT, GOODS_NOT_READY, HANDOVER_REFUSED hoặc INACCESSIBLE. Không tạo người giữ. |
| GET /{assignmentId}/commands/{key} | Tra lại bằng khóa gốc. Trả biên nhận cùng nội dung thao tác đã commit. Không tự tạo lệnh hoặc suy ra xác nhận của Station. |

POST dùng JSON đóng, đúng một Idempotency-Key dạng UUID và If-Match chứa phiên bản phân công trong ngoặc kép. Biên nhận có operationKey, assignmentId, assignmentVersion, kind, recordedAt và kết quả tương ứng (SCAN có scanId và parcelId, FAIL có reason, COLLECT chỉ xác nhận đã nhận hàng). Không trả ảnh, mã nhãn, dấu băm, proof riêng hoặc thông tin liên hệ. Không nhận actor, thời điểm hay ID lần lấy do app gửi.

Xử lý 400 sai dữ liệu, 401 phiên không còn hợp lệ, 403 mất quyền, 404 tài nguyên ngoài phạm vi hoặc chưa đọc được biên nhận, 409 xung đột trạng thái hoặc khóa, 412 phiên bản cũ, 428 thiếu điều kiện và 503 thiếu nguồn. Khi mất phản hồi, giữ khóa và đối chiếu trước khi thử lại. Không coi 404 là đã thất bại hoặc tự đổi khóa. [Phạm vi địa chỉ được duyệt](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7765680510) không cho phép ghi địa chỉ vào log, journal, cache, receipt hay event.

### Đọc bàn giao sau khi đã lấy hàng

Triết · 16/12 · LOCAL/TEST SOURCE/TEST trên [V90 của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7775083954). Dùng đúng station-read.sql ở 3ea5246b giữa station-scope và station-command trong bộ ghép mới. Giữ nguyên EXECUTE. Không thay migration đã áp dụng. Bật riêng `shipping.pilot.courier-pickup-handover-enabled=true` dưới cấu hình đọc Pickup và `EXPO_PUBLIC_COURIER_PICKUP_HANDOVER=1` dưới cờ đọc Native. Mặc định tắt.

Từ Lịch lấy hàng hoặc sau COLLECT, mở **Bàn giao tại trạm**. Chọn trạm khi có nhiều trạm. [Mobile](../../../app/frontend/mobile/src/features/pickup/CourierPickupPanel.tsx) đọc [GET /api/v1/courier/pickup-assignments/handovers](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierPickupHttp.java) với stationId, state PENDING hoặc RECEIVED, after tùy chọn và limit 1–50. Trả stationId, state, items và nextAfter, no-store. Chỉ Courier đã lấy hàng có SITE_READ và PICKUP_TASK_READ hiện hành tại trạm gốc. Đọc và kiểm lại cùng giao dịch tới commit, nguồn thiếu hoặc dữ liệu không khớp phải báo lỗi.

Từng dòng chỉ có assignmentId, assignmentVersion, stationId, parcelIds, collectedAt, receiptId, receivedAt. PENDING yêu cầu bằng chứng đủ kiện đang ở Courier v1, hai trường biên nhận null. RECEIVED đối chiếu biên nhận OPS-10 và movement đủ tập gốc. Không trả địa chỉ, tên nhân viên, khóa lệnh hoặc mã proof.

Java 330/330, gồm hai ca bắt buộc mới trong danh mục CI. Mobile typecheck, ESLint và Jest 406/406. PostgreSQL 18 cô lập 1/1 trong 126,1 giây qua controller trong tiến trình với phiên kiểm thử, nguồn V90 và V92. Personal đổi Courier v2, quét 2/2, COLLECT, nhận thiếu vẫn PENDING, nhận đủ trùng biên nhận trạm và hai SITE v2. Courier cũ không thấy lô. Phát lại và phân trang đạt. Còn 0 grant hiệu lực và 0 container, volume riêng. SHA-256 log `ce5d3f9b81647ed77b6b6a5043e24092b489369396576d0beaf9d0895eb694fb`. Hermes dev `07bdd6e8105fd6e6c8565ff62e579464d276c746f7db09fd819a0d14e18a571d`. Chưa nghiệm thu APK, HTTPS, CI và hậu kiểm.

### Đối soát biên nhận trên Mobile

Triết · 16/12 · LOCAL/TEST SOURCE/TEST. Trong **Bàn giao tại trạm**, chọn **Xem thông tin đối soát** để xem mã trạm và thời điểm UTC gốc. Giữ độ chính xác tới nano giây khi kiểm thứ tự lấy và nhận. Khi đổi danh sách hoặc tải lại lỗi, ẩn kết quả cũ.

[Ứng dụng](../../../app/frontend/mobile/src/features/pickup/CourierPickupPanel.tsx) và [bộ thu TEST](../../../scripts/runtime/pickup_device.py) dùng [Journey của Hoàng tại 5a9500c5](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7776312066). Mỗi lô hai kiện dùng một PickupDevice. Truyền Assigned với station, request và assignment dạng {id, version}, courier, shipment, parcels cùng hạn gốc tính theo giây Unix. Controller riêng phải kiểm READY và APK, dùng MemorySnapshots trước lớp UI với pickup_adb trùng thiết bị được cấp, không lưu XML hoặc ảnh chứa địa chỉ. Khi chạy collectOnDevice, bên cung cấp nhãn trình đúng nhãn Booking theo mã kiện. Courier trực tiếp quyết định và xác nhận COLLECT trong app sau hai SCAN. Dừng nếu mất phản hồi, đối soát trước khi thử lại. Hai lần refreshOnDevice đọc đủ bảy trường trên cùng một dòng trước và sau OPS-10. Java kiểm độc lập với nguồn Station. Không có lệnh mở host hoặc cấp quyền trong bộ thu.

- [Business trên PostgreSQL 18](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7776241614) tại a595dc74 với V90/V92 ghép thử đạt 1/1 trong 110,3 giây. Trước khi bật Business Intake trong fixture TEST, Station trả 503. Khi bật, hai SCAN tra khóa rồi phát lại không ghi trùng, nhận thiếu vẫn PENDING, nhận đủ khớp biên nhận và hai SITE v2. Còn 0 quyền hiệu lực và 0 container, volume riêng. SHA-256 log `a9c16a8b02fe296beed29aea2a06205874c54d637d2fb9820fe0120786597c49`. Runner hiện yêu cầu cohort BUSINESS hoặc PERSONAL và tự chọn cờ tương ứng.
- TypeScript, ESLint, Jest 406/406 và [14 ca Python](../../../scripts/runtime/test_pickup_device.py) đạt. Chạy `python -B -m unittest discover -s scripts/runtime -p test_pickup_device.py`. Đối chiếu riêng cây kết xuất Jest của hai trạng thái qua bộ đọc Python và Java exchange 5a9500c5 đạt, từ chối thiếu biên nhận, sai mã và lệch một micro giây. SHA-256 log `a3fd35a0b3361ff4c6ac78127c13427dae0fd61825147e3d69ee90f68420a766`. Dùng dữ liệu unit test, chưa kiểm đường truyền UIAutomator, kết nối controller với runner, camera và APK thật. Cần CI, SHA ghép cuối, JAR, helperHash và PREPARED mới trước phiên HTTPS.

### Danh sách nhiệm vụ và quyền đọc

Triết · PR144 · SOURCE/TEST. [HTTP](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierPickupHttp.java) chỉ nhận after và limit (mặc định 25, tối đa 50). Thứ tự UUID theo PostgreSQL, nextAfter chỉ được trỏ tới mục cuối của trang đủ số lượng. Không đưa địa chỉ, Shipment hoặc danh sách kiện lên trang. Chỉ trả trang rỗng khi có phản hồi hợp lệ của nguồn. Chưa cấp nguồn thì trả 503.

[Mobile](../../../app/frontend/mobile/src/features/pickup/courierPickupService.ts) từ chối cả trang nếu lộ dữ liệu chi tiết, sai thứ tự, khác trạm hoặc đổi phiên khi đang tải. Typecheck và ESLint đạt. 378/378 Jest, gồm 24 Pickup. 288/288 Java chọn lọc gồm 13 ca HTTP Pickup và 24 kiến trúc. Kiểm danh mục 8/8. HTTP và Mobile kiểm bằng dữ liệu thử. Còn nối nguồn Orders không đọc địa chỉ và kiểm lô thật trước khi bật chức năng. [Hoàng đã xác nhận](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7767892469) phần nhận tại trạm dùng quyền riêng.

### Tương thích HTTP với OPS-10

Triết · PR144 · SOURCE/TEST. [Cập nhật của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7767360062) đã được thử cùng các tệp Quote và Booking của Nam tại e266df67. Khi ghép, giữ `courierAccess` trong DeliveryAssignmentReadsHttp và `expected` ở phạm vi package trong StationDeliveryReleaseHttp. Các hàm đọc query, JSON và khóa dùng chung với OPS-10. Lỗi đọc request của Pickup trả 503 PICKUP_UNAVAILABLE trước khi vào Dispatch.

PR144 đạt 285/285 Java chọn lọc và 8/8 ca kiểm danh mục. Cây ghép thử đạt 313/313 Java gồm 10 CourierPickupHttp, 7 PickupReceivingHttp, 6 StationDeliveryReleaseHttp và 24 kiến trúc. Không cộng dồn hai bộ. Kết quả ở mức mã nguồn, chưa kiểm HTTPS, PostgreSQL dương hoặc APK. [Đề nghị Orders cung cấp danh sách](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7767856853) không dùng quyền đọc địa chỉ.

### Khôi phục khi mở lại app

Triết · PR144 · SOURCE/TEST. [Kho khóa gốc](../../../app/frontend/mobile/src/platform/secure-storage/courierPickupStorage.ts) dùng SecureStore theo tài khoản và API origin. Chỉ giữ một lệnh chưa rõ kết quả cho mỗi cặp này. Lưu và đọc lại trước POST. Chỉ giữ Station, tham chiếu tối thiểu, dấu băm nội dung, tài khoản và origin. Không lưu địa chỉ, nhãn, token hoặc phản hồi máy chủ. Kiểm lại phiên và trạm sau khi chờ lưu. Không cho thao tác mới ghi đè lệnh còn chờ.

Khi đăng nhập lại, `recoverPending()` tra khóa gốc dù nhiệm vụ đã đóng. Chỉ trả thành công khi nhận đúng biên nhận. Nếu gặp 404, giữ khóa và chờ Courier chủ động thử lại cùng nội dung. Xung đột khóa, thu hồi quyền, lỗi mạng hoặc phản hồi sai vẫn giữ khóa. Với lỗi nghiệp vụ STATE_CONFLICT hoặc phiên bản PRECONDITION_STALE do máy chủ xác nhận khi gửi, giải phóng lệnh bị từ chối.

Typecheck, ESLint và [20 ca Pickup](../../../app/frontend/mobile/__tests__/CourierPickup.test.tsx) trong 374/374 Jest đạt. Đã kiểm bằng kho mô phỏng, gồm đổi tài khoản và origin, hai màn hình cùng gửi, đăng xuất lúc lưu, mất phản hồi và mở lại. Chưa có bằng chứng SecureStore trên APK. Cần nối màn hình với khôi phục sau đăng nhập, trước khi thực hiện nhiệm vụ mới.

### Ghi và đọc lại lệnh trên PostgreSQL

Triết · 16/12 · SOURCE/TEST. [JdbcPickupCollection](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupCollection.java) dùng khóa CHANGE sau khi xác minh Courier, Site và phiên. Cần lần BOOK gốc và phiên bản đã phân công từ Orders, cùng [phân công DSP-02](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7764147906) đã commit. Lần lấy do máy chủ xác định. Khóa lệnh theo Courier xuyên các trạm. Lệnh mới kiểm toàn bộ nhãn qua Orders, chỉ lưu mã băm. Khi khôi phục, kiểm quyền và biên nhận gốc dù người giữ đã thay đổi.

[Kiểm tra hai kết nối](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/PickupRequestLockPostgresCases.java) xác nhận không thể lấy lại khóa đang giữ, không ghi khi thiếu nguồn và vẫn rollback khi lớp gọi bắt lỗi thu hồi quyền. Trên PR144 đạt 125/125 Java và 8/8 ca kiểm danh mục. Bản thử ghép riêng bốn tệp SQL của Hoàng với trigger v1 đạt 129/129, gồm nâng cấp, kiểm tra quyền và Intake. Đã cập nhật kỳ vọng quyền theo cột trong ca nâng cấp V43 trên cây thử. Các ca trùng nhau, không cộng dồn.

Trước commit, đối chiếu lại đúng lệnh và các lượt quét bằng kết nối đã khóa. Không gọi lại đối tượng Identity hoặc Orders đã hết hạn sau callback. Nguồn cấp quyền vẫn phải duy trì kiểm tra riêng tới commit. Xem [kiểm tra rollback](DSP-02.md#rollback-khi-lớp-gọi-bắt-lỗi). Giữ [ranh giới với OPS-10](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7764403537). JDBC không ghi trực tiếp người giữ hoặc đọc hai cột bằng chứng riêng. Thiếu người giữ Courier v1 cho bất kỳ kiện nào thì giao dịch xác nhận phải rollback. Đã tách [trigger v1 và quyền theo cột](../../../contracts/pickup-collection/README.md) cho Hoàng ghép ở V90. Cần tích hợp [bản sửa Inventory](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7764785231), nguồn Booking thật, đăng ký runtime, kiểm thành công và tranh chấp trên cùng lô. Chưa nghiệm thu API, Mobile hoặc Station.

### Lô dùng chung với nhóm

Theo [Roles & Demo Data Pack V2](https://github.com/phamquoainam/logistics-capstone-project/pull/222#issuecomment-7761262505), NET-0055 kiểm yêu cầu chờ lấy, NET-0064 kiểm nhận tại trạm. APD-003 là lô Business Pickup hai kiện riêng. Dùng đúng namespace, phiên bản đã đặt, Courier và quyền trạm được cấp trên target. Giữ APD-001 cho Nam. Danh bạ và đầu vào ngoại tuyến không thay thế quyền, lượt quét hoặc chứng cứ.

Triết giữ [V89 sau V88 của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7757716611) cho DSP-02/CUR-05. Hoàng phụ trách nhận về trạm ở V90. Đã kiểm SOURCE/TEST. Còn nguồn giao dịch CUS-06, IAM hiện hành, API, thao tác Android và biên nhận thật của trạm. Kết quả đối chiếu đủ tập chưa phải biên nhận.


### Báo thất bại sau một lượt quét

Triết · 16/12 · LOCAL/TEST SOURCE/TEST. Ca Business trên PostgreSQL 18 cô lập với V89, V90 ghép thử và V92 đổi Courier. Sau khi chỉ quét một trong hai kiện, COLLECT bị từ chối với STATE_CONFLICT. Không có bản ghi lệnh cho khóa này. FAIL với lý do GOODS_NOT_READY tạo đúng một biên nhận. Tra khóa và phát lại trùng kết quả. Đổi lý do trên cùng khóa bị chặn. Courier trước không đọc được biên nhận. Không còn việc mở, không có custody, bàn giao, mục chờ nhận ở trạm hay phân công tự sinh.

Lần đầu mở lại chi tiết sau FAIL trả 403 dù Courier vẫn có quyền tại trạm. [Bộ đọc nhiệm vụ](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcPickupTask.java) kiểm thêm COLLECT hoặc FAIL đã commit đúng mã phân công, phiên bản, Shipment và Courier sau khi xác minh Station. Nhiệm vụ đã đóng nằm ngoài tập OPEN nên trả 404. Không thay đổi đường khôi phục biên nhận, kiểm tập kiện và kiểm đến commit.

Chạy lại cùng ca qua controller Spring trong bản sao kiểm thử đạt 1/1, 196,2 giây. Không còn grant hoạt động, container hoặc volume của lượt. SHA-256 log trước sửa `940233097bd1a373df5e7cb128da4336ec8e296392196b5c723177d5fc4d8099`, sau sửa `69802de2dc2966770da003896773d5e9cf5abeea3ea90d7b66dcbb7d181de768`. Đây là bằng chứng cho N01, N03 và N05 ở tầng controller và DB. Chưa qua HTTPS và Android. [Bản ghép camera](https://github.com/phamquoainam/logistics-capstone-project/commit/5f781284f31898cb3b0e2cf098ce68207d99da7a) dùng V88–V90, chưa có sửa này hoặc V92.

Hồi quy Pickup và hai bộ kiến trúc trên source PR144 đạt 280/280. SHA-256 log `7df70edca6c9cb16817b917f0268b2494efe8c8a2ca9ae61d03ed5e6040bf0f7`.

<a id="pickup-receipt-slot"></a>
### Kiểm tra thời điểm trên biên nhận Pickup

[PR #144 · 6b781af6b](https://github.com/phamquoainam/logistics-capstone-project/commit/6b781af6be3975366de58513780e19e5274fce70) · SOURCE_READY. Mobile đối chiếu giờ máy chủ trên biên nhận SCAN, COLLECT và FAIL với khung giờ phân công gốc theo V89. Chấp nhận đúng giờ bắt đầu, loại đúng giờ kết thúc. Khi giờ sai, ứng dụng giữ lệnh chờ đối chiếu bằng khóa gốc, kể cả sau khi đổi token. Không dùng đồng hồ thiết bị.

Lệnh trực tuyến chỉ giữ khung giờ trong bộ nhớ. SCAN ngoại tuyến dùng khung giờ trong dữ liệu đã mã hóa khi còn dữ liệu đó. Sau khi khởi động lại với lệnh trực tuyến hoặc khi nội dung SCAN đã bị xóa theo hạn, máy chủ kiểm tra khung giờ lịch sử. Không lưu thêm dữ liệu.

Đã tái hiện năm ca lỗi trước sửa. Sáu ca hồi quy gồm cả đổi token. TypeScript, ESLint trên bốn tệp và Jest 740/740 đạt. Ghép riêng [c484e487a](https://github.com/phamquoainam/logistics-capstone-project/commit/c484e487a326b37bf1d50a351b1d67b21041a6ce) rồi 6b781af6b vào [#217 · d819bb7fe](https://github.com/phamquoainam/logistics-capstone-project/commit/d819bb7fedf8d91cdd416324075ae5e23c1b68e2) đạt TypeScript và Jest 449/449. Còn kiểm APK với camera, đồng bộ lại và biên nhận Station trên cùng lô.

### Đối chiếu Android với bản ghép M5.1

[PR217 5f781284](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7778240968) · Node 24.13.0, npm 11.6.2, SDK tạo từ source cùng SHA. TypeScript, ESLint, Jest 392/392, trust 29/29, Python 14/14 đạt. SHA-256 log kiểm Mobile `f6d0538f35fa7d3f3500cda51e617ac752e2b9025f655a5c5eea315eff2eaed8`. Gói Android dev có đủ bốn cờ Pickup READ, COMMAND, OFFLINE, HANDOVER. Đã kiểm các định danh màn hình trong gói và biên dịch Hermes với SHA-256 `01a98ea97a5e677c3a764a42b7965c7bff03bfff2a3f1600c6355645519b892a`.

Kiểm riêng đường đọc giao diện qua ADB trên máy ảo Android 36.1 tạm, 720 × 1280. Hai lần đọc Settings qua /dev/tty thành công, mỗi lần 57 phần tử trong RAM. Đã đóng máy ảo và máy chủ ADB riêng. Chưa có APK gắn với PREPARED hoặc thao tác ArgoPost trên thiết bị ở mốc này.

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
| CUR-05-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo pickup request CUS-06 và phân công DSP-02; app scan 2 kiện, xác nhận nhận hàng, mở màn bàn giao và Station Inbound khi OPS-10 có. | Pickup attempt và holder Courier đúng; danh sách bàn giao exact; Station receipt chỉ xuất hiện sau OPS-10. |
| CUR-05-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ hoàn tất khi đủ điều kiện policy; failure giữ custody cũ; status bàn giao lấy từ server; Không báo Station đã nhận trước OPS-10 |
| CUR-05-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Pickup attempt và holder Courier đúng; danh sách bàn giao exact; Station receipt chỉ xuất hiện sau OPS-10. |
| CUR-05-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Pickup attempt và holder Courier đúng; danh sách bàn giao exact; Station receipt chỉ xuất hiện sau OPS-10; không tạo thêm side effect khi chỉ đọc. |
| CUR-05-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thiếu proof bắt buộc | Không ghi pickup thành công |
| CUR-05-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sai assignment | Backend từ chối |
| CUR-05-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Báo pickup thất bại | Không chuyển custody như nhận hàng |
| CUR-05-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Retry complete | Không lặp attempt/event |
| CUR-05-N05 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Chưa có OPS-10 receipt | Không hiện Station đã nhận |

**Toàn bộ negative coverage gốc cần bảo toàn:** Thiếu proof, sai assignment, pickup thất bại hoặc retry; Station không được báo đã nhận trước xác nhận OPS-10.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Thiếu proof hoặc sai địa điểm bị chặn.
- [ ] Pickup thất bại không tạo custody.
- [ ] Station nhận được exact set và receipt hợp lệ khi tích hợp OPS-10.
- [ ] Pickup attempt và holder Courier đúng; danh sách bàn giao exact; Station receipt chỉ xuất hiện sau OPS-10.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cur-05).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tự xác nhận Station đã nhận; OPS-10 là đầu ra E2E, không phải prerequisite viết module này.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)


<a id="a313"></a>
### A313 · Chọn tab Lấy hàng có nhãn Android lặp ở parent và child

Đưa nguyên patch A293 đã [bàn giao](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7911308560)
và được [Hoàng kiểm ngoại tuyến](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7911549258)
vào source canonical PR144. Driver chỉ chọn parent khi đúng hai node
cùng nhãn Lấy hàng, một parent clickable và một child trực tiếp không
clickable, toàn bộ bounds của child nằm trong parent. Hai nút độc lập,
hai node clickable, nhãn tách rời hoặc nằm ngoài nút tiếp tục bị từ chối.
Giữ nguyên kiểm phiên, source, deadline và các bước quét, xác nhận.

Trên source cũ với test mới, module driver có một lỗi trong 25 ca.
Sau ghép đúng patch, ba module Python observer/Pickup đạt 95/95,
bao gồm các ca clipped-header POD/COD của E311. Chỉ gọi ADB mô phỏng,
không mở thiết bị, tạo lệnh SCAN/COLLECT hoặc đổi custody.

A1487 đã đóng trước khi có XML tại tab này, nên chưa xác định đây là
nguyên nhân dừng lượt đó. Còn kiểm trên Android với nhãn Booking thật,
hai lượt quét, COLLECT và biên nhận Station cùng lô được duyệt.
Không đổi #217, C270, APK hoặc lịch Android đã ghim của Hoàng.
