import { CustomerApiError } from './client';
import { financeUuid } from './finance-charges-data';

export type ReviewEvidenceInput = Readonly<{ caseId: string; caseRevision: number; evidenceId: string; evidenceVersion: number }>;
export type FreightApprovalInput = Readonly<{ obligationId: string; reviewId: string; reviewRevision: number }>;
export type ResolutionInput = Readonly<{ caseId: string; caseRevision: 1; correctingReceiptId: string }>;
export type ReviewInstruction = Readonly<{ kind: 'RESOLVE'; input: ResolutionInput } | { kind: 'REVIEW' | 'CONTROL'; input: ReviewEvidenceInput } | { kind: 'FREIGHT'; input: FreightApprovalInput }>;
export type ReviewReceipt = Readonly<{ id: string; revision: number; approvedVnd?: string; blocked?: boolean }>;
const object = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === 'object' && !Array.isArray(v);
const version = (v: number) => Number.isSafeInteger(v) && v > 0;
export function reviewInstruction(value: ReviewInstruction): ReviewInstruction {
  if (value.kind === 'REVIEW' || value.kind === 'CONTROL') {
    const p = value.input;
    if (Object.keys(p).length === 4 && financeUuid(p.caseId) && version(p.caseRevision)
      && financeUuid(p.evidenceId) && version(p.evidenceVersion)) return Object.freeze({ kind: value.kind, input: Object.freeze({ ...p }) });
  } else if (value.kind === 'RESOLVE') {
    const p = value.input;
    if (Object.keys(p).length === 3 && financeUuid(p.caseId) && p.caseRevision === 1 && financeUuid(p.correctingReceiptId))
      return Object.freeze({ kind: 'RESOLVE', input: Object.freeze({ ...p }) });
  } else if (value.kind === 'FREIGHT') {
    const p = value.input;
    if (Object.keys(p).length === 3 && financeUuid(p.obligationId) && financeUuid(p.reviewId) && version(p.reviewRevision))
      return Object.freeze({ kind: 'FREIGHT', input: Object.freeze({ ...p }) });
  }
  throw new CustomerApiError('VALIDATION_FAILED');
}
export function reviewReceipt(value: unknown, kind: ReviewInstruction['kind'], assignedCase?: string): ReviewReceipt {
  if (kind === 'RESOLVE') {
    if (!object(value) || Object.keys(value).length !== 4 || !financeUuid(assignedCase)
        || value.caseId !== assignedCase || value.revision !== 2 || !financeUuid(value.receiptId)
        || typeof value.recordedAt !== 'string' || !value.recordedAt.endsWith('Z') || !Number.isFinite(Date.parse(value.recordedAt)))
      throw new CustomerApiError('RESPONSE_INVALID');
    return Object.freeze({ id: value.receiptId, revision: 2 });
  }
  const freight = kind === 'FREIGHT', control = kind === 'CONTROL';
  if (!object(value) || Object.keys(value).length !== (control ? 4 : freight ? 3 : 2) || !financeUuid(value.id)
    || !version(Number(value.revision)) || typeof value.revision !== 'number'
    || (freight ? typeof value.approvedVnd !== 'string' || !/^[1-9][0-9]{0,18}$/.test(value.approvedVnd)
      || BigInt(value.approvedVnd) > 9223372036854775807n : 'approvedVnd' in value)
    || (control && (typeof value.blocked !== 'boolean' || typeof value.recordedAt !== 'string'
      || !value.recordedAt.endsWith('Z') || !Number.isFinite(Date.parse(value.recordedAt))))) throw new CustomerApiError('RESPONSE_INVALID');
  return Object.freeze({ id: value.id, revision: value.revision, ...(freight ? { approvedVnd: value.approvedVnd as string } : {}),
    ...(control ? { blocked: value.blocked as boolean } : {}) });
}
