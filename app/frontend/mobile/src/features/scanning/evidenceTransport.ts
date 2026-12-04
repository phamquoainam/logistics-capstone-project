export type AssignmentStatus = 'ACTIVE' | 'REVOKED' | 'CLOSED';

export interface CourierAssignment {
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
  getAssignment(assignmentId: string): Promise<CourierAssignment | null>;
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
