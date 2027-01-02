# Design 019 — cod-reconciliation-merchant-settlement

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

## Construction

BE: Eligibility recheck/unique closed membership/cutoff/dispute/payout evidence.

Goal 4.1 TEST exception per [ADR-0029](../../docs/architecture/decisions/ADR-0029-unified-test-cod.md).
Only an explicitly enabled TEST preview for today on 44443 or the isolated D04 fixture on 45443 (ADR-0029) returns optional `demoCutoff`
(UTC instant, exclusive). The UI displays it in Vietnam time before confirmation.
Close accepts the original snapshot digest, never a timestamp supplied by the user.
V125 binds the window and prevents overlap. Settlement reads the persisted bounds.
Authorization, review, deduction and payout separation are unchanged.

FE: Finance preview/close/approve; Merchant đối chiếu/chứng từ/dispute; source app/frontend/web, native app/frontend/shipper-mobile chỉ khi applicable.

Data: Closed snapshot bất biến; payout/adjustment mới tham chiếu gốc. Một artifact/chín domain; domain api/internal, workflow chỉ public API. Identity không phụ thuộc compile-time vòng sang Merchant; authority bridge phải được review trước code; không sửa ArchUnit để cho import nội bộ.

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Responsibility từng capability

### DES-BC-015

REQ-V3-BC-015: Xem phí, bảng kê và settlement. Backend application boundary: finance xử lý statement/closed-period snapshot/payout evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem phí, bảng kê và settlement; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource statement/closed-period snapshot/payout evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem phí, bảng kê và settlement; action «Xem phí, bảng kê và settlement» có success/deny/recovery states. Authorization: Chỉ thuộc Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-015-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-087

REQ-V3-BC-087: Xem bảng kê đối soát và thanh toán. Backend application boundary: finance xử lý statement/closed-period snapshot/payout evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem bảng kê đối soát và thanh toán; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource statement/closed-period snapshot/payout evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem bảng kê đối soát và thanh toán; action «Xem bảng kê đối soát và thanh toán» có success/deny/recovery states. Authorization: Không sửa sổ cái; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-087-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-091

REQ-V3-BC-091: Đối chiếu/ghi nhận xác nhận bảng kê. Backend application boundary: finance xử lý statement/closed-period snapshot/payout evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đối chiếu/ghi nhận xác nhận bảng kê; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource statement/closed-period snapshot/payout evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Đối chiếu/ghi nhận xác nhận bảng kê; action «Đối chiếu/ghi nhận xác nhận bảng kê» có success/deny/recovery states. Authorization: Không tự quyết toán phía Logistics; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-091-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-099

REQ-V3-BC-099: Tạo bảng kê và kỳ thanh toán Merchant. Backend application boundary: finance xử lý statement/closed-period snapshot/payout evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Tạo bảng kê và kỳ thanh toán Merchant; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource statement/closed-period snapshot/payout evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Tạo bảng kê và kỳ thanh toán Merchant; action «Tạo bảng kê và kỳ thanh toán Merchant» có success/deny/recovery states. Authorization: Có quyền phê duyệt phù hợp; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R13, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-099-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-100

REQ-V3-BC-100: Ghi nhận settlement đã thực hiện. Backend application boundary: finance xử lý statement/closed-period snapshot/payout evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Ghi nhận settlement đã thực hiện; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource statement/closed-period snapshot/payout evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Ghi nhận settlement đã thực hiện; action «Ghi nhận settlement đã thực hiện» có success/deny/recovery states. Authorization: Không giả định đã chuyển tiền khi chưa có bằng chứng; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R13, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-100-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-162

REQ-V3-BC-162: Xem lịch thanh toán, hóa đơn và chứng từ COD/cước. Backend application boundary: finance xử lý statement/closed-period snapshot/payout evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xem lịch thanh toán, hóa đơn và chứng từ COD/cước; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource statement/closed-period snapshot/payout evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Xem lịch thanh toán, hóa đơn và chứng từ COD/cước; action «Xem lịch thanh toán, hóa đơn và chứng từ COD/cước» có success/deny/recovery states. Authorization: Chỉ Merchant được sở hữu; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R02, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-162-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-188

