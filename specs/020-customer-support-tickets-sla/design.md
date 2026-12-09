# Design 020 — customer-support-tickets-sla

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## Construction

BE: Public contact core F1; Sender direct/Merchant Support handoff; approved source-domain command; Merchant-owned assigned-customer relationship/interactions qua merchant API, không account/password master.

FE: Public contact/Sender support/Merchant inbox/Logistics CS queue; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Ticket đề xuất dưới orders, không sửa Finance/Dispatch; D-V3-05. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-004

REQ-V3-BC-004: Gửi yêu cầu tư vấn/hỗ trợ không đăng nhập. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Gửi yêu cầu tư vấn/hỗ trợ không đăng nhập; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Public — Gửi yêu cầu tư vấn/hỗ trợ không đăng nhập; action «Gửi yêu cầu tư vấn/hỗ trợ không đăng nhập» có success/deny/recovery states. Authorization: Rate limit và kiểm soát spam; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R01, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-004-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-016

REQ-V3-BC-016: Gửi và theo dõi support ticket. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Gửi và theo dõi support ticket; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Gửi và theo dõi support ticket; action «Gửi và theo dõi support ticket» có success/deny/recovery states. Authorization: Không tự quyết định bồi thường; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-016-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-030

REQ-V3-BC-030: Tạo ticket hỗ trợ Logistics nếu được cấp quyền. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tạo ticket hỗ trợ Logistics nếu được cấp quyền; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Tạo ticket hỗ trợ Logistics nếu được cấp quyền; action «Tạo ticket hỗ trợ Logistics nếu được cấp quyền» có success/deny/recovery states. Authorization: Không duyệt bồi thường; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R03, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-030-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-038

REQ-V3-BC-038: Phê duyệt escalation theo quyền. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Phê duyệt escalation theo quyền; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Phê duyệt escalation theo quyền; action «Phê duyệt escalation theo quyền» có success/deny/recovery states. Authorization: Separation of duties; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R04, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-038-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-083

REQ-V3-BC-083: Phản ánh đơn Merchant qua Merchant Support. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Phản ánh đơn Merchant qua Merchant Support; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Verified Recipient channel — Phản ánh đơn Merchant qua Merchant Support; action «Phản ánh đơn Merchant qua Merchant Support» có success/deny/recovery states. Authorization: Merchant lập ticket với Logistics CSKH; không có Recipient Portal; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R10, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-083-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-089

REQ-V3-BC-089: Mở tra soát COD thiếu/phí sai. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Mở tra soát COD thiếu/phí sai; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Mở tra soát COD thiếu/phí sai; action «Mở tra soát COD thiếu/phí sai» có success/deny/recovery states. Authorization: Không tự duyệt hoàn tiền; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-089-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-105

REQ-V3-BC-105: Nhận/tạo ticket từ Merchant hoặc người liên quan. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Nhận/tạo ticket từ Merchant hoặc người liên quan; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Nhận/tạo ticket từ Merchant hoặc người liên quan; action «Nhận/tạo ticket từ Merchant hoặc người liên quan» có success/deny/recovery states. Authorization: Phân loại nguồn; xác minh quyền thông tin; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-105-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-107

REQ-V3-BC-107: Phân loại, phân công và cập nhật SLA ticket. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Phân loại, phân công và cập nhật SLA ticket; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Phân loại, phân công và cập nhật SLA ticket; action «Phân loại, phân công và cập nhật SLA ticket» có success/deny/recovery states. Authorization: Lưu lịch sử thay đổi; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-107-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-108

REQ-V3-BC-108: Gửi yêu cầu giao lại/đổi thông tin. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Gửi yêu cầu giao lại/đổi thông tin; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Gửi yêu cầu giao lại/đổi thông tin; action «Gửi yêu cầu giao lại/đổi thông tin» có success/deny/recovery states. Authorization: Workflow phê duyệt; không tự sửa Shipment đã chốt; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-108-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-109

