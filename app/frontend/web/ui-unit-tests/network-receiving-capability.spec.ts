import { test, expect } from '@playwright/test';
import type { BrowserContext, Page } from '@playwright/test';
import { adminContext, adminUser } from './support/admin-data';

// Synthetic intercepted UI regressions only, not genuine Network/PG acceptance.
const origin = 'https://network-receiving.example.invalid', base = '/api/v1/admin/carrier-sites';
const station = { id: '30000000-0000-4000-8000-000000000001', code: 'SYNTHETIC-FINAL', name: 'Station nhận hàng', type: 'STATION', state: 'ACTIVE', version: 1, locationText: 'Địa điểm thử nghiệm', areaCode: 'SIM-A2', timezone: 'Asia/Ho_Chi_Minh', capabilities: ['SITE_READ', 'STATION_INTAKE', 'LINEHAUL_RECEIVING'], provenance: 'SIMULATION', outgoing: [] };
const hub = { ...station, id: '30000000-0000-4000-8000-000000000002', code: 'SYNTHETIC-HUB', name: 'Hub nhận hàng', type: 'HUB', capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'] };

async function fixture(context: BrowserContext, options: { writer?: boolean; invalidCapabilities?: unknown; invalidDetail?: Record<string, unknown> } = {}) {
  const calls: { method: string; path: string }[] = [], writes: { body: Record<string, unknown>; ifMatch: string }[] = [];
  const user = options.writer ? { ...adminUser, grants: [...adminUser.grants, { role: 'ADMIN_NETWORK_WRITE', scopeType: 'IDENTITY', scopeId: adminUser.grants[0].scopeId }] } : adminUser;
  await context.route(origin + '/**', async route => {
    const request = route.request(), url = new URL(request.url());
    if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    calls.push({ method: request.method(), path: url.pathname });
    const reply = (body: unknown, status = 200, headers: Record<string, string> = {}) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ...headers }, body: JSON.stringify(body) });
    if (url.pathname === '/api/v1/auth/csrf') return reply({ csrfToken: 'synthetic-network-capabilities-csrf' });
    if (url.pathname === '/api/v1/auth/refresh') return reply({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user });
    if (url.pathname === '/api/v1/auth/me') return reply(user);
    if (url.pathname === '/api/v1/admin/dashboard/context') return reply(adminContext());
    if (url.pathname === base) return reply({ items: options.invalidCapabilities === undefined ? [station, hub] : [{ ...station, capabilities: options.invalidCapabilities }], total: options.invalidCapabilities === undefined ? 2 : 1, page: Number(url.searchParams.get('page')), size: 20 });
    for (const site of [station, hub]) {
      if (url.pathname === base + '/' + site.id) return reply(site === station ? { ...site, ...options.invalidDetail } : site);
      if (url.pathname === base + '/' + site.id + '/versions') {
        if (request.method() === 'GET') return reply({ items: [{ id: site.id, code: site.code, type: site.type, version: site.version, provenance: site.provenance, configuration: { name: site.name, locationText: site.locationText, areaCode: site.areaCode, latitude: null, longitude: null, timezone: site.timezone, operatingHours: {}, capabilities: site.capabilities, state: site.state, effectiveFrom: new Date(Date.now() - 60000).toISOString(), effectiveTo: null } }], nextBeforeVersion: null });
        if (!options.writer) return reply({ code: 'ACCESS_DENIED' }, 403);
        const key = request.headers()['idempotency-key'], ifMatch = request.headers()['if-match'];
        if (!key || ifMatch !== '"v1"') return reply({ code: 'VALIDATION_FAILED' }, 400);
        writes.push({ body: request.postDataJSON(), ifMatch });
        return reply({ operationId: key, targetId: site.id, operation: 'SITE_VERSION', committedVersion: 2, outcome: 'COMMITTED', replayed: false }, 201, { ETag: '"v2"', Location: base + '/' + site.id });
      }
    }
    return reply({ code: 'ACCESS_DENIED' }, 403);
  });
  return { calls, writes };
}

