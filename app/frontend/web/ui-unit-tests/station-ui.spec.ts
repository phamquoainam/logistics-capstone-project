import { test, expect } from '@playwright/test';
import { checkLabelReauthorization } from './support/private-label-check';
import type { BrowserContext } from '@playwright/test';
// Isolated UI fixtures only. Mandatory runtime suite separately verifies real HTTPS/PG/Identity.
const actor = '10000000-0000-4000-8000-000000000001', owner = '10000000-0000-4000-8000-000000000002', shipment = '10000000-0000-4000-8000-000000000003', parcel = '10000000-0000-4000-8000-000000000004', draft = '10000000-0000-4000-8000-000000000005', quoteId = '10000000-0000-4000-8000-000000000006', scanId = '10000000-0000-4000-8000-000000000007';
async function fixture(context: BrowserContext, denied = false, guest = false) {
  let scanned = false, accepted = false, writes = 0, scanWrites = 0, loggedIn = !guest;const now = Date.now(), station = 'SIM-DROP-A1', barcode = 'AP-P-' + parcel.replaceAll('-', '');
  const facts = { description: 'Synthetic station parcel', quantity: 1, weightGrams: 500, lengthMm: 100, widthMm: 100, heightMm: 100, declaredValueVnd: 0 }, contact = { name: 'Synthetic Contact', phone: '+84901234567', address: { country: 'VN', administrativeArea: 'Synthetic area', locality: 'Synthetic locality', addressLine: 'Synthetic address' } };
  const quote = { id: quoteId, accountId: owner, draftId: draft, draftVersion: 1, tariffVersion: 'ARGO-ROAD-TARIFF-1', route: { datasetVersion: 'ARGO-SIM-COVERAGE-1', originCode: 'SIM-A1', destinationCode: 'SIM-A2', classification: 'INTRA', dropOffCode: station }, parcels: [{ weightGrams: 500, lengthMm: 100, widthMm: 100, heightMm: 100 }], feeLines: [{ parcelNumber: 1, actualGrams: 500, chargeableGrams: 500, feeVnd: 25000 }], totalVnd: 25000, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE', createdAt: new Date(now).toISOString(), expiresAt: new Date(now + 900000).toISOString(), consumedBy: shipment };
  const scan = { id: scanId, shipmentId: shipment, parcelId: parcel, barcode, stationCode: station, scannedAt: new Date(now).toISOString() };
  const view = () => ({ simulation: true, paymentState: 'UNPAID', policyVersion: 'BR13-LOCAL-INTAKE-01', scans: scanned ? [scan] : [], cargo: { shipment: { id: shipment, accountId: owner, code: 'AP-SIM-' + shipment.replaceAll('-', ''), draftId: draft, draftVersion: 1, bookingState: 'CONFIRMED', carrierState: 'NOT_ACCEPTED', input: { reference: 'Station UI fixture', instructions: null, sender: contact, recipient: contact, parcels: [facts] }, quote, totalVnd: 25000, createdAt: new Date(now).toISOString(), parcels: [{ id: parcel, parcelNumber: 1, facts }] }, handling: { shipmentId: shipment, state: accepted ? 'AT_STATION' : 'WAITING_FOR_HANDOVER', version: accepted ? 1 : 0, parcels: [{ parcelId: parcel, parcelNumber: 1, barcode, state: accepted ? 'AT_STATION' : 'NOT_ACCEPTED' }], events: accepted ? [{ id: scanId, type: 'CARRIER_ACCEPTED_AT_STATION', stationCode: station, occurredAt: new Date(now).toISOString(), provenance: 'SIMULATION' }] : [], labelAvailable: true, simulation: true } } });
  await context.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname, method = route.request().method();const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ challenge: 'synthetic-challenge' });if (path.endsWith('/login')) { loggedIn = true;return reply({ accountId: actor, accessToken: 'synthetic-access', expiresAt: new Date(now + 900000).toISOString() }); }if (path.endsWith('/refresh')) return loggedIn ? reply({ accountId: actor, accessToken: 'synthetic-access', expiresAt: new Date(now + 900000).toISOString() }) : reply({ code: 'SESSION_INVALID' }, 401);if (path.endsWith('/me')) return reply({ accountId: actor, displayName: 'Synthetic Staff', verifiedEmail: 'staff@example.invalid', securityVersion: 1 });
    if (path.endsWith('/stations')) return denied ? reply({ code: 'AUTHORITY_REQUIRED' }, 403) : reply({ stations: [{ code: station, datasetVersion: 'ARGO-SIM-COVERAGE-1', assignmentVersion: 1, permission: 'STATION_INTAKE', acceptanceEnabled: true }], simulation: true });
    if (path.endsWith('/scans') && method === 'POST') { scanWrites++;scanned = true;return reply(scan); }
    if (path.endsWith('/acceptance')) { writes++;accepted = true;return route.abort('failed'); }
    if (path.includes('/receipts/')) return reply({ operation: 'ACCEPT', targetId: scanId, shipmentId: shipment, outcome: 'COMMITTED' });
    if (path.includes('/parcels/') || path.endsWith('/shipments/' + shipment)) return reply(view());
    return reply({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 503);
  });return { barcode, writes: () => writes, scanWrites: () => scanWrites, view, scan };
}
test('pending Station logout locks the form until the server acknowledges the one logout command', async ({ page, context }) => {
  await fixture(context);
  let release!: () => void, started!: () => void, writes = 0;
  const gate = new Promise<void>(resolve => { release = resolve; });
  const seen = new Promise<void>(resolve => { started = resolve; });
  await context.route('**/api/v1/customer-auth/logout', async route => {
    writes++; started(); await gate; await route.fulfill({ status: 204 });
  });
  try {
    await page.goto('/operations/station');
    await expect(page.locator('#intake-station')).toHaveValue('SIM-DROP-A1');
    await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click();
    await seen;
    await expect(page.getByRole('button', { name: 'Đăng xuất', exact: true })).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Đăng xuất', exact: true })).toHaveText('Đang đăng xuất…');
    await expect(page.locator('main.so-main')).toHaveAttribute('aria-busy', 'true');
    await expect(page.locator('#intake-barcode')).toBeDisabled();
    expect(writes).toBe(1);
  } finally { release(); }
  await expect(page.getByRole('heading', { name: 'Đăng nhập bằng mật khẩu', exact: true })).toBeVisible();
  expect(writes).toBe(1);
});

