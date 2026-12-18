import { test, expect } from '@playwright/test';
import { statementDetail, statementList } from '../src/customer/merchant-statement-data';

const organization = '10000000-0000-4000-8000-000000000001';
const settlement = '10000000-0000-4000-8000-000000000002';
const businessDate = '2026-12-18';
const header = { organization, settlement, businessDate, grossVnd: '53000', deductionsVnd: '3000',
  netVnd: '50000', payment: 'AWAITING_RESULT' };
const shipment = { reference: '10000000-0000-4000-8000-000000000003', amountVnd: '53000' };
const deduction = { reference: '10000000-0000-4000-8000-000000000004', amountVnd: '3000' };
const detail = { summary: header, shipments: [shipment], deductions: [deduction] };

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
