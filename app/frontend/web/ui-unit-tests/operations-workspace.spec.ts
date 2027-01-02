import { expect, test, type Page } from '@playwright/test';
import { join } from 'node:path';

// Browser-only presentation tests. All scopes and inventory below are synthetic.
const id = (n: number) => '40000000-0000-4000-8000-' + String(n).padStart(12, '0');
const directory = '/api/v1/ops/sites';
const mediaType = 'application/vnd.argopost.ops-sites.v2+json';
const barcode = 'AP-P-' + id(42).replaceAll('-', '');

async function capture(page: Page, name: string) {
  const folder = process.env.GOAL25_SCREENSHOTS;
  if (!folder || process.env.CI) return;
  for (const width of [1440, 360]) {
    await page.setViewportSize({ width, height: 900 });
    await page.evaluate(() => document.fonts.ready);
    await page.screenshot({ path: join(folder, name + '-' + width + '.png'), fullPage: true, animations: 'disabled' });
  }
}

async function setup(page: Page, deadline = Date.now() + 300000, environment: 'TEST' | 'LOCAL' = 'TEST') {
  const site = (n: number, permissions: string[]) => ({
    id: id(n), code: 'SITE-' + n, name: 'Trạm thử ' + n, version: 1, type: 'STATION', state: 'ACTIVE',
    effectiveFrom: '2025-01-01T00:00:00Z', effectiveTo: null,
    capabilities: ['SITE_READ', 'STATION_INTAKE', 'LINEHAUL_RECEIVING'],
    permissions: ['SITE_READ', ...permissions], permissionsUntil: new Date(deadline).toISOString(),
  });
  const state = {
    sites: [site(1, ['STATION_INVENTORY_READ', 'STATION_INTAKE', 'DELIVERY_ASSIGNMENT_READ']),
      site(2, ['STATION_INVENTORY_READ', 'STATION_INTAKE'])],
    directoryReads: 0, reads: [] as string[], invalid: false,
    metrics: { inventory: 1, assignments: 2 } as Record<string, number | null>,
  };
  await page.route('**/api/**', route => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    if (path.endsWith('/csrf')) return route.fulfill({ json: { csrfToken: 'synthetic-ops-workspace-token' } });
    if (path.endsWith('/refresh')) return route.fulfill({ json: {
      accountId: id(3), accessToken: 'o'.repeat(128), expiresAt: new Date(Date.now() + 900000).toISOString(),
    } });
    if (path.endsWith('/me')) return route.fulfill({ json: {
      accountId: id(3), principalType: 'STAFF', displayName: 'Synthetic Operator', purpose: 'OPERATIONS', environment,
    } });
    if (path === directory) {
      expect(request.headers().accept).toBe(mediaType);
      state.directoryReads++;
      if (state.invalid) return route.fulfill({ status: 401, json: { code: 'SESSION_INVALID' } });
      return route.fulfill({ contentType: mediaType, body: JSON.stringify({ sites: state.sites }) });
    }
    state.reads.push(path + url.search);
    if (path === directory + '/' + id(1) + '/dashboard') return route.fulfill({ json: { siteId: id(1), metrics: state.metrics } });
    if (path === directory + '/' + id(1) + '/inventory') return route.fulfill({ json: {
      siteId: id(1), total: 1, nextAfter: null, items: [{
        parcelId: id(42), shipmentId: id(41), barcode, holder: { siteId: id(1), stationCode: 'SITE-1' },
        lastCustody: { source: 'PICKUP', provenance: 'SIMULATION', occurredAt: '2026-01-01T00:00:00Z' },
      }],
    } });
    if (path === directory + '/' + id(1) + '/delivery-assignments') return route.fulfill({ json: {
      nextAfter: null, items: ['ASSIGNED', 'REVOKED'].map((status, i) => ({
        id: id(80 + i), siteId: id(1), courierId: id(81 + i), version: 1, state: status,
        parcelCount: i ? 9 : 2, updatedAt: '2026-01-01T00:00:00Z',
      })),
    } });
    return route.fulfill({ status: 503, json: { code: 'UNAVAILABLE' } });
  });
  return state;
}