test('pending Station logout remains locked when an earlier station lookup completes', async ({ page, context }) => {
  await fixture(context);
  let releaseStations!: () => void, stationStarted!: () => void, releaseLogout!: () => void;
  const stationsGate = new Promise<void>(resolve => { releaseStations = resolve; });
  const stationsSeen = new Promise<void>(resolve => { stationStarted = resolve; });
  const logoutGate = new Promise<void>(resolve => { releaseLogout = resolve; });
  await context.route('**/api/v1/station-operations/stations', async route => {
    stationStarted(); await stationsGate; await route.fallback();
  });
  await context.route('**/api/v1/customer-auth/logout', async route => {
    await logoutGate; await route.fulfill({ status: 204 });
  });
  try {
    await page.goto('/operations/station'); await stationsSeen;
    await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Đăng xuất', exact: true })).toHaveText('Đang đăng xuất…');
    releaseStations();
    await expect(page.locator('#intake-station')).toHaveValue('SIM-DROP-A1');
    await expect(page.getByRole('button', { name: 'Đăng xuất', exact: true })).toBeDisabled();
    await expect(page.locator('#intake-barcode')).toBeDisabled();
    await expect(page.locator('main.so-main')).toHaveAttribute('aria-busy', 'true');
  } finally { releaseStations(); releaseLogout(); }
  await expect(page.getByRole('heading', { name: 'Đăng nhập bằng mật khẩu', exact: true })).toBeVisible();
});

