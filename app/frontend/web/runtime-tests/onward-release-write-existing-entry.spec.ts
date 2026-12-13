import { expect, test } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { ReleaseResult, ReleaseWorkspace } from '../src/customer/station-delivery-release';

test('Station scans the exact load and commits release after Courier confirmation', async ({ page }) => {
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: { email: string; password: string; siteId: string; siteCode: string; assignment: string;
    version: number; courier: string; labels: { parcelId: string; shipmentId: string; barcode: string }[] } =
    JSON.parse(readFileSync(resolve(directory, 'onward-release-write-private.json'), 'utf8'));
  const { assignment, version, siteId, courier, labels } = input;
  expect(labels).toHaveLength(2);
  const expected = labels.map(label => label.parcelId).sort();
  const release = `/api/v1/ops/sites/${siteId}/delivery-assignments/${assignment}/release`;
  const writes: string[] = [];
  page.on('request', request => {
    const path = new URL(request.url()).pathname;
    if (path.startsWith('/api/v1/ops/sites/') && request.method() !== 'GET') writes.push(path);
  });
  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  const site = page.getByLabel('Station', { exact: true });
  await expect(site.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  if (await site.inputValue() !== input.siteCode) await site.selectOption(input.siteCode);
  else await page.getByRole('button', { name: 'Tải lại', exact: true }).click();

  async function openRelease(): Promise<ReleaseWorkspace> {
    await page.getByRole('button', { name: 'Xem ' + assignment.slice(-8), exact: true }).click();
    const state = page.waitForResponse(r => new URL(r.url()).pathname === release && r.request().method() === 'GET');
    await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
    const response = await state;
    expect(response.status()).toBe(200);
    expect(await response.headerValue('etag')).toBe(`"${version}"`);
    return await response.json() as ReleaseWorkspace;
  }

  const pending = await openRelease();
  expect(pending).toMatchObject({ load: { reference: { assignmentId: assignment, assignmentVersion: version }, siteId, courierId: courier },
    scans: { parcelIds: [] }, courierConfirmed: true, opsConfirmed: false, completed: null, canConfirm: false });
  expect(pending.load.items.map(item => item.binding.parcelId).sort()).toEqual(expected);
  expect(pending.load.items.map(item => item.binding.shipmentId).sort()).toEqual(labels.map(label => label.shipmentId).sort());
  const commit = page.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải', exact: true });
  const barcode = page.getByLabel('Quét hoặc nhập mã kiện', { exact: true });
  const checked = page.getByRole('checkbox', { name: 'Tôi đã đối chiếu toàn bộ tải hàng với Courier và danh sách kiện.', exact: true });
  const scan = page.getByRole('button', { name: 'Ghi nhận kiện', exact: true });
  await expect(commit).toBeDisabled();
  await barcode.fill('WRONG-LABEL');
  await scan.click();
  await expect(page.getByRole('alert')).toContainText('Mã kiện không thuộc tải này');
  expect(writes).toEqual([]);
  await expect(barcode).toHaveValue('WRONG-LABEL');
  await barcode.clear();
  await barcode.focus();

  for (const [index, label] of labels.entries()) {
    const recorded = page.waitForResponse(r => new URL(r.url()).pathname === release + '/scans' && r.request().method() === 'POST');
    await page.keyboard.type(label.barcode);
    await page.keyboard.press('Enter');
    const response = await recorded;
    expect(response.status()).toBe(200);
    const result = await response.json() as ReleaseResult;
    expect(result.receipt).toMatchObject({ assignmentId: assignment, assignmentVersion: version, operation: 'SCAN', replayed: false });
    expect(result.workspace.scans.parcelIds).toEqual(labels.slice(0, index + 1).map(item => item.parcelId).sort());
    expect(result.workspace.completed).toBeNull();
    expect(result.workspace.canConfirm).toBe(index === labels.length - 1);
    await expect(page.getByText(`${index + 1}/2 kiện đã quét bởi phiên Operations hiện tại.`, { exact: true })).toBeVisible();
    await expect(barcode).toBeFocused();
    await expect(commit).toBeDisabled();
  }

  await checked.check();
  await expect(commit).toBeEnabled();
  await barcode.fill('WRONG-AFTER-CHECK');
  await expect(checked).not.toBeChecked();
  await expect(commit).toBeDisabled();
  await barcode.press('Enter');
  await expect(barcode).toHaveAccessibleDescription(/Mã kiện không thuộc tải này/);
  await expect(checked).toBeDisabled();
  await expect(commit).toBeDisabled();
  expect(writes).toEqual([release + '/scans', release + '/scans']);
  await barcode.clear();
  await expect(page.getByRole('alert')).toHaveCount(0);
  await expect(commit).toBeDisabled();
  await checked.check();
  const loseConfirmation = process.env.S003_TEST_LOST_RELEASE_RESPONSE === 'true';
  if (loseConfirmation) {
    // Only suppress delivery of the first real committed reply to this page.
    // The unmodified request, response, idempotency key and DB remain observable.
    await page.evaluate(path => {
      const send = window.fetch;
      window.fetch = async (...args) => {
        const response = await send.apply(window, args);
        if (args[1]?.method === 'POST' && response.status === 200 && response.url === location.origin + path) {
          window.fetch = send;
          await response.arrayBuffer();
          throw new TypeError('Lost confirmation response');
        }
        return response;
      };
    }, release + '/confirm');
  }
  const committed = page.waitForResponse(r => new URL(r.url()).pathname === release + '/confirm' && r.request().method() === 'POST');
  await commit.click();
  const response = await committed;
  expect(response.status()).toBe(200);
  expect(await response.headerValue('etag')).toBe(`"${version}"`);
  const result = await response.json() as ReleaseResult;
  expect(result.receipt).toMatchObject({ assignmentId: assignment, assignmentVersion: version, operation: 'CONFIRM', replayed: false });
  expect(await response.request().headerValue('idempotency-key')).toBe(result.receipt.operationId);
  expect(result.workspace).toMatchObject({ courierConfirmed: true, opsConfirmed: true, scans: { parcelIds: expected }, canConfirm: false });
  expect(result.workspace.completed?.movementId).toMatch(/^[a-f0-9-]{36}$/);
  const expectedWrites = [release + '/scans', release + '/scans', release + '/confirm'];
  if (loseConfirmation) {
    const retry = page.getByRole('button', { name: 'Thử lại yêu cầu bàn giao', exact: true });
    await expect(retry).toHaveAccessibleDescription(/xác nhận bàn giao toàn bộ tải/);
    await expect(page.getByText(/Đã ghi nhận yêu cầu quét kiện/)).toHaveCount(0);
    expect(writes).toEqual(expectedWrites);
    const replay = page.waitForResponse(r => new URL(r.url()).pathname === release + '/confirm' && r.request().method() === 'POST');
    await retry.click();
    const recovered = await replay;
    expect(recovered.status()).toBe(200);
    expect(await recovered.request().headerValue('idempotency-key')).toBe(result.receipt.operationId);
    expect(await recovered.request().headerValue('if-match')).toBe(`"${version}"`);
    expect(recovered.request().postDataJSON()).toEqual(response.request().postDataJSON());
    const previous = await recovered.json() as ReleaseResult;
    expect(previous.receipt).toEqual({ ...result.receipt, replayed: true });
    expect(previous.workspace.completed).toEqual(result.workspace.completed);
    await expect(page.getByText(/đã khôi phục kết quả cũ/)).toBeVisible();
    expectedWrites.push(release + '/confirm');
    writeFileSync(resolve(directory, 'release-retry-safe.json'), JSON.stringify({
      committed: response.status(), retry: recovered.status(), replayed: previous.receipt.replayed,
      sameOperation: true, sameMovement: true,
    }), { flag: 'wx' });
  }
  await expect(page.getByRole('table', { name: 'Kiện đã bàn giao (2)', exact: true })
    .getByRole('cell', { name: 'Đã bàn giao', exact: true })).toHaveCount(2);
  await page.getByRole('button', { name: 'Trở về phân công', exact: true }).click();
  const reloaded = await openRelease();
  expect(reloaded.completed).toEqual(result.workspace.completed);
  expect(writes).toEqual(expectedWrites);

  writeFileSync(resolve(directory, 'onward-release-write-result.json'),
    JSON.stringify({ assignmentId: assignment, operationKey: result.receipt.operationId, movementId: result.workspace.completed?.movementId }), { flag: 'wx' });
});
