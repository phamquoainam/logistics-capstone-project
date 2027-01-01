import { test, expect } from '@playwright/test';
import { codHistory, shipmentCod, statementDetail, statementList, statementOnDate } from '../src/customer/merchant-statement-data';
import { parseBusinessContexts, businessPermissions } from '../src/customer/business-data';
import { createCustomerClient } from '../src/customer/client';

const organization = '10000000-0000-4000-8000-000000000001';
const settlement = '10000000-0000-4000-8000-000000000002';
const businessDate = '2026-12-18';
const header = { organization, settlement, businessDate, grossVnd: '53000', deductionsVnd: '3000',
  netVnd: '50000', payment: 'AWAITING_RESULT' };
const shipment = { reference: '10000000-0000-4000-8000-000000000003', amountVnd: '53000' };
const deduction = { reference: '10000000-0000-4000-8000-000000000004', amountVnd: '3000' };
const detail = { summary: header, shipments: [shipment], deductions: [deduction] };

test('shipment COD separates remittance, hold, matching and payout and rejects private or unrelated facts', () => {
  const base = { organization, shipment: shipment.reference, amountVnd: shipment.amountVnd, collected: true,
    remitted: false, reconciliation: null, settlement: null, businessDate: null, payment: null };
  const held = { ...base, reconciliation: 'HOLD' };
  const matched = { ...base, reconciliation: 'MATCHED', remitted: true };
  const paid = { ...matched, settlement, businessDate, payment: 'PAID' };
  for (const row of [base, held, matched, paid]) expect(shipmentCod(row, organization, shipment.reference)).toEqual(row);
  for (const invalid of [{ ...base, payment: 'PAID' }, { ...paid, organization: settlement }, { ...paid, shipment: settlement },
    { ...paid, collected: false }, { ...matched, remitted: false }, { ...paid, reconciliation: 'HOLD' },
    { ...paid, settlement: null }, { ...base, amountVnd: '1.01' }, { ...paid, actor: 'private' }]) {
    expect(() => shipmentCod(invalid, organization, shipment.reference)).toThrow('RESPONSE_INVALID');
  }
});

test('only accepts the selected organization, date and statement', () => {
  expect(statementList([], organization, businessDate)).toEqual([]);
  expect(statementList([header], organization, businessDate)).toEqual([header]);
  for (const other of [null, [header, header], [{ ...header, organization: settlement }],
    [{ ...header, businessDate: '2026-12-19' }], [{ ...header, actorId: settlement }]]) {
    expect(() => statementList(other, organization, businessDate)).toThrow('RESPONSE_INVALID');
  }
  expect(() => statementDetail(detail, organization, organization)).toThrow('RESPONSE_INVALID');
  expect(() => statementDetail(detail, settlement, settlement)).toThrow('RESPONSE_INVALID');
});

test('retains payout status and distinguishes a zero allocation from a successful payment', () => {
  for (const payment of ['APPROVED', 'AWAITING_RESULT', 'FAILED', 'PAID']) {
    expect(statementDetail({ ...detail, summary: { ...header, payment } }, organization, settlement).summary.payment).toBe(payment);
  }
  const zero = { ...header, payment: 'NOT_REQUIRED', deductionsVnd: '53000', netVnd: '0' };
  expect(statementList([zero], organization, businessDate)[0].netVnd).toBe('0');
  for (const bad of [{ ...zero, payment: 'PAID' }, { ...header, payment: 'NOT_REQUIRED' }, { ...header, payment: 'UNKNOWN' }]) {
    expect(() => statementList([bad], organization, businessDate)).toThrow('RESPONSE_INVALID');
  }
});

test('checks every amount in exact VND and does not silently round at the JavaScript integer limit', () => {
  const huge = { ...header, grossVnd: '9007199254740993', deductionsVnd: '1', netVnd: '9007199254740992' };
  expect(statementList([huge], organization, businessDate)[0]).toEqual(huge);
  for (const bad of ['9007199254740993', 9007199254740992, '-1', '01', '1.0', '9223372036854775808']) {
    expect(() => statementList([{ ...huge, netVnd: bad }], organization, businessDate)).toThrow('RESPONSE_INVALID');
  }
});

test('refuses missing, duplicated, inconsistent or private lines', () => {
  expect(statementDetail(detail, organization, settlement)).toEqual(detail);
  const half = { ...shipment, amountVnd: '26500' };
  for (const bad of [{ ...detail, shipments: [] }, { ...detail, shipments: [half, half] },
    { ...detail, deductions: [] }, { ...detail, deductions: [{ ...deduction, actorId: organization }] },
    { ...detail, shipments: [{ ...shipment, amountVnd: '52999' }] }, { ...detail, originalKey: settlement }]) {
    expect(() => statementDetail(bad, organization, settlement)).toThrow('RESPONSE_INVALID');
  }
});

