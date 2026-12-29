import { expect, test, type Page } from '@playwright/test';
import { resolve } from 'node:path';
import { build } from 'vite';
import react from '@vitejs/plugin-react';

// Fixture only. No application route, API or authorization is installed.
const files = new Map<string, { body: string | Buffer; contentType: string }>();
test.beforeAll(async () => {
  const result = await build({
    configFile: false, root: process.cwd(), logLevel: 'error', plugins: [react()],
    build: {
      write: false, minify: false, cssCodeSplit: false,
      rolldownOptions: {
        input: resolve('ui-unit-tests/support/cashier-count-fixture.tsx'),
        output: { entryFileNames: 'probe.mjs' },
      },
    },
  });
  for (const output of Array.isArray(result) ? result : [result]) {
    if (!('output' in output)) throw Error('CASHIER_PROBE_REQUIRED');
    for (const file of output.output) files.set(file.fileName, file.type === 'chunk'
      ? { body: file.code, contentType: 'text/javascript' }
      : { body: typeof file.source === 'string' ? file.source : Buffer.from(file.source), contentType: 'text/css' });
  }
});

async function openSheet(page: Page, scenario: string) {
  const css = [...files.keys()].filter(path => path.endsWith('.css'));
  expect(css.length).toBeGreaterThan(0);
  await page.route('**/__cashier/**', route => {
    const file = new URL(route.request().url()).pathname.slice('/__cashier/'.length);
    if (file) return files.has(file) ? route.fulfill(files.get(file)!) : route.abort();
    return route.fulfill({ contentType: 'text/html', body: '<!doctype html><html lang="vi"><meta charset="utf-8">'
      + '<meta name="viewport" content="width=device-width, initial-scale=1">'
      + css.map(path => '<link rel="stylesheet" href="./' + path + '">').join('')
      + '<body style="margin:0"><div id="probe"></div><script type="module" src="./probe.mjs"></script></body></html>' });
  });
  await page.goto('/__cashier/?case=' + scenario);
}
async function review(page: Page) {
  await page.getByLabel(/100\.000/).fill('1');
  await page.getByLabel(/Lẻ/).fill('1');
  await page.getByRole('button', { name: /Đếm tiếp/ }).click();
  await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: /Kiểm tra trước/ }).click();
  await expect(page.getByRole('heading', { name: /Đối chiếu/ })).toBeFocused();
}

test('Không giành lại ô nhập khi thu ngân chọn mệnh giá ngay sau khi kiểm tra', async ({ page }) => {
  await page.clock.install({ time: new Date('2026-12-17T02:00:00Z') });
  await openSheet(page, 'count');
  const reviewButton = page.getByRole('button', { name: /Kiểm tra trước/ });
  await expect(reviewButton).toBeVisible();
  await page.clock.pauseAt(new Date('2026-12-17T02:01:00Z'));
  await reviewButton.dispatchEvent('click');
  await expect(page.getByRole('alert')).toContainText('Nhập số tờ');
  const loose = page.getByLabel(/Lẻ/);
  await loose.focus();
  await page.clock.runFor(40);
  await page.keyboard.type('1000');
  await expect(loose).toHaveValue('1000');
  await expect(page.getByLabel(/^500\.000/)).toHaveValue('');
  await expect(page.getByRole('alert')).toContainText('999');
});

function countReceipt(page: Page) {
  return page.getByRole('status').filter({ hasText: 'Đã ghi nhận kiểm đếm. Mã biên nhận' }).locator('strong');
}

