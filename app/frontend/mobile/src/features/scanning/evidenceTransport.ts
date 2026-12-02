export type AssignmentStatus = 'ACTIVE' | 'REVOKED' | 'CLOSED';

export interface AssignmentFixture {
  assignmentId: string;
  code: string;
  status: AssignmentStatus;
  expectedBarcodes: string[];
}

export type ScanRejectionReason =
  | 'INVALID_FORMAT'
  | 'ASSIGNMENT_INVALID'
  | 'NOT_IN_ASSIGNMENT'
  | 'DUPLICATE_SCAN';

export interface ScanValidationResult {
  accepted: boolean;
  barcode: string;
  assignmentId: string;
  reason?: ScanRejectionReason;
  /** Scan never transitions custody per CUR-02 contract. */
  custodyChanged: false;
}

export interface EvidenceFileInput {
  fileName: string;
  mimeType: string;
  sizeBytes: number;
  uri: string;
  checksum?: string;
}

export interface EvidenceMetadata {
  id: string;
  assignmentId: string;
  parcelBarcode?: string;
  actorId: string;
  objectReference: string;
  fileName: string;
  mimeType: string;
  sizeBytes: number;
  checksum: string;
  idempotencyKey: string;
  uploadedAt: string;
  /** Evidence upload never transitions custody per CUR-02 contract. */
  custodyChanged: false;
}

export class ScanEvidenceError extends Error {
  readonly code:
    | 'ASSIGNMENT_INVALID'
    | 'INVALID_FILE_TYPE'
    | 'FILE_TOO_LARGE'
    | 'UPLOAD_FAILED'
    | 'METADATA_FAILED';

  constructor(
    code:
      | 'ASSIGNMENT_INVALID'
      | 'INVALID_FILE_TYPE'
      | 'FILE_TOO_LARGE'
      | 'UPLOAD_FAILED'
      | 'METADATA_FAILED',
    message?: string,
  ) {
    super(message ?? code);
    this.name = 'ScanEvidenceError';
    this.code = code;
  }
}

export interface CourierScanEvidenceTransport {
  getAssignment(assignmentId: string): Promise<AssignmentFixture | null>;
  validateScan(params: {
    assignmentId: string;
    barcode: string;
    scannedBarcodes: string[];
  }): Promise<ScanValidationResult>;
  uploadEvidenceObject(params: {
    assignmentId: string;
    actorId: string;
    idempotencyKey: string;
    file: EvidenceFileInput;
  }): Promise<{ objectReference: string; checksum: string }>;
  commitEvidenceMetadata(params: {
    assignmentId: string;
    parcelBarcode?: string;
    actorId: string;
    objectReference: string;
    file: EvidenceFileInput;
    checksum: string;
    idempotencyKey: string;
  }): Promise<EvidenceMetadata>;
  deleteOrphanObject(objectReference: string): Promise<void>;
  listEvidence(assignmentId: string): Promise<EvidenceMetadata[]>;
}

/**
 * Test-only scoped fixture transport for CUR-02.a (M0).
 * Real M3/M4 label and assignment endpoints will replace this in CUR-02.b.
 */
export function createScopedFixtureEvidenceTransport(options?: {
  assignments?: AssignmentFixture[];
  failUploadOnce?: boolean;
  failMetadataOnce?: boolean;
}): CourierScanEvidenceTransport {
  const assignments = new Map<string, AssignmentFixture>(
    (
      options?.assignments ?? [
        {
          assignmentId: 'fixture-asg-001',
          code: 'ASG-M0-TEST-001',
          status: 'ACTIVE',
          expectedBarcodes: ['PKG-M0-0001', 'PKG-M0-0002'],
        },
      ]
    ).map((item) => [item.assignmentId, item]),
  );

  const idempotencyStore = new Map<string, EvidenceMetadata>();
  const uploadedObjects = new Set<string>();
  const evidenceByAssignment = new Map<string, EvidenceMetadata[]>();
  let failUploadRemaining = options?.failUploadOnce ? 1 : 0;
  let failMetadataRemaining = options?.failMetadataOnce ? 1 : 0;
  let sequence = 0;

  return {
    async getAssignment(assignmentId) {
      return assignments.get(assignmentId) ?? null;
    },

    async validateScan({ assignmentId, barcode, scannedBarcodes }) {
      const normalized = barcode.trim();
      if (!normalized || !/^[A-Za-z0-9_-]{4,40}$/.test(normalized)) {
        return {
          accepted: false,
          barcode: normalized,
          assignmentId,
          reason: 'INVALID_FORMAT',
          custodyChanged: false,
        };
      }

      const assignment = assignments.get(assignmentId);
      if (!assignment || assignment.status !== 'ACTIVE') {
        return {
          accepted: false,
          barcode: normalized,
          assignmentId,
          reason: 'ASSIGNMENT_INVALID',
          custodyChanged: false,
        };
      }

      if (!assignment.expectedBarcodes.includes(normalized)) {
        return {
          accepted: false,
          barcode: normalized,
          assignmentId,
          reason: 'NOT_IN_ASSIGNMENT',
          custodyChanged: false,
        };
      }

      if (scannedBarcodes.includes(normalized)) {
        return {
          accepted: false,
          barcode: normalized,
          assignmentId,
          reason: 'DUPLICATE_SCAN',
          custodyChanged: false,
        };
      }

      return {
        accepted: true,
        barcode: normalized,
        assignmentId,
        custodyChanged: false,
      };
    },

    async uploadEvidenceObject({ assignmentId, actorId, idempotencyKey, file }) {
      const existing = idempotencyStore.get(`${actorId}:${idempotencyKey}`);
      if (existing) {
        return {
          objectReference: existing.objectReference,
          checksum: existing.checksum,
        };
      }

      if (failUploadRemaining > 0) {
        failUploadRemaining -= 1;
        throw new ScanEvidenceError('UPLOAD_FAILED', 'Mất kết nối khi tải tệp bằng chứng.');
      }

      sequence += 1;
      const objectReference = `private-evidence/${assignmentId}/${sequence}-${file.fileName}`;
      uploadedObjects.add(objectReference);
      return {
        objectReference,
        checksum: file.checksum ?? `sha256-fixture-${sequence}`,
      };
    },

    async commitEvidenceMetadata(params) {
      const key = `${params.actorId}:${params.idempotencyKey}`;
      const existing = idempotencyStore.get(key);
      if (existing) {
        return existing;
      }

      if (failMetadataRemaining > 0) {
        failMetadataRemaining -= 1;
        throw new ScanEvidenceError(
          'METADATA_FAILED',
          'Không thể lưu metadata bằng chứng.',
        );
      }

      sequence += 1;
      const record: EvidenceMetadata = {
        id: `evd-fixture-${sequence}`,
        assignmentId: params.assignmentId,
        parcelBarcode: params.parcelBarcode,
        actorId: params.actorId,
        objectReference: params.objectReference,
        fileName: params.file.fileName,
        mimeType: params.file.mimeType,
        sizeBytes: params.file.sizeBytes,
        checksum: params.checksum,
        idempotencyKey: params.idempotencyKey,
        uploadedAt: new Date().toISOString(),
        custodyChanged: false,
      };
      idempotencyStore.set(key, record);
      const list = evidenceByAssignment.get(params.assignmentId) ?? [];
      evidenceByAssignment.set(params.assignmentId, [...list, record]);
      return record;
    },

    async deleteOrphanObject(objectReference) {
      uploadedObjects.delete(objectReference);
    },

    async listEvidence(assignmentId) {
      return [...(evidenceByAssignment.get(assignmentId) ?? [])];
    },
  };
}
