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

### Người nhận hoàn Business — SOURCE/TEST

`ReturnRecipientMandates` cung cấp riêng quyền nhận hoàn, gắn account, membership,
Organization, Facility gốc, Shipment và đúng quyết định hoàn APPROVED v2. Provider
TEST dùng lại storage C-T14-RECIPIENT-TEST-1 qua forward location
`return-recipient-migration` (V101), không tự nạp từ Main. Giữ event cấp/thu hồi,
`authority_version` của membership và khóa Merchant `(730023,1)` đến commit;
membership đổi version, hết hiệu lực, thu hồi hoặc thiếu nguồn đều chặn. Không dùng
`shipment.handover.manage`, role hoặc quyền quản lý đơn để thay thế. Runtime chỉ
SELECT bảng mandate; không có endpoint cấp quyền, không tự chỉ định theo Booking.
View chỉ sống trong callback của cùng transaction; owning workflow vẫn phải kiểm
Identity và quyết định Orders hiện hành. Đây chưa phải biên nhận hoàn hoặc chuyển
custody. Approval `a71542d5` chỉ SOURCE/TEST cô lập, chưa kích hoạt Compose lưu bền.

Forward TEST `return-reverse-compatibility` (V102) ghép các input lập chuyến hoàn
đã có: duty planner, quyết định Orders, tuyến ngược công bố riêng, route proof và
receipt binding. Không thêm runtime ABI hoặc quyền đọc bảng planner. Guard physical
Handover/transit kế thừa vẫn fail-closed khi thiếu kiểm chứng nguồn hiện hành;
nghiệm thu migration không thay cho DEPART/ARRIVE/Receiving hoặc nhận hoàn thực tế.

Forward TEST `return-handover-compatibility` (V103) thêm đúng ba bảng append-only
`return_recipient_confirmation`, `return_handover_receipt`, `return_handover_item`,
hai cột custody đã duyệt và holder `RECIPIENT`/movement `RETURN_TO_SENDER`.
Runtime chỉ có hai EXECUTE đóng: `dispatch.return_handover_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)`
và `dispatch.return_handover_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB)`;
không đọc/ghi trực tiếp ba bảng. Định nghĩa `RETURN_HANDOVER_CONFIRM` không tự cấp grant.
Người nhận xác nhận trước bằng phiên Customer và mandate riêng; nhân viên trạm độc
lập hoàn tất ở transaction sau, cùng movement/items/custody và deferred completeness
check. Khóa gốc/nội dung gốc dùng để tra receipt trước recovery; không tự retry.
`ReturnHandovers`/`JdbcReturnHandovers` chỉ là port/adapter TEST được ghép rõ ràng,
chưa có bean/HTTP activation. Owning workflow bắt buộc cung cấp bằng chứng coverage
Orders của cohort và current authorization đến commit; adapter không tự suy từ
truy vấn rỗng. V103 nối lại predicate nguồn vào resolvers Transport/Receiving và
các deferred receipt checks hiện có. Storage/ACL/rollback, adapter và Architecture
đã kiểm. Ca SOURCE PostgreSQL đã đi từ Booking thật qua hai Handback, duyệt độc lập,
tuyến ngược, Receiving tại điểm gửi gốc và nhận hoàn hai bên; đối chiếu đúng hai
kiện, một receipt, custody và cước UNPAID. Đây chưa phải nghiệm thu Web/Native
hoặc kích hoạt Return trên Compose lưu bền.
Không coi SOURCE/TEST này là runtime Return READY hoặc quyền apply lên target.
`StationSorting.Access.returnPlan` chỉ nhận selection/Handback từ owning callback
Orders. Adapter gắn sidecar riêng cho COMMAND/REPLAY và Sorting/Manifest/Trip write,
giữ nguyên command/digest của tuyến đi; không nhận metadata này từ HTTP. Admission
công khai hết hiệu lực khi callback kết thúc: commit guard phải dùng IDs/SQL và
khóa private đã giữ, không gọi lại public Access đã đóng.
`ReturnRoutingReads.Services` dùng historical tariff đúng version trong immutable
Booking snapshot để trả service/dataset/hai vùng gốc; không lấy biểu phí hiện tại,
đảo Quote hoặc tính lại tiền. `CurrentReturnEvidence.plan` chỉ cấp Access cho ba
adapter sẵn có trong callback Orders hiện hành, cùng planner/physical transaction
và exact committed Handback set. Access hết hiệu lực khi callback trả về, không
được chuyển thread/transaction/Parcel. Network vẫn phải công bố và kiểm tuyến
ngược riêng; DTO booked route không tự cấp quyền lập chuyến. BookedRoute giữ
original DropOff code và exact frozen Origin revision. CurrentReturnEvidence.reverseLeg
chỉ nhận chính metadata từ live PlanningAccess; lấy publication chiều về bằng
Coverage.resolve, so service/dataset/current holder/frozen destination, rồi dùng
Network.validate cho exact link. Không đảo Quote, suy route từ custody hoặc
repricing. Facts vẫn giữ bookingDatasetVersion/dropOffCode lịch sử; chỉ physical
route đi theo tuyến ngược riêng. Provider chỉ được
ghép rõ ràng trong TEST, chưa có bean hoặc HTTP activation mới.
`JdbcBusinessReturnEligibility` và `JdbcBusinessReturnHandoverReads` tái sử dụng
predicate T14-ELIGIBILITY-1339 trong Orders. Issuer phải sở hữu cohort TEST mới,
khai báo nguồn tranh chấp V38 đầy đủ và capture boundary trước Booking; không
phục hồi coverage bằng kết quả SELECT rỗng hoặc tạo lại boundary sau Booking.
Boundary đã capture có thể lưu thành `JdbcBusinessReturnEligibility.Checkpoint`
trong cấu hình TEST do cùng fixture owner quản lý, giữ nguyên database, transaction,
Organization, Facility và Booking key. Restore chỉ tái sử dụng khai báo gốc, kiểm
database/transaction/trigger hiện hành; vẫn kiểm Booking, nguồn V38 và quyền đến
commit. Không nhận checkpoint từ HTTP, seed hoặc dùng nó để tự chứng minh coverage
lịch sử. Cấu hình Orders TEST dùng `shipping.pilot.return-source-checkpoint`,
`shipping.pilot.return-source-sha256` và khai báo `return-source-exclusive-v38`;
chỉ bật cùng `return-handover-enabled`. File đóng đúng năm trường, tối đa 4 KiB,
ghim digest và kiểm lại đến commit; không có bootstrap capture hoặc fallback.
Khi kích hoạt phải mount cấu hình owner theo chế độ read-only. Component Spring/PG
đã kiểm ghi/đọc, tái tạo provider và chặn file bị đổi; đây chưa phải ghép hoặc
chứng minh Stop/Start Compose lưu bền.
`BusinessReturnRequester` ở workflow phối hợp owning Identity/Merchant ports,
kiểm người yêu cầu gốc, Organization/Facility và shipment.actions.manage đến
commit. Orders chỉ gọi contract RequesterAccess của chính nó, không gọi thẳng
Identity. Bất kỳ V38 row nào cũng chặn, kể cả CLOSED_WITHOUT_DECISION; writer Claim
và revoke phải serialize qua khóa hiện hữu. Không tự tạo Return approval hoặc
ủy quyền người nhận từ các predicate này.

