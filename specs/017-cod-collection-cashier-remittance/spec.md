# Spec 017 — cod-collection-cashier-remittance

Alias lịch sử logical `L017`. CANONICAL_TARGET / NOT_STARTED / BLOCKED_FOR_IMPLEMENTATION. Owner accountable: `finance`; từng BC giữ DML owner riêng.

## Outcome và boundary

COD collection và Cashier remittance. Collection contract trước L015; remittance/allocation/shift/variance.

Workflow: Collected→submitted→Cashier kiểm nhận; shortage giữ nghĩa vụ; courier không tự confirm. Ngoài scope: Không cấp quyền từ role label; không ghi dữ liệu owner khác;5 DEFER chỉ denial. CORE wave sau vẫn trong target.; downstream thuộc owner register, không duplicate mutation.

Hard minimum contracts: L011, L018. Consumer/soft: L015. Hard là dependency chức năng tối thiểu đã chứng minh, không buộc cả spec upstream accepted. Soft không cho phép fake missing facts.

Áp dụng [DEC-19 LOCAL/TEST](../019-cod-reconciliation-merchant-settlement/spec.md#dec19-settlement) cho nộp quỹ và chênh lệch. Giữ các điều kiện D-V3-04 còn lại. [Decision register](../../docs/reconciliation/v3/decisions.md).

### Thu hộ Business bằng tiền mặt mô phỏng

Quyết định của Nam ngày 16/12/2026 cho BC-075 và BC-225, chỉ LOCAL/TEST. Mỗi vận đơn Business COD được thu **đúng một lần, đủ số VND** theo nghĩa vụ Finance và phiên bản chính sách hiện hành. Giữ nguyên cước vận chuyển, giá trị khai báo và các vận đơn non-COD.

- Chỉ áp dụng cho Business Drop-off mới. Merchant phải có đủ quyền trên đúng tổ chức và Facility để lập đơn, báo giá, đặt đơn và xem tài chính. Merchant khai số VND nguyên dương từ 1 đến **10.000.000 đồng mỗi vận đơn**. Máy chủ kiểm hạn mức theo phiên bản, chốt số tiền tại Quote, kiểm lại quyền và phiên bản khi Booking. Muốn đổi số tiền phải báo giá lại. Không chuyển đơn cũ hoặc Pickup thành đơn COD.
- Quyết định trước xuất giao ngày 16/12/2026, SOURCE/TEST LOCAL/TEST. Chỉ đưa vận đơn Business Drop-off COD vào Delivery Pool khi tất cả kiện gốc đã đủ điều kiện giao tại cùng một trạm cuối. Kiểm toàn bộ tập, kể cả khi phân trang chỉ trả một phần. Phải dùng một phân công và một lần xuất cho toàn bộ vận đơn. Tại mỗi bước, kiểm lại từng kiện, quyền, nguồn V69/V71, chính sách COD hiện hành và nghĩa vụ chưa thu. Thiếu kiện, khác trạm, bị chặn hay chưa xác minh được thì loại cả vận đơn. Giữ nguyên luồng non-COD và các điều kiện giao khác. Không cho phép tách lô vì các kiện nằm ở những trang kết quả khác nhau.
- Trong cùng lần giao, đúng Courier phải giữ và giao đủ các kiện của vận đơn. Đối chiếu danh sách gốc từ Booking với các kiện đã xuất giao và từng POD đã được chấp nhận. Mỗi kiện cần một POD riêng. Nếu thiếu kiện, chặn hoàn tất và chuyển sang xử lý ngoại lệ. Không thu một phần, tự tạo lần giao khác hoặc tự đổi custody.
- Courier xem số phải thu ở chế độ chỉ đọc và xác nhận rõ số tiền mặt mô phỏng đã nhận. Chặn nếu chưa xác nhận hoặc sai số tiền, tiền tệ, phân công, lần giao hay bằng chứng. POD và thao tác xác nhận giao không chứng minh đã thu.
- Máy chủ ghi biên nhận thu riêng gồm nghĩa vụ, vận đơn, Courier, phân công và phiên bản, lần giao, các cặp kiện/POD, số tiền, phương thức, thời điểm UTC và phiên bản chính sách. Cùng giao dịch với nghĩa vụ Courier, hoàn tất giao và audit. Khi mất phản hồi, kiểm quyền hiện tại và đọc lại biên nhận theo khóa gốc. Cùng khóa khác nội dung phải báo xung đột. Khóa mới không cho phép thu lần nữa.
- Biên nhận chỉ chứng minh đã thu. Áp dụng [DEC-19 đã duyệt ngày 17/12](https://github.com/phamquoainam/logistics-capstone-project/pull/228) riêng cho đối soát, tranh chấp và chi trả. Không cấp quyền DB, IAM, mở phiên hoặc thanh toán thật.

<a id="fin03-cashier-shift"></a>
### Ca thu ngân và điểm nộp COD

Nam duyệt nghiệp vụ FIN-03, BC-281/284 ngày 17/12/2026 cho LOCAL/TEST. Finance quản lý ca theo phiên bản. Mỗi phiên bản ghi đúng một Station, một Cashier phụ trách, phiên bản phân công, thời điểm bắt đầu và kết thúc, trạng thái, phạm vi và lịch sử kiểm toán. Nhiều Courier đủ điều kiện có thể nộp trong cùng ca. Không suy ra nơi nộp từ nơi xuất giao hoặc lịch sử di chuyển.

- Dùng giờ máy chủ UTC. Hiển thị theo múi giờ cấu hình Asia/Ho_Chi_Minh. Chỉ lập và xác nhận khi ca đang mở, từ thời điểm bắt đầu đến **trước** thời điểm kết thúc. Thay phân công phải tăng phiên bản, chặn trách nhiệm chồng lấn và bảo toàn lịch sử. Hết giờ không tự đóng sổ. Ca độc lập với kỳ đối soát [DEC-19](../019-cod-reconciliation-merchant-settlement/spec.md#dec19-settlement).
- Kiểm người nộp, người nhận, trạm, quyền, hạn, ca, phiên bản, quyền sở hữu và số dư từng khoản bằng nguồn hiện hành đến commit. Chỉ Courier được phép tại điểm đó mới nộp các khoản mình giữ. Cashier phải đúng người được giao và khác người nộp. Giữ riêng số phải nộp, số khai, số đếm, số được chấp nhận, còn thiếu và thừa trên từng dòng. Khóa cùng nguồn khi nộp, xác nhận và đóng ca. Không phân bổ trùng trong hoặc giữa các ca.
- Đóng ca phải chốt danh sách khoản đã nhận, còn chờ, số dự kiến, thực đếm, nghĩa vụ chưa xong, chênh lệch mở và khoản cần bàn giao. Lưu phiên bản phân công, chứng từ và ảnh chụp sổ bất biến. Sau đóng chỉ đọc lịch sử và tra biên nhận theo quyền. Không xác nhận hồi tố, không tự chuyển cho người kế nhiệm.
- Quyết định LOCAL/TEST ngày 18/12/2026 cho khoản chưa đếm khi đóng ca. Courier đã nộp đề nghị và Cashier được phân công xác nhận độc lập từng khoản thu. Chỉ ghi người giữ khi cả hai cùng xác nhận Courier hoặc cùng xác nhận Cashier. Hai khai báo khác nhau hoặc cùng chưa rõ cho kết quả `UNKNOWN` và phải đối chiếu. Thiếu một xác nhận hợp lệ thì chặn đóng ca. Không tự ghi nhận tiền, giảm nghĩa vụ hoặc chuyển ca.
- Phân biệt tiền Courier còn giữ, tiền Cashier đã cầm nhưng chưa xác nhận và khoản chưa rõ người giữ. Khi mất phản hồi phải tra khóa gốc theo đúng nội dung trước khi thử lại. Không yêu cầu nộp lại khi chưa rõ kết quả. Chỉ chuyển khoản chưa xác nhận sau đối chiếu lại và có căn cứ bàn giao sang ca hợp lệ. Không tự ghi RECONCILED hoặc SETTLED.
- Mobile cho Courier xem ca, Station, các khoản, tổng, trạng thái, chênh lệch và lịch sử biên nhận trong phạm vi. Finance Web cho Cashier xem ca, danh sách, chi tiết, kiểm đếm, xác nhận, chênh lệch, lịch sử và tổng kết. Cả hai phải xử lý tải, rỗng, lỗi, thử lại an toàn, hết ca và mất quyền.
- Nghiệm thu M5.3-02 trên cùng lô qua Mobile, Web, HTTPS và PostgreSQL. Kiểm nhiều Courier, nhiều khoản, sai trạm hoặc actor, tự xác nhận, ca thiếu, biên thời gian, đổi phân công, thu hồi quyền, thiếu/thừa, trùng, đóng ca cạnh tranh xác nhận, rollback, tra lệnh qua ca, bàn giao còn chờ và nguồn FIN-04. Không kích hoạt từ quyết định nghiệp vụ này.

<a id="fin03-station-assignment"></a>
### Chỉ định người phụ trách và mở ca

Nam duyệt nghiệp vụ BC-281/284 ngày 17/12/2026 trong LOCAL/TEST.
Đối chiếu [R19, R23 và R24](../../docs/portal/role-scenarios.md).
Vai trò mô tả trách nhiệm. Mỗi thao tác vẫn cần quyền hiện hành trên đúng tài nguyên.

1. Trên Carrier Operations, Station Manager (R19) chỉ định Cashier (R23)
   tại đúng trạm còn hoạt động và đủ năng lực. Kiểm quyền quản lý, danh tính,
   membership, năng lực và quyền của Cashier tại trạm cùng mọi trách nhiệm
   chồng lấn. Không tự cấp quyền. Đối chiếu danh tính gốc xuyên phiên và vai trò.
   Người đã phân ca không được tự nhận ca, kiểm đếm hoặc xác nhận tiền của ca đó.
2. Chỉ định không mở ca. Trên Carrier Business & Finance, đúng Cashier được chỉ
   định còn quyền phải chủ động mở ca trong khoảng hiệu lực. Chặn nộp và đếm
   trước khi mở. Đóng ca không xác nhận tiền. R24 giám sát, đối soát, xử lý
   chênh lệch và quyết toán theo quyền riêng, không duyệt từng phân công.
3. Chỉ thay Cashier nếu chưa có bất kỳ khoản nộp **hoặc** hoạt động nhận tiền
   nào. Không chỉ đếm đề nghị đang chờ. Thiếu căn cứ thì chặn. Khóa cùng ca
   với lệnh nộp, đối chiếu phiên bản, ghi người đổi, lý do, thời điểm và lịch sử
   bất biến. Cashier cũ mất quyền tác nghiệp ngay khi đổi. Cashier mới phải mở
   ca bằng thao tác riêng. Không tự chuyển tiền hoặc trách nhiệm khi thu hồi quyền.
4. Khi đã phát sinh hoạt động, phải đối chiếu, đóng ca hoặc xử lý ngoại lệ và
   bàn giao có chứng từ theo chính sách. Kiểm quyền và nguồn đến commit, bảo đảm
   nguyên tử, chỉ trả lại chứng từ đúng khóa và nội dung gốc sau khi kiểm lại quyền.

Nam duyệt **FIN03-SHIFT-ISOLATED-2** theo [Finance](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7801840084)
và [Identity](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7802061541)
cho SOURCE/TEST cô lập. Chỉ thử danh tính gốc và membership có phiên bản bằng
nguồn tổng hợp bên Identity. Thiếu liên kết, sai trạm, hết hạn hoặc thu hồi thì chặn.
Không dùng quyền đọc, đếm, đóng ca hoặc quản trị chung để phân ca. Không suy ra
ca đã mở từ một dòng chưa đóng. Chưa cấp grant, bật API hoặc tích hợp vào runtime chung.

<a id="fin03-workforce"></a>
### Quyền nộp và kiểm đếm tại Station

Nam duyệt [FIN03-WORKFORCE-ISOLATED-1](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7798478812) ngày 17/12/2026 cho SOURCE/TEST cô lập theo [đề xuất của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/229#issuecomment-7798299987). Quyền hữu hạn tại đúng Station. Chưa kích hoạt trên môi trường chung.

| Thao tác | Điều kiện bắt buộc |
|---|---|
| Courier xem khoản của mình, tra đề nghị gốc | Phiên COURIER, `SITE_READ` và `COD_REMITTANCE_READ` |
| Courier [chọn ca và khoản](design.md#fin03-courier-selection-http), [kiểm tra và nộp mới](design.md#fin03-courier-submission-http) | Toàn bộ điều kiện đọc, thêm `COD_REMITTANCE_SUBMIT` và ca mở trước khi trả khoản. Gửi trùng qua POST nộp vẫn cần quyền nộp. Tra lịch sử riêng chỉ cần quyền đọc. |
| Cashier xem [sổ ca đang mở](design.md#fin03-cashier-journal-http) hoặc tra chứng từ được giao | Phiên FINANCE và CSRF theo V57, đúng phân công và phiên bản, `COD_CASHIER_READ` |
| [Station Manager xem lịch sử, chỉ định hoặc thay Cashier](design.md#fin03-manager-assignments) | Phiên OPS, `SITE_READ` và `COD_CASHIER_ASSIGN` hữu hạn tại đúng Station, kiểm điều kiện của người nhận ca |
| Cashier [mở ca](design.md#fin03-cashier-opening-http) | Phiên FINANCE, đúng ca và trạm, đồng thời có `COD_CASHIER_READ`, `COD_CASHIER_COUNT` và `COD_CASHIER_CLOSE` |
| Cashier [kiểm đếm](design.md#fin03-cashier-count-http) | Toàn bộ điều kiện đọc, thêm `COD_CASHIER_COUNT`, tách nhiệm vụ và ca mở. Tra biên nhận gốc chỉ cần quyền đọc hiện hành của chính Cashier tại trạm. |
| [Cashier đóng ca](design.md#fin03-cashier-closing-http) | Toàn bộ điều kiện đọc, thêm `COD_CASHIER_CLOSE` và ca mở |

Hai quyền ghi của Cashier độc lập. `COD_COLLECTION_CONFIRM` không cấp quyền nộp. `FINANCE_CHARGES_READ` không xác minh trạm hoặc ca. Sau đóng ca chỉ tra lịch sử với quyền đọc hiện hành, đúng người, khóa và nội dung gốc.

### Cashier kiểm tiền theo từng khoản thu

<a id="fin03-simulated-vnd-1"></a>
**Mệnh giá đã duyệt ngày 17/12/2026.** Trong LOCAL/TEST, máy chủ chọn phiên bản `SIMULATED_VND_1` cho tiền mặt mô phỏng. Mỗi khoản ghi số tờ theo các mệnh giá 1.000, 2.000, 5.000, 10.000, 20.000, 50.000, 100.000, 200.000 và 500.000 VND. Đơn vị mô phỏng 1 VND chỉ biểu diễn phần lẻ từ 0 đến 999 VND của từng khoản. Ví dụ 91.001 VND có thể gồm một tờ 50.000, hai tờ 20.000, một tờ 1.000 và một đơn vị lẻ. Không làm tròn, gộp lẻ giữa các khoản hoặc cho máy khách tự chọn chính sách. Thiếu phiên bản hợp lệ thì chặn xác nhận.

Quyết định của Nam ngày 16/12/2026, Business COD LOCAL/TEST. Courier kê khai nộp. Cashier có thẩm quyền và khác người kê khai xác nhận số thực đếm theo từng khoản đã thu đủ. Trừ phần đã ghi nhận hợp lệ trước đó đúng một lần khi xác định số còn phải nộp.

- Số thực đếm khớp số còn phải nộp là điều kiện về số tiền. Chỉ chuyển REMITTED sau khi xác nhận hợp lệ và đã phân bổ đủ.
- Nếu thiếu hoặc thừa, giữ số thực nhận, mở hồ sơ DISCREPANCY, lưu lịch sử và chứng từ. Phần thiếu vẫn là nghĩa vụ Courier. Phần thừa để riêng chờ xử lý, không tự bù sang khoản khác. Hai khoản lệch ngược chiều phải được xử lý riêng dù tổng phiếu khớp.
- Ví dụ khoản thu 125.000 đồng, đếm 100.000 đồng, còn thiếu 25.000 đồng. Nếu khoản khác 50.000 đồng đếm thành 75.000 đồng, vẫn mở chênh lệch cho từng khoản. Không tự sửa biên nhận cũ, quyết toán hoặc chi trả.

## Requirements và acceptance từng BC

### REQ-V3-BC-014 — Xem COD thuộc Merchant

Source: BC-014/R02/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Chỉ đọc theo quyền; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-014-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Xem COD thuộc Merchant; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Chỉ đọc theo quyền»; reload/API/PG assertion; TEST-V3-BC-014-FLOW.
- **AC-BC-014-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-014-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-028 — Xem COD của đơn được giao phụ trách

Source: BC-028/R03/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không sửa COD đã chốt; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-028-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Xem COD của đơn được giao phụ trách; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không sửa COD đã chốt»; reload/API/PG assertion; TEST-V3-BC-028-FLOW.
- **AC-BC-028-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-028-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-040 — Thực hiện điều chỉnh COD/settlement

Source: BC-040/R04/M12, DEFER; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không mặc định được phép; cần workflow tài chính riêng; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-040-SUCCESS:** Given actor chỉ có authority nguồn; When gọi trực tiếp hành vi Thực hiện điều chỉnh COD/settlement; Then server deny, không đổi dữ liệu nghiệp vụ/không lộ private data; TEST-V3-BC-040-DENY.
- **AC-BC-040-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-040-RECOVERY:** Deny lặp vẫn không tạo positive effect; kiểm tra DB trước/sau và không có UI action cấp quyền.

### REQ-V3-BC-046 — Sửa/duyệt COD

Source: BC-046/R05/M12, DEFER; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Ngoài quyền Identity; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-046-SUCCESS:** Given actor chỉ có authority nguồn; When gọi trực tiếp hành vi Sửa/duyệt COD; Then server deny, không đổi dữ liệu nghiệp vụ/không lộ private data; TEST-V3-BC-046-DENY.
- **AC-BC-046-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-046-RECOVERY:** Deny lặp vẫn không tạo positive effect; kiểm tra DB trước/sau và không có UI action cấp quyền.

### REQ-V3-BC-075 — Ghi nhận khoản COD đã thu

Source: BC-075/R09/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Đúng số tiền đã chốt; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-075-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Ghi nhận khoản COD đã thu; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Đúng số tiền đã chốt»; reload/API/PG assertion; TEST-V3-BC-075-FLOW.
- **AC-BC-075-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-075-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-076 — Yêu cầu nộp COD cho quỹ

Source: BC-076/R09/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không tự xác nhận quỹ đã nhận; [FIN03-WORKFORCE-ISOLATED-1](#fin03-workforce) chỉ SOURCE/TEST cô lập. Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-076-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Yêu cầu nộp COD cho quỹ; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không tự xác nhận quỹ đã nhận»; reload/API/PG assertion; TEST-V3-BC-076-FLOW.
- **AC-BC-076-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-076-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-082 — Thanh toán COD đã xác nhận

Source: BC-082/R10/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không thay đổi cod_amount; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: PUBLIC_REDACTED. Owner `finance`.

- **AC-BC-082-SUCCESS:** Given current subject và resource đúng PUBLIC_REDACTED; When Thanh toán COD đã xác nhận; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không thay đổi cod_amount»; reload/API/PG assertion; TEST-V3-BC-082-FLOW.
- **AC-BC-082-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-082-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-086 — Xem COD dự kiến/đã thu/đang giữ/đã trả

Source: BC-086/R11/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Merchant isolation; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-086-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Xem COD dự kiến/đã thu/đang giữ/đã trả; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Merchant isolation»; reload/API/PG assertion; TEST-V3-BC-086-FLOW.
- **AC-BC-086-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-086-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-092 — Tiếp nhận tiền mặt COD Courier nộp

Source: BC-092/R12/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Hai phía, amount và timestamp; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-092-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Tiếp nhận tiền mặt COD Courier nộp; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Hai phía, amount và timestamp»; reload/API/PG assertion; TEST-V3-BC-092-FLOW.
- **AC-BC-092-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-092-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-093 — Xác nhận nộp và ghi thiếu/thừa

Source: BC-093/R12/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không âm thầm sửa tiền; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-093-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Xác nhận nộp và ghi thiếu/thừa; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không âm thầm sửa tiền»; reload/API/PG assertion; TEST-V3-BC-093-FLOW.
- **AC-BC-093-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-093-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-094 — Quản lý đối chiếu nộp COD theo ca

Source: BC-094/R12/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không tự settle Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-094-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Quản lý đối chiếu nộp COD theo ca; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không tự settle Merchant»; reload/API/PG assertion; TEST-V3-BC-094-FLOW.
- **AC-BC-094-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-094-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-095 — Ghi audit tiền nộp và điều chỉnh

Source: BC-095/R12/M18, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không xóa receipt; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-095-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Ghi audit tiền nộp và điều chỉnh; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không xóa receipt»; reload/API/PG assertion; TEST-V3-BC-095-FLOW.
- **AC-BC-095-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-095-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-096 — Kiểm kê két quỹ/đóng ca nâng cao

Source: BC-096/R12/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Có đối chiếu kế toán; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-096-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Kiểm kê két quỹ/đóng ca nâng cao; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Có đối chiếu kế toán»; reload/API/PG assertion; TEST-V3-BC-096-FLOW.
- **AC-BC-096-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-096-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-097 — Đối soát Courier thu và nộp COD

Source: BC-097/R13/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Phải khớp custody tiền và shipment; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-097-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Đối soát Courier thu và nộp COD; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Phải khớp custody tiền và shipment»; reload/API/PG assertion; TEST-V3-BC-097-FLOW.
- **AC-BC-097-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-097-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-098 — Phát hiện COD thiếu/thừa/trùng

Source: BC-098/R13/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Ledger bất biến/idempotency; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-098-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Phát hiện COD thiếu/thừa/trùng; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Ledger bất biến/idempotency»; reload/API/PG assertion; TEST-V3-BC-098-FLOW.
- **AC-BC-098-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-098-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-121 — Giám sát bàn giao COD tại Station

Source: BC-121/R16/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không sửa sổ cái; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-121-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Giám sát bàn giao COD tại Station; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không sửa sổ cái»; reload/API/PG assertion; TEST-V3-BC-121-FLOW.
- **AC-BC-121-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-121-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-127 — Đọc log đối soát COD

Source: BC-127/R17/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không sửa tiền; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-127-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Đọc log đối soát COD; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không sửa tiền»; reload/API/PG assertion; TEST-V3-BC-127-FLOW.
- **AC-BC-127-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-127-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-161 — Xem COD dự kiến, đã thu, đã nộp, đã đối soát và công nợ

Source: BC-161/R02/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Chỉ đọc tài chính thuộc Merchant; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-161-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Xem COD dự kiến, đã thu, đã nộp, đã đối soát và công nợ; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Chỉ đọc tài chính thuộc Merchant»; reload/API/PG assertion; TEST-V3-BC-161-FLOW.
- **AC-BC-161-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-161-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-187 — Xem COD dự kiến, đã thu, đang giữ và đã thanh toán

Source: BC-187/R11/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không sửa dữ liệu thu COD của Courier; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: MERCHANT_ORG_BRANCH. Owner `finance`.

- **AC-BC-187-SUCCESS:** Given current subject và resource đúng MERCHANT_ORG_BRANCH; When Xem COD dự kiến, đã thu, đang giữ và đã thanh toán; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không sửa dữ liệu thu COD của Courier»; reload/API/PG assertion; TEST-V3-BC-187-FLOW.
- **AC-BC-187-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-187-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-225 — Xác nhận số COD cần thu và phương thức thanh toán

Source: BC-225/R09/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Chỉ đọc giá trị COD đã chốt; không tự đổi tiền; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-225-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Xác nhận số COD cần thu và phương thức thanh toán; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Chỉ đọc giá trị COD đã chốt»; reload/API/PG assertion; TEST-V3-BC-225-FLOW.
- **AC-BC-225-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-225-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-233 — Giám sát Courier nộp COD tại Station

Source: BC-233/R16/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Cashier xác nhận tiền; manager không sửa ledger; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-233-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Giám sát Courier nộp COD tại Station; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Cashier xác nhận tiền»; reload/API/PG assertion; TEST-V3-BC-233-FLOW.
- **AC-BC-233-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-233-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-280 — Không mặc nhiên được đổi COD, thanh toán hoặc cấu hình bảo mật

Source: BC-280/R27/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Negative permission tests, separation of duties; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-280-SUCCESS:** Given actor chỉ có authority nguồn; When gọi trực tiếp hành vi Không mặc nhiên được đổi COD, thanh toán hoặc cấu hình bảo mật; Then server deny, không đổi dữ liệu nghiệp vụ/không lộ private data; TEST-V3-BC-280-DENY.
- **AC-BC-280-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-280-RECOVERY:** Deny lặp vẫn không tạo positive effect; kiểm tra DB trước/sau và không có UI action cấp quyền.

### REQ-V3-BC-281 — Kiểm đếm COD thực nhận theo ca và từng Courier

Source: BC-281/R12/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Xác nhận song phương, denomination/count và số tiền đã chốt; [FIN03-WORKFORCE-ISOLATED-1](#fin03-workforce) chỉ SOURCE/TEST cô lập. Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-281-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Kiểm đếm COD thực nhận theo ca và từng Courier; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Xác nhận song phương, denomination/count và số tiền đã chốt»; reload/API/PG assertion; TEST-V3-BC-281-FLOW.
- **AC-BC-281-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-281-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-282 — Đóng ca và đối chiếu quỹ COD thực tế

Source: BC-282/R12/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Biên bản đóng ca, thiếu/thừa và người chịu trách nhiệm; [FIN03-WORKFORCE-ISOLATED-1](#fin03-workforce) chỉ SOURCE/TEST cô lập. Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-282-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Đóng ca và đối chiếu quỹ COD thực tế; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Biên bản đóng ca, thiếu/thừa và người chịu trách nhiệm»; reload/API/PG assertion; TEST-V3-BC-282-FLOW.
- **AC-BC-282-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-282-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-283 — Chuyển dữ liệu nộp tiền đã xác nhận sang đối soát

Source: BC-283/R12/M13, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không tự ghi RECONCILED hay SETTLED; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-283-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Chuyển dữ liệu nộp tiền đã xác nhận sang đối soát; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không tự ghi RECONCILED hay SETTLED»; reload/API/PG assertion; TEST-V3-BC-283-FLOW.
- **AC-BC-283-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-283-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-284 — Ràng buộc điểm thu quỹ với Station/ca

Source: BC-284/R12/M08, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Chỉ Station được giao, actor và thời gian có chứng cứ; [FIN03-WORKFORCE-ISOLATED-1](#fin03-workforce) chỉ SOURCE/TEST cô lập. Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-284-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Ràng buộc điểm thu quỹ với Station/ca; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Chỉ Station được giao, actor và thời gian có chứng cứ»; reload/API/PG assertion; TEST-V3-BC-284-FLOW.
- **AC-BC-284-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-284-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-285 — Đối chiếu Delivered Shipment với COD thu thực tế

Source: BC-285/R13/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không suy luận COD từ DELIVERED; phát hiện ngoại lệ; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-285-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Đối chiếu Delivered Shipment với COD thu thực tế; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không suy luận COD từ DELIVERED»; reload/API/PG assertion; TEST-V3-BC-285-FLOW.
- **AC-BC-285-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-285-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-295 — Tiếp nhận tra soát COD và chuyển Finance

Source: BC-295/R14/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không tự sửa cod_amount; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-295-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Tiếp nhận tra soát COD và chuyển Finance; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không tự sửa cod_amount»; reload/API/PG assertion; TEST-V3-BC-295-FLOW.
- **AC-BC-295-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-295-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-317 — Đọc chuỗi thu-nộp-đối soát COD

Source: BC-317/R17/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Không ghi remittance; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-317-SUCCESS:** Given current subject và resource đúng ASSIGNMENT_STATION_HUB_REGION_CASE; When Đọc chuỗi thu-nộp-đối soát COD; Then outcome lưu/đọc đúng COD liability/collection/remittance, giữ guard «Không ghi remittance»; reload/API/PG assertion; TEST-V3-BC-317-FLOW.
- **AC-BC-317-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-317-RECOVERY:** Given lỗi dependency hoặc lost response/concurrent request; When retry/recovery theo operation contract; Then read giữ đúng snapshot/scope, mutation chỉ một effect hoặc rollback/pending được định nghĩa; payload/version conflict không ghi đè. Bắt buộc fixture expected DB before/after cho operation này.

### REQ-V3-BC-354 — Không được giả xác nhận thu/đối soát/thanh toán COD

Source: BC-354/R31/M12, CORE; [matrix](../../docs/business-references/E_Logistics_Role_Module_Business_Capability_Matrix_GroupEF_Full.md). Guard: Negative permission tests; permission code DECISION_REQUIRED (no runtime allowlist expansion). Scope: ASSIGNMENT_STATION_HUB_REGION_CASE. Owner `finance`.

- **AC-BC-354-SUCCESS:** Given actor chỉ có authority nguồn; When gọi trực tiếp hành vi Không được giả xác nhận thu/đối soát/thanh toán COD; Then server deny, không đổi dữ liệu nghiệp vụ/không lộ private data; TEST-V3-BC-354-DENY.
- **AC-BC-354-DENY:** Given wrong subject/tenant/assignment, expired/revoked authority hoặc illegal state; When direct API/query/submit/replay; Then no unauthorized effect, no private data/receipt disclosure, safe error và UI không báo success.
- **AC-BC-354-RECOVERY:** Deny lặp vẫn không tạo positive effect; kiểm tra DB trước/sau và không có UI action cấp quyền.

## Nghĩa vụ legacy được tiếp nhận

Các ID cũ là aliases nguồn, không đổi nghĩa hoặc coi mapping bằng acceptance. Khi một yêu cầu phân bổ nhiều spec, primary mutation/data owner theo cross-module contract; consumer chứng minh phần mình.

| ID lịch sử | Nghĩa vụ giữ lại | Nguồn |
|---|---|---|
| REQ-009-04 | COD collected là nghĩa vụ shipper; không tự chuyển remittance thành CONFIRMED. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/009-shipper-pod/spec.md) |
| REQ-011-01 | Phân biệt COLLECTED/REMITTED/RECONCILED, không coi shipper submit là xác nhận đã nộp. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/011-cod-reconciliation/spec.md) |
| REQ-011-02 | Remittance có allocation per COD item; tổng phân bổ ≤ remittance confirmed amount; không vượt COD liability. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/011-cod-reconciliation/spec.md) |
| REQ-011-03 | Finance là người xác nhận, khác shipper khai báo; reason + evidence bắt buộc khi discrepancy/reject. | [pinned history](https://github.com/phamquoainam/logistics-capstone-project/blob/eeb7833ab678240581c407ccd167d7e61ea873c6/specs/011-cod-reconciliation/spec.md) |

## Quy tắc chung và evidence

Canonical target documentation; NOT_STARTED/BLOCKED_FOR_IMPLEMENTATION. Không acceptance do promotion. Exact route/DTO/error/permission/schema: DECISION_REQUIRED trong contracts sau review; các khái niệm dưới đây không phải DDL hay wire field được tự duyệt.

Authority = current account/session + explicit permission + personal/org/branch/assignment/resource scope + current state/evidence; server recheck cả list, pagination, submit, replay và async recovery. Deny trước khi tiết lộ existence/receipt; không body actor/role/owner authority. Machine principal tách human; Recipient external; Guest không tạo online Shipment.

Mutation hợp lệ: scoped key + subject/operation/target + canonical payload + original version; same binding một effect, changed binding conflict, current authority recheck; read không ghi business effect. Unique/check/FK/locking theo invariant đã review, rollback khi audit bắt buộc lỗi. Source+audit/receipt/outbox atomic; external I/O ngoài TX; consumer inbox/dedup. Không đổi strict refresh thành retry/idempotency grace.

UI có loading/empty/field validation/error/unauthorized/pending/conflict/unknown/revoked; giữ input an toàn, không success trước server. Search/filter/sort/paging scoped; keyboard/focus/labels/contrast/responsive; timezone/currency/unit nhất quán, private data mask. Feature chưa có không hiện nút chết/mock counter.

Unit/ArchUnit/contract/HTTP real filter chain/H2 regression/PG18 empty+upgrade+privilege+constraint+rollback+races/browser E2E; native device chỉ nơi thật sự có native flow. Exact SHA/env/command/exit/pass/fail/named skips/report/artifact digest; planned IDs không receipt. V1–V6 immutable; no repair/ORM update/security allowlist bypass. Owner merge và full acceptance riêng; TASK DONE != PR MERGED != SPEC ACCEPTED != PORTAL ACCEPTED.

## Full acceptance

Mọi assigned CORE/negative/legacy obligation và supplemental portal requirement phải có real BE/API/PG/UI-channel evidence; minimum dependencies verified; mandatory CI, traceability và Owner feature acceptance. [Portal milestone](../../docs/portal/group-ab-acceptance.md) là cross-Spec, không tự PASS khi spec này hoàn tất.


## REQ-AB-RECIPIENT-COD

Owner target: L017; source BC-082;BC-225; latest Owner portal scope, no new BC ID. UI/channel: Verified collection receipt/channel.

Required behavior: Recipient pays locked COD via supported approved/simulated method; receipt ties amount/Shipment/attempt/Courier and collection proof, not remittance/settlement. Exact routes/DTO/permission/schema CONFIG/DECISION_REQUIRED before code.

**AC-RECIPIENT-COD:** Given valid current actor/resource/state; When thực hiện workflow nguồn; Then COD immutable to recipient; duplicate collection/payment callback once; no DELIVERED→COLLECTED inference, no real money claim. Negative: wrong owner/revoked/expired/illegal state → no unauthorized effect/private disclosure. Evidence: real source-owner HTTP/PG + browser/channel; TEST-AB-RECIPIENT-COD PLANNED_NOT_EXECUTED. Dependencies: L015;L018.
