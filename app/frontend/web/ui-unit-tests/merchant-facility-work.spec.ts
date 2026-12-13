import { test, expect } from '@playwright/test';
import { merchantWorkFixture } from './support/merchant-work-fixture';
import { organizationA } from './support/business-fixture';
import { siteId } from './support/merchant-facility-fixture';
const path = '/merchant/' + organizationA + '/facilities/' + siteId;

for (const { mode, rowAction, heading } of [
  { mode: 'Chuẩn bị kiện', rowAction: 'Xem chuẩn bị kiện', heading: 'Chuẩn bị kiện hàng' },
  { mode: 'Danh sách bàn giao nội bộ', rowAction: 'Mở đối chiếu kiện', heading: 'Đối chiếu danh sách bàn giao' },
]) {
  test(`keyboard focus follows ${mode} detail and returns to its row`, async ({ page, context }) => {
    const api = await merchantWorkFixture(context);
    await page.goto(path);
    await page.getByRole('button', { name: 'Chuẩn bị & Bàn giao', exact: true }).click();
    await page.getByRole('button', { name: mode, exact: true }).press('Enter');
    for (const [group, active] of [
      ['Chi tiết địa điểm', 'Chuẩn bị & Bàn giao'],
      ['Công việc tại địa điểm', mode],
    ]) {
      const nav = page.getByRole('navigation', { name: group });
      const selected = nav.getByRole('button', { pressed: true });
      await expect(selected).toHaveAccessibleName(active);
      await expect(selected).toHaveCSS('text-decoration-line', 'underline');
      await expect(nav.getByRole('button', { pressed: false }).first()).not.toHaveCSS('text-decoration-line', 'underline');
    }
    const open = page.getByRole('button', { name: rowAction, exact: true });
    await open.focus();
    await page.keyboard.press('Enter');
    await expect(page.getByRole('heading', { name: heading, exact: true })).toBeFocused();

    const back = page.getByRole('button', { name: 'Về danh sách công việc', exact: true });
    await back.focus();
    await page.keyboard.press('Enter');
    await expect(open).toBeFocused();
    expect(api.workWrites).toHaveLength(0);
  });
}

test('return focus goes to the work-list heading when the preparation row is gone', async ({ page, context }) => {
  const api = await merchantWorkFixture(context);
  await page.goto(path);
  await page.getByRole('button', { name: 'Chuẩn bị & Bàn giao', exact: true }).click();
  const open = page.getByRole('button', { name: 'Xem chuẩn bị kiện', exact: true });
  await open.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Chuẩn bị kiện hàng', exact: true })).toBeVisible();

  await page.route(url => url.pathname.endsWith('/preparation-work'), route => route.fulfill({
    headers: { 'Cache-Control': 'no-store' },
    json: { items: [], page: 0, size: 20, hasNext: false },
  }), { times: 1 });
  const back = page.getByRole('button', { name: 'Về danh sách công việc', exact: true });
  await back.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByText('Chưa có dữ liệu phù hợp tại địa điểm.')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Danh sách công việc', exact: true })).toBeFocused();
  expect(api.workWrites).toHaveLength(0);
});

