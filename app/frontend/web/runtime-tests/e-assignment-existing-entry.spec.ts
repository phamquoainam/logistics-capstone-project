import { expect, test } from '@playwright/test';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { AssignmentLoad, AssignmentResult } from '../src/customer/delivery-assignments';
import { observeAssignmentTiming } from './support/customer-facility-timing';

import { checkedPair, recordOnce, exactHttps, requireOpsSubject, type EScope } from './support/e-assignment';

let timing: ReturnType<typeof observeAssignmentTiming> | undefined;
test.beforeEach(({ page }) => { timing = observeAssignmentTiming(page, 'assignment'); });
test.afterEach(({}, info) => { timing?.finish(info.status ?? 'interrupted'); });

test('Dispatcher creates one exact two-parcel assignment at the Final Station', async ({ page }) => {
  const privateDirectory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: EScope & { email: string; password: string; opsAccountId: string } =
    JSON.parse(readFileSync(resolve(privateDirectory, 'onward-assignment-private.json'), 'utf8'));
  const origin = process.env.S003_BROWSER_ORIGIN!;
  const resultPath = resolve(privateDirectory, 'onward-assignment-result.json');
  const journal = resolve(privateDirectory, 'onward-assignment-command-private.json');
  if (existsSync(journal) || existsSync(resultPath) || process.env.S003_TEST_DROP_ASSIGNMENT_RESPONSE === 'true')
    throw Error('E_CHECK_ORIGINAL_OUTCOME');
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
  const [subject] = await Promise.all([
    page.waitForResponse(r => r.request().method() === 'GET' && exactHttps(origin,r.url(),'/api/v1/ops-auth/me')),
    page.getByRole('button', { name: 'Đăng nhập', exact: true }).click(),
  ]);
  if (subject.status() !== 200) throw Error('E_OPS_SESSION_REQUIRED');
  requireOpsSubject(input.opsAccountId, input.courier, await subject.json());
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  const station = page.getByLabel('Station', { exact: true });
  await expect(station.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  if (await station.inputValue() !== input.siteCode) await station.selectOption(input.siteCode);
  const pool = '/api/v1/ops/sites/' + input.siteId + '/delivery-eligibility?limit=25';
  async function readPool(attempt: 1 | 2) {
    const [response] = await Promise.all([
      page.waitForResponse(r => r.request().method() === 'GET' && exactHttps(origin, r.url(), pool)),
      page.getByRole('button', { name: 'Phân công mới', exact: true }).click(),
    ]);
    const status = response.status();
    const noStore = await response.headerValue('cache-control') === 'no-store';
    if (!noStore) throw Error('E_ELIGIBILITY_CACHE_POLICY_' + status);
    if (status === 200) return response;
    const unavailable = status === 503 && (await response.json().catch(() => null))?.code === 'ELIGIBILITY_UNAVAILABLE';
    if (attempt !== 1 || !unavailable) throw Error('E_ELIGIBILITY_HTTP_' + status + '_READ_' + attempt);
    await expect(page.getByRole('alert')).toContainText('Chưa thể đọc nguồn');
    expect(writes).toHaveLength(0);
    await expect(station).toHaveValue(input.siteCode);
    writeFileSync(resolve(privateDirectory, 'eligibility-read-recovery.json'),
      JSON.stringify({ status, noStore, action: 'RELOAD_POOL_ONCE' }), { flag: 'wx' });
  }
  const snapshot = await readPool(1) ?? await readPool(2);
  if (!snapshot) throw Error('E_ELIGIBILITY_NOT_CURRENT');
  const { items: expectedItems, loadLabels } = checkedPair(input, await snapshot.json());

  const parcels = page.getByRole('table', { name: 'Kiện tại Station', exact: true });
  await expect(parcels.getByRole('checkbox', { checked: false })).toHaveCount(input.batchHeld?.length ?? 2);
  for (const label of loadLabels) {
    const row = parcels.getByRole('row').filter({ has: page.getByRole('cell', { name: label.barcode, exact: true }) });
    await expect(row.getByRole('cell', { name: 'Đủ điều kiện', exact: true })).toBeVisible();
    await row.getByRole('checkbox', { name: 'Chọn ' + label.barcode, exact: true }).check();
  }
  await expect(parcels.getByRole('checkbox', { checked: true })).toHaveCount(2);
  const confirmation = page.getByRole('button', { name: 'Xác nhận phân công', exact: true });
  await expect(confirmation).toBeDisabled();
  await page.getByLabel('Courier đủ quyền', { exact: true }).selectOption(input.courier);
  await expect(confirmation).toBeDisabled();
  await page.getByRole('checkbox', { name: 'Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', exact: true }).check();

  // This E driver never issues a second POST. Journal the exact original request
  // in the existing restricted TEST directory before forwarding it.
  let sent = false;
  let blocked!: (error: Error) => void;
  const rejected = new Promise<never>((_, reject) => { blocked = reject; });
  await page.route(url => url.pathname.startsWith('/api/v1/ops/sites/'), async route => {
    const req = route.request();
    if (req.method() === 'GET') return route.continue();
    try {
      if (sent || req.method() !== 'POST' || !exactHttps(origin, req.url(), path))
        throw Error('E_UNEXPECTED_WRITE');
      const body: unknown = req.postDataJSON();
      recordOnce(journal, input, expectedItems, await req.headerValue('idempotency-key'), body);
      sent = true;
    } catch {
      blocked(Error('E_CHECK_ORIGINAL_OUTCOME'));
      return route.abort('blockedbyclient');
    }
    return route.continue();
  });
  const [response] = await Promise.all([
    Promise.race([rejected, page.waitForResponse(r => r.request().method() === 'POST' && exactHttps(origin,r.url(),path))]),
    confirmation.click(),
  ]);
  expect(sent).toBe(true);
  expect(response.status()).toBe(201);
  expect(await response.headerValue('etag')).toBe('"1"');
  expect(await response.headerValue('cache-control')).toBe('no-store');
  const created = await response.json() as AssignmentResult;
  expect(created.assignment).toMatchObject({ siteId: input.siteId, courierId: input.courier, state: 'ASSIGNED', version: 1 });
  expect(created.assignment.items).toEqual(expectedItems);
  expect(created.receipt).toMatchObject({ operation: 'CREATE', committedVersion: 1, assignmentId: created.assignment.id, replayed: false });
  if (created.receipt.operationKey !== await response.request().headerValue('idempotency-key'))
    throw Error('E_RECEIPT_MISMATCH');
  await expect(page.getByText('Đã lưu phân công phiên bản 1. Người giữ kiện không thay đổi.', { exact: true })).toBeVisible();
  await page.reload();
  const reloadedStation = page.getByLabel('Station', { exact: true });
  await expect(reloadedStation.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  const list = page.waitForResponse(r => exactHttps(origin,r.url(),path + '?limit=25') && r.request().method() === 'GET');
  if (await reloadedStation.inputValue() === input.siteCode) await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  else await reloadedStation.selectOption(input.siteCode);
  expect((await list).status()).toBe(200);
  const readBack = page.waitForResponse(r =>
    exactHttps(origin,r.url(),path + '/' + created.assignment.id) && r.request().method() === 'GET');
  await page.getByRole('button', { name: 'Xem ' + created.assignment.id.slice(-8), exact: true }).click();
  const detail = await readBack;
  expect(detail.status()).toBe(200);
  expect(await detail.headerValue('cache-control')).toBe('no-store');
  const load = await detail.json() as AssignmentLoad;
  expect(load.assignment).toEqual(created.assignment);
  expect(load.labels).toEqual(loadLabels);
  await expect(page.getByRole('heading', { name: 'Toàn bộ 2 kiện · phiên bản 1', exact: true })).toBeVisible();
  expect(writes).toEqual([path]);
  writeFileSync(resultPath,
    JSON.stringify({ assignmentId: created.assignment.id, operationKey: created.receipt.operationKey }), { flag: 'wx' });
});
