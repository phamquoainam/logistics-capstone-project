# [CUS-01] Public Website và Customer Authentication UX

| Thuộc tính | Giá trị |
|---|---|
| Mã Task | `CUS-01` |
| Nhóm công việc | Customer, Merchant & Commercial |
| Người phụ trách | Nam |
| Mức độ kỹ năng | 🟡 Trung bình |
| Độ quan trọng | ★★★★★ |
| Mức độ ưu tiên | P0 |
| Ước lượng tương đối | 3 điểm (chưa audit source) |
| Trạng thái | Xem [Task Directory](../README.md#cus-01) (nguồn duy nhất) |
| Branch đề xuất | `feature/cus-01` |
| Portal / menu | Public / Home, Services, Register, Login, Verify |
| Dependency tham chiếu (xem increment bên dưới) | [IAM-01.a](../02-hoang/IAM-01.md) |
| Đầu ra được dùng bởi | [CUS-02](../03-nam/CUS-02.md), [MER-01](../03-nam/MER-01.md), [CUS-03](../03-nam/CUS-03.md) |
| Nguồn nghiệp vụ | Business Operations & Role Handbook, §4, §8 R01, §16 |


> **Task Directory — đặc tả thực thi, không tự phê duyệt business/API/security policy.** Wireframe là bố cục chức năng đề xuất, không phải Figma, ảnh runtime hay yêu cầu pixel-perfect. Đọc [Workflow](../WORKFLOW.md), [UX/UI standards](../UX-UI-STANDARDS.md), [Runtime Testing](../RUNTIME-TESTING.md) và [Contracts](../CONTRACTS.md) trước khi làm.

## 1. Mục tiêu, phạm vi & actor

Hoàn thiện public website và customer authentication ux trong phạm vi Public / Home, Services, Register, Login, Verify. Đầu ra phải hoạt động trên hệ thống dev/test thực, đúng role và resource scope.

Dependency V2 tham chiếu (áp dụng theo output ở mục 2): [IAM-01](../02-hoang/IAM-01.md). Có thể phát triển consumer với contract/test fixture trước khi producer sẵn sàng; chỉ tick DONE khi đã tích hợp dependency thật nếu task yêu cầu.

**Actor nghiệm thu:** Guest, Retail Sender, Merchant member.

**Không thuộc phạm vi / tránh dư thừa:** Không thêm hero gradient, testimonial giả, KPI quảng cáo không nguồn. Không tự mở rộng nghiệp vụ, không tạo module trùng.

## 2. Dependency, input/output và cách chia increment

Thực hiện theo dependency ở metadata. Có thể phát triển với contract/test fixtures cô lập trước; khi nghiệm thu phải có nguồn thật theo phạm vi task.

Đầu ra phải đúng business rules và được consumer tích hợp tại mốc phù hợp; nếu task là consumer, nguồn upstream thật là prerequisite nghiệm thu.

Chỉ chặn công việc cần dependency thật. Xem [bảng handoff theo increment](../CONTRACTS.md). Không biến increment thành thủ tục approval mới.

**Legacy scope:** [A-S1-01](../TASK-MAPPING.md#a-s1-01), [A-S8-02](../TASK-MAPPING.md#a-s8-02)

## 3. Business workflow & rules

1. Tái sử dụng Identity contract.
2. Xây landing/service info và đăng ký, verify, login, reset.
3. Điều hướng Personal hoặc Merchant theo membership.
4. Responsive và lỗi rõ ràng.

**Ràng buộc hành vi:** Form label rõ; verify/reset theo policy; mobile không mất CTA; đăng nhập đúng context.

**Data invariants:** Account/session/proof dùng IAM-01, public catalog read-only; unique identity, token hash và expiry; không tự tạo Organization/Staff grant.

## 4. Frontend UX/UI — screen specification

**Portal / menu:** Public / Home, Services, Register, Login, Verify. Route thật lấy từ router hiện hữu.

### 4.1. Wireframe bố cục chính

![CUS-01 — Đăng ký / đăng nhập](../wireframes/CUS-01.svg)

*Wireframe mô tả thứ tự nội dung và thao tác, không dùng dữ liệu mẫu như bằng chứng. Sidebar và thanh điều hướng chỉ là shell minh họa; reuse shell hiện có. Không bắt buộc clone hình, màu hoặc tạo menu mới.*

### 4.2. Các màn hình và vùng chức năng

Public Home có service summary, CTA đăng ký/gửi hàng; Register/Login/Verify/Reset form với label, field errors, loading, resend theo policy; sau login Personal Workspace và context switch nếu có membership; responsive mobile/desktop.

| Màn hình / vùng | Bố cục và mục đích |
|---|---|
| Đăng ký / đăng nhập | Luồng thao tác một cột trên mobile; desktop chia nội dung chính và context phụ khi cần. |
| Chi tiết / luồng liên quan | Public Home: dịch vụ cốt lõi, CTA gửi hàng, liên kết tracking; Personal workspace sau login |
| Ngoại lệ / trạng thái | Hiển thị lỗi tại vùng bị ảnh hưởng; Form label rõ; verify/reset theo policy; mobile không mất CTA; đăng nhập đúng context |

### 4.3. Control specification

| Control / vùng | Loại | Hành vi và kiểm tra |
|---|---|---|
| Email / tài khoản | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Mật khẩu | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Xác minh theo policy | Vùng nội dung / control | Phân biệt input và dữ liệu chỉ đọc theo business rules; label rõ, validation theo contract; không hiển thị ngoài scope. |
| Đăng nhập | CTA chính | Form label rõ; verify/reset theo policy; mobile không mất CTA; đăng nhập đúng context |
| Đăng ký / quên mật khẩu | CTA phụ | Chỉ hiện nếu phù hợp trạng thái/quyền; không tạo mutation ngoài yêu cầu. |

**Responsive / accessibility:** áp dụng [UX-UI-STANDARDS](../UX-UI-STANDARDS.md). Với web nội bộ ưu tiên density và thao tác bàn phím; với app dùng một cột, CTA dễ tiếp cận và không che nội dung; chỉ tạo filter/card/tab khi có mục đích và dữ liệu thật.

**Visual acceptance riêng:** Không thêm hero gradient, testimonial giả, KPI quảng cáo không nguồn. Mọi biến thể phải giữ được thao tác chính và điều kiện: Form label rõ; verify/reset theo policy; mobile không mất CTA; đăng nhập đúng context. Nếu đổi layout để khớp design system hiện tại, ghi lý do ngắn trong PR và screenshot runtime; không cần reviewer hoặc duyệt riêng.

## 5. Backend & API

**Logical use cases (không phải endpoint đã xác minh):** Reuse IAM-01 register/verify/login/reset/refresh/logout; đọc catalog công khai; validate input server, generic auth errors, proof expiry và rate limit; resolve context từ membership thật.

| Nội dung | Yêu cầu triển khai |
|---|---|
| Input / validation | Field bắt buộc, kiểu, giới hạn và lỗi theo actual contract; không tin role, state, money, owner ID từ client. |
| Output | Read model/receipt/event theo scope; không trả PII hoặc secret ngoài quyền. Kết quả UI bám dữ liệu server. |
| State transition | Form label rõ; verify/reset theo policy; mobile không mất CTA; đăng nhập đúng context |
| Transaction / retry | Account/session/proof dùng IAM-01, public catalog read-only; unique identity, token hash và expiry; không tự tạo Organization/Staff grant. |
| Negative contract | Theo bảng test ở mục 9; xác định HTTP status/error code cụ thể từ convention hiện có. |

Trước khi code, điền method/path, request/response schema, permission và lỗi thực tế ở mục 7 hoặc OpenAPI liên kết; nếu chưa có, thiết kế trong phạm vi task theo module hiện hữu. Không tự tạo endpoint trùng để khớp wireframe.

## 6. PostgreSQL — logical model, constraints & read-back

Account/session/proof dùng IAM-01, public catalog read-only; unique identity, token hash và expiry; không tự tạo Organization/Staff grant.

**Tiêu chí read-back riêng:** Account được xác minh đúng, session lifecycle hợp lệ, không role Merchant/Staff tự phát sinh.

Chỉ migration khi cần. Dùng schema thật, FK/unique/check/index thích hợp; test fresh + upgrade với dữ liệu test nếu đổi migration; transaction/replay/race khi có mutation cạnh tranh. Read-only task không sinh business events. SQL kiểm chứng dùng SELECT theo ID phát sinh trong test, không sửa dữ liệu để tạo PASS.

## 7. Repository binding (điền lúc bắt đầu task, không thêm gate)

Từ khóa tìm thêm trong repository; binding baseline đã đối chiếu ở bảng dưới:
- Public web
- customer auth client
- service read

| Mục | Actual repository binding |
|---|---|
| Base revision / canonical spec / actual files | `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`; canonical: [spec.md](../../../specs/002-identity-access/spec.md) · [spec.md](../../../specs/003-sender-merchant-onboarding/spec.md); reuse: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx) · [ProductionCustomerEnrollmentHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionCustomerEnrollmentHttp.java). |
| Portal route / UI components / design tokens | Router/shell: [CustomerApp.tsx](../../../app/frontend/web/src/customer/CustomerApp.tsx), [InternalApp.tsx](../../../app/frontend/web/src/internal/InternalApp.tsx); Mobile: [App.tsx](../../../app/frontend/mobile/App.tsx) khi áp dụng. Route đích chưa có thì thiết kế trong scope, không coi wireframe là route đã chạy. |
| API method/path + request/response + errors | [ProductionCustomerEnrollmentHttp.java](../../../app/backend/src/main/java/com/elogistic/backend/identity/internal/web/ProductionCustomerEnrollmentHttp.java); OpenAPI đã có tại [openapi](../../../contracts/openapi). Bind đúng annotation/DTO/version hiện có khi bắt đầu; logical use case ở mục5 không tự trở thành endpoint được chấp nhận. |
| Permission / scope / state enums | [api](../../../app/backend/src/main/java/com/elogistic/backend/identity/api) và guards/model trong reuse points; giữ Customer/Staff/Ops/Courier audience, owner/Org/site hiện hành. Trust/scope chưa có là dependency thật. |
| Physical table/column / migration / indexes | [migration](../../../app/backend/src/main/resources/db/migration); đối chiếu migration và adapter đã link, không sửa lịch sử hoặc invent bảng theo wireframe. Phần DB chưa implemented của target ghi rõ ở gap bên dưới. |
| Compose service / profile / URL / test account role | [compose.yaml](../../../compose.yaml): `web` → HTTPS `backend` → `postgres`; default Web `https://localhost:5443`, Mailpit loopback8025; backend profiles `identity,customer,postgres`. Không có automatic business/staff accounts; đọc Runtime Testing để provision test roles hợp lệ. |
| Test commands / SELECT read-back | [java](../../../app/backend/src/test/java); `npm --prefix app/frontend/web run typecheck`, `npm --prefix app/frontend/web run lint`, relevant Playwright/Java cases; required CI `.github/workflows/backend-verification.yml` + `portable-baseline.yml`. SELECT scoped theo actual adapter/migration và quyền test, không copy private SQL vào consumer. |

**Existing source / remaining gap:** Assessment trên develop `0d98278822e6183204009643252e69cae623659b`: PublicWebsite/CustomerApp, enrollment/OTP/recovery và context hiện có được reuse; không thay auth, routes hoặc menu Personal/Business. [Real Compose browser cases](../../../app/frontend/web/runtime-tests/cus-01.mjs) và [read-only PG verifier](../../../scripts/dev/verify-cus01.py) bổ sung evidence, [portable smoke](../../../infra/local/browser-smoke.mjs) giữ assertions cũ và chạy thêm CUS-01. Source business không đổi.

Binding thực tế: `/`, `/services`, `/register`, `/verify-email`, `/login`, `/recover`, `/recover/otp`, `/recover/confirm`, `/personal`; Customer API `/api/v1/customer-auth/{csrf,enrollments,verifications,login,me,refresh,logout,recovery,recovery-verifications,recovery-confirm}` theo method/DTO hiện có ở controller/client. Identity owns `user_account`, `customer_identifier`, `customer_proof`, `customer_auth_session` và related refresh bindings. Runtime Customer không được cấp System/Staff grant hay Organization membership; test-owned PG read-back chỉ `BEGIN READ ONLY`, không sửa ACL hoặc business state. Public service information giữ đúng trạng thái chưa công bố; không coi đây là acceptance của public catalog/quote thuộc PRC-01/02.

Local runtime trên project `nam-m0-cus01`, HTTPS `https://localhost:15443`, SMTP loopback18025: 11 browser cases và CUS-01-D01 PASS, source SUT0d98278; fresh48 migrations/health/source checks PASS. Desktop1440×900 và mobile390×844, keyboard Tab, masked local screenshots đã kiểm tra. Còn exact-HEAD required CI, merge regression coverage và integrated verification; baseline Backend run46645430279 FAIL ở Station logout, producer correction là PR72 của Hoàng. Không gán lỗi này cho Customer auth hoặc gọi flaky.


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
| CUS-01-U01 | Tạo prerequisite theo flow thật; đúng role/scope | Mở Public trên desktop/mobile viewport, đăng ký email test, xác minh bằng cơ chế test đã có, login, logout, reset và login lại; kiểm Personal. | Account được xác minh đúng, session lifecycle hợp lệ, không role Merchant/Staff tự phát sinh. |
| CUS-01-UI01 | Runtime đúng revision; viewport theo UX chuẩn | Mở đúng menu, kiểm các vùng trong wireframe; thao tác CTA chính/phụ theo quyền; kiểm lỗi field và trạng thái empty/loading/error phù hợp. | Form label rõ; verify/reset theo policy; mobile không mất CTA; đăng nhập đúng context; Không thêm hero gradient, testimonial giả, KPI quảng cáo không nguồn |
| CUS-01-D01 | Lưu IDs từ U01 | Đọc PostgreSQL trước/sau bằng SELECT trên schema thật; đối chiếu IDs, state, record count và relations. | Account được xác minh đúng, session lifecycle hợp lệ, không role Merchant/Staff tự phát sinh. |
| CUS-01-R01 | Có dữ liệu U01 | Reload / mở lại; retry hợp lệ nếu có mutation; kiểm consumer theo output contract. | Account được xác minh đúng, session lifecycle hợp lệ, không role Merchant/Staff tự phát sinh; không tạo thêm side effect khi chỉ đọc. |
| CUS-01-N01 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Email trùng | Xử lý theo identity contract, không tạo account trùng |
| CUS-01-N02 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Token hết hạn | Không verify/reset |
| CUS-01-N03 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Mật khẩu sai | Không tạo session |
| CUS-01-N04 | Dữ liệu test riêng; chuẩn bị tình huống nêu ở Steps | Customer mở Staff URL | Không có Staff permission |

**Toàn bộ negative coverage gốc cần bảo toàn:** Email trùng, token hết hạn, mật khẩu sai, Staff URL bằng customer; UI lỗi đúng và backend deny.

Các dòng N là điểm kiểm tra hành vi, cần triển khai test riêng theo policy/contract thực tế; không phải automated test đã chạy. Race, rollback, direct API sai scope có thể kiểm bằng integration test PostgreSQL thay vì buộc tạo thao tác UI giả. Khi một case có nhiều điều kiện, tách thành case con và lưu actual result từng case trong PR.

## 10. Definition of Done

Áp dụng checklist chung [WORKFLOW](../WORKFLOW.md#definition-of-done), cộng điều kiện riêng:

- [x] Đăng ký/xác minh/đăng nhập thật trên môi trường test.
- [x] Token hết hạn bị từ chối (chờ real server deadline, không sửa clock/TTL/DB).
- [x] Customer không vào Staff Workspace (cookie context và bearer audience denial).
- [x] Account được xác minh đúng, session lifecycle hợp lệ, không role Merchant/Staff tự phát sinh (reset→old session401; PG grants/membership0).
- [x] Kịch bản runtime của task đã được thực hiện trên Docker Compose source0d98278; UI/consumer, API, DB và test CUS-01 áp dụng đều đạt. Final integrated revision còn ở gate dưới.
- [x] Đã merge hợp lệ và chạy integrated smoke/E2E đúng phạm vi; cập nhật trạng thái tại [Task Directory](../README.md#cus-01).

## 11. Evidence — một record trong PR

Ghi revision, URL/menu/role (không credential), Compose readiness, screenshot/recording nếu có UI, case ID + actual result, API status/request ID, PostgreSQL SELECT/result đã che PII, automated test/CI link và integrated smoke. Mặc định **chưa thực hiện**. Không thêm status register riêng.

Evidence01/12: `node app/frontend/web/runtime-tests/cus-01.mjs` và `python scripts/dev/verify-cus01.py --project nam-m0-cus01 --cohort .demo/nam-m0-cus01/cohort.json` đều exit0. Integrated `node infra/local/browser-smoke.mjs` exit0, giữ genuine Business Contact→Draft và toàn bộ old security checks, thêm CUS01 cases + PG read-back. Local files `.demo/nam-m0-cus01/{cold,browser,database,integrated-browser}.json`, masked `register-desktop.png`/`register-mobile.png`; không commit/upload credentials, cohort files hoặc CI screenshots. Phiên bảned scripts nằm ở các links mục7; CI/merge references tiếp tục cập nhật trong PR của branch `feature/cus-01`.

Postmerge closure01/12: [PR73](https://github.com/phamquoainam/logistics-capstone-project/pull/73) MERGED `fafae52a3ccf365ff5cfca6bb508c03dbce48eca`; exact tested HEAD `f156310` and merge share tree `4ae8f144cb5a4014f3ca26d84e8384ccc50dbf39`. Required Architecture/H2/PG18/Compose PASS; PG1444 executed/PASS,5 allowed skips, artifact15507905453 SHA256 `e6caf87c5709aee4627b5b247c8c71871ee0a7120295aba309d4cfe9b8414bfa`. Rebuilt actual develop in isolated Compose with all five services healthy. `node app/frontend/web/runtime-tests/cus-01.mjs` with local evidence directory `.demo/nam-m0-cus01-postmerge` again11/11 PASS, followed by `verify-cus01.py` scoped SELECT PASS: one active verified identity/identifier, three Customer sessions/all ended, zero SYSTEM session/grant/Org membership; real expired proof unconsumed/no expired account. Correlation `9572be82-7cb0-421d-a35d-344cc28cad1a`. No runtime source changed for CUS-01; preserve all prior Customer/Business features. Task DoD met; Task Directory status publication pending normal PR75 integration, not a new docs-only PR. Automatic develop CI is separately tracked and not claimed terminal here.

## 12. Common gotchas

> [!TIP]
> Không tự tạo Merchant Owner khi đăng ký; public tracking thuộc CUS-05.

Chỉ dùng dữ liệu/credential/test key được phép; không tự đặt chính sách nghiệp vụ chưa thống nhất. Nếu thiếu policy chỉ block phần bị ảnh hưởng; giữ các task độc lập tiếp tục.

[← Task Directory](../README.md)
