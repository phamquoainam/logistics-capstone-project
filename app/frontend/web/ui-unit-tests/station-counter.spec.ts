import { test, expect } from '@playwright/test';
import { randomUUID } from 'node:crypto';

// Presentation only. No backend, authority, payment or custody acceptance is inferred.
for (const [width,denied] of [[390,''],[1280,''],[390,'receipt'],[1280,'labels']] as const) test(denied ? 'Station counter clears the slip after denial at '+width+' '+denied
  : 'Station counter protects payment and requires both labels at '+width, async ({page,context}) => {
  test.skip(!!denied && process.env.VITE_STATION_COUNTER !== 'true');
  await page.setViewportSize({width, height: 900});
  const origin = 'https://operations.example.invalid';
  const site = randomUUID(), actor = randomUUID(), transaction = randomUUID(), quote = randomUUID();
  const shipment = randomUUID(), cash = randomUUID(), acceptance = randomUUID();
  const payments: string[] = [];
  const lost: string[] = [], lookups: string[] = [];
  let recovered = '', operation = '', scans = 0;
  await context.route(origin+'/**', async route => {
    const req = route.request();
    const path = new URL(req.url()).pathname;
    if (!path.startsWith('/api/')) return route.fulfill({ response:await context.request.get('http://127.0.0.1:5181'+path) });
    if (path.endsWith('/csrf')) return route.fulfill({ json:{csrfToken:'synthetic-counter-csrf-token'} });
    if (path.endsWith('/refresh')) return route.fulfill({ json:{accessToken:'t'.repeat(128),accountId:actor,expiresAt:new Date(Date.now()+900000).toISOString()} });
    if (path.endsWith('/me')) return route.fulfill({ json:{accountId:actor,displayName:'Nhân viên quầy',principalType:'STAFF',purpose:'OPERATIONS',environment:'TEST'} });
    if (path.endsWith('/ops/sites')) return route.fulfill({ json:{sites:[{id:site,code:'SIM-DROP-A1',type:'STATION',name:'Trạm thử nghiệm',state:'ACTIVE',
      version:1,capabilities:['SITE_READ','STATION_INTAKE'],effectiveFrom:'2026-01-01T00:00:00Z',effectiveTo:null}]} });
    if (!path.startsWith('/api/v1/ops/sites/'+site+'/counter/'+transaction+'/')) return route.abort();
    switch(path.split('/').pop()){
      case 'labels': return denied === 'labels' ? route.fulfill({ status:403 }) : route.fulfill({
        contentType:'application/pdf',headers:{'Cache-Control':'no-store'},body:'%PDF-fixture' });
      case 'revision': lost.push(req.headers()['idempotency-key']); return route.abort();
      case 'quote': return route.fulfill({json:{quote,amountVnd:42000,parcels:2,expiresAt:new Date(Date.now()+300000).toISOString()}});
      case 'booking': return route.fulfill({json:{shipment,amountVnd:42000}});
      case 'payment':
        payments.push(req.headers()['idempotency-key']);
        return width === 390 ? route.fulfill({ json: [] }) : route.abort();
      case 'receipt':
        recovered=req.headers()['idempotency-key']; operation=req.headers()['x-counter-operation'];
        if (operation === 'revision' || operation === 'scans') {
          if (denied === 'receipt' && scans === 2) return route.fulfill({ status:403 });
          lookups.push(recovered);
          expect(req.headers()['if-match']).toBe(operation === 'revision' ? '"i0"' : '"i1"');
          return route.fulfill({json:operation === 'revision' ? {version:1} : {scan:randomUUID()}});
        }
        return route.fulfill({json:{receipt:cash,receivedVnd:42000}});
      case 'scans': scans++; lost.push(req.headers()['idempotency-key']); return route.abort();
      case 'acceptance': return route.fulfill({json:{receipt:acceptance,parcels:req.postDataJSON().scans.length}});
      default: return route.abort();
    }
  });
  await page.goto(origin+'/ops/counter');
  if (process.env.VITE_STATION_COUNTER !== 'true') {
    await expect(page).toHaveURL(origin+'/ops/station');
    await expect(page.getByRole('link',{name:'Gửi hàng tại quầy'})).toHaveCount(0);
    return;
  }
  const click = (name:string) => page.getByRole('button',{name,exact:true}).click();
  const checked = page.getByLabel(/Tôi đã kiểm tra/);
  const consent = page.getByLabel(/Người gửi đã đồng ý/);
  await page.getByLabel('Mã phiếu tại quầy').fill(randomUUID());
  await checked.check();
  await consent.check();
  await page.getByLabel('Trạm nhận').selectOption('');
  await expect(checked).not.toBeChecked();
  await expect(consent).not.toBeChecked();
  await page.getByLabel('Trạm nhận').selectOption(site);
  await checked.check();
  await consent.check();
  await page.getByLabel('Mã phiếu tại quầy').fill(transaction);
  await expect(checked).not.toBeChecked();
  await expect(consent).not.toBeChecked();
  await checked.check();
  await consent.check();
  await click('Xác nhận thông tin');
  await click('Tra chứng từ gốc');
  await click('Lấy báo giá');
  await click('Lập đơn với giá này');
  await page.getByLabel('Tiền mặt đã nhận').fill('41999');
  await expect(page.getByRole('button',{name:'Xác nhận đã thu đủ'})).toBeDisabled();
  await page.getByLabel('Tiền mặt đã nhận').fill('42000');
  await click('Xác nhận đã thu đủ');
  await expect(page.getByRole('alert')).toContainText('Không thu cước lần nữa');
  await expect(page.getByRole('button',{name:'Xác nhận đã thu đủ'})).toBeDisabled();
  await click('Tra chứng từ gốc');
  await expect(page.getByText(cash)).toBeVisible();
  expect(payments).toEqual([recovered]); expect(operation).toBe('payment');
  let pdf: string | null = null;
  if (denied === 'receipt') {
    await click('Tải / In nhãn');
    pdf = await page.getByRole('link',{name:'Lưu PDF'}).getAttribute('href');
    expect(pdf).toMatch(/^blob:/);
  }
  for(const [i,digit] of ['a','a','b'].entries()){
    await page.getByLabel('Mã kiện').fill('AP-P-'+digit.repeat(32));
    await click('Ghi nhận mã');
    if (i !== 1) await click('Tra chứng từ gốc');
    if ((denied === 'receipt' && i === 2) || (denied === 'labels' && i === 0)) {
      if (denied === 'labels') {
        await expect(page.getByText(/Đã quét 1/)).toBeVisible();
        await click('Tải / In nhãn');
      }
      await expect(page.getByRole('alert')).toContainText('Dừng giao dịch');
      for (const value of [cash,shipment,'AP-P-'+'a'.repeat(32)]) await expect(page.getByText(value)).toHaveCount(0);
      await expect(page.getByRole('link',{name:'Lưu PDF'})).toHaveCount(0);
      if (pdf) await expect.poll(() => page.evaluate(url => fetch(url).then(() => true, () => false), pdf!)).toBe(false);
      await expect(page.getByRole('button',{name:/Tra chứng từ gốc|Tải \/ In nhãn|Ghi nhận mã/})).toHaveCount(0);
      return;
    }
    if (digit==='a') {
      await expect(page.getByText(/Đã quét 1/)).toBeVisible();
      await expect(page.getByRole('button',{name:'Nhận đủ 2 kiện'})).toHaveCount(0);
    }
  }
  await page.getByLabel(/Tôi đã đối chiếu đủ kiện/).check();
  await click('Nhận đủ 2 kiện');
  await expect(page.getByText(acceptance)).toBeVisible();
  expect(scans).toBe(2);
  expect(lost).toHaveLength(3);
  expect(lookups).toEqual(lost);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
