# Design 016 — returns-reverse-logistics

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## Construction

BE: Orders return/state; dispatch reverse custody; warehouse QC khi WMS.

FE: Sender/Merchant yêu cầu/theo dõi; Operations tasks; Courier handover; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Return refs ở orders, custody ở dispatch, return movement ở warehouse. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

<a id="t14-current"></a>
## T14 · Điều kiện trước khi xét hoàn sau giao thất bại

[Phạm vi TEST cô lập](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7845089303)
dùng [V95.15](../../app/backend/src/test/resources/return-action-migration/V95_15__shipment_action_and_return_check.sql)
sau V93. Trong bản ghép, Hoàng đặt kiểm tra nhiệm vụ Identity V95.14 trước
V95.15 và chế độ Dispatch T14_CURRENT V95.16 sau đó. Thư mục
`return-action-migration` chỉ dùng cho thử nghiệm. Các migration ứng dụng
và quyền runtime trên bảng cũ giữ nguyên.

1. Orders lưu yêu cầu ở `shipment_action_revision` và danh sách kiện bất biến
   ở `shipment_action_item`. `current_booking_ref` trỏ khóa biên nhận Booking gốc,
   `source_ref/version` trỏ bản chuẩn bị đã chốt. Phiên bản đầu chỉ nhận
   `REQUESTED` từ người yêu cầu. Phải kiểm quyền chủ đơn hoặc membership và
   `shipment.actions.manage` đúng tổ chức, cơ sở ở luồng ghi trước khi sử dụng.
2. Identity khóa phiên và nhiệm vụ `ORDER_RETURN_DECIDE` hữu hạn theo người,
   hồ sơ và phiên bản. Chỉ owner NOLOGIN chung của Dispatch và Orders được
   dùng `orders.require_current_return_action(actor, action, revision, shipment, expected)`.
   Hàm INVOKER kiểm người xử lý khác người yêu cầu, bản đã commit mới nhất,
   nguồn gửi gốc, hạn chế từng kiện và danh sách chỉ định V93 đã commit.
   JSONB cần đúng từng `parcelId`, `designationId`, `designationVersion`, sắp
   tăng theo UUID PostgreSQL. Khi chuyển từ Java cần so thứ tự byte không dấu.
3. Chỉ tiếp tục nếu kết quả là TRUE. Dispatch đối chiếu riêng biên nhận trạm
   đã commit, Station, movement và custody. Khóa và kiểm lại trong cùng giao
   dịch READ COMMITTED tới commit. Thiếu chứng từ hoặc sai phạm vi thì dừng.
   Bước này không phê duyệt hoàn, không chuyển custody và không phát sinh tiền.

Trong TEST, [CurrentReturnEvidence.review](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CurrentReturnEvidence.java)
nhận phiên OPS đã khóa và quyền `ORDER_RETURN_DECIDE` của đúng người xử lý trên
đúng hồ sơ, phiên bản. [JdbcRequestedReturns](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcRequestedReturns.java)
đọc tập kiện và phiên bản chỉ định từ hồ sơ đã commit. Không lấy các giá trị này
từ HTTP. [StationHandbackReads](../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/StationHandbackReads.java)
phải được cấp theo trạm từ Orders. Kiểm đủ từng kiện, đúng trạm và phiên bản chỉ
định trước khi cho xem, kiểm lại bằng chứng sau callback. Phiên, quyền và các
nguồn giữ kiểm tra riêng đến commit trên cùng kết nối. Không giữ callback sau khi
hết hiệu lực. Chưa đăng ký bean, mở API hay cho phép ghi quyết định hoàn.

Còn phải nghiệm thu bản ghép với phiên hiện hành và thu hồi quyền, sau đó
kiểm chứng luồng trả người gửi, biên nhận và kiểm soát tồn kho bên dưới.

<a id="t14-approval"></a>
<a id="t14-customer-request"></a>
### T14 · Yêu cầu hoàn từ phiên Customer

Trong TEST cô lập, dùng [CustomerReturnWorkflow](../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/CustomerReturnWorkflow.java)
và [JdbcCustomerReturnRequests](../../app/backend/src/test/java/com/elogistic/backend/orders/internal/infrastructure/JdbcCustomerReturnRequests.java)
cho Drop-off non-COD sau giao thất bại. Ghép nguồn
[Dispatch của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/219/commits/4562c2bd0f8fd4662a06410c812f7f75c2037c01)
bằng `JdbcReturnDropOffEvidence::requireOriginal` trên cùng DataSource TEST.
Không đăng ký bean, cấp quyền hay mở HTTP. Pickup cần bằng chứng nguồn riêng.

1. Trong yêu cầu Customer hợp lệ, chuyển `CustomerRequestContext.current()` cho
   `request` hoặc `receipt`. Personal dùng hai phạm vi trống và phải là chủ đơn.
   Business cần cả Organization và Facility của Booking. Identity khóa tài khoản,
   phiên và chủ tổ chức. Merchant khóa membership, kiểm cơ sở đang hoạt động và
   `shipment.actions.manage`. Chỉ sử dụng quyền trong callback hiện hành.
