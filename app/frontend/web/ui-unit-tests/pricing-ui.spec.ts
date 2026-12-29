import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
const account = '10000000-0000-4000-8000-000000000001', draftId = '20000000-0000-4000-8000-000000000001';
const origin = 'https://pricing.example.invalid';
/** Presentation fixtures only. Genuine IAM/PG and Compose acceptance are recorded separately. */
async function fixture(page: Page, options: { lost?: boolean; service?: 'ROAD_ECO' | 'ROAD_EXPRESS' } = {}) {
  const scope = { serviceCode: options.service ?? 'ROAD_STANDARD', datasetVersion: 'ARGO-SIM-COVERAGE-1', originCode: 'SIM-A1', destinationCode: options.service ? 'SIM-A3' : 'SIM-A2' };
  const policy = { version: 'ORIGINAL', intraFirstVnd: 25000, intraStepVnd: 3000, interFirstVnd: 38000, interStepVnd: 5000, stepGrams: 500, volumetricDivisor: 5000, maxParcels: 5, maxActualGrams: 20000, maxDimensionMm: 1000, maxGirthMm: 2000, ttlSeconds: 900, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' };
  const catalog = options.service ? { routes: [{ scope, classification: 'LOCAL' }],
    policy: { ...policy, local: { firstVnd: 18000, stepVnd: 2000 } } }
    : { routes: [{ scope, classification: 'INTRA' }], policy };
  let draft: Record<string, unknown> | undefined, denied = false, failList = false, writes = 0, key = '', body: unknown;
  await page.context().route(origin + '/**', async route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname;
    if (!path.startsWith('/api/')) return route.fulfill({ response: await page.context().request.get('http://127.0.0.1:5181' + path) });
    const send = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return send({ csrfToken: 'synthetic-pricing-csrf-token-123456' });
    if (path.endsWith('/refresh')) return send({ accessToken: 'p'.repeat(128), accountId: account, expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return send({ accountId: account, principalType: 'STAFF', purpose: 'PRICING', environment: 'TEST', permissions: ['TARIFF_DRAFT', 'TARIFF_PUBLISH'].map(permission => ({ scope, permission, version: 1 })), permissionVersion: 'a'.repeat(64) });
    if (denied) return send({ code: 'AUTHORITY_REQUIRED' }, 403);
    if (options.service) expect(url.searchParams.get('serviceCode')).toBe(options.service);
    if (path === '/api/v1/pricing-operations/tariffs' && request.method() === 'GET') {
      if (failList) { failList = false; return send({ code: 'SERVICE_UNAVAILABLE' }, 503); }
      return send({ catalog, items: draft ? [draft] : [], page: 0, hasNext: false });
    }
    if (path === '/api/v1/pricing-operations/tariffs' && request.method() === 'POST') {
      writes++; body = request.postDataJSON(); key = request.headers()['idempotency-key'];
      if (options.service) expect(body).toMatchObject({ rates: { local: { firstVnd: 19000, stepVnd: 2000 } } });
      draft = { id: draftId, version: 1, catalog, change: body, createdBy: account, createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(), publishedVersion: null };
      if (options.lost) return route.abort('failed'); return send(draft);
    }
    if (path === '/api/v1/pricing-operations/tariffs/' + draftId) return send(draft);
    if (path.endsWith('/preview')) return send({ feeLines: [{ parcelNumber: 1, actualGrams: 700, chargeableGrams: 1000, feeVnd: 28000 }], totalVnd: 28000, currency: 'VND', taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' });
    if (path.endsWith('/publication')) { expect(request.headers()['if-match']).toBe('"v1"'); draft = { ...draft, version: 2, publishedVersion: 'SCOPED-PUBLISHED-1' }; return send(draft); }
    if (path.startsWith('/api/v1/pricing-operations/tariff-receipts/')) return send({ actor: account, key, binding: { operation: 'CREATE', target: null, expectedVersion: 0, change: body }, result: draft, recordedAt: new Date().toISOString() });
    return send({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 503);
  });
  await page.goto(origin + '/finance/pricing'); await expect(page.getByRole('heading', { name: 'Bảng giá dịch vụ', exact: true })).toBeVisible(); await expect(page.getByRole('button', { name: 'Tạo bản nháp', exact: true })).toBeVisible();
  return { deny: () => { denied = true; }, failNextList: () => { failList = true; }, writes: () => writes };
}
for (const service of ['ROAD_ECO', 'ROAD_EXPRESS'] as const) {
  test('Pricing retains the sole authorized service and LOCAL band on save ' + service, async ({ page }) => {
    const state = await fixture(page, { service });
    await expect(page.getByRole('combobox', { name: 'Dịch vụ', exact: true })).toHaveValue(service);
    await page.getByRole('button', { name: 'Tạo bản nháp', exact: true }).click();
    await page.getByLabel('Thời điểm hiệu lực UTC').fill('2040-01-01T00:00');
    await page.getByLabel('Nội tỉnh · bước đầu (VND)', { exact: true }).fill('19000');
    await page.getByRole('button', { name: 'Lưu bản nháp', exact: true }).click();
    await expect(page.getByText('Đã lưu bản nháp.')).toBeVisible();
    expect(state.writes()).toBe(1);
  });
}
async function create(page: Page) {
  await page.getByRole('button', { name: 'Tạo bản nháp', exact: true }).click();
  await page.getByLabel('Thời điểm hiệu lực UTC').fill('2040-01-01T00:00');
  await page.getByLabel('Nội vùng · bước đầu (VND)', { exact: true }).fill('27000');
  await page.getByRole('button', { name: 'Lưu bản nháp', exact: true }).click();
}
test('Pricing desktop saves, previews and explicitly publishes while retaining Finance navigation', async ({ page }) => {
  await fixture(page); await create(page); await expect(page.getByText('Đã lưu bản nháp.', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Tính preview', exact: true }).click(); await expect(page.getByText('Preview: 28.000 VND', { exact: true })).toBeVisible();
  page.once('dialog', d => d.accept()); await page.getByRole('button', { name: 'Công bố bảng giá', exact: true }).click();
  await expect(page.getByText(/Publication: SCOPED-PUBLISHED-1/)).toBeVisible(); await expect(page.getByRole('button', { name: 'Lưu bản nháp', exact: true })).toBeDisabled();
  await expect(page.getByRole('link', { name: 'CSKH & Hồ sơ hỗ trợ', exact: true })).toHaveAttribute('href', '/finance'); await expect(page.locator('.iw-footer')).toContainText('PRICING context');
});
test('Pricing mobile clears private form and list after current permission denial', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 }); const f = await fixture(page); await create(page); await expect(page.getByText('Đã lưu bản nháp.', { exact: true })).toBeVisible();
  await expect(page.getByRole('table')).toContainText('Bản nháp');
  f.deny(); await page.getByRole('button', { name: 'Tải lại', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Không có quyền hiện hành'); await expect(page.getByLabel('Thời điểm hiệu lực UTC')).toHaveCount(0); await expect(page.getByRole('table')).toHaveCount(0);
  await page.getByRole('button', { name: 'Mở menu nội bộ', exact: true }).click(); await expect(page.getByRole('link', { name: 'Pricing · Bảng giá', exact: true })).toBeVisible();
});
test('Pricing lost mutation response uses actor-bound receipt and never creates a duplicate command', async ({ page }) => {
  const f = await fixture(page, { lost: true }); await create(page); await expect(page.getByRole('heading', { name: /Yêu cầu CREATE đang chờ/ })).toBeVisible(); await expect.poll(f.writes).toBe(1);
  f.failNextList();
  await page.getByRole('button', { name: 'Kiểm tra biên nhận', exact: true }).click();
  await expect(page.getByText('Biên nhận xác nhận thao tác đã commit.', { exact: true })).toBeVisible();
  await expect(page.getByRole('alert')).toContainText('Chưa tải lại được danh sách bảng giá.');
  await expect(page.getByRole('heading', { name: /đang chờ xác định kết quả/ })).toHaveCount(0);
  expect(f.writes()).toBe(1);
});

test('confirmed pricing write stays confirmed when a subsequent list read fails', async ({ page }) => {
  const f = await fixture(page);
  f.failNextList();
  await create(page);
  await expect(page.getByText('Đã lưu bản nháp.', { exact: true })).toBeVisible();
  await expect(page.getByRole('alert')).toContainText('Chưa tải lại được danh sách bảng giá.');
  await expect(page.getByRole('alert')).not.toContainText('Chưa xác định được kết quả');
  await expect(page.getByRole('heading', { name: /đang chờ xác định kết quả/ })).toHaveCount(0);
  expect(f.writes()).toBe(1);
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  await expect(page.getByRole('table')).toContainText('Bản nháp');
  await expect(page.getByRole('alert')).toHaveCount(0);
  expect(f.writes()).toBe(1);
});
