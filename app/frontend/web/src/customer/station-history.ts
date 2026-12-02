import { CustomerApiError } from './client';

export type IntakeReceiptDetail = {
  receipt: { operation: 'ACCEPT'; targetId: string; shipmentId: string; outcome: 'COMMITTED' };
  actorId: string; occurredAt: string;
  parcels: { parcelId: string; scanId: string; stationCode: string }[];
};
export type IntakeHistory = { shipmentId: string; stationCode: string; acceptance: IntakeReceiptDetail | null };
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const uuid = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
export function parseIntakeHistory(value: unknown, code: string, id: string, actorId: string | undefined): IntakeHistory {
  const invalid = () => new CustomerApiError('RESPONSE_INVALID');
  if (!uuid(actorId) || !object(value) || Object.keys(value).length !== 3 || value.shipmentId !== id || value.stationCode !== code || !('acceptance' in value)) throw invalid();
  if (value.acceptance === null) return value as IntakeHistory;
  const a = value.acceptance;
  if (!object(a) || Object.keys(a).length !== 4 || a.actorId !== actorId || typeof a.occurredAt !== 'string' || !Number.isFinite(Date.parse(a.occurredAt)) || !object(a.receipt) || Object.keys(a.receipt).length !== 4 || a.receipt.operation !== 'ACCEPT' || a.receipt.outcome !== 'COMMITTED' || !uuid(a.receipt.targetId) || a.receipt.shipmentId !== id || !Array.isArray(a.parcels) || a.parcels.length < 1 || a.parcels.length > 5) throw invalid();
  for (const p of a.parcels) if (!object(p) || Object.keys(p).length !== 3 || !uuid(p.parcelId) || !uuid(p.scanId) || p.stationCode !== code) throw invalid();
  if (new Set(a.parcels.map(p => p.parcelId)).size !== a.parcels.length || new Set(a.parcels.map(p => p.scanId)).size !== a.parcels.length) throw invalid();
  return value as IntakeHistory;
}