REQ-V3-BC-109: Escalate vụ nghiêm trọng. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Escalate vụ nghiêm trọng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Escalate vụ nghiêm trọng; action «Escalate vụ nghiêm trọng» có success/deny/recovery states. Authorization: Không tự phê duyệt bồi thường; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-109-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-110

REQ-V3-BC-110: Đa kênh hotline/email/chat tích hợp. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đa kênh hotline/email/chat tích hợp; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đa kênh hotline/email/chat tích hợp; action «Đa kênh hotline/email/chat tích hợp» có success/deny/recovery states. Authorization: Không cần xây portal Recipient; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-110-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-145

REQ-V3-BC-145: Mở và theo dõi yêu cầu hỗ trợ/tra soát mất, hỏng. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Mở và theo dõi yêu cầu hỗ trợ/tra soát mất, hỏng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Personal — Mở và theo dõi yêu cầu hỗ trợ/tra soát mất, hỏng; action «Mở và theo dõi yêu cầu hỗ trợ/tra soát mất, hỏng» có success/deny/recovery states. Authorization: Chỉ Shipment thuộc mình, có ticket/evidence; permission code DECISION_REQUIRED (no runtime allowlist expansion); PERSONAL_OWNER. Test fixtures riêng: valid R18, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-145-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-153

REQ-V3-BC-153: Nhận và xử lý ticket trực tiếp từ Retail Sender. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Nhận và xử lý ticket trực tiếp từ Retail Sender; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Nhận và xử lý ticket trực tiếp từ Retail Sender; action «Nhận và xử lý ticket trực tiếp từ Retail Sender» có success/deny/recovery states. Authorization: Xác minh Shipment thuộc Sender, tracking, timeline, escalation; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-153-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-154

REQ-V3-BC-154: Tiếp nhận phản ánh Recipient cho đơn Retail Sender. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tiếp nhận phản ánh Recipient cho đơn Retail Sender; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tiếp nhận phản ánh Recipient cho đơn Retail Sender; action «Tiếp nhận phản ánh Recipient cho đơn Retail Sender» có success/deny/recovery states. Authorization: Không giả định Merchant Support; xác minh tối thiểu; bảo vệ PII; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-154-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-155

REQ-V3-BC-155: Tạo và theo dõi ticket từ phản ánh Recipient đối với đơn Merchant. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tạo và theo dõi ticket từ phản ánh Recipient đối với đơn Merchant; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Tạo và theo dõi ticket từ phản ánh Recipient đối với đơn Merchant; action «Tạo và theo dõi ticket từ phản ánh Recipient đối với đơn Merchant» có success/deny/recovery states. Authorization: Có thể ủy quyền Merchant Support khi Role được bổ sung; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-155-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-156

REQ-V3-BC-156: Tiếp nhận/chuyển phản ánh Recipient và theo dõi ticket theo ủy quyền. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tiếp nhận/chuyển phản ánh Recipient và theo dõi ticket theo ủy quyền; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Tiếp nhận/chuyển phản ánh Recipient và theo dõi ticket theo ủy quyền; action «Tiếp nhận/chuyển phản ánh Recipient và theo dõi ticket theo ủy quyền» có success/deny/recovery states. Authorization: Merchant scope, không tự quyết định bồi thường; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R03, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-156-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-173

REQ-V3-BC-173: Trao đổi với hãng chuyển phát, mở/escalate ticket. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Trao đổi với hãng chuyển phát, mở/escalate ticket; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Trao đổi với hãng chuyển phát, mở/escalate ticket; action «Trao đổi với hãng chuyển phát, mở/escalate ticket» có success/deny/recovery states. Authorization: Không tự duyệt bồi thường; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R19, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-173-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-191

REQ-V3-BC-191: Mở tra soát COD thiếu, phí sai và theo dõi kết quả. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Mở tra soát COD thiếu, phí sai và theo dõi kết quả; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Mở tra soát COD thiếu, phí sai và theo dõi kết quả; action «Mở tra soát COD thiếu, phí sai và theo dõi kết quả» có success/deny/recovery states. Authorization: Không tự phê duyệt khoản hoàn/bồi thường; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-191-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-195

