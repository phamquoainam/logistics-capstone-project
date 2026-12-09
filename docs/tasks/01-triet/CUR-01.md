# [CUR-01] Đăng nhập Courier và Mobile App Shell

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUR-01` |
| Nhóm công việc | Courier, Dispatch & Finance |
| Người phụ trách | Triết |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cur-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/cur-01` |
| Portal / menu | Courier Mobile / Login, Home, Profile |
| Dependency tham chiếu (xem increment bên dưới) | [IAM-01.a](../02-hoang/IAM-01.md), [IAM-02](../02-hoang/IAM-02.md) |
| Đầu ra được dùng bởi | [CUR-02](../01-triet/CUR-02.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §7, §10, §44 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện đăng nhập courier và mobile app shell trong phạm vi Courier Mobile / Login, Home, Profile. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [IAM-01](../02-hoang/IAM-01.md), [IAM-02](../02-hoang/IAM-02.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Courier được cấp quyền, Staff không có Courier grant.

**Không thuộc phạm vi / tránh dư thừa:** Không đưa thông tin nhiệm vụ lên Login; không thêm banner quảng cáo. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [C-S1-01](../TASK-MAPPING.md#c-s1-01), [C-S1-02](../TASK-MAPPING.md#c-s1-02), [C-S1-03](../TASK-MAPPING.md#c-s1-03), [C-S4-03](../TASK-MAPPING.md#c-s4-03), [C-S4-09](../TASK-MAPPING.md#c-s4-09), [C-S5-03](../TASK-MAPPING.md#c-s5-03)

## 3. Business workflow & rules

1. Tái sử dụng Staff Identity với Courier audience riêng.
2. Xây navigation theo quyền và danh sách tác vụ trống.
3. Xử lý refresh, logout, hết hạn và thu hồi phiên.

**Ràng buộc hành vi:** Đăng nhập khi trường hợp lệ; lỗi xác thực giữ tài khoản, xóa mật khẩu; logout xóa session và dữ liệu riêng tư.

**Data invariants:** Account, StaffGrant, Session, Assignment đọc từ nguồn chung; FK principal, session expiry/revocation, chỉ lưu token hash khi server lưu token; không tạo bảng user riêng cho Mobile.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Courier Mobile / Login, Home, Profile. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUR-01 — Courier · Đăng nhập](../wireframes/CUR-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Login: email/tài khoản, mật khẩu, nút đăng nhập, lỗi xác thực; Home: danh sách nhiệm vụ, trạng thái ca nếu có, tab Profile; Profile: thông tin tối thiểu, logout; màn hết phiên điều hướng về Login, không giữ nội dung riêng tư.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Courier · Đăng nhập | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Home: danh sách nhiệm vụ được giao, trạng thái ca nếu có; Profile: tài khoản, đăng xuất |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Đăng nhập khi trường hợp lệ; lỗi xác thực giữ tài khoản, xóa mật khẩu; logout xóa session và dữ liệu riêng tư |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Tài khoản | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Mật khẩu | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Đăng nhập | CTA chính | Đăng nhập khi trường hợp lệ; lỗi xác thực giữ tài khoản, xóa mật khẩu; logout xóa session và dữ liệu riêng tư |
| Khôi phục mật khẩu | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không đưa thông tin nhiệm vụ lên Login; không thêm banner quảng cáo. Mọi biến thể phải giữ được thao tác chính và điều kiện: Đăng nhập khi trường hợp lệ; lỗi xác thực giữ tài khoản, xóa mật khẩu; logout xóa session và dữ liệu riêng tư. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** POST login/refresh/logout theo Staff Identity; GET current principal và assigned tasks; kiểm audience, grant, scope và trạng thái phiên ở mỗi request; không tạo Courier từ đăng ký public.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Đăng nhập khi trường hợp lệ; lỗi xác thực giữ tài khoản, xóa mật khẩu; logout xóa session và dữ liệu riêng tư |
| Transaction / retry | Account, StaffGrant, Session, Assignment đọc từ nguồn chung; FK principal, session expiry/revocation, chỉ lưu token hash khi server lưu token; không tạo bảng user riêng cho Mobile. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Account, StaffGrant, Session, Assignment đọc từ nguồn chung; FK principal, session expiry/revocation, chỉ lưu token hash khi server lưu token; không tạo bảng user riêng cho Mobile.

**Tiêu chí read-back riêng:** Không phát sinh grant mới khi login; phiên thu hồi không còn hiệu lực; task thuộc principal khác không xuất hiện.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Identity client
- mobile navigation
- session storage

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/002-identity-access/spec.md) · [spec.md](../../../specs/014-delivery-dispatch-and-route/spec.md) · [spec.md](../../../specs/029-courier-offline-sync/spec.md); reuse: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | Public port/model: [App.tsx](../../../app/frontend/mobile/App.tsx) · [OperationalStationIntake.java](../../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/OperationalStationIntake.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap (09/12):** Actual installed SDK6b already proves genuine Driver login/Profile/history/restart/logout within its published subset ([evidence](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7510358922)). Guest field/recovery validation is separately qualified ([UI01 subset](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7541179053)). Profile now exposes an explicit refresh through the existing `reloadContext()` (`/me` + Sites); no business task is needed to recheck the current session. Four additional App component cases verify fresh profile, unavailable/retry, revoked401/403 and private credential clearing; these do not substitute for installed Native U01/D01/N01/N02/N03. Consume the independent [auth-only SDK](https://github.com/phamquoainam/logistics-capstone-project/pull/145) with fresh source/JAR/helper/leaf/APK binding. No grant/permission/API/schema is added; Installed d07/APK6c222e53 now qualifies the N02 existing-Customer denial and Driver login/current Profile with exact six unchanged grants and one Native session. A cold restart returned the same Driver/session and added one refresh row; the operator then failed an invalid revokedAt-only rotation assertion (canonical store also checks consumed_at). Execution7ae533e6 remains FAILED+CLOSED, exact5stage/actual-resource/privacy audit14files PASS, proofa067ca0d; [retained evidence and limits](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7543288772). Explicit server logout/N03 and live revoke/N01 did not run; a fresh corrected tuple is required. Admin Web onboarding/cross-principal real task visibility and full M0 remain separate. Task remains IN_PROGRESS; synchronization/legal merge/postmerge and full M0 remain open.



**Later exact Native qualification — 09/12:** source b1b0eb11 now supplies
[actual N01 live revoke/next Native Home refresh denial/private context clear](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7546266400),
execution27bf46fc, APK4a5fa9d5, proof366996bc. Exact original6grants; selected original
grant only revoked, other5records/dates unchanged, account/security version+1,
same session/refresh IDs all revoked. Exit0/CLOSED,5stage actual owned resource
absence/private retirement/13text credential audit PASS. [781/af78](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7544693077) separately
qualifies N02, login/current Profile/no grant growth, same-session cold recovery,
explicit Logout and N03 private-clear, with [owning scoped ACK](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7530625253). These later
proofs supersede the unrun gaps of the retained d07 execution above. No repeat of
those supplied cases is needed. Admin Web provisioning/cross-principal actual
business task visibility, required current-head CI/legal merge/postmerge and
fullCUR01/M0 remain open; IN_PROGRESS/SYNC_PENDING.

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
| CUR-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Cấp Courier test qua Admin; đăng nhập app, mở Home/Profile, đóng mở app rồi logout; thử login với Customer. | Không phát sinh grant mới khi login; phiên thu hồi không còn hiệu lực; task thuộc principal khác không xuất hiện. |
| CUR-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Đăng nhập khi trường hợp lệ; lỗi xác thực giữ tài khoản, xóa mật khẩu; logout xóa session và dữ liệu riêng tư; Không đưa thông tin nhiệm vụ lên Login; không thêm banner quảng cáo |
| CUR-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Không phát sinh grant mới khi login; phiên thu hồi không còn hiệu lực; task thuộc principal khác không xuất hiện. |
| CUR-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Không phát sinh grant mới khi login; phiên thu hồi không còn hiệu lực; task thuộc principal khác không xuất hiện; không tạo thêm side effect khi chỉ đọc. |
| CUR-01-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Thu hồi grant trong lúc app mở | Request tiếp theo bị từ chối, clear context theo policy |
| CUR-01-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Customer đăng nhập Staff Mobile | Không cấp Courier context/grant |
| CUR-01-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Phiên hết hạn hoặc logout rồi mở task | Không xem được dữ liệu riêng tư |

**Toàn bộ negative coverage gốc cần bảo toàn:** Thu hồi Staff grant ở Admin khi app đang mở, gọi lại task; phải bị từ chối và UI yêu cầu đăng nhập lại.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [ ] Đăng nhập Courier được cấp quyền thành công.
- [ ] Customer hoặc Staff không có quyền Courier bị từ chối.
- [ ] Phiên bị thu hồi không gọi được API.
- [ ] Không phát sinh grant mới khi login; phiên thu hồi không còn hiệu lực; task thuộc principal khác không xuất hiện.
- [ ] Kịch bản runtime của task đã được thực hiện trên Docker Compose đúng revision; UI/consumer, API, DB và test áp dụng đều đạt.
- [ ] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cur-01).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

## 12. Common gotchas

> [!TIP]
> Không tạo đăng ký Courier công khai hoặc dùng tài khoản Admin thay Courier.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
