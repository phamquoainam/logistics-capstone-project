import type { Page, Response } from '@playwright/test';
import type { PickupDetail, PickupReceipt } from '../../src/customer/pickup-receiving';

type Ref = Readonly<{ id: string; version: number }>;
type Plan = Readonly<{ station: Ref; stationCode: string; request: Ref; courier: string; shipment: string; parcels: readonly string[] }>;

function check(value: unknown): asserts value {
  if (!value) throw new Error('PICKUP_BROWSER_MISMATCH');
}

/** Operations side of PickupNativeHttpsRuntime.Journey. The owner supplies an authenticated
 * loopback page and the original deadline. Never retries writes or confirms physical receipt. */
export function pickupOperations(page: Page, plan: Plan, until: number) {
  const { station, request, courier, shipment, parcels, stationCode } = structuredClone(plan);
  const origin = new URL(page.url()).origin;
  check(/^https:\/\/127\.0\.0\.1:\d+$/.test(origin) || origin === 'http://127.0.0.1:5181');
  check(parcels.length === 2 && new Set(parcels).size === 2 && Number.isSafeInteger(until));
  const root = '/api/v1/ops/sites/' + station.id;
  let phase = 'READY';
  let assignment: Ref;
  let proof: string;
  const timeout = () => {
    if (Date.now() >= until || new URL(page.url()).origin !== origin) throw new Error('PICKUP_BROWSER_EXPIRED');
    return Math.max(1, until - Date.now());
  };
  function begin(expected: string) {
    if (phase !== expected) throw new Error('PICKUP_STEP_INVALID');
    phase = 'IN_PROGRESS';
    timeout();
  }
  async function observe<T>(method: string, match: (url: URL) => boolean, action: () => Promise<void>): Promise<T> {
    const response = page.waitForResponse((r: Response) => {
      const url = new URL(r.url());
      return url.origin === origin && r.request().method() === method && match(url);
    }, { timeout: timeout() });
    const [result] = await Promise.all([response, action()]);
    check(result.status() === 200 && await result.headerValue('cache-control') === 'no-store');
    const body = await result.json();
    timeout();
    return body as T;
  }
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  return {
    async assign() {
      begin('READY');
      const site = page.getByRole('combobox', { name: 'Trạm lấy hàng', exact: true });
      await site.selectOption(station.id, { timeout: timeout() });
      const base = root + '/pickup-requests';
      const search = page.getByRole('searchbox', { name: 'Mã yêu cầu' });
      const pool = await observe<{ items: { requestId: string; requestVersion: number; parcelCount: number }[];
        stationId: string; stationVersion: number }>('GET',
        url => url.pathname === base && url.searchParams.get('requestId') === request.id,
        () => search.fill(request.id, { timeout: timeout() }));
      check(pool.stationId === station.id && pool.stationVersion === station.version && pool.items.length === 1
        && pool.items[0].requestId === request.id && pool.items[0].requestVersion === request.version && pool.items[0].parcelCount === 2);
      await button('Phân công yêu cầu ' + request.id).click({ timeout: timeout() });
      await page.locator('label').filter({ has: page.getByText(courier, { exact: true }) })
        .getByRole('radio').check({ timeout: timeout() });
      const result = await observe<{ assignmentId: string; assignmentVersion: number; courierId: string;
        stationId: string; stationVersion: number; requestId: string; requestVersion: number; parcelCount: number }>(
        'POST', url => url.pathname === base + '/' + request.id + '/assignments',
        () => button('Xác nhận phân công').click({ timeout: timeout() }));
      check(result.stationId === station.id && result.stationVersion === station.version && result.requestId === request.id
        && result.requestVersion === request.version && result.courierId === courier && result.assignmentVersion === 1
        && result.parcelCount === 2);
      await page.getByRole('heading', { name: 'Đã phân công lấy hàng' }).waitFor({ timeout: timeout() });
      await page.getByText(result.assignmentId, { exact: true }).waitFor({ timeout: timeout() });
      assignment = { id: result.assignmentId, version: result.assignmentVersion };
      phase = 'ASSIGNED';
      return structuredClone({ station, request, assignment, courier, shipment, parcels });
    },
    async readPending() {
      begin('ASSIGNED');
      const menu = button('Mở menu nội bộ');
      if (await menu.isVisible()) await menu.click({ timeout: timeout() });
      await page.locator('a[href="/ops/pickup-receiving"]').click({ timeout: timeout() });
      const site = page.getByRole('combobox', { name: 'Trạm tiếp nhận', exact: true });
      await site.selectOption(stationCode, { timeout: timeout() });
      const base = root + '/pickup-receiving/';
      const detail = await observe<PickupDetail>('GET',
        url => url.pathname.startsWith(base) && /^[a-f0-9-]{36}$/.test(url.pathname.slice(base.length)),
        () => button('Mở lô ' + request.id).click({ timeout: timeout() }));
      const { batch, canConfirm } = detail;
      const same = (a: Ref, b: Ref) => a.id === b.id && a.version === b.version;
      check(same(station, batch.selection.station) && same(request, batch.selection.request)
        && same(assignment, batch.selection.assignment) && canConfirm && batch.shipmentId === shipment
        && batch.courierId === courier && batch.expected === 2 && batch.scanned === 0 && detail.parcels.length === 2
        && parcels.every(id => detail.parcels.some(p => p.parcelId === id && p.scanId === null && p.observedAt === null)));
      proof = batch.selection.proofId;
      await page.getByText(proof, { exact: true }).waitFor({ timeout: timeout() });
      phase = 'PENDING';
      return detail;
    },
    async receiveAtStation(staffAction: () => Promise<void>) {
      begin('PENDING');
      const base = root + '/pickup-receiving/' + proof;
      const receipt = await observe<PickupReceipt>('POST', url => url.pathname === base + '/confirm', staffAction);
      check(receipt.stationVersion === station.version && receipt.proofId === proof
        && receipt.shipmentId === shipment && receipt.parcelCount === 2);
      await page.getByText(receipt.receiptId, { exact: true }).waitFor({ timeout: timeout() });
      const saved = await observe<PickupReceipt>('GET', url => url.pathname === base + '/receipt',
        () => button('Kiểm tra lại biên nhận').click({ timeout: timeout() }));
      check(saved.receiptId === receipt.receiptId && saved.confirmedAt === receipt.confirmedAt
        && saved.shipmentId === shipment && saved.stationVersion === station.version && saved.parcelCount === 2
        && saved.proofId === proof);
      await page.getByText('Đã đối chiếu biên nhận tại trạm.', { exact: true }).waitFor({ timeout: timeout() });
      phase = 'RECEIVED';
      return saved;
    },
  };
}
