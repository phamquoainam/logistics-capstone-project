# Design 015 — lastmile-attempt-pod

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## Construction

BE: Orders attempt/POD/result, dispatch authority, finance collection cùng workflow.

FE: Courier scan/POD/failure/retry; Recipient đưa evidence ngoài account; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Orders attempt/POD metadata; finance collection; storage chưa chọn. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-073

REQ-V3-BC-073: Ghi DELIVERED kèm POD. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi DELIVERED kèm POD; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi DELIVERED kèm POD; action «Ghi DELIVERED kèm POD» có success/deny/recovery states. Authorization: Bằng chứng hợp lệ; chống trùng; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-073-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-074

REQ-V3-BC-074: Ghi DELIVERY_FAILED kèm lý do/attempt. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi DELIVERY_FAILED kèm lý do/attempt; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi DELIVERY_FAILED kèm lý do/attempt; action «Ghi DELIVERY_FAILED kèm lý do/attempt» có success/deny/recovery states. Authorization: Không xóa thất bại; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-074-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-081

REQ-V3-BC-081: Nhận hoặc từ chối kiện; xác nhận POD/OTP khi có. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Nhận hoặc từ chối kiện; xác nhận POD/OTP khi có; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Verified Recipient channel — Nhận hoặc từ chối kiện; xác nhận POD/OTP khi có; action «Nhận hoặc từ chối kiện; xác nhận POD/OTP khi có» có success/deny/recovery states. Authorization: Courier ghi nhận; không cấp role IAM; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R10, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-081-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-084

REQ-V3-BC-084: Thông tin giao lại/chỉ dẫn qua Merchant hoặc Courier. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Thông tin giao lại/chỉ dẫn qua Merchant hoặc Courier; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Verified Recipient channel — Thông tin giao lại/chỉ dẫn qua Merchant hoặc Courier; action «Thông tin giao lại/chỉ dẫn qua Merchant hoặc Courier» có success/deny/recovery states. Authorization: Nhân sự được quyền xử lý theo state; Recipient không thao tác backend; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R10, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-084-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-227

REQ-V3-BC-227: Ghi nhận bằng chứng và tăng số lần giao thất bại. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi nhận bằng chứng và tăng số lần giao thất bại; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi nhận bằng chứng và tăng số lần giao thất bại; action «Ghi nhận bằng chứng và tăng số lần giao thất bại» có success/deny/recovery states. Authorization: Lý do, timestamp, evidence, attempt ID độc lập; không xóa history; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R09, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-227-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

<a id="dec16-failed-delivery"></a>
### DEC-16 · Giao thất bại, giao lại và xem xét hoàn

<a id="cur07-20261215"></a>
**Lô mới · CUR-07 / 2026-12-15.** [Quyết định của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7740661766)
áp dụng cho Personal/Business non-COD LOCAL/TEST. Mỗi kiện có tối đa **hai lần
giao thực tế**, kể cả lần đầu. Gắn phiên bản vào nguồn lịch sử của kiện. Không
chọn phiên bản theo ngày đọc, không đổi nghĩa lịch sử cũ và không tự áp quy tắc
khác khi thiếu nguồn.

| Sự kiện hoặc điều kiện | Kết quả được phép |
|---|---|
| Lần đầu thất bại vì vắng mặt hoặc người nhận hẹn lại, chưa đủ 24 giờ và không bị chặn | Dispatcher có quyền tại cùng trạm có thể duyệt phân công **mới** cho đúng Courier đang giữ kiện. Không cần trả trạm trước lần thứ hai khi đủ các điều kiện. |
| Từ chối nhận, đã đủ 24 giờ hoặc thất bại lần hai | Chỉ yêu cầu trả trạm. Không cho giao lần ba, tự hoàn hàng hoặc thay đổi người giữ. |
| Chưa liên lạc được, sai địa chỉ, sai phiên bản, thiếu nguồn hoặc thiếu bằng chứng | Chặn giao lại. Không suy từ mất liên lạc thành hẹn lại. Sai địa chỉ cần xác minh riêng. |

`FailedDeliveryPolicy.reviewCurrent` đối chiếu nguồn hiện hành và bằng chứng của
cùng lần giao. Tính thời gian từ giờ máy chủ UTC ghi nhận lần thất bại đầu tiên.
Tại đúng 86.400 giây đã hết hạn. Không dùng giờ thiết bị, giờ liên hệ, giờ phát lại
hay đổi phân công để gia hạn. Giờ trước lần thất bại không hợp lệ.

Dispatch kiểm tra quyền, trạm, phân công và phiên bản, Courier đề xuất, movement
xuất, người giữ hiện hành và chưa giao thành công trong giao dịch. Phân công mới
giữ bằng chứng chuyển giao vật lý đã có. Không ghi movement trả hoặc xuất giả.
Chặn lệnh cũ và kiểm tra lại nguồn đến commit. Khi thực sự trả trạm, OPS-11 phải
có xác nhận hai phía và biên nhận hợp lệ. Không dùng yêu cầu trả làm quyền xuất lại.

Kiểm cả hai phía mốc 24 giờ, phân công sai người hoặc sai trạm, lần hai có ID riêng,
từ chối ngay lần đầu, chặn lần ba và kết quả khác nhau giữa các kiện. Chỉ kiểm
SOURCE/TEST đến khi có quyền ghi, lưu trữ và kích hoạt riêng.

<a id="cur07-contact-20261216"></a>
**Xác minh vắng mặt tại điểm giao · quyết định ngày 16/12/2026.**
Áp dụng cho lô mới CUR-07 Personal/Business non-COD LOCAL/TEST theo
[quyết định của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7744134670).
Giữ nguyên điều kiện xét giao lại ở trên. Không diễn giải lại lịch sử DEC-16.

Giữ riêng kết quả liên hệ thực tế (`ContactOutcome`), xác minh địa điểm
(`SiteVerification`) và lý do thất bại (`Reason`). Courier phải xác nhận lần
giao thực tế. Không điền sẵn câu trả lời, không suy ra việc đã đến từ vị trí
phân công, không thay kết quả cuộc gọi để khớp lý do đã chọn. Ba giá trị phải
truy được về cùng lần giao, phiên bản, phân công và kiện. Không ghi PII mới,
văn bản tự do, tọa độ, ảnh hoặc số điện thoại làm bằng chứng liên hệ.

| Kết quả liên hệ | Xác minh tại điểm giao | Lý do và kết quả |
|---|---|---|
| `RECIPIENT_CONFIRMED_ABSENCE` | Người nhận trực tiếp xác nhận vắng. Không cần suy luận từ địa điểm | `RECIPIENT_ABSENT`, nguồn `RECIPIENT`. Có thể xét giao lại. |
| `NO_ANSWER`, `CONNECTION_FAILED` hoặc `REACHED_WITHOUT_CONFIRMATION` | `VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT` chỉ khi Courier thực sự đến đúng nơi, đã thử liên hệ và kiểm tra tại chỗ không có người đủ điều kiện nhận | `RECIPIENT_ABSENT`, nguồn `COURIER_ON_SITE`. Giữ nguyên kết quả liên hệ. Có thể xét giao lại. |
| `NO_ANSWER` hoặc `CONNECTION_FAILED` | `NOT_VERIFIED` hoặc `CLOSED_DOOR_ONLY` | `UNREACHABLE`. Chặn xét giao lại. |
| `RECIPIENT_REQUESTED_RESCHEDULE` | Người nhận trực tiếp hẹn lại | `RECIPIENT_RESCHEDULED`. Có thể xét giao lại. |
| `RECIPIENT_REFUSED` | Người nhận trực tiếp từ chối | `REFUSED`. Chỉ yêu cầu trả trạm. |
| Không có xác nhận của người nhận | `WRONG_ADDRESS` đã xác minh hoặc `INACCESSIBLE` | Lần lượt là `WRONG_ADDRESS` cần xác minh riêng hoặc `SITE_INACCESSIBLE` cần xử lý việc tiếp cận. Không ghi vắng mặt hay tự đổi địa chỉ. |

