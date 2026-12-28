import CashierJournal, { type CashierJournalSource } from '../../src/customer/CashierJournal';
import type { CashierScope, JournalRequest, JournalQuery } from '../../src/customer/cashier-journal-data';
import { createRoot } from 'react-dom/client';
import { useState } from 'react';
import '../../src/admin/admin.css';
import '../../src/internal/internal.css';
import CashierCountSheet from '../../src/customer/CashierCountSheet';
import type { CashierCountActions, CountView } from '../../src/customer/CashierCountSheet';
import type { CashDesk, CountOrder } from '../../src/customer/cashier-count-data';

const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const desk: CashDesk = {
  environment: 'TEST', stationId: id(1), stationName: 'Trạm Bình Minh', shiftId: id(2),
  shiftVersion: 2, shiftAssignmentId: id(3), shiftAssignmentVersion: 4,
  cashierId: id(4), courierId: id(5), requestId: id(6), policyVersion: 'SIMULATED_VND_1',
  lines: [
    { collectionId: id(7), assignmentVersion: 1, dueVnd: 100001, declaredVnd: 100001 },
    { collectionId: id(8), assignmentVersion: 2, dueVnd: 125000, declaredVnd: 125000 },
  ],
};
const scenario = new URLSearchParams(location.search).get('case');
let sent: CountOrder | undefined;
let writes = 0, reads = 0;
const actions: CashierCountActions = {
  async confirm(order) {
    document.body.dataset.writes = String(++writes);
    sent = structuredClone(order);
    if (scenario === 'loss' || scenario === 'journal-loss' || scenario === 'batch-loss') throw Error('NO_RESPONSE');
    if (scenario === 'denied' || scenario === 'expired') return scenario;
    return { receiptId: id(9), original: order };
  },
  async recover(order) {
    if (!sent || JSON.stringify(order) !== JSON.stringify(sent)) return 'denied';
    document.body.dataset.reads = String(++reads);
    if (scenario === 'batch-loss' && reads === 1) {
      const [first, second] = sent.counts;
      return { receiptId: id(9), original: { ...sent, counts: [first, second, second] } };
    }
    if (reads === 1) {
      const counts = sent.counts.map((row, i) => i ? row : {
        ...row, notes: [{ denominationVnd: 50000, quantity: 2 }, { denominationVnd: 1, quantity: 1 }],
      });
      return { receiptId: id(9), original: { ...sent, counts } };
    }
    return { receiptId: id(9), original: sent };
  },
};
const shift: CashierScope = {
  state: scenario === 'journal-assigned' || scenario?.startsWith('journal-open-') ? 'ASSIGNED' : scenario?.startsWith('journal-closed') ? 'CLOSED' : 'OPEN',
  desk: { stationId: desk.stationId, shift: { id: desk.shiftId, version: desk.shiftVersion },
    assignment: { id: desk.shiftAssignmentId, version: desk.shiftAssignmentVersion },
    start: '2026-12-17T01:00:00Z', end: '2026-12-17T09:00:00Z' },
  stationName: desk.stationName, environment: 'TEST', timeZone: 'Asia/Ho_Chi_Minh', sessionVersion: 'first',
  cashierId: desk.cashierId, canCount: scenario !== 'journal-read',
};
const closedDesk = { ...shift.desk, shift: { ...shift.desk.shift, version: shift.desk.shift.version + 1 } };
const pending: JournalRequest = {
  requestId: desk.requestId, recordedAt: '2026-12-17T02:10:00Z', courierId: desk.courierId,
  collections: 2, dueVnd: 225001, declaredVnd: 225001, count: null,
};
const recorded: JournalRequest = {
  ...pending, requestId: id(10), recordedAt: '2026-12-17T02:00:00Z',
  count: { receiptId: id(11), recordedAt: '2026-12-17T02:03:00Z', countedVnd: 225001,
    acceptedVnd: 216001, outstandingVnd: 9000, excessVnd: 9000, discrepancies: 2 },
};
const totals = { collections: 4, pending: 2, discrepancies: 2, dueVnd: 450002, declaredVnd: 450002,
  pendingVnd: 225001, countedVnd: 225001, acceptedVnd: 216001, shortageVnd: 9000, excessVnd: 9000 };