REQ-V3-BC-195: Tiếp nhận khiếu nại Recipient và tạo ticket liên kết Shipment. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tiếp nhận khiếu nại Recipient và tạo ticket liên kết Shipment; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Tiếp nhận khiếu nại Recipient và tạo ticket liên kết Shipment; action «Tiếp nhận khiếu nại Recipient và tạo ticket liên kết Shipment» có success/deny/recovery states. Authorization: Xác minh đơn/nguồn phản ánh; chống ticket trùng; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R21, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-195-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-196

REQ-V3-BC-196: Gửi ticket sang E-Logistics Customer Service và theo dõi timeline. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Gửi ticket sang E-Logistics Customer Service và theo dõi timeline; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Gửi ticket sang E-Logistics Customer Service và theo dõi timeline; action «Gửi ticket sang E-Logistics Customer Service và theo dõi timeline» có success/deny/recovery states. Authorization: Có phân công, SLA, audit và bằng chứng; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R21, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-196-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-199

REQ-V3-BC-199: Cập nhật phản hồi Recipient và xác nhận hoàn tất phối hợp ticket. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Cập nhật phản hồi Recipient và xác nhận hoàn tất phối hợp ticket; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Cập nhật phản hồi Recipient và xác nhận hoàn tất phối hợp ticket; action «Cập nhật phản hồi Recipient và xác nhận hoàn tất phối hợp ticket» có success/deny/recovery states. Authorization: Không tự đóng ticket Logistics trái quy trình; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R21, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-199-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-249

REQ-V3-BC-249: Hỗ trợ sự cố giao nhận và escalations. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Hỗ trợ sự cố giao nhận và escalations; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Hỗ trợ sự cố giao nhận và escalations; action «Hỗ trợ sự cố giao nhận và escalations» có success/deny/recovery states. Authorization: Ghi lý do, liên kết ticket/incident; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R24, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-249-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-266

REQ-V3-BC-266: Tạo/điều phối báo cáo mất hoặc hỏng kiện. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tạo/điều phối báo cáo mất hoặc hỏng kiện; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tạo/điều phối báo cáo mất hoặc hỏng kiện; action «Tạo/điều phối báo cáo mất hoặc hỏng kiện» có success/deny/recovery states. Authorization: Liên kết kiện và vị trí cuối, ticket/claim; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R26, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-266-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-292

REQ-V3-BC-292: Tra cứu Shipment theo ticket/phạm vi phân công. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tra cứu Shipment theo ticket/phạm vi phân công; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tra cứu Shipment theo ticket/phạm vi phân công; action «Tra cứu Shipment theo ticket/phạm vi phân công» có success/deny/recovery states. Authorization: PII tối thiểu, reason và access audit; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-292-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-294

REQ-V3-BC-294: Tiếp nhận yêu cầu đổi địa chỉ hoặc số liên lạc. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tiếp nhận yêu cầu đổi địa chỉ hoặc số liên lạc; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tiếp nhận yêu cầu đổi địa chỉ hoặc số liên lạc; action «Tiếp nhận yêu cầu đổi địa chỉ hoặc số liên lạc» có success/deny/recovery states. Authorization: Xác minh sở hữu; phê duyệt thay đổi theo state; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-294-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-296

REQ-V3-BC-296: Giám sát deadline phản hồi và giải quyết ticket. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Giám sát deadline phản hồi và giải quyết ticket; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Giám sát deadline phản hồi và giải quyết ticket; action «Giám sát deadline phản hồi và giải quyết ticket» có success/deny/recovery states. Authorization: SLA clock, escalation, audit; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R14, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-296-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-307

REQ-V3-BC-307: Phê duyệt escalation nghiệp vụ theo hạn mức. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Phê duyệt escalation nghiệp vụ theo hạn mức; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Phê duyệt escalation nghiệp vụ theo hạn mức; action «Phê duyệt escalation nghiệp vụ theo hạn mức» có success/deny/recovery states. Authorization: Separation of duties, lý do và audit; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R04, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-307-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-329

