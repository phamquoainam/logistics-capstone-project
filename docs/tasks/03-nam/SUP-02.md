# [SUP-02] Claims, điều tra và đề xuất bồi thường

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `SUP-02` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🔴 Khó |
| Độ quan trọng | ★★★★☆ |
| Mức độ ưu tiên | P1 |
| Ước lượng tương đối | 5 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#sup-02) (nguồn duy nhất) |
| Branch đề xuất | `feature/sup-02` |
| Portal / menu | Customer / Claims; Finance / Claims Desk; Admin / Claim Decisions |
| Dependency tham chiếu (xem increment bên dưới) | [SUP-01](../03-nam/SUP-01.md), [CUS-05](../03-nam/CUS-05.md), [FIN-06](../03-nam/FIN-06.md) |
| Đầu ra được dùng bởi | Nghiệm thu milestone tương ứng |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §33, §12 R22 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

<a id="release-v1"></a>
### [Phạm vi v1.0](../README.md#release-v1) · DEFERRED_TO_V1.1

Giữ .a trong v1.0, gồm tiếp nhận Claim, bằng chứng, đọc có phân quyền và liên kết
SUP-01/Return. Hoãn điều tra nâng cao, duyệt và thực thi bồi thường (.b/.c).
Không suy ra quyền chi trả từ tiếp nhận hồ sơ.