async function edit(page: Page, code: string) {
  await page.goto(origin + '/admin/network');
  await page.getByRole('button', { name: 'Xem ' + code, exact: true }).click();
  const editor = page.getByRole('region', { name: 'Cấu hình và lịch sử mạng lưới', exact: true });
  await editor.getByRole('button', { name: 'Đọc lịch sử', exact: true }).click();
  await editor.getByRole('button', { name: 'Tạo phiên bản từ cấu hình này', exact: true }).click();
  return editor.getByRole('form', { name: 'Chỉnh sửa cấu hình mạng lưới', exact: true });
}

test('new Station explains the fixed drop-off binding before saving, not for a Hub', async ({ page, context }) => {
  const f = await fixture(context, { writer: true });
  await page.goto(origin + '/admin/network');
  await page.getByRole('button', { name: 'Tạo điểm', exact: true }).click();
  const notice = page.getByText(/Mã điểm không thể đổi sau khi lưu/);
  await expect(notice).toBeVisible();
  await page.getByLabel('Loại địa điểm', { exact: true }).selectOption('HUB');
  await expect(notice).toHaveCount(0);
  expect(f.writes).toHaveLength(0);
});

test('accepted Receiving capability is visible in Carrier list and both site details without write authority', async ({ page, context }) => {
  const f = await fixture(context);await page.goto(origin + '/admin/network');
  for (const site of [station, hub]) {
    await page.getByRole('button', { name: 'Xem ' + site.code, exact: true }).click();
    await expect(page.getByRole('region', { name: 'Chi tiết điểm Carrier', exact: true })).toContainText('LINEHAUL_RECEIVING');
  }
  await expect(page.getByRole('button', { name: 'Tạo điểm', exact: true })).toHaveCount(0);
  expect(f.calls.filter(c => c.path.startsWith(base)).every(c => c.method === 'GET')).toBe(true);
});

for (const site of [station, hub]) test('renaming ' + site.type + ' preserves Receiving and other capabilities without removal confirmation', async ({ page, context }) => {
  const f = await fixture(context, { writer: true }), form = await edit(page, site.code);
  await form.getByLabel('Tên địa điểm', { exact: true }).fill(site.name + ' đổi tên');await form.getByLabel('Lý do thay đổi', { exact: true }).fill('Synthetic name-only revision');
  await expect(form.getByRole('checkbox', { name: /Tôi đã kiểm tra ảnh hưởng/ })).toHaveCount(0);
  await form.getByRole('button', { name: 'Lưu phiên bản', exact: true }).click();
  await expect(page.getByText('Đã ghi nhận phiên bản.', { exact: false })).toBeVisible();
  expect(f.writes).toHaveLength(1);expect(f.writes[0].ifMatch).toBe('"v1"');expect([...f.writes[0].body.capabilities as string[]].sort()).toEqual([...site.capabilities].sort());
  expect(f.writes[0].body).not.toHaveProperty('type');
});

test('removing Receiving requires explicit impact confirmation and preserves the other selected capabilities', async ({ page, context }) => {
  const f = await fixture(context, { writer: true }), form = await edit(page, station.code);
  await form.getByRole('checkbox', { name: 'Cho phép tiếp nhận đường dài', exact: true }).uncheck();
  await form.getByLabel('Lý do thay đổi', { exact: true }).fill('Synthetic explicit Receiving removal');
  const confirm = form.getByRole('checkbox', { name: /Tôi đã kiểm tra ảnh hưởng/ });await expect(confirm).toBeVisible();
  expect(await form.evaluate(element => (element as HTMLFormElement).checkValidity())).toBe(false);
  await form.getByRole('button', { name: 'Lưu phiên bản', exact: true }).click();expect(f.writes).toHaveLength(0);
  await confirm.check();await form.getByRole('button', { name: 'Lưu phiên bản', exact: true }).click();
  await expect(page.getByText('Đã ghi nhận phiên bản.', { exact: false })).toBeVisible();
  expect(f.writes).toHaveLength(1);expect(f.writes[0].body.capabilities).toEqual(['SITE_READ', 'STATION_INTAKE']);
});

