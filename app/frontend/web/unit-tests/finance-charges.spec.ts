import { test, expect } from '@playwright/test';
import { financeCharge, financeChargeDetail, financeChargePage, financeChargeQuery } from '../src/customer/finance-charges-data';

const id = '10000000-0000-4000-8000-000000000001', shipment = '20000000-0000-4000-8000-000000000001';
const quote = '30000000-0000-4000-8000-000000000001', org = '40000000-0000-4000-8000-000000000001';
const charge = { id, shipmentId: shipment, quoteId: quote, ownerType: 'PERSONAL', organizationId: null, facilityId: null,
  amountVnd: 59000, currency: 'VND', state: 'UNPAID', payer: 'SENDER', method: 'CASH_ON_HANDOVER', policyVersion: 'BR13-LOCAL-PILOT-01', createdAt: '2026-12-03T00:00:00Z' };
const booking = { shipmentCode: 'AP-TEST', quoteId: quote, tariffVersion: 'HISTORICAL', contractId: null, contractVersion: null,
  feeLines: [{ parcelNumber: 1, actualGrams: 700, chargeableGrams: 1000, feeVnd: 28000 }, { parcelNumber: 2, actualGrams: 1100, chargeableGrams: 1500, feeVnd: 31000 }], totalVnd: 59000, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' };

test('Charges require exact minimal UNPAID facts and distinguish Personal/Business ownership', () => {
  expect(financeCharge(charge).amountVnd).toBe(59000);
  expect(financeCharge({ ...charge, ownerType: 'BUSINESS', organizationId: org, policyVersion: 'BR13-BUSINESS-LOCAL-01' }).ownerType).toBe('BUSINESS');
  for (const changed of [{ state: 'PAID' }, { amountVnd: Number.MAX_SAFE_INTEGER + 1 }, { recipientPhone: 'EXTRA' }, { organizationId: org }, { createdAt: 'invalid' }, { id: '00000000-0000-0000-0000-000000000000' }, { currency: 'USD' }])
    expect(() => financeCharge({ ...charge, ...changed })).toThrow();
  expect(() => financeCharge({ ...charge, ownerType: 'BUSINESS', policyVersion: 'BR13-BUSINESS-LOCAL-01' })).toThrow();
});
test('detail binds obligation, Quote, immutable amount and exact fee-line sum', () => {
  expect(financeChargeDetail({ charge, booking }, id).booking.tariffVersion).toBe('HISTORICAL');
  expect(() => financeChargeDetail({ charge, booking }, shipment)).toThrow();
  for (const changed of [{ quoteId: shipment }, { totalVnd: 1 }, { taxTreatment: 'TAX_INVOICE' }, { contractId: org, contractVersion: 1 },
    { feeLines: [booking.feeLines[0]] }, { feeLines: [{ ...booking.feeLines[0], parcelNumber: 2 }, booking.feeLines[1]] },
    { feeLines: [{ ...booking.feeLines[0], feeVnd: 1 }, booking.feeLines[1]] }])
    expect(() => financeChargeDetail({ charge, booking: { ...booking, ...changed } }, id)).toThrow();
  const business = { ...charge, ownerType: 'BUSINESS', organizationId: org, policyVersion: 'BR13-BUSINESS-LOCAL-01' };
  expect(() => financeChargeDetail({ charge: business, booking }, id)).toThrow();
  expect(financeChargeDetail({ charge: business, booking: { ...booking, contractId: org, contractVersion: 1 } }, id).charge.ownerType).toBe('BUSINESS');
});
test('paging parser rejects duplicate IDs, extra data and inconsistent cursor', () => {
  expect(financeChargePage({ items: [], nextCursor: null }, 20).items).toEqual([]);
  expect(financeChargePage({ items: [charge], nextCursor: 'safe_cursor' }, 1).nextCursor).toBe('safe_cursor');
  for (const value of [{ items: [charge, charge], nextCursor: null }, { items: [], nextCursor: 'cursor' }, { items: [charge], nextCursor: '../private' }, { items: [], nextCursor: null, secret: 'EXTRA' }])
    expect(() => financeChargePage(value, 20)).toThrow();
});
test('request builder only permits supported locators, filters and bounded paging', () => {
  const query = financeChargeQuery({ size: 20, shipmentId: shipment, ownerType: 'BUSINESS', state: 'UNPAID', from: '2026-12-03T00:00:00Z', until: '2026-12-04T00:00:00Z' }, 'current_cursor');
  expect(new URLSearchParams(query).get('shipmentId')).toBe(shipment);
  expect(new URLSearchParams(query).get('cursor')).toBe('current_cursor');
  for (const filter of [{ size: 0 }, { size: 101 }, { size: 20, shipmentId: 'invalid' }, { size: 20, from: '2026-12-04T00:00:00Z', until: '2026-12-03T00:00:00Z' }, { size: 20, from: 'invalid' }])
    expect(() => financeChargeQuery(filter)).toThrow();
  expect(() => financeChargeQuery({ size: 20 }, '../foreign')).toThrow();
});

test('balance is optional, exact and distinct from the immutable booking and COD', () => {
  const balance = { paidVnd: 9000, deductedVnd: 20000, reservedVnd: 20000, releasedVnd: 0, outstandingVnd: 30000 };
  expect(financeChargeDetail({ charge, booking, balance }, id).balance).toEqual(balance);
  expect(financeChargeDetail({ charge, booking, balance: null }, id).balance).toBeUndefined();
  for (const change of [{ paidVnd: -1 }, { outstandingVnd: 50000 }, { reservedVnd: 30001 },
    { releasedVnd: 9000, paidVnd: 0 }, { codVnd: 1000 }, { deductedVnd: 20000.1 }])
    expect(() => financeChargeDetail({ charge, booking, balance: { ...balance, ...change } }, id)).toThrow();
});
