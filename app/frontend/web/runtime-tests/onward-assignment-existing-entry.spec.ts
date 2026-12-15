import { expect, test } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { AssignmentLoad, AssignmentResult } from '../src/customer/delivery-assignments';
import { observeAssignmentTiming } from './support/customer-facility-timing';

let timing: ReturnType<typeof observeAssignmentTiming> | undefined;
test.beforeEach(({ page }) => { timing = observeAssignmentTiming(page, 'assignment'); });
test.afterEach(({}, info) => { timing?.finish(info.status ?? 'interrupted'); });

test('Dispatcher creates one exact two-parcel assignment at the Final Station', async ({ page }) => {
  const privateDirectory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: { email: string; password: string; siteId: string; siteCode: string; courier: string;
    labels: { parcelId: string; shipmentId: string; barcode: string }[] } =
    JSON.parse(readFileSync(resolve(privateDirectory, 'onward-assignment-private.json'), 'utf8'));
  const expectedItems = input.labels.map(({ parcelId, shipmentId }) => ({ binding: { parcelId, shipmentId }, custodyVersion: 5 }));
  expect(expectedItems).toHaveLength(2);
  const path = '/api/v1/ops/sites/' + input.siteId + '/delivery-assignments';
  const writes: string[] = [];
  page.on('request', request => {
    const target = new URL(request.url()).pathname;
    if (target.startsWith('/api/v1/ops/sites/') && request.method() !== 'GET') writes.push(target);
  });
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  const station = page.getByLabel('Station', { exact: true });
  await expect(station.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  if (await station.inputValue() !== input.siteCode) await station.selectOption(input.siteCode);
  await page.getByRole('button', { name: 'Phân công mới', exact: true }).click();

  const parcels = page.getByRole('table', { name: 'Kiện tại Station', exact: true });
  await expect(parcels.getByRole('checkbox', { checked: false })).toHaveCount(2);
  for (const label of input.labels) {
    const row = parcels.getByRole('row').filter({ has: page.getByRole('cell', { name: label.barcode, exact: true }) });
    await expect(row.getByRole('cell', { name: 'Đủ điều kiện', exact: true })).toBeVisible();
    await row.getByRole('checkbox', { name: 'Chọn ' + label.barcode, exact: true }).check();
  }
  const confirmation = page.getByRole('button', { name: 'Xác nhận phân công', exact: true });
  await expect(confirmation).toBeDisabled();
  await page.getByLabel('Courier đủ quyền', { exact: true }).selectOption(input.courier);
  await expect(confirmation).toBeDisabled();
  await page.getByRole('checkbox', { name: 'Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', exact: true }).check();

  // Opt-in fault for the isolated TEST host. Forward the real command exactly once,
  // discard its committed response, then require an explicit same-tab retry.
  const dropResponse = process.env.S003_TEST_DROP_ASSIGNMENT_RESPONSE === 'true';
  const waitForWrite = () => page.waitForResponse(response =>
    new URL(response.url()).pathname === path && response.request().method() === 'POST');
  let first: { result: AssignmentResult; body: string | null; key: string | null } | undefined;
  if (dropResponse) {
    await page.route(url => url.pathname === path, async route => {
      const request = route.request();
      expect(request.method()).toBe('POST');
      const committed = await route.fetch({ maxRetries: 0, maxRedirects: 0 });
      try {
        expect(committed.status()).toBe(201);
        expect(committed.headers().etag).toBe('"1"');
        const result = await committed.json() as AssignmentResult;
        first = { result, body: request.postData(), key: await request.headerValue('idempotency-key') };
      } finally {
        await committed.dispose();
        await route.abort('failed');
      }
    }, { times: 1 });
    await confirmation.click();
    const retry = page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true });
    await expect(retry).toBeVisible();
    if (!first) throw new Error('ASSIGNMENT_COMMIT_NOT_OBSERVED');
    expect(first.result.receipt.replayed).toBe(false);
    expect(first.key).toBe(first.result.receipt.operationKey);
    await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Tồn kho tại điểm', exact: true })).toBeVisible();
    await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
    await expect(retry).toBeEnabled();
    await expect(station).toHaveValue(input.siteCode);
    await expect(page.getByRole('button', { name: 'Phân công mới', exact: true })).toBeDisabled();
    expect(writes).toEqual([path]);
  }
  const creation = waitForWrite();
  if (dropResponse) await page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true }).click();
  else await confirmation.click();
  const response = await creation;
  expect(response.status()).toBe(201);
  expect(await response.headerValue('etag')).toBe('"1"');
  const created = await response.json() as AssignmentResult;
  expect(created.assignment).toMatchObject({ siteId: input.siteId, courierId: input.courier, state: 'ASSIGNED', version: 1 });
  expect(created.assignment.items).toEqual(expectedItems);
  expect(created.receipt).toMatchObject({ operation: 'CREATE', committedVersion: 1, assignmentId: created.assignment.id, replayed: dropResponse });
  expect(created.receipt.operationKey).toBe(await response.request().headerValue('idempotency-key'));
  if (dropResponse) {
    if (!first) throw new Error('ASSIGNMENT_COMMIT_NOT_OBSERVED');
    expect(response.request().postData()).toBe(first.body);
    expect(created).toEqual({ ...first.result, receipt: { ...first.result.receipt, replayed: true } });
    await expect(page.getByText('Đã lưu phân công phiên bản 1 · Biên nhận yêu cầu trước. Người giữ kiện không thay đổi.', { exact: true })).toBeVisible();
  } else {
    await expect(page.getByText('Đã lưu phân công phiên bản 1. Người giữ kiện không thay đổi.', { exact: true })).toBeVisible();
  }

  await page.reload();
  const reloadedStation = page.getByLabel('Station', { exact: true });
  await expect(reloadedStation.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  const list = page.waitForResponse(r => new URL(r.url()).pathname === path && r.request().method() === 'GET');
  if (await reloadedStation.inputValue() === input.siteCode) await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  else await reloadedStation.selectOption(input.siteCode);
  expect((await list).status()).toBe(200);
  const readBack = page.waitForResponse(r =>
    new URL(r.url()).pathname === path + '/' + created.assignment.id && r.request().method() === 'GET');
  await page.getByRole('button', { name: 'Xem ' + created.assignment.id.slice(-8), exact: true }).click();
  const detail = await readBack;
  expect(detail.status()).toBe(200);
  const load = await detail.json() as AssignmentLoad;
  expect(load.assignment).toEqual(created.assignment);
  expect(load.labels).toEqual(input.labels);
  await expect(page.getByRole('heading', { name: 'Toàn bộ 2 kiện · phiên bản 1', exact: true })).toBeVisible();
  expect(writes).toEqual(dropResponse ? [path, path] : [path]);
  if (dropResponse) writeFileSync(resolve(privateDirectory, 'onward-assignment-replay-safe.json'),
    JSON.stringify({ originalCommitted: true, sameBodyAndKey: true, sameReceipt: true, assignmentVersion: load.assignment.version, parcelCount: load.labels.length }), { flag: 'wx' });

  writeFileSync(resolve(privateDirectory, 'onward-assignment-result.json'),
    JSON.stringify({ assignmentId: created.assignment.id, operationKey: created.receipt.operationKey }), { flag: 'wx' });
});
