# Design 005 — pricing-contracts-quotation

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

Scoped M0 amendment accepted by Owner Nam on2026-12-01: [canonical decision](../../docs/decisions/shipping-policy-v1-owner-packet.md#m0-pricing-amendment--owner-nam-accepted-2026-12-01). Tariff publication is append-only and UTC effective-dated; new Quotes use the applicable version, issued Quotes keep the historical snapshot until expiry. Historical-version validation must preserve current owner/scope/eligibility and contract/draft checks. Guest estimates expose public tariff facts only and never a consumable Quote. R28 publication requires current scoped authority; R29 cannot publish. Preserve R25 and existing SoD. This scoped decision supersedes generic pending-review language below only for these approved M0 outcomes; full target remains open.

## Construction

BE: Rate/effective interval/rounding/phụ phí/Sales proposal/approval; authoritative Merchant contract versions/renewal decisions, Sales scoped proposal.

FE: Public/Sender/Merchant quote; Pricing publish; Sales chỉ đề xuất; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Pricing giữ quote/rate; orders snapshot; finance adjustment. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-002

REQ-V3-BC-002: Ước tính cước vận chuyển. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ước tính cước vận chuyển; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Public — Ước tính cước vận chuyển; action «Ước tính cước vận chuyển» có success/deny/recovery states. Authorization: Không lộ giá hợp đồng Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R01, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-002-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-019

REQ-V3-BC-019: Xem hợp đồng và biểu phí áp dụng. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem hợp đồng và biểu phí áp dụng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem hợp đồng và biểu phí áp dụng; action «Xem hợp đồng và biểu phí áp dụng» có success/deny/recovery states. Authorization: Không tự sửa bảng giá; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-019-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-023

REQ-V3-BC-023: Nhận báo giá và chọn dịch vụ. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Nhận báo giá và chọn dịch vụ; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Nhận báo giá và chọn dịch vụ; action «Nhận báo giá và chọn dịch vụ» có success/deny/recovery states. Authorization: Snapshot giá khi chốt; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R03, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-023-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-039

REQ-V3-BC-039: Quản trị chính sách dịch vụ/bảng giá được ủy quyền. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Quản trị chính sách dịch vụ/bảng giá được ủy quyền; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Quản trị chính sách dịch vụ/bảng giá được ủy quyền; action «Quản trị chính sách dịch vụ/bảng giá được ủy quyền» có success/deny/recovery states. Authorization: Không tự động có quyền sửa COD; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R04, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-039-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-131

REQ-V3-BC-131: Tra cứu danh mục dịch vụ, điều kiện gửi hàng. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tra cứu danh mục dịch vụ, điều kiện gửi hàng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Public — Tra cứu danh mục dịch vụ, điều kiện gửi hàng; action «Tra cứu danh mục dịch vụ, điều kiện gửi hàng» có success/deny/recovery states. Authorization: Catalog công khai, không lộ hợp đồng riêng; permission code DECISION_REQUIRED (no runtime allowlist expansion); PUBLIC_REDACTED. Test fixtures riêng: valid R01, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-131-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-138

REQ-V3-BC-138: Báo giá và chọn dịch vụ gửi lẻ. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Báo giá và chọn dịch vụ gửi lẻ; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Personal — Báo giá và chọn dịch vụ gửi lẻ; action «Báo giá và chọn dịch vụ gửi lẻ» có success/deny/recovery states. Authorization: Không áp dụng giá hợp đồng Merchant trái quyền; permission code DECISION_REQUIRED (no runtime allowlist expansion); PERSONAL_OWNER. Test fixtures riêng: valid R18, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-138-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-189

REQ-V3-BC-189: Xem phí gốc, phụ phí và điều chỉnh theo Shipment/hợp đồng. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem phí gốc, phụ phí và điều chỉnh theo Shipment/hợp đồng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem phí gốc, phụ phí và điều chỉnh theo Shipment/hợp đồng; action «Xem phí gốc, phụ phí và điều chỉnh theo Shipment/hợp đồng» có success/deny/recovery states. Authorization: Không tự thay bảng giá; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-189-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-290

REQ-V3-BC-290: Đối chiếu giá chốt, phí điều chỉnh sau cân đo. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đối chiếu giá chốt, phí điều chỉnh sau cân đo; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đối chiếu giá chốt, phí điều chỉnh sau cân đo; action «Đối chiếu giá chốt, phí điều chỉnh sau cân đo» có success/deny/recovery states. Authorization: Snapshot + phiên bản rate card; audit sửa phí; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R13, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-290-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-304

REQ-V3-BC-304: Quản lý dịch vụ và chính sách nghiệp vụ theo quyền. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Quản lý dịch vụ và chính sách nghiệp vụ theo quyền; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Quản lý dịch vụ và chính sách nghiệp vụ theo quyền; action «Quản lý dịch vụ và chính sách nghiệp vụ theo quyền» có success/deny/recovery states. Authorization: Giá đặc biệt cần approval riêng; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R04, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-304-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-319

REQ-V3-BC-319: Cấu hình rate card theo vùng và tuyến. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Cấu hình rate card theo vùng và tuyến; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Cấu hình rate card theo vùng và tuyến; action «Cấu hình rate card theo vùng và tuyến» có success/deny/recovery states. Authorization: Version, effective date, kiểm soát hồi tố; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R28, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-319-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-320

REQ-V3-BC-320: Quy tắc trọng lượng tính cước và đo kích thước. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Quy tắc trọng lượng tính cước và đo kích thước; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Quy tắc trọng lượng tính cước và đo kích thước; action «Quy tắc trọng lượng tính cước và đo kích thước» có success/deny/recovery states. Authorization: Khối lượng quy đổi/cân thực tế theo policy; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R28, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-320-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-321

REQ-V3-BC-321: Quản trị loại dịch vụ vận chuyển. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Quản trị loại dịch vụ vận chuyển; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Quản trị loại dịch vụ vận chuyển; action «Quản trị loại dịch vụ vận chuyển» có success/deny/recovery states. Authorization: Service availability và vùng phục vụ; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R28, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-321-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-322

REQ-V3-BC-322: Cấu hình phí COD và các phụ phí. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Cấu hình phí COD và các phụ phí; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Cấu hình phí COD và các phụ phí; action «Cấu hình phí COD và các phụ phí» có success/deny/recovery states. Authorization: Min/max/tiers rõ ràng, audit; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R28, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-322-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-323

REQ-V3-BC-323: Áp dụng biểu phí riêng theo hợp đồng Merchant. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Áp dụng biểu phí riêng theo hợp đồng Merchant; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Áp dụng biểu phí riêng theo hợp đồng Merchant; action «Áp dụng biểu phí riêng theo hợp đồng Merchant» có success/deny/recovery states. Authorization: Chỉ hợp đồng được phê duyệt và còn hiệu lực; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R28, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-323-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-324

REQ-V3-BC-324: Quản lý chiết khấu và khuyến mãi. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Quản lý chiết khấu và khuyến mãi; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Quản lý chiết khấu và khuyến mãi; action «Quản lý chiết khấu và khuyến mãi» có success/deny/recovery states. Authorization: Điều kiện áp dụng, phê duyệt và hạn sử dụng; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R28, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-324-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-325

REQ-V3-BC-325: Quản trị thời điểm hiệu lực bảng giá. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Quản trị thời điểm hiệu lực bảng giá; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Quản trị thời điểm hiệu lực bảng giá; action «Quản trị thời điểm hiệu lực bảng giá» có success/deny/recovery states. Authorization: Không tự hồi tố đơn đã chốt; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R28, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-325-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-326

REQ-V3-BC-326: Phân biệt giá ước tính, giá chốt và phí điều chỉnh. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Phân biệt giá ước tính, giá chốt và phí điều chỉnh; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Phân biệt giá ước tính, giá chốt và phí điều chỉnh; action «Phân biệt giá ước tính, giá chốt và phí điều chỉnh» có success/deny/recovery states. Authorization: Lưu price snapshot + adjustment trail; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R28, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-326-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-328

REQ-V3-BC-328: Audit sửa bảng giá, phê duyệt và phiên bản. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Audit sửa bảng giá, phê duyệt và phiên bản; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Audit sửa bảng giá, phê duyệt và phiên bản; action «Audit sửa bảng giá, phê duyệt và phiên bản» có success/deny/recovery states. Authorization: Không xóa price history; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R28, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-328-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-331

REQ-V3-BC-331: Theo dõi hợp đồng Merchant và gia hạn. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Theo dõi hợp đồng Merchant và gia hạn; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Theo dõi hợp đồng Merchant và gia hạn; action «Theo dõi hợp đồng Merchant và gia hạn» có success/deny/recovery states. Authorization: Quyền xem theo scope, tài liệu versioned; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R29, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-331-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-332

REQ-V3-BC-332: Đề xuất bảng giá hoặc chiết khấu đặc biệt. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đề xuất bảng giá hoặc chiết khấu đặc biệt; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Đề xuất bảng giá hoặc chiết khấu đặc biệt; action «Đề xuất bảng giá hoặc chiết khấu đặc biệt» có success/deny/recovery states. Authorization: Không tự phê duyệt hoặc áp dụng giá; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R29, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-332-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-336

REQ-V3-BC-336: Audit đề xuất giá và thay đổi quan hệ hợp đồng. Backend application boundary: pricing xử lý service policy/quote/contract version; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Audit đề xuất giá và thay đổi quan hệ hợp đồng; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: pricing; resource service policy/quote/contract version. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Audit đề xuất giá và thay đổi quan hệ hợp đồng; action «Audit đề xuất giá và thay đổi quan hệ hợp đồng» có success/deny/recovery states. Authorization: Approval trace; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R29, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-336-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).


