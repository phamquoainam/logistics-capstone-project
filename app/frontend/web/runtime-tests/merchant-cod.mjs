// Read-only statement checks, only after payment in the single-use BL501 host.
import { createHash, X509Certificate } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { connect } from 'node:tls';
import assert from 'node:assert/strict';
import { chromium } from 'playwright';

async function run() {
  const { origin, limit, certificate, credentials, owner, organization, shipments, held } = JSON.parse(readFileSync(0, 'utf8'));
  const url = new URL(origin);
  assert.equal(process.env.E_WEB_OPERATOR, 'OWNER_DELEGATED_WEB_UI');
  assert(/^https:\/\/127\.0\.0\.1:\d+$/.test(origin) && !['19443','24443','5743','19082'].includes(url.port));
  assert(shipments.length === 3 && new Set(shipments).size === 3 && shipments.includes(held));
  const pem = readFileSync(certificate), leaf = new X509Certificate(pem);
  const remaining = () => Date.parse(limit) - Date.now();
  assert(remaining() > 0 && remaining() <= 900000 && leaf.checkIP(url.hostname) && Date.parse(leaf.validTo) >= Date.parse(limit));
  await new Promise((resolve, reject) => {
    const s = connect({host:url.hostname, port:+url.port, ca:pem, rejectUnauthorized:true}, () => {
      const ok = s.authorized && leaf.raw.equals(s.getPeerCertificate().raw);
      s.end();
      if (ok) resolve(); else reject(new Error('TLS'));
    });
    s.once('error',reject).setTimeout(5000, () => s.destroy(new Error('timeout')));
  });
  const pin = createHash('sha256').update(leaf.publicKey.export({type:'spki',format:'der'})).digest('base64');
  const browser = await chromium.launch({channel:'msedge',args:['--ignore-certificate-errors-spki-list='+pin,'--disable-background-networking']});
  const timer = setTimeout(() => void browser.close(), Math.min(remaining(), 60000));
  try {
    const page = await browser.newPage({serviceWorkers:'block',locale:'vi-VN',timezoneId:'Asia/Ho_Chi_Minh'});
    await page.route('**/*', route => new URL(route.request().url()).origin === origin ? route.continue() : route.abort());
    page.setDefaultTimeout(10000);
    assert.equal((await page.goto(origin+'/assets/merchant-cod.html')).status(),200);
    try {
      await page.evaluate(data => window.openStatements(data), {credentials,owner,organization,shipments});
      const panels = page.getByRole('region',{name:'Đối soát COD'});
      for (const [i,id] of shipments.entries()) {
        const panel = panels.nth(i);
        await panel.getByRole('button',{name:'Tra cứu COD theo vận đơn'}).click();
        await panel.getByText(id === held ? 'Tạm giữ' : 'Đã khớp',{exact:true}).waitFor();
        for (const text of ['345.678','Đã thu','Đã nộp đủ']) assert((await panel.innerText()).includes(text));
        const details = panel.getByRole('button',{name:'Xem bản kê cả kỳ'});
        if (id === held) {
          assert.equal(await details.count(),0);
          assert(!(await panel.innerText()).includes('Đã chi'));
        } else {
          await panel.getByText('Đã chi',{exact:true}).waitFor();
          await details.click();
          const statement = panel.locator('.merchant-statement');
          await statement.getByText(/585\.356/).waitFor();
          const visible = await statement.innerText();
          assert(visible.includes('691.356') && visible.includes('106.000') && !visible.includes(held));
          for (const paid of shipments.filter(x => x !== held)) assert(visible.includes(paid));
        }
      }
    } finally {
      await page.evaluate(() => window.closeStatements());
    }
  } finally {
    clearTimeout(timer);
    await browser.close();
  }
}
run().then(() => process.stdout.write('COD_SHIPMENTS_VERIFIED'), () => { process.exitCode = 1; });