for (const width of [1280, 360]) {
  test('Kiểm đếm từng khoản, không bù trừ tại ' + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await openSheet(page, 'count');
    await page.getByRole('button', { name: /Kiểm tra trước/ }).click();
    await expect(page.getByRole('alert')).toContainText('Nhập số tờ');
    await page.getByLabel(/Lẻ/).fill('1000');
    await expect(page.getByRole('alert')).toContainText('999');
    await page.getByLabel(/Lẻ/).fill('1');
    await page.getByLabel(/^50\.000/).fill('1');
    await page.getByLabel(/^20\.000/).fill('2');
    await page.getByLabel(/^1\.000/).fill('1');
    await expect(page.getByRole('checkbox')).toBeDisabled();
    await page.getByRole('button', { name: /Đếm tiếp/ }).press('Enter');
    await expect(page.getByLabel(/^500\.000/)).toBeFocused();
    await page.getByLabel(/^100\.000/).fill('1');
    await page.getByLabel(/^20\.000/).fill('1');
    await page.getByLabel(/^10\.000/).fill('1');
    await page.getByLabel(/^2\.000/).fill('2');
    await expect(page.getByText(/Thiếu 9\.000/)).toBeVisible();
    await expect(page.getByText(/Thừa 9\.000/)).toBeVisible();
    await expect(page.getByText(/2 khoản chênh lệch/)).toBeVisible();
    await expect(page.getByRole('table')).toBeVisible();
    await expect(page.locator('tfoot td').filter({ hasText: /225\.001/ })).toHaveCount(3);
    await expect(page.locator('tfoot')).toContainText('2 khoản lệch');
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await page.getByRole('button', { name: /Kiểm tra trước/ }).click();
    await expect(page.getByRole('dialog', { name: /Đối chiếu trước/ })).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await page.getByRole('button', { name: /Kiểm tra trước/ }).click();
    await page.getByRole('button', { name: 'Sửa Khoản 01' }).click();
    await expect(page.getByLabel(/^20\.000/)).toHaveValue('2');
    await page.getByRole('button', { name: /Kiểm tra trước/ }).click();
    await page.getByRole('button', { name: /Xác nhận số thực/ }).evaluate(button => {
      (button as HTMLButtonElement).click();
      (button as HTMLButtonElement).click();
    });
    await expect(page.getByRole('heading', { name: /Biên nhận kiểm đếm/ })).toBeVisible();
    await expect(countReceipt(page)).toHaveText('10000000-0000-4000-8000-000000000009');
    await expect(page.locator('body')).toHaveAttribute('data-writes', '1');
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  });
}

test('Ba khoản bằng nhau, từ chối biên nhận trùng mã thu dù tổng đúng và chỉ tra lại', async ({ page }) => {
  await openSheet(page, 'batch-loss');
  for (let i = 0; i < 3; i++) {
    if (i) await page.getByRole('button', { name: /Đếm tiếp/ }).click();
    await page.getByLabel(/^100\.000/).fill('3');
    await page.getByLabel(/^20\.000/).fill('2');
    await page.getByLabel(/^5\.000/).fill('1');
    await page.getByLabel(/Lẻ/).fill('678');
  }
  await expect(page.locator('tfoot td').filter({ hasText: /1\.037\.034/ })).toHaveCount(3);
  await page.getByRole('button', { name: /Kiểm tra trước/ }).click();
  await page.getByRole('button', { name: /Xác nhận số thực/ }).click();
  const recover = page.getByRole('button', { name: 'Tra biên nhận' });
  await recover.click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
  await expect(countReceipt(page)).toHaveCount(0);
  await recover.click();
  await expect(countReceipt(page)).toHaveText('10000000-0000-4000-8000-000000000009');
  await expect(page.locator('body')).toHaveAttribute('data-writes', '1');
  await expect(page.locator('body')).toHaveAttribute('data-reads', '2');
});

test('Mất phản hồi, cùng tổng sai mệnh giá, chỉ tra lại đúng lệnh gốc', async ({ page }) => {
  await openSheet(page, 'loss');
  await review(page);
  await page.getByRole('button', { name: /Xác nhận số thực/ }).click();
  const recover = page.getByRole('button', { name: 'Tra biên nhận' });
  await recover.click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác minh');
  await expect(countReceipt(page)).toHaveCount(0);
  await expect(page.getByRole('button')).toHaveCount(1);
  await recover.click();
  await expect(page.getByText(/Đã ghi nhận kiểm đếm/)).toBeVisible();
  await expect(countReceipt(page)).toHaveText('10000000-0000-4000-8000-000000000009');
  await expect(page.locator('body')).toHaveAttribute('data-writes', '1');
  await expect(page.locator('body')).toHaveAttribute('data-reads', '2');
});