test('Operations denies a personal-only account without rendering staff actions or Personal sidebar', async ({ page, context }) => {
  await fixture(context, true);await page.goto('/operations/station');await expect(page.getByRole('alert')).toContainText('chưa có permission');await expect(page.locator('#intake-barcode')).toHaveCount(0);await expect(page.locator('#personal-sidebar')).toHaveCount(0);
});
test('Station login preserves the fixed Operations destination through authentication renders', async ({ page, context }) => {
  await fixture(context, false, true);await page.goto('/operations/station');await expect(page).toHaveURL(/\/login\?workspace=station$/);await page.getByLabel('Email đã xác minh', { exact: true }).fill('staff@example.invalid');await page.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-station-password');await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();await expect(page).toHaveURL(/\/operations\/station$/);await expect(page.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();await expect(page.locator('#intake-station')).toHaveValue('SIM-DROP-A1');
});
test('Station UI recovers unknown acceptance without a second POST or a PAID transition', async ({ page, context }) => {
  const f = await fixture(context);await page.goto('/operations/station');await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(f.barcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(page.getByText('1/1 kiện đã scan', { exact: false })).toBeVisible();await expect(page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true })).toBeDisabled();await page.getByRole('checkbox').check();await page.screenshot({ path: '../../../.demo/milestone-b-station-desktop.png', fullPage: true, animations: 'disabled' });await page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();await expect(page.getByRole('heading', { name: 'Kết quả chưa xác định', exact: true })).toBeVisible();await expect(page.locator('#intake-barcode')).toBeDisabled();await page.getByRole('button', { name: 'Kiểm tra kết quả đã lưu', exact: true }).click();await expect(page.locator('.so-intake')).toContainText('Đã tiếp nhận tại Station');await expect(page.locator('.so-intake')).toContainText('UNPAID');expect(f.writes()).toBe(1);await expect(page.getByRole('button', { name: 'Thanh toán', exact: true })).toHaveCount(0);await page.setViewportSize({ width: 390, height: 844 });await page.screenshot({ path: '../../../.demo/milestone-b-station-mobile.png', fullPage: true, animations: 'disabled' });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
test('Station can end the session while an acceptance receipt remains unresolved', async ({ page, context }) => {
  const f = await fixture(context);
  let logouts = 0;
  await context.route('**/api/v1/customer-auth/logout', async route => {
    expect(route.request().method()).toBe('POST');
    logouts++;
    await route.fulfill({ status: 204 });
  });
  await page.goto('/operations/station');
  const input = page.getByLabel('Scan hoặc nhập mã kiện', { exact: true });
  await input.fill(f.barcode);
  await input.press('Enter');
  await expect(page.getByRole('status')).toContainText('Đã ghi nhận scan');
  await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Kết quả chưa xác định', exact: true })).toBeVisible();
  await expect(input).toBeDisabled();

  const logout = page.getByRole('button', { name: 'Đăng xuất', exact: true });
  await expect(logout).toBeEnabled();
  await logout.click();
  await expect(page).toHaveURL(/\/login\?workspace=station$/);
  await expect(page.locator('.so-intake')).toHaveCount(0);
  expect(logouts).toBe(1);
  expect(f.writes()).toBe(1);
  expect(f.scanWrites()).toBe(1);
});

test('prepared private labels cannot follow the Station view into another Shipment', async ({ page, context }) => {
  const f = await fixture(context);await context.route('**/labels.pdf', route => route.fulfill({ contentType: 'application/pdf', body: '%PDF-1.7\nSynthetic isolated UI bytes' }));await page.goto('/operations/station');await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(f.barcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(page.getByText('1/1 kiện đã scan', { exact: false })).toBeVisible();await page.getByRole('button', { name: 'Tải / In nhãn', exact: true }).click();const save = page.getByRole('link', { name: 'Lưu PDF', exact: true });await expect(save).toBeVisible();const firstUrl = await save.getAttribute('href');
  const nextId = '10000000-0000-4000-8000-000000000008', nextParcel = '10000000-0000-4000-8000-000000000009', nextDraft = '10000000-0000-4000-8000-000000000010', nextQuote = '10000000-0000-4000-8000-000000000011', nextScanId = '10000000-0000-4000-8000-000000000012', nextBarcode = 'AP-P-' + nextParcel.replaceAll('-', '');
  const next = structuredClone(f.view());next.cargo.shipment.id = nextId;next.cargo.shipment.code = 'AP-SIM-' + nextId.replaceAll('-', '');next.cargo.shipment.draftId = nextDraft;next.cargo.shipment.quote.id = nextQuote;next.cargo.shipment.quote.draftId = nextDraft;next.cargo.shipment.quote.consumedBy = nextId;next.cargo.shipment.parcels[0].id = nextParcel;next.cargo.handling.shipmentId = nextId;next.cargo.handling.parcels[0].parcelId = nextParcel;next.cargo.handling.parcels[0].barcode = nextBarcode;const nextScan = { ...f.scan, id: nextScanId, shipmentId: nextId, parcelId: nextParcel, barcode: nextBarcode };next.scans = [nextScan];
  await context.route('**/parcels/' + nextBarcode, route => route.fulfill({ contentType: 'application/json', body: JSON.stringify(next) }));await context.route('**/stations/SIM-DROP-A1/scans', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify(nextScan) }));await context.route('**/shipments/' + nextId, route => route.fulfill({ contentType: 'application/json', body: JSON.stringify(next) }));
  await page.getByRole('button', { name: 'Tra cứu vận đơn khác', exact: true }).click();
  await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(nextBarcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(page.locator('.so-intake h2')).toContainText(next.cargo.shipment.code);await expect(save).toHaveCount(0);await expect(page.getByRole('link', { name: 'Mở bản in PDF', exact: true })).toHaveCount(0);await page.getByRole('button', { name: 'Tải / In nhãn', exact: true }).click();await expect(save).toHaveAttribute('download', 'argopost-simulation-' + nextId + '.pdf');expect(await save.getAttribute('href')).not.toBe(firstUrl);
});
test('early PDF mount can prepare the current private label before passive effects run', async ({ page, context }) => {
  const f = await fixture(context);let reads = 0;await context.route('**/labels.pdf', route => { reads++;return route.fulfill({ contentType: 'application/pdf', body: '%PDF-1.7\nSynthetic isolated UI bytes' }); });
  await page.addInitScript(() => {
    const observer = new MutationObserver(() => {
      const button = Array.from(document.querySelectorAll('button')).find(b => b.textContent === 'Tải / In nhãn');
      if (button) { observer.disconnect();button.click(); }
    });observer.observe(document, { childList: true, subtree: true });
  });
  await page.goto('/operations/station');await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(f.barcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();
  await expect.poll(() => reads).toBe(1);await expect(page.getByRole('link', { name: 'Lưu PDF', exact: true })).toBeVisible();
});

test('Station reload reads the same committed intake without repeating a physical command', async ({ page, context }) => {
  const f = await fixture(context);let reads = 0;
  context.on('request', request => { if (request.method() === 'GET' && new URL(request.url()).pathname.endsWith('/shipments/' + shipment)) reads++; });
  await page.goto('/operations/station');await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(f.barcode);await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).press('Enter');
  await expect(page.getByText('1/1 kiện đã scan', { exact: false })).toBeVisible();await page.getByRole('checkbox').check();await page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();
  await page.getByRole('button', { name: 'Kiểm tra kết quả đã lưu', exact: true }).click();await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toContainText(scanId);
  const before = reads;await page.reload();await expect(page.locator('.so-intake')).toContainText('Đã tiếp nhận tại Station');await expect(page.locator('.so-intake')).toContainText('UNPAID');expect(reads).toBeGreaterThan(before);expect(f.writes()).toBe(1);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);expect(new URL(page.url()).searchParams.get('shipment')).toBe(shipment);expect(page.url()).not.toContain('receipts');
});