`StationReturnApprovalWorkflow` giữ đúng Station của request, current case duty
và biên nhận gốc kể cả sau APPROVED; không mở lại writer REQUESTED để recovery.
Operations dùng ba POST cùng hồ sơ `/api/v1/ops/sites/{siteId}/returns/{returnId}/`
`approval-current`, `approve`, `approval-receipt` trong SOURCE/TEST default-off
theo a71542d5. Current chỉ trả REQUESTED sau khi kiểm đầy đủ nguồn, physical receipts
và eligibility; sau duyệt trả đúng receipt APPROVED của current independent decider
để reload không gửi lại lệnh. Request version luôn 1; approve/receipt cần explicit
ACK và original key trong header. Response chỉ gồm returnId/version, status,
receiptId và UTC decidedAt; không key, actor, raw evidence hoặc PII. Cả ba giữ
Origin/CSRF/current OPS session, exact case/Station, body đóng 512 byte, no query,
no-store và live switch đến commit. Không cấp duty, chuyển custody hoặc lập chuyến.
Web `/ops/returns` tách duyệt, chuẩn bị chuyến và bàn giao thành ba bước, giữ pending command khi
đổi bước; mất phản hồi chỉ mở lookup gốc. Logout xóa pending; reload đọc current
case state từ server. UI unit/client/HTTP PASS chưa thay genuine target acceptance.
`StationReturnPlanningWorkflow` nối đúng Sorting, Manifest CREATE/SEAL và Trip CREATE
hiện có với T14_PLAN, không thêm bảng/engine/quyền. Ba POST `planning/current`,
`planning/command`, `planning/receipt` tại cùng case/Station đều SOURCE/TEST,
default-off theo a71542d5; profile TEST, Origin/CSRF/session, no query và no-store.
Server lấy exact APPROVED v2, complete Handback/custody, booked service và published
reverse route trong cùng transaction; client chỉ gửi resource references/version.
Command/receipt giữ original key và If-Match i-counter; lookup chỉ recover, không
mutation khi miss. DTO đóng loại bỏ original operationId, Seal key và actor metadata.
Web giữ lệnh đang chờ trong phiên, chỉ cho tra biên nhận khi mất phản hồi; sau từng
receipt tải current để không chạy lặp bước đã commit. Manifest phân trang theo tuyến
cần chọn đúng tập kiện; không suy absence từ trang đầu. Sau ASSIGNED dùng Handover/
Transport/Receiving hiện hữu. Chưa có target activation hoặc installed acceptance.
`JdbcStationHandbackRecovery.requireReturnPlanning` dùng đúng mode `T14_PLAN`
hiện hữu với decision v2, exact Parcel/designation/receipt set và planner độc lập;
Dispatch chỉ trả boolean, giữ private SQL checks đến commit, không cấp quyền tác nghiệp.
V104 trong `return-origin-call-compatibility` là forward SOURCE/TEST opt-in theo
`95904d64`: chỉ cho existing Dispatch NOLOGIN owner gọi predicate Merchant
`application_origin_admitted(uuid)` hiện hữu. Không đổi body/owner/search_path,
runtime/PUBLIC ACL, role/membership hoặc tự kích hoạt Compose lưu bền.
V105 `return-reverse-facts-compatibility` giữ original booked DropOff trong facts,
phân biệt với DropOff ở đầu Link chiều về. Nhánh TEST bổ sung chỉ nhận current
Station Handback đã commit, APPROVED v2 trỏ đúng original Station/version và duty
planner còn hiệu lực. Closed command/receipt vẫn bắt buộc exact `returnPlan` và
nguồn tuyến đã công bố; thiếu plan hoặc sai đích không tạo decision/receipt.

