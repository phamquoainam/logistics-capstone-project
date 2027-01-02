import { expect, test, type Page } from '@playwright/test';
import { build } from 'vite';
import react from '@vitejs/plugin-react';
import { resolve } from 'node:path';

const id = (n: number) => '20000000-0000-4000-8000-' + String(n).padStart(12, '0');
const origin = 'https://cashier.example.invalid';
const path = '/api/v1/finance-operations/sites/' + id(1) + '/remittances/journal';
const assets = new Map<string, { body: string | Buffer; contentType: string }>();

// Compile a separate opt-in build. No credentials, TEST flags or Station are installed on the normal Web host.
const countAssets: typeof assets = new Map();
const openingAssets: typeof assets = new Map();
const closingAssets: typeof assets = new Map();
const holderAssets: typeof assets = new Map();
async function compile(assets: Map<string, { body: string | Buffer; contentType: string }>, count: boolean, opening = false) {
  const result = await build({
    configFile: false, root: process.cwd(), logLevel: 'error', plugins: [react()],
    define: {
      'import.meta.env.VITE_CASHIER_ASSIGNMENT': JSON.stringify(assets === closingAssets ? 'TEST' : ''),
      'import.meta.env.VITE_CASHIER_CLOSING': JSON.stringify(assets === closingAssets || assets === holderAssets ? 'TEST' : ''),
      'import.meta.env.VITE_CASHIER_HOLDER': JSON.stringify(assets === holderAssets ? 'TEST' : ''),
      'import.meta.env.VITE_CASHIER_OPENING': JSON.stringify(opening ? 'TEST' : ''),
      'import.meta.env.VITE_CASHIER_CORRECTIONS': JSON.stringify(assets === countAssets ? 'TEST' : ''),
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
  await compile(openingAssets, true, true);
  await compile(closingAssets, false);
  await compile(holderAssets, true);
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

test('Đếm theo phiếu đã xác minh và tra lệnh gốc sau khi mất phản hồi', ({ page }) => recoverCount(page, 'lost'));
test('Kiểm lại thời điểm đếm khi quay về sổ sau gián đoạn', ({ page }) => recoverCount(page, 'hidden'));
test('Tra đúng biên nhận kiểm đếm dù sổ ca không còn khả dụng', ({ page }) => recoverCount(page, 'no-journal'));
test('Đổi thu ngân không được tra phiếu đếm đang chờ', ({ page }) => recoverCount(page, 'switched'));

test('Thu ngân chỉ tra lời khai gốc sau mất phản hồi và từ chối biên nhận sai', ({ page }) => recoverCount(page, 'attest'));

test('Không nhận biên nhận người giữ tiền có thể lưu vào cache khi ghi hoặc tra lại', ({ page }) => recoverCount(page, 'attest-cache'));

test('Thu ngân xác nhận tiền nộp bù đúng đề nghị, mất phản hồi chỉ tra biên nhận', ({ page }) => recoverCount(page, 'correction'));
async function recoverCount(page: Page, mode: 'no-journal' | 'correction' | 'attest-cache' | 'attest' | 'lost' | 'hidden' | 'switched') {
  const attestation = mode === 'attest' || mode === 'attest-cache';
  const time = Date.now(), csrf = 'synthetic-cashier-challenge';
  const shift = { id: id(2), version: 3 }, assignment = { id: id(3), version: 1 };
  const desk = { shift, assignment, start: new Date(time - 3600000).toISOString(), end: new Date(time + 3600000).toISOString() };
  const totals = { collections: 1, pending: 1, discrepancies: 0, dueVnd: 50000, declaredVnd: 50000,
    pendingVnd: 50000, countedVnd: 0, acceptedVnd: 0, shortageVnd: 0, excessVnd: 0 };
  const requested = new Date(time).toISOString().replace('Z', '001Z');
  const row = { requestId: id(4), courierId: id(5), recordedAt: requested,
    collections: 1, dueVnd: 50000, declaredVnd: 50000, count: null };
  const items = [{ collectionId: id(7), assignmentVersion: 5, dueVnd: 50000, declaredVnd: 50000 }];
  const original = { shiftId: shift.id, shiftVersion: 3, shiftAssignmentId: assignment.id, shiftAssignmentVersion: 1, items };
  const prefix = path.replace(/journal$/, 'count/');
  // Correct money alone cannot prove a receipt. The second response precedes submission by one microsecond.
  const stamps = [requested, new Date(time).toISOString(), desk.end, '2026-02-30T12:00:00Z', requested];
  let key = '', sent = '', writes = 0, lookups = 0, refreshes = 0, journals = 0;
  await page.route(origin + '/**', async route => {
    const req = route.request(), url = new URL(req.url()), api = url.pathname;
    if (!api.startsWith('/api/')) {
      const asset = (attestation ? holderAssets : countAssets).get(api === '/finance/cashier' ? '/index.html' : api);
      return asset ? route.fulfill(asset) : route.abort();
    }
    const json = (payload: unknown) => route.fulfill({ contentType: 'application/json',
      headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(payload) });
    if (api === '/api/v1/finance-auth/csrf') return json({ csrfToken: csrf });
    expect(req.method()).toBe('POST');
    expect(req.headers()['x-csrf-token']).toBe(csrf);
    expect(url.search).toBe('');
    if (api === '/api/v1/finance-auth/refresh') return json({
      accountId: id(++refreshes > 1 && mode === 'switched' ? 9 : 6),
      accessToken: 'f'.repeat(128), expiresAt: new Date(time + 900000).toISOString() });
    expect(req.headers().authorization).toBe('Bearer ' + 'f'.repeat(128));
    if (api === path) {
      journals++;
      if (journals === 1) return json({ desk, requests: [row], totals, nextAfter: null });
      if (mode === 'no-journal') return route.fulfill({ status: 503, headers: { 'Cache-Control': 'no-store' }, json: { code: 'SOURCE_UNAVAILABLE' } });
      return json({ desk, requests: [{ ...row, count: { receiptId: id(8), recordedAt: requested, countedVnd: 50000,
        acceptedVnd: 50000, outstandingVnd: 0, excessVnd: 0, discrepancies: 0 } }],
        totals: { ...totals, pending: 0, pendingVnd: 0, countedVnd: 50000, acceptedVnd: 50000 }, nextAfter: null });
    }
    if (mode === 'correction') {
      const base = path.replace(/journal$/, 'corrections/');
      const offer = { caseId: id(15), caseRevision: 1, collectionId: id(14), step: 'ACCEPT_SHORTAGE', differenceVnd: 30000 };
      if (api === base + 'preview') {
        expect(req.postDataJSON()).toEqual({ caseId: id(15), caseRevision: 1 });
        expect(req.headers()['idempotency-key']).toBeUndefined();
        return json(offer);
      }
      expect(req.postDataJSON()).toEqual(offer);
      expect(req.headers()['idempotency-key']).toEqual(id(16));
      if (api === base + 'confirm') { writes++; return route.abort(); }
      expect(api).toBe(base + 'receipt'); lookups++;
      return json({ item: offer, receiptId: id(17), recordedAt: requested });
    }
    if (api === prefix + 'preview') {
      expect(req.headers()['idempotency-key']).toBeUndefined();
      expect(req.postDataJSON()).toEqual({ requestId: id(4), shiftId: shift.id, shiftVersion: 3,
        shiftAssignmentId: assignment.id, shiftAssignmentVersion: 1 });
      return json({ requestId: row.requestId, courierId: row.courierId, policyVersion: 'SIMULATED_VND_1',
        original: { shift, shiftAssignment: assignment, items } });
    }
    if (attestation) {
      const holder = path.replace(/journal$/, 'holder');
      const withoutNoStore = () => route.fulfill({ status: 200, headers: { 'Cache-Control': 'private' },
        json: { receiptId: id(8), holder: 'CASHIER', recordedAt: requested } });
      if (api === holder) {
        writes++;
        key = req.headers()['idempotency-key'];
        expect(key).toMatch(/^[a-f0-9-]{36}$/);
        sent = req.postData()!;
        expect(req.postDataJSON()).toEqual({ shiftId: id(2), shiftVersion: 3, shiftAssignmentId: id(3),
          shiftAssignmentVersion: 1, requestId: id(4), collectionId: id(7), holder: 'CASHIER' });
        if (mode === 'attest-cache') return withoutNoStore();
        return route.abort();
      }
      expect(api).toBe(holder + '/receipt');
      expect(req.headers()['idempotency-key']).toBe(key);
      expect(req.postData()).toBe(sent);
      lookups++;
      if (mode === 'attest-cache' && lookups === 4) return withoutNoStore();
      return json({ receiptId: id(8), holder: lookups === 1 ? 'COURIER' : 'CASHIER',
        recordedAt: lookups === 2 ? desk.end : requested, ...(lookups === 3 ? { actorId: id(5) } : {}) });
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
      count: { receiptId: id(8), countedAt: mode === 'no-journal' ? requested : mode === 'hidden' ? (lookups === 1 ? desk.end : requested) : stamps[lookups - 1],
        countedVnd: 50000, acceptedVnd: mode === 'lost' && lookups === 1 ? 1 : 50000,
        outstandingVnd: 0, excessVnd: 0, discrepancy: false } }] });
  });
  await page.goto(origin + '/finance/cashier');
  if (mode === 'correction') {
    await page.getByRole('button', { name: 'Điều chỉnh theo hồ sơ' }).click();
    await page.getByLabel('Mã hồ sơ chênh lệch').fill(id(15));
    await page.getByRole('button', { name: 'Tra hồ sơ' }).click();
    await expect(page.getByText(id(14))).toBeVisible();
    await page.getByLabel('Mã thao tác được phân công').fill(id(16));
    const confirm = page.getByRole('button', { name: 'Xác nhận điều chỉnh' });
    await expect(confirm).toBeDisabled();
    await page.getByRole('checkbox', { name: /Tôi đã nhận/ }).check();
    await confirm.click();
    await expect(page.getByRole('alert')).toContainText('Chưa rõ');
    await expect(confirm).toHaveCount(0);
    await page.getByRole('button', { name: 'Tra biên nhận gốc' }).click();
    await expect(page.getByText(id(17))).toBeVisible();
    expect([writes,lookups]).toEqual([1,1]);
    return;
  }
  await page.getByRole('button', { name: 'Xem phiếu đếm' }).click();
  if (attestation) {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.getByText('Ghi người giữ tiền khi chưa đếm').click();
    const submit = page.getByRole('button', { name: 'Xác nhận lời khai' });
    await expect(submit).toBeDisabled();
    await page.getByRole('radio', { name: 'Thu ngân' }).check();
    await submit.click();
    const recover = page.getByRole('button', { name: 'Tra biên nhận lời khai' });
    const review = page.getByRole('button', { name: 'Kiểm tra trước khi ghi' });
    const attempts = mode === 'attest-cache' ? 5 : 4;
    for (let i = 1; i <= attempts; i++) {
      await expect(recover).toBeEnabled();
      await expect(review).toBeDisabled();
      await expect(page.getByRole('radio', { name: 'Thu ngân' })).toBeDisabled();
      await recover.click();
      await expect.poll(() => lookups).toBe(i);
    }
    await expect(page.getByText('Đã ghi lời khai.', { exact: false })).toContainText(id(8));
    await expect(review).toBeEnabled();
    expect(writes).toBe(1);
    await expect(page.locator('body')).not.toContainText(key);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    return;
  }
  await page.getByLabel(/^50[.,]000/).fill('1');
  await page.getByRole('button', { name: 'Kiểm tra trước khi ghi' }).click();
  await page.getByRole('button', { name: 'Xác nhận số thực đếm' }).click();
  const recover = page.getByRole('button', { name: 'Tra biên nhận' });
  if (mode !== 'lost') {
    await expect(recover).toBeEnabled();
    await page.evaluate(() => window.dispatchEvent(new Event('pagehide')));
    const retry = page.getByRole('button', { name: 'Kiểm tra lại ca' });
    await retry.click();
    if (mode === 'no-journal') {
      await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
      await page.getByRole('button', { name: 'Tra biên nhận kiểm đếm gần nhất' }).click();
      await expect(page.getByRole('region', { name: 'Biên nhận kiểm đếm' })).toContainText(id(8));
      expect([refreshes, writes, lookups, journals]).toEqual([3, 1, 2, 2]);
      await expect(page.locator('body')).not.toContainText(key);
    } else if (mode === 'switched') {
      await expect(page.getByRole('alert')).toContainText('không có quyền');
      expect([refreshes, writes, lookups, journals]).toEqual([2, 1, 0, 1]);
    } else {
      await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
      expect([refreshes, writes, lookups, journals]).toEqual([2, 1, 1, 1]);
      await retry.click();
      await expect(page.getByText('Tổng toàn ca')).toBeVisible();
      expect([refreshes, writes, lookups, journals]).toEqual([3, 1, 2, 2]);
    }
    await expect(page.getByRole('button', { name: 'Xem phiếu đếm' })).toHaveCount(0);
    expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
    return;
  }
  for (let n = 1; n < stamps.length; n++) {
    await recover.click();
    await expect.poll(() => lookups).toBe(n);
    await expect(page.getByRole('region', { name: 'Kiểm đếm COD' })).toHaveAttribute('aria-busy', 'false');
    await expect(page.getByText(id(8))).toHaveCount(0);
    await expect(recover).toBeEnabled();
  }
  await recover.click();
  await expect(page.getByText(id(8))).toBeVisible();
  expect([writes, lookups]).toEqual([1, stamps.length]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
}

for (const failure of ['lost', 'expired', 'stale', 'closed', 'revoked', 'hidden', 'switched']) {
  test('Mở ca theo phân công và tra đúng chứng từ · ' + failure, async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    const now = Date.now();
    const assigned = { shift: { id: id(2), version: 1 }, assignment: { id: id(3), version: 1 },
      start: new Date(now - 60000).toISOString(), end: new Date(now + 600000).toISOString() };
    const opened = { ...assigned, shift: { id: id(2), version: 2 } };
    const receipt = { shift: opened.shift, assignment: assigned.assignment, recordedAt: new Date(now).toISOString() };
    const prefix = path.replace(/journal$/, 'opening/');
    let refreshes = 0, writes = 0, lookups = 0, reads = 0, current = 0, original = '', key = '';
    await page.route(origin + '/**', async route => {
      const request = route.request();
      const url = new URL(request.url());
      const api = url.pathname;
      if (!api.startsWith('/api/')) {
        const asset = openingAssets.get(api === '/finance/cashier' ? '/index.html' : api);
        return asset ? route.fulfill(asset) : route.abort();
      }
      const json = (payload: unknown, status = 200) => route.fulfill({ contentType: 'application/json',
        status, headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(payload) });
      if (api.endsWith('/csrf')) return json({ csrfToken: 'synthetic-cashier-challenge' });
      if (api.endsWith('/refresh')) return json({
        accountId: id(++refreshes > 1 && failure === 'switched' ? 8 : 6), accessToken: 'f'.repeat(128),
        expiresAt: new Date(now + 900000).toISOString() });
      expect(request.method()).toBe('POST');
      expect(url.search).toBe('');
      expect(request.headers()['x-csrf-token']).toBe('synthetic-cashier-challenge');
      expect(request.headers().authorization).toBe('Bearer ' + 'f'.repeat(128));
      if (api === path) {
        if (++reads === 1) return json({ code: 'SOURCE_UNAVAILABLE' }, 503);
        return json({ desk: opened, requests: [], nextAfter: null, totals: {
          collections: 0, pending: 0, discrepancies: 0, dueVnd: 0, declaredVnd: 0,
          pendingVnd: 0, countedVnd: 0, acceptedVnd: 0, shortageVnd: 0, excessVnd: 0 } });
      }
      if (api === prefix + 'current') {
        current++;
        expect(request.headers()['idempotency-key']).toBeUndefined();
        expect(request.postDataJSON()).toEqual({});
        if (failure === 'closed') return json({ code: 'SOURCE_UNAVAILABLE' }, 503);
        if (failure === 'expired') return json({ ...assigned, open: false, end: new Date(now - 1).toISOString() });
        return json({ ...assigned, open: false });
      }
      const k = request.headers()['idempotency-key'];
      expect(k).toMatch(/^[0-9a-f-]{36}$/);
      if (api === prefix + 'confirm') {
        writes++;
        key = k; original = request.postData()!;
        expect(request.postDataJSON()).toEqual({ shiftId: id(2), shiftVersion: 1,
          shiftAssignmentId: id(3), shiftAssignmentVersion: 1, confirmed: true });
        if (failure === 'revoked') return json({ code: 'AUTHORITY_REQUIRED' }, 403);
        return route.abort('connectionreset');
      }
      expect(api).toBe(prefix + 'receipt');
      lookups++;
      expect(k).toBe(key);
      expect(request.postData()).toBe(original);
      return json(failure === 'stale' ? { ...receipt, assignment: { id: id(3), version: 2 } } : receipt);
    });
    await page.goto(origin + '/finance/cashier');
    const button = (name: string) => page.getByRole('button', { name, exact: true });
    if (failure === 'closed' || failure === 'expired') {
      await expect(button('Kiểm tra lại ca')).toBeVisible();
      await expect(button('Mở ca')).toHaveCount(0);
      expect([current, writes, lookups]).toEqual([1, 0, 0]);
      return;
    }
    await expect(button('Mở ca')).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
    await button('Mở ca').click();
    if (failure === 'revoked') {
      await expect(button('Kiểm tra lại ca')).toBeVisible();
      expect([writes, lookups]).toEqual([1, 0]);
      return;
    }
    if (failure === 'hidden' || failure === 'switched') {
      await expect(button('Tra cứu mở ca')).toBeEnabled();
      await page.evaluate(() => window.dispatchEvent(new Event('pagehide')));
      await button('Kiểm tra lại ca').click();
      if (failure === 'switched') {
        await expect(page.getByRole('alert')).toHaveText('Bạn không có quyền xem sổ tại trạm này.');
        await expect(page.getByText('Tổng toàn ca')).toHaveCount(0);
        await expect(button('Mở ca')).toHaveCount(0);
      } else {
        await expect(page.getByText('Tổng toàn ca')).toBeVisible();
      }
      expect([refreshes, current, writes, lookups, reads]).toEqual(
        failure === 'switched' ? [2, 1, 1, 0, 1] : [2, 1, 1, 1, 2]);
      expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
      return;
    }
    await button('Tra cứu mở ca').click();
    await expect.poll(() => lookups).toBe(1);
    if (failure === 'lost') {
      await button('Tải sổ ca').click();
      await expect(page.getByText('Tổng toàn ca')).toBeVisible();
      expect(reads).toBe(2);
    } else {
      await expect(button('Tra cứu mở ca')).toBeEnabled();
      await expect(button('Tải sổ ca')).toHaveCount(0);
    }
    expect([current, writes, lookups]).toEqual([1, 1, 1]);
    expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  });
}

for (const mode of ['lost', 'changed', 'hidden', 'pending', 'holder', 'missing-holder', 'holder-leak', 'denied', 'wrong-actor', 'wrong-receipt']) {
  test('Đóng ca theo toàn sổ và tra chứng từ gốc · ' + mode, async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    const time = Date.now();
    const desk = { shift: { id: id(2), version: 2 }, assignment: { id: id(3), version: 1 },
      start: new Date(time - 3600000).toISOString(), end: new Date(time + 3600000).toISOString() };
    const closed = { ...desk, shift: { id: id(2), version: 3 } };
    const fingerprint = 'b'.repeat(64);
    const detailed = mode.includes('holder');
    const waiting = mode === 'pending' || detailed;
    const count = { receiptId: id(9), recordedAt: new Date(time - 60000).toISOString(), countedVnd: 90000,
      acceptedVnd: 90000, outstandingVnd: 10000, excessVnd: 0, discrepancies: 1 };
    const row = { requestId: id(4), courierId: id(5), collections: 1, recordedAt: new Date(time - 180000).toISOString(),
      dueVnd: 100000, declaredVnd: 100000, count: waiting ? null : count };
    const totals = { collections: 1, dueVnd: 100000, declaredVnd: 100000, excessVnd: 0,
      pending: waiting ? 1 : 0, discrepancies: waiting ? 0 : 1, pendingVnd: waiting ? 100000 : 0,
      countedVnd: waiting ? 0 : 90000, acceptedVnd: waiting ? 0 : 90000, shortageVnd: waiting ? 0 : 10000 };
    const prefix = path.replace(/journal$/, 'closing/');
    let reads = 0, writes = 0, lookups = 0, refreshes = 0, key = '', original = '';
    await page.route(origin + '/**', async route => {
      const request = route.request();
      const url = new URL(request.url());
      const api = url.pathname;
      if (!api.startsWith('/api/')) {
        const asset = (detailed ? holderAssets : closingAssets).get(api === '/finance/cashier' ? '/index.html' : api);
        return asset ? route.fulfill(asset) : route.abort();
      }
      const json = (data: unknown, status = 200) => route.fulfill({ contentType: 'application/json', status,
        headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(data) });
      if (api.endsWith('/csrf')) return json({ csrfToken: 'synthetic-cashier-challenge' });
      if (api.endsWith('/refresh')) return json({ accountId: id(++refreshes > 1 && mode === 'wrong-actor' ? 8 : 6),
        accessToken: 'f'.repeat(128), expiresAt: new Date(time + 900000).toISOString() });
      expect(request.method()).toBe('POST');
      expect(url.search).toBe('');
      expect(request.headers()['x-csrf-token']).toBe('synthetic-cashier-challenge');
      expect(request.headers().authorization).toBe('Bearer ' + 'f'.repeat(128));
      if (api === path) return json({ desk, totals, nextAfter: null, requests: [row] });
      const k = request.headers()['idempotency-key'];
      if (api === prefix + 'review') {
        reads++;
        expect(request.postDataJSON()).toEqual({ desk });
        expect(k).toBeUndefined();
        if (mode === 'denied') return json({ code: 'AUTHORITY_REQUIRED' }, 403);
        if (mode === 'holder' || mode === 'holder-leak') return json({ desk, totals, fingerprint, pending: [
          { collectionId: id(7), holder: 'UNKNOWN', dueVnd: 100000,
            ...(mode === 'holder-leak' ? { actor: id(8) } : {}) },
        ] });
        return json({ desk, totals: mode === 'changed' ? { ...totals, dueVnd: 200000 } : totals, fingerprint });
      }
      if (api === prefix + 'confirm') {
        writes++;
        key = k; original = request.postData()!;
        expect(k).toMatch(/^[0-9a-f-]{36}$/);
        expect(request.postDataJSON()).toEqual({ desk, fingerprint, confirmed: true });
        return route.abort('connectionreset');
      }
      expect(api).toBe(prefix + 'receipt');
      expect(k).toBe(key);
      expect(request.postData()).toBe(original);
      lookups++;
      return json(mode === 'wrong-receipt' ? desk : closed);
    });
    await page.goto(origin + '/finance/cashier');
    const button = (name: string) => page.getByRole('button', { name, exact: true });
    if (waiting && !detailed) {
      await expect(page.getByText(/Còn khoản chưa kiểm đếm/)).toBeVisible();
      await expect(button('Xem trước khi đóng ca')).toHaveCount(0);
      expect([reads, writes]).toEqual([0, 0]);
      return;
    }
    await button('Xem trước khi đóng ca').click();
    if (mode === 'holder') await expect(page.getByText('Chưa xác định', { exact: true })).toBeVisible();
    if (mode === 'changed' || mode === 'denied' || mode === 'missing-holder' || mode === 'holder-leak') {
      await expect(page.getByRole('alert')).toBeVisible();
      await expect(button('Xác nhận đóng ca')).toHaveCount(0);
      expect(writes).toBe(0);
      return;
    }
    await button('Xác nhận đóng ca').click();
    await expect(button('Tra cứu đóng ca')).toBeEnabled();
    if (mode === 'hidden' || mode === 'wrong-actor') {
      await page.evaluate(() => window.dispatchEvent(new Event('pagehide')));
      await button('Kiểm tra lại ca').click();
      if (mode === 'wrong-actor') {
        await expect(page.getByRole('alert')).toContainText('không có quyền');
        expect([writes, lookups]).toEqual([1, 0]);
        return;
      }
    } else {
      await button('Tra cứu đóng ca').click();
      if (mode === 'wrong-receipt') {
        await expect(button('Tra cứu đóng ca')).toBeEnabled();
        expect([writes, lookups]).toEqual([1, 1]);
        return;
      }
      await button('Xem biên nhận đóng ca').click();
    }
    await expect(page.getByRole('heading', { name: 'Đã đóng ca' })).toBeVisible();
    expect(writes).toBe(1);
    expect(lookups).toBeGreaterThan(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
  });
}

for (const scenario of ['assign','replace','active','denied','disclosure','no-store','closed','missing'] as const) {
  test('Phân ca tại trạm · ' + scenario, async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    const original = { shift: { id: id(2), version: 1 }, assignment: { id: id(3), version: 1 }, cashierId: id(4),
      action: 'ASSIGN', start: '2026-12-18T01:00:00Z', end: '2026-12-18T09:00:00Z',
      recordedAt: '2026-12-18T00:00:00Z', reason: null, replaceable: scenario !== 'active' };
    let writes = 0, reads = 0;
    const calls: { key: string; body: string }[] = [];
    await page.route(origin + '/**', async route => {
      const req = route.request(), url = new URL(req.url()), api = url.pathname;
      if (!api.startsWith('/api/')) {
        const asset = closingAssets.get(api.startsWith('/ops/') ? '/index.html' : api);
        return asset ? route.fulfill(asset) : route.abort();
      }
      const reply = (value: unknown, status = 200, cache = 'no-store') => route.fulfill({ status,
        contentType: 'application/json', headers: { 'Cache-Control': cache }, body: JSON.stringify(value) });
      if (api.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-manager-csrf-token' });
      if (api.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: id(20), expiresAt: new Date(Date.now()+900000).toISOString() });
      if (api.endsWith('/me')) return reply({ accountId: id(20), displayName: 'Station Manager', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
      if (api === '/api/v1/ops/sites') return reply({ sites: [{ id: id(1), code: 'TEST-ORIGIN', name: 'Synthetic Station',
        type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ'], effectiveFrom: original.start, effectiveTo: null }] });
      if (!api.startsWith('/api/v1/ops/sites/' + id(1) + '/cashier-shifts/')) return route.abort();
      expect(req.method()).toBe('POST');
      expect(req.headers()['x-csrf-token']).toBe('synthetic-manager-csrf-token');
      expect(req.headers().authorization).toBe('Bearer ' + 'o'.repeat(128));
      expect(url.search).toBe('');
      const key = req.headers()['idempotency-key'];
      if (api.endsWith('/candidates')) {
        expect(key).toBeUndefined();
        if (scenario === 'denied') return reply({ code: 'AUTHORITY_REQUIRED' },403);
        if (scenario === 'missing') return reply([]);
        return reply([{ accountId: id(5), displayName: 'Thu ngân B', ...(scenario === 'disclosure' ? { personId: id(6) } : {}) }],
          200,scenario === 'no-store' ? 'public' : 'no-store');
      }
      if (api.endsWith('/list')) return reply({ rows: [scenario === 'closed'
        ? { ...original, action: 'CLOSE', replaceable: false, shift: { id: id(2), version: 2 } } : original], nextAfter: null });
      if (api.endsWith('/history')) return reply([{ ...original, replaceable: false },
        ...(scenario === 'closed' ? [{ ...original, action: 'CLOSE', replaceable: false, shift: { id: id(2), version: 2 } }] : [])]);
      calls.push({ key, body: req.postData()! });
      if (api.endsWith('/confirm')) { writes++; return route.abort(); }
      expect(api.endsWith('/receipt')).toBe(true);
      reads++;
      const version = scenario === 'replace' ? 2 : 1;
      return reply({ shift: { id: id(2), version }, assignment: { id: id(3), version }, recordedAt: original.recordedAt });
    });
    await page.goto(origin + '/ops/cashier-shifts');
    const roster = page.getByRole('region',{name:'Danh sách ca'});
    if (['denied','disclosure','no-store'].includes(scenario)) {
      await expect(page.locator('.ca-roster [role=alert]')).toBeVisible();
      await expect(roster).toHaveCount(0);
    } else {
      await expect(roster).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      if (scenario === 'missing') await expect(page.getByText(/Chưa có thu ngân/)).toBeVisible();
      else if (scenario !== 'assign') {
        await roster.getByRole('button',{ name: /Lịch sử ca/ }).click();
        await expect(page.locator('.ca-roster li').first()).toBeVisible();
      }
      if (scenario === 'active' || scenario === 'closed') await expect(page.getByText(/Không thể đổi thu ngân/)).toBeVisible();
      if (scenario === 'assign' || scenario === 'replace') {
        if (scenario === 'assign') {
          const start = page.getByLabel('Bắt đầu');
          const end = page.getByLabel('Kết thúc');
          await expect(start).toBeVisible();
          expect(await start.evaluate(input => input.clientWidth)).toBe(await end.evaluate(input => input.clientWidth));
          await start.fill('2026-12-18T08:00');
          await end.fill('2026-12-18T16:00');
        }
        await page.getByLabel('Thu ngân phụ trách').selectOption(id(5));
        await page.getByLabel(/Tôi đã kiểm tra/).check();
        await page.getByRole('button',{ name: scenario === 'assign' ? 'Phân công ca' : 'Đổi thu ngân', exact: true }).click();
        await page.getByRole('button',{ name: 'Tra biên nhận gốc' }).click();
        await expect(page.getByText(/Đã ghi nhận phân công/)).toBeVisible();
        expect(calls[0].key).toBeTruthy();
        expect(calls[1]).toEqual(calls[0]);
        const command = JSON.parse(calls[0].body);
        expect(command.cashierId).toBe(id(5));
        if (scenario === 'assign') expect(command.assign).toEqual({ start: original.start, end: original.end });
        else expect(command.replace).toEqual({ shiftId: id(2), shiftVersion: 1, shiftAssignmentId: id(3), shiftAssignmentVersion: 1, reason: 'STAFF_CHANGE' });
      }
    }
    expect(writes).toBe(['assign','replace'].includes(scenario) ? 1 : 0);
    expect(reads).toBe(writes);
  });
}
