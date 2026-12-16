# Design 010 — pickup-dispatch-execution

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## Construction

BE: Pickup pool/assignment/version/attempt/scan/custody API.

FE: Operations assignment; Courier check-in/scan/failure; Sender request; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Dispatch assignment/custody; orders state; workflow cùng DB khi cần. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

<a id="m51-pickup-local-test-policy"></a>
## Chính sách Pickup M5.1 — LOCAL/TEST

Owner Nam chấp thuận phạm vi nghiệp vụ này theo quyết định
`M5.1 PICKUP BUSINESS POLICY LOCAL/TEST` ngày 12/12/2026 ICT.
[Trao đổi chính thức và xác nhận Owner](https://github.com/phamquoainam/logistics-capstone-project/pull/146#issuecomment-7617661285).
Ngày 16/12/2026 Nam duyệt [phạm vi kỹ thuật V88](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7757348420)
cho SOURCE/TEST LOCAL/TEST. Chỉ kiểm thử cô lập, mặc định tắt. Không cài policy,
migrate 19443/5743, cấp quyền IAM, mở phiên, cho phép COD Pickup hay Production.
Chưa nghiệm thu runtime M5.1.

### Booking, Coverage và giá

- Chỉ Booking mới của Personal/Business non-COD. Người gửi chọn rõ Pickup
  trước khi xác nhận Quote/Booking. Drop-off đã ghi giữ nguyên phương thức,
  hành trình, giá, nghĩa vụ tài chính và lịch sử.
- Slot là quyết định có version theo area/service, mang timezone rõ ràng và
  nằm trong giờ phục vụ hợp lệ. Coverage xác định đúng một Station nhận đang
  active và có thẩm quyền. dropOffCode và Merchant Facility không xác định
  Station nhận Pickup. Thiếu nguồn, hết hiệu lực, unavailable hoặc mơ hồ
  đều fail closed.
- Quote gắn rõ Pickup, biểu phí vận chuyển hiện hành đã được duyệt và phụ phí
  Pickup bằng 0 của **phiên bản LOCAL/TEST được duyệt**. Phụ phí là dữ liệu policy
  versioned. Quote/Booking giữ immutable snapshot và exact Parcel set.
- Booking lưu các tham chiếu về phương thức, slot và quyết định Coverage/Site
  đúng version. CUS-06 quản lý Pickup Request có version riêng. Transaction
  liên quan xác minh lại current request, Coverage, Site và Slot từ nguồn sở hữu.

### Hủy, đổi lịch và custody

- Người gửi có current authorized scope chỉ được hủy hoặc đổi lịch trước khi
  phân công. Đổi lịch ghi version mới và kiểm lại Coverage/Slot. Cả hai thao tác
  làm mất hiệu lực version cũ đối với pool và assignment.
- Assignment và hủy/đổi lịch phải kiểm lại current version trong transaction,
  bảo đảm tối đa một kết quả hợp lệ. Phân công xong thì chặn hủy/đổi lịch.
- Sau khi Courier đã thực nhận, giữ immutable proof/history và current
  custody đến khi có policy handback/Return riêng và chuyển giao vật lý thật.
  Request, Booking hay Merchant READY chỉ xác nhận đặt lịch hoặc chuẩn bị.
  Chúng không cấp quyền tự giải phóng assignment, chuyển holder hay tạo Return.

### Hợp đồng bàn giao logic

Các binding dưới đây là yêu cầu ngữ nghĩa cho typed ports theo owner. Tên kiểu,
ABI/HTTP, quyền, schema và encoding cụ thể vẫn thuộc thiết kế kỹ thuật.

| Nguồn sở hữu | Consumer | Binding và kiểm tra bắt buộc |
|---|---|---|
| Nam · CUS-06 | DSP-02, CUR-05, OPS-10 | Request/version và trạng thái hiện hành, Booking/Shipment, exact expected Parcel set, điểm lấy, slot có timezone, versioned Coverage/Station decision references. Đọc theo scope và phân biệt unavailable với trạng thái đã hủy. |
| Triết · DSP-02/CUR-05 | OPS-10 | Assignment/version hiện hành, Courier giữ kiện, committed pickup proof, Station nhận, tập kiện thực nhận theo contract được duyệt. Recheck request tại assignment/nhận kiện. |
| Hoàng · OPS-10 | Inventory và Tracking | Current request, committed proof, đúng Station và current Courier custody; genuine receipt và holder transition theo [Design 011](../011-station-intake-walkin-custody/design.md#m51-pickup-station-receipt-boundary). |

Dùng lại scope và source hiện có. Giữ địa chỉ chi tiết, nội dung mã vạch và bằng
chứng riêng tại owner, chỉ đưa dữ liệu tối thiểu cần cho thao tác hợp lệ. Binding
thông tin không phải quyền thực hiện mutation và không thay kiểm tra currentness.

### V88 · hợp đồng ghi và đọc Pickup

- Pricing thêm duy nhất `pricing.pilot_quote.pickup_selection` JSONB bất biến.
  Quote phải có đúng một trong selection và `drop_off_code`. Ghi rõ vùng gửi
  do người gửi chọn, phiên bản policy, phụ phí, slot, Coverage và Station.
  Lấy địa chỉ đã xác nhận từ đúng draft hoặc preparation. Giữ địa chỉ trong
  Orders. Không suy vùng từ văn bản, không chia sẻ liên hệ với Courier.
- Runtime đọc `merchant.pickup_slot_revision` theo môi trường, vùng, dịch vụ,
  thời gian UTC, timezone, hiệu lực và Station. Kiểm giờ phục vụ, năng lực,
  phiên bản và sức chứa theo policy khi Quote, Booking và đổi lịch. Thiếu
  nguồn kiểm chứng thì chặn. Chỉ SELECT, cấu hình riêng trong test cô lập.
- Runtime chỉ SELECT/INSERT trên `orders.pickup_request_revision`. Mỗi bản ghi
  gắn Shipment, Quote, slot, Coverage, Station/version, trạng thái, actor,
  khóa lệnh, fingerprint và giờ server. Revision 1 cùng giao dịch Booking.
  Kỳ vọng toàn bộ kiện của Shipment. Hai bảng append-only dùng FK, UNIQUE,
  kiểm tra INVOKER, không PUBLIC, quyền cấp lại hay EXECUTE mới. Mở nhánh
  Pickup trong `orders.check_business_booking()` qua migration tiến.
- Kiểm chủ Personal hoặc người tạo Business còn membership, quyền đọc và
  scope Shipment/Facility. Giữ `shipment.draft.read` và `shipment.quote` khi
  báo giá, `shipment.book` khi đặt, đổi lịch hoặc hủy cùng các điều kiện cũ.
  Hủy chỉ đóng yêu cầu. Đổi lịch giữ địa chỉ, vùng, dịch vụ, Station, giá và
  tập kiện. Cả hai cần bằng chứng hiện hành chưa phân công từ Dispatch.
- Sau kiểm quyền và Network, trước khóa kiện, cùng giao dịch READ_COMMITTED
  khóa theo `pg_catalog.hashtextextended('orders.pickup_request_revision/v1:' || request_id::text,0)`
  với UUID đã xác minh. Đọc dùng khóa shared, ghi hoặc phân công lấy exclusive
  ngay từ đầu. Chỉ dùng quyền khóa hiện hữu. Đọc lại ở statement mới, giữ
  kiểm tra tới commit. Hủy hoặc đổi lịch tăng một revision. Phân công giữ
  nguyên revision này và có version riêng. Replay cùng actor còn quyền, khóa
  và nội dung trả receipt gốc. Khác nội dung phải báo xung đột.

- DSP-02 và CUR-05 dùng Ref hiện hành đã kiểm quyền trong callback
  `currentForAssignment` hoặc `currentForCollection`. `view.result()` cung cấp
  phiên bản đang chọn. `view.originalBooking(resource)` đọc revision BOOK 1
  để đối chiếu lịch sử cùng Request, Shipment, Quote, Station và tập kiện.
  Không dùng lịch cũ để phân công hoặc xác nhận lấy hàng. Khi khôi phục theo
  khóa gốc, Dispatch kiểm lại quyền hiện hành, actor, lệnh, phạm vi và nội dung
  với biên nhận đã commit. Hết giờ lấy hay đã bàn giao không làm mất biên nhận.
  Không dùng đường khôi phục để ghi thêm hoặc trả thông tin liên hệ.

<a id="pickup-current-offer"></a>
#### Nguồn Coverage và khung giờ cho CUS-06, DSP-02 và CUR-05

1. Sau kiểm tra phiên và quyền, Workflow cấp `PickupAccess` cho đúng tuyến
   và slot từ nguồn đã xác minh. Với DSP-02/CUR-05, giữ khóa Network do Station
   cấp trước CHANGE. Trong callback Orders hiện hành, lấy `view.bookedRoute(resource)`
   từ đúng Booking của request. Ánh xạ `datasetVersion`, `serviceCode`, `originAreaCode`,
   `destinationAreaCode` sang `OperationsCoverageReads.BookedService`, dùng slot
   của phiên bản request hiện hành kể cả sau đổi lịch. Không nhận tuyến từ client.
   Chỉ với lệnh mới, gọi [withPickupNetwork](../../app/backend/src/main/java/com/elogistic/backend/merchant/api/OperationsCoverageReads.java)
   trong cùng giao dịch READ_COMMITTED. Lấy khóa Network dùng chung với V45/V56
   trước khóa request. Khi ghi, lấy CHANGE từ đầu. Không nâng cấp khóa đọc.
2. Gọi [PickupSlotSelection.current](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PickupSlotSelection.java)
   bên trong callback. Merchant khóa slot bằng khóa V88, đọc phiên bản mới nhất
   rồi mới lọc theo môi trường, tuyến và dịch vụ. Kiểm `resolveBookedService`,
   giờ PostgreSQL và hiệu lực. Đọc đủ trang Station đang hoạt động trong vùng.
   Phải có duy nhất một trạm đủ giờ, khớp ID, phiên bản và múi giờ của slot.
3. Khi dùng cho phân công, so sánh `Decision.matches` với Snapshot hiện hành.
   Chỉ sau đó Dispatch mới được nhận request, coverage, slot và đúng một Station.
   `capacity` là giới hạn, không phải số chỗ còn trống hay bằng chứng Courier
   khả dụng. V88 kiểm sức chứa khi ghi. Không đặt thêm chỗ khi phân công.
4. Giữ kiểm tra riêng của IAM và Network tới commit. Merchant kiểm lại phiên bản
   lịch và Coverage trên cùng resource. Callback đã kết thúc không dùng lại được.
   Không dùng hạn đặt lịch để từ chối nhận về Station sau khi đã thực lấy.
   Khi phục hồi biên nhận gốc, chỉ kiểm quyền hiện hành và đối chiếu binding
   như trên. Không gọi `withPickupNetwork` vì giao dịch này bắt buộc kiểm slot còn hiệu lực.

Với báo giá Personal/Business, người gửi chỉ chọn `slotId` và `slotVersion`.
Drop-off giữ nguyên cấu trúc đầu vào và dấu băm cũ. Thiếu hoặc chọn đồng thời
hai phương thức đều bị từ chối. Khi cấp báo giá mới và trước khi dùng báo giá
để đặt đơn, Workflow dùng `PickupSlotSelection.forPricing` trong phạm vi quyền
của người gửi. Orders kiểm sức chứa dưới khóa slot V88, đếm mỗi yêu cầu còn
hiệu lực một lần qua mọi phiên bản. Báo giá không giữ chỗ. Khi ghi, V88 vẫn
kiểm lại suất cuối. Không kiểm chỗ trống để đọc lại biên nhận đã tạo.

Pricing dùng phiên bản biểu phí và chính sách phụ phí do máy chủ cấp. Không
có phiên bản hợp lệ duy nhất thì chặn. `BookingQuoteSnapshot` lưu riêng
`pickupSelection` đúng cấu trúc V88, mốc UTC chính xác đến microsecond. JSON
mặc định của Quote không công bố khóa nội bộ của trạm, Coverage hoặc policy.

Khi tích hợp Booking, nhánh Pickup gọi `recordFreshPickup` sau ghi biên nhận
gốc và trước commit. Orders đối chiếu actor, khóa thao tác, Shipment, Quote
và phiên bản lịch trên dữ liệu đã ghi trong cùng giao dịch. Lưu dấu băm của
lựa chọn cùng ràng buộc người tạo, tổ chức, kho, bản nháp và báo giá. Đọc lại
toàn bộ kiện và kiểm V69 trước khi gọi V71 và lịch sử phân công Pickup trong
cùng giao dịch. Không gọi thêm initializer Drop-off. Lỗi ở bất kỳ bước nào
phải rollback cả Booking. Replay chỉ lấy biên nhận gốc sau khi kiểm quyền.
<a id="pickup-sender-http"></a>
#### Báo giá và đặt lấy hàng qua Customer Portal

Dùng lại hai controller [Personal](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/PilotShippingHttp.java)
và [Business](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/BusinessShippingHttp.java).
Khi danh mục có `pickupEnabled: true`, người gửi có thể chọn lấy hàng tại
địa chỉ người gửi trên bản nháp. Hai đường dẫn GET tương ứng là
`/api/v1/customer/shipment-drafts/{id}/pickup-slots` và
`/api/v1/merchant-organizations/{organizationId}/shipment-preparations/{id}/pickup-slots`.
Gửi `If-Match: "v<n>"` cùng `originCode`, `destinationCode` và tùy chọn `page`
từ 0. Máy chủ kiểm chủ thể, bản nháp đang mở, quyền báo giá theo tổ chức và
kho, biểu phí, Coverage và đúng một Station hợp lệ trong giờ phục vụ.

Phản hồi `no-store` gồm `items`, `page`, `hasMore`. Mỗi trang xét tối đa 25
khung giờ theo thời gian bắt đầu rồi mã lịch. Chỉ trả `slotId`, `slotVersion`,
`startsAt`, `endsAt`, `zoneId` cho lịch hiện hành còn chỗ. Trang có thể rỗng
khi còn trang sau. Không gửi mã Station, sức chứa hoặc thông tin người khác.
Đổi tuyến, đổi phương thức hoặc tải lại lịch sẽ bỏ lựa chọn và báo giá cũ.
Xem lịch không giữ chỗ. Báo giá và đặt đơn đều kiểm lại dưới khóa của lịch.

POST báo giá giữ nguyên ba trường Drop-off. Để chọn Pickup, gửi thêm đúng
`pickup: {slotId, slotVersion}` trên chính bản nháp đã xác nhận địa chỉ.
Thiếu một trường, truyền null, phiên bản không nguyên dương, thêm Station,
giá hoặc trường lạ đều bị từ chối. Máy chủ lấy tuyến theo vùng gửi và vùng
nhận đã chọn trong danh mục hiện hành. Quyền theo bản nháp, tổ chức và kho
được kiểm tra trên giao dịch của người gửi. Chỉ người tạo báo giá Business
được dùng báo giá đó để đặt đơn.

POST Booking vẫn chỉ nhận `quoteId`, cùng If-Match và khóa thao tác gốc.
Đọc receipt trước khi xét sức chứa. Đơn mới kiểm lại bản nháp, báo giá, tuyến
và lịch. Phản hồi báo giá và vận đơn Pickup có thêm nhóm `pickup` gồm
`startsAt`, `endsAt`, `zoneId`, `surchargeVnd` đã chốt. Không trả khóa nội bộ
của Station, Coverage hoặc policy. Từ chối hết chỗ với 409
`PICKUP_SLOT_UNAVAILABLE`. Thiếu nguồn lịch hoặc workflow trả 503
`PICKUP_UNAVAILABLE`. Booking không xác nhận phân công, nhận hàng hay custody.

Cấu hình SOURCE/TEST mặc định tắt. `shipping.pilot.pickup-enabled` yêu cầu
customer + identity, LOCAL/TEST SANDBOX cùng môi trường với Network, V69/V71,
nguồn lịch V88 và đúng một `PickupAssignmentHistory.Factory` của Dispatch V89.
Dưới `shipping.pilot`, cấu hình tường minh `pickup-policy-version`,
`pickup-tariff-version`, `pickup-effective-from`, `pickup-effective-to` (UTC)
và `pickup-surcharge-vnd`. V88 chỉ nhận 0 VND. Không suy ra 0 khi thiếu cấu hình.
Các cờ cho Courier và Station độc lập. Chưa cấp quyền kích hoạt target chung.

<a id="pickup-sender-change"></a>
#### Lịch hiện tại và thay đổi trước khi phân công

Tại **Chi tiết vận đơn → Lấy hàng & Giao hàng**, phân biệt lịch lúc đặt
đơn với lịch hiện tại. Dùng cùng hậu tố dưới hai namespace
`/api/v1/customer` và `/api/v1/merchant-organizations/{organizationId}`.
`{id}` là mã Shipment. Chỉ chủ Personal hoặc người tạo Business còn quyền đọc,
`shipment.draft.read`, `shipment.book`, membership và phạm vi kho hợp lệ
được quản lý yêu cầu của mình. Các phản hồi thành công dùng `no-store`.

| Hậu tố | Nội dung |
|---|---|
| GET `/shipments/{id}/pickup` | `version`, `cancelled`, `changeAllowed`, `startsAt`, `endsAt`, `zoneId`, `recordedAt` và ETag `"v<n>"` của yêu cầu hiện hành. Khi đã hủy, giờ là lịch cuối trong lịch sử. |
| GET `/shipments/{id}/pickup/slots` | Gửi If-Match của yêu cầu, tùy chọn `page` như khi báo giá. Chỉ xét lịch thay thế cùng tuyến, dịch vụ và Station. |
| POST `/shipments/{id}/pickup/reschedule` | Gửi đúng `{slotId, slotVersion}`. Đối chiếu lịch hiện hành, Coverage, giờ hoạt động, Station và chỗ trống trước khi ghi. |
| POST `/shipments/{id}/pickup/cancel` | Gửi `{}`. Chỉ đóng yêu cầu lấy hàng, không hủy Shipment, đổi cước hay chuyển custody. |

POST cần CSRF, If-Match của **yêu cầu** và Idempotency-Key. Trả
`{version, operation, recordedAt}` từ revision đã ghi. Mỗi thao tác mới
phải được [Orders](../../app/backend/src/main/java/com/elogistic/backend/orders/api/SenderPickupRequests.java)
đối chiếu dưới khóa độc quyền của yêu cầu, đọc lại version sau khi lấy khóa.
[Workflow](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/PickupManagement.java)
dùng BOOK gốc và toàn bộ lịch sử Dispatch V89. Chỉ `NEVER_ASSIGNED` trên
đúng snapshot hiện hành cho phép thay đổi. Thiếu nguồn, đã từng phân công
hoặc phiên bản cũ đều không được ghi. Không đổi Booking, địa chỉ, tập kiện
hay nghĩa vụ. Bản ghi hủy không còn đủ điều kiện phân công.

Nếu mất phản hồi, đọc lại yêu cầu. Chỉ cho người gửi chủ động gửi lại cùng
khóa, phiên bản và nội dung khi lịch vẫn ở phiên bản cũ và được phép đổi.
Cùng khóa và nội dung sau khi kiểm quyền trả biên nhận cũ kể cả khi lịch
đã thay đổi tiếp. Khác nội dung trả `IDEMPOTENCY_CONFLICT`. Khi có
`PRECONDITION_STALE`, bỏ lựa chọn cũ và đọc lại. Không tự động gửi lại.

<a id="pickup-pool-candidates"></a>
#### DSP-02 · danh sách ứng viên tại trạm

[Orders](../../app/backend/src/main/java/com/elogistic/backend/orders/api/PickupRequestReads.java)
cung cấp `poolCandidates(PoolAccess access, UUID stationId, PoolCursor after, int limit)`.
Overload thêm `UUID requestId` ở cuối để tra đúng một yêu cầu trong Station trước
khi giới hạn trang. Có mã thì không nhận cursor. UUID toàn số 0 không hợp lệ.
Mã không tồn tại, sai Station hoặc revision mới nhất đã hủy đều trả
`PoolBatch([], false)` sau kiểm quyền. Thiếu quyền vẫn từ chối. Mã null giữ
nguyên phân trang. Dispatch tiếp tục lọc điều kiện phân công như khi duyệt danh sách.
Dispatch kiểm quyền Operations hiện hành `SITE_READ` và `PICKUP_ASSIGNMENT_READ`
đúng Station trong `requireStation(resource, stationId)`, kể cả lô rỗng.
Giữ kiểm tra riêng tới commit trên cùng resource READ_COMMITTED. Orders đọc
revision mới nhất chưa hủy, kiểm lại sau khóa shared, đối chiếu tuyến và
tập kiện từ Booking. Nếu nguồn đã thay đổi trong lúc chờ thì bỏ toàn bộ
kết quả và đọc lại. Không nâng khóa lên ghi trong giao dịch duyệt danh sách.

Dùng null cho lượt đầu và giới hạn 1–25. `PoolBatch.items` gồm `request`,
`station`, `slot`, `parcelCount`, `originAreaCode` và `cursor`. Chỉ dùng
`PoolCursor(recordedAt, requestId)` của ứng viên đã xét cuối cùng theo thứ tự
tăng dần. Đây là vị trí trong danh sách động, không dùng để xác nhận đã xử lý
sự kiện. `hasMore` cho biết còn ứng viên Orders. Dispatch kiểm BOOK và loại
yêu cầu đã từng ASSIGN, kiểm điều kiện hiện hành trước khi phân trang Web.
Không xuất trực tiếp bản ghi nội bộ, địa chỉ, liên hệ hoặc thông tin giá.
Lệnh phân công cần kiểm lại quyền và nguồn dưới khóa ghi riêng.

<a id="pickup-pool-area"></a>
#### DSP-02 · địa bàn lấy hàng

[Quyết định 16/12](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7769987296)
chỉ áp dụng cho Personal/Business Pickup non-COD LOCAL/TEST ở mức SOURCE/TEST.
Sau khi lọc, Dispatch gọi riêng `currentPoolArea(PoolAreaAccess access, Ref request)`
trong cùng giao dịch. `requireCurrent` kiểm phiên Operations, mục đích ASSIGNMENT,
đúng trạm, phiên bản, SITE_READ và PICKUP_ASSIGNMENT_READ.
`requireOpenUnassigned(resource, locked)` kiểm lịch sử BOOK, yêu cầu còn mở và
chưa từng ASSIGN trước và sau khi đọc. Dispatch giữ kiểm tra riêng tới commit.
Thiếu nguồn, phiên bản cũ, đã hủy hoặc mất quyền thì không trả kết quả.

Orders chỉ đọc `PoolArea(locality, administrativeArea)` từ địa chỉ người gửi
trong Booking đã xác minh. Không suy từ mã vùng, không lấy dòng địa chỉ,
tên hay điện thoại. Giữ nguyên PoolCandidate và chi tiết riêng của Courier.
GET dùng no-store. Không ghi địa bàn vào log, cache, sự kiện hoặc biên nhận.

<a id="pickup-assigned-load"></a>
#### DSP-02 · kiểm tải lịch Courier

Sau khi lấy khóa tải Courier và trước khi khóa kiện, Dispatch gọi
`PickupRequestReads.assignedSlots(access, courierId, stationId, requests)`.
`AssignedLoadAccess.requireComplete` kiểm actor hiện hành, scope và toàn bộ
cặp request ID/revision đã phân công cho đúng Courier tại Station, cả khi
danh sách rỗng. Dispatch giữ khóa và kiểm riêng tới commit. Đầu vào chỉ
từ nguồn phân công đã ghi, không lấy từ client hay một trang kết quả.

Orders kiểm đúng Station, môi trường, policy, request còn hiệu lực và bản
slot đã đặt. Trả `AssignedSlot(request, slot)` theo thứ tự đầu vào. Hai
yêu cầu cùng slot vẫn là hai yêu cầu. Chặn cả tập nếu trùng request, thiếu
dòng, sai phiên bản, đã hủy hoặc bị thu hồi quyền. Không đọc địa chỉ, lấy
khóa request khác hay thay slot cũ bằng lịch đang bán. Tập rỗng đã kiểm
không chứng minh Courier có lịch làm việc. Triết giữ nguồn lịch và giới
hạn tải. Hoàng kiểm quyền của Courier tại Station.

<a id="cur05-pickup-address"></a>
### CUR-05 · địa chỉ khi mở chi tiết nhiệm vụ

[Quyết định 16/12](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7765680510)
áp dụng cho Personal/Business Pickup non-COD LOCAL/TEST, phạm vi SOURCE/TEST.
Chỉ GET chi tiết của chính Courier được phân công gọi
`PickupRequestReads.currentForCourierDetail(access, request, assignment, projection)`.
Hai Ref gồm ID và phiên bản. Dispatch cấp `CourierDetailAccess` đúng
`COURIER_DETAIL`, kiểm phiên Native, SITE_READ và PICKUP_TASK_READ tại Station,
khóa và đối chiếu phân công, Courier, Request và toàn bộ kiện trước khi đọc.
`requireOpenAssignment` kiểm lại các điều kiện đó trước khi trả kết quả.
Giữ khóa và kiểm tra riêng của bên cấp tới commit. Chặn ngay khi mất quyền,
đổi phân công, COLLECT hoặc FAIL.

Orders đối chiếu revision hiện hành, Quote, biên nhận và Shipment rồi đọc
`sender.address` từ bản chụp Booking bất biến. Callback nhận riêng
`PickupAddress(addressLine, locality, administrativeArea)`, tối đa 500/160/160
ký tự. Thiếu dữ liệu thì chặn. Không suy từ Facility, Station hoặc người nhận.
Không đưa địa chỉ vào Snapshot chung, danh sách, scan, command recovery,
Dispatcher, Station, receipt, journal, cache, log hay event. GET dùng no-store.
Chưa kích hoạt endpoint hoặc cấp quyền runtime.

<a id="l011-orders-tracking"></a>
### L011 · biên nhận Station và Tracking

Ngày 16/12/2026 Nam chấp thuận phần Orders trong bản ghép V90, chỉ SOURCE/TEST
LOCAL/TEST. Hoàng giữ migration tích hợp. Sau V88, V89, bốn fragment OPS-10
và phần khởi tạo holder CUR-05, ghép [Orders](../../contracts/pickup-receiving/orders-tracking.sql)
trong cùng V90. Giữ nguyên V21/V48 lịch sử, ACL và luồng Drop-off. Chạy
[kiểm tra quyền và FK](../../contracts/pickup-receiving/verify-orders.sql)
bằng runtime trên PostgreSQL TEST cô lập có Booking Personal và Business
Drop-off chưa tiếp nhận. Không dùng script này trên target dùng chung.

- Dispatch chỉ gọi `TrackingWriter.append` trong lần CONFIRM mới, sau khi
  kiểm proof đã commit, phân công, quyền xác nhận tại Station, toàn bộ scan
  và holder. Workflow chuyển nguyên request, station/version, bộ sáu trường
  của receipt và đúng tập Binding vào `PilotHandling.acceptPickup`.
  Dùng cùng resource, thread và transaction. `PickupConfirmation` do
  workflow cấp, giữ kiểm quyền hiện hành và khóa tới commit.
- Orders đọc lại yêu cầu hiện hành, Quote, chủ sở hữu, biên nhận Booking và
  toàn bộ kiện. Ghi một sự kiện và một dòng mỗi kiện cùng giờ DB. Giữ
  `source_acceptance_id` cho Intake, chỉ NULL với Pickup. UUID sinh
  `pickup_receiving_event_id` là id sự kiện đã có, không chứa id proof.
  FK thuận ràng buộc id, Shipment, Station code, actor, môi trường và thời điểm.
  FK ngược hoãn đến commit bắt buộc biên nhận có sự kiện của đúng Shipment.
  Thiếu nguồn hoặc lệch dữ liệu phải rollback cả giao dịch.
- Scan, replay và recovery không gọi append. Không bật reader, thay đổi
  công bố Tracking/Notice hoặc quyền truy cập bảng riêng. Constructor cũ
  giữ Pickup tắt. Trước kích hoạt phải kiểm chứng luồng thành công, sai
  liên kết, cạnh tranh, thu hồi, rollback và replay cùng các consumer liên quan.

### Kiểm chứng tích hợp trước khi kích hoạt

1. Pricing/Orders hiện trả Route có dropOffCode và V20/V21 buộc pilot cũ chỉ
   Drop-off. Thiết kế phiên bản bổ sung cho Pickup, giữ nguyên migration cũ,
   snapshot, dữ liệu và API semantics tương thích của cohort hiện tại. Không
   thêm builder/tariff/booking engine song song.
2. Coverage/Network cần nguồn versioned cho phương thức, slot và đúng một Site.
   OperationsCoverageReads xác minh publication/effective bounds của service
   trong OPS, còn CarrierNetworkReads cung cấp Site/giờ mở cửa. Hai nguồn này
   chưa cấp một quyết định slot hoặc quyền đọc từ Customer. Chốt owning port,
   thời điểm đọc/recheck và least-privilege của từng consumer.
3. Xác định exact persisted request/version, assignment/proof và giữ một holder
   cho mỗi Parcel. Chốt DDL/ABI/ACL, audit, lock order, idempotency, rollback và
   hiện trạng runtime binding trước khi viết phần vượt existing authority.
   Phần nhận tại Station đọc proof đã commit, không khởi tạo custody từ READY.

4. Dùng policy Pickup có phiên bản riêng, mặc định tắt, cho nguồn hạn chế
   giao hàng V69 và hai nguồn V71 khi tạo Booking Pickup non-COD. Với từng
   kiện, kiểm tra đúng vận đơn và thao tác gốc. Orders chuyển bằng chứng
   Booking mới cho Dispatch trong cùng giao dịch. Khi một nguồn bắt buộc
   không ghi được, phải hoàn tác cả Booking, biên nhận và nghĩa vụ cước.
   Giữ nguyên dữ liệu cũ thiếu nguồn. Không bổ sung mặc định CLEAR hoặc NONE.
5. Khi xác định tuyến, cả `Routing` và `BookedRouting` cần phân biệt phương thức
   đã chốt trên Quote. Giữ nguyên năm trường tuyến Drop-off. Với Pickup, kiểm
   tra tham chiếu Station nhận do Coverage xác định và đối chiếu biên nhận
   OPS-10 khi đã tiếp nhận. Khi đổi tuyến, hai tham chiếu cùng rỗng không
   chứng minh cùng điểm gửi.

Kiểm cả Personal và Business với lỗi
riêng từng nguồn. Gửi lại Booking cùng khóa sau DSP-02 phải giữ nguyên phân
công lấy hàng và mọi phiên bản nguồn giao chặng cuối. Phân công lấy hàng và
bằng chứng lấy hàng không tạo ACTIVE hay DELIVERED cho chặng cuối. OPS-10
xác nhận nhận hàng chưa đủ đưa kiện vào danh sách có thể phân công giao.
Cần kiểm riêng trường hợp đủ nguồn đầu tuyến nhưng chưa tiếp nhận tại đích
và trường hợp thiếu nguồn tuyến. Cả hai đều phải bị loại khỏi danh sách.

Nghiệm thu M5.1 cần Browser Personal/Business, Dispatcher, Native Courier và
Station trên cùng target/cohort. Kiểm ít nhất slot/coverage không đủ điều kiện,
Site mơ hồ, scope sai, race assign–cancel/reschedule, stale/replay, exact set và
receipt/holder có thật. Giữ nguyên các case M5.1-01/02/03 và required CI.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-037

REQ-V3-BC-037: Phê duyệt ngoại lệ điều phối theo thẩm quyền. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Phê duyệt ngoại lệ điều phối theo thẩm quyền; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Phê duyệt ngoại lệ điều phối theo thẩm quyền; action «Phê duyệt ngoại lệ điều phối theo thẩm quyền» có success/deny/recovery states. Authorization: Không tự tạo bằng chứng pickup; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R04, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-037-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-047

REQ-V3-BC-047: Xem pickup pool và phân công pickup. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem pickup pool và phân công pickup; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem pickup pool và phân công pickup; action «Xem pickup pool và phân công pickup» có success/deny/recovery states. Authorization: Theo vùng, tải và trạng thái; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R06, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-047-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-049

REQ-V3-BC-049: Tái phân công pickup có lý do. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tái phân công pickup có lý do; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tái phân công pickup có lý do; action «Tái phân công pickup có lý do» có success/deny/recovery states. Authorization: Audit, không tự xác nhận pickup; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R06, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-049-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-056

REQ-V3-BC-056: Xem pickup assignment cá nhân. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem pickup assignment cá nhân; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem pickup assignment cá nhân; action «Xem pickup assignment cá nhân» có success/deny/recovery states. Authorization: Chỉ task được phân công; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-056-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-057

REQ-V3-BC-057: Check-in/scan và ghi nhận PICKED_UP. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Check-in/scan và ghi nhận PICKED_UP; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Check-in/scan và ghi nhận PICKED_UP; action «Check-in/scan và ghi nhận PICKED_UP» có success/deny/recovery states. Authorization: Có bằng chứng, đúng trạng thái; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-057-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-058

REQ-V3-BC-058: Ghi pickup thất bại và lý do. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi pickup thất bại và lý do; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi pickup thất bại và lý do; action «Ghi pickup thất bại và lý do» có success/deny/recovery states. Authorization: Attempt có timestamp; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-058-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-062

REQ-V3-BC-062: Tối ưu thứ tự tuyến pickup. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tối ưu thứ tự tuyến pickup; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tối ưu thứ tự tuyến pickup; action «Tối ưu thứ tự tuyến pickup» có success/deny/recovery states. Authorization: Không bắt buộc GPS/routing chuyên sâu; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-062-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-141

REQ-V3-BC-141: Đặt yêu cầu Pickup tại nhà. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đặt yêu cầu Pickup tại nhà; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Personal — Đặt yêu cầu Pickup tại nhà; action «Đặt yêu cầu Pickup tại nhà» có success/deny/recovery states. Authorization: Dịch vụ/địa chỉ đủ điều kiện; phân công do Operations; permission code DECISION_REQUIRED (no runtime allowlist expansion); PERSONAL_OWNER. Test fixtures riêng: valid R18, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-141-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-207

REQ-V3-BC-207: Phân công Pickup Courier theo khu vực, năng lực và tải hiện tại. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Phân công Pickup Courier theo khu vực, năng lực và tải hiện tại; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Phân công Pickup Courier theo khu vực, năng lực và tải hiện tại; action «Phân công Pickup Courier theo khu vực, năng lực và tải hiện tại» có success/deny/recovery states. Authorization: Station/region scope; chỉ assignment đủ điều kiện; chống phân công trùng; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R06, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-207-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-210

REQ-V3-BC-210: Xem tuyến, thứ tự điểm lấy và địa chỉ Merchant/Retail Sender. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem tuyến, thứ tự điểm lấy và địa chỉ Merchant/Retail Sender; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem tuyến, thứ tự điểm lấy và địa chỉ Merchant/Retail Sender; action «Xem tuyến, thứ tự điểm lấy và địa chỉ Merchant/Retail Sender» có success/deny/recovery states. Authorization: Chỉ nhiệm vụ đang được giao; PII tối thiểu; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-210-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-211

REQ-V3-BC-211: Liên hệ Merchant/Retail Sender phục vụ pickup. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Liên hệ Merchant/Retail Sender phục vụ pickup; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Liên hệ Merchant/Retail Sender phục vụ pickup; action «Liên hệ Merchant/Retail Sender phục vụ pickup» có success/deny/recovery states. Authorization: Chỉ trong phạm vi nhiệm vụ; log/quy tắc bảo vệ liên hệ; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-211-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-214

REQ-V3-BC-214: Xác nhận thời gian và bằng chứng bàn giao nhận kiện. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xác nhận thời gian và bằng chứng bàn giao nhận kiện; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xác nhận thời gian và bằng chứng bàn giao nhận kiện; action «Xác nhận thời gian và bằng chứng bàn giao nhận kiện» có success/deny/recovery states. Authorization: Assignment hợp lệ; timestamp, actor, custody; không button-only PICKED_UP; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R07, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-214-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-244

REQ-V3-BC-244: Xem nhiệm vụ Pickup Courier toàn đội. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem nhiệm vụ Pickup Courier toàn đội; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xem nhiệm vụ Pickup Courier toàn đội; action «Xem nhiệm vụ Pickup Courier toàn đội» có success/deny/recovery states. Authorization: Chỉ đội/ca được giao; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R24, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-244-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-247

REQ-V3-BC-247: Đề xuất tái phân công pickup. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đề xuất tái phân công pickup; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đề xuất tái phân công pickup; action «Đề xuất tái phân công pickup» có success/deny/recovery states. Authorization: Approval/authorization tách biệt với hành động reassignment; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R24, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-247-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-277

REQ-V3-BC-277: Giám sát năng lực pickup giữa các khu vực. Backend application boundary: dispatch xử lý pickup request/assignment/evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Giám sát năng lực pickup giữa các khu vực; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: dispatch; resource pickup request/assignment/evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Giám sát năng lực pickup giữa các khu vực; action «Giám sát năng lực pickup giữa các khu vực» có success/deny/recovery states. Authorization: Không tự tạo chứng cứ PICKED_UP; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R27, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-277-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).
