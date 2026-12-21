# [CUR-07] Failed Attempt, giao lại và bàn giao kiện chưa giao

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUR-07` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cur-07) (nguồn duy nhất) |
| Branch đề xuất | `feature/cur-07` |
| Portal / menu | Mobile / Failed Delivery; Operations / Reattempt |
| Dependency tham chiếu (xem increment bên dưới) | [CUR-04](../01-triet/CUR-04.md), [OPS-02.a](../02-hoang/OPS-02.md) |
| Đầu ra được dùng bởi | [CUR-08](../01-triet/CUR-08.md), [OPS-11](../02-hoang/OPS-11.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §26, §28–29 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện failed attempt, giao lại và bàn giao kiện chưa giao trong phạm vi Mobile / Failed Delivery; Operations / Reattempt. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [CUR-04](../01-triet/CUR-04.md), [OPS-02](../02-hoang/OPS-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Delivery Courier, Dispatcher, Station Clerk.

**Không thuộc phạm vi / tránh dư thừa:** Không cho sửa attempt đã đóng; không tự đặt RETURNED. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [B-S6-02](../TASK-MAPPING.md#b-s6-02), [C-S4-08](../TASK-MAPPING.md#c-s4-08), [C-S6-01](../TASK-MAPPING.md#c-s6-01), [C-S6-02](../TASK-MAPPING.md#c-s6-02), [C-S6-03](../TASK-MAPPING.md#c-s6-03), [C-S6-04](../TASK-MAPPING.md#c-s6-04), [C-S8-04](../TASK-MAPPING.md#c-s8-04)

## 3. Business workflow & rules

1. Ghi lý do thất bại và evidence theo policy.
2. Tạo attempt/assignment mới khi được phép giao lại.
3. Gửi yêu cầu trả kiện về Station và xác nhận phía Courier.

**Ràng buộc hành vi:** Chỉ submit khi attempt hợp lệ; giao lại tạo attempt mới; chờ receipt trước chuyển holder.

**Data invariants:** DeliveryAttempt bất biến kết quả, assignment version, failure reason/evidence, return handoff link; unique active assignment; FK shipment/parcel.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Mobile / Failed Delivery; Operations / Reattempt. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUR-07 — Ghi nhận giao thất bại](../wireframes/CUR-07.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Failed Attempt form có reason theo policy, evidence, xác nhận; danh sách failed tasks và reattempt ở Dispatch; màn Return to Station hiển thị kiện chờ bàn giao, receipt; attempt cũ chỉ đọc.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Ghi nhận giao thất bại | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Operations: failed queue và reattempt action; app: return handoff, receipt |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Chỉ submit khi attempt hợp lệ; giao lại tạo attempt mới; chờ receipt trước chuyển holder |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Nhiệm vụ và kiện | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Lý do theo policy | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Bằng chứng cần thiết | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác nhận kết quả | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Ghi nhận thất bại | CTA chính | Chỉ submit khi attempt hợp lệ; giao lại tạo attempt mới; chờ receipt trước chuyển holder |
| Quay về Station | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không cho sửa attempt đã đóng; không tự đặt RETURNED. Mọi biến thể phải giữ được thao tác chính và điều kiện: Chỉ submit khi attempt hợp lệ; giao lại tạo attempt mới; chờ receipt trước chuyển holder. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST fail attempt, GET reattempt candidates, POST reassign theo chính sách; POST return handoff request; giữ lịch sử, kiểm custody và assignment, không tự đóng return.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Chỉ submit khi attempt hợp lệ; giao lại tạo attempt mới; chờ receipt trước chuyển holder |
| Transaction / retry | DeliveryAttempt bất biến kết quả, assignment version, failure reason/evidence, return handoff link; unique active assignment; FK shipment/parcel. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

DeliveryAttempt bất biến kết quả, assignment version, failure reason/evidence, return handoff link; unique active assignment; FK shipment/parcel.

**Tiêu chí read-back riêng:** Attempt cũ còn nguyên, attempt mới có ID riêng nếu được phép; không RETURNED/custody Station trước giao dịch thật.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Attempt service
- reattempt dispatch
- return handoff

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/015-lastmile-attempt-pod/spec.md) · [spec.md](../../../specs/016-returns-reverse-logistics/spec.md); reuse: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Source candidate đã đối chiếu.** V74 ghi `orders.delivery_attempt` bất biến với outcome `DELIVERED`. `CourierDeliveryCompletions` và màn hình hiện hành hỗ trợ Delivery/POD sau Release. `TerminalDeliveryFacts` đọc terminal fact theo kiện. Failed attempt, reattempt và handback cần contract trên cùng Shipment, Parcel và lịch sử assignment. [V74](https://github.com/phamquoainam/logistics-capstone-project/blob/632f692611d312392f0c6c3e6bc1df91e18eeba6/app/backend/src/main/resources/db/migration/V74__courier_delivery_completion.sql) · [Delivery completions](https://github.com/phamquoainam/logistics-capstone-project/blob/632f692611d312392f0c6c3e6bc1df91e18eeba6/app/backend/src/main/java/com/elogistic/backend/orders/api/CourierDeliveryCompletions.java).

- Nam xác định lý do và evidence hợp lệ cho lần giao thất bại, điều kiện giao lại và thời điểm tạo attempt mới theo Spec 015. Attempt cũ giữ outcome đã ghi. Mỗi outcome cần xác định terminal fact và event cho Tracking/Notification.
- Hoàng xác định quyền ở Station và biên nhận handback theo Spec 016. Trước biên nhận hai bên, custody vẫn thuộc Courier hiện hành. Kiểm exact Parcel set, Site, version hiện hành và người giữ sau commit.
- Triết tái sử dụng màn hình công việc và cơ chế đọc lại theo khóa gốc. Acceptance bao phủ reason/evidence, actor hoặc assignment sai, conflict khi assignment đổi, retry cùng key và đúng số movement/event đã cam kết trong contract. [Spec 015](../../../specs/015-lastmile-attempt-pod/spec.md) · [Spec 016](../../../specs/016-returns-reverse-logistics/spec.md).


### CUR-07 · Chính sách giao lại non-COD đã duyệt ngày 15/12/2026

Chỉ áp dụng LOCAL/TEST. Dispatch đánh giá từng kiện sau một lần giao thất bại đã được Orders ghi nhận. Tối đa hai lần giao kể cả lần đầu. Mỗi lần có ID riêng, lý do, xác nhận của Courier và thời điểm do máy chủ ghi. Giữ nguyên lịch sử. Không dùng ảnh POD thành công làm bằng chứng thất bại.

- Người nhận vắng hoặc hẹn lại cho phép Dispatcher cùng trạm tạo **phân công mới** cho chính Courier đang giữ kiện nếu chưa bị chặn và chưa đủ 24 giờ kể từ lần thất bại đầu. Tại đúng 24 giờ cửa sổ đã đóng.
- Người nhận từ chối, hết thời hạn hoặc đã thất bại lần hai chỉ cho phép đi tiếp tới yêu cầu bàn giao về Station. Không tự chuyển người giữ, tạo movement, đánh dấu RETURNED hay xác nhận giao thành công.
- Đánh giá nội bộ [DeliveryReattemptPolicy](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/domain/DeliveryReattemptPolicy.java) trên đúng Shipment, Parcel, Site, assignment/version và người giữ. Đầu vào từ nguồn nghiệp vụ đã xác minh, không nhận cờ quyền hoặc thời điểm từ client. Kết quả không cấp quyền ghi. Khi tích hợp, phải kiểm Dispatcher và các nguồn hiện hành trong giao dịch đến commit, giữ replay theo khóa gốc.

Chưa đăng ký HTTP, quyền hay dữ liệu mới. [Phụ thuộc Orders và Station](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7739319715) còn mở. Cần hợp đồng lệnh, mã lỗi, scope IAM, lưu trữ và receipt đã thống nhất trước khi nối luồng thực.

### Nối nguồn Orders và Station

- Dùng [FailedDeliveryReads của Nam từ PR201](https://github.com/phamquoainam/logistics-capstone-project/blob/626813ee9cc3bf0d024f6d944385d12233437c03/app/backend/src/main/java/com/elogistic/backend/orders/api/FailedDeliveryReads.java). Đọc `View.result()` cùng `View.evidence()`, kiểm lại `requireCurrent` trên cùng tài nguyên trước và sau đọc. Chỉ xét `Failed` chưa có quyết định khi bằng chứng khớp toàn bộ kết quả, gồm lần xuất, lịch sử, phiên bản lần giao và tổng số lần đã xác nhận suốt đời kiện. Chặn cả `Unavailable` và `NoFailure`. Phải xác minh kết quả liên hệ có cấu trúc và loại trừ POD đã được chấp nhận tại nguồn Orders. Không suy ra thất bại từ `NONE`.
- [Quyết định 15/12](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7739784960) khác [DEC-16 ngày 13/12](https://github.com/phamquoainam/logistics-capstone-project/blob/95381e8abe563664a6f7a9d2b0073050b422f401/specs/015-lastmile-attempt-pod/design.md#dec16-failed-delivery). Orders đã [xác nhận phiên bản `CUR-07 / 2026-12-15`](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7740661766) cho lô mới Personal và Business non-COD. Không áp hồi tố, không đọc lịch sử ba lần theo giới hạn hai lần. Không coi việc không liên lạc được là hẹn lại. Sai địa chỉ cần xác minh riêng.
- [OPS-11](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7739554334) cần Station được chỉ định, xác nhận Courier và biên nhận Station khớp phiên bản, tập kiện, người giữ và movement. Không suy Station nhận từ nơi xuất. Việc xét giao lại chưa cấp phân công, xác nhận nhận trả hay xuất mới. Nếu vẫn đúng Courier đang giữ kiện và đủ điều kiện, không bắt buộc trả về Station trước lần hai. Vẫn cần phân công mới, giữ liên kết với bằng chứng custody hiện tại.

### Phân công lần hai theo từng kiện · SOURCE/TEST

[Dispatch và Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7742311095) giữ hai tham chiếu riêng. [DeliveryReattemptLink](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/DeliveryReattemptLink.java) áp dụng sau quyết định giao lại. Bước xét trước khi phân công vẫn dùng DeliveryReattemptPolicy.

- Phân công mới có ID riêng, phiên bản, Station, Courier và thời điểm ghi theo máy chủ. Mỗi kiện gắn với đúng lịch sử Orders, quyết định REATTEMPT_APPROVED, lần thất bại đầu và phiên bản của từng nguồn. Chỉ tạo liên kết khi đủ điều kiện trong cửa sổ 24 giờ. Không dùng thời điểm đọc để tính lại cửa sổ tạo phân công.
- Giữ nguyên Shipment/Parcel, ID và phiên bản phân công xuất gốc, khóa biên nhận xác nhận của Ops, movement và phiên bản custody sau xuất. Đối chiếu biên nhận gốc với toàn bộ tải đã lưu, hai xác nhận và tập quét. Không thay ID trong lệnh RELEASED của V73/V74. Việc đọc lịch sử không phụ thuộc người đang giữ các kiện khác cùng tải.
- Khi A đã giao còn B được giao lại, lệnh trên B phải dùng đúng phân công mới. Kiểm riêng người giữ B, movement và phiên bản hiện tại. B về trạm thật làm mất hiệu lực bằng chứng giữ B. Không tạo movement khi chỉ phân công lại, không mở lại A. Một lần giao thực tế tiếp theo cần ID lần giao riêng.
- Kết quả đối chiếu không cấp quyền. Provider còn phải kiểm quyền, đúng môi trường, lịch sử nguyên vẹn, quyết định, chặn nghiệp vụ, POD đã nhận và terminal đến commit trên cùng giao dịch. Không có provider, guard DB hoặc quyền ghi mới. [Đối chiếu OPS-11](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7742536772).

### Xác minh liên hệ · cập nhật ngày 16/12/2026

Áp dụng [Spec015 của Nam](https://github.com/phamquoainam/logistics-capstone-project/blob/7b58da6857669922b76aafa5343ff1dfe239ebd6/specs/015-lastmile-attempt-pod/design.md#cur07-contact-20261216) và [FailedDeliveryReads](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/FailedDeliveryReads.java) phiên bản 75913c10 thay cho cờ xác nhận cũ. Lô mới dùng VerifiedContact.verify. Cờ cũ chỉ đọc lịch sử DEC-16.

Courier chọn độc lập lý do, kết quả liên hệ và xác minh tại điểm giao. Không điền sẵn. [Mobile](../../../app/frontend/mobile/src/features/delivery/courierFailureObservation.ts) chặn tổ hợp mâu thuẫn hoặc thiếu bằng chứng và yêu cầu xác nhận lại sau mỗi sửa đổi. Giữ nguyên từng quan sát khi chuyển sang bước kiểm tra. Orders xác minh lại trước khi ghi.

- Không nghe máy và chỉ thấy cửa đóng chưa chứng minh vắng mặt. Nếu Courier đã đến đúng nơi, thử liên hệ và kiểm tra không có người đủ điều kiện nhận, giữ kết quả cuộc gọi và nguồn xác minh tại chỗ. Phân biệt với chính người nhận xác nhận vắng. Đổi nguồn làm mất hiệu lực đối chiếu cũ.
- Sai địa chỉ và không tiếp cận được là hai lý do riêng, đều không đủ điều kiện giao lại. Địa chỉ chưa rõ cần xác minh. Không tự đổi địa chỉ hay người giữ kiện.
- [Quyền DELIVERY_FAILURE_CONFIRM](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7744648355) mới duyệt SOURCE/TEST LOCAL/TEST. Hoàng phụ trách IAM. Chỉ đúng Site, phân công và phiên bản, Courier đang giữ kiện, kiểm lại đến commit. Chưa cấp grant, DB ACL, quyền ghi thật hoặc mở target.

Ngày 17/12, đối chiếu trực tiếp [Mobile cf7d8eb4](https://github.com/phamquoainam/logistics-capstone-project/blob/cf7d8eb432de2d260b4bbe39c1bfd4978073ef93/app/frontend/mobile/src/features/delivery/courierFailureObservation.ts)
với [Orders 712599b4](https://github.com/phamquoainam/logistics-capstone-project/blob/712599b4a9717fc34f9ff0dbd77eea19a285e4b1/app/backend/src/main/java/com/elogistic/backend/orders/api/FailedDeliveryCommands.java)
trong bộ thử cô lập. Duyệt tích Descartes của 6 lý do, 6 kết quả liên hệ
và 6 xác minh tại chỗ. Với Courier xác nhận, `observationProblem` và
`FailureInput` đồng ý 22 tổ hợp, từ chối 194, không lệch ca nào.
Bỏ xác nhận thì Orders từ chối cả 216. SHA-256 ma trận CSV
`E0033698666FDA8F19A067E0D27471BE917351DB9AD867DA4105A6F6525B93DE`.
Chỉ đối chiếu điều kiện đầu vào, chưa chứng minh quyền ghi hoặc kết quả lưu.

### Phạm vi quyền BC-074 · SOURCE/TEST

Đã ghép [DeliveryFailureSiteScope](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/domain/DeliveryFailureSiteScope.java) từ [Hoàng 2e76c8fc](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7744946309). Trong callback Identity đang hiệu lực, kiểm cùng giao dịch với đúng Courier và Station, đủ SITE_READ, DELIVERY_ASSIGNMENT_READ và DELIVERY_FAILURE_CONFIRM tại thời điểm hiện hành. Áp dụng khi gửi mới, tra biên nhận và phát lại. Quyền DELIVERY_CONFIRM không đủ để báo giao thất bại.

Trước commit, bên giữ giao dịch phải kiểm lại phiên, các bản cấp và phân công bằng nguồn hiện hành, đối chiếu đúng kiện, người giữ, lần xuất, lịch sử Orders và tình trạng POD. Thu hồi, hết hạn, đổi phiên bản hoặc thay bản cấp đều chặn. Chưa đăng ký provider runtime hay thay đổi quyền hiện có.

### Mobile · Chọn lý do trước bước kiểm tra

[Chi tiết kiện](../../../app/frontend/mobile/src/features/delivery/CourierDeliveryCompletionPanel.tsx) chỉ mở [bản nháp](../../../app/frontend/mobile/src/features/delivery/CourierFailureDraft.tsx) khi có danh sách lý do của đúng phân công, phiên bản, Shipment và Parcel. Kiểm tra lại trạng thái và yêu cầu chờ khi mở. Không cho chọn thất bại khi có ảnh đang xử lý, POD đã được tiếp nhận hoặc kiện đã giao. Đổi lý do phải xác nhận lại. Hủy, đổi kiện hoặc đưa ứng dụng về nền sẽ bỏ lựa chọn.

Đây là bước chuẩn bị trên thiết bị, chưa có nguồn cấp lý do trong ứng dụng đang chạy. Không lưu bản nháp, gửi lệnh, xác minh liên hệ, ghi attempt hay chuyển custody. Chỉ nối thao tác ghi sau khi Orders và IAM cung cấp hợp đồng và quyền tương ứng.

### Xác nhận phía Courier trước khi trạm nhận · 17/12/2026 · SOURCE/TEST

Triết phụ trách [CourierHandback](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/CourierHandback.java).
Trong giao dịch có quyền COURIER_HANDBACK, `confirm` so khớp toàn bộ chỉ định do Orders cấp với
[HandbackRequestReads của Nam](https://github.com/phamquoainam/logistics-capstone-project/commit/822640d195e963f844cb3c59aace508334befa95).
Chỉ định gốc giữ phiên bản yêu cầu, Station, vận đơn, Courier và lịch sử của từng kiện.
Phải có xác nhận chủ động và khóa gốc. Không nhận dữ liệu quyết định, phiên bản lịch sử hoặc người giữ do Mobile khai báo.
Khi một kiện đã giao, chỉ kiện còn lại được chỉ định mới thuộc tập bàn giao. Với lần giao thứ hai,
kiểm cả phân công mới và biên nhận xuất gốc. Chặn khi thiếu nguồn, có POD đã nhận hoặc có terminal.

Sau commit thành công, phía trạm đọc lại `StationHandbackReview.Committed` theo revision và mã xác nhận
qua [CourierSource của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/blob/67e72f0abf9ef00f0bea3bd42ba9df8a633af365/app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/StationHandbackReview.java#L38-L53).
Phía Courier gọi `recover` để kiểm quyền và đọc bản gốc kể cả sau khi trạm đã nhận. Thiếu lịch sử hoặc không xác minh được khóa thì dừng.
Xác nhận của Courier chưa chuyển custody. Trạm phải xác minh độc lập, quét đủ kiện và commit movement cùng biên nhận.

[Ca kiểm liên thông](../../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/application/CourierHandbackTests.java)
dùng nguồn thử trong tiến trình. Chưa đăng ký adapter lưu trữ, API, IAM hoặc mở quyền.
Cần chỉ định bền vững của Orders, kiểm tra độc lập đến commit, giao dịch PostgreSQL và luồng Mobile cùng trạm trước nghiệm thu.

### Giao lại từng kiện V94

Triết · 17/12 · LOCAL/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144).
[Hợp đồng và thứ tự ghi](../../../contracts/delivery-assignments/README.md#cur-07-reattempt-storage-for-isolated-tests)
ghép với [Orders b192b299](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7795452161).
V94 chỉ ở thư mục thử, sau V93. Không sửa V72–74, không mở endpoint hoặc cấp quyền trên target.

PG18 cô lập, nhánh Personal với hai kiện. Edge thực hiện Intake, hai bên xác nhận
Release qua workflow. Lượt đầu dừng vì phép so sánh toàn bộ Orders chưa tính hai dòng
nguồn V93. Theo cách kiểm của Nam, đối chiếu cả hai dòng với movement và lệnh Release,
giữ phép so sánh các nguồn khác. Bản sửa đạt 1/1 trong 299,7 giây, không bỏ qua.
Sai Courier, quyết định, movement, khóa lệnh hoặc thiếu kiện đều bị chặn. Khi ép
rollback, quyết định và phân công mới đều không tồn tại. Một lần ghi hợp lệ tạo
một phân công mới cho đúng kiện, giữ nguyên người giữ hàng và phiên bản custody.
SHA-256 log đã lọc `1AF905164270A2DEED3033E2418875E81329F84B69137CB3650950EC22F365B5`.

Lượt cuối với [bộ kiểm giao lại](../../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/DeliveryReattemptPostgresCases.java)
đạt 1/1 sau 344,8 giây. Đối chiếu hai kiện, chỉ kiện cần giao lại chuyển sang phân công mới,
khôi phục đúng quyết định bằng khóa gốc sau commit và chỉ có một quyết định, một liên kết.
Không còn container của lượt thử, giữ 43/43 volume. SHA-256 log đã lọc
`88A7940B55C020A7AF6C75309BD4A3BDB746E6CBF31A41E3FBEED4FD2F1F03E2`.
Kiểm riêng PR144 đạt 51/51 Java gồm 24 ca kiến trúc. SHA-256 log
`8D9477EDCA1261BC5664FF5C50E496688C77D3BBE30DBE5EA20F71F246C69B31`.

[Hoàng đã ghép V94, V93 và Network](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7796090475).
PG18 Personal kiểm yêu cầu trả trạm hai kiện, đảo thứ tự và cạnh tranh cùng khóa,
thu hồi proof hoặc ngắt kiểm tra Network trước commit. Hai kiện vẫn ở Courier.
Phân biệt yêu cầu trả trạm, biên nhận tại trạm và bàn giao hoàn từng kiện
theo [T14 của PR228](https://github.com/phamquoainam/logistics-capstone-project/blob/9ef9b3ff886e791ae6084b1e705dd3c010855ffa/specs/016-returns-reverse-logistics/spec.md#t14-return).

Bằng chứng người giao xác nhận thất bại dùng fixture. Dispatcher dùng phiên Ops thật
với callback kiểm duyệt thử, ghi trực tiếp qua JDBC để thử ràng buộc. Chưa xác nhận
luồng ghi Mobile, quyền Dispatcher đến commit qua HTTP, Business non-COD với V91,
bàn giao Station hoặc E2E. Dữ liệu thử không thay đổi Release hay ghi POD.

### Business thiếu nguồn Finance

Triết · 17/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · LOCAL/TEST SOURCE/TEST.
Lượt PostgreSQL 18 tách riêng chạy
`stationDeliveryReleaseWorkflowSupportsFreshBusinessWithoutChangingCommercialFacts`
với [verifyMissingFinance](../../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/DeliveryReattemptPostgresCases.java).
Dùng lại adapter thử V93/V94 sau Release của hai kiện. Đã đối chiếu V93,
JdbcFailedDelivery và FailedDeliveryLedger với [Orders 712599b4](https://github.com/phamquoainam/logistics-capstone-project/commit/712599b4a9717fc34f9ff0dbd77eea19a285e4b1).
Chi tiết ghép tại [hợp đồng Dispatch](../../../contracts/delivery-assignments/README.md#cur-07-reattempt-storage-for-isolated-tests).

Trước V91, lệnh giao lại cho cùng Courier sau một lần hẹn lại bị từ chối
đúng SQLSTATE `23514`, `REATTEMPT_COD_SOURCE_REQUIRED`. Rollback quyết định,
phân công mới và liên kết. Giữ nguyên một lần thất bại, lịch sử phân công,
người giữ, movement và phiên bản custody của cả hai kiện. Không ghi giao thành công.
Đạt 1/1 trong 327,7 giây, không bỏ qua. Không còn container của lượt thử,
giữ 43/43 volume. SHA-256 log đã lọc
`EF750BE5E3214391EFB4EDE5ACB3D90D4895125FEB3EECAF73B21A37C2553AEB`.
Chỉ kiểm guard lưu trữ với bằng chứng thất bại và phê duyệt bằng fixture.
Chưa chứng minh ca dương Business non-COD với V91, Dispatcher HTTPS hoặc APK.

### Lệnh Dispatcher giao lại

Triết · 17/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · LOCAL/TEST SOURCE/TEST.
[Adapter và cách kiểm](../../../contracts/delivery-assignments/README.md#dispatcher-command-and-recovery-in-an-isolated-test)
dùng một giao dịch cho quyết định Orders và phân công mới. Khi mất phản hồi,
tra bằng đúng trạm, khóa và lệnh ban đầu. Chưa đăng ký API ghi hoặc bật runtime.

[Business có nguồn Finance V91](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7796842683)
đã được Nam kiểm trên PG18, 1/1 trong 286,3 giây. Chỉ một kiện đổi phân công,
hai kiện vẫn ở Courier, không có lần giao thành công. Lượt này dùng helper
ghi trực tiếp phiên bản 016b6e9c. Triết đã kiểm riêng lệnh Dispatcher bên dưới.

Personal dùng fixture `stationDeliveryReleaseWorkflowRetainsOriginalNativeResourceAndExpectedNewCustody`
với V93 của Orders, V94 và `verifyCommand` sau Release. PostgreSQL 18 đạt 1/1
trong 342,7 giây, không bỏ qua. Phiên Ops và bộ ghi Dispatch dùng cùng giao dịch
với Orders. Sai trạm bị từ chối. Tra khóa chưa có không gọi phê duyệt. Tắt cờ
ngay trước commit làm cả quyết định và liên kết bị rollback. Lệnh hợp lệ chỉ
đổi phân công của một kiện. Tra lại và gửi trùng trả cùng biên nhận, không phê
duyệt lần nữa. Đổi mã lệnh Release hoặc dùng cùng khóa cho CREATE thường đều
bị chặn. Cả hai kiện giữ nguyên người giữ, movement và phiên bản custody.
Không có lần giao thành công. Không còn container của lượt thử, giữ 43/43 volume.
SHA-256 log đã lọc `545A7233CC0BC7A32208AE053486CDD8524C81B1CE74F6708974A16EC5CB367C`.

PR144 đạt 92/92 Java, gồm 24 ca kiến trúc. SHA-256 log
`0E0B1F8B7F984937CF9B58B69C1BB4FF3FF5159DD2BDF49FA6296D9309A96883`.
Ca từ chối ngữ cảnh dùng test double. Xác nhận giao thất bại và callback
kiểm chứng của workflow vẫn dùng fixture. Chưa kiểm thu hồi quyền thật
sát commit, Dispatcher và Courier qua HTTPS, APK hoặc biên nhận Station.

### Business có V91 qua lệnh Dispatcher

Triết · 17/12 · LOCAL/TEST SOURCE/TEST · [bộ ghi f26de1b6](https://github.com/phamquoainam/logistics-capstone-project/commit/f26de1b684658a2cd160c5944acec474b90fd0b2).
Chạy lại `stationDeliveryReleaseWorkflowSupportsFreshBusinessWithoutChangingCommercialFacts`
trên PG18 riêng. Dùng V88–90 và [JdbcStationInventory của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/blob/490561da4d1416ec49dd5383cedcd7bd3cc3261b/app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcStationInventory.java).
Ghép V91 theo [hướng dẫn của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7796842683),
SHA-256 `7CA32337CA889606A4DE754D2212721B7E6FD62EFB1B95AE4301928DE4A981A0`,
V92 từ `contracts/pickup-collection/reassignment.sql`, sau đó V93 và V94 thử như Personal.
Trước `verifyCommand` kiểm chủ đơn BUSINESS và 0 nghĩa vụ trong
`finance.cod_obligation` theo đúng Shipment. Dùng dữ liệu thử của lần giao thất bại.

Ba lượt đầu dừng ở kiểm số migration, quyền đọc cột custody và danh sách
phiên bản được kiểm. Bản ghép riêng liệt kê đúng 90 migration đến V92,
kiểm ba tên tệp bổ sung và dùng projection giới hạn cột của Hoàng thay cho
`c.*`. Không sửa ACL, migration cũ hay danh sách của nhánh chính.

Lượt cuối đạt 1/1 trong 370,7 giây, không bỏ qua. Cùng bộ kiểm với Personal
xác nhận rollback, một quyết định, một liên kết, biên nhận khớp khi gửi trùng
và tra lại, giữ phân công kiện còn lại. Custody giữ nguyên 2/2, không ghi giao
thành công. Cả bốn lượt đã tự dọn, giữ 43/43 volume. SHA-256 log đã lọc
`850C1AD7CA64B50E1BB4210F7FA7F4E3AFCB671DC5AC389FC11AFC728D3C8915`.
Vẫn cần quyền và bằng chứng workflow thực, HTTP, Android và nhận trả tại trạm.
Không áp dụng chính sách này cho giao thất bại COD.

### Kiểm phân công lần hai và quyền báo thất bại

Triết · 17/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · LOCAL/TEST SOURCE/TEST.
Đồng bộ đúng hai giao diện Orders từ [712599b4](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7797724308).
[Hợp đồng BC-074](../../../contracts/delivery-assignments/README.md#bc-074-courier-failure-admission-and-successor-verification)
kiểm quyền trong `requireReceipt` cả khi Orders trả sớm, trước khi xử lý
lệnh mới hoặc trả biên nhận. Giữ nguồn và giao dịch đến commit. Chưa đăng ký HTTP.

[Hoàng đã ghép Personal qua bước kiểm nhãn trả trạm](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7797545653)
với bộ ghi f26de1b6. Vẫn cần biên nhận nhận trả của Station. Khi kiểm riêng
bên dưới, dùng thay đổi thời điểm tạo mạng của fd09a9fe trong fixture.
Lượt biên dịch đầu thiếu hàm `networkTime`, đã ghép đủ hàm từ cùng SHA.

Business non-COD trên V91 và V93–94 đạt 1/1 trong 317,3 giây, 0 bỏ qua.
Sau khi tạo phân công mới, kiểm dữ kiện Dispatch với quyết định v3 của Orders
trên cùng giao dịch. Chặn sai Courier, sai trạm, sai khóa Release, dùng
phân công cũ, sai mã và sai phiên bản quyết định. Tắt tính năng trước commit
hoàn tác lần ghi thứ hai. Với lý do từ chối đã xác nhận, tra lại và phát
lại đúng một biên nhận mới, lịch sử v4. Không ghi giao thành công. Cả hai kiện
vẫn do Courier giữ. Đã dọn lượt thử, 43/43 volume. SHA-256 log lọc
`83B7E41C3874EF4F833557CE3CE7489ABB83DF466387F130817F7917A421CA67`.
Đây là lượt kiểm liên kết trước khi tách phần kiểm người giữ dùng chung.
Dùng phiên của Identity với bộ xác minh token thử và fixture quyền BC-074.

Java PR144 đạt 103/103, gồm 24 ca kiến trúc. SHA-256 log
`0640770F8D0D0B97F427B7B210D2695A3CFF2E362EA186FFB3056512A1D046CB`.
Bộ Java kiểm cả trường hợp provider bỏ qua bước kiểm quyền hoặc trả biên
nhận sai mã lịch sử hay phiên bản. Bước kiểm kết quả này được bổ sung sau
khi tạo bản ghép PostgreSQL.
Bổ sung danh mục 6 ca phân công và 6 ca workflow cho H2 và PostgreSQL,
giữ toàn bộ danh mục cũ. Đối chiếu tên ca với JUnit, kiểm riêng số lượng
trên bản ghép với develop. Không coi danh mục là kết quả CI.

Personal trên PostgreSQL 18 dùng cùng nguồn V91, V93 và V94. Lần đầu gặp
`55P03` khi tranh khóa Station Release. Giữ nguyên timeout và các assertion.
Lần hai qua Release, kiểm 6 trường hợp sai phân công, rollback và replay.
Thiếu DELIVERY_FAILURE_CONFIRM thì từ chối lệnh mới, lệnh phát lại và tra
biên nhận. Sau đó fixture nhầm phiên bản tài khoản với phiên bản quyền khi
thu hồi. V53 từ chối đúng. Đã sửa riêng fixture để dùng phiên bản quyền
hiện hành trong cả hai bước prepare và revoke. Lần ba tiến trình dừng giữa
chừng, không tính PASS. Cả ba lần đều giữ 43/43 volume.

[Workforce của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7798073914)
đã có hai factory `forDeliveryFailure` tại f34acf39. Bản ghép kiểm tra Java
biên dịch được với V91 đúng SHA-256. [Đề nghị bản cho Task C](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7798171775)
vì điều kiện owner của SQL thử riêng khác owner do Testcontainers tạo.
[Hoàng đã đáp ứng tại e9872675](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7798314799).
Đã kiểm SHA-256 SQL riêng cho Task C, giữ nguyên preflight và role. [Orders e6fd9dd9](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7798223940)
giữ nguyên hai giao diện và mã nghiệp vụ của 712599b4.

Personal lượt bốn trên đúng mã Java cuối đạt 1/1 trong 351,6 giây, 0 bỏ qua.
Hai kiện qua Release thật của fixture PostgreSQL. Xác nhận lần hai bằng
quyền báo thất bại giả lập để kiểm liên kết và biên nhận. Khi dùng nguồn quyền
JDBC thiếu DELIVERY_FAILURE_CONFIRM, cả gửi mới, phát lại và tra biên nhận
đều bị chặn trước khi trả dữ liệu. Thu hồi DELIVERY_ASSIGNMENT_READ qua
Workforce sau commit làm phiên cũ mất hiệu lực. Phiên đăng nhập mới bị chặn
khi tra biên nhận và khi kiểm phân công kế tiếp. Tổng hai lần giao thất bại
trên một kiện, không có lần giao thành công, hai kiện vẫn do Courier giữ.
Không còn container mới, 43/43 volume. SHA-256 log lọc
`1DE02A7D5DCF382B7F50FDFC7870F8BABDAC949874740D3F5C93188AB7AA19B7`.
Chưa chứng minh thu hồi chính quyền báo thất bại trong lúc commit.

### Workforce BC-074 trên phân công đã Release

Triết · 17/12 · [PR144 a54c3bdd](https://github.com/phamquoainam/logistics-capstone-project/commit/a54c3bdd3e1d9e430091ec7158b16c08171986bc) · [ACK tích hợp Personal](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7798677520).
Lượt này bổ sung nguồn cấp và thu hồi thật trong PostgreSQL cho bằng chứng
trước đó. Phạm vi LOCAL/TEST, không bật trên target chung.

**Cách ghép lại**

1. Ghép [hai factory của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7798314799)
   và Orders 712599b4 (provider giữ nguyên ở e6fd9dd9). Trên DB Task C mới,
   dùng V91 có SHA-256 `7CA32337CA889606A4DE754D2212721B7E6FD62EFB1B95AE4301928DE4A981A0`,
   bind Staff TEST, thêm đúng biến thể `--task-c` vào thư mục riêng
   với SHA-256 `5184E2F6B70DBE01359A966F335150CF0FAB5EDBD68AE674E70156AEA01014FD`.
   Không ghép SQL Team Read. Chạy Flyway với cả hai thư mục qua 91.1 và 92,
   kiểm chạy lại 0 thay đổi. Giữ cả hai thư mục khi validate sau Receiving.
   V93 và V94 chỉ dùng trong DB thử riêng.
2. Dùng hai ca `stationDeliveryReleaseWorkflow…` Personal và Business trong
   IdentityGrantApplicationTests trên từng lô hai kiện. Cần bundle Web đúng
   bản và fixture nối các nhánh. Dùng Workforce cấp quyền hữu hạn trước khi
   đăng nhập Courier. Lấy binding, mã Release, người giữ và movement từ
   kết quả Release hai phía, đối chiếu V91 không có nghĩa vụ COD.
3. Gọi `CourierFailureCommands.confirm` rồi `recover` trên lệnh hẹn lại
   đầu tiên. Với [helper PostgreSQL](../../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/DeliveryReattemptPostgresCases.java),
   chạy `verifyCommand` và `verifySuccessor` với quyết định Orders và
   phân công mới của cùng một kiện. Dùng chính cổng giao lại mà helper truyền
   vào để chặn lúc commit. Gọi `verifyFailureRevocation` với lệnh từ chối
   lần hai đã ghi, phiên cũ, callback thu hồi và đăng nhập mới. Truyền version
   của grant cho cả prepare và revoke.

**Kết quả**

Personal đạt 1/1 trong 364,3 giây, 0 bỏ qua. Lần đầu thiếu bundle Web, lần hai
bước validate không thấy thư mục SQL bổ sung. Đã bổ sung đúng bundle và
đường dẫn cho fixture, yêu cầu 91.1 trong lịch sử. SHA-256 log lọc
`C8A9FE962DAB41F5098FBDEDF027BC2AFBB6CCEECA7BE13891897D2E808AC85F`.

Business đạt 1/1 trong 339,3 giây, 0 bỏ qua. Lần đầu hết thời gian
khi Browser chờ đọc lại Shipment tại `operations-entry.spec.ts:138`.
Chạy lại nguyên ca, giữ timeout và điều kiện nghiệm thu. SHA-256 log lọc
`85D79C7F8E1A6FD1DFF07986E88935F791729992AC14E2B36C590F3188193C59`.
Mỗi lô có hai kiện riêng, kiểm hai lần giao trên một kiện trong lô.
Sau từng lượt còn đủ 43/43 volume ban đầu, không còn container mới.

Chặn 6 trường hợp liên kết sai. Tắt tính năng giao lại trước commit hoàn tác
lần ghi thứ hai. Khi mở lại, chỉ có một attempt thứ hai, lịch sử v4 và
cùng biên nhận khi tra lại hoặc gửi lại. Sau khi thu hồi đúng
DELIVERY_FAILURE_CONFIRM, phiên cũ bị chặn. Phiên mới vẫn đọc được phân công,
bị từ chối gửi mới, gửi lại và tra biên nhận. Không còn quyền báo thất bại
ACTIVE tại trạm cho Courier thử. Không ghi giao thành công, giữ nguyên người
giữ, movement và phiên bản custody của cả hai kiện.

Bộ kiểm báo cáo cục bộ đạt 194/194 trong 1.779,846 giây. SHA-256 log
`10E349D2C58124F6310ADD3AFB55E363A5D3CCE00BC968A5D9556852A3F677F4`.
Bài kiểm riêng từ chối đúng 48/48 trường hợp thiếu hoặc bỏ qua
từng ca trong 12 ca CUR-07 ở hai chế độ. Khôi phục báo cáo đủ thì đạt.
SHA-256 log `B64F9F474CB9A3F3367B1DF88405B25BD0A95617B31544A0F48984D56C04547A`.

Vẫn dùng bộ kiểm token thử và proof nghiệp vụ bổ sung của fixture. Chưa kiểm
thu hồi quyền IAM đồng thời trước commit. Còn thiếu issuer tích hợp đầy đủ,
HTTP Courier, APK và biên nhận trả trạm. Không tính DONE.

### Đọc yêu cầu bàn giao đang chờ

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Orders 76fd2a0a](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7829048089)
· [Dispatch f65128f1](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7829052344).

Bản ghép TEST cô lập dùng bộ thử Business từ `f2685e43` và hai nguồn trên.
Giữ V93, V94 và V95 đến V95.11 trong thư mục migration thử riêng. Không có
route Mobile mới. Hai kiện cùng vận đơn có hai chỉ định đã commit. Một
kiện qua phân công giao lại, kiện kia có một lần giao thất bại.

1. Trong giao dịch Courier READ COMMITTED cho phép khóa dòng, gọi
   `withCandidates` với một yêu cầu mỗi trang. Với từng phiên bản, kiểm
   `pending` trên cùng kết nối trước khi đọc người giữ kiện. Nếu có lỗi
   thì dừng cả lượt. Khi bỏ hết một trang vẫn đi tiếp bằng `nextAfter`.
2. Với yêu cầu còn chờ, dùng `Orders.read`, kiểm chứng từ chưa giao, Booking
   non-COD, đúng trạm, phân công và người giữ từng kiện. Khi yêu cầu đầu đã
   xác nhận, trang sau vẫn trả đúng yêu cầu thứ hai. Tra lại lệnh đầu bằng
   khóa gốc phải khớp mã biên nhận.
3. Chạy lệnh xác nhận thứ hai trong giao dịch độc lập khi lượt đọc còn
   mở. PostgreSQL xác nhận giao dịch phải chờ khóa trước khi vào callback
   Courier. Sau khi lượt đọc kết thúc, lệnh hoàn tất, tra lại đúng biên
   nhận và cả hai trang đều được lọc. Courier còn giữ đủ hai kiện.

Đạt 1/1 trong 363 giây trên PostgreSQL 18 và Edge HTTPS cho phần Web.
Bộ thử gọi trực tiếp các lớp Java trong giao dịch Native. Đã thu hồi quyền
fixture và kiểm tra không còn container của lượt chạy. SHA-256 log đã lọc
`1E30E0A3B637A8168C5B63F954D1AF44DA59C19054ABC8FF55251CD9C1FA238C`.

[Hoàng đã kiểm sau khi trạm nhận trên lô Personal](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7829295443).

### Tra biên nhận khi danh sách trống

18/12 · [BC-077, PR #219](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7842988527)
· Trên [PR #144, 82c282e81](https://github.com/phamquoainam/logistics-capstone-project/commit/82c282e8186bb3c939962792582fddb70a99ffba),
Mobile mất phản hồi sau một lần xác nhận trả kiện. Khi danh sách chờ đã trống,
ứng dụng vẫn tra được biên nhận bằng lệnh và khóa gốc. Sau HTTP 401, ứng dụng
làm mới phiên một lần. Nếu còn quyền, máy chủ trả đúng biên nhận (200).
Nếu quyền đã bị thu hồi, máy chủ từ chối (403) và giữ kín biên nhận.
Cả hai nhánh đều chỉ gửi xác nhận một lần.

Hai chuỗi, mỗi chuỗi năm yêu cầu, chạy qua client TypeScript, xử lý phiên
và Spring MockMvc. Nguồn phân quyền và Dispatch dùng dữ liệu kiểm thử.
Còn kiểm trên APK qua HTTPS, đối chiếu biên nhận Station và người giữ từng kiện
trên cùng lô Business.

[Đối chiếu hai chỉ định riêng](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7847399900)
· 19/12, PR #144 `1bae9501c`. Sau khi mất phản hồi xác nhận kiện thứ nhất,
danh sách chỉ còn kiện thứ hai. Cả hai chuỗi năm yêu cầu đều giữ đúng
mã kiện, chỉ định, phiên bản và khóa của lệnh đầu khi tra lại. Sau 401 và
một lần làm mới phiên, Mobile nhận đúng biên nhận hoặc giữ lệnh chưa rõ
kết quả khi gặp 403. Kiểm trên TypeScript và MockMvc, có thay thế nguồn
phân quyền và Dispatch. Đã đối chiếu liên kết từng kiện ở V93, V95.15 và
V95.16 trên mã nguồn. Còn kiểm Android và Station cùng lô.

19/12 · BC-077, PR #144. Theo ràng buộc duy nhất của `parcel_id` trong
[V93 Orders](https://github.com/phamquoainam/logistics-capstone-project/blob/3d2110448e786e0f598c542ba500965d9499ce51/app/backend/src/test/resources/failed-delivery-migration/V93__orders_failed_delivery_and_handback.sql),
hai yêu cầu trên cùng một trang không được cùng chứa một kiện, kể cả khi
mã phân công khác nhau. API từ chối cả trang với 503 nếu nguồn mâu thuẫn.
Mobile cũng kiểm từng mã kiện trước khi hiển thị lựa chọn. Hai kiện riêng
vẫn có thể cùng phân công. Đã tái hiện lỗi trước sửa, sau sửa đạt 50/50 Java,
25/25 Jest, TypeScript và ESLint trên hai tệp thay đổi.

Hai chuỗi TypeScript và Spring MockMvc, mỗi chuỗi năm yêu cầu, cùng dùng
hai kiện chung phân công và hai chỉ định khác nhau. Sau một lần xác nhận
mất phản hồi, tra lệnh gốc qua 401 chỉ làm mới phiên một lần, trả đúng
biên nhận hoặc từ chối 403. Dùng nguồn phân quyền và Dispatch thay thế.
[Bằng chứng PostgreSQL của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7849451475)
kiểm riêng biên nhận Station và custody. Còn kiểm Android cùng lô.

### Giữ kết quả tra cứu khi có thao tác đồng thời

18/12 · [PR144, 330b8511a](https://github.com/phamquoainam/logistics-capstone-project/commit/330b8511a24cc8e6d8da55ab20faf2926be47c27)
· BC-077. Bấm tra biên nhận và tải lại danh sách cùng lúc từng gửi hai
yêu cầu đọc. Nay thao tác đầu tiên vô hiệu hóa các nút còn lại ngay trong
cùng màn hình. Khi tra trước, chỉ gọi đường dẫn biên nhận với lệnh gốc.
Không đọc danh sách khi ứng dụng bị che hoặc chạy nền. Sau khi mất rồi
có lại quyền, Courier phải chọn lại trạm.

Tái hiện bốn lỗi bằng kiểm thử Mobile. Sau sửa đạt 114/114 ca trả kiện
và Pickup, 676/676 toàn Mobile, TypeScript, ESLint và xuất Android Hermes.
Pickup dùng chung `src/platform/useCourierFocus.ts`, giữ nguyên logic đã
bàn giao ở `39b915e0e`. Chưa nghiệm thu trên thiết bị với HTTPS và
biên nhận thật của trạm. Không thay đổi quyền hoặc custody.

### Tra biên nhận khi lỗi tải danh sách

18/12 · [PR144, Mobile 06760ac6d](https://github.com/phamquoainam/logistics-capstone-project/commit/06760ac6d953163db1af6b6515a04064ac3a8f4a)
· Nếu mất phản hồi xác nhận rồi danh sách trả 503, Courier vẫn có thể tra
lệnh gốc trong cùng phiên và trạm. Chỉ dùng lựa chọn đang chờ hoặc lệnh duy
nhất. Khi có nhiều lệnh, phải xác định đúng yêu cầu. Ứng dụng ẩn dữ liệu cũ,
chặn thao tác từ màn hình đã hết hiệu lực và kiểm URL phản hồi của cả ba API.

Hai ca hồi quy đã tái hiện trước sửa. Sau sửa, 19/19 ca bàn giao và 658/658
ca Mobile đạt, TypeScript và ESLint đạt. Client TypeScript qua Spring MockMvc
với hai kiện trả 200, 200 (mất phản hồi), 503, 200. Chỉ một xác nhận và một
lần tra bằng đúng khóa và nội dung gốc. Kiểm này dùng nguồn thử.

Hoàng đã ghép phần máy chủ `4880748f` với PR201 `76fd2a0a` và PR219
`8b801bb0` trên PG18 V95.13 cho [Personal](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7836706094)
và [Business](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7836950124).
Đã tra được sau khi trạm nhận đủ. Phía Courier dùng servlet fixture.
Còn kiểm mất phản hồi và đọc lại sau khi trạm nhận trên APK cài thật.

### Trả về trạm trên Android

[Mobile 27ae8aad1 và hướng dẫn ghép](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7832909912)
· API trên cùng PR144 đạt 75/75 Java sau khi khớp phân trang với Mobile.
Spring MVC với nguồn thử đã kiểm cả ba đường dẫn, JSON, mã 200 và
`Cache-Control: no-store`. Chỉ trả con trỏ trên trang đủ 10 yêu cầu
nếu còn dòng được phép xem. Kiểm riêng không đăng ký khi thiếu cờ hoặc
bật lẫn profile production, prod, demo, migration. Chưa chạy HTTPS với
nguồn thật hoặc cài APK cho chức năng này.

[Kiểm tra lệnh gốc trên PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7833842450)
dùng client và service Mobile biên dịch sang JavaScript, chạy bằng Node qua
MockMvc với phiên và nguồn thử. Hai kiện thuộc một yêu cầu. Sau khi bỏ phản
hồi xác nhận, danh sách rỗng. Mobile chặn gửi lần hai và tra đúng biên nhận
bằng nội dung lệnh, phiên bản và khóa gốc.

Lần kiểm tiếp theo đạt 79/79 ca Java và 4/4 trao đổi trên sau khi bổ sung
kiểm tra cấu hình đến trước commit. Host phải giữ `customer.rollout=SANDBOX`,
`identity.courier-native.enabled=true`, `identity.courier-native.environment=TEST`,
`shipping.pilot.environment=TEST` và `shipping.pilot.courier-handback-enabled=true`.
Không nhận giao dịch bao ngoài. Cả ba đường dẫn dùng giao dịch của Identity
để kiểm quyền và khóa dữ liệu. Khi cấu hình mất hiệu lực, trả 503 và không
công bố biên nhận. Tra cứu không ghi nhận hoạt động xác nhận mới.
Còn kiểm tra HTTPS, PostgreSQL và Android trên cùng lô Station.

18/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· Nền [55c9debed](https://github.com/phamquoainam/logistics-capstone-project/commit/55c9debed81ccab89f2c568e310b63abf83227e6).
Mục **Trả về trạm** trong Nhiệm vụ chỉ có trên Android debug khi đặt
`EXPO_PUBLIC_COURIER_HANDBACK=1`. Mặc định tắt. Chọn trạm gốc, đọc yêu cầu,
kiểm từng mã kiện và phân công rồi xác nhận. Sau khi chuyển ứng dụng xuống
nền, thao tác cũ không thể gửi lệnh. Nếu phản hồi đến muộn sau khi rời màn
hình, chọn lại trạm để tra đúng biên nhận trong phiên. Mã của Courier không
chứng minh Station đã nhận hàng.

TypeScript và ESLint toàn Mobile đạt. Jest đạt 639/639 trong 23 bộ, gồm
14 ca BC-077. SHA-256 Hermes debug
`346C397381E23DC90C9A1A19DC9C22A722A355FF58FE1F36B44CCD8B89DC53A1`.
Còn ghép host TEST, HTTPS và APK trên lô mới được phép. Cần đối chiếu
người giữ từng kiện trước và sau biên nhận Station, thu hồi quyền, mất
phản hồi và tra lại sau khi yêu cầu rời danh sách.

### Tra xác nhận bàn giao trong phiên Mobile

18/12 · [API 807464d66](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7831783754)
· PR144. Mobile chỉ chấp nhận dòng do máy chủ trả về cho trạm và phiên
hiện tại. Giữ nguyên thứ tự kiện và phiên bản từng phân công. Khi mất
phản hồi, giữ lệnh trong bộ nhớ của phiên để tra kể cả khi dòng đã rời
danh sách chờ. Đổi token chỉ gọi đường tra biên nhận. Đổi tài khoản hoặc
mất trạm hủy quyền dùng lựa chọn cũ. Không lưu xuống máy.

TypeScript, ESLint và 633/633 Jest đạt, gồm tám ca Mobile mới. Còn ghép
màn hình, đăng ký nguồn trong host TEST và kiểm bằng APK với biên nhận
Station trên cùng lô. Chưa bật cấu hình hoặc cấp quyền.

### Bàn giao về trạm trên lô Business

18/12 · [Kết quả 78a](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7830507916)
· PR144 `899bd5d9`, PR201 `76fd2a0a`, PR219 `f65128f1`.
Trên PostgreSQL 18 cô lập, 1/1 ca Business đạt trong 417,1 giây.
Station quét nhãn Booking gốc và nhận kiện đầu. Tra lại đúng biên nhận.
Kiện đầu chuyển về Station, kiện sau vẫn do Courier giữ và còn trong danh sách.
Lượt đọc đồng thời chặn lệnh xác nhận thứ hai. Sau khi lệnh đó hoàn tất,
cả hai yêu cầu rời danh sách, kiện sau vẫn ở Courier. Đã thu hồi quyền thử
và đăng xuất nhân viên. SHA-256 log đã lọc
`64C92821BBEB9456516F8CEA4B6241706EEE6E5422CFE89C0F40FC711A221558`.

**BC-077 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · SOURCE_READY**

API chỉ dành cho TEST và mặc định tắt. Trong giao dịch Native, kiểm
`SITE_READ` và `DELIVERY_HANDBACK_CONFIRM` tại trạm gốc. Dưới
`/api/v1/courier/sites/{stationId}/handbacks` dùng ba lệnh POST.

- `/pending` nhận `after` là null hoặc mã yêu cầu cuối đã hiển thị. Trả
  tối đa 10 yêu cầu còn chờ, mỗi dòng có trạm, yêu cầu, phiên bản và các
  kiện kèm phân công, phiên bản. Chỉ trả con trỏ nếu còn yêu cầu được xem.
- `/{requestId}/confirmation` dùng `If-Match` theo phiên bản yêu cầu,
  `Idempotency-Key` và đúng `stationVersion`, `parcels` theo thứ tự đã đọc,
  `confirmed=true`. Courier nhận mã xác nhận và giờ máy chủ. Chỉ Station
  nhận thực tế mới chuyển quyền giữ kiện.
- `/{requestId}/confirmation/receipt` dùng lại chính xác lệnh và khóa gốc
  trong bộ nhớ. Nếu chưa xác định kết quả, chỉ tra lại. Không gửi lại lệnh ghi.

Java 73/73, gồm 24 kiểm tra kiến trúc. Đã biên dịch bộ nối với class của
78a bằng JDK 21. Host TEST phải cung cấp bean `CourierHandbacks` qua
`JdbcCourierHandbacks`, nối `CourierHandbackRequests::requireNonCod`,
`JdbcFailedDelivery.withCandidates` trong callback và
`JdbcCourierHandbackEvidence::pending`. Cờ `shipping.pilot.courier-handback-enabled`
yêu cầu môi trường TEST. Chưa kích hoạt host, chưa chạy API mới trong
lượt 78a. Còn chứng minh qua HTTPS và APK, gồm thu hồi quyền, phiên bản cũ,
mất phản hồi và trạng thái sau khi Station nhận. Đồng bộ develop đang chờ.

### Kiểm tra phân công qua Spring khi báo thất bại

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Cấu hình](../../../contracts/delivery-assignments/README.md#cur-07-courier-failure-and-receipt)
· [Orders c85a020d](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7808412858).
Spring dùng chung nguồn phân công hiện hành. Courier chỉ được kiểm tra
liên kết giao lại đã ghi. Không đăng ký quyền tạo phân công lại qua luồng
báo thất bại. Cần cả hai chính sách Dispatch và cờ báo thất bại. Host vẫn
cần ghép nguồn kiểm tra non-COD của Booking và một nguồn Orders duy nhất.

Java 194/194 qua, không bỏ qua. Bộ kiểm báo cáo từ chối 96/96 tình huống
thiếu hoặc bỏ qua test trên hai cấu hình. SHA-256 hai log lần lượt là
`5916D29380B9D997EBBAB47574AEC17559BB47D8ECA5D109FEC1A37073274BB7`
và `26E2C3858D3C8B7C8D80F9A1CDC06D220F20D97A13E462D9A5E055DB75827778`.

PG18 Business cô lập, 1/1 qua trong 388,8 giây. Bộ ghép TEST dùng
IdentityGrantApplicationTests với nguồn kiểm tra #220 `3323aca1`,
Orders `c85a020d`, V93, V94 và Station tới V95.7. Đăng ký hai cấu hình
Spring với một JdbcFailedDelivery và BookingCheck thử gọi verifyMode.
Tắt cờ sau ghi và trước commit ở v2 và v4 đều rollback. Số lần giao
còn lại lần lượt là 0 và 1. Chặn đọc trước commit. Kiểm đường ghi bền
lần hai bằng bộ ghép V94 riêng. JVM mới tra đúng biên nhận bàn giao
của Courier, sau thu hồi bị từ chối. Không còn quyền thử hoạt động.
SHA-256 log lọc
`FCE733E2FFE08D3C876C595D4B9DCD712685379D3530D706EC33164CE1A1FF5A`.

[Hoàng kiểm Station 20d2762b](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7808543369)
với V95.9 trên lô riêng, trước khi ghép thay đổi Spring này. Cần ghép
hai POST qua HTTPS, kiểm Android và Web Station trên cùng lô.

### Tra biên nhận khi mở lại kiện

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· LOCAL/TEST · SOURCE_READY. Trước khi sửa, nếu mở lại kiện sau khi mất
phản hồi, ứng dụng gọi lại `collection-mode`. Khi yêu cầu đó lỗi, Courier
không thấy nút **Tra biên nhận** dù phiên vẫn giữ lệnh gốc.

Mở lại đúng phân công, phiên bản, trạm và kiện trong cùng phiên. Kiểm tra
ứng dụng chỉ hiện lựa chọn tra cứu, chờ người dùng bấm và gửi đúng lệnh
tới `/failures/receipt`. Sau 403 hoặc 404, giữ trạng thái chưa xác minh.
Chỉ hiện mã lần giao và giờ ghi nhận khi máy chủ xác nhận. Kiện thứ hai
vẫn phải qua kiểm tra thông thường. Nếu lệnh biến mất khi chuyển màn hình
hoặc trước khi bấm, chặn thao tác. Không mở biểu mẫu mới, POD hay thu tiền.

Bốn ca trong `CourierCodCollection.test.tsx` kiểm các nhánh trên qua
client Mobile với phản hồi HTTP giả lập. TypeScript, ESLint và 590/590
ca Jest trên 22 bộ đã qua. Hai cờ debug trong [hợp đồng](../../../contracts/delivery-assignments/README.md#android-failure-review-in-the-active-session)
đều có trong bản xuất Android ngoại tuyến. Đã biên dịch gói này bằng
Hermes. Còn phải kiểm APK với HTTPS, PostgreSQL và Station trên cùng lô.

- Git blob của `CourierCollectionFlow.tsx` là `c33b606226ca367949151013c15b319f712a8100`.
- Git blob của `CourierFailureReview.tsx` là `4cc20a5855e1d70cb3cba968c148bf1474510946`.
- SHA-256 log Jest `9348D95B9046829E46ECF386878A117DFF1ABA9C4A7A84A7E0F958FEC0BA7D31`.
- SHA-256 bytecode Hermes `8112FA3E91F6EDC150A1C314107097282D4A8970DB6390E7C91DF05135B36D2F`.

### Xác nhận trên Mobile và tra lại trong phiên

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Cấu hình Android](../../../contracts/delivery-assignments/README.md#android-failure-review-in-the-active-session)
· [API 3e0d3a92 và PG18](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7807935245).
Chỉ mở bản nháp sau khi xác định kiện non-COD. Kiểm lại trước khi gửi.
Nếu mất phản hồi, Courier chỉ có thể tra lại đúng lệnh. Màn hình hiện
mã lần giao và thời điểm sau xác nhận của máy chủ. Bản gốc chỉ còn
trong bộ nhớ phiên. Chưa thể tra theo khóa sau khi tắt hẳn ứng dụng.

TypeScript, ESLint và Jest 530/530 qua trên 21 bộ. Bảy ca mới kiểm tra
mất phản hồi, mở lại sau mất tiêu điểm, trùng lệnh, sai kiện, đổi sang
COD, làm mới phiên sau 401 và từ chối biên nhận không hợp lệ. Kiểm tra
thêm việc ẩn biểu mẫu khi đã có POD hoặc chưa bật tính năng.
SHA-256 của log Jest và gói Hermes Android debug xuất ngoại tuyến
`006DF18D1629736C95FEFCBA139CE1658C2F55E75C2E21F983238CF9E47B634B`
và `1BB51FECEDDB52C8306F7DDB103EF490AEE2DA31E12184A7DE6F49441C93C1E0`.
Lượt này chưa cài APK hoặc gọi API trên thiết bị.

[Hoàng kiểm Station](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7808025657)
trên lô Business riêng, Dispatch `cc76c073`, Orders `31e6367d`, Station
`8a5842ed` và V95.9. Hai kiện về trạm trong một movement. Kiện thứ hai
dùng đầu vào thử, chưa qua hai POST. Còn nghiệm thu chung qua HTTPS,
Android và Web trên cùng lô.

### Báo thất bại từ phân công đang giữ

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Hợp đồng hai POST](../../../contracts/delivery-assignments/README.md#cur-07-courier-failure-and-receipt)
· [Orders 31e6367d](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7807624839).
Phạm vi LOCAL/TEST SOURCE/TEST, mặc định tắt. Courier xác nhận quan sát
cho đúng kiện non-COD. Khi mất phản hồi chỉ dùng khóa và nội dung gốc
để tra biên nhận. Chỉ trả mã lần giao và thời điểm sau commit. Không
lưu thêm trên máy. Không đổi custody, DB hay IAM.

Java 189/189, gồm 8 ca workflow, 3 ca cấu hình Spring và 6 ca controller
mới. Kiểm thử cấu hình dùng các cổng giả lập. Thiếu cờ thì không đăng
ký. Bật với nguồn đọc tách rời nguồn ghi hoặc sai môi trường thì chặn.
Bộ kiểm báo cáo H2 và PostgreSQL từ chối 68/68 biến thể thiếu hoặc bỏ
qua ca. SHA-256 log Java và log bộ kiểm
`7D7AA6D362ED9EF4A0EC3EDDF8FC9ECFF5863BB044666B35267810F0BF632BD1`
và `86EA29F95FEE9C2A16FABC20BD99CC5E229B9BF710217641473BCE9DB11849DB`.

Business non-COD đạt 1/1 trên PostgreSQL 18 TEST cô lập (434,6 giây).
Bộ ghép TEST gọi workflow trên cùng JdbcFailedDelivery của Nam với
V93, V94 và V95.7. Sau Release, tra v1 từ Orders rồi xác nhận lần đầu.
Lặp đúng lệnh vẫn một attempt. Đổi bằng chứng hoặc tra khóa lạ bị chặn.
Lần hai lấy v3 từ V94. Hai kiện v3/v5 giữ nguyên ở Courier. Hai đường
tra biên nhận bàn giao trước commit bị từ chối. Sau commit tra từ JVM
mới khớp mã và giờ. Thu hồi quyền thì JVM mới bị chặn. Đã gỡ quyền thử
và dừng container. SHA-256 log lọc
`5D8ED9A12E15E82D500FE36FD775829D21862BFE6F7BFE307BAD79705CE44D12`.

Còn ghép các nguồn vào host có quyền, kiểm HTTPS, Android, Web Station
và đối chiếu sau bàn giao trong cùng lô. Giữ cờ tắt trên target chung.

### Chọn kiện và kiểm tra quyền trước khi báo thất bại

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Cách ghép](../../../contracts/delivery-assignments/README.md#select-the-held-parcel-before-reporting-a-failure).
Dispatch lấy movement và phiên bản custody theo đúng phân công,
Shipment, kiện, trạm và Courier đang giữ. Lần đầu phải có đúng một lần
Release kể từ khi phân công. Lần giao lại giữ nguyên custody và cần
liên kết V94 khớp. Không dùng dữ liệu lịch sử do Mobile cung cấp.

Java 172/172. Bộ kiểm báo cáo từ chối 40/40 biến thể thiếu hoặc bỏ qua
ca trong hai nhóm. Log Java SHA-256
`6D90338B4DF847C870E3A474816A9B255D06BF7407B2821E9387C07F78E873FE`.

Khi ghi xác nhận Courier, Dispatch chỉ cho writer tự đối chiếu kết quả
tạm trong giao dịch. Cả tra cứu theo yêu cầu và theo lệnh gốc đều cần
giao dịch riêng. Phạm vi bảo vệ là đường ghi qua adapter Java của Dispatch.

Business non-COD trên PostgreSQL 18 TEST cô lập, V93, V94 và V95.7.
Lượt đầu kiểm chọn kiện và quyền đạt 1/1 (337,3 giây). Lượt bổ sung
kiểm tra trước commit đạt 1/1 (367,1 giây). Trên cùng lô hai kiện v3/v5,
cả hai cách tra ngay sau ghi đều bị từ chối. Sau mỗi rollback khóa vẫn
chưa dùng. Ghi thành công rồi tra từ JVM mới khớp ID và giờ. JVM khác
đăng nhập sau thu hồi bị chặn. Cả hai kiện vẫn ở Courier. Đã thu hồi
quyền thử. SHA-256 log lọc của lượt sau
`A586D17E2DF7E924AB736B9BAEE17E988C16A157C541AD12F0F261C0145500F3`.
Hai lượt này dùng bộ ghép TEST riêng để lấy đầu vào lịch sử lần đầu.

**Đối chiếu với Hoàng**. [Personal trên V95.8](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7807024824)
đã ghép PR144 `202664d6` với Station cục bộ `d1f77d83`. Hai kiện v3/v5
về trạm qua một movement. Sau đó, đăng nhập lại Courier và Station từ
JVM riêng khớp biên nhận mỗi bên. Thu hồi quyền chặn cả hai.
[Business V95.9](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7807303207)
kiểm tra riêng việc từ chối chứng từ tạm phía Station.

Bản ghép Java có cả chặn kết quả tạm đạt 259/259, không bỏ qua ca nào.
Giữ COD và quyền xác nhận Pickup từ #217 `c9def06f`, ghép tra cứu
Courier, Station #219 `77345fc4` và API Orders #201 `eb7742a0`. SHA-256 log
`9316871A690B8423A71B97032F0B3DA3F7B90E4504797F96880D152AC1FFB373`.

[Nguồn v1 của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7807624839)
`31e6367d` cần kiểm riêng với consumer. Chưa nghiệm thu khởi động lại dịch vụ
hoặc DB, HTTPS, Web và Android cùng lô.

### Tra biên nhận từ giao dịch mới

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Orders eb7742a0](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7806421251)
· [Cách ghép](../../../contracts/delivery-assignments/README.md#read-the-original-failure-from-orders).

- Dispatcher mở phân công gốc theo Station, Shipment, kiện và phiên bản.
  Khi duyệt giao lại, Orders cấp bằng chứng thất bại đầu tiên ngay trong
  giao dịch. Với khóa đã ghi, kể cả khi lịch sử đã đến v5, chỉ được tra
  biên nhận. Không cần giữ lệnh từ giao dịch trước.
- Courier tra xác nhận bàn giao bằng mã yêu cầu có phiên bản và khóa
  ban đầu tại đúng trạm. Máy chủ đọc chỉ định bất biến từ V93, đối chiếu
  V95 đã ghi, rồi dùng lịch sử ngắn hạn do Orders cấp để xác minh.
  Đường này không quét, xác nhận mới hoặc chuyển giữ hàng.
- Java 168/168, gồm 9 ca DispatcherFirstFailure và 25 ca kiểm quyền trạm.
  Bộ kiểm báo cáo chặn 136/136 trường hợp thiếu hoặc bỏ qua ca ở hai nhóm.
  SHA-256 log Java
  `2E9CB55081B5D1AFAC828FBE472F97E2E891A7548B26BE66F7932304D58EC57E`.

- Bản ghép Java với [Station 77345fc4](https://github.com/phamquoainam/logistics-capstone-project/commit/77345fc442b1a2312c4ad74ab7e227cb861f6748)
  đạt 217/217, không bỏ qua. Giữ hai API của Orders, ghép 12 tệp Java
  Station. SHA-256 log
  `AACA5BB0172CBC1BC9D59A7DCFC14D825B39AEF10FA9D90629B451A5DBBD6C7B`.

Business PG18 TEST · V91–V95.7 · 1/1 trong 366,6 giây. Lệnh Dispatcher
ghi cùng giao dịch với quyết định Orders. Rút cờ gây rollback. Sau khi hai
kiện đạt v3/v5, giao dịch mới khôi phục đúng phân công và biên nhận v5.
Lệnh lặp chỉ đọc. Khóa chưa dùng bị từ chối.

Courier mở giao dịch khác, tra được đúng ID xác nhận qua V93 và V95
mà không truyền chỉ định cũ. Sai khóa, trạm, phiên bản, Courier và truy vấn
sau thu hồi đều bị chặn. Vẫn có đúng một yêu cầu bàn giao và hai kiện
do Courier giữ. Đã thu hồi quyền thử. Giữ 43/43 volume. SHA-256 log đã lọc
`2779B2C0797B711ED1A7D186D45F94A6D7BECE6E73293E4D6418A28AF03D1E58`.

Đây là giao dịch mới trong cùng JVM trên bộ thử có phiên và đầu vào
thử nghiệm. Chưa kiểm khởi động lại dịch vụ, DB hoặc Android. V95.7 dùng
chứng cứ non-COD lúc ghi. Cần ghép kiểm lại với thay đổi V95.8 của Hoàng.
[Lượt JVM khác của Station](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7806645000)
là lô riêng. Còn thiếu nghiệm thu cùng lô qua HTTP, Web và Android.

### Báo thất bại sau giao lại

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [BC-074](../../../contracts/delivery-assignments/README.md#bc-074-courier-failure-admission-and-successor-verification)
· LOCAL/TEST. Sau khi Dispatcher phân công lại, Courier dùng
`CourierFailureAdmission.confirmReattempt` trong giao dịch mới. Orders khóa
lịch sử và cấp quyết định v3. Dispatch đối chiếu liên kết V94 đã ghi, kiện,
phân công và người giữ hàng trước và sau khi ghi, kiểm lại đến commit.
Không cần chuyển lệnh Dispatcher cho Courier. Đọc lại biên nhận vẫn dùng
lệnh báo thất bại gốc.

Business PostgreSQL 18 · 1/1 trong 384,5 giây trên cấu hình của
[db6316c6](https://github.com/phamquoainam/logistics-capstone-project/commit/db6316c625623cff037f26694f007c405a402984)
với phần kiểm V94 mới. Sai Courier, nguồn, phiên bản hoặc quyết định đều
bị chặn. Rút cờ trước commit hủy lần ghi. Lần hợp lệ ghi đúng một lần,
tra lại khớp. Hai kiện v3/v5 qua xác nhận bàn giao của Courier, giữ nguyên
custody, không còn quyền thử, bảo toàn 43/43 volume. SHA-256 log đã lọc
`B3B46154F93AF9D60F9B1E732B02FD915D634F8AF96B5C0B60C265FA2E9752F6`.
Bộ thử vẫn chuẩn bị đầu vào báo thất bại và giữ chỉ định khi tra biên nhận.
Lượt này chưa có bước tra cứu mới bên dưới.

**Tra cứu bàn giao BC-077** ·
[Hợp đồng Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7806247695)
· [Đối chiếu Identity](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7806280291).
Dùng `JdbcStationReceivingScope.courierLookup` trong giao dịch Courier
đã giữ khóa Identity. Bước này kiểm SITE_READ và DELIVERY_HANDBACK_CONFIRM
trước khi tra chỉ định. Phạm vi tra cứu không cho xác nhận. Sau khi tìm
được chỉ định, vẫn phải kiểm phân công gốc và khóa đã ghi qua V95.
Java 156/156, gồm 22 ca StationReceivingScope. Bộ kiểm báo cáo chặn
140/140 trường hợp mất hoặc bỏ qua test trong hai nhóm trên H2 và PostgreSQL.
Phần tra cứu mới chỉ kiểm ở tầng Java.

[Hoàng đã kiểm lệnh Station trên Business](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7806086913)
với Dispatcher `9ac203ff` và Station `77345fc4` trong lượt riêng.
Còn chờ ghép nguồn Orders cho phiên mới, kiểm lại qua HTTP, Web và Android.

### Kiểm phân công gốc trước khi đọc Orders

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Hợp đồng](../../../contracts/delivery-assignments/README.md#resolve-the-original-assignment-before-the-orders-lookup)
· LOCAL/TEST. Dispatch khóa lệnh trước khi truy vấn Orders. Sau khi kiểm
quyền đọc và ghi tại Station, Dispatch đối chiếu phiên bản phân công gốc
và đúng cặp Shipment/Parcel. Khóa đã ghi cần liên kết V94 khớp và chỉ cho
tra cứu. Khóa chưa ghi không tự tạo quyền duyệt. Quyền đọc dữ liệu gốc
hết hiệu lực khi callback kết thúc.

Business PostgreSQL 18, 1/1 trong 339,9 giây, trên cấu hình ở mục dưới.
Sai trạm, sai Shipment, phiên bản cũ và dùng lại khóa với kiện khác
trong cùng tải đều bị từ chối trước khi gọi phần đọc của Orders.
Rút cờ trước commit hủy cả quyết định và liên kết. Khôi phục đúng khóa
trả nguyên biên nhận. Giữ nguyên custody hai kiện và 43/43 volume,
thu hồi bốn quyền TEST. SHA-256 log đã lọc
`855C842D96D1EA01CC3B4F2D04B7CB52E32AADE10CDA8CDA9C9431FF5E3E9114`.

Bộ thử còn giữ lệnh gốc. [FirstFailureReads](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7805572647)
cần ghép với mã nguồn Orders để nghiệm thu phiên mới.
[Hoàng đã kiểm cả hai lô qua lệnh Station](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7805796369)
với Courier `8c026620` trên bản riêng `1777f298`. Hai lượt đó chưa bao gồm
Dispatcher `9ac203ff`. Còn thiếu HTTP, Web, Android và khôi phục sau restart.

### Duyệt giao lại từ phiên Dispatcher

CUR-07 · LOCAL/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· [Cách ghép Dispatch với Orders](../../../contracts/delivery-assignments/README.md#cur-07-reattempt-storage-for-isolated-tests).

Trong phiên Operations, [DispatcherReattemptCommands](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/DispatcherReattemptCommands.java)
kiểm lại phiên, trạm, khóa lệnh và lần thất bại đầu trên cùng giao dịch.
Chỉ sau khi Dispatch kiểm quyền đọc và ghi tại trạm mới gọi Orders để xét
giao lại. Phần xác nhận của Orders hết hiệu lực ngay khi trả kết quả.
Khi mất phản hồi, tra cứu đúng lệnh ban đầu. Nhánh khôi phục không có
phương thức phê duyệt. Không đổi Release, custody hoặc quyền truy cập.

Ngày 17/12/2026, chạy riêng Business trên PostgreSQL 18 với
`stationDeliveryReleaseWorkflowSupportsFreshBusinessWithoutChangingCommercialFacts`,
Orders `d3f7c165`, V94 và Station `52e38596` đến V95.7. Đạt 1/1 trong
323,7 giây. Tắt cờ sau khi thấy cả quyết định và liên kết trong giao dịch
khiến cả hai bị hủy. Lệnh hợp lệ chỉ phân công lại một kiện. Tra cứu và gửi
trùng trả cùng biên nhận, chặn dùng khóa cho CREATE thường. Lượt thử đi
tiếp đến xác nhận trả trạm của Courier cho cả hai kiện v3/v5. Không đổi
người giữ. Thu hồi đủ bốn quyền TEST, giữ nguyên 43/43 volume.
SHA-256 log đã lọc
`D42DB1942461852A068950BDA5821A52CB4DDF4CBEC0546F5992D754F78519F6`.

Bộ Java trên nhánh đạt 150/150, gồm 7 ca mới. Bộ kiểm báo cáo từ chối
28/28 trường hợp thiếu hoặc bỏ qua từng ca mới ở H2 và PostgreSQL trên
cả nhánh lẫn cây ghép. Đây là kiểm định báo cáo bằng dữ liệu thử.

[Hoàng đã kiểm lô Business riêng](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7805290411)
với Courier `8c026620` và Station V95.7. Hai kiện được nhận và chuyển
giữ nguyên tử. Tra được cả hai biên nhận sau chuyển. Phần ghi của Station
vẫn dùng fixture. Chưa kiểm khởi động lại, HTTP, Web và Android.

[Cần nguồn đọc của Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7805471352)
để phiên Dispatcher mới lấy lại lần thất bại đầu và mã lệnh xuất gốc.
Bộ thử đang lấy dữ liệu này từ V93 và biên nhận trước đó. Không nhận
bằng chứng từ trình duyệt. Chưa đăng ký bean hay bật target.

### Ghi xác nhận Courier

BC-077 · [PR144, 8c026620](https://github.com/phamquoainam/logistics-capstone-project/commit/8c026620d63c6ac221bd401011ea0f85fbd5eada)
· [Biên bản ghép JDBC trên PR219](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7805211727).
Ngày 17/12/2026, kiểm riêng hai cơ sở PostgreSQL 18 mới với cấu hình
[Orders, Dispatch và Station](#xác-minh-chưa-giao) bên dưới. Giữ nguyên
quyền và dữ liệu của các môi trường dùng chung.

| Lượt IdentityGrantApplicationTests | Kết quả | Thời gian | SHA-256 log đã lọc |
|---|---|---|---|
| stationDeliveryReleaseWorkflowRetainsOriginalNativeResourceAndExpectedNewCustody | Personal 1/1 | 352,6 s | `2C453FD3A443931550731866097AA65D73CB8F0E75C3ECAF74237185AB26CCFF` |
| stationDeliveryReleaseWorkflowSupportsFreshBusinessWithoutChangingCommercialFacts | Business 1/1 | 363,4 s | `4FC95B10C9DC24931EAE23F895A3437554421F026667B720B185F22B987D0521` |

Mỗi lượt có hai kiện non-COD, lịch sử v3 và v5, cùng yêu cầu trả trạm.
JdbcCourierHandbackConfirmation kiểm Booking từng kiện. Khi tắt cờ trước
commit, giao dịch bị hủy và khóa vẫn chưa dùng. Lặp đúng lệnh trả nguyên
biên nhận. Đổi khóa gây xung đột. Tra cứu khôi phục khớp mã và giờ ghi.
Trạm thứ hai có quyền vẫn bị từ chối. Thu hồi đủ bốn quyền thử mỗi lượt,
kiểm tra lại bị từ chối, giữ nguyên 43/43 volume.

Cả hai kiện vẫn do Courier giữ. Bước duyệt giao lại còn dùng bộ nối thử
từ phiên Dispatcher đến Orders. Cần kiểm HTTP, Android và Station nhận
đúng hai kiện cùng lô. [Lượt Station riêng của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7804569165)
chưa chứng minh phần nối này.

### Xác minh chưa giao

BC-077 · SOURCE/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144).
Ghép [Orders d3f7c165](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7803994956)
và [Station 52e38596](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7804173435)
với [Dispatch 17cfe8dd](https://github.com/phamquoainam/logistics-capstone-project/commit/17cfe8ddac9fdf1242e50740fd2c1580e9cfbabe).
Giữ nguyên HandbackRequestReads của Nam và JdbcCourierHandbackEvidence của Hoàng.
Dùng cả ba tệp triển khai Orders cùng SHA và nạp V95.5–95.7 của Station
theo thứ tự sau V95.4 trong TEST cô lập. Giữ V91.1, V92, V93 và V94 như
mục dưới. Không thêm ACL, cấu hình target hoặc đăng ký bean.

Trong giao dịch Native READ_COMMITTED, dùng
[JdbcCourierHandbackConfirmation](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcCourierHandbackConfirmation.java)
với JdbcFailedDelivery và `requests::requireNonCod` nối Booking thật.
Chỉ định gốc phải từ máy chủ. Với VERIFIED_UNUSED, kiểm toàn tập, từng
lần giao và `view.requireUndelivered(resource, item)` trong callback Orders.
Lịch sử v5 cần approval v3, V94 và `locked::requireOriginalRelease`.
Kiểm lại view và quyền đến commit. Khi mất phản hồi chỉ tra
JdbcCourierHandbackRecovery. RECORDED không kiểm lại quyền giữ hàng
hiện tại. Bộ thử RecordedLock sẽ thất bại nếu gọi nhầm requireOriginalRelease.

- Tầng đọc riêng trên Business PG18 đạt 1/1, 371,9 giây. V95.4 khóa chưa
  dùng, Orders d3f7c165 trả v3 không có approval, v5 có đúng lần đầu.
  V94 khớp khóa xuất gốc. Chặn dùng view đã hết hạn. Phần Station trong
  bước này dùng callback thử. Thu hồi bốn quyền, giữ 43/43 volume.
  SHA-256 log `6D67DE1E854C5A76E220A0FA657D0735854845B7C2535811DA5A1BFEF57A1571`.
- Ghép Java V95.7 đạt 143/143 gồm 24 ca CourierHandbackTests.
  Kiểm guard báo cáo H2 và PostgreSQL chặn 8 trường hợp thiếu hoặc bỏ
  qua hai ca mới. SHA-256 log Java
  `7963EEC1BD12F6A443629247307B9ED1D3205CD0BFC285EB478868492CC518BF`.
  Còn kiểm đường ghi vừa ghép trên PG18, HTTP, Android và bàn giao
  Station xuyên luồng. Lượt JDBC của Hoàng được ghi riêng tại
  [PR219](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7804569165).

### Bằng chứng giao lại

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · BC-077 · 17/12 ·
SOURCE/TEST. Trên [dd1fa2a9](https://github.com/phamquoainam/logistics-capstone-project/commit/dd1fa2a94fff6c56c235d88342260fc2f7a09c66),
thêm [kiểm V94](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcDeliveryAssignments.java)
và [đối chiếu hai lần giao](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/DeliveryReattemptLink.java).
Giữ nguyên schema, ACL và cấu hình TEST cô lập.

Trong callback V95 VERIFIED_UNUSED, chỉ với kiện giao lần hai, dùng
`assignments.requireReattempt(resource, designation.station(), approval, current, locked::requireOriginalRelease)`.
Lấy approval và current từ cùng [lượt đọc Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7803316511).
Bắt buộc cùng nguồn v3 và v5, cùng trạm, Courier, kiện, movement, phiên bản giữ,
mã lần giao đầu, quyết định và hai phân công. Dispatch lấy giờ tạo phân công
từ nguồn thật và khóa lệnh Ops từ V94. [Station](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7803307781)
kiểm toàn tải gốc, biên nhận và audit trong giao dịch. Lỗi ở bất kỳ nguồn nào
đều phải chặn ghi. Kiểm lại quyền, holder và link đến commit. Không lấy
RELEASED theo phân công kế tiếp. RECORDED giữ đường tra lịch sử.

Java chọn lọc đạt 141/141. Trên nhánh và bản ghép riêng, kiểm bộ báo cáo
H2 và PostgreSQL đều chặn thiếu hoặc bỏ qua ca mới. SHA-256 log Java
`E8A4112E3F032B13C7F5BF5DF95437F843B5A4F952CF66C827DD94D51B415A57`.

**Kiểm riêng Dispatch trên Business hai trạm**

PG18 đạt 1/1, 324,6 giây. Trước khi báo thất bại lần hai, bộ thử giữ
ảnh chụp dữ liệu v3 từ FailedDeliveryReads trong giao dịch Courier có
`requireSuccessor`. Sau khi yêu cầu trả đã commit, đọc lần hai ở v5.
Đổi ID quyết định duyệt bị chặn trước khi gọi Station. Station từ chối
thì lỗi truyền về caller. Trường hợp khớp có đúng mã phân công mới và
khóa Ops gốc. Đây là phép kiểm chỉ đọc với callback thử. Không dùng
bản v3 do bộ thử giữ để cấp quyền ghi. Xác nhận V95 sau đó vẫn dùng
writer thử #219. Thu hồi bốn quyền, giữ Courier trên cả hai kiện, không còn
container mới, giữ 43/43 volume. SHA-256 log lọc
`881F11F1018FC3288AEE637A5F6CCB9C2DE4C573BBF16A5DA5689473AA3A6F19`.

Còn ghép cùng giao dịch với hai phương thức thực của Orders và Station,
kiểm ghi và rollback trước commit, chuyển giữ khi Station nhận, tra sau
movement, HTTP và APK. Phần ghép thử với hai phương thức chưa có ở
#201 c328c4a7 và #219 34af9128 được giữ ngoài nhánh.

### Gián đoạn màn giao thất bại

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · 17/12 · SOURCE/TEST.
Khi Android mất focus hoặc ứng dụng chuyển nền, hủy bản nháp báo giao
thất bại và bỏ qua phản hồi chi tiết kiện đến muộn. Chỉ mở lại khi có cả
focus và trạng thái active. Courier chọn lại kiện, hệ thống kiểm trạng thái
bằng `service.detail` và kiểm yêu cầu chưa rõ kết quả trước khi mở bản nháp mới.
Nhấn chuyển bước chỉ dùng được một lần trong lượt hiện hành.

Hai ca hồi quy trong [CourierCompletionPanel.test.tsx](../../../app/frontend/mobile/__tests__/CourierCompletionPanel.test.tsx)
đã tái hiện lỗi trên [fe8234e8](https://github.com/phamquoainam/logistics-capstone-project/commit/fe8234e88e048e281a29aae8d1f58222e7f60811).
Sau sửa, 39/39 ca màn giao kiện, typecheck, ESLint và 519/519 Jest đạt.
SHA-256 log Jest `5306B1B684184C0FB20ED44981F23809DA2721FDCC2DA6E3B41E1535463C1BDA`.
Dùng sự kiện AppState mô phỏng. Còn kiểm trên APK với dịch vụ thật.

### Hai trạm cùng có quyền

BC-077 · PG18 TEST cô lập trên bản ghép [fe8234e8](https://github.com/phamquoainam/logistics-capstone-project/commit/fe8234e88e048e281a29aae8d1f58222e7f60811)
và các revision trong mục Chỉ định trạm. Không đổi migration hoặc bật endpoint.

1. Trong luồng Business hai kiện, tạo thêm STATION qua Network cùng
   cấu hình nhận của DEST-STATION-A2, không nối vào tuyến. Qua Workforce
   cấp hữu hạn SITE_READ và DELIVERY_HANDBACK_CONFIRM tại trạm phụ cho
   cùng Courier đã có quyền tại trạm đích.
2. Chạy [verifyOtherHandbackStation](../../../app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/DeliveryReattemptPostgresCases.java)
   trước khi lập yêu cầu và sau commit. Dùng cùng khóa và hai kiện.
   Cả hai scope đều được nhận. Đưa trạm phụ vào lệnh bị chặn với
   RESOURCE_NOT_FOUND. Số yêu cầu vẫn là 0 trước lần đúng và 1 sau đó.
3. Dùng writer thử #219. Tra V95.4 bằng khóa đã ghi, chỉ thay Station
   trong chỉ định bằng trạm phụ v1. PostgreSQL trả 23514 RESOURCE_NOT_FOUND.
   Hai lần tra đúng khớp cả ID và giờ. Thu hồi bốn quyền thử bằng Workforce
   và kiểm không còn hiệu lực. Đăng nhập lại bị từ chối. Cả hai kiện vẫn
   ở Courier. Chưa có Station receipt hoặc chuyển custody.

Lượt 1 dừng tại thời hạn SEAL. Lượt 2 tạo trạm phụ ở nhánh đổi tuyến
nên luồng Business thường thiếu trạm đó. Sau khi chuyển phần chuẩn bị
vào đúng luồng, lượt 3 đạt 1/1, 326,9 giây. Không bỏ guard. Cả ba lần
không còn container mới, giữ 43/43 volume. SHA-256 log lọc lượt 3
`3BA060F573510BA3F99734399B7B6690BD1DBA554A5EAB679D8DAB0FBA707F40`.
Java chọn lọc 140/140. Bước xác nhận mới bằng Java còn chờ
[proof Release gốc](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7803307781)
và [proof Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7803316511).
Giữ đường tra RECORDED riêng.

### Chỉ định trạm

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) · 17/12 ·
BC-077 · SOURCE/TEST. Lượt Business này dùng [Network của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/blob/34af91281153e8942622fa014e63c76e840976bc/app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcHandbackStations.java)
nguyên blob `1679893a` thay phần kiểm trạm của bộ thử trước.
Giữ cấu hình TEST V91–95.4 và các phiên bản bên dưới. Dùng
`CourierFailureAdmission.BookingCheck` nối với `verifyMode` ở mục Booking.

**Tái lập trong giao dịch Native**

1. Sau khi từng lần báo thất bại đã commit, đọc các biên nhận gốc. Từ
   dữ liệu máy chủ lấy danh sách `Expected` cùng Shipment và Courier, gồm
   Release, lần giao và bản lịch sử trước lệnh (v2 hoặc v4). Khóa lập yêu
   cầu riêng với khóa xác nhận Courier và khóa lần giao.
2. Gọi `JdbcDeliveryAssignments.withHandbackAssignments` đúng Courier và
   trạm trong READ_COMMITTED. Đường này yêu cầu SITE_READ và
   DELIVERY_HANDBACK_CONFIRM còn hiệu lực. Khóa Identity trước Network.
   [CourierHandbackRequests](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/CourierHandbackRequests.java)
   gọi `HandbackStations.with` trước khi Orders khóa tập kiện. Network kiểm
   phiên bản và khả năng nhận của trạm. Dispatch kiểm từng phân công,
   holder, movement gốc và liên kết V94 đã kiểm khi ghi. Orders giữ policy,
   lần giao, hạn chế, terminal và POD. Chỉ nhận NON_COD tường minh.
3. Khi tra lại yêu cầu đã ghi trong ca tích hợp, giữ nguyên khóa và các
   phiên bản ban đầu. Chỉ định trả về phải khớp toàn bộ lịch sử sau quyết
   định (v3 và v5). Không dùng bước này để tự gửi lại lệnh khi chưa biết
   kết quả hoặc để suy ra Station đã nhận.

**Kết quả**

- Business PG18.6 cô lập đạt 1/1, 394,1 giây. Sai trạm và sai Courier
  bị từ chối. Tắt nguồn Network khi đã thấy một yêu cầu trong giao dịch,
  commit bị chặn, kiểm lại còn 0 yêu cầu. Ghi thành công rồi đổi thứ tự
  hai kiện vẫn khớp đúng một yêu cầu. Thiếu một kiện bị từ chối.
- Cùng lô đi tiếp qua writer thử #219 và tra V95.4. Hai khóa cạnh tranh
  chỉ ghi một xác nhận. Giữ nguyên ID, thời điểm và custody của hai kiện.
  Sau thu hồi, đăng nhập mới không tra được. Dọn xong hai quyền thử,
  không còn container mới, giữ 43/43 volume. SHA-256 log lọc
  `751379BF228B7DF1C94D9DAA6A0861439FBA239786798473BCA99A5680F264C8`.
- Java chọn lọc 140/140, gồm 5 ca mới. Kiểm báo cáo H2 và PostgreSQL
  chặn 20 biến thể thiếu hoặc bỏ qua 5 ca. Chưa thử hai trạm cùng có
  quyền, chưa có trạm nhận, chuyển giữ và tra sau movement trong lô này.
  Phê duyệt Dispatcher còn dùng proof thử. Chưa bật endpoint hay nghiệm
  thu Android.

### Tra xác nhận V95

Triết · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) ·
17/12 · BC-077 · TEST cô lập.
Dùng nguyên tệp `JdbcCourierHandbackEvidence` của
[Hoàng 34af9128](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7802019750)
và `HandbackRequestReads.History` của [Nam c328c4a7](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7801580108).
Không đăng ký bean, tạo endpoint hoặc thêm migration vào đường khởi động.

**Cách ghép**

1. Dùng DB Task C mới với V91 ở mục Workforce, sinh đúng một V91.1 từ
   `failure-workforce.py --task-c --handback` ở 4af849b9.
   SHA-256 `C8C92B5A855F59723A37B81939C33163AE32A9ED840516B7E56DD40785CBEA3B`.
   Giữ V92, thêm V93, V94 rồi V95 đến V95.4 theo thứ tự từ
   [profile riêng](https://github.com/phamquoainam/logistics-capstone-project/blob/34af91281153e8942622fa014e63c76e840976bc/contracts/station-handback/README.md).
   Không ghép biến thể nộp quỹ hoặc Team.
2. Trên hai kiện Business đã Release, kết thúc giao dịch của lần báo
   thất bại trước khi lập yêu cầu trả hàng. Nếu gộp hai bước, kiểm tra
   phiên bản lịch sử vào lúc commit của Orders sẽ chặn với
   `FAILED_DELIVERY_NOT_CURRENT`. Đọc lại từng biên nhận với khóa gốc.
   Xác minh phân công kế nhiệm, quyền Mobile, trạm nhận, holder và movement.
3. Dùng `CourierHandbackPostgresCases.verify` từ #219 với issuer Native,
   chỉ định V93 và tập kiện. Khi mất phản hồi, gọi
   [JdbcCourierHandbackRecovery.recover](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcCourierHandbackRecovery.java)
   trong giao dịch READ_COMMITTED mới của chính Courier. Truyền khóa
   xác nhận Courier và chỉ định gốc từ máy chủ. V95 lấy khóa Identity
   trước Network. V93 kiểm lại toàn bộ lịch sử độc lập. Chỉ trả kết quả
   khi commit thành công. Không tự ghi lại khi chưa có chứng từ.

135/135 ca Java chọn lọc, gồm 22 ca bàn giao. Kiểm báo cáo H2 và PostgreSQL
chặn đủ tám biến thể bỏ qua hoặc thiếu hai ca mới. Kiểm sai lệch một
microgiây và từ chối tạo xác nhận khi tra khóa chưa dùng.

**Kết quả Business**

PostgreSQL 18.6 cô lập · 1/1 · 315,4 giây. Hai kiện có lịch sử V93 lần lượt
v3 và v5, một kiện đã giao lại theo V94. Xác nhận bằng hai khóa cạnh tranh
chỉ có một kết quả. Tắt nguồn ngay trước commit chặn kết quả đọc. Tra hai
lần dưới quyền hiện hành trả cùng ID và thời điểm xác nhận. Từ chối Courier
khác và phiên mới sau thu hồi. Đúng một yêu cầu trả hàng, cả hai kiện vẫn
do Courier giữ. Đã thu hồi hai quyền thử, không còn container mới,
giữ 43/43 volume. SHA-256 log lọc
`CBAC8412EA45126576C4F4A9898FD6AC4FF9CFBA96FF285785D37F8EB83775A7`.

Lượt đầu bị chặn do gộp lệnh như mục 2, không tính vào PASS. Bằng chứng
[Personal của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7802503375)
kiểm cùng `recordedHistory` với issuer riêng. Business dùng issuer Native
và writer trong ca tích hợp của #219, không có thao tác người dùng trên APK.
Còn kiểm hai trạm hợp lệ, tiếp nhận thật, tra sau chuyển giữ, HTTPS và Android.

### Booking và trả hàng

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) ·
17/12 · LOCAL/TEST · BC-074 và BC-077 · SOURCE_READY.

**Báo thất bại trên phân công đã Release**

Dùng hai ca Station Release và cấu hình Workforce BC-074 ở trên. Giữ V91,
91.1 và 92, chỉ ghép V93 và V94 trong DB thử mới. Thêm
`PendingCodBookings`, `BusinessQuotes` và `JdbcDeliveryRestrictionReads` từ
[PR220 tại 3323aca1](https://github.com/phamquoainam/logistics-capstone-project/commit/3323aca1872b682f7e577d53655169288dc0338e).
Cấp `CourierFailureAdmission` trong giao dịch Native của đúng Courier.
Dùng cổng `failureAccess` và `reattempts` của cùng Dispatch, không lấy
Station, Release hoặc tiền nhiệm từ dữ liệu tự khai. Ghép BookingCheck như sau.

```java
CourierFailureAdmission.BookingCheck check = (access, binding, rejectCod, verifyRelease) ->
    modes.verifyMode(access, binding, rejectCod, verifyRelease) == PendingCodBookings.Mode.NON_COD;
