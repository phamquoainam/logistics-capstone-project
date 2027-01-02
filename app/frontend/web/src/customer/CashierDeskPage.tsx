import { useCallback, useEffect, useRef, useState } from 'react';
import InternalShell from '../internal/InternalShell';
import { CustomerApiError } from './client';
import CashierJournal, { initial } from './CashierJournal';
import CashierOpening, { type Opening } from './CashierOpening';
import { financeUuid } from './finance-charges-data';
import type { Holder } from './CashierCountSheet';
import { deskKey, validCountTime, type JournalTotals, matchesPage, usableScope, withinDesk, scopeKey, type CashierScope, type JournalPage, type JournalQuery, type JournalRequest, type ShiftDesk } from './cashier-journal-data';
import { countBody, countPreview, countReadback } from './cashier-count-http';
import { pendingLines, type Closing } from './CashierClosing';
import type { CountOrder } from './cashier-count-data';
import { cashierSession } from './staff-client';
import type { JournalTarget } from './cashier-target';

type Session = ReturnType<typeof cashierSession>;
type Login = { email: string; password: string };
type PendingCount = { order: CountOrder; shift: ShiftDesk; requestedAt: string };
type PendingHolder = {
  scope: CashierScope; key: string; requestedAt: string;
  body: { shiftId: string; shiftVersion: number; shiftAssignmentId: string; shiftAssignmentVersion: number;
    requestId: string; collectionId: string; holder: Holder };
};
type PendingOpening = { scope: CashierScope; key: string };
type PendingClosing = { key: string; scope: CashierScope; body: { desk: ReturnType<typeof binding>; fingerprint: string; confirmed: boolean } };
type Admission = { scope: CashierScope; expires: number; closeKey?: string } & (
  { first: JournalPage } | { first: null; opening: PendingOpening } | { first: null; closed: true }
);
type CountReceipt = { receiptId: string; expires: number };
type Status = 'offline' | 'loading' | 'guest' | 'denied' | 'unavailable' | 'expired' | 'logoutUnknown';

function exact(value: unknown, keys: string): value is Record<string, unknown> {
  const fields = keys.split(' ');
  return !!value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === fields.length && fields.every(k => Object.hasOwn(value, k));
}

const totalKeys = 'collections pending discrepancies dueVnd declaredVnd pendingVnd countedVnd acceptedVnd shortageVnd excessVnd';

function sameDesk(value: unknown, expected: ShiftDesk) {
  return exact(value, 'shift assignment start end') && exact(value.shift, 'id version')
    && exact(value.assignment, 'id version')
    && deskKey({ ...value, stationId: expected.stationId } as ShiftDesk) === deskKey(expected);
}

function closingDesk(scope: CashierScope, value: unknown) {
  const version = scope.desk.shift.version + 1;
  const desk = { ...scope.desk, shift: { ...scope.desk.shift, version } };
  if (!Number.isSafeInteger(version) || !sameDesk(value, desk)) throw new CustomerApiError('RESPONSE_INVALID');
  return desk;
}

function page(value: unknown, stationId: string): JournalPage {
  if (!exact(value, 'desk totals requests nextAfter') || !exact(value.desk, 'shift assignment start end')
      || !exact(value.desk.shift, 'id version') || !exact(value.desk.assignment, 'id version')
      || !exact(value.totals, totalKeys)
      || !Array.isArray(value.requests) || !value.requests.every(row =>
        exact(row, 'requestId recordedAt courierId collections dueVnd declaredVnd count')
        && (row.count === null || exact(row.count, 'receiptId recordedAt countedVnd acceptedVnd outstandingVnd excessVnd discrepancies'))))
    throw new CustomerApiError('RESPONSE_INVALID');
  // matchesPage validates values, monetary invariants, ordering and scope before display.
  return { ...value, desk: { ...value.desk, stationId } } as JournalPage;
}

function openingBody({ scope: { desk } }: PendingOpening) {
  return { shiftId: desk.shift.id, shiftVersion: desk.shift.version, shiftAssignmentId: desk.assignment.id,
    shiftAssignmentVersion: desk.assignment.version, confirmed: true };
}

function verifyOpening({ scope, key }: PendingOpening, value: unknown) {
  const { shift, assignment } = scope.desk;
  if (!exact(value, 'shift assignment recordedAt') || !exact(value.shift, 'id version')
      || !exact(value.assignment, 'id version') || value.shift.id !== shift.id
      || value.shift.version !== shift.version + 1 || value.assignment.id !== assignment.id
      || value.assignment.version !== assignment.version || typeof value.recordedAt !== 'string'
      || !withinDesk(scope.desk, value.recordedAt)) throw new CustomerApiError('RESPONSE_INVALID');
  return { originalKey: key, cashierId: scope.cashierId, recordedAt: value.recordedAt,
    desk: { ...scope.desk, shift: { id: shift.id, version: shift.version + 1 } } };
}