for (const status of ['expired', 'denied']) {
  test('Ẩn dữ liệu khi mất quyền hoặc hết ca ' + status, async ({ page }) => {
    await openSheet(page, status);
    await review(page);
    await page.getByRole('button', { name: /Xác nhận số thực/ }).click();
    await expect(page.getByRole('alert')).toBeVisible();
    await expect(page.getByRole('table')).toHaveCount(0);
    await expect(page.locator('body')).not.toContainText('Trạm Bình Minh');
  });
}
test('Không chuyển bản nhập sang phiên bản ca mới', async ({ page }) => {
  await openSheet(page, 'replace');
  await review(page);
  // A remote shift revision can arrive while the confirmation dialog makes the rest of the document inert.
  await expect(page.getByRole('dialog')).toBeVisible();
  await page.getByText('Đổi phiên bản ca', { exact: true }).dispatchEvent('click');
  await expect(page.getByText(/0\/2 khoản đã nhập/)).toBeVisible();
  await expect(page.getByLabel(/^100\.000/)).toHaveValue('');
  await expect(page.getByRole('button', { name: /Xác nhận số thực/ })).toHaveCount(0);
});
test('Tải lại nguồn khi chưa có dữ liệu', async ({ page }) => {
  await openSheet(page, 'offline');
  await expect(page.getByRole('alert')).toContainText('Chưa tải');
  await page.getByRole('button', { name: 'Tải lại' }).click();
  await expect(page.getByRole('table')).toBeVisible();
});

for (const width of [1280, 360]) {
  test('Chọn và quay lại đúng đề nghị theo bộ lọc tại ' + width, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await openSheet(page, 'journal');
    await expect(page.getByText(/Thiếu 9\.000/)).toBeVisible();
    const totals = page.getByRole('region', { name: 'Tổng toàn ca' });
    await expect(totals).toContainText('4 khoản · 2 chờ đếm · 2 chênh lệch');
    await expect(totals).toContainText('450.002');
    await page.getByRole('button', { name: 'Xem biên nhận', exact: true }).first().click();
    const proof = page.getByRole('region', { name: 'Biên nhận nộp quỹ' });
    await expect(proof).toContainText('Đã phân bổ');
    await expect(proof).toContainText('Thiếu');
    await proof.getByRole('button', { name: 'Xem tổng toàn ca' }).click();
    await page.locator('tbody summary').first().click();
    await page.getByRole('button', { name: 'Lọc theo người nộp' }).first().click();
    await expect(page.getByLabel('Mã người nộp')).toHaveValue(/000000000005$/);
    await expect(page.getByRole('button', { name: 'Kiểm đếm' })).toBeVisible();
    await expect(totals.locator('.cc-differences dd')).toHaveText([/225\.001/, /9\.000/, /9\.000/]);
    await expect(page.locator('tbody tr')).toHaveCount(2);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await page.getByLabel('Trạng thái').selectOption('MATCHED');
    await page.getByRole('button', { name: 'Áp dụng' }).click();
    await expect(page.getByRole('status')).toContainText('Không có đề nghị phù hợp');
    await expect(totals).toContainText('450.002');
    await page.getByLabel('Trạng thái').selectOption('PENDING');
    await page.getByRole('button', { name: 'Áp dụng' }).click();
    await page.getByRole('button', { name: 'Kiểm đếm' }).press('Enter');
    await review(page);
    await page.getByRole('button', { name: /Xác nhận số thực/ }).click();
    await expect(page.getByText(/Đã ghi nhận kiểm đếm/)).toBeVisible();
    await page.getByRole('button', { name: 'Về danh sách' }).click();
    await expect(page.getByLabel('Trạng thái')).toHaveValue('PENDING');
    await expect(totals).toContainText('4 khoản · 0 chờ đếm · 3 chênh lệch');
    await expect(page.getByRole('status')).toContainText('Không có đề nghị phù hợp');
    await page.getByRole('button', { name: 'Xóa lọc' }).click();
    await expect(page.locator('tbody tr')).toHaveCount(2);
    await expect(page.getByRole('button', { name: 'Kiểm đếm' })).toHaveCount(0);
    await expect(totals.locator('.cc-differences dd')).toHaveText([/134\.000/, /9\.000/]);
    await expect(page.locator('body')).toHaveAttribute('data-writes', '1');
  });
}
test('Không hiển thị sổ khi số thiếu và thừa đã bị bù trừ', async ({ page }) => {
  await openSheet(page, 'journal-netted');
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByRole('region', { name: 'Tổng toàn ca' })).toHaveCount(0);
  await expect(page.getByRole('table')).toHaveCount(0);
});