## DES-AB-QUOTE-FORMULA

Trace REQ-AB-QUOTE-FORMULA. Quote/service/promotion/price ETA summary; BE/application: Versioned volumetric formula/max(actual,volumetric), exact units/rounding/order of surcharges/discounts; freight payer/COD eligibility/route supported service/promotion; ETA only from actual policy. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Golden fixtures boundaries/expired quote/publish races/private rate isolation; missing rule rejects rather than guesses; unsupported international/immediate not advertised active; current guard và failure/replay/recovery, no mock-only success.


## M0 publisher persistence — bounded implementation scope, 02/12/2026

Status: Owner Nam APPROVED the exact bounded persistence/verification scope in this section on02/12/2026 (explicit response in the M0 execution session). Implementation now exists at8db2640 and V51 was applied only to owned disposable PG/Compose test targets (50 successful migrations); no shared/Production installation or full DoD acceptance is claimed. The initial V51 write was rejected by automatic approval review for missing specific schema/privilege authorization; the explicit Owner approval now supplies that scope. The reviewed implementation must use the dedicated least-privilege NOLOGIN writer, not the initial schema-owner definer approach, and pass migration/security tests before activation. This is an execution-tool authorization boundary, not a restored L1/L2/L3/G7 process or reapproval of Pricing business rules. Existing business and PR76 purpose/grant decisions remain accepted.

