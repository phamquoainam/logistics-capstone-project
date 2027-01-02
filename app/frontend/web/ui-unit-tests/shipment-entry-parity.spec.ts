import { test, expect } from '@playwright/test';
import { toolsCatalog } from './support/shipping-tools-fixture';
import type { BrowserContext, Page } from '@playwright/test';
import { businessContextsFixture, organizationA } from './support/business-fixture';
const account = '10000000-0000-4000-8000-000000000001', id = '10000000-0000-4000-8000-000000000002';
async function fixture(context: BrowserContext, lost = false, writable = true, shipping = false, cod = false) {
  let input: Record<string, unknown>, version = 1, posts = 0; const requests: string[] = [];
  const normalized = () => { const result = { sender: input.sender, recipient: input.recipient, parcels: input.parcels, reference: input.reference ?? null, instructions: input.instructions ?? null }; for (const kind of ['sender', 'recipient'] as const) { const contact = result[kind] as { phone: string }; result[kind] = { ...contact, phone: contact.phone.startsWith('0') ? '+84' + contact.phone.slice(1) : contact.phone.startsWith('84') ? '+' + contact.phone : contact.phone }; } return result; };
  const business = () => ({ id, organizationId: organizationA, facilityId: null, creatorAccountId: account, state: 'DRAFT', preparationState: 'DRAFT', version, input: normalized(), sourceChannel: input.sourceChannel ?? null, sourceOrderReference: input.sourceOrderReference ?? null, createdAt: '2026-11-13T01:00:00Z', updatedAt: '2026-11-13T01:00:00Z', allowedActions: writable ? ['UPDATE', 'ARCHIVE'] : [] });
  await context.route('**/api/v1/**', async route => {
    const req = route.request(), path = new URL(req.url()).pathname; requests.push(req.method() + ' ' + path);
    const reply = (body: unknown, status = 200, etag?: string) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ...(etag ? { ETag: etag } : {}) }, body: JSON.stringify(body) });
    if (path.endsWith('/csrf')) return reply({ challenge: 'synthetic-csrf' });
    if (path.endsWith('/refresh')) return reply({ accountId: account, accessToken: 'synthetic-access', expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: account, displayName: 'Synthetic Customer', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 });
    if (path.endsWith('/business-contexts')) return reply({ schemaVersion: 'BUSINESS_CONTEXTS_V1', items: [{ ...businessContextsFixture[0], permissions: [...businessContextsFixture[0].permissions, 'shipment.draft.read', ...(cod ? ['shipment.finance.read'] : []), ...(writable ? ['shipment.draft.write', 'shipment.import'] : []), ...(shipping ? ['shipment.quote', 'shipment.book', 'shipment.label.read', 'shipment.export', 'shipment.export.pii', 'shipment.assign'] : [])] }] });
    if (path.endsWith('/addresses')) return reply({ items: [], page: 0, size: 20, hasNext: false });
    if (path.includes('/merchant-organizations/') && /shipment-preparations(?:\/[^/]+)?$/.test(path)) {
      if (req.method() === 'POST' || req.method() === 'PUT') { posts++; input = req.postDataJSON(); if (req.method() === 'PUT') version++; if (lost) return route.abort('failed'); return reply(business(), req.method() === 'POST' ? 201 : 200, '"v' + version + '"'); }
      if (input) return reply(business(), 200, '"v' + version + '"');
    }
    if (path.includes('/shipping-preparation-receipts/')) return reply({ operationId: 'CREATE', targetId: id, outcome: 'COMMITTED', version });
    if (path.endsWith('/shipment-drafts') && req.method() === 'POST') { posts++; input = req.postDataJSON(); return reply({ id, accountId: account, ownerType: 'PERSONAL', state: 'DRAFT', input: normalized(), version: 1, createdAt: '2026-11-13T01:00:00Z', updatedAt: '2026-11-13T01:00:00Z' }, 201, '"v1"'); }
    return reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
  });
  return { requests, posts: () => posts, body: () => input };
}

