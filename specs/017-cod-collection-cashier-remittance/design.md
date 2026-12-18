# Design 017 — cod-collection-cashier-remittance

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## FIN-02 · phạm vi kỹ thuật được duyệt

Ngày 16/12/2026 Nam duyệt [đề xuất FIN-02](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7758129132)
cho SOURCE/TEST LOCAL/TEST, mặc định tắt. Dùng migration tiến sau khi đối chiếu
V88–V90. Phạm vi này thay phần chờ quyết định bên dưới chỉ với các mục sau.

| Nguồn | Ràng buộc bắt buộc |
|---|---|
| `pricing.pilot_quote.cod_selection` | JSONB nullable bất biến cho Business Drop-off mới. Chốt số VND, policy/version và hiệu lực. Dùng ACL hiện tại, giữ quyền cột consumed. Nhãn COD mới chỉ báo có thu hộ, giữ mã kiện và cước UNPAID. Không in thông tin liên hệ hoặc số tiền, không thay đổi nhãn cũ. |
| `finance.cod_obligation` | Một nghĩa vụ trên mỗi Shipment COD, ghi nguyên tử cùng Booking và nguồn V69/V71 đúng phiên bản mới. Giữ nguyên dữ liệu cũ. |
| `orders.cod_delivery_attempt` | Một lần giao chung đã xác minh. Liên kết từng attempt và POD V74. Kiểm đúng phân công, Release, Courier và holder. |
| `finance.cod_collection` | Một biên nhận thu thành công và nghĩa vụ Courier duy nhất cho mỗi nghĩa vụ COD. Thời gian UTC của server. |
| `finance.cod_collection_item` | Mỗi kiện đúng một liên kết đến lần giao và POD đã qua scanner. Đối chiếu chính xác toàn bộ tập kiện trước khi ghi. |

Chỉ SELECT/INSERT trên bốn bảng append-only mới. Dùng FK, UNIQUE, CHECK,
index theo phạm vi và guard INVOKER. Thu hồi PUBLIC, kiểm quyền kế thừa,
không quyền cấp lại, SDEF, EXECUTE mới hoặc quyền mới trên bảng cũ.
Dùng khóa giao dịch hiện có. Bổ sung guard Business và terminal qua migration
tiến để chặn hoàn tất COD bằng nhánh non-COD. Lỗi bất kỳ phải rollback cả
biên nhận, nghĩa vụ Courier, hoàn tất từng kiện, audit và event.

Giữ `SITE_READ`, `DELIVERY_ASSIGNMENT_READ`, `DELIVERY_CONFIRM`. Chỉ Courier
đang được phân công trên đúng trạm và đã xuất giao, có thêm
`COD_COLLECTION_READ` hữu hạn tại trạm mới thấy số tiền, VND, phương thức
và phiên bản trong chi tiết. Ghi cần thêm `COD_COLLECTION_CONFIRM` độc lập,
kiểm lại tới commit. Replay kiểm đúng actor còn quyền và binding gốc.
Không sao chép ảnh, địa chỉ hay PII. Không mở rộng quyền xem địa chỉ,
Tracking hoặc Notice. Không cấp grant thật, cài đặt trên 19443/5743,
mở phiên, thu tiền thật, nộp quỹ, quyết toán hoặc triển khai Production.

### FIN-02 · ghép SQL sau V90

Nam phụ trách V91 cho SOURCE/TEST LOCAL/TEST. Ghép theo thứ tự
[SQL nghĩa vụ và biên nhận](../../contracts/cod-collection/booking-and-receipt.sql)
rồi [phạm vi Station](../../contracts/cod-collection/station-scope.sql)
trong **một giao dịch Flyway**. Giữ hai tệp ngoài thư mục migration khi
chưa tích hợp V88–V90. Không chạy từng lệnh autocommit hoặc áp lên target chung.

Nam đã duyệt [FIN02-V91-OWNER-DDL](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7774393919)
ngày 16/12/2026 cho thử nghiệm cô lập. Hai owner NOLOGIN chỉ nhận CREATE
tạm trên schema của mình trong lúc thay thân hàm hiện có. Thu lại ngay sau
từng nhóm. Nếu có CREATE từ trước hoặc còn quyền sau khi thu lại, hủy giao dịch.

| Owner | Schema | Hàm giữ nguyên ABI, chủ sở hữu, search_path và quyền EXECUTE |
|---|---|---|
| `identity_staff_writer` | identity | `prepare_workforce_site_change` |
| `dispatch_network_writer` | dispatch | `grant_workforce_site`, `guard_operational_site_assignment` |

Giữ 31 mã của V90 và chỉ thêm hai mã COD nêu trên. Kiểm tra mục đích
COURIER cả lúc cấp và khi đọc lại biên nhận. Phải có intent Workforce, hạn
hữu hạn và đúng STATION đang hoạt động với SITE_READ và LINEHAUL_RECEIVING.
Hub có cùng khả năng vẫn bị từ chối. Biên nhận cũ không gia hạn quyền.
So sánh ACL, membership và owner trước và sau nâng cấp. Thử rollback khi
từng owner còn giữ CREATE, rồi [kiểm tra bằng runtime](../../contracts/cod-collection/verify-runtime.sql)
trên PostgreSQL 18 cô lập.

Bản thử ghép V88 và V89, rồi private-storage, station-scope, station-read,
station-command của #217, initial-holders của #144 và orders-tracking của #218
trong một V90. Dùng V91 như trên, chạy Flyway cài mới
và nâng cấp từ V90, validate và migrate lại. Dùng runtime chạy kiểm tra SQL trên
DB thử có Booking Business và Personal non-COD được tạo bằng luồng ứng dụng.
Khối cuối của `verify-runtime.sql` yêu cầu ít nhất một báo giá Business
Drop-off đã dùng để đặt đơn. Môi trường chỉ có Pickup có thể kiểm Workforce
và ACL riêng, còn thiếu ca kiểm tra báo giá cho đến khi có dữ liệu phù hợp.
Các phép thử Quote hợp lệ hủy trong giao dịch con. Không dùng dữ liệu thử để
chứng minh một lần thu, POD hay biên nhận kinh doanh.

Pricing lưu `amountVnd` dạng số nguyên, `currency`, `policyVersion`,
`environment`, `validFrom` và `validUntil` UTC trong `cod_selection`.
Booking sao đúng dữ liệu đã chốt vào `codSelection`. Ghi nghĩa vụ cùng giao
dịch với biên nhận, cước UNPAID và các nguồn đầu tiên của từng kiện. V69 dùng
tham chiếu `BUSINESS_COD_CASH_V1` phiên bản 1 cho COD mới. V71 giữ nguồn Assignment
và Terminal đúng môi trường. Hợp đồng non-COD cũ giữ nguyên. Guard V74 kiểm
tham chiếu này theo Quote và nghĩa vụ, giữ các kiểm tra gốc về nguồn, quyền,
Release, POD và thứ tự sự kiện.

Mỗi lần thu gắn với một lần giao chung độc lập. Dùng các lần giao V74 từng kiện,
kết quả Terminal, biên nhận xác nhận tiền mặt và toàn bộ liên kết kiện trong cùng
giao dịch. Chỉ công bố kết quả sau commit. Khóa truy hồi theo Courier, môi trường
và khóa gốc. Không suy ra số đã nộp từ biên nhận thu. SQL không thay việc kiểm
quyền qua Identity, phân công, người giữ, policy và xác nhận thực tế của Courier
trong workflow.

### Báo giá và đặt đơn Business Drop-off

Trên nguồn thử V91, `BusinessQuotes.Request.codAmountVnd` chỉ xuất hiện khi
người lập đơn chọn COD. Hàm băm yêu cầu giữ dạng cũ với đơn thường và phân
biệt việc thay số tiền hay bỏ COD. `BusinessCodQuotePolicy.pricing` kiểm tra
đúng người tạo, tổ chức, Facility, đủ quyền và kỳ hiệu lực trước khi Pricing
ghi số đã chốt cùng báo giá. Khi phát lại, đọc lại báo giá gốc sau kiểm quyền.
Khi sử dụng báo giá, đối chiếu lại phiên bản và thời hạn. Thiếu policy thì chặn.

`JdbcBusinessShipments` chỉ đưa `codSelection` vào snapshot riêng của đơn.
JSON trả về từ Quote và Shipment thông thường không chứa trường này.
`JdbcDeliveryRestrictionReads` dùng policy COD riêng để khởi tạo V69, kiểm
lại tới commit. Reader xác định điều kiện giao non-COD vẫn từ chối snapshot
COD. Hai nhánh dùng chung cước và quy trình tạo Shipment, không chuyển đổi
đơn thường thành đơn thu hộ. Các constructor hiện hành mặc định tắt COD.

Trên nhánh FIN-02, cấu hình `shipping.pilot.cod-booking-enabled` mặc định tắt,
độc lập với cờ thu tiền. Cần PostgreSQL, Identity, sandbox LOCAL/TEST, cấu hình
Dispatch COD và policy hợp lệ. Catalog Business cung cấp `codMaximumVnd` khi
khả dụng. Chỉ POST báo giá Business Drop-off nhận `codAmountVnd` tùy chọn.
Khi chọn thu hộ, phản hồi riêng của báo giá trả số VND đã chốt ngoài snapshot
sau kiểm tra đúng người tạo và quyền trên cơ sở. Không đưa số COD vào cước.
Thay số tiền hoặc bỏ thu hộ cần báo giá mới. Booking chỉ nhận `quoteId`.
[BusinessCodBooking](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/BusinessCodBooking.java)
khớp báo giá đã sử dụng với snapshot, khởi tạo cùng biên nhận và kiểm lại
phiên bản policy đến commit. Lệnh được phục hồi qua biên nhận cũ không tạo
nguồn hay nghĩa vụ mới.

### Chọn luồng theo Shipment trước POD

Trong LOCAL/TEST, dùng cùng điều kiện kích hoạt với GET COD.
`GET /api/v1/courier/delivery-assignments/{assignmentId}/shipments/{shipmentId}/collection-mode?assignmentVersion={version}&parcelId={releasedParcelId}`
chỉ trả 200 với `Cache-Control: no-store` và đúng năm trường
`assignmentId`, `assignmentVersion`, `shipmentId`, `parcelId`, `mode`.
Không trả số tiền, chứng từ hay thông tin người nhận.

- Mobile chọn một kiện đã xuất giao và còn do Courier giữ trong từng Shipment.
  Một phân công có thể chứa nhiều Shipment khác loại. Đối chiếu cả bốn khóa và
  chỉ chấp nhận đúng hai giá trị bên dưới. Không dùng lại kết quả để cấp quyền ghi.
- `NON_COD` cần Booking đúng định dạng, nguồn V69 hiện hành và không bị chặn,
  V71 chưa hoàn tất, cùng xác nhận Release của kiện và quyền giao tại Station.
  Không yêu cầu quyền đọc tiền cho Shipment này.
- `COD` cần đủ mọi kiện của Shipment trong cùng phân công và Release, đúng
  Courier, Station, quyền đọc COD, Booking và khoản chờ thu khớp GET COD.
  Tiếp tục đọc khoản thu qua GET COD. Chỉ được gửi xác nhận thu sau đủ POD.
- Lỗi HTTP, kết quả thiếu, không khớp, hết quyền, thiếu nguồn hay giá trị lạ
  đều chặn luồng. Kiểm tra lại nguồn và quyền trong giao dịch đến commit.
  Không suy loại từ việc chưa có POD hay yêu cầu thu bị từ chối.

### Ghi nghĩa vụ và đọc khoản chờ thu

Với Booking COD mới, sau khi kiểm tra replay và ghi cước, gọi
`FreshDeliveryBaselineWorkflow.initializeFreshCod` trong giao dịch gốc.
Orders cấp `BookingView` cho đúng biên nhận. Dispatch khởi tạo nguồn phân công
trước khi `BusinessObligations.CodBookings.recordFresh` ghi đúng một nghĩa vụ.
Kiểm tra lại quyền, policy hiện hành, số tiền từ Quote đã dùng và toàn bộ kiện
trước và sau INSERT. Thiếu callback V71 hoặc ghi trùng phải làm giao dịch thất
bại. Khi đã có biên nhận Booking, chỉ đọc lại theo khóa gốc sau khi kiểm quyền.

`CourierCodCollections.PendingReads.readPending` cần `PendingAccess` do workflow
cấp trên cùng kết nối READ COMMITTED. Workflow giữ khóa và kiểm tra quyền, phân
công, lần xuất, custody, policy và Booking đến commit. Finance đối chiếu
`BookedLoad` với nghĩa vụ và kiểm tra lại trước commit. Chỉ trả `Pending` khi
khớp toàn bộ kiện và chưa có biên nhận thu. Khi không xác minh được, không hiển
thị số tiền hoặc cho thu. Truy hồi biên nhận theo khóa gốc dùng luồng riêng.

`CourierCodDelivery.released` đối chiếu các kiện của một Shipment trong
phân công hiện hành. Mỗi kiện phải có bằng chứng xuất giao cùng movement,
đúng Courier và trạm, phiên bản custody bằng phiên bản lúc phân công cộng một.
Tập này vẫn phải khớp toàn bộ Booking ở Finance mới được hiện số tiền.
Đọc khoản chờ thu không yêu cầu POD và không cho phép xác nhận thu.

Trong callback còn hiệu lực của Orders và Dispatch, `CourierCodPending.read`
kiểm quyền READ của Courier tại trạm trước khi gọi `PendingCodBookings.findReleased`.
Đối chiếu tổ chức, người đặt, kho, bản chuẩn bị, báo giá và khóa Booking từ
biên nhận Orders. Mỗi kiện cần nguồn V69 hợp lệ theo policy COD đang áp dụng.
Kiểm lại trên cùng kết nối trước commit. Chỉ tập con thực sự của Booking
mới trả INCOMPLETE. Kiện lạ, mã trùng, nguồn thiếu hoặc policy đổi làm
phép đọc thất bại. Chỉ chuyển số VND đã đối chiếu cho Finance khi đủ kiện.
Không yêu cầu POD để xem khoản chờ thu. Quyền này kết thúc cùng callback
và không dùng được để ghi khoản thu hay lấy biên nhận cũ.

### Khôi phục biên nhận thu theo khóa gốc

Sau khi mất phản hồi, Workflow cấp `OriginalAccess` trong giao dịch Native
READ COMMITTED. Kiểm tra đủ năm quyền của CONFIRM tại đúng trạm, kể cả khi
không còn giữ kiện. [Finance](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcOriginalCodReceipts.java)
tìm theo Courier, môi trường và khóa gốc. Chỉ biên nhận đã xác nhận tiền mặt
đủ số VND từ nghĩa vụ mới cung cấp mã lần giao chung và mã nghĩa vụ cho Orders.
Thiếu nguồn trả `SOURCE_UNAVAILABLE`. Không lấy mã từ client, mở lại custody
hoặc khởi tạo lần thu mới qua đường đọc này.