test('preparation checks every actual parcel before packing and readiness stays internal', async ({ page, context }) => {
  const api = await merchantWorkFixture(context); await page.goto(path); await page.getByRole('button', { name: 'Chuẩn bị & Bàn giao', exact: true }).click(); await page.getByRole('button', { name: 'Xem chuẩn bị kiện', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Xác nhận đã đóng gói', exact: true })).toBeDisabled();
  for (const n of [1, 2]) { await page.getByLabel('Kết quả kiện ' + n, { exact: true }).selectOption('OK'); await page.getByRole('button', { name: 'Lưu kiểm tra kiện ' + n, exact: true }).click(); await expect.poll(() => api.work.preparation.checks.length).toBe(n); await expect(page.getByRole('button', { name: 'Lưu kiểm tra kiện ' + n, exact: true })).toBeEnabled(); }
  await page.getByRole('button', { name: 'Xác nhận đã đóng gói', exact: true }).click(); await expect(page.getByRole('button', { name: 'Sẵn sàng bàn giao nội bộ', exact: true })).toBeVisible(); await page.getByRole('button', { name: 'Sẵn sàng bàn giao nội bộ', exact: true }).click(); await expect(page.locator('.fw-detail header')).toContainText('Sẵn sàng bàn giao');
  expect(api.work.preparation.version).toBe(5); expect(api.workWrites.every(w => !/carrier|payment|custody|tracking/.test(w.path))).toBe(true);
  await page.getByLabel('Lý do kiểm tra lại', { exact: true }).fill('Synthetic recount'); await page.getByRole('button', { name: 'Mở lại kiểm tra kiện', exact: true }).click(); await expect(page.getByLabel('Kết quả kiện 1', { exact: true })).toHaveValue(''); await expect(page.getByRole('button', { name: 'Xác nhận đã đóng gói', exact: true })).toBeDisabled();
});
test('handover treats missing as unresolved and a printable list never becomes Carrier acceptance', async ({ page, context }, info) => {
  const api = await merchantWorkFixture(context); api.work.preparation.state = 'READY_TO_HANDOVER'; api.work.preparation.checks = api.work.preparation.parcels.map(p => ({ parcelId: p.id, result: 'OK', note: null })); api.work.preparation.allowedActions = ['REOPEN'];
  await page.goto(path); await page.getByRole('button', { name: 'Chuẩn bị & Bàn giao', exact: true }).click(); await page.getByRole('button', { name: 'Danh sách bàn giao nội bộ', exact: true }).click();
  const batchRow = page.getByRole('row').filter({ hasText: api.work.batch.shipments[0].shipmentCode });
  await expect(batchRow.locator('time')).toHaveAttribute('datetime', api.work.batch.createdAt);
  await expect(batchRow).not.toContainText(api.work.batch.id);
  await batchRow.getByRole('button', { name: 'Mở đối chiếu kiện', exact: true }).click();
  const batchId = page.getByText(api.work.batch.id, { exact: true });
  await expect(batchId).toBeHidden();
  await page.getByText('Lịch sử thao tác nội bộ', { exact: true }).press('Enter');
  await expect(batchId).toBeVisible();
  await page.getByText('Lịch sử thao tác nội bộ', { exact: true }).press('Enter');
  await expect(batchId).toBeHidden();
  await page.getByLabel('Kết quả kiện 1', { exact: true }).selectOption('MISSING'); await page.getByRole('button', { name: 'Lưu kiểm tra kiện 1', exact: true }).click(); await expect.poll(() => api.work.batch.checks.length).toBe(1); await expect(page.getByRole('button', { name: 'Xác nhận sẵn sàng bàn giao', exact: true })).toBeDisabled();
  for (const n of [1, 2]) { await page.getByLabel('Kết quả kiện ' + n, { exact: true }).selectOption('PRESENT'); await page.getByRole('button', { name: 'Lưu kiểm tra kiện ' + n, exact: true }).click(); await expect(page.getByRole('button', { name: 'Lưu kiểm tra kiện ' + n, exact: true })).toBeEnabled(); }
  await page.getByRole('button', { name: 'Xác nhận sẵn sàng bàn giao', exact: true }).click(); await expect(page.locator('.fw-detail header')).toContainText('Sẵn sàng bàn giao'); await expect(page.locator('.fw-boundary')).toContainText('không phải biên nhận Carrier');
  const download = page.waitForEvent('download'); await page.getByRole('button', { name: 'Tải danh sách PDF', exact: true }).click(); expect((await download).suggestedFilename()).toMatch(/^argopost-handover-/);
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true); await page.screenshot({ path: info.outputPath('merchant-handover-mobile-synthetic.png'), fullPage: true, animations: 'disabled' });
});
test('unknown check blocks site navigation until actor receipt resolves without duplicate mutation', async ({ page, context }) => {
  const api = await merchantWorkFixture(context); await page.goto(path); await page.getByRole('button', { name: 'Chuẩn bị & Bàn giao', exact: true }).click(); await page.getByRole('button', { name: 'Xem chuẩn bị kiện', exact: true }).click(); api.work.unknownNext = true;
  await page.getByLabel('Kết quả kiện 1', { exact: true }).selectOption('OK'); await page.getByRole('button', { name: 'Lưu kiểm tra kiện 1', exact: true }).click(); await expect(page.getByRole('button', { name: 'Kiểm tra kết quả chuẩn bị' })).toBeVisible(); await expect(page.getByRole('button', { name: 'Liên hệ & Giờ hoạt động', exact: true })).toBeDisabled(); expect(api.workWrites).toHaveLength(1);
  const receipt = page.waitForResponse(r => r.url().includes('/facility-work-receipts/')); await page.getByRole('button', { name: 'Kiểm tra kết quả chuẩn bị' }).click(); expect((await receipt).status()).toBe(200); await expect(page.getByRole('button', { name: 'Làm mới công việc', exact: true })).toBeEnabled(); await expect(page.getByLabel('Kết quả kiện 1', { exact: true })).toHaveValue('OK'); expect(api.workWrites).toHaveLength(1);
  api.work.denied = true; await page.getByRole('button', { name: 'Làm mới công việc', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('Không còn quyền'); await expect(page.locator('.fw-detail')).toHaveCount(0);
});

for (const batch of [false, true]) {
  test((batch ? 'Handover' : 'Packing') + ' cannot confirm saved results over a pending correction', async ({ page, context }) => {
    const api = await merchantWorkFixture(context);
    const { preparation, batch: list } = api.work;
    preparation.checks = preparation.parcels.map(p => ({ parcelId: p.id, result: 'OK', note: null }));
    if (batch) {
      preparation.state = 'READY_TO_HANDOVER';
      list.checks = preparation.parcels.map(p => ({ parcelId: p.id, result: 'PRESENT', note: null }));
    }
    await page.goto(path);
    await page.getByRole('button', { name: 'Chuẩn bị & Bàn giao', exact: true }).click();
    if (batch) await page.getByRole('button', { name: 'Danh sách bàn giao nội bộ', exact: true }).click();
    await page.getByRole('button', { name: batch ? 'Mở đối chiếu kiện' : 'Xem chuẩn bị kiện', exact: true }).click();
    const confirm = page.getByRole('button', { name: batch ? 'Xác nhận sẵn sàng bàn giao' : 'Xác nhận đã đóng gói', exact: true });
    await expect(confirm).toBeEnabled();
    const result = page.getByLabel('Kết quả kiện 1', { exact: true });
    await page.setViewportSize({ width: 390, height: 844 });
    await result.selectOption(batch ? 'MISSING' : 'VERIFY');
    await expect(confirm).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Về danh sách công việc', exact: true })).toBeDisabled();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
    await expect(page.getByRole('button', { name: 'Lưu kiểm tra kiện 2' })).toBeDisabled();
    await expect(page.locator('.fw-detail')).toContainText('Chưa lưu thay đổi');
    if (batch) {
      await expect(page.getByRole('button', { name: 'Điều chỉnh vận đơn' })).toBeDisabled();
      await expect(page.getByRole('button', { name: 'Tải danh sách PDF' })).toBeDisabled();
    }
    const discard = page.getByRole('button', { name: 'Bỏ thay đổi kiện 1' });
    await discard.click();
    await expect(result).toBeFocused();
    await expect(result).toHaveValue(batch ? 'PRESENT' : 'OK');
    await expect(confirm).toBeEnabled();
    const note = page.getByLabel('Ghi chú kiện 1', { exact: true });
    await note.fill('Kiểm tra lại');
    await expect(confirm).toBeDisabled();
    await note.fill('');
    await expect(confirm).toBeEnabled();
    expect(api.workWrites).toHaveLength(0);
    await result.selectOption(batch ? 'MISSING' : 'VERIFY');
    await page.getByRole('button', { name: 'Lưu kiểm tra kiện 1' }).click();
    await expect(page.getByLabel('Kết quả kiện 2', { exact: true })).toBeEnabled();
    await expect(confirm).toBeDisabled();
    expect(api.workWrites).toHaveLength(1);
    expect(api.workWrites[0].body).toEqual({
      parcelId: preparation.parcels[0].id, note: null, ...(batch ? { result: 'MISSING' } : { condition: 'VERIFY' }),
    });
  });
}
