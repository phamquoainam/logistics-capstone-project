import React, { useState } from 'react';
import {
  ActivityIndicator,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';

import { CourierScanEvidenceService } from './courierScanEvidenceService';
import {
  ScanEvidenceError,
  type EvidenceFileInput,
  type EvidenceMetadata,
  type ScanValidationResult,
} from './evidenceTransport';

export type CameraPermissionState = 'PROMPT' | 'GRANTED' | 'DENIED';

interface ScannerEvidenceScreenProps {
  actorId: string;
  assignmentId?: string;
  service?: CourierScanEvidenceService;
  selectEvidenceFile?: () => Promise<EvidenceFileInput | null>;
  initialCameraPermission?: CameraPermissionState;
  requestCameraPermission?: () => Promise<CameraPermissionState>;
}

export function ScannerEvidenceScreen({
  actorId,
  assignmentId,
  service,
  selectEvidenceFile,
  initialCameraPermission = 'PROMPT',
  requestCameraPermission,
}: ScannerEvidenceScreenProps) {
  const [cameraPermission, setCameraPermission] =
    useState<CameraPermissionState>(initialCameraPermission);
  const [manualBarcode, setManualBarcode] = useState('');
  const [scannedBarcodes, setScannedBarcodes] = useState<string[]>([]);
  const [scanPending, setScanPending] = useState(false);
  const [scanResult, setScanResult] = useState<ScanValidationResult | null>(null);
  const [scanError, setScanError] = useState<string | null>(null);

  const [selectedFile, setSelectedFile] = useState<EvidenceFileInput | null>(null);
  const [pendingIdempotencyKey, setPendingIdempotencyKey] = useState<string | null>(null);
  const [uploadPending, setUploadPending] = useState(false);
  const [uploadError, setUploadError] = useState<string | null>(null);
  const [savedEvidence, setSavedEvidence] = useState<EvidenceMetadata[]>([]);

  async function handleRequestCamera() {
    if (!requestCameraPermission) {
      setCameraPermission('DENIED');
      return;
    }
    try {
      const next = await requestCameraPermission();
      setCameraPermission(next);
    } catch {
      setCameraPermission('DENIED');
    }
  }

  async function handleValidateBarcode(rawBarcode: string) {
    if (scanPending || !service || !assignmentId?.trim()) return;
    setScanPending(true);
    setScanError(null);
    try {
      const result = await service.scanBarcode({
        assignmentId: assignmentId.trim(),
        barcode: rawBarcode,
        scannedBarcodes,
      });
      setScanResult(result);
      if (result.accepted) {
        setScannedBarcodes((prev) => [...prev, result.barcode]);
        setManualBarcode('');
      }
    } catch {
      setScanError('Không thể kiểm tra mã kiện từ dịch vụ Courier. Vui lòng thử lại.');
    } finally {
      setScanPending(false);
    }
  }

  async function handleSelectFile() {
    if (!selectEvidenceFile || uploadPending) return;
    setUploadError(null);
    try {
      const file = await selectEvidenceFile();
      if (!file) return;
      setSelectedFile(file);
      setPendingIdempotencyKey(`evd-${actorId}-${Date.now()}`);
    } catch {
      setUploadError('Không thể chọn tệp bằng chứng trên thiết bị này.');
    }
  }

  async function handleUploadEvidence() {
    if (uploadPending || !selectedFile || !service || !assignmentId?.trim()) return;
    const operationKey = pendingIdempotencyKey ?? `evd-${actorId}-${Date.now()}`;
    if (!pendingIdempotencyKey) {
      setPendingIdempotencyKey(operationKey);
    }

    setUploadPending(true);
    setUploadError(null);
    try {
      const created = await service.uploadEvidence({
        assignmentId: assignmentId.trim(),
        parcelBarcode: scannedBarcodes[scannedBarcodes.length - 1],
        actorId,
        idempotencyKey: operationKey,
        file: selectedFile,
      });
      setSavedEvidence((prev) => {
        if (prev.some((item) => item.id === created.id)) {
          return prev;
        }
        return [created, ...prev];
      });
      setSelectedFile(null);
      setPendingIdempotencyKey(null);
    } catch (error) {
      if (error instanceof ScanEvidenceError) {
        setUploadError(error.message);
      } else {
        setUploadError('Không thể tải lên bằng chứng. Vui lòng thử lại.');
      }
    } finally {
      setUploadPending(false);
    }
  }

  if (!service || !assignmentId?.trim() || !actorId.trim()) {
    return (
      <View style={styles.container}>
        <View style={styles.section}>
          <Text style={styles.sectionTitle}>Quét mã & bằng chứng chưa khả dụng</Text>
          <Text style={styles.metaText}>
            Chưa có nhiệm vụ hiện tại và dịch vụ Courier thật. Không thể dùng dữ liệu mô phỏng để quét hoặc tải bằng chứng.
          </Text>
        </View>
      </View>
    );
  }

  return (
    <ScrollView contentContainerStyle={styles.container}>
      <View style={styles.section}>
        <Text style={styles.sectionTitle}>Quét mã kiện</Text>
        <View style={styles.cameraBox}>
          <Text testID="camera-permission-status" style={styles.metaText}>
            {cameraPermission === 'GRANTED' && 'Camera sẵn sàng quét mã.'}
            {cameraPermission === 'PROMPT' && (requestCameraPermission
              ? 'Chưa cấp quyền camera. Có thể cấp quyền hoặc nhập mã thủ công.'
              : 'Camera chưa được kết nối. Có thể nhập mã thủ công.')}
            {cameraPermission === 'DENIED' && 'Quyền camera bị từ chối. Vui lòng dùng ô nhập mã thủ công bên dưới.'}
          </Text>
          {cameraPermission !== 'GRANTED' && requestCameraPermission ? (
            <Pressable
              testID="request-camera-button"
              style={styles.secondaryButton}
              onPress={() => void handleRequestCamera()}
              accessibilityRole="button"
            >
              <Text style={styles.secondaryButtonText}>Bật camera</Text>
            </Pressable>
          ) : null}
        </View>

        <Text style={styles.label}>Nhập mã thủ công</Text>
        <TextInput
          testID="manual-barcode-input"
          style={styles.input}
          value={manualBarcode}
          onChangeText={setManualBarcode}
          placeholder="Nhập mã trên nhãn kiện"
          autoCapitalize="characters"
          autoCorrect={false}
          editable={!scanPending}
          accessibilityLabel="Nhập mã thủ công"
        />

        <Pressable
          testID="validate-barcode-button"
          style={[styles.primaryButton, scanPending && styles.buttonDisabled]}
          disabled={scanPending}
          onPress={() => void handleValidateBarcode(manualBarcode)}
          accessibilityRole="button"
        >
          {scanPending ? (
            <ActivityIndicator color="#ffffff" />
          ) : (
            <Text style={styles.primaryButtonText}>Kiểm tra mã</Text>
          )}
        </Pressable>

        {scanResult ? (
          <View
            testID="scan-result-box"
            style={scanResult.accepted ? styles.successBox : styles.errorBox}
          >
            <Text style={scanResult.accepted ? styles.successText : styles.errorText}>
              {scanResult.accepted
                ? `Hợp lệ: ${scanResult.barcode} (chỉ kiểm tra, chưa chuyển giao nhận)`
                : scanResult.reason === 'DUPLICATE_SCAN'
                  ? `Mã ${scanResult.barcode} đã được quét trùng.`
                  : scanResult.reason === 'NOT_IN_ASSIGNMENT'
                    ? `Mã ${scanResult.barcode} không thuộc nhiệm vụ hiện tại.`
                    : scanResult.reason === 'ASSIGNMENT_INVALID'
                      ? 'Nhiệm vụ hiện tại không hợp lệ để quét.'
                      : 'Mã kiện không đúng định dạng.'}
            </Text>
          </View>
        ) : null}
        {scanError ? (
          <View style={styles.errorBox} accessibilityRole="alert">
            <Text style={styles.errorText}>{scanError}</Text>
          </View>
        ) : null}

        {scannedBarcodes.length > 0 ? (
          <Text style={styles.metaText}>
            Đã quét ({scannedBarcodes.length}): {scannedBarcodes.join(', ')}
          </Text>
        ) : null}
      </View>

      <View style={styles.section}>
        <Text style={styles.sectionTitle}>Bằng chứng hiện trường</Text>
        <View style={styles.rowActions}>
          <Pressable
            testID="attach-valid-photo-button"
            style={styles.secondaryButton}
            disabled={uploadPending || !selectEvidenceFile}
            onPress={() => void handleSelectFile()}
          >
            <Text style={styles.secondaryButtonText}>Chọn tệp bằng chứng</Text>
          </Pressable>
        </View>

        {selectedFile ? (
          <View style={styles.previewBox}>
            <Text style={styles.metaText}>
              Tệp đã chọn: {selectedFile.fileName} ({selectedFile.mimeType})
            </Text>
            <Pressable
              testID="upload-evidence-button"
              style={[styles.primaryButton, uploadPending && styles.buttonDisabled]}
              disabled={uploadPending}
              onPress={() => void handleUploadEvidence()}
              accessibilityRole="button"
            >
              {uploadPending ? (
                <ActivityIndicator color="#ffffff" />
              ) : (
                <Text style={styles.primaryButtonText}>
                  {uploadError ? 'Thử lại tải lên' : 'Thêm bằng chứng'}
                </Text>
              )}
            </Pressable>
          </View>
        ) : null}

        {uploadError ? (
          <View testID="evidence-upload-error" style={styles.errorBox} accessibilityRole="alert">
            <Text style={styles.errorText}>{uploadError}</Text>
          </View>
        ) : null}

        {savedEvidence.length === 0 ? (
          <Text style={styles.emptyText}>Chưa có bằng chứng nào được lưu.</Text>
        ) : (
          savedEvidence.map((item) => (
            <View key={item.id} style={styles.evidenceRow}>
              <Text style={styles.evidenceTitle}>{item.fileName}</Text>
              <Text style={styles.metaText}>
                ID: {item.id} · Ref: {item.objectReference}
              </Text>
            </View>
          ))
        )}
      </View>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: {
    padding: 16,
    gap: 14,
  },
  section: {
    backgroundColor: '#ffffff',
    borderWidth: 1,
    borderColor: '#d9e0e6',
    borderRadius: 8,
    padding: 14,
    gap: 10,
  },
  sectionTitle: {
    fontSize: 15,
    fontWeight: '700',
    color: '#12263a',
  },
  metaText: {
    fontSize: 13,
    color: '#4a5d70',
  },
  emptyText: {
    fontSize: 13,
    color: '#5c6f82',
  },
  cameraBox: {
    backgroundColor: '#f4f6f8',
    borderWidth: 1,
    borderColor: '#d9e0e6',
    borderRadius: 6,
    padding: 10,
    gap: 8,
  },
  label: {
    fontSize: 13,
    fontWeight: '600',
    color: '#223548',
  },
  input: {
    borderWidth: 1,
    borderColor: '#b9c4cf',
    borderRadius: 6,
    paddingHorizontal: 12,
    paddingVertical: 10,
    fontSize: 15,
    color: '#12263a',
    backgroundColor: '#ffffff',
  },
  primaryButton: {
    backgroundColor: '#0f52ba',
    borderRadius: 6,
    paddingVertical: 12,
    alignItems: 'center',
  },
  buttonDisabled: {
    opacity: 0.65,
  },
  primaryButtonText: {
    color: '#ffffff',
    fontSize: 14,
    fontWeight: '600',
  },
  secondaryButton: {
    borderWidth: 1,
    borderColor: '#0f52ba',
    borderRadius: 6,
    paddingHorizontal: 12,
    paddingVertical: 8,
    alignSelf: 'flex-start',
  },
  secondaryButtonText: {
    color: '#0f52ba',
    fontSize: 13,
    fontWeight: '600',
  },
  rowActions: {
    flexDirection: 'row',
    gap: 8,
  },
  previewBox: {
    gap: 8,
    paddingTop: 4,
  },
  successBox: {
    backgroundColor: '#e8f5e9',
    borderColor: '#a5d6a7',
    borderWidth: 1,
    borderRadius: 6,
    padding: 10,
  },
  successText: {
    color: '#1b5e20',
    fontSize: 13,
  },
  errorBox: {
    backgroundColor: '#fdecea',
    borderColor: '#f5c2c0',
    borderWidth: 1,
    borderRadius: 6,
    padding: 10,
  },
  errorText: {
    color: '#8a1c17',
    fontSize: 13,
  },
  evidenceRow: {
    borderTopWidth: 1,
    borderTopColor: '#edf1f5',
    paddingTop: 8,
  },
  evidenceTitle: {
    fontSize: 14,
    fontWeight: '600',
    color: '#12263a',
  },
});
