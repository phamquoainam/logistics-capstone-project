import { requireOptionalNativeModule } from 'expo';
import { scanFromURLAsync, type BarcodeType, type CameraCapturedPicture, type CameraView } from 'expo-camera';
import { File, Paths } from 'expo-file-system';
import { CryptoDigestAlgorithm, digest } from 'expo-crypto';
import { findNodeHandle, Platform } from 'react-native';
import { CourierPodPhotoCapture, PodPhotoFailure, type CapturedPhotoFile } from '../../features/delivery/courierPodPhoto';

// Keep exact failed removals across screen remounts in this app process.
const pendingPhotoCleanup = new Set<() => void>();

/** Only a URI returned by this actual native camera call may enter this adapter. */
export function adoptExpoCameraCachePhoto(uri: string): CapturedPhotoFile {
  const root = new URL(Paths.cache.uri.endsWith('/') ? Paths.cache.uri : Paths.cache.uri + '/');
  let parsed: URL;
  try { parsed = new URL(uri); } catch { throw new PodPhotoFailure('PHOTO_REJECTED'); }
  const tail = parsed.pathname.slice(root.pathname.length);
  if (uri !== parsed.href || parsed.protocol !== 'file:' || parsed.host !== root.host || parsed.username || parsed.password || parsed.search || parsed.hash
    || !parsed.pathname.startsWith(root.pathname) || !tail || tail.split('/').some(part => !part || part === '.' || part === '..' || /[%\\]/.test(part)))
    throw new PodPhotoFailure('PHOTO_REJECTED');
  const file = new File(parsed.href), expected = file.uri;
  const current = () => { if (file.uri !== expected) throw new PodPhotoFailure('PHOTO_UNAVAILABLE'); };
  const remove = () => {
    current();
    try {
      if (file.exists) file.delete();
    } catch {
      pendingPhotoCleanup.add(remove);
      throw new PodPhotoFailure('PHOTO_CLEANUP_UNAVAILABLE');
    }
    pendingPhotoCleanup.delete(remove);
  };
  return {
    get uri() { current(); return expected; },
    size: () => { current(); if (!file.exists) throw new PodPhotoFailure('PHOTO_UNAVAILABLE'); return file.size; },
    read: async () => { current(); return file.bytes(); },
    remove,
  };
}

type CapturedPicture = Pick<CameraCapturedPicture, 'uri' | 'width' | 'height'>;
type AndroidCamera = {
  capture(viewTag: number, quality: number): Promise<CapturedPicture>;
  decodeBookingLabel(uri: string): Promise<string[]>;
};
const captureTimeoutMs = 15_000;
export const bookingLabelBarcodeTypes: BarcodeType[] = ['code128', 'qr'];

export async function decodeExpoCameraBookingLabel(uri: string): Promise<string[]> {
  if (Platform.OS === 'android') {
    const camera = requireOptionalNativeModule<AndroidCamera>('ArgoPostCamera');
    if (!camera) throw new PodPhotoFailure('PHOTO_UNAVAILABLE');
    return camera.decodeBookingLabel(uri);
  }
  const matches = await scanFromURLAsync(uri, bookingLabelBarcodeTypes);
  return matches.map(match => match.data);
}

export async function captureExpoCameraPicture(camera: CameraView, quality: number): Promise<CapturedPicture> {
  for (const remove of pendingPhotoCleanup) remove();
  let pending: Promise<CapturedPicture>;
  if (Platform.OS === 'android') {
    const nativeCamera = requireOptionalNativeModule<AndroidCamera>('ArgoPostCamera');
    const viewTag = findNodeHandle(camera);
    if (!nativeCamera || viewTag == null) throw new PodPhotoFailure('PHOTO_UNAVAILABLE');
    pending = nativeCamera.capture(viewTag, quality);
  } else {
    pending = camera.takePictureAsync({ quality, imageType: 'jpg', base64: false, exif: false, skipProcessing: false });
  }

  let timer: ReturnType<typeof setTimeout> | undefined;
  let expired = false;
  try {
    return await Promise.race([
      pending.then(picture => {
        if (!picture?.uri) throw new PodPhotoFailure('PHOTO_REJECTED');
        if (expired) adoptExpoCameraCachePhoto(picture.uri).remove();
        return picture;
      }),
      new Promise<never>((_, reject) => {
        timer = setTimeout(() => {
          expired = true;
          reject(new PodPhotoFailure('PHOTO_UNAVAILABLE'));
        }, captureTimeoutMs);
      }),
    ]);
  } finally {
    clearTimeout(timer);
  }
}

/** SDK57 Camera/FileSystem/Crypto; no gallery/public path, EXIF result export or server CLEAN claim. */
export function createExpoPodPhotoCapture(camera: () => CameraView | null, ready: () => boolean): CourierPodPhotoCapture {
  return new CourierPodPhotoCapture({
    capture: async () => {
      const current = camera();
      if (!current || !ready()) throw new PodPhotoFailure('PHOTO_UNAVAILABLE');
      return (await captureExpoCameraPicture(current, 0.8)).uri;
    },
    adoptCaptured: adoptExpoCameraCachePhoto,
    sha256: async bytes => {
      const input = new Uint8Array(bytes);
      try {
        const value = await digest(CryptoDigestAlgorithm.SHA256, input);
        return Array.from(new Uint8Array(value), part => part.toString(16).padStart(2, '0')).join('');
      } finally { input.fill(0); }
    },
  });
}
