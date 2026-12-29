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
  type CourierLinehaulTransportTripState,
  type CourierLinehaulTransportTripSummary,
  type CourierLinehaulTransportWorkspace,
} from '../../platform/api/courierNativeApi';
import { courierTheme } from '../../components/courierTheme';
import type { CourierLinehaulHandoverService } from '../handover/courierLinehaulHandoverService';
import { CourierIncidentPanel } from '../incidents/CourierIncidentPanel';
import type { CourierIncidentService } from '../incidents/courierIncidentService';

interface CourierLinehaulTransportScreenProps {
  accountId: string;
  service: CourierLinehaulHandoverService;
  incidents?: CourierIncidentService;
}

const stateLabel: Record<CourierLinehaulTransportTripState, string> = {
  ASSIGNED: 'Chờ bàn giao',
  HANDOVER_CONFIRMED: 'Đã bàn giao',
  IN_TRANSIT: 'Đang vận chuyển',
  ARRIVED: 'Đã đến nơi',
  RECEIVING: 'Đang tiếp nhận',
  RECEIVED: 'Đã tiếp nhận',
};

function formatTransportError(error: unknown, pendingOperation = false): string {
  if (error instanceof CourierApiError) {
    if (error.status === 401 || error.status === 403) {
      return 'Phiên hoặc quyền vận chuyển không còn hợp lệ. Hãy đăng nhập lại.';
    }
    if (error.status === 404) {
      return 'Không tìm thấy chuyến được giao cho phiên Courier hiện tại.';
    }
    if (error.code === 'PRECONDITION_STALE' || error.status === 412) {
      return 'Chuyến hoặc tuyến đã thay đổi. Yêu cầu đã lưu cần được đối chiếu trước khi tiếp tục.';
    }
    if (error.status === 503) return 'Chưa đọc được tuyến vận chuyển từ máy chủ. Hãy kiểm tra lại sau.';
    return 'Không thể xác nhận trạng thái vận chuyển từ máy chủ.';
  }
  if (error instanceof Error) {
    if (error.message === 'LINEHAUL_PENDING_OPERATION_OTHER_ACCOUNT') {
      return 'Có thao tác chưa rõ của tài khoản Courier khác trên thiết bị này. Hãy khôi phục bằng đúng tài khoản trước khi tiếp tục.';
    }
    if (error.message === 'LINEHAUL_PENDING_OPERATION_OTHER_ORIGIN') {
      return 'Yêu cầu đang chờ thuộc máy chủ khác. Hãy trở về máy chủ đã gửi yêu cầu.';
    }
    if (error.message === 'LINEHAUL_ORIGINAL_OPERATION_UNKNOWN') {
      return 'Chưa tìm thấy biên nhận gốc. Tuyến và quyền hiện hành đã được kiểm tra. Bạn có thể gửi lại đúng yêu cầu đã lưu.';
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
  const [canRetryOriginal, setCanRetryOriginal] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const live = useRef(false);
  const requestId = useRef(0);
  const selectedTripIdRef = useRef<string | null>(null);
  const commandBusy = useRef(false);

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
      (response.workspace.schemaVersion !== 'LINEHAUL_TRANSPORT_1'
        && response.workspace.schemaVersion !== 'LINEHAUL_TRANSPORT_ROUTING_2') ||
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
    let page;
    try {
      page = await service.listTransportTrips({ limit: 50 });
    } catch (error) {
      if (!live.current || requestId.current !== request) return;
      setTrips([]);
      setNextAfter(null);
      setNotice(null);
      throw error;
    }
    if (!live.current || requestId.current !== request) return;
    setTrips(page.items);
    setNextAfter(page.nextAfter);
    const selected = page.items.find((trip) => trip.id === selectedTripIdRef.current)
      ?? page.items.find(trip => trip.state === 'IN_TRANSIT' || trip.state === 'HANDOVER_CONFIRMED')
      ?? page.items[0];
    if (!selected || selected.id !== selectedTripIdRef.current) setNotice(null);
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

  const refresh = useCallback(async (retryOriginal = false) => {
    const request = ++requestId.current;
    setLoadingMore(false);
    setLoading(true);
    setErrorMessage(null);
    setCanRetryOriginal(false);
    clearWorkspace();
    try {
      try {
        if (retryOriginal) await service.reconcilePending(accountId, true);
        else await service.reconcilePending(accountId);
        if (!live.current || requestId.current !== request) return;
        setPendingRecovery(false);
      } catch (error) {
        if (!live.current || requestId.current !== request) return;
        setPendingRecovery(true);
        setCanRetryOriginal(error instanceof Error && error.message === 'LINEHAUL_ORIGINAL_OPERATION_UNKNOWN');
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
  }, [accountId, clearDeniedResource, clearWorkspace, loadTrips, service]);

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
    setLoadingMore(false);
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
    if (!nextAfter || loading || loadingMore || busy) return;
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
    if (!workspace || !etag || loading || busy || commandBusy.current || pendingRecovery
        || workspace.trip.id !== selectedTripIdRef.current) return;
    const allowed = operation === 'DEPART' ? workspace.canDepart : workspace.canArrive;
    if (!allowed) return;

    const request = requestId.current;
    const tripId = workspace.trip.id;
    commandBusy.current = true;
    setBusy(true);
    setErrorMessage(null);
    setNotice(null);
    try {
      try {
        if (workspace.schemaVersion === 'LINEHAUL_TRANSPORT_ROUTING_2') {
          const { routeVersion, routeRevisionId } = workspace.effectiveRoute;
          const routing = { routeVersion, routeRevisionId };
          if (operation === 'DEPART') await service.depart(accountId, tripId, etag, routing);
          else await service.arrive(accountId, tripId, etag, routing);
        } else if (operation === 'DEPART') {
          await service.depart(accountId, tripId, etag);
        } else {
          await service.arrive(accountId, tripId, etag);
        }
      } catch (error) {
        if (live.current && requestId.current === request) {
          setPendingRecovery(true);
          clearDeniedResource(error);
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
      commandBusy.current = false;
      if (live.current) setBusy(false);
    }
  }

  async function retryOriginal() {
    if (!canRetryOriginal || loading || busy || commandBusy.current) return;
    commandBusy.current = true;
    setBusy(true);
    try { await refresh(true); }
    finally {
      commandBusy.current = false;
      if (live.current) setBusy(false);
    }
  }

  const routed = workspace?.schemaVersion === 'LINEHAUL_TRANSPORT_ROUTING_2' ? workspace : null;
  const continuationLabels = new Set(routed?.effectiveRoute.continuations.map(path => path.hops.length
    ? `Chặng tiếp theo: ${path.hops.map(hop => hop.destinationCode).join(' → ')}`
    : 'Điểm đến hiện hành là điểm cuối của lộ trình này.'));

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
        {canRetryOriginal && (
          <Pressable style={styles.secondaryButton} accessibilityRole="button" disabled={loading || busy}
            onPress={() => void retryOriginal()} testID="transport-retry-original">
            <Text style={styles.secondaryButtonText}>Gửi lại đúng yêu cầu đã lưu</Text>
          </Pressable>
        )}
        {notice ? (
          <View testID="transport-notice" style={styles.noticeBox}>
            <Text style={styles.noticeText}>{notice}</Text>
          </View>
        ) : null}

        {loading && trips.length === 0 ? (
          <ActivityIndicator testID="transport-loading" color="#161616" />
        ) : trips.length === 0 ? (
          !errorMessage && !pendingRecovery && (
            <Text testID="transport-empty" style={styles.metaText}>
              Chưa có chuyến vận chuyển được giao.
            </Text>
          )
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
                  {trip.effectiveRoute?.effectiveLeg.destinationCode ?? trip.route.destinationCode} · {trip.itemCount} kiện · {stateLabel[trip.state]}
                </Text>
              </Pressable>
            ))}
            {nextAfter ? (
              <Pressable
                testID="transport-load-more"
                style={styles.secondaryButton}
                onPress={() => void loadMore()}
                disabled={loading || loadingMore || busy}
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
          <Text style={styles.sectionTitle} accessibilityRole="header">{workspace.trip.code}</Text>
          <Text style={styles.metaText}>
            Điểm đến hiện hành: {routed?.effectiveRoute.effectiveLeg.destinationCode ?? workspace.trip.route.destinationCode}
          </Text>
          {routed?.effectiveRoute.routeKind === 'REROUTED' && (
            <>
              <Text style={styles.metaText}>Đã đổi tuyến · Phiên bản {routed.effectiveRoute.routeVersion}</Text>
              <Text style={styles.metaText}>Điểm đến trên chứng từ gốc: {workspace.trip.route.destinationCode}</Text>
              {[...continuationLabels].map(label => (
                <Text key={label} style={styles.metaText}>{label}</Text>
              ))}
            </>
          )}
          <Text testID="transport-state" style={styles.metaText}>
            Trạng thái: {stateLabel[workspace.trip.state]}
          </Text>
          {workspace.departure ? (
            <Text style={styles.metaText}>
              Khởi hành: {workspace.departure.occurredAt}
              {routed?.departureRoute ? ` · Đích khi khởi hành: ${routed.departureRoute.effectiveLeg.destinationCode}` : ''}
            </Text>
          ) : null}
          {workspace.arrival ? (
            <Text style={styles.metaText}>
              Đến nơi: {workspace.arrival.occurredAt}
              {routed?.arrivalRoute ? ` · Đích khi đến: ${routed.arrivalRoute.effectiveLeg.destinationCode}` : ''}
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
              {busy ? <ActivityIndicator color="#161616" /> : <Text style={styles.primaryButtonText}>Ghi nhận khởi hành</Text>}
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
              {busy ? <ActivityIndicator color="#161616" /> : <Text style={styles.primaryButtonText}>Ghi nhận đến nơi</Text>}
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
    backgroundColor: courierTheme.colors.surface,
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
    color: courierTheme.colors.ink,
    fontFamily: 'BeVietnamPro', fontSize: 17,
    fontWeight: '700',
  },
  metaText: {
    color: courierTheme.colors.muted,
    fontFamily: 'BeVietnamPro', fontSize: 13,
  },
  tripList: {
    gap: 8,
  },
  tripItem: {
    borderWidth: 1,
    borderColor: courierTheme.colors.border,
    borderRadius: 8,
    padding: 12,
    gap: 4,
  },
  tripItemSelected: {
    borderColor: courierTheme.colors.action,
    backgroundColor: '#EBFABD',
  },
  tripCode: {
    color: courierTheme.colors.ink,
    fontFamily: 'BeVietnamPro', fontSize: 15,
    fontWeight: '700',
  },
  secondaryButton: {
    alignItems: 'center',
    justifyContent: 'center',
    minHeight: courierTheme.minimumTouchSize,
    borderRadius: 8,
    borderWidth: 1,
    borderColor: courierTheme.colors.action,
    paddingHorizontal: 12,
    paddingVertical: 10,
  },
  secondaryButtonText: {
    color: courierTheme.colors.action,
    fontFamily: 'BeVietnamPro', fontSize: 13,
    fontWeight: '700',
  },
  primaryButton: {
    alignItems: 'center',
    justifyContent: 'center',
    minHeight: courierTheme.minimumTouchSize,
    backgroundColor: courierTheme.colors.accent,
    borderRadius: 8,
    padding: 12,
  },
  primaryButtonText: {
    color: '#161616',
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
    backgroundColor: '#EBFABD',
    borderRadius: 8,
    padding: 12,
  },
  noticeText: {
    color: '#255735',
  },
});