REQ-V3-BC-329: Quản lý Merchant/account được giao. Backend application boundary: merchant xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Quản lý Merchant/account được giao; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: merchant; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Quản lý Merchant/account được giao; action «Quản lý Merchant/account được giao» có success/deny/recovery states. Authorization: Không truy cập Merchant ngoài danh sách; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R29, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-329-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-330

REQ-V3-BC-330: Tư vấn dịch vụ và ghi nhận tương tác khách hàng. Backend application boundary: merchant xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tư vấn dịch vụ và ghi nhận tương tác khách hàng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: merchant; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tư vấn dịch vụ và ghi nhận tương tác khách hàng; action «Tư vấn dịch vụ và ghi nhận tương tác khách hàng» có success/deny/recovery states. Authorization: Không đọc PII Shipment không cần thiết; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R29, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-330-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-334

REQ-V3-BC-334: Phối hợp hỗ trợ Merchant lớn. Backend application boundary: orders xử lý ticket/assigned customer relationship/interaction; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Phối hợp hỗ trợ Merchant lớn; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: orders; resource ticket/assigned customer relationship/interaction. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Phối hợp hỗ trợ Merchant lớn; action «Phối hợp hỗ trợ Merchant lớn» có success/deny/recovery states. Authorization: Ticket ownership và escalation; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R29, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-334-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).


## DES-AB-SUPPORT

Trace REQ-AB-SUPPORT. Guest contact; personal/Merchant tickets; verified Recipient channel; BE/application: Guest anti-spam contact, customer-owned ticket history/SLA/escalation; Merchant shipment recipient via Merchant Support or authorized carrier CS, Retail recipient direct carrier CS; address/contact change request not direct state patch. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Identity/Shipment ownership verified; cross-tenant/case denied; external support channel no mandatory Recipient account; no ticket auto refunds/POD mutation; current guard và failure/replay/recovery, no mock-only success.

## SUP-01 SLA policy candidate — 2026-12-09

**OWNER_ACCEPTED_BUSINESS_RULES_LOCAL_TEST — 2026-12-09.** Owner Nam explicitly
answered “Chấp thuận SLA 24h/72h” to the exact candidate at commit
`fddfdc60b940eef8b4e4509401b9158f01137d6f`. The timing rules below are accepted;
this is not schema/API permission, runtime activation or full-task acceptance.
The accepted [Personal Ticket V1](../../docs/implementation/personal-support-ticket-contract.proposed.md)
requires NORMAL priority and null responseDueAt until a later policy is accepted.
Current JdbcSupportTickets deliberately returns that unpublished-SLA result.
Do not replace it with a guessed promise or infer SLA completion from assignment.
Existing Ticket/Staff grants, recipient catalog and state machines remain binding.

### Accepted LOCAL/TEST rule set

Policy reference `SUPPORT-SLA-LOCAL-V1`, version `1.0.0`:

- Apply prospectively to fresh Personal and Organization tickets only through
  their already authorized owning workflows. Keep their separate Customer,
  Merchant and Carrier Staff contexts; no authority union, new Guest intake,
  Recipient account, cross-case access or new support channel.
- Priority remains NORMAL. First substantive public response target:24elapsed
  hours from genuine Ticket creation. Resolution target:72elapsed hours from
  creation. Use continuous UTC time, including weekends; no new business-day
  calendar, timezone conversion or holiday service is assumed.
- A genuine authorized human-authored START, REQUEST_INFORMATION or RESOLVE
  public message counts as the first response. Assignment, automated routing,
  internal notes, Customer messages and HTTP success alone do not count.
- NEEDS_INFORMATION does not pause or reset either target. Customer reply,
  reassignment, retry, process restart and a later policy publication do not
  restart a clock. Missing facts/policy are unavailable, never on-time/complete.