for (const [name, invalidCapabilities] of [['unknown', ['SITE_READ', 'UNKNOWN_CAPABILITY']], ['duplicate', ['SITE_READ', 'SITE_READ']], ['nested', [['SITE_READ']]]] as const) test('Carrier list rejects ' + name + ' capability data', async ({ page, context }) => {
  const f = await fixture(context, { invalidCapabilities });await page.goto(origin + '/admin/network');
  await expect(page.getByRole('alert')).toBeVisible();await expect(page.getByRole('table')).toHaveCount(0);
  expect(f.calls.filter(c => c.path.startsWith(base)).every(c => c.method === 'GET')).toBe(true);
});

test('changing the impact after confirmation blocks Station edits until the current changes are reviewed', async ({ page, context }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const f = await fixture(context, { writer: true });
  const form = await edit(page, station.code);
  const receiving = form.getByRole('checkbox', { name: 'Cho phép tiếp nhận đường dài' });
  const intake = form.getByRole('checkbox', { name: 'Cho phép tiếp nhận tại Station' });
  const siteRead = form.getByRole('checkbox', { name: 'Cho phép đọc địa điểm' });
  const state = form.getByLabel('Trạng thái cấu hình', { exact: true });
  const confirm = form.getByRole('checkbox', { name: /Tôi đã kiểm tra ảnh hưởng/ });
  const save = form.getByRole('button', { name: 'Lưu phiên bản' });
  await form.getByLabel('Lý do thay đổi').fill('Kiểm tra thay đổi phạm vi tại Station');
  await receiving.uncheck();
  await confirm.check();
  await intake.uncheck();
  await expect(confirm).not.toBeChecked();
  await expect(confirm).toHaveAccessibleDescription(/SYNTHETIC-FINAL.*tiếp nhận tại Station, tiếp nhận đường dài/);
  await confirm.scrollIntoViewIfNeeded();
  await expect(form.getByRole('status')).toBeInViewport();
  expect(await form.evaluate(element => element.scrollWidth <= element.clientWidth)).toBe(true);
  await save.click();
  expect(f.writes).toHaveLength(0);
  await confirm.check();
  await siteRead.uncheck();
  await expect(confirm).not.toBeChecked();
  await siteRead.check();
  await confirm.check();
  await state.selectOption('INACTIVE');
  await expect(confirm).toHaveAccessibleDescription(/SYNTHETIC-FINAL sẽ ngừng hoạt động/);
  await expect(confirm).not.toBeChecked();
  await confirm.check();
  await state.selectOption('ACTIVE');
  await expect(confirm).not.toBeChecked();
  await confirm.focus();
  await page.keyboard.press('Space');
  await save.click();
  await expect(page.getByText('Đã ghi nhận phiên bản.', { exact: false })).toBeVisible();
  expect(f.writes).toHaveLength(1);
  expect(f.writes[0].body.capabilities).toEqual(['SITE_READ']);
  expect(f.writes[0].body.state).toBe('ACTIVE');
});

for (const [field, invalid] of [['type', ['STATION']], ['state', ['ACTIVE']]] as const) {
  test('Carrier detail rejects an array in ' + field + ' and clears the preceding selection', async ({ page, context }) => {
    const f = await fixture(context, { invalidDetail: { [field]: invalid } });
    await page.goto(origin + '/admin/network');
    const detail = page.getByRole('region', { name: 'Chi tiết điểm Carrier', exact: true });
    await page.getByRole('button', { name: 'Xem ' + hub.code, exact: true }).click();
    await expect(detail).toContainText(hub.code);
    await page.getByRole('button', { name: 'Xem ' + station.code, exact: true }).click();
    await expect(page.getByRole('alert')).toBeVisible();
    await expect(detail).toHaveCount(0);
    expect(f.calls.filter(c => c.path.startsWith(base)).every(c => c.method === 'GET')).toBe(true);
  });
}
