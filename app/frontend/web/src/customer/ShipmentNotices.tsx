import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import { Link, NavLink, useLocation, useSearchParams } from 'react-router-dom';
import { customerClient, CustomerApiError } from './client';
import type { Subject } from './client';
import type { BusinessContext } from './business-data';
import { MAX_NOTICE_PAGE, type NoticePage, type ShipmentNotice } from './shipment-notices';
import { shipmentDate } from './shipment-management';
import './shipment-notices.css';

const titles = { HANDOVER: 'Đã ghi nhận bàn giao vận chuyển', RECEIVING: 'Đã ghi nhận tiếp nhận tại điểm đến', DELIVERY_COMPLETED: 'Đã xác nhận giao hàng thành công' };
// Only this module can publish an unread count decoded for the current workspace.
type BadgeState = { count?: string; unavailable?: boolean };
type CountListener = (scope: string, badge?: BadgeState) => void;
const countListeners = new Set<CountListener>();
function syncUnread(scope: string, badge?: BadgeState) {
  for (const update of countListeners) update(scope, badge);
}
const key = (subject: Subject, context?: BusinessContext) => [subject.accountId, subject.securityVersion, context?.organizationId ?? 'PERSONAL', context?.membershipId ?? '', context?.authorityVersion ?? ''].join(':');
const path = (context?: BusinessContext) => context ? '/merchant/' + context.organizationId : '/personal';
function message(error: unknown, operation: 'load' | 'mark') {
  if (error instanceof CustomerApiError && [401, 403, 404].includes(error.status ?? 0)) return 'Quyền truy cập thông báo đã thay đổi. Hãy kiểm tra phiên và không gian làm việc.';
  return operation === 'load'
    ? 'Chưa tải được thông báo vận đơn. Hãy chọn “Tải lại thông báo” để thử lại.'
    : 'Chưa rõ thao tác đánh dấu đã đọc có thành công hay không. Chọn “Tải lại thông báo” để kiểm tra.';
}
export function ShipmentNoticeEntry({ subject, context }: { subject: Subject; context?: BusinessContext }) {
  return <Entry key={key(subject, context)} scope={key(subject, context)} context={context} />;
}
function Entry({ scope, context }: { scope: string; context?: BusinessContext }) {
  const [value, setValue] = useState<BadgeState>();
  useEffect(() => {
    let active = true, revision = 0;
    async function load() {
      const current = ++revision;
      try {
        const capability = await customerClient.shipmentNoticeCapability(context);
        if (!active || current !== revision) return;
        if (capability === 'SOURCE_NOT_READY') { setValue({ unavailable: true }); return; }
        const count = await customerClient.shipmentNoticeUnread(context);
        if (active && current === revision) setValue({ count });
      } catch { if (active && current === revision) setValue({ unavailable: true }); }
    }
    const sync: CountListener = (workspace, badge) => {
      if (workspace !== scope) return;
      if (!badge) { setValue(undefined); void load(); return; }
      // A new inbox read invalidates the previous badge, including late header reads.
      revision++;
      setValue(badge);
    };
    countListeners.add(sync);
    void load();
    return () => { active = false; revision++; countListeners.delete(sync); };
  }, [context, scope]);
  const label = 'Thông báo vận đơn' + (value?.count !== undefined ? ', ' + BigInt(value.count).toLocaleString('vi-VN') + ' chưa đọc' : value?.unavailable ? ', nguồn chưa sẵn sàng' : ', đang kiểm tra');
  return <NavLink to={path(context) + '/notifications'} className="pw-icon-button sn-entry" aria-label={label} title={label}>
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9M10 21h4" /></svg>
    <span className="sn-entry-label">Thông báo</span>{value?.count !== undefined && BigInt(value.count) > 0n && <span className="sn-count" aria-hidden="true">{BigInt(value.count) > 99n ? '99+' : value.count}</span>}
  </NavLink>;
}
export function ShipmentNotificationCenter({ subject, context }: { subject: Subject; context?: BusinessContext }) {
  const scope = key(subject, context); return <Center key={scope} scope={scope} context={context} />;
}
type Result = { navigation: string; revision: number; data?: NoticePage; unread?: string; unavailable?: boolean; error?: string };
type PaginationDirection = 'previous' | 'next';
type FocusAfterRefresh = { noticeId: string } | { direction: PaginationDirection };
function Center({ scope, context }: { scope: string; context?: BusinessContext }) {
  // Selecting the bell on page one is a new navigation even when the URL is identical.
  const { key: navigation } = useLocation();
  const [params, setParams] = useSearchParams();
  const pages = params.getAll('page');
  const requested = pages.length === 1 && /^[1-9][0-9]*$/.test(pages[0]) ? Number(pages[0]) : 0;
  const page = requested <= MAX_NOTICE_PAGE ? requested : 0;
  const [revision, refresh] = useState(0), [result, setResult] = useState<Result>(), [busy, setBusy] = useState<string>();
  const generation = useRef(0);
  const focusAfterRefresh = useRef<FocusAfterRefresh>(null);
  const reloadButton = useRef<HTMLButtonElement>(null);
  const previousButton = useRef<HTMLButtonElement>(null);
  const nextButton = useRef<HTMLButtonElement>(null);
  const noticeLinkPrefix = useId();
  useEffect(() => {
    const current = ++generation.current;
    let pending = true;
    syncUnread(scope, {});
    async function load() {
      try {
        const capability = await customerClient.shipmentNoticeCapability(context);
        if (generation.current !== current) return;
        if (capability === 'SOURCE_NOT_READY') { setResult({ navigation, revision, unavailable: true }); syncUnread(scope); return; }
        const [data, unread] = await Promise.all([customerClient.shipmentNotices(context, page), customerClient.shipmentNoticeUnread(context)]);
        if (generation.current === current) {
          setResult({ navigation, revision, data, unread });
          syncUnread(scope, { count: unread });
        }
      } catch (error) { if (generation.current === current) { setResult({ navigation, revision, error: message(error, 'load') }); syncUnread(scope); } }
      finally { pending = false; }
    }
    void load();
    return () => {
      generation.current = current + 1;
      // Leaving during a pending check must not leave the persistent header loading forever.
      if (pending) syncUnread(scope, { unavailable: true });
    };
  }, [context, navigation, page, revision, scope]);
  async function mark(notice: ShipmentNotice, button: HTMLButtonElement) {
    if (busy) return;
    if (document.activeElement === button) focusAfterRefresh.current = { noticeId: notice.id };
    const current = generation.current;
    setBusy(notice.id);
    try {
      await customerClient.markShipmentNoticeRead(notice, context);
      if (generation.current === current) refresh(v => v + 1);
    } catch (error) {
      if (generation.current === current) setResult({ navigation, revision, error: message(error, 'mark') });
    } finally {
      // The bell can return to page one without unmounting this workspace.
      // Only the originating page may apply the result, but the write has ended.
      if (generation.current !== current) focusAfterRefresh.current = null;
      setBusy(undefined);
      // The header may outlive this page. Recheck only the matching workspace,
      // including when the server may have committed before a lost response.
      syncUnread(scope);
    }
  }
  const current = result?.navigation === navigation && result.revision === revision && (!result.data || result.data.page === page) ? result : undefined;
  function changePage(direction: PaginationDirection, button: HTMLButtonElement) {
    if (document.activeElement === button) focusAfterRefresh.current = { direction };
    const next = page + (direction === 'next' ? 1 : -1);
    setParams(next === 0 ? {} : { page: String(next) }, { replace: true });
  }
  useLayoutEffect(() => {
    const pending = focusAfterRefresh.current;
    if (!current || !pending || !!busy) return;
    focusAfterRefresh.current = null;
    // A navigation or another intentional focus move during the fetch takes precedence.
    if (document.activeElement !== document.body) return;
    let target: HTMLElement | null;
    if ('noticeId' in pending) {
      target = document.getElementById(noticeLinkPrefix + pending.noticeId);
    } else {
      const candidates = pending.direction === 'next'
        ? [nextButton.current, previousButton.current]
        : [previousButton.current, nextButton.current];
      target = candidates.find(button => button && !button.disabled) ?? null;
    }
    (target ?? reloadButton.current)?.focus();
  }, [busy, current, noticeLinkPrefix]);
  const pageStart = current?.data ? current.data.page * current.data.size : 0;
  return <section className="pw-panel sn-center"><div className="pw-page-heading"><div><h1 tabIndex={-1}>Thông báo vận đơn</h1><p>Cập nhật trong ứng dụng từ các mốc vận chuyển đã được xác minh.</p></div><button type="button" className="pw-secondary" ref={reloadButton} disabled={!!busy} onClick={() => { refresh(v => v + 1); syncUnread(scope); }}>Tải lại thông báo</button></div>
    {!current ? <p role="status">Đang kiểm tra nguồn và quyền nhận thông báo…</p> : current.unavailable ? <div role="status"><h2>Nguồn thông báo chưa sẵn sàng</h2><p>Chưa thể tải hộp thông báo từ nguồn vận chuyển hiện hành. Bạn có thể kiểm tra lại sau.</p></div> : current.error ? <p role="alert">{current.error}</p> : current.data && <>
      <div className="pc-row"><h2>Gần đây</h2><p className="sn-unread">Chưa đọc: <strong>{BigInt(current.unread!).toLocaleString('vi-VN')}</strong></p></div>
      {!current.data.items.length ? <p>Chưa có thông báo vận đơn được phép xem trên trang này.</p> : <ul className="sn-list">
        {current.data.items.map((notice, index) => {
          const ref = noticeLinkPrefix + index;
          const description = ref + '-position ' + ref + '-summary';
          return <li key={notice.id} className={notice.readAt ? '' : 'sn-unread-item'}>
            <span hidden id={ref + '-position'}>Thông báo {pageStart + index + 1}.</span>
            <div className="pc-notice-content" id={ref + '-summary'}>
              <h2>{titles[notice.type]}</h2>
              <p>Khả dụng trong ứng dụng từ <time dateTime={notice.publishedAt}>{shipmentDate(notice.publishedAt)}</time></p>
              <small className="sn-state">{notice.readAt ? 'Đã đọc' : 'Chưa đọc'}</small>
            </div>
            <div className="sn-actions">
              <Link id={noticeLinkPrefix + notice.id} aria-describedby={description} className="pw-secondary"
                to={path(context) + '/shipments/' + notice.shipmentId + '?tab=tracking'}>Xem hành trình</Link>
              <Link className="pw-text-link" aria-describedby={description}
                to={path(context) + '/shipments/' + notice.shipmentId + '?tab=support'}>Hỗ trợ vận đơn</Link>
              {!notice.readAt && <button type="button" className="pw-secondary" aria-describedby={description}
                disabled={!!busy && busy !== notice.id} aria-disabled={busy === notice.id}
                onClick={event => { void mark(notice, event.currentTarget); }}>
                {busy === notice.id ? 'Đang xác nhận…' : 'Đánh dấu đã đọc'}
              </button>}
            </div>
          </li>;
        })}
      </ul>}
      <nav className="sn-pagination" aria-label="Phân trang thông báo"><button type="button" className="pw-secondary" ref={previousButton} disabled={!!busy || page === 0} onClick={event => changePage('previous', event.currentTarget)}>Trang trước</button><span>Trang {page + 1}</span><button type="button" className="pw-secondary" ref={nextButton} disabled={!!busy || !current.data.hasNext || page >= MAX_NOTICE_PAGE} onClick={event => changePage('next', event.currentTarget)}>Trang tiếp</button></nav>
    </>}
  </section>;
}
