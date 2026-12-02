import { CustomerApiError } from './client';
export type PricingScope = { serviceCode: string; datasetVersion: string; originCode: string; destinationCode: string };
export type PricingRates = { intraFirstVnd: number; intraStepVnd: number; interFirstVnd: number; interStepVnd: number };
export type PricingRules = PricingRates & { version: string; stepGrams: number; volumetricDivisor: number; maxParcels: number; maxActualGrams: number; maxDimensionMm: number; maxGirthMm: number; ttlSeconds: number; taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' };
export type PricingCatalog = { routes: { scope: PricingScope; classification: 'INTRA' | 'INTER' }[]; policy: PricingRules };
export type PricingChange = { effectiveFrom: string; rates: PricingRates };
export type PricingDraft = { id: string; version: number; catalog: PricingCatalog; change: PricingChange; createdBy: string; createdAt: string; updatedAt: string; publishedVersion: string | null };
export type PricingOperation = 'CREATE' | 'UPDATE' | 'PUBLISH';
const bad = () => new CustomerApiError('RESPONSE_INVALID');
const obj = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const shape = (v: unknown, keys: string[]): v is Record<string, unknown> => obj(v) && Object.keys(v).length === keys.length && keys.every(k => Object.hasOwn(v, k));
const num = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) > 0;
const date = (v: unknown): v is string => typeof v === 'string' && v.endsWith('Z') && Number.isFinite(Date.parse(v));
export const pricingUuid = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const rateKeys = ['intraFirstVnd', 'intraStepVnd', 'interFirstVnd', 'interStepVnd'];
function rates(v: unknown): v is PricingRates { return shape(v, rateKeys) && rateKeys.every(k => num(v[k])); }
export function pricingCatalog(v: unknown): PricingCatalog {
  if (!shape(v, ['routes', 'policy']) || !Array.isArray(v.routes) || !v.routes.length || v.routes.length > 128 || !shape(v.policy, [...rateKeys, 'version', 'stepGrams', 'volumetricDivisor', 'maxParcels', 'maxActualGrams', 'maxDimensionMm', 'maxGirthMm', 'ttlSeconds', 'taxTreatment'])) throw bad();
  const policy = v.policy;
  if (typeof policy.version !== 'string' || !/^[A-Za-z0-9_-]{1,64}$/.test(policy.version) || policy.taxTreatment !== 'SIMULATION_NOT_TAX_INVOICE' || ![...rateKeys, 'stepGrams', 'volumetricDivisor', 'maxParcels', 'maxActualGrams', 'maxDimensionMm', 'maxGirthMm', 'ttlSeconds'].every(k => num(policy[k]))) throw bad();
  const seen = new Set<string>(); let service: unknown, dataset: unknown;
  for (const r of v.routes) {
    if (!shape(r, ['scope', 'classification']) || !['INTRA', 'INTER'].includes(String(r.classification)) || !shape(r.scope, ['serviceCode', 'datasetVersion', 'originCode', 'destinationCode'])) throw bad();
    const s = r.scope;
    if (!Object.values(s).every(x => typeof x === 'string' && /^[A-Z0-9_-]{1,64}$/.test(x)) || s.originCode === s.destinationCode || service !== undefined && service !== s.serviceCode || dataset !== undefined && dataset !== s.datasetVersion) throw bad();
    service = s.serviceCode; dataset = s.datasetVersion; const key = [s.originCode, s.destinationCode].join(':'); if (seen.has(key)) throw bad(); seen.add(key);
  }
  return v as PricingCatalog;
}
export function pricingDraft(v: unknown): PricingDraft {
  if (!shape(v, ['id', 'version', 'catalog', 'change', 'createdBy', 'createdAt', 'updatedAt', 'publishedVersion']) || !pricingUuid(v.id) || !pricingUuid(v.createdBy) || !num(v.version) || !date(v.createdAt) || !date(v.updatedAt) || Date.parse(v.updatedAt) < Date.parse(v.createdAt) || v.publishedVersion !== null && (typeof v.publishedVersion !== 'string' || !/^[A-Z0-9_-]{1,64}$/.test(v.publishedVersion)) || !shape(v.change, ['effectiveFrom', 'rates']) || !date(v.change.effectiveFrom) || !rates(v.change.rates)) throw bad();
  pricingCatalog(v.catalog); return v as PricingDraft;
}
export function pricingPage(v: unknown) {
  if (!shape(v, ['catalog', 'items', 'page', 'hasNext']) || !Array.isArray(v.items) || v.items.length > 20 || !Number.isSafeInteger(v.page) || Number(v.page) < 0 || Number(v.page) > 1000 || typeof v.hasNext !== 'boolean') throw bad();
  const catalog = pricingCatalog(v.catalog), items = v.items.map(pricingDraft); if (new Set(items.map(d => d.id)).size !== items.length) throw bad();
  return { catalog, items, page: Number(v.page), hasNext: v.hasNext };
}
export function pricingReceipt(v: unknown, key: string, operation: PricingOperation, actor: string): PricingDraft {
  if (!shape(v, ['actor', 'key', 'binding', 'result', 'recordedAt']) || v.actor !== actor || !pricingUuid(v.actor) || v.key !== key || !date(v.recordedAt) || !shape(v.binding, ['operation', 'target', 'expectedVersion', 'change']) || v.binding.operation !== operation) throw bad();
  const draft = pricingDraft(v.result), b = v.binding;
  if (operation === 'CREATE' ? b.target !== null || b.expectedVersion !== 0 || draft.version !== 1 : b.target !== draft.id || !num(b.expectedVersion) || draft.version !== b.expectedVersion + 1) throw bad();
  if (operation === 'PUBLISH') { if (b.change !== null || !draft.publishedVersion) throw bad(); }
  else if (!shape(b.change, ['effectiveFrom', 'rates']) || !date(b.change.effectiveFrom) || !rates(b.change.rates) || Date.parse(b.change.effectiveFrom) !== Date.parse(draft.change.effectiveFrom) || !rateKeys.every(k => (b.change as PricingChange).rates[k as keyof PricingRates] === draft.change.rates[k as keyof PricingRates]) || draft.publishedVersion !== null) throw bad();
  return draft;
}
export function pricingPreview(v: unknown) {
  if (!shape(v, ['feeLines', 'totalVnd', 'currency', 'taxTreatment']) || !Array.isArray(v.feeLines) || !v.feeLines.length || v.feeLines.length > 100 || !num(v.totalVnd) || v.currency !== 'VND' || v.taxTreatment !== 'SIMULATION_NOT_TAX_INVOICE') throw bad();
  let total = 0; v.feeLines.forEach((line, i) => { if (!shape(line, ['parcelNumber', 'actualGrams', 'chargeableGrams', 'feeVnd']) || line.parcelNumber !== i + 1 || !Object.values(line).every(num)) throw bad(); total += Number(line.feeVnd); }); if (total !== v.totalVnd) throw bad(); return { totalVnd: v.totalVnd, currency: v.currency };
}