Chặn nếu thiếu dữ liệu, địa chỉ mơ hồ (`ADDRESS_UNCLEAR`), kết quả mâu thuẫn
với ngoại lệ địa điểm, hoặc chỉ liên hệ được mà chưa xác nhận và chưa xác minh
tại chỗ. Khi chưa thể xác định lý do thì không tự chọn lý do khác. Dữ liệu
trống không phải `NOT_VERIFIED`. Không có lựa chọn mặc định cho ca chưa thử liên hệ.

**Hợp đồng đọc và nghiệm thu.** Orders đối chiếu bằng `VerifiedContact.verify`
và `AttemptEvidence`. Chỉ đọc nguồn vắng qua `contact().absenceSource()`.
Cờ xác minh kiểu cũ chỉ dùng cho lịch sử ngày 13/12, không thể cấp bằng chứng
cho lô mới. Đối chiếu hai nguồn vắng hợp lệ, cuộc gọi mất kết nối trước và sau
xác minh tại chỗ, cửa đóng, sai địa chỉ, không vào được, chưa rõ địa chỉ, thiếu
từng trường, xác nhận giả hoặc chọn sai lý do. Khi phát lại, thay một trong các
dữ kiện gốc phải bị từ chối dù lý do cuối cùng giống nhau. Không dùng phân loại
để thay quyền Dispatcher, kiểm tra người giữ, điều kiện thời gian hay biên nhận.
Đây là quy tắc nghiệp vụ và kiểm thử kiểu dữ liệu. Vẫn cần quyền riêng để ghi
lịch sử, mở API hoặc kích hoạt và kiểm chứng Mobile, HTTPS, PostgreSQL.

**Lần giao thứ hai và kiểm tra POD · 16/12/2026 · SOURCE/TEST.**
[Liên kết của Dispatch](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7743409083)
giữ phân công hiện hành riêng với phân công gốc trong `Release`. Trước lần giao
thứ hai, đối chiếu quyết định của lần một, tập kiện và biên nhận gốc, rồi kiểm tra
người giữ, movement và phiên bản hiện tại của đúng kiện được giao lại. Không
dùng lại quyền của lệnh cũ. Khi lần hai thất bại, ghi nhận ID lần giao độc lập
và phiên bản phân công **mới** cùng liên kết xuất gốc. Giữ nguyên lần một.
`Failed.attempt` là ID và phiên bản của lần đã xác nhận. `Source.history`
là ID và phiên bản lịch sử của kiện. Không dùng số lần giao, phiên bản hoàn tất
hay phiên bản phân công thay cho phiên bản lịch sử. Khi nguồn tiến lên, liên kết
cũ chỉ để đối chiếu lịch sử. Thiếu quan hệ giữa hai phân công thì chặn thao tác.

Trước khi xác nhận giao thất bại, Orders dùng `completionOpenForFailure` với
`CourierDeliveryCompletions.View` của cùng giao dịch và phân công hiện hành.
Đối chiếu Shipment, Parcel và phiên bản hoàn tất. Chỉ qua kiểm tra này khi
terminal là `NONE` và chưa có POD được chấp nhận. Kiểm nguồn trước và sau đọc.
Đây là điều kiện loại trừ, chưa chứng minh có lần giao thất bại hay cấp quyền ghi.
V73/V74 hiện chưa chứng minh phân công mới qua movement cũ. Phải có nguồn
Dispatch, kiểm tra tại DB và kiểm tra tới commit tương thích trước khi bật.

**Khôi phục lệnh dự kiến cho Native.** Dùng lại quy ước
[CourierDeliveryCompletionHttp](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/CourierDeliveryCompletionHttp.java).
Giữ khóa gốc gắn với thao tác, actor, phạm vi, phân công và phiên bản, kiện,
phiên bản lịch sử dự kiến và nội dung xác nhận. Nếu mất phản hồi, xác minh lại
quyền và tra biên nhận theo đúng khóa trước khi thử tiếp. Khớp thì trả biên nhận
gốc, không đếm thêm. Đổi nội dung với cùng khóa trả 409 `IDEMPOTENCY_CONFLICT`.
Thiếu biên nhận không đủ để kết luận lệnh chưa được ghi. Không tự sinh khóa mới.
Chặn đầu vào sai (400), phiên hết hiệu lực (401), thiếu quyền (403), sai tài nguyên
(404), xung đột trạng thái (409), phiên bản cũ (412), thiếu điều kiện phiên bản
(428) hoặc nguồn không xác minh được (503). Chưa mở endpoint hay cấp quyền
tra cứu mới. Không dùng quyền hoàn tất giao để suy ra quyền báo thất bại.

**Lịch sử · DEC-16 / 2026-12-13.** Chỉ dùng `FailedDeliveryPolicy.review` cho
đúng phiên bản này. Không áp điều kiện của lô mới cho các lần giao đã ghi.

[Quyết định nghiệp vụ ngày 13/12/2026](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7590632449)
áp dụng cho Personal và Business non-COD trong LOCAL/TEST. Phiên bản này giới hạn **ba lần
giao thực tế cho từng kiện**, kể cả lần đầu. Số lần tối đa là tham số của chính sách có
phiên bản. Không có giá trị mặc định khi không xác minh được nguồn.

Mỗi lần giao đã xác nhận hợp lệ có ID và phiên bản riêng. Đếm suốt lịch sử của kiện,
kể cả khi đổi Courier, đổi phân công, trả về trạm hay khởi động lại. Không đếm lần liên
hệ, tạo phân công, xuất giao, yêu cầu dở dang hoặc phát lại. Chặn lần thứ tư. Kiện đã
giao thành công không thể ghi thất bại, nhận trả hay giao lại.

| Kết quả đã xác minh | Cách xử lý |
|---|---|
| Không liên lạc được hoặc người nhận vắng mặt | Còn lượt và không có hạn chế thì Dispatcher đủ quyền có thể duyệt giao lại. Hết lượt thì xem xét hoàn. |
| Từ chối nhận | Xem xét hoàn ngay, kể cả lần đầu. |
| Sai địa chỉ | Giữ địa chỉ đặt ban đầu và người giữ kiện, chuyển xác minh riêng. Không tự sửa địa chỉ hoặc giao lại. Hết lượt vẫn chặn lần tiếp theo. |
| Thiếu nguồn, phiên bản không khớp hoặc lý do ngoài chính sách | Chặn thao tác. Giữ bằng chứng, lịch sử và người giữ kiện. |

