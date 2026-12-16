import type { CameraView } from 'expo-camera';
import { adoptExpoCameraCachePhoto, captureExpoCameraPicture, decodeExpoCameraBookingLabel } from './expoPodPhotoCapture';

/** Capture for decoding only. Do not return a code unless the temporary image was removed. */
export async function readBookingLabels(camera: CameraView): Promise<string[]> {
  const picture = await captureExpoCameraPicture(camera, 1);
  const photo = adoptExpoCameraCachePhoto(picture.uri);
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    const results = await Promise.race([
      decodeExpoCameraBookingLabel(photo.uri),
      new Promise<never>((_, reject) => {
        timer = setTimeout(() => reject(new Error('Camera label decoding timed out')), 12_000);
      }),
    ]);
    return [...new Set(results)];
  } finally {
    clearTimeout(timer);
    photo.remove();
  }
}
