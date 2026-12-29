import { useEffect, useRef, useState } from 'react';
import { adminSession, AdminSessionError } from './session';
import { identityUuid } from './identity-data';
import { networkProblem, parseCoveragePage, parseCoverageRevision } from './network-data';
import type { CoveragePage, CoverageRevision, NetworkWrite } from './network-data';
import PublicNetworkLookup from '../customer/PublicNetworkLookup';

const localTime = (value: number) => new Date(value - new Date(value).getTimezoneOffset() * 60000).toISOString().slice(0, 19);
const dateText = (value: string) => new Date(value).toLocaleString('vi-VN');
export default function NetworkCoverage({ writable, locked, revision, lastTarget, send }: { writable: boolean; locked: boolean; revision: number; lastTarget?: string; send: (command: NetworkWrite) => void }) {
  const publication = useRef<HTMLDialogElement>(null);
  const [page, setPage] = useState<CoveragePage>(), [selected, setSelected] = useState<CoverageRevision>(), [error, setError] = useState(''), [loading, setLoading] = useState(false), [reload, setReload] = useState(0);
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]), [index, setIndex] = useState(0), [creating, setCreating] = useState(false), [publishing, setPublishing] = useState(false);
  useEffect(() => {
    const dialog = publication.current;
    if (!publishing || !dialog) return;
    dialog.showModal();
    return () => dialog.close();
  }, [publishing]);
  const [dataset, setDataset] = useState(''), [service, setService] = useState('ROAD_STANDARD'), [from, setFrom] = useState(''), [to, setTo] = useState(''), [origin, setOrigin] = useState(''), [destination, setDestination] = useState(''), [link, setLink] = useState('');
  const [effectiveFrom, setEffectiveFrom] = useState(() => localTime(Date.now() + 3600000)), [effectiveTo, setEffectiveTo] = useState(''), [reason, setReason] = useState(''), [confirmed, setConfirmed] = useState(false);
  const lifetime = useRef({ active: true }), generation = useRef(0), after = cursors[index], disabled = locked || loading;
  useEffect(() => { const owner = { active: true };lifetime.current = owner;return () => { owner.active = false; }; }, []);
  useEffect(() => {
    let active = true;const epoch = ++generation.current;setLoading(true);setPage(undefined);setSelected(undefined);setError('');setCreating(false);setPublishing(false);setReason('');setConfirmed(false);
    void (async () => {
      try { const value = await adminSession.coverageRead('list', value => parseCoveragePage(value, after), { ...(after ? { after } : {}) });if (!active || epoch !== generation.current) return;setPage(value);
        if (lastTarget) { const detail = await adminSession.coverageRead('detail', value => parseCoverageRevision(value, lastTarget), { target: lastTarget });if (active && epoch === generation.current) setSelected(detail); }
      } catch (failure) { if (active && epoch === generation.current) { setError(failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE');setPage(undefined);setSelected(undefined); } }
      finally { if (active && epoch === generation.current) setLoading(false); }
    })();return () => { active = false; };
  }, [after, revision, lastTarget, reload]);
  async function detail(id: string) {
    const owner = lifetime.current, epoch = ++generation.current;setLoading(true);setSelected(undefined);setError('');setCreating(false);setPublishing(false);setReason('');setConfirmed(false);
    try { const value = await adminSession.coverageRead('detail', value => parseCoverageRevision(value, id), { target: id });if (owner.active && epoch === generation.current) setSelected(value); }
    catch (failure) { if (owner.active && epoch === generation.current) { setError(failure instanceof AdminSessionError ? failure.code : 'SERVICE_UNAVAILABLE');setPage(undefined); } }
    finally { if (owner.active && epoch === generation.current) setLoading(false); }
  }
  function first() { setCursors([undefined]);setIndex(0);setReload(value => value + 1); }
  function create() {
    try {
      if (!identityUuid(origin) || !identityUuid(destination) || !identityUuid(link) || origin === destination || from === to || !reason.trim()) throw new Error();
      const start = new Date(effectiveFrom).toISOString(), end = effectiveTo ? new Date(effectiveTo).toISOString() : null;if (Date.parse(start) <= Date.now() || end && Date.parse(end) <= Date.parse(start)) throw new Error();
      send({ kind: 'coverage', key: crypto.randomUUID(), body: { datasetVersion: dataset, serviceCode: service, fromAreaCode: from, toAreaCode: to, originSiteId: origin, destinationSiteId: destination, linkId: link, effectiveFrom: start, effectiveTo: end, reason } });
    } catch { setError('VALIDATION_FAILED'); }
  }
  return <section aria-label="Cấu hình vùng phục vụ"><h3>Vùng phục vụ theo tuyến</h3><p>Bản nháp chưa công khai. Khi công bố, hệ thống kiểm tra lại địa điểm, liên kết và khoảng hiệu lực; lịch sử đơn hàng được giữ nguyên.</p>
    <button className="ap-secondary" disabled={disabled} onClick={first}>Làm mới vùng phục vụ</button>{writable && page && !creating && !publishing && <button className="ap-primary" disabled={disabled} onClick={() => { setCreating(true);setSelected(undefined);setReason('');setConfirmed(false);setDataset('');setFrom('');setTo('');setOrigin('');setDestination('');setLink('');setEffectiveFrom(localTime(Date.now() + 3600000));setEffectiveTo(''); }}>Tạo bản nháp vùng phục vụ</button>}
    {error && <p role="alert" data-error-code={error}>{networkProblem(error)}</p>}{loading && <p role="status">Đang tải vùng phục vụ…</p>}
    {page && <><div className="ap-table-scroll"><table data-records=""><thead><tr><th>Tuyến</th><th>Dịch vụ / Danh mục</th><th>Trạng thái</th><th>Hiệu lực từ</th><th>Phiên bản</th><th>Chi tiết</th></tr></thead><tbody>{page.items.map(item => <tr key={item.id}><td data-label="Tuyến">{item.configuration.fromAreaCode} → {item.configuration.toAreaCode}</td><td data-label="Dịch vụ / Danh mục">{item.configuration.serviceCode}<br />{item.configuration.datasetVersion}</td><td data-label="Trạng thái">{item.state === 'DRAFT' ? 'Bản nháp' : 'Đã công bố'}</td><td data-label="Hiệu lực từ">{dateText(item.configuration.effectiveFrom)}</td><td data-label="Phiên bản">{item.version}</td><td data-label="Chi tiết"><button className="ap-secondary" disabled={disabled} onClick={() => { void detail(item.id); }}>Xem vùng {item.id}</button></td></tr>)}</tbody></table></div>{!page.items.length && <p>Chưa có cấu hình vùng phục vụ.</p>}<nav aria-label="Phân trang vùng phục vụ"><button className="ap-secondary" disabled={disabled || index === 0} onClick={() => setIndex(value => value - 1)}>Trang vùng trước</button><button className="ap-secondary" disabled={disabled || !page.nextCursor} onClick={() => { setCursors(values => [...values.slice(0, index + 1), page.nextCursor!]);setIndex(value => value + 1); }}>Trang vùng sau</button></nav></>}
    {selected && <section aria-label="Chi tiết vùng phục vụ"><h4>{selected.configuration.fromAreaCode} → {selected.configuration.toAreaCode} · {selected.state === 'DRAFT' ? 'Bản nháp' : 'Đã công bố'}</h4><p>Mã cấu hình: {selected.id} · Phiên bản {selected.version}</p><p>{selected.configuration.serviceCode} · {selected.configuration.datasetVersion}</p><p>Địa điểm đi: {selected.configuration.originSiteId}<br />Địa điểm đến: {selected.configuration.destinationSiteId}<br />Liên kết: {selected.configuration.linkId}</p><p>Hiệu lực: {dateText(selected.configuration.effectiveFrom)} → {selected.configuration.effectiveTo ? dateText(selected.configuration.effectiveTo) : 'Không ấn định kết thúc'}</p>{writable && selected.state === 'DRAFT' && !publishing && <button className="ap-primary" disabled={disabled} onClick={() => { setPublishing(true);setReason('');setConfirmed(false); }}>Công bố vùng phục vụ</button>}</section>}
    {creating && writable && <form aria-label="Tạo bản nháp vùng phục vụ" onSubmit={event => { event.preventDefault();create(); }}><fieldset disabled={disabled}><label>Phiên bản danh mục vùng<input required maxLength={64} value={dataset} onChange={event => setDataset(event.target.value)} /></label><label>Dịch vụ vùng phục vụ<input required maxLength={32} value={service} onChange={event => setService(event.target.value)} /></label><label>Vùng đi<input required pattern="[A-Z0-9][A-Z0-9-]{0,31}" maxLength={32} value={from} onChange={event => setFrom(event.target.value)} /></label><label>Vùng đến<input required pattern="[A-Z0-9][A-Z0-9-]{0,31}" maxLength={32} value={to} onChange={event => setTo(event.target.value)} /></label><label>Địa điểm đi<input required value={origin} onChange={event => setOrigin(event.target.value)} /></label><label>Địa điểm đến<input required value={destination} onChange={event => setDestination(event.target.value)} /></label><label>Mã liên kết<input required value={link} onChange={event => setLink(event.target.value)} /></label><label>Vùng phục vụ hiệu lực từ<input required type="datetime-local" step="1" value={effectiveFrom} onChange={event => setEffectiveFrom(event.target.value)} /></label><label>Vùng phục vụ hiệu lực đến<input type="datetime-local" step="1" value={effectiveTo} onChange={event => setEffectiveTo(event.target.value)} /></label><label>Lý do tạo vùng phục vụ<textarea required maxLength={500} value={reason} onChange={event => setReason(event.target.value)} /></label></fieldset><button className="ap-primary" disabled={disabled}>Lưu bản nháp vùng phục vụ</button><button type="button" className="ap-secondary" disabled={disabled} onClick={() => setCreating(false)}>Hủy bản nháp đang nhập</button></form>}
    {publishing && selected && writable && <dialog className="ap-coverage-publish" ref={publication} aria-labelledby="publish-title" onCancel={() => setPublishing(false)}>
      <h2 id="publish-title">Công bố vùng phục vụ?</h2>
      <dl>
        <div><dt>Tuyến</dt><dd>{selected.configuration.fromAreaCode} → {selected.configuration.toAreaCode}</dd></div>
        <div><dt>Dịch vụ</dt><dd>{selected.configuration.serviceCode}</dd></div>
        <div><dt>Phiên bản</dt><dd>{selected.version}</dd></div>
      </dl>
      <form aria-label="Xác nhận công bố vùng phục vụ" onSubmit={event => { event.preventDefault();if (confirmed && reason.trim() && !disabled) { setPublishing(false); send({ kind: 'coverage', key: crypto.randomUUID(), target: selected.id, version: selected.version, body: { reason } }); } }}><fieldset disabled={disabled}><label>Lý do công bố<textarea required maxLength={500} value={reason} onChange={event => setReason(event.target.value)} /></label><label><input required type="checkbox" checked={confirmed} onChange={event => setConfirmed(event.target.checked)} />Tôi đã kiểm tra tuyến và hiệu lực; cấu hình công bố sẽ được dùng để tra cứu phục vụ.</label></fieldset><footer><button type="button" className="ap-secondary" disabled={disabled} onClick={() => setPublishing(false)}>Hủy công bố</button><button className="ap-primary" disabled={disabled || !confirmed || !reason.trim()}>Xác nhận công bố</button></footer></form>
    </dialog>}
    <aside className="ap-pricing-link">
      <div><h4>Bảng giá theo tuyến</h4><p>Chỉnh sửa và công bố giá cần phiên Pricing riêng với quyền trên tuyến tương ứng.</p></div>
      <a href="/finance/pricing" target="_blank" rel="noopener noreferrer" className="ap-secondary">Mở Pricing ở thẻ mới</a>
    </aside>
    <PublicNetworkLookup />
  </section>;
}
