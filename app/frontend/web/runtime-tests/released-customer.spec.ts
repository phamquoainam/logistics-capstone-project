import { test, expect, type Response } from '@playwright/test';
import { mkdir, writeFile } from 'node:fs/promises';
import { observeDeliveryEntry } from './support/delivery-entry';
import type { LinehaulMilestone } from '../src/customer/shipment-tracking';
import type { ShipmentNotice } from '../src/customer/shipment-notices';

test('Customer sees the two released parcels, their transfer notices and public progress before delivery', async ({ page, browser }, testInfo) => {
  const origin = new URL(process.env.S003_BROWSER_ORIGIN ?? '').origin;
  const shipment = process.env.S003_DELIVERY_SHIPMENT ?? '';
  const organization = process.env.S003_OPERATIONS_BUSINESS_ORGANIZATION;
  const parcels = (process.env.S003_DELIVERY_PARCELS ?? '').split(',').sort();
  const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
  if (!uuid.test(shipment) || parcels.length !== 2 || new Set(parcels).size !== 2 || parcels.some(p => !uuid.test(p))) {
    throw new Error('RELEASED_COHORT_BINDING_REQUIRED');
  }
  if (organization !== undefined && !uuid.test(organization)) throw new Error('RELEASED_ORGANIZATION_REQUIRED');
  const workspace = organization ? '/merchant/' + organization : '/personal';
  const api = organization ? '/api/v1/merchant-organizations/' + organization : '/api/v1/customer';
  const tracking = api + '/shipments/' + shipment + '/tracking';
  const detail = workspace + '/shipments/' + shipment + '?tab=tracking';
  const isLinehaul = (candidate: Response) => {
    const url = new URL(candidate.url());
    return candidate.request().method() === 'GET' && url.origin === origin && url.pathname === tracking
      && url.searchParams.get('schemaVersion') === 'PRIVATE_LINEHAUL_TRACKING_2';
  };
  const entry = observeDeliveryEntry(page, origin, api + '/shipments/' + shipment, detail);
  let response: Response;
  try {
    await page.goto('/login');
    await page.getByLabel('Email đã xác minh').fill('customer@example.invalid');
    await page.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password');
    entry.signingIn();
    await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    await expect(page).toHaveURL(/\/personal/);
    entry.openingDetail();
    [response] = await Promise.all([
      page.waitForResponse(isLinehaul),
      page.goto(detail),
    ]);
    expect(response.status()).toBe(200);
  } finally {
    try {
      const observation = entry.finish();
      await mkdir(testInfo.outputDir, { recursive: true });
      await writeFile(testInfo.outputPath('released-entry-safe.json'), JSON.stringify(observation), { flag: 'wx' });
    } catch {
      console.warn('RELEASED_ENTRY_SAFE_DIAGNOSTIC_UNAVAILABLE');
    }
  }
  const timeline = await response.json() as { shipmentId: string; events: LinehaulMilestone[]; nextEventId: string | null };
  expect(timeline.shipmentId).toBe(shipment);
  expect(timeline.nextEventId).toBeNull();
  const receipts = timeline.events.filter(e => e.type === 'RECEIVING_CONFIRMED');
  const handovers = timeline.events.filter(e => e.type === 'HANDOVER_CONFIRMED');
  // Only this completed two-leg cohort has this shape. Check in source order,
  // independently for each parcel, even when receipts cover different subsets.
  const leg = ['HANDOVER_CONFIRMED', 'DEPARTED', 'ARRIVED', 'RECEIVING_CONFIRMED'];
  expect(new Set(timeline.events.map(e => e.id)).size).toBe(timeline.events.length);
  for (const parcel of parcels) {
    const chain = timeline.events.filter(e => e.parcelIds.includes(parcel));
    expect(chain.map(e => e.type)).toEqual([...leg, ...leg]);
  }
  expect([...new Set(timeline.events.flatMap(e => e.parcelIds))].sort()).toEqual(parcels);
  const journey = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(journey.locator('ol>li')).toHaveCount(timeline.events.length);
  const labels = {
    HANDOVER_CONFIRMED: 'Đã bàn giao cho tài xế tại', DEPARTED: 'Đã khởi hành từ',
    ARRIVED: 'Đã đến', RECEIVING_CONFIRMED: 'Đã tiếp nhận tại',
  };
  await expect(journey.locator('ol>li>strong')).toHaveText(timeline.events.map(e => labels[e.type] + ' ' + e.siteCode));
  await expect(page.getByText('Chưa có xác nhận giao hàng từ nguồn hiện hành.', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Lấy mã tra cứu công khai', exact: true }).click();
  const share = await page.getByLabel('Liên kết chia sẻ', { exact: true }).inputValue();
  const link = new URL(share);
  expect(link.origin).toBe(origin);
  expect(link.pathname).toBe('/tracking');
  expect(/^#APT-[0-9a-f]{64}$/.test(link.hash)).toBe(true);

  await page.getByRole('link', { name: /^Thông báo vận đơn,/ }).click();
  const notices = page.locator('.sn-list>li').filter({ has: page.locator('a[href="' + detail + '"]') });
  await expect(notices).toHaveCount(receipts.length + handovers.length);
  await expect(notices.getByRole('heading', { name: 'Đã ghi nhận tiếp nhận tại điểm đến', exact: true })).toHaveCount(receipts.length);
  await expect(notices.getByRole('heading', { name: 'Đã ghi nhận bàn giao vận chuyển', exact: true })).toHaveCount(handovers.length);
  await expect(notices.getByText('Chưa đọc', { exact: true })).toHaveCount(receipts.length + handovers.length);
  const endpoint = origin + api + '/shipment-notices';
  const count = page.locator('.sn-unread strong');
  const originalCount = Number((await count.innerText()).replaceAll('.', ''));
  expect(originalCount).toBeGreaterThanOrEqual(receipts.length + handovers.length);
  const readResponse = page.waitForResponse(r =>
    r.request().method() === 'POST' && r.url().startsWith(endpoint + '/') && r.url().endsWith('/read'));
  await notices.first().getByRole('button', { name: 'Đánh dấu đã đọc' }).click();
  const saved = await readResponse;
  expect(saved.status()).toBe(200);
  const { notice } = await saved.json() as { notice: ShipmentNotice };
  expect(saved.url()).toBe(endpoint + '/' + notice.id + '/read');
  expect(notice.shipmentId).toBe(shipment);
  expect(notice.readAt).toBeTruthy();
  const expectedCount = (originalCount - 1).toLocaleString('vi-VN');
  await expect(count).toHaveText(expectedCount);
  await expect(page.getByRole('link', { name: 'Thông báo vận đơn, ' + expectedCount + ' chưa đọc', exact: true })).toBeVisible();
  const reloadedList = page.waitForResponse(r => r.url().split('?')[0] === endpoint && r.request().method() === 'GET');
  await page.reload();
  const list = await reloadedList;
  expect(list.status()).toBe(200);
  const { notices: { items } } = await list.json() as { notices: { items: ShipmentNotice[] } };
  expect(items.filter(item => item.id === notice.id)).toEqual([notice]);
  await expect(count).toHaveText(expectedCount);
  await expect(notices.getByText('Đã đọc', { exact: true })).toHaveCount(1);
  await expect(notices.getByText('Chưa đọc', { exact: true })).toHaveCount(receipts.length + handovers.length - 1);
  const [reopened] = await Promise.all([
    page.waitForResponse(isLinehaul),
    notices.first().getByRole('link', { name: 'Xem hành trình' }).click(),
  ]);
  expect(reopened.status()).toBe(200);
  expect(await reopened.json()).toEqual(timeline);
  await expect(page).toHaveURL(origin + detail);
  await expect(journey.locator('ol>li')).toHaveCount(timeline.events.length);

  const anonymous = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false });
  try {
    const visitor = await anonymous.newPage();
    const lookup = visitor.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/v1/public/tracking/lookup');
    await visitor.goto(share);
    const publicResponse = await lookup;
    expect(publicResponse.status()).toBe(200);
    const view = await publicResponse.json();
    expect(Object.keys(view).sort()).toEqual(['milestones', 'progress', 'schemaVersion', 'simulation']);
    expect(view.progress).toBe('MOVEMENT_RECORDED');
    expect(view.milestones.map((m: { type: string }) => m.type)).toEqual(['BOOKING_CONFIRMED', 'STATION_ACCEPTED', 'HANDOVER_RECORDED', 'DEPARTURE_RECORDED', 'ARRIVAL_RECORDED', 'RECEIVING_RECORDED']);
    for (const m of view.milestones) expect(Object.keys(m).sort()).toEqual(['occurredAt', 'type']);
    expect(Date.parse(view.milestones.at(-1).occurredAt)).toBe(Date.parse(receipts.at(-1)!.occurredAt));
    await expect(visitor.locator('.pt-result ol>li')).toHaveCount(6);
    expect((await anonymous.request.get(tracking + '?schemaVersion=PRIVATE_LINEHAUL_TRACKING_2')).status()).toBe(401);
  } finally {
    await anonymous.close();
  }
});
