'use strict';
// Private E only. An operator submits every form. No command interception or retries.
let stage = 'INPUT';
const fail = () => { throw new Error('unverified'); };
async function run(){
  const [{ createRequire }, { pathToFileURL }, { createHash, X509Certificate },
      { readFileSync }, tls] = await Promise.all([
    import('node:module'), import('node:url'), import('node:crypto'),
    import('node:fs'), import('node:tls'),
  ]);
  const location=createRequire(__filename).resolve('playwright', {paths:[process.env.E_WEB_MODULE_ROOT]});
  const loaded=await import(pathToFileURL(location).href);
  const { chromium }=loaded.default ?? loaded;
  const input=JSON.parse(readFileSync(0,'utf8'));
  const { origin, certificate, limit, site, ops, clerk }=input;
  const url=new URL(origin);
  const operator=Boolean(ops);
  const { E_MANUAL_OPERATOR: manual, E_ANDROID_OPERATOR: android, E_WEB_OPERATOR: web }=process.env;
  const present=manual==='PRESENT_E_FIN02_FIN03' && android===undefined && web===undefined;
  const delegated=manual===undefined && android==='OWNER_DELEGATED' && web==='PRESENT_FIN03_WEB';
  if(url.origin!==origin || url.hostname!=='127.0.0.1' || url.protocol!=='https:' ||
      !url.port || ['19443','5743','19082'].includes(url.port) || !/^[a-f0-9-]{36}$/.test(site) ||
      operator!==Boolean(clerk) || (operator ? !(present || delegated)
        : process.env.E_COUNTER_CHECK!=='PREFLIGHT_ONLY'))fail();
  const remaining=()=>{const ms=Date.parse(limit)-Date.now();if(!Number.isFinite(ms)||ms<1||ms>900000)fail();return ms;};
  stage='TLS';
  const pem=readFileSync(certificate),leaf=new X509Certificate(pem);
  if(!leaf.checkIP('127.0.0.1')||Date.parse(leaf.validTo)<Date.parse(limit))fail();
  const pin=createHash('sha256').update(leaf.publicKey.export({type:'spki',format:'der'})).digest('base64');
  await new Promise((ok,no)=>{
    const socket=tls.connect({host:url.hostname,port:+url.port,ca:pem,rejectUnauthorized:true},
      ()=>{const verified=socket.authorized && leaf.raw.equals(socket.getPeerCertificate().raw);socket.end();if(verified)ok();else no();});
    socket.once('error',no);socket.setTimeout(Math.min(5000,remaining()),()=>socket.destroy(new Error('deadline')));
  });
  stage='BROWSER';
  const browser=await chromium.launch({channel:'msedge',headless:!operator,timeout:Math.min(15000,remaining()),
      args:['--ignore-certificate-errors-spki-list='+pin,'--disable-background-networking']});
  const timer=setTimeout(()=>void browser.close().catch(()=>{}),remaining());
  try{
    async function open(path,credentials,role){
      stage=role+'_FORM';
      const context=await browser.newContext({serviceWorkers:'block',locale:'vi-VN',timezoneId:'Asia/Ho_Chi_Minh'});
      await context.route('**/*',route=>new URL(route.request().url()).origin===origin?route.continue():route.abort());
      const page=await context.newPage();
      page.setDefaultTimeout(Math.min(12000,remaining()));
      const response=await page.goto(origin+path,{waitUntil:'domcontentloaded'});
      if(!response.ok()||page.url()!==origin+path)fail();
      const email=page.locator('input[type=email]'),password=page.locator('input[type=password]');
      await email.waitFor({state:'visible'});
      await password.waitFor({state:'visible'});
      await page.getByRole('button',{name:'Đăng nhập',exact:true}).waitFor({state:'visible'});
      if(operator){
        remaining();
        await email.fill(credentials[0]);await password.fill(credentials[1]);
      }
      return page;
    }
    const manager=await open('/ops/login',ops,'MANAGER');
    const desk=await open('/finance/cashier',clerk,'CASHIER');
    if(!operator)return 'BOTH_LOGIN_FORMS';
    stage='MANUAL_SHIFT';
    await manager.bringToFront();
    await manager.waitForURL(origin+'/ops/station',{timeout:remaining()});
    await manager.goto(origin+'/ops/cashier-shifts',{timeout:remaining()});
    await desk.getByRole('heading',{name:'Đã đóng ca',exact:true}).waitFor({timeout:remaining()});
    if(!manager.isClosed()&&manager.url()===origin+'/ops/cashier-shifts'&&desk.url()===origin+'/finance/cashier'){
      remaining();
      return 'CLOSED_VISIBLE';
    }
    fail();
  }finally{ clearTimeout(timer);await browser.close(); }
}
run().then(status=>console.log(status)).catch(()=>{console.log(stage);process.exitCode=1;});
