import { Directory, File, Paths } from 'expo-file-system';
import { CryptoDigestAlgorithm, digest } from 'expo-crypto';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import { MAX_POD_PHOTO_BYTES, type CapturedPodPhoto, type PodPhotoMetadata, type PodPhotoScope } from '../../features/delivery/courierPodPhoto';

export interface CourierPodUploadFiles {
  save(id: string, photo: CapturedPodPhoto): Promise<void>;
  withBytes<T>(id: string, expected: PodPhotoMetadata, scope: PodPhotoScope, work: (bytes: Uint8Array) => Promise<T>): Promise<T>;
  remove(id: string): void;
  cleanupExcept(ids: string | readonly string[] | null): void;
}
/** Disposable private app cache, separate from the camera/linehaul/other evidence.
 * Only an original journal UUID selects a file; caller paths never enter this store. */
export class ExpoCourierPodUploadFiles implements CourierPodUploadFiles {
  private root(): Directory { return new Directory(Paths.cache,'courier-pod-upload-v1'); }
  private file(id: string): File {
    if (!deliveryUuid(id)) throw new Error('POD_LOCAL_FILE_INVALID');
    return new File(this.root(),id+'.pod');
  }
  async save(id: string, photo: CapturedPodPhoto): Promise<void> {
    const root = this.root(); root.create({ idempotent: true, intermediates: true }); const file = this.file(id);
    let created = false;
    try { await photo.withBytes(async bytes => { file.create(); created = true; file.write(bytes); }); }
    catch (failure) { if (created && file.exists) file.delete(); throw failure; }
  }
  async withBytes<T>(id: string, expected: PodPhotoMetadata, scope: PodPhotoScope, work: (bytes: Uint8Array) => Promise<T>): Promise<T> {
    scope.requireCurrent(); const file = this.file(id);
    if (!file.exists || file.size < 1 || file.size > MAX_POD_PHOTO_BYTES || file.size !== expected.bytes) throw new Error('POD_LOCAL_FILE_UNAVAILABLE');
    const bytes = await file.bytes();
    try {
      scope.requireCurrent();
      if (bytes.length !== expected.bytes || file.size !== expected.bytes) throw new Error('POD_LOCAL_FILE_UNAVAILABLE');
      const jpeg = bytes.length >= 4 && bytes[0] === 255 && bytes[1] === 216 && bytes[2] === 255;
      const png = [137,80,78,71,13,10,26,10].every((part,index) => bytes[index] === part);
      if (expected.mime === 'image/jpeg' ? !jpeg : !png) throw new Error('POD_LOCAL_FILE_UNAVAILABLE');
      const hashed = await digest(CryptoDigestAlgorithm.SHA256,bytes); scope.requireCurrent();
      if (Array.from(new Uint8Array(hashed),part => part.toString(16).padStart(2,'0')).join('') !== expected.sha256) throw new Error('POD_LOCAL_FILE_UNAVAILABLE');
      const result = await work(bytes); scope.requireCurrent(); return result;
    } finally { bytes.fill(0); }
  }
  remove(id: string): void { const file = this.file(id); if (file.exists) file.delete(); }
  cleanupExcept(ids: string | readonly string[] | null): void {
    // A replacement must retain both originals until the server commits the
    // superseding reservation. This is local retention, never upload authority.
    const protectedIds = ids === null ? [] : typeof ids === 'string' ? [ids] : ids;
    if (!Array.isArray(protectedIds) || protectedIds.length > 2 || protectedIds.some(id => !deliveryUuid(id))
      || new Set(protectedIds).size !== protectedIds.length) throw new Error('POD_LOCAL_FILE_INVALID');
    const protectedNames = new Set(protectedIds.map(id => id+'.pod'));
    const root = this.root(); if (!root.exists) return;
    let deleted = 0;
    for (const item of root.list()) {
      if (!(item instanceof File) || !/^[a-f0-9-]{36}\.pod$/.test(item.name) || !deliveryUuid(item.name.slice(0,-4)) || protectedNames.has(item.name)) continue;
      if (item.uri !== this.file(item.name.slice(0,-4)).uri) throw new Error('POD_LOCAL_FILE_INVALID');
      item.delete(); if (++deleted === 50) break;
    }
  }
}
