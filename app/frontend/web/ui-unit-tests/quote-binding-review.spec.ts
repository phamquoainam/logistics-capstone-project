import { test, expect } from '@playwright/test';
import { businessToolsFixture, toolsQuote, toolsId, toolsItem } from './support/business-tools-fixture';
import { organizationA } from './support/business-fixture';

const base = '/merchant/' + organizationA;

for (const problem of ['creator', 'station'] as const) {
  test('Business review requires a new quote after a change of ' + problem, async ({ page, context }) => {
    await page.setViewportSize({ width: problem === 'creator' ? 390 : 1440, height: 844 });
    const api = await businessToolsFixture(context);
    const saved = toolsQuote();
    if (problem === 'creator') saved.quote.creatorAccountId = toolsId(83);
    else saved.quote.route = { ...saved.quote.route, dropOffCode: 'SIM-DROP-B1' };
    api.quotes.set(saved.quote.id, saved);
    await page.goto(base + '/create?draft=' + saved.quote.preparationId + '&step=review&quote=' + saved.quote.id);
    await page.getByLabel(/^Tôi xác nhận chỉ khai hàng thông thường/).check();

    const panel = page.locator('.pb-panel');
    const confirm = panel.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng' });
    await expect(panel.getByRole('heading', { name: 'Chi tiết cước mô phỏng' })).toBeVisible();
    await expect(confirm).toBeDisabled();
    await expect(panel.getByRole('alert')).toContainText(problem === 'creator' ? 'đồng nghiệp' : 'điểm bàn giao');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);

    await panel.getByRole('button', { name: 'Lấy báo giá mới' }).click();
    await expect(confirm).toBeEnabled();
    await expect(panel.getByRole('alert')).toHaveCount(0);
    expect(api.calls.filter(c => c.path.endsWith('/quotes') && c.method === 'POST')).toHaveLength(1);
    expect(api.calls.some(c => c.path.endsWith('/bookings'))).toBe(false);
  });
}

test('lost Business quote recovery keeps the original key until the exact route matches', async ({ page, context }) => {
  const api = await businessToolsFixture(context);
  api.state.unknownNext = true;
  await page.goto(base + '/lookup?view=quote');
  await page.locator('.bst-drafts label').first().getByRole('checkbox').check();
  await page.getByLabel(/^Tất cả kiện là hàng thông thường/).check();
  const submit = page.getByRole('button', { name: 'Lấy báo giá đã chọn', exact: true });
  const recover = page.getByRole('button', { name: 'Kiểm tra kết quả báo giá' });
  const booking = page.getByRole('link', { name: 'Kiểm tra & Xác nhận Booking' });
  await submit.click();
  await expect(recover).toBeVisible();
  const saved = [...api.quotes.values()][0];
  const original = saved.quote.route;
  saved.quote.route = { ...original, dropOffCode: 'SIM-DROP-B1' };
  await recover.click();
  await expect(page.locator('.bst-quotation')).toContainText('Chưa xác định được báo giá đã ghi');
  await expect(booking).toHaveCount(0);
  await expect(submit).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Xuất báo giá CSV' })).toBeDisabled();

  saved.quote.route = original;
  await recover.click();
  await expect(booking).toBeVisible();
  await expect(page.locator('.bst-quotation')).not.toContainText('Chưa xác định được báo giá đã ghi');
  const reads = api.calls.filter(c => c.path.includes('/shipping-quote-receipts/'));
  expect(reads).toHaveLength(2);
  expect(reads[0].path).toBe(reads[1].path);
  expect(api.calls.filter(c => c.path.endsWith('/quotes') && c.method === 'POST')).toHaveLength(1);
});