2. [Command](../../app/backend/src/main/java/com/elogistic/backend/orders/api/CustomerReturnRequests.java)
   gồm Shipment, tập Parcel đầy đủ của một chỉ định trả trạm V93 và khóa lệnh.
   Orders đối chiếu biên nhận Booking, bản chuẩn bị và Quote đã tiêu thụ, lấy
   mã điểm gửi từ Quote. Dispatch xác minh Intake MATCHED đã commit và phiên bản
   trạm gốc. Giữ cùng giao dịch READ COMMITTED qua các bước kiểm chứng.
3. Kiểm lại từng kiện chưa giao và ghi nguyên tử `REQUESTED` phiên bản 1 với
   các dòng kiện. Sau khi commit, dùng `receipt.request()` khi giao xử lý hồ sơ.
   Khi mất phản hồi, gọi `receipt` với lệnh gốc và phiên hợp lệ. Cùng khóa,
   cùng nội dung trả chứng từ gốc. Thay đổi tập kiện gây xung đột.
4. Yêu cầu chỉ ghi nhận ý định. Trước khi duyệt vẫn cần biên nhận trạm,
   người duyệt độc lập, kiểm tra hạn chế và quyền hiện hành, gồm coverage V38
   của Business. Không suy ra chuyển custody, hoàn thành trả hàng hay hoàn tiền.

## T14 · Duyệt yêu cầu sau khi trạm thực nhận

Trong TEST cô lập, ghép V95.14–18 theo thứ tự phiên bản trước
[V95.19](../../app/backend/src/test/resources/return-decision-migration/V95_19__orders_return_decision_guards.sql)
ở thư mục riêng `return-decision-migration`. Giữ quyền và chữ ký INVOKER cũ.
Không cấu hình bean hoặc API mặc định. Thiếu T14_CURRENT thì không ghi.

1. Issuer khóa phiên OPS và nhiệm vụ ORDER_RETURN_DECIDE của đúng người
   trên yêu cầu phiên bản 1 đã commit. [ReturnApprovals.Access](../../app/backend/src/main/java/com/elogistic/backend/orders/api/ReturnApprovals.java)
   kiểm `requireDuty` trên chính giao dịch, giữ kiểm độc lập tới commit.
   `requireEligible` phải xác minh quyền yêu cầu gốc, điểm gửi, restriction,
   hold và tranh chấp. Thiếu nguồn thì dừng.
2. Gọi `CurrentReturnEvidence.approve` trong cùng giao dịch READ COMMITTED.
   [JdbcReturnApprovals](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcReturnApprovals.java)
   khóa lệnh của người duyệt và hồ sơ, chỉ ghi APPROVED phiên bản 2 bên
   trong callback còn hiệu lực của Station. So từng kiện, chỉ định và biên
   nhận đã commit. Nhiều kiện có thể chung một biên nhận. PostgreSQL kiểm
   lại phiên, nhiệm vụ và proof thật qua Dispatch khi ghi và khi commit.
   Các tham chiếu phiên chỉ có hiệu lực trong giao dịch.
3. Khi kiểm lại yêu cầu gốc, chỉ bỏ qua phiên bản 2 do cùng người duyệt
   đang ghi trong chính giao dịch này. Sau commit, yêu cầu đã đóng và
   chỉ quyết định đã ghi mới làm đầu vào lập chuyến. Tra lại cùng lệnh
   với quyền hiện hành trả biên nhận gốc. Đổi nội dung cùng khóa bị chặn.
   Quyết định không tạo movement, RETURNED, hoàn cước hoặc quyền lập chuyến.

**Tra quyết định sau commit trong TEST**. Driver 1279 dùng
`ReturnApprovals.Receipts.receipt(ReceiptAccess, Command)` của cùng
`JdbcReturnApprovals`. Gửi yêu cầu phiên bản 1 và khóa gốc của lệnh duyệt
trong một giao dịch READ COMMITTED mới. Giữ giao dịch cho phép khóa như
khi duyệt. Nhánh tra cứu không ghi dữ liệu và không nhận callback ghi.

Issuer độc lập chỉ cấp `ReceiptAccess.requireReceiptDuty(resource, original)`
cho chính người duyệt với phiên OPS hiện hành, `ORDER_RETURN_DECIDE` và
nhiệm vụ đúng hồ sơ, giữ kiểm tra riêng đến commit. Phải kiểm được quyền
đọc khi yêu cầu đã đóng. Không sửa điều kiện v1 còn mở của `T14_CURRENT`,
không dùng quyền tra cứu cho thao tác duyệt hoặc lập chuyến. Thiếu issuer
hoặc quyền hết hiệu lực thì dừng.

Tra dưới khóa của người duyệt, khóa lệnh và hồ sơ. Đối chiếu nội dung
lệnh, hồ sơ, loại RETURN và quyết định APPROVED đã commit ở phiên bản 2.
Kết quả chỉ gồm `authorization`, `receiptId` và `decidedAt` gốc.
Khác nội dung cùng khóa trả `RETURN_KEY_CONFLICT`. Không tìm thấy thì
giữ kết quả chưa xác định. Không gọi lại lệnh duyệt hay tạo chuyến
dựa trên kết quả rỗng. Planner vẫn cần phân công riêng và kiểm nguồn
hiện hành trước khi dùng quyết định.

