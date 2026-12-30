import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
import { businessToolsFixture, toolsAccount, toolsContext, toolsId } from './support/business-tools-fixture';

/** Intercepted UI/transport fixtures, not genuine source, IAM or runtime proof. */
async function setup(context:BrowserContext,business=false){
  await businessToolsFixture(context);
  const base=business?'/api/v1/merchant-organizations/'+toolsContext.organizationId:'/api/v1/customer';
  const scope={ownerKind:business?'BUSINESS':'PERSONAL',accountId:toolsAccount,organizationId:business?toolsContext.organizationId:null};
  const state={malformedType:false,ready:true,denied:false,foreign:false,unknownRead:false,total:1,readAt:null as string|null};
  const calls:{method:string;path:string}[]=[];
  const readIds = new Set<string>();
  const notice=(index=0)=>({id:toolsId(950+index),shipmentId:toolsId(index?2000+index:951),type:state.malformedType ? ['DELIVERY_COMPLETED'] : 'HANDOVER',publishedAt:'2026-12-04T00:00:00Z',readAt:state.readAt ?? (readIds.has(toolsId(950+index)) ? '2026-12-04T00:01:00Z' : null)});
  await context.route('**/api/v1/**',async route=>{
    const request=route.request(),url=new URL(request.url()),path=url.pathname;
    if(!path.startsWith(base+'/shipment-notices'))return route.fallback();
    calls.push({method:request.method(),path});
    const envelope=(field:string,value:unknown)=>({schemaVersion:'SHIPMENT_NOTICES_1',scope:state.foreign?{...scope,accountId:toolsId(999)}:scope,[field]:value});
    const reply=(json:unknown,status=200)=>route.fulfill({status,json,headers:{'Cache-Control':'no-store'}});
    if(state.denied)return reply({code:'RESOURCE_NOT_FOUND'},404);
    if(path.endsWith('/capability'))return reply(envelope('state',state.ready?'READY':'SOURCE_NOT_READY'));
    if(path.endsWith('/unread-count'))return reply(envelope('unread',state.readAt?'0':String(state.total - readIds.size)));
    if(path.endsWith('/read')){
      expect(request.method()).toBe('POST');expect(request.postData()).toBeNull();expect(request.headers()['x-csrf-token']).toBeTruthy();
      const id = path.split('/').at(-2);
      const index = Array.from({ length: state.total }, (_, i) => toolsId(950 + i)).findIndex(value => value === id);
      expect(index).toBeGreaterThanOrEqual(0);
      readIds.add(toolsId(950 + index));
      if (state.unknownRead) return route.abort('failed');
      return reply(envelope('notice', notice(index)));
    }
    expect(url.searchParams.get('size')).toBe('20');const page=Number(url.searchParams.get('page')??0);return reply(envelope('notices',{items:Array.from({length:state.total},(_,i)=>notice(i)).slice(page*20,page*20+20),page,size:20,hasNext:state.total>(page+1)*20}));
  });
  return {state,calls,path:business?'/merchant/'+toolsContext.organizationId+'/notifications':'/personal/notifications',shipmentPath:(business?'/merchant/'+toolsContext.organizationId:'/personal')+'/shipments/'+toolsId(951)+'?tab=tracking'};
}
for(const business of [false,true])for(const width of [1280,390]){
  test((business?'Business':'Personal')+' notice center reads and persists acknowledgement at width '+width,async({page,context})=>{
    const api=await setup(context,business);await page.setViewportSize({width,height:900});await page.goto(api.path);
    const center=page.locator('.sn-center');await expect(center.getByRole('heading',{name:'Đã ghi nhận bàn giao vận chuyển',exact:true})).toBeVisible();
    await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 1');await expect(center.getByRole('link',{name:'Xem hành trình',exact:true})).toHaveAttribute('href',api.shipmentPath);
    await expect(center.getByRole('link',{name:'Hỗ trợ vận đơn',exact:true})).toHaveAttribute('href',api.shipmentPath.replace('tab=tracking', 'tab=support'));
    await center.getByRole('button',{name:'Đánh dấu đã đọc',exact:true}).click();await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 0');
    await expect(center.getByRole('button',{name:'Đánh dấu đã đọc',exact:true})).toHaveCount(0);await expect(center.getByText('Đã đọc',{exact:true})).toBeVisible();
    await page.reload();await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 0');
    expect(api.calls.filter(c=>c.method==='POST')).toHaveLength(1);expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
    await expect(center).not.toContainText(toolsAccount);await expect(center).not.toContainText(toolsId(951));
  });
}
for (const business of [false, true]) {
  test((business ? 'Business' : 'Personal') + ' rejects a malformed delivery notice and recovers on reload', async ({ page, context }) => {
    const api = await setup(context, business);
    api.state.malformedType = true;
    await page.setViewportSize({ width: business ? 390 : 1280, height: 900 });
    await page.goto(api.path);
    const center = page.locator('.sn-center');
    await expect(center.getByRole('alert')).toBeVisible();
    await expect(center.locator('.sn-list')).toHaveCount(0);
    await expect(center.getByRole('alert')).toHaveText('Chưa tải được thông báo vận đơn. Hãy chọn “Tải lại thông báo” để thử lại.');
    await expect(center.getByRole('button', { name: 'Tải lại thông báo' })).toBeEnabled();
    await expect(center.getByRole('link', { name: 'Xem hành trình' })).toHaveCount(0);
    await expect(center.getByRole('button', { name: 'Đánh dấu đã đọc' })).toHaveCount(0);
    api.state.malformedType = false;
    await center.getByRole('button', { name: 'Tải lại thông báo' }).click();
    await expect(center.getByRole('link', { name: 'Xem hành trình' })).toHaveAttribute('href', api.shipmentPath);
    expect(api.calls.filter(call => call.method === 'POST')).toHaveLength(0);
  });
}
test('source unavailable has no successful empty inbox or fabricated zero badge',async({page,context})=>{
  const api=await setup(context);api.state.ready=false;await page.goto(api.path);
  const center=page.locator('.sn-center');await expect(center.getByRole('heading',{name:'Nguồn thông báo chưa sẵn sàng',exact:true})).toBeVisible();
  await expect(center.locator('.sn-unread')).toHaveCount(0);await expect(center.getByText('Chưa có thông báo vận đơn được phép xem trên trang này.',{exact:true})).toHaveCount(0);await expect(page.locator('.sn-count')).toHaveCount(0);
  expect(api.calls.every(c=>c.path.endsWith('/capability'))).toBe(true);
});
test('denial after a valid Business inbox clears the previous private notice and unread badge',async({page,context})=>{
  const api=await setup(context,true);await page.goto(api.path);const center=page.locator('.sn-center');await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 1');
  api.state.denied=true;await center.getByRole('button',{name:'Tải lại thông báo',exact:true}).click();await expect(center.getByRole('alert')).toContainText('Quyền truy cập');
  await expect(center.locator('.sn-list')).toHaveCount(0);await expect(center.locator('.sn-unread')).toHaveCount(0);await expect(page.locator('.sn-count')).toHaveCount(0);
});
test('foreign response scope cannot be rendered as an authorized Personal inbox',async({page,context})=>{
  const api=await setup(context);api.state.foreign=true;await page.goto(api.path);const center=page.locator('.sn-center');await expect(center.getByRole('alert')).toBeVisible();
  await expect(center.locator('.sn-list')).toHaveCount(0);await expect(center).not.toContainText(toolsId(999));await expect(page.locator('.sn-count')).toHaveCount(0);
});
test('unknown read outcome is recovered by read-only reload without a second POST',async({page,context})=>{
  const api=await setup(context);await page.goto(api.path);const center=page.locator('.sn-center');await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 1');
  api.state.unknownRead=true;await center.getByRole('button',{name:'Đánh dấu đã đọc',exact:true}).click();await expect(center.getByRole('alert')).toBeVisible();
  await expect(center.getByRole('alert')).toHaveText('Chưa rõ thao tác đánh dấu đã đọc có thành công hay không. Chọn “Tải lại thông báo” để kiểm tra.');
  await expect(center.getByRole('button', { name: 'Đánh dấu đã đọc' })).toHaveCount(0);
  expect(api.calls.filter(c=>c.method==='POST')).toHaveLength(1);await center.getByRole('button',{name:'Tải lại thông báo',exact:true}).click();
  await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 0');expect(api.calls.filter(c=>c.method==='POST')).toHaveLength(1);
});
test('Business inbox paging preserves exact page20 and current scope without mutation',async({page,context})=>{
  const api=await setup(context,true);api.state.total=21;await page.goto(api.path);const center=page.locator('.sn-center');
  await expect(center.locator('.sn-list>li')).toHaveCount(20);await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 21');
  await center.getByRole('button',{name:'Trang tiếp',exact:true}).click();await expect(center.locator('.sn-list>li')).toHaveCount(1);await expect(center.getByText('Trang 2',{exact:true})).toBeVisible();
  await expect(center.getByRole('button',{name:'Trang tiếp',exact:true})).toBeDisabled();await center.getByRole('button',{name:'Trang trước',exact:true}).click();await expect(center.locator('.sn-list>li')).toHaveCount(20);
  expect(api.calls.filter(c=>c.method!=='GET')).toHaveLength(0);
});