test('Station reload never resolves a shipment through an unassigned site', async ({ page, context }) => {
  await fixture(context);let reads = 0;context.on('request', request => { if (new URL(request.url()).pathname.includes('/shipments/')) reads++; });
  await page.goto('/operations/station?station=SIM-DROP-B1&shipment=' + shipment);await expect(page.getByRole('alert')).toContainText('phân công');await expect(page.locator('.so-intake')).toHaveCount(0);expect(reads).toBe(0);
});

test('unknown Station outcome rejects a receipt for a different Shipment', async ({ page, context }) => {
  const f = await fixture(context);await context.route('**/receipts/*', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ operation: 'ACCEPT', targetId: scanId, shipmentId: '10000000-0000-4000-8000-000000000099', outcome: 'COMMITTED' }) }));
  await page.goto('/operations/station');await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(f.barcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await page.getByRole('checkbox').check();await page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();
  await page.getByRole('button', { name: 'Kiểm tra kết quả đã lưu', exact: true }).click();await expect(page.getByRole('heading', { name: 'Kết quả chưa xác định', exact: true })).toBeVisible();await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toHaveCount(0);await expect(page.locator('#intake-barcode')).toBeDisabled();expect(f.writes()).toBe(1);
});

test('Station blocks a second scan after a refusal and lets staff leave the stale shipment', async ({ page, context }) => {
  const f = await fixture(context);
  let attempts = 0;
  await context.route('**/scans', route => {
    attempts++;
    return route.fulfill({ status: 409, contentType: 'application/json', body: JSON.stringify({ code: 'STATE_CONFLICT' }) });
  });
  await page.goto('/operations/station');
  const input = page.getByLabel('Scan hoặc nhập mã kiện', { exact: true });
  await input.fill(f.barcode);
  await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Đọc lại dữ liệu đã lưu');
  await expect(input).toBeDisabled();
  await expect(page.getByRole('checkbox')).toBeDisabled();
  await page.getByRole('button', { name: 'Tra cứu vận đơn khác', exact: true }).click();
  await expect(input).toBeEnabled();
  await expect(input).toHaveValue('');
  await expect(page.locator('.so-intake')).toHaveCount(0);
  expect(attempts).toBe(1);
  expect(f.writes()).toBe(0);
});

