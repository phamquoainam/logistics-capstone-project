# ADM-12 — đề xuất hoàn thiện cấp tài khoản IAM trên Local/Test

Status: **OWNER_APPROVED_FOR_IMPLEMENTATION — D1–D3, Local/Test SOURCE/TEST only**.
Ngày: 2026-11-25. Nhánh: `feature/admin-personnel-security`.
Đây là gói review cho bước tiếp theo của mục 6; chưa mở endpoint hoặc cấp tài khoản.

Owner approval 2026-11-25: “tôi duyệt hãy làm cho tôi”, trực tiếp trả lời đề nghị
duyệt gói này. Quyết định bao gồm D1–D3 và ảnh hưởng lời mời IAM kiểu cũ cần resend.
Approval cho implementation/test, không phải production rollout, live account,
SMTP mailbox, migration/grant mutation hoặc full-spec acceptance. Các từ PROPOSED
bên dưới giữ bối cảnh gói đã review; chỉ các lựa chọn D1–D3 được duyệt ở đây.

## Vấn đề và căn cứ

Danh bạ, danh mục và khóa/mở lại IAM đã có UI theo API hiện hành. Cấp tài khoản,
gửi lại lời mời và kích hoạt còn thiếu HTTP wiring, ordinary IAM delivery worker
và quyết định chuyển tiếp lời mời cũ. Không thể hoàn thiện form rồi coi lời mời
đã gửi hoặc tài khoản đã kích hoạt khi các phụ thuộc này chưa tồn tại.

- `ARGOPOST_PROJECT_NORTH_STAR.md` ngoài repo: ưu tiên luồng thật, khả năng
  tối thiểu đủ dùng, không tự thay policy identity hoặc bịa thành công.
- `ArgoPost_Administration_Console_Admin_Portal_Functional_Menu_Specification_Full.docx`
  và `ArgoPost_Carrier_Operations_Portal_Functional_Menu_Specification_Full.docx`
  ngoài repo: ADM-12 là chức năng của Admin portal;
  menu Carrier/Station/Finance không tự cấp authority cho IAM.
- [AGENTS](../../AGENTS.md): accepted security chỉ đổi qua controlled amendment.
- [DoR](../codex/definition-of-ready.md): blocker phải có quyết định hoặc tách
  phần độc lập; chưa đủ thì chỉ sửa spec/spike, không code vượt assumptions.
- [Contract Identity](../../contracts/openapi/identity-access.yaml),
  [technical acceptance](../../contracts/identity-access/README.md) và
  [ADR-0010](../architecture/decisions/ADR-0010-identity-system-realm.md): đã duyệt
  cấp đúng một cặp `IDENTITY_MANAGEMENT / IDENTITY / current active SYSTEM realm`
  cho tài khoản mới; không thêm quyền mặc định hoặc role nghiệp vụ.
- [ADR-0011](../architecture/decisions/ADR-0011-identity-invitation-outbox.md):
  issuance/delivery chỉ mở sau khi có cấu hình khóa, worker và maintenance được duyệt.
- [ADR-0012](../architecture/decisions/ADR-0012-production-identity-http-security.md):
  đã duyệt envelope `v1.<selector>.<verifier>` trong trường `token` hiện hữu, nhưng
  cần duyệt riêng transition cho bare verifier cũ; activation HTTP vẫn chưa cài.
- [ADR-0013](../architecture/decisions/ADR-0013-identity-browser-authentication-limiter.md)
  đã có PostgreSQL limiter và quota invitation/resend; phải nối và kiểm chứng.
- [ADR-0017](../architecture/decisions/ADR-0017-isolated-admin-onboarding.md)
  chỉ duyệt luồng dedicated Admin/Root riêng; không dùng endpoint/operator đó
  để lách ordinary IAM provisioning.

## Phương án cần duyệt

**D1 — Source/Test Local/Test, cùng realm.** Nối ba operation hiện có dưới đây
với Application/composition Identity hiện hữu. Actor luôn là IAM đang ACTIVE,
được kiểm lại session/authVersion/realm/grants trong transaction. Giữ nguyên
self/last-admin, audit, receipt, version và current-target authority. Không tự
khởi tạo/activate realm, bootstrap Root, đổi dedicated Admin hoặc cấp role Staff.
Không mở rộng danh sách meaningful activity/idle extension đã duyệt trong ADR-0012.

| Operation được giữ nguyên | Request | Kết quả đúng contract |
|---|---|---|
| `POST /api/v1/admin/users` | username, displayName, email, grants; UUID Idempotency-Key | 201 Account PENDING_ACTIVATION, strong ETag, Location |
| `POST /api/v1/admin/users/{accountId}/invitation` | reason; UUID Idempotency-Key; strong If-Match | 202 generic accepted message; không tuyên bố đã gửi email |
| `POST /api/v1/auth/invitations/accept` | token, password; UUID Idempotency-Key; preauth CSRF | 204 empty; sau đó đăng nhập riêng |

Không thêm wire field `proofId` vào ordinary invitation request. Các error/status,
username/password policy, 24h invitation và idempotency/replay giữ đúng contract.
Selector chỉ định vị một proof; HMAC, purpose, account/realm, expiry và consumption
vẫn quyết định authority. Không quét proof hoặc decrypt outbox lúc HTTP admission.

