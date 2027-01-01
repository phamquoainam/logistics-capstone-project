import { reconciliationEnabled } from '../customer/reconciliation-target';
import { useLocation } from 'react-router-dom';
import AdminApp from '../admin/AdminApp';
import StaffApp from '../customer/StaffApp';
import OperationsApp from '../customer/OperationsApp';
import PricingApp from '../customer/PricingApp';
import FinanceApp from '../customer/FinanceApp';
import { journalTarget } from '../customer/cashier-target';

/** One internal application, separate canonical session/admission owners. */
export default function InternalApp() {
  const path = useLocation().pathname;
  if (path === '/admin' || path.startsWith('/admin/')) return <AdminApp />;
  if (path === '/ops' || path.startsWith('/ops/')) return <OperationsApp />;
  if (path === '/finance/pricing' || path.startsWith('/finance/pricing/')) return <PricingApp />;
  if ((journalTarget && path === '/finance/cashier') || (reconciliationEnabled && path === '/finance/reconciliation')
      || path === '/finance/charges' || path.startsWith('/finance/charges/')) return <FinanceApp />;
  return <StaffApp />;
}
