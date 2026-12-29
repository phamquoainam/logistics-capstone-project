import { test, expect } from '@playwright/test';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';

const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY;
if (!directory) throw new Error('OWNED_PICKUP_DIRECTORY_REQUIRED');
const input = directory + '/pickup-consent-input.json';
const recovery = existsSync(input);
const dispatchInput = directory + '/pickup-dispatch-input.json';
if (existsSync(dispatchInput)) test('Dispatcher confirms and assigns the rescheduled pickup once', async ({ page }) => {
  const { station, consent, courier } = JSON.parse(readFileSync(dispatchInput, 'utf8'));
  const password = process.env.S003_PICKUP_DISPATCH_PASSWORD;
  if (!password || recovery) throw new Error('OWNED_DISPATCHER_REQUIRED');
  await page.goto('/ops/login');
  await page.locator('#staff-email').fill('road-counter@example.invalid');
  await page.locator('#staff-password').fill(password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  const logout = page.getByRole('button', { name: 'Đăng xuất', exact: true });
  await expect(logout).toBeVisible();
  const endpoint = '/api/v1/ops/sites/' + station + '/pickup-recoveries';
  let writes = 0;
  const assignments = '/api/v1/ops/sites/' + station + '/pickup-requests/' + consent.requestId + '/assignments';
  page.on('request', r => {
    if (r.method() === 'POST' && /\/pickup-(recoveries|requests)\//.test(new URL(r.url()).pathname)) writes++;
  });
  try {
    await page.goto('/ops/pickup-requests');
    const panel = page.getByRole('region', { name: 'Đổi lịch sau lần lấy hàng không thành công' });
    const load = panel.getByRole('button', { name: 'Xem đề xuất đổi lịch tại trạm' });
    await page.getByLabel('Trạm lấy hàng').selectOption(station);
    await load.click();
    const row = panel.getByRole('row').filter({ hasText: consent.requestId });
    const result = page.waitForResponse(r => r.request().method() === 'POST'
      && new URL(r.url()).pathname === endpoint + '/' + consent.consentId);
    await row.getByRole('button', { name: 'Xác nhận đổi lịch', exact: true }).click();
    const receipt = await result;
    expect(receipt.status()).toBe(200);
    expect(receipt.headers()['cache-control']).toContain('no-store');
    expect(await receipt.json()).toMatchObject({ requestId: consent.requestId, consentId: consent.consentId, requestVersion: 2 });
    await expect(panel).toContainText('Đã đổi lịch');
    await page.reload();
    await page.getByLabel('Trạm lấy hàng').selectOption(station);
    await load.click();
    await expect(panel).toContainText('Không có đề xuất còn hiệu lực');
    expect(writes).toBe(1);
    await page.getByRole('button', { name: 'Phân công yêu cầu ' + consent.requestId, exact: true }).click();
    const choice = page.getByRole('radio');
    await expect(choice).toHaveAccessibleName(new RegExp(courier));
    await choice.check();
    const assigned = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === assignments);
    await page.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click();
    const response = await assigned;
    expect(response.status()).toBe(200);
    expect(response.headers()['cache-control']).toContain('no-store');
    const assignment = await response.json();
    expect(assignment).toMatchObject({ requestId: consent.requestId, requestVersion: 3, stationId: station,
      courierId: courier, parcelCount: 2, assignmentVersion: 1 });
    await expect(page.getByRole('heading', { name: 'Đã phân công lấy hàng' })).toBeVisible();
    await expect(page.getByText(assignment.assignmentId, { exact: true })).toBeVisible();
    await page.reload();
    await expect(page.getByLabel('Trạm lấy hàng')).toHaveValue(station);
    await expect(page.getByText('Không có yêu cầu chờ phân công theo bộ lọc này.')).toBeVisible();
    expect(writes).toBe(2);
    writeFileSync(directory + '/pickup-confirm-key.txt', receipt.request().headers()['idempotency-key'], { flag: 'wx', mode: 0o600 });
  } finally {
    const ended = page.waitForResponse(r => new URL(r.url()).pathname.endsWith('/ops-auth/logout'));
    await logout.click();
    expect((await ended).status()).toBe(204);
  }
});
else test(recovery ? 'Personal Pickup proposes a replacement after an unsuccessful collection without changing the active slot'
  : 'Personal Pickup books exactly two parcels with original schedule and reloads the same receipt', async ({ page }) => {
  let bookingPosts = 0, reschedulePosts = 0;
  page.on('request', request => {
    if (request.method() === 'POST' && new URL(request.url()).pathname.endsWith('/bookings')) bookingPosts++;
    if (request.method() === 'POST' && new URL(request.url()).pathname.endsWith('/pickup/reschedule')) reschedulePosts++;
  });
  await page.goto('/login');
  await page.getByLabel('Email đã xác minh').fill('customer@example.invalid');
  await page.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password');
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await expect(page).toHaveURL(/\/personal/);
  if (recovery) {
    const { shipmentId, slotId } = JSON.parse(readFileSync(input, 'utf8'));
    let consents = 0;
    const endpoint = '/api/v1/customer/shipments/' + shipmentId + '/pickup/consent';
    page.on('request', r => { if (r.method() === 'POST' && new URL(r.url()).pathname === endpoint) consents++; });
    await page.goto('/personal/shipments/' + shipmentId + '?tab=handover');
    const panel = page.getByRole('region', { name: 'Quản lý lịch lấy hàng' });
    await expect(panel).toContainText('Lượt lấy hàng chưa thành công');
    const original = await panel.locator('strong').innerText();
    await panel.getByRole('button', { name: 'Đề xuất giờ lấy hàng' }).click();
    const submit = panel.getByRole('button', { name: 'Đồng ý giờ mới và gửi đề xuất' });
    await expect(submit).toBeDisabled();
    await panel.getByLabel('Khung giờ lấy hàng').selectOption(slotId);
    const pending = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === endpoint);
    await submit.click();
    const receipt = await pending;
    expect(receipt.request().headers()['if-match']).toBe('"v2"');
    expect(receipt.request().postDataJSON()).toEqual({ slotId, slotVersion: 1 });
    expect(receipt.status()).toBe(200);
    expect(receipt.headers()['cache-control']).toContain('no-store');
    expect(await receipt.json()).toMatchObject({ operation: 'CONSENT', version: 2 });
    await expect(panel.getByRole('status').filter({ hasText: 'Lịch chưa thay đổi' })).toBeVisible();
    await expect(panel).toContainText('Đang chờ điều phối xác nhận');
    await page.reload();
    await expect(panel).toContainText('Đang chờ điều phối xác nhận');
    await expect(panel.locator('strong')).toHaveText(original);
    await expect(panel.getByRole('button', { name: /Đổi lịch lấy hàng|Hủy lịch lấy hàng/ })).toHaveCount(0);
    expect({ bookingPosts, reschedulePosts, consents }).toEqual({ bookingPosts: 0, reschedulePosts: 0, consents: 1 });
    return;
  }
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
  await page.getByRole('radio', { name: 'Lấy tại địa chỉ người gửi', exact: true }).check();
  await page.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check();
  await expect(page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true })).toBeDisabled();
  const schedule = page.getByLabel('Khung giờ lấy hàng', { exact: true });
  await expect(schedule.locator('option')).toHaveText([
    'Chọn ngày và giờ', /08:00.*10:00.*Asia\/Ho_Chi_Minh/, /10:00.*12:00.*Asia\/Ho_Chi_Minh/,
    /13:00.*15:00.*Asia\/Ho_Chi_Minh/, /15:00.*17:00.*Asia\/Ho_Chi_Minh/,
  ]);
  const replacement = schedule.locator('option').last();
  const nextSlotId = (await replacement.getAttribute('value'))!;
  const nextLabel = await replacement.innerText();
  const firstSlot = page.getByRole('group', { name: 'Chọn nhanh giờ lấy hàng' }).getByRole('button', { name: /08:00.*10:00/ });
  await firstSlot.click();
  await expect(firstSlot).toHaveAttribute('aria-pressed', 'true');
  await expect(schedule).toHaveValue((await schedule.locator('option').nth(1).getAttribute('value'))!);
  const selected = await schedule.inputValue();
  expect(selected).toMatch(/^[a-f0-9-]{36}$/);
  await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();
  await expect(page.locator('.pb-total')).toContainText('53.000');
  await expect(page.locator('.pb-policy-summary')).toContainText('Lấy hàng theo lịch');
  const bookedResponse = page.waitForResponse(response => response.request().method() === 'POST'
    && new URL(response.url()).pathname.endsWith('/bookings'));
  await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click();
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
  const panel = page.getByRole('region', { name: 'Quản lý lịch lấy hàng', exact: true });
  await expect(panel).toContainText('Khung giờ hiện tại');
  await expect(panel.locator('strong')).toHaveText(/08:00.*10:00.*Asia\/Ho_Chi_Minh/);
  await panel.getByRole('button', { name: 'Đổi lịch lấy hàng' }).click();
  const confirm = panel.getByRole('button', { name: 'Xác nhận đổi lịch' });
  await expect(confirm).toBeDisabled();
  await panel.getByLabel('Khung giờ lấy hàng').selectOption(nextSlotId);
  expect(reschedulePosts).toBe(0);
  const changed = page.waitForResponse(r => r.request().method() === 'POST'
    && new URL(r.url()).pathname === '/api/v1/customer/shipments/' + shipment + '/pickup/reschedule');
  await confirm.click();
  const receipt = await changed;
  expect(receipt.request().headers()['if-match']).toBe('"v1"');
  expect(receipt.request().postDataJSON()).toEqual({ slotId: nextSlotId, slotVersion: 1 });
  expect(receipt.status()).toBe(200);
  expect(receipt.headers()['cache-control']).toContain('no-store');
  expect(await receipt.json()).toMatchObject({ operation: 'RESCHEDULE', version: 2 });
  await expect(panel).toContainText('Đã đổi lịch lấy hàng.');
  await page.reload();
  await expect(panel.locator('strong')).toHaveText(nextLabel);
  expect(reschedulePosts).toBe(1);
  expect(bookingPosts).toBe(1);
  writeFileSync(directory + '/pickup-booking-trace.json', JSON.stringify({ shipmentId: shipment, slotId: selected, nextSlotId, parcelCodes: parcels, bookingPosts }), { flag: 'wx', mode: 0o600 });
});
