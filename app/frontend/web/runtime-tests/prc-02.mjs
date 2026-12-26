/** Real public UI → HTTPS → PG-backed tariff; never logs in, issues a Quote or mocks APIs. */
import { expect } from '@playwright/test';
import { mkdir } from 'node:fs/promises';
import { resolve } from 'node:path';

export async function runPublicEstimateAcceptance({ browser, origin, evidenceDirectory }) {
  const target = new URL(origin);
  if (target.protocol !== 'https:' || target.hostname !== 'localhost' || target.pathname !== '/' || target.username || target.password || target.search || target.hash) throw Error('EXACT_LOCAL_TARGET_REQUIRED');
  const cases = [], contexts = [];
  let stage = 'INITIALIZE';
  const passed = id => cases.push({ id, result: 'PASS' });
  try {
    for (const [name, viewport] of [['desktop', {width:1440,height:900}], ['mobile', {width:390,height:844}]]) {
      stage = 'UI_' + name.toUpperCase();
      const context = await browser.newContext({baseURL:target.origin,ignoreHTTPSErrors:false,viewport}); contexts.push(context);
      const page = await context.newPage(); page.setDefaultTimeout(20000);
      const shippingWrites = [];
      page.on('request', r => { const path = new URL(r.url()).pathname; if (r.method() !== 'GET' && /^\/api\/v1\/(customer\/|merchant-organizations\/)/.test(path)) shippingWrites.push(path); });
      await page.goto('/quote');
      await expect(page.getByRole('heading',{name:'Ước tính cước phí',exact:true})).toBeVisible();
      await expect(page.locator('#estimate-origin')).toBeEnabled();
      await page.locator('#estimate-origin').selectOption('SIM-A1'); await page.locator('#estimate-destination').selectOption('SIM-A2');
      for (const [field,value] of Object.entries({weightGrams:'700',lengthMm:'100',widthMm:'100',heightMm:'100'})) await page.locator('#estimate-0-'+field).fill(value);
      await page.getByRole('button',{name:'Thêm kiện',exact:true}).click();
      for (const [field,value] of Object.entries({weightGrams:'1100',lengthMm:'100',widthMm:'100',heightMm:'100'})) await page.locator('#estimate-1-'+field).fill(value);
      await page.getByRole('checkbox').check();
      const responsePromise = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/public/shipping/estimates' && r.request().method() === 'POST');
      await page.getByRole('button',{name:'Tính cước mô phỏng',exact:true}).click(); const response = await responsePromise;
      expect(response.status()).toBe(200); expect(response.headers()['cache-control']).toBe('no-store');
      const estimate = await response.json();
      expect(estimate.totalVnd).toBe(59000); expect(estimate.currency).toBe('VND'); expect(estimate.bookingAllowed).toBe(false); expect(estimate.kind).toBe('PUBLIC_ESTIMATE'); expect(estimate.taxTreatment).toBe('SIMULATION_NOT_TAX_INVOICE'); expect(estimate.feeLines).toHaveLength(2);
      expect(Object.keys(estimate).sort()).toEqual(['kind','serviceCode','tariffVersion','feeLines','totalVnd','currency','taxTreatment','serverTime','expiresAt','bookingAllowed'].sort());
      await expect(page.getByRole('region',{name:'Kết quả ước tính'})).toContainText('59.000');
      await expect(page.getByRole('link',{name:'Đăng nhập để tạo đơn bằng Báo giá của tài khoản'})).toHaveAttribute('href','/login');
      expect(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth)).toBe(true);
      expect(await page.evaluate(()=>[localStorage.length,sessionStorage.length])).toEqual([0,0]);
      expect(shippingWrites).toEqual([]);
      if(evidenceDirectory){await mkdir(evidenceDirectory,{recursive:true});await page.evaluate(()=>{if(document.activeElement instanceof HTMLElement)document.activeElement.blur();window.scrollTo(0,0);});await page.screenshot({path:resolve(evidenceDirectory,'public-estimate-'+name+'.png'),fullPage:true});}
      passed('PRC-02-UI01-'+name.toUpperCase());
      const services = page.locator('#estimate-service');
      if (await services.count()) {
        stage = 'COMPARE_' + name.toUpperCase();
        await expect(services).toHaveValue('ROAD_STANDARD');
        for (const [destination, code, total] of [
          ['SIM-A2', 'ROAD_ECO', 47500], ['SIM-A2', 'ROAD_EXPRESS', 78000],
          ['SIM-B1', 'ROAD_ECO', 72000], ['SIM-B1', 'ROAD_EXPRESS', 119500],
        ]) {
          await page.locator('#estimate-destination').selectOption(destination);
          await services.selectOption(code);
          await expect(page.locator('.pe-result')).toHaveCount(0);
          const pending = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/public/shipping/estimates');
          await page.getByRole('button',{name:'Tính cước mô phỏng',exact:true}).click();
          const result = await pending;
          expect(result.status()).toBe(200);
          expect(await result.json()).toMatchObject({ serviceCode: code, totalVnd: total, bookingAllowed: false });
          await expect(page.locator('.pe-result')).toContainText(total.toLocaleString('vi-VN'));
        }
        expect(shippingWrites).toEqual([]);
        passed('PRC-02-COMPARISON-' + name.toUpperCase());
      }
      await page.locator('#estimate-1-weightGrams').fill('1200');await expect(page.getByRole('region',{name:'Kết quả ước tính'})).toHaveCount(0);passed('PRC-02-NO-STALE-RESULT-'+name.toUpperCase());
      await page.reload();await expect(page.locator('#estimate-origin')).toHaveValue('');await expect(page.locator('#estimate-0-weightGrams')).toHaveValue('');passed('PRC-02-R01-'+name.toUpperCase());
      if(name==='desktop'){
        stage='NEGATIVE_ROUTE';
        const input={originCode:'SIM-A1',destinationCode:'SIM-A2',ordinaryGoodsConfirmed:true,parcels:[{weightGrams:700,lengthMm:100,widthMm:100,heightMm:100}]};
        async function post(body){return page.evaluate(async body=>{const r=await fetch('/api/v1/public/shipping/estimates',{method:'POST',credentials:'omit',cache:'no-store',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});return r.status;},body);}
        expect(await post({...input,originCode:'SIM-A2',destinationCode:'SIM-B1'})).toBe(409);passed('PRC-02-N01');
        stage='NEGATIVE_WEIGHT';expect(await post({...input,parcels:[{...input.parcels[0],weightGrams:20001}]})).toBe(409);passed('PRC-02-N02');
        stage='NEGATIVE_PRIVATE_FIELDS';for(const key of ['contractId','organizationId','ownerId','amountVnd','quoteId'])expect(await post({...input,[key]:'untrusted'})).toBe(400);passed('PRC-02-N04-N05');
        stage='NEGATIVE_MAX_PARCELS';expect(await post({...input,parcels:Array.from({length:6},()=>input.parcels[0])})).toBe(400);passed('PRC-02-D1-MAX-PARCELS');
        stage='GUEST_BOOKING';expect(await page.evaluate(async()=> (await fetch('/api/v1/customer/shipment-drafts/11111111-1111-4111-8111-111111111111/bookings',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({quoteId:'11111111-1111-4111-8111-111111111111'})})).status)).toBe(401);passed('PRC-02-GUEST-CANNOT-BOOK');
        stage='KEYBOARD';await page.locator('#estimate-origin').selectOption('SIM-A1');await page.locator('#estimate-origin').focus();await page.keyboard.press('Tab');await expect(page.locator('#estimate-destination')).toBeFocused();passed('PRC-02-KEYBOARD');
      }
    }
    return {result:'PASS',cases,scope:'PUBLIC_LOCAL_TEST_ESTIMATE_ONLY',noQuoteIssued:true,noSecretsPublished:true};
  }catch(failure){
    const safe=Error('PRC02_'+stage+'_'+(failure?.matcherResult?'ASSERTION':'RUNTIME'));throw safe;
  }finally{for(const context of contexts)await context.close();}
}