if (process.env.VITE_PICKUP_DISPATCH === '1') test('warn only for unassigned requests in the current pickup window', async ({ page }) => {
  const state = await setup(page);
  state.sites[0].permissions.push('PICKUP_ASSIGNMENT_READ');
  Object.assign(state.metrics, { pickup: 2, pickupDue: 1, pickupOverdue: 0 });
  const now = Date.now();
  await page.route('**/pickup-requests?*', route => route.fulfill({ json: {
    stationId: id(1), stationVersion: 1, next: null,
    items: [-1, 1].map((offset, index) => ({
      requestId: id(21 + index), requestVersion: 1, parcelCount: 1, locality: 'An Phú', administrativeArea: 'Tỉnh mẫu',
      start: new Date(now + offset * 60000).toISOString(), end: new Date(now + 3600000).toISOString(), zone: 'Asia/Ho_Chi_Minh',
    })),
  } }));
  await page.goto('/ops/dashboard');
  await expect(page.getByRole('link', { name: 'Chờ lấy tại SITE-1, 2' })).toBeVisible();
  await expect(page.getByText('1 yêu cầu đã đến giờ lấy', { exact: true })).toBeVisible();
});

test('multi-site dashboard keeps partial failures distinct, excludes revoked loads and clears on lost session', async ({ page }) => {
  const state = await setup(page);
  await page.goto('/ops/dashboard');
  await expect(page.getByRole('link', { name: 'Vận đơn tại SITE-1, 1' })).toBeVisible();
  await expect(page.getByRole('row', { name: /Trạm thử 2/ })).toContainText('Chưa tải được dữ liệu');
  await page.getByRole('button', { name: 'Tải giao tại SITE-1' }).click();
  await expect(page.getByText(id(81))).toBeVisible();
  await expect(page.getByText(id(82))).toHaveCount(0);
  await expect(page.getByRole('listitem').filter({ hasText: id(81) }).getByRole('meter')).toHaveAttribute('value', '2');
  expect(state.reads.some(path => path.includes(id(2) + '/delivery-assignments'))).toBe(false);
  state.invalid = true;
  await page.getByRole('button', { name: 'Làm mới', exact: true }).click();
  await expect(page).toHaveURL(/\/ops\/login$/);
  await expect(page.getByText(id(81))).toHaveCount(0);
  await expect(page.getByText('Trạm thử 1')).toHaveCount(0);
});

test('LOCAL assignment totals and courier workload include subsequent pages and drop revoked access', async ({ page }) => {
  await setup(page, undefined, 'LOCAL');
  await page.route('**/delivery-assignments?*', route => {
    const after = new URL(route.request().url()).searchParams.get('after');
    if (after === id(200)) return route.fulfill({ status: 403, json: { code: 'FORBIDDEN' } });
    const start = after === id(150) ? 151 : 101;
    return route.fulfill({ json: {
      nextAfter: id(start + 49), items: Array.from({ length: 50 }, (_, index) => ({
        id: id(start + index), siteId: id(1), courierId: id(81), version: 1, state: 'ASSIGNED',
        parcelCount: 1, updatedAt: '2026-01-01T00:00:00Z',
      })),
    } });
  });
  await page.goto('/ops/dashboard');
  const summary = page.getByRole('button', { name: 'Tải giao tại SITE-1' });
  await expect(summary).toContainText('50+');
  await expect(page.locator('.ops-kpis')).toContainText('Kiện đã phân công—');
  await expect(page.locator('.ops-kpis')).not.toContainText('Nhân viên có phân công');
  await summary.click();
  const more = page.getByRole('button', { name: 'Tải thêm phân công' });
  await more.click();
  await expect(summary).toContainText('100+');
  await expect(page.locator('.ops-kpis')).toContainText('Kiện đã phân công—');
  await expect(page.getByRole('meter')).toHaveAttribute('value', '100');
  await more.click();
  await expect(page.getByRole('row', { name: /Trạm thử 1/ })).toContainText('Kiểm tra lại quyền');
  await expect(summary).toHaveCount(0);
  await expect(page.getByText(id(81))).toHaveCount(0);
});

