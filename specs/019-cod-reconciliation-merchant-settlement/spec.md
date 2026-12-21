# Spec 019 — cod-reconciliation-merchant-settlement

Đối chiếu [FIN-05](../../docs/tasks/03-nam/FIN-05.md#release-v1) và [Spec030](../030-capstone-e2e-hardening-release/spec.md#release-v1) khi nghiệm thu v1.0. Các yêu cầu dưới đây giữ mục tiêu đầy đủ và lịch sử của spec.

Alias lịch sử logical `L019`. CANONICAL_TARGET / NOT_STARTED / BLOCKED_FOR_IMPLEMENTATION. Owner accountable: `finance`; từng BC giữ DML owner riêng.

## Outcome và boundary

Reconciliation và settlement có điều kiện. Eligibility recheck/unique closed membership/cutoff/dispute/payout evidence.

Workflow: Delivered+collected+confirmed remitted→reconcile→simulated payout; late data kỳ sau. Ngoài scope: Không cấp quyền từ role label; không ghi dữ liệu owner khác;5 DEFER chỉ denial. CORE wave sau vẫn trong target.; downstream thuộc owner register, không duplicate mutation.

Hard minimum contracts: L017, L018. Consumer/soft: none. Hard là dependency chức năng tối thiểu đã chứng minh, không buộc cả spec upstream accepted. Soft không cho phép fake missing facts.

Ngoài chính sách DEC-19 dưới đây, giữ các điều kiện D-V3-04 chưa được duyệt. [Decision register](../../docs/reconciliation/v3/decisions.md).

<a id="dec19-settlement"></a>
## DEC-19 — Đối soát và quyết toán COD

Nam duyệt ngày 17/12/2026 cho LOCAL/TEST, FIN-03 đến FIN-05 trong v1.0. Chỉ chi mô phỏng. Dùng sổ và chứng từ gốc, không mở thêm quyền, ngân hàng, tín dụng hay công nợ nâng cao.

**Chốt ngày.** Lưu thời gian có thẩm quyền theo UTC. Cấu hình múi giờ nghiệp vụ `Asia/Ho_Chi_Minh`. Kỳ D tính từ 00:00 ngày D đến trước 00:00 ngày D+1. Đúng nửa đêm thuộc kỳ sau. Không phụ thuộc múi giờ máy chủ, thiết bị hoặc DB. Mọi mốc bắt buộc phải đủ trước chốt. Khoản ghi nhận muộn hoặc chưa đủ điều kiện chuyển sang kỳ đủ điều kiện kế tiếp, giữ giờ sự kiện, giờ ghi nhận và lịch sử xử lý.

**Từng khoản phải có đủ** giao thành công và POD của toàn bộ kiện, biên nhận thu đúng đủ nghĩa vụ, nộp quỹ hợp lệ, Cashier độc lập kiểm đếm đủ và đối soát khớp. Kiểm đúng Merchant, Organization, tiền tệ, chưa quyết toán và không còn chênh lệch, tranh chấp, hold hoặc restriction chặn chi. Trạng thái vận đơn, POD riêng lẻ và khai báo của Courier không xác lập đã nộp, khớp hoặc chi.

Thiếu, thừa, nộp nhầm, sai chứng từ hoặc sai Merchant phải có hồ sơ truy vết trong báo cáo và hàng đợi ngoại lệ. Bảo toàn nghĩa vụ, không ghi thừa thành doanh thu, xóa thiếu hay tự bù trừ. Chỉ đưa lại sau xử lý hợp lệ. Không chặn các khoản độc lập nếu thiếu căn cứ hold toàn Merchant.

**Thực trả = tổng COD đủ điều kiện − khoản khấu trừ còn phải thu đã duyệt.** Tính VND nguyên chính xác. Mỗi khoản trừ phải có chứng từ hoặc nghĩa vụ hợp lệ, đúng phạm vi, được phép và duyệt, chưa trả hoặc khấu trừ, không bị tranh chấp, hủy hay đảo. Không trừ lại cước trả trước, tự tính phí hoàn hoặc thêm hoa hồng. Áp dụng [FR-F04](../018-billing-ledger-fees-invoices/spec.md#dec09-refund).

| Thực trả | Xử lý |
|---|---|
| Dương | Cho phép quy trình duyệt và chi mô phỏng khi đủ điều kiện. Hai tài khoản tác nghiệp phải đại diện hai người độc lập. Kiểm actor, quyền, tổ chức, tài nguyên và thu hồi tại thao tác, kể cả khi đổi vai trò hoặc phiên. |
| Bằng 0 | Chỉ hoàn tất đối soát khi phân bổ đúng và đủ chứng từ. Không tạo giao dịch chi 0. |
| Âm | Chặn chi, chuyển Finance xác minh. Không tự ghi nợ hay chi âm. |

Chống trùng khoản COD, khấu trừ, tạo kỳ, đóng kỳ và chi khi có cạnh tranh hoặc replay. Bảo đảm rollback và audit. Yêu cầu hoặc phê duyệt chưa phải chi thành công. Nếu chưa rõ kết quả, tra giao dịch và chứng từ gốc trước retry, không tạo khoản thay thế. Chỉ xác nhận chi thành công theo bằng chứng có thẩm quyền và state machine. Giữ bất biến snapshot kỳ đóng, dòng tiền, khoản trừ và tham chiếu. Sai sót xử lý bằng điều chỉnh hoặc đảo có liên kết ở kỳ mở tiếp theo, không hồi tố hay tự mở lại.

<a id="independent-review-e"></a>
**Lô E Business COD mới trên TEST cô lập · quyết định ngày 20/12/2026.**
Một người Finance độc lập kiểm tra hai hồ sơ của cùng tổ chức, vận đơn và kỳ.
Ghi riêng kết quả kiểm soát tranh chấp, giữ tiền và hạn chế của FIN-04 với
kết quả đối chứng số dư cước của FIN-05. Mỗi kết quả có chứng từ và phiên bản
riêng. Không dùng một kết quả thay cho kết quả kia.

Chỉ nhận lô E mới đã ràng buộc với một nguồn Finance duy nhất ngay từ
Booking. Nguồn phải bao phủ cả lệnh giữ tiền và các hạn chế liên quan,
gắn đúng tổ chức, vận đơn, nghĩa vụ và kỳ. Không áp hồi tố cho lô cũ.
Trạng thái `UNPAID` ban đầu và kết quả tìm kiếm rỗng không chứng minh
lịch sử đầy đủ hoặc số cước có thể trừ.

Nguồn Finance phải chứng minh đủ lịch sử thu, điều chỉnh, khấu trừ và tranh
chấp. Không suy ra số dư từ UNPAID hoặc truy vấn rỗng. Phải xác minh người
đối chứng khác người thu, nộp, đếm, chốt kỳ, duyệt trừ cước và chi theo
danh tính thực, kể cả khi đổi tài khoản. Chỉ người được giao đúng chứng từ
mới được duyệt toàn bộ số cước hợp lệ còn lại. Giữ khóa và kiểm tra hiệu lực
đến commit. Thiếu nguồn, thiếu người tham gia, sai phạm vi, hết hạn hoặc
thay đổi phiên bản thì dừng. Quy tắc này không cấp quyền mới.

<a id="freight-discharge"></a>
**DEC-19 · Thời điểm giảm dư nợ cước trong ca E, SOURCE/TEST ngày 19/12/2026**

Chỉ xét phần cước có chứng từ đã duyệt trong kỳ đang xem. COD phải trả
Merchant không thuộc dư nợ cước. Trước khi lập, khoản cước đủ điều kiện
còn có thể phân bổ. Từ khi lập, giữ chỗ toàn bộ khoản này đúng một lần.
Khoản giữ chỗ nằm trong dư nợ và không thể thanh toán hoặc phân bổ lần nữa.

| Chứng từ đã kiểm | Cách ghi nhận phần cước trong kỳ |
|---|---|
| Đã lập, đã duyệt với số ròng dương, đang chờ chi hoặc chi thất bại | Tiếp tục giữ chỗ. Dư nợ chưa giảm. |
| Số ròng bằng 0 và đã duyệt đủ chứng từ | Giảm dư nợ đúng khoản đã duyệt. Không tạo lệnh chi. |
| Chi thành công, có biên nhận độc lập đã commit và kết quả đã đối chiếu | Chuyển phần giữ chỗ sang đã khấu trừ và giảm dư nợ một lần. |

Số còn có thể phân bổ bằng dư nợ trừ phần đang giữ chỗ. Mất phản hồi
thì tra chứng từ gốc, không phát lệnh chi khác. Khi thiếu nguồn hoặc
không kiểm chứng được lịch sử, không hiển thị số dư suy đoán. Tải lại
chỉ đọc lại kết quả và không tạo bút toán. Giữ nguyên quyền, dữ liệu
được phép trả và các kỳ đã đóng.

Finance Portal cần danh sách đủ điều kiện, chênh lệch, chi tiết kỳ, duyệt, chi và lịch sử. Merchant Statement chỉ hiển thị trong Organization còn quyền đọc, gồm mã quyết toán, kỳ, Merchant, tổng COD, từng vận đơn, khoản trừ và tham chiếu, thực trả, trạng thái chi, lịch sử, biên nhận được phép và phần loại hoặc chờ được công bố. Không lộ dữ liệu nội bộ hay của tổ chức khác.

Nghiệm thu FIN-02 → FIN-05 trên cùng dữ liệu khi tương thích qua Web, Mobile, HTTPS và PostgreSQL. Kiểm nhiều vận đơn, nhiều Merchant, nhiều kiện, đúng nửa đêm, ghi nhận muộn, thiếu POD hoặc biên nhận, nộp một phần, thiếu/thừa, tranh chấp và hold. Kiểm ba dấu số dư, chống trừ và chi trùng, cước trả trước, đóng đồng thời, sai quyền hoặc một người tự duyệt và chi, thu hồi quyền, lỗi và mất phản hồi, kỳ đóng, rollback, reload và restart.

## Requirements và acceptance từng BC

### REQ-V3-BC-015 — Xem phí, bảng kê và settlement

Source: BC-015/R02/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Chỉ thuộc Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-015-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Xem phí, bảng kê và settlement; Then outcome lưu/đọc đúng statement/closed-period snapshot/payout evidence, giữ guard «Chỉ thuộc Merchant»; reload/API/PG assertion; TEST-V3-BC-015-FLOW.
- **AC-BC-015-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-015-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-087 — Xem bảng kê đối soát và thanh toán

Source: BC-087/R11/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không sửa sổ cái; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-087-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Xem bảng kê đối soát và thanh toán; Then outcome lưu/đọc đúng statement/closed-period snapshot/payout evidence, giữ guard «Không sửa sổ cái»; reload/API/PG assertion; TEST-V3-BC-087-FLOW.
- **AC-BC-087-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-087-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-091 — Đối chiếu/ghi nhận xác nhận bảng kê

Source: BC-091/R11/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không tự quyết toán phía Logistics; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-091-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Đối chiếu/ghi nhận xác nhận bảng kê; Then outcome lưu/đọc đúng statement/closed-period snapshot/payout evidence, giữ guard «Không tự quyết toán phía Logistics»; reload/API/PG assertion; TEST-V3-BC-091-FLOW.
- **AC-BC-091-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-091-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-099 — Tạo bảng kê và kỳ thanh toán Merchant

Source: BC-099/R13/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Có quyền phê duyệt phù hợp; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-099-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Tạo bảng kê và kỳ thanh toán Merchant; Then outcome lưu/đọc đúng statement/closed-period snapshot/payout evidence, giữ guard «Có quyền phê duyệt phù hợp»; reload/API/PG assertion; TEST-V3-BC-099-FLOW.
- **AC-BC-099-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-099-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-100 — Ghi nhận settlement đã thực hiện

Source: BC-100/R13/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không giả định đã chuyển tiền khi chưa có bằng chứng; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-100-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Ghi nhận settlement đã thực hiện; Then outcome lưu/đọc đúng statement/closed-period snapshot/payout evidence, giữ guard «Không giả định đã chuyển tiền khi chưa có bằng chứng»; reload/API/PG assertion; TEST-V3-BC-100-FLOW.
- **AC-BC-100-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-100-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-162 — Xem lịch thanh toán, hóa đơn và chứng từ COD/cước

Source: BC-162/R02/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Chỉ Merchant được sở hữu; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-162-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Xem lịch thanh toán, hóa đơn và chứng từ COD/cước; Then outcome lưu/đọc đúng statement/closed-period snapshot/payout evidence, giữ guard «Chỉ Merchant được sở hữu»; reload/API/PG assertion; TEST-V3-BC-162-FLOW.
- **AC-BC-162-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-162-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-188 — Đối soát Merchant với bảng kê hãng và công nợ phải thu/phải trả

Source: BC-188/R11/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Ledger/statement không được sửa âm thầm; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-188-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Đối soát Merchant với bảng kê hãng và công nợ phải thu/phải trả; Then outcome lưu/đọc đúng statement/closed-period snapshot/payout evidence, giữ guard «Ledger/statement không được sửa âm thầm»; reload/API/PG assertion; TEST-V3-BC-188-FLOW.
- **AC-BC-188-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-188-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-190 — Kiểm tra chuyển COD thực nhận, lịch thanh toán và tải chứng từ

Source: BC-190/R11/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không tự xác nhận hãng đã trả; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-190-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Kiểm tra chuyển COD thực nhận, lịch thanh toán và tải chứng từ; Then outcome lưu/đọc đúng statement/closed-period snapshot/payout evidence, giữ guard «Không tự xác nhận hãng đã trả»; reload/API/PG assertion; TEST-V3-BC-190-FLOW.
- **AC-BC-190-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-190-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-287 — Xác định COD đủ điều kiện trả Merchant

Source: BC-287/R13/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Theo hold, fees, disputes, policy, approvals; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-287-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Xác định COD đủ điều kiện trả Merchant; Then outcome lưu/đọc đúng statement/closed-period snapshot/payout evidence, giữ guard «Theo hold, fees, disputes, policy, approvals»; reload/API/PG assertion; TEST-V3-BC-287-FLOW.
- **AC-BC-287-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-287-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

## Nghĩa vụ legacy được tiếp nhận

Các ID cũ là aliases nguồn, không đổi nghĩa hoặc coi mapping bằng acceptance. Khi một yêu cầu phân bổ nhiều spec, primary mutation/data owner theo cross-module contract; consumer chứng minh phần mình.

| ID lịch sử | Nghĩa vụ giữ lại | Nguồn |
|---|---|---|
| REQ-006-05 | Refund/adjustment tạo giao dịch và postings mới link original; quyền Finance và reason bắt buộc. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/006-wallet-payments/spec.md) |
| REQ-011-01 | Phân biệt COLLECTED/REMITTED/RECONCILED, không coi shipper submit là xác nhận đã nộp. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/011-cod-reconciliation/spec.md) |
| REQ-011-04 | Chỉ COD delivered+collected+fully confirmed remitted+no dispute+eligible cutoff mới đóng kỳ; mỗi COD chỉ một closed period. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/011-cod-reconciliation/spec.md) |
| REQ-011-05 | Closed period/items/totals immutable; adjustment và simulated payout có source ref, quyền, idempotency. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/011-cod-reconciliation/spec.md) |

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Full acceptance

