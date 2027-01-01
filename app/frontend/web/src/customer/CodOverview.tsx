import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { CustomerApiError } from './client';
import { outcomes, type HistoryPage, type ReconciliationPreview } from './reconciliation-data';
import type { reconciliationSession } from './staff-client';
import './cod-overview.css';

const vnd = (amount: string | null) => amount === null ? '—' : BigInt(amount).toLocaleString('vi-VN') + ' ₫';
const today = () => new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Ho_Chi_Minh' });

export default function CodOverview({ client, expire }: {
  client: ReturnType<typeof reconciliationSession>; expire: () => void;
}) {
  const [day, setDay] = useState(today);
  const [closed, setClosed] = useState(false);
  const [data, setData] = useState<HistoryPage | ReconciliationPreview>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const request = useRef(0);
  useEffect(() => {
    const invalidate = () => { request.current++; };
    const hide = () => {
      if (document.hidden) {
        invalidate();
        setData(undefined);
        setBusy(false);
      }
    };
    document.addEventListener('visibilitychange', hide);
    return () => { invalidate(); document.removeEventListener('visibilitychange', hide); };
  }, []);
  async function load() {
    if (busy || document.hidden) return;
    const current = ++request.current;
    setBusy(true); setError(''); setData(undefined);
    try {
      const snapshot = closed ? await client.history('history', { businessDate: day, limit: 20 }) : await client.preview(day);
      if (current === request.current && !document.hidden) setData(snapshot);
    } catch (failure) {
      if (current !== request.current) return;
      const status = failure instanceof CustomerApiError ? failure.status : undefined;
      if (status === 401) expire();
      else if (status === 403 || status === 404) setError('Không thể truy cập kỳ này. Kiểm tra quyền đối soát cho người hưởng này.');
      else setError('Chưa xác minh được số liệu. Kiểm tra ngày, trạng thái kỳ hoặc thử lại.');
    } finally {
      if (current === request.current) setBusy(false);
    }
  }
  const summary = data && ('period' in data ? data.period : data);
  const rows = data && 'lines' in data ? data.lines : undefined;
  const attention = rows?.filter(row => row.outcome !== 'MATCHED');
  return <section className="cod-overview" aria-busy={busy}>
    <header><div><h1>Tổng quan thu hộ</h1><p>Đối soát theo ngày nghiệp vụ của người hưởng được phân công</p></div>
      <form onSubmit={event => { event.preventDefault(); void load(); }} onChange={() => { setData(undefined); setError(''); }}>
        <label>Ngày nghiệp vụ<input type="date" max="9999-12-31" value={day} required disabled={busy} onChange={e => setDay(e.target.value)} /></label>
        <label>Trạng thái kỳ<select value={closed ? 'closed' : 'open'} disabled={busy} onChange={e => setClosed(e.target.value === 'closed')}>
          <option value="open">Kỳ mở</option><option value="closed">Đã chốt</option>
        </select></label>
        <button disabled={busy}>{busy ? 'Đang đọc…' : 'Xem tổng quan'}</button>
      </form>
    </header>
    {error && <p role="alert">{error}</p>}
    {!summary && !error && <p role="status">{busy ? 'Đang kiểm tra quyền và chứng từ…' : 'Chọn ngày và trạng thái kỳ để xem số tiền đã khớp.'}</p>}
    {summary && <>
      <dl>
        <div><dt>Vận đơn trong kỳ</dt><dd>{summary.lineCount}</dd></div>
        <div><dt>COD đã khớp</dt><dd>{vnd(summary.matchedVnd)}</dd></div>
        {'matchedCount' in summary ? <>
          <div><dt>Đã khớp</dt><dd>{summary.matchedCount}</dd></div>
          <div><dt>Cần kiểm tra</dt><dd>{summary.lineCount - summary.matchedCount}</dd></div>
        </> : <div><dt>Đã chốt lúc</dt><dd>{new Date(summary.closedAt).toLocaleTimeString('vi-VN',{timeZone:'Asia/Ho_Chi_Minh'})}</dd></div>}
      </dl>
      <div className="cod-columns">
        {rows ? <article><h2>Thu hộ theo vận đơn</h2>
          <p>Hiển thị {rows.length} trong {summary.lineCount} vận đơn của kỳ đã chốt</p>
          <div role="region" aria-label="Thu hộ theo vận đơn" tabIndex={0}>
            <table><thead><tr><th>Vận đơn</th><th>Phải thu</th><th>Đã thu</th><th>Đã nhận</th><th>Kết quả</th></tr></thead>
              <tbody>{rows.map(row => <tr key={row.shipmentId}><td>{row.shipmentId}</td><td>{vnd(row.expectedVnd)}</td>
                <td>{vnd(row.collectedVnd)}</td><td>{vnd(row.acceptedVnd)}</td><td>{outcomes[row.outcome]}</td></tr>)}</tbody>
            </table>
          </div>
        </article> : 'matchedCount' in summary && <article><h2>Tiến độ đối soát</h2>
          <p>{summary.matchedCount} trên {summary.lineCount} vận đơn đã khớp</p>
          <progress value={summary.matchedCount} max={summary.lineCount} aria-label="Vận đơn đã khớp" />
          <p>Kỳ đang mở. Số liệu có thể thay đổi trước khi chốt.</p></article>}
        <article><h2>{rows ? 'Cần kiểm tra trên trang này' : 'Đối soát COD'}</h2>
          {attention?.map(row => <p key={row.shipmentId}><b>{outcomes[row.outcome]}</b><br />{row.shipmentId}</p>)}
          {attention?.length === 0 && <p>Các vận đơn trên trang đều đã khớp.</p>}
          <Link to={'/finance/reconciliation?view=' + (rows ? 'history' : 'preview') + '&day=' + day}>Xem kỳ đối soát →</Link>
        </article>
      </div>
    </>}
  </section>;
}