for (const status of [409, 412]) test('Station conflict ' + status + ' requires a fresh read and a new physical check', async ({ page, context }) => {
  const f = await fixture(context);let writes = 0;
  await context.route('**/acceptance', route => { writes++;return route.fulfill({ status, contentType: 'application/json', body: JSON.stringify({ code: status === 409 ? 'STATE_CONFLICT' : 'PRECONDITION_STALE' }) }); });
  await page.goto('/operations/station');await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(f.barcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await page.getByRole('checkbox').check();await page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Đọc lại dữ liệu đã lưu');await expect(page.locator('.so-intake .so-heading')).toContainText('Chưa tiếp nhận');await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toHaveCount(0);
  await expect(page.getByRole('checkbox')).not.toBeChecked();
  await expect(page.getByRole('checkbox')).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true })).toBeDisabled();
  await expect(page.locator('#intake-barcode')).toBeDisabled();
  await page.getByRole('button', { name: 'Đọc lại dữ liệu đã lưu', exact: true }).click();await expect(page.getByRole('status')).toContainText('Đã đọc lại');await expect(page.getByRole('checkbox')).not.toBeChecked();await expect(page.getByRole('checkbox')).toBeEnabled();
  await expect(page.locator('.so-intake')).toContainText('UNPAID');expect(writes).toBe(1);
});

