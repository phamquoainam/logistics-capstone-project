import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
import { fileURLToPath } from 'node:url';
import { adminContext, adminUser } from './support/admin-data';

// Intercepted, synthetic presentation tests; not Backend/PG18 or M0 acceptance.
const origin = 'https://carrier-sites.example.invalid';
const base = '/api/v1/admin/carrier-sites';
const site = {
  id: '30000000-0000-4000-8000-000000000001', code: 'SIM-STATION-A', name: 'Station thử nghiệm A',
  type: 'STATION', state: 'ACTIVE', version: 1, locationText: 'Địa điểm thử nghiệm',
  areaCode: 'SIM-A', timezone: 'Asia/Ho_Chi_Minh', capabilities: ['SITE_READ'],
  provenance: 'SIMULATION', outgoing: [],
};

async function fixture(context: BrowserContext, options: { denied?: boolean; unavailableDetail?: boolean; foreignDetail?: boolean; unavailableList?: boolean; unavailableContext?: boolean } = {}) {
  const calls: { method: string; path: string; search: string }[] = [];
  let detailReads = 0, filteredReads = 0, contextReads = 0;
  await context.route(origin + '/**', async route => {
    const request = route.request(), url = new URL(request.url());
    if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    calls.push({ method: request.method(), path: url.pathname, search: url.search });
    const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (url.pathname === '/api/v1/auth/csrf') return reply({ csrfToken: 'synthetic-carrier-sites-csrf' });
    if (url.pathname === '/api/v1/auth/refresh') return reply({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: adminUser });
    if (url.pathname === '/api/v1/auth/me') return reply(adminUser);
    if (url.pathname === '/api/v1/admin/dashboard/context') { if (options.unavailableContext && ++contextReads === 1) return reply({ code: 'SERVICE_UNAVAILABLE' }, 503);return reply(adminContext()); }
    if (url.pathname === base) {
      if (url.searchParams.has('type') && options.unavailableList && ++filteredReads === 1) return reply({ code: 'SERVICE_UNAVAILABLE' }, 503);
      return reply({ items: [site], total: 1, page: Number(url.searchParams.get('page')), size: 20 });
    }
    if (url.pathname === base + '/' + site.id) {
      detailReads++;
      if (options.denied) return reply({ code: 'ACCESS_DENIED' }, 403);
      if (options.unavailableDetail && detailReads === 1) return reply({ code: 'SERVICE_UNAVAILABLE' }, 503);
      return reply(options.foreignDetail ? { ...site, id: '30000000-0000-4000-8000-000000000002', name: 'Điểm ngoài yêu cầu' } : site);
    }
    return reply({ code: 'ACCESS_DENIED' }, 403);
  });
  return calls;
}

test('denied Carrier detail removes previously displayed site data and preserves the authorization error', async ({ page, context }) => {
  const calls = await fixture(context, { denied: true });
  await page.goto(origin + '/admin/network');
  await page.getByRole('button', { name: 'Xem ' + site.code, exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Quyền đọc mạng lưới không còn hiệu lực.');
  await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByText(site.name, { exact: true })).toHaveCount(0);
  expect(calls.filter(call => call.path.startsWith(base)).every(call => call.method === 'GET')).toBe(true);
});

test('retrying a failed Carrier detail clears the error after a successful read', async ({ page, context }) => {
  await fixture(context, { unavailableDetail: true });
  await page.goto(origin + '/admin/network');
  await page.getByRole('button', { name: 'Xem ' + site.code, exact: true }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page.getByRole('button', { name: 'Xem ' + site.code, exact: true }).click();
  await expect(page.getByRole('region', { name: 'Chi tiết điểm Carrier' })).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
  if (process.env.ARGOPOST_LOCAL_VISUAL === '1' && process.env.GITHUB_ACTIONS !== 'true') {
    await page.screenshot({ path: fileURLToPath(new URL('../../../../.demo/m0-hoang-carrier-desktop.png', import.meta.url)), fullPage: true });
    await page.setViewportSize({ width: 390, height: 844 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.screenshot({ path: fileURLToPath(new URL('../../../../.demo/m0-hoang-carrier-mobile.png', import.meta.url)), fullPage: true });
  }
});

test('retrying the Carrier list keeps the applied filters instead of submitting edited inputs', async ({ page, context }) => {
  const calls = await fixture(context, { unavailableList: true });
  await page.goto(origin + '/admin/network');
  await expect(page.getByRole('table')).toBeVisible();
  await page.getByLabel('Loại điểm').selectOption('STATION');
  await page.getByRole('button', { name: 'Áp dụng', exact: true }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page.getByLabel('Loại điểm').selectOption('HUB');
  await page.getByRole('button', { name: 'Thử lại', exact: true }).click();
  await expect(page.getByRole('table')).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
  const list = calls.filter(call => call.path === base);
  expect(list).toHaveLength(3);
  expect(new URLSearchParams(list[2].search).get('type')).toBe('STATION');
});

test('Carrier detail from a different requested site is never displayed', async ({ page, context }) => {
  await fixture(context, { foreignDetail: true });
  await page.goto(origin + '/admin/network');
  await page.getByRole('button', { name: 'Xem ' + site.code, exact: true }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByRole('region', { name: 'Chi tiết điểm Carrier' })).toHaveCount(0);
  await expect(page.getByText('Điểm ngoài yêu cầu', { exact: false })).toHaveCount(0);
});

test('a late Carrier detail cannot replace data after applying a different list filter', async ({ page, context }) => {
  await fixture(context);
  let release!: () => void, started!: () => void;
  const waiting = new Promise<void>(resolve => { release = resolve; });
  const seen = new Promise<void>(resolve => { started = resolve; });
  await context.route(origin + base + '/' + site.id, async route => {
    started(); await waiting;
    await route.fulfill({ contentType: 'application/json', body: JSON.stringify(site) });
  });
  await page.goto(origin + '/admin/network');
  await page.getByRole('button', { name: 'Xem ' + site.code, exact: true }).click();
  await seen;
  await page.getByLabel('Mã vùng').fill('SIM-B');
  await page.getByRole('button', { name: 'Áp dụng', exact: true }).click();
  release();
  await expect(page.getByRole('table')).toBeVisible();
  await expect(page.getByRole('region', { name: 'Chi tiết điểm Carrier' })).toHaveCount(0);
});


test('Network screen can explicitly recover a transient current-permission read failure', async ({ page, context }) => {
  const calls = await fixture(context, { unavailableContext: true });await page.goto(origin + '/admin/network');
  await expect(page.getByRole('heading', { name: 'Chưa tải được dữ liệu điều hành', exact: true })).toBeVisible();await expect(page.getByRole('table')).toHaveCount(0);
  await page.getByRole('button', { name: 'Thử lại quyền truy cập', exact: true }).click();await expect(page.getByRole('heading', { name: 'Danh mục Station & Hub', exact: true })).toBeVisible();
  expect(calls.filter(call => call.path === '/api/v1/admin/dashboard/context')).toHaveLength(2);expect(calls.filter(call => call.path.startsWith(base)).every(call => call.method === 'GET')).toBe(true);
});