<a id="t14-v38"></a>
### T14-ELIGIBILITY-1339 · Quyền yêu cầu gốc và tranh chấp Business

Chỉ áp dụng với lô Business non-COD mới trong PostgreSQL TEST cô lập.
Trước Booking, driver 1279 phải xác nhận mọi tranh chấp cản hoàn của lô
đều đi qua V38. Tạo [JdbcBusinessReturnEligibility](../../app/backend/src/test/java/com/elogistic/backend/orders/internal/infrastructure/JdbcBusinessReturnEligibility.java)
ngoài giao dịch với đúng Organization, Facility, khóa lệnh Booking và nguồn
xác nhận phạm vi này. Giữ cùng đối tượng đến khi xét hoàn. Mốc giao dịch
PostgreSQL chỉ chứng minh lô đủ mới. Nếu mất bằng chứng phạm vi nguồn,
không thể dựng lại từ dữ liệu lịch sử hoặc kết quả truy vấn rỗng.

Trong `ReturnApprovals.Access.requireEligible`, gọi `requireEligible(resource,
action, rows)` trên cùng kết nối READ COMMITTED. Đối chiếu yêu cầu gốc và tập
kiện. Xác minh danh tính cùng quyền `shipment.actions.manage` của người yêu
cầu tại đúng Organization và Facility. Đồng bộ với writer V38 theo thứ tự
khóa 730023 → 730022 → 730035. Kiểm lại trước commit và chặn nếu có bất kỳ
hồ sơ nào của Organization và Shipment, kể cả `CLOSED_WITHOUT_DECISION`.
Các kiểm tra của T14_CURRENT, quyền OPS và bằng chứng trạm vẫn bắt buộc.
Phạm vi này không thay chính sách tranh chấp ngoài lô TEST đã xác minh.

<a id="t14-routing"></a>
## T14 · Chỉ định điểm gửi cho lập chuyến sau khi duyệt

[ReturnRoutingReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/ReturnRoutingReads.java)
phục vụ lập chuyến ngược. Trong TEST ghép tường minh
[JdbcReturnRoutingReads](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcReturnRoutingReads.java)
trong giao dịch READ COMMITTED của workflow. V95.15 chỉ tạo được yêu cầu,
vì vậy không có kết quả dương cho tới khi có bên ghi quyết định thật.

1. Đầu vào là mã hồ sơ và phiên bản **quyết định**, vận đơn và tập kiện
   chính xác. Kiểm quyền lập chuyến độc lập trước khi đọc. Access.plannerId
   lấy tài khoản của người lập từ phiên OPS tại trạm giữ hàng. Orders loại
   người duyệt, kể cả khi dùng phiên khác. Từ chối thiếu hoặc đổi người
   trong callback. Dispatch giữ kiểm tra phiên, trạm, phân công hữu hạn
   đúng hồ sơ, SITE_READ, TRANSFER_READ và TRANSFER_PREPARE tới commit.
   Không trả tài khoản người duyệt qua port. Dùng khóa hồ sơ,
   kế đến khóa hạn chế và giao thành công theo thứ tự UUID PostgreSQL của
   kiện đã lưu. Chỉ dùng quyết định APPROVED đã commit, phiên bản 2 của
   cùng hồ sơ REQUESTED phiên bản 1. Mỗi previous_decision_ref trỏ đúng
   revision_id của yêu cầu. Hai tập kiện và phiên bản hạn chế phải trùng khớp.
2. Orders đối chiếu Booking, điểm gửi và chính sách nguồn. Mỗi kiện phải
   khớp chỉ định HANDBACK V93 và có handback_receipt_ref. Trong
   Access.requirePlanning, phía vận hành đối chiếu riêng từng bộ
   (Shipment, Parcel, designation ID/version, receipt ID) với biên nhận
   đã commit, kiểm trạm, hành trình, người giữ, quyền và điều kiện chặn
   hiện hành. Thiếu một kiện, khác phiên bản hoặc không xác minh được thì
   dừng. Không coi sự tồn tại của một UUID là chứng cứ bàn giao.
3. Dispatch chỉ sử dụng Route qua View.requireCurrent trên cùng luồng
   và ConnectionHolder. Route gồm selection, preparation, quoteId và
   origin gốc đã khóa. Không trả danh tính, địa chỉ hoặc dữ liệu thu tiền.
   View hết hạn khi callback kết thúc. Mỗi bên giữ kiểm tra riêng tới
   commit. Không tái sử dụng quyền xét duyệt T14_CURRENT để lập chuyến.
   Việc đọc không thay đổi custody hay xác nhận đã trả cho người gửi.