test('Business creation owns manual/import navigation without a separate import menu', async ({ page, context }) => {
  const api = await fixture(context); await page.goto('/merchant/' + organizationA + '/create');
  const menu = page.getByRole('navigation', { name: 'Điều hướng Business', exact: true }), modes = page.getByRole('navigation', { name: 'Cách tạo vận đơn', exact: true });
  await expect(menu.getByRole('link', { name: 'Nhập file', exact: true })).toHaveCount(0);
  await expect(menu.getByRole('link', { name: 'Vận đơn', exact: true })).toHaveCount(0); await expect(menu.getByRole('link', { name: 'Đơn nháp', exact: true })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Vận đơn đã tạo', exact: true })).toHaveAttribute('href', '/merchant/' + organizationA + '/shipments'); await expect(page.getByRole('link', { name: 'Danh sách bản nháp', exact: true })).toHaveAttribute('href', '/merchant/' + organizationA + '/preparations');
  await expect(modes.getByRole('link', { name: 'Tạo thủ công', exact: true })).toHaveAttribute('aria-current', 'page');
  await modes.getByRole('link', { name: 'Nhập CSV/Excel', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Nhập đơn hàng từ file', exact: true })).toBeVisible();
  await expect(menu.getByRole('link', { name: 'Tạo vận đơn', exact: true })).toHaveAttribute('aria-current', 'page');
  await expect(modes.getByRole('link', { name: 'Nhập CSV/Excel', exact: true })).toHaveAttribute('aria-current', 'page');
  await modes.getByRole('link', { name: 'Tạo thủ công', exact: true }).click(); await expect(page.locator('#sender-name')).toBeVisible(); expect(api.posts()).toBe(0);
});

test('changing manual creation mode confirms unsaved edits and never saves implicitly', async ({ page, context }) => {
  const api = await fixture(context); await page.goto('/merchant/' + organizationA + '/create'); await page.locator('#sender-name').fill('Synthetic unsaved sender');
  page.once('dialog', async dialog => { expect(dialog.type()).toBe('confirm'); await dialog.dismiss(); });
  await page.getByRole('navigation', { name: 'Cách tạo vận đơn', exact: true }).getByRole('link', { name: 'Nhập CSV/Excel', exact: true }).click(); await expect(page.locator('#sender-name')).toHaveValue('Synthetic unsaved sender');
  page.once('dialog', dialog => dialog.accept()); await page.getByRole('link', { name: 'Nhập CSV/Excel', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Nhập đơn hàng từ file', exact: true })).toBeVisible(); expect(api.posts()).toBe(0);
});
async function fill(page: Page) {
  for (const kind of ['sender', 'recipient']) { await page.locator('#' + kind + '-name').fill('Synthetic ' + kind); await page.locator('#' + kind + '-phone').fill('0901234567'); await page.locator('#' + kind + '-addressLine').fill('Synthetic street'); await page.locator('#' + kind + '-administrativeArea').fill('Synthetic area'); await page.locator('#' + kind + '-locality').fill('Synthetic locality'); }
  await page.locator('#parcel-description-0').fill('Synthetic parcel'); await page.locator('#weightGrams0').fill('500'); for (const key of ['lengthMm', 'widthMm', 'heightMm']) await page.locator('#' + key + '0').fill('10.1'); await page.locator('#draft-reference').fill('SYNTHETIC-REF');
}
test('both workspaces share measured fields, units and saved snapshot without crossing transport ownership', async ({ page, context }) => {
  const api = await fixture(context);
  for (const url of ['/personal/create', '/merchant/' + organizationA + '/create']) {
    const business = url.startsWith('/merchant'); await page.goto(url); await expect(page.getByRole('heading', { name: business ? 'Tạo đơn doanh nghiệp' : 'Tạo đơn', exact: true })).toBeVisible();
    await expect(page.locator('#weightGrams0')).toHaveValue(''); await expect(page.locator('#lengthMm0')).toHaveValue(''); await fill(page); await page.locator('#sender-phone').fill('84901234567');
    await expect(page.getByRole('heading', { name: 'Thông tin hàng hóa', exact: true })).toBeVisible(); await expect(page.getByRole('heading', { name: 'Dịch vụ vận chuyển', exact: true })).toBeVisible(); await expect(page.getByRole('heading', { name: 'Cước & thanh toán', exact: true })).toBeVisible();
    const before = api.posts(); await page.getByRole('button', { name: business ? 'Xem lại thông tin' : 'Tiếp tục báo giá →', exact: true }).click(); await expect(page.getByRole('heading', { name: business ? 'Xác nhận thông tin doanh nghiệp' : 'Xác nhận thông tin & báo giá', exact: true })).toBeVisible();
    await expect(page.getByLabel('Kiện hàng đã lưu')).toContainText('10,1 × 10,1 × 10,1 cm'); expect(api.posts()).toBe(before + 1); expect((api.body().parcels as { lengthMm: number }[])[0].lengthMm).toBe(101);
    expect(Object.keys(api.body())).not.toContain('organizationId'); expect(Object.keys(api.body())).not.toContain('accountId');
    if (business) { await expect(page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true })).toHaveCount(0); await expect(page.getByText('Synthetic Store A', { exact: true }).last()).toBeVisible(); }
  }
  expect(api.requests.filter(r => r.startsWith('POST') && !r.endsWith('/customer-auth/refresh'))).toEqual(['POST /api/v1/customer/shipment-drafts', 'POST /api/v1/merchant-organizations/' + organizationA + '/shipment-preparations']);
});
test('creation mode cannot abandon an unknown write or expose import without permission', async ({ page, context }) => {
  const api = await fixture(context, true); await page.goto('/merchant/' + organizationA + '/create'); await fill(page);
  await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click();
  const modes = page.getByRole('navigation', { name: 'Cách tạo vận đơn', exact: true });
  await expect(page.getByRole('button', { name: 'Kiểm tra kết quả lưu', exact: true })).toBeVisible(); await expect(modes.getByRole('link', { name: 'Nhập CSV/Excel', exact: true })).toHaveCount(0);
  await expect(modes.locator('[aria-disabled=true]')).toHaveText('Nhập CSV/Excel'); expect(api.posts()).toBe(1);
  await page.getByRole('button', { name: 'Kiểm tra kết quả lưu', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Xác nhận thông tin doanh nghiệp' })).toBeVisible();
});

test('read-only creation does not expose an import link', async ({ page, context }) => {
  await fixture(context, false, false); await page.goto('/merchant/' + organizationA + '/create');
  const modes = page.getByRole('navigation', { name: 'Cách tạo vận đơn', exact: true });
  await expect(modes.getByRole('link', { name: 'Nhập CSV/Excel', exact: true })).toHaveCount(0); await expect(modes.locator('[aria-disabled=true]')).toHaveText('Nhập CSV/Excel');
});

test('Merchant source pair is required together, immutable after save, and no Personal address book is loaded', async ({ page, context }) => {
  const api = await fixture(context); await page.goto('/merchant/' + organizationA + '/create'); await fill(page); await page.getByLabel('Nguồn đơn', { exact: true }).fill('WEB');
  await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); expect(api.posts()).toBe(0); expect(await page.getByLabel('Mã đơn nguồn', { exact: true }).evaluate((element: HTMLInputElement) => element.validity.valueMissing)).toBe(true);
  await page.getByLabel('Mã đơn nguồn', { exact: true }).fill('SOURCE-1'); await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Xác nhận thông tin doanh nghiệp' })).toBeVisible(); await expect(page.locator('.se-review-grid')).toContainText('SOURCE-1');
  await page.getByRole('button', { name: '← Chỉnh sửa thông tin', exact: true }).click(); await expect(page.getByLabel('Nguồn đơn', { exact: true })).toBeDisabled(); await expect(page.getByLabel('Mã đơn nguồn', { exact: true })).toHaveValue('SOURCE-1'); await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Xác nhận thông tin doanh nghiệp' })).toBeVisible(); expect(api.posts()).toBe(1); expect(api.requests.some(r => r.includes('/customer/addresses'))).toBe(false);
});
test('lost Merchant review save resolves through scoped receipt and preserves intent without a second POST', async ({ page, context }) => {
  const api = await fixture(context, true); await page.goto('/merchant/' + organizationA + '/create'); await fill(page); await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); await expect(page.getByRole('button', { name: 'Lưu bản nháp doanh nghiệp', exact: true })).toBeDisabled(); await page.getByRole('button', { name: 'Kiểm tra kết quả lưu', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Xác nhận thông tin doanh nghiệp' })).toBeVisible(); expect(api.posts()).toBe(1); await page.reload(); await expect(page.getByLabel('Kiện hàng đã lưu')).toContainText('Synthetic parcel');
});
test('Merchant without write rights cannot create or request review', async ({ page, context }) => {
  const api = await fixture(context, false, false); await page.goto('/merchant/' + organizationA + '/create'); await expect(page.getByRole('button', { name: 'Lưu bản nháp doanh nghiệp', exact: true })).toBeDisabled(); await expect(page.getByRole('button', { name: 'Xem lại thông tin', exact: true })).toBeDisabled(); await expect(page.locator('#sender-name')).toBeDisabled(); expect(api.posts()).toBe(0);
});
const importId = '10000000-0000-4000-8000-000000000007';
const time = { startsAt: '2027-03-02T02:00:00Z', endsAt: '2027-03-02T03:00:00Z', zoneId: 'Asia/Ho_Chi_Minh' };
const slot = { ...time, slotId: 'cef169c0-8f30-45a7-aced-479674da6d15', slotVersion: 2 };
async function shippingFixture(context: BrowserContext, lostBooking = false, expiresSoon = false, lostAssignment = false, pickup = false, cod = false, pickupCod = false) {
  const api = await fixture(context, false, true, true, cod), qid = '10000000-0000-4000-8000-000000000003', sid = '10000000-0000-4000-8000-000000000004', contractId = '10000000-0000-4000-8000-000000000005';
  let quote: Record<string, unknown>, booked = false, bookings = 0, quotes = 0, assignmentVersion = 0, assignmentWrites = 0;
  const managementRequests: string[] = [], exportRequests: string[] = [], trackingRequests: string[] = [];
  const routeData = { datasetVersion: 'ARGO-SIM-COVERAGE-1', originCode: 'SIM-A1', destinationCode: 'SIM-A2', classification: 'INTRA', dropOffCode: 'SIM-DROP-A1' };
  await context.route('**/api/v1/merchant-organizations/**', async route => {
    const req = route.request(), path = new URL(req.url()).pathname, now = Date.now(), base = '/api/v1/merchant-organizations/' + organizationA;
    const reply = (body: unknown, status = 200, etag?: string) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ...(etag ? { ETag: etag } : {}) }, body: JSON.stringify(body) });
    if (path.endsWith('/shipping-catalog')) return reply({ ...(cod ? { codMaximumVnd: 10000000 } : {}), ...(pickupCod ? { pickupCodEnabled: true } : {}), ...(pickup ? { pickupEnabled: true } : {}), simulation: true, serviceCode: 'ROAD_STANDARD', quoteEnabled: true, bookingEnabled: true, coverage: { datasetVersion: 'ARGO-SIM-COVERAGE-1', namespace: 'ARGO_SIMULATED_ADMIN_1', provenance: 'SIMULATION', effectiveFrom: new Date(now).toISOString(), areas: [{ code: 'SIM-A1', region: 'SIM-REGION-A', label: 'Synthetic origin', dropOffCode: 'SIM-DROP-A1' }, { code: 'SIM-A2', region: 'SIM-REGION-A', label: 'Synthetic destination', dropOffCode: 'SIM-DROP-A2' }], routes: [routeData] }, tariff: { version: 'ARGO-ROAD-TARIFF-1', intraFirstVnd: 25000, intraStepVnd: 3000, interFirstVnd: 38000, interStepVnd: 5000, stepGrams: 500, volumetricDivisor: 5000, maxParcels: 5, maxActualGrams: 20000, maxDimensionMm: 1000, maxGirthMm: 2000, ttlSeconds: 900, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' }, contract: { id: contractId, organizationId: organizationA, version: 1, tariffVersion: 'ARGO-ROAD-TARIFF-1', state: 'ACTIVE', effectiveFrom: new Date(now - 1000).toISOString(), effectiveTo: null }, paymentMethod: 'CASH_ON_HANDOVER', payer: 'SENDER', paymentCollectionEnabled: false });
    if (pickup && path.endsWith('/pickup-slots')) {
      const req = route.request();
      expect(req.headers()['if-match']).toBe('"v1"');
      expect(req.method()).toBe('GET');
      expect(new URL(req.url()).searchParams.get('originCode')).toBe('SIM-A1');
      return reply({ items: [slot], page: 0, hasMore: false });
    }
    if (path.endsWith('/quotes')) {
      const scheduled = 'pickup' in req.postDataJSON();
      if (scheduled) {
        expect(pickup).toBe(true);
        expect(req.postDataJSON()).toEqual({ originCode: 'SIM-A1', destinationCode: 'SIM-A2',
          ordinaryGoodsConfirmed: true, ...(pickupCod ? { codAmountVnd: 125000 } : {}), pickup: { slotId: slot.slotId, slotVersion: slot.slotVersion } });
      }
      quotes++; const body = api.body(), parcels = body.parcels as Record<string, unknown>[], created = now - (expiresSoon ? 898000 : 0);
      quote = { id: qid, organizationId: organizationA, facilityId: null, creatorAccountId: account, preparationId: id, preparationVersion: 1, contractId, contractVersion: 1, tariffVersion: 'ARGO-ROAD-TARIFF-1', route: routeData, parcels: parcels.map(({ weightGrams, lengthMm, widthMm, heightMm }) => ({ weightGrams, lengthMm, widthMm, heightMm })), feeLines: [{ parcelNumber: 1, actualGrams: 500, chargeableGrams: 500, feeVnd: 25000 }], totalVnd: 25000, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE', createdAt: new Date(created).toISOString(), expiresAt: new Date(created + 900000).toISOString(), consumedBy: null };
      expect(req.headers()['if-match']).toBe('"v1"'); expect(req.headers()['idempotency-key']).toMatch(/^[a-f0-9-]{36}$/);
      const amount = (!scheduled || pickupCod) && cod ? { codAmountVnd: 125000 } : {};
      if (!scheduled) expect(req.postDataJSON()).toEqual({ originCode: 'SIM-A1', destinationCode: 'SIM-A2', ordinaryGoodsConfirmed: true, ...amount });
      return reply({ ...amount, quote: scheduled ? { ...quote, route: { ...routeData, dropOffCode: null } } : quote,
        ...(scheduled ? { pickup: { ...time, surchargeVnd: 0 } } : {}), usable: true, serverTime: new Date(now).toISOString() }, 201);
    }
    const record = () => { const body = structuredClone(api.body()); for (const k of ['sender', 'recipient']) body[k] = { ...(body[k] as object), phone: '+84901234567' }; return { simulation: true, ...(pickup ? { pickup: { ...time, surchargeVnd: 0 } } : {}), shipment: { id: sid, organizationId: organizationA, facilityId: null, creatorAccountId: account, code: 'AP-SIM-' + sid.replaceAll('-', ''), preparationId: id, preparationVersion: 1, bookingState: 'CONFIRMED', carrierState: 'NOT_ACCEPTED', input: { ...body, instructions: null }, quote: { ...quote, consumedBy: sid, ...(pickup ? { route: { ...routeData, dropOffCode: null } } : {}) }, totalVnd: 25000, createdAt: new Date(now).toISOString(), parcels: [{ id: qid, parcelNumber: 1, facts: (body.parcels as object[])[0] }] }, obligation: { id: qid, organizationId: organizationA, facilityId: null, shipmentId: sid, quoteId: qid, amountVnd: 25000, currency: 'VND', state: 'UNPAID', payer: 'SENDER', method: 'CASH_ON_HANDOVER', policyVersion: 'BR13-BUSINESS-LOCAL-01', createdAt: new Date(now).toISOString() } }; };
    const assignment = () => ({ shipmentId: sid, organizationId: organizationA, assigneeAccountId: assignmentVersion ? account : null, version: assignmentVersion, updatedAt: assignmentVersion ? new Date(now).toISOString() : null });
    if (path.endsWith('/bookings')) { bookings++; booked = true; expect(req.postDataJSON()).toEqual({ quoteId: qid }); return lostBooking ? route.abort('failed') : reply(record(), 201, '"v1"'); }
    if (path.includes('/shipping-booking-receipts/')) return reply({ targetId: sid, outcome: 'COMMITTED' });
    if (path === base + '/shipment-preparations/' + id && booked) return reply({ id, organizationId: organizationA, facilityId: null, creatorAccountId: account, state: 'BOOKED', preparationState: 'DRAFT', version: 2, input: record().shipment.input, sourceChannel: null, sourceOrderReference: null, createdAt: new Date(now).toISOString(), updatedAt: new Date(now).toISOString(), allowedActions: [] }, 200, '"v2"');
    if (booked && req.method() === 'GET' && path === base + '/shipments/' + sid + '/tracking') {
      const query = new URL(req.url()).searchParams;
      expect(query.get('limit')).toBe('20');
      expect(query.has('afterEvent')).toBe(false);
      // The original handover endpoint omits schemaVersion.
      trackingRequests.push(query.get('schemaVersion') ?? 'PRIVATE_LINEHAUL_TRACKING_1');
      // The owner can still read the booking when the later tracking sources are unavailable.
      return reply({ code: 'TRACKING_SOURCE_UNAVAILABLE' }, 503);
    }
    if (path === base + '/shipments/' + sid && booked) return reply(record(), 200, '"v1"');
    if (path === base + '/shipments' && new URL(req.url()).searchParams.get('view') === 'management') { managementRequests.push(new URL(req.url()).search); const page = Number(new URL(req.url()).searchParams.get('page') ?? 0); return reply({ schemaVersion: 'ORGANIZATION_MANAGEMENT_2', generatedAt: new Date(now).toISOString(), timeZone: 'Asia/Ho_Chi_Minh', summary: { bookedShipments: booked ? '1' : '0', waitingForHandover: booked ? '1' : '0', unassigned: booked && !assignmentVersion ? '1' : '0', confirmedFeesVnd: booked ? '25000' : '0', unpaidFeesVnd: booked ? '25000' : '0' }, total: booked ? '1' : '0', page, size: 20, hasNext: false, items: booked && page === 0 ? [{ record: record(), handling: { shipmentId: sid, state: 'WAITING_FOR_HANDOVER', version: 0, parcels: [{ parcelId: qid, parcelNumber: 1, barcode: 'AP-P-' + qid.replaceAll('-', ''), state: 'NOT_ACCEPTED' }], events: [], labelAvailable: true, simulation: true }, status: 'WAITING_FOR_HANDOVER', source: { sourceChannel: null, sourceOrderReference: null, facilityId: null, importJobIds: new URL(req.url()).searchParams.get('batchId') === importId ? [importId] : [] }, assignment: assignment(), allowedActions: ['READ_LABEL', 'EXPORT', 'EXPORT_PII', 'ASSIGN'] }] : [] }); }
    if (path === base + '/shipments') return reply({ items: booked ? [record()] : [], page: 0, size: 20, hasNext: false });
    if (path.endsWith('/assignment')) { if (req.method() === 'PUT') { assignmentWrites++; expect(req.headers()['if-match']).toBe('"a0"'); expect(req.postDataJSON()).toEqual({ assigneeAccountId: account, reasonCode: 'INITIAL_ASSIGNMENT' }); assignmentVersion = 1; if (lostAssignment) return route.abort('failed'); } return reply(assignment(), 200, '"a' + assignmentVersion + '"'); }
    if (path.endsWith('/assignment-candidates')) return reply({ items: [{ accountId: account, membershipId: businessContextsFixture[0].membershipId, displayName: 'Synthetic Customer', role: 'OWNER' }], page: 0, size: 20, hasNext: false });
    if (path.includes('/shipment-assignment-receipts/')) return reply({ targetId: sid, version: 1, outcome: 'COMMITTED' });
    if (path.endsWith('/internal-history')) return reply({ items: assignmentVersion ? [{ id: contractId, operation: 'ASSIGNED', actorAccountId: account, priorAssigneeAccountId: null, assigneeAccountId: account, priorVersion: 0, newVersion: 1, occurredAt: new Date(now).toISOString() }] : [], page: 0, size: 20, hasNext: false });
    if (path.endsWith('/shipment-exports')) { exportRequests.push(new URL(req.url()).search); const pii = new URL(req.url()).searchParams.get('includePii') === 'true'; return reply({ schemaVersion: 'ORGANIZATION_EXPORT_1', exportId: contractId, organizationId: organizationA, generatedAt: new Date(now).toISOString(), timeZone: 'Asia/Ho_Chi_Minh', piiIncluded: pii, rowCount: 1, columns: ['shipmentCode', 'bookingTimeVietnam', 'reference', 'sourceChannel', 'sourceOrderReference', 'service', 'origin', 'destination', 'parcelCount', 'totalVnd', 'paymentState', 'creatorAccountId', 'facilityId', 'importJobIds', 'assigneeAccountId', ...(pii ? ['recipientName', 'recipientPhone', 'recipientAddress'] : [])], rows: [[record().shipment.code, '13/11/2026 08:00:00', '=HYPERLINK(1)', '', '', 'ROAD_STANDARD', 'SIM-A1', 'SIM-A2', '1', '25000', 'UNPAID', account, '', '', '', ...(pii ? ['Synthetic recipient', '+84901234567', 'Synthetic street'] : [])]] }); }
    if (path.endsWith('/labels')) return route.fulfill({ contentType: 'application/pdf', headers: { 'Cache-Control': 'no-store' }, body: '%PDF-Synthetic UI fixture only' });
    return route.fallback();
  });
  return { api, bookings: () => bookings, quotes: () => quotes, managementRequests, exportRequests, trackingRequests, assignmentWrites: () => assignmentWrites };
}

for (const business of [false, true]) for (const fault of (business ? ['measurements', 'route', 'facility', 'drop-off'] : ['measurements', 'route', 'drop-off'])) {
  test(`${business ? 'Business' : 'Personal'} binds quote recovery to the original ${fault}`, async ({ page, context }) => {
    await shippingFixture(context);
    if (!business) await page.route('**/customer/shipping-catalog', route => route.fulfill({ json: toolsCatalog }));
    const base = '/api/v1/' + (business ? 'merchant-organizations/' + organizationA : 'customer');
    const quoteId = '10000000-0000-4000-8000-000000000003';
    const created = Date.now();
    const quote = {
      id: quoteId,
      ...(business ? { organizationId: organizationA, facilityId: null, creatorAccountId: account, preparationId: id, preparationVersion: 1,
        contractId: '10000000-0000-4000-8000-000000000005', contractVersion: 1 } : { accountId: account, draftId: id, draftVersion: 1 }),
      tariffVersion: toolsCatalog.tariff.version, route: toolsCatalog.coverage.routes[0],
      parcels: [{ weightGrams: 500, lengthMm: 101, widthMm: 101, heightMm: 101 }],
      feeLines: [{ parcelNumber: 1, actualGrams: 500, chargeableGrams: 500, feeVnd: 25000 }],
      totalVnd: 25000, taxTreatment: toolsCatalog.tariff.taxTreatment,
      createdAt: new Date(created).toISOString(), expiresAt: new Date(created + 900000).toISOString(), consumedBy: null,
    };
    const wrong = (() => {
      switch (fault) {
        case 'route': return { ...quote, route: toolsCatalog.coverage.routes[1] };
        case 'drop-off': return { ...quote, route: { ...quote.route, dropOffCode: 'SIM-DROP-A2' } };
        case 'facility': return { ...quote, facilityId: '10000000-0000-4000-8000-000000000007' };
        default: return { ...quote, parcels: [{ ...quote.parcels[0], lengthMm: 102 }] };
      }
    })();
    const view = (value: typeof quote) => ({ quote: value, usable: true, serverTime: quote.createdAt });
    const headers = { 'Cache-Control': 'no-store' };
    const keys: string[] = [], receipts: string[] = [];
    let reads = 0, bookings = 0;
    await page.route('**' + base + '/**/quotes', route => {
      keys.push(route.request().headers()['idempotency-key']);
      return fault !== 'measurements' ? route.abort('failed') : route.fulfill({ headers, status: 201, json: view(wrong) });
    });
    await page.route('**' + base + (business ? '/shipping-quote-receipts/*' : '/quote-receipts/*'), route => {
      receipts.push(route.request().url().split('/').at(-1)!);
      return route.fulfill({ headers, json: { targetId: quoteId, outcome: 'COMMITTED' } });
    });
    await page.route('**' + base + '/shipping-quotes/' + quoteId, route =>
      route.fulfill({ headers, json: view(++reads === 1 ? wrong : quote) }));
    await page.route('**/bookings', route => { bookings++; return route.abort(); });
    await page.goto(business ? '/merchant/' + organizationA + '/create' : '/personal/create');
    await fill(page);
    await page.getByRole('button', { name: business ? 'Xem lại thông tin' : 'Tiếp tục báo giá →', exact: true }).click();
    await expect(page.getByLabel('Kiện hàng đã lưu')).toContainText('10,1 × 10,1 × 10,1 cm');
    await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
    const price = page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true });
    const check = page.getByRole('button', { name: 'Kiểm tra kết quả báo giá', exact: true });
    const book = page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true });
    await price.click();
    await expect(check.or(book)).toBeVisible();
    await expect(book).toHaveCount(0);
    await check.click();
    await expect.poll(() => reads).toBe(1);
    await expect(page.getByRole('alert').filter({ hasText: 'Chưa xác nhận được kết quả' }).or(book)).toBeVisible();
    await expect(book).toHaveCount(0);
    await expect(price).toBeDisabled();
    await check.click();
    await expect(book).toBeEnabled();
    expect(keys).toHaveLength(1);
    expect(keys[0]).toBeTruthy();
    expect(receipts).toEqual([keys[0], keys[0]]);
    expect(bookings).toBe(0);
  });
}

async function bookForManagement(page: Page) {
  await page.goto('/merchant/' + organizationA + '/create'); await fill(page); await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); await page.getByRole('checkbox').check(); await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click(); await expect(page.getByLabel('Kiện hàng đã lưu')).toBeVisible();
}
test('import progress resumes from scoped shipments and a fresh draft after reload', async ({ context, page }) => {
  const api = await shippingFixture(context);
  await bookForManagement(page);
  const second = '10000000-0000-4000-8000-000000000008';
  const base = '/merchant/' + organizationA;
  const input = { ...api.api.body(), reference: null, instructions: null,
    sender: { ...api.api.body().sender as object, phone: '+84901234567' },
    recipient: { ...api.api.body().recipient as object, phone: '+84901234567' } };
  const createdAt = '2026-11-10T01:00:00Z';
  const headers = { 'Cache-Control': 'no-store', ETag: '"v2"' };
  const source = { sourceChannel: 'CSV', facilityId: null };
  const owner = { organizationId: organizationA, facilityId: null, creatorAccountId: account, createdAt, updatedAt: createdAt };
  const rows = [id, second].map((preparationId, i) => ({ rowNumber: i + 1, state: 'CREATED', preparationId,
    input: { ...source, ...input, sourceOrderReference: 'SOURCE-' + (i + 1) }, errors: [], version: 2 }));
  await context.route('**/shipment-imports/' + importId + '**', route => route.fulfill({ headers, json: {
    ...owner, id: importId, templateVersion: 'BUSINESS_CSV_V1', state: 'COMPLETED', version: 2, totalRows: 3, validRows: 0, invalidRows: 1, createdRows: 2, conflictRows: 0,
    rows: [...rows, { rowNumber: 3, state: 'INVALID', input: null, preparationId: null, version: 1,
      errors: [{ rowNumber: 3, field: 'sender_name', code: 'FORMULA_NOT_ALLOWED' }] }], page: 0, size: 20, hasNext: false,
  } }));
  let deny = true;
  await context.route('**/shipment-preparations/' + second, route => deny
    ? route.fulfill({ status: 404, headers, json: { code: 'RESOURCE_NOT_FOUND' } })
    : route.fulfill({ headers, json: { ...owner, id: second, state: 'DRAFT', preparationState: 'DRAFT', version: 2,
      input, sourceChannel: 'CSV', sourceOrderReference: 'SOURCE-2', allowedActions: ['UPDATE'] } }));
  await page.goto(base + '/imports?job=' + importId);
  const progress = page.getByRole('region', { name: 'Tiến độ đặt đơn' });
  await expect(progress.getByRole('alert')).toBeVisible();
  await expect(progress.getByRole('link')).toHaveCount(0);
  deny = false;
  await progress.getByRole('button', { name: 'Thử lại' }).click();
  await expect(progress).toContainText('Đã đặt 1/2');
  await page.reload();
  await expect(progress.getByRole('link', { name: 'Xem vận đơn và nhãn' })).toHaveAttribute('href', base + '/shipments?batchId=' + importId);
  await expect(page.getByRole('button', { name: 'Xem lỗi dòng 3' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Xem lại đơn', exact: true })).toHaveCount(1);
  await progress.getByRole('link', { name: /Xem nháp tiếp theo · Dòng 2/ }).click();
  await expect(page.getByRole('link', { name: 'Quay lại đợt nhập' })).toHaveAttribute('href', base + '/imports?job=' + importId);
  expect(api.bookings()).toBe(1);
});
test('Management filters survive detail, eight tabs and return without duplicated list screens', async ({ page, context }) => {
  const api = await shippingFixture(context); await bookForManagement(page); const path = '/merchant/' + organizationA + '/shipments'; await page.goto(path + '?category=WAITING&sourceChannel=WEB&sort=FEE_DESC'); await expect(page.getByRole('heading', { name: 'Quản lý vận đơn', exact: true })).toBeVisible(); await expect(page.locator('.om-table tbody tr')).toHaveCount(1); expect(api.managementRequests.some(q => q.includes('sourceChannel=WEB') && q.includes('status=WAITING_FOR_HANDOVER'))).toBe(true);
  await page.getByRole('link', { name: 'Xem chi tiết', exact: true }).click();
  await expect(page.getByRole('tab')).toHaveCount(8);
  await page.getByRole('tab', { name: 'Kiện hàng', exact: true }).click();
  await expect(page.getByRole('tabpanel')).toContainText('AP-P-');
  await page.getByRole('tab', { name: 'Hành trình', exact: true }).click();
  const panel = page.getByRole('tabpanel');
  await expect(panel).toContainText('Chưa có sự kiện Carrier');
  await expect(panel.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' }).getByRole('alert')).toContainText('Chưa tải được nguồn hành trình');
  await expect(panel.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' }).getByRole('alert')).toContainText('Chưa đọc được nguồn xác nhận giao hàng');
  expect([...api.trackingRequests].sort()).toEqual([
    'PRIVATE_DELIVERY_TRACKING_1', 'PRIVATE_LINEHAUL_TRACKING_1', 'PRIVATE_LINEHAUL_TRACKING_2',
  ]);
  await page.getByRole('tab', { name: 'Lịch sử', exact: true }).click();
  await expect(page.getByRole('tabpanel')).toContainText('Chưa có thay đổi phân công');
  await page.getByRole('tab', { name: 'Lịch sử', exact: true }).press('Home');
  await expect(page.getByRole('tab', { name: 'Tổng quan', exact: true })).toHaveAttribute('aria-selected', 'true');
  await page.getByRole('link', { name: 'Danh sách vận đơn', exact: true }).click();
  await expect(page).toHaveURL(/category=WAITING/);
  await expect(page.locator('input[name=sourceChannel]')).toHaveValue('WEB');
  const calls = api.managementRequests.length;
  await page.getByRole('link', { name: 'Đang vận chuyển', exact: true }).click();
  await expect.poll(() => api.managementRequests.length).toBeGreaterThan(calls);
  const next = new URLSearchParams(api.managementRequests.at(-1));
  expect(next.get('journey')).toBe('TRANSIT');
  expect(next.has('status')).toBe(false);
  expect(next.get('sourceChannel')).toBe('WEB');
  await expect(page.getByRole('link', { name: 'Đang vận chuyển', exact: true })).toHaveAttribute('aria-current', 'page');
});
test('Management assignment resolves unknown outcome through actor receipt without another PUT', async ({ page, context }) => {
  const api = await shippingFixture(context, false, false, true); await bookForManagement(page); await page.getByRole('button', { name: 'Phân công / chuyển trách nhiệm' }).click(); await page.getByLabel('Thành viên có quyền tại kho', { exact: true }).selectOption(account); await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click(); await expect(page.getByRole('button', { name: 'Kiểm tra kết quả phân công' })).toBeVisible(); await expect(page.getByRole('button', { name: 'Xác nhận phân công', exact: true })).toBeDisabled(); await page.getByRole('button', { name: 'Kiểm tra kết quả phân công' }).click(); await expect(page.getByRole('status')).toContainText('Đã xác nhận kết quả'); expect(api.assignmentWrites()).toBe(1); await page.getByRole('tab', { name: 'Lịch sử', exact: true }).click(); await expect(page.locator('.om-history')).toContainText(['Xác nhận Booking', 'Phân công']); await expect(page.locator('.pb-unpaid')).toHaveText('UNPAID');
});
test('Management exports exact literal CSV and XLSX with explicit PII opt in', async ({ page, context }) => {
  const api = await shippingFixture(context); await bookForManagement(page); await page.goto('/merchant/' + organizationA + '/shipments'); await expect(page.locator('.om-table tbody tr')).toHaveCount(1);
  const csvEvent = page.waitForEvent('download'); await page.getByRole('button', { name: 'Xuất CSV', exact: true }).click(); const csv = await csvEvent; const fs = await import('node:fs/promises'); const text = await fs.readFile((await csv.path())!, 'utf8'); expect(text).toContain('LOCAL/TEST SIMULATION'); expect(text).toContain("'=HYPERLINK(1)"); expect(text).not.toContain('+84901234567'); expect(api.exportRequests[0]).toContain('includePii=false');
  await page.getByLabel('Gồm liên hệ người nhận (cần quyền riêng)').check(); const event = page.waitForEvent('download'); await page.getByRole('button', { name: 'Xuất Excel', exact: true }).click(); const file = await event, xlsx = await import('xlsx'); const workbook = xlsx.read(await fs.readFile((await file.path())!)); const sheet = workbook.Sheets.VanDon; expect(sheet.C7.v).toBe('=HYPERLINK(1)'); expect(sheet.C7.t).toBe('s'); expect(sheet.C7.f).toBeUndefined(); expect(sheet.Q7.v).toBe('+84901234567'); expect(api.exportRequests[1]).toContain('includePii=true');
});
test('Management selected labels deny partial output and mobile layout stays within viewport', async ({ page, context }) => {
  await shippingFixture(context); await bookForManagement(page); await page.setViewportSize({ width: 390, height: 844 }); await page.goto('/merchant/' + organizationA + '/shipments'); await expect(page.locator('.om-table tbody tr')).toHaveCount(1); await page.getByLabel('Chọn tất cả vận đơn trên trang', { exact: true }).check(); const event = page.waitForEvent('download'); await page.getByRole('button', { name: 'Tải nhãn đã chọn (.zip)' }).click(); expect((await event).suggestedFilename()).toBe('argopost-business-labels.zip'); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true); await page.screenshot({ path: '../../../.demo/organization-management/management-mobile.png', fullPage: true, animations: 'disabled' });
  await context.route('**/labels', route => route.fulfill({ status: 404, contentType: 'application/json', body: '{"code":"RESOURCE_NOT_FOUND"}' })); let downloads = 0; page.on('download', () => downloads++); await page.getByRole('button', { name: 'Tải nhãn đã chọn (.zip)' }).click(); await expect(page.getByRole('alert')).toContainText('Chưa tạo ZIP'); expect(downloads).toBe(0);
});
test('Management facility-scoped member uses server admission and row actions without organization-wide grants', async ({ page, context }) => {
  await shippingFixture(context); await bookForManagement(page); await context.route('**/api/v1/customer/business-contexts', route => route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({ schemaVersion: 'BUSINESS_CONTEXTS_V1', items: [{ ...businessContextsFixture[0], authorityVersion: 2, permissions: ['dashboard.read'] }] }) }));
  await page.goto('/merchant/' + organizationA + '/shipments'); await expect(page.getByRole('navigation', { name: 'Điều hướng Business' }).getByRole('link', { name: 'Quản lý vận đơn', exact: true })).toBeVisible(); await expect(page.locator('.om-table tbody tr')).toHaveCount(1); await expect(page.getByRole('button', { name: 'Xuất CSV', exact: true })).toBeEnabled(); await page.getByRole('link', { name: 'Xem chi tiết', exact: true }).click(); await expect(page.getByRole('button', { name: 'Phân công / chuyển trách nhiệm' })).toBeEnabled();
});
test('Business saved review quotes and books with its own namespace then shows immutable detail and private label', async ({ page, context }) => {
  const api = await shippingFixture(context); await page.goto('/merchant/' + organizationA + '/create'); await fill(page); await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); await page.getByRole('checkbox').check(); await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await expect(page.locator('.pb-total')).toContainText('25.000'); await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Chi tiết vận đơn doanh nghiệp', exact: true })).toBeVisible(); await expect(page.locator('.pb-unpaid')).toHaveText('UNPAID'); await expect(page.getByLabel('Kiện hàng đã lưu')).toContainText('Synthetic parcel'); const download = page.waitForEvent('download'); await page.getByRole('button', { name: 'Tải nhãn tất cả kiện', exact: true }).click(); expect((await download).suggestedFilename()).toMatch(/^argopost-.*\.pdf$/); expect(api.quotes()).toBe(1); expect(api.bookings()).toBe(1); expect(api.api.requests.some(r => r.includes('/customer/addresses'))).toBe(false);
});
test('unknown Business Booking locks edit and resolves its scoped receipt without another POST', async ({ page, context }) => {
  const api = await shippingFixture(context, true); await page.goto('/merchant/' + organizationA + '/create'); await fill(page); await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); await page.getByRole('checkbox').check(); await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click(); await expect(page.getByRole('button', { name: '← Chỉnh sửa thông tin', exact: true })).toBeDisabled(); await page.getByRole('button', { name: 'Kiểm tra kết quả booking', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Chi tiết vận đơn doanh nghiệp', exact: true })).toBeVisible(); expect(api.bookings()).toBe(1);
});
test('expired Business Quote cannot send a Booking', async ({ page, context }) => {
  const api = await shippingFixture(context, false, true); await page.goto('/merchant/' + organizationA + '/create'); await fill(page); await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click(); await page.getByRole('checkbox').check(); await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await expect(page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true })).toBeDisabled({ timeout: 8000 }); expect(api.bookings()).toBe(0);
});
for (const width of [390, 768, 1440]) test(`aligned entry layout is bounded with complete facts at ${width}px`, async ({ page, context }) => {
  await fixture(context); await page.setViewportSize({ width, height: 960 });
  for (const url of ['/personal/create', '/merchant/' + organizationA + '/create']) {
    await page.goto(url); await expect(page.locator('#sender-name')).toBeVisible(); await fill(page); await page.getByRole('button', { name: '+ Thêm kiện (tối đa 5)', exact: true }).click(); await expect(page.locator('#weightGrams1')).toHaveValue(''); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true); await page.screenshot({ path: '../../../.demo/shipment-entry-parity/' + (url.startsWith('/personal') ? 'personal' : 'business') + '-' + width + '.png', fullPage: true, animations: 'disabled' });
  }
});