Scope for one forward-only `V55__scoped_tariff_drafts_and_publications.sql` and its controlled role prerequisites:

Forward-order correction02/12: integrated develop9d9c1f8 already applies Courier V52 with out-of-order=false; unpublished Pricing V51 is moved to V55 after reserved WorkforceV53/NetworkV54 ([coordination](https://github.com/phamquoainam/logistics-capstone-project/pull/77#issuecomment-7335350817)). The canonical SQL bytes and approved object/ACL scope are unchanged. Required upgrade baseline is actual V52, retaining all historical checksums and populated Quote/Booking/obligation rows. Existing owned pre-release V51 data stays intact under a local legacy application image; it is not repaired, reset or silently adopted as V55. Canonical forward acceptance uses a separate isolated target. No Production/shared migration history or out-of-order setting changes.

Subsequent baseline update: PR79 normal-merged as developd09ed73 with WorkforceV53. Current required populated upgrade is therefore V53→V55 (all51 earlier scripts/checksums retained), with52 total active scripts. The earlier V52→V55 proof remains historical. Existing pre-V53 test targets that already applied55 are preserved separately; no missing53 is inserted beneath55 and no existing data/history is deleted or repaired.

| Object | Purpose / required invariant |
|---|---|
| `pricing.tariff_draft` | Current scoped draft, exact CAS revision; immutable creator/catalog; published draft cannot be edited/deleted. |
| `pricing.tariff_draft_revision` | Append-only full snapshots; deferred FK binds current revision, no missing history. |
| `pricing.tariff_publication` | One append-only publication per draft, binds existing `pilot_tariff_version`; old Quote/Booking snapshots unchanged. |
| `pricing.tariff_command_receipt` | Actor + key + operation + target + original version + canonical payload; exact replay, changed binding conflict. |
| `pricing.tariff_audit` | Verified actor/session/request/permission-version facts, mandatory mutation/read evidence, no token/password or merchant PII. Mutation audit and receipt constrained atomically. |
| `merchant.pricing_publication_covers_catalog` | Owner-public boolean checking the complete current service/dataset route set. Reuse V50 resource semantics; Pricing never reads private foreign SQL. |
| Narrow mutation/read-audit functions | Static SQL only, fixed `search_path=pg_catalog`, PUBLIC EXECUTE revoked. Use dedicated NOLOGIN `pricing_tariff_writer`, not the database/schema super-owner. Runtime gets bounded EXECUTE + necessary SELECT only; no direct table INSERT/UPDATE/DELETE or writer membership. |
| Unique effective instant | Add unique `(service_code,effective_from)`; fail migration on pre-existing conflicts rather than deleting/repricing data. Publication remains append-only, UTC, no backdating. |

Authority remains the genuine Identity-owned callback and its exact physical transaction resource; SQL audit facts are not a new authority token, GUC proof, role label, cached grant or issuer. Workflow verifies owner-issued context/current permission on every affected persisted scope before disclosure/write/replay and after work; Identity checks expiry/revoke through commit. The writer functions enforce owning persistence invariants. They must not read private Identity tables, grant capabilities, join purposes, enable Production or alter historical migrations. Provisioning and capability grant/revoke remain Hoang's producer.

Security/migration review requirements before applying the authorized implementation: validate closed JSON shapes and explicit NULL rejection; verify every draft formula/limit/TTL/tax snapshot against the historical Pricing master; keep all affected canonical scopes and source metadata; constrain append-only transitions, exact original-version CAS, rate integer/overflow limits, publication-date uniqueness and deferred audit/receipt completion. Confirm the NOLOGIN role has no privilege outside its exact owning table/function needs, no runtime membership and no PUBLIC execution. Preserve fsync/synchronous_commit, isolation, current IAM binding and original assertions/timeouts.

Required tests: fresh + populated V50 upgrade/checksum preservation; malformed/NULL payload and direct DML/role denial; historical Quote/Booking invariants; audit/receipt fault rollback; exact replay/conflict and concurrent publication/revoke; genuine owned Compose HTTPS/UI/PG18/SMTP with real controlled R28 provisioning; required CI on exact HEAD, normal merge and integrated verification. No fake grants, SQL business-state seeding or N/A feature runtime acceptance. The local 14 consumer unit cases and 8 integrated producer/resource cases do not satisfy this persistence/feature DoD.


Implementation02/12: Pricing-owned TariffPublicationCommands/Execution ports, Workflow genuine callback mapping, JdbcTariffPublicationStore, default-disabled LOCAL/TEST configuration, strict pricing-operations HTTP/OpenAPI and Finance/Pricing UI. Canonical table owner is explicitly restored after role switches; runtime never obtains UPDATE for SELECT FOR UPDATE. Service advisory serialization and narrow writer row lock/CAS preserve concurrency instead. Full mutation/read disclosure requires current all-route capabilities and the exact producer physical resource; the SQL metadata arguments are not permits. Runtime/current grants and all source/test evidence are recorded at docs/tasks/README.md#m0-nam-20261201. PRC-01.a awaits required CI/normal integration/postmerge; no full parent, Production or contract-rate CRUD acceptance inferred.

### Historical service metadata for already-booked Station parcels

`pricing.api.HistoricalTariffServices` is a minimal unwired owner port for the M2
Orders routing projection. The caller derives tariffVersion from an admitted,
confirmed immutable Booking; the reader requires the actual joined transaction
resource and current issued authority before/after its Pricing-owned SELECT.
It returns only that exact version and serviceCode from `pilot_tariff_version`,
without rates, merchant contracts, current-effective selection or repricing.
Historical expiry/supersession does not invalidate booked service facts; missing,
invalid or corrupt metadata fails closed instead of using a default/current tariff.
No grant, API exposure, bean, migration or runtime activation is added. The
[existing Station integration contract](../../contracts/station-inventory/README.md#additive-booked-routing-facts-for-ops-0506)
defines genuine caller composition and the separate required M2 acceptance.

### SERVICE-COMPOSE-2 — TEST road services on the Bến Nam → Đông Cảng route

The sender catalog advertises `roadOptionsEnabled: true` only when the TEST
deployment enables road booking, Pickup and `shipping.pilot.road-options-enabled`
and publishes a matching offer. The new switch defaults to off. The existing
Pickup slot GET accepts an optional `serviceCode` of `ROAD_ECO` or `ROAD_EXPRESS`.
New Pickup offers, quotes, Booking and rescheduling require server time
strictly before the slot start. Recheck at commit under the existing slot
lock. The original receipt remains recoverable. A booked assignment may
still be served during its own window. This cutoff neither changes a
committed request nor adds lead time or reduces shared capacity.

Omission preserves STANDARD. Select a new slot after a service change. The quote
POST binds the same service and slot version. Across all three services, one
physical Station window admits at most ten requests, including concurrent bookings.

On persistent TEST, one Courier shift at Bến Nam covers up to ten requests
across STANDARD, ECO and EXPRESS. The roster names the primary slot and
each additional slot ID and revision in `sharedSlots`. Omission retains
the original single-slot restriction. Station ID/version, start, end and
time zone must match. Matching times alone grant no eligibility. Assignment
retains the booked slot, verifies that service's current publication and
counts overlapping work under the existing Courier lock. Collection still
requires server time inside the booked window.

Outside the Goal 4.1 TEST opt-in, Business Drop-off may combine a published
service with the existing authorized COD amount. Pickup and COD remain mutually
exclusive in that baseline. Local Bến Nam → Chợ Mới
remains non-COD Drop-off only. Booking, tariff, current contract and Station
checks apply at their existing transaction boundaries. Existing orders retain
their original evidence. V109 remains disposable-only. Persistent TEST requires
a separately scoped forward migration, a verified backup and a restore rehearsal.

<a id="goal41-quote-design"></a>
### Goal 4.1 — Lựa chọn COD tại Quote

Trong môi trường cô lập, yêu cầu profile `test`, `shipping.pilot.environment=TEST`,
`customer.rollout=SANDBOX` và `shipping.pilot.unified-cod-enabled=true` (mặc định tắt).
Giữ các điều kiện kích hoạt COD Booking, Dispatch, Pickup, tuyến và bảng giá hiện có.
Chính sách phải có hiệu lực ở thời điểm báo giá và khi tạo đơn. Thiếu cấu hình
hoặc phiên bản không khớp thì từ chối yêu cầu COD.

| Phạm vi | POST tạo báo giá | Phiên bản chính sách |
|---|---|---|
| Personal | `/api/v1/customer/shipment-drafts/{id}/quotes` | `PERSONAL_COD_CASH_V1` |
| Merchant | `/api/v1/merchant-organizations/{organizationId}/shipment-preparations/{id}/quotes` | `BUSINESS_COD_CASH_V1` |

- Catalog trả `codMaximumVnd` theo chủ thể và `pickupCodEnabled` khi có hỗ trợ.
  Máy chủ vẫn kiểm tra lại quyền, phiên bản bản nháp, tuyến, phương thức và dịch vụ.
  Giữ cơ chế chọn STANDARD bằng cách bỏ `serviceCode`. Hai mã tùy chọn là
  `ROAD_ECO` và `ROAD_EXPRESS`. Tuyến có phân loại `LOCAL` vẫn chỉ cho Drop-off non-COD.
- Trường tùy chọn `codAmountVnd` nhận số nguyên VND theo
  [giới hạn Spec005](spec.md#goal41-quote). Bỏ trường này khi không thu hộ.
  Với Pickup, gửi cùng `pickup.slotId` và `pickup.slotVersion` hợp lệ.
  Thay dịch vụ phải chọn lại khung giờ phù hợp.
- Pricing lưu `pricing.pilot_quote.cod_selection` gồm số tiền, đồng tiền,
  phiên bản, môi trường và khoảng hiệu lực. Khi Booking, dùng đúng lựa chọn này
  trong `quote_snapshot.codSelection`, không nhận số tiền hoặc người thụ hưởng
  từ body Booking. Giữ kiểm tra idempotency và phục hồi theo biên nhận gốc.
  Không tính lại giá hay cập nhật hồi tố báo giá và vận đơn đã tạo.