**Ranh giới giữa thu và nộp quỹ.** READ COMMITTED vẫn thấy dòng vừa ghi
trên chính kết nối đó. Finance đánh dấu mã khoản thu trên giao dịch trước khi
ghi V91. Chỉ lệnh thu được tự kiểm đúng khoản vừa ghi trước commit. Chặn tra
khóa gốc, kể cả gọi lồng trong callback hoặc qua instance khác, trước khi
chuyển dữ liệu sang Orders hay trả biên nhận. V96 cũng loại khoản tạm trước
khi khóa để nộp quỹ. Rollback không tạo khoản có thể nộp. Sau commit phải tra
trong giao dịch mới với quyền hiện hành, đúng người và đúng chứng từ.

[CourierCodRecovery](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CourierCodRecovery.java)
chỉ chạy trong callback của [CourierSites.CodStations](../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/CourierSites.java).
Dispatch kiểm tập quyền hữu hạn tại Station đang hoạt động theo thao tác READ
hoặc CONFIRM, kiểm lại phiên bản trạm và từng quyền tới commit.
Workflow lấy Courier và môi trường từ phiên Native, yêu cầu CONFIRM khi
khôi phục. Phạm vi đọc biên nhận kết thúc cùng callback và không trao
quyền giao kiện hay ghi bằng chứng. Thiếu bên cấp quyền thì giữ chức năng tắt.

[Orders](../../app/backend/src/main/java/com/elogistic/backend/orders/api/OriginalCodDeliveryReads.java)
đối chiếu toàn bộ kiện của Shipment với lần giao chung V91, phân công và
phiên bản, lần xuất tại trạm, từng lần giao V74, POD đã kiểm tra và nguồn
Terminal mới nhất. `CourierCodDelivery.originalLoad` ghép theo mã kiện.
Finance so sánh chính xác từng liên kết, kiểm quyền trên biên nhận trước
khi trả bản gốc. Nguồn dữ liệu và kiểm tra quyền riêng của bên cấp phải
có hiệu lực đến commit. Nếu phát lại lệnh với nội dung khác, trả xung đột
theo `CodCollectionCheck`. Biên nhận không xác nhận đã nộp quỹ.

#### Đọc và xác nhận thu COD trên Courier Mobile

[CourierCodHttp](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierCodHttp.java)
dùng đường dẫn `/api/v1/courier/delivery-assignments/{assignmentId}/shipments/{shipmentId}/cod`
cho Business Drop-off LOCAL/TEST. Hai thao tác đều cần phiên Courier hiện hành,
đúng phân công, đúng trạm và đúng phạm vi. Kết quả thành công trả 200 và
`Cache-Control: no-store`. Không đưa mã POD, số tiền hoặc khóa gốc vào URL.

- GET chỉ nhận `?assignmentVersion={version}`, không body. Trả
  [Amount](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierCodResponse.java)
  và ETag là phiên bản nghĩa vụ trong dấu nháy kép. App kiểm tập parcelIds,
  VND và SIMULATED_CASH. Trước khi đủ POD, cặp attemptId và attemptVersion
  chưa có giá trị. Chưa cho xác nhận. Đọc lại sau khi đủ bằng chứng từng kiện.
- POST không query. Gửi đúng tám trường và hai header theo mục dữ liệu xác nhận.
  Trả cùng kiểu Receipt với đường tra lệnh gốc. Khi mất phản hồi, dùng POST
  `/cod/receipt` với lệnh gốc. Không đổi khóa hoặc tạo lần thu khác để khôi phục.
  Nếu cả nhóm đã giao, đường xác nhận chỉ được tra lại biên nhận. So khớp toàn bộ
  nội dung và quyền CONFIRM trước khi trả. Nhóm chỉ hoàn tất một phần bị chặn.

[CourierCodOperations](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CourierCodOperations.java)
dùng một giao dịch READ COMMITTED. Orders khóa theo thứ tự toàn bộ kiện của
Booking, kiểm lại từng bằng chứng Release và cùng movement. Dispatch xác minh
Courier và tập kiện trong Assignment. Finance lấy số tiền từ nghĩa vụ, kiểm
Booking, khóa lệnh và nghĩa vụ, ghi cả nhóm giao V91 cùng POD từng kiện V74
và biên nhận độc lập. Kiểm lại policy đến commit. Không chuyển sang đã nộp quỹ.

SOURCE/TEST mặc định tắt. Ngoài cấu hình tra lệnh gốc, yêu cầu
`shipping.pilot.cod-collection-enabled`, nguồn Delivery và quyền ghi giao hàng
theo policy hiện hữu. Ghép đúng một CodStations với CodDispatchConfiguration.
Không tự bật các cờ trên target chung. Cần kiểm PostgreSQL, HTTPS và Native
trên cùng lô trước khi nghiệm thu.

#### Tra lệnh gốc từ Courier Mobile

`POST /api/v1/courier/delivery-assignments/{assignmentId}/shipments/{shipmentId}/cod/receipt`
chỉ tra biên nhận. Gửi lại **đúng** JSON, If-Match và Idempotency-Key của lệnh gốc
theo mục dưới qua HTTPS Native. Không query. Giữ khóa và POD ngoài URL và log.
Không dùng endpoint này để gửi lệnh thu. Cờ tra biên nhận riêng không bật đường đọc khoản chờ thu hoặc ghi thu.

[Workflow](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CourierCodReceiptLookup.java)
lấy trạm từ nhóm giao gốc V91 theo Courier đã đăng nhập, môi trường,
phân công gốc và Shipment. Chỉ dùng kết quả nội bộ để kiểm đủ năm quyền hiện hành
tại đúng trạm trước khi tra biên nhận. Kiểm lại toàn bộ nhóm, từng POD, phiên bản
và lệnh gốc. Không yêu cầu phân công đang hoạt động hay còn giữ kiện đã giao. Đọc từ
Finance và Orders theo khóa gốc. Chỉ trả DTO Receipt đã đối chiếu toàn bộ
sau commit, HTTP 200, Cache-Control no-store. Phản hồi 409 nếu lệnh khác,
400 hoặc 428 nếu sai dữ liệu hoặc thiếu If-Match. Khi phiên, quyền, nguồn,
policy hoặc liên kết không còn xác minh được, chặn kết quả. 503 hoặc mất
phản hồi chưa cho phép thu lại. Giữ lệnh để tiếp tục tra.

SOURCE/TEST mặc định tắt. Cần cấu hình CodDispatch hiện hành, profile postgres,
`shipping.pilot.cod-recovery-enabled` riêng, nguồn delivery-completed đang bật,
policy POD và đúng một CourierSites.CodStations từ Dispatch. Thiếu provider
thì không thể khởi tạo khi bật. Không đăng ký writer hay thay đổi quyền.
Cần ghép V90 với DDL thử V91 và kiểm Native, HTTPS cùng PG18 trước nghiệm thu.
Kiểm thử JDBC cô lập không thay thế nghiệm thu Booking, Courier và từng POD.

### Dữ liệu xác nhận từ Courier

[CourierCodSubmission](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierCodSubmission.java)
là bộ đọc yêu cầu SOURCE/TEST để Mobile và Backend kiểm tra cùng một nội dung.
Tra receipt dùng chung bộ đọc. Dùng quy tắc UUID và số nguyên của CUR-04. Chọn đúng
`assignmentId` và `shipmentId` của vận đơn, không chọn riêng từng kiện.
Gửi một `Idempotency-Key` UUID gốc và một `If-Match` là phiên bản nghĩa vụ
trong dấu nháy kép. Không có query. JSON tối đa 65.536 byte, đúng tám trường.

| Trường | Kiểm tra |
|---|---|
| `assignmentVersion` | Phiên bản phân công hiện hành |
| `obligationId` | Mã nghĩa vụ Finance của đúng vận đơn |
| `attemptId`, `attemptVersion` | Lần giao chung do máy chủ cấp. App không tự sinh hoặc ghép từ thời gian |
| `receivedVnd` | Số nguyên dương do Courier xác nhận, khớp số VND phải thu từ Finance |
| `delivered`, `cashConfirmed` | Hai xác nhận độc lập, cả hai phải là boolean true |
| `pods` | Mảng các cặp `parcelId`, `podId` khớp toàn bộ tập đã được duyệt. Không trùng mã, không phụ thuộc thứ tự |

Không nhận thông tin actor, trạm, số tiền phải thu, kết quả scanner hoặc
quyền từ client. Trường lạ, trùng, sai kiểu hay xác nhận thiếu trả 400.
Thiếu If-Match trả 428. Sau kiểm quyền với nguồn hiện hành, phiên bản
hoặc tập bằng chứng không khớp trả 412, số tiền khác trả 409. Chỉ dùng
`bind` cho lần thu mới. Khi mất phản hồi, tra biên nhận gốc trước. Thiếu
nguồn giữ trạng thái chưa xác minh và chặn thu lại.

### Kiểm tra đủ kiện trước khi xuất giao

[CodDispatchChecks](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CodDispatchChecks.java)
dùng `PendingCodBookings.BeforeRelease` và `BusinessObligations.CodDispatch`
trong cùng giao dịch READ COMMITTED. Chỉ cấu hình cho Business Drop-off COD
LOCAL/TEST với chính sách `BUSINESS_COD_CASH_V1` đang hiệu lực.

1. Từ một kiện được trạm xác nhận đang giữ, `requiredGroup` đọc danh sách
   kiện gốc kể cả khi nằm ngoài trang. Danh sách chỉ dùng để kiểm tra nội bộ.
   Chỉ kết quả rỗng đã xác minh mới chuyển về quy trình non-COD hiện có.
   Lỗi nguồn phải chặn xét giao.
2. Operations xác minh từng kiện ở cùng trạm cuối, đã nhận thật, đúng tuyến,
   không vướng sai lệch, V71 và phân công phù hợp với bước hiện tại. Giữ
   quyền và bằng chứng đang giữ kiện đến hết giao dịch. Chỉ đưa cả nhóm
   vào danh sách có thể phân công khi tất cả điều kiện đều đạt.
3. Gọi `requireComplete` với đúng một vận đơn và toàn bộ kiện ở cả ba bước
   xét giao, phân công và xuất trạm. Orders khóa theo thứ tự ID, đối chiếu
   biên nhận Booking, V69 và phiên bản chính sách. Finance khóa nghĩa vụ
   ở chế độ chia sẻ, đọc lại sau khi chờ khóa và trước commit. Phải khớp
   khoản chưa thu, không trả số tiền cho người điều phối. Không dùng kết quả
   trên giao diện làm quyền ghi. Một phân công và một lần xuất phải bao gồm
   trọn nhóm. Consumer chịu trách nhiệm kiểm tra và ghi hai thao tác này.

#### Cấu hình nguồn chung trước Release

[CodDispatchConfiguration](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CodDispatchConfiguration.java)
ghép một `CodDispatchChecks` cho Pool và Release. Assignment nhận cùng hai phương thức
qua `DeliveryAssignmentGroups`. Không ghép thêm bean ở từng consumer. Orders dùng
`JdbcDeliveryRestrictionReads` với `codRestrictionPolicy`, Finance cấp duy nhất port
`BusinessObligations.CodDispatch` từ `JdbcCourierCodPending` cho bước này.

- Mặc định không đăng ký. Chỉ dùng profile `customer` và `identity`, rollout
  `customer.rollout=SANDBOX`, không kèm `prod` hoặc `production`. Dưới prefix
  `shipping.pilot.`, cần `environment` LOCAL hoặc TEST, cấu hình V69/V71 đang bật
  và đúng reference/version. Chỉ bật `cod-dispatch-enabled` trong TEST cô lập đã
  sẵn sàng, với `cod-policy-reference=BUSINESS_COD_CASH_V1` và hai Instant UTC
  `cod-policy-from`, `cod-policy-until` trùng snapshot, gồm đầu và loại cuối.
  Không có thời hạn mặc định. Không đặt giá trị bật trong repo.
- Nếu yêu cầu bật mà policy sai, dừng khởi tạo. Orders kiểm lại policy cho COD
  trong giao dịch đến trước commit. Lỗi nguồn hoặc sai tập kiện chặn thao tác.
  Chỉ kết quả rỗng đã xác minh ở bước tra nhóm mới đi luồng non-COD.
- Cần schema V91 thử nghiệm theo thứ tự nêu ở trên. Kiểm Spring với DataSource thử
  chứng minh cách nối và điều kiện bật. Vẫn cần kiểm PG18 với dữ liệu hợp lệ,
  tranh chấp, rollback và thu hồi. Cấu hình này không bật Quote, Booking, endpoint
  thu tiền, ghi nhận đã giao hoặc cấp quyền trên môi trường chung.

### Xác nhận giao cùng biên nhận thu

[CourierCodConfirmation](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CourierCodConfirmation.java)
nhận phạm vi đã cấp cho Courier, phân công, lần xuất và quyền giữ từng kiện.
`JdbcCodDeliveryAttempts.preview` xác định lần giao từ các bằng chứng hiện
hành của máy chủ, gồm từng POD hợp lệ. Không ghi dữ liệu khi xem trước.
Khi xác nhận, kiểm lại tập kiện, số tiền, phiên bản, POD và khóa gốc.
Orders hoàn tất từng kiện và nhóm giao trong cùng giao dịch với biên nhận
Finance. Lỗi bất kỳ phải rollback toàn bộ. Khi mất phản hồi, đối chiếu
biên nhận gốc trước khi xét lệnh mới. Không suy ra việc thu tiền từ POD.
Hai đường tích hợp này cần được ghép vào workflow thực và nghiệm thu riêng
trên Portal và Native trước khi kích hoạt.

### Ghi biên nhận COD theo vận đơn

[JdbcCourierCodCollections](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcCourierCodCollections.java)
xử lý một lệnh trong giao dịch READ COMMITTED do workflow mở. Sau khi kiểm đủ
năm quyền CONFIRM, Finance khóa theo môi trường, Courier và khóa gốc, rồi
khóa nghĩa vụ. Đọc lại sau cả hai khóa. Nếu đã có khóa gốc, chỉ trả biên nhận
đã kiểm quyền và khớp nguyên lệnh. Biên nhận thiếu liên kết hoặc sai số tiền
làm giao dịch thất bại. Khóa mới cũng phải tìm được đúng nghĩa vụ chưa thu.

