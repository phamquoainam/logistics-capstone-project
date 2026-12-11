import { expect, test, type Response } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { ReleaseResult, ReleaseWorkspace } from '../src/customer/station-delivery-release';

type Label = { barcode: string; parcelId: string; shipmentId: string };

test('Station scans both assigned parcels and confirms the load after Courier confirmation', async ({ page }) => {
  const dir = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: {
    email: string;
    password: string;
    siteId: string;
    siteCode: string;
    assignmentId: string;
    assignmentVersion: number;
    courierId: string;
    labels: Label[];
  } = JSON.parse(readFileSync(resolve(dir, 'onward-release-confirm-private.json'), 'utf8'));
  const releasePath = `/api/v1/ops/sites/${input.siteId}/delivery-assignments/${input.assignmentId}/release`;
  const expectedVersion = `"${input.assignmentVersion}"`;
  const expectedParcels = input.labels.map(label => label.parcelId).sort();
  const senderWrites: string[] = [];
  const stage = (phase: string, status?: number) => writeFileSync(resolve(dir, 'onward-release-stage-safe.json'),
    JSON.stringify({ phase, status }));
  page.on('request', request => {
    const path = new URL(request.url()).pathname;
    if (path.startsWith('/api/v1/ops/') && request.method() !== 'GET') senderWrites.push(path);
  });
  const awaitRelease = (path: string, method: 'GET' | 'POST') => page.waitForResponse(response =>
    new URL(response.url()).pathname === path && response.request().method() === method);
  async function readResult(response: Response, operation: 'SCAN' | 'CONFIRM') {
    stage(operation + '_RESPONSE', response.status());
    expect(response.status()).toBe(200);
    expect(await response.headerValue('etag')).toBe(expectedVersion);
    expect(await response.request().headerValue('if-match')).toBe(expectedVersion);
    const key = await response.request().headerValue('idempotency-key');
    expect(key).toMatch(/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i);
    const result = await response.json() as ReleaseResult;
    expect(result.receipt).toMatchObject({ operationId: key, assignmentId: input.assignmentId,
      assignmentVersion: input.assignmentVersion, operation, replayed: false });
    return result;
  }

  expect(expectedParcels).toHaveLength(2);
  expect(new Set(expectedParcels).size).toBe(2);
  stage('AUTH');
  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  const station = page.getByLabel('Station', { exact: true });
  await expect(station.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  if (await station.inputValue() !== input.siteCode) await station.selectOption(input.siteCode);
  await page.getByRole('button', { name: `Xem ${input.assignmentId.slice(-8)}`, exact: true }).click();
  const opened = awaitRelease(releasePath, 'GET');
  await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
  const initial = await opened;
  expect(initial.status()).toBe(200);
  const workspace = await initial.json() as ReleaseWorkspace;
  expect(workspace.load).toMatchObject({ reference: { assignmentId: input.assignmentId,
    assignmentVersion: input.assignmentVersion }, siteId: input.siteId, courierId: input.courierId });
  expect(workspace.load.items.map(item => item.binding.parcelId).sort()).toEqual(expectedParcels);
  expect(workspace).toMatchObject({ side: 'OPS', scans: { parcelIds: [] }, courierConfirmed: true,
    opsConfirmed: false, completed: null, canConfirm: false });

  const barcode = page.getByLabel('Quét hoặc nhập mã kiện', { exact: true });
  const capture = page.getByRole('button', { name: 'Ghi nhận kiện', exact: true });
  const confirm = page.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải', exact: true });
  await expect(confirm).toBeDisabled();
  stage('SCANS');
  const scanned: string[] = [];
  for (const label of input.labels) {
    await barcode.fill(label.barcode);
    const request = awaitRelease(releasePath + '/scans', 'POST');
    await capture.click();
    const response = await request;
    expect(response.request().postDataJSON()).toEqual(label);
    const next = await readResult(response, 'SCAN');
    scanned.push(label.parcelId);
    expect(next.workspace).toMatchObject({ scans: { parcelIds: [...scanned].sort() },
      opsConfirmed: false, completed: null, canConfirm: scanned.length === 2 });
    await expect(page.getByText(`${scanned.length}/2 kiện đã quét bởi phiên Operations hiện tại.`, { exact: true })).toBeVisible();
    await expect(confirm).toBeDisabled();
  }
  stage('CONFIRM');
  await page.getByRole('checkbox', { name: 'Tôi đã đối chiếu toàn bộ tải hàng với Courier và danh sách kiện.' }).check();
  const confirmed = awaitRelease(releasePath + '/confirm', 'POST');
  await confirm.click();
  const response = await confirmed;
  expect(response.request().postDataJSON()).toEqual({ loadChecked: true });
  const result = await readResult(response, 'CONFIRM');
  expect(result.workspace).toMatchObject({ courierConfirmed: true, opsConfirmed: true, canConfirm: false });
  const movement = result.workspace.completed;
  expect(movement?.movementId).toMatch(/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i);
  const completed = page.getByRole('table', { name: 'Kiện đã bàn giao (2)', exact: true });
  await expect(completed.getByRole('cell', { name: 'Đã bàn giao', exact: true })).toHaveCount(2);
  expect(senderWrites).toEqual([releasePath + '/scans', releasePath + '/scans', releasePath + '/confirm']);
  writeFileSync(resolve(dir, 'onward-release-confirmed-private.json'), JSON.stringify({
    operationKey: result.receipt.operationId, movementId: movement?.movementId,
  }), { flag: 'wx' });
  stage('PASS');
});