**Bằng chứng và phạm vi đọc của cả hai phiên bản.** Orders xác minh Shipment, Parcel, phiên bản phân công,
Courier được phép, movement xuất giao, custody hiện hành, mã lý do, kết quả liên hệ
có cấu trúc, xác nhận của Courier, giờ UTC của máy chủ và phiên bản chính sách.
Lưu biên nhận và lịch sử kiểm toán bất biến khi có quyền ghi. Không thu số điện thoại,
ảnh người nhận hoặc dữ liệu thừa. Không dùng POD thành công, thiếu POD, terminal hay
kết quả rỗng làm bằng chứng giao thất bại. Danh mục mã truyền qua API và cách thu
bằng chứng phải được đối chiếu với hợp đồng trước khi bật chức năng.

**Hợp đồng đọc nội bộ.** [FailedDeliveryReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/FailedDeliveryReads.java)
trả số lần đã xác nhận của riêng kiện, phiên bản lịch sử và chính sách. `Failed` gắn
đúng lần thất bại với quyết định có phiên bản hoặc xác nhận chưa có quyết định.
`NoFailure` chỉ xác nhận chưa thất bại ở lần xuất này, vẫn giữ số lần trước.
`Unavailable` không chứng minh vắng mặt. Quyết định chỉ có giá trị trong nguồn hiện hành.
[FailedDeliveryPolicy](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/domain/FailedDeliveryPolicy.java)
chỉ phân loại để xem xét. Việc duyệt, ghi và thực thi cần quyền riêng.
Giữ lịch sử thất bại tách khỏi nguồn hoàn tất V74 chỉ có DELIVERED và POD.
Không ghi thất bại vào luồng sự kiện thành công hoặc thay đổi cursor của luồng đó.

**Bằng chứng trong lần đọc.** `View.evidence()` chỉ trả `AttemptEvidence` khi kết quả
là `Failed` và khớp toàn bộ lần xuất, phiên bản phân công, người giữ sau xuất, nguồn
lịch sử, phiên bản lần giao, số lần và quyết định. Orders xác minh lý do, kết quả liên
hệ có cấu trúc, xác nhận của Courier và giờ máy chủ UTC. Chỉ chuyển trạng thái đã
kiểm chứng kết quả liên hệ cho consumer. Không nhận cờ xác minh từ client hay đưa
chi tiết liên hệ vào nhật ký. Với `NoFailure` và `Unavailable`, không trả bằng chứng.
Nếu thiếu xác nhận hoặc dữ liệu mâu thuẫn thì trả `Unavailable`.

Bộ xét `DEC-16` chỉ diễn giải phiên bản `2026-12-13` có giới hạn ba lần. Khi sai mã,
phiên bản hoặc giới hạn, chặn xét theo bộ quy tắc này. Không dùng quy tắc cũ để
phân loại một chính sách có thời hạn khác. Giữ nguyên lịch sử của từng phiên bản.

**Xung đột với POD.** Trước khi ghi hoặc sử dụng một thất bại, Orders phải kiểm tra
cả bằng chứng POD đã được chấp nhận và nguồn terminal trên đúng kiện, lần xuất
và phân công. Terminal trả `NONE` riêng lẻ chưa loại trừ POD đã được chấp nhận.
Nếu hai kết quả mâu thuẫn hoặc không thể xác minh, `FailedDeliveryReads` trả
`Unavailable`. Không chuyển mã ảnh hay nội dung POD cho trạm.

Khi triển khai phần ghi, kiểm cả hai thứ tự tranh chấp trong giao dịch thật.
Giữ thứ tự nhóm khóa của workflow hoàn tất giao, cùng thứ tự UUID trong từng nhóm
và khóa terminal của từng kiện đến commit. Đọc lại nguồn sau khi lấy khóa.

- Nếu ACCEPT thắng, bảo toàn POD và chặn ghi thất bại hoặc nhận trả mâu thuẫn,
  kể cả trước COMPLETE. Chưa công bố đã giao chỉ vì có ảnh.
- Nếu xác nhận thất bại thắng, chặn ACCEPT và COMPLETE của lần xuất đó.
  Lần giao mới không sử dụng bằng chứng của lần cũ. Các kiện khác giữ nguyên
  kết quả và vẫn truy vấn được theo ID sự kiện gốc.

**Bàn giao tại trạm.** Theo [BC-067 và BC-077](../016-returns-reverse-logistics/spec.md),
Courier vẫn giữ kiện sau khi ghi thất bại hoặc gửi yêu cầu. OPS-11 xác minh trạm được
chỉ định từ nguồn có thẩm quyền, quyền Staff tại trạm, toàn bộ tập kiện trả thực tế,
lần giao, phân công, Courier, movement xuất và phiên bản người giữ hiện hành.
Không suy trạm từ nơi xuất hoặc client. Chỉ chuyển custody cùng biên nhận thật trong
một giao dịch. Riêng DEC-16 ngày 13/12 yêu cầu nhận trả, duyệt, phân công mới và
movement xuất mới trước khi giao lại. Lần giao mới có ID riêng. Không thay đổi kiện khác cùng tải.

Kiểm quyền và nguồn tới commit. Cùng khóa và cùng nội dung chỉ trả biên nhận gốc
sau khi kiểm quyền hiện hành. Đổi nội dung với khóa cũ phải báo xung đột.
Không tự hoàn, xác nhận RETURNED, đổi dữ liệu Tracking/Notice hay phát sinh phí,
hoàn tiền hoặc bồi thường. Quyết định này không cấp schema, ACL, IAM, cài đặt policy,
kích hoạt môi trường, COD, Finance hoặc Production.

**Nghiệm thu lịch sử 13/12 khi đủ quyền.** Kiểm giao thành công ở lần 2 và lần 3, ba lần thất bại
và chặn lần 4, từ chối lần đầu, sai địa chỉ, quyền bị thu hồi, sai Courier, đổi phân
công, sai phiên bản, thiếu policy, replay, ghi đồng thời và rollback. Kiểm sai trạm,
sai người giữ, thiếu/thừa/trùng kiện và chặn xuất lại nếu chưa nhận trả. Với tải A+B,
giữ A đã giao khi B thất bại, về trạm và giao lại. Kiểm đọc theo sự kiện gốc của A
và phân trang hoàn tất trước và sau khi B thành công. Đối chiếu Mobile, Web, HTTPS,
PostgreSQL, số lần giao, từng biên nhận, movement và lịch sử sau restart.

<a id="bc077-handback-designation"></a>
**BC-077 · Chỉ định trạm tự động.** Nam duyệt ngày 17/12/2026 cho lô mới
Personal/Business non-COD LOCAL/TEST. Chỉ khi disposition yêu cầu trả,
Orders dùng [bằng chứng hiện hành](../../app/backend/src/main/java/com/elogistic/backend/orders/api/HandbackDesignationEvidence.java)
để lấy đúng Station của phân công đang hiệu lực. Kiểm phiên bản, nguồn Network,
năng lực nhận, Shipment, tập Parcel, Courier, người giữ, movement xuất và
lineage khi đổi phân công. Không lấy trạm từ lần xuất, địa chỉ, trạm gần nhất
hoặc lựa chọn client. Không cần Dispatcher duyệt thêm khi đủ căn cứ.