test('binds both reads to the selected date and immutable totals while allowing payment to progress', async () => {
  const calls: unknown[] = [];
  const load = (result: unknown) => statementOnDate(async selector => {
    calls.push(selector);
    return 'businessDate' in selector ? [header] : result;
  }, organization, businessDate);
  expect((await load({ ...detail, summary: { ...header, payment: 'PAID' } }))?.summary.payment).toBe('PAID');
  expect(calls).toEqual([{ businessDate }, { settlementId: settlement }]);
  await expect(load({ ...detail, summary: { ...header, businessDate: '2026-12-17' } })).rejects.toThrow('RESPONSE_INVALID');
  await expect(load({ ...detail, summary: { ...header, grossVnd: '54000', netVnd: '51000' },
    shipments: [{ ...shipment, amountVnd: '54000' }] })).rejects.toThrow('RESPONSE_INVALID');
  const outcomes = {
    APPROVED: ['APPROVED', 'AWAITING_RESULT', 'FAILED', 'PAID'],
    AWAITING_RESULT: ['AWAITING_RESULT', 'FAILED', 'PAID'],
    FAILED: ['FAILED'],
    PAID: ['PAID'],
  };
  for (const [prior, allowed] of Object.entries(outcomes)) {
    for (const payment of Object.keys(outcomes)) {
      const result = statementOnDate(async selector => 'businessDate' in selector
        ? [{ ...header, payment: prior }] : { ...detail, summary: { ...header, payment } }, organization, businessDate);
      if (allowed.includes(payment)) expect((await result)?.summary.payment).toBe(payment);
      else await expect(result).rejects.toThrow('RESPONSE_INVALID');
    }
  }
  calls.length = 0;
  const empty = async (selector: unknown) => { calls.push(selector); return []; };
  await expect(statementOnDate(empty, organization, '2026-02-29')).rejects.toThrow('VALIDATION_FAILED');
  expect(await statementOnDate(empty, organization, businessDate)).toBeNull();
  expect(calls).toEqual([{ businessDate }]);
});

const business = (permissions: string[]) => parseBusinessContexts({ schemaVersion: 'BUSINESS_CONTEXTS_V1',
  items: [{ organizationId: organization, displayName: 'Test', membershipId: shipment.reference,
    authorityVersion: 1, role: 'OWNER', permissions: ['dashboard.read', ...permissions] }] })[0];

test('statement navigation never derives from owner, shipment rights or team templates', () => {
  expect(business(['dashboard.finance.read', 'shipment.finance.read']).statementRead).toBeUndefined();
  const context = business(['cod.statement.read']);
  expect(context.statementRead).toBe(true);
  expect(context.permissions).toEqual(['dashboard.read']);
  expect(businessPermissions).not.toContain('cod.statement.read');
  expect(() => business(['cod.statement.read', 'cod.statement.read'])).toThrow();
  expect(() => business(['cod.statement.write'])).toThrow();
});

