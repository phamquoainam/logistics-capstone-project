import { test, expect } from '@playwright/test';
import type { BrowserContext, Page } from '@playwright/test';
import { managementFixture } from './support/management-fixture';
import { analyticsFixture, shippingReportsFixture } from './support/analytics-fixture';

// Explicit intercepted UI fixtures only; real PostgreSQL/browser receipts are a separate required gate.
const owner = '10000000-0000-4000-8000-000000000001', draftId = '10000000-0000-4000-8000-000000000002', quoteId = '10000000-0000-4000-8000-000000000003', shipmentId = '10000000-0000-4000-8000-000000000004';
const time = { startsAt: '2027-03-02T02:00:00Z', endsAt: '2027-03-02T03:00:00Z', zoneId: 'Asia/Ho_Chi_Minh' };
const slot = { ...time, slotId: 'cef169c0-8f30-45a7-aced-479674da6d15', slotVersion: 2 };
async function pilotFixture(context: BrowserContext, expiresSoon = false, sharing?: { status: number; reference: string }, pickup = false, recovery?: { writes: string[]; reads: string[] }) {
  const now = Date.now(), created = now - (expiresSoon ? 898000 : 0), contact = { name: 'Synthetic contact', phone: '+84901234567', address: { country: 'VN', administrativeArea: 'Synthetic area', locality: 'Synthetic locality', addressLine: 'Synthetic street' } }, parcel = { description: 'Ordinary synthetic box', quantity: 1, weightGrams: 500, lengthMm: 100, widthMm: 100, heightMm: 100, declaredValueVnd: 0 };
  const route = { datasetVersion: 'ARGO-SIM-COVERAGE-1', originCode: 'SIM-A1', destinationCode: 'SIM-A2', classification: 'INTRA', dropOffCode: 'SIM-DROP-A1' }, input = { reference: 'Synthetic UI draft', instructions: null, sender: contact, recipient: contact, parcels: [parcel] };
  const quote = { id: quoteId, accountId: owner, draftId, draftVersion: 1, tariffVersion: 'ARGO-ROAD-TARIFF-1', route, parcels: [{ weightGrams: 500, lengthMm: 100, widthMm: 100, heightMm: 100 }], feeLines: [{ parcelNumber: 1, actualGrams: 500, chargeableGrams: 500, feeVnd: 25000 }], totalVnd: 25000, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE', createdAt: new Date(created).toISOString(), expiresAt: new Date(created + 900000).toISOString(), consumedBy: null };
  const shipment = { id: shipmentId, accountId: owner, code: 'AP-SIM-' + shipmentId.replaceAll('-', ''), draftId, draftVersion: 1, bookingState: 'CONFIRMED', carrierState: 'NOT_ACCEPTED', input, quote: { ...quote, consumedBy: shipmentId }, totalVnd: 25000, createdAt: new Date(now).toISOString(), parcels: [{ id: quoteId, parcelNumber: 1, facts: parcel }] }, obligation = { id: quoteId, accountId: owner, shipmentId, quoteId, amountVnd: 25000, currency: 'VND', state: 'UNPAID', payer: 'SENDER', method: 'CASH_ON_HANDOVER', policyVersion: 'BR13-LOCAL-PILOT-01', createdAt: new Date(now).toISOString() };
  const calls: { path: string; method: string; key?: string }[] = [];
  await context.route('**/api/v1/**', async request => {
    const path = new URL(request.request().url()).pathname, method = request.request().method(); calls.push({ path, method, key: request.request().headers()['idempotency-key'] }); const reply = (value: unknown, status = 200, headers: Record<string, string> = {}) => request.fulfill({ status, contentType: 'application/json', headers, body: JSON.stringify(value) });
    if (path.endsWith('/refresh')) return reply({ accountId: owner, accessToken: 'synthetic-access', expiresAt: new Date(now + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: owner, displayName: 'Synthetic Customer', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 });
    if (path.endsWith('/csrf')) return reply({ challenge: 'synthetic-challenge' });
    if (sharing && path.endsWith('/handling')) return reply({ shipmentId, state: 'WAITING_FOR_HANDOVER', version: 0, parcels: [{ parcelId: quoteId, parcelNumber: 1, barcode: 'AP-P-' + quoteId.replaceAll('-', ''), state: 'NOT_ACCEPTED' }], events: [], labelAvailable: true, simulation: true });
    if (sharing && path.endsWith('/tracking-reference')) return reply(sharing.status === 200 ? { reference: sharing.reference } : { code: 'RESOURCE_NOT_FOUND' }, sharing.status, { 'Cache-Control': 'no-store' });
    if (path.endsWith('/addresses')) return reply({ items: [], page: 0, size: 20, hasNext: false });
    if (path.endsWith('/shipping-catalog')) return reply({ ...(pickup ? { pickupEnabled: true } : {}), simulation: true, serviceCode: 'ROAD_STANDARD', quoteEnabled: true, bookingEnabled: true, coverage: { datasetVersion: 'ARGO-SIM-COVERAGE-1', namespace: 'ARGO_SIMULATED_ADMIN_1', provenance: 'SIMULATION', effectiveFrom: new Date(created).toISOString(), areas: [{ code: 'SIM-A1', region: 'SIM-REGION-A', label: 'Khu mô phỏng A1', dropOffCode: 'SIM-DROP-A1' }, { code: 'SIM-A2', region: 'SIM-REGION-A', label: 'Khu mô phỏng A2', dropOffCode: 'SIM-DROP-A2' }], routes: [route] }, tariff: { version: 'ARGO-ROAD-TARIFF-1', intraFirstVnd: 25000, intraStepVnd: 3000, interFirstVnd: 38000, interStepVnd: 5000, stepGrams: 500, volumetricDivisor: 5000, maxParcels: 5, maxActualGrams: 20000, maxDimensionMm: 1000, maxGirthMm: 2000, ttlSeconds: 900, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' }, paymentMethod: 'CASH_ON_HANDOVER', payer: 'SENDER', paymentCollectionEnabled: false });
    if (path.endsWith('/personal-shipping-reports')) return reply(shippingReportsFixture(new URL(request.request().url()).searchParams, 1));
    if (path.endsWith('/personal-analytics')) return reply(analyticsFixture(new URL(request.request().url()).searchParams, 1));
    if (path === '/api/v1/customer/shipments') return reply(new URL(request.request().url()).searchParams.get('view') === 'management' ? managementFixture(new URL(request.request().url()).searchParams, 1, [{ simulation: true, shipment, obligation }]) : { items: [{ simulation: true, shipment, obligation }], page: 0, size: 20, hasNext: false });
    if (path === '/api/v1/customer/shipment-drafts') return reply({ items: [], page: 0, size: 20, hasNext: false });
    if (pickup && path.endsWith('/pickup-slots')) {
      const req = request.request();
      expect(req.headers()['if-match']).toBe('"v1"');
      expect(req.method()).toBe('GET');
      expect(new URL(req.url()).searchParams.get('originCode')).toBe('SIM-A1');
      return reply({ items: [slot], page: 0, hasMore: false }, 200, { 'Cache-Control': 'no-store' });
    }
    if (pickup && path.endsWith('/quotes')) {
      expect(request.request().postDataJSON()).toEqual({ originCode: 'SIM-A1', destinationCode: 'SIM-A2',
        ordinaryGoodsConfirmed: true, pickup: { slotId: slot.slotId, slotVersion: slot.slotVersion } });
    }
    if (path.endsWith('/quotes')) return reply({ quote: pickup ? { ...quote, route: { ...route, dropOffCode: null } } : quote,
      ...(pickup ? { pickup: { ...time, surchargeVnd: 0 } } : {}), usable: true, serverTime: new Date(now).toISOString() }, 201);
    if (pickup && recovery) {
      const booked = { simulation: true, obligation, pickup: { ...time, surchargeVnd: 0 },
        shipment: { ...shipment, quote: { ...shipment.quote, route: { ...route, dropOffCode: null } } } };
      const changed = { ...booked, shipment: { ...booked.shipment,
        quote: { ...booked.shipment.quote, tariffVersion: 'DIFFERENT' } } };
      if (path.endsWith('/bookings')) {
        recovery.writes.push(request.request().headers()['idempotency-key']);
        return reply(changed, 201, { ETag: '"v1"' });
      }
      if (path.includes('/booking-receipts/')) recovery.reads.push(path.split('/').at(-1)!);
      if (path.endsWith('/shipments/' + shipmentId))
        return reply(recovery.reads.length === 1 ? changed : booked, 200, { ETag: '"v1"' });
    }
    if (path.endsWith('/bookings')) return request.abort('failed');
    if (path.includes('/booking-receipts/')) return reply({ targetId: shipmentId, outcome: 'COMMITTED' });
    if (path === '/api/v1/customer/shipments/' + shipmentId) return reply({ simulation: true, obligation,
      shipment: pickup ? { ...shipment, quote: { ...shipment.quote, route: { ...route, dropOffCode: null } } } : shipment,
      ...(pickup ? { pickup: { ...time, surchargeVnd: 0 } } : {}) }, 200, { ETag: '"v1"' });
    if (path === '/api/v1/customer/shipment-drafts/' + draftId) return reply({ id: draftId, accountId: owner, ownerType: 'PERSONAL', state: 'DRAFT', input, version: 1, createdAt: new Date(now).toISOString(), updatedAt: new Date(now).toISOString() }, 200, { ETag: '"v1"' });
    return reply({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 503);
  });
  return calls;
}
for (const width of [1280, 390]) {
  test('authorized Personal sharing copies only its approved reference/link at width ' + width, async ({ page, context }) => {
    const reference = 'APT-' + 'c'.repeat(64), calls = await pilotFixture(context, false, { status: 200, reference });
    await page.addInitScript(() => Object.defineProperty(navigator, 'clipboard', { value: { writeText: async (value: string) => { (window as Window & { copied?: string }).copied = value; } } }));
    await page.setViewportSize({ width, height: 900 }); await page.goto('/personal/shipments/' + shipmentId + '?tab=tracking');
    const share = page.locator('.pt-share'); await share.getByRole('button', { name: 'Lấy mã tra cứu công khai', exact: true }).click();
    await expect(share.getByLabel('Mã tra cứu', { exact: true })).toHaveValue(reference);
    await share.getByRole('button', { name: 'Sao chép mã', exact: true }).click(); await expect(share.getByRole('status')).toHaveText('Đã sao chép.'); expect(await page.evaluate(() => (window as Window & { copied?: string }).copied)).toBe(reference);
    await share.getByRole('button', { name: 'Sao chép liên kết', exact: true }).click(); expect(await page.evaluate(() => (window as Window & { copied?: string }).copied)).toBe(new URL('/tracking#' + reference, page.url()).href);
    await expect(share.getByRole('link', { name: 'Mở trang tra cứu', exact: true })).toHaveAttribute('rel', 'noopener noreferrer');
    expect(calls.filter(c => c.path.endsWith('/tracking-reference'))).toHaveLength(1); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  });
}
test('denied Personal reference recheck clears the previous sharing value and controls', async ({ page, context }) => {
  const sharing = { status: 200, reference: 'APT-' + 'c'.repeat(64) }; await pilotFixture(context, false, sharing); await page.goto('/personal/shipments/' + shipmentId + '?tab=tracking');
  const share = page.locator('.pt-share'); await share.getByRole('button', { name: 'Lấy mã tra cứu công khai', exact: true }).click(); await expect(share.getByLabel('Mã tra cứu', { exact: true })).toHaveValue(sharing.reference);
  sharing.status = 404; await share.getByRole('button', { name: 'Kiểm tra lại mã chia sẻ', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' }).getByRole('alert')).toContainText('quyền xem hành trình');
  await expect(page.getByRole('tabpanel')).toHaveCount(0);
   await expect(share.locator('input')).toHaveCount(0); await expect(share.getByRole('link')).toHaveCount(0);
});
for (const viewport of [{ width: 1280, height: 900 }, { width: 390, height: 844 }]) {
  test(`Personal pages omit the environment banner at ${viewport.width}px while retaining business state`, async ({ page, context }) => {
    await pilotFixture(context); await page.setViewportSize(viewport);
    const pages = [
      ['/personal/create', 'Tạo đơn'],
      ['/personal/create?draft=' + draftId, 'Tiếp tục bản nháp'],
      ['/personal/shipments', 'Quản lý vận đơn'],
      ['/personal/shipments?tab=drafts', 'Đơn nháp'],
      ['/personal/lookup', 'Tra cứu & Báo giá'],
      ['/personal/billing', 'Cước & Thanh toán'],
      ['/personal/drafts/' + draftId, 'Chi tiết bản nháp'],
      ['/personal/shipments/' + shipmentId, 'Chi tiết vận đơn'],
    ];
    for (const [path, heading] of pages) {
      await page.goto(path);
      await expect(page.getByRole('heading', { name: heading, exact: true })).toBeVisible();
      await expect(page.getByText('ArgoPost Local/Capstone Pilot · Mô phỏng', { exact: true })).toHaveCount(0);
      await expect(page.locator('.sd-policy')).toHaveCount(0);
      if (path === '/personal/shipments') {
        await expect(page.locator('.pm-table')).toContainText('UNPAID · Chưa thu tiền');
      }
      if (path === '/personal/shipments/' + shipmentId) await expect(page.locator('.pb-unpaid')).toHaveText('UNPAID');
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      if (path === '/personal/create') {
        await expect(page.getByRole('button', { name: 'Làm mới', exact: true })).toBeVisible();
        await page.screenshot({ path: `../../../.demo/argopost-create-${viewport.width}.png`, fullPage: true, animations: 'disabled' });
      }
    }
    await page.screenshot({ path: `../../../.demo/personal-no-pilot-banner-${viewport.width}.png`, fullPage: true, animations: 'disabled' });
  });
}
test('pilot UI recovers an unknown booking once and never represents UNPAID as collected', async ({ page, context }) => {
  const calls = await pilotFixture(context); await page.goto('/personal/drafts/' + draftId); await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check(); await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await expect(page.locator('.pb-total')).toContainText('25.000 VND'); await page.screenshot({ path: '../../../.demo/pilot-booking-desktop.png', fullPage: true, animations: 'disabled' }); await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Chưa xác định'); await expect(page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true })).toBeDisabled(); await page.getByRole('button', { name: 'Kiểm tra kết quả booking', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Chi tiết vận đơn', exact: true })).toBeVisible(); await page.getByRole('tab', { name: 'Cước & COD', exact: true }).click(); await expect(page.getByRole('tabpanel')).toContainText('UNPAID'); await expect(page.getByRole('button', { name: 'Thanh toán', exact: true })).toHaveCount(0); expect(calls.filter(v => v.path.endsWith('/bookings') && v.method === 'POST')).toHaveLength(1); expect(calls.filter(v => v.path.endsWith('/quotes') || v.path.endsWith('/bookings')).every(v => !!v.key)).toBe(true); await page.setViewportSize({ width: 390, height: 844 }); await expect(page.locator('#personal-sidebar')).not.toBeVisible(); await page.screenshot({ path: '../../../.demo/pilot-shipment-mobile.png', fullPage: true, animations: 'disabled' }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
for (const serviceCode of ['ROAD_ECO', 'ROAD_EXPRESS']) {
  test('Personal confirms the selected service and invalidates the prior quote ' + serviceCode, async ({ page, context }) => {
    const calls = await pilotFixture(context);
    const express = serviceCode === 'ROAD_EXPRESS';
    const version = express ? 'ARGO-ROAD-EXPRESS-1' : 'ARGO-ROAD-ECO-1';
    const price = express ? 33000 : 20000;
    await page.route('**/shipping-catalog', async route => {
      const base = { version: 'ARGO-ROAD-TARIFF-1', intraFirstVnd: 25000, intraStepVnd: 3000, interFirstVnd: 38000,
        interStepVnd: 5000, stepGrams: 500, volumetricDivisor: 5000, maxParcels: 5, maxActualGrams: 20000,
        maxDimensionMm: 1000, maxGirthMm: 2000, ttlSeconds: 900, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' };
      const areas = ['A1', 'A2', 'A3'].map(code => ({ code: 'SIM-' + code, label: code, region: 'SIM-REGION-A', dropOffCode: 'SIM-DROP-' + code }));
      const routes = [{ datasetVersion: 'ARGO-SIM-COVERAGE-1', originCode: 'SIM-A1', destinationCode: 'SIM-A2', classification: 'INTRA', dropOffCode: 'SIM-DROP-A1' }];
      routes.push({ ...routes[0], destinationCode: 'SIM-A3', classification: 'LOCAL' });
      await route.fulfill({ json: { simulation: true, serviceCode: 'ROAD_STANDARD', quoteEnabled: true, bookingEnabled: true,
        tariff: { ...base, local: { firstVnd: 19000, stepVnd: 2500 } }, coverage: { datasetVersion: 'ARGO-SIM-COVERAGE-1', namespace: 'ARGO_SIMULATED_ADMIN_1',
          provenance: 'SIMULATION', effectiveFrom: new Date().toISOString(), areas, routes },
        pickupEnabled: true, roadOptionsEnabled: true, dropOffOffers: { [serviceCode]: { ...base, version, intraFirstVnd: price, intraStepVnd: express ? 4000 : 2500,
          local: { firstVnd: express ? 26000 : 15000, stepVnd: express ? 3500 : 2000 },
          interFirstVnd: express ? 50000 : 30000, interStepVnd: express ? 6500 : 4000 } },
        paymentMethod: 'CASH_ON_HANDOVER', payer: 'SENDER', paymentCollectionEnabled: false } });
    });
    await page.goto('/personal/drafts/' + draftId);
    const service = page.locator('#pilot-service');
    await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
    await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
    await expect(page.getByRole('timer')).toBeVisible();
    await service.selectOption(serviceCode);
    await expect(page.getByRole('timer')).toHaveCount(0);
    await page.locator('#pilot-destination').selectOption('SIM-A3');
    await expect(page.locator('#pilot-origin option[value="SIM-A3"]')).toHaveCount(0);
    await expect(page.getByText(/Nội tỉnh ·/)).toContainText(express ? '26.000' : '15.000');
    await page.locator('#pilot-destination').selectOption('SIM-A2');
    await expect(service).toHaveValue(serviceCode);
    const requests: (string | null)[] = [];
    await page.route('**/pickup-slots?**', async route => {
      requests.push(new URL(route.request().url()).searchParams.get('serviceCode'));
      await route.fulfill({ json: { items: [slot], page: 0, hasMore: false }, headers: { 'Cache-Control': 'no-store' } });
    });
    await page.getByRole('radio', { name: 'Lấy tại địa chỉ người gửi', exact: true }).check();
    await page.getByLabel('Khung giờ lấy hàng').selectOption(slot.slotId);
    await page.locator('.pb-services button').filter({ hasText: 'STANDARD' }).click();
    await expect(service).toHaveValue('ROAD_STANDARD');
    await expect(page.getByLabel('Khung giờ lấy hàng')).toHaveValue('');
    expect(requests).toEqual([serviceCode, null]);
    await page.getByRole('radio', { name: 'Gửi tại bưu cục', exact: true }).check();
    await service.selectOption(serviceCode);
    const sent = page.waitForRequest(r => r.url().endsWith('/quotes'));
    await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
    expect((await sent).postDataJSON()).toEqual({ originCode: 'SIM-A1', destinationCode: 'SIM-A2', ordinaryGoodsConfirmed: true, serviceCode });
    // The default fixture replies with STANDARD. A mismatched tariff must not be bookable.
    await expect(page.getByRole('alert')).toBeVisible();
    await expect(page.getByRole('timer')).toHaveCount(0);
    await expect(service).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Kiểm tra kết quả báo giá' })).toBeEnabled();
    expect(calls.filter(c => c.path.endsWith('/bookings'))).toHaveLength(0);
  });
}

test('pilot quote countdown expires without sending a booking or extending the quote', async ({ page, context }) => {
  const calls = await pilotFixture(context, true); await page.clock.install(); await page.goto('/personal/drafts/' + draftId); await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check(); await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await expect(page.getByRole('timer')).toBeVisible(); await page.clock.runFor(3000); await expect(page.getByRole('timer')).toContainText('không còn hiệu lực'); await expect(page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true })).toBeDisabled(); expect(calls.filter(v => v.path.endsWith('/bookings'))).toHaveLength(0); expect(calls.filter(v => v.path.endsWith('/quotes') && v.method === 'POST')).toHaveLength(1);
});

test('mobile entry explains invalid fields, keeps the key controls clear and focuses the next parcel', async ({ page, context }) => {
  await page.setViewportSize({ width: 360, height: 640 });
  const calls = await pilotFixture(context);
  await page.goto('/personal/create?draft=' + draftId);
  const phone = page.locator('#sender-phone');
  await expect(page.locator('#lengthMm0')).toHaveValue('10');
  await phone.fill('012');
  await expect(page.locator('.se-action-bar')).toHaveCSS('position', 'static');
  await phone.press('Tab');
  await expect(phone).toHaveAttribute('aria-invalid', 'true');
  await expect(phone).toHaveAccessibleDescription(/số di động/);
  await phone.fill('0912345678');
  await expect(phone).not.toHaveAttribute('aria-invalid');
  await page.locator('.se-add-parcel').click();
  await expect(page.locator('.se-parcel input[id^="parcel-description-"]').last()).toBeFocused();
  await page.locator('.se-parcel-heading button').last().click();
  await expect(page.locator('.se-parcel input[id^="parcel-description-"]').last()).toBeFocused();
  expect(calls.filter(c => c.method !== 'GET' && !c.path.endsWith('/refresh'))).toHaveLength(0);
});

test('entry reviews a saved snapshot before quote and locks editing through an unknown booking', async ({ page, context }) => {
  const calls = await pilotFixture(context); await page.goto('/personal/create?draft=' + draftId);
  await expect(page.locator('#lengthMm0')).toHaveValue('10');
  const step = page.locator('.se-steps [aria-current=step]');
  await expect(step).toContainText('Thông tin đơn');
  await expect(page.locator('.se-action-bar')).toContainText('Chưa có báo giá');
  await page.getByRole('button', { name: 'Tiếp tục báo giá →', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Xác nhận thông tin & báo giá', exact: true })).toBeFocused();
  await expect(step).toContainText('Dịch vụ & cước');
  await expect(page.locator('#sender-name')).toHaveCount(0);
  expect(calls.filter(c => c.method !== 'GET' && !c.path.endsWith('/refresh'))).toHaveLength(0);
  await expect(page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true })).toBeDisabled();
  await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
  await expect(page.locator('.pb-total')).toContainText('25.000 VND');
  await expect(step).toContainText('Xác nhận');
  await page.screenshot({ path: '../../../.demo/argopost-create-review.png', fullPage: true, animations: 'disabled' });
  await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click();
  await expect(page.getByRole('button', { name: '← Chỉnh sửa thông tin', exact: true })).toBeDisabled();
  await page.getByRole('button', { name: 'Kiểm tra kết quả booking', exact: true }).click();
  await expect(page.locator('.pb-shipment-heading')).toContainText('UNPAID');
  expect(calls.filter(c => c.path.endsWith('/bookings') && c.method === 'POST')).toHaveLength(1);
});

test('editing after review retires its quote and preserves integer facts on a stale save', async ({ page, context }) => {
  await pilotFixture(context); let writes = 0;
  await context.route('**/api/v1/customer/shipment-drafts/' + draftId, async route => {
    if (route.request().method() !== 'PUT') return route.fallback();
    writes++; const input = route.request().postDataJSON(); expect(input.parcels[0].lengthMm).toBe(123); expect(input.parcels[0].quantity).toBe(3);
    expect(route.request().headers()['if-match']).toBe('"v1"'); expect(route.request().headers()['idempotency-key']).toBeTruthy();
    return route.fulfill({ status: 409, contentType: 'application/json', body: JSON.stringify({ code: 'PRECONDITION_STALE' }) });
  });
  await page.goto('/personal/create?draft=' + draftId);
  await page.getByRole('button', { name: 'Tiếp tục báo giá →', exact: true }).click();
  await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await expect(page.locator('.pb-total')).toBeVisible();
  await page.getByRole('button', { name: '← Chỉnh sửa thông tin', exact: true }).click();
  await expect(page.locator('.pb-total')).toHaveCount(0);
  await page.locator('#lengthMm0').fill('12.3'); await page.locator('#quantity0').fill('3');
  await expect(page.getByLabel('Tổng thông tin kiện')).toContainText('500 g');
  await page.getByRole('button', { name: 'Tiếp tục báo giá →', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Bản nháp đã thay đổi');
  await expect(page.locator('#lengthMm0')).toHaveValue('12.3'); await expect(page.locator('#sender-name')).toBeEnabled();
  await expect(page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true })).toHaveCount(0); expect(writes).toBe(1);
});

async function fillNewEntry(page: Page) {
  for (const kind of ['sender', 'recipient']) for (const [field, value] of Object.entries({ name: 'Synthetic ' + kind, phone: '+84901234567', addressLine: 'Synthetic street', administrativeArea: 'Synthetic area', locality: 'Synthetic locality' })) await page.locator('#' + kind + '-' + field).fill(value);
  await page.locator('#parcel-description-0').fill('Synthetic goods');
  for (const [field, value] of Object.entries({ weightGrams: '500', lengthMm: '10', widthMm: '10', heightMm: '10' })) await page.locator('#' + field + '0').fill(value);
}

for (const width of [1280, 390]) for (const direction of ['Back', 'Forward'] as const) test(`Personal History ${direction} preserves cancelled input and confirms leaving at ${width}px`, async ({ page, context }) => {
  const calls = await pilotFixture(context), dialogs: string[] = [];
  await page.setViewportSize({ width, height: 900 });
  page.on('dialog', async dialog => { dialogs.push(dialog.type()); await dialog.dismiss(); });
  await page.goto('/personal/shipments');
  await page.locator('.pw-page-heading a[href="/personal/create"]').click();
  await expect(page.locator('#sender-name')).toBeVisible();
  if (direction === 'Forward') {
    await page.locator('.pw-page-heading a').click();
    await expect(page).toHaveURL(/tab=drafts/);
    await page.goBack();
    await expect(page.locator('#sender-name')).toBeVisible();
  }
  await page.locator('#sender-name').fill('Synthetic unsaved history input');
  if (direction === 'Back') await page.goBack(); else await page.goForward();
  await expect.poll(() => dialogs.length).toBe(1);
  expect(dialogs).toEqual(['confirm']);
  await expect(page).toHaveURL(/\/personal\/create$/);
  await expect(page.locator('#sender-name')).toHaveValue('Synthetic unsaved history input');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  page.removeAllListeners('dialog'); page.once('dialog', dialog => dialog.accept());
  if (direction === 'Back') await page.goBack(); else await page.goForward();
  await expect(page).toHaveURL(direction === 'Back' ? /\/personal\/shipments$/ : /tab=drafts/);
  expect(calls.filter(c => c.method !== 'GET' && !c.path.endsWith('/refresh'))).toHaveLength(0);
});

test('Personal same-page anchor and modified new-tab link retain dirty fields without a dialog', async ({ page, context }) => {
  await pilotFixture(context); const dialogs: string[] = [];
  page.on('dialog', async dialog => { dialogs.push(dialog.type()); await dialog.dismiss(); });
  await page.goto('/personal/create'); await page.locator('#sender-name').fill('Synthetic retained anchor input');
  await page.locator('a.cp-skip').focus(); await page.keyboard.press('Enter');
  await expect(page.locator('#sender-name')).toHaveValue('Synthetic retained anchor input');
  const popup = context.waitForEvent('page');
  await page.locator('.se-contact').first().getByRole('link', { name: 'Sổ địa chỉ', exact: false }).click({ modifiers: ['Control'] });
  const other = await popup; await other.waitForLoadState('domcontentloaded'); await other.close();
  await expect(page.locator('#sender-name')).toHaveValue('Synthetic retained anchor input');
  expect(dialogs).toEqual([]);
});

for (const lost of [false, true]) test(`known Personal ${lost ? 'receipt recovery' : 'successful save'} leaves without a second warning or POST`, async ({ page, context }) => {
  await pilotFixture(context); let writes = 0, stored: unknown, originalKey = '', recoveredKey = '';
  const dialogs: string[] = [], record = () => ({ id: draftId, accountId: owner, ownerType: 'PERSONAL', state: 'DRAFT', input: stored, version: 1, createdAt: '2026-11-01T00:00:00Z', updatedAt: '2026-11-01T00:00:00Z' });
  page.on('dialog', async dialog => { dialogs.push(dialog.type()); await dialog.dismiss(); });
  await context.route('**/api/v1/customer/shipment-drafts', route => {
    writes++; stored = route.request().postDataJSON(); originalKey = route.request().headers()['idempotency-key'];
    return lost ? route.abort('failed') : route.fulfill({ status: 201, headers: { ETag: '"v1"' }, contentType: 'application/json', body: JSON.stringify(record()) });
  });
  await context.route('**/api/v1/customer/shipment-draft-receipts/**', route => {
    recoveredKey = new URL(route.request().url()).pathname.split('/').at(-1)!;
    return route.fulfill({ contentType: 'application/json', body: JSON.stringify({ operationId: 'createShippingDraft', targetId: draftId, outcome: 'COMMITTED', version: 1 }) });
  });
  await context.route('**/api/v1/customer/shipment-drafts/' + draftId, route => route.fulfill({ headers: { ETag: '"v1"' }, contentType: 'application/json', body: JSON.stringify(record()) }));
  await page.goto('/personal/create'); await fillNewEntry(page);
  await page.getByRole('button', { name: 'Lưu bản nháp', exact: true }).click();
  if (lost) {
    await expect(page.getByRole('alert')).toContainText('Chưa xác định');
    await page.locator('.pw-page-heading a').click();
    await expect.poll(() => dialogs.length).toBe(1);
    await expect(page.locator('#sender-name')).toHaveValue('Synthetic sender');
    await expect(page.locator('#sender-name')).toBeDisabled();
    const recovered = page.waitForResponse(response => new URL(response.url()).pathname.includes('/shipment-draft-receipts/'));
    await page.getByRole('button', { name: 'Kiểm tra kết quả lưu', exact: true }).click();
    expect((await recovered).status()).toBe(200);
    expect(recoveredKey).toBe(originalKey);
  }
  await expect(page).toHaveURL(new RegExp('/personal/drafts/' + draftId + '$'));
  await expect(page.getByRole('heading', { name: 'Chi tiết bản nháp', exact: true })).toBeVisible();
  await page.locator('.pw-page-heading a').click();
  await expect(page).toHaveURL(/tab=drafts/);
  expect(dialogs).toHaveLength(lost ? 1 : 0); expect(writes).toBe(1);
});
test('lost entry save recovers its exact receipt into review without a second POST', async ({ page, context }) => {
  await pilotFixture(context); let writes = 0, stored: unknown;
  const record = () => ({ id: draftId, accountId: owner, ownerType: 'PERSONAL', state: 'DRAFT', input: stored, version: 1, createdAt: '2026-11-01T00:00:00Z', updatedAt: '2026-11-01T00:00:00Z' });
  await context.route('**/api/v1/customer/shipment-drafts', async route => { writes++; stored = route.request().postDataJSON(); return route.abort('failed'); });
  await context.route('**/api/v1/customer/shipment-draft-receipts/**', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ operationId: 'createShippingDraft', targetId: draftId, outcome: 'COMMITTED', version: 1 }) }));
  await context.route('**/api/v1/customer/shipment-drafts/' + draftId, route => route.fulfill({ headers: { ETag: '"v1"' }, contentType: 'application/json', body: JSON.stringify(record()) }));
  await page.goto('/personal/create'); await fillNewEntry(page);
  await page.getByRole('button', { name: 'Tiếp tục báo giá →', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định'); await expect(page.locator('#sender-name')).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Làm mới', exact: true })).toBeDisabled();
  await page.getByRole('button', { name: 'Kiểm tra kết quả lưu', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Xác nhận thông tin & báo giá', exact: true })).toBeVisible();
  await expect(page.locator('.se-review-contact').first()).toContainText('Synthetic sender'); expect(writes).toBe(1);
});
test('Personal links retain unsaved contact fields when leaving is cancelled and navigate only after confirmation', async ({ page, context }) => {
  const calls = await pilotFixture(context);
  await page.goto('/personal/create');
  await page.locator('#sender-name').fill('Synthetic unsaved sender');
  const dialogs: string[] = [];
  page.on('dialog', async dialog => { dialogs.push(dialog.type()); await dialog.dismiss(); });
  await page.locator('.se-contact').first().getByRole('link', { name: 'Sổ địa chỉ', exact: false }).click();
  await expect.poll(() => dialogs).toEqual(['confirm']);
  await expect(page).toHaveURL(/\/personal\/create$/);
  await expect(page.locator('#sender-name')).toHaveValue('Synthetic unsaved sender');
  // Keyboard navigation from the surrounding workspace must protect the same form.
  await page.getByRole('complementary').getByRole('button', { name: 'Quản lý', exact: true }).click();
  await page.getByRole('complementary').getByRole('link', { name: 'Quản lý vận đơn', exact: true }).focus();
  await page.keyboard.press('Enter');
  await expect.poll(() => dialogs.length).toBe(2);
  expect(dialogs).toEqual(['confirm', 'confirm']);
  await expect(page.locator('#sender-name')).toHaveValue('Synthetic unsaved sender');
  page.removeAllListeners('dialog');
  page.once('dialog', dialog => dialog.accept());
  await page.locator('.se-contact').first().getByRole('link', { name: 'Sổ địa chỉ', exact: false }).click();
  await expect(page).toHaveURL(/\/personal\/addresses$/);
  expect(calls.filter(c => c.method !== 'GET' && !c.path.endsWith('/refresh'))).toHaveLength(0);
});

test('a pristine Personal form leaves without a confirmation or an implicit save', async ({ page, context }) => {
  const calls = await pilotFixture(context), dialogs: string[] = [];
  page.on('dialog', async dialog => { dialogs.push(dialog.type()); await dialog.dismiss(); });
  await page.goto('/personal/create');
  await page.locator('.se-contact').first().getByRole('link', { name: 'Sổ địa chỉ', exact: false }).click();
  await expect(page).toHaveURL(/\/personal\/addresses$/);
  expect(dialogs).toEqual([]);
  expect(calls.filter(c => c.method !== 'GET' && !c.path.endsWith('/refresh'))).toHaveLength(0);
});

test('entry reset asks before dropping unsaved fields and never mutates server data', async ({ page, context }) => {
  const calls = await pilotFixture(context); await page.goto('/personal/create'); await page.locator('#sender-name').fill('Synthetic unsaved');
  page.once('dialog', dialog => dialog.dismiss()); await page.getByRole('button', { name: 'Làm mới', exact: true }).click(); await expect(page.locator('#sender-name')).toHaveValue('Synthetic unsaved');
  page.once('dialog', dialog => dialog.accept()); await page.getByRole('button', { name: 'Làm mới', exact: true }).click(); await expect(page.locator('#sender-name')).toHaveValue('');
  expect(calls.filter(c => c.method === 'POST' && !c.path.endsWith('/refresh'))).toHaveLength(0);
});


test('new parcel measurements are empty and cannot create a draft from guessed weights or dimensions', async ({ page, context }) => {
  const calls = await pilotFixture(context); await page.goto('/personal/create');
  for (const field of ['weightGrams', 'lengthMm', 'widthMm', 'heightMm']) await expect(page.locator('#' + field + '0')).toHaveValue('');
  await page.getByRole('button', { name: '+ Thêm kiện (tối đa 5)', exact: true }).click();
  for (const field of ['weightGrams', 'lengthMm', 'widthMm', 'heightMm']) await expect(page.locator('#' + field + '1')).toHaveValue('');
  await page.getByRole('button', { name: 'Lưu bản nháp', exact: true }).click();
  expect(calls.filter(c => c.method === 'POST' && c.path.endsWith('/shipment-drafts'))).toHaveLength(0);
  await expect(page.getByLabel('Tổng thông tin kiện')).toContainText('— g');
});

test('default contact is explicitly copied across address pages and never overwrites edits on initial load', async ({ page, context }) => {
  await pilotFixture(context); const queries: string[] = [];
  const contact = { id: quoteId, accountId: owner, kind: 'SENDER', label: 'Default source', contactName: 'Synthetic default sender', contactPhone: '+84901234567', address: { country: 'VN', administrativeArea: 'Area', locality: 'Locality', addressLine: 'Default street' }, isDefault: true, verificationStatus: 'UNVERIFIED', version: 1, createdAt: '2026-11-01T00:00:00Z', updatedAt: '2026-11-01T00:00:00Z' };
  await context.route('**/api/v1/customer/addresses?**', route => {
    const q = new URL(route.request().url()).searchParams; queries.push(q.toString()); const index = Number(q.get('page'));
    return route.fulfill({ contentType: 'application/json', body: JSON.stringify({ items: q.get('kind') === 'SENDER' && index === 1 ? [contact] : [], page: index, size: 20, hasNext: q.get('kind') === 'SENDER' && index === 0 }) });
  });
  await page.goto('/personal/create'); await page.locator('#sender-name').fill('Manual sender');
  await expect(page.locator('#sender-book')).toBeVisible(); await expect(page.locator('#sender-name')).toHaveValue('Manual sender');
  await page.getByRole('button', { name: 'Dùng địa chỉ mặc định', exact: true }).first().click();
  await expect(page.locator('#sender-name')).toHaveValue(contact.contactName); await expect(page.locator('#sender-addressLine')).toHaveValue(contact.address.addressLine);
  expect(queries.some(q => q.includes('page=1') && q.includes('kind=SENDER'))).toBe(true);
  await page.locator('#sender-name').fill('Edited snapshot'); await expect(page.locator('#sender-name')).toHaveValue('Edited snapshot');
  await page.getByRole('button', { name: 'Dùng địa chỉ mặc định', exact: true }).nth(1).click();
  await expect(page.getByRole('status')).toContainText(['Đã điền địa chỉ mặc định', 'Chưa có địa chỉ mặc định']);
  await expect(page.locator('#recipient-name')).toHaveValue('');
});

test('catalog limits identify invalid saved parcels and block quote without mutating the draft', async ({ page, context }) => {
  const calls = await pilotFixture(context);
  await context.route('**/api/v1/customer/shipment-drafts/' + draftId, async route => {
    // Use the established synthetic contact contract, not a real account or address.
    const contact = { name: 'Synthetic boundary', phone: '+84901234567', address: { country: 'VN', administrativeArea: 'Area', locality: 'Locality', addressLine: 'Street' } };
    return route.fulfill({ headers: { ETag: '"v1"' }, contentType: 'application/json', body: JSON.stringify({ id: draftId, accountId: owner, ownerType: 'PERSONAL', state: 'DRAFT', input: { sender: contact, recipient: contact, parcels: [{ description: 'Oversize synthetic parcel', quantity: 1, weightGrams: 20001, lengthMm: 1001, widthMm: 500, heightMm: 500, declaredValueVnd: 0 }] }, version: 1, createdAt: new Date().toISOString(), updatedAt: new Date().toISOString() }) });
  });
  await page.goto('/personal/create?draft=' + draftId); await page.getByRole('button', { name: 'Tiếp tục báo giá →', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Kiện 1: trọng lượng thực vượt 20 kg.');
  await expect(page.getByRole('alert')).toContainText('mỗi chiều không được vượt 100 cm');
  await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  await expect(page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true })).toBeDisabled();
  expect(calls.filter(c => c.path.endsWith('/quotes') || c.method === 'PUT')).toHaveLength(0);
  await page.getByRole('button', { name: '← Chỉnh sửa thông tin', exact: true }).click();
  await expect(page.locator('#weightGrams0')).toHaveValue('20001');
});

for (const width of [1440, 390]) test(`complete saved review and quote facts stay readable at ${width}px`, async ({ page, context }) => {
  await pilotFixture(context); await page.setViewportSize({ width, height: 960 }); await page.goto('/personal/create?draft=' + draftId);
  await page.getByRole('button', { name: 'Tiếp tục báo giá →', exact: true }).click();
  await expect(page.getByLabel('Kiện hàng đã lưu')).toContainText('Ordinary synthetic box');
  await expect(page.getByLabel('Kiện hàng đã lưu')).toContainText('10 × 10 × 10 cm');
  await expect(page.locator('.se-review-note')).toContainText('Synthetic UI draft');
  await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
  await expect(page.locator('.pb-fee-line')).toContainText('Thực 0.5 kg');
  await expect(page.locator('.pb-fee-line')).toContainText('Cước đầu: 25.000 VND');
  await expect(page.locator('.pb-policy-summary')).toContainText('Chưa có cam kết thời gian giao');
  await expect(page.locator('.pb-policy-summary')).toContainText('Không áp dụng');
  await expect(page.locator('.pb-quote')).toContainText('chờ bàn giao · UNPAID, chưa thu tiền');
  await expect(page.getByRole('button', { name: 'Thanh toán', exact: true })).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: `../../../.demo/create-shipment-review/review-${width}.png`, fullPage: true, animations: 'disabled' });
});


test('default address network failure keeps current input and locks save during lookup', async ({ page, context }) => {
  const calls = await pilotFixture(context); await page.goto('/personal/create'); await fillNewEntry(page);
  let release!: () => void; const gate = new Promise<void>(resolve => { release = resolve; });
  await context.route('**/api/v1/customer/addresses?**', async route => { await gate; return route.abort('failed'); });
  await page.getByRole('button', { name: 'Dùng địa chỉ mặc định', exact: true }).first().click();
  await expect(page.getByRole('button', { name: 'Lưu bản nháp', exact: true })).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Tiếp tục báo giá →', exact: true })).toBeDisabled();
  await expect(page.locator('#sender-name')).toBeDisabled(); release();
  await expect(page.getByText('Không tải được địa chỉ mặc định. Nội dung hiện tại được giữ nguyên.', { exact: true })).toBeVisible();
  await expect(page.locator('#sender-name')).toHaveValue('Synthetic sender'); await expect(page.locator('#sender-name')).toBeEnabled();
  expect(calls.filter(c => c.path.endsWith('/shipment-drafts') && c.method === 'POST')).toHaveLength(0);
});

test('Pickup Personal · explicit schedule and draft binding', async ({ page, context }) => {
  await pilotFixture(context, false, undefined, true);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/personal/drafts/' + draftId);
  await page.getByRole('radio', { name: 'Lấy tại địa chỉ người gửi', exact: true }).check();
  const price = page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true });
  await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  await expect(price).toBeDisabled();
  const choices = page.getByLabel('Khung giờ lấy hàng');
  await expect(choices.locator('option').last()).toContainText('09:00');
  await choices.selectOption(slot.slotId);
  await price.click();
  await expect(page.locator('.pb-policy-summary')).toContainText('Asia/Ho_Chi_Minh');
  await expect(page.locator('.pb-panel')).not.toContainText(slot.slotId);
  await expect(page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true })).toBeEnabled();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Cập nhật lịch' }).click();
  await expect(price).toBeDisabled();
  await expect(page.locator('.pb-total')).toHaveCount(0);
  await page.getByRole('radio', { name: 'Gửi tại bưu cục', exact: true }).check();
  await expect(choices).toHaveCount(0);
  await expect(price).toBeEnabled();
});

test('Pickup Personal · changed tariff on both Booking and first recovery keeps the same key', async ({ page, context }) => {
  const recovery = { writes: [] as string[], reads: [] as string[] };
  await pilotFixture(context, false, undefined, true, recovery);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/personal/drafts/' + draftId);
  await page.getByRole('radio', { name: 'Lấy tại địa chỉ người gửi', exact: true }).check();
  await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  await page.getByLabel('Khung giờ lấy hàng').selectOption(slot.slotId);
  await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
  const confirm = page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng' });
  const recover = page.getByRole('button', { name: 'Kiểm tra kết quả booking', exact: true });
  await confirm.click();
  const dialog = page.getByRole('dialog', { name: 'Xác nhận đơn gửi' });
  await expect(dialog).toContainText('09:00');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(confirm).toBeFocused();
  expect(recovery.writes).toHaveLength(0);
  await confirm.click();
  await dialog.getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click();
  await expect(recover).toBeEnabled();
  await expect(confirm).toBeDisabled();
  await recover.click();
  await expect(page.locator('.pb-panel [role="alert"]')).toContainText('Chưa xác nhận được kết quả');
  await expect(confirm).toBeDisabled();
  await recover.click();
  await expect(page).toHaveURL('/personal/shipments/' + shipmentId);
  expect(recovery.writes).toHaveLength(1);
  expect(recovery.reads).toEqual([recovery.writes[0], recovery.writes[0]]);
});

test('Pickup Personal · never submit a stale or unverified slot', async ({ page, context }) => {
  const calls = await pilotFixture(context, false, undefined, true);
  let loads = 0;
  await page.route('**/pickup-slots?**', async route => {
    const items = ++loads === 1 ? [{ ...slot, stationId: 'private' }] : loads === 2 ? [] : [slot];
    await route.fulfill({ headers: { 'Cache-Control': 'no-store' }, json: { items, page: 0, hasMore: false } });
  });
  await page.goto('/personal/drafts/' + draftId);
  await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  await page.getByRole('radio', { name: 'Lấy tại địa chỉ người gửi', exact: true }).check();
  const price = page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true });
  await expect(page.locator('.pb-pickup [role=alert]')).toContainText('Chưa tải được lịch');
  await expect(price).toBeDisabled();
  await page.locator('.pb-pickup').getByRole('button', { name: 'Thử lại' }).click();
  await expect(page.locator('.pb-pickup')).toContainText('chưa có lịch trống');
  await expect(price).toBeDisabled();
  await page.getByRole('button', { name: 'Cập nhật lịch' }).click();
  await page.getByLabel('Khung giờ lấy hàng').selectOption(slot.slotId);
  await expect(price).toBeEnabled();
  await page.getByRole('radio', { name: 'Gửi tại bưu cục', exact: true }).check();
  await page.getByRole('radio', { name: 'Lấy tại địa chỉ người gửi', exact: true }).check();
  await expect(page.getByLabel('Khung giờ lấy hàng')).toHaveValue('');
  await expect(price).toBeDisabled();
  expect(calls.filter(call => call.path.endsWith('/quotes') || call.path.endsWith('/bookings'))).toHaveLength(0);
});

