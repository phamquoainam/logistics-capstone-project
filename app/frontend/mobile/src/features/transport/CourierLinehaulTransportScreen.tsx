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
  type CourierLinehaulTransportTripSummary,
  type CourierLinehaulTransportWorkspace,
} from '../../platform/api/courierNativeApi';
import type { CourierLinehaulHandoverService } from '../handover/courierLinehaulHandoverService';
import { CourierIncidentPanel } from '../incidents/CourierIncidentPanel';
import type { CourierIncidentService } from '../incidents/courierIncidentService';

interface CourierLinehaulTransportScreenProps {
  accountId: string;
  service: CourierLinehaulHandoverService;
  incidents?: CourierIncidentService;
}

function formatTransportError(error: unknown, pendingOperation = false): string {
  if (error instanceof CourierApiError) {
    if (error.status === 401 || error.status === 403) {
      return 'Phiên hoặc quyền vận chuyển không còn hợp lệ. Hãy đăng nhập lại.';
    }
    if (error.status === 404) {
      return 'Không tìm thấy chuyến được giao cho phiên Courier hiện tại.';
    }
    if (error.code === 'PRECONDITION_STALE' || error.status === 412) {
      return 'Chuyến đã thay đổi. Hãy khôi phục và làm mới trước khi tiếp tục.';
    }
    return 'Không thể xác nhận trạng thái vận chuyển từ máy chủ.';
  }
  if (error instanceof Error) {
    if (error.message === 'LINEHAUL_PENDING_OPERATION_OTHER_ACCOUNT') {
      return 'Có thao tác chưa rõ của tài khoản Courier khác trên thiết bị này. Hãy khôi phục bằng đúng tài khoản trước khi tiếp tục.';
    }
    if (error.message === 'LINEHAUL_SECURE_STORAGE_UNAVAILABLE') {
      return 'Không thể lưu an toàn thao tác trên thiết bị. Chưa gửi yêu cầu.';
    }
    if (error.message === 'LINEHAUL_PENDING_OPERATION_CORRUPT') {
      return 'Không thể đọc an toàn thao tác đang chờ. Không gửi thao tác mới.';
    }
  }
  return pendingOperation
    ? 'Không thể xác nhận kết quả. Thao tác gốc đã được lưu an toàn; hãy khôi phục trước khi gửi tiếp.'
    : 'Không thể tải trạng thái vận chuyển. Hãy kiểm tra kết nối rồi làm mới.';
}

function isResourceDenial(error: unknown): boolean {
  return error instanceof CourierApiError && [401, 403, 404].includes(error.status);
}

export function CourierLinehaulTransportScreen(props: CourierLinehaulTransportScreenProps) {
  const [scope, setScope] = useState({ service: props.service, generation: 0 });
  if (scope.service !== props.service) {
    setScope({ service: props.service, generation: scope.generation + 1 });
  }
  return (
    <CourierLinehaulTransportState
      key={`${props.accountId}:${scope.generation}`}
      {...props}
    />
  );
}

