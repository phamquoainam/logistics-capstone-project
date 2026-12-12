# [CUR-02] Quét barcode và ghi nhận bằng chứng hiện trường

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUR-02` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cur-02) (nguồn duy nhất) |
| Branch đề xuất | `feature/cur-02` |
| Portal / menu | Courier Mobile / Scanner, Evidence |
| Dependency tham chiếu (xem increment bên dưới) | [CUR-01](../01-triet/CUR-01.md) |
| Đầu ra được dùng bởi | [CUR-03](../01-triet/CUR-03.md), [CUR-05](../01-triet/CUR-05.md), [CUR-06](../01-triet/CUR-06.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §10, §26, §42 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện quét barcode và ghi nhận bằng chứng hiện trường trong phạm vi Courier Mobile / Scanner, Evidence. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUR-01](../01-triet/CUR-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Courier có Assignment, Courier khác.

**Không thuộc phạm vi / tránh dư thừa:** Không tự chuyển custody sau scan hoặc upload. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

CUR-02.a — scanner và evidence service contract/test độc lập với assignment fixture test-only; .b — scan nhãn thật và assignment thật ở CUR-03/CUR-06. Consumer chỉ cần .a; không lấy .a làm full runtime acceptance.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [C-S1-02](../TASK-MAPPING.md#c-s1-02), [C-S1-03](../TASK-MAPPING.md#c-s1-03), [C-S4-06](../TASK-MAPPING.md#c-s4-06), [C-S5-04](../TASK-MAPPING.md#c-s5-04), [C-S6-05](../TASK-MAPPING.md#c-s6-05), [C-S7-01](../TASK-MAPPING.md#c-s7-01)

## 3. Business workflow & rules

1. Tích hợp quét mã và nhập mã dự phòng.
2. Lưu evidence reference, actor, timestamp và assignment context qua API.
3. Hiển thị lỗi barcode, upload lỗi và retry an toàn.

**Ràng buộc hành vi:** Chỉ upload khi assignment hợp lệ; scan trùng phản hồi tại chỗ; từ chối camera vẫn có nhập tay.

**Data invariants:** Evidence metadata id, assignment, parcel tùy scope, actor, object reference, checksum/time; unique idempotency theo actor/operation; object private, xử lý orphan khi upload lỗi.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Courier Mobile / Scanner, Evidence. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUR-02 — Quét mã kiện](../wireframes/CUR-02.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Scanner có camera permission, nhập mã tay, preview mã và kiện, phản hồi scan trùng/sai; Evidence có ảnh/chứng từ được phép, tiến độ upload, retry và trạng thái đã lưu; không hiển thị thông tin ngoài nhiệm vụ.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Quét mã kiện | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Evidence: preview ảnh, tiến độ upload, lỗi/retry và metadata đã lưu |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ upload khi assignment hợp lệ; scan trùng phản hồi tại chỗ; từ chối camera vẫn có nhập tay |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Camera / vùng quét | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Nhập mã thủ công | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Kết quả kiểm tra mã và nhiệm vụ | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Kiểm tra mã | CTA chính | Chỉ upload khi assignment hợp lệ; scan trùng phản hồi tại chỗ; từ chối camera vẫn có nhập tay |
| Thêm bằng chứng | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không tự chuyển custody sau scan hoặc upload. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ upload khi assignment hợp lệ; scan trùng phản hồi tại chỗ; từ chối camera vẫn có nhập tay. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST validate-scan theo assignment và barcode; POST evidence upload/complete với idempotency, kiểm MIME/size/content, ownership; GET evidence metadata có scope; bằng chứng không tự chuyển custody.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ upload khi assignment hợp lệ; scan trùng phản hồi tại chỗ; từ chối camera vẫn có nhập tay |
| Transaction / retry | Evidence metadata id, assignment, parcel tùy scope, actor, object reference, checksum/time; unique idempotency theo actor/operation; object private, xử lý orphan khi upload lỗi. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Evidence metadata id, assignment, parcel tùy scope, actor, object reference, checksum/time; unique idempotency theo actor/operation; object private, xử lý orphan khi upload lỗi.

**Tiêu chí read-back riêng:** Một evidence hợp lệ duy nhất cho cùng operation; object/metadata khớp, không có custody event mới chỉ do upload.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Mobile scanner
- evidence upload
- API validation

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/014-delivery-dispatch-and-route/spec.md) · [spec.md](../../../specs/015-lastmile-attempt-pod/spec.md) · [spec.md](../../../specs/029-courier-offline-sync/spec.md); reuse: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Baseline ở bảng trên là lịch sử, không phải đánh giá readiness hiện tại.** Binding và gap đã đối chiếu lại ngày 07/12/2026 ở mục 7.1 dưới đây. Network/Operations facts vẫn do Hoàng sở hữu; không tự tạo grants/proof/custody.

### 7.1. Binding hiện hành và acceptance CUR-02.a/b

CUR-02.a giữ public model/error/transport tại [evidenceTransport.ts](../../../app/frontend/mobile/src/features/scanning/evidenceTransport.ts) và service tại [courierScanEvidenceService.ts](../../../app/frontend/mobile/src/features/scanning/courierScanEvidenceService.ts). Factory, assignment mẫu và in-memory object/metadata chỉ ở [test fixture](../../../app/frontend/mobile/__tests__/fixtures/scopedFixtureEvidenceTransport.ts), được [CourierScanEvidence.test.tsx](../../../app/frontend/mobile/__tests__/CourierScanEvidence.test.tsx) gọi tường minh. App/Shell không inject fixture hay giả quyền camera. Tab Scan chung trả UNAVAILABLE vì không có producer chung được đăng ký; không lấy UI đó làm bằng chứng quét thật. Contract fixture cho .a được phép theo mục 2, nhưng chưa thay thế M0 genuine shell/runtime và DoD tích hợp.

CUR-02.b tái sử dụng các workflow có owner, không yêu cầu endpoint scan/upload chung trùng chức năng:

- Line-haul: [CourierLinehaulHandoverScreen](../../../app/frontend/mobile/src/features/handover/CourierLinehaulHandoverScreen.tsx) và service cùng thư mục đọc Trip/Seal/full Parcel set thật, journal original key/ETag trước khi gửi. **Đính chính baseline33db/64f/441:** Handover trước đây chỉ có camera; mô tả đã có nhập tay là sai. Follow-up này bổ sung `handover-manual-code` / `handover-manual-submit` khi camera chưa được cấp quyền, qua cùng `submitScan`/service và exact Seal-first/full-Parcel/duplicate/currentness guards, không tạo camera permission hay tự sinh barcode. Draft xóa khi đổi Trip/resource denial và sau server ACK. Nhập đúng mã nhãn là input thủ công tường minh, không phải camera/sensor attestation; genuine primary camera acceptance vẫn bắt buộc riêng. [Contract](../../../contracts/linehaul-transfer/README.md) và backend owner giữ receipt/audit/currentness; scan/Courier checklist không tự chuyển custody.
- Nhận tải: [CourierDeliveryReleasePanel](../../../app/frontend/mobile/src/features/delivery/CourierDeliveryReleasePanel.tsx) và service dùng [Station Release contract](../../../contracts/station-delivery-release/README.md): own assignment hiện hành, labels đầy đủ, scan/confirm HTTPS với exact version/key. Chỉ Ops finalization sau đủ hai phía mới đổi custody; scan/upload không thay thế finalization.
- Delivery evidence: [CourierDeliveryCompletionPanel](../../../app/frontend/mobile/src/features/delivery/CourierDeliveryCompletionPanel.tsx), completion service và [courierPodPhoto](../../../app/frontend/mobile/src/features/delivery/courierPodPhoto.ts) dùng [bốn route đã đăng ký](../../../contracts/courier-delivery/README.md#native-wire-starting-proposal): GET delivery, POST pod-reservations, PUT raw POD, POST delivered, dưới `/api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}`. Policy LOCAL/TEST đã duyệt: một JPEG/PNG ≤5 MiB, actual server ClamAV CLEAN/private store/7 ngày; current released assignment + `DELIVERY_CONFIRM`, server actor/time. Capture/reserve/accepted upload đều chưa phải Delivered. PDF/10 MiB trong foundation fixture không phải live policy. Không tự mở rộng offline queue hoặc nghiệp vụ Spec029.

| Case bắt buộc | Mapping vào workflow hiện có / evidence thực | Phần còn phải nghiệm thu |
|---|---|---|
| U01 | Handover và Release đọc labels/assignment từ owning API; Completion chụp/preview/upload POD. [Nam actual Native Personal/Business](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7468790691) đã chạy mỗi case trên một DB nhất quán: Booking/two legs/release → camera/HTTPS/ClamAV/private POD → explicit Delivered từng Parcel → restart → Customer/Public/Notice/API/PG cùng IDs. | Bằng chứng đó không khẳng định native camera scan nhãn CUS-04 trong cùng case. Cần scan camera/nhập mã nhãn thật qua Handover/Release và đối chiếu scan receipt + POD trong acceptance target tương thích; shared M4-06 trên develop sau merge vẫn thiếu. Hai DB độc lập không ghép thành một E2E. |
| UI01 | Dedicated screens có camera permission/manual input, lỗi mã sai/trùng, pending recovery, preview và nút Delivered riêng. `CourierLinehaulHandover`, `CourierDeliveryRelease`, `CourierCompletionPanel` component cases và actual Native POD UI ở handoff trên cung cấp từng phần. | Native permission-denied/manual scan/duplicate feedback và trạng thái task thực trên shared target cần ghi nhận riêng; component fixtures không phải camera runtime PASS. Tab Scan unavailable không thay thế workflow này. |
| D01 | Owning scan/confirmation tables và receipt/audit ở V61/V73; Orders V74 reservation/evidence/attempt. `stationDeliveryReleaseUsesNativeTwoPartyExactSetAndPreservesReceipts` và hai `courierCompletionPersistsFresh{Personal,Business}AfterGenuineRelease` kiểm PG/persistence/rollback. Native P/B handoff có same-record API/PG sau actual upload. | Read-back shared cohort phải tách checkpoint sau scan, sau accepted POD, trước explicit Delivered: đúng binding/bytes/checksum/actor/server time, một accepted evidence, không có custody/terminal/event mới chỉ do scan/upload. Không lấy kết quả sau Delivered làm bằng chứng checkpoint trước đó. |
| R01 | `CourierLinehaulHandover.test.tsx`, `CourierDeliveryRelease.test.tsx`, `CourierCompletionRecovery.test.tsx` giữ original command qua response-loss/restart, reconcile accepted upload trước resend. Actual Native P/B force-stop/restart hiển thị persisted Delivered. | Genuine upload response-loss/retry/reload cùng operation trên shared target chưa được chứng minh bởi restart sau Delivered. Giữ exact key/body/bytes, đọc lại count và không thêm effect; không re-create business record. |
| N01 | Handover kiểm Seal/full Parcel set; Release từ chối foreign/duplicate trước gửi. `CourierDeliveryRelease` case `blocks partial foreign duplicate and already confirmed scans without storing or writing facts`; genuine PG release cases kiểm SQL foreign/wrong binding/rollback. | Native nhập/quét mã ngoài task thực + HTTP/PG không đổi trong target acceptance; current foreign-Courier HTTP observation là case riêng, không dùng disabled-login401 thay resource denial. |
| N02 | Release giữ fallback nhập nhãn hiện hữu. Handover mới bổ sung fallback sau441; hai case RED vì thiếu TextInput → GREEN kiểm denied permission, exact Seal/Parcel, foreign/duplicate rejection, original keys và draft clearing. Case thứ ba chứng minh manual và stale queued-camera callback gây2service entries trước shared guard →1entry sau shared synchronous guard. Foundation fixture coverage giữ nguyên. | Cần APK/source binding mới trước clock để chạy Handover fallback thực; frozen4315/APK893f chưa có UI này, không được relabel hoặc dùng làm bằng chứng đã chạy. Deny camera trên installed app, nhập nhãn thật, đối chiếu receipt/current assignment và không đổi custody. Nhập tay không thay primary camera scan hoặc ảnh POD bắt buộc. |
| N03 | `CourierPodPhoto` / `CourierPodUploadFiles` từ chối size/type/signature/content thay đổi; server completion tests kiểm actual policy/inspection. Metadata hợp lệ chỉ từ server CLEAN opaque proof. | Direct actual HTTPS unsupported MIME/bytes trên current released assignment, kiểm no accepted metadata/attempt và private cleanup, nếu chưa có exact compatible proof. Không hồi sinh generic PDF upload để thử. |
| N04 | Completion recovery cases giữ upload key/metadata/private copy, reconcile server accepted POD và journal replacement khi ACK không chắc chắn; genuine PG writer kiểm replay/concurrency. | Actual lost-response/retry cùng original upload + PG/object read-back chưa được Native P/B happy/restart proof bao phủ. Phải kiểm một accepted evidence/object và zero terminal/custody do upload, không fabricate network success. |

Các PG case cụ thể đã được [owner tái xác minh trong artifact4893](https://github.com/phamquoainam/logistics-capstone-project/pull/136#issuecomment-7483508796): PASS từng identity trong artifact có Network case khác FAIL; token verifier/scan input của component PG test vẫn là fixture, không phải Mobile/HTTPS proof. Không gọi artifact đó full CI GREEN. M3/M4 negative/race/rollback tương thích được tái sử dụng trong scope đã chứng minh, không bắt chạy lại tất cả trên shared target.

[Nam đã đối chiếu lại exact Native P/B subset](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7484819442) và [Hoàng đã đối chiếu bảy fixture identities cùng PG predicates](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7484942641). `CourierCompletionWriterPostgresCases.verify` kiểm `TerminalDeliveryFacts.State.NONE` ngay sau accepted photo, trước explicit Delivered; snapshot `actual-custody` được so sánh qua cả writer sequence. Đây là bằng chứng upload chưa Delivered và custody invariant của sequence, không phải một standalone immediate-upload-only custody test. Artifact5b8 cũng có hai writer methods PASS dù overall PG FAIL do Network. Bằng chứng native line-haul5743 cũ giữ nguyên scope/records riêng; không ghép vào POD P/B hay U01 shared mới.

**Disposition:** factory isolation là source correction; dedicated scan/release/POD producers đã có, không có yêu cầu implementation endpoint chung mới từ mapping này. Những gap còn lại ở bảng là genuine runtime/evidence/target integration và legal merge/postmerge; nếu runtime phát hiện lỗi thì sửa owning workflow tương ứng. CUR-02.a TESTING, .b IN_PROGRESS và parent IN_PROGRESS, đồng bộ còn pending canonical merge. Không thu hẹp tiêu chí U01/UI01/D01/R01/N01–04 hoặc tuyên bố full task/M0–M4 DONE.


## 8. Implementation plan & Docker Compose

1. Đối chiếu code/evidence hiện có và thực hiện mục 7; không viết lại phần đã đạt.
2. Chuẩn bị contract và dữ liệu đầu vào; triển khai business logic + persistence + API, sau đó nối UI/consumer (có thể làm song song).
3. Chạy test liên quan, khởi động môi trường dev/test bằng `docker compose up -d`; dùng build/recreate service thay đổi khi cần, xác minh revision và readiness. Chi tiết lệnh ở [RUNTIME-TESTING](../RUNTIME-TESTING.md).
4. Thao tác thật qua emulator / thiết bị Mobile kết nối Backend Compose và Web consumer liên quan; kiểm UI, DevTools/API, PostgreSQL.
5. PR + required CI, merge hợp lệ, kiểm lại luồng bị ảnh hưởng trên actual develop. Không rebuild toàn bộ stack sau mỗi chỉnh sửa nhỏ nếu không cần.

## 9. Test cases — runtime acceptance

**Dữ liệu:** test account đúng scope và account đối chứng; tạo upstream bằng luồng nghiệp vụ thật hoặc fixture chỉ cho scoped tests. Kịch bản U01 dưới đây giữ phạm vi liên module của V2; nếu có read-back downstream chưa sẵn sàng, kiểm output của task trước và kiểm downstream tại increment/milestone ghi ở mục 2. Không tick parent DONE nếu tiêu chí bắt buộc của parent còn thiếu.

| Case | Precondition | Steps / input | Expected result |
|---|---|---|---|
| CUR-02-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Mở task được giao, scan mã nhãn từ CUS-04, upload ảnh test rồi reload app; đối chiếu màn task và evidence được phép trên Operations nếu có. | Một evidence hợp lệ duy nhất cho cùng operation; object/metadata khớp, không có custody event mới chỉ do upload. |
| CUR-02-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ upload khi assignment hợp lệ; scan trùng phản hồi tại chỗ; từ chối camera vẫn có nhập tay; Không tự chuyển custody sau scan hoặc upload |
| CUR-02-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Một evidence hợp lệ duy nhất cho cùng operation; object/metadata khớp, không có custody event mới chỉ do upload. |
| CUR-02-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Một evidence hợp lệ duy nhất cho cùng operation; object/metadata khớp, không có custody event mới chỉ do upload; không tạo thêm side effect khi chỉ đọc. |
| CUR-02-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Scan mã ngoài assignment | Không nhận mã; không tạo custody |
| CUR-02-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Từ chối camera | Có nhập mã tay, không crash |
| CUR-02-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Upload file sai loại | Từ chối, không ghi metadata hợp lệ |
| CUR-02-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Retry upload cùng operation sau lỗi mạng | Không nhân đôi evidence/object hợp lệ |

**Toàn bộ negative coverage gốc cần bảo toàn:** Scan mã khác nhiệm vụ, từ chối camera, upload file sai loại và retry sau lỗi mạng; không tạo trạng thái giao nhận.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Quét mã hợp lệ đọc đúng kiện.
- [ ] Mã sai hoặc ngoài assignment bị từ chối.
- [ ] Retry upload không tạo bằng chứng trùng.
- [ ] Một evidence hợp lệ duy nhất cho cùng operation; object/metadata khớp, không có custody event mới chỉ do upload.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cur-02).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Scan chỉ là quan sát, không tự đổi custody hoặc xác nhận giao hàng.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
