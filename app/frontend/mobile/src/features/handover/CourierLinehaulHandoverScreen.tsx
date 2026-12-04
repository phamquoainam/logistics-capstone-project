import { CameraView, useCameraPermissions } from 'expo-camera';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native';

import {
  CourierApiError,
  type CourierLinehaulTripSummary,
  type CourierLinehaulWorkspace,
} from '../../platform/api/courierNativeApi';
import type { CourierLinehaulHandoverService } from './courierLinehaulHandoverService';

interface CourierLinehaulHandoverScreenProps {
  accountId: string;
  service: CourierLinehaulHandoverService;
}

function formatHandoverError(error: unknown, pendingOperation = false): string {
  if (error instanceof CourierApiError) {
    if (error.status === 401 || error.status === 403) {
      return 'Phiên hoặc quyền đọc chuyển giao không còn hợp lệ. Hãy đăng nhập lại.';
    }
    if (error.status === 404) {
      return 'Không tìm thấy chuyến được giao cho phiên Courier hiện tại.';
    }
    if (error.code === 'PRECONDITION_STALE' || error.status === 412) {
      return 'Chuyến đã thay đổi. Hãy làm mới trước khi quét tiếp.';
    }
    return 'Không thể xác nhận trạng thái chuyển giao từ máy chủ.';
  }
  if (error instanceof Error) {
    if (error.message === 'LINEHAUL_PENDING_OPERATION_OTHER_ACCOUNT') {
      return 'Có thao tác chưa rõ của tài khoản Courier khác trên thiết bị này. Hãy khôi phục bằng đúng tài khoản trước khi tiếp tục.';
    }
    if (error.message === 'LINEHAUL_SECURE_STORAGE_UNAVAILABLE') {
      return 'Không thể lưu an toàn thao tác chuyển giao trên thiết bị. Chưa gửi yêu cầu.';
    }
    if (error.message === 'LINEHAUL_PENDING_OPERATION_CORRUPT') {
      return 'Không thể đọc an toàn thao tác chuyển giao đang chờ. Không gửi thao tác mới.';
    }
  }
  return pendingOperation
    ? 'Không thể xác nhận kết quả. Thao tác gốc đã được lưu an toàn; hãy làm mới để khôi phục trước khi gửi tiếp.'
    : 'Không thể tải trạng thái chuyển giao. Hãy kiểm tra kết nối rồi làm mới.';
}

function isTripCompleted(workspace: CourierLinehaulWorkspace): boolean {
  return (
    workspace.trip.state === 'HANDOVER_CONFIRMED' ||
    workspace.handover !== null
  );
}

