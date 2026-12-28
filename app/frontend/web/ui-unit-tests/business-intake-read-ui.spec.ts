import { test, expect, type BrowserContext, type Page } from '@playwright/test';
import { businessToolsFixture, toolsContext, toolsDraft, toolsItem, toolsPage, toolsId } from './support/business-tools-fixture';
import type { PilotHandling } from '../src/customer/client';

// A missing fixture falls through to a resource denial (404), which correctly
// clears the entire detail. Here the Shipment is authorized but feeds are offline.
async function unavailableTracking(context: BrowserContext, base: string, id: string) {
  await context.route(url => url.pathname === base + '/shipments/' + id + '/tracking', route => {
    const request = route.request();
    expect(request.method()).toBe('GET');
    expect(request.headers().authorization).toContain('Bearer ');
    const schema = new URL(request.url()).searchParams.get('schemaVersion');
    expect([null, 'PRIVATE_LINEHAUL_TRACKING_2', 'PRIVATE_DELIVERY_TRACKING_1']).toContain(schema);
    return route.fulfill({ status: 503, headers: { 'Cache-Control': 'no-store' }, json: { code: 'TRACKING_SOURCE_UNAVAILABLE' } });
  });
}

async function expectUnavailableTracking(page: Page) {
  await expect(page.getByRole('alert').filter({ hasText: 'Chưa tải được nguồn hành trình' })).toBeVisible();
  await expect(page.getByRole('alert').filter({ hasText: 'Chưa đọc được nguồn xác nhận giao hàng' })).toBeVisible();
}