test('a late shipment directory cannot reinstate inventory after navigating to a restricted dashboard', async ({ page }) => {
  const state = await setup(page);
  await page.goto('/ops/dashboard');
  const inventory = page.getByRole('link', { name: 'Vận đơn tại SITE-1, 1' });
  await expect(inventory).toBeVisible();
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  let finish!: () => void;
  const restricted = new Promise<void>(resolve => { finish = resolve; });
  const old = JSON.stringify({ sites: state.sites });
  let first = true;
  await page.route('**' + directory, async route => {
    if (!first) {
      await restricted;
      return route.fallback();
    }
    first = false;
    await pending;
    await route.fulfill({ contentType: mediaType, body: old });
  });
  const request = page.waitForRequest('**' + directory);
  await inventory.click();
  await request;
  state.sites = [{ ...state.sites[0], permissions: ['SITE_READ'], name: 'Trạm giới hạn' }];
  try {
    await page.getByRole('link', { name: 'Tổng quan vận hành' }).click();
    await expect(page.getByRole('heading', { name: 'Tổng quan vận hành' })).toBeVisible();
    // Operations serializes reads. Release the earlier response before the dashboard request can start.
    const next = page.waitForRequest('**' + directory);
    release();
    await next;
    await expect(page.locator('a[href="/ops/shipments"]')).toHaveCount(0);
    await expect(page.locator('a[href="/ops/inventory"]')).toHaveCount(0);
  } finally { release(); finish(); }
  await expect(page.getByRole('row', { name: /Trạm giới hạn/ })).toBeVisible();
  await expect(page.locator('a[href="/ops/shipments"]')).toHaveCount(0);
  await expect(page.locator('a[href="/ops/inventory"]')).toHaveCount(0);
});

test('a direct route cannot combine eligibility permissions from two sites', async ({ page }) => {
  const state = await setup(page);
  state.sites[0].permissions.push('RECEIVING_READ');
  state.sites[1].permissions.push('DELIVERY_ELIGIBILITY_READ');
  await page.goto('/ops/delivery-eligibility');
  await expect(page.getByRole('alert')).toContainText('Không có điểm nào');
  await expect(page.locator('a[href="/ops/delivery-eligibility"]')).toHaveCount(0);
  expect(state.reads).toEqual([]);
});

test('intake requires a choice for multiple active stations and removes the controls at expiry', async ({ page }) => {
  const start = Date.now();
  await page.clock.install({ time: start });
  const state = await setup(page, start + 60000);
  await page.goto('/ops/station');
  await expect(page.locator('#intake-station')).toHaveValue('');
  await expect(page.locator('#intake-barcode')).toBeDisabled();
  await page.locator('#intake-station').selectOption('SITE-2');
  await expect(page.locator('#intake-barcode')).toBeEnabled();
  const before = state.directoryReads;
  await page.clock.fastForward(61000);
  await expect.poll(() => state.directoryReads).toBeGreaterThan(before);
  await expect(page.locator('#intake-barcode')).toHaveCount(0);
  await expect(page.locator('a[href="/ops/station"]')).toHaveCount(0);
  expect(state.reads).toEqual([]);
});

