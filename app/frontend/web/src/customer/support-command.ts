import { useEffect } from 'react';
import { CustomerApiError } from './client';

export function errorText(error: unknown) {
  const code = error instanceof CustomerApiError ? error.code : '';
  const messages: Record<string, string> = { SUPPORT_SLA_UNAVAILABLE: 'Môi trường này chưa mở theo dõi hạn xử lý.', CLAIM_INTAKE_DISABLED: 'Môi trường này chưa mở tiếp nhận khiếu nại.', SUPPORT_DISABLED: 'Chức năng Ticket chưa được mở trong môi trường này.', RESOURCE_NOT_FOUND: 'Không tìm thấy yêu cầu trong phạm vi truy cập của bạn.', SUPPORT_AUTHORITY_REQUIRED: 'Bạn chưa có quyền xử lý hỗ trợ hiện hành.', SUPPORT_ASSIGNMENT_REQUIRED: 'Yêu cầu chưa được phân công cho bạn.', PRECONDITION_STALE: 'Yêu cầu đã thay đổi. Hãy tải phiên bản mới trước khi gửi tiếp.', SUPPORT_STATE_CONFLICT: 'Thao tác không còn phù hợp với trạng thái hiện tại.', IDEMPOTENCY_CONFLICT: 'Mã thao tác đã gắn với nội dung khác. Chưa gửi yêu cầu mới.', RATE_LIMITED: 'Bạn đã đạt giới hạn gửi trong 15 phút. Vui lòng thử lại sau.', VALIDATION_FAILED: 'Thông tin chưa hợp lệ. Kiểm tra nội dung và vận đơn đã chọn.', RESPONSE_INVALID: 'Không xác thực được dữ liệu hỗ trợ. Chưa thể hiển thị kết quả.', OUTCOME_UNKNOWN: 'Chưa xác định kết quả gửi. Hãy kiểm tra kết quả trước khi gửi nội dung mới.' };
  return messages[code] ?? 'Chưa tải hoặc xử lý được yêu cầu hỗ trợ. Vui lòng thử lại.';
}
export function useProtectCommand(locked: boolean) {
  useEffect(() => {
    if (!locked) return;
    const unload = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = ''; };
    const link = (event: MouseEvent) => { const anchor = (event.target as Element).closest('a[href],[data-support-navigation]'); if (anchor && !window.confirm('Kết quả gửi đang chờ kiểm tra. Rời trang có thể làm mất mã kiểm tra của thao tác. Bạn vẫn muốn rời trang?')) { event.preventDefault(); event.stopPropagation(); } };
    window.addEventListener('beforeunload', unload); document.addEventListener('click', link, true);
    return () => { window.removeEventListener('beforeunload', unload); document.removeEventListener('click', link, true); };
  }, [locked]);
}