for (const business of [false, true]) {
  test(`${business ? 'Business' : 'Personal'} distinguishes repeated notice actions even at the same timestamp`, async ({ page, context }) => {
    const api = await setup(context, business);
    api.state.total = 21;
    await page.setViewportSize({ width: business ? 390 : 1280, height: 844 });
    await page.goto(api.path);
    const center = page.locator('.sn-center');
    const items = center.getByRole('listitem');
    await expect(items).toHaveCount(20);
    const checkItem = async (index: number, ordinal: number) => {
      const item = items.nth(index);
      const time = await item.locator('time').innerText();
      const description = `Thông báo ${ordinal}. Đã ghi nhận bàn giao vận chuyển Khả dụng trong ứng dụng từ ${time} Chưa đọc`;
      await expect(item.getByRole('link', { name: 'Xem hành trình', exact: true })).toHaveAccessibleDescription(description);
      await expect(item.getByRole('button', { name: 'Đánh dấu đã đọc', exact: true })).toHaveAccessibleDescription(description);
    };
    await checkItem(0, 1);
    await checkItem(1, 2);
    await center.getByRole('button', { name: 'Trang tiếp', exact: true }).click();
    await expect(items).toHaveCount(1);
    await checkItem(0, 21);
    expect(api.calls.every(call => call.method === 'GET')).toBe(true);
  });
}