**D2 — Transition tường minh cho lời mời cũ.** Worker ordinary IAM chỉ phát link
mới đến frontend route đề xuất `/admin/iam/activate#token=<v1-envelope>`;
route preauth này riêng với `/admin/activate` của dedicated Admin/Root.
UI lấy/scrub fragment trước auth restore,
giữ bí mật trong memory, không log/storage/query string. Bare verifier không có
selector bị từ chối theo validation contract hiện hữu; không đoán proof, không
silent fallback. Không bulk sửa/xóa/revoke lời mời cũ hoặc coi chúng đã hết hạn.
Người nhận cần quản trị viên có quyền gửi lại lời mời bằng operation hiện hữu:
resend revoke proof chưa dùng và tạo proof 24h mới atomically theo policy đã duyệt.
Một bare verifier đang còn hạn sẽ không dùng được qua HTTP mới; đây là tác động
tương thích cần Owner chấp nhận, không được giả định đã được ADR-0012 giải quyết.

**D3 — Runtime mặc định tắt, chỉ môi trường cô lập.** Dự kiến đúng hai cấu hình
boolean mới (đều PROPOSED, default false):
`identity.iam-onboarding.enabled` và `identity.iam-onboarding.delivery-enabled`.
Delivery bật khi onboarding tắt phải fail startup. Bật onboarding phải qua cùng
kiểm chứng physical Local/Test binding hiện có của môi trường Admin cô lập,
identity/postgres profile, đúng external origin/keys và approved test transport.
Không thêm DB binding/function/DDL/ACL hoặc đọc env label như authority thay thế.
Không hỗ trợ demo, migration runtime, database chưa bound hoặc Production.

Reuse HMAC/AES-GCM rings, PostgreSQL limiter và SMTP adapter đang có. Ordinary
worker dùng partition `INVITATION` hiện có, loại marked Admin/Root và STAFF_INV;
không đổi partition của worker khác. Provider I/O ngoài transaction, stable
message identity, không hứa exactly-once email. Không log PII, proof hoặc password.
Không tự gửi mail thật: acceptance chỉ test transport/inbox được duyệt riêng.

Khi onboarding được cấu hình, maintenance vẫn chạy khi delivery tắt: mỗi tick
gọi purge tối đa 10 batch x 100 row theo API hiện hữu, chu kỳ 1 giây (PROPOSED).
Sender tối đa 10 claim/tick; giữ policy lease/retry/expiry hiện hữu, không thêm
provider. Ghi nhận backlog/lỗi bằng finite status, không claim wall-clock deletion
SLA hoặc secure erase MVCC/backups. Nếu maintenance không hoạt động, dừng issuance
thay vì tiếp tục tích lũy payload; cần kiểm chứng startup/failure path cụ thể.

## Kế hoạch sau khi duyệt

1. [x] Ghi quyết định Owner về D1–D3, đặc biệt ảnh hưởng bare-verifier transition;
   cập nhật ADR theo controlled amendment, giữ nguyên bằng chứng lịch sử.
2. [x] Viết test admission và HTTP trước/cùng implementation; nối secure provision,
   resend và activation composition vào runtime có fence/default-off bên trên.
   Reuse guard/session/CSRF/limiter, không lắp controller bỏ qua filter.
3. [ ] Nối ordinary sender/envelope, bounded maintenance và failure handling;
   kiểm chứng partition, secret wiping, lease/rotation/expiry và crypto failure.
4. [x] Nối UI form/validation/confirmation, resend có lý do/version và activation.
   Mất phản hồi giữ nguyên key/body/If-Match, chỉ explicit retry; 201 khác 202,
   email delivery khác activation. Form role không mở rộng cặp IAM đã được duyệt.
5. [ ] Chạy contract, unit/architecture, real PostgreSQL concurrency/rollback,
   HTTPS browser và sender/maintenance tests; ghi chính xác PASS/FAIL/NOT RUN.
   Không đánh DONE toàn mục 6 từ fixture test hoặc source compilation.

## Bằng chứng tối thiểu để đóng bước này

Success: current IAM -> pending account -> protected delivery -> consume one-use
proof -> login account mới. Replay cùng key không lặp account/outbox/audit;
resend có version cũ nhưng receipt đúng replay được theo thứ tự contract.

Negative/failure: Admin READ/Customer/Staff/foreign realm không quản trị IAM;
revoked/stale actor, unauthorized target, malformed/old/wrong-purpose/expired
envelope, self/last-admin, concurrent consume/resend, quota mọi instance và
Retry-After, CSRF/Origin/cookie/TLS, crypto/storage/SMTP/maintenance failure,
lost response, disabled worker, partition Admin/Root/Staff và rollback atomicity.

Trạng thái trước approval: các test trên chưa chạy. Sau approval đã nối ordinary
sender/maintenance và kiểm chứng luồng thật trên PG18 + SMTP loopback, quota,
receipt replay, partition và purge khi sending off; xem evidence hiện hành.
Task3 vẫn chưa đóng toàn bộ fault/lease/rotation acceptance. Follow-up2026-11-26
theo ADR-0020 đã đóng contract503 và kịch bản HTTPS thật với PG18/SMTP/Edge; task5
vẫn còn full concurrency/fault/CI/live gates. Không nâng scope acceptance toàn mục.

Trong approval ban đầu OpenAPI không đổi; amendment ADR-0020 chỉ bổ sung503 cho
đúng ba operation. V1..V43, grants/ACL/mailbox/account hiện hữu vẫn không đổi; chỉ synthetic
fixture accounts được tạo trong database test sở hữu riêng. Không commit, push,
deploy hay full-spec acceptance. General Staff/site scope, ADM-15 và ADM-23
vẫn cần review riêng, không nằm trong D1–D3.
