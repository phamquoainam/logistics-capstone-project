# ArgoPost · Dữ liệu demo LOCAL/TEST

[Ma trận và vòng đời quyền](../portal/role-scenarios.md) · [Stack chuẩn](portable-compose.md) · [DEV-01](../tasks/02-hoang/DEV-01.md) · [Nghiệm thu](../tasks/RUNTIME-TESTING.md)

Nam duy trì đầu vào [scripts/dev/demo](../../scripts/dev/demo) và đối chiếu Customer, Merchant, Pricing, Finance, Support. Hoàng phụ trách runner DEV-01, IAM, Admin, Network, Operations và Partner. Triết kiểm tra Dispatch, Courier và đồng bộ offline. Dùng một người chạy mỗi lô trên cùng target, chia sẻ ID bằng chứng đã lọc. Không thay đổi bootstrap Compose, seed demo-001 hay các checkpoint M0–M4. Chỉ ghi kết quả nghiệm thu vào task hoặc PR hiện hành.

## Từ thư mục gốc trong PowerShell

Python 3.9+ và thư viện chuẩn. Không cần tài khoản, kết nối hoặc quyền DB. Mặc định chỉ lập kế hoạch. Các lệnh sau **không** tạo đơn, người dùng, cấp quyền hoặc áp cấu hình.

Các lệnh dùng Python cô lập (`-I`) và nạp mô-đun từ thư mục script trong checkout.
Không cần đặt `PYTHONPATH`. Giữ đúng thứ tự APD-001 đến APD-008, APD-016 hoặc
APD-048 theo profile. Nếu thứ tự sai, kiểm lại nguồn trước khi chuẩn bị dữ liệu.

```powershell
$demo = 'scripts/dev/demo'
python -I -B -X utf8 "$demo/check.py" --profile small
python -I -B -X utf8 "$demo/extended/verify.py"
python -I -B -X utf8 "$demo/plan.py"
python -I -B -X utf8 "$demo/plan.py" directory
python -I -B -X utf8 "$demo/plan.py" case --task CUR-03
python -I -B -X utf8 "$demo/plan.py" prepare --profile small
python -I -B -X utf8 "$demo/plan.py" verify --profile small
python -I -B -X utf8 "$demo/plan.py" prepare --profile standard
python -I -B -X utf8 "$demo/plan.py" prepare --profile showcase
python -I -B -X utf8 "$demo/plan.py" verify --profile showcase
python -I -B -X utf8 "$demo/plan.py" plan --batch compare --batch topology
python -I -B -X utf8 "$demo/plan.py" plan --batch walkthrough --batch shop-a-cod
python -I -B -X utf8 "$demo/test_plan.py"
```

`prepare` chỉ lưu đầu vào đã chuẩn hóa trong `.demo/role-inputs/<namespace>/<reference>.json` được Git bỏ qua. Dùng lại chính lệnh sau gián đoạn. Tệp trùng khớp được giữ, khác nội dung bị từ chối, thiếu tệp khi verify trả lỗi. Khóa theo namespace và reference, không theo tên lô. Không dùng các tệp này làm ID, idempotency key, receipt, quyền hay trạng thái máy chủ. Không POST toàn bộ tệp. Lệnh directory chỉ hiển thị alias, email thử và ngữ cảnh dự kiến. Xác nhận trạng thái tài khoản và lấy thông tin đăng nhập từ người quản lý môi trường qua kênh riêng. Không chia sẻ mật khẩu, session hay khóa dịch vụ.

Chạy từ checkout có đủ ma trận và dữ liệu. Công cụ đối chiếu bí danh với cột mã của bộ demo trong ma trận 33 vai trò, kiểm tra Guest, quan hệ người nhận và API client. Với 40 hồ sơ gốc, từng bí danh phải khớp đủ phạm vi đã định, kể cả hai đầu chặng của Driver. Các nhãn này chỉ dùng để kiểm tra dữ liệu đầu vào. Mỗi mã APD phải khớp kịch bản, phạm vi và số kiện của chính đơn đó. Nếu có sai lệch, kiểm tra lại phiên bản tài liệu và tệp đầu vào trước khi thao tác. Kết quả này không xác nhận quyền thực tế.

**Kiểm với mã sản phẩm trong bộ nhớ** dùng JDK 21 và Maven trong môi trường dev đã cài dependencies. Chạy từ checkout tin cậy và tạo báo cáo mới ở chính checkout đó.

