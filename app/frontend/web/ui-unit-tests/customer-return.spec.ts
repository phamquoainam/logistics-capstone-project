import { test, expect, type Page } from '@playwright/test';
import { resolve } from 'node:path';
import { build } from 'vite';
import react from '@vitejs/plugin-react';

const files = new Map<string, { body: string | Buffer; contentType: string }>();
test.beforeAll(async () => {
  const result = await build({ configFile: false, root: process.cwd(), logLevel: 'error', plugins: [react()],
    define: { 'import.meta.env.VITE_RETURN_HANDOVER_ENABLED': JSON.stringify('true'), 'import.meta.env.VITE_PORTAL_MODE': JSON.stringify('customer') },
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

test('another Personal account cannot open a return request or receipt', async ({ page }) => {
  await open(page, 'physical-personal-foreign');
  await expect(page.locator('.sd-page')).toBeAttached();
  await expect(page.getByRole('region')).toHaveCount(0);
  await expect(page.getByRole('button')).toHaveCount(0);
});
for (const scenario of ['physical', 'physical-personal']) for (const width of [360, 1280]) test(scenario + ' Return requires recipient ACK then independent Station result at ' + width, async ({ page }) => {
  await page.setViewportSize({ width, height: 900 }); await open(page, scenario);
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
  await expect(page.getByText('chờ Carrier xử lý', { exact: false })).toHaveCount(0);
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

async function stationLookup(page: Page, scenario: string) {
  await open(page, scenario);
  await page.getByLabel('Mã yêu cầu hoàn', { exact: true }).fill('10000000-0000-4000-8000-000000000125');
  await page.getByLabel('Mã nhãn một kiện trong lô', { exact: true }).fill('AP-P-10000000000040008000000000000080');
  await page.getByRole('button', { name: 'Kiểm tra bàn giao hoàn', exact: true }).click();
}
for (const width of [360, 1280]) test('Station physical Return requires independent explicit ACK at ' + width, async ({ page }) => {
  await page.setViewportSize({ width, height: 900 }); await stationLookup(page, 'station-ready');
  await expect(page.getByRole('heading', { name: 'Đối chiếu 2 kiện hoàn', exact: true })).toBeVisible();
  const complete = page.getByRole('button', { name: 'Hoàn tất bàn giao hoàn', exact: true });
  await expect(complete).toBeDisabled(); await page.getByRole('checkbox').check();
  if (!process.env.CI) await page.screenshot({ path: test.info().outputPath('return-station-' + width + '.png'), fullPage: true });
  await complete.click(); await expect(page.getByRole('status')).toContainText('Đã hoàn tất bàn giao 2 kiện hoàn');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});
test('Station Return waits for recipient and never writes on denied scope', async ({ page }) => {
  await stationLookup(page, 'station-waiting');
  await expect(page.getByText('Đang chờ người nhận được ủy quyền xác nhận. Chưa được hoàn tất bàn giao.')).toBeVisible();
  await expect(page.getByRole('checkbox')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Hoàn tất bàn giao hoàn', exact: true })).toHaveCount(0);
  await stationLookup(page, 'station-denied'); await expect(page.getByRole('alert')).toContainText('Không xác minh được quyền');
  await expect(page.getByRole('checkbox')).toHaveCount(0);
});
test('Station Return unknown outcome offers original lookup and does not repeat completion', async ({ page }) => {
  await stationLookup(page, 'station-unknown'); await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Hoàn tất bàn giao hoàn', exact: true }).click();
  await expect(page.getByText('Chưa xác định kết quả. Chỉ tra biên nhận gốc, không tạo lệnh bàn giao khác.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Hoàn tất bàn giao hoàn', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Tra biên nhận bàn giao hoàn', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Đã hoàn tất bàn giao 2 kiện hoàn');
});

async function approvalLookup(page: Page, scenario: string) {
  await open(page, scenario);
  await page.getByLabel('Mã yêu cầu hoàn', { exact: true }).fill('10000000-0000-4000-8000-000000000125');
  await page.getByRole('button', { name: 'Kiểm tra hồ sơ hoàn', exact: true }).click();
}
for (const width of [360, 1280]) test('Return approval requires independent explicit confirmation at ' + width, async ({ page }) => {
  await page.setViewportSize({ width, height: 900 }); await approvalLookup(page, 'approval-ready');
  const approve = page.getByRole('button', { name: 'Xác nhận duyệt hoàn', exact: true });
  await expect(approve).toBeDisabled();
  if (!process.env.CI) await page.screenshot({ path: test.info().outputPath('return-approval-' + width + '.png'), fullPage: true });
  await page.getByRole('checkbox').check(); await approve.click();
  await expect(page.getByRole('status')).toContainText('Đã duyệt hoàn');
  await expect(page.getByRole('status')).toContainText('Chỉ hoàn tất khi có bàn giao thật');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});
test('Return approval recovers original receipt without repeating the write', async ({ page }) => {
  await approvalLookup(page, 'approval-unknown'); await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Xác nhận duyệt hoàn', exact: true }).click();
  await expect(page.getByText('Chưa xác định kết quả. Chỉ tra biên nhận gốc, không gửi lại lệnh duyệt.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Xác nhận duyệt hoàn', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Tra biên nhận duyệt hoàn', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Đã duyệt hoàn');
});
test('Return approval restores committed status and hides writes on denied scope', async ({ page }) => {
  await approvalLookup(page, 'approval-reload'); await expect(page.getByRole('status')).toContainText('Đã duyệt hoàn');
  await expect(page.getByRole('checkbox')).toHaveCount(0);
  await approvalLookup(page, 'approval-denied'); await expect(page.getByRole('alert')).toContainText('Không xác minh được quyền');
  await expect(page.getByRole('button', { name: 'Xác nhận duyệt hoàn', exact: true })).toHaveCount(0);
});

async function planningLookup(page: Page, scenario: string) {
  await open(page, scenario);
  await page.getByLabel('Mã yêu cầu hoàn', { exact: true }).fill('20000000-0000-4000-8000-000000000001');
  await page.getByLabel('Mã vận đơn nội bộ', { exact: true }).fill('20000000-0000-4000-8000-000000000002');
  await page.getByRole('button', { name: 'Tải trạng thái chuyến hoàn', exact: true }).click();
}
for (const width of [360, 1280]) test('Return planning performs separate acknowledged stages without automatic replay at ' + width, async ({ page }) => {
  await page.setViewportSize({ width, height: 900 }); await planningLookup(page, 'planning-valid');
  const acknowledge = page.getByRole('checkbox');
  await expect(page.getByRole('button', { name: 'Tạo Manifest hoàn', exact: true })).toBeDisabled();
  for (let i = 0; i < 2; i++) {
    await acknowledge.check(); await page.getByRole('button', { name: 'Phân loại hoàn', exact: true }).first().click();
    await expect(acknowledge).not.toBeChecked();
  }
  await acknowledge.check(); await page.getByRole('button', { name: 'Tạo Manifest hoàn', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Niêm phong Manifest hoàn', exact: true })).toBeDisabled();
  await acknowledge.check(); await page.getByRole('button', { name: 'Niêm phong Manifest hoàn', exact: true }).click();
  await page.getByLabel('Tài xế đủ điều kiện').selectOption('20000000-0000-4000-8000-000000000022');
  await acknowledge.check(); await page.getByRole('button', { name: 'Lập chuyến hoàn', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Chuyến hoàn đã được lập' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Đến bàn giao chuyến' })).toHaveAttribute('href', '/ops/handovers');
  await expect(page.getByRole('button', { name: 'Lập chuyến hoàn', exact: true })).toHaveCount(0);
  await expect(page.getByRole('status')).toContainText('Chưa xác nhận người gửi đã nhận lại hàng');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: test.info().outputPath('return-planning-' + width + '.png'), fullPage: true });
});
test('Return planning response loss allows only original receipt lookup; denial cannot write', async ({ page }) => {
  await planningLookup(page, 'planning-unknown'); await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Phân loại hoàn', exact: true }).first().click();
  await expect(page.getByText(/Chưa xác định kết quả thao tác/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Tạo Manifest hoàn', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Tra biên nhận chuẩn bị chuyến hoàn', exact: true }).click();
  await expect(page.getByText('Đã có phân loại', { exact: true })).toHaveCount(1);
  await planningLookup(page, 'planning-denied');
  await expect(page.getByRole('alert')).toContainText('Không xác minh được quyền');
  await expect(page.getByRole('checkbox')).toHaveCount(0);
});

test('compiled normal Web bundle enables Return only on explicitly opted-in loopback HTTPS', async ({ page }) => {
  for (const [origin, expected] of [['https://localhost','enabled'], ['http://127.0.0.1:5181','disabled'], ['https://example.invalid','disabled']]) {
    await page.route('**/__return/**', route => {
      const file = new URL(route.request().url()).pathname.slice('/__return/'.length);
      if (file) return files.has(file) ? route.fulfill(files.get(file)!) : route.abort();
      return route.fulfill({ contentType: 'text/html', body: '<!doctype html><html><body><div id="probe"></div><script type="module" src="./probe.mjs"></script></body></html>' });
    });
    await page.goto(origin + '/__return/?case=bundle-switch');
    await expect(page.getByLabel('Return installation switch')).toHaveText(expected);
  }
});
