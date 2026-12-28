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
Quyết định cho phép chuẩn bị thiết kế và SOURCE/TEST trong quyền hiện có. Exact
API/DTO, schema, migration, IAM, DB/runtime ACL, cài policy và kích hoạt target
vẫn cần phạm vi kỹ thuật riêng. Không cấp principal, lease/window bổ sung,
tăng cap43, COD Pickup hoặc Production. Chưa có runtime acceptance M5.1.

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
  bảo đảm tối đa một kết quả hợp lệ. Sau phân công, người gửi không được
  trực tiếp hủy hoặc đổi lịch.
- Sau khi Courier đã thực nhận, giữ immutable proof/history và current
  custody đến khi có policy handback/Return riêng và chuyển giao vật lý thật.
  Request, Booking hay Merchant READY chỉ xác nhận đặt lịch hoặc chuẩn bị.
  Chúng không cấp quyền tự giải phóng assignment, chuyển holder hay tạo Return.

### Đề xuất giờ mới sau khi lấy thất bại hoặc lỡ giờ · BL-401

Chỉ áp dụng cho TEST có [V113](../../app/backend/src/test/resources/pickup-inventory-test/V113__pickup_sender_consent_and_closure.sql)
và bật rõ `shipping.pilot.pickup-recovery-enabled`. Giao diện điều phối dùng
`VITE_PICKUP_RECOVERY=1` cùng chức năng điều phối Pickup. Không mặc định bản
V110 đã có luồng này.

1. Chỉ xét đúng phân công hiện hành đã ghi nhận `FAIL`, hoặc đã hết khung giờ
   mà chưa có lần lấy nào. Chặn khi đã nhận hàng, có bằng chứng thu kiện,
   custody hoặc sự kiện Tracking. Không tự suy diễn đã lấy thất bại từ việc
   chưa thấy biên nhận trong giờ hẹn.
2. Người gửi có quyền trên vận đơn chọn **Đề xuất giờ lấy hàng**. Gửi
   `POST {base}/shipments/{id}/pickup/consent`, với `base` là
   `/api/v1/customer` hoặc `/api/v1/merchant-organizations/{organizationId}`.
   Kiểm phiên bản hiện tại qua `If-Match`, gửi `slotId` và `slotVersion` của
   khung giờ khác còn hiệu lực. Biên nhận `CONSENT` giữ nguyên phiên bản
   yêu cầu. Trạng thái từ `AVAILABLE` sang `PENDING` vẫn hiển thị lịch cũ.
   Đề xuất mới thay đề xuất cũ, giữ lịch sử.
3. Điều phối viên đọc `GET /api/v1/ops/sites/{siteId}/pickup-recoveries?stationVersion=…`
   và xác nhận bằng `POST /api/v1/ops/sites/{siteId}/pickup-recoveries/{consentId}`
   với `stationVersion` trong body. Người xác nhận phải khác người gửi và
   Courier đã phân công. Kiểm `SITE_READ`, `PICKUP_ASSIGNMENT_READ` và
   `PICKUP_ASSIGNMENT_WRITE` còn hiệu lực tại trạm. Chỉ chấp nhận đề xuất
   hiện hành đã commit, kiểm lại khung giờ, Coverage và quyền đến commit.
4. Trong cùng giao dịch, ghi `CLOSE` cho phân công cũ và `RESCHEDULE` cho
   phiên bản yêu cầu kế tiếp. Đọc lại hàng chờ để phân công mới. Không tự
   phân công, tạo Booking mới, đổi giá hoặc chuyển custody.

Mỗi POST có `Idempotency-Key` riêng. Khi mất phản hồi, kiểm tra trạng thái
và chỉ gửi lại đúng nội dung với khóa gốc để đối chiếu biên nhận. Không coi
phản hồi không rõ là thành công. Kiểm hai phía trong
[Web người gửi](../../app/frontend/web/ui-unit-tests/pilot-ui.spec.ts) và
[Web điều phối](../../app/frontend/web/ui-unit-tests/pickup-dispatch.spec.ts).
Các ca trên dùng API mô phỏng. Ca tích hợp [Pickup Booking](../../app/frontend/web/runtime-tests/pickup-booking-runtime.spec.ts)
chạy với `roadServiceBookingIsolated`, `ARGOPOST_PICKUP_RECOVERY_TEST=true`
và PostgreSQL TEST dùng một lần. Build Web customer với
`VITE_PICKUP_RECOVERY=1` và `VITE_PICKUP_DISPATCH=1`. Nếu dùng thư mục
build riêng cho Ops, truyền `-Dtest.pickup.recovery.web=<đường dẫn tuyệt đối>`.
Hai phiên trình duyệt tách biệt gửi và xác nhận cùng đề xuất. Sau khi tải lại,
đề xuất đã xử lý rời hàng chờ. Đối chiếu phiên bản mới, biên nhận gốc và
lịch sử phân công trong cùng cơ sở dữ liệu.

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

### Phần kỹ thuật cần chốt trước khi kích hoạt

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

4. Đề xuất L010/L011 cần chốt thêm chính sách có phiên bản cho nguồn hạn chế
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

Sau khi được cấp phạm vi kỹ thuật, kiểm cả Personal và Business với lỗi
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