test('pending Station acceptance blocks duplicate commands and never announces optimistic success', async ({ page, context }) => {
  const f = await fixture(context);let writes = 0;let release: () => void = () => undefined;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await context.route('**/acceptance', async route => { writes++;await gate;await route.abort('failed'); });
  try {
    await page.goto('/operations/station');await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(f.barcode);await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).press('Enter');await page.getByRole('checkbox').check();await page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();
    await expect(page.locator('main.so-main')).toHaveAttribute('aria-busy', 'true');await expect(page.locator('#intake-barcode')).toBeDisabled();await expect(page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true })).toBeDisabled();await page.keyboard.press('Enter');await expect(page.locator('.so-intake .so-heading')).toContainText('Chưa tiếp nhận');expect(writes).toBe(1);
    release();await expect(page.getByRole('heading', { name: 'Kết quả chưa xác định', exact: true })).toBeVisible();expect(writes).toBe(1);
  } finally { release(); }
});

test('revoked Station read-back removes the previously visible private intake', async ({ page, context }) => {
  const f = await fixture(context);let denied = false;
  await context.route('**/shipments/' + shipment, route => route.fulfill({ status: denied ? 403 : 200, contentType: 'application/json', body: JSON.stringify(denied ? { code: 'AUTHORITY_REQUIRED' } : f.view()) }));
  await page.goto('/operations/station');await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(f.barcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(page.getByRole('status')).toContainText('Đã ghi nhận scan');await expect(page.locator('.so-intake')).toContainText('Synthetic Contact');denied = true;
  await page.getByRole('button', { name: 'Đọc lại dữ liệu đã lưu', exact: true }).click();await expect(page.getByRole('alert')).toContainText('Quyền Station không còn hiệu lực');await expect(page.locator('.so-intake')).toHaveCount(0);await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toHaveCount(0);expect(f.writes()).toBe(0);
});

for (const status of [401, 403, 404]) test('receipt ' + status + ' clears private Station detail ' + (status === 401 ? 'through session expiry' : 'and preserves the original unknown command'), async ({ page, context }) => {
  const f = await fixture(context);let denied = true;const receiptKeys: string[] = [];
  await context.route('**/receipts/*', route => {
    receiptKeys.push(new URL(route.request().url()).pathname.split('/').at(-1)!);
    return route.fulfill({ status: denied ? status : 200, contentType: 'application/json', body: JSON.stringify(denied ? { code: status === 401 ? 'SESSION_INVALID' : status === 404 ? 'RESOURCE_NOT_FOUND' : 'AUTHORITY_REQUIRED' } : { operation: 'ACCEPT', targetId: scanId, shipmentId: shipment, outcome: 'COMMITTED' }) });
  });
  await page.goto('/operations/station');await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(f.barcode);await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).press('Enter');await expect(page.getByRole('status')).toContainText('Đã ghi nhận scan');
  await page.getByRole('checkbox').check();await page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();await expect(page.getByRole('heading', { name: 'Kết quả chưa xác định', exact: true })).toBeVisible();
  const response = page.waitForResponse(r => new URL(r.url()).pathname.includes('/receipts/'));await page.getByRole('button', { name: 'Kiểm tra kết quả đã lưu', exact: true }).click();expect((await response).status()).toBe(status);
  await expect(page.locator('.so-intake')).toHaveCount(0);await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toHaveCount(0);await expect(page.getByRole('button', { name: 'Tải / In nhãn', exact: true })).toHaveCount(0);expect(f.writes()).toBe(1);
  if (status === 401) { await expect(page).toHaveURL(/\/login\?workspace=station$/);await expect(page.locator('#intake-barcode')).toHaveCount(0);expect(receiptKeys).toHaveLength(1);return; }
  await expect(page.locator('#intake-barcode')).toBeDisabled();
  denied = false;await page.getByRole('button', { name: 'Kiểm tra kết quả đã lưu', exact: true }).click();await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toContainText(scanId);await expect(page.locator('.so-intake')).toContainText('Đã tiếp nhận tại Station');
  expect(receiptKeys).toHaveLength(2);expect(receiptKeys[1]).toBe(receiptKeys[0]);expect(f.writes()).toBe(1);
});