Trong TEST, sau V95.15 của Orders và V95.16 khi ghép Dispatch, dùng
[V95.17](../../app/backend/src/test/resources/return-action-migration/V95_17__orders_return_routing_proof.sql).
Chỉ owner NOLOGIN chung gọi INVOKER
`orders.require_current_return_routing(planner uuid, action uuid, revision bigint, shipment uuid, expected jsonb)`.
Runtime và PUBLIC không có EXECUTE. Dispatch khóa phiên và phạm vi trước
khi truyền ID người lập từ phiên cùng mảng tăng theo UUID PostgreSQL với
đúng bốn khóa `parcelId`, `designationId`, `designationVersion`, `receiptId`
cho mỗi kiện. Chỉ TRUE mới được kiểm tiếp biên nhận, movement và holder
ở Dispatch. V95.17 không tạo quyết định, quyền truy cập hay lệnh lập chuyến.

### Ca C · Dịch vụ chiều hoàn của Business Drop-off non-COD (TEST)

Theo [quyết định của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7881644956),
giữ đúng loại dịch vụ đã đặt. Trong bản ghép cô lập, gọi
[JdbcBusinessReturnService.withBookedRoute](../../app/backend/src/test/java/com/elogistic/backend/orders/internal/infrastructure/JdbcBusinessReturnService.java)
với cùng Access, Selection và nguồn HistoricalTariffServices trên cùng DataSource
của T14. Callback nhận View còn hiệu lực và `BookedRoute` gồm Selection đã xác minh
(quyết định v2, Shipment, tập kiện), serviceCode, datasetVersion, originCode và
destinationCode theo đúng chiều đặt ban đầu. Đối chiếu Selection với
`view.requireCurrent(holder, selection)` trong callback. Orders kiểm lại dữ liệu
đến commit. Bản sao kết quả không cấp quyền lập chuyến. Chữ ký `withCurrent`
cũ chỉ cung cấp mã dịch vụ. Dùng `withBookedRoute` khi ghép Network để có đủ
dữ liệu theo [yêu cầu của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7881718394).
Orders đối chiếu
quyết định v2, tập kiện, Booking, biên nhận, kho, Preparation, Quote và phiên bản
biểu phí bất biến. Không định giá lại hoặc đảo chiều dữ liệu báo giá.

Network phải xác minh đúng một tuyến ngược đã công bố riêng cho quyết định
đó từ trạm đang giữ đến DropOff gốc, cùng tập kiện và dịch vụ. Kiểm đúng
hai điểm và phiên bản, dataset, vùng, mã điểm gửi chiều hoàn, phiên bản
coverage, link có hướng, hiệu lực theo giờ DB và năng lực nhận tại đích
đến commit. Không mượn quyền Inventory hoặc coi mã dịch vụ là bằng chứng
tuyến. Thiếu nguồn, hết hiệu lực, không có tuyến hoặc nhiều tuyến đều chặn
lập chuyến và giữ nguyên custody. Không tạo quyền ghi, biên nhận hay phí hoàn.

#### Giới hạn lập chuyến hoàn C trong TEST cô lập

Theo [quyết định của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7889819541),
chỉ nhân viên đã được phân công V95.18 tại trạm giữ hàng (A2 trong ca C),
khác người duyệt hoàn, được tiếp tục sau khi `T14_PLAN` đạt. Kiểm tra riêng
quyền hiện hành tại đúng trạm của từng thao tác, quyền của lái xe ở hai đầu
và hiệu lực phân công. Trạm phải đã nhận lại đủ hai kiện. Quyết định
`APPROVED` v2 phải còn hiệu lực, đúng Shipment, tập kiện, phiên bản và tuyến
ngược đến điểm gửi gốc (A1). Chặn nếu có hold, tranh chấp, phân bổ trùng,
thiếu nguồn hoặc DB không ràng buộc được đúng quyết định với thao tác ghi.

Giữ các kiểm tra đến commit. Tái sử dụng phân loại, tạo và niêm phong
Manifest, lập chuyến đến `ASSIGNED`. Kiểm tra sai phạm vi, ghi trùng và
rollback. Dừng trước bàn giao, chuyển custody, xuất chuyến và ghi `RETURNED`.
Không thêm quyền, HTTP hoặc mở phiên. Trạng thái `ASSIGNED` chỉ xác nhận
phân công. Phần xác minh người nhận và biên nhận cuối vẫn độc lập.

### Đối chiếu chiều hoàn ở cơ sở dữ liệu TEST

Theo [hai thay đổi DB được duyệt cho C](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7890002366),
[V95.23](../../app/backend/src/test/resources/return-planning-migration/V95_23__orders_return_leg_binding.sql)
bổ sung hàm nội bộ `orders.require_current_return_leg(action, revision, shipment, planner, expected, route)`.
Chỉ chấp nhận kết quả TRUE. Hàm gọi lại kiểm tra V95.17 rồi so dịch vụ gốc,
phiên bản dữ liệu, hai vùng, trạm A2 đã nhận lại cả hai kiện và điểm gửi A1
ghi trong quyết định v2 với 13 trường tuyến V68. Không tính lại cước.
Runtime và PUBLIC không có quyền gọi trực tiếp.

