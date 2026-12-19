# Handoff contracts & dependency scheduling

<a id="minimum-v1"></a>
## Hợp đồng tối thiểu cho [v1.0](README.md#release-v1)

| Nguồn và consumer | Điều kiện sử dụng |
|---|---|
| Orders → CUR-07, OPS-11 | Xác minh Failed Attempt, Assignment, Release, holder, trạm được chỉ định và quyết định có phiên bản theo [CUS-07](03-nam/CUS-07.md#release-v1). Dispatch cấp phân công mới. Operations chỉ chuyển custody qua receipt thật. |
| CUS-07, CUR-07 → OPS-11 | [T14](../../specs/016-returns-reverse-logistics/spec.md#t14-return) xác định đích, người nhận, hold và biên nhận từng kiện. Tách trả trạm, bàn giao hoàn và QC. |
| FIN-02 → FIN-03/04/05 | [DEC-19](../../specs/019-cod-reconciliation-merchant-settlement/spec.md#dec19-settlement) giữ từng chứng từ thu, nộp, kiểm đếm, đối soát và chi độc lập. Chỉ trừ nghĩa vụ đủ điều kiện theo [DEC-09](../../specs/018-billing-ledger-fees-invoices/spec.md#dec09-refund) và DEC-19. |
| FIN-01, phần cần từ FIN-06 → FIN-04/05 | Giữ cước, chứng từ, khấu trừ hợp lệ, lịch sử và nghiệp vụ hoàn cước, điều chỉnh có quyền, lý do, liên kết gốc theo FR-F04. Không yêu cầu toàn bộ công nợ trước khi đối soát. Không sửa kỳ đóng hoặc coi UNPAID là doanh thu. |
| SUP-01, CUS-05 → SUP-02.a và Return | Giữ intake, evidence, đọc đúng scope và liên kết tranh chấp cần thiết. Ticket, yêu cầu hoàn và Claim có thẩm quyền riêng. Không cần quyết định bồi thường để chuyển kiện theo Return hợp lệ. |
| INT-01 và Network → các portal | Giữ API nội bộ, event, tích hợp hiện hữu, phân quyền và cách ly R10, Partner, site, tổ chức. Không dùng machine credential bên ngoài làm điều kiện cho API nội bộ. Quầy J3 dùng nguồn Network thật. |
| CUR-08 → Pickup, Delivery, POD, COD | Lưu thao tác cần recovery, tra trạng thái và chứng từ trước retry với key gốc. Kiểm lại actor, quyền, phiên bản và binding. Không ghi thành công offline khi chưa xác nhận. |

Các interface ở mức logic, cần bind OpenAPI/schema thật trước khi triển khai. Một nguồn sự thật cho Shipment, Custody, Assignment, Tracking, Ledger; không tự nhân bản engine. Dependency là output kỹ thuật/nghiệp vụ, không phải approval chain.

## Ranh giới contract tối thiểu

| Contract | Producer | Consumer | Nội dung cần chốt |
|---|---|---|---|
| Identity | IAM-01/02 | Mọi module | principal, audience, role, scope, revoke |
| Coverage/Route | OPS-01 | PRC-01/02, CUS-03, OPS-05 | facility, route, active, policy version |
| Quote/BookedCargo | PRC-02, CUS-03/04 | FIN-01, OPS-03 | owner, exact Parcel IDs, quote snapshot, station, label, obligation |
| Chứng từ quầy J3 | Nam · Orders, Pricing, Finance | Hoàng · [OPS-12](02-hoang/OPS-12.md) | [Đối chiếu trong Workflow](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CounterIntakeDocuments.java) cho hàng thường non-COD tại trạm hoặc điểm Partner được giao. |
| Custody | OPS-02 | OPS-03/07/08/09/10/11, Courier | holder, exact set, actor, proof, version, idempotency |
| Sealed Manifest/Transfer | OPS-06/07 | CUR-06, OPS-08 | manifest/version, exact set, route, seal, origin/dest, assignment |
| Dispatch Ready | OPS-09 | DSP-01, CUR-03 | actual receive, hold, eligible set, scope, version |
| Pickup Request | CUS-06 | DSP-02, CUR-05, OPS-10 | [M5.1 Pickup LOCAL/TEST](../../specs/010-pickup-dispatch-execution/design.md#m51-pickup-local-test-policy): current request/version, exact Booking/Shipment/Parcel binding, điểm lấy, slot có timezone và Coverage/Station decision refs. |
| Tracking events | Network/Courier | CUS-05 | event ID, type, source, timestamp, visibility, no fake milestone |
| Money facts | FIN-01–06 | Customer/Merchant, Ops, Courier | exact obligations, receipt, collection/remittance/reconcile/settlement states |

## Increment tránh vòng nghiệm thu

| Task | Điểm bàn giao / thứ tự |
|---|---|
| FIN-01 | FIN-01.a — obligation contract/service + PostgreSQL transaction tests; không cần CUS-03 full DONE. FIN-01.b — Charges UI + Booking read-back từ CUS-03; parent DONE sau cả hai. CUS-03 chỉ cần FIN-01.a đã tích hợp và contract tests PASS. |
| CUS-03 | CUS-03.a — Personal Booking sau CUS-01, PRC-02 và FIN-01.a; CUS-03.b — Business Booking sau MER-02/grant/tariff. CUS-03 không chờ FIN-01.b. Kiểm từng context độc lập; parent DONE sau cả hai. |
| CUS-05 | CUS-05.a — tracking foundation/booking; .b — Station Acceptance (OPS-03); .c — sorting/manifest nếu contract cho phép public milestone (OPS-05/06); .d — transfer/hub (OPS-07/CUR-06/OPS-08); .e — delivery/POD (CUR-04); .f — public/privacy/notifications theo event đã có. Từng increment có thể merge sau test; parent DONE sau toàn phạm vi. Producer không chờ parent CUS-05 DONE. |
| OPS-02 | OPS-02.a — custody service, invariant, transaction test trên PostgreSQL cô lập; OPS-03 có thể dùng .a. OPS-02.b — history/receipt consumer từ OPS-03. Parent nghiệm thu sau integration, không ép OPS-03 chờ OPS-02.b. |
| OPS-07 | OPS-07.a — tạo trip/assign từ genuine Seal; CUR-06 có thể tiêu thụ .a. OPS-07.b — outbound handover phối hợp CUR-06, dùng proof thật từ test flow; không tạo proof giả. OPS-08 cần handover/arrival thật. |
| OPS-09 | OPS-09.a — eligibility list/read contract từ OPS-08; DSP-01 cần .a. OPS-09.b — release/handover phối hợp CUR-03; parent DONE sau giao dịch thật. Không yêu cầu DSP-01/CUR-03 chờ .b. |
| PRC-01 | PRC-01.a — catalog/tariff publish và reader contract test, không chờ PRC-02; .b — quote/booking snapshot read-back sau PRC-02/CUS-03. PRC-02 cần .a; nghiệm thu xuyên module ở milestone. |
| CUR-02 | CUR-02.a — scanner và evidence service contract/test độc lập với assignment fixture test-only; .b — scan nhãn thật và assignment thật ở CUR-03/CUR-06. Consumer chỉ cần .a; không lấy .a làm full runtime acceptance. |
| CUS-04 | CUS-04.a — PDF/barcode đúng Parcel, preview/download/print; OPS-03 cần .a. .b — scan nhãn qua Station Intake tại M1. Không ép OPS-03 chờ consumer read-back. |
| MER-02 | MER-02.a — review/activation/membership và shipping grant theo policy; CUS-03 Business cần .a. .b — quote/booking read-back trong M1; không chờ CUS-03 để xây admission. |
| PRC-02 | PRC-02.a — quote/coverage/TTL dựa PRC-01.a, gồm UI và DB quote. .b — kiểm Booking snapshot khi CUS-03 có; CUS-03 cần .a, không chờ .b. |
| IAM-01 | IAM-01.a — identity/session/RBAC/scope nền tảng dùng consumer hiện hữu hoặc harness cô lập. IAM-02, CUS-01 và MER-02 dùng .a. .b — xác nhận context switch/Staff/Merchant thực ở milestone; không yêu cầu các consumer DONE trước foundation. |
| DEV-01 | DEV-01.a — Compose, build/revision, PG, readiness, cấu hình URL test; các task nền tảng dùng .a. .b — kiểm các portal/role/emulator đã có khi module sẵn sàng; không yêu cầu toàn bộ portal hoàn thành để chạy stack. |
| CUR-04 | P0 — non-COD POD thành công, tracking integration dùng CUS-05.e khi có; FIN-02 mở rộng COD ở P1, không sửa phạm vi P0 thành thu tiền giả. |
| ADM-01 | Tách theo output khi cần: .a Dashboard số liệu có nguồn; .b Audit Explorer; .c SLA/Risk theo policy; .d Platform Health. Mỗi increment có nguồn riêng; không dựng placeholder widgets cho producer chưa có. |
| CUR-08 | Tách .a Team Leader workload/overdue; .b Offline sync và replay/conflict. Hai deliverable không cần chung một branch lớn. |
| SUP-02 | Tách .a Claim intake/evidence; .b investigation/proposal/decision; .c compensation nếu policy đầy đủ. Không chặn intake vì thiếu compensation policy; parent chưa full DONE nếu phần bắt buộc chưa đạt. |

Mỗi increment mở dependency khi output đã có thực (code + contract + relevant tests + tích hợp khi consumer cần), không đòi parent full DONE trước. Nghiệm thu tích hợp downstream ghi vào milestone; nếu output thật chưa có chỉ scoped tests. CUS-05 parent không chặn producer; CUS-07/INT-01/SUP-02 chỉ cần tracking increment tương ứng với chức năng đang thực hiện, full acceptance theo phạm vi thật. Các dependency khác tra metadata, canonical spec và actual source; V2 chỉ là lịch sử tham khảo. Không tự thay đổi Task ID cũ.

## Ownership và actual source

**[J3 tại quầy](../reconciliation/v3/journeys.md#j3--walk-in) · SOURCE/TEST.**
Sau khi kiểm tra người thao tác, phiên bản giao dịch, điểm, liên hệ trực tiếp và đồng ý,
Workflow dùng [Booking](../../app/backend/src/main/java/com/elogistic/backend/orders/api/CounterBookingReads.java)
để lấy toàn bộ kiện đã đặt. [Pricing](../../app/backend/src/main/java/com/elogistic/backend/pricing/api/CounterQuoteReads.java)
xác minh báo giá đã dùng cho chính vận đơn và còn hiệu lực lúc đặt.
[Finance](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CounterFeeReceipts.java)
tra biên nhận thu đủ cước VND bằng tiền mặt mô phỏng theo khóa gốc. Không ghi lại
khi chưa rõ kết quả. Không dùng nghĩa vụ UNPAID hoặc chứng từ COD thay biên nhận quầy.

Tại quầy của Station, [CounterFreightPayments](../../app/backend/src/main/java/com/elogistic/backend/finance/api/CounterFreightPayments.java)
nhận `record(Access, Command)` với mã nghĩa vụ, khóa gốc và số VND thực nhận.
`Access.requireCurrent(resource, command)` kiểm phiên, phân công và quyền theo
[DEC-11](../../specs/018-billing-ledger-fees-invoices/spec.md#dec11-station-cash), khóa giao dịch quầy trên cùng kết nối
rồi trả actor, giao dịch và phiên bản, trạm, báo giá, vận đơn và cước từ nguồn đã xác minh.
Finance phải kiểm nghĩa vụ dưới khóa, giữ kiểm tra đến commit và chỉ trả
`CommittedCash` ra ngoài sau commit. Cùng khóa và cùng nội dung trả biên nhận gốc
sau kiểm quyền hiện hành. Đổi nội dung phải báo xung đột. Khóa mới hay đổi phiên bản
không cho phép thu hai lần. Luồng ghi này chưa áp dụng cho quầy Partner.

Mã do V62 sinh không cấp quyền công bố hành trình tại quầy. Orders chỉ cấp mã
sau khi kiểm tra đúng chủ đơn Personal hoặc phạm vi Business và loại vận đơn tương ứng.
Tra cứu công khai với loại khác phải trả cùng kết quả như mã không tồn tại,
trước khi đọc các mốc vận chuyển hoặc giao hàng. Sự kiện Intake nội bộ không mở
quyền tra cứu hoặc gửi Notice cho khách tại quầy.

Tại Station, [CounterStationInputs](../../app/backend/src/main/java/com/elogistic/backend/orders/api/CounterStationInputs.java)
chuẩn hóa bản chụp V19 trong Orders. Workflow lấy Scope từ phiên đã kiểm, tuyến
và dịch vụ từ nguồn có thẩm quyền, kiểm hàng thường non-COD, liên hệ và đồng ý
trực tiếp. Khi ghi phiên bản quầy, gọi `fingerprint(selection)` và chỉ chuyển
`keyId` cùng 32 byte HMAC sang Dispatch. Khi báo giá và đặt đơn, lấy lại đúng
phiên bản đã khóa và gọi `verify(selection, locked)` với mã khóa gốc.
`StationInputFingerprint` giữ vị trí trường rỗng và thứ tự kiện.
`StationInputProtection` dùng miền `J3_STATION_INPUT_V1` riêng trong cơ chế HMAC
của Pricing. Chỉ cấu hình bộ khóa đã được phép cho mục đích này. Thiếu khóa,
sai phiên bản hoặc khác nội dung thì dừng. Không ghi đầu vào, HMAC hoặc khóa
vào log. Chứng cứ này không cấp quyền thu cước hay thay digest lệnh từng bước.

**Station TEST · [bản ghép V98 → V98.1 → V98.2](https://github.com/phamquoainam/logistics-capstone-project/pull/224#issuecomment-7847206430).**
Mỗi lệnh dùng một giao dịch READ COMMITTED. Admission lấy phiên OPS và phiên bản xác thực
đã kiểm, đặt hai tham số cục bộ theo [V98.2](../../app/backend/src/test/resources/counter-migration/V98_2__counter_current_ops_session.sql)
rồi khóa bản ghi quầy hiện hành trên đúng kết nối. Kiểm lại thẩm quyền riêng đến commit.
Orders dùng `forPricing` để xác minh HMAC trước khi đưa số đo từng kiện sang
[CounterQuotes](../../app/backend/src/main/java/com/elogistic/backend/pricing/api/CounterQuotes.java).
Sau commit báo giá mới gọi [CounterBookings](../../app/backend/src/main/java/com/elogistic/backend/orders/api/CounterBookings.java).
Workflow nối [CounterBookingFreight](../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CounterBookingFreight.java)
để ghi nghĩa vụ UNPAID cùng vận đơn, kiện và lần dùng báo giá. Chỉ trả biên nhận sau commit.
Nếu mất phản hồi, gọi `recover` của đúng bước với khóa và nội dung gốc, không tự phát lệnh mới.
Không cấp quyền thu tiền, nhận hàng, tạo dữ liệu khách hay ghi trên target dùng chung.

**Thu cước Station · Nhóm D, chỉ TEST cô lập.**
[V98.3](../../app/backend/src/test/resources/counter-migration/V98_3__station_freight_cash.sql)
chạy sau V98.2 trong thư mục thử nghiệm. Cấp cùng một
[JdbcCounterCash](../../app/backend/src/main/java/com/elogistic/backend/finance/internal/infrastructure/JdbcCounterCash.java)
cho hai port Finance. Không đăng ký tự động. Issuer phải xác minh người thao tác,
phân công, `FREIGHT_PAYMENT_RECORD`, phiên OPS, Station và phiên bản quầy gốc
trước khi vào Finance. Bản ghép này chỉ nhận đúng operator đã gắn với Booking.
Giữ kiểm tra riêng của issuer tới commit, dùng giờ PostgreSQL cho dữ liệu thử.

Khóa phiên bản quầy trước khi khóa nghĩa vụ. Finance đọc lại cước gốc, ghi
`freight_transaction` và hai dòng `freight_entry` theo DEC-11 trong cùng giao dịch.
Nghĩa vụ Booking vẫn là bản chụp UNPAID. Chỉ biên nhận đã commit với đủ hai dòng
cân bằng mới chứng minh thu cước. Sau khi mất phản hồi, mở giao dịch tra cứu có
quyền hiện hành, giữ khóa lệnh gốc, đối chiếu bản ghi quầy, vận đơn và báo giá.
`COUNTER_PAYMENT_UNRESOLVED` yêu cầu đối chiếu, không cho phép phát lệnh thu
mới. `COUNTER_PAYMENT_CONFLICT` chặn thu lặp khác khóa hoặc khác nội dung.
Không có tác dụng lên COD, Intake, Partner hay quyền hoàn cước.

**J3 Station · nhãn và tiếp nhận trong TEST**. Dùng cùng `JdbcCounterBookingReads`
cho [nhãn](../../app/backend/src/main/java/com/elogistic/backend/orders/api/CounterStationLabels.java)
và [đối chiếu kiện](../../app/backend/src/main/java/com/elogistic/backend/orders/api/CounterStationIntake.java).
Trong `CounterIntakeDocuments.read`, dùng Booking vừa kiểm cùng báo giá và
biên nhận đã commit. Issuer giữ phiên OPS, khóa quầy, đúng operator, Station
và phiên bản tới commit. Chỉ trả PDF riêng sau commit, không lưu log hoặc cache.
Nhãn không xác nhận thu tiền hay custody. Không dùng phiên Customer.

`resolve` chỉ nhận Code 128 chính xác trong tập kiện của Booking. Dispatch kiểm
scan vật lý và giữ khóa, ghi acceptance và custody trước khi gọi `append`.
`requireAcceptance` đối chiếu bản ghi mới trên cùng connection, đủ kiện,
trạm và phiên bản, operator, shipment và thời điểm PostgreSQL của giao dịch.
`expectedVersion=0` là phiên bản trước tiếp nhận. Orders ghi một sự kiện nội bộ
phiên bản 1 cùng các dòng kiện. Dispatch ghi audit và receipt trong cùng giao
dịch. Sai lệch phải rollback. Phát lại tra receipt gốc của Dispatch trước khi
vào nhánh ghi, không gọi lại `append`. Không mở Tracking công khai hoặc Notice.

Trong cùng giao dịch, Hoàng nối kết quả với kiểm tra điểm, quyền và tập kiện
thực nhận của Dispatch qua API công khai của module. Mỗi nguồn giữ khóa và kiểm
tra riêng đến commit. Bản đối chiếu không cấp quyền Intake. Thiếu nguồn phải dừng.
Trong TEST cô lập, chỉ nhân viên lập đơn có phân công in riêng đúng phiên bản,
còn thời hạn và đủ SITE_READ cùng STATION_INTAKE mới nhận PDF sau commit.
Thu hồi trước commit phải hủy kết quả. Khi mất phản hồi nhận hàng, tra biên
nhận của đúng trạm, người nhận, vận đơn, khóa và tập scan. Chưa mở HTTP hay
kích hoạt trên môi trường dùng chung.

Pricing M0: [Owner Nam decision2026-12-01](../decisions/shipping-policy-v1-owner-packet.md#m0-pricing-amendment--owner-nam-accepted-2026-12-01) is effective. R28 draft/publish within current granted scope; R29 proposal only; preserve R25/RBAC/SoD. Published tariff values are immutable and UTC effective-dated. New Quotes use the effective version; an unexpired issued Quote retains its historical snapshot with owner, current entitlement, eligibility, draft/contract and TTL checks. Guest estimates expose public data only, cannot be consumed for Booking, and do not reveal Merchant rates. LOCAL/TEST D1/D3/four routes is pilot scope, not a permanent product restriction.

[PRC-01.a](README.md#prc-01) đã có [Identity admission theo phạm vi](../../app/backend/src/main/java/com/elogistic/backend/identity/api/pricing/PricingPublicationAdmission.java) và bằng chứng công bố R28. Dùng đúng phiên và quyền còn hiệu lực cho từng thao tác. Không dùng `ADMIN_FINANCE_READ`, phiên Customer hoặc [mã R của gói demo](../portal/role-scenarios.md) để công bố giá. Không suy quyền hiện tại từ bằng chứng cũ.

Finance01…06 thuộc Nam; Triết cung cấp Courier collection/POD/fee-trigger facts,
không ghi thẳng Finance tables hoặc tự tạo payment receipt. OPS-07/08 Trip/Network
facts thuộc Hoàng; CUR-06 là Driver client/consumer của Triết, không tự thiết lập
transport proof/issuer/key authority từ wireframe. Named schema/DTO/API trong task
ở mức logical phải bind source/migration/OpenAPI trước khi dùng, không tự promote
proposal thành shared contract. Quyết định business/trust thiếu là dependency thật,
khác với L1/L2/L3/reviewer approval chain đã bị Lean loại bỏ.

Increment scheduler: kiểm bằng source+contract+relevant tests+integrated output khi
consumer cần. CUS-03.a Personal không đợi MER-02 Business; CUS-05.a/.b không đợi
Sorting/Hub/POD. Producer không đợi full CUS-05 DONE. Snapshot tested output trong
TASK-MAPPING/README phải còn compatible; nếu chưa có output thì chuẩn bị contract/
tests độc lập và ghi gap, không dùng fixture để nhận genuine handoff hoặc parent DONE.
