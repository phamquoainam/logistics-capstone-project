import { useCallback, useEffect, useRef, useState } from 'react';
import InternalShell from '../internal/InternalShell';
import { CustomerApiError } from './client';
import CashierJournal, { initial } from './CashierJournal';
import { matchesPage, scopeKey, type CashierScope, type JournalPage, type JournalQuery, type ShiftDesk } from './cashier-journal-data';
import { cashierSession } from './staff-client';
import type { JournalTarget } from './cashier-target';

type Session = ReturnType<typeof cashierSession>;
type Login = { email: string; password: string };
type Admission = { scope: CashierScope; first: JournalPage; expires: number };
type Status = 'loading' | 'guest' | 'denied' | 'unavailable' | 'expired' | 'logoutUnknown';

function exact(value: unknown, keys: string): value is Record<string, unknown> {
  const fields = keys.split(' ');
  return !!value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === fields.length && fields.every(k => Object.hasOwn(value, k));
}

function page(value: unknown, stationId: string): JournalPage {
  if (!exact(value, 'desk totals requests nextAfter') || !exact(value.desk, 'shift assignment start end')
      || !exact(value.desk.shift, 'id version') || !exact(value.desk.assignment, 'id version')
      || !exact(value.totals, 'collections pending discrepancies dueVnd declaredVnd pendingVnd countedVnd acceptedVnd shortageVnd excessVnd')
      || !Array.isArray(value.requests) || !value.requests.every(row =>
        exact(row, 'requestId recordedAt courierId collections dueVnd declaredVnd count')
        && (row.count === null || exact(row.count, 'receiptId recordedAt countedVnd acceptedVnd outstandingVnd excessVnd discrepancies'))))
    throw new CustomerApiError('RESPONSE_INVALID');
  // matchesPage validates values, monetary invariants, ordering and scope before display.
  return { ...value, desk: { ...value.desk, stationId } } as JournalPage;
}

async function open(session: Session, target: JournalTarget, credentials?: Login): Promise<Admission> {
  const auth = await session.start(credentials);
  const first = page(await session.read({ desk: null, ...initial }), target.stationId);
  const scope: CashierScope = { ...target, desk: first.desk, cashierId: auth.accountId, state: 'OPEN',
    canCount: false, environment: 'TEST', sessionVersion: crypto.randomUUID() };
  const expires = Math.min(auth.expires, Date.parse(first.desk.end));
  if (!matchesPage(scope, first, initial) || !(Date.now() < expires)) throw new CustomerApiError('RESPONSE_INVALID');
  return { scope, first, expires };
}

function reason(error: unknown) {
  if (error instanceof CustomerApiError && error.status === 401) return 'guest';
  if (error instanceof CustomerApiError && error.status === 403) return 'denied';
  return 'unavailable';
}

function binding({ shift, assignment, start, end }: ShiftDesk) {
  return { shift, assignment, start, end };
}

export default function CashierDeskPage({ target, loginForm }: {
  target: JournalTarget; loginForm: (login: (email: string, password: string) => Promise<void>) => React.ReactNode;
}) {
  const [session] = useState(() => cashierSession(target.stationId));
  const [state, setState] = useState<Status | Admission>('loading');
  const admission = typeof state === 'string' ? null : state;
  const generation = useRef(0);
  const invalidate = useCallback(() => { generation.current++; }, []);
  const hidden = useRef(0);
  const boot = useRef<Promise<Admission> | null>(null);

  useEffect(() => {
    let live = true;
    const visibleAt = hidden.current;
    boot.current ??= open(session, target);
    void boot.current.then(result => {
      if (live) setState(visibleAt === hidden.current && !document.hidden ? result : 'expired');
    }, error => { if (live) setState(reason(error)); })
      .finally(() => { boot.current = null; });
    return () => { live = false; invalidate(); };
  }, [session, target, invalidate]);

  useEffect(() => {
    // A refresh, login or retry can be in flight before the desk is mounted.
    function clear() {
      hidden.current++;
      setState(previous => typeof previous === 'string' ? previous : 'expired');
    }
    function check() {
      if (document.hidden) clear();
    }
    document.addEventListener('visibilitychange', check);
    window.addEventListener('pagehide', clear);
    return () => {
      document.removeEventListener('visibilitychange', check);
      window.removeEventListener('pagehide', clear);
    };
  }, []);

  useEffect(() => {
    if (!admission) return;
    const timeout = window.setTimeout(() => setState('expired'), Math.max(0, admission.expires - Date.now()));
    return () => clearTimeout(timeout);
  }, [admission]);

  async function start(credentials?: Login) {
    const id = ++generation.current;
    const visibleAt = hidden.current;
    if (!credentials) setState('loading');
    try {
      const result = await open(session, target, credentials);
      if (id === generation.current) setState(visibleAt === hidden.current && !document.hidden ? result : 'expired');
    } catch (error) {
      if (id !== generation.current) return;
      setState(reason(error));
      if (credentials && reason(error) === 'guest') throw error;
    }
  }

  async function list(query: JournalQuery) {
    if (!admission) throw new CustomerApiError('SESSION_INVALID');
    const id = generation.current;
    const visibleAt = hidden.current;
    try {
      const result = page(await session.read({ ...query, desk: binding(admission.scope.desk) }), target.stationId);
      if (id !== generation.current || hidden.current !== visibleAt || document.hidden
          || Date.now() >= admission.expires || !matchesPage(admission.scope, result, query))
        throw new CustomerApiError('RESPONSE_INVALID');
      return result;
    } catch (error) {
      if (id === generation.current && hidden.current === visibleAt) setState(reason(error));
      throw error;
    }
  }

  async function logout() {
    generation.current++;
    setState('loading');
    try { await session.logout(); setState('guest'); }
    catch { setState('logoutUnknown'); }
  }

  const canLogout = state !== 'loading' && state !== 'guest';
  return <InternalShell portal="finance" contextLabel="FINANCE" name="Thu ngân" path="/finance/cashier"
    environment={admission?.scope.environment} authenticated={!!admission} logoutLabel="Đăng xuất Finance"
    logout={canLogout ? () => void logout() : undefined}>
    {admission ? <CashierJournal key={scopeKey(admission.scope)} scope={admission.scope}
      source={{ readOnly: true, list, first: admission.first }} />
      : state === 'loading' ? <p role="status">Đang xác minh ca thu ngân…</p>
      : state === 'guest' ? loginForm((email, password) => start({ email, password }))
      : <section className="staff-auth-card">
        <h1>Sổ nộp COD</h1>
        <p role="alert">{state === 'denied' ? 'Bạn không có quyền xem sổ tại trạm này.'
          : state === 'logoutUnknown' ? 'Chưa xác nhận được đăng xuất. Hãy thử đăng xuất lại.'
          : state === 'expired' ? 'Cần kiểm tra lại phiên và ca trước khi xem tiếp.'
          : 'Chưa xác minh được ca đang mở. Kiểm tra lại phân công hoặc tải lại sổ.'}</p>
        {state !== 'logoutUnknown' && <button className="ap-secondary" onClick={() => void start()}>Kiểm tra lại ca</button>}
      </section>}
  </InternalShell>;
}