test('keyboard acknowledgement restores focus to the same notice journey', async ({ page, context }) => {
  const api = await setup(context);
  await page.goto(api.path);
  const center = page.locator('.sn-center');
  const mark = center.getByRole('button', { name: 'Đánh dấu đã đọc', exact: true });
  await mark.focus();
  await page.keyboard.press('Enter');
  await expect(center.getByText('Đã đọc', { exact: true })).toBeVisible();
  await expect(center.getByRole('link', { name: 'Xem hành trình', exact: true })).toBeFocused();
  expect(api.calls.filter(call => call.method === 'POST')).toHaveLength(1);
});

test('keyboard Pagination focuses the available control at each boundary', async ({ page, context }) => {
  const api = await setup(context, true);
  api.state.total = 21;
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(api.path);
  const center = page.locator('.sn-center');
  const next = center.getByRole('button', { name: 'Trang tiếp', exact: true });
  const previous = center.getByRole('button', { name: 'Trang trước', exact: true });
  await next.focus();
  await page.keyboard.press('Enter');
  await expect(center.getByText('Trang 2', { exact: true })).toBeVisible();
  await expect(previous).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(center.getByText('Trang 1', { exact: true })).toBeVisible();
  await expect(next).toBeFocused();
  expect(api.calls.every(call => call.method === 'GET')).toBe(true);
});

