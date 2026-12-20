# Design 019 — cod-reconciliation-merchant-settlement

DESIGN_CANDIDATE / runtime NOT_IMPLEMENTED. [Spec](spec.md), [tasks](tasks.md).

### Quyền đối soát R24 trong TEST

Ngày 18/12/2026 Nam duyệt [FIN04-RECON-ISOLATED-1](https://github.com/phamquoainam/logistics-capstone-project/pull/230#issuecomment-7830501627)
theo [phạm vi của Identity](https://github.com/phamquoainam/logistics-capstone-project/pull/230#issuecomment-7830411404).
[CodReconciliationAccess](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CodReconciliationAccess.java)
được cấp cho đúng giao dịch, phiên FINANCE, actor và phiên bản nhiệm vụ hữu hạn trên
một Organization. `READ` cần `COD_RECONCILIATION_READ`, `CLOSE` cần thêm
`COD_RECONCILIATION_CLOSE`. Không cấp quyền từ tên chức danh hay từ Station.
`requireCurrent` trả đúng Assignment đang có hiệu lực. Finance xác minh toàn bộ
tập nguồn sau khóa và đối chiếu Cashier từng biên nhận. `requireDistinct` nhận
danh sách account thu, nộp, đếm đã loại trùng và sắp xếp, kể cả dòng lệch.
Issuer kiểm người gốc với người chốt, quyền và phiên bản tới commit.
Không nhận danh sách từ trình duyệt, không chuyển mã người gốc qua API.

Các POST JSON dưới `/api/v1/finance-operations/organizations/{organizationId}/reconciliation`
gồm `/preview`, `/exceptions`, `/history`, `/receipt` chỉ đọc, `/close` chốt.
Mặc định tắt, HTTPS, CSRF, no-store, không query. Receipt đúng người, khóa gốc,
nội dung và quyền hiện hành. Giới hạn ở kỳ, ngày, tham chiếu vận đơn,
chứng từ, tiền và mã lý do theo quyền. Kỳ có thể chốt với dòng bị loại,
chưa khớp hoặc đang tranh chấp. Không coi dữ liệu thiếu là 0 hay đủ điều kiện.
Không tự xử lý lệch, không payout. Chỉ cho phép ba bảng TEST trong đề xuất.

`/preview` nhận duy nhất `businessDate` (YYYY-MM-DD) trong JSON. Bật riêng
`finance.reconciliation.preview.enabled=true` trên TEST/SANDBOX và
`VITE_RECONCILIATION_PREVIEW=TEST` trên Web HTTPS đã cấu hình đọc R24.
Dùng chứng thực READ theo tổ chức trong giao dịch gốc. Kiểm lại sổ sau khi
nguồn nghiệp vụ đối chiếu chứng từ. Nếu thiếu nguồn, kỳ đã chốt hoặc sổ thay
đổi thì dừng. Kết quả gồm `businessDate`, `lineCount`, `matchedCount`,
`matchedVnd` (chuỗi VND nguyên) và `snapshotDigest` (SHA-256 hex).
Số tạm khớp không phải số được phép chi. Digest chỉ nhận diện đầu vào đã xem.
Khi chốt phải đọc lại nguồn, xác minh quyền CLOSE, phiên bản, các bên liên quan
và phân tách nhiệm vụ đến commit. Xem trước không ghi chứng từ hoặc giữ chỗ.

### Chứng từ giao của khoản đã thu

Trong cùng giao dịch READ_COMMITTED, `JdbcReconciliationSources` đọc từ
`finance.cod_collection_item` và chỉ phát bằng chứng trong lời gọi hiện hành.
`ReconciliationDeliveryBridge` chuyển ràng buộc nội bộ sang
`CodReconciliationDeliveryReads.requireCollected`. Orders đối chiếu toàn bộ
kiện của Booking với từng cặp lần giao và POD, cùng tổ chức, vận đơn, nghĩa vụ,
nhóm giao, người giao, trạm, phiên bản phân công và lần xuất. Không dùng phiên
CONFIRM của Courier để đọc thay R24. Không trả danh tính, ảnh hay vị trí lưu trữ.

Với mỗi kiện, giữ riêng `delivery_pod_evidence.accepted_at` và `created_at`.
Đối với Delivery dùng `delivery_attempt.occurred_at` và mốc ghi muộn hơn giữa
`delivery_attempt.created_at` với `terminal_delivery_revision.created_at`.
Tính theo kiện cuối cùng đã giao và mốc ghi cuối cùng của toàn bộ tập kiện.
Chứng từ tới đúng cutoff chuyển sang kỳ sau. Thiếu nguồn, lệch tập kiện, sai
chứng từ hoặc thay đổi trong khi đọc phải chặn. Orders tự kiểm lại trước commit.
Chỉ ghép trong TEST có V74/V91. Không tự đăng ký bean. Kiểm tra tài chính theo V97.1 bên dưới. Không tự gán CLEAR.

Để kiểm tra trước khi chốt kỳ, host TEST cô lập có V96.2 và V97.2 nhập
`com.elogistic.backend.testsupport.ReconciliationPreviewTestHost` từ `src/test`.
Host dùng chung một DataSource với giao dịch R24, profile customer, identity,
postgres, chính sách đọc Delivery đã lưu của Orders và cấu hình preview ở trên.
Chỉ nhận đúng một nguồn cho mỗi loại chứng từ đã thu và chưa thu. Thiếu,
trùng hoặc hết hiệu lực nguồn thì dừng. Bộ ghép cung cấp `CodReconciliationPreview`
theo ngày Việt Nam, không cấp phiên, đăng ký controller, bật ghi hay đóng kỳ.
Kiểm tra mapping bằng H2 vẫn cần đối chiếu với chứng từ thật trên PostgreSQL.

Với khoản chưa thu, Finance đối chiếu nghĩa vụ V91 và khóa Booking gốc trong
giao dịch R24. `ReconciliationDeliveryBridge.pending` ghép `JdbcPendingCodDeliveries`
để so tập kiện từ Booking và biên nhận Organization. Khóa chia sẻ theo thứ tự
ID kiện của V71 trước khi đọc lại. Từng kiện phải có đúng revision 1 NONE còn
hiệu lực thuộc nguồn hiện hành, cùng vận đơn và khóa Booking. Khi có chứng từ
giao, POD, nhóm giao COD mâu thuẫn hoặc nguồn không đầy đủ thì dừng. Kiểm lại
nguồn của Orders trước commit. Finance vẫn phải kiểm soát kỳ, khóa nghĩa vụ,
quyền và chứng từ độc lập trước bất kỳ thao tác ghi nào.

### Kiểm tra tài chính trước chốt kỳ

Trong SOURCE/TEST cô lập, FIN04-CONTROLS-ISOLATED-1 dùng
[V97.1](../../app/backend/src/test/resources/cod-reconciliation-migration/V97_1__cod_control_revision.sql).
Finance đọc cùng lúc quyết định mới nhất của tổ chức và từng nghĩa vụ. Phải có cả
hai cấp, đúng DEC-19, đã commit và còn hiệu lực. Thiếu hoặc mâu thuẫn thì dừng.
Chứng từ hết hạn không làm sống lại phiên bản cũ. Không khởi tạo khi đọc.

Giữ riêng các cờ tranh chấp, giữ tiền và hạn chế. Chỉ đối chiếu khớp khi cả hai
cấp đều cho phép trước cutoff. Một quyết định cấp nghĩa vụ không chặn khoản khác.
Digest gắn cả hai mã phiên bản bất biến. Kiểm lại trên cùng kết nối trước commit.
Khi chốt, Identity kiểm tra độc lập với cả người xác minh và người thu, nộp, đếm.
Khi tra lại lệnh CLOSE, dùng quyết định của thời điểm chốt và quyền hiện hành.
Nguồn xác thực chứng từ và quyền ghi của người được giao hồ sơ vẫn cần ghép riêng.

<a id="fin-e-evidence-test-1"></a>
#### Nguồn đối chứng cho lô E mới trong TEST cô lập

FIN-E-EVIDENCE-TEST-1 dùng [V98.7](../../app/backend/src/test/resources/cod-review-migration/V98_7__cod_review_evidence.sql)
sau V91 trong bản ghép TEST. Chỉ chủ phiên TEST ghép khi có chứng từ thật.
Không đăng ký bean mặc định, mở HTTP, cấp IAM, ghi hồi tố hay thay ACL bảng cũ.

- Khi ghi nghĩa vụ COD, Finance gọi `JdbcCodReviewEvidence.bindFresh` trong cùng
  giao dịch Booking. Chứng từ COVERAGE phải xác nhận từ đầu nguồn Finance duy nhất
  bao quát thu cước, điều chỉnh, khấu trừ, hạn chế và tranh chấp của đúng tổ chức,
  vận đơn và nghĩa vụ. Thiếu chứng từ thì rollback. COVERAGE không xác nhận số dư
  hoặc kết luận không có tranh chấp.
- `Source` là cổng nội bộ của Finance. Nguồn giữ khóa và kiểm chứng từ, người
  được giao hồ sơ, phiên bản, danh tính gốc cùng các bên tham gia đến commit.
  Dùng cùng người đối chứng độc lập cho CONTROL và BALANCE với hai chứng từ,
  hai kết quả và khóa lệnh riêng. Không dùng UNPAID, truy vấn rỗng hay dữ liệu
  do trình duyệt khai để suy ra kết quả. Chỉ ghi BALANCE sau CONTROL còn hiệu lực
  và không có chặn. Đối chiếu đúng cước VND từ nghĩa vụ cước gốc, cùng
  vận đơn, tổ chức và Quote. Việc ghi số dư không tự duyệt khấu trừ.
- Bản ghép E phải truyền kho đối chứng cho cả `JdbcControlRevisions` và
  `JdbcReconciliationSources`. Kiểm chứng từ đã commit của đúng ngày và nghĩa vụ
  khi đọc, kiểm lại trước commit. REVOKE chặn tái sử dụng cả cặp, giữ lịch sử và
  không sửa kỳ đã đóng. Vẫn cần quyết định cấp tổ chức, đủ POD, thu, nộp, đếm,
  cutoff và kiểm tra phân quyền riêng ở mỗi bước theo DEC-19.
- Bản ghép E bật `shipping.pilot.cod-review-coverage-enabled=true` khi
  đã có đúng một `JdbcCodReviewEvidence` trên DataSource của Booking trong
  TEST, với `customer.rollout=SANDBOX`. Cấp cùng instance cho adapter
  `FreshCoverage`, kiểm soát nghĩa vụ và `ReconciliationPreviewTestHost`.
  Bản xem trước từ chối khởi động nếu thiếu hoặc trùng kho đối chứng.
  Khi tắt cờ, không truyền kho và giữ luồng trước V98.7. Đọc lại sau khi
  thu hồi phải dừng. Xem trước không cấp chứng từ hay tự đóng kỳ.
- Dùng `CodReviewEvidencePostgresCases` trong bản ghép V91 với fixture TEST
  của Booking hai kiện. Kết quả dùng chứng từ đối chứng thử nghiệm chỉ kiểm tra
  persistence và ràng buộc. Nghiệm thu E cần nguồn độc lập và phiên Finance thật.

#### Ghi và tra quyết định kiểm soát R24

Trong TEST cô lập, `finance.reconciliation.controls.enabled` mặc định tắt.
Dưới `/api/v1/finance-operations/organizations/{organizationId}/reconciliation/controls`,
POST `/record` thực hiện CONFIRM. Khi mất phản hồi, POST `/receipt` thực hiện RECEIPT
với cùng `Idempotency-Key` UUID và đúng nội dung gốc. Cả hai dùng HTTPS, phiên
FINANCE, Origin và CSRF hợp lệ, không có query. JSON chỉ có `caseId`, `caseRevision`,
`evidenceId`, `evidenceVersion` (mã UUID và phiên bản nguyên dương).

Identity phát `CodCaseAccess` cho READ và `COD_CONTROL_RECORD` trên chính tổ chức
và hồ sơ được phân công hữu hạn. Khi ghi hoặc tra biên nhận, tài khoản do
Identity xác nhận phải trùng với người đối chứng trong chứng từ nguồn đã khóa.
Mã người đối chứng chỉ lưu chuyển trong Finance, không nhận từ HTTP.
Quy tắc này áp dụng cả khi hai tài khoản cùng có quyền trên hồ sơ.
Finance khóa và xác thực chứng từ độc lập,
lấy phạm vi, phiên bản trước, ba cờ, hạn và đủ người tham gia để kiểm tra
tách nhiệm vụ. Cả hai giữ kiểm tra riêng đến commit trong cùng giao dịch.
Thiếu một nguồn thì chặn. Không nhận cờ hoặc danh sách người tham gia từ Web.

HTTP 200 chỉ trả `id`, `revision`, `recordedAt` và `blocked` của quyết định đó,
với `Cache-Control: no-store`. Tra cứu không ghi và không trả bản chưa commit.
Đầu vào sai trả 400, từ chối quyền trả 403, đổi nội dung với cùng khóa trả 409,
nguồn hoặc kết quả chưa xác định trả 503. Không suy ra điều kiện chi từ biên nhận.

Khi tra cứu, phải kiểm lại quyền và kết nối của giao dịch gốc trước khi trả
kết quả, kể cả khi không tìm được chứng từ đã chốt hoặc nội dung không khớp.
Nếu quyền đã bị thu hồi, không tiết lộ sự khác biệt giữa hai trường hợp này.

### Chốt kỳ và tra lại biên nhận của R24

Trong TEST cô lập, `ReconciliationCloseHttp` chỉ nhận POST tại
`/api/v1/finance-operations/organizations/{organizationId}/reconciliation/close`
khi bật `finance.reconciliation.close.enabled=true` và có đủ dependency.
Gửi qua HTTPS với phiên FINANCE, CSRF, `Idempotency-Key` UUID và JSON gồm
`businessDate` cùng `snapshotDigest` SHA-256 chữ thường từ lần xem trước.
Mã xem trước gắn với người thực hiện, tổ chức, mã và phiên bản phân công.
Nếu thay đổi người chốt hoặc phân công trước khi gửi lệnh, người có quyền
chốt phải xem lại cùng kỳ bằng phiên của mình. Dù số tiền không đổi, máy chủ
từ chối mã cũ trước khi ghi kỳ. Quyền đọc không cấp quyền chốt.
Không gửi số tiền hay line items. Nếu mất phản hồi, gọi `/receipt` với khóa
và nội dung gốc. Không tự gửi lại lệnh ghi. Phản hồi không được lưu cache.
Trả 400 với đầu vào sai, 403 khi quyền bị từ chối, 409 khi xung đột và 503
khi không thể xác minh nguồn hoặc kết quả.

`CloseAdmission` phải cấp chứng minh CLOSE hiện hành cho đúng tổ chức và
duy trì kiểm tra đến commit trên cùng kết nối READ COMMITTED. Trong giao
dịch này, `JdbcReconciliationClose` khóa theo mã lệnh của người thực hiện,
tổ chức, nghĩa vụ, ca và khoản thu. Đọc lại sau khi khóa, kiểm cutoff,
tách người thực hiện khỏi bên thu, nộp và đếm, so digest trước khi ghi
kỳ và từng dòng V97. Kiểm lại nguồn trước commit, loại đúng kỳ đang tạo
khỏi phép so. Gặp lỗi phải rollback. Tra lệnh đã chốt vẫn kiểm quyền và
tách nhiệm vụ. Chênh lệch V96 có chứng từ chỉ được mở hồ sơ, chưa xử lý
hoặc chi trả. Chưa đăng ký bộ ghi mặc định. Còn thiếu chứng từ kiểm soát thật,
quyền R24 và nghiệm thu đồng thời trên PostgreSQL.

### Kiểm tra lưu trữ và khóa kỳ trong TEST

[V97](../../app/backend/src/test/resources/cod-reconciliation-migration/V97__cod_reconciliation.sql)
chỉ nằm trong test. Khi ghép đủ V91, V96, V96.1 và V96.2, gọi
`CodReconciliationPostgresCases.verify(POSTGRES)` từ bộ kiểm thử PostgreSQL cô lập.
Đối chiếu ACL trước và sau nâng cấp, số dòng, tổng khớp và rollback khi thiếu dòng.
Mỗi nghĩa vụ chỉ được khớp một lần xuyên kỳ. Dòng bị loại giữ nguyên lý do và
dữ liệu còn thiếu. Khóa Organization trước rồi khóa từng nghĩa vụ theo thứ tự ổn định.
Trước khi chốt phải có nguồn xác thực giao hàng, POD, hold, tranh chấp và quyền
đến commit. Chưa có những nguồn này thì không cấp kết quả đủ điều kiện.

Khoản thiếu cần chứng từ nộp bổ sung do Courier nộp và Cashier ghi số thực nhận.
Khoản thừa cần chứng từ trả đúng người và xác nhận của người nhận. Chỉ R24
được giao hồ sơ, độc lập với tất cả người thu, nộp, đếm và lập chứng từ sửa sai,
mới được xác nhận xử lý. V97 chỉ mở hồ sơ từ sai lệch có bằng chứng ở V96.
Quyền chốt kỳ không cấp quyền giải quyết. FIN04-CORRECTION-ISOLATED-1 giới hạn
[V97.2](../../app/backend/src/test/resources/cod-reconciliation-migration/V97_2__cod_discrepancy_correction.sql)
ở TEST cô lập. Thiếu tiền cần đúng Courier nộp đủ phần thiếu và Cashier xác nhận.
Chỉ trả thừa khi xác minh tiền thuộc người nộp và chính người đó xác nhận đã nhận
đủ. Sau hai chứng từ độc lập, R24 phải xác minh trước khi ghi RESOLVED. Khoản này
chỉ được xét khớp trong kỳ đủ điều kiện tiếp theo. Giữ nguyên số đếm gốc và kỳ cũ.
Cấm xóa nợ, tự bù trừ hoặc suy ra MATCHED. Chưa kích hoạt API ghi.

#### Xác nhận từng bước sửa lệch COD

Chỉ TEST cô lập, mặc định tắt `finance.reconciliation.corrections.enabled`.
[CodCorrections](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CodCorrections.java)
dùng chung cho hai tuyến HTTPS, không query, không cache. Mỗi tuyến cần phiên gốc,
quyền đọc và phân công hiện hành đúng hồ sơ, đúng trạm, kiểm lại đến commit.

- `/api/v1/courier/sites/{stationId}/remittances/corrections` dùng phiên Courier,
  `COD_CORRECTION_COURIER`. Courier gốc nộp thiếu (`SUBMIT_SHORTAGE`) hoặc
  xác nhận nhận lại khoản thừa đã trả (`ACK_EXCESS`).
- `/api/v1/finance-operations/sites/{stationId}/remittances/corrections` dùng
  phiên FINANCE, Origin, CSRF và `COD_CORRECTION_CASHIER`. Cashier đúng ca ghi
  nhận tiền bổ sung (`ACCEPT_SHORTAGE`) hoặc trả thừa (`ISSUE_EXCESS`).

POST `/preview` không dùng khóa. Khi đã biết hồ sơ, gửi `caseId` UUID và
`caseRevision` bằng 1. Riêng Courier có thể gửi duy nhất `collectionId` UUID
từ dòng lịch sử đã kiểm đếm của FIN-03. Không gửi lẫn hai dạng hoặc tự dùng
mã khoản làm mã hồ sơ. Máy chủ lấy tham chiếu từ nhiệm vụ PREVIEW hữu hạn
của đúng phiên và trạm. Thiếu hoặc mơ hồ thì trả 503. Tham chiếu này chỉ
giúp tìm hồ sơ. Identity phải phát lại proof đúng hồ sơ. Finance kiểm dưới
khóa từ khoản thu qua người nộp, trạm, kết quả đếm V96, sai lệch và hồ sơ
V97 đang mở. Thiếu hồ sơ hoặc chưa đến bước của Courier không cho phép ghi.
HTTP 200 trả `caseId`, `caseRevision`, `collectionId`, `differenceVnd` nguyên dương và
`step`. Chỉ sau thao tác xác nhận thực tế, POST `/confirm` gửi lại đúng năm
trường kèm `Idempotency-Key` UUID. Nếu mất phản hồi, POST `/receipt` với cùng
khóa và JSON, kể cả sau đóng ca khi còn quyền. Cả hai trả đúng `item` gồm năm
trường trên, `receiptId` và `recordedAt` UTC. Không dùng khóa của bước kia.
Sai đầu vào trả 400, sai quyền 403, xung đột 409, chưa xác minh được trả 503.
Kết quả chưa rõ thì giữ hồ sơ mở và tra chứng từ gốc, không gửi lệnh mới.

`JdbcCodCorrections` kiểm số tiền V96, thứ tự hai biên nhận, người thực hiện và
phiên bản ca trong cùng giao dịch READ COMMITTED của issuer. Cần ghép nguồn
chứng từ thực tế độc lập và đối chiếu chủ tiền thừa. Hai biên nhận không tự
giải quyết hồ sơ hoặc sửa tổng kỳ cũ. R24 giải quyết ở bước riêng.

#### Xác minh sửa lệch và giải quyết hồ sơ

Trong TEST cô lập, dưới `/api/v1/finance-operations/organizations/{organizationId}/reconciliation/exceptions`,
POST `/resolve` yêu cầu READ và `COD_DISCREPANCY_RESOLVE` trên hồ sơ được giao.
Cờ `finance.reconciliation.resolution.enabled` mặc định tắt. Tách hai đường
này khỏi bộ lọc chỉ đọc. Phiên FINANCE qua HTTPS, Origin và CSRF hợp lệ,
không query, không cache. JSON chỉ gồm `caseId`, `caseRevision` bằng 1 và
`correctingReceiptId` của bước thứ hai. Gửi khóa UUID trong `Idempotency-Key`.

Máy chủ kiểm hai biên nhận đã commit cùng khoản, ca và số tiền với chứng từ
gốc. Identity phải xác minh R24 độc lập với cả người thu, nộp, đếm và sửa lệch.
Ghi phiên bản 2 RESOLVED đúng một lần. HTTP 200 chỉ trả `caseId`, `revision`,
`receiptId`, `recordedAt`. Mất phản hồi thì chỉ POST `/receipt` bằng khóa và
nội dung gốc với quyền hiện hành. Cùng quy tắc 400/403/409/503 như sửa lệch.
Số dư kỳ cũ và kết quả đếm giữ nguyên. Ở kỳ tiếp theo, Finance đối chiếu
hai biên nhận sửa lệch với khoản nộp, trạm, ca và số chênh gốc. Cả hai biên nhận
và quyết định R24 phải đã commit trước mốc kết thúc kỳ. Đúng mốc thì chờ kỳ sau.
Vẫn kiểm tra đủ POD, quyền và các điều kiện chặn. Chỉ dòng khớp mới ghi số đủ
và tham chiếu quyết định đã xử lý. Dấu kiểm chứng gắn cả ba chứng từ. Đóng kỳ
và tra lại lệnh đóng đều kiểm tra Cashier ban đầu cùng Cashier xử lý chênh lệch.

[JdbcReconciliationJournal](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcReconciliationJournal.java)
đọc phần tiền của kỳ mở trong một truy vấn với quyền READ của R24 và giao dịch
chỉ đọc. Lấy nghĩa vụ V91 của đúng tổ chức trước cutoff, bỏ khoản đã khớp ở V97.
Một khoản chuyển ca chỉ dùng đề nghị kế tiếp từ lúc V96 ghi nhận đề nghị đó.
Thời điểm nguồn ghi sổ là mốc của từng thao tác thu, nộp và đếm đồng bộ.
Thiếu kết quả đếm vẫn là chờ đếm. Không có sổ mở khả dụng thì không trả số dư 0.
Dữ liệu này chưa kiểm giao hàng, POD hoặc hold. Chốt kỳ phải đọc lại toàn bộ
nguồn dưới khóa và kiểm phân tách nhiệm vụ.

Trong TEST, `reviewForClose` kiểm đầu vào chốt kỳ với quyền CLOSE bên trong
giao dịch ghi gốc của issuer. Giữ riêng truy vấn tổng tiền chỉ đọc ở trên.
Xác minh số còn thiếu và thừa khớp từng dòng V96, lấy đúng Cashier từ biên
nhận và tập người tham gia từ chứng từ. Nếu chưa có người tham gia để kiểm
phân tách nhiệm vụ, issuer hiện từ chối CLOSE. Giữ các khoản chưa thu trong
kỳ có cả khoản đã thu. Từng nguồn phải xác minh giao hàng, POD và hạn chế
trên cùng tài nguyên rồi duy trì kiểm tra riêng đến commit. Đọc lại tập
nghĩa vụ và chứng từ sau callback ở READ_COMMITTED. Thay biên nhận dù cùng
số tiền cũng buộc rollback. Kết quả rà soát không thay khóa nguồn, không
phải lệnh ghi V97 và không cho phép chi.

[ReconciliationSnapshot](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/ReconciliationSnapshot.java)
phân loại từng nghĩa vụ trong tập đã khóa. Finance lấy đầy đủ khoản chưa phân bổ
có từ trước cutoff trong đúng tổ chức. Mỗi nghĩa vụ cần một kết quả đối chiếu
tiền và một kết quả kiểm giao hàng, tập kiện, POD và tình trạng hạn chế từ nguồn
có thẩm quyền. Thiếu nguồn phải dừng. Nếu nguồn xác nhận còn thiếu chứng từ,
giữ dòng chờ và giá trị thiếu. Một dòng tranh chấp, bị giữ hoặc thừa thiếu tiền
không làm thay đổi số tiền của dòng độc lập. Bằng chứng hoàn tất hoặc gỡ chặn
ghi nhận từ đúng 00 giờ ngày tiếp theo chỉ được xét từ kỳ sau.
Mỗi dòng có SHA-256 trên các trường được mã hóa UTF-8 với độ dài từng trường,
sắp thứ tự mã kiện. Digest kỳ gắn với mốc UTC, lịch địa phương, tổ chức, người chốt,
phân công và phiên bản, cùng mọi digest dòng theo thứ tự mã nghĩa vụ.
Thay Cashier hoặc phiên bản phân công dù tổng tiền trùng phải đối chiếu lại.
Không dùng digest thay cho quyền hoặc chứng cứ nguồn.
Kết quả phân loại chưa ghi đóng kỳ. Khi ghi cần kiểm lại tập nguồn đến commit,
digest, tính duy nhất xuyên kỳ và quyền R24.

[CodReconciliationReceipts](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CodReconciliationReceipts.java)
tra theo tổ chức, ngày nghiệp vụ, khóa và digest của lệnh chốt ban đầu. Chỉ
người chốt còn quyền READ đúng tổ chức mới được tra. Dùng cùng kết nối và
giao dịch READ COMMITTED mà Identity đã kiểm. Đối chiếu quyền trước và sau
khi đọc. Không nhận mã người chốt từ client. Kỳ chưa commit, thiếu dòng
hoặc sai tổng không có biên nhận khả dụng. Chỉ báo xung đột nội dung cho
chính người có quyền đối với lệnh cùng khóa. Không phát lệnh chốt mới nếu
chưa xác minh được kết quả cũ. [Tra cứu HTTP](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/ReconciliationReceiptHttp.java)
chỉ dùng trong TEST cô lập khi bật `finance.reconciliation.read.enabled`
(mặc định tắt) và có bộ kiểm phiên Finance, CSRF cùng `ReadAdmission` của R24.
Gọi POST `/receipt` trong phạm vi tổ chức ở trên với `Idempotency-Key` là UUID gốc.
JSON chỉ nhận `businessDate` dạng YYYY-MM-DD và `snapshotDigest` dạng 64 ký tự
hex chữ thường. Khi thành công trả `periodId`, `businessDate`, `closedAt` UTC,
`lineCount` và `matchedVnd` dạng chuỗi số nguyên để giữ chính xác trên Web.
Lỗi dữ liệu là 400, từ chối truy cập là 403, xung đột nội dung là 409.
Khi không xác minh được biên nhận, trả 503 và giữ trạng thái cần tra cứu.
Chưa tích hợp bộ lọc HTTPS và issuer trong lần chạy chung.

[CodReconciliationHistory](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CodReconciliationHistory.java)
dùng cùng cờ và quyền READ của tổ chức. POST `/history` đọc các dòng của kỳ đã đóng.
POST `/exceptions` chỉ đọc dòng bị loại tại thời điểm đóng. Đây là dữ liệu lịch sử,
không cho phép xử lý chênh lệch hay mở lại kỳ. Cả hai nhận `businessDate` dạng
YYYY-MM-DD và `limit` là số nguyên từ 1 đến 50. Không gửi `Idempotency-Key`.
Trang đầu bỏ trường `afterShipment`. Trang sau gửi giá trị `nextShipment` của
trang trước theo thứ tự UUID của PostgreSQL, giữ nguyên kỳ, tổ chức và bộ lọc.
Con trỏ phải thuộc tập đang đọc. Khi `nextShipment` là null thì dừng.
`period.lineCount` và `period.matchedVnd` tính trên toàn kỳ, kể cả khi trang
ngoại lệ trống. Trong `lines`, số tiền chưa có chứng từ là null, còn số đã
xác minh bằng không là chuỗi `"0"`. Mỗi trang đều kiểm quyền hiện hành.

Trên Web, mục **Đối soát COD** tại `/finance/reconciliation` chỉ xuất hiện
trong bản dựng TEST cô lập dùng HTTPS, `VITE_RECONCILIATION_READ=TEST` và
`VITE_RECONCILIATION_ORGANIZATION_ID` là UUID khác 0. Mã tổ chức chỉ chọn
tài nguyên yêu cầu. Máy chủ phải xác minh quyền R24 cho từng lần đọc.
Mỗi trang tối đa 20 vận đơn. Trang sau dùng mã vận đơn cuối của trang trước,
giữ nguyên mã kỳ, ngày, thời điểm chốt, tổng tiền khớp và tổng số vận đơn.
Khi đổi bộ lọc, ẩn tab, mất quyền hoặc hết phiên, Web loại bỏ kết quả cũ.
Để hiển thị chốt kỳ trong TEST, bật thêm `VITE_RECONCILIATION_PREVIEW=TEST`
và `VITE_RECONCILIATION_CLOSE=TEST` khi đã cấu hình đúng các route tương ứng.
Các cờ chỉ điều khiển hiển thị. Quyền READ không đủ để chốt. Máy chủ kiểm
quyền CLOSE và các chứng từ ở giao dịch ghi như trên.

Sau khi xác nhận số liệu, Web chỉ gửi một lệnh chốt từ bản xem trước hiện hành.
Khi chưa rõ kết quả, giữ khóa và nội dung gốc trong bộ nhớ của tab theo tài khoản
và tổ chức. Chỉ cho tra biên nhận, không tự phát lại lệnh chốt. Kiểm ngày,
số vận đơn và tổng khớp trước khi hiện biên nhận. Phiên khác tài khoản
không được đọc lệnh chờ. Không lưu vào URL hoặc bộ nhớ bền của trình duyệt.
Sau khi tải lại trang, tra lịch sử kỳ để đối chiếu. Nếu không xác minh được
kết quả cũ, chuyển kiểm tra chứng từ gốc trước khi thực hiện tiếp.
Chưa có điều chỉnh hoặc chi tiền trên màn hình này.

### Kỳ đối soát COD theo DEC-19

[CodReconciliationDay](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CodReconciliationDay.java)
tính biên ngày theo [múi giờ nghiệp vụ đã cấu hình](spec.md#dec19-settlement).
Đầu ngày được tính vào kỳ. Đầu ngày kế tiếp thuộc kỳ sau. Cả hai biên đều được
đổi sang UTC từ lịch địa phương. Không cộng cố định 24 giờ vào đầu kỳ.

Finance phải lấy thời điểm xảy ra và thời điểm ghi nhận từ nguồn có thẩm quyền.
Mốc muộn hơn xác định ngày sớm nhất có thể thấy một chứng từ. Khoản còn chờ
vẫn xuất hiện ở báo cáo trước khi có đủ dữ liệu để xét khớp. Khi đã có đủ
chứng từ, `earliestMatchDay` đối chiếu tập kiện với POD từng kiện và lấy mốc
muộn nhất giữa các POD, giao thành công, thu, đề nghị nộp và kiểm đếm.
Thiếu thời gian, thiếu kiện, thừa kiện hoặc tập kiện không hợp lệ đều chặn phép tính.

Ngày tính được chỉ là giới hạn sớm nhất. FIN-04 còn phải xác minh cùng vận đơn,
nghĩa vụ, số tiền và từng chứng từ gốc, kiểm quyền cùng nguồn đến commit, xử lý
chênh lệch và tránh phân bổ trùng. Khoản đến muộn chỉ được xét trong kỳ còn mở.
Không tính lại kỳ đã đóng. FIN-05 kiểm riêng các điều kiện chi theo DEC-19.
[Bộ kiểm thử lịch](../../app/backend/src/test/java/com/elogistic/backend/finance/internal/domain/CodReconciliationDayTests.java)
dùng thời điểm tổng hợp, chưa chứng minh nguồn giao hàng hoặc việc đóng kỳ.

### Đối chiếu tiền trên từng khoản nộp

[CodRemittanceComparison](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CodRemittanceComparison.java)
đối chiếu từng khoản thu COD với dòng đề nghị nộp hiện hành và dòng kiểm đếm
của chính đề nghị đó. Nhiều vận đơn có thể cùng một đề nghị. Luôn ghép theo cả
mã đề nghị và mã thu. Kiểm tra tổ chức, Courier, thứ tự phát sinh và số phải nộp.
Phần còn thiếu bằng số phải nộp trừ số chấp nhận. Phần thừa bằng số thực đếm
trừ số chấp nhận. Không bù trừ hai vận đơn. Khi số khai, số phải nộp, thực đếm
hoặc số chấp nhận khác nhau, dòng kiểm đếm phải có mã chênh lệch.

Chỉ dùng phép tính cho kỳ đang mở sau khi Finance xác minh nguồn và phạm vi.
Thiếu nguồn khác với xác nhận chưa có đề nghị hoặc chưa đếm. Chứng từ chưa
được ghi nhận trước mốc chốt không xuất hiện trong kỳ. Khi thiếu kết quả
đếm, không hiển thị số thiếu hoặc thừa bằng không. Số tiền khớp chưa xác nhận
đã đối soát hay đủ điều kiện chi. Việc đọc chuỗi bàn giao qua ca, kiểm tra
quyền, POD, tranh chấp, khóa kỳ và phân bổ vẫn thuộc luồng tích hợp.
[Bộ kiểm thử](../../app/backend/src/test/java/com/elogistic/backend/finance/internal/domain/CodRemittanceComparisonTests.java)
dùng dữ liệu tổng hợp trong phạm vi tính toán.

[CodRemittanceReport](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/domain/CodRemittanceReport.java)
tổng hợp trước phân trang trên tập nghĩa vụ V91 của một tổ chức. Với mỗi nghĩa vụ,
nguồn phải trả đúng một kết quả đã xác minh. Bỏ sót dòng khác với xác nhận chưa thu.
Kiểm tra tổ chức và liên kết vận đơn trước khi lọc theo kỳ, kể cả dòng chưa đến hạn.
Mỗi khoản thu chỉ được tính một lần. Các khoản trong cùng đề nghị phải khớp Courier,
giờ nộp và biên nhận kiểm đếm. Không dùng chung biên nhận cho hai đề nghị.
Báo cáo tách số khoản chờ thu, chờ nộp và chờ đếm. Một khoản thiếu và một khoản
thừa cùng giá trị vẫn là hai chênh lệch. Các cột tổng thực đếm và chấp nhận chỉ cộng
những dòng đã kiểm đếm. Phép tính này chưa cấp quyền xem hoặc chốt kỳ cho R24.
[Bảy ca kiểm tra](../../app/backend/src/test/java/com/elogistic/backend/finance/internal/domain/CodRemittanceReportTests.java)
bao gồm trùng nguồn, sai tổ chức, dữ liệu đến muộn và tràn số.

## Construction

BE: Eligibility recheck/unique closed membership/cutoff/dispute/payout evidence.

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