for (const width of [390, 1280]) {
  test(`Merchant COD validates whole VND and invalidates a previous quotation at ${width}px`, async ({ page, context }) => {
    await page.setViewportSize({ width, height: 860 });
    const api = await shippingFixture(context, false, false, false, false, true);
    await page.goto('/merchant/' + organizationA + '/create');
    await fill(page);
    await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click();
    await page.getByRole('checkbox', { name: /Tôi xác nhận chỉ khai/ }).check();
    await page.getByRole('checkbox', { name: /Thu hộ người gửi/ }).check();
    const amount = page.getByLabel('Số tiền thu hộ (VND)');
    const price = page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true });
    for (const value of ['0', '1.5', '10000001']) {
      await amount.fill(value);
      await expect(amount).toHaveAttribute('aria-invalid', 'true');
      await expect(price).toBeDisabled();
    }
    expect(api.quotes()).toBe(0);
    await amount.fill('125000');
    await price.click();
    const book = page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng' });
    await expect(book).toBeEnabled();
    await expect(page.locator('.pb-quote')).toContainText('125.000 VND');
    await expect(page.locator('.pb-total')).toContainText('25.000 VND');
    expect(await page.locator('.pb-panel').evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
    await amount.fill('125001');
    await expect(book).toHaveCount(0);
    expect(api.quotes()).toBe(1);
    expect(api.bookings()).toBe(0);
  });
}

