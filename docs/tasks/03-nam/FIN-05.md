# [FIN-05] Settlement và Merchant COD Statement

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `FIN-05` |
| Nhóm công việc | Customer, Commercial & Finance |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#fin-05) (nguồn duy nhất) |
| Branch đề xuất | `feature/fin-05` |
| Portal / menu | Finance / Settlement; Merchant / COD Statements |
| Dependency tham chiếu (xem increment bên dưới) | [FIN-04](../03-nam/FIN-04.md), [MER-02.a](../03-nam/MER-02.md) |
| Đầu ra được dùng bởi | Nghiệm thu milestone tương ứng |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §30.4, §12 R24 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

<a id="release-v1"></a>
### [Phạm vi v1.0](../README.md#release-v1) · REDUCED_SCOPE

Giữ kiểm tra đủ điều kiện quyết toán, khấu trừ có căn cứ, net payable, duyệt theo quyền,
phân tách nhiệm vụ, chi mô phỏng, xác nhận, lịch sử và Merchant Statement. Tra cứu
kết quả chưa rõ trước khi retry, bảo đảm không chi trùng khi replay hoặc đồng thời.
Hoãn tự động hóa chi nâng cao và tích hợp ngân hàng ngoài phạm vi bắt buộc.

Các tiêu chí bên dưới giữ đầy đủ backlog. Áp dụng Full DoD cho phần giữ lại.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện settlement và merchant cod statement trong phạm vi Finance / Settlement; Merchant / COD Statements. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [FIN-04](../03-nam/FIN-04.md), [MER-02](../03-nam/MER-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Finance, Merchant Finance.

**Không thuộc phạm vi / tránh dư thừa:** Không đánh dấu Paid từ payout request; không thêm chart doanh thu. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

Finance/ledger/payment owner là Nam theo Member01/Member03 hiện hành; Triết cung cấp Courier UI/collection facts theo contract. Không chuyển quyền ghi Finance chỉ vì Task Pack cũ đặt file dưới thư mục Triết.

**Legacy scope:** [A-S7-04](../TASK-MAPPING.md#a-s7-04), [A-S7-06](../TASK-MAPPING.md#a-s7-06)

## 3. Business workflow & rules

1. Tính khoản phải trả dựa trên kỳ đối soát và nghĩa vụ phí.
2. Tạo statement cho Merchant theo scope.
3. Thực hiện quy trình duyệt và xác nhận kết quả qua nguồn test hợp lệ.

**Ràng buộc hành vi:** Chỉ khoản eligible được chọn; payout fail giữ trạng thái đúng; quyền Merchant giới hạn org.

**Data invariants:** Settlement batch/items, statement, payout attempt/result, fee refs, ledger; unique settlement allocation, decimal/currency, immutable finalized statement.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Finance / Settlement; Merchant / COD Statements. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![FIN-05 — Settlement](../wireframes/FIN-05.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Settlement list có kỳ, Merchant, COD đủ điều kiện, phí, net payable, trạng thái; detail statement và download; thao tác duyệt/xác nhận kết quả theo policy, Merchant chỉ xem của mình.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Settlement | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Detail: line items, statement download, duyệt/xác nhận kết quả theo policy; Merchant: statement chỉ đọc |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ khoản eligible được chọn; payout fail giữ trạng thái đúng; quyền Merchant giới hạn org |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Kỳ | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Merchant | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Kỳ / Merchant | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| COD đủ điều kiện | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Phí | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Net payable | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Tạo bảng kê | CTA / row action | Chỉ khoản eligible được chọn; payout fail giữ trạng thái đúng; quyền Merchant giới hạn org |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không đánh dấu Paid từ payout request; không thêm chart doanh thu. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ khoản eligible được chọn; payout fail giữ trạng thái đúng; quyền Merchant giới hạn org. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** GET reconciled items/statement; POST create/approve/execute theo policy và sandbox; kiểm eligibility, merchant scope, idempotency, kết quả payout xác thực; chỉ PAID sau xác nhận hợp lệ.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ khoản eligible được chọn; payout fail giữ trạng thái đúng; quyền Merchant giới hạn org |
| Transaction / retry | Settlement batch/items, statement, payout attempt/result, fee refs, ledger; unique settlement allocation, decimal/currency, immutable finalized statement. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Settlement batch/items, statement, payout attempt/result, fee refs, ledger; unique settlement allocation, decimal/currency, immutable finalized statement.

**Tiêu chí read-back riêng:** Net payable đúng nguồn, không settlement trùng, thất bại giữ nghĩa vụ chưa trả.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding

**FIN-05 · nhóm C · SOURCE/TEST cô lập** trên nền develop `9ef9b3ff8`.
[DEC-19](../../../specs/019-cod-reconciliation-merchant-settlement/spec.md#dec19-settlement)
áp dụng cho kỳ đã chốt của FIN-04. Phép tính trong Finance chỉ nhận tập khoản khớp
đã kiểm đủ theo kỳ và nguồn khấu trừ đã xác minh. Thiếu nguồn phải chặn.
Phần tính toán độc lập với giao diện và nguồn tiền. Phạm vi từng kết nối được ghi dưới đây.

**19/12 · lập quyết toán trong TEST**. [V97.3](../../../app/backend/src/test/resources/cod-settlement-migration/V97_3__cod_settlement.sql)
chỉ có trong test resources, sau V97.2 của FIN-04. Dùng đủ nguồn V91, V96 và V97
trong bản ghép cô lập. Kiểm tra bằng `CodSettlementPostgresCases.verify` với
PostgreSQL 18. Không kích hoạt trên target chung.

`JdbcSettlementPeriod.prepare` dùng phiên đã được Identity kiểm theo tổ chức,
quyền lập và khóa lệnh gốc. Giữ khóa của tổ chức trước khi tra biên nhận.
Phát lại phải khớp người lập, kỳ, ngày và dấu xác minh. Nếu chưa có biên nhận,
đọc lại kỳ, kiểm soát, phân bổ và khấu trừ có thẩm quyền trong cùng giao dịch.
Thiếu nguồn thì chặn. Bảng `cod_settlement_item` giữ cả dòng bị loại để kiểm
tra được quyết định trước đây. Chỉ dòng `included=true` được phân bổ vào số
phải trả. `PREPARED` chỉ ghi đã lập. Chưa mở HTTP ghi.

Khi mất phản hồi, `JdbcSettlementPeriod.preparedReceipt` tra cứu theo
`COD_SETTLEMENT_READ` hiện hành của chính người lập trong tổ chức gốc,
với khóa, kỳ, ngày và dấu xác minh của lệnh ban đầu. Chỉ trả biên nhận
đã commit. Không tìm thấy thì không ghi thêm. Cùng khóa của người lập
nhưng khác nội dung trong cùng tổ chức bị từ chối. Không dùng biên nhận
cũ để duyệt hoặc chi. Đây là thao tác nội bộ trong TEST, chưa mở route.

`JdbcSettlementPeriod.withJournal` dùng cùng khóa tổ chức khi kiểm phân bổ
V97.3. Đối chiếu đủ các dòng đã khớp theo kỳ, tổ chức, ngày, dấu xác minh
và số tiền. Chặn lập lại ngay khi nghĩa vụ hoặc vận đơn đã nằm trong một
phân bổ, kể cả trước khi chi hoặc khi lệnh chi thất bại. Dòng bị loại
không giữ chỗ. Thiếu dòng đối soát hay nguồn khấu trừ không cho phép lập
quyết toán mới. Biên nhận gốc vẫn tra được theo quyền hiện hành.

[Duyệt quyết toán](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcSettlementApproval.java)
dùng `COD_SETTLEMENT_APPROVE` cùng quyền đọc và khóa riêng của tổ chức.
Lệnh phải khớp revision 1, biên nhận lập, quyết toán và dấu xác minh đã xem.
[Nhật ký](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcSettlementJournal.java)
đối chiếu lại kỳ và toàn bộ phân bổ đã commit. Kiểm từng phiên bản kiểm soát
kể cả dòng bị giữ lại và kiểm lại trước commit. Nguồn cước phải khóa và
xác minh lại tập khấu trừ, loại riêng phần giữ chỗ của chính quyết toán này
khi kiểm số đã dùng. Thiếu nguồn thì dừng cả khi bản lập có tổng trừ bằng 0.
V98.3 chỉ ghi thu cước Walk-in, chưa xác minh được khấu trừ Business.

**Liên kết chứng từ khấu trừ trong PostgreSQL TEST**. Ghép các vị trí thử
nghiệm của V97.3, `counter-migration` đến V98.3 (#224) rồi mới thêm
[`settlement-freight-migration` V98.4](../../../app/backend/src/test/resources/settlement-freight-migration/V98_4__settlement_freight_approval.sql).
Không thêm vào Flyway mặc định. Giữ duy nhất một lần thu cho từng nghĩa vụ
Walk-in cùng hai bút toán đối ứng. Dòng duyệt DEC-19 không có quầy hoặc
Station, không thể ghi bút toán thu tại quầy. Khóa ngoại buộc từng khoản
khấu trừ khớp biên nhận duyệt, nghĩa vụ, phiên bản, số duyệt, cước gốc,
số đã trả và số đã khấu trừ. Chặn dùng biên nhận ở tổ chức khác, trong
cùng giao dịch lập chứng từ hoặc trước khi chứng từ được ghi. Lần duyệt
tiếp theo phải đối chiếu số đã phân bổ ở phiên bản trước dưới cùng khóa
tổ chức. Nếu có dòng cũ thiếu liên kết, dừng nâng cấp để xác minh.

[Kiểm tra PG18](../../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/SettlementFreightPostgresCases.java)
dùng cơ sở dữ liệu mới với binding Staff TEST sau V91, kiểm riêng đường
nâng cấp V98.3 và dữ liệu Booking. Cần nguồn Finance có thẩm quyền xác
minh `source_receipt_ref`, số dư hiện hành, tranh chấp, lịch sử và phân
công trước khi duyệt. Khóa ngoại không chứng minh các điều kiện này.
Chưa bật ghi, chưa có bằng chứng quyết toán dương xuyên hệ thống.

Khi nguồn số dư đã xác nhận danh sách theo kỳ, [Finance kiểm lại từng
biên nhận](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcSettlementJournal.java)
dưới khóa tổ chức. Trước khi lập, chứng từ phải được duyệt trong giao dịch
đã commit, còn là phiên bản mới nhất và chưa được kỳ nào giữ chỗ. Khi
duyệt hoặc tạo lệnh chi, chỉ chấp nhận phần giữ chỗ của chính quyết toán
đang xử lý. Đối chiếu lại lúc commit để hoàn tác nếu chứng từ thay đổi.
Không dùng truy vấn này để suy ra danh sách trống hoặc để xác nhận đã chi.
Biên nhận đã lập vẫn được tra theo khóa gốc khi mất phản hồi.

[Kiểm chứng V57 trên PG18](https://github.com/phamquoainam/logistics-capstone-project/pull/231#issuecomment-7859074464)
đã nối quyền đọc với chứng từ Booking gốc. Ca kiểm tra biến động chứng từ
giữa giao dịch trong `SettlementPeriodTests` dùng H2. Cần kiểm riêng phân
bổ dương và cạnh tranh giữa các kỳ trên PostgreSQL với nguồn số dư thật.

**Cước gốc và quyền theo chứng từ (nhóm C/D, TEST)**. Identity cấp
[FreightAdjustmentAccess](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/FreightAdjustmentAccess.java)
cho một nghĩa vụ bất biến, xác định bằng đúng Organization, Shipment và
obligation. Phiên bản dương thuộc phân công hữu hạn trên chính chứng từ này.
Không dùng phiên bản phân công thay phiên bản bằng chứng tài chính. Nguồn
Booking gốc đối chiếu cả Quote và chính sách BR13-BUSINESS-LOCAL-01.
Không suy ra quyền từ Station thu cước, quyền quyết toán COD hoặc vai trò.
Identity giữ kiểm tra phiên Finance, quyền đọc, phân công, thu hồi và ràng
buộc giao dịch đến commit. PREVIEW không nhận khóa. APPROVE cần thêm
`FREIGHT_ADJUSTMENT_APPROVE`. RECEIPT yêu cầu lại quyền đọc và phân công
hiện hành, đúng người thực hiện và khóa gốc. Finance phải đối chiếu nội dung
lệnh và biên nhận đã commit. Khi hoàn tiền, người thực hiện phải khác người
duyệt theo danh tính gốc. Duyệt điều chỉnh không cho phép hoàn hay chi.

[JdbcFreightDeductionReview](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcFreightDeductionReview.java)
chỉ đọc chứng từ Business đã commit dưới khóa tổ chức chung với đối soát.
Chưa có nguồn số dư, lịch sử và căn cứ duyệt thì chặn khấu trừ, kể cả khi
nghĩa vụ ban đầu là `UNPAID`. Đã kiểm issuer cho PREVIEW trong bản ghép PG18.

[JdbcFreightDeductionApproval](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcFreightDeductionApproval.java)
nhận tham chiếu chứng từ nguồn bất biến và phiên bản. Nguồn Finance nội bộ
`Balances` phải khóa và chứng minh số dư, lý do, chính sách và tình trạng
tranh chấp trong cùng giao dịch.

<a id="freight-balance-v1"></a>
**Quyết định ngày 19/12 cho lô Business COD TEST mới.** Chỉ chấp nhận
một nguồn Finance duy nhất chứng minh trọn lịch sử thu, điều chỉnh,
khấu trừ và tranh chấp. Thiếu bằng chứng phạm vi hoặc không xác minh
được số dư thì chặn. Người có nhiệm vụ trên đúng chứng từ phải duyệt
riêng toàn bộ số cước còn lại của vận đơn đủ điều kiện trong kỳ.
Khi lập, duyệt quyết toán và yêu cầu chi, đối chiếu từng khoản cước với
đúng vận đơn còn được đưa vào kỳ sau khi lọc hold và tranh chấp. Nếu
chứng từ đã duyệt lệch tập này, trùng vận đơn hoặc chỉ duyệt một phần,
chặn bản tính đó và yêu cầu đối chiếu lại. Vẫn đọc được lịch sử đã chốt
theo quyền. Không tự duyệt, không chia nhỏ. Số được duyệt phải dương và bằng
cước hợp lệ trừ số đã thanh toán và đã khấu trừ, tính bằng VND nguyên.
Số dư không khớp chứng từ Booking hoặc có điều chỉnh chưa xác minh
thì dừng. Không sửa biên nhận hay phân bổ lịch sử.

Nguồn nội bộ cung cấp kỳ, ngày nghiệp vụ và múi giờ theo chính sách.
Máy chủ kiểm dòng MATCHED đã commit của đúng vận đơn và tổ chức,
kiểm soát hiện hành ở tổ chức và khoản thu, cùng lịch sử phân bổ.
Kiểm lại trước commit. Quyền xem chứng từ cũ vẫn phải còn hiệu lực.
Trước khi duyệt lần tiếp theo, mọi phiên
bản trước phải có phân bổ đã commit đúng tổ chức, nghĩa vụ và số tiền.
Với chứng từ khấu trừ một phần theo chính sách cũ, phải đối chiếu thêm
chuỗi sự kiện đã commit và [điều kiện giảm dư nợ](../../../specs/019-cod-reconciliation-merchant-settlement/spec.md#freight-discharge)
trên từng quyết toán trước đó. Chỉ có phân bổ, còn chờ chi, chi thất bại,
thiếu hoặc lệch biên nhận thì chặn duyệt tiếp. Ca số ròng bằng 0 yêu cầu
quyết toán đã duyệt và đủ chứng từ, không tạo lệnh chi.
Khi mất phản hồi, tra biên nhận đã commit bằng khóa và nội dung gốc dưới
quyền hiện hành. Việc duyệt chỉ ghi bằng chứng DEC-19. Không ghi bút toán
thu tiền hoặc đổi trạng thái thanh toán. Chưa có provider số dư thực,
API ghi hoặc kích hoạt runtime. Kiểm thử H2 chỉ bao phủ hợp đồng nội bộ.

**Lệnh chi và phục hồi (nhóm C, TEST)**. [JdbcSettlementPayout](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcSettlementPayout.java)
khóa tổ chức, đối chiếu bản duyệt đã commit ở revision 2, dấu xác minh,
quyền chi và hai danh tính gốc. Khi tạo lệnh phải xác minh lại kiểm soát và
khấu trừ hiện hành. Chặn trường hợp số ròng không dương. Revision 3 chỉ ghi
`PAYOUT_REQUESTED` với số tiền từ bản đã duyệt. Chưa có lệnh đã commit thì
không được tra kết quả bên ngoài. Phát lại cùng lệnh chỉ đọc lịch sử.

Phục hồi nội bộ chỉ tra đúng lệnh đã ghi, không phát sinh lệnh thay thế.
Khi chưa có kết quả, giữ trạng thái chờ. Để ghi revision 4, kết quả theo
khóa gốc phải trùng chứng từ độc lập theo mã biên nhận, tổ chức, quyết toán,
lần chi và số VND. Thất bại giữ nghĩa vụ. Khi đọc lại, cả Finance và Merchant
đều kiểm chứng từ trước khi hiển thị đã chi. Không dùng trạng thái chờ làm
bằng chứng thành công. Xem [biên nhận chi TEST](#simulated-payout-test).

Phát lại đúng lệnh với quyền duyệt hiện hành trả biên nhận gốc của người
duyệt. Revision 2 chỉ ghi `APPROVED`. Số ròng bằng 0 hiển thị `NOT_REQUIRED`
và không phát sinh lệnh chi. Còn ghép nguồn cước thật, kiểm duyệt trên kỳ
có dữ liệu PostgreSQL, chi mô phỏng và đối chiếu kết quả trên Web.

| Hợp đồng nhóm C, POST JSON mặc định tắt | Đầu vào và kết quả giới hạn |
|---|---|
| `/api/v1/finance-operations/organizations/{organizationId}/settlements` với `/preview`, `/prepare`, `/approve`, `/payout`, `/receipt`, `/history` | Tham chiếu kỳ hoặc quyết toán và phiên bản tương ứng. Ghi dùng khóa lệnh gốc và nội dung chuẩn hóa. Tra cứu kết quả chưa rõ theo lệnh gốc. Trả dòng vận đơn, căn cứ khấu trừ, tổng VND, số ròng, trạng thái và chứng từ theo quyền. Không nhận số dư từ client. Bắt buộc `COD_SETTLEMENT_READ` đúng nhiệm vụ và tổ chức. Lập, duyệt, chi lần lượt cần thêm `COD_SETTLEMENT_PREPARE`, `COD_SETTLEMENT_APPROVE`, `COD_PAYOUT_EXECUTE`. |
| `/api/v1/customer/organizations/{organizationId}/cod-statements` với `/list`, `/detail` | Kỳ hoặc mã bảng kê trong tổ chức đang truy cập. Chỉ trả Merchant, kỳ, các dòng vận đơn, khấu trừ và chứng từ được công bố, tổng, số ròng và trạng thái. Cần membership hiện hành toàn tổ chức và `cod.statement.read`. Không cấp bằng quyền đọc dashboard, quyền theo cơ sở hoặc nhãn vai trò. |

Phân biệt dữ liệu không hợp lệ, phiên hết hạn, thiếu quyền, xung đột phiên bản
hoặc khóa và nguồn không khả dụng. Không công bố thông tin nhân viên hay dữ liệu
Courier nội bộ. Các route ghi chỉ dành cho TEST cô lập, mặc định tắt.

**Lập quyết toán sau khi xem trước.** [SettlementPreparationHttp](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/SettlementPreparationHttp.java)
nhận POST JSON v1 tại `/api/v1/finance-operations/organizations/{organizationId}/settlements/prepare`.
Cờ `finance.settlement.prepare.enabled=true` chỉ dành cho TEST SANDBOX, mặc định tắt.
Gửi một `Idempotency-Key` và đúng `periodId`, `businessDate`, `sourceDigest` của bản
xem trước. Không nhận số tiền, người duyệt hoặc danh sách khấu trừ từ client.
`SettlementPreparationHttp.Admission.prepare` phải khóa request FINANCE, tổ chức,
khóa gốc và cả hai quyền READ, PREPARE trên cùng giao dịch tới commit. Không dùng
admission chỉ đọc. `CodSettlementPreparation.prepareReviewed` kiểm lại nguồn
trước phân bổ. Nếu phát lại cùng lệnh, kiểm quyền và trả biên nhận gốc.

Kết quả 200 no-store gồm `settlementId`, `receiptId`, `netVnd` dạng chuỗi,
`stage=PREPARED` và `resultReceipt=null`. Chưa có phê duyệt hay lệnh chi.
Đầu vào sai trả 400, thiếu quyền 403, xung đột khóa, kỳ, phân bổ hoặc số ròng
âm trả 409, nguồn không xác minh được trả 503. Nếu mất phản hồi, tra
`/receipt` với `action=PREPARE` và lệnh gốc trước khi xử lý tiếp.
Ngày 19/12, H2 40/40 và MockMvc 11/11 đạt (log `DAD0BBF861E8`).
Ngày 19/12, [HTTPS và PG18 cô lập](https://github.com/phamquoainam/logistics-capstone-project/pull/231#issuecomment-7863932093)
ghép 1fb70f29 với Identity 1a5e744a đã chặn kỳ không tồn tại, thiếu khóa và
quyền bị thu hồi. Còn kỳ có dữ liệu, khấu trừ có chứng từ và nghiệm thu Web.

**Web lập quyết toán.** Tại Finance → Đối soát COD, chọn ngày nghiệp vụ và
“Dự tính quyết toán kỳ đã chốt”. Trong bản dựng TEST qua HTTPS cần cùng lúc
`VITE_RECONCILIATION_READ`, `VITE_SETTLEMENT_PREVIEW`,
`VITE_SETTLEMENT_HISTORY`, `VITE_SETTLEMENT_PREPARE` bằng `TEST` và đúng
`VITE_RECONCILIATION_ORGANIZATION_ID`. Máy chủ vẫn kiểm READ và PREPARE.
Chỉ xác nhận sau khi so số COD và khấu trừ. Không lập nếu số ròng âm.
Nếu mất phản hồi, giữ tab và tra biên nhận với cùng tài khoản. Trả 204
vẫn chưa xác định kết quả. Khóa lệnh chỉ nằm trong bộ nhớ của tab.
Sau khi mất tab phải đối chiếu lịch sử và chứng từ trước khi thao tác khác.
Biên nhận PREPARED cho biết đã lập, còn chờ duyệt.

**Duyệt và yêu cầu chi mô phỏng.** Hai POST dùng cùng tiền tố tổ chức như
PREPARE, một `Idempotency-Key` và đúng bốn trường JSON `settlementId`,
`previousId`, `revision`, `sourceDigest`. Dùng phiên FINANCE, Origin, CSRF,
READ và quyền ghi tương ứng trong cùng giao dịch. Không nhận người thao tác,
số tiền hay chứng từ kết quả từ trình duyệt.

| POST và cờ TEST riêng | Chứng từ tiền nhiệm | Phạm vi thao tác |
|---|---|---|
| [approve](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/SettlementApprovalHttp.java) · `finance.settlement.approve.enabled` | Biên nhận lập, revision 1 | `Admission.approve` khóa nhiệm vụ APPROVE. Kiểm lại phân bổ và khấu trừ. Ghi APPROVED, kể cả số ròng bằng 0. |
| [payout](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/SettlementPayoutHttp.java) · `finance.settlement.payout.enabled` | Biên nhận duyệt, revision 2 | `Admission.payout` khóa nhiệm vụ PAYOUT. Kiểm người chi khác người duyệt theo danh tính gốc đến commit. Chỉ ghi một yêu cầu khi số ròng dương. |

Hai cờ mặc định tắt. 200 no-store trả cùng cấu trúc với tra lệnh gốc.
`PAYOUT_REQUESTED` chưa xác nhận chi. Chỉ trả `SUCCEEDED` hoặc `FAILED` nếu đã
có chứng từ kết quả được kiểm chứng. Mất phản hồi phải tra `/receipt` với
action và khóa gốc. Không tự tạo lệnh khác. Đầu vào sai trả 400, thiếu quyền
trả 403, xung đột khóa hoặc phiên bản trả 409, thiếu nguồn trả 503.
Chưa bật trên target chung.

<a id="simulated-payout-test"></a>
**Biên nhận chi mô phỏng trong TEST cô lập (FIN05-PAYOUT-RECEIPT-1).**
Chỉ thêm [V98.5](../../../app/backend/src/test/resources/settlement-payout-migration/V98_5__cod_simulated_payout_receipt.sql)
vào bộ migration kiểm thử sau V97.3 và các phiên bản trung gian áp dụng.
Runtime chỉ SELECT và INSERT trên bảng mới. Dùng
[JdbcSimulatedPayoutReceipts](../../../app/backend/src/test/java/com/elogistic/backend/finance/internal/infrastructure/JdbcSimulatedPayoutReceipts.java)
làm nguồn chứng từ cho `JdbcSettlementPayout`. Bộ chạy TEST chọn chế độ mô phỏng.
Không nhận kết quả hoặc số tiền từ HTTP. Tách ba giao dịch được cấp quyền.

1. Ghi và commit `PAYOUT_REQUESTED` tại revision 3 với khóa gốc.
2. Khi thực thi lần đầu, `post` kiểm lại quyền, quyết toán, lần chi, khóa,
   số ròng và điều kiện đối soát. Mỗi quyết toán có tối đa một biên nhận bất biến.
3. `recover` tra biên nhận đã commit theo lệnh gốc và đối chiếu lại theo mã.
   Chỉ khi khớp mới ghi kết quả revision 4. Mất phản hồi thì tra cứu.
   Thiếu kết quả thì giữ chờ, không thực hiện lại bước 2.

Trong bản ghép TEST cô lập, nhập rõ
[SettlementTestConfiguration](../../../app/backend/src/test/java/com/elogistic/backend/finance/internal/infrastructure/SettlementTestConfiguration.java)
với một DataSource, đúng một nguồn cước `JdbcSettlementApproval.Charges` và
chế độ mô phỏng do bộ chạy chọn. Khi xem trước và lập, tham số giữ chỗ
`reservedBy` là null. Khi duyệt và chi, chỉ loại trừ việc giữ chỗ của
chính quyết toán đang kiểm tra. Thiếu chứng minh lịch sử đầy đủ thì chặn.
Trong lô E, nguồn Finance phải chứng minh đủ người thu, nộp, đếm, chốt,
duyệt trừ và chi trước khi gộp các tài khoản trùng để kiểm độc lập.
Từ dòng đối soát đã khớp, kiểm người thu trên biên nhận thu COD, người
nộp trên đề nghị nộp và Cashier trên biên nhận đếm của chính đề nghị đó.
Đối chiếu người chốt với kỳ và người duyệt trừ với chứng từ gốc.
Khi duyệt hoặc sử dụng khoản khấu trừ, đối chiếu cả `actor_id` của bản
ghi kiểm soát FIN-04 hiện hành với tài khoản đối chứng đã xác minh cho
nghĩa vụ đó. Trùng mã và phiên bản chứng từ nhưng sai người vẫn phải
chặn. Kiểm lại đến lúc commit để thay đổi muộn làm giao dịch rollback.
Tham số `payer` của `Charges.current` chỉ có giá trị tại bước yêu cầu chi
và ghi biên nhận mô phỏng. Đối chiếu tài khoản, mã và phiên bản phân công,
tổ chức và thao tác với nguồn đã khóa. Web chỉ tạo khóa khi gửi lệnh.
Giữ chặn khi chưa chứng minh được danh tính thực, kể cả khi có bí danh.
Bộ ghép dùng chung nguồn V98.5 cho tra cứu lệnh, lịch sử và sao kê.
Không đăng ký HTTP, cấp quyền hay tự gọi `post`. Vẫn cần phiên Finance
độc lập và quyền Merchant do Identity kiểm tra trong từng giao dịch.

Với ca E một vận đơn có cước phải trừ, đăng ký tường minh
[`ReviewedFreightCharges`](../../../app/backend/src/test/java/com/elogistic/backend/finance/internal/infrastructure/ReviewedFreightCharges.java)
cùng `SettlementTestConfiguration`, đúng một nguồn Finance `Balances` giữ khóa
trên cùng giao dịch và đúng một `ReviewedFreightCharges.PayoutReview`.
Theo [quy tắc đối chứng E](../../../specs/019-cod-reconciliation-merchant-settlement/spec.md#independent-review-e),
giữ riêng hai mã chứng từ và phiên bản. Bản ghép này yêu cầu cùng tài khoản
đối chứng. Identity kiểm tra danh tính gốc với từng người tham gia đến commit.
Trước lệnh chi, dùng phân công đã khóa với `Optional.empty()`. Khi yêu cầu chi
và trước khi ghi biên nhận, truyền `Optional.of(issued)` từ cùng nguồn cấp
phân công, đúng khóa lệnh gốc. Giữ kiểm tra `requireDistinct` với người duyệt
quyết toán. Không truyền thêm danh sách khoản trừ. Dùng chung nguồn
khi duyệt cước và đọc lại biên nhận đã commit theo đúng vận đơn, kỳ và Quote.
Đối chiếu lại số dư tới commit khi lập, duyệt, yêu cầu chi và ghi kết quả mô phỏng.
Thiếu chứng từ hoặc nguồn chưa chứng minh đủ lịch sử thì chặn. Phần ghép này
chỉ thuộc TEST cô lập, không tự công nhận `UNPAID` là số dư hiện tại.
Trong bản ghép TEST, cần [V98.7 của FIN-04](https://github.com/phamquoainam/logistics-capstone-project/pull/230#issuecomment-7889502913)
trước khi dùng nguồn này. `source_receipt_ref` của khoản duyệt trừ cước
trỏ tới ID bất biến của biên nhận BALANCE. Phiên bản phê duyệt cước độc
lập với số thứ tự của bản ghi đối chứng. Đối chiếu CONTROL liền trước
bằng mã và phiên bản chứng từ nguồn của FIN-04. Nối nghĩa vụ COD với
nghĩa vụ cước riêng qua tổ chức, vận đơn và Quote gốc. Cả hai kết quả
phải còn hiệu lực, cùng người, cùng kỳ, khớp số tiền và có COVERAGE từ
Booking. Thu hồi trước commit phải hủy giao dịch, kể cả khi số dư chưa
đổi. Vẫn cần nguồn Finance chứng minh đầy đủ lịch sử theo quy tắc trên.
Kiểm thử H2 dùng đầu vào tổng hợp, chưa có chứng từ thật của lô E.

Các ca H2 kiểm logic khôi phục, rollback, từ chối và chống chi trùng.
Kiểm tra migration/ACL trên PG18 cần bản ghép FIN-03/04 và các nguồn tương ứng.
Còn kiểm trên kỳ có giao dịch thật trong TEST với các phiên Finance độc lập,
Web, HTTPS và sao kê Merchant. Chưa có quyền bật trên môi trường dùng chung.

**Tra lệnh gốc khi mất phản hồi.** [SettlementReceiptHttp](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/SettlementReceiptHttp.java)
dùng POST JSON v1 tại `/api/v1/finance-operations/organizations/{organizationId}/settlements/receipt`.
Cờ riêng `finance.settlement.receipt.enabled=true` chỉ trong TEST SANDBOX, mặc định tắt.
Dùng cùng phiên FINANCE, Origin, CSRF và quyền đọc hiện hành như xem trước.
Gửi đúng một header `Idempotency-Key` của lệnh gốc. Không truyền query hay số tiền.

| `action` | Trường JSON còn lại |
|---|---|
| `PREPARE` | `businessDate`, `periodId`, `sourceDigest` |
| `APPROVE` | `settlementId`, `previousId` là biên nhận lập, `revision` bằng 1, `sourceDigest` |
| `PAYOUT` | `settlementId`, `previousId` là biên nhận duyệt, `revision` bằng 2, `sourceDigest` |

[JdbcSettlementHistory](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcSettlementHistory.java)
chỉ tra lệnh đã commit của chính người thực hiện tại đúng tổ chức. Kiểm chuỗi
chứng từ dưới khóa, không gọi lệnh ghi. HTTP 200 no-store trả `settlementId`,
`receiptId` gốc, `netVnd` dạng chuỗi, `stage` và `resultReceipt`. Chỉ lệnh chi
có kết quả độc lập đã kiểm mới trả `SUCCEEDED` hoặc `FAILED` kèm mã kết quả.
`PAYOUT_REQUESTED` hoặc 204 nghĩa là chưa xác định kết quả, không gửi lại lệnh.
Sai đầu vào trả 400, sai quyền 403, khóa của người gọi khớp nhưng khác nội dung
trả 409, nguồn không khả dụng trả 503.

Ngày 19/12, bản `2423e826` ghép Identity `bda7c3a4` trên PG18 TEST đến V98.4.
Hai ca `signedReconciliationReadOnEmptyJournal`, `signedBusinessFreightRead` đạt
(SHA-256 JUnit `3C8EEB3EBA9A`). Kiểm tra tra cứu lặp khi chưa có chứng từ, cả
ba loại lệnh, sai tổ chức, thu hồi, tra cứu duyệt cước chưa có kết quả và đọc
cước Business từ Booking. Không tạo lệnh chi. Còn kiểm biên nhận đã ghi trên
kỳ có dữ liệu và ghép controller qua HTTPS với Web.

[Xem trước](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/SettlementPreviewHttp.java)
dùng POST JSON v1 tại `/api/v1/finance-operations/organizations/{organizationId}/settlements/preview`.
Chỉ trong TEST SANDBOX với `finance.settlement.preview.enabled=true`, mặc định tắt.
Dùng HTTPS, Origin và CSRF của phiên FINANCE hiện hành. Không query, không khóa ghi.
Body chỉ có `businessDate` dạng YYYY-MM-DD. Identity phải giữ đúng request, kiểm
`COD_SETTLEMENT_READ` cho tổ chức tới commit. Không dùng quyền đọc đối soát thay thế.
Kết quả 200 no-store gồm `periodId`, `businessDate`, `shipmentCount`, `deductionCount`,
`grossVnd`, `deductionsVnd`, `netVnd` dạng chuỗi số nguyên và `sourceDigest`.
Số âm yêu cầu xác minh. Không ghi phân bổ, không cấp quyền duyệt hoặc chi.
Đầu vào sai trả 400, sai quyền 403, nguồn thiếu hoặc khác kỳ trả 503.
Đã kiểm tra biên dịch với [Identity TEST 19e17c8b](https://github.com/phamquoainam/logistics-capstone-project/pull/231#issuecomment-7845647490).
Còn kiểm chứng request gốc bằng HTTPS và nối nguồn khấu trừ, phân bổ.

**19/12 · Lịch sử quyết toán của Finance.**
[Controller](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/SettlementHistoryHttp.java)
và [nguồn đọc](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcSettlementHistory.java)
dùng POST JSON v1 tại `/api/v1/finance-operations/organizations/{organizationId}/settlements/history`.
Mặc định tắt. Chỉ ghép trong TEST SANDBOX với `finance.settlement.history.enabled=true`,
profile `customer`, phiên FINANCE và `COD_SETTLEMENT_READ` đúng tổ chức.
Chỉ nhận `businessDate` dạng YYYY-MM-DD như preview. Không query, khóa lệnh hay số tiền đầu vào.
Kiểm tra lại cùng phân công sau khóa đọc tổ chức và trước khi trả về.

- 200 no-store trả `periodId`, `settlementId`, `businessDate`, `shipments`, `deductions`,
  `grossVnd`, `deductionsVnd`, `netVnd`, `events` theo thứ tự revision và `sourceDigest`.
  [Journal](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcSettlementJournal.java)
  đọc dấu gốc từ `cod_settlement.source_digest` của đúng quyết toán đã commit,
  đối chiếu toàn bộ phân bổ rồi trả 64 ký tự hex thường cho Finance. Sai dấu
  hoặc không xác minh được thì chặn. Không lấy dấu từ một lần preview mới,
  không đưa vào hai API Merchant và không dùng làm bằng chứng cấp quyền.
  Ghi số VND và phiên bản chứng từ dưới dạng chuỗi số nguyên. Dòng khấu trừ gồm
  `chargeId`, `evidenceId`, `version`, `amountVnd`. Sự kiện chỉ gồm `reference`,
  `stage`, `recordedAt` UTC và `resultReceipt` khi có kết quả đã xác minh.
  Không trả actor, khóa lệnh, POD hoặc dữ liệu nội bộ của Courier.
- Finance được đọc từ `PREPARED`. Merchant vẫn phải chờ duyệt. `PAYOUT_REQUESTED`
  còn chờ kết quả. Chỉ trả `SUCCEEDED` hoặc `FAILED` sau đối chiếu bằng chứng
  độc lập của đúng lần chi. Không gọi chức năng phục hồi ghi khi xem lịch sử.
- 204 khi truy vấn thành công và chưa có bản quyết toán cho ngày đó trong tổ chức.
  Không dùng 204 để kết luận về nghĩa vụ chi. Đầu vào sai trả 400, sai quyền 403,
  bản quyết toán thiếu chuỗi sự kiện hoặc nguồn kết quả không khớp trả 503.
  [Identity bda7c3a4](https://github.com/phamquoainam/logistics-capstone-project/pull/231#issuecomment-7858832246)
  đã tách cờ history khỏi preview. Ở bản Identity TEST `344f1c60`, sáu cờ
  cuối của `ProductionFinanceChargesComposition.create` lần lượt dành cho
  preview, history, receipt, prepare, approve và payout. Giữ từng cờ độc lập.
  Dùng [SettlementReadBinding](../../../app/backend/src/test/java/com/elogistic/backend/workflow/internal/web/SettlementReadBinding.java)
  trong host TEST với `SettlementReadBinding read = adapter::settlement;`,
  trong đó `adapter` là `IsolatedReconciliationRead`. Truyền cùng `read` vào
  preview, history và receipt. Bộ nối kiểm `READ` không có khóa lệnh trước
  khi chuyển đúng tổ chức, phiên và callback gốc sang Identity. Khi tra
  biên nhận, vẫn gửi khóa gốc trong header `Idempotency-Key` để đối chiếu lệnh. Nối riêng
  `adapter::prepare`, `adapter::approve`, `adapter::payout` vào ba controller
  ghi tương ứng. Còn kiểm phiên qua HTTPS với dữ liệu PG18 của cùng tổ chức.
  Không bật target chung.

**Finance Web · Đối soát COD → Dự tính quyết toán kỳ đã chốt hoặc Quyết toán và lịch sử chi.**
Dùng lại màn hình [FIN-04](https://github.com/phamquoainam/logistics-capstone-project/pull/230)
tại `/finance/reconciliation` trên HTTPS. Chỉ trong bản dựng TEST, đặt
`VITE_RECONCILIATION_READ=TEST`, `VITE_RECONCILIATION_ORGANIZATION_ID` đúng tổ chức
và bật riêng `VITE_SETTLEMENT_PREVIEW=TEST` để xem dự tính hoặc
`VITE_SETTLEMENT_HISTORY=TEST` để tra lịch sử. Mặc định ẩn cả hai.
Không cần bật quyền chốt kỳ. Dự tính chỉ đọc số liệu của kỳ đã chốt, kiểm
tổng COD trừ khấu trừ theo VND nguyên và phân biệt số âm cần kiểm tra, số 0
không phát sinh lệnh chi và số dương dự kiến. Không hiển thị là đã chi.
Ngày 19/12, 559 kiểm thử Web đạt (log `9C557631016D`), TypeScript, ESLint
trên các tệp thay đổi và build Customer đạt. Chromium với HTTP mô phỏng ở
1366, 390 và 320 px kiểm số tối đa, âm, 0, dương, đổi ngày, 503 và thử lại,
403 và hết phiên. Còn nghiệm thu qua HTTPS với nguồn Finance có dữ liệu.
Cấu hình chỉ chọn đích truy vấn, máy chủ kiểm quyền hiện hành. Chọn ngày nghiệp vụ,
tra cứu và đối chiếu các vận đơn, khấu trừ và lịch sử theo giờ Việt Nam.
[Web](../../../app/frontend/web/src/customer/settlement-history.ts) kiểm tổng theo VND
nguyên, mã chứng từ duy nhất, trình tự sự kiện và biên nhận kết quả chi.
Đổi ngày, ẩn trang hoặc mất quyền phải bỏ kết quả cũ. Chỉ tra lại theo yêu cầu
của người dùng. Khi có lịch sử, có thể bật riêng `VITE_SETTLEMENT_APPROVE=TEST`
và `VITE_SETTLEMENT_PAYOUT=TEST` trong bản dựng TEST, mặc định đều tắt.
Người duyệt và người chi đăng nhập bằng hai danh tính độc lập, đọc lại đúng
ngày, đối chiếu vận đơn và khoản trừ trước khi xác nhận. Mỗi lệnh dùng dấu
gốc, biên nhận và revision vừa đọc. Chỉ duyệt bản đã lập, chỉ yêu cầu chi
bản đã duyệt có số ròng dương. Khi chưa rõ kết quả hoặc đang chờ chi,
tra lệnh gốc trong cùng tab, không phát lệnh thay thế. Chỉ hiện đã chi khi
có kết quả SUCCEEDED cùng biên nhận kết quả. Máy chủ luôn kiểm quyền ghi,
tách nhiệm vụ, phiên bản và phân bổ hiện hành đến commit.

Bản đọc chi tiết phải kiểm tra `BusinessWorkspaces.Scope` trước và sau khi đọc.
Chỉ nhận đúng tổ chức, membership và phiên bản quyền ban đầu. Kiểm
`permits("cod.statement.read", null)` cho toàn tổ chức. Theo
[FIN05-STATEMENT-SCOPE-TEST-1](https://github.com/phamquoainam/logistics-capstone-project/pull/231#issuecomment-7888959064),
chỉ bộ thử PostgreSQL cô lập nạp thêm [V98.6](../../../app/backend/src/test/resources/merchant-statement-migration/V98_6__merchant_statement_read_scope.sql).
Migration chỉ mở rộng điều kiện kiểm tra của V35 cho phạm vi ORGANIZATION
với `facility_id` rỗng. Không thay ACL, quyền mặc định hay giới hạn vai trò.
Chủ fixture TEST cấp và thu hồi riêng trên membership đang có `dashboard.read`,
ghi phiên bản, biên nhận và audit dưới cùng khóa với bên đọc.
`JdbcBusinessWorkspaces` chỉ nhận quyền này trong TEST. Sau thu hồi, cùng
phiên vẫn đọc được dashboard nhưng không còn quyền sao kê. Chưa bật trên
môi trường dùng chung.

Finance chiếu dòng vận đơn và tham chiếu khoản trừ được phép từ phân bổ đã chốt.
Chỉ hiển thị đã chi khi biên nhận thành công khớp đúng lệnh và quyết toán.
Khi duyệt, Finance phải giữ `source_digest` của phân bổ đã kiểm dưới khóa.
Bản kê đối chiếu SHA-256 phiên bản `DEC-19/settlement/v2` trên tổ chức, kỳ,
ngày, dấu xác minh kỳ đã chốt, toàn bộ dòng khớp và chứng từ khấu trừ kèm
phiên bản, số đã trả, đã trừ và số được duyệt. Dấu xác minh gắn cả mã, phiên bản
và kết quả kiểm soát của tổ chức và từng nghĩa vụ, kể cả khoản đang bị giữ.
Nếu kiểm soát thay đổi sau khi xem trước, cần xem lại trước khi lập quyết toán.
Không dùng lại bản xem trước v1. Phiên bản HTTP vẫn là v1.
Sắp theo mã nghĩa vụ và mã khoản phí trước khi tính. Cùng số ròng không đủ
để dùng lại lần duyệt hoặc kết quả chi khi một chứng từ thay đổi.
Không nhận dấu xác minh từ trình duyệt làm căn cứ cấp quyền.
Số ròng bằng 0 không có lệnh chi. Thiếu nguồn kết quả khác với chưa khởi tạo lệnh.
Chỉ hai POST Customer có controller SOURCE/TEST. Cờ `finance.merchant-statements.enabled`
mặc định tắt, cần profile `customer`, rollout `SANDBOX`, môi trường pilot `TEST`
và provider `MerchantStatementReads` trong cùng giao dịch. Dùng guard Customer
hiện có, HTTPS, Origin, CSRF và phiên hiện hành. Không query, không lưu cache.

Customer Business → Bản kê COD tại `/merchant/{organizationId}/statements`.
Menu chỉ hiện trên HTTPS khi bản dựng bật `VITE_MERCHANT_STATEMENTS=TEST`
và ngữ cảnh doanh nghiệp trả quyền riêng. Đây là tín hiệu điều hướng, không
đưa vào danh sách cấp quyền Team. Mỗi lần đọc vẫn kiểm quyền trên máy chủ.
Chọn ngày Việt Nam để tra kỳ rồi đối chiếu chi tiết. Thay ngày phải xóa
kết quả cũ. Kỳ và tổng tiền phải khớp giữa hai lần đọc, trạng thái chi
có thể tiến triển. Không hiển thị số ròng như xác nhận đã nhận tiền.

- `/list` nhận `{"businessDate":"2026-12-01"}`. Trả danh sách tóm tắt của ngày
  đã chọn, tối đa một kỳ theo DEC-19. Chỉ trả danh sách rỗng khi đã xác minh
  không có bảng kê. Mỗi dòng có `organization`, `settlement`, `businessDate`,
  `grossVnd`, `deductionsVnd`, `netVnd`, `payment`. Tiền là chuỗi số nguyên VND.
- `/detail` nhận `settlementId` dạng UUID trong JSON. Trả `summary` và hai danh
  sách `shipments`, `deductions` với `reference` và `amountVnd` cho từng dòng.
  Trạng thái có thể là `NOT_REQUIRED`, `APPROVED`, `AWAITING_RESULT`, `FAILED`
  hoặc `PAID`. Không dùng trạng thái chờ để cho phép phát lệnh chi thay thế.
- HTTP 400 khi sai dữ liệu, 401 khi phiên không hợp lệ, 403 khi sai Origin,
  404 khi không tìm thấy hoặc ngoài phạm vi, 503 khi thiếu nguồn.
  Phiên thật, nguồn kết quả chi, biên nhận được phép công bố và lịch sử vẫn chờ tích hợp.

**19/12 · Đọc bản kê đã duyệt trong TEST.**
[JdbcMerchantStatementReads](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcMerchantStatementReads.java)
dùng giao dịch READ COMMITTED của Customer và khóa đọc theo tổ chức của FIN-04.
Kiểm lại quyền theo tổ chức trước và sau khi đọc. Bản vừa lập chưa hiện với
Merchant. Khi đã duyệt, đối chiếu kỳ đã chốt, đúng phiên bản kiểm soát lúc lập,
toàn bộ dòng đã xem xét và chứng từ khấu trừ với mã băm gốc. Chỉ các khoản
được phân bổ mới hiện trên bản kê. Thay đổi hold sau đó không sửa lịch sử.

Một lệnh chi đang chờ cho kết quả `AWAITING_RESULT`. Khi nhật ký ghi kết quả,
`SettlementStatement.Results` phải cung cấp biên nhận độc lập khớp tổ chức,
quyết toán, lần chi, khóa gốc, số VND và kết quả. Thiếu hoặc sai bằng chứng
thì trả 503. Không tự đăng ký bean hay dùng kết quả mô phỏng trong trình đọc.
H2 kiểm các trạng thái bản kê bằng dữ liệu kiểm thử. PostgreSQL 18 cô lập
mới kiểm giao dịch chỉ đọc trên nguồn rỗng và đổi phạm vi khi đọc. Còn kiểm
kỳ có chứng từ thật qua Customer HTTPS, Web và PostgreSQL trước nghiệm thu.

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Settlement
- payout test adapter
- merchant read model

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/019-cod-reconciliation-merchant-settlement/spec.md); reuse: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [PilotObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java) · [BusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/BusinessObligations.java) · [JdbcBusinessObligations.java](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcBusinessObligations.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Ràng buộc hiện tại.** [SettlementCalculation](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/SettlementCalculation.java)
đối chiếu từng Shipment, nghĩa vụ và số VND với cùng kỳ đã chốt. Kiểm trạng thái
chặn theo từng khoản và toàn tổ chức riêng biệt. Khoản trừ phải có phê duyệt
chưa dùng và đủ số dư sau các lần thanh toán, khấu trừ trước.
[SettlementPayout](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/SettlementPayout.java)
phân biệt chưa chi đã xác minh, yêu cầu đang chờ và kết quả có chứng từ.
Thử lại khi chưa rõ kết quả chỉ dẫn tới tra cứu lệnh gốc.

[CodSettlementAccess](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/CodSettlementAccess.java)
ràng buộc thao tác với đúng tổ chức, phân công hữu hạn, phiên bản và khóa gốc khi ghi.
Trước khi xử lý lệnh chi hoặc replay, Identity phải xác minh người duyệt từ chứng từ
đã khóa và người thực hiện là hai người khác nhau. Không gửi mã người gốc sang Finance.
Kiểm lại quyền trước khi trả kết quả và giữ bảo vệ riêng của issuer tới commit.

[JdbcSettlementPeriod](../../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcSettlementPeriod.java)
đọc kỳ FIN-04 đã đóng cho đúng tổ chức trong giao dịch READ COMMITTED do Identity xác thực.
Giữ khóa chung của tổ chức, kiểm mốc ngày nghiệp vụ, số dòng, tổng VND và nghĩa vụ gốc.
Chọn quyết định mới nhất cho tổ chức và từng khoản khớp trước khi xét hạn hiệu lực.
Kiểm lại quyết định trước commit. Thiếu nguồn phân bổ hoặc chứng từ khấu trừ thì
dừng tính. Kết quả xem trước không cấp quyền ghi hoặc chi.

Khi chuẩn bị lập mới sau khi đã kiểm khóa lệnh gốc, `requirePreparation`
yêu cầu nhiệm vụ PREPARE đúng tổ chức và khóa, giao dịch cho phép ghi và
khóa độc quyền tổ chức trước khi đọc lại toàn bộ nguồn. Đổi kỳ hoặc chứng từ
dù giữ nguyên số ròng thì phải kiểm lại. Số âm dừng, số 0 không tạo lệnh chi.
Bước kiểm này chưa ghi phân bổ và không thay thế tra cứu lệnh đã hoàn tất.

[Kiểm tra quyền chi tách nhiệm vụ](https://github.com/phamquoainam/logistics-capstone-project/pull/231#issuecomment-7844167036)
và kiểm tra đọc kỳ dùng phiên có chữ ký trong TEST cô lập. PostgreSQL 18 V97.2
đã từ chối kỳ chưa có, sai tổ chức và phân công đã thu hồi. Còn phải kiểm chứng
kỳ có dữ liệu thật, nguồn khấu trừ, phân bổ duy nhất và chứng từ chi trên PostgreSQL.


## 8. Implementation plan & Docker Compose

1. Đối chiếu code/evidence hiện có và thực hiện mục 7; không viết lại phần đã đạt.
2. Chuẩn bị contract và dữ liệu đầu vào; triển khai business logic + persistence + API, sau đó nối UI/consumer (có thể làm song song).
3. Chạy test liên quan, khởi động môi trường dev/test bằng `docker compose up -d`; dùng build/recreate service thay đổi khi cần, xác minh revision và readiness. Chi tiết lệnh ở [RUNTIME-TESTING](../RUNTIME-TESTING.md).
4. Thao tác thật qua website đúng Portal/menu/role; kiểm UI, DevTools/API, PostgreSQL.
5. PR + required CI, merge hợp lệ, kiểm lại luồng bị ảnh hưởng trên actual develop. Không rebuild toàn bộ stack sau mỗi chỉnh sửa nhỏ nếu không cần.

## 9. Test cases — runtime acceptance

**Dữ liệu:** test account đúng scope và account đối chứng; tạo upstream bằng luồng nghiệp vụ thật hoặc fixture chỉ cho scoped tests. Kịch bản U01 dưới đây giữ phạm vi liên module của V2; nếu có read-back downstream chưa sẵn sàng, kiểm output của task trước và kiểm downstream tại increment/milestone ghi ở mục 2. Không tick parent DONE nếu tiêu chí bắt buộc của parent còn thiếu.

| Case | Precondition | Steps / input | Expected result |
|---|---|---|---|
| FIN-05-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Đối soát FIN-04 đã khớp; tạo statement, thực hiện quy trình sandbox/ghi nhận kết quả test được phép, xem Merchant Finance. | Net payable đúng nguồn, không settlement trùng, thất bại giữ nghĩa vụ chưa trả. |
| FIN-05-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ khoản eligible được chọn; payout fail giữ trạng thái đúng; quyền Merchant giới hạn org; Không đánh dấu Paid từ payout request; không thêm chart doanh thu |
| FIN-05-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Net payable đúng nguồn, không settlement trùng, thất bại giữ nghĩa vụ chưa trả. |
| FIN-05-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Net payable đúng nguồn, không settlement trùng, thất bại giữ nghĩa vụ chưa trả; không tạo thêm side effect khi chỉ đọc. |
| FIN-05-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Payout test fail | Không PAID/settled giả |
| FIN-05-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Kỳ chưa đối soát hợp lệ | Không tạo settlement trái policy |
| FIN-05-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Replay payout | Không chuyển tiền hai lần |
| FIN-05-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Merchant khác xem statement | Không lộ dữ liệu |

**Toàn bộ negative coverage gốc cần bảo toàn:** Payout test thất bại, kỳ chưa khớp, replay và Merchant khác; không PAID giả.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Không settlement hai lần.
- [ ] Payout lỗi không ghi PAID.
- [ ] Merchant chỉ xem kỳ của mình.
- [ ] Net payable đúng nguồn, không settlement trùng, thất bại giữ nghĩa vụ chưa trả.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#fin-05).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

**Nguồn cặp đối chứng TEST, 21/12/2026:** `ReviewedFreightCharges.installCommittedBalances`
chỉ đăng ký trước khi host khởi động, khi cấu hình settlement TEST đã bật rõ và chưa
có nguồn số dư khác. Reader gắn đúng Organization/Shipment, lấy số tiền từ BALANCE
đã commit, nối CONTROL/COVERAGE còn hiệu lực và kỳ MATCHED cùng biên nhận thu/nộp/đếm.
Không tạo chứng từ, suy số dư từ UNPAID, tự duyệt hoặc cấp quyền. Giữ roster độc lập,
khóa tổ chức đến commit và kiểm lại cặp chứng từ trước commit. Chưa có cặp chứng từ
độc lập hợp lệ thì UNAVAILABLE. 51 `SettlementPeriodTests` PASS là query/component
evidence; không thay genuine PG/Android/Finance acceptance, required CI hoặc Full DoD.

## 12. Common gotchas

> [!TIP]
> Không dùng giao dịch ngân hàng thật; nếu chưa có policy settlement chỉ hoàn tất phần chuẩn bị, không claim payout.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