[FailedDeliveryPolicy.designate](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/domain/FailedDeliveryPolicy.java)
chỉ tính đề xuất trong giao dịch có khóa. Thiếu, sai, cũ, có hạn chế hoặc
xung đột thì chặn và chuyển xác minh. Chống cạnh tranh với giao lại trên
cùng lịch sử từng kiện. Bên cấp bằng chứng phải giữ kiểm tra riêng tới
commit. Đúng 24 giờ đã hết thời hạn. Không suy vắng mặt từ không nghe máy.

Chỉ định không ghi nhận tiếp nhận, movement, tồn, Return hay tiền. Chỉ
biên nhận thật sau xác nhận Courier, quét đúng tập và Station đủ quyền
mới chuyển custody, đồng bộ inventory và audit nguyên tử. [T14](../016-returns-reverse-logistics/design.md#t14-orders)
dùng đích gửi gốc ở bước khác. Policy chưa cấp quyền ghi, schema hoặc IAM.

<a id="orders-failed-delivery-v93"></a>
**BC-074 và BC-077 · Lịch sử giao thất bại và chỉ định trả trạm.** Ngày 17/12/2026
Nam duyệt [V93](../../app/backend/src/test/resources/failed-delivery-migration/V93__orders_failed_delivery_and_handback.sql)
riêng cho PostgreSQL SOURCE/TEST cô lập. Chỉ test cấu hình Flyway với cả
`classpath:db/migration` và `classpath:failed-delivery-migration`. Không thêm vào
classpath runtime, không sửa V74, không tạo quyền ghi API, không cài lên target chung.
Runtime hiện hữu chỉ SELECT/INSERT trên năm bảng mới. Guard INVOKER bảo vệ
dữ liệu và ràng buộc liên kết. Quyền INSERT không thay cho bằng chứng do
workflow cấp.

- Ghép [JdbcFailedDelivery](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcFailedDelivery.java)
  với [FailedDeliveryCommands](../../app/backend/src/main/java/com/elogistic/backend/orders/api/FailedDeliveryCommands.java),
  `FailedDeliveryReads` và `HandbackRequestReads` trong cùng giao dịch READ COMMITTED,
  cùng thread, DataSource, ConnectionHolder và connection. Chỉ ghép vào quy trình
  mới Personal/Business non-COD đủ điều kiện. Bên cấp kiểm quyền, scope, policy,
  phân công, lineage và holder đến commit. Không tin xác nhận từ client.
- `StationDeliveryReleaseCommands` khởi tạo `failed_delivery_source` phiên bản 1
  cho từng kiện đúng lúc xác nhận hai phía sinh movement mới. Mọi ghi nhận phải
  rollback cùng Release. Không khởi tạo từ replay, GET hoặc cohort cũ.
- `confirm` ghi `failed_delivery_attempt` theo kiện, bản gốc và bằng chứng có
  cấu trúc. Máy chủ xác minh phân loại và ghi giờ. `recover` chỉ đọc theo khóa
  gốc, đúng Courier và toàn bộ nội dung sau kiểm tra quyền. Sai nội dung thì
  xung đột. Không coi mất phản hồi là được ghi lần mới.
- Lịch sử từng kiện tăng một sau mỗi lần thất bại và mỗi quyết định.
  `failed_delivery_disposition` khóa duy nhất một quyết định cho mỗi lần thất bại.
  Giao lại cần phân công mới, cùng Courier và movement, đủ điều kiện trước
  24 giờ. Không dùng phân công đã thất bại cho POD thành công.
- **POD lần hai trong TEST cô lập.** Sau khi Dispatcher duyệt, Orders giữ
  một nguồn V93 của kiện, lần thất bại đầu tiên ở phiên bản 2 và quyết định
  `REATTEMPT_APPROVED` đã commit ở phiên bản 3. Phân công mới chỉ có một
  kiện, phiên bản 1. Cùng Courier giữ nguyên movement và phiên bản custody.
  Không tạo Release mới. Nếu đã thất bại lần hai hoặc có yêu cầu trả trạm,
  chặn ghi POD và hoàn tất giao.
- Khi ghép TEST, truyền cùng `JdbcFailedDelivery` vào bộ ghi V74 và nối
  [CourierDeliveryCompletionCommands](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CourierDeliveryCompletionCommands.java)
  với `reattempts::requireRecordedSuccessor` của Dispatch. Hàm khởi tạo hai
  tham số giữ nguyên đường cũ và từ chối xác minh giao lại. Mỗi lần đặt chỗ,
  xin phép tải lên, chấp nhận POD sạch hoặc ghi giao thành công phải có
  chứng minh RELEASED hiện hành cho đúng phân công mới và đối chiếu V94
  với nguồn, phân công gốc và quyết định V93. Dispatch giữ kiểm tra riêng
  đến commit. Orders kiểm lại lịch sử trên cùng giao dịch dưới khóa terminal,
  không gọi lại callback đã hết hạn và không đọc bảng riêng của Dispatch.
  Với quyết định v3, từng lần ghi mới phải nằm trong khoảng từ lúc duyệt
  đến trước khi đủ 24 giờ kể từ thất bại đầu tiên. Đọc giờ PostgreSQL khi
  xét ghi và kiểm lại trước commit. Nếu chạm hạn trong giao dịch thì rollback.
  Giữ quyền tra cứu biên nhận gốc theo thẩm quyền hiện hành. Khi v3 hết hạn
  mà chưa có kết quả lần hai, giữ nguyên người giữ kiện và quyết định đã ghi.
  V93 chỉ lưu một quyết định trên mỗi lần thất bại. Không tạo lần thất bại
  giả hoặc dùng lại v2 để lập yêu cầu trả trạm.
  Thiếu nguồn hoặc quyền thì chặn. Ca kiểm riêng lịch sử không chứng minh
  đã nghiệm thu camera, quét tệp hay chuyển DELIVERED.
- Đối với trả trạm, Workflow gọi `HandbackStations.with` trước khóa holder.
  Trong callback, `request` nhận danh sách `Expected` gồm Release, attempt và
  lịch sử trước lệnh. Đọc trạm từ phân công và xác minh Network đúng một lần.
  Lưu `handback_request` và `handback_request_item` trong cùng giao dịch.
  Trả designation với lịch sử sau lệnh. Khôi phục bằng tập gốc, không phụ thuộc
  thứ tự. Bên cấp giữ kiểm tra riêng đến commit sau khi callback đóng.
  Đọc `NoDecision` trong bằng chứng của yêu cầu này nghĩa là chưa duyệt giao
  lại hoặc hoàn hàng. Luôn kiểm chính yêu cầu đã lưu trước khi nhận hàng.
  Không thay đổi custody, không tạo biên nhận Station, Return hoặc giao dịch tiền.

**BC-077 · Nguồn chỉ định trạm cho CUR-07 ngày 15/12.** [HandbackRequestReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/HandbackRequestReads.java)
là hợp đồng đọc nội bộ của Orders. Chỉ nguồn yêu cầu trả thực sự còn hiệu lực
mới cung cấp ID và phiên bản yêu cầu, ID và phiên bản trạm chỉ định, vận đơn,
Courier và toàn bộ tập kiện phải trả. Mỗi dòng giữ binding, phiên bản phân công
hiệu lực của lần thất bại, movement và phiên bản custody khi xuất, ID và phiên
bản lần giao thất bại cùng lịch sử. Giữ nguyên movement gốc khi phân công lại
cho cùng Courier. Không đưa kiện khác vào yêu cầu.

Đọc dưới quyền đã cấp cho đúng thao tác và tài nguyên. Đối chiếu với bằng chứng
lưu độc lập theo binding. Thiếu nguồn, sai phiên bản hoặc khác policy thì trả
`Unavailable`. OPS-11 kiểm lại trạm hiện hành, xác nhận Courier đã commit, từng
`FailedDeliveryReads`, assignment, liên kết lần hai nếu có, terminal/POD, custody
và scan trong cùng giao dịch. View hết hạn khi callback trả về. Nguồn sở hữu
giữ kiểm tra riêng đến commit. Chỉ dùng nội bộ, không đưa kết quả liên hệ ra
API. Chỉ thao tác nhận của Station đã kiểm quyền mới được gọi
`View.requireStationScan(resource, expected, barcode)` hoặc
`View.requireRecordedStationScan(resource, expected, labelSha256)`.
`Access.requireStationScan(resource, designation)` mặc định từ chối. So khớp
Binding trong đúng tập chỉ định còn hiệu lực, dùng nhãn Booking nguyên gốc
hoặc SHA-256 hex thường của UTF-8 nhãn đã ghi. Không tra cứu toàn cục, không
trả nhãn, không suy ra đã quét, đã nhận hoặc đã chuyển custody từ việc khớp mã.
V93 chỉ có trong SOURCE/TEST cô lập. Chưa cấp quyền ghi vận hành.

<a id="cur07-failure-input"></a>
**BC-074 · Nguồn lập lệnh báo giao thất bại lần đầu.**
[FailureAttemptReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/FailureAttemptReads.java)
dùng cùng `JdbcFailedDelivery` trong backend SOURCE/TEST. Trên đúng giao dịch
READ COMMITTED, Workflow xác minh Courier, Station, quyền, non-COD và liên kết
vật lý theo thao tác trước khi gọi `initial(proof, original)`. Issuer giữ kiểm
tra riêng tới commit. Khi tra lệnh cũ phải kiểm phạm vi lịch sử của đúng lệnh.

Orders kiểm proof trước và sau khi đọc. Phải khớp đúng một dòng V93 theo môi
trường, chính sách, Shipment, Parcel, phân công gốc và phiên bản, Courier,
movement và phiên bản custody lúc xuất. Tới commit Orders kiểm lại riêng gốc
bất biến, không giữ callback hay buộc lịch sử đứng ở v1. Vì vậy cùng giao dịch
có thể gọi `confirm` với `FailureInput.expectedHistory` bằng revision gốc và
ghi v2. Không dùng `FailedDeliveryReads.read` thay thế, vì nó giữ cả trạng thái
hiện hành đến commit. Không truyền ID nguồn cho Mobile.

Kể cả khi lịch sử đã tiến đến v5, v1 vẫn chỉ định vị đầu vào lần một.
`recover` cần đúng khóa gốc và toàn bộ quan sát ban đầu. Tra thất bại không cho
phép tự gửi lại. Lần hai dùng v3 do Dispatch xác minh qua V94. Mọi kiểm tra
quyền ghi, điều kiện hiện hành, khóa, idempotency và chứng từ vẫn do lệnh
tương ứng thực hiện. Không thay đổi ACL, DDL hay công bố HTTP.

**Khôi phục sau khi giao dịch đã commit.** Trong V93, `recover` chỉ trả
biên nhận lần giao đã lưu bền. `withRecorded` và `withOriginal` phải chặn
trước callback nếu chính giao dịch đang ghi quyết định giao lại hoặc yêu cầu
trả trạm tương ứng. Áp dụng cả khi tạo một instance Orders mới trên cùng
giao dịch. Lệnh ghi vẫn tự kiểm tra dữ liệu vừa ghi để quyết định commit
hoặc rollback. Sau khi mất phản hồi, tra lại trong giao dịch mới với quyền
hiện hành. V93 chỉ xác minh phần của Orders. Dispatch vẫn phải đối chiếu
biên nhận đã commit của V94/V95 theo khóa của đúng thao tác.

<a id="cur07-first-failure"></a>
**CUR-07 · Tra lần giao thất bại đầu tiên từ phiên Dispatcher mới.**
[FirstFailureReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/FirstFailureReads.java)
dùng chung `JdbcFailedDelivery` và V93. Chỉ ghép backend SOURCE/TEST. Workflow
xác minh Dispatcher, Station, đúng kiện và phân công gốc qua Dispatch. Không
nhận ID lệnh xuất, phiên bản lịch sử hay chứng từ lần thất bại từ trình duyệt.
`Access.requireOriginal` kiểm đúng resource, phiên, quyền và chế độ trước khi
đọc, trước và sau callback. Issuer giữ kiểm tra riêng tới commit, gồm quyền
hiện hành, phạm vi non-COD và liên kết vật lý phù hợp với lệnh hoặc tra cứu.

- `withCandidate` chỉ nhận lần thất bại thứ nhất có lịch sử 2 còn đủ điều kiện.
  Từ `original.expected()` lấy Release, attempt và history, thêm
  `original.releaseOperationId()` để dựng `DeliveryReattempts.Request` nội bộ.
  Trong callback gọi Dispatch `submit` với cùng actor và khóa. Bước tra ban đầu
  không lấy khóa ghi trước khóa lệnh Dispatch. Trong `Approval.approve`, gọi
  `approveReattempt` để khóa và kiểm lại ledger, policy, quyền và hạn dưới 24 giờ.
  Chỉ trả thành công khi Dispatch lưu liên kết V94 cùng giao dịch. Sai kết quả
  phải ném lỗi để rollback. Orders kiểm có đúng quyết định v3 đến commit.
- Khi mất phản hồi, `withRecorded` chỉ tìm đúng người duyệt, khóa gốc, quyết
  định v3 và lần đầu tương ứng. Dùng Dispatch `recover` đối chiếu digest, trạm
  và biên nhận trước khi trả kết quả. Việc tra vẫn dùng thông tin gốc khi lịch
  sử đã tới v5. Không suy diễn từ lỗi tra cứu rằng được phép gửi lệnh mới.
- Hai đường chạy trong giao dịch READ COMMITTED của workflow. Chỉ đường gửi
  mới được tạo quyết định. Không ghi log khóa, dữ liệu liên hệ hoặc POD. Bản
  sao dữ liệu không mang quyền. Không bật HTTP, bean, quyền hay migration mới.

<a id="bc077-expired-successor"></a>
**BC-077 · Giao lại đã duyệt nhưng hết hạn trước lần hai (B273, chỉ TEST).**
Với đúng một kiện, gọi `FailedDeliveryCommands.requestExpired(proof,key,original)`
trong giao dịch READ COMMITTED của workflow. `original` chứa Release gốc,
attempt đầu và lịch sử đã duyệt v3. Orders khóa nguồn, kiểm đồng hồ PostgreSQL
từ lúc thất bại đầu tiên (đủ 24 giờ kể cả đúng biên), quyết định v3 và các
xung đột đến commit. `HandbackDesignationEvidence.requireExpiredStation`
nhận resource gốc, Item của lần đầu (lịch sử v2), mã quyết định v3 và lịch sử
v3. Dispatch phân giải duy nhất liên kết V94 dưới quyền BC-077 đang có hiệu lực,
trả `SuccessorStation(station,effective)` với phân công kế nhiệm v1, cùng Courier,
kiện, movement và phiên bản custody. Kiểm cả khả năng nhận của Network, giữ
kiểm tra riêng đến commit. Chặn khi thiếu nguồn hoặc dùng quyền đã thu hồi.

Chỉ nạp `expired-successor-migration` V95.26 trên DB TEST riêng của B sau V93
và các migration tiền nhiệm của bản ghép. Không nạp cùng location V95.26
thử nghiệm chiều hoàn C. Giữ nguyên quyết định duyệt, khóa item và chỉ ghi
yêu cầu trả trạm. Khi `Current.expired()` có giá trị, gọi
`view.requireExpiredSuccessor(resource,item)` để kiểm `original`, `approval`
và `effective`. Nhánh này không có lần hai, không phát sinh lần xuất mới.
Biên nhận đã ghi đi theo đường lịch sử bằng khóa gốc và quyền tra cứu hiện hành.
Việc hết hạn hoặc lập yêu cầu không chuyển custody.

<a id="bc077-undelivered"></a>
**BC-077 · Kiểm trước khi Courier xác nhận trả trạm.** Trong nhánh khóa
`VERIFIED_UNUSED`, tại callback `HandbackRequestReads.read` với đúng yêu cầu,
với hai trường hợp không có `Current.expired()`, gọi
`view.requireUndelivered(resource, item)` trên từng dòng đã đối chiếu.
Orders kiểm phiên bản hiện hành, terminal NONE có nguồn, chưa có POD hoặc
lần giao thành công và không có restriction chặn. Trả `current()` của lần
thất bại đã chỉ định. Với lần đầu (lịch sử 3), `approval()` rỗng. Với lần thứ
hai (lịch sử 5), bắt buộc có `AttemptEvidence` lần đầu cùng nguồn ở lịch sử 3
với quyết định REATTEMPT_APPROVED. Thiếu bằng chứng thì chặn. Orders giữ
kiểm tra riêng đến commit. Không chuyển bằng chứng liên hệ ra ngoài backend.

Dispatch kiểm V94, phiên bản phân công kế tiếp và người giữ kiện. Operations
đối chiếu tập xuất gốc, biên nhận và movement của lần xuất đầu. Không tra
V73 RELEASED bằng ID phân công lần hai, không tạo lần xuất mới. Kiểm lại
`view.requireCurrent(resource)` sau khi ghép. Không dùng kết quả sao chép
để ghi sau callback. Vẫn cần xác nhận nhận thực tế tại trạm để đổi custody.

<a id="bc077-original-designation"></a>
**BC-077 · Tra lại xác nhận của Courier.** Khi tra biên nhận đã ghi,
adapter của Dispatch kiểm quyền hiện hành của Courier tại đúng trạm, khóa
lệnh gốc và yêu cầu theo hợp đồng V95. Chỉ tiếp tục nếu có chứng từ V95
khớp cả hai khóa và nguồn non-COD độc lập. Trong cùng giao dịch READ COMMITTED,
gọi `HandbackRequestReads.History.original(receiptAccess, operationKey, expected)`.
Workflow cấp `ReceiptAccess.requireRecorded` cho đúng actor, trạm, lệnh, yêu cầu,
phiên bản và tập kiện đã kiểm. Giữ kiểm tra quyền riêng đến commit, không giữ
callback công khai sau khi nó hết hạn. Không dùng khóa tạo yêu cầu V93 thay khóa
xác nhận Courier V95.

Orders đọc độc lập yêu cầu, đầy đủ các dòng, nguồn lúc Release, lần giao thất bại
và quyết định HANDBACK bất biến. Lấy phân công của **lần thất bại**, movement và
phiên bản custody lúc xuất, phiên bản lịch sử sau quyết định. Sai khác dù chỉ
một dòng, thiếu chứng từ hoặc sai môi trường thì chặn. Dùng kết quả để đối chiếu
`StoredConfirmation.bind(expected, designated, verifiedNonCod)`. Giữ nguyên
thời điểm PostgreSQL đến microsecond. Không yêu cầu Courier vẫn giữ hàng khi
tra lại biên nhận cũ. Thay đổi người giữ sau khi trạm nhận không làm mất lịch sử.

Kết quả lịch sử không cung cấp `Current`, quyền quét hoặc quyền ghi.
Không dùng để tạo xác nhận mới, làm phương án thay thế khi nguồn hiện hành
không khả dụng, hoặc suy ra trạm đã nhận. Không có endpoint hoặc bean mới.

<a id="bc077-courier-candidates"></a>
**BC-077 · Tìm yêu cầu trước khi Courier xác nhận.** Phiên mới chưa có
khóa xác nhận gọi [CourierCandidates.withCandidates](../../app/backend/src/main/java/com/elogistic/backend/orders/api/HandbackRequestReads.java)
trên `JdbcFailedDelivery`. Chỉ dùng trong backend SOURCE/TEST trên cùng
giao dịch READ COMMITTED cho phép khóa dòng (không bật transaction readOnly).
Không dùng phiên nhân viên trạm. Issuer lấy
Courier từ phiên, xác minh trạm, quyền hiện hành và phạm vi non-COD.
`CandidateAccess.requireCurrent` kiểm đúng resource trước đọc, trước và sau
callback. Issuer giữ kiểm tra quyền riêng đến commit, Orders kiểm lại nguồn
và trang trong cùng giao dịch. Không tái sử dụng callback đã hết hiệu lực.

- Truyền `Optional.empty()` cho lần đầu. Giới hạn 1–50 yêu cầu, theo UUID
  tăng dần của PostgreSQL. Dùng nguyên `nextAfter()` cho trang kế trong
  cùng phạm vi, kể cả khi mọi dòng của trang vừa đọc đã được loại. Đổi
  phiên hoặc tải lại thì đọc từ đầu. Con trỏ sai người, trạm hoặc phiên
  bản bị từ chối. Các trang độc lập không tạo thành một snapshot cố định.
- `requests()` chỉ gồm mã và phiên bản nội bộ của yêu cầu V93 đã commit,
  đủ số kiện và đúng môi trường, chính sách. Không đưa trang thô lên Mobile.
  Kiểm trạng thái xác nhận V95 và biên nhận trạm với Dispatch, loại yêu cầu
  đã xác nhận hoặc đã nhận. Với từng ứng viên còn lại, gọi `read` trên đúng
  phiên bản và kiểm [chỉ định từng kiện](#bc077-undelivered), phân công,
  trạm và custody hiện hành trước khi cho thao tác. Không dùng trang làm
  chứng cứ bàn giao hoặc quyền ghi.
- Nguồn lỗi, không xác minh được quyền, chỉ định hoặc trạng thái thì dừng.
  Chỉ trang truy vấn thành công mới được trả rỗng. Nếu đã gửi xác nhận và
  mất phản hồi, dùng [khóa gốc](#bc077-courier-restart) để tra cứu.

<a id="bc077-courier-restart"></a>
**BC-077 · Tra lại từ phiên Courier mới.** Khi workflow không còn giữ chỉ định
cũ, gọi `HandbackRequestReads.CourierRecovery.withOriginal` trên
`JdbcFailedDelivery`. Truyền quyền do workflow cấp, mã và phiên bản yêu cầu,
trạm, Courier đã xác thực và khóa gốc của lệnh xác nhận. Kiểm quyền đọc,
phiên hiện hành và phạm vi theo đúng tài nguyên giao dịch trước và sau callback.
Bên cấp quyền giữ kiểm tra riêng đến commit. Không nhận assignment, phiên bản
lịch sử, lần giao hay movement từ Mobile.

1. Trong cùng giao dịch READ COMMITTED, Orders đọc V93 bất biến và khớp
   trạm cùng Courier, chưa khóa ledger hiện hành.
2. Callback chỉ ghép lệnh tra cứu nội bộ từ chỉ định gốc và khóa xác nhận
   Courier. Truyền chính `History` trong callback vào
   `JdbcCourierHandbackRecovery`. Dispatch đối chiếu toàn bộ lệnh với V95
   theo thứ tự Identity rồi Network. Chỉ khi đã có chứng từ đúng lệnh,
   gọi `History.original` với proof `RECORDED`. Lúc này Orders mới khóa và
   đối chiếu ledger. Phải hoàn tất kiểm tra trong chính callback.
3. Sai người, trạm hoặc phiên bản, không có chứng từ, mất quyền, sử dụng
   lại callback đã hết hạn hay bỏ qua kiểm chứng đều bị chặn. Khi không rõ
   kết quả phải tra cứu lại theo quyền hiện hành. Không gọi xác nhận mới.
   Chỉ trả kết quả đã được phép sau commit. Không trả chỉ định nội bộ ra
   Mobile. Không dùng lịch sử nhận của trạm thay cho chứng từ Courier.

<a id="bc077-station-history"></a>
**BC-077 · Biên nhận của nhân viên trạm sau khi khởi động lại.**
Từ kết quả V95 `STATION_RECEIPT` đã ghi, workflow dựng
[`HandbackRequestReads.StationRecord`](../../app/backend/src/main/java/com/elogistic/backend/orders/api/HandbackRequestReads.java)
gồm yêu cầu và phiên bản, trạm và phiên bản, vận đơn và toàn bộ mã kiện trên
biên nhận. Trong cùng giao dịch READ COMMITTED, gọi
`StationHistory.originalStation(access, clerkKey, receipt)` trên `JdbcFailedDelivery`.
Dùng khóa gốc của nhân viên nhận tại trạm, tách biệt với hai khóa của Courier.

Issuer kiểm người nhận tại trạm, quyền hiện hành, phiên, khóa, phạm vi non-COD
và các dòng quét cùng movement đã ghi. `StationReceiptAccess.requireRecorded`
chạy trước và sau khi đọc trên cùng resource. Issuer giữ kiểm tra riêng tới commit.
Orders dựng lại chỉ định gốc từ V93 theo phiên bản yêu cầu, đối chiếu trạm, vận đơn
và tập kiện chính xác. Đảo thứ tự hợp lệ. Thiếu, thừa, trùng, thay kiện hoặc sai
phiên bản đều bị chặn. Không cần DTO cũ, khóa Courier hay trạng thái đang giữ
hàng. Kết quả chỉ phục vụ đối chiếu lịch sử trong backend. Không dùng để tạo
biên nhận, đổi custody hoặc mở quyền quét mới.

### DES-BC-299

REQ-V3-BC-299: Đối chiếu delivery attempts và bằng chứng POD. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đối chiếu delivery attempts và bằng chứng POD; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đối chiếu delivery attempts và bằng chứng POD; action «Đối chiếu delivery attempts và bằng chứng POD» có success/deny/recovery states. Authorization: Chứng cứ nguồn gốc; xử lý tranh chấp; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R15, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-299-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-355

REQ-V3-BC-355: Không được giả POD/DELIVERED. Backend application boundary: orders xử lý delivery attempt/POD/instructions; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Không được giả POD/DELIVERED; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource delivery attempt/POD/instructions. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Không được giả POD/DELIVERED; action «Không được giả POD/DELIVERED» có success/deny/recovery states. Authorization: Không bypass chứng cứ dù là Super Admin; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R31, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-355-SUCCESS/DENY/RECOVERY và no PII leak. Không tạo positive endpoint/role grant cho prohibition.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).


## DES-AB-RECIPIENT

Trace REQ-AB-RECIPIENT. Verified scoped delivery response/Courier/CS; BE/application: Notify/limited tracking, POD/OTP when policy, requested reschedule/instructions/alternate receiver/refusal/address change request; no forced IAM; authorized workflow owns final change. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Token cannot cancel/alter COD/final shipment facts or grant Merchant authority; expired/replayed verification denied; approved request produces separate attempt/event with evidence; current guard và failure/replay/recovery, no mock-only success.


## POD non-COD LOCAL/TEST evidence policy, approved 2026-12-06

Triết explicitly approved this bounded DEC-15/16 proposal in the active session.
The Courier completes delivery on its current exact assignment only after the
genuine release prerequisite has been verified. One JPEG or PNG photo is required,
with a maximum size of 5 MiB and a CLEAN ClamAV result. The Courier explicitly
confirms delivery. The server records the authoritative timestamp.

Reuse the existing `platform.api.PrivateEvidenceStore` and
`platform.api.PrivateEvidenceScreening` with private filesystem storage. POD
bytes use a separate server-owned reservation/resource namespace and remain
private. Retain the photo for seven days under this LOCAL/TEST policy. Access,
upload/read, digest, quota, screening and cleanup must remain resource-scoped.
Client paths, public storage URLs or a claimed CLEAN status cannot confer proof.

This decision supplies the bounded evidence/storage policy for non-COD delivery.
It does not activate a target, create an IAM action/grant, expand old-table ACL,
write an assignment/release/DeliveryAttempt or create a terminal event. The exact
owning write/schema contracts remain to be coordinated with Nam and Hoàng.
DEC-16 retry/failed-delivery/return cutoffs retain their existing unresolved scope.
Production, COD and external recipient channels remain outside this decision.
Genuine native evidence and source/consumer runtime acceptance remain necessary.

## Non-COD Delivery/POD source/test delta, approved 2026-12-06

Triet explicitly approved: "Duy?t delta Delivery/POD SOURCE/TEST LOCAL/TEST".
This supplements the accepted one-photo evidence policy above. Exact authority:
three append-only Orders tables `delivery_pod_reservation`,
`delivery_pod_evidence`, `delivery_attempt`, bounded Runtime SELECT/INSERT on
those new tables; a forward extension of terminal revision for genuine
attempt/event/server timestamp/DELIVERED; and one exact-Site COURIER permission
`DELIVERY_CONFIRM`, retaining SITE_READ, DELIVERY_ASSIGNMENT_READ and the current
actually released assignment. Mandatory audit/receipt/replay/currentness,
concurrency and accepted CLEAN POD remain required. No new Runtime EXECUTE,
role/login, target grant or target/window activation is authorized.

Nam owns Orders Attempt/POD/terminal/event implementation. Hoang owns native IAM,
private current release/custody proof and Platform adapter integration. Triet
owns workflow and genuine native evidence/action/consumer. Reuse existing
engines/public ports. The concrete starting ABI and implementation handoff are
[PR132 comment7456650645](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7456650645)
and [bounded contract](../../contracts/courier-delivery/README.md). Ordinary
technical refinements within this exact scope do not require another approval.
An actual additional ACL/EXECUTE/business-policy delta must be named rather than
silently added, while independent approved work continues.

This is effective SOURCE/TEST LOCAL/TEST authority, not a delivered event or
acceptance. Genuine released proof must be issued on the original native
resource/connection/thread and retained privately through commit. Orders must
append terminal plus Attempt/event/audit/receipt atomically and retain expected
NEW terminal state, rather than a pre-write NONE guard that self-invalidates.
Fresh Booking explicit NONE is preserved; missing source/NULL stays UNAVAILABLE.
Only genuine complete Parcel outcomes may support a whole-Shipment conclusion.
Public tracking/notification do not receive private photo paths, bytes or keys.
COD, failed delivery/return/recipient verification and Production remain outside
this bounded delta. Source authority is no longer the CUR04 blocker; actual
owning writer/proof/IAM and compatible runtime integration are still required.

## Bounded non-COD native completion ABI — 06/12/2026

[PR132 approved three-table SOURCE/TEST scope](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7456650645)
and [Orders owning implementation/limitations](../006-order-shipment-parcel-contract/design.md#courier-completion-sourcetest-increment--06122026)
now resolve this subset of the design candidate. Full Spec015 and failed/Recipient/
Finance scopes remain separate. The HTTP adapter uses `CourierDeliveryCompletions`
for the original responses and `CourierDeliveryCompletionCommands.Destination`
for the [CUR-04 address view](../../contracts/courier-delivery/README.md#cur-04-delivery-address-on-detail-reads)
approved on 15/12/2026 for LOCAL/TEST only.

Base route agreed with the native consumer:
`/api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}`.

| Operation | Request shape | Actual allowlisted response type |
|---|---|---|
| GET `/delivery` | exact shipmentId and assignmentVersion query values | NativeDetail: assignmentId, assignmentVersion, parcelId, shipmentId, completionVersion, state, acceptedPodId (nullable), deliveredAt (nullable) |
| GET `/delivery` with destination view | same two query values plus exactly one `view=destination` | `detail` (NativeDetail) and `deliveryAddress` (addressLine, locality, administrativeArea, or the entire object set to null after verified DELIVERED) |
| POST `/pod-reservations` | shipmentId, assignmentVersion, mime, bytes, sha256 | NativeReservation: podId, expiresAt, receipt |
| PUT `/pod/{podId}` | actual JPEG/PNG bytes; binding from original reservation and current native context | NativeAcceptedPod: podId, completionVersion, acceptedAt, receipt; returned only after genuine server CLEAN/metadata commit |
| POST `/delivered` | shipmentId, assignmentVersion, podId, delivered:true | NativeCompletion: detail (NativeDetail), receipt |

Receipt exact fields: operationId, targetId, committedVersion, replayed, recordedAt
(server Instant). Never serialize internal Reservation/serverObjectId, UploadPermit,
released proof, storage path/URL, hash/AV payload, source event or raw audit.
CompletionVersion1 (NONE, possibly an acceptedPodId) becomes2 only on genuine
successful completion; reservation/accepted photo alone is not DELIVERED.
AssignmentVersion is a different current owning version. No client actor, site,
time, CLEAN, attempt/event identity or source position is accepted.

Native HTTPS/Bearer/no-store and strict fields/duplicate/trailing/size rejection
follow the existing Courier adapter. Writes require the canonical plain numeric
If-Match of completionVersion and original UUID idempotency key; changed binding
conflicts, exact replay rechecks current authority before any receipt disclosure.
Lost upload/command response retains its original binding/key, no offline Delivered
queue. Native consumer must not infer success from local capture/upload attempt.
Finite owning error codes are in CourierDeliveryCompletions.Code; the workflow
maps them under the existing native error contract and never exposes exceptions.

`Pending.reservePod/uploadPermit/acceptCleanPod/complete` run inside `withPending`
to enforce Orders-before-Dispatch lock order. Platform inspection uses the issued
short permit for bounded outside-TX I/O; final acceptance reauthorizes in a fresh
callback. The required native permissions are SITE_READ + DELIVERY_ASSIGNMENT_READ
+ DELIVERY_CONFIRM, exact-site/finite/current own Courier and actual released
assignment. DELIVERY_LOAD_CONFIRM is not an implicit prerequisite. Hoang supplies
the original current released issuer; Triet supplies workflow/native mapping.
No new Runtime EXECUTE or named-target activation accompanies this ABI.


### Native adapter corrections after eae8 ABI feedback

Receipt.operationId is a distinct SERVER-generated persisted UUID, not the original
Idempotency-Key. It remains identical on replay (including recordedAt/target/version).
RESERVE and ACCEPT target the same podId with committedVersion1; COMPLETE targets
the exact Parcel with committedVersion2. Receipt.requireBinding enforces this
bounded command binding. The immutable original key/canonical payload stays in
its owning row; request/receipt keys are not interchangeable with Release receipts.

One podId is retained across reservation, accepted evidence and attempt:
evidence.id = evidence.reservation_id = reservation.id. Native PUT and delivered
therefore use the original reserved podId, never a client-selected evidence UUID.
The retained reader now rejects provenance with different evidence/reservation IDs.

PUT's path/raw bytes need no invented query parameter: reservationBinding(access,
assignmentId,parcelId,podId) resolves only the exact original authenticated actor,
environment and persisted path binding. It returns internal Reference/Binding/podId/
originalCompletionVersion, not photo/content or authority. Its short original-native
RC transaction CLOSES before the fresh withPending/released transaction. The latter
rechecks current grants, exact reference, current original reservation and precondition
before any I/O or acceptance. No Native DTO exposes discovery metadata as authority.

UploadPermit.serverObjectId is a guarded INTERNAL server capability; its implementation
checks the original short lease before returning it. It never enters Native DTOs.
InspectionMetadata is observation only. InspectedPod is now an opaque Platform-issued
interface whose requireOriginal(originalPermit) proves the actual server inspection
against the original permit identity. Orders must additionally match object/content/
server time and fresh native/released proof; constructed metadata or client CLEAN
cannot substitute. Existing private create-only store and actual screening are reused.

An abandoned unaccepted reservation may be superseded by a NEW original operation
key at completionVersion1 under the same serialized Parcel lock. Persist an ordered
reservation revision; never UPDATE/DELETE the older row. Original-key replay returns
its ORIGINAL receipt/pod/expiry and never makes it current again. Upload/accept require
the latest exact live reservation, so an old permit cannot activate a superseded photo.
An already accepted POD or DELIVERED outcome cannot be silently replaced. This handles
retaking a lost local photo without replaying a key with changed bytes. No writer or
runtime PASS is implied until these guards and genuine I/O are implemented/tested.
