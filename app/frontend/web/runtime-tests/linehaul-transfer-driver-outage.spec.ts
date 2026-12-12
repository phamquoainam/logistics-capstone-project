import { expect, test } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

test('assigned Hub trip stays visible after candidate outage only after a fresh HTTPS read', async ({ page }) => {
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input = JSON.parse(readFileSync(resolve(directory, 'transfer-driver-outage-private.json'), 'utf8')) as {
    email: string; password: string; siteId: string; siteCode: string; tripId: string; code: string;
    manifestId: string; version: number; barcodes: string[];
  };
  const base = '/api/v1/ops/sites/' + input.siteId + '/transfers';
  const detail = base + '/' + input.tripId;
  const requests: string[] = [];
  const tripReads: number[] = [];
  let writes = 0;
  let faults = 0;
  let simulateOutage = false;

  page.on('request', request => {
    const url = new URL(request.url());
    if (!url.pathname.startsWith('/api/v1/ops/sites/')) return;
    if (request.method() === 'POST') writes++;
    if (request.method() === 'GET' && url.pathname === detail) requests.push('trip');
  });
  page.on('response', response => {
    if (response.request().method() === 'GET' && new URL(response.url()).pathname === detail) {
      tripReads.push(response.status());
    }
  });
  await page.route(url => url.pathname === base + '/drivers', async route => {
    expect(route.request().method()).toBe('GET');
    expect(new URL(route.request().url()).searchParams.get('manifestId')).toBe(input.manifestId);
    requests.push('drivers');
    if (!simulateOutage) {
      await route.continue();
      return;
    }
    faults++;
    await route.fulfill({ status: 503, json: { code: 'TRANSFER_UNAVAILABLE' }, headers: { 'Cache-Control': 'no-store' } });
  });

  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();
  await page.goto('/ops/transfers');

  const site = page.getByRole('combobox', { name: 'Station', exact: true });
  const reload = page.getByRole('button', { name: 'Tải lại', exact: true });
  await expect(reload).toBeEnabled();
  if (await site.inputValue() !== input.siteCode) await site.selectOption(input.siteCode);
  await expect(site).toHaveValue(input.siteCode);
  const reads = page.waitForResponse(response => {
    const url = new URL(response.url());
    return response.request().method() === 'GET' && url.pathname === base && url.searchParams.get('view') === 'LIFECYCLE_2';
  });
  await reload.click();
  const listResponse = await reads;
  const list = await listResponse.json() as { canPrepare?: boolean; items?: { id: string; state: string; version: number; itemCount: number }[]; code?: string };
  const current = list.items?.find(item => item.id === input.tripId);
  const problem = typeof list.code === 'string' && /^[A-Z_]+$/.test(list.code) ? list.code : null;
  writeFileSync(resolve(directory, 'transfer-driver-outage-preflight-safe.json'), JSON.stringify({
    listStatus: listResponse.status(), problem, canPrepare: list.canPrepare ?? null, totalRows: list.items?.length ?? null,
    currentTrip: Boolean(current), state: current?.state ?? null, currentVersion: current?.version ?? null,
    sameExpectedItemCount: current?.itemCount === input.barcodes.length,
  }), { flag: 'wx' });
  expect(listResponse.status()).toBe(200);
  expect(list.canPrepare).toBe(true);
  expect(current).toMatchObject({ state: 'ASSIGNED', version: input.version, itemCount: input.barcodes.length });
  const filter = page.getByLabel('Mã chuyến', { exact: true });
  const driverFilter = page.getByLabel('ID tài xế', { exact: true });
  const applyFilter = page.getByRole('button', { name: 'Lọc', exact: true });
  await driverFilter.fill('khong-dung-id');
  await applyFilter.click();
  await expect(driverFilter).toBeFocused();
  await expect(driverFilter).toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByRole('alert')).toContainText('ID tài xế');
  await expect(page.getByRole('table', { name: 'Danh sách chuyến' })).toBeVisible();
  await driverFilter.clear();
  await filter.fill(input.code);
  const filtered = () => page.waitForResponse(response => {
    const url = new URL(response.url());
    return response.request().method() === 'GET' && url.pathname === base
      && url.searchParams.get('code') === input.code && !url.searchParams.has('driverId')
      && url.searchParams.get('view') === 'LIFECYCLE_2';
  });
  // Fail only the first filtered read. Reload must ask the real server for
  // this exact code instead of silently reverting to the previous query.
  const failFirstFilter = (url: URL) => url.pathname === base && url.searchParams.get('code') === input.code;
  await page.route(failFirstFilter, route => route.fulfill({
    status: 503, json: { code: 'TRANSFER_UNAVAILABLE' }, headers: { 'Cache-Control': 'no-store' },
  }), { times: 1 });
  const interrupted = filtered();
  await applyFilter.click();
  expect((await interrupted).status()).toBe(503);
  await expect(page.getByRole('alert')).toContainText('Tải lại');
  const retried = page.waitForResponse(response => response.request().method() === 'GET'
    && new URL(response.url()).pathname === base);
  await reload.click();
  const response = await retried;
  const query = new URL(response.url()).searchParams;
  expect(query.get('code')).toBe(input.code);
  expect(query.has('driverId') || query.has('after')).toBe(false);
  await expect(filter).toHaveValue(input.code);
  expect(response.status()).toBe(200);
  const rows = await response.json() as { items: { id: string }[] };
  expect(rows.items.map(row => row.id)).toEqual([input.tripId]);
  const prepare = page.getByRole('button', { name: 'Lập chuyến', exact: true });
  await expect(prepare).toBeVisible();
  const eligible = page.waitForResponse(response => response.request().method() === 'GET'
    && new URL(response.url()).pathname === base + '/eligible-manifests');
  await prepare.click();
  const eligibleResponse = await eligible;
  expect(eligibleResponse.status()).toBe(200);
  const { items: availableManifests } = await eligibleResponse.json() as { items: { id: string }[] };
  expect(availableManifests.some(manifest => manifest.id === input.manifestId)).toBe(false);
  const open = page.getByRole('button', { name: 'Mở ' + input.code, exact: true });
  const driverRead = page.waitForResponse(response => response.request().method() === 'GET'
    && new URL(response.url()).pathname === base + '/drivers');
  await open.click();
  expect((await driverRead).status()).toBe(200);
  await expect(page.getByRole('heading', { name: input.code, exact: true })).toBeVisible();
  simulateOutage = true;
  await open.click();
  const workspace = page.locator('section[aria-labelledby="transfer-detail"]');
  await expect(workspace.getByRole('heading', { name: input.code, exact: true })).toBeVisible();
  await expect(workspace.getByRole('status')).toHaveText('Chưa thể tải danh sách tài xế để đổi phân công.');
  await expect(workspace.getByText('Đã phân công · Phiên bản ' + input.version, { exact: false })).toBeVisible();
  await expect(workspace.getByRole('button', { name: 'Lưu phân công mới', exact: true })).toBeDisabled();
  const cargo = workspace.getByRole('table', { name: '2 kiện dự kiến', exact: true });
  await expect(cargo.locator('tbody tr')).toHaveCount(input.barcodes.length);
  for (const barcode of input.barcodes) await expect(cargo.getByText(barcode, { exact: true })).toBeVisible();
  expect(requests).toEqual(['trip', 'drivers', 'trip', 'drivers', 'trip']);
  expect(tripReads).toEqual([200, 200, 200]);
  expect(faults).toBe(1);
  simulateOutage = false;
  const refreshed = filtered();
  await reload.click();
  expect((await refreshed).status()).toBe(200);
  await expect(filter).toHaveValue(input.code);
  const restored = page.waitForResponse(response => response.request().method() === 'GET'
    && new URL(response.url()).pathname === base + '/drivers');
  await open.click();
  expect((await restored).status()).toBe(200);
  await expect(workspace.getByRole('status')).toHaveCount(0);
  await expect(cargo.locator('tbody tr')).toHaveCount(input.barcodes.length);
  for (const barcode of input.barcodes) await expect(cargo.getByText(barcode, { exact: true })).toBeVisible();
  expect(tripReads).toEqual([200, 200, 200, 200]);
  expect(faults).toBe(1);
  expect(writes).toBe(0);
  writeFileSync(resolve(directory, 'transfer-driver-outage-browser-safe.json'), JSON.stringify({
    filteredRetryAfter503: true, filteredReload: true, invalidDriverCorrectable: true, driverReadRestored: true, genuineTripReads: tripReads, genuineDriverRead: 200, genuineEligibleRead: 200, assignedManifestExcluded: true, faults, writes, sameExpectedCargo: true, assignmentDisabledDuringOutage: true,
  }), { flag: 'wx' });
});
