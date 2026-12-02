# UX/UI standards — practical logistics software, not AI slop

Wireframes trong mỗi task là functional hierarchy, không phải mockup pixel-perfect. Ưu tiên design system, router, sidebar, typography, spacing, theme, component và token đang có. Nếu nguồn thiết kế chưa có, dùng bố cục đơn giản; không tạo design system thứ hai. Các SVG không chứa dữ liệu runtime; dấu — biểu thị vùng dữ liệu. Một số wireframe minh họa có mã và số lượng giả định được ghi rõ là minh họa, không phải kết quả test.

## Nguyên tắc thiết kế

- Mỗi màn hình trả lời: ai dùng, quyết định gì, thao tác gì, dữ liệu nào thực sự cần. Không dựng dashboard chỉ vì portal có dashboard; KPI chỉ khi người dùng cần quyết định và có nguồn, filter, freshness và drill-through rõ. Không hiển thị tổng giả, chart trang trí, gradient, glassmorphism, badge mọi cột, icon mọi label, card lồng card, hero quảng cáo trong internal workspace.
- Internal: header/breadcrumb nếu shell có, một CTA chính, filter gọn, table dense nhưng đọc được, row action và detail/drawer nếu phù hợp. Search/filter/pagination dùng dữ liệu thật, không thêm filter chỉ vì mẫu có. Chỉ hiện facility selector nếu nhiều scope. Các cột phục vụ thao tác; ID/metadata dài đưa vào detail. Hiển thị currency, date/time và trạng thái nhất quán.
- Customer: form chia bước khi nhiều trường, giữ input khi lỗi; summary rõ và CTA chính; mobile responsive. Public: thông tin dịch vụ rõ, không testimonial hoặc thống kê bịa.
- Mobile Courier: một cột, thao tác scan/confirm rõ, nút dễ chạm; không phụ thuộc màu, không giấu nút dưới bàn phím; offline/permission theo task; chỉ hiển thị PII tối thiểu.
- Loading giữ layout ổn định; empty có hướng dẫn nếu có thao tác; error có reason/retry phù hợp; success chỉ sau server; forbidden không lộ dữ liệu. Button pending khóa submit trùng; destructive/irreversible action xác nhận theo policy. Keyboard focus, label liên kết input, error text, không dùng màu làm tín hiệu duy nhất.
- Responsive baseline đề xuất: web internal 1440×900 và 1024×768; Customer/Public thêm 390×844; Mobile test emulator/device thực tế và bàn phím/camera. Overflow bảng có chủ đích, không che CTA, không horizontal scroll toàn trang. Không tuyên bố đạt WCAG hay Figma pixel match nếu chưa có kiểm thử/nguồn.

## Quy tắc điều chỉnh wireframe

Được đổi layout, giảm card, gộp control, dùng drawer thay page hoặc ngược lại nếu giữ actor, quyền, dữ liệu, CTA, acceptance và design system. Không tự xóa chức năng bắt buộc hoặc thêm dữ liệu ngoài contract. Nêu lý do một dòng trong PR, screenshot desktop/mobile phù hợp. Không cần một vòng approval UI riêng.

## Visual acceptance

Mở thật đúng route/role sau Compose; kiểm hierarchy, spacing/typography theo component hiện hữu, tab/focus, trạng thái UI, dữ liệu thực, thao tác chính/phụ, responsive. Chụp màn hình đã chạy (không dùng wireframe làm evidence); ghi defect và sửa nếu có. Với task không cần UI, ghi N/A và kiểm consumer/health/API/DB.