for (const width of [1280, 390]) {
  test('Business sharing retains Org scope and clears denied reference at width ' + width, async ({ page, context }) => {
    await businessToolsFixture(context);const item=toolsItem(),shipment=item.record.shipment;
    const handling: PilotHandling={shipmentId:shipment.id,state:'AT_STATION',version:1,parcels:shipment.parcels.map(p=>({parcelId:p.id,parcelNumber:p.parcelNumber,barcode:'AP-P-'+p.id.replaceAll('-',''),state:'AT_STATION'})),events:[{id:toolsId(500),type:'CARRIER_ACCEPTED_AT_STATION',stationCode:shipment.quote.route.dropOffCode,occurredAt:shipment.createdAt,provenance:'SIMULATION'}],labelAvailable:true,simulation:true};
    const data={...toolsPage([item]),schemaVersion:'ORGANIZATION_MANAGEMENT_2',summary:{...toolsPage([item]).summary,waitingForHandover:'0'},items:[{...item,status:'AT_STATION',handling}]};
    const base='/api/v1/merchant-organizations/'+toolsContext.organizationId,reference='APT-'+'d'.repeat(64);let denied=false,reads=0;
    await context.route('**/api/v1/**',async route=>{
      const path=new URL(route.request().url()).pathname,headers={'Cache-Control':'no-store'};
      if(path===base+'/shipments'&&new URL(route.request().url()).searchParams.get('view')==='management')return route.fulfill({json:data,headers});
      if(path===base+'/shipments/'+shipment.id)return route.fulfill({json:item.record,headers:{...headers,ETag:'"v1"'}});
      if(path===base+'/shipment-preparations/'+shipment.preparationId)return route.fulfill({json:{...toolsDraft(),state:'BOOKED',version:2,updatedAt:shipment.createdAt,allowedActions:[]},headers:{...headers,ETag:'"v2"'}});
      if(path===base+'/shipments/'+shipment.id+'/internal-history')return route.fulfill({json:{items:[],page:0,size:20,hasNext:false},headers});
      if(path===base+'/shipments/'+shipment.id+'/tracking-reference'){
        reads++;expect(route.request().method()).toBe('GET');expect(route.request().headers().authorization).toContain('Bearer ');
        return route.fulfill({status:denied?404:200,json:denied?{code:'RESOURCE_NOT_FOUND'}:{reference},headers:{'Cache-Control':'no-store'}});
      }
      return route.fallback();
    });
    await unavailableTracking(context, base, shipment.id);
    await page.setViewportSize({width,height:900});await page.goto('/merchant/'+toolsContext.organizationId+'/shipments/'+shipment.id+'?tab=tracking');
    await expect(page.locator('.pb-shipment-heading')).toContainText('Đã tiếp nhận tại Station');
    await expectUnavailableTracking(page);
    const share=page.locator('.pt-share');await share.getByRole('button',{name:'Lấy mã tra cứu công khai',exact:true}).click();
    await expect(share.getByLabel('Mã tra cứu',{exact:true})).toHaveValue(reference);
    await expect(share.getByRole('link',{name:'Mở trang tra cứu',exact:true})).toHaveAttribute('href',new URL('/tracking#'+reference,page.url()).href);
    await expect(page.locator('.pb-shipment-heading')).toContainText('UNPAID');expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
    denied=true;await share.getByRole('button',{name:'Kiểm tra lại mã chia sẻ',exact:true}).click();
    await expect(page.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' }).getByRole('alert')).toContainText('quyền xem hành trình');
    await expect(page.getByRole('tabpanel')).toHaveCount(0);
    await expect(share.locator('input')).toHaveCount(0);await expect(share.getByRole('link')).toHaveCount(0);expect(reads).toBe(2);
  });
}

/** Intercepted presentation regression only; never evidence of Carrier acceptance. */
async function merchantDetail(context: BrowserContext, phase: 'accepted' | 'waiting' | 'legacy') {
  const api = await businessToolsFixture(context), item = toolsItem(), shipment = item.record.shipment;
  const handling: PilotHandling = { shipmentId: shipment.id, state: 'AT_STATION', version: 1, parcels: shipment.parcels.map(p => ({ parcelId: p.id, parcelNumber: p.parcelNumber, barcode: 'AP-P-' + p.id.replaceAll('-', ''), state: 'AT_STATION' })), events: [{ id: toolsId(500), type: 'CARRIER_ACCEPTED_AT_STATION', stationCode: shipment.quote.route.dropOffCode, occurredAt: shipment.createdAt, provenance: 'SIMULATION' }], labelAvailable: true, simulation: true };
  const original = toolsPage([item]);
  const waiting: PilotHandling = {
    ...handling, state: 'WAITING_FOR_HANDOVER', version: 0, events: [],
    parcels: handling.parcels.map(p => ({ ...p, state: 'NOT_ACCEPTED' })),
  };
  const data = phase === 'legacy' ? original : {
    ...original, schemaVersion: 'ORGANIZATION_MANAGEMENT_2',
    summary: { ...original.summary, waitingForHandover: phase === 'accepted' ? '0' : '1' },
    items: [phase === 'accepted' ? { ...item, status: 'AT_STATION', handling } : { ...item, handling: waiting }],
  };
  const base = '/api/v1/merchant-organizations/' + toolsContext.organizationId;
  await context.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url()), path = url.pathname;
    const reply = (body: unknown, etag?: string) => route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ...(etag ? { ETag: etag } : {}) }, body: JSON.stringify(body) });
    if (path === base + '/shipments' && url.searchParams.get('view') === 'management') {
      expect(route.request().headers().accept).toBe('application/vnd.argopost.business-management.v2+json'); return reply(data);
    }
    if (path === base + '/shipments/' + shipment.id) return reply(item.record, '"v1"');
    if (path === base + '/shipment-preparations/' + shipment.preparationId) return reply({ ...toolsDraft(), state: 'BOOKED', version: 2, updatedAt: shipment.createdAt, allowedActions: [] }, '"v2"');
    if (path === base + '/shipments/' + shipment.id + '/internal-history') return reply({ items: [], page: 0, size: 20, hasNext: false });
    return route.fallback();
  });
  await unavailableTracking(context, base, shipment.id);
  return { api, item, shipment, path: '/merchant/' + toolsContext.organizationId + '/shipments/' + shipment.id };
}