for (const [business, width] of [[false, 390], [true, 1280]] as const) {
  test(`${business ? 'Business' : 'Personal'} Notice controls have visible contrast at ${width}`, async ({ page, context }) => {
    await page.setViewportSize({ width, height: 844 });
    const api = await setup(context, business);
    api.state.total = 21;
    await page.goto(api.path);
    const center = page.locator('.sn-center');
    await expect(center.locator('.sn-list > li')).toHaveCount(20);
    await page.keyboard.press('Tab');
    const controls = [page.locator('.sn-entry'), center.getByRole('button', { name: 'Tải lại thông báo', exact: true }),
      center.getByRole('link', { name: 'Xem hành trình', exact: true }).first(),
      center.getByRole('button', { name: 'Đánh dấu đã đọc', exact: true }).first(),
      center.getByRole('button', { name: 'Trang tiếp', exact: true })];
    for (const control of controls) {
      await control.focus();
      const focus = await control.evaluate(element => {
        const rgb = (value: string) => (value.match(/[\d.]+/g) ?? []).map(Number);
        const luminance = (values: number[]) => [0.2126, 0.7152, 0.0722].reduce((sum, weight, index) => {
          const channel = values[index] / 255;
          return sum + weight * (channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4);
        }, 0);
        let surface = [255, 255, 255];
        for (let parent = element.parentElement; parent; parent = parent.parentElement) {
          const background = rgb(getComputedStyle(parent).backgroundColor);
          if (background.length >= 3 && (background[3] === undefined || background[3] === 1)) {
            surface = background;
            break;
          }
        }
        const style = getComputedStyle(element);
        const levels = [luminance(surface), luminance(rgb(style.outlineColor))];
        return { visible: element.matches(':focus-visible') && style.outlineStyle !== 'none' && parseFloat(style.outlineWidth) > 0,
          contrast: (Math.max(...levels) + 0.05) / (Math.min(...levels) + 0.05) };
      });
      console.log(`NOTICE_FOCUS_RATIO ${business ? 'Business' : 'Personal'} ${width} ${focus.contrast.toFixed(3)}`);
      expect(focus.visible).toBe(true);
      expect(focus.contrast).toBeGreaterThanOrEqual(3);
    }
  });
}

for (const business of [false, true]) {
  test(`${business ? 'Business' : 'Personal'} keeps the header and inbox unread counts in sync when paging`, async ({ page, context }) => {
    const api = await setup(context, business);
    api.state.total = 21;
    await page.setViewportSize({ width: business ? 390 : 1280, height: 844 });
    await page.goto(api.path);
    const center = page.locator('.sn-center');
    const entry = page.locator('.sn-entry');
    await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 21');
    await expect(entry.locator('.sn-count')).toHaveText('21');

    const reads = () => api.calls.filter(call => call.path.endsWith('/unread-count')).length;
    const before = reads();
    // Another session read the notices while this page was open.
    api.state.readAt = '2026-12-04T00:01:00Z';
    await center.getByRole('button', { name: 'Trang tiếp', exact: true }).click();
    await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 0');
    await expect(entry).toHaveAccessibleName('Thông báo vận đơn, 0 chưa đọc');
    await expect(entry.locator('.sn-count')).toHaveCount(0);
    expect(api.calls.filter(call => call.method === 'POST')).toHaveLength(0);
    expect(reads()).toBe(before + 1);
  });
}

