import { expect, test } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { DeliveryAssignment } from '../src/customer/delivery-assignments';

type ExpectedParcel = {
  barcode: string;
  parcelId: string;
  shipmentId: string;
  custodyVersion: number;
};

test('Dispatcher creates the assignment for the exact two eligible parcels', async ({ page }) => {
  const dir = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: {
    email: string;
    password: string;
    siteId: string;
    siteCode: string;
    courierId: string;
    parcels: ExpectedParcel[];
  } = JSON.parse(readFileSync(resolve(dir, 'onward-assignment-create-private.json'), 'utf8'));
  const base = `/api/v1/ops/sites/${input.siteId}/delivery-assignments`;
  const stage = (phase: string, status?: number) => writeFileSync(resolve(dir, 'onward-assignment-stage-safe.json'),
    JSON.stringify({ phase, status }));
  const writes: string[] = [];
  page.on('request', request => {
    const path = new URL(request.url()).pathname;
    if (path.startsWith('/api/v1/ops/') && request.method() !== 'GET') writes.push(path);
  });

  expect(input.parcels).toHaveLength(2);
  expect(new Set(input.parcels.map(parcel => parcel.parcelId)).size).toBe(2);
  stage('AUTH');
  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  stage('SITE');
  const site = page.getByLabel('Station', { exact: true });
  await expect(site.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  if (await site.inputValue() !== input.siteCode) await site.selectOption(input.siteCode);
  await page.getByRole('button', { name: 'Phân công mới', exact: true }).click();

  stage('PARCEL_SELECTION');
  const pool = page.getByRole('table', { name: 'Kiện tại Station', exact: true });
  const submit = page.getByRole('button', { name: 'Xác nhận phân công', exact: true });
  await expect(submit).toBeDisabled();
  for (const parcel of input.parcels) {
    const checkbox = pool.getByRole('checkbox', { name: `Chọn ${parcel.barcode}`, exact: true });
    await expect(checkbox).toBeEnabled();
    await checkbox.check();
  }
  await expect(pool.getByRole('checkbox', { checked: true })).toHaveCount(2);
  stage('COURIER_SELECTION');
  const courier = page.getByLabel('Courier đủ quyền', { exact: true });
  await expect(courier.locator(`option[value="${input.courierId}"]`)).toHaveCount(1);
  await courier.selectOption(input.courierId);
  await expect(submit).toBeDisabled();
  await page.getByRole('checkbox', { name: 'Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.' }).check();

  stage('CREATE_REQUEST');
  const completion = page.waitForResponse(response =>
    response.request().method() === 'POST' && new URL(response.url()).pathname === base);
  await submit.click();
  const response = await completion;
  stage('CREATE_RESPONSE', response.status());
  expect(response.status()).toBe(201);
  expect(await response.headerValue('etag')).toBe('"1"');
  const payload = response.request().postDataJSON() as { courierId: string; items: Omit<ExpectedParcel, 'barcode'>[] };
  expect(payload.courierId).toBe(input.courierId);
  expect(payload.items).toHaveLength(2);
  for (const { parcelId, shipmentId, custodyVersion } of input.parcels) {
    expect(payload.items).toContainEqual({ parcelId, shipmentId, custodyVersion });
  }
  const key = await response.request().headerValue('idempotency-key');
  expect(key).toMatch(/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i);
  stage('ASSIGNMENT_AND_RECEIPT');
  const result = await response.json() as {
    assignment: DeliveryAssignment;
    receipt: { assignmentId: string; operationKey: string; operation: string; committedVersion: number; replayed: boolean };
  };
  expect(result.assignment).toMatchObject({ siteId: input.siteId, version: 1, courierId: input.courierId, state: 'ASSIGNED' });
  expect(result.assignment.items).toHaveLength(2);
  for (const { parcelId, shipmentId, custodyVersion } of input.parcels) {
    expect(result.assignment.items).toContainEqual({ binding: { parcelId, shipmentId }, custodyVersion });
  }
  expect(result.receipt).toMatchObject({ assignmentId: result.assignment.id, operationKey: key,
    operation: 'CREATE', committedVersion: 1, replayed: false });
  stage('CONFIRMATION');
  await expect(page.getByRole('status').filter({ hasText: 'Đã lưu phân công phiên bản 1' })).toContainText('Người giữ kiện không thay đổi.');
  expect(writes).toEqual([base]);
  writeFileSync(resolve(dir, 'onward-assignment-created-private.json'),
    JSON.stringify({ assignmentId: result.assignment.id, operationKey: key }), { flag: 'wx' });
  stage('PASS');
});
