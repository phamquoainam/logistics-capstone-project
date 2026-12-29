import { CameraView, useCameraPermissions } from 'expo-camera';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  KeyboardAvoidingView,
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';

import {
  CourierApiError,
  type CourierLinehaulTripSummary,
  type CourierLinehaulWorkspace,
} from '../../platform/api/courierNativeApi';
import type { CourierLinehaulHandoverService } from './courierLinehaulHandoverService';
import { courierTheme } from '../../components/courierTheme';

interface CourierLinehaulHandoverScreenProps {
  accountId: string;
  service: CourierLinehaulHandoverService;
  keyboardVerticalOffset?: number;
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
    if (error.status === 503) return 'Chưa đọc được tuyến bàn giao từ máy chủ. Hãy kiểm tra lại sau.';
    return 'Không thể xác nhận trạng thái chuyển giao từ máy chủ.';
  }
  if (error instanceof Error) {
    if (error.message === 'LINEHAUL_PENDING_OPERATION_OTHER_ACCOUNT') {
      return 'Có thao tác chưa rõ của tài khoản Courier khác trên thiết bị này. Hãy khôi phục bằng đúng tài khoản trước khi tiếp tục.';
    }
    if (error.message === 'LINEHAUL_PENDING_OPERATION_OTHER_ORIGIN') {
      return 'Yêu cầu đang chờ thuộc máy chủ khác. Hãy trở về máy chủ đã gửi yêu cầu.';
    }
    if (error.message === 'LINEHAUL_ORIGINAL_OPERATION_UNKNOWN') {
      return 'Chưa tìm thấy biên nhận gốc. Chuyến và quyền hiện hành đã được kiểm tra. Bạn có thể gửi lại đúng yêu cầu đã lưu.';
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

type ReadFailure = { message: string; diagnostic: string };

function readFailure(stage: 'LIST' | 'DETAIL' | 'RECOVERY', error: unknown): ReadFailure {
  // A local decoder failure uses status 502 too. Only label a real HTTP response
  // with its numeric status. Never expose server codes, body, URL or identifiers.
  let kind = 'LOCAL';
  let message = formatHandoverError(error, stage === 'RECOVERY');
  if (error instanceof CourierApiError) {
    if (error.fromHttpResponse && Number.isInteger(error.status) && error.status >= 100 && error.status <= 599) {
      kind = `HTTP_${error.status}`;
      if (stage === 'LIST' && error.status === 404) message = 'Không tải được danh sách chuyến. Hãy làm mới.';
    } else if (error.code === 'INVALID_RESPONSE') {
      kind = 'INVALID_RESPONSE';
      message = 'Dữ liệu bàn giao không hợp lệ. Hãy làm mới trước khi tiếp tục.';
    } else if (error.code === 'NETWORK_ERROR') {
      kind = 'NETWORK';
      message = 'Không kết nối được với máy chủ. Kiểm tra kết nối rồi làm mới.';
    }
  }
  return { message, diagnostic: `handover-diagnostic-${stage}-${kind}` };
}

function isResourceDenial(error: unknown): boolean {
  return error instanceof CourierApiError && [401, 403, 404].includes(error.status);
}

function isTripCompleted(workspace: CourierLinehaulWorkspace): boolean {
  return (
    workspace.trip.state === 'HANDOVER_CONFIRMED' ||
    workspace.handover !== null
  );
}

export function CourierLinehaulHandoverScreen(props: CourierLinehaulHandoverScreenProps) {
  const [scope, setScope] = useState({ service: props.service, generation: 0 });
  if (scope.service !== props.service) {
    setScope({ service: props.service, generation: scope.generation + 1 });
  }
  return <CourierLinehaulHandoverState key={`${props.accountId}:${scope.generation}`} {...props} />;
}

function HandoverCamera({ onScan, onFailure }: {
  onScan: (event: { data: string }) => Promise<void>;
  onFailure: () => void;
}) {
  // A native callback may outlive its preview, even after a retry on the same Trip.
  const active = useRef(true);
  React.useLayoutEffect(() => {
    active.current = true;
    return () => { active.current = false; };
  }, []);

  return (
    <CameraView
      testID="handover-camera"
      style={styles.camera}
      facing="back"
      barcodeScannerSettings={{ barcodeTypes: ['qr', 'code128'] }}
      onBarcodeScanned={event => active.current ? onScan(event) : undefined}
      onMountError={() => {
        if (!active.current) return;
        active.current = false;
        onFailure();
      }}
    />
  );
}

function CourierLinehaulHandoverState({
  accountId,
  service,
  keyboardVerticalOffset = 0,
}: CourierLinehaulHandoverScreenProps) {
  const [permission, requestPermission] = useCameraPermissions();
  const [cameraFailed, setCameraFailed] = useState(false);
  const showCamera = permission?.granted && !cameraFailed;
  const [trips, setTrips] = useState<CourierLinehaulTripSummary[]>([]);
  const [nextAfter, setNextAfter] = useState<string | null>(null);
  const [selectedTripId, setSelectedTripId] = useState<string | null>(null);
  const [workspace, setWorkspace] = useState<(CourierLinehaulWorkspace & { readId: number }) | null>(null);
  const [etag, setEtag] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadingMoreService, setLoadingMoreService] = useState<CourierLinehaulHandoverService | null>(null);
  const loadingMore = loadingMoreService === service;
  const [busyService, setBusyService] = useState<CourierLinehaulHandoverService | null>(null);
  const busy = busyService === service;
  const [pendingRecovery, setPendingRecovery] = useState(false);
  const [vehicleChecked, setVehicleChecked] = useState(false);
  const [loadChecked, setLoadChecked] = useState(false);
  const [manualCode, setManualCode] = useState('');
  const [canRetryOriginal, setCanRetryOriginal] = useState(false);
  const recoveryRunning = useRef(false);
  const [errorMessage, setErrorMessage] = useState<string | ReadFailure | { scan: string } | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const processingCommand = useRef<number | null>(null);
  const selectedTripIdRef = useRef<string | null>(null);

  const live = useRef(false);
  const contextVersion = useRef(0);
  const readVersion = useRef(0);
  const currentRead = useCallback((version: number) =>
    live.current && readVersion.current === version, []);
  const currentContext = useCallback((version: number) =>
    live.current && contextVersion.current === version, []);
  const clearDetail = useCallback(() => {
    setWorkspace(null);
    setEtag(null);
    setVehicleChecked(false);
    setLoadChecked(false);
    setManualCode('');
  }, []);
  const beginRead = useCallback(() => {
    const version = ++readVersion.current;
    clearDetail();
    setLoading(true);
    return version;
  }, [clearDetail]);
  const clearDeniedResource = useCallback((error: unknown) => {
    if (!isResourceDenial(error)) return;
    ++readVersion.current;
    selectedTripIdRef.current = null;
    setSelectedTripId(null);
    setTrips([]);
    setNextAfter(null);
    clearDetail();
    setNotice(null);
    setLoading(false);
    setLoadingMoreService(null);
    // The original pending operation is retained by the existing service/store.
  }, [clearDetail]);
  const acceptWorkspace = useCallback((
    tripId: string,
    response: { workspace: CourierLinehaulWorkspace; etag: string },
    version: number,
  ) => {
    if (!currentRead(version) || selectedTripIdRef.current !== tripId) return;
    if (response.workspace.trip.id !== tripId) {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
    setWorkspace({ ...response.workspace, readId: version });
    setEtag(response.etag);
  }, [currentRead]);

  const loadTrips = useCallback(async (
    version: number,
    preferredTripId: string | null = selectedTripIdRef.current,
  ) => {
    let page;
    try {
      page = await service.listHandovers({ limit: 50 });
    } catch (error) {
      if (!currentRead(version)) return;
      setTrips([]);
      setNextAfter(null);
      selectedTripIdRef.current = null;
      setSelectedTripId(null);
      clearDeniedResource(error);
      setErrorMessage(current => current ?? readFailure('LIST', error));
      return;
    }
    if (!currentRead(version)) return;
    setTrips(page.items);
    setNextAfter(page.nextAfter);
    const selected = page.items.find((trip) => trip.id === preferredTripId)
      ?? page.items.find(trip => trip.state === 'ASSIGNED') ?? page.items[0];
    if (!selected) {
      selectedTripIdRef.current = null;
      setSelectedTripId(null);
      return;
    }
    selectedTripIdRef.current = selected.id;
    setSelectedTripId(selected.id);
    const response = await service.getHandover(selected.id);
    acceptWorkspace(selected.id, response, version);
  }, [acceptWorkspace, clearDeniedResource, currentRead, service]);

  const refresh = useCallback(async (version: number, retryOriginal = false) => {
    setCanRetryOriginal(false);
    try {
      try {
        if (retryOriginal) await service.reconcilePending(accountId, true);
        else await service.reconcilePending(accountId);
        if (!currentRead(version)) return;
        setPendingRecovery(false);
      } catch (error) {
        if (!currentRead(version)) return;
        setPendingRecovery(true);
        setCanRetryOriginal(error instanceof Error && error.message === 'LINEHAUL_ORIGINAL_OPERATION_UNKNOWN');
        clearDeniedResource(error);
        setErrorMessage(readFailure('RECOVERY', error));
      }
      if (!currentRead(version)) return;
      try {
        await loadTrips(version);
      } catch (error) {
        if (!currentRead(version)) return;
        clearDeniedResource(error);
        setErrorMessage((current) => current ?? readFailure('DETAIL', error));
      }
    } finally {
      if (currentRead(version)) setLoading(false);
    }
  }, [accountId, clearDeniedResource, currentRead, loadTrips, service]);

  const invalidateContext = useCallback(() => {
    live.current = false;
    ++contextVersion.current;
    ++readVersion.current;
  }, []);
  useEffect(() => {
    live.current = true;
    const version = ++readVersion.current;
    void refresh(version);
    return invalidateContext;
  }, [invalidateContext, refresh]);

  function startRefresh() {
    const version = beginRead();
    setErrorMessage(null);
    setNotice(null);
    void refresh(version);
  }

  async function retryOriginal() {
    if (!canRetryOriginal || loading || busy || recoveryRunning.current) return;
    recoveryRunning.current = true;
    setErrorMessage(null);
    try { await refresh(beginRead(), true); }
    finally { recoveryRunning.current = false; }
  }

  async function enableCamera() {
    setErrorMessage(null);
    setCameraFailed(false);
    if (permission?.granted) return;
    try {
      await requestPermission();
    } catch {
      setErrorMessage('Không thể yêu cầu quyền camera. Bạn có thể nhập đúng mã in trên Seal hoặc kiện.');
    }
  }

  async function selectTrip(tripId: string) {
    if (busy) return;
    const version = beginRead();
    selectedTripIdRef.current = tripId;
    setSelectedTripId(tripId);
    setErrorMessage(null);
    setNotice(null);
    try {
      const response = await service.getHandover(tripId);
      acceptWorkspace(tripId, response, version);
    } catch (error) {
      if (!currentRead(version)) return;
      clearDeniedResource(error);
      setErrorMessage(readFailure('DETAIL', error));
    } finally {
      if (currentRead(version)) setLoading(false);
    }
  }

  async function loadMore() {
    if (!nextAfter || loadingMore || busy) return;
    const version = readVersion.current;
    const context = contextVersion.current;
    setLoadingMoreService(service);
    setErrorMessage(null);
    try {
      const page = await service.listHandovers({ after: nextAfter, limit: 50 });
      if (!currentRead(version)) return;
      setTrips((current) => {
        const knownIds = new Set(current.map((trip) => trip.id));
        return [...current, ...page.items.filter((trip) => !knownIds.has(trip.id))];
      });
      setNextAfter(page.nextAfter);
    } catch (error) {
      if (!currentRead(version)) return;
      clearDeniedResource(error);
      setErrorMessage(readFailure('LIST', error));
    } finally {
      if (currentContext(context)) setLoadingMoreService(null);
    }
  }

  async function reloadWorkspace(expectedVersion: number, tripId: string, prefix: string, keepPreview = false) {
    if (!currentRead(expectedVersion) || selectedTripIdRef.current !== tripId) return;
    // Keep the native preview attached only for this scan's own readback.
    // Invalidate frames immediately. No new scan until the fresh GET succeeds.
    const version = keepPreview ? ++readVersion.current : beginRead();
    try {
      const response = await service.getHandover(tripId);
      acceptWorkspace(tripId, response, version);
    } catch (error) {
      if (!currentRead(version)) return;
      clearDetail();
      clearDeniedResource(error);
      const failure = readFailure('DETAIL', error);
      setErrorMessage({ ...failure, message: `${prefix} ${failure.message}` });
    } finally {
      if (currentRead(version)) setLoading(false);
    }
  }

  async function submitScan(rawValue: string, fromCamera: boolean) {
    if (!workspace || !etag || workspace.trip.id !== selectedTripIdRef.current || busy || pendingRecovery || isTripCompleted(workspace)) return;
    if (workspace.schemaVersion === 'LINEHAUL_HANDOVER_ROUTING_2' && !workspace.canHandover) return;

    let body;
    if (!workspace.scans.sealVerified) {
      if (rawValue !== workspace.trip.seal.id) {
        setErrorMessage({ scan: 'Quét đúng mã Seal của Manifest đang niêm phong chuyến này.' });
        return;
      }
      body = { kind: 'SEAL' as const, value: rawValue };
    } else {
      const parcel = workspace.trip.items.find((item) => item.barcode === rawValue);
      if (!parcel) {
        setErrorMessage({ scan: 'Mã quét không thuộc đúng danh sách kiện đã niêm phong.' });
        return;
      }
      if (workspace.scans.parcelIds.includes(parcel.parcelId)) {
        setErrorMessage({ scan: 'Kiện này đã được máy chủ ghi nhận cho lần giao hiện tại.' });
        return;
      }
      body = { kind: 'PARCEL' as const, value: rawValue };
    }

    const version = readVersion.current;
    const context = contextVersion.current;
    const tripId = workspace.trip.id;
    setBusyService(service);
    setErrorMessage(null);
    setNotice(null);
    try {
      try {
        const effectiveRoute = workspace.effectiveRoute;
        await service.scan(accountId, tripId, etag, effectiveRoute ? {
          ...body, routing: { routeVersion: effectiveRoute.routeVersion, routeRevisionId: effectiveRoute.routeRevisionId },
        } : body);
      } catch (error) {
        if (currentContext(context)) setPendingRecovery(true);
        if (currentRead(version)) {
          ++readVersion.current;
          clearDeniedResource(error);
          setErrorMessage(formatHandoverError(error, true));
        }
        return;
      }
      if (!currentRead(version)) return;
      setManualCode('');
      setNotice('Lần quét đã được máy chủ ghi nhận; thao tác này chưa chuyển quyền giữ kiện.');
      await reloadWorkspace(version, tripId, 'Máy chủ đã ghi nhận lần quét nhưng không tải lại được trạng thái.', fromCamera);
    } finally {
      if (currentContext(context)) setBusyService(null);
    }
  }

  async function dispatchScan(value: string, fromCamera: boolean) {
    if (!workspace || !currentRead(workspace.readId)) return;
    const context = contextVersion.current;
    if (processingCommand.current === context || busy || pendingRecovery) return;
    processingCommand.current = context;
    try {
      await submitScan(value, fromCamera);
    } finally {
      if (processingCommand.current === context) processingCommand.current = null;
    }
  }

  async function handleBarcodeScanned(event: { data: string }) {
    // The last label can still be in frame. It must not take the command
    // lock from a different label delivered in the same camera batch.
    if (workspace?.scans.sealVerified && (event.data === workspace.trip.seal.id ||
        workspace.trip.items.some(item => item.barcode === event.data &&
          workspace.scans.parcelIds.includes(item.parcelId)))) return;
    return dispatchScan(event.data, true);
  }

  function submitManualCode() {
    if (manualCode.trim()) void dispatchScan(manualCode, false);
  }

  async function submitDriverConfirmation() {
    const context = contextVersion.current;
    if (processingCommand.current === context || !workspace || !etag ||
        workspace.trip.id !== selectedTripIdRef.current || busy || pendingRecovery) return;
    if (workspace.schemaVersion === 'LINEHAUL_HANDOVER_ROUTING_2' && !workspace.canHandover) return;
    if (!vehicleChecked || !loadChecked) return;
    const allParcelsScanned = workspace.trip.items.every((item) =>
      workspace.scans.parcelIds.includes(item.parcelId),
    );
    if (!workspace.scans.sealVerified || !allParcelsScanned || isTripCompleted(workspace)) return;

    const version = readVersion.current;
    const tripId = workspace.trip.id;
    processingCommand.current = context;
    setBusyService(service);
    setErrorMessage(null);
    setNotice(null);
    try {
      try {
        const effectiveRoute = workspace.effectiveRoute;
        const checks = { vehicleChecked: true, loadChecked: true } as const;
        await service.confirm(accountId, tripId, etag, effectiveRoute ? {
          ...checks, routing: { routeVersion: effectiveRoute.routeVersion, routeRevisionId: effectiveRoute.routeRevisionId },
        } : checks);
      } catch (error) {
        if (currentContext(context)) setPendingRecovery(true);
        if (currentRead(version)) {
          ++readVersion.current;
          clearDeniedResource(error);
          setErrorMessage(formatHandoverError(error, true));
        }
        return;
      }
      if (!currentRead(version)) return;
      setNotice('Xác nhận Courier đã được ghi nhận. Chỉ Operations mới hoàn tất chuyển giao và đổi bên giữ.');
      await reloadWorkspace(version, tripId, 'Máy chủ đã ghi nhận xác nhận Courier nhưng không tải lại được trạng thái.');
    } finally {
      if (processingCommand.current === context) processingCommand.current = null;
      if (currentContext(context)) setBusyService(null);
    }
  }

  const allParcelsScanned = workspace?.trip.items.every((item) =>
    workspace.scans.parcelIds.includes(item.parcelId),
  ) ?? false;
  const tripCompleted = workspace ? isTripCompleted(workspace) : false;
  const scanEligible =
    Boolean(workspace) &&
    workspace?.trip.state === 'ASSIGNED' &&
    (workspace.schemaVersion !== 'LINEHAUL_HANDOVER_ROUTING_2' || workspace.canHandover) &&
    !workspace?.driverConfirmed &&
    !tripCompleted &&
    !pendingRecovery;
  const canScan = scanEligible && !busy;

  const isScanError = errorMessage !== null && typeof errorMessage !== 'string' && 'scan' in errorMessage;
  const readError = errorMessage && typeof errorMessage !== 'string' && 'diagnostic' in errorMessage
    ? errorMessage : null;
  const errorAlert = errorMessage && (
    <View
      testID="handover-error"
      style={isScanError && !showCamera ? undefined : styles.errorBox}
      accessible
      accessibilityRole="alert"
      accessibilityLiveRegion="polite"
    >
      <Text style={styles.errorText}>
        {typeof errorMessage === 'string' ? errorMessage : 'scan' in errorMessage ? errorMessage.scan : errorMessage.message}
      </Text>
    </View>
  );

  const content = (
    <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={styles.container}>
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

        {readError ? <View testID={readError.diagnostic}>{errorAlert}</View> : !isScanError && errorAlert}
        {canRetryOriginal && (
          <Pressable accessibilityRole="button" style={styles.secondaryButton} disabled={loading || busy}
            onPress={() => void retryOriginal()} testID="handover-retry-original">
            <Text style={styles.secondaryButtonText}>Gửi lại đúng yêu cầu đã lưu</Text>
          </Pressable>
        )}
        {notice ? (
          <View style={styles.noticeBox}>
            <Text style={styles.noticeText}>{notice}</Text>
          </View>
        ) : null}

        {loading && trips.length === 0 ? (
          <ActivityIndicator testID="handover-loading" color="#161616" />
        ) : trips.length === 0 && !nextAfter ? (
          !errorMessage && !pendingRecovery && (
            <Text testID="handover-empty" style={styles.metaText}>
              Chưa có chuyến cần bàn giao.
            </Text>
          )
        ) : (
          <View style={styles.tripList}>
            {!trips.length && !errorMessage && (
              <Text style={styles.metaText}>Trang này chỉ có chuyến đã qua bước bàn giao. Hãy tải thêm chuyến.</Text>
            )}
            {trips.map((trip) => (
              <Pressable
                key={trip.id}
                testID={`handover-trip-${trip.id}`}
                disabled={busy}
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
                  {trip.effectiveRoute?.effectiveLeg.destinationCode ?? trip.route.destinationCode} · {trip.itemCount} kiện · {trip.state === 'ASSIGNED' ? 'Chờ bàn giao' : 'Đã bàn giao'}
                </Text>
              </Pressable>
            ))}
            {nextAfter ? (
              <Pressable
                testID="handover-load-more"
                style={styles.secondaryButton}
                onPress={() => void loadMore()}
                disabled={loadingMore || loading || busy}
                accessibilityRole="button"
              >
                {loadingMore ? (
                  <ActivityIndicator color="#161616" />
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
            Điểm đến hiện hành: {workspace.effectiveRoute?.effectiveLeg.destinationCode ?? workspace.trip.route.destinationCode}
          </Text>
          {workspace.effectiveRoute?.routeKind === 'REROUTED' && (
            <Text style={styles.metaText}>
              Đã đổi tuyến · Phiên bản {workspace.effectiveRoute.routeVersion} · Đích trên chứng từ gốc: {workspace.trip.route.destinationCode}
            </Text>
          )}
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
              {scanEligible && !allParcelsScanned && (!busy || showCamera) ? (
                <View testID="handover-scan-panel" style={styles.cameraSection}>
                  <Text style={styles.subheading}>
                    {workspace.scans.sealVerified
                      ? 'Quét lần lượt từng kiện còn thiếu'
                      : 'Quét Seal của Manifest trước'}
                  </Text>
                  {showCamera && (
                    <Text style={styles.metaText} accessibilityLiveRegion="polite">
                      {busy ? 'Đang đối chiếu với máy chủ…' : 'Chỉ để một mã chưa quét trong khung hình.'}
                    </Text>
                  )}
                  {showCamera && isScanError && errorAlert}
                  {showCamera ? (
                    <HandoverCamera onScan={handleBarcodeScanned} onFailure={() => setCameraFailed(true)} />
                  ) : (
                    <View style={styles.cameraUnavailable}>
                      {(permission?.granted || permission?.canAskAgain !== false) && (
                        <Pressable
                          testID="handover-request-camera"
                          style={styles.secondaryButton}
                          onPress={() => void enableCamera()}
                          disabled={!permission || busy || pendingRecovery}
                          accessibilityRole="button"
                        >
                          <Text style={styles.secondaryButtonText}>
                            {permission?.granted ? 'Thử lại camera' : permission ? 'Cấp quyền camera' : 'Đang kiểm tra camera...'}
                          </Text>
                        </Pressable>
                      )}
                      {isScanError ? errorAlert : (
                        <Text style={styles.metaText} accessibilityLiveRegion="polite">
                          {permission?.granted
                            ? 'Không mở được camera. Thử lại hoặc nhập mã in trên Seal hoặc kiện.'
                            : 'Camera chưa được cấp quyền. Bạn có thể nhập đúng mã in trên Seal hoặc kiện.'}
                        </Text>
                      )}
                      <TextInput
                        testID="handover-manual-code"
                        accessibilityLabel="Mã Seal hoặc kiện"
                        style={styles.manualInput}
                        value={manualCode}
                        onChangeText={(value) => {
                          setManualCode(value);
                          if (isScanError) setErrorMessage(null);
                        }}
                        editable={!busy && !pendingRecovery}
                        autoCapitalize="none"
                        autoCorrect={false}
                        autoComplete="off"
                        returnKeyType="go"
                        onSubmitEditing={submitManualCode}
                        placeholder="Nhập đúng mã trên nhãn"
                      />
                      <Pressable
                        testID="handover-manual-submit"
                        style={[styles.primaryButton, (!manualCode.trim() || busy || pendingRecovery) && styles.buttonDisabled]}
                        accessibilityRole="button"
                        disabled={!manualCode.trim() || busy || pendingRecovery}
                        onPress={submitManualCode}
                      >
                        <Text style={styles.primaryButtonText}>Đối chiếu mã đã nhập</Text>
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
                      <ActivityIndicator color="#161616" />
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
  return (
    <KeyboardAvoidingView
      behavior="padding"
      keyboardVerticalOffset={Platform.OS === 'android' ? keyboardVerticalOffset : 0}
      style={styles.viewport}
    >
      {content}
    </KeyboardAvoidingView>
  );
}

const styles = StyleSheet.create({
  viewport: { flex: 1 },
  container: {
    padding: 16,
    gap: 14,
  },
  section: {
    backgroundColor: courierTheme.colors.surface,
    borderWidth: 1,
    borderColor: courierTheme.colors.border,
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
    color: courierTheme.colors.ink,
    fontFamily: 'BeVietnamPro', fontSize: 16,
    fontWeight: '700',
  },
  metaText: {
    color: courierTheme.colors.muted,
    fontFamily: 'BeVietnamPro', fontSize: 13,
  },
  subheading: {
    color: '#223548',
    fontFamily: 'BeVietnamPro', fontSize: 14,
    fontWeight: '700',
  },
  tripList: {
    gap: 8,
  },
  tripItem: {
    borderWidth: 1,
    borderColor: '#DCDED5',
    borderRadius: 6,
    padding: 10,
    gap: 3,
  },
  tripItemSelected: {
    borderColor: '#161616',
    backgroundColor: '#f2f7ff',
  },
  tripCode: {
    color: '#161616',
    fontFamily: 'BeVietnamPro', fontSize: 14,
    fontWeight: '700',
  },
  parcelRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: 8,
    borderTopWidth: 1,
    borderTopColor: '#DCDED5',
    paddingVertical: 8,
  },
  parcelBarcode: {
    flex: 1,
    color: '#161616',
    fontFamily: 'BeVietnamPro', fontSize: 13,
  },
  successText: {
    color: '#1b5e20',
    fontFamily: 'BeVietnamPro', fontSize: 12,
  },
  cameraSection: {
    gap: 8,
  },
  camera: {
    height: 230,
    borderRadius: 8,
    overflow: 'hidden',
    backgroundColor: '#161616',
  },
  cameraUnavailable: {
    backgroundColor: '#f4f6f8',
    borderRadius: 6,
    padding: 10,
    gap: 8,
  },
  manualInput: {
    color: courierTheme.colors.ink,
    backgroundColor: courierTheme.colors.surface,
    minHeight: courierTheme.minimumTouchSize,
    borderWidth: 1,
    borderColor: courierTheme.colors.fieldBorder,
    borderRadius: 8,
    padding: 12,
  },
  checklist: {
    gap: 10,
    borderTopWidth: 1,
    borderTopColor: '#DCDED5',
    paddingTop: 12,
  },
  checkRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: courierTheme.minimumTouchSize,
  },
  checkMark: {
    color: '#161616',
    fontFamily: 'BeVietnamPro', fontSize: 22,
  },
  primaryButton: {
    minHeight: courierTheme.minimumTouchSize,
    justifyContent: 'center',
    backgroundColor: courierTheme.colors.accent,
    borderRadius: 6,
    paddingVertical: 12,
    alignItems: 'center',
  },
  buttonDisabled: {
    opacity: 0.55,
  },
  primaryButtonText: {
    color: courierTheme.colors.ink,
    fontFamily: 'BeVietnamPro', fontSize: 14,
    fontWeight: '600',
  },
  secondaryButton: {
    minHeight: courierTheme.minimumTouchSize,
    justifyContent: 'center',
    borderWidth: 1,
    borderColor: courierTheme.colors.action,
    borderRadius: 6,
    paddingHorizontal: 10,
    paddingVertical: 8,
    alignItems: 'center',
  },
  secondaryButtonText: {
    color: courierTheme.colors.action,
    fontFamily: 'BeVietnamPro', fontSize: 13,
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
    fontFamily: 'BeVietnamPro', fontSize: 13,
  },
  noticeBox: {
    backgroundColor: '#EBFABD',
    borderColor: '#b7cff5',
    borderWidth: 1,
    borderRadius: 6,
    padding: 10,
  },
  noticeText: {
    color: '#153c75',
    fontFamily: 'BeVietnamPro', fontSize: 13,
  },
});