async function holderReceipt(session: Session, command: PendingHolder, recover: boolean) {
  const { scope, key, body, requestedAt } = command;
  const value = await (recover ? session.holderReceipt : session.stateHolder)(key, body);
  if (!exact(value, 'holder receiptId recordedAt') || value.holder !== body.holder
      || typeof value.receiptId !== 'string' || !financeUuid(value.receiptId)
      || typeof value.recordedAt !== 'string' || !validCountTime(scope.desk, requestedAt, value.recordedAt))
    throw new CustomerApiError('RESPONSE_INVALID');
  return { receiptId: value.receiptId, recordedAt: value.recordedAt };
}

async function open(session: Session, target: JournalTarget, credentials?: Login, unresolved?: PendingCount | null,
    opening?: PendingOpening | null, closing?: PendingClosing | null, holding?: PendingHolder | null): Promise<Admission> {
  const auth = await session.start(credentials);
  if (holding) {
    if (auth.accountId !== holding.scope.cashierId || target.stationId !== holding.scope.desk.stationId)
      throw new CustomerApiError('AUTHORITY_REQUIRED', 403);
    await holderReceipt(session, holding, true);
  }
  if (closing) {
    if (auth.accountId !== closing.scope.cashierId || target.stationId !== closing.scope.desk.stationId)
      throw new CustomerApiError('AUTHORITY_REQUIRED', 403);
    const desk = closingDesk(closing.scope, await session.closingReceipt(closing.key, closing.body));
    return { first: null, closed: true, expires: auth.expires,
      scope: { ...closing.scope, state: 'CLOSED', desk, sessionVersion: crypto.randomUUID() } };
  }
  // After a visibility change resolve the original command before allowing a fresh sheet.
  if (unresolved) {
    const { order, shift, requestedAt } = unresolved;
    if (auth.accountId !== order.desk.cashierId || target.stationId !== shift.stationId)
      throw new CustomerApiError('AUTHORITY_REQUIRED', 403);
    countReadback(order, shift, requestedAt, await session.receipt(order.key, countBody(order)));
  }
  if (opening) {
    if (auth.accountId !== opening.scope.cashierId || target.stationId !== opening.scope.desk.stationId)
      throw new CustomerApiError('AUTHORITY_REQUIRED', 403);
    verifyOpening(opening, await session.openingReceipt(opening.key, openingBody(opening)));
  }
  // Reading an open journal must still work for a Cashier with read-only access.
  let first: JournalPage;
  try {
    first = page(await session.read({ desk: null, ...initial }), target.stationId);
  } catch (error) {
    if (opening || unresolved || import.meta.env.VITE_CASHIER_OPENING !== 'TEST'
        || !(error instanceof CustomerApiError) || error.status !== 503) throw error;
    const value = await session.assigned();
    if (!exact(value, 'shift assignment start end open') || value.open !== false
        || !exact(value.shift, 'id version') || !exact(value.assignment, 'id version'))
      throw new CustomerApiError('RESPONSE_INVALID');
    const desk = { stationId: target.stationId, shift: value.shift, assignment: value.assignment,
      start: value.start, end: value.end } as ShiftDesk;
    const scope: CashierScope = { ...target, desk, cashierId: auth.accountId, state: 'ASSIGNED',
      canCount: false, environment: 'TEST', sessionVersion: crypto.randomUUID() };
    const expires = Math.min(auth.expires, Date.parse(desk.end));
    if (!usableScope(scope) || !(Date.now() < expires)) throw new CustomerApiError('RESPONSE_INVALID');
    return { scope, expires, first: null, opening: { scope, key: crypto.randomUUID() } };
  }
  const scope: CashierScope = { ...target, desk: first.desk, cashierId: auth.accountId, state: 'OPEN',
    canCount: false, environment: 'TEST', sessionVersion: crypto.randomUUID() };
  const expires = Math.min(auth.expires, Date.parse(first.desk.end));
  if (!matchesPage(scope, first, initial) || !(Date.now() < expires)) throw new CustomerApiError('RESPONSE_INVALID');
  return { scope, first, expires, closeKey: import.meta.env.VITE_CASHIER_CLOSING === 'TEST' ? crypto.randomUUID() : undefined };
}

