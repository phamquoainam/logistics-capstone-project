import { isDeepStrictEqual } from 'node:util';
import { writeFileSync } from 'node:fs';
import type { Page, Response } from '@playwright/test';
import { parseEligibilityPage } from '../../src/customer/destination-delivery-eligibility';
import { assignmentUuid, type AssignmentItem } from '../../src/customer/delivery-assignments';
import type { ReleaseWorkspace } from '../../src/customer/station-delivery-release';

type Label = { parcelId: string; shipmentId: string; barcode: string; custodyVersion: number };
export type EScope = { siteId: string; siteCode: string; stationVersion: number; shipmentId: string;
  courier: string; labels: readonly Label[]; batchHeld?: readonly Label[] };

export type ERelease = EScope & { codRelease: true; opsAccountId: string; assignment: string; version: number };
export function checkPendingRelease(input: ERelease, before: ReleaseWorkspace) {
  if (input.codRelease !== true || !assignmentUuid(input.assignment) || input.version !== 1
      || !assignmentUuid(input.shipmentId) || !assignmentUuid(input.courier)
      || input.labels.length !== 2 || new Set(input.labels.map(x => x.parcelId)).size !== 2
      || before.side !== 'OPS' || before.courierConfirmed !== true || before.opsConfirmed !== false
      || before.canConfirm !== false || before.completed !== null || before.scans.parcelIds.length !== 0
      || before.load.reference.assignmentId !== input.assignment || before.load.reference.assignmentVersion !== input.version
      || before.load.courierId !== input.courier || before.load.siteId !== input.siteId || before.load.items.length !== 2)
    throw Error('E_RELEASE_CONTEXT');
  for (const label of input.labels) {
    const item = before.load.items.find(x => x.binding.parcelId === label.parcelId);
    if (!item || !assignmentUuid(label.parcelId) || item.binding.shipmentId !== input.shipmentId
        || label.shipmentId !== input.shipmentId || item.custodyVersion !== label.custodyVersion
        || !Number.isSafeInteger(label.custodyVersion) || label.custodyVersion < 3 || label.custodyVersion % 2 !== 1
        || label.barcode !== 'AP-P-' + label.parcelId.replaceAll('-', '')) throw Error('E_RELEASE_BINDING');
  }
}

export function releaseStep(input: ERelease, index: number, keys: readonly string[], origin: string, url: string,
  key: string | null, version: string | null, body: unknown) {
  const label = input.labels[index];
  const endpoint = '/api/v1/ops/sites/' + input.siteId + '/delivery-assignments/' + input.assignment + '/release/';
  const expected = index === 2 ? { loadChecked: true } : label && {
    parcelId: label.parcelId, shipmentId: input.shipmentId, barcode: label.barcode };
  if (index !== keys.length || index > 2 || !expected || !assignmentUuid(key) || keys.includes(key)
      || version !== '"' + input.version + '"' || !isDeepStrictEqual(body,expected)
      || !exactHttps(origin,url,endpoint + (index === 2 ? 'confirm' : 'scans'))) throw Error('E_RELEASE_COMMAND');
  return key;
}

export function requireOpsSubject(expected: string, courier: string, raw: unknown) {
  const subject = raw as Record<string, unknown> | null;
  if (!assignmentUuid(expected) || expected === courier || subject?.accountId !== expected
      || subject.principalType !== 'STAFF' || subject.purpose !== 'OPERATIONS' || subject.environment !== 'TEST')
    throw Error('E_OPS_SESSION_REQUIRED');
}

// A failed login never calls /me. Stop on the form error, without replaying login
// or recording credentials, response bodies or URLs.
export async function verifyOpsLogin(page: Page, origin: string, account: string, courier: string) {
  let csrf = 0, login = 0;
  let subject: Response | undefined;
  const capture = (response: Response) => {
    const method = response.request().method();
    const matches = (path: string) => exactHttps(origin, response.url(), '/api/v1/ops-auth/' + path);
    if (method === 'GET' && matches('csrf')) csrf = response.status();
    if (method === 'POST' && matches('login')) login = response.status();
    if (method === 'GET' && matches('me') && login === 200) subject = response;
  };
  page.on('response', capture);
  try {
    await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    const rejection = page.locator('form').getByRole('alert');
    const ready = page.getByRole('link', { name: 'Phân công giao hàng', exact: true });
    await ready.or(rejection).first().waitFor();
    if (await rejection.isVisible() || subject?.status() !== 200)
      throw Error(`E_OPS_SESSION_REQUIRED_CSRF_${csrf}_LOGIN_${login}_ME_${subject?.status() ?? 0}`);
    requireOpsSubject(account, courier, await subject.json());
  } finally {
    page.off('response', capture);
  }
}

export function checkedPair(scope: EScope, raw: unknown) {
  const { siteId, siteCode, stationVersion, shipmentId, labels, courier } = scope;
  const page = parseEligibilityPage(raw, siteId, siteCode, 25);
  const batch = scope.batchHeld;
  const count = batch === undefined ? 2 : 6;
  if (!assignmentUuid(courier) || !assignmentUuid(shipmentId) || page.site.version !== stationVersion
      || page.totalHeld !== count || page.nextAfter !== null || page.items.length !== count
      || !Array.isArray(labels) || labels.length !== 2 || new Set(labels.map(l => l.parcelId)).size !== 2)
    throw Error('E_SCOPE');
  if (batch !== undefined) {
    if (!Array.isArray(batch) || batch.length !== count || new Set(batch.map(l => l.parcelId)).size !== count
        || batch.some(l => batch.filter(x => x.shipmentId === l.shipmentId).length !== 2)
        || page.items.some(row => !batch.some(l => l.parcelId === row.parcelId && l.shipmentId === row.shipmentId
          && l.barcode === row.barcode && l.custodyVersion === row.custodyVersion))) throw Error('E_BATCH_SCOPE');
  }
  const pair = page.items.filter(row => row.shipmentId === shipmentId);
  if (pair.length !== 2) throw Error('E_BINDING');
  const items = pair.map(row => {
    const label = labels.find(l => l.parcelId === row.parcelId);
    if (!label || row.status !== 'ELIGIBLE' || row.shipmentId !== shipmentId
        || label.shipmentId !== shipmentId || row.barcode !== label.barcode
        || row.custodyVersion !== label.custodyVersion) throw Error('E_BINDING');
    return { binding: { parcelId: row.parcelId, shipmentId }, custodyVersion: row.custodyVersion };
  });
  return { items, loadLabels: pair.map(({ parcelId, shipmentId, barcode }) => ({ parcelId, shipmentId, barcode })) };
}

export function checkCommand(items: AssignmentItem[], courierId: string, key: string | null, body: unknown) {
  if (!key || !assignmentUuid(key) || !isDeepStrictEqual(body, { courierId,
    items: items.map(({ binding, custodyVersion }) => ({ ...binding, custodyVersion })) }))
    throw Error('E_ORIGINAL_COMMAND_REQUIRED');
  return key;
}

export function exactHttps(origin: string, url: string, path: string) {
  const base = new URL(origin);
  return base.protocol === 'https:' && base.hostname === '127.0.0.1'
    && base.href === base.origin + '/' && url === base.origin + path;
}

export function recordOnce(journal: string, scope: EScope, items: AssignmentItem[], key: string | null, body: unknown) {
  const operationKey = checkCommand(items, scope.courier, key, body);
  const { siteId, stationVersion } = scope;
  writeFileSync(journal, JSON.stringify({ siteId, stationVersion, operationKey, body }),
    { flag: 'wx', mode: 0o600, flush: true });
}
