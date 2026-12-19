import { expect, test } from '@playwright/test';

// Browser regression only. No staff credentials, real parcel labels or receipt writes.
const enabled = process.env.VITE_PICKUP_RECEIVING_ENABLED === 'true';
const id = (n: number) => '88888888-8888-4888-8888-' + String(n).padStart(12, '0');
const ref = (n: number) => ({ id: id(n), version: 1 });
const station = ref(1), proofId = id(2), shipmentId = id(3), accountId = id(4);
const time = '2026-12-10T07:00:00Z', barcode = 'AP-P-' + id(21).replaceAll('-', '');
const selection = { station, proofId, request: ref(5), assignment: ref(6), attempt: ref(7) };

test(enabled ? 'Station recovers lost scan and confirmation responses with their own keys' : 'Receiving stays hidden by default', async ({ page }) => {
  let scans = 0, reads = 0, lookups = 0, confirms = 0;
  let revoked = false;
  let lostKey = '', confirmKey = '';
  const original = { stationVersion: station.version, request: selection.request, assignment: selection.assignment, attempt: selection.attempt };
  const receipt = { receiptId: id(40), proofId, shipmentId, stationVersion: station.version, confirmedAt: time, parcelCount: 2 };
  const batch = () => ({ selection, shipmentId, courierId: id(9), recordedAt: time, expected: 2, scanned: scans });
  await page.route('**/api/v1/**', route => {
    const request = route.request(), path = new URL(request.url()).pathname;
    const reply = (json: unknown) => route.fulfill({ json, headers: { 'Cache-Control': 'no-store' } });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-receiving-csrf' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId, expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId, displayName: 'Test Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path === '/api/v1/ops/sites') return reply({ sites: revoked ? [] : [{ id: station.id, code: 'TEST-STATION', name: 'Trạm kiểm thử',
      type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ'], effectiveFrom: time, effectiveTo: null }] });
    const root = '/api/v1/ops/sites/' + station.id + '/pickup-receiving';
    if (path === root + '/' + proofId + '/confirm') {
      confirms++;
      expect(request.method()).toBe('POST');
      expect(request.postDataJSON()).toEqual({ ...original, scanIds: [id(31), id(32)] });
      confirmKey = request.headers()['idempotency-key'];
      return route.abort();
    }
    if (path === root + '/' + proofId + '/receipt') {
      expect(request.method()).toBe('GET');
      return reply(receipt);
    }
    if (path === root) {
      reads++;
      return reply({ items: [batch()], nextAfter: null });
    }
    if (path === root + '/' + proofId) return reply({ batch: batch(), canConfirm: true, parcels: [1, 2].map(n => ({
      parcelId: id(20 + n), scanId: n <= scans ? id(30 + n) : null, observedAt: n <= scans ? time : null,
    })) });
    if (path === root + '/' + proofId + '/scans' && request.method() === 'POST') {
      scans++;
      if (scans === 2) {
        expect(request.postDataJSON().barcode).toBe('AP-P-' + id(22).replaceAll('-', ''));
        lostKey = request.headers()['idempotency-key'];
        return route.abort();
      }
      expect(request.postDataJSON().barcode).toBe(barcode);
      return reply({ scanId: id(31), parcel: { parcelId: id(21), shipmentId }, observedAt: time });
    }
    if (path === root + '/' + proofId + '/recovery') {
      lookups++;
      expect(request.method()).toBe('POST');
      if (confirmKey) {
        expect(request.headers()['idempotency-key']).toBe(confirmKey);
        expect(request.postDataJSON()).toEqual(original);
        // An unrelated receipt must leave the original command recoverable.
        if (lookups === 2) return reply({ ...receipt, shipmentId: id(41) });
        if (lookups === 3) return reply({ ...receipt, confirmedAt: new Date(Date.parse(time) - 1).toISOString() });
        return reply(receipt);
      }
      expect(request.headers()['idempotency-key']).toBe(lostKey);
      expect(request.postDataJSON()).not.toHaveProperty('barcode');
      return reply({ scanId: id(32), parcel: { parcelId: id(22), shipmentId }, observedAt: time });
    }
    return route.abort();
  });
  await page.goto('/ops/pickup-receiving');
  if (!enabled) {
    await expect(page).toHaveURL(/\/ops\/station$/);
    await expect(page.getByRole('button', { name: 'Đăng xuất' })).toBeVisible();
    await expect(page.locator('a[href="/ops/pickup-receiving"]')).toHaveCount(0);
    expect(reads).toBe(0);
    return;
  }
  await page.getByRole('button', { name: /Mở lô/ }).click();
  const input = page.getByLabel('Mã quét');
  await input.fill(barcode);
  await input.press('Enter');
  const status = page.locator('.sp-page [role="status"]');
  await expect(status).toContainText('Đã ghi nhận kiện');
  await input.fill(barcode);
  await expect(page.getByText(/Kiện này đã được quét/)).toBeVisible();
  await expect(status).toBeEmpty();
  await expect(page.getByRole('button', { name: 'Đối chiếu mã đã quét' })).toBeDisabled();
  await input.press('Enter');
  await input.clear();
  await expect(status).toBeEmpty();
  await expect(page.getByText('Đã quét 1 / 2 kiện')).toBeVisible();
  expect(scans).toBe(1);

  // A response can be lost just before a clerk switches Operations screens.
  await input.fill('AP-P-' + id(22).replaceAll('-', ''));
  await input.press('Enter');
  const recover = page.getByRole('button', { name: 'Tra cứu yêu cầu gốc' });
  await expect(recover).toBeFocused();
  expect(lostKey).toBeTruthy();
  await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })));
  await expect(recover).toHaveCount(0);
  await expect(input).toHaveCount(0);
  await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true })));
  await expect(recover).toBeFocused();
  expect(scans).toBe(2);
  expect(lookups).toBe(0);
  const menu = page.getByRole('button', { name: 'Mở menu nội bộ' });
  if (await menu.isVisible()) await menu.click();
  await page.locator('a[href="/ops/inventory"]').click();
  await expect(page).toHaveURL(/\/ops\/inventory$/);
  await page.goBack();
  await expect(recover).toBeFocused();
  await expect(page.getByText(proofId)).toHaveCount(0);
  await expect(page.getByRole('button', { name: /Mở lô/ })).toHaveCount(0);
  await expect(input).toHaveCount(0);
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Đã quét 2 / 2 kiện' })).toBeFocused();
  // A scanner's trailing Enter must never confirm custody. Require a deliberate move to the button.
  await page.keyboard.press('Enter');
  await page.keyboard.press('Tab');
  await expect(page.getByRole('button', { name: 'Xác nhận nhận 2 kiện' })).toBeFocused();
  await expect(recover).toHaveCount(0);
  expect(confirms).toBe(0);
  expect(lookups).toBe(1);

  // The Station may have committed custody before the connection was lost.
  await page.keyboard.press('Enter');
  await expect(recover).toBeFocused();
  expect(confirmKey).toBeTruthy();
  expect(confirmKey).not.toBe(lostKey);
  for (const expectedLookups of [2, 3]) {
    await recover.click();
    await expect(recover).toBeFocused();
    expect(lookups).toBe(expectedLookups);
    await expect(page.getByText(receipt.receiptId, { exact: true })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Xác nhận nhận 2 kiện' })).toBeDisabled();
  }
  await recover.click();
  await expect(page.getByText(receipt.receiptId, { exact: true })).toBeVisible();
  await expect(recover).toHaveCount(0);
  await page.getByRole('button', { name: 'Kiểm tra lại biên nhận' }).click();
  await expect(page.getByText('Đã đối chiếu biên nhận tại trạm.')).toBeVisible();
  expect(confirms).toBe(1);
  expect(lookups).toBe(4);
  expect(scans).toBe(2);
  // Browser history can restore a frozen document without mounting a new route.
  await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })));
  await expect(page.getByText(receipt.receiptId, { exact: true })).toHaveCount(0);
  await expect(page.getByText(proofId, { exact: true })).toHaveCount(0);
  revoked = true;
  await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true })));
  await expect(page.getByText('Chưa có trạm trong phạm vi được cấp.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Kiểm tra lại biên nhận' })).toHaveCount(0);
  expect(confirms).toBe(1);
});
