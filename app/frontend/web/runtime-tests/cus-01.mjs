/** CUS-01: opt-in real HTTPS/Compose acceptance; synthetic identities, no API mocks or SQL mutations. */
import { chromium, expect } from '@playwright/test';
import { createHash, randomBytes, randomUUID, X509Certificate } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const root = fileURLToPath(new URL('../../../../', import.meta.url));
const hash = value => createHash('sha256').update(value).digest('hex');

export function customerAcceptanceTarget(origin, inbox) {
  if (origin.protocol !== 'https:' || origin.hostname !== 'localhost' || origin.pathname !== '/' || origin.username || origin.password || origin.search || origin.hash || inbox.protocol !== 'http:' || inbox.hostname !== '127.0.0.1' || inbox.pathname !== '/' || inbox.username || inbox.password || inbox.search || inbox.hash) throw Error('EXACT_LOCAL_TARGET_REQUIRED');
}

export async function runCustomerAccountAcceptance({ browser, origin, inbox, onStage = () => {}, onCohort = async () => {}, evidenceDirectory }) {
  customerAcceptanceTarget(origin, inbox);
  const contexts = [], cases = [], reference = randomUUID();
  let stage = 'INITIALIZE';
  function at(value) { stage = value; onStage('CUS01_' + value); }
  function passed(id) { cases.push({ id, result: 'PASS' }); }
  async function context() {
    const current = await browser.newContext({ baseURL: origin.origin, ignoreHTTPSErrors: false });
    contexts.push(current);
    const page = await current.newPage(); page.setDefaultTimeout(20000);
    return { context: current, page };
  }
  const responseTo = (page, operation) => page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/customer-auth/' + operation && response.request().method() === 'POST');
  async function screenshot(page, name) {
    if (!evidenceDirectory) return;
    await mkdir(evidenceDirectory, { recursive: true });
    await page.screenshot({ path: resolve(evidenceDirectory, name + '.png'), fullPage: true, mask: [page.locator('input'), page.locator('.cp-otp-intro strong')] });
  }
  async function register(page, email, password) {
    await page.goto('/register');
    await page.locator('#register-name').fill('Synthetic M0 Sender');
    await page.locator('#register-email').fill(email); await page.locator('#register-phone').fill('0901234567');
    await page.locator('#register-password').fill(password); await page.locator('#register-confirmation').fill(password);
    await page.getByRole('checkbox').check();
    const pending = responseTo(page, 'enrollments');
    await page.getByRole('button', { name: 'Đăng ký ngay', exact: true }).click();
    const response = await pending; expect(response.status()).toBe(202);
    await expect(page).toHaveURL(origin.origin + '/verify-email');
    const body = await response.json(); expect(body.accepted).toBe(true);
    return body.requestId;
  }
  async function otp(email, excluding = new Set(), purpose = 'verification') {
    let found;
    await expect.poll(async () => {
      const response = await fetch(new URL('/api/v1/messages', inbox), { signal: AbortSignal.timeout(3000) });
      if (!response.ok) return false;
      const data = await response.json();
      for (const message of data.messages ?? []) {
        if (excluding.has(message.ID) || !message.To?.some(recipient => recipient.Address === email) || (purpose === 'recovery') !== (message.Subject ?? '').includes('khôi phục')) continue;
        const delivered = await fetch(new URL('/api/v1/message/' + message.ID, inbox), { signal: AbortSignal.timeout(3000) });
        if (!delivered.ok) continue;
        const detail = await delivered.json(), code = detail.Text?.match(/(?:^|\n)([0-9]{6})(?:\r?\n|$)/)?.[1];
        if (code) { found = { id: message.ID, code }; return true; }
      }
      return false;
    }, { timeout: 30000, message: 'Actual synthetic SMTP delivery required' }).toBe(true);
    return found;
  }
  async function login(page, email, password, expected = 200) {
    await page.goto('/login'); await page.locator('#login-email').fill(email); await page.locator('#login-password').fill(password);
    const pending = responseTo(page, 'login'); await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    const response = await pending; expect(response.status()).toBe(expected);
    if (expected !== 200) { await expect(page.getByRole('alert')).toBeVisible(); await expect(page.locator('#login-password')).toHaveValue(''); return; }
    const session = await response.json();
    await expect(page.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
    return session.accessToken;
  }
  async function logout(page) {
    await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(page.locator('#login-email')).toBeVisible();
  }
  try {
    at('PUBLIC_UX'); const main = await context(), page = main.page;
    for (const path of ['/', '/services', '/login', '/register', '/recover']) {
      await page.goto(path); await expect(page.locator('h1').first()).toBeVisible();
      for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
        await page.setViewportSize(viewport);
        expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
      }
    }
    await page.goto('/register');
    await expect(page.getByLabel('Họ và tên', { exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Đăng ký ngay', exact: true })).toBeVisible();
    await screenshot(page, 'register-mobile'); await page.setViewportSize({ width: 1440, height: 900 }); await screenshot(page, 'register-desktop');
    await page.getByLabel('Họ và tên', { exact: true }).focus(); await page.keyboard.press('Tab'); await expect(page.locator('#register-email')).toBeFocused();
    passed('CUS-01-UI01');

    at('EXPIRY_SETUP'); const expired = await context(), expiredEmail = 'cus01-expired-' + reference + '@example.invalid';
    const expiredProof = await register(expired.page, expiredEmail, randomBytes(24).toString('base64url'));
    const expiryStarted = Date.now(), expiredOtp = await otp(expiredEmail);

    at('REGISTER_VERIFY'); const email = 'cus01-' + reference + '@example.invalid', password = randomBytes(24).toString('base64url');
    await register(page, email, password); const verification = await otp(email);
    await page.locator('#verification-code').fill(verification.code);
    const verified = responseTo(page, 'verifications'); await page.getByRole('button', { name: 'Xác minh tài khoản', exact: true }).click();
    expect((await verified).status()).toBe(204); await expect(page).toHaveURL(origin.origin + '/login'); passed('CUS-01-U01-REGISTER-VERIFY');

    at('WRONG_PASSWORD'); await login(page, email, randomBytes(24).toString('base64url'), 401); passed('CUS-01-N03');
    at('LOGIN_RELOAD'); const access = await login(page, email, password);
    const subject = await page.evaluate(async token => {
      const response = await fetch('/api/v1/customer-auth/me', { headers: { Authorization: 'Bearer ' + token } });
      if (response.status !== 200) throw Error('CURRENT_CUSTOMER_REQUIRED'); return response.json();
    }, access);
    expect(subject.verifiedEmail).toBe(email); expect(subject.accountId).toMatch(/^[a-f0-9-]{36}$/);
    await page.reload(); await expect(page.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible(); passed('CUS-01-R01');
    const cookies = await main.context.cookies();
    expect(cookies.some(cookie => cookie.name === '__Host-elogistics.customer.refresh' && cookie.httpOnly && cookie.secure && cookie.sameSite === 'Strict' && cookie.path === '/')).toBe(true);
    expect(cookies.some(cookie => cookie.name === '__Host-elogistics.refresh')).toBe(false);
    expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]); passed('CUS-01-COOKIE-PRIVACY');

    at('CUSTOMER_STAFF_DENIAL'); const system = await page.evaluate(async token => (await fetch('/api/v1/auth/me', { headers: { Authorization: 'Bearer ' + token } })).status, access);
    expect(system).toBe(401); const staffPage = await main.context.newPage(); await staffPage.goto('/staff');
    await expect(staffPage.getByRole('heading', { name: 'Đăng nhập CSKH', exact: true })).toBeVisible();
    await expect(staffPage.getByRole('heading', { name: 'Tổng quan', exact: true })).toHaveCount(0);
    passed('CUS-01-N04');
    const previousSession = await context(), previousAccess = await login(previousSession.page, email, password);
    await logout(page); passed('CUS-01-U01-LOGOUT');

    at('DUPLICATE_EMAIL'); await register(page, email, password); passed('CUS-01-N01-HTTP');
    at('RECOVERY'); await page.goto('/recover'); await page.locator('#recover-email').fill(email);
    await page.getByRole('button', { name: 'Yêu cầu khôi phục mật khẩu', exact: true }).click(); await expect(page).toHaveURL(origin.origin + '/recover/otp');
    const recovery = await otp(email, new Set([verification.id]), 'recovery');
    await page.locator('#verification-code').fill(recovery.code);
    const recoveryVerified = responseTo(page, 'recovery-verifications'); await page.getByRole('button', { name: 'Tiếp tục', exact: true }).click();
    expect((await recoveryVerified).status()).toBe(200); await expect(page).toHaveURL(origin.origin + '/recover/confirm');
    const newPassword = randomBytes(24).toString('base64url'); await page.locator('#recovery-password').fill(newPassword); await page.locator('#recovery-confirmation').fill(newPassword);
    const reset = responseTo(page, 'recovery-confirm'); await page.getByRole('button', { name: 'Xác nhận mật khẩu mới', exact: true }).click();
    expect((await reset).status()).toBe(204); await expect(page).toHaveURL(origin.origin + '/login');
    await login(page, email, password, 401); await login(page, email, newPassword); passed('CUS-01-U01-RESET-LOGIN');
    const revoked = await previousSession.page.evaluate(async token => (await fetch('/api/v1/customer-auth/me', { headers: { Authorization: 'Bearer ' + token } })).status, previousAccess);
    expect(revoked).toBe(401); await previousSession.page.reload(); await expect(previousSession.page.locator('#login-email')).toBeVisible(); passed('CUS-01-RESET-REVOKES-OLD-SESSION');
    await logout(page);

    at('EXPIRED_PROOF');
    // Wait for the real two-minute server deadline. Do not change DB state, clocks, or policy.
    await expect.poll(() => Date.now() - expiryStarted, { timeout: 135000, intervals: [1000] }).toBeGreaterThan(123000);
    await expect(expired.page.locator('#verification-code')).toBeDisabled();
    const expiryResult = await expired.page.evaluate(async ({ proofId, proof }) => {
      const csrf = await (await fetch('/api/v1/customer-auth/csrf')).json();
      const response = await fetch('/api/v1/customer-auth/verifications', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': csrf.challenge, 'Idempotency-Key': crypto.randomUUID() }, body: JSON.stringify({ proofId, proof }) });
      return { status: response.status, code: (await response.json()).code };
    }, { proofId: expiredProof, proof: expiredOtp.code });
    expect(expiryResult).toEqual({ status: 422, code: 'TOKEN_INVALID_OR_EXPIRED' }); passed('CUS-01-N02');

    const cohort = { reference, accountId: subject.accountId, emailHash: hash(email), expiredEmailHash: hash(expiredEmail) };
    if (evidenceDirectory) await writeFile(resolve(evidenceDirectory, 'cohort.json'), JSON.stringify(cohort), { mode: 0o600 });
    await onCohort(cohort);
    return { result: 'PASS', reference, cases, accountReference: hash(subject.accountId).slice(0, 16), syntheticAccountsCreated: 1, noSecretsPublished: true };
  } catch (error) {
    const failure = Error('CUS01_ACCEPTANCE_FAILED'); failure.stage = stage; failure.category = error?.name === 'TimeoutError' ? 'ACTION_TIMEOUT' : 'ASSERTION_OR_OTHER';
    const safe = value => typeof value === 'boolean' || typeof value === 'number' && Number.isInteger(value) && value >= 0 && value <= 599 || ['PASS', 'FAIL', 'TOKEN_INVALID_OR_EXPIRED'].includes(value);
    failure.assertion = Object.fromEntries(Object.entries(error?.matcherResult ?? {}).filter(([key, value]) => ['actual', 'expected'].includes(key) && safe(value)));
    throw failure;
  } finally { await Promise.all(contexts.map(current => current.close())); }
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  let browser;
  try {
    const origin = new URL(process.env.ARGOPOST_SMOKE_ORIGIN ?? 'https://localhost:5443'), inbox = new URL(process.env.ARGOPOST_SMOKE_MAIL ?? 'http://127.0.0.1:8025');
    customerAcceptanceTarget(origin, inbox);
    const certificate = new X509Certificate(await readFile(process.env.ARGOPOST_SMOKE_CERT ?? resolve(root, '.local/argopost-web.crt')));
    if (!certificate.checkHost('localhost')) throw Error('LOCAL_CERTIFICATE_REQUIRED');
    const pin = createHash('sha256').update(certificate.publicKey.export({ type: 'spki', format: 'der' })).digest('base64');
    browser = await chromium.launch({ ...(process.env.ARGOPOST_BROWSER_CHANNEL ? { channel: process.env.ARGOPOST_BROWSER_CHANNEL } : {}), args: ['--ignore-certificate-errors-spki-list=' + pin] });
    const report = await runCustomerAccountAcceptance({ browser, origin, inbox, evidenceDirectory: process.env.ARGOPOST_CUS01_EVIDENCE ? resolve(root, process.env.ARGOPOST_CUS01_EVIDENCE) : undefined });
    console.log(JSON.stringify(report));
  } catch (error) { console.error(JSON.stringify({ result: 'FAIL', stage: error?.stage ?? 'SETUP', category: error?.category ?? 'ENVIRONMENT_OR_OTHER', assertion: error?.assertion, noSecretsPublished: true })); process.exitCode = 1; }
  finally { await browser?.close(); }
}
