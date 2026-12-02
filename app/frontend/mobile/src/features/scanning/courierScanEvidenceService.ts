import {
  ScanEvidenceError,
  type CourierScanEvidenceTransport,
  type EvidenceFileInput,
  type EvidenceMetadata,
  type ScanValidationResult,
} from './evidenceTransport';

const ALLOWED_MIME_TYPES = new Set([
  'image/jpeg',
  'image/png',
  'application/pdf',
]);
const MAX_EVIDENCE_BYTES = 10 * 1024 * 1024; // 10 MiB

export class CourierScanEvidenceService {
  private readonly transport: CourierScanEvidenceTransport;

  constructor(transport: CourierScanEvidenceTransport) {
    this.transport = transport;
  }

  async scanBarcode(params: {
    assignmentId: string;
    barcode: string;
    scannedBarcodes: string[];
  }): Promise<ScanValidationResult> {
    return this.transport.validateScan(params);
  }

  async uploadEvidence(params: {
    assignmentId: string;
    parcelBarcode?: string;
    actorId: string;
    idempotencyKey: string;
    file: EvidenceFileInput;
  }): Promise<EvidenceMetadata> {
    const assignment = await this.transport.getAssignment(params.assignmentId);
    if (!assignment || assignment.status !== 'ACTIVE') {
      throw new ScanEvidenceError(
        'ASSIGNMENT_INVALID',
        'Chỉ được tải lên bằng chứng khi nhiệm vụ đang hợp lệ.',
      );
    }

    if (!ALLOWED_MIME_TYPES.has(params.file.mimeType)) {
      throw new ScanEvidenceError(
        'INVALID_FILE_TYPE',
        'Loại tệp không hợp lệ. Chỉ chấp nhận JPG, PNG hoặc PDF.',
      );
    }

    if (params.file.sizeBytes <= 0 || params.file.sizeBytes > MAX_EVIDENCE_BYTES) {
      throw new ScanEvidenceError(
        'FILE_TOO_LARGE',
        'Dung lượng tệp không hợp lệ (tối đa 10 MB).',
      );
    }

    const { objectReference, checksum } = await this.transport.uploadEvidenceObject({
      assignmentId: params.assignmentId,
      actorId: params.actorId,
      idempotencyKey: params.idempotencyKey,
      file: params.file,
    });

    try {
      return await this.transport.commitEvidenceMetadata({
        assignmentId: params.assignmentId,
        parcelBarcode: params.parcelBarcode,
        actorId: params.actorId,
        objectReference,
        file: params.file,
        checksum,
        idempotencyKey: params.idempotencyKey,
      });
    } catch (error) {
      // Clean up orphan object if metadata commit fails.
      try {
        await this.transport.deleteOrphanObject(objectReference);
      } catch {
        // Best-effort orphan cleanup; keep original error.
      }
      throw error;
    }
  }

  async listEvidence(assignmentId: string): Promise<EvidenceMetadata[]> {
    return this.transport.listEvidence(assignmentId);
  }
}
