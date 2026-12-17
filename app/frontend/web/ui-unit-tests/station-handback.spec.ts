import { test, expect } from '@playwright/test';
const id = (n: number) => '88888888-8888-4888-8888-' + String(n).padStart(12, '0');
for (const width of [1280, 390]) test('Station queue ' + width, async ({ page }) => {
  await page.setViewportSize({width,height:900});
  let status = 200;
  let empty = false;
  let calls = 0;
  // Intercepted UI fixture only. The integrated host has a separate acceptance run.
  const errors: string[] = [];
  page.on('pageerror', e => errors.push(e.name));
  const item = { confirmation: id(2), shipment: id(3), confirmedAt: '2026-12-17T12:00:01Z', count: 2 };
  await page.route('**/api/v1/**', async route => {
    const req = route.request(), path = new URL(req.url()).pathname;
    const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-ops-csrf-token' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: id(26), expiresAt: new Date(Date.now()+900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: id(26), displayName: 'Nhân viên thử nghiệm', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path === '/api/v1/ops/sites') return reply({ sites: [{ id: id(1), code: 'TEST-DEST', name: 'Trạm thử nghiệm', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ','LINEHAUL_RECEIVING'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null }] });
    if (path.includes('/handbacks')) {
      calls++;
      expect(req.method()).toBe('GET');
      if (status !== 200) return reply({code: status===403?'AUTHORITY_REQUIRED':'HANDBACK_QUEUE_UNAVAILABLE'},status);
      if (path.endsWith('/handbacks')) return reply({ stationVersion: 3, items: empty ? [] : [item], next: null });
      if (path.endsWith('/'+id(2))) return reply({stationVersion:3,summary:item,parcels:[{parcel:id(4),scan:id(6),scannedAt:'2026-12-17T12:04:00Z'},{parcel:id(5),scan:null,scannedAt:null}]});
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
  await view.click({ timeout:8000 });
  await expect(page.getByRole('heading',{name:'Kiện trong lô'})).toBeFocused();
  await expect(page.getByText(/Bạn đã quét 1\/2/)).toBeVisible();
  await expect(page.getByText('Chưa quét')).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
  expect(await page.locator('.hb-page .si-table').evaluateAll(elements => elements.every(el => el.scrollWidth <= el.clientWidth + 1))).toBeTruthy();
  if (width === 1280) expect(await page.locator('.iw-logo img').evaluate((el: HTMLImageElement) => el.naturalWidth > 0)).toBeTruthy();

  await page.getByRole('button',{name:'Đóng chi tiết'}).click();
  await expect(view).toBeFocused();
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
  expect(calls).toBe(6);
  expect(errors).toEqual([]);
});