- A genuine RESOLVE satisfies that resolution cycle; it does not auto-close
  the case or replace Customer acknowledgement. A review request does not
  auto-reopen. If the existing owning workflow authorizes REOPEN, retain the
  original completed cycle and establish a new72-hour resolution cycle from
  that genuine REOPEN event under the Ticket's pinned policy; preserve the
  original first-response history. No private-note or assignment event may
  fabricate a public response or resolution.
- Persist/version the applicable policy and clock provenance before displaying
  deadlines. Publish policy changes for new tickets; do not recompute or
  backfill promises for historical null/unpublished cases. Historical tickets
  keep their actual evidence and unavailable SLA unless a separate, explicit
  prospective amendment later authorizes a different migration treatment.
- Present factual due/response/resolution information only within existing
  authorized Ticket/queue reads. This is an internal LOCAL/TEST operational
  target, not a commercial guarantee. No automatic close, escalation, reminder,
  new notification recipient/channel, compensation, refund or financial effect.

### Authority and implementation boundary

An Owner decision on this candidate settles the business timing rules only.
It does **not** authorize new storage, columns, ACLs, runtime privileges, role,
login/membership, operator provisioning, integration window or Production.
Before implementation, reuse actual persistence where possible and publish the
smallest exact technical delta if a new persistence/authority boundary is needed.
No migration or runtime configuration is created/applied by this candidate.
Existing default-off/environment safeguards and accepted V1 behavior continue.
Do not call a policy decision full SUP-01/M5 acceptance.

### Required verification after valid implementation authority

Fresh Personal/Business exact source bindings; policy active/missing/incompatible;
first response versus assignment/internal note; before/at/after24h and72h;
NEEDS_INFORMATION without clock reset; real RESOLVE/Customer acknowledgement/
authorized REOPEN history; no historical backfill; immutable policy snapshot;
wrong actor/owner/Organization, stale/revoked authority; atomic create/event/
clock/receipt rollback and same-key replay; restart persistence; real Browser/
HTTPS/PostgreSQL and current requiredCI/legalmerge/postmerge. Keep all original
Support conversation, privacy, grant, custody and financial assertions.

Owner approved the exact24h/72h continuous-UTC business rules above. Do not
request the same business approval again. Continue authorized core Source/Test
implementation and independent M0–M6 work; persistence/ACL/target authority still
requires the exact applicable approved scope before use. Existing V1 runtime
continues to expose unpublished/null SLA until lawful implementation activation.

<a id="sup-01-sla-persistence-delta"></a>
## SUP-01 SLA persistence delta — PROPOSED, SOURCE/TEST only

**Not authorized or applied.** The Owner accepted SUPPORT-SLA-LOCAL-V1 timing;
that business decision explicitly did not authorize new columns/storage. This
section proposes the smallest verified persistence delta, not another timing
approval, a new SLA engine or shared-target activation.

### Existing source reused

V22 `orders.personal_support_ticket` and V35
`orders.organization_support_ticket` already contain immutable Ticket identity,
created_at, exact Customer/Organization/Shipment binding and version. Their
append-only message/receipt/audit streams contain genuine CREATE, public human
response, RESOLVE and authorized REOPEN facts. Reuse those streams and existing
transaction locks; do not duplicate clocks, events, receipts or history.

Neither Ticket table has a pinned SLA policy/duration field. V22:118 and V35:424
already grant the existing runtime SELECT/INSERT/UPDATE on these exact tables;
adding columns therefore extends the effective column reach of those existing
table grants even without a GRANT statement. This storage/column delta needs
explicit authority. Generic audit/receipt rows have no compatible policy payload;
do not overload subject/message text, receipt keys or lifecycle labels as storage.

### Exact proposed storage and effective privilege scope

Add these four nullable, no-default columns to EACH of the two existing Ticket
tables (eight columns total):

| Column | Proposed type | Immutable meaning |
|---|---|---|
| `sla_policy_reference` | VARCHAR(128) | Accepted applicable SLA reference |
| `sla_policy_version` | VARCHAR(64) | Exact pinned policy version |
| `sla_response_target_seconds` | BIGINT | Positive elapsed response target |
| `sla_resolution_target_seconds` | BIGINT | Elapsed resolution target, at least response target |

