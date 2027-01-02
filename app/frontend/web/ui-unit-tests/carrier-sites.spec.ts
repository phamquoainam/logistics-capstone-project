import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
import { fileURLToPath } from 'node:url';
import { adminContext, adminUser } from './support/admin-data';
import { coverageReady } from '../runtime-tests/support/network-coverage-recovery';

// Intercepted, synthetic presentation tests; not Backend/PG18 or M0 acceptance.
const origin = 'https://carrier-sites.example.invalid';
const base = '/api/v1/admin/carrier-sites';
const site = {
  id: '30000000-0000-4000-8000-000000000001', code: 'SIM-STATION-A', name: 'Station thử nghiệm A',
  type: 'STATION', state: 'ACTIVE', version: 1, locationText: 'Địa điểm thử nghiệm',
  areaCode: 'SIM-A', timezone: 'Asia/Ho_Chi_Minh', capabilities: ['SITE_READ'],
  provenance: 'SIMULATION', outgoing: [{
    id: '30000000-0000-4000-8000-000000000004', toSiteId: '30000000-0000-4000-8000-000000000002',
    serviceCode: 'ROAD_STANDARD', datasetVersion: 'ARGO-SIM-COVERAGE-1', dropOffCode: 'SIM-DROP-A',
  }],
};

const coverageBase = '/api/v1/admin/network-coverage';
const publishedCoverage = {
  id: '30000000-0000-4000-8000-000000000003', version: 2, state: 'PUBLISHED', provenance: 'LOCAL_TEST',
  configuration: { datasetVersion: 'ARGO-SIM-COVERAGE-1', serviceCode: 'ROAD_STANDARD', fromAreaCode: 'SIM-A', toAreaCode: 'SIM-B',
    originSiteId: site.id, destinationSiteId: '30000000-0000-4000-8000-000000000002', linkId: '30000000-0000-4000-8000-000000000004',
    effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null },
};

async function fixture(context: BrowserContext, options: { denied?: boolean; unavailableDetail?: boolean; foreignDetail?: boolean; unavailableList?: boolean; unavailableContext?: boolean; coverageFailures?: number; coverageDenied?: boolean; draft?: boolean } = {}) {
  const calls: { method: string; path: string; search: string }[] = [];
  const coverageRecord = options.draft ? { ...publishedCoverage, version: 1, state: 'DRAFT' } : publishedCoverage;
  const user = options.draft ? { ...adminUser, grants: [...adminUser.grants, { role: 'ADMIN_NETWORK_WRITE', scopeType: 'IDENTITY', scopeId: adminUser.grants[0].scopeId }] } : adminUser;
  let detailReads = 0, filteredReads = 0, contextReads = 0, coverageReads = 0;
  await context.route(origin + '/**', async route => {
    const request = route.request(), url = new URL(request.url());
    if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    calls.push({ method: request.method(), path: url.pathname, search: url.search });
    const reply = (value: unknown, status = 200, headers: Record<string, string> = {}) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ...headers }, body: JSON.stringify(value) });
    if (url.pathname === '/api/v1/auth/csrf') return reply({ csrfToken: 'synthetic-carrier-sites-csrf' });
    if (url.pathname === '/api/v1/auth/refresh') return reply({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user });
    if (url.pathname === '/api/v1/auth/me') return reply(user);
    if (url.pathname === '/api/v1/admin/dashboard/context') { if (options.unavailableContext && ++contextReads === 1) return reply({ code: 'SERVICE_UNAVAILABLE' }, 503);return reply(adminContext()); }
    if (url.pathname === coverageBase) return reply({ items: [coverageRecord], nextCursor: null });
    if (url.pathname === coverageBase + '/' + publishedCoverage.id) {
      coverageReads++;
      if (options.coverageDenied) return reply({ code: 'ACCESS_DENIED' }, 403);
      if (coverageReads <= (options.coverageFailures ?? 0)) return reply({ code: 'SERVICE_UNAVAILABLE' }, 503);
      return reply(coverageRecord, 200, { ETag: options.draft ? '"v1"' : '"v2"' });
    }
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