test('uses same-origin authenticated POST, refuses cacheable data and never retries a denial', async () => {
  const now = Date.now(), calls: { path: string; init: RequestInit }[] = [];
  let status = 200, policy = 'no-store';
  const client = createCustomerClient({ lock: work => work(), now: () => now, fetch: async (input, init = {}) => {
    const path = String(input);
    if (path.endsWith('/csrf')) return Response.json({ challenge: 'synthetic-csrf' });
    if (path.endsWith('/refresh')) return Response.json({ accountId: organization, accessToken: 'synthetic-test', expiresAt: new Date(now + 900000).toISOString() });
    if (path.endsWith('/me')) return Response.json({ accountId: organization, displayName: 'Test', verifiedEmail: 'test@example.invalid', securityVersion: 1 });
    calls.push({ path, init });
    return Response.json(status === 200 ? path.endsWith('/list') ? [header] : detail : { code: 'RESOURCE_NOT_FOUND' },
      { status, headers: { 'Cache-Control': policy } });
  } });
  try {
    await client.initialize();
    const context = business(['cod.statement.read']);
    await expect(client.readStatement(business(['shipment.finance.read']), { businessDate })).rejects.toThrow('RESOURCE_NOT_FOUND');
    expect(calls).toHaveLength(0);
    const load = () => statementOnDate(selector => client.readStatement(context, selector), organization, businessDate);
    expect(await load()).toEqual(detail);
    expect(calls.map(c => c.path)).toEqual(['list', 'detail'].map(suffix =>
      '/api/v1/customer/organizations/' + organization + '/cod-statements/' + suffix));
    expect(calls.map(c => JSON.parse(String(c.init.body)))).toEqual([{ businessDate }, { settlementId: settlement }]);
    for (const { init } of calls) {
      expect(init).toMatchObject({ method: 'POST', cache: 'no-store', mode: 'same-origin', redirect: 'error',
        headers: { 'X-CSRF-Token': 'synthetic-csrf', Authorization: 'Bearer synthetic-test' } });
      expect(new Headers(init.headers).has('Idempotency-Key')).toBe(false);
    }
    policy = 'private';
    await expect(load()).rejects.toThrow('RESPONSE_INVALID');
    status = 404;
    await expect(load()).rejects.toThrow('RESOURCE_NOT_FOUND');
    expect(calls).toHaveLength(4);
    const selector = { shipment: shipment.reference };
    const required = ['cod.statement.read', 'shipment.draft.read', 'shipment.finance.read'];
    for (const missing of required) {
      await expect(client.readStatement(business(required.filter(p => p !== missing)), selector)).rejects.toThrow('RESOURCE_NOT_FOUND');
    }
    expect(calls).toHaveLength(4);
    const authorized = business(required);
    await expect(client.readStatement(authorized, selector)).rejects.toThrow('RESOURCE_NOT_FOUND');
    expect(calls).toHaveLength(5);
    expect(calls[4].path).toBe('/api/v1/customer/organizations/' + organization + '/cod-statements/shipment');
    expect(calls[4].init).toMatchObject({ method: 'POST', cache: 'no-store', body: JSON.stringify(selector) });
    await expect(client.readStatement(context, { page: 0 })).rejects.toThrow('RESOURCE_NOT_FOUND');
    await expect(client.readStatement(null, { page: -1 })).rejects.toThrow('VALIDATION_FAILED');
    await expect(client.readStatement(null, { page: 0, account: settlement } as { page: number })).rejects.toThrow('VALIDATION_FAILED');
    expect(calls).toHaveLength(5);
    await expect(client.readStatement(null, { page: 0 })).rejects.toThrow('RESOURCE_NOT_FOUND');
    expect(calls[5].path).toBe('/api/v1/customer/cod-statements/history');
    expect(calls[5].init).toMatchObject({ method: 'POST', cache: 'no-store', body: '{"page":"0"}' });
  } finally { client.dispose(); }
});

test('personal reads never accept organization facts or a collection on a cancelled obligation', () => {
  const personal = { ...header, organization: null };
  expect(statementList([personal], null, businessDate)).toEqual([personal]);
  expect(() => statementList([header], null, businessDate)).toThrow('RESPONSE_INVALID');
  expect(() => statementDetail({ ...detail, summary: personal }, organization, settlement)).toThrow('RESPONSE_INVALID');
  const cancelled = { organization: null, shipment: shipment.reference, amountVnd: shipment.amountVnd, collected: false,
    remitted: false, reconciliation: 'CANCELLED', settlement: null, businessDate: null, payment: null };
  expect(shipmentCod(cancelled, null, shipment.reference)).toEqual(cancelled);
  expect(() => shipmentCod({ ...cancelled, collected: true }, null, shipment.reference)).toThrow('RESPONSE_INVALID');
});

test('history requires exact gross and net, a single owner, unique rows and no private fields', () => {
  const totals = { collectedVnd: '53000', pendingReconciliationVnd: '0', heldVnd: '0', pendingSettlementVnd: '0',
    pendingPayoutVnd: '50000', paidVnd: '0', deductionsVnd: '3000' };
  const cash = { shipment: shipment.reference, recordedAt: '2026-12-18T00:00:00Z', grossVnd: '53000',
    reconciliation: 'MATCHED', businessDate, payment: null, netVnd: null, deductionsVnd: null };
  const transfer = { shipment: null, recordedAt: '2026-12-19T02:00:00Z', grossVnd: '53000',
    reconciliation: null, businessDate, payment: 'AWAITING_RESULT', netVnd: '50000', deductionsVnd: '3000' };
  const page = { organization: null, page: 0, total: 2, totals, transactions: [transfer, cash] };
  expect(codHistory(page, null, 0)).toEqual(page);
  for (const bad of [{ ...page, organization }, { ...page, totals: { ...totals, paidVnd: '50000' } },
    { ...page, transactions: [cash, cash] }, { ...page, transactions: [cash, { ...transfer, netVnd: '53000' }] },
    { ...page, transactions: [{ ...cash, reconciliation: 'HOLD' }, transfer] },
    { ...page, transactions: [{ ...cash, accountId: organization }, transfer] }, { ...page, page: 1 }, { ...page, total: 3 }]) {
    expect(() => codHistory(bad, null, 0)).toThrow('RESPONSE_INVALID');
  }
});