test('Shipment code lookup reads the authoritative view without claiming a parcel scan', async ({ page, context }) => {
  const f = await fixture(context);await page.goto('/operations/station');await page.locator('#intake-barcode').fill('AP-SIM-' + shipment.replaceAll('-', ''));await page.getByRole('button', { name: 'Tra cứu vận đơn', exact: true }).click();await expect(page.locator('.so-intake h2')).toContainText('AP-SIM-' + shipment.replaceAll('-', ''));await expect(page.locator('.so-intake')).toContainText('0/1 kiện đã scan');await expect(page.getByRole('status')).toContainText('tra cứu không xác nhận đã scan');await expect(page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true })).toBeDisabled();expect(f.scanWrites()).toBe(0);expect(f.writes()).toBe(0);
});

test('duplicate parcel scan explains unchanged progress and does not submit another scan', async ({ page, context }) => {
  const f = await fixture(context);await page.goto('/operations/station');for (let i = 0; i < 2; i++) { await page.locator('#intake-barcode').fill(f.barcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(page.locator('.so-intake')).toContainText('1/1 kiện đã scan'); }await expect(page.getByRole('status')).toContainText('không ghi scan trùng');expect(f.scanWrites()).toBe(1);expect(f.writes()).toBe(0);
});

test('a parcel from another Shipment cannot silently replace an in-progress intake', async ({ page, context }) => {
  const f = await fixture(context);await page.goto('/operations/station');await page.locator('#intake-barcode').fill(f.barcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(page.locator('.so-intake')).toContainText('1/1 kiện đã scan');await page.getByRole('checkbox').check();
  const nextId = '10000000-0000-4000-8000-000000000008', nextParcel = '10000000-0000-4000-8000-000000000009', nextBarcode = 'AP-P-' + nextParcel.replaceAll('-', '');const next = structuredClone(f.view());next.cargo.shipment.id = nextId;next.cargo.shipment.code = 'AP-SIM-' + nextId.replaceAll('-', '');next.cargo.shipment.quote.consumedBy = nextId;next.cargo.shipment.parcels[0].id = nextParcel;next.cargo.handling.shipmentId = nextId;next.cargo.handling.parcels[0].parcelId = nextParcel;next.cargo.handling.parcels[0].barcode = nextBarcode;next.scans = [];
  await context.route('**/parcels/' + nextBarcode, route => route.fulfill({ contentType: 'application/json', body: JSON.stringify(next) }));await context.route('**/shipments/' + nextId, route => route.fulfill({ contentType: 'application/json', body: JSON.stringify(next) }));
  await page.locator('#intake-barcode').fill(nextBarcode);await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(page.getByRole('alert')).toContainText('không thuộc vận đơn đang đối chiếu');await expect(page.locator('.so-intake h2')).toContainText('AP-SIM-' + shipment.replaceAll('-', ''));await expect(page.getByRole('checkbox')).not.toBeChecked();expect(f.scanWrites()).toBe(1);
  await page.getByRole('button', { name: 'Tra cứu vận đơn khác', exact: true }).click();await expect(page.locator('.so-intake')).toHaveCount(0);await page.locator('#intake-barcode').fill('AP-SIM-' + nextId.replaceAll('-', ''));await page.getByRole('button', { name: 'Tra cứu vận đơn', exact: true }).click();await expect(page.locator('.so-intake h2')).toContainText('AP-SIM-' + nextId.replaceAll('-', ''));await expect(page.locator('.so-intake')).toContainText('0/1 kiện đã scan');expect(f.scanWrites()).toBe(1);expect(f.writes()).toBe(0);
});

test('Station removes the previous private PDF during reauthorization and after denial', async ({ page, context }) => {
  const shipment = await fixture(context);
  await page.goto('/operations/station');
  await page.getByLabel('Scan hoặc nhập mã kiện', { exact: true }).fill(shipment.barcode);
  await page.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();
  await expect(page.getByText('1/1 kiện đã scan', { exact: false })).toBeVisible();
  await checkLabelReauthorization(page);
});

test('Ops shows only pending receipt during history, rejects missing or mismatched history and recovers without repeating acceptance', async ({ page, context }) => {
  const f = await fixture(context);
  const origin = 'https://operations.example.invalid', site = draft, stationCode = f.scan.stationCode;
  let accepted = false, writes = 0, reads = 0;
  const receipt = { operation: 'ACCEPT', targetId: scanId, shipmentId: shipment, outcome: 'COMMITTED' };
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await context.route(origin + '/**', async route => {
    const path = new URL(route.request().url()).pathname;
    if (!path.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + path) });
    const reply = (json: unknown) => route.fulfill({ json });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-ops-csrf-token-123456' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), expiresAt: new Date(Date.now() + 900000).toISOString(), accountId: actor });
    if (path.endsWith('/me')) return reply({ accountId: actor, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path === '/api/v1/ops/sites') return reply({ sites: [{ id: site, code: stationCode, name: 'Synthetic Station', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ', 'STATION_INTAKE'], effectiveFrom: f.scan.scannedAt, effectiveTo: null }] });
    if (path.includes('/receipts/')) return reply(receipt);
    if (path.endsWith('/intake-receipt')) {
      reads++;
      await gate;
      return reply({ shipmentId: shipment, stationCode, acceptance: reads === 1 ? null : {
        actorId: actor, occurredAt: f.scan.scannedAt, receipt: { ...receipt, targetId: reads === 2 ? quoteId : scanId },
        parcels: [{ parcelId: parcel, scanId, stationCode }],
      } });
    }
    if (path.endsWith('/acceptance')) { writes++; accepted = true; }
    const data = f.view(), s = data.cargo.shipment, handling = data.cargo.handling;
    if (accepted) {
      handling.state = 'AT_STATION'; handling.version = 1; handling.parcels[0].state = 'AT_STATION';
      handling.events.push({ id: quoteId, type: 'CARRIER_ACCEPTED_AT_STATION', stationCode, occurredAt: f.scan.scannedAt, provenance: 'SIMULATION' });
    }
    return reply({ ...data, scans: [f.scan], cargo: { shipmentId: shipment, shipmentCode: s.code, ownerType: 'PERSONAL', accountId: owner,
      organizationId: null, facilityId: null, quoteId, totalVnd: s.totalVnd, createdAt: s.createdAt, input: s.input,
      route: s.quote.route, parcels: s.parcels, handling } });
  });
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(origin + '/ops/station');
  await page.locator('#intake-barcode').fill(f.barcode);
  await page.locator('#intake-barcode').press('Enter');
  await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện' }).click();
  const verified = page.getByRole('region', { name: 'Receipt tiếp nhận' });
  const retry = page.getByRole('button', { name: 'Kiểm tra kết quả đã lưu' });
  try {
    await expect(page.getByText(/Đang đối chiếu lịch sử tiếp nhận/)).toContainText(scanId);
    await expect(page.locator('main.so-main')).toHaveAttribute('aria-busy', 'true');
    await expect(page.locator('#intake-barcode')).toBeDisabled();
    await expect(verified).toHaveCount(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  } finally { release(); }
  await expect(retry).toBeEnabled();
  await expect(verified).toHaveCount(0);
  await retry.click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác nhận được kết quả');
  await expect(verified).toHaveCount(0);
  await retry.click();
  await expect(verified).toContainText('Tiếp nhận bởi bạn');
  await expect(verified).toContainText(scanId);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  expect([writes, reads]).toEqual([1, 3]);
});
