import { type CameraView } from 'expo-camera';
import { File, Paths } from 'expo-file-system';
import { CryptoDigestAlgorithm, digest } from 'expo-crypto';
import { CourierPodPhotoCapture, PodPhotoFailure, type CapturedPhotoFile } from '../../features/delivery/courierPodPhoto';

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
  return {
    get uri() { current(); return expected; },
    size: () => { current(); if (!file.exists) throw new PodPhotoFailure('PHOTO_UNAVAILABLE'); return file.size; },
    read: async () => { current(); return file.bytes(); },
    remove: () => { current(); if (file.exists) file.delete(); },
  };
}
/** SDK57 Camera/FileSystem/Crypto; no gallery/public path, EXIF result export or server CLEAN claim. */
export function createExpoPodPhotoCapture(camera: () => CameraView | null, ready: () => boolean): CourierPodPhotoCapture {
  return new CourierPodPhotoCapture({
    capture: async () => {
      const current = camera();
      if (!current || !ready()) throw new PodPhotoFailure('PHOTO_UNAVAILABLE');
      const picture = await current.takePictureAsync({ quality: 0.8, imageType: 'jpg', base64: false, exif: false, skipProcessing: false });
      if (!picture?.uri)
        throw new PodPhotoFailure('PHOTO_REJECTED');
      return picture.uri;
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