test('LOCAL inventory shipment list binds the selected site and clears old data on a failed change', async ({ page }) => {
  const state = await setup(page, undefined, 'LOCAL');
  await page.goto('/ops/shipments?site=OUTSIDE');
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('');
  expect(state.reads).toEqual([]);
  await page.getByLabel('Điểm giữ', { exact: true }).selectOption('SITE-1');
  await expect(page.getByText(id(41))).toBeVisible();
  await expect(page).toHaveURL(/\/ops\/shipments\?site=SITE-1$/);
  await page.getByRole('button', { name: 'Làm mới', exact: true }).click();
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('SITE-1');
  await expect(page.getByText(id(41))).toBeVisible();
  await page.getByLabel('Mã kiện tại điểm').fill(barcode);
  await page.getByRole('button', { name: 'Xóa bộ lọc' }).click();
  await expect(page.getByLabel('Mã kiện tại điểm')).toHaveValue('');
  await expect(page.getByLabel('Điểm giữ', { exact: true })).toHaveValue('SITE-1');
  await page.getByLabel('Mã kiện tại điểm').fill(barcode);
  await page.getByRole('button', { name: 'Áp dụng' }).click();
  await expect.poll(() => state.reads.some(path => path.includes('barcode=' + barcode))).toBe(true);
  await page.getByLabel('Điểm giữ', { exact: true }).selectOption('SITE-2');
  await expect(page.getByRole('alert')).toContainText('Chưa tải được');
  await expect(page.getByText(id(41))).toHaveCount(0);
  await expect(page.getByLabel('Mã kiện tại điểm')).toHaveValue('');
});

test('dashboard scopes workload and excludes revoked assignments if courier names cannot load', async ({ page }) => {
  const state = await setup(page);
  state.sites[0].permissions.push('DELIVERY_ASSIGNMENT_WRITE');
  state.metrics.assignments = 7;
  await page.setViewportSize({ width: 768, height: 1024 });
  await page.route('**/delivery-assignments?*', route => route.fulfill({ json: {
    nextAfter: null, items: [2, 5, 7].map((parcelCount, i) => ({
      id: id(91 + i), siteId: id(1), courierId: id(81 + i), version: 1,
      state: i === 2 ? 'REVOKED' : 'ASSIGNED', parcelCount, updatedAt: '2026-01-01T00:00:00Z',
    })),
  } }));
  await page.goto('/ops/dashboard');
  const chart = page.getByRole('region', { name: 'Tải giao hàng' });
  await expect.poll(() => state.reads.some(path => path.includes('delivery-assignment-candidates'))).toBe(true);
  await expect(chart.getByRole('listitem')).toHaveCount(2);
  await expect(chart.getByRole('listitem').first()).toContainText('5 kiện');
  await expect(page.getByRole('button', { name: 'Tải giao tại SITE-1' })).toContainText('7');
  await expect(page.locator('.ops-kpis')).toContainText('Nhân viên có phân công2');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByLabel('Điểm vận hành', { exact: true }).selectOption('SITE-2');
  await expect(chart).toHaveCount(0);
  await expect(page.getByRole('row', { name: /Trạm thử 1/ })).toHaveCount(0);
  await expect(page.getByRole('row', { name: /Trạm thử 2/ })).toContainText('Chưa tải được dữ liệu');
  await expect(page.locator('.ops-kpis')).toContainText('Kiện đang giữ—');
});

