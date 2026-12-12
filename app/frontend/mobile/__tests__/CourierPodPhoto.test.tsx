import type { CameraView } from 'expo-camera';
import { digest } from 'expo-crypto';
import { adoptExpoCameraCachePhoto, captureExpoCameraPicture, createExpoPodPhotoCapture } from '../src/platform/evidence/expoPodPhotoCapture';
import { MAX_POD_PHOTO_BYTES, PodPhotoFailure } from '../src/features/delivery/courierPodPhoto';

type MockCrypto = { createHash(algorithm: string): { update(bytes: Uint8Array): { digest(): Uint8Array } } };
const mockFiles = new Map<string, { bytes: Uint8Array; size?: number; failDelete?: boolean }>();
const mockRemoved: string[] = [], mockRead: string[] = [];
jest.mock('expo-file-system', () => ({
  Paths: { cache: { uri: 'file:///private/app/cache/' } },
  File: class {
    readonly uri: string;
    constructor(value: string) { this.uri = value; }
    get exists() { return mockFiles.has(this.uri); }
    get size() { const file = mockFiles.get(this.uri)!; return file.size ?? file.bytes.length; }
    async bytes() { mockRead.push(this.uri); return new Uint8Array(mockFiles.get(this.uri)!.bytes); }
    delete() { if (mockFiles.get(this.uri)?.failDelete) throw new Error('private native failure'); mockFiles.delete(this.uri); mockRemoved.push(this.uri); }
  },
}));
jest.mock('expo-crypto', () => ({
  CryptoDigestAlgorithm: { SHA256: 'SHA-256' },
  digest: jest.fn(async (_algorithm: string, bytes: Uint8Array) => {
    const crypto = jest.requireActual<MockCrypto>('node:crypto');
    return new Uint8Array(crypto.createHash('sha256').update(bytes).digest()).buffer;
  }),
}));
const URI = 'file:///private/app/cache/captured-photo.jpg';
const JPEG = new Uint8Array([255,216,255,224,255,217]);
function fixture() {
  let active = true, ready = true, uri = URI;
  const scope = { requireCurrent: () => { if (!active) throw new Error('old scope'); } };
  const camera = { takePictureAsync: jest.fn(async () => { mockFiles.set(uri, { bytes: JPEG }); return { uri, width: 1280, height: 720 }; }) };
  const capture = createExpoPodPhotoCapture(() => camera as unknown as CameraView, () => ready);
  return { capture, camera, scope, revoke: () => { active = false; }, notReady: () => { ready = false; }, uri: (value: string) => { uri = value; } };
}
beforeEach(() => { mockFiles.clear(); mockRemoved.length = 0; mockRead.length = 0; jest.clearAllMocks(); });