Mọi assigned CORE/negative/legacy obligation và supplemental portal requirement phải có real BE/API/PG/UI-channel evidence; minimum dependencies verified; mandatory CI, traceability và Owner feature acceptance. [Portal milestone](../../docs/portal/group-ab-acceptance.md) là cross-Spec, không tự PASS khi spec này hoàn tất.


## REQ-AB-FINANCIAL-PORTAL

Owner target: L019; source BC-015;BC-087;BC-091;BC-162;BC-188;BC-190; latest Owner portal scope, no new BC ID. UI/channel: COD statements/payout schedules/discrepancy.

Required behavior: Expected/collected/held/remitted/reconciled/settled distinct; fees/receivables/payables/payout references, statement confirmation and dispute links; invoice source018. Exact routes/DTO/permission/schema CONFIG/DECISION_REQUIRED before code.

**AC-FINANCIAL-PORTAL:** Given valid current actor/resource/state; When thực hiện workflow nguồn; Then Statement totals tie to immutable ledger/allocation/eligible closed snapshots; Merchant acknowledgment not carrier settlement; late data new adjustment; sandbox payout accurately labeled. Negative: wrong owner/revoked/expired/illegal state → no unauthorized effect/private disclosure. Evidence: real source-owner HTTP/PG + browser/channel; TEST-AB-FINANCIAL-PORTAL PLANNED_NOT_EXECUTED. Dependencies: L017;L018;L020.
