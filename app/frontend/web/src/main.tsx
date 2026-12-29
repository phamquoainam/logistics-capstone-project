import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, HashRouter, RouterProvider, createBrowserRouter } from 'react-router-dom';
import App from './App';
import CustomerApp from './customer/CustomerApp';
import { staffSupportPath } from './customer/support-ticket-data';
import { customerClient } from './customer/client';
import { captureBusinessContactProof } from './customer/business-contact-proof';
import { captureEntryProof } from './customer/entry-proof';
import { captureTeamInvitation } from './customer/team-invitation-proof';
import { captureOperationsInvitation } from './customer/operations-invitation-proof';
import { captureStaffInvitation } from './customer/staff-invitation-proof';
import { captureFinanceInvitation } from './customer/finance-invitation-proof';
import { captureAdminInvitation } from './admin/invitation';
import { captureIamInvitation } from './admin/iam-invitation';
import InternalApp from './internal/InternalApp';
import './styles.css';
import './argo.css';
import './customer/personal-goal.css';
import './customer/merchant-goal.css';
import './admin/admin-goal.css';
import './customer/ops-goal.css';
import './admin/console-tables.css';
const mode = import.meta.env.VITE_PORTAL_MODE ?? 'demo';
if (!['demo', 'customer'].includes(mode)) throw new Error('PORTAL_MODE_INVALID');
if (mode === 'customer') {
  // Resolve the legacy Staff entry before choosing which realm initializes its session.
  if (/^\/operations\/support\/?$/i.test(window.location.pathname)) {
    window.history.replaceState(window.history.state, '', staffSupportPath(new URLSearchParams(window.location.search)));
  }
  const path = window.location.pathname;
  if (['/admin', '/ops', '/finance', '/staff'].some(prefix => path === prefix || path.startsWith(prefix + '/'))) {
    if (path === '/admin' || path.startsWith('/admin/')) { captureAdminInvitation(window.location, window.history); captureIamInvitation(window.location, window.history); }
    else if (path.startsWith('/ops/')) captureOperationsInvitation(window.location, window.history);
    else if (path.startsWith('/staff/')) captureStaffInvitation(window.location, window.history);
    else if (path.startsWith('/finance/charges/')) captureFinanceInvitation(window.location, window.history);
    createRoot(document.getElementById('root')!).render(<StrictMode><BrowserRouter><InternalApp /></BrowserRouter></StrictMode>);
  } else {
  captureTeamInvitation(window.location, window.history);
  captureBusinessContactProof(window.location, window.history);
  captureEntryProof(window.location, window.history);
  void customerClient.initialize();
  createRoot(document.getElementById('root')!).render(<StrictMode><RouterProvider router={createBrowserRouter([{ path: '*', element: <CustomerApp /> }])} /></StrictMode>);
  }
} else {
  createRoot(document.getElementById('root')!).render(<StrictMode><HashRouter><App /></HashRouter></StrictMode>);
}