`ReturnHandoverWorkflow` ghép genuine Customer recipient session hoặc independent
Operations session với Orders Approval và hai closed Dispatch ABI. Tra biên nhận
gốc trước mutation; receipt-only miss không ghi mới. Biên nhận đã có phải giữ nguyên
đến commit; kết quả tra chưa có là unresolved, không khóa thành absence vì cùng
transaction có thể ghi chính lệnh gốc đó. Subject, resource, Parcel set, thread và
session phải khớp; callback hết hiệu lực sau admission, owning providers
giữ private checks đến commit. Default-off Spring wiring ghép đúng owning Orders Approval, current Identity
admissions và closed Dispatch adapter; thiếu Approval thì startup fail closed.
Wiring không tạo coverage, mandate, grant hoặc target activation; không suy
SOURCE/TEST thành quyền chạy physical Return trên Compose lưu bền.

[HTTP hai bên nhận hoàn](../../contracts/openapi/return-handover.yaml) chốt đúng
sáu POST: Customer `/api/v1/customer/returns/{returnId}/{current|confirm|receipt}`;
Operations `/api/v1/ops/sites/{siteId}/returns/{returnId}/{current|complete|receipt}`.
Cờ `shipping.pilot.return-handover-enabled` mặc định OFF. Controller chỉ nhận
exact resource/version/Parcel selection, opaque source digest và explicit ACK;
actor và dedicated mandate luôn lấy từ current server sources. Response chỉ có
resource references, allowed action flags, receipt và UTC timestamps; không
original key, danh tính người nhận/nhân viên hoặc evidence nội bộ. HTTPS/Origin,
no query, same-purpose session/CSRF, strict16KiB JSON và no-store bắt buộc.
Ops guard giữ method/path/key và live switch qua admission; các cờ Handback hoặc
Reattempt không mở được nhận hoàn. Physical receipt lookup không tạo mutation.

Cùng hai route `/current` chấp nhận thêm body đóng `{shipmentId}` để màn hình
đọc current Orders decision theo returnId; server tự xác minh action/version2,
Shipment, exact Parcel set và original DropOff Station trước Dispatch admission.
Không thêm route, quyền hoặc trường disclosure. Đầu vào null của strict approval
không mở discovery fallback; phải rollback giao dịch và từ chối.

Customer nhận hoàn nằm trong lịch sử yêu cầu hiện hữu, chỉ bật trên loopback HTTPS
qua `VITE_RETURN_HANDOVER_ENABLED`, mặc định OFF. Chỉ current server result mở
explicit ACK; recipient confirmation chưa đồng nghĩa RETURNED. Mất phản hồi chỉ
tra original receipt với đúng input/key trong current-session memory. Logout xóa
pending state; sau reload phải đọc current state, không tự gửi lại mutation.
Spring wiring vẫn mặc định OFF, chưa có target activation hoặc genuine Web Return
acceptance. Host phải cung cấp genuine Orders Approval trước khi bật.

Operations `/ops/returns` tái sử dụng mã yêu cầu và đọc nhãn kiện để đối chiếu đúng
Shipment/exact Parcel set; current read vẫn qua cùng ba API Operations đã chốt.
Không nhận identity người nhận hoặc mandate từ UI. Chỉ server-confirmed recipient
và canCompleteHandover mới mở explicit physical handover ACK của Ops độc lập.
Session-purpose TEST, exact Station, no-store, original key/content/confirmation,
unknown204 recovery-only và xóa pending khi logout đều bắt buộc. Panel/menu mặc
định OFF qua cùng VITE_RETURN_HANDOVER_ENABLED, chỉ loopback HTTPS; cờ UI không
cấp IAM hoặc kích hoạt Backend. Không thêm API/schema/ACL hoặc target authority.



## Ranh giới contract tối thiểu

| Contract | Producer | Consumer | Nội dung cần chốt |
|---|---|---|---|
| Identity | IAM-01/02 | Mọi module | principal, audience, role, scope, revoke |
| Coverage/Route | OPS-01 | PRC-01/02, CUS-03, OPS-05 | facility, route, active, policy version |
| Quote/BookedCargo | PRC-02, CUS-03/04 | FIN-01, OPS-03 | owner, exact Parcel IDs, quote snapshot, station, label, obligation |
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
