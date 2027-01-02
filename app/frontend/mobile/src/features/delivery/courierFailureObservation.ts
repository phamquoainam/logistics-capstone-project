import { completionInstant } from './courierDeliveryCompletion';

/** CUR-07 presentation terms. Only Orders verifies these independent observations. */
export const reasons = {
  RECIPIENT_ABSENT: 'Người nhận vắng mặt',
  RECIPIENT_RESCHEDULED: 'Người nhận hẹn giao lại',
  REFUSED: 'Người nhận từ chối nhận hàng',
  UNREACHABLE: 'Chưa liên lạc được với người nhận',
  WRONG_ADDRESS: 'Địa chỉ giao chưa đúng',
  SITE_INACCESSIBLE: 'Không tiếp cận được điểm giao',
  INCOMPLETE_ADDRESS: 'Địa chỉ giao thiếu thông tin',
  COD_PAYMENT_REFUSED: 'Người nhận từ chối thanh toán COD',
  COD_PAYMENT_UNAVAILABLE: 'Người nhận chưa thể thanh toán COD',
  DAMAGED: 'Hàng bị hư hỏng',
  OTHER: 'Lý do khác',
} as const;
export const outcomes = {
  NO_ANSWER: 'Không có người trả lời',
  CONNECTION_FAILED: 'Không kết nối được',
  REACHED_WITHOUT_CONFIRMATION: 'Đã liên hệ nhưng chưa có xác nhận',
  RECIPIENT_CONFIRMED_ABSENCE: 'Người nhận xác nhận đang vắng mặt',
  RECIPIENT_REQUESTED_RESCHEDULE: 'Người nhận đề nghị giao vào lúc khác',
  RECIPIENT_REFUSED: 'Người nhận xác nhận từ chối',
  RECIPIENT_REFUSED_COD: 'Người nhận xác nhận không đồng ý trả tiền',
  RECIPIENT_UNABLE_TO_PAY_COD: 'Người nhận xác nhận chưa thể trả tiền',
} as const;
export const sites = {
  NOT_VERIFIED: 'Chưa kiểm tra tại chỗ',
  CLOSED_DOOR_ONLY: 'Chỉ thấy cửa đóng',
  ADDRESS_UNCLEAR: 'Chưa xác định được địa chỉ',
  WRONG_ADDRESS: 'Đã xác minh địa chỉ sai',
  INACCESSIBLE: 'Không vào được điểm giao',
  DAMAGED: 'Đã kiểm tra và thấy hàng hư hỏng',
  OTHER: 'Tình huống khác tại điểm giao',
  VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT:
    'Tôi đã đến đúng nơi, đã thử liên hệ và kiểm tra tại chỗ. Không có ai đủ điều kiện nhận kiện.',
} as const;

export type FailureReason = keyof typeof reasons;
export type ContactOutcome = keyof typeof outcomes;
export type SiteVerification = keyof typeof sites;
export interface FailureObservation {
  reason: FailureReason;
  outcome: ContactOutcome;
  site: SiteVerification;
  note?: string;
  proposedAt?: string;
}

export function proposedTime(value: string): string | null {
  const match = /^(\d{2})\/(\d{2})\/(\d{4}) (\d{2}):(\d{2})$/.exec(value);
  if (!match) return null;
  const [, day, month, year, hour, minute] = match;
  const local = [year, month, day].join('-') + 'T' + hour + ':' + minute + ':00Z';
  return completionInstant(local) ? new Date(Date.parse(local) - 7 * 3600000).toISOString() : null;
}

export function paymentReason(reason: FailureReason) {
  return reason === 'COD_PAYMENT_REFUSED' || reason === 'COD_PAYMENT_UNAVAILABLE';
}

/** Advisory check only. Never select a reason for the Courier or infer evidence from a failure. */
export function observationProblem({ reason, outcome, site, note, proposedAt }: FailureObservation): string | null {
  if (!Object.hasOwn(reasons, reason) || !Object.hasOwn(outcomes, outcome) || !Object.hasOwn(sites, site))
    return 'Hãy kiểm tra lại các lựa chọn.';
  if (note !== undefined && (typeof note !== 'string' || !note.trim() || note !== note.trim()
    || note.length > 250 || /[\p{Cc}\p{Zl}\p{Zp}@]|\d(?:[ .()+-]*\d){7}/u.test(note)))
    return 'Chỉ ghi một dòng tối đa 250 ký tự. Không ghi thông tin cá nhân.';
  if (reason === 'OTHER' && !note) return 'Hãy mô tả lý do chưa giao được hàng.';
  if (proposedAt !== undefined && (reason !== 'RECIPIENT_RESCHEDULED' || !completionInstant(proposedAt)))
    return 'Kiểm tra ngày giờ hẹn giao lại.';
  const direct = outcome === 'RECIPIENT_CONFIRMED_ABSENCE' ? 'RECIPIENT_ABSENT'
    : outcome === 'RECIPIENT_REQUESTED_RESCHEDULE' ? 'RECIPIENT_RESCHEDULED'
    : outcome === 'RECIPIENT_REFUSED_COD' ? 'COD_PAYMENT_REFUSED'
    : outcome === 'RECIPIENT_UNABLE_TO_PAY_COD' ? 'COD_PAYMENT_UNAVAILABLE'
    : outcome === 'RECIPIENT_REFUSED' ? 'REFUSED' : null;
  if (direct && ['WRONG_ADDRESS', 'INACCESSIBLE', 'ADDRESS_UNCLEAR', 'DAMAGED', 'OTHER'].includes(site))
    return 'Xác nhận của người nhận mâu thuẫn với thông tin tại điểm giao. Hãy kiểm tra lại.';
  const expected = direct ?? (site === 'WRONG_ADDRESS' ? 'WRONG_ADDRESS'
    : site === 'ADDRESS_UNCLEAR' ? 'INCOMPLETE_ADDRESS'
    : site === 'DAMAGED' ? 'DAMAGED'
    : site === 'OTHER' ? 'OTHER'
    : site === 'INACCESSIBLE' ? 'SITE_INACCESSIBLE'
    : site === 'VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT' ? 'RECIPIENT_ABSENT'
    : outcome === 'NO_ANSWER' || outcome === 'CONNECTION_FAILED' ? 'UNREACHABLE' : null);
  if (!expected) return 'Chưa đủ thông tin từ người nhận hoặc tại điểm giao.';
  if (expected === reason) return null;
  if (reason === 'RECIPIENT_ABSENT')
    return 'Cần người nhận xác nhận vắng mặt hoặc kiểm tra đủ tại đúng điểm giao. Không nghe máy hay cửa đóng chưa đủ.';
  return 'Lý do chưa khớp với thông tin đã chọn. Hãy kiểm tra lại kết quả thực tế.';
}