```

Chỉ chấp nhận NON_COD tường minh và callback kiểm quyền trên kiện đã xuất.
Lệnh ghi kiểm lại cả hai phía của lần ghi. Tra biên nhận chỉ dùng lệnh gốc
và kiểm quyền hiện hành. Khi tắt nguồn policy trước lệnh, không tạo attempt.
Khi tắt sau khi thấy một attempt trong giao dịch, commit thất bại và số dòng
về 0. Bật lại nguồn, ghi lần đầu, tra biên nhận, chạy `verifyCommand`,
`verifySuccessor` và `raceFailureRevocation` với cùng adapter cho kiện còn lại.
Mỗi lô có 12 lượt phân loại thành công, một lần thất bại thứ hai đã ghi,
sáu trường hợp bị chặn ở bước giao lại. Workforce và Courier lần lượt chờ khóa.
Thu hồi có hiệu lực với phiên cũ và phiên đăng nhập mới. Vẫn đọc được phân công,
không phát sinh attempt ở kiện còn lại, không đổi custody.

| PostgreSQL 18.6 cô lập | Orders | Kết quả | SHA-256 log lọc |
| --- | --- | --- | --- |
| Personal | e6fd9dd9 | 1/1 · 370,1 giây | `BF3F1F444A0E32012452FEBB19BAB703D3775AB4C4ED3FA76CCC726C265963F6` |
| Business | c328c4a7 | 1/1 · 328,3 giây | `AEFF1D1D093C3B3ADA2F027DC8417AD76E327E9AC9EEE34E56C97E7B531217CA` |

Hai lượt Personal trước đó không tính vào kết quả. Một lượt bị gián đoạn,
lượt kế thiếu bundle Web khi chuẩn bị HTTPS. Sau khi bổ sung Web, cả hai lô
hoàn tất riêng. Giữ 43/43 volume, không còn container mới hay quyền báo
thất bại thử. Phần phê duyệt của Dispatcher còn dùng proof thử. Chưa có
HTTP, đăng ký bean tự động hay nghiệm thu APK cho luồng này.

**Tra biên nhận Courier sau bàn giao**

Tái sử dụng nguyên hợp đồng [Orders c328c4a7](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7801580108).
Gọi `CourierHandback.recordedHistory(scope, resource, command, confirmations, orders)`
từ adapter xác nhận đã ghi trong giao dịch READ_COMMITTED. Nguồn V95 phải
kiểm chứng từ lệnh, người dùng, quyền Station, phiên bản và non-COD độc lập
đến commit. Orders đọc chỉ định V93 bằng khóa xác nhận Courier và tập kiện
gốc. Cấm dùng khóa tạo yêu cầu thay thế. Đối chiếu lại chứng từ sau khi đọc.
Callback hết hiệu lực khi thoát. Lịch sử không cấp quyền scan, ghi hay đổi holder.

133/133 Java chọn lọc gồm 20 ca CourierHandback và 10 ca CourierFailureCommands.
Hai chế độ kiểm báo cáo chặn đủ 32 biến thể thiếu hoặc bỏ qua tám ca mới.
BC-077 dùng cổng thử, chưa có ghi và đọc lại chứng từ V95 thật trong hai lượt
PG18 trên. Chờ Hoàng ghép nguồn V95, quyền và Station, sau đó kiểm HTTP,
Android và custody sau nhận trạm trên cùng kiện.

### Tranh khóa với thu hồi quyền BC-074

[PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144) ·
17/12 · Personal non-COD trên cùng cấu hình cô lập e9872675 như trên.
Dùng `raceFailureRevocation` thay callback revoke trong
`verifyFailureRevocation`. Cần sai khác duy nhất ở fixture Workforce là gọi
callback thứ hai sau khi đã ghi thu hồi trong giao dịch, trước commit.
Từng lượt chờ được chứng minh bằng `pg_blocking_pids` của PostgreSQL trên
cùng DB thử. Không đổi timeout, đồng hồ hay bản ghi quyền bằng SQL.

1. Dùng kiện còn lại đã Release và chưa có lần giao. Lệnh thử đi qua
   `CourierFailureCommands.confirm` với nguồn quyền của Workforce. Thấy đúng
   một lần ghi trong giao dịch. Khi Workforce chờ khóa do Courier giữ,
   tắt nguồn của adapter thử trước commit. Giao dịch Courier rollback.
2. Workforce lấy được khóa và không thấy lần ghi thử. Khi quyền đã bị
   thu hồi trong giao dịch chưa commit, một yêu cầu mới từ phiên cũ dùng
   cùng nội dung, nguồn khả dụng, phải chờ chính giao dịch Workforce.
   Sau commit, Identity từ chối `SESSION_INVALID`. Kiện thử vẫn có 0 attempt.
3. Giữ kiểm tra phiên mới, đọc phân công, từ chối biên nhận, đủ hai lần
   giao của kiện đầu và custody không đổi. Không có quyền báo thất bại ACTIVE.

Kết quả 1/1, 363,8 giây, 0 bỏ qua. Không còn container mới, 43/43 volume.
SHA-256 log lọc `CAC1C43A3B545C3F12647EDC8A8E2F927FD847955D397D4B67CD1E74660CF175`.
Java 103/103. Hai giao dịch được tuần tự hóa. Lần ghi đầu rollback do
nguồn tắt. Tại thời điểm đó Workforce vẫn chờ khóa. Bằng chứng này chỉ
áp dụng cho Personal với token và proof nghiệp vụ bổ sung của fixture.

### Đối chiếu chứng từ Courier với chỉ định gốc

Triết · 17/12 · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144)
· SOURCE/TEST theo [V95 e45a5cf0](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7799537462),
[phản hồi của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7799873690)
và [đối chiếu của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7799916633).

Trong [CourierHandback](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/CourierHandback.java),
adapter History.original dùng StoredConfirmation từ chứng từ V95, gọi
`bind(expected, designated, verifiedNonCod)` với toàn bộ chỉ định V93
đọc độc lập và bằng chứng non-COD. Giữ nguyên khóa gốc và thời điểm PostgreSQL.
Không lấy dữ liệu chứng từ từ lệnh, đồng hồ thiết bị hoặc holder hiện hành.
Bước này chỉ kiểm kết quả đọc nội bộ. Phiên, quyền, khóa và giao dịch vẫn do
nguồn kiểm đến commit. Chỉ công bố sau commit.

[Ca hồi quy](../../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/application/CourierHandbackTests.java)
từ chối Station khác dù đủ quyền, cùng Station sai phiên bản, sai số kiện
hoặc lịch sử, sai nguồn và thời điểm đọc lại lệch một microsecond. Tra lại
đúng bản sau khi không còn dựa vào holder vẫn trả cùng chứng từ, không ghi lại.
Java 125/125 gồm 16 ca CourierHandback và 24 kiến trúc. Hai kiểm kê CI đạt,
12/12 ca thiếu hoặc bỏ qua ba kiểm thử mới bị chặn trong H2 và PostgreSQL.
SHA-256 log Java `47BD2BEB62429F4A972F7491149E441458A00926DD777F14366436EE8B30CDDA`.
Nguồn đọc mô phỏng. Còn ghép hai hàm của Hoàng, kiểm khóa và rollback trên PG18,
biên nhận sau chuyển custody, HTTPS và Mobile. Chưa đổi schema hoặc quyền.

### BC-077 Trạm theo phân công hiện hành

Triết · 17/12 · LOCAL/TEST · [PR144](https://github.com/phamquoainam/logistics-capstone-project/pull/144).
[HandbackAssignment](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/HandbackAssignment.java)
triển khai [Assignments của Hoàng](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7794947216).
Trong giao dịch đã kiểm quyền, khởi tạo với resource, nguồn Dispatch và FailedDeliveryReads.
Gọi `HandbackStations.with` trước khóa holder, chuyển bằng chứng cho
[policy của Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7794756610).
Dispatch kiểm lần giao, lịch sử, phân công hiện hành, đúng người giữ kiện, movement,
phiên bản custody và trạng thái POD. Lần hai phải đối chiếu cả biên nhận xuất ban đầu.
Nguồn riêng phải kiểm lại trên cùng giao dịch đến commit. Network kiểm trạm nhận độc lập.

SOURCE/TEST đạt 51/51 Java gồm kiến trúc, 2/2 kiểm danh mục. Bản ghép cô lập
với policy 0ed48055 và hai interface gốc đạt 48/48 Java, có kiểm mốc 24 giờ,
đổi phiên bản trạm trước commit và thu hồi muộn. Hai bộ có ca trùng.
SHA-256 log ghép `1CC611D33E0E2CF5CD154B1D9D3C81346B799BDFE51626B9BBC17BE53E99E44A`.
Nguồn khóa dữ kiện và kiểm tra quyền dùng fixture. Ở mốc này còn thiếu provider V93,
adapter giao dịch thật, biên nhận vật lý và nghiệm thu Mobile cùng Station.
Chưa thay đổi quyền, schema hoặc custody.

### B · Giao lần hai trên Web Dispatcher (20/12/2026, SOURCE/TEST)

Từ phân công gốc, Dispatcher chọn một kiện và xác nhận giao lại cho đúng
Courier đang giữ kiện. Máy chủ kiểm tra điều kiện trước mốc 24 giờ. Giữ nguyên
Release và custody. Hai POST và Web [mặc định tắt](../../../contracts/delivery-assignments/README.md#dispatcher-web-and-http-for-the-second-delivery).
Nếu chưa rõ kết quả, chỉ tra bằng lệnh và khóa gốc trong cùng tab.

[Kiểm thử trên Edge](../../../app/frontend/web/ui-unit-tests/delivery-assignments.spec.ts)
tái hiện trường hợp mất phản hồi hợp lệ rồi bị từ chối tra biên nhận.
Trước sửa, mở lại phân công sau HTTP 403 hiện nút tạo lệnh mới.
[Dispatcher](../../../app/frontend/web/src/customer/DispatcherReattempt.tsx)
giờ ẩn dữ liệu khi mất quyền và giữ lệnh chưa rõ kết quả trong bộ nhớ
của cùng tab, cùng phiên. Sau khi được phép đọc lại, chỉ có thể tra
biên nhận gốc. Ca kiểm thử ghi nhận một yêu cầu phân công và ba lần
tra với cùng khóa, phiên bản, kiện và vận đơn. Không lưu qua đăng xuất.

Đã kiểm hai đường dẫn bằng MockMvc và thao tác trên Edge với API giả lập ở
390 và 1280 px, gồm mất phản hồi, tra chưa thấy, thu hồi quyền và chống bấm
lặp. Còn chờ Identity nhận hai đường dẫn, đối chiếu giao dịch PostgreSQL qua
HTTPS và xác nhận POD lần hai trên Android cùng kiện. Chưa đạt Full DoD.

### B · Ràng buộc POD khi giao lại cùng kiện

Trong [kiểm thử khôi phục Mobile](../../../app/frontend/mobile/__tests__/CourierCompletionRecovery.test.tsx),
đầu vào mang mã phân công cũ từng ghi đè mã mới dù vẫn đúng Shipment và Parcel.
[Dịch vụ POD](../../../app/frontend/mobile/src/features/delivery/courierDeliveryCompletionService.ts)
chặn sai mã hoặc phiên bản trước khi lưu ảnh. Nếu có yêu cầu chưa rõ kết quả
ở lần đầu, giữ nguyên lệnh và khóa gốc. Chi tiết lần đầu không thể xác nhận
giao thành công cho phân công mới.

Jest 756/756 trên 23 bộ kiểm. Cần ghép [Release và Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7878417067)
để kiểm bằng APK và PostgreSQL cho cùng kiện, cùng Courier và movement gốc.

<a id="b278"></a>
### B278 · Trả trạm khi phân công giao lại đã hết hạn

[Orders #201](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7902480360)
cung cấp ba API tại `3edebbda00611d8c8f8808ff4ea733323601be70`.
Trong giao dịch BC-077, `CourierHandbackRequests.requestExpired` dùng lệnh gốc,
lần thất bại đầu và lịch sử hiện hành v3. Orders quyết định đã đủ 24 giờ hay chưa.
Dispatch đối chiếu lịch sử gốc v2, quyết định v3 và đúng một liên kết V94 tới
phân công kế nhiệm v1 chỉ chứa kiện đó. Giữ nguyên Courier, movement và custody.
Kiểm lại đơn non-COD, quyền `SITE_READ` và `DELIVERY_HANDBACK_CONFIRM`,
người giữ kiện và khả năng nhận của đúng trạm đến commit. Từ chối nếu thiếu
nguồn, thay kiện, thay người giữ hoặc trộn hai cách chỉ định trạm.

SOURCE/TEST trên PR #144. Maven đạt 99/99 ca nghiệp vụ và 24/24 ca kiến trúc.
Bộ kiểm cục bộ gọi mã Orders thật với SQL mô phỏng đạt 34/34 ca, gồm đọc lại
cùng khóa mà không thêm dòng. Chưa mở API hay chuyển custody. Còn ghép
OPS-11 V95.27, kiểm PostgreSQL sau 24 giờ thật và đối chiếu biên nhận trên
Android và Station. Giữ riêng lịch sử migration của C268. Chờ đồng bộ develop.

<a id="b279"></a>
### B279 · Courier xác nhận trả trạm sau khi hết hạn giao lại

Trên PR #144, danh sách chờ và lệnh xác nhận BC-077 đối chiếu lần thất bại
duy nhất qua Release gốc trong Orders. Courier thấy mã phân công kế nhiệm.
Trước khi ghi, Dispatch kiểm lại trạm, phân công, người giữ, movement,
custody, Booking non-COD và khóa biên nhận Release gốc trong cùng giao dịch.
[Hợp đồng V95.27](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7902983002)
dùng đúng 12 trường cho trường hợp này. Không tạo dữ liệu lần giao thứ hai.
Khi mất phản hồi, chỉ tra bằng lệnh và khóa gốc. Xác nhận của Courier
chưa chuyển quyền giữ kiện cho trạm.

SOURCE/TEST trên Orders #201 `cb73aa86`. Maven đạt 132/132, gồm 24 ca kiến trúc.
Bộ kiểm cục bộ đạt 22/22 trên đường gọi danh sách, xác nhận và đọc biên nhận
với JDBC, nguồn chỉ định và quyền trạm mô phỏng. Đã kiểm từ chối khi mất
quyền, đổi khóa hoặc phân công trước commit. Còn kiểm PostgreSQL thật với
V95.26 của B và V95.27, ca đủ 24 giờ, Android và biên nhận của Station sau
khi chuyển giữ. Không dùng migration của C268. Chờ đồng bộ develop.

<a id="b280"></a>
### B280 · Tra lại biên nhận Courier bằng khóa gốc

Mỗi lần đối chiếu lấy mã biên nhận và xác minh non-COD từ cùng kết quả
`COURIER_RECEIPT`. Tiếp tục kiểm khóa gốc, quyền, trạm và lịch sử Orders
trước và sau khi đối chiếu, giữ kiểm tra riêng trước commit. Không đọc
người giữ hiện tại để khôi phục chứng từ và không gửi lại lệnh xác nhận.

So với [B279](https://github.com/phamquoainam/logistics-capstone-project/commit/6c63dda41d140f5d7e9de6ec556fc9746a55a41b),
ca tra đúng khóa gọi hàm đọc biên nhận 10 lần thay vì 31 lần trong bộ kiểm
JDBC mô phỏng. Giữ 6 lần kiểm trạm và 4 lần đọc lịch sử Orders. Cả hai bản
đạt 30/30 ca tra cứu, gồm 29 trường hợp từ chối. Maven đạt 132/132 và
22/22 ca ghép mô phỏng của B279 vẫn đạt. Chưa đo thời gian PostgreSQL thật
hoặc nghiệm thu sau chuyển giữ. Còn phụ thuộc V95.27, trạm và Android.

<a id="b281"></a>
### B281 · Ghép danh sách chờ Courier với Station

Dùng một bản `JdbcCourierHandbackEvidence` cho cả Courier và trạm.
Giữ nguyên bộ lọc `COURIER_PENDING` và phạm vi truy cập trong package của
`request(Designation)` từ [OPS-11 #219](https://github.com/phamquoainam/logistics-capstone-project/commit/d604cd597d8ea1a719b176c338176ea5cf85c3ee).
Host TEST nối `withCandidates` của Orders #201 `cb73aa86` với `pending`
trong giao dịch danh sách. Xác nhận và tra biên nhận dùng các giao dịch
riêng. Không dùng kết quả lọc làm bằng chứng cho phép ghi.

Trên #144 trước khi ghép, bộ nối không tìm thấy `pending` và Station không
truy cập được `request`. Sau ghép, cả hai vị trí biên dịch được. JUnit chung
91/91, Maven nhánh 132/132, có ca trùng giữa hai bộ. Kiểm danh sách với JDBC
mô phỏng đạt 30/30, gồm ẩn yêu cầu đã xác nhận và từ chối khi dữ liệu thay
đổi trước commit. Chưa nghiệm thu V95.27, PostgreSQL và Android trên cùng lô.

<a id="b282"></a>
### B282 · Đối chiếu phân công giao lần hai trên Web

Từ biên nhận, **Xem phân công mới** chỉ đọc chi tiết theo mã máy chủ trả về.
Đối chiếu đúng trạm, Courier, phiên bản 1, trạng thái đã phân công và đúng
một kiện của đơn gốc. Phiên bản giữ hàng tăng một lần ở Release đầu tiên.
Giao lại giữ nguyên phiên bản đó. Màn hình đối chiếu không gọi danh sách
Courier, không cho đổi người, thu hồi, bàn giao tại trạm hay giao lần ba.
Giới hạn này áp dụng cho đường mở từ biên nhận. Máy chủ vẫn kiểm từng lệnh.

Khi dữ liệu không khớp hoặc lần đọc gặp 503, giữ biên nhận và chỉ đọc lại.
Khi mất quyền, xóa danh sách trạm và chi tiết. Sau khi đọc lại quyền, yêu cầu
chưa rõ kết quả chỉ được tra bằng khóa và nội dung gốc. Dùng lại kiểm tra
ngày hợp lệ của Dispatcher trên develop để từ chối ngày biên nhận không tồn tại.

Trước sửa, Edge ghi nhận thêm một lần đọc danh sách Courier và mở được
phân công sai người. Sau sửa, #144 qua 10/10 ca Edge và 4/4 ca dữ liệu.
Bản ghép riêng với [#219 767b64ab](https://github.com/phamquoainam/logistics-capstone-project/commit/767b64ab0f566b78aae0685d3c81f80c8cf7cd02)
qua 33/33 ca Edge và 6/6 ca dữ liệu. Cả hai qua TypeScript và ESLint trên
tệp sửa. Đây là các bộ có ca trùng, dùng API mô phỏng. Còn kiểm cùng lô
thật từ biên nhận đến POD và Delivered, mốc 24 giờ với V95.26 của Orders
và V95.27 của Station. Không nạp V95.26 của luồng C vào lô B.

<a id="b283"></a>
### B283 · Tra biên nhận khi danh sách bàn giao thay đổi

Courier có thể mất phản hồi sau khi xác nhận bàn giao. Nếu lúc tải lại
danh sách, máy chủ trả HTTP 412 vì liên kết giao lại đã thay đổi, ứng dụng
vẫn cho **Tra biên nhận** của lệnh đang chọn hoặc lệnh duy nhất trong cùng
phiên và trạm. Ứng dụng ẩn danh sách cũ, không tự chọn giữa nhiều yêu cầu
và không gửi lại xác nhận. Tra cứu dùng đúng đường dẫn, khóa và nội dung
gốc. Khi bị từ chối quyền, nút tra không xuất hiện.

Hai ca mất nút đã tái hiện trước sửa. Sau sửa, 33/33 ca bàn giao trong
bộ Mobile 817/817 đạt, TypeScript và ESLint trên tệp sửa đạt.
Kiểm riêng 33 ca Java với Dispatch #144, Orders #201 cb73aa86 và nguồn
Booking #220 d364b431. Khi thay phân công hoặc mất liên kết, danh sách trả
412 cả lúc đọc và khi kiểm lại trước commit. Hai phản hồi danh sách
Personal và Business qua Mobile đạt 6/6 ca tải lại với 412, 401 và 403.
Dữ liệu JDBC và mạng được mô phỏng. Còn kiểm PostgreSQL có dữ liệu,
APK và biên nhận thực của trạm. Không thay đổi quyền hoặc custody.

<a id="b284"></a>
### Tra biên nhận khi khóa gốc được xác minh chưa dùng

API tra cứu BC-077 kiểm đúng kiện, trạm và phiên bản phân công trong
lệnh gốc. Khi V95 xác minh khóa chưa dùng, API trả 404. Thu hồi quyền
vẫn trả 401 hoặc 403. Lệnh không khớp trả 412. Khi nguồn không xác minh
được trạng thái, API trả 503. Mobile giữ lệnh gốc để tra và không gửi lại.

Bộ ghép cô lập qua 12/12 ca HTTP với dữ liệu JDBC mô phỏng, gồm chặn
lỗi phát hiện trước commit. Hồi quy Java đạt 133/133. Còn kiểm
biên nhận thật của Courier và Station trên cùng lô, qua PostgreSQL
và Android. Giữ TESTING cho nghiệm thu tích hợp.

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
| CUR-07-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo nhiệm vụ giao hợp lệ, chọn thất bại với lý do test; Dispatcher phân công lại hoặc Courier yêu cầu bàn giao kiện chưa giao, xem lịch sử. | Attempt cũ còn nguyên, attempt mới có ID riêng nếu được phép; không RETURNED/custody Station trước giao dịch thật. |
| CUR-07-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Chỉ submit khi attempt hợp lệ; giao lại tạo attempt mới; chờ receipt trước chuyển holder; Không cho sửa attempt đã đóng; không tự đặt RETURNED |
| CUR-07-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Attempt cũ còn nguyên, attempt mới có ID riêng nếu được phép; không RETURNED/custody Station trước giao dịch thật. |
| CUR-07-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Attempt cũ còn nguyên, attempt mới có ID riêng nếu được phép; không RETURNED/custody Station trước giao dịch thật; không tạo thêm side effect khi chỉ đọc. |
| CUR-07-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Reattempt ngoài policy | Không tạo assignment mới |
| CUR-07-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sửa attempt đã đóng | Không đổi kết quả lịch sử |
| CUR-07-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Tự báo RETURNED | Không đóng return khi chưa nhận |
| CUR-07-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sai assignment | Từ chối, holder không đổi |

**Toàn bộ negative coverage gốc cần bảo toàn:** Giao lại khi không đủ policy, sửa attempt đã đóng, tự báo RETURNED, hoặc assignment sai; chặn và giữ holder.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Attempt cũ bất biến.
- [ ] Không tự chuyển RETURNED trước bàn giao.
- [ ] Hàng chưa giao vẫn có holder đúng.
- [ ] Attempt cũ còn nguyên, attempt mới có ID riêng nếu được phép; không RETURNED/custody Station trước giao dịch thật.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cur-07).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> OPS-11 xử lý nhận hoàn vật lý; không ghi đè lịch sử attempt.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