test('station readiness checks the selected route beyond the list page and forgets revoked data', async ({ page, context }) => {
  const calls = await fixture(context);
  const link = { ...site.outgoing[0], version: 7 };
  const current = { ...site, code: 'BN-01', name: 'Bưu cục Bến Nam', operatingHours: { MON: ['08:00-18:00'] },
    capabilities: ['SITE_READ', 'STATION_INTAKE'], outgoing: [link] };
  const target = { ...current, id: link.toSiteId, type: 'HUB', name: 'Trung tâm Đông Cảng', code: 'DC-02',
    capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'], areaCode: 'SIM-B', outgoing: [] };
  let version = link.version, denied = false, unavailable = false, tariff = true;
  await context.route(origin + base + '/' + current.id, route => route.fulfill({ json: current }));
  await context.route(origin + base + '/' + target.id, route => denied
    ? route.fulfill({ status: 403, json: { code: 'ACCESS_DENIED' } }) : route.fulfill({ json: target }));
  await context.route(origin + '/api/v1/public/network/coverage?**', async route => {
    const request = route.request();
    expect(request.method()).toBe('GET');
    expect((await request.allHeaders()).authorization).toBeUndefined();
    expect(Object.fromEntries(new URL(request.url()).searchParams)).toEqual({
      fromAreaCode: current.areaCode, toAreaCode: target.areaCode, serviceCode: link.serviceCode,
    });
    await route.fulfill({ headers: { 'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer',
      'X-Content-Type-Options': 'nosniff', 'X-Request-Id': site.id }, json: unavailable ? {
      available: false, quoteEligible: false, reasonCode: 'NETWORK_CONFIGURATION_UNAVAILABLE', datasetVersion: null,
      serviceCode: link.serviceCode, originSiteId: null, destinationSiteId: null, linkId: null, linkVersion: null,
    } : {
      available: true, quoteEligible: tariff, reasonCode: tariff ? 'AVAILABLE' : 'TARIFF_NOT_PUBLISHED', datasetVersion: link.datasetVersion,
      serviceCode: link.serviceCode, originSiteId: site.id, destinationSiteId: target.id, linkId: link.id, linkVersion: version,
    } });
  });
  await page.goto(origin + '/admin/network');
  await page.getByRole('button', { name: 'Xem ' + site.code, exact: true }).click();
  const check = page.getByRole('region', { name: 'Điều kiện vận hành' });
  const verify = check.getByRole('button', { name: 'Kiểm tra tuyến' });
  await expect(check.locator('[data-state=UNKNOWN]')).toHaveCount(5);
  await verify.click();
  await expect(check).toContainText('Có giá công bố.');
  await expect(check).toContainText(target.name);
  await expect(check.locator('dl > div').filter({ hasText: 'Nhân sự' })).toContainText('Chưa xác minh');
  expect(calls.some(request => request.path.includes('/workforce/'))).toBe(false);
  for (const width of [1366, 360]) {
    await page.setViewportSize({ width, height: 900 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    if (process.env.GOAL25_SCREENSHOTS && process.env.GITHUB_ACTIONS !== 'true')
      await check.screenshot({ path: process.env.GOAL25_SCREENSHOTS + '/station-readiness-' + width + '.png', animations: 'disabled' });
  }
  tariff = false;
  await verify.click();
  await expect(check.locator('[data-state=MISSING]')).toHaveCount(1);
  await expect(check).toContainText('Chưa có giá công bố.');
  unavailable = true;
  await verify.click();
  await expect(check.locator('[data-state=UNKNOWN]')).toHaveCount(4);
  await expect(check).not.toContainText('Có giá công bố.');
  unavailable = false;
  tariff = true;
  version++;
  await verify.click();
  await expect(check.locator('[data-state=BLOCKED]')).toHaveCount(2);
  await expect(check).not.toContainText('Có giá công bố.');
  if (process.env.VITE_PICKUP_CALENDAR === '1') {
    const calendar = page.getByRole('region', { name: 'Lịch lấy hàng' });
    const date = '2099-01-05';
    await context.route(origin + base + '/' + current.id + '/pickup-calendar?date=' + date, route =>
      route.fulfill({ headers: { 'Cache-Control': 'no-store' }, json: {
        stationId: current.id, stationVersion: current.version, date, zoneId: current.timezone, closureVersion: 0,
        closed: false, slots: [{ id: '30000000-0000-4000-8000-000000000005', version: 1, areaCode: current.areaCode,
          serviceCode: link.serviceCode, datasetVersion: link.datasetVersion, startsAt: date + 'T02:00:00Z',
          endsAt: date + 'T03:00:00Z', capacity: 6, booked: 5 }],
      } }));
    await calendar.getByLabel(/Ngày lấy hàng/).fill(date);
    await calendar.getByRole('button', { name: 'Xem lịch' }).click();
    await expect(check).toContainText('1 khung tương lai còn chỗ.');
  }
  current.version++;
  await verify.click();
  await expect(check.getByRole('alert')).toContainText('Cấu hình đã thay đổi');
  await expect(check).not.toContainText(target.name);
  await expect(check.locator('[data-state=READY]')).toHaveCount(0);
  await expect(page.getByRole('region', { name: 'Lịch lấy hàng' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Đóng chi tiết' }).click();
  await page.getByRole('button', { name: 'Xem ' + site.code, exact: true }).click();
  denied = true;
  await verify.click();
  await expect(check).toHaveCount(0);
  await expect(page.getByRole('alert')).toContainText('Quyền đọc mạng lưới không còn hiệu lực.');
});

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
  const calls = await fixture(context, { unavailableDetail: true });
  await page.goto(origin + '/admin/network');
  await page.getByRole('button', { name: 'Xem ' + site.code, exact: true }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page.getByRole('button', { name: 'Thử lại', exact: true }).click();
  const detail = page.getByRole('region', { name: 'Chi tiết điểm Carrier' });
  await expect(detail.getByText(site.id, { exact: true })).toBeVisible();
  await detail.getByText('Mã tuyến và điểm gửi', { exact: true }).click();
  await expect(detail.getByText(site.outgoing[0].id, { exact: true })).toBeVisible();
  expect(calls.filter(call => call.path === base + '/' + site.id)).toHaveLength(2);
  expect(calls.filter(call => call.path === base)).toHaveLength(1);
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

// Same actual read helper as genuine Network runtime; controlled API errors only.
test('Carrier coverage recovery reselects the same published detail after a transient read failure', async ({ page, context }) => {
  const calls = await fixture(context, { coverageFailures: 1 });
  await page.goto(origin + '/admin/network');await page.getByLabel('Loại cấu hình', { exact: true }).selectOption('coverage');
  const coverage = page.getByRole('region', { name: 'Cấu hình vùng phục vụ', exact: true });
  await coverageReady(coverage, coverage.getByRole('table'));
  const open = coverage.getByRole('button', { name: 'Xem vùng ' + publishedCoverage.id, exact: true });await open.click();
  await coverageReady(coverage, coverage.getByRole('heading', { name: 'SIM-A → SIM-B · Đã công bố', exact: true }), open);
  await expect(coverage.getByRole('region', { name: 'Chi tiết vùng phục vụ', exact: true })).toContainText(publishedCoverage.id);
  expect(calls.filter(call => call.path === coverageBase)).toHaveLength(2);
  expect(calls.filter(call => call.path === coverageBase + '/' + publishedCoverage.id)).toHaveLength(2);
  expect(calls.filter(call => call.path.startsWith(coverageBase)).every(call => call.method === 'GET')).toBe(true);
});

test('Carrier coverage recovery never retries an authorization denial', async ({ page, context }) => {
  const calls = await fixture(context, { coverageDenied: true });
  await page.goto(origin + '/admin/network');await page.getByLabel('Loại cấu hình', { exact: true }).selectOption('coverage');
  const coverage = page.getByRole('region', { name: 'Cấu hình vùng phục vụ', exact: true });await coverageReady(coverage, coverage.getByRole('table'));
  const open = coverage.getByRole('button', { name: 'Xem vùng ' + publishedCoverage.id, exact: true });await open.click();
  await expect(coverageReady(coverage, coverage.getByRole('heading', { name: 'SIM-A → SIM-B · Đã công bố', exact: true }), open)).rejects.toThrow();
  await expect(coverage.getByRole('region', { name: 'Chi tiết vùng phục vụ', exact: true })).toHaveCount(0);
  expect(calls.filter(call => call.path === coverageBase)).toHaveLength(1);
  expect(calls.filter(call => call.path === coverageBase + '/' + publishedCoverage.id)).toHaveLength(1);
  expect(calls.filter(call => call.path.startsWith(coverageBase)).every(call => call.method === 'GET')).toBe(true);
});

test('Carrier coverage recovery retains the original three-attempt ceiling for persistent unavailability', async ({ page, context }) => {
  const calls = await fixture(context, { coverageFailures: Number.POSITIVE_INFINITY });
  await page.goto(origin + '/admin/network');await page.getByLabel('Loại cấu hình', { exact: true }).selectOption('coverage');
  const coverage = page.getByRole('region', { name: 'Cấu hình vùng phục vụ', exact: true });await coverageReady(coverage, coverage.getByRole('table'));
  const open = coverage.getByRole('button', { name: 'Xem vùng ' + publishedCoverage.id, exact: true });await open.click();
  await expect(coverageReady(coverage, coverage.getByRole('heading', { name: 'SIM-A → SIM-B · Đã công bố', exact: true }), open)).rejects.toThrow();
  await expect(coverage.getByRole('region', { name: 'Chi tiết vùng phục vụ', exact: true })).toHaveCount(0);
  expect(calls.filter(call => call.path === coverageBase)).toHaveLength(3);
  expect(calls.filter(call => call.path === coverageBase + '/' + publishedCoverage.id)).toHaveLength(3);
  expect(calls.filter(call => call.path.startsWith(coverageBase)).every(call => call.method === 'GET')).toBe(true);
});

test('coverage publication reviews a versioned draft without writing on Escape', async ({ page, context }) => {
  const calls = await fixture(context, { draft: true });
  await page.goto(origin + '/admin/network');
  await page.getByLabel('Loại cấu hình', { exact: true }).selectOption('coverage');
  await page.getByRole('button', { name: 'Xem vùng ' + publishedCoverage.id }).click();
  const open = page.getByRole('button', { name: 'Công bố vùng phục vụ', exact: true });
  await open.click();
  const dialog = page.getByRole('dialog', { name: 'Công bố vùng phục vụ?' });
  await expect(dialog).toContainText('SIM-A → SIM-B');
  const confirm = dialog.getByRole('button', { name: 'Xác nhận công bố', exact: true });
  await expect(confirm).toBeDisabled();
  await dialog.getByLabel('Lý do công bố').fill('Kiểm tra phạm vi');
  await expect(confirm).toBeDisabled();
  await dialog.getByRole('checkbox').check();
  await expect(confirm).toBeEnabled();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(open).toBeVisible();
  expect(calls.filter(call => call.method !== 'GET' && call.path.includes('coverage'))).toEqual([]);
});
