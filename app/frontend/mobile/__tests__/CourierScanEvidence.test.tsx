import { fireEvent, render } from '@testing-library/react-native';
import React from 'react';

import { CourierScanEvidenceService } from '../src/features/scanning/courierScanEvidenceService';
import { ScanEvidenceError } from '../src/features/scanning/evidenceTransport';
import { createScopedFixtureEvidenceTransport } from './fixtures/scopedFixtureEvidenceTransport';
import { FixtureScannerEvidenceScreen } from './fixtures/FixtureScannerEvidenceScreen';
import { ScannerEvidenceScreen } from '../src/features/scanning/ScannerEvidenceScreen';

describe('CUR-02 Barcode Scan & Field Evidence (CUR-02.a scoped)', () => {
  test('CUR-02-U01/N01: accepts valid assignment barcode, rejects duplicate and foreign barcode without custody change', async () => {
    const transport = createScopedFixtureEvidenceTransport();
    const service = new CourierScanEvidenceService(transport);

    const valid = await service.scanBarcode({
      assignmentId: 'fixture-asg-001',
      barcode: 'PKG-M0-0001',
      scannedBarcodes: [],
    });
    expect(valid).toEqual({
      accepted: true,
      barcode: 'PKG-M0-0001',
      assignmentId: 'fixture-asg-001',
      custodyChanged: false,
    });

    const duplicate = await service.scanBarcode({
      assignmentId: 'fixture-asg-001',
      barcode: 'PKG-M0-0001',
      scannedBarcodes: ['PKG-M0-0001'],
    });
    expect(duplicate.accepted).toBe(false);
    expect(duplicate.reason).toBe('DUPLICATE_SCAN');
    expect(duplicate.custodyChanged).toBe(false);

    const foreign = await service.scanBarcode({
      assignmentId: 'fixture-asg-001',
      barcode: 'PKG-OTHER-9999',
      scannedBarcodes: ['PKG-M0-0001'],
    });
    expect(foreign.accepted).toBe(false);
    expect(foreign.reason).toBe('NOT_IN_ASSIGNMENT');
    expect(foreign.custodyChanged).toBe(false);
  });

  test('CUR-02-N03: rejects invalid file type and invalid assignment without writing metadata', async () => {
    const transport = createScopedFixtureEvidenceTransport({
      assignments: [
        {
          assignmentId: 'fixture-asg-001',
          code: 'ASG-M0-TEST-001',
          status: 'ACTIVE',
          expectedBarcodes: ['PKG-M0-0001'],
        },
        {
          assignmentId: 'fixture-asg-closed',
          code: 'ASG-CLOSED',
          status: 'CLOSED',
          expectedBarcodes: ['PKG-M0-0001'],
        },
      ],
    });
    const service = new CourierScanEvidenceService(transport);

    await expect(
      service.uploadEvidence({
        assignmentId: 'fixture-asg-001',
        actorId: 'courier-1',
        idempotencyKey: 'op-invalid-mime',
        file: {
          fileName: 'notes.txt',
          mimeType: 'text/plain',
          sizeBytes: 120,
          uri: 'file://local/notes.txt',
        },
      }),
    ).rejects.toMatchObject({ code: 'INVALID_FILE_TYPE' });

    await expect(
      service.uploadEvidence({
        assignmentId: 'fixture-asg-closed',
        actorId: 'courier-1',
        idempotencyKey: 'op-closed-asg',
        file: {
          fileName: 'pod.jpg',
          mimeType: 'image/jpeg',
          sizeBytes: 1024,
          uri: 'file://local/pod.jpg',
        },
      }),
    ).rejects.toMatchObject({ code: 'ASSIGNMENT_INVALID' });

    expect(await service.listEvidence('fixture-asg-001')).toHaveLength(0);
    expect(await service.listEvidence('fixture-asg-closed')).toHaveLength(0);
  });

  test('CUR-02-N04: retry with same idempotencyKey after network failure stores exactly one evidence record', async () => {
    const transport = createScopedFixtureEvidenceTransport({ failUploadOnce: true });
    const service = new CourierScanEvidenceService(transport);

    const request = {
      assignmentId: 'fixture-asg-001',
      parcelBarcode: 'PKG-M0-0001',
      actorId: 'courier-1',
      idempotencyKey: 'op-retry-001',
      file: {
        fileName: 'pod.jpg',
        mimeType: 'image/jpeg',
        sizeBytes: 2048,
        uri: 'file://local/pod.jpg',
      },
    };

    await expect(service.uploadEvidence(request)).rejects.toBeInstanceOf(ScanEvidenceError);

    const firstSuccess = await service.uploadEvidence(request);
    const secondRetry = await service.uploadEvidence(request);

    expect(secondRetry.id).toBe(firstSuccess.id);
    expect(firstSuccess.custodyChanged).toBe(false);
    expect(await service.listEvidence('fixture-asg-001')).toHaveLength(1);
  });

  test('cleans up orphan object when metadata commit fails after object upload', async () => {
    const transport = createScopedFixtureEvidenceTransport({ failMetadataOnce: true });
    const deleteSpy = jest.spyOn(transport, 'deleteOrphanObject');
    const service = new CourierScanEvidenceService(transport);

    await expect(
      service.uploadEvidence({
        assignmentId: 'fixture-asg-001',
        actorId: 'courier-1',
        idempotencyKey: 'op-orphan-001',
        file: {
          fileName: 'pod.png',
          mimeType: 'image/png',
          sizeBytes: 4096,
          uri: 'file://local/pod.png',
        },
      }),
    ).rejects.toMatchObject({ code: 'METADATA_FAILED' });

    expect(deleteSpy).toHaveBeenCalledTimes(1);
    expect(await service.listEvidence('fixture-asg-001')).toHaveLength(0);
  });

  test('CUR-02-N02/UI01: camera denied still allows manual scan and evidence upload with retry', async () => {
    const transport = createScopedFixtureEvidenceTransport({ failUploadOnce: true });
    const service = new CourierScanEvidenceService(transport);

    const screen = await render(
      <FixtureScannerEvidenceScreen
        actorId="courier-1"
        service={service}
        assignmentId="fixture-asg-001"
        initialCameraPermission="PROMPT"
        requestCameraPermission={async () => 'DENIED'}
      />,
    );

    await fireEvent.press(screen.getByTestId('request-camera-button'));
    expect(await screen.findByText(/Quyền camera bị từ chối/i)).toBeOnTheScreen();

    await fireEvent.changeText(screen.getByTestId('manual-barcode-input'), 'PKG-M0-0001');
    await fireEvent.press(screen.getByTestId('validate-barcode-button'));
    expect(
      await screen.findByText(/Hợp lệ: PKG-M0-0001 \(chỉ kiểm tra, chưa chuyển giao nhận\)/i),
    ).toBeOnTheScreen();

    await fireEvent.press(screen.getByTestId('attach-valid-photo-button'));
    await fireEvent.press(screen.getByTestId('upload-evidence-button'));
    expect(await screen.findByTestId('evidence-upload-error')).toBeOnTheScreen();

    // Retry with same idempotencyKey succeeds and shows exactly one saved evidence item.
    await fireEvent.press(screen.getByTestId('upload-evidence-button'));
    expect(await screen.findByText('pod-sample.jpg')).toBeOnTheScreen();
    expect(await service.listEvidence('fixture-asg-001')).toHaveLength(1);
  });

  test('absent scan producer exposes unavailable without fixture, camera or evidence actions', async () => {
    const screen = await render(<ScannerEvidenceScreen />);
    expect(screen.getByTestId('scan-unavailable')).toBeOnTheScreen();
    expect(screen.queryByText(/Fixture M0|ASG-M0|PKG-M0|JPG mẫu/)).toBeNull();
    for (const id of ['request-camera-button', 'camera-permission-status', 'manual-barcode-input',
      'validate-barcode-button', 'attach-valid-photo-button', 'upload-evidence-button', 'scan-result-box']) {
      expect(screen.queryByTestId(id)).toBeNull();
    }
  });

  test('isolated fixture never invents camera permission without an injected result', async () => {
    const service = new CourierScanEvidenceService(createScopedFixtureEvidenceTransport());
    const screen = await render(<FixtureScannerEvidenceScreen actorId="courier-1" service={service}
      assignmentId="fixture-asg-001" />);
    expect(screen.getByText(/Chưa cấp quyền camera/)).toBeOnTheScreen();
    expect(screen.queryByTestId('request-camera-button')).toBeNull();
    expect(screen.queryByText('Camera sẵn sàng quét mã.')).toBeNull();
  });
});
