# D4B 1 Điều chỉnh liên kết audit danh sách Staff

Trạng thái: KHÔNG ĐƯỢC OWNER CHỌN,2026-11-26. Owner trả lời: “Giữ D4B cũ,
tạm dừng phần audit danh sách”. Không triển khai mapping thay thế bên dưới.
List phải trả503, không đọc/xuất danh sách hoặc bỏ audit. Detail vẫn theo D4 đã
duyệt: target là Staff account UUID. Các phần đề nghị sau đây giữ làm lịch sử.

Khi triển khai, kiểm tra V3 phát hiện `identity.audit_entry.target_id UUID REFERENCES
identity.user_account(id)`. D4B ban đầu yêu cầu list target là SYSTEM realm UUID;
realm không phải user account nên INSERT đó vi phạm FK. Đây là thiếu sót trong
packet ban đầu, không phải lý do để bỏ audit hoặc sửa constraint đã triển khai.

Đề nghị giữ nguyên logical scope SYSTEM realm và sửa persistence như sau:

| Audit | target_id | reason |
|---|---|---|
| `STAFF_DIRECTORY_READ` | Current IAM actor account UUID, đúng FK | `Authorized masked Staff directory read; realm=<current SYSTEM realm UUID>` |
| `STAFF_IDENTITY_READ` | Staff target account UUID, như D4B cũ | `Authorized masked Staff directory read`, như D4B cũ |

actor_id, event_type, source IDENTITY_APPLICATION, server request_id, occurred_at,
transaction/admission/audit rollback giữ nguyên. Realm trong reason lấy từ shared
current IAM admission, không từ client. Chuỗi reason tối đa91 ký tự ASCII, trong
giới hạn300 của V3; không chứa contact, proof, password hoặc payload.

Không có thay đổi API/DTO, schema, FK, ACL, grant, account, retention hoặc rollout.
List đọc vẫn fail503 nếu audit không ghi được. Không fallback bỏ audit. Sau khi
Owner duyệt, delta này supersede duy nhất câu list target và fixed reason trong
D4B; private port có thể tiếp tục dùng logical target realm rồi ánh xạ tại JDBC.

Verification cần đạt: real PG18 runtime role INSERT audit đúng FK, realm trong
reason đúng current admission, một event/read, final authorization/audit fault
rollback không xuất dữ liệu. Phần này chưa được triển khai cho đến khi có approval.
