import type { SupportSummary } from './support-ticket-data';

const status = { MET: 'Đúng hạn', WAITING: 'Đang chờ', BREACHED: 'Trễ hạn' };
const format = new Intl.DateTimeFormat('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'short' });
function time(value: string) {
  return <time dateTime={value} title="Giờ Việt Nam">{format.format(new Date(value))}</time>;
}

export function TicketDeadlines({ ticket, compact = false }: {
  ticket: Pick<SupportSummary, 'responseDueAt' | 'sla' | 'createdAt'>; compact?: boolean;
}) {
  const { sla, responseDueAt } = ticket;
  if (!sla || !responseDueAt) return compact ? null : <>Chưa công bố</>;
  if (compact) {
    const waiting = !sla.firstRespondedAt;
    if (sla.resolvedAt) return <small>Giải quyết · {status[sla.resolutionStatus]}</small>;
    return <small>{waiting ? 'Phản hồi' : 'Giải quyết'} · {time(waiting ? responseDueAt : sla.resolutionDueAt)} · {status[waiting ? sla.responseStatus : sla.resolutionStatus]}</small>;
  }
  return <span>
    Hạn phản hồi {time(responseDueAt)} · {status[sla.responseStatus]}{sla.firstRespondedAt && <> ({time(sla.firstRespondedAt)})</>}<br />
    {sla.resolutionCycleStartedAt !== ticket.createdAt && <>Mở lại {time(sla.resolutionCycleStartedAt)}<br /></>}
    Hạn giải quyết {time(sla.resolutionDueAt)} · {status[sla.resolutionStatus]}{sla.resolvedAt && <> ({time(sla.resolvedAt)})</>}
  </span>;
}
