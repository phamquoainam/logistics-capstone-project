import { expect, test } from '@playwright/test';
import { build } from 'vite';
import react from '@vitejs/plugin-react';
import { resolve } from 'node:path';

const id = (n: number) => '20000000-0000-4000-8000-' + String(n).padStart(12, '0');
const origin = 'https://cashier.example.invalid';
const path = '/api/v1/finance-operations/sites/' + id(1) + '/remittances/journal';
const assets = new Map<string, { body: string | Buffer; contentType: string }>();

// Compile a separate opt-in build. No credentials, TEST flags or Station are installed on the normal Web host.
test.beforeAll(async () => {
  const result = await build({
    configFile: false, root: process.cwd(), logLevel: 'error', plugins: [react()],
    define: {
      'import.meta.env.VITE_PORTAL_MODE': JSON.stringify('customer'),
      'import.meta.env.VITE_CASHIER_JOURNAL': JSON.stringify('TEST'),
      'import.meta.env.VITE_CASHIER_STATION_NAME': JSON.stringify('Trạm kiểm thử'),
      'import.meta.env.VITE_CASHIER_STATION_ID': JSON.stringify(id(1)),
      'import.meta.env.VITE_CASHIER_TIME_ZONE': JSON.stringify('Asia/Ho_Chi_Minh'),
    },
    build: { write: false, minify: false, rolldownOptions: { input: resolve('index.html') } },
  });
  for (const output of Array.isArray(result) ? result : [result]) {
    if (!('output' in output)) throw Error('BUILD_REQUIRED');
    for (const file of output.output) assets.set('/' + file.fileName, file.type === 'chunk'
      ? { body: file.code, contentType: 'text/javascript' }
      : { body: typeof file.source === 'string' ? file.source : Buffer.from(file.source),
        contentType: file.fileName.endsWith('.html') ? 'text/html' : 'text/css' });
  }
});

test('Cashier chỉ đọc đúng trạm, bỏ sổ khi đổi ca hoặc mất quyền', async ({ page }) => {
  const time = Date.now();
  const desk = { shift: { id: id(2), version: 3 }, assignment: { id: id(3), version: 1 },
    start: new Date(time - 3600000).toISOString(), end: new Date(time + 3600000).toISOString() };
  const totals = { collections: 1, pending: 1, discrepancies: 0, dueVnd: 50000, declaredVnd: 50000,
    pendingVnd: 50000, countedVnd: 0, acceptedVnd: 0, shortageVnd: 0, excessVnd: 0 };
  const row = { requestId: id(4), courierId: id(5), recordedAt: new Date(time).toISOString(),
    collections: 1, dueVnd: 50000, declaredVnd: 50000, count: null };
  const csrf = 'synthetic-cashier-challenge';
  let loggedIn = false, calls = 0;
  const unexpected: string[] = [];
  await page.route(origin + '/**', async route => {
    const request = route.request(), url = new URL(request.url()), api = url.pathname;
    if (!api.startsWith('/api/')) {
      const asset = assets.get(api === '/finance/cashier' ? '/index.html' : api);
      return asset ? route.fulfill(asset) : route.abort();
    }
    const json = (payload: unknown, status = 200) => route.fulfill({ contentType: 'application/json',
      status, headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(payload) });
    if (api === '/api/v1/finance-auth/csrf') return json({ csrfToken: csrf });
    expect(request.method()).toBe('POST');
    expect(request.headers()['x-csrf-token']).toBe(csrf);
    expect(request.headers()['idempotency-key']).toBeUndefined();
    expect(url.search).toBe('');
    if (api === '/api/v1/finance-auth/login') loggedIn = true;
    if (api === '/api/v1/finance-auth/refresh' || api === '/api/v1/finance-auth/login')
      return loggedIn ? json({ accountId: id(6), accessToken: 'f'.repeat(128), expiresAt: new Date(time + 900000).toISOString() })
        : json({ code: 'SESSION_INVALID' }, 401);
    if (api === '/api/v1/finance-auth/logout') return route.fulfill({ status: 204 });
    if (api !== path) { unexpected.push(api); return json({ code: 'AUTHORITY_REQUIRED' }, 403); }
    expect(request.headers().authorization).toBe('Bearer ' + 'f'.repeat(128));
    expect(request.headers().origin).toBe(origin);
    calls++;
    const filtered = calls === 2 || calls === 3;
    expect(request.postDataJSON()).toEqual({ desk: filtered ? desk : null, filter: filtered ? 'PENDING' : 'ALL',
      courier: null, after: null, limit: 20 });
    // A delayed refresh must not restore financial data after leaving the page.
    if (calls === 7) await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })));
    if (calls === 4) return json({ code: 'AUTHORITY_REQUIRED' }, 403);
    if (calls === 5) return route.fulfill({ contentType: 'application/json',
      body: JSON.stringify({ desk, requests: [row], totals, nextAfter: null }) });
    if (calls === 6) return json({ desk, requests: [row], totals, nextAfter: null, partner: 'private' });
    return json({ desk: calls === 3 ? { ...desk, assignment: { ...desk.assignment, version: 2 } } : desk,
      requests: [row], totals, nextAfter: null });
  });
  await page.goto(origin + '/finance/cashier');
  await page.getByLabel('Email nhân viên').fill('cashier@example.invalid');
  await page.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-input');
  await page.getByRole('button', { name: 'Đăng nhập' }).click();
  const table = page.getByRole('table');
  await expect(table).toBeVisible();
  await expect(page.getByText('Ca đang mở · Chỉ xem', { exact: false })).toBeVisible();
  await expect(page.getByRole('button', { name: /Kiểm đếm|Mở ca|Đóng ca/i })).toHaveCount(0);
  await page.getByLabel('Trạng thái').selectOption('PENDING');
  await page.getByRole('button', { name: 'Áp dụng' }).click();
  await expect(table).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Áp dụng' }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
  await expect(table).toHaveCount(0);
  await page.getByRole('button', { name: 'Kiểm tra lại ca' }).click();
  await expect(page.getByRole('alert')).toContainText('không có quyền');
  await expect(table).toHaveCount(0);
  expect(unexpected).toEqual([]);
  for (const n of [5, 6]) {
    await page.getByRole('button', { name: 'Kiểm tra lại ca' }).click();
    await expect.poll(() => calls).toBe(n);
    await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
    await expect(table).toHaveCount(0);
  }
  await page.getByRole('button', { name: 'Kiểm tra lại ca' }).click();
  await expect.poll(() => calls).toBe(7);
  await expect(page.getByRole('alert')).toContainText('Cần kiểm tra lại phiên');
  await expect(table).toHaveCount(0);
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.getByRole('button', { name: 'Đăng xuất Finance' }).click();
  await expect(page.getByRole('button', { name: 'Đăng nhập' })).toBeVisible();
});
