# Spec 018 — billing-ledger-fees-invoices

Đối chiếu [FIN-06](../../docs/tasks/03-nam/FIN-06.md#release-v1) và [Spec030](../030-capstone-e2e-hardening-release/spec.md#release-v1) khi nghiệm thu v1.0. Các yêu cầu dưới đây giữ mục tiêu đầy đủ và lịch sử của spec.

Alias lịch sử logical `L018`. CANONICAL_TARGET / NOT_STARTED / BLOCKED_FOR_IMPLEMENTATION. Owner accountable: `finance`; từng BC giữ DML owner riêng.

## Outcome và boundary

Ledger, billing, phí và chứng từ. Minimal balanced posting/fee/refund API trước L007; full invoice/debt/adjustment.

Workflow: Verified charge→balanced posting; duplicate callback/refund không thêm tiền; correction bằng entry mới. Ngoài scope: Không cấp quyền từ role label; không ghi dữ liệu owner khác;5 DEFER chỉ denial. CORE wave sau vẫn trong target.; downstream thuộc owner register, không duplicate mutation.

Hard minimum contracts: L005, L006. Consumer/soft: L007, L017. Hard là dependency chức năng tối thiểu đã chứng minh, không buộc cả spec upstream accepted. Soft không cho phép fake missing facts.

Trước lần sử dụng đầu, kiểm tra phần còn mở của DEC-11, DEC-12 và D-V3-04 theo từng luồng. [Decision register](../../docs/reconciliation/v3/decisions.md).

<a id="dec11-station-cash"></a>
## DEC-11 — Tiền mặt mô phỏng tại trạm

Nam duyệt ngày 18/12/2026 cho LOCAL/TEST. Chỉ áp dụng cho cước tại quầy của trạm. Người ghi nhận phải là nhân viên quầy hoặc thu ngân đang được phân công, có quyền đọc và `FREIGHT_PAYMENT_RECORD` tại đúng trạm. Finance đối chiếu nghĩa vụ của vận đơn, báo giá đã dùng và số nguyên VND thực nhận. Ghi đồng thời hai dòng bằng nhau, kèm tham chiếu quầy và trạm gốc.

| Nghiệp vụ | Nợ | Có | Số VND |
|---|---|---|---|
| Thu đủ cước | Tiền mặt tại trạm | Đối ứng cước mô phỏng | Số thực thu khớp nghĩa vụ |
| Hoàn hợp lệ theo [DEC-09](#dec09-refund) | Đối ứng cước mô phỏng | Tiền mặt tại trạm gốc | Số thực thu còn được hoàn |

Ví dụ, thu 53.000 VND và đã hoàn hợp lệ 10.000 VND thì số còn có thể hoàn là 43.000 VND. Khi hoàn, khóa và kiểm lại chứng từ gốc, các khoản đã hoàn và điều chỉnh liên quan. Người duyệt và người thực hiện hoàn phải khác nhau. Chỉ ghi khi có chứng từ thành công, giữ nguyên các chứng từ cũ. Nghĩa vụ UNPAID không tạo bút toán tiền. Khi chưa rõ kết quả phải tra cứu chứng từ gốc trước khi xử lý tiếp.

Không ghi nhận doanh thu thật. Phần ví, VNPay, COD và các bút toán chưa có quy tắc riêng nằm ngoài quyết định này.

<a id="dec09-refund"></a>
## DEC-09 và FR-F04 — Hoàn cước, điều chỉnh

Nam duyệt ngày 17/12/2026 cho LOCAL/TEST. FIN-01, FIN-05 và phần bắt buộc của FIN-06 dùng chứng từ và sổ hiện hữu. Không tự phát sinh phí hoàn hàng. Cấu hình chính sách tách khỏi lõi, giữ nguyên báo giá và biểu phí lịch sử. Phạm vi này không cấp quyền hủy, thêm phương thức thanh toán, thực thi bồi thường hoặc triển khai công nợ nâng cao.

Chỉ xét hoàn tự động khi đã hủy hợp lệ và có căn cứ xác minh hủy **trước** mốc bắt đầu dịch vụ. Pickup dùng lần lấy kiện thực tế, Drop-off dùng Station Intake thực tế, WMS dùng picking hoặc cam kết fulfillment theo chính sách áp dụng. Thiếu căn cứ hủy, thực hiện dịch vụ hoặc thanh toán thì chặn tự động. Sau mốc, khi có lỗi Carrier, giao thất bại, hoàn hàng, tranh chấp, chênh lệch hoặc chứng từ mâu thuẫn, giữ để Finance xét theo thẩm quyền.

- Với cước đã thu, hoàn 100% phần còn hoàn được. Đối chiếu từng khoản thực thu, trừ phần đã hoàn và các điều chỉnh hợp lệ ảnh hưởng số dư, kể cả khi mới thu một phần. Không dùng COD, giá trị khai báo hoặc số dư quyết toán. Không hoàn trùng hoặc vượt thực thu.
- Với `UNPAID`, không chi tiền. Chỉ giải phóng nghĩa vụ theo vòng đời đã duyệt khi đủ điều kiện. Giữ trạng thái hiện hữu, không bổ sung trạng thái vì tên gọi trong chính sách.
- Hoàn, điều chỉnh hoặc đảo bút toán phải liên kết khoản gốc, chứng từ thu và biên nhận tương ứng, lý do, actor, quyền theo tài nguyên, số tiền, thời gian và audit. Khóa và kiểm tra lại số dư cùng quyền đến commit. Không sửa chứng từ gốc. Khi mất phản hồi, tra giao dịch gốc trước retry. Chỉ bằng chứng thành công mới cho phép ghi nhận đã hoàn. Lỗi phải rollback và không sinh sự kiện thành công.

Kiểm bằng UI, HTTPS và PostgreSQL với thanh toán mô phỏng đã được phép. Bao phủ trả trước, chưa trả, trả một phần nếu hỗ trợ, ngay và sau mốc, thiếu hoặc sai biên nhận, sai quyền, vượt số dư, đồng thời, replay, rollback, phục hồi và truy vết điều chỉnh. Đối chiếu không phát sinh phí hoàn tự động và không đổi COD hoặc custody.

## Requirements và acceptance từng BC

### REQ-V3-BC-088 — Tra cứu phí và phụ phí theo Shipment

Source: BC-088/R11/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Tôn trọng snapshot giá; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-088-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Tra cứu phí và phụ phí theo Shipment; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Tôn trọng snapshot giá»; reload/API/PG assertion; TEST-V3-BC-088-FLOW.
- **AC-BC-088-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-088-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-101 — Tính phí và công nợ phải thu/phải trả

Source: BC-101/R13/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Snapshot giá + audit; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-101-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Tính phí và công nợ phải thu/phải trả; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Snapshot giá + audit»; reload/API/PG assertion; TEST-V3-BC-101-FLOW.
- **AC-BC-101-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-101-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-102 — Audit điều chỉnh tài chính

Source: BC-102/R13/M18, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không sửa lịch sử; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-102-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Audit điều chỉnh tài chính; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Không sửa lịch sử»; reload/API/PG assertion; TEST-V3-BC-102-FLOW.
- **AC-BC-102-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-102-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-103 — Refund và xử lý khiếu nại tài chính

Source: BC-103/R13/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Phải được phê duyệt; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-103-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Refund và xử lý khiếu nại tài chính; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Phải được phê duyệt»; reload/API/PG assertion; TEST-V3-BC-103-FLOW.
- **AC-BC-103-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-103-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-104 — Tích hợp cổng thanh toán/ngân hàng

Source: BC-104/R13/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không yêu cầu thanh toán thật trong demo; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-104-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Tích hợp cổng thanh toán/ngân hàng; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Không yêu cầu thanh toán thật trong demo»; reload/API/PG assertion; TEST-V3-BC-104-FLOW.
- **AC-BC-104-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-104-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-116 — Đề xuất bồi thường/hoàn tiền

Source: BC-116/R15/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không tự thực hiện settlement; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-116-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Đề xuất bồi thường/hoàn tiền; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Không tự thực hiện settlement»; reload/API/PG assertion; TEST-V3-BC-116-FLOW.
- **AC-BC-116-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-116-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-142 — Thanh toán phí vận chuyển theo phương thức hỗ trợ

Source: BC-142/R18/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Receipt, price snapshot và chống thu trùng; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: PERSONAL_OWNER. Owner `finance`.

- **AC-BC-142-SUCCESS:** Given current subject và resource đúng PERSONAL_OWNER; When Thanh toán phí vận chuyển theo phương thức hỗ trợ; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Receipt, price snapshot và chống thu trùng»; reload/API/PG assertion; TEST-V3-BC-142-FLOW.
- **AC-BC-142-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-142-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-148 — Xem/tải hóa đơn và biên nhận

Source: BC-148/R18/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Hợp lệ với hình thức thanh toán, không rò dữ liệu; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: PERSONAL_OWNER. Owner `finance`.

- **AC-BC-148-SUCCESS:** Given current subject và resource đúng PERSONAL_OWNER; When Xem/tải hóa đơn và biên nhận; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Hợp lệ với hình thức thanh toán, không rò dữ liệu»; reload/API/PG assertion; TEST-V3-BC-148-FLOW.
- **AC-BC-148-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-148-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-151 — Ghi nhận phí/thanh toán ký gửi tại quầy theo policy

Source: BC-151/R08/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không tự xác nhận thanh toán thiếu bằng chứng; sổ thu/receipt; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-151-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Ghi nhận phí/thanh toán ký gửi tại quầy theo policy; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Không tự xác nhận thanh toán thiếu bằng chứng»; reload/API/PG assertion; TEST-V3-BC-151-FLOW.
- **AC-BC-151-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-151-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-286 — Quản lý công nợ phải thu và phải trả

Source: BC-286/R13/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Ledger entries append-only; tính toán có căn cứ; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-286-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Quản lý công nợ phải thu và phải trả; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Ledger entries append-only»; reload/API/PG assertion; TEST-V3-BC-286-FLOW.
- **AC-BC-286-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-286-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-288 — Thực hiện hoàn tiền đã được phê duyệt

Source: BC-288/R13/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Idempotency, kiểm soát hai người khi cần; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-288-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Thực hiện hoàn tiền đã được phê duyệt; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Idempotency, kiểm soát hai người khi cần»; reload/API/PG assertion; TEST-V3-BC-288-FLOW.
- **AC-BC-288-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-288-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-289 — Phát hiện và từ chối thanh toán hoặc refund trùng

Source: BC-289/R13/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Idempotency key, unique reference và reconciliation; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-289-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Phát hiện và từ chối thanh toán hoặc refund trùng; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Idempotency key, unique reference và reconciliation»; reload/API/PG assertion; TEST-V3-BC-289-FLOW.
- **AC-BC-289-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-289-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-303 — Theo dõi thanh toán bồi thường/refund đã phê duyệt

Source: BC-303/R15/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không giả lập payment confirmation; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-303-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Theo dõi thanh toán bồi thường/refund đã phê duyệt; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Không giả lập payment confirmation»; reload/API/PG assertion; TEST-V3-BC-303-FLOW.
- **AC-BC-303-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-303-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-316 — Đọc ledger và lịch sử điều chỉnh tài chính

Source: BC-316/R17/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: PII redaction và scope; read-only; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-316-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Đọc ledger và lịch sử điều chỉnh tài chính; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «PII redaction và scope»; reload/API/PG assertion; TEST-V3-BC-316-FLOW.
- **AC-BC-316-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-316-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-327 — Cung cấp dữ liệu cước cho hóa đơn và đối soát

Source: BC-327/R28/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không trực tiếp sửa ledger/số dư; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-327-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Cung cấp dữ liệu cước cho hóa đơn và đối soát; Then outcome lưu/đọc đúng ledger/payment/charge/invoice/receipt, giữ guard «Không trực tiếp sửa ledger/số dư»; reload/API/PG assertion; TEST-V3-BC-327-FLOW.
- **AC-BC-327-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-327-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

## Nghĩa vụ legacy được tiếp nhận

Các ID cũ là aliases nguồn, không đổi nghĩa hoặc coi mapping bằng acceptance. Khi một yêu cầu phân bổ nhiều spec, primary mutation/data owner theo cross-module contract; consumer chứng minh phần mình.

| ID lịch sử | Nghĩa vụ giữ lại | Nguồn |
|---|---|---|
| REQ-004-01 | Khối lượng tính phí là max(real, volumetric), unit và rounding theo version; mọi input bắt buộc được validate. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/004-pricing-engine/spec.md) |
| REQ-004-02 | Giá gồm zone/service/tier/surcharge/discount với thứ tự xác định; không đoán giá khi thiếu rule. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/004-pricing-engine/spec.md) |
| REQ-004-03 | Mỗi quote lưu version, canonical input, breakdown, currency, total, issuedAt, expiresAt. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/004-pricing-engine/spec.md) |
| REQ-004-04 | Published tariff/version không update in-place; bảng giá mới tạo version mới. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/004-pricing-engine/spec.md) |
| REQ-004-05 | Cache theo key gồm tariffVersion và canonical price dimensions; Redis fail fallback DB không sai cước. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/004-pricing-engine/spec.md) |
| REQ-006-01 | Wallet available không âm dưới concurrent debit; tiền biểu diễn chính xác, ownerId từ trusted context. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/006-wallet-payments/spec.md) |
| REQ-006-02 | Ledger postings append-only, bút toán cân, balance update và ledger cùng local transaction. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/006-wallet-payments/spec.md) |
| REQ-006-03 | Payment intent có CREATED/PENDING/UNKNOWN/SUCCEEDED/FAILED và external reference; chỉ VERIFIED SUCCEEDED được credit. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/006-wallet-payments/spec.md) |
| REQ-006-04 | Callback xác minh chữ ký, amount, reference, state và replay; browser redirect không tự cấp tiền. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/006-wallet-payments/spec.md) |
| REQ-006-05 | Refund/adjustment tạo giao dịch và postings mới link original; quyền Finance và reason bắt buộc. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/006-wallet-payments/spec.md) |

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Full acceptance

