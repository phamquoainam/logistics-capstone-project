import { test, expect } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';

/** One real Personal Pickup booking; exact output is private and reused by owning proof checks. */
test('Personal Pickup books exactly two parcels with original schedule and reloads the same receipt', async ({ page }) => {
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY;
  if (!directory) throw new Error('OWNED_PICKUP_DIRECTORY_REQUIRED');
  let bookingPosts = 0;
  page.on('request', request => {
    if (request.method() === 'POST' && new URL(request.url()).pathname.endsWith('/bookings')) bookingPosts++;
  });
  await page.goto('/login');
  await page.getByLabel('Email đã xác minh').fill('customer@example.invalid');
  await page.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password');
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await expect(page).toHaveURL(/\/personal/);
  await page.goto('/personal/lookup?view=estimate');
  await page.getByLabel('Nơi gửi', { exact: true }).selectOption('SIM-A1');
  await page.getByLabel('Nơi nhận', { exact: true }).selectOption('SIM-A2');
  await page.getByLabel('Khối lượng kiện 1', { exact: true }).fill('501');
  for (const field of ['Dài', 'Rộng', 'Cao']) await page.getByLabel(field + ' kiện 1', { exact: true }).fill('10');
  await page.getByRole('button', { name: 'Thêm kiện', exact: true }).click();
  await page.getByLabel('Khối lượng kiện 2', { exact: true }).fill('500');
  for (const field of ['Dài', 'Rộng', 'Cao']) await page.getByLabel(field + ' kiện 2', { exact: true }).fill('10');
  await page.getByRole('button', { name: 'Tính cước tham khảo', exact: true }).click();
  await expect(page.locator('.st-estimate-total')).toContainText('53.000');
  await page.getByRole('button', { name: 'Dùng thông tin này tạo vận đơn' }).click();
  for (const prefix of ['sender', 'recipient']) for (const [field, value] of [
    ['name', 'Synthetic ' + prefix], ['phone', '0901234567'], ['administrativeArea', 'Synthetic area'],
    ['locality', 'Synthetic locality'], ['addressLine', 'Synthetic Pickup location'],
  ]) await page.locator('#' + prefix + '-' + field).fill(value);
  for (let i = 0; i < 2; i++) await page.locator('#parcel-description-' + i).fill('Synthetic Pickup parcel ' + (i + 1));
  await page.getByRole('button', { name: 'Tiếp tục báo giá →', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Xác nhận thông tin & báo giá', exact: true })).toBeVisible();
  await page.locator('#pilot-origin').selectOption('SIM-A1');
  await page.locator('#pilot-destination').selectOption('SIM-A2');
  await page.getByLabel('Cách gửi hàng', { exact: true }).selectOption('pickup');
  await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  await expect(page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true })).toBeDisabled();
  const schedule = page.getByLabel('Khung giờ lấy hàng', { exact: true });
  await expect(schedule.locator('option')).toHaveCount(3);
  await schedule.selectOption({ index: 1 });
  const selected = await schedule.inputValue();
  expect(selected).toMatch(/^[a-f0-9-]{36}$/);
  await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
  await expect(page.locator('.pb-total')).toContainText('53.000');
  await expect(page.locator('.pb-policy-summary')).toContainText('Lấy hàng theo lịch');
  const bookedResponse = page.waitForResponse(response => response.request().method() === 'POST'
    && new URL(response.url()).pathname.endsWith('/bookings'));
  await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click();
  const response = await bookedResponse;
  expect([200, 201]).toContain(response.status());
  expect(response.headers()['cache-control']).toContain('no-store');
  await expect(page.getByRole('heading', { name: 'Chi tiết vận đơn', exact: true })).toBeVisible();
  const shipment = new URL(page.url()).pathname.split('/').at(-1)!;
  await page.getByRole('tab', { name: 'Kiện hàng', exact: true }).click();
  await expect(page.getByRole('tabpanel').locator('code.sl-code')).toHaveCount(2);
  const parcels = await page.getByRole('tabpanel').locator('code.sl-code').allTextContents();
  await page.getByRole('button', { name: 'Tải / In nhãn', exact: true }).click();
  const downloaded = page.waitForEvent('download');
  await page.getByRole('link', { name: 'Lưu PDF', exact: true }).click();
  await (await downloaded).saveAs(directory + '/pickup-booking-labels.pdf');
  expect(readFileSync(directory + '/pickup-booking-labels.pdf').subarray(0, 5).toString()).toBe('%PDF-');
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Chi tiết vận đơn', exact: true })).toBeVisible();
  expect(new URL(page.url()).pathname).toBe('/personal/shipments/' + shipment);
  await page.getByRole('tab', { name: 'Lấy hàng & Giao hàng', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Quản lý lịch lấy hàng', exact: true })).toContainText('Khung giờ hiện tại');
  expect(bookingPosts).toBe(1);
  writeFileSync(directory + '/pickup-booking-trace.json', JSON.stringify({ shipmentId: shipment, slotId: selected, parcelCodes: parcels, bookingPosts }), { flag: 'wx', mode: 0o600 });
});