REQ-V3-BC-188: Đối soát Merchant với bảng kê hãng và công nợ phải thu/phải trả. Backend application boundary: finance xử lý statement/closed-period snapshot/payout evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Đối soát Merchant với bảng kê hãng và công nợ phải thu/phải trả; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource statement/closed-period snapshot/payout evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Đối soát Merchant với bảng kê hãng và công nợ phải thu/phải trả; action «Đối soát Merchant với bảng kê hãng và công nợ phải thu/phải trả» có success/deny/recovery states. Authorization: Ledger/statement không được sửa âm thầm; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-188-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-190

REQ-V3-BC-190: Kiểm tra chuyển COD thực nhận, lịch thanh toán và tải chứng từ. Backend application boundary: finance xử lý statement/closed-period snapshot/payout evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Kiểm tra chuyển COD thực nhận, lịch thanh toán và tải chứng từ; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource statement/closed-period snapshot/payout evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Merchant current context — Kiểm tra chuyển COD thực nhận, lịch thanh toán và tải chứng từ; action «Kiểm tra chuyển COD thực nhận, lịch thanh toán và tải chứng từ» có success/deny/recovery states. Authorization: Không tự xác nhận hãng đã trả; permission code DECISION_REQUIRED (no runtime allowlist expansion); MERCHANT_ORG_BRANCH. Test fixtures riêng: valid R11, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-190-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

### DES-BC-287

REQ-V3-BC-287: Xác định COD đủ điều kiện trả Merchant. Backend application boundary: finance xử lý statement/closed-period snapshot/payout evidence; HTTP/machine/channel adapter gọi public API, không cross-module repository. Query lọc trước paging; command check current state tại commit.

API cần: Xác định COD đủ điều kiện trả Merchant; input validation, result tối thiểu, lỗi/conditional/recovery được duyệt trước code. Data owner: finance; resource statement/closed-period snapshot/payout evidence. DB schema/unique business key/version/transition exact cần contract review; không auto tạo bảng theo label.

UI/channel: Internal scoped channel — Xác định COD đủ điều kiện trả Merchant; action «Xác định COD đủ điều kiện trả Merchant» có success/deny/recovery states. Authorization: Theo hold, fees, disputes, policy, approvals; permission code DECISION_REQUIRED (no runtime allowlist expansion); ASSIGNMENT_STATION_HUB_REGION_CASE. Test fixtures riêng: valid R13, wrong personal/tenant, revoked scope, invalid state, duplicate/conflict/race nếu mutation, unavailable dependency; assert AC-BC-287-SUCCESS/DENY/RECOVERY và no PII leak. Consumer responsibilities giữ source owner; state change chỉ khi operation đã duyệt.

## Legacy integration

Các obligation ở spec phải có contract tests/DB assertions tương ứng; bảng ánh xạ lịch sử không tự tạo API/DDL. [Retirement](../../docs/reconciliation/v3/legacy-retirement.md).


## DES-AB-FINANCIAL-PORTAL

Trace REQ-AB-FINANCIAL-PORTAL. COD statements/payout schedules/discrepancy; BE/application: Expected/collected/held/remitted/reconciled/settled distinct; fees/receivables/payables/payout references, statement confirmation and dispute links; invoice source018. Data DML giữ domain owner theo từng BC và cross-module contract, không duplicate master/projection authority. Contract result/errors/paging/version/key/permission reviewed before implement; wire/DB names not invented. Tests assert Statement totals tie to immutable ledger/allocation/eligible closed snapshots; Merchant acknowledgment not carrier settlement; late data new adjustment; sandbox payout accurately labeled; current guard và failure/replay/recovery, no mock-only success.

## FIN-E-REVIEW-INGRESS-TEST-1 và duyệt khấu trừ cước