function visible(query: JournalQuery, confirmed?: CountOrder) {
  const latest = confirmed ? { ...pending, count: {
    receiptId: id(9), recordedAt: '2026-12-17T02:15:00Z', countedVnd: 100001, acceptedVnd: 100001,
    outstandingVnd: 125000, excessVnd: 0, discrepancies: 1,
  } } : pending;
  return [latest, recorded].filter(row => (!query.courier || row.courierId === query.courier)
    && (query.filter === 'ALL' || query.filter === (row.count ? 'DISCREPANCY' : 'PENDING')));
}
const result = {
  originalKey: id(30), cashierId: shift.cashierId, recordedAt: '2026-12-17T01:25:00Z',
  desk: { ...shift.desk, shift: { ...shift.desk.shift, version: shift.desk.shift.version + 1 } },
};
let opened = 0;
let recovered = 0;
const closing = { originalKey: id(90), cashierId: shift.cashierId, desk: closedDesk };
const journal: CashierJournalSource = {
  closing: scenario?.startsWith('journal-end-') ? {
    mode: scenario?.startsWith('journal-end-resume') ? 'recover' : 'ready',
    scope: scenario === 'journal-end-stale' ? { ...shift, sessionVersion: 'old' } : shift,
    originalKey: closing.originalKey,
    async review() {
      if (scenario === 'journal-end-offline') throw Error('OFFLINE');
      if (scenario === 'journal-end-denied') return 'denied';
      return {
        scope: shift, originalKey: closing.originalKey,
        totals: scenario === 'journal-end-new' ? { ...totals, declaredVnd: 500000 } : totals,
        pending: [
          { collectionId: id(7), holder: 'COURIER', dueVnd: 100001 },
          { collectionId: scenario === 'journal-end-duplicate' ? id(7) : id(8), holder: 'UNKNOWN', dueVnd: 125000 },
        ],
        async close() {
          document.body.dataset.closes = String(++writes);
          if (scenario === 'journal-end-loss' || scenario === 'journal-end-rotate') throw Error('LOST');
          if (scenario === 'journal-end-expired') return 'expired';
          return closing;
        },
      };
    },
    async recover() {
      document.body.dataset.recovered = String(++reads);
      if (reads === 1) return { ...closing, desk: shift.desk };
      if (reads === 2) return { ...closing, originalKey: id(91) };
      return closing;
    },
    async refresh() {
      if (scenario === 'journal-end-refresh') throw Error('OFFLINE');
      document.body.dataset.refreshed = 'yes';
    },
  } : undefined,
  opening: scenario?.startsWith('journal-open-') ? {
    mode: scenario === 'journal-open-resume' ? 'recover' : 'ready',
    scope: scenario === 'journal-open-stale' ? { ...shift, sessionVersion: 'old' } : shift,
    originalKey: result.originalKey,
    async open() {
      document.body.dataset.opens = String(++opened);
      if (scenario === 'journal-open-lost' || scenario === 'journal-open-rotate') throw Error('CONNECTION_LOST');
      if (scenario === 'journal-open-denied') return 'denied' as const;
      if (scenario === 'journal-open-expired') return 'expired' as const;
      return result;
    },
    async recover() {
      document.body.dataset.lookups = String(++recovered);
      if (recovered === 1) return { ...result, desk: { ...result.desk, assignment: { id: id(20), version: 1 } } };
      if (recovered === 2) return { ...result, recordedAt: shift.desk.end };
      return result;
    },
    async refresh() {
      if (scenario === 'journal-open-offline') throw Error('OFFLINE');
      document.body.dataset.refreshed = 'yes';
    },
  } : undefined,
  actions,
  history: scenario === 'journal-closed-missing' ? undefined : async query => {
    document.body.dataset.history = 'yes';
    if (scenario === 'journal-closed-offline') throw Error('OFFLINE');
    return { totals, desk: scenario === 'journal-closed-stale' ? shift.desk : closedDesk,
      requests: visible(query), nextAfter: null };
  },
  async list(query) {
    document.body.dataset.listed = 'yes';
    if (scenario === 'journal-stale') return { totals, desk: { ...shift.desk, stationId: id(12) }, requests: [pending], nextAfter: null };
    const requests = visible(query, sent);
    const current = sent ? { ...totals, pending: 0, pendingVnd: 0, discrepancies: 3,
      countedVnd: 325002, acceptedVnd: 316002, shortageVnd: 134000 } : totals;
    return { desk: shift.desk, requests, nextAfter: null,
      totals: scenario === 'journal-netted' ? { ...current, shortageVnd: 0, excessVnd: 0 } : current };
  },
  async pending(request) {
    if (scenario === 'journal-revoke') return 'denied';
    if (request !== desk.requestId) throw Error('WRONG_REQUEST');
    return scenario === 'journal-wrong' ? { ...desk, shiftAssignmentVersion: 5 } : desk;
  },
};
function Fixture() {
  const [version, change] = useState(2);
  const lines = scenario === 'batch-loss' ? [7, 8, 10].map(n => ({
    collectionId: id(n), assignmentVersion: 1, dueVnd: 345678, declaredVnd: 345678,
  })) : desk.lines;
  const ready: CountView = { status: 'ready', desk: { ...desk, lines, shiftVersion: version }, actions };
  const [retry, setRetry] = useState(false);
  return <div className="iw-app"><div className="iw-content"><main className="iw-main">
    {scenario?.startsWith('journal') ? <CashierJournal
      scope={shift.state === 'CLOSED' || scenario === 'journal-end-resume-closed' || (scenario === 'journal-close' && version === 3)
        ? { ...shift, desk: closedDesk, state: 'CLOSED', canCount: version !== 3 } : shift}
      source={scenario === 'journal-end-rotate' && version === 3 && journal.closing
        ? { ...journal, closing: { ...journal.closing, originalKey: id(91) } }
        : scenario === 'journal-open-rotate' && version === 3 && journal.opening
        ? { ...journal, opening: { ...journal.opening, originalKey: id(32) } } : journal} />
      : <CashierCountSheet view={scenario === 'offline' && !retry
      ? { status: 'unavailable', reload: () => setRetry(true) } : ready} />}
    {scenario === 'journal-close' && <button onClick={() => change(3)}>Đóng ca từ phiên khác</button>}
    {(scenario === 'journal-open-rotate' || scenario === 'journal-end-rotate') && <button onClick={() => change(version === 3 ? 2 : 3)}>Đổi khóa thử</button>}
    {scenario === 'replace' && <button onClick={() => change(3)}>Đổi phiên bản ca</button>}
  </main></div></div>;
}
createRoot(document.getElementById('probe')!).render(<Fixture />);
