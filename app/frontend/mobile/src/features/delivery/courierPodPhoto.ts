/** Local capture is not a CLEAN verdict, accepted POD, delivery or custody fact. */
export const MAX_POD_PHOTO_BYTES = 5 * 1024 * 1024;
export interface PodPhotoScope { requireCurrent(): void }
export interface PodPhotoMetadata { mime: 'image/jpeg' | 'image/png'; bytes: number; sha256: string }
export interface CapturedPhotoFile {
  readonly uri: string;
  size(): number;
  read(): Promise<Uint8Array>;
  remove(): void;
}
export interface PodPhotoDevice {
  /** Only an actual camera callback may issue this local URI. */
  capture(): Promise<string>;
  adoptCaptured(uri: string): CapturedPhotoFile;
  sha256(bytes: Uint8Array): Promise<string>;
}
export class PodPhotoFailure extends Error {
  constructor(readonly code: 'PHOTO_UNAVAILABLE' | 'PHOTO_TOO_LARGE' | 'PHOTO_REJECTED' | 'PHOTO_BUSY' | 'PHOTO_CLEANUP_UNAVAILABLE') { super(code); }
}
function mime(bytes: Uint8Array): PodPhotoMetadata['mime'] {
  if (bytes.length >= 4 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) return 'image/jpeg';
  if ([137,80,78,71,13,10,26,10].every((value,index) => bytes[index] === value)) return 'image/png';
  throw new PodPhotoFailure('PHOTO_REJECTED');
}
/** Bytes stay in memory; every consumer receives a temporary copy that is wiped. */
export class CapturedPodPhoto {
  private closed = false;
  private removed = false;
  constructor(private readonly scope: PodPhotoScope, private readonly file: CapturedPhotoFile,
    private readonly bytes: Uint8Array, private readonly description: Readonly<PodPhotoMetadata>) {}
  private current() { if (this.closed) throw new PodPhotoFailure('PHOTO_UNAVAILABLE'); this.scope.requireCurrent(); }
  metadata(): Readonly<PodPhotoMetadata> { this.current(); return this.description; }
  previewUri(): string { this.current(); return this.file.uri; }
  async withBytes<T>(work: (bytes: Uint8Array) => Promise<T>): Promise<T> {
    this.current(); const copy = new Uint8Array(this.bytes);
    try { const result = await work(copy); this.current(); return result; }
    finally { copy.fill(0); }
  }
  /** Retriable exact-file cleanup; bytes become inaccessible even if native deletion fails. */
  dispose(): void {
    this.closed = true; this.bytes.fill(0);
    if (this.removed) return;
    try { this.file.remove(); this.removed = true; } catch { throw new PodPhotoFailure('PHOTO_CLEANUP_UNAVAILABLE'); }
  }
  toJSON() { return '[PrivatePodPhoto]'; }
  toString() { return '[PrivatePodPhoto]'; }
}
/** One photo per scoped capture; invalidate on account/security/resource change or unmount. */
export class CourierPodPhotoCapture {
  private photo?: CapturedPodPhoto;
  private cleanup = new Set<CapturedPhotoFile>();
  private running = false;
  private generation = 0;
  constructor(private readonly device: PodPhotoDevice) {}
  clear(): void {
    ++this.generation;
    const photo = this.photo; this.photo = undefined;
    if (photo) { try { photo.dispose(); } catch { this.photo = photo; throw new PodPhotoFailure('PHOTO_CLEANUP_UNAVAILABLE'); } }
    for (const file of this.cleanup) {
      try { file.remove(); this.cleanup.delete(file); } catch { throw new PodPhotoFailure('PHOTO_CLEANUP_UNAVAILABLE'); }
    }
  }
  async capture(scope: PodPhotoScope): Promise<CapturedPodPhoto> {
    if (this.running) throw new PodPhotoFailure('PHOTO_BUSY');
    scope.requireCurrent(); this.clear(); this.running = true;
    const turn = this.generation;
    const current = () => { if (turn !== this.generation) throw new PodPhotoFailure('PHOTO_UNAVAILABLE'); scope.requireCurrent(); };
    let file: CapturedPhotoFile | undefined, bytes: Uint8Array | undefined, issued = false;
    try {
      const uri = await this.device.capture();
      // Adopt before checking a late scope so only this camera output can be cleaned up.
      file = this.device.adoptCaptured(uri); this.cleanup.add(file); current();
      const size = file.size();
      if (!Number.isSafeInteger(size) || size < 1) throw new PodPhotoFailure('PHOTO_REJECTED');
      if (size > MAX_POD_PHOTO_BYTES) throw new PodPhotoFailure('PHOTO_TOO_LARGE');
      bytes = await file.read(); current();
      if (bytes.length !== size || file.size() !== size) throw new PodPhotoFailure('PHOTO_REJECTED');
      const type = mime(bytes), sha256 = await this.device.sha256(bytes); current();
      if (!/^[0-9a-f]{64}$/.test(sha256)) throw new PodPhotoFailure('PHOTO_UNAVAILABLE');
      const captured = new CapturedPodPhoto({ requireCurrent: current }, file, bytes,
        Object.freeze({ mime: type, bytes: size, sha256 }));
      this.cleanup.delete(file); this.photo = captured; issued = true; return captured;
    } catch (failure) {
      if (failure instanceof PodPhotoFailure) throw failure;
      throw new PodPhotoFailure('PHOTO_UNAVAILABLE');
    } finally {
      this.running = false;
      if (!issued) {
        bytes?.fill(0);
        if (file) { try { file.remove(); this.cleanup.delete(file); } catch { /* Retained for exact-file cleanup retry before any future capture. */ } }
      }
    }
  }
}
