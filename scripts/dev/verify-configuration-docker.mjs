import { randomUUID, randomBytes, X509Certificate, createHash } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { execFileSync } from 'node:child_process';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { connect } from 'node:tls';
import { request as httpsRequest } from 'node:https';
import { chromium, expect } from '../../app/frontend/web/node_modules/@playwright/test/index.mjs';
if (process.argv.length !== 3 || process.argv[2] !== '--owned-local-configuration-check') throw Error('Use --owned-local-configuration-check; requires the separately built argopost-configuration-check:local image.');
const repo = fileURLToPath(new URL('../../', import.meta.url)), instance = randomUUID(), project = 'argopost-configuration-check-' + instance.replaceAll('-', '').slice(0, 12);
const origin = 'https://127.0.0.1:20443', inbox = 'http://127.0.0.1:20025', dir = resolve(repo, '.demo/menu6-review', project);
await mkdir(dir, { recursive: true });await writeFile(resolve(dir, 'owned-instance.json'), JSON.stringify({ instance, project }));
const env = { ...process.env, ARGOPOST_IAM_INSTANCE_ID: instance, ARGOPOST_IAM_HTTPS_PORT: '20443', ARGOPOST_IAM_INBOX_PORT: '20025' };
const args = ['compose', '--project-name', project, '--file', resolve(repo, 'infra/compose/iam-local.yaml'), '--file', resolve(repo, 'infra/compose/iam-staff-local.yaml'), '--file', resolve(repo, 'infra/compose/iam-configuration-check.yaml')];
const docker = extra => execFileSync('docker', [...args, ...extra], { env, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], timeout: 180000 });
const resources = kind => execFileSync('docker', kind === 'container' ? ['ps', '-aq', '--filter', 'label=com.docker.compose.project=' + project] : ['volume', 'ls', '-q', '--filter', 'label=com.docker.compose.project=' + project], { encoding: 'utf8' }).trim();
const pause = ms => new Promise(done => setTimeout(done, ms));
async function mail(recipient, marker) {
  for (let n = 0; n < 80; n++) {
    try {
      const list = await (await fetch(inbox + '/api/v1/messages')).json();
      for (const item of list.messages ?? []) {
        if (recipient && !(item.To ?? []).some(address => address.Address === recipient)) continue;
        const message = await (await fetch(inbox + '/api/v1/message/' + item.ID)).json();
        if (message.Text?.includes(marker)) return message.Text;
      }
    } catch { /* bounded readiness polling, never print mail */ }
    await pause(500);
  }
  throw Error('MAIL_TIMEOUT');
}
let phase = 'START', browser, pem, owned = false, diagnosticPage;const credentials = {};
function get(path, token) {
  return new Promise((done, reject) => {
    const request = httpsRequest(origin + path, { ca: pem, rejectUnauthorized: true, minVersion: 'TLSv1.2', headers: { Authorization: 'Bearer ' + token, Origin: origin } }, response => {
      let text = '';response.setEncoding('utf8');response.on('data', part => { text += part; });response.on('end', () => done({ status: response.statusCode, text, headers: response.headers }));
    });
    request.setTimeout(5000, () => request.destroy());request.on('error', () => reject(Error('TRUSTED_API_FAILURE')));request.end();
  });
}
async function activate(page, text, staff = false) {
  const path = staff ? '/staff/activate' : '/admin/activate';
  const link = text.match(new RegExp(origin.replaceAll('.', '\\.') + path + '#proofId=[a-f0-9-]+&token=[A-Za-z0-9_-]+'))?.[0];
  if (!link) throw Error('INVITATION_LINK_INVALID');
  const password = randomBytes(27).toString('base64url') + '!aA9';credentials['password' + Object.keys(credentials).length] = password;
  await writeFile(resolve(dir, 'private-credentials.json'), JSON.stringify(credentials));
  await page.goto(link);await expect(page.getByLabel('Mật khẩu mới', { exact: true })).toBeVisible();if (new URL(page.url()).hash) throw Error('FRAGMENT_RETAINED');
  await page.getByLabel('Mật khẩu mới', { exact: true }).fill(password);await page.getByLabel('Nhập lại mật khẩu', { exact: true }).fill(password);
  const accepted = page.waitForResponse(response => new URL(response.url()).pathname === (staff ? '/api/v1/staff-auth/invitations/accept' : '/api/v1/auth/admin-invitations/accept'));
  await page.getByRole('button', { name: staff ? 'Kích hoạt tài khoản' : 'Xác minh và đặt mật khẩu', exact: true }).click();if ((await accepted).status() !== 204) throw Error('ACTIVATION_FAILED');
  await expect(page).toHaveURL(origin + (staff ? '/staff/login' : '/admin/login'));return password;
}
async function login(page, username, password, staff = false) {
  await page.getByLabel(staff ? 'Email nhân viên' : 'Tên đăng nhập', { exact: true }).fill(username);await page.getByLabel('Mật khẩu', { exact: true }).fill(password);
  const pending = page.waitForResponse(response => new URL(response.url()).pathname === (staff ? '/api/v1/staff-auth/login' : '/api/v1/auth/login'));
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();const response = await pending;if (response.status() !== 200) throw Error('LOGIN_FAILED');
  if (!staff) await expect(page).toHaveURL(origin + '/admin');await page.waitForLoadState('networkidle');return (await response.json()).accessToken;
}
try {
  if (resources('container') || resources('volume')) throw Error('OWNED_PROJECT_COLLISION');owned = true;
  docker(['up', '--no-build', '--wait', '--wait-timeout', '150']);
  const initial = JSON.parse(docker(['--profile', 'tools', 'run', '--rm', 'operator', 'info']).split(/\r?\n/).find(line => line.startsWith('{')));
  if (!initial.staffPreview || initial.rootStatus !== 'PENDING_ACTIVATION') throw Error('NOT_FRESH_OWNED_FIXTURE');
  docker(['cp', 'app:/runtime/server-cert.pem', resolve(dir, 'server-cert.pem')]);pem = await readFile(resolve(dir, 'server-cert.pem'));const cert = new X509Certificate(pem);
  if (!cert.checkIP('127.0.0.1') || !cert.checkHost('localhost') || Date.parse(cert.validTo) <= Date.now()) throw Error('INVALID_CERTIFICATE');
  for (const wrong of [false, true]) await new Promise((done, reject) => {
    const socket = connect({ host: '127.0.0.1', port: 20443, ca: pem, rejectUnauthorized: true, minVersion: 'TLSv1.2', ...(wrong ? { servername: 'not-approved.example.invalid' } : {}) });
    socket.setTimeout(3000, () => { socket.destroy();reject(Error('TLS_TIMEOUT')); });socket.once('secureConnect', () => { socket.destroy();wrong ? reject(Error('HOSTNAME_CHECK_MISSING')) : done(); });socket.once('error', error => { socket.destroy();wrong && error.code === 'ERR_TLS_CERT_ALTNAME_INVALID' ? done() : reject(Error('TLS_FAILURE')); });
  });
  const pin = createHash('sha256').update(cert.publicKey.export({ type: 'spki', format: 'der' })).digest('base64');
  browser = await chromium.launch({ channel: process.platform === 'win32' ? 'msedge' : undefined, headless: true, args: ['--ignore-certificate-errors-spki-list=' + pin] });
  const rootContext = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false });const root = await rootContext.newPage();
  phase = 'ROOT_ACTIVATION';const rootPassword = await activate(root, await mail(null, '/admin/activate#proofId='));docker(['--profile', 'tools', 'run', '--rm', 'operator', 'activate']);const rootToken = await login(root, initial.rootUsername, rootPassword);
  if ((await get('/api/v1/admin/platform/configuration', rootToken)).status !== 403) throw Error('IAM_AUTHORITY_UNION');
  phase = 'DEDICATED_TECHNICAL_INVITATION';docker(['--profile', 'tools', 'run', '--rm', 'operator', 'configuration-invitation']);const technicalMail = await mail('d8-technical@example.invalid', '/admin/activate#proofId=');
  const username = technicalMail.match(/Tên đăng nhập: (admin_[a-f0-9]{32})/)?.[1];if (!username) throw Error('DEDICATED_USERNAME_MISSING');
  const technicalContext = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false, viewport: { width: 1280, height: 900 } });const page = await technicalContext.newPage();const password = await activate(page, technicalMail);let token = await login(page, username, password);
  credentials.technicalToken = token;credentials.rootToken = rootToken;await writeFile(resolve(dir, 'private-credentials.json'), JSON.stringify(credentials));
  diagnosticPage = page;phase = 'CONFIGURATION_API';
  const first = await get('/api/v1/admin/platform/configuration', token);
  await writeFile(resolve(dir, 'safe-read-status.json'), JSON.stringify({ status: first.status, privateCacheHeader: first.headers['cache-control'] === 'no-store', bodyKeys: Object.keys(JSON.parse(first.text)), code: first.status === 200 ? null : JSON.parse(first.text).code }));
  if (first.status !== 200 || first.headers['cache-control'] !== 'no-store') throw Error('CONFIGURATION_READ_FAILED');const data = JSON.parse(first.text);
  if (data.environment !== 'LOCAL' || data.flags.length !== 8 || data.flags[0].configuredEnabled !== true || data.flags[7].configuredEnabled !== false || data.coverage.runtimeHealth !== 'NOT_INFERRED' || data.coverage.changeApprovals !== 'SOURCE_NOT_IMPLEMENTED') throw Error('SOURCE_SEMANTICS_FAILED');
  await writeFile(resolve(dir, 'safe-configuration-response.json'), JSON.stringify(data));
  const contextRead = await get('/api/v1/admin/dashboard/context', token);
  let contextBody;try { contextBody = JSON.parse(contextRead.text); } catch { contextBody = {}; }
  await writeFile(resolve(dir, 'safe-context-status.json'), JSON.stringify({ status: contextRead.status, keys: Object.keys(contextBody), code: typeof contextBody.code === 'string' ? contextBody.code : null, environment: contextBody.environment, permissions: contextBody.permissions, timeZone: contextBody.timeZone, regionFilterAvailable: contextBody.regionFilterAvailable }));
  const browserReads = [];
  page.on('response', response => { const path = new URL(response.url()).pathname;if (path.startsWith('/api/v1/admin/')) browserReads.push({ path, status: response.status() }); });
  phase = 'CONFIGURATION_UI';await page.goto('/admin/platform/configuration');try { await expect(page.locator('tbody tr')).toHaveCount(8, { timeout: 15000 }); } finally { await writeFile(resolve(dir, 'safe-browser-read-status.json'), JSON.stringify(browserReads)); }
  if ((await get('/api/v1/admin/platform/configuration?key=secret', token)).status !== 400) throw Error('ARBITRARY_KEY_ALLOWED');
  phase = 'LOCAL_FILTER';await page.getByLabel('Owner', { exact: true }).selectOption('merchant');await expect(page.locator('tbody tr')).toHaveCount(1);await page.getByLabel('Owner', { exact: true }).selectOption('');
  await page.getByRole('button', { name: 'Làm mới cấu hình', exact: true }).click();await expect(page.locator('tbody tr')).toHaveCount(8);await expect(page.locator('time').first()).toHaveAttribute('datetime', data.capturedAt);
  const table = page.getByRole('region', { name: 'Danh sách cờ cấu hình', exact: true });await table.focus();await expect(table).toBeFocused();
  await page.setViewportSize({ width: 390, height: 844 });if (!await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)) throw Error('MOBILE_OVERFLOW');
  await page.screenshot({ path: resolve(dir, 'configuration-real-https.png'), fullPage: true });expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  phase = 'HEALTH_ACCOUNT_LOGOUT';await page.getByRole('link', { name: 'Xem tình trạng API quản trị', exact: true }).click();await expect(page.getByRole('heading', { name: 'Tình trạng dịch vụ', exact: true })).toBeVisible();await expect(page.getByText('Đang phản hồi', { exact: true })).toBeVisible();
  await page.waitForLoadState('networkidle');await page.goto('/admin/account?tab=profile');await expect(page.getByRole('heading', { name: 'Tài khoản & Quyền hiện hành', exact: true })).toBeVisible();await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click();await expect(page.getByRole('heading', { name: 'Đăng nhập quản trị', exact: true })).toBeVisible();if ((await get('/api/v1/admin/platform/configuration', token)).status !== 401) throw Error('LOGOUT_NOT_REVOKED');token = '';
  phase = 'ENTRY_ONLY_DENIAL';docker(['--profile', 'tools', 'run', '--rm', 'operator', 'configuration-limited-invitation']);const limitedMail = await mail('d8-limited@example.invalid', '/admin/activate#proofId=');const limitedName = limitedMail.match(/Tên đăng nhập: (admin_[a-f0-9]{32})/)?.[1];if (!limitedName) throw Error('LIMITED_USERNAME_MISSING');
  const limitedContext = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false });const limitedPage = await limitedContext.newPage();const limitedPassword = await activate(limitedPage, limitedMail);const limitedToken = await login(limitedPage, limitedName, limitedPassword);if ((await get('/api/v1/admin/platform/configuration', limitedToken)).status !== 403) throw Error('TECHNICAL_PERMISSION_MISSING');
  phase = 'STAFF_DENIAL';const staffContext = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false });const staff = await staffContext.newPage();const staffPassword = await activate(staff, await mail('staff-local@example.invalid', '/staff/activate#proofId='), true);const staffToken = await login(staff, 'staff-local@example.invalid', staffPassword, true);if ((await get('/api/v1/admin/platform/configuration', staffToken)).status !== 401) throw Error('STAFF_AUDIENCE_UNION');
  credentials.limitedToken = limitedToken;credentials.staffToken = staffToken;await writeFile(resolve(dir, 'private-credentials.json'), JSON.stringify(credentials));
  await writeFile(resolve(dir, 'safe-result.json'), JSON.stringify({ status: 'passed', ownedProject: project, genuineSmtpInvitationActivationAndDedicatedLogin: true, currentPhysicalBindingAndEightFlags: true, refreshRetainsStartup: true, arbitraryKeyDenied: true, iamDenied: true, entryOnlyDenied: true, staffAudienceDenied: true, trustedTlsAndWrongHostnameDenied: true, keyboardMobileAndStorage: true, configurationHealthAccountLogout: true }));
  console.log('CONFIGURATION_DOCKER_PASS ' + project);
} catch (failure) {
  await writeFile(resolve(dir, 'private-error.txt'), String(failure?.stack ?? failure));
  const code = /^[A-Z_]{1,80}$/.test(failure.message ?? '') ? failure.message : 'ASSERTION_OR_DRIVER_FAILURE';
  await writeFile(resolve(dir, 'safe-failure.json'), JSON.stringify({ phase, code, status: 'failed' }));
  if (diagnosticPage && ['/admin/platform/configuration', '/admin/platform/health'].includes(new URL(diagnosticPage.url()).pathname)) await diagnosticPage.screenshot({ path: resolve(dir, 'safe-failure-ui.png'), fullPage: true }).catch(() => {});
  console.error('CONFIGURATION_DOCKER_FAILED phase=' + phase + ' code=' + code);process.exitCode = 1;
} finally {
  await browser?.close();
  if (owned) { docker(['down', '--volumes', '--remove-orphans']);if (resources('container') || resources('volume')) throw Error('OWNED_CLEANUP_FAILED');await writeFile(resolve(dir, 'safe-cleanup.json'), JSON.stringify({ project, containersAbsent: true, volumesAbsent: true })); }
}