function CourierLinehaulTransportState({
  accountId,
  service,
  incidents,
}: CourierLinehaulTransportScreenProps) {
  const [trips, setTrips] = useState<CourierLinehaulTransportTripSummary[]>([]);
  const [nextAfter, setNextAfter] = useState<string | null>(null);
  const [selectedTripId, setSelectedTripId] = useState<string | null>(null);
  const [workspace, setWorkspace] = useState<CourierLinehaulTransportWorkspace | null>(null);
  const [etag, setEtag] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [busy, setBusy] = useState(false);
  const [pendingRecovery, setPendingRecovery] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const live = useRef(false);
  const requestId = useRef(0);
  const selectedTripIdRef = useRef<string | null>(null);

  const clearWorkspace = useCallback(() => {
    setWorkspace(null);
    setEtag(null);
  }, []);

  const acceptWorkspace = useCallback((
    tripId: string,
    response: { workspace: CourierLinehaulTransportWorkspace; etag: string },
    request: number,
  ) => {
    if (!live.current || requestId.current !== request || selectedTripIdRef.current !== tripId) return;
    if (
      response.workspace.schemaVersion !== 'LINEHAUL_TRANSPORT_1' ||
      response.workspace.trip.id !== tripId
    ) {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
    setWorkspace(response.workspace);
    setEtag(response.etag);
  }, []);

  const clearDeniedResource = useCallback((error: unknown) => {
    if (!isResourceDenial(error)) return;
    ++requestId.current;
    selectedTripIdRef.current = null;
    setSelectedTripId(null);
    setTrips([]);
    setNextAfter(null);
    clearWorkspace();
    setNotice(null);
    setLoading(false);
    setLoadingMore(false);
  }, [clearWorkspace]);

  const loadTrips = useCallback(async (request: number) => {
    const page = await service.listTransportTrips({ limit: 50 });
    if (!live.current || requestId.current !== request) return;
    setTrips(page.items);
    setNextAfter(page.nextAfter);
    const selected = page.items.find((trip) => trip.id === selectedTripIdRef.current) ?? page.items[0];
    if (!selected) {
      selectedTripIdRef.current = null;
      setSelectedTripId(null);
      clearWorkspace();
      return;
    }
    selectedTripIdRef.current = selected.id;
    setSelectedTripId(selected.id);
    const response = await service.getTransportWorkspace(selected.id);
    acceptWorkspace(selected.id, response, request);
  }, [acceptWorkspace, clearWorkspace, service]);

  const refresh = useCallback(async () => {
    const request = ++requestId.current;
    setLoading(true);
    setErrorMessage(null);
    try {
      try {
        await service.reconcilePending(accountId);
        if (!live.current || requestId.current !== request) return;
        setPendingRecovery(false);
      } catch (error) {
        if (!live.current || requestId.current !== request) return;
        setPendingRecovery(true);
        clearDeniedResource(error);
        setErrorMessage(formatTransportError(error, true));
      }
      if (!live.current || requestId.current !== request) return;
      try {
        await loadTrips(request);
      } catch (error) {
        if (!live.current || requestId.current !== request) return;
        clearDeniedResource(error);
        setErrorMessage((current) => current ?? formatTransportError(error));
      }
    } finally {
      if (live.current && requestId.current === request) setLoading(false);
    }
  }, [accountId, clearDeniedResource, loadTrips, service]);

  const invalidateContext = useCallback(() => {
    live.current = false;
    ++requestId.current;
  }, []);

  useEffect(() => {
    live.current = true;
    void Promise.resolve().then(() => {
      if (live.current) return refresh();
    });
    return invalidateContext;
  }, [invalidateContext, refresh]);

  async function selectTrip(tripId: string) {
    if (busy) return;
    const request = ++requestId.current;
    selectedTripIdRef.current = tripId;
    setSelectedTripId(tripId);
    clearWorkspace();
    setLoading(true);
    setErrorMessage(null);
    setNotice(null);
    try {
      const response = await service.getTransportWorkspace(tripId);
      acceptWorkspace(tripId, response, request);
    } catch (error) {
      if (!live.current || requestId.current !== request) return;
      clearDeniedResource(error);
      setErrorMessage(formatTransportError(error));
    } finally {
      if (live.current && requestId.current === request) setLoading(false);
    }
  }

  async function loadMore() {
    if (!nextAfter || loadingMore || busy) return;
    const request = requestId.current;
    setLoadingMore(true);
    setErrorMessage(null);
    try {
      const page = await service.listTransportTrips({ after: nextAfter, limit: 50 });
      if (!live.current || requestId.current !== request) return;
      setTrips((current) => {
        const knownIds = new Set(current.map((trip) => trip.id));
        return [...current, ...page.items.filter((trip) => !knownIds.has(trip.id))];
      });
      setNextAfter(page.nextAfter);
    } catch (error) {
      if (!live.current || requestId.current !== request) return;
      clearDeniedResource(error);
      setErrorMessage(formatTransportError(error));
    } finally {
      if (live.current && requestId.current === request) setLoadingMore(false);
    }
  }

  async function submitCommand(operation: 'DEPART' | 'ARRIVE') {
    if (!workspace || !etag || busy || pendingRecovery || workspace.trip.id !== selectedTripIdRef.current) return;
    const allowed = operation === 'DEPART' ? workspace.canDepart : workspace.canArrive;
    if (!allowed) return;

    const request = requestId.current;
    const tripId = workspace.trip.id;
    setBusy(true);
    setErrorMessage(null);
    setNotice(null);
    try {
      try {
        if (operation === 'DEPART') {
          await service.depart(accountId, tripId, etag);
        } else {
          await service.arrive(accountId, tripId, etag);
        }
      } catch (error) {
        if (live.current && requestId.current === request) {
          setPendingRecovery(true);
          setErrorMessage(formatTransportError(error, true));
        }
        return;
      }
      if (!live.current || requestId.current !== request) return;
      setNotice(
        operation === 'DEPART'
          ? 'Khởi hành đã được ghi nhận. Chuyến vẫn do Courier giữ cho đến khi có quy trình nhận hàng thực tế.'
          : 'Đã ghi nhận xe đến nơi. Đây chưa phải xác nhận Receiving hoặc bằng chứng POD.',
      );
      await refresh();
    } finally {
      if (live.current) setBusy(false);
    }
  }

  return (
    <ScrollView contentContainerStyle={styles.container}>
      <View style={styles.section}>
        <View style={styles.headerRow}>
          <View style={styles.headerText}>
            <Text style={styles.sectionTitle}>Vận chuyển đường dài</Text>
            <Text style={styles.metaText}>
              Trạng thái chuyến và quyền thao tác được xác định bởi máy chủ.
            </Text>
          </View>
          <Pressable
            testID="transport-refresh"
            style={styles.secondaryButton}
            onPress={() => void refresh()}
            disabled={loading || busy}
            accessibilityRole="button"
          >
            <Text style={styles.secondaryButtonText}>
              {pendingRecovery ? 'Khôi phục' : 'Làm mới'}
            </Text>
          </Pressable>
        </View>

        {errorMessage ? (
          <View testID="transport-error" style={styles.errorBox} accessibilityRole="alert">
            <Text style={styles.errorText}>{errorMessage}</Text>
          </View>
        ) : null}
        {notice ? (
          <View testID="transport-notice" style={styles.noticeBox}>
            <Text style={styles.noticeText}>{notice}</Text>
          </View>
        ) : null}

        {loading && trips.length === 0 ? (
          <ActivityIndicator testID="transport-loading" color="#0f52ba" />
        ) : trips.length === 0 ? (
          <Text testID="transport-empty" style={styles.metaText}>
            Chưa có chuyến vận chuyển được giao.
          </Text>
        ) : (
          <View style={styles.tripList}>
            {trips.map((trip) => (
              <Pressable
                key={trip.id}
                testID={`transport-trip-${trip.id}`}
                disabled={busy}
                style={[styles.tripItem, selectedTripId === trip.id && styles.tripItemSelected]}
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
                testID="transport-load-more"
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
          <Text testID="transport-state" style={styles.metaText}>
            Trạng thái: {workspace.trip.state}
          </Text>
          {workspace.departure ? (
            <Text style={styles.metaText}>
              Khởi hành: {workspace.departure.occurredAt}
            </Text>
          ) : null}
          {workspace.arrival ? (
            <Text style={styles.metaText}>
              Đến nơi: {workspace.arrival.occurredAt}
            </Text>
          ) : null}
          <Text style={styles.metaText}>
            Kiện Courier đang giữ: {workspace.courierHeldParcelIds.length}
          </Text>

          {workspace.canDepart ? (
            <Pressable
              testID="transport-depart"
              style={[styles.primaryButton, (busy || pendingRecovery) && styles.buttonDisabled]}
              onPress={() => void submitCommand('DEPART')}
              disabled={busy || pendingRecovery}
              accessibilityRole="button"
            >
              {busy ? <ActivityIndicator color="#ffffff" /> : <Text style={styles.primaryButtonText}>Ghi nhận khởi hành</Text>}
            </Pressable>
          ) : null}
          {workspace.canArrive ? (
            <Pressable
              testID="transport-arrive"
              style={[styles.primaryButton, (busy || pendingRecovery) && styles.buttonDisabled]}
              onPress={() => void submitCommand('ARRIVE')}
              disabled={busy || pendingRecovery}
              accessibilityRole="button"
            >
              {busy ? <ActivityIndicator color="#ffffff" /> : <Text style={styles.primaryButtonText}>Ghi nhận đến nơi</Text>}
            </Pressable>
          ) : null}
          <View style={styles.noticeBox}>
            <Text style={styles.noticeText}>
              DEPART/ARRIVE chỉ ghi nhận mốc vận chuyển. Chức năng Receiving và Delivery/POD không thuộc màn hình này.
            </Text>
          </View>
          {incidents && <CourierIncidentPanel service={incidents} trip={workspace.trip} disabled={busy || loading || pendingRecovery}/>}
        </View>
      ) : null}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: {
    padding: 16,
    gap: 16,
  },
  section: {
    backgroundColor: '#ffffff',
    borderRadius: 12,
    padding: 16,
    gap: 12,
    elevation: 1,
  },
  headerRow: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    justifyContent: 'space-between',
    gap: 12,
  },
  headerText: {
    flex: 1,
  },
  sectionTitle: {
    color: '#12263a',
    fontSize: 17,
    fontWeight: '700',
  },
  metaText: {
    color: '#5c6f82',
    fontSize: 13,
  },
  tripList: {
    gap: 8,
  },
  tripItem: {
    borderWidth: 1,
    borderColor: '#d9e0e6',
    borderRadius: 8,
    padding: 12,
    gap: 4,
  },
  tripItemSelected: {
    borderColor: '#0f52ba',
    backgroundColor: '#eef5ff',
  },
  tripCode: {
    color: '#12263a',
    fontSize: 15,
    fontWeight: '700',
  },
  secondaryButton: {
    alignItems: 'center',
    borderRadius: 8,
    borderWidth: 1,
    borderColor: '#0f52ba',
    paddingHorizontal: 12,
    paddingVertical: 10,
  },
  secondaryButtonText: {
    color: '#0f52ba',
    fontSize: 13,
    fontWeight: '700',
  },
  primaryButton: {
    alignItems: 'center',
    backgroundColor: '#0f52ba',
    borderRadius: 8,
    padding: 12,
  },
  primaryButtonText: {
    color: '#ffffff',
    fontWeight: '700',
  },
  buttonDisabled: {
    opacity: 0.55,
  },
  errorBox: {
    backgroundColor: '#fff0ef',
    borderRadius: 8,
    padding: 12,
  },
  errorText: {
    color: '#8a1c17',
  },
  noticeBox: {
    backgroundColor: '#eef5ff',
    borderRadius: 8,
    padding: 12,
  },
  noticeText: {
    color: '#24486a',
  },
});