test('Pickup Personal · missed pickup consent stays pending through lost response, replay and reload', async ({ page, context }) => {
  await pilotFixture(context, false, undefined, true);
  const base = '/api/v1/customer/shipments/' + shipmentId + '/pickup';
  const alternative = { ...slot, slotId: draftId, startsAt: '2027-03-03T04:00:00Z', endsAt: '2027-03-03T05:00:00Z' };
  const keys: string[] = [];
  await context.route('**' + base + '**', async route => {
    const req = route.request(), url = new URL(req.url());
    const headers = { 'Cache-Control': 'no-store' };
    if (url.pathname === base) {
      expect(req.method()).toBe('GET');
      return route.fulfill({ headers: { ...headers, ETag: '"v1"' }, json: { ...time, version: 1, cancelled: false, changeAllowed: false,
        recordedAt: '2027-02-26T01:00:00Z', recovery: keys.length ? 'PENDING' : 'AVAILABLE' } });
    }
    expect(req.headers()['if-match']).toBe('"v1"');
    if (url.pathname === base + '/slots') {
      expect(req.method()).toBe('GET');
      return route.fulfill({ headers, json: { items: [alternative], page: 0, hasMore: false } });
    }
    expect(url.pathname).toBe(base + '/consent');
    expect(req.method()).toBe('POST');
    expect(req.headers()['x-csrf-token']).toBe('synthetic-challenge');
    expect(req.postDataJSON()).toEqual({ slotId: draftId, slotVersion: alternative.slotVersion });
    keys.push(req.headers()['idempotency-key']);
    if (keys.length === 1) return route.abort('failed');
    return route.fulfill({ headers, json: { version: 1, operation: 'CONSENT', recordedAt: '2027-03-02T04:30:00Z' } });
  });
  await page.goto('/personal/shipments/' + shipmentId + '?tab=handover');
  const panel = page.getByRole('region', { name: 'Quản lý lịch lấy hàng' });
  await panel.getByRole('button', { name: 'Đề xuất giờ lấy hàng' }).click();
  const submit = panel.getByRole('button', { name: 'Đồng ý giờ mới và gửi đề xuất' });
  await expect(submit).toBeDisabled();
  await panel.getByLabel('Khung giờ lấy hàng').selectOption(draftId);
  expect(keys).toHaveLength(0);
  await submit.click();
  await expect(panel).toContainText('Đang chờ điều phối xác nhận');
  expect(keys).toHaveLength(1);
  await panel.getByRole('button', { name: 'Gửi lại đúng yêu cầu' }).click();
  await expect(panel.getByRole('status').filter({ hasText: 'Lịch chưa thay đổi' })).toBeVisible();
  await page.reload();
  await expect(panel).toContainText('Đang chờ điều phối xác nhận');
  await expect(panel.locator('strong')).toContainText('09:00');
  await expect(panel.getByRole('button', { name: /Đổi lịch lấy hàng|Hủy lịch lấy hàng/ })).toHaveCount(0);
  expect(keys[0]).toBeTruthy();
  expect(keys).toEqual([keys[0], keys[0]]);
});

