import { CustomerApiError } from './client';

type Step =
  | { action: 'revision'; checkedInPerson: boolean; consent: boolean }
  | { action: 'quote' }
  | { action: 'booking'; quote: string }
  | { action: 'payment'; quote: string; bookingKey: string; receivedVnd: number }
  | { action: 'scans'; paymentKey: string; barcode: string }
  | { action: 'acceptance'; paymentKey: string; scans: string[]; inspection: 'MATCHED' };

export type CounterCommand = Step & { key: string };
export type CounterResult =
  | { action: 'revision'; version: number }
  | { action: 'quote'; quote: string; amountVnd: number; parcels: number; expiresAt: string }
  | { action: 'booking'; shipment: string; amountVnd: number }
  | { action: 'payment'; receipt: string; receivedVnd: number }
  | { action: 'scans'; scan: string }
  | { action: 'acceptance'; receipt: string; parcels: number };

const validVnd = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v > 0;
const invalid = (): never => { throw new CustomerApiError('VALIDATION_FAILED'); };

// Construct a closed payload before waiting on the OPS lock. Never spread authority or actor fields.
export function counterBody(step: Step, checkId: (id: string) => string) {
  switch (step.action) {
    case 'revision':
      if (step.checkedInPerson !== true || step.consent !== true) return invalid();
      return { checkedInPerson: true, consent: true };
    case 'quote': return {};
    case 'booking': return { quote: checkId(step.quote) };
    case 'payment':
      if (!validVnd(step.receivedVnd)) return invalid();
      return { quote: checkId(step.quote), bookingKey: checkId(step.bookingKey), receivedVnd: step.receivedVnd };
    case 'scans':
      if (typeof step.barcode !== 'string' || !/^AP-P-[a-f0-9]{32}$/.test(step.barcode)) return invalid();
      return { paymentKey: checkId(step.paymentKey), barcode: step.barcode };
    case 'acceptance': {
      if (!Array.isArray(step.scans) || !step.scans.length || step.scans.length > 5
          || step.inspection !== 'MATCHED' || new Set(step.scans).size !== step.scans.length) return invalid();
      return { paymentKey: checkId(step.paymentKey), scans: step.scans.map(checkId), inspection: 'MATCHED' };
    }
    default: return invalid();
  }
}

export function counterResult(step: Step, input: unknown, id: (v: unknown) => v is string): CounterResult {
  if (!input || typeof input !== 'object' || Array.isArray(input)) throw new CustomerApiError('OUTCOME_UNKNOWN');
  const data = input as Record<string, unknown>;
  const size = Object.keys(data).length;
  const action = step.action;
  switch (action) {
    case 'revision':
      if (size === 1 && data.version === 1) return { action, version: 1 };
      break;
    case 'quote':
      if (size === 4 && id(data.quote) && validVnd(data.amountVnd) && typeof data.expiresAt === 'string'
          && typeof data.parcels === 'number' && Number.isInteger(data.parcels) && data.parcels >= 1 && data.parcels <= 5
          && Number.isFinite(Date.parse(data.expiresAt)))
        return { action, quote: data.quote, amountVnd: data.amountVnd, parcels: data.parcels, expiresAt: data.expiresAt };
      break;
    case 'booking':
      if (size === 2 && id(data.shipment) && validVnd(data.amountVnd)) return { action, shipment: data.shipment, amountVnd: data.amountVnd };
      break;
    case 'payment':
      if (size === 2 && id(data.receipt) && data.receivedVnd === step.receivedVnd)
        return { action, receipt: data.receipt, receivedVnd: step.receivedVnd };
      break;
    case 'scans':
      if (size === 1 && id(data.scan)) return { action, scan: data.scan };
      break;
    case 'acceptance':
      if (size === 2 && id(data.receipt) && data.parcels === step.scans.length)
        return { action, receipt: data.receipt, parcels: step.scans.length };
  }
  throw new CustomerApiError('OUTCOME_UNKNOWN');
}