Các tiêu chí bên dưới giữ đầy đủ backlog. Áp dụng Full DoD cho phần giữ lại.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện claims, điều tra và đề xuất bồi thường trong phạm vi Customer / Claims; Finance / Claims Desk; Admin / Claim Decisions. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [SUP-01](../03-nam/SUP-01.md), [CUS-05](../03-nam/CUS-05.md), [FIN-06](../03-nam/FIN-06.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Customer/Merchant, Claims Officer, approver theo policy, Finance.

**Không thuộc phạm vi / tránh dư thừa:** Không tạo số bồi thường giả hoặc payout giả; không sửa evidence gốc. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Tách .a Claim intake/evidence; .b investigation/proposal/decision; .c compensation nếu policy đầy đủ. Không chặn intake vì thiếu compensation policy; parent chưa full DONE nếu phần bắt buộc chưa đạt.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S6-02](../TASK-MAPPING.md#a-s6-02), [A-S6-03](../TASK-MAPPING.md#a-s6-03), [A-S7-05](../TASK-MAPPING.md#a-s7-05), [A-S8-03](../TASK-MAPPING.md#a-s8-03), [B-S6-04](../TASK-MAPPING.md#b-s6-04), [B-S7-02](../TASK-MAPPING.md#b-s7-02), [C-S6-05](../TASK-MAPPING.md#c-s6-05), [C-S7-01](../TASK-MAPPING.md#c-s7-01)

## 3. Business workflow & rules

1. Tiếp nhận claim, kiểm tra eligibility và evidence từ custody/POD.
2. Quản lý investigation, kết luận và proposal theo policy.
3. Tách actor duyệt khi cần.
4. Chuyển Finance thực hiện khoản được duyệt.

**Ràng buộc hành vi:** Thiếu policy chỉ mở intake; quyết định đúng quyền và separation of duties; payout chỉ khi hợp lệ.

**Data invariants:** Claim, evidence refs, investigation history, decision/proposal, financial ref; FK shipment, audit, immutable evidence, amount decimal; unique payment operation nếu policy có.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Customer / Claims; Finance / Claims Desk; Admin / Claim Decisions. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![SUP-02 — Khiếu nại & bồi thường](../wireframes/SUP-02.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Claim intake form lý do/evidence, list status; Claims Desk detail với custody/POD read-only, investigation note, proposal và decision theo quyền; chi trả chỉ hiển thị khi policy được duyệt, blocked reason rõ.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Khiếu nại & bồi thường | Header + bộ lọc gọn + bảng + phân trang nếu cần; ưu tiên thao tác trên dòng. |
| Chi tiết / luồng liên quan | Customer intake: reason/evidence; investigation detail read-only custody/POD; proposal/decision/payout khi policy có |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Thiếu policy chỉ mở intake; quyết định đúng quyền và separation of duties; payout chỉ khi hợp lệ |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tìm claim | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Trạng thái | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Kỳ | Bộ lọc / tìm kiếm | Giữ khi quay lại list; reset trang khi đổi lọc; chỉ tham số contract hỗ trợ. |
| Claim | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Shipment | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Lý do | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Trạng thái | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Chi tiết | Cột danh sách | Lấy từ read model theo scope; giá trị thiếu dùng dấu — hoặc trạng thái unavailable, không bịa. |
| Mở hồ sơ | CTA / row action | Thiếu policy chỉ mở intake; quyết định đúng quyền và separation of duties; payout chỉ khi hợp lệ |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không tạo số bồi thường giả hoặc payout giả; không sửa evidence gốc. Mọi biến thể phải giữ được thao tác chính và điều kiện: Thiếu policy chỉ mở intake; quyết định đúng quyền và separation of duties; payout chỉ khi hợp lệ. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST claim/intake/investigate/propose/decide theo policy; validate ownership/deadlines khi có quy định, preserve evidence, separation of duties; finance settlement qua authorized command, không fake payout.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Thiếu policy chỉ mở intake; quyết định đúng quyền và separation of duties; payout chỉ khi hợp lệ |
| Transaction / retry | Claim, evidence refs, investigation history, decision/proposal, financial ref; FK shipment, audit, immutable evidence, amount decimal; unique payment operation nếu policy có. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Claim, evidence refs, investigation history, decision/proposal, financial ref; FK shipment, audit, immutable evidence, amount decimal; unique payment operation nếu policy có.

**Tiêu chí read-back riêng:** Claim và evidence links đúng, original tracking không đổi; nếu chưa có compensation policy không đánh dấu full DONE.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Claim lifecycle
- evidence read
- compensation interface

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/021-claims-investigation-compensation/spec.md); reuse: [OrganizationClaimIntakeHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/OrganizationClaimIntakeHttp.java) · [ClaimEvidenceHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/ClaimEvidenceHttp.java) · [ClaimEvidencePanel.tsx](../../../app/frontend/web/src/customer/ClaimEvidencePanel.tsx). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [OrganizationClaimIntakeHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/OrganizationClaimIntakeHttp.java) · [ClaimEvidenceHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/workflow/internal/web/ClaimEvidenceHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Có V35/V38 intake/evidence; compensation execution còn ngoài scope nếu thiếu business policy thực sự.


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
| SUP-02-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Tạo claim test từ shipment và evidence thật; Agent điều tra; nếu policy đã thống nhất chạy proposal/decision/payout sandbox, nếu chưa chỉ test intake và ghi blocked. | Claim và evidence links đúng, original tracking không đổi; nếu chưa có compensation policy không đánh dấu full DONE. |
| SUP-02-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Thiếu policy chỉ mở intake; quyết định đúng quyền và separation of duties; payout chỉ khi hợp lệ; Không tạo số bồi thường giả hoặc payout giả; không sửa evidence gốc |
| SUP-02-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Claim và evidence links đúng, original tracking không đổi; nếu chưa có compensation policy không đánh dấu full DONE. |
| SUP-02-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Claim và evidence links đúng, original tracking không đổi; nếu chưa có compensation policy không đánh dấu full DONE; không tạo thêm side effect khi chỉ đọc. |
| SUP-02-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sai scope | Không xem/đổi claim |
| SUP-02-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Sửa source evidence | Không ghi đè lịch sử |
| SUP-02-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Self-approve bị cấm | Từ chối quyết định |
| SUP-02-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thiếu compensation policy | Chỉ intake/investigation được phép; không payout |
| SUP-02-N05 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Payout fail | Không báo đã chi |

**Toàn bộ negative coverage gốc cần bảo toàn:** Sai scope, sửa source evidence, self-approve khi bị cấm, thiếu policy hoặc payout fail; không chi tiền.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Không sửa evidence nguồn.
- [ ] Sai scope bị chặn.
- [ ] Không chi trả khi thiếu quyết định.
- [ ] Nếu chưa có policy chỉ nghiệm thu intake/investigation scoped.
- [ ] Claim và evidence links đúng, original tracking không đổi; nếu chưa có compensation policy không đánh dấu full DONE.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#sup-02).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tự đặt hạn, mức bồi thường hoặc dùng tiền thật; phần compensation vẫn BLOCKED nếu thiếu policy.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