Dispatch kiểm tra tuyến ngược đã công bố riêng, tính duy nhất, năng lực,
hiệu lực, phiên bản và quyền trong cùng giao dịch đến commit. Gắn quyết
định v2 bất biến với biên nhận của từng lệnh phân loại, tạo Manifest,
niêm phong và lập chuyến. Khi khôi phục phải đối chiếu lại đúng liên kết.
Giá trị NULL của biên nhận cũ không cấp quyền cho chiều hoàn. Chưa xác
minh được nguồn công bố thì dừng trước ghi.

#### C268 — Kiểm tra Orders sau khi lập chuyến

[Phạm vi TEST cô lập](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7900865143)
chỉ mở phần kiểm tra điều kiện bàn giao. Trong giao dịch Spring READ COMMITTED
của lệnh, dùng lại [JdbcBusinessReturnEligibility](../../app/backend/src/test/java/com/elogistic/backend/orders/internal/infrastructure/JdbcBusinessReturnEligibility.java)
đã xác lập trước Booking. Gọi `requireApproved(holder, actionV2, shipmentId, parcelIds)`
với chính `ConnectionHolder` đang gắn với DataSource, quyết định và hai mã kiện
từ biên nhận TRIP_CREATE đã commit. Không nhận mã người yêu cầu từ client.
Orders khóa quyết định và nguồn từng kiện, kiểm yêu cầu gốc, quyền
`shipment.actions.manage` đúng tổ chức và cơ sở gốc, cùng nguồn V38 bao phủ
lô TEST. Mọi hồ sơ tranh chấp đều chặn. Nguồn phải còn hợp lệ đến commit.
Không tách giao dịch, tái dùng kết quả cũ hoặc gọi lại kiểm REQUESTED v1.

Dispatch vẫn kiểm V95.23 với người lập chuyến gốc, tuyến, quyền và chứng cứ
hai phía. Trước chuyển phải đúng hai kiện ở A2. Sau chuyển kiểm chuỗi từ
movement nhận lại tại A2 tới đúng tài xế, giữ kiểm tra đến commit.
Kiểm tra Orders độc lập với người đang giữ kiện. Không áp điều kiện A2
vẫn giữ sau chuyển. Chưa cho chạy chuyến hoặc trả người gửi.


<a id="t14-orders"></a>
## T14 — Kiểm tra bàn giao cho người gửi