function reason(error: unknown) {
  if (error instanceof CustomerApiError && error.status === 401) return 'guest';
  if (error instanceof CustomerApiError && error.status === 403) return 'denied';
  if (error instanceof CustomerApiError && ['NETWORK_UNAVAILABLE', 'OUTCOME_UNKNOWN'].includes(error.code)) return 'offline';
  return 'unavailable';
}

function binding({ shift, assignment, start, end }: ShiftDesk) {
  return { shift, assignment, start, end };
}

export default function CashierDeskPage({ target, loginForm }: {
  target: JournalTarget; loginForm: (login: (email: string, password: string) => Promise<void>) => React.ReactNode;
}) {
  const [session] = useState(() => cashierSession(target.stationId));
  const [state, setState] = useState<Status | Admission | CountReceipt>('loading');
  const admission = typeof state !== 'string' && 'scope' in state ? state : null;
  const receipt = typeof state !== 'string' && 'receiptId' in state ? state : null;
  const generation = useRef(0);
  const invalidate = useCallback(() => { generation.current++; }, []);
  const hidden = useRef(0);
  const pending = useRef<PendingCount | null>(null);
  const lastCount = useRef<PendingCount | null>(null);
  const holding = useRef<PendingHolder | null>(null);
  const opening = useRef<PendingOpening | null>(null);
  const closing = useRef<PendingClosing | null>(null);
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
    if (typeof state === 'string') return;
    const timeout = window.setTimeout(() => setState('expired'), Math.max(0, state.expires - Date.now()));
    return () => clearTimeout(timeout);
  }, [state]);

  async function lookupCount() {
    const command = pending.current ?? lastCount.current;
    if (!command || document.hidden) return;
    const id = ++generation.current, visibleAt = hidden.current;
    setState('loading');
    try {
      const auth = await session.start();
      const { order, shift, requestedAt } = command;
      if (auth.accountId !== order.desk.cashierId || target.stationId !== shift.stationId)
        throw new CustomerApiError('AUTHORITY_REQUIRED', 403);
      if (id !== generation.current || visibleAt !== hidden.current || document.hidden) throw new Error();
      const result = countReadback(order, shift, requestedAt, await session.receipt(order.key, countBody(order)));
      if (id !== generation.current) return;
      if (visibleAt !== hidden.current || document.hidden || Date.now() >= auth.expires) return setState('expired');
      lastCount.current = command;
      pending.current = null;
      setState({ receiptId: result.receiptId, expires: auth.expires });
    } catch (error) {
      if (id === generation.current) setState(reason(error));
    }
  }

  async function start(credentials?: Login) {
    const id = ++generation.current;
    const visibleAt = hidden.current;
    if (!credentials) setState('loading');
    try {
      const result = await open(session, target, credentials, pending.current, opening.current, closing.current, holding.current);
      if (id === generation.current && holding.current?.scope.cashierId === result.scope.cashierId)
        holding.current = null;
      if (id === generation.current && opening.current?.scope.cashierId === result.scope.cashierId)
        opening.current = null;
      if (id === generation.current && pending.current?.order.desk.cashierId === result.scope.cashierId) {
        lastCount.current = pending.current;
        pending.current = null;
      }
      if (id === generation.current && lastCount.current?.order.desk.cashierId !== result.scope.cashierId) lastCount.current = null;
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

  function openingSource(command: PendingOpening, expires: number): Opening {
    const id = generation.current, visibleAt = hidden.current;
    const active = () => generation.current === id && visibleAt === hidden.current && !document.hidden && Date.now() < expires;
    async function submit(recover: boolean) {
      if (!active()) return 'expired' as const;
      if (!recover && !opening.current) opening.current = command;
      else if (!recover || opening.current !== command) return 'unknown' as const;
      try {
        const data = await (recover ? session.openingReceipt : session.openShift)(command.key, openingBody(command));
        const result = verifyOpening(command, data);
        if (!active()) return 'expired' as const;
        opening.current = null;
        return result;
      } catch (error) {
        if (active() && error instanceof CustomerApiError && (error.status === 401 || error.status === 403))
          setState(reason(error));
        throw error;
      }
    }
    return { mode: 'ready', scope: command.scope, originalKey: command.key,
      open: () => submit(false), recover: () => submit(true), refresh: async () => { if (active()) await start(); } };
  }

  function closingSource(current: Admission): Closing | undefined {
    if (import.meta.env.VITE_CASHIER_CLOSING !== 'TEST' || current.scope.state !== 'OPEN') return;
    const { scope } = current;
    const originalKey = current.closeKey;
    if (!originalKey) return;
    const id = generation.current, visibleAt = hidden.current;
    const active = () => id === generation.current && visibleAt === hidden.current
      && !document.hidden && Date.now() < current.expires;
    async function send(kind: 'confirm' | 'receipt', attempt: PendingClosing) {
      if (!active() || closing.current !== attempt || attempt.key !== originalKey) return 'expired' as const;
      try {
        const read = kind === 'confirm' ? session.confirmClosing : session.closingReceipt;
        const desk = closingDesk(scope, await read(attempt.key, attempt.body));
        if (!active()) return 'expired' as const;
        return { originalKey: attempt.key, cashierId: scope.cashierId, desk };
      } catch (error) {
        return reason(error) === 'denied' ? 'denied' as const : 'unknown' as const;
      }
    }
    return {
      mode: 'ready', scope, originalKey,
      review: async () => {
        if (!active() || pending.current || holding.current || opening.current || closing.current) return 'expired';
        const desk = binding(scope.desk);
        try {
          const result = await session.reviewClosing({ desk });
          if (!active()) return 'expired';
          const detailed = import.meta.env.VITE_CASHIER_HOLDER === 'TEST'
            && exact(result, 'desk totals fingerprint pending');
          const lines = detailed ? pendingLines(result.pending) : [];
          if (!lines || (!detailed && !exact(result, 'desk totals fingerprint')) || !sameDesk(result.desk, scope.desk)
              || !exact(result.totals, totalKeys) || result.totals.pending !== lines.length
              || typeof result.fingerprint !== 'string' || !/^[0-9a-f]{64}$/.test(result.fingerprint))
            return 'unavailable';
          const body = { desk, confirmed: true, fingerprint: result.fingerprint };
          return { scope, originalKey, totals: result.totals as JournalTotals, pending: lines,
            close: async () => {
              if (!active() || pending.current || holding.current || opening.current || closing.current) return 'expired' as const;
              closing.current = { key: originalKey, body, scope };
              return send('confirm', closing.current);
            } };
        } catch (error) {
          return reason(error) === 'denied' ? 'denied' : 'unavailable';
        }
      },
      recover: () => closing.current ? send('receipt', closing.current) : Promise.resolve('unknown' as const),
      refresh: () => start(),
      receiptOnly: true,
    };
  }

  function countSource(current: Admission) {
    if (import.meta.env.VITE_CASHIER_COUNT !== 'TEST') return undefined;
    const scope = current.scope, desk = scope.desk;
    const id = generation.current, visibleAt = hidden.current;
    const active = () => id === generation.current && visibleAt === hidden.current
      && !document.hidden && Date.now() < current.expires;
    async function preview(requestId: string) {
      if (!active() || pending.current || holding.current) throw new CustomerApiError('SESSION_INVALID');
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
    async function send(request: JournalRequest, order: CountOrder, recover: boolean) {
      if (!active() || holding.current || order.desk.cashierId !== scope.cashierId || order.desk.stationId !== desk.stationId)
        return 'expired' as const;
      if (request.requestId !== order.desk.requestId || request.courierId !== order.desk.courierId)
        return 'denied' as const;
      if (!recover && !pending.current)
        pending.current = structuredClone({ order, shift: desk, requestedAt: request.recordedAt });
      else if (!recover || pending.current?.order.key !== order.key) return 'unknown' as const;
      const { order: original, shift, requestedAt } = pending.current;
      const response = await (recover ? session.receipt : session.confirm)(original.key, countBody(original))
        .catch(error => {
          if (active() && error instanceof CustomerApiError && (error.status === 401 || error.status === 403))
            setState(reason(error));
          throw error;
        });
      const verified = countReadback(original, shift, requestedAt, response);
      if (!active()) return 'unknown' as const;
      lastCount.current = pending.current;
      pending.current = null;
      return verified;
    }
    async function attest(request: JournalRequest, collectionId: string, holder: Holder, recover: boolean) {
      if (!active() || pending.current || closing.current || opening.current) return 'expired' as const;
      if (!recover && !holding.current) {
        holding.current = { scope, key: crypto.randomUUID(), requestedAt: request.recordedAt, body: {
          shiftId: desk.shift.id, shiftVersion: desk.shift.version, shiftAssignmentId: desk.assignment.id,
          shiftAssignmentVersion: desk.assignment.version, requestId: request.requestId, collectionId, holder,
        } };
      } else if (!recover || !holding.current || holding.current.body.collectionId !== collectionId
          || holding.current.body.requestId !== request.requestId || holding.current.body.holder !== holder
          || scopeKey(holding.current.scope) !== scopeKey(scope)) return 'unknown' as const;
      const command = holding.current;
      try {
        const result = await holderReceipt(session, command, recover);
        if (!active() || command !== holding.current) return 'unknown' as const;
        holding.current = null;
        return result;
      } catch (error) {
        if (active() && error instanceof CustomerApiError) {
          if (error.status === 401 || error.status === 403) setState(reason(error));
          if (!recover && error.status === 409 && command === holding.current) {
            holding.current = null;
            return 'conflict' as const;
          }
        }
        return 'unknown' as const;
      }
    }
    return { preview, actions: (request: JournalRequest) => ({
      attest: import.meta.env.VITE_CASHIER_HOLDER === 'TEST'
        ? (collectionId: string, holder: Holder, recover: boolean) => attest(request, collectionId, holder, recover)
        : undefined,
      confirm: (order: CountOrder) => send(request, order, false),
      recover: (order: CountOrder) => send(request, order, true),
    }) };
  }

  async function logout() {
    generation.current++;
    setState('loading');
    lastCount.current = null;
    try { await session.logout(); holding.current = null; pending.current = null; opening.current = null; closing.current = null; setState('guest'); }
    catch { setState('logoutUnknown'); }
  }

  const canLogout = state !== 'loading' && state !== 'guest';
  const lookup = pending.current || lastCount.current
    ? <button className="ap-secondary" onClick={() => void lookupCount()}>Tra biên nhận kiểm đếm gần nhất</button>
    : null;
  return <InternalShell portal="finance" contextLabel="FINANCE" name="Thu ngân" path="/finance/cashier"
    environment={admission?.scope.environment} authenticated={!!admission || !!receipt} logoutLabel="Đăng xuất Finance"
    logout={canLogout ? () => void logout() : undefined}>
    {receipt ? <section className="cc-desk" aria-label="Biên nhận kiểm đếm">
      <h1>Biên nhận kiểm đếm</h1>
      <p role="status">Đã xác minh biên nhận gốc tại {target.stationName}</p>
      <code>{receipt.receiptId}</code>
      <button className="ap-secondary" onClick={() => void start()}>Kiểm tra lại ca</button>
    </section> : admission && 'closed' in admission ? <section className="cc-desk" aria-label="Biên nhận đóng ca">
      <header><div><p className="cc-context">{target.stationName} · Thu ngân</p><h1>Đã đóng ca</h1></div></header>
      <p>Mã ca <strong>{admission.scope.desk.shift.id}</strong> · Phiên bản {admission.scope.desk.shift.version}</p>
      {lookup}
      <button className="ap-secondary" onClick={() => { closing.current = null; void start(); }}>Kiểm tra ca hiện tại</button>
    </section>
      : admission?.first === null ? <CashierOpening key={scopeKey(admission.scope)} scope={admission.scope}
      command={openingSource(admission.opening, admission.expires)} />
      : admission ? <CashierJournal key={scopeKey(admission.scope)} scope={admission.scope}
      source={{ readOnly: true, list, first: admission.first, reviewCount: countSource(admission), reviewClosing: closingSource(admission),
        correction: import.meta.env.VITE_CASHIER_CORRECTIONS === 'TEST' && window.location.protocol === 'https:'
          ? { session, expire: () => setState('expired') } : undefined }} />
      : state === 'loading' ? <p role="status">Đang xác minh ca thu ngân…</p>
      : state === 'guest' ? loginForm((email, password) => start({ email, password }))
      : <section className="staff-auth-card">
        <h1>Sổ nộp COD</h1>
        <p role="alert">{state === 'denied' ? 'Bạn không có quyền xem sổ tại trạm này.'
          : state === 'logoutUnknown' ? 'Chưa xác nhận được đăng xuất. Hãy thử đăng xuất lại.'
          : state === 'expired' ? 'Cần kiểm tra lại phiên và ca trước khi xem tiếp.'
          : state === 'offline' ? 'Chưa nhận được phản hồi. Kiểm tra kết nối rồi thử lại.'
          : 'Chưa xác minh được ca đang mở. Kiểm tra lại phân công hoặc tải lại sổ.'}</p>
        {['offline', 'unavailable', 'expired'].includes(String(state)) && (lookup ?? <p>Chỉ tra được biên nhận kiểm đếm trong thẻ còn giữ lệnh gốc. Đối chiếu phiếu nộp trước khi thực hiện thao tác mới.</p>)}
        {state !== 'logoutUnknown' && <button className="ap-secondary" onClick={() => void start()}>Kiểm tra lại ca</button>}
      </section>}
  </InternalShell>;
}