test('Đọc không có quyền đếm và thông báo thiếu thừa riêng', async ({ page }) => {
  await openSheet(page, 'journal-read');
  await expect(page.getByText('Chờ kiểm đếm', { exact: true }).last()).toBeVisible();
  await expect(page.getByRole('button', { name: 'Kiểm đếm' })).toHaveCount(0);
  await expect(page.locator('.cc-mismatch')).toContainText('Thừa 9.000');
});
for (const error of ['journal-stale', 'journal-wrong', 'journal-revoke']) {
  test('Chặn danh sách hoặc phiếu khi đổi phạm vi ' + error, async ({ page }) => {
    await openSheet(page, error);
    if (error !== 'journal-stale') await page.getByRole('button', { name: 'Kiểm đếm' }).click();
    await expect(page.getByRole('alert')).toBeVisible();
    await expect(page.getByRole('table')).toHaveCount(0);
    await expect(page.locator('.cc-notes')).toHaveCount(0);
    await expect(page.locator('body')).not.toHaveAttribute('data-writes', '1');
  });
}

test('Giữ phiếu khi mất phản hồi cho tới khi xác minh biên nhận gốc', async ({ page }) => {
  await openSheet(page, 'journal-loss');
  await page.getByRole('button', { name: 'Kiểm đếm' }).click();
  await review(page);
  await page.getByRole('button', { name: /Xác nhận số thực/ }).click();
  const back = page.getByRole('button', { name: 'Về danh sách' });
  const recover = page.getByRole('button', { name: 'Tra biên nhận' });
  await expect(recover).toBeVisible();
  await expect(back).toHaveCount(0);
  await recover.click();
  await expect(back).toHaveCount(0);
  await recover.click();
  await expect(back).toBeVisible();
  await expect(page.locator('body')).toHaveAttribute('data-writes', '1');
});

test('Ca chưa mở không đọc sổ hoặc cho đếm dù có quyền', async ({ page }) => {
  await openSheet(page, 'journal-assigned');
  await expect(page.getByRole('status')).toContainText('Ca đã phân công, chưa mở');
  await expect(page.locator('body')).not.toHaveAttribute('data-listed', 'yes');
  await expect(page.getByRole('button', { name: 'Kiểm đếm' })).toHaveCount(0);
});

test('Ca đã đóng chỉ đọc lịch sử, kể cả khi quyền đếm còn hiệu lực', async ({ page }) => {
  await openSheet(page, 'journal-closed');
  await expect(page.locator('body')).toHaveAttribute('data-history', 'yes');
  await expect(page.locator('body')).not.toHaveAttribute('data-listed', 'yes');
  await expect(page.getByText(/Ca đã đóng/)).toBeVisible();
  await expect(page.locator('.cc-mismatch')).toContainText('Thừa 9.000');
  await expect(page.getByRole('button', { name: 'Kiểm đếm' })).toHaveCount(0);
});

for (const problem of ['missing', 'stale', 'offline']) {
  test(`Lịch sử ca đóng không chuyển sang sổ đang mở khi lỗi ${problem}`, async ({ page }) => {
    await openSheet(page, `journal-closed-${problem}`);
    await expect(page.getByRole('alert')).toContainText('Chưa xác minh được lịch sử');
    await page.getByRole('button', { name: 'Tải lại danh sách' }).click();
    await expect(page.getByRole('alert')).toContainText('Chưa xác minh được lịch sử');
    await expect(page.locator('body')).not.toHaveAttribute('data-listed', 'yes');
    await expect(page.getByRole('table')).toHaveCount(0);
  });
}

test('Rút phiếu chưa gửi khi nhận trạng thái ca đã đóng', async ({ page }) => {
  await openSheet(page, 'journal-close');
  await page.getByRole('button', { name: 'Kiểm đếm' }).click();
  await expect(page.locator('.cc-notes').first()).toBeVisible();
  await page.getByRole('button', { name: 'Đóng ca từ phiên khác' }).click();
  await expect(page.getByText(/Ca đã đóng/)).toBeVisible();
  await expect(page.locator('.cc-notes')).toHaveCount(0);
  await expect(page.locator('body')).not.toHaveAttribute('data-writes', '1');
});

