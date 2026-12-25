import { test, expect, type Page } from '@playwright/test';
import { resolve } from 'node:path';
import { build } from 'vite';
import react from '@vitejs/plugin-react';

const files = new Map<string, { body: string | Buffer; contentType: string }>();
test.beforeAll(async () => {
  const result = await build({ configFile: false, root: process.cwd(), logLevel: 'error', plugins: [react()],
    build: { write: false, minify: false, cssCodeSplit: false, rolldownOptions: {
      input: resolve('ui-unit-tests/support/customer-return-fixture.tsx'), output: { entryFileNames: 'probe.mjs' },
    } } });
  for (const output of Array.isArray(result) ? result : [result]) {
    if (!('output' in output)) throw Error('RETURN_UI_PROBE_REQUIRED');
    for (const file of output.output) files.set(file.fileName, file.type === 'chunk'
      ? { body: file.code, contentType: 'text/javascript' }
      : { body: typeof file.source === 'string' ? file.source : Buffer.from(file.source), contentType: 'text/css' });
  }
});
async function open(page: Page, scenario: string) {
  await page.route('**/__return/**', route => {
    const file = new URL(route.request().url()).pathname.slice('/__return/'.length);
    if (file) return files.has(file) ? route.fulfill(files.get(file)!) : route.abort();
    return route.fulfill({ contentType: 'text/html', body: '<!doctype html><html lang="vi"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">'
      + [...files.keys()].filter(name => name.endsWith('.css')).map(name => '<link rel="stylesheet" href="./' + name + '">').join('')
      + '<body><div id="probe"></div><script type="module" src="./probe.mjs"></script></body></html>' });
  });
  await page.goto('/__return/?case=' + scenario);
}
for (const width of [360, 1280]) test('Return requires preview, explicit confirmation and shows request-only receipt at ' + width, async ({ page }) => {
  await page.setViewportSize({ width, height: 900 }); await open(page, 'valid');
  await expect(page.getByRole('checkbox')).toHaveCount(2);
  await page.getByRole('checkbox').nth(1).uncheck(); await page.getByRole('checkbox').first().uncheck();
  await expect(page.getByRole('button', { name: 'Kiểm tra điều kiện hoàn', exact: true })).toBeDisabled();
  await page.getByRole('checkbox').first().check();
  await page.getByRole('button', { name: 'Kiểm tra điều kiện hoàn', exact: true }).click();
  await expect(page.getByText(/Xác nhận yêu cầu Carrier xem xét hoàn 1 kiện/)).toBeVisible();
  await page.getByRole('button', { name: 'Gửi yêu cầu hoàn hàng', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Đã ghi nhận yêu cầu cho 1 kiện');
  await expect(page.getByRole('status')).toContainText('không phải biên nhận người gửi đã nhận lại hàng');
  await expect(page.getByRole('button')).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});
test('unknown Return outcome retains the original command and only offers receipt lookup', async ({ page }) => {
  await open(page, 'unknown'); await page.getByRole('button', { name: 'Kiểm tra điều kiện hoàn', exact: true }).click();
  await page.getByRole('button', { name: 'Gửi yêu cầu hoàn hàng', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định kết quả');
  await expect(page.getByRole('button', { name: 'Gửi yêu cầu hoàn hàng', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Tra biên nhận yêu cầu hoàn', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Đã ghi nhận yêu cầu cho 2 kiện');
});
test('Return unavailable and read-only states never offer a write; disabled mode renders nothing', async ({ page }) => {
  await open(page, 'unavailable'); await expect(page.getByRole('alert')).toContainText('Chưa xác minh được lịch sử');
  await expect(page.getByRole('button')).toHaveText(['Kiểm tra lại lịch sử yêu cầu']);
  await open(page, 'readonly'); await expect(page.getByText(/Cần quyền quản lý yêu cầu/)).toBeVisible();
  await expect(page.getByRole('button')).toHaveCount(0);
  await open(page, 'disabled'); await expect(page.getByRole('region', { name: 'Yêu cầu hoàn hàng', exact: true })).toHaveCount(0);
});

for (const width of [360, 1280]) test('physical Return requires recipient ACK then independent Station result at ' + width, async ({ page }) => {
  await page.setViewportSize({ width, height: 900 }); await open(page, 'physical');
  const receiving = page.getByRole('region', { name: 'Nhận lại hàng hoàn', exact: true });
  await receiving.getByRole('button', { name: 'Kiểm tra nhận hoàn', exact: true }).click();
  const confirm = receiving.getByRole('button', { name: 'Xác nhận đã nhận lại hàng', exact: true });
  await expect(confirm).toBeDisabled(); await receiving.getByRole('checkbox').check(); await confirm.click();
  await expect(receiving.getByRole('status')).toContainText('Đang chờ nhân viên trạm');
  if (!process.env.CI) await page.screenshot({ path: test.info().outputPath('return-recipient-' + width + '.png'), fullPage: true });
  await expect(receiving.getByRole('button', { name: 'Xác nhận đã nhận lại hàng', exact: true })).toHaveCount(0);
  await receiving.getByRole('button', { name: 'Cập nhật biên nhận nhận hoàn', exact: true }).click();
  await expect(receiving.getByRole('status')).toContainText('Đã hoàn tất bàn giao hoàn 2 kiện');
  await expect(receiving.getByRole('status')).toContainText('10000000-0000-4000-8000-000000000129');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});
test('physical Return unknown only permits original receipt recovery and unavailable source cannot write', async ({ page }) => {
  await open(page, 'physical-unknown');
  const receiving = page.getByRole('region', { name: 'Nhận lại hàng hoàn', exact: true });
  await receiving.getByRole('button', { name: 'Kiểm tra nhận hoàn', exact: true }).click();
  await receiving.getByRole('checkbox').check(); await receiving.getByRole('button', { name: 'Xác nhận đã nhận lại hàng', exact: true }).click();
  await expect(receiving.getByRole('alert')).toContainText('Chỉ tra biên nhận gốc');
  await expect(receiving.getByRole('button')).toHaveText(['Tra biên nhận nhận hoàn']); await receiving.getByRole('button').click();
  await expect(receiving.getByRole('status')).toContainText('Đang chờ nhân viên trạm');
  await open(page, 'physical-denied'); await receiving.getByRole('button', { name: 'Kiểm tra nhận hoàn', exact: true }).click();
  await expect(receiving.getByRole('alert')).toContainText('Chưa xác minh được điều kiện');
  await expect(receiving.getByRole('button')).toHaveText(['Kiểm tra nhận hoàn']); await expect(receiving.getByRole('checkbox')).toHaveCount(0);
});