for (const business of [false, true]) {
  for (const reopen of [false, true]) {
    const action = reopen
      ? 'refreshes a reopened inbox when acknowledgement completes after navigation'
      : 'updates the badge after leaving the inbox during acknowledgement';
    test(`${business ? 'Business' : 'Personal'} ${action}`, async ({ page, context }) => {
      const api = await setup(context, business);
      await page.setViewportSize({ width: business ? 390 : 1280, height: 844 });
      let release!: () => void;
      const pending = new Promise<void>(resolve => { release = resolve; });
      await context.route('**/shipment-notices/*/read', async route => {
        await pending;
        await route.fallback();
      });
      await page.goto(api.path);
      const entry = page.locator('.sn-entry');
      await expect(entry).toHaveAccessibleName('Thông báo vận đơn, 1 chưa đọc');
      const started = page.waitForRequest(request => request.method() === 'POST' && request.url().endsWith('/read'));
      await page.getByRole('button', { name: 'Đánh dấu đã đọc', exact: true }).click();
      await started;
      try {
        await page.getByRole('link', { name: 'Xem hành trình', exact: true }).click();
        await expect(page.locator('.sn-center')).toHaveCount(0);
        await expect(entry).toHaveAccessibleName('Thông báo vận đơn, 1 chưa đọc');
        if (reopen) {
          await entry.click();
          // The new read waits for the pending write. A second acknowledgement must not be offered.
          await expect(page.locator('.sn-center').getByRole('status')).toContainText('Đang kiểm tra nguồn');
          await expect(page.getByRole('button', { name: 'Đánh dấu đã đọc', exact: true })).toHaveCount(0);
        }
      } finally {
        release();
      }
      await expect(entry).toHaveAccessibleName('Thông báo vận đơn, 0 chưa đọc');
      await expect(entry.locator('.sn-count')).toHaveCount(0);
      expect(api.calls.filter(call => call.method === 'POST')).toHaveLength(1);
      if (reopen) {
        await expect(page.locator('.sn-unread strong')).toHaveText('0');
        await expect(page.locator('.sn-list')).toContainText('Đã đọc');
        await expect(page.getByRole('button', { name: 'Đánh dấu đã đọc', exact: true })).toHaveCount(0);
      } else {
        expect(new URL(page.url()).pathname).toBe(api.shipmentPath.split('?')[0]);
      }
    });
  }
}

for (const business of [false, true]) {
  test(`${business ? 'Business' : 'Personal'} stops inbox reads when navigation precedes capability approval`, async ({ page, context }) => {
    const api = await setup(context, business);
    await page.setViewportSize({ width: business ? 390 : 1280, height: 844 });
    await page.goto(api.path);
    const entry = page.locator('.sn-entry');
    await expect(entry).toHaveAccessibleName('Thông báo vận đơn, 1 chưa đọc');
    await page.getByRole('link', { name: 'Xem hành trình', exact: true }).click();
    await expect(page.locator('.sn-center')).toHaveCount(0);
    await page.evaluate(() => navigator.locks.request('elogistics.customer.session', () => undefined));
    const start = api.calls.length;
    let resume!: () => void;
    const pending = new Promise<void>(resolve => { resume = resolve; });
    await context.route('**/shipment-notices/capability', async route => {
      await pending;
      await route.fallback();
    }, { times: 1 });
    const checking = page.waitForRequest('**/shipment-notices/capability');
    await entry.click();
    try {
      await checking;
      await expect(page.locator('.sn-center').getByRole('status')).toContainText('Đang kiểm tra nguồn');
      await page.goBack();
      await expect(page.locator('.sn-center')).toHaveCount(0);
    } finally {
      resume();
    }
    // Drain the capability request, its continuation, and any queued session work.
    await page.evaluate(async () => {
      await navigator.locks.request('elogistics.customer.session', () => undefined);
      await new Promise<void>(resolve => requestAnimationFrame(() => resolve()));
      await navigator.locks.request('elogistics.customer.session', () => undefined);
    });
    expect(api.calls.slice(start).map(call => call.path.split('/').pop())).toEqual(['capability']);
    await expect(entry).toHaveAccessibleName('Thông báo vận đơn, nguồn chưa sẵn sàng');
    await expect(entry.locator('.sn-count')).toHaveCount(0);
    await entry.click();
    await expect(page.locator('.sn-unread strong')).toHaveText('1');
    await expect(page.locator('.sn-list')).toHaveCount(1);
    expect(api.calls.filter(call => call.method === 'POST')).toHaveLength(0);
  });
}

