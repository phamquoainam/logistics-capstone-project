import { expect, test } from '@playwright/test';
import { build } from 'vite';
import react from '@vitejs/plugin-react';
import { businessToolsFixture, toolsContext, toolsId } from './support/business-tools-fixture';

// Isolated browser protocol tests. These fixtures do not establish collection or payout evidence.
const origin = 'https://customer.example.invalid';
const assets = new Map<string, { body: string | Buffer; contentType: string }>();
test.beforeAll(async () => {
  const result = await build({
    configFile: false, logLevel: 'error', plugins: [react()],
    define: {
      'import.meta.env.VITE_PORTAL_MODE': '"customer"',
      'import.meta.env.VITE_UNIFIED_COD': '"TEST"',
      'import.meta.env.VITE_MERCHANT_STATEMENTS': '"TEST"',
    },
    build: { write: false },
  });
  for (const output of Array.isArray(result) ? result : [result]) {
    if (!('output' in output)) throw Error('BUILD_REQUIRED');
    for (const file of output.output) assets.set('/' + file.fileName, file.type === 'chunk'
      ? { body: file.code, contentType: 'text/javascript' }
      : { body: typeof file.source === 'string' ? file.source : Buffer.from(file.source),
        contentType: file.fileName.endsWith('.html') ? 'text/html' : 'text/css' });
  }
});

for (const organization of [null, toolsContext.organizationId]) {
  const kind = organization ? 'merchant' : 'personal';
  test(kind + ' shows gross, net and HOLD separately and clears both history and statement after denial', async ({ page, context }) => {
    await businessToolsFixture(context);
    const base = organization ? '/merchant/' + organization : '/personal';
    const api = '/api/v1/customer' + (organization ? '/organizations/' + organization : '') + '/cod-statements/';
    const businessDate = '2026-12-18', shipment = toolsId(53);
    const summary = { organization, settlement: toolsId(52), businessDate, grossVnd: '530000',
      deductionsVnd: '30000', netVnd: '500000', payment: 'PAID' };
    const totals = { collectedVnd: '650000', pendingReconciliationVnd: '0', heldVnd: '120000',
      pendingSettlementVnd: '0', pendingPayoutVnd: '0', paidVnd: '500000', deductionsVnd: '30000' };
    const cash = { recordedAt: '2026-12-18T01:10:14Z', shipment, grossVnd: '530000', businessDate,
      payment: null, deductionsVnd: null, netVnd: null, reconciliation: 'MATCHED' };
    let granted = true;
    await page.route('**/*', route => {
      const request = route.request(), url = new URL(request.url()), path = url.pathname;
      if (url.origin !== origin) return route.abort();
      if (path.startsWith('/media/argo/') && /^[-.a-z0-9]+$/i.test(path.slice(12)))
        return route.fulfill({ path: 'public' + path });
      if (!path.startsWith('/api/')) {
        const file = assets.get(path.startsWith(base + '/') ? '/index.html' : path);
        return file ? route.fulfill(file) : route.abort();
      }
      const json = (value: unknown, status = 200) => route.fulfill({ json: value, status, headers: { 'Cache-Control': 'no-store' } });
      if (path.endsWith('/business-contexts')) return json({ schemaVersion: 'BUSINESS_CONTEXTS_V1',
        items: [{ ...toolsContext, permissions: [...toolsContext.permissions, 'shipment.finance.read', 'cod.statement.read'] }] });
      if (!path.includes('/cod-statements/')) return route.fallback();
      expect(path.startsWith(api)).toBe(true);
      expect(url.search).toBe('');
      expect(request.method()).toBe('POST');
      expect(request.headers()['x-csrf-token']).toBe('synthetic-csrf');
      if (!granted) return json({ code: 'RESOURCE_NOT_FOUND' }, 404);
      if (path === api + 'history') {
        expect(request.postDataJSON()).toEqual({ page: '0' });
        return json({ organization, page: 0, total: 3, totals, transactions: [
          { ...summary, organization: undefined, settlement: undefined, recordedAt: '2026-12-19T02:00:00Z',
            reconciliation: null, shipment: null },
          cash, { ...cash, shipment: toolsId(54), grossVnd: '120000', reconciliation: 'HOLD', businessDate: null },
        ] });
      }
      if (path === api + 'list') {
        expect(request.postDataJSON()).toEqual({ businessDate });
        return json([summary]);
      }
      expect(path).toBe(api + 'detail');
      expect(request.postDataJSON()).toEqual({ settlementId: summary.settlement });
      return json({ summary, shipments: [{ reference: shipment, amountVnd: '530000' }],
        deductions: [{ reference: toolsId(55), amountVnd: '30000' }] });
    });
    await page.setViewportSize({ width: 1366, height: 900 });
    await page.goto(origin + base + '/statements');
    const balances = page.getByRole('region', { name: 'Đối chiếu tiền thu hộ' });
    await expect(balances).toContainText('650.000');
    await expect(balances.locator('dd')).toHaveText([/^0/, /120.000/, /^0/, /30.000/, /^0/, /500.000/]);
    await expect(page.getByRole('link', { name: 'Tài chính & COD', exact: true })).toHaveAttribute('href', base + '/statements');
    const history = page.getByRole('region', { name: 'Lịch sử giao dịch' });
    await expect(history.getByRole('link').first()).toHaveAttribute('href', base + '/shipments/' + shipment + '?tab=fees');
    const screenshot = async (size: string) => {
      await page.evaluate(() => document.fonts.ready);
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      if (process.env.ARGO_STATEMENT_SCREENSHOTS) await page.screenshot({
        path: process.env.ARGO_STATEMENT_SCREENSHOTS + '/' + kind + '-' + size + '.png', fullPage: true, animations: 'disabled',
      });
    };
    await screenshot('desktop');
    await history.getByRole('button', { name: /Xem sao kê kỳ/ }).first().click();
    await expect(page.getByRole('table')).toHaveCount(2);
    await expect(page.getByLabel('Ngày đối soát')).toHaveValue(businessDate);
    await page.setViewportSize({ width: 360, height: 800 });
    await screenshot('mobile');
    expect(await page.locator('tbody th').evaluateAll(cells => cells.every(cell => cell.scrollWidth <= cell.clientWidth + 1))).toBe(true);
    granted = false;
    await page.getByRole('button', { name: 'Xem bản kê' }).click();
    await expect(page.getByRole('alert')).toContainText('Không thể xem');
    await expect(history).toHaveCount(0);
    await expect(balances).toHaveCount(0);
    await expect(page.getByRole('table')).toHaveCount(0);
  });
}