Khi thu mới, đối chiếu Booking với nghĩa vụ, phiên bản, đủ kiện, POD và xác
nhận tiền độc lập. Chỉ khi khớp mới gọi `CollectionAccess.completeDelivery`
trên chính kết nối đang giữ khóa. Orders chịu trách nhiệm ghi các lần giao
V74 và nhóm V91. Finance đọc lại nhóm, ghi số tiền từ nghĩa vụ và từng liên
kết kiện, lần giao, POD. Đọc lại toàn bộ biên nhận và giữ kiểm tra riêng tới
commit. Lỗi sau khi bắt đầu ghi đánh dấu rollback cả giao dịch. Thời điểm
thu do PostgreSQL cấp. Workflow phải duy trì kiểm tra riêng của các nguồn
sau khi callback công khai kết thúc. Adapter chưa đăng ký vào HTTP.

## Construction

BE: Collection contract trước L015; remittance/allocation/shift/variance.

[Quy tắc Business COD](spec.md#thu-hộ-business-bằng-tiền-mặt-mô-phỏng) được biểu diễn qua [CourierCodCollections](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CourierCodCollections.java). Finance lấy số tiền và phiên bản từ nghĩa vụ COD, Orders xác minh tập kiện gốc và POD, Dispatch xác minh phân công, xuất giao và holder. Workflow phải ghép các nguồn trên cùng giao dịch được cấp quyền, kiểm tra lại tới commit. `Evidence.attempt` là tham chiếu chung cho lần giao của vận đơn, cần nguồn thật liên kết từng POD. Không gộp các lần giao độc lập dựa trên thời gian hoặc Courier trùng nhau. Giữ nguyên luồng hoàn tất non-COD theo từng kiện.

`Pending` chỉ xuất hiện khi đã xác minh phạm vi Business, policy, phương thức và nguồn hiện hành. Thiếu kiện trả `INCOMPLETE`, thiếu nguồn trả `SOURCE_UNAVAILABLE`. Cả hai chặn thu và hoàn tất. `CodCollectionCheck.MATCH` chỉ xác nhận dữ liệu đã đối chiếu khớp. Provider còn phải xác minh nguồn, giữ khóa theo nghĩa vụ và khóa lệnh, bảo đảm tính duy nhất, ghi nguyên tử với giờ máy chủ và khôi phục biên nhận gốc sau khi kiểm quyền. Các kiểu Java nội bộ không phải DTO công khai hoặc bằng chứng quyền.

[CourierCodView](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/CourierCodView.java) kiểm tra kết quả đã khóa trong đúng giao dịch và luồng thực thi. Khi còn phải thu, đối chiếu phân công, quyền giữ kiện và từng phiên bản custody. Sau giao hàng, chỉ cho phép đọc lại biên nhận gốc khi đúng phạm vi và còn quyền trên biên nhận đó. Kiểm tra lại trước khi trả kết quả và đóng callback kể cả khi có lỗi. Provider vẫn phải xác thực trước truy vấn, khóa nguồn và duy trì kiểm tra riêng đến commit. Chưa kích hoạt API đọc số tiền.

[CourierCodDelivery](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CourierCodDelivery.java) đối chiếu trước khi thu mới. Một phân công xuất giao có một movement theo V73, từng kiện có phiên bản custody sau xuất từ 2 trở lên. Đối chiếu đúng Courier, trạm, phiên bản phân công, từng cặp Shipment và Parcel, từng POD đã chấp nhận và nguồn giao còn ở revision ban đầu chưa hoàn tất. Kiểm lại hiệu lực của toàn bộ bằng chứng trong cùng giao dịch sau khi đọc kiện cuối. Không gọi lại bước này khi khôi phục biên nhận đã thu.

Bộ đối chiếu chỉ nhận dữ liệu do workflow đã xác minh. Nguồn Orders phải ràng buộc lần giao chung với từng POD và lần giao từng kiện độc lập với lệnh thu. Chỉ so mã POD từ chi tiết V74 không chứng minh được điều đó. Phải giữ khóa Orders cho cả tập trước Dispatch, kiểm quyền đến commit và ghi cùng giao dịch. Không lồng các lệnh hoàn tất non-COD từng kiện. Chưa có provider cho lần giao chung hoặc quyền ghi.

[BusinessCodQuotePolicy](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/BusinessCodQuotePolicy.java) dùng lại scope Business hiện hành. Kiểm `shipment.draft.read`, `shipment.draft.write`, `shipment.quote`, `shipment.book` và `shipment.finance.read` trên cùng phạm vi ở cả hai bước. Đối chiếu tài khoản hiện hành với người tạo báo giá theo điều kiện của Pricing khi dùng Quote. Nhân viên khác cùng Merchant và Facility có đủ quyền vẫn không được dùng thay. Bản `BUSINESS_COD_CASH_V1` chỉ được chọn khi có cấu hình hợp lệ. Khóa lựa chọn theo tổ chức, Facility, preparation/version, Quote và policy. Booking mới chỉ nhận số tiền từ lựa chọn đã lưu phía máy chủ. Luồng khôi phục kiểm quyền và biên nhận gốc trước khi xét điều kiện tạo mới.

Khi tạo nghĩa vụ mới, gọi [BusinessCodQuotePolicy.requireFreshTerms](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/BusinessCodQuotePolicy.java) trong callback Orders `TerminalDeliveryFacts.BookingView`. Đối chiếu khóa Booking, vận đơn đã sử dụng Quote, tổ chức, kho, người lập, phiên bản preparation trước khi đặt, số tiền và policy đã chốt. Đối chiếu số thứ tự và kích thước từng kiện với Quote và snapshot, sau đó kiểm đúng tập ID trong biên nhận và nghĩa vụ, độc lập với thứ tự UUID. Thiếu callback, nguồn hoặc quyền thì phải từ chối cả giao dịch. Phép kiểm chỉ so sánh các nguồn do từng domain cấp. Thử nghiệm PostgreSQL cô lập đã kiểm tra việc tạo nghĩa vụ cùng giao dịch Booking. Không chạy bước tạo mới khi khôi phục biên nhận.

[CodCollectionCheck.compareCount](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CodCollectionCheck.java) chỉ đối chiếu từng biên nhận với số thực đếm và phần đã phân bổ từ nguồn có thẩm quyền. FIN-03 phải kiểm tra Cashier, ca, trạm, người khai, khóa và nguồn hiện hành trước khi ghi. Việc so sánh không phát sinh receipt, quyền hay thay đổi số dư.

<a id="fin03-cashier-count"></a>

### FIN-03 · Kiểm đếm theo từng khoản

[CashierRemittanceReads](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CashierRemittanceReads.java) đọc danh sách đề nghị theo ca. [JdbcCashierRemittanceReads](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcCashierRemittanceReads.java) nhận actor và quyền `CASHIER_HISTORY` từ bên cấp quyền, tìm đúng một ca còn hiệu lực ở Station. Thiếu ca khác với một ca hợp lệ chưa có đề nghị. Kiểm lại phiên bản ca và phân công dưới khóa chia sẻ, giới hạn trang 1–100 dòng. Lọc theo Courier và theo khoản chờ, khớp hoặc chênh lệch. Đổi bộ lọc thì bắt đầu từ trang đầu. Con trỏ phải thuộc tập đang được phép xem. Trang được đọc lại trước commit, không dùng thay sổ đóng ca.

Mỗi đề nghị lấy đủ số dòng gốc. Chưa có biên nhận thì không có số thực đếm. Khi đã đếm, giữ tổng đã nhận, được phân bổ, còn thiếu, thừa và số khoản chênh lệch riêng biệt. Mỗi trang mang `Page.totals` của toàn ca, tính từ sổ gốc trong cùng giao dịch và kiểm lại trước commit. Bộ lọc người nộp, trạng thái và con trỏ chỉ giới hạn các dòng hiển thị. Tổng phải nộp bằng số đang chờ kiểm đếm cộng phần đã phân bổ và phần thiếu đã xác nhận. Tổng thực đếm bằng phần đã phân bổ cộng phần thừa. Khi chưa có khoản được đếm, Web hiển thị dấu gạch ngang cho thực đếm và phân bổ. Khi xem lịch sử, máy chủ đối chiếu tổng với biên nhận đóng ca. Các số này chỉ dùng để xem, không cấp quyền đóng ca. Đóng ca làm mất hiệu lực màn hình thao tác. Tra lệnh gốc sau đóng vẫn dùng quyền lịch sử và chứng từ của đúng phiên bản.

Khi mất phản hồi đóng ca, `CashierRemittanceReads.recoverClosing` tìm chứng từ
bằng khóa gốc và thông tin ca ngay trước khi đóng. Chỉ dùng actor đã xác minh
với quyền đọc hiện hành của thu ngân tại trạm. Đối chiếu đúng giao dịch đóng,
hai phiên bản liền nhau, người phụ trách, phân công và khoảng thời gian. Tính
lại tổng từ sổ gốc và so với bản chốt tới commit. Khớp thì trả tham chiếu ca
đã đóng cho `history`. Không cần trình duyệt giữ từng khoản tiền, bằng chứng
người cầm tiền hoặc bản tổng kết. Không dùng kết quả này để khẳng định nội
dung lệnh gửi lại trùng khớp. Đối chiếu toàn bộ nội dung vẫn dùng
`JdbcRemittanceClosures.recover`. Thiếu hoặc sai khóa thì chờ xác minh,
không gửi lệnh đóng khác.

Khi xem ca đã đóng, Web dùng riêng `history` với phiên bản đóng trên biên nhận. Finance kiểm quyền đọc hiện hành của đúng thu ngân tại trạm, phiên bản phân công và hai mốc giờ. Máy chủ tìm phiên bản liền trước của cùng ca để đọc đề nghị và biên nhận kiểm đếm. Trang trả về vẫn gắn với phiên bản đóng. Khoản chờ chỉ hiển thị để đối chiếu. Nếu thiếu nguồn lịch sử hoặc nhận sai phiên bản, Web ngừng hiển thị dữ liệu và cho tải lại lịch sử, không chuyển sang ca đang mở.

[Sổ ca](../../app/frontend/web/src/customer/CashierJournal.tsx) giữ bộ lọc và trang khi thu ngân quay lại từ phiếu. Mỗi lần quay lại phải đọc lại nguồn. Quyền xem cho phép tra danh sách, thiếu quyền đếm thì ẩn thao tác mở phiếu. [Đối chiếu dữ liệu](../../app/frontend/web/src/customer/cashier-journal-data.ts) kiểm tra ca, người nộp, chứng từ, thứ tự trang, tổng tiền và phần thiếu, thừa riêng. Chỉ hiển thị phiếu chờ khi chi tiết mới đọc khớp dòng đã chọn. Không rời phiếu bằng nút về danh sách trong khi đang gửi hoặc chưa xác minh được kết quả.

[Phiếu kiểm đếm](../../app/frontend/web/src/customer/CashierCountSheet.tsx) nhận đề nghị đã được Finance xác minh. [Dữ liệu đối chiếu](../../app/frontend/web/src/customer/cashier-count-data.ts) gắn từng khoản vào ca, phân công, Courier và chứng từ thu. Thu ngân nhập số tờ, phần lẻ hoặc xác nhận rõ số 0. Bảng giữ riêng thiếu và thừa ngay cả khi tổng khớp. Đổi phiên bản ca hoặc thay tập khoản phải nhập lại.

<a id="fin03-v91-receipt"></a>
**Đối chiếu chứng từ khi nộp và đếm.** Trong TEST cô lập, `submitVerified` và `countVerified` kiểm quyền tại trạm nộp, khóa ca và từng khoản trước khi đọc chứng từ Finance. Chỉ tra khóa gốc từ đúng khoản đã thu của Courier. [RemittanceDeliveryEvidence](../../app/backend/src/main/java/com/elogistic/backend/finance/api/RemittanceDeliveryEvidence.java) nối với `CourierCodDelivery.remittance` và `JdbcOriginalCodDeliveryReads.forRemittance`. Orders tìm trạm giao gốc từ đúng vận đơn, Courier, lần giao và nghĩa vụ. Không dùng trạm nộp làm trạm giao, không dùng quyền Cashier để tra biên nhận trên API của Courier.

Đối chiếu từng Parcel, POD và lần giao với biên nhận, giữ kiểm tra riêng của hai nguồn đến commit trên cùng kết nối. Thiếu khoản, sai bằng chứng hoặc mất quyền phải hủy giao dịch. Chỉ trả kết quả nộp hoặc đếm theo phạm vi tương ứng. Không chuyển khóa thu gốc, POD hoặc bằng chứng nội bộ sang Web hay Mobile. Chưa đăng ký bean hoặc kích hoạt API.

`JdbcRemittancePostings.pendingCount` phục vụ đọc một đề nghị đang chờ. Finance kiểm quyền đọc của Cashier theo Station, người được phân công, phiên bản và thời hạn ca. Khóa chia sẻ trên ca, đọc lại toàn bộ dòng và giữ kiểm tra đến commit. Không trả đề nghị đã đếm. Quyền đọc không cho phép xác nhận hoặc đóng ca. Việc xác nhận phải nạp và đối chiếu lại nguồn trong giao dịch ghi riêng.

Khi chưa rõ kết quả ghi, chỉ tra lệnh gốc và kiểm toàn bộ mệnh giá theo từng khoản. Đổi thứ tự dòng không đổi nội dung. Sai khóa, số lượng hoặc mệnh giá đều chặn báo thành công. Khi bị từ chối hoặc hết ca, ẩn dữ liệu. Thành phần này chỉ giữ lệnh trong bộ nhớ khi đang mở. Adapter phải giữ lệnh gốc trước khi gửi, khôi phục sau gián đoạn và kiểm quyền hiện tại khi tra. [Kiểm thử Edge](../../app/frontend/web/ui-unit-tests/cashier-count.spec.ts) dùng dữ liệu thử cô lập. Trong TEST cô lập, [kết nối từ Sổ nộp COD](#fin03-cashier-count-http) chỉ hiện khi bật riêng tính năng kiểm đếm.

[CashierDenominations](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CashierDenominations.java) áp dụng [quy tắc mệnh giá](spec.md#fin03-simulated-vnd-1) sau khi kiểm tổng. Khi lưu, giữ đúng mười số lượng nguyên theo thứ tự mệnh giá tăng dần, bắt đầu bằng phần lẻ, điền 0 cho mệnh giá không có. Mảng thiếu phần tử, NULL, âm, phần lẻ từ 1.000 trở lên hoặc sai tổng đều bị từ chối.

Theo [quyền tại trạm](spec.md#fin03-workforce), workflow chọn thao tác trong [`finance.api.RemittanceAccess`](../../app/backend/src/main/java/com/elogistic/backend/finance/api/RemittanceAccess.java). Workforce xác minh phiên, Station hoạt động, hạn, phiên bản quyền và thu hồi. Finance đối chiếu phân công V96, phiên bản ca, từng khoản và người nộp trên cùng kết nối. Khóa trước khi ghi. Mỗi bên giữ kiểm tra riêng tới commit, kể cả khi callback đã kết thúc. Không dùng quyền hoặc hành động do client khai, không dựng bảng ca bên Identity. Chỉ thử cô lập cho tới khi có issuer và quyền kích hoạt tương ứng.

**FIN03-SHIFT-ISOLATED-2** · [V96.1](../../app/backend/src/test/resources/cod-remittance-migration/V96_1__cod_cashier_assignment.sql)
nối tiếp V96 trên sáu bảng thử, giữ nguyên ACL. Phiên bản ca tăng từng thao tác
`ASSIGN`, `REASSIGN`, `OPEN`, `CLOSE`. Chỉ đổi Cashier mới tăng phiên bản phân công
và phải có mã lý do. Mọi đề nghị đã ghi đều chặn đổi, kể cả sau kiểm đếm.
Dòng cũ thiếu thao tác chỉ giữ làm lịch sử, không được mở hoặc nộp tiếp.

[CashierShiftAccess](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CashierShiftAccess.java)
kiểm quyền trước đọc. Sau khóa ca, Finance cung cấp toàn bộ người phân công
theo thứ tự phiên bản, giữ cả lần lặp. Chỉ phân công đầu tiên có lịch sử rỗng.
Identity đối chiếu từng người và cả quản lý đang phân công với người nhận ca
qua định danh gốc. Kiểm đếm cần đồng thời hai bằng chứng COUNT của
CashierShiftAccess và RemittanceAccess. Mỗi bên giữ kiểm tra riêng tới commit
trên cùng giao dịch, không dùng lại callback đã hết hiệu lực.

[JdbcCashierShiftCommands](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcCashierShiftCommands.java)
gắn khóa gốc với môi trường và actor. Chỉ định dùng khoảng giờ UTC chính xác đến
microsecond. Đổi người hoặc mở ca dùng đúng hai phiên bản ca và phân công.
Đọc lại sau khi khóa theo ca, Cashier và phân công. Khóa trùng chỉ trả biên nhận
gốc sau khi kiểm quyền và nội dung. Lệnh nộp dùng cùng khóa ca nên nếu đã có
đề nghị thì đổi người bị từ chối. Mọi chứng từ nhận tiền trong V96 đều cần đề nghị.
`openings()` lấy bằng chứng mở từ phiên bản hiện hành dưới khóa ca. Đọc lại
biên nhận kiểm đếm cũ vẫn chỉ yêu cầu quyền đọc hiện hành và nội dung gốc.
Không dùng biên nhận đó làm quyền ghi.

Trước mở, `CashierRemittanceReads.assigned` chỉ trả thông tin ca đang trong
khoảng hiệu lực của đúng Cashier tại trạm. Khóa chia sẻ và đọc lại phiên bản
phân công trước khi trả và trước commit. Chỉ chấp nhận ASSIGN hoặc REASSIGN
trên V96.1. Mở thành công phải tải lại qua `current`. Không tái dùng phiên bản
chờ mở cho sổ ca, nộp hoặc đếm.

Trong giao dịch ghi, PostgreSQL có thể đọc ngay dòng vừa thêm. Finance đánh
dấu phiên bản ca, đề nghị và biên nhận đếm đang ghi trên tài nguyên giao dịch
gốc. Chỉ bên ghi được đối chiếu chính bản ghi tạm của mình. Không dùng chúng
để mở sổ, lập phiếu, tra biên nhận hoặc xác nhận lại. Sổ và bản đối chiếu
đóng ca tính tổng toàn ca, nên phải chặn cả khi bộ lọc ẩn dòng đang ghi.

Các lệnh phân công, đổi, mở và đóng ca cùng khóa theo người thao tác và khóa
lệnh gốc trước khi đọc chứng từ. Sau khi chờ, đọc lại bằng câu lệnh mới tại
`READ_COMMITTED`. Hai lệnh đóng giống nhau chỉ nhận cùng biên nhận đã commit.
Khóa ghi của ca phân định kiểm đếm với đóng ca. Nếu đóng trước, không được
ghi nhận thêm tiền. Nếu kiểm đếm trước, bản đối chiếu cũ mất hiệu lực.
Chỉ trả kết quả cho người dùng khi giao dịch thành công. Nếu mất phản hồi,
tra lại trong giao dịch mới với quyền hiện hành và nội dung gốc.

Trong [provider đóng ca](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcRemittanceClosures.java),
`reviewVerified` lập bản đối chiếu. Khi đóng mới, `closeVerified` giữ khóa ghi
của ca, so toàn bộ khoản với bản đã xem và xác minh lại chứng từ V91 cùng
bằng chứng giao hàng của Orders qua `RemittanceDeliveryEvidence`. Kiểm từng
khoản theo Courier, phiên bản phân công giao, số phải nộp và chính sách.
Với mỗi khoản chờ, [CashierShiftSummary.pendingItem](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CashierShiftSummary.java)
đối chiếu hai khai báo theo trạm, ca và phiên bản phân công, đề nghị, khoản thu
và đúng hai chủ thể. Hai bên không khớp hoặc cùng chưa rõ thì giữ `UNKNOWN`.
Cả ba kết quả đều giữ nguyên nghĩa vụ và cần đối chiếu. Phép so sánh này chỉ
xử lý dữ liệu đã xác thực. [V96.2](../../app/backend/src/test/resources/cod-remittance-migration/V96_2__cod_pending_holder_statement.sql)
triển khai phần lưu trữ của [quyết định A](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7830471790).
Chỉ trong PostgreSQL TEST cô lập. Mỗi bên ghi một khai báo bất biến trên từng
dòng đề nghị, gắn với phiên bản ca đã mở qua khóa ngoại, nằm trong cùng khóa
giao dịch ca với đếm và đóng. Khóa nội dung là bộ đề nghị, khoản, bên và
kết luận đã lưu nguyên vẹn. Không có quyền sửa, không suy ra receipt đếm.
Khi hai bên khớp thì bằng chứng giữ tiền là ID khai báo của Cashier sau
kiểm cả cặp. UNKNOWN vẫn kiểm đủ cặp dù V96 yêu cầu proof ID rỗng.

Bốn POST JSON theo hai tiền tố `/api/v1/courier/sites/{stationId}/remittances`
và `/api/v1/finance-operations/sites/{stationId}/remittances`, mỗi bên có
`/holder` và `/holder/receipt`. Chỉ TEST, mặc định tắt, HTTPS, CSRF, no-store,
không query. Cả khi tra lại sau đóng ca phải giữ [quyền hiện hành của bên khai](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7830572328).
[RemittanceHolderHttp](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/RemittanceHolderHttp.java)
yêu cầu `shipping.pilot.remittance-holder-enabled=true` trong TEST và issuer độc lập.
Route Courier dùng SUBMIT, route Cashier dùng CLOSE cho cả hai thao tác.
Web cần thêm `RemittanceWorkflow.HolderAdmission.bind(operation, station, key)`.
Identity đối chiếu POST thật DECLARE hoặc RECEIPT, đúng trạm, khóa gốc,
phiên, origin và CSRF trước khi trao CashierAdmission cho đúng yêu cầu.
Không dùng phiên đọc Journal hay route chốt ca để khai hoặc tra người giữ tiền.
Thiếu adapter này phải giữ tắt tính năng. Chờ ghép [Identity](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7831899307).
Gửi cùng `Idempotency-Key` UUID và JSON gốc khi tra cứu. Body chỉ gồm
`shiftId`, `shiftVersion`, `shiftAssignmentId`, `shiftAssignmentVersion`,
`requestId`, `collectionId`, `holder` (COURIER, CASHIER hoặc UNKNOWN).
Dùng UUID chuẩn và version nguyên dương. Chỉ trả khai báo của chính actor
(`holder`), `receiptId` và `recordedAt` UTC. Không tiết lộ bên kia.
Sai dữ liệu trả 400, hết phiên 401, thiếu quyền 403, xung đột khai báo 409,
không xác minh được biên nhận 503. Nếu mất phản hồi chỉ tra khóa và nội dung cũ,
không tự gửi lại, đổi khóa hoặc tạo lưu trữ Mobile. Không suy ra giao dịch thất bại.
[RemittanceHolders.Issuer](../../app/backend/src/main/java/com/elogistic/backend/finance/api/RemittanceHolders.java)
gắn hành động, actor, Station và quyền trong callback của RemittanceWorkflow.
Trong `People.requireDistinct`, gọi `withHolder` cho đúng cặp do Finance đọc,
kiểm qua `pair.requireDistinct` ngay trong callback và giữ guard riêng đến commit.
Kiểm người gốc khác nhau trên dòng đã khóa đến commit. Trong TEST, bật `VITE_CASHIER_HOLDER=TEST` cùng phiếu kiểm đếm để
thu ngân khai theo từng khoản. Không chọn sẵn người giữ. Mất phản hồi thì
khóa thao tác ghi và chỉ tra đúng biên nhận. Khi bật cùng chức năng đóng ca,
Web kiểm mã khoản, số phải nộp và kết luận được phép xem của từng dòng chờ.
Finance kiểm lại cả hai khai báo và danh tính trên từng dòng đã khóa khi
duyệt và xác nhận. Thiếu một bên thì chặn. Hai bên khai khác nhau hoặc
cùng chưa rõ thì giữ UNKNOWN, không xác nhận nộp tiền.
Chứng cứ người giữ khoản chờ phải được kiểm lại độc lập. Thiếu nguồn hoặc
thu hồi quyền trước commit thì hủy giao dịch. Sau commit, `recover` chỉ tra
đúng biên nhận và nội dung gốc theo quyền lịch sử hiện hành.

`JdbcRemittanceClosures.preview` chỉ chiếu bản đã đối chiếu sang thông tin
ca, tổng toàn sổ và các khoản chờ gồm mã khoản thu, người giữ theo loại và
số phải nộp. Tách số chờ khỏi số thiếu và không bù trừ số thừa. Không đưa
mã bằng chứng giữ tiền, lịch sử kiểm đếm riêng hoặc POD vào bản xem trước.

[CashierClosing](../../app/frontend/web/src/customer/CashierClosing.tsx) mở từ sổ ca
khi nguồn cấp thao tác đóng đúng phân công. Trước xác nhận, đối chiếu tổng của
toàn ca, từng khoản chờ và người giữ tiền với dữ liệu máy chủ. Bỏ qua bộ lọc
danh sách. Nếu tổng đã thay đổi thì tải lại sổ. Chỉ máy chủ được xác thực và
lưu kết quả đóng ca. Không gửi số tiền trên giao diện làm căn cứ ghi.

Adapter phải lưu liên kết ca, thu ngân và khóa lệnh trước khi gửi. Khi kết quả
chưa rõ, kể cả sau khi tải lại, chỉ tra lệnh gốc qua `recoverClosing` theo quyền
hiện hành. Chỉ nhận đúng phiên bản đóng liền sau phiên bản đã đối chiếu. Lỗi
tải lịch sử chỉ cho tải lại lịch sử. Đây là giao diện SOURCE/TEST cô lập,
chưa kích hoạt endpoint hay cấp quyền thao tác.

[CashierOpening](../../app/frontend/web/src/customer/CashierOpening.tsx) dùng nguồn nội bộ
của sổ ca. Chỉ hiển thị thao tác khi nguồn cấp lệnh cho đúng phiên và phân công.
Adapter phải lưu liên kết khóa gốc trước gửi và chỉ cấp tra cứu khi chưa rõ kết quả.
Kiểm biên nhận theo khóa, người, trạm, phân công, giờ ghi và phiên bản ca kế tiếp.
Tải lại sổ qua nguồn hiện hành trước khi hiển thị khoản nộp. Không phát lại lệnh
khi tra cứu hoặc tải sổ lỗi. Xem [adapter mở ca](#fin03-cashier-opening-http).
Không lưu khóa trên thiết bị.

Với lệnh phân công hoặc đổi người bị mất phản hồi, Station Manager dùng
`recoverAssignment` hoặc `recoverReassignment` qua đúng proof ASSIGN hoặc
REASSIGN hiện hành. Dùng lại khóa và Cashier gốc tại đúng trạm. Phân công
phải khớp khoảng giờ, đổi người phải khớp cả hai phiên bản trước lệnh và mã
lý do. Chỉ đọc biên nhận gốc kể cả sau lần đổi người tiếp theo. Nếu chưa tìm
thấy biên nhận thì tiếp tục xác minh, không phát lệnh ghi từ đường tra cứu.

Khi mất phản hồi, gọi `JdbcCashierShiftCommands.recoverOpening` trong cùng
giao dịch READ_COMMITTED với proof OPEN hiện hành. Tra bằng Cashier, trạm,
khóa gốc và hai phiên bản trước khi mở. Kiểm lại danh sách người đã phân ca
tới lần mở đó. Thiếu khóa hoặc sai liên kết thì dừng xác minh, kể cả trong
giao dịch cho phép ghi. Biên nhận cũ sau đổi người chỉ có giá trị lịch sử.
Muốn đọc sổ phải kiểm lại quyền và phân công hiện hành.

**FIN03-PG-ISOLATED-1** · [V96](../../app/backend/src/test/resources/cod-remittance-migration/V96__cod_cashier_remittance.sql) chỉ chạy trong PostgreSQL thử riêng sau nguồn thu V91. [Phạm vi đã duyệt](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7797558577) cho phép ứng dụng đọc và thêm trên đúng sáu bảng Finance. Không cài vào đường dẫn Flyway mặc định, không bật API, cấp IAM hay dùng dữ liệu thật.

- `cod_cashier_shift_revision` lưu ca, phân công và tổng khi đóng. `cod_shift_close_item` cố định từng dòng theo bằng chứng tại thời điểm đóng.
- `cod_remittance_request` và `cod_remittance_item` giữ khóa gốc và tập khoản Courier khai. Chỉ xét chuyển tiếp khoản còn do Courier giữ khi đối chiếu qua bằng chứng bàn giao. Khoản đã đếm hoặc chưa rõ người giữ không được khai lại.
- `cod_count_receipt` và `cod_count_item` gắn xác nhận với từng dòng gốc, số đếm theo phiên bản, phần chấp nhận, thiếu, thừa và tham chiếu chênh lệch. Không cộng bù giữa các dòng.
- Dùng READ COMMITTED, khóa giao dịch theo ca rồi theo khoản, kiểm lại phiên bản sau khi lấy khóa. Ràng buộc cuối giao dịch kiểm tính đầy đủ và nhất quán. Ứng dụng vẫn phải xác minh danh tính, quyền, Station, phân công và bằng chứng nguồn trong giao dịch đến commit. Khóa và FK không xác thực người dùng.
- [Kiểm thử lưu trữ](../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/RemittanceProof.java) dùng nguồn tối thiểu mô phỏng giao diện đọc của V91 trong DB test riêng. Kiểm migration với V91 thật thực hiện độc lập. Hai phép thử này chưa chứng minh Courier và Cashier đã nộp, đếm và ghi nhận tiền qua Mobile/Web.

[CashierShift](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CashierShift.java) kiểm [ca đã được chỉ định](spec.md#fin03-cashier-shift). Khi mở hoặc đổi phân công, nguồn Finance phải khóa các phân công hiện hành liên quan và kiểm xung đột. Khi nộp hoặc kiểm đếm, đọc lại ca hiện hành, phiên bản phân công, Station và quyền tại cùng tài nguyên giao dịch đến commit. Không dùng kết quả xem trước để xác nhận sau khi ca hết hạn.

[JdbcRemittanceShifts](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcRemittanceShifts.java) kiểm điều kiện ca trong giao dịch ghi READ_COMMITTED. Workflow đã xác thực chọn đúng thao tác. Sau kiểm quyền, Finance lấy định danh ca từ bản ghi tại trạm, khóa theo cùng khóa giao dịch với V96 rồi đọc lại phiên bản mới nhất và giờ máy chủ. Lệnh đếm phải trỏ tới đề nghị chưa đếm của đúng Courier. Đến commit, nộp và kiểm đếm vẫn cần nguyên ca mở. Đóng ca phải có đúng phiên bản kế tiếp do chính giao dịch tạo, khớp người, phân công và khóa đóng ca trước hạn. Đây chỉ là điều kiện về ca. Vẫn cần kiểm từng khoản và bằng chứng nghiệp vụ trước khi ghi.

[JdbcRemittancePostings](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcRemittancePostings.java) sử dụng cùng giao dịch ghi với issuer và ca. Finance lấy từng chứng từ gốc qua `CollectionProof` do bên sở hữu cấp, đối chiếu lại V91 sau khóa theo thứ tự UUID. Chỉ lập đề nghị đầu tiên cho khoản chưa được yêu cầu nộp. Khoản chuyển ca phải đi theo chứng cứ bàn giao riêng. Cashier đọc tập khoản từ đề nghị đã lưu, kiểm số tờ, ghi biên nhận và phân bổ từng dòng. Mỗi dòng lệch có hồ sơ riêng. Cùng khóa và nội dung trả đúng chứng từ gốc sau kiểm quyền đọc, kể cả khi giao dịch khác vừa ghi trong lúc chờ khóa. Mất phản hồi phải tra lệnh gốc trước khi thử lại. Thiếu chứng cứ, khác nội dung hoặc không đủ quyền thì chặn. [Kiểm thử ghép cô lập](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7811624008) dùng chứng từ V91 do luồng thu COD tạo và đối chiếu lại qua `JdbcOriginalCodDeliveryReads.forRemittance` sau nâng cấp V96 và V96.1. Quyền nộp, phân ca và kiểm tra POD dùng fixture. Chưa đăng ký API hoặc bean ghi.

Trước khi đóng ca, `JdbcRemittanceClosures.reviewVerified` đọc sổ trong giao dịch
riêng theo đúng ca, trạm, phân công và khoảng thời gian. Chỉ Cashier có quyền
đọc và đóng ca hiện hành được xem bước này. Finance giữ khóa chia sẻ trên ca,
đọc đầy đủ đề nghị và dòng kiểm đếm theo thứ tự mã khoản thu. Không nhận danh
sách, số tiền hay giá trị phân bổ từ trình duyệt. Đối chiếu từng khoản với
`JdbcOriginalCodReceipts.remittance`, kể cả phiên bản phân công giao và bằng
chứng giao đủ kiện của Orders. V96 chỉ nhận khoản lần đầu hoặc khoản chờ chưa
đếm được bàn giao hợp lệ. Không tái dùng khoản đã ghi nhận một phần.

Mỗi dòng chưa đếm phải có kết luận riêng về người giữ tiền do nguồn có thẩm
quyền xác minh. `UNKNOWN` là kết luận tường minh khi chưa xác định được, không
thay thế nguồn vắng mặt. Thiếu hoặc thừa dòng, sai khoản, mất quyền hoặc sổ
thay đổi trước commit thì hủy lượt xem. Giữ bản tổng kết trong backend.
Lệnh đóng kiểm lại quyền và tập dòng sau khi lấy khóa ghi. Chỉ dùng phiên bản
đóng đã ghi để tra cứu lịch sử.

[JdbcRemittanceClosures](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcRemittanceClosures.java) chốt bản tổng kết do Finance tạo, đối chiếu lại toàn bộ sổ của ca sau khi khóa. Mỗi khoản đã đếm gắn với biên nhận kiểm đếm. Khoản chờ cần kiểm tra độc lập về người giữ tiền, kể cả khi có kết luận chưa xác định. Từ chối nếu thiếu nguồn kiểm chứng hoặc tập khoản đã thay đổi. Lưu phiên bản đóng, tổng và các dòng trong một giao dịch. Khi tra cứu hoặc gửi lại lệnh sau khi đóng, kiểm quyền đọc hiện hành, khóa gốc và đúng bản tổng kết. Cả hai mốc bắt đầu và kết thúc phải khớp chính xác với biên nhận đóng ca, kể cả khi phiên bản phân công không đổi. Không gọi lại nguồn chứng cứ đã hết phạm vi. Chưa hỗ trợ tự chuyển khoản sang ca khác hay tự gộp lịch sử từ người đã bàn giao. Dù ghi chú đầu hàm SQL cũ còn nhắc đóng sau hạn, cả V96 và cổng Finance hiện chỉ cho đóng trong ca theo quyết định Workforce.

[JdbcRemittanceRequests](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcRemittanceRequests.java) tra khóa gốc theo môi trường, người nộp và Station đang được phép đọc. Ghép đúng phiên bản ca của lệnh, kể cả sau đóng ca, rồi so toàn bộ tập khoản, số khai, số phải nộp và các phiên bản. Chỉ trả định danh đề nghị gốc. Không tìm thấy hoặc khác nội dung thì dừng. Không phát sinh lệnh mới và không coi kết quả là biên nhận Cashier. Quyền được kiểm trước và sau đọc. Finance giữ kiểm tra dữ liệu riêng đến commit, issuer giữ kiểm tra quyền riêng trên cùng tài nguyên giao dịch. Chưa đăng ký bean hoặc mở quyền.

Tra biên nhận kiểm đếm qua `recoverCount` đòi hỏi quyền tra lịch sử của đúng Cashier, khóa xác nhận riêng, đề nghị nộp gốc, phiên bản ca và phân công, Station, Courier và tập khoản Finance đã chốt. Đối chiếu từng khoản theo phiên bản chính sách, số đếm và số tờ. Đổi cơ cấu mệnh giá dù cùng tổng, thiếu hoặc trùng dòng đều bị từ chối. Đảo thứ tự các dòng không thay đổi nội dung. Kết quả nội bộ chỉ là định danh biên nhận đã tồn tại. Khi chưa xác minh được, giữ trạng thái cần đối chiếu và không ghi lại giao dịch.

<a id="fin03-courier-history-http"></a>

**FIN03-COURIER-HISTORY-HTTP-1 · tra cứu v1 sau mất phản hồi.**
Chỉ SOURCE/TEST cô lập. Dùng phiên Native Courier hiện hành qua HTTPS, không
cookie, Origin hoặc query. Gửi đúng một header `Idempotency-Key` là UUID
của lệnh nộp gốc và JSON dưới đây (ví dụ tổng hợp). Không ghi header, token
hay nội dung vào log, tracing hoặc lưu trên thiết bị.

`POST /api/v1/courier/sites/{stationId}/remittances/receipt`

```json
{
  "shiftId": "10000000-0000-4000-8000-000000000001",
  "shiftVersion": 2,
  "shiftAssignmentId": "10000000-0000-4000-8000-000000000002",
  "shiftAssignmentVersion": 1,
  "items": [
    {"collectionId":"10000000-0000-4000-8000-000000000003","assignmentVersion":9,"dueVnd":50000,"declaredVnd":50000}
  ]
}
```

Gửi toàn bộ các khoản, mỗi khoản một lần. Các trường so khớp với lệnh gốc,
không cấp quyền hoặc quyết định số dư. UUID chữ thường, khác nil, phiên bản
và số phải nộp là số nguyên dương, số khai có thể bằng 0. Giới hạn số nguyên
an toàn của Mobile và giới hạn JSON 65.536 byte của adapter Courier. Thiếu
lệnh gốc trong bộ nhớ thì dừng để đối chiếu, không tự tạo khóa mới.
Trước khi trả biên nhận, đối chiếu đúng tập khoản và số đã khai của lệnh gốc.
Từ chối toàn bộ phản hồi bằng `503 SOURCE_UNAVAILABLE` nếu thừa, thiếu, trùng,
sai khoản hoặc có số tiền ngoài khoảng 0–9.007.199.254.740.991 VND biểu diễn
chính xác trên Mobile. Đây là giới hạn truyền dữ liệu, giữ nguyên hạn mức COD.

HTTP 200 sau commit, `Cache-Control: no-store`. Ví dụ một khoản thiếu tiền.

```json
{
  "requestId":"10000000-0000-4000-8000-000000000004",
  "submittedAt":"2026-12-17T00:00:00Z",
  "lines":[{
    "collectionId":"10000000-0000-4000-8000-000000000003",
    "declaredVnd":50000,
    "count":{
      "receiptId":"10000000-0000-4000-8000-000000000005",
      "countedAt":"2026-12-17T00:01:00Z",
      "countedVnd":49000,
      "acceptedVnd":49000,
      "outstandingVnd":1000,
      "excessVnd":0,
      "discrepancy":true
    }
  }]
}
```

`count: null` chỉ dùng khi xác minh được đề nghị đang chờ đếm. Ghép
`reviewed` từ lệnh gốc trên Mobile. Luôn đối chiếu lại phiên và tập khoản
sau khi nhận phản hồi. Lỗi controller chỉ có `code` và không lưu cache.

| HTTP | code | Xử lý |
| --- | --- | --- |
| 400 | VALIDATION_FAILED | Kiểm định dạng và khóa gốc. |
| 401 | SESSION_INVALID | Dừng, xác minh phiên. |
| 403 | AUTHORITY_REQUIRED | Dừng khi không đủ quyền tại trạm. |
| 503 | SOURCE_UNAVAILABLE | Chưa xác định kết quả. Bao gồm khóa lạ, sai người, sai nội dung hoặc thiếu nguồn. |

Lớp bảo vệ Native có thể từ chối sớm theo hợp đồng hiện hành. Mọi lỗi, mất
kết nối hoặc phản hồi không khớp đều không cho phép tự gửi lại lệnh nộp.

[Controller](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierRemittanceReceiptHttp.java)
mặc định tắt. Chỉ cấu hình host kiểm thử cô lập với profiles `customer,identity,postgres,test`,
`customer.rollout=SANDBOX`, `shipping.pilot.environment=TEST`,
`identity.courier-native.enabled=true`, `identity.courier-native.environment=TEST`
và `shipping.pilot.courier-remittance-history-enabled=true`. Host phải ghép
[RemittanceWorkflow](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/RemittanceWorkflow.java)
với issuer Identity và Station [của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7808574564)
trên cùng DataSource. Gọi ngoài giao dịch, action cố định `COURIER_HISTORY`.
Kiểm `SITE_READ` và `COD_REMITTANCE_READ` đúng trạm đến commit. Không lấy
quyền từ HTTP verb. Cờ lịch sử đứng riêng chỉ cho phép tra cứu.

<a id="fin03-cashier-journal-http"></a>

**[FIN03-CASHIER-JOURNAL-HTTP-1](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7814779484) · Sổ ca đang mở**

Chỉ SOURCE/TEST cô lập, mặc định tắt. [POST /api/v1/finance-operations/sites/{stationId}/remittances/journal](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CashierJournalHttp.java)
đọc JSON qua HTTPS cùng origin. Dùng bearer FINANCE, CSRF và
`Cache-Control: no-store`. Không query, không `Idempotency-Key`, không ghi nội dung
tra cứu vào log. Guard Identity xác thực phiên và CSRF. Host cung cấp
[đúng một RemittanceWorkflow](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7814894598)
và `financeRequests` trên cùng nguồn dữ liệu. Trong callback `CASHIER_HISTORY`,
Finance đọc `current` rồi `list` của Cashier được phân công, có `COD_CASHIER_READ`
hữu hạn tại trạm. Duy trì kiểm tra phiên, quyền, ca OPEN, phân công và kết quả
đến commit. Quyền cước, kiểm đếm và đóng ca độc lập.

```json
{"desk":null,"filter":"ALL","courier":null,"after":null,"limit":20}
```

- Lần đầu không chọn ca. Các lần sau Web gửi lại `desk` từ trang trước để đối chiếu,
  gồm `shift` và `assignment` dạng `{id,version}`, `start` và `end` UTC. Không tra ca
  theo ID đầu vào. Dùng `ALL`, `PENDING`, `MATCHED` hoặc `DISCREPANCY`, `courier`
  UUID hoặc null, 1–25 đề nghị. Trang sau bắt buộc có desk, `after` là UUID từ
  `nextAfter` trong cùng ca và bộ lọc. Đổi bộ lọc phải bỏ cursor.
- 200 trả `desk`, `totals` toàn ca theo [mô hình Finance](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CashierRemittanceReads.java),
  `requests` và `nextAfter` (null nếu hết trang). Mỗi dòng gồm `requestId`,
  `recordedAt`, `courierId`, `collections`, `dueVnd`, `declaredVnd` và `count`.
  Chưa đếm trả null. Đã đếm trả `receiptId`, `recordedAt`, `countedVnd`,
  `acceptedVnd`, `outstandingVnd`, `excessVnd`, `discrepancies`. Giữ thiếu và
  thừa riêng. Không công bố Cashier ID, Merchant, liên hệ, POD hoặc khóa lệnh.
- Controller trả 400 với JSON/tham số sai, 401 với phiên không hợp lệ, 403 khi
  không có quyền, 503 khi không xác minh được nguồn, ca, phiên bản hoặc cursor.
  Khi mất quyền, đổi ca hoặc dữ liệu lệch, xóa kết quả cũ và kiểm tra lại từ đầu.
- Cấu hình TEST gồm profile customer, identity, postgres, test, rollout SANDBOX,
  `shipping.pilot.environment=TEST`, `identity.finance-charges.environment=TEST`,
  `identity.finance-charges.enabled=true`, `shipping.pilot.cashier-journal-enabled=true`.
  Chỉ build Web thử riêng với `VITE_CASHIER_JOURNAL=TEST`, `VITE_CASHIER_STATION_ID`,
  `VITE_CASHIER_STATION_NAME`, `VITE_CASHIER_TIME_ZONE` do host đã xác minh cung cấp.
  Mở **Finance → Sổ nộp COD** tại `/finance/cashier`. Trạm cấu hình chỉ chọn
  tài nguyên. Không mở ca, đóng ca, đếm, phân công hay ghi nộp qua sổ này.

<a id="fin03-cashier-count-http"></a>

**[FIN03-CASHIER-COUNT-HTTP-1](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7816169415) · Kiểm đếm mô phỏng**

Chỉ SOURCE/TEST cô lập. Giữ cấu hình sổ trên và bổ sung riêng
`shipping.pilot.cashier-count-enabled=true`, `shipping.pilot.cashier-denomination-policy=SIMULATED_VND_1`
và `VITE_CASHIER_COUNT=TEST` cho Web. Mặc định tắt. Cấu hình không cấp quyền.
Host phải cấp [issuer riêng](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CashierCountWorkflow.java)
và nguồn `RemittanceDeliveryEvidence` thật. Không thay issuer của journal.
Guard gắn phiên FINANCE, CSRF, Station và thao tác với HTTP request gốc.
Kiểm Station, phiên, quyền hữu hạn, phân công và nguồn trên cùng giao dịch
READ_COMMITTED đến commit. Không lưu khóa, số tờ hay payload vào log hoặc bộ nhớ bền của Web.

Ba [POST JSON v1](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CashierCountHttp.java)
dùng HTTPS cùng origin, không query, phản hồi `no-store` dưới
`/api/v1/finance-operations/sites/{stationId}/remittances/count`.

- `/preview` nhận `requestId`, `shiftId`, `shiftVersion`, `shiftAssignmentId` và
  `shiftAssignmentVersion` của một đề nghị chờ đếm. Không nhận khóa lệnh.
  Chỉ trả `requestId`, `courierId`, `policyVersion` và `original` gồm `shift`,
  `shiftAssignment` dạng `{id,version}` cùng `items`. Mỗi dòng có `collectionId`,
  `assignmentVersion`, `dueVnd`, `declaredVnd`. Qua **Sổ nộp COD → Xem phiếu đếm**,
  Web đối chiếu toàn bộ phiếu trước khi cho nhập.
- `/confirm` nhận cùng phiếu, chuyển hai reference trong `original` sang bốn trường
  phẳng như preview, giữ `items`, thêm `confirmed=true` và `observations`.
  Mỗi khoản có đúng một dòng `collectionId`, `zeroConfirmed`, `notes` gồm các cặp
  `denominationVnd` và `quantity`. Phiếu 0 đồng cần xác nhận riêng và mảng rỗng.
  Không nhận tổng tiền từ Web. Preview và confirm đều cần ca OPEN, đúng Cashier,
  `COD_CASHIER_READ` và `COD_CASHIER_COUNT`, kiểm Workforce và tách người phân ca,
  nộp, kiểm đếm. Chỉ [Finance](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CashierCounts.java)
  xác minh nguồn, khóa từng khoản, tính số thực nhận và ghi qua `countVerified`.
  Nếu nhận lại cùng lệnh xác nhận, kiểm ca OPEN và toàn bộ lịch sử người phân ca
  trước khi trả biên nhận cũ. Sau đóng ca chỉ tra bằng `/receipt`.
- `/receipt` chỉ đọc với `COD_CASHIER_READ` hiện hành tại trạm, đúng Cashier gốc,
  kể cả sau đóng ca. Dùng nguyên nội dung xác nhận và đúng một header
  `Idempotency-Key` UUID như confirm. Cả hai trả `requestId` và `lines` gồm
  `collectionId`, `declaredVnd`, `count` với `receiptId`, `countedAt` UTC,
  `countedVnd`, `acceptedVnd`, `outstandingVnd`, `excessVnd`, `discrepancy`.
  Thiếu và thừa giữ theo từng khoản. Không tự đối soát hay chi.
  Khi xác nhận hoặc tra lại, Web đối chiếu thời điểm đếm với thời điểm gửi đề nghị
  và khoảng hiệu lực của ca gốc, giữ độ chính xác của PostgreSQL. Chỉ nhận thời điểm
  từ lúc gửi đề nghị đến trước giờ kết ca. Nếu phiên thay đổi, kiểm lại đúng người
  và trạm trước khi tra. Không gửi lại lệnh ghi khi chưa xác minh được biên nhận.

Lỗi đầu vào trả 400, phiên 401, quyền 403, xung đột nội dung đã xác minh 409,
nguồn không xác minh được 503. Mất phản hồi phải **Tra biên nhận** bằng lệnh
gốc trong bộ nhớ. Không tự gửi lại hoặc tạo lệnh thay thế. Sau khi tải lại toàn
trang, đối chiếu sổ và chứng từ có thẩm quyền nếu đã mất lệnh gốc. Không suy ra
thất bại từ thiếu phản hồi. Quyền kiểm đếm không cấp quyền phân công, mở hoặc đóng ca.

<a id="fin03-cashier-opening-http"></a>
### Mở ca được chỉ định trên Finance Web

[FIN03-CASHIER-OPEN-HTTP-1](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7816958329)
chỉ dùng trong SOURCE/TEST cô lập. Dùng cấu hình [sổ ca](#fin03-cashier-journal-http)
và bật riêng `shipping.pilot.cashier-opening-enabled=true` cùng `VITE_CASHIER_OPENING=TEST`.
Cả hai mặc định tắt. Ghép một `CashierOpeningWorkflow` với issuer Identity/Station
và nguồn `CashierShiftPeople`. Không có HTTP phân công hoặc đóng ca trong phạm vi này.

Ba POST JSON cùng origin dưới `/api/v1/finance-operations/sites/{stationId}/remittances/opening`,
không query, CSRF và phiên FINANCE hiện hành, phản hồi `Cache-Control: no-store`.
Station phải hoạt động và hỗ trợ `SITE_READ`. Cashier cần membership tại đúng trạm,
đủ ba quyền trong [Spec017](spec.md) và khác mọi người đã phân ca này.
Kiểm tra đúng người, khoảng hiệu lực `[start,end)`, phiên bản và quyền đến commit.

- `/current` nhận `{}`, không nhận khóa. Chỉ trả ca hiện hành duy nhất của
  Cashier với `shift`, `assignment` (mỗi tham chiếu gồm `id`, `version`),
  `start`, `end` UTC và `open`. Sổ không khả dụng chưa chứng minh ca chưa mở.
  Chỉ hiện **Mở ca** sau khi xác minh đúng phân công và `open=false`.
- `/confirm` yêu cầu thao tác xác nhận, một header `Idempotency-Key` UUID và đúng
  `shiftId`, `shiftVersion`, `shiftAssignmentId`, `shiftAssignmentVersion`,
  `confirmed=true`. Trả `shift` tăng đúng một phiên bản, `assignment` giữ nguyên
  và `recordedAt` UTC. Không trả khóa, danh tính người phân ca hoặc khoản nộp.
- `/receipt` chỉ tra lệnh đã commit bằng đúng khóa và nội dung gốc, trả cùng
  cấu trúc. Không dùng bản ghi còn trong transaction để xác nhận thành công.
  Khi mất phản hồi, chỉ tra cứu. Sau đó tải lại sổ. Khóa chỉ ở bộ nhớ phiên
  trang. Sau tải lại toàn trang, đọc trạng thái hiện hành, không tự gửi lại.

Lỗi 400 khi sai tham số, 401 khi phiên không hợp lệ, 403 khi thiếu quyền,
503 khi không xác minh được nguồn hoặc phiên bản. Không suy ra kết quả ghi từ lỗi.

<a id="fin03-manager-assignments"></a>
**Phân công ca R19 tại Carrier Operations** theo [quyết định Web](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7828869484).
Chỉ SOURCE/TEST cô lập. [CashierAssignments](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CashierAssignments.java)
dùng chung writer V96.1. Màn hình chỉ nhận mã và tên hiển thị Cashier thử nghiệm
đủ điều kiện từ [nguồn của Identity](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7829070823).
Khi phân công hoặc tra lệnh gốc, issuer kiểm lại trạm, phiên Operations, người
quản lý và người nhận ca. Phải gọi `withAssignment` theo đúng ASSIGN hoặc
REASSIGN. Chọn người từ danh sách không cấp quyền.

Trang `/ops/cashier-shifts` dùng `VITE_CASHIER_ASSIGNMENT=TEST` và
`VITE_CASHIER_TIME_ZONE=Asia/Ho_Chi_Minh` trên HTTPS. Backend mặc định tắt,
chỉ bật `shipping.pilot.cashier-assignment-enabled=true` trong bản ghép
TEST có [issuer và admission Operations](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7829321948).
Cả năm POST dưới `/api/v1/ops/sites/{stationId}/cashier-shifts/` yêu cầu
phiên hiện hành, Origin và CSRF hợp lệ, JSON chính xác, không query,
`Cache-Control: no-store`. Thiếu dữ liệu hoặc mất quyền phải ẩn danh sách.

| POST | JSON gửi | Kết quả |
| --- | --- | --- |
| `candidates` | `{}` | Chỉ `accountId, displayName` của thu ngân đủ điều kiện. |
| `list` | `after` là null hoặc UUID ca cuối từ trang trước | `rows, nextAfter`, tối đa 20 ca theo UUID, kiểm con trỏ thuộc trạm. |
| `history` | `shiftId, shiftVersion` hiện hành | Các revision theo thứ tự. Nếu đã đổi phiên bản, tải lại danh sách. |
| `confirm` | `cashierId, confirmed=true, assign, replace` | Ghi một phân công, không mở ca. |
| `receipt` | Nội dung xác nhận gốc | Chỉ tra biên nhận gốc, kể cả khi mất phản hồi. |

Hai thao tác cuối dùng cùng `Idempotency-Key` UUID. Chỉ một trong hai trường
`assign` và `replace` khác null. Khi tạo, gửi `start, end` UTC chính xác đến
giây. Khi đổi, gửi `shiftId, shiftVersion, shiftAssignmentId,
shiftAssignmentVersion, reason=STAFF_CHANGE`. Ba thao tác đọc đầu không nhận
khóa. [Danh sách và lịch sử](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CashierShiftDirectory.java)
chỉ giữ tham chiếu ca, phân công, mã thu ngân, thời gian, thao tác, lý do
và khả năng đổi người. Không trả tiền nộp, tài khoản người quản lý hay
bằng chứng định danh. `withDirectory` kiểm quyền R19 kể cả khi không còn
ứng viên. Khóa khôi phục chỉ nằm trong bộ nhớ của màn hình đang mở.
Nếu mất khóa phải đối chiếu lịch sử trước khi thực hiện lệnh khác.

- `Assign(start,end)` dùng hai mốc UTC. `Replace(shift,assignment,reason)`
  giữ đủ hai phiên bản trước lệnh và mã lý do. Đổi người bị chặn khi đã có
  khoản nộp. Cashier mới phải mở ca riêng.
- `confirm` ghi hoặc trả chứng từ cùng khóa và nội dung. `receipt` chỉ tra
  lệnh gốc. Kết quả gồm phiên bản ca, phiên bản phân công và thời điểm ghi,
  không trả định danh người gốc hay số liệu tài chính.
- Khi kiểm đếm, [CashierShiftAccess.requireDistinctSubmitter](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CashierShiftAccess.java)
  yêu cầu issuer xác minh Cashier và người nộp là hai người khác nhau.
  Dùng Courier từ đề nghị bị khóa, kiểm cả preview, xác nhận và replay.
  Thiếu proof thì từ chối. Giữ kiểm tra riêng cho mọi người đã phân ca.
  Tra biên nhận đã ghi vẫn yêu cầu quyền đọc hiện hành.

Trong [bản ghép hai portal](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7829702203),
host TEST đăng ký `CashierAssignmentWorkflow` bằng
[adapter Operations](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7829507363).
Dùng chung `CashierShiftStations`, nguồn membership và cùng DataSource.
`PilotFinanceConfiguration` cung cấp `CashierShiftDirectory`,
`CashierAssignments` và `CashierClosings` theo từng cờ. Khi ghép
[issuer đóng ca](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7829319071),
giữ một `CashierClosingWorkflow` và một `RemittanceStations`. Không đăng ký
fixture membership làm nguồn tên hoặc quyền ngoài TEST. Nghiệm thu có tiền
cần thêm proof COUNT tách người nộp và người đếm.

<a id="fin03-cashier-closing-http"></a>
**Đóng ca R23 tại Carrier Business & Finance** theo cùng quyết định Web.
Trên TEST cô lập, cả `shipping.pilot.cashier-closing-enabled=true` và
`VITE_CASHIER_CLOSING=TEST` mặc định tắt. Cần cấu hình sổ ca, HTTPS, phiên
FINANCE, Origin, CSRF, issuer riêng và Station đúng tài nguyên đến commit.
[CashierClosingHttp](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CashierClosingHttp.java)
chỉ nhận POST JSON, không query, không cache dưới
`/api/v1/finance-operations/sites/{stationId}/remittances/closing`.

| Thao tác | Liên kết lệnh và điều kiện |
| --- | --- |
| `/review` | `desk` đúng hai phiên bản và hai mốc UTC của sổ. Không khóa lệnh. Cần READ và CLOSE. Trả desk, tổng toàn ca và fingerprint SHA-256 của chứng từ bất biến. |
| `/confirm` | Cùng desk, fingerprint, `confirmed=true` và một `Idempotency-Key` UUID. Cần READ và CLOSE. Kiểm lại toàn bộ sổ dưới khóa ghi, V91 và Orders. Không nhận số tiền hay kết luận giữ tiền từ Web. |
| `/receipt` | Cùng khóa và nội dung. Chỉ đọc theo quyền hiện hành, đúng Cashier, trạm và hai phiên bản liên tiếp. Cả hai thao tác cuối chỉ trả desk đã đóng. |

Bản xem trước không mang quyền ghi. Từ chối khi chứng từ thay đổi dù tổng
tiền trùng. Nếu thiếu nguồn xác minh người giữ tiền hoặc Web không
xác minh được chi tiết khoản chờ, chặn đóng ca đó. Lỗi 400 khi sai cấu trúc, 401/403 khi phiên hoặc quyền không hợp
lệ, 503 khi chưa xác minh được nguồn. Nếu mất phản hồi, giữ khóa và nội dung
trong bộ nhớ trang, chỉ tra lệnh gốc cả khi xác thực lại. Đổi người hoặc
trạm thì không gửi khóa. Chưa hỗ trợ phục hồi khóa sau tải lại toàn trang.
Không lưu khóa trong bộ nhớ bền của trình duyệt. Không tự gửi lại lệnh.

<a id="fin03-courier-selection-http"></a>

**[FIN03-COURIER-SELECTION-HTTP-1](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7813540283) · tìm lại ca và khoản chưa nộp**

Sau đăng nhập, lấy trạm ứng viên từ `GET /api/v1/courier/sites`. Người dùng chọn
Station. Không lấy trạm giao hoặc quyền đọc site làm căn cứ nộp tiền. Trong
SOURCE/TEST cô lập, bật thêm `shipping.pilot.courier-remittance-selection-enabled=true`
trên [cấu hình nộp](#fin03-courier-submission-http). Cả ba cờ mặc định tắt.
[POST /api/v1/courier/sites/{stationId}/remittances/selection](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierRemittanceSelectionHttp.java)
chỉ đọc, yêu cầu `SUBMIT` hiện hành tại trạm, cùng bảo vệ Native HTTPS, giới hạn,
`no-store` và bảng lỗi như `/review`. Không gửi query hoặc `Idempotency-Key`.

- Đọc ca với `{"shift":null,"after":null}`. Ví dụ phản hồi khi có một ca mở.

```json
{
  "shifts":[{
    "shiftId":"10000000-0000-4000-8000-000000000001","shiftVersion":2,
    "shiftAssignmentId":"10000000-0000-4000-8000-000000000002","shiftAssignmentVersion":1,
    "startsAt":"2026-12-17T01:00:00Z","endsAt":"2026-12-17T09:00:00Z"
  }],
  "collectionIds":[], "next":null
}
```

- Nếu không có ca, cả hai danh sách rỗng. Hiển thị thời gian ca và mã tham chiếu
  để chọn rõ, kể cả khi nhiều ca có cùng khung giờ. Không suy ra ca duy nhất từ
  trang đầu. Sau khi chọn, gửi cùng POST với đúng bốn trường định danh và phiên bản.

```json
{
  "shift":{
    "shiftId":"10000000-0000-4000-8000-000000000001","shiftVersion":2,
    "shiftAssignmentId":"10000000-0000-4000-8000-000000000002","shiftAssignmentVersion":1
  },
  "after":null
}
```

Phản hồi giữ đúng ca đã chọn trong `shifts`, `collectionIds` chỉ chứa mã các khoản
thu của Courier trong phiên chưa có đề nghị nộp. [Finance](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcCourierRemittanceSelections.java)
kiểm ca OPEN theo giờ máy chủ trong khoảng [bắt đầu, kết thúc), phiên bản mới nhất,
rồi dùng lại nguồn kiểm tra của `/review` cho các khoản V91. Không trả tiền,
khóa gốc, danh tính Cashier, Merchant hoặc POD. Khoản đã khai kể cả đang chờ đếm
hay có chênh lệch không được đề nghị nộp lần đầu lần nữa.

Mỗi trang có tối đa 25 ca hoặc 25 khoản. Nếu còn trang, `next` là UUID cuối của
trang hiện tại dùng cho `after` ở cùng bước, trạm, ca và phiên. Nếu không còn
trang, `next` là null. Đổi ngữ cảnh hoặc nguồn không còn hợp lệ thì bỏ trang cũ,
kiểm lại từ đầu. Con trỏ chỉ định vị trong tập được phép đọc. Không dùng danh sách
này thay cho chứng từ lệnh đã gửi. Chọn khoản rồi gọi `/review` để kiểm tra lại.

<a id="fin03-courier-submission-http"></a>

**[FIN03-COURIER-SUBMISSION-HTTP-1](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7813151320) · kiểm tra ca và đề nghị nộp v1**

Hai POST dưới `/api/v1/courier/sites/{stationId}/remittances` dùng cùng điều kiện
Native HTTPS, JSON, giới hạn, bảo mật, `no-store` và bảng lỗi của
[tra cứu](#fin03-courier-history-http). Mỗi lần kiểm tra và mỗi lệnh nộp dùng
giao dịch mới qua `RemittanceWorkflow.courier` với `SUBMIT`. Giữ cả ba quyền
`SITE_READ`, `COD_REMITTANCE_READ`, `COD_REMITTANCE_SUBMIT` tại đúng Station
đến commit, kể cả khi gửi trùng. Nếu thiếu đầu vào cho đề nghị mới, dùng
[/selection](#fin03-courier-selection-http) khi được bật. Nếu thiếu lệnh gốc
sau khi gửi, dừng để đối chiếu.

1. POST `/review` chỉ đọc, không gửi `Idempotency-Key`. Ví dụ yêu cầu và kết quả 200
   cho ca đã mở khi có đủ quyền và nguồn. Ghép các khoản theo ID, không theo thứ tự.

```json
{
  "shiftId":"10000000-0000-4000-8000-000000000001","shiftVersion":2,
  "shiftAssignmentId":"10000000-0000-4000-8000-000000000002","shiftAssignmentVersion":1,
  "collectionIds":["10000000-0000-4000-8000-000000000003"]
}
```

```json
{
  "shiftId":"10000000-0000-4000-8000-000000000001","shiftVersion":2,
  "shiftAssignmentId":"10000000-0000-4000-8000-000000000002","shiftAssignmentVersion":1,
  "cashierOpened":true,"submitAuthorized":true,
  "items":[{"collectionId":"10000000-0000-4000-8000-000000000003","assignmentVersion":9,"dueVnd":50000}]
}
```

2. Courier khai số tiền từng dòng và xác nhận. POST đường dẫn gốc dùng chính xác
   [body của /receipt](#fin03-courier-history-http) cùng một `Idempotency-Key`.
   Loại hai cờ trước khi gửi. Máy chủ đọc lại ca, phân công, nguồn thu V91 và
   chứng cứ giao, đối chiếu số dư từng khoản dưới khóa. Chỉ ghi đề nghị và dòng
   đề nghị V96. Thành công sau commit chỉ trả HTTP 200
   `{"requestId":"10000000-0000-4000-8000-000000000004"}`. Trùng khóa và cùng
   nội dung trả mã gốc. Đổi nội dung không ghi và trả lỗi nguồn chung. Khi chưa rõ
   kết quả, tra `/receipt` trước bằng cùng khóa và nội dung. Không tự gửi lại,
   tạo khóa khác, xác nhận tiền đã nhận hoặc coi là hoàn tất đối soát.

[Controller](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierRemittanceSubmissionHttp.java)
và [Finance](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CourierRemittanceSubmissions.java)
chỉ đăng ký khi bổ sung `shipping.pilot.courier-remittance-submission-enabled=true`
vào cấu hình tra cứu TEST cô lập. Host cung cấp cùng issuer, policy
`shipping.pilot.cashier-denomination-policy=SIMULATED_VND_1`, nguồn COD Dispatch
`BUSINESS_COD_CASH_V1` có hiệu lực, nguồn Delivery hoàn tất đúng chính sách POD,
V91, V96 và V96.1. Thiếu nguồn phải chặn. Không mở API Cashier, cấp quyền,
lưu lệnh trên thiết bị hoặc bật trên môi trường chung.

<a id="fin03-courier-receipt"></a>

**Courier tra lại kết quả nộp theo lệnh gốc.** Trong SOURCE/TEST, workflow
gọi [CourierRemittanceHistory.lookup](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CourierRemittanceHistory.java)
trong giao dịch READ COMMITTED mới. Dùng `COURIER_HISTORY` với Courier từ
phiên hiện hành và đúng trạm nộp đã được issuer xác minh. Truyền khóa gốc và
`Original` gồm hai reference của ca và phân công ca, cùng đủ các dòng gốc.
Mỗi dòng ghép theo `collectionId` từ `reviewed` và `submitted` mà
[Mobile](https://github.com/phamquoainam/logistics-capstone-project/blob/f2685e43807a64f79493076a255eb8eb775c9f59/app/frontend/mobile/src/features/delivery/courierRemittanceOriginal.ts)
giữ. `assignmentVersion` ở từng dòng thuộc phân công giao hàng.

[JdbcRemittanceRequests](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcRemittanceRequests.java)
dùng lại `history` để đối chiếu toàn bộ lệnh, khóa chia sẻ ca và giữ kiểm tra
đến commit. Không dùng ca mới thay cho phiên bản gốc. Chỉ chuyển kết quả cho
consumer sau commit. Không tự gửi lại khi tra cứu thất bại.

- `Receipt` trả mã và giờ nộp, từng dòng theo `collectionId` với số Courier
  khai và kết quả đếm. Mobile ghép với `reviewed` của lệnh đã gắn đúng phiên.
  Không xuất lựa chọn nội bộ, khóa, danh tính Cashier, mệnh giá, mã hồ sơ
  chênh lệch hay dữ liệu POD.
- Dòng chưa có xác nhận kiểm đếm có `count` rỗng. Hiển thị “Chờ kiểm đếm”.
  Không gán số thực đếm bằng 0, suy ra ai đang giữ tiền hoặc yêu cầu nộp lại.
- Khi đã đếm, `count` trả mã biên nhận đếm, giờ UTC, số đếm, số chấp nhận,
  còn thiếu, thừa và chỉ báo chênh lệch. Hiển thị riêng từng khoản. Không lấy
  số thừa bù số thiếu. Từ chối khi thiếu một dòng hoặc số liệu không khớp.
  Kết quả chỉ phản ánh chứng từ gốc, không xác nhận đã đối soát hay quyết toán.

<a id="fin03-courier-preview"></a>
<a id="fin03-courier-admission"></a>

**Kiểm tra trước khi nộp.** Trong SOURCE/TEST, [Finance](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcRemittancePostings.java)
gọi `reviewVerified` dưới `Action.SUBMIT` do Workforce cấp. Cùng giao dịch
READ_COMMITTED, cùng kết nối và luồng thực thi, kiểm quyền đọc và nộp của Courier,
khóa ca, xác minh lần mở ca độc lập, rồi đối chiếu lại từng khoản đã chọn.
Chỉ khi tất cả đều đạt mới trả `SubmissionReview` gồm hai phần tách biệt.

- `selection` giữ nguyên hợp đồng số tiền và phiên bản từng khoản.
- `admission` gắn `cashierOpened` và `submitAuthorized` với chính xác
  `courierId`, `stationId`, `shiftId`, `shiftVersion`, `shiftAssignmentId`
  và `shiftAssignmentVersion` của lần đọc đó. [Mobile](https://github.com/phamquoainam/logistics-capstone-project/blob/b064de0bdaa4b9751e7980ba2b0545d72f121b74/app/frontend/mobile/src/features/delivery/courierRemittanceReview.ts)
  dùng `recheckCourierRemittance(review, admission, selection)` trước khi chốt lệnh.
  Không ghi hai cờ vào khóa, nội dung lệnh, khai báo hoặc biên nhận.

Nguồn `JdbcRemittanceShifts.OpeningSource` chỉ do Finance ghép dưới khóa ca. Yêu cầu chứng từ OPEN
đúng ca, phiên bản phân công, trạm, người mở, thời điểm và mã kiểm toán. Nguồn
phải kiểm lịch sử người phân công, danh tính và hiệu lực đến commit. Thiếu nguồn,
kể cả khi V96 có dòng chưa đóng, chặn xem khoản để nộp, nộp mới, mở phiếu đếm
và kiểm đếm. Đọc sổ hiện tại và đóng ca cũng phải qua cùng kiểm tra. Khi ghi, kiểm lại độc lập ở máy chủ. Khi mất phản hồi, tra khóa gốc
với quyền đọc hiện hành, kể cả khi ca đã đóng. Không phát lại lệnh mới.

Fixture mở ca chỉ kiểm chứng phạm vi riêng. Đối với hai POST đã duyệt, dùng
`JdbcCashierShiftCommands.openings()` để đọc chứng từ mở ca V96.1. Vẫn cần
xác minh issuer, người phân ca và Cashier thực tế trước nghiệm thu tích hợp.

**Courier kiểm tra các khoản đã chọn trước khi nộp.** Trong TEST cô lập, workflow
gọi `JdbcRemittancePostings.previewVerified` với quyền đọc của Courier tại trạm
nộp. Truyền định danh Courier từ phiên, trạm, tham chiếu ca và phân công ca có
phiên bản cùng danh sách mã biên nhận đã chọn. Các mã chỉ dùng để tìm kiếm.
Không truyền số dư, POD hoặc phiên bản phân công giao hàng từ thiết bị.

Finance kiểm quyền, lấy khóa chia sẻ trên ca và các khoản thu đúng chủ thể theo
thứ tự ID. Đối chiếu từng biên nhận với Orders theo [nguồn giao hàng gốc](#fin03-v91-receipt).
Chỉ trả `Selection` khi xác minh được **toàn bộ** tập đã chọn. Thiếu hoặc trùng
một mã, ca hết hạn, đổi phân công, nhầm Courier hay đã có yêu cầu nộp đều chặn.
Nếu đã gửi nhưng mất phản hồi, tra khóa gốc. Không nộp lại khi chưa rõ kết quả.
Giữ kiểm tra riêng tới commit, kể cả trường hợp trong cùng giao dịch vừa xem
vừa tạo yêu cầu nộp. Bước đọc không giữ chỗ sau commit. Khi thực sự nộp,
`submitVerified` vẫn phải kiểm cả quyền ghi và số tiền hiện hành dưới khóa ghi.
Không đổi hợp đồng Mobile, không thêm cột, quyền hay endpoint.

[CourierRemittanceReview](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CourierRemittanceReview.java) chuẩn hóa đầu vào cho [Mobile](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7797334093). Từ các khoản còn đủ điều kiện đã kiểm tra dưới khóa, Finance cấp ca và phân công ca riêng với phiên bản phân công giao ban đầu trên từng khoản. Tính số phải nộp từ khoản đã thu trừ phần đã được chấp nhận. Thiếu lịch sử hoặc chưa rõ kết quả lệnh cũ thì chặn tại nguồn. Courier chỉ khai từng dòng. Trước khi ghi và đến commit phải đọc lại đúng tập, phiên bản, người nộp, số dư và quyền. Đối chiếu này không cấp quyền ghi. Khôi phục sau đóng ca phải tra chứng từ lệnh gốc theo quyền hiện hành thay vì gọi lại luồng nộp mới. Sau khi nguồn tra đúng môi trường, nghiệp vụ, người nộp và khóa, `matchOriginal` đối chiếu tập dòng gốc, số dư trước lệnh và từng số khai. Chỉ trả tham chiếu đề nghị gốc. Thiếu khóa hoặc chưa rõ kết quả thì chờ xác minh. Kiểm tra quyền đọc lịch sử đến commit độc lập với ca hiện còn mở hay đã đóng.

[CashierShiftSummary](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CashierShiftSummary.java) đối chiếu tập khoản gốc của ca với đầy đủ dòng chứng từ dưới cùng khóa. Khoản chờ giữ riêng căn cứ về người cầm tiền, kể cả khi chưa rõ. Tổng thực đếm đã xác nhận chỉ gồm dòng có biên nhận. Số còn phải nộp tính theo số thực sự được chấp nhận trên từng khoản. Bản tổng hợp không đóng ca, chuyển nợ hay xác nhận lại.

[CashierCountReview](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CashierCountReview.java) đối chiếu toàn bộ các dòng trong một đề nghị nộp của Courier. Finance phải cấp tập khoản còn phải nộp từ biên nhận thu gốc, số đã phân bổ và ràng buộc đề nghị, ca, trạm, Courier đang có hiệu lực. Xác minh trạm thu quỹ theo phân công ca riêng. Trạm xuất giao không tự xác định trạm thu quỹ. Cashier R23 (V3 R12) phải khác Courier R12 (V3 R09) và xác nhận số thực đếm VND cho từng khoản theo BC-281. Ghi số tờ theo từng mệnh giá, đối chiếu tổng chính xác với số Cashier xác nhận. Từ chối dòng trùng, số tờ không dương, tràn số hoặc mệnh giá ngoài danh mục có hiệu lực do máy chủ cung cấp. Không tự chọn danh mục khi nguồn chưa có. Khi thực nhận bằng 0, Cashier phải xác nhận rõ 0 và danh sách rỗng. Thiếu thông tin đếm không tương đương xác nhận 0. Mã vai trò không cấp quyền.

Mỗi dòng kiểm đếm giữ số Courier khai độc lập với số thực đếm. Phần tối đa có thể phân bổ bằng số nhỏ hơn giữa số còn phải nộp và số thực đếm. Đây chưa phải số đã được ghi nhận. Khác biệt giữa kê khai và kiểm đếm cần xác minh ngay cả khi số đếm bằng số còn phải nộp. Không cấp dữ liệu thô của biên nhận FIN-02 cho giao diện.

| Tình huống | Kết quả đối chiếu |
|---|---|
| Thiếu, thừa, trùng hoặc thay dòng, khác phiên bản đề nghị hay ca, khoản đã nộp đủ | Từ chối toàn bộ bản đối chiếu. |
| Thu thiếu | Giữ phần chưa nộp trên đúng khoản. |
| Thu thừa | Tách riêng phần thừa. Không phân bổ qua khoản khác. |
| Tổng đếm bằng tổng phải nộp nhưng vẫn có dòng lệch | Giữ cả hai chênh lệch để xử lý theo [DEC-19](../019-cod-reconciliation-merchant-settlement/spec.md#dec19-settlement). |

Đây là phép tính nội bộ. Kết quả không phải quyền ghi hoặc chứng từ. Xác nhận thực nhận vẫn cần hai bên, nguồn ca, quyền hiện hành đến commit, chứng từ gốc, khóa chống trùng, phân bổ, hồ sơ chênh lệch và audit trong cùng giao dịch. Khi mất phản hồi phải tra biên nhận gốc trước khi gửi lại.

FE: Courier COD due/submit; Cashier count/confirm/close; Manager giám sát; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Finance liability/receipt/allocation/ledger. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-014

REQ-V3-BC-014: Xem COD thuộc Merchant. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem COD thuộc Merchant; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem COD thuộc Merchant; action «Xem COD thuộc Merchant» có success/deny/recovery states. Authorization: Chỉ đọc theo quyền; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-014-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-028

REQ-V3-BC-028: Xem COD của đơn được giao phụ trách. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem COD của đơn được giao phụ trách; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem COD của đơn được giao phụ trách; action «Xem COD của đơn được giao phụ trách» có success/deny/recovery states. Authorization: Không sửa COD đã chốt; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R03, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-028-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-040

REQ-V3-BC-040: Thực hiện điều chỉnh COD/settlement. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Thực hiện điều chỉnh COD/settlement; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Thực hiện điều chỉnh COD/settlement; action «Thực hiện điều chỉnh COD/settlement» có success/deny/recovery states. Authorization: Không mặc định được phép; cần workflow tài chính riêng; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R04, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-040-SUCCESS/DENY/RECOVERY và no PII leak. Không tạo positive endpoint/role grant cho prohibition.

### DES-BC-046

REQ-V3-BC-046: Sửa/duyệt COD. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Sửa/duyệt COD; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Sửa/duyệt COD; action «Sửa/duyệt COD» có success/deny/recovery states. Authorization: Ngoài quyền Identity; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R05, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-046-SUCCESS/DENY/RECOVERY và no PII leak. Không tạo positive endpoint/role grant cho prohibition.

### DES-BC-075

REQ-V3-BC-075: Ghi nhận khoản COD đã thu. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi nhận khoản COD đã thu; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi nhận khoản COD đã thu; action «Ghi nhận khoản COD đã thu» có success/deny/recovery states. Authorization: Đúng số tiền đã chốt; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-075-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-076

REQ-V3-BC-076: Yêu cầu nộp COD cho quỹ. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Yêu cầu nộp COD cho quỹ; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Yêu cầu nộp COD cho quỹ; action «Yêu cầu nộp COD cho quỹ» có success/deny/recovery states. Authorization: Không tự xác nhận quỹ đã nhận; [FIN03-WORKFORCE-ISOLATED-1](spec.md#fin03-workforce) chỉ SOURCE/TEST cô lập; ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-076-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-082

REQ-V3-BC-082: Thanh toán COD đã xác nhận. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Thanh toán COD đã xác nhận; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Verified Recipient channel — Thanh toán COD đã xác nhận; action «Thanh toán COD đã xác nhận» có success/deny/recovery states. Authorization: Không thay đổi cod_amount; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R10, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-082-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-086

REQ-V3-BC-086: Xem COD dự kiến/đã thu/đang giữ/đã trả. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem COD dự kiến/đã thu/đang giữ/đã trả; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem COD dự kiến/đã thu/đang giữ/đã trả; action «Xem COD dự kiến/đã thu/đang giữ/đã trả» có success/deny/recovery states. Authorization: Merchant isolation; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-086-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-092

REQ-V3-BC-092: Tiếp nhận tiền mặt COD Courier nộp. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tiếp nhận tiền mặt COD Courier nộp; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tiếp nhận tiền mặt COD Courier nộp; action «Tiếp nhận tiền mặt COD Courier nộp» có success/deny/recovery states. Authorization: Hai phía, amount và timestamp; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R12, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-092-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-093

REQ-V3-BC-093: Xác nhận nộp và ghi thiếu/thừa. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xác nhận nộp và ghi thiếu/thừa; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xác nhận nộp và ghi thiếu/thừa; action «Xác nhận nộp và ghi thiếu/thừa» có success/deny/recovery states. Authorization: Không âm thầm sửa tiền; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R12, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-093-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-094

REQ-V3-BC-094: Quản lý đối chiếu nộp COD theo ca. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Quản lý đối chiếu nộp COD theo ca; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Quản lý đối chiếu nộp COD theo ca; action «Quản lý đối chiếu nộp COD theo ca» có success/deny/recovery states. Authorization: Không tự settle Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R12, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-094-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-095

REQ-V3-BC-095: Ghi audit tiền nộp và điều chỉnh. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi audit tiền nộp và điều chỉnh; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi audit tiền nộp và điều chỉnh; action «Ghi audit tiền nộp và điều chỉnh» có success/deny/recovery states. Authorization: Không xóa receipt; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R12, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-095-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-096

REQ-V3-BC-096: Kiểm kê két quỹ/đóng ca nâng cao. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Kiểm kê két quỹ/đóng ca nâng cao; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Kiểm kê két quỹ/đóng ca nâng cao; action «Kiểm kê két quỹ/đóng ca nâng cao» có success/deny/recovery states. Authorization: Có đối chiếu kế toán; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R12, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-096-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-097

REQ-V3-BC-097: Đối soát Courier thu và nộp COD. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đối soát Courier thu và nộp COD; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đối soát Courier thu và nộp COD; action «Đối soát Courier thu và nộp COD» có success/deny/recovery states. Authorization: Phải khớp custody tiền và shipment; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R13, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-097-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-098

REQ-V3-BC-098: Phát hiện COD thiếu/thừa/trùng. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Phát hiện COD thiếu/thừa/trùng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Phát hiện COD thiếu/thừa/trùng; action «Phát hiện COD thiếu/thừa/trùng» có success/deny/recovery states. Authorization: Ledger bất biến/idempotency; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R13, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-098-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-121

REQ-V3-BC-121: Giám sát bàn giao COD tại Station. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Giám sát bàn giao COD tại Station; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Giám sát bàn giao COD tại Station; action «Giám sát bàn giao COD tại Station» có success/deny/recovery states. Authorization: Không sửa sổ cái; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R16, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-121-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-127

REQ-V3-BC-127: Đọc log đối soát COD. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đọc log đối soát COD; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đọc log đối soát COD; action «Đọc log đối soát COD» có success/deny/recovery states. Authorization: Không sửa tiền; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R17, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-127-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-161

REQ-V3-BC-161: Xem COD dự kiến, đã thu, đã nộp, đã đối soát và công nợ. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem COD dự kiến, đã thu, đã nộp, đã đối soát và công nợ; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem COD dự kiến, đã thu, đã nộp, đã đối soát và công nợ; action «Xem COD dự kiến, đã thu, đã nộp, đã đối soát và công nợ» có success/deny/recovery states. Authorization: Chỉ đọc tài chính thuộc Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-161-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-187

REQ-V3-BC-187: Xem COD dự kiến, đã thu, đang giữ và đã thanh toán. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem COD dự kiến, đã thu, đang giữ và đã thanh toán; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem COD dự kiến, đã thu, đang giữ và đã thanh toán; action «Xem COD dự kiến, đã thu, đang giữ và đã thanh toán» có success/deny/recovery states. Authorization: Không sửa dữ liệu thu COD của Courier; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-187-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-225

REQ-V3-BC-225: Xác nhận số COD cần thu và phương thức thanh toán. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xác nhận số COD cần thu và phương thức thanh toán; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xác nhận số COD cần thu và phương thức thanh toán; action «Xác nhận số COD cần thu và phương thức thanh toán» có success/deny/recovery states. Authorization: Chỉ đọc giá trị COD đã chốt; không tự đổi tiền; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-225-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-233

REQ-V3-BC-233: Giám sát Courier nộp COD tại Station. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Giám sát Courier nộp COD tại Station; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Giám sát Courier nộp COD tại Station; action «Giám sát Courier nộp COD tại Station» có success/deny/recovery states. Authorization: Cashier xác nhận tiền; manager không sửa ledger; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R16, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-233-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-280

REQ-V3-BC-280: Không mặc nhiên được đổi COD, thanh toán hoặc cấu hình bảo mật. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Không mặc nhiên được đổi COD, thanh toán hoặc cấu hình bảo mật; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Không mặc nhiên được đổi COD, thanh toán hoặc cấu hình bảo mật; action «Không mặc nhiên được đổi COD, thanh toán hoặc cấu hình bảo mật» có success/deny/recovery states. Authorization: Negative permission tests, separation of duties; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R27, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-280-SUCCESS/DENY/RECOVERY và no PII leak. Không tạo positive endpoint/role grant cho prohibition.

### DES-BC-281

REQ-V3-BC-281: Kiểm đếm COD thực nhận theo ca và từng Courier. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Kiểm đếm COD thực nhận theo ca và từng Courier; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Kiểm đếm COD thực nhận theo ca và từng Courier; action «Kiểm đếm COD thực nhận theo ca và từng Courier» có success/deny/recovery states. Authorization: Xác nhận song phương, denomination/count và số tiền đã chốt; [FIN03-WORKFORCE-ISOLATED-1](spec.md#fin03-workforce) chỉ SOURCE/TEST cô lập; ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R12, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-281-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-282

REQ-V3-BC-282: Đóng ca và đối chiếu quỹ COD thực tế. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đóng ca và đối chiếu quỹ COD thực tế; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đóng ca và đối chiếu quỹ COD thực tế; action «Đóng ca và đối chiếu quỹ COD thực tế» có success/deny/recovery states. Authorization: Biên bản đóng ca, thiếu/thừa và người chịu trách nhiệm; [FIN03-WORKFORCE-ISOLATED-1](spec.md#fin03-workforce) chỉ SOURCE/TEST cô lập; ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R12, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-282-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-283

REQ-V3-BC-283: Chuyển dữ liệu nộp tiền đã xác nhận sang đối soát. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Chuyển dữ liệu nộp tiền đã xác nhận sang đối soát; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Chuyển dữ liệu nộp tiền đã xác nhận sang đối soát; action «Chuyển dữ liệu nộp tiền đã xác nhận sang đối soát» có success/deny/recovery states. Authorization: Không tự ghi RECONCILED hay SETTLED; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R12, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-283-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-284

REQ-V3-BC-284: Ràng buộc điểm thu quỹ với Station/ca. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ràng buộc điểm thu quỹ với Station/ca; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ràng buộc điểm thu quỹ với Station/ca; action «Ràng buộc điểm thu quỹ với Station/ca» có success/deny/recovery states. Authorization: Chỉ Station được giao, actor và thời gian có chứng cứ; [FIN03-WORKFORCE-ISOLATED-1](spec.md#fin03-workforce) chỉ SOURCE/TEST cô lập; ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R12, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-284-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-285

REQ-V3-BC-285: Đối chiếu Delivered Shipment với COD thu thực tế. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đối chiếu Delivered Shipment với COD thu thực tế; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đối chiếu Delivered Shipment với COD thu thực tế; action «Đối chiếu Delivered Shipment với COD thu thực tế» có success/deny/recovery states. Authorization: Không suy luận COD từ DELIVERED; phát hiện ngoại lệ; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R13, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-285-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-295

REQ-V3-BC-295: Tiếp nhận tra soát COD và chuyển Finance. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tiếp nhận tra soát COD và chuyển Finance; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tiếp nhận tra soát COD và chuyển Finance; action «Tiếp nhận tra soát COD và chuyển Finance» có success/deny/recovery states. Authorization: Không tự sửa cod_amount; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-295-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-317

REQ-V3-BC-317: Đọc chuỗi thu-nộp-đối soát COD. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đọc chuỗi thu-nộp-đối soát COD; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đọc chuỗi thu-nộp-đối soát COD; action «Đọc chuỗi thu-nộp-đối soát COD» có success/deny/recovery states. Authorization: Không ghi remittance; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R17, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-317-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-354

REQ-V3-BC-354: Không được giả xác nhận thu/đối soát/thanh toán COD. Backend application boundary: finance xử lý COD liability/collection/remittance; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Không được giả xác nhận thu/đối soát/thanh toán COD; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource COD liability/collection/remittance. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Không được giả xác nhận thu/đối soát/thanh toán COD; action «Không được giả xác nhận thu/đối soát/thanh toán COD» có success/deny/recovery states. Authorization: Negative permission tests; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R31, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-354-SUCCESS/DENY/RECOVERY và no PII leak. Không tạo positive endpoint/role grant cho prohibition.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).


## DES-AB-RECIPIENT-COD

Trace REQ-AB-RECIPIENT-COD. Verified collection receipt/channel; BE/application: Recipient pays locked COD via supported approved/simulated method; receipt ties amount/Shipment/attempt/Courier and collection proof, not remittance/settlement. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert COD immutable to recipient; duplicate collection/payment callback once; no DELIVERED→COLLECTED inference, no real money claim; current guard và failure/replay/recovery, no mock-only success.