it('uses actual SDK capture options and private bytes with no local CLEAN delivery or timestamp claim', async () => {
  const f = fixture(), photo = await f.capture.capture(f.scope);
  expect(f.camera.takePictureAsync).toHaveBeenCalledWith({ quality: 0.8, imageType: 'jpg', base64: false, exif: false, skipProcessing: false });
  expect(photo.metadata()).toEqual({ mime: 'image/jpeg', bytes: JPEG.length, sha256: 'a96021502fb4a8df642108f90ae9ffc50c75d2d925e8c6c391a66cb366f0ca83' });
  expect(photo.previewUri()).toBe(URI); expect(JSON.stringify(photo)).toBe('"[PrivatePodPhoto]"');
  let supplied: Uint8Array | undefined;
  expect(await photo.withBytes(async bytes => { supplied = bytes; expect(bytes).toEqual(JPEG); return 'uploaded'; })).toBe('uploaded');
  expect(Array.from(supplied!)).toEqual(Array(JPEG.length).fill(0));
  f.capture.clear(); expect(mockRemoved).toEqual([URI]); expect(() => photo.metadata()).toThrow();
});
it('requires the camera-ready callback and original live scope before touching native camera or files', async () => {
  const f = fixture(); f.notReady(); await expect(f.capture.capture(f.scope)).rejects.toMatchObject({ code: 'PHOTO_UNAVAILABLE' });
  expect(f.camera.takePictureAsync).not.toHaveBeenCalled(); expect(mockRead).toEqual([]);
  f.revoke(); await expect(f.capture.capture(f.scope)).rejects.toThrow(); expect(f.camera.takePictureAsync).not.toHaveBeenCalled();
});
it('checks five MiB before reading and rejects unsupported bytes with exact-file cleanup', async () => {
  const f = fixture(); f.camera.takePictureAsync.mockImplementationOnce(async () => { mockFiles.set(URI, { bytes: JPEG, size: MAX_POD_PHOTO_BYTES + 1 }); return { uri: URI, width: 1, height: 1 }; });
  await expect(f.capture.capture(f.scope)).rejects.toMatchObject({ code: 'PHOTO_TOO_LARGE' }); expect(mockRead).toEqual([]); expect(mockRemoved).toEqual([URI]);
  f.camera.takePictureAsync.mockImplementationOnce(async () => { mockFiles.set(URI, { bytes: new Uint8Array([37,80,68,70]) }); return { uri: URI, width: 1, height: 1 }; });
  await expect(f.capture.capture(f.scope)).rejects.toMatchObject({ code: 'PHOTO_REJECTED' }); expect(mockRemoved).toEqual([URI,URI]);
});
it('cannot adopt or delete a foreign public network encoded or normalized traversal URI', async () => {
  for (const uri of ['https://example.invalid/image.jpg','file:///public/image.jpg','file:///private/app/cache/../cache/other.jpg','file:///private/app/cache/%2e%2e/cache/other.jpg','file:///private/app/cache/a%2fb.jpg','file:///private/app/cache/a.jpg?other=1','file:///private/app/cache/a.jpg#fragment']) {
    const f = fixture(); f.uri(uri); await expect(f.capture.capture(f.scope)).rejects.toBeInstanceOf(PodPhotoFailure);
  }
  expect(mockRead).toEqual([]); expect(mockRemoved).toEqual([]);
});
it('cleans only the actual returned photo when authority changes while the camera is pending', async () => {
  const f = fixture(); let finish!: () => void;
  f.camera.takePictureAsync.mockImplementationOnce(() => new Promise(resolve => { finish = () => { mockFiles.set(URI, { bytes: JPEG }); resolve({ uri: URI, width: 1, height: 1 }); }; }));
  const pending = f.capture.capture(f.scope); await expect(f.capture.capture(f.scope)).rejects.toMatchObject({ code: 'PHOTO_BUSY' }); f.revoke(); finish();
  await expect(pending).rejects.toMatchObject({ code: 'PHOTO_UNAVAILABLE' }); expect(mockRemoved).toEqual([URI]); expect(mockRead).toEqual([]);
});
it('invalidates late hash results after clear and wipes read bytes without issuing a photo', async () => {
  const f = fixture(); let finish!: (value: ArrayBuffer) => void, hashStarted!: (bytes: Uint8Array) => void;
  const hashing = new Promise<Uint8Array>(resolve => { hashStarted = resolve; });
  jest.mocked(digest).mockImplementationOnce((_algorithm, bytes) => new Promise(resolve => {
    finish = resolve;
    hashStarted(bytes as Uint8Array);
  }));
  const pending = f.capture.capture(f.scope);
  const input = await hashing;
  f.capture.clear(); finish(new Uint8Array(32).buffer);
  await expect(pending).rejects.toMatchObject({ code: 'PHOTO_UNAVAILABLE' }); expect(mockRemoved).toEqual([URI]);
  // Adapter hashes a temporary copy; owning capture bytes are not available after invalidation.
  expect(Array.from(input)).toEqual(Array(JPEG.length).fill(0)); expect(() => f.capture.clear()).not.toThrow();
});
it('releases a stalled capture and removes the exact camera file if capture later completes', async () => {
  const f = fixture();
  let finish!: () => void;
  f.camera.takePictureAsync.mockImplementationOnce(() => new Promise(resolve => {
    finish = () => {
      mockFiles.set(URI, { bytes: JPEG });
      resolve({ uri: URI, width: 1280, height: 720 });
    };
  }));
  jest.useFakeTimers();
  try {
    const timedOut = expect(f.capture.capture(f.scope)).rejects.toMatchObject({ code: 'PHOTO_UNAVAILABLE' });
    await jest.advanceTimersByTimeAsync(15_000);
    await timedOut;
    finish();
    await jest.advanceTimersByTimeAsync(0);
    expect(mockRemoved).toEqual([URI]);
    expect(mockRead).toEqual([]);
  } finally {
    jest.useRealTimers();
  }
});
it('rejects late upload results after scope change and always wipes the temporary upload copy', async () => {
  const f = fixture(), photo = await f.capture.capture(f.scope); let finish!: () => void, body: Uint8Array | undefined;
  const pending = photo.withBytes(bytes => { body = bytes; return new Promise<void>(resolve => { finish = resolve; }); });
  f.revoke(); f.capture.clear(); finish(); await expect(pending).rejects.toThrow();
  expect(Array.from(body!)).toEqual(Array(JPEG.length).fill(0)); expect(() => photo.previewUri()).toThrow(); expect(mockRemoved).toEqual([URI]);
});
it('retains failed exact-file cleanup for retry and does not take another photo until cleanup succeeds', async () => {
  const f = fixture(), first = await f.capture.capture(f.scope); mockFiles.get(URI)!.failDelete = true;
  expect(() => f.capture.clear()).toThrow('PHOTO_CLEANUP_UNAVAILABLE'); expect(() => first.metadata()).toThrow();
  await expect(f.capture.capture(f.scope)).rejects.toMatchObject({ code: 'PHOTO_CLEANUP_UNAVAILABLE' }); expect(f.camera.takePictureAsync).toHaveBeenCalledTimes(1);
  mockFiles.get(URI)!.failDelete = false; const second = await f.capture.capture(f.scope); first.dispose(); expect(second.previewUri()).toBe(URI); expect(mockFiles.size).toBe(1); expect(f.camera.takePictureAsync).toHaveBeenCalledTimes(2); f.capture.clear(); expect(mockFiles.size).toBe(0);
});

