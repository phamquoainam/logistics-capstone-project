import { test, expect } from '@playwright/test';
import type { BrowserContext, Page } from '@playwright/test';

// Isolated UI fixtures only; real Compose + PG tests supply runtime evidence separately.
const catalog = { kind: 'PUBLIC_SIMULATION_CATALOG', simulation: true, bookingAllowed: false,
  coverage: { areas: [{ code: 'SIM-A1', label: 'Khu mô phỏng A1' }, { code: 'SIM-A2', label: 'Khu mô phỏng A2' }], routes: [{ originCode: 'SIM-A1', destinationCode: 'SIM-A2' }] },
  tariff: { maxParcels: 5, maxActualGrams: 20000, maxDimensionMm: 1000, maxGirthMm: 2000 } };
function estimate(ttl = 900) { const now = Date.now(); return { kind: 'PUBLIC_ESTIMATE', serviceCode: 'ROAD_STANDARD', tariffVersion: 'SYNTHETIC_UI_TARIFF', totalVnd: 28000, currency: 'VND', bookingAllowed: false, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE', serverTime: new Date(now).toISOString(), expiresAt: new Date(now + ttl * 1000).toISOString(), feeLines: [{ parcelNumber: 1, actualGrams: 700, chargeableGrams: 1000, feeVnd: 28000 }] }; }
async function fixture(context: BrowserContext) {
  await context.route('**/api/v1/**', route => {
    const path = new URL(route.request().url()).pathname;
    const body = path.endsWith('/csrf') ? { challenge: 'synthetic-csrf' } : path.endsWith('/shipping/catalog') ? catalog : { code: 'SESSION_INVALID' };
    return route.fulfill({ status: path.endsWith('/refresh') ? 401 : 200, contentType: 'application/json', body: JSON.stringify(body) });
  });
}
async function fill(page: Page) {
  await page.goto('/quote'); await page.locator('#estimate-origin').selectOption('SIM-A1'); await page.locator('#estimate-destination').selectOption('SIM-A2');
  for (const [field, value] of Object.entries({ weightGrams: '700', lengthMm: '100', widthMm: '100', heightMm: '100' })) await page.locator('#estimate-0-' + field).fill(value);
  await page.getByRole('checkbox').check();
}
test('Comparison uses only advertised services and clears stale or mismatched prices', async ({ page, context }) => {
  await fixture(context);
  await context.route('**/shipping/catalog', route => route.fulfill({ json: { ...catalog, comparisonServices: ['ROAD_ECO', 'ROAD_EXPRESS'] } }));
  await context.route('**/shipping/estimates', route => {
    const service = route.request().postDataJSON().serviceCode;
    return route.fulfill({ json: service === 'ROAD_ECO' ? { ...estimate(), serviceCode: service, totalVnd: 22500,
      feeLines: [{ ...estimate().feeLines[0], feeVnd: 22500 }] } : estimate() });
  });
  await fill(page);
  const select = page.locator('#estimate-service');
  await expect(select).toHaveValue('ROAD_STANDARD');
  await select.selectOption('ROAD_ECO');
  const calculate = page.getByRole('button', { name: 'Tính cước mô phỏng' });
  await calculate.click();
  await expect(page.locator('.pe-result')).toContainText('22.500');
  await select.selectOption('ROAD_EXPRESS');
  await expect(page.locator('.pe-result')).toHaveCount(0);
  await calculate.click();
  await expect(page.getByRole('alert')).toContainText('Kết quả ước tính chưa hợp lệ');
  await expect(page.locator('.pe-result')).toHaveCount(0);
});
test('Public estimate recovers from unavailable catalog without inventing zero prices', async ({ page, context }) => {
  await fixture(context); let attempts = 0;
  await context.route('**/api/v1/public/shipping/catalog', route => {
    attempts++;
    return route.fulfill({ status: attempts === 1 ? 503 : 200, contentType: 'application/json', body: JSON.stringify(attempts === 1 ? { code: 'SERVICE_UNAVAILABLE' } : catalog) });
  });
  await page.goto('/quote'); await expect(page.getByRole('alert')).toContainText('Chưa lấy được');
  await expect(page.getByRole('button', { name: 'Tính cước mô phỏng' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Tải lại bảng giá' }).click(); await expect(page.locator('#estimate-origin')).toBeEnabled();
  await expect(page.locator('#estimate-service')).toHaveCount(0);
  expect(attempts).toBe(2); await expect(page.getByRole('alert')).toHaveCount(0);
});
test('Public estimate preserves input after errors and rejects a malformed money response', async ({ page, context }) => {
  await fixture(context); let attempts = 0;
  await context.route('**/api/v1/public/shipping/estimates', route => {
    attempts++;
    return route.fulfill({ status: attempts === 1 ? 503 : 200, contentType: 'application/json', body: JSON.stringify(attempts === 1 ? { code: 'SERVICE_UNAVAILABLE' } : { ...estimate(), totalVnd: 1 }) });
  });
  await fill(page); await page.getByRole('button', { name: 'Tính cước mô phỏng' }).click(); await expect(page.getByRole('alert')).toContainText('Chưa lấy được');
  await expect(page.locator('#estimate-0-weightGrams')).toHaveValue('700'); await expect(page.locator('#estimate-origin')).toHaveValue('SIM-A1');
  await page.getByRole('button', { name: 'Tính cước mô phỏng' }).click(); await expect(page.getByRole('alert')).toContainText('chưa hợp lệ');
  await expect(page.getByRole('region', { name: 'Kết quả ước tính' })).toHaveCount(0);
});
test('Public estimate expiry and edited inputs cannot retain a successful stale result', async ({ page, context }) => {
  await fixture(context); await context.route('**/api/v1/public/shipping/estimates', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify(estimate(2)) }));
  await fill(page); await page.getByRole('button', { name: 'Tính cước mô phỏng' }).click();
  await expect(page.getByRole('region', { name: 'Kết quả ước tính' })).toContainText('28.000');
  await expect(page.getByRole('heading', { name: 'Ước tính đã hết hiệu lực' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Đăng nhập để tạo đơn bằng Báo giá của tài khoản' })).toHaveCount(0);
  await page.locator('#estimate-0-weightGrams').fill('800'); await expect(page.getByRole('region', { name: 'Kết quả ước tính' })).toHaveCount(0);
});
test('Public estimate times out a missing catalog and enables an explicit retry', async ({ page, context }) => {
  await fixture(context); await context.route('**/api/v1/public/shipping/catalog', () => {});
  await page.clock.install(); await page.goto('/quote'); await expect(page.getByRole('status')).toContainText('Đang tải');
  await page.clock.fastForward(16000); await expect(page.getByRole('alert')).toContainText('Chưa lấy được');
  await expect(page.getByRole('button', { name: 'Tải lại bảng giá' })).toBeEnabled();
});

test('Public network pages keep service selection and use the catalog without submitting a quote', async ({ page, context }) => {
  await fixture(context);
  let unavailable = true;
  await context.route('**/shipping/catalog', route => unavailable
    ? route.fulfill({ status: 503, json: { code: 'SERVICE_UNAVAILABLE' } })
    : route.fallback());
  const requests: string[] = [];
  page.on('request', request => { if (request.method() === 'POST') requests.push(new URL(request.url()).pathname); });
  await page.goto('/stations');
  await expect(page.getByText('Chưa tải được danh mục khu vực.', { exact: false })).toBeVisible();
  await expect(page.getByRole('textbox', { name: 'Lọc điểm theo khu vực' })).toBeEditable();
  unavailable = false;
  await page.getByRole('button', { name: 'Tải lại danh mục' }).click();
  await page.getByLabel('Lọc điểm theo khu vực').selectOption('SIM-A2');
  await expect(page.getByLabel('Mã dịch vụ tra cứu')).toHaveValue('ROAD_STANDARD');
  await expect(page.getByRole('button', { name: 'Tìm điểm phục vụ' })).toBeEnabled();
  await page.getByRole('link', { name: 'Kiểm tra vùng phục vụ' }).click();
  await page.getByLabel('Khu vực gửi').selectOption('SIM-A1');
  await page.getByLabel('Khu vực nhận').selectOption('SIM-A2');
  await expect(page.getByRole('button', { name: 'Kiểm tra tuyến công khai' })).toBeEnabled();
  expect(requests.filter(path => path.includes('/shipping/estimates'))).toEqual([]);
});
