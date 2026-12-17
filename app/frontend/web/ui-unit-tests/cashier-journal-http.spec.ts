import { expect, test } from '@playwright/test';
import { build } from 'vite';
import react from '@vitejs/plugin-react';
import { resolve } from 'node:path';

const id = (n: number) => '20000000-0000-4000-8000-' + String(n).padStart(12, '0');
const origin = 'https://cashier.example.invalid';
const path = '/api/v1/finance-operations/sites/' + id(1) + '/remittances/journal';
const assets = new Map<string, { body: string | Buffer; contentType: string }>();

// Compile a separate opt-in build. No credentials, TEST flags or Station are installed on the normal Web host.
const countAssets: typeof assets = new Map();
async function compile(assets: Map<string, { body: string | Buffer; contentType: string }>, count: boolean) {
  const result = await build({
    configFile: false, root: process.cwd(), logLevel: 'error', plugins: [react()],
    define: {
      'import.meta.env.VITE_CASHIER_COUNT': JSON.stringify(count ? 'TEST' : ''),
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
}

test.beforeAll(async () => {
  await compile(assets, false);
  await compile(countAssets, true);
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
  await expect(page.getByRole('button', { name: 'Xem phiếu đếm' })).toHaveCount(0);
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

test('Đếm theo phiếu đã xác minh và tra lệnh gốc sau khi mất phản hồi', async ({ page }) => {
  const time = Date.now(), csrf = 'synthetic-cashier-challenge';
  const shift = { id: id(2), version: 3 }, assignment = { id: id(3), version: 1 };
  const desk = { shift, assignment, start: new Date(time - 3600000).toISOString(), end: new Date(time + 3600000).toISOString() };
  const totals = { collections: 1, pending: 1, discrepancies: 0, dueVnd: 50000, declaredVnd: 50000,
    pendingVnd: 50000, countedVnd: 0, acceptedVnd: 0, shortageVnd: 0, excessVnd: 0 };
  const row = { requestId: id(4), courierId: id(5), recordedAt: new Date(time).toISOString(),
    collections: 1, dueVnd: 50000, declaredVnd: 50000, count: null };
  const items = [{ collectionId: id(7), assignmentVersion: 5, dueVnd: 50000, declaredVnd: 50000 }];
  const original = { shiftId: shift.id, shiftVersion: 3, shiftAssignmentId: assignment.id, shiftAssignmentVersion: 1, items };
  const prefix = path.replace(/journal$/, 'count/');
  let key = '', sent = '', writes = 0, lookups = 0;
  await page.route(origin + '/**', async route => {
    const req = route.request(), url = new URL(req.url()), api = url.pathname;
    if (!api.startsWith('/api/')) {
      const asset = countAssets.get(api === '/finance/cashier' ? '/index.html' : api);
      return asset ? route.fulfill(asset) : route.abort();
    }
    const json = (payload: unknown) => route.fulfill({ contentType: 'application/json',
      headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(payload) });
    if (api === '/api/v1/finance-auth/csrf') return json({ csrfToken: csrf });
    expect(req.method()).toBe('POST');
    expect(req.headers()['x-csrf-token']).toBe(csrf);
    expect(url.search).toBe('');
    if (api === '/api/v1/finance-auth/refresh') return json({ accountId: id(6),
      accessToken: 'f'.repeat(128), expiresAt: new Date(time + 900000).toISOString() });
    expect(req.headers().authorization).toBe('Bearer ' + 'f'.repeat(128));
    if (api === path) return json({ desk, requests: [row], totals, nextAfter: null });
    if (api === prefix + 'preview') {
      expect(req.headers()['idempotency-key']).toBeUndefined();
      expect(req.postDataJSON()).toEqual({ requestId: id(4), shiftId: shift.id, shiftVersion: 3,
        shiftAssignmentId: assignment.id, shiftAssignmentVersion: 1 });
      return json({ requestId: row.requestId, courierId: row.courierId, policyVersion: 'SIMULATED_VND_1',
        original: { shift, shiftAssignment: assignment, items } });
    }
    if (api === prefix + 'confirm') {
      writes++;
      key = req.headers()['idempotency-key'];
      expect(key).toMatch(/^[a-f0-9-]{36}$/);
      sent = req.postData()!;
      expect(req.postDataJSON()).toEqual({ requestId: row.requestId, courierId: row.courierId,
        policyVersion: 'SIMULATED_VND_1', original, confirmed: true,
        observations: [{ collectionId: id(7), zeroConfirmed: false, notes: [{ denominationVnd: 50000, quantity: 1 }] }] });
      return route.abort();
    }
    expect(api).toBe(prefix + 'receipt');
    expect(req.headers()['idempotency-key']).toBe(key);
    expect(req.postData()).toBe(sent);
    lookups++;
    return json({ requestId: row.requestId, lines: [{ collectionId: id(7), declaredVnd: 50000,
      count: { receiptId: id(8), countedAt: row.recordedAt, countedVnd: 50000, acceptedVnd: lookups === 1 ? 1 : 50000,
        outstandingVnd: 0, excessVnd: 0, discrepancy: false } }] });
  });
  await page.goto(origin + '/finance/cashier');
  await page.getByRole('button', { name: 'Xem phiếu đếm' }).click();
  await page.getByLabel(/^50[.,]000/).fill('1');
  await page.getByRole('button', { name: 'Kiểm tra trước khi ghi' }).click();
  await page.getByRole('button', { name: 'Xác nhận số thực đếm' }).click();
  const recover = page.getByRole('button', { name: 'Tra biên nhận' });
  await recover.click();
  await expect.poll(() => lookups).toBe(1);
  await expect(page.getByText(id(8))).toHaveCount(0);
  await recover.click();
  await expect(page.getByText(id(8))).toBeVisible();
  expect([writes, lookups]).toEqual([1, 2]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});
