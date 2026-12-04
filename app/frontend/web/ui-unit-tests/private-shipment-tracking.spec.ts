import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
import { businessToolsFixture, toolsItem, toolsPage, toolsDraft, toolsContext, toolsId } from './support/business-tools-fixture';
import { managementFixture } from './support/management-fixture';
import type { PilotHandling } from '../src/customer/client';

/** Explicit intercepted presentation fixtures, not genuine handover/runtime proof. */
async function setup(context: BrowserContext, business = false) {
  await businessToolsFixture(context);
  const personal = managementFixture(new URLSearchParams(), 1).items[0].record;
  const record = business ? toolsItem().record : personal, shipment = record.shipment;
  const handling: PilotHandling = { shipmentId: shipment.id, state: 'AT_STATION', version: 1, parcels: shipment.parcels.map(p => ({ parcelId: p.id, parcelNumber: p.parcelNumber, barcode: 'AP-P-' + p.id.replaceAll('-', ''), state: 'AT_STATION' })), events: [{ id: toolsId(890), type: 'CARRIER_ACCEPTED_AT_STATION', stationCode: shipment.quote.route.dropOffCode, occurredAt: shipment.createdAt, provenance: 'SIMULATION' }], labelAvailable: true, simulation: true };
  const base = business ? '/api/v1/merchant-organizations/' + toolsContext.organizationId : '/api/v1/customer';
  const state = { status: 200, foreign: false, paged: false }, calls: URL[] = [];
  const event = (n: number) => ({ id: toolsId(900 + n), type: 'HANDOVER_CONFIRMED', occurredAt: '2026-12-04T01:00:00Z', siteCode: 'CURRENT-ORIGIN', parcelIds: [state.foreign ? toolsId(9999) : shipment.parcels[0].id] });
  await context.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url()), path = url.pathname;
    const reply = (json: unknown, status = 200, etag?: string) => route.fulfill({ status, json, headers: { 'Cache-Control': 'no-store', ...(etag ? { ETag: etag } : {}) } });
    if (path === base + '/shipments/' + shipment.id + '/tracking') {
      expect(route.request().method()).toBe('GET'); calls.push(url);
      if (state.status !== 200) return reply({ code: state.status === 404 ? 'RESOURCE_NOT_FOUND' : 'TRACKING_SOURCE_UNAVAILABLE' }, state.status);
      const after = url.searchParams.get('afterEvent'), events = state.paged ? after ? [event(21)] : Array.from({ length: 20 }, (_, i) => event(i)) : [event(0)];
      return reply({ schemaVersion: 'PRIVATE_LINEHAUL_TRACKING_1', shipmentId: shipment.id, events, nextEventId: state.paged && !after ? events.at(-1)!.id : null });
    }
    if (path === base + '/shipments/' + shipment.id) return reply(record, 200, '"v1"');
    if (path === base + '/shipments/' + shipment.id + '/handling') return reply(handling);
    if (business && path === base + '/shipments') {
      const item = { ...toolsItem(), status: 'AT_STATION' as const, handling }, data = toolsPage([item]);
      data.schemaVersion = 'ORGANIZATION_MANAGEMENT_2'; data.summary.waitingForHandover = '0'; return reply(data);
    }
    if (business && path === base + '/shipment-preparations/' + toolsItem().record.shipment.preparationId) return reply({ ...toolsDraft(), state: 'BOOKED', version: 2, allowedActions: [] }, 200, '"v2"');
    return route.fallback();
  });
  return { state, calls, path: (business ? '/merchant/' + toolsContext.organizationId : '/personal') + '/shipments/' + shipment.id + '?tab=tracking' };
}
for (const business of [false, true]) for (const width of [1280, 390]) test((business ? 'Business' : 'Personal') + ' genuine-source-shaped timeline preserves Station history and responsive Parcel mapping at ' + width, async ({ page, context }) => {
  await page.setViewportSize({ width, height: 900 }); const api = await setup(context, business); await page.goto(api.path);
  const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(timeline.getByText('Đã bàn giao cho tài xế tại CURRENT-ORIGIN', { exact: true })).toBeVisible();
  await expect(timeline).toContainText('Kiện 1'); await expect(timeline).toContainText('không xác nhận đã khởi hành');
  await expect(page.getByRole('tabpanel').getByText(/Carrier (tiếp nhận tại Station|đã tiếp nhận tại)/).first()).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.reload(); await expect(timeline.locator('ol>li')).toHaveCount(1); expect(api.calls.length).toBe(2);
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
  api.state.status = 200; api.state.foreign = true; await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click(); await expect(timeline.getByRole('alert')).toBeVisible(); await expect(timeline.locator('ol')).toHaveCount(0); await expect(timeline).not.toContainText(toolsId(9999));
});
test('event paging appends stable facts without duplicates and reload resets the cursor', async ({ page, context }) => {
  const api = await setup(context); api.state.paged = true; await page.goto(api.path); const timeline = page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' });
  await expect(timeline.locator('ol>li')).toHaveCount(20); await timeline.getByRole('button', { name: 'Xem sự kiện tiếp theo' }).click(); await expect(timeline.locator('ol>li')).toHaveCount(21);
  expect(api.calls[1].searchParams.get('afterEvent')).toBe(toolsId(919)); expect(api.calls[1].searchParams.has('after')).toBe(false);
  await timeline.getByRole('button', { name: 'Tải lại hành trình', exact: true }).click(); await expect(timeline.locator('ol>li')).toHaveCount(20); expect(api.calls[2].searchParams.has('afterEvent')).toBe(false);
});