test('Pickup Personal · verify before explicit same-key retry then recover a committed cancellation', async ({ page, context }) => {
  await pilotFixture(context, false, undefined, true);
  await page.setViewportSize({ width: 375, height: 810 });
  const keys: string[] = [];
  const alternative = { ...slot, slotId: draftId, startsAt: '2027-03-02T04:00:00Z', endsAt: '2027-03-02T05:00:00Z' };
  const base = '/api/v1/customer/shipments/' + shipmentId + '/pickup';
  const recordedAt = '2027-02-26T01:00:00Z';
  let version = 1, reads = 0;
  await context.route('**' + base + '**', async route => {
    const req = route.request(), url = new URL(req.url());
    const headers = { 'Cache-Control': 'no-store', ETag: '"v' + version + '"' };
    const reply = (json: unknown) => route.fulfill({ json, headers });
    if (url.pathname === base) {
      expect(req.method()).toBe('GET');
      reads++;
      return reply({ ...time, version, cancelled: version === 3, changeAllowed: version !== 3, recordedAt,
        ...(version > 1 ? { startsAt: alternative.startsAt, endsAt: alternative.endsAt } : {}) });
    }
    expect(req.headers()['if-match']).toBe(headers.ETag);
    if (url.pathname === base + '/slots') {
      expect(url.search).toBe('?page=0');
      return reply({ items: [alternative], page: 0, hasMore: false });
    }
    expect(req.method()).toBe('POST');
    expect(req.headers()['x-csrf-token']).toBe('synthetic-challenge');
    keys.push(req.headers()['idempotency-key']);
    if (url.pathname === base + '/reschedule') {
      expect(req.postDataJSON()).toEqual({ slotId: draftId, slotVersion: alternative.slotVersion });
      if (keys.length === 1) return route.abort('failed');
      expect(reads).toBeGreaterThanOrEqual(2);
      version++;
      return reply({ version, operation: 'RESCHEDULE', recordedAt });
    }
    expect(url.pathname).toBe(base + '/cancel');
    expect(req.postDataJSON()).toEqual({});
    version++;
    return route.abort('failed');
  });
  await page.goto('/personal/shipments/' + shipmentId + '?tab=handover');
  const panel = page.getByRole('region', { name: 'Quản lý lịch lấy hàng' });
  await expect(panel).toContainText('09:00');
  await panel.getByRole('button', { name: 'Đổi lịch lấy hàng' }).click();
  const submit = panel.getByRole('button', { name: 'Xác nhận đổi lịch' });
  await expect(submit).toBeDisabled();
  await panel.getByLabel('Khung giờ lấy hàng').selectOption(draftId);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await submit.click();
  const retry = panel.getByRole('button', { name: 'Gửi lại đúng yêu cầu' });
  await expect(retry).toBeVisible();
  expect(keys).toHaveLength(1);
  await retry.click();
  await expect(panel.getByRole('status')).toHaveText('Đã đổi lịch lấy hàng.');
  await expect(panel.locator('strong')).toContainText('11:00');
  expect(keys[0]).toMatch(/^[a-f0-9-]{36}$/);
  expect(keys[1]).toBe(keys[0]);
  await panel.getByRole('button', { name: 'Hủy lịch lấy hàng' }).click();
  await panel.getByRole('button', { name: 'Giữ lịch hiện tại' }).click();
  expect(keys).toHaveLength(2);
  await panel.getByRole('button', { name: 'Hủy lịch lấy hàng' }).click();
  await panel.getByRole('button', { name: 'Xác nhận hủy lịch' }).click();
  await expect(panel).toContainText('Yêu cầu lấy hàng đã hủy');
  await expect(retry).toHaveCount(0);
  await page.reload();
  await expect(panel).toContainText('Yêu cầu lấy hàng đã hủy');
  expect(keys).toHaveLength(3);
  expect(keys[2]).not.toBe(keys[0]);
  await expect(panel).not.toContainText(draftId);
});