test('Business recovery rejects a mismatched booking without losing the original key', async ({ page, context }) => {
  const api = await businessToolsFixture(context);
  const saved = toolsQuote();
  api.quotes.set(saved.quote.id, saved);
  const record = toolsItem().record;
  record.shipment.quote = { ...saved.quote, consumedBy: record.shipment.id };
  const writes: string[] = [], reads: string[] = [];
  await page.route('**/bookings', route => {
    writes.push(route.request().headers()['idempotency-key']);
    return route.abort('connectionfailed');
  });
  await page.route('**/shipping-booking-receipts/*', route => {
    reads.push(route.request().url().split('/').at(-1)!);
    return route.fulfill({ json: { targetId: record.shipment.id, outcome: 'COMMITTED' }, headers: { 'Cache-Control': 'no-store' } });
  });
  let result = record;
  await page.route('**/shipments/' + record.shipment.id, route => route.fulfill({
    json: result, headers: { ETag: '"v1"', 'Cache-Control': 'no-store' },
  }));
  await page.goto(base + '/create?draft=' + saved.quote.preparationId + '&step=review&quote=' + saved.quote.id);
  await page.getByLabel(/^Tôi xác nhận chỉ khai hàng thông thường/).check();
  const confirm = page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng' });
  const recover = page.getByRole('button', { name: 'Kiểm tra kết quả booking', exact: true });
  await confirm.click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click();
  const shipment = record.shipment;
  for (const change of [{ creatorAccountId: toolsId(83) }, { preparationVersion: 2 }]) {
    result = { ...record, shipment: { ...shipment, ...change, quote: { ...shipment.quote, ...change } } };
    await recover.click();
    await expect(recover).toBeEnabled();
    await expect(page.getByText(/Chưa xác nhận được kết quả/)).toBeVisible();
    await expect(confirm).toBeDisabled();
  }
  result = record;
  await recover.click();
  await expect(page).toHaveURL(base + '/shipments/' + shipment.id);
  expect(writes).toHaveLength(1);
  expect(reads).toEqual([writes[0], writes[0], writes[0]]);
});

test('Business export refuses a changed amount under the same quote ID', async ({ page, context }) => {
  const api = await businessToolsFixture(context);
  await page.goto(base + '/lookup?view=quote');
  await page.locator('.bst-drafts label').first().getByRole('checkbox').check();
  await page.getByLabel(/^Tất cả kiện là hàng thông thường/).check();
  await page.getByRole('button', { name: 'Lấy báo giá đã chọn', exact: true }).click();
  await expect(page.locator('.bst-quote-row').first()).toContainText('25.000');
  const saved = [...api.quotes.values()][0];
  const original = saved.quote;
  saved.quote = { ...original, totalVnd: 30000, feeLines: [{ ...original.feeLines[0], feeVnd: 30000 }] };
  const downloads: string[] = [];
  page.on('download', d => downloads.push(d.suggestedFilename()));
  const exportButton = page.getByRole('button', { name: 'Xuất báo giá CSV' });
  await exportButton.click();
  await expect(page.getByRole('alert')).toContainText('Chưa tạo file');
  expect(downloads).toEqual([]);
  saved.quote = original;
  saved.usable = false;
  const csv = page.waitForEvent('download');
  await exportButton.click();
  expect((await csv).suggestedFilename()).toBe('argopost-business-quotes.csv');
  expect(api.calls.filter(c => c.path.endsWith('/quotes') && c.method === 'POST')).toHaveLength(1);
});

test('Business booking keeps the original key when a successful response changes the accepted tariff', async ({ page, context }) => {
  const api = await businessToolsFixture(context);
  const record = toolsItem().record;
  const shipment = record.shipment;
  const saved = toolsQuote();
  saved.quote = { ...shipment.quote, consumedBy: null };
  api.quotes.set(saved.quote.id, saved);
  const writes: string[] = [], reads: string[] = [];
  const headers = { ETag: '"v1"', 'Cache-Control': 'no-store' };
  await page.route('**/bookings', route => {
    writes.push(route.request().headers()['idempotency-key']);
    return route.fulfill({ status: 201, headers, json: { ...record, shipment: {
      ...shipment, quote: { ...shipment.quote, tariffVersion: 'DIFFERENT' },
    } } });
  });
  await page.route('**/shipping-booking-receipts/*', route => {
    reads.push(route.request().url().split('/').at(-1)!);
    return route.fulfill({ json: { targetId: shipment.id, outcome: 'COMMITTED' }, headers });
  });
  await page.route('**/shipments/' + shipment.id, route => route.fulfill({ json: record, headers }));
  await page.goto(base + '/create?draft=' + saved.quote.preparationId + '&step=review&quote=' + saved.quote.id);
  await page.getByLabel(/^Tôi xác nhận chỉ khai hàng thông thường/).check();
  const confirm = page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng' });
  await confirm.click(); await page.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click();
  const recover = page.getByRole('button', { name: 'Kiểm tra kết quả booking', exact: true });
  await expect(recover).toBeEnabled();
  await expect(confirm).toBeDisabled();
  await recover.click();
  await expect(page).toHaveURL(base + '/shipments/' + shipment.id);
  expect(writes).toHaveLength(1);
  expect(reads).toEqual(writes);
});
