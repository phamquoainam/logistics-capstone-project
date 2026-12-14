import { CourierApiError } from '../../platform/api/courierNativeApi';

export function formatCourierAuthError(error: unknown): string {
  if (error instanceof CourierApiError) {
    switch (error.code) {
      case 'VALIDATION_FAILED':
        return 'Thông tin nhập chưa hợp lệ. Vui lòng kiểm tra lại.';
      case 'NATIVE_TRANSPORT_REQUIRED':
        return 'Yêu cầu kết nối ứng dụng Courier hợp lệ.';
      case 'SESSION_INVALID':
      case 'TOKEN_INVALID_OR_EXPIRED':
        return 'Phiên hoặc mã xác thực không hợp lệ hoặc đã hết hạn.';
      case 'IDEMPOTENCY_CONFLICT':
        return 'Mã xác thực đã được sử dụng với nội dung khác.';
      case 'RATE_LIMITED':
        return Number.isSafeInteger(error.retryAfterSeconds) && (error.retryAfterSeconds ?? 0) > 0
          ? `Thao tác quá nhanh. Vui lòng thử lại sau ${error.retryAfterSeconds} giây.`
          : 'Thao tác quá nhanh. Vui lòng thử lại sau.';
      case 'AUTHORITY_REQUIRED':
        return 'Tài khoản không có quyền truy cập ứng dụng Courier.';
      case 'SERVICE_UNAVAILABLE':
        return 'Hệ thống tạm thời gián đoạn. Vui lòng thử lại sau.';
      default:
        if (error.status === 401) {
          return 'Email hoặc mật khẩu không đúng, hoặc phiên đã hết hạn.';
        }
        if (error.status === 403) {
          return 'Tài khoản không có quyền truy cập ứng dụng Courier.';
        }
        if (error.status >= 500) {
          return 'Hệ thống tạm thời gián đoạn. Vui lòng thử lại sau.';
        }
        return 'Không thể xử lý yêu cầu. Vui lòng kiểm tra thông tin và thử lại.';
    }
  }

  if (error instanceof Error && error.message === 'SECURE_STORAGE_WRITE_FAILED') {
    return 'Không thể lưu phiên an toàn trên thiết bị.';
  }

  return 'Không thể kết nối máy chủ. Vui lòng kiểm tra mạng và thử lại.';
}
