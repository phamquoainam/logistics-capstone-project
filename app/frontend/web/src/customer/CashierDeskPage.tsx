import { useCallback, useEffect, useRef, useState } from 'react';
import InternalShell from '../internal/InternalShell';
import { CustomerApiError } from './client';
import CashierJournal, { initial } from './CashierJournal';
import { matchesPage, scopeKey, type CashierScope, type JournalPage, type JournalQuery, type ShiftDesk } from './cashier-journal-data';
import { countBody, countPreview, countReadback } from './cashier-count-http';
import type { CountOrder } from './cashier-count-data';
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

async function open(session: Session, target: JournalTarget, credentials?: Login, unresolved?: CountOrder | null): Promise<Admission> {
  const auth = await session.start(credentials);
  // After a visibility change resolve the original command before allowing a fresh sheet.
  if (unresolved && auth.accountId !== unresolved.desk.cashierId) throw new CustomerApiError('AUTHORITY_REQUIRED', 403);
  if (unresolved) {
    countReadback(unresolved, await session.receipt(unresolved.key, countBody(unresolved)));
  }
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
  const pending = useRef<CountOrder | null>(null);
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
      const result = await open(session, target, credentials, pending.current);
      if (id === generation.current && pending.current?.desk.cashierId === result.scope.cashierId)
        pending.current = null;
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

  function countSource(current: Admission) {
    if (import.meta.env.VITE_CASHIER_COUNT !== 'TEST') return undefined;
    const scope = current.scope, desk = scope.desk;
    const id = generation.current, visibleAt = hidden.current;
    const active = () => id === generation.current && visibleAt === hidden.current
      && !document.hidden && Date.now() < current.expires;
    async function preview(requestId: string) {
      if (!active() || pending.current) throw new CustomerApiError('SESSION_INVALID');
      const result = await session.preview({ requestId, shiftId: desk.shift.id, shiftVersion: desk.shift.version,
        shiftAssignmentId: desk.assignment.id, shiftAssignmentVersion: desk.assignment.version }).catch(error => {
          if (active() && error instanceof CustomerApiError && error.status === 401) setState('guest');
          if (error instanceof CustomerApiError && error.status === 403) return 'denied' as const;
          throw error;
        });
      if (result === 'denied') return 'denied' as const;
      if (!active()) throw new CustomerApiError('SESSION_INVALID');
      return countPreview(scope, requestId, result);
    }
    async function send(order: CountOrder, recover: boolean) {
      if (!active() || order.desk.cashierId !== scope.cashierId || order.desk.stationId !== desk.stationId)
        return 'expired' as const;
      if (!recover && !pending.current) pending.current = structuredClone(order);
      else if (!recover || pending.current?.key !== order.key) return 'unknown' as const;
      const original = pending.current;
      if (!original) return 'unknown' as const;
      const response = await (recover ? session.receipt : session.confirm)(original.key, countBody(original))
        .catch(error => {
          if (active() && error instanceof CustomerApiError && (error.status === 401 || error.status === 403))
            setState(reason(error));
          throw error;
        });
      const verified = countReadback(original, response);
      if (!active()) return 'unknown' as const;
      pending.current = null;
      return verified;
    }
    return { preview, actions: {
      confirm: (order: CountOrder) => send(order, false),
      recover: (order: CountOrder) => send(order, true),
    } };
  }

  async function logout() {
    generation.current++;
    setState('loading');
    try { await session.logout(); pending.current = null; setState('guest'); }
    catch { setState('logoutUnknown'); }
  }

  const canLogout = state !== 'loading' && state !== 'guest';
  return <InternalShell portal="finance" contextLabel="FINANCE" name="Thu ngân" path="/finance/cashier"
    environment={admission?.scope.environment} authenticated={!!admission} logoutLabel="Đăng xuất Finance"
    logout={canLogout ? () => void logout() : undefined}>
    {admission ? <CashierJournal key={scopeKey(admission.scope)} scope={admission.scope}
      source={{ readOnly: true, list, first: admission.first, reviewCount: countSource(admission) }} />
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