test('Đúng phân công, mở một lần rồi tải sổ mới, không dùng lại phiên bản cũ', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 740 });
  await openSheet(page, 'journal-open-ready');
  await expect(page.getByText(/Trạm Bình Minh/)).toBeVisible();
  await expect(page.getByText(/GMT\+7/)).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Mở ca' }).press('Enter');
  await page.getByRole('button', { name: 'Tải sổ ca' }).click();
  await expect(page.locator('body')).toHaveAttribute('data-opens', '1');
  await expect(page.locator('body')).toHaveAttribute('data-refreshed', 'yes');
  await expect(page.locator('body')).not.toHaveAttribute('data-listed', 'yes');
});

test('Mất phản hồi mở ca phải giữ khóa ban đầu kể cả khi cùng phân công', async ({ page }) => {
  await openSheet(page, 'journal-open-rotate');
  await page.getByRole('button', { name: 'Mở ca' }).click();
  await expect(page.getByRole('button', { name: 'Tra cứu mở ca' })).toBeVisible();
  const rotate = page.getByRole('button', { name: 'Đổi khóa thử' });
  await rotate.click();
  await expect(page.getByRole('button', { name: /^(Tra cứu mở ca|Mở ca)$/ })).toHaveCount(0);
  await expect(page.getByRole('alert')).toContainText('lệnh mở ca ban đầu');
  await rotate.click();
  await page.getByRole('button', { name: 'Tra cứu mở ca' }).click();
  await expect(page.locator('body')).toHaveAttribute('data-opens', '1');
  await expect(page.locator('body')).toHaveAttribute('data-lookups', '1');
});

for (const mode of ['lost', 'resume']) {
  test('Tra cứu mở ca khi ' + (mode === 'lost' ? 'mất phản hồi' : 'khôi phục phiên'), async ({ page }) => {
    await openSheet(page, 'journal-open-' + mode);
    if (mode === 'lost') await page.getByRole('button', { name: 'Mở ca' }).click();
    for (let i = 1; i <= 3; i++) {
      await page.getByRole('button', { name: 'Tra cứu mở ca' }).click();
      await expect(page.locator('body')).toHaveAttribute('data-lookups', String(i));
    }
    await expect(page.getByRole('button', { name: 'Tải sổ ca' })).toBeVisible();
    expect(await page.locator('body').getAttribute('data-opens')).toBe(mode === 'lost' ? '1' : null);
    await expect(page.locator('body')).not.toHaveAttribute('data-listed', 'yes');
  });
}

test('Chặn phiên cũ, thu hồi quyền hoặc hết ca, không đọc sổ', async ({ page }) => {
  await openSheet(page, 'journal-open-stale');
  await expect(page.getByRole('status')).toContainText('chưa mở');
  await expect(page.getByRole('button')).toHaveCount(0);
  for (const mode of ['denied', 'expired']) {
    await openSheet(page, 'journal-open-' + mode);
    await page.getByRole('button', { name: 'Mở ca' }).click();
    await expect(page.locator('body')).not.toContainText('Trạm Bình Minh');
    await expect(page.getByRole('alert')).toContainText(mode === 'denied' ? 'không còn quyền' : 'hết hiệu lực');
    await expect(page.getByRole('button')).toHaveCount(0);
    await expect(page.locator('body')).not.toHaveAttribute('data-listed', 'yes');
  }
});

test('Tải sổ lỗi chỉ cho tải lại, không mở ca lần nữa', async ({ page }) => {
  await openSheet(page, 'journal-open-offline');
  await page.getByRole('button', { name: 'Mở ca' }).click();
  await page.getByRole('button', { name: 'Tải sổ ca' }).click();
  await expect(page.getByRole('alert')).toContainText('chưa tải được sổ');
  await page.getByRole('button', { name: 'Tải sổ ca' }).click();
  await expect(page.locator('body')).toHaveAttribute('data-opens', '1');
  await expect(page.getByRole('button', { name: 'Mở ca' })).toHaveCount(0);
});

const prepareClose = (page: Page) => page.getByRole('button', { name: 'Xem trước khi đóng ca' });
const confirmClose = (page: Page) => page.getByRole('button', { name: 'Xác nhận đóng ca' });
const lookupClose = (page: Page) => page.getByRole('button', { name: 'Tra cứu đóng ca' });

