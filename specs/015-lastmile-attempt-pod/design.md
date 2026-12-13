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

**Bằng chứng và phạm vi đọc.** Orders xác minh Shipment, Parcel, phiên bản phân công,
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
một giao dịch. Chỉ xuất lại khi đã nhận trả, đã được duyệt, có phân công mới và
movement xuất mới. Lần giao mới có ID riêng. Không thay đổi kiện khác cùng tải.

Kiểm quyền và nguồn tới commit. Cùng khóa và cùng nội dung chỉ trả biên nhận gốc
sau khi kiểm quyền hiện hành. Đổi nội dung với khóa cũ phải báo xung đột.
Không tự hoàn, xác nhận RETURNED, đổi dữ liệu Tracking/Notice hay phát sinh phí,
hoàn tiền hoặc bồi thường. Quyết định này không cấp schema, ACL, IAM, cài đặt policy,
kích hoạt môi trường, COD, Finance hoặc Production.

**Nghiệm thu khi đủ quyền.** Kiểm giao thành công ở lần 2 và lần 3, ba lần thất bại
và chặn lần 4, từ chối lần đầu, sai địa chỉ, quyền bị thu hồi, sai Courier, đổi phân
công, sai phiên bản, thiếu policy, replay, ghi đồng thời và rollback. Kiểm sai trạm,
sai người giữ, thiếu/thừa/trùng kiện và chặn xuất lại nếu chưa nhận trả. Với tải A+B,
giữ A đã giao khi B thất bại, về trạm và giao lại. Kiểm đọc theo sự kiện gốc của A
và phân trang hoàn tất trước và sau khi B thành công. Đối chiếu Mobile, Web, HTTPS,
PostgreSQL, số lần giao, từng biên nhận, movement và lịch sử sau restart.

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