Theo [quyết định LOCAL/TEST ngày 17/12](https://github.com/phamquoainam/logistics-capstone-project/blob/73abe9acc9151b5bd86ef18d6890755edfee3317/specs/016-returns-reverse-logistics/spec.md#t14-return),
[ReturnHandoverReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/ReturnHandoverReads.java)
là hợp đồng đọc nội bộ sau quyết định hoàn có hiệu lực. Giữ hai nguồn
[trả trạm và bằng chứng lần giao](../015-lastmile-attempt-pod/design.md#bc077-handback-designation)
riêng. Không dùng yêu cầu trả trạm, biên nhận ở trạm hay RETURN_REVIEW thay quyết định hoàn.

1. Workflow cấp Access trên giao dịch gốc, xác minh actor, thao tác, phiên bản quyết định và phạm vi trước truy vấn. Orders phải khóa và đối chiếu quyết định, Booking, bản chuẩn bị trước BOOK, Quote, Shipment và chính xác tập Parcel được phép bàn giao. Không lấy tập kiện từ trang hoặc từ client.
2. DropOff dùng đúng tham chiếu trạm gửi gốc đã xác minh. Pickup dùng phiên bản yêu cầu gốc liên kết điểm lấy hàng đã chốt, không suy ra điểm hoàn từ trạm tiếp nhận. Khi nguồn không xác minh được thì chặn và chuyển xác minh. Không đưa địa chỉ vào port.
3. Kiểm định danh người nhận qua nguồn tin cậy. Personal phải đúng chủ đơn. Business phải đúng tổ chức và cơ sở, còn membership và quyền nhận hoàn. Với [C Business TEST](spec.md#t14-return), Identity và Merchant phải kiểm membership hiện hành, Facility gốc đang hoạt động và nguồn ủy quyền nhận hoàn riêng theo `Recipient.accountId`, `Booking.sender` (Organization và Facility) và `Decision.authorization` (ID và phiên bản). Không dùng `Recipient.scope` hoặc kết quả kiểm quyền chung để chứng minh ủy quyền. Nguồn cấp giữ khóa và kiểm lại hiệu lực, thu hồi đến commit trên giao dịch gốc. Operations kiểm điểm hoạt động, quyền, holder, tập kiện và hold, restriction, dispute. Access.requireHandover phải kiểm các bằng chứng hiện hành trước khi trả Current.
4. OPS-11 gọi View.requireExact với điểm thực, tài khoản đã xác minh và tập kiện thực. Không dùng dữ liệu sao chép làm quyền. View hết hiệu lực khi thoát callback. Mỗi bên giữ khóa và kiểm lại độc lập đến commit trên cùng luồng, kết nối và giao dịch. T14 chỉ hoàn tất từ biên nhận thật, custody và audit nguyên tử. WMS còn cần QC.

[ReturnHandoverView](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/ReturnHandoverView.java)
chỉ thực thi kiểm tra trong callback. Cần đối chứng khóa, thu hồi muộn, rollback,
replay và khôi phục chứng từ với nguồn thật.

#### C-T14-RECIPIENT-TEST-1

Trong ca C Business Drop-off hai kiện, truyền
[JdbcBusinessReturnHandoverReads](../../app/backend/src/test/java/com/elogistic/backend/orders/internal/infrastructure/JdbcBusinessReturnHandoverReads.java)
vào `ReturnHandoverReview.verify` trên cùng giao dịch TEST. Giữ nguyên
`JdbcBusinessReturnEligibility` đã ràng buộc với lô mới trước Booking để kiểm
nguồn tranh chấp V38 và quyền người yêu cầu tại kho. `VerifiedRecipient.requireAccount`
lấy tài khoản người thực nhận do Identity xác minh trên resource và quyết định
đang xét. Identity giữ kiểm tra riêng đến commit. Orders kiểm quyết định
APPROVED v2 đã commit, nguồn Booking, điểm gửi và hai kiện trước khi chiếu
qua `ReturnHandoverView`. Thiếu nguồn hoặc sai phiên bản làm giao dịch rollback.
Kết quả đọc chỉ dùng đối chiếu với chứng từ vật lý của Operations.

[Migration V95.22](../../app/backend/src/test/resources/return-recipient-migration/V95_22__return_recipient_mandate.sql)
chỉ dùng qua `classpath:return-recipient-migration` trong TEST cô lập.
Bản ghép OPS dùng V95.20 → V95.22. V95.21 riêng của Task C không áp dụng
cho Admin. Không khởi tạo ủy quyền khi migrate, Booking hoặc duyệt hoàn.

Sau khi quyết định APPROVED v2 đã commit, chỉ chủ fixture TEST dùng
[ReturnRecipientFixture](../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/ReturnRecipientFixture.java)
trên kết nối riêng, giao dịch READ COMMITTED của owner. Chỉ định rõ tài khoản
đã xác minh và membership hiện hành của tài khoản đó, độc lập với vai trò và
người yêu cầu. Không tạo tài khoản. `issue` khóa theo Merchant, đối chiếu quyết định
và Booking, ghi một lần với hạn cụ thể. `revoke` thêm sự kiện liên kết mã cấp.
Không ghi đè, gia hạn hay dùng lại quyết định đã thu hồi. Runtime chỉ SELECT.

Trong `Access.requireHandover`, sau kiểm Identity và nguồn Orders, gọi
[JdbcReturnRecipientMandates.requireCurrent](../../app/backend/src/test/java/com/elogistic/backend/merchant/internal/infrastructure/JdbcReturnRecipientMandates.java)
với ConnectionHolder gốc và Scope từ tài khoản, membership, Organization, Facility
gốc, Shipment và quyết định hiện hành. Reader kiểm bản cấp đã commit, khoảng
hiệu lực nửa mở, phiên bản quyền và thu hồi dưới khóa giao dịch Merchant
`(730023,1)`, rồi kiểm lại trước commit. Phải giữ kiểm tra Identity, quyết định,
điểm, hold, người giữ và tập kiện riêng. Không có HTTP, quyền cấp qua runtime,
biên nhận bàn giao người gửi hoặc chuyển custody trong thay đổi này.

<a id="pre-intake-cancellation"></a>
### CUS-07 · Ca D · Hủy trước tiếp nhận

V95.21 chỉ chạy trong PostgreSQL TEST dùng một lần thuộc nhóm `task_c_*`.
Bộ thử Handback trên `argopost_admin_uat_*` dùng các migration T14 đến V95.19.
Kiểm thử hủy đơn và kiểm tra tạo mới, nâng cấp trên `task_c_*` nạp thêm
`classpath:cancellation-migration` sau V95.19 và đối chiếu phiên bản V95.21.

Chính sách hủy trước tiếp nhận yêu cầu nguồn cước
pilot duy nhất. Chỉ xét đơn Drop-off non-COD mới đã commit sau migration, có
biên nhận Booking gốc, đủ kiện và V69 phiên bản 1 không vướng chặn. Đối chiếu
nghĩa vụ UNPAID đúng chủ thể, báo giá, số VND và phạm vi. Nếu có nguồn tài
chính khác thì dừng để xác minh lịch sử thu. Không tự sửa cước hoặc ghi hoàn tiền.

- CustomerAdmission giữ phiên hiện hành. Orders nhận chủ thể từ Access do bên
  xác thực cấp. Business cần quyền `shipment.actions.manage` đúng Organization
  và Facility đang hoạt động. Kiểm lại tại commit, chặn khi có hồ sơ tranh chấp.
- `JdbcPreIntakeCancellations.cancel` dùng khóa gốc, Shipment và đúng toàn bộ
  Parcel. Chỉ `CANCEL/CANCELLED` đã commit mới có hiệu lực. `REQUESTED` vẫn là
  yêu cầu. Lặp cùng nội dung trả biên nhận cũ sau kiểm quyền, khác nội dung bị chặn.
- Khi mất phản hồi, gọi `JdbcPreIntakeCancellations.receipt` với khóa và nội dung
  gốc. Không tìm thấy biên nhận không kích hoạt lệnh mới. Dùng chung
  `CustomerShipmentActionAdmission` với T14 để kiểm phiên và quyền tại kho.
  Trước khi đọc theo khóa, Orders đối chiếu chủ đơn hoặc tổ chức và kho trên
  Booking, kể cả khi một người có quyền ở nhiều kho. Lấy khóa Merchant và
  tranh chấp trước khóa Intake. Hồ sơ `CLOSED_WITHOUT_DECISION` vẫn chặn hủy.
- Bên Station gọi `PreIntakeCancellations.requireNotCancelled(resource, shipment, parcels)`
  trong cùng giao dịch READ COMMITTED sau khóa (730021,1), trước ghi tiếp nhận
  mới. Dùng resource gốc của DataSource, danh sách kiện từ nguồn Orders. Lỗi
  hoặc thiếu nguồn phải hủy giao dịch. Kiểm tra này không cấp quyền Intake.
  Nếu Intake đã commit trước, Orders từ chối hủy và giữ nguyên custody.

Khi `cancel` bị từ chối, Orders buộc giao dịch gốc rollback kể cả khi bên gọi
bắt lỗi sau khi ghi tạm quyết định và các kiện. Kiểm thử PostgreSQL cô lập
đã ghép [cả hai thứ tự hủy và Intake](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7879899889).

Trong bộ thử cô lập, `CustomerCancellationHttp` chỉ được đăng ký khi bật
`pre-intake-test` cùng Customer, Identity và PostgreSQL trong TEST/SANDBOX.
Không đưa controller vào artifact chạy chung. Dùng POST qua HTTPS cùng Origin,
phiên Customer hiện hành, CSRF và đúng một `Idempotency-Key` UUID.

| Chủ đơn | Đường dẫn hủy | JSON |
| --- | --- | --- |
| Personal | `/api/v1/customer/shipments/{shipment}/cancellation` | `parcelIds` |
| Business | `/api/v1/merchant-organizations/{organization}/shipments/{shipment}/cancellation` | `parcelIds`, `facilityId` |

Gửi đủ UUID kiện, không trùng. Không nhận query hoặc trường khác. Tra cứu bằng
POST thêm `/receipt` sau cùng đường dẫn, giữ khóa và nội dung gốc. Cả hai trả
200 với đúng `id`, `recordedAt` của quyết định đã lưu và `Cache-Control: no-store`.
Tra cứu 204 chưa thấy biên nhận, không tự gửi lại lệnh. Kiểm lại quyền cho cả
hai thao tác. Trả 404 như nhau khi không tìm thấy đơn hoặc đơn ngoài phạm vi
Booking. Sau 409 cần đọc lại trước khi xử lý, không suy ra hủy thành công.
Khi nguồn chưa sẵn sàng hoặc mất phản hồi, giữ khóa để tra lại. Web giữ lệnh
gốc trong bộ nhớ của phiên hiện tại và xóa khi đăng xuất. Không ghi khóa vào
URL, log hay bộ nhớ bền của trình duyệt. Sau khi đóng hoặc tải lại toàn bộ trang,
không suy trạng thái hủy từ nhãn, số tiền hoặc trạng thái bàn giao.

**Đọc trạng thái sau tải lại — D-CANCELLATION-RELOAD-STATUS-TEST-1 (Owner duyệt
22/12).** Trong đúng composition TEST mặc định tắt ở trên, GET trên hai đường
dẫn `/cancellation` trả trạng thái đã lưu mà không cần khóa lệnh cũ. Không nhận
query hoặc body. Orders tự lấy Facility và toàn bộ Parcel từ Booking; Personal
phải là chủ đơn, Business phải còn membership và `shipment.actions.manage` tại
đúng Organization/Facility gốc. Identity và Merchant giữ khóa, quyền hiện hành
đến commit; Orders giữ cùng khóa Intake/cancellation để đọc nhất quán.

200 chỉ gồm `status: CANCELLED`, `id` và `recordedAt` UTC của revision đã commit,
đúng đầy đủ tập kiện. 204 chỉ khi nguồn TEST đã được xác minh đầy đủ và chưa có
quyết định hủy; không cấp quyền hủy hoặc bàn giao. Thiếu nguồn, policy, tập kiện
hoặc binding phải fail closed. Mọi phản hồi dùng `Cache-Control: no-store`.
Không công bố khóa, digest, người thực hiện hay dữ liệu tài chính. POST và tra
biên nhận bằng khóa gốc giữ nguyên. Không thêm DB/IAM hoặc bật target dùng chung.

Web kiểm tra trạng thái trước khi hiện nội dung giao hàng. Khi có revision hủy,
hiện biên nhận/thời điểm gốc và ẩn thao tác hủy, nhãn cùng trạng thái chờ bàn giao.
Khi không đọc được nguồn, hiện lỗi và nút đọc lại; không tự gửi lệnh hủy mới.
Browser/HTTPS/PostgreSQL kiểm cả Personal và Business reload, không thêm POST,
giữ đúng một revision/hai dòng kiện, không phát sinh custody; kiểm sai chủ đơn,
quyền Business bị thu hồi, nguồn thiếu/tắt và các race/rollback đã có.

Để kiểm tra trên PostgreSQL TEST dùng một lần, build riêng Customer với
`VITE_PRE_INTAKE_TEST=true` cho HTTPS loopback. Chạy
`IdentityGrantApplicationTests#nwsRealHttpsBrowserAndPostgres` theo quy trình
TEST hiện hành với `-Dtest.customer.cancellation=PERSONAL` hoặc
`-Dtest.customer.cancellation=BUSINESS`. Khi không chọn biến thể, giữ luồng
Station mặc định. Trong mỗi biến thể, trạm nhận đủ hai kiện của đơn thứ nhất.
Màn hình đã mở trước lúc nhận phải bị từ chối hủy. Đơn thứ hai chưa được nhận
phải có đúng một quyết định hủy và đủ hai kiện gốc. Cả hai giữ cước UNPAID.
Business chọn kho trên Web và kiểm lại quyền tại đúng kho khi ghi nhận.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-052

REQ-V3-BC-052: Điều phối hoàn hàng theo workflow. Backend application boundary: orders xử lý return authorization/events; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Điều phối hoàn hàng theo workflow; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource return authorization/events. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Điều phối hoàn hàng theo workflow; action «Điều phối hoàn hàng theo workflow» có success/deny/recovery states. Authorization: Không xóa lịch sử delivery; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R06, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-052-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-067

REQ-V3-BC-067: Nhận kiện giao thất bại/đang hoàn. Backend application boundary: orders xử lý return authorization/events; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Nhận kiện giao thất bại/đang hoàn; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource return authorization/events. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Nhận kiện giao thất bại/đang hoàn; action «Nhận kiện giao thất bại/đang hoàn» có success/deny/recovery states. Authorization: Đúng trạng thái custody; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R08, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-067-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-077

REQ-V3-BC-077: Trả kiện giao thất bại về Station. Backend application boundary: orders xử lý return authorization/events; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Trả kiện giao thất bại về Station; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource return authorization/events. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Trả kiện giao thất bại về Station; action «Trả kiện giao thất bại về Station» có success/deny/recovery states. Authorization: Có custody handover; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-077-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-111

REQ-V3-BC-111: Theo dõi ticket liên quan hoàn hàng. Backend application boundary: orders xử lý return authorization/events; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi ticket liên quan hoàn hàng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource return authorization/events. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi ticket liên quan hoàn hàng; action «Theo dõi ticket liên quan hoàn hàng» có success/deny/recovery states. Authorization: Không tự sửa custody; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-111-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-146

REQ-V3-BC-146: Theo dõi và quản lý hoàn trả kiện gửi lẻ. Backend application boundary: orders xử lý return authorization/events; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi và quản lý hoàn trả kiện gửi lẻ; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource return authorization/events. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Personal — Theo dõi và quản lý hoàn trả kiện gửi lẻ; action «Theo dõi và quản lý hoàn trả kiện gửi lẻ» có success/deny/recovery states. Authorization: Return events/custody rõ ràng; permission code DECISION_REQUIRED (no runtime allowlist expansion); PERSONAL_OWNER. Test fixtures riêng: valid R18, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-146-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-178

REQ-V3-BC-178: Yêu cầu hoàn/thu hồi Shipment theo quyền và trạng thái. Backend application boundary: orders xử lý return authorization/events; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Yêu cầu hoàn/thu hồi Shipment theo quyền và trạng thái; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource return authorization/events. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Yêu cầu hoàn/thu hồi Shipment theo quyền và trạng thái; action «Yêu cầu hoàn/thu hồi Shipment theo quyền và trạng thái» có success/deny/recovery states. Authorization: Hàng đã pickup phải đi reverse logistics; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R03, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-178-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-198

REQ-V3-BC-198: Theo dõi hoàn hàng và trao đổi kết quả với Recipient. Backend application boundary: orders xử lý return authorization/events; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi hoàn hàng và trao đổi kết quả với Recipient; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource return authorization/events. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Theo dõi hoàn hàng và trao đổi kết quả với Recipient; action «Theo dõi hoàn hàng và trao đổi kết quả với Recipient» có success/deny/recovery states. Authorization: Không thao tác custody của hãng; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R21, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-198-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).


## DES-AB-RETURNS

Trace REQ-AB-RETURNS. Personal/Merchant return visibility and authorized request; BE/application: After pickup use reverse logistics, never ordinary cancel; return authorization/source/evidence/status/custody visible by ownership. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Failure/return/retry request cannot silently set custody or refund; historical delivery attempts preserved; rejected request reason safe; current guard và failure/replay/recovery, no mock-only success.