```powershell
Push-Location app/backend
try {
  mvn -B -ntp -o '-Dtest=RoadTariffCalculationTests' test
  if ($LASTEXITCODE) { throw 'Maven failed' }
} finally { Pop-Location }
python -I -B -X utf8 scripts/dev/demo/check_backend.py
```

Công cụ chạy ShippingPreparation, BusinessCsv, RoadTariffCalculation và QuoteSnapshotPolicy của checkout. Thử hai phân loại V20 độc lập, kiểm snapshot đúng, sai số tiền và sai thời hạn. Chỉ phép thử trong bộ nhớ dùng contact tổng hợp của test MER-04, số lượng 1 và giá trị khai báo 0. Lúc tạo đơn cần dữ liệu được xác minh cho target. Không biến COD thành trị giá hàng.

## Chọn đầu vào

- [40 hồ sơ](../../scripts/dev/demo/actors.json) và [48 yêu cầu](../../scripts/dev/demo/orders.json) theo mức small 8 đơn mẫu/12 kiện, standard 16/24, showcase 48/72. Mức lớn bao gồm mức nhỏ. APD-001 Bảo gửi Linh, APD-002 A1 hai kiện, APD-003 B1 Pickup, APD-004 A1 COD, APD-005 A2 cách ly, APD-006 giao Personal, APD-007 hỗ trợ, APD-008 đang vận chuyển.
- APD-009–016 lần lượt chuẩn bị kho, nộp quỹ, đối soát, bảng kê, nhận Pickup về trạm, giao lại, xem xét hoàn và nhập hàng loạt. Hai nhóm tiếp theo lặp loại hành trình với dữ liệu khác. Không tự ghi đích kịch bản. Giao lại theo policy phiên bản của lô, không bắt mọi lô quay về trạm hoặc tự cho phép giao lại.
- [Mở rộng](../../scripts/dev/demo/extended) gồm 55 hồ sơ bổ sung, 6 Merchant, 12 cơ sở, 24 điểm, 72 liên kết một chiều, 62 phương án và 436 đầu vào với 604 kiện. Dùng `plan --extended` để kiểm toàn bộ. Không đồng nhất A/B, A1/A2/B1 giữa hai namespace theo tên. Không thay địa chỉ cũ hoặc suy quyền trạm từ O/H/F. Xem [quy trình khác](../../scripts/dev/demo/extended/workflows.json) cho ca mời nhân viên, API, ngoại tuyến, sai lệch và Partner.
- [48 task](../../scripts/dev/demo/extended/task-cases.json) tham chiếu ca N01, không thay checklist. CUR-03 và OPS-03 dùng ví dụ một kiện cho ca thường. Muốn thử quét thiếu 1/2 phải dùng lô hai kiện riêng như APD-002 ở đúng bước. Nhận thiếu ở Hub có thể tham khảo NET-0281, kiểm đúng DN-H và chỉ chuyển giữ kiện đã nhận. Không làm thay đổi lô đã nghiệm thu.
- `compare` chỉ so sáu báo giá, kể cả khi trường goal có bước xa hơn. `topology` gồm 0–3 Hub, dùng chung NET-0088. Cùng lần chọn thì giữ mức giới hạn báo giá. Không thực hiện Booking lần hai khi chuyển lô. `walkthrough` gồm 16 điểm dừng. `shop-a-cod` dùng **năm đơn khác nhau** cho chuẩn bị, thu, nộp, đối soát và bảng kê. Nêu rõ khi đổi đơn hoặc kỳ.
- APD-016/032/048 và NET-0224/0293/0297 chỉ qua MER-04, không nhập lại từng đơn. Preview theo mẫu máy chủ tại `/api/v1/merchant-organizations/{organizationId}/shipment-imports`, kiểm `shipment.import` và `shipment.draft.read` đúng kho. Commit còn cần `shipment.draft.write`. Preview không tạo đơn. Dùng key ổn định cho từng thao tác, kiểm dòng lỗi trước commit.

## Đối chiếu tuyến nhiều Hub và quyền tại từng điểm

Tra theo `reference` trong [yêu cầu](../../scripts/dev/demo/extended/requests.json),
ghép `route_plan` với `routes[].id` trong [Network](../../scripts/dev/demo/extended/network.json)
và đối chiếu [giá minh họa](../../scripts/dev/demo/extended/expected.json).
Ba ví dụ dưới đây đều là Personal một kiện 1 kg, non-COD. Các số VND là kết quả
mẫu V1, không dùng để xác nhận báo giá thật hoặc cài biểu phí.

