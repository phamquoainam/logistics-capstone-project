import type { CameraView } from 'expo-camera';
import { adoptExpoCameraCachePhoto, captureExpoCameraPicture, decodeExpoCameraBookingLabel } from '../src/platform/evidence/expoPodPhotoCapture';

type Picture = { uri: string; width: number; height: number };
const mockNativeCapture = jest.fn<Promise<Picture>, [number, number]>();
const mockNativeDecode = jest.fn<Promise<string[]>, [string]>();
const mockExpoDecode = jest.fn();
const mockDeleteFile = jest.fn<void, [string]>();
const mockExistingFiles = new Set<string>();

jest.mock('react-native', () => new Proxy(jest.requireActual('react-native'), {
  get(target, property, receiver) {
    if (property === 'findNodeHandle') return () => 17;
    if (property === 'Platform') return { ...target.Platform, OS: 'android' };
    return Reflect.get(target, property, receiver);
  },
}));
jest.mock('expo', () => ({
  requireOptionalNativeModule: () => ({ capture: mockNativeCapture, decodeBookingLabel: mockNativeDecode }),
}));
jest.mock('expo-camera', () => ({ scanFromURLAsync: () => mockExpoDecode() }));
jest.mock('expo-crypto', () => ({}));
jest.mock('expo-file-system', () => ({
  Paths: { cache: { uri: 'file:///cache/' } },
  File: class {
    readonly uri: string;
    constructor(uri: string) { this.uri = uri; }
    get exists() { return mockExistingFiles.has(this.uri); }
    delete() { mockDeleteFile(this.uri); }
  },
}));

const firstUri = 'file:///cache/Camera/first.jpg';
const nextUri = 'file:///cache/Camera/next.jpg';
const unrelatedUri = 'file:///cache/other-module.bin';
const view = {} as CameraView;
const picture = (uri: string) => ({ uri, width: 640, height: 480 });

beforeEach(() => {
  mockNativeCapture.mockReset();
  mockNativeDecode.mockReset();
  mockExpoDecode.mockReset();
  mockDeleteFile.mockReset().mockImplementation(uri => { mockExistingFiles.delete(uri); });
  mockExistingFiles.clear();
  mockExistingFiles.add(firstUri).add(nextUri).add(unrelatedUri);
});

it('reads the owned Android camera file with the local label decoder', async () => {
  mockNativeDecode.mockResolvedValue(['first Booking code', 'second Booking code']);
  await expect(decodeExpoCameraBookingLabel(firstUri)).resolves.toEqual(['first Booking code', 'second Booking code']);
  expect(mockNativeDecode).toHaveBeenCalledWith(firstUri);
  expect(mockExpoDecode).not.toHaveBeenCalled();
  expect(mockDeleteFile).not.toHaveBeenCalled();
});

it('retries the exact late image before opening another capture after the timeout', async () => {
  jest.useFakeTimers();
  try {
    let finishCapture!: (value: Picture) => void;
    mockNativeCapture.mockImplementationOnce(() => new Promise(resolve => { finishCapture = resolve; }));
    mockDeleteFile.mockImplementationOnce(() => { throw new Error('temporary filesystem error'); });

    const failure = expect(captureExpoCameraPicture(view, 0.8)).rejects.toMatchObject({ code: 'PHOTO_UNAVAILABLE' });
    await jest.advanceTimersByTimeAsync(15_000);
    await failure;
    finishCapture(picture(firstUri));
    await jest.advanceTimersByTimeAsync(0);
    expect(mockDeleteFile).toHaveBeenCalledTimes(1);
    expect(mockExistingFiles.has(firstUri)).toBe(true);

    mockNativeCapture.mockImplementationOnce(async () => {
      expect(mockExistingFiles.has(firstUri)).toBe(false);
      return picture(nextUri);
    });
    await expect(captureExpoCameraPicture(view, 1)).resolves.toEqual(picture(nextUri));
    expect(mockDeleteFile.mock.calls).toEqual([[firstUri], [firstUri]]);
    expect(mockExistingFiles.has(unrelatedUri)).toBe(true);
  } finally {
    jest.useRealTimers();
  }
});

it('retains a decoded image when removing it fails and blocks capture until cleanup works', async () => {
  mockNativeCapture.mockResolvedValueOnce(picture(firstUri)).mockResolvedValue(picture(nextUri));
  const decodedImage = adoptExpoCameraCachePhoto((await captureExpoCameraPicture(view, 1)).uri);
  mockDeleteFile.mockImplementationOnce(() => { throw new Error('temporary filesystem error'); });
  mockDeleteFile.mockImplementationOnce(() => { throw new Error('filesystem still unavailable'); });

  expect(() => decodedImage.remove()).toThrow();
  await expect(captureExpoCameraPicture(view, 1)).rejects.toMatchObject({ code: 'PHOTO_CLEANUP_UNAVAILABLE' });
  expect(mockNativeCapture).toHaveBeenCalledTimes(1);
  expect(mockExistingFiles.has(firstUri)).toBe(true);

  const replacement = adoptExpoCameraCachePhoto((await captureExpoCameraPicture(view, 1)).uri);
  replacement.remove();
  expect(mockDeleteFile.mock.calls).toEqual([[firstUri], [firstUri], [firstUri], [nextUri]]);
  expect([...mockExistingFiles]).toEqual([unrelatedUri]);
});
