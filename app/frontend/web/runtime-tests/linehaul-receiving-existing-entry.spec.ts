import { test, expect } from '@playwright/test';
import { readFileSync, appendFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
import type { RoutedReceivingWorkspace, RoutedReceivingResult } from '../src/customer/linehaul-receiving';

import type { Page, Request } from '@playwright/test';
import type { RoutedHandoverWorkspace } from '../src/customer/linehaul-handover';

async function verifyOriginHistory(page: Page, current: RoutedReceivingWorkspace, directory: string) {
  const trip = current.trip;
  const origin = trip.route.originSiteId;
  const detailPath = '/api/v1/ops/sites/' + origin + '/transfers/' + trip.id + '/handover';
  const writes: string[] = [];
  const onRequest = (request: Request) => {
    if (request.method() !== 'GET' && new URL(request.url()).pathname.startsWith('/api/v1/ops/')) writes.push(request.method());
  };
  page.on('request', onRequest);
  try {
    await page.setViewportSize({ width: 1440, height: 900 });
    const directoryResponse = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/ops/sites');
    await page.getByRole('link', { name: 'Bàn giao điểm đi', exact: true }).click();
    const response = await directoryResponse;
    expect(response.status()).toBe(200);
    const sites = (await response.json() as { sites: { id: string; code: string }[] }).sites;
    const matches = sites.filter(site => site.id === origin);
    expect(matches).toHaveLength(1);
    const station = page.getByRole('combobox', { name: 'Station', exact: true });
    await expect(station).toBeEnabled();
    if (await station.inputValue() !== matches[0].code) await station.selectOption(matches[0].code);
    const list = page.getByRole('table', { name: 'Chuyến và bàn giao điểm đi' });
    const action = list.getByRole('button', { name: 'Mở ' + trip.code, exact: true });
    await expect(action).toBeEnabled();
    await page.setViewportSize({ width: 390, height: 844 });
    await expect(action).toBeInViewport({ ratio: 1 });
    await expect(list.getByRole('cell', { name: 'Đã tiếp nhận đủ', exact: true })).toBeVisible();
    const read = page.waitForResponse(r => new URL(r.url()).pathname === detailPath && r.request().method() === 'GET');
    await action.click();
    const detail = await read;
    expect(detail.status()).toBe(200);
    expect(new URL(detail.url()).searchParams.get('view')).toBe('ROUTING_2');
    const data = await detail.json() as RoutedHandoverWorkspace;
    expect(data.schemaVersion).toBe('LINEHAUL_HANDOVER_ROUTING_2');
    expect(data.trip.id).toBe(trip.id);
    expect(data.trip.state).toBe('RECEIVED');
    expect(data.trip.version).toBe(trip.version);
    expect(data.effectiveRoute.routeRevisionId).toBe(current.effectiveRoute.routeRevisionId);
    expect(data.trip.items.map(i => i.parcelId).sort()).toEqual(trip.items.map(i => i.parcelId).sort());
    expect(data.handover?.tripVersion).toBeLessThan(trip.version);
    expect(data.canHandover).toBe(false);
    await expect(page.getByRole('status').filter({ hasText: data.handover!.movementId })).toContainText('không xác nhận người đang giữ kiện');
    await expect(page.getByLabel('Mã quét', { exact: true })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Xác nhận bàn giao cho tài xế' })).toHaveCount(0);
    const cargo = page.getByRole('table', { name: 'Tập kiện dự kiến và kết quả quét của tôi' });
    for (const item of trip.items) await expect(cargo.getByRole('cell', { name: item.barcode, exact: true })).toBeVisible();
    for (const width of [390, 1024, 1440]) {
      await page.setViewportSize({ width, height: 900 });
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      expect(await cargo.evaluate(node => node.scrollWidth <= node.parentElement!.clientWidth)).toBe(true);
      await page.screenshot({ path: resolve(directory, 'handover-history-' + width + '.png'), fullPage: true });
    }
    expect(writes).toEqual([]);
  } finally {
    page.off('request', onRequest);
  }
}

test('genuine rerouted Receiving uses current endpoint and persists the exact confirmed custody with original receipt recovery', async ({ page, context }) => {
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!, origin = new URL(process.env.S003_BROWSER_ORIGIN ?? '').origin;
  const input = JSON.parse(readFileSync(resolve(directory, 'receiving-existing-private.json'), 'utf8')) as { email: string; password: string; originalReceiver: string; receiver: string; receiverCode: string; tripId: string; complete?: boolean };
  const complete = input.complete === true;
  const trace = { phase: 'STARTED', tripId: input.tripId, receiver: input.receiver, writes: [] as { path: string; key: string; version: string; routing: unknown }[], captures: [] as string[], pendingDamageRetainedAcrossScans: false, pendingDamageRetainedAfterReopen: false, originHistoryReadOnly: false, invalidScansAndDuplicateRejectedFromCustody: false, openDiscrepanciesAfterRecovery: 0, navigationFocus: null as null | { focusVisible: boolean; outlineWidth: string; contrastRatio: number } };
  const save = (phase: string) => { trace.phase = phase;writeFileSync(resolve(directory, 'receiving-existing-browser-safe.json'), JSON.stringify(trace)); };
  const base = '/api/v1/ops/sites/' + input.receiver, path = base + '/transfers/' + input.tripId + '/receiving';
  const table = page.getByRole('table', { name: 'Chuyến đến điểm tiếp nhận', exact: true }), detail = page.locator('section[aria-labelledby="receiving-detail"]');
  const reload = page.getByRole('button', { name: 'Tải lại danh sách', exact: true }), code = 'AP-T-' + input.tripId.replaceAll('-', '');
  let ops = '', csrf = '', current: RoutedReceivingWorkspace, originalKey = '';
  page.on('response', response => { if (['/api/v1/ops-auth/login', '/api/v1/ops-auth/refresh'].includes(new URL(response.url()).pathname) && response.ok()) void response.json().then((v: { accessToken: string }) => { ops = v.accessToken;appendFileSync(resolve(process.env.TASK_C_PRIVATE_DIRECTORY!, 'native-http-secrets.txt'), ops + '\n'); }); });
  page.on('request', request => { const url = new URL(request.url());if (request.method() === 'POST' && url.pathname.startsWith(path + '/')) { const body = request.postDataJSON() as { routing: unknown };csrf = request.headers()['x-csrf-token'];trace.writes.push({ path: url.pathname, key: request.headers()['idempotency-key'], version: request.headers()['if-match'], routing: body.routing }); } });
  async function open() {
    const response = page.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname === path);
    await table.getByRole('button', { name: 'Mở ' + code, exact: true }).click();const reply = await response;expect(reply.status()).toBe(200);current = await reply.json() as RoutedReceivingWorkspace;
    await expect(detail).toBeVisible();await expect(reload).toBeEnabled();return current;
  }
  async function scan(kind: 'SEAL' | 'PARCEL', value: string) {
    await page.getByRole('combobox', { name: 'Loại mã', exact: true }).selectOption(kind);await page.getByLabel('Mã quét', { exact: true }).fill(value);
    const response = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === path + '/scans');
    await page.getByRole('button', { name: 'Đối chiếu mã đã quét', exact: true }).click();const reply = await response;expect(reply.status()).toBe(201);await expect(reload).toBeEnabled();await expect(page.getByLabel('Mã quét', { exact: true })).toHaveValue('');await expect(page.getByLabel('Mã quét', { exact: true })).toBeFocused();
    return reply.json() as Promise<RoutedReceivingResult>;
  }
  const headers = (key: string, version: number) => ({ Authorization: 'Bearer ' + ops, Origin: origin, 'X-CSRF-Token': csrf, 'Idempotency-Key': key, 'If-Match': '"i' + version + '"' });
  try {
    await page.setViewportSize({ width: 1440, height: 900 });save('LOGIN');await page.goto('/ops/login');
    await page.getByLabel('Email nhân viên').fill(input.email);await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();await expect.poll(() => ops.length > 100).toBe(true);
    await page.getByRole('link', { name: 'Tiếp nhận điểm đích', exact: true }).click();await expect(reload).toBeEnabled();save('CURRENT_RECEIVER');
    await page.getByRole('combobox', { name: /^Điểm tiếp nhận/ }).selectOption(input.receiverCode);await expect(reload).toBeEnabled();
    await expect(table.getByRole('button', { name: 'Mở ' + code, exact: true })).toBeVisible();const initial = await open();
    expect(initial.schemaVersion).toBe('LINEHAUL_RECEIVING_ROUTING_2');expect(initial.trip.state).toBe('ARRIVED');expect(initial.destinationSiteId).toBe(input.receiver);
    expect(initial.trip.route.destinationSiteId).toBe(input.originalReceiver);expect(initial.effectiveRoute.effectiveLeg.destinationSiteId).toBe(input.receiver);expect(initial.effectiveRoute.routeKind).toBe('REROUTED');expect(initial.effectiveRoute.routeVersion).toBe(1);
    expect(initial.arrivalRoute.routeRevisionId).toBe(initial.effectiveRoute.routeRevisionId);expect(initial.arrivalRoute.tripVersion).toBe(initial.arrival.tripVersion);expect(initial.destinationHeldParcelIds).toEqual([]);expect(initial.reconciliation.remainingParcelIds).toHaveLength(2);
    await expect(detail).toContainText('Điểm nhận hiện hành: ' + input.receiverCode);await expect(detail).toContainText('Điểm nhận ban đầu của chặng: ' + initial.trip.route.destinationCode);
    const nav = page.getByRole('link', { name: 'Tiếp nhận điểm đích', exact: true });await expect(nav).toHaveAttribute('aria-current', 'page');await expect(nav).toHaveCSS('border-right-color', 'rgb(255, 122, 0)');
    // Real current actor/navigation and keyboard modality, not a CSS literal check.
    await nav.focus();await page.keyboard.press('Shift+Tab');await page.keyboard.press('Tab');await expect(nav).toBeFocused();
    trace.navigationFocus = await nav.evaluate(element => {
      const style = getComputedStyle(element);let background = 'rgb(255, 255, 255)';
      for (let parent = element.parentElement; parent; parent = parent.parentElement) {
        const color = getComputedStyle(parent).backgroundColor;
        if (color !== 'rgba(0, 0, 0, 0)' && color !== 'transparent') { background = color;break; }
      }
      const luminance = (color: string) => {
        const channels = color.match(/[\d.]+/g)?.slice(0, 3).map(Number);
        if (!channels || channels.length !== 3) throw new Error('FOCUS_COLOR_FORMAT_UNAVAILABLE');
        return channels.map(value => value / 255).map(value => value <= .04045 ? value / 12.92 : ((value + .055) / 1.055) ** 2.4)
          .reduce((total, value, index) => total + value * [.2126, .7152, .0722][index], 0);
      };
      const foreground = luminance(style.outlineColor), adjacent = luminance(background);
      return { focusVisible: element.matches(':focus-visible'), outlineWidth: style.outlineWidth,
        contrastRatio: (Math.max(foreground, adjacent) + .05) / (Math.min(foreground, adjacent) + .05) };
    });
    expect(trace.navigationFocus.focusVisible).toBe(true);expect(parseFloat(trace.navigationFocus.outlineWidth)).toBeGreaterThanOrEqual(2);
    expect(trace.navigationFocus.contrastRatio).toBeGreaterThanOrEqual(3);
    const region = page.getByRole('region', { name: 'Bảng kiện dự kiến và trạng thái hiện hành', exact: true });await region.focus();await page.keyboard.press('ArrowRight');await expect(region).toBeFocused();
    await expect(page.getByRole('button', { name: 'Xác nhận nhận 0 kiện hợp lệ', exact: true })).toBeDisabled();
    const expectedItems = complete ? initial.trip.items : initial.trip.items.slice(0, 1);
    const expectedParcelIds = expectedItems.map(item => item.parcelId).sort();
    const missingParcelIds = initial.trip.items.slice(expectedItems.length).map(item => item.parcelId);
    const expectedWrites = expectedItems.length + 3 + (complete ? 0 : 2);
    const extra = complete ? '' : 'AP-P-' + randomUUID().replaceAll('-', '');
    if (!complete) {
      save('DISCREPANCIES');
      await expect(page.getByRole('combobox', { name: 'Loại mã', exact: true })).toHaveValue('SEAL');
      const wrongSeal = randomUUID();
      expect(wrongSeal).not.toBe(initial.trip.seal.id);
      expect(initial.trip.items.some(item => item.barcode === extra)).toBe(false);
      for (const [kind, value, classification, message] of [
        ['SEAL', wrongSeal, 'SEAL_MISMATCH', 'Sai niêm phong'],
        ['PARCEL', extra, 'EXTRA', 'Kiện ngoài tập dự kiến'],
      ] as const) {
        const { workspace } = await scan(kind, value);
        expect(workspace.scans.filter(s => s.kind === kind && s.value === value).map(s => s.classification)).toEqual([classification]);
        expect(workspace.reconciliation.discrepancies.filter(d => d.kind === classification && d.state === 'OPEN')).toHaveLength(1);
        expect(workspace.reconciliation.remainingParcelIds).toEqual(initial.reconciliation.remainingParcelIds);
        expect(workspace.reconciliation.validScannedParcelIds).toEqual([]);
        expect(workspace.destinationHeldParcelIds).toEqual([]);
        expect(workspace.receivingReceipts).toEqual([]);
        expect(workspace.canConfirm).toBe(false);
        const alert = detail.getByRole('alert');
        await expect(alert).toContainText(message);
        await expect(alert).toContainText(value);
        await expect(page.getByLabel('Mã quét', { exact: true })).toHaveAccessibleDescription(new RegExp(message));
        await expect(page.getByRole('button', { name: 'Xác nhận nhận 0 kiện hợp lệ', exact: true })).toBeDisabled();
      }
      const duplicate = await page.request.post(path + '/scans?view=ROUTING_2', {
        headers: headers(randomUUID(), initial.trip.version),
        data: { kind: 'PARCEL', value: extra, routing: { routeVersion: 1, routeRevisionId: initial.effectiveRoute.routeRevisionId } },
      });
      expect(duplicate.status()).toBe(409);
      trace.invalidScansAndDuplicateRejectedFromCustody = true;
    }
    save('SEAL');
    const mode = page.getByRole('combobox', { name: 'Loại mã', exact: true });
    const progress = detail.getByRole('group', { name: 'Tiến độ tiếp nhận' });
    if (complete) await expect(mode).toHaveValue('SEAL');
    await expect(progress).toContainText('Đã nhận 0/2 kiện');
    await scan('SEAL', initial.trip.seal.id);
    await expect(detail.getByRole('alert')).toHaveCount(0);
    await expect(mode).toHaveValue('PARCEL');
    save('PARCEL');
    const stagedDamage = page.getByRole('checkbox', { name: 'Hư hỏng ' + expectedItems[0].barcode, exact: true });
    for (const [index, item] of expectedItems.entries()) {
      await scan('PARCEL', item.barcode);
      if (complete && index === 0) await stagedDamage.check();
    }
    if (complete) {
      await expect(stagedDamage).toBeChecked();
      await expect(page.getByText('Đã chọn 1 kiện hư hỏng.', { exact: false })).toBeVisible();
      await expect(page.getByRole('button', { name: 'Xác nhận nhận 2 kiện hợp lệ', exact: true })).toBeDisabled();
      expect(trace.writes).toHaveLength(expectedItems.length + 1);
      trace.pendingDamageRetainedAcrossScans = true;
      await reload.click();
      await expect(reload).toBeEnabled();
      const reopened = await open();
      expect(reopened.trip.version).toBe(initial.trip.version);
      expect(reopened.effectiveRoute.routeRevisionId).toBe(initial.effectiveRoute.routeRevisionId);
      await expect(stagedDamage).toBeChecked();
      await expect(page.getByRole('button', { name: 'Xác nhận nhận 2 kiện hợp lệ', exact: true })).toBeDisabled();
      expect(trace.writes).toHaveLength(expectedItems.length + 1);
      trace.pendingDamageRetainedAfterReopen = true;
      await stagedDamage.uncheck();
    }
    if (!complete) {
      const pendingInput = page.getByLabel('Mã quét', { exact: true });
      const receive = page.getByRole('button', { name: 'Xác nhận nhận 1 kiện hợp lệ', exact: true });
      const reconcileAction = page.getByRole('button', { name: 'Ghi nhận đối chiếu và sai lệch', exact: true });
      await expect(receive).toBeEnabled();
      const priorWrites = trace.writes.length;
      await pendingInput.fill(initial.trip.items[1].barcode);
      await expect(pendingInput).toHaveAccessibleDescription(/chưa được đối chiếu/);
      await expect(receive).toBeDisabled();
      await expect(reconcileAction).toBeDisabled();
      await page.getByRole('button', { name: 'Xóa mã đang nhập', exact: true }).click();
      await expect(pendingInput).toBeFocused();
      await expect(pendingInput).toHaveValue('');
      await expect(receive).toBeEnabled();
      expect(trace.writes).toHaveLength(priorWrites);
    }
    save('RECONCILE');const reconcile = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === path + '/reconciliations');await page.getByRole('button', { name: 'Ghi nhận đối chiếu và sai lệch', exact: true }).click();expect((await reconcile).status()).toBe(201);await expect(reload).toBeEnabled();
    let lost: RoutedReceivingResult | undefined;
    await page.route('**/receiving/confirmations?view=ROUTING_2', async route => {const actual = await route.fetch();expect(actual.status()).toBe(201);lost = await actual.json() as RoutedReceivingResult;originalKey = route.request().headers()['idempotency-key'];await route.abort('connectionreset');}, { times: 1 });
    save('CONFIRM_RESPONSE_LOSS');await page.getByRole('button', { name: 'Xác nhận nhận ' + expectedItems.length + ' kiện hợp lệ', exact: true }).click();await expect(page.getByRole('status').filter({ hasText: 'Yêu cầu đang chờ xác định kết quả.' })).toBeVisible();
    await expect(reload).toBeDisabled();expect(lost).toBeDefined();
    const recovery = page.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname === base + '/receiving-commands/' + originalKey);
    await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true }).click();const recovered = await recovery;expect(recovered.status()).toBe(200);const result = await recovered.json() as RoutedReceivingResult;expect(result.receipt.replayed).toBe(true);expect(result.workspace).toEqual(lost!.workspace);await expect(reload).toBeEnabled();
    await expect(page.getByRole('cell', { name: 'Hiện giữ tại điểm đích', exact: true })).toHaveCount(expectedItems.length);
    await expect(page.getByRole('cell', { name: 'Chưa nhận', exact: true })).toHaveCount(missingParcelIds.length);
    await expect(page.locator('section[aria-labelledby="receiving-receipt"]')).toContainText('Biên nhận yêu cầu trước');
    expect(trace.writes).toHaveLength(expectedWrites);
    for (const write of trace.writes) { expect(write.version).toBe('"i' + initial.trip.version + '"');expect(write.routing).toEqual({ routeVersion: 1, routeRevisionId: initial.effectiveRoute.routeRevisionId }); }
    save('RELOAD');await page.reload();await expect(reload).toBeEnabled();await page.getByRole('combobox', { name: /^Điểm tiếp nhận/ }).selectOption(input.receiverCode);await expect(reload).toBeEnabled();const after = await open();
    expect(after.trip.state).toBe(complete ? 'RECEIVED' : 'RECEIVING');expect(after.trip.version).toBe(initial.trip.version + 1);
    expect([...after.destinationHeldParcelIds].sort()).toEqual(expectedParcelIds);
    expect(after.reconciliation.remainingParcelIds).toEqual(missingParcelIds);
    expect(after.trip.route).toEqual(initial.trip.route);expect(after.arrivalRoute).toEqual(initial.arrivalRoute);
    expect(after.receivingReceipts).toHaveLength(1);
    await expect(progress).toContainText('Đã nhận ' + expectedItems.length + '/2 kiện');
    await expect(progress).toContainText('Hiện giữ tại điểm ' + expectedItems.length);
    await expect(progress).toContainText('Đã quét hợp lệ và chờ nhận 0');
    if (!complete) await expect(mode).toHaveValue(after.reconciliation.sealVerified ? 'PARCEL' : 'SEAL');
    expect(after.reconciliation.discrepancies.filter(d => d.kind === 'MISSING').map(d => d.parcelId)).toEqual(missingParcelIds);
    if (!complete) {
      const parcelTable = page.getByRole('table', { name: 'Kiện dự kiến và trạng thái hiện hành', exact: true });
      await expect(parcelTable.getByText('Hồ sơ thiếu đang mở', { exact: true })).toHaveCount(missingParcelIds.length);
      for (const item of after.trip.items) {
        const row = parcelTable.getByRole('row').filter({ hasText: item.barcode });
        await expect(row).toBeVisible();
        if (missingParcelIds.includes(item.parcelId)) await expect(row).toContainText('Hồ sơ thiếu đang mở');
        else await expect(row).not.toContainText('Hồ sơ thiếu đang mở');
      }
      const openCases = after.reconciliation.discrepancies.filter(d => d.state === 'OPEN');
      expect(openCases.map(d => d.kind).sort()).toEqual(['EXTRA', 'MISSING', 'SEAL_MISMATCH']);
      expect(openCases.find(d => d.kind === 'EXTRA')?.extraLocator).toBe(extra);
      const history = detail.locator('details').filter({ hasText: 'Lịch sử quét và hồ sơ sai lệch' });
      await expect(history.locator('summary')).toContainText('3 hồ sơ còn mở');
      await history.locator('summary').click();
      const sealCase = history.getByText(/Sai niêm phong.*Còn mở/);
      await expect(sealCase).toBeVisible();
      await expect(sealCase).not.toContainText(initial.trip.seal.id);
      await expect(history.getByText(/Kiện ngoài tập dự kiến.*Còn mở/)).toContainText(extra);
      trace.openDiscrepanciesAfterRecovery = openCases.length;
    }
    save('NEGATIVES');await expect.poll(() => ops.length > 100).toBe(true);
    expect((await page.request.get(base + '/receiving-commands/' + randomUUID() + '?view=ROUTING_2', { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(404);
    expect((await page.request.get('/api/v1/ops/sites/' + input.originalReceiver + '/incoming-trips?view=ROUTING_2&limit=1', { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(200);
    const oldPage = await page.request.get('/api/v1/ops/sites/' + input.originalReceiver + '/incoming-trips?view=ROUTING_2&limit=1', { headers: { Authorization: 'Bearer ' + ops, Origin: origin } });expect((await oldPage.json() as { total: number }).total).toBe(0);
    expect((await page.request.get('/api/v1/ops/sites/' + randomUUID() + '/incoming-trips?view=ROUTING_2&limit=1', { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(403);
    // Reload refreshes the browser session and rotates the CSRF cookie. Obtain
    // its actual current challenge before testing route/version denial, so a
    // legitimate CSRF403 cannot stand in for the expected business412.
    const challenge = await page.request.get('/api/v1/ops-auth/csrf', { headers: { Origin: origin } });expect(challenge.status()).toBe(200);csrf = (await challenge.json() as { csrfToken: string }).csrfToken;appendFileSync(resolve(process.env.TASK_C_PRIVATE_DIRECTORY!, 'native-http-secrets.txt'), csrf + '\n');
    expect((await page.request.post(path + '/scans?view=ROUTING_2', { headers: headers(randomUUID(), after.trip.version), data: { kind: 'SEAL', value: initial.trip.seal.id, routing: { routeVersion: 0, routeRevisionId: null } } })).status()).toBe(412);
    expect((await page.request.post(path + '/scans?view=ROUTING_2', { headers: headers(randomUUID(), initial.trip.version), data: { kind: 'SEAL', value: initial.trip.seal.id, routing: { routeVersion: 1, routeRevisionId: initial.effectiveRoute.routeRevisionId } } })).status()).toBe(412);
    expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
    for (const [name, width, height] of [['desktop', 1440, 900], ['tablet', 1024, 768], ['narrow', 390, 844]] as const) {
      await page.setViewportSize({ width, height });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);await expect(detail).toContainText(complete ? 'Đã nhận đủ' : 'Đã nhận một phần');await expect(region).toBeVisible();const rowAction = table.getByRole('button', { name: 'Mở ' + code, exact: true });await rowAction.scrollIntoViewIfNeeded();await expect(rowAction).toBeInViewport({ ratio: 1 });const file = 'receiving-existing-' + name + '.png';await page.screenshot({ path: resolve(directory, file), fullPage: true });trace.captures.push(file);
    }
    if (complete) {
      save('ORIGIN_HANDOVER_HISTORY');
      await verifyOriginHistory(page, after, directory);
      trace.originHistoryReadOnly = true;
      await page.getByRole('link', { name: 'Tiếp nhận điểm đích', exact: true }).click();
      await expect(reload).toBeEnabled();
      await page.getByRole('combobox', { name: /^Điểm tiếp nhận/ }).selectOption(input.receiverCode);
      await expect(reload).toBeEnabled();
      const receiver = await open();
      expect(receiver.receivingReceipts).toEqual(after.receivingReceipts);
      expect([...receiver.destinationHeldParcelIds].sort()).toEqual(expectedParcelIds);
    }
    save('LOGOUT');await page.getByRole('button', { name: /Đăng xuất/ }).click();await expect(page.getByRole('heading', { name: 'Đăng nhập Operations', exact: true })).toBeVisible();await expect(detail).toHaveCount(0);expect((await context.cookies()).some(c => c.name === '__Host-argopost.ops.refresh')).toBe(false);expect(trace.writes).toHaveLength(expectedWrites);save(complete ? 'ACTUAL_BROWSER_MAIN_PG_CURRENT_RECEIVER_COMPLETE_RECOVERY_RELOAD_PRIVACY_PASS' : 'ACTUAL_BROWSER_MAIN_PG_CURRENT_RECEIVER_PARTIAL_RECOVERY_RELOAD_PRIVACY_PASS');
  } finally { input.password = '';ops = '';csrf = ''; }
});