it('retries the exact label photo before allowing a new camera view to take a picture', async () => {
  const first = fixture();
  const picture = await captureExpoCameraPicture(first.camera as unknown as CameraView, 1);
  const photo = adoptExpoCameraCachePhoto(picture.uri);
  mockFiles.get(URI)!.failDelete = true;
  expect(() => photo.remove()).toThrow();

  const nextUri = 'file:///private/app/cache/new-label.jpg';
  const unrelated = 'file:///private/app/cache/unrelated.jpg';
  mockFiles.set(unrelated, { bytes: JPEG });
  const next = fixture();
  next.uri(nextUri);
  await expect(captureExpoCameraPicture(next.camera as unknown as CameraView, 1))
    .rejects.toMatchObject({ code: 'PHOTO_CLEANUP_UNAVAILABLE' });
  expect(next.camera.takePictureAsync).not.toHaveBeenCalled();
  expect(mockRemoved).toEqual([]);

  mockFiles.get(URI)!.failDelete = false;
  next.camera.takePictureAsync.mockImplementationOnce(async () => {
    expect(mockRemoved).toEqual([URI]);
    mockFiles.set(nextUri, { bytes: JPEG });
    return { uri: nextUri, width: 1, height: 1 };
  });
  const replacement = await captureExpoCameraPicture(next.camera as unknown as CameraView, 1);
  expect(replacement.uri).toBe(nextUri);
  expect(mockFiles.has(unrelated)).toBe(true);
  adoptExpoCameraCachePhoto(replacement.uri).remove();
});

it('retains a timed-out camera file when the late cleanup fails', async () => {
  const first = fixture();
  let finish!: () => void;
  first.camera.takePictureAsync.mockImplementationOnce(() => new Promise(resolve => {
    finish = () => {
      mockFiles.set(URI, { bytes: JPEG, failDelete: true });
      resolve({ uri: URI, width: 1, height: 1 });
    };
  }));
  jest.useFakeTimers();
  try {
    const timeout = expect(captureExpoCameraPicture(first.camera as unknown as CameraView, 1))
      .rejects.toMatchObject({ code: 'PHOTO_UNAVAILABLE' });
    await jest.advanceTimersByTimeAsync(15_000);
    await timeout;
    finish();
    await jest.advanceTimersByTimeAsync(0);
    expect(mockFiles.has(URI)).toBe(true);

    const next = fixture();
    await expect(captureExpoCameraPicture(next.camera as unknown as CameraView, 1))
      .rejects.toMatchObject({ code: 'PHOTO_CLEANUP_UNAVAILABLE' });
    expect(next.camera.takePictureAsync).not.toHaveBeenCalled();

    mockFiles.get(URI)!.failDelete = false;
    await expect(captureExpoCameraPicture(next.camera as unknown as CameraView, 1))
      .resolves.toMatchObject({ uri: URI });
    expect(mockRemoved).toEqual([URI]);
    adoptExpoCameraCachePhoto(URI).remove();
  } finally {
    jest.useRealTimers();
  }
});
