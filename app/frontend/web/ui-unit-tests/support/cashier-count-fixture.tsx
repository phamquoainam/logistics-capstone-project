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
    if (scenario === 'loss') throw Error('NO_RESPONSE');
    if (scenario === 'denied' || scenario === 'expired') return scenario;
    return { receiptId: id(9), original: order };
  },
  async recover(order) {
    if (!sent || JSON.stringify(order) !== JSON.stringify(sent)) return 'denied';
    document.body.dataset.reads = String(++reads);
    if (reads === 1) {
      const counts = sent.counts.map((row, i) => i ? row : {
        ...row, notes: [{ denominationVnd: 50000, quantity: 2 }, { denominationVnd: 1, quantity: 1 }],
      });
      return { receiptId: id(9), original: { ...sent, counts } };
    }
    return { receiptId: id(9), original: sent };
  },
};
function Fixture() {
  const [version, change] = useState(2);
  const ready: CountView = { status: 'ready', desk: { ...desk, shiftVersion: version }, actions };
  const [retry, setRetry] = useState(false);
  return <div className="iw-app"><div className="iw-content"><main className="iw-main">
    <CashierCountSheet view={scenario === 'offline' && !retry
      ? { status: 'unavailable', reload: () => setRetry(true) } : ready} />
    {scenario === 'replace' && <button onClick={() => change(3)}>Đổi phiên bản ca</button>}
  </main></div></div>;
}
createRoot(document.getElementById('probe')!).render(<Fixture />);
