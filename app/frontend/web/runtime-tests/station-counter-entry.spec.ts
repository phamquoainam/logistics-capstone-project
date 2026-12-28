import { expect, test } from '@playwright/test';
import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

test('Station counter recovers one paid walk-in and accepts both printed parcels', async ({ page }) => {
  const { J3_PASSWORD: password, J3_STATION: station, J3_TRANSACTION: transaction,
    S003_BROWSER_PRIVATE_DIRECTORY: directory } = process.env;
  if (!password || !station || !transaction || !directory) throw new Error('OWNED_COUNTER_CONTEXT_REQUIRED');
  const base = '/api/v1/ops/sites/' + station + '/counter/' + transaction + '/';
  const click = (name: string) => page.getByRole('button', { name, exact: true }).click();
  async function submit(name: string, action: string) {
    const [response] = await Promise.all([page.waitForResponse(base + action), click(name)]);
    expect(response.request().method()).toBe('POST');
    expect(response.status()).toBe(200);
    return response;
  }

  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill('operations@example.invalid');
  await page.getByLabel('Mật khẩu', { exact: true }).fill(password);
  await click('Đăng nhập');
  await page.getByRole('link', { name: 'Gửi hàng tại quầy' }).click();
  await page.getByLabel('Trạm nhận').selectOption(station);
  await page.getByLabel('Mã phiếu tại quầy').fill(transaction);
  await page.getByLabel(/Tôi đã kiểm tra/).check();
  await page.getByLabel(/Người gửi đã đồng ý/).check();
  await submit('Xác nhận thông tin', 'revision');
  const quote = await (await submit('Lấy báo giá', 'quote')).json();
  expect(quote.parcels).toBe(2);
  expect(quote.amountVnd).toBeGreaterThan(0);
  const booking = await (await submit('Lập đơn với giá này', 'booking')).json();
  expect(booking.amountVnd).toBe(quote.amountVnd);
  await expect(page.getByText(booking.shipment, { exact: true })).toBeVisible();

  // Send exactly once to the live server. Lose only the browser response after commit.
  let payments = 0, originalKey = '', receipt = '';
  await page.route(base + 'payment', async route => {
    if (++payments === 1) {
      originalKey = route.request().headers()['idempotency-key'];
      const paid = await route.fetch({ maxRetries: 0, maxRedirects: 0 });
      expect(paid.status()).toBe(200);
      const result = await paid.json();
      expect(result.receivedVnd).toBe(quote.amountVnd);
      receipt = result.receipt;
    }
    await route.abort();
  });
  await page.getByLabel('Tiền mặt đã nhận').fill(String(quote.amountVnd));
  await click('Xác nhận đã thu đủ');
  await expect(page.getByRole('alert')).toContainText('Không thu cước lần nữa');
  await expect(page.getByRole('button', { name: 'Xác nhận đã thu đủ' })).toBeDisabled();
  const recovery = await submit('Tra chứng từ gốc', 'receipt');
  expect(originalKey).toBeTruthy();
  expect(recovery.request().headers()['idempotency-key'] === originalKey).toBe(true);
  expect(recovery.request().headers()['x-counter-operation']).toBe('payment');
  expect(await recovery.json()).toEqual({ receipt, receivedVnd: quote.amountVnd });
  await expect(page.getByText(receipt, { exact: true })).toBeVisible();

  const pdf = await submit('Tải / In nhãn', 'labels');
  expect(pdf.headers()['cache-control']).toContain('no-store');
  expect(pdf.headers()['content-type']).toContain('application/pdf');
  const labels = join(directory, 'labels.pdf'), decoded = join(directory, 'codes.json');
  writeFileSync(labels + '.part', await pdf.body(), { flag: 'wx' });
  renameSync(labels + '.part', labels);
  await expect.poll(() => existsSync(decoded)).toBe(true);
  const codes: string[] = JSON.parse(readFileSync(decoded, 'utf8'));
  expect(codes).toHaveLength(2);
  expect(new Set(codes).size).toBe(2);
  for (const [i, code] of codes.entries()) {
    await page.getByLabel('Mã kiện').fill(code);
    await submit('Ghi nhận mã', 'scans');
    await expect(page.getByText('Đã quét ' + (i + 1) + ' / 2 kiện.')).toBeVisible();
  }
  await page.getByLabel(/Tôi đã đối chiếu đủ kiện/).check();
  const accepted = await (await submit('Nhận đủ 2 kiện', 'acceptance')).json();
  expect(accepted.parcels).toBe(2);
  await expect(page.getByRole('heading', { name: 'Đã nhận 2 kiện tại trạm' })).toBeVisible();
  await expect(page.getByText(accepted.receipt, { exact: true })).toBeVisible();
  expect(payments).toBe(1);
  await click('Đăng xuất');
  await expect(page.getByRole('heading', { name: 'Đăng nhập Operations', exact: true })).toBeVisible();
});