export function CourierLinehaulHandoverScreen({
  accountId,
  service,
}: CourierLinehaulHandoverScreenProps) {
  const [permission, requestPermission] = useCameraPermissions();
  const [trips, setTrips] = useState<CourierLinehaulTripSummary[]>([]);
  const [nextAfter, setNextAfter] = useState<string | null>(null);
  const [selectedTripId, setSelectedTripId] = useState<string | null>(null);
  const [workspace, setWorkspace] = useState<CourierLinehaulWorkspace | null>(null);
  const [etag, setEtag] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [busy, setBusy] = useState(false);
  const [pendingRecovery, setPendingRecovery] = useState(false);
  const [vehicleChecked, setVehicleChecked] = useState(false);
  const [loadChecked, setLoadChecked] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const processingScan = useRef(false);
  const selectedTripIdRef = useRef<string | null>(null);

  const loadTrips = useCallback(async (
    preferredTripId: string | null = selectedTripIdRef.current,
  ) => {
    const page = await service.listHandovers({ limit: 50 });
    setTrips(page.items);
    setNextAfter(page.nextAfter);

    const selected = page.items.find((trip) => trip.id === preferredTripId) ?? page.items[0];
    if (!selected) {
      selectedTripIdRef.current = null;
      setSelectedTripId(null);
      setWorkspace(null);
      setEtag(null);
      return;
    }
    selectedTripIdRef.current = selected.id;
    setSelectedTripId(selected.id);
    const response = await service.getHandover(selected.id);
    setWorkspace(response.workspace);
    setEtag(response.etag);
  }, [service]);

  const refresh = useCallback(async () => {
    try {
      try {
        await service.reconcilePending(accountId);
        setPendingRecovery(false);
      } catch (error) {
        setPendingRecovery(true);
        setErrorMessage(formatHandoverError(error, true));
      }

      try {
        await loadTrips();
      } catch (error) {
        setErrorMessage((current) => current ?? formatHandoverError(error));
      }
    } finally {
      setLoading(false);
    }
  }, [accountId, loadTrips, service]);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  function startRefresh() {
    setLoading(true);
    setErrorMessage(null);
    setNotice(null);
    void refresh();
  }

  async function enableCamera() {
    setErrorMessage(null);
    try {
      await requestPermission();
    } catch {
      setErrorMessage('Không thể yêu cầu quyền camera. Không gửi dữ liệu quét thay thế.');
    }
  }

  async function selectTrip(tripId: string) {
    selectedTripIdRef.current = tripId;
    setSelectedTripId(tripId);
    setWorkspace(null);
    setEtag(null);
    setVehicleChecked(false);
    setLoadChecked(false);
    setErrorMessage(null);
    setNotice(null);
    try {
      const response = await service.getHandover(tripId);
      setWorkspace(response.workspace);
      setEtag(response.etag);
    } catch (error) {
      setErrorMessage(formatHandoverError(error));
    }
  }

  async function loadMore() {
    if (!nextAfter || loadingMore) return;
    setLoadingMore(true);
    setErrorMessage(null);
    try {
      const page = await service.listHandovers({ after: nextAfter, limit: 50 });
      setTrips((current) => {
        const knownIds = new Set(current.map((trip) => trip.id));
        return [...current, ...page.items.filter((trip) => !knownIds.has(trip.id))];
      });
      setNextAfter(page.nextAfter);
    } catch (error) {
      setErrorMessage(formatHandoverError(error));
    } finally {
      setLoadingMore(false);
    }
  }

  async function reloadWorkspace() {
    if (!selectedTripId) return;
    const response = await service.getHandover(selectedTripId);
    setWorkspace(response.workspace);
    setEtag(response.etag);
  }

  async function submitScan(rawValue: string) {
    if (!workspace || !etag || busy || pendingRecovery || isTripCompleted(workspace)) return;

    let body;
    if (!workspace.scans.sealVerified) {
      if (rawValue !== workspace.trip.seal.id) {
        setErrorMessage('Quét đúng mã Seal của Manifest đang niêm phong chuyến này.');
        return;
      }
      body = { kind: 'SEAL' as const, value: rawValue };
    } else {
      const parcel = workspace.trip.items.find((item) => item.barcode === rawValue);
      if (!parcel) {
        setErrorMessage('Mã quét không thuộc đúng danh sách kiện đã niêm phong.');
        return;
      }
      if (workspace.scans.parcelIds.includes(parcel.parcelId)) {
        setErrorMessage('Kiện này đã được máy chủ ghi nhận cho lần giao hiện tại.');
        return;
      }
      body = { kind: 'PARCEL' as const, value: rawValue };
    }

    setBusy(true);
    setErrorMessage(null);
    setNotice(null);
    try {
      try {
        await service.scan(accountId, workspace.trip.id, etag, body);
      } catch (error) {
        setPendingRecovery(true);
        setErrorMessage(formatHandoverError(error, true));
        return;
      }
      setNotice('Lần quét đã được máy chủ ghi nhận; thao tác này chưa chuyển quyền giữ kiện.');
      try {
        await reloadWorkspace();
      } catch (error) {
        setErrorMessage(
          `Máy chủ đã ghi nhận lần quét nhưng không tải lại được trạng thái. ${formatHandoverError(error)}`,
        );
      }
    } finally {
      setBusy(false);
    }
  }

  async function handleBarcodeScanned(event: { data: string }) {
    if (processingScan.current || busy || pendingRecovery) return;
    processingScan.current = true;
    try {
      await submitScan(event.data);
    } finally {
      processingScan.current = false;
    }
  }

  async function submitDriverConfirmation() {
    if (!workspace || !etag || busy || pendingRecovery) return;
    if (!vehicleChecked || !loadChecked) return;
    const allParcelsScanned = workspace.trip.items.every((item) =>
      workspace.scans.parcelIds.includes(item.parcelId),
    );
    if (
      !workspace.scans.sealVerified ||
      !allParcelsScanned ||
      isTripCompleted(workspace)
    ) {
      return;
    }

    setBusy(true);
    setErrorMessage(null);
    setNotice(null);
    try {
      try {
        await service.confirm(accountId, workspace.trip.id, etag, {
          vehicleChecked: true,
          loadChecked: true,
        });
      } catch (error) {
        setPendingRecovery(true);
        setErrorMessage(formatHandoverError(error, true));
        return;
      }
      setNotice('Xác nhận Courier đã được ghi nhận. Chỉ Operations mới hoàn tất chuyển giao và đổi bên giữ.');
      try {
        await reloadWorkspace();
      } catch (error) {
        setErrorMessage(
          `Máy chủ đã ghi nhận xác nhận Courier nhưng không tải lại được trạng thái. ${formatHandoverError(error)}`,
        );
      }
    } finally {
      setBusy(false);
    }
  }

  const allParcelsScanned = workspace?.trip.items.every((item) =>
    workspace.scans.parcelIds.includes(item.parcelId),
  ) ?? false;
  const tripCompleted = workspace ? isTripCompleted(workspace) : false;
  const canScan =
    Boolean(workspace) &&
    workspace?.trip.state === 'ASSIGNED' &&
    !workspace?.driverConfirmed &&
    !tripCompleted &&
    !busy &&
    !pendingRecovery;

  return (
    <ScrollView contentContainerStyle={styles.container}>
      <View style={styles.section}>
        <View style={styles.headerRow}>
          <View style={styles.headerText}>
            <Text style={styles.sectionTitle}>Bàn giao chuyến đường dài</Text>
            <Text style={styles.metaText}>
              Chỉ các chuyến đang giao cho phiên Courier hiện tại.
            </Text>
          </View>
          <Pressable
            testID="handover-refresh"
            style={styles.secondaryButton}
            onPress={startRefresh}
            disabled={loading || busy}
            accessibilityRole="button"
          >
            <Text style={styles.secondaryButtonText}>
              {pendingRecovery ? 'Khôi phục' : 'Làm mới'}
            </Text>
          </Pressable>
        </View>

        {errorMessage ? (
          <View testID="handover-error" style={styles.errorBox} accessibilityRole="alert">
            <Text style={styles.errorText}>{errorMessage}</Text>
          </View>
        ) : null}
        {notice ? (
          <View style={styles.noticeBox}>
            <Text style={styles.noticeText}>{notice}</Text>
          </View>
        ) : null}

        {loading && trips.length === 0 ? (
          <ActivityIndicator testID="handover-loading" color="#0f52ba" />
        ) : trips.length === 0 ? (
          <Text testID="handover-empty" style={styles.metaText}>
            Chưa có chuyến đường dài được giao.
          </Text>
        ) : (
          <View style={styles.tripList}>
            {trips.map((trip) => (
              <Pressable
                key={trip.id}
                testID={`handover-trip-${trip.id}`}
                style={[
                  styles.tripItem,
                  selectedTripId === trip.id && styles.tripItemSelected,
                ]}
                onPress={() => void selectTrip(trip.id)}
                accessibilityRole="button"
                accessibilityState={{ selected: selectedTripId === trip.id }}
              >
                <Text style={styles.tripCode}>{trip.code}</Text>
                <Text style={styles.metaText}>
                  {trip.route.destinationCode} · {trip.itemCount} kiện · {trip.state}
                </Text>
              </Pressable>
            ))}
            {nextAfter ? (
              <Pressable
                testID="handover-load-more"
                style={styles.secondaryButton}
                onPress={() => void loadMore()}
                disabled={loadingMore}
                accessibilityRole="button"
              >
                {loadingMore ? (
                  <ActivityIndicator color="#0f52ba" />
                ) : (
                  <Text style={styles.secondaryButtonText}>Tải thêm chuyến</Text>
                )}
              </Pressable>
            ) : null}
          </View>
        )}
      </View>

      {workspace ? (
        <View style={styles.section}>
          <Text style={styles.sectionTitle}>{workspace.trip.code}</Text>
          <Text style={styles.metaText}>
            Tuyến: {workspace.trip.route.originSiteId} → {workspace.trip.route.destinationCode}
          </Text>
          <Text style={styles.metaText}>
            Seal: {workspace.trip.seal.id} · Manifest v{workspace.trip.seal.manifestVersion}
          </Text>
          <Text style={styles.subheading}>Kiện thuộc đúng Manifest niêm phong</Text>
          {workspace.trip.items.map((item) => {
            const scanned = workspace.scans.parcelIds.includes(item.parcelId);
            return (
              <View key={item.parcelId} style={styles.parcelRow}>
                <Text style={styles.parcelBarcode}>{item.barcode}</Text>
                <Text style={scanned ? styles.successText : styles.metaText}>
                  {scanned ? 'Đã được máy chủ ghi nhận' : 'Chưa quét'}
                </Text>
              </View>
            );
          })}

          {tripCompleted ? (
            <View style={styles.noticeBox}>
              <Text style={styles.noticeText}>
                Operations đã hoàn tất chuyển giao. Đây không phải chức năng khởi hành, nhận hàng tại Hub hoặc POD.
              </Text>
            </View>
          ) : workspace.driverConfirmed ? (
            <View style={styles.noticeBox}>
              <Text style={styles.noticeText}>
                Xác nhận Courier đã được ghi nhận. Đang chờ xác nhận cuối cùng của Operations; quyền giữ kiện chưa đổi.
              </Text>
            </View>
          ) : (
            <>
              {canScan && !allParcelsScanned ? (
                <View style={styles.cameraSection}>
                  <Text style={styles.subheading}>
                    {workspace.scans.sealVerified
                      ? 'Quét lần lượt từng kiện còn thiếu'
                      : 'Quét Seal của Manifest trước'}
                  </Text>
                  {permission?.granted ? (
                    <CameraView
                      testID="handover-camera"
                      style={styles.camera}
                      facing="back"
                      barcodeScannerSettings={{ barcodeTypes: ['qr', 'code128'] }}
                      onBarcodeScanned={canScan ? handleBarcodeScanned : undefined}
                    />
                  ) : (
                    <View style={styles.cameraUnavailable}>
                      <Text style={styles.metaText}>
                        Cần camera để quét mã thật. Không thể thay bằng mã nhập tay hoặc dữ liệu mẫu.
                      </Text>
                      <Pressable
                        testID="handover-request-camera"
                        style={styles.secondaryButton}
                        onPress={() => void enableCamera()}
                        disabled={!permission || busy || pendingRecovery}
                        accessibilityRole="button"
                      >
                        <Text style={styles.secondaryButtonText}>
                          {permission ? 'Cấp quyền camera' : 'Đang kiểm tra camera...'}
                        </Text>
                      </Pressable>
                    </View>
                  )}
                  {workspace.scans.sealVerified ? (
                    <Text style={styles.metaText}>
                      Đã quét {workspace.scans.parcelIds.length} / {workspace.trip.items.length} kiện.
                    </Text>
                  ) : null}
                </View>
              ) : null}

              {canScan && allParcelsScanned && workspace.scans.sealVerified ? (
                <View style={styles.checklist}>
                  <Text style={styles.subheading}>Xác nhận kiểm tra thủ công</Text>
                  <Text style={styles.metaText}>
                    Đây là xác nhận của Courier, không phải bằng chứng từ cảm biến hay nhà cung cấp phương tiện.
                  </Text>
                  <Pressable
                    testID="handover-vehicle-check"
                    style={styles.checkRow}
                    onPress={() => setVehicleChecked((current) => !current)}
                    accessibilityRole="checkbox"
                    accessibilityState={{ checked: vehicleChecked }}
                  >
                    <Text style={styles.checkMark}>{vehicleChecked ? '☑' : '□'}</Text>
                    <Text style={styles.metaText}>Tôi đã kiểm tra phương tiện.</Text>
                  </Pressable>
                  <Pressable
                    testID="handover-load-check"
                    style={styles.checkRow}
                    onPress={() => setLoadChecked((current) => !current)}
                    accessibilityRole="checkbox"
                    accessibilityState={{ checked: loadChecked }}
                  >
                    <Text style={styles.checkMark}>{loadChecked ? '☑' : '□'}</Text>
                    <Text style={styles.metaText}>Tôi đã kiểm tra hàng hóa và Seal.</Text>
                  </Pressable>
                  <Pressable
                    testID="handover-courier-confirm"
                    style={[
                      styles.primaryButton,
                      (!vehicleChecked || !loadChecked || busy || pendingRecovery) &&
                        styles.buttonDisabled,
                    ]}
                    disabled={!vehicleChecked || !loadChecked || busy || pendingRecovery}
                    onPress={() => void submitDriverConfirmation()}
                    accessibilityRole="button"
                  >
                    {busy ? (
                      <ActivityIndicator color="#ffffff" />
                    ) : (
                      <Text style={styles.primaryButtonText}>
                        Gửi xác nhận Courier
                      </Text>
                    )}
                  </Pressable>
                  <Text style={styles.metaText}>
                    Xác nhận Courier không tự chuyển quyền giữ kiện. Operations phải xác nhận riêng.
                  </Text>
                </View>
              ) : null}
            </>
          )}
        </View>
      ) : null}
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
  headerRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 10,
  },
  headerText: {
    flex: 1,
    gap: 4,
  },
  sectionTitle: {
    color: '#12263a',
    fontSize: 16,
    fontWeight: '700',
  },
  metaText: {
    color: '#4a5d70',
    fontSize: 13,
  },
  subheading: {
    color: '#223548',
    fontSize: 14,
    fontWeight: '700',
  },
  tripList: {
    gap: 8,
  },
  tripItem: {
    borderWidth: 1,
    borderColor: '#d9e0e6',
    borderRadius: 6,
    padding: 10,
    gap: 3,
  },
  tripItemSelected: {
    borderColor: '#0f52ba',
    backgroundColor: '#f2f7ff',
  },
  tripCode: {
    color: '#12263a',
    fontSize: 14,
    fontWeight: '700',
  },
  parcelRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: 8,
    borderTopWidth: 1,
    borderTopColor: '#edf1f5',
    paddingVertical: 8,
  },
  parcelBarcode: {
    flex: 1,
    color: '#12263a',
    fontSize: 13,
  },
  successText: {
    color: '#1b5e20',
    fontSize: 12,
  },
  cameraSection: {
    gap: 8,
  },
  camera: {
    height: 230,
    borderRadius: 8,
    overflow: 'hidden',
    backgroundColor: '#12263a',
  },
  cameraUnavailable: {
    backgroundColor: '#f4f6f8',
    borderRadius: 6,
    padding: 10,
    gap: 8,
  },
  checklist: {
    gap: 10,
    borderTopWidth: 1,
    borderTopColor: '#edf1f5',
    paddingTop: 12,
  },
  checkRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 40,
  },
  checkMark: {
    color: '#0f52ba',
    fontSize: 22,
  },
  primaryButton: {
    backgroundColor: '#0f52ba',
    borderRadius: 6,
    paddingVertical: 12,
    alignItems: 'center',
  },
  buttonDisabled: {
    opacity: 0.55,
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
    paddingHorizontal: 10,
    paddingVertical: 8,
    alignItems: 'center',
  },
  secondaryButtonText: {
    color: '#0f52ba',
    fontSize: 13,
    fontWeight: '600',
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
  noticeBox: {
    backgroundColor: '#eaf2ff',
    borderColor: '#b7cff5',
    borderWidth: 1,
    borderRadius: 6,
    padding: 10,
  },
  noticeText: {
    color: '#153c75',
    fontSize: 13,
  },
});