test('TEST totals cover all sites and assignments beyond a page while only loading bounded previews', async ({ page }) => {
  const state = await setup(page);
  const [a, b] = state.sites;
  state.sites = [a, b, ...[3, 4, 5, 6, 7].map(n => ({ ...b, code: 'SITE-' + n, name: 'Trạm thử ' + n, id: id(n) }))];
  const reads: string[] = [];
  await page.route('**/dashboard', route => {
    if (!route.request().url().includes('/api/v1/ops/sites/')) return route.fallback();
    const siteId = new URL(route.request().url()).pathname.split('/').at(-2)!;
    reads.push(siteId);
    return route.fulfill({ json: { siteId, metrics: siteId === id(1) ? { inventory: 0, assignments: 101 } : { inventory: 11 } } });
  });
  await page.route('**/delivery-assignments?*', route => route.fulfill({ json: {
    nextAfter: id(150), items: Array.from({ length: 50 }, (_, i) => ({
      id: id(101 + i), siteId: id(1), courierId: id(81), version: 1, state: 'ASSIGNED',
      parcelCount: 1, updatedAt: '2026-01-01T00:00:00Z',
    })),
  } }));
  await page.goto('/ops/dashboard');
  const kpis = page.locator('.ops-kpis');
  await expect(kpis).toContainText('Kiện đang giữ66');
  await expect(kpis).toContainText('Kiện đã phân công101');
  await expect(kpis).not.toContainText('Nhân viên có phân công');
  await expect(page.getByRole('button', { name: 'Tải giao tại SITE-1' })).toContainText('101');
  await expect(page.getByRole('link', { name: 'Vận đơn tại SITE-1, 0' })).toBeVisible();
  await page.getByRole('button', { name: 'Trang sau' }).click();
  await expect(page.getByRole('row', { name: /Trạm thử 7/ })).toBeVisible();
  await expect(kpis).toContainText('Kiện đang giữ66');
  expect(reads).toHaveLength(7);
  expect(state.reads.some(path => path.includes('/inventory'))).toBe(false);
  await page.getByLabel('Điểm vận hành', { exact: true }).selectOption('SITE-7');
  await expect(kpis).toContainText('Kiện đang giữ11');
  await expect(kpis).not.toContainText('Kiện đã phân công');
});

test('TEST distinguishes no source and no permission from zero and hides unauthorized exception links', async ({ page }) => {
  const state = await setup(page);
  state.sites = [state.sites[0]];
  state.metrics = { inventory: null, hold: 2, failed: 3 };
  await page.goto('/ops/dashboard');
  const row = page.getByRole('row', { name: /Trạm thử 1/ });
  await expect(row).toContainText('Chưa tải được dữ liệu');
  await expect(row).toContainText('Ngoài phạm vi');
  await expect(page.locator('.ops-kpis')).toContainText('Kiện đang giữ—');
  await expect(page.getByText(/vận đơn tạm giữ|vận đơn giao thất bại/)).toHaveCount(0);
});

const shipment = (n: number, status: string) => ({ shipmentId: id(n), shipmentCode: 'AP-SIM-' + id(n).replaceAll('-', ''), status, parcelCount: 1 });