test('Pickup Business · explicit schedule and draft binding', async ({ page, context }) => {
  await shippingFixture(context, false, false, false, true);
  await page.goto('/merchant/' + organizationA + '/create');
  await fill(page);
  await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click();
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

test('Pickup Business · only manage the original shipment under current Merchant authority', async ({ page, context }) => {
  await shippingFixture(context, false, false, false, true);
  const base = '/api/v1/merchant-organizations/' + organizationA + '/shipments/10000000-0000-4000-8000-000000000004/pickup';
  let allowed = true, writes = 0;
  await context.route('**' + base + '**', async route => {
    const req = route.request();
    const headers = { 'Cache-Control': 'no-store', ETag: '"v1"' };
    if (req.method() === 'GET') return route.fulfill({ headers, json: {
      ...time, version: 1, cancelled: false, changeAllowed: allowed, recordedAt: '2027-02-26T01:00:00Z',
    } });
    expect(new URL(req.url()).pathname).toBe(base + '/cancel');
    expect(req.postDataJSON()).toEqual({});
    expect(req.headers()['if-match']).toBe(headers.ETag);
    expect(req.headers()['idempotency-key']).toMatch(/^[a-f0-9-]{36}$/);
    allowed = false;
    writes++;
    return route.fulfill({ status: 409, headers, json: { code: 'PRECONDITION_STALE' } });
  });
  await page.goto('/merchant/' + organizationA + '/create');
  await fill(page);
  await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click();
  await page.getByRole('radio', { name: 'Lấy tại địa chỉ người gửi', exact: true }).check();
  await page.getByLabel('Khung giờ lấy hàng').selectOption(slot.slotId);
  await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
  await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click();
  await page.getByRole('tab', { name: 'Lấy hàng & Giao hàng' }).click();
  const panel = page.getByRole('region', { name: 'Quản lý lịch lấy hàng' });
  await expect(panel).toContainText('09:00');
  await panel.getByRole('button', { name: 'Hủy lịch lấy hàng' }).click();
  await panel.getByRole('button', { name: 'Xác nhận hủy lịch' }).click();
  await expect(panel.getByRole('alert')).toContainText('đã được cập nhật');
  await expect(panel).toContainText('Hiện không thể đổi hoặc hủy');
  await expect(panel.getByRole('button', { name: 'Hủy lịch lấy hàng' })).toHaveCount(0);
  await expect(panel.getByRole('button', { name: 'Đổi lịch lấy hàng' })).toHaveCount(0);
  expect(writes).toBe(1);
});

for (const width of [390, 1280]) test(`Merchant Pickup COD keeps the amount and refreshes the slot at ${width}px`, async ({ page, context }, testInfo) => {
  await page.setViewportSize({ width, height: 860 });
  const api = await shippingFixture(context, false, false, false, true, true, true);
  await page.goto('/merchant/' + organizationA + '/create');
  await fill(page);
  await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click();
  await page.getByRole('checkbox', { name: /Tôi xác nhận chỉ khai/ }).check();
  await page.getByRole('checkbox', { name: /Thu hộ người gửi/ }).check();
  const amount = page.getByLabel('Số tiền thu hộ (VND)');
  await amount.fill('125000');
  await page.getByRole('radio', { name: 'Lấy tại địa chỉ người gửi', exact: true }).check();
  await expect(amount).toHaveValue('125000');
  const price = page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true });
  await expect(price).toBeDisabled();
  await page.getByLabel('Khung giờ lấy hàng').selectOption(slot.slotId);
  await price.click();
  await expect(page.locator('.pb-policy-summary')).toContainText('Asia/Ho_Chi_Minh');
  await expect(page.locator('.pb-quote')).toContainText('125.000 VND');
  await expect(page.locator('.pb-total')).toContainText('25.000 VND');
  await expect(page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng' })).toBeEnabled();
  expect(await page.locator('.pb-panel').evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
  if (process.env.ARGOPOST_LOCAL_BOOKING_PREVIEW === 'true') {
    await page.locator('.pb-panel').screenshot({ path: testInfo.outputPath('pickup-cod.png') });
  }
  await page.getByRole('button', { name: 'Cập nhật lịch' }).click();
  await expect(price).toBeDisabled();
  await expect(amount).toHaveValue('125000');
  await expect(page.locator('.pb-quote')).toHaveCount(0);
  expect(api.quotes()).toBe(1);
});

test('Changing handover method clears COD, slot and incompatible quotes', async ({ page, context }) => {
  const api = await shippingFixture(context, false, false, false, true, true);
  await page.goto('/merchant/' + organizationA + '/create');
  await fill(page);
  await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click();
  await page.getByRole('checkbox', { name: /Tôi xác nhận chỉ khai/ }).check();
  const cash = page.getByRole('checkbox', { name: /Thu hộ người gửi/ });
  const price = page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true });
  const method = page.getByRole('radiogroup', { name: 'Cách gửi hàng' });
  const choices = page.getByLabel('Khung giờ lấy hàng');
  const amount = page.getByLabel('Số tiền thu hộ (VND)');
  await cash.check();
  await amount.fill('125000');
  await price.click();
  await expect(page.locator('.pb-quote')).toContainText('125.000 VND');
  await method.getByRole('radio', { name: 'Lấy tại địa chỉ người gửi', exact: true }).check();
  await expect(cash).toHaveCount(0);
  await expect(amount).toHaveCount(0);
  await expect(page.locator('.pb-quote')).toHaveCount(0);
  await expect(price).toBeDisabled();
  await choices.selectOption(slot.slotId);
  await price.click();
  await expect(page.locator('.pb-policy-summary')).toContainText('Asia/Ho_Chi_Minh');
  await expect(page.locator('.pb-quote')).not.toContainText('125.000 VND');
  await method.getByRole('radio', { name: 'Gửi tại bưu cục', exact: true }).check();
  await expect(choices).toHaveCount(0);
  await expect(page.locator('.pb-quote')).toHaveCount(0);
  await expect(cash).not.toBeChecked();
  await cash.check();
  await expect(amount).toHaveValue('');
  expect(api.quotes()).toBe(2);
  expect(api.bookings()).toBe(0);
});
