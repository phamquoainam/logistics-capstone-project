import { test, expect, type Locator } from '@playwright/test';
const id = (n: number) => '88888888-8888-4888-8888-' + String(n).padStart(12, '0');
for (const width of [1280, 390]) test('Station queue ' + width, async ({ page }) => {
  await page.setViewportSize({width,height:900});
  let status = 200;
  let stationId = id(1);
  let empty = false;
  let paginated = false;
  let cacheSafe = true;
  let calls = 0;
  const commands: string[] = [];
  let original = '';
  let finalKey = '';
  const label = 'AP-P-' + id(5).replaceAll('-', '');
  // Intercepted UI fixture only. The integrated host has a separate acceptance run.
  const errors: string[] = [];
  page.on('pageerror', e => errors.push(e.name));
  const item = { confirmation: id(2), shipment: id(3), confirmedAt: '2026-12-17T12:00:01Z', count: 2 };
  await page.route('**/api/v1/**', async route => {
    const req = route.request(), path = new URL(req.url()).pathname;
    const reply = (value: unknown, status = 200) => route.fulfill({ status, headers: cacheSafe ? { 'Cache-Control': 'no-store' } : {}, contentType: 'application/json', body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-ops-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: id(26), expiresAt: new Date(Date.now()+900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: id(26), displayName: 'Nhân viên thử nghiệm', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path === '/api/v1/ops/sites') return reply({ sites: [{ id: stationId, code: 'TEST-DEST', name: 'Trạm thử nghiệm', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ','LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null }] });
    if (path.includes('/handbacks')) {
      if (req.method() === 'POST') {
        const operation = path.split('/').at(-1)!;
        commands.push(operation);
        const headers = req.headers();
        expect(headers['x-csrf-token']).toBe('synthetic-ops-csrf-token');
        expect(headers.authorization).toBe('Bearer ' + 'o'.repeat(128));
        expect(headers['if-match']).toBeUndefined();
        if (req.postDataJSON().operation === 'CONFIRM') {
          expect(req.postDataJSON()).toEqual({ operation: 'CONFIRM', stationVersion: 3, confirmation: id(2),
            shipment: id(3), scanIds: [id(6), id(7)], confirmed: true });
          if (operation === 'confirm') {
            finalKey = headers['idempotency-key'];
            expect(finalKey).toMatch(/^[a-f0-9-]{36}$/);
            expect(finalKey).not.toBe(original);
            return route.abort();
          }
          expect(operation).toBe('recovery');
          expect(headers['idempotency-key']).toBe(finalKey);
          return reply({ receipt: id(81), count: commands.length === 5 ? 1 : 2 });
        }
        expect(req.postDataJSON()).toEqual({ operation: 'SCAN', stationVersion: 3, confirmation: id(2),
          shipment: id(3), parcel: id(5), label });
        if (operation === 'scans') {
          original = headers['idempotency-key'];
          expect(original).toMatch(/^[a-f0-9-]{36}$/);
          return route.abort();
        }
        expect(operation).toBe('recovery');
        expect(headers['idempotency-key']).toBe(original);
        if (commands.length === 2) return reply({ scan: id(6) });
        return reply({ scan: id(7) });
      }
      calls++;
      expect(req.method()).toBe('GET');
      if (status !== 200) return reply({code: status===403?'AUTHORITY_REQUIRED':'HANDBACK_QUEUE_UNAVAILABLE'},status);
      if (path.endsWith('/handbacks') && paginated) {
        const query = new URL(req.url()).search;
        if (query) {
          expect(query).toBe('?after=' + id(29) + '&stationVersion=3');
          return reply({ stationVersion: 3, items: [{ ...item, confirmation: id(30), shipment: id(130) }], next: null });
        }
        const items = Array.from({length:20}, (_, i) => ({ ...item, confirmation: id(10 + i), shipment: id(110 + i) }));
        return reply({ stationVersion: 3, items, next: { after: id(29), stationVersion: 3 } });
      }
      if (path.endsWith('/handbacks')) return reply({ stationVersion: 3, items: empty ? [] : [item], next: null });
      if (path.endsWith('/'+id(2))) return reply({stationVersion:3,summary:item,parcels:[{parcel:id(4),scan:id(6),scannedAt:'2026-12-17T12:04:00Z'},commands.length ? {parcel:id(5),scan:id(7),scannedAt:'2026-12-17T12:05:00Z'} : {parcel:id(5),scan:null,scannedAt:null}]});
    }
    return reply({},404);
  });
  await page.goto('/ops/handbacks');
  if (process.env.VITE_STATION_HANDBACK_ENABLED !== 'true') {
    await expect(page).toHaveURL(/\/ops\/station$/);
    await expect(page.getByRole('link', { name: 'Nhận lại kiện' })).toHaveCount(0);
    expect(calls).toBe(0);
    return;
  }
  const view = page.getByRole('button',{name:/Xem kiện của lô/});
  await expect(page.getByRole('row').filter({ hasText: item.shipment })).toContainText(item.confirmation);
  await view.click({ timeout:8000 });
  await expect(page.locator('.hb-page .si-detail')).toContainText('Mã xác nhận của nhân viên giao hàng ' + item.confirmation);
  await expect(page.getByRole('heading',{name:'Kiện trong lô'})).toBeFocused();
  await expect(page.getByText(/Bạn đã quét 1\/2/)).toBeVisible();
  await expect(page.getByText('Chưa quét')).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
  expect(await page.locator('.hb-page .si-table').evaluateAll(elements => elements.every(el => el.scrollWidth <= el.clientWidth + 1))).toBeTruthy();
  expect(await page.getByRole('columnheader').evaluateAll(headers => headers.every(th => th.scrollWidth <= th.clientWidth + 1))).toBeTruthy();
  if (width === 1280) expect(await page.locator('.iw-logo img').evaluate((el: HTMLImageElement) => el.naturalWidth > 0)).toBeTruthy();

  const barcode = page.getByLabel('Mã vạch trên kiện');
  for (const unexpected of [id(4), id(8)]) {
    await barcode.fill('AP-P-' + unexpected.replaceAll('-', ''));
    await barcode.press('Enter');
    await expect(page.getByRole('alert')).toContainText('không khớp');
  }
  expect(commands).toEqual([]);
  await barcode.fill(label);
  await barcode.press('Enter');
  await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
  await expect(barcode).toHaveCount(0);
  await expect(page.getByRole('button',{name:'Tải lại danh sách'})).toBeDisabled();
  await expect(page.getByRole('button',{name:'Đóng chi tiết'})).toBeDisabled();
  await expect(view).toBeDisabled();
  async function lookupWithKeyboard(button: Locator) {
    await expect(button).toBeFocused();
    await expect(button).toHaveAccessibleDescription(/Chưa xác minh/);
    await page.keyboard.press('Enter');
  }
  async function leaveAndReturn(button?: Locator) {
    const menu = page.getByRole('button', { name: 'Mở menu nội bộ' });
    if (await menu.isVisible()) await menu.click();
    await page.locator('a[href="/ops/inventory"]').click();
    await expect(page).toHaveURL(/\/ops\/inventory$/);
    await page.goBack();
    if (button) await expect(button).toBeFocused();
    else await expect(page.getByRole('alert')).toContainText('Không còn quyền');
    await expect(view).toHaveCount(0);
    await expect(page.getByText(id(3))).toHaveCount(0);
    await expect(barcode).toHaveCount(0);
  }
  const recover = page.getByRole('button', { name: 'Tra lại biên nhận quét' });
  await lookupWithKeyboard(recover);
  await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
  await expect(page.getByText(/Bạn đã quét 1\/2/)).toBeVisible();
  if (width === 390) await leaveAndReturn(recover);
  await lookupWithKeyboard(recover);
  await expect(page.getByText(/Bạn đã quét 2\/2/)).toBeVisible();
  await expect(recover).toHaveCount(0);
  expect(commands).toEqual(['scans','recovery','recovery']);
  expect(await page.evaluate(() => JSON.stringify([localStorage,sessionStorage]))).not.toContain(label);
  await page.getByRole('button',{name:'Đóng chi tiết'}).click();
  await expect(view).toBeFocused();
  await view.click();
  const confirm = page.getByRole('button', {name:'Xác nhận nhận đủ kiện'});
  await expect(confirm).toBeDisabled();
  await page.getByRole('checkbox', {name:/Tôi đã đối chiếu/}).check();
  await confirm.click();
  const receipt = page.getByRole('button', {name:'Tra lại biên nhận trạm'});
  await expect(receipt).toBeVisible();
  await expect(confirm).toHaveCount(0);
  await expect(page.getByRole('button', {name:'Đóng chi tiết'})).toBeDisabled();
  await lookupWithKeyboard(receipt);
  await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
  await expect(page.getByText(id(81))).toHaveCount(0);
  empty = true;
  await leaveAndReturn(receipt);
  await lookupWithKeyboard(receipt);
  await expect(page.getByText(id(81))).toBeVisible();
  empty = false;
  await expect(view).toHaveCount(0);
  expect(commands).toEqual(['scans','recovery','recovery','confirm','recovery','recovery']);
  expect(await page.evaluate(() => JSON.stringify([localStorage,sessionStorage]))).not.toContain(finalKey);
  await page.getByRole('button', {name:'Xem các lô còn chờ'}).click();
  await expect(view).toBeVisible();
  cacheSafe = false;
  await view.click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
  await expect(page.getByText(id(3))).toHaveCount(0);
  await expect(page.getByRole('heading',{name:'Kiện trong lô'})).toHaveCount(0);
  cacheSafe = true;
  paginated = true;
  await page.getByRole('button',{name:'Tải lại danh sách'}).click();
  await expect(view).toHaveCount(20);
  await page.getByRole('button',{name:'Trang sau'}).click();
  await expect(page.getByText(id(130))).toBeVisible();
  await expect(page.getByText(id(30), { exact: true })).toBeVisible();
  await expect(page.getByText(id(10), { exact: true })).toHaveCount(0);
  await expect(view).toHaveCount(1);
  await expect(page.getByRole('button',{name:'Trang sau'})).toBeDisabled();
  await page.getByRole('button',{name:'Trang trước'}).click();
  await expect(view).toHaveCount(20);
  await expect(page.getByText(id(130))).toHaveCount(0);
  paginated = false;
  status=503;
  await page.getByRole('button',{name:'Tải lại danh sách'}).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
  await expect(page.getByText(id(3))).toHaveCount(0);
  status=200;
  empty=true;
  await page.getByRole('button',{name:'Tải lại danh sách'}).click();
  await expect(page.getByText(/Không có hồ sơ/)).toBeVisible();
  empty=false;
  await page.getByRole('button',{name:'Tải lại danh sách'}).click();
  await expect(view).toBeVisible();
  status=403;
  await view.click();
  await expect(page.getByRole('alert')).toContainText('không có quyền');
  await expect(view).toHaveCount(0);
  await expect(page.getByText(item.confirmation, { exact: true })).toHaveCount(0);
  expect(calls).toBe(width === 390 ? 15 : 14);
  // The same visible code must never authorize recovery against a replacement Station.
  status = 200;
  await page.getByRole('button', { name: 'Tải lại trạm' }).click();
  await view.click();
  await page.getByRole('checkbox', {name:/Tôi đã đối chiếu/}).check();
  await confirm.click();
  await expect(receipt).toBeFocused();
  stationId = id(99);
  await leaveAndReturn();
  await expect(receipt).toHaveCount(0);
  stationId = id(1);
  await page.getByRole('button', { name: 'Tải lại trạm' }).click();
  await expect(view).toBeVisible();
  await expect(receipt).toHaveCount(0);
  expect(commands).toEqual(['scans','recovery','recovery','confirm','recovery','recovery','confirm']);
  expect(errors).toEqual([]);
});
