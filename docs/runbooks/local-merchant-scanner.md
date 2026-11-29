# Kiểm tra scanner chứng từ trong Docker

Checkpoint29/11/2026: **LIVE_SCANNER_COMPONENT_VERIFIED**. Phục vụ dependency
screening của [Merchant UAT](../implementation/admin-merchant-manual-uat-readiness.md).
Chưa chứng minh upload S3 hoặc toàn bộ workflow Merchant.

Từ PowerShell7 ở repository, Docker Desktop dùng Linux Engine:

```powershell
.\scripts\dev\merchant-scanner.ps1 status
.\scripts\dev\merchant-scanner.ps1 up
.\scripts\dev\merchant-scanner.ps1 verify
```

Sau up, đợi status healthy rồi verify. Lệnh dùng marker trong
`.demo/merchant-scanner/current/instance.json`; giữ nguyên signatures volume khi
khởi động lại. Cần image probe của sandbox Admin đã build. Không rebuild sandbox
chỉ để chạy probe; image được bind bằng digest.

Probe dùng adapter production để quét PNG synthetic, kiểm tra MIME không được
hỗ trợ và timeout; gửi mẫu antivirus chuẩn qua INSTREAM tới engine thật trong
bộ nhớ. Mẫu không được ghi xuống repository. Kết quả sạch không thay quyết định
nghiệp vụ hoặc quyền đọc chứng từ. Receipt ở
`.demo/merchant-scanner/current/safe-result.json` chỉ ghi finite outcomes/version.

Scanner không publish cổng host và chỉ nghe127.0.0.1 trong network namespace của
nó. Probe dùng `network_mode: service:scanner` để giữ nguyên guard loopback của
`ClamAvEvidenceScreening`. Nối hai Docker bridge networks không đủ để Backend
gọi scanner; target Merchant sau này phải có thiết kế chia sẻ namespace phù hợp
trước khi bind. Không đổi scanner host thành tên service để vượt guard.

Probe chạy read-only, bỏ capabilities và dùng tmpfs giới hạn64MiB. Cấu hình tmpfs
phải được đặt trong dấu nháy vì dấu phẩy trong YAML flow-list có ý nghĩa phân tách:

```yaml
tmpfs: ['/tmp:mode=1777,size=64m']
```

Ngày29/11 đã khôi phục Docker Engine, start đúng scanner hiện hữu, phát hiện lỗi
`invalid mount path: 'size=64m'` ở probe, sửa quoting rồi chạy config/verify PASS.
Các kết quả: PING, production adapter clean PNG, live test marker detection,
unsupported MIME denial, unresponsive scanner denial; không truy cập AWS/DB.
Engine báo ClamAV1.5.5 với database28194 ngày25/11/2026. Đây là version thực tại
checkpoint; không suy thành bảo đảm database mới nhất hoặc production readiness.

Dừng giữ dữ liệu bằng `merchant-scanner.ps1 stop`. Chỉ xóa signatures và project
khi có chủ đích bằng `merchant-scanner.ps1 cleanup -RemoveOwnedData`; không prune.
