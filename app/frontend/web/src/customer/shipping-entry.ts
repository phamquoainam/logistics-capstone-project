import type { BusinessQuote, DraftParcel, PilotCatalog, PilotQuote } from './client';

export function matchesQuotedRoute(quote: Pick<PilotQuote, 'route'>, requested: PilotQuote['route'] | undefined) {
  const route = quote.route;
  return !!requested && route.originCode === requested.originCode && route.destinationCode === requested.destinationCode
    && route.dropOffCode === requested.dropOffCode && route.datasetVersion === requested.datasetVersion
    && route.classification === requested.classification;
}

// Parcel number is positional in a quote. Compare the original measurements,
// never the chargeable weight or the order in which keys arrived in JSON.
export function quoteMatchesParcels(quote: Pick<PilotQuote, 'parcels'>, parcels: Readonly<PilotQuote['parcels']>) {
  return quote.parcels.length === parcels.length && quote.parcels.every((quoted, index) => {
    const parcel = parcels[index];
    return quoted.weightGrams === parcel.weightGrams && quoted.lengthMm === parcel.lengthMm
      && quoted.widthMm === parcel.widthMm && quoted.heightMm === parcel.heightMm;
  });
}

// Only usage and server time can change after a quote is issued. Compare typed facts,
// including the per-parcel fee split, before exporting or accepting a Booking response.
export function sameQuoteSnapshot(accepted: PilotQuote | BusinessQuote, current: PilotQuote | BusinessQuote) {
  const sameScope = 'organizationId' in accepted
    ? 'organizationId' in current && accepted.organizationId === current.organizationId
      && accepted.facilityId === current.facilityId && accepted.creatorAccountId === current.creatorAccountId
      && accepted.preparationId === current.preparationId && accepted.preparationVersion === current.preparationVersion
      && accepted.contractId === current.contractId && accepted.contractVersion === current.contractVersion
    : 'accountId' in current && accepted.accountId === current.accountId
      && accepted.draftId === current.draftId && accepted.draftVersion === current.draftVersion;
  return sameScope && accepted.id === current.id && accepted.tariffVersion === current.tariffVersion
    && accepted.totalVnd === current.totalVnd && accepted.taxTreatment === current.taxTreatment
    && accepted.createdAt === current.createdAt && accepted.expiresAt === current.expiresAt
    && matchesQuotedRoute(current, accepted.route) && quoteMatchesParcels(current, accepted.parcels)
    && accepted.feeLines.length === current.feeLines.length && accepted.feeLines.every((line, i) => {
      const other = current.feeLines[i];
      return line.parcelNumber === other.parcelNumber && line.actualGrams === other.actualGrams
        && line.chargeableGrams === other.chargeableGrams && line.feeVnd === other.feeVnd;
    });
}

/** Explain an already-issued server fee only when the immutable tariff agrees. Never issues a price. */
export function quotedFeeBreakdown(quote: Pick<PilotQuote, 'tariffVersion' | 'route'>, line: PilotQuote['feeLines'][number], tariff: PilotCatalog['tariff']) {
  if (quote.tariffVersion !== tariff.version || line.chargeableGrams % tariff.stepGrams !== 0) return undefined;
  const local = quote.route.classification === 'LOCAL';
  const base = local ? tariff.local?.firstVnd : quote.route.classification === 'INTRA' ? tariff.intraFirstVnd : tariff.interFirstVnd;
  const step = local ? tariff.local?.stepVnd : quote.route.classification === 'INTRA' ? tariff.intraStepVnd : tariff.interStepVnd;
  if (!base || !step) return undefined;
  const steps = line.chargeableGrams / tariff.stepGrams - 1, additional = steps * step;
  return steps >= 0 && base + additional === line.feeVnd ? { base, additional, steps } : undefined;
}

/** No measured facts are assumed on behalf of the sender. */
export const emptyParcel = (): DraftParcel => ({ description: '', quantity: 1, weightGrams: NaN, lengthMm: NaN, widthMm: NaN, heightMm: NaN, declaredValueVnd: 0 });

/** Presentation preflight only; authoritative eligibility is always checked by Backend. */
export function parcelServiceIssues(parcels: DraftParcel[], limits: PilotCatalog['tariff']): string[] {
  const issues: string[] = [];
  if (!parcels.length || parcels.length > limits.maxParcels) issues.push(`Dịch vụ nhận từ 1 đến ${limits.maxParcels} kiện.`);
  parcels.forEach((p, index) => {
    const label = `Kiện ${index + 1}`;
    if (![p.weightGrams, p.lengthMm, p.widthMm, p.heightMm].every(v => Number.isSafeInteger(v) && v > 0)) { issues.push(`${label}: cần khai đầy đủ trọng lượng và kích thước.`); return; }
    if (p.weightGrams > limits.maxActualGrams) issues.push(`${label}: trọng lượng thực vượt ${limits.maxActualGrams / 1000} kg.`);
    if (Math.max(p.lengthMm, p.widthMm, p.heightMm) > limits.maxDimensionMm) issues.push(`${label}: mỗi chiều không được vượt ${limits.maxDimensionMm / 10} cm.`);
    if (p.lengthMm + 2 * (p.widthMm + p.heightMm) > limits.maxGirthMm) issues.push(`${label}: L + 2(R + C) vượt ${limits.maxGirthMm / 10} cm.`);
  });
  return issues;
}

/** Human centimetres -> the existing integer millimetre contract, without float rounding. */
export function centimetresToMillimetres(value: string): number {
  const match = /^(\d+)(?:\.(\d))?$/.exec(value);
  if (!match) return Number.NaN;
  const result = Number(match[1]) * 10 + Number(match[2] ?? '0');
  return Number.isSafeInteger(result) && result >= 1 && result <= 1_000_000 ? result : Number.NaN;
}

/** Facts per physical Parcel: quantity is its contents, not a price/weight multiplier. */
export function parcelTotals(parcels: DraftParcel[]) {
  const sum = (field: 'weightGrams' | 'declaredValueVnd') => parcels.every(p => Number.isSafeInteger(p[field]) && p[field] >= (field === 'weightGrams' ? 1 : 0))
    ? parcels.reduce((total, p) => total + p[field], 0) : undefined;
  return { parcels: parcels.length, weightGrams: sum('weightGrams'), declaredValueVnd: sum('declaredValueVnd') };
}
