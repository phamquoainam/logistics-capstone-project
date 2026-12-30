import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
import { businessToolsFixture, toolsItem, toolsPage, toolsDraft, toolsContext, toolsId } from './support/business-tools-fixture';
import { managementFixture } from './support/management-fixture';
import type { PilotHandling } from '../src/customer/client';

/** Explicit intercepted presentation fixtures, not genuine handover/runtime proof. */
async function setup(context: BrowserContext, business = false, multi = false, pickup = false) {
  await businessToolsFixture(context);
  const personal = managementFixture(new URLSearchParams(), 1).items[0].record;
  if (pickup) {
    personal.pickup = { startsAt: '2026-11-01T02:00:00Z', endsAt: '2026-11-01T04:00:00Z', zoneId: 'Asia/Ho_Chi_Minh', surchargeVnd: 0 };
    personal.shipment.quote.route.dropOffCode = null;
  }
  const businessRecord = toolsItem().record;
  const record = business ? businessRecord : personal, shipment = record.shipment;
  if (multi) {
    shipment.parcels.push({ ...shipment.parcels[0], id: toolsId(865), parcelNumber: 2 });
    shipment.input.parcels.push({ ...shipment.input.parcels[0] });
    shipment.quote.parcels.push({ ...shipment.quote.parcels[0] });
    shipment.quote.feeLines.push({ ...shipment.quote.feeLines[0], parcelNumber: 2 });
    shipment.quote.totalVnd *= 2; shipment.totalVnd *= 2; record.obligation.amountVnd *= 2;
  }
  const handling: PilotHandling = { shipmentId: shipment.id, state: 'AT_STATION', version: 1, parcels: shipment.parcels.map(p => ({ parcelId: p.id, parcelNumber: p.parcelNumber, barcode: 'AP-P-' + p.id.replaceAll('-', ''), state: 'AT_STATION' })), events: [{ id: toolsId(890), type: 'CARRIER_ACCEPTED_AT_STATION', stationCode: pickup ? 'PICKUP-STATION' : shipment.quote.route.dropOffCode, occurredAt: shipment.createdAt, provenance: 'SIMULATION' }], labelAvailable: true, simulation: true };
  const base = business ? '/api/v1/merchant-organizations/' + toolsContext.organizationId : '/api/v1/customer';
  const state = {
    wrongIntakeStation: false,
    wrongQuotedLength: false,
    wrongShipmentCode: false,
    emptyPage: undefined as 'first' | 'continuation' | undefined,
    managementMismatch: undefined as 'parcel' | 'preparation' | 'station' | 'obligation' | 'channel' | 'source reference' | undefined,
    delivery: 'UNAVAILABLE' as 'UNAVAILABLE' | 'EMPTY' | 'PARTIAL' | 'COMPLETE', deliveryStatus: 200, invalidDeliveryDate: false, deliveryForeign: false, status: 200, foreign: false, paged: false, lifecycle: false, legacy: false, lifecycleUnavailable: false, chain: null as 'PARTIAL' | 'NEXT_LEG' | null, afterEventGate: undefined as Promise<void> | undefined }, calls: URL[] = [];
  const event = (n: number, type = 'HANDOVER_CONFIRMED') => ({ id: toolsId(900 + n), type, occurredAt: '2026-12-04T01:00:00Z', siteCode: ['ARRIVED', 'RECEIVING_CONFIRMED'].includes(type) ? 'DEST-HUB' : 'CURRENT-ORIGIN', parcelIds: [state.foreign ? toolsId(9999) : shipment.parcels[0].id] });
  await context.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url()), path = url.pathname;
    const reply = (json: unknown, status = 200, etag?: string) => route.fulfill({ status, json, headers: { 'Cache-Control': 'no-store', ...(etag ? { ETag: etag } : {}) } });
    if (path === base + '/shipments/' + shipment.id + '/tracking') {
      expect(route.request().method()).toBe('GET'); const schema = url.searchParams.get('schemaVersion') ?? 'PRIVATE_LINEHAUL_TRACKING_1';
      if (schema === 'PRIVATE_DELIVERY_TRACKING_1') {
        if (state.delivery === 'UNAVAILABLE') return reply({ code: 'TRACKING_SOURCE_UNAVAILABLE' }, 503);
        if (state.deliveryStatus !== 200) return reply({ code: 'RESOURCE_NOT_FOUND' }, state.deliveryStatus);
        const selected = state.delivery === 'EMPTY' ? [] : state.delivery === 'PARTIAL' ? shipment.parcels.slice(0, 1) : shipment.parcels;
        const events = selected.map((p, n) => ({ id: toolsId(9800 + n), type: 'DELIVERED', occurredAt: state.invalidDeliveryDate ? '2026-02-29T01:00:00Z' : n === 0 ? '2026-12-06T02:00:00Z' : '2026-12-06T01:59:00Z', parcelIds: [state.deliveryForeign ? toolsId(9999) : p.id] }));
        const complete = state.delivery === 'COMPLETE';
        return reply({ schemaVersion: 'PRIVATE_DELIVERY_TRACKING_1', shipmentId: shipment.id, events, nextEventId: null, completion: { complete, anchorEventId: complete ? events.at(-1)!.id : null, occurredAt: complete ? events.at(-1)!.occurredAt : null } });
      }
      expect(['PRIVATE_LINEHAUL_TRACKING_1', 'PRIVATE_LINEHAUL_TRACKING_2']).toContain(schema); calls.push(url);
      if (url.searchParams.has('afterEvent')) await state.afterEventGate;
      if (state.emptyPage === (url.searchParams.has('afterEvent') ? 'continuation' : 'first')) {
        return reply({ schemaVersion: schema, shipmentId: shipment.id, events: [], nextEventId: null });
      }
      if (state.status !== 200) return reply({ code: state.status === 404 ? 'RESOURCE_NOT_FOUND' : 'TRACKING_SOURCE_UNAVAILABLE' }, state.status);
      if (state.lifecycleUnavailable && schema === 'PRIVATE_LINEHAUL_TRACKING_2') return reply({ code: 'TRACKING_SOURCE_UNAVAILABLE' }, 503);
      const all = shipment.parcels.map(p => p.id);
      const fact = (n: number, type: string, siteCode: string, parcelIds = all) => ({ ...event(n, type), siteCode, parcelIds });
      const firstLeg = [fact(0, 'HANDOVER_CONFIRMED', 'CURRENT-ORIGIN'), fact(1, 'DEPARTED', 'CURRENT-ORIGIN'), fact(2, 'ARRIVED', 'DEST-HUB'), fact(3, 'RECEIVING_CONFIRMED', 'DEST-HUB', all.slice(0, 1))];
      const chain = state.chain === 'PARTIAL' ? firstLeg : [...firstLeg, fact(4, 'RECEIVING_CONFIRMED', 'DEST-HUB', all.slice(1)), fact(5, 'HANDOVER_CONFIRMED', 'DEST-HUB'), fact(6, 'DEPARTED', 'DEST-HUB'), fact(7, 'ARRIVED', 'FINAL-STATION'), fact(8, 'RECEIVING_CONFIRMED', 'FINAL-STATION')];
      const after = url.searchParams.get('afterEvent'), events = state.chain ? chain : state.lifecycle ? ['HANDOVER_CONFIRMED', 'DEPARTED', 'ARRIVED', 'RECEIVING_CONFIRMED'].map((type, n) => event(n, type)) : state.paged ? after ? [event(21)] : Array.from({ length: 20 }, (_, i) => event(i)) : [event(0)];
      return reply({ schemaVersion: state.legacy ? 'PRIVATE_LINEHAUL_TRACKING_1' : schema, shipmentId: shipment.id, events, nextEventId: state.paged && !after ? events.at(-1)!.id : null });
    }
    if (!business && path === base + '/shipments') return reply({ items: [record], page: 0, size: 20, hasNext: false });
    if (path === base + '/shipments/' + shipment.id) {
      const detail = structuredClone(record);
      if (state.wrongShipmentCode) detail.shipment.code = 'AP-SIM-' + toolsId(7890).replaceAll('-', '');
      if (state.wrongQuotedLength) detail.shipment.quote.parcels[1].lengthMm++;
      return reply(detail, 200, '"v1"');
    }
    if (path === base + '/shipments/' + shipment.id + '/handling') {
      return reply(state.wrongIntakeStation
        ? { ...handling, events: handling.events.map(e => ({ ...e, stationCode: 'OTHER-ORIGIN' })) }
        : handling);
    }
    if (business && path === base + '/shipments') {
      // Keep each response internally consistent while changing only the second source.
      const snapshot = structuredClone(businessRecord), station = structuredClone(handling);
      if (state.managementMismatch === 'parcel') {
        const other = toolsId(7788);
        snapshot.shipment.parcels[1].id = other;
        station.parcels[1].parcelId = other;
        station.parcels[1].barcode = 'AP-P-' + other.replaceAll('-', '');
      } else if (state.managementMismatch === 'preparation') {
        snapshot.shipment.preparationId = snapshot.shipment.quote.preparationId = toolsId(7789);
      } else if (state.managementMismatch === 'station') {
        snapshot.shipment.quote.route.dropOffCode = station.events[0].stationCode = 'OTHER-ORIGIN';
      } else if (state.managementMismatch === 'obligation') {
        snapshot.obligation.id = toolsId(7790);
      }
      const item = { ...toolsItem(), record: snapshot, status: 'AT_STATION' as const, handling: station };
      if (state.managementMismatch === 'channel') item.source.sourceChannel = 'OTHER';
      if (state.managementMismatch === 'source reference') item.source.sourceOrderReference = 'OTHER-ORDER';
      const data = toolsPage([item]);
      data.schemaVersion = 'ORGANIZATION_MANAGEMENT_2'; data.summary.waitingForHandover = '0'; return reply(data);
    }
    if (business && path === base + '/shipment-preparations/' + toolsItem().record.shipment.preparationId) return reply({ ...toolsDraft(), input: shipment.input, state: 'BOOKED', version: 2, allowedActions: [] }, 200, '"v2"');
    return route.fallback();
  });
  return { state, calls, code: shipment.code, detail: base + '/shipments/' + shipment.id, path: (business ? '/merchant/' + toolsContext.organizationId : '/personal') + '/shipments/' + shipment.id + '?tab=tracking' };
}
for (const business of [false, true]) test('private after-sales reads exact parcel facts and clears the page on revocation ' + (business ? 'Merchant' : 'Personal'), async ({ page, context }) => {
  const api = await setup(context, business, true);
  const shipmentId = api.detail.split('/').pop()!;
  let revoked = false;
  await page.route('**' + api.detail + '/after-sales', route => {
    expect(route.request().method()).toBe('GET');
    return route.fulfill({ status: revoked ? 404 : 200, headers: { 'Cache-Control': 'no-store' },
      json: revoked ? { code: 'RESOURCE_NOT_FOUND' } : { shipmentId, freightStatus: 'UNPAID',
        events: ['DELIVERY_FAILED', 'REATTEMPT', 'DELIVERY_FAILED', 'HANDBACK', 'RETURNING', 'RETURNED'].map((status, i) =>
          ({ status, parcelId: toolsId(865), occurredAt: '2026-12-05T0' + i + ':00:00Z' })) } });
  });
  await page.setViewportSize({ width: business ? 1280 : 360, height: 880 });
  await page.goto(api.path);
  const panel = page.getByRole('region', { name: 'Giao lại, hoàn hàng và hủy' });
  await panel.getByRole('button', { name: 'Xem mốc xử lý và cước' }).click();
  await expect(panel.locator('li')).toHaveCount(6);
  await expect(panel).toContainText('Kiện 2 · Đã hoàn hàng');
  await expect(panel).not.toContainText('Kiện 1');
  await expect(panel).toContainText('Chưa thanh toán');
  await expect(panel.getByRole('link', { name: 'Hộp thông báo' })).toHaveAttribute('href', api.path.split('/shipments/')[0] + '/notifications');
  if (!business) await expect(panel.getByRole('link', { name: 'Hỗ trợ vận đơn này' })).toHaveAttribute('href', '/personal/support?new=1&shipment=' + shipmentId);
  if (process.env.GOAL25_SCREENSHOTS) await page.screenshot({
    path: process.env.GOAL25_SCREENSHOTS + '/after-sales-' + (business ? 'merchant' : 'personal') + '.png', fullPage: true, animations: 'disabled',
  });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  revoked = true;
  await panel.getByRole('button', { name: 'Tải lại mốc xử lý và cước' }).click();
  await expect(page.getByText('Không có quyền xem hành trình này hoặc quyền truy cập đã thay đổi.')).toBeVisible();
  await expect(panel).toHaveCount(0);
  await expect(page.locator('.pb-unpaid')).toHaveCount(0);
});
for (const width of [1280, 390]) test('received Personal Pickup shows Station completion instead of schedule controls at ' + width, async ({ page, context }) => {
  const api = await setup(context, false, true, true);
  await page.setViewportSize({ width, height: 900 });
  await page.goto(api.path);
  await expect(page.getByText('Carrier tiếp nhận tại Station', { exact: true })).toBeVisible();
  await page.getByRole('tab', { name: 'Lấy hàng & Giao hàng', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Đã bàn giao tại Station', exact: true })).toBeVisible();
  await expect(page.getByText('Station đã nhận đủ 2 kiện. Không cần bàn giao lại.', { exact: true })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Quản lý lịch lấy hàng', exact: true })).toHaveCount(0);
  await page.reload();
  await expect(page.getByText('Station đã nhận đủ 2 kiện. Không cần bàn giao lại.', { exact: true })).toBeVisible();
});
for (const business of [false, true]) for (const width of [1280, 390]) test((business ? 'Business' : 'Personal') + ' genuine-source-shaped timeline preserves Station history and responsive Parcel mapping at ' + width, async ({ page, context }) => {
  await page.setViewportSize({ width, height: 900 }); const api = await setup(context, business); await page.goto(api.path);
  const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(timeline.getByText('Đã bàn giao cho tài xế tại CURRENT-ORIGIN', { exact: true })).toBeVisible();
  await expect(timeline).toContainText('Kiện 1'); await expect(timeline).toContainText('không xác nhận đã khởi hành');
  await expect(page.getByRole('tabpanel').getByText(/Carrier (tiếp nhận tại Station|đã tiếp nhận tại)/).first()).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.reload(); await expect(timeline.locator('ol>li')).toHaveCount(1); expect(api.calls.length).toBe(2);
  api.state.lifecycle = true; await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click();
  await expect(timeline.locator('ol>li')).toHaveCount(4);
  await expect(timeline.getByText('Đã khởi hành từ CURRENT-ORIGIN', { exact: true })).toBeVisible();
  await expect(timeline.getByText('Đã đến DEST-HUB', { exact: true })).toBeVisible();
  await expect(timeline.getByText('Đã tiếp nhận tại DEST-HUB', { exact: true })).toBeVisible();
  await expect(timeline).toContainText('không đồng nghĩa đã tiếp nhận');
  await expect(timeline).toContainText('Chỉ các kiện được liệt kê');
  await expect(timeline).not.toContainText('DELIVERED');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
test('source unavailable is an explicit retry state and never a successful empty timeline', async ({ page, context }) => {
  const api = await setup(context); api.state.status = 503; await page.goto(api.path);
  const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(timeline.getByRole('alert')).toContainText('Không suy đoán'); await expect(timeline.locator('ol')).toHaveCount(0);
  api.state.status = 200; await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click(); await expect(timeline.locator('ol>li')).toHaveCount(1);
});
test('revoked Business access and foreign Parcel response clear private milestones', async ({ page, context }) => {
  const api = await setup(context, true); await page.goto(api.path); const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(timeline.locator('ol>li')).toHaveCount(1); api.state.status = 404;
  await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click(); await expect(timeline.getByRole('alert')).toContainText('quyền truy cập'); await expect(timeline.locator('ol')).toHaveCount(0);
  api.state.status = 200; api.state.legacy = true;
  await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click(); await expect(timeline.getByRole('alert')).toBeVisible(); await expect(timeline.locator('ol')).toHaveCount(0);
  api.state.legacy = false;
  api.state.status = 200; api.state.foreign = true; await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click(); await expect(timeline.getByRole('alert')).toBeVisible(); await expect(timeline.locator('ol')).toHaveCount(0); await expect(timeline).not.toContainText(toolsId(9999));
});
for (const business of [false, true]) {
  test((business ? 'Business' : 'Personal') + ' never summarizes an empty continuation as a complete journey', async ({ page, context }) => {
    const api = await setup(context, business);
    api.state.paged = true;
    api.state.emptyPage = 'continuation';
    await page.goto(api.path);
    const journey = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
    const summary = journey.getByRole('region', { name: 'Ghi nhận gần nhất theo kiện' });
    const next = journey.getByRole('button', { name: 'Xem sự kiện tiếp theo' });
    await expect(journey.locator('ol>li')).toHaveCount(20);
    await next.click();
    await expect(journey.getByRole('alert').or(summary)).toBeVisible();
    await expect(summary).toHaveCount(0);
    await expect(journey.getByRole('alert')).toBeVisible();
    await expect(journey.locator('ol>li')).toHaveCount(0);
    expect(api.calls[1].searchParams.get('afterEvent')).toBe(toolsId(919));

    api.state.emptyPage = undefined;
    await journey.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click();
    await expect(journey.locator('ol>li')).toHaveCount(20);
    expect(api.calls[2].searchParams.has('afterEvent')).toBe(false);
    await next.click();
    await expect(journey.locator('ol>li')).toHaveCount(21);
    await expect(summary).toBeVisible();
  });
}

test('an empty first page is a valid shipment without transport events', async ({ page, context }) => {
  const api = await setup(context);
  api.state.emptyPage = 'first';
  await page.goto(api.path);
  const journey = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(journey).toContainText('Chưa có sự kiện vận chuyển được ghi nhận');
  await expect(journey.getByRole('alert')).toHaveCount(0);
  await expect(journey.getByRole('button', { name: 'Xem sự kiện tiếp theo' })).toHaveCount(0);
  expect(api.calls).toHaveLength(1);
});

test('event paging appends stable facts without duplicates and reload resets the cursor', async ({ page, context }) => {
  const api = await setup(context); api.state.paged = true; await page.goto(api.path); const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(timeline.locator('ol>li')).toHaveCount(20); await timeline.getByRole('button', { name: 'Xem sự kiện tiếp theo' }).click(); await expect(timeline.locator('ol>li')).toHaveCount(21);
  expect(api.calls[1].searchParams.get('afterEvent')).toBe(toolsId(919)); expect(api.calls[1].searchParams.has('after')).toBe(false);
  await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click(); await expect(timeline.locator('ol>li')).toHaveCount(20); expect(api.calls[2].searchParams.has('afterEvent')).toBe(false);
});
test('unavailable lifecycle source preserves explicitly limited legacy handover and keeps its paging separate', async ({ page, context }) => {
  const api = await setup(context); api.state.lifecycleUnavailable = true; api.state.paged = true;
  await page.goto(api.path); const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(timeline.getByRole('status')).toContainText('chỉ đọc được sự kiện bàn giao');
  await expect(timeline.locator('ol>li')).toHaveCount(20);
  await timeline.getByRole('button', { name: 'Xem sự kiện tiếp theo' }).click(); await expect(timeline.locator('ol>li')).toHaveCount(21);
  expect(api.calls.at(-1)!.searchParams.has('schemaVersion')).toBe(false);
  api.state.lifecycleUnavailable = false; api.state.paged = false; api.state.lifecycle = true;
  await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click(); await expect(timeline.locator('ol>li')).toHaveCount(4);
  await expect(timeline.getByRole('status')).toHaveCount(0);
  expect(api.calls.at(-1)!.searchParams.get('schemaVersion')).toBe('PRIVATE_LINEHAUL_TRACKING_2');
  expect(api.calls.at(-1)!.searchParams.has('afterEvent')).toBe(false);
});

for (const business of [false, true]) for (const width of [1280, 390]) test((business ? 'Business' : 'Personal') + ' per-Parcel progress distinguishes partial Receiving and a subsequent physical leg at ' + width, async ({ page, context }) => {
  await page.setViewportSize({ width, height: 900 });
  const api = await setup(context, business, true); api.state.chain = 'PARTIAL'; await page.goto(api.path);
  const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  const summary = timeline.getByRole('region', { name: 'Ghi nhận gần nhất theo kiện' });
  await expect(summary).toBeVisible(); await expect(summary.locator('dt')).toHaveText(['Kiện 1', 'Kiện 2']);
  await expect(summary).toContainText('khác nhau');
  await expect(summary).toContainText('Tiếp nhận tại điểm · DEST-HUB');
  await expect(summary).toContainText('Chuyến đã đến · DEST-HUB');
  api.state.chain = 'NEXT_LEG'; await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click();
  await expect(summary).toContainText('2/2 kiện');
  await expect(summary.getByText('Tiếp nhận tại điểm · FINAL-STATION', { exact: true })).toHaveCount(2);
  await expect(summary).not.toContainText('DELIVERED');
  if (business) {
    await expect(page.getByRole('tabpanel')).not.toContainText('Chưa xác nhận In Transit hoặc Delivered.');
    await page.getByRole('tab', { name: 'Tổng quan', exact: true }).click();
    await expect(page.getByRole('tabpanel')).toContainText('lần tiếp nhận ban đầu');
    await expect(page.getByRole('tabpanel')).not.toContainText('chưa xác nhận vận chuyển hoặc giao hàng');
    await page.getByRole('tab', { name: 'Lấy hàng & Giao hàng', exact: true }).click();
    await expect(page.getByRole('tabpanel')).not.toContainText('Chưa mở Pickup hoặc chặng vận chuyển tiếp theo');
    await page.getByRole('tab', { name: 'Hành trình', exact: true }).click();
    await expect(summary).toContainText('2/2 kiện');
  }
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  api.state.status = 404; await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click();
  await expect(summary).toHaveCount(0); await expect(timeline.getByRole('alert')).toContainText('quyền truy cập');
});


for (const business of [false, true]) for (const width of [1280, 390]) test((business ? 'Business' : 'Personal') + ' Delivery projection preserves partial scope, whole-set completion and denial clearing at ' + width, async ({ page, context }) => {
  await page.setViewportSize({ width, height: 900 }); const api = await setup(context, business, true); api.state.delivery = 'PARTIAL'; await page.goto(api.path);
  const result = page.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' });
  await expect(result.locator('ol>li')).toHaveCount(1); await expect(result.getByRole('status')).toContainText('Chưa ghi nhận giao thành công cho đủ kiện'); await expect(result).not.toContainText('giao đủ tất cả');
  api.state.delivery = 'COMPLETE'; await result.getByRole('button', { name: 'Tải lại kết quả giao hàng' }).click();
  await expect(result.locator('ol>li')).toHaveCount(2); await expect(result.getByRole('status')).toContainText('giao đủ tất cả 2 kiện');
  await expect(result.locator('ol>li').nth(0)).toContainText('Kiện 1'); await expect(result.locator('ol>li').nth(1)).toContainText('Kiện 2');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.reload(); await expect(result.locator('ol>li')).toHaveCount(2);
  if (!business) {
    await page.getByRole('tab', { name: 'Chứng từ', exact: true }).click();
    const docs = page.getByRole('tabpanel');
    await expect(docs.getByRole('heading', { name: 'Nhãn vận chuyển' })).toBeVisible();
    await expect(docs).not.toContainText('Chưa có biên nhận bàn giao');
    await expect(docs.getByRole('link', { name: /POD/ })).toHaveCount(0);
    await docs.getByRole('button', { name: 'Xem hành trình và kết quả giao hàng' }).press('Enter');
    await expect(page.getByRole('tab', { name: 'Hành trình', selected: true })).toBeFocused();
    await expect(page).toHaveURL(/tab=tracking/);
    await expect(result.getByRole('status')).toContainText('giao đủ tất cả 2 kiện');
  }
  api.state.deliveryStatus = 403; await result.getByRole('button', { name: 'Tải lại kết quả giao hàng' }).click();
  await expect(result.getByRole('alert')).toContainText('Quyền xem'); await expect(result.locator('ol')).toHaveCount(0); await expect(result).not.toContainText('giao đủ tất cả');
  api.state.deliveryStatus = 200; api.state.deliveryForeign = true; await result.getByRole('button', { name: 'Tải lại kết quả giao hàng' }).click();
  await expect(result.getByRole('alert')).toBeVisible(); await expect(result.locator('ol')).toHaveCount(0); await expect(result).not.toContainText(toolsId(9999));
  api.state.deliveryForeign = false; api.state.delivery = 'UNAVAILABLE'; await result.getByRole('button', { name: 'Tải lại kết quả giao hàng' }).click(); await expect(result.getByRole('alert')).toContainText('Chưa đọc được nguồn');
  api.state.delivery = 'EMPTY'; await result.getByRole('button', { name: 'Tải lại kết quả giao hàng' }).click(); await expect(result.getByRole('alert')).toHaveCount(0); await expect(result).toContainText('Chưa có xác nhận giao hàng');
});

test('keyboard reload keeps focus in the delivery result after an authorized read', async ({ page, context }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const api = await setup(context, true, true);
  api.state.delivery = 'PARTIAL';
  await page.goto(api.path);
  const result = page.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' });
  await expect(result.locator('ol>li')).toHaveCount(1);
  const reload = result.getByRole('button', { name: 'Tải lại kết quả giao hàng' });
  api.state.delivery = 'COMPLETE';
  await reload.focus();
  await page.keyboard.press('Enter');
  await expect(result.locator('ol>li')).toHaveCount(2);
  await expect(reload).toBeFocused({ timeout: 900 });
});

test('keyboard paging keeps a reachable control after the last linehaul page', async ({ page, context }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const api = await setup(context);
  api.state.paged = true;
  await page.goto(api.path);
  const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(timeline.locator('ol>li')).toHaveCount(20);
  const next = timeline.getByRole('button', { name: 'Xem sự kiện tiếp theo' });
  await next.focus();
  await page.keyboard.press('Enter');
  await expect(timeline.locator('ol>li')).toHaveCount(21);
  await expect(next).toHaveCount(0);
  await expect(timeline.getByRole('button', { name: 'Tải lại hành trình' })).toBeFocused({ timeout: 900 });
});

test('paging completion does not steal focus moved during the read', async ({ page, context }) => {
  const api = await setup(context);
  api.state.paged = true;
  let finishPage!: () => void;
  api.state.afterEventGate = new Promise<void>(resolve => { finishPage = resolve; });
  await page.goto(api.path);
  const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(timeline.locator('ol>li')).toHaveCount(20);
  const next = timeline.getByRole('button', { name: 'Xem sự kiện tiếp theo' });
  const deliveryReload = page.getByRole('button', { name: 'Tải lại kết quả giao hàng' });
  try {
    await next.focus();
    await page.keyboard.press('Enter');
    const reload = timeline.getByRole('button', { name: 'Tải lại hành trình' });
    await expect(reload).toHaveAttribute('aria-disabled', 'true');
    await reload.focus();
    await page.keyboard.press('Enter');
    await deliveryReload.focus();
  } finally {
    finishPage();
  }
  await expect(timeline.locator('ol>li')).toHaveCount(21);
  await expect(deliveryReload).toBeFocused();
  expect(api.calls).toHaveLength(2);
});

for (const business of [false, true]) for (const width of [390, 1280]) {
  test(`${business ? 'Business' : 'Personal'} Tracking controls have visible contrast at ${width}`, async ({ page, context }) => {
    await page.setViewportSize({ width, height: 844 });
    const api = await setup(context, business);
    api.state.delivery = 'EMPTY';
    await page.goto(api.path);
    const reloads = [
      page.getByRole('button', { name: 'Tải lại hành trình', exact: true }),
      page.getByRole('button', { name: 'Tải lại kết quả giao hàng', exact: true }),
    ];
    await page.keyboard.press('Tab');
    for (const reload of reloads) {
      await expect(reload).toHaveAttribute('aria-disabled', 'false');
      await reload.focus();
      const measurement = await reload.evaluate(element => {
        const rgb = (input: string) => (input.match(/[\d.]+/g) ?? []).map(Number);
        const luminance = (channels: number[]) => {
          const channel = (n: number) => n <= 0.04045 ? n / 12.92 : ((n + 0.055) / 1.055) ** 2.4;
          return [0.2126, 0.7152, 0.0722].reduce((sum, weight, i) => sum + weight * channel(channels[i] / 255), 0);
        };
        let color = [255, 255, 255];
        for (let parent = element.parentElement; parent; parent = parent.parentElement) {
          const sample = rgb(getComputedStyle(parent).backgroundColor);
          if (sample.length >= 3 && (sample[3] === undefined || sample[3] === 1)) {
            color = sample;
            break;
          }
        }
        const style = getComputedStyle(element);
        const values = [luminance(color), luminance(rgb(style.outlineColor))];
        return { ratio: (Math.max(...values) + 0.05) / (Math.min(...values) + 0.05),
          visible: element.matches(':focus-visible') && style.outlineStyle !== 'none' && Number.parseFloat(style.outlineWidth) > 0 };
      });
      console.log(`TRACKING_FOCUS_RATIO ${business ? 'Business' : 'Personal'} ${width} ${measurement.ratio.toFixed(3)}`);
      expect(measurement.visible).toBe(true);
      expect(measurement.ratio).toBeGreaterThanOrEqual(3);
    }
  });
}

for (const business of [false, true]) test((business ? 'Business' : 'Personal') + ' clears invalid Delivery dates and recovers on reload', async ({ page, context }) => {
  const api = await setup(context, business, true);
  api.state.delivery = 'COMPLETE';
  await page.goto(api.path);
  const result = page.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' });
  const reload = result.getByRole('button', { name: 'Tải lại kết quả giao hàng' });
  await expect(result.locator('ol > li')).toHaveCount(2);
  api.state.invalidDeliveryDate = true;
  await reload.click();
  await expect(result.getByRole('alert')).toContainText('Chưa đọc được nguồn');
  await expect(result.locator('time')).toHaveCount(0);
  await expect(result).not.toContainText('giao đủ tất cả');
  api.state.invalidDeliveryDate = false;
  await reload.press('Enter');
  await expect(result.getByRole('status')).toContainText('giao đủ tất cả 2 kiện');
  await expect(result.locator('ol > li')).toHaveCount(2);
});

for (const business of [false, true]) for (const deliveryDenied of [false, true]) {
  test(`${business ? 'Business' : 'Personal'} clears both projections on ${deliveryDenied ? 'Delivery' : 'Linehaul'} access loss`, async ({ page, context }) => {
    const api = await setup(context, business, true);
    api.state.delivery = 'COMPLETE';
    await page.goto(api.path);
    const journey = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
    const delivery = page.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' });
    await expect(journey).toContainText('CURRENT-ORIGIN');
    await expect(delivery).toContainText('giao đủ tất cả 2 kiện');
    const target = deliveryDenied ? delivery : journey;
    const refresh = target.getByRole('button', { name: deliveryDenied ? 'Tải lại kết quả giao hàng' : 'Tải lại hành trình', exact: true });
    if (deliveryDenied) api.state.deliveryStatus = 403;
    else api.state.status = 404;
    await refresh.click();
    await expect(target.getByRole('alert')).toBeVisible();
    await expect(page.locator('body')).not.toContainText(/CURRENT-ORIGIN|giao đủ tất cả 2 kiện/);
    await expect(page.getByRole('button', { name: 'Lấy mã tra cứu công khai' })).toHaveCount(0);
    await expect(page.getByRole('tab', { name: 'Tổng quan', exact: true })).toHaveCount(0);
    api.state.deliveryStatus = api.state.status = 200;
    const detail = page.waitForResponse(response => new URL(response.url()).pathname === api.detail);
    await refresh.click();
    expect((await detail).status()).toBe(200);
    await expect(journey).toContainText('CURRENT-ORIGIN');
    await expect(delivery).toContainText('giao đủ tất cả 2 kiện');
    api.state.delivery = 'UNAVAILABLE';
    await delivery.getByRole('button', { name: 'Tải lại kết quả giao hàng' }).click();
    await expect(delivery.getByRole('alert')).toContainText('Chưa đọc được nguồn');
    await expect(journey).toContainText('CURRENT-ORIGIN');
  });
}

test('Personal lookup drops the denied shipment until a new authorized search', async ({ page, context }) => {
  const api = await setup(context);
  api.state.delivery = 'COMPLETE';
  await page.goto('/personal/lookup?view=tracking');
  await page.locator('#tracking-codes').fill(api.code);
  const search = page.locator('form').getByRole('button', { name: 'Tra cứu vận đơn', exact: true });
  await search.click();
  const results = page.getByRole('region', { name: 'Kết quả tra cứu' });
  const expand = results.getByRole('button', { name: 'Xem trạng thái & hành trình' });
  await expand.click();
  await expect(results).toContainText('CURRENT-ORIGIN');
  await expect(results).toContainText('giao đủ tất cả');
  api.state.status = 404;
  await results.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click();
  await expect(results.getByRole('alert')).toBeVisible();
  await expect(results).not.toContainText(/CURRENT-ORIGIN|giao đủ tất cả|SIM-A1/);
  await expect(results.getByRole('link', { name: 'Chi tiết vận đơn' })).toHaveCount(0);
  api.state.status = 200;
  await search.click();
  await expand.click();
  await expect(results).toContainText('giao đủ tất cả');
});

test('a queued successful Delivery read cannot restore a denied Business shipment', async ({ page, context }) => {
  const api = await setup(context, true, true);
  api.state.delivery = 'COMPLETE';
  await page.goto(api.path);
  const delivery = page.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' });
  const journey = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(delivery).toContainText('giao đủ tất cả 2 kiện');
  await expect(journey).toContainText('CURRENT-ORIGIN');
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/tracking?*', async route => {
    if (new URL(route.request().url()).searchParams.get('schemaVersion') !== 'PRIVATE_DELIVERY_TRACKING_1') await gate;
    await route.fallback();
  });
  api.state.status = 404;
  const later = page.waitForResponse(response => new URL(response.url()).searchParams.get('schemaVersion') === 'PRIVATE_DELIVERY_TRACKING_1');
  try {
    await journey.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click();
    await expect(journey.getByRole('status')).toContainText('Đang đọc');
    await delivery.getByRole('button', { name: 'Tải lại kết quả giao hàng' }).click();
    await expect(delivery.getByRole('status')).toContainText('Đang đọc');
  } finally {
    release();
  }
  expect((await later).status()).toBe(200);
  await expect(journey.getByRole('alert')).toContainText('quyền truy cập');
  await expect(delivery).toHaveCount(0);
  await expect(page.getByRole('tabpanel')).toHaveCount(0);
});

test('leaving the Business timeline cancels the legacy fallback after a late 503', async ({ page, context }) => {
  const api = await setup(context, true, true);
  api.state.delivery = 'COMPLETE';
  await page.goto(api.path);
  const journey = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(journey).toContainText('CURRENT-ORIGIN');
  await expect(page.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' })).toContainText('giao đủ tất cả');
  api.calls.length = 0;
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  const isLifecycle = (url: URL) => url.searchParams.get('schemaVersion') === 'PRIVATE_LINEHAUL_TRACKING_2';
  await page.route(isLifecycle, async route => {
    await gate;
    await route.fulfill({ status: 503, json: { code: 'TRACKING_SOURCE_UNAVAILABLE' } });
  }, { times: 1 });
  const requested = page.waitForRequest(item => isLifecycle(new URL(item.url())));
  const response = page.waitForResponse(item => isLifecycle(new URL(item.url())));
  try {
    await journey.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click();
    await requested;
    await page.getByRole('tab', { name: 'Tổng quan', exact: true }).click();
    await expect(journey).toHaveCount(0);
  } finally {
    release();
  }
  expect((await response).status()).toBe(503);
  // Reopen and await a fresh authorized read on the same serialized Customer session.
  await page.getByRole('tab', { name: 'Hành trình', exact: true }).click();
  await expect(journey).toContainText('CURRENT-ORIGIN');
  expect(api.calls.map(url => url.searchParams.get('schemaVersion'))).toEqual(['PRIVATE_LINEHAUL_TRACKING_2']);
});

for (const mismatch of ['parcel', 'preparation', 'station', 'obligation', 'channel', 'source reference'] as const) {
  test('Business rejects conflicting ' + mismatch + ' in the Station record before opening Tracking', async ({ page, context }) => {
    const api = await setup(context, true, true);
    api.state.managementMismatch = mismatch;
    await page.goto(api.path);
    const detail = page.locator('.om-detail');
    await expect(detail.locator('.pb-unpaid, [role=alert]').first()).toBeVisible();
    await expect(detail.locator('.pb-unpaid')).toHaveCount(0);
    await expect(detail.getByRole('alert')).toContainText('Dữ liệu vận đơn chưa khớp');
    await expect(detail.getByRole('tabpanel')).toHaveCount(0);
    expect(api.calls).toHaveLength(0);

    api.state.managementMismatch = undefined;
    await detail.getByRole('button', { name: 'Tải lại', exact: true }).click();
    await expect(detail.locator('.pb-unpaid')).toHaveText('UNPAID');
    await expect(detail.getByRole('tabpanel')).toContainText('Carrier đã tiếp nhận tại');
    await expect(detail.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' })).toContainText('CURRENT-ORIGIN');
  });
}

test('Personal rejects an intake from another Station and reloads the original Booking', async ({ page, context }) => {
  const api = await setup(context, false, true);
  api.state.wrongIntakeStation = true;
  await page.goto(api.path);
  await expect(page.locator('.sl-status')).not.toContainText('Đang tải trạng thái');
  await expect(page.locator('.sl-status')).toContainText('Trạng thái chưa tải được');
  await expect(page.getByText('OTHER-ORIGIN', { exact: false })).toHaveCount(0);
  await expect(page.getByRole('alert')).toContainText('Chưa tải được dữ liệu tiếp nhận');
  expect(api.calls).toHaveLength(0);

  api.state.wrongIntakeStation = false;
  await page.getByRole('button', { name: 'Tải lại trạng thái tiếp nhận', exact: true }).click();
  await expect(page.locator('.sl-status')).toContainText('Carrier đã nhận tại Station');
  await expect(page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' })).toContainText('CURRENT-ORIGIN');
});

test('Personal lookup never restores a previous Station receipt while rechecking access', async ({ page, context }) => {
  const api = await setup(context);
  await page.goto('/personal/lookup?view=tracking');
  await page.locator('#tracking-codes').fill(api.code);
  await page.locator('form').getByRole('button', { name: 'Tra cứu vận đơn', exact: true }).click();
  const results = page.getByRole('region', { name: 'Kết quả tra cứu' });
  const expand = results.getByRole('button', { name: 'Xem trạng thái & hành trình' });
  await expand.click();
  await expect(results).toContainText('CURRENT-ORIGIN');
  await results.getByRole('button', { name: 'Thu gọn hành trình' }).click();
  await expect(results.locator('.sl-status')).toHaveCount(0);
  const previousReads = api.calls.length;
  let finish!: () => void;
  const pending = new Promise<void>(resolve => { finish = resolve; });
  await context.route(url => url.pathname === api.detail + '/handling', async route => {
    await pending;
    await route.fulfill({ status: 404, json: { code: 'RESOURCE_NOT_FOUND' }, headers: { 'Cache-Control': 'no-store' } });
  });
  try {
    await Promise.all([page.waitForRequest(r => new URL(r.url()).pathname === api.detail + '/handling'), expand.click()]);
    await expect(results.locator('.sl-status')).toBeVisible();
    expect(await results.locator('.sl-status').innerText()).toContain('Đang tải trạng thái');
    await expect(results.locator('.sl-timeline')).toHaveCount(0);
    await expect(results.getByRole('button', { name: 'Lấy mã tra cứu công khai' })).toHaveCount(0);
  } finally { finish(); }
  await expect(results.getByRole('alert')).toBeVisible();
  await expect(results.getByRole('link', { name: 'Chi tiết vận đơn' })).toHaveCount(0);
  await expect(results.getByText(api.code, { exact: true })).toHaveCount(0);
  await expect(results).not.toContainText('CURRENT-ORIGIN');
  await expect(results).toContainText('Tra cứu lại');
  expect(api.calls).toHaveLength(previousReads);
});

for (const business of [false, true]) {
  test((business ? 'Business' : 'Personal') + ' denied sharing recheck clears private detail and retries the owning read', async ({ page, context }) => {
    const api = await setup(context, business, true);
    api.state.delivery = 'COMPLETE';
    const reference = 'APT-' + 'a'.repeat(64);
    let status = 200;
    let reads = 0;
    await context.route('**' + api.detail + '/tracking-reference', route => {
      reads++;
      return route.fulfill({ status, headers: { 'Cache-Control': 'no-store' }, json: status === 200 ? { reference }
        : { code: status === 503 ? 'PUBLIC_TRACKING_UNAVAILABLE' : 'RESOURCE_NOT_FOUND' } });
    });
    await page.goto(api.path);
    const share = page.locator('.pt-share');
    const result = page.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' });
    const issue = share.getByRole('button', { name: 'Lấy mã tra cứu công khai' });
    await expect(result).toContainText('giao đủ tất cả 2 kiện');
    for (const next of [503, business ? 403 : 404]) {
      status = 200;
      await issue.click();
      await expect(share.getByLabel('Mã tra cứu', { exact: true })).toHaveValue(reference);
      status = next;
      await share.getByRole('button', { name: 'Kiểm tra lại mã chia sẻ' }).click();
      await expect(share.locator('input, a')).toHaveCount(0);
      if (next === 503) {
        await expect(share.getByRole('status')).toContainText('Chưa lấy được mã');
        await expect(result).toContainText('giao đủ tất cả 2 kiện');
      }
    }
    await expect(page.getByRole('tabpanel')).toHaveCount(0);
    await expect(page.locator('body')).not.toContainText(/CURRENT-ORIGIN|giao đủ tất cả 2 kiện|UNPAID/);
    const retry = page.getByRole('button', { name: 'Tải lại hành trình', exact: true });
    await expect(retry).toBeFocused();
    const fresh = page.waitForResponse(r => new URL(r.url()).pathname === api.detail && r.request().method() === 'GET');
    await retry.press('Enter');
    expect((await fresh).status()).toBe(200);
    await expect(result).toContainText('giao đủ tất cả 2 kiện');
    await expect(issue).toBeVisible();
    await expect(share.locator('input, a')).toHaveCount(0);
    expect(reads).toBe(4);
  });
}

for (const read of ['handling', 'labels.pdf']) {
  test('Personal removes the complete private record on a denied ' + read + ' read', async ({ page, context }) => {
    const api = await setup(context, false, true);
    api.state.delivery = 'COMPLETE';
    await page.goto(api.path);
    await expect(page.getByRole('tabpanel')).toContainText('giao đủ tất cả 2 kiện');
    const label = read === 'labels.pdf';
    await page.getByRole('tab', { name: label ? 'Chứng từ' : 'Tổng quan', exact: true }).click();
    const action = page.getByRole('button', { name: label ? 'Tải / In nhãn' : 'Làm mới trạng thái', exact: true });
    await expect(action).toBeEnabled();
    let status = 503;
    const endpoint = api.detail + '/' + read;
    await context.route(url => url.pathname === endpoint, route => route.fulfill({
      status, json: { code: status === 503 ? 'UNAVAILABLE' : 'RESOURCE_NOT_FOUND' },
      headers: { 'Cache-Control': 'no-store' },
    }), { times: 2 });
    const attempt = async () => {
      const response = page.waitForResponse(r => new URL(r.url()).pathname === endpoint);
      await action.click();
      expect((await response).status()).toBe(status);
    };
    await attempt();
    if (label) await expect(page.getByRole('alert')).toContainText('Không thể tải nhãn');
    else await expect(page.locator('.sl-status')).toContainText('Trạng thái chưa tải được');
    await expect(page.locator('.pb-unpaid')).toHaveText('UNPAID');
    status = label ? 404 : 403;
    await attempt();
    await expect(page.getByRole('tabpanel')).toHaveCount(0);
    await expect(page.locator('.pb-unpaid')).toHaveCount(0);
    await expect(page.getByText(api.code, { exact: true })).toHaveCount(0);
    await expect(page.getByRole('tablist', { name: 'Chi tiết vận đơn' })).toHaveCount(0);
    const retry = page.getByRole('button', { name: 'Tải lại hành trình', exact: true });
    await expect(retry).toBeFocused();
    // A fresh read must precede any restoration of the detail.
    const reopened = page.waitForResponse(r => new URL(r.url()).pathname === api.detail);
    await retry.press('Enter');
    expect((await reopened).status()).toBe(200);
    await expect(page.locator('.pb-unpaid')).toHaveText('UNPAID');
  });
}

for (const business of [false, true]) {
  test((business ? 'Business' : 'Personal') + ' keyboard sharing keeps one request and reaches the manual copy fallback', async ({ page, context }) => {
    const api = await setup(context, business, true);
    await page.setViewportSize({ width: business ? 390 : 1280, height: 844 });
    await page.addInitScript(() => {
      Object.defineProperty(navigator, 'clipboard', { value: {
        writeText: async () => { throw new DOMException('Clipboard blocked', 'NotAllowedError'); },
      } });
    });
    const reference = 'APT-' + 'a'.repeat(64);
    let finish!: () => void;
    const pending = new Promise<void>(resolve => { finish = resolve; });
    let reads = 0;
    await context.route('**' + api.detail + '/tracking-reference', async route => {
      reads++;
      await pending;
      await route.fulfill({ status: 200, headers: { 'Cache-Control': 'no-store' }, json: { reference } });
    });
    await page.goto(api.path);
    const share = page.locator('.pt-share');
    const request = share.getByRole('button').first();
    await request.focus();
    try {
      await page.keyboard.press('Enter');
      await expect(request).toHaveText('Đang lấy mã…');
      await expect(request).toBeFocused();
      await page.keyboard.press('Enter');
      await page.keyboard.press('Space');
    } finally { finish(); }
    const code = share.getByLabel('Mã tra cứu', { exact: true });
    await expect(code).toHaveValue(reference);
    await expect(request).toBeFocused();
    await page.keyboard.press('Tab');
    await expect(code).toBeFocused();
    await page.keyboard.press('Tab');
    await expect(share.getByRole('button', { name: 'Sao chép mã', exact: true })).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(share.getByRole('status')).toContainText('sao chép thủ công');
    await page.keyboard.press('Shift+Tab');
    await expect(code).toBeFocused();
    expect(await code.evaluate((el: HTMLInputElement) =>
      el.selectionStart === 0 && el.selectionEnd === el.value.length)).toBe(true);
    expect(reads).toBe(1);
  });
}

for (const business of [false, true]) {
  test((business ? 'Business' : 'Personal') + ' rejects a mismatched quoted parcel before opening Tracking', async ({ page, context }) => {
    const api = await setup(context, business, true);
    api.state.wrongQuotedLength = true;
    await page.goto(api.path);
    const journey = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
    const error = page.getByRole('alert');
    await expect(journey.or(error).first()).toBeVisible();
    await expect(journey).toHaveCount(0);
    await expect(error).toBeVisible();
    expect(api.calls).toHaveLength(0);

    api.state.wrongQuotedLength = false;
    await page.getByRole('button', { name: business ? 'Tải lại' : 'Tải lại chi tiết vận đơn', exact: true }).click();
    await expect(journey).toContainText('CURRENT-ORIGIN');
    expect(api.calls).toHaveLength(1);
  });
}

test('Personal blocks a different shipment code before Tracking and recovers by reloading its own details', async ({ page, context }) => {
  const api = await setup(context, false, true);
  api.state.wrongShipmentCode = true;
  await page.goto(api.path);
  const journey = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  const error = page.getByRole('alert');
  await expect(journey.or(error).first()).toBeVisible();
  await expect(journey).toHaveCount(0);
  await expect(error).toBeVisible();
  await expect(page.getByText('AP-SIM-' + toolsId(7890).replaceAll('-', ''), { exact: false })).toHaveCount(0);
  expect(api.calls).toHaveLength(0);

  api.state.wrongShipmentCode = false;
  await page.getByRole('button', { name: 'Tải lại chi tiết vận đơn', exact: true }).click();
  await expect(journey).toContainText('CURRENT-ORIGIN');
  expect(api.calls).toHaveLength(1);
});

for (const width of [1280, 390]) test('Personal Pickup Station receipt renders with null booked Drop-off at ' + width, async ({ page, context }) => {
  // Presentation fixture only. Genuine Pickup receipt/custody is verified separately in PG.
  await page.setViewportSize({ width, height: 900 });
  const api = await setup(context, false, true, true);
  for (let read = 0; read < 2; read++) {
    if (read === 0) await page.goto(api.path); else await page.reload();
    await expect(page.getByRole('tabpanel').locator(':scope > ol.sl-timeline')).toContainText('Carrier tiếp nhận tại Station');
    await expect(page.getByRole('tabpanel').locator(':scope > ol.sl-timeline')).toContainText('PICKUP-STATION');
    await expect(page.locator('.pb-shipment-heading')).toContainText('UNPAID');
    await expect(page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' }).locator('ol>li')).toHaveCount(1);
    await expect(page.getByRole('alert').filter({ hasText: 'Chưa tải được dữ liệu tiếp nhận' })).toHaveCount(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
});