test('Đóng ca đối chiếu cả sổ khi đang lọc, phân biệt khoản chờ và chênh lệch', async ({ page }) => {
  await openSheet(page, 'journal-end-ok');
  await page.getByRole('combobox', { name: 'Trạng thái' }).selectOption('MATCHED');
  await page.getByRole('button', { name: 'Áp dụng' }).click();
  await expect(page.getByText('Không có đề nghị phù hợp với bộ lọc.')).toBeVisible();
  await prepareClose(page).click();
  await expect(page.getByRole('region', { name: 'Tổng toàn ca' })).toContainText('450.002');
  await expect(page.getByRole('table')).toContainText('Người giao hàng');
  await expect(page.getByRole('table')).toContainText('Chưa xác định');
  await expect(page.locator('body')).not.toHaveAttribute('data-closes', '1');
  await page.setViewportSize({ width: 360, height: 780 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(360);
  await page.getByRole('button', { name: 'Quay lại sổ ca' }).click();
  await expect(page.getByRole('combobox', { name: 'Trạng thái' })).toHaveValue('MATCHED');
  await prepareClose(page).click();
  await confirmClose(page).click();
  await expect(page.getByRole('status')).toContainText('Đã đóng ca');
  await page.getByRole('button', { name: 'Xem lịch sử ca' }).click();
  await expect(page.locator('body')).toHaveAttribute('data-refreshed', 'yes');
  await expect(page.locator('body')).toHaveAttribute('data-closes', '1');
  await expect(confirmClose(page)).toHaveCount(0);
});

test('Mất phản hồi hoặc khôi phục sau tải lại chỉ tra lệnh đóng gốc và đúng phiên bản', async ({ page }) => {
  for (const mode of ['loss', 'resume', 'resume-closed']) {
    await openSheet(page, 'journal-end-' + mode);
    if (mode === 'loss') {
      await prepareClose(page).click();
      await confirmClose(page).click();
    } else await expect(page.locator('body')).not.toHaveAttribute('data-listed', 'yes');
    for (let i = 1; i <= 3; i++) {
      await expect(confirmClose(page)).toHaveCount(0);
      await lookupClose(page).click();
      await expect(page.locator('body')).toHaveAttribute('data-recovered', String(i));
    }
    await expect(page.getByRole('status')).toContainText('Đã đóng ca');
    expect(await page.locator('body').getAttribute('data-closes')).toBe(mode === 'loss' ? '1' : null);
  }
});

test('Thiếu quyền, sai phiên, dữ liệu thay đổi hoặc mất nguồn đều chặn đóng ca', async ({ page }) => {
  for (const mode of ['stale', 'duplicate', 'new', 'offline', 'denied', 'expired']) {
    await openSheet(page, 'journal-end-' + mode);
    if (mode === 'stale') {
      await expect(page.getByRole('table')).toBeVisible();
      await expect(prepareClose(page)).toHaveCount(0);
      continue;
    }
    await prepareClose(page).click();
    if (mode === 'expired') await confirmClose(page).click();
    await expect(page.getByRole('alert')).toBeVisible();
    await expect(confirmClose(page)).toHaveCount(0);
    if (mode === 'denied' || mode === 'expired') {
      await expect(page.locator('body')).not.toContainText('Trạm Bình Minh');
      await expect(page.getByRole('button')).toHaveCount(0);
    } else await expect(page.locator('body')).not.toHaveAttribute('data-closes', '1');
  }
});

test('Không thay khóa khi mất phản hồi hay gửi lại lệnh khi lịch sử chưa tải được', async ({ page }) => {
  for (const mode of ['rotate', 'refresh']) {
    await openSheet(page, 'journal-end-' + mode);
    await prepareClose(page).click();
    await confirmClose(page).click();
    if (mode === 'rotate') {
      await lookupClose(page).waitFor();
      await page.getByRole('button', { name: 'Đổi khóa thử' }).click();
      await expect(lookupClose(page)).toHaveCount(0);
      await page.getByRole('button', { name: 'Đổi khóa thử' }).click();
      await expect(lookupClose(page)).toBeVisible();
    } else await page.getByRole('button', { name: 'Xem lịch sử ca' }).click();
    await expect(page.getByRole('alert')).toBeVisible();
    await expect(page.locator('body')).toHaveAttribute('data-closes', '1');
    await expect(confirmClose(page)).toHaveCount(0);
  }
});