Mọi assigned CORE/negative/legacy obligation và supplemental portal requirement phải có real BE/API/PG/UI-channel evidence; minimum dependencies verified; mandatory CI, traceability và Owner feature acceptance. [Portal milestone](../../docs/portal/group-ab-acceptance.md) là cross-Spec, không tự PASS khi spec này hoàn tất.


## REQ-AB-PAYMENTS-RECEIPTS

Owner target: L018; source BC-142;BC-148;BC-088;BC-151;BC-288; latest Owner portal scope, no new BC ID. UI/channel: Payments/receipts/invoices/adjustment/refund.

Required behavior: Supported freight payer/options, exact charge/surcharge/declared fee evidence; receipt vs applicable invoice distinction; authorized dispute/refund approval/reference. Exact routes/DTO/permission/schema CONFIG/DECISION_REQUIRED before code.

**AC-PAYMENTS-RECEIPTS:** Given valid current actor/resource/state; When thực hiện workflow nguồn; Then No real bank/payment execution implied; callback verified/unknown handling, duplicate refund/charge denied; personal/tenant invoice access scoped; invoice policy before issue. Negative: wrong owner/revoked/expired/illegal state → no unauthorized effect/private disclosure. Evidence: real source-owner HTTP/PG + browser/channel; TEST-AB-PAYMENTS-RECEIPTS PLANNED_NOT_EXECUTED. Dependencies: L005;L006;L007.