| Ca | Đường ROAD có hướng | Giá mẫu VND | Dừng tại |
|---|---|---|---|
| NET-0055 · RT-13 | VT-1 → VT-H → SG-H → SG-2 | ECO 16.000 + 6.000 = 22.000 | PICKUP_WAIT, chưa có chứng cứ lấy kiện |
| NET-0064 · RT-15 | VT-1 → VT-H → DN-H → DN-2 | STD 21.000 + 14.000 = 35.000 | PICKUP_RECEIVE, kiểm trạm nhận từ Courier |
| NET-0088 · RT-21 | SG-1 → SG-H → HN-H → HN-2 | STD 21.000 + 22.000 = 43.000 | Chỉ Quote trong compare, không chạy Intake khi dùng chung lô |

<a id="pickup-scope"></a>
<a id="dispatcher-pickup"></a>
**Dispatcher · DSP-02** (SOURCE/TEST LOCAL/TEST)

- [Danh sách chờ lấy](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7769987296) cần `SITE_READ` và `PICKUP_ASSIGNMENT_READ` tại cùng trạm đến khi giao dịch hoàn tất. Đối chiếu [ứng viên Orders](https://github.com/phamquoainam/logistics-capstone-project/blob/a17f8f6ed5ec69feb43c05cffe8123fa57fa5b97/app/backend/src/main/java/com/elogistic/backend/orders/api/PickupRequestReads.java) với lịch sử BOOK của Dispatch. Chỉ hiện `locality` và `administrativeArea` khi yêu cầu còn mở, đúng phiên bản, đúng trạm và chưa từng phân công. Không suy địa bàn từ mã vùng. Không trả dòng địa chỉ, tên hoặc điện thoại. Không lưu địa bàn vào log, cache, sự kiện hay biên nhận.
- [Phân công lần đầu và tra cứu theo khóa gốc](https://github.com/phamquoainam/logistics-capstone-project/pull/218#issuecomment-7769978562) đều cần thêm `PICKUP_ASSIGNMENT_WRITE`. Kiểm ca có READ nhưng thiếu WRITE. Khi mất phản hồi, tra đúng khóa, phiên bản yêu cầu, phiên bản trạm và Courier ban đầu. Không gửi lại lệnh theo lựa chọn mới.
- Khi người gửi đổi lịch hoặc hủy trước khi phân công, phiên bản cũ phải bị chặn. Kiểm cả trường hợp mất quyền giữa giao dịch. Yêu cầu đã phân công phải rời danh sách chờ, không tự chuyển quyền giữ kiện. Nếu chưa có nguồn kiểm chứng hoặc quyền tại trạm, ghi nhận bước bị chặn.

**Courier lấy hàng · NET-0055 và NET-0064.** Kiểm loại dịch vụ trước khi lập kế hoạch. Hai mục tiêu `PICKUP_WAIT` và `PICKUP_RECEIVE` đều cần Pickup từ bước báo giá. NET-0055 dừng khi chờ lấy. Với NET-0064, trước khi quét, kiểm danh sách không trả địa chỉ. Chỉ mở [chi tiết CUR-05](https://github.com/phamquoainam/logistics-capstone-project/blob/b2e2e7cce8dcf8573ed2f67cccf8d405a7230f46/specs/010-pickup-dispatch-execution/design.md#cur05-pickup-address) bằng phiên Native của đúng Courier có `SITE_READ` và `PICKUP_TASK_READ` tại Station. Đối chiếu đúng ba trường từ địa chỉ người gửi đã chốt khi Booking. Từ chối khi sai Courier, sai phiên bản, mất quyền hoặc sau COLLECT/FAIL. Không ghi địa chỉ vào bằng chứng, nhật ký, biên nhận hay cache. Lệnh ghi và tra cứu kết quả cần thêm `PICKUP_CONFIRM`.

**Station nhận từ Courier.** VT-1 cần mapping và quyền thực trên target. Alias `pickup-vt` và các điểm O/H/F không thay thế được. Với NET-0064, kiểm Station trên Booking và request, assignment/version, proof đã commit, đúng Courier giữ kiện và [quyền OPS-10](https://github.com/phamquoainam/logistics-capstone-project/blob/997f8d645b6fa10f4b38323296ce4882f62ce319/app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/StationReceivingScope.java) tại cùng Station.

| Thao tác NET-0064 | Quyền hiện hành bắt buộc tại VT-1 |
|---|---|
| Xem | `SITE_READ` + `PICKUP_RECEIVING_READ` |
| Xác nhận | `SITE_READ` + `PICKUP_RECEIVING_READ` + `PICKUP_RECEIVING_CONFIRM` |
| Đối chứng thiếu READ | Chỉ có `SITE_READ` + `PICKUP_RECEIVING_CONFIRM` phải bị chặn trước khi ghi, không tạo biên nhận hoặc chuyển custody. |

Đối chiếu [L011](https://github.com/phamquoainam/logistics-capstone-project/blob/b2e2e7cce8dcf8573ed2f67cccf8d405a7230f46/specs/010-pickup-dispatch-execution/design.md#l011-orders-tracking) trên cùng bộ kiện. Quét không chuyển custody. Sau CONFIRM thành công, kiểm biên nhận, chuyển giao và Tracking cùng giao dịch. Khôi phục bằng khóa gốc phải trả đúng biên nhận và không phát lại sự kiện. Nếu mới có kiểm thử ghép SQL, giữ ca nhận thật chưa nghiệm thu.

Không đi tiếp chỉ vì có tuyến mẫu. Mỗi chặng cần quyền Driver ở hai đầu, Trip, Seal, assignment và custody hiện hành. Đối chứng Partner riêng trong [workflows](../../scripts/dev/demo/extended/workflows.json) dùng `agent-vt` tại VT-P về VT-1 và chặn `agent-sg` ngoài phạm vi.

<a id="cod-scope"></a>
**Courier thu hộ · shop-a-cod.** Chỉ Business Drop-off mới, số nguyên 1–10.000.000 VND cho cả vận đơn. Đối chiếu số tiền do máy chủ chốt với [hợp đồng FIN-02](https://github.com/phamquoainam/logistics-capstone-project/blob/3ee53a432b558dc329d4f5207eed5439dbd573b1/app/backend/src/main/java/com/elogistic/backend/finance/api/CourierCodCollections.java). Đúng Courier, trạm, phân công và custody. Quyền tại trạm gồm `SITE_READ`, `DELIVERY_ASSIGNMENT_READ`, `DELIVERY_CONFIRM` và `COD_COLLECTION_READ`. Thử chỉ đọc phải bị chặn khi xác nhận. Thêm `COD_COLLECTION_CONFIRM` mới được xác nhận tiền mặt mô phỏng khi đủ POD từng kiện của cùng một lần giao. Thiếu kiện hoặc sai số tiền phải chặn. Đối chiếu một biên nhận thu độc lập khi gửi lại cùng khóa. Không tự ghi đã nộp quỹ.

Nam đã duyệt SOURCE/TEST cô lập cho [Pickup V88](https://github.com/phamquoainam/logistics-capstone-project/blob/b2e2e7cce8dcf8573ed2f67cccf8d405a7230f46/specs/010-pickup-dispatch-execution/design.md#m51-pickup-local-test-policy) và [Business COD FIN-02](https://github.com/phamquoainam/logistics-capstone-project/blob/3ee53a432b558dc329d4f5207eed5439dbd573b1/specs/017-cod-collection-cashier-remittance/design.md). Dùng hai hợp đồng ở nhánh tương ứng khi tích hợp, kiểm lại revision trước khi chạy. Không ghép Pickup với COD. Không suy quyền cấp grant, cài policy, chạy migration hay tạo lô trên target dùng chung từ các ca này.

## Đối chiếu Pricing và luồng thật

[Giá gói](../../scripts/dev/demo/extended/pricing.json) là phép thử ngoại tuyến. `expected.json` chỉ dùng trong verifier. Bảy dịch vụ mẫu tính theo tổng gram quy đổi, bậc vượt 1 kg, bốn vùng và ưu đãi CT-A-STD. Mốc V1/V2 năm 2030 không thay đồng hồ, version hay giá thật. Không áp AIR, RAIL, CITY hoặc gán STD thành ROAD_STANDARD. Ví dụ 1 kg SG–HN cùng kích thước có thể cho 43.000 đồng ở STD, bằng phép thử INTER của V20, dù cách tính khác nhau.

[Chính sách D1/D3](../decisions/shipping-policy-v1-owner-packet.md) và [V20](../../app/backend/src/main/resources/db/migration/V20__approved_personal_pilot_quote_booking.sql) dùng ROAD_STANDARD, bốn tuyến mô phỏng có hướng, INTRA/INTER. Mỗi kiện lấy số lớn hơn giữa trọng lượng thực và quy đổi theo hệ số 5.000, làm tròn lên bậc 500 g rồi cộng cước từng kiện. Giữ gram, đổi cm sang mm. Kiểm giới hạn kích thước, vòng đo, 20 kg thực mỗi kiện và tối đa 5 kiện. Khi chạy thật dùng phiên bản đang có hiệu lực, entitlement, hợp đồng, TTL và snapshot từ Pricing. Không ép tuyến hoặc sửa giá cũ.

1. **Trước khi chạy** đối chiếu SHA, CI, project và DB vật lý, volume, migration, readiness, TLS, Mailpit nội bộ, tài khoản có nguồn gốc, actor, quyền, hạn, cap và cleanup theo [Runtime Testing](../tasks/RUNTIME-TESTING.md). Thiếu target, opt-in hoặc thẩm quyền thì dừng trước thao tác ghi. Không khởi chạy seed tự động. Không dùng Gmail, kênh thật, thông tin thật hay phiên cũ. Không dùng demo-001 thay cohort này.
2. **Ánh xạ** theo ID thật, kiểm Merchant, kho, site, năng lực và hướng từng chặng. Thực hiện theo [quyền](../portal/role-scenarios.md). Xác minh liên hệ thử, loại hàng, số lượng và giá trị khai báo, không mặc định từ ví dụ. Personal qua [bản nháp](../../contracts/openapi/personal-shipping-drafts.yaml) và [Quote/Booking](../../contracts/openapi/personal-pilot-booking.yaml). Business qua đúng workspace và kho. Pickup cần yêu cầu mới non-COD trước Quote, slot còn hiệu lực và đúng một Station nhận.
3. **Bàn giao** theo người đang giữ từng kiện, kiểm Trip, Seal và chặng mới. ARRIVE không thay Receiving, phân công không thay Release, chuẩn bị kho không thay Pickup. Thiếu điều kiện, ghi bước thực tế. Trình diễn bằng cùng chuỗi ID từ nhãn đến Tracking và Notice, đối chiếu dashboard và chi tiết với API và PostgreSQL.
4. **Tiền** theo [FIN-02](../tasks/03-nam/FIN-02.md). Chỉ Business Drop-off mới, 1–10.000.000 VND nguyên được server chốt khi báo giá. Đổi tiền phải báo giá lại. Không tự cấp Operator quyền tài chính. Chỉ thu tiền mặt mô phỏng một lần cho đủ kiện cùng Courier và lần giao với POD từng kiện, xác nhận độc lập và biên nhận UTC. Thiếu kiện dừng xử lý ngoại lệ. Cashier khác Courier, đếm từng khoản, giữ thiếu, tách thừa và mở chênh lệch. Không tự bù trừ, ghi PAID hoặc sửa cước UNPAID.
5. **Khôi phục** dùng journal hiện có của operator cho từng target, namespace, reference, bước, digest, ID thật, version, key gốc và receipt. Đọc lại trạng thái server trước khi ghi hoặc thử lại. Thiếu kết quả thì đối soát, không đổi key hay gửi mù. Thử chạy lại, ngắt giữa chừng và kiểm số lượng nghiệp vụ sau restart. Thu hồi đúng grant, phiên và cờ tạm ngay khi xong, lỗi hoặc hết hạn. Không sửa bảng trực tiếp hoặc xóa volume.

### Runtime TEST lưu bền

Với installation được Owner duyệt riêng, Stop/Start giữ named volumes, khóa cấu hình,
tài khoản, ID nghiệp vụ và biên nhận. Seed Pack vẫn là đầu vào; chỉ owning workflows
được tạo Booking, scan, custody và chứng từ. Quyền demo phải có scope, khả năng thu hồi
và thời hạn phù hợp với guard hiện hành; restart không tự gia hạn quyền.

Nguồn người phân ca/thu ngân TEST dùng `identity.cashier-roster.enabled=true`,
`identity.cashier-roster.file` và `identity.cashier-roster.sha256`.
File private phiên bản 1 gồm `schemaVersion`, `revision`, `database`, `runtimeRole`,
`people`, `memberships`, `couriers`; mỗi membership giữ account/person binding,
Station, R19/R23, revision, hiệu lực và lịch sử thu hồi. File không cấp IAM grant.
Adapter kiểm digest, exact database/runtime, quyền hiện hành, thời gian máy chủ,
SoD và khóa account đến commit. Thiếu hoặc sai nguồn phải chặn.
Thay roster cần dừng Backend, giữ revision cũ, cài revision/digest mới rồi khởi động lại.
Không có HTTP upload hoặc chỉnh roster từ portal; Production không dùng adapter TEST.