test('a newer reload supersedes both pending capability checks before private reads', async ({ page, context }) => {
  const api = await setup(context, true);
  await page.goto(api.path);
  const reload = page.getByRole('button', { name: 'Tải lại thông báo' });
  const unread = page.locator('.sn-unread strong');
  await expect(unread).toHaveText('1');
  const drain = async () => page.evaluate(() => navigator.locks.request('elogistics.customer.session', () => undefined));
  await drain();
  const followUps = (index: number) => api.calls.slice(index).filter(call => !call.path.endsWith('/capability'));
  const initial = api.calls.length;
  api.state.total = 2;
  await reload.click();
  await expect(unread).toHaveText('2');
  await drain();
  const oneReload = followUps(initial);
  expect(oneReload.some(call => call.path.endsWith('/unread-count'))).toBe(true);
  let resume!: () => void;
  const pending = new Promise<void>(resolve => { resume = resolve; });
  await context.route('**/shipment-notices/capability', async route => {
    await pending;
    await route.fallback();
  }, { times: 1 });
  const checking = page.waitForRequest('**/shipment-notices/capability');
  const start = api.calls.length;
  try {
    await reload.click();
    await checking;
    await expect(page.locator('.sn-center').getByRole('status')).toContainText('Đang kiểm tra nguồn');
    api.state.total = 3;
    await reload.click();
  } finally {
    resume();
  }
  await expect(unread).toHaveText('3');
  await expect(page.locator('.sn-entry')).toHaveAccessibleName('Thông báo vận đơn, 3 chưa đọc');
  await drain();
  expect(followUps(start)).toEqual(oneReload);
});

for (const business of [false, true]) {
  test(`${business ? 'Business' : 'Personal'} returns to the same notice page after tracking and reload`, async ({ page, context }) => {
    const api = await setup(context, business);
    api.state.total = 21;
    await page.setViewportSize({ width: business ? 390 : 1280, height: 844 });
    await page.goto(api.path);
    const center = page.locator('.sn-center');
    await center.getByRole('button', { name: 'Trang tiếp' }).click();
    const links = center.getByRole('link', { name: 'Xem hành trình' });
    await expect(links).toHaveCount(1);
    const journey = api.shipmentPath.replace(toolsId(951), toolsId(2020));
    await expect(links).toHaveAttribute('href', journey);
    await links.click();
    await expect(page).toHaveURL(journey);
    await expect(center).toHaveCount(0);
    await page.goBack();
    await expect(center.locator('.sn-pagination')).toContainText('Trang 2');
    await expect(links).toHaveAttribute('href', journey);
    await page.reload();
    await expect(links).toHaveCount(1);
    await expect(links).toHaveAttribute('href', journey);
    await center.getByRole('button', { name: 'Trang trước' }).click();
    await expect(page).toHaveURL(api.path);
    await expect(links).toHaveCount(20);
    expect(api.calls.every(call => call.method === 'GET')).toBe(true);
  });
}

test('returning to a Business notice page rechecks access before showing its content', async ({ page, context }) => {
  const api = await setup(context, true);
  api.state.total = 21;
  await page.goto(api.path);
  const center = page.locator('.sn-center');
  await center.getByRole('button', { name: 'Trang tiếp' }).click();
  const links = center.getByRole('link', { name: 'Xem hành trình' });
  await expect(links).toHaveCount(1);
  await links.click();
  await expect(center).toHaveCount(0);
  api.state.denied = true;
  await page.goBack();
  await expect(center.getByRole('alert')).toContainText('Quyền truy cập');
  await expect(links).toHaveCount(0);
  await expect(page.locator('.sn-count')).toHaveCount(0);
  expect(api.calls.every(call => call.method === 'GET')).toBe(true);
});

test('invalid notice pages cannot request an ambiguous or unsupported offset', async ({ page, context }) => {
  const api = await setup(context);
  const pages: string[] = [];
  page.on('request', request => {
    const url = new URL(request.url());
    if (url.pathname.endsWith('/shipment-notices')) pages.push(url.searchParams.get('page') ?? '');
  });
  for (const query of ['page=-1', 'page=1&page=2', 'page=100001', 'page=1e3']) {
    await page.goto(api.path + '?' + query);
    await expect(page.locator('.sn-pagination')).toContainText('Trang 1');
  }
  expect(pages).toEqual(['0', '0', '0', '0']);
});