for (const [phase, label] of [
  ['accepted', 'Đã tiếp nhận tại Station'],
  ['waiting', 'Chưa tiếp nhận'],
  ['legacy', 'Chưa có thông tin tiếp nhận'],
] as const) {
  test('Merchant lookup and labels respect intake evidence: ' + phase, async ({ page, context }) => {
    const { shipment } = await merchantDetail(context, phase);
    const root = '/merchant/' + toolsContext.organizationId;
    await page.goto(root + '/lookup');
    await page.getByLabel('Danh sách mã', { exact: true }).fill(shipment.code);
    await page.getByRole('button', { name: 'Tra cứu', exact: true }).click();
    await expect(page.locator('.bst-match').getByText(label, { exact: true })).toBeVisible();
    await page.goto(root + '/labels');
    const row = page.getByRole('row').filter({ hasText: shipment.code });
    await expect(row.getByText(label, { exact: true })).toBeVisible();
    await expect(row).not.toContainText('Chờ bàn giao');
  });
}

test('Merchant detail renders current Station event without rewriting Booking or UNPAID', async ({ page, context }) => {
  const { api, item, shipment, path } = await merchantDetail(context, 'accepted');
  await page.goto(path);
  await expect(page.locator('.pb-shipment-heading')).toContainText('Đã tiếp nhận tại Station');
  await expect(page.locator('.pb-shipment-heading')).toContainText('UNPAID');
  await page.getByRole('tab', { name: 'Hành trình', exact: true }).click();
  await expectUnavailableTracking(page);
  await expect(page.getByRole('tabpanel')).toContainText('Carrier đã tiếp nhận tại SIM-DROP-A1');
  await expect(page.getByRole('tabpanel')).not.toContainText('Chưa có sự kiện Carrier');
  await page.getByRole('tab', { name: 'Lấy hàng & Giao hàng', exact: true }).click();
  await expect(page.getByRole('tabpanel')).toContainText('Đã có sự kiện tiếp nhận đủ kiện');
  expect(shipment.carrierState).toBe('NOT_ACCEPTED'); expect(item.record.obligation.state).toBe('UNPAID');
  expect(api.calls.filter(c => c.method !== 'GET' && !c.path.endsWith('/refresh') && !c.path.endsWith('/csrf'))).toEqual([]);
});

for (const width of [390, 1280]) {
  test('Business after intake shows receipt time and opens the journey without a second drop-off at ' + width, async ({ context, page }) => {
    const { path, shipment } = await merchantDetail(context, 'accepted');
    await page.setViewportSize({ width, height: 840 });
    await page.goto(path + '?tab=handover');
    const panel = page.getByRole('tabpanel');
    await expect(panel).toContainText('Đã có sự kiện tiếp nhận đủ kiện');
    await expect(panel).not.toContainText('In nhãn và dán');
    await expect(panel).toContainText('Không cần bàn giao lại');
    await expect(panel.locator('time')).toHaveAttribute('datetime', shipment.createdAt);
    await expect(panel).toContainText(shipment.quote.route.dropOffCode);
    const journey = panel.getByRole('button', { name: 'Xem hành trình và kết quả giao hàng' });
    await journey.focus();
    await page.keyboard.press('Enter');
    const tab = page.getByRole('tab', { name: 'Hành trình', exact: true });
    await expect(tab).toBeFocused();
    await expect(tab).toHaveAttribute('aria-selected', 'true');
    await expect(page).toHaveURL(path + '?tab=tracking');
    await expectUnavailableTracking(page);
    await expect(panel).toContainText('Carrier đã tiếp nhận tại');
    await expect(page.locator('.pb-shipment-heading')).toContainText('UNPAID');
  });
}

for (const phase of ['waiting', 'legacy'] as const) {
  test('Business only gives packing instructions with a current waiting record: ' + phase, async ({ context, page }) => {
    const { path } = await merchantDetail(context, phase);
    await page.goto(path + '?tab=handover');
    const panel = page.getByRole('tabpanel');
    await expect(panel).toBeVisible();
    await expect(panel.locator('time')).toHaveCount(0);
    await expect(panel).not.toContainText('Không cần bàn giao lại');
    if (phase === 'waiting') {
      await expect(panel).toContainText('In nhãn và dán đúng mã');
      await expect(panel).toContainText('Chuẩn bị bàn giao');
    } else {
      await expect(panel).not.toContainText('In nhãn và dán');
      await expect(panel).not.toContainText('Chuẩn bị bàn giao');
      await expect(panel).toContainText('Chưa có thông tin tiếp nhận chi tiết');
    }
  });
}