Use an all-NULL-or-all-present CHECK, bounded nonblank reference/version strings,
positive integral targets and resolution >= response. Non-null snapshots require
finite created_at and representable derived timestamps. No default, UPDATE,
backfill or promise is assigned to historical rows. Existing IDs/FKs/version,
created_at, lifecycle/audit evidence and all old migration bytes remain intact.

One narrow trigger function `orders.guard_support_sla_binding()` is proposed,
SECURITY INVOKER with pg_catalog-only search_path, no table reads/writes and no
dynamic SQL. Two BEFORE INSERT OR UPDATE triggers, one on each Ticket table,
validate snapshots and reject every change to the four fields after INSERT,
including NULL-to-published changes on historical rows. Keep existing lifecycle,
receipt and deferred evidence triggers; do not replace or weaken them. Revoke
PUBLIC EXECUTE on the new trigger function; do not grant runtime callable EXECUTE.
Verify trigger operation with the actual existing runtime/owner effective ACL.

No new table, SDEF, DB login/role/membership, new runtime GRANT, generic function,
operator authority, private cross-domain access, IAM permission or Production.
The existing SELECT/INSERT reach covers new snapshots; existing UPDATE must be
made ineffective for these new immutable fields by the guard. Preserve every
old direct/inherited/PUBLIC/default privilege and object owner.

### Owning source and application integration

Default-off LOCAL/TEST configuration selects the accepted versioned policy for
new Tickets; use the existing Support/Customer rollout safeguards and production
denial. Core durations/reference remain configurable. Enabled missing/invalid/
incompatible policy fails unavailable; it must not silently create an SLA promise.

On a genuine new Personal/Organization Ticket create, pin the selected snapshot
atomically with existing CREATE message, receipt and audit in the original
transaction. Failure rolls back the whole operation. Original-key replay reads
its original Ticket; it neither initializes nor changes a snapshot, including
historical keys. Readers never initialize storage. No client-authored policy,
deadline, elapsed time, response or resolution assertion is accepted.

Derive first response from the first genuine SUPPORT-authored public START,
REQUEST_INFORMATION or RESOLVE event; assignment/internal/customer events do
not count. Initial resolution starts at created_at; each authorized REOPEN
starts its next cycle from that retained event while preserving original response
origin, policy and all prior cycles. NEEDS_INFORMATION, reply/reassignment/retry
and policy publication do not reset clocks. Existing per-Ticket version indexes
and bounded scoped reads support history; add no speculative global index.

Expose factual SLA deadlines/status/history only through existing authorized
Ticket/queue APIs and UX, with compatible DTO/client updates. Historical all-NULL
snapshots stay UNPUBLISHED; malformed/incomplete/unverifiable source is unavailable,
never MET/complete. Later active-policy changes do not rewrite pinned promises.
No escalation, auto-close, reminder/new recipient/channel or financial side effect.

### Verification and activation boundaries

After exact technical approval: coordinate the first free forward version with
Hoang/Triet against actual develop/active PRs (V79 frozen, V80 not claimed here).
Fresh/upgrade PG18; exact eight-column/one-INVOKER/two-trigger inventory; NULL and
duration/bounds negatives; unchanged historical rows/old ACL/owner/memberships;
no new callable EXECUTE; trigger denial of runtime updates/backfill; atomic
Personal/Business CREATE/receipt/snapshot rollback, original-key replay and race;
policy disabled/missing/incompatible and historical UNPUBLISHED; first public
response24h and resolution72h boundary/reopen history; revoked/wrong owner/tenant/
Staff scope; no tracking/custody/finance mutation; genuine browser/HTTPS/PG,
required exact-head CI, normal merge and applicable postmerge verification.

Approval requested is SOURCE/TEST on authorized disposable targets only. No
migration/policy installation, flags, grants, actors or window on19443/5743,
no lease renewal and no shared-target or Production activation. Preserve frozen
PR156/272 CI, all current WIP/cohorts/volumes and mandatory P0 acceptance.