test('supervision and mixed COD shipment keep custody, history and scope distinct for two couriers', async ({ page }) => {
  const state = await setup(page);
  state.sites = [state.sites[0]];
  const at = '2027-01-02T03:00:00Z';
  const rows = [1, 2].map(i => ({ courierId: id(80 + i), assigned: 2, held: i === 1 ? 1 : null, remaining: i === 1 ? 1 : null,
    completed: i === 1 ? 1 : 0, failed: i === 1 ? 1 : 0, tasks: [{ kind: 'DELIVERY', id: id(90 + i),
      status: i === 1 ? 'PARTIAL' : 'ASSIGNED', parcelCount: 2, occurredAt: at }] }));
  await page.route('**/sites/' + id(1) + '/dashboard', route => route.fulfill({ json: {
    siteId: id(1), asOf: at, couriers: rows, metrics: { inventory: 0, assignments: 4, booked: 105, partial: 1, failed: 1, delivered: 1, returned: null },
  } }));
  const item = { ...shipment(41, 'PARTIAL'), parcelCount: 2 };
  await page.route('**/shipment-register?*', route => {
    expect(new URL(route.request().url()).searchParams.get('status')).toBe('DELIVERY_FAILED');
    return route.fulfill({ json: { siteId: id(1), total: 1, items: [item], nextAfter: null } });
  });
  const first = { parcelId: id(42), barcode, status: 'DELIVERED', custody: 'RECIPIENT', stationCode: null,
    courierId: null, manifestId: null, tripId: null, assignmentId: id(91), pickupRequestId: null,
    weightGrams: 650, lengthMm: 400, widthMm: 200, heightMm: 80, pod: true, exception: null,
    attempts: [], nextAction: null, timeline: [{ status: 'DELIVERED', occurredAt: at }] };
  const second = { ...first, parcelId: id(43), barcode: 'AP-P-' + id(43).replaceAll('-', ''), status: 'DELIVERY_FAILED',
    timeline: [{ status: 'DELIVERY_FAILED', occurredAt: at }], pod: null, custody: 'COURIER', courierId: id(81),
    exception: 'DELIVERY_FAILED', attempts: [{ attempt: 1, occurredAt: at, courierId: id(81), reason: 'COD_PAYMENT_REFUSED', proposedAt: null }],
    nextAction: 'VERIFY' };
  await page.route('**/shipment-register/' + id(41), route => route.fulfill({ json: {
    siteId: id(1), shipmentId: item.shipmentId, shipmentCode: item.shipmentCode, status: item.status, codStatus: null,
    serviceCode: 'ROAD_ECO', parcels: [first, second], timeline: [...first.timeline, ...second.timeline],
  } }));
  await page.goto('/ops/dashboard');
  const activity = page.getByRole('region', { name: 'Tiến độ tại SITE-1' });
  await expect(activity).toContainText('Đơn mới105');
  await expect(activity).toContainText('Đơn đã hoàn—');
  const table = page.getByRole('region', { name: 'Nhân viên giao tại SITE-1' });
  await expect(table).toContainText(id(81));
  await expect(table).toContainText(id(82));
  await expect(table).toContainText('Chưa rõ');
  await table.locator('summary').first().click();
  await expect(table.getByRole('link', { name: /Các kiện khác trạng thái/ })).toHaveAttribute('href', '/ops/delivery-assignments?site=SITE-1');
  await capture(page, 'ops-couriers');
  for (const width of [1366, 768, 360]) {
    await page.setViewportSize({ width, height: 900 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
  await activity.getByRole('link', { name: 'Đơn giao thất bại' }).click();
  await page.getByRole('button', { name: 'Xem vận đơn' }).click();
  const detail = page.getByRole('region', { name: 'Chi tiết ' + item.shipmentCode });
  await expect(detail).toContainText('Tiết kiệm');
  await expect(detail).toContainText('650 g · 400 × 200 × 80 mm');
  await expect(detail).toContainText('Lần giao 1 · Từ chối thanh toán COD');
  await expect(detail).toContainText('Chưa có thông tin COD');
  await expect(detail.getByRole('link')).toHaveCount(1);
  await detail.getByText('Hành trình kiện 2').press('Enter');
  await expect(detail.locator('details[open]')).toContainText('Giao thất bại');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await capture(page, 'ops-partial');
  const target = page.waitForRequest('**/sites/' + id(1) + '/delivery-assignments/' + id(91));
  await detail.getByRole('link').click();
  expect((await target).method()).toBe('GET');
});

test('TEST exceptions lead to the exact site and filtered shipment, with guarded parcel and timeline detail', async ({ page }) => {
  const state = await setup(page);
  state.sites[0].permissions.push('DELIVERY_ELIGIBILITY_READ', 'RECEIVING_READ', 'TRANSFER_INCIDENT_READ');
  state.sites = [state.sites[0]];
  Object.assign(state.metrics, { inventory: 19, failed: 1, reattempt: 2, hold: 3, eligible: 5, incidents: 4, incidentOverdue: 1 });
  let forbidden = false;
  const item = shipment(41, 'DELIVERY_FAILED');
  await page.route('**/shipment-register?*', route => {
    const url = new URL(route.request().url());
    expect(url.pathname).toBe(directory + '/' + id(1) + '/shipment-register');
    expect(url.searchParams.get('status')).toBe('DELIVERY_FAILED');
    return route.fulfill({ json: { siteId: id(1), items: [item], total: 1, nextAfter: null } });
  });
  await page.route('**/shipment-register/' + id(41), route => forbidden ? route.fulfill({ status: 403, json: { code: 'FORBIDDEN' } })
    : route.fulfill({ json: { siteId: id(1), shipmentId: item.shipmentId, shipmentCode: item.shipmentCode, status: item.status, codStatus: null,
      parcels: [{ parcelId: id(42), barcode, custody: 'COURIER', stationCode: null, courierId: id(81), manifestId: id(82), pod: false, exception: 'DELIVERY_FAILED' }],
      timeline: [{ status: 'BOOKED', occurredAt: '2026-01-01T00:00:00Z' }, { status: item.status, occurredAt: '2026-01-02T00:00:00Z' }],
    } }));
  await page.goto('/ops/dashboard');
  await expect(page.getByRole('link', { name: /3 vận đơn tạm giữ/ })).toHaveAttribute('href', '/ops/shipments?site=SITE-1&status=HOLD');
  await expect(page.getByRole('link', { name: /2 vận đơn giao lại/ })).toHaveAttribute('href', '/ops/shipments?site=SITE-1&status=REATTEMPT');
  await expect(page.getByRole('link', { name: /1 sự cố quá hạn/ })).toHaveAttribute('href', '/ops/linehaul-incidents?site=SITE-1&view=queue');
  await capture(page, 'ops-queue');
  await page.getByRole('link', { name: /1 vận đơn giao thất bại/ }).click();
  await expect(page.getByRole('combobox', { name: 'Trạng thái', exact: true })).toHaveValue('DELIVERY_FAILED');
  await page.getByRole('button', { name: 'Xem vận đơn' }).click();
  const detail = page.getByRole('region', { name: 'Chi tiết ' + item.shipmentCode });
  await expect(detail).toContainText('Đã đặt');
  await expect(detail).toContainText(barcode);
  await expect(detail).toContainText('Chưa có bằng chứng giao hàng');
  await expect(detail.getByRole('link')).toHaveAttribute('href', '/ops/delivery-assignments?site=SITE-1');
  await capture(page, 'ops-register');
  for (const width of [1440, 360]) {
    await page.setViewportSize({ width, height: 900 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
  await page.getByRole('button', { name: 'Thu gọn', exact: true }).click();
  forbidden = true;
  await page.getByRole('button', { name: 'Xem vận đơn' }).click();
  await expect(page.getByRole('alert')).toContainText('quyền');
  await expect(page.getByText(barcode)).toHaveCount(0);
  await expect(page.getByText(item.shipmentCode)).toHaveCount(0);
});

test('TEST register searches beyond stock, follows server cursor and clears data on site change', async ({ page }) => {
  const state = await setup(page);
  const delivered = shipment(26, 'DELIVERED');
  const seen: string[] = [];
  await page.route('**/shipment-register?*', route => {
    const url = new URL(route.request().url());
    seen.push(url.search);
    if (url.pathname.includes(id(2))) return route.fulfill({ status: 503, json: { code: 'UNAVAILABLE' } });
    const filter = url.searchParams.get('query');
    const first = !filter && !url.searchParams.get('after');
    return route.fulfill({ json: {
      siteId: id(1), total: filter ? 1 : 26, items: first ? Array.from({ length: 25 }, (_, i) => shipment(i + 1, 'BOOKED')) : [delivered],
      nextAfter: first ? id(25) : null,
    } });
  });
  await page.goto('/ops/shipments?site=SITE-1');
  await page.getByRole('button', { name: 'Trang sau' }).click();
  await expect(page.getByText(delivered.shipmentCode)).toBeVisible();
  expect(seen.at(-1)).toContain('after=' + id(25));
  await page.getByLabel('Mã vận đơn hoặc mã kiện').fill(barcode);
  await page.getByRole('button', { name: 'Áp dụng' }).click();
  await expect(page.getByText(delivered.shipmentCode)).toBeVisible();
  expect(seen.at(-1)).toBe('?limit=25&query=' + barcode);
  await page.getByLabel('Điểm vận hành', { exact: true }).selectOption('SITE-2');
  await expect(page.getByRole('alert')).toContainText('Chưa tải được');
  await expect(page.getByText(delivered.shipmentCode)).toHaveCount(0);
  expect(state.reads.some(path => path.includes('/inventory'))).toBe(false);
});