for (const business of [false, true]) for (const lostResponse of [false, true]) {
  const outcome = lostResponse ? 'lost response' : 'success';
  test(`${business ? 'Business' : 'Personal'} keeps the first page usable after a later page acknowledgement (${outcome})`, async ({ page, context }) => {
    const api = await setup(context, business);
    api.state.total = 21;
    api.state.unknownRead = lostResponse;
    await page.setViewportSize({ width: business ? 390 : 1280, height: 844 });
    let finish!: () => void;
    const pending = new Promise<void>(resolve => { finish = resolve; });
    await context.route('**/shipment-notices/*/read', async route => {
      await pending;
      await route.fallback();
    });
    await page.goto(api.path + '?page=1');
    const center = page.locator('.sn-center');
    const entry = page.locator('.sn-entry');
    const mark = center.getByRole('button', { name: 'Đánh dấu đã đọc', exact: true });
    const started = page.waitForRequest(request => request.method() === 'POST' && request.url().endsWith('/' + toolsId(970) + '/read'));
    await mark.click();
    await started;
    try {
      await entry.click();
      await expect(page).toHaveURL(api.path);
      await expect(center.getByRole('status')).toContainText('Đang kiểm tra nguồn');
      await expect(mark).toHaveCount(0);
    } finally {
      finish();
    }
    await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 20');
    await expect(entry).toHaveAccessibleName('Thông báo vận đơn, 20 chưa đọc');
    await expect(mark).toHaveCount(20);
    await expect(mark.first()).toBeEnabled();
    await expect(center.getByRole('alert')).toHaveCount(0);
    await expect(center.getByRole('button', { name: 'Tải lại thông báo' })).toBeEnabled();
    await center.getByRole('button', { name: 'Trang tiếp' }).click();
    await expect(center.getByText('Đã đọc', { exact: true })).toBeVisible();
    expect(api.calls.filter(call => call.method === 'POST')).toHaveLength(1);
  });
}

for (const business of [false, true]) {
  test(`${business ? 'Business' : 'Personal'} rechecks the first inbox page when the bell is opened again`, async ({ page, context }) => {
    const api = await setup(context, business);
    await page.setViewportSize({ width: business ? 390 : 1280, height: 840 });
    await page.goto(api.path);
    const center = page.locator('.sn-center');
    const bell = page.locator('.sn-entry');
    await expect(center.locator('.sn-unread')).toHaveText('Chưa đọc: 1');
    await expect(center.getByRole('link', { name: 'Xem hành trình' })).toHaveAttribute('href', api.shipmentPath);
    api.state.denied = true;
    let release!: () => void;
    const gate = new Promise<void>(resolve => { release = resolve; });
    await context.route('**/shipment-notices/capability', async route => {
      await gate;
      await route.fallback();
    }, { times: 1 });
    try {
      await bell.focus();
      await page.keyboard.press('Enter');
      await expect(center.getByRole('status')).toContainText('Đang kiểm tra nguồn');
      await expect(center.locator('.sn-list, .sn-unread')).toHaveCount(0);
      await expect(bell.locator('.sn-count')).toHaveCount(0);
    } finally {
      release();
    }
    await expect(center.getByRole('alert')).toContainText('Quyền truy cập');
    await expect(center.locator('.sn-list, .sn-unread')).toHaveCount(0);
    await expect(bell.locator('.sn-count')).toHaveCount(0);
    api.state.denied = false;
    api.state.readAt = '2026-12-04T00:01:00Z';
    await bell.click();
    await expect(center.getByText('Đã đọc', { exact: true })).toBeVisible();
    await expect(bell).toHaveAccessibleName('Thông báo vận đơn, 0 chưa đọc');
    await expect(center.getByRole('button', { name: 'Đánh dấu đã đọc' })).toHaveCount(0);
    expect(api.calls.filter(call => call.method !== 'GET')).toEqual([]);
  });
}