Owner chấp thuận SOURCE/TEST PostgreSQL cô lập ngày 22/12/2026 theo proposal
SHA-256 `112312cc11bcaa5d00247b4ff26f6ad48e9136fddf78cd33e88d14839a2950d9`.
[Contract và handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/230#issuecomment-7922108869).
Đây là ngoại lệ HTTP giới hạn đối với nguồn V98.7 đã duyệt, không mở rộng
schema, ACL, IAM, runtime window, shared target hoặc Production. Giữ DEC-19,
hai kết quả CONTROL/BALANCE riêng và thời gian bảo mật thực.

| POST JSON v1 | Đầu vào chính xác | Kết quả được công bố |
|---|---|---|
| `/api/v1/finance-operations/organizations/{organizationId}/reconciliation/review-evidence/record` | `caseId`, `caseRevision`, `evidenceId`, `evidenceVersion` | `id`, `revision` của metadata receipt |
| Cùng prefix, `/receipt` | Cùng bốn reference và khóa gốc | Chỉ biên nhận gốc; không append |
| `/api/v1/finance-operations/freight/{obligationId}/approve` | `reviewId`, `reviewRevision` | `id`, `revision`, `approvedVnd` dạng chuỗi VND nguyên |
| Cùng prefix Freight, `/receipt` | Cùng hai reference và khóa gốc | Chỉ biên nhận phê duyệt gốc; không duyệt lại |

Hai đường Freight thuộc nhóm D đã duyệt ngày 18/12, không phải authority mới
của proposal metadata. Chỉ duyệt **toàn bộ cước còn lại hợp lệ**, không nhận
số tiền hoặc tỷ lệ từ client, không thay bằng chứng số dư bằng UNPAID. Duyệt
cước không thu tiền, không payout hoặc giảm dư nợ; FIN-06 vẫn dùng successful
committed payout receipt, hoặc approved net-zero settlement theo quyết định đã duyệt.

Các đường trên mặc định tắt: `finance.reconciliation.review-evidence.enabled`
và `finance.freight.deduction-approval.enabled`. Chỉ TEST/SANDBOX, HTTPS,
current FINANCE session, CSRF, `Cache-Control: no-store`, không query hoặc log
request body/khóa. Cả ghi và tra biên nhận cần `Idempotency-Key` gốc. Request
thừa field, UUID/phiên bản sai hoặc body chứa flags, số dư, actor đều bị từ chối.

Metadata dùng `CodCaseAccess.COD_CONTROL_RECORD`, quyền đọc hiện hành và finite
duty đúng Organization/case/revision/operation/key. CONFIRM và RECEIPT có issuer
riêng đã được giao trước; HTTP không sinh duty. Finance source nội bộ cung cấp
hai hồ sơ đã được cùng người đối chứng độc lập kiểm tra, provenance/history đầy đủ,
gắn nguồn fresh Booking và genuine FIN-02/03 của chính lô E. Không tự suy CLEAR
hoặc số dư bằng 0 từ kết quả rỗng. `/receipt` không được tạo metadata khi thiếu khóa.

Freight dùng `FreightAdjustmentAccess` hiện hữu. Binding Organization, Shipment,
obligation, action và key do finite server assignment cung cấp, không lấy Organization
hoặc Shipment từ body. Người duyệt còn quyền READ/APPROVE và đúng tài liệu đến commit;
Finance tái kiểm kỳ hợp lệ, hai hồ sơ đã commit, hold/dispute, toàn bộ cước chưa thu,
chưa khấu trừ và chống dùng trùng. Sai nội dung với khóa gốc trả conflict, không ghi thêm.

Các HTTP adapters gọi public Finance ports; nguồn và writer ở owning Finance,
cùng connection/transaction/locks và kiểm quyền đến commit. Không tạo evidence,
approval engine hoặc bảng sao chép. Missing source fail closed. Source/TEST và
HTTP contract tests không thay genuine Browser/Android/HTTPS/PG E, required CI,
protected merge hoặc post-merge verification.

Web dùng phiên Finance hiện hành trong màn hình Đối soát COD, không tạo session
hoặc duty khác. Ba thao tác metadata, kiểm soát V97.1 và duyệt cước tách riêng;
chỉ hiển thị khi TEST flag tương ứng được chọn. Mã thao tác là original key đã
được phân công trước, không sinh key mới rồi tự cấp duty từ request. Khi mất phản hồi,
giữ đúng body/key trong bộ nhớ của đúng account và chỉ tra biên nhận; có thể nhập
lại reference/key gốc để lookup sau reload, không lưu vào URL/localStorage hoặc log.
`reviewRevision` của Freight là phiên bản hồ sơ nguồn BALANCE đã đối chứng,
khác revision của chuỗi metadata COVERAGE/CONTROL/BALANCE. Finance phải đối chiếu
đúng `source_version`, không tự thay bằng một phiên bản khác.

Trong fixture E, FreshCodReviewCoverage.installReviewedWorkflow nhận các reference
TEST có kiểu ReviewedSources và phân công hữu hạn đã được owner thiết lập;
không tạo hồ sơ, quyền hoặc kết quả đối chứng từ HTTP. Giữ provenance riêng của
restriction/dispute, payment/adjustment và deduction; CONTROL cấp Shipment và
Organization cùng BALANCE là các kết quả được xác minh riêng. Thiếu nguồn hoặc
FIN-02/03 chưa commit phải chặn ghi metadata.

committedRemittance chỉ trả observation của đúng original cohort, gồm receipt,
actor/site bindings, số đã thu và **cước gốc đã đặt**; không chứng minh số đã trả
hoặc cước còn lại. Finance continuation chạy sau cleanup FIN-03, trước khi
original Native handle và Workforce scope đóng, trong cùng deadline/DataSource.
Bundle Web build trước clock được gắn đúng Station và Organization ở owning TEST
host; binding hiển thị không cấp quyền, server vẫn kiểm từng request.

Trong E TEST opt-in, clock basis được owner khởi tạo sau original Booking commit,
gắn đúng Organization/Shipment/obligation và deadline thực đã chốt. Continuation
giữ basis gốc; chỉ advance một lần sau khi đối chiếu committed FIN-03 và quan sát
close-before-cutoff bị từ chối. Guard V98.9 kiểm hai POD, thu/nộp/đếm/đóng ca,
thu hồi quyền và cùng real_end; helper không tự advance, renew hoặc sửa timestamp.
Missing, foreign hoặc expired basis phải chặn; thời gian bảo mật luôn là giờ thực.

## FIN-04 và FIN-05 cho người nhận COD trong TEST

`shipping.pilot.unified-cod-enabled=true` chỉ dùng với các profile
`customer,identity,postgres,test`, `customer.rollout=SANDBOX`, môi trường
`shipping.pilot.environment` và `identity.finance-charges.environment` cùng là
`TEST`. Bật `identity.finance-charges.enabled` và
`shipping.pilot.cod-review-coverage-enabled` cho cùng cohort từ lúc Booking.
Từng thao tác còn cần cờ `.enabled` của chính route đó trong
`finance.reconciliation`, `finance.freight.deduction-approval` hoặc
`finance.settlement`. Web HTTPS dùng `VITE_UNIFIED_COD=TEST`,
`VITE_RECONCILIATION_READ=TEST` và các cờ màn hình tương ứng.

Dưới `/api/v1/finance-operations`, dùng `organizations/{id}` cho MERCHANT,
`beneficiaries/{id}` cho PERSONAL. Giá trị `id` là khóa `finance.cod_beneficiary`,
bằng mã tổ chức với MERCHANT và khác mã tài khoản với PERSONAL.
Cước dùng `freight/{id}` của nghĩa vụ cước. Identity xác nhận phân công, Finance
kiểm loại người nhận và đối chiếu nghĩa vụ, vận đơn cùng báo giá gốc.
Phiên FINANCE hợp lệ vẫn bắt buộc.

### Tệp do người có thẩm quyền cấp

Gắn chỉ đọc hai tệp JSON bên ngoài ứng dụng bằng đường dẫn tuyệt đối.
Mọi trường dưới đây đều bắt buộc, kể cả trường nhận null. ID là UUID, thời
điểm là ISO 8601 UTC, ngày nghiệp vụ là YYYY-MM-DD tại Asia/Ho_Chi_Minh.
Không lưu hồ sơ thật vào Git. Không suy ra đã cấp quyền từ cờ chạy, không tự
tạo chứng từ từ số dư dự kiến. Thiếu hồ sơ, trùng đích, hết hạn hoặc thay đổi
nội dung trong giao dịch đều chặn thao tác liên quan.

- `finance.unified.assignment-file` (tối đa 1 MiB) chứa một object gồm
  `database` (đúng tên DB TEST), `realm` (realm nhân sự TEST), `people`
  (object ánh xạ ID tài khoản sang ID người, cả tài khoản phụ và mọi người
  tham gia) và `duties` (mảng phân công). Mỗi phân công có
  `assignment, version, actor, kind, beneficiary, action, key, caseId, caseRevision,
  shipment, freight, from, until, permissions, revoked`. Version dương, actor
  là tài khoản, kind là PERSONAL hoặc MERCHANT, beneficiary là id nêu trên,
  khoảng hiệu lực từ from đến trước until, revoked là boolean.
- `permissions` là mảng. READ cần COD_RECONCILIATION_READ. CLOSE cần thêm
  COD_RECONCILIATION_CLOSE. REVIEW_RECORD, REVIEW_RECEIPT, CONTROL_RECORD
  và CONTROL_RECEIPT cần quyền READ và COD_CONTROL_RECORD. RESOLVE và
  RESOLUTION_RECEIPT cần quyền READ và COD_DISCREPANCY_RESOLVE.
  SETTLEMENT cần COD_SETTLEMENT_READ. SETTLEMENT_PREPARE, SETTLEMENT_APPROVE
  và SETTLEMENT_PAYOUT cần quyền đọc này và lần lượt COD_SETTLEMENT_PREPARE,
  COD_SETTLEMENT_APPROVE, COD_PAYOUT_EXECUTE. FREIGHT_RECEIPT cần
  FREIGHT_ADJUSTMENT_READ. FREIGHT_APPROVE cần thêm FREIGHT_ADJUSTMENT_APPROVE.
- Với READ và SETTLEMENT, key là null. Với lệnh ghi dùng khóa thao tác riêng.
  Khôi phục hồ sơ hoặc cước cần phân công RECEIPT cho đúng khóa gốc.
  REVIEW, CONTROL và giải quyết chênh lệch cần caseId và caseRevision dương.
  Các thao tác khác dùng null và 0. Riêng FREIGHT cần shipment và freight,
  các thao tác khác dùng null cho cả hai.
- `finance.unified.review-file` (tối đa 2 MiB) là mảng hồ sơ. Mỗi hồ sơ gồm
  `scope, caseId, caseRevision, day, until, roles, collection, remittance,
  countReceipt, shift, freight, restrictionsAndDisputes, paymentsAndAdjustments,
  deductions, beneficiaryDocument, beneficiaryControls, beneficiaryPrior,
  controlDocument, controls, controlPrior, balanceDocument, balance, coveragePrior`.
  `scope` gồm `organization, shipment, obligation` tương ứng id người nhận,
  vận đơn và nghĩa vụ COD. Năm ID sau roles phải khớp lần thu, phiếu nộp,
  biên nhận đếm, ca đã đóng và nghĩa vụ cước đã ghi trong PostgreSQL.
  Khi chưa đủ chứng từ thu và nộp, không ghi metadata cho nghĩa vụ đó.
  Nếu kỳ có nghĩa vụ còn thiếu CONTROL, xem trước và chốt kỳ đều bị chặn.
  Không loại vận đơn đang chờ để chốt các dòng còn lại.
- `roles` gồm `organization, controlReviewer, balanceReviewer, collector,
  submitter, cashier, closer, deductionApprover, payer, assignmentId, version`.
  Hai reviewer là cùng tài khoản độc lập. Các vai trò dùng ID tài khoản,
  assignmentId và version thuộc phân công SETTLEMENT_PAYOUT của payer.
- Ba chứng từ đối chiếu nguồn và từng trường có đuôi Document dùng
  `{id, version, digest}` riêng. Digest là SHA-256 chữ thường của chứng từ
  đã thẩm định. Tệp là xác nhận của người cấp về nguồn và nội dung đối chiếu.
  Ứng dụng kiểm tra liên kết và tính nhất quán với sổ, không tự xác thực
  chữ ký của tài liệu gốc bên ngoài. Mỗi bộ kiểm soát dùng
  `{disputed, held, restricted}` kiểu boolean. Nếu bất kỳ cờ nào bật, cả
  balanceDocument và balance đều null. Nếu đủ điều kiện, balance gồm
  `charge, paid, deducted` bằng VND lấy từ nguồn đã thẩm định.
  beneficiaryPrior và controlPrior là số phiên bản kiểm soát liền trước
  (0 khi chưa có). coveragePrior là phiên bản trước CONTROL (1 lúc đầu).

Ghi REVIEW cho controlDocument trước. Dùng CONTROL xác nhận beneficiaryDocument
ở cấp người nhận, rồi controlDocument cho từng nghĩa vụ. Ghi REVIEW cho
balanceDocument khi đủ điều kiện. Dùng đúng biên nhận BALANCE khi duyệt cước
của dòng MATCHED đã chốt. Việc lập, duyệt và chi mô phỏng dùng từng phân công
riêng. Tra cứu lịch sử hoặc biên nhận không phát lệnh chi. Giao dịch chi mô
phỏng ghi ý định, biên nhận mô phỏng và kết quả lần lượt qua các giao dịch
đã kiểm quyền, không kết nối dịch vụ thanh toán.
